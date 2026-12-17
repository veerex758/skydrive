package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalBackgroundExecutionPolicyTest {
    @Test
    fun onlyPrivateLocalNoteIsAllowedInBackground() {
        assertTrue(LocalBackgroundExecutionPolicy.isAllowed(CapabilityId.SAVE_LOCAL_NOTE))
        CapabilityId.values()
            .filterNot { it == CapabilityId.SAVE_LOCAL_NOTE }
            .forEach { capability ->
                assertFalse(
                    "$capability must remain foreground-only",
                    LocalBackgroundExecutionPolicy.isAllowed(capability)
                )
            }
    }

    @Test
    fun noteReceiptIdIsDeterministicAndUniquePerStep() {
        val first = LocalBackgroundExecutionPolicy.deterministicNoteId("task-a", "step-b")
        val second = LocalBackgroundExecutionPolicy.deterministicNoteId("task-a", "step-b")
        assertEquals(first, second)
        assertFalse(first == LocalBackgroundExecutionPolicy.deterministicNoteId("task-a", "step-c"))
    }

    @Test
    fun noteContentIsBounded() {
        assertFalse(LocalBackgroundExecutionPolicy.isValidNote(null))
        assertFalse(LocalBackgroundExecutionPolicy.isValidNote("   "))
        assertTrue(LocalBackgroundExecutionPolicy.isValidNote("A private note"))
        assertTrue(LocalBackgroundExecutionPolicy.isValidNote("x".repeat(4_000)))
        assertFalse(LocalBackgroundExecutionPolicy.isValidNote("x".repeat(4_001)))
    }
}

class ApprovedLocalStepRetryPolicyTest {
    @Test
    fun retriesAreBoundedToThreeTotalAttempts() {
        assertTrue(com.skydive.agent.operations.ApprovedLocalStepRetryPolicy.shouldRetry(0))
        assertTrue(com.skydive.agent.operations.ApprovedLocalStepRetryPolicy.shouldRetry(1))
        assertFalse(com.skydive.agent.operations.ApprovedLocalStepRetryPolicy.shouldRetry(2))
        assertFalse(com.skydive.agent.operations.ApprovedLocalStepRetryPolicy.shouldRetry(3))
        assertFalse(com.skydive.agent.operations.ApprovedLocalStepRetryPolicy.shouldRetry(-1))
    }
}
