package com.skydive.agent.actions

import android.content.Context
import com.skydive.agent.core.ActionAuthorizationPolicy
import com.skydive.agent.core.CapabilityExecutionMode
import com.skydive.agent.core.CapabilityRegistry
import com.skydive.agent.core.ExecutionPermit
import com.skydive.agent.core.PlanStep
import com.skydive.agent.core.StepStatus

data class ActionExecutionResult(
    val status: StepStatus,
    val message: String
)

/** A narrow adapter boundary for registered foreground capability execution. */
interface CapabilityExecutionAdapter {
    suspend fun execute(step: PlanStep): ActionExecutionResult
}

/**
 * Dispatches foreground Android handoffs only after a persisted approval,
 * attempted state and one-use authorization permit have all been verified.
 * Local database notes use LocalDatabaseExecutionAdapter and their own atomic
 * Room transaction; they never pass through this foreground dispatcher.
 */
class ApprovedActionExecutor(context: Context) {
    private val adapters: Map<CapabilityExecutionMode, CapabilityExecutionAdapter> = mapOf(
        CapabilityExecutionMode.ANDROID_HANDOFF to AndroidHandoffExecutionAdapter(context)
    )

    suspend fun execute(taskId: String, step: PlanStep, permit: ExecutionPermit): ActionExecutionResult {
        if (!ActionAuthorizationPolicy.consume(taskId, step, permit)) {
            return ActionExecutionResult(
                StepStatus.FAILED,
                "Execution was blocked because its authorization proof did not match this attempted step."
            )
        }
        val descriptor = CapabilityRegistry.find(step.capability)
            ?: return ActionExecutionResult(StepStatus.FAILED, "This capability is not registered.")
        if (descriptor.executionMode != CapabilityExecutionMode.ANDROID_HANDOFF) {
            return ActionExecutionResult(
                StepStatus.FAILED,
                "This capability must run through its atomic local database execution path."
            )
        }
        if (!descriptor.requiresExplicitApproval) {
            return ActionExecutionResult(StepStatus.FAILED, "This capability is not eligible for execution.")
        }
        return adapters[descriptor.executionMode]?.execute(step)
            ?: ActionExecutionResult(StepStatus.FAILED, "No execution adapter is registered for this capability.")
    }
}
