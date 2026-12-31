package com.rinac.projectassistant

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rinac.projectassistant.core.OfflineWhisperModels
import com.rinac.projectassistant.core.WhisperModelTier
import com.rinac.projectassistant.data.LocalBackup
import com.rinac.projectassistant.data.LocalDb
import com.rinac.projectassistant.data.ProjectRow
import com.rinac.projectassistant.data.TaskRow
import com.rinac.projectassistant.data.UpdateRow
import com.rinac.projectassistant.voice.OfflineWhisperModelManager
import com.rinac.projectassistant.voice.VoiceEngine
import com.rinac.projectassistant.voice.VoiceEnginePrefs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class VoiceAndBackupIntegrationTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test fun voiceEnginePrefsPersistEngineAndWhisperTier() {
        val originalEngine = VoiceEnginePrefs.engine(context)
        val originalTier = VoiceEnginePrefs.whisperTier(context)
        try {
            VoiceEnginePrefs.setEngine(context, VoiceEngine.WHISPER)
            VoiceEnginePrefs.setWhisperTier(context, WhisperModelTier.SMALL)
            assertEquals(VoiceEngine.WHISPER, VoiceEnginePrefs.engine(context))
            assertEquals(WhisperModelTier.SMALL, VoiceEnginePrefs.whisperTier(context))

            VoiceEnginePrefs.setEngine(context, VoiceEngine.ANDROID)
            VoiceEnginePrefs.setWhisperTier(context, WhisperModelTier.BASE)
            assertEquals(VoiceEngine.ANDROID, VoiceEnginePrefs.engine(context))
            assertEquals(WhisperModelTier.BASE, VoiceEnginePrefs.whisperTier(context))
        } finally {
            VoiceEnginePrefs.setEngine(context, originalEngine)
            VoiceEnginePrefs.setWhisperTier(context, originalTier)
        }
    }

    @Test fun modelManagerValidatesCompletenessAndDeletesOnlyTargetTier() {
        val manager = OfflineWhisperModelManager(context)
        val vad = manager.vadFile()
        val tinyDir = manager.tierDir(WhisperModelTier.TINY)
        val baseDir = manager.tierDir(WhisperModelTier.BASE)
        try {
            manager.deleteTier(WhisperModelTier.TINY)
            manager.deleteTier(WhisperModelTier.BASE)
            vad.delete()
            assertFalse(manager.isReady(WhisperModelTier.TINY))
            assertNull(manager.modelPaths(WhisperModelTier.TINY))

            // Populate VAD + full-sized placeholder files using RandomAccessFile (sparse/fast).
            vad.parentFile?.mkdirs()
            java.io.RandomAccessFile(vad, "rw").use { it.setLength(OfflineWhisperModels.VAD_EXPECTED_BYTES) }
            tinyDir.mkdirs()
            WhisperModelTier.TINY.files.forEach { asset ->
                java.io.RandomAccessFile(File(tinyDir, asset.fileName), "rw").use {
                    it.setLength(asset.expectedBytes)
                }
            }
            assertTrue(manager.isReady(WhisperModelTier.TINY))
            assertNotNull(manager.modelPaths(WhisperModelTier.TINY))

            // Truncated file fails the 98% completeness check.
            baseDir.mkdirs()
            WhisperModelTier.BASE.files.forEach { asset ->
                java.io.RandomAccessFile(File(baseDir, asset.fileName), "rw").use {
                    it.setLength(asset.expectedBytes / 2)
                }
            }
            assertFalse(manager.isReady(WhisperModelTier.BASE))

            // Deleting TINY keeps VAD intact.
            manager.deleteTier(WhisperModelTier.TINY)
            assertFalse(manager.isReady(WhisperModelTier.TINY))
            assertTrue(manager.isVadReady())
        } finally {
            manager.deleteTier(WhisperModelTier.TINY)
            manager.deleteTier(WhisperModelTier.BASE)
            vad.delete()
        }
    }

    @Test fun localBackupRoundTripsSourceAndSkipsDuplicateIds() = runBlocking {
        val db = LocalDb.get(context)
        val dao = db.dao()
        val suffix = UUID.randomUUID().toString()
        val projectId = "test-proj-$suffix"
        val taskId = "test-task-$suffix"
        val updateId = "test-upd-$suffix"
        val backupFile = File(context.cacheDir, "backup-$suffix.json")

        dao.putProject(ProjectRow(projectId, "Backup Test Co", "Backup Test Co", "Lead / Enquiry", source = "server"))
        dao.putTask(TaskRow(taskId, projectId, "First response", "Lead / Enquiry", status = "queued"))
        dao.putUpdate(UpdateRow(updateId, projectId, "Initial test note", "01/01/2027", "Call client", rawSpeech = "Raw"))

        val uri = Uri.fromFile(backupFile)
        try {
            LocalBackup.export(context, uri)
            assertTrue(backupFile.length() > 100L)

            // Re-importing into the same DB skips duplicates cleanly.
            val dupResult = LocalBackup.import(context, uri)
            assertEquals(0, dupResult.projects)
            assertEquals(0, dupResult.tasks)
            assertEquals(0, dupResult.updates)

            // Verify server source survived in the JSON payload.
            val json = backupFile.readText()
            assertTrue(json.contains(projectId))
            assertTrue(json.contains("\"source\": \"server\""))
            assertTrue(json.contains("\"status\": \"queued\""))
        } finally {
            backupFile.delete()
        }
    }
}
