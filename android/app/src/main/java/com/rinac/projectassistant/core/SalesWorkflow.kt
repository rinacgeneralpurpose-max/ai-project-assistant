package com.rinac.projectassistant.core

/**
 * Deterministic, fully local sales workflow.
 * Future stages are seeded as locked, not actionable until the gateway is satisfied.
 * No user-entered IDs; task keys are stable per project/stage/index.
 */
object SalesWorkflow {
    const val LEAD = "Lead / Enquiry"
    const val OPPORTUNITY = "Opportunity"
    const val PROJECT = "Project"
    const val GENERAL = "General Enquiry"
    const val LOST = "Closed Lost"
    const val HANDOVER = "Sales Handover Complete"

    data class Template(val stage: String, val index: Int, val title: String, val optional: Boolean = false)
    val templates: List<Template> = listOf(
        Template(LEAD, 1, "First response"),
        Template(LEAD, 2, "Defining scope of work"),
        Template(LEAD, 3, "Getting details of work and site"),
        Template(LEAD, 4, "Expected closing date"),
        Template(LEAD, 5, "Classify lead: opportunity or general enquiry"),
        Template(OPPORTUNITY, 1, "Site visit"),
        Template(OPPORTUNITY, 2, "BOQ / drawing from client"),
        Template(OPPORTUNITY, 3, "PSS creation"),
        Template(OPPORTUNITY, 4, "Offer submission"),
        Template(OPPORTUNITY, 5, "Follow-up or revision"),
        Template(OPPORTUNITY, 6, "Negotiations"),
        Template(OPPORTUNITY, 7, "Order received or lost"),
        Template(OPPORTUNITY, 8, "Final drawing approval", optional = true),
        Template(OPPORTUNITY, 9, "Purchase receipt"),
        Template(OPPORTUNITY, 10, "Order advance payment receipt"),
        Template(PROJECT, 1, "Collect purchase order, advance payment details and drawing approval"),
        Template(PROJECT, 2, "Advance deviation approval", optional = true),
        Template(PROJECT, 3, "Generate ORIS"),
        Template(PROJECT, 4, "Track ORIS approval"),
        Template(PROJECT, 5, "Obtain JTS number (project ID)")
    )
    private val completedLatin = listOf(
        "received", "done", "completed", "finished", "submitted", "sent",
        "approved", "responded", "visited", "confirmed", "finalized",
        "generated", "collected", "shared", "defined", "set"
    )
    private val completedDevanagari = listOf(
        "हो गया", "मिल गया", "कर दिया", "भेज दिया", "किया",
        "मिल गई", "हो गई", "आ गया", "आ गई", "प्राप्त"
    )
    private val completedLatinRegex = Regex(
        """(?i)\b(?:${completedLatin.joinToString("|") { Regex.escape(it) }})\b"""
    )
    private val negationRegex = Regex(
        """(?i)(?:\b(?:not|yet|pending|never|no|none|neither|without|cannot|didn't|didnt|haven't|havent|hasn't|hasnt|isn't|isnt|wasn't|wasnt|won't|wont|can't|cant|couldn't|shouldn't|wouldn't|doesn't|don't)\b|अभी नहीं|नहीं मिला|नहीं हुआ|नहीं हुई|नहीं आया|नहीं आई|बाकी|रुका|पेंडिंग)"""
    )
    private fun hasAny(text: String, vararg terms: String): Boolean =
        terms.any { text.contains(it, ignoreCase = true) }
    private fun isAffirmative(text: String): Boolean =
        (completedLatinRegex.containsMatchIn(text) ||
            completedDevanagari.any { text.contains(it, ignoreCase = true) }) &&
            !negationRegex.containsMatchIn(text)

    data class Decision(
        val nextStage: String?,
        val complete: Set<Pair<String, Int>> = emptySet(),
        val skip: Set<Pair<String, Int>> = emptySet(),
        val note: String? = null
    )

