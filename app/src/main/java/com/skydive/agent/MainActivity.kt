package com.skydive.agent

import android.content.ClipData
import android.content.Context
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.PackageManager
import android.app.role.RoleManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.skydive.agent.core.AuditEvent
import com.skydive.agent.core.AiRoutingMode
import com.skydive.agent.core.CapabilityId
import com.skydive.agent.core.CapabilityRegistry
import com.skydive.agent.core.PlanParser
import com.skydive.agent.core.MemoryCategory
import com.skydive.agent.core.PlanStep
import com.skydive.agent.core.PairingCodeRules
import com.skydive.agent.core.PrivateNote
import com.skydive.agent.core.PrivateMemory
import com.skydive.agent.core.RiskLevel
import com.skydive.agent.core.SpaceDriveUiState
import com.skydive.agent.core.SpaceDriveViewModel
import com.skydive.agent.core.StepStatus
import com.skydive.agent.core.TaskDependencyPolicy
import com.skydive.agent.core.TaskApprovalPolicy
import com.skydive.agent.core.StepReadiness
import com.skydive.agent.core.TaskRecord
import com.skydive.agent.core.TaskPausePolicy
import com.skydive.agent.ui.theme.SpaceDriveTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var appViewModel: SpaceDriveViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appViewModel = ViewModelProvider(this)[SpaceDriveViewModel::class.java]
        setContent {
            val state by appViewModel.uiState.collectAsState()
            SpaceDriveTheme(darkTheme = state.darkTheme) {
                SpaceDriveApp(appViewModel, state)
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::appViewModel.isInitialized && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            appViewModel.releaseModelForMemoryPressure()
        }
    }
}

private enum class Destination(val label: String, val icon: ImageVector) {
    ASSISTANT("Assistant", Icons.Outlined.ChatBubbleOutline),
    TASKS("Tasks", Icons.Outlined.TaskAlt),
    TOOLS("Tools", Icons.Outlined.MoreHoriz),
    MODELS("Models", Icons.Outlined.Memory),
    LIVE("Live", Icons.Outlined.PlayCircleOutline),
    ACTIVITY("Activity", Icons.Outlined.History),
    SETTINGS("Settings", Icons.Outlined.Settings),
    CODE("Code", Icons.Outlined.Code)
}

@Composable
private fun EmergencyStopBar(
    state: SpaceDriveUiState,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when {
            !state.safetyReady -> {
                Text(
                    state.safetyStatus,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            state.emergencyStopActive -> {
                Text(
                    state.safetyStatus,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall
                )
                TextButton(onClick = onResume) { Text("Resume") }
            }
            else -> {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onStop) { Text("Emergency stop") }
            }
        }

        IconButton(
            onClick = onOpenSettings,
            modifier = Modifier.testTag("navigation-item-settings")
        ) {
            Icon(
                imageVector = Icons.Outlined.Settings,
                contentDescription = "Settings"
            )
        }
    }
}

@Composable
private fun SpaceDriveApp(viewModel: SpaceDriveViewModel, state: SpaceDriveUiState) {
    val context = LocalContext.current
    var onboardingComplete by rememberSaveable {
        mutableStateOf(
            context.getSharedPreferences("spacedrive_onboarding", Context.MODE_PRIVATE)
                .getBoolean("completed", false)
        )
    }
    var selected by rememberSaveable { mutableStateOf(Destination.ASSISTANT.name) }
    if (!onboardingComplete) {
        OnboardingScreen(
            onContinue = {
                context.getSharedPreferences("spacedrive_onboarding", Context.MODE_PRIVATE)
                    .edit().putBoolean("completed", true).apply()
                onboardingComplete = true
            }
        )
    } else {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            EmergencyStopBar(
                state = state,
                onStop = viewModel::activateEmergencyStop,
                onResume = viewModel::resumeOperations,
                onOpenSettings = { selected = Destination.SETTINGS.name }
            )
        },
        bottomBar = {
            NavigationBar(
                modifier = Modifier.fillMaxWidth().testTag("bottom-navigation-container"),
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp
            ) {
                listOf(
                    Destination.ASSISTANT,
                    Destination.TASKS,
                    Destination.TOOLS
                ).forEach { destination ->
                    NavigationBarItem(
                        modifier = Modifier.testTag(
                            "navigation-item-${destination.name.lowercase(Locale.ROOT)}"
                        ),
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
            Destination.ASSISTANT -> SpaceDriveDashboard(
                modifier = Modifier.padding(padding),
                state = state,
                onPlan = viewModel::planTask,
                onCancel = viewModel::cancelTaskPlanning,
                onOpenTasks = { selected = Destination.TASKS.name },
                onOpenTools = { selected = Destination.TOOLS.name },
                onOpenModels = { selected = Destination.MODELS.name },
                onOpenSettings = { selected = Destination.SETTINGS.name }
            )
            Destination.TOOLS -> ToolsScreen(
                Modifier.padding(padding),
                onOpenModels = { selected = Destination.MODELS.name },
                onOpenLive = { selected = Destination.LIVE.name },
                onOpenActivity = { selected = Destination.ACTIVITY.name },
                onOpenCode = { selected = Destination.CODE.name },
                onOpenSettings = { selected = Destination.SETTINGS.name }
            )
            Destination.TASKS -> TasksScreen(
                Modifier.padding(padding),
                state.tasks,
                onApprove = viewModel::approveAndExecute,
                onReject = viewModel::rejectStep,
                onRemove = viewModel::removeStep,
                onDelete = viewModel::deleteTask,
                onConfirmHandoff = viewModel::confirmHandoffOutcome,
                onResolveUncertain = viewModel::resolveUncertainStep,
                onPause = viewModel::pauseTask,
                onResume = viewModel::resumeTask
            )
            Destination.MODELS -> ModelsScreen(
                Modifier.padding(padding),
                state,
                onDownload = viewModel::downloadModel,
                onCancelDownload = viewModel::cancelDownload,
                onLoad = viewModel::loadModel,
                onUnload = viewModel::unloadModel,
                onBenchmark = viewModel::runBenchmark,
                onRemove = viewModel::removeModel,
                onImport = viewModel::importModel,
                onRefresh = viewModel::refreshDeviceProfile
            )
            Destination.LIVE -> LiveOperationsScreen(
                Modifier.padding(padding),
                state.tasks,
                emergencyStopActive = state.emergencyStopActive,
                onCancelLocalStep = viewModel::cancelLocalBackgroundStep,
                onExportAppDataBackup = viewModel::exportAppDataBackup,
                onRestoreAppDataBackup = viewModel::restoreAppDataBackup
            )
            Destination.ACTIVITY -> ActivityScreen(
                Modifier.padding(padding),
                state.tasks,
                state.notes,
                state.memories,
                state.auditEvents,
                onUpdateNote = viewModel::updateLocalNote,
                onDeleteNote = viewModel::deleteLocalNote,
                onAddMemory = viewModel::addMemory,
                onUpdateMemory = viewModel::updateMemory,
                onDeleteMemory = viewModel::deleteMemory
            )
            Destination.CODE -> CodingWorkspaceScreen(
                modifier = Modifier.padding(padding),
                state = state,
                onRun = viewModel::runApprovedCode,
                onCancel = viewModel::cancelCodeRun,
                onClearResult = viewModel::clearCodeRunResult,
                onBack = { selected = Destination.ASSISTANT.name },
                onOpenSettings = { selected = Destination.SETTINGS.name }
            )
            Destination.SETTINGS -> SettingsScreen(
                Modifier.padding(padding),
                state,
                onThemeChange = viewModel::setDarkTheme,
                onAiRoutingModeChange = viewModel::setAiRoutingMode,
                onCloudAiEnabledChange = viewModel::setCloudAiEnabled,
                onConnectCloud = viewModel::connectCloudDevice,
                onDisconnectCloud = viewModel::removeCloudAccessToken,
                onTestCloudConnection = viewModel::testCloudConnection,
                onClearHistory = viewModel::clearHistory,
                onCreateAccount = viewModel::createSupabaseAccount,
                onSignInAccount = viewModel::signInSupabaseAccount,
                onPasswordRecovery = viewModel::requestSupabasePasswordRecovery,
                onSignOutAccount = viewModel::signOutSupabaseAccount,
                onRefreshDevices = viewModel::refreshSupabaseDevices,
                onRevokeDevice = viewModel::revokeSupabaseDevice,
                onCreateSyncKey = viewModel::createSyncKeyRecovery,
                onUnlockSyncKey = viewModel::unlockSyncKeyRecovery,
                onSyncNow = viewModel::syncNow,
                onResolveSyncConflict = viewModel::resolveSyncConflict
            )
        }
    }
    }
}

@Composable
private fun OnboardingScreen(onContinue: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        BrandHeader()
        PageHeading(
            "WELCOME",
            "A considered assistant for everyday tasks",
            "SpaceDrive prepares clear plans for supported phone workflows. You stay in control of every meaningful action."
        )
        StatusPanel(
            "Local-first by default",
            "Task planning uses the model on this phone when it is ready. Cloud AI is optional, off by default and requires your explicit consent.",
            "PRIVACY"
        )
        InfoRow(
            "Review before action",
            "SpaceDrive shows each supported step and waits for your approval. Editing a plan invalidates the earlier approval."
        )
        InfoRow(
            "Supported boundaries",
            "SpaceDrive prepares approved Android handoffs, private notes, voice requests and visible camera capture. It does not silently tap through apps, send messages, place calls, make payments or enter credentials."
        )
        InfoRow(
            "Camera, microphone and files",
            "Camera access is requested only when you enable the visible camera. Microphone access is requested for on-device voice input or when you separately enable video audio. Video audio is off by default. Photos, videos and imported files stay in SpaceDrive's private app storage unless you export them."
        )
        InfoRow(
            "Network access",
            "Internet and network-state access are normal Android install-time permissions. Network access is used for the user-started model download and cloud planning only after you enable cloud AI."
        )
        Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
            Text("Continue to SpaceDrive")
        }
    }
}

