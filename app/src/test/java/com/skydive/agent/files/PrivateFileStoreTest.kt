package com.skydive.agent.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PrivateFileStoreTest {
    @Test
    fun sanitizesPathsAndKeepsOnlyTheLeafName() {
        assertEquals("report.pdf", PrivateFileStore.sanitizeFileName("../../report.pdf"))
        assertEquals("my_file.txt", PrivateFileStore.sanitizeFileName("my/file.txt"))
    }

    @Test
    fun rejectsBlankAndDotOnlyNames() {
        assertThrows(IllegalArgumentException::class.java) {
            PrivateFileStore.sanitizeFileName("...///")
        }
    }
}
