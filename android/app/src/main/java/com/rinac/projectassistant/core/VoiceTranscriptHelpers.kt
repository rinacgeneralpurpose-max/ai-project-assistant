package com.rinac.projectassistant.core

import java.util.Locale

/**
 * Pure-Kotlin helpers to improve speech-to-text accuracy and Hinglish handling:
 * - Re-rank Android SpeechRecognizer N-best alternatives against domain terms and project names.
 * - Protect industrial acronyms and reference IDs during Hindi -> English ML Kit translation.
 * - Detect Romanized Hinglish so it is not corrupted by ML Kit's Devanagari Hindi model.
 */
object VoiceTranscriptHelpers {
    private val defaultDomainTerms = listOf(
        "ORIS", "JTS", "PSS", "BOQ", "PO", "PUF", "INR",
        "quotation", "purchase order", "advance payment", "site visit",
        "drawing approval", "deviation approval", "closing date",
        "follow-up", "negotiation", "general enquiry", "handover"
    )

    private val hinglishMarkers = setOf(
        "hai", "hain", "ho", "gaya", "gayi", "mil", "kar", "kiya", "diya",
        "nahi", "nahin", "abhi", "baki", "baaki", "mera", "hamara", "unka",
        "ka", "ki", "ke", "ko", "se", "mein", "aur", "ya", "bhej", "bheja"
    )

    private val protectedTokenRegex = Regex(
        """(?i)\b(?:ORIS|JTS|PSS|BOQ|PUF|INR|HVAC|R-assist|PO)(?:[-/\s]?\d+[A-Za-z0-9/._-]*)?\b""" +
        """|\b[A-Z]{2,6}-\d[A-Za-z0-9/._-]*\b""" +
        """|₹\s*\d[\d,]*(?:\.\d+)?"""
    )

    fun cleanBiasingVocabulary(projectNames: List<String>, maxItems: Int = 60): List<String> =
        (defaultDomainTerms + projectNames.map { it.replace(Regex("""(?i)^DEMO\s*[-–—:]\s*"""), "").trim() })
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(maxItems)

    /**
     * Picks the best N-best recognition candidate by preferring matches against
     * domain terms and known project names, breaking ties toward the recognizer's
     * top-ranked alternative.
     */
    fun selectBestCandidate(candidates: List<String>, vocabulary: List<String>): String? {
        val cleaned = candidates.map { it.trim() }.filter { it.isNotBlank() }
        if (cleaned.isEmpty()) return null
        if (cleaned.size == 1 || vocabulary.isEmpty()) return cleaned.first()
        val vocabTerms = vocabulary.map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.length >= 2 }
            .distinct()
        return cleaned.withIndex().maxByOrNull { (rank, text) ->
            val lower = text.lowercase(Locale.ROOT)
            val vocabScore = vocabTerms.count { term ->
                if (term.length <= 3 && term.all { it.isLetterOrDigit() }) {
                    Regex("""\b${Regex.escape(term)}\b""").containsMatchIn(lower)
                } else {
                    lower.contains(term)
                }
            }
            // Small rank tiebreaker favors the recognizer's own confidence ordering.
            vocabScore * 10 - rank
        }?.value
    }

    fun hasDevanagari(text: String): Boolean = text.any { it in '\u0900'..'\u097F' }

    fun looksLikeRomanizedHinglish(text: String): Boolean {
        if (hasDevanagari(text)) return false
        val tokens = text.lowercase(Locale.ROOT)
            .split(Regex("""[^a-z]+"""))
            .filter { it.isNotBlank() }
        return tokens.count { it in hinglishMarkers } >= 2
    }

    data class MaskedText(val text: String, val placeholders: Map<String, String>)

    fun protectDomainTokens(text: String): MaskedText {
        val placeholders = linkedMapOf<String, String>()
        var idx = 0
        val masked = protectedTokenRegex.replace(text) { match ->
            val key = "ZXQ${idx++}QXZ"
            placeholders[key] = match.value
            key
        }
        return MaskedText(masked, placeholders)
    }

    fun restoreDomainTokens(text: String, placeholders: Map<String, String>): String {
        var result = text
        for ((key, original) in placeholders) {
            result = result.replace(key, original, ignoreCase = true)
        }
        return result
    }

    private val phoneticCorrections = listOf(
        Regex("""(?i)\b(?:auris|aurus|horus|or\s+is)\b""") to "ORIS",
        Regex("""(?i)\b(?:o\s+r\s+i\s+s)\b""") to "ORIS",
        Regex("""(?i)\b(?:gts|jay\s+tee\s+ess|j\s+t\s+s)\b""") to "JTS",
        Regex("""(?i)\b(?:p\s+s\s+s|pee\s+ess\s+ess)\b""") to "PSS",
        Regex("""(?i)\b(?:b\s+o\s+q|be\s+okay|bee\s+oh\s+cue)\b""") to "BOQ",
        Regex("""(?i)\b(?:pee\s+oh)\b""") to "PO",
        Regex("""(?i)\b(?:puff\s+panel|puf\s+panel)\b""") to "PUF panel",
        Regex("""(?i)\b(?:h\s+vac|h\s+v\s+a\s+c)\b""") to "HVAC"
    )

    /**
     * Fixes frequent speech-engine misspellings of Rinac acronyms and restores
     * canonical spacing/casing for known local project/client names.
     */
    fun correctDomainTerms(text: String, projectNames: List<String> = emptyList()): String {
        var result = text
        for ((pattern, replacement) in phoneticCorrections) {
            result = pattern.replace(result, replacement)
        }
        val cleanedNames = projectNames
            .map { it.replace(Regex("""(?i)^DEMO\s*[-–—:]\s*"""), "").trim() }
            .filter { it.length >= 5 }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .sortedByDescending { it.length }
        for (canonical in cleanedNames) {
            // Allow optional spaces inside camel/compound names (e.g. "North Star Pharma" -> "Northstar Pharma").
            val compactPattern = canonical.replace(Regex("""\s+"""), "")
                .map { Regex.escape(it.toString()) }
                .joinToString("""\s*""")
            if (compactPattern.isNotBlank()) {
                val regex = Regex("""(?i)(?<![\p{L}\p{N}_])$compactPattern(?![\p{L}\p{N}_])""")
                result = regex.replace(result, Regex.escapeReplacement(canonical))
            }
        }
        return result.replace(Regex("""\s+"""), " ").trim()
    }
}
