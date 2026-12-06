package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HostInfo
import com.gabriel.agentwatch.model.SessionOptionsResponse
import com.gabriel.agentwatch.ui.logic.shownStatus

/** Reachability of a host's bridge and its local herdr-core daemon. */
enum class MachineHealth {
    ONLINE,
    HERDR_STOPPED,
    OFFLINE
}

/** Derives a machine's health state from the relay's [HostInfo] flags. */
fun HostInfo.health(): MachineHealth = when {
    !online -> MachineHealth.OFFLINE
    !herdr_online -> MachineHealth.HERDR_STOPPED
    else -> MachineHealth.ONLINE
}

/** Status counts for the chats currently reported by one machine. */
data class MachineAgentBreakdown(
    val total: Int = 0,
    val waiting: Int = 0,
    val working: Int = 0,
    val done: Int = 0,
    val idle: Int = 0
)

/** Aggregates agent lifecycle states for [hostId] using the same shown-status rules as the chat list. */
fun machineAgentBreakdown(agents: List<AgentState>, hostId: String): MachineAgentBreakdown {
    var total = 0
    var waiting = 0
    var working = 0
    var done = 0
    var idle = 0
    for (agent in agents) {
        if (agent.host != hostId) continue
        total++
        when (agent.shownStatus()) {
            "blocked" -> waiting++
            "working" -> working++
            "done" -> done++
            else -> idle++
        }
    }
    return MachineAgentBreakdown(
        total = total,
        waiting = waiting,
        working = working,
        done = done,
        idle = idle
    )
}

/** Fleet-wide counts displayed in the Machines screen overview strip. */
data class MachinesOverview(
    val totalMachines: Int = 0,
    val onlineMachines: Int = 0,
    val totalAgents: Int = 0,
    val waitingAgents: Int = 0
)

/** Summarises machine availability and active chats across all known [hosts]. */
fun machinesOverview(hosts: List<HostInfo>, agents: List<AgentState>): MachinesOverview {
    val hostIds = hosts.mapTo(HashSet(hosts.size)) { it.id }
    val matchingAgents = if (hostIds.isEmpty()) agents else agents.filter { it.host in hostIds }
    return MachinesOverview(
        totalMachines = hosts.size,
        onlineMachines = hosts.count { it.online && it.herdr_online },
        totalAgents = matchingAgents.size,
        waitingAgents = matchingAgents.count { it.needsAnswer() }
    )
}

/**
 * Whether the phone can start a new session on [host] right now: the host and its herdr must be
 * online, and its bridge must advertise at least one configured root and agent kind.
 */
fun canStartSessionOnMachine(host: HostInfo, options: SessionOptionsResponse?): Boolean =
    host.online &&
        host.herdr_online &&
        !options?.roots.isNullOrEmpty() &&
        sessionKinds(options).isNotEmpty()

/**
 * Whether the machine's opaque [HostInfo.id] adds useful information next to [HostInfo.name]
 * (e.g. "Mac" with id "main", but not "Bazzite" with id "bazzite").
 */
fun showHostIdSubtitle(host: HostInfo): Boolean {
    val name = host.name.trim()
    val id = host.id.trim()
    return name.isNotEmpty() && id.isNotEmpty() && !name.equals(id, ignoreCase = true)
}

private val HOME_PREFIX_REGEX = Regex("^/(?:Users|home|var/home)/[^/]+(?:/(.*))?$")

/**
 * Shortens absolute Unix home directories (`/Users/<user>/…`, `/home/<user>/…`, `/var/home/<user>/…`)
 * to `~` or `~/…` for compact display on machine cards. Other paths are returned trimmed.
 */
fun compactRootPath(path: String): String {
    val trimmed = path.trim().let { if (it.length > 1) it.trimEnd('/') else it }
    if (trimmed.isEmpty()) return ""
    val match = HOME_PREFIX_REGEX.matchEntire(trimmed) ?: return trimmed
    val rest = match.groupValues[1]
    return if (rest.isEmpty()) "~" else "~/$rest"
}
