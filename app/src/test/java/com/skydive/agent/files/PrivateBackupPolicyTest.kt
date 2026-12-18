package com.skydive.agent.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PrivateBackupPolicyTest {
    @Test
    fun acceptsOnlyAFileDirectlyInsideAnAllowedBucket() {
        val path = PrivateBackupPolicy.parseEntryPath("imported/report.pdf")
        assertEquals("imported", path.bucket)
        assertEquals("report.pdf", path.name)
    }

    @Test
    fun rejectsZipSlipAbsolutePathsAndBackslashes() {
        listOf(
            "../outside.txt",
            "imported/../../outside.txt",
            "/imported/report.txt",
            "imported\\\\report.txt",
            "imported/a/b.txt"
        ).forEach { path ->
            assertThrows(IllegalArgumentException::class.java) {
                PrivateBackupPolicy.parseEntryPath(path)
            }
        }
    }

    @Test
    fun rejectsUnknownBucketsHiddenFilesAndUnsafeNames() {
        listOf(
            "private/report.txt",
            "imported/.hidden",
            "imported/..",
            "operations/../outside.txt"
        ).forEach { path ->
            assertThrows(IllegalArgumentException::class.java) {
                PrivateBackupPolicy.parseEntryPath(path)
            }
        }
    }

    @Test
    fun limitsStayBoundedForMobileRestore() {
        org.junit.Assert.assertEquals(200, PrivateBackupPolicy.MAX_FILES)
        org.junit.Assert.assertEquals(50L * 1024L * 1024L, PrivateBackupPolicy.MAX_FILE_BYTES)
        org.junit.Assert.assertEquals(250L * 1024L * 1024L, PrivateBackupPolicy.MAX_TOTAL_BYTES)
    }
}
