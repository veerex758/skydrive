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
    val totalRamMb: Long,
    val availableRamMb: Long,
    val appHeapClassMb: Int,
    val appPssMb: Int,
    val freeStorageMb: Long,
    val thermalStatus: String,
    val batteryPercent: Int,
    val acceleratorStatus: String
) {
    fun asReport(): String = buildString {
        appendLine("SpaceDrive device profile")
        appendLine("Device: " + manufacturer + " " + model)
        appendLine("SoC manufacturer: " + socManufacturer)
        appendLine("SoC model: " + socModel)
        appendLine("Hardware: " + hardware)
        appendLine("System build: " + systemBuild)
        appendLine("Android: " + androidVersion + " (API " + sdkInt + ")")
        appendLine("ABIs: " + supportedAbis.joinToString())
        appendLine("Total RAM: " + totalRamMb + " MB")
        appendLine("Available RAM: " + availableRamMb + " MB")
        appendLine("App heap class: " + appHeapClassMb + " MB")
        appendLine("App PSS: " + appPssMb + " MB")
        appendLine("Free app data storage: " + freeStorageMb + " MB")
        appendLine("Thermal status: " + thermalStatus)
        appendLine("Battery level: " + if (batteryPercent >= 0) "$batteryPercent%" else "unavailable")
        appendLine("Accelerators: " + acceleratorStatus)
    }
}

object DeviceProfiler {
    // The selected Qwen3 0.6B INT4 export has shown roughly 1.9–2.1 GiB
    // peak RSS in published tests on other phones. This is a conservative
    // preflight threshold, not proof that this device can run the model.
    const val MINIMUM_FREE_RAM_FOR_MODEL_MB = 2200L
    const val MINIMUM_APP_HEAP_CLASS_FOR_MODEL_MB = 512
    const val MINIMUM_FREE_STORAGE_FOR_DOWNLOAD_MB = 800L
    const val MINIMUM_FREE_STORAGE_FOR_LOAD_MB = 200L

    fun inspect(context: Context): DeviceProfile {
        val manager = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        val pss = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss / 1024
        val storage = File(context.filesDir.absolutePath).usableSpace
        val batteryManager = context.getSystemService(BatteryManager::class.java)
        val batteryPercent = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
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
            Build.SOC_MODEL.orEmpty().ifBlank { "Unavailable" }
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
            totalRamMb = memory.totalMem / (1024 * 1024),
            availableRamMb = memory.availMem / (1024 * 1024),
            appHeapClassMb = manager.memoryClass,
            appPssMb = pss,
            freeStorageMb = storage / (1024 * 1024),
            thermalStatus = thermalStatus,
            batteryPercent = batteryPercent,
            // This app build explicitly selects LiteRT-LM's CPU backend.
            // It does not query NPU/GPU driver or NNAPI device availability yet.
            acceleratorStatus = "Not probed; LiteRT-LM is configured for CPU inference."
        )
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
        if (profile.appHeapClassMb < MINIMUM_APP_HEAP_CLASS_FOR_MODEL_MB) {
            return "This device reports an Android app memory class of " + profile.appHeapClassMb +
                " MB. The current Qwen3 runtime profile requires a device class of at least " +
                MINIMUM_APP_HEAP_CLASS_FOR_MODEL_MB + " MB. SpaceDrive will use lightweight mode instead."
        }
        if (profile.availableRamMb < MINIMUM_FREE_RAM_FOR_MODEL_MB) {
            return "SpaceDrive measured " + profile.availableRamMb +
                " MB available RAM. Model loading is blocked below " +
                MINIMUM_FREE_RAM_FOR_MODEL_MB + " MB to reduce out-of-memory risk. SpaceDrive will use lightweight mode instead."
        }
        if (profile.freeStorageMb < MINIMUM_FREE_STORAGE_FOR_LOAD_MB) {
            return "At least " + MINIMUM_FREE_STORAGE_FOR_LOAD_MB +
                " MB free storage is required for runtime cache."
        }
        if (profile.thermalStatus in setOf("SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN")) {
            return "The device is too hot to safely load the local model. Let it cool, then refresh diagnostics."
        }
        return null
    }
}
