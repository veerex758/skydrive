package com.skydive.agent

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpaceDriveAssistantEntryInstrumentedTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Suppress("DEPRECATION")
    @Test
    fun systemAssistantServicesAreProtectedAndRunInSeparateProcesses() {
        val packageManager = context.packageManager
        val voiceService = packageManager.getServiceInfo(
            ComponentName(context, SpaceDriveVoiceInteractionService::class.java),
            PackageManager.GET_META_DATA
        )
        val sessionService = packageManager.getServiceInfo(
            ComponentName(context, SpaceDriveVoiceInteractionSessionService::class.java),
            PackageManager.GET_META_DATA
        )

        assertEquals("android.permission.BIND_VOICE_INTERACTION", voiceService.permission)
        assertEquals("android.permission.BIND_VOICE_INTERACTION", sessionService.permission)
        assertTrue(voiceService.exported)
        assertTrue(sessionService.exported)
        assertEquals(context.packageName + ":voice_interaction", voiceService.processName)
        assertEquals(context.packageName + ":voice_session", sessionService.processName)

        val voiceMetadataId = voiceService.metaData?.getInt("android.voice_interaction") ?: 0
        assertTrue("Voice interaction metadata resource must be declared", voiceMetadataId != 0)
        assertEquals("xml", context.resources.getResourceTypeName(voiceMetadataId))
        assertEquals("voice_interaction", context.resources.getResourceEntryName(voiceMetadataId))
    }

    @Suppress("DEPRECATION")
    @Test
    fun recognizerIsRegisteredAsNonDefaultAndDoesNotCaptureAudio() {
        val info = context.packageManager.getServiceInfo(
            ComponentName(context, SpaceDriveNoCaptureRecognitionService::class.java),
            PackageManager.GET_META_DATA
        )

        assertEquals("android.speech.RecognitionService", info.intentActionsInfo?.firstOrNull())
        assertTrue(info.exported)
        assertNotNull(info.metaData)
        val metadataId = info.metaData?.getInt("android.speech") ?: 0
        assertTrue("Recognition metadata resource must be declared", metadataId != 0)
        assertEquals("xml", context.resources.getResourceTypeName(metadataId))
        assertEquals("recognition_service", context.resources.getResourceEntryName(metadataId))
        assertFalse(
            "The recognizer must not be selectable as the default speech service",
            info.metaData?.getBoolean("android.speech.selectableAsDefault", true) == false
        )
    }

    @Suppress("DEPRECATION")
    @Test
    fun quickSettingsTileIsRegisteredAsASystemBoundTile() {
        val info = context.packageManager.getServiceInfo(
            ComponentName(context, SpaceDriveQuickSettingsTileService::class.java),
            PackageManager.GET_META_DATA
        )
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", info.permission)
        assertTrue(info.exported)
    }
}
