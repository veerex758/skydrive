package com.skydive.agent.model

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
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
        val selection = DeviceProfiler.runtimeSelection(this)
        return buildString {
            appendLine("SpaceDrive device profile")
            appendLine("Device: " + manufacturer + " " + model)
            appendLine("SoC manufacturer: " + socManufacturer)
            appendLine("SoC model: " + socModel)
            appendLine("Hardware: " + hardware)
            appendLine("System build: " + systemBuild)
            appendLine("Android: " + androidVersion + " (API " + sdkInt + ")")
            appendLine("ABIs: " + supportedAbis.joinToString())
            appendLine("CPU cores reported: " + processorCount)
            appendLine("64-bit runtime: " + is64BitRuntime)
            appendLine("Android low-RAM device flag: " + isLowRamDevice)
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
            appendLine("Runtime decision: " + selection.reason)
            appendLine("MemFusion/virtual RAM is not counted as physical inference memory.")
            appendLine("These estimates must be validated with real-device benchmarks.")
        }
    }
}

object DeviceProfiler {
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
            is64BitRuntime = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty(),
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
            acceleratorStatus = "Not probed; LiteRT-LM is configured for CPU inference."
        )
    }

    fun runtimeSelection(profile: DeviceProfile): RuntimeModelSelection =
        AdaptiveRuntimeSelector.select(
            totalRamMb = profile.totalRamMb,
            availableRamMb = profile.availableRamMb,
            androidLowMemoryThresholdMb = profile.androidLowMemoryThresholdMb,
            systemLowMemory = profile.systemLowMemory,
            thermalStatus = profile.thermalStatus,
            freeStorageMb = profile.freeStorageMb
        )

    fun modelDownloadBlockReason(profile: DeviceProfile): String? {
        if (profile.freeStorageMb < MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB) {
            return "SpaceDrive measured " + profile.freeStorageMb +
                " MB free storage. At least " + MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB +
                " MB is required for the model download and verified private copy."
        }
        return null
    }

    fun modelLoadBlockReason(profile: DeviceProfile): String? {
        val selection = runtimeSelection(profile)
        if (!selection.supportsGenerativeLocalModel) {
            return selection.reason
        }
        return null
    }
}
