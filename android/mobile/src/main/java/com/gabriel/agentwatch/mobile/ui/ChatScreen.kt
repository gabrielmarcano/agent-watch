package com.gabriel.agentwatch.mobile.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabriel.agentwatch.approval.SentAnswer
import com.gabriel.agentwatch.approval.commandErrorFeedback
import com.gabriel.agentwatch.approval.isAwaitingUpdate
import com.gabriel.agentwatch.approval.needsConfirmation
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.mobile.ui.logic.ChatEntry
import com.gabriel.agentwatch.mobile.ui.logic.INITIAL_READ_MORE_CHARS
import com.gabriel.agentwatch.mobile.ui.logic.LiveTail
import com.gabriel.agentwatch.mobile.ui.logic.OutboxEvent
import com.gabriel.agentwatch.mobile.ui.logic.READ_MORE_STEP_CHARS
import com.gabriel.agentwatch.mobile.ui.logic.SessionFamily
import com.gabriel.agentwatch.mobile.ui.logic.chatDay
import com.gabriel.agentwatch.mobile.ui.logic.chatEntries
import com.gabriel.agentwatch.mobile.ui.logic.familyForAgent
import com.gabriel.agentwatch.mobile.ui.logic.familyMostUrgentStatus
import com.gabriel.agentwatch.mobile.ui.logic.genieDismissTransform
import com.gabriel.agentwatch.mobile.ui.logic.liveTailFor
import com.gabriel.agentwatch.mobile.ui.logic.taskPlanProgress
import com.gabriel.agentwatch.model.AgentStep
import com.gabriel.agentwatch.mobile.ui.logic.parentOf
import com.gabriel.agentwatch.mobile.ui.logic.parseInstant
import com.gabriel.agentwatch.mobile.ui.logic.truncateBlocks
import com.gabriel.agentwatch.mobile.ui.logic.truncateScreenText
import com.gabriel.agentwatch.mobile.ui.logic.chatStamp
import com.gabriel.agentwatch.mobile.ui.logic.formatEffortLabel
import com.gabriel.agentwatch.mobile.ui.logic.formatModelEffort
import com.gabriel.agentwatch.mobile.ui.logic.replyToSend
import com.gabriel.agentwatch.mobile.ui.logic.resolvePeerAgent
import com.gabriel.agentwatch.mobile.ui.logic.stickyDayAt
import com.gabriel.agentwatch.mobile.ui.logic.sessionEffortsFor
import com.gabriel.agentwatch.mobile.ui.logic.sessionModelsForKind
import com.gabriel.agentwatch.mobile.ui.logic.unmatchedPending
import com.gabriel.agentwatch.mobile.ui.theme.agentBubbleColor
import com.gabriel.agentwatch.mobile.ui.theme.chatCanvasColor
import com.gabriel.agentwatch.mobile.ui.theme.peerBubbleColor
import com.gabriel.agentwatch.mobile.ui.theme.statusStyle
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HistoryItem
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.PendingPrompt
import com.gabriel.agentwatch.model.PromptOption
import com.gabriel.agentwatch.model.QuerySender
import com.gabriel.agentwatch.model.SessionOptionsResponse
import com.gabriel.agentwatch.model.hostNameFor
import com.gabriel.agentwatch.model.key
import com.gabriel.agentwatch.network.RelayRepository
import com.gabriel.agentwatch.ui.logic.ListNotice
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gabriel.agentwatch.mobile.MobileApplication
import com.gabriel.agentwatch.ui.logic.agentBrand
import com.gabriel.agentwatch.ui.logic.shownStatus
import com.gabriel.agentwatch.ui.logic.waitingOnBackground
import com.gabriel.agentwatch.util.readerBlocks
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate

private val BUBBLE_MAX_WIDTH = 340.dp

