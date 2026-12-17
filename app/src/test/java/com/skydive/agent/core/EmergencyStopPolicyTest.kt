package com.skydive.agent.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyStopPolicyTest {
    @Test
    fun unreadableSafetyStateFailsClosed() {
        assertTrue(EmergencyStopPolicy.blocksOperations(false, false))
    }

    @Test
    fun activeEmergencyStopBlocksOperations() {
        assertTrue(EmergencyStopPolicy.blocksOperations(true, true))
    }

    @Test
    fun verifiedAndClearedSafetyStateAllowsNormalGatesToContinue() {
        assertFalse(EmergencyStopPolicy.blocksOperations(true, false))
    }
}
