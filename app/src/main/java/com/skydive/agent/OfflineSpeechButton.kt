package com.skydive.agent

import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import java.util.UUID

@Composable
fun OfflineSpeechButton(text: String, emergencyStopActive: Boolean = false) {
    val context = LocalContext.current
    val latestEmergencyStopActive by rememberUpdatedState(emergencyStopActive)
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var status by remember { mutableStateOf("Speech is stopped.") }
    var speaking by remember { mutableStateOf(false) }
    var initializing by remember { mutableStateOf(false) }

    LaunchedEffect(emergencyStopActive) {
        if (emergencyStopActive) {
            engine?.stop()
            speaking = false
            initializing = false
            status = "Speech stopped by the emergency safety control."
        }
    }

    DisposableEffect(engine) {
        onDispose {
            engine?.stop()
            engine?.shutdown()
        }
    }

    Button(
        onClick = {
            if (speaking || initializing) {
                engine?.stop()
                speaking = false
                initializing = false
                status = "Speech stopped."
            } else {
                engine?.stop()
                initializing = true
                status = "Checking installed offline voices…"

                val nextEngine = TextToSpeech(context) { result ->
                    if (latestEmergencyStopActive) {
                        engine?.stop()
                        speaking = false
                        initializing = false
                        status = "Speech stopped by the emergency safety control."
                        return@TextToSpeech
                    }
                    initializing = false
                    if (result != TextToSpeech.SUCCESS) {
                        status = "Android speech output could not be initialized."
                        speaking = false
                        return@TextToSpeech
                    }

                    val locale = Locale.getDefault()
                    val localVoice = nextVoice(engine?.voices, locale)
                    if (localVoice == null) {
                        status = "No installed offline voice is available for " + locale.displayName + ". No network voice was used."
                        speaking = false
                    } else {
                        val activeEngine = engine
                        if (activeEngine == null) {
                            status = "Speech output is unavailable."
                            speaking = false
                        } else {
                            activeEngine.voice = localVoice
                            activeEngine.setOnUtteranceProgressListener(
                                object : UtteranceProgressListener() {
                                    private val mainHandler = Handler(Looper.getMainLooper())

                                    override fun onStart(utteranceId: String) {
                                        mainHandler.post {
                                            speaking = true
                                            status = "Speaking with an installed offline voice."
                                        }
                                    }

                                    override fun onDone(utteranceId: String) {
                                        mainHandler.post {
                                            speaking = false
                                            status = "Speech finished."
                                        }
                                    }

                                    override fun onError(utteranceId: String) {
                                        mainHandler.post {
                                            speaking = false
                                            status = "Speech output failed."
                                        }
                                    }
                                }
                            )
                            val utteranceId = "spacedrive-" + UUID.randomUUID()
                            val code = activeEngine.speak(
                                text.take(1600),
                                TextToSpeech.QUEUE_FLUSH,
                                null,
                                utteranceId
                            )
                            if (code == TextToSpeech.SUCCESS) {
                                speaking = true
                                status = "Speaking with an installed offline voice."
                            } else {
                                speaking = false
                                status = "Speech output failed to start."
                            }
                        }
                    }
                }
                engine = nextEngine
            }
        },
        enabled = !text.isBlank() && !emergencyStopActive
    ) {
        Text(when {
            speaking -> "Stop speech"
            initializing -> "Preparing voice…"
            else -> "Speak summary"
        })
    }
    Text(status)
}

private fun nextVoice(
    voices: Set<android.speech.tts.Voice>?,
    locale: Locale
): android.speech.tts.Voice? = voices
    ?.filter { voice ->
        voice.locale.language == locale.language &&
            !voice.isNetworkConnectionRequired
    }
    ?.sortedWith(compareBy<android.speech.tts.Voice>({ it.quality * -1 }, { it.name }))
    ?.firstOrNull()
