package com.skydive.agent.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskApprovalPolicyTest {
    private fun step(id: String, status: StepStatus) = PlanStep(
        id = id,
        capability = CapabilityId.SAVE_LOCAL_NOTE,
        target = "Private note",
        value = "A saved note",
        rationale = "Save only after explicit approval",
        risk = RiskLevel.LOW,
        status = status
    )


    @Test
    fun anUnverifiedHandoffOrUncertainAttemptAlsoBlocksAnotherStep() {
        listOf(
            StepStatus.APPROVED,
            StepStatus.ATTEMPTED,
            StepStatus.UNKNOWN,
            StepStatus.HANDOFF_OPENED
        ).forEach { status ->
            assertFalse(
                "Another action must wait while a step is $status",
                TaskApprovalPolicy.canApproveNextStep(
                    listOf(step("active", status), step("next", StepStatus.AWAITING_APPROVAL))
                )
            )
        }
    }

    @Test
    fun taskCanApproveNextStepOnlyWhenNoStepIsAlreadyApproved() {
        assertTrue(TaskApprovalPolicy.canApproveNextStep(
            listOf(step("first", StepStatus.VERIFIED), step("second", StepStatus.AWAITING_APPROVAL))
        ))
        assertFalse(TaskApprovalPolicy.canApproveNextStep(
            listOf(step("first", StepStatus.APPROVED), step("second", StepStatus.AWAITING_APPROVAL))
        ))
    }
}
