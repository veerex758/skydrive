package com.skydive.agent.core

import android.content.Context
import android.os.Build
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skydive.agent.model.AdaptiveRuntimeTier
import com.skydive.agent.model.DeviceProfile
import com.skydive.agent.model.DeviceProfiler
import com.skydive.agent.model.ModelMemoryBudget
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Emulator-hosted acceptance suite for device intelligence and adaptive AI routing.
 *
 * Synthetic DeviceProfile values deliberately exercise hardware/memory/thermal
 * combinations that a CI emulator may not naturally expose. One test also reads
 * the actual emulator profile to verify that Android's device APIs are wired.
 * No physical handset, model download, cloud credential or external service is needed.
 */
@RunWith(AndroidJUnit4::class)
class DeviceIntelligenceAdaptiveRuntimeInstrumentedTest {

    private fun profile(
        availableRamMb: Long = 3_000L,
        totalRamMb: Long = 4_096L,
        freeStorageMb: Long = 4_096L,
        androidLowMemoryThresholdMb: Long = 200L,
        systemLowMemory: Boolean = false,
        thermalStatus: String = "NONE",
        supportedAbis: List<String> = listOf("arm64-v8a"),
        is64BitRuntime: Boolean = true,
        processorCount: Int = 8,
        appHeapClassMb: Int = 128
    ) = DeviceProfile(
        manufacturer = "CI",
        model = "Synthetic Android profile",
        hardware = "ci-hardware",
        socManufacturer = "CI",
        socModel = "Synthetic SoC",
        systemBuild = "ci-build",
        androidVersion = "14",
        sdkInt = 34,
        supportedAbis = supportedAbis,
        processorCount = processorCount,
        is64BitRuntime = is64BitRuntime,
        isLowRamDevice = false,
        totalRamMb = totalRamMb,
        availableRamMb = availableRamMb,
        systemLowMemory = systemLowMemory,
        androidLowMemoryThresholdMb = androidLowMemoryThresholdMb,
        appHeapClassMb = appHeapClassMb,
        appPssMb = 120,
        freeStorageMb = freeStorageMb,
        thermalStatus = thermalStatus,
        batteryPercent = 80,
        acceleratorStatus = "CPU-only test profile"
    )

    @Test
    fun liveEmulatorProfileReadsRealAndroidCapabilitiesAndReportsSafeStrategy() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val actual = DeviceProfiler.inspect(context)
        val assessment = DeviceProfiler.assess(actual)

        assertTrue("Emulator must report at least one logical CPU.", actual.processorCount > 0)
        assertTrue("Emulator must report total physical RAM.", actual.totalRamMb > 0L)
        assertTrue("Emulator must report available physical RAM.", actual.availableRamMb > 0L)
        assertTrue("Emulator must report app storage.", actual.freeStorageMb >= 0L)
        assertTrue("Thermal state must be present or explicitly unsupported.", actual.thermalStatus.isNotBlank())
        assertEquals("Process bitness must reflect the running app process.", Process.is64Bit(), actual.is64BitRuntime)
        assertEquals("ABI list must reflect this emulator image.", Build.SUPPORTED_ABIS.toList(), actual.supportedAbis)

