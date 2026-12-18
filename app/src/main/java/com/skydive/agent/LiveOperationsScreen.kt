package com.skydive.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.skydive.agent.core.TaskRecord
import com.skydive.agent.core.AppDataBackupResult
import android.net.Uri
import com.skydive.agent.operations.BackgroundOperations
import com.skydive.agent.operations.DeviceDiagnosticsWorker

@Composable
fun LiveOperationsScreen(
    modifier: Modifier,
    tasks: List<TaskRecord>,
    emergencyStopActive: Boolean = false,
    onCancelLocalStep: (String, String) -> Unit = { _, _ -> },
    onExportAppDataBackup: suspend (Uri, String) -> AppDataBackupResult,
    onRestoreAppDataBackup: suspend (Uri, String) -> AppDataBackupResult
) {
    val context = LocalContext.current
    val workManager = remember(context) { WorkManager.getInstance(context) }
    val workInfos by remember(workManager) {
        workManager.getWorkInfosForUniqueWorkFlow(BackgroundOperations.DEVICE_DIAGNOSTICS_NAME)
    }.collectAsState(initial = emptyList())
    val managedWorkInfos by remember(workManager) {
        workManager.getWorkInfosByTagFlow(BackgroundOperations.SPACEDRIVE_OPERATION_TAG)
    }.collectAsState(initial = emptyList())
    val localStepWorkInfos = managedWorkInfos
        .filter { info -> info.tags.any { it.startsWith("spacedrive-local-note:") } }
        .sortedByDescending { it.id.toString() }
    val latest = workInfos.lastOrNull()
    val workState = latest?.state
    val busy = workState == WorkInfo.State.ENQUEUED ||
        workState == WorkInfo.State.RUNNING ||
        workState == WorkInfo.State.BLOCKED
    val progress = latest?.progress?.getInt(DeviceDiagnosticsWorker.KEY_PROGRESS, 0) ?: 0
    val reportName = latest?.outputData?.getString(DeviceDiagnosticsWorker.KEY_REPORT_FILE)
    val failure = latest?.outputData?.getString(DeviceDiagnosticsWorker.KEY_ERROR)

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("LIVE OPERATIONS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text("See what SpaceDrive is doing", style = MaterialTheme.typography.headlineSmall)
        Text(
            "WorkManager shows queued and running background work. Only approved local-note writes and privacy-limited diagnostics run here; actions that open another app stay in the foreground.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Device diagnostics", style = MaterialTheme.typography.titleMedium)
                Text(
                    when (workState) {
                        WorkInfo.State.ENQUEUED -> "Queued by Android."
                        WorkInfo.State.RUNNING -> "Running. Progress: " + progress + "%."
                        WorkInfo.State.BLOCKED -> "Waiting for a prerequisite."
                        WorkInfo.State.SUCCEEDED -> "Completed."
                        WorkInfo.State.FAILED -> "Failed. No report was marked as complete."
                        WorkInfo.State.CANCELLED -> "Cancelled."
                        else -> "Not started on this device."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (!failure.isNullOrBlank()) {
                    Text("Failure category: " + failure, color = MaterialTheme.colorScheme.error)
                }
                if (!reportName.isNullOrBlank()) {
                    Text("Private report: " + reportName, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "Stored under this app's private operations directory. It is not uploaded or synced.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { BackgroundOperations.enqueueDeviceDiagnostics(context) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
                    ) { Text("Run diagnostics") }
                    OutlinedButton(
                        onClick = { BackgroundOperations.cancelDeviceDiagnostics(context) },
                        enabled = busy,
                        modifier = Modifier.weight(1f)
                    ) { Text("Cancel") }
                }
            }
        }

        Text("Approved background steps", style = MaterialTheme.typography.titleMedium)
        if (localStepWorkInfos.isEmpty()) {
            Text(
                "No approved local actions are queued or running.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            localStepWorkInfos.take(6).forEach { info ->
                val operationTag = info.tags.firstOrNull {
                    it.startsWith("spacedrive-local-note:")
                }.orEmpty()
                val operationParts = operationTag
                    .removePrefix("spacedrive-local-note:")
                    .split(":", limit = 2)
                val taskId = operationParts.getOrNull(0).orEmpty()
                val stepId = operationParts.getOrNull(1).orEmpty()
                val progress = info.progress.getInt(
                    com.skydive.agent.operations.ApprovedLocalStepWorker.KEY_PROGRESS,
                    0
                )
                val status = info.progress.getString(
                    com.skydive.agent.operations.ApprovedLocalStepWorker.KEY_STATUS
                ) ?: info.outputData.getString(
                    com.skydive.agent.operations.ApprovedLocalStepWorker.KEY_STATUS
                )
                val active = info.state == WorkInfo.State.ENQUEUED ||
                    info.state == WorkInfo.State.RUNNING ||
                    info.state == WorkInfo.State.BLOCKED
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text("Private local-note operation", style = MaterialTheme.typography.titleSmall)
                        Text("Task: " + taskId.take(8) + " · Step: " + stepId.take(8), style = MaterialTheme.typography.labelSmall)
                        Text(
                            when (info.state) {
                                WorkInfo.State.ENQUEUED -> "Queued by Android."
                                WorkInfo.State.RUNNING -> "Running · $progress%."
                                WorkInfo.State.BLOCKED -> "Waiting for a device prerequisite."
                                WorkInfo.State.SUCCEEDED -> "Completed."
                                WorkInfo.State.FAILED -> "Failed. The note is not reported as saved."
                                WorkInfo.State.CANCELLED -> "Cancelled."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (active) LinearProgressIndicator(
                            progress = progress / 100f,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!status.isNullOrBlank()) {
                            Text(status, style = MaterialTheme.typography.labelSmall)
                        }
                        val error = info.outputData.getString(
                            com.skydive.agent.operations.ApprovedLocalStepWorker.KEY_ERROR
                        )
                        if (!error.isNullOrBlank()) {
                            Text("Failure category: " + error, color = MaterialTheme.colorScheme.error)
                        }
                        if (active) {
                            OutlinedButton(
                                onClick = { onCancelLocalStep(taskId, stepId) },
                                enabled = !emergencyStopActive
                            ) { Text("Cancel operation") }
                        }
                    }
                }
            }
        }

        Text("Agent task history", style = MaterialTheme.typography.titleMedium)
        if (tasks.isEmpty()) {
            Text("No agent tasks have been created yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            tasks.take(8).forEach { task ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(task.state.name.replace('_', ' '), color = MaterialTheme.colorScheme.primary)
                        Text(task.plan.summary, style = MaterialTheme.typography.titleSmall)
                        Text(task.request, style = MaterialTheme.typography.bodySmall)
                        OfflineSpeechButton(
                            task.plan.summary + ". " + task.request,
                            emergencyStopActive = emergencyStopActive
                        )
                        task.plan.steps.forEach { step ->
                            Text(
                                step.capability.name.replace('_', ' ') + " · " + step.status.name.replace('_', ' '),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        Text("Camera and media", style = MaterialTheme.typography.titleMedium)
        MediaCapturePanel(emergencyStopActive = emergencyStopActive)
        Text("Private files", style = MaterialTheme.typography.titleMedium)
        PrivateFilesPanel(
            onExportAppDataBackup = onExportAppDataBackup,
            onRestoreAppDataBackup = onRestoreAppDataBackup
        )
        Spacer(Modifier.height(8.dp))
    }
}
