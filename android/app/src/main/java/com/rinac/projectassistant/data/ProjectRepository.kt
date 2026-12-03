package com.rinac.projectassistant.data

import android.content.Context
import androidx.room.withTransaction
import com.rinac.projectassistant.core.ParsedUpdate
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class ProjectRepository(private val context: Context) {
    private val db = LocalDb.get(context)
    private val dao = db.dao()
    val projects: Flow<List<ProjectRow>> = dao.watchProjects()
    val pendingTasks: Flow<List<TaskRow>> = dao.watchPendingTasks()
    val allTasks: Flow<List<TaskRow>> = dao.watchAllTasks()
    val updates: Flow<List<UpdateRow>> = dao.watchUpdates()
    val waiting: Flow<Int> = dao.watchWaitingCount()

    /** Generated identifiers are internal, never user-entered. */
    suspend fun createProject(displayName: String): String {
        val name = displayName.trim()
        require(name.isNotBlank() && name.length <= 200) { "Enter a project name" }
        val existing = dao.findByName(name)
        if (existing != null) return existing.id
        val id = UUID.randomUUID().toString()
        dao.putProject(ProjectRow(id, name, name))
        return id
    }

    private fun classifyStage(text: String): String? {
        val t = text.lowercase()
        return when {
            listOf("dispatch", "despatch", "shipment", "डिस्पैच").any(t::contains) -> "Dispatch"
            listOf("production", "manufacturing", "प्रोडक्शन").any(t::contains) -> "Production"
            listOf("purchase order", " po ", "ऑर्डर", "order received").any(t::contains) -> "Order Processing"
            listOf("quotation", "quote", "offer", "कोटेशन", "रेट भेज").any(t::contains) -> "Quotation"
            listOf("follow up", "follow-up", "फॉलोअप", "फॉलो अप").any(t::contains) -> "Follow-up"
            listOf("drawing", "requirement", "specification", "boq", "ड्रॉइंग").any(t::contains) -> "Requirement Assessment"
            listOf("meeting", "inquiry", "enquiry", "मीटिंग", "पूछताछ").any(t::contains) -> "Initial Communication"
            else -> null
        }
    }

    suspend fun addLocalProject(id: String, client: String, name: String) {
        require(id.isNotBlank() && id.length <= 100)
        val key = id.trim()
        require(dao.getProject(key) == null) { "Project ID already exists" }
        dao.putProject(ProjectRow(key, client.trim(), name.trim()))
    }

    suspend fun addTask(projectId: String, title: String, stage: String = "") {
        require(title.isNotBlank() && title.length <= 300)
        require(dao.getProject(projectId) != null)
        dao.putTask(TaskRow(UUID.randomUUID().toString(), projectId,
            title.trim(), stage.trim()))
    }

    suspend fun markTaskDone(taskId: String, completed: Boolean) {
        val task = dao.getTask(taskId) ?: return
        dao.putTask(task.copy(
            status = if (completed) "complete" else "pending",
            updatedAt = System.currentTimeMillis()
        ))
    }

    /** Local draft is durable immediately. Cloud submission is independent. */
    suspend fun saveUpdate(parsed: ParsedUpdate, selectedProjectId: String,
                           queueForReview: Boolean, completedTaskId: String? = null) {
        require(parsed.original.isNotBlank() && parsed.original.length <= 4000)
        require(dao.getProject(selectedProjectId) != null) { "Select a cached project" }
        require(parsed.projectId == null || parsed.projectId == selectedProjectId) {
            "The spoken Project ID differs from the selected project. Correct it first."
        }
        val completedTask = completedTaskId?.let { dao.getTask(it) }
        require(completedTaskId == null || (completedTask != null &&
            completedTask.projectId == selectedProjectId && completedTask.status == "pending")) {
            "Choose one pending task belonging to this project"
        }
        val uuid = UUID.randomUUID().toString()
        val row = UpdateRow(
            id = uuid,
            projectId = selectedProjectId,
            transcript = parsed.original,
            proposedDue = parsed.dueDate,
            proposedAction = parsed.nextAction,
            syncState = if (queueForReview) "waiting_for_sync" else "local_only"
        )
        val project = requireNotNull(dao.getProject(selectedProjectId))
        val newStage = classifyStage(parsed.original) ?: project.stage
        db.withTransaction {
            if (newStage != project.stage) {
                dao.putProject(project.copy(stage = newStage, updatedAt = System.currentTimeMillis()))
            }
            dao.putUpdate(row)
            val action = parsed.nextAction?.trim().orEmpty()
            if (action.isNotBlank() && action.length <= 300 &&
                dao.findPendingTask(selectedProjectId, action) == null) {
                dao.putTask(TaskRow(UUID.randomUUID().toString(), selectedProjectId,
                    action, newStage, parsed.dueDate))
            }
            if (completedTask != null) {
                dao.putTask(completedTask.copy(
                    status = "complete", updatedAt = System.currentTimeMillis()
                ))
            }
            if (queueForReview) dao.putOutbox(OutboxRow(UUID.randomUUID().toString(), uuid))
        }
        // No network synchronization in the local-only application.
    }
}
