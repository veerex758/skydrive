package com.skydive.agent.core

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skydive.agent.data.KeystoreVault
import com.skydive.agent.data.SpaceDriveDatabase
import com.skydive.agent.files.PrivateBackupCrypto
import com.skydive.agent.files.PrivateFileStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskPauseResumeInstrumentedTest {
    private lateinit var appContext: Context
    private lateinit var database: SpaceDriveDatabase
    private lateinit var repository: TaskRepository
    private lateinit var vault: KeystoreVault
    private lateinit var keyAlias: String

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        keyAlias = "spacedrive.instrumented.pause." + UUID.randomUUID()
        vault = KeystoreVault(keyAlias)
        database = Room.inMemoryDatabaseBuilder(
            appContext,
            SpaceDriveDatabase::class.java
        ).build()
        repository = TaskRepository(
            database.taskDao(),
            database.noteDao(),
            database.agentMemoryDao(),
            database.secureSettingDao(),
            database.auditDao(),
            database.syncMetadataDao(),
            database,
            vault
        )
    }

    @After
    fun tearDown() {
        if (::database.isInitialized) database.close()
        if (::keyAlias.isInitialized) {
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(keyAlias)
                }
            }
        }
    }

    @Test
    fun pausedWorkCannotWriteAndResumesWithSameApprovalExactlyOnce() = runBlocking {
        val plan = localNotePlan()
        val created = repository.create("Save an encrypted local note", plan)
        val approved = repository.approveStep(created.id, "note-step")!!

        assertEquals(TaskState.APPROVED, approved.state)
        val approvalHash = approved.approvedPlanHash
        assertNotNull(approvalHash)

        val paused = repository.pauseTask(created.id)!!
        assertEquals(TaskState.PAUSED, paused.state)
        assertEquals(approvalHash, paused.approvedPlanHash)
        assertEquals(StepStatus.APPROVED, paused.plan.steps.single().status)

        val deterministicNoteId = LocalBackgroundExecutionPolicy.deterministicNoteId(
            created.id,
            "note-step"
        )
        assertNull(database.noteDao().findById(deterministicNoteId))

        val blocked = repository.executeApprovedLocalNote(created.id, "note-step")
        assertEquals(ApprovedLocalStepStatus.NOT_APPROVED, blocked.status)
        assertNull(database.noteDao().findById(deterministicNoteId))

        // This mirrors WorkManager's cancellation callback after the parent is paused.
        val interrupted = repository.interruptActiveStep(
            created.id,
            "note-step",
            "Worker cancelled because the user paused the task."
        )!!
        assertEquals(TaskState.PAUSED, interrupted.state)
        assertEquals(StepStatus.APPROVED, interrupted.plan.steps.single().status)
        assertEquals(approvalHash, interrupted.approvedPlanHash)

        val resumed = repository.resumeTask(created.id)!!
        assertEquals(TaskState.APPROVED, resumed.state)
        assertEquals(approvalHash, resumed.approvedPlanHash)

        val completed = repository.executeApprovedLocalNote(created.id, "note-step")
        assertEquals(ApprovedLocalStepStatus.COMPLETED, completed.status)
        val saved = database.noteDao().findById(deterministicNoteId)
        assertNotNull(saved)
        assertFalse(saved!!.encryptedText.contains("Remember the encrypted note"))
        assertEquals("Remember the encrypted note", vault.decrypt(saved.encryptedText))

        val repeated = repository.executeApprovedLocalNote(created.id, "note-step")
        assertEquals(ApprovedLocalStepStatus.ALREADY_COMPLETED, repeated.status)
        assertEquals(1, database.noteDao().findAllForSync().count { it.id == deterministicNoteId })

        val finalTask = repository.get(created.id)!!
        assertEquals(TaskState.COMPLETED, finalTask.state)
        assertEquals(StepStatus.VERIFIED, finalTask.plan.steps.single().status)
    }


    @Test
    fun startupRecoveryPreservesOnlyTheExactLocalWorkManagerRequest() = runBlocking {
        val created = repository.create("Save a note in the background", localNotePlan())
        val approved = repository.approveStep(created.id, "note-step")!!
        val approvalHash = approved.approvedPlanHash

        repository.markInterruptedTasks(
            pendingLocalSteps = setOf(created.id to "note-step")
        )

        val preserved = repository.get(created.id)!!
        assertEquals(TaskState.APPROVED, preserved.state)
        assertEquals(StepStatus.APPROVED, preserved.plan.steps.single().status)
        assertEquals(approvalHash, preserved.approvedPlanHash)
        assertEquals(approved.approvedRevision, preserved.approvedRevision)

        // The same approval is no longer trusted when WorkManager reports that
        // the exact task/step request is not active.
        repository.markInterruptedTasks(pendingLocalSteps = emptySet())

        val revoked = repository.get(created.id)!!
        assertEquals(TaskState.NEEDS_REVIEW, revoked.state)
        assertEquals(StepStatus.AWAITING_APPROVAL, revoked.plan.steps.single().status)
        assertNull(revoked.approvedRevision)
        assertNull(revoked.approvedPlanHash)
    }

    @Test
    fun anotherPendingWorkRequestCannotPreserveThisTasksApproval() = runBlocking {
        val created = repository.create("Save a private note", localNotePlan())
        repository.approveStep(created.id, "note-step")

        repository.markInterruptedTasks(
            pendingLocalSteps = setOf("a-different-task" to "note-step")
        )

        val recovered = repository.get(created.id)!!
        assertEquals(TaskState.NEEDS_REVIEW, recovered.state)
        assertEquals(StepStatus.AWAITING_APPROVAL, recovered.plan.steps.single().status)
        assertNull(recovered.approvedRevision)
        assertNull(recovered.approvedPlanHash)
    }

    @Test
    fun processRestartReturnsPausedApprovalToReviewInsteadOfAutoResuming() = runBlocking {
        val created = repository.create("Save a note after review", localNotePlan())
        repository.approveStep(created.id, "note-step")
        val paused = repository.pauseTask(created.id)!!
        assertEquals(TaskState.PAUSED, paused.state)

        repository.markInterruptedTasks()

        val recovered = repository.get(created.id)!!
        assertEquals(TaskState.NEEDS_REVIEW, recovered.state)
        assertNull(recovered.approvedRevision)
        assertNull(recovered.approvedPlanHash)
        assertEquals(StepStatus.AWAITING_APPROVAL, recovered.plan.steps.single().status)
    }

    @Test
    fun fullDataRestoreAddsNewRecordsAndResetsPendingApprovals() = runBlocking {
        val created = repository.create("Back up approved note", localNotePlan())
        repository.approveStep(created.id, "note-step")
        repository.addLocalNote("An existing private note")
        repository.addMemory(
            title = "Backup preference",
            category = MemoryCategory.PREFERENCE,
            content = "Use the local model when possible."
        )

        val snapshot = repository.createAppDataBackupSnapshot()
        val encoded = AppDataBackupCodec.encode(snapshot)
        val decoded = AppDataBackupCodec.decode(encoded)
        val originalTaskIds = database.taskDao().findAllForSync().map { it.id }.toSet()

        val counts = repository.restoreAppDataBackupSnapshot(decoded)

        assertEquals(1, counts.taskCount)
        assertEquals(1, counts.noteCount)
        assertEquals(1, counts.memoryCount)
        assertEquals(2, database.taskDao().findAllForSync().size)
        assertEquals(2, database.noteDao().findAllForSync().size)
        assertEquals(2, database.agentMemoryDao().findAllForBackup().size)

        val importedTaskId = database.taskDao().findAllForSync()
            .map { it.id }
            .single { it !in originalTaskIds }
        val restoredTask = repository.get(importedTaskId)!!
        assertEquals(TaskState.NEEDS_REVIEW, restoredTask.state)
        assertNull(restoredTask.approvedRevision)
        assertNull(restoredTask.approvedPlanHash)
        assertEquals(StepStatus.AWAITING_APPROVAL, restoredTask.plan.steps.single().status)

        val allNotes = database.noteDao().findAllForSync()
            .map { vault.decrypt(it.encryptedText) }
        assertEquals(2, allNotes.count { it == "An existing private note" })
        assertFalse(allNotes.contains("Remember the encrypted note"))
        val allMemoryTitles = database.agentMemoryDao().findAllForBackup()
            .map { vault.decrypt(it.encryptedTitle) }
        assertEquals(2, allMemoryTitles.count { it == "Backup preference" })
        assertTrue(database.agentMemoryDao().findAllForBackup().any {
            vault.decrypt(it.encryptedTitle) == "Backup preference" &&
                vault.decrypt(it.encryptedContent) == "Use the local model when possible."
        })
    }

    @Test
    fun aTaskWithAnExternalHandoffCannotEnterThePauseState() = runBlocking {
        val plan = TaskPlan(
            summary = "Prepare a handoff",
            steps = listOf(
                PlanStep(
                    id = "web-step",
                    capability = CapabilityId.OPEN_WEB_LINK,
                    target = "https://example.com",
                    value = "https://example.com",
                    rationale = "Open a public website for user review.",
                    risk = RiskLevel.LOW
                )
            ),
            limitations = emptyList()
        )
        val created = repository.create("Open a website", plan)
        repository.approveStep(created.id, "web-step")
        val current = repository.get(created.id)!!
        assertFalse(TaskPausePolicy.canPause(current))
        try {
            repository.pauseTask(created.id)
            throw AssertionError("An external app handoff must not be pausable.")
        } catch (_: IllegalArgumentException) {
            // Expected: no generic pause path exists for external actions.
        }
    }

    @Test
    fun textDocumentsStayInPrivateStorageAcrossCreateSearchEditAndMove() {
        val baseName = "emulator-notes-" + UUID.randomUUID()
        val created = PrivateFileStore.createTextDocument(
            appContext,
            "imported",
            baseName,
            "Room and Keystore acceptance"
        )
        try {
            assertEquals(baseName + ".txt", created.name)
            assertEquals(
                "Room and Keystore acceptance",
                PrivateFileStore.readTextDocument(appContext, "imported", created.name)
            )
            assertTrue(
                PrivateFileStore.search(appContext, "Keystore")
                    .any { it.bucket == "imported" && it.name == created.name }
            )

            PrivateFileStore.updateTextDocument(
                appContext,
                "imported",
                created.name,
                "Edited on the Android emulator"
            )
            assertEquals(
                "Edited on the Android emulator",
                PrivateFileStore.readTextDocument(appContext, "imported", created.name)
            )

            val moved = PrivateFileStore.move(
                appContext,
                "imported",
                created.name,
                "operations"
            )
            assertEquals("operations", moved.bucket)
            assertTrue(
                PrivateFileStore.list(appContext).any {
                    it.bucket == "operations" && it.name == created.name
                }
            )
            assertTrue(
                PrivateFileStore.list(appContext).none {
                    it.bucket == "imported" && it.name == created.name
                }
            )
        } finally {
            runCatching { PrivateFileStore.delete(appContext, "imported", created.name) }
            runCatching { PrivateFileStore.delete(appContext, "operations", created.name) }
        }
    }

    @Test
    fun androidCryptoProviderAuthenticatesMultiChunkBackups() {
        val passphrase = "Android Emulator Backup Passphrase"
        val plain = ByteArray(PrivateBackupCrypto.CHUNK_BYTES * 2 + 31) { index ->
            (index % 239).toByte()
        }
        val encrypted = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream(plain),
            encrypted,
            passphrase,
            plain.size.toLong()
        )

        val restored = ByteArrayOutputStream()
        PrivateBackupCrypto.decrypt(
            ByteArrayInputStream(encrypted.toByteArray()),
            restored,
            passphrase,
            plain.size.toLong()
        )
        assertTrue(plain.contentEquals(restored.toByteArray()))

        val modified = encrypted.toByteArray().also { bytes ->
            bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0x20).toByte()
        }
        try {
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(modified),
                ByteArrayOutputStream(),
                passphrase,
                plain.size.toLong()
            )
            throw AssertionError("Modified backup data must fail authentication.")
        } catch (_: IOException) {
            // Expected: a tampered GCM chunk must never be accepted.
        }
    }

    private fun localNotePlan() = TaskPlan(
        summary = "Save an encrypted private note",
        steps = listOf(
            PlanStep(
                id = "note-step",
                capability = CapabilityId.SAVE_LOCAL_NOTE,
                target = "Private note",
                value = "Remember the encrypted note",
                rationale = "Save this note locally after explicit approval.",
                risk = RiskLevel.LOW
            )
        ),
        limitations = emptyList()
    )
}
