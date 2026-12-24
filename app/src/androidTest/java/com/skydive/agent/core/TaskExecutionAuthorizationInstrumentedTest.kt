package com.skydive.agent.core

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skydive.agent.actions.LocalDatabaseExecutionAdapter
import com.skydive.agent.data.KeystoreVault
import com.skydive.agent.data.SpaceDriveDatabase
import com.skydive.agent.operations.ApprovedLocalStepPauseDecision
import com.skydive.agent.operations.ApprovedLocalStepPausePolicy
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskExecutionAuthorizationInstrumentedTest {
    private lateinit var database: SpaceDriveDatabase
    private lateinit var repository: TaskRepository
    private lateinit var vault: KeystoreVault
    private lateinit var keyAlias: String
    @Volatile private var emergencyStopActive = false

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        keyAlias = "spacedrive.instrumented.auth." + UUID.randomUUID()
        vault = KeystoreVault(keyAlias)
        database = Room.inMemoryDatabaseBuilder(context, SpaceDriveDatabase::class.java).build()
        repository = TaskRepository(
            database.taskDao(),
            database.noteDao(),
            database.agentMemoryDao(),
            database.secureSettingDao(),
            database.auditDao(),
            database.syncMetadataDao(),
            database,
            vault,
            emergencyStopPreference = { emergencyStopActive }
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
    fun workerRetryAfterRoomCommitVerifiesReceiptWithoutInsertingAnotherNote(): Unit = runBlocking {
        val plan = TaskPlan(
            summary = "Save an encrypted private note",
            steps = listOf(
                PlanStep(
                    id = "note-step",
                    capability = CapabilityId.SAVE_LOCAL_NOTE,
                    target = "Private note",
                    value = "A receipt must make this operation idempotent.",
                    rationale = "Save the exact user-approved note.",
                    risk = RiskLevel.LOW
                )
            ),
            limitations = emptyList()
        )
        val created = repository.create("Save an encrypted private note", plan)
        repository.approveStep(created.id, "note-step")

        // Simulate the database commit completing immediately before Android
        // kills the worker, before WorkManager can record Result.success().
        val first = LocalDatabaseExecutionAdapter(repository)
            .executeApproved(created.id, "note-step")
        assertEquals(ApprovedLocalStepStatus.COMPLETED, first.status)

        val committed = repository.get(created.id)!!
        val committedStep = committed.plan.steps.single()
        assertEquals(TaskState.COMPLETED, committed.state)
        assertEquals(StepStatus.VERIFIED, committedStep.status)
        assertEquals(
            ApprovedLocalStepPauseDecision.ALREADY_COMPLETED,
            ApprovedLocalStepPausePolicy.evaluate(committed.state, committedStep.status)
        )

        // A restarted WorkManager worker validates the deterministic receipt and
        // reports success, rather than repeating the insert.
        val retry = LocalDatabaseExecutionAdapter(repository)
            .executeApproved(created.id, "note-step")
        assertEquals(ApprovedLocalStepStatus.ALREADY_COMPLETED, retry.status)
        val noteId = LocalBackgroundExecutionPolicy.deterministicNoteId(created.id, "note-step")
        assertEquals(1, database.noteDao().findAllForSync().count { it.id == noteId })
    }

    @Test
    fun emergencyStopPreferenceIsRecheckedInsideTheAtomicLocalNoteTransaction(): Unit = runBlocking {
        val created = repository.create(
            "Save a private note",
            TaskPlan(
                summary = "Save a private note",
                steps = listOf(
                    PlanStep(
                        id = "note-step",
                        capability = CapabilityId.SAVE_LOCAL_NOTE,
                        target = "private note",
                        value = "This note must not be saved after emergency stop.",
                        rationale = "Store the user's private note locally.",
                        risk = RiskLevel.LOW
                    )
                ),
                limitations = emptyList()
            )
        )
        repository.approveStep(created.id, "note-step")

        // Simulate the worker's preflight having already completed. The stop
        // latch changes before the database transaction begins.
        emergencyStopActive = true
        val outcome = LocalDatabaseExecutionAdapter(repository)
            .executeApproved(created.id, "note-step")

        assertEquals(ApprovedLocalStepStatus.STOPPED, outcome.status)
        assertTrue(database.noteDao().findAllForSync().isEmpty())
        val unchanged = repository.get(created.id)!!
        assertEquals(StepStatus.APPROVED, unchanged.plan.steps.single().status)
    }

    @Test
    fun concurrentApprovalAndAttemptRequestsCommitOnlyOneTransition(): Unit = runBlocking {
        val created = repository.create("Open Android settings", settingsPlan())

        val approvalResults = coroutineScope {
            (1..2).map {
                async(Dispatchers.IO) {
                    runCatching { repository.approveStep(created.id, "settings-step") }
                }
            }.awaitAll()
        }
        assertEquals(1, approvalResults.count { it.isSuccess && it.getOrNull() != null })
        assertEquals(1, approvalResults.count { it.isFailure })

        val approved = repository.get(created.id)!!
        assertEquals(TaskState.APPROVED, approved.state)
        assertEquals(StepStatus.APPROVED, approved.plan.steps.single().status)
        assertEquals(approved.planRevision, approved.approvedRevision)
        assertEquals(PlanParser.approvalHash(approved.plan), approved.approvedPlanHash)

        val attemptResults = coroutineScope {
            (1..2).map {
                async(Dispatchers.IO) {
                    runCatching {
                        repository.setStepStatus(
                            created.id,
                            "settings-step",
                            StepStatus.ATTEMPTED,
                            "Persisted attempt."
                        )
                    }
                }
            }.awaitAll()
        }
        assertEquals(1, attemptResults.count { it.isSuccess && it.getOrNull() != null })
        assertEquals(1, attemptResults.count { it.isFailure })

        val attempted = repository.get(created.id)!!
        assertEquals(StepStatus.ATTEMPTED, attempted.plan.steps.single().status)
        assertEquals(approved.approvedPlanHash, attempted.approvedPlanHash)
        val permit = ActionAuthorizationPolicy.authorize(attempted, "settings-step", false)
        assertTrue(ActionAuthorizationPolicy.consume(created.id, attempted.plan.steps.single(), permit))
        assertFalse(ActionAuthorizationPolicy.consume(created.id, attempted.plan.steps.single(), permit))
    }


    @Test
    fun genericStatusSetterCannotCreateApprovalWithoutRevisionReceipt(): Unit = runBlocking {
        val created = repository.create("Open Android settings", settingsPlan())

        val result = runCatching {
            repository.setStepStatus(
                created.id,
                "settings-step",
                StepStatus.APPROVED,
                "Attempted to bypass the approval transaction."
            )
        }

        assertTrue(result.isFailure)
        val unchanged = repository.get(created.id)!!
        assertEquals(StepStatus.AWAITING_APPROVAL, unchanged.plan.steps.single().status)
        assertEquals(null, unchanged.approvedRevision)
        assertEquals(null, unchanged.approvedPlanHash)
    }

    @Test
    fun processInterruptionMakesAttemptUnknownAndRevokesExecutionAuthorization(): Unit = runBlocking {
        val created = repository.create("Open Android settings", settingsPlan())
        repository.approveStep(created.id, "settings-step")
        repository.setStepStatus(created.id, "settings-step", StepStatus.ATTEMPTED, "Dispatch started.")

        val recovered = repository.interruptActiveStep(
            created.id,
            "settings-step",
            "The app process stopped before the outcome was recorded."
        )!!

        assertEquals(TaskState.UNCERTAIN, recovered.state)
        assertEquals(StepStatus.UNKNOWN, recovered.plan.steps.single().status)
        assertEquals(null, recovered.approvedRevision)
        assertThrows(IllegalArgumentException::class.java) {
            ActionAuthorizationPolicy.authorize(recovered, "settings-step", false)
        }
    }



    @Test
    fun confirmedUncertainCompletionReturnsUntouchedStepsToReview() : Unit = runBlocking {
        val plan = TaskPlan(
            summary = "Open settings and then save a note",
            steps = listOf(
                PlanStep(
                    id = "settings-step",
                    capability = CapabilityId.OPEN_SETTINGS,
                    target = "Android system settings",
                    value = null,
                    rationale = "The user requested the Settings screen.",
                    risk = RiskLevel.LOW
                ),
                PlanStep(
                    id = "note-step",
                    capability = CapabilityId.SAVE_LOCAL_NOTE,
                    target = "Private note",
                    value = "Save after the settings handoff is reviewed.",
                    rationale = "Save a private note after the first step is resolved.",
                    risk = RiskLevel.LOW
                )
            ),
            limitations = emptyList()
        )
        val created = repository.create("Open settings and then save a note", plan)
        repository.approveStep(created.id, "settings-step")
        repository.setStepStatus(
            created.id,
            "settings-step",
            StepStatus.ATTEMPTED,
            "The user approved the system handoff."
        )
        repository.interruptActiveStep(
            created.id,
            "settings-step",
            "The process stopped before the handoff outcome was saved."
        )

        val resolved = repository.resolveUncertainStep(
            created.id,
            "settings-step",
            completed = true
        )!!

        assertEquals(TaskState.NEEDS_REVIEW, resolved.state)
        assertEquals(StepStatus.VERIFIED, resolved.plan.steps[0].status)
        assertEquals(StepStatus.AWAITING_APPROVAL, resolved.plan.steps[1].status)

        val nextApproval = repository.approveStep(created.id, "note-step")!!
        assertEquals(TaskState.APPROVED, nextApproval.state)
        assertEquals(StepStatus.APPROVED, nextApproval.plan.steps[1].status)
    }

    @Test
    fun uncertainActionCanBeMarkedCompleteOnlyAfterUserReviewWithoutReplay(): Unit = runBlocking {
        val created = repository.create("Open Android settings", settingsPlan())
        repository.approveStep(created.id, "settings-step")
        repository.setStepStatus(
            created.id,
            "settings-step",
            StepStatus.ATTEMPTED,
            "Dispatch started before process interruption."
        )
        repository.interruptActiveStep(
            created.id,
            "settings-step",
            "The process stopped before the handoff result was recorded."
        )

        val recovered = repository.get(created.id)!!
        assertEquals(TaskState.UNCERTAIN, recovered.state)
        assertEquals(StepStatus.UNKNOWN, recovered.plan.steps.single().status)

        val resolved = repository.resolveUncertainStep(
            created.id,
            "settings-step",
            completed = true
        )!!

        assertEquals(TaskState.COMPLETED, resolved.state)
        assertEquals(StepStatus.VERIFIED, resolved.plan.steps.single().status)
        assertEquals(null, resolved.approvedRevision)
        assertEquals(null, resolved.approvedPlanHash)
        assertTrue(resolved.plan.steps.single().resultMessage!!.contains("did not replay"))
    }

    @Test
    fun uncertainActionConfirmedNotCompletedFailsClosedAndCannotBeReapproved(): Unit = runBlocking {
        val created = repository.create("Open Android settings", settingsPlan())
        repository.approveStep(created.id, "settings-step")
        repository.setStepStatus(
            created.id,
            "settings-step",
            StepStatus.ATTEMPTED,
            "Dispatch started before process interruption."
        )
        repository.interruptActiveStep(
            created.id,
            "settings-step",
            "The process stopped before the handoff result was recorded."
        )

        val resolved = repository.resolveUncertainStep(
            created.id,
            "settings-step",
            completed = false
        )!!

        assertEquals(TaskState.FAILED, resolved.state)
        assertEquals(StepStatus.FAILED, resolved.plan.steps.single().status)
        assertTrue(resolved.plan.steps.single().resultMessage!!.contains("did not replay"))
        assertTrue(
            runCatching { repository.approveStep(created.id, "settings-step") }.isFailure
        )
    }

    private fun settingsPlan() = TaskPlan(
        summary = "Open Android Settings",
        steps = listOf(
            PlanStep(
                id = "settings-step",
                capability = CapabilityId.OPEN_SETTINGS,
                target = "Android system settings",
                value = null,
                rationale = "The user requested the Settings screen.",
                risk = RiskLevel.LOW
            )
        ),
        limitations = emptyList()
    )
}
