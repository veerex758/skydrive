package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BoundedModelOutputBufferTest {
    @Test
    fun accumulatesChunksAndTrimsOnlyWhenRead() {
        val buffer = BoundedModelOutputBuffer(12)
        buffer.append("  safe")
        buffer.append("out")
        assertEquals(9, buffer.length)
        assertEquals("safeout", buffer.text())
    }

    @Test
    fun rejectsAChunkThatWouldExceedConfiguredLimitWithoutAppendingIt() {
        val buffer = BoundedModelOutputBuffer(8)
        buffer.append("12345")
        assertThrows(IllegalArgumentException::class.java) {
            buffer.append("6789")
        }
        assertEquals(5, buffer.length)
        assertEquals("12345", buffer.text())
    }

    @Test
    fun rejectsInvalidLimits() {
        assertThrows(IllegalArgumentException::class.java) {
            BoundedModelOutputBuffer(0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BoundedModelOutputBuffer(128_001)
        }
    }

    @Test
    fun acceptsExactlyTheConfiguredLimit() {
        val buffer = BoundedModelOutputBuffer(4)
        buffer.append("ab")
        buffer.append("cd")
        assertEquals(4, buffer.length)
        assertEquals("abcd", buffer.text())
    }
}
