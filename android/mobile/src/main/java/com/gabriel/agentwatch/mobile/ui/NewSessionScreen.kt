package com.gabriel.agentwatch.mobile.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gabriel.agentwatch.approval.RelayErrorKind
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.mobile.ui.logic.FolderCrumb
import com.gabriel.agentwatch.mobile.ui.logic.NewSessionController
import com.gabriel.agentwatch.mobile.ui.logic.RecentProject
import com.gabriel.agentwatch.mobile.ui.logic.RecentProjectsStore
import com.gabriel.agentwatch.mobile.ui.logic.canCreateSession
import com.gabriel.agentwatch.mobile.ui.logic.defaultSessionLabel
import com.gabriel.agentwatch.mobile.ui.logic.folderBreadcrumbs
import com.gabriel.agentwatch.mobile.ui.logic.formatEffortLabel
import com.gabriel.agentwatch.mobile.ui.logic.sessionEffortsFor
import com.gabriel.agentwatch.mobile.ui.logic.sessionHosts
import com.gabriel.agentwatch.mobile.ui.logic.sessionKinds
import com.gabriel.agentwatch.mobile.ui.logic.sessionModelsForKind
import com.gabriel.agentwatch.mobile.ui.logic.visibleRecentProjects
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.FolderListResponse
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.SessionCreated
import com.gabriel.agentwatch.model.hostNameFor
import com.gabriel.agentwatch.ui.logic.agentBrand
import kotlinx.coroutines.launch

/** The relay code of a failed new-chat request, as the form's one-line error. */
@StringRes
private fun sessionErrorRes(kind: RelayErrorKind): Int = when (kind) {
    RelayErrorKind.NOT_ALLOWED -> R.string.session_err_not_allowed
    RelayErrorKind.HOST_OFFLINE -> R.string.session_err_host_offline
    RelayErrorKind.HERDR_UNAVAILABLE -> R.string.session_err_herdr_offline
    RelayErrorKind.TIMEOUT -> R.string.session_err_timeout
    RelayErrorKind.UNAUTHORIZED -> R.string.session_expired
    else -> R.string.session_err_generic
}

