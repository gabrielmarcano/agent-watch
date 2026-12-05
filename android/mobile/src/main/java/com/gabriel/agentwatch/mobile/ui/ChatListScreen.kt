package com.gabriel.agentwatch.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.mobile.ui.logic.ChatFilter
import com.gabriel.agentwatch.mobile.ui.logic.SessionFamily
import com.gabriel.agentwatch.mobile.ui.logic.agentsMissingPreview
import com.gabriel.agentwatch.mobile.ui.logic.chatStamp
import com.gabriel.agentwatch.mobile.ui.logic.effectiveListDimmed
import com.gabriel.agentwatch.mobile.ui.logic.familyMostUrgentStatus
import com.gabriel.agentwatch.mobile.ui.logic.familyPreviewChild
import com.gabriel.agentwatch.mobile.ui.logic.groupSessionFamilies
import com.gabriel.agentwatch.mobile.ui.logic.isUnread
import com.gabriel.agentwatch.mobile.ui.logic.lastActivity
import com.gabriel.agentwatch.mobile.ui.logic.matches
import com.gabriel.agentwatch.mobile.ui.logic.matchesQuery
import com.gabriel.agentwatch.mobile.ui.logic.needsAnswer
import com.gabriel.agentwatch.mobile.ui.logic.parentOf
import com.gabriel.agentwatch.mobile.ui.logic.previewLine
import com.gabriel.agentwatch.mobile.ui.logic.previewText
import com.gabriel.agentwatch.mobile.ui.logic.unmatchedPending
import com.gabriel.agentwatch.mobile.ui.logic.unreadCount
import com.gabriel.agentwatch.mobile.ui.theme.LocalIsDarkTheme
import com.gabriel.agentwatch.mobile.ui.theme.LocalIsDynamicColor
import com.gabriel.agentwatch.mobile.ui.theme.statusStyle
import com.gabriel.agentwatch.mobile.ui.theme.warningAccent
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HistoryItem
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.hostNameFor
import com.gabriel.agentwatch.model.key
import com.gabriel.agentwatch.network.RelayRepository
import com.gabriel.agentwatch.network.UiState
import com.gabriel.agentwatch.ui.logic.ListNotice
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gabriel.agentwatch.mobile.MobileApplication
import com.gabriel.agentwatch.update.UpdatePhase
import com.gabriel.agentwatch.update.UpdateState
import com.gabriel.agentwatch.ui.logic.listStatus
import com.gabriel.agentwatch.ui.logic.shownStatus
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * The home screen: every agent as a chat, most recent first, the way a messaging app lists its
 * conversations. With several hosts, one chip filters by machine (the phone groups by host instead
 * of the watch's per-host pages).
 *
 * Each row is one conversation: the agent's mark, its name, the last thing it said (or the prompt
 * waiting), when, what it is doing, and the machine it runs on. A badge counts the turns that
 * arrived since the chat was last read ([ChatSeen]); a swipe marks it read.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(
    state: UiState,
    hostFilter: String?,
    onHostFilter: (String?) -> Unit,
    chatStore: ChatStore? = null,
    chatState: MobileChatState? = null,
    sharedScope: SharedTransitionScope? = null,
    visibilityScope: AnimatedVisibilityScope? = null,
    onOpen: (AgentState) -> Unit,
    onOpenHub: (AgentState) -> Unit = onOpen,
    onNewSession: () -> Unit,
    onRefresh: suspend () -> Unit,
    onMarkRead: (AgentState) -> Unit,
    onMarkUnread: (AgentState) -> Unit
) {
    val context = LocalContext.current
    val actualChatState = chatState ?: remember(context) { MobileApplication.chatState(context) }
    val scope = rememberCoroutineScope()
    val chatSnapshot by actualChatState.state.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(ChatFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    var refreshError by remember { mutableStateOf<Throwable?>(null) }
    // The chat or community family whose options are open (long press).
    var sheetAgent by remember { mutableStateOf<AgentState?>(null) }
    var sheetFamily by remember { mutableStateOf<SessionFamily?>(null) }

    // A host the relay no longer lists cannot stay selected.
    LaunchedEffect(state.hosts) {
        if (hostFilter != null && state.hosts.none { it.id == hostFilter }) onHostFilter(null)
    }
    // Agents the phone lists for the first time start read; later turns count until the chat is read.
    LaunchedEffect(state.agents) { actualChatState.prime(state.agents) }

    // Merge global history + per-pane history per agent so quieter chats whose last turn fell out
    // of the global top-20 page still display their real preview, timestamp, and search match.
    val historyByAgent = remember(state.agents, state.history, state.paneHistory) {
        state.agents.associate { it.key to state.historyFor(it.key) }
    }
    // Proactively fetch the latest single turn for any active agent missing from global history
    // (at most once per state_change_seq so genuinely empty chats do not loop).
    val previewProbedSeq = remember { mutableMapOf<AgentKey, Long>() }
    LaunchedEffect(state.agents, state.history, state.paneHistory, state.stale) {
        if (state.stale || state.agents.isEmpty()) return@LaunchedEffect
        val missing = agentsMissingPreview(
            agents = state.agents,
            hasHistory = { key -> !historyByAgent[key].isNullOrEmpty() },
            attemptedSeqs = previewProbedSeq
        )
        missing.forEach { agent ->
            previewProbedSeq[agent.key] = agent.state_change_seq
            launch { RelayRepository.loadPaneHistory(agent.key, limit = 1) }
        }
    }

    val onMachine = state.agents.filter { hostFilter == null || it.host == hostFilter }
    val shown = onMachine.filterNot { chatSnapshot.isHidden(it.key) }
    val searching = query.isNotBlank()
    val searchChats = if (searching) {
        shown
            .filter { filter.matches(it) }
            .filter { matchesQuery(it, historyByAgent[it.key].orEmpty(), query) }
            .sortedWith(
                compareByDescending<AgentState> { chatSnapshot.isPinned(it.key) }
                    .thenByDescending { it.lastActivity(historyByAgent[it.key].orEmpty()) }
            )
    } else {
        emptyList()
    }
    val allFamilies = remember(shown) { groupSessionFamilies(shown) }
    val families = if (!searching) {
        allFamilies
            .filter { family -> family.allMembers.any { filter.matches(it) } }
            .sortedWith(
                compareByDescending<SessionFamily> { chatSnapshot.isPinned(it.parent.key) }
                    .thenByDescending { it.hasBlocked }
                    .thenByDescending { family ->
                        family.allMembers.maxOfOrNull {
                            it.lastActivity(historyByAgent[it.key].orEmpty())
                        } ?: Instant.EPOCH
                    }
            )
    } else {
        emptyList()
    }
    val hasVisibleItems = if (searching) searchChats.isNotEmpty() else families.isNotEmpty()

    val status = if (hostFilter == null) {
        listStatus(state)
    } else {
        val host = state.hosts.firstOrNull { it.id == hostFilter }
        listStatus(state, host?.online ?: false, host?.herdr_online ?: false, onMachine.isNotEmpty())
    }

    val hapticView = rememberHapticView()
    val fabInteraction = remember { MutableInteractionSource() }
    val visibleNotice = rememberGracedNotice(status.notice)
    val dimmed = effectiveListDimmed(status.dimmed, visibleNotice)

    // No nested Scaffold here: MobileApp owns the root container and BigTitle applies statusBarsPadding()
    // once, avoiding double top-inset jumps on ON_START resume.
    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            modifier = Modifier.fillMaxSize(),
            isRefreshing = refreshing,
            onRefresh = {
                MobileHaptics.tick(hapticView)
                scope.launch {
                    refreshing = true
                    try {
                        onRefresh()
                        refreshError = null
                    } catch (throwable: Throwable) {
                        refreshError = throwable
                    } finally {
                        refreshing = false
                    }
                }
            }
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = tabOverlayBottomPadding(extra = 84.dp))
            ) {
                item(key = "title") { BigTitle(stringResource(R.string.chats_title)) }
                item(key = "notice") {
                    AnimatedVisibility(visible = visibleNotice != null) {
                        visibleNotice?.let { Notice(it) }
                    }
                }
                item(key = "search") {
                    SearchField(query = query, onQueryChange = { query = it })
                }
                item(key = "filters") {
                    FilterRow(
                        filter = filter,
                        onFilter = {
                            MobileHaptics.tick(hapticView)
                            filter = it
                        },
                        counts = ChatFilter.entries.associateWith { f ->
                            onMachine.count { f.matches(it) }
                        },
                        hosts = state.hosts,
                        selectedHost = hostFilter,
                        onSelectHost = {
                            MobileHaptics.tick(hapticView)
                            onHostFilter(it)
                        }
                    )
                }
                if (state.agents.isEmpty()) {
                    item(key = "empty") {
                        EmptyList(
                            text = stringResource(R.string.no_agents),
                            action = stringResource(R.string.chat_empty_start),
                            onAction = onNewSession
                        )
                    }
                } else if (!hasVisibleItems && searching) {
                    item(key = "empty") { EmptyList(stringResource(R.string.chat_empty_search)) }
                } else if (!hasVisibleItems && hostFilter != null) {
                    item(key = "empty") { EmptyList(stringResource(R.string.no_agents_host)) }
                } else if (!hasVisibleItems) {
                    item(key = "empty") { EmptyList(stringResource(R.string.chat_empty_filter)) }
                }
                if (searching) {
                    items(searchChats, key = { "chat-${it.key.token}" }) { agent ->
                        val agentHistory = historyByAgent[agent.key].orEmpty()
                        val parentLabel = parentOf(onMachine, agent)?.label
                        ChatRow(
                            agent = agent,
                            history = agentHistory,
                            hostName = parentLabel ?: hostNameFor(state.hosts, agent.host),
                            chatSnapshot = chatSnapshot,
                            unread = unreadCount(agent, agentHistory, chatSnapshot.seenAt(agent.key)),
                            changed = isUnread(agent, chatSnapshot.seenSeq(agent.key).takeIf { it >= 0 }),
                            muted = chatSnapshot.isMuted(agent.key),
                            pinned = chatSnapshot.isPinned(agent.key),
                            dimmed = dimmed,
                            onClick = {
                                MobileHaptics.tick(hapticView)
                                onOpen(agent)
                            },
                            onLongClick = {
                                MobileHaptics.longPress(hapticView)
                                sheetFamily = null
                                sheetAgent = agent
                            },
                            sharedScope = sharedScope,
                            visibilityScope = visibilityScope
                        )
                    }
                } else {
                    items(families, key = { "fam-${it.parent.key.token}" }) { family ->
                        if (family.isCommunity) {
                            CommunityChatRow(
                                family = family,
                                historyByAgent = historyByAgent,
                                hostName = hostNameFor(state.hosts, family.parent.host),
                                chatSnapshot = chatSnapshot,
                                dimmed = dimmed,
                                onClick = {
                                    MobileHaptics.tick(hapticView)
                                    onOpenHub(family.parent)
                                },
                                onLongClick = {
                                    MobileHaptics.longPress(hapticView)
                                    sheetAgent = null
                                    sheetFamily = family
                                }
                            )
                        } else {
                            val agent = family.parent
                            val agentHistory = historyByAgent[agent.key].orEmpty()
                            ChatRow(
                                agent = agent,
                                history = agentHistory,
                                hostName = hostNameFor(state.hosts, agent.host),
                                chatSnapshot = chatSnapshot,
                                unread = unreadCount(agent, agentHistory, chatSnapshot.seenAt(agent.key)),
                                changed = isUnread(agent, chatSnapshot.seenSeq(agent.key).takeIf { it >= 0 }),
                                muted = chatSnapshot.isMuted(agent.key),
                                pinned = chatSnapshot.isPinned(agent.key),
                                dimmed = dimmed,
                                onClick = {
                                    MobileHaptics.tick(hapticView)
                                    onOpen(agent)
                                },
                                onLongClick = {
                                    MobileHaptics.longPress(hapticView)
                                    sheetFamily = null
                                    sheetAgent = agent
                                },
                                sharedScope = sharedScope,
                                visibilityScope = visibilityScope
                            )
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = {
                MobileHaptics.send(hapticView)
                onNewSession()
            },
            interactionSource = fabInteraction,
            shape = RoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = DOCKED_NAV_BAR_HEIGHT + 16.dp)
                .pressScale(fabInteraction)
        ) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_session))
        }
    }

    sheetFamily?.let { family ->
        val parent = family.parent
        val allMuted = family.allMembers.all { chatSnapshot.isMuted(it.key) }
        ChatOptionsSheet(
            agent = parent,
            chatStore = chatStore,
            chatState = actualChatState,
            pinned = chatSnapshot.isPinned(parent.key),
            muted = allMuted,
            onDismiss = { sheetFamily = null },
            onToggleMute = {
                if (allMuted) {
                    family.allMembers.forEach { actualChatState.unmute(it.key.token) }
                } else {
                    family.allMembers.forEach { actualChatState.mute(it.key.token, it.label.ifBlank { it.agent }) }
                }
                sheetFamily = null
            },
            onMarkRead = {
                family.allMembers.forEach { onMarkRead(it) }
                sheetFamily = null
            },
            onMarkUnread = {
                onMarkUnread(parent)
                sheetFamily = null
            }
        )
    }

    sheetAgent?.let { agent ->
        ChatOptionsSheet(
            agent = agent,
            chatStore = chatStore,
            chatState = actualChatState,
            pinned = chatSnapshot.isPinned(agent.key),
            muted = chatSnapshot.isMuted(agent.key),
            onDismiss = { sheetAgent = null },
            onMarkRead = {
                onMarkRead(agent)
                sheetAgent = null
            },
            onMarkUnread = {
                onMarkUnread(agent)
                sheetAgent = null
            }
        )
    }
}

