package com.rinac.projectassistant.core

import org.junit.Assert.*
import org.junit.Test

class OfflineWhisperModelsTest {
    @Test fun hindiHinglishUsesAutoDetectTranslateToEnglish() {
        val cfg = OfflineWhisperModels.taskConfigFor("hi-IN")
        assertEquals("", cfg.language)
        assertEquals("translate", cfg.task)
    }

    @Test fun englishUsesExplicitTranscribe() {
        val cfg = OfflineWhisperModels.taskConfigFor("en-IN")
        assertEquals("en", cfg.language)
        assertEquals("transcribe", cfg.task)
    }

    @Test fun catalogContainsCompleteHttpsModelSets() {
        for (tier in WhisperModelTier.entries) {
            assertEquals(3, tier.files.size)
            assertTrue(tier.files.all { it.url.startsWith("https://") && it.expectedBytes > 0L })
            assertTrue(tier.totalBytes > 50_000_000L)
        }
        assertTrue(OfflineWhisperModels.vadAsset.url.startsWith("https://"))
        assertTrue(OfflineWhisperModels.vadAsset.expectedBytes > 100_000L)
    }

    @Test fun fallsBackToTinyOnUnknownTierId() {
        assertEquals(WhisperModelTier.TINY, WhisperModelTier.fromId(null))
        assertEquals(WhisperModelTier.TINY, WhisperModelTier.fromId("unknown"))
        assertEquals(WhisperModelTier.BASE, WhisperModelTier.fromId("base"))
        assertEquals(WhisperModelTier.SMALL, WhisperModelTier.fromId("small"))
    }

    @Test fun tierFilesMatchPrefixAndTotalBytes() {
        for (tier in WhisperModelTier.entries) {
            assertEquals(tier.encoderBytes + tier.decoderBytes + tier.tokensBytes, tier.totalBytes)
            assertTrue(tier.encoderFileName.startsWith(tier.filePrefix))
            assertTrue(tier.decoderFileName.startsWith(tier.filePrefix))
            assertTrue(tier.tokensFileName.startsWith(tier.filePrefix))
        }
        assertTrue(WhisperModelTier.SMALL.totalBytes > WhisperModelTier.BASE.totalBytes)
        assertTrue(WhisperModelTier.BASE.totalBytes > WhisperModelTier.TINY.totalBytes)
    }

    @Test fun taskConfigHandlesCaseAndEmptyLanguage() {
        assertEquals("transcribe", OfflineWhisperModels.taskConfigFor("EN").task)
        assertEquals("en", OfflineWhisperModels.taskConfigFor("en-US").language)
        assertEquals("translate", OfflineWhisperModels.taskConfigFor("").task)
        assertEquals("", OfflineWhisperModels.taskConfigFor("hi-IN").language)
    }
}
