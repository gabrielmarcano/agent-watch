package com.gabriel.agentwatch.network

import android.content.Context
import android.util.Log
import com.gabriel.agentwatch.data.Prefs
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.BugReportResponse
import com.gabriel.agentwatch.model.FolderListResponse
import com.gabriel.agentwatch.model.HistoryItem
import com.gabriel.agentwatch.model.SessionCreated
import com.gabriel.agentwatch.model.SessionOptionsResponse
import com.gabriel.agentwatch.model.UpdateInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** [RelayCredentials] backed by the app's [Prefs]. */
private class PrefsCredentials(
    private val appContext: Context,
    private val prefs: Prefs,
    private val getObservers: () -> RelayObservers
) : RelayCredentials {
    override val relayUrl: String get() = prefs.relayUrl
    override val deviceToken: String? get() = prefs.deviceToken
    override fun clearAuth() {
        prefs.clearAuth()
        getObservers().onAuthCleared(appContext)
    }
}

/**
 * The platform callbacks a client installs on [RelayRepository]. They carry the side effects the
 * engine triggers but does not own; `:core` stays free of any client's UI.
 */
interface RelayObservers {
    /** The agent list changed: dismiss approvals that no longer match, refresh tiles and complications. */
    fun onAgentsUpdated(context: Context, update: AgentsUpdate) {}

    /** Every state change; carries the pinned target so an observer can resolve its label. */
    fun onState(context: Context, state: UiState, pinned: AgentKey?) {}

    /** Invoked whenever auth credentials have been cleared (401 revocation, forget pairing, or new pairing). */
    fun onAuthCleared(context: Context) {}

    companion object {
        /** What a client that owns no surface installs. */
        val NONE: RelayObservers = object : RelayObservers {}
    }
}

/**
 * Process-wide owner of the relay link and the live [state]. Android façade over [RelayEngine].
 *
 * Every 401 (stream, refresh, commands, notification actions, and clients built elsewhere once [init]
 * ran) ends in one state: token cleared, stream stopped, `state.auth == AuthState.REVOKED`, empty
 * lists. The UI must check [UiState.auth] before anything else and show pairing instead of
 * "Mac is offline" / "No active agents".
 */
object RelayRepository {
    private const val TAG = "RelayRepository"

    /**
     * The client's side effects. Set before [init] (the app sets it in `Application.onCreate`); the
     * phone app leaves it as [RelayObservers.NONE].
     */
    @Volatile
    var observers: RelayObservers = RelayObservers.NONE

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    @Volatile
    private var engine: RelayEngine? = null

