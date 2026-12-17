package com.skydive.agent

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.video.AudioConfig
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File

@SuppressLint("MissingPermission")
@Composable
fun MediaCapturePanel(emergencyStopActive: Boolean = false) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var cameraEnabled by rememberSaveable { mutableStateOf(false) }
    var audioGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var audioEnabled by rememberSaveable { mutableStateOf(false) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var status by rememberSaveable { mutableStateOf("Camera and microphone are off until you enable them here.") }

    val controller = remember(context) {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.VIDEO_CAPTURE)
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraGranted = granted
        cameraEnabled = granted
        status = if (granted) "Camera enabled while this screen is visible." else "Camera permission was not granted."
    }
    val audioPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        audioGranted = granted
        audioEnabled = granted
        status = if (granted) "Microphone audio is enabled for video recording." else "Video recording will remain silent."
    }

    LaunchedEffect(emergencyStopActive) {
        if (emergencyStopActive) {
            recording?.stop()
            recording = null
            isRecording = false
            cameraEnabled = false
            audioEnabled = false
            controller.unbind()
            status = "Emergency stop active. Camera and microphone were stopped."
        }
    }

    DisposableEffect(cameraEnabled, cameraGranted, lifecycleOwner) {
        if (cameraEnabled && cameraGranted) {
            runCatching { controller.bindToLifecycle(lifecycleOwner) }
                .onFailure { status = "Camera could not be opened on this device." }
        }
        onDispose {
            recording?.stop()
            recording = null
            isRecording = false
            controller.unbind()
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Camera and media", style = MaterialTheme.typography.titleMedium)
            Text(
                "Capture is user-started and visible. Photos and videos are saved in SpaceDrive's private app storage.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!cameraEnabled || !cameraGranted) {
                Button(
                    onClick = { cameraPermission.launch(Manifest.permission.CAMERA) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !emergencyStopActive
                ) {
                    Text(if (emergencyStopActive) "Camera disabled by emergency stop" else "Enable camera")
                }
            } else {
                AndroidView(
                    factory = { viewContext ->
                        PreviewView(viewContext).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            this.controller = controller
                        }
                    },
                    update = { it.controller = controller },
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Record microphone audio")
                        Text(
                            "Off by default. Only enabled after a separate permission request.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = audioEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled && !audioGranted) {
                                audioPermission.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                audioEnabled = enabled
                            }
                        },
                        enabled = !isRecording
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val directory = File(context.filesDir, "media")
                            if (!directory.exists()) directory.mkdirs()
                            val savedFile = File(directory, "photo-" + System.currentTimeMillis() + ".jpg")
                            try {
                                controller.takePicture(
                                    ImageCapture.OutputFileOptions.Builder(savedFile).build(),
                                    ContextCompat.getMainExecutor(context),
                                    object : ImageCapture.OnImageSavedCallback {
                                        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                            status = "Photo saved privately: " + savedFile.name
                                        }
                                        override fun onError(exception: ImageCaptureException) {
                                            status = "Photo capture failed. No file was reported as saved."
                                        }
                                    }
                                )
                            } catch (failure: Exception) {
                                status = "Photo capture could not start."
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !emergencyStopActive && !isRecording
                    ) { Text("Take photo") }
                    Button(
                        onClick = {
                            if (isRecording) {
                                recording?.stop()
                                status = "Stopping video recording…"
                            } else {
                                val directory = File(context.filesDir, "media")
                                if (!directory.exists()) directory.mkdirs()
                                val savedFile = File(directory, "video-" + System.currentTimeMillis() + ".mp4")
                                try {
                                    val audioConfig = if (audioEnabled && audioGranted) {
                                        AudioConfig.create(true)
                                    } else {
                                        AudioConfig.AUDIO_DISABLED
                                    }
                                    recording = controller.startRecording(
                                        FileOutputOptions.Builder(savedFile).build(),
                                        audioConfig,
                                        ContextCompat.getMainExecutor(context)
                                    ) { event ->
                                        when (event) {
                                            is VideoRecordEvent.Start -> {
                                                isRecording = true
                                                status = "Recording video. The recording indicator is visible in SpaceDrive."
                                            }
                                            is VideoRecordEvent.Finalize -> {
                                                isRecording = false
                                                recording = null
                                                status = if (event.hasError()) {
                                                    "Video recording failed (" + event.error + ")."
                                                } else {
                                                    "Video saved privately: " + savedFile.name
                                                }
                                            }
                                        }
                                    }
                                } catch (failure: Exception) {
                                    isRecording = false
                                    recording = null
                                    status = "Video recording could not start. Check camera and microphone permissions."
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !emergencyStopActive || isRecording
                    ) { Text(if (isRecording) "Stop video" else "Record video") }
                }
                if (isRecording) {
                    Text("● RECORDING", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = {
                        if (isRecording) recording?.stop()
                        cameraEnabled = false
                        audioEnabled = false
                        status = "Camera and microphone stopped."
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Close camera") }
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}
