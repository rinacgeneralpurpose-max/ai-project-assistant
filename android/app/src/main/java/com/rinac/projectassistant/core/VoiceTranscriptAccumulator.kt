package com.rinac.projectassistant.core

/** Keeps speech segments in one transcript without duplicating repeated recognizer results. */
class VoiceTranscriptAccumulator {
    private val segments = mutableListOf<String>()

    val text: String get() = segments.joinToString(" ").trim()
    val isEmpty: Boolean get() = segments.isEmpty()

    fun clear() = segments.clear()

    fun addFinal(result: String): String {
        val spoken = result.trim().replace(Regex("\\s+"), " ")
        if (spoken.isBlank()) return text
        if (segments.isEmpty()) {
            segments.add(spoken)
            return text
        }
        val existing = text
        if (existing.equals(spoken, ignoreCase = true) ||
            existing.endsWith(spoken, ignoreCase = true)) return text
        val lastWords = existing.split(" ")
        val newWords = spoken.split(" ")
        val length = minOf(lastWords.size, newWords.size, 15)
        val overlap = (length downTo 1).firstOrNull { count ->
            lastWords.takeLast(count).map(String::lowercase) ==
                newWords.take(count).map(String::lowercase)
        } ?: 0
        val suffix = newWords.drop(overlap).joinToString(" ")
        if (suffix.isNotBlank()) segments.add(suffix)
        return text
    }
}
