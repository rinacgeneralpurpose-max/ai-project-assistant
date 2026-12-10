package com.rinac.projectassistant.core

/** One actionable question for the next incomplete task, entirely on device. */
object LocalGuidance {
    private val questions = mapOf(
        SalesWorkflow.LEAD to listOf(
            "Has the initial customer response been sent?",
            "What is the exact scope of work?",
            "Have site and work details been received?",
            "What is the expected closing date?",
            "Is the customer proceeding with the project or making a general enquiry?"
        ),
        SalesWorkflow.OPPORTUNITY to listOf(
            "Has the site visit been completed?",
            "Have the BOQ and drawings been received?",
            "Has the PSS been created?",
            "Has the offer been submitted?",
            "Is follow-up or offer revision pending?",
            "Have commercial negotiations been completed?",
            "Is the order confirmed or lost?",
            "Is final drawing approval needed and complete?",
            "Has the purchase order been received?",
            "Has the advance payment been received?"
        ),
        SalesWorkflow.PROJECT to listOf(
            "Are PO, advance and drawing approval details complete?",
            "Is deviation approval required and obtained?",
            "Has ORIS been generated?",
            "Has the concerned person approved ORIS?",
            "Has the JTS project number been issued?"
        )
    )

    fun question(stage: String, pendingTitles: List<String>): String? {
        if (stage in listOf(SalesWorkflow.GENERAL, SalesWorkflow.LOST,
                SalesWorkflow.HANDOVER)) return null
        val templates = SalesWorkflow.templates.filter { it.stage == stage }
        val first = templates.firstOrNull { it.title in pendingTitles } ?: return null
        return questions[stage]?.getOrNull(first.index - 1)
    }
}