    @Synchronized
    fun init(context: Context) {
        if (engine != null) return
        val appContext = context.applicationContext
        val prefs = Prefs(appContext)
        val newEngine = RelayEngine(
            state = _state,
            credentials = PrefsCredentials(appContext, prefs) { observers },
            hooks = object : RelayEngineHooks {
                // Reachable relay + accepted token: the moment to (re)send a pending FCM registration,
                // including right after pairing (PairingScreen restarts the engine).
                override fun onStreamOpened() = PushRegistration.ensure(appContext)

                // An agent that is no longer blocked must not keep an approval notification around.
                override fun onAgentsUpdated(update: AgentsUpdate) = observers.onAgentsUpdated(appContext, update)
            },
            log = { Log.d(TAG, it) }
        )
        engine = newEngine
        // Clients built outside the repository (tile, complication, QuickDictate) report 401s here too.
        RelayClient.unauthorizedListener = newEngine::onUnauthorized
        // Complication and tile: refresh when what they show changes (throttled), not every 15 min.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            _state.collect { observers.onState(appContext, it, prefs.pinnedTarget) }
        }
    }

    fun getClient(): RelayClient? = engine?.getClient()

    /**
     * The stored pairing changed: closes the stream and drops the old pairing's client and data.
     * Kept for `PairingScreen` (`resetClient()` then `start()` is a full restart); new code calls [restart].
     */
    fun resetClient() {
        engine?.resetClient()
    }

    /** Clears the stored credentials, stops the stream, drops client data and notifies observers. */
    fun clearPairing(context: Context) {
        val appContext = context.applicationContext
        Prefs(appContext).clearAuth()
        observers.onAuthCleared(appContext)
        engine?.resetClient()
    }

    /** Opens the SSE stream if paired and not already running (idempotent). */
    fun start(context: Context) {
        init(context)
        engine?.start()
    }

    /** Reconnects from scratch with the pairing now in Prefs. Call after pairing or re-pairing. */
    fun restart(context: Context) {
        init(context)
        engine?.restart()
    }

    fun stop() {
        engine?.stop()
    }

    /** Wakes an offline SSE stream immediately when Android reports network connectivity returned. */
    fun reconnectNow() {
        engine?.reconnectNow()
    }

    suspend fun refresh() {
        engine?.refresh()
    }

    /** Fetches per-pane history and merges it into [UiState.paneHistory]. */
    suspend fun loadPaneHistory(agent: AgentKey, limit: Int = 50): Result<List<HistoryItem>> =
        engine?.loadPaneHistory(agent, limit) ?: notPaired()

    private fun <T> notPaired(): Result<T> =
        Result.failure(RelayError("not_paired", "Client not configured", 0))

    /** `GET /v1/updates/{app}`: the build published for `phone` or `watch` (contracts §2.1). */
    suspend fun updateInfo(app: String): Result<UpdateInfo> =
        getClient()?.updateInfo(app) ?: notPaired()

    /** Downloads the build [info] describes, checking its size and SHA-256 before returning the file. */
    suspend fun downloadUpdate(
        app: String,
        info: UpdateInfo,
        dest: File,
        onProgress: (bytes: Long, total: Long) -> Unit = { _, _ -> }
    ): Result<File> =
        getClient()?.downloadUpdate(app, info, dest, onProgress) ?: notPaired()

    /** Commands go to [agent]'s host (contracts §2.1): pass the key of the `AgentState` shown. */
    suspend fun answer(agent: AgentKey, optionId: String, expectedSeq: Long, fingerprint: String): Result<Unit> =
        engine?.answer(agent, optionId, expectedSeq, fingerprint) ?: notPaired()

    /** Submits multiple selected option IDs for a `multi_select` prompt atomically. */
    suspend fun answerOptions(agent: AgentKey, optionIds: List<String>, expectedSeq: Long, fingerprint: String): Result<Unit> =
        engine?.answerOptions(agent, optionIds, expectedSeq, fingerprint) ?: notPaired()

    /** Submits text input (OAuth code / API key) for an `accepts_text` auth prompt. */
    suspend fun answerText(agent: AgentKey, text: String, expectedSeq: Long, fingerprint: String): Result<Unit> =
        engine?.answerText(agent, text, expectedSeq, fingerprint) ?: notPaired()

    /** Steps back (`direction = "back"`) in a multi-step prompt dialog. */
    suspend fun navigatePrompt(agent: AgentKey, direction: String, expectedSeq: Long, fingerprint: String): Result<Unit> =
        engine?.navigatePrompt(agent, direction, expectedSeq, fingerprint) ?: notPaired()

    /** [fingerprint]: the fingerprint of the prompt being cancelled, when one is shown (see [RelayClient.cancel]). */
    suspend fun cancel(agent: AgentKey, expectedSeq: Long, fingerprint: String? = null): Result<Unit> =
        engine?.cancel(agent, expectedSeq, fingerprint) ?: notPaired()

    suspend fun prompt(agent: AgentKey, text: String, expectedSeq: Long): Result<Unit> =
        engine?.prompt(agent, text, expectedSeq) ?: notPaired()

    suspend fun promptAsync(
        agent: AgentKey,
        text: String,
        expectedSeq: Long,
        clientMessageId: String
    ): Result<com.gabriel.agentwatch.model.CommandResponse> =
        engine?.promptAsync(agent, text, expectedSeq, clientMessageId) ?: notPaired()

    suspend fun setModel(
        agent: AgentKey,
        model: String?,
        effort: String?,
        expectedSeq: Long
    ): Result<Unit> =
        engine?.setModel(agent, model, effort, expectedSeq) ?: notPaired()

    /** What [host]'s bridge allows for new sessions: agent kinds and root folders (contracts §2.1). */
    suspend fun sessionOptions(host: String): Result<SessionOptionsResponse> =
        loadSessionOptions(host)

    /** Fetches host session options and caches them in [UiState.sessionOptionsByHost]. */
    suspend fun loadSessionOptions(host: String): Result<SessionOptionsResponse> =
        engine?.loadSessionOptions(host) ?: notPaired()

    /** One folder listing on [host] for the folder picker; its roots when [path] is null. */
    suspend fun folders(host: String, path: String? = null): Result<FolderListResponse> =
        engine?.folders(host, path) ?: notPaired()

    /** Starts a new agent session on [host] and refreshes the list on success. */
    suspend fun createSession(
        host: String,
        kind: String,
        cwd: String,
        label: String? = null,
        model: String? = null,
        effort: String? = null
    ): Result<SessionCreated> =
        engine?.createSession(host, kind, cwd, label, model, effort) ?: notPaired()

    /** Uploads an internal diagnostic bug report (`POST /v1/bug-reports`, contracts §2.1). */
    suspend fun submitBugReport(
        note: String,
        contextJson: String?,
        attachments: List<BugReportAttachment>
    ): Result<BugReportResponse> =
        engine?.submitBugReport(note, contextJson, attachments) ?: notPaired()
}
