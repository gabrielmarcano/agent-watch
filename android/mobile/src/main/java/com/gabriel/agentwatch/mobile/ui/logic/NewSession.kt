package com.gabriel.agentwatch.mobile.ui.logic

import android.content.Context
import com.gabriel.agentwatch.approval.RelayErrorKind
import com.gabriel.agentwatch.approval.classifyRelayError
import com.gabriel.agentwatch.data.KeyValueStore
import com.gabriel.agentwatch.data.SharedPrefsKeyValueStore
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.FolderListResponse
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.SessionCreated
import com.gabriel.agentwatch.model.SessionOptionsResponse
import com.gabriel.agentwatch.network.RelayError
import com.gabriel.agentwatch.network.RelayRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The hosts that can start a chat right now: the bridge is connected and its herdr is up. */
fun sessionHosts(hosts: List<HostInfo>): List<HostInfo> = hosts.filter { it.online && it.herdr_online }

/** A host's selectable agent kinds: trimmed, blank-free and unique, in the bridge's order. */
fun sessionKinds(options: SessionOptionsResponse?): List<String> =
    options?.kinds.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

/**
 * The name proposed for a chat in [path]: the folder's own name, so "…/agent-watch" starts an
 * "agent-watch" chat. Falls back to "session" for a root, and for hosts whose path separator the
 * phone does not share (the bridge uses the last label either way).
 */
fun defaultSessionLabel(path: String?): String {
    val trimmed = path.orEmpty().trim().trimEnd('/')
    val name = trimmed.substringAfterLast('/').trim()
    return name.ifBlank { "session" }
}

/** Whether the form has everything the bridge needs, and is not already sending it. */
fun canCreateSession(host: String?, kind: String?, cwd: String?, creating: Boolean): Boolean =
    !creating && !host.isNullOrBlank() && !kind.isNullOrBlank() && !cwd.isNullOrBlank()

/** One recently launched (or active) project entry shown at the top of the unified New chat form. */
data class RecentProject(
    val hostId: String,
    val agentKind: String,
    val folderPath: String,
    val updatedAtMs: Long
)

/**
 * Local persistence for the last [maxItems] launched projects, deduplicated by `(hostId, folderPath)`
 * and ordered newest first. Backed by `:core`'s [KeyValueStore].
 */
class RecentProjectsStore(
    private val store: KeyValueStore,
    private val maxItems: Int = MAX_RECENT_PROJECTS
) {
    constructor(context: Context, maxItems: Int = MAX_RECENT_PROJECTS) : this(
        SharedPrefsKeyValueStore(context.getSharedPreferences("AgentWatchPrefs", Context.MODE_PRIVATE)),
        maxItems
    )

    fun load(): List<RecentProject> = synchronized(lock) {
        decode(store.getString(KEY_RECENT_PROJECTS, null))
            .sortedByDescending { it.updatedAtMs }
            .take(maxItems)
    }

    fun record(project: RecentProject): List<RecentProject> = synchronized(lock) {
        if (project.hostId.isBlank() || project.agentKind.isBlank() || project.folderPath.isBlank()) {
            return load()
        }
        val normalized = project.copy(
            hostId = project.hostId.trim(),
            agentKind = project.agentKind.trim(),
            folderPath = project.folderPath.trim().trimEnd('/').ifBlank { "/" }
        )
        val existing = decode(store.getString(KEY_RECENT_PROJECTS, null))
        val merged = (listOf(normalized) + existing.filterNot {
            it.hostId == normalized.hostId && it.folderPath == normalized.folderPath
        })
            .sortedByDescending { it.updatedAtMs }
            .take(maxItems)
        store.putString(KEY_RECENT_PROJECTS, encode(merged))
        merged
    }

    companion object {
        const val MAX_RECENT_PROJECTS = 5
        private const val KEY_RECENT_PROJECTS = "recent_projects"
        private val lock = Any()

        internal fun encode(items: List<RecentProject>): String =
            items.joinToString("\n") { p ->
                listOf(
                    escapeField(p.hostId),
                    escapeField(p.agentKind),
                    escapeField(p.folderPath),
                    p.updatedAtMs.toString()
                ).joinToString("\t")
            }

        internal fun decode(raw: String?): List<RecentProject> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.lineSequence()
                .mapNotNull { line ->
                    val parts = line.split('\t')
                    if (parts.size != 4) return@mapNotNull null
                    val hostId = unescapeField(parts[0]).trim()
                    val kind = unescapeField(parts[1]).trim()
                    val folder = unescapeField(parts[2]).trim()
                    val updatedAt = parts[3].toLongOrNull() ?: return@mapNotNull null
                    if (hostId.isBlank() || kind.isBlank() || folder.isBlank()) return@mapNotNull null
                    RecentProject(hostId, kind, folder, updatedAt)
                }
                .toList()
        }

        private fun escapeField(value: String): String =
            value.replace("\\", "\\\\")
                .replace("\t", "\\t")
                .replace("\n", "\\n")
                .replace("\r", "\\r")

        private fun unescapeField(value: String): String {
            val out = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == '\\' && i + 1 < value.length) {
                    when (value[i + 1]) {
                        't' -> out.append('\t')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        '\\' -> out.append('\\')
                        else -> out.append(value[i + 1])
                    }
                    i += 2
                } else {
                    out.append(ch)
                    i++
                }
            }
            return out.toString()
        }
    }
}

