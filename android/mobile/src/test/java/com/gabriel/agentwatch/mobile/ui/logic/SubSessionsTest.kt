package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubSessionsTest {

    private fun agent(
        pane: String,
        label: String = pane,
        status: String = "idle",
        parent: String? = null,
        updatedAt: String = "2026-11-30T21:00:00Z",
        host: String = "main"
    ) = AgentState(
        pane_id = pane,
        agent = "claude",
        label = label,
        status = status,
        updated_at = updatedAt,
        host = host,
        parent_pane_id = parent
    )

    @Test
    fun groupsChildrenAndFlattensGrandchildrenToOneLevel() {
        val root = agent("t1", "coordinador", status = "done")
        val child1 = agent("t2", "tutodemo2", status = "done", parent = "t1")
        val child2 = agent("t3", "tutocanvas", status = "blocked", parent = "t1")
        val grandchild = agent("t4", "helper", status = "working", parent = "t2")
        val standalone = agent("t5", "agent-watch", status = "idle")

        val families = groupSessionFamilies(listOf(root, child1, child2, grandchild, standalone))
        assertEquals(2, families.size)

        val comm = families[0]
        assertEquals("t1", comm.parent.pane_id)
        assertTrue(comm.isCommunity)
        assertEquals(listOf("t2", "t3", "t4"), comm.children.map { it.pane_id })
        assertTrue(comm.hasBlocked)
        assertEquals("blocked", familyMostUrgentStatus(comm))
        assertEquals("t3", familyPreviewChild(comm, emptyMap())?.pane_id)

        val solo = families[1]
        assertEquals("t5", solo.parent.pane_id)
        assertFalse(solo.isCommunity)
        assertTrue(solo.children.isEmpty())
    }

    @Test
    fun orphansArePromotedToStandaloneChats() {
        val orphan = agent("t9", "orphan-worker", status = "done", parent = "t-dead")
        val families = groupSessionFamilies(listOf(orphan))
        assertEquals(1, families.size)
        assertEquals("t9", families[0].parent.pane_id)
        assertFalse(families[0].isCommunity)
        assertNull(parentOf(listOf(orphan), orphan))
    }

    @Test
    fun parentLookupFindsRootForChildAndGrandchild() {
        val root = agent("t1", "coordinador")
        val child = agent("t2", "tutodemo2", parent = "t1")
        val list = listOf(root, child)

        assertNull(parentOf(list, root))
        assertEquals("t1", parentOf(list, child)?.pane_id)
        assertEquals("t1", familyForAgent(list, AgentKey("main", "t2"))?.parent?.pane_id)
    }
}
