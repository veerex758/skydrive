package com.skydive.agent.operations

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.skydive.agent.actions.LocalDatabaseExecutionAdapter
import com.skydive.agent.core.ApprovedLocalStepStatus
import com.skydive.agent.core.TaskRepository
import com.skydive.agent.data.KeystoreVault
import com.skydive.agent.data.SpaceDriveDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException

object ApprovedLocalStepRetryPolicy {
    const val MAX_ATTEMPTS = 3

    fun shouldRetry(runAttemptCount: Int): Boolean =
        runAttemptCount in 0 until (MAX_ATTEMPTS - 1)
}

class ApprovedLocalStepWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID)
            ?.takeIf { it.isNotBlank() && it.length <= 80 }
            ?: return failure("INVALID_TASK_ID", "Task identifier is missing or invalid.")
        val stepId = inputData.getString(KEY_STEP_ID)
            ?.takeIf { it.isNotBlank() && it.length <= 80 }
            ?: return failure("INVALID_STEP_ID", "Step identifier is missing or invalid.")

        val repository = try {
            createRepository()
        } catch (_: Exception) {
            return failure("LOCAL_STORE_UNAVAILABLE", "The local encrypted store is unavailable. No action was run.")
        }

        return try {
            val savedTask = withContext(Dispatchers.IO) { repository.get(taskId) }
                ?: return failure("TASK_NOT_FOUND", "The saved task no longer exists.")
            val savedStep = savedTask.plan.steps.firstOrNull { it.id == stepId }
                ?: return failure("STEP_NOT_FOUND", "The saved task step no longer exists.")
            when (ApprovedLocalStepPausePolicy.evaluate(savedTask.state, savedStep.status)) {
                ApprovedLocalStepPauseDecision.PAUSED -> {
                    return Result.success(
                        workDataOf(KEY_STATUS to "The approved local operation is paused and will not run until resumed.")
                    )
                }
                ApprovedLocalStepPauseDecision.ALREADY_COMPLETED -> {
                    // Room may have committed the note and verification receipt
                    // immediately before Android killed this worker process. Verify
                    // the deterministic receipt and finish the WorkManager request;
                    // never perform the write a second time.
                    val receipt = withContext(Dispatchers.IO) {
                        LocalDatabaseExecutionAdapter(repository).executeApproved(taskId, stepId)
                    }
                    return if (receipt.status == ApprovedLocalStepStatus.ALREADY_COMPLETED) {
                        Result.success(
                            workDataOf(
                                KEY_PROGRESS to 100,
                                KEY_STATUS to "The encrypted local note and its durable receipt were already committed. No write was repeated."
                            )
                        )
                    } else {
                        failure(
                            "VERIFIED_RECEIPT_NOT_CONFIRMED",
                            "The completed step's local receipt could not be re-verified. No action was replayed; review the task and private notes."
                        )
                    }
                }
                ApprovedLocalStepPauseDecision.BLOCKED -> {
                    return failure("APPROVAL_NOT_ACTIVE", "The task is no longer in its approved execution state.")
                }
                ApprovedLocalStepPauseDecision.RUNNABLE -> Unit
            }

            setProgress(workDataOf(KEY_PROGRESS to 10, KEY_STATUS to "Checking saved safety state and approval"))
            val sharedPreferenceStop = runCatching {
                applicationContext.getSharedPreferences(
                    "spacedrive_safety",
                    Context.MODE_PRIVATE
                ).getBoolean("emergency_stop_active", false)
            }.getOrElse {
                return failure(
                    "SAFETY_STATE_UNREADABLE",
                    "The saved emergency-stop state could not be read. No action was run."
                )
            }
            val databaseStop = withContext(Dispatchers.IO) {
                repository.loadSetting("emergency_stop_active") == "true"
            }
            if (sharedPreferenceStop || databaseStop || isStopped) {
                withContext(Dispatchers.IO) {
                    repository.interruptActiveStep(
                        taskId,
                        stepId,
                        "Emergency stop is active. The background action was not started; review is required."
                    )
                }
                return failure("EMERGENCY_STOP_ACTIVE", "Emergency stop blocked this background action.")
            }

            setProgress(
                workDataOf(
                    KEY_PROGRESS to 45,
                    KEY_STATUS to "Saving the approved note in the encrypted local database"
                )
            )
            val outcome = withContext(Dispatchers.IO) {
                LocalDatabaseExecutionAdapter(repository).executeApproved(taskId, stepId)
            }
            when (outcome.status) {
                ApprovedLocalStepStatus.COMPLETED,
                ApprovedLocalStepStatus.ALREADY_COMPLETED -> {
                    setProgress(workDataOf(KEY_PROGRESS to 100, KEY_STATUS to outcome.message))
                    Result.success(workDataOf(KEY_STATUS to outcome.message))
                }
                ApprovedLocalStepStatus.STOPPED -> {
                    withContext(Dispatchers.IO) {
                        repository.interruptActiveStep(taskId, stepId, outcome.message)
                    }
                    failure("EMERGENCY_STOP_ACTIVE", outcome.message)
                }
                ApprovedLocalStepStatus.NOT_FOUND -> {
                    withContext(Dispatchers.IO) {
                        repository.interruptActiveStep(taskId, stepId, outcome.message)
                    }
                    failure("TASK_OR_STEP_NOT_FOUND", outcome.message)
                }
                ApprovedLocalStepStatus.NOT_APPROVED,
                ApprovedLocalStepStatus.UNSUPPORTED -> {
                    withContext(Dispatchers.IO) {
                        repository.interruptActiveStep(taskId, stepId, outcome.message)
                    }
                    failure("APPROVAL_OR_CAPABILITY_REJECTED", outcome.message)
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching {
                    repository.interruptActiveStep(
                        taskId,
                        stepId,
                        "The background operation was cancelled. Review and approve it again before retrying."
                    )
                }
            }
            throw cancelled
        } catch (_: SQLiteException) {
            if (ApprovedLocalStepRetryPolicy.shouldRetry(runAttemptCount)) {
                Result.retry()
            } else {
                withContext(Dispatchers.IO) {
                    repository.interruptActiveStep(
                        taskId,
                        stepId,
                        "Local database retry limit reached. Review the action before retrying."
                    )
                }
                failure("DATABASE_RETRY_LIMIT", "The local database retry limit was reached.")
            }
        } catch (_: IOException) {
            if (ApprovedLocalStepRetryPolicy.shouldRetry(runAttemptCount)) {
                Result.retry()
            } else {
                withContext(Dispatchers.IO) {
                    repository.interruptActiveStep(
                        taskId,
                        stepId,
                        "Local storage retry limit reached. Review the action before retrying."
                    )
                }
                failure("STORAGE_RETRY_LIMIT", "The local storage retry limit was reached.")
            }
        } catch (_: Exception) {
            withContext(Dispatchers.IO) {
                runCatching {
                    repository.interruptActiveStep(
                        taskId,
                        stepId,
                        "Background execution failed safely. Review and approve the step again."
                    )
                }
            }
            failure("LOCAL_EXECUTION_FAILED", "The approved local action could not be completed.")
        }
    }

    private fun createRepository(): TaskRepository {
        val database = SpaceDriveDatabase.get(applicationContext)
        val vault = KeystoreVault()
        return TaskRepository(
            database.taskDao(),
            database.noteDao(),
            database.agentMemoryDao(),
            database.secureSettingDao(),
            database.auditDao(),
            database.syncMetadataDao(),
            database,
            vault,
            emergencyStopPreference = {
                applicationContext.getSharedPreferences(
                    "spacedrive_safety",
                    Context.MODE_PRIVATE
                ).getBoolean("emergency_stop_active", false)
            }
        )
    }

    private fun failure(code: String, message: String): Result =
        Result.failure(workDataOf(KEY_ERROR to code, KEY_STATUS to message))

    companion object {
        const val KEY_TASK_ID = "task_id"
        const val KEY_STEP_ID = "step_id"
        const val KEY_PROGRESS = "progress_percent"
        const val KEY_STATUS = "status"
        const val KEY_ERROR = "error"
    }
}
