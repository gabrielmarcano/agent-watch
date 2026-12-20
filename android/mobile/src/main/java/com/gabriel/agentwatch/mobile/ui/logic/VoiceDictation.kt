package com.gabriel.agentwatch.mobile.ui.logic

import kotlin.math.abs

const val MAX_WAVEFORM_BARS = 36

enum class ComposerAction { MIC, SEND }

enum class VoiceDragAction { NONE, CANCEL, LOCK }

enum class VoiceMode { IDLE, HOLDING, LOCKED_RECORDING, LOCKED_PAUSED }

enum class VoiceError { PERMISSION_DENIED, UNAVAILABLE, NO_SPEECH, RECOGNIZER_ERROR }

data class VoiceDictationState(
    val mode: VoiceMode = VoiceMode.IDLE,
    val committedSegments: List<String> = emptyList(),
    val partialText: String = "",
    val elapsedMs: Long = 0L,
    val amplitudes: List<Float> = emptyList(),
    val error: VoiceError? = null,
    val detectedLanguage: String? = null
) {
    val transcript: String
        get() = (committedSegments + partialText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
}

fun composerActionFor(draft: CharSequence): ComposerAction =
    if (draft.isBlank()) ComposerAction.MIC else ComposerAction.SEND

fun classifyVoiceDrag(
    dragX: Float,
    dragY: Float,
    cancelThresholdPx: Float,
    lockThresholdPx: Float
): VoiceDragAction {
    val horizontalDominant = abs(dragX) >= abs(dragY)
    return when {
        dragX <= -cancelThresholdPx && horizontalDominant -> VoiceDragAction.CANCEL
        dragY <= -lockThresholdPx && !horizontalDominant -> VoiceDragAction.LOCK
        else -> VoiceDragAction.NONE
    }
}

fun formatVoiceDuration(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs.coerceAtLeast(0L) / 1000L).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

object VoiceDictationReducer {
    fun startHolding(current: VoiceDictationState): VoiceDictationState =
        VoiceDictationState(mode = VoiceMode.HOLDING)

    fun lock(current: VoiceDictationState): VoiceDictationState =
        if (current.mode == VoiceMode.HOLDING || current.mode == VoiceMode.IDLE) {
            current.copy(mode = VoiceMode.LOCKED_RECORDING, error = null)
        } else {
            current
        }

    fun pause(current: VoiceDictationState): VoiceDictationState {
        if (current.mode != VoiceMode.LOCKED_RECORDING) return current
        val nextSegments = appendSegment(current.committedSegments, current.partialText)
        return current.copy(
            mode = VoiceMode.LOCKED_PAUSED,
            committedSegments = nextSegments,
            partialText = ""
        )
    }

    fun resume(current: VoiceDictationState): VoiceDictationState {
        if (current.mode != VoiceMode.LOCKED_PAUSED) return current
        return current.copy(mode = VoiceMode.LOCKED_RECORDING, error = null)
    }

    fun onPartialResult(current: VoiceDictationState, text: String): VoiceDictationState {
        if (current.mode != VoiceMode.HOLDING && current.mode != VoiceMode.LOCKED_RECORDING) {
            return current
        }
        return current.copy(partialText = text.trim())
    }

    fun onFinalResult(current: VoiceDictationState, text: String): VoiceDictationState {
        val nextSegments = appendSegment(current.committedSegments, text.ifBlank { current.partialText })
        val nextMode = when (current.mode) {
            VoiceMode.LOCKED_RECORDING -> VoiceMode.LOCKED_PAUSED
            else -> current.mode
        }
        return current.copy(
            mode = nextMode,
            committedSegments = nextSegments,
            partialText = ""
        )
    }

    fun onAmplitude(current: VoiceDictationState, rmsDb: Float): VoiceDictationState {
        if (current.mode != VoiceMode.HOLDING && current.mode != VoiceMode.LOCKED_RECORDING) {
            return current
        }
        val normalized = ((rmsDb + 2f) / 12f).coerceIn(0.08f, 1f)
        val updated = (current.amplitudes + normalized).takeLast(MAX_WAVEFORM_BARS)
        return current.copy(amplitudes = updated)
    }

    fun onTick(current: VoiceDictationState, deltaMs: Long): VoiceDictationState {
        if (current.mode != VoiceMode.HOLDING && current.mode != VoiceMode.LOCKED_RECORDING) {
            return current
        }
        return current.copy(elapsedMs = current.elapsedMs + deltaMs.coerceAtLeast(0L))
    }

    fun onLanguageDetected(current: VoiceDictationState, languageTag: String): VoiceDictationState {
        if (current.mode != VoiceMode.HOLDING && current.mode != VoiceMode.LOCKED_RECORDING) {
            return current
        }
        val normalized = normalizeLanguageTag(languageTag) ?: return current
        return current.copy(detectedLanguage = normalized)
    }

    fun onRecognizerError(current: VoiceDictationState, error: VoiceError): VoiceDictationState {
        if (current.mode == VoiceMode.LOCKED_RECORDING) {
            val nextSegments = appendSegment(current.committedSegments, current.partialText)
            if (nextSegments.isNotEmpty() || error == VoiceError.NO_SPEECH) {
                return current.copy(
                    mode = VoiceMode.LOCKED_PAUSED,
                    committedSegments = nextSegments,
                    partialText = "",
                    error = null
                )
            }
        }
        return VoiceDictationState(mode = VoiceMode.IDLE, error = error)
    }

    fun cancel(): VoiceDictationState = VoiceDictationState(mode = VoiceMode.IDLE)

    fun consumeForSend(current: VoiceDictationState): Pair<String?, VoiceDictationState> {
        val text = current.transcript.takeIf { it.isNotBlank() }
        return text to VoiceDictationState(mode = VoiceMode.IDLE)
    }

    private fun appendSegment(existing: List<String>, segment: String): List<String> {
        val clean = segment.trim()
        return if (clean.isEmpty()) existing else existing + clean
    }
}
