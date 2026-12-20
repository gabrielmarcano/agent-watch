package com.gabriel.agentwatch.model

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ContractsTest {

    @Test
    fun testParseAgentStateGolden() {
        val file = File("../../pkg/model/testdata/agent_state.json")
        assertTrue("Golden file must exist at ${file.absolutePath}", file.exists())

        val json = file.readText()
        val gson = Gson()
        val state = gson.fromJson(json, AgentState::class.java)

        assertNotNull(state)
        assertEquals("w5:pAE", state.pane_id)
        assertEquals("main", state.host)
        assertEquals("claude", state.agent)
        assertEquals("my-app", state.label)
        assertEquals("my-app", state.name)
        assertEquals("Fix the login loop", state.title)
        assertEquals("/Users/me/Code/app", state.cwd)
        assertEquals("w5", state.workspace_id)
        assertEquals("work", state.workspace)
        assertEquals("blocked", state.status)
        assertFalse(state.focused)
        assertEquals(334L, state.state_change_seq)
        assertEquals("2026-09-23T17:04:05Z", state.updated_at)
        assertEquals(4, state.severity())
        assertEquals(0, state.background_agents) // omitted in the golden (omitempty)
        assertTrue(state.steps.isEmpty()) // omitted in the golden (omitempty)

        val prompt = state.prompt
        assertNotNull(prompt)
        assertEquals("permission", prompt!!.kind)
        assertEquals("Bash command", prompt.title)
        assertEquals("go test ./...", prompt.detail)
        assertEquals("fd6ff7388739252d", prompt.fingerprint)
        assertEquals(3, prompt.options.size)

        val opt1 = prompt.options[0]
        assertEquals("opt-1", opt1.id)
        assertEquals("Yes", opt1.label)
        assertEquals("allow_once", opt1.role)

        val opt2 = prompt.options[1]
        assertEquals("opt-2", opt2.id)
        assertEquals("Yes, and don't ask again for go test commands", opt2.label)
        assertEquals("allow_always", opt2.role)

        val opt3 = prompt.options[2]
        assertEquals("opt-3", opt3.id)
        assertEquals("No, and tell Claude what to do differently", opt3.label)
        assertEquals("deny", opt3.role)
    }

    @Test
    fun hostsParse() {
        // contracts §1.5, §1.6, §2.3: hosts in the snapshot and the host event, host on agent_removed.
        val snap = Gson().fromJson(
            """{"host_online":true,"herdr_online":false,"hosts":[{"id":"main","name":"Mac","online":true,"herdr_online":true},{"id":"box","name":"box","online":true,"herdr_online":false}],"agents":[],"generated_at":"t"}""",
            AgentsSnapshot::class.java
        )
        assertEquals(listOf("main", "box"), snap.hosts.map { it.id })
        assertEquals("Mac", snap.hosts[0].name)
        assertFalse(snap.hosts[1].herdr_online)
        val event = Gson().fromJson("""{"host_online":false,"herdr_online":false,"hosts":[{"id":"main","name":"Mac","online":false,"herdr_online":false}]}""", HostEvent::class.java)
        assertFalse(event.hosts[0].online)
        assertEquals("box", Gson().fromJson("""{"host":"box","pane_id":"w1:p1"}""", PaneRef::class.java).host)
    }

    @Test
    fun hostsAbsentFromAnOlderRelay() {
        val snap = Gson().fromJson("""{"host_online":true,"herdr_online":true,"agents":[],"generated_at":"t"}""", AgentsSnapshot::class.java)
        assertTrue(snap.hosts.isEmpty())
        assertEquals("", Gson().fromJson("""{"pane_id":"w1:p1"}""", PaneRef::class.java).host)
    }

    @Test
    fun backgroundAgentsParses() {
        // contracts §1.2: a working agent that only waits on its background agents.
        val state = Gson().fromJson(
            """{"pane_id":"w5:pAE","agent":"claude","label":"x","workspace_id":"w5","status":"working","focused":false,"state_change_seq":7,"background_agents":2,"updated_at":"2026-10-05T23:45:11Z"}""",
            AgentState::class.java
        )
        assertEquals(2, state.background_agents)
    }

    @Test
    fun stepsParse() {
        // contracts §1.2: a working agent with live task plan steps.
        val state = Gson().fromJson(
            """{"pane_id":"t1","agent":"agy","label":"x","workspace_id":"sp1","status":"working","focused":false,"state_change_seq":9,"steps":[{"title":"Search subtitles","status":"done"},{"title":"Verify sync","status":"in_progress"}],"updated_at":"2026-12-17T20:00:00Z"}""",
            AgentState::class.java
        )
        assertEquals(2, state.steps.size)
        assertEquals("Search subtitles", state.steps[0].title)
        assertEquals("done", state.steps[0].status)
        assertEquals("Verify sync", state.steps[1].title)
        assertEquals("in_progress", state.steps[1].status)
    }

    @Test
    fun bugReportResponseParses() {
        val resp = Gson().fromJson(
            """{"id":"a1b2c3d4","received_at":"2026-12-18T01:30:00Z","attachments":2}""",
            BugReportResponse::class.java
        )
        assertEquals("a1b2c3d4", resp.id)
        assertEquals("2026-12-18T01:30:00Z", resp.received_at)
        assertEquals(2, resp.attachments)
    }

    @Test
    fun backgroundTasksParse() {
        // contracts §1.2: a done agent with a shell and a monitor still running.
        val state = Gson().fromJson(
            """{"pane_id":"w5:pAE","agent":"claude","label":"x","workspace_id":"w5","status":"done","focused":false,"state_change_seq":7,"background_shells":1,"background_monitors":2,"updated_at":"2026-10-07T20:00:00Z"}""",
            AgentState::class.java
        )
        assertEquals(1, state.background_shells)
        assertEquals(2, state.background_monitors)
    }

    @Test
    fun optionDescriptionIsOptional() {
        // contracts §1.3: description is omitempty; the golden has none.
        val options = Gson().fromJson(
            """[{"id":"opt-1","label":"Verde","description":"Green","role":"choice"},{"id":"opt-2","label":"No","role":"deny"}]""",
            Array<PromptOption>::class.java
        )
        assertEquals("Green", options[0].description)
        assertEquals(null, options[1].description)
    }

    @Test
    fun testParseHistoryItemTimes() {
        val item = Gson().fromJson(
            """{"id":"h1","pane_id":"w1:p1","agent":"claude","label":"app","query":"q","response":"a","source":"transcript","asked_at":"2026-10-05T10:00:00Z","completed_at":"2026-10-05T10:01:00Z"}""",
            HistoryItem::class.java
        )
        assertEquals("2026-10-05T10:00:00Z", item.asked_at)
        assertEquals("2026-10-05T10:01:00Z", item.completed_at)

        // A relay that predates the field, or a screen capture, sends no asked_at.
        val old = Gson().fromJson(
            """{"id":"h2","pane_id":"w1:p1","agent":"claude","label":"app","response":"a","source":"screen","completed_at":"2026-10-05T10:01:00Z"}""",
            HistoryItem::class.java
        )
        assertEquals(null, old.asked_at)
        assertEquals(null, old.query_sender)
        assertEquals(null, old.response_kind)

        val peer = Gson().fromJson(
            """{"id":"h3","pane_id":"t1cx","agent":"claude","label":"coordinador","query":"Done","query_sender":{"kind":"agent","pane_id":"t7","host":"home","label":"review"},"response":"Thanks","source":"transcript","completed_at":"2026-11-26T22:00:00Z"}""",
            HistoryItem::class.java
        )
        assertEquals("agent", peer.query_sender?.kind)
        assertEquals("t7", peer.query_sender?.pane_id)
        assertEquals("home", peer.query_sender?.host)
        assertEquals("review", peer.query_sender?.label)
        assertEquals(null, peer.response_kind)

        val errItem = Gson().fromJson(
            """{"id":"h4","pane_id":"t1cx","agent":"claude","label":"coordinador","query":"fix it","response":"API Error: 529 Overloaded","response_kind":"error","source":"transcript","completed_at":"2026-12-07T12:00:00Z"}""",
            HistoryItem::class.java
        )
        assertEquals("error", errItem.response_kind)
    }

    @Test
    fun updateInfoParses() {
        // contracts §2.2: an Android build's metadata from GET /v1/updates/{app}.
        val info = Gson().fromJson(
            """{"app":"phone","version_code":5,"version_name":"0.4.0","sha256":"8f14e45fceea167a5a36dedd4bea2543f0f5d1c9ae4b5d6f8f9a0b1c2d3e4f50","size":12345678}""",
            UpdateInfo::class.java
        )
        assertEquals("phone", info.app)
        assertEquals(5L, info.version_code)
        assertEquals("0.4.0", info.version_name)
        assertEquals("8f14e45fceea167a5a36dedd4bea2543f0f5d1c9ae4b5d6f8f9a0b1c2d3e4f50", info.sha256)
        assertEquals(12345678L, info.size)
    }

    @Test
    fun sessionOptionsAndCreateModelsParse() {
        val opts = Gson().fromJson(
            """{"kinds":["agy","claude"],"roots":["/Users/me/Code"],"models":{"agy":[{"id":"gemini-4-neon","label":"Gemini 4 Neon","efforts":["low","medium","high","xhigh"]},{"id":"gemini-pro-orchestrator-neon","label":"Orchestrator (Neon)"}]}}""",
            SessionOptionsResponse::class.java
        )
        assertEquals(listOf("agy", "claude"), opts.kinds)
        assertEquals(2, opts.models?.get("agy")?.size)
        assertEquals("gemini-4-neon", opts.models?.get("agy")?.get(0)?.id)
        assertEquals("Gemini 4 Neon", opts.models?.get("agy")?.get(0)?.label)
        assertEquals(listOf("low", "medium", "high", "xhigh"), opts.models?.get("agy")?.get(0)?.efforts)
        assertEquals(emptyList<String>(), opts.models?.get("agy")?.get(1)?.efforts.orEmpty())

        // Older bridges omit models.
        val legacy = Gson().fromJson("""{"kinds":["claude"],"roots":["/code"]}""", SessionOptionsResponse::class.java)
        assertTrue(legacy.models.orEmpty().isEmpty())

        val reqJson = Gson().toJson(
            SessionCreateRequest(kind = "agy", cwd = "/code", label = "app", model = "gemini-4-neon", effort = "high")
        )
        val roundTrip = Gson().fromJson(reqJson, SessionCreateRequest::class.java)
        assertEquals("gemini-4-neon", roundTrip.model)
        assertEquals("high", roundTrip.effort)

        val setModelJson = Gson().toJson(SetModelRequest(model = "gemini-4-neon", effort = "xhigh", expected_seq = 42L))
        val setModel = Gson().fromJson(setModelJson, SetModelRequest::class.java)
        assertEquals("gemini-4-neon", setModel.model)
        assertEquals("xhigh", setModel.effort)
        assertEquals(42L, setModel.expected_seq)

        val child = Gson().fromJson(
            """{"pane_id":"t1fk","parent_pane_id":"t1d7","agent":"claude","label":"tutodemo2","workspace_id":"","status":"done","focused":false,"state_change_seq":3,"model":"Opus 5.5","effort":"high","updated_at":"2026-11-30T21:00:00Z"}""",
            AgentState::class.java
        )
        assertEquals("t1d7", child.parent_pane_id)
        assertEquals("Opus 5.5", child.model)
        assertEquals("high", child.effort)

        val withoutModel = Gson().fromJson(
            """{"pane_id":"t1fl","agent":"claude","label":"plain","workspace_id":"","status":"idle","focused":false,"state_change_seq":1,"updated_at":"2026-11-30T21:00:00Z"}""",
            AgentState::class.java
        )
        assertEquals(null, withoutModel.model)
        assertEquals(null, withoutModel.effort)

        val pushJson = Gson().toJson(PushRegisterRequest(token = "tok", subsession_push = "blocked"))
        val pushReq = Gson().fromJson(pushJson, PushRegisterRequest::class.java)
        assertEquals("blocked", pushReq.subsession_push)
    }

    @Test
    fun messageStatusAndAsyncPromptContractsParse() {
        val gson = Gson()
        val reqJson = gson.toJson(
            PromptRequest(text = "run tests", expected_seq = 12L, client_message_id = "msg-123", async = true)
        )
        val req = gson.fromJson(reqJson, PromptRequest::class.java)
        assertEquals("run tests", req.text)
        assertEquals(12L, req.expected_seq)
        assertEquals("msg-123", req.client_message_id)
        assertEquals(true, req.async)

        val resp = gson.fromJson("""{"ok":true,"message_id":"msg-123","status":"accepted"}""", CommandResponse::class.java)
        assertTrue(resp.ok)
        assertEquals("msg-123", resp.message_id)
        assertEquals("accepted", resp.status)

        val legacyResp = gson.fromJson("""{"ok":true}""", CommandResponse::class.java)
        assertTrue(legacyResp.ok)
        assertEquals(null, legacyResp.status)

        val snap = gson.fromJson(
            """{"host_online":true,"herdr_online":true,"agents":[],"messages":[{"id":"msg-123","host":"main","pane_id":"t2","status":"delivered","created_at":"2026-12-05T00:00:00Z","updated_at":"2026-12-05T00:00:01Z","delivered_at":"2026-12-05T00:00:01Z"}],"generated_at":"t"}""",
            AgentsSnapshot::class.java
        )
        assertEquals(1, snap.messages.size)
        val st = snap.messages.single()
        assertEquals("msg-123", st.id)
        assertEquals("main", st.host)
        assertEquals("t2", st.pane_id)
        assertEquals("delivered", st.status)
        assertEquals("2026-12-05T00:00:01Z", st.delivered_at)
    }

    @Test
    fun multiSelectAndAuthPromptContractsParse() {
        val gson = Gson()
        val ms = gson.fromJson(
            """{"kind":"question","title":"Pick features","options":[{"id":"opt-1","label":"Logs","role":"choice","selected":true},{"id":"opt-2","label":"Metrics","role":"choice"}],"fingerprint":"fp1","multi_select":true,"step":"2 of 4","steps":[{"title":"Stack","status":"done"},{"title":"Features","status":"in_progress"},{"title":"Submit","status":"pending"}],"can_go_back":true}""",
            PendingPrompt::class.java
        )
        assertTrue(ms.multi_select)
        assertEquals("2 of 4", ms.step)
        assertTrue(ms.options[0].selected)
        assertFalse(ms.options[1].selected)
        assertTrue(ms.can_go_back)
        assertEquals(3, ms.steps.size)
        assertEquals("Stack", ms.steps[0].title)
        assertEquals("done", ms.steps[0].status)
        assertEquals("in_progress", ms.steps[1].status)

        val navAnswer = gson.fromJson(
            gson.toJson(AnswerRequest(expected_seq = 12L, fingerprint = "fp1", navigate = "back")),
            AnswerRequest::class.java
        )
        assertEquals(null, navAnswer.option_id)
        assertEquals("back", navAnswer.navigate)

        val auth = gson.fromJson(
            """{"kind":"auth","title":"Sign in required","detail":"Open the URL below","options":[],"fingerprint":"fp2","auth_url":"https://accounts.google.com/o/oauth2/auth","accepts_text":true}""",
            PendingPrompt::class.java
        )
        assertEquals("auth", auth.kind)
        assertEquals("https://accounts.google.com/o/oauth2/auth", auth.auth_url)
        assertTrue(auth.accepts_text)

        val multiAnswer = gson.fromJson(
            gson.toJson(AnswerRequest(expected_seq = 10L, fingerprint = "fp1", option_ids = listOf("opt-1", "opt-2"))),
            AnswerRequest::class.java
        )
        assertEquals(null, multiAnswer.option_id)
        assertEquals(listOf("opt-1", "opt-2"), multiAnswer.option_ids)

        val textAnswer = gson.fromJson(
            gson.toJson(AnswerRequest(expected_seq = 11L, fingerprint = "fp2", text = "4/abc")),
            AnswerRequest::class.java
        )
        assertEquals(null, textAnswer.option_id)
        assertEquals("4/abc", textAnswer.text)
    }

    @Test
    fun testResolveTargetAgent() {
        val a1 = AgentState(pane_id = "p1", label = "Agent 1", status = "working", updated_at = "2026-09-23T10:00:00Z")
        val a2 = AgentState(pane_id = "p2", label = "Agent 2", status = "done", updated_at = "2026-09-23T11:00:00Z")
        val a3 = AgentState(pane_id = "p3", label = "Agent 3", status = "done", updated_at = "2026-09-23T12:00:00Z")
        val a4 = AgentState(pane_id = "p4", label = "Agent 4", status = "idle", focused = true, updated_at = "2026-09-23T09:00:00Z")

        val list = listOf(a1, a2, a3, a4)

        // 1. Pinned agent matches
        assertEquals("p1", resolveTargetAgent(list, "p1")?.pane_id)

        // 2. Pinned agent not in list -> falls back to done with latest updated_at (a3)
        assertEquals("p3", resolveTargetAgent(list, "nonexistent")?.pane_id)

        // 3. No pinned agent -> falls back to done with latest updated_at (a3)
        assertEquals("p3", resolveTargetAgent(list, null)?.pane_id)

        // 4. No done agents -> falls back to focused
        val listNoDone = listOf(a1, a4)
        assertEquals("p4", resolveTargetAgent(listNoDone, null)?.pane_id)
        // ... unless several hosts are online (each herdr has its own focused pane)
        assertEquals(null, resolveTargetAgent(listNoDone, null, useFocused = false))

        // 5. No pinned, no done, no focused -> no target (ARCHITECTURE.md §4b): never an arbitrary first agent
        val listNoFocused = listOf(a1)
        assertEquals(null, resolveTargetAgent(listNoFocused, null))
        assertEquals(null, resolveTargetAgent(listNoFocused, "gone"))

        // 6. Empty list -> null
        assertEquals(null, resolveTargetAgent(emptyList(), "p1"))
    }
}
