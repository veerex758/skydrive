package com.skydive.agent.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfilerTest {
    private fun profile(
        availableRamMb: Long = 3000L,
        freeStorageMb: Long = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_LOAD_MB,
        thermalStatus: String = "NONE",
        totalRamMb: Long = 4096L,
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
        supportedAbis = listOf("arm64-v8a"),
        processorCount = 8,
        is64BitRuntime = true,
        isLowRamDevice = true,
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
    fun appHeapClassIsDiagnosticRatherThanAHardModelGate() {
        assertNull(DeviceProfiler.modelLoadBlockReason(profile(appHeapClassMb = 128)))
    }

    @Test
    fun choosesLargestContextThatFitsCurrentPhysicalMemory() {
        assertEquals(
            AdaptiveRuntimeTier.PERFORMANCE,
            DeviceProfiler.runtimeSelection(profile()).tier
        )
        val sample = profile()
        val performanceBudget = ModelMemoryBudget.estimate(
            sample.totalRamMb, sample.androidLowMemoryThresholdMb, 2048
        )
        val balancedBudget = ModelMemoryBudget.estimate(
            sample.totalRamMb, sample.androidLowMemoryThresholdMb, 1024
        )
        assertTrue(performanceBudget.requiredAvailableRamMb > balancedBudget.requiredAvailableRamMb)
        assertEquals(
            AdaptiveRuntimeTier.BALANCED,
            DeviceProfiler.runtimeSelection(
                sample.copy(availableRamMb = balancedBudget.requiredAvailableRamMb)
            ).tier
        )
        assertEquals(
            AdaptiveRuntimeTier.ENTRY,
            DeviceProfiler.runtimeSelection(
                sample.copy(availableRamMb = ModelMemoryBudget.estimate(
                    sample.totalRamMb, sample.androidLowMemoryThresholdMb, 512
                ).requiredAvailableRamMb)
            ).tier
        )
    }

    @Test
    fun selectsLightweightWhenNoSupportedContextFits() {
        val selection = DeviceProfiler.runtimeSelection(profile(availableRamMb = 545L, totalRamMb = 1795L))
        assertEquals(AdaptiveRuntimeTier.LIGHTWEIGHT, selection.tier)
        assertTrue(selection.contextTokens == null)
        assertTrue(selection.reason.contains("smallest supported Qwen3 profile"))
    }

    @Test
    fun blocksModelLoadWhenAndroidReportsSystemLowMemory() {
        val selection = DeviceProfiler.runtimeSelection(
            profile(availableRamMb = 10_000L, systemLowMemory = true)
        )
        assertEquals(AdaptiveRuntimeTier.LIGHTWEIGHT, selection.tier)
    }

    @Test
    fun lowMemorySnapshotAt685MbSelectsLightweightWithoutPermanentHardwareBlock() {
        val constrained = profile(
            availableRamMb = 685L,
            totalRamMb = 4096L,
            androidLowMemoryThresholdMb = 200L,
            freeStorageMb = 4096L
        )
        val assessment = DeviceProfiler.assess(constrained)

        assertEquals(AdaptiveRuntimeTier.LIGHTWEIGHT, assessment.modelSelection.tier)
        assertTrue(!assessment.canRunLocalGenerativeModel)
        assertTrue(assessment.canInstallLocalModel)
        assertTrue(assessment.reason.contains("685 MB"))
        assertNull(DeviceProfiler.modelAcquisitionBlockReason(constrained))
    }

    @Test
    fun blocksModelAcquisitionWhenTotalPhysicalRamCannotSupportSmallestContext() {
        val constrained = profile(
            availableRamMb = 685L,
            totalRamMb = 1200L,
            androidLowMemoryThresholdMb = 200L,
            freeStorageMb = 4096L
        )
        val assessment = DeviceProfiler.assess(constrained)

        assertTrue(!assessment.canInstallLocalModel)
        assertTrue(!assessment.canRunLocalGenerativeModel)
        assertTrue(DeviceProfiler.modelAcquisitionBlockReason(constrained)?.contains("total physical RAM") == true)
    }

    @Test
    fun blocksModelAcquisitionWhenVerifiedCopyStorageIsInsufficient() {
        val constrained = profile(
            availableRamMb = 3000L,
            totalRamMb = 4096L,
            freeStorageMb = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB - 1L
        )
        val reason = DeviceProfiler.modelAcquisitionBlockReason(constrained)
        assertTrue(reason?.contains("download/import and verify") == true)
    }

    @Test
    fun blocksGenerativeRuntimeWhenNoBundledCpuAbiIsReported() {
        val unsupported = profile().copy(supportedAbis = listOf("mips"))
        val assessment = DeviceProfiler.assess(unsupported)

        assertTrue(!assessment.cpuRuntimeSupported)
        assertTrue(!assessment.canInstallLocalModel)
        assertEquals(AdaptiveRuntimeTier.LIGHTWEIGHT, assessment.modelSelection.tier)
        assertTrue(assessment.reason.contains("CPU ABI"))
    }

    @Test
    fun blocksLocalModelWhenAppProcessIs32BitEvenOn64BitCapableDevice() {
        val profile = profile().copy(
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            is64BitRuntime = false
        )
        val assessment = DeviceProfiler.assess(profile)

        assertTrue(!assessment.cpuRuntimeSupported)
        assertTrue(!assessment.canInstallLocalModel)
        assertTrue(assessment.reason.contains("64-bit CPU ABI"))
        assertTrue(DeviceProfiler.modelLoadBlockReason(profile)?.contains("64-bit CPU ABI") == true)
    }

    @Test
    fun blocksModelLoadAtSevereThermalStatus() {
        assertEquals(
            AdaptiveRuntimeTier.LIGHTWEIGHT,
            DeviceProfiler.runtimeSelection(profile(thermalStatus = "SEVERE")).tier
        )
    }

    @Test
    fun blocksModelLoadWhenRuntimeCacheStorageIsLow() {
        val reason = DeviceProfiler.modelLoadBlockReason(
            profile(freeStorageMb = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_LOAD_MB - 1L)
        )
        assertTrue(reason?.contains("free storage") == true)
    }

    @Test
    fun blocksModelDownloadWhenThereIsNotEnoughStorageForVerifiedCopy() {
        val reason = DeviceProfiler.modelDownloadBlockReason(
            profile(freeStorageMb = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB - 1L)
        )
        assertTrue(reason?.contains("verified private copy") == true)
    }

    @Test
    fun reportIncludesFuelGaugeTelemetryAndMarksUnsupportedValues() {
        val measured = profile().copy(
            batteryEnergyNwh = 1_800_000_000L,
            batteryChargeCounterUah = 420_000L,
            batteryCurrentNowUa = -250_000L,
            batteryCurrentAverageUa = -180_000L,
            batteryStatus = "DISCHARGING"
        ).asReport()
        assertTrue(measured.contains("1800000000 nWh"))
        assertTrue(measured.contains("420000 µAh"))
        assertTrue(measured.contains("-250000 µA"))
        assertTrue(measured.contains("DISCHARGING"))

        val unavailable = profile().asReport()
        assertTrue(unavailable.contains("Battery remaining-energy gauge: unavailable"))
        assertTrue(unavailable.contains("Battery charge status: UNKNOWN"))
    }

    @Test
    fun reportIdentifiesMemFusionAsNotPhysicalInferenceMemory() {
        val report = profile(appHeapClassMb = 128).asReport()
        assertTrue(report.contains("App heap class (diagnostic only): 128 MB"))
        assertTrue(report.contains("MemFusion/virtual RAM is not counted"))
        assertTrue(report.contains("Adaptive runtime tier: PERFORMANCE"))
    }
}
