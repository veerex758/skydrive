package com.skydive.agent.core

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.skydive.agent.BuildConfig
import com.skydive.agent.actions.ApprovedActionExecutor
import com.skydive.agent.data.KeystoreVault
import com.skydive.agent.data.SpaceDriveDatabase
import com.skydive.agent.model.DeviceProfile
import com.skydive.agent.model.DeviceProfiler
import com.skydive.agent.model.DownloadSnapshot
import com.skydive.agent.model.ModelDownloadManager
import com.skydive.agent.operations.BackgroundOperations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private data class StoredCloudSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long,
    val deviceId: String
)

data class SpaceDriveUiState(
    val tasks: List<TaskRecord> = emptyList(),
    val notes: List<PrivateNote> = emptyList(),
    val memories: List<PrivateMemory> = emptyList(),
    val auditEvents: List<AuditEvent> = emptyList(),
    val accountConfigured: Boolean = false,
    val accountBusy: Boolean = false,
    val accountEmail: String? = null,
    val accountUserId: String? = null,
    val accountDeviceId: String? = null,
    val accountDevices: List<SupabaseDevice> = emptyList(),
    val accountStatus: String = "SpaceDrive account services are not configured yet.",
    val syncKeyEnvelopeExists: Boolean = false,
    val syncKeyUnlocked: Boolean = false,
    val syncKeyStatus: String = "Cross-device sync key is not configured.",
    val syncBusy: Boolean = false,
    val syncStatus: String = "Sync has not been run on this device.",
    val pendingSyncConflicts: Int = 0,
    val syncConflicts: List<SupabaseSyncConflict> = emptyList(),
    val lastSyncAtMs: Long = 0L,
    val modelInstalled: Boolean = false,
    val modelLoaded: Boolean = false,
    val modelBusy: Boolean = false,
    val localModelInstallEligible: Boolean = false,
    val localModelLoadEligible: Boolean = false,
    val localModelEligibilityReason: String = "Device capabilities have not yet been assessed.",
    val localModelAcquisitionBlockReason: String = "",
    val modelStatus: String = "Local model not installed",
    val aiRoutingMode: AiRoutingMode = AiRoutingMode.AUTOMATIC,
    val cloudAiEnabled: Boolean = false,
    val cloudAiConsentExpiresAtMs: Long = 0L,
    val cloudEndpointConfigured: Boolean = false,
    val cloudTokenSaved: Boolean = false,
    val cloudConnecting: Boolean = false,
    val cloudConfigured: Boolean = false,
    val cloudStatus: String = "Cloud AI is not configured in this build.",
    val cloudConnectionTesting: Boolean = false,
    val cloudConnectionStatus: String = "Cloud connection has not been tested.",
    val downloadId: Long? = null,
    val downloadProgress: Int = 0,
    val planning: Boolean = false,
    val planningError: String? = null,
    val latestTaskId: String? = null,
    val darkTheme: Boolean = false,
    val deviceReport: String = "",
    val benchmarkReport: String? = null,
    val safetyReady: Boolean = false,
    val emergencyStopActive: Boolean = false,
    val safetyStatus: String = "Verifying the saved safety state before enabling operations.",
    val codeRunBusy: Boolean = false,
    val codeRunStatus: String = "No coding run has been started.",
    val codeRunResult: CloudCodeRunResult? = null,
    val codeRunError: String? = null
)

class SpaceDriveViewModel(application: Application) : AndroidViewModel(application) {
    private val database = SpaceDriveDatabase.get(application)
    private val vault = KeystoreVault()
    private val repository = TaskRepository(
        database.taskDao(),
        database.noteDao(),
        database.agentMemoryDao(),
        database.secureSettingDao(),
        database.auditDao(),
        database.syncMetadataDao(),
        database,
        vault,
        emergencyStopPreference = {
            application.getSharedPreferences(
                "spacedrive_safety",
                android.content.Context.MODE_PRIVATE
            ).getBoolean("emergency_stop_active", false)
        }
    )
    private val downloads = ModelDownloadManager(application)
    private val localModel = LiteRtLocalModelEngine(application)
    private val cloudAuthClient = CloudAuthClient(BuildConfig.SPACEDRIVE_CLOUD_AI_URL)
    private val supabaseAuthClient = SupabaseAuthClient(
        BuildConfig.SPACEDRIVE_SUPABASE_URL,
        BuildConfig.SPACEDRIVE_SUPABASE_ANON_KEY
    )
    private val syncCoordinator = LocalSyncCoordinator(repository, supabaseAuthClient)
    private val cloudPlanner = CloudTaskPlanner(
        application,
        BuildConfig.SPACEDRIVE_CLOUD_AI_URL,
        hasCredentialsProvider = {
            loadStoredCloudSession() != null
        },
        accessTokenProvider = { validCloudAccessToken() }
    )
    private val planner = TaskPlanner(localModel, cloudPlanner)
    private val agentRuntime = SpaceDriveAgentRuntime(planner, repository::localMemoryContext)
    private val executor = ApprovedActionExecutor(application)

    private val _uiState = MutableStateFlow(SpaceDriveUiState())
    val uiState: StateFlow<SpaceDriveUiState> = _uiState.asStateFlow()

    private var planningJob: Job? = null
    private var downloadMonitor: Job? = null
    private var modelOperationJob: Job? = null
    private var codeRunJob: Job? = null
    private val activeStepExecutions = ConcurrentHashMap.newKeySet<String>()
    private val activeExecutionJobs = ConcurrentHashMap<String, Job>()
    @Volatile private var emergencyStopLatched = false
    private val stepExecutionMutex = Mutex()
    private val cloudCredentialMutex = Mutex()

