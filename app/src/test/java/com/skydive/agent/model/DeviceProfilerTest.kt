package com.skydive.agent.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfilerTest {
    private fun profile(
        availableRamMb: Long = 3_000L,
        freeStorageMb: Long = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_LOAD_MB,
        thermalStatus: String = "NONE",
        totalRamMb: Long = 4_096L,
        systemLowMemory: Boolean = false,
        appHeapClassMb: Int = 512,
        androidLowMemoryThresholdMb: Long = 200L
    ) = DeviceProfile(
        manufacturer = "Infinix",
        model = "X6525D",
        hardware = "test-hardware",
        socManufacturer = "Unisoc",
        socModel = "T606",
        systemBuild = "test-build",
        androidVersion = "14",
        sdkInt = 34,
        supportedAbis = listOf("armeabi-v7a", "armeabi"),
        totalRamMb = totalRamMb,
        availableRamMb = availableRamMb,
        systemLowMemory = systemLowMemory,
        androidLowMemoryThresholdMb = androidLowMemoryThresholdMb,
        appHeapClassMb = appHeapClassMb,
        appPssMb = 120,
        freeStorageMb = freeStorageMb,
        thermalStatus = thermalStatus,
        batteryPercent = 80,
        acceleratorStatus = "Not probed; CPU backend."
    )

    @Test
    fun blocksModelLoadBelowCalculatedAvailableMemoryBudget() {
        val sample = profile()
        val required = DeviceProfiler.modelMemoryBudget(sample).requiredAvailableRamMb
        val reason = DeviceProfiler.modelLoadBlockReason(sample.copy(availableRamMb = required - 1L))
        assertTrue(reason?.contains("preflight estimates") == true)
    }

    @Test
    fun doesNotUseAndroidAppHeapClassAsAHardGate() {
        assertNull(DeviceProfiler.modelLoadBlockReason(profile(appHeapClassMb = 128)))
    }

    @Test
    fun blocksModelLoadWhenAndroidReportsSystemWideLowMemory() {
        val reason = DeviceProfiler.modelLoadBlockReason(
            profile(availableRamMb = 10_000L, systemLowMemory = true)
        )
        assertTrue(reason?.contains("system-wide low memory") == true)
    }

    @Test
    fun allowsLoadWhenCalculatedBudgetStorageAndThermalsAreSafe() {
        assertNull(DeviceProfiler.modelLoadBlockReason(profile()))
    }

    @Test
    fun blocksModelLoadWhenRuntimeCacheStorageIsLow() {
        val reason = DeviceProfiler.modelLoadBlockReason(
            profile(freeStorageMb = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_LOAD_MB - 1L)
        )
        assertTrue(reason?.contains("runtime cache") == true)
    }

    @Test
    fun blocksModelLoadAtSevereThermalStatus() {
        val reason = DeviceProfiler.modelLoadBlockReason(profile(thermalStatus = "SEVERE"))
        assertTrue(reason?.contains("too hot") == true)
    }

    @Test
    fun blocksModelDownloadWhenThereIsNotEnoughStorageForVerifiedCopy() {
        val reason = DeviceProfiler.modelDownloadBlockReason(
            profile(freeStorageMb = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB - 1L)
        )
        assertTrue(reason?.contains("verified private copy") == true)
    }

    @Test
    fun deviceReportIncludesSystemMemoryBudgetAndDiagnosticHeapClass() {
        val report = profile(appHeapClassMb = 128).asReport()
        assertTrue(report.contains("App heap class (diagnostic only): 128 MB"))
        assertTrue(report.contains("KV cache: 448 MB"))
        assertTrue(report.contains("Required available RAM:"))
        assertTrue(report.contains("Android low-memory state: false"))
    }

    @Test
    fun downloadAndLoadStorageThresholdsRemainSeparate() {
        assertTrue(DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB >
            DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_LOAD_MB)
    }
}
