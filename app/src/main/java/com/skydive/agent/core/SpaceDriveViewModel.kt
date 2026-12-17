package com.skydive.agent.core

import android.app.Application
import android.net.Uri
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import java.util.concurrent.ConcurrentHashMap

data class SpaceDriveUiState(
    val tasks: List<TaskRecord> = emptyList(),
    val notes: List<PrivateNote> = emptyList(),
    val modelInstalled: Boolean = false,
    val modelLoaded: Boolean = false,
    val modelBusy: Boolean = false,
    val modelStatus: String = "Local model not installed",
    val aiRoutingMode: AiRoutingMode = AiRoutingMode.AUTOMATIC,
    val cloudAiEnabled: Boolean = false,
    val cloudEndpointConfigured: Boolean = false,
    val cloudTokenSaved: Boolean = false,
    val cloudConfigured: Boolean = false,
    val cloudStatus: String = "Cloud AI is not configured in this build.",
    val downloadId: Long? = null,
    val downloadProgress: Int = 0,
    val planning: Boolean = false,
    val planningError: String? = null,
    val latestTaskId: String? = null,
    val darkTheme: Boolean = false,
    val deviceReport: String = "",
    val benchmarkReport: String? = null
)

class SpaceDriveViewModel(application: Application) : AndroidViewModel(application) {
    private val database = SpaceDriveDatabase.get(application)
    private val vault = KeystoreVault()
    private val repository = TaskRepository(
        database.taskDao(),
        database.noteDao(),
        database.secureSettingDao(),
        vault
    )
    private val downloads = ModelDownloadManager(application)
    private val localModel = LiteRtLocalModelEngine(application)
    private val cloudPlanner = CloudTaskPlanner(application, BuildConfig.SPACEDRIVE_CLOUD_AI_URL) {
        repository.loadSetting("cloud_access_token")
    }
    private val planner = TaskPlanner(localModel, cloudPlanner)
    private val executor = ApprovedActionExecutor(application, database.noteDao(), vault)

    private val _uiState = MutableStateFlow(SpaceDriveUiState())
    val uiState: StateFlow<SpaceDriveUiState> = _uiState.asStateFlow()

    private var planningJob: Job? = null
    private var downloadMonitor: Job? = null
    private val activeStepExecutions = ConcurrentHashMap.newKeySet<String>()
    private val stepExecutionMutex = Mutex()

