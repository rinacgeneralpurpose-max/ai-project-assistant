package com.rinac.projectassistant.core

import kotlin.math.sqrt

/**
 * Pure-Kotlin audio & transcript helpers for continuous on-device Whisper capture.
 */
object WhisperAudioMath {
    const val SAMPLE_RATE = 16_000
    const val VAD_WINDOW_SIZE = 512

    fun pcm16ToFloat(pcm: ShortArray, count: Int = pcm.size): FloatArray {
        val safeCount = count.coerceIn(0, pcm.size)
        return FloatArray(safeCount) { i ->
            (pcm[i] / 32768f).coerceIn(-1f, 1f)
        }
    }

    /** Normalized RMS level (0f..1f) scaled for speech visibility in the mic bar. */
    fun rmsLevel(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        for (sample in samples) {
            sum += sample * sample
        }
        val rms = sqrt(sum / samples.size).toFloat()
        return (rms * 5f).coerceIn(0f, 1f)
    }

    /**
     * Splits a long buffer into overlapping windows (default 25s window, 1s overlap)
     * as a safe fallback when Silero VAD is unavailable.
     */
    fun chunkWithOverlap(
        samples: FloatArray,
        windowSamples: Int = SAMPLE_RATE * 25,
        overlapSamples: Int = SAMPLE_RATE
    ): List<FloatArray> {
        if (samples.isEmpty()) return emptyList()
        if (samples.size <= windowSamples) return listOf(samples)
        val step = (windowSamples - overlapSamples).coerceAtLeast(1)
        val chunks = mutableListOf<FloatArray>()
        var start = 0
        while (start < samples.size) {
            val end = (start + windowSamples).coerceAtMost(samples.size)
            chunks += samples.copyOfRange(start, end)
            if (end >= samples.size) break
            start += step
        }
        return chunks
    }

    private val artifactRegex = Regex(
        """(?i)\[(?:blank_audio|silence|music|applause|laughter|noise|inaudible|speaking\s+foreign\s+language)\]""" +
        """|\((?:music|silence|applause|laughter|noise|inaudible|foreign\s+speech)\)""" +
        """|♪+"""
    )

    private val hallucinationPhraseRegex = Regex(
        """(?i)(?:\b(?:thank\s+you\s+for\s+watching|thanks\s+for\s+watching|please\s+subscribe|subscribe\s+to\s+(?:the|my|our)\s+channel|subtitles?\s+by\s+\S+|transcribed\s+by\s+\S+|www\.amara\.org|amara\.org)\b[.!]*)"""
    )

    private val repeatedWordRegex = Regex("""(?i)\b(\w+)(?:\s+\1){2,}\b""")
    private val repeatedSentenceRegex = Regex("""(?i)([^.!?]{4,60}[.!?]?)(?:\s+\1){2,}""")

    fun cleanTranscript(raw: String): String {
        var text = raw
            .replace(artifactRegex, " ")
            .replace(hallucinationPhraseRegex, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        // Collapse Whisper greedy-decoding loops ("thank you. thank you. thank you.").
        text = repeatedSentenceRegex.replace(text) { it.groupValues[1].trim() }
        text = repeatedWordRegex.replace(text) { it.groupValues[1] }
        return text.replace(Regex("""\s+"""), " ").trim()
    }
}
