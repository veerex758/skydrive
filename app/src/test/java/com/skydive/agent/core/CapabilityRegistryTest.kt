package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityRegistryTest {
    @Test
    fun registryHasExactlyOneDescriptorForEveryDeclaredCapability() {
        CapabilityRegistry.validateCoverage()
        assertEquals(CapabilityId.values().toSet(), CapabilityRegistry.all.map { it.id }.toSet())
        assertEquals(CapabilityId.values().size, CapabilityRegistry.all.size)
    }

    @Test
    fun allCapabilitiesRequireExplicitPerStepApproval() {
        assertTrue(CapabilityRegistry.all.all { it.requiresExplicitApproval })
    }

    @Test
    fun onlyPrivateLocalNotesCanRunInBackground() {
        val background = CapabilityRegistry.all.filter { it.backgroundAllowed }
        assertEquals(listOf(CapabilityId.SAVE_LOCAL_NOTE), background.map { it.id })
        assertTrue(background.all { it.executionMode == CapabilityExecutionMode.LOCAL_DATABASE })
        assertFalse(CapabilityRegistry.all.filter { it.id != CapabilityId.SAVE_LOCAL_NOTE }.any { it.backgroundAllowed })
    }

    @Test
    fun externalHandoffsRequireUserConfirmedVerification() {
        assertTrue(
            CapabilityRegistry.all
                .filter { it.executionMode == CapabilityExecutionMode.ANDROID_HANDOFF }
                .all { it.verificationMode == CapabilityVerificationMode.USER_CONFIRMED_HANDOFF }
        )
    }

    @Test
    fun mediumRiskCapabilitiesRequireCapabilitySpecificConfirmation() {
        assertTrue(
            CapabilityRegistry.all
                .filter { it.risk == RiskLevel.MEDIUM }
                .all { it.requiresCapabilityConfirmation }
        )
        assertTrue(
            CapabilityRegistry.all
                .filter { it.risk == RiskLevel.LOW }
                .none { it.requiresCapabilityConfirmation }
        )
    }
}
