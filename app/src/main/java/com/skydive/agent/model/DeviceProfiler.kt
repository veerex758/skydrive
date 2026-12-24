package com.skydive.agent.model

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import java.io.File

data class DeviceProfile(
    val manufacturer: String,
    val model: String,
    val hardware: String,
    val socManufacturer: String,
    val socModel: String,
    val systemBuild: String,
    val androidVersion: String,
    val sdkInt: Int,
    val supportedAbis: List<String>,
    val processorCount: Int,
    val is64BitRuntime: Boolean,
    val isLowRamDevice: Boolean,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val systemLowMemory: Boolean,
    val androidLowMemoryThresholdMb: Long,
    val appHeapClassMb: Int,
    val appPssMb: Int,
    val freeStorageMb: Long,
    val thermalStatus: String,
    val batteryPercent: Int,
    val acceleratorStatus: String,
    // BatteryManager reports these only when the device fuel gauge supports them.
    // -1 means unavailable; current may legitimately be negative while discharging.
    val batteryEnergyNwh: Long = -1L,
    val batteryChargeCounterUah: Long = -1L,
    val batteryCurrentNowUa: Long = -1L,
    val batteryCurrentAverageUa: Long = -1L,
    val batteryStatus: String = "UNKNOWN"
) {
    fun asReport(): String {
        val assessment = DeviceProfiler.assess(this)
        val selection = assessment.modelSelection
        return buildString {
            appendLine("SpaceDrive device profile")
            appendLine("Device: " + manufacturer + " " + model)
            appendLine("SoC manufacturer: " + socManufacturer)
            appendLine("SoC model: " + socModel)
            appendLine("Hardware: " + hardware)
            appendLine("System build: " + systemBuild)
            appendLine("Android: " + androidVersion + " (API " + sdkInt + ")")
            appendLine("ABIs: " + supportedAbis.joinToString())
            appendLine("Logical CPU cores reported: " + processorCount)
            appendLine("App process bitness: " + if (is64BitRuntime) "64-bit" else "32-bit")
            appendLine("Android low-RAM device flag: " + isLowRamDevice)
            appendLine("CPU ABI supported by bundled LiteRT-LM runtime: " + assessment.cpuRuntimeSupported)
            appendLine("Physical RAM can support the smallest context in principle: " + assessment.totalRamCanSupportSmallestContext)
            appendLine("Can install/import local model: " + assessment.canInstallLocalModel)
            assessment.acquisitionBlockReason?.let { appendLine("Model acquisition blocker: " + it) }
            appendLine("Can load local generation now: " + assessment.canRunLocalGenerativeModel)
            appendLine("Recommended local strategy: " + assessment.recommendedLocalExecution)
            appendLine("Total physical RAM: " + totalRamMb + " MB")
            appendLine("Available physical RAM: " + availableRamMb + " MB")
            appendLine("Android low-memory state: " + systemLowMemory)
            appendLine("Android low-memory threshold: " + androidLowMemoryThresholdMb + " MB")
            appendLine("App heap class (diagnostic only): " + appHeapClassMb + " MB")
            appendLine("App PSS: " + appPssMb + " MB")
            appendLine("Free app data storage: " + freeStorageMb + " MB")
            appendLine("Thermal status: " + thermalStatus)
            appendLine("Battery level: " + if (batteryPercent >= 0) "$batteryPercent%" else "unavailable")
            appendLine("Battery remaining-energy gauge: " + if (batteryEnergyNwh >= 0L) batteryEnergyNwh.toString() + " nWh" else "unavailable")
            appendLine("Battery charge counter: " + if (batteryChargeCounterUah >= 0L) batteryChargeCounterUah.toString() + " µAh" else "unavailable")
            appendLine("Battery current now / average: " +
                (batteryCurrentNowUa.takeIf { it != -1L }?.let { it.toString() + " µA" } ?: "unavailable") + " / " +
                (batteryCurrentAverageUa.takeIf { it != -1L }?.let { it.toString() + " µA" } ?: "unavailable"))
            appendLine("Battery charge status: " + batteryStatus)
            appendLine("Accelerators: " + acceleratorStatus)
            appendLine("Adaptive runtime tier: " + selection.tier.name)
            selection.contextTokens?.let { appendLine("Selected Qwen3 context: " + it + " tokens") }
            selection.budget?.let { budget ->
                appendLine("Estimated model weights: " + budget.modelWeightsMb + " MB")
                appendLine("Estimated KV cache: " + budget.kvCacheMb + " MB")
                appendLine("Estimated inference buffers: " + budget.inferenceBuffersMb + " MB")
                appendLine("Estimated LiteRT-LM overhead: " + budget.runtimeOverheadMb + " MB")
                appendLine("Additional safety margin: " + budget.safetyMarginMb + " MB")
                appendLine("Android/system reserve: " + budget.androidReserveMb + " MB")
                appendLine("Required available RAM: " + budget.requiredAvailableRamMb + " MB")
            }
            appendLine("Runtime decision: " + assessment.reason)
            appendLine("Active model backend: CPU. GPU/NPU acceleration is not enabled or assumed by this build.")
            appendLine("MemFusion/virtual RAM is not counted as physical inference memory.")
            appendLine("These estimates must be validated with real-device benchmarks.")
        }
    }
}

