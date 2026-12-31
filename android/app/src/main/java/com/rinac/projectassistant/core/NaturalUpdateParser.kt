package com.rinac.projectassistant.core

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class KnownProject(val id: String, val client: String, val name: String)

data class ParsedUpdate(
    val original: String,
    val projectId: String?,
    val dueDate: String?,
    val nextAction: String?,
    val taskCompletion: Boolean,
    val warnings: List<String>
) {
    val readyForLocalSave: Boolean get() = projectId != null && original.isNotBlank()
    val suggestedChanges: Map<String, String> get() = buildMap {
        if (original.isNotBlank()) put("Latest Update", original)
        if (dueDate != null) put("Next Due Date", dueDate)
        if (nextAction != null) put("Next Action", nextAction)
    }
}

/** Small, deterministic on-device parser. It never infers an unconfirmed project. */
object NaturalUpdateParser {
    private val words = mapOf(
        "one" to "1", "two" to "2", "three" to "3", "four" to "4",
        "five" to "5", "six" to "6", "seven" to "7", "eight" to "8",
        "nine" to "9", "ten" to "10", "एक" to "1", "दो" to "2",
        "तीन" to "3", "चार" to "4", "पाँच" to "5", "पांच" to "5"
    )
    private val projectPattern = Regex(
        """(?iu)(?:project\s*(?:id|number|no\.?|#)?|प्रोजेक्ट\s*(?:आईडी|नंबर|संख्या)?|परियोजना\s*(?:आईडी|नंबर)?)\s*[:#=-]?\s*(\d{1,8}|one|two|three|four|five|six|seven|eight|nine|ten|एक|दो|तीन|चार|पाँच|पांच)"""
    )
    private val actionPattern = Regex(
        """(?iu)(?:next\s*action|अगला\s*(?:काम|एक्शन|कार्य))\s*(?:is|है|:|-)?\s*([^,.;]+)"""
    )
    private val sendPattern = Regex("""(?iu)(?:\b(?:send|share|submit|call)\b|\bfollow\s+up\s+with\b|भेज(?:ना|ो|ें)?|कॉल\s*करो)\s+[^,.;]+""")
    private val completePattern = Regex("""(?iu)(?:\b(?:complete|completed|done|finish|finished)\b|पूरा\s*हो\s*गया|पूर्ण\s*करो|पूरा\s*करो)""")

    fun parse(text: String, knownProjects: List<KnownProject> = emptyList()): ParsedUpdate {
        val original = text.trim()
        val cleaned = normalizeDigits(original)
        val warnings = mutableListOf<String>()
        val explicit = projectPattern.findAll(cleaned).map {
            val token = it.groupValues[1].lowercase(Locale.ROOT)
            words[token] ?: token
        }.distinct().toList()
        val project = when {
            explicit.size > 1 -> { warnings += "Multiple Project IDs; choose one."; null }
            explicit.size == 1 -> explicit.single()
            else -> {
                val matches = knownProjects.filter { item ->
                    listOf(item.client, item.name).any { name ->
                        name.trim().length >= 4 && cleaned.contains(name.trim(), ignoreCase = true)
                    }
                }
                when (matches.size) {
                    1 -> matches.single().id
                    0 -> { warnings += "Project not identified; select a project."; null }
                    else -> { warnings += "Several projects match; select a project."; null }
                }
            }
        }
        val dates = SpokenDateParser.extract(cleaned)
        if (dates.ambiguous) warnings += "Multiple, ranged or invalid dates; confirm one date."
        val action = actionPattern.find(cleaned)?.groupValues?.get(1)?.trim()
            ?: sendPattern.find(cleaned)?.value?.trim()
        val safeAction = action?.takeIf { it.length in 3..300 }
        return ParsedUpdate(original, project, dates.value, safeAction,
            completePattern.containsMatchIn(cleaned), warnings)
    }

    private fun normalizeDigits(text: String) = buildString {
        text.forEach { char ->
            append(if (char in '०'..'९') ('0'.code + char.code - '०'.code).toChar() else char)
        }
    }
}

