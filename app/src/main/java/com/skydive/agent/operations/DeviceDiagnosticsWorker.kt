package com.skydive.agent.operations

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import com.skydive.agent.files.PrivateFileStore
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.withContext

data class DeviceDiagnosticsFacts(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val supportedAbis: List<String>,
    val totalMemoryMb: Long,
    val availableMemoryMb: Long,
    val freeAppStorageMb: Long,
    val lowMemory: Boolean,
    val capturedAtUtc: String
)

object DeviceDiagnosticsRetryPolicy {
    const val MAX_ATTEMPTS = 3

    // WorkManager starts at attempt 0; allow a retry only while fewer than
    // three total attempts have been made.
    fun shouldRetry(runAttemptCount: Int): Boolean = runAttemptCount in 0 until (MAX_ATTEMPTS - 1)
}

object DeviceDiagnosticsFormatter {
    fun format(facts: DeviceDiagnosticsFacts): String = buildString {
        appendLine("SpaceDrive device diagnostics")
        appendLine("Captured: " + facts.capturedAtUtc)
        appendLine("Manufacturer: " + facts.manufacturer)
        appendLine("Model: " + facts.model)
        appendLine("Android: " + facts.androidRelease + " (API " + facts.sdkInt + ")")
        appendLine("Supported ABIs: " + facts.supportedAbis.joinToString(", "))
        appendLine("Physical memory: " + facts.totalMemoryMb + " MB")
        appendLine("Available memory at capture: " + facts.availableMemoryMb + " MB")
        appendLine("Free app storage: " + facts.freeAppStorageMb + " MB")
        appendLine("Android low-memory state: " + facts.lowMemory)
        appendLine()
        appendLine("Privacy: no serial number, phone number, account identifier, installed-app inventory or location is collected.")
        appendLine("This is a point-in-time device report, not a hardware compatibility guarantee.")
    }
}

class DeviceDiagnosticsWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            setProgress(workDataOf(KEY_PROGRESS to 10, KEY_STATUS to "Reading device memory and storage"))
            val manager = applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(memory)
            val storage = StatFs(applicationContext.filesDir.absolutePath)

            val facts = DeviceDiagnosticsFacts(
                manufacturer = Build.MANUFACTURER.orEmpty(),
                model = Build.MODEL.orEmpty(),
                androidRelease = Build.VERSION.RELEASE.orEmpty(),
                sdkInt = Build.VERSION.SDK_INT,
                supportedAbis = Build.SUPPORTED_ABIS.toList(),
                totalMemoryMb = memory.totalMem / (1024L * 1024L),
                availableMemoryMb = memory.availMem / (1024L * 1024L),
                freeAppStorageMb = storage.availableBytes / (1024L * 1024L),
                lowMemory = memory.lowMemory,
                capturedAtUtc = java.time.Instant.now().toString()
            )

            setProgress(workDataOf(KEY_PROGRESS to 60, KEY_STATUS to "Writing a private diagnostics report"))
            val reportEntry = withContext(Dispatchers.IO) {
                val stagedReport = File(
                    applicationContext.cacheDir,
                    "spacedrive-diagnostics-" + UUID.randomUUID() + ".txt"
                )
                try {
                    stagedReport.writeText(DeviceDiagnosticsFormatter.format(facts), Charsets.UTF_8)
                    PrivateFileStore.importPlaintextFile(
                        applicationContext,
                        stagedReport,
                        "operations",
                        "device-diagnostics-" + id + ".txt"
                    )
                } finally {
                    stagedReport.delete()
                }
            }

            setProgress(workDataOf(KEY_PROGRESS to 100, KEY_STATUS to "Diagnostics saved encrypted"))
            Result.success(
                workDataOf(
                    KEY_REPORT_FILE to reportEntry.name,
                    KEY_STATUS to "Device diagnostics completed and encrypted at rest."
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (storageFailure: IOException) {
            if (DeviceDiagnosticsRetryPolicy.shouldRetry(runAttemptCount)) {
                Result.retry()
            } else {
                Result.failure(
                    workDataOf(
                        KEY_ERROR to "STORAGE_RETRY_LIMIT",
                        KEY_STATUS to "Diagnostics stopped after the bounded storage retry limit."
                    )
                )
            }
        } catch (failure: Exception) {
            Result.failure(workDataOf(KEY_ERROR to failure.javaClass.simpleName))
        }
    }

    companion object {
        const val KEY_PROGRESS = "progress_percent"
        const val KEY_STATUS = "status"
        const val KEY_REPORT_FILE = "report_file"
        const val KEY_ERROR = "error"
    }
}
