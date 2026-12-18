package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HistoryItem
import com.gabriel.agentwatch.model.PendingPrompt
import com.google.gson.Gson
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BugReportContextTest {

    @Test
    fun buildBugReportContextJsonIncludesFullActiveStateAndCapsHistory() {
        val agent = AgentState(
            pane_id = "t4",
            agent = "agy",
            label = "gabriel",
            status = "blocked",
            prompt = PendingPrompt(
                kind = "unknown",
                title = "Approve Bash",
                raw_tail = "> 1. Yes, run command\n  2. Yes, always",
                fingerprint = "fp-99"
            ),
            host = "home",
            model = "Gemini 4 Hydrogen",
            effort = "medium"
        )
        val history = (1..8).map { i ->
            HistoryItem(id = "h-$i", pane_id = "t4", agent = "agy", query = "q$i", response = "r$i")
        }
        val json = buildBugReportContextJson(
            appVersion = "0.13.0",
            appVersionCode = 44,
            androidSdk = 36,
            deviceModel = "Pixel 9",
            screen = "chat",
            stale = false,
            hostOnline = true,
            herdrOnline = true,
            lastError = null,
            activeAgent = agent,
            recentHistory = history,
            pendingMessages = listOf("hello")
        )

        val obj = Gson().fromJson(json, JsonObject::class.java)
        assertEquals("0.13.0", obj.get("app_version").asString)
        assertEquals(44, obj.get("app_version_code").asInt)
        assertEquals("chat", obj.get("screen").asString)
        assertEquals(5, obj.getAsJsonArray("recent_history").size())
        assertEquals("fp-99", obj.getAsJsonObject("active_agent").getAsJsonObject("prompt").get("fingerprint").asString)
        assertFalse(json.contains("Bearer"))
        assertTrue(json.contains("Approve Bash"))
    }
}
