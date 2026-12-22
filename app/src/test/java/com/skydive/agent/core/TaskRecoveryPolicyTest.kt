package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRecoveryPolicyTest {
    private fun step(id: String, status: StepStatus) = PlanStep(
        id = id,
        capability = CapabilityId.SAVE_LOCAL_NOTE,
        target = "private note",
        value = "Approved content",
        rationale = "Save only after review",
        risk = RiskLevel.LOW,
        status = status
    )

    @Test
    fun approvedButNotAttemptedStepsReturnToReview() {
        val result = TaskRecoveryPolicy.recover(
            TaskState.APPROVED,
            TaskPlan("Save a note", listOf(step("s1", StepStatus.APPROVED)), emptyList()),
            "Restart"
        )!!

        assertEquals(TaskState.NEEDS_REVIEW, result.state)
        assertEquals(StepStatus.AWAITING_APPROVAL, result.plan.steps.single().status)
        assertEquals("Restart", result.plan.steps.single().resultMessage)
    }

    @Test
    fun attemptedStepsBecomeUnknownAndAreNeverAutomaticallyReplayed() {
        val result = TaskRecoveryPolicy.recover(
            TaskState.RUNNING,
            TaskPlan("Save a note", listOf(step("s1", StepStatus.ATTEMPTED)), emptyList()),
            "Restart"
        )!!

        assertEquals(TaskState.UNCERTAIN, result.state)
        assertEquals(StepStatus.UNKNOWN, result.plan.steps.single().status)
    }

    @Test
    fun mixedAttemptedAndApprovedStepsRemainUncertainButRevokeUnattemptedApproval() {
        val result = TaskRecoveryPolicy.recover(
            TaskState.RUNNING,
            TaskPlan(
                "Two-step task",
                listOf(
                    step("s1", StepStatus.ATTEMPTED),
                    step("s2", StepStatus.APPROVED)
                ),
                emptyList()
            ),
            "Restart"
        )!!

        assertEquals(TaskState.UNCERTAIN, result.state)
        assertEquals(StepStatus.UNKNOWN, result.plan.steps[0].status)
        assertEquals(StepStatus.AWAITING_APPROVAL, result.plan.steps[1].status)
    }

    @Test
    fun openedHandoffRemainsNeedsReviewAfterRestart() {
        val result = TaskRecoveryPolicy.recover(
            TaskState.COMPLETED,
            TaskPlan("Open calendar", listOf(step("s1", StepStatus.HANDOFF_OPENED)), emptyList()),
            "Check the external app"
        )!!

        assertEquals(TaskState.NEEDS_REVIEW, result.state)
        assertEquals(StepStatus.HANDOFF_OPENED, result.plan.steps.single().status)
    }

    @Test
    fun handoffAloneCannotMakeAParentTaskCompleted() {
        val handoff = step("s1", StepStatus.HANDOFF_OPENED)
        assertEquals(
            TaskState.NEEDS_REVIEW,
            TaskCompletionPolicy.resolve(listOf(handoff), TaskState.APPROVED)
        )
    }

    @Test
    fun onlyVerifiedOrRejectedStepsCanResolveTheParentTask() {
        val plan = listOf(
            step("s1", StepStatus.VERIFIED),
            step("s2", StepStatus.REJECTED)
        )
        assertEquals(TaskState.COMPLETED, TaskCompletionPolicy.resolve(plan, TaskState.NEEDS_REVIEW))
        assertEquals(
            TaskState.COMPLETED,
            TaskCompletionPolicy.resolve(listOf(step("s1", StepStatus.VERIFIED)), TaskState.RUNNING)
        )
    }


    @Test
    fun activeWorkManagerLocalNoteKeepsItsApprovalAcrossAppProcessRestart() {
        val plan = TaskPlan(
            "Save a note",
            listOf(step("local-note", StepStatus.APPROVED)),
            emptyList()
        )

        val result = TaskRecoveryPolicy.recover(
            TaskState.APPROVED,
            plan,
            "Restart",
            pendingLocalSteps = setOf("task-1" to "local-note"),
            taskId = "task-1"
        )

        // No recovery mutation is needed: WorkManager still owns this exact
        // approved operation and can finish it after the app process restarts.
        assertNull(result)
    }

    @Test
    fun aLocalApprovalWithoutAnActiveWorkManagerRequestReturnsToReview() {
        val result = TaskRecoveryPolicy.recover(
            TaskState.APPROVED,
            TaskPlan("Save a note", listOf(step("local-note", StepStatus.APPROVED)), emptyList()),
            "Restart",
            pendingLocalSteps = emptySet(),
            taskId = "task-1"
        )!!

        assertEquals(TaskState.NEEDS_REVIEW, result.state)
        assertEquals(StepStatus.AWAITING_APPROVAL, result.plan.steps.single().status)
    }

    @Test
    fun pendingWorkCannotPreserveAnApprovalWhenAnotherStepIsUncertain() {
        val external = step("external", StepStatus.ATTEMPTED).copy(
            capability = CapabilityId.OPEN_WEB_LINK,
            target = "https://example.com",
            value = "https://example.com",
            risk = RiskLevel.MEDIUM
        )
        val local = step("local-note", StepStatus.APPROVED)
        val result = TaskRecoveryPolicy.recover(
            TaskState.RUNNING,
            TaskPlan("Mixed task", listOf(external, local), emptyList()),
            "Restart",
            pendingLocalSteps = setOf("task-1" to "local-note"),
            taskId = "task-1"
        )!!

        assertEquals(TaskState.UNCERTAIN, result.state)
        assertEquals(StepStatus.UNKNOWN, result.plan.steps[0].status)
        assertEquals(StepStatus.AWAITING_APPROVAL, result.plan.steps[1].status)
    }

    @Test
    fun pausedTasksDoNotKeepWorkManagerApprovalsAcrossRestart() {
        val result = TaskRecoveryPolicy.recover(
            TaskState.PAUSED,
            TaskPlan("Save a note", listOf(step("local-note", StepStatus.APPROVED)), emptyList()),
            "Restart",
            pendingLocalSteps = setOf("task-1" to "local-note"),
            taskId = "task-1"
        )!!

        assertEquals(TaskState.NEEDS_REVIEW, result.state)
        assertEquals(StepStatus.AWAITING_APPROVAL, result.plan.steps.single().status)
    }

    @Test
    fun terminalTasksDoNotChangeDuringRecovery() {
        val plan = TaskPlan("Done", listOf(step("s1", StepStatus.VERIFIED)), emptyList())
        assertNull(TaskRecoveryPolicy.recover(TaskState.COMPLETED, plan, "Restart"))
    }

    @Test
    fun aRecoveredProposalContainsNoImplicitApproval() {
        val result = TaskRecoveryPolicy.recover(
            TaskState.PAUSED,
            TaskPlan("Save a note", listOf(step("s1", StepStatus.APPROVED)), emptyList()),
            "Restart"
        )!!

        assertEquals(TaskState.NEEDS_REVIEW, result.state)
        assertTrue(result.plan.steps.all { it.status != StepStatus.APPROVED })
        assertEquals(StepStatus.AWAITING_APPROVAL, result.plan.steps.single().status)
        assertFalse(result.plan.steps.any { it.status == StepStatus.ATTEMPTED })
    }
}
