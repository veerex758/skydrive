package com.skydive.agent.core

/** Replaceable on-device model boundary. Model output is a proposal only. */
data class ModelProfile(
    val id: String,
    val displayName: String,
    val version: String,
    val sizeBytes: Long,
    val licenseName: String,
    val sourceUrl: String,
    val sha256: String,
    val estimatedPeakRamMb: Int
)

enum class ModelLoadState { NOT_INSTALLED, INSTALLED, LOADING, READY, UNLOADING, ERROR }
enum class ActionRisk { LOW, MEDIUM, HIGH, CRITICAL }

data class ProposedPlanStep(
    val capabilityId: String,
    val target: String?,
    val arguments: Map<String, String>,
    val risk: ActionRisk,
    val rationale: String
)

data class ProposedTaskPlan(
    val summary: String,
    val steps: List<ProposedPlanStep>,
    val limitations: List<String>,
    val needsUserInput: Boolean
)

sealed interface ModelPlanResult {
    data class Success(val plan: ProposedTaskPlan) : ModelPlanResult
    data class Failure(val reason: String) : ModelPlanResult
}

interface LocalModelEngine {
    suspend fun installedModels(): List<ModelProfile>
    suspend fun load(modelId: String): Result<Unit>
    suspend fun createPlan(request: String, allowedCapabilities: Set<String>): ModelPlanResult
    suspend fun unload()
}
