package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.mobile.ui.InMemoryChatStateStorage
import com.gabriel.agentwatch.mobile.ui.MobileChatState
import com.gabriel.agentwatch.mobile.ui.OutboxStatus
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.PendingPrompt
import com.gabriel.agentwatch.network.Connection
import com.gabriel.agentwatch.network.RelayError
import com.gabriel.agentwatch.network.UiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class OutboxDeliveryTest {

    private val key = AgentKey("mac", "w1:p1")

    private fun liveState(
        status: String = "idle",
        seq: Long = 5L,
        prompt: PendingPrompt? = null,
        hostOnline: Boolean = true,
        includeAgent: Boolean = true
    ): UiState = UiState(
        connection = Connection.Live,
        stale = false,
        hostOnline = hostOnline,
        herdrOnline = true,
        hosts = listOf(HostInfo(id = "mac", name = "Mac", online = hostOnline, herdr_online = true)),
        agents = if (includeAgent) {
            listOf(
                AgentState(
                    host = "mac",
                    pane_id = "w1:p1",
                    agent = "claude",
                    label = "Agent Watch",
                    status = status,
                    state_change_seq = seq,
                    prompt = prompt
                )
            )
        } else {
            emptyList()
        }
    )

    @Test
    fun shouldQueueForRetryOnlyOnDefinitiveTransportFailures() {
        assertTrue(shouldQueueForRetry(UnknownHostException("offline")))
        assertTrue(shouldQueueForRetry(IOException("network down")))
        assertTrue(shouldQueueForRetry(RelayError("proxy", "Bad gateway", 502)))
        assertTrue(shouldQueueForRetry(RelayError("proxy", "Unavailable", 503)))

        // Never auto-retry ambiguous timeouts or state rejections.
        assertFalse(shouldQueueForRetry(SocketTimeoutException("read timed out")))
        assertFalse(shouldQueueForRetry(RelayError("timeout", "No answer", 504)))
        assertFalse(shouldQueueForRetry(RelayError("stale_state", "seq mismatch", 409)))
        assertFalse(shouldQueueForRetry(RelayError("agent_blocked", "blocked", 409)))
        assertFalse(shouldQueueForRetry(RelayError("host_offline", "offline", 503)))
        assertFalse(shouldQueueForRetry(RelayError("herdr_offline", "herdr stopped", 503)))
        assertFalse(shouldQueueForRetry(RelayError("unauthorized", "revoked", 401)))
    }

    @Test
    fun optimisticSendTransitionsSendingToSentAndEmitsSentEvent() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val chatState = MobileChatState(InMemoryChatStateStorage())
            val gate = CompletableDeferred<Result<Unit>>()
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, _, _ -> gate.await() },
                scope = scope
            )
            val events = mutableListOf<OutboxEvent>()
            val collector = scope.launch { dispatcher.events.collect { events += it } }

            dispatcher.onRelayState(liveState(seq = 10L))
            val msg = dispatcher.send(key, "run tests", expectedSeq = 10L)

            // Immediately visible in outbox with SENDING status (clock icon) before network finishes.
            assertEquals(OutboxStatus.SENDING, chatState.state.value.outbox[key.token]?.single()?.status)
            assertTrue(events.isEmpty())

            gate.complete(Result.success(Unit))

            assertEquals(OutboxStatus.SENT, chatState.state.value.outbox[key.token]?.single()?.status)
            assertEquals(listOf(OutboxEvent.Sent(key, msg.id)), events)
            collector.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun offlineSendQueuesAndFlushesAutomaticallyWhenRelayReconnects() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val chatState = MobileChatState(InMemoryChatStateStorage())
            val sentCalls = mutableListOf<Pair<String, Long>>()
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, text, seq ->
                    sentCalls += text to seq
                    Result.success(Unit)
                },
                scope = scope
            )
            val events = mutableListOf<OutboxEvent>()
            val collector = scope.launch { dispatcher.events.collect { events += it } }

            // Start offline (stale = true, Connection.Offline).
            dispatcher.onRelayState(UiState(connection = Connection.Offline("No network"), stale = true))
            val msg = dispatcher.send(key, "ship it", expectedSeq = 4L)

            assertEquals(OutboxStatus.QUEUED, chatState.state.value.outbox[key.token]?.single()?.status)
            assertTrue(sentCalls.isEmpty())

            // Wi-Fi turns back on and relay delivers live snapshot with fresh seq = 7.
            dispatcher.onRelayState(liveState(seq = 7L))

            assertEquals(listOf("ship it" to 7L), sentCalls)
            assertEquals(OutboxStatus.SENT, chatState.state.value.outbox[key.token]?.single()?.status)
            assertEquals(listOf(OutboxEvent.Sent(key, msg.id)), events)
            collector.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun transportIoExceptionMidFlightFallsBackToQueuedAndSendsOnNetworkReturn() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val chatState = MobileChatState(InMemoryChatStateStorage())
            var attempts = 0
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, _, _ ->
                    attempts++
                    if (attempts == 1) Result.failure(UnknownHostException("wifi off"))
                    else Result.success(Unit)
                },
                scope = scope
            )

            dispatcher.onRelayState(liveState(seq = 3L))
            dispatcher.send(key, "hello", expectedSeq = 3L)

            // First call hit IOException before SSE noticed -> queued cleanly (clock icon, no error).
            val afterFirst = chatState.state.value.outbox[key.token]?.single()!!
            assertEquals(OutboxStatus.QUEUED, afterFirst.status)
            assertEquals(null, afterFirst.error)

            // Connectivity returns -> onNetworkAvailable flushes it immediately.
            dispatcher.onNetworkAvailable()

            assertEquals(2, attempts)
            assertEquals(OutboxStatus.SENT, chatState.state.value.outbox[key.token]?.single()?.status)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun reconnectFailsQueuedMessageSafelyWhenAgentBlockedOrExpired() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var now = 1_000_000L
            val chatState = MobileChatState(InMemoryChatStateStorage())
            var sentCount = 0
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, _, _ ->
                    sentCount++
                    Result.success(Unit)
                },
                scope = scope,
                clock = { now }
            )

            // Queued while offline, then agent is blocked when connection returns -> never auto-send.
            dispatcher.onRelayState(UiState(connection = Connection.Offline("offline"), stale = true))
            val blockedMsg = dispatcher.send(key, "do work", expectedSeq = 1L)
            dispatcher.onRelayState(liveState(status = "blocked", prompt = PendingPrompt(fingerprint = "fp1")))

            assertEquals(0, sentCount)
            val failedBlocked = chatState.state.value.outbox[key.token]?.first { it.id == blockedMsg.id }!!
            assertEquals(OutboxStatus.FAILED, failedBlocked.status)
            assertEquals("Answer the question first", failedBlocked.error)
            dispatcher.discard(key, blockedMsg.id)

            // Queued message older than 5 min -> fails on reconnect instead of surprising the agent.
            dispatcher.onRelayState(UiState(connection = Connection.Offline("offline"), stale = true))
            val staleMsg = dispatcher.send(key, "old prompt", expectedSeq = 1L)
            now += MAX_AUTO_RETRY_AGE_MS + 1_000L
            dispatcher.onRelayState(liveState(status = "idle", seq = 2L))

            assertEquals(0, sentCount)
            val failedStale = chatState.state.value.outbox[key.token]?.first { it.id == staleMsg.id }!!
            assertEquals(OutboxStatus.FAILED, failedStale.status)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun backToBackMessagesSendSequentiallyWithoutRacing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val chatState = MobileChatState(InMemoryChatStateStorage())
            val firstGate = CompletableDeferred<Result<Unit>>()
            val order = mutableListOf<String>()
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, text, _ ->
                    order += text
                    if (text == "first") firstGate.await() else Result.success(Unit)
                },
                scope = scope
            )

            dispatcher.onRelayState(liveState(seq = 1L))
            val m1 = dispatcher.send(key, "first", expectedSeq = 1L)
            val m2 = dispatcher.send(key, "second", expectedSeq = 1L)

            val msgs = chatState.state.value.outbox[key.token].orEmpty()
            assertEquals(OutboxStatus.SENDING, msgs.first { it.id == m1.id }.status)
            assertEquals(OutboxStatus.QUEUED, msgs.first { it.id == m2.id }.status)
            assertEquals(listOf("first"), order)

            // Completing first immediately flushes second in order.
            firstGate.complete(Result.success(Unit))

            assertEquals(listOf("first", "second"), order)
            val after = chatState.state.value.outbox[key.token].orEmpty()
            assertTrue(after.all { it.status == OutboxStatus.SENT })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun failedMessageCanBeRetriedManuallyOrDiscarded() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val chatState = MobileChatState(InMemoryChatStateStorage())
            var fail = true
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, _, _ ->
                    if (fail) Result.failure(RelayError("agent_busy", "busy", 409))
                    else Result.success(Unit)
                },
                scope = scope
            )

            dispatcher.onRelayState(liveState(seq = 1L))
            val msg = dispatcher.send(key, "retry me", expectedSeq = 1L)
            assertEquals(OutboxStatus.FAILED, chatState.state.value.outbox[key.token]?.single()?.status)

            fail = false
            dispatcher.retry(key, msg.id, expectedSeq = 2L)
            assertEquals(OutboxStatus.SENT, chatState.state.value.outbox[key.token]?.single()?.status)

            dispatcher.discard(key, msg.id)
            assertTrue(chatState.state.value.outbox[key.token].isNullOrEmpty())
        } finally {
            scope.cancel()
        }
    }
}
