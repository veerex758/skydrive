package com.skydive.agent.core

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseEndpointRulesTest {
    @Test
    fun acceptsAnHttpsProjectUrlAndNormalizesTrailingSlash() {
        assertEquals(
            "https://project-ref.supabase.co",
            SupabaseEndpointRules.baseUrl("https://project-ref.supabase.co/")
        )
    }

    @Test
    fun rejectsNonHttpsOrCredentialBearingProjectUrls() {
        assertThrows(IllegalArgumentException::class.java) {
            SupabaseEndpointRules.baseUrl("http://project-ref.supabase.co")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SupabaseEndpointRules.baseUrl("https://user:password@project-ref.supabase.co")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SupabaseEndpointRules.baseUrl("https://project-ref.supabase.co/rest/v1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SupabaseEndpointRules.baseUrl("https://project-ref.supabase.co?apikey=secret")
        }
    }

    @Test
    fun refusesServiceRoleKeysInTheAndroidApp() {
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"role\":\"service_role\"}".toByteArray())
        val serviceRoleKey = "header.$payload.signature"
        assertThrows(IllegalArgumentException::class.java) {
            SupabaseEndpointRules.validatePublicAnonKey(serviceRoleKey)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SupabaseEndpointRules.validatePublicAnonKey("sb_secret_example")
        }
    }

    @Test
    fun createsUniqueHighEntropyDeviceProofs() {
        val client = SupabaseAuthClient(
            "https://project-ref.supabase.co",
            "sb_publishable_example"
        )
        val first = client.newDeviceProof()
        val second = client.newDeviceProof()
        assertTrue(first.matches(Regex("^[0-9a-f]{64}$")))
        assertTrue(second.matches(Regex("^[0-9a-f]{64}$")))
        assertNotEquals(first, second)
    }

    @Test
    fun acceptsAServiceBoundPublicClientKey() {
        SupabaseEndpointRules.validatePublicAnonKey("sb_publishable_example")
        assertTrue(SupabaseEndpointRules.sha256("device").matches(Regex("^[0-9a-f]{64}$")))
    }
    @Test
    fun validatesPasswordRecoveryEmailWithoutAcceptingMalformedAddresses() {
        assertEquals(null, SupabaseEndpointRules.validateEmail("person@example.com"))
        assertEquals("Enter a valid email address.", SupabaseEndpointRules.validateEmail("bad-email"))
        assertEquals(
            "The email address is too long.",
            SupabaseEndpointRules.validateEmail("a".repeat(250) + "@ex.com")
        )
    }

}