    init {
        refreshDeviceProfile()
        viewModelScope.launch {
            repository.markInterruptedTasks()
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
            val dark = withContext(Dispatchers.IO) {
                repository.loadSetting("dark_theme") == "true"
            }
            _uiState.update { it.copy(darkTheme = dark) }
        }
        viewModelScope.launch {
            val cloudSettings = withContext(Dispatchers.IO) {
                val tokenSaved = !repository.loadSetting("cloud_access_token").isNullOrBlank()
                val mode = runCatching {
                    AiRoutingMode.valueOf(repository.loadSetting("ai_routing_mode") ?: AiRoutingMode.AUTOMATIC.name)
                }.getOrDefault(AiRoutingMode.AUTOMATIC)
                val enabled = repository.loadSetting("cloud_ai_enabled") == "true"
                Triple(tokenSaved, mode, enabled)
            }
            val endpointConfigured = BuildConfig.SPACEDRIVE_CLOUD_AI_URL.isNotBlank()
            val connected = endpointConfigured && cloudSettings.first
            val enabled = cloudSettings.third && connected
            _uiState.update {
                it.copy(
                    aiRoutingMode = cloudSettings.second,
                    cloudAiEnabled = enabled,
                    cloudEndpointConfigured = endpointConfigured,
                    cloudTokenSaved = cloudSettings.first,
                    cloudConfigured = connected,
                    cloudStatus = when {
                        !endpointConfigured -> "Cloud endpoint is not configured in this build."
                        !cloudSettings.first -> "Add a SpaceDrive cloud access token to connect."
                        else -> "Cloud endpoint and access token are saved. The server validates the token on each request."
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
        val report = runCatching {
            DeviceProfiler.inspect(getApplication()).asReport()
        }.getOrElse { "Device profile unavailable: " + (it.message ?: "unknown error") }
        _uiState.update { it.copy(deviceReport = report) }
    }

    fun downloadModel() {
        if (_uiState.value.modelBusy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(modelBusy = true, modelStatus = "Checking storage before download…", planningError = null)
            }
            val profile = withContext(Dispatchers.IO) {
                DeviceProfiler.inspect(getApplication())
            }
            val blockReason = DeviceProfiler.modelDownloadBlockReason(profile)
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
        if (_uiState.value.modelBusy || _uiState.value.modelInstalled) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(modelBusy = true, modelStatus = "Importing existing model and verifying SHA-256…", planningError = null)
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
                            modelStatus = "Existing model imported into private storage and SHA-256 verified. No model download was used."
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
        if (_uiState.value.modelBusy || _uiState.value.modelLoaded) return
        viewModelScope.launch {
            _uiState.update { it.copy(modelBusy = true, modelStatus = "Checking device resources…") }
            val profile = withContext(Dispatchers.IO) {
                DeviceProfiler.inspect(getApplication())
            }
            _uiState.update { it.copy(deviceReport = profile.asReport()) }
            val blockReason = DeviceProfiler.modelLoadBlockReason(profile)
            if (blockReason != null) {
                _uiState.update { it.copy(modelBusy = false, modelStatus = blockReason) }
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

            _uiState.update { it.copy(modelStatus = "Loading Qwen3 on the device CPU…") }
            val loadResult = localModel.load(modelFile.getOrThrow())
            loadResult.fold(
                onSuccess = { elapsed ->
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

    fun releaseModelForMemoryPressure() {
        if (!localModel.isLoaded) return
        planningJob?.cancel()
        localModel.cancelCurrentGeneration()
        viewModelScope.launch {
            _uiState.update {
                it.copy(modelBusy = true, planning = false, modelStatus = "Android reported memory pressure. Releasing local model memory…")
            }
            val result = localModel.unload()
            _uiState.update {
                it.copy(
                    modelBusy = false,
                    modelLoaded = false,
                    modelStatus = if (result.isSuccess) {
                        "Local model was unloaded automatically to protect Android memory. Lightweight mode remains available."
                    } else {
                        "Android reported memory pressure. The local model could not be released cleanly: " +
                            (result.exceptionOrNull()?.message ?: "unknown error")
                    }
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
        if (!localModel.isLoaded || _uiState.value.modelBusy) return
        viewModelScope.launch {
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
            val firstChunkTimes = results.mapNotNull { it.firstChunkLatencyMs }.sorted()
            val medianFirstChunk = firstChunkTimes.getOrNull(firstChunkTimes.size / 2)
            val totalCharacters = results.sumOf { it.outputCharacters }
            val totalMs = results.sumOf { it.totalLatencyMs }.coerceAtLeast(1L)
            val charsPerSecond = totalCharacters * 1000.0 / totalMs.toDouble()

            val report = buildString {
                appendLine("Skydive local model benchmark")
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
                appendLine("Battery before / after: " + before.batteryPercent + "% / " + after.batteryPercent + "%")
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

    fun planTask(request: String) {
        if (_uiState.value.planning) return
        planningJob?.cancel()
        planningJob = viewModelScope.launch {
            _uiState.update { it.copy(planning = true, planningError = null) }
            val routingState = _uiState.value
            val preferences = AiRoutingPreferences(
                mode = routingState.aiRoutingMode,
                allowCloudAi = routingState.cloudAiEnabled && routingState.cloudConfigured
            )
            val result = planner.createPlan(request, preferences)
            result.fold(
                onSuccess = { plan ->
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
        }
    }

    fun cancelTaskPlanning() {
        localModel.cancelCurrentGeneration()
        planningJob?.cancel()
        _uiState.update { it.copy(planning = false, planningError = "Task planning cancelled.") }
    }

    fun approveAndExecute(taskId: String, stepId: String) {
        // A rapid double-tap must not enqueue the same side effect twice.
        val executionKey = "$taskId:$stepId"
        if (!activeStepExecutions.add(executionKey)) return

        viewModelScope.launch {
            try {
                stepExecutionMutex.withLock {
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
                    withContext(Dispatchers.IO) {
                        repository.setStepStatus(
                            taskId,
                            stepId,
                            StepStatus.ATTEMPTED,
                            "User approved this exact step."
                        )
                    }
                    val outcome = executor.execute(approvedStep)
                    withContext(Dispatchers.IO) {
                        repository.setStepStatus(taskId, stepId, outcome.status, outcome.message)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _uiState.update { it.copy(planningError = failure.message ?: "Action was not completed.") }
            } finally {
                activeStepExecutions.remove(executionKey)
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

    fun setAiRoutingMode(mode: AiRoutingMode) {
        _uiState.update { it.copy(aiRoutingMode = mode) }
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveSetting("ai_routing_mode", mode.name)
        }
    }

    fun setCloudAiEnabled(enabled: Boolean) {
        val current = _uiState.value
        if (enabled && !current.cloudConfigured) {
            _uiState.update {
                it.copy(cloudAiEnabled = false, cloudStatus = "Cloud AI needs a configured HTTPS endpoint and a saved access token.")
            }
            return
        }
        _uiState.update { it.copy(cloudAiEnabled = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveSetting("cloud_ai_enabled", enabled.toString())
        }
    }

    fun saveCloudAccessToken(token: String) {
        val clean = token.trim()
        if (clean.length !in 20..4096) {
            _uiState.update { it.copy(cloudStatus = "The cloud access token must be between 20 and 4,096 characters.") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveSetting("cloud_access_token", clean)
            val endpointConfigured = BuildConfig.SPACEDRIVE_CLOUD_AI_URL.isNotBlank()
            _uiState.update {
                it.copy(
                    cloudEndpointConfigured = endpointConfigured,
                    cloudTokenSaved = true,
                    cloudConfigured = endpointConfigured,
                    cloudAiEnabled = it.cloudAiEnabled && endpointConfigured,
                    cloudStatus = if (endpointConfigured)
                        "Cloud access token saved encrypted on this device. Enable cloud AI to use it."
                    else "Token saved encrypted, but this app build has no cloud endpoint configured yet."
                )
            }
        }
    }

    fun removeCloudAccessToken() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveSetting("cloud_access_token", "")
            repository.saveSetting("cloud_ai_enabled", "false")
            _uiState.update {
                it.copy(
                    cloudTokenSaved = false,
                    cloudConfigured = false,
                    cloudAiEnabled = false,
                    cloudStatus = if (it.cloudEndpointConfigured)
                        "Cloud access token removed from this device."
                    else "Cloud endpoint is not configured in this build."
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
        localModel.close()
        super.onCleared()
    }
}
