package com.skydive.agent

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Android requires a RecognitionService reference in voice-interaction metadata.
 *
 * This compatibility service intentionally does not open the microphone or
 * process audio. System voice recognition is reported as unsupported here;
 * users start the existing on-device recognizer only from the visible app UI.
 */
class SpaceDriveNoCaptureRecognitionService : RecognitionService() {

    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        runCatching {
            listener.error(SpeechRecognizer.ERROR_NOT_SUPPORTED)
        }
    }

    override fun onStopListening(listener: Callback) {
        runCatching {
            listener.error(SpeechRecognizer.ERROR_NOT_SUPPORTED)
        }
    }

    override fun onCancel(listener: Callback) {
        // No audio session was opened, so cancellation has nothing to release.
    }
}
