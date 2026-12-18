package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class AgentPlanGuardTest {
    private fun step(id: String, status: StepStatus = StepStatus.AWAITING_APPROVAL) = PlanStep(
        id = id,
        capability = CapabilityId.SAVE_LOCAL_NOTE,
        target = "private note",
        value = "Test note",
        rationale = "Save a note only after review",
        risk = RiskLevel.LOW,
        status = status
    )

    @Test
    fun validProposalIsPreservedForExplicitApproval() {
        val plan = TaskPlan("Save a note", listOf(step("step-1")), listOf("No external apps are opened."))

        assertEquals(plan, AgentPlanGuard.validate(plan))
    }

    @Test
    fun preApprovedProposalIsRejected() {
        val plan = TaskPlan("Save a note", listOf(step("step-1", StepStatus.APPROVED)), emptyList())

        try {
            AgentPlanGuard.validate(plan)
            fail("A newly generated plan must never arrive pre-approved.")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun duplicateStepIdsAreRejected() {
        val plan = TaskPlan("Save notes", listOf(step("same"), step("same")), emptyList())

        try {
            AgentPlanGuard.validate(plan)
            fail("Duplicate step identifiers must be rejected.")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun dependencyReferencesMustPointToEarlierUniqueSteps() {
        val first = step("step-1")
        val second = step("step-2").copy(dependsOn = listOf("step-1"))
        val valid = TaskPlan("Ordered plan", listOf(first, second), emptyList())
        assertEquals(valid, AgentPlanGuard.validate(valid))
    }

    @Test
    fun forwardDependencyIsRejected() {
        val first = step("step-1").copy(dependsOn = listOf("step-2"))
        val second = step("step-2")
        val plan = TaskPlan("Forward reference", listOf(first, second), emptyList())
        try {
            AgentPlanGuard.validate(plan)
            fail("A step cannot depend on a later step.")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun plansOutsideTheStepBoundAreRejected() {
        val plan = TaskPlan("Too many steps", (1..6).map { step("step-$it") }, emptyList())

        try {
            AgentPlanGuard.validate(plan)
            fail("Plans are limited to five steps.")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
