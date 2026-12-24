package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRoutingPolicyTest {
    @Test
    fun automaticPrefersLocalEvenWhenCloudIsAvailable() {
        val route = AiRoutingPolicy.initialRoute(
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true),
            localAvailable = true,
            cloudAvailable = true
        )
        assertEquals(AiRoute.LOCAL, route)
    }

    @Test
    fun automaticSelectsDeterministicLocalForConstrainedDeviceWithoutCloudConsent() {
        val strategy = AiRoutingPolicy.executionStrategy(
            preferences = AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = false),
            localModelAvailable = false,
            cloudAvailable = true
        )
        assertEquals(AiExecutionStrategy.LIGHTWEIGHT_LOCAL, strategy)
    }

    @Test
    fun automaticSelectsCloudForConstrainedDeviceOnlyAfterConsent() {
        val strategy = AiRoutingPolicy.executionStrategy(
            preferences = AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true),
            localModelAvailable = false,
            cloudAvailable = true
        )
        assertEquals(AiExecutionStrategy.CLOUD_GENERATIVE, strategy)
    }

    @Test
    fun automaticPrefersLoadedLocalModelOverCloud() {
        val strategy = AiRoutingPolicy.executionStrategy(
            preferences = AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true),
            localModelAvailable = true,
            cloudAvailable = true
        )
        assertEquals(AiExecutionStrategy.ON_DEVICE_GENERATIVE, strategy)
    }

    @Test
    fun cloudOnlyRemainsBlockedWithoutConsentEvenIfLocalModelIsLoaded() {
        val strategy = AiRoutingPolicy.executionStrategy(
            preferences = AiRoutingPreferences(AiRoutingMode.CLOUD_ONLY, allowCloudAi = false),
            localModelAvailable = true,
            cloudAvailable = true
        )
        assertEquals(AiExecutionStrategy.UNAVAILABLE, strategy)
    }

    @Test
    fun automaticUsesCloudWhenLocalModelIsUnavailableAndUserOptedIn() {
        val route = AiRoutingPolicy.initialRoute(
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true),
            localAvailable = false,
            cloudAvailable = true
        )
        assertEquals(AiRoute.CLOUD, route)
    }

    @Test
    fun automaticNeverUsesCloudWithoutExplicitPermission() {
        val route = AiRoutingPolicy.initialRoute(
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = false),
            localAvailable = false,
            cloudAvailable = true
        )
        assertEquals(AiRoute.UNAVAILABLE, route)
    }

    @Test
    fun localOnlyNeverSelectsCloud() {
        val route = AiRoutingPolicy.initialRoute(
            AiRoutingPreferences(AiRoutingMode.LOCAL_ONLY, allowCloudAi = true),
            localAvailable = false,
            cloudAvailable = true
        )
        assertEquals(AiRoute.UNAVAILABLE, route)
    }

    @Test
    fun cloudOnlyRequiresBothUserPermissionAndConfiguredService() {
        val withoutPermission = AiRoutingPolicy.initialRoute(
            AiRoutingPreferences(AiRoutingMode.CLOUD_ONLY, allowCloudAi = false),
            localAvailable = true,
            cloudAvailable = true
        )
        val withoutService = AiRoutingPolicy.initialRoute(
            AiRoutingPreferences(AiRoutingMode.CLOUD_ONLY, allowCloudAi = true),
            localAvailable = true,
            cloudAvailable = false
        )
        assertEquals(AiRoute.UNAVAILABLE, withoutPermission)
        assertEquals(AiRoute.UNAVAILABLE, withoutService)
    }

    @Test
    fun automaticFallbackUsesCloudOnlyWhenPermissionAndServiceExist() {
        assertEquals(
            AiRoute.CLOUD,
            AiRoutingPolicy.fallbackRoute(
                AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true),
                cloudAvailable = true
            )
        )
        assertEquals(
            AiRoute.UNAVAILABLE,
            AiRoutingPolicy.fallbackRoute(
                AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = false),
                cloudAvailable = true
            )
        )
    }
}


class CloudConsentPolicyTest {
    @Test
    fun cloudConsentExpiresAfterThirtyDays() {
        val now = 1_000_000L
        val expiresAt = CloudConsentPolicy.expiryFor(enabled = true, nowMs = now)
        assertEquals(now + CloudConsentPolicy.GRANT_TTL_MS, expiresAt)
        assertTrue(CloudConsentPolicy.isGranted(true, expiresAt, now))
        assertFalse(CloudConsentPolicy.isGranted(true, expiresAt, expiresAt))
    }

    @Test
    fun disabledConsentHasNoExpiryAndCannotBeUsed() {
        val now = 1_000_000L
        assertEquals(0L, CloudConsentPolicy.expiryFor(enabled = false, nowMs = now))
        assertFalse(CloudConsentPolicy.isGranted(false, now + 60_000L, now))
    }

    @Test
    fun expiredOrMissingConsentFailsClosed() {
        val now = 2_000_000L
        assertFalse(CloudConsentPolicy.isGranted(true, 0L, now))
        assertFalse(CloudConsentPolicy.isGranted(true, now, now))
    }
}
