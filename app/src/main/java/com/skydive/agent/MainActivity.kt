package com.skydive.agent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.skydive.agent.ui.theme.SpaceDriveTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SpaceDriveTheme { SpaceDriveApp() } }
    }
}

private enum class Destination(val label: String, val icon: ImageVector) {
    ASSISTANT("Assistant", Icons.Outlined.ChatBubbleOutline),
    TASKS("Tasks", Icons.Outlined.TaskAlt),
    MODELS("Models", Icons.Outlined.Memory),
    ACTIVITY("Activity", Icons.Outlined.History),
    SETTINGS("Settings", Icons.Outlined.Settings)
}

private data class TaskDraft(val id: String, val request: String, val createdAtMillis: Long)

@Composable
private fun SpaceDriveApp() {
    var selected by rememberSaveable { mutableStateOf(Destination.ASSISTANT.name) }
    val drafts = remember { mutableStateListOf<TaskDraft>() }
    val activity = remember { mutableStateListOf<String>() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                Destination.values().forEach { destination ->
                    NavigationBarItem(
                        selected = selected == destination.name,
                        onClick = { selected = destination.name },
                        icon = { Icon(destination.icon, contentDescription = destination.label) },
                        label = { Text(destination.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }
        }
    ) { padding ->
        when (Destination.valueOf(selected)) {
            Destination.ASSISTANT -> AssistantScreen(
                Modifier.padding(padding), drafts.size
            ) { request ->
                drafts.add(0, TaskDraft(UUID.randomUUID().toString(), request, System.currentTimeMillis()))
                activity.add(0, "Saved a new task draft")
                selected = Destination.TASKS.name
            }
            Destination.TASKS -> TasksScreen(Modifier.padding(padding), drafts)
            Destination.MODELS -> ModelsScreen(Modifier.padding(padding))
            Destination.ACTIVITY -> ActivityScreen(
                Modifier.padding(padding), activity, drafts,
                onClear = { drafts.clear(); activity.clear() }
            )
            Destination.SETTINGS -> SettingsScreen(Modifier.padding(padding))
        }
    }
}

@Composable
private fun AssistantScreen(modifier: Modifier = Modifier, draftCount: Int, onSaveDraft: (String) -> Unit) {
    var request by rememberSaveable { mutableStateOf("") }
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        BrandHeader()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("A calmer way to get things done.", style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
            Text("Your personal assistant, built around local intelligence and your control.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StatusPanel("SpaceDrive foundation",
            "The app shell is ready. Local AI setup and supported phone actions are still being built.",
            "MODEL NOT INSTALLED")
        Card(shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("New task", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Capture what you need. In this build, requests are saved as drafts; no action is run.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = request, onValueChange = { request = it },
                    modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 5,
                    shape = RoundedCornerShape(10.dp),
                    placeholder = { Text("Describe a task in your own words…") }
                )
                Button(
                    onClick = {
                        val clean = request.trim()
                        if (clean.isNotEmpty()) { onSaveDraft(clean); request = "" }
                    },
                    enabled = request.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Save task draft") }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SmallMetric("Drafts", draftCount.toString(), Modifier.weight(1f))
            SmallMetric("Control", "Assisted", Modifier.weight(1f))
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionEyebrow("PRODUCT PRINCIPLES")
            Text("Local by default. Clear before action. You stay in charge.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun TasksScreen(modifier: Modifier = Modifier, drafts: List<TaskDraft>) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        PageHeading("WORKSPACE", "Your tasks", "Requests captured for later planning and review.")
        if (drafts.isEmpty()) {
            EmptyState("No drafts yet", "Tasks you save from Assistant will appear here.")
        } else {
            drafts.forEach { draft ->
                Card(shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("DRAFT", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            Text(formatTime(draft.createdAtMillis), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(draft.request, style = MaterialTheme.typography.bodyLarge)
                        Text("Planning is unavailable until a local model is installed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelsScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        PageHeading("ON-DEVICE INTELLIGENCE", "Model library",
            "Choose and manage the intelligence that runs on your device.")
        StatusPanel("No model installed",
            "The local model manager is not connected yet. No cloud AI service is used as a substitute.",
            "SETUP PENDING")
        InfoRow("Device-first", "The first target is an Android 14 phone with 4 GB RAM. Models will be benchmarked against real device limits.")
        InfoRow("Verified downloads", "Future model packages must include licence information, provenance and a SHA-256 integrity check.")
        InfoRow("User-controlled storage", "Model files will be stored privately and removable from the device.")
    }
}

@Composable
private fun ActivityScreen(
    modifier: Modifier = Modifier, activity: List<String>, drafts: List<TaskDraft>, onClear: () -> Unit
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        PageHeading("LOCAL RECORD", "Activity", "A clear record of what SpaceDrive has done in this session.")
        StatusPanel("Session-only history",
            "This foundation build keeps drafts and activity in memory. Persistent encrypted history is not implemented yet.",
            "NOT PERSISTED")
        if (activity.isEmpty() && drafts.isEmpty()) {
            EmptyState("Nothing to show", "Your session activity will appear here as you use the app.")
        } else {
            activity.forEach { InfoRow(it, "Recorded locally for this app session.") }
        }
        if (activity.isNotEmpty() || drafts.isNotEmpty()) {
            OutlinedButton(onClick = onClear, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)) { Text("Clear session history") }
        }
    }
}

@Composable
private fun SettingsScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        PageHeading("PREFERENCES", "Settings and privacy",
            "Transparent controls for the information SpaceDrive uses.")
        InfoRow("Private by default", "The core product is designed for local inference. This starter build does not upload task drafts.")
        InfoRow("No background screen capture", "SpaceDrive does not record or monitor your screen in this build.")
        InfoRow("Permissions", "No special phone-control permissions are requested by this foundation build.")
        InfoRow("Application version", "0.2.0 · Android foundation build")
        Text("Some privacy and data-management controls are still under development. Current session history is cleared when the app process ends.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BrandHeader() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(42.dp).background(MaterialTheme.colorScheme.onBackground, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center) {
            Text("S", color = MaterialTheme.colorScheme.background,
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("SPACEDRIVE", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
            Text("PERSONAL OPERATIONS", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PageHeading(eyebrow: String, title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        SectionEyebrow(eyebrow)
        Text(title, style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
        Text(subtitle, style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SectionEyebrow(value: String) {
    Text(value, style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
}

@Composable
private fun StatusPanel(title: String, body: String, tag: String) {
    Card(shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tag, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text(title, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Text(body, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SmallMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier, shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun InfoRow(title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        Text(body, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)))
    }
}

@Composable
private fun EmptyState(title: String, body: String) {
    Card(shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatTime(timestamp: Long): String =
    SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestamp))
