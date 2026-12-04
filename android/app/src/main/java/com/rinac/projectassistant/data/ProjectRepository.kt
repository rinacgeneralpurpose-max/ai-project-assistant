package com.rinac.projectassistant.data

import android.content.Context
import androidx.room.withTransaction
import com.rinac.projectassistant.core.ParsedUpdate
import com.rinac.projectassistant.core.SalesWorkflow
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class ProjectRepository(context: Context) {
    private val db = LocalDb.get(context)
    private val dao = db.dao()
    val projects: Flow<List<ProjectRow>> = dao.watchProjects()
    val pendingTasks: Flow<List<TaskRow>> = dao.watchPendingTasks()
    val allTasks: Flow<List<TaskRow>> = dao.watchAllTasks()
    val updates: Flow<List<UpdateRow>> = dao.watchUpdates()

    private fun taskKey(projectId: String, stage: String, index: Int): String =
        "$projectId:workflow:" + when (stage) {
            SalesWorkflow.LEAD -> "lead"
            SalesWorkflow.OPPORTUNITY -> "opportunity"
            else -> "project"
        } + ":$index"

    private suspend fun ensureTemplate(projectId: String, currentStage: String) {
        val existing = dao.getProjectTasks(projectId).map { it.id }.toSet()
        SalesWorkflow.templates.forEach { item ->
            val id = taskKey(projectId, item.stage, item.index)
            if (id !in existing) {
                val status = when {
                    currentStage in listOf(SalesWorkflow.GENERAL, SalesWorkflow.LOST,
                        SalesWorkflow.HANDOVER) -> "closed"
                    item.stage == currentStage -> "pending"
                    else -> "locked"
                }
                dao.putTask(TaskRow(id, projectId, item.title, item.stage, status = status))
            }
        }
    }

    /** Project ID is an opaque UUID; never requested from the user. */
    suspend fun createProject(displayName: String): String = db.withTransaction {
        val name = displayName.trim()
        require(name.isNotBlank() && name.length <= 200) { "Project name is required" }
        val existing = dao.findByName(name)
        if (existing != null) {
            ensureTemplate(existing.id, existing.stage.ifBlank { SalesWorkflow.LEAD })
            return@withTransaction existing.id
        }
        val id = UUID.randomUUID().toString()
        dao.putProject(ProjectRow(id, name, name, stage = SalesWorkflow.LEAD))
        ensureTemplate(id, SalesWorkflow.LEAD)
        id
    }

    /** Older local projects also receive the fixed template without deleting data. */
    suspend fun ensureProjectTemplate(projectId: String) = db.withTransaction {
        val project = dao.getProject(projectId) ?: return@withTransaction
        val stage = when (project.stage) {
            SalesWorkflow.LEAD, SalesWorkflow.OPPORTUNITY, SalesWorkflow.PROJECT,
            SalesWorkflow.GENERAL, SalesWorkflow.LOST, SalesWorkflow.HANDOVER -> project.stage
            "Quotation", "Follow-up", "Order Processing", "Requirement Assessment" -> SalesWorkflow.OPPORTUNITY
            else -> SalesWorkflow.LEAD
        }
        if (project.stage != stage) dao.putProject(project.copy(stage = stage))
        ensureTemplate(projectId, stage)
    }

    // Only retained for legacy local data import; UI does not expose manual task entry.
    suspend fun addTask(projectId: String, title: String, stage: String = "") {
        require(title.isNotBlank() && title.length <= 300)
        require(dao.getProject(projectId) != null)
        dao.putTask(TaskRow(UUID.randomUUID().toString(), projectId, title.trim(), stage.trim()))
    }

    /**
     * A manual checkbox may only complete currently active-stage tasks.
     * Conditional gates still depend on the purchase order, advance and decision.
     */
    suspend fun markTaskDone(taskId: String, completed: Boolean) = db.withTransaction {
        val row = dao.getTask(taskId) ?: return@withTransaction
        val project = dao.getProject(row.projectId) ?: return@withTransaction
        if (project.stage in listOf(SalesWorkflow.GENERAL, SalesWorkflow.LOST,
                SalesWorkflow.HANDOVER)) return@withTransaction
        if (row.status == "locked" || row.stage != project.stage) return@withTransaction
        if (row.stage == SalesWorkflow.LEAD && row.title.contains("Classify lead")) return@withTransaction
        if (row.stage == SalesWorkflow.OPPORTUNITY &&
            row.title == "Order received or lost") return@withTransaction
        dao.putTask(row.copy(status = if (completed) "complete" else "pending",
            updatedAt = System.currentTimeMillis()))
    }

    /** Updates both activity history and predefined stage tasks in one local transaction. */
    suspend fun saveUpdate(parsed: ParsedUpdate, selectedProjectId: String,
                           queueForReview: Boolean = false, completedTaskId: String? = null) {
        require(!queueForReview) { "Cloud sync is disabled" }
        require(parsed.original.isNotBlank() && parsed.original.length <= 4000)
        db.withTransaction {
            val old = requireNotNull(dao.getProject(selectedProjectId)) { "Unknown project" }
            val currentStage = old.stage.ifBlank { SalesWorkflow.LEAD }
            ensureTemplate(selectedProjectId, currentStage)
            val currentTasks = dao.getProjectTasks(selectedProjectId)
            val completedCodes = SalesWorkflow.templates.filter { template ->
                currentTasks.any { it.id == taskKey(selectedProjectId, template.stage, template.index) &&
                    it.status == "complete" }
            }.map { it.stage to it.index }.toSet()
            val decision = SalesWorkflow.interpret(parsed.original, currentStage, completedCodes)
            val nextStage = decision.nextStage ?: currentStage
            dao.putUpdate(UpdateRow(UUID.randomUUID().toString(), selectedProjectId,
                parsed.original, parsed.dueDate, parsed.nextAction))
            dao.putProject(old.copy(stage = nextStage, updatedAt = System.currentTimeMillis()))

            for (code in decision.complete) {
                val id = taskKey(selectedProjectId, code.first, code.second)
                val row = dao.getTask(id) ?: continue
                if (row.status != "locked") dao.putTask(row.copy(status = "complete",
                    updatedAt = System.currentTimeMillis()))
            }
            for (code in decision.skip) {
                val id = taskKey(selectedProjectId, code.first, code.second)
                val row = dao.getTask(id) ?: continue
                if (row.status != "locked") dao.putTask(row.copy(status = "not_applicable",
                    updatedAt = System.currentTimeMillis()))
            }
            // Only explicitly matched, same-stage, non-gateway manual completion.
            if (completedTaskId != null) {
                val task = dao.getTask(completedTaskId)
                val gate = task?.title in listOf("Order received or lost",
                    "Purchase receipt", "Order advance payment receipt",
                    "Classify lead: opportunity or general enquiry", "Obtain JTS number (project ID)")
                if (task != null && !gate && task.projectId == selectedProjectId &&
                    task.stage == currentStage && task.status == "pending") {
                    dao.putTask(task.copy(status = "complete", updatedAt = System.currentTimeMillis()))
                }
            }
            if (nextStage == SalesWorkflow.OPPORTUNITY || nextStage == SalesWorkflow.PROJECT) {
                val entering = nextStage
                SalesWorkflow.templates.filter { it.stage == entering }.forEach { template ->
                    val row = dao.getTask(taskKey(selectedProjectId, template.stage, template.index))
                    if (row != null && row.status == "locked") {
                        dao.putTask(row.copy(status = "pending",
                            updatedAt = System.currentTimeMillis()))
                    }
                }
                // Order, PO and advance provided by the same utterance should persist.
                decision.complete.filter { it.first == nextStage ||
                    (nextStage == SalesWorkflow.PROJECT && it.first == SalesWorkflow.OPPORTUNITY) }
                    .forEach { code ->
                        val id = taskKey(selectedProjectId, code.first, code.second)
                        val task = dao.getTask(id)
                        if (task != null) dao.putTask(task.copy(status = "complete",
                            updatedAt = System.currentTimeMillis()))
                    }
            }
            // Terminal paths permanently close outstanding tasks. Historical activities remain.
            if (nextStage in listOf(SalesWorkflow.GENERAL, SalesWorkflow.LOST, SalesWorkflow.HANDOVER)) {
                dao.getProjectTasks(selectedProjectId).filter {
                    it.status == "pending" || it.status == "locked"
                }.forEach { task ->
                    dao.putTask(task.copy(status = "closed", updatedAt = System.currentTimeMillis()))
                }
            }
        }
    }
}
