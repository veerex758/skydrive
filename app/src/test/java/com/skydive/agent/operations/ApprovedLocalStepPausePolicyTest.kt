package com.skydive.agent.operations

import com.skydive.agent.core.StepStatus
import com.skydive.agent.core.TaskState
import org.junit.Assert.assertEquals
import org.junit.Test

class ApprovedLocalStepPausePolicyTest {
    @Test
    fun approvedLocalStepCanRunOnlyWhileTaskIsApproved() {
        assertEquals(
            ApprovedLocalStepPauseDecision.RUNNABLE,
            ApprovedLocalStepPausePolicy.evaluate(TaskState.APPROVED, StepStatus.APPROVED)
        )
    }

    @Test
    fun pauseStopsQueuedApprovedStepWithoutChangingItsApprovalReceipt() {
        assertEquals(
            ApprovedLocalStepPauseDecision.PAUSED,
            ApprovedLocalStepPausePolicy.evaluate(TaskState.PAUSED, StepStatus.APPROVED)
        )
    }


    @Test
    fun verifiedStepIsReceiptReconciliationNotAnotherWrite() {
        assertEquals(
            ApprovedLocalStepPauseDecision.ALREADY_COMPLETED,
            ApprovedLocalStepPausePolicy.evaluate(TaskState.COMPLETED, StepStatus.VERIFIED)
        )
        assertEquals(
            ApprovedLocalStepPauseDecision.ALREADY_COMPLETED,
            ApprovedLocalStepPausePolicy.evaluate(TaskState.NEEDS_REVIEW, StepStatus.VERIFIED)
        )
    }

    @Test
    fun staleOrAlreadyAttemptedWorkIsNeverStartedByTheWorker() {
        listOf(
            TaskState.NEEDS_REVIEW,
            TaskState.COMPLETED,
            TaskState.UNCERTAIN
        ).forEach { state ->
            assertEquals(
                ApprovedLocalStepPauseDecision.BLOCKED,
                ApprovedLocalStepPausePolicy.evaluate(state, StepStatus.APPROVED)
            )
        }
        assertEquals(
            ApprovedLocalStepPauseDecision.BLOCKED,
            ApprovedLocalStepPausePolicy.evaluate(TaskState.APPROVED, StepStatus.ATTEMPTED)
        )
    }
}
