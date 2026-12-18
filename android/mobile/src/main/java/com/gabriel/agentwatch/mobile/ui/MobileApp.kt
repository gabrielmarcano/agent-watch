package com.gabriel.agentwatch.mobile.ui

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gabriel.agentwatch.data.Prefs
import com.gabriel.agentwatch.mobile.BuildConfig
import com.gabriel.agentwatch.mobile.MobileApplication
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.mobile.push.MobileNotifications
import com.gabriel.agentwatch.mobile.ui.logic.OutboxEvent
import com.gabriel.agentwatch.mobile.ui.logic.buildBugReportContextJson
import com.gabriel.agentwatch.mobile.ui.logic.familyForAgent
import com.gabriel.agentwatch.mobile.ui.logic.needsAnswer
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.findAgent
import com.gabriel.agentwatch.model.key
import com.gabriel.agentwatch.network.AgentsUpdate
import com.gabriel.agentwatch.network.AuthState
import com.gabriel.agentwatch.network.Connection
import com.gabriel.agentwatch.network.RelayRepository
import com.gabriel.agentwatch.ui.logic.listStatus
import com.gabriel.agentwatch.update.UpdateManager
import com.gabriel.agentwatch.update.UpdatePhase

/**
 * The app's screens: a bottom navigation with the four places the phone goes (chats, machines,
 * history, settings) and the full-screen routes on top of them (a conversation, a new session, a
 * text). No navigation library: a route string plus the agent's host and pane, all saveable, is
 * enough.
 *
 * The pairing screen is not a route: it replaces everything while the phone holds no accepted
 * device token (the same rule the watch follows).
 */
private object Routes {
    const val TABS = "tabs"
    const val CHATS = "chats"
    const val MACHINES = "machines"
    const val SETTINGS = "settings"
    const val HUB = "hub"
    const val CHAT = "chat"
    const val NEW_SESSION = "new-session"
    const val STARTING = "starting"
}

/** The routes the bottom navigation shows. */
private val TAB_ROUTES = listOf(Routes.CHATS, Routes.MACHINES, Routes.SETTINGS)

/** Standard M3 docked navigation bar height above the system gesture bar. */
internal val DOCKED_NAV_BAR_HEIGHT = 80.dp

/** Bottom clearance for tab-level scrollable content sitting behind the docked nav overlay. */
@Composable
internal fun tabOverlayBottomPadding(extra: Dp = 16.dp): Dp =
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + DOCKED_NAV_BAR_HEIGHT + extra

