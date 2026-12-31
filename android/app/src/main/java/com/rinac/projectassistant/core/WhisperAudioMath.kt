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

    fun cleanTranscript(raw: String): String =
        raw.replace(artifactRegex, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
}
