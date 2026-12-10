package com.rinac.projectassistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.provider.MediaStore
import com.rinac.projectassistant.core.SalesWorkflow
import com.rinac.projectassistant.data.ProjectRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManagementDemoDataTest {
    @Test fun syntheticPortfolioExercisesLeadOpportunityProjectAndLostOutcomes() {
        runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repository = ProjectRepository(context)
        val count = repository.seedEvaluationData()
        assertTrue(count in 0..4)
        val projects = repository.projects.first { rows ->
            listOf("DEMO - Northstar Pharma", "DEMO - GreenLeaf Foods",
                "DEMO - Summit Cold Chain", "DEMO - Meridian Logistics")
                .all { demo -> rows.any { it.client == demo } }
        }
        val stages = projects.associate { it.client to it.stage }
        assertEquals(SalesWorkflow.OPPORTUNITY, stages["DEMO - Northstar Pharma"])
        assertEquals(SalesWorkflow.LEAD, stages["DEMO - GreenLeaf Foods"])
        assertEquals(SalesWorkflow.PROJECT, stages["DEMO - Summit Cold Chain"])
        assertEquals(SalesWorkflow.LOST, stages["DEMO - Meridian Logistics"])
        val ids = projects.filter { it.client.startsWith("DEMO - ") }.map { it.id }.toSet()
        val tasks = repository.allTasks.first { rows ->
            ids.all { id -> rows.count { it.projectId == id } == 20 }
        }
        assertEquals(80, tasks.count { it.projectId in ids })
        assertTrue(tasks.any { it.projectId in ids && it.status == "complete" })
        assertTrue(tasks.any { it.projectId in ids && it.status == "locked" })
        assertTrue(repository.updates.first().any { it.projectId in ids })
        // Save a real Android-emulator dashboard capture in public Pictures.
        // This survives Gradle's app uninstallation after instrumentation.
        try {
            val instrument = InstrumentationRegistry.getInstrumentation()
            instrument.runOnMainSync {
                context.startActivity(Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            instrument.waitForIdleSync()
            Thread.sleep(2000)
            val image = instrument.uiAutomation.takeScreenshot()
            if (image != null) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "rinac-actual-dashboard.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/RinacPilot")
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use {
                        image.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
            }
        } catch (error: Exception) {
            android.util.Log.w("ManagementDemoTest",
                "Emulator screenshot is optional: " + error.message)
        }
        }
    }
}
