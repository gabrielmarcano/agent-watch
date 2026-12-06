package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.approval.RelayErrorKind
import com.gabriel.agentwatch.data.InMemoryKeyValueStore
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.FolderEntry
import com.gabriel.agentwatch.model.FolderListResponse
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.ModelOption
import com.gabriel.agentwatch.model.SessionCreated
import com.gabriel.agentwatch.model.SessionOptionsResponse
import com.gabriel.agentwatch.network.RelayError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewSessionTest {

    @Test
    fun onlyHostsThatCanStartAnAgentAreOffered() {
        val hosts = listOf(
            HostInfo(id = "main", name = "Mac", online = true, herdr_online = true),
            HostInfo(id = "box", name = "Linux box", online = true, herdr_online = false),
            HostInfo(id = "off", name = "Sleeping", online = false, herdr_online = false)
        )

        assertEquals(listOf("main"), sessionHosts(hosts).map { it.id })
        assertTrue(sessionHosts(emptyList()).isEmpty())
    }

    @Test
    fun kindsAreTrimmedDeduplicatedAndBlankFree() {
        assertEquals(
            listOf("claude", "opencode"),
            sessionKinds(SessionOptionsResponse(kinds = listOf(" claude ", "claude", "", "opencode")))
        )
        assertTrue(sessionKinds(null).isEmpty())
        assertTrue(sessionKinds(SessionOptionsResponse()).isEmpty())
    }

    @Test
    fun theProposedNameIsTheFoldersOwnName() {
        assertEquals("agent-watch", defaultSessionLabel("/Users/me/Code/agent-watch"))
        assertEquals("agent-watch", defaultSessionLabel("/Users/me/Code/agent-watch/"))
        assertEquals("Code", defaultSessionLabel("/Users/me/Code"))
        // A host root has no name of its own.
        assertEquals("chat", defaultSessionLabel("/"))
        assertEquals("chat", defaultSessionLabel(""))
        assertEquals("chat", defaultSessionLabel(null))
        assertEquals("chat", defaultSessionLabel("   "))
    }

    @Test
    fun createNeedsAHostAKindAFolderAndNoPendingRequest() {
        assertTrue(canCreateSession("main", "claude", "/Users/me/Code", creating = false))
        assertFalse(canCreateSession(null, "claude", "/Users/me/Code", creating = false))
        assertFalse(canCreateSession("main", null, "/Users/me/Code", creating = false))
        assertFalse(canCreateSession("main", "claude", null, creating = false))
        assertFalse(canCreateSession("main", "claude", "  ", creating = false))
        assertFalse(canCreateSession("main", "claude", "/Users/me/Code", creating = true))
        assertFalse(canCreateSession("main", "claude", "/Users/me/Code", creating = false, hasConfiguredRoots = false))
    }

    @Test
    fun controllerInitialStateWithPreferredHostLoadsOptionsAndRoots() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "main"
        )

        try {
            val state = awaitValue(controller.state) { it.options != null && it.folderListing != null }
            assertEquals("main", state.selectedHostId)
            assertEquals("claude", state.selectedKind)
            assertNotNull(state.options)
            assertNotNull(state.folderListing)
            assertNull(state.optionsError)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun hostSwitchingResetsOptionsAndCwdAndLoadsNewHostOptions() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        transport.optionsResponses["box"] = Result.success(
            SessionOptionsResponse(kinds = listOf("opencode"), roots = listOf("/home/user/src"))
        )
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "main"
        )

        try {
            awaitValue(controller.state) { it.options != null }
            controller.chooseFolder("/Users/me/Code/proj")
            controller.setLabel("custom")
            assertEquals("/Users/me/Code/proj", controller.state.value.chosenPath)

            controller.selectHost("box")
            val newState = awaitValue(controller.state) { it.selectedHostId == "box" && it.options != null }
            assertEquals("box", newState.selectedHostId)
            assertEquals("opencode", newState.selectedKind)
            assertEquals("", newState.chosenPath)
            assertEquals("", newState.label)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun syncStartableHostsFallsBackWhenCurrentHostGoesOffline() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "main"
        )

        try {
            awaitValue(controller.state) { it.options != null }
            val startable = listOf(HostInfo(id = "box", name = "Linux box", online = true, herdr_online = true))

            controller.syncStartableHosts(startable)
            val updated = awaitValue(controller.state) { it.selectedHostId == "box" }
            assertEquals("box", updated.selectedHostId)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun folderNavigationAndSelectionUpdatesChosenPathAndProposedName() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        transport.foldersResponses["main" to "/Users/me/Code"] = Result.success(
            FolderListResponse(
                path = "/Users/me/Code",
                entries = listOf(FolderEntry("agent-watch", "/Users/me/Code/agent-watch"))
            )
        )
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "main"
        )

        try {
            awaitValue(controller.state) { it.options != null }
            controller.navigateToFolder("/Users/me/Code")
            val navState = awaitValue(controller.state) { it.viewPath == "/Users/me/Code" && it.folderListing?.path == "/Users/me/Code" }
            assertEquals(1, navState.folderListing?.entries?.size)

            controller.chooseFolder("/Users/me/Code/agent-watch")
            assertEquals("/Users/me/Code/agent-watch", controller.state.value.chosenPath)
            assertEquals("agent-watch", controller.state.value.label)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun createSessionSuccessAndErrorClassification() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "main"
        )

        try {
            awaitValue(controller.state) { it.options != null }
            controller.chooseFolder("/Users/me/Code/proj")

            // Successful creation
            val successRes = controller.createSession()
            assertTrue(successRes.isSuccess)
            assertEquals("pane-1", successRes.getOrNull()?.pane_id)
            assertNull(controller.state.value.createError)

            // not_allowed error
            transport.createResponse = Result.failure(RelayError("not_allowed", "directory not configured", 403))
            val notAllowedRes = controller.createSession()
            assertTrue(notAllowedRes.isFailure)
            assertEquals(RelayErrorKind.NOT_ALLOWED, controller.state.value.createError)

            // host_offline error
            transport.createResponse = Result.failure(RelayError("host_offline", "bridge is unreachable", 503))
            val hostOfflineRes = controller.createSession()
            assertTrue(hostOfflineRes.isFailure)
            assertEquals(RelayErrorKind.HOST_OFFLINE, controller.state.value.createError)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun optionsLoadFailureClassifiesError() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        transport.optionsResponses["offline-host"] = Result.failure(
            RelayError("host_offline", "host offline", 503)
        )
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "offline-host"
        )

        try {
            val state = awaitValue(controller.state) { it.optionsError != null }
            assertEquals(RelayErrorKind.HOST_OFFLINE, state.optionsError)
            assertNull(state.options)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun recentProjectsStorePersistsDeduplicatesOrdersNewestFirstAndCapsAtFive() {
        val kv = InMemoryKeyValueStore()
        val store = RecentProjectsStore(kv)

        for (i in 1..6) {
            store.record(RecentProject("main", "claude", "/Users/me/Code/p$i", updatedAtMs = i * 1000L))
        }
        val capped = store.load()
        assertEquals(5, capped.size)
        assertEquals("/Users/me/Code/p6", capped.first().folderPath)
        assertEquals("/Users/me/Code/p2", capped.last().folderPath)

        // A different agent kind in the same folder stays as its own recent entry.
        store.record(RecentProject("main", "opencode", "/Users/me/Code/p3", updatedAtMs = 9999L))
        val withSecondAgent = store.load()
        assertEquals(5, withSecondAgent.size)
        assertEquals(RecentProject("main", "opencode", "/Users/me/Code/p3", 9999L), withSecondAgent.first())
        assertTrue(withSecondAgent.any { it.agentKind == "claude" && it.folderPath == "/Users/me/Code/p3" })

        // Re-launching the exact same (host, agent, folder) deduplicates and moves it to the top.
        store.record(RecentProject("main", "claude", "/Users/me/Code/p3", updatedAtMs = 12_000L))
        val deduped = store.load()
        assertEquals(5, deduped.size)
        assertEquals(RecentProject("main", "claude", "/Users/me/Code/p3", 12_000L), deduped.first())
        assertEquals(1, deduped.count { it.agentKind == "claude" && it.folderPath == "/Users/me/Code/p3" })
    }

    @Test
    fun syncStartableHostsDoesNotSnapBackAfterUserSwitchesMachines() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "mac"
        )

        try {
            awaitValue(controller.state) { it.options != null }
            controller.selectHost("linux")
            awaitValue(controller.state) { it.selectedHostId == "linux" && it.options != null }
            controller.chooseFolder("/srv/api")

            // Host list churns while preferredHost is still "mac": user stays on "linux".
            val updatedHosts = listOf(
                HostInfo(id = "mac", name = "Mac", online = true, herdr_online = true),
                HostInfo(id = "linux", name = "Ubuntu", online = true, herdr_online = true),
                HostInfo(id = "extra", name = "Extra", online = true, herdr_online = true)
            )
            controller.syncStartableHosts(updatedHosts, preferredHost = "mac")
            assertEquals("linux", controller.state.value.selectedHostId)
            assertEquals("/srv/api", controller.state.value.chosenPath)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun sameHostPrefillValidatesUnsupportedAgentKindAgainstHostOptions() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "main"
        )

        try {
            awaitValue(controller.state) { it.options != null }
            // FakeSessionTransport allows ["claude", "opencode"]; "agy" is unsupported on "main".
            controller.prefillRecent(RecentProject("main", "agy", "/Users/me/Code/proj", 1000L))
            assertEquals("claude", controller.state.value.selectedKind)
            assertEquals("/Users/me/Code/proj", controller.state.value.chosenPath)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun visibleRecentProjectsSeedsFromActiveAgentsFiltersOfflineHostsAndOptionalMachine() {
        val hosts = listOf(
            HostInfo(id = "mac", name = "Mac", online = true, herdr_online = true),
            HostInfo(id = "linux", name = "Ubuntu", online = true, herdr_online = true),
            HostInfo(id = "off", name = "Offline", online = false, herdr_online = false)
        )
        val startable = sessionHosts(hosts)
        val activeAgents = listOf(
            AgentState(pane_id = "p1", agent = "claude", label = "aw", cwd = "/Users/me/agent-watch", host = "mac", updated_at = "2026-10-20T12:00:00Z"),
            AgentState(pane_id = "p2", agent = "opencode", label = "api", cwd = "/srv/api", host = "linux", updated_at = "2026-10-20T13:00:00Z"),
            AgentState(pane_id = "p3", agent = "agy", label = "dead", cwd = "/old", host = "off", updated_at = "2026-10-20T14:00:00Z")
        )

        // Cold start (empty store) seeds from active agents on online hosts, newest first.
        val seededAll = visibleRecentProjects(emptyList(), activeAgents, startable)
        assertEquals(listOf("linux", "mac"), seededAll.map { it.hostId })

        // Machine-filtered view shows only that machine's recents.
        val macOnly = visibleRecentProjects(emptyList(), activeAgents, startable, filterHostId = "mac")
        assertEquals(listOf("/Users/me/agent-watch"), macOnly.map { it.folderPath })

        // Stored recents win over active agents, still filtering out offline machines.
        val stored = listOf(
            RecentProject("off", "claude", "/old", 5000L),
            RecentProject("mac", "agy", "/Users/me/custom", 4000L)
        )
        val fromStore = visibleRecentProjects(stored, activeAgents, startable)
        assertEquals(listOf("/Users/me/custom"), fromStore.map { it.folderPath })
    }

    @Test
    fun prefillRecentSetsHostAgentFolderAndLabelWithoutClobberingAgentWhenOptionsLoad() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        transport.optionsResponses["box"] = Result.success(
            SessionOptionsResponse(kinds = listOf("claude", "opencode", "agy"), roots = listOf("/home/me/src"))
        )
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "main"
        )

        try {
            awaitValue(controller.state) { it.options != null }
            controller.prefillRecent(
                RecentProject(
                    hostId = "box",
                    agentKind = "agy",
                    folderPath = "/home/me/src/agent-watch",
                    updatedAtMs = 1000L
                )
            )
            val state = awaitValue(controller.state) { it.selectedHostId == "box" && it.options != null }
            assertEquals("box", state.selectedHostId)
            assertEquals("agy", state.selectedKind)
            assertEquals("/home/me/src/agent-watch", state.chosenPath)
            assertEquals("agent-watch", state.label)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun createSessionRecordsRecentProjectOnlyOnSuccess() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        val store = RecentProjectsStore(InMemoryKeyValueStore())
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "main",
            recentStore = store,
            clock = { 42_000L }
        )

        try {
            awaitValue(controller.state) { it.options != null }
            controller.selectKind("opencode")
            controller.chooseFolder("/Users/me/Code/proj")

            // Failure does not pollute recents.
            transport.createResponse = Result.failure(RelayError("host_offline", "offline", 503))
            assertTrue(controller.createSession().isFailure)
            assertTrue(store.load().isEmpty())

            // Success records the launched project.
            transport.createResponse = Result.success(
                SessionCreated(pane_id = "pane-1", host = "main", label = "proj", kind = "opencode")
            )
            assertTrue(controller.createSession().isSuccess)
            val recents = store.load()
            assertEquals(1, recents.size)
            assertEquals(RecentProject("main", "opencode", "/Users/me/Code/proj", 42_000L), recents.single())
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun folderBreadcrumbsBuildClickablePathSegmentsFromConfiguredRoot() {
        val roots = listOf("/Users/me/Code")
        assertEquals(
            listOf(FolderCrumb("Roots", "")),
            folderBreadcrumbs("", roots)
        )
        assertEquals(
            listOf(
                FolderCrumb("Roots", ""),
                FolderCrumb("Code", "/Users/me/Code"),
                FolderCrumb("personal", "/Users/me/Code/personal"),
                FolderCrumb("agent-watch", "/Users/me/Code/personal/agent-watch")
            ),
            folderBreadcrumbs("/Users/me/Code/personal/agent-watch", roots)
        )
    }

    @Test
    fun modelAndEffortSelectionResetsOnIncompatibleSwitchAndPassesToTransport() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        transport.optionsResponses["main"] = Result.success(
            SessionOptionsResponse(
                kinds = listOf("agy", "claude"),
                roots = listOf("/Users/me/Code"),
                models = mapOf(
                    "agy" to listOf(
                        ModelOption("gemini-4-neon", "Gemini 4 Neon", listOf("low", "medium", "high", "xhigh")),
                        ModelOption("gemini-pro-orchestrator-neon", "Orchestrator (Neon)")
                    ),
                    "claude" to listOf(
                        ModelOption("opus", "Opus", listOf("low", "medium", "high", "max"))
                    )
                )
            )
        )
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "main"
        )

        try {
            awaitValue(controller.state) { it.options != null }
            controller.chooseFolder("/Users/me/Code/proj")
            controller.selectModel("gemini-4-neon")
            controller.selectEffort("xhigh")
            assertEquals("gemini-4-neon", controller.state.value.selectedModel)
            assertEquals("xhigh", controller.state.value.selectedEffort)

            runBlocking { assertTrue(controller.createSession().isSuccess) }
            assertEquals("gemini-4-neon", transport.lastModel)
            assertEquals("xhigh", transport.lastEffort)

            // Switching to a fixed-effort model clears the incompatible effort.
            controller.selectModel("gemini-pro-orchestrator-neon")
            assertEquals("", controller.state.value.selectedEffort)

            // Switching agent kind clears both model and effort.
            controller.selectModel("gemini-4-neon")
            controller.selectEffort("high")
            controller.selectKind("claude")
            assertEquals("", controller.state.value.selectedModel)
            assertEquals("", controller.state.value.selectedEffort)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun formatModelEffortCombinesKnownFields() {
        assertEquals("Gemini 4 Neon · High", formatModelEffort("Gemini 4 Neon", "high"))
        assertEquals("Opus 5.5 · XHigh", formatModelEffort(" Opus 5.5 ", "xhigh"))
        assertEquals("Muse Spark 1.3 Free", formatModelEffort("Muse Spark 1.3 Free", null))
        assertEquals("Medium effort", formatModelEffort("", "medium"))
        assertNull(formatModelEffort(null, null))
        assertNull(formatModelEffort("  ", ""))
    }

    @Test
    fun initialPathOpensFolderBrowserInsideSelectedRoot() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val transport = FakeSessionTransport()
        val controller = NewSessionController(
            transport = transport,
            scope = scope,
            initialHostId = "bazzite",
            initialPath = "/home/gabriel/Code"
        )

        try {
            val state = awaitValue(controller.state) { it.folderListing != null }
            assertEquals("bazzite", state.selectedHostId)
            assertEquals("/home/gabriel/Code", state.viewPath)
            assertEquals("/home/gabriel/Code", state.folderListing?.path)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    private fun <T> awaitValue(flow: StateFlow<T>, timeoutMs: Long = 3000, condition: (T) -> Boolean): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val current = flow.value
            if (condition(current)) return current
            Thread.sleep(10)
        }
        throw AssertionError("Timed out waiting for condition; last value was ${flow.value}")
    }
}

private class FakeSessionTransport : SessionTransport {
    val optionsResponses = mutableMapOf<String, Result<SessionOptionsResponse>>()
    val foldersResponses = mutableMapOf<Pair<String, String?>, Result<FolderListResponse>>()
    var createResponse: Result<SessionCreated> = Result.success(
        SessionCreated(pane_id = "pane-1", host = "main", label = "agent-watch", kind = "claude")
    )
    var lastModel: String? = null
    var lastEffort: String? = null

    override suspend fun loadSessionOptions(hostId: String): Result<SessionOptionsResponse> =
        optionsResponses[hostId] ?: Result.success(
            SessionOptionsResponse(kinds = listOf("claude", "opencode"), roots = listOf("/Users/me/Code"))
        )

    override suspend fun listFolders(hostId: String, path: String?): Result<FolderListResponse> =
        foldersResponses[hostId to path] ?: Result.success(
            FolderListResponse(path = path ?: "", entries = listOf(FolderEntry("proj", "${path ?: ""}/proj")))
        )

    override suspend fun createSession(
        hostId: String,
        kind: String,
        cwd: String,
        title: String?,
        model: String?,
        effort: String?
    ): Result<SessionCreated> {
        lastModel = model
        lastEffort = effort
        return createResponse
    }
}
