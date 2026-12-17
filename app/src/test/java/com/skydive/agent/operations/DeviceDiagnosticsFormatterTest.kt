package com.skydive.agent.operations

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceDiagnosticsFormatterTest {
    @Test
    fun reportContainsUsefulDeviceFactsWithoutSensitiveIdentifiers() {
        val report = DeviceDiagnosticsFormatter.format(
            DeviceDiagnosticsFacts(
                manufacturer = "Example",
                model = "Test handset",
                androidRelease = "14",
                sdkInt = 34,
                supportedAbis = listOf("arm64-v8a"),
                totalMemoryMb = 4096,
                availableMemoryMb = 720,
                freeAppStorageMb = 12000,
                lowMemory = false,
                capturedAtUtc = "2026-12-18T00:00:00Z"
            )
        )

        assertTrue(report.contains("Test handset"))
        assertTrue(report.contains("Available memory at capture: 720 MB"))
        assertTrue(report.contains("API 34"))
        assertTrue(report.contains("no serial number"))
        assertFalse(report.contains("Android ID"))
        assertFalse(report.contains("IMEI"))
    }

 
    @Test
    fun diagnosticsRetryPolicyIsBounded() {
        assertTrue(DeviceDiagnosticsRetryPolicy.shouldRetry(0))
        assertTrue(DeviceDiagnosticsRetryPolicy.shouldRetry(1))
        assertFalse(DeviceDiagnosticsRetryPolicy.shouldRetry(2))
        assertFalse(DeviceDiagnosticsRetryPolicy.shouldRetry(3))
        assertFalse(DeviceDiagnosticsRetryPolicy.shouldRetry(-1))
    }

    @Test
    fun emptyAbiListIsRepresentedSafely() {
        val report = DeviceDiagnosticsFormatter.format(
            DeviceDiagnosticsFacts(
                manufacturer = "",
                model = "",
                androidRelease = "",
                sdkInt = 0,
                supportedAbis = emptyList(),
                totalMemoryMb = 0,
                availableMemoryMb = 0,
                freeAppStorageMb = 0,
                lowMemory = true,
                capturedAtUtc = "test"
            )
        )
        assertTrue(report.contains("Supported ABIs: "))
        assertTrue(report.contains("Android low-memory state: true"))
    }
}
