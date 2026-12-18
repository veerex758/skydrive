package com.skydive.agent

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.skydive.agent.core.CloudCodeRunResult
import com.skydive.agent.core.CodeRunLanguage
import com.skydive.agent.core.CodeWorkspaceFile
import com.skydive.agent.core.SpaceDriveUiState
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale

private const val MAX_CODE_FILE_BYTES = 16 * 1024
private const val MAX_CODE_TOTAL_BYTES = 80 * 1024
private const val MAX_CODE_FILES = 20

@Composable
fun CodingWorkspaceScreen(
    modifier: Modifier = Modifier,
    state: SpaceDriveUiState,
    onRun: (CodeRunLanguage, List<CodeWorkspaceFile>, Boolean) -> Unit,
    onCancel: () -> Unit,
    onClearResult: () -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    var languageName by remember { mutableStateOf(CodeRunLanguage.JAVASCRIPT.name) }
    val language = CodeRunLanguage.valueOf(languageName)
    var javascriptSource by rememberSaveable {
        mutableStateOf("console.log('Hello from SpaceDrive');\n")
    }
    var pythonSource by rememberSaveable {
        mutableStateOf("print('Hello from SpaceDrive')\n")
    }
    var supportingFiles by remember { mutableStateOf(emptyList<CodeWorkspaceFile>()) }
    var approvalChecked by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }

    val source = if (language == CodeRunLanguage.JAVASCRIPT) javascriptSource else pythonSource
    val entrypoint = language.entrypoint
    val sourceBytes = source.toByteArray(Charsets.UTF_8).size
    val additionalBytes = supportingFiles.sumOf { it.content.toByteArray(Charsets.UTF_8).size }
    val totalBytes = sourceBytes + additionalBytes
    val totalFiles = 1 + supportingFiles.size
    val filesWithinLimits = totalFiles <= MAX_CODE_FILES &&
        sourceBytes <= MAX_CODE_FILE_BYTES &&
        supportingFiles.all { it.content.toByteArray(Charsets.UTF_8).size <= MAX_CODE_FILE_BYTES } &&
        totalBytes <= MAX_CODE_TOTAL_BYTES
    val connected = state.cloudConfigured && state.cloudTokenSaved
    val canRun = connected &&
        state.safetyReady &&
        !state.emergencyStopActive &&
        !state.codeRunBusy &&
        approvalChecked &&
        source.isNotBlank() &&
        filesWithinLimits

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val imported = mutableListOf<CodeWorkspaceFile>()
            var failure: String? = null
            for (uri in uris) {
                val read = readWorkspaceFile(context, uri, language)
                if (read.isFailure) {
                    failure = read.exceptionOrNull()?.message ?: "A selected file could not be read."
                    break
                }
                val file = read.getOrThrow()
                val reserved = file.path.equals(entrypoint, ignoreCase = true) ||
                    supportingFiles.any { it.path.equals(file.path, ignoreCase = true) } ||
                    imported.any { it.path.equals(file.path, ignoreCase = true) }
                if (reserved) {
                    failure = "A file named " + file.path + " already exists in this workspace."
                    break
                }
                imported += file
                if (supportingFiles.size + imported.size > MAX_CODE_FILES - 1) {
                    failure = "A workspace can contain at most 19 supporting files."
                    break
                }
            }
            if (failure == null) {
                val proposed = supportingFiles + imported
                val combinedBytes = source.toByteArray(Charsets.UTF_8).size +
                    proposed.sumOf { it.content.toByteArray(Charsets.UTF_8).size }
                if (combinedBytes > MAX_CODE_TOTAL_BYTES) {
                    failure = "The complete workspace is limited to 80 KiB."
                } else {
                    supportingFiles = proposed
                    approvalChecked = false
                    importError = null
                }
            }
            if (failure != null) importError = failure
        }
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Code Workspace", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Write and run bounded projects in an isolated environment.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            TextButton(onClick = onBack) { Text("Back") }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("Execution boundary", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Code is uploaded over HTTPS for this run. It executes in a disposable microVM with network access disabled, one virtual CPU, a 20-second command limit and bounded output. No cloud credentials or app secrets are passed into the code environment. SpaceDrive does not intentionally store your source or output; the cloud provider may apply its own service-retention policies.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Only JavaScript (Node.js 24) and Python 3.14 standard-library execution are enabled. Package installation, network access, shell commands and persistent workspaces are not available.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Text("Runtime", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = language == CodeRunLanguage.JAVASCRIPT,
                onClick = {
                    languageName = CodeRunLanguage.JAVASCRIPT.name
                    supportingFiles = emptyList()
                    approvalChecked = false
                    importError = "Supporting files were cleared after changing runtimes."
                },
                label = { Text("JavaScript") }
            )
            FilterChip(
                selected = language == CodeRunLanguage.PYTHON,
                onClick = {
                    languageName = CodeRunLanguage.PYTHON.name
                    supportingFiles = emptyList()
                    approvalChecked = false
                    importError = "Supporting files were cleared after changing runtimes."
                },
                label = { Text("Python") }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Entry point: " + entrypoint, style = MaterialTheme.typography.titleSmall)
                Text(
                    "Edit the main source file below. Add optional supporting source or data files.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = {
                    filePicker.launch(arrayOf("text/*", "application/json", "application/javascript"))
                },
                enabled = !state.codeRunBusy && supportingFiles.size < MAX_CODE_FILES - 1
            ) { Text("Add files") }
        }

        OutlinedTextField(
            value = source,
            onValueChange = {
                if (language == CodeRunLanguage.JAVASCRIPT) javascriptSource = it else pythonSource = it
                approvalChecked = false
                importError = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(entrypoint) },
            placeholder = { Text("Write code here…") },
            minLines = 10,
            maxLines = 18,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            enabled = !state.codeRunBusy
        )

        if (supportingFiles.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Supporting files (" + supportingFiles.size + ")", style = MaterialTheme.typography.titleSmall)
                    supportingFiles.forEach { file ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(file.path, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(
                                onClick = {
                                    supportingFiles = supportingFiles.filterNot { it.path == file.path }
                                    approvalChecked = false
                                },
                                enabled = !state.codeRunBusy
                            ) { Text("Remove") }
                        }
                    }
                }
            }
        }

        Text(
            "Workspace: " + totalFiles + " / " + MAX_CODE_FILES + " files · " +
                (totalBytes / 1024) + " KiB / 80 KiB",
            color = if (filesWithinLimits) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelMedium
        )
        importError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        if (!connected) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Connect this device", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "The remote coding runner requires this phone to be paired with the SpaceDrive cloud gateway. Local planning and offline features remain available without it.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedButton(onClick = onOpenSettings) { Text("Open Settings") }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = approvalChecked,
                    onCheckedChange = { approvalChecked = it },
                    enabled = !state.codeRunBusy && filesWithinLimits && source.isNotBlank()
                )
                Column(Modifier.weight(1f)) {
                    Text("Approve this specific upload and run", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "I reviewed this code and approve sending these files to the remote isolated runner now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Button(
            onClick = {
                val workspace = buildList {
                    add(CodeWorkspaceFile(entrypoint, source))
                    addAll(supportingFiles)
                }
                onRun(language, workspace, approvalChecked)
                approvalChecked = false
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = canRun
        ) {
            Text("Run approved code")
        }

        if (state.codeRunBusy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(state.codeRunStatus, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Text("Cancel run")
            }
        } else if (state.codeRunStatus.isNotBlank()) {
            Text(state.codeRunStatus, style = MaterialTheme.typography.bodySmall)
        }

        state.codeRunError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        state.codeRunResult?.let { output ->
            CodeRunOutputCard(output = output, onClear = onClearResult)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun CodeRunOutputCard(output: CloudCodeRunResult, onClear: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Execution result", style = MaterialTheme.typography.titleMedium)
            Text(
                "Run " + output.runId.take(8) + " · exit " + output.exitCode + " · " + output.durationMs + " ms",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text("Standard output", style = MaterialTheme.typography.titleSmall)
            Text(
                output.stdout.ifBlank { "(no standard output)" },
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            )
            if (output.stderr.isNotBlank()) {
                Text("Standard error", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                Text(
                    output.stderr,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (output.outputTruncated) {
                Text(
                    "Output was truncated at the configured safety limit.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            TextButton(onClick = onClear) { Text("Clear result") }
        }
    }
}

private fun readWorkspaceFile(
    context: Context,
    uri: Uri,
    language: CodeRunLanguage
): Result<CodeWorkspaceFile> = runCatching {
    val displayName = context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null
    )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: error("The selected file has no name.")

    val name = displayName.substringAfterLast('/').trim()
    require(name.matches(Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$"))) {
        "Only simple, safe filenames without hidden files are allowed."
    }
    require(name.lowercase(Locale.ROOT) !in setOf(
        ".env", ".npmrc", "package.json", "package-lock.json", "requirements.txt",
        "npm-shrinkwrap.json", "pip.conf"
    )) { "Dependency manifests and environment files are not accepted." }

    val extension = "." + name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val allowed = if (language == CodeRunLanguage.JAVASCRIPT) {
        setOf(".js", ".mjs", ".cjs", ".json", ".txt", ".md", ".csv")
    } else {
        setOf(".py", ".json", ".txt", ".md", ".csv")
    }
    require(extension in allowed) { "This file type is not supported by the selected runtime." }

    val stream = context.contentResolver.openInputStream(uri) ?: error("The selected file could not be opened.")
    val bytes = stream.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= MAX_CODE_FILE_BYTES) { "Each supporting file is limited to 16 KiB." }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    val content = decoder.decode(ByteBuffer.wrap(bytes)).toString()
    require(content.none { it.code == 0 }) { "Binary files are not accepted." }
    CodeWorkspaceFile(name, content)
}
