package com.skydive.agent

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.skydive.agent.core.AiRoutingMode
import com.skydive.agent.core.SpaceDriveUiState

private val SpaceNavy = Color(0xFF071321)
private val SpacePanel = Color(0xFF0D1D30)
private val SpacePanelRaised = Color(0xFF122842)
private val SpaceBlue = Color(0xFF398BFF)
private val SpaceCyan = Color(0xFF53D8FF)
private val SpaceMuted = Color(0xFF9CB0C7)
private val SpaceText = Color(0xFFEAF3FF)

@Composable
fun SpaceDriveDashboard(
    state: SpaceDriveUiState,
    onPlan: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCode: () -> Unit
) {
    var request by rememberSaveable { mutableStateOf("") }
    val canPlan = when (state.aiRoutingMode) {
        AiRoutingMode.LOCAL_ONLY -> state.modelLoaded
        AiRoutingMode.CLOUD_ONLY -> state.cloudConfigured && state.cloudAiEnabled
        AiRoutingMode.AUTOMATIC -> state.modelLoaded || (state.cloudConfigured && state.cloudAiEnabled)
    }

    Column(
        Modifier.fillMaxSize().background(SpaceNavy).verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(SpaceBlue, Color(0xFF1552B7)))),
                contentAlignment = Alignment.Center
            ) { Text("S", color = Color.White, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("SPACEDRIVE", color = SpaceText, fontWeight = FontWeight.Bold)
                Text("PERSONAL AI WORKSPACE", color = SpaceMuted, style = MaterialTheme.typography.labelSmall)
            }
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (state.modelLoaded) Color(0xFF47D7A0) else SpaceBlue))
            Spacer(Modifier.width(6.dp))
            Text(if (state.modelLoaded) "LOCAL READY" else "STANDBY", color = SpaceMuted, style = MaterialTheme.typography.labelSmall)
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Hello. I'm SpaceDrive.", color = SpaceText, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Your devices. Your intelligence. Your control.", color = SpaceMuted, style = MaterialTheme.typography.bodyMedium)
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = SpacePanel)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    Modifier.size(154.dp).clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Color(0xFF235FA7), Color(0xFF102D50), SpacePanel))),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(112.dp).clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFFB8E8FF), Color(0xFF367EFF), Color(0xFF142D72)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.size(84.dp).clip(RoundedCornerShape(30.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF172F55), Color(0xFF071629)))),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Box(Modifier.size(10.dp).clip(CircleShape).background(SpaceCyan))
                                    Box(Modifier.size(10.dp).clip(CircleShape).background(SpaceCyan))
                                }
                                Text("⌣", color = SpaceCyan, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Text("Ready when you are.", color = SpaceText, fontWeight = FontWeight.SemiBold)
                Text(
                    if (state.modelLoaded) "On-device intelligence is available." else state.modelStatus,
                    color = SpaceMuted, style = MaterialTheme.typography.bodySmall
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PromptChip("Plan my day", Modifier.weight(1f)) { request = "Help me plan my day." }
                    PromptChip("Find a file", Modifier.weight(1f)) { request = "Help me find a file on this device." }
                    PromptChip("Write code", Modifier.weight(1f)) { request = "Help me create a coding task." }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = SpacePanelRaised)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Ask SpaceDrive", color = SpaceText, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = request,
                    onValueChange = { request = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 4,
                    placeholder = { Text("What would you like me to do?", color = SpaceMuted) },
                    shape = RoundedCornerShape(14.dp)
                )
                VoiceInputButton(
                    onTranscript = { request = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.safetyReady && !state.emergencyStopActive
                )
                Text(
                    "Voice transcription stays on this device when supported. Review the text before creating a plan.",
                    color = SpaceMuted,
                    style = MaterialTheme.typography.labelSmall
                )
                Button(
                    onClick = { onPlan(request.trim()); request = "" },
                    enabled = request.isNotBlank() && !state.planning && canPlan &&
                        state.safetyReady && !state.emergencyStopActive,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (state.planning) "Preparing your plan…" else "✦  Create task plan")
                }
                if (state.planning) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Stop planning") }
                }
                state.planningError?.let { Text(it, color = Color(0xFFFF9B9B), style = MaterialTheme.typography.bodySmall) }
                if (!canPlan) {
                    Text("Set up a local model or enable configured cloud AI in Settings to start planning.", color = SpaceMuted, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onOpenModels) { Text("Explore AI models") }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard("SAVED TASKS", state.tasks.size.toString(), Modifier.weight(1f))
            MetricCard("AI MODE", when {
                state.modelLoaded -> "On-device"
                state.cloudAiEnabled && state.cloudConfigured -> "Cloud enabled"
                else -> "Standby"
            }, Modifier.weight(1f))
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = SpacePanel)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Workspace", color = SpaceText, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("Open", color = SpaceCyan, style = MaterialTheme.typography.labelMedium)
                }
                DashboardLink("Code workspace", "Write and execute approved code in an isolated runner", "›", onOpenCode)
                DashboardLink("Tasks", "Review plans and approve individual steps", "›", onOpenTasks)
                DashboardLink("AI models", "Local model, cloud routing and device fit", "›", onOpenModels)
                DashboardLink("Activity", "Task history and security audit events", "›", onOpenActivity)
                DashboardLink("Control centre", "Permissions, account and connected devices", "›", onOpenSettings)
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = SpacePanel)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Connected services", color = SpaceText, fontWeight = FontWeight.SemiBold)
                Text("No third-party integrations are presented as connected here. Manage the currently available cloud and device connection settings in Control Centre.", color = SpaceMuted, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onOpenSettings) { Text("Manage connections") }
            }
        }
        Text(
            "PRIVATE BY DESIGN  •  ACTIONS REQUIRE YOUR APPROVAL",
            color = SpaceMuted, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp)
        )
    }
}

@Composable
private fun PromptChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = SpacePanelRaised)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(label, color = SpaceMuted, style = MaterialTheme.typography.labelSmall)
            Text(value, color = SpaceText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun DashboardLink(title: String, subtitle: String, trailing: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = SpaceText, fontWeight = FontWeight.Medium)
            Text(subtitle, color = SpaceMuted, style = MaterialTheme.typography.bodySmall)
        }
        Text(trailing, color = SpaceCyan, style = MaterialTheme.typography.titleLarge)
    }
}

