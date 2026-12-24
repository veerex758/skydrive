package com.skydive.agent.core

/** Visible, user-started speech session states. No state starts capture implicitly. */
enum class VoiceCapturePhase {
    IDLE,
    REQUESTING_PERMISSION,
    STARTING,
    LISTENING,
    FINALIZING
}

object VoiceCapturePolicy {
    fun canStart(phase: VoiceCapturePhase): Boolean =
        phase == VoiceCapturePhase.IDLE

    fun canFinish(phase: VoiceCapturePhase): Boolean =
        phase == VoiceCapturePhase.LISTENING

    fun canCancel(phase: VoiceCapturePhase): Boolean =
        phase != VoiceCapturePhase.IDLE

    fun buttonLabel(phase: VoiceCapturePhase): String = when (phase) {
        VoiceCapturePhase.IDLE -> "Speak a request"
        VoiceCapturePhase.REQUESTING_PERMISSION -> "Waiting for permission…"
        VoiceCapturePhase.STARTING -> "Starting voice…"
        VoiceCapturePhase.LISTENING -> "Finish voice input"
        VoiceCapturePhase.FINALIZING -> "Transcribing…"
    }
}
