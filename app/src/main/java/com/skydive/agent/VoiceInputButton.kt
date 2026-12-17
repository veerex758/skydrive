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
import java.util.Locale

@Composable
fun VoiceInputButton(
    onTranscript: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val context = LocalContext.current
    val latestEnabled by rememberUpdatedState(enabled)
    var status by remember { mutableStateOf("Voice input is idle.") }
    var listening by remember { mutableStateOf(false) }
    var activeRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    val startOnDeviceRecognition: () -> Unit = {
        if (!latestEnabled) {
            status = "Voice input is disabled by the emergency safety control."
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        ) {
            status = "On-device speech recognition is not installed or available. You can still type your request."
        } else {
            try {
                val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                activeRecognizer = recognizer
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        listening = true
                        status = "Listening on this device. Tap the button again to stop."
                    }
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() { status = "Finishing on-device transcription…" }
                    override fun onError(error: Int) {
                        listening = false
                        status = "Voice input stopped (recognition error " + error + ")."
                        activeRecognizer?.destroy()
                        activeRecognizer = null
                    }
                    override fun onResults(results: Bundle?) {
                        val transcript = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        listening = false
                        if (transcript.isNotBlank()) {
                            onTranscript(transcript)
                            status = "Transcript added to the request box. Review it before submitting."
                        } else {
                            status = "No speech was recognised. Try again or type your request."
                        }
                        activeRecognizer?.destroy()
                        activeRecognizer = null
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                }
                status = "Starting on-device speech recognition…"
                recognizer.startListening(intent)
            } catch (failure: Exception) {
                listening = false
                status = "On-device voice input could not start. Type your request instead."
                activeRecognizer?.destroy()
                activeRecognizer = null
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && latestEnabled) startOnDeviceRecognition()
        else if (!granted) status = "Microphone permission was not granted. Voice input remains off."
        else status = "Voice input is disabled by the emergency safety control."
    }

    LaunchedEffect(enabled) {
        if (!enabled) {
            activeRecognizer?.cancel()
            activeRecognizer?.destroy()
            activeRecognizer = null
            listening = false
            status = "Voice input stopped by the emergency safety control."
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activeRecognizer?.cancel()
            activeRecognizer?.destroy()
            activeRecognizer = null
        }
    }

    Column(modifier = modifier) {
        Button(
            onClick = {
                if (listening) {
                    activeRecognizer?.cancel()
                    activeRecognizer?.destroy()
                    activeRecognizer = null
                    listening = false
                    status = "Voice input stopped."
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
                ) {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) startOnDeviceRecognition()
                    else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    status = "On-device speech recognition is not available. No online speech fallback is used."
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled
        ) {
            Text(if (listening) "Stop voice input" else "Speak a request")
        }
        Text(status)
    }
}
