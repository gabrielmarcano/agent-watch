package com.gabriel.agentwatch.network

import com.gabriel.agentwatch.approval.commandErrorFeedback
import com.gabriel.agentwatch.data.AgentStore
import com.gabriel.agentwatch.data.mergeHistory
import com.gabriel.agentwatch.model.*
import com.google.gson.Gson
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import java.net.SocketTimeoutException

/** Where the pairing is stored. Android: [com.gabriel.agentwatch.data.Prefs]; tests: in memory. */
interface RelayCredentials {
    val relayUrl: String
    val deviceToken: String?
    fun clearAuth()

    val isPaired: Boolean
        get() = relayUrl.isNotBlank() && !deviceToken.isNullOrBlank()
}

/** Authoritative news about agents, for side effects (notifications, complication, tile). */
sealed interface AgentsUpdate {
    /** The whole list: an SSE snapshot or a merged refresh. */
    data class All(val agents: List<AgentState>) : AgentsUpdate
    /** One agent changed (SSE `agent`, applied). */
    data class Changed(val agent: AgentState) : AgentsUpdate
    /** A pane closed or lost its agent (SSE `agent_removed`). [host]: "" from a relay that predates hosts. */
    data class Removed(val paneId: String, val host: String = "") : AgentsUpdate {
        val key: AgentKey get() = AgentKey(host, paneId)
    }
}

/** Side effects the engine triggers but does not own. Called outside the engine's lock. */
interface RelayEngineHooks {
    /** The agent list changed; see [AgentsUpdate]. */
    fun onAgentsUpdated(update: AgentsUpdate) {}
    /** The SSE stream opened: the relay is reachable and accepts the token (retry pending work here). */
    fun onStreamOpened() {}
    /** The relay rejected the stored token (401); the credentials are already cleared. */
    fun onAuthRevoked() {}
}

/**
 * The relay link without Android: SSE lifecycle and reconnect, the merged agent/history state, and the
 * commands. [RelayRepository] is the process-wide Android façade over one instance.
 *
 * Thread-safety: every mutable field is guarded by [lock]; SSE callbacks arrive on OkHttp threads.
 */