/** Extracts ONE real calendar date; ambiguous ranges and multiple dates are not guessed. */
object SpokenDateParser {
    data class Result(val value: String?, val ambiguous: Boolean, val relativeDate: Boolean = false)
    private val istZone = java.time.ZoneId.of("Asia/Kolkata")
    private val formatter = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT)
    private val months = mapOf(
        "january" to 1, "jan" to 1, "जनवरी" to 1,
        "february" to 2, "feb" to 2, "फरवरी" to 2, "फ़रवरी" to 2,
        "march" to 3, "mar" to 3, "मार्च" to 3,
        "april" to 4, "apr" to 4, "अप्रैल" to 4,
        "may" to 5, "मई" to 5,
        "june" to 6, "jun" to 6, "जून" to 6,
        "july" to 7, "jul" to 7, "जुलाई" to 7,
        "august" to 8, "aug" to 8, "अगस्त" to 8,
        "september" to 9, "sep" to 9, "सितंबर" to 9, "सितम्बर" to 9,
        "october" to 10, "oct" to 10, "अक्टूबर" to 10,
        "november" to 11, "nov" to 11, "नवंबर" to 11, "नवम्बर" to 11,
        "december" to 12, "dec" to 12, "दिसंबर" to 12, "दिसम्बर" to 12
    )
    private val days = mapOf("बीस" to 20, "पंद्रह" to 15, "पन्द्रह" to 15,
        "सोलह" to 16, "चौदह" to 14, "दस" to 10, "twentieth" to 20,
        "fifteenth" to 15, "sixteenth" to 16, "first" to 1)
    private val monthsPattern = months.keys.sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }
    private val named = Regex(
        """(?iu)(\d{1,2}(?:st|nd|rd|th)?|बीस|पंद्रह|पन्द्रह|सोलह|चौदह|दस|twentieth|fifteenth|sixteenth|first)\s+(?:of\s+)?($monthsPattern)\s*,?\s*(20\d{2})"""
    )
    private val monthFirst = Regex(
        """(?iu)($monthsPattern)\s+(\d{1,2}(?:st|nd|rd|th)?)\s*,?\s*(20\d{2})"""
    )
    private val numeric = Regex("""\b(\d{1,2})[/.-](\d{1,2})[/.-](20\d{2})\b""")
    private val iso = Regex("""\b(20\d{2})-(\d{1,2})-(\d{1,2})\b""")
    private val ranges = Regex(
        """(?iu)(?:\b\d{1,2}(?:st|nd|rd|th)?\s*(?:-|–|—|to|and|से|और)\s*\d{1,2}(?:st|nd|rd|th)?\s+(?:of\s+)?($monthsPattern)\b""" +
        """|\b($monthsPattern)\s+\d{1,2}(?:st|nd|rd|th)?\s*(?:-|–|—|to|and|से|और)\s*\d{1,2}(?:st|nd|rd|th)?\b""" +
        """|\b\d{1,2}/\d{1,2}/20\d{2}\s*(?:-|–|—|to|and|से|और)\s*\d{1,2}/\d{1,2}/20\d{2}\b)"""
    )
    private val weekdays = mapOf(
        "monday" to java.time.DayOfWeek.MONDAY,
        "tuesday" to java.time.DayOfWeek.TUESDAY,
        "wednesday" to java.time.DayOfWeek.WEDNESDAY,
        "thursday" to java.time.DayOfWeek.THURSDAY,
        "friday" to java.time.DayOfWeek.FRIDAY,
        "saturday" to java.time.DayOfWeek.SATURDAY,
        "sunday" to java.time.DayOfWeek.SUNDAY
    )
    private val nextWeekdayRegex = Regex(
        """(?iu)\bnext\s+(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b"""
    )

    private fun parseDayToken(raw: String): Int? {
        val cleaned = raw.lowercase(Locale.ROOT).replace(Regex("(?:st|nd|rd|th)$"), "")
        return cleaned.toIntOrNull() ?: days[cleaned]
    }

    private fun extractRelative(normalized: String, referenceDate: LocalDate): Result {
        val matches = mutableSetOf<LocalDate>()
        if (Regex("""(?iu)\b(?:day\s+after\s+tomorrow|parso)\b|परसों""").containsMatchIn(normalized)) {
            matches += referenceDate.plusDays(2)
        }
        val withoutDayAfter = normalized.replace(Regex("""(?iu)\bday\s+after\s+tomorrow\b"""), " ")
        if (Regex("""(?iu)\b(?:tomorrow|kal)\b|कल""").containsMatchIn(withoutDayAfter)) {
            matches += referenceDate.plusDays(1)
        }
        if (Regex("""(?iu)\b(?:today|aaj)\b|आज""").containsMatchIn(withoutDayAfter)) {
            matches += referenceDate
        }
        nextWeekdayRegex.findAll(withoutDayAfter).forEach { match ->
            val target = weekdays[match.groupValues[1].lowercase(Locale.ROOT)] ?: return@forEach
            val delta = ((target.value - referenceDate.dayOfWeek.value + 7) % 7).let {
                if (it == 0) 7 else it
            }
            matches += referenceDate.plusDays(delta.toLong())
        }
        return when (matches.size) {
            1 -> Result(matches.single().format(formatter), ambiguous = false, relativeDate = true)
            0 -> Result(null, ambiguous = false)
            else -> Result(null, ambiguous = true, relativeDate = true)
        }
    }

    fun extract(text: String, referenceDate: LocalDate = LocalDate.now(istZone)): Result {
        val normalized = buildString {
            text.forEach { ch ->
                append(if (ch in '०'..'९') ('0'.code + ch.code - '०'.code).toChar() else ch)
            }
        }
        if (ranges.containsMatchIn(normalized)) return Result(null, true)
        val dates = mutableSetOf<LocalDate>()
        var invalid = false
        fun add(day: Int, month: Int, year: Int) {
            try {
                require(year in 2000..2099)
                dates += LocalDate.of(year, month, day)
            } catch (_: Exception) { invalid = true }
        }
        iso.findAll(normalized).forEach {
            add(it.groupValues[3].toInt(), it.groupValues[2].toInt(), it.groupValues[1].toInt())
        }
        numeric.findAll(normalized).forEach {
            add(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt())
        }
        named.findAll(normalized).forEach {
            val d = parseDayToken(it.groupValues[1])
            val m = months[it.groupValues[2].lowercase(Locale.ROOT)]
            if (d == null || m == null) invalid = true else add(d, m, it.groupValues[3].toInt())
        }
        monthFirst.findAll(normalized).forEach {
            val m = months[it.groupValues[1].lowercase(Locale.ROOT)]
            val d = parseDayToken(it.groupValues[2])
            if (d == null || m == null) invalid = true else add(d, m, it.groupValues[3].toInt())
        }
        if (!invalid && dates.isEmpty()) {
            return extractRelative(normalized, referenceDate)
        }
        val result = dates.singleOrNull()?.format(formatter)
        return Result(if (invalid) null else result, invalid || dates.size > 1)
    }
}
