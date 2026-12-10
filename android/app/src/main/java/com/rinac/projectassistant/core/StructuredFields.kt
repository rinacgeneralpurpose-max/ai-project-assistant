package com.rinac.projectassistant.core

/**
 * Conservative local-only field extraction from an English transcript.
 * Requires explicit field labels; uncertain numbers are not guessed.
 */
object StructuredFields {
    private val patterns = linkedMapOf(
        "Purchase Order" to listOf(
            Regex("""(?i)\b(?:purchase\s+order|p\s*o|po)\s*(?:no\.?|number|#|reference|ref|is|:)\s*[:#-]?\s*([a-z0-9][a-z0-9/._-]{2,30})""")
        ),
        "JTS Number" to listOf(
            Regex("""(?i)\b(?:j\s*t\s*s|jts)\s*(?:no\.?|number|#|id|is|:)\s*[:#-]?\s*([a-z0-9][a-z0-9/._-]{2,30})""")
        ),
        "ORIS Number" to listOf(
            Regex("""(?i)\b(?:o\s*r\s*i\s*s|oris)\s*(?:no\.?|number|#|id|is|:)\s*[:#-]?\s*([a-z0-9][a-z0-9/._-]{2,30})""")
        ),
        "PSS Number" to listOf(
            Regex("""(?i)\b(?:p\s*s\s*s|pss)\s*(?:no\.?|number|#|id|is|:)\s*[:#-]?\s*([a-z0-9][a-z0-9/._-]{2,30})""")
        ),
        "Offer Reference" to listOf(
            Regex("""(?i)\b(?:offer|quotation|quote)\s*(?:no\.?|number|#|reference|ref|is|:)\s*[:#-]?\s*([a-z0-9][a-z0-9/._-]{2,30})""")
        ),
        "Quoted Value" to listOf(
            Regex("""(?i)\b(?:offer|quotation|quote|order)\s*(?:value|amount|price|worth|of|is|:)\s*(?:rs\.?|inr|₹)?\s*([0-9][0-9,]*(?:\.[0-9]+)?)\s*(lakh|lakhs|crore|cr)?\b""")
        )
    )

    fun extract(text: String): Map<String, String> {
        val found = linkedMapOf<String, String>()
        for ((label, candidates) in patterns) {
            for (pattern in candidates) {
                val match = pattern.find(text) ?: continue
                val candidate = match.groupValues[1].trim(' ', '.', ',')
                // Common words that indicate uncertain/unsupplied values must not become IDs.
                if (candidate.lowercase() in setOf("pending", "received", "approved",
                        "awaited", "submitted", "unknown", "not", "yet")) continue
                if (candidate.isNotBlank()) {
                    found[label] = if (label == "Quoted Value")
                        candidate + match.groupValues.getOrNull(2)
                            ?.takeIf(String::isNotBlank)?.let { " $it" }.orEmpty()
                    else candidate
                    break
                }
            }
        }
        return found
    }

    fun summarize(fields: Map<String, String>): String =
        fields.entries.joinToString(" • ") { "${it.key}: ${it.value}" }
}
