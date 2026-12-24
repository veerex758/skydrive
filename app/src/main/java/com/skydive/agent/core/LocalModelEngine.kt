package com.skydive.agent.core

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import com.skydive.agent.model.DeviceProfiler
import com.skydive.agent.model.ModelMemoryBudget
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class ModelGeneration(
    val text: String,
    val firstChunkLatencyMs: Long?,
    val totalLatencyMs: Long,
    val outputCharacters: Int
)

/** A bounded accumulator prevents an unexpectedly long stream exhausting app heap. */
internal class BoundedModelOutputBuffer(
    private val maximumCharacters: Int = 32_000
) {
    private val output = StringBuilder()

    init {
        require(maximumCharacters in 1..128_000)
    }

    val length: Int get() = output.length

    fun append(chunk: String) {
        require(chunk.length <= maximumCharacters - output.length) {
            "Local model output exceeded the configured character safety limit."
        }
        output.append(chunk)
    }

    fun text(): String = output.toString().trim()
}

interface LocalModelEngine : Closeable {
    suspend fun load(modelFile: File, maxContextTokens: Int): Result<Long>
    suspend fun generate(systemPrompt: String, prompt: String): Result<ModelGeneration>
    suspend fun unload(): Result<Unit>
    fun cancelCurrentGeneration()
    val isLoaded: Boolean
}

/**
 * Owns one LiteRT-LM Engine on one dedicated executor.
 *
 * Each task plan receives a fresh Conversation with a task-scoped system prompt.
 * The Engine and its weight buffers stay loaded until the user unloads the model.
 */
