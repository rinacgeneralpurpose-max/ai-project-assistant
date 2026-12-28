package com.rinac.projectassistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTranscriptAccumulatorTest {
    @Test fun combinesMultipleSpeechSessions() {
        val a = VoiceTranscriptAccumulator()
        a.addFinal("Sun Pharma site visit completed")
        a.addFinal("Offer submitted today")
        assertEquals("Sun Pharma site visit completed Offer submitted today", a.text)
    }

    @Test fun eliminatesEntireDuplicateSession() {
        val a = VoiceTranscriptAccumulator()
        a.addFinal("Customer was contacted")
        a.addFinal("Customer was contacted")
        assertEquals("Customer was contacted", a.text)
    }

    @Test fun trimsOverlappingWords() {
        val a = VoiceTranscriptAccumulator()
        a.addFinal("Sun Pharma site visit")
        a.addFinal("site visit completed yesterday")
        assertEquals("Sun Pharma site visit completed yesterday", a.text)
    }

    @Test fun acceptsHindiAndEnglishSegments() {
        val a = VoiceTranscriptAccumulator()
        a.addFinal("Sun Pharma का")
        a.addFinal("site visit completed")
        assertEquals("Sun Pharma का site visit completed", a.text)
    }

    @Test fun resetsOnNewRecording() {
        val a = VoiceTranscriptAccumulator()
        a.addFinal("Old words")
        a.clear()
        a.addFinal("New words")
        assertEquals("New words", a.text)
    }

    @Test fun acceptsBlankResultWithoutAddingText() {
        val a = VoiceTranscriptAccumulator()
        a.addFinal("One item")
        a.addFinal(" ")
        assertEquals("One item", a.text)
    }
}
