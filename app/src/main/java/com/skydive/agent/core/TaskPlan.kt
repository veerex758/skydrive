package com.skydive.agent.core

enum class CapabilityId {
    OPEN_SETTINGS,
    OPEN_DIALER,
    OPEN_WEB_LINK,
    SAVE_LOCAL_NOTE,
    OPEN_SUPPORTED_APP,
    COMPOSE_EMAIL,
    CREATE_CALENDAR_EVENT,
    SET_ALARM,
    OPEN_MAPS_SEARCH
}

enum class RiskLevel { LOW, MEDIUM }

enum class StepStatus {
    AWAITING_APPROVAL,
    APPROVED,
    ATTEMPTED,
    HANDOFF_OPENED,
    VERIFIED,
    FAILED,
    UNKNOWN,
    REJECTED
}

data class PlanStep(
    val id: String,
    val capability: CapabilityId,
    val target: String,
    val value: String?,
    val rationale: String,
    val risk: RiskLevel,
    val status: StepStatus = StepStatus.AWAITING_APPROVAL,
    val resultMessage: String? = null,
    val dependsOn: List<String> = emptyList()
)

data class TaskPlan(
    val summary: String,
    val steps: List<PlanStep>,
    val limitations: List<String>
)

data class TaskRecord(
    val id: String,
    val request: String,
    val plan: TaskPlan,
    val state: TaskState,
    val planRevision: Int,
    val approvedRevision: Int?,
    val approvedPlanHash: String?,
    val createdAt: Long,
    val updatedAt: Long
)
