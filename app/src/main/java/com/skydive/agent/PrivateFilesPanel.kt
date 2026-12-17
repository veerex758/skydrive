package com.skydive.agent

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.skydive.agent.files.PrivateFileEntry
import com.skydive.agent.files.PrivateFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun PrivateFilesPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<PrivateFileEntry>()) }
    var status by remember { mutableStateOf("Files remain in SpaceDrive's private app storage unless you export them.") }
    var pendingRename by remember { mutableStateOf<PrivateFileEntry?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<PrivateFileEntry?>(null) }
    var pendingExport by remember { mutableStateOf<PrivateFileEntry?>(null) }

    fun refresh() {
        scope.launch {
            entries = withContext(Dispatchers.IO) { PrivateFileStore.list(context) }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                status = "Importing into private storage…"
                runCatching { withContext(Dispatchers.IO) { PrivateFileStore.importDocument(context, uri) } }
                    .onSuccess {
                        status = "Imported privately: " + it.name
                        refresh()
                    }
                    .onFailure { status = it.message ?: "The document could not be imported." }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val entry = pendingExport
        pendingExport = null
        if (uri != null && entry != null) {
            scope.launch {
                status = "Exporting " + entry.name + "…"
                runCatching {
                    withContext(Dispatchers.IO) {
                        PrivateFileStore.exportDocument(context, entry.bucket, entry.name, uri)
                    }
                }.onSuccess {
                    status = "Exported " + entry.name + " to the destination you selected."
                }.onFailure {
                    status = it.message ?: "The file could not be exported."
                }
            }
        } else {
            status = "Export cancelled."
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) { refresh() }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "Only SpaceDrive media, diagnostics and files you explicitly import are listed. No broad storage permission is used.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                Text("Import file")
            }
            OutlinedButton(onClick = { refresh() }) { Text("Refresh") }
        }
        Text("Import limit: 50 MB per file. Supported private categories: media, diagnostics and imported documents.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (entries.isEmpty()) {
            Text("No private files yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        entries.forEach { entry ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(entry.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        entry.bucket.uppercase() + " · " + formatBytes(entry.sizeBytes) + " · " +
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                .format(Date(entry.lastModifiedMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                pendingExport = entry
                                exportLauncher.launch(entry.name)
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Export") }
                        OutlinedButton(
                            onClick = {
                                pendingRename = entry
                                renameValue = entry.name
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Rename") }
                        TextButton(
                            onClick = { pendingDelete = entry },
                            modifier = Modifier.weight(1f)
                        ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    pendingRename?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingRename = null },
            title = { Text("Rename private file") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it.take(100) },
                    singleLine = true,
                    label = { Text("File name") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    val targetName = renameValue
                    pendingRename = null
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                PrivateFileStore.rename(context, entry.bucket, entry.name, targetName)
                            }
                        }.onSuccess {
                            status = "Renamed to " + it.name
                            refresh()
                        }.onFailure { status = it.message ?: "The file could not be renamed." }
                    }
                }) { Text("Save name") }
            },
            dismissButton = { TextButton(onClick = { pendingRename = null }) { Text("Cancel") } }
        )
    }

    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete private file?") },
            text = { Text("This permanently deletes " + entry.name + " from SpaceDrive's private storage. Export it first if you need a copy.") },
            confirmButton = {
                Button(onClick = {
                    pendingDelete = null
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                PrivateFileStore.delete(context, entry.bucket, entry.name)
                            }
                        }.onSuccess {
                            status = "Deleted " + entry.name
                            refresh()
                        }.onFailure { status = it.message ?: "The file could not be deleted." }
                    }
                }) { Text("Delete file") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Keep file") } }
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}
