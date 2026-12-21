package com.skydive.agent.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionAuthorizationPolicyTest {
    private fun task(
        status: StepStatus = StepStatus.ATTEMPTED,
        emergencyStopActive: Boolean = false
    ): Pair<TaskRecord, Boolean> {
        val step = PlanStep(
            id = "step-1",
            capability = CapabilityId.OPEN_SETTINGS,
            target = "Android system settings",
            value = null,
            rationale = "The user requested Settings.",
            risk = RiskLevel.LOW,
            status = status
        )
        val plan = TaskPlan("Open Settings", listOf(step), emptyList())
        val record = TaskRecord(
            id = "task-1",
            request = "open settings",
            plan = plan,
            state = TaskState.APPROVED,
            planRevision = 3,
            approvedRevision = 3,
            approvedPlanHash = PlanParser.approvalHash(plan),
            createdAt = 1L,
            updatedAt = 2L
        )
        return record to emergencyStopActive
    }

    @Test
    fun issuesPermitOnlyForExactPersistedAttemptedApprovedStep() {
        val (record, stopped) = task()
        val permit = ActionAuthorizationPolicy.authorize(record, "step-1", stopped)
        assertTrue(ActionAuthorizationPolicy.permits(record.id, record.plan.steps.single(), permit))
    }

    @Test
    fun rejectsUnapprovedOrNotYetAttemptedSteps() {
        listOf(StepStatus.AWAITING_APPROVAL, StepStatus.APPROVED, StepStatus.UNKNOWN).forEach { status ->
            val (record, stopped) = task(status)
            assertThrows(IllegalArgumentException::class.java) {
                ActionAuthorizationPolicy.authorize(record, "step-1", stopped)
            }
        }
    }

    @Test
    fun rejectsMissingOrStaleApprovalReceipt() {
        val (record, stopped) = task()
        assertThrows(IllegalArgumentException::class.java) {
            ActionAuthorizationPolicy.authorize(record.copy(approvedRevision = 2), "step-1", stopped)
        }
        assertThrows(IllegalStateException::class.java) {
            ActionAuthorizationPolicy.authorize(record.copy(approvedPlanHash = null), "step-1", stopped)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionAuthorizationPolicy.authorize(record.copy(plan = record.plan.copy(summary = "Tampered")), "step-1", stopped)
        }
    }

    @Test
    fun emergencyStopBlocksPermitIssuance() {
        val (record, _) = task()
        assertThrows(IllegalArgumentException::class.java) {
            ActionAuthorizationPolicy.authorize(record, "step-1", emergencyStopActive = true)
        }
    }


    @Test
    fun dependencyMustBeVerifiedBeforePermitCanBeIssued() {
        val first = PlanStep(
            id = "first",
            capability = CapabilityId.OPEN_SETTINGS,
            target = "Android system settings",
            value = null,
            rationale = "Open settings first.",
            risk = RiskLevel.LOW,
            status = StepStatus.ATTEMPTED
        )
        val dependent = PlanStep(
            id = "dependent",
            capability = CapabilityId.OPEN_WEB_LINK,
            target = "https://example.com",
            value = "https://example.com",
            rationale = "Open a website after the prerequisite.",
            risk = RiskLevel.LOW,
            status = StepStatus.ATTEMPTED,
            dependsOn = listOf("first")
        )
        val plan = TaskPlan("Dependent plan", listOf(first, dependent), emptyList())
        val record = TaskRecord(
            id = "task-dependency",
            request = "Open settings then website",
            plan = plan,
            state = TaskState.APPROVED,
            planRevision = 1,
            approvedRevision = 1,
            approvedPlanHash = PlanParser.approvalHash(plan),
            createdAt = 1L,
            updatedAt = 2L
        )

        assertThrows(IllegalArgumentException::class.java) {
            ActionAuthorizationPolicy.authorize(record, "dependent", false)
        }

        val verifiedPlan = plan.copy(
            steps = listOf(first.copy(status = StepStatus.VERIFIED), dependent)
        )
        val verifiedRecord = record.copy(
            plan = verifiedPlan,
            approvedPlanHash = PlanParser.approvalHash(verifiedPlan)
        )
        val permit = ActionAuthorizationPolicy.authorize(verifiedRecord, "dependent", false)
        assertTrue(ActionAuthorizationPolicy.permits(verifiedRecord.id, dependent, permit))
    }

    @Test
    fun permitCannotBeReusedForDifferentCapabilityOrPendingStep() {
        val (record, stopped) = task()
        val permit = ActionAuthorizationPolicy.authorize(record, "step-1", stopped)
        assertFalse(ActionAuthorizationPolicy.permits(record.id, record.plan.steps.single().copy(id = "other"), permit))
        assertFalse(ActionAuthorizationPolicy.permits(record.id, record.plan.steps.single().copy(capability = CapabilityId.SAVE_LOCAL_NOTE), permit))
        assertFalse(ActionAuthorizationPolicy.permits(record.id, record.plan.steps.single().copy(status = StepStatus.APPROVED), permit))
    }
}
