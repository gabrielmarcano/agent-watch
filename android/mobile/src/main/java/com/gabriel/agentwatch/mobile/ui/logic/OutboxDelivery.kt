package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.approval.commandErrorFeedback
import com.gabriel.agentwatch.mobile.ui.MobileChatState
import com.gabriel.agentwatch.mobile.ui.OutboxStatus
import com.gabriel.agentwatch.mobile.ui.PendingMessage
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.findAgent
import com.gabriel.agentwatch.model.hostIsOnline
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
    suspend fun sendPrompt(agent: AgentKey, text: String, expectedSeq: Long): Result<Unit>
}

/** Default production transport backed by [RelayRepository]. */
object RelayPromptTransport : PromptTransport {
    override suspend fun sendPrompt(agent: AgentKey, text: String, expectedSeq: Long): Result<Unit> =
        RelayRepository.prompt(agent, text, expectedSeq)
}

/** One-shot delivery outcome events for audio and tactile confirmation. */
sealed interface OutboxEvent {
    data class Sent(val agent: AgentKey, val messageId: String) : OutboxEvent
    data class Failed(val agent: AgentKey, val messageId: String, val error: String) : OutboxEvent
}

/**
 * Returns true only when [error] proves the prompt never reached the bridge (offline phone, DNS
 * failure, connection drop, or reverse-proxy 502/503). Timeouts, 409 state mismatches, blocked
 * prompts, and host-offline errors never auto-retry: timeouts may already have acted on the host,
 * and state errors need user visibility.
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
 * Owns optimistic message creation, sequential per-agent delivery, and automatic reconnect flush.
 *
 * Sending never blocks the composer: a bubble is inserted immediately as `SENDING` (or `QUEUED`
 * while offline / while an earlier message to the same agent is in flight). Once the relay confirms
 * delivery, the message flips to `SENT` and emits [OutboxEvent.Sent] so the UI plays the delivery
 * checkmark pop and confirmation tone.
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
     * Optimistically adds [text] to [agent]'s outbox and dispatches immediately when the relay link
     * is live and no earlier message to [agent] is already in flight. Otherwise queues it with a
     * clock icon until the link reconnects or the prior message finishes.
     */
    fun send(
        agent: AgentKey,
        text: String,
        expectedSeq: Long,
        relayOnline: Boolean = latestState.isRelayReady()
    ): PendingMessage {
        val hasInFlight = chatState.state.value.outbox[agent.token]
            .orEmpty()
            .any { it.status == OutboxStatus.SENDING || it.status == OutboxStatus.QUEUED }
        val sendNow = relayOnline && !hasInFlight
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
     * Observes live relay state and automatically flushes offline-queued messages when the SSE
     * stream becomes live again and the target agent is still ready to receive prompts.
     */
    fun onRelayState(state: UiState) {
        latestState = state
        if (!state.isRelayReady()) return
        flushQueued(state)
    }

    /**
     * Called when Android reports network connectivity has returned. If the relay stream still
     * thinks it is live (e.g. a brief Wi-Fi toggle before SSE read timeout fired), flush queued
     * messages right away; otherwise [onRelayState] will flush as soon as the reconnected snapshot
     * arrives.
     */
    fun onNetworkAvailable() {
        val state = latestState
        if (state.isRelayReady()) {
            flushQueued(state)
        }
    }

    private fun flushQueued(state: UiState) {
        val now = clock()
        val outboxSnapshot = chatState.state.value.outbox
        if (outboxSnapshot.isEmpty()) return

        for ((_, messages) in outboxSnapshot) {
            // Keep per-agent ordering: wait if one message for this agent is already in flight.
            if (messages.any { it.status == OutboxStatus.SENDING }) continue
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

            if (!hostIsOnline(state.hosts, state.hostOnline, liveAgent.host)) {
                // Host bridge is offline; keep waiting or fail once online? Keep queued until host
                // comes back online within maxQueuedAgeMs, or let the user see clock icon cleanly.
                continue
            }

            val claimed = chatState.claimOutboxSending(key, next.id) ?: continue
            launchDelivery(key, claimed.id, claimed.text, liveAgent.state_change_seq)
        }
    }

    private fun launchDelivery(agent: AgentKey, messageId: String, text: String, expectedSeq: Long) {
        scope.launch {
            transport.sendPrompt(agent, text, expectedSeq).fold(
                onSuccess = {
                    if (chatState.markOutboxSent(agent, messageId)) {
                        _events.tryEmit(OutboxEvent.Sent(agent, messageId))
                    }
                    // If another message was queued behind this one, try flushing with latest state.
                    val state = latestState
                    if (state.isRelayReady()) flushQueued(state)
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
