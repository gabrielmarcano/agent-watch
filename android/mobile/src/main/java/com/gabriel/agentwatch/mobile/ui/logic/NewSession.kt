package com.gabriel.agentwatch.mobile.ui.logic

import android.content.Context
import com.gabriel.agentwatch.approval.RelayErrorKind
import com.gabriel.agentwatch.approval.classifyRelayError
import com.gabriel.agentwatch.data.KeyValueStore
import com.gabriel.agentwatch.data.SharedPrefsKeyValueStore
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.FolderListResponse
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.ModelOption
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

private val CANONICAL_EFFORT_ORDER = listOf("low", "medium", "high", "xhigh", "max")

/** Selectable models for [kind] as reported by the host's bridge, in the bridge's order. */
fun sessionModelsForKind(options: SessionOptionsResponse?, kind: String): List<ModelOption> =
    options?.models?.get(kind.trim()).orEmpty().filter { it.id.isNotBlank() }

/**
 * Valid effort levels for [selectedModelId] within [models]. When no model is explicitly selected
 * ("Default"), returns the union of effort levels across [models] in canonical order so the owner
 * can still override effort for the agent's default model.
 */
fun sessionEffortsFor(models: List<ModelOption>, selectedModelId: String): List<String> {
    if (selectedModelId.isNotBlank()) {
        return models.firstOrNull { it.id == selectedModelId }?.efforts.orEmpty()
    }
    val all = models.flatMap { it.efforts.orEmpty() }.toSet()
    if (all.isEmpty()) return emptyList()
    val ordered = CANONICAL_EFFORT_ORDER.filter { it in all }
    val extras = all.filter { it !in CANONICAL_EFFORT_ORDER }.sorted()
    return ordered + extras
}

/** Human-readable pill label for an effort level token (e.g. "xhigh" -> "XHigh"). */
fun formatEffortLabel(effort: String): String = when (effort.trim().lowercase()) {
    "xhigh" -> "XHigh"
    else -> effort.trim().replaceFirstChar { it.uppercase() }
}

/**
 * Concise display label for an agent's active model and effort (e.g. "Gemini 4 Neon · High",
 * "Opus 5.5", or "High effort"), or null when neither is known.
 */
fun formatModelEffort(model: String?, effort: String?): String? {
    val m = model?.trim().orEmpty()
    val e = effort?.trim().orEmpty().takeIf { it.isNotEmpty() }?.let(::formatEffortLabel)
    return when {
        m.isNotEmpty() && e != null -> "$m · $e"
        m.isNotEmpty() -> m
        e != null -> "$e effort"
        else -> null
    }
}

/**
 * The name proposed for a chat in [path]: the folder's own name, so "…/agent-watch" starts an
 * "agent-watch" chat. Falls back to "chat" for a root, and for hosts whose path separator the
 * phone does not share (the bridge uses the last label either way).
 */
fun defaultSessionLabel(path: String?): String {
    val trimmed = path.orEmpty().trim().trimEnd('/')
    val name = trimmed.substringAfterLast('/').trim()
    return name.ifBlank { "chat" }
}

/** Whether the form has everything the bridge needs, and is not already sending it. */
fun canCreateSession(
    host: String?,
    kind: String?,
    cwd: String?,
    creating: Boolean,
    hasConfiguredRoots: Boolean = true
): Boolean =
    !creating && hasConfiguredRoots && !host.isNullOrBlank() && !kind.isNullOrBlank() && !cwd.isNullOrBlank()

/** One recently launched (or active) project entry shown at the top of the unified New chat form. */
data class RecentProject(
    val hostId: String,
    val agentKind: String,
    val folderPath: String,
    val updatedAtMs: Long
)

/**
 * Local persistence for the last [maxItems] launched projects, deduplicated by
 * `(hostId, agentKind, folderPath)` and ordered newest first. Backed by `:core`'s [KeyValueStore].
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
            it.hostId == normalized.hostId &&
                it.agentKind == normalized.agentKind &&
                it.folderPath == normalized.folderPath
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
            .distinctBy { Triple(it.hostId, it.agentKind, it.folderPath) }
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
    suspend fun createSession(
        hostId: String,
        kind: String,
        cwd: String,
        title: String?,
        model: String? = null,
        effort: String? = null
    ): Result<SessionCreated>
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
        title: String?,
        model: String?,
        effort: String?
    ): Result<SessionCreated> =
        RelayRepository.createSession(hostId, kind, cwd, title, model, effort)
}

/**
 * Reactive state of the unified new-chat workflow.
 */
