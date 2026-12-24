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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.skydive.agent.core.AiRoutingMode
import com.skydive.agent.core.EverydayWorkflowCatalog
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
    onOpenTools: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var request by rememberSaveable { mutableStateOf("") }
    var selectedWorkflowId by rememberSaveable { mutableStateOf("") }
    val cloudSessionReady = state.cloudConfigured && state.cloudAiEnabled &&
        (state.aiRoutingMode == AiRoutingMode.CLOUD_ONLY ||
            (state.aiRoutingMode == AiRoutingMode.AUTOMATIC && !state.modelLoaded))
    // The five deterministic workflows remain available offline without a
    // downloaded model. Cloud only stays strict and never silently goes local.
    val canPlan = when (state.aiRoutingMode) {
        AiRoutingMode.LOCAL_ONLY,
        AiRoutingMode.AUTOMATIC -> true
        AiRoutingMode.CLOUD_ONLY -> state.cloudConfigured && state.cloudAiEnabled
    }

    Column(
        modifier.fillMaxSize().background(SpaceNavy).verticalScroll(rememberScrollState())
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
                Text("ON-DEVICE OPERATING ASSISTANT", color = SpaceMuted, style = MaterialTheme.typography.labelSmall)
            }
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (state.modelLoaded) Color(0xFF47D7A0) else SpaceBlue))
            Spacer(Modifier.width(6.dp))
            Text(
                when {
                    state.emergencyStopActive || !state.safetyReady -> "SAFETY STOP"
                    cloudSessionReady -> "CLOUD SESSION"
                    state.modelLoaded -> "LOCAL READY"
                    canPlan -> "LIGHTWEIGHT READY"
                    else -> "STANDBY"
                },
                color = SpaceMuted,
                style = MaterialTheme.typography.labelSmall
            )
        }

        val runtimeLabel = when {
            state.emergencyStopActive -> "EMERGENCY STOP ACTIVE"
            !state.safetyReady -> "SAFETY CHECK REQUIRED"
            state.planning -> "PLANNING REQUEST"
            cloudSessionReady -> "CLOUD SESSION READY"
            state.modelLoaded -> "ON-DEVICE MODEL READY"
            canPlan -> "OFFLINE WORKFLOWS READY"
            else -> "ASSISTANT STANDBY"
        }
        val runtimeTitle = when {
            state.emergencyStopActive -> "SpaceDrive is stopped"
            !state.safetyReady -> "Assistant safety is not ready"
            state.planning -> "Preparing your task"
            cloudSessionReady -> "Cloud Session is ready"
            state.modelLoaded -> "Local intelligence is loaded"
            canPlan -> "Local task support is ready"
            else -> "Choose an available AI mode"
        }
        val runtimeBody = when {
            state.emergencyStopActive -> "No new plans or approved actions can start until you explicitly resume the assistant."
            !state.safetyReady -> state.safetyStatus
            state.planning -> "SpaceDrive is interpreting this request. You can stop planning at any time."
            cloudSessionReady -> "AI planning runs through the paired SpaceDrive cloud gateway. No on-device model download is required. Local notes, files, saved memory and screen content are not included."
            state.modelLoaded -> "The model is running on this phone. Requests stay local unless you separately enable cloud AI."
            canPlan -> "The full model is not loaded. A narrow set of deterministic workflows remains available offline."
            else -> "Cloud-only mode is selected, but cloud access is not enabled. Change the mode in Tools and device."
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = SpacePanel)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        Modifier.size(10.dp).clip(CircleShape).background(
                            when {
                                state.emergencyStopActive || !state.safetyReady -> Color(0xFFFF7777)
                                state.modelLoaded -> Color(0xFF47D7A0)
                                else -> SpaceBlue
                            }
                        )
                    )
                    Text("ASSISTANT RUNTIME", color = SpaceMuted, fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.weight(1f))
                    Text(
                        runtimeLabel,
                        color = if (state.emergencyStopActive || !state.safetyReady) Color(0xFFFF9B9B) else SpaceCyan,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(runtimeTitle, color = SpaceText, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge)
                Text(runtimeBody, color = SpaceMuted, style = MaterialTheme.typography.bodyMedium)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricCard(
                        "LOCAL MODEL",
                        if (state.modelLoaded) "Loaded" else "Not loaded",
                        Modifier.weight(1f)
                    )
                    MetricCard(
                        "SAFETY",
                        when {
                            state.emergencyStopActive -> "Stopped"
                            state.safetyReady -> "Ready"
                            else -> "Check"
                        },
                        Modifier.weight(1f)
                    )
                }
                if (state.safetyStatus.isNotBlank()) {
                    Text(state.safetyStatus, color = SpaceMuted,
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = SpacePanel)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Quick actions", color = SpaceText, fontWeight = FontWeight.SemiBold)
                Text(
                    "Start with a supported workflow. SpaceDrive will prepare a plan for your review.",
                    color = SpaceMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                EverydayWorkflowCatalog.initial.chunked(2).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { workflow ->
                            PromptChip(
                                workflow.title,
                                Modifier.weight(1f).testTag("workflow-" + workflow.id)
                            ) {
                                selectedWorkflowId = workflow.id
                                request = workflow.promptPrefix
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                EverydayWorkflowCatalog.find(selectedWorkflowId)?.let { selectedWorkflow ->
                    Text(
                        selectedWorkflow.description,
                        color = SpaceMuted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = SpacePanelRaised)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Speak or type a task", color = SpaceText, fontWeight = FontWeight.SemiBold)
                VoiceInputButton(
                    onTranscript = { request = it },
                    onPartialTranscript = { request = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.safetyReady && !state.emergencyStopActive
                )
                Text(
                    "Voice starts only when you tap Speak. Live transcription appears as you speak; you can finish or cancel the session. Review the final request before creating a plan.",
                    color = SpaceMuted,
                    style = MaterialTheme.typography.labelSmall
                )
                OutlinedTextField(
                    value = request,
                    onValueChange = { request = it },
                    modifier = Modifier.fillMaxWidth().testTag("assistant-request-input"),
                    minLines = 2,
                    maxLines = 4,
                    placeholder = { Text("Or type what you need…", color = SpaceMuted) },
                    shape = RoundedCornerShape(14.dp)
                )
                Text(
                    "Review the request before creating a plan.",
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
                    Text(
                        "Cloud only is selected. Connect cloud AI or choose Automatic/Local only for the five offline workflows.",
                        color = SpaceMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = onOpenSettings) { Text("Change AI mode") }
                } else if (!state.modelLoaded && state.aiRoutingMode != AiRoutingMode.CLOUD_ONLY && !cloudSessionReady) {
                    Text(
                        "Lightweight mode can prepare these five workflows offline. Load a model for more complex requests.",
                        color = SpaceMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = onOpenModels) { Text("Explore optional AI models") }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard("SAVED TASKS", state.tasks.size.toString(), Modifier.weight(1f))
            MetricCard("AI MODE", when {
                state.modelLoaded -> "On-device"
                cloudSessionReady -> "Cloud Session"
                state.aiRoutingMode == AiRoutingMode.CLOUD_ONLY -> "Cloud only"
                else -> "Lightweight"
            }, Modifier.weight(1f))
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = SpacePanel)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Assistant controls", color = SpaceText, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("Open", color = SpaceCyan, style = MaterialTheme.typography.labelMedium)
                }
                DashboardLink("Tasks", "Review approved work and the assistant's next actions", "›", onOpenTasks)
                DashboardLink("Tools & device", "Configure secondary phone capabilities and integrations", "›", onOpenTools)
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

