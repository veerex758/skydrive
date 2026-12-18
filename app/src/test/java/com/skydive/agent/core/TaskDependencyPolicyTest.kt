package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskDependencyPolicyTest {
    private fun step(
        id: String,
        status: StepStatus = StepStatus.AWAITING_APPROVAL,
        dependsOn: List<String> = emptyList()
    ) = PlanStep(
        id = id,
        capability = CapabilityId.SAVE_LOCAL_NOTE,
        target = "private note",
        value = "A note",
        rationale = "Save after review",
        risk = RiskLevel.LOW,
        status = status,
        dependsOn = dependsOn
    )

    @Test
    fun dependentStepWaitsUntilPrerequisiteIsVerified() {
        val pending = TaskPlan(
            "Two steps",
            listOf(step("first"), step("second", dependsOn = listOf("first"))),
            emptyList()
        )
        assertEquals(StepReadiness.WAITING, TaskDependencyPolicy.readiness(pending, "second"))

        val verified = pending.copy(
            steps = pending.steps.mapIndexed { index, item ->
                if (index == 0) item.copy(status = StepStatus.VERIFIED) else item
            }
        )
        assertEquals(StepReadiness.READY, TaskDependencyPolicy.readiness(verified, "second"))
    }

    @Test
    fun openedHandoffDoesNotCountAsVerifiedDependency() {
        val plan = TaskPlan(
            "Two steps",
            listOf(step("first", StepStatus.HANDOFF_OPENED), step("second", dependsOn = listOf("first"))),
            emptyList()
        )
        assertEquals(StepReadiness.BLOCKED, TaskDependencyPolicy.readiness(plan, "second"))
    }

    @Test
    fun failedOrUncertainPrerequisiteBlocksDependentStep() {
        listOf(StepStatus.FAILED, StepStatus.UNKNOWN, StepStatus.REJECTED).forEach { status ->
            val plan = TaskPlan(
                "Two steps",
                listOf(step("first", status), step("second", dependsOn = listOf("first"))),
                emptyList()
            )
            assertEquals(StepReadiness.BLOCKED, TaskDependencyPolicy.readiness(plan, "second"))
        }
    }

    @Test
    fun rejectsMissingAndForwardDependencies() {
        val missing = TaskPlan(
            "Invalid",
            listOf(step("first", dependsOn = listOf("missing"))),
            emptyList()
        )
        assertEquals(StepReadiness.INVALID, TaskDependencyPolicy.readiness(missing, "first"))

        val forward = TaskPlan(
            "Invalid",
            listOf(step("first", dependsOn = listOf("second")), step("second")),
            emptyList()
        )
        assertEquals(StepReadiness.INVALID, TaskDependencyPolicy.readiness(forward, "first"))
    }

    @Test
    fun prerequisiteCannotBeRemovedWhileAnotherStepDependsOnIt() {
        val plan = TaskPlan(
            "Two steps",
            listOf(step("first"), step("second", dependsOn = listOf("first"))),
            emptyList()
        )
        assertFalse(TaskDependencyPolicy.canRemoveStep(plan, "first"))
        assertTrue(TaskDependencyPolicy.canRemoveStep(plan, "second"))
    }
}
