package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.ui.logic.ListNotice
import com.gabriel.agentwatch.update.UpdatePhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileUiStabilityTest {

    @Test
    fun connectingNoticeIsSuppressedDuringGracePeriod() {
        assertNull(effectiveListNotice(ListNotice.CONNECTING, connectingElapsedMs = 0L))
        assertNull(effectiveListNotice(ListNotice.CONNECTING, connectingElapsedMs = 750L))
        assertNull(effectiveListNotice(ListNotice.CONNECTING, connectingElapsedMs = 1_499L))
        assertEquals(
            ListNotice.CONNECTING,
            effectiveListNotice(ListNotice.CONNECTING, connectingElapsedMs = 1_500L)
        )
        assertEquals(
            ListNotice.CONNECTING,
            effectiveListNotice(ListNotice.CONNECTING, connectingElapsedMs = 2_500L)
        )
    }

    @Test
    fun nonConnectingNoticesAppearImmediatelyWithoutGraceDelay() {
        assertNull(effectiveListNotice(null, connectingElapsedMs = 0L))
        assertEquals(
            ListNotice.RELAY_UNREACHABLE,
            effectiveListNotice(ListNotice.RELAY_UNREACHABLE, connectingElapsedMs = 0L)
        )
        assertEquals(
            ListNotice.MAC_OFFLINE,
            effectiveListNotice(ListNotice.MAC_OFFLINE, connectingElapsedMs = 0L)
        )
        assertEquals(
            ListNotice.HERDR_STOPPED,
            effectiveListNotice(ListNotice.HERDR_STOPPED, connectingElapsedMs = 0L)
        )
    }

    @Test
    fun updateCheckRowStaysVisibleDuringCheckingAndHidesWhenUpdateCardTakesOver() {
        assertEquals(UpdateCheckRowState.IDLE, updateCheckRowState(UpdatePhase.IDLE))
        assertEquals(UpdateCheckRowState.CHECKING, updateCheckRowState(UpdatePhase.CHECKING))
        assertEquals(UpdateCheckRowState.UP_TO_DATE, updateCheckRowState(UpdatePhase.UP_TO_DATE))

        assertEquals(UpdateCheckRowState.HIDDEN, updateCheckRowState(UpdatePhase.AVAILABLE))
        assertEquals(UpdateCheckRowState.HIDDEN, updateCheckRowState(UpdatePhase.DOWNLOADING))
        assertEquals(UpdateCheckRowState.HIDDEN, updateCheckRowState(UpdatePhase.READY))
        assertEquals(UpdateCheckRowState.HIDDEN, updateCheckRowState(UpdatePhase.NEEDS_PERMISSION))
        assertEquals(UpdateCheckRowState.HIDDEN, updateCheckRowState(UpdatePhase.FAILED))
    }

    @Test
    fun listDimmingIsSuppressedWhileTransientNoticeIsInGracePeriod() {
        assertFalse(effectiveListDimmed(rawDimmed = true, visibleNotice = null))
        assertFalse(effectiveListDimmed(rawDimmed = false, visibleNotice = ListNotice.CONNECTING))
        assertTrue(effectiveListDimmed(rawDimmed = true, visibleNotice = ListNotice.CONNECTING))
        assertTrue(effectiveListDimmed(rawDimmed = true, visibleNotice = ListNotice.MAC_OFFLINE))
    }

    @Test
    fun agentsMissingPreviewSelectsOnlyAgentsWithoutHistoryOrWithNewerSeq() {
        val a1 = AgentState(pane_id = "p1", agent = "claude", label = "One", status = "idle", state_change_seq = 10, host = "mac")
        val a2 = AgentState(pane_id = "p2", agent = "claude", label = "Two", status = "idle", state_change_seq = 5, host = "mac")
        val a3 = AgentState(pane_id = "p3", agent = "claude", label = "Three", status = "done", state_change_seq = 8, host = "mac")

        val hasHistory: (AgentKey) -> Boolean = { it == AgentKey("mac", "p1") }
        val attempted = mapOf(
            AgentKey("mac", "p2") to 5L, // already checked at seq 5
            AgentKey("mac", "p3") to 7L  // seq advanced to 8 -> should re-check
        )

        val missing = agentsMissingPreview(listOf(a1, a2, a3), hasHistory, attempted)
        assertEquals(listOf(a3), missing)
    }
}
