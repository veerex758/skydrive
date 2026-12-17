package com.skydive.agent.core

import org.junit.Assert.assertEquals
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
