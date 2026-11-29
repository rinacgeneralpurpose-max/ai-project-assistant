package com.rinac.projectassistant.sync

import com.rinac.projectassistant.data.ProjectRow
import com.rinac.projectassistant.data.UpdateRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** No shared API key is ever distributed to the Android client. */
class MobileApi {
    private val base = "https://ai-project-assistant-0u1f.onrender.com"
    class HttpFailure(val statusCode: Int) : Exception("HTTP " + statusCode)

    private suspend fun call(
        path: String, token: String? = null, body: JSONObject? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val connection = URL(base + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = if (body == null) "GET" else "POST"
            connection.connectTimeout = 12000
            connection.readTimeout = 22000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-store")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token)
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            if (code !in 200..299) throw HttpFailure(code)
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    suspend fun publicGoogleClientId(): String =
        call("/api/activity/config").optString("google_client_id", "")

    suspend fun verifyRequester(token: String): Boolean {
        val roles = call("/api/activity/me", token).optJSONArray("roles") ?: return false
        return (0 until roles.length()).any { roles.optString(it) == "requester" }
    }

    suspend fun getProjects(token: String): List<ProjectRow> {
        val projects = mutableListOf<ProjectRow>()
        var offset = 0
        do {
            val result = call("/api/activity/projects?limit=100&offset=" + offset, token)
            val rows = result.optJSONArray("projects") ?: break
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val id = row.optString("Project ID").trim()
                if (id.isBlank()) continue
                projects += ProjectRow(
                    id = id,
                    client = row.optString("Client"),
                    name = row.optString("Project Name"),
                    stage = row.optString("Current Stage"),
                    source = "server"
                )
            }
            offset += rows.length()
            if (rows.length() == 0 || offset >= result.optInt("total")) break
        } while (offset < 5000)
        return projects
    }

    suspend fun getProjectActions(token: String): List<ServerProjectAction> {
        val result = mutableListOf<ServerProjectAction>()
        var offset = 0
        do {
            val page = call("/api/activity/projects?limit=100&offset=" + offset, token)
            val rows = page.optJSONArray("projects") ?: break
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val id = row.optString("Project ID").trim()
                val action = row.optString("Next Action").trim()
                if (id.isNotBlank() && action.isNotBlank()) {
                    result += ServerProjectAction(id, action,
                        row.optString("Current Stage"),
                        row.optString("Next Due Date"))
                }
            }
            offset += rows.length()
            if (rows.length() == 0 || offset >= page.optInt("total")) break
        } while (offset < 5000)
        return result
    }

    suspend fun submit(token: String, update: UpdateRow): JSONObject {
        // Project Master limits each changed field to 1000 chars. Keep the full
        // 4000-char transcript in the separate audited activity notes.
        val changes = JSONObject()
        if (update.transcript.length <= 1000) {
            changes.put("Latest Update", update.transcript)
        }
        if (!update.proposedAction.isNullOrBlank()) {
            changes.put("Next Action", update.proposedAction)
        }
        if (!update.proposedDue.isNullOrBlank()) {
            changes.put("Next Due Date", update.proposedDue)
        }
        require(changes.length() > 0) {
            "Long notes require a proposed date or next action for server review"
        }
        val body = JSONObject().put("project_id", update.projectId)
            .put("transcript", update.transcript)
            .put("changes", changes)
            .put("idempotency_key", update.id)
        return call("/api/activity/requests", token, body)
    }

    suspend fun reviewStatuses(token: String): Map<String, String> {
        val page = call("/api/activity/requests?limit=100", token)
        val rows = page.optJSONArray("records") ?: return emptyMap()
        return buildMap {
            for (i in 0 until rows.length()) {
                val record = rows.optJSONObject(i) ?: continue
                put(record.optString("submission_id"), record.optString("status"))
            }
        }
    }
}

data class ServerProjectAction(
    val projectId: String,
    val action: String,
    val stage: String,
    val dueDate: String
)
