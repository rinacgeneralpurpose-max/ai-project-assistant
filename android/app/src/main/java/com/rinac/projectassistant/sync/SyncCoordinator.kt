package com.rinac.projectassistant.sync

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rinac.projectassistant.data.LocalDb
import com.rinac.projectassistant.data.TaskRow
import kotlinx.coroutines.CancellationException

/**
 * Only ephemeral, Google-verified requester tokens enter this object.
 * A restarted worker without a live token leaves the outbox unchanged until sign-in.
 */
object SyncSession {
    @Volatile var token: String? = null
        private set
    fun signIn(verifiedRequesterToken: String) { token = verifiedRequesterToken }
    fun clear() { token = null }
}

object SyncCoordinator {
    fun request(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED).build()
        val work = OneTimeWorkRequestBuilder<ActivitySyncWorker>()
            .setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "project-activity-outbox", ExistingWorkPolicy.KEEP, work)
    }
}

class ActivitySyncWorker(context: Context, params: WorkerParameters)
    : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val token = SyncSession.token ?: return Result.success()
        val dao = LocalDb.get(applicationContext).dao()
        val api = MobileApi()
        try {
            if (!api.verifyRequester(token)) return Result.success()
            val projects = api.getProjects(token)
            val actions = api.getProjectActions(token)
            for (project in projects) dao.putProject(project)
            for (action in actions) dao.putServerTaskIfAbsent(
                TaskRow(
                    id = "server:" + action.projectId + ":next-action",
                    projectId = action.projectId,
                    title = action.action,
                    stage = action.stage,
                    dueDate = action.dueDate.takeIf { it.isNotBlank() },
                    fromServer = true
                )
            )
            for (outbox in dao.waitingOutbox()) {
                val update = dao.getUpdate(outbox.updateId) ?: continue
                try {
                    val response = api.submit(token, update)
                    val serverId = response.optString("submission_id")
                    val status = response.optString("status")
                    if (serverId.isBlank() || status.isBlank()) throw IllegalStateException(
                        "Unconfirmed response; keep stable idempotency key")
                    LocalDb.get(applicationContext).withTransaction {
                        dao.updateDraft(update.copy(
                            syncState = "submitted_" + status,
                            serverSubmissionId = serverId
                        ))
                        dao.updateOutbox(outbox.copy(status = "submitted", lastError = null))
                    }
                } catch (cancel: CancellationException) { throw cancel }
                  catch (error: MobileApi.HttpFailure) {
                    if (error.statusCode in listOf(400, 409)) {
                        dao.updateDraft(update.copy(syncState = "conflict"))
                        dao.updateOutbox(outbox.copy(
                            status = "conflict", attempts = outbox.attempts + 1,
                            lastError = "Server rejected request (HTTP " + error.statusCode + ")"
                        ))
                    } else if (error.statusCode == 401 || error.statusCode == 403) {
                        SyncSession.clear()
                        return Result.success()
                    } else return Result.retry()
                }
            }
            // Server states remain authoritative; update known submissions.
            val statuses = api.reviewStatuses(token)
            for (update in dao.submittedUpdates()) {
                val authoritative = statuses[update.serverSubmissionId] ?: continue
                if (authoritative in setOf("pending_review", "approved", "rejected",
                        "conflict", "applying", "applied", "reconciliation_required")) {
                    dao.updateDraft(update.copy(syncState = "submitted_" + authoritative))
                }
            }
            return Result.success()
        } catch (cancel: CancellationException) { throw cancel }
          catch (error: MobileApi.HttpFailure) {
            if (error.statusCode == 401 || error.statusCode == 403) {
                SyncSession.clear()
                return Result.success()
            }
            if (error.statusCode == 404) return Result.success() // Server endpoint not deployed.
            return Result.retry()
        } catch (_: Exception) {
            // Any ambiguous network outcome retains the original UUID and is retried.
            return Result.retry()
        }
    }
}
