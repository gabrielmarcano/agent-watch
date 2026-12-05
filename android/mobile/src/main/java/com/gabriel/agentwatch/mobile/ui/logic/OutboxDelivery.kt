package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.approval.commandErrorFeedback
import com.gabriel.agentwatch.mobile.ui.MobileChatState
import com.gabriel.agentwatch.mobile.ui.OutboxStatus
import com.gabriel.agentwatch.mobile.ui.PendingMessage
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.CommandResponse
import com.gabriel.agentwatch.model.findAgent
import com.gabriel.agentwatch.network.Connection
import com.gabriel.agentwatch.network.RelayError
import com.gabriel.agentwatch.network.RelayRepository
import com.gabriel.agentwatch.network.UiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.SocketTimeoutException

/** Max time an offline-queued message auto-sends on reconnect before requiring manual retry. */
const val MAX_AUTO_RETRY_AGE_MS: Long = 5 * 60 * 1000L

/** Seam for sending a prompt to the relay, injectable for pure JVM tests. */
fun interface PromptTransport {
    suspend fun sendPrompt(
        agent: AgentKey,
        text: String,
        expectedSeq: Long,
        clientMessageId: String
    ): Result<CommandResponse>
}

/** Default production transport backed by [RelayRepository.promptAsync]. */
object RelayPromptTransport : PromptTransport {
    override suspend fun sendPrompt(
        agent: AgentKey,
        text: String,
        expectedSeq: Long,
        clientMessageId: String
    ): Result<CommandResponse> = RelayRepository.promptAsync(agent, text, expectedSeq, clientMessageId)
}

/** One-shot delivery milestone events for audio and tactile confirmation. */
sealed interface OutboxEvent {
    /** Relay cloud accepted the prompt (`clock -> single check`). Triggers the "message sent" tone. */
    data class Accepted(val agent: AgentKey, val messageId: String) : OutboxEvent

    /**
     * Bridge + herdr-core confirmed the prompt arrived on the agent session (`single -> double check`).
     * [directFromLocal] is true when talking to an older synchronous relay that skipped `accepted`,
     * so the client still plays the "message sent" tone once.
     */
    data class Delivered(
        val agent: AgentKey,
        val messageId: String,
        val directFromLocal: Boolean = false
    ) : OutboxEvent

    data class Failed(val agent: AgentKey, val messageId: String, val error: String) : OutboxEvent
}

/**
 * Returns true only when [error] proves the prompt never reached the relay (offline phone, DNS
 * failure, connection drop, or reverse-proxy 502/503). Timeouts, 409 state mismatches, blocked
 * prompts, and relay-reported `host_offline` / `herdr_offline` never auto-retry locally.
 */
fun shouldQueueForRetry(error: Throwable): Boolean = when (error) {
    is SocketTimeoutException -> false
    is IOException -> true
    is RelayError -> error.code != "host_offline" &&
        error.code != "herdr_offline" &&
        error.code != "herdr_unavailable" &&
        (error.httpStatus == 502 || error.httpStatus == 503)
    else -> false
}

/**
 * Owns optimistic message creation, three-stage delivery tracking (`clock -> ✓ -> ✓✓`), sequential
 * per-agent dispatch, and automatic reconnect flushing.
 *
 * Delivery semantics:
 * - `SENDING` / `QUEUED` (clock): message is still on the phone (in flight or phone offline).
 * - `ACCEPTED` (single check): message left the phone and was accepted by the relay cloud, but has
 *   not yet arrived on the agent session (e.g. in transit to bridge or host temporarily offline).
 * - `DELIVERED` (double check): host bridge validated safety guards and herdr-core confirmed
 *   arrival on the agent session.
 * - `FAILED`: rejected by relay or bridge; user can retry or discard.
 */
