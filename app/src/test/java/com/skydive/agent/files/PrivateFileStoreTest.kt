package com.skydive.agent.files

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateFileStoreTest {
    @Test
    fun sanitizesPathsAndKeepsOnlyTheLeafName() {
        assertEquals("report.pdf", PrivateFileStore.sanitizeFileName("../../report.pdf"))
        assertEquals("file.txt", PrivateFileStore.sanitizeFileName("my/file.txt"))
    }

    @Test
    fun rejectsBlankAndDotOnlyNames() {
        assertThrows(IllegalArgumentException::class.java) {
            PrivateFileStore.sanitizeFileName("...///")
        }
    }

    @Test
    fun fileNamesAreBoundedAndContainNoPathSeparators() {
        val longName = "a".repeat(140) + ".txt"
        val safeName = PrivateFileStore.sanitizeFileName(longName)
        assertTrue(safeName.length <= 100)
        assertTrue(!safeName.contains("/") && !safeName.contains("\\"))
    }

    @Test
    fun boundedCopyAcceptsInputExactlyAtTheLimit() {
        val bytes = "12345678".toByteArray()
        val output = ByteArrayOutputStream()
        val copied = BoundedFileCopy.copy(ByteArrayInputStream(bytes), output, 8L)

        assertEquals(8L, copied)
        assertEquals("12345678", output.toString("UTF-8"))
    }

    @Test
    fun boundedCopyRejectsInputOneByteOverTheLimit() {
        val bytes = ByteArray(9_001) { 'x'.code.toByte() }
        val output = ByteArrayOutputStream()

        assertThrows(IOException::class.java) {
            BoundedFileCopy.copy(ByteArrayInputStream(bytes), output, 9_000L)
        }
        assertTrue(output.size().toLong() <= 9_000L)
    }

    @Test
    fun zeroByteLimitAllowsOnlyAnEmptyStream() {
        val output = ByteArrayOutputStream()
        assertEquals(0L, BoundedFileCopy.copy(ByteArrayInputStream(byteArrayOf()), output, 0L))
        assertThrows(IOException::class.java) {
            BoundedFileCopy.copy(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), 0L)
        }
    }
}
