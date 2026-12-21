package com.skydive.agent.core

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Short-lived proof that the persisted, user-approved task revision authorized
 * this exact attempted step. It is not intended as a boundary against a
 * compromised app process; it prevents accidental executor calls that bypass
 * the normal approval and recovery flow.
 */
data class ExecutionPermit internal constructor(
    val taskId: String,
    val stepId: String,
    val capability: CapabilityId,
    val planRevision: Int,
    val approvedPlanHash: String,
    internal val nonce: String,
    internal val issuedAtMs: Long
)

object ActionAuthorizationPolicy {
    private const val PERMIT_TTL_MS = 60_000L
    private const val CONSUMED_PERMIT_RETENTION_MS = 5 * 60_000L
    private val consumedPermits = ConcurrentHashMap<String, Long>()

    fun authorize(
        record: TaskRecord,
        stepId: String,
        emergencyStopActive: Boolean
    ): ExecutionPermit {
        require(!emergencyStopActive) { "Emergency stop is active; execution is blocked." }
        require(record.state == TaskState.APPROVED || record.state == TaskState.RUNNING) {
            "The task is not in an executable approved state."
        }
        require(record.planRevision > 0 && record.approvedRevision == record.planRevision) {
            "The task approval is missing or belongs to an older plan revision."
        }
        val approvedHash = record.approvedPlanHash
            ?: throw IllegalStateException("The persisted approval receipt is missing.")
        require(approvedHash == PlanParser.approvalHash(record.plan)) {
            "The approved plan changed. Review it again before execution."
        }
        val step = record.plan.steps.firstOrNull { it.id == stepId }
            ?: throw IllegalArgumentException("The approved step no longer exists.")
        val descriptor = CapabilityRegistry.require(step.capability)
        require(descriptor.requiresExplicitApproval) {
            "This capability is not eligible for execution through the approval flow."
        }
        require(step.risk == descriptor.risk) {
            "The step risk does not match the registered capability risk."
        }
        require(step.status == StepStatus.ATTEMPTED) {
            "Only a persisted, attempted step can be dispatched to an execution adapter."
        }
        require(TaskDependencyPolicy.readiness(record.plan, stepId) == StepReadiness.READY) {
            "The step's prerequisites are not verified."
        }
        return ExecutionPermit(
            taskId = record.id,
            stepId = step.id,
            capability = step.capability,
            planRevision = record.planRevision,
            approvedPlanHash = approvedHash,
            nonce = UUID.randomUUID().toString(),
            issuedAtMs = System.currentTimeMillis()
        )
    }

    fun permits(taskId: String, step: PlanStep, permit: ExecutionPermit): Boolean {
        val now = System.currentTimeMillis()
        return step.status == StepStatus.ATTEMPTED &&
            taskId.isNotBlank() &&
            permit.taskId == taskId &&
            permit.stepId == step.id &&
            permit.capability == step.capability &&
            permit.planRevision > 0 &&
            permit.approvedPlanHash.matches(Regex("^[0-9a-f]{64}$")) &&
            permit.issuedAtMs <= now &&
            now - permit.issuedAtMs <= PERMIT_TTL_MS
    }

    /** Atomically consumes a permit so a successful or uncertain dispatch cannot be replayed. */
    fun consume(taskId: String, step: PlanStep, permit: ExecutionPermit): Boolean {
        if (!permits(taskId, step, permit)) return false
        val now = System.currentTimeMillis()
        if (consumedPermits.size >= 256) {
            consumedPermits.entries.removeAll { now - it.value > CONSUMED_PERMIT_RETENTION_MS }
        }
        return consumedPermits.putIfAbsent(permit.nonce, now) == null
    }
}
