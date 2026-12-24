package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCapturePolicyTest {
    @Test
    fun onlyIdleSessionCanStartAnotherRecognitionRequest() {
        assertTrue(VoiceCapturePolicy.canStart(VoiceCapturePhase.IDLE))
        listOf(
            VoiceCapturePhase.REQUESTING_PERMISSION,
            VoiceCapturePhase.STARTING,
            VoiceCapturePhase.LISTENING,
            VoiceCapturePhase.FINALIZING
        ).forEach { phase ->
            assertFalse("A second recognizer must not start during $phase", VoiceCapturePolicy.canStart(phase))
        }
    }

    @Test
    fun onlyAnActiveListeningSessionCanBeFinished() {
        assertTrue(VoiceCapturePolicy.canFinish(VoiceCapturePhase.LISTENING))
        assertFalse(VoiceCapturePolicy.canFinish(VoiceCapturePhase.IDLE))
        assertFalse(VoiceCapturePolicy.canFinish(VoiceCapturePhase.REQUESTING_PERMISSION))
        assertFalse(VoiceCapturePolicy.canFinish(VoiceCapturePhase.STARTING))
        assertFalse(VoiceCapturePolicy.canFinish(VoiceCapturePhase.FINALIZING))
    }

    @Test
    fun everyActiveSessionCanBeCancelled() {
        assertFalse(VoiceCapturePolicy.canCancel(VoiceCapturePhase.IDLE))
        listOf(
            VoiceCapturePhase.REQUESTING_PERMISSION,
            VoiceCapturePhase.STARTING,
            VoiceCapturePhase.LISTENING,
            VoiceCapturePhase.FINALIZING
        ).forEach { phase ->
            assertTrue("An active session must remain cancellable during $phase", VoiceCapturePolicy.canCancel(phase))
        }
    }

    @Test
    fun buttonLabelReflectsTheActualCapturePhase() {
        assertEquals("Speak a request", VoiceCapturePolicy.buttonLabel(VoiceCapturePhase.IDLE))
        assertEquals("Waiting for permission…", VoiceCapturePolicy.buttonLabel(VoiceCapturePhase.REQUESTING_PERMISSION))
        assertEquals("Starting voice…", VoiceCapturePolicy.buttonLabel(VoiceCapturePhase.STARTING))
        assertEquals("Finish voice input", VoiceCapturePolicy.buttonLabel(VoiceCapturePhase.LISTENING))
        assertEquals("Transcribing…", VoiceCapturePolicy.buttonLabel(VoiceCapturePhase.FINALIZING))
    }
}
