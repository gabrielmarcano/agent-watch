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
