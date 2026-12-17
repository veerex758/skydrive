package com.skydive.agent.core

import com.skydive.agent.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URI

class CloudEndpointConfigurationTest {
    @Test
    fun endpointIsHttpsAndUsesTheVersionedPlanRoute() {
        val endpoint = URI(BuildConfig.SPACEDRIVE_CLOUD_AI_URL)

        assertEquals("https", endpoint.scheme)
        assertNotNull(endpoint.host)
        assertEquals("/api/v1/plan", endpoint.path)
        assertNull(endpoint.rawUserInfo)
        assertNull(endpoint.rawQuery)
        assertNull(endpoint.rawFragment)
    }
}