        val report = actual.asReport()
        assertTrue(report.contains("Total physical RAM:"))
        assertTrue(report.contains("Available physical RAM:"))
        assertTrue(report.contains("Can install/import local model:"))
        assertTrue(report.contains("Can load local generation now:"))
        assertTrue(report.contains("MemFusion/virtual RAM is not counted"))
        assertNotNull("The assessment must always recommend a local strategy.", assessment.recommendedLocalExecution)
    }

    @Test
    fun recordedInfinixLowMemorySnapshotSelectsLightweightWithoutPermanentDeviceBlacklist() {
        // The previously recorded X6525D snapshot had approximately 685 MB
        // available physical RAM. Keep hardware feasibility separate from load-now.
        val constrained = profile(availableRamMb = 685L)
        val assessment = DeviceProfiler.assess(constrained)

        assertEquals(AdaptiveRuntimeTier.LIGHTWEIGHT, assessment.modelSelection.tier)
        assertNull(assessment.modelSelection.contextTokens)
        assertFalse(assessment.canRunLocalGenerativeModel)
        assertTrue("Sufficient total RAM/ABI/storage should preserve install potential.", assessment.canInstallLocalModel)
        assertTrue(assessment.reason.contains("685 MB"))
        assertNotNull(DeviceProfiler.modelLoadBlockReason(constrained))
        assertNull("Low current headroom alone must not permanently block acquisition.",
            DeviceProfiler.modelAcquisitionBlockReason(constrained))
        assertEquals("Deterministic lightweight local planner", assessment.recommendedLocalExecution)
    }

    @Test
    fun freshProfileAfterMemoryRecoveryCanReenableLocalGenerativeExecution() {
        val sameHardwareLowMemory = profile(availableRamMb = 685L)
        val recoveredHeadroom = sameHardwareLowMemory.copy(availableRamMb = 6_000L)

        val before = DeviceProfiler.assess(sameHardwareLowMemory)
        val after = DeviceProfiler.assess(recoveredHeadroom)

        assertTrue(before.canInstallLocalModel)
        assertFalse(before.canRunLocalGenerativeModel)
        assertTrue(after.canInstallLocalModel)
        assertTrue("A fresh profile must re-evaluate current headroom, not retain a low-memory block.",
            after.canRunLocalGenerativeModel)
        assertEquals(AdaptiveRuntimeTier.PERFORMANCE, after.modelSelection.tier)
        assertEquals(before.cpuRuntimeSupported, after.cpuRuntimeSupported)
    }

    @Test
    fun strongerDeviceSelectsLargestSupportedContextAndCanRunGenerativeLocalModel() {
        val capable = profile(
            availableRamMb = 6_000L,
            totalRamMb = 8_192L,
            freeStorageMb = 8_192L
        )
        val assessment = DeviceProfiler.assess(capable)

        assertTrue(assessment.cpuRuntimeSupported)
        assertTrue(assessment.canInstallLocalModel)
        assertTrue(assessment.canRunLocalGenerativeModel)
        assertEquals(AdaptiveRuntimeTier.PERFORMANCE, assessment.modelSelection.tier)
        assertEquals(2_048, assessment.modelSelection.contextTokens)
        assertNull(DeviceProfiler.modelLoadBlockReason(capable))
        assertNull(DeviceProfiler.modelAcquisitionBlockReason(capable))
    }

    @Test
    fun selectorStepsDownThroughBalancedAndEntryContextAtExactMemoryBoundaries() {
        val base = profile(availableRamMb = 8_000L, totalRamMb = 8_192L)
        val performance = ModelMemoryBudget.estimate(8_192L, 200L, 2_048)
        val balanced = ModelMemoryBudget.estimate(8_192L, 200L, 1_024)
        val entry = ModelMemoryBudget.estimate(8_192L, 200L, 512)

        assertEquals(
            AdaptiveRuntimeTier.BALANCED,
            DeviceProfiler.runtimeSelection(
                base.copy(availableRamMb = performance.requiredAvailableRamMb - 1L)
            ).tier
        )
        assertEquals(
            AdaptiveRuntimeTier.ENTRY,
            DeviceProfiler.runtimeSelection(
                base.copy(availableRamMb = balanced.requiredAvailableRamMb - 1L)
            ).tier
        )
        assertEquals(
            AdaptiveRuntimeTier.ENTRY,
            DeviceProfiler.runtimeSelection(
                base.copy(availableRamMb = entry.requiredAvailableRamMb)
            ).tier
        )
        assertEquals(
            AdaptiveRuntimeTier.LIGHTWEIGHT,
            DeviceProfiler.runtimeSelection(
                base.copy(availableRamMb = entry.requiredAvailableRamMb - 1L)
            ).tier
        )
    }

    @Test
    fun systemLowMemoryAndHotThermalStateBlockLoadButDoNotChangeHardwareIdentity() {
        val lowMemory = profile(availableRamMb = 8_000L, systemLowMemory = true)
        val hot = profile(availableRamMb = 8_000L, thermalStatus = "SEVERE")

        listOf(lowMemory, hot).forEach { sample ->
            val assessment = DeviceProfiler.assess(sample)
            assertTrue(assessment.canInstallLocalModel)
            assertFalse(assessment.canRunLocalGenerativeModel)
            assertNotNull(DeviceProfiler.modelLoadBlockReason(sample))
        }
        assertEquals(
            AdaptiveRuntimeTier.LIGHTWEIGHT,
            DeviceProfiler.runtimeSelection(lowMemory).tier
        )
        assertEquals(
            AdaptiveRuntimeTier.LIGHTWEIGHT,
            DeviceProfiler.runtimeSelection(hot).tier
        )
    }

    @Test
    fun storageGatesAcquisitionSeparatelyFromLoadingAnAlreadyInstalledModel() {
        val insufficientInstallStorage = profile(
            availableRamMb = 6_000L,
            totalRamMb = 8_192L,
            freeStorageMb = DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB - 1L
        )
        val assessment = DeviceProfiler.assess(insufficientInstallStorage)

        assertFalse(assessment.canInstallLocalModel)
        assertTrue("Adequate current RAM may still permit loading an already-installed model.",
            assessment.canRunLocalGenerativeModel)
        assertNull(DeviceProfiler.modelLoadBlockReason(insufficientInstallStorage))
        assertNotNull(DeviceProfiler.modelAcquisitionBlockReason(insufficientInstallStorage))

        val insufficientRuntimeCache = insufficientInstallStorage.copy(freeStorageMb =
            DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_LOAD_MB - 1L)
        assertFalse(DeviceProfiler.assess(insufficientRuntimeCache).canRunLocalGenerativeModel)
        assertNotNull(DeviceProfiler.modelLoadBlockReason(insufficientRuntimeCache))
    }

    @Test
    fun unsupportedAbiAnd32BitAppProcessBlockNativeModelInstallationAndLoading() {
        val unsupportedAbi = profile(
            availableRamMb = 8_000L,
            totalRamMb = 8_192L,
            supportedAbis = listOf("mips"),
            is64BitRuntime = true
        )
        val process32Bit = profile(
            availableRamMb = 8_000L,
            totalRamMb = 8_192L,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            is64BitRuntime = false
        )

        listOf(unsupportedAbi, process32Bit).forEach { sample ->
            val assessment = DeviceProfiler.assess(sample)
            assertFalse(assessment.cpuRuntimeSupported)
            assertFalse(assessment.canInstallLocalModel)
            assertFalse(assessment.canRunLocalGenerativeModel)
            assertNotNull(DeviceProfiler.modelAcquisitionBlockReason(sample))
            assertNotNull(DeviceProfiler.modelLoadBlockReason(sample))
        }
    }

    @Test
    fun insufficientTotalPhysicalRamBlocksAcquisitionEvenWhenReportedFreeMemoryLooksHigh() {
        val impossible = profile(
            availableRamMb = 5_000L,
            totalRamMb = 1_200L,
            freeStorageMb = 8_192L
        )
        val assessment = DeviceProfiler.assess(impossible)

        assertFalse(assessment.totalRamCanSupportSmallestContext)
        assertFalse(assessment.canInstallLocalModel)
        assertFalse(assessment.canRunLocalGenerativeModel)
        assertNotNull(DeviceProfiler.modelAcquisitionBlockReason(impossible))
        assertNotNull(DeviceProfiler.modelLoadBlockReason(impossible))
    }

    @Test
    fun appHeapClassIsDiagnosticAndCannotCreateOrRemovePhysicalMemoryEligibility() {
        val smallHeap = profile(
            availableRamMb = 6_000L,
            totalRamMb = 8_192L,
            appHeapClassMb = 128
        )
        val largeHeap = smallHeap.copy(appHeapClassMb = 1_024)

        assertEquals(
            DeviceProfiler.assess(smallHeap).modelSelection,
            DeviceProfiler.assess(largeHeap).modelSelection
        )
        assertEquals(
            DeviceProfiler.assess(smallHeap).canRunLocalGenerativeModel,
            DeviceProfiler.assess(largeHeap).canRunLocalGenerativeModel
        )
    }

    @Test
    fun automaticRoutingUsesLightweightOfflineWithoutConsentAndCloudOnlyFailsClosed() {
        val offline = AiRoutingPolicy.executionStrategy(
            preferences = AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = false),
            localModelAvailable = false,
            cloudAvailable = true
        )
        val optedIn = AiRoutingPolicy.executionStrategy(
            preferences = AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true),
            localModelAvailable = false,
            cloudAvailable = true
        )
        val localFirst = AiRoutingPolicy.executionStrategy(
            preferences = AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true),
            localModelAvailable = true,
            cloudAvailable = true
        )
        val cloudOnlyNoConsent = AiRoutingPolicy.executionStrategy(
            preferences = AiRoutingPreferences(AiRoutingMode.CLOUD_ONLY, allowCloudAi = false),
            localModelAvailable = false,
            cloudAvailable = true
        )
        val cloudOnlyNoService = AiRoutingPolicy.executionStrategy(
            preferences = AiRoutingPreferences(AiRoutingMode.CLOUD_ONLY, allowCloudAi = true),
            localModelAvailable = false,
            cloudAvailable = false
        )

        assertEquals(AiExecutionStrategy.LIGHTWEIGHT_LOCAL, offline)
        assertEquals(AiExecutionStrategy.CLOUD_GENERATIVE, optedIn)
        assertEquals(AiExecutionStrategy.ON_DEVICE_GENERATIVE, localFirst)
        assertEquals(AiExecutionStrategy.UNAVAILABLE, cloudOnlyNoConsent)
        assertEquals(AiExecutionStrategy.UNAVAILABLE, cloudOnlyNoService)
    }

    @Test
    fun taskPlannerActuallyDispatchesToLightweightWithoutProbingCloudWhenConsentIsOff(): Unit = runBlocking {
        val cloud = RecordingCloudPlanService(configured = true, internet = true)
        val result = TaskPlanner(UnavailableLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = false)
        )

        assertTrue(result.isSuccess)
        assertEquals(CapabilityId.OPEN_SETTINGS, result.getOrThrow().steps.single().capability)
        assertEquals(0, cloud.configurationChecks)
        assertEquals(0, cloud.internetChecks)
        assertEquals(0, cloud.planCalls)
    }

    @Test
    fun taskPlannerUsesCloudOnlyAfterExplicitConsentAndValidatedAvailability(): Unit = runBlocking {
        val cloud = RecordingCloudPlanService(configured = true, internet = true)
        val result = TaskPlanner(UnavailableLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true)
        )

        assertTrue(result.isSuccess)
        assertEquals("Cloud plan", result.getOrThrow().summary)
        assertEquals(1, cloud.configurationChecks)
        assertEquals(1, cloud.internetChecks)
        assertEquals(1, cloud.planCalls)
    }

    @Test
    fun cloudOnlyDoesNotSilentlyFallbackWhenConsentIsMissing(): Unit = runBlocking {
        val cloud = RecordingCloudPlanService(configured = true, internet = true)
        val result = TaskPlanner(UnavailableLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.CLOUD_ONLY, allowCloudAi = false)
        )

        assertTrue(result.isFailure)
        assertEquals(0, cloud.configurationChecks)
        assertEquals(0, cloud.internetChecks)
        assertEquals(0, cloud.planCalls)
    }

    private class RecordingCloudPlanService(
        private val configured: Boolean,
        private val internet: Boolean
    ) : CloudPlanService {
        var configurationChecks = 0
        var internetChecks = 0
        var planCalls = 0

        override suspend fun isConfigured(): Boolean {
            configurationChecks++
            return configured
        }

        override fun hasValidatedInternet(): Boolean {
            internetChecks++
            return internet
        }

        override suspend fun createPlan(request: String): Result<TaskPlan> {
            planCalls++
            return Result.success(
                TaskPlan(
                    summary = "Cloud plan",
                    steps = listOf(
                        PlanStep(
                            id = "cloud-step",
                            capability = CapabilityId.OPEN_SETTINGS,
                            target = "Android system settings",
                            value = null,
                            rationale = "Open settings",
                            risk = RiskLevel.LOW
                        )
                    ),
                    limitations = emptyList()
                )
            )
        }
    }

    private class UnavailableLocalModel : LocalModelEngine {
        override val isLoaded: Boolean = false

        override suspend fun load(modelFile: File, maxContextTokens: Int): Result<Long> =
            Result.failure(IllegalStateException("No local model loaded in CI."))

        override suspend fun generate(systemPrompt: String, prompt: String): Result<ModelGeneration> =
            Result.failure(IllegalStateException("No local model loaded in CI."))

        override suspend fun unload(): Result<Unit> = Result.success(Unit)
        override fun cancelCurrentGeneration() = Unit
        override fun close() = Unit
    }
}
