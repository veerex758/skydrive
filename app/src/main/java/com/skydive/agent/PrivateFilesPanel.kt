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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.skydive.agent.files.PrivateFileEntry
import com.skydive.agent.files.PrivateFileStore
import com.skydive.agent.files.PrivateBackupStore
import com.skydive.agent.files.PrivateTextDocumentPolicy
import com.skydive.agent.core.AppDataBackupResult
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun PrivateFilesPanel(
    onExportAppDataBackup: suspend (Uri, String) -> AppDataBackupResult,
    onRestoreAppDataBackup: suspend (Uri, String) -> AppDataBackupResult
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<PrivateFileEntry>()) }
    var status by remember { mutableStateOf("Files remain in SpaceDrive's private app storage unless you export them.") }
    var pendingRename by remember { mutableStateOf<PrivateFileEntry?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<PrivateFileEntry?>(null) }
    var pendingExport by remember { mutableStateOf<PrivateFileEntry?>(null) }
    var pendingMove by remember { mutableStateOf<PrivateFileEntry?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var showTextEditor by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<PrivateFileEntry?>(null) }
    var editorName by remember { mutableStateOf("") }
    var editorContent by remember { mutableStateOf("") }
    var backupPassphrase by remember { mutableStateOf("") }
    var backupPassphraseConfirmation by remember { mutableStateOf("") }
    var backupBusy by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            entries = withContext(Dispatchers.IO) {
                PrivateFileStore.search(context, searchQuery)
            }
        }
    }

    androidx.compose.runtime.LaunchedEffect(searchQuery) {
        entries = withContext(Dispatchers.IO) {
            PrivateFileStore.search(context, searchQuery)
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

    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val passphrase = backupPassphrase
        backupPassphrase = ""
        backupPassphraseConfirmation = ""
        if (uri != null) {
            scope.launch {
                status = "Creating encrypted backup…"
                runCatching {
                    withContext(Dispatchers.IO) {
                        PrivateBackupStore.exportEncrypted(context, uri, passphrase)
                    }
                }.onSuccess { result ->
                    status = "Encrypted backup exported: " + result.fileCount +
                        " files · " + formatBytes(result.totalBytes) + "."
                }.onFailure { failure ->
                    status = failure.message ?: "The encrypted backup could not be created."
                }
                backupBusy = false
            }
        } else {
            status = "Backup export cancelled."
            backupBusy = false
        }
    }

    val backupImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val passphrase = backupPassphrase
        backupPassphrase = ""
        backupPassphraseConfirmation = ""
        if (uri != null) {
            scope.launch {
                status = "Authenticating and restoring encrypted backup…"
                runCatching {
                    withContext(Dispatchers.IO) {
                        PrivateBackupStore.restoreEncrypted(context, uri, passphrase)
                    }
                }.onSuccess { result ->
                    status = "Encrypted backup restored: " + result.fileCount +
                        " files · " + formatBytes(result.totalBytes) +
                        ". Existing files were not overwritten."
                    refresh()
                }.onFailure { failure ->
                    status = failure.message ?: "The backup could not be restored."
                }
                backupBusy = false
            }
        } else {
            status = "Backup restore cancelled."
            backupBusy = false
        }
    }

    val appDataBackupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val passphrase = backupPassphrase
        backupPassphrase = ""
        backupPassphraseConfirmation = ""
        if (uri != null) {
            scope.launch {
                backupBusy = true
                status = "Creating encrypted application-data backup…"
                runCatching {
                    withContext(Dispatchers.IO) {
                        onExportAppDataBackup(uri, passphrase)
                    }
                }.onSuccess { result ->
                    status = "App data backup exported: " + result.taskCount + " tasks · " +
                        result.noteCount + " notes · " + result.memoryCount + " memories."
                }.onFailure { failure ->
                    status = failure.message ?: "The application-data backup could not be created."
                }
                backupBusy = false
            }
        } else {
            status = "Application-data backup export cancelled."
            backupBusy = false
        }
    }

    val appDataBackupImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val passphrase = backupPassphrase
        backupPassphrase = ""
        backupPassphraseConfirmation = ""
        if (uri != null) {
            scope.launch {
                backupBusy = true
                status = "Authenticating and restoring application data…"
                runCatching {
                    withContext(Dispatchers.IO) {
                        onRestoreAppDataBackup(uri, passphrase)
                    }
                }.onSuccess { result ->
                    status = "App data restored as new records: " + result.taskCount + " tasks · " +
                        result.noteCount + " notes · " + result.memoryCount +
                        " memories. Pending approvals were reset for review."
                }.onFailure { failure ->
                    status = failure.message ?: "The application-data backup could not be restored."
                }
                backupBusy = false
            }
        } else {
            status = "Application-data backup restore cancelled."
            backupBusy = false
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
            "Only SpaceDrive media, diagnostics and files you explicitly import or create are listed. Managed files are encrypted at rest. No broad storage permission is used.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Encrypted file backup", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Managed media, diagnostics and imported files are encrypted at rest with AES-256-GCM using a non-exportable Android Keystore key. This portable backup adds a separate passphrase-encrypted layer. Tasks, private notes, saved memories, account sessions and installed models are excluded. Use a unique password of at least 12 characters and keep it safe; a forgotten password cannot be recovered.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = backupPassphrase,
                    onValueChange = { backupPassphrase = it.take(128) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Backup password · 12+ characters") },
                    visualTransformation = PasswordVisualTransformation(),
                    enabled = !backupBusy
                )
                OutlinedTextField(
                    value = backupPassphraseConfirmation,
                    onValueChange = { backupPassphraseConfirmation = it.take(128) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Confirm backup password") },
                    visualTransformation = PasswordVisualTransformation(),
                    enabled = !backupBusy
                )
                if (backupPassphraseConfirmation.isNotEmpty() &&
                    backupPassphrase != backupPassphraseConfirmation
                ) {
                    Text(
                        "The passwords do not match.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            backupBusy = true
                            backupExportLauncher.launch("spacedrive-private-backup.sdpbackup")
                        },
                        enabled = !backupBusy &&
                            backupPassphrase.length >= 12 &&
                            backupPassphrase == backupPassphraseConfirmation,
                        modifier = Modifier.weight(1f)
                    ) { Text("Create backup") }
                    OutlinedButton(
                        onClick = {
                            backupBusy = true
                            backupImportLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                        },
                        enabled = !backupBusy &&
                            backupPassphrase.length >= 12 &&
                            backupPassphrase == backupPassphraseConfirmation,
                        modifier = Modifier.weight(1f)
                    ) { Text("Restore backup") }
                }
                if (backupBusy) {
                    androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Encrypted application-data backup", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Includes task history, private notes and saved memories. Restore adds them as new local records and resets any pending approvals for review. Login sessions, device keys, audit history, installed models and media files are excluded. Uses the password above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            backupBusy = true
                            appDataBackupExportLauncher.launch("spacedrive-app-data-backup.sdpbackup")
                        },
                        enabled = !backupBusy &&
                            backupPassphrase.length >= 12 &&
                            backupPassphrase == backupPassphraseConfirmation,
                        modifier = Modifier.weight(1f)
                    ) { Text("Back up app data") }
                    OutlinedButton(
                        onClick = {
                            backupBusy = true
                            appDataBackupImportLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                        },
                        enabled = !backupBusy &&
                            backupPassphrase.length >= 12 &&
                            backupPassphrase == backupPassphraseConfirmation,
                        modifier = Modifier.weight(1f)
                    ) { Text("Restore app data") }
                }
            }
        }
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it.take(120) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Search private files") },
            placeholder = { Text("Name or text in TXT, MD and CSV files") }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { importLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                Text("Import file")
            }
            OutlinedButton(
                onClick = {
                    editingEntry = null
                    editorName = ""
                    editorContent = ""
                    showTextEditor = true
                },
                modifier = Modifier.weight(1f)
            ) { Text("New text file") }
        }
        OutlinedButton(onClick = { refresh() }, modifier = Modifier.fillMaxWidth()) { Text("Refresh files") }
        Text("Import limit: 50 MB per file. Editable text documents: TXT, Markdown and CSV up to 1 MB. Files remain inside app-private storage.",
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
                        entry.bucket.uppercase() + " · " +
                            (if (entry.integrityError == null) formatBytes(entry.sizeBytes)
                            else "stored " + formatBytes(entry.sizeBytes) + " · unreadable") + " · " +
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                .format(Date(entry.lastModifiedMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (entry.integrityError == null) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                    if (entry.integrityError != null) {
                        Text(
                            "SpaceDrive could not verify or safely upgrade this file. " +
                                "It cannot be opened, exported or moved. Delete unreadable files, then restore a portable backup.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (entry.needsEncryption) {
                        Text(
                            "This older file could not be encrypted yet. It remains in private app storage " +
                                "but is not encrypted at rest. Free up storage and refresh to retry.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                pendingExport = entry
                                exportLauncher.launch(entry.name)
                            },
                            modifier = Modifier.weight(1f),
                            enabled = entry.integrityError == null
                        ) { Text("Export") }
                        OutlinedButton(
                            onClick = {
                                pendingRename = entry
                                renameValue = entry.name
                            },
                            modifier = Modifier.weight(1f),
                            enabled = entry.integrityError == null
                        ) { Text("Rename") }
                        TextButton(
                            onClick = { pendingDelete = entry },
                            modifier = Modifier.weight(1f)
                        ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (PrivateTextDocumentPolicy.isEditableName(entry.name)) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                PrivateFileStore.readTextDocument(context, entry.bucket, entry.name)
                                            }
                                        }.onSuccess { content ->
                                            editingEntry = entry
                                            editorName = entry.name
                                            editorContent = content
                                            showTextEditor = true
                                        }.onFailure {
                                            status = it.message ?: "The document could not be opened."
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                enabled = entry.integrityError == null
                            ) { Text("Edit") }
                        }
                        OutlinedButton(
                            onClick = { pendingMove = entry },
                            modifier = Modifier.weight(1f),
                            enabled = entry.integrityError == null
                        ) { Text("Move") }
                    }
                }
            }
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (showTextEditor) {
        AlertDialog(
            onDismissRequest = { showTextEditor = false },
            title = { Text(if (editingEntry == null) "Create text document" else "Edit text document") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editorName,
                        onValueChange = { editorName = it.take(100) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("File name") },
                        placeholder = { Text("project-notes.txt") }
                    )
                    OutlinedTextField(
                        value = editorContent,
                        onValueChange = { editorContent = it.take(1_000_000) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 5,
                        maxLines = 10,
                        label = { Text("Document content") }
                    )
                    Text(
                        editorContent.length.toString() + " characters · 1 MB UTF-8 limit",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val current = editingEntry
                        val name = editorName
                        val content = editorContent
                        showTextEditor = false
                        scope.launch {
                            val result = runCatching {
                                withContext(Dispatchers.IO) {
                                    if (current == null) {
                                        PrivateFileStore.createTextDocument(context, "imported", name, content)
                                    } else {
                                        require(name == current.name) {
                                            "Rename the file separately before editing its contents."
                                        }
                                        PrivateFileStore.updateTextDocument(
                                            context,
                                            current.bucket,
                                            current.name,
                                            content
                                        )
                                    }
                                }
                            }
                            result.onSuccess {
                                status = if (current == null) "Created " + it.name else "Saved changes to " + it.name
                                editingEntry = null
                                refresh()
                            }.onFailure {
                                status = it.message ?: "The text document could not be saved."
                            }
                        }
                    },
                    enabled = editorName.isNotBlank() && editorContent.length <= 1_000_000
                ) { Text("Save document") }
            },
            dismissButton = {
                TextButton(onClick = { showTextEditor = false }) { Text("Cancel") }
            }
        )
    }

    pendingMove?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingMove = null },
            title = { Text("Move private file") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Choose a private folder for " + entry.name + ".")
                    listOf("imported", "operations", "media")
                        .filterNot { it == entry.bucket }
                        .forEach { destination ->
                            OutlinedButton(
                                onClick = {
                                    pendingMove = null
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                PrivateFileStore.move(context, entry.bucket, entry.name, destination)
                                            }
                                        }.onSuccess {
                                            status = "Moved " + it.name + " to " + destination + "."
                                            refresh()
                                        }.onFailure {
                                            status = it.message ?: "The file could not be moved."
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Move to " + destination) }
                        }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingMove = null }) { Text("Cancel") }
            }
        )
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