class RelayEngine(
    private val state: MutableStateFlow<UiState>,
    private val credentials: RelayCredentials,
    private val http: RelayHttpClients = RelayHttpClients.shared,
    private val hooks: RelayEngineHooks = object : RelayEngineHooks {},
    private val reconnectDelayMs: (attempt: Int) -> Long = ::defaultReconnectDelayMs,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val log: (String) -> Unit = {}
) {
    private val gson = Gson()
    private val lock = Any()

    private val store = AgentStore()
    private var client: RelayClient? = null
    private var eventSource: EventSource? = null
    private var reconnectJob: Job? = null
    private var scope: CoroutineScope? = null
    private var reconnectAttempt = 0
    private var started = false
    /** Bumped whenever a stream is replaced or stopped; callbacks from older streams are ignored. */
    private var streamGeneration = 0L
    /** Bumped when the pairing changes; results of requests made under an older pairing are dropped. */
    private var pairingEpoch = 0L
    /**
     * Set when a stream dies after [start]: the next `snapshot` re-fetches history, since `history`
     * events sent while the stream was down are never replayed. [start] fetches on its own, so the
     * first snapshot does not.
     */
    private var historyStale = false

    /** A client for the stored pairing, or null when not paired. Rebuilt when the stored URL or token changes. */
    fun getClient(): RelayClient? = synchronized(lock) { clientLocked() }

    private fun clientLocked(): RelayClient? {
        if (!credentials.isPaired) return null
        val url = credentials.relayUrl
        val token = credentials.deviceToken
        val current = client
        if (current != null && current.baseUrl == url && current.token == token) return current
        return RelayClient(url, token, http, onUnauthorized = ::onUnauthorized).also { client = it }
    }

    /**
     * The stored pairing changed (new relay URL or token): closes the stream, drops the client and every
     * agent/history item of the old pairing, and forgets in-flight results. Follow with [start], or call
     * [restart] which does both.
     */
    fun resetClient() = synchronized(lock) {
        stopLocked("Disconnected")
        pairingEpoch++
        client = null
        store.clear()
        state.value = UiState(connection = Connection.Connecting, auth = authWhenStoppedLocked())
    }

    /** PAIRED if a token is stored; otherwise REVOKED stays REVOKED (the UI explains why), else UNPAIRED. */
    private fun authWhenStoppedLocked(): AuthState = when {
        credentials.isPaired -> AuthState.PAIRED
        state.value.auth == AuthState.REVOKED -> AuthState.REVOKED
        else -> AuthState.UNPAIRED
    }

    /**
     * The relay rejected [token] with 401 (any request or the stream). If it is still the stored token,
     * the pairing is revoked: token cleared, stream stopped, no reconnect, agents and history dropped,
     * and [UiState.auth] = [AuthState.REVOKED]. A 401 for an older token (re-paired meanwhile) is ignored.
     */
    fun onUnauthorized(token: String) {
        synchronized(lock) {
            if (token.isBlank() || credentials.deviceToken != token) return
            log("Relay rejected the device token (401): pairing revoked")
            credentials.clearAuth()
            stopLocked("Session expired")
            pairingEpoch++
            client = null
            store.clear()
            state.value = UiState(connection = Connection.Offline("Session expired"), auth = AuthState.REVOKED)
        }
        hooks.onAuthRevoked()
    }

    /** Reconnects from scratch with the stored pairing (call after pairing or re-pairing). */
    fun restart() = synchronized(lock) {
        resetClient()
        start()
    }

    fun start() = synchronized(lock) {
        if (!credentials.isPaired) {
            val auth = authWhenStoppedLocked()
            state.update { it.copy(connection = Connection.Offline("Not paired"), stale = true, auth = auth) }
            return
        }
        if (started) return
        started = true
        historyStale = false
        state.update { it.copy(auth = AuthState.PAIRED) }

        val newScope = CoroutineScope(SupervisorJob() + dispatcher)
        scope = newScope
        connectLocked()
        newScope.launch { refresh() }
        Unit
    }

    fun stop() = synchronized(lock) {
        stopLocked("Disconnected")
    }

    /**
     * Cancels any pending reconnect backoff and dials the SSE stream immediately when the network
     * returns while the engine is running and currently offline. No-op when already live or stopped.
     */
    fun reconnectNow() = synchronized(lock) {
        if (!started || !credentials.isPaired) return
        if (state.value.connection !is Connection.Offline) return
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempt = 0
        connectLocked()
        scope?.launch { refresh() }
        Unit
    }

    private fun stopLocked(reason: String) {
        started = false
        streamGeneration++
        reconnectJob?.cancel()
        reconnectJob = null
        eventSource?.cancel()
        eventSource = null
        scope?.cancel()
        scope = null
        reconnectAttempt = 0
        state.update { it.copy(connection = Connection.Offline(reason), stale = true) }
    }

    private fun connectLocked() {
        if (!started) return
        val currentClient = clientLocked() ?: return
        val generation = ++streamGeneration

        state.update { it.copy(connection = Connection.Connecting) }
        eventSource?.cancel()
        eventSource = currentClient.events(object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                val opened = onStream(generation) {
                    log("SSE onOpen")
                    state.update { it.copy(connection = Connection.Live) }
                }
                if (opened) hooks.onStreamOpened()
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                var update: AgentsUpdate? = null
                onStream(generation) { update = handleEventLocked(type ?: "", data) }
                update?.let(hooks::onAgentsUpdated)
            }

            override fun onClosed(eventSource: EventSource) {
                onStream(generation) {
                    log("SSE onClosed")
                    scheduleReconnectLocked("Connection closed")
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                onStream(generation) {
                    val statusCode = response?.code ?: 0
                    val reason = when {
                        t is SocketTimeoutException -> "No data from the relay"
                        t != null -> t.message ?: t.javaClass.simpleName
                        else -> "HTTP $statusCode"
                    }
                    log("SSE onFailure: $reason (code: $statusCode)")
                    // A 401 was already reported by RelayClient.events → onUnauthorized; never retry with that token.
                    if (statusCode == 401) return@onStream
                    scheduleReconnectLocked(reason)
                }
            }
        })
    }

    /** Runs [block] under the lock if [generation] is still the live stream; returns whether it ran. */
    private inline fun onStream(generation: Long, block: () -> Unit): Boolean = synchronized(lock) {
        if (generation == streamGeneration && started) {
            block()
            true
        } else {
            false
        }
    }

    /** The stream is gone (closed, failed or silent): the list is now stale until the next snapshot. */
    private fun scheduleReconnectLocked(reason: String) {
        if (!started) return
        streamGeneration++ // late callbacks from the dead stream are ignored
        eventSource?.cancel()
        eventSource = null
        state.update { it.copy(connection = Connection.Offline(reason), stale = true) }
        historyStale = true

        val delayMs = reconnectDelayMs(reconnectAttempt++)
        log("Reconnecting SSE in ${delayMs}ms")
        reconnectJob?.cancel()
        reconnectJob = scope?.launch {
            delay(delayMs)
            synchronized(lock) { connectLocked() }
        }
    }

    private fun publishAgentsLocked() {
        val agents = store.agents()
        val hostOnline = store.hostOnline
        val herdrOnline = store.herdrOnline
        val hosts = store.hosts
        state.update { it.copy(agents = agents, hostOnline = hostOnline, herdrOnline = herdrOnline, hosts = hosts) }
    }

    /** Applies one SSE event; returns the agent news it carries, if any. */
    private fun handleEventLocked(type: String, data: String): AgentsUpdate? {
        try {
            when (type) {
                "snapshot" -> {
                    val snap = gson.fromJson(data, AgentsSnapshot::class.java)
                    store.applySnapshot(snap)
                    publishAgentsLocked()
                    reconnectAttempt = 0 // only a stream that delivered data resets the backoff
                    state.update {
                        it.copy(
                            connection = Connection.Live,
                            stale = false,
                            messageStatuses = mergeMessageStatuses(it.messageStatuses, snap.messages)
                        )
                    }
                    if (historyStale) {
                        // The snapshot carries the agents; only the turns finished meanwhile are missing.
                        historyStale = false
                        scope?.launch { refreshHistory() }
                    }
                    return AgentsUpdate.All(store.agents())
                }
                "agent" -> {
                    val agent = gson.fromJson(data, AgentState::class.java)
                    if (!store.applyAgent(agent)) return null
                    publishAgentsLocked()
                    return AgentsUpdate.Changed(agent)
                }
                "agent_removed" -> {
                    val ref = gson.fromJson(data, PaneRef::class.java)
                    val removed = AgentsUpdate.Removed(ref.pane_id, ref.host.orEmpty())
                    store.applyRemoved(removed.key)
                    publishAgentsLocked()
                    return removed
                }
                "host" -> {
                    store.applyHost(gson.fromJson(data, HostEvent::class.java))
                    publishAgentsLocked()
                }
                "history" -> {
                    val item = gson.fromJson(data, HistoryItem::class.java)
                    state.update { current ->
                        val newHistory = mergeHistory(current.history, listOf(item))
                        val currentPane = current.paneHistory[item.key]
                        val newPaneHistory = if (currentPane != null) {
                            current.paneHistory + (item.key to mergeHistory(currentPane, listOf(item)))
                        } else {
                            current.paneHistory
                        }
                        current.copy(history = newHistory, paneHistory = newPaneHistory)
                    }
                }
                "message_status" -> {
                    val ms = gson.fromJson(data, MessageStatus::class.java)
                    if (ms.id.isNotBlank()) {
                        state.update { current ->
                            current.copy(
                                messageStatuses = mergeMessageStatuses(current.messageStatuses, listOf(ms))
                            )
                        }
                        if (ms.status == "delivered") {
                            scope?.launch { refresh() }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            log("Failed to parse SSE event $type: ${e.javaClass.simpleName}")
        }
        return null
    }

    suspend fun refresh() {
        val (currentClient, epoch) = synchronized(lock) { (clientLocked() ?: return) to pairingEpoch }
        coroutineScope {
            launch {
                val since = synchronized(lock) { store.beginFetch() }
                currentClient.agents().onSuccess { snapshot ->
                    val merged = synchronized(lock) {
                        if (epoch != pairingEpoch) return@onSuccess
                        store.applyFetched(snapshot, since)
                        publishAgentsLocked()
                        if (snapshot.messages.isNotEmpty()) {
                            state.update { it.copy(messageStatuses = mergeMessageStatuses(it.messageStatuses, snapshot.messages)) }
                        }
                        store.agents()
                    }
                    hooks.onAgentsUpdated(AgentsUpdate.All(merged))
                }
            }
            launch { fetchHistory(currentClient, epoch) }
        }
    }

    private suspend fun refreshHistory() {
        val (currentClient, epoch) = synchronized(lock) { (clientLocked() ?: return) to pairingEpoch }
        fetchHistory(currentClient, epoch)
    }

    private suspend fun fetchHistory(currentClient: RelayClient, epoch: Long) {
        currentClient.history().onSuccess { items ->
            synchronized(lock) {
                if (epoch != pairingEpoch) return@onSuccess
                state.update { it.copy(history = mergeHistory(it.history, items)) }
            }
        }
    }

    suspend fun loadPaneHistory(agent: AgentKey, limit: Int = 50): Result<List<HistoryItem>> {
        val (currentClient, epoch) = synchronized(lock) { (clientLocked() ?: return notPaired()) to pairingEpoch }
        val result = currentClient.history(agent, limit)
        return result.onSuccess { items ->
            synchronized(lock) {
                if (epoch != pairingEpoch) return@onSuccess
                state.update { current ->
                    val existing = current.paneHistory[agent].orEmpty()
                    val merged = mergeHistory(existing, items)
                    current.copy(paneHistory = current.paneHistory + (agent to merged))
                }
            }
        }
    }

    private fun <T> notPaired(): Result<T> =
        Result.failure(RelayError("not_paired", "Client not configured", 0))

    /** Re-fetches after a success, and after an error that means our view is stale (see commandErrorFeedback). */
    private suspend fun refreshAfter(res: Result<Unit>): Result<Unit> {
        val err = res.exceptionOrNull()
        if (err == null || commandErrorFeedback(err).refresh) {
            refresh()
        }
        return res
    }

    suspend fun answer(agent: AgentKey, optionId: String, expectedSeq: Long, fingerprint: String): Result<Unit> {
        val currentClient = getClient() ?: return notPaired()
        return refreshAfter(currentClient.answer(agent, optionId, expectedSeq, fingerprint))
    }

    suspend fun answerOptions(agent: AgentKey, optionIds: List<String>, expectedSeq: Long, fingerprint: String): Result<Unit> {
        val currentClient = getClient() ?: return notPaired()
        return refreshAfter(currentClient.answerOptions(agent, optionIds, expectedSeq, fingerprint))
    }

    suspend fun answerText(agent: AgentKey, text: String, expectedSeq: Long, fingerprint: String): Result<Unit> {
        val currentClient = getClient() ?: return notPaired()
        return refreshAfter(currentClient.answerText(agent, text, expectedSeq, fingerprint))
    }

    suspend fun navigatePrompt(agent: AgentKey, direction: String, expectedSeq: Long, fingerprint: String): Result<Unit> {
        val currentClient = getClient() ?: return notPaired()
        return refreshAfter(currentClient.navigatePrompt(agent, direction, expectedSeq, fingerprint))
    }

    suspend fun cancel(agent: AgentKey, expectedSeq: Long, fingerprint: String? = null): Result<Unit> {
        val currentClient = getClient() ?: return notPaired()
        return refreshAfter(currentClient.cancel(agent, expectedSeq, fingerprint))
    }

    suspend fun prompt(agent: AgentKey, text: String, expectedSeq: Long): Result<Unit> {
        val currentClient = getClient() ?: return notPaired()
        return refreshAfter(currentClient.prompt(agent, text, expectedSeq))
    }

    suspend fun promptAsync(
        agent: AgentKey,
        text: String,
        expectedSeq: Long,
        clientMessageId: String
    ): Result<CommandResponse> {
        val currentClient = getClient() ?: return notPaired()
        val res = currentClient.promptAsync(agent, text, expectedSeq, clientMessageId)
        val err = res.exceptionOrNull()
        val body = res.getOrNull()
        if ((body != null && body.status != "accepted") || (err != null && commandErrorFeedback(err).refresh)) {
            val running = synchronized(lock) { scope }
            if (running != null) running.launch { refresh() }
        }
        return res
    }

    suspend fun setModel(
        agent: AgentKey,
        model: String?,
        effort: String?,
        expectedSeq: Long
    ): Result<Unit> {
        val currentClient = getClient() ?: return notPaired()
        return refreshAfter(currentClient.setModel(agent, model, effort, expectedSeq))
    }

    /** What [host]'s bridge allows for new sessions (contracts §2.1). */
    suspend fun sessionOptions(host: String): Result<SessionOptionsResponse> =
        loadSessionOptions(host)

    /** Fetches host session options and caches them in [UiState.sessionOptionsByHost]. */
    suspend fun loadSessionOptions(host: String): Result<SessionOptionsResponse> {
        val (currentClient, epoch) = synchronized(lock) { (clientLocked() ?: return notPaired()) to pairingEpoch }
        val result = currentClient.sessionOptions(host)
        return result.onSuccess { options ->
            synchronized(lock) {
                if (epoch != pairingEpoch) return@onSuccess
                state.update { current ->
                    current.copy(sessionOptionsByHost = current.sessionOptionsByHost + (host to options))
                }
            }
        }
    }

    /** One folder listing on [host] for the picker: its roots when [path] is null. */
    suspend fun folders(host: String, path: String? = null): Result<FolderListResponse> {
        val currentClient = getClient() ?: return notPaired()
        return currentClient.folders(host, path)
    }

    /**
     * Starts a new agent session on [host]. The list is refreshed in the background on success, so
     * the caller gets the new pane at once; the bridge's own refresh usually beats this anyway.
     */
    suspend fun createSession(
        host: String,
        kind: String,
        cwd: String,
        label: String? = null,
        model: String? = null,
        effort: String? = null
    ): Result<SessionCreated> {
        val currentClient = getClient() ?: return notPaired()
        val res = currentClient.createSession(host, kind, cwd, label, model, effort)
        if (res.isSuccess) {
            val running = synchronized(lock) { scope }
            if (running != null) running.launch { refresh() }
        }
        return res
    }

    /** Uploads an internal diagnostic bug report (`POST /v1/bug-reports`, contracts §2.1). */
    suspend fun submitBugReport(
        note: String,
        contextJson: String?,
        attachments: List<BugReportAttachment>
    ): Result<BugReportResponse> {
        val currentClient = getClient() ?: return notPaired()
        return currentClient.submitBugReport(note, contextJson, attachments)
    }
}

/** SSE reconnect backoff (contracts §2.3): 1 s, 2 s, 4 s … capped at 30 s. */
fun defaultReconnectDelayMs(attempt: Int): Long =
    (1_000L shl attempt.coerceIn(0, 5)).coerceAtMost(30_000L)

/** Monotonic merge of relay-tracked [MessageStatus] entries: terminal states never regress to accepted. */
internal fun mergeMessageStatuses(
    existing: Map<String, MessageStatus>,
    incoming: List<MessageStatus>
): Map<String, MessageStatus> {
    if (incoming.isEmpty()) return existing
    val merged = existing.toMutableMap()
    for (ms in incoming) {
        if (ms.id.isBlank()) continue
        val prev = merged[ms.id]
        if (prev == null || statusRank(ms.status) >= statusRank(prev.status)) {
            merged[ms.id] = ms
        }
    }
    return merged
}

private fun statusRank(status: String): Int = when (status) {
    "accepted" -> 1
    "delivered", "failed" -> 2
    else -> 0
}
