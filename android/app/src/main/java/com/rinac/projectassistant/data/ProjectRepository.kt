package com.rinac.projectassistant.data

import android.content.Context
import androidx.room.withTransaction
import com.rinac.projectassistant.core.ParsedUpdate
import com.rinac.projectassistant.core.SalesWorkflow
import com.rinac.projectassistant.core.StructuredFields
import com.rinac.projectassistant.core.SequentialTaskFlow
import org.json.JSONObject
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
                    item.stage == currentStage && item.index == 1 -> "pending"
                    item.stage == currentStage -> "queued"
                    else -> "locked"
                }
                dao.putTask(TaskRow(id, projectId, item.title, item.stage, status = status))
            }
        }
    }

    private suspend fun progressStage(projectId: String, stage: String,
        explicitlyCompleted: Set<Int> = emptySet(), fullStage: Boolean = false) {
        val rows = SalesWorkflow.templates.filter { it.stage == stage }.mapNotNull { t ->
            dao.getTask(taskKey(projectId, stage, t.index))?.let { t.index to it }
        }
        val changes = SequentialTaskFlow.advance(stage,
            rows.map { SequentialTaskFlow.Entry(it.first, it.second.status) },
            explicitlyCompleted, fullStage)
        for (change in changes) {
            val old = rows.first { it.first == change.index }.second
            if (old.status != change.status) dao.putTask(old.copy(status = change.status,
                updatedAt = System.currentTimeMillis()))
        }
    }

    private suspend fun activateStage(projectId: String, stage: String) {
        for (t in SalesWorkflow.templates.filter { it.stage == stage }) {
            val row = dao.getTask(taskKey(projectId, stage, t.index)) ?: continue
            if (row.status == "locked") dao.putTask(row.copy(status = "queued"))
        }
        progressStage(projectId, stage)
    }

    private suspend fun closeRemaining(projectId: String) {
        dao.getProjectTasks(projectId).filter {
            it.status in setOf("pending", "queued", "locked")
        }.forEach { dao.putTask(it.copy(status = "closed")) }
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
        activateStage(id, SalesWorkflow.LEAD)
        id
    }

    /**
     * Explicit, opt-in synthetic demonstration. Never overwrites real projects.
     * Exercises the same production workflow gates as spoken updates.
     */
    suspend fun seedEvaluationData(): Int {
        val examples = listOf(
            "DEMO - Northstar Pharma",
            "DEMO - GreenLeaf Foods",
            "DEMO - Summit Cold Chain",
            "DEMO - Meridian Logistics"
        )
        var added = 0
        for ((index, name) in examples.withIndex()) {
            if (dao.findByName(name) != null) continue
            val id = createProject(name)
            added++
            fun parsed(text: String) = com.rinac.projectassistant.core.NaturalUpdateParser.parse(
                text, listOf(com.rinac.projectassistant.core.KnownProject(id, name, name)))
            // Real workflow conversion, with no special demo bypass.
            when (index) {
                0 -> {
                    saveUpdate(parsed("First response done, scope defined and site details received"), id)
                    saveUpdate(parsed("Customer is interested in starting work"), id)
                    saveUpdate(parsed("Site visit completed, drawing received and PSS created"), id)
                    saveUpdate(parsed("Offer submitted, follow-up pending for 15 December 2026"), id)
                }
                1 -> {
                    saveUpdate(parsed("First response completed, scope defined"), id)
                    saveUpdate(parsed("Site details pending; closing date not yet confirmed"), id)
                }
                2 -> {
                    saveUpdate(parsed("Customer is interested in starting work"), id)
                    saveUpdate(parsed("Offer submitted, negotiations completed"), id)
                    saveUpdate(parsed("Order confirmed; purchase order received; advance payment received"), id)
                    saveUpdate(parsed("ORIS generated, ORIS approval pending"), id)
                }
                3 -> {
                    saveUpdate(parsed("First response completed; customer is interested in starting work"), id)
                    saveUpdate(parsed("Customer is interested in starting work"), id)
                    saveUpdate(parsed("Opportunity closed lost"), id)
                }
            }
        }
        return added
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
        if (stage !in SequentialTaskFlow.terminal) activateStage(projectId, stage)
    }

    // Only retained for legacy local data import; UI does not expose manual task entry.
    suspend fun addTask(projectId: String, title: String, stage: String = "") {
        require(title.isNotBlank() && title.length <= 300)
        require(dao.getProject(projectId) != null)
        dao.putTask(TaskRow(UUID.randomUUID().toString(), projectId, title.trim(), stage.trim()))
    }

    /** Completing task N automatically closes earlier non-gated tasks. */
    suspend fun markTaskDone(taskId: String, completed: Boolean): String = db.withTransaction {
        if (!completed) return@withTransaction "Use a new update to correct a completed task."
        val task = dao.getTask(taskId) ?: return@withTransaction "Task not found."
        val project = dao.getProject(task.projectId) ?: return@withTransaction "Project not found."
        val stage = project.stage.ifBlank { SalesWorkflow.LEAD }
        if (stage in SequentialTaskFlow.terminal) return@withTransaction "This project is closed."
        if (task.stage != stage || task.status in setOf("locked", "closed"))
            return@withTransaction "This task is in a locked stage."
        val index = SalesWorkflow.templates.firstOrNull {
            it.stage == stage && it.title == task.title
        }?.index ?: return@withTransaction "This is not a predefined task."
        if (stage == SalesWorkflow.LEAD && index == 5)
            return@withTransaction "Classify the lead via voice as Opportunity or General Enquiry."
        progressStage(task.projectId, stage, setOf(index))
        if (stage == SalesWorkflow.OPPORTUNITY) {
            val updated = dao.getProjectTasks(task.projectId)
            val requirements = setOf(7, 9, 10)
            if (requirements.all { step -> updated.any {
                    it.id == taskKey(task.projectId, stage, step) &&
                        it.status == "complete"
                } }) {
                progressStage(task.projectId, stage, fullStage = true)
                dao.putProject(project.copy(stage = SalesWorkflow.PROJECT,
                    updatedAt = System.currentTimeMillis()))
                activateStage(task.projectId, SalesWorkflow.PROJECT)
                return@withTransaction "Order, PO and advance verified; Project stage opened."
            }
        }
        if (stage == SalesWorkflow.PROJECT && index == 5) {
            dao.putProject(project.copy(stage = SalesWorkflow.HANDOVER,
                updatedAt = System.currentTimeMillis()))
            closeRemaining(task.projectId)
            return@withTransaction "JTS recorded. Sales handover completed."
        }
        "Earlier tasks marked complete; next task added to pending reminders."
    }

    /** Complete prior work but never silently confirm PO, advance, lost or JTS. */
    suspend fun markStageDone(projectId: String): String = db.withTransaction {
        val project = dao.getProject(projectId) ?: return@withTransaction "Project not found."
        val stage = project.stage.ifBlank { SalesWorkflow.LEAD }
        if (stage in SequentialTaskFlow.terminal) return@withTransaction "Project is closed."
        progressStage(projectId, stage, fullStage = true)
        val next = dao.getProjectTasks(projectId).firstOrNull {
            it.stage == stage && it.status == "pending"
        }
        if (next == null) "Stage tasks completed; confirm the next stage using voice."
        else "Prior tasks completed; confirmation required for: " + next.title
    }

    /** Updates both activity history and predefined stage tasks in one local transaction. */
    suspend fun saveUpdate(parsed: ParsedUpdate, selectedProjectId: String,
                           queueForReview: Boolean = false, completedTaskId: String? = null,
                           rawSpeech: String = "") {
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
            val extracted = StructuredFields.extract(parsed.original)
            dao.putUpdate(UpdateRow(UUID.randomUUID().toString(), selectedProjectId,
                parsed.original, parsed.dueDate, parsed.nextAction,
                rawSpeech = rawSpeech.take(4000),
                factsJson = JSONObject(extracted).toString()))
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