data class DeviceCapabilityAssessment(
    val cpuRuntimeSupported: Boolean,
    val totalPhysicalRamMb: Long,
    val totalRamCanSupportSmallestContext: Boolean,
    val minimumModelRamMb: Long,
    val storageCanInstallModel: Boolean,
    val modelSelection: RuntimeModelSelection
) {
    /** Model hardware and package support; independent of the current free-RAM snapshot. */
    val canInstallLocalModel: Boolean
        get() = cpuRuntimeSupported && totalRamCanSupportSmallestContext && storageCanInstallModel

    /** Current, fresh physical-memory/thermal/storage gate for native model allocation. */
    val canRunLocalGenerativeModel: Boolean
        get() = cpuRuntimeSupported && totalRamCanSupportSmallestContext &&
            modelSelection.supportsGenerativeLocalModel

    val recommendedLocalExecution: String
        get() = if (canRunLocalGenerativeModel) {
            "Qwen3 CPU inference at " + modelSelection.contextTokens + "-token context"
        } else {
            "Deterministic lightweight local planner"
        }

    val reason: String
        get() = when {
            !cpuRuntimeSupported ->
                "The app process is not using a compatible 64-bit CPU ABI for the LiteRT-LM runtime bundled with this build."
            !totalRamCanSupportSmallestContext ->
                "This device reports " + totalPhysicalRamMb +
                    " MB total physical RAM, below the estimated " +
                    minimumModelRamMb + " MB minimum required for the smallest Qwen3 profile including Android reserve."
            else -> modelSelection.reason
        }

    val acquisitionBlockReason: String?
        get() = when {
            !cpuRuntimeSupported || !totalRamCanSupportSmallestContext -> reason
            !storageCanInstallModel ->
                "SpaceDrive requires at least " + DeviceProfiler.MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB +
                    " MB free storage to download/import and verify the local model."
            else -> null
        }
}

object DeviceProfiler {
    // The app's LiteRT-LM package is treated as available only on its supported
    // Android ARM64 handset and x86_64 emulator targets. Do not infer ABI support.
    private val SUPPORTED_LOCAL_CPU_ABIS = setOf("arm64-v8a", "x86_64")
    const val MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB = 800L
    const val MINIMUM_FREE_STORAGE_FOR_LOAD_MB = 200L

