package com.skydive.agent.operations

import com.skydive.agent.core.StepStatus
import com.skydive.agent.core.TaskState

enum class ApprovedLocalStepPauseDecision {
    PAUSED,
    RUNNABLE,
    ALREADY_COMPLETED,
    BLOCKED
}

/** WorkManager must never replay an approved note, but may verify its existing receipt. */
object ApprovedLocalStepPausePolicy {
    fun evaluate(taskState: TaskState, stepStatus: StepStatus): ApprovedLocalStepPauseDecision =
        when {
            stepStatus == StepStatus.VERIFIED ->
                ApprovedLocalStepPauseDecision.ALREADY_COMPLETED
            taskState == TaskState.PAUSED && stepStatus == StepStatus.APPROVED ->
                ApprovedLocalStepPauseDecision.PAUSED
            taskState == TaskState.APPROVED && stepStatus == StepStatus.APPROVED ->
                ApprovedLocalStepPauseDecision.RUNNABLE
            else -> ApprovedLocalStepPauseDecision.BLOCKED
        }
}
