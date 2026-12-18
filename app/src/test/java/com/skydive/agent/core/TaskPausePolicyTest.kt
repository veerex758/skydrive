package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskPausePolicyTest {
    private fun step(
        id: String = "step-1",
        capability: CapabilityId = CapabilityId.SAVE_LOCAL_NOTE,
        status: StepStatus = StepStatus.APPROVED,
        dependsOn: List<String> = emptyList()
    ) = PlanStep(
        id = id,
        capability = capability,
        target = "Private note",
        value = "A safe note",
        rationale = "Save after approval",
        risk = RiskLevel.LOW,
        status = status,
        dependsOn = dependsOn
    )

    private fun record(
        state: TaskState = TaskState.APPROVED,
        steps: List<PlanStep> = listOf(step()),
        approvedRevision: Int? = 3,
        approvedHashOverride: String? = null
    ): TaskRecord {
        val plan = TaskPlan("Save approved local notes", steps, emptyList())
        return TaskRecord(
            id = "task-1",
            request = "Save a private note",
            plan = plan,
            state = state,
            planRevision = 3,
            approvedRevision = approvedRevision,
            approvedPlanHash = approvedHashOverride ?: PlanParser.approvalHash(plan),
            createdAt = 1L,
            updatedAt = 2L
        )
    }

    @Test
    fun queuedApprovedLocalNotesCanPauseAndResumeWithTheSameReceipt() {
        val approved = record()
        val paused = approved.copy(state = TaskState.PAUSED)

        assertTrue(TaskPausePolicy.canPause(approved))
        assertTrue(TaskPausePolicy.canResume(paused))
        assertEquals(listOf("step-1"), TaskPausePolicy.approvedLocalSteps(paused).map { it.id })
    }

    @Test
    fun workWithAnAttemptOrHandoffCannotBePaused() {
        listOf(StepStatus.ATTEMPTED, StepStatus.UNKNOWN, StepStatus.HANDOFF_OPENED).forEach { status ->
            assertFalse(TaskPausePolicy.canPause(record(steps = listOf(step(status = status)))))
        }
    }

    @Test
    fun externalOrMixedApprovedOperationsCannotBePaused() {
        assertFalse(
            TaskPausePolicy.canPause(
                record(
                    steps = listOf(
                        step(id = "note"),
                        step(id = "handoff", capability = CapabilityId.OPEN_WEB_LINK)
                    )
                )
            )
        )
    }

    @Test
    fun dependenciesMustBeVerifiedBeforeBackgroundWorkCanPause() {
        val plan = listOf(
            step(id = "first"),
            step(id = "second", dependsOn = listOf("first"))
        )
        assertFalse(TaskPausePolicy.canPause(record(steps = plan)))
        val verifiedPrerequisite = plan.mapIndexed { index, item ->
            if (index == 0) item.copy(status = StepStatus.VERIFIED) else item
        }
        assertTrue(TaskPausePolicy.canPause(record(steps = verifiedPrerequisite)))
    }


    @Test
    fun failedOrRejectedStepsPreventPauseAndResume() {
        listOf(StepStatus.FAILED, StepStatus.REJECTED).forEach { status ->
            val task = record(
                steps = listOf(
                    step(id = "previous", status = status),
                    step(id = "queued")
                )
            )
            assertFalse(TaskPausePolicy.canPause(task))
            assertFalse(TaskPausePolicy.canResume(task.copy(state = TaskState.PAUSED)))
        }
    }

    @Test
    fun staleOrWrongStateApprovalCannotPauseOrResume() {
        val approved = record()
        assertFalse(TaskPausePolicy.canPause(approved.copy(approvedRevision = null)))
        assertFalse(TaskPausePolicy.canPause(record(approvedHashOverride = "stale-hash")))
        assertFalse(TaskPausePolicy.canPause(approved.copy(state = TaskState.RUNNING)))
        assertFalse(TaskPausePolicy.canResume(approved.copy(state = TaskState.APPROVED)))
        assertFalse(TaskPausePolicy.canResume(approved.copy(state = TaskState.PAUSED, approvedRevision = 2)))
    }

    @Test
    fun onlyApprovedStepsAreReturnedForRequeue() {
        val task = record(
            steps = listOf(
                step(id = "approved"),
                step(id = "done", status = StepStatus.VERIFIED)
            )
        )
        assertEquals(listOf("approved"), TaskPausePolicy.approvedLocalSteps(task).map { it.id })
    }
}