/**
 * Computes the visible recent projects for the New chat screen:
 * - Uses [stored] when non-empty; otherwise seeds from active [activeAgents] with a non-blank `cwd`.
 * - Hides entries whose machine is not in [startableHosts] (offline / herdr stopped).
 * - Optionally restricts entries to [filterHostId] when opened from a specific machine card.
 */
fun visibleRecentProjects(
    stored: List<RecentProject>,
    activeAgents: List<AgentState>,
    startableHosts: List<HostInfo>,
    filterHostId: String? = null,
    maxItems: Int = RecentProjectsStore.MAX_RECENT_PROJECTS
): List<RecentProject> {
    val onlineIds = startableHosts.map { it.id }.toSet()
    val candidates = if (stored.isNotEmpty()) {
        stored
    } else {
        activeAgents
            .mapNotNull { agent ->
                val cwd = agent.cwd?.trim()?.trimEnd('/')?.ifBlank { null } ?: return@mapNotNull null
                if (agent.host.isBlank() || agent.agent.isBlank()) return@mapNotNull null
                val updatedAt = parseInstant(agent.updated_at)?.toEpochMilli() ?: 0L
                RecentProject(
                    hostId = agent.host,
                    agentKind = agent.agent,
                    folderPath = cwd,
                    updatedAtMs = updatedAt
                )
            }
            .sortedByDescending { it.updatedAtMs }
            .distinctBy { it.hostId to it.folderPath }
    }
    val hostScope = filterHostId?.takeIf { it.isNotBlank() }
    return candidates
        .filter { it.hostId in onlineIds }
        .filter { hostScope == null || it.hostId == hostScope }
        .take(maxItems)
}

/** One clickable segment in the folder browser breadcrumb trail. */
data class FolderCrumb(val label: String, val path: String)

/**
 * Builds clickable breadcrumb segments from the configured [roots] down to [listingPath].
 * Always starts with a `Roots` entry (`path = ""`).
 */
fun folderBreadcrumbs(
    listingPath: String,
    roots: List<String>,
    rootsLabel: String = "Roots"
): List<FolderCrumb> {
    val result = mutableListOf(FolderCrumb(rootsLabel, ""))
    val cleanPath = listingPath.trim().trimEnd('/')
    if (cleanPath.isBlank()) return result

    val matchedRoot = roots
        .map { it.trim().trimEnd('/') }
        .filter { it.isNotBlank() && (cleanPath == it || cleanPath.startsWith("$it/")) }
        .maxByOrNull { it.length }

    if (matchedRoot == null) {
        result += FolderCrumb(defaultSessionLabel(cleanPath), cleanPath)
        return result
    }

    result += FolderCrumb(defaultSessionLabel(matchedRoot), matchedRoot)
    val remainder = cleanPath.removePrefix(matchedRoot).trimStart('/')
    if (remainder.isNotBlank()) {
        var acc = matchedRoot
        for (segment in remainder.split('/').filter { it.isNotBlank() }) {
            acc = "$acc/$segment"
            result += FolderCrumb(segment, acc)
        }
    }
    return result
}

