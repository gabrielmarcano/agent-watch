package com.gabriel.agentwatch.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.mobile.ui.logic.MachineAgentBreakdown
import com.gabriel.agentwatch.mobile.ui.logic.MachineHealth
import com.gabriel.agentwatch.mobile.ui.logic.canStartSessionOnMachine
import com.gabriel.agentwatch.mobile.ui.logic.compactRootPath
import com.gabriel.agentwatch.mobile.ui.logic.effectiveListDimmed
import com.gabriel.agentwatch.mobile.ui.logic.health
import com.gabriel.agentwatch.mobile.ui.logic.machineAgentBreakdown
import com.gabriel.agentwatch.mobile.ui.logic.machinesOverview
import com.gabriel.agentwatch.mobile.ui.logic.sessionKinds
import com.gabriel.agentwatch.mobile.ui.logic.showHostIdSubtitle
import com.gabriel.agentwatch.mobile.ui.theme.statusStyle
import com.gabriel.agentwatch.mobile.ui.theme.warningAccent
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.SessionOptionsResponse
import com.gabriel.agentwatch.network.RelayRepository
import com.gabriel.agentwatch.network.UiState
import com.gabriel.agentwatch.ui.logic.ListNotice
import com.gabriel.agentwatch.ui.logic.agentBrand
import com.gabriel.agentwatch.ui.logic.listStatus
import kotlinx.coroutines.launch

