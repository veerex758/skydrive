package com.skydive.agent.core

import java.util.Base64
import org.junit.Assert.assertEquals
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
    fun acceptsAServiceBoundPublicClientKey() {
        SupabaseEndpointRules.validatePublicAnonKey("sb_publishable_example")
        assertTrue(SupabaseEndpointRules.sha256("device").matches(Regex("^[0-9a-f]{64}$")))
    }
}
