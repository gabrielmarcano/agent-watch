package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.ui.logic.ListNotice
import com.gabriel.agentwatch.update.UpdatePhase

/**
 * Grace period after returning to foreground before surfacing a transient "Connecting…" notice.
 * Fast SSE reconnects complete silently without flashing a banner or shifting the list.
 */
const val RECONNECT_GRACE_MS = 1_500L

/**
 * Returns the notice to display given [raw] and how long [ListNotice.CONNECTING] has been active.
 * Real offline states ([ListNotice.RELAY_UNREACHABLE], [ListNotice.MAC_OFFLINE],
 * [ListNotice.HERDR_STOPPED]) surface immediately; transient reconnects wait [graceMs].
 */
fun effectiveListNotice(
    raw: ListNotice?,
    connectingElapsedMs: Long,
    graceMs: Long = RECONNECT_GRACE_MS
): ListNotice? = when (raw) {
    null -> null
    ListNotice.CONNECTING -> if (connectingElapsedMs >= graceMs) raw else null
    else -> raw
}

/**
 * Display state of the "Check for updates" row in Settings. Keeping the row mounted during
 * [UpdatePhase.CHECKING] prevents the layout below it from jumping while a check is in flight.
 */
enum class UpdateCheckRowState {
    HIDDEN,
    IDLE,
    CHECKING,
    UP_TO_DATE
}

fun updateCheckRowState(phase: UpdatePhase): UpdateCheckRowState = when (phase) {
    UpdatePhase.IDLE -> UpdateCheckRowState.IDLE
    UpdatePhase.CHECKING -> UpdateCheckRowState.CHECKING
    UpdatePhase.UP_TO_DATE -> UpdateCheckRowState.UP_TO_DATE
    UpdatePhase.AVAILABLE,
    UpdatePhase.DOWNLOADING,
    UpdatePhase.READY,
    UpdatePhase.NEEDS_PERMISSION,
    UpdatePhase.FAILED -> UpdateCheckRowState.HIDDEN
}
