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
import com.skydive.agent.data.SyncMetadataDao
import com.skydive.agent.data.SyncMetadataEntity
import org.json.JSONObject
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

data class LocalSyncChange(
    val entityType: String,
    val entityId: String,
    val plaintext: String,
    val deleted: Boolean,
    val expectedServerVersion: Long,
    val localUpdatedAt: Long
)

class TaskRepository(
    private val taskDao: TaskDao,
    private val noteDao: NoteDao,
    private val settingsDao: SecureSettingDao,
    private val auditDao: AuditDao,
    private val syncMetadataDao: SyncMetadataDao,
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

    private fun syncEntityKey(entityType: String, entityId: String) = "$entityType:$entityId"

    private suspend fun markSyncDirty(
        entityType: String,
        entityId: String,
        deleted: Boolean = false
    ) {
        val key = syncEntityKey(entityType, entityId)
        val existing = syncMetadataDao.find(key)
        syncMetadataDao.upsert(
            SyncMetadataEntity(
                entityKey = key,
                entityType = entityType,
                entityId = entityId,
                serverVersion = existing?.serverVersion ?: 0L,
                lastSyncedHash = existing?.lastSyncedHash,
                dirty = true,
                deleted = deleted,
                updatedAt = maxOf(System.currentTimeMillis(), (existing?.updatedAt ?: 0L) + 1L)
            )
        )
    }

    suspend fun listDirtySyncChanges(): List<LocalSyncChange> {
        val changes = mutableListOf<LocalSyncChange>()
        for (metadata in syncMetadataDao.findDirty()) {
            if (metadata.deleted) {
                changes += LocalSyncChange(
                    entityType = metadata.entityType,
                    entityId = metadata.entityId,
                    plaintext = JSONObject()
                        .put("deleted", true)
                        .put("entity_type", metadata.entityType)
                        .toString(),
                    deleted = true,
                    expectedServerVersion = metadata.serverVersion,
                    localUpdatedAt = metadata.updatedAt
                )
                continue
            }

            val plaintext = when (metadata.entityType) {
                "task" -> taskDao.findById(metadata.entityId)?.let { entity ->
                    val task = entity.toDomain()
                    JSONObject()
                        .put("id", task.id)
                        .put("request", task.request)
                        .put("plan", PlanParser.encode(task.plan))
                        .put("state", task.state.name)
                        .put("plan_revision", task.planRevision)
                        .put("approved_revision", task.approvedRevision)
                        .put("approved_plan_hash", task.approvedPlanHash)
                        .put("created_at", task.createdAt)
                        .put("updated_at", task.updatedAt)
                        .toString()
                }
                "note" -> noteDao.findById(metadata.entityId)?.let { note ->
                    JSONObject()
                        .put("id", note.id)
                        .put("text", vault.decrypt(note.encryptedText))
                        .put("created_at", note.createdAt)
                        .toString()
                }
                else -> null
            }
            if (plaintext != null) {
                changes += LocalSyncChange(
                    entityType = metadata.entityType,
                    entityId = metadata.entityId,
                    plaintext = plaintext,
                    deleted = false,
                    expectedServerVersion = metadata.serverVersion,
                    localUpdatedAt = metadata.updatedAt
                )
            }
        }
        return changes
    }

    suspend fun markSyncChangeUploaded(
        entityType: String,
        entityId: String,
        serverVersion: Long,
        payloadSha256: String,
        deleted: Boolean,
        expectedLocalUpdatedAt: Long
    ) {
        database.withTransaction {
            val key = syncEntityKey(entityType, entityId)
            val existing = syncMetadataDao.find(key) ?: return@withTransaction
            val changedDuringUpload = existing.updatedAt != expectedLocalUpdatedAt
            syncMetadataDao.upsert(
                SyncMetadataEntity(
                    entityKey = key,
                    entityType = entityType,
                    entityId = entityId,
                    serverVersion = serverVersion,
                    lastSyncedHash = payloadSha256,
                    dirty = changedDuringUpload,
                    deleted = if (changedDuringUpload) existing.deleted else deleted,
                    updatedAt = existing.updatedAt
                )
            )
        }
    }

    suspend fun markConflictResolvedKeepLocal(
        entityType: String,
        entityId: String,
        serverVersion: Long,
        payloadSha256: String,
        chosenLocalPlaintext: String,
        chosenDeleted: Boolean
    ) {
        database.withTransaction {
            val key = syncEntityKey(entityType, entityId)
            val existing = syncMetadataDao.find(key) ?: return@withTransaction
            val currentLocal = listDirtySyncChanges().firstOrNull {
                it.entityType == entityType && it.entityId == entityId
            }
            val localStillMatchesChoice = currentLocal != null &&
                currentLocal.plaintext == chosenLocalPlaintext &&
                currentLocal.deleted == chosenDeleted
            syncMetadataDao.upsert(
                SyncMetadataEntity(
                    entityKey = key,
                    entityType = entityType,
                    entityId = entityId,
                    serverVersion = serverVersion,
                    lastSyncedHash = payloadSha256,
                    dirty = !localStillMatchesChoice,
                    deleted = if (localStillMatchesChoice) chosenDeleted else currentLocal?.deleted ?: existing.deleted,
                    updatedAt = existing.updatedAt
                )
            )
        }
    }

    suspend fun applyRemoteSyncChange(
        entityType: String,
        entityId: String,
        plaintext: String?,
        serverVersion: Long,
        payloadSha256: String,
        deleted: Boolean,
        remoteUpdatedAt: Long,
        forceReplaceDirty: Boolean = false
    ): Boolean = database.withTransaction {
        val key = syncEntityKey(entityType, entityId)
        val currentMetadata = syncMetadataDao.find(key)
        if (currentMetadata?.dirty == true && !forceReplaceDirty) return@withTransaction false

        if (deleted) {
            when (entityType) {
                "task" -> taskDao.deleteById(entityId)
                "note" -> noteDao.deleteById(entityId)
                else -> return@withTransaction false
            }
        } else {
            require(!plaintext.isNullOrBlank()) { "A remote sync payload was empty." }
            val payload = JSONObject(plaintext)
            when (entityType) {
                "task" -> {
                    require(payload.getString("id") == entityId) { "Remote task identity did not match." }
                    val task = TaskEntity(
                        id = entityId,
                        encryptedRequest = vault.encrypt(payload.getString("request")),
                        encryptedPlan = vault.encrypt(PlanParser.encode(PlanParser.decode(payload.getString("plan")))),
                        state = TaskState.valueOf(payload.getString("state")).name,
                        planRevision = payload.getInt("plan_revision"),
                        approvedRevision = if (payload.isNull("approved_revision")) null else payload.optInt("approved_revision"),
                        approvedPlanHash = payload.optString("approved_plan_hash").takeIf { it.isNotBlank() && it != "null" },
                        createdAt = payload.getLong("created_at"),
                        updatedAt = payload.getLong("updated_at")
                    )
                    taskDao.upsert(task)
                }
                "note" -> {
                    require(payload.getString("id") == entityId) { "Remote note identity did not match." }
                    noteDao.insert(
                        NoteEntity(
                            id = entityId,
                            encryptedText = vault.encrypt(payload.getString("text")),
                            createdAt = payload.getLong("created_at")
                        )
                    )
                }
                else -> return@withTransaction false
            }
        }

        syncMetadataDao.upsert(
            SyncMetadataEntity(
                entityKey = key,
                entityType = entityType,
                entityId = entityId,
                serverVersion = serverVersion,
                lastSyncedHash = payloadSha256,
                dirty = false,
                deleted = deleted,
                updatedAt = remoteUpdatedAt
            )
        )
        true
    }

    suspend fun syncMetadataFor(entityType: String, entityId: String): SyncMetadataEntity? =
        syncMetadataDao.find(syncEntityKey(entityType, entityId))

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
            markSyncDirty("task", entity.id)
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
            markSyncDirty("task", taskId)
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

    /**
     * Reconciles a step when execution is interrupted.
     * An approved-but-not-attempted step is returned to review; an attempted
     * step becomes UNKNOWN because an external side effect may already have happened.
     */
    suspend fun interruptActiveStep(
        taskId: String,
        stepId: String,
        reason: String
    ): TaskRecord? {
        val entity = taskDao.findById(taskId) ?: return null
        val current = entity.toDomain()
        val matchingStep = current.plan.steps.firstOrNull { it.id == stepId } ?: return null
        val nextStatus = when (matchingStep.status) {
            StepStatus.APPROVED -> StepStatus.AWAITING_APPROVAL
            StepStatus.ATTEMPTED -> StepStatus.UNKNOWN
            else -> return current
        }
        val updatedPlan = current.plan.copy(
            steps = current.plan.steps.map { step ->
                if (step.id == stepId) step.copy(status = nextStatus, resultMessage = reason) else step
            }
        )
        val nextTaskState = if (nextStatus == StepStatus.UNKNOWN) {
            TaskState.UNCERTAIN
        } else {
            TaskState.NEEDS_REVIEW
        }
        val updated = entity.copy(
            encryptedPlan = vault.encrypt(PlanParser.encode(updatedPlan)),
            state = nextTaskState.name,
            approvedRevision = null,
            approvedPlanHash = null,
            updatedAt = System.currentTimeMillis()
        )
        database.withTransaction {
            taskDao.upsert(updated)
            markSyncDirty("task", taskId)
            auditDao.insert(
                auditEvent(
                    eventType = if (nextStatus == StepStatus.UNKNOWN) {
                        "STEP_INTERRUPTED_UNCERTAIN"
                    } else {
                        "STEP_APPROVAL_REVOKED"
                    },
                    taskId = taskId,
                    details = "stepId=$stepId;status=${nextStatus.name};reason=${reason.take(240)}"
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
            markSyncDirty("task", taskId)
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
            markSyncDirty("task", taskId)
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
        val noteId = UUID.randomUUID().toString()
        val createdAt = System.currentTimeMillis()
        database.withTransaction {
            noteDao.insert(
                NoteEntity(
                    id = noteId,
                    encryptedText = vault.encrypt(text),
                    createdAt = createdAt
                )
            )
            markSyncDirty("note", noteId)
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
        if (key == "cloud_ai_enabled" || key == "ai_routing_mode" || key == "emergency_stop_active") {
            database.withTransaction {
                settingsDao.upsert(setting)
                val eventType = when (key) {
                    "cloud_ai_enabled" -> "CLOUD_AI_CONSENT_UPDATED"
                    "ai_routing_mode" -> "AI_ROUTING_PREFERENCE_UPDATED"
                    else -> if (value == "true") "EMERGENCY_STOP_ACTIVATED" else "EMERGENCY_STOP_CLEARED"
                }
                auditDao.insert(
                    auditEvent(
                        eventType = eventType,
                        taskId = null,
                        details = if (key == "emergency_stop_active") "active=$value" else "$key=$value"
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
            markSyncDirty("task", id, deleted = true)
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
            taskDao.findAllForSync().forEach { markSyncDirty("task", it.id, deleted = true) }
            noteDao.findAllForSync().forEach { markSyncDirty("note", it.id, deleted = true) }
            taskDao.deleteAll()
            noteDao.deleteAll()
            auditDao.deleteAll()
        }
    }

    suspend fun markInterruptedTasks() {
        database.withTransaction {
            val affected = taskDao.markInterruptedAsUncertain(System.currentTimeMillis())
            if (affected > 0) {
                taskDao.findAllForSync()
                    .filter { it.state == TaskState.UNCERTAIN.name }
                    .forEach { markSyncDirty("task", it.id) }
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