    init {
        refreshDeviceProfile()
        viewModelScope.launch {
            try {
                val stopped = withContext(Dispatchers.IO) {
                    // WorkManager is the durable owner of approved local-note
                    // operations. Reconcile its active request IDs before revoking
                    // approvals left by process death. If the WorkManager snapshot
                    // cannot be read, fail safe by treating every approval as stale.
                    val pendingLocalSteps = runCatching {
                        BackgroundOperations.pendingApprovedLocalSteps(getApplication<Application>())
                    }.getOrDefault(emptySet())
                    repository.markInterruptedTasks(pendingLocalSteps)

                    val encryptedLatch = repository.loadSetting("emergency_stop_active") == "true"
                    val localLatch = getApplication<Application>().getSharedPreferences(
                        "spacedrive_safety",
                        android.content.Context.MODE_PRIVATE
                    ).getBoolean("emergency_stop_active", false)
                    encryptedLatch || localLatch
                }
                emergencyStopLatched = stopped
                _uiState.update {
                    it.copy(
                        safetyReady = true,
                        emergencyStopActive = stopped,
                        safetyStatus = if (stopped) {
                            "Emergency stop is active. No new agent, model or background operations can start."
                        } else {
                            "Startup recovery completed. Active approved local work was reconciled with WorkManager; interrupted actions require review."
                        }
                    )
                }
            } catch (_: Exception) {
                emergencyStopLatched = true
                _uiState.update {
                    it.copy(
                        safetyReady = false,
                        emergencyStopActive = true,
                        safetyStatus = "Startup recovery or the saved safety state could not be verified. SpaceDrive is locked until the local store is readable."
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.observeTasks().collect { tasks ->
                _uiState.update { it.copy(tasks = tasks) }
            }
        }
        viewModelScope.launch {
            repository.observeNotes().collect { notes ->
                _uiState.update { it.copy(notes = notes) }
            }
        }
        viewModelScope.launch {
            repository.observeMemories().collect { memories ->
                _uiState.update { it.copy(memories = memories) }
            }
        }
        viewModelScope.launch {
            repository.observeAuditEvents().collect { events ->
                _uiState.update { it.copy(auditEvents = events) }
            }
        }
        viewModelScope.launch {
            restoreSupabaseAccountSession()
        }
        viewModelScope.launch {
            val dark = withContext(Dispatchers.IO) {
                repository.loadSetting("dark_theme") == "true"
            }
            _uiState.update { it.copy(darkTheme = dark) }
        }
        viewModelScope.launch {
            val cloudSettings = withContext(Dispatchers.IO) {
                val tokenSaved = migrateOrLoadCloudSession()
                val mode = runCatching {
                    AiRoutingMode.valueOf(repository.loadSetting("ai_routing_mode") ?: AiRoutingMode.AUTOMATIC.name)
                }.getOrDefault(AiRoutingMode.AUTOMATIC)
                val enabledWasSaved = repository.loadSetting("cloud_ai_enabled") == "true"
                val consentExpiresAt = repository.loadSetting("cloud_ai_consent_expires_at_ms")
                    ?.toLongOrNull() ?: 0L
                val enabled = CloudConsentPolicy.isGranted(
                    enabled = enabledWasSaved,
                    expiresAtMs = consentExpiresAt,
                    nowMs = System.currentTimeMillis()
                )
                if (enabledWasSaved && !enabled) {
                    repository.saveSetting("cloud_ai_enabled", "false")
                    repository.saveSetting("cloud_ai_consent_expires_at_ms", "0")
                }
                Triple(tokenSaved, mode, Pair(enabled, consentExpiresAt))
            }
            val endpointConfigured = BuildConfig.SPACEDRIVE_CLOUD_AI_URL.isNotBlank()
            val connected = endpointConfigured && cloudSettings.first
            _uiState.update {
                it.copy(
                    aiRoutingMode = cloudSettings.second,
                    cloudAiEnabled = cloudSettings.third.first && connected,
                    cloudAiConsentExpiresAtMs = cloudSettings.third.second,
                    cloudEndpointConfigured = endpointConfigured,
                    cloudTokenSaved = cloudSettings.first,
                    cloudConfigured = connected,
                    cloudStatus = when {
                        !endpointConfigured -> "Cloud endpoint is not configured in this build."
                        !cloudSettings.first -> "Connect this phone with a one-time SpaceDrive pairing code."
                        else -> "This phone is paired. Short-lived access credentials rotate automatically and stay encrypted on this device."
                    }
                )
            }
        }
        viewModelScope.launch {
            val installed = withContext(Dispatchers.IO) {
                downloads.installedModelFile().isFile
            }
            _uiState.update { it.copy(modelInstalled = installed) }
            if (!installed) downloads.currentDownloadId()?.let { watchDownload(it) }
        }
    }

    fun refreshDeviceProfile() {
        runCatching { DeviceProfiler.inspect(getApplication()) }
            .onSuccess { profile ->
                val assessment = DeviceProfiler.assess(profile)
                _uiState.update {
                    it.copy(
                        deviceReport = profile.asReport(),
                        localModelInstallEligible = assessment.canInstallLocalModel,
                        localModelLoadEligible = localModel.isLoaded || assessment.canRunLocalGenerativeModel,
                        localModelEligibilityReason = if (localModel.isLoaded) {
                            "The verified local model is loaded. SpaceDrive continues to monitor memory pressure."
                        } else {
                            assessment.reason
                        },
                        localModelAcquisitionBlockReason = assessment.acquisitionBlockReason.orEmpty()
                    )
                }
            }
            .onFailure { failure ->
                _uiState.update {
                    it.copy(
                        deviceReport = "Device profile unavailable: " + (failure.message ?: "unknown error"),
                        localModelInstallEligible = false,
                        localModelLoadEligible = localModel.isLoaded,
                        localModelEligibilityReason = "Device diagnostics are unavailable. SpaceDrive will not start a new local model load.",
                        localModelAcquisitionBlockReason = "Device diagnostics are unavailable. SpaceDrive will not download or import a local model."
                    )
                }
            }
    }

    fun downloadModel() {
        if (blockIfStopped() || _uiState.value.modelBusy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(modelBusy = true, modelStatus = "Checking storage before download…", planningError = null)
            }
            val profile = withContext(Dispatchers.IO) {
                DeviceProfiler.inspect(getApplication())
            }
            val assessment = DeviceProfiler.assess(profile)
            val blockReason = DeviceProfiler.modelAcquisitionBlockReason(profile)
            _uiState.update {
                it.copy(
                    deviceReport = profile.asReport(),
                    localModelInstallEligible = assessment.canInstallLocalModel,
                    localModelLoadEligible = assessment.canRunLocalGenerativeModel,
                    localModelEligibilityReason = assessment.reason,
                    localModelAcquisitionBlockReason = assessment.acquisitionBlockReason.orEmpty()
                )
            }
            if (blockReason != null) {
                _uiState.update { it.copy(modelBusy = false, modelStatus = blockReason) }
                return@launch
            }

            val id = runCatching { withContext(Dispatchers.IO) { downloads.enqueueDownload() } }
                .getOrElse {
                    _uiState.update { state ->
                        state.copy(modelBusy = false, modelStatus = it.message ?: "Download could not start.")
                    }
                    return@launch
                }
            watchDownload(id)
        }
    }

    fun importModel(uri: Uri) {
        if (blockIfStopped() || _uiState.value.modelBusy || _uiState.value.modelInstalled) return
        modelOperationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(modelBusy = true, modelStatus = "Importing existing model and verifying SHA-256…", planningError = null)
            }
            val profile = withContext(Dispatchers.IO) {
                DeviceProfiler.inspect(getApplication())
            }
            val assessment = DeviceProfiler.assess(profile)
            val blockReason = DeviceProfiler.modelAcquisitionBlockReason(profile)
            _uiState.update {
                it.copy(
                    deviceReport = profile.asReport(),
                    localModelInstallEligible = assessment.canInstallLocalModel,
                    localModelLoadEligible = assessment.canRunLocalGenerativeModel,
                    localModelEligibilityReason = assessment.reason,
                    localModelAcquisitionBlockReason = assessment.acquisitionBlockReason.orEmpty()
                )
            }
            if (blockReason != null) {
                _uiState.update { it.copy(modelBusy = false, modelStatus = blockReason) }
                return@launch
            }
            val result = downloads.importModel(uri)
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            modelInstalled = true,
                            modelLoaded = false,
                            modelBusy = false,
                            downloadId = null,
                            downloadProgress = 0,
                            modelStatus = "Existing Qwen3 model imported and SHA-256 verified. No model download was used."
                        )
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(
                            modelInstalled = false,
                            modelLoaded = false,
                            modelBusy = false,
                            modelStatus = failure.message ?: "The selected model could not be imported."
                        )
                    }
                }
            )
        }
    }

    private fun watchDownload(id: Long) {
        downloadMonitor?.cancel()
        downloadMonitor = viewModelScope.launch {
            _uiState.update { it.copy(modelBusy = true, downloadId = id) }
            while (isActive) {
                val snapshot = try {
                    withContext(Dispatchers.IO) { downloads.query(id) }
                } catch (failure: Exception) {
                    _uiState.update { state ->
                        state.copy(modelBusy = false, modelStatus = failure.message ?: "Download status unavailable.")
                    }
                    break
                }

                when (snapshot.state) {
                    DownloadSnapshot.State.SUCCESSFUL -> {
                        _uiState.update {
                            it.copy(modelStatus = "Verifying model checksum…", downloadProgress = 100)
                        }
                        val installed = withContext(Dispatchers.IO) { downloads.verifyAndInstall(id) }
                        installed.fold(
                            onSuccess = {
                                _uiState.update {
                                    it.copy(
                                        modelInstalled = true,
                                        modelBusy = false,
                                        downloadId = null,
                                        downloadProgress = 100,
                                        modelStatus = "Model downloaded and SHA-256 verified."
                                    )
                                }
                            },
                            onFailure = { failure ->
                                _uiState.update {
                                    it.copy(
                                        modelInstalled = false,
                                        modelBusy = false,
                                        downloadId = null,
                                        modelStatus = failure.message ?: "Model verification failed."
                                    )
                                }
                            }
                        )
                        break
                    }
                    DownloadSnapshot.State.FAILED,
                    DownloadSnapshot.State.MISSING -> {
                        _uiState.update {
                            it.copy(
                                modelBusy = false,
                                modelStatus = snapshot.message ?: "Model download failed.",
                                downloadId = null
                            )
                        }
                        break
                    }
                    else -> {
                        val label = when (snapshot.state) {
                            DownloadSnapshot.State.QUEUED -> "Waiting for network…"
                            DownloadSnapshot.State.PAUSED -> "Download paused by Android."
                            DownloadSnapshot.State.RUNNING -> "Downloading model…"
                            else -> "Preparing model…"
                        }
                        _uiState.update {
                            it.copy(
                                modelBusy = true,
                                modelStatus = label,
                                downloadProgress = snapshot.percent
                            )
                        }
                        delay(900)
                    }
                }
            }
        }
    }

    fun cancelDownload() {
        val id = _uiState.value.downloadId ?: downloads.currentDownloadId() ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { downloads.cancelDownload(id) }
            _uiState.update {
                it.copy(
                    modelBusy = false,
                    downloadId = null,
                    downloadProgress = 0,
                    modelStatus = "Download cancelled."
                )
            }
        }
    }

    fun loadModel() {
        if (blockIfStopped() || _uiState.value.modelBusy || _uiState.value.modelLoaded) return
        modelOperationJob = viewModelScope.launch {
            _uiState.update { it.copy(modelBusy = true, modelStatus = "Checking device resources…") }
            val profile = withContext(Dispatchers.IO) {
                DeviceProfiler.inspect(getApplication())
            }
            val selection = DeviceProfiler.runtimeSelection(profile)
            val assessment = DeviceProfiler.assess(profile)
            _uiState.update {
                it.copy(
                    deviceReport = profile.asReport(),
                    localModelInstallEligible = assessment.canInstallLocalModel,
                    localModelLoadEligible = assessment.canRunLocalGenerativeModel,
                    localModelEligibilityReason = assessment.reason,
                    localModelAcquisitionBlockReason = assessment.acquisitionBlockReason.orEmpty()
                )
            }
            if (!assessment.canRunLocalGenerativeModel) {
                _uiState.update {
                    it.copy(modelBusy = false, modelStatus = assessment.reason)
                }
                return@launch
            }

            _uiState.update { it.copy(modelStatus = "Verifying installed model…") }
            val modelFile = withContext(Dispatchers.IO) { downloads.verifyInstalledModel() }
            if (modelFile.isFailure) {
                _uiState.update {
                    it.copy(
                        modelBusy = false,
                        modelInstalled = false,
                        modelStatus = modelFile.exceptionOrNull()?.message ?: "Model verification failed."
                    )
                }
                return@launch
            }

            val selectedContext = selection.contextTokens ?: run {
                _uiState.update { it.copy(modelBusy = false, modelStatus = selection.reason) }
                return@launch
            }
            _uiState.update {
                it.copy(modelStatus = "Loading Qwen3 · " + selection.tier.name.lowercase() +
                    " profile · " + selectedContext + "-token context on CPU…")
            }
            val loadResult = localModel.load(modelFile.getOrThrow(), selectedContext)
            loadResult.fold(
                onSuccess = { elapsed ->
                    if (blockIfStopped()) {
                        localModel.unload()
                        _uiState.update { it.copy(modelBusy = false, modelLoaded = false,
                            modelStatus = "Model load was stopped before becoming available.") }
                        return@fold
                    }
                    _uiState.update {
                        it.copy(
                            modelBusy = false,
                            modelInstalled = true,
                            modelLoaded = true,
                            modelStatus = if (elapsed == 0L) "Local model ready."
                            else "Local model ready in " + elapsed + " ms."
                        )
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(
                            modelBusy = false,
                            modelLoaded = false,
                            modelStatus = failure.message ?: "Local model could not be loaded."
                        )
                    }
                }
            )
        }
    }

    fun releaseModelForMemoryPressure() {
        if (!localModel.isLoaded) return
        planningJob?.cancel()
        localModel.cancelCurrentGeneration()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    modelBusy = true,
                    planning = false,
                    modelStatus = "Android reported memory pressure. Releasing local model memory…"
                )
            }
            val result = localModel.unload()
            _uiState.update {
                it.copy(
                    modelBusy = false,
                    modelLoaded = false,
                    modelStatus = if (result.isSuccess) {
                        "Local model was unloaded automatically to protect Android memory. Lightweight mode remains available."
                    } else {
                        "Android reported memory pressure. Model release failed: " +
                            (result.exceptionOrNull()?.message ?: "unknown error")
                    }
                )
            }
        }
    }

    fun unloadModel() {
        if (_uiState.value.modelBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(modelBusy = true, modelStatus = "Releasing model memory…") }
            val result = localModel.unload()
            _uiState.update {
                it.copy(
                    modelBusy = false,
                    modelLoaded = false,
                    modelStatus = if (result.isSuccess) "Model unloaded; memory released."
                    else (result.exceptionOrNull()?.message ?: "Model unload failed.")
                )
            }
        }
    }

    fun removeModel() {
        viewModelScope.launch {
            if (localModel.isLoaded) localModel.unload()
            withContext(Dispatchers.IO) { downloads.removeInstalledModel() }
            _uiState.update {
                it.copy(
                    modelInstalled = false,
                    modelLoaded = false,
                    modelBusy = false,
                    downloadId = null,
                    downloadProgress = 0,
                    modelStatus = "Model removed from this device."
                )
            }
        }
    }

    fun runBenchmark() {
        if (blockIfStopped() || !localModel.isLoaded || _uiState.value.modelBusy) return
        modelOperationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(modelBusy = true, modelStatus = "Running three local benchmark prompts…", benchmarkReport = null)
            }
            val before = withContext(Dispatchers.IO) { DeviceProfiler.inspect(getApplication()) }
            val samples = mutableListOf<DeviceProfile>()
            val sampler = launch(Dispatchers.IO) {
                while (isActive) {
                    samples += DeviceProfiler.inspect(getApplication())
                    delay(300)
                }
            }

            val system = "You are a concise offline model benchmark. Return a short direct answer. Do not use tools."
            val prompts = listOf(
                "Reply with exactly the word READY.",
                "What is 19 multiplied by 23? Give only the number.",
                "In one sentence, explain what a phone reminder is."
            )
            val results = mutableListOf<ModelGeneration>()
            var failure: String? = null

            try {
                for (prompt in prompts) {
                    val response = localModel.generate(system, prompt)
                    if (response.isSuccess) results += response.getOrThrow()
                    else {
                        failure = response.exceptionOrNull()?.message ?: "Benchmark inference failed."
                        break
                    }
                }
            } finally {
                sampler.cancelAndJoin()
            }

            val after = withContext(Dispatchers.IO) { DeviceProfiler.inspect(getApplication()) }
            if (failure != null || results.size != prompts.size) {
                _uiState.update {
                    it.copy(modelBusy = false, modelStatus = failure ?: "Benchmark could not complete.")
                }
                return@launch
            }

            val measured = listOf(before, after) + samples
            val peakPssMb = measured.maxOfOrNull { it.appPssMb } ?: after.appPssMb
            val minAvailableRamMb = measured.minOfOrNull { it.availableRamMb } ?: after.availableRamMb
            val hottestThermal = measured.maxByOrNull { thermalRank(it.thermalStatus) }?.thermalStatus
                ?: after.thermalStatus
            val batteryReadings = measured.mapNotNull { it.batteryPercent.takeIf { value -> value in 0..100 } }
            val minBatteryPercent = batteryReadings.minOrNull()
            val maxBatteryPercent = batteryReadings.maxOrNull()
            val batteryBefore = before.batteryPercent.takeIf { it in 0..100 }
            val batteryAfter = after.batteryPercent.takeIf { it in 0..100 }
            val batteryLevelDelta = if (batteryBefore != null && batteryAfter != null) {
                batteryBefore - batteryAfter
            } else {
                null
            }
            val firstChunkTimes = results.mapNotNull { it.firstChunkLatencyMs }.sorted()
            val medianFirstChunk = firstChunkTimes.getOrNull(firstChunkTimes.size / 2)
            val totalCharacters = results.sumOf { it.outputCharacters }
            val totalMs = results.sumOf { it.totalLatencyMs }.coerceAtLeast(1L)
            val charsPerSecond = totalCharacters * 1000.0 / totalMs.toDouble()

            val report = buildString {
                appendLine("SpaceDrive local model benchmark")
                appendLine("Model: Qwen3 0.6B dynamic INT4")
                appendLine("Backend: CPU")
                appendLine("Prompts completed: " + results.size + " / " + prompts.size)
                appendLine("Median first-chunk latency: " + (medianFirstChunk?.toString() ?: "not reported") + " ms")
                appendLine("Aggregate output rate: " + String.format("%.1f", charsPerSecond) + " characters/sec")
                appendLine("App PSS before: " + before.appPssMb + " MB")
                appendLine("Sampled peak app PSS during run: " + peakPssMb + " MB")
                appendLine("App PSS after: " + after.appPssMb + " MB")
                appendLine("Minimum available RAM during run: " + minAvailableRamMb + " MB")
                appendLine("Available RAM before/after: " + before.availableRamMb + " / " + after.availableRamMb + " MB")
                appendLine("Thermal status before / highest sampled / after: " +
                    before.thermalStatus + " / " + hottestThermal + " / " + after.thermalStatus)
                appendLine("Battery level before / after: " +
                    (batteryBefore?.let { it.toString() + "%" } ?: "unavailable") + " / " +
                    (batteryAfter?.let { it.toString() + "%" } ?: "unavailable"))
                val energyBefore = before.batteryEnergyNwh.takeIf { it >= 0L }
                val energyAfter = after.batteryEnergyNwh.takeIf { it >= 0L }
                val energyGaugeDelta = if (
                    energyBefore != null && energyAfter != null &&
                    before.batteryStatus == "DISCHARGING" && after.batteryStatus == "DISCHARGING" &&
                    energyBefore >= energyAfter
                ) energyBefore - energyAfter else null
                appendLine("Remaining-energy gauge before / after: " +
                    (energyBefore?.let { String.format("%.2f mWh", it / 1_000_000.0) } ?: "unavailable") + " / " +
                    (energyAfter?.let { String.format("%.2f mWh", it / 1_000_000.0) } ?: "unavailable"))
                appendLine("Discharging remaining-energy gauge decrease: " +
                    (energyGaugeDelta?.let { String.format("%.2f mWh", it / 1_000_000.0) } ?: "not measurable"))
                appendLine("Battery charge status before / after: " + before.batteryStatus + " / " + after.batteryStatus)
                val currentSamples = measured.mapNotNull {
                    it.batteryCurrentAverageUa.takeIf { value -> value != -1L }
                }
                appendLine("Average battery current sampled range: " +
                    (if (currentSamples.isNotEmpty()) {
                        currentSamples.minOrNull().toString() + " to " + currentSamples.maxOrNull() + " µA"
                    } else "unavailable"))
                appendLine("Battery fuel-gauge values are device-reported and are not direct app-only power measurements.")
                appendLine("Battery level range sampled: " +
                    if (minBatteryPercent != null && maxBatteryPercent != null) {
                        minBatteryPercent.toString() + "% to " + maxBatteryPercent + "%"
                    } else {
                        "unavailable"
                    })
                appendLine("Observed battery level change (before - after): " +
                    (batteryLevelDelta?.let { it.toString() + " percentage points" } ?: "unavailable"))
                appendLine("Battery telemetry is an integer percentage gauge, not a direct energy/discharge measurement.")
                appendLine("Device: " + before.manufacturer + " " + before.model + " · Android " + before.androidVersion)
                appendLine("Samples taken every 300 ms.")
                appendLine("Note: character rate is not token throughput; sampled PSS is not a system-wide peak RSS measurement.")
            }
            _uiState.update {
                it.copy(
                    modelBusy = false,
                    modelLoaded = true,
                    modelStatus = "Benchmark completed on this device.",
                    benchmarkReport = report
                )
            }
        }
    }

    private fun thermalRank(status: String): Int = when (status) {
        "NONE" -> 0
        "LIGHT" -> 1
        "MODERATE" -> 2
        "SEVERE" -> 3
        "CRITICAL" -> 4
        "EMERGENCY" -> 5
        "SHUTDOWN" -> 6
        else -> -1
    }

    private fun blockIfStopped(): Boolean {
        val state = _uiState.value
        if (EmergencyStopPolicy.blocksOperations(
                safetyStateReady = state.safetyReady,
                emergencyStopActive = emergencyStopLatched || state.emergencyStopActive
            )
        ) {
            val message = if (!state.safetyReady) {
                "Operations are locked because SpaceDrive could not verify its saved safety state."
            } else {
                "Emergency stop is active. Resume operations from the safety bar before starting new work."
            }
            _uiState.update { it.copy(planningError = message) }
            return true
        }
        return false
    }

    fun activateEmergencyStop() {
        if (!emergencyStopLatched) {
            emergencyStopLatched = true
            _uiState.update {
                it.copy(
                    emergencyStopActive = true,
                    cloudAiEnabled = false,
                    cloudAiConsentExpiresAtMs = 0L,
                    safetyStatus = "Emergency stop is active. Cancelling agent work, model downloads and managed background jobs."
                )
            }
        } else {
            return
        }

        val activeModelOperation = modelOperationJob
        val emergencyPreferenceSaved = runCatching {
            getApplication<Application>().getSharedPreferences(
                "spacedrive_safety",
                android.content.Context.MODE_PRIVATE
            ).edit().putBoolean("emergency_stop_active", true).commit()
        }.getOrDefault(false)
        if (!emergencyPreferenceSaved) {
            _uiState.update {
                it.copy(
                    safetyReady = false,
                    safetyStatus = "Emergency stop is active, but the immediate safety latch could not be saved. Do not resume."
                )
            }
        }
        planningJob?.cancel(CancellationException("Emergency stop activated."))
        codeRunJob?.cancel(CancellationException("Emergency stop activated."))
        cloudPlanner.cancelActiveCodeRun()
        activeModelOperation?.cancel(CancellationException("Emergency stop activated."))
        localModel.cancelCurrentGeneration()
        activeExecutionJobs.values.toList().forEach {
            it.cancel(CancellationException("Emergency stop activated."))
        }
        downloadMonitor?.cancel()
        val downloadId = _uiState.value.downloadId ?: downloads.currentDownloadId()
        BackgroundOperations.cancelAllOperations(getApplication<Application>())

        viewModelScope.launch {
            activeModelOperation?.join()
            val persisted = withContext(Dispatchers.IO) {
                val databaseSaved = runCatching {
                    repository.saveSetting("emergency_stop_active", "true")
                    repository.saveSetting("cloud_ai_enabled", "false")
                    repository.saveSetting("cloud_ai_consent_expires_at_ms", "0")
                    repository.interruptAllApprovedSteps(
                        "Emergency stop activated. Unattempted actions require approval again; attempted actions require outcome review."
                    )
                }.isSuccess
                downloadId?.let { runCatching { downloads.cancelDownload(it) } }
                val modelReleased = runCatching { localModel.unload().getOrThrow() }.isSuccess
                if (modelReleased) {
                    _uiState.update {
                        it.copy(modelLoaded = false, modelBusy = false,
                            modelStatus = "Emergency stop released the local model from memory.")
                    }
                }
                emergencyPreferenceSaved && databaseSaved
            }
            _uiState.update {
                it.copy(
                    planning = false,
                    modelBusy = false,
                    downloadId = null,
                    downloadProgress = 0,
                    safetyStatus = if (persisted) {
                        "Emergency stop is active and saved. Running work was cancelled; interrupted actions require review."
                    } else {
                        "Emergency stop is active for this session, but its saved latch could not be confirmed. Keep the app open and do not resume."
                    }
                )
            }
        }
    }

    fun resumeOperations() {
        if (!emergencyStopLatched || !_uiState.value.safetyReady) return
        viewModelScope.launch {
            val cleared = withContext(Dispatchers.IO) {
                val preferenceCleared = runCatching {
                    getApplication<Application>().getSharedPreferences(
                        "spacedrive_safety",
                        android.content.Context.MODE_PRIVATE
                    ).edit().putBoolean("emergency_stop_active", false).commit()
                }.getOrDefault(false)
                val databaseCleared = runCatching {
                    repository.saveSetting("emergency_stop_active", "false")
                }.isSuccess
                preferenceCleared && databaseCleared
            }
            if (cleared) {
                emergencyStopLatched = false
                _uiState.update {
                    it.copy(
                        emergencyStopActive = false,
                        safetyStatus = "Safety state verified. New work may start after normal permission and approval checks."
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        emergencyStopActive = true,
                        safetyStatus = "The emergency-stop latch could not be cleared durably. Operations remain blocked."
                    )
                }
            }
        }
    }

    fun planTask(request: String) {
        if (blockIfStopped() || _uiState.value.planning) return
        planningJob?.cancel()
        planningJob = viewModelScope.launch {
            _uiState.update { it.copy(planning = true, planningError = null) }
            val routingState = _uiState.value
            val cloudConsentValid = CloudConsentPolicy.isGranted(
                enabled = routingState.cloudAiEnabled && routingState.cloudConfigured,
                expiresAtMs = routingState.cloudAiConsentExpiresAtMs,
                nowMs = System.currentTimeMillis()
            )
            if (routingState.cloudAiEnabled && !cloudConsentValid) {
                _uiState.update {
                    it.copy(
                        cloudAiEnabled = false,
                        cloudAiConsentExpiresAtMs = 0L,
                        cloudStatus = "Cloud AI permission expired. Enable it again to renew consent."
                    )
                }
                withContext(Dispatchers.IO) {
                    repository.saveSetting("cloud_ai_enabled", "false")
                    repository.saveSetting("cloud_ai_consent_expires_at_ms", "0")
                }
            }
            val preferences = AiRoutingPreferences(
                mode = routingState.aiRoutingMode,
                allowCloudAi = cloudConsentValid
            )
            val modelWasLoaded = localModel.isLoaded
            val result = agentRuntime.prepareTask(request, preferences)
            result.fold(
                onSuccess = { plan ->
                    if (blockIfStopped()) return@fold
                    val saved = withContext(Dispatchers.IO) { repository.create(request.trim(), plan) }
                    _uiState.update {
                        it.copy(planning = false, latestTaskId = saved.id, planningError = null)
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(planning = false, planningError = failure.message ?: "The local model could not prepare a safe plan.")
                    }
                }
            )
            if (modelWasLoaded && !localModel.isLoaded) {
                _uiState.update {
                    it.copy(
                        modelLoaded = false,
                        localModelLoadEligible = false,
                        modelStatus = "Local model released after a memory-pressure check. SpaceDrive used the permitted fallback strategy."
                    )
                }
            }
        }
    }

    fun cancelTaskPlanning() {
        localModel.cancelCurrentGeneration()
        planningJob?.cancel()
        _uiState.update { it.copy(planning = false, planningError = "Task planning cancelled.") }
    }

    fun approveAndExecute(taskId: String, stepId: String) {
        if (blockIfStopped()) return

        // A rapid double-tap must not enqueue the same side effect twice.
        val executionKey = "$taskId:$stepId"
        if (!activeStepExecutions.add(executionKey)) return

        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                stepExecutionMutex.withLock {
                    if (blockIfStopped()) return@withLock
                    val record = withContext(Dispatchers.IO) { repository.get(taskId) }
                        ?: error("Task no longer exists.")
                    val step = record.plan.steps.firstOrNull { it.id == stepId }
                        ?: error("Plan step no longer exists.")
                    if (step.status != StepStatus.AWAITING_APPROVAL) {
                        error("This step is no longer awaiting approval.")
                    }

                    val currentHash = PlanParser.approvalHash(record.plan)
                    if (record.approvedRevision == record.planRevision &&
                        record.approvedPlanHash != null &&
                        record.approvedPlanHash != currentHash
                    ) {
                        error("The reviewed plan changed. Review it again before approving an action.")
                    }

                    val approved = withContext(Dispatchers.IO) { repository.approveStep(taskId, stepId) }
                        ?: error("The step could not be approved.")
                    val approvedStep = approved.plan.steps.first { it.id == stepId }

                    if (approvedStep.capability == CapabilityId.SAVE_LOCAL_NOTE) {
                        try {
                            withContext(Dispatchers.IO) {
                                BackgroundOperations.enqueueApprovedLocalNote(
                                    getApplication<Application>(),
                                    taskId,
                                    stepId
                                )
                            }
                        } catch (enqueueFailure: Exception) {
                            withContext(Dispatchers.IO) {
                                repository.interruptActiveStep(
                                    taskId,
                                    stepId,
                                    "Background work could not be queued. Review and approve the step again."
                                )
                            }
                            throw enqueueFailure
                        }
                        return@withLock
                    }

                    if (blockIfStopped()) {
                        withContext(Dispatchers.IO) {
                            repository.interruptActiveStep(
                                taskId,
                                stepId,
                                "Emergency stop activated before the action was attempted; review is required."
                            )
                        }
                        return@withLock
                    }

                    val attemptedRecord = withContext(Dispatchers.IO) {
                        repository.setStepStatus(
                            taskId,
                            stepId,
                            StepStatus.ATTEMPTED,
                            "User approved this exact step."
                        )
                    } ?: error("The approved step could not be recorded as attempted.")

                    // Once ATTEMPTED is persisted, cancellation is conservatively recorded
                    // as uncertain; SpaceDrive must never blindly replay a side effect.
                    if (blockIfStopped()) {
                        withContext(Dispatchers.IO) {
                            repository.interruptActiveStep(
                                taskId,
                                stepId,
                                "Emergency stop activated. The action outcome requires review."
                            )
                        }
                        return@withLock
                    }

                    // Authorization is derived from the persisted attempted record, not
                    // from the earlier in-memory proposal or pre-attempt approval snapshot.
                    val permit = ActionAuthorizationPolicy.authorize(
                        record = attemptedRecord,
                        stepId = stepId,
                        emergencyStopActive = false
                    )
                    val attemptedStep = attemptedRecord.plan.steps.first { it.id == stepId }
                    val outcome = executor.execute(attemptedRecord.id, attemptedStep, permit)
                    withContext(Dispatchers.IO) {
                        repository.setStepStatus(taskId, stepId, outcome.status, outcome.message)
                    } ?: error("The execution outcome could not be persisted; manual review is required.")
                }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching {
                        repository.interruptActiveStep(
                            taskId,
                            stepId,
                            "Execution was interrupted. Confirm the outcome before attempting the action again."
                        )
                    }
                }
                throw cancelled
            } catch (failure: Exception) {
                // An exception after the ATTEMPTED write may have happened after an
                // external handoff. Reconcile conservatively rather than leaving a
                // step in a state that a future worker could interpret as retryable.
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching {
                        repository.interruptActiveStep(
                            taskId,
                            stepId,
                            "Execution stopped before its outcome was durably recorded. Review before retrying."
                        )
                    }
                }
                _uiState.update { it.copy(planningError = failure.message ?: "Action was not completed.") }
            } finally {
                activeExecutionJobs.remove(executionKey)
                activeStepExecutions.remove(executionKey)
            }
        }
        activeExecutionJobs[executionKey] = job
        job.start()
    }

    fun runApprovedCode(
        language: CodeRunLanguage,
        files: List<CodeWorkspaceFile>,
        explicitlyApproved: Boolean
    ) {
        if (blockIfStopped() || _uiState.value.codeRunBusy) return
        if (!explicitlyApproved) {
            _uiState.update {
                it.copy(codeRunError = "Review the upload and explicitly approve this run before continuing.")
            }
            return
        }
        if (!_uiState.value.cloudConfigured || !_uiState.value.cloudTokenSaved) {
            _uiState.update {
                it.copy(
                    codeRunError = "Connect this phone to SpaceDrive cloud services in Settings before using the remote coding sandbox."
                )
            }
            return
        }

        val entrypoint = language.entrypoint
        val totalBytes = files.sumOf { it.content.toByteArray(Charsets.UTF_8).size }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                withContext(Dispatchers.IO) {
                    repository.recordCodeRunAudit(
                        "CODE_RUN_REQUESTED",
                        "language=${language.apiValue};files=${files.size};bytes=$totalBytes"
                    )
                }
                val result = cloudPlanner.runApprovedCode(language, entrypoint, files)
                result.fold(
                    onSuccess = { output ->
                        val auditSaved = runCatching {
                            withContext(Dispatchers.IO) {
                                repository.recordCodeRunAudit(
                                    if (output.exitCode == 0) "CODE_RUN_COMPLETED" else "CODE_RUN_FAILED",
                                    "runId=${output.runId};language=${language.apiValue};exitCode=${output.exitCode};durationMs=${output.durationMs};truncated=${output.outputTruncated}"
                                )
                            }
                        }.isSuccess
                        _uiState.update {
                            it.copy(
                                codeRunBusy = false,
                                codeRunStatus = when {
                                    output.exitCode != 0 -> "The program exited with code ${output.exitCode}."
                                    auditSaved -> "Run completed in ${output.durationMs} ms."
                                    else -> "The run completed, but its audit record could not be saved."
                                },
                                codeRunResult = output,
                                codeRunError = if (auditSaved) null else {
                                    "The run output is available, but SpaceDrive could not confirm the audit-history write."
                                }
                            )
                        }
                    },
                    onFailure = { failure ->
                        runCatching {
                            withContext(Dispatchers.IO) {
                                repository.recordCodeRunAudit(
                                    "CODE_RUN_FAILED",
                                    "language=${language.apiValue};files=${files.size};reason=${failure.javaClass.simpleName.take(80)}"
                                )
                            }
                        }
                        _uiState.update {
                            it.copy(
                                codeRunBusy = false,
                                codeRunStatus = "No successful run was verified.",
                                codeRunResult = null,
                                codeRunError = failure.message ?: "The isolated coding run failed."
                            )
                        }
                    }
                )
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching {
                        repository.recordCodeRunAudit(
                            "CODE_RUN_CANCELLED",
                            "language=${language.apiValue};files=${files.size}"
                        )
                    }
                }
                throw cancelled
            } catch (failure: Exception) {
                _uiState.update {
                    it.copy(
                        codeRunBusy = false,
                        codeRunStatus = "No successful run was verified.",
                        codeRunError = failure.message ?: "The coding operation could not be started."
                    )
                }
            } finally {
                if (codeRunJob === currentJob) codeRunJob = null
                _uiState.update { it.copy(codeRunBusy = false) }
            }
        }
        codeRunJob = job
        _uiState.update {
            it.copy(
                codeRunBusy = true,
                codeRunStatus = "Preparing the explicitly approved isolated run…",
                codeRunResult = null,
                codeRunError = null
            )
        }
        job.start()
    }

    fun cancelCodeRun() {
        if (!_uiState.value.codeRunBusy) return
        cloudPlanner.cancelActiveCodeRun()
        codeRunJob?.cancel(CancellationException("User cancelled the code run."))
        _uiState.update {
            it.copy(
                codeRunStatus = "Cancellation requested. The remote sandbox is being stopped."
            )
        }
    }

    fun clearCodeRunResult() {
        _uiState.update {
            it.copy(codeRunResult = null, codeRunError = null, codeRunStatus = "Ready for a new approved run.")
        }
    }

    fun cancelLocalBackgroundStep(taskId: String, stepId: String) {
        if (taskId.isBlank() || stepId.isBlank()) return
        BackgroundOperations.cancelApprovedLocalNote(
            getApplication<Application>(),
            taskId,
            stepId
        )
        viewModelScope.launch(Dispatchers.IO) {
            repository.interruptActiveStep(
                taskId,
                stepId,
                "The user cancelled this background operation. Review and approve it again before retrying."
            )
        }
    }

    suspend fun exportAppDataBackup(
        destination: Uri,
        passphrase: String
    ): AppDataBackupResult = withContext(Dispatchers.IO) {
        AppDataBackupStore.exportEncrypted(
            getApplication<Application>(),
            destination,
            repository,
            passphrase
        )
    }

    suspend fun restoreAppDataBackup(
        source: Uri,
        passphrase: String
    ): AppDataBackupResult = withContext(Dispatchers.IO) {
        AppDataBackupStore.restoreEncrypted(
            getApplication<Application>(),
            source,
            repository,
            passphrase
        )
    }

    fun pauseTask(taskId: String) {
        if (blockIfStopped()) return
        viewModelScope.launch {
            runCatching {
                val paused = withContext(Dispatchers.IO) {
                    repository.pauseTask(taskId)
                } ?: error("The approved task could not be paused.")
                paused.plan.steps.filter {
                    it.status == StepStatus.APPROVED &&
                        it.capability == CapabilityId.SAVE_LOCAL_NOTE
                }.forEach { step ->
                    BackgroundOperations.cancelApprovedLocalNote(
                        getApplication<Application>(),
                        taskId,
                        step.id
                    )
                }
            }.onFailure { failure ->
                _uiState.update {
                    it.copy(planningError = failure.message ?: "The task could not be paused.")
                }
            }
        }
    }

    fun resumeTask(taskId: String) {
        if (blockIfStopped()) return
        viewModelScope.launch {
            runCatching {
                val resumed = withContext(Dispatchers.IO) {
                    repository.resumeTask(taskId)
                } ?: error("The paused task could not be resumed.")
                try {
                    resumed.plan.steps.filter {
                        it.status == StepStatus.APPROVED &&
                            it.capability == CapabilityId.SAVE_LOCAL_NOTE
                    }.forEach { step ->
                        BackgroundOperations.enqueueApprovedLocalNote(
                            getApplication<Application>(),
                            taskId,
                            step.id
                        )
                    }
                } catch (enqueueFailure: Exception) {
                    val paused = withContext(Dispatchers.IO) { repository.pauseTask(taskId) }
                    paused?.plan?.steps?.filter {
                        it.status == StepStatus.APPROVED &&
                            it.capability == CapabilityId.SAVE_LOCAL_NOTE
                    }?.forEach { step ->
                        BackgroundOperations.cancelApprovedLocalNote(
                            getApplication<Application>(),
                            taskId,
                            step.id
                        )
                    }
                    throw enqueueFailure
                }
            }.onFailure { failure ->
                _uiState.update {
                    it.copy(planningError = failure.message ?: "The task could not be resumed.")
                }
            }
        }
    }

    fun updateLocalNote(noteId: String, text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.updateLocalNote(noteId, text) }
                .onFailure { failure ->
                    _uiState.update {
                        it.copy(planningError = failure.message ?: "The private note could not be updated.")
                    }
                }
        }
    }

    fun deleteLocalNote(noteId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.deleteLocalNote(noteId) }
                .onFailure { failure ->
                    _uiState.update {
                        it.copy(planningError = failure.message ?: "The private note could not be deleted.")
                    }
                }
        }
    }

    fun addMemory(title: String, category: MemoryCategory, content: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.addMemory(title, category, content) }
                .onFailure { failure ->
                    _uiState.update {
                        it.copy(planningError = failure.message ?: "The private memory could not be saved.")
                    }
                }
        }
    }

    fun updateMemory(id: String, title: String, category: MemoryCategory, content: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.updateMemory(id, title, category, content) }
                .onFailure { failure ->
                    _uiState.update {
                        it.copy(planningError = failure.message ?: "The private memory could not be updated.")
                    }
                }
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.deleteMemory(id) }
                .onFailure { failure ->
                    _uiState.update {
                        it.copy(planningError = failure.message ?: "The private memory could not be deleted.")
                    }
                }
        }
    }

    fun resolveUncertainStep(taskId: String, stepId: String, completed: Boolean) {
        if (blockIfStopped()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.resolveUncertainStep(taskId, stepId, completed) }
                .onFailure { failure ->
                    _uiState.update {
                        it.copy(
                            planningError = failure.message
                                ?: "The interrupted action outcome could not be recorded."
                        )
                    }
                }
        }
    }

    fun confirmHandoffOutcome(taskId: String, stepId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.confirmHandoffOutcome(taskId, stepId) }
                .onFailure { failure ->
                    _uiState.update {
                        it.copy(planningError = failure.message ?: "The handoff outcome could not be confirmed.")
                    }
                }
        }
    }

    fun rejectStep(taskId: String, stepId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            stepExecutionMutex.withLock {
                repository.setStepStatus(taskId, stepId, StepStatus.REJECTED, "Rejected by the user.")
            }
        }
    }

    fun removeStep(taskId: String, stepId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            stepExecutionMutex.withLock {
                runCatching { repository.removeStep(taskId, stepId) }
            }
        }
    }

    fun createSupabaseAccount(email: String, password: String) {
        if (_uiState.value.accountBusy) return
        if (!supabaseAuthClient.isConfigured) {
            _uiState.update {
                it.copy(accountStatus = "A dedicated SpaceDrive account project has not been configured yet.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(accountBusy = true, accountStatus = "Creating your SpaceDrive account…") }
            supabaseAuthClient.signUp(email, password).fold(
                onSuccess = { result ->
                    val session = result.session
                    if (result.confirmationRequired || session == null) {
                        _uiState.update {
                            it.copy(
                                accountBusy = false,
                                accountEmail = email.trim(),
                                accountStatus = "Check your email to confirm the account, then sign in here."
                            )
                        }
                    } else {
                        activateSupabaseAccount(session)
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(
                            accountBusy = false,
                            accountStatus = failure.message ?: "SpaceDrive account creation failed."
                        )
                    }
                }
            )
        }
    }

    fun requestSupabasePasswordRecovery(email: String) {
        if (_uiState.value.accountBusy) return
        if (!supabaseAuthClient.isConfigured) {
            _uiState.update {
                it.copy(accountStatus = "A dedicated SpaceDrive account project has not been configured yet.")
            }
            return
        }
        val emailValidation = SupabaseEndpointRules.validateEmail(email)
        if (emailValidation != null) {
            _uiState.update { it.copy(accountStatus = emailValidation) }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    accountBusy = true,
                    accountStatus = "Requesting a password recovery email…"
                )
            }
            supabaseAuthClient.requestPasswordRecovery(email).fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            accountBusy = false,
                            accountEmail = email.trim(),
                            accountStatus = "If an account exists for this address, Supabase will send a password recovery email. Follow the link using the recovery destination configured for this project, then sign in here with your new password."
                        )
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(
                            accountBusy = false,
                            accountStatus = failure.message ?: "The password recovery request could not be sent."
                        )
                    }
                }
            )
        }
    }

    fun signInSupabaseAccount(email: String, password: String) {
        if (_uiState.value.accountBusy) return
        if (!supabaseAuthClient.isConfigured) {
            _uiState.update {
                it.copy(accountStatus = "A dedicated SpaceDrive account project has not been configured yet.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(accountBusy = true, accountStatus = "Signing in securely…") }
            val result = supabaseAuthClient.signIn(email, password)
            if (result.isSuccess) {
                activateSupabaseAccount(result.getOrThrow())
            } else {
                val failure = result.exceptionOrNull()
                _uiState.update {
                    it.copy(
                        accountBusy = false,
                        accountStatus = failure?.message ?: "SpaceDrive sign-in failed."
                    )
                }
            }
        }
    }

    private suspend fun activateSupabaseAccount(session: SupabaseAccountSession) {
        val outcome = runCatching {
            withContext(Dispatchers.IO) {
                val device = registerCurrentSupabaseDevice(session)
                val proof = supabaseAuthClient.newDeviceProof()
                val deviceSession = supabaseAuthClient.openDeviceSession(
                    session = session,
                    deviceId = device.id,
                    deviceProof = proof
                ).getOrThrow()
                val authenticatedSession = session.copy(
                    deviceSessionId = deviceSession.id,
                    deviceProof = deviceSession.proof,
                    deviceSessionExpiresAtMs = deviceSession.expiresAtMs
                )
                saveSupabaseAccountSession(authenticatedSession)
                val devices = supabaseAuthClient.listDevices(
                    authenticatedSession,
                    deviceSession
                ).getOrThrow()
                val envelope = supabaseAuthClient.getSyncKeyEnvelope(
                    authenticatedSession,
                    deviceSession
                ).getOrThrow()
                val localSyncKey = repository.loadSetting(syncKeySettingKey(session.userId))
                val localSyncKeyValid = localSyncKey?.let {
                    runCatching {
                        java.util.Base64.getDecoder().decode(it).size == 32
                    }.getOrDefault(false)
                } == true
                Triple(
                    Triple(device, devices, envelope != null),
                    authenticatedSession,
                    localSyncKeyValid
                )
            }
        }
        outcome.fold(
            onSuccess = { result ->
                val (deviceState, authenticatedSession, syncKeyLocallyUnlocked) = result
                val (device, devices, envelopeExists) = deviceState
                withContext(Dispatchers.IO) { saveSupabaseAccountSession(authenticatedSession) }
                _uiState.update {
                    it.copy(
                        accountBusy = false,
                        accountEmail = authenticatedSession.email,
                        accountUserId = authenticatedSession.userId,
                        accountDeviceId = device.id,
                        accountDevices = devices,
                        accountStatus = "Signed in. This Android device is registered to your account.",
                        syncKeyEnvelopeExists = envelopeExists,
                        syncKeyUnlocked = envelopeExists && syncKeyLocallyUnlocked,
                        syncKeyStatus = when {
                            !envelopeExists -> "Create a recovery passphrase to enable encrypted sync across your devices."
                            syncKeyLocallyUnlocked -> "Your encrypted sync key is unlocked on this device."
                            else -> "Enter your recovery passphrase to unlock this device for sync."
                        }
                    )
                }
            },
            onFailure = { failure ->
                _uiState.update {
                    it.copy(
                        accountBusy = false,
                        accountEmail = session.email,
                        accountUserId = session.userId,
                        accountDeviceId = null,
                        syncKeyUnlocked = false,
                        accountStatus = "Signed in, but device registration is incomplete: " +
                            (failure.message ?: "unknown error")
                    )
                }
            }
        )
    }

    private suspend fun restoreSupabaseAccountSession() {
        _uiState.update {
            it.copy(
                accountConfigured = supabaseAuthClient.isConfigured,
                accountStatus = if (supabaseAuthClient.isConfigured) {
                    "Create an account or sign in to register this device."
                } else {
                    "A dedicated SpaceDrive account project has not been configured yet."
                }
            )
        }
        if (!supabaseAuthClient.isConfigured) return

        val saved = withContext(Dispatchers.IO) { loadSupabaseAccountSession() } ?: return
        val session = if (saved.expiresAtMs <= System.currentTimeMillis() + 60_000L) {
            supabaseAuthClient.refresh(saved).getOrNull()
        } else {
            saved
        }
        if (session == null) {
            withContext(Dispatchers.IO) { clearSupabaseAccountSession() }
            _uiState.update {
                it.copy(
                    accountStatus = "Your saved account session expired. Sign in again.",
                    accountEmail = null,
                    accountUserId = null,
                    accountDeviceId = null,
                    accountDevices = emptyList(),
                    syncKeyEnvelopeExists = false,
                    syncKeyUnlocked = false,
                    syncKeyStatus = "Sign in to access the encrypted sync key."
                )
            }
            return
        }
        activateSupabaseAccount(session)
    }

    fun refreshSupabaseDevices() {
        if (_uiState.value.accountBusy) return
        viewModelScope.launch {
            val session = withContext(Dispatchers.IO) { loadSupabaseAccountSession() }
            if (session == null) {
                _uiState.update { it.copy(accountStatus = "Sign in to manage connected devices.") }
                return@launch
            }
            _uiState.update { it.copy(accountBusy = true, accountStatus = "Refreshing connected devices…") }
            supabaseAuthClient.listDevices(
                session,
                requireDeviceSession(session)
            ).fold(
                onSuccess = { devices ->
                    _uiState.update {
                        it.copy(accountBusy = false, accountDevices = devices, accountStatus = "Device list updated.")
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(accountBusy = false, accountStatus = failure.message ?: "Could not load devices.")
                    }
                }
            )
        }
    }

    fun revokeSupabaseDevice(deviceId: String) {
        if (_uiState.value.accountBusy) return
        viewModelScope.launch {
            val session = withContext(Dispatchers.IO) { loadSupabaseAccountSession() }
            if (session == null) return@launch
            _uiState.update { it.copy(accountBusy = true, accountStatus = "Revoking device access…") }
            supabaseAuthClient.revokeDevice(
                session,
                deviceId,
                requireDeviceSession(session)
            ).fold(
                onSuccess = {
                    if (deviceId == _uiState.value.accountDeviceId) {
                        supabaseAuthClient.signOut(session)
                        withContext(Dispatchers.IO) { clearSupabaseAccountSession() }
                        _uiState.update {
                            it.copy(
                                accountBusy = false,
                                accountEmail = null,
                                accountUserId = null,
                                accountDeviceId = null,
                                accountDevices = emptyList(),
                                syncKeyEnvelopeExists = false,
                                syncKeyUnlocked = false,
                                syncKeyStatus = "This device was revoked.",
                                accountStatus = "This device was revoked and signed out."
                            )
                        }
                    } else {
                        supabaseAuthClient.listDevices(
                            session,
                            requireDeviceSession(session)
                        ).fold(
                            onSuccess = { devices ->
                                _uiState.update {
                                    it.copy(accountBusy = false, accountDevices = devices, accountStatus = "Device access revoked.")
                                }
                            },
                            onFailure = {
                                _uiState.update {
                                    it.copy(accountBusy = false, accountStatus = "Device was revoked; refresh the list to confirm.")
                                }
                            }
                        )
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(accountBusy = false, accountStatus = failure.message ?: "Device revocation failed.")
                    }
                }
            )
        }
    }

    fun signOutSupabaseAccount() {
        if (_uiState.value.accountBusy) return
        viewModelScope.launch {
            val session = withContext(Dispatchers.IO) { loadSupabaseAccountSession() }
            if (session == null) return@launch
            _uiState.update { it.copy(accountBusy = true, accountStatus = "Closing this device session and signing out…") }
            val deviceSession = runCatching { requireDeviceSession(session) }.getOrNull()
            val closeResult = deviceSession?.let {
                supabaseAuthClient.closeDeviceSession(session, it)
            }
            val signOutResult = supabaseAuthClient.signOut(session)
            withContext(Dispatchers.IO) { clearSupabaseAccountSession() }
            val warning = when {
                closeResult?.isFailure == true -> " The server could not confirm device-session closure; the proof will expire automatically."
                signOutResult.isFailure -> " The server could not confirm account sign-out; the local session was cleared."
                else -> ""
            }
            _uiState.update {
                it.copy(
                    accountBusy = false,
                    accountEmail = null,
                    accountUserId = null,
                    accountDeviceId = null,
                    accountDevices = emptyList(),
                    syncKeyEnvelopeExists = false,
                    syncKeyUnlocked = false,
                    syncKeyStatus = "Sign in to access your encrypted sync key.",
                    syncStatus = "Sign in to sync this device.",
                    accountStatus = "Signed out locally. This device remains enrolled and can sign in again.$warning"
                )
            }
        }
    }

    fun syncNow() {
        if (_uiState.value.accountBusy || _uiState.value.syncBusy) return
        val state = _uiState.value
        val userId = state.accountUserId
        val deviceId = state.accountDeviceId
        if (userId.isNullOrBlank() || deviceId.isNullOrBlank()) {
            _uiState.update { it.copy(syncStatus = "Sign in and register this device before syncing.") }
            return
        }
        if (!state.syncKeyUnlocked) {
            _uiState.update { it.copy(syncStatus = "Unlock the encrypted sync key before syncing.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(syncBusy = true, syncStatus = "Synchronizing encrypted tasks and notes…") }
            val result = runCatching {
                val session = withContext(Dispatchers.IO) { loadSupabaseAccountSession() }
                    ?: error("Sign in again before syncing.")
                val deviceSession = requireDeviceSession(session)
                val encodedKey = withContext(Dispatchers.IO) {
                    repository.loadSetting(syncKeySettingKey(userId))
                } ?: error("The encrypted sync key is not available on this device.")
                val syncKey = java.util.Base64.getDecoder().decode(encodedKey)
                try {
                    syncCoordinator.syncOnce(
                        session = session,
                        deviceSession = deviceSession,
                        deviceId = deviceId,
                        syncKey = syncKey
                    ).getOrThrow()
                } finally {
                    syncKey.fill(0)
                }
            }
            result.fold(
                onSuccess = { report ->
                    _uiState.update {
                        it.copy(
                            syncBusy = false,
                            pendingSyncConflicts = report.conflicts.size,
                            syncConflicts = report.conflicts,
                            lastSyncAtMs = System.currentTimeMillis(),
                            syncStatus = if (report.conflicts.isNotEmpty()) {
                                "Sync finished: " + report.uploaded + " uploaded, " +
                                    report.downloaded + " downloaded. " +
                                    report.conflicts.size + " conflict(s) need your decision."
                            } else {
                                "Sync complete: " + report.uploaded + " uploaded, " +
                                    report.downloaded + " downloaded."
                            }
                        )
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(
                            syncBusy = false,
                            syncStatus = failure.message ?: "Sync failed. Local data remains on this device."
                        )
                    }
                }
            )
        }
    }

    fun resolveSyncConflict(conflictId: String, keepThisDevice: Boolean) {
        if (_uiState.value.accountBusy || _uiState.value.syncBusy) return
        val conflict = _uiState.value.syncConflicts.firstOrNull { it.id == conflictId } ?: return
        val userId = _uiState.value.accountUserId ?: return

        viewModelScope.launch {
            _uiState.update { it.copy(syncBusy = true, syncStatus = "Resolving sync conflict…") }
            val result = runCatching {
                val session = withContext(Dispatchers.IO) { loadSupabaseAccountSession() }
                    ?: error("Sign in again to resolve this sync conflict.")
                val deviceSession = requireDeviceSession(session)
                val conflictsCreatedAtMs = java.time.Instant.parse(conflict.createdAt).toEpochMilli()
                if (keepThisDevice) {
                    val encodedKey = withContext(Dispatchers.IO) {
                        repository.loadSetting(syncKeySettingKey(userId))
                    } ?: error("The local sync key is not available.")
                    val syncKey = java.util.Base64.getDecoder().decode(encodedKey)
                    val chosenLocalPlaintext = try {
                        UserSyncKeyCrypto.decryptPayload(
                            syncKey,
                            userId,
                            conflict.entityType,
                            conflict.entityId,
                            conflict.localCiphertext
                        )
                    } finally {
                        syncKey.fill(0)
                    }
                    val chosenDeleted = runCatching {
                        JSONObject(chosenLocalPlaintext).optBoolean("deleted", false)
                    }.getOrDefault(false)
                    val payloadHash = SupabaseEndpointRules.sha256(conflict.localCiphertext)
                    supabaseAuthClient.resolveSyncConflict(
                        session = session,
                        deviceSession = deviceSession,
                        conflictId = conflict.id,
                        resolution = "keep_local",
                        payloadSha256 = payloadHash,
                        deleted = chosenDeleted
                    ).getOrThrow()
                    val serverItem = supabaseAuthClient.listSyncItems(session, deviceSession)
                        .getOrThrow()
                        .firstOrNull {
                            it.entityType == conflict.entityType && it.entityId == conflict.entityId
                        } ?: error("The server did not return the resolved sync record.")
                    repository.markConflictResolvedKeepLocal(
                        entityType = conflict.entityType,
                        entityId = conflict.entityId,
                        serverVersion = serverItem.version,
                        payloadSha256 = payloadHash,
                        chosenLocalPlaintext = chosenLocalPlaintext,
                        chosenDeleted = chosenDeleted
                    )
                } else {
                    supabaseAuthClient.resolveSyncConflict(
                        session = session,
                        deviceSession = deviceSession,
                        conflictId = conflict.id,
                        resolution = "keep_remote"
                    ).getOrThrow()
                    val serverItem = supabaseAuthClient.listSyncItems(session, deviceSession)
                        .getOrThrow()
                        .firstOrNull {
                            it.entityType == conflict.entityType && it.entityId == conflict.entityId
                        }
                    if (serverItem == null) {
                        repository.applyRemoteSyncChange(
                            entityType = conflict.entityType,
                            entityId = conflict.entityId,
                            plaintext = null,
                            serverVersion = 0,
                            payloadSha256 = "",
                            deleted = true,
                            remoteUpdatedAt = conflictsCreatedAtMs,
                            forceReplaceDirty = true
                        )
                    } else {
                        val plaintext = if (serverItem.deleted) null else {
                            val encodedKey = withContext(Dispatchers.IO) {
                                repository.loadSetting(syncKeySettingKey(userId))
                            } ?: error("The local sync key is not available.")
                            val syncKey = java.util.Base64.getDecoder().decode(encodedKey)
                            try {
                                UserSyncKeyCrypto.decryptPayload(
                                    syncKey,
                                    userId,
                                    serverItem.entityType,
                                    serverItem.entityId,
                                    serverItem.ciphertext
                                )
                            } finally {
                                syncKey.fill(0)
                            }
                        }
                        repository.applyRemoteSyncChange(
                            entityType = serverItem.entityType,
                            entityId = serverItem.entityId,
                            plaintext = plaintext,
                            serverVersion = serverItem.version,
                            payloadSha256 = serverItem.payloadSha256,
                            deleted = serverItem.deleted,
                            remoteUpdatedAt = serverItem.updatedAtMs,
                            forceReplaceDirty = true
                        )
                    }
                }
                supabaseAuthClient.listPendingSyncConflicts(session, deviceSession).getOrThrow()
            }
            result.fold(
                onSuccess = { remaining ->
                    _uiState.update {
                        it.copy(
                            syncBusy = false,
                            syncConflicts = remaining,
                            pendingSyncConflicts = remaining.size,
                            syncStatus = if (remaining.isEmpty()) {
                                "Sync conflict resolved. No conflicts remain."
                            } else {
                                "Conflict resolved. " + remaining.size + " conflict(s) still need your decision."
                            }
                        )
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(
                            syncBusy = false,
                            syncStatus = failure.message ?: "Could not resolve this sync conflict."
                        )
                    }
                }
            )
        }
    }

    fun createSyncKeyRecovery(passphrase: String) {
        if (_uiState.value.accountBusy) return
        val userId = _uiState.value.accountUserId
        if (userId.isNullOrBlank()) {
            _uiState.update { it.copy(syncKeyStatus = "Sign in to set up encrypted sync.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(accountBusy = true, syncKeyStatus = "Creating your encrypted sync key…") }
            val result = runCatching {
                val session = withContext(Dispatchers.IO) { loadSupabaseAccountSession() }
                    ?: error("Sign in again to set up encrypted sync.")
                val deviceSession = requireDeviceSession(session)
                val existing = supabaseAuthClient.getSyncKeyEnvelope(session, deviceSession).getOrThrow()
                if (existing != null) {
                    _uiState.update {
                        it.copy(
                            accountBusy = false,
                            syncKeyEnvelopeExists = true,
                            syncKeyUnlocked = false,
                            syncKeyStatus = "A sync key already exists. Enter its recovery passphrase to unlock it; it will not be overwritten."
                        )
                    }
                    return@launch
                }

                val created = UserSyncKeyCrypto.createEnvelope(userId, passphrase)
                try {
                    val localEncoded = java.util.Base64.getEncoder().encodeToString(created.plaintextSyncKey)
                    withContext(Dispatchers.IO) {
                        repository.saveSetting(syncKeySettingKey(userId), localEncoded)
                    }
                    supabaseAuthClient.createSyncKeyEnvelope(
                        session = session,
                        deviceSession = deviceSession,
                        envelope = created.envelope
                    ).getOrThrow()
                } catch (failure: Exception) {
                    withContext(Dispatchers.IO) {
                        repository.saveSetting(syncKeySettingKey(userId), "")
                    }
                    throw failure
                } finally {
                    created.plaintextSyncKey.fill(0)
                }
            }
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            accountBusy = false,
                            syncKeyEnvelopeExists = true,
                            syncKeyUnlocked = true,
                            syncKeyStatus = "Encrypted sync key created and saved. Keep your recovery passphrase safe; it cannot be recovered by SpaceDrive."
                        )
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(
                            accountBusy = false,
                            syncKeyStatus = failure.message ?: "Could not create the encrypted sync key."
                        )
                    }
                }
            )
        }
    }

    fun unlockSyncKeyRecovery(passphrase: String) {
        if (_uiState.value.accountBusy) return
        val userId = _uiState.value.accountUserId
        if (userId.isNullOrBlank()) {
            _uiState.update { it.copy(syncKeyStatus = "Sign in to unlock encrypted sync.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(accountBusy = true, syncKeyStatus = "Unlocking your encrypted sync key…") }
            val result = runCatching {
                val session = withContext(Dispatchers.IO) { loadSupabaseAccountSession() }
                    ?: error("Sign in again to unlock encrypted sync.")
                val deviceSession = requireDeviceSession(session)
                val envelope = supabaseAuthClient.getSyncKeyEnvelope(session, deviceSession)
                    .getOrThrow()
                    ?: error("No sync key has been created for this account yet.")

                val recovered = UserSyncKeyCrypto.unwrapEnvelope(userId, passphrase, envelope)
                try {
                    val encoded = java.util.Base64.getEncoder().encodeToString(recovered)
                    withContext(Dispatchers.IO) {
                        repository.saveSetting(syncKeySettingKey(userId), encoded)
                    }
                } finally {
                    recovered.fill(0)
                }
            }
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            accountBusy = false,
                            syncKeyEnvelopeExists = true,
                            syncKeyUnlocked = true,
                            syncKeyStatus = "Recovery accepted. The encrypted sync key is now unlocked on this device."
                        )
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(
                            accountBusy = false,
                            syncKeyStatus = failure.message ?: "Could not unlock the sync key."
                        )
                    }
                }
            )
        }
    }

    private fun syncKeySettingKey(userId: String) = "spacedrive_user_sync_key_v1:$userId"

    private suspend fun registerCurrentSupabaseDevice(
        session: SupabaseAccountSession
    ): SupabaseDevice {
        val localDeviceId = repository.loadSetting("spacedrive_device_identity_v1")
            ?.takeIf { runCatching { UUID.fromString(it) }.isSuccess }
            ?: UUID.randomUUID().toString().also {
                repository.saveSetting("spacedrive_device_identity_v1", it)
            }
        val fingerprint = SupabaseEndpointRules.sha256("spacedrive-device-v1:$localDeviceId")
        val displayName = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .take(80)
            .ifBlank { "Android device" }
        return supabaseAuthClient.registerDevice(
            session = session,
            deviceFingerprintHash = fingerprint,
            displayName = displayName,
            appVersion = BuildConfig.VERSION_NAME
        ).getOrThrow()
    }

    private suspend fun saveSupabaseAccountSession(session: SupabaseAccountSession) {
        val encoded = JSONObject()
            .put("access_token", session.accessToken)
            .put("refresh_token", session.refreshToken)
            .put("user_id", session.userId)
            .put("email", session.email)
            .put("expires_at_ms", session.expiresAtMs)
            .put("device_session_id", session.deviceSessionId)
            .put("device_proof", session.deviceProof)
            .put("device_session_expires_at_ms", session.deviceSessionExpiresAtMs)
            .toString()
        repository.saveSetting("supabase_account_session_v1", encoded)
    }

    private suspend fun loadSupabaseAccountSession(): SupabaseAccountSession? {
        val encoded = repository.loadSetting("supabase_account_session_v1")
            ?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val value = JSONObject(encoded)
            SupabaseAccountSession(
                accessToken = value.getString("access_token"),
                refreshToken = value.getString("refresh_token"),
                userId = value.getString("user_id"),
                email = value.optString("email"),
                expiresAtMs = value.getLong("expires_at_ms"),
                deviceSessionId = value.optString("device_session_id").takeIf { it.isNotBlank() && it != "null" },
                deviceProof = value.optString("device_proof").takeIf { it.isNotBlank() && it != "null" },
                deviceSessionExpiresAtMs = value.optLong("device_session_expires_at_ms").takeIf { it > 0L }
            )
        }.getOrNull()
    }

    private fun requireDeviceSession(session: SupabaseAccountSession): SupabaseDeviceSession {
        val id = session.deviceSessionId
            ?: throw IllegalStateException("This device has no active SpaceDrive device session. Sign in again.")
        val proof = session.deviceProof
            ?: throw IllegalStateException("This device has no active SpaceDrive device proof. Sign in again.")
        val expiresAt = session.deviceSessionExpiresAtMs ?: 0L
        require(expiresAt > System.currentTimeMillis()) {
            "This device session has expired. Sign in again to renew device access."
        }
        return SupabaseDeviceSession(id, proof, expiresAt)
    }

    private suspend fun clearSupabaseAccountSession() {
        repository.saveSetting("supabase_account_session_v1", "")
    }

    fun setAiRoutingMode(mode: AiRoutingMode) {
        _uiState.update { it.copy(aiRoutingMode = mode) }
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveSetting("ai_routing_mode", mode.name)
        }
    }

    fun setCloudAiEnabled(enabled: Boolean) {
        if (blockIfStopped()) return
        val current = _uiState.value
        if (enabled && !current.cloudConfigured) {
            _uiState.update {
                it.copy(cloudAiEnabled = false, cloudStatus = "Cloud AI needs a configured HTTPS endpoint and a paired device session.")
            }
            return
        }
        val consentExpiry = CloudConsentPolicy.expiryFor(
            enabled = enabled,
            nowMs = System.currentTimeMillis()
        )
        _uiState.update {
            it.copy(
                cloudAiEnabled = enabled,
                cloudAiConsentExpiresAtMs = consentExpiry
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveSetting("cloud_ai_enabled", enabled.toString())
            repository.saveSetting("cloud_ai_consent_expires_at_ms", consentExpiry.toString())
        }
    }

    fun testCloudConnection() {
        if (blockIfStopped() || _uiState.value.cloudConnectionTesting) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    cloudConnectionTesting = true,
                    cloudConnectionStatus = "Checking HTTPS gateway and server-side rate-limit storage…"
                )
            }
            cloudPlanner.testConnection().fold(
                onSuccess = { status ->
                    _uiState.update {
                        it.copy(cloudConnectionTesting = false, cloudConnectionStatus = status)
                    }
                },
                onFailure = { failure ->
                    _uiState.update {
                        it.copy(
                            cloudConnectionTesting = false,
                            cloudConnectionStatus = failure.message ?: "Cloud connection check failed."
                        )
                    }
                }
            )
        }
    }

    fun connectCloudDevice(pairingCode: String) {
        if (_uiState.value.cloudConnecting) return
        val code = pairingCode.trim()
        if (!PairingCodeRules.isValid(code)) {
            _uiState.update { it.copy(cloudStatus = "Enter a valid 32-character one-time pairing code.") }
            return
        }
        if (BuildConfig.SPACEDRIVE_CLOUD_AI_URL.isBlank()) {
            _uiState.update { it.copy(cloudStatus = "This build does not have a SpaceDrive cloud endpoint configured.") }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(cloudConnecting = true, cloudStatus = "Pairing this phone securely…")
            }
            try {
                val deviceId = withContext(Dispatchers.IO) {
                    repository.loadSetting("cloud_device_id")?.takeIf { it.isNotBlank() }
                        ?: UUID.randomUUID().toString().also {
                            repository.saveSetting("cloud_device_id", it)
                        }
                }
                val deviceName = listOf(Build.MANUFACTURER, Build.MODEL)
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                    .take(80)
                    .ifBlank { "Android device" }

                cloudAuthClient.enroll(code, deviceId, deviceName).fold(
                    onSuccess = { credentials ->
                        withContext(Dispatchers.IO) {
                            saveStoredCloudSession(credentials)
                            repository.saveSetting("cloud_device_id", credentials.deviceId)
                            repository.saveSetting("cloud_ai_enabled", "false")
                        }
                        _uiState.update {
                            it.copy(
                                cloudConnecting = false,
                                cloudTokenSaved = true,
                                cloudConfigured = true,
                                cloudAiEnabled = false,
                                cloudStatus = "This phone is securely paired. Cloud AI remains off until you enable it."
                            )
                        }
                    },
                    onFailure = { failure ->
                        _uiState.update {
                            it.copy(
                                cloudConnecting = false,
                                cloudStatus = failure.message ?: "SpaceDrive could not pair this device."
                            )
                        }
                    }
                )
            } catch (failure: Exception) {
                _uiState.update {
                    it.copy(
                        cloudConnecting = false,
                        cloudStatus = failure.message ?: "SpaceDrive could not pair this device."
                    )
                }
            }
        }
    }

    private suspend fun loadStoredCloudSession(): StoredCloudSession? {
        val raw = repository.loadSetting("cloud_session_v1")?.takeIf { it.isNotBlank() }
            ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val access = json.optString("access_token")
            val refresh = json.optString("refresh_token")
            val expiresAt = json.optLong("expires_at_ms", 0L)
            val deviceId = json.optString("device_id")
            require(refresh.startsWith("sd1.") && refresh.length in 40..256)
            StoredCloudSession(access, refresh, expiresAt, deviceId)
        }.getOrNull()
    }

    private suspend fun saveStoredCloudSession(credentials: CloudCredentials) {
        val encoded = JSONObject()
            .put("access_token", credentials.accessToken)
            .put("refresh_token", credentials.refreshToken)
            .put("expires_at_ms", credentials.expiresAtMs)
            .put("device_id", credentials.deviceId)
            .toString()
        repository.saveSetting("cloud_session_v1", encoded)
    }

    private suspend fun clearStoredCloudSession() {
        repository.saveSetting("cloud_session_v1", "")
        // Clear credentials written by the previous manually-issued-token beta flow.
        repository.saveSetting("cloud_access_token", "")
        repository.saveSetting("cloud_refresh_token", "")
        repository.saveSetting("cloud_access_expires_at_ms", "0")
        repository.saveSetting("cloud_ai_enabled", "false")
    }

    private suspend fun migrateOrLoadCloudSession(): Boolean {
        val current = loadStoredCloudSession()
        if (current != null) {
            clearLegacyCloudCredentialRows()
            return true
        }

        val legacyRefresh = repository.loadSetting("cloud_refresh_token").orEmpty()
        val legacyAccess = repository.loadSetting("cloud_access_token").orEmpty()
        if (legacyRefresh.startsWith("sd1.") && legacyAccess.isNotBlank()) {
            val migrated = CloudCredentials(
                accessToken = legacyAccess,
                refreshToken = legacyRefresh,
                expiresAtMs = repository.loadSetting("cloud_access_expires_at_ms")?.toLongOrNull() ?: 0L,
                deviceId = repository.loadSetting("cloud_device_id").orEmpty()
            )
            saveStoredCloudSession(migrated)
            clearLegacyCloudCredentialRows()
            return true
        }

        // A legacy static JWT has no revocable server session and is no longer accepted.
        if (legacyAccess.isNotBlank() || legacyRefresh.isNotBlank()) {
            clearLegacyCloudCredentialRows()
            repository.saveSetting("cloud_ai_enabled", "false")
        }
        return false
    }

    private suspend fun clearLegacyCloudCredentialRows() {
        repository.saveSetting("cloud_access_token", "")
        repository.saveSetting("cloud_refresh_token", "")
        repository.saveSetting("cloud_access_expires_at_ms", "0")
    }

    private suspend fun validCloudAccessToken(): String? {
        return cloudCredentialMutex.withLock {
            val saved = loadStoredCloudSession() ?: return@withLock null
            if (saved.accessToken.isNotBlank() &&
                saved.expiresAtMs > System.currentTimeMillis() + 60_000L
            ) {
                return@withLock saved.accessToken
            }

            val credentials = cloudAuthClient.refresh(saved.refreshToken).getOrElse { failure ->
                val message = failure.message.orEmpty()
                val sessionRejected = message.contains("expired or revoked", ignoreCase = true) ||
                    message.contains("refresh token", ignoreCase = true) ||
                    message.contains("session is invalid", ignoreCase = true)
                if (sessionRejected) {
                    clearStoredCloudSession()
                    _uiState.update {
                        it.copy(
                            cloudTokenSaved = false,
                            cloudConfigured = false,
                            cloudAiEnabled = false,
                            cloudStatus = "This device session expired or was revoked. Pair this phone again to reconnect. Local AI is still available."
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            cloudStatus = failure.message
                                ?: "Cloud credentials could not be refreshed. Local AI remains available."
                        )
                    }
                }
                throw failure
            }
            saveStoredCloudSession(credentials)
            credentials.accessToken
        }
    }

    fun removeCloudAccessToken() {
        if (_uiState.value.cloudConnecting) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(cloudConnecting = true, cloudStatus = "Revoking this phone's cloud session…")
            }
            cloudCredentialMutex.withLock {
                val refreshToken = loadStoredCloudSession()?.refreshToken.orEmpty()
                cloudAuthClient.revoke(refreshToken).fold(
                    onSuccess = {
                        clearStoredCloudSession()
                        _uiState.update {
                            it.copy(
                                cloudConnecting = false,
                                cloudTokenSaved = false,
                                cloudConfigured = false,
                                cloudAiEnabled = false,
                                cloudStatus = "This phone's cloud session was revoked and its credentials were removed."
                            )
                        }
                    },
                    onFailure = { failure ->
                        _uiState.update {
                            it.copy(
                                cloudConnecting = false,
                                cloudStatus = (failure.message
                                    ?: "Remote revocation could not be confirmed.") +
                                    " Your saved credentials were kept so you can retry; local-only mode remains available."
                            )
                        }
                    }
                )
            }
        }
    }

    fun setDarkTheme(enabled: Boolean) {
        _uiState.update { it.copy(darkTheme = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveSetting("dark_theme", enabled.toString())
        }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            stepExecutionMutex.withLock {
                try {
                    repository.deleteTask(taskId)
                    _uiState.update {
                        it.copy(
                            latestTaskId = if (it.latestTaskId == taskId) null else it.latestTaskId,
                            planningError = null
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    _uiState.update {
                        it.copy(planningError = failure.message ?: "Task could not be deleted.")
                    }
                }
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            stepExecutionMutex.withLock {
                repository.clearHistory()
                _uiState.update { it.copy(latestTaskId = null, planningError = null) }
            }
        }
    }

    override fun onCleared() {
        planningJob?.cancel()
        codeRunJob?.cancel()
        cloudPlanner.cancelActiveCodeRun()
        localModel.close()
        super.onCleared()
    }
}
