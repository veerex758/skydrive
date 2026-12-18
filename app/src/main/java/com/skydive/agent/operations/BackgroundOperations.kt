package com.skydive.agent.operations

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

object BackgroundOperations {
    const val DEVICE_DIAGNOSTICS_NAME = "spacedrive-device-diagnostics"
    const val SPACEDRIVE_OPERATION_TAG = "spacedrive-managed-operation"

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

        val uniqueName = "spacedrive-local-note:$taskId:$stepId"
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
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancelApprovedLocalNote(context: Context, taskId: String, stepId: String) {
        if (taskId.isBlank() || stepId.isBlank()) return
        WorkManager.getInstance(context).cancelUniqueWork(
            "spacedrive-local-note:$taskId:$stepId"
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