    /** Only explicit outcomes advance stages; a mention of quotation is not enough. */
    fun interpret(text: String, currentStage: String, completedTasks: Set<Pair<String, Int>>): Decision {
        val t = text.lowercase()
        val clauses = t.split(Regex("(?iu)[,;।.!]|\\b(?:but|however|लेकिन|परंतु)\\b"))
            .map(String::trim).filter(String::isNotBlank)
        fun positiveFor(vararg phrases: String): Boolean = clauses.any { clause ->
            phrases.any { clause.contains(it, ignoreCase = true) } && isAffirmative(clause)
        }
        if (currentStage in listOf(GENERAL, LOST, HANDOVER)) return Decision(null, note = "Closed record")
        if (currentStage == LEAD) {
            if (hasAny(t, "general enquiry", "general inquiry", "general information", "सामान्य जानकारी", "जनरल इन्क्वायरी"))
                return Decision(GENERAL, setOf(LEAD to 5), note = "General enquiry: closed at lead")
            if (hasAny(t, "interested to proceed", "interested in starting", "convert to opportunity",
                    "lead converted", "काम शुरू करना", "इंटरेस्टेड है", "आगे बढ़ना चाहते"))
                return Decision(OPPORTUNITY, setOf(LEAD to 5), note = "Lead converted to opportunity")
        }
        if (currentStage == OPPORTUNITY) {
            if (hasAny(t, "order lost", "lost opportunity", "closed lost", "ऑर्डर नहीं मिला", "डील हार"))
                return Decision(LOST, setOf(OPPORTUNITY to 7), note = "Opportunity closed lost")
            val po = completedTasks.contains(OPPORTUNITY to 9) ||
                positiveFor("po received", "purchase order received", "po मिल गया", "परचेज ऑर्डर मिल")
            val advance = completedTasks.contains(OPPORTUNITY to 10) ||
                positiveFor("advance received", "advance payment received", "advance paid",
                    "एडवांस मिल गया", "एडवांस आ गया", "अग्रिम भुगतान")
            val matched = buildSet {
                if (po) add(OPPORTUNITY to 9)
                if (advance) add(OPPORTUNITY to 10)
                val confirmed = positiveFor("order confirmed", "order booked",
                    "sales order received", "ऑर्डर कन्फर्म", "ऑर्डर मिल गया") ||
                    clauses.any { clause ->
                        clause.contains("order received") &&
                            !clause.contains("purchase order received") &&
                            isAffirmative(clause)
                    }
                if (confirmed) add(OPPORTUNITY to 7)
            }
            val orderConfirmed = matched.contains(OPPORTUNITY to 7) ||
                completedTasks.contains(OPPORTUNITY to 7)
            val move = if (po && advance && orderConfirmed) PROJECT else null
            val message = if (orderConfirmed && move == null)
                "Project stage blocked: purchase order and advance payment are required" else null
            if (matched.isNotEmpty() || message != null) return Decision(move, matched, note = message)
        }
        val stage = currentStage
        val matching = when (stage) {
            LEAD -> listOf(
                1 to listOf("first response", "responded", "पहला जवाब", "पहला रिप्लाई"),
                2 to listOf("scope defined", "scope finalized", "स्कोप तय"),
                3 to listOf("site details received", "work details received", "साइट डिटेल"),
                4 to listOf("closing date confirmed", "expected closing date", "क्लोजिंग डेट"))
            OPPORTUNITY -> listOf(
                1 to listOf("site visit", "site visited", "साइट विजिट"),
                2 to listOf("boq", "drawing received", "ड्रॉइंग मिल"),
                3 to listOf("pss", "पीएसएस"),
                4 to listOf("offer", "quotation", "ऑफर", "कोटेशन"),
                5 to listOf("follow-up", "follow up", "revision", "फॉलोअप"),
                6 to listOf("negotiation", "नेगोशिएशन"),
                8 to listOf("final drawing", "final dwg", "फाइनल ड्रॉइंग"))
            PROJECT -> listOf(
                1 to listOf("po details", "advance details", "drawing approval", "ड्रॉइंग अप्रूवल"),
                2 to listOf("deviation approval", "डिविएशन"),
                3 to listOf("oris generated", "oris created", "ओरिस"),
                4 to listOf("oris approval", "oris approved", "ओरिस अप्रूवल"),
                5 to listOf("jts number", "jts generated", "jts received", "जेटीएस"))
            else -> emptyList()
        }
        val done = matching.filter { (_, keys) ->
            clauses.any { clause ->
                isAffirmative(clause) && keys.any { clause.contains(it, ignoreCase = true) }
            }
        }.map { stage to it.first }.toSet()
        if (stage == PROJECT && done.contains(PROJECT to 5)) {
            return Decision(HANDOVER, done, note = "JTS received; sales team's role complete")
        }
        val skip = if (hasAny(t, "not applicable", "n/a", "लागू नहीं")) {
            when {
                stage == OPPORTUNITY && hasAny(t, "drawing", "dwg", "ड्रॉइंग") ->
                    setOf(OPPORTUNITY to 8)
                stage == PROJECT && hasAny(t, "deviation", "डिविएशन") ->
                    setOf(PROJECT to 2)
                else -> emptySet()
            }
        } else emptySet()
        return Decision(null, done, skip)
    }
}
