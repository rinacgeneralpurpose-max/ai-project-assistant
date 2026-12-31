package com.rinac.projectassistant.core

import org.junit.Assert.*
import org.junit.Test

class VoiceTranscriptHelpersTest {
    @Test fun selectsCandidateMatchingDomainVocabularyAndProjects() {
        val vocab = VoiceTranscriptHelpers.cleanBiasingVocabulary(
            listOf("DEMO - Northstar Pharma", "GreenLeaf Foods")
        )
        assertTrue(vocab.contains("Northstar Pharma"))
        assertFalse(vocab.any { it.startsWith("DEMO -") })

        val picked = VoiceTranscriptHelpers.selectBestCandidate(
            listOf("north star pharma or is approved", "Northstar Pharma ORIS approved"),
            vocab
        )
        assertEquals("Northstar Pharma ORIS approved", picked)
    }

    @Test fun detectsRomanizedHinglishButNotDevanagariOrPureEnglish() {
        assertTrue(VoiceTranscriptHelpers.looksLikeRomanizedHinglish(
            "Northstar ka PO mil gaya hai"
        ))
        assertFalse(VoiceTranscriptHelpers.looksLikeRomanizedHinglish(
            "नॉर्थस्टार का पीओ मिल गया है"
        ))
        assertFalse(VoiceTranscriptHelpers.looksLikeRomanizedHinglish(
            "Northstar purchase order received and advance payment confirmed"
        ))
    }

    @Test fun protectsAndRestoresAcronymsAndIdsAcrossTranslation() {
        val masked = VoiceTranscriptHelpers.protectDomainTokens(
            "ORIS-2026 और JTS-102 मिल गया, PO-44 भी प्राप्त"
        )
        assertFalse(masked.text.contains("ORIS-2026"))
        assertFalse(masked.text.contains("JTS-102"))
        assertFalse(masked.text.contains("PO-44"))
        val restored = VoiceTranscriptHelpers.restoreDomainTokens(
            masked.text.lowercase(), masked.placeholders
        )
        assertTrue(restored.contains("ORIS-2026"))
        assertTrue(restored.contains("JTS-102"))
        assertTrue(restored.contains("PO-44"))
    }

    @Test fun correctsPhoneticAcronymsAndKnownProjectNames() {
        val corrected = VoiceTranscriptHelpers.correctDomainTerms(
            "north star pharma auris approved, gts pending, be okay shared, puff panel quoted",
            listOf("DEMO - Northstar Pharma")
        )
        assertTrue(corrected.contains("Northstar Pharma"))
        assertTrue(corrected.contains("ORIS approved"))
        assertTrue(corrected.contains("JTS pending"))
        assertTrue(corrected.contains("BOQ shared"))
        assertTrue(corrected.contains("PUF panel quoted"))
    }

    @Test fun cleansAndCapsBiasingVocabulary() {
        val many = (1..80).map { "DEMO - Client $it" } + listOf("client 1", "a", "")
        val vocab = VoiceTranscriptHelpers.cleanBiasingVocabulary(many, maxItems = 30)
        assertEquals(30, vocab.size)
        assertFalse(vocab.any { it.startsWith("DEMO -") })
        assertEquals(vocab.size, vocab.distinctBy { it.lowercase() }.size)
    }

    @Test fun selectBestCandidateHandlesEmptySingleAndTieBreaking() {
        assertNull(VoiceTranscriptHelpers.selectBestCandidate(emptyList(), listOf("ORIS")))
        assertEquals("only", VoiceTranscriptHelpers.selectBestCandidate(listOf("only"), listOf("ORIS")))
        assertEquals(
            "first choice",
            VoiceTranscriptHelpers.selectBestCandidate(
                listOf("first choice", "second choice"), listOf("ORIS")
            )
        )
    }

    @Test fun correctsProjectNamesContainingRegexSpecialCharacters() {
        val corrected = VoiceTranscriptHelpers.correctDomainTerms(
            "update for a&b (india) and or is submitted",
            listOf("A&B (India)")
        )
        assertTrue(corrected.contains("A&B (India)"))
        assertTrue(corrected.contains("ORIS submitted"))
    }

    @Test fun restoresDomainTokensWithEmptyPlaceholders() {
        assertEquals("hello world", VoiceTranscriptHelpers.restoreDomainTokens("hello world", emptyMap()))
    }
}