class OutboxDispatcher(
    private val chatState: MobileChatState,
    private val transport: PromptTransport,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxQueuedAgeMs: Long = MAX_AUTO_RETRY_AGE_MS
) {
    private val _events = MutableSharedFlow<OutboxEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<OutboxEvent> = _events.asSharedFlow()

    @Volatile
    private var latestState: UiState = UiState()

    /**
     * Optimistically inserts [text] with a clock icon and dispatches to the relay immediately when
     * the phone is online and no earlier message to [agent] is still awaiting agent delivery.
     */
    fun send(
        agent: AgentKey,
        text: String,
        expectedSeq: Long,
        relayOnline: Boolean = latestState.isRelayReady()
    ): PendingMessage {
        val hasActivePrior = chatState.state.value.outbox[agent.token]
            .orEmpty()
            .any {
                it.status == OutboxStatus.SENDING ||
                    it.status == OutboxStatus.QUEUED ||
                    it.status == OutboxStatus.ACCEPTED
            }
        val sendNow = relayOnline && !hasActivePrior
        val msg = chatState.addOutbox(
            agent = agent,
            text = text,
            now = clock(),
            status = if (sendNow) OutboxStatus.SENDING else OutboxStatus.QUEUED
        )
        if (sendNow) {
            launchDelivery(agent, msg.id, msg.text, expectedSeq)
        }
        return msg
    }

    /** Manually retries a failed (or queued) outbox message using the agent's current sequence. */
    fun retry(agent: AgentKey, messageId: String, expectedSeq: Long) {
        val claimed = chatState.claimOutboxSending(agent, messageId) ?: return
        launchDelivery(agent, claimed.id, claimed.text, expectedSeq)
    }

    /** Discards a failed or queued message from the conversation. */
    fun discard(agent: AgentKey, messageId: String) {
        chatState.removeOutbox(agent, messageId)
    }

    /**
     * Reconciles relay-tracked [UiState.messageStatuses] (from SSE `message_status` and `snapshot`)
     * into local outbox bubbles, and flushes phone-queued messages once the relay link is live.
     */
    fun onRelayState(state: UiState) {
        latestState = state
        reconcileRelayStatuses(state)
        if (!state.isRelayReady()) return
        flushQueued(state)
    }

    /**
     * Called when Android reports network connectivity returned. Flushes phone-queued messages
     * immediately if the stream still reports live; otherwise [onRelayState] flushes on snapshot.
     */
    fun onNetworkAvailable() {
        val state = latestState
        if (state.isRelayReady()) {
            flushQueued(state)
        }
    }

    private fun reconcileRelayStatuses(state: UiState) {
        val statuses = state.messageStatuses
        if (statuses.isEmpty()) return
        val outboxSnapshot = chatState.state.value.outbox
        if (outboxSnapshot.isEmpty()) return

        for ((_, messages) in outboxSnapshot) {
            for (msg in messages) {
                val remote = statuses[msg.id] ?: continue
                val key = msg.agentKey ?: continue
                when (remote.status) {
                    "accepted" -> {
                        if (chatState.markOutboxAccepted(key, msg.id)) {
                            _events.tryEmit(OutboxEvent.Accepted(key, msg.id))
                        }
                    }
                    "delivered" -> {
                        val wasLocal = msg.status == OutboxStatus.SENDING || msg.status == OutboxStatus.QUEUED
                        if (chatState.markOutboxDelivered(key, msg.id)) {
                            _events.tryEmit(OutboxEvent.Delivered(key, msg.id, directFromLocal = wasLocal))
                        }
                    }
                    "failed" -> {
                        val err = RelayError(
                            code = remote.error_code.orEmpty().ifBlank { "internal" },
                            message = remote.error.orEmpty(),
                            httpStatus = 0
                        )
                        val feedback = commandErrorFeedback(err).message
                        if (chatState.markOutboxFailed(key, msg.id, feedback)) {
                            _events.tryEmit(OutboxEvent.Failed(key, msg.id, feedback))
                        }
                    }
                }
            }
        }
    }

    private fun flushQueued(state: UiState) {
        val now = clock()
        val outboxSnapshot = chatState.state.value.outbox
        if (outboxSnapshot.isEmpty()) return

        for ((_, messages) in outboxSnapshot) {
            // Keep per-agent ordering: wait while an earlier message is in flight to relay or bridge.
            if (messages.any { it.status == OutboxStatus.SENDING || it.status == OutboxStatus.ACCEPTED }) continue
            val next = messages.firstOrNull { it.status == OutboxStatus.QUEUED } ?: continue
            val key = next.agentKey ?: continue

            if (now - next.sentAt > maxQueuedAgeMs) {
                val msg = "Timed out while offline — tap to retry"
                if (chatState.markOutboxFailed(key, next.id, msg)) {
                    _events.tryEmit(OutboxEvent.Failed(key, next.id, msg))
                }
                continue
            }

            val liveAgent = state.agents.findAgent(key)
            if (liveAgent == null) {
                val msg = "Agent closed"
                if (chatState.markOutboxFailed(key, next.id, msg)) {
                    _events.tryEmit(OutboxEvent.Failed(key, next.id, msg))
                }
                continue
            }

            if (liveAgent.prompt != null || liveAgent.status == "blocked") {
                val msg = "Answer the question first"
                if (chatState.markOutboxFailed(key, next.id, msg)) {
                    _events.tryEmit(OutboxEvent.Failed(key, next.id, msg))
                }
                continue
            }

            // Even if the target host bridge is temporarily offline, the phone sends to the relay
            // cloud so the message moves from clock (on phone) -> single check (accepted by relay)
            // and the relay holds it until the host reconnects.
            val claimed = chatState.claimOutboxSending(key, next.id) ?: continue
            launchDelivery(key, claimed.id, claimed.text, liveAgent.state_change_seq)
        }
    }

    private fun launchDelivery(agent: AgentKey, messageId: String, text: String, expectedSeq: Long) {
        scope.launch {
            transport.sendPrompt(agent, text, expectedSeq, messageId).fold(
                onSuccess = { response ->
                    if (response.status == "accepted") {
                        if (chatState.markOutboxAccepted(agent, messageId)) {
                            _events.tryEmit(OutboxEvent.Accepted(agent, messageId))
                        }
                    } else {
                        // Synchronous / older relay or idempotent already-delivered replay.
                        if (chatState.markOutboxDelivered(agent, messageId)) {
                            _events.tryEmit(OutboxEvent.Delivered(agent, messageId, directFromLocal = true))
                        }
                        val state = latestState
                        if (state.isRelayReady()) flushQueued(state)
                    }
                },
                onFailure = { error ->
                    if (shouldQueueForRetry(error)) {
                        chatState.markOutboxQueued(agent, messageId)
                    } else {
                        val feedback = commandErrorFeedback(error).message
                        if (chatState.markOutboxFailed(agent, messageId, feedback)) {
                            _events.tryEmit(OutboxEvent.Failed(agent, messageId, feedback))
                        }
                    }
                }
            )
        }
    }
}

fun UiState.isRelayReady(): Boolean = !stale && connection == Connection.Live
