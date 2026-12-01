package com.gabriel.agentwatch.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gabriel.agentwatch.mobile.MobileApplication
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.mobile.ui.logic.SessionFamily
import com.gabriel.agentwatch.mobile.ui.logic.chatStamp
import com.gabriel.agentwatch.mobile.ui.logic.familyMostUrgentStatus
import com.gabriel.agentwatch.mobile.ui.logic.isUnread
import com.gabriel.agentwatch.mobile.ui.logic.lastActivity
import com.gabriel.agentwatch.mobile.ui.logic.unreadCount
import com.gabriel.agentwatch.mobile.ui.theme.statusStyle
import com.gabriel.agentwatch.mobile.ui.theme.warningAccent
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HistoryItem
import com.gabriel.agentwatch.model.key
import com.gabriel.agentwatch.network.UiState
import com.gabriel.agentwatch.ui.logic.shownStatus
import java.time.Instant

/**
 * WhatsApp-Communities-inspired Session Hub: shows a parent session ("Main session") at the top
 * and its live Herdr sub-sessions below. Auto-redirects into the parent's ChatScreen if all
 * sub-sessions exit while this screen is open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionHubScreen(
    family: SessionFamily,
    state: UiState,
    chatStore: ChatStore? = null,
    chatState: MobileChatState? = null,
    onBack: () -> Unit,
    onOpenChat: (AgentKey) -> Unit,
    onCollapseToParent: (AgentKey) -> Unit
) {
    val context = LocalContext.current
    val actualChatState = chatState ?: remember(context) { MobileApplication.chatState(context) }
    val chatSnapshot by actualChatState.state.collectAsStateWithLifecycle()
    val hapticView = rememberHapticView()
    var sheetAgent by remember { mutableStateOf<AgentState?>(null) }

    // If all sub-sessions finish while the Hub is open, transition straight to the parent chat.
    LaunchedEffect(family.children.isEmpty(), family.parent.key) {
        if (family.children.isEmpty()) {
            onCollapseToParent(family.parent.key)
        }
    }

    val historyByAgent = remember(family, state.history, state.paneHistory) {
        family.allMembers.associate { it.key to state.historyFor(it.key) }
    }
    val sortedChildren = remember(family.children, historyByAgent) {
        family.children.sortedWith(
            compareByDescending<AgentState> { it.status == "blocked" }
                .thenByDescending { it.lastActivity(historyByAgent[it.key].orEmpty()) }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CommunityAvatar(
                            agent = family.parent,
                            size = 36.dp,
                            statusOverride = familyMostUrgentStatus(family)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = family.parent.label.ifBlank { agentDisplayName(family.parent.agent) },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.hub_subtitle_sessions, family.children.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                },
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
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "main-header") {
                Text(
                    text = stringResource(R.string.hub_main_section),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
            item(key = "main-${family.parent.key.token}") {
                val h = historyByAgent[family.parent.key].orEmpty()
                HubMemberCard(
                    agent = family.parent,
                    history = h,
                    chatSnapshot = chatSnapshot,
                    isMain = true,
                    onClick = {
                        MobileHaptics.tick(hapticView)
                        onOpenChat(family.parent.key)
                    },
                    onLongClick = {
                        MobileHaptics.tick(hapticView)
                        sheetAgent = family.parent
                    }
                )
            }

            item(key = "sub-header") {
                Text(
                    text = stringResource(R.string.hub_subsessions_section, sortedChildren.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 4.dp)
                )
            }
            items(sortedChildren, key = { "sub-${it.key.token}" }) { child ->
                val h = historyByAgent[child.key].orEmpty()
                HubMemberCard(
                    agent = child,
                    history = h,
                    chatSnapshot = chatSnapshot,
                    isMain = false,
                    onClick = {
                        MobileHaptics.tick(hapticView)
                        onOpenChat(child.key)
                    },
                    onLongClick = {
                        MobileHaptics.tick(hapticView)
                        sheetAgent = child
                    }
                )
            }
        }
    }

    sheetAgent?.let { target ->
        ChatOptionsSheet(
            agent = target,
            chatStore = chatStore,
            chatState = actualChatState,
            pinned = chatSnapshot.isPinned(target.key),
            muted = chatSnapshot.isMuted(target.key),
            onDismiss = { sheetAgent = null },
            onMarkRead = {
                actualChatState.markRead(target.key, target.state_change_seq)
                sheetAgent = null
            },
            onMarkUnread = {
                actualChatState.markUnread(target.key)
                sheetAgent = null
            }
        )
    }
}

@Composable
private fun HubMemberCard(
    agent: AgentState,
    history: List<HistoryItem>,
    chatSnapshot: ChatStateSnapshot,
    isMain: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val style = statusStyle(agent.shownStatus())
    val statusText = stringResource(style.label)
    val unread = unreadCount(agent, history, chatSnapshot.seenAt(agent.key))
    val changed = isUnread(agent, chatSnapshot.seenSeq(agent.key).takeIf { it >= 0 })
    val muted = chatSnapshot.isMuted(agent.key)
    val activity = agent.lastActivity(history).takeIf { it != Instant.EPOCH }
    val time = chatStampText(chatStamp(activity, Instant.now()))
    val preview = agent.prompt?.title?.takeIf { it.isNotBlank() }
        ?: history.firstOrNull()?.response?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
        ?: statusText

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isMain) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = if (agent.status == "blocked") {
            BorderStroke(1.dp, warningAccent().copy(alpha = 0.6f))
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AgentAvatar(
                agent = agent,
                size = 44.dp,
                ring = if (isMain) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                }
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = agent.label.ifBlank { agentDisplayName(agent.agent) },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (unread > 0 || changed || isMain) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isMain) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.hub_main_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (time.isNotBlank()) {
                        Text(
                            text = time,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (agent.status == "blocked") warningAccent() else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (agent.status == "blocked") warningAccent() else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (muted) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Filled.NotificationsOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    if (unread > 0 || changed) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                                .background(
                                    if (agent.status == "blocked") warningAccent() else MaterialTheme.colorScheme.primary,
                                    CircleShape
                                )
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (unread > 0) unread.toString() else "!",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}
