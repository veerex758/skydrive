package com.skydive.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.skydive.agent.core.VoiceCapturePhase
import com.skydive.agent.core.VoiceCapturePolicy
import java.util.Locale

private const val MAX_VOICE_TRANSCRIPT_CHARS = 4_000

@Composable
fun VoiceInputButton(
    onTranscript: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onPartialTranscript: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnTranscript by rememberUpdatedState(onTranscript)
    val latestOnPartialTranscript by rememberUpdatedState(onPartialTranscript)
    var phase by remember { mutableStateOf(VoiceCapturePhase.IDLE) }
    var status by remember { mutableStateOf("Voice input is idle.") }
    var activeRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var permissionRequestPending by remember { mutableStateOf(false) }
    val latestRecognizer by rememberUpdatedState(activeRecognizer)

    fun releaseRecognizer(recognizer: SpeechRecognizer, cancel: Boolean) {
        if (activeRecognizer === recognizer) {
            activeRecognizer = null
            phase = VoiceCapturePhase.IDLE
        }
        if (cancel) runCatching { recognizer.cancel() }
        runCatching { recognizer.destroy() }
    }

    fun cancelVoiceSession(message: String) {
        permissionRequestPending = false
        val recognizer = activeRecognizer
        activeRecognizer = null
        phase = VoiceCapturePhase.IDLE
        recognizer?.let {
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        status = message
    }

    fun onDeviceRecognitionAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }
                .getOrDefault(false)

    val startOnDeviceRecognition: () -> Unit = start@{
        if (!latestEnabled) {
            status = "Voice input is disabled by the emergency safety control."
            return@start
        }
        if (!VoiceCapturePolicy.canStart(phase)) return@start
        if (!onDeviceRecognitionAvailable()) {
            status = "On-device speech recognition is not installed or available. You can still type your request."
            return@start
        }

        phase = VoiceCapturePhase.STARTING
        status = "Starting on-device speech recognition…"
        try {
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            activeRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (activeRecognizer !== recognizer) return
                    phase = VoiceCapturePhase.LISTENING
                    status = "Listening on this device. Finish your phrase or cancel voice input."
                }

                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    if (activeRecognizer !== recognizer) return
                    phase = VoiceCapturePhase.FINALIZING
                    status = "Finishing on-device transcription…"
                }

                override fun onError(error: Int) {
                    if (activeRecognizer !== recognizer) return
                    releaseRecognizer(recognizer, cancel = false)
                    status = recognitionErrorMessage(error)
                }

                override fun onResults(results: Bundle?) {
                    if (activeRecognizer !== recognizer) return
                    val transcript = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                        .take(MAX_VOICE_TRANSCRIPT_CHARS)

                    releaseRecognizer(recognizer, cancel = false)
                    if (transcript.isNotBlank()) {
                        latestOnTranscript(transcript)
                        status = "Transcript added. Review the request before creating a plan."
                    } else {
                        status = "No speech was recognised. Try again or type your request."
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (activeRecognizer !== recognizer) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                        .take(MAX_VOICE_TRANSCRIPT_CHARS)
                    if (partial.isNotBlank()) latestOnPartialTranscript(partial)
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer.startListening(intent)
        } catch (_: Exception) {
            activeRecognizer?.let { releaseRecognizer(it, cancel = true) }
            phase = VoiceCapturePhase.IDLE
            status = "On-device voice input could not start. Type your request instead."
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!permissionRequestPending) {
            // The user cancelled while Android's permission dialog was visible.
            return@rememberLauncherForActivityResult
        }
        permissionRequestPending = false
        phase = VoiceCapturePhase.IDLE
        if (granted && latestEnabled) {
            startOnDeviceRecognition()
        } else if (!granted) {
            status = "Microphone permission was not granted. Voice input remains off."
        } else {
            status = "Voice input is disabled by the emergency safety control."
        }
    }

    LaunchedEffect(enabled) {
        if (!enabled && VoiceCapturePolicy.canCancel(phase)) {
            cancelVoiceSession("Voice input stopped by the emergency safety control.")
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            latestRecognizer?.let { recognizer ->
                runCatching { recognizer.cancel() }
                runCatching { recognizer.destroy() }
            }
        }
    }

    Column(modifier = modifier) {
        Button(
            onClick = {
                when {
                    VoiceCapturePolicy.canFinish(phase) -> {
                        val recognizer = activeRecognizer
                        if (recognizer == null) {
                            phase = VoiceCapturePhase.IDLE
                            status = "Voice input is no longer active. Try again."
                        } else {
                            phase = VoiceCapturePhase.FINALIZING
                            status = "Finishing on-device transcription…"
                            runCatching { recognizer.stopListening() }
                                .onFailure {
                                    cancelVoiceSession("Voice input could not finish. Try again or type your request.")
                                }
                        }
                    }

                    VoiceCapturePolicy.canStart(phase) -> {
                        if (!onDeviceRecognitionAvailable()) {
                            status = "On-device speech recognition is not available. No online speech fallback is used."
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                startOnDeviceRecognition()
                            } else {
                                permissionRequestPending = true
                                phase = VoiceCapturePhase.REQUESTING_PERMISSION
                                status = "Waiting for microphone permission from Android…"
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled && (
                VoiceCapturePolicy.canStart(phase) ||
                    VoiceCapturePolicy.canFinish(phase)
                )
        ) {
            Text(VoiceCapturePolicy.buttonLabel(phase))
        }

        if (VoiceCapturePolicy.canCancel(phase)) {
            OutlinedButton(
                onClick = { cancelVoiceSession("Voice input cancelled.") },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Cancel voice input")
            }
        }
        Text(status)
    }
}

private fun recognitionErrorMessage(error: Int): String = when (error) {
    SpeechRecognizer.ERROR_AUDIO -> "The microphone audio could not be processed. Check microphone access and try again."
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Android did not grant microphone access. Voice input remains off."
    SpeechRecognizer.ERROR_NO_MATCH -> "No words were recognised. Try speaking more clearly or type your request."
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech was detected. Tap Speak to try again."
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The on-device speech recognizer is busy. Try again in a moment."
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "The installed on-device speech model does not support the phone's language setting."
    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "The on-device speech model for the phone's language is unavailable."
    else -> "On-device voice input stopped unexpectedly. You can retry or type your request."
}
