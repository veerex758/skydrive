package com.skydive.agent.operations

import com.skydive.agent.core.StepStatus
import com.skydive.agent.core.TaskState

enum class ApprovedLocalStepPauseDecision {
    PAUSED,
    RUNNABLE,
    BLOCKED
}

/** WorkManager must never run an approved note while its parent task is paused. */
object ApprovedLocalStepPausePolicy {
    fun evaluate(taskState: TaskState, stepStatus: StepStatus): ApprovedLocalStepPauseDecision =
        when {
            taskState == TaskState.PAUSED && stepStatus == StepStatus.APPROVED ->
                ApprovedLocalStepPauseDecision.PAUSED
            taskState == TaskState.APPROVED && stepStatus == StepStatus.APPROVED ->
                ApprovedLocalStepPauseDecision.RUNNABLE
            else -> ApprovedLocalStepPauseDecision.BLOCKED
        }
}
