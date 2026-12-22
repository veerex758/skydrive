package com.skydive.agent.operations

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkInfo
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

object BackgroundOperations {
    const val DEVICE_DIAGNOSTICS_NAME = "spacedrive-device-diagnostics"
    const val SPACEDRIVE_OPERATION_TAG = "spacedrive-managed-operation"
    private const val LOCAL_NOTE_WORK_PREFIX = "spacedrive-local-note:"

    fun enqueueDeviceDiagnostics(context: Context) {
        val request = OneTimeWorkRequestBuilder<DeviceDiagnosticsWorker>()
            .addTag(DEVICE_DIAGNOSTICS_NAME)
            .addTag(SPACEDRIVE_OPERATION_TAG)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            DEVICE_DIAGNOSTICS_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun enqueueApprovedLocalNote(context: Context, taskId: String, stepId: String) {
        require(taskId.isNotBlank() && taskId.length <= 80) { "Task identifier is invalid." }
        require(stepId.isNotBlank() && stepId.length <= 80) { "Step identifier is invalid." }

        val uniqueName = localNoteWorkName(taskId, stepId)
        val request = OneTimeWorkRequestBuilder<ApprovedLocalStepWorker>()
            .setInputData(
                workDataOf(
                    ApprovedLocalStepWorker.KEY_TASK_ID to taskId,
                    ApprovedLocalStepWorker.KEY_STEP_ID to stepId
                )
            )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                    .setRequiresStorageNotLow(true)
                    .build()
            )
            .addTag(uniqueName)
            .addTag(SPACEDRIVE_OPERATION_TAG)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueName,
            // Never cancel an unfinished worker just because a duplicate enqueue
            // request arrives after an activity recreation or a rapid user action.
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun localNoteWorkName(taskId: String, stepId: String): String =
        "spacedrive-local-note:$taskId:$stepId"

    /**
     * Snapshot durable local-note work before task recovery runs. A still-active
     * WorkManager request owns its matching database approval and may safely
     * continue; all other approvals are revoked for fresh user review.
     */
    fun pendingApprovedLocalSteps(context: Context): Set<Pair<String, String>> {
        val activeStates = setOf(
            WorkInfo.State.ENQUEUED,
            WorkInfo.State.RUNNING,
            WorkInfo.State.BLOCKED
        )
        return WorkManager.getInstance(context)
            .getWorkInfosByTag(SPACEDRIVE_OPERATION_TAG)
            .get()
            .asSequence()
            .filter { it.state in activeStates }
            .mapNotNull { workInfo ->
                // WorkInfo deliberately omits the original request inputData. The
                // exact unique work name is also attached as a tag, so recovery can
                // reconstruct only the task/step identity without guessing.
                val workName = workInfo.tags.firstOrNull {
                    it.startsWith(LOCAL_NOTE_WORK_PREFIX)
                } ?: return@mapNotNull null
                val identity = workName.removePrefix(LOCAL_NOTE_WORK_PREFIX)
                val separator = identity.indexOf(':')
                if (separator <= 0 || separator == identity.lastIndex) {
                    return@mapNotNull null
                }
                val taskId = identity.substring(0, separator)
                val stepId = identity.substring(separator + 1)
                if (taskId.length > 80 || stepId.length > 80) return@mapNotNull null
                taskId to stepId
            }
            .toSet()
    }

    fun cancelApprovedLocalNote(context: Context, taskId: String, stepId: String) {
        if (taskId.isBlank() || stepId.isBlank()) return
        WorkManager.getInstance(context).cancelUniqueWork(
            localNoteWorkName(taskId, stepId)
        )
    }

    fun cancelDeviceDiagnostics(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(DEVICE_DIAGNOSTICS_NAME)
    }

    fun cancelAllOperations(context: Context) {
        val workManager = WorkManager.getInstance(context)
        workManager.cancelAllWorkByTag(SPACEDRIVE_OPERATION_TAG)
        workManager.cancelUniqueWork(DEVICE_DIAGNOSTICS_NAME)
    }
}
