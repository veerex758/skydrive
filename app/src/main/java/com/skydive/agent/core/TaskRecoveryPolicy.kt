package com.skydive.agent.core

data class RecoveredTaskState(
    val state: TaskState,
    val plan: TaskPlan
)

/** Converts persisted in-flight approvals into a safe review state after process death. */
object TaskRecoveryPolicy {
    private val terminalSteps = setOf(
        StepStatus.VERIFIED,
        StepStatus.REJECTED
    )

    fun recover(
        currentState: TaskState,
        plan: TaskPlan,
        reason: String,
        pendingLocalSteps: Set<Pair<String, String>> = emptySet(),
        taskId: String? = null
    ): RecoveredTaskState? {
        val hasUnconfirmedLegacyHandoff = currentState == TaskState.COMPLETED &&
            plan.steps.any { it.status == StepStatus.HANDOFF_OPENED }
        val hasAttemptedStep = plan.steps.any { it.status == StepStatus.ATTEMPTED }

        val updatedSteps = plan.steps.map { step ->
            when (step.status) {
                StepStatus.APPROVED -> {
                    // A local note worker is durable in WorkManager. Preserve its
                    // exact approval only while WorkManager confirms that request
                    // is still enqueued/running/blocked. Other approvals are
                    // revoked after process death and require fresh user review.
                    val workerStillOwnsStep =
                        !hasAttemptedStep &&
                            currentState != TaskState.PAUSED &&
                            step.capability == CapabilityId.SAVE_LOCAL_NOTE &&
                            taskId != null &&
                            (taskId to step.id) in pendingLocalSteps
                    if (workerStillOwnsStep) step else step.copy(
                        status = StepStatus.AWAITING_APPROVAL,
                        resultMessage = reason.take(240)
                    )
                }
                StepStatus.ATTEMPTED -> step.copy(
                    status = StepStatus.UNKNOWN,
                    resultMessage = reason.take(240)
                )
                else -> step
            }
        }
        val preservedWorkerApproval = updatedSteps.any { it.status == StepStatus.APPROVED }
        val changedApproval = updatedSteps != plan.steps
        val activeTaskNeedsRecovery = currentState in setOf(
            TaskState.APPROVED,
            TaskState.RUNNING,
            TaskState.PAUSED
        ) && (
            changedApproval ||
                !preservedWorkerApproval ||
                currentState == TaskState.PAUSED ||
                (currentState == TaskState.RUNNING && preservedWorkerApproval)
            )
        val shouldRecover = activeTaskNeedsRecovery || hasUnconfirmedLegacyHandoff
        if (!shouldRecover) return null

        val updatedPlan = plan.copy(steps = updatedSteps)
        val nextState = when {
            updatedSteps.any { it.status == StepStatus.UNKNOWN } -> TaskState.UNCERTAIN
            preservedWorkerApproval -> TaskState.APPROVED
            updatedSteps.all { it.status in terminalSteps } && updatedSteps.all { it.status == StepStatus.REJECTED } -> TaskState.REJECTED
            updatedSteps.all { it.status in terminalSteps } -> TaskState.COMPLETED
            updatedSteps.any { it.status == StepStatus.HANDOFF_OPENED } -> TaskState.NEEDS_REVIEW
            updatedSteps.any { it.status == StepStatus.FAILED } -> TaskState.FAILED
            else -> TaskState.NEEDS_REVIEW
        }
        return RecoveredTaskState(nextState, updatedPlan)
    }
}