/**
 * One agent's conversation, WhatsApp-style: the turns it has finished (question right, answer left,
 * markdown), the prompt waiting as an inline card with its real options, the agent's progress, and a
 * composer at the bottom.
 *
 * Approvals follow the watch's rules (android/ARCHITECTURE.md §4b): roles decide the buttons,
 * never positions; the green Allow only ever maps to `allow_once`; `allow_always` asks for
 * confirmation; an `unknown` prompt shows its screen tail and offers only Cancel. Commands carry the
 * `state_change_seq` and prompt `fingerprint` shown at tap time, and the bridge re-validates them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    agent: AgentState,
    hosts: List<HostInfo>,
    agents: List<AgentState> = emptyList(),
    chatStore: ChatStore? = null,
    seen: ChatSeen? = null,
    chatState: MobileChatState? = null,
    notice: ListNotice? = null,
    sharedScope: SharedTransitionScope? = null,
    visibilityScope: AnimatedVisibilityScope? = null,
    onBack: () -> Unit,
    onOpenChat: (AgentKey) -> Unit = {},
    onMarkRead: () -> Unit = {}
) {
    val context = LocalContext.current
    val actualChatState = chatState ?: remember(context) { MobileApplication.chatState(context) }
    val outboxDispatcher = remember(context) { MobileApplication.outboxDispatcher(context) }
    val sounds = remember(context) { MobileApplication.sounds(context) }
    val chatSnapshot by actualChatState.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val history = rememberPaneHistory(agent.key)
    val listState = rememberLazyListState()
    val pending = chatSnapshot.pendingFor(agent.key, history)

    // Snapshot of items already present when the chat opened so historical items render instantly
    // without replaying entrance animations or conversation tones.
    val screenOpenedAtMs = remember(agent.key.token) { System.currentTimeMillis() }
    val initialPendingIds = remember(agent.key.token) { pending.mapTo(mutableSetOf()) { it.id } }
    val initialTurnIds = remember(agent.key.token) { history.mapTo(mutableSetOf()) { it.id } }
    val soundedTurnIds = remember(agent.key.token) { history.mapTo(mutableSetOf()) { it.id } }
    var lastSoundedPromptFp by remember(agent.key.token) { mutableStateOf(agent.prompt?.fingerprint) }
    var scrollToBottomSignal by remember(agent.key.token) { mutableIntStateOf(0) }

    var busy by remember { mutableStateOf(false) }
    var answerError by remember { mutableStateOf<String?>(null) }
    var sendError by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf<SentAnswer?>(null) }
    val draftState = rememberSaveable(agent.key.token, saver = TextFieldState.Saver) {
        TextFieldState()
    }
    var confirmAlways by remember { mutableStateOf<PromptOption?>(null) }
    // The choice the user just made, shown in the card until the relay reports the change.
    var chosen by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var detailsOpen by remember { mutableStateOf(false) }
    var modelSheetOpen by remember { mutableStateOf(false) }
    var switcherOpen by remember { mutableStateOf(false) }
    val hapticView = rememberHapticView()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val parentAgent = remember(agents, agent) { parentOf(agents, agent) }
    val family = remember(agents, agent.key) { familyForAgent(agents, agent.key) }

    val prompt = agent.prompt
    val locked = busy || isAwaitingUpdate(agent, sent)
    val emptyReply = stringResource(R.string.reply_empty)
    val cancelLabel = stringResource(R.string.cancel_prompt)
    val goingBackLabel = stringResource(R.string.prompt_going_back)
    val codeSubmittedLabel = stringResource(R.string.prompt_code_submitted)
    val style = statusStyle(agent.shownStatus())
    val hostName = hostNameFor(hosts, agent.host)
    val modelEffort = remember(agent.model, agent.effort) {
        formatModelEffort(agent.model, agent.effort)
    }

    // Opening the chat (and every change while it is open) is reading it.
    LaunchedEffect(agent.key, agent.state_change_seq) { actualChatState.markSeen(agent, history) }
    // A message stops being "sent" once its turn arrives; play a soft tone for freshly arrived turns.
    LaunchedEffect(history) {
        actualChatState.reconcileOutbox(agent.key, history)
        var newLiveReply = false
        for (item in history) {
            if (soundedTurnIds.add(item.id)) {
                val completedMs = parseInstant(item.completed_at)?.toEpochMilli() ?: 0L
                if (completedMs >= screenOpenedAtMs - 2_000L && item.response.isNotBlank()) {
                    newLiveReply = true
                }
            }
        }
        if (newLiveReply) {
            sounds?.play(ConversationSound.MESSAGE_RECEIVED)
        }
    }
    // Tactile delivery confirmation while the user is looking at this chat (sound plays app-wide).
    LaunchedEffect(outboxDispatcher, agent.key) {
        outboxDispatcher?.events?.collect { event ->
            when (event) {
                is OutboxEvent.Accepted -> if (event.agent == agent.key) MobileHaptics.delivered(hapticView)
                is OutboxEvent.Delivered -> if (event.agent == agent.key) MobileHaptics.delivered(hapticView)
                is OutboxEvent.Failed -> if (event.agent == agent.key) MobileHaptics.reject(hapticView)
            }
        }
    }
    // An error belongs to the prompt it was about; chime calmly when a new prompt arrives live.
    LaunchedEffect(prompt?.fingerprint) {
        answerError = null
        chosen = null
        val fp = prompt?.fingerprint
        if (fp != null && fp != lastSoundedPromptFp) {
            sounds?.play(ConversationSound.PROMPT_ARRIVED)
            MobileHaptics.tick(hapticView)
        }
        lastSoundedPromptFp = fp
    }

    fun run(
        block: suspend () -> Result<Unit>,
        report: (String?) -> Unit,
        onOk: () -> Unit = {}
    ) {
        scope.launch {
            busy = true
            report(null)
            block().fold(
                onSuccess = { onOk() },
                onFailure = { throwable ->
                    val feedback = commandErrorFeedback(throwable)
                    report(feedback.message)
                }
            )
            busy = false
        }
    }

    fun answer(option: PromptOption, waiting: PendingPrompt) {
        val seq = agent.state_change_seq
        if (option.role == "deny") MobileHaptics.reject(hapticView) else MobileHaptics.confirm(hapticView)
        run(
            block = { RelayRepository.answer(agent.key, option.id, seq, waiting.fingerprint) },
            report = { answerError = it }
        ) {
            sent = SentAnswer(agent.pane_id, seq, waiting.fingerprint, agent.host)
            chosen = option.label.ifBlank { option.id }
        }
    }

    fun answerMultiSelect(optionIds: List<String>, waiting: PendingPrompt) {
        val seq = agent.state_change_seq
        MobileHaptics.confirm(hapticView)
        val labels = waiting.options.filter { it.id in optionIds }.map { it.label.ifBlank { it.id } }
        run(
            block = { RelayRepository.answerOptions(agent.key, optionIds, seq, waiting.fingerprint) },
            report = { answerError = it }
        ) {
            sent = SentAnswer(agent.pane_id, seq, waiting.fingerprint, agent.host)
            chosen = labels.joinToString(", ")
        }
    }

    fun answerAuthText(text: String, waiting: PendingPrompt) {
        val seq = agent.state_change_seq
        MobileHaptics.confirm(hapticView)
        run(
            block = { RelayRepository.answerText(agent.key, text, seq, waiting.fingerprint) },
            report = { answerError = it }
        ) {
            sent = SentAnswer(agent.pane_id, seq, waiting.fingerprint, agent.host)
            // Never echo the submitted authorization code / API key in UI state (ADR-0008).
            chosen = codeSubmittedLabel
        }
    }

    fun navigatePromptBack(waiting: PendingPrompt) {
        val seq = agent.state_change_seq
        MobileHaptics.tick(hapticView)
        run(
            block = { RelayRepository.navigatePrompt(agent.key, "back", seq, waiting.fingerprint) },
            report = { answerError = it }
        ) {
            sent = SentAnswer(agent.pane_id, seq, waiting.fingerprint, agent.host)
            chosen = goingBackLabel
        }
    }

    fun cancelPrompt(waiting: PendingPrompt) {
        val seq = agent.state_change_seq
        MobileHaptics.reject(hapticView)
        run(
            block = { RelayRepository.cancel(agent.key, seq, waiting.fingerprint) },
            report = { answerError = it }
        ) {
            sent = SentAnswer(agent.pane_id, seq, waiting.fingerprint, agent.host)
            chosen = cancelLabel
        }
    }

    fun sendText(raw: String, clearDraft: Boolean) {
        if (prompt != null) return
        val text = replyToSend(raw)
        if (text == null) {
            sendError = emptyReply
            return
        }
        sendError = null
        if (clearDraft) draftState.clearText()
        focusManager.clearFocus()
        keyboardController?.hide()
        MobileHaptics.send(hapticView)
        scrollToBottomSignal++
        if (outboxDispatcher != null) {
            outboxDispatcher.send(agent.key, text, agent.state_change_seq)
        } else {
            run(
                block = { RelayRepository.prompt(agent.key, text, agent.state_change_seq) },
                report = { sendError = it }
            ) {
                actualChatState.addOutbox(agent.key, text, status = OutboxStatus.DELIVERED)
            }
        }
    }

    fun send() = sendText(draftState.text.toString(), clearDraft = true)

    val historyEntries = remember(history, pending) {
        chatEntries(
            history = history,
            hasPrompt = false,
            working = false,
            pending = pending
        )
    }
    val waitingOnBackground = agent.waitingOnBackground() > 0
    val liveTail = remember(prompt, agent.status, waitingOnBackground, agent.steps) {
        liveTailFor(
            prompt = prompt,
            working = agent.status == "working",
            waitingOnBackground = waitingOnBackground,
            steps = agent.steps
        )
    }
    val info = agentInfoLines(agent)
    val itemCount = historyEntries.size +
        (if (liveTail != LiveTail.None) 1 else 0) +
        (if (info.isEmpty()) 0 else 1)
    var unseenWhileUp by remember { mutableStateOf(0) }

    val visibleNotice = rememberGracedNotice(notice)

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        // MD3 tonal canvas role (ADR-0001): gives clear separation behind incoming and outgoing bubbles.
        containerColor = chatCanvasColor(),
        floatingActionButton = {
            // WhatsApp's floating down-chevron pill: it appears when the owner has scrolled up,
            // carries a count badge if new turns arrived while up, and takes them to the latest.
            AnimatedVisibility(
                visible = listState.canScrollForward,
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut()
            ) {
                val latestInteraction = remember { MutableInteractionSource() }
                Box(modifier = Modifier.pressScale(latestInteraction, 0.88f)) {
                    Surface(
                        onClick = {
                            MobileHaptics.tick(hapticView)
                            unseenWhileUp = 0
                            scope.launch {
                                val total = listState.layoutInfo.totalItemsCount
                                if (total > 0) {
                                    listState.animateScrollToItem(total - 1, Int.MAX_VALUE)
                                    listState.scrollToExactBottom(total)
                                }
                            }
                        },
                        interactionSource = latestInteraction,
                        modifier = Modifier.size(40.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shadowElevation = 4.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.chat_latest),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (unseenWhileUp > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-4).dp)
                                .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (unseenWhileUp > 99) "99+" else unseenWhileUp.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    val profileInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .offset(x = (-8).dp)
                            .pressScale(profileInteraction, 0.96f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(
                                interactionSource = profileInteraction,
                                indication = null
                            ) {
                                MobileHaptics.tick(hapticView)
                                detailsOpen = true
                            }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AgentAvatar(
                            agent,
                            size = 36.dp,
                            modifier = sharedFace(agent.key.token, sharedScope, visibilityScope)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = agent.label.ifBlank { agentDisplayName(agent.agent) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = listOfNotNull(
                                    parentAgent?.label?.takeIf { it.isNotBlank() },
                                    stringResource(style.label)
                                        .takeIf { it.isNotBlank() && agent.status != "idle" && agent.status != "done" },
                                    modelEffort,
                                    hostName
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (agent.status == "idle" || agent.status == "done") {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    style.accent
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (family != null && family.isCommunity) {
                        IconButton(onClick = {
                            MobileHaptics.tick(hapticView)
                            switcherOpen = true
                        }) {
                            CommunityAvatar(
                                agent = family.parent,
                                size = 28.dp,
                                statusOverride = familyMostUrgentStatus(family)
                            )
                        }
                    }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more_options))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.mark_read)) },
                            onClick = {
                                menuOpen = false
                                onMarkRead()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (chatSnapshot.isMuted(agent.key)) {
                                            R.string.chat_unmute
                                        } else {
                                            R.string.chat_mute
                                        }
                                    )
                                )
                            },
                            onClick = {
                                menuOpen = false
                                val token = agent.key.token
                                if (chatSnapshot.isMuted(agent.key)) {
                                    actualChatState.unmute(token)
                                } else {
                                    actualChatState.mute(token, agent.label.ifBlank { agent.agent })
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_model_effort)) },
                            onClick = {
                                menuOpen = false
                                modelSheetOpen = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_details)) },
                            onClick = {
                                menuOpen = false
                                detailsOpen = true
                            }
                        )
                    }
                }
            )
        },
        bottomBar = {
            ChatComposer(
                draftState = draftState,
                onDraftEdited = { if (sendError != null) sendError = null },
                busy = false,
                waiting = prompt != null,
                error = sendError,
                onSendDraft = ::send,
                onSendVoiceText = { dictated -> sendText(dictated, clearDraft = false) }
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            DevDoodlesWallpaper(Modifier.matchParentSize())
            Column(Modifier.fillMaxSize()) {
                AnimatedVisibility(visible = visibleNotice != null) {
                    visibleNotice?.let { ConnectionStrip(it) }
                }
                Box(Modifier.fillMaxSize()) {
                    Conversation(
                        listState = listState,
                        entries = historyEntries,
                        liveTail = liveTail,
                        info = info,
                        agent = agent,
                        agents = agents,
                        activePromptFingerprint = prompt?.fingerprint,
                        locked = locked,
                        chosen = chosen,
                        answerError = answerError,
                        itemCount = itemCount,
                        scrollToBottomSignal = scrollToBottomSignal,
                        screenOpenedAtMs = screenOpenedAtMs,
                        initialPendingIds = initialPendingIds,
                        initialTurnIds = initialTurnIds,
                        modifier = Modifier.fillMaxSize(),
                        onUnseenChange = { unseenWhileUp = it },
                        onOpenChat = onOpenChat,
                        onRetryPending = { msg ->
                            MobileHaptics.send(hapticView)
                            outboxDispatcher?.retry(agent.key, msg.id, agent.state_change_seq)
                        },
                        onDiscardPending = { msg ->
                            MobileHaptics.tick(hapticView)
                            outboxDispatcher?.discard(agent.key, msg.id)
                        },
                        onOption = { option ->
                            if (option.needsConfirmation()) confirmAlways = option
                            else prompt?.let { answer(option, it) }
                        },
                        machineName = hostName.orEmpty(),
                        onMultiSelect = { optionIds ->
                            prompt?.let { answerMultiSelect(optionIds, it) }
                        },
                        onAuthText = { text ->
                            prompt?.let { answerAuthText(text, it) }
                        },
                        onNavigateBack = {
                            prompt?.let { navigatePromptBack(it) }
                        },
                        onCancel = { prompt?.let { cancelPrompt(it) } }
                    )
                    androidx.compose.animation.AnimatedVisibility(
                        visible = historyEntries.isEmpty() && info.isEmpty() && liveTail == LiveTail.None,
                        enter = fadeIn(tween(180, delayMillis = 160)),
                        exit = fadeOut(tween(100)),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Text(
                            stringResource(R.string.chat_no_messages),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (switcherOpen && family != null && family.isCommunity) {
        SessionSwitcherSheet(
            family = family,
            currentKey = agent.key,
            onDismiss = { switcherOpen = false },
            onSelect = { targetKey ->
                switcherOpen = false
                if (targetKey != agent.key) onOpenChat(targetKey)
            }
        )
    }

    if (modelSheetOpen) {
        ModelEffortSheet(
            agent = agent,
            onDismiss = { modelSheetOpen = false }
        )
    }

    if (detailsOpen) {
        ModalBottomSheet(onDismissRequest = { detailsOpen = false }) {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text(
                    text = agent.label.ifBlank { agent.agent },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                )
                info.forEach {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                ChatOptionsSheet(
                    agent = agent,
                    chatStore = chatStore,
                    chatState = actualChatState,
                    pinned = chatSnapshot.isPinned(agent.key),
                    muted = chatSnapshot.isMuted(agent.key),
                    onDismiss = { detailsOpen = false },
                    onMarkRead = {
                        actualChatState.markRead(agent.key, agent.state_change_seq)
                        onMarkRead()
                        detailsOpen = false
                    },
                    onMarkUnread = {
                        actualChatState.markUnread(agent.key)
                        detailsOpen = false
                    }
                )
            }
        }
    }

    confirmAlways?.let { option ->
        AlertDialog(
            onDismissRequest = { confirmAlways = null },
            title = { Text(stringResource(R.string.confirm_always_title)) },
            text = { Text(stringResource(R.string.confirm_always_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmAlways = null
                    prompt?.let { answer(option, it) }
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmAlways = null }) { Text(stringResource(R.string.cancel_prompt)) }
            }
        )
    }
}

@Composable
private fun Conversation(
    listState: LazyListState,
    entries: List<ChatEntry>,
    liveTail: LiveTail,
    info: List<String>,
    agent: AgentState,
    agents: List<AgentState>,
    activePromptFingerprint: String?,
    locked: Boolean,
    chosen: String?,
    answerError: String?,
    itemCount: Int,
    scrollToBottomSignal: Int,
    screenOpenedAtMs: Long,
    initialPendingIds: Set<String>,
    initialTurnIds: Set<String>,
    modifier: Modifier,
    onUnseenChange: (Int) -> Unit,
    onOpenChat: (AgentKey) -> Unit,
    onRetryPending: (PendingMessage) -> Unit,
    onDiscardPending: (PendingMessage) -> Unit,
    onOption: (PromptOption) -> Unit,
    machineName: String,
    onMultiSelect: (List<String>) -> Unit,
    onAuthText: (String) -> Unit,
    onNavigateBack: () -> Unit,
    onCancel: () -> Unit
) {
    // The turns are in the order they happened, so a new turn is *appended* at the end: the list
    // grows downwards and the view stays where the owner is. (A reversed list would prepend the
    // newest turn, and the list would then jump to the middle of the conversation.)

    // Whether the owner has scrolled up to read the past. Only their own gesture sets it: the
    // app's scrolls and the history arriving are not theirs.
    var ownerScrolledUp by remember { mutableStateOf(false) }
    var stickyScrollActive by remember { mutableStateOf(false) }
    var userScrollTick by remember { mutableIntStateOf(0) }
    var lastCount by remember { mutableStateOf(itemCount) }
    var unseen by remember { mutableStateOf(0) }
    val userScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    ownerScrolledUp = true
                    if (available.y != 0f) {
                        userScrollTick++
                    }
                }
                return Offset.Zero
            }
        }
    }
    // Show the floating top date pill while the user scrolls, then fade it out 1 s after scroll stops.
    LaunchedEffect(userScrollTick) {
        if (userScrollTick == 0) return@LaunchedEffect
        stickyScrollActive = true
        snapshotFlow { listState.isScrollInProgress }.first { !it }
        delay(STICKY_DAY_HIDE_DELAY_MS)
        stickyScrollActive = false
    }
    // Back at the newest message, the owner follows the conversation again.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling && !listState.canScrollForward) {
                ownerScrolledUp = false
                unseen = 0
                onUnseenChange(0)
            }
        }
    }

    // The chat opens at the exact bottom pixel of the newest message, and new turns keep it there.
    // Includes the persistent live-tail and bottom-anchor items so tall final bubbles never stop at
    // their top edge, and re-settles across layout frames as markdown blocks finish measuring.
    val totalWithAnchor = (if (info.isNotEmpty()) 1 else 0) + entries.size + 2
    val tailKey = liveTail.contentKey.takeIf { liveTail != LiveTail.None } ?: entries.lastOrNull()?.key()
    LaunchedEffect(itemCount, tailKey) {
        if (itemCount <= 0) {
            lastCount = 0
            return@LaunchedEffect
        }
        if (!ownerScrolledUp) {
            listState.scrollToExactBottom(totalWithAnchor) { !ownerScrolledUp }
            unseen = 0
            onUnseenChange(0)
        } else if (itemCount > lastCount) {
            unseen += (itemCount - lastCount)
            onUnseenChange(unseen)
        }
        lastCount = itemCount
    }

    // Sending a message always brings the conversation back to the newest bubble.
    LaunchedEffect(scrollToBottomSignal) {
        if (scrollToBottomSignal > 0 && itemCount > 0) {
            ownerScrolledUp = false
            stickyScrollActive = false
            unseen = 0
            onUnseenChange(0)
            listState.scrollToExactBottom(totalWithAnchor)
        }
    }

    // Keep the newest message anchored above the composer when the soft keyboard opens.
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(imeBottom) {
        if (imeBottom > 0 && !ownerScrolledUp && itemCount > 0) {
            listState.scrollToExactBottom(totalWithAnchor) { !ownerScrolledUp }
        }
    }

    val stickyState by remember(entries, info) {
        derivedStateOf {
            stickyDayAt(
                entries = entries,
                firstVisibleIndex = listState.firstVisibleItemIndex,
                hasInfoHeader = info.isNotEmpty()
            )
        }
    }
    val stickyVisible by remember {
        derivedStateOf {
            val s = stickyState
            stickyScrollActive && s != null &&
                !(s.isDaySeparatorAtTop && listState.firstVisibleItemScrollOffset == 0)
        }
    }
    var displayedStickyDate by remember { mutableStateOf<LocalDate?>(null) }
    LaunchedEffect(stickyState?.date) {
        stickyState?.date?.let { displayedStickyDate = it }
    }

    Box(modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().nestedScroll(userScroll),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (info.isNotEmpty()) {
                item(key = "info") {
                    AgentInfo(info)
                    Spacer(Modifier.height(4.dp))
                }
            }
            entries.forEachIndexed { index, entry ->
                val prev = entries.getOrNull(index - 1)
                val prevIsNoticeResponse = prev is ChatEntry.Turn &&
                    (prev.item.response_kind == "error" || prev.item.response_kind == "system")
                val prevEndedWithAgent = (prev is ChatEntry.Turn && !prevIsNoticeResponse) ||
                    prev is ChatEntry.Prompt || prev is ChatEntry.Working
                val prevEndedWithUser = prev is ChatEntry.Pending
                val hasOwnerQuery = entry is ChatEntry.Turn && !entry.item.query.isNullOrBlank() && entry.item.query_sender == null
                val hasPeerQuery = entry is ChatEntry.Turn && !entry.item.query.isNullOrBlank() && entry.item.query_sender != null
                val startsWithUser = hasOwnerQuery || entry is ChatEntry.Pending
                val startsWithAgent = (entry is ChatEntry.Turn && !hasOwnerQuery) ||
                    entry is ChatEntry.Prompt || entry is ChatEntry.Working
                val senderSwitched = (prevEndedWithAgent && startsWithUser) || (prevEndedWithUser && startsWithAgent)
                item(key = entry.key()) {
                    // fadeOutSpec = null: transient items swapped in place (Pending -> Turn) must not
                    // leave disappearing GraphicsLayers drawn behind their replacements.
                    Box(
                        Modifier
                            .animateItem(
                                fadeInSpec = tween(160),
                                placementSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                fadeOutSpec = null
                            )
                            .padding(top = if (senderSwitched || hasPeerQuery) 6.dp else 0.dp)
                    ) {
                        when (entry) {
                            is ChatEntry.Day -> DaySeparator(entry.date)
                            is ChatEntry.Turn -> {
                                val completedMs = parseInstant(entry.item.completed_at)?.toEpochMilli() ?: 0L
                                val isLiveArrival = entry.item.id !in initialTurnIds &&
                                    completedMs >= screenOpenedAtMs - 2_000L
                                IncomingBubbleEntrance(animate = isLiveArrival) {
                                    TurnRow(
                                        item = entry.item,
                                        currentHost = agent.host,
                                        agents = agents,
                                        firstQueryInGroup = !prevEndedWithUser,
                                        firstAnswerInGroup = !entry.item.query.isNullOrBlank() || !prevEndedWithAgent,
                                        onOpenChat = onOpenChat
                                    )
                                }
                            }
                            is ChatEntry.Pending -> OutgoingBubbleEntrance(
                                animate = entry.message.id !in initialPendingIds
                            ) {
                                SentBubble(
                                    message = entry.message,
                                    showTail = !prevEndedWithUser,
                                    onRetry = { onRetryPending(entry.message) },
                                    onDiscard = { onDiscardPending(entry.message) }
                                )
                            }
                            ChatEntry.Prompt, ChatEntry.Working -> Unit
                        }
                    }
                }
            }
            item(key = "live-tail") {
                val prev = entries.lastOrNull()
                val prevEndedWithAgent = prev is ChatEntry.Turn &&
                    prev.item.response_kind != "error" && prev.item.response_kind != "system"
                val prevEndedWithUser = prev is ChatEntry.Pending
                LiveTailSlot(
                    tail = liveTail,
                    activePromptFingerprint = activePromptFingerprint,
                    locked = locked,
                    chosen = chosen,
                    answerError = answerError,
                    machineName = machineName,
                    showTail = !prevEndedWithAgent,
                    topPadding = if (prevEndedWithUser) 6.dp else 0.dp,
                    onOption = onOption,
                    onMultiSelect = onMultiSelect,
                    onAuthText = onAuthText,
                    onNavigateBack = onNavigateBack,
                    onCancel = onCancel
                )
            }
            item(key = "bottom-anchor") {
                Spacer(Modifier.height(1.dp))
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = stickyVisible && displayedStickyDate != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
        ) {
            displayedStickyDate?.let { date ->
                ChatNoticePill(
                    text = chatDayText(chatDay(date, LocalDate.now())),
                    kind = ChatNoticeKind.DATE
                )
            }
        }
    }
}

private val GenieDismissEasing = CubicBezierEasing(0.36f, 0.0f, 0.22f, 1.0f)
private const val GENIE_DISMISS_MS = 270
private val AgentTailOrigin = TransformOrigin(0.06f, 0.08f)

/**
 * Single persistent tail slot for Prompt and Working states. Sequencing exit and enter inside one
 * AnimatedContent prevents Working from ever drawing on top of a dismissing Prompt, and lets a
 * resolved Prompt perform a smooth genie-tuck dismissal into the upper-left corner where the
 * incoming bubble tail and Working/Waiting indicator live.
 */
