package com.skydive.agent.core

/** Keeps task execution sequential so one durable operation owns a task at a time. */
object TaskApprovalPolicy {
    private val unresolvedExecutionStatuses = setOf(
        StepStatus.APPROVED,
        StepStatus.ATTEMPTED,
        StepStatus.UNKNOWN,
        StepStatus.HANDOFF_OPENED
    )

    fun canApproveNextStep(steps: List<PlanStep>): Boolean =
        canChangePendingSteps(steps)

    fun canChangePendingSteps(steps: List<PlanStep>): Boolean =
        steps.none { it.status in unresolvedExecutionStatuses }
}
