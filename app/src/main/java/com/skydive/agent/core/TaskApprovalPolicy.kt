package com.skydive.agent.core

/** Keeps task execution sequential so one durable worker owns a task at a time. */
object TaskApprovalPolicy {
    fun canApproveNextStep(steps: List<PlanStep>): Boolean =
        steps.none { it.status == StepStatus.APPROVED }
}
