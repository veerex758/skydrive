package com.skydive.agent.core

enum class AiRoutingMode {
    AUTOMATIC,
    LOCAL_ONLY,
    CLOUD_ONLY
}

enum class AiRoute {
    LOCAL,
    CLOUD,
    UNAVAILABLE
}

data class AiRoutingPreferences(
    val mode: AiRoutingMode = AiRoutingMode.AUTOMATIC,
    val allowCloudAi: Boolean = false
)

/**
 * Encodes the privacy-first routing rules independently of either AI provider.
 * Automatic mode always prefers on-device inference and only uses cloud AI
 * after the user has explicitly enabled cloud processing.
 */
object AiRoutingPolicy {
    fun initialRoute(
        preferences: AiRoutingPreferences,
        localAvailable: Boolean,
        cloudAvailable: Boolean
    ): AiRoute = when (preferences.mode) {
        AiRoutingMode.LOCAL_ONLY ->
            if (localAvailable) AiRoute.LOCAL else AiRoute.UNAVAILABLE

        AiRoutingMode.CLOUD_ONLY ->
            if (preferences.allowCloudAi && cloudAvailable) AiRoute.CLOUD
            else AiRoute.UNAVAILABLE

        AiRoutingMode.AUTOMATIC -> when {
            localAvailable -> AiRoute.LOCAL
            preferences.allowCloudAi && cloudAvailable -> AiRoute.CLOUD
            else -> AiRoute.UNAVAILABLE
        }
    }

    fun fallbackRoute(
        preferences: AiRoutingPreferences,
        cloudAvailable: Boolean
    ): AiRoute =
        if (preferences.mode == AiRoutingMode.AUTOMATIC &&
            preferences.allowCloudAi && cloudAvailable
        ) AiRoute.CLOUD else AiRoute.UNAVAILABLE
}


/**
 * Cloud AI permission is a scoped, revocable consent rather than an indefinite
 * switch. The grant expires after thirty days and must be explicitly renewed.
 */
object CloudConsentPolicy {
    const val GRANT_TTL_MS = 30L * 24L * 60L * 60L * 1000L

    fun isGranted(enabled: Boolean, expiresAtMs: Long, nowMs: Long): Boolean =
        enabled && expiresAtMs > nowMs

    fun expiryFor(enabled: Boolean, nowMs: Long): Long =
        if (enabled) nowMs + GRANT_TTL_MS else 0L
}
