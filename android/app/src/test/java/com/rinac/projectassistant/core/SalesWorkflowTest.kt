package com.rinac.projectassistant.core

import org.junit.Assert.*
import org.junit.Test

class SalesWorkflowTest {
    @Test fun createsAllTwentyDefaultTasks() {
        assertEquals(20, SalesWorkflow.templates.size)
        assertEquals(5, SalesWorkflow.templates.count { it.stage == SalesWorkflow.LEAD })
        assertEquals(10, SalesWorkflow.templates.count { it.stage == SalesWorkflow.OPPORTUNITY })
        assertEquals(5, SalesWorkflow.templates.count { it.stage == SalesWorkflow.PROJECT })
    }

    @Test fun generalEnquiryClosesAtLead() {
        val decision = SalesWorkflow.interpret(
            "Customer just wanted general information, mark as general enquiry",
            SalesWorkflow.LEAD, emptySet())
        assertEquals(SalesWorkflow.GENERAL, decision.nextStage)
        assertTrue(decision.complete.contains(SalesWorkflow.LEAD to 5))
    }

    @Test fun interestedLeadBecomesOpportunity() {
        assertEquals(SalesWorkflow.OPPORTUNITY,
            SalesWorkflow.interpret("Customer is interested in starting work",
                SalesWorkflow.LEAD, emptySet()).nextStage)
    }

    @Test fun lostOpportunityIsTerminal() {
        assertEquals(SalesWorkflow.LOST,
            SalesWorkflow.interpret("Opportunity closed lost",
                SalesWorkflow.OPPORTUNITY, emptySet()).nextStage)
        assertNull(SalesWorkflow.interpret("order confirmed PO received advance received",
            SalesWorkflow.LOST, emptySet()).nextStage)
    }

    @Test fun orderCannotMoveWithoutBothPoAndAdvance() {
        val order = setOf(SalesWorkflow.OPPORTUNITY to 7)
        assertNull(SalesWorkflow.interpret("purchase order received",
            SalesWorkflow.OPPORTUNITY, order).nextStage)
        val po = order + (SalesWorkflow.OPPORTUNITY to 9)
        assertNull(SalesWorkflow.interpret("customer called",
            SalesWorkflow.OPPORTUNITY, po).nextStage)
        assertEquals(SalesWorkflow.PROJECT,
            SalesWorkflow.interpret("advance payment received",
                SalesWorkflow.OPPORTUNITY, po).nextStage)
    }

    @Test fun sameUtteranceWithAllThreeRequirementsMovesToProject() {
        val decision = SalesWorkflow.interpret(
            "Order confirmed; purchase order received; advance payment received",
            SalesWorkflow.OPPORTUNITY, emptySet())
        assertEquals(SalesWorkflow.PROJECT, decision.nextStage)
        assertTrue(decision.complete.containsAll(listOf(
            SalesWorkflow.OPPORTUNITY to 7,
            SalesWorkflow.OPPORTUNITY to 9,
            SalesWorkflow.OPPORTUNITY to 10)))
    }

    @Test fun jtsCompletesSalesRole() {
        assertEquals(SalesWorkflow.HANDOVER,
            SalesWorkflow.interpret("JTS number received",
                SalesWorkflow.PROJECT, emptySet()).nextStage)
    }

    @Test fun optionalStagesCanBeMarkedNotApplicable() {
        val result = SalesWorkflow.interpret("Final drawing not applicable",
            SalesWorkflow.OPPORTUNITY, emptySet())
        assertTrue(result.skip.contains(SalesWorkflow.OPPORTUNITY to 8))
    }

    @Test fun merelyMentioningOfferDoesNotAutomaticallyCompleteTask() {
        val result = SalesWorkflow.interpret("Offer pending",
            SalesWorkflow.OPPORTUNITY, emptySet())
        assertFalse(result.complete.contains(SalesWorkflow.OPPORTUNITY to 4))
    }

    @Test fun poAndAdvanceAloneDoNotMeanOrderWasConfirmed() {
        val result = SalesWorkflow.interpret(
            "purchase order received, advance payment received",
            SalesWorkflow.OPPORTUNITY, emptySet())
        assertNull(result.nextStage)
        assertFalse(result.complete.contains(SalesWorkflow.OPPORTUNITY to 7))
    }

    @Test fun completionAndPendingInSeparateClausesDoNotConflict() {
        val result = SalesWorkflow.interpret("offer submitted, site visit pending",
            SalesWorkflow.OPPORTUNITY, emptySet())
        assertTrue(result.complete.contains(SalesWorkflow.OPPORTUNITY to 4))
        assertFalse(result.complete.contains(SalesWorkflow.OPPORTUNITY to 1))
    }

    @Test fun substringWordsDoNotTriggerFalseCompletions() {
        val result = SalesWorkflow.interpret(
            "expected closing date reset, quotation absent, site visit consent needed",
            SalesWorkflow.OPPORTUNITY, emptySet())
        assertFalse(result.complete.contains(SalesWorkflow.OPPORTUNITY to 1))
        assertFalse(result.complete.contains(SalesWorkflow.OPPORTUNITY to 4))
        val leadResult = SalesWorkflow.interpret(
            "expected closing date reset",
            SalesWorkflow.LEAD, emptySet())
        assertFalse(leadResult.complete.contains(SalesWorkflow.LEAD to 4))
    }

    @Test fun contractionsNegateCompletion() {
        val result = SalesWorkflow.interpret(
            "PO didn't get received, advance payment haven't arrived, site visit not confirmed",
            SalesWorkflow.OPPORTUNITY, emptySet())
        assertFalse(result.complete.contains(SalesWorkflow.OPPORTUNITY to 9))
        assertFalse(result.complete.contains(SalesWorkflow.OPPORTUNITY to 10))
        assertFalse(result.complete.contains(SalesWorkflow.OPPORTUNITY to 1))
    }
}