@Composable
private fun LiveTailSlot(
    tail: LiveTail,
    activePromptFingerprint: String?,
    locked: Boolean,
    chosen: String?,
    answerError: String?,
    machineName: String,
    showTail: Boolean,
    topPadding: Dp,
    onOption: (PromptOption) -> Unit,
    onMultiSelect: (List<String>) -> Unit,
    onAuthText: (String) -> Unit,
    onNavigateBack: () -> Unit,
    onCancel: () -> Unit
) {
    AnimatedContent(
        targetState = tail,
        contentKey = { it.contentKey },
        modifier = Modifier.fillMaxWidth(),
        transitionSpec = {
            val fromPrompt = initialState is LiveTail.Prompt
            val toPrompt = targetState is LiveTail.Prompt
            val enter = when {
                fromPrompt && toPrompt -> {
                    fadeIn(tween(170, delayMillis = 90)) +
                        slideInHorizontally(tween(200, delayMillis = 90)) { it / 12 }
                }
                fromPrompt && targetState is LiveTail.Working -> {
                    // Wait for the prompt's genie tuck to dissolve before emerging Working from the
                    // exact upper-left corner the prompt tucked into.
                    fadeIn(tween(180, delayMillis = 200)) +
                        scaleIn(
                            initialScale = 0.84f,
                            transformOrigin = AgentTailOrigin,
                            animationSpec = tween(210, delayMillis = 200)
                        )
                }
                toPrompt -> {
                    fadeIn(tween(180)) +
                        scaleIn(
                            initialScale = 0.90f,
                            transformOrigin = AgentTailOrigin,
                            animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f)
                        ) +
                        slideInVertically(
                            spring(dampingRatio = 0.84f, stiffness = 420f)
                        ) { it / 5 }
                }
                targetState is LiveTail.Working -> {
                    fadeIn(tween(160)) +
                        scaleIn(
                            initialScale = 0.92f,
                            transformOrigin = AgentTailOrigin,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 440f)
                        ) +
                        slideInVertically(
                            spring(dampingRatio = 0.86f, stiffness = 440f)
                        ) { it / 3 }
                }
                else -> EnterTransition.None
            }
            val exit = when {
                fromPrompt && toPrompt -> {
                    fadeOut(tween(110)) + slideOutHorizontally(tween(130)) { -it / 12 }
                }
                fromPrompt -> ExitTransition.KeepUntilTransitionsFinished
                initialState is LiveTail.Working -> {
                    fadeOut(tween(130)) +
                        scaleOut(
                            targetScale = 0.90f,
                            transformOrigin = AgentTailOrigin,
                            animationSpec = tween(130)
                        )
                }
                else -> ExitTransition.None
            }
            (enter togetherWith exit).using(
                SizeTransform(
                    clip = false,
                    sizeAnimationSpec = { _, _ ->
                        val duration = when {
                            fromPrompt && targetState is LiveTail.Working -> 300
                            fromPrompt && !toPrompt -> GENIE_DISMISS_MS
                            else -> 220
                        }
                        tween(durationMillis = duration, easing = FastOutSlowInEasing)
                    }
                )
            )
        },
        label = "live-tail"
    ) { current ->
        when (current) {
            LiveTail.None -> Spacer(Modifier.fillMaxWidth().height(0.dp))
            is LiveTail.Working -> {
                Box(Modifier.padding(top = topPadding)) {
                    WorkingBubble(
                        waiting = current.waitingOnBackground,
                        steps = current.steps,
                        showTail = showTail
                    )
                }
            }
            is LiveTail.Prompt -> {
                val isCurrentPrompt = current.prompt.fingerprint == activePromptFingerprint
                var lastChosen by remember(current.prompt.fingerprint) { mutableStateOf<String?>(null) }
                if (isCurrentPrompt && chosen != null) {
                    lastChosen = chosen
                }
                val shownChosen = if (isCurrentPrompt) chosen else lastChosen
                val shownError = if (isCurrentPrompt) answerError else null

                // Latch whether this prompt is dismissing via genie tuck (to None/Working) vs
                // stepping horizontally to a follow-up Prompt, so a new prompt arriving mid-tuck
                // cannot reverse an already-exiting card back into view.
                var useGenieExit by remember(current.prompt.fingerprint) { mutableStateOf<Boolean?>(null) }
                if (transition.targetState == EnterExitState.Visible) {
                    useGenieExit = null
                } else if (transition.targetState == EnterExitState.PostExit && useGenieExit == null) {
                    useGenieExit = tail !is LiveTail.Prompt
                }

                val dismissProgress by transition.animateFloat(
                    transitionSpec = {
                        tween(durationMillis = GENIE_DISMISS_MS, easing = GenieDismissEasing)
                    },
                    label = "prompt-genie-dismiss"
                ) { enterExit ->
                    if (enterExit == EnterExitState.PostExit && useGenieExit == true) 1f else 0f
                }

                val density = LocalDensity.current
                val pullXPx = with(density) { 10.dp.toPx() }
                val pullYPx = with(density) { 14.dp.toPx() }

                Box(
                    modifier = Modifier
                        .padding(top = topPadding)
                        .graphicsLayer {
                            if (dismissProgress > 0f) {
                                val t = genieDismissTransform(dismissProgress)
                                transformOrigin = AgentTailOrigin
                                scaleX = t.scaleX
                                scaleY = t.scaleY
                                rotationX = t.rotationX
                                rotationY = t.rotationY
                                rotationZ = t.rotationZ
                                cameraDistance = 12f
                                translationX = -pullXPx * t.translationFraction
                                translationY = -pullYPx * t.translationFraction
                                alpha = t.alpha
                            }
                        }
                ) {
                    Bubble(
                        mine = false,
                        showTail = showTail,
                        container = agentBubbleColor()
                    ) {
                        PromptPanel(
                            prompt = current.prompt,
                            locked = locked || !isCurrentPrompt,
                            onOption = onOption,
                            onCancel = onCancel,
                            machineName = machineName,
                            onMultiSelect = onMultiSelect,
                            onAuthText = onAuthText,
                            onNavigateBack = onNavigateBack
                        )
                        shownChosen?.let {
                            Row(
                                modifier = Modifier.padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.8.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = if (it == stringResource(R.string.prompt_going_back)) {
                                        it
                                    } else {
                                        stringResource(R.string.prompt_chosen, it)
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                        shownError?.let {
                            Text(
                                text = it,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Scrolls to the very bottom pixel of the list, re-checking across layout frames so newly composed
 * tall markdown bubbles cannot leave the viewport several messages above the real end.
 */
private suspend fun LazyListState.scrollToExactBottom(
    expectedItems: Int,
    shouldContinue: () -> Boolean = { true }
) {
    repeat(6) {
        if (!shouldContinue()) return
        val total = maxOf(layoutInfo.totalItemsCount, expectedItems)
        if (total > 0) {
            scrollToItem(total - 1, Int.MAX_VALUE)
        }
        withFrameNanos {}
        if (layoutInfo.totalItemsCount >= expectedItems && !canScrollForward) return
    }
}

/** A stable key for an entry, so a new turn does not rebuild the ones around it. */
private fun ChatEntry.key(): String = when (this) {
    is ChatEntry.Day -> "day-$date"
    is ChatEntry.Turn -> "turn-${item.id}"
    is ChatEntry.Pending -> "pending-${message.id}"
    ChatEntry.Prompt -> "prompt"
    ChatEntry.Working -> "working"
}

@Composable
private fun TurnRow(
    item: HistoryItem,
    currentHost: String = "",
    agents: List<AgentState> = emptyList(),
    firstQueryInGroup: Boolean = true,
    firstAnswerInGroup: Boolean = true,
    onOpenChat: (AgentKey) -> Unit = {}
) {
    val query = item.query?.takeIf { it.isNotBlank() }
    val sender = item.query_sender
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        if (query != null) {
            when {
                sender == null -> QueryBubble(query, item.asked_at, showTail = firstQueryInGroup)
                sender.kind == "system" -> NoticeRow(
                    itemId = "${item.id}-q",
                    text = query,
                    kind = ChatNoticeKind.SYSTEM
                )
                else -> PeerMessageCard(
                    itemId = item.id,
                    text = query,
                    sender = sender,
                    askedAt = item.asked_at,
                    peerAgent = resolvePeerAgent(sender, item.host.ifBlank { currentHost }, agents),
                    onOpenPeer = onOpenChat
                )
            }
        }
        when (item.response_kind) {
            "error" -> if (item.response.isNotBlank()) {
                NoticeRow(itemId = "${item.id}-r", text = item.response, kind = ChatNoticeKind.ERROR)
            }
            "system" -> if (item.response.isNotBlank()) {
                NoticeRow(itemId = "${item.id}-r", text = item.response, kind = ChatNoticeKind.SYSTEM)
            }
            else -> AnswerBubble(item, showTail = firstAnswerInGroup)
        }
    }
}

private const val STICKY_DAY_HIDE_DELAY_MS = 1_000L

/** Semantic kind of a centered in-chat notice pill; currently all kinds share one neutral style. */
private enum class ChatNoticeKind { DATE, SYSTEM, ERROR }

@Composable
private fun NoticeRow(
    itemId: String,
    text: String,
    kind: ChatNoticeKind
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        ChatNoticePill(
            text = text,
            kind = kind,
            itemId = itemId,
            expandable = true
        )
    }
}

@Composable
private fun ChatNoticePill(
    text: String,
    kind: ChatNoticeKind,
    itemId: String? = null,
    expandable: Boolean = false
) {
    var expanded by remember(itemId ?: text) { mutableStateOf(false) }
    var hasOverflow by remember(itemId ?: text) { mutableStateOf(false) }
    // Dates, system events, and errors intentionally share the same neutral WhatsApp pill look for
    // now; per-kind tinting can branch on `kind` here without touching call sites.
    val container = when (kind) {
        ChatNoticeKind.DATE, ChatNoticeKind.SYSTEM, ChatNoticeKind.ERROR -> agentBubbleColor()
    }
    val contentColor = when (kind) {
        ChatNoticeKind.DATE, ChatNoticeKind.SYSTEM, ChatNoticeKind.ERROR ->
            MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = container,
        shadowElevation = 1.dp,
        modifier = Modifier.widthIn(max = BUBBLE_MAX_WIDTH)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            textAlign = TextAlign.Center,
            maxLines = if (!expandable || expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { result ->
                if (expandable && !expanded) {
                    hasOverflow = result.hasVisualOverflow
                }
            },
            modifier = Modifier
                .animateContentSize()
                .then(
                    if (expandable && (hasOverflow || expanded)) {
                        Modifier.clickable { expanded = !expanded }
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 12.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun PeerMessageCard(
    itemId: String,
    text: String,
    sender: QuerySender,
    askedAt: String?,
    peerAgent: AgentState?,
    onOpenPeer: (AgentKey) -> Unit
) {
    var expanded by remember(itemId) { mutableStateOf(false) }
    var hasOverflow by remember(itemId) { mutableStateOf(false) }
    val stamp = chatStampText(chatStamp(askedAt.orEmpty(), Instant.now()))
    val displayLabel = peerAgent?.label?.takeIf { it.isNotBlank() }
        ?: sender.label?.takeIf { it.isNotBlank() }
        ?: sender.pane_id?.takeIf { it.isNotBlank() }
        ?: sender.kind.ifBlank { "agent" }
    val brand = remember(peerAgent?.agent) { agentBrand(peerAgent?.agent.orEmpty()) }
    val canNavigate = peerAgent != null
    val contentColor = MaterialTheme.colorScheme.onSurface
    val accentColor = MaterialTheme.colorScheme.tertiary

    Bubble(
        mine = false,
        showTail = true,
        container = peerBubbleColor()
    ) {
        Column(
            modifier = Modifier
                .animateContentSize()
                .clickable { expanded = !expanded },
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .then(
                        if (peerAgent != null) {
                            Modifier.clickable { onOpenPeer(peerAgent.key) }
                        } else {
                            Modifier
                        }
                    )
                    .padding(vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    painter = painterResource(brand.icon),
                    contentDescription = null,
                    tint = if (canNavigate) accentColor else contentColor.copy(alpha = 0.8f),
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = stringResource(R.string.chat_from_peer, displayLabel),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (canNavigate) accentColor else contentColor.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (canNavigate) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Text(
                text = linkifiedText(text),
                style = MaterialTheme.typography.bodyLarge,
                color = contentColor,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { result ->
                    if (!expanded) {
                        hasOverflow = result.hasVisualOverflow
                    }
                }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasOverflow || expanded) {
                    Text(
                        text = stringResource(if (expanded) R.string.chat_show_less else R.string.chat_show_more),
                        style = MaterialTheme.typography.labelLarge,
                        color = accentColor,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                if (stamp.isNotEmpty()) {
                    Text(
                        text = stamp,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                        color = contentColor.copy(alpha = 0.72f)
                    )
                }
            }
        }
    }
}

@Composable
private fun QueryBubble(text: String, askedAt: String?, showTail: Boolean = true) {
    val stamp = chatStampText(chatStamp(askedAt.orEmpty(), Instant.now()))
    val compact = text.length <= 28 && !text.contains('\n')
    val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    val annotated = linkifiedText(text, linkColor = contentColor)
    Bubble(mine = true, showTail = showTail, container = MaterialTheme.colorScheme.primaryContainer) {
        if (compact) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    annotated,
                    style = MaterialTheme.typography.bodyLarge,
                    color = contentColor
                )
                QueryStamp(stamp, delivery = MessageDeliveryState.COMPLETED)
            }
        } else {
            Text(
                annotated,
                style = MaterialTheme.typography.bodyLarge,
                color = contentColor
            )
            Box(Modifier.align(Alignment.End)) {
                QueryStamp(stamp, delivery = MessageDeliveryState.COMPLETED)
            }
        }
    }
}

private enum class MessageDeliveryState {
    /** Still on the phone (in-flight HTTP or phone offline): clock icon. */
    PENDING,
    /** Sent from phone and accepted by the relay cloud, not yet arrived on agent session: single check. */
    SENT_TO_RELAY,
    /** Arrived on the agent session (confirmed by bridge + herdr-core): double check (neutral). */
    DELIVERED_TO_AGENT,
    /** Agent completed the turn (recorded in transcript history): double check (primary accent). */
    COMPLETED,
    /** Non-transient failure; user can retry or discard. */
    FAILED
}

@Composable
private fun QueryStamp(
    stamp: String,
    delivery: MessageDeliveryState,
    queuedOffline: Boolean = false
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (stamp.isNotEmpty()) {
            Text(
                text = stamp,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
            )
        }
        AnimatedContent(
            targetState = delivery,
            transitionSpec = {
                (scaleIn(
                    initialScale = 0.45f,
                    animationSpec = spring(dampingRatio = 0.55f, stiffness = 520f)
                ) + fadeIn(tween(120))) togetherWith (scaleOut(
                    targetScale = 0.45f,
                    animationSpec = tween(90)
                ) + fadeOut(tween(90)))
            },
            label = "delivery-status-icon"
        ) { state ->
            when (state) {
                MessageDeliveryState.PENDING -> Icon(
                    Icons.Outlined.Schedule,
                    contentDescription = stringResource(
                        if (queuedOffline) R.string.chat_queued else R.string.chat_sending
                    ),
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f)
                )
                MessageDeliveryState.SENT_TO_RELAY -> Icon(
                    Icons.Filled.Check,
                    contentDescription = stringResource(R.string.chat_sent),
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                )
                MessageDeliveryState.DELIVERED_TO_AGENT -> Icon(
                    Icons.Filled.DoneAll,
                    contentDescription = stringResource(R.string.chat_delivered),
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                )
                MessageDeliveryState.COMPLETED -> Icon(
                    Icons.Filled.DoneAll,
                    contentDescription = stringResource(R.string.chat_delivered),
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                MessageDeliveryState.FAILED -> Icon(
                    Icons.Filled.ErrorOutline,
                    contentDescription = stringResource(R.string.chat_send_failed),
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun AnswerBubble(item: HistoryItem, showTail: Boolean = true) {
    // Cumulative "Read more": starts around 1,200 chars, reveals +2,500 chars per tap on clean
    // block/line boundaries, disappears at 100%, and resets when leaving the chat (ADR-0001).
    val blocks = remember(item.id) { readerBlocks(item.response, item.source) }
    var charLimit by remember(item.id) { mutableIntStateOf(INITIAL_READ_MORE_CHARS) }
    val shortened = remember(blocks, charLimit) { truncateBlocks(blocks, charLimit) }
    val screenTruncated = remember(item.id, item.response, charLimit) {
        if (item.source == "screen") truncateScreenText(item.response, charLimit) else null
    }
    val hasMore = if (item.source == "screen") screenTruncated?.truncated == true else shortened.truncated

    Bubble(
        mine = false,
        showTail = showTail,
        container = agentBubbleColor()
    ) {
        if (item.source == "screen") {
            SelectionContainer {
                Text(
                    text = linkifiedText(screenTruncated?.text.orEmpty()),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        } else {
            SelectionContainer {
                MarkdownBlocks(shortened.blocks)
            }
        }
        // Bottom row: "Read more" on the left (when truncated) and source + timestamp on the right.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (hasMore) {
                Text(
                    text = stringResource(R.string.chat_read_more),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { charLimit += READ_MORE_STEP_CHARS }
                        .padding(horizontal = 2.dp, vertical = 2.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (item.source == "screen") {
                    Text(
                        text = stringResource(R.string.chat_screen_source),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = chatStampText(chatStamp(item.completed_at, Instant.now())),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SentBubble(
    message: PendingMessage,
    showTail: Boolean = true,
    onRetry: () -> Unit = {},
    onDiscard: () -> Unit = {}
) {
    val stampInstant = remember(message.sentAt) {
        if (message.sentAt > 0L) Instant.ofEpochMilli(message.sentAt) else Instant.now()
    }
    val stamp = chatStampText(chatStamp(stampInstant, Instant.now()))
    val text = message.text
    val compact = text.length <= 28 && !text.contains('\n')
    val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    val annotated = linkifiedText(text, linkColor = contentColor)
    val delivery = when (message.status) {
        OutboxStatus.SENDING, OutboxStatus.QUEUED -> MessageDeliveryState.PENDING
        OutboxStatus.ACCEPTED -> MessageDeliveryState.SENT_TO_RELAY
        OutboxStatus.DELIVERED -> MessageDeliveryState.DELIVERED_TO_AGENT
        OutboxStatus.FAILED -> MessageDeliveryState.FAILED
    }
    val failed = message.status == OutboxStatus.FAILED

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End
    ) {
        Box(
            modifier = if (failed) {
                Modifier.clickable(onClick = onRetry)
            } else {
                Modifier
            }
        ) {
            Bubble(
                mine = true,
                showTail = showTail,
                container = MaterialTheme.colorScheme.primaryContainer,
                borderColor = if (failed) MaterialTheme.colorScheme.error.copy(alpha = 0.6f) else null
            ) {
                if (compact) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            annotated,
                            style = MaterialTheme.typography.bodyLarge,
                            color = contentColor
                        )
                        QueryStamp(
                            stamp = stamp,
                            delivery = delivery,
                            queuedOffline = message.status == OutboxStatus.QUEUED
                        )
                    }
                } else {
                    Text(
                        annotated,
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentColor
                    )
                    Box(Modifier.align(Alignment.End)) {
                        QueryStamp(
                            stamp = stamp,
                            delivery = delivery,
                            queuedOffline = message.status == OutboxStatus.QUEUED
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = failed,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(100))
        ) {
            Row(
                modifier = Modifier
                    .padding(top = 3.dp, end = BUBBLE_TAIL_WIDTH + 4.dp)
                    .widthIn(max = BUBBLE_MAX_WIDTH),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = message.error ?: stringResource(R.string.chat_send_failed),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.update_retry),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onDiscard)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.chat_discard),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * WhatsApp-style outgoing launch motion: springs upward and slightly outward from the bottom-right
 * corner near the Send button so newly sent bubbles feel physically launched from the composer.
 */
@Composable
private fun OutgoingBubbleEntrance(
    animate: Boolean,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(animate) {
        if (animate && progress.value < 1f) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 480f)
            )
        }
    }
    val p = progress.value
    val travelPx = with(density) { 22.dp.toPx() }
    Box(
        modifier = Modifier.graphicsLayer {
            translationY = (1f - p) * travelPx
            val s = 0.90f + 0.10f * p
            scaleX = s
            scaleY = s
            transformOrigin = TransformOrigin(1f, 1f)
            alpha = (p * 2.2f).coerceIn(0f, 1f)
        }
    ) {
        content()
    }
}

/**
 * Subtle upward glide for freshly arrived agent bubbles, prompts, and the working indicator.
 */
@Composable
private fun IncomingBubbleEntrance(
    animate: Boolean,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(animate) {
        if (animate && progress.value < 1f) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 440f)
            )
        }
    }
    val p = progress.value
    val travelPx = with(density) { 12.dp.toPx() }
    Box(
        modifier = Modifier.graphicsLayer {
            translationY = (1f - p) * travelPx
            val s = 0.96f + 0.04f * p
            scaleX = s
            scaleY = s
            transformOrigin = TransformOrigin(0f, 1f)
            alpha = (p * 2.0f).coerceIn(0f, 1f)
        }
    ) {
        content()
    }
}

@Composable
private fun WorkingBubble(
    waiting: Boolean,
    steps: List<AgentStep> = emptyList(),
    showTail: Boolean = true
) {
    val statusText = stringResource(if (waiting) R.string.chat_waiting_background else R.string.chat_working)
    var expanded by rememberSaveable { mutableStateOf(true) }

    Bubble(
        mine = false,
        showTail = showTail,
        container = agentBubbleColor()
    ) {
        Column(modifier = Modifier.animateContentSize()) {
            if (steps.isEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            } else {
                val (completed, total) = taskPlanProgress(steps)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.chat_steps_progress, completed, total, statusText),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
                AnimatedVisibility(visible = expanded) {
                    Column(
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        steps.forEach { step ->
                            val (glyph, glyphColor, textColor, weight) = when (step.status) {
                                "done" -> Quad(
                                    "✓",
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    FontWeight.Normal
                                )
                                "in_progress" -> Quad(
                                    "●",
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.primary,
                                    FontWeight.Medium
                                )
                                "failed" -> Quad(
                                    "✕",
                                    MaterialTheme.colorScheme.error,
                                    MaterialTheme.colorScheme.error,
                                    FontWeight.Medium
                                )
                                "skipped" -> Quad(
                                    "–",
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                    FontWeight.Normal
                                )
                                else -> Quad(
                                    "○",
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                    MaterialTheme.colorScheme.onSurface,
                                    FontWeight.Normal
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = glyph,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = glyphColor,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = step.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textColor,
                                    fontWeight = weight
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun DaySeparator(date: LocalDate) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        ChatNoticePill(
            text = chatDayText(chatDay(date, LocalDate.now())),
            kind = ChatNoticeKind.DATE
        )
    }
}

@Composable
private fun AgentInfo(lines: List<String>) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .widthIn(max = BUBBLE_MAX_WIDTH)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            lines.forEach {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** What the chat says about the agent itself: where it runs. Empty when there is nothing to add. */
@Composable
private fun agentInfoLines(agent: AgentState): List<String> = buildList {
    formatModelEffort(agent.model, agent.effort)?.let { add(stringResource(R.string.chat_model_detail, it)) }
    agent.workspace?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.chat_workspace, it)) }
    agent.cwd?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.chat_folder, it)) }
    agent.title?.takeIf { it.isNotBlank() && it != agent.label }?.let { add(it) }
    backgroundLine(agent)?.let { add(it) }
}

private val BUBBLE_TAIL_WIDTH = 6.dp

@Composable
private fun Bubble(
    mine: Boolean,
    container: Color,
    showTail: Boolean = true,
    borderColor: Color? = null,
    borderWidth: Dp = 1.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        val shape = remember(mine, showTail) { ChatBubbleShape(mine = mine, showTail = showTail) }
        val startPad = if (!mine) BUBBLE_TAIL_WIDTH + 10.dp else 10.dp
        val endPad = if (mine) BUBBLE_TAIL_WIDTH + 10.dp else 10.dp
        Column(
            modifier = Modifier
                .widthIn(max = BUBBLE_MAX_WIDTH)
                .clip(shape)
                .background(container, shape)
                .then(
                    if (borderColor != null) Modifier.border(borderWidth, borderColor, shape) else Modifier
                )
                .padding(start = startPad, end = endPad, top = 6.dp, bottom = 5.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
            content = content
        )
    }
}

/**
 * WhatsApp-style speech bubble shape: reserves [tailWidth] on the outer edge so tailed first
 * bubbles and subsequent rounded-rectangle bubbles share the exact same content alignment.
 */
private class ChatBubbleShape(
    private val mine: Boolean,
    private val showTail: Boolean,
    private val cornerRadius: Dp = 12.dp,
    private val tailWidth: Dp = BUBBLE_TAIL_WIDTH
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { cornerRadius.toPx() }.coerceAtMost(size.height / 2f)
        val tw = with(density) { tailWidth.toPx() }
        val tailDrop = with(density) { 9.dp.toPx() }.coerceAtMost(size.height * 0.55f)
        val tipR = with(density) { 2.6.dp.toPx() }

        val left = if (mine) 0f else tw
        val right = if (mine) size.width - tw else size.width

        if (!showTail) {
            return Outline.Rounded(
                RoundRect(
                    rect = Rect(left, 0f, right, size.height),
                    cornerRadius = CornerRadius(r, r)
                )
            )
        }

        val path = Path().apply {
            if (mine) {
                // Soft, gently rounded top-right WhatsApp tail
                moveTo(left + r, 0f)
                lineTo(size.width - tipR, 0f)
                quadraticTo(size.width, 0f, size.width - tipR * 0.4f, tipR * 1.1f)
                quadraticTo(right + tw * 0.35f, tailDrop * 0.65f, right, tailDrop)
                lineTo(right, size.height - r)
                quadraticTo(right, size.height, right - r, size.height)
                lineTo(left + r, size.height)
                quadraticTo(left, size.height, left, size.height - r)
                lineTo(left, r)
                quadraticTo(left, 0f, left + r, 0f)
                close()
            } else {
                // Soft, gently rounded top-left WhatsApp tail
                moveTo(tipR, 0f)
                lineTo(right - r, 0f)
                quadraticTo(right, 0f, right, r)
                lineTo(right, size.height - r)
                quadraticTo(right, size.height, right - r, size.height)
                lineTo(left + r, size.height)
                quadraticTo(left, size.height, left, size.height - r)
                lineTo(left, tailDrop)
                quadraticTo(left - tw * 0.35f, tailDrop * 0.65f, tipR * 0.4f, tipR * 1.1f)
                quadraticTo(0f, 0f, tipR, 0f)
                close()
            }
        }
        return Outline.Generic(path)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelEffortSheet(
    agent: AgentState,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val hapticView = rememberHapticView()
    val uiState by RelayRepository.state.collectAsStateWithLifecycle()

    var options by remember(agent.host) {
        mutableStateOf<SessionOptionsResponse?>(uiState.sessionOptionsByHost[agent.host])
    }
    var loading by remember(agent.host) { mutableStateOf(options == null) }
    var loadError by remember(agent.host) { mutableStateOf<String?>(null) }
    var selectedModel by remember(agent.key.token) { mutableStateOf("") }
    var selectedEffort by remember(agent.key.token) { mutableStateOf("") }
    var applying by remember { mutableStateOf(false) }
    var applyError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(agent.host) {
        if (agent.host.isBlank()) {
            loading = false
            return@LaunchedEffect
        }
        if (options == null) loading = true
        loadError = null
        RelayRepository.loadSessionOptions(agent.host).fold(
            onSuccess = { loaded ->
                options = loaded
                loading = false
            },
            onFailure = { throwable ->
                if (options == null) {
                    loadError = commandErrorFeedback(throwable).message
                }
                loading = false
            }
        )
    }

    val models = remember(options, agent.agent) { sessionModelsForKind(options, agent.agent) }
    val efforts = remember(models, selectedModel) { sessionEffortsFor(models, selectedModel) }
    val currentModelEffort = remember(agent.model, agent.effort) {
        formatModelEffort(agent.model, agent.effort)
    }
    val ready = agent.status == "idle" || agent.status == "done"
    val canApply = ready && !applying && (selectedModel.isNotBlank() || selectedEffort.isNotBlank())

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = stringResource(R.string.chat_model_effort),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
            )

            currentModelEffort?.let { current ->
                Text(
                    text = stringResource(R.string.chat_model_current, current),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp)
                )
            }

            if (!ready) {
                Text(
                    text = stringResource(R.string.chat_model_wait_idle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
                )
            }

            when {
                loading -> Row(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = stringResource(R.string.notice_connecting),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                loadError != null -> Text(
                    text = loadError.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                )
                models.isEmpty() -> Text(
                    text = stringResource(R.string.chat_model_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                )
                else -> {
                    Text(
                        text = stringResource(R.string.session_step_model),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 4.dp)
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "keep-model") {
                            StadiumPill(
                                label = stringResource(R.string.chat_model_keep),
                                selected = selectedModel.isBlank(),
                                onClick = {
                                    MobileHaptics.tick(hapticView)
                                    selectedModel = ""
                                    applyError = null
                                }
                            )
                        }
                        items(models, key = { it.id }) { item ->
                            StadiumPill(
                                label = item.label.ifBlank { item.id },
                                selected = item.id == selectedModel,
                                onClick = {
                                    MobileHaptics.tick(hapticView)
                                    selectedModel = item.id
                                    val valid = sessionEffortsFor(models, item.id)
                                    if (selectedEffort !in valid) selectedEffort = ""
                                    applyError = null
                                }
                            )
                        }
                    }

                    if (efforts.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.session_step_effort),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 4.dp)
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item(key = "keep-effort") {
                                StadiumPill(
                                    label = stringResource(R.string.chat_model_keep),
                                    selected = selectedEffort.isBlank(),
                                    onClick = {
                                        MobileHaptics.tick(hapticView)
                                        selectedEffort = ""
                                        applyError = null
                                    }
                                )
                            }
                            items(efforts, key = { it }) { itemEffort ->
                                StadiumPill(
                                    label = formatEffortLabel(itemEffort),
                                    selected = itemEffort == selectedEffort,
                                    onClick = {
                                        MobileHaptics.tick(hapticView)
                                        selectedEffort = itemEffort
                                        applyError = null
                                    }
                                )
                            }
                        }
                    }

                    applyError?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Button(
                            enabled = canApply,
                            onClick = {
                                MobileHaptics.send(hapticView)
                                applying = true
                                applyError = null
                                scope.launch {
                                    RelayRepository.setModel(
                                        agent = agent.key,
                                        model = selectedModel.ifBlank { null },
                                        effort = selectedEffort.ifBlank { null },
                                        expectedSeq = agent.state_change_seq
                                    ).fold(
                                        onSuccess = {
                                            applying = false
                                            onDismiss()
                                        },
                                        onFailure = { throwable ->
                                            applying = false
                                            applyError = commandErrorFeedback(throwable).message
                                        }
                                    )
                                }
                            }
                        ) {
                            if (applying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Text(stringResource(R.string.chat_model_apply))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionSwitcherSheet(
    family: SessionFamily,
    currentKey: AgentKey,
    onDismiss: () -> Unit,
    onSelect: (AgentKey) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = stringResource(R.string.hub_switch_session),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
            )
            family.allMembers.forEach { member ->
                val isCurrent = member.key == currentKey
                val isMain = member.key == family.parent.key
                val memberStyle = statusStyle(member.shownStatus())
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (isCurrent) {
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                            } else {
                                Color.Transparent
                            }
                        )
                        .clickable { onSelect(member.key) }
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AgentAvatar(agent = member, size = 34.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = member.label.ifBlank { agentDisplayName(member.agent) },
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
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
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = stringResource(memberStyle.label),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (member.status == "idle" || member.status == "done") {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                memberStyle.accent
                            }
                        )
                    }
                    if (isCurrent) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}
