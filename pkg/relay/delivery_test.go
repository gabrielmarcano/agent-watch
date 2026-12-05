package relay

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

func waitForCondition(t *testing.T, timeout time.Duration, fn func() bool, desc string) {
	t.Helper()
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		if fn() {
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
	t.Fatalf("timed out waiting for %s", desc)
}

func readSSEMessageStatus(t *testing.T, ch <-chan sseEvent, timeout time.Duration) model.MessageStatus {
	t.Helper()
	deadline := time.After(timeout)
	for {
		select {
		case ev := <-ch:
			if ev.Name != "message_status" {
				continue
			}
			var ms model.MessageStatus
			if err := json.Unmarshal(ev.Data, &ms); err != nil {
				t.Fatalf("unmarshal message_status: %v", err)
			}
			return ms
		case <-deadline:
			t.Fatalf("timed out waiting for SSE message_status")
		}
	}
}

func TestDeliveryManagerAcceptedToDeliveredAndIdempotency(t *testing.T) {
	st := NewState()
	st.AddHost("mac", "Mac")
	st.SetHost("mac", true, true)
	st.ReplaceAll("mac", []model.AgentState{
		{PaneID: "t2", Agent: "claude", Label: "app", Status: model.StatusIdle, StateChangeSeq: 7},
	})

	sub, subCh := st.Subscribe()
	defer st.Unsubscribe(sub)

	gate := make(chan struct{})
	var calls atomic.Int32
	dm := NewDeliveryManager(st, func(ctx context.Context, hostID string, cmd model.CommandMsg) model.CommandResultMsg {
		calls.Add(1)
		<-gate
		return model.CommandResultMsg{OK: true}
	})
	defer dm.Close()

	target := commandTarget{host: "mac", pane: "t2"}
	req := model.PromptRequest{Text: "run tests", ExpectedSeq: 7, ClientMessageID: "msg-1", Async: true}

	code, resp, errCode, errMsg := dm.SubmitPrompt(target, req)
	if errCode != "" || code != http.StatusAccepted || resp.Status != "accepted" || resp.MessageID != "msg-1" {
		t.Fatalf("SubmitPrompt = (%d, %+v, %q, %q), want 202 accepted", code, resp, errCode, errMsg)
	}

	ev1 := readSSEMessageStatus(t, subCh, time.Second)
	if ev1.ID != "msg-1" || ev1.Status != model.MessageStatusAccepted {
		t.Fatalf("first SSE event = %+v, want accepted", ev1)
	}

	// Idempotent replay while accepted returns 202 and does not call runner a second time.
	code2, resp2, errCode2, _ := dm.SubmitPrompt(target, req)
	if errCode2 != "" || code2 != http.StatusAccepted || resp2.Status != "accepted" {
		t.Fatalf("replay while accepted = (%d, %+v, %q)", code2, resp2, errCode2)
	}

	close(gate)

	ev2 := readSSEMessageStatus(t, subCh, time.Second)
	if ev2.ID != "msg-1" || ev2.Status != model.MessageStatusDelivered || ev2.DeliveredAt == "" {
		t.Fatalf("second SSE event = %+v, want delivered with delivered_at", ev2)
	}
	if calls.Load() != 1 {
		t.Fatalf("runner calls = %d, want 1", calls.Load())
	}

	// Idempotent replay after delivery returns 200 delivered without calling runner again.
	code3, resp3, errCode3, _ := dm.SubmitPrompt(target, req)
	if errCode3 != "" || code3 != http.StatusOK || resp3.Status != "delivered" {
		t.Fatalf("replay after delivered = (%d, %+v, %q)", code3, resp3, errCode3)
	}
	if calls.Load() != 1 {
		t.Fatalf("runner calls after delivered replay = %d, want 1", calls.Load())
	}

	// Snapshot includes the recent delivery status for reconnect/multi-device sync.
	snap := st.Snapshot()
	if len(snap.Messages) != 1 || snap.Messages[0].ID != "msg-1" || snap.Messages[0].Status != model.MessageStatusDelivered {
		t.Fatalf("snapshot messages = %+v, want single delivered msg-1", snap.Messages)
	}
}

func TestDeliveryManagerOfflineHoldAndReconnectFlush(t *testing.T) {
	st := NewState()
	st.AddHost("mac", "Mac")
	st.ReplaceAll("mac", []model.AgentState{
		{PaneID: "t2", Agent: "claude", Label: "app", Status: model.StatusIdle, StateChangeSeq: 11},
	})
	st.SetHost("mac", false, false) // Host offline while user submits

	sub, subCh := st.Subscribe()
	defer st.Unsubscribe(sub)

	var mu sync.Mutex
	var gotSeqs []uint64
	dm := NewDeliveryManager(st, func(ctx context.Context, hostID string, cmd model.CommandMsg) model.CommandResultMsg {
		mu.Lock()
		gotSeqs = append(gotSeqs, cmd.ExpectedSeq)
		mu.Unlock()
		return model.CommandResultMsg{OK: true}
	})
	defer dm.Close()

	target := commandTarget{host: "mac", pane: "t2"}
	code, resp, errCode, _ := dm.SubmitPrompt(target, model.PromptRequest{
		Text:            "wake up",
		ExpectedSeq:     11,
		ClientMessageID: "msg-offline",
		Async:           true,
	})
	if errCode != "" || code != http.StatusAccepted || resp.Status != "accepted" {
		t.Fatalf("SubmitPrompt while offline = (%d, %+v, %q)", code, resp, errCode)
	}
	ev1 := readSSEMessageStatus(t, subCh, time.Second)
	if ev1.Status != model.MessageStatusAccepted {
		t.Fatalf("want accepted, got %+v", ev1)
	}

	mu.Lock()
	if len(gotSeqs) != 0 {
		t.Fatalf("runner must not be called while host offline, got %v", gotSeqs)
	}
	mu.Unlock()

	// Host reconnects and reports herdr online -> held message dispatches with original expected_seq.
	st.SetHost("mac", true, true)
	dm.OnHostReady("mac")

	ev2 := readSSEMessageStatus(t, subCh, time.Second)
	if ev2.ID != "msg-offline" || ev2.Status != model.MessageStatusDelivered {
		t.Fatalf("want delivered after reconnect, got %+v", ev2)
	}
	mu.Lock()
	defer mu.Unlock()
	if len(gotSeqs) != 1 || gotSeqs[0] != 11 {
		t.Fatalf("expected runner seq [11], got %v", gotSeqs)
	}
}

func TestDeliveryManagerOfflineHoldExpiresAndBlockedRejects(t *testing.T) {
	st := NewState()
	st.AddHost("mac", "Mac")
	st.ReplaceAll("mac", []model.AgentState{
		{PaneID: "t2", Agent: "claude", Label: "app", Status: model.StatusIdle, StateChangeSeq: 3},
	})
	st.SetHost("mac", false, false)

	sub, subCh := st.Subscribe()
	defer st.Unsubscribe(sub)

	var calls atomic.Int32
	dm := NewDeliveryManager(st, func(ctx context.Context, hostID string, cmd model.CommandMsg) model.CommandResultMsg {
		calls.Add(1)
		return model.CommandResultMsg{OK: true}
	})
	dm.offlineHoldTTL = 40 * time.Millisecond
	defer dm.Close()

	target := commandTarget{host: "mac", pane: "t2"}
	dm.SubmitPrompt(target, model.PromptRequest{
		Text:            "will expire",
		ExpectedSeq:     3,
		ClientMessageID: "msg-exp",
		Async:           true,
	})
	_ = readSSEMessageStatus(t, subCh, time.Second) // accepted
	evFail := readSSEMessageStatus(t, subCh, time.Second)
	if evFail.ID != "msg-exp" || evFail.Status != model.MessageStatusFailed || evFail.ErrorCode != string(model.ErrHostOffline) {
		t.Fatalf("want expired host_offline failure, got %+v", evFail)
	}

	// Now test reconnect when pane became blocked -> fails with agent_blocked without calling runner.
	dm.offlineHoldTTL = time.Minute
	dm.SubmitPrompt(target, model.PromptRequest{
		Text:            "while blocked",
		ExpectedSeq:     3,
		ClientMessageID: "msg-blocked",
		Async:           true,
	})
	_ = readSSEMessageStatus(t, subCh, time.Second) // accepted

	st.ReplaceAll("mac", []model.AgentState{
		{PaneID: "t2", Agent: "claude", Label: "app", Status: model.StatusBlocked, StateChangeSeq: 4, Prompt: &model.PendingPrompt{Fingerprint: "fp"}},
	})
	st.SetHost("mac", true, true)
	dm.OnHostReady("mac")

	evBlocked := readSSEMessageStatus(t, subCh, time.Second)
	if evBlocked.ID != "msg-blocked" || evBlocked.Status != model.MessageStatusFailed || evBlocked.ErrorCode != string(model.ErrAgentBlocked) {
		t.Fatalf("want agent_blocked failure, got %+v", evBlocked)
	}
	if calls.Load() != 0 {
		t.Fatalf("runner must not be called for expired/blocked held prompts, got %d calls", calls.Load())
	}
}

func TestDeliveryManagerEnforcesPerPaneCapAndFailHost(t *testing.T) {
	st := NewState()
	st.AddHost("mac", "Mac")
	st.ReplaceAll("mac", []model.AgentState{
		{PaneID: "t2", Agent: "claude", Label: "app", Status: model.StatusIdle, StateChangeSeq: 1},
	})
	st.SetHost("mac", false, false)

	dm := NewDeliveryManager(st, func(ctx context.Context, hostID string, cmd model.CommandMsg) model.CommandResultMsg {
		return model.CommandResultMsg{OK: true}
	})
	defer dm.Close()

	target := commandTarget{host: "mac", pane: "t2"}
	for i := 0; i < maxHeldPerPane; i++ {
		code, _, errCode, _ := dm.SubmitPrompt(target, model.PromptRequest{Text: "hi", ExpectedSeq: 1, Async: true})
		if errCode != "" || code != http.StatusAccepted {
			t.Fatalf("item %d: got (%d, %q), want 202", i, code, errCode)
		}
	}
	// 11th held message hits rate_limited.
	_, _, errCode, _ := dm.SubmitPrompt(target, model.PromptRequest{Text: "overflow", ExpectedSeq: 1, Async: true})
	if errCode != model.ErrRateLimited {
		t.Fatalf("overflow error = %q, want rate_limited", errCode)
	}

	dm.FailHost("mac", model.ErrHostOffline, "host revoked")
	waitForCondition(t, time.Second, func() bool {
		snap := st.Snapshot()
		if len(snap.Messages) != maxHeldPerPane {
			return false
		}
		for _, m := range snap.Messages {
			if m.Status != model.MessageStatusFailed {
				return false
			}
		}
		return true
	}, "all held messages marked failed on FailHost")
}

func TestPromptEndpointAsyncReturns202(t *testing.T) {
	srv, _ := setupTestServer(t)

	code, _, err := srv.Auth().GeneratePairCode()
	if err != nil {
		t.Fatalf("GeneratePairCode: %v", err)
	}
	pairBody, _ := json.Marshal(model.PairRequest{Code: code, DeviceName: "Pixel 8 Pro"})
	pairReq := httptest.NewRequest(http.MethodPost, "/v1/pair", bytes.NewReader(pairBody))
	pairRec := httptest.NewRecorder()
	srv.Handler().ServeHTTP(pairRec, pairReq)
	if pairRec.Code != http.StatusOK {
		t.Fatalf("pair status = %d: %s", pairRec.Code, pairRec.Body.String())
	}
	var paired model.PairResponse
	if err := json.Unmarshal(pairRec.Body.Bytes(), &paired); err != nil {
		t.Fatalf("decode pair: %v", err)
	}
	devTok := paired.DeviceToken

	srv.State().AddHost("main", "Mac")
	srv.State().ReplaceAll("main", []model.AgentState{
		{PaneID: "t2", Agent: "claude", Label: "app", Status: model.StatusIdle, StateChangeSeq: 5},
	})
	srv.State().SetHost("main", false, false)

	body, _ := json.Marshal(model.PromptRequest{
		Text:            "hello async",
		ExpectedSeq:     5,
		ClientMessageID: "http-async-1",
		Async:           true,
	})
	req := httptest.NewRequest(http.MethodPost, "/v1/hosts/main/agents/t2/prompt", bytes.NewReader(body))
	req.Header.Set("Authorization", "Bearer "+devTok)
	rec := httptest.NewRecorder()
	srv.Handler().ServeHTTP(rec, req)

	if rec.Code != http.StatusAccepted {
		t.Fatalf("status = %d, want 202; body = %s", rec.Code, rec.Body.String())
	}
	var resp model.CommandResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if !resp.OK || resp.MessageID != "http-async-1" || resp.Status != "accepted" {
		t.Fatalf("response = %+v, want ok/http-async-1/accepted", resp)
	}
}
