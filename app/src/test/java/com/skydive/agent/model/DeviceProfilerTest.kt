package com.skydive.agent.model

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfilerTest {
    private fun profile(
        availableRamMb: Long = DeviceProfiler.MINIMUM_FREE_RAM_FOR_MODEL_MB,
        freeStorageMb: Long = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_LOAD_MB,
        thermalStatus: String = "NONE"
    ) = DeviceProfile(
        manufacturer = "Infinix",
        model = "X6525D",
        hardware = "test-hardware",
        socManufacturer = "MediaTek",
        socModel = "test-soc",
        systemBuild = "test-build",
        androidVersion = "14",
        sdkInt = 34,
        supportedAbis = listOf("arm64-v8a"),
        totalRamMb = 4096L,
        availableRamMb = availableRamMb,
        appHeapClassMb = 512,
        appPssMb = 120,
        freeStorageMb = freeStorageMb,
        thermalStatus = thermalStatus,
        batteryPercent = 80,
        acceleratorStatus = "Not probed; CPU backend."
    )

    @Test
    fun blocksModelLoadBelowAvailableRamThreshold() {
        val reason = DeviceProfiler.modelLoadBlockReason(
            profile(availableRamMb = DeviceProfiler.MINIMUM_FREE_RAM_FOR_MODEL_MB - 1)
        )
        assertTrue(reason?.contains("available RAM") == true)
    }

    @Test
    fun blocksFullModelWhenAndroidAppMemoryClassIsTooSmall() {
        val reason = DeviceProfiler.modelLoadBlockReason(
            profile().copy(appHeapClassMb = DeviceProfiler.MINIMUM_APP_HEAP_CLASS_FOR_MODEL_MB - 1)
        )
        assertTrue(reason?.contains("app memory class") == true)
    }

    @Test
    fun allowsPreflightAtRamAndStorageThresholdWhenCool() {
        assertNull(DeviceProfiler.modelLoadBlockReason(profile()))
    }

    @Test
    fun blocksModelLoadWhenRuntimeCacheStorageIsLow() {
        val reason = DeviceProfiler.modelLoadBlockReason(
            profile(freeStorageMb = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_LOAD_MB - 1)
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
            profile(freeStorageMb = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB - 1)
        )
        assertTrue(reason?.contains("verified private copy") == true)
    }

    @Test
    fun deviceReportIncludesSocSystemBuildAndHonestAcceleratorState() {
        val report = profile().asReport()
        assertTrue(report.contains("SoC manufacturer: MediaTek"))
        assertTrue(report.contains("SoC model: test-soc"))
        assertTrue(report.contains("System build: test-build"))
        assertTrue(report.contains("Accelerators: Not probed"))
    }
}
