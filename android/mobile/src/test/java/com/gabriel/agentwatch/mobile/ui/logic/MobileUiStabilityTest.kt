package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.ui.logic.ListNotice
import com.gabriel.agentwatch.update.UpdatePhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
