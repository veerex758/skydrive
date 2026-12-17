package com.skydive.agent.model

/**
 * Conservative, device-independent estimate for the Qwen3 0.6B CPU runtime.
 *
 * Qwen3 0.6B architecture: 28 layers, 8 KV heads and 128 dimensions per head.
 * The KV estimate assumes 32-bit cache values, which is deliberately more
 * conservative than assuming a 16-bit cache. The runtime cap is applied to
 * EngineConfig so this estimate and the actual engine context stay aligned.
 *
 * These values are preflight estimates, not a substitute for a real device
 * benchmark. We also re-check Android memory pressure while initialization runs.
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
        const val MAX_CONTEXT_TOKENS = 2048
        const val MODEL_WEIGHTS_MB = 328L
        const val INFERENCE_BUFFERS_MB = 192L
        const val LITERT_RUNTIME_OVERHEAD_MB = 256L
        const val SAFETY_MARGIN_PERCENT = 25L
        const val MIN_ANDROID_RESERVE_MB = 256L
        private const val QWEN_LAYERS = 28L
        private const val QWEN_KV_HEADS = 8L
        private const val QWEN_HEAD_DIM = 128L
        private const val KV_BYTES_PER_VALUE = 4L
        private const val BYTES_PER_MIB = 1024L * 1024L
        private const val EXTRA_ANDROID_HEADROOM_MB = 128L
        private const val ANDROID_RESERVE_PERCENT = 15L

        fun estimate(totalRamMb: Long, androidLowMemoryThresholdMb: Long): ModelMemoryBudget {
            // Two tensors per token (key + value) across all layers and KV heads.
            val kvBytes = 2L * QWEN_LAYERS * QWEN_KV_HEADS *
                QWEN_HEAD_DIM * MAX_CONTEXT_TOKENS * KV_BYTES_PER_VALUE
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
