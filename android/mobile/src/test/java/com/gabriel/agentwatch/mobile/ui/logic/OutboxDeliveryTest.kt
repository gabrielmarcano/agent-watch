package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.mobile.ui.InMemoryChatStateStorage
import com.gabriel.agentwatch.mobile.ui.MobileChatState
import com.gabriel.agentwatch.mobile.ui.OutboxStatus
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.CommandResponse
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.MessageStatus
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
        includeAgent: Boolean = true,
        messageStatuses: Map<String, MessageStatus> = emptyMap()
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
        },
        messageStatuses = messageStatuses
    )

    @Test
    fun shouldQueueForRetryOnlyOnDefinitiveTransportFailures() {
        assertTrue(shouldQueueForRetry(UnknownHostException("offline")))
        assertTrue(shouldQueueForRetry(IOException("network down")))
        assertTrue(shouldQueueForRetry(RelayError("proxy", "Bad gateway", 502)))
        assertTrue(shouldQueueForRetry(RelayError("proxy", "Unavailable", 503)))

        // Never auto-retry ambiguous timeouts or relay-reported state/host rejections.
        assertFalse(shouldQueueForRetry(SocketTimeoutException("read timed out")))
        assertFalse(shouldQueueForRetry(RelayError("timeout", "No answer", 504)))
        assertFalse(shouldQueueForRetry(RelayError("stale_state", "seq mismatch", 409)))
        assertFalse(shouldQueueForRetry(RelayError("agent_blocked", "blocked", 409)))
        assertFalse(shouldQueueForRetry(RelayError("host_offline", "offline", 503)))
        assertFalse(shouldQueueForRetry(RelayError("herdr_offline", "herdr stopped", 503)))
        assertFalse(shouldQueueForRetry(RelayError("unauthorized", "revoked", 401)))
    }

    @Test
    fun asyncThreeStageDeliveryTransitionsClockToSingleCheckToDoubleCheck() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val chatState = MobileChatState(InMemoryChatStateStorage())
            val gate = CompletableDeferred<Result<CommandResponse>>()
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, _, _, _ -> gate.await() },
                scope = scope
            )
            val events = mutableListOf<OutboxEvent>()
            val collector = scope.launch { dispatcher.events.collect { events += it } }

            dispatcher.onRelayState(liveState(seq = 10L))
            val msg = dispatcher.send(key, "run tests", expectedSeq = 10L)

            // 1. Immediately visible with clock icon (SENDING) before leaving phone.
            assertEquals(OutboxStatus.SENDING, chatState.state.value.outbox[key.token]?.single()?.status)
            assertTrue(events.isEmpty())

            // 2. Relay replies 202 Accepted -> single check (ACCEPTED) + Accepted event (plays sent tone).
            gate.complete(Result.success(CommandResponse(ok = true, message_id = msg.id, status = "accepted")))
            assertEquals(OutboxStatus.ACCEPTED, chatState.state.value.outbox[key.token]?.single()?.status)
            assertEquals(listOf(OutboxEvent.Accepted(key, msg.id)), events)

            // 3. Bridge confirms arrival on agent session -> SSE message_status delivered -> double check!
            dispatcher.onRelayState(
                liveState(
                    seq = 11L,
                    messageStatuses = mapOf(
                        msg.id to MessageStatus(id = msg.id, host = "mac", pane_id = "w1:p1", status = "delivered")
                    )
                )
            )
            assertEquals(OutboxStatus.DELIVERED, chatState.state.value.outbox[key.token]?.single()?.status)
            assertEquals(
                listOf(
                    OutboxEvent.Accepted(key, msg.id),
                    OutboxEvent.Delivered(key, msg.id, directFromLocal = false)
                ),
                events
            )
            collector.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun legacySynchronousRelayTransitionsDirectlyToDeliveredWithSentTone() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val chatState = MobileChatState(InMemoryChatStateStorage())
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, _, _, _ -> Result.success(CommandResponse(ok = true, message_id = null, status = null)) },
                scope = scope
            )
            val events = mutableListOf<OutboxEvent>()
            val collector = scope.launch { dispatcher.events.collect { events += it } }

            dispatcher.onRelayState(liveState(seq = 10L))
            val msg = dispatcher.send(key, "legacy relay", expectedSeq = 10L)

            assertEquals(OutboxStatus.DELIVERED, chatState.state.value.outbox[key.token]?.single()?.status)
            assertEquals(listOf(OutboxEvent.Delivered(key, msg.id, directFromLocal = true)), events)
            collector.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sseFailureAfterRelayAcceptedTransitionsBubbleToFailed() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val chatState = MobileChatState(InMemoryChatStateStorage())
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, _, _, id -> Result.success(CommandResponse(ok = true, message_id = id, status = "accepted")) },
                scope = scope
            )

            dispatcher.onRelayState(liveState(seq = 5L))
            val msg = dispatcher.send(key, "hello", expectedSeq = 5L)
            assertEquals(OutboxStatus.ACCEPTED, chatState.state.value.outbox[key.token]?.single()?.status)

            dispatcher.onRelayState(
                liveState(
                    seq = 6L,
                    messageStatuses = mapOf(
                        msg.id to MessageStatus(
                            id = msg.id,
                            host = "mac",
                            pane_id = "w1:p1",
                            status = "failed",
                            error_code = "agent_blocked",
                            error = "blocked"
                        )
                    )
                )
            )
            val failed = chatState.state.value.outbox[key.token]?.single()!!
            assertEquals(OutboxStatus.FAILED, failed.status)
            assertEquals("Answer the question first", failed.error)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun offlinePhoneQueuesAndFlushesToRelayOnReconnectEvenWhenHostOffline() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val chatState = MobileChatState(InMemoryChatStateStorage())
            val sentCalls = mutableListOf<Triple<String, Long, String>>()
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, text, seq, id ->
                    sentCalls += Triple(text, seq, id)
                    Result.success(CommandResponse(ok = true, message_id = id, status = "accepted"))
                },
                scope = scope
            )

            // Phone is offline -> stays QUEUED (clock).
            dispatcher.onRelayState(UiState(connection = Connection.Offline("No network"), stale = true))
            val msg = dispatcher.send(key, "ship it", expectedSeq = 4L)
            assertEquals(OutboxStatus.QUEUED, chatState.state.value.outbox[key.token]?.single()?.status)
            assertTrue(sentCalls.isEmpty())

            // Phone regains Wi-Fi while Mac host is offline -> phone still sends to relay cloud (single check)!
            dispatcher.onRelayState(liveState(seq = 7L, hostOnline = false))
            assertEquals(listOf(Triple("ship it", 7L, msg.id)), sentCalls)
            assertEquals(OutboxStatus.ACCEPTED, chatState.state.value.outbox[key.token]?.single()?.status)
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
                transport = { _, _, _, id ->
                    attempts++
                    if (attempts == 1) Result.failure(UnknownHostException("wifi off"))
                    else Result.success(CommandResponse(ok = true, message_id = id, status = "accepted"))
                },
                scope = scope
            )

            dispatcher.onRelayState(liveState(seq = 3L))
            dispatcher.send(key, "hello", expectedSeq = 3L)

            val afterFirst = chatState.state.value.outbox[key.token]?.single()!!
            assertEquals(OutboxStatus.QUEUED, afterFirst.status)
            assertEquals(null, afterFirst.error)

            dispatcher.onNetworkAvailable()

            assertEquals(2, attempts)
            assertEquals(OutboxStatus.ACCEPTED, chatState.state.value.outbox[key.token]?.single()?.status)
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
                transport = { _, _, _, id ->
                    sentCount++
                    Result.success(CommandResponse(ok = true, message_id = id, status = "accepted"))
                },
                scope = scope,
                clock = { now }
            )

            dispatcher.onRelayState(UiState(connection = Connection.Offline("offline"), stale = true))
            val blockedMsg = dispatcher.send(key, "do work", expectedSeq = 1L)
            dispatcher.onRelayState(liveState(status = "blocked", prompt = PendingPrompt(fingerprint = "fp1")))

            assertEquals(0, sentCount)
            val failedBlocked = chatState.state.value.outbox[key.token]?.first { it.id == blockedMsg.id }!!
            assertEquals(OutboxStatus.FAILED, failedBlocked.status)
            assertEquals("Answer the question first", failedBlocked.error)
            dispatcher.discard(key, blockedMsg.id)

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
    fun backToBackMessagesWaitUntilPriorMessageDeliversToAgent() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val chatState = MobileChatState(InMemoryChatStateStorage())
            val order = mutableListOf<Pair<String, Long>>()
            val dispatcher = OutboxDispatcher(
                chatState = chatState,
                transport = { _, text, seq, id ->
                    order += text to seq
                    Result.success(CommandResponse(ok = true, message_id = id, status = "accepted"))
                },
                scope = scope
            )

            dispatcher.onRelayState(liveState(seq = 1L))
            val m1 = dispatcher.send(key, "first", expectedSeq = 1L)
            val m2 = dispatcher.send(key, "second", expectedSeq = 1L)

            val msgs = chatState.state.value.outbox[key.token].orEmpty()
            assertEquals(OutboxStatus.ACCEPTED, msgs.first { it.id == m1.id }.status)
            assertEquals(OutboxStatus.QUEUED, msgs.first { it.id == m2.id }.status)
            assertEquals(listOf("first" to 1L), order)

            // Once first delivers and agent seq advances to 2, second dispatches with fresh seq 2!
            dispatcher.onRelayState(
                liveState(
                    seq = 2L,
                    messageStatuses = mapOf(
                        m1.id to MessageStatus(id = m1.id, host = "mac", pane_id = "w1:p1", status = "delivered")
                    )
                )
            )
            assertEquals(listOf("first" to 1L, "second" to 2L), order)
            val after = chatState.state.value.outbox[key.token].orEmpty()
            assertEquals(OutboxStatus.DELIVERED, after.first { it.id == m1.id }.status)
            assertEquals(OutboxStatus.ACCEPTED, after.first { it.id == m2.id }.status)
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
                transport = { _, _, _, id ->
                    if (fail) Result.failure(RelayError("agent_busy", "busy", 409))
                    else Result.success(CommandResponse(ok = true, message_id = id, status = "accepted"))
                },
                scope = scope
            )

            dispatcher.onRelayState(liveState(seq = 1L))
            val msg = dispatcher.send(key, "retry me", expectedSeq = 1L)
            assertEquals(OutboxStatus.FAILED, chatState.state.value.outbox[key.token]?.single()?.status)

            fail = false
            dispatcher.retry(key, msg.id, expectedSeq = 2L)
            assertEquals(OutboxStatus.ACCEPTED, chatState.state.value.outbox[key.token]?.single()?.status)

            dispatcher.discard(key, msg.id)
            assertTrue(chatState.state.value.outbox[key.token].isNullOrEmpty())
        } finally {
            scope.cancel()
        }
    }
}
