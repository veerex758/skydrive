package com.skydive.agent.core

import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.skydive.agent.data.AuditDao
import com.skydive.agent.data.AuditEventEntity
import com.skydive.agent.data.AgentMemoryDao
import com.skydive.agent.data.AgentMemoryEntity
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

data class PrivateNote(
    val id: String,
    val text: String,
    val createdAt: Long
)

data class PrivateMemory(
    val id: String,
    val category: MemoryCategory,
    val title: String,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long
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

enum class ApprovedLocalStepStatus {
    COMPLETED, ALREADY_COMPLETED, STOPPED, NOT_FOUND, NOT_APPROVED, UNSUPPORTED
}

data class ApprovedLocalStepResult(
    val status: ApprovedLocalStepStatus,
    val message: String
)

class TaskRepository(
    private val taskDao: TaskDao,
    private val noteDao: NoteDao,
    private val memoryDao: AgentMemoryDao,
    private val settingsDao: SecureSettingDao,
    private val auditDao: AuditDao,
    private val syncMetadataDao: SyncMetadataDao,
    private val database: RoomDatabase,
    private val vault: KeystoreVault,
    /**
     * Read the synchronous emergency-stop preference at the transaction boundary.
     * A worker's earlier preflight check is not sufficient: the user may activate
     * emergency stop between that check and this transaction.
     */
    private val emergencyStopPreference: () -> Boolean = { false }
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

    fun observeMemories(): Flow<List<PrivateMemory>> =
        memoryDao.observeAll().map { entities ->
            entities.mapNotNull { entity ->
                runCatching { entity.toDomainMemory() }.getOrNull()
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

    suspend fun searchMemory(query: String, limit: Int = 5): List<LocalMemoryHit> =
        withContext(Dispatchers.IO) {
        val records = mutableListOf<LocalMemoryRecord>()
        taskDao.findRecentForMemory().forEach { entity ->
            runCatching { entity.toDomain() }.getOrNull()?.let { task ->
                records += LocalMemoryRecord(
                    id = task.id,
                    kind = "task",
                    title = task.plan.summary,
                    content = task.request + " " + task.plan.steps.joinToString(" ") { it.rationale },
                    updatedAt = task.updatedAt
                )
            }
        }
        noteDao.findRecentForMemory().forEach { entity ->
            runCatching { vault.decrypt(entity.encryptedText) }.getOrNull()?.let { noteText ->
                records += LocalMemoryRecord(
                    id = entity.id,
                    kind = "private note",
                    title = "Private note",
                    content = noteText,
                    updatedAt = entity.createdAt
                )
            }
        }
        memoryDao.findRecentForMemory().forEach { entity ->
            runCatching { entity.toDomainMemory() }.getOrNull()?.let { memory ->
                records += LocalMemoryRecord(
                    id = memory.id,
                    kind = memory.category.label.lowercase(),
                    title = memory.title,
                    content = memory.content,
                    updatedAt = memory.updatedAt
                )
            }
        }
        LocalMemorySearch.search(query, records, limit)
    }

    suspend fun localMemoryContext(query: String): String =
        searchMemory(query, limit = 5).joinToString("\n") { hit ->
            "[" + hit.kind + "] " + hit.title + ": " + hit.excerpt
        }.take(2_000)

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
                "preference" -> memoryDao.findById(metadata.entityId)?.let { memory ->
                    val domain = memory.toDomainMemory()
                    JSONObject()
                        .put("id", domain.id)
                        .put("category", domain.category.name)
                        .put("title", domain.title)
                        .put("content", domain.content)
                        .put("created_at", domain.createdAt)
                        .put("updated_at", domain.updatedAt)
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
                "preference" -> memoryDao.deleteById(entityId)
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
                "preference" -> {
                    require(payload.getString("id") == entityId) { "Remote memory identity did not match." }
                    val category = MemoryCategory.valueOf(payload.getString("category"))
                    val title = payload.getString("title")
                    val content = payload.getString("content")
                    validateMemory(title, content)
                    memoryDao.upsert(
                        AgentMemoryEntity(
                            id = entityId,
                            category = category.name,
                            encryptedTitle = vault.encrypt(title),
                            encryptedContent = vault.encrypt(content),
                            createdAt = payload.getLong("created_at"),
                            updatedAt = payload.getLong("updated_at")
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

    suspend fun createAppDataBackupSnapshot(): AppDataBackupSnapshot =
        database.withTransaction {
            val tasks = taskDao.findAllForSync().map { entity ->
                val task = entity.toDomain()
                PortableTaskRecord(
                    request = task.request,
                    encodedPlan = PlanParser.encode(task.plan),
                    state = task.state.name,
                    createdAt = task.createdAt,
                    updatedAt = task.updatedAt
                )
            }
            val notes = noteDao.findAllForSync().map { entity ->
                PortableNoteRecord(
                    text = vault.decrypt(entity.encryptedText),
                    createdAt = entity.createdAt
                )
            }
            val memories = memoryDao.findAllForBackup().map { entity ->
                val memory = entity.toDomainMemory()
                PortableMemoryRecord(
                    category = memory.category.name,
                    title = memory.title,
                    content = memory.content,
                    createdAt = memory.createdAt,
                    updatedAt = memory.updatedAt
                )
            }
            AppDataBackupSnapshot(
                exportedAt = System.currentTimeMillis(),
                tasks = tasks,
                notes = notes,
                memories = memories
            )
        }

    suspend fun restoreAppDataBackupSnapshot(
        snapshot: AppDataBackupSnapshot
    ): RestoredAppDataCounts = database.withTransaction {
        // Validate again at the persistence boundary. The ZIP/crypto layer is not trusted to
        // provide a semantically valid record set.
        AppDataBackupCodec.validateSnapshot(snapshot)
        val now = System.currentTimeMillis()
        var restoredTasks = 0
        var restoredNotes = 0
        var restoredMemories = 0
        val recoveryReason =
            "Restored from a backup. Review this task and its approved steps before continuing."

        snapshot.tasks.forEach { backup ->
            val originalPlan = PlanParser.decode(backup.encodedPlan)
            val originalState = TaskState.valueOf(backup.state)
            val recovered = TaskRecoveryPolicy.recover(
                originalState,
                originalPlan,
                recoveryReason
            )
            val safePlan = recovered?.plan ?: originalPlan.copy(
                steps = originalPlan.steps.map { step ->
                    when (step.status) {
                        StepStatus.APPROVED -> step.copy(
                            status = StepStatus.AWAITING_APPROVAL,
                            resultMessage = recoveryReason
                        )
                        StepStatus.ATTEMPTED -> step.copy(
                            status = StepStatus.UNKNOWN,
                            resultMessage = recoveryReason
                        )
                        else -> step
                    }
                }
            )
            val safeState = recovered?.state ?: when {
                safePlan.steps.any { it.status == StepStatus.UNKNOWN } -> TaskState.UNCERTAIN
                safePlan.steps.any { it.status == StepStatus.APPROVED } -> TaskState.NEEDS_REVIEW
                else -> originalState
            }
            val taskId = UUID.randomUUID().toString()
            taskDao.upsert(
                TaskEntity(
                    id = taskId,
                    encryptedRequest = vault.encrypt(backup.request),
                    encryptedPlan = vault.encrypt(PlanParser.encode(safePlan)),
                    state = safeState.name,
                    planRevision = 1,
                    approvedRevision = null,
                    approvedPlanHash = null,
                    createdAt = backup.createdAt,
                    updatedAt = maxOf(now, backup.updatedAt + 1L)
                )
            )
            markSyncDirty("task", taskId)
            restoredTasks++
        }

        snapshot.notes.forEach { backup ->
            val noteId = UUID.randomUUID().toString()
            noteDao.insert(
                NoteEntity(
                    id = noteId,
                    encryptedText = vault.encrypt(backup.text),
                    createdAt = backup.createdAt
                )
            )
            markSyncDirty("note", noteId)
            restoredNotes++
        }

        snapshot.memories.forEach { backup ->
            val category = MemoryCategory.valueOf(backup.category)
            validateMemory(backup.title, backup.content)
            val memoryId = UUID.randomUUID().toString()
            memoryDao.upsert(
                AgentMemoryEntity(
                    id = memoryId,
                    category = category.name,
                    encryptedTitle = vault.encrypt(backup.title),
                    encryptedContent = vault.encrypt(backup.content),
                    createdAt = backup.createdAt,
                    updatedAt = maxOf(now, backup.updatedAt + 1L)
                )
            )
            markSyncDirty("preference", memoryId)
            restoredMemories++
        }

        auditDao.insert(
            auditEvent(
                eventType = "APP_DATA_BACKUP_RESTORED",
                taskId = null,
                details = "tasks=$restoredTasks;notes=$restoredNotes;memories=$restoredMemories;pendingApprovalsReset=true"
            )
        )
        RestoredAppDataCounts(restoredTasks, restoredNotes, restoredMemories)
    }

    suspend fun recordCodeRunAudit(eventType: String, details: String) {
        require(eventType in setOf(
            "CODE_RUN_REQUESTED",
            "CODE_RUN_COMPLETED",
            "CODE_RUN_FAILED",
            "CODE_RUN_CANCELLED"
        )) { "Unsupported coding audit event." }
        require(details.length <= 512) { "Coding audit details exceed the allowed limit." }
        database.withTransaction {
            auditDao.insert(
                auditEvent(
                    eventType = eventType,
                    taskId = null,
                    details = details
                )
            )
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
    ): TaskRecord? = database.withTransaction {
        // Serialize the read, transition check, state update and audit as one unit.
        val entity = taskDao.findById(taskId) ?: return@withTransaction null
        val current = entity.toDomain()
        val matchingStep = current.plan.steps.firstOrNull { it.id == stepId }
            ?: return@withTransaction null
        val validTransition = when (status) {
            // Approval has its own transaction because it must persist the exact
            // current plan revision and canonical hash with the approved step.
            StepStatus.APPROVED -> false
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
        if (status == StepStatus.REJECTED) {
            require(TaskApprovalPolicy.canChangePendingSteps(current.plan.steps)) {
                "Resolve the currently active or uncertain step before rejecting another step."
            }
        }
        val updatedPlan = current.plan.copy(
            steps = current.plan.steps.map { step ->
                if (step.id == stepId) step.copy(status = status, resultMessage = message) else step
            }
        )
        val newState = TaskCompletionPolicy.resolve(updatedPlan.steps, current.state)
        val updated = entity.copy(
            encryptedPlan = vault.encrypt(PlanParser.encode(updatedPlan)),
            state = newState.name,
            updatedAt = maxOf(System.currentTimeMillis(), entity.updatedAt + 1L)
        )
        taskDao.upsert(updated)
        markSyncDirty("task", taskId)
        auditDao.insert(
            auditEvent(
                eventType = "STEP_STATUS_CHANGED",
                taskId = taskId,
                details = "stepId=" + stepId + ";status=" + status.name + ";taskState=" + newState.name
            )
        )
        updated.toDomain()
    }

    /**
     * Resolves an interrupted attempted action only after the user checks its
     * real-world outcome. "Not completed" is recorded as FAILED, never re-queued.
     */
    suspend fun resolveUncertainStep(
        taskId: String,
        stepId: String,
        completed: Boolean
    ): TaskRecord? = database.withTransaction {
        val entity = taskDao.findById(taskId) ?: return@withTransaction null
        val current = entity.toDomain()
        require(current.state == TaskState.UNCERTAIN) {
            "Only a task with an uncertain outcome can be resolved this way."
        }
        val matchingStep = current.plan.steps.firstOrNull { it.id == stepId }
            ?: return@withTransaction null
        require(matchingStep.status == StepStatus.UNKNOWN) {
            "This step is not awaiting uncertain-outcome review."
        }

        val resolvedStatus = if (completed) StepStatus.VERIFIED else StepStatus.FAILED
        val resolutionMessage = if (completed) {
            "The user checked the target app and confirmed this interrupted action completed. SpaceDrive did not replay it."
        } else {
            "The user checked the target app and confirmed this interrupted action did not complete. SpaceDrive did not replay it; create a new request if needed."
        }
        val updatedPlan = current.plan.copy(
            steps = current.plan.steps.map { step ->
                if (step.id == stepId) {
                    step.copy(status = resolvedStatus, resultMessage = resolutionMessage)
                } else step
            }
        )
        val nextState = TaskCompletionPolicy.resolve(updatedPlan.steps, TaskState.UNCERTAIN)
        val updated = entity.copy(
            encryptedPlan = vault.encrypt(PlanParser.encode(updatedPlan)),
            state = nextState.name,
            approvedRevision = null,
            approvedPlanHash = null,
            updatedAt = maxOf(System.currentTimeMillis(), entity.updatedAt + 1L)
        )
        taskDao.upsert(updated)
        markSyncDirty("task", taskId)
        auditDao.insert(
            auditEvent(
                eventType = "UNCERTAIN_STEP_USER_RESOLVED",
                taskId = taskId,
                details = "stepId=$stepId;outcome=" +
                    (if (completed) "COMPLETED" else "NOT_COMPLETED") +
                    ";taskState=" + nextState.name + ";replayed=false"
            )
        )
        updated.toDomain()
    }

    suspend fun confirmHandoffOutcome(taskId: String, stepId: String): TaskRecord? =
        database.withTransaction {
            val entity = taskDao.findById(taskId) ?: return@withTransaction null
            val current = entity.toDomain()
            val step = current.plan.steps.firstOrNull { it.id == stepId }
                ?: return@withTransaction null
            require(step.status == StepStatus.HANDOFF_OPENED) {
                "Only an opened external-app handoff can be confirmed by the user."
            }
            val updatedPlan = current.plan.copy(
                steps = current.plan.steps.map { candidate ->
                    if (candidate.id == stepId) {
                        candidate.copy(
                            status = StepStatus.VERIFIED,
                            resultMessage = "The user confirmed the external-app handoff outcome."
                        )
                    } else candidate
                }
            )
            val nextState = TaskCompletionPolicy.resolve(updatedPlan.steps, TaskState.NEEDS_REVIEW)
            val now = maxOf(System.currentTimeMillis(), entity.updatedAt + 1L)
            val updated = entity.copy(
                encryptedPlan = vault.encrypt(PlanParser.encode(updatedPlan)),
                state = nextState.name,
                updatedAt = now
            )
            taskDao.upsert(updated)
            markSyncDirty("task", taskId)
            auditDao.insert(
                auditEvent(
                    eventType = "HANDOFF_OUTCOME_USER_CONFIRMED",
                    taskId = taskId,
                    details = "stepId=" + stepId + ";taskState=" + nextState.name
                )
            )
            updated.toDomain()
        }

    /**
     * Reconciles a step when execution is interrupted.
     * An approved-but-not-attempted step is returned to review; an attempted
     * step becomes UNKNOWN because an external side effect may already have happened.
     */
    suspend fun pauseTask(taskId: String): TaskRecord? = database.withTransaction {
        val entity = taskDao.findById(taskId) ?: return@withTransaction null
        val current = entity.toDomain()
        require(TaskPausePolicy.canPause(current)) {
            "Only currently approved, not-yet-attempted local-note work can be paused. Started actions and external handoffs must be reviewed."
        }
        val approvedSteps = TaskPausePolicy.approvedLocalSteps(current)
        val managed = ManagedTask(
            id = current.id,
            request = current.request,
            state = current.state,
            planRevision = current.planRevision,
            approvedRevision = current.approvedRevision
        )
        val paused = TaskStateMachine.transition(managed, TaskState.PAUSED)
            ?: throw IllegalStateException("This task does not have a current approval to preserve.")
        require(
            current.approvedRevision == current.planRevision &&
                current.approvedPlanHash == PlanParser.approvalHash(current.plan)
        ) {
            "The approved plan changed. Review it again before pausing."
        }
        val updated = entity.copy(
            state = paused.state.name,
            updatedAt = maxOf(System.currentTimeMillis(), entity.updatedAt + 1L)
        )
        taskDao.upsert(updated)
        markSyncDirty("task", taskId)
        auditDao.insert(
            auditEvent(
                eventType = "TASK_PAUSED",
                taskId = taskId,
                details = "approvedLocalSteps=" + approvedSteps.size + ";approvalRetained=true"
            )
        )
        updated.toDomain()
    }

    suspend fun resumeTask(taskId: String): TaskRecord? = database.withTransaction {
        val entity = taskDao.findById(taskId) ?: return@withTransaction null
        val current = entity.toDomain()
        require(TaskPausePolicy.canResume(current)) {
            "This task no longer has the same valid approval for queued local-note work. Review it again before continuing."
        }
        val approvedSteps = TaskPausePolicy.approvedLocalSteps(current)
        val managed = ManagedTask(
            id = current.id,
            request = current.request,
            state = current.state,
            planRevision = current.planRevision,
            approvedRevision = current.approvedRevision
        )
        val resumed = TaskStateMachine.transition(managed, TaskState.APPROVED)
            ?: throw IllegalStateException("This paused task no longer has a valid approval.")
        val updated = entity.copy(
            state = resumed.state.name,
            updatedAt = maxOf(System.currentTimeMillis(), entity.updatedAt + 1L)
        )
        taskDao.upsert(updated)
        markSyncDirty("task", taskId)
        auditDao.insert(
            auditEvent(
                eventType = "TASK_RESUMED",
                taskId = taskId,
                details = "approvedLocalSteps=" + approvedSteps.size + ";approvalRetained=true"
            )
        )
        updated.toDomain()
    }

    suspend fun interruptActiveStep(
        taskId: String,
        stepId: String,
        reason: String
    ): TaskRecord? = database.withTransaction {
        val entity = taskDao.findById(taskId) ?: return@withTransaction null
        val current = entity.toDomain()
        val matchingStep = current.plan.steps.firstOrNull { it.id == stepId }
            ?: return@withTransaction null
        if (current.state == TaskState.PAUSED && matchingStep.status == StepStatus.APPROVED) {
            return@withTransaction current
        }
        val nextStatus = when (matchingStep.status) {
            StepStatus.APPROVED -> StepStatus.AWAITING_APPROVAL
            StepStatus.ATTEMPTED -> StepStatus.UNKNOWN
            else -> return@withTransaction current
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
            updatedAt = maxOf(System.currentTimeMillis(), entity.updatedAt + 1L)
        )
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
                details = "stepId=" + stepId + ";status=" + nextStatus.name + ";reason=" + reason.take(240)
            )
        )
        updated.toDomain()
    }

    suspend fun removeStep(taskId: String, stepId: String): TaskRecord? = database.withTransaction {
        val entity = taskDao.findById(taskId) ?: return@withTransaction null
        val current = entity.toDomain()
        require(current.state == TaskState.NEEDS_REVIEW) {
            "A plan can only be edited before any step has been approved."
        }
        require(TaskApprovalPolicy.canChangePendingSteps(current.plan.steps)) {
            "Resolve the currently active or uncertain step before editing this plan."
        }
        val matchingStep = current.plan.steps.firstOrNull { it.id == stepId }
            ?: return@withTransaction null
        require(matchingStep.status == StepStatus.AWAITING_APPROVAL) {
            "Only an unapproved step can be removed. Rejected or attempted steps remain in task history."
        }
        require(TaskDependencyPolicy.canRemoveStep(current.plan, stepId)) {
            "Remove or revise the dependent steps before removing this prerequisite."
        }
        val revised = current.plan.copy(steps = current.plan.steps.filterNot { it.id == stepId })
        require(revised.steps.isNotEmpty()) { "A plan must keep at least one step." }
        val updated = entity.copy(
            encryptedPlan = vault.encrypt(PlanParser.encode(revised)),
            state = TaskState.NEEDS_REVIEW.name,
            planRevision = current.planRevision + 1,
            approvedRevision = null,
            approvedPlanHash = null,
            updatedAt = maxOf(System.currentTimeMillis(), entity.updatedAt + 1L)
        )
        taskDao.upsert(updated)
        markSyncDirty("task", taskId)
        auditDao.insert(
            auditEvent(
                eventType = "PLAN_STEP_REMOVED",
                taskId = taskId,
                details = "stepId=" + stepId + ";revision=" + (current.planRevision + 1)
            )
        )
        updated.toDomain()
    }

    suspend fun approveStep(taskId: String, stepId: String): TaskRecord? = database.withTransaction {
        // Approval is a read-check-write transaction: no stale plan can be approved
        // between a planner update and the approval receipt being persisted.
        val entity = taskDao.findById(taskId) ?: return@withTransaction null
        val current = entity.toDomain()
        require(current.state in setOf(TaskState.NEEDS_REVIEW, TaskState.APPROVED)) {
            "This task is not awaiting an approved step."
        }
        require(TaskApprovalPolicy.canApproveNextStep(current.plan.steps)) {
            "Finish or review the already approved step before approving another action in this task."
        }
        val step = current.plan.steps.firstOrNull {
            it.id == stepId && it.status == StepStatus.AWAITING_APPROVAL
        } ?: throw IllegalArgumentException("This step is no longer awaiting approval.")
        val readiness = TaskDependencyPolicy.readiness(current.plan, step.id)
        require(readiness == StepReadiness.READY) {
            when (readiness) {
                StepReadiness.WAITING -> "Complete and verify this step's prerequisites before approving it."
                StepReadiness.BLOCKED -> "A prerequisite did not complete successfully; review the task before continuing."
                StepReadiness.INVALID -> "The task contains an invalid dependency. Rebuild the plan before continuing."
                StepReadiness.READY -> "The step is ready."
            }
        }
        val hash = PlanParser.approvalHash(current.plan)
        if (current.approvedRevision == current.planRevision &&
            current.approvedPlanHash != null && current.approvedPlanHash != hash
        ) {
            error("The approved plan changed. Review it again before approving another step.")
        }

        val updatedPlan = current.plan.copy(
            steps = current.plan.steps.map { candidate ->
                if (candidate.id == stepId) candidate.copy(status = StepStatus.APPROVED) else candidate
            }
        )
        val updated = entity.copy(
            encryptedPlan = vault.encrypt(PlanParser.encode(updatedPlan)),
            state = TaskState.APPROVED.name,
            approvedRevision = current.planRevision,
            approvedPlanHash = hash,
            updatedAt = maxOf(System.currentTimeMillis(), entity.updatedAt + 1L)
        )
        taskDao.upsert(updated)
        markSyncDirty("task", taskId)
        auditDao.insert(
            auditEvent(
                eventType = "STEP_APPROVED",
                taskId = taskId,
                details = "stepId=" + stepId + ";revision=" + current.planRevision + ";approvalHash=" + hash
            )
        )
        updated.toDomain()
    }

    /**
     * Runs an approved private-note step as one SQLite transaction.
     * The encrypted note, verified task step, sync metadata and audit record
     * commit together; a crash cannot persist the note without its receipt.
     */
    suspend fun executeApprovedLocalNote(
        taskId: String,
        stepId: String
    ): ApprovedLocalStepResult = database.withTransaction {
        val entity = taskDao.findById(taskId)
            ?: return@withTransaction ApprovedLocalStepResult(
                ApprovedLocalStepStatus.NOT_FOUND,
                "Task no longer exists."
            )
        val current = entity.toDomain()
        val step = current.plan.steps.firstOrNull { it.id == stepId }
            ?: return@withTransaction ApprovedLocalStepResult(
                ApprovedLocalStepStatus.NOT_FOUND,
                "Approved task step no longer exists."
            )

        if (!LocalBackgroundExecutionPolicy.isAllowed(step.capability)) {
            return@withTransaction ApprovedLocalStepResult(
                ApprovedLocalStepStatus.UNSUPPORTED,
                "Only private local-note saves are allowed in background execution."
            )
        }
        if (TaskDependencyPolicy.readiness(current.plan, stepId) != StepReadiness.READY) {
            return@withTransaction ApprovedLocalStepResult(
                ApprovedLocalStepStatus.NOT_APPROVED,
                "The step's prerequisites are not all verified. Review the task before retrying."
            )
        }

        val noteId = LocalBackgroundExecutionPolicy.deterministicNoteId(taskId, stepId)
        if (step.status == StepStatus.VERIFIED) {
            val saved = noteDao.findById(noteId)
            return@withTransaction if (
                saved != null && vault.decrypt(saved.encryptedText) == step.value
            ) {
                ApprovedLocalStepResult(
                    ApprovedLocalStepStatus.ALREADY_COMPLETED,
                    "The private note was already saved and verified."
                )
            } else {
                ApprovedLocalStepResult(
                    ApprovedLocalStepStatus.NOT_APPROVED,
                    "The verified note receipt is missing or does not match. Review this task."
                )
            }
        }

        if (
            step.status != StepStatus.APPROVED ||
            current.state !in setOf(TaskState.APPROVED, TaskState.NEEDS_REVIEW) ||
            current.approvedRevision != current.planRevision ||
            current.approvedPlanHash.isNullOrBlank() ||
            current.approvedPlanHash != PlanParser.approvalHash(current.plan)
        ) {
            return@withTransaction ApprovedLocalStepResult(
                ApprovedLocalStepStatus.NOT_APPROVED,
                "The exact current plan is not approved. Review and approve this step again."
            )
        }

        val savedStopLatch = settingsDao.find("emergency_stop_active")
            ?.let { vault.decrypt(it.encryptedValue) == "true" } ?: false
        // This callback reads the synchronously committed SharedPreferences latch
        // inside the same Room transaction that writes the note and its receipt.
        // Fail closed if the preference store cannot be read.
        val preferenceStopLatch = runCatching { emergencyStopPreference() }.getOrDefault(true)
        if (savedStopLatch || preferenceStopLatch) {
            return@withTransaction ApprovedLocalStepResult(
                ApprovedLocalStepStatus.STOPPED,
                "Emergency stop is active. The local action was not started."
            )
        }

        val noteText = step.value
        if (!LocalBackgroundExecutionPolicy.isValidNote(noteText)) {
            return@withTransaction ApprovedLocalStepResult(
                ApprovedLocalStepStatus.UNSUPPORTED,
                "The note is empty or exceeds the 4,000-character execution limit."
            )
        }

        val validatedNoteText = noteText
            ?: return@withTransaction ApprovedLocalStepResult(
                ApprovedLocalStepStatus.UNSUPPORTED,
                "The approved note content is missing."
            )
        val existingNote = noteDao.findById(noteId)
        if (existingNote != null && vault.decrypt(existingNote.encryptedText) != validatedNoteText) {
            return@withTransaction ApprovedLocalStepResult(
                ApprovedLocalStepStatus.NOT_APPROVED,
                "A conflicting note receipt exists. No existing data was overwritten."
            )
        }

        val now = System.currentTimeMillis()
        val attemptedPlan = current.plan.copy(
            steps = current.plan.steps.map { candidate ->
                if (candidate.id == stepId) {
                    candidate.copy(
                        status = StepStatus.ATTEMPTED,
                        resultMessage = "User-approved local operation started."
                    )
                } else candidate
            }
        )
        taskDao.upsert(
            entity.copy(
                encryptedPlan = vault.encrypt(PlanParser.encode(attemptedPlan)),
                state = TaskState.RUNNING.name,
                updatedAt = now
            )
        )
        auditDao.insert(
            auditEvent(
                eventType = "STEP_ATTEMPTED",
                taskId = taskId,
                details = "stepId=$stepId;execution=local-transaction"
            )
        )
        if (existingNote == null) {
            noteDao.insert(
                NoteEntity(
                    id = noteId,
                    encryptedText = vault.encrypt(validatedNoteText),
                    createdAt = now
                )
            )
        }
        markSyncDirty("note", noteId)

        val updatedPlan = current.plan.copy(
            steps = current.plan.steps.map { candidate ->
                if (candidate.id == stepId) {
                    candidate.copy(
                        status = StepStatus.VERIFIED,
                        resultMessage = "Private note saved in SpaceDrive's encrypted local database."
                    )
                } else candidate
            }
        )
        val nextState = TaskCompletionPolicy.resolve(updatedPlan.steps, TaskState.APPROVED)
        taskDao.upsert(
            entity.copy(
                encryptedPlan = vault.encrypt(PlanParser.encode(updatedPlan)),
                state = nextState.name,
                updatedAt = now
            )
        )
        markSyncDirty("task", taskId)
        auditDao.insert(
            auditEvent(
                eventType = "APPROVED_LOCAL_NOTE_SAVED",
                taskId = taskId,
                details = "stepId=$stepId;noteId=$noteId;characterCount=${validatedNoteText.length}"
            )
        )

        ApprovedLocalStepResult(
            ApprovedLocalStepStatus.COMPLETED,
            "Private note saved and verified on this device."
        )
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

    suspend fun addMemory(
        title: String,
        category: MemoryCategory,
        content: String
    ): PrivateMemory {
        val cleanTitle = title.trim()
        val cleanContent = content.trim()
        validateMemory(cleanTitle, cleanContent)
        val now = System.currentTimeMillis()
        val entity = AgentMemoryEntity(
            id = UUID.randomUUID().toString(),
            category = category.name,
            encryptedTitle = vault.encrypt(cleanTitle),
            encryptedContent = vault.encrypt(cleanContent),
            createdAt = now,
            updatedAt = now
        )
        database.withTransaction {
            memoryDao.upsert(entity)
            markSyncDirty("preference", entity.id)
            auditDao.insert(
                auditEvent(
                    eventType = "PRIVATE_MEMORY_CREATED",
                    taskId = null,
                    details = "category=" + category.name + ";titleLength=" + cleanTitle.length +
                        ";contentLength=" + cleanContent.length
                )
            )
        }
        return entity.toDomainMemory()
    }

    suspend fun updateMemory(
        id: String,
        title: String,
        category: MemoryCategory,
        content: String
    ): Boolean {
        val cleanTitle = title.trim()
        val cleanContent = content.trim()
        validateMemory(cleanTitle, cleanContent)
        return database.withTransaction {
            val existing = memoryDao.findById(id) ?: return@withTransaction false
            val updated = existing.copy(
                category = category.name,
                encryptedTitle = vault.encrypt(cleanTitle),
                encryptedContent = vault.encrypt(cleanContent),
                updatedAt = maxOf(System.currentTimeMillis(), existing.updatedAt + 1L)
            )
            memoryDao.upsert(updated)
            markSyncDirty("preference", id)
            auditDao.insert(
                auditEvent(
                    eventType = "PRIVATE_MEMORY_UPDATED",
                    taskId = null,
                    details = "category=" + category.name + ";titleLength=" + cleanTitle.length +
                        ";contentLength=" + cleanContent.length
                )
            )
            true
        }
    }

    suspend fun deleteMemory(id: String): Boolean = database.withTransaction {
        val existing = memoryDao.findById(id) ?: return@withTransaction false
        memoryDao.deleteById(id)
        markSyncDirty("preference", id, deleted = true)
        auditDao.insert(
            auditEvent(
                eventType = "PRIVATE_MEMORY_DELETED",
                taskId = null,
                details = "category=" + existing.category
            )
        )
        true
    }

    private fun validateMemory(title: String, content: String) {
        require(title.isNotBlank() && title.length <= 100) {
            "Memory titles must contain between 1 and 100 characters."
        }
        require(content.isNotBlank() && content.length <= 2_000) {
            "Memory content must contain between 1 and 2,000 characters."
        }
    }

    suspend fun updateLocalNote(id: String, text: String): Boolean {
        val cleanText = text.trim()
        require(cleanText.isNotBlank() && cleanText.length <= LocalBackgroundExecutionPolicy.MAX_NOTE_CHARS) {
            "Private notes must contain between 1 and " + LocalBackgroundExecutionPolicy.MAX_NOTE_CHARS + " characters."
        }
        return database.withTransaction {
            val existing = noteDao.findById(id) ?: return@withTransaction false
            noteDao.insert(existing.copy(encryptedText = vault.encrypt(cleanText)))
            markSyncDirty("note", id)
            auditDao.insert(
                auditEvent(
                    eventType = "PRIVATE_NOTE_UPDATED",
                    taskId = null,
                    details = "characterCount=" + cleanText.length
                )
            )
            true
        }
    }

    suspend fun deleteLocalNote(id: String): Boolean = database.withTransaction {
        val existing = noteDao.findById(id) ?: return@withTransaction false
        noteDao.deleteById(id)
        markSyncDirty("note", id, deleted = true)
        auditDao.insert(
            auditEvent(
                eventType = "PRIVATE_NOTE_DELETED",
                taskId = null,
                details = "createdAt=" + existing.createdAt
            )
        )
        true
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

    /**
     * Reconcile all approved or attempted work after a global stop.
     * Never treat an attempted external action as safely replayable.
     */
    suspend fun interruptAllApprovedSteps(reason: String): Int = database.withTransaction {
        val entities = taskDao.findAllForSync()
        var affected = 0
        for (entity in entities) {
            val current = runCatching { entity.toDomain() }.getOrNull() ?: continue
            var uncertain = false
            var changed = false
            val updatedPlan = current.plan.copy(
                steps = current.plan.steps.map { step ->
                    when (step.status) {
                        StepStatus.APPROVED -> {
                            changed = true
                            step.copy(
                                status = StepStatus.AWAITING_APPROVAL,
                                resultMessage = reason.take(240)
                            )
                        }
                        StepStatus.ATTEMPTED -> {
                            changed = true
                            uncertain = true
                            step.copy(
                                status = StepStatus.UNKNOWN,
                                resultMessage = reason.take(240)
                            )
                        }
                        else -> step
                    }
                }
            )
            if (!changed) continue

            val nextState = if (uncertain) TaskState.UNCERTAIN else TaskState.NEEDS_REVIEW
            taskDao.upsert(
                entity.copy(
                    encryptedPlan = vault.encrypt(PlanParser.encode(updatedPlan)),
                    state = nextState.name,
                    approvedRevision = null,
                    approvedPlanHash = null,
                    updatedAt = System.currentTimeMillis()
                )
            )
            markSyncDirty("task", entity.id)
            auditDao.insert(
                auditEvent(
                    eventType = "TASK_STEPS_RECONCILED_AFTER_STOP",
                    taskId = entity.id,
                    details = "state=${nextState.name};reason=${reason.take(160)}"
                )
            )
            affected++
        }
        affected
    }

    suspend fun markInterruptedTasks(
        pendingLocalSteps: Set<Pair<String, String>> = emptySet()
    ) {
        database.withTransaction {
            var affected = 0
            val reason = "SpaceDrive restarted while this task was active. Review approvals and verify any attempted action before continuing."
            taskDao.findAllForSync().forEach { entity ->
                val current = runCatching { entity.toDomain() }.getOrNull() ?: return@forEach
                val recovered = TaskRecoveryPolicy.recover(
                    currentState = current.state,
                    plan = current.plan,
                    reason = reason,
                    pendingLocalSteps = pendingLocalSteps,
                    taskId = current.id
                ) ?: return@forEach
                val approvedBeforeRecovery = current.plan.steps.count {
                    it.status == StepStatus.APPROVED
                }
                val approvedAfterRecovery = recovered.plan.steps.count {
                    it.status == StepStatus.APPROVED
                }
                val approvalStillActive = approvedAfterRecovery > 0
                val now = maxOf(System.currentTimeMillis(), entity.updatedAt + 1L)
                taskDao.upsert(
                    entity.copy(
                        encryptedPlan = vault.encrypt(PlanParser.encode(recovered.plan)),
                        state = recovered.state.name,
                        approvedRevision = if (approvalStillActive) entity.approvedRevision else null,
                        approvedPlanHash = if (approvalStillActive) entity.approvedPlanHash else null,
                        updatedAt = now
                    )
                )
                markSyncDirty("task", entity.id)
                auditDao.insert(
                    auditEvent(
                        eventType = "TASK_RECOVERED_AFTER_RESTART",
                        taskId = entity.id,
                        details = "state=" + recovered.state.name +
                            ";approvedStepsPreservedForWorkManager=" + approvedAfterRecovery +
                            ";approvedStepsReturnedToReview=" + (approvedBeforeRecovery - approvedAfterRecovery) +
                            ";attemptedStepsRequireVerification=" +
                            recovered.plan.steps.any { it.status == StepStatus.UNKNOWN }
                    )
                )
                affected += 1
            }
            if (affected > 0) {
                auditDao.insert(
                    auditEvent(
                        eventType = "INTERRUPTED_TASKS_RECOVERED",
                        taskId = null,
                        details = "affectedTasks=" + affected
                    )
                )
            }
        }
    }

    private fun AgentMemoryEntity.toDomainMemory() = PrivateMemory(
        id = id,
        category = MemoryCategory.valueOf(category),
        title = vault.decrypt(encryptedTitle),
        content = vault.decrypt(encryptedContent),
        createdAt = createdAt,
        updatedAt = updatedAt
    )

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