/**
 * The screen's title: neutral `onSurface` in dark mode or whenever Material 3 Dynamic Color is
 * active, keeping brand `primary` exclusively for the fixed Light theme (ADR-0001).
 */
@Composable
fun BigTitle(text: String) {
    val dark = LocalIsDarkTheme.current
    val dynamic = LocalIsDynamicColor.current
    Text(
        text = text,
        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
        color = if (dark || dynamic) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp)
    )
}

/**
 * Borderless stadium selection pill without checkmarks (ADR-0001): width never shifts on selection,
 * using `surfaceContainerHigh` when inactive and `secondaryContainer` / `onSecondaryContainer`
 * when active.
 */
@Composable
internal fun StadiumPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(50),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = modifier
            .heightIn(min = 34.dp)
            .pressScale(interaction, pressedScale = 0.94f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            leadingIcon?.invoke()
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            trailingIcon?.invoke()
        }
    }
}


/** The search field, pinned above the list: it filters the chats by name, machine or last message. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .heightIn(min = 48.dp),
        placeholder = { Text(stringResource(R.string.search_chats), style = MaterialTheme.typography.bodyMedium) },
        leadingIcon = {
            Icon(
                Icons.Filled.Search,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.search_clear))
                }
            }
        },
        textStyle = MaterialTheme.typography.bodyMedium,
        singleLine = true,
        shape = RoundedCornerShape(50),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        )
    )
}

/** The filters (All, Needs you, Working, Done) and the machine, in one scrolling row of stadium pills. */
@Composable
private fun FilterRow(
    filter: ChatFilter,
    onFilter: (ChatFilter) -> Unit,
    counts: Map<ChatFilter, Int>,
    hosts: List<HostInfo>,
    selectedHost: String?,
    onSelectHost: (String?) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(ChatFilter.entries.toList(), key = { it.name }) { f ->
            val count = counts[f] ?: 0
            val text = when (f) {
                ChatFilter.ALL -> stringResource(R.string.filter_all)
                ChatFilter.NEEDS_YOU -> stringResource(R.string.section_needs_you)
                ChatFilter.WORKING -> stringResource(R.string.status_working)
                ChatFilter.DONE -> stringResource(R.string.status_done)
            } + if (f == ChatFilter.NEEDS_YOU && count > 0) " $count" else ""
            StadiumPill(
                label = text,
                selected = filter == f,
                onClick = { onFilter(f) }
            )
        }
        if (hosts.size > 1) {
            item(key = "machine") {
                MachineChip(hosts = hosts, selected = selectedHost, onSelect = onSelectHost)
            }
        }
    }
}

