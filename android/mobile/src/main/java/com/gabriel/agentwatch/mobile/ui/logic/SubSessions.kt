package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HistoryItem
import com.gabriel.agentwatch.model.key

/**
 * One root entry in the phone's chat list: either a standalone chat ([children] empty) or a
 * WhatsApp-Community-style session family ([parent] + >=1 live sub-sessions).
 */
data class SessionFamily(
    val parent: AgentState,
    val children: List<AgentState> = emptyList()
) {
    val isCommunity: Boolean get() = children.isNotEmpty()
    val allMembers: List<AgentState> get() = if (children.isEmpty()) listOf(parent) else listOf(parent) + children
    val blockedCount: Int get() = allMembers.count { it.status == "blocked" }
    val hasBlocked: Boolean get() = blockedCount > 0
}

/**
 * Groups live [agents] into 1-level [SessionFamily] entries:
 * - Children (`parent_pane_id` non-blank) attach to their top-level live ancestor on the same host
 *   (grandchildren flatten to 1 level).
 * - Orphans (parent no longer in [agents]) are promoted to normal standalone chats.
 * - Cycles are guarded with a visited set.
 */
fun groupSessionFamilies(agents: List<AgentState>): List<SessionFamily> {
    if (agents.isEmpty()) return emptyList()
    val byKey = agents.associateBy { it.key }
    val childrenByRoot = LinkedHashMap<AgentKey, MutableList<AgentState>>()
    val roots = mutableListOf<AgentState>()

    fun rootAncestorOf(agent: AgentState): AgentState {
        var current = agent
        val visited = hashSetOf(current.key)
        while (true) {
            val parentId = current.parent_pane_id?.trim().orEmpty()
            if (parentId.isEmpty()) return current
            val parentKey = AgentKey(current.host, parentId)
            if (parentKey in visited) return current
            val parent = byKey[parentKey] ?: return current
            visited += parentKey
            current = parent
        }
    }

    for (agent in agents) {
        val root = rootAncestorOf(agent)
        if (root.key == agent.key) {
            roots += agent
        } else {
            childrenByRoot.getOrPut(root.key) { mutableListOf() }.add(agent)
        }
    }

    return roots.map { root ->
        SessionFamily(
            parent = root,
            children = childrenByRoot[root.key].orEmpty()
        )
    }
}

/** Finds the [SessionFamily] containing [target] (whether [target] is the parent or a child). */
fun familyForAgent(agents: List<AgentState>, target: AgentKey): SessionFamily? =
    groupSessionFamilies(agents).firstOrNull { family ->
        family.parent.key == target || family.children.any { it.key == target }
    }

/** Returns the top-level parent of [agent] if [agent] is a sub-session, or null for root/orphan chats. */
fun parentOf(agents: List<AgentState>, agent: AgentState): AgentState? {
    if (agent.parent_pane_id.isNullOrBlank()) return null
    val family = familyForAgent(agents, agent.key) ?: return null
    return family.parent.takeIf { it.key != agent.key }
}

/** Highest urgency status across all members of [family] (`blocked > working > done > idle > unknown`). */
fun familyMostUrgentStatus(family: SessionFamily): String {
    fun rank(status: String): Int = when (status) {
        "blocked" -> 4
        "working" -> 3
        "done" -> 2
        "idle" -> 1
        else -> 0
    }
    return family.allMembers.maxByOrNull { rank(it.status) }?.status ?: family.parent.status
}

/**
 * Picks which child to highlight in a Community row's subtitle (`child ▸ preview`):
 * prefers a blocked child first, then the most recently active child.
 */
fun familyPreviewChild(
    family: SessionFamily,
    lastTurns: Map<AgentKey, HistoryItem>
): AgentState? {
    if (family.children.isEmpty()) return null
    val blocked = family.children.firstOrNull { it.status == "blocked" }
    if (blocked != null) return blocked
    return family.children.maxByOrNull { child ->
        child.lastActivity(listOfNotNull(lastTurns[child.key])).toEpochMilli()
    } ?: family.children.first()
}
