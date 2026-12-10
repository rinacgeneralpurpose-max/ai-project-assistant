package com.rinac.projectassistant.core

import org.junit.Assert.*
import org.junit.Test

class SequentialTaskFlowTest {
    @Test fun leadStartsWithSingleReminder() {
        val plan = SequentialTaskFlow.advance(SalesWorkflow.LEAD,
            (1..5).map { SequentialTaskFlow.Entry(it, "pending") }, emptySet())
        assertEquals("pending", plan.first().status)
        assertEquals(listOf("pending", "queued", "queued", "queued", "queued"),
            plan.map { it.status })
    }
    @Test fun completingStepThreeAutomaticallyCompletesOneAndTwo() {
        val plan = SequentialTaskFlow.advance(SalesWorkflow.LEAD,
            (1..5).map { SequentialTaskFlow.Entry(it, "queued") }, setOf(3))
        assertEquals(listOf("complete", "complete", "complete", "pending", "queued"),
            plan.map { it.status })
    }
    @Test fun stageCompletionNeedsExplicitLeadClassification() {
        val plan = SequentialTaskFlow.advance(SalesWorkflow.LEAD,
            (1..5).map { SequentialTaskFlow.Entry(it, "queued") }, emptySet(), markWholeStage = true)
        assertEquals(listOf("complete", "complete", "complete", "complete", "pending"),
            plan.map { it.status })
    }
    @Test fun advancePaymentDoesNotFalselyVerifyPurchaseOrderOrOrderDecision() {
        val plan = SequentialTaskFlow.advance(SalesWorkflow.OPPORTUNITY,
            (1..10).map { SequentialTaskFlow.Entry(it, "queued") }, setOf(10))
        assertEquals("pending", plan.first { it.index == 7 }.status)
        assertEquals("queued", plan.first { it.index == 9 }.status)
        assertEquals("complete", plan.first { it.index == 10 }.status)
        assertTrue(plan.filter { it.index <= 6 }.all { it.status == "complete" })
    }
    @Test fun opportunityStageCompleteCannotBypassMandatoryReceipts() {
        val plan = SequentialTaskFlow.advance(SalesWorkflow.OPPORTUNITY,
            (1..10).map { SequentialTaskFlow.Entry(it, "queued") }, emptySet(), true)
        assertEquals("pending", plan.first { it.index == 7 }.status)
        assertEquals("queued", plan.first { it.index == 9 }.status)
        assertEquals("queued", plan.first { it.index == 10 }.status)
    }
    @Test fun jtsCompletionBackfillsPriorProjectStageTasks() {
        val plan = SequentialTaskFlow.advance(SalesWorkflow.PROJECT,
            (1..5).map { SequentialTaskFlow.Entry(it, "queued") }, setOf(5))
        assertTrue(plan.all { it.status == "complete" })
    }
    @Test fun existingCompletionsRemainCompleted() {
        val plan = SequentialTaskFlow.advance(SalesWorkflow.LEAD, listOf(
            SequentialTaskFlow.Entry(1, "complete"),
            SequentialTaskFlow.Entry(2, "not_applicable"),
            SequentialTaskFlow.Entry(3, "pending"),
            SequentialTaskFlow.Entry(4, "pending"),
            SequentialTaskFlow.Entry(5, "pending")), emptySet())
        assertEquals("not_applicable", plan[1].status)
        assertEquals("pending", plan[2].status)
        assertEquals(1, plan.count { it.status == "pending" })
    }
}
