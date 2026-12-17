package com.skydrive.agent.operations

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object BackgroundOperations {
    const val DEVICE_DIAGNOSTICS_NAME = "spacedrive-device-diagnostics"

    fun enqueueDeviceDiagnostics(context: Context) {
        val request = OneTimeWorkRequestBuilder<DeviceDiagnosticsWorker>()
            .addTag(DEVICE_DIAGNOSTICS_NAME)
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
}