class LiteRtLocalModelEngine(context: Context) : LocalModelEngine {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "spacedrive-local-model").apply { priority = Thread.NORM_PRIORITY }
    }
    private val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()

    @Volatile private var engine: Engine? = null
    @Volatile private var activeConversation: Conversation? = null

    override val isLoaded: Boolean
        get() = engine != null

    override suspend fun load(modelFile: File, maxContextTokens: Int): Result<Long> = withContext(dispatcher) {
        if (!modelFile.isFile) {
            return@withContext Result.failure(IllegalStateException("Model file not found."))
        }
        if (engine != null) return@withContext Result.success(0L)
        if (maxContextTokens !in ModelMemoryBudget.SUPPORTED_CONTEXTS) {
            return@withContext Result.failure(IllegalArgumentException("SpaceDrive selected an unsupported local-model context."))
        }

        // The ViewModel preflights the model before calling this method. Re-check
        // immediately before native allocation because Android memory can change.
        val profile = runCatching { DeviceProfiler.inspect(appContext) }.getOrElse {
            return@withContext Result.failure(
                IllegalStateException("Android memory diagnostics are unavailable; the local model was not loaded.", it)
            )
        }
        val assessment = DeviceProfiler.assess(profile)
        val recommendation = assessment.modelSelection
        val availableContext = recommendation.contextTokens
        if (!assessment.canRunLocalGenerativeModel || availableContext == null) {
            return@withContext Result.failure(IllegalStateException(assessment.reason))
        }
        val effectiveContext = minOf(maxContextTokens, availableContext)

        val started = SystemClock.elapsedRealtime()
        val pressure = AtomicReference<String?>(null)
        val monitorExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "spacedrive-memory-guard").apply {
                priority = (Thread.NORM_PRIORITY - 1).coerceAtLeast(Thread.MIN_PRIORITY)
            }
        }
        val monitor = monitorExecutor.scheduleAtFixedRate(
            {
                currentMemoryPressureReason()?.let { pressure.compareAndSet(null, it) }
            },
            0L,
            MEMORY_MONITOR_INTERVAL_MS,
            TimeUnit.MILLISECONDS
        )
        var candidate: Engine? = null
        var initialized = false
        try {
            candidate = Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = Backend.CPU(),
                    cacheDir = appContext.cacheDir.absolutePath,
                    maxNumTokens = effectiveContext
                )
            )
            candidate.initialize()
            initialized = true

            // Release a successfully initialized engine if the OS reports pressure
            // while native weights and buffers are being allocated.
            val pressureReason = pressure.get() ?: currentMemoryPressureReason()
            if (pressureReason != null) {
                runCatching { candidate.close() }
                return@withContext Result.failure(
                    IllegalStateException(
                        pressureReason + " SpaceDrive released the model and kept lightweight mode available."
                    )
                )
            }

            engine = candidate
            Result.success(SystemClock.elapsedRealtime() - started)
        } catch (memory: OutOfMemoryError) {
            // LiteRT-LM instances whose initialize() failed must not be closed.
            engine = null
            Result.failure(
                IllegalStateException(
                    "Android could not allocate enough memory for Qwen3. The model remains unloaded and lightweight mode is available.",
                    memory
                )
            )
        } catch (exception: Exception) {
            if (initialized) runCatching { candidate?.close() }
            engine = null
            Result.failure(exception)
        } finally {
            monitor.cancel(true)
            monitorExecutor.shutdownNow()
        }
    }

    private fun currentMemoryPressureReason(): String? = runCatching {
        val manager = appContext.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        val availableMb = memory.availMem / (1024L * 1024L)
        val protectedFloorMb = memory.threshold / (1024L * 1024L) + MEMORY_PRESSURE_HEADROOM_MB
        when {
            memory.lowMemory ->
                "Android reported system-wide low memory during model initialization."
            availableMb < protectedFloorMb ->
                "Available physical RAM fell to " + availableMb +
                    " MB, near Android's protected low-memory threshold."
            else -> null
        }
    }.getOrNull()

    override suspend fun generate(
        systemPrompt: String,
        prompt: String
    ): Result<ModelGeneration> = withContext(dispatcher) {
        val loadedEngine = engine
            ?: return@withContext Result.failure(IllegalStateException("Load a local model first."))

        val pressureAtStart = currentMemoryPressureReason()
        if (pressureAtStart != null) {
            engine = null
            runCatching { loadedEngine.close() }
            return@withContext Result.failure(
                IllegalStateException(pressureAtStart + " SpaceDrive unloaded the local model before generation.")
            )
        }

        var conversation: Conversation? = null
        var completed = false
        val started = SystemClock.elapsedRealtime()
        var firstChunk: Long? = null
        val output = BoundedModelOutputBuffer()

        try {
            conversation = loadedEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemPrompt),
                    samplerConfig = SamplerConfig(
                        topK = 20,
                        topP = 0.9,
                        temperature = 0.2
                    )
                )
            )
            activeConversation = conversation
            withTimeout(GENERATION_TIMEOUT_MS) {
                conversation.sendMessageAsync(prompt).collect { chunk ->
                    if (firstChunk == null) {
                        firstChunk = SystemClock.elapsedRealtime() - started
                    }
                    output.append(chunk.toString())
                }
            }
            completed = true
            val elapsed = SystemClock.elapsedRealtime() - started
            Result.success(
                ModelGeneration(
                    text = output.text(),
                    firstChunkLatencyMs = firstChunk,
                    totalLatencyMs = elapsed,
                    outputCharacters = output.length
                )
            )
        } catch (timeout: TimeoutCancellationException) {
            Result.failure(
                IllegalStateException("Local model generation timed out after 120 seconds.", timeout)
            )
        } catch (cancelled: CancellationException) {
            // Preserve structured cancellation so a user pressing Stop cancels the task.
            throw cancelled
        } catch (memory: OutOfMemoryError) {
            // A failed generation must not leave a potentially unstable native
            // engine marked as ready. Release the conversation first, then its engine.
            conversation?.let { failedConversation ->
                if (activeConversation === failedConversation) activeConversation = null
                runCatching { failedConversation.cancelProcess() }
                runCatching { failedConversation.close() }
            }
            conversation = null
            engine = null
            runCatching { loadedEngine.close() }
            Result.failure(
                IllegalStateException(
                    "The local model ran out of memory during generation. It was unloaded; lightweight mode remains available.",
                    memory
                )
            )
        } catch (exception: Exception) {
            Result.failure(exception)
        } finally {
            val finishedConversation = conversation
            if (activeConversation === finishedConversation) activeConversation = null
            // A cancelled or timed-out conversation is closed and never reused.
            if (!completed) runCatching { finishedConversation?.cancelProcess() }
            runCatching { finishedConversation?.close() }
        }
    }

    override fun cancelCurrentGeneration() {
        // Do not enqueue this on the inference executor: that thread is occupied while
        // collecting the model stream. LiteRT-LM exposes cancellation on the conversation.
        runCatching { activeConversation?.cancelProcess() }
    }

    override suspend fun unload(): Result<Unit> = withContext(dispatcher) {
        try {
            activeConversation?.let {
                it.cancelProcess()
                it.close()
            }
            activeConversation = null
            engine?.close()
            engine = null
            Result.success(Unit)
        } catch (exception: Exception) {
            Result.failure(exception)
        }
    }

    override fun close() {
        // Signal any in-flight native generation before queuing resource teardown.
        cancelCurrentGeneration()
        runCatching {
            executor.execute {
                activeConversation?.let {
                    runCatching { it.cancelProcess() }
                    runCatching { it.close() }
                }
                activeConversation = null
                engine?.let { runCatching { it.close() } }
                engine = null
                executor.shutdown()
            }
        }
    }

    private companion object {
        const val GENERATION_TIMEOUT_MS = 120_000L
        const val MEMORY_MONITOR_INTERVAL_MS = 250L
        const val MEMORY_PRESSURE_HEADROOM_MB = 128L
    }
}
