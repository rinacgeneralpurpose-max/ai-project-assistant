package com.rinac.projectassistant.core

/** A single active reminder at a time, while retaining all 20 predefined tasks. */
object SequentialTaskFlow {
    val finished = setOf("complete", "not_applicable")
    val terminal = setOf(SalesWorkflow.GENERAL, SalesWorkflow.LOST, SalesWorkflow.HANDOVER)

    // Mandatory customer decisions or receipts must be verified explicitly.
    fun requiresExplicitConfirmation(stage: String, index: Int): Boolean =
        (stage == SalesWorkflow.LEAD && index == 5) ||
        (stage == SalesWorkflow.OPPORTUNITY && index in setOf(7, 9, 10)) ||
        (stage == SalesWorkflow.PROJECT && index == 5)

    data class Entry(val index: Int, val status: String)
    data class Planned(val index: Int, val status: String)

    /** Completing step N carries every preceding non-gated step with it. */
    fun advance(
        stage: String,
        entries: List<Entry>,
        explicitlyCompleted: Set<Int>,
        markWholeStage: Boolean = false
    ): List<Planned> {
        val maxIndex = if (markWholeStage) entries.maxOfOrNull { it.index } ?: 0
            else explicitlyCompleted.maxOrNull() ?: 0
        val changed = entries.map { entry ->
            when {
                entry.status in finished || entry.status == "closed" -> entry
                entry.index in explicitlyCompleted -> entry.copy(status = "complete")
                entry.index <= maxIndex &&
                    !requiresExplicitConfirmation(stage, entry.index) -> entry.copy(status = "complete")
                else -> entry
            }
        }
        val firstPending = changed.firstOrNull { it.status !in finished &&
            it.status != "closed" }?.index
        return changed.map { entry ->
            val s = when {
                entry.status in finished || entry.status == "closed" -> entry.status
                entry.index == firstPending -> "pending"
                else -> "queued"
            }
            Planned(entry.index, s)
        }
    }
}
