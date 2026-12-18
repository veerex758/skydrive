package com.skydive.agent.core

/** Only queued, still-approved local-note work can be paused and resumed. */
object TaskPausePolicy {
    private val nonPausableStatuses = setOf(
        StepStatus.ATTEMPTED,
        StepStatus.UNKNOWN,
        StepStatus.HANDOFF_OPENED,
        StepStatus.FAILED,
        StepStatus.REJECTED
    )

    fun approvedLocalSteps(task: TaskRecord): List<PlanStep> =
        task.plan.steps.filter {
            it.status == StepStatus.APPROVED &&
                it.capability == CapabilityId.SAVE_LOCAL_NOTE
        }

    fun canPause(task: TaskRecord): Boolean =
        task.state == TaskState.APPROVED &&
            hasCurrentApproval(task) &&
            hasOnlyResumableApprovedSteps(task) &&
            task.plan.steps.none { it.status in nonPausableStatuses }

    fun canResume(task: TaskRecord): Boolean =
        task.state == TaskState.PAUSED &&
            hasCurrentApproval(task) &&
            hasOnlyResumableApprovedSteps(task) &&
            task.plan.steps.none { it.status in nonPausableStatuses }

    private fun hasCurrentApproval(task: TaskRecord): Boolean =
        task.approvedRevision == task.planRevision &&
            task.approvedPlanHash == PlanParser.approvalHash(task.plan)

    private fun hasOnlyResumableApprovedSteps(task: TaskRecord): Boolean {
        val steps = approvedLocalSteps(task)
        return steps.isNotEmpty() && steps.all { step ->
            TaskDependencyPolicy.readiness(task.plan, step.id) == StepReadiness.READY
        } && task.plan.steps.filter { it.status == StepStatus.APPROVED }.size == steps.size
    }
}
