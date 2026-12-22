package com.skydive.agent.core

/** Derives the parent task state without treating an external-app handoff as completion. */
object TaskCompletionPolicy {
    private val resolvedStatuses = setOf(
        StepStatus.VERIFIED,
        StepStatus.REJECTED
    )

    fun resolve(steps: List<PlanStep>, currentState: TaskState): TaskState {
        if (steps.isEmpty()) return TaskState.FAILED
        return when {
            steps.all { it.status == StepStatus.REJECTED } -> TaskState.REJECTED
            steps.all { it.status in resolvedStatuses } -> TaskState.COMPLETED
            steps.any { it.status == StepStatus.UNKNOWN } -> TaskState.UNCERTAIN
            // Opening another app is a handoff, not proof that the external action occurred.
            steps.any { it.status == StepStatus.HANDOFF_OPENED } -> TaskState.NEEDS_REVIEW
            steps.any { it.status == StepStatus.FAILED } -> TaskState.FAILED
            currentState == TaskState.UNCERTAIN -> TaskState.NEEDS_REVIEW
            else -> currentState
        }
    }
}
