package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CloudAuthEndpointsTest {
    @Test
    fun authRoutesReuseTheValidatedCloudOrigin() {
        assertEquals(
            "https://api.example.test:8443/api/v1/auth/enroll",
            CloudAuthEndpoints.forPlanEndpoint(
                "https://api.example.test:8443/api/v1/plan",
                "enroll"
            )
        )
        assertEquals(
            "https://api.example.test/api/v1/auth/refresh",
            CloudAuthEndpoints.forPlanEndpoint(
                "https://api.example.test/api/v1/plan",
                "refresh"
            )
        )
    }

    @Test
    fun codeRunnerEndpointUsesTheValidatedCloudOrigin() {
        assertEquals(
            "https://api.example.test:8443/api/v1/coding/run",
            CloudAuthEndpoints.codingRunForPlanEndpoint(
                "https://api.example.test:8443/api/v1/plan"
            )
        )
    }

    @Test
    fun codeRunnerRejectsUntrustedPlanEndpoints() {
        assertThrows(IllegalArgumentException::class.java) {
            CloudAuthEndpoints.codingRunForPlanEndpoint("http://api.example.test/api/v1/plan")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CloudAuthEndpoints.codingRunForPlanEndpoint("https://api.example.test/api/v1/plan?token=x")
        }
    }

    @Test
    fun healthEndpointUsesTheValidatedCloudOrigin() {
        assertEquals(
            "https://api.example.test:8443/api/v1/health",
            CloudAuthEndpoints.healthForPlanEndpoint(
                "https://api.example.test:8443/api/v1/plan"
            )
        )
    }

    @Test
    fun healthEndpointRejectsUntrustedPlanEndpoints() {
        assertThrows(IllegalArgumentException::class.java) {
            CloudAuthEndpoints.healthForPlanEndpoint(
                "http://api.example.test/api/v1/plan"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            CloudAuthEndpoints.healthForPlanEndpoint(
                "https://api.example.test/api/v1/plan?secret=value"
            )
        }
    }

    @Test
    fun rejectsNonHttpsEndpoints() {
        assertThrows(IllegalArgumentException::class.java) {
            CloudAuthEndpoints.forPlanEndpoint(
                "http://api.example.test/api/v1/plan",
                "enroll"
            )
        }
    }

    @Test
    fun rejectsEndpointsWithQueryOrDifferentPath() {
        assertThrows(IllegalArgumentException::class.java) {
            CloudAuthEndpoints.forPlanEndpoint(
                "https://api.example.test/api/v1/plan?key=value",
                "enroll"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            CloudAuthEndpoints.forPlanEndpoint(
                "https://api.example.test/another/path",
                "enroll"
            )
        }
    }

    @Test
    fun rejectsUnknownAuthRoute() {
        assertThrows(IllegalArgumentException::class.java) {
            CloudAuthEndpoints.forPlanEndpoint(
                "https://api.example.test/api/v1/plan",
                "delete-everything"
            )
        }
    }
    @Test
    fun pairingCodesRequireTheFullSupportedLengthAndAlphabet() {
        assertEquals(true, PairingCodeRules.isValid("A".repeat(32)))
        assertEquals(true, PairingCodeRules.isValid("Z".repeat(64)))
        assertEquals(false, PairingCodeRules.isValid("A".repeat(16)))
        assertEquals(false, PairingCodeRules.isValid("A".repeat(65)))
        assertEquals(false, PairingCodeRules.isValid("A".repeat(31) + "!"))
        assertEquals(false, PairingCodeRules.isValid(" "))
    }

}
