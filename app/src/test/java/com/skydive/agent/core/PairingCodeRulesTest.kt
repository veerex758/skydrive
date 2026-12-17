package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PairingCodeRulesTest {
    @Test
    fun validationExplainsShortAndLongCodes() {
        assertEquals(
            "This code is too short. A valid SpaceDrive pairing code has 32–64 characters.",
            PairingCodeRules.validationMessage("x".repeat(16))
        )
        assertEquals(
            "This code is too long. A valid SpaceDrive pairing code has 32–64 characters.",
            PairingCodeRules.validationMessage("x".repeat(65))
        )
        assertEquals(
            "Use only letters, numbers, hyphens and underscores in the pairing code.",
            PairingCodeRules.validationMessage("a".repeat(31) + "!")
        )
        assertEquals(null, PairingCodeRules.validationMessage("q".repeat(32)))
        assertEquals(null, PairingCodeRules.validationMessage(""))
    }
}
