package com.rinac.projectassistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
import com.rinac.projectassistant.core.SalesWorkflow
import com.rinac.projectassistant.data.ProjectRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManagementDemoDataTest {
    @Test fun syntheticPortfolioExercisesLeadOpportunityProjectAndLostOutcomes() = runBlocking {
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
    }
}
