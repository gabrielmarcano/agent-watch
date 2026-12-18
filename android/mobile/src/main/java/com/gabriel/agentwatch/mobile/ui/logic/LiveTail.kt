package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.model.AgentStep
import com.gabriel.agentwatch.model.PendingPrompt

/**
 * The single transient tail slot at the bottom of a conversation, rendered after finished turns
 * and pending outgoing messages. Keeping Prompt and Working in one persistent slot lets Compose
 * sequence their exit/enter transitions without overlapping ghost layers.
 */
sealed interface LiveTail {
    /** Stable transition key so in-place updates (e.g. locking buttons or background count) do not re-trigger animations. */
    val contentKey: String

    data object None : LiveTail {
        override val contentKey: String = "none"
    }

    data class Prompt(val prompt: PendingPrompt) : LiveTail {
        override val contentKey: String = "prompt:${prompt.fingerprint}"
    }

    data class Working(
        val waitingOnBackground: Boolean,
        val steps: List<AgentStep> = emptyList()
    ) : LiveTail {
        override val contentKey: String = "working"
    }
}

/** Derives the active [LiveTail] from the agent's current prompt and working state (prompt wins over working). */
fun liveTailFor(
    prompt: PendingPrompt?,
    working: Boolean,
    waitingOnBackground: Boolean = false,
    steps: List<AgentStep> = emptyList()
): LiveTail = when {
    prompt != null -> LiveTail.Prompt(prompt)
    working -> LiveTail.Working(waitingOnBackground, steps)
    else -> LiveTail.None
}

/** Counts completed (`done` or `skipped`) steps out of the total task plan. */
fun taskPlanProgress(steps: List<AgentStep>): Pair<Int, Int> {
    val completed = steps.count { it.status == "done" || it.status == "skipped" }
    return completed to steps.size
}

/**
 * Pure graphics-layer parameters for the prompt bubble's genie-tuck dismissal at [progress] in `0..1`.
 * Anchored near the agent bubble's upper-left corner (`TransformOrigin(0.06f, 0.08f)`), where the
 * incoming tail and the compact Working/Waiting bubble sit: narrows slightly ahead of vertical
 * compression with a subtle 3D fold and upward-left pull, holding opacity early so the tuck reads
 * clearly before dissolving cleanly.
 */
data class GenieDismissTransform(
    val scaleX: Float,
    val scaleY: Float,
    val rotationX: Float,
    val rotationY: Float,
    val rotationZ: Float,
    val translationFraction: Float,
    val alpha: Float
)

fun genieDismissTransform(progress: Float): GenieDismissTransform {
    val t = progress.coerceIn(0f, 1f)
    val pinchX = (t * 1.15f).coerceIn(0f, 1f)
    val scaleX = 1f - 0.82f * (pinchX * pinchX)
    val scaleY = 1f - 0.85f * (t * (0.35f + 0.65f * t))
    val fade = ((t - 0.25f) / 0.68f).coerceIn(0f, 1f)
    val alpha = 1f - (fade * fade * (3f - 2f * fade)) // smoothstep dissolve after initial pinch
    return GenieDismissTransform(
        scaleX = scaleX,
        scaleY = scaleY,
        rotationX = -15f * t,
        rotationY = -8f * t,
        rotationZ = 4.5f * t,
        translationFraction = t,
        alpha = alpha
    )
}
