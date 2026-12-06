package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.SessionOptionsResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MachinesTest {

    private fun host(
        id: String,
        name: String = id,
        online: Boolean = true,
        herdrOnline: Boolean = true
    ) = HostInfo(id = id, name = name, online = online, herdr_online = herdrOnline)

    private fun agent(
        pane: String,
        host: String,
        status: String,
        backgroundAgents: Int = 0
    ) = AgentState(
        pane_id = pane,
        host = host,
        agent = "claude",
        label = pane,
        workspace_id = "sp1",
        status = status,
        focused = false,
        state_change_seq = 1,
        background_agents = backgroundAgents,
        updated_at = "2026-12-05T10:00:00Z"
    )

    @Test
    fun health_classifiesOnlineHerdrStoppedAndOffline() {
        assertEquals(MachineHealth.ONLINE, host("main", online = true, herdrOnline = true).health())
        assertEquals(MachineHealth.HERDR_STOPPED, host("home", online = true, herdrOnline = false).health())
        assertEquals(MachineHealth.OFFLINE, host("bazzite", online = false, herdrOnline = false).health())
        assertEquals(MachineHealth.OFFLINE, host("bazzite", online = false, herdrOnline = true).health())
    }

    @Test
    fun machineAgentBreakdown_countsPerHostAndHonorsBackgroundDone() {
        val agents = listOf(
            agent("t1", "main", "blocked"),
            agent("t2", "main", "working"),
            agent("t3", "main", "working", backgroundAgents = 2), // shownStatus == "done"
            agent("t4", "main", "done"),
            agent("t5", "main", "idle"),
            agent("t6", "main", "unknown"),
            agent("t7", "home", "blocked")
        )

        val main = machineAgentBreakdown(agents, "main")
        assertEquals(MachineAgentBreakdown(total = 6, waiting = 1, working = 1, done = 2, idle = 2), main)

        val home = machineAgentBreakdown(agents, "home")
        assertEquals(MachineAgentBreakdown(total = 1, waiting = 1, working = 0, done = 0, idle = 0), home)

        val bazzite = machineAgentBreakdown(agents, "bazzite")
        assertEquals(MachineAgentBreakdown(), bazzite)
    }

    @Test
    fun machinesOverview_summarizesOnlineHostsAndWaitingChats() {
        val hosts = listOf(
            host("main", "Mac", online = true, herdrOnline = true),
            host("home", "Home", online = true, herdrOnline = false),
            host("bazzite", "Bazzite", online = false, herdrOnline = false)
        )
        val agents = listOf(
            agent("t1", "main", "blocked"),
            agent("t2", "main", "working"),
            agent("t3", "home", "idle"),
            agent("t4", "orphan", "blocked")
        )

        val overview = machinesOverview(hosts, agents)
        assertEquals(
            MachinesOverview(totalMachines = 3, onlineMachines = 1, totalAgents = 3, waitingAgents = 1),
            overview
        )
    }

    @Test
    fun canStartSessionOnMachine_requiresOnlineHerdrRootsAndKinds() {
        val online = host("main", online = true, herdrOnline = true)
        val offline = host("bazzite", online = false, herdrOnline = false)
        val noHerdr = host("home", online = true, herdrOnline = false)
        val configured = SessionOptionsResponse(kinds = listOf("claude", "agy"), roots = listOf("/Users/g/Code"))
        val noRoots = SessionOptionsResponse(kinds = listOf("claude"), roots = emptyList())
        val noKinds = SessionOptionsResponse(kinds = emptyList(), roots = listOf("/Users/g/Code"))

        assertTrue(canStartSessionOnMachine(online, configured))
        assertFalse(canStartSessionOnMachine(online, null))
        assertFalse(canStartSessionOnMachine(online, noRoots))
        assertFalse(canStartSessionOnMachine(online, noKinds))
        assertFalse(canStartSessionOnMachine(offline, configured))
        assertFalse(canStartSessionOnMachine(noHerdr, configured))
    }

    @Test
    fun showHostIdSubtitle_hidesDuplicateCaseInsensitiveNames() {
        assertTrue(showHostIdSubtitle(host("main", "Mac")))
        assertFalse(showHostIdSubtitle(host("home", "Home")))
        assertFalse(showHostIdSubtitle(host("bazzite", "Bazzite")))
        assertFalse(showHostIdSubtitle(host("bazzite", "")))
    }

    @Test
    fun compactRootPath_shortensMacLinuxAndAtomicFedoraHomes() {
        assertEquals("~/Code/personal", compactRootPath("/Users/gabriel/Code/personal"))
        assertEquals("~", compactRootPath("/home/gabriel"))
        assertEquals("~", compactRootPath("/home/gabriel/"))
        assertEquals("~/Code", compactRootPath("/var/home/gabriel/Code/"))
        assertEquals("/opt/projects", compactRootPath("/opt/projects"))
        assertEquals("/", compactRootPath("/"))
        assertEquals("", compactRootPath("   "))
    }
}