/** One pill for the machine filter opening an M3 ModalBottomSheet with every known machine. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MachineChip(hosts: List<HostInfo>, selected: String?, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = hosts.firstOrNull { it.id == selected }?.name?.ifBlank { null }
        ?: hosts.firstOrNull { it.id == selected }?.id
        ?: stringResource(R.string.filter_all)
    StadiumPill(
        label = name,
        selected = selected != null,
        onClick = { open = true },
        leadingIcon = {
            Icon(
                Icons.Filled.Computer,
                contentDescription = stringResource(R.string.filter_machine_all),
                modifier = Modifier.size(16.dp)
            )
        },
        trailingIcon = {
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
        }
    )
    if (open) {
        ModalBottomSheet(
            onDismissRequest = { open = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text(
                    text = stringResource(R.string.filter_machine_all),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp)
                )
                MachineSheetRow(
                    title = stringResource(R.string.filter_all),
                    subtitle = null,
                    selected = selected == null,
                    dimmed = false,
                    onClick = {
                        onSelect(null)
                        open = false
                    }
                )
                hosts.forEach { host ->
                    MachineSheetRow(
                        title = host.name.ifBlank { host.id },
                        subtitle = machineState(host),
                        selected = selected == host.id,
                        dimmed = !host.online,
                        onClick = {
                            onSelect(host.id)
                            open = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun MachineSheetRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    dimmed: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Filled.Computer,
            contentDescription = null,
            tint = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = if (dimmed) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun ChatRow(
    agent: AgentState,
    history: List<HistoryItem>,
    hostName: String?,
    chatSnapshot: ChatStateSnapshot = ChatStateSnapshot(),
    unread: Int,
    changed: Boolean,
    muted: Boolean,
    pinned: Boolean,
    dimmed: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    sharedScope: SharedTransitionScope? = null,
    visibilityScope: AnimatedVisibilityScope? = null
) {
    val style = statusStyle(agent.shownStatus())
    val background = backgroundLine(agent)
    val statusText = stringResource(style.label).takeIf { it.isNotBlank() }
    val preview = rowPreview(agent, history, chatSnapshot)
    val activity = agent.lastActivity(history).takeIf { it != Instant.EPOCH }
    val time = chatStampText(chatStamp(activity, Instant.now()))

    Box(modifier = Modifier.alpha(if (dimmed) 0.5f else 1f)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AgentAvatar(
                agent,
                size = 50.dp,
                modifier = sharedFace(agent.key.token, sharedScope, visibilityScope)
                    .clickable(onClick = onLongClick)
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = agent.label.ifBlank { agentDisplayName(agent.agent) },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (unread > 0 || changed) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = time,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (unread > 0 || changed) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (unread > 0 || changed) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val lastPending = chatSnapshot.pendingFor(agent.key, history).lastOrNull()
                    if (agent.prompt == null && lastPending != null) {
                        val (statusIcon, statusTint, statusSize) = when (lastPending.status) {
                            OutboxStatus.SENDING, OutboxStatus.QUEUED -> Triple(
                                Icons.Outlined.Schedule,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                                15.dp
                            )
                            OutboxStatus.ACCEPTED -> Triple(
                                Icons.Filled.Done,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                                16.dp
                            )
                            OutboxStatus.DELIVERED -> Triple(
                                Icons.Filled.DoneAll,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                                16.dp
                            )
                            OutboxStatus.FAILED -> Triple(
                                Icons.Filled.ErrorOutline,
                                MaterialTheme.colorScheme.error,
                                15.dp
                            )
                        }
                        Icon(
                            statusIcon,
                            contentDescription = null,
                            modifier = Modifier.size(statusSize),
                            tint = statusTint
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (unread > 0) FontWeight.Medium else FontWeight.Normal,
                        color = if (unread > 0) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (muted) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Filled.NotificationsOff,
                            contentDescription = stringResource(R.string.chat_muted),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (pinned) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Filled.PushPin,
                            contentDescription = stringResource(R.string.chat_pinned),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (unread > 0) {
                        Spacer(Modifier.width(6.dp))
                        UnreadBadge(unread)
                    }
                }
                // The status line only when it says something: a working or waiting agent. A quiet
                // chat is two lines, like a messenger's.
                if (agent.status == "working" || agent.status == "blocked") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    statusText?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.labelSmall,
                            color = style.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val rest = listOfNotNull(hostName, background)
                    if (statusText != null && rest.isNotEmpty()) {
                        Text(
                            text = " · ",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (rest.isNotEmpty()) {
                        Text(
                            text = rest.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                }
            }
        }
    }
}

/** The badge with the number of unread turns, a messaging app's count instead of a dot. */
@Composable
private fun UnreadBadge(count: Int) {
    val label = stringResource(R.string.chat_unread_count, count)
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .padding(horizontal = 6.dp)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimary
        )
    }
}

