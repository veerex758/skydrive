package com.skydive.agent.core

import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.skydive.agent.data.AuditDao
import com.skydive.agent.data.AuditEventEntity
import com.skydive.agent.data.KeystoreVault
import com.skydive.agent.data.NoteDao
import com.skydive.agent.data.NoteEntity
import com.skydive.agent.data.SecureSettingDao
import com.skydive.agent.data.SecureSettingEntity
import com.skydive.agent.data.TaskDao
import com.skydive.agent.data.TaskEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

data class PrivateNote(
    val id: String,
    val text: String,
    val createdAt: Long
)

data class AuditEvent(
    val id: String,
    val taskId: String?,
    val eventType: String,
    val details: String,
    val createdAt: Long
)

class TaskRepository(
    private val taskDao: TaskDao,
    private val noteDao: NoteDao,
    private val settingsDao: SecureSettingDao,
    private val auditDao: AuditDao,
    private val database: RoomDatabase,
    private val vault: KeystoreVault
) {
    fun observeTasks(): Flow<List<TaskRecord>> =
        taskDao.observeAll().map { entities ->
            entities.mapNotNull { entity -> runCatching { entity.toDomain() }.getOrNull() }
        }

    fun observeNotes(): Flow<List<PrivateNote>> =
        noteDao.observeAll().map { entities ->
            entities.mapNotNull { entity ->
                runCatching {
                    PrivateNote(entity.id, vault.decrypt(entity.encryptedText), entity.createdAt)
                }.getOrNull()
            }
        }

    fun observeAuditEvents(): Flow<List<AuditEvent>> =
        auditDao.observeAll().map { entities ->
            entities.mapNotNull { entity ->
                runCatching {
                    AuditEvent(
                        id = entity.id,
                        taskId = entity.taskId,
                        eventType = entity.eventType,
                        details = vault.decrypt(entity.encryptedDetails),
                        createdAt = entity.createdAt
                    )
                }.getOrNull()
            }
        }

    private fun auditEvent(
        eventType: String,
        taskId: String?,
        details: String
    ): AuditEventEntity = AuditEventEntity(
        id = UUID.randomUUID().toString(),
        taskId = taskId,
        eventType = eventType,
        encryptedDetails = vault.encrypt(details),
        createdAt = System.currentTimeMillis()
    )

    suspend fun create(request: String, plan: TaskPlan): TaskRecord {
        val now = System.currentTimeMillis()
        val entity = TaskEntity(
            id = UUID.randomUUID().toString(),
            encryptedRequest = vault.encrypt(request),
            encryptedPlan = vault.encrypt(PlanParser.encode(plan)),
            state = TaskState.NEEDS_REVIEW.name,
            planRevision = 1,
            approvedRevision = null,
            approvedPlanHash = null,
            createdAt = now,
            updatedAt = now
        )
        database.withTransaction {
            taskDao.upsert(entity)
            auditDao.insert(
                auditEvent(
                    eventType = "TASK_CREATED",
                    taskId = entity.id,
                    details = "state=NEEDS_REVIEW;revision=1"
                )
            )
        }
        return entity.toDomain()
    }

    suspend fun get(id: String): TaskRecord? =
        taskDao.findById(id)?.let { runCatching { it.toDomain() }.getOrNull() }

    suspend fun setStepStatus(
        taskId: String,
        stepId: String,
        status: StepStatus,
        message: String? = null
    ): TaskRecord? {
        val entity = taskDao.findById(taskId) ?: return null
        val current = entity.toDomain()
        val matchingStep = current.plan.steps.firstOrNull { it.id == stepId } ?: return null
        val validTransition = when (status) {
            StepStatus.APPROVED -> matchingStep.status == StepStatus.AWAITING_APPROVAL
            StepStatus.ATTEMPTED -> matchingStep.status == StepStatus.APPROVED
            StepStatus.VERIFIED,
            StepStatus.HANDOFF_OPENED,
            StepStatus.FAILED,
            StepStatus.UNKNOWN -> matchingStep.status == StepStatus.ATTEMPTED
            StepStatus.REJECTED -> matchingStep.status == StepStatus.AWAITING_APPROVAL
            StepStatus.AWAITING_APPROVAL -> false
        }
        require(validTransition) {
            "Invalid step status transition: " + matchingStep.status + " -> " + status
        }
        val updatedPlan = current.plan.copy(
            steps = current.plan.steps.map { step ->
                if (step.id == stepId) step.copy(status = status, resultMessage = message) else step
            }
        )
        val terminalStatuses = setOf(
            StepStatus.VERIFIED, StepStatus.HANDOFF_OPENED, StepStatus.REJECTED
        )
        val newState = when {
            updatedPlan.steps.all { it.status == StepStatus.REJECTED } -> TaskState.REJECTED
            updatedPlan.steps.all { it.status in terminalStatuses } -> TaskState.COMPLETED
            status == StepStatus.FAILED -> TaskState.FAILED
            status == StepStatus.UNKNOWN -> TaskState.UNCERTAIN
            else -> current.state
        }
        val updated = entity.copy(
            encryptedPlan = vault.encrypt(PlanParser.encode(updatedPlan)),
            state = newState.name,
            updatedAt = System.currentTimeMillis()
        )
        database.withTransaction {
            taskDao.upsert(updated)
            auditDao.insert(
                auditEvent(
                    eventType = "STEP_STATUS_CHANGED",
                    taskId = taskId,
                    details = "stepId=$stepId;status=${status.name};taskState=${newState.name}"
                )
            )
        }
        return updated.toDomain()
    }

    suspend fun removeStep(taskId: String, stepId: String): TaskRecord? {
        val entity = taskDao.findById(taskId) ?: return null
        val current = entity.toDomain()
        require(current.state == TaskState.NEEDS_REVIEW) {
            "A plan can only be edited before any step has been approved."
        }
        val matchingStep = current.plan.steps.firstOrNull { it.id == stepId } ?: return null
        require(matchingStep.status == StepStatus.AWAITING_APPROVAL) {
            "Only an unapproved step can be removed. Rejected or attempted steps remain in task history."
        }
        val revised = current.plan.copy(steps = current.plan.steps.filterNot { it.id == stepId })
        require(revised.steps.isNotEmpty()) { "A plan must keep at least one step." }
        val updated = entity.copy(
            encryptedPlan = vault.encrypt(PlanParser.encode(revised)),
            state = TaskState.NEEDS_REVIEW.name,
            planRevision = current.planRevision + 1,
            approvedRevision = null,
            approvedPlanHash = null,
            updatedAt = System.currentTimeMillis()
        )
        database.withTransaction {
            taskDao.upsert(updated)
            auditDao.insert(
                auditEvent(
                    eventType = "PLAN_STEP_REMOVED",
                    taskId = taskId,
                    details = "stepId=$stepId;revision=${current.planRevision + 1}"
                )
            )
        }
        return updated.toDomain()
    }

    suspend fun approveStep(taskId: String, stepId: String): TaskRecord? {
        val entity = taskDao.findById(taskId) ?: return null
        val current = entity.toDomain()
        require(current.state in setOf(TaskState.NEEDS_REVIEW, TaskState.APPROVED)) {
            "This task is not awaiting an approved step."
        }
        require(current.plan.steps.any { it.id == stepId && it.status == StepStatus.AWAITING_APPROVAL }) {
            "This step is no longer awaiting approval."
        }
        val hash = PlanParser.approvalHash(current.plan)
        if (current.approvedRevision == current.planRevision &&
            current.approvedPlanHash != null && current.approvedPlanHash != hash
        ) {
            error("The approved plan changed. Review it again before approving another step.")
        }

        val updatedPlan = current.plan.copy(
            steps = current.plan.steps.map { step ->
                if (step.id == stepId) step.copy(status = StepStatus.APPROVED) else step
            }
        )
        val updated = entity.copy(
            encryptedPlan = vault.encrypt(PlanParser.encode(updatedPlan)),
            state = TaskState.APPROVED.name,
            approvedRevision = current.planRevision,
            approvedPlanHash = hash,
            updatedAt = System.currentTimeMillis()
        )
        database.withTransaction {
            taskDao.upsert(updated)
            auditDao.insert(
                auditEvent(
                    eventType = "STEP_APPROVED",
                    taskId = taskId,
                    details = "stepId=$stepId;revision=${current.planRevision};approvalHash=$hash"
                )
            )
        }
        return updated.toDomain()
    }

    suspend fun addLocalNote(text: String) {
        database.withTransaction {
            noteDao.insert(
                NoteEntity(
                    id = UUID.randomUUID().toString(),
                    encryptedText = vault.encrypt(text),
                    createdAt = System.currentTimeMillis()
                )
            )
            auditDao.insert(
                auditEvent(
                    eventType = "PRIVATE_NOTE_SAVED",
                    taskId = null,
                    details = "characterCount=${text.length}"
                )
            )
        }
    }

    suspend fun saveSetting(key: String, value: String) {
        val setting = SecureSettingEntity(key, vault.encrypt(value), System.currentTimeMillis())
        if (key == "cloud_ai_enabled" || key == "ai_routing_mode") {
            database.withTransaction {
                settingsDao.upsert(setting)
                auditDao.insert(
                    auditEvent(
                        eventType = if (key == "cloud_ai_enabled") {
                            "CLOUD_AI_CONSENT_UPDATED"
                        } else {
                            "AI_ROUTING_PREFERENCE_UPDATED"
                        },
                        taskId = null,
                        details = "$key=$value"
                    )
                )
            }
        } else {
            settingsDao.upsert(setting)
        }
    }

    suspend fun loadSetting(key: String): String? =
        settingsDao.find(key)?.let { vault.decrypt(it.encryptedValue) }

    suspend fun deleteTask(id: String): Boolean {
        val entity = taskDao.findById(id) ?: return false
        val task = entity.toDomain()
        require(task.state in setOf(
            TaskState.NEEDS_REVIEW,
            TaskState.COMPLETED,
            TaskState.REJECTED,
            TaskState.FAILED,
            TaskState.CANCELLED
        )) {
            "This task cannot be deleted while its action is active or its outcome is uncertain."
        }
        database.withTransaction {
            taskDao.deleteById(id)
            auditDao.insert(
                auditEvent(
                    eventType = "TASK_DELETED",
                    taskId = id,
                    details = "previousState=${task.state.name}"
                )
            )
        }
        return true
    }

    suspend fun clearHistory() {
        database.withTransaction {
            taskDao.deleteAll()
            noteDao.deleteAll()
            auditDao.deleteAll()
        }
    }

    suspend fun markInterruptedTasks() {
        database.withTransaction {
            val affected = taskDao.markInterruptedAsUncertain(System.currentTimeMillis())
            if (affected > 0) {
                auditDao.insert(
                    auditEvent(
                        eventType = "INTERRUPTED_TASKS_MARKED_UNCERTAIN",
                        taskId = null,
                        details = "affectedTasks=$affected"
                    )
                )
            }
        }
    }

    private fun TaskEntity.toDomain() = TaskRecord(
        id = id,
        request = vault.decrypt(encryptedRequest),
        plan = PlanParser.decode(vault.decrypt(encryptedPlan)),
        state = TaskState.valueOf(state),
        planRevision = planRevision,
        approvedRevision = approvedRevision,
        approvedPlanHash = approvedPlanHash,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}
