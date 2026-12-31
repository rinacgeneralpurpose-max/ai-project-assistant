package com.rinac.projectassistant.core

import org.junit.Assert.*
import org.junit.Test

class WhisperAudioMathTest {
    @Test fun convertsPcm16ToNormalizedFloats() {
        val pcm = shortArrayOf(0, Short.MAX_VALUE, Short.MIN_VALUE)
        val floats = WhisperAudioMath.pcm16ToFloat(pcm)
        assertEquals(3, floats.size)
        assertEquals(0f, floats[0], 0.0001f)
        assertTrue(floats[1] in 0.99f..1f)
        assertEquals(-1f, floats[2], 0.0001f)
    }

    @Test fun computesRmsLevelWithinUnitBounds() {
        assertEquals(0f, WhisperAudioMath.rmsLevel(FloatArray(512)), 0.0001f)
        val loud = FloatArray(512) { 0.8f }
        assertEquals(1f, WhisperAudioMath.rmsLevel(loud), 0.0001f)
        val soft = FloatArray(512) { 0.05f }
        assertTrue(WhisperAudioMath.rmsLevel(soft) in 0.1f..0.4f)
    }

    @Test fun chunksLongAudioWithOverlap() {
        val total = WhisperAudioMath.SAMPLE_RATE * 55
        val audio = FloatArray(total) { it.toFloat() }
        val chunks = WhisperAudioMath.chunkWithOverlap(audio)
        assertEquals(3, chunks.size)
        assertEquals(WhisperAudioMath.SAMPLE_RATE * 25, chunks[0].size)
        assertEquals(chunks[0][WhisperAudioMath.SAMPLE_RATE * 24], chunks[1][0], 0.0001f)
    }

    @Test fun cleansWhisperBlankAndNoiseArtifacts() {
        assertEquals(
            "Northstar PO received",
            WhisperAudioMath.cleanTranscript("  [BLANK_AUDIO] Northstar (music) PO received ♪  [silence] ")
        )
    }

    @Test fun removesHallucinationsAndCollapsesRepetitionLoops() {
        assertEquals(
            "PO received.",
            WhisperAudioMath.cleanTranscript("PO received. Thank you for watching! Please subscribe.")
        )
        assertEquals(
            "thank you.",
            WhisperAudioMath.cleanTranscript("thank you. thank you. thank you. thank you.")
        )
        assertEquals(
            "confirmed",
            WhisperAudioMath.cleanTranscript("confirmed confirmed confirmed confirmed")
        )
    }

    @Test fun handlesPartialPcmCountAndChunkBoundaries() {
        val pcm = shortArrayOf(16384, -16384, 32767)
        val partial = WhisperAudioMath.pcm16ToFloat(pcm, count = 2)
        assertEquals(2, partial.size)
        assertEquals(0.5f, partial[0], 0.001f)
        assertEquals(-0.5f, partial[1], 0.001f)

        assertTrue(WhisperAudioMath.chunkWithOverlap(FloatArray(0)).isEmpty())
        val exact = FloatArray(WhisperAudioMath.SAMPLE_RATE * 25)
        assertEquals(1, WhisperAudioMath.chunkWithOverlap(exact).size)
    }

    @Test fun preservesNormalTwoWordRepetition() {
        assertEquals("very very good", WhisperAudioMath.cleanTranscript("very very good"))
    }
}
