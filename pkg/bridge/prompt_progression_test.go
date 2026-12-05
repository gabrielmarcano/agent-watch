package bridge

import (
	"context"
	"testing"
	"time"

	"github.com/gabrielmarcano/agent-monitor/pkg/herdr"
	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

const agyTrustScreen = `Accessing workspace:

/tmp/aw-sandbox

Do you trust the contents of this project?

Antigravity CLI requires permission to read, edit, and execute files here.

> Yes, I trust this folder
  No, exit

  ↑/↓ Navigate · enter Confirm
`

const claudeStep1Screen = `────────────────────────────────────────────────────────────────────────────────
←  ☐ Step1  ☐ Step2  ✔ Submit  →

First question?

❯ 1. Alpha
  2. Beta

Enter to select · Tab/Arrow keys to navigate · Esc to cancel
`

const claudeStep2Screen = `────────────────────────────────────────────────────────────────────────────────
←  ☒ Step1  ☐ Step2  ✔ Submit  →

Second question?

❯ 1. Gamma
  2. Delta

Enter to select · Tab/Arrow keys to navigate · Esc to cancel
`

func drainUpdatesUntil(t *testing.T, ch <-chan any, timeout time.Duration, match func(model.AgentUpdateMsg) bool) (model.AgentUpdateMsg, bool) {
	t.Helper()
	deadline := time.After(timeout)
	for {
		select {
		case raw := <-ch:
			if upd, ok := raw.(model.AgentUpdateMsg); ok && match(upd) {
				return upd, true
			}
		case <-deadline:
			return model.AgentUpdateMsg{}, false
		}
	}
}

func TestEngine_ReparsesBlockedWhenStatusMsgChangesAtSameSeq(t *testing.T) {
	h := newTestHarness(t)
	h.engine.AuthGraceCap = 20 * time.Millisecond

	h.server.SetAgents([]map[string]any{
		{
			"pane_id":          "t1",
			"agent":            "agy",
			"agent_status":     "blocked",
			"status_kind":      "auth",
			"status_msg":       "Sign in required",
			"state_change_seq": 100,
		},
	})
	h.server.SetScreen("t1", "visible", "Loading...")

	if _, err := h.syncer.Refresh(context.Background()); err != nil {
		t.Fatalf("refresh 1: %v", err)
	}
	if _, ok := drainUpdatesUntil(t, h.relayMsgs, time.Second, func(u model.AgentUpdateMsg) bool {
		return u.Agent.PaneID == "t1" && u.Agent.Prompt != nil && u.Agent.Prompt.Title == "Sign in required"
	}); !ok {
		t.Fatal("timed out waiting for initial Sign in required prompt")
	}

	// Now agy finishes silent auth and shows workspace trust at the SAME StateChangeSeq.
	h.server.SetScreen("t1", "visible", agyTrustScreen)
	h.server.SetAgents([]map[string]any{
		{
			"pane_id":          "t1",
			"agent":            "agy",
			"agent_status":     "blocked",
			"status_kind":      "permission",
			"status_msg":       "Trust this folder?",
			"state_change_seq": 100,
		},
	})
	if _, err := h.syncer.Refresh(context.Background()); err != nil {
		t.Fatalf("refresh 2: %v", err)
	}

	upd, ok := drainUpdatesUntil(t, h.relayMsgs, time.Second, func(u model.AgentUpdateMsg) bool {
		return u.Agent.PaneID == "t1" && u.Agent.Prompt != nil && u.Agent.Prompt.Kind == model.PromptPermission
	})
	if !ok {
		t.Fatal("expected bridge to re-parse and publish workspace trust prompt when StatusMsg changed at same seq")
	}
	if upd.Agent.Prompt.Title != "Do you trust the contents of this project?" {
		t.Errorf("Title = %q, want workspace trust title", upd.Agent.Prompt.Title)
	}
	if len(upd.Agent.Prompt.Options) != 2 || upd.Agent.Prompt.Options[0].Role != model.RoleAllowOnce {
		t.Errorf("unexpected options: %+v", upd.Agent.Prompt.Options)
	}
}

func TestEngine_AuthSettleGraceAbsorbsTransientAgyFlash(t *testing.T) {
	h := newTestHarness(t)
	h.engine.AuthGraceCap = 120 * time.Millisecond

	h.server.SetAgents([]map[string]any{
		{
			"pane_id":          "t2",
			"agent":            "agy",
			"agent_status":     "blocked",
			"status_kind":      "auth",
			"status_msg":       "Sign in required",
			"state_change_seq": 100,
		},
	})
	h.server.SetScreen("t2", "visible", "")

	if _, err := h.syncer.Refresh(context.Background()); err != nil {
		t.Fatalf("refresh 1: %v", err)
	}

	// Within the grace window, agy transitions to Trust this folder? (same seq).
	time.Sleep(35 * time.Millisecond)
	h.server.SetScreen("t2", "visible", agyTrustScreen)
	h.server.SetAgents([]map[string]any{
		{
			"pane_id":          "t2",
			"agent":            "agy",
			"agent_status":     "blocked",
			"status_kind":      "permission",
			"status_msg":       "Trust this folder?",
			"state_change_seq": 100,
		},
	})
	if _, err := h.syncer.Refresh(context.Background()); err != nil {
		t.Fatalf("refresh 2: %v", err)
	}

	deadline := time.After(400 * time.Millisecond)
	sawTrust := false
	for !sawTrust {
		select {
		case raw := <-h.relayMsgs:
			upd, ok := raw.(model.AgentUpdateMsg)
			if !ok || upd.Agent.PaneID != "t2" || upd.Agent.Prompt == nil {
				continue
			}
			if upd.Agent.Prompt.Kind == model.PromptUnknown && upd.Agent.Prompt.Title == "Sign in required" {
				t.Fatalf("transient Sign in required leaked to relay during auth settle grace: %+v", upd.Agent.Prompt)
			}
			if upd.Agent.Prompt.Kind == model.PromptPermission {
				sawTrust = true
			}
		case <-deadline:
			t.Fatal("timed out waiting for workspace trust prompt")
		}
	}
}

func TestCommands_AnswerRechecksInPlaceMultiStepPrompt(t *testing.T) {
	h := newTestHarness(t)
	h.engine.OnHerdrOnline(true, herdr.Pong{Version: "0.1.22", Protocol: 1})

	h.server.SetAgents([]map[string]any{
		{
			"pane_id":          "t3",
			"agent":            "claude",
			"agent_status":     "blocked",
			"status_kind":      "question",
			"status_msg":       "Question",
			"state_change_seq": 200,
		},
	})
	h.server.SetScreen("t3", "visible", claudeStep1Screen)
	if _, err := h.syncer.Refresh(context.Background()); err != nil {
		t.Fatalf("refresh: %v", err)
	}

	step1, ok := drainUpdatesUntil(t, h.relayMsgs, time.Second, func(u model.AgentUpdateMsg) bool {
		return u.Agent.PaneID == "t3" && u.Agent.Prompt != nil && u.Agent.Prompt.Title == "First question?"
	})
	if !ok {
		t.Fatal("timed out waiting for step 1 prompt")
	}

	// Hold terminal.keys so we flip the screen to Step 2 right as the keys land.
	hold := h.server.HoldNext("terminal.keys")

	h.engine.HandleRelayMessage(model.CommandMsg{
		Type:        model.WireCommand,
		RequestID:   "req-step1",
		Action:      "answer",
		PaneID:      "t3",
		OptionID:    "opt-1",
		ExpectedSeq: 200,
		Fingerprint: step1.Agent.Prompt.Fingerprint,
	})

	<-hold.Received()
	h.server.SetScreen("t3", "visible", claudeStep2Screen)
	hold.Release()

	// Bridge must accept the answer AND automatically publish Step 2 over the wire.
	gotResult := false
	gotStep2 := false
	deadline := time.After(time.Second)
	for !(gotResult && gotStep2) {
		select {
		case raw := <-h.relayMsgs:
			switch m := raw.(type) {
			case model.CommandResultMsg:
				if m.RequestID == "req-step1" {
					if !m.OK {
						t.Fatalf("command failed: %s %s", m.ErrorCode, m.Message)
					}
					gotResult = true
				}
			case model.AgentUpdateMsg:
				if m.Agent.PaneID == "t3" && m.Agent.Prompt != nil && m.Agent.Prompt.Title == "Second question?" {
					gotStep2 = true
				}
			}
		case <-deadline:
			t.Fatalf("timed out waiting for step 2 progression (gotResult=%v gotStep2=%v)", gotResult, gotStep2)
		}
	}
}

func TestCommands_AnswerMultiSelectAndAuthText(t *testing.T) {
	h := newTestHarness(t)
	h.engine.OnHerdrOnline(true, herdr.Pong{Version: "0.1.22", Protocol: 1})

	const multiSelectScreen = `────────────────────────────────────────────────────────────────────────────────
←  ☒ Stack  ☐ Features  ✔ Submit  →

Which features?

❯ 1. [ ] Logs
  2. [✓] Metrics
  3. [ ] Tracing
  4. [ ] Type something.
    Next
────────────────────────────────────────────────────────────────────────────────
Space to toggle · Enter to select · Esc to cancel
`
	const authCodeScreen = ` Open the URL below in your browser:
 ────────────────────────────────────────
 https://accounts.google.com/o/oauth2/auth?state=abc
 ────────────────────────────────────────
 After authenticating, copy the code displayed in the browser and paste it below:

 authorization code...
`

	h.server.SetAgents([]map[string]any{
		{
			"pane_id":          "t4",
			"agent":            "claude",
			"agent_status":     "blocked",
			"status_kind":      "question",
			"status_msg":       "Question",
			"state_change_seq": 300,
		},
		{
			"pane_id":          "t5",
			"agent":            "agy",
			"agent_status":     "blocked",
			"status_kind":      "auth",
			"status_msg":       "Sign in required",
			"state_change_seq": 400,
		},
	})
	h.server.SetScreen("t4", "visible", multiSelectScreen)
	h.server.SetScreen("t5", "visible", authCodeScreen)

	if _, err := h.syncer.Refresh(context.Background()); err != nil {
		t.Fatalf("refresh: %v", err)
	}

	var msPrompt, authPrompt *model.PendingPrompt
	deadline := time.After(time.Second)
	for msPrompt == nil || authPrompt == nil {
		select {
		case raw := <-h.relayMsgs:
			upd, ok := raw.(model.AgentUpdateMsg)
			if !ok || upd.Agent.Prompt == nil {
				continue
			}
			if upd.Agent.PaneID == "t4" && upd.Agent.Prompt.MultiSelect {
				msPrompt = upd.Agent.Prompt
			}
			if upd.Agent.PaneID == "t5" && upd.Agent.Prompt.Kind == model.PromptAuth && upd.Agent.Prompt.AcceptsText {
				authPrompt = upd.Agent.Prompt
			}
		case <-deadline:
			t.Fatalf("timed out waiting for prompts (ms=%v auth=%v)", msPrompt != nil, authPrompt != nil)
		}
	}

	awaitCmdResult := func(reqID string) model.CommandResultMsg {
		t.Helper()
		dl := time.After(time.Second)
		for {
			select {
			case raw := <-h.relayMsgs:
				if r, ok := raw.(model.CommandResultMsg); ok && r.RequestID == reqID {
					return r
				}
			case <-dl:
				t.Fatalf("timed out waiting for result %s", reqID)
			}
		}
	}

	// 1. Text answer on a non-auth prompt MUST be rejected (ADR-0008).
	h.engine.HandleRelayMessage(model.CommandMsg{
		Type:        model.WireCommand,
		RequestID:   "req-text-on-ms",
		Action:      model.ActionAnswer,
		PaneID:      "t4",
		Text:        "sneaky",
		ExpectedSeq: 300,
		Fingerprint: msPrompt.Fingerprint,
	})
	if res := awaitCmdResult("req-text-on-ms"); res.OK || res.ErrorCode != "prompt_changed" {
		t.Fatalf("text on non-auth prompt: got ok=%v code=%q, want prompt_changed", res.OK, res.ErrorCode)
	}

	// 1b. Single option_id on a multi_select prompt MUST be rejected (ADR-0008).
	h.engine.HandleRelayMessage(model.CommandMsg{
		Type:        model.WireCommand,
		RequestID:   "req-single-on-ms",
		Action:      model.ActionAnswer,
		PaneID:      "t4",
		OptionID:    "opt-1",
		ExpectedSeq: 300,
		Fingerprint: msPrompt.Fingerprint,
	})
	if res := awaitCmdResult("req-single-on-ms"); res.OK || res.ErrorCode != "invalid_request" {
		t.Fatalf("single option_id on multi_select: got ok=%v code=%q, want invalid_request", res.OK, res.ErrorCode)
	}

	// 2. Multi-select option_ids sends atomic toggle + Enter keys.
	h.engine.HandleRelayMessage(model.CommandMsg{
		Type:        model.WireCommand,
		RequestID:   "req-ms-ok",
		Action:      model.ActionAnswer,
		PaneID:      "t4",
		OptionIDs:   []string{"opt-1", "opt-3"},
		ExpectedSeq: 300,
		Fingerprint: msPrompt.Fingerprint,
	})
	if res := awaitCmdResult("req-ms-ok"); !res.OK {
		t.Fatalf("multi-select answer failed: %s %s", res.ErrorCode, res.Message)
	}

	// 3. Auth text answer succeeds and sends via terminal.send.
	h.engine.HandleRelayMessage(model.CommandMsg{
		Type:        model.WireCommand,
		RequestID:   "req-auth-ok",
		Action:      model.ActionAnswer,
		PaneID:      "t5",
		Text:        "4/oauth-code-123",
		ExpectedSeq: 400,
		Fingerprint: authPrompt.Fingerprint,
	})
	if res := awaitCmdResult("req-auth-ok"); !res.OK {
		t.Fatalf("auth text answer failed: %s %s", res.ErrorCode, res.Message)
	}

	var sawKeys, sawSend bool
	for _, c := range h.server.Calls() {
		if c.Method == "terminal.keys" && c.Params["terminal"] == "t4" {
			sawKeys = true
		}
		if c.Method == "terminal.send" && c.Params["terminal"] == "t5" && c.Params["text"] == "4/oauth-code-123" {
			sawSend = true
		}
	}
	if !sawKeys {
		t.Error("expected terminal.keys call for multi-select answer")
	}
	if !sawSend {
		t.Error("expected terminal.send call for auth code text answer")
	}
}

func TestEngine_FallbackAuthPromptAndCancel(t *testing.T) {
	h := newTestHarness(t)
	h.engine.OnHerdrOnline(true, herdr.Pong{Version: "0.1.22", Protocol: 1})
	h.engine.AuthGraceCap = 15 * time.Millisecond

	h.server.SetAgents([]map[string]any{
		{
			"pane_id":          "t6",
			"agent":            "agy",
			"agent_status":     "blocked",
			"status_kind":      "auth",
			"status_msg":       "Sign in required",
			"state_change_seq": 500,
		},
	})
	h.server.SetScreen("t6", "visible", "Waiting for browser sign-in...")

	if _, err := h.syncer.Refresh(context.Background()); err != nil {
		t.Fatalf("refresh: %v", err)
	}
	upd, ok := drainUpdatesUntil(t, h.relayMsgs, time.Second, func(u model.AgentUpdateMsg) bool {
		return u.Agent.PaneID == "t6" && u.Agent.Prompt != nil
	})
	if !ok {
		t.Fatal("timed out waiting for fallback auth prompt")
	}
	if upd.Agent.Prompt.Kind != model.PromptAuth || upd.Agent.Prompt.AcceptsText || len(upd.Agent.Prompt.Options) != 0 {
		t.Fatalf("unexpected fallback auth prompt: %+v", upd.Agent.Prompt)
	}

	h.engine.HandleRelayMessage(model.CommandMsg{
		Type:        model.WireCommand,
		RequestID:   "req-cancel-auth",
		Action:      model.ActionCancel,
		PaneID:      "t6",
		ExpectedSeq: 500,
		Fingerprint: upd.Agent.Prompt.Fingerprint,
	})
	deadline := time.After(time.Second)
	for {
		select {
		case raw := <-h.relayMsgs:
			if r, ok := raw.(model.CommandResultMsg); ok && r.RequestID == "req-cancel-auth" {
				if !r.OK {
					t.Fatalf("cancel on fallback auth prompt failed: %s %s", r.ErrorCode, r.Message)
				}
				return
			}
		case <-deadline:
			t.Fatal("timed out waiting for cancel result")
		}
	}
}