/**
 * The machines the relay knows: every host, its bridge and herdr health, live agent status
 * breakdown, available coding agents, and clickable project roots to launch a new chat directly.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MachinesScreen(
    state: UiState,
    onOpenChats: (String) -> Unit,
    onNewSession: (hostId: String, initialPath: String) -> Unit,
    onRefresh: suspend () -> Unit = { RelayRepository.refresh() }
) {
    val scope = rememberCoroutineScope()
    val hapticView = rememberHapticView()
    var refreshing by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }

    val status = listStatus(state)
    val visibleNotice = rememberGracedNotice(status.notice)
    val dimmed = effectiveListDimmed(status.dimmed, visibleNotice)
    val overview = remember(state.hosts, state.agents) {
        machinesOverview(state.hosts, state.agents)
    }

    PullToRefreshBox(
        modifier = Modifier.fillMaxSize(),
        isRefreshing = refreshing,
        onRefresh = {
            MobileHaptics.tick(hapticView)
            scope.launch {
                refreshing = true
                try {
                    onRefresh()
                    refreshNonce++
                } finally {
                    refreshing = false
                }
            }
        }
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = tabOverlayBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "title") {
                Column(Modifier.fillMaxWidth()) {
                    BigTitle(stringResource(R.string.machines_title))
                    if (state.hosts.isNotEmpty()) {
                        MachinesOverviewRow(
                            onlineMachines = overview.onlineMachines,
                            totalMachines = overview.totalMachines,
                            totalAgents = overview.totalAgents,
                            waitingAgents = overview.waitingAgents
                        )
                    }
                }
            }
            item(key = "notice") {
                AnimatedVisibility(visible = visibleNotice != null) {
                    visibleNotice?.let { MachinesNotice(it) }
                }
            }
            if (state.hosts.isEmpty()) {
                item(key = "empty") {
                    MachinesEmptyState()
                }
            } else {
                items(state.hosts, key = { it.id }) { host ->
                    val breakdown = remember(state.agents, host.id) {
                        machineAgentBreakdown(state.agents, host.id)
                    }
                    MachineCard(
                        host = host,
                        breakdown = breakdown,
                        cachedOptions = state.sessionOptionsByHost[host.id],
                        refreshNonce = refreshNonce,
                        dimmed = dimmed,
                        onOpenChats = {
                            MobileHaptics.tick(hapticView)
                            onOpenChats(host.id)
                        },
                        onNewSession = { rootPath ->
                            MobileHaptics.send(hapticView)
                            onNewSession(host.id, rootPath)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun MachinesOverviewRow(
    onlineMachines: Int,
    totalMachines: Int,
    totalAgents: Int,
    waitingAgents: Int
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = stringResource(R.string.machines_overview_online, onlineMachines, totalMachines),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "·",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = pluralStringResource(R.plurals.machines_overview_chats, totalAgents, totalAgents),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (waitingAgents > 0) {
            Text(
                text = "·",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.machines_overview_waiting, waitingAgents),
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = warningAccent()
            )
        }
    }
}

@Composable
private fun MachinesNotice(notice: ListNotice) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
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

@Composable
private fun MachinesEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Computer,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp)
            )
        }
        Text(
            text = stringResource(R.string.machines_empty),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(R.string.machines_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/** One machine: its health, agent status breakdown, available agents, clickable roots, and actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MachineCard(
    host: HostInfo,
    breakdown: MachineAgentBreakdown,
    cachedOptions: SessionOptionsResponse?,
    refreshNonce: Int,
    dimmed: Boolean,
    onOpenChats: () -> Unit,
    onNewSession: (initialPath: String) -> Unit
) {
    val health = host.health()
    val canLoadOptions = health == MachineHealth.ONLINE
    var options by remember(host.id, cachedOptions) { mutableStateOf(cachedOptions) }
    var loaded by remember(host.id, cachedOptions) { mutableStateOf(cachedOptions != null || !canLoadOptions) }

    LaunchedEffect(host.id, canLoadOptions, refreshNonce) {
        if (!canLoadOptions) {
            loaded = true
            return@LaunchedEffect
        }
        if (options == null) loaded = false
        RelayRepository.loadSessionOptions(host.id).fold(
            onSuccess = {
                options = it
                loaded = true
            },
            onFailure = {
                loaded = true
            }
        )
    }

    val kinds = remember(options) { sessionKinds(options) }
    val roots = options?.roots.orEmpty()
    val canStart = canStartSessionOnMachine(host, options)
    val offlineDim = if (dimmed || health == MachineHealth.OFFLINE) 0.72f else 1f
    val border = if (breakdown.waiting > 0) {
        BorderStroke(1.dp, warningAccent().copy(alpha = 0.45f))
    } else {
        null
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = border
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Header: icon badge, name (+ id when distinct), and live health pill
            Row(
                modifier = Modifier.fillMaxWidth().alpha(offlineDim),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MachineIconBadge(health = health)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = host.name.ifBlank { host.id },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (showHostIdSubtitle(host)) {
                        Text(
                            text = host.id,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                MachineHealthPill(health = health)
            }

            // Offline / herdr-stopped explanatory line
            if (health != MachineHealth.ONLINE) {
                Text(
                    text = machineState(host),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (health == MachineHealth.HERDR_STOPPED) {
                        warningAccent()
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            // 2. Agent activity breakdown
            AgentBreakdownSection(
                breakdown = breakdown,
                onClick = onOpenChats,
                modifier = Modifier.alpha(offlineDim)
            )

            // 3. Available agents & clickable project roots (when online)
            if (canLoadOptions) {
                Crossfade(targetState = loaded, label = "machine-options-${host.id}") { isLoaded ->
                    if (!isLoaded) {
                        MachineOptionsSkeleton()
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (kinds.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = stringResource(R.string.machines_available_agents),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        kinds.forEach { kind ->
                                            AgentKindTag(kind = kind)
                                        }
                                    }
                                }
                            }
                            if (roots.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = stringResource(R.string.machines_projects),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    roots.forEach { root ->
                                        ProjectRootRow(
                                            root = root,
                                            enabled = canStart,
                                            onClick = { onNewSession(root) }
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.machines_projects_unconfigured),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 4. Actions
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenChats,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.Chat,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (breakdown.total > 0) {
                            stringResource(R.string.machines_chats_count, breakdown.total)
                        } else {
                            stringResource(R.string.machines_chats)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FilledTonalButton(
                    onClick = { onNewSession("") },
                    enabled = canStart,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.new_session),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun MachineIconBadge(health: MachineHealth) {
    val container = when (health) {
        MachineHealth.ONLINE -> MaterialTheme.colorScheme.primaryContainer
        MachineHealth.HERDR_STOPPED -> warningAccent().copy(alpha = 0.16f)
        MachineHealth.OFFLINE -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val tint = when (health) {
        MachineHealth.ONLINE -> MaterialTheme.colorScheme.onPrimaryContainer
        MachineHealth.HERDR_STOPPED -> warningAccent()
        MachineHealth.OFFLINE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(container),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Filled.Computer,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun MachineHealthPill(health: MachineHealth) {
    val dotColor = when (health) {
        MachineHealth.ONLINE -> statusStyle("done").accent
        MachineHealth.HERDR_STOPPED -> warningAccent()
        MachineHealth.OFFLINE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val containerColor = when (health) {
        MachineHealth.ONLINE -> MaterialTheme.colorScheme.surfaceContainerHigh
        MachineHealth.HERDR_STOPPED -> statusStyle("blocked").container
        MachineHealth.OFFLINE -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val textColor = when (health) {
        MachineHealth.ONLINE -> MaterialTheme.colorScheme.onSurface
        MachineHealth.HERDR_STOPPED -> warningAccent()
        MachineHealth.OFFLINE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when (health) {
        MachineHealth.ONLINE -> stringResource(R.string.machines_online)
        MachineHealth.HERDR_STOPPED -> stringResource(R.string.machines_herdr_stopped_short)
        MachineHealth.OFFLINE -> stringResource(R.string.machines_offline_short)
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = textColor,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentBreakdownSection(
    breakdown: MachineAgentBreakdown,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (breakdown.total == 0) {
        Text(
            text = stringResource(R.string.machines_no_active_chats),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier
        )
        return
    }
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (breakdown.waiting > 0) {
            val blocked = statusStyle("blocked")
            StatusMetricPill(
                label = stringResource(R.string.machines_metric_waiting, breakdown.waiting),
                dotColor = blocked.accent,
                containerColor = blocked.container,
                textColor = blocked.accent,
                emphasized = true,
                onClick = onClick
            )
        }
        if (breakdown.working > 0) {
            StatusMetricPill(
                label = stringResource(R.string.machines_metric_working, breakdown.working),
                dotColor = statusStyle("working").accent,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                textColor = MaterialTheme.colorScheme.onSurface,
                onClick = onClick
            )
        }
        if (breakdown.done > 0) {
            StatusMetricPill(
                label = stringResource(R.string.machines_metric_done, breakdown.done),
                dotColor = statusStyle("done").accent,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                textColor = MaterialTheme.colorScheme.onSurface,
                onClick = onClick
            )
        }
        if (breakdown.idle > 0) {
            StatusMetricPill(
                label = stringResource(R.string.machines_metric_idle, breakdown.idle),
                dotColor = statusStyle("idle").accent,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = onClick
            )
        }
    }
}

@Composable
private fun StatusMetricPill(
    label: String,
    dotColor: Color,
    containerColor: Color,
    textColor: Color,
    emphasized: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = textColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun AgentKindTag(kind: String) {
    val brand = remember(kind) { agentBrand(kind) }
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                painter = painterResource(brand.icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = agentDisplayName(kind),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ProjectRootRow(
    root: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val display = remember(root) { compactRootPath(root) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Outlined.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(17.dp)
            )
            Text(
                text = display,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (enabled) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.new_session),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun MachineOptionsSkeleton() {
    val transition = rememberInfiniteTransition(label = "machine-options-shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shimmer-alpha"
    )
    val barColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = alpha)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .width(76.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(50))
                    .background(barColor)
            )
            Box(
                Modifier
                    .width(92.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(50))
                    .background(barColor)
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(barColor)
        )
    }
}

/** The machine's own state: connected, and its herdr answering. */
@Composable
internal fun machineState(host: HostInfo): String = when (host.health()) {
    MachineHealth.OFFLINE -> stringResource(R.string.machines_offline)
    MachineHealth.HERDR_STOPPED -> stringResource(R.string.machines_herdr_stopped)
    MachineHealth.ONLINE -> stringResource(R.string.machines_online)
}