/**
 * Unified single-screen New chat form (Spec #33 / #38):
 * - Recent projects at the top (tapping pre-fills Machine, Agent, Folder and name for confirmation).
 * - Inline Machine pills, inline Agent pills with official `:core` brand vectors, and a collapsible
 *   Folder browser with clickable path breadcrumbs.
 * - Pinned bottom bar with optional chat name and Start button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewSessionScreen(
    hosts: List<HostInfo>,
    agents: List<AgentState> = emptyList(),
    startHost: String = "",
    startPath: String = "",
    onBack: () -> Unit,
    onCreated: (SessionCreated) -> Unit,
    recentStore: RecentProjectsStore? = null,
    controller: NewSessionController? = null
) {
    val context = LocalContext.current
    val actualStore = recentStore ?: remember(context) { RecentProjectsStore(context) }
    val actualController = controller ?: remember(startHost, startPath, actualStore) {
        NewSessionController(
            initialHostId = startHost,
            initialPath = startPath,
            recentStore = actualStore
        )
    }
    DisposableEffect(actualController) {
        onDispose { if (controller == null) actualController.close() }
    }

    val scope = rememberCoroutineScope()
    val hapticView = rememberHapticView()
    val startable = remember(hosts) { sessionHosts(hosts) }
    val uiState by actualController.state.collectAsStateWithLifecycle()

    LaunchedEffect(startable, startHost) {
        actualController.syncStartableHosts(startable, startHost)
    }

    val storedRecents = remember(actualStore) { actualStore.load() }
    val recents = remember(storedRecents, agents, startable, startHost) {
        visibleRecentProjects(
            stored = storedRecents,
            activeAgents = agents,
            startableHosts = startable,
            filterHostId = startHost.takeIf { it.isNotBlank() }
        )
    }

    val hostId = uiState.selectedHostId
    val options = uiState.options
    val optionsError = uiState.optionsError?.let(::sessionErrorRes)
    val kind = uiState.selectedKind
    val kinds = remember(options) { sessionKinds(options) }
    val selectedModel = uiState.selectedModel
    val selectedEffort = uiState.selectedEffort
    val models = remember(options, kind) { sessionModelsForKind(options, kind) }
    val efforts = remember(models, selectedModel) { sessionEffortsFor(models, selectedModel) }
    val listing = uiState.folderListing
    val foldersError = uiState.foldersError?.let(::sessionErrorRes)
    val loadingFolders = uiState.loadingFolders
    val chosen = uiState.chosenPath
    val label = uiState.label
    val creating = uiState.creating
    val createError = uiState.createError?.let(::sessionErrorRes)

    var browserExpanded by remember(startHost) { mutableStateOf(true) }

    fun create() {
        MobileHaptics.send(hapticView)
        scope.launch {
            actualController.createSession().onSuccess(onCreated)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.new_session)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (startable.isNotEmpty()) {
                CreateBar(
                    label = label,
                    onLabelChange = { actualController.setLabel(it) },
                    hint = defaultSessionLabel(chosen),
                    enabled = canCreateSession(
                        host = hostId,
                        kind = kind,
                        cwd = chosen,
                        creating = creating,
                        hasConfiguredRoots = !options?.roots.isNullOrEmpty()
                    ),
                    creating = creating,
                    error = createError,
                    onCreate = ::create
                )
            }
        }
    ) { padding ->
        if (startable.isEmpty()) {
            Centered(
                text = stringResource(R.string.session_no_hosts),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxSize().padding(padding)
            )
            return@Scaffold
        }

        val rootsLabel = stringResource(R.string.new_chat_roots)
        val crumbs = remember(listing?.path, options?.roots, rootsLabel) {
            folderBreadcrumbs(
                listingPath = listing?.path.orEmpty(),
                roots = options?.roots.orEmpty(),
                rootsLabel = rootsLabel
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // 1. Recent projects (pre-fill & confirm)
            if (recents.isNotEmpty()) {
                item(key = "recents-header") {
                    FormSectionHeader(stringResource(R.string.new_chat_recents))
                }
                items(recents, key = { "recent-${it.hostId}-${it.agentKind}-${it.folderPath}" }) { recent ->
                    val selected = recent.hostId == hostId &&
                        recent.agentKind == kind &&
                        recent.folderPath == chosen
                    RecentProjectRow(
                        recent = recent,
                        machineName = hostNameFor(hosts, recent.hostId) ?: recent.hostId,
                        selected = selected,
                        onClick = {
                            MobileHaptics.tick(hapticView)
                            actualController.prefillRecent(recent)
                            browserExpanded = false
                        }
                    )
                }
                item(key = "recents-spacer") { Spacer(Modifier.height(6.dp)) }
            }

            // 2. Machine selector
            item(key = "machine-header") {
                FormSectionHeader(stringResource(R.string.session_step_machine))
            }
            item(key = "machine-pills") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(startable, key = { it.id }) { host ->
                        StadiumPill(
                            label = host.name.ifBlank { host.id },
                            selected = host.id == hostId,
                            onClick = {
                                if (host.id != hostId) {
                                    MobileHaptics.tick(hapticView)
                                    actualController.selectHost(host.id)
                                    browserExpanded = true
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Filled.Computer,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                }
            }

            // 3. Agent selector (official :core brand vectors)
            item(key = "agent-header") {
                FormSectionHeader(stringResource(R.string.session_step_agent))
            }
            item(key = "agent-pills") {
                when {
                    optionsError != null -> Text(
                        text = stringResource(optionsError),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    options == null -> Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.notice_connecting),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    kinds.isEmpty() -> Text(
                        text = stringResource(R.string.session_not_configured),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    else -> LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(kinds, key = { it }) { itemKind ->
                            val brand = remember(itemKind) { agentBrand(itemKind) }
                            StadiumPill(
                                label = agentDisplayName(itemKind),
                                selected = itemKind == kind,
                                onClick = {
                                    MobileHaptics.tick(hapticView)
                                    actualController.selectKind(itemKind)
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(brand.icon),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // 3b. Model selector (when the selected agent exposes models)
            if (models.isNotEmpty()) {
                item(key = "model-header") {
                    FormSectionHeader(stringResource(R.string.session_step_model))
                }
                item(key = "model-pills") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "model-default") {
                            StadiumPill(
                                label = stringResource(R.string.session_option_default),
                                selected = selectedModel.isBlank(),
                                onClick = {
                                    MobileHaptics.tick(hapticView)
                                    actualController.selectModel("")
                                }
                            )
                        }
                        items(models, key = { it.id }) { itemModel ->
                            StadiumPill(
                                label = itemModel.label.ifBlank { itemModel.id },
                                selected = itemModel.id == selectedModel,
                                onClick = {
                                    MobileHaptics.tick(hapticView)
                                    actualController.selectModel(itemModel.id)
                                }
                            )
                        }
                    }
                }
            }

            // 3c. Effort selector (when the selected model/agent supports effort levels)
            if (efforts.isNotEmpty()) {
                item(key = "effort-header") {
                    FormSectionHeader(stringResource(R.string.session_step_effort))
                }
                item(key = "effort-pills") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "effort-default") {
                            StadiumPill(
                                label = stringResource(R.string.session_option_default),
                                selected = selectedEffort.isBlank(),
                                onClick = {
                                    MobileHaptics.tick(hapticView)
                                    actualController.selectEffort("")
                                }
                            )
                        }
                        items(efforts, key = { it }) { itemEffort ->
                            StadiumPill(
                                label = formatEffortLabel(itemEffort),
                                selected = itemEffort == selectedEffort,
                                onClick = {
                                    MobileHaptics.tick(hapticView)
                                    actualController.selectEffort(itemEffort)
                                }
                            )
                        }
                    }
                }
            }

            // 4. Folder selector + collapsible browser
            item(key = "folder-header") {
                FormSectionHeader(stringResource(R.string.session_step_folder))
            }
            if (options != null && options.roots.isEmpty()) {
                item(key = "no-roots") {
                    Text(
                        text = stringResource(R.string.session_not_configured),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            } else {
                item(key = "folder-summary") {
                    SelectedFolderCard(
                        chosen = chosen,
                        expanded = browserExpanded,
                        onToggle = {
                            MobileHaptics.tick(hapticView)
                            browserExpanded = !browserExpanded
                        }
                    )
                }
                if (browserExpanded) {
                    item(key = "folder-browser") {
                        FolderBrowserCard(
                            crumbs = crumbs,
                            listing = listing,
                            loading = loadingFolders,
                            error = foldersError,
                            chosen = chosen,
                            onNavigate = { actualController.navigateToFolder(it) },
                            onChoose = {
                                MobileHaptics.tick(hapticView)
                                actualController.chooseFolder(it)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FormSectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp)
    )
}

@Composable
private fun RecentProjectRow(
    recent: RecentProject,
    machineName: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val brand = remember(recent.agentKind) { agentBrand(recent.agentKind) }
    val folderName = remember(recent.folderPath) { defaultSessionLabel(recent.folderPath) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = if (selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) {
                            MaterialTheme.colorScheme.surfaceContainerLowest
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(brand.icon),
                    contentDescription = agentDisplayName(recent.agentKind),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = folderName,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${agentDisplayName(recent.agentKind)} · $machineName",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selected) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = stringResource(R.string.session_selected),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun SelectedFolderCard(
    chosen: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (chosen.isNotBlank()) Icons.Filled.Folder else Icons.Outlined.Folder,
                contentDescription = null,
                tint = if (chosen.isNotBlank()) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (chosen.isNotBlank()) {
                        defaultSessionLabel(chosen)
                    } else {
                        stringResource(R.string.session_folder_none)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (chosen.isNotBlank()) {
                    Text(
                        text = chosen,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(
                    if (expanded) R.string.new_chat_hide_folders else R.string.new_chat_browse_folders
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun FolderBrowserCard(
    crumbs: List<FolderCrumb>,
    listing: FolderListResponse?,
    loading: Boolean,
    error: Int?,
    chosen: String,
    onNavigate: (String) -> Unit,
    onChoose: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            // Clickable breadcrumbs
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(crumbs, key = { idx, c -> "$idx-${c.path}" }) { idx, crumb ->
                    val isLast = idx == crumbs.lastIndex
                    Text(
                        text = crumb.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (isLast) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !isLast) { onNavigate(crumb.path) }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                    if (!isLast) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            when {
                error != null -> Text(
                    text = stringResource(error),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )
                loading && listing == null -> Box(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                }
                listing == null -> Unit
                else -> {
                    if (listing.path.isNotBlank()) {
                        ChosenBar(
                            path = listing.path,
                            chosen = chosen == listing.path,
                            onChoose = { onChoose(listing.path) }
                        )
                    }
                    if (listing.entries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.session_empty_folder),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    } else {
                        listing.entries.forEach { entry ->
                            FolderRow(
                                name = entry.name,
                                chosen = chosen == entry.path,
                                onOpen = { onNavigate(entry.path) },
                                onChoose = { onChoose(entry.path) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderRow(
    name: String,
    chosen: Boolean,
    onOpen: () -> Unit,
    onChoose: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            if (chosen) Icons.Filled.Folder else Icons.Outlined.Folder,
            contentDescription = null,
            tint = if (chosen) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onChoose) {
            if (chosen) {
                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.session_selected))
            } else {
                Text(stringResource(R.string.session_use))
            }
        }
    }
}

/** "Use this folder" bar: the folder being browsed is usually the one wanted. */
@Composable
private fun ChosenBar(path: String, chosen: Boolean, onChoose: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = path,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onChoose, enabled = !chosen) {
            Text(stringResource(if (chosen) R.string.session_selected else R.string.session_use_folder))
        }
    }
}

@Composable
private fun CreateBar(
    label: String,
    onLabelChange: (String) -> Unit,
    hint: String,
    enabled: Boolean,
    creating: Boolean,
    error: Int?,
    onCreate: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp
    ) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding()) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )
            AnimatedVisibility(visible = error != null) {
                error?.let {
                    Text(
                        text = stringResource(it),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = onLabelChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.session_name_hint, hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp)
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = onCreate, enabled = enabled) {
                    if (creating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(stringResource(R.string.session_create))
                    }
                }
            }
        }
    }
}

/** The wait before the new agent shows up in the list: the bridge is starting it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartingSessionScreen(label: String, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.new_session)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 16.dp)
            )
            Text(
                text = stringResource(R.string.starting_session_hint),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun Centered(
    text: String,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = color, style = MaterialTheme.typography.bodyMedium)
    }
}