/**
 * Pluggable transport seam for fetching host options, browsing folders, and creating chats.
 */
interface SessionTransport {
    suspend fun loadSessionOptions(hostId: String): Result<SessionOptionsResponse>
    suspend fun listFolders(hostId: String, path: String?): Result<FolderListResponse>
    suspend fun createSession(hostId: String, kind: String, cwd: String, title: String?): Result<SessionCreated>
}

/** Default transport backed by [RelayRepository]. */
object RelaySessionTransport : SessionTransport {
    override suspend fun loadSessionOptions(hostId: String): Result<SessionOptionsResponse> =
        RelayRepository.loadSessionOptions(hostId)

    override suspend fun listFolders(hostId: String, path: String?): Result<FolderListResponse> =
        RelayRepository.folders(hostId, path)

    override suspend fun createSession(
        hostId: String,
        kind: String,
        cwd: String,
        title: String?
    ): Result<SessionCreated> =
        RelayRepository.createSession(hostId, kind, cwd, title)
}

/**
 * Reactive state of the unified new-chat workflow.
 */
data class NewSessionUiState(
    val step: Int = 0,
    val selectedHostId: String = "",
    val options: SessionOptionsResponse? = null,
    val optionsError: RelayErrorKind? = null,
    val selectedKind: String = "",
    val viewPath: String = "",
    val folderListing: FolderListResponse? = null,
    val loadingFolders: Boolean = false,
    val foldersError: RelayErrorKind? = null,
    val chosenPath: String = "",
    val label: String = "",
    val creating: Boolean = false,
    val createError: RelayErrorKind? = null
)

/**
 * Controller encapsulating host selection, agent kind selection, folder navigation, recent-project
 * prefill, and chat creation behind [SessionTransport].
 */
