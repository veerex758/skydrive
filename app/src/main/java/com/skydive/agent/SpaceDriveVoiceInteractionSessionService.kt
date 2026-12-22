package com.skydive.agent

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/**
 * Android creates this service only when the user invokes the system assistant.
 * It is isolated from the lightweight, system-kept VoiceInteractionService.
 */
class SpaceDriveVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle): VoiceInteractionSession =
        SpaceDriveVoiceInteractionSession(this)
}
