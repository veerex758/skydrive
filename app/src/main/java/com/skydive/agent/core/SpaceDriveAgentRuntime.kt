package com.skydive.agent.core

import kotlinx.coroutines.CancellationException

/**
 * The single planning entry point for SpaceDrive. Private memory is retrieved
 * locally and is passed only to the local model path; TaskPlanner never adds it
 * to cloud requests. The returned plan remains a proposal requiring approval.
 */
class SpaceDriveAgentRuntime(
    private val planner: TaskPlanner,
    private val localMemoryContext: suspend (String) -> String = { "" }
) {
    suspend fun prepareTask(
        request: String,
        preferences: AiRoutingPreferences
    ): Result<TaskPlan> {
        val cleanRequest = request.trim()
        if (cleanRequest.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter a task first."))
        }
        if (cleanRequest.length > 4_000) {
            return Result.failure(IllegalArgumentException("Task requests are limited to 4,000 characters."))
        }

        // The provider is lazy: TaskPlanner invokes it only after choosing local inference.
        // Cloud-only planning never reads private notes or local task history.
        return planner.createPlan(cleanRequest, preferences, localMemoryContextProvider = localMemoryContext)
            .mapCatching { plan ->
                AgentPlanGuard.validate(plan)
            }
    }
}

object AgentPlanGuard {
    fun validate(plan: TaskPlan): TaskPlan {
        require(plan.summary.isNotBlank() && plan.summary.length <= 240) {
            "The agent returned an invalid task summary."
        }
        require(plan.steps.size in 1..5) { "A task must contain between one and five steps." }
        require(plan.steps.map { it.id }.distinct().size == plan.steps.size) {
            "The agent returned duplicate step identifiers."
        }
        plan.steps.forEachIndexed { index, step ->
            require(step.id.isNotBlank() && step.id.length <= 80) { "A task step identifier is invalid." }
            require(step.target.length <= 512 && step.rationale.isNotBlank() && step.rationale.length <= 500) {
                "A task step contains invalid target or rationale data."
            }
            require((step.value?.length ?: 0) <= 4_000) { "A task step exceeds its content limit." }
            val capability = CapabilityRegistry.require(step.capability)
            require(capability.requiresExplicitApproval) {
                "The planner proposed a capability that is not user-approvable."
            }
            require(step.risk == capability.risk) {
                "The planner assigned a risk level that does not match the capability registry."
            }
            require(step.status == StepStatus.AWAITING_APPROVAL && step.resultMessage == null) {
                "New task proposals cannot arrive pre-approved or pre-executed."
            }
            require(step.dependsOn.distinct().size == step.dependsOn.size &&
                step.dependsOn.all { dependencyId ->
                    plan.steps.indexOfFirst { it.id == dependencyId } in 0 until index
                }) {
                "Task dependencies must reference unique, earlier steps."
            }
        }
        require(plan.limitations.size <= 20 && plan.limitations.all { it.length <= 300 }) {
            "The agent returned invalid task limitations."
        }
        return plan
    }
}
