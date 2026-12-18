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

    fun recover(currentState: TaskState, plan: TaskPlan, reason: String): RecoveredTaskState? {
        val hasUnconfirmedLegacyHandoff = currentState == TaskState.COMPLETED &&
            plan.steps.any { it.status == StepStatus.HANDOFF_OPENED }
        val shouldRecover = currentState in setOf(TaskState.APPROVED, TaskState.RUNNING, TaskState.PAUSED) ||
            plan.steps.any { it.status == StepStatus.APPROVED || it.status == StepStatus.ATTEMPTED } ||
            hasUnconfirmedLegacyHandoff
        if (!shouldRecover) return null

        val updatedSteps = plan.steps.map { step ->
            when (step.status) {
                StepStatus.APPROVED -> step.copy(
                    status = StepStatus.AWAITING_APPROVAL,
                    resultMessage = reason.take(240)
                )
                StepStatus.ATTEMPTED -> step.copy(
                    status = StepStatus.UNKNOWN,
                    resultMessage = reason.take(240)
                )
                else -> step
            }
        }
        val updatedPlan = plan.copy(steps = updatedSteps)
        val nextState = when {
            updatedSteps.any { it.status == StepStatus.UNKNOWN } -> TaskState.UNCERTAIN
            updatedSteps.all { it.status in terminalSteps } && updatedSteps.all { it.status == StepStatus.REJECTED } -> TaskState.REJECTED
            updatedSteps.all { it.status in terminalSteps } -> TaskState.COMPLETED
            updatedSteps.any { it.status == StepStatus.HANDOFF_OPENED } -> TaskState.NEEDS_REVIEW
            updatedSteps.any { it.status == StepStatus.FAILED } -> TaskState.FAILED
            else -> TaskState.NEEDS_REVIEW
        }
        return RecoveredTaskState(nextState, updatedPlan)
    }
}
