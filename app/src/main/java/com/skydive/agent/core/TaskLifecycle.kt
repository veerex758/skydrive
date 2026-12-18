package com.skydive.agent.core

enum class TaskState {
    DRAFT, PLANNING, NEEDS_REVIEW, APPROVED, RUNNING, PAUSED,
    CANCELLED, REJECTED, COMPLETED, FAILED, UNCERTAIN
}

data class ManagedTask(
    val id: String,
    val request: String,
    val state: TaskState = TaskState.DRAFT,
    val planRevision: Int = 1,
    val approvedRevision: Int? = null
) {
    init {
        require(id.isNotBlank())
        require(request.isNotBlank())
        require(planRevision > 0)
    }
    val hasCurrentApproval: Boolean
        get() = approvedRevision == planRevision &&
            state in setOf(TaskState.APPROVED, TaskState.RUNNING, TaskState.PAUSED)
}

object TaskStateMachine {
    private val allowedTransitions = mapOf(
        TaskState.DRAFT to setOf(TaskState.PLANNING, TaskState.CANCELLED),
        TaskState.PLANNING to setOf(TaskState.NEEDS_REVIEW, TaskState.FAILED, TaskState.CANCELLED),
        TaskState.NEEDS_REVIEW to setOf(TaskState.REJECTED, TaskState.DRAFT, TaskState.CANCELLED),
        TaskState.APPROVED to setOf(TaskState.RUNNING, TaskState.PAUSED, TaskState.CANCELLED),
        TaskState.RUNNING to setOf(TaskState.PAUSED, TaskState.CANCELLED, TaskState.COMPLETED, TaskState.FAILED, TaskState.UNCERTAIN),
        TaskState.PAUSED to setOf(TaskState.APPROVED, TaskState.RUNNING, TaskState.CANCELLED, TaskState.FAILED, TaskState.UNCERTAIN)
    )

    fun transition(task: ManagedTask, destination: TaskState): ManagedTask? {
        if (destination !in allowedTransitions[task.state].orEmpty()) return null
        if (destination in setOf(TaskState.APPROVED, TaskState.RUNNING, TaskState.PAUSED) &&
            !task.hasCurrentApproval
        ) return null
        val retainApproval = destination in setOf(TaskState.APPROVED, TaskState.RUNNING, TaskState.PAUSED)
        return task.copy(
            state = destination,
            approvedRevision = if (retainApproval) task.approvedRevision else null
        )
    }

    fun approveReviewedPlan(task: ManagedTask): ManagedTask? {
        if (task.state != TaskState.NEEDS_REVIEW) return null
        return task.copy(state = TaskState.APPROVED, approvedRevision = task.planRevision)
    }

    fun revisePlan(task: ManagedTask): ManagedTask? {
        if (task.state != TaskState.NEEDS_REVIEW && task.state != TaskState.APPROVED) return null
        return task.copy(
            state = TaskState.NEEDS_REVIEW,
            planRevision = task.planRevision + 1,
            approvedRevision = null
        )
    }
}
