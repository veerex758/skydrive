package com.skydive.agent.core

enum class StepReadiness {
    READY,
    WAITING,
    BLOCKED,
    INVALID
}

/** A dependency is satisfied only by a locally verified result, never by an opened handoff. */
object TaskDependencyPolicy {
    fun readiness(plan: TaskPlan, stepId: String): StepReadiness {
        val stepIndex = plan.steps.indexOfFirst { it.id == stepId }
        if (stepIndex < 0) return StepReadiness.INVALID
        val step = plan.steps[stepIndex]
        if (step.dependsOn.distinct().size != step.dependsOn.size) return StepReadiness.INVALID

        var waiting = false
        for (dependencyId in step.dependsOn) {
            val dependencyIndex = plan.steps.indexOfFirst { it.id == dependencyId }
            if (dependencyIndex < 0 || dependencyIndex >= stepIndex) return StepReadiness.INVALID
            when (plan.steps[dependencyIndex].status) {
                StepStatus.VERIFIED -> Unit
                StepStatus.AWAITING_APPROVAL,
                StepStatus.APPROVED,
                StepStatus.ATTEMPTED -> waiting = true
                StepStatus.HANDOFF_OPENED,
                StepStatus.FAILED,
                StepStatus.UNKNOWN,
                StepStatus.REJECTED -> return StepReadiness.BLOCKED
            }
        }
        return if (waiting) StepReadiness.WAITING else StepReadiness.READY
    }

    fun canRemoveStep(plan: TaskPlan, stepId: String): Boolean =
        plan.steps.none { step -> step.id != stepId && step.dependsOn.contains(stepId) }
}