@Composable
private fun AssistantScreen(
    modifier: Modifier,
    state: SpaceDriveUiState,
    onPlan: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenModels: () -> Unit
) {
    var request by rememberSaveable { mutableStateOf("") }

    val cloudSessionReady = state.cloudConfigured && state.cloudAiEnabled &&
        (state.aiRoutingMode == AiRoutingMode.CLOUD_ONLY ||
            (state.aiRoutingMode == AiRoutingMode.AUTOMATIC && !state.modelLoaded))

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        BrandHeader()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "A calmer way to get things done.",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                if (cloudSessionReady) "Cloud Session is active. AI runs remotely; downloading an on-device model is optional."
                else "Describe a task. SpaceDrive prefers on-device AI and uses cloud AI only when you enable it.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        StatusPanel(
            if (cloudSessionReady) "Cloud Session is ready"
            else if (state.modelLoaded) "Local AI is ready"
            else "Local model is optional",
            if (cloudSessionReady) "Requests run through the paired SpaceDrive cloud gateway. No local model download is required."
            else state.modelStatus,
            if (cloudSessionReady) "CLOUD SESSION READY"
            else if (state.modelLoaded) "ON-DEVICE MODEL READY" else "LOCAL MODEL OPTIONAL"
        )

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("New task", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = request,
                    onValueChange = { request = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 5,
                    shape = RoundedCornerShape(10.dp),
                    placeholder = { Text("Try: Open Android settings…") }
                )
                val canPlan = when (state.aiRoutingMode) {
                    AiRoutingMode.LOCAL_ONLY -> state.modelLoaded
                    AiRoutingMode.CLOUD_ONLY -> state.cloudConfigured && state.cloudAiEnabled
                    AiRoutingMode.AUTOMATIC -> state.modelLoaded || (state.cloudConfigured && state.cloudAiEnabled)
                }
                Button(
                    onClick = { onPlan(request); request = "" },
                    enabled = request.isNotBlank() && !state.planning && canPlan,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text(if (state.planning) "Preparing an AI plan…" else "Prepare task plan") }

                if (state.planning) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                        Text("Stop planning")
                    }
                }
                state.planningError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (!state.modelLoaded) {
                    OutlinedButton(onClick = onOpenModels, modifier = Modifier.fillMaxWidth()) {
                        Text("Set up optional local model")
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SmallMetric("Saved tasks", state.tasks.size.toString(), Modifier.weight(1f))
            SmallMetric("Control", "Assisted", Modifier.weight(1f))
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Eyebrow("CONTROL BOUNDARY")
            Text(
                "No action runs in the background. Review each exact step before approving it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TasksScreen(
    modifier: Modifier,
    tasks: List<TaskRecord>,
    onApprove: (String, String) -> Unit,
    onReject: (String, String) -> Unit,
    onRemove: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onConfirmHandoff: (String, String) -> Unit,
    onResolveUncertain: (String, String, Boolean) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        PageHeading("WORKSPACE", "Your tasks", "Review the proposed steps and approve only the ones you want.")
        if (tasks.isEmpty()) {
            EmptyState("No tasks yet", "Create a task in Assistant. Saved plans stay on this device.")
        } else {
            tasks.forEach { task ->
                TaskCard(
                    task,
                    onApprove,
                    onReject,
                    onRemove,
                    onDelete,
                    onConfirmHandoff,
                    onResolveUncertain,
                    onPause,
                    onResume
                )
            }
        }
    }
}

@Composable
private fun TaskCard(
    task: TaskRecord,
    onApprove: (String, String) -> Unit,
    onReject: (String, String) -> Unit,
    onRemove: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onConfirmHandoff: (String, String) -> Unit,
    onResolveUncertain: (String, String, Boolean) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit
) {
    var confirmStep by remember { mutableStateOf<PlanStep?>(null) }
    var confirmHandoff by remember { mutableStateOf<PlanStep?>(null) }
    var confirmUncertain by remember { mutableStateOf<PlanStep?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val canChangePendingSteps = TaskApprovalPolicy.canChangePendingSteps(task.plan.steps)

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(task.state.name.replace('_', ' '), style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("Revision " + task.planRevision, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(task.plan.summary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(task.request, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (TaskPausePolicy.canPause(task)) {
                OutlinedButton(
                    onClick = { onPause(task.id) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Pause queued local work")
                }
                Text(
                    "This pauses only approved local-note work that has not started. External-app handoffs cannot be paused or replayed.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (TaskPausePolicy.canResume(task)) {
                Button(
                    onClick = { onResume(task.id) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Resume approved local work")
                }
                Text(
                    "The original approval is retained. Resume re-queues only the same approved local-note steps; a restart returns unfinished approval to review.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            task.plan.steps.forEachIndexed { index, step ->
                Spacer(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline))
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        "STEP " + (index + 1) + " · " + step.capability.name.replace('_', ' '),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(step.target, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    if (step.capability == CapabilityId.SAVE_LOCAL_NOTE && step.status == StepStatus.APPROVED) {
                        Text(
                            "Approved local work is queued or running through Android WorkManager. It can continue while SpaceDrive is closed; failures return this step to review.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    Text(step.rationale, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    step.value?.let { value ->
                        Card(
                            shape = RoundedCornerShape(8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    operationValueLabel(step),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Text(PlanParser.displayValue(step), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (step.dependsOn.isNotEmpty()) {
                        val readiness = TaskDependencyPolicy.readiness(task.plan, step.id)
                        val dependencyLabels = step.dependsOn.mapNotNull { dependencyId ->
                            val dependencyIndex = task.plan.steps.indexOfFirst { it.id == dependencyId }
                            if (dependencyIndex < 0) null
                            else "Step " + (dependencyIndex + 1) + " (" +
                                task.plan.steps[dependencyIndex].status.name.replace('_', ' ') + ")"
                        }
                        Text(
                            "Depends on: " + dependencyLabels.joinToString(", "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        when (readiness) {
                            StepReadiness.READY -> Unit
                            StepReadiness.WAITING -> Text(
                                "Waiting for prerequisite steps to complete and be verified.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                            StepReadiness.BLOCKED -> Text(
                                "A prerequisite was rejected, failed, interrupted or only opened in another app. This step is blocked until the plan is reviewed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            StepReadiness.INVALID -> Text(
                                "This plan has an invalid dependency reference and must be rebuilt.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Text(
                        "Risk: " + step.risk.name + " · " + step.status.name.replace('_', ' '),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (step.status == StepStatus.FAILED || step.status == StepStatus.UNKNOWN)
                            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    step.resultMessage?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    if (step.status == StepStatus.AWAITING_APPROVAL) {
                        val readiness = TaskDependencyPolicy.readiness(task.plan, step.id)
                        if (!canChangePendingSteps) {
                            Text(
                                "Resolve the active, attempted or external handoff step before approving, rejecting or editing another step.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (CapabilityRegistry.require(step.capability).requiresCapabilityConfirmation) confirmStep = step
                                    else onApprove(task.id, step.id)
                                },
                                enabled = readiness == StepReadiness.READY &&
                                    canChangePendingSteps &&
                                    task.state.name in setOf("NEEDS_REVIEW", "APPROVED"),
                                modifier = Modifier.weight(1f)
                            ) { Text(approvalLabel(step)) }
                            OutlinedButton(
                                onClick = { onReject(task.id, step.id) },
                                enabled = canChangePendingSteps &&
                                    task.state.name in setOf("NEEDS_REVIEW", "APPROVED")
                            ) {
                                Text("Reject")
                            }
                        }
                        if (task.plan.steps.size > 1 && task.state.name == "NEEDS_REVIEW") {
                            val canRemove = TaskDependencyPolicy.canRemoveStep(task.plan, step.id)
                            TextButton(
                                onClick = { onRemove(task.id, step.id) },
                                enabled = canRemove
                            ) {
                                Text("Remove this step and review again")
                            }
                            if (!canRemove) {
                                Text(
                                    "Other steps depend on this prerequisite. Remove dependent steps first.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else if (step.status == StepStatus.HANDOFF_OPENED) {
                        Text(
                            "SpaceDrive opened the target app, but cannot verify what happened inside it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { confirmHandoff = step }) {
                            Text("Review and confirm outcome")
                        }
                    } else if (step.status == StepStatus.UNKNOWN) {
                        Text(
                            "SpaceDrive stopped before recording the outcome. It will not repeat this action. Check the target app before resolving it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        TextButton(onClick = { confirmUncertain = step }) {
                            Text("Resolve interrupted action")
                        }
                    } else if (step.status == StepStatus.APPROVED && task.state.name == "PAUSED") {
                        Text(
                            "Approved but not started. This local operation is paused and will run only after you resume.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    } else if (step.status == StepStatus.APPROVED || step.status == StepStatus.ATTEMPTED) {
                        Text(
                            "Approved or attempted. SpaceDrive will not repeat this step automatically after an interruption.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            if (task.state.name == "UNCERTAIN") {
                Text(
                    "The app stopped while this task was in progress. Check the external app before creating a new request.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (task.plan.limitations.isNotEmpty()) {
                Text(
                    "Limitations: " + task.plan.limitations.joinToString("; "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (task.state.name in setOf("NEEDS_REVIEW", "COMPLETED", "REJECTED", "FAILED", "CANCELLED")) {
                TextButton(onClick = { confirmDelete = true }) {
                    Text("Delete this task")
                }
            }
        }
    }

    confirmStep?.let { step ->
        AlertDialog(
            onDismissRequest = { confirmStep = null },
            title = { Text(confirmationTitle(step)) },
            text = { Text(confirmationBody(step)) },
            confirmButton = {
                Button(onClick = { confirmStep = null; onApprove(task.id, step.id) }) {
                    Text(confirmationAction(step))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmStep = null }) { Text("Cancel") }
            }
        )
    }

    confirmUncertain?.let { step ->
        AlertDialog(
            onDismissRequest = { confirmUncertain = null },
            title = { Text("Resolve interrupted action") },
            text = {
                Text(
                    "Check the target app or device first. SpaceDrive cannot inspect it or determine whether the action happened. Your choice is saved in the task history. Neither choice will replay the action. If it did not complete, create a new task and review a fresh plan rather than retrying this step."
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmUncertain = null
                    onResolveUncertain(task.id, step.id, true)
                }) { Text("I confirmed it completed") }
            },
            dismissButton = {
                Column {
                    TextButton(onClick = {
                        confirmUncertain = null
                        onResolveUncertain(task.id, step.id, false)
                    }) { Text("I confirmed it did not complete") }
                    TextButton(onClick = { confirmUncertain = null }) { Text("Cancel") }
                }
            }
        )
    }

    confirmHandoff?.let { step ->
        AlertDialog(
            onDismissRequest = { confirmHandoff = null },
            title = { Text("Confirm handoff outcome?") },
            text = {
                Text(
                    "Only confirm after you have checked the target app and verified this step's intended result. SpaceDrive cannot inspect or independently verify the external app. Your confirmation is recorded in local task history and may unlock dependent steps."
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmHandoff = null
                    onConfirmHandoff(task.id, step.id)
                }) { Text("I verified the outcome") }
            },
            dismissButton = {
                TextButton(onClick = { confirmHandoff = null }) { Text("Not yet") }
            }
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this task?") },
            text = {
                Text("This permanently deletes task requests, plans, notes and activity history from this phone. Explicit saved memories and the installed model are kept; delete those separately in Activity or Models.")
            },
            confirmButton = {
                Button(onClick = {
                    confirmDelete = false
                    onDelete(task.id)
                }) {
                    Text("Delete task")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Keep task") }
            }
        )
    }
}

@Composable
private fun ModelsScreen(
    modifier: Modifier,
    state: SpaceDriveUiState,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onBenchmark: () -> Unit,
    onRemove: () -> Unit,
    onImport: (Uri) -> Unit,
    onRefresh: () -> Unit
) {
    var confirmDownload by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { selectedUri -> selectedUri?.let(onImport) }
    )
    val context = LocalContext.current

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        PageHeading(
            "ON-DEVICE INTELLIGENCE",
            "Model library",
            "SpaceDrive uses a model stored on this phone. The model is never bundled into the APK."
        )
        StatusPanel(
            "Qwen3 0.6B · dynamic INT4",
            "328 MiB model artifact · Apache 2.0 · LiteRT-LM 0.19.0 · CPU backend",
            if (state.modelLoaded) "LOADED IN MEMORY" else if (state.modelInstalled) "INSTALLED" else "NOT INSTALLED"
        )
        Text(state.modelStatus, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (state.modelBusy || state.downloadId != null) {
            LinearProgressIndicator(
                progress = { state.downloadProgress.coerceIn(0, 100) / 100f },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                if (state.downloadId != null) state.downloadProgress.toString() + "% downloaded" else "Working…",
                style = MaterialTheme.typography.labelSmall
            )
        }

        if (!state.modelInstalled && state.downloadId == null) {
            Button(
                onClick = { confirmDownload = true },
                enabled = !state.modelBusy && state.localModelInstallEligible,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Download local model · ~343 MB") }
            OutlinedButton(
                onClick = { modelPicker.launch(arrayOf("*/*")) },
                enabled = !state.modelBusy && state.localModelInstallEligible,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Import existing model · no data download") }
            if (!state.localModelInstallEligible || !state.localModelLoadEligible) {
                StatusPanel(
                    "Adaptive local runtime",
                    listOfNotNull(
                        state.localModelEligibilityReason.takeIf { !state.localModelLoadEligible },
                        state.localModelAcquisitionBlockReason.takeIf {
                            !state.localModelInstallEligible && it.isNotBlank() &&
                                it != state.localModelEligibilityReason
                        }
                    ).joinToString(" ") +
                        " Memory, thermal and storage conditions may change, so refresh diagnostics after closing apps, freeing storage or allowing the phone to cool. An unsupported runtime ABI or insufficient total physical RAM cannot be fixed by refreshing. Qwen3 will not load until a fresh check passes.",
                    "LIGHTWEIGHT MODE NOW"
                )
            }
            Text(
                "Select an existing Qwen3 .litertlm file from Downloads or shared storage. " +
                    "SpaceDrive verifies its SHA-256 and copies it into private storage.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (state.downloadId != null) {
            OutlinedButton(onClick = onCancelDownload, modifier = Modifier.fillMaxWidth()) {
                Text("Cancel download")
            }
        }
        if (state.modelInstalled && !state.modelLoaded) {
            Button(
                onClick = onLoad,
                enabled = !state.modelBusy && state.localModelLoadEligible,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Verify and load full model")
            }
            if (!state.localModelLoadEligible) {
                Text(
                    state.localModelEligibilityReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (state.modelLoaded) {
            Button(onClick = onBenchmark, enabled = !state.modelBusy, modifier = Modifier.fillMaxWidth()) {
                Text("Benchmark on this device")
            }
            OutlinedButton(onClick = onUnload, enabled = !state.modelBusy, modifier = Modifier.fillMaxWidth()) {
                Text("Unload model and release memory")
            }
        }
        if (state.modelInstalled) {
            TextButton(onClick = { confirmRemove = true }, enabled = !state.modelBusy) {
                Text("Remove model from this device")
            }
        }

        state.benchmarkReport?.let {
            StatusPanel("Latest device benchmark", it, "MEASURED ON THIS DEVICE")
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Eyebrow("DEVICE PROFILE")
            Text(state.deviceReport, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(
                        ClipData.newPlainText("SpaceDrive device diagnostics", state.deviceReport)
                    )
                },
                enabled = state.deviceReport.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Copy device diagnostics")
            }
            OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) {
                Text("Refresh device diagnostics")
            }
        }
        Text(
            "SpaceDrive separates hardware support from current load readiness. CPU ABI and total physical RAM determine whether this model is an installation candidate; live available RAM, Android low-memory state, storage and thermal status determine whether it can load now. " +
                "This build uses CPU inference only; GPU/NPU acceleration is not assumed. App heap class and MemFusion are not physical inference RAM. " +
                "When no context fits now, deterministic lightweight workflows remain available and cloud generation requires separate explicit consent.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (confirmDownload) {
        AlertDialog(
            onDismissRequest = { confirmDownload = false },
            title = { Text("Download a ~343 MB model?") },
            text = {
                Text("SpaceDrive uses mobile data when Wi-Fi is unavailable. It verifies the published SHA-256 checksum before the model can be loaded.")
            },
            confirmButton = {
                Button(onClick = { confirmDownload = false; onDownload() }) { Text("Download model") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDownload = false }) { Text("Not now") }
            }
        )
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove local model?") },
            text = { Text("The model file will be deleted from this device. Your saved task history will remain.") },
            confirmButton = {
                Button(onClick = { confirmRemove = false; onRemove() }) { Text("Remove model") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ActivityScreen(
    modifier: Modifier,
    tasks: List<TaskRecord>,
    notes: List<PrivateNote>,
    memories: List<PrivateMemory>,
    auditEvents: List<AuditEvent>,
    onUpdateNote: (String, String) -> Unit,
    onDeleteNote: (String) -> Unit,
    onAddMemory: (String, MemoryCategory, String) -> Unit,
    onUpdateMemory: (String, String, MemoryCategory, String) -> Unit,
    onDeleteMemory: (String) -> Unit
) {
    var memoryQuery by rememberSaveable { mutableStateOf("") }
    var editingNoteId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingNoteText by rememberSaveable { mutableStateOf("") }
    var notePendingDelete by remember { mutableStateOf<PrivateNote?>(null) }
    var showMemoryEditor by rememberSaveable { mutableStateOf(false) }
    var memoryEditorId by rememberSaveable { mutableStateOf<String?>(null) }
    var memoryEditorTitle by rememberSaveable { mutableStateOf("") }
    var memoryEditorCategory by rememberSaveable { mutableStateOf(MemoryCategory.PREFERENCE.name) }
    var memoryEditorContent by rememberSaveable { mutableStateOf("") }
    var memoryPendingDelete by remember { mutableStateOf<PrivateMemory?>(null) }
    val query = memoryQuery.trim()
    val visibleTasks = tasks.filter {
        query.isBlank() || it.request.contains(query, ignoreCase = true) ||
            it.plan.summary.contains(query, ignoreCase = true) ||
            it.state.name.contains(query, ignoreCase = true)
    }
    val visibleNotes = notes.filter {
        query.isBlank() || it.text.contains(query, ignoreCase = true)
    }
    val visibleMemories = memories.filter {
        query.isBlank() ||
            it.title.contains(query, ignoreCase = true) ||
            it.content.contains(query, ignoreCase = true) ||
            it.category.label.contains(query, ignoreCase = true)
    }
    val visibleEvents = auditEvents.filter {
        query.isBlank() || it.eventType.contains(query, ignoreCase = true) ||
            it.details.contains(query, ignoreCase = true)
    }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        PageHeading(
            "LOCAL RECORD",
            "Activity",
            "Task history, private notes and user-managed memories are encrypted on this device. External-app handoffs remain unverified until you confirm the outcome."
        )
        OutlinedTextField(
            value = memoryQuery,
            onValueChange = { memoryQuery = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Search private memory and activity") },
            placeholder = { Text("Search notes, task requests or history") }
        )
        Text(
            "Search stays on this device. Relevant notes and completed task context may inform local planning; private memory is never added to cloud AI requests.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Eyebrow("SAVED MEMORY")
        Text(
            "Keep preferences, project context and instructions that SpaceDrive may retrieve for relevant local planning. Memory is encrypted on this device and included in encrypted sync when your account sync is enabled.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton(
            onClick = {
                memoryEditorId = null
                memoryEditorTitle = ""
                memoryEditorContent = ""
                memoryEditorCategory = MemoryCategory.PREFERENCE.name
                showMemoryEditor = true
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Add a saved memory") }
        if (showMemoryEditor) {
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text(
                        if (memoryEditorId == null) "New saved memory" else "Edit saved memory",
                        style = MaterialTheme.typography.titleSmall
                    )
                    OutlinedTextField(
                        value = memoryEditorTitle,
                        onValueChange = { memoryEditorTitle = it.take(100) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Title") },
                        placeholder = { Text("e.g. Preferred coding language") }
                    )
                    Text("Category", style = MaterialTheme.typography.labelMedium)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MemoryCategory.values().toList().chunked(2).forEach { rowCategories ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                rowCategories.forEach { category ->
                                    FilterChip(
                                        selected = memoryEditorCategory == category.name,
                                        onClick = { memoryEditorCategory = category.name },
                                        label = { Text(category.label) }
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = memoryEditorContent,
                        onValueChange = { memoryEditorContent = it.take(2_000) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 7,
                        label = { Text("Memory content") },
                        placeholder = { Text("Write only information you want SpaceDrive to remember.") }
                    )
                    Text(
                        memoryEditorContent.length.toString() + " / 2,000 characters",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val category = runCatching {
                                    MemoryCategory.valueOf(memoryEditorCategory)
                                }.getOrDefault(MemoryCategory.PREFERENCE)
                                val id = memoryEditorId
                                if (id == null) {
                                    onAddMemory(memoryEditorTitle, category, memoryEditorContent)
                                } else {
                                    onUpdateMemory(id, memoryEditorTitle, category, memoryEditorContent)
                                }
                                showMemoryEditor = false
                                memoryEditorId = null
                                memoryEditorTitle = ""
                                memoryEditorContent = ""
                            },
                            enabled = memoryEditorTitle.isNotBlank() &&
                                memoryEditorContent.isNotBlank() &&
                                memoryEditorTitle.length <= 100 &&
                                memoryEditorContent.length <= 2_000
                        ) { Text("Save memory") }
                        TextButton(onClick = {
                            showMemoryEditor = false
                            memoryEditorId = null
                            memoryEditorTitle = ""
                            memoryEditorContent = ""
                        }) { Text("Cancel") }
                    }
                }
            }
        }
        if (visibleMemories.isNotEmpty()) {
            visibleMemories.forEach { memory ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            memory.category.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(memory.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(memory.content, style = MaterialTheme.typography.bodyMedium)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Updated " + formatDate(memory.updatedAt),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = {
                                memoryEditorId = memory.id
                                memoryEditorTitle = memory.title
                                memoryEditorContent = memory.content
                                memoryEditorCategory = memory.category.name
                                showMemoryEditor = true
                            }) { Text("Edit") }
                            TextButton(onClick = { memoryPendingDelete = memory }) { Text("Delete") }
                        }
                    }
                }
            }
        }
        if (visibleTasks.isEmpty() && visibleNotes.isEmpty() && visibleMemories.isEmpty() && visibleEvents.isEmpty()) {
            EmptyState(
                if (query.isBlank()) "No activity yet" else "No matching local memory",
                if (query.isBlank()) "Saved tasks, security events, private notes and explicit memories will appear here."
                else "Try another search term. Nothing was sent to a cloud service."
            )
        }
        if (visibleTasks.isNotEmpty()) {
            Eyebrow("TASK HISTORY")
            visibleTasks.forEach { task ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(task.state.name.replace('_', ' '), color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Text(task.plan.summary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(task.request, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        task.plan.steps.forEach { step ->
                            Text(
                                step.capability.name + " · " + step.status.name +
                                    (step.resultMessage?.let { " · " + it } ?: ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        if (visibleEvents.isNotEmpty()) {
            Eyebrow("SECURITY & PERMISSION HISTORY")
            visibleEvents.forEach { event ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            event.eventType.replace('_', ' '),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(event.details, style = MaterialTheme.typography.bodySmall)
                        Text(
                            formatDate(event.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        if (visibleNotes.isNotEmpty()) {
            Eyebrow("PRIVATE NOTES")
            visibleNotes.forEach { note ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (editingNoteId == note.id) {
                            OutlinedTextField(
                                value = editingNoteText,
                                onValueChange = { editingNoteText = it },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 3,
                                maxLines = 8,
                                label = { Text("Edit private note") }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        onUpdateNote(note.id, editingNoteText)
                                        editingNoteId = null
                                        editingNoteText = ""
                                    },
                                    enabled = editingNoteText.isNotBlank() && editingNoteText.length <= 4_000
                                ) { Text("Save") }
                                TextButton(onClick = {
                                    editingNoteId = null
                                    editingNoteText = ""
                                }) { Text("Cancel") }
                            }
                        } else {
                            Text(note.text, style = MaterialTheme.typography.bodyMedium)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    formatDate(note.createdAt),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(onClick = {
                                    editingNoteId = note.id
                                    editingNoteText = note.text
                                }) { Text("Edit") }
                                TextButton(onClick = { notePendingDelete = note }) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }
        if (memoryPendingDelete != null) {
            AlertDialog(
                onDismissRequest = { memoryPendingDelete = null },
                title = { Text("Delete saved memory?") },
                text = {
                    Text("This removes the encrypted memory from this device and records a deletion tombstone for encrypted sync across your devices.")
                },
                confirmButton = {
                    Button(onClick = {
                        memoryPendingDelete?.let { onDeleteMemory(it.id) }
                        memoryPendingDelete = null
                    }) { Text("Delete memory") }
                },
                dismissButton = {
                    TextButton(onClick = { memoryPendingDelete = null }) { Text("Cancel") }
                }
            )
        }
        if (notePendingDelete != null) {
            AlertDialog(
                onDismissRequest = { notePendingDelete = null },
                title = { Text("Delete private note?") },
                text = { Text("This removes the note from this device and records a deletion tombstone for encrypted sync. This cannot be undone here.") },
                confirmButton = {
                    Button(onClick = {
                        notePendingDelete?.let { onDeleteNote(it.id) }
                        notePendingDelete = null
                    }) { Text("Delete note") }
                },
                dismissButton = {
                    TextButton(onClick = { notePendingDelete = null }) { Text("Cancel") }
                }
            )
        }
    }
}

@Composable
private fun SettingsScreen(
    modifier: Modifier,
    state: SpaceDriveUiState,
    onThemeChange: (Boolean) -> Unit,
    onAiRoutingModeChange: (AiRoutingMode) -> Unit,
    onCloudAiEnabledChange: (Boolean) -> Unit,
    onConnectCloud: (String) -> Unit,
    onDisconnectCloud: () -> Unit,
    onTestCloudConnection: () -> Unit,
    onClearHistory: () -> Unit,
    onCreateAccount: (String, String) -> Unit,
    onSignInAccount: (String, String) -> Unit,
    onPasswordRecovery: (String) -> Unit,
    onSignOutAccount: () -> Unit,
    onRefreshDevices: () -> Unit,
    onRevokeDevice: (String) -> Unit,
    onCreateSyncKey: (String) -> Unit,
    onUnlockSyncKey: (String) -> Unit,
    onSyncNow: () -> Unit,
    onResolveSyncConflict: (String, Boolean) -> Unit
) {
    val context = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }
    var showPermissions by remember { mutableStateOf(false) }
    var pairingCode by rememberSaveable { mutableStateOf("") }
    var accountEmail by rememberSaveable { mutableStateOf("") }
    var accountPassword by remember { mutableStateOf("") }
    var syncRecoveryPassphrase by remember { mutableStateOf("") }
    LaunchedEffect(state.accountEmail) {
        if (!state.accountEmail.isNullOrBlank()) accountEmail = state.accountEmail
    }
    LaunchedEffect(state.accountUserId, state.syncKeyEnvelopeExists, state.syncKeyUnlocked) {
        syncRecoveryPassphrase = ""
    }
    LaunchedEffect(state.cloudTokenSaved) {
        if (state.cloudTokenSaved) pairingCode = ""
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        PageHeading(
            "PREFERENCES",
            "Settings and privacy",
            "Choose where AI processing happens. Local processing stays on this phone."
        )

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Dark appearance", fontWeight = FontWeight.SemiBold)
                Text("Remember this choice on this device.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = state.darkTheme, onCheckedChange = onThemeChange)
        }

        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Eyebrow("SPACEDRIVE ACCOUNT")
                Text(
                    "Use one account to register and manage your trusted Android devices.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (state.accountUserId != null) {
                    Text(state.accountEmail.orEmpty(), fontWeight = FontWeight.SemiBold)
                    Text(
                        state.accountStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRefreshDevices,
                            enabled = !state.accountBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Refresh devices") }
                        Button(
                            onClick = onSignOutAccount,
                            enabled = !state.accountBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Sign out") }
                    }
                    Card(
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Eyebrow("ENCRYPTED SYNC KEY")
                            Text(
                                if (state.syncKeyEnvelopeExists) {
                                    "Your sync key is wrapped with a recovery passphrase. Use the same passphrase when setting up another device."
                                } else {
                                    "Create a recovery passphrase to protect the key used for future cross-device synchronization."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!state.syncKeyUnlocked) {
                                OutlinedTextField(
                                    value = syncRecoveryPassphrase,
                                    onValueChange = { syncRecoveryPassphrase = it.take(128) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    label = {
                                        Text(
                                            if (state.syncKeyEnvelopeExists) "Recovery passphrase"
                                            else "Create recovery passphrase · 12+ characters"
                                        )
                                    },
                                    visualTransformation = PasswordVisualTransformation(),
                                    enabled = !state.accountBusy
                                )
                                Button(
                                    onClick = {
                                        val passphrase = syncRecoveryPassphrase
                                        syncRecoveryPassphrase = ""
                                        if (state.syncKeyEnvelopeExists) onUnlockSyncKey(passphrase)
                                        else onCreateSyncKey(passphrase)
                                    },
                                    enabled = !state.accountBusy &&
                                        syncRecoveryPassphrase.length >= 12,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (state.syncKeyEnvelopeExists) "Unlock sync key" else "Create encrypted sync key")
                                }
                            } else {
                                Text(
                                    "Sync key unlocked on this device.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(
                                state.syncKeyStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "SpaceDrive never uploads this passphrase or the unwrapped key. Save the passphrase somewhere secure; it cannot be reset by SpaceDrive.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (state.syncKeyUnlocked) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onSyncNow,
                                enabled = !state.syncBusy && !state.accountBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (state.syncBusy) "Synchronizing…" else "Sync now")
                            }
                            if (state.syncBusy) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Text(
                                state.syncStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.pendingSyncConflicts > 0) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (state.pendingSyncConflicts > 0) {
                                Text(
                                    "Some records changed on more than one device. Both encrypted versions are preserved. Choose which version to keep for each record.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                                state.syncConflicts.forEach { conflict ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Column(
                                            Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                conflict.entityType.uppercase() + " · " + conflict.entityId.take(8),
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                "Local expected version " + conflict.expectedVersion +
                                                    "; server version " + conflict.actualVersion,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedButton(
                                                    onClick = { onResolveSyncConflict(conflict.id, true) },
                                                    enabled = !state.syncBusy,
                                                    modifier = Modifier.weight(1f)
                                                ) { Text("Keep this device") }
                                                Button(
                                                    onClick = { onResolveSyncConflict(conflict.id, false) },
                                                    enabled = !state.syncBusy,
                                                    modifier = Modifier.weight(1f)
                                                ) { Text("Use remote") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (state.accountDeviceId == null) {
                        Text(
                            "This account is signed in, but this phone is not registered. Cloud sync remains unavailable.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (state.accountDevices.isNotEmpty()) {
                        Eyebrow("REGISTERED DEVICES")
                        state.accountDevices.forEach { device ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(device.displayName, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (device.revokedAt != null) "Revoked"
                                        else if (device.id == state.accountDeviceId) "This device · active"
                                        else "Active · " + device.platform,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (device.revokedAt == null) {
                                    TextButton(
                                        onClick = { onRevokeDevice(device.id) },
                                        enabled = !state.accountBusy
                                    ) { Text("Revoke") }
                                }
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = accountEmail,
                        onValueChange = { accountEmail = it.take(254) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Email address") },
                        enabled = state.accountConfigured && !state.accountBusy
                    )
                    OutlinedTextField(
                        value = accountPassword,
                        onValueChange = { accountPassword = it.take(128) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Password · at least 8 characters") },
                        visualTransformation = PasswordVisualTransformation(),
                        enabled = state.accountConfigured && !state.accountBusy
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                onCreateAccount(accountEmail.trim(), accountPassword)
                                accountPassword = ""
                            },
                            enabled = state.accountConfigured && !state.accountBusy &&
                                accountEmail.isNotBlank() && accountPassword.length >= 8,
                            modifier = Modifier.weight(1f)
                        ) { Text("Create account") }
                        Button(
                            onClick = {
                                onSignInAccount(accountEmail.trim(), accountPassword)
                                accountPassword = ""
                            },
                            enabled = state.accountConfigured && !state.accountBusy &&
                                accountEmail.isNotBlank() && accountPassword.length >= 8,
                            modifier = Modifier.weight(1f)
                        ) { Text("Sign in") }
                    }
                    TextButton(
                        onClick = { onPasswordRecovery(accountEmail.trim()) },
                        enabled = state.accountConfigured && !state.accountBusy && accountEmail.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Forgot password? Send recovery email")
                    }
                    Text(
                        state.accountStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.accountConfigured) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error
                    )
                }
            }
        }


        DefaultAssistantRolePanel()

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Eyebrow("AI ROUTING")
            Text("Choose how SpaceDrive selects its AI engine.", style = MaterialTheme.typography.bodyMedium)
            FilterChip(
                selected = state.aiRoutingMode == AiRoutingMode.AUTOMATIC,
                onClick = { onAiRoutingModeChange(AiRoutingMode.AUTOMATIC) },
                label = { Text("Automatic · local first") }
            )
            FilterChip(
                selected = state.aiRoutingMode == AiRoutingMode.LOCAL_ONLY,
                onClick = { onAiRoutingModeChange(AiRoutingMode.LOCAL_ONLY) },
                label = { Text("Local only · offline capable") }
            )
            FilterChip(
                selected = state.aiRoutingMode == AiRoutingMode.CLOUD_ONLY,
                onClick = { onAiRoutingModeChange(AiRoutingMode.CLOUD_ONLY) },
                label = { Text("Cloud Session · internet required") }
            )
            Text(
                when (state.aiRoutingMode) {
                    AiRoutingMode.AUTOMATIC -> "Automatic tries the on-device model first. Cloud fallback is used only when you enable it below."
                    AiRoutingMode.LOCAL_ONLY -> "Only the model installed on this phone is used. No task request is sent to cloud AI."
                    AiRoutingMode.CLOUD_ONLY -> "Cloud Session sends task requests to SpaceDrive's secure gateway and works without a model installed on this phone. Cloud permission must be enabled."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Allow Cloud AI", fontWeight = FontWeight.SemiBold)
                        Text(
                            "When enabled, task text may be sent over HTTPS to SpaceDrive cloud AI. Cloud Session works without downloading a local model. Consent expires after 30 days and can be revoked at any time.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.cloudAiEnabled,
                        onCheckedChange = onCloudAiEnabledChange,
                        enabled = state.cloudConfigured
                    )
                }
                Text(
                    state.cloudStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.cloudConfigured) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onTestCloudConnection,
                    enabled = !state.cloudConnectionTesting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (state.cloudConnectionTesting) "Testing cloud connection…" else "Test cloud connection")
                }
                Text(
                    state.cloudConnectionStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (state.cloudTokenSaved) {
                    Text(
                        "This phone is paired. Access tokens expire quickly and refresh credentials rotate automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onDisconnectCloud,
                        enabled = !state.cloudConnecting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.cloudConnecting) "Revoking session…" else "Disconnect and revoke this device")
                    }
                } else {
                    Text(
                        "Connect this phone using a one-time pairing code generated from your trusted setup terminal. The code can be used once and expires after 15 minutes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = pairingCode,
                        onValueChange = { pairingCode = it.take(128) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("One-time device pairing code") },
                        placeholder = { Text("Paste your pairing code") },
                        visualTransformation = PasswordVisualTransformation()
                    )
                    Text(
                        PairingCodeRules.validationMessage(pairingCode)
                            ?: "Enter the full 32-character code. The code is one-use and expires after 15 minutes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (PairingCodeRules.isValid(pairingCode)) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { onConnectCloud(pairingCode) },
                        enabled = PairingCodeRules.isValid(pairingCode) && !state.cloudConnecting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.cloudConnecting) "Pairing device…" else "Connect this device securely")
                    }
                }
                Text(
                    "Device credentials are encrypted with Android Keystore. Task text is sent only when cloud routing is enabled and selected; private notes, task history, screen contents and credentials are never sent.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        InfoRow(
            "Network",
            "Internet is used for model downloads and, only when enabled, cloud AI task planning. Local inference works without a connection."
        )
        InfoRow(
            "Network permissions",
            "Internet access downloads the selected model and is used for cloud AI only after you enable it. Network-state access lets SpaceDrive detect a validated connection. Android grants both as normal install-time permissions."
        )
        InfoRow(
            "Sensitive permissions",
            "Camera and microphone are requested only when you start those features. Microphone audio for video is off by default. No AccessibilityService, phone-call, contacts, calendar, SMS, notification-reading or screen-capture permission is requested. Email, calendar, alarm and Maps actions open official apps for your review."
        )
        InfoRow(
            "Supported actions",
            "Open Android Settings, prepare the dialer without calling, open HTTPS links, save private notes, enter voice requests and capture photos or videos while the camera screen is visible."
        )
        InfoRow(
            "App data",
            "Task requests, plans, notes, settings and device credentials are encrypted with Android Keystore AES-GCM. Photos, videos, diagnostics and imported files are kept in app-private storage; they are not included in the encrypted Room database."
        )
        OutlinedButton(onClick = { showPermissions = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Review permissions")
        }
        OutlinedButton(
            onClick = {
                val intent = Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + context.packageName)
                )
                context.startActivity(intent)
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Open Android app settings") }
        OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Clear task and note history")
        }
        Text(
            "Version 0.4.2 · SpaceDrive for Android",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (showPermissions) {
        val internetGranted = context.packageManager.checkPermission(
            android.Manifest.permission.INTERNET, context.packageName
        ) == PackageManager.PERMISSION_GRANTED
        val networkStateGranted = context.packageManager.checkPermission(
            android.Manifest.permission.ACCESS_NETWORK_STATE, context.packageName
        ) == PackageManager.PERMISSION_GRANTED
        val cameraGranted = context.checkSelfPermission(
            android.Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val microphoneGranted = context.checkSelfPermission(
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        AlertDialog(
            onDismissRequest = { showPermissions = false },
            title = { Text("Permission centre") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Network permissions are normal install-time permissions. Camera and microphone are dangerous runtime permissions and are requested only when you start the related feature.")
                    PermissionStatusCard(
                        "Internet", internetGranted,
                        "Downloads the local model after you start a download, and sends task text to cloud AI only after you enable cloud processing.",
                        "Android does not provide an individual runtime revoke switch for this normal permission. Restrict network use from Android app settings where your device supports it, or uninstall SpaceDrive."
                    )
                    PermissionStatusCard(
                        "Network state", networkStateGranted,
                        "Checks whether the current connection has validated internet access so SpaceDrive can report offline status accurately.",
                        "This is also a normal install-time permission. Use Android app settings to review available network controls."
                    )
                    PermissionStatusCard(
                        "Camera", cameraGranted,
                        "Enables the visible CameraX preview and user-started photo/video capture in Live Operations.",
                        "You can revoke camera access from Android Settings → Apps → SpaceDrive → Permissions. The camera remains off until you tap Enable camera."
                    )
                    PermissionStatusCard(
                        "Microphone", microphoneGranted,
                        "Used only after you request on-device voice input or separately enable audio for video recording. Video audio is off by default.",
                        "You can revoke microphone access from Android Settings → Apps → SpaceDrive → Permissions. Without it, typed requests and silent video remain available."
                    )
                    Text("SpaceDrive does not request contacts, SMS, phone-call, notification-reading, AccessibilityService or screen-capture permissions. File import/export uses Android's document picker and does not require broad storage access.")
                }
            },
            confirmButton = {
                TextButton(onClick = { showPermissions = false }) { Text("Done") }
            }
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear local history?") },
            text = {
                Text("Saved tasks, private notes and local activity history will be deleted. Explicit saved memories, your account, installed model and appearance setting will remain. Delete saved memories separately in Activity.")
            },
            confirmButton = {
                Button(onClick = { confirmClear = false; onClearHistory() }) { Text("Clear history") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            }
        )
    }
}


@Composable
private fun DefaultAssistantRolePanel() {
    val context = LocalContext.current
    val roleManager = remember(context) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            context.getSystemService(RoleManager::class.java)
        } else {
            null
        }
    }
    var roleHeld by remember {
        mutableStateOf(roleManager?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true)
    }
    var resultMessage by remember { mutableStateOf("") }
    val roleRequestLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        roleHeld = roleManager?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        resultMessage = if (roleHeld) {
            "SpaceDrive is now selected as your default assistant. Use your device's assistant gesture where supported."
        } else {
            "The default assistant was not changed. SpaceDrive remains available from its app icon and Quick Settings tile."
        }
    }

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Eyebrow("ANDROID SYSTEM ASSISTANT")
            Text(
                "Summon SpaceDrive from your device's assistant gesture",
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "On Android 10 or later, you can ask Android to make SpaceDrive your default assistant. Android shows its own confirmation screen; this does not change the setting without your approval.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "System invocation opens a visible SpaceDrive session. It does not activate a hotword, listen in the background or read the screen. To speak, open SpaceDrive and tap Speak yourself.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            when {
                android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q -> {
                    Text(
                        "This system-assistant option requires Android 10 or later. The app icon and Quick Settings tile remain available.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                roleManager == null || !roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT) -> {
                    Text(
                        "This device does not expose the Android assistant role. Use the app icon or add the SpaceDrive Quick Settings tile.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                roleHeld -> {
                    Text(
                        "SpaceDrive is the current default assistant on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                else -> {
                    Button(
                        onClick = {
                            roleRequestLauncher.launch(
                                roleManager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Request default assistant role")
                    }
                }
            }
            if (resultMessage.isNotBlank()) {
                Text(
                    resultMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ToolsScreen(
    modifier: Modifier,
    onOpenModels: () -> Unit,
    onOpenLive: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenCode: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        PageHeading(
            "SECONDARY CAPABILITIES",
            "Tools and device",
            "SpaceDrive is the assistant. These panels configure the tools and capabilities it can use. They do not run actions on their own."
        )
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Eyebrow("ON-DEVICE INTELLIGENCE")
                Text("Local model library", fontWeight = FontWeight.SemiBold)
                Text(
                    "Install, import, load or benchmark the model available on this phone. The lightweight offline planner remains available where supported.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = onOpenModels, modifier = Modifier.fillMaxWidth()) {
                    Text("Manage local models")
                }
            }
        }
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Eyebrow("PHONE CAPABILITIES")
                Text("Camera, files and operations", fontWeight = FontWeight.SemiBold)
                Text(
                    "Visible camera capture, private files, diagnostics and approved local background work.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = onOpenLive, modifier = Modifier.fillMaxWidth()) {
                    Text("Open device operations")
                }
            }
        }
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Eyebrow("PRIVATE CONTEXT")
                Text("Memory and activity", fontWeight = FontWeight.SemiBold)
                Text(
                    "Review saved memories, private notes, task history and security events. This information remains local unless you explicitly enable encrypted sync.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = onOpenActivity, modifier = Modifier.fillMaxWidth()) {
                    Text("Open memory and activity")
                }
            }
        }
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Eyebrow("ADVANCED TOOL")
                Text("Coding workspace", fontWeight = FontWeight.SemiBold)
                Text(
                    "An optional, isolated coding tool. It is not the assistant's main experience.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = onOpenCode, modifier = Modifier.fillMaxWidth()) {
                    Text("Open coding workspace")
                }
            }
        }
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Eyebrow("INTEGRATIONS & PRIVACY")
                Text("Accounts, cloud and permissions", fontWeight = FontWeight.SemiBold)
                Text(
                    "Optional cloud consent, connected account, device pairing, encrypted sync, system assistant preference and app permissions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Open control centre")
                }
            }
        }
    }
}

@Composable
private fun BrandHeader() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.size(42.dp).background(MaterialTheme.colorScheme.onBackground, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "S",
                color = MaterialTheme.colorScheme.background,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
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
        Eyebrow(eyebrow)
        Text(title, style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
        Text(subtitle, style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Eyebrow(value: String) {
    Text(value, style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
}

@Composable
private fun StatusPanel(title: String, body: String, tag: String) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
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
private fun SmallMetric(label: String, value: String, modifier: Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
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
        Spacer(
            Modifier.fillMaxWidth().height(1.dp)
                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
        )
    }
}

@Composable
private fun PermissionStatusCard(title: String, granted: Boolean, purpose: String, revocation: String) {
    Card(
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(
                if (granted) "Granted by Android" else "Not granted",
                style = MaterialTheme.typography.labelMedium,
                color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            Text("Purpose: " + purpose, style = MaterialTheme.typography.bodySmall)
            Text("Control: " + revocation, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EmptyState(title: String, body: String) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun approvalLabel(step: PlanStep): String = when (step.capability) {
    CapabilityId.OPEN_SETTINGS -> "Approve & open settings"
    CapabilityId.OPEN_DIALER -> "Review dialer action"
    CapabilityId.OPEN_WEB_LINK -> "Approve & open link"
    CapabilityId.SAVE_LOCAL_NOTE -> "Approve & save note"
    CapabilityId.OPEN_SUPPORTED_APP -> "Approve & open app"
    CapabilityId.COMPOSE_EMAIL -> "Review email draft"
    CapabilityId.CREATE_CALENDAR_EVENT -> "Review calendar event"
    CapabilityId.SET_ALARM -> "Review alarm"
    CapabilityId.OPEN_MAPS_SEARCH -> "Review Maps search"
}

private fun confirmationTitle(step: PlanStep): String = when (step.capability) {
    CapabilityId.OPEN_DIALER -> "Confirm dialer handoff"
    CapabilityId.COMPOSE_EMAIL -> "Confirm email draft"
    CapabilityId.CREATE_CALENDAR_EVENT -> "Confirm calendar draft"
    CapabilityId.SET_ALARM -> "Confirm alarm handoff"
    CapabilityId.OPEN_MAPS_SEARCH -> "Confirm Maps handoff"
    else -> "Confirm action"
}

private fun confirmationBody(step: PlanStep): String = when (step.capability) {
    CapabilityId.OPEN_DIALER ->
        "SpaceDrive will open the phone dialer with the reviewed number prepared. It will not place a call.\n\n" +
            PlanParser.displayValue(step)
    CapabilityId.COMPOSE_EMAIL ->
        "SpaceDrive will open an email draft addressed to the recipient shown below. Nothing will be sent; review and send it yourself in your email app.\n\n" +
            PlanParser.displayValue(step)
    CapabilityId.CREATE_CALENDAR_EVENT ->
        "SpaceDrive will open a calendar event draft. The event is not saved until you confirm it in your calendar app.\n\n" +
            PlanParser.displayValue(step)
    CapabilityId.SET_ALARM ->
        "SpaceDrive will open the Clock app with the proposed time. The alarm is not set until you confirm it in Clock.\n\n" +
            PlanParser.displayValue(step)
    CapabilityId.OPEN_MAPS_SEARCH ->
        "SpaceDrive will open a Maps app with this search query. The Maps provider may process the query.\n\n" +
            PlanParser.displayValue(step)
    else -> "Review this action before continuing."
}

private fun confirmationAction(step: PlanStep): String = when (step.capability) {
    CapabilityId.OPEN_DIALER -> "Approve and open dialer"
    CapabilityId.COMPOSE_EMAIL -> "Approve and open draft"
    CapabilityId.CREATE_CALENDAR_EVENT -> "Approve and open calendar"
    CapabilityId.SET_ALARM -> "Approve and open Clock"
    CapabilityId.OPEN_MAPS_SEARCH -> "Approve and open Maps"
    else -> "Approve"
}

private fun operationValueLabel(step: PlanStep): String = when (step.capability) {
    CapabilityId.OPEN_DIALER -> "NUMBER TO PREPARE"
    CapabilityId.SAVE_LOCAL_NOTE -> "EXACT NOTE CONTENT"
    CapabilityId.OPEN_SUPPORTED_APP -> "SUPPORTED APP"
    CapabilityId.COMPOSE_EMAIL -> "EMAIL DRAFT - NOT SENT"
    CapabilityId.CREATE_CALENDAR_EVENT -> "CALENDAR EVENT - DRAFT ONLY"
    CapabilityId.SET_ALARM -> "ALARM - REQUIRES CLOCK CONFIRMATION"
    CapabilityId.OPEN_MAPS_SEARCH -> "MAPS SEARCH QUERY"
    CapabilityId.OPEN_SETTINGS -> "DESTINATION"
    CapabilityId.OPEN_WEB_LINK -> "HTTPS DESTINATION"
}

private fun formatDate(timestamp: Long): String =
    SimpleDateFormat("d MMM yyyy · h:mm a", Locale.getDefault()).format(Date(timestamp))
