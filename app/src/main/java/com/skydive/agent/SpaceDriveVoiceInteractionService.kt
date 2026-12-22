package com.skydive.agent

import android.service.voice.VoiceInteractionService

/**
 * System-owned entry point when the user explicitly chooses SpaceDrive as
 * Android's default assistant.
 *
 * This service intentionally does not initialise a hotword detector, open the
 * microphone, inspect the foreground app, or load the language model. Heavy
 * assistant work is deferred until Android creates a visible session.
 */
class SpaceDriveVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        // No always-on listening or background audio capture is enabled.
    }
}
