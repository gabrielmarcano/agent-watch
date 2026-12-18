package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.model.AgentStep
import com.gabriel.agentwatch.model.PendingPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTailTest {

    @Test
    fun liveTailPrefersPromptOverWorkingAndFallsBackToNone() {
        val prompt = PendingPrompt(kind = "permission", title = "Trust folder?", fingerprint = "fp-1")

        assertEquals(LiveTail.Prompt(prompt), liveTailFor(prompt = prompt, working = true, waitingOnBackground = true))
        assertEquals(LiveTail.Working(waitingOnBackground = false), liveTailFor(prompt = null, working = true, waitingOnBackground = false))
        assertEquals(LiveTail.Working(waitingOnBackground = true), liveTailFor(prompt = null, working = true, waitingOnBackground = true))
        assertEquals(LiveTail.None, liveTailFor(prompt = null, working = false, waitingOnBackground = false))
    }

    @Test
    fun contentKeyIsStableForSamePromptAndWorkingAndChangesAcrossSteps() {
        val step1 = LiveTail.Prompt(PendingPrompt(kind = "question", title = "Step 1", fingerprint = "fp-step-1"))
        val step1Again = LiveTail.Prompt(PendingPrompt(kind = "question", title = "Step 1", fingerprint = "fp-step-1"))
        val step2 = LiveTail.Prompt(PendingPrompt(kind = "question", title = "Step 2", fingerprint = "fp-step-2"))

        assertEquals(step1.contentKey, step1Again.contentKey)
        assertNotEquals(step1.contentKey, step2.contentKey)
        assertEquals(
            LiveTail.Working(waitingOnBackground = false).contentKey,
            LiveTail.Working(waitingOnBackground = true).contentKey
        )
        assertNotEquals(LiveTail.None.contentKey, LiveTail.Working(false).contentKey)
    }

    @Test
    fun workingTailCarriesStepsWithStableContentKeyAndProgressCount() {
        val steps1 = listOf(
            AgentStep("Search subtitles", "in_progress"),
            AgentStep("Verify sync", "pending")
        )
        val steps2 = listOf(
            AgentStep("Search subtitles", "done"),
            AgentStep("Verify sync", "in_progress"),
            AgentStep("Skip legacy", "skipped"),
            AgentStep("Burn video", "pending")
        )

        val tail1 = liveTailFor(prompt = null, working = true, steps = steps1)
        val tail2 = liveTailFor(prompt = null, working = true, steps = steps2)
        assertEquals(LiveTail.Working(false, steps1), tail1)
        assertEquals(tail1.contentKey, tail2.contentKey)
        assertEquals(0 to 2, taskPlanProgress(steps1))
        assertEquals(2 to 4, taskPlanProgress(steps2))
    }

    @Test
    fun genieDismissTransformStartsAtIdentityPinchesMidwayAndDissolvesAtEnd() {
        val start = genieDismissTransform(0f)
        assertEquals(1f, start.scaleX, 0.0001f)
        assertEquals(1f, start.scaleY, 0.0001f)
        assertEquals(0f, start.rotationX, 0.0001f)
        assertEquals(0f, start.rotationY, 0.0001f)
        assertEquals(0f, start.rotationZ, 0.0001f)
        assertEquals(0f, start.translationFraction, 0.0001f)
        assertEquals(1f, start.alpha, 0.0001f)

        val early = genieDismissTransform(0.25f)
        assertEquals(1f, early.alpha, 0.0001f) // stays crisp during the initial pinch
        assertTrue(early.scaleX < 1f)
        assertTrue(early.scaleY < 1f)

        val mid = genieDismissTransform(0.5f)
        assertTrue(mid.scaleX in 0.4f..0.85f)
        assertTrue(mid.scaleY in 0.4f..0.85f)
        assertTrue(mid.alpha in 0.5f..0.95f)
        assertTrue(mid.rotationX < 0f)
        assertTrue(mid.rotationZ > 0f)

        val end = genieDismissTransform(1f)
        assertEquals(0f, end.alpha, 0.0001f)
        assertTrue(end.scaleX <= 0.25f)
        assertTrue(end.scaleY <= 0.2f)
        assertEquals(1f, end.translationFraction, 0.0001f)
    }

    @Test
    fun genieDismissTransformClampsOutOfRangeProgress() {
        assertEquals(genieDismissTransform(0f), genieDismissTransform(-0.5f))
        assertEquals(genieDismissTransform(1f), genieDismissTransform(1.5f))
    }
}
