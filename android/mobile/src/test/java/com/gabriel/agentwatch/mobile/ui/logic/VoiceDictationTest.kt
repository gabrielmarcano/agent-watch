package com.gabriel.agentwatch.mobile.ui.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDictationTest {

    @Test
    fun dragClassificationDistinguishesCancelLockAndNeutral() {
        assertEquals(
            VoiceDragAction.NONE,
            classifyVoiceDrag(dragX = -30f, dragY = -20f, cancelThresholdPx = 100f, lockThresholdPx = 80f)
        )
        assertEquals(
            VoiceDragAction.CANCEL,
            classifyVoiceDrag(dragX = -110f, dragY = -20f, cancelThresholdPx = 100f, lockThresholdPx = 80f)
        )
        assertEquals(
            VoiceDragAction.LOCK,
            classifyVoiceDrag(dragX = -15f, dragY = -90f, cancelThresholdPx = 100f, lockThresholdPx = 80f)
        )
        // Diagonal drag resolves by dominant axis.
        assertEquals(
            VoiceDragAction.CANCEL,
            classifyVoiceDrag(dragX = -120f, dragY = -90f, cancelThresholdPx = 100f, lockThresholdPx = 80f)
        )
        assertEquals(
            VoiceDragAction.LOCK,
            classifyVoiceDrag(dragX = -85f, dragY = -120f, cancelThresholdPx = 100f, lockThresholdPx = 80f)
        )
    }

    @Test
    fun holdLockPauseResumeAccumulatesTranscriptAcrossSegments() {
        var state = VoiceDictationState()
        state = VoiceDictationReducer.startHolding(state)
        assertEquals(VoiceMode.HOLDING, state.mode)

        state = VoiceDictationReducer.onPartialResult(state, "run the unit tests")
        assertEquals("run the unit tests", state.transcript)

        state = VoiceDictationReducer.lock(state)
        assertEquals(VoiceMode.LOCKED_RECORDING, state.mode)

        // Pausing commits the active partial segment so resuming appends cleanly.
        state = VoiceDictationReducer.pause(state)
        assertEquals(VoiceMode.LOCKED_PAUSED, state.mode)
        assertEquals("run the unit tests", state.transcript)
        assertEquals("", state.partialText)

        state = VoiceDictationReducer.resume(state)
        assertEquals(VoiceMode.LOCKED_RECORDING, state.mode)

        state = VoiceDictationReducer.onPartialResult(state, "and fix any failures")
        assertEquals("run the unit tests and fix any failures", state.transcript)

        // Auto-stop from recognizer commits and moves cleanly to LOCKED_PAUSED without losing text.
        state = VoiceDictationReducer.onFinalResult(state, "and fix any failures")
        assertEquals(VoiceMode.LOCKED_PAUSED, state.mode)
        assertEquals("run the unit tests and fix any failures", state.transcript)

        val (textToSend, next) = VoiceDictationReducer.consumeForSend(state)
        assertEquals("run the unit tests and fix any failures", textToSend)
        assertEquals(VoiceMode.IDLE, next.mode)
        assertEquals("", next.transcript)
    }

    @Test
    fun recognizerErrorWhileLockedPreservesCapturedTranscript() {
        var state = VoiceDictationReducer.lock(VoiceDictationReducer.startHolding(VoiceDictationState()))
        state = VoiceDictationReducer.onPartialResult(state, "check the logs")

        state = VoiceDictationReducer.onRecognizerError(state, VoiceError.NO_SPEECH)
        assertEquals(VoiceMode.LOCKED_PAUSED, state.mode)
        assertEquals("check the logs", state.transcript)

        // With no speech yet while holding, error returns cleanly to IDLE with error flag.
        val emptyHolding = VoiceDictationReducer.startHolding(VoiceDictationState())
        val failed = VoiceDictationReducer.onRecognizerError(emptyHolding, VoiceError.UNAVAILABLE)
        assertEquals(VoiceMode.IDLE, failed.mode)
        assertEquals(VoiceError.UNAVAILABLE, failed.error)
    }

    @Test
    fun cancelClearsStateAndConsumeBlankReturnsNull() {
        var state = VoiceDictationReducer.startHolding(VoiceDictationState())
        state = VoiceDictationReducer.onPartialResult(state, "discard me")
        state = VoiceDictationReducer.cancel()
        assertEquals(VoiceMode.IDLE, state.mode)
        assertEquals("", state.transcript)

        val (blank, after) = VoiceDictationReducer.consumeForSend(VoiceDictationState(mode = VoiceMode.LOCKED_PAUSED))
        assertNull(blank)
        assertEquals(VoiceMode.IDLE, after.mode)
    }

    @Test
    fun amplitudesNormalizeAndStayBoundedAndDurationFormatsCleanly() {
        var state = VoiceDictationReducer.startHolding(VoiceDictationState())
        repeat(50) { i ->
            state = VoiceDictationReducer.onAmplitude(state, rmsDb = (i % 12).toFloat() - 2f)
        }
        assertEquals(MAX_WAVEFORM_BARS, state.amplitudes.size)
        assertTrue(state.amplitudes.all { it in 0.08f..1f })

        state = VoiceDictationReducer.onTick(state, 1_500L)
        assertEquals(1_500L, state.elapsedMs)
        // Paused state ignores ticks.
        val paused = VoiceDictationReducer.onTick(VoiceDictationReducer.pause(VoiceDictationReducer.lock(state)), 2_000L)
        assertEquals(1_500L, paused.elapsedMs)

        assertEquals("0:00", formatVoiceDuration(0L))
        assertEquals("0:02", formatVoiceDuration(2_300L))
        assertEquals("1:05", formatVoiceDuration(65_000L))
    }

    @Test
    fun composerActionMorphsBetweenMicAndSendBasedOnDraft() {
        assertEquals(ComposerAction.MIC, composerActionFor(draft = ""))
        assertEquals(ComposerAction.MIC, composerActionFor(draft = "   "))
        assertEquals(ComposerAction.SEND, composerActionFor(draft = "hi"))
    }

    @Test
    fun detectedLanguageTracksLiveSpeechAndClearsOnRestartOrCancel() {
        var state = VoiceDictationReducer.startHolding(VoiceDictationState())
        assertNull(state.detectedLanguage)

        state = VoiceDictationReducer.onLanguageDetected(state, "es_US")
        assertEquals("es-US", state.detectedLanguage)

        state = VoiceDictationReducer.lock(state)
        assertEquals("es-US", state.detectedLanguage)

        // Ignored once paused or idle.
        val paused = VoiceDictationReducer.pause(state)
        assertEquals("es-US", VoiceDictationReducer.onLanguageDetected(paused, "fr-FR").detectedLanguage)

        // Cleared on cancel and new recording.
        assertNull(VoiceDictationReducer.cancel().detectedLanguage)
        assertNull(VoiceDictationReducer.startHolding(state).detectedLanguage)
    }
}
