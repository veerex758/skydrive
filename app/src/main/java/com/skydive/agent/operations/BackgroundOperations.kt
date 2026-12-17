package com.skydive.agent.operations

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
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

    fun cancelDeviceDiagnostics(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(DEVICE_DIAGNOSTICS_NAME)
    }

    fun cancelAllOperations(context: Context) {
        val workManager = WorkManager.getInstance(context)
        workManager.cancelAllWorkByTag(SPACEDRIVE_OPERATION_TAG)
        workManager.cancelUniqueWork(DEVICE_DIAGNOSTICS_NAME)
    }
}
