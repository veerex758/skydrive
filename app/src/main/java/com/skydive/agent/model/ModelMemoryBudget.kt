package com.skydive.agent.model

/**
 * Conservative memory estimate for the currently supported Qwen3 0.6B INT4 model.
 *
 * The KV cache calculation assumes FP32 values, deliberately overestimating formats
 * that may store the cache more compactly. These are preflight estimates, not a
 * substitute for measured peak native RSS on a particular device.
 */
data class ModelMemoryBudget(
    val modelWeightsMb: Long,
    val kvCacheMb: Long,
    val inferenceBuffersMb: Long,
    val runtimeOverheadMb: Long,
    val workingSetMb: Long,
    val safetyMarginMb: Long,
    val androidReserveMb: Long,
    val requiredAvailableRamMb: Long
) {
    companion object {
        const val MODEL_WEIGHTS_MB = 328L
        const val INFERENCE_BUFFERS_MB = 192L
        const val LITERT_RUNTIME_OVERHEAD_MB = 256L
        const val SAFETY_MARGIN_PERCENT = 25L
        const val MIN_ANDROID_RESERVE_MB = 256L
        const val MAX_CONTEXT_TOKENS = 2048
        val SUPPORTED_CONTEXTS = listOf(2048, 1024, 512)

        private const val QWEN_LAYERS = 28L
        private const val QWEN_KV_HEADS = 8L
        private const val QWEN_HEAD_DIM = 128L
        private const val KV_BYTES_PER_VALUE = 4L
        private const val BYTES_PER_MIB = 1024L * 1024L
        private const val EXTRA_ANDROID_HEADROOM_MB = 128L
        private const val ANDROID_RESERVE_PERCENT = 15L

        fun estimate(
            totalRamMb: Long,
            androidLowMemoryThresholdMb: Long,
            contextTokens: Int
        ): ModelMemoryBudget {
            require(contextTokens in SUPPORTED_CONTEXTS) {
                "Unsupported SpaceDrive model context size."
            }
            // Keys + values × transformer layers × KV heads × head width × tokens.
            val kvBytes = 2L * QWEN_LAYERS * QWEN_KV_HEADS *
                QWEN_HEAD_DIM * contextTokens.toLong() * KV_BYTES_PER_VALUE
            val kvCacheMb = (kvBytes + BYTES_PER_MIB - 1L) / BYTES_PER_MIB
            val workingSet = MODEL_WEIGHTS_MB + kvCacheMb +
                INFERENCE_BUFFERS_MB + LITERT_RUNTIME_OVERHEAD_MB
            val safetyMargin = (workingSet * SAFETY_MARGIN_PERCENT + 99L) / 100L
            val androidReserve = maxOf(
                MIN_ANDROID_RESERVE_MB,
                androidLowMemoryThresholdMb + EXTRA_ANDROID_HEADROOM_MB,
                totalRamMb * ANDROID_RESERVE_PERCENT / 100L
            )
            return ModelMemoryBudget(
                modelWeightsMb = MODEL_WEIGHTS_MB,
                kvCacheMb = kvCacheMb,
                inferenceBuffersMb = INFERENCE_BUFFERS_MB,
                runtimeOverheadMb = LITERT_RUNTIME_OVERHEAD_MB,
                workingSetMb = workingSet,
                safetyMarginMb = safetyMargin,
                androidReserveMb = androidReserve,
                requiredAvailableRamMb = workingSet + safetyMargin + androidReserve
            )
        }
    }
}

enum class AdaptiveRuntimeTier {
    LIGHTWEIGHT,
    ENTRY,
    BALANCED,
    PERFORMANCE
}

data class RuntimeModelSelection(
    val tier: AdaptiveRuntimeTier,
    val contextTokens: Int?,
    val budget: ModelMemoryBudget?,
    val reason: String
) {
    val supportsGenerativeLocalModel: Boolean
        get() = contextTokens != null && budget != null
}

/**
 * Selects the largest supported context that currently fits measured Android
 * memory headroom. App heap class and virtual/extended RAM are never counted as
 * physical memory available to native inference.
 */
object AdaptiveRuntimeSelector {
    fun select(
        totalRamMb: Long,
        availableRamMb: Long,
        androidLowMemoryThresholdMb: Long,
        systemLowMemory: Boolean,
        thermalStatus: String,
        freeStorageMb: Long,
        cpuRuntimeSupported: Boolean = true
    ): RuntimeModelSelection {
        if (!cpuRuntimeSupported) {
            return lightweight("The device does not expose a CPU ABI supported by SpaceDrive's bundled LiteRT-LM runtime.")
        }
        if (systemLowMemory) {
            return lightweight("Android reports system-wide low memory.")
        }
        if (thermalStatus in setOf("SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN")) {
            return lightweight("The device is too hot for local model initialization.")
        }
        if (freeStorageMb < DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_LOAD_MB) {
            return lightweight("There is not enough free storage for the local runtime cache.")
        }

        for (contextTokens in ModelMemoryBudget.SUPPORTED_CONTEXTS) {
            val budget = ModelMemoryBudget.estimate(
                totalRamMb = totalRamMb,
                androidLowMemoryThresholdMb = androidLowMemoryThresholdMb,
                contextTokens = contextTokens
            )
            if (availableRamMb >= budget.requiredAvailableRamMb) {
                val tier = when (contextTokens) {
                    2048 -> AdaptiveRuntimeTier.PERFORMANCE
                    1024 -> AdaptiveRuntimeTier.BALANCED
                    else -> AdaptiveRuntimeTier.ENTRY
                }
                return RuntimeModelSelection(
                    tier = tier,
                    contextTokens = contextTokens,
                    budget = budget,
                    reason = "Qwen3 is eligible at a $contextTokens-token context under the current physical-memory budget."
                )
            }
        }

        val minimum = ModelMemoryBudget.estimate(
            totalRamMb = totalRamMb,
            androidLowMemoryThresholdMb = androidLowMemoryThresholdMb,
            contextTokens = ModelMemoryBudget.SUPPORTED_CONTEXTS.last()
        )
        return lightweight(
            "Available physical RAM is " + availableRamMb + " MB; even the smallest supported Qwen3 profile " +
                "requires about " + minimum.requiredAvailableRamMb +
                " MB including the Android reserve. The lightweight planner remains available."
        )
    }

    private fun lightweight(reason: String) = RuntimeModelSelection(
        tier = AdaptiveRuntimeTier.LIGHTWEIGHT,
        contextTokens = null,
        budget = null,
        reason = reason
    )
}