    fun inspect(context: Context): DeviceProfile {
        val manager = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        val pss = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss / 1024
        val storage = File(context.filesDir.absolutePath).usableSpace
        val batteryManager = context.getSystemService(BatteryManager::class.java)
        val reportedBatteryPercent = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val batteryPercent = reportedBatteryPercent.takeIf { it in 0..100 } ?: -1
        fun longBatteryProperty(property: Int): Long =
            runCatching { batteryManager.getLongProperty(property) }
                .getOrNull()
                ?.takeIf { it != Long.MIN_VALUE }
                ?: -1L
        val batteryEnergyNwh = longBatteryProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
            .takeIf { it >= 0L } ?: -1L
        val batteryChargeCounterUah = longBatteryProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            .takeIf { it >= 0L } ?: -1L
        val batteryCurrentNowUa = longBatteryProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val batteryCurrentAverageUa = longBatteryProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        val batteryStatusCode = runCatching {
            batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS)
        }.getOrNull() ?: Int.MIN_VALUE
        val batteryStatus = when (batteryStatusCode) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "CHARGING"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "DISCHARGING"
            BatteryManager.BATTERY_STATUS_FULL -> "FULL"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "NOT_CHARGING"
            BatteryManager.BATTERY_STATUS_UNKNOWN -> "UNKNOWN"
            else -> "UNAVAILABLE"
        }
        val powerManager = context.getSystemService(PowerManager::class.java)
        val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (powerManager.currentThermalStatus) {
                0 -> "NONE"
                1 -> "LIGHT"
                2 -> "MODERATE"
                3 -> "SEVERE"
                4 -> "CRITICAL"
                5 -> "EMERGENCY"
                6 -> "SHUTDOWN"
                else -> "UNKNOWN"
            }
        } else {
            "unsupported by this Android version"
        }

        val socManufacturer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MANUFACTURER.orEmpty().ifBlank { "Unavailable" }
        } else {
            "Unavailable (requires Android 12 or newer)"
        }
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.orEmpty().ifBlank { "Unavailable (requires Android 12 or newer)" }
        } else {
            "Unavailable (requires Android 12 or newer)"
        }

        return DeviceProfile(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            hardware = Build.HARDWARE.orEmpty(),
            socManufacturer = socManufacturer,
            socModel = socModel,
            systemBuild = Build.DISPLAY.orEmpty().ifBlank { "Unavailable" },
            androidVersion = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            processorCount = Runtime.getRuntime().availableProcessors(),
            is64BitRuntime = Process.is64Bit(),
            isLowRamDevice = manager.isLowRamDevice,
            totalRamMb = memory.totalMem / (1024 * 1024),
            availableRamMb = memory.availMem / (1024 * 1024),
            systemLowMemory = memory.lowMemory,
            androidLowMemoryThresholdMb = memory.threshold / (1024 * 1024),
            appHeapClassMb = manager.memoryClass,
            appPssMb = pss,
            freeStorageMb = storage / (1024 * 1024),
            thermalStatus = thermalStatus,
            batteryPercent = batteryPercent,
            batteryEnergyNwh = batteryEnergyNwh,
            batteryChargeCounterUah = batteryChargeCounterUah,
            batteryCurrentNowUa = batteryCurrentNowUa,
            batteryCurrentAverageUa = batteryCurrentAverageUa,
            batteryStatus = batteryStatus,
            // LiteRT-LM is configured for CPU. Native hardware acceleration is not assumed.
            acceleratorStatus = "CPU backend only; GPU/NPU are not enabled or selected by this build."
        )
    }

    fun assess(profile: DeviceProfile): DeviceCapabilityAssessment {
        val cpuRuntimeSupported = profile.is64BitRuntime &&
            profile.processorCount > 0 &&
            profile.supportedAbis.any { it in SUPPORTED_LOCAL_CPU_ABIS }
        val smallestBudget = ModelMemoryBudget.estimate(
            totalRamMb = profile.totalRamMb,
            androidLowMemoryThresholdMb = profile.androidLowMemoryThresholdMb,
            contextTokens = ModelMemoryBudget.SUPPORTED_CONTEXTS.last()
        )
        val totalRamCanSupportSmallestContext =
            profile.totalRamMb >= smallestBudget.requiredAvailableRamMb
        val selection = AdaptiveRuntimeSelector.select(
            totalRamMb = profile.totalRamMb,
            availableRamMb = profile.availableRamMb,
            androidLowMemoryThresholdMb = profile.androidLowMemoryThresholdMb,
            systemLowMemory = profile.systemLowMemory,
            thermalStatus = profile.thermalStatus,
            freeStorageMb = profile.freeStorageMb,
            cpuRuntimeSupported = cpuRuntimeSupported
        )
        return DeviceCapabilityAssessment(
            cpuRuntimeSupported = cpuRuntimeSupported,
            totalPhysicalRamMb = profile.totalRamMb,
            totalRamCanSupportSmallestContext = totalRamCanSupportSmallestContext,
            minimumModelRamMb = smallestBudget.requiredAvailableRamMb,
            storageCanInstallModel = profile.freeStorageMb >= MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB,
            modelSelection = selection
        )
    }

    fun runtimeSelection(profile: DeviceProfile): RuntimeModelSelection =
        assess(profile).modelSelection

    /**
     * Installation is a hardware/storage decision. Current available RAM, Android's
     * low-memory signal and thermal state affect loading now, not whether a verified
     * model file can be stored for a later eligible moment.
     */
    fun modelAcquisitionBlockReason(profile: DeviceProfile): String? {
        return assess(profile).acquisitionBlockReason
    }

    fun modelDownloadBlockReason(profile: DeviceProfile): String? {
        if (profile.freeStorageMb < MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB) {
            return "SpaceDrive measured " + profile.freeStorageMb +
                " MB free storage. At least " + MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB +
                " MB is required for the model download and verified private copy."
        }
        return null
    }

    fun modelLoadBlockReason(profile: DeviceProfile): String? {
        val assessment = assess(profile)
        if (!assessment.canRunLocalGenerativeModel) {
            return assessment.reason
        }
        return null
    }
}