class NewSessionController(
    private val transport: SessionTransport = RelaySessionTransport,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    initialHostId: String = "",
    initialStep: Int = if (initialHostId.isBlank()) 0 else 1,
    private val recentStore: RecentProjectsStore? = null,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val _state = MutableStateFlow(
        NewSessionUiState(
            step = initialStep,
            selectedHostId = initialHostId
        )
    )
    val state: StateFlow<NewSessionUiState> = _state.asStateFlow()

    private var optionsJob: Job? = null
    private var foldersJob: Job? = null

    init {
        if (initialHostId.isNotBlank()) {
            loadOptions(initialHostId)
        }
    }

    fun syncStartableHosts(startableHosts: List<HostInfo>, preferredHost: String = "") {
        val currentHostId = _state.value.selectedHostId
        if (preferredHost.isNotBlank() && startableHosts.any { it.id == preferredHost }) {
            if (currentHostId != preferredHost) {
                selectHost(preferredHost)
            }
        } else if (startableHosts.none { it.id == currentHostId }) {
            val fallback = startableHosts.firstOrNull()?.id.orEmpty()
            if (currentHostId != fallback) {
                selectHost(fallback)
            }
        }
    }

    fun selectHost(hostId: String) {
        if (hostId.isBlank()) {
            optionsJob?.cancel()
            foldersJob?.cancel()
            _state.update {
                it.copy(
                    selectedHostId = "",
                    options = null,
                    optionsError = null,
                    selectedKind = "",
                    viewPath = "",
                    folderListing = null,
                    loadingFolders = false,
                    foldersError = null,
                    chosenPath = "",
                    label = "",
                    createError = null
                )
            }
            return
        }
        _state.update {
            it.copy(
                selectedHostId = hostId,
                options = null,
                optionsError = null,
                selectedKind = "",
                viewPath = "",
                folderListing = null,
                loadingFolders = false,
                foldersError = null,
                chosenPath = "",
                label = "",
                createError = null
            )
        }
        loadOptions(hostId)
    }

    /**
     * Pre-fills Machine, Agent, Folder, and default name from a recent project so the owner can
     * confirm or tweak before tapping Start (D3: pre-fill & confirm).
     */
    fun prefillRecent(recent: RecentProject) {
        val currentHost = _state.value.selectedHostId
        if (currentHost == recent.hostId && _state.value.options != null) {
            _state.update {
                it.copy(
                    selectedKind = recent.agentKind,
                    chosenPath = recent.folderPath,
                    label = defaultSessionLabel(recent.folderPath),
                    createError = null
                )
            }
            return
        }
        _state.update {
            it.copy(
                selectedHostId = recent.hostId,
                options = null,
                optionsError = null,
                selectedKind = recent.agentKind,
                viewPath = "",
                folderListing = null,
                loadingFolders = false,
                foldersError = null,
                chosenPath = recent.folderPath,
                label = defaultSessionLabel(recent.folderPath),
                createError = null
            )
        }
        loadOptions(recent.hostId, preferredKind = recent.agentKind)
    }

    private fun loadOptions(hostId: String, preferredKind: String? = null) {
        optionsJob?.cancel()
        optionsJob = scope.launch {
            transport.loadSessionOptions(hostId).fold(
                onSuccess = { loaded ->
                    val kinds = sessionKinds(loaded)
                    val resolvedKind = when {
                        !preferredKind.isNullOrBlank() && (kinds.isEmpty() || preferredKind in kinds) -> preferredKind
                        else -> kinds.firstOrNull().orEmpty()
                    }
                    _state.update {
                        it.copy(
                            options = loaded,
                            optionsError = null,
                            selectedKind = resolvedKind
                        )
                    }
                    if (loaded.roots.isNotEmpty()) {
                        loadFolders(hostId, path = "")
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            options = null,
                            optionsError = classifyRelayError(error)
                        )
                    }
                }
            )
        }
    }

    fun selectKind(kind: String) {
        _state.update { it.copy(selectedKind = kind, createError = null) }
    }

    fun navigateToFolder(path: String) {
        _state.update { it.copy(viewPath = path) }
        loadFolders(_state.value.selectedHostId, path)
    }

    fun chooseFolder(path: String) {
        _state.update {
            val prevDefault = it.chosenPath.takeIf { p -> p.isNotBlank() }?.let(::defaultSessionLabel)
            val nextLabel = if (it.label.isBlank() || it.label == prevDefault) {
                defaultSessionLabel(path)
            } else {
                it.label
            }
            it.copy(
                chosenPath = path,
                label = nextLabel,
                createError = null
            )
        }
    }

    fun setLabel(text: String) {
        _state.update { it.copy(label = text) }
    }

    fun setStep(step: Int) {
        _state.update { it.copy(step = step) }
    }

    private fun loadFolders(hostId: String, path: String) {
        foldersJob?.cancel()
        foldersJob = scope.launch {
            _state.update { it.copy(loadingFolders = true, foldersError = null) }
            transport.listFolders(hostId, path.ifBlank { null }).fold(
                onSuccess = { listing ->
                    _state.update {
                        it.copy(
                            folderListing = listing,
                            loadingFolders = false,
                            foldersError = null
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            folderListing = null,
                            loadingFolders = false,
                            foldersError = classifyRelayError(error)
                        )
                    }
                }
            )
        }
    }

    suspend fun createSession(): Result<SessionCreated> {
        val current = _state.value
        if (!canCreateSession(current.selectedHostId, current.selectedKind, current.chosenPath, current.creating)) {
            val err = RelayError("invalid_request", "Cannot create session", 400)
            return Result.failure(err)
        }
        _state.update { it.copy(creating = true, createError = null) }
        val title = current.label.trim().ifEmpty { null }
        val result = transport.createSession(current.selectedHostId, current.selectedKind, current.chosenPath, title)
        result.fold(
            onSuccess = {
                recentStore?.record(
                    RecentProject(
                        hostId = current.selectedHostId,
                        agentKind = current.selectedKind,
                        folderPath = current.chosenPath,
                        updatedAtMs = clock()
                    )
                )
                _state.update { it.copy(creating = false) }
            },
            onFailure = { error ->
                _state.update {
                    it.copy(
                        creating = false,
                        createError = classifyRelayError(error)
                    )
                }
            }
        )
        return result
    }

    fun close() {
        optionsJob?.cancel()
        foldersJob?.cancel()
    }
}