@OptIn(ExperimentalAnimationApi::class)
@Composable
fun MobileApp(
    deepLink: AgentKey? = null,
    onDeepLinkHandled: () -> Unit = {},
    capturedScreenshot: CapturedScreenshot? = null,
    onCapturedScreenshotConsumed: () -> Unit = {}
) {
    val state by RelayRepository.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val updateManager = remember {
        UpdateManager(context, app = "phone", currentVersionCode = BuildConfig.VERSION_CODE.toLong())
    }
    val update by updateManager.state.collectAsStateWithLifecycle()
    DisposableEffect(updateManager) {
        onDispose { updateManager.close() }
    }
    // The one-time "allow this source" screen is a different activity: refresh when we come back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { updateManager.refreshInstallPermission() }

    var route by rememberSaveable { mutableStateOf(Routes.CHATS) }
    var routeHost by rememberSaveable { mutableStateOf("") }
    var routePane by rememberSaveable { mutableStateOf("") }
    var hubHost by rememberSaveable { mutableStateOf("") }
    var hubPane by rememberSaveable { mutableStateOf("") }
    var returnToHub by rememberSaveable { mutableStateOf(false) }
    var chatBackStack by remember { mutableStateOf<List<AgentKey>>(emptyList()) }
    var startingHost by rememberSaveable { mutableStateOf("") }
    var startingPane by rememberSaveable { mutableStateOf("") }
    var startingLabel by rememberSaveable { mutableStateOf("") }
    var machineFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var sessionHost by rememberSaveable { mutableStateOf("") }
    var sessionPath by rememberSaveable { mutableStateOf("") }
    var showBugReportSheet by remember { mutableStateOf(false) }
    var bugReportInitialBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val chatState = remember(context) { MobileApplication.chatState(context) }
    val outboxDispatcher = remember(context) { MobileApplication.outboxDispatcher(context) }
    val sounds = remember(context) { MobileApplication.sounds(context) }
    val chatSeen = remember(context) { ChatSeen(context) }
    val chatStore = remember(context) { ChatStore(context) }
    val prefs = remember(context) { Prefs(context) }

    // Play the signature "message sent" confirmation tone the moment a message leaves the phone
    // and is accepted by the relay cloud (clock -> single check), or directly delivered on an older
    // synchronous relay.
    LaunchedEffect(outboxDispatcher, sounds) {
        outboxDispatcher?.events?.collect { event ->
            when (event) {
                is OutboxEvent.Accepted -> sounds?.play(ConversationSound.MESSAGE_SENT)
                is OutboxEvent.Delivered -> if (event.directFromLocal) {
                    sounds?.play(ConversationSound.MESSAGE_SENT)
                }
                is OutboxEvent.Failed -> Unit
            }
        }
    }

    fun openHub(key: AgentKey) {
        hubHost = key.host
        hubPane = key.paneId
        returnToHub = false
        chatBackStack = emptyList()
        route = Routes.HUB
    }

    fun openChat(key: AgentKey, pushCurrent: Boolean = false, fromHub: Boolean = false) {
        // Opening a chat is reading its notification: drop it (and refresh the group summary).
        MobileNotifications.cancel(context, key)
        if (pushCurrent && route == Routes.CHAT && (routeHost != key.host || routePane != key.paneId)) {
            chatBackStack = chatBackStack + AgentKey(routeHost, routePane)
        } else if (!pushCurrent) {
            chatBackStack = emptyList()
            returnToHub = fromHub
        }
        routeHost = key.host
        routePane = key.paneId
        route = Routes.CHAT
    }

    fun navigateBack() {
        if (route == Routes.CHAT && chatBackStack.isNotEmpty()) {
            val prev = chatBackStack.last()
            chatBackStack = chatBackStack.dropLast(1)
            routeHost = prev.host
            routePane = prev.paneId
            return
        }
        if (route == Routes.CHAT && returnToHub) {
            val fam = familyForAgent(state.agents, AgentKey(hubHost, hubPane))
            if (fam != null && fam.isCommunity) {
                returnToHub = false
                route = Routes.HUB
                return
            }
        }
        returnToHub = false
        chatBackStack = emptyList()
        route = Routes.CHATS
    }

    // The system's back gesture: pops the chat-to-chat stack first, then returns to the chats list
    // (the watch's rule: the list is the home). The gesture's progress drives the screen back a
    // little, as a predictive back should.
    var backProgress by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled = route != Routes.CHATS) { progress ->
        try {
            progress.collect { event -> backProgress = event.progress }
            // The gesture completed: go back. (A cancelled gesture throws and leaves us here.)
            navigateBack()
        } finally {
            backProgress = 0f
        }
    }

    // Check the pairing first, at runtime: anything but PAIRED shows the pairing screen, never an
    // empty list or "device offline" (android/ARCHITECTURE.md §4).
    if (state.auth != AuthState.PAIRED) {
        PairingScreen(revoked = state.auth == AuthState.REVOKED) {
            route = Routes.CHATS
        }
        return
    }

    // One relay call on start (and after pairing): the metadata is small, and an update is worth
    // showing at once. An offline start fails silently; the card appears only when a build exists.
    LaunchedEffect(state.auth) {
        updateManager.check()
    }

    // A notification tap names the chat; it waits here until the device is paired, so a cold start
    // from a notification lands on the right conversation.
    LaunchedEffect(deepLink) {
        if (deepLink != null) {
            onDeepLinkHandled()
            openChat(deepLink)
        }
    }

    val hasUpdate = update.phase == UpdatePhase.AVAILABLE ||
        update.phase == UpdatePhase.READY ||
        update.phase == UpdatePhase.NEEDS_PERMISSION

    val pagerState = rememberPagerState(
        initialPage = TAB_ROUTES.indexOf(route).coerceAtLeast(0),
        pageCount = { TAB_ROUTES.size }
    )
    // Keep route synced once a horizontal swipe settles on Chats, Machines, or Settings
    // (using settledPage avoids intermediate-page bounces when jumping from Chats to Settings).
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            if (route in TAB_ROUTES) {
                val swipedRoute = TAB_ROUTES[page]
                if (route != swipedRoute) route = swipedRoute
            }
        }
    }
    // Keep pager synced when navigation switches tabs via tap, "Its chats", or Back.
    LaunchedEffect(route) {
        val targetPage = TAB_ROUTES.indexOf(route)
        if (targetPage >= 0 && pagerState.currentPage != targetPage) {
            pagerState.animateScrollToPage(targetPage)
        }
    }

    // Root Surface supplies LocalContentColor (onBackground) for every tab screen while keeping
    // the viewport fixed at full size behind the docked BottomCenter NavigationBar overlay (ADR-0001).
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val back = backProgress.coerceIn(0f, 1f)
                        alpha = 1f - 0.25f * back
                        scaleX = 1f - 0.04f * back
                        scaleY = 1f - 0.04f * back
                    }
            ) {
                SharedTransitionLayout {
                    val shellRoute = if (route in TAB_ROUTES) Routes.TABS else route
                    AnimatedContent(
                        targetState = shellRoute,
                        transitionSpec = {
                            when {
                                targetState == Routes.CHAT || targetState == Routes.HUB || targetState == Routes.NEW_SESSION ->
                                    (slideInHorizontally { it } + fadeIn()) togetherWith
                                        (slideOutHorizontally { -it / 5 } + fadeOut(targetAlpha = 0.85f))
                                initialState == Routes.CHAT || initialState == Routes.HUB || initialState == Routes.NEW_SESSION ->
                                    (slideInHorizontally { -it / 5 } + fadeIn(initialAlpha = 0.85f)) togetherWith
                                        (slideOutHorizontally { it } + fadeOut())
                                else -> fadeIn() togetherWith fadeOut()
                            }
                        },
                        label = "route"
                    ) { target ->
                        when (target) {
                            Routes.HUB -> {
                                val fam = familyForAgent(state.agents, AgentKey(hubHost, hubPane))
                                if (fam == null) {
                                    TextScreen(
                                        title = null,
                                        text = stringResource(
                                            if (state.stale) R.string.notice_connecting else R.string.agent_closed
                                        ),
                                        source = "transcript",
                                        query = null,
                                        onBack = ::navigateBack
                                    )
                                } else {
                                    SessionHubScreen(
                                        family = fam,
                                        state = state,
                                        chatStore = chatStore,
                                        chatState = chatState,
                                        onBack = ::navigateBack,
                                        onOpenChat = { memberKey -> openChat(memberKey, fromHub = true) },
                                        onCollapseToParent = { parentKey -> openChat(parentKey, fromHub = false) }
                                    )
                                }
                            }

                            Routes.CHAT -> {
                                val agent = state.agents.findAgent(AgentKey(routeHost, routePane))
                                if (agent == null) {
                                    // No snapshot yet (cold start, reconnecting) is not the same as a closed agent.
                                    TextScreen(
                                        title = null,
                                        text = stringResource(
                                            if (state.stale) R.string.notice_connecting else R.string.agent_closed
                                        ),
                                        source = "transcript",
                                        query = null,
                                        onBack = ::navigateBack
                                    )
                                } else {
                                    androidx.compose.runtime.key(agent.key.token) {
                                        ChatScreen(
                                            agent = agent,
                                            hosts = state.hosts,
                                            agents = state.agents,
                                            chatStore = chatStore,
                                            seen = chatSeen,
                                            chatState = chatState,
                                            notice = listStatus(state).notice,
                                            sharedScope = this@SharedTransitionLayout,
                                            visibilityScope = this,
                                            onBack = ::navigateBack,
                                            onOpenChat = { peerKey -> openChat(peerKey, pushCurrent = true) },
                                            onMarkRead = {
                                                chatState.markRead(agent.key, agent.state_change_seq)
                                            }
                                        )
                                    }
                                }
                            }

                            Routes.NEW_SESSION -> NewSessionScreen(
                                hosts = state.hosts,
                                agents = state.agents,
                                startHost = sessionHost,
                                startPath = sessionPath,
                                onBack = { route = Routes.CHATS },
                                onCreated = { created ->
                                    startingHost = created.host
                                    startingPane = created.pane_id
                                    startingLabel = created.label
                                    route = Routes.STARTING
                                }
                            )

                            Routes.STARTING -> {
                                // The bridge starts the agent before answering, so the next list usually has
                                // it; open its chat the moment it does, instead of leaving the owner on a spinner.
                                val created = state.agents.findAgent(AgentKey(startingHost, startingPane))
                                LaunchedEffect(created?.key) {
                                    if (created != null) openChat(created.key)
                                }
                                StartingSessionScreen(label = startingLabel, onBack = { route = Routes.CHATS })
                            }

                            else -> HorizontalPager(
                                state = pagerState,
                                modifier = Modifier.fillMaxSize(),
                                key = { TAB_ROUTES[it] }
                            ) { page ->
                                when (TAB_ROUTES[page]) {
                                    Routes.MACHINES -> MachinesScreen(
                                        state = state,
                                        onOpenChats = { host ->
                                            machineFilter = host
                                            route = Routes.CHATS
                                        },
                                        onNewSession = { host, initialPath ->
                                            sessionHost = host
                                            sessionPath = initialPath
                                            route = Routes.NEW_SESSION
                                        },
                                        onRefresh = { RelayRepository.refresh() }
                                    )

                                    Routes.SETTINGS -> SettingsScreen(
                                        state = state,
                                        update = update,
                                        chatStore = chatStore,
                                        chatState = chatState,
                                        onUpdate = { updateManager.download() },
                                        onRetryUpdate = {
                                            if (update.info != null) updateManager.download() else updateManager.check(manual = true)
                                        },
                                        onCancelUpdate = { updateManager.cancelDownload() },
                                        onInstallUpdate = { updateManager.install() },
                                        onDismissUpdate = { updateManager.dismiss() },
                                        onCheckUpdates = { updateManager.check(manual = true) },
                                        onForgetPhone = {
                                            // Forgetting the phone: the token goes, the link restarts and the app
                                            // asks for a new pairing code (the watch's rule).
                                            RelayRepository.clearPairing(context)
                                            RelayRepository.restart(context)
                                            route = Routes.CHATS
                                        },
                                        onReportBug = {
                                            bugReportInitialBitmap = null
                                            showBugReportSheet = true
                                        }
                                    )

                                    else -> ChatListScreen(
                                        state = state,
                                        hostFilter = machineFilter,
                                        onHostFilter = { machineFilter = it },
                                        chatStore = chatStore,
                                        chatState = chatState,
                                        sharedScope = this@SharedTransitionLayout,
                                        visibilityScope = this@AnimatedContent,
                                        onOpen = { openChat(it.key) },
                                        onOpenHub = { openHub(it.key) },
                                        onNewSession = {
                                            sessionHost = ""
                                            sessionPath = ""
                                            route = Routes.NEW_SESSION
                                        },
                                        onRefresh = { RelayRepository.refresh() },
                                        onMarkRead = { agent ->
                                            // The swipe marks the chat read without opening it: the turns up to now
                                            // count as seen.
                                            chatState.markRead(agent.key, agent.state_change_seq)
                                        },
                                        onMarkUnread = { agent ->
                                            chatState.markUnread(agent.key)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = route in TAB_ROUTES,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                PhoneNavigationBar(
                    current = TAB_ROUTES[pagerState.currentPage],
                    waiting = state.agents.count { it.needsAnswer() },
                    hasUpdate = hasUpdate,
                    onSelect = { selected -> route = selected }
                )
            }

            ScreenshotReportBanner(
                captured = capturedScreenshot,
                visible = !showBugReportSheet,
                onReport = { shot ->
                    bugReportInitialBitmap = shot.bitmap
                    onCapturedScreenshotConsumed()
                    showBugReportSheet = true
                },
                onDismiss = onCapturedScreenshotConsumed,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (route in TAB_ROUTES) tabOverlayBottomPadding(extra = 0.dp) else 16.dp)
            )

            if (showBugReportSheet) {
                val bugReportSentFormat = stringResource(R.string.bug_report_sent, "%s")
                BugReportSheet(
                    initialScreenshot = bugReportInitialBitmap,
                    contextJsonProvider = {
                        val activeKey = when (route) {
                            Routes.CHAT -> AgentKey(routeHost, routePane)
                            Routes.HUB -> AgentKey(hubHost, hubPane)
                            else -> null
                        }
                        val activeAgent = activeKey?.let { state.agents.findAgent(it) }
                        val recentHist = activeKey?.let { key ->
                            state.history.filter { it.key == key }
                        }.orEmpty()
                        buildBugReportContextJson(
                            appVersion = BuildConfig.VERSION_NAME,
                            appVersionCode = BuildConfig.VERSION_CODE,
                            androidSdk = Build.VERSION.SDK_INT,
                            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                            screen = route,
                            stale = state.stale,
                            hostOnline = state.hostOnline,
                            herdrOnline = state.herdrOnline,
                            lastError = (state.connection as? Connection.Offline)?.reason,
                            activeAgent = activeAgent,
                            recentHistory = recentHist
                        )
                    },
                    onDismiss = {
                        showBugReportSheet = false
                        bugReportInitialBitmap = null
                    },
                    onSubmitted = { reportId ->
                        showBugReportSheet = false
                        bugReportInitialBitmap = null
                        Toast.makeText(
                            context,
                            bugReportSentFormat.replace("%s", reportId),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }
        }
    }
}

/**
 * The count of chats waiting for the owner, on the Chats tab: a messaging app shows it on the
 * conversation list's tab.
 */
@Composable
private fun WaitingBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimary
        )
    }
}

/**
 * Full-width docked Material 3 [NavigationBar] (ADR-0001): three top-level tabs with native
 * `Role.Tab`/`selected` semantics, persistent labels, and a `secondaryContainer` active indicator.
 */
@Composable
private fun PhoneNavigationBar(
    current: String,
    waiting: Int,
    hasUpdate: Boolean,
    onSelect: (String) -> Unit
) {
    val hapticView = rememberHapticView()
    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
        selectedTextColor = MaterialTheme.colorScheme.onSurface,
        indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
        )
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 0.dp
        ) {
            val tabs = listOf(
                NavTab(
                    route = Routes.CHATS,
                    label = stringResource(R.string.tab_chats),
                    selectedIcon = Icons.AutoMirrored.Filled.Chat,
                    unselectedIcon = Icons.AutoMirrored.Outlined.Chat,
                    badge = waiting,
                    dot = false
                ),
                NavTab(
                    route = Routes.MACHINES,
                    label = stringResource(R.string.tab_machines),
                    selectedIcon = Icons.Filled.Computer,
                    unselectedIcon = Icons.Outlined.Computer,
                    badge = 0,
                    dot = false
                ),
                NavTab(
                    route = Routes.SETTINGS,
                    label = stringResource(R.string.tab_settings),
                    selectedIcon = Icons.Filled.Settings,
                    unselectedIcon = Icons.Outlined.Settings,
                    badge = 0,
                    dot = hasUpdate
                )
            )
            tabs.forEach { tab ->
                val selected = current == tab.route
                NavigationBarItem(
                    selected = selected,
                    onClick = {
                        if (!selected) MobileHaptics.tick(hapticView)
                        onSelect(tab.route)
                    },
                    colors = itemColors,
                    icon = {
                        BadgedBox(
                            badge = {
                                if (tab.badge > 0) {
                                    WaitingBadge(tab.badge)
                                } else if (tab.dot) {
                                    Box(
                                        Modifier
                                            .size(9.dp)
                                            .background(MaterialTheme.colorScheme.primary, CircleShape)
                                    )
                                }
                            }
                        ) {
                            Icon(
                                if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label
                            )
                        }
                    },
                    label = {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            maxLines = 1
                        )
                    }
                )
            }
        }
    }
}

private data class NavTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val badge: Int,
    val dot: Boolean
)
