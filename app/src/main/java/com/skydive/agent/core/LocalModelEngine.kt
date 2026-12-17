package com.skydive.agent.core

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
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors

data class ModelGeneration(
    val text: String,
    val firstChunkLatencyMs: Long?,
    val totalLatencyMs: Long,
    val outputCharacters: Int
)

interface LocalModelEngine : Closeable {
    suspend fun load(modelFile: File): Result<Long>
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

    override suspend fun load(modelFile: File): Result<Long> = withContext(dispatcher) {
        if (!modelFile.isFile) {
            return@withContext Result.failure(IllegalStateException("Model file not found."))
        }
        if (engine != null) return@withContext Result.success(0L)

        val started = SystemClock.elapsedRealtime()
        try {
            val candidate = Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = Backend.CPU(),
                    cacheDir = appContext.cacheDir.absolutePath
                )
            )
            candidate.initialize()
            engine = candidate
            Result.success(SystemClock.elapsedRealtime() - started)
        } catch (memory: OutOfMemoryError) {
            // A failed native allocation must be surfaced to the UI rather than crashing
            // through the coroutine boundary. The process may still need memory pressure relief.
            Result.failure(
                IllegalStateException(
                    "The device ran out of memory while loading Qwen3. Unload other apps and use lightweight mode on this device.",
                    memory
                )
            )
        } catch (exception: Exception) {
            // LiteRT-LM documents that an Engine with failed initialize() must not be closed.
            Result.failure(exception)
        }
    }

    override suspend fun generate(
        systemPrompt: String,
        prompt: String
    ): Result<ModelGeneration> = withContext(dispatcher) {
        val loadedEngine = engine
            ?: return@withContext Result.failure(IllegalStateException("Load a local model first."))

        var conversation: Conversation? = null
        var completed = false
        val started = SystemClock.elapsedRealtime()
        var firstChunk: Long? = null
        val output = StringBuilder()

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
                    text = output.toString().trim(),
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
    }
}
