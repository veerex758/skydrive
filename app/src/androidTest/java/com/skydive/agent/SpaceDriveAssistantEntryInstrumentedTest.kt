package com.skydive.agent

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(
            context.packageName + ":voice_interaction",
            voiceService.processName
        )
        assertEquals(
            context.packageName + ":voice_session",
            sessionService.processName
        )
        assertEquals(
            R.xml.voice_interaction,
            voiceService.metaData?.getInt("android.voice_interaction")
        )
    }

    @Test
    fun assistantMetadataDisablesScreenAssistAndUsesNonCapturingRecognizer() {
        val namespace = "http://schemas.android.com/apk/res/android"
        val voiceParser = context.resources.getXml(R.xml.voice_interaction)
        try {
            voiceParser.nextTag()
            assertEquals("voice-interaction-service", voiceParser.name)
            assertEquals(
                "com.skydive.agent.SpaceDriveVoiceInteractionSessionService",
                voiceParser.getAttributeValue(namespace, "sessionService")
            )
            assertEquals(
                "com.skydive.agent.SpaceDriveNoCaptureRecognitionService",
                voiceParser.getAttributeValue(namespace, "recognitionService")
            )
            assertFalse(voiceParser.getAttributeBooleanValue(namespace, "supportsAssist", true))
        } finally {
            voiceParser.close()
        }

        val recognitionParser = context.resources.getXml(R.xml.recognition_service)
        try {
            recognitionParser.nextTag()
            assertEquals("recognition-service", recognitionParser.name)
            assertFalse(
                recognitionParser.getAttributeBooleanValue(
                    namespace,
                    "selectableAsDefault",
                    true
                )
            )
        } finally {
            recognitionParser.close()
        }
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