data class NewSessionUiState(
    val selectedHostId: String = "",
    val options: SessionOptionsResponse? = null,
    val optionsError: RelayErrorKind? = null,
    val selectedKind: String = "",
    val selectedModel: String = "",
    val selectedEffort: String = "",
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
    initialPath: String = "",
    private val recentStore: RecentProjectsStore? = null,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val _state = MutableStateFlow(NewSessionUiState(selectedHostId = initialHostId))
    val state: StateFlow<NewSessionUiState> = _state.asStateFlow()

    private var optionsJob: Job? = null
    private var foldersJob: Job? = null

    init {
        if (initialHostId.isNotBlank()) {
            loadOptions(initialHostId, preferredPath = initialPath)
        }
    }

    fun syncStartableHosts(startableHosts: List<HostInfo>, preferredHost: String = "") {
        val currentHostId = _state.value.selectedHostId
        // Keep the user's chosen host as long as it remains online; only apply preferredHost on
        // initial selection or when the current host drops offline.
        if (currentHostId.isNotBlank() && startableHosts.any { it.id == currentHostId }) {
            return
        }
        val target = when {
            preferredHost.isNotBlank() && startableHosts.any { it.id == preferredHost } -> preferredHost
            else -> startableHosts.firstOrNull()?.id.orEmpty()
        }
        if (currentHostId != target) {
            selectHost(target)
        }
    }

    fun selectHost(hostId: String) {
        if (hostId.isBlank()) {
            optionsJob?.cancel()
            foldersJob?.cancel()
            resetForHost(hostId = "")
            return
        }
        resetForHost(hostId = hostId)
        loadOptions(hostId)
    }

    /**
     * Pre-fills Machine, Agent, Folder, and default name from a recent project so the owner can
     * confirm or tweak before tapping Start (D3: pre-fill & confirm).
     */
    fun prefillRecent(recent: RecentProject) {
        val current = _state.value
        if (current.selectedHostId == recent.hostId && current.options != null) {
            val kinds = sessionKinds(current.options)
            val resolvedKind = if (kinds.isEmpty() || recent.agentKind in kinds) {
                recent.agentKind
            } else {
                kinds.firstOrNull().orEmpty()
            }
            _state.update {
                it.copy(
                    selectedKind = resolvedKind,
                    selectedModel = "",
                    selectedEffort = "",
                    chosenPath = recent.folderPath,
                    label = defaultSessionLabel(recent.folderPath),
                    createError = null
                )
            }
            return
        }
        resetForHost(
            hostId = recent.hostId,
            selectedKind = recent.agentKind,
            chosenPath = recent.folderPath,
            label = defaultSessionLabel(recent.folderPath)
        )
        loadOptions(recent.hostId, preferredKind = recent.agentKind)
    }

    private fun resetForHost(
        hostId: String,
        selectedKind: String = "",
        chosenPath: String = "",
        label: String = ""
    ) {
        _state.update {
            it.copy(
                selectedHostId = hostId,
                options = null,
                optionsError = null,
                selectedKind = selectedKind,
                selectedModel = "",
                selectedEffort = "",
                viewPath = "",
                folderListing = null,
                loadingFolders = false,
                foldersError = null,
                chosenPath = chosenPath,
                label = label,
                createError = null
            )
        }
    }

    private fun loadOptions(hostId: String, preferredKind: String? = null, preferredPath: String = "") {
        optionsJob?.cancel()
        optionsJob = scope.launch {
            transport.loadSessionOptions(hostId).fold(
                onSuccess = { loaded ->
                    val kinds = sessionKinds(loaded)
                    val resolvedKind = when {
                        !preferredKind.isNullOrBlank() && (kinds.isEmpty() || preferredKind in kinds) -> preferredKind
                        else -> kinds.firstOrNull().orEmpty()
                    }
                    val targetPath = preferredPath.trim()
                    _state.update {
                        it.copy(
                            options = loaded,
                            optionsError = null,
                            selectedKind = resolvedKind,
                            viewPath = if (loaded.roots.isNotEmpty()) targetPath else ""
                        )
                    }
                    if (loaded.roots.isNotEmpty()) {
                        loadFolders(hostId, path = targetPath)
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
        _state.update {
            if (it.selectedKind == kind) {
                it.copy(createError = null)
            } else {
                it.copy(
                    selectedKind = kind,
                    selectedModel = "",
                    selectedEffort = "",
                    createError = null
                )
            }
        }
    }

    fun selectModel(modelId: String) {
        _state.update { current ->
            val models = sessionModelsForKind(current.options, current.selectedKind)
            val validEfforts = sessionEffortsFor(models, modelId)
            val nextEffort = if (current.selectedEffort in validEfforts) current.selectedEffort else ""
            current.copy(
                selectedModel = modelId,
                selectedEffort = nextEffort,
                createError = null
            )
        }
    }

    fun selectEffort(effort: String) {
        _state.update { it.copy(selectedEffort = effort, createError = null) }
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
        val model = current.selectedModel.trim().ifEmpty { null }
        val effort = current.selectedEffort.trim().ifEmpty { null }
        val result = transport.createSession(
            hostId = current.selectedHostId,
            kind = current.selectedKind,
            cwd = current.chosenPath,
            title = title,
            model = model,
            effort = effort
        )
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