@Composable
private fun CommunityChatRow(
    family: SessionFamily,
    historyByAgent: Map<AgentKey, List<HistoryItem>>,
    hostName: String?,
    chatSnapshot: ChatStateSnapshot,
    dimmed: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val parent = family.parent
    val urgentStatus = familyMostUrgentStatus(family)
    val style = statusStyle(urgentStatus)
    val latestMemberHistory = remember(family, historyByAgent) {
        family.allMembers.associate { it.key to historyByAgent[it.key].orEmpty().firstOrNull() }.filterValues { it != null }
            .mapValues { it.value!! }
    }
    val previewChild = familyPreviewChild(family, latestMemberHistory)
    val previewTextLine = if (previewChild != null) {
        val childHistory = historyByAgent[previewChild.key].orEmpty()
        val childPreview = rowPreview(previewChild, childHistory, chatSnapshot)
        "${previewChild.label.ifBlank { agentDisplayName(previewChild.agent) }} ▸ $childPreview"
    } else {
        rowPreview(parent, historyByAgent[parent.key].orEmpty(), chatSnapshot)
    }

    val latestActivity = family.allMembers
        .mapNotNull { m -> m.lastActivity(historyByAgent[m.key].orEmpty()).takeIf { it != Instant.EPOCH } }
        .maxOrNull()
    val time = chatStampText(chatStamp(latestActivity, Instant.now()))

    val unreadChats = family.allMembers.count { m ->
        val h = historyByAgent[m.key].orEmpty()
        unreadCount(m, h, chatSnapshot.seenAt(m.key)) > 0 ||
            isUnread(m, chatSnapshot.seenSeq(m.key).takeIf { it >= 0 })
    }
    val pinned = chatSnapshot.isPinned(parent.key)
    val allMuted = family.allMembers.all { chatSnapshot.isMuted(it.key) }

    Box(modifier = Modifier.alpha(if (dimmed) 0.5f else 1f)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CommunityAvatar(
                agent = parent,
                size = 50.dp,
                statusOverride = urgentStatus,
                modifier = Modifier.clickable(onClick = onLongClick)
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = parent.label.ifBlank { agentDisplayName(parent.agent) },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (unreadChats > 0 || family.hasBlocked) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    if (time.isNotBlank()) {
                        Text(
                            text = time,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (family.hasBlocked) warningAccent() else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = previewTextLine,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (family.hasBlocked) warningAccent() else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    if (pinned) {
                        Icon(
                            Icons.Filled.PushPin,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    if (allMuted) {
                        Icon(
                            Icons.Filled.NotificationsOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    if (unreadChats > 0 || family.hasBlocked) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                                .background(
                                    if (family.hasBlocked) warningAccent() else MaterialTheme.colorScheme.primary,
                                    CircleShape
                                )
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (family.hasBlocked) "${family.blockedCount}" else unreadChats.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 7.dp, end = 3.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = family.children.size.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = stringResource(R.string.subsession_count_desc, family.children.size),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
                if (!hostName.isNullOrBlank()) {
                    Text(
                        text = listOfNotNull(
                            stringResource(style.label).takeIf { it.isNotBlank() && urgentStatus != "idle" && urgentStatus != "done" },
                            hostName
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (family.hasBlocked) warningAccent() else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** The row's second line: the prompt when one waits, else the last thing said, else what the agent is doing. */
@Composable
private fun rowPreview(agent: AgentState, history: List<HistoryItem>, chatSnapshot: ChatStateSnapshot = ChatStateSnapshot()): String {
    val prompt = agent.prompt
    if (prompt != null) {
        return prompt.title.ifBlank { stringResource(R.string.chat_waiting_answer) }
    }
    chatSnapshot.pendingFor(agent.key, history).lastOrNull()?.let { msg ->
        previewText(msg.text)?.let { return it }
    }
    val last = history.firstOrNull { it.key == agent.key }
    if (last != null) {
        return previewLine(last) ?: stringResource(R.string.chat_no_messages)
    }
    return when (agent.status) {
        "working" -> stringResource(R.string.chat_working)
        else -> stringResource(R.string.chat_no_messages)
    }
}

@Composable
private fun EmptyList(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (action != null && onAction != null) {
                Button(onClick = onAction) { Text(action) }
            }
        }
    }
}


@Composable
private fun Notice(notice: ListNotice) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = when (notice) {
                ListNotice.CONNECTING -> stringResource(R.string.notice_connecting)
                ListNotice.RELAY_UNREACHABLE -> stringResource(R.string.notice_relay_unreachable)
                ListNotice.MAC_OFFLINE -> stringResource(R.string.notice_device_offline)
                ListNotice.HERDR_STOPPED -> stringResource(R.string.notice_herdr_stopped)
            },
            color = warningAccent(),
            style = MaterialTheme.typography.labelLarge
        )
    }
}
