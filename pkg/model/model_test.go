package model_test

import (
	"bytes"
	"encoding/json"
	"errors"
	"net/http"
	"os"
	"reflect"
	"strings"
	"testing"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

func TestGoldenAgentState(t *testing.T) {
	state := model.AgentState{
		PaneID:         "w5:pAE",
		Host:           "main",
		Agent:          "claude",
		Label:          "my-app",
		Name:           "my-app",
		Title:          "Fix the login loop",
		CWD:            "/Users/me/Code/app",
		WorkspaceID:    "w5",
		Workspace:      "work",
		Status:         model.StatusBlocked,
		Focused:        false,
		StateChangeSeq: 334,
		Prompt: &model.PendingPrompt{
			Kind:   model.PromptPermission,
			Title:  "Bash command",
			Detail: "go test ./...",
			Options: []model.PromptOption{
				{ID: "opt-1", Label: "Yes", Role: model.RoleAllowOnce},
				{ID: "opt-2", Label: "Yes, and don't ask again for go test commands", Role: model.RoleAllowAlways},
				{ID: "opt-3", Label: "No, and tell Claude what to do differently", Role: model.RoleDeny},
			},
			Fingerprint: "fd6ff7388739252d",
		},
		UpdatedAt: "2026-09-23T17:04:05Z",
	}

	gotBytes, err := json.MarshalIndent(state, "", "  ")
	if err != nil {
		t.Fatalf("MarshalIndent failed: %v", err)
	}
	gotBytes = append(gotBytes, '\n')

	wantBytes, err := os.ReadFile("testdata/agent_state.json")
	if err != nil {
		t.Fatalf("ReadFile failed: %v", err)
	}

	if !bytes.Equal(gotBytes, wantBytes) {
		t.Errorf("Golden JSON mismatch:\nGot:\n%s\nWant:\n%s", string(gotBytes), string(wantBytes))
	}
}

func TestOmittedFields(t *testing.T) {
	// Non-blocked state should omit prompt
	state := model.AgentState{
		PaneID:         "w1:p1",
		Agent:          "agy",
		Label:          "worker",
		WorkspaceID:    "w1",
		Status:         model.StatusWorking,
		StateChangeSeq: 10,
		UpdatedAt:      model.Now(),
	}

	data, err := json.Marshal(state)
	if err != nil {
		t.Fatalf("Marshal failed: %v", err)
	}

	if bytes.Contains(data, []byte(`"prompt"`)) {
		t.Errorf("Expected prompt to be omitted in non-blocked state, got: %s", string(data))
	}
	if bytes.Contains(data, []byte(`"background_agents"`)) {
		t.Errorf("Expected background_agents to be omitted when 0, got: %s", string(data))
	}
	if bytes.Contains(data, []byte(`"model"`)) || bytes.Contains(data, []byte(`"effort"`)) {
		t.Errorf("Expected model and effort to be omitted when empty, got: %s", string(data))
	}
	if bytes.Contains(data, []byte(`"steps"`)) {
		t.Errorf("Expected steps to be omitted when empty, got: %s", string(data))
	}

	// A working agent that only waits on its background agents (contracts.md §1.2).
	state.BackgroundAgents = 2
	state.Model = "Gemini 4 Neon"
	state.Effort = "high"
	state.Steps = []model.AgentStep{
		{Title: "Search subtitles", Status: model.StepDone},
		{Title: "Verify sync", Status: model.StepInProgress},
	}
	data, _ = json.Marshal(state)
	if !bytes.Contains(data, []byte(`"background_agents":2`)) {
		t.Errorf("Expected background_agents:2, got: %s", string(data))
	}
	var back model.AgentState
	if err := json.Unmarshal(data, &back); err != nil || back.BackgroundAgents != 2 || back.Model != "Gemini 4 Neon" || back.Effort != "high" || !reflect.DeepEqual(back.Steps, state.Steps) {
		t.Errorf("round trip: %+v, %v", back, err)
	}

	// Unknown prompt should serialize options as [] not null
	prompt := model.PendingPrompt{
		Kind:        model.PromptUnknown,
		Title:       "Unknown prompt",
		Options:     []model.PromptOption{},
		Fingerprint: "12345678abcdef01",
		RawTail:     "line 1\nline 2",
	}

	pData, err := json.Marshal(prompt)
	if err != nil {
		t.Fatalf("Marshal failed: %v", err)
	}

	if !bytes.Contains(pData, []byte(`"options":[]`)) {
		t.Errorf("Expected options:[], got: %s", string(pData))
	}

	// An option without a description omits the field; its text is the label alone.
	plain := model.PromptOption{ID: "opt-1", Label: "Yes", Role: model.RoleAllowOnce}
	oData, _ := json.Marshal(plain)
	if bytes.Contains(oData, []byte(`"description"`)) {
		t.Errorf("Expected description to be omitted, got: %s", string(oData))
	}
	if plain.Text() != "Yes" {
		t.Errorf("Text() = %q", plain.Text())
	}
	described := model.PromptOption{ID: "opt-2", Label: "Verde", Description: "Green", Role: model.RoleChoice}
	if described.Text() != "Verde Green" {
		t.Errorf("Text() = %q, want the label, a space and the description", described.Text())
	}
}

func TestRoundTrip(t *testing.T) {
	structs := []any{
		model.AgentState{
			PaneID:         "p1",
			Agent:          "claude",
			Label:          "test",
			Status:         model.StatusIdle,
			StateChangeSeq: 1,
			UpdatedAt:      model.Now(),
		},
		model.PendingPrompt{
			Kind:        model.PromptPermission,
			Title:       "Title",
			Detail:      "Detail",
			Options:     []model.PromptOption{{ID: "opt-1", Label: "Yes", Role: model.RoleAllowOnce}},
			Fingerprint: "abcdef0123456789",
		},
		model.HistoryItem{
			ID:          "hist-1",
			PaneID:      "p1",
			Agent:       "claude",
			Label:       "test",
			Query:       "hello",
			Response:    "world",
			Source:      "transcript",
			CompletedAt: model.Now(),
		},
		model.AgentsSnapshot{
			HostOnline:  true,
			HerdrOnline: true,
			Agents:      []model.AgentState{},
			GeneratedAt: model.Now(),
		},
		model.PairRequest{Code: "123456", DeviceName: "Watch"},
		model.PairResponse{DeviceID: "dev1", DeviceToken: "tok1"},
		model.PairCodeResponse{Code: "654321", ExpiresAt: model.Now()},
		model.HostStatusResponse{HostOnline: true, HerdrOnline: true, Devices: 1, Agents: 2},
		model.HistoryResponse{Items: []model.HistoryItem{}},
		model.PromptRequest{Text: "ls", ExpectedSeq: 5},
		model.AnswerRequest{OptionID: "opt-1", ExpectedSeq: 5, Fingerprint: "fp"},
		model.CancelRequest{ExpectedSeq: 5},
		model.PushRegisterRequest{Platform: "fcm", Token: "tok"},
		model.UpdateInfo{App: "phone", VersionCode: 5, VersionName: "0.4.0", SHA256: "abc123", Size: 42},
		model.CommandResponse{OK: true},
		model.ErrorResponse{Error: model.ErrorBody{Code: "invalid_request", Message: "bad"}},
		model.HelloMsg{
			Type:          model.WireHello,
			Version:       "0.2.0",
			Host:          "my-mac",
			HerdrVersion:  "0.9.1",
			HerdrProtocol: 22,
			HerdrOnline:   true,
		},
		model.HerdrStatusMsg{Type: model.WireHerdrStatus, HerdrOnline: false},
		model.HostPresenceMsg{Type: model.WireHostPresence, IdleSeconds: 30, Locked: false},
		model.SnapshotMsg{Type: model.WireSnapshot, Agents: []model.AgentState{}},
		model.AgentUpdateMsg{Type: model.WireAgentUpdate, Agent: model.AgentState{PaneID: "p1"}},
		model.AgentRemovedMsg{Type: model.WireAgentRemoved, PaneID: "p1"},
		model.HistoryItemMsg{Type: model.WireHistoryItem, Item: model.HistoryItem{ID: "h1"}},
		model.CommandMsg{
			Type:        model.WireCommand,
			RequestID:   "req-1",
			Action:      "prompt",
			PaneID:      "p1",
			ExpectedSeq: 2,
			Text:        "hello",
		},
		model.CommandResultMsg{
			Type:      model.WireCommandResult,
			RequestID: "req-1",
			OK:        true,
		},
		model.ResyncMsg{Type: model.WireResync},
	}

	for _, s := range structs {
		b, err := json.Marshal(s)
		if err != nil {
			t.Fatalf("Marshal(%T) failed: %v", s, err)
		}
		target := reflect.New(reflect.TypeOf(s)).Interface()
		if err := json.Unmarshal(b, target); err != nil {
			t.Fatalf("Unmarshal(%T) failed: %v", s, err)
		}
		elem := reflect.ValueOf(target).Elem().Interface()
		if !reflect.DeepEqual(s, elem) {
			t.Errorf("Round-trip mismatch for %T:\nSent: %+v\nGot:  %+v", s, s, elem)
		}
	}
}

func TestUpdateInfo(t *testing.T) {
	for _, app := range []string{model.UpdateAppPhone, model.UpdateAppWatch} {
		if !model.ValidUpdateApp(app) {
			t.Errorf("ValidUpdateApp(%q) = false", app)
		}
	}
	for _, app := range []string{"", "Phone", "android", "phone/watch"} {
		if model.ValidUpdateApp(app) {
			t.Errorf("ValidUpdateApp(%q) = true", app)
		}
	}
	if got := model.ErrUpdateUnavailable.HTTPStatus(); got != http.StatusNotFound {
		t.Errorf("ErrUpdateUnavailable.HTTPStatus() = %d, want 404", got)
	}
}

func TestDecodeWire(t *testing.T) {
	cases := []struct {
		json     string
		wantType reflect.Type
	}{
		{`{"type":"hello","version":"0.2.0","host":"mac","herdr_version":"0.9.1","herdr_protocol":22,"herdr_online":true}`, reflect.TypeOf(model.HelloMsg{})},
		{`{"type":"herdr_status","herdr_online":true}`, reflect.TypeOf(model.HerdrStatusMsg{})},
		{`{"type":"host_presence","idle_seconds":42,"locked":false}`, reflect.TypeOf(model.HostPresenceMsg{})},
		{`{"type":"snapshot","agents":[]}`, reflect.TypeOf(model.SnapshotMsg{})},
		{`{"type":"agent_update","agent":{"pane_id":"p1","agent":"claude","label":"l","workspace_id":"w","status":"idle","focused":false,"state_change_seq":1,"updated_at":"2026-09-23T17:04:05Z"}}`, reflect.TypeOf(model.AgentUpdateMsg{})},
		{`{"type":"agent_removed","pane_id":"p1"}`, reflect.TypeOf(model.AgentRemovedMsg{})},
		{`{"type":"history_item","item":{"id":"h1","pane_id":"p1","agent":"claude","label":"l","response":"resp","source":"screen","completed_at":"2026-09-23T17:04:05Z"}}`, reflect.TypeOf(model.HistoryItemMsg{})},
		{`{"type":"command","request_id":"r1","action":"prompt","pane_id":"p1","expected_seq":1}`, reflect.TypeOf(model.CommandMsg{})},
		{`{"type":"command_result","request_id":"r1","ok":true}`, reflect.TypeOf(model.CommandResultMsg{})},
		{`{"type":"resync"}`, reflect.TypeOf(model.ResyncMsg{})},
	}

	for _, c := range cases {
		msg, err := model.DecodeWire([]byte(c.json))
		if err != nil {
			t.Errorf("DecodeWire(%s) failed: %v", c.json, err)
			continue
		}
		if reflect.TypeOf(msg) != c.wantType {
			t.Errorf("DecodeWire(%s) = %T, want %v", c.json, msg, c.wantType)
		}
	}

	// Unknown type should error with ErrUnknownType
	_, err := model.DecodeWire([]byte(`{"type":"nope"}`))
	if err == nil || !errors.Is(err, model.ErrUnknownType) {
		t.Errorf("DecodeWire(nope) expected ErrUnknownType, got: %v", err)
	}

	// Malformed JSON should error
	_, err = model.DecodeWire([]byte(`{not json`))
	if err == nil {
		t.Errorf("DecodeWire(invalid json) expected error, got nil")
	}
}

func TestFingerprint(t *testing.T) {
	fp1 := model.Fingerprint(model.PromptPermission, "Title", "Detail", []string{"Yes", "No"})
	fp2 := model.Fingerprint(model.PromptPermission, "Title", "Detail", []string{"Yes", "No"})
	if fp1 != fp2 {
		t.Errorf("Fingerprint should be deterministic, got %s != %s", fp1, fp2)
	}
	if len(fp1) != 16 {
		t.Errorf("Fingerprint length should be 16, got %d (%s)", len(fp1), fp1)
	}

	fp3 := model.Fingerprint(model.PromptPermission, "Title", "Detail", []string{"Yes", "No, cancel"})
	if fp1 == fp3 {
		t.Errorf("Fingerprint should change when label changes")
	}
}

func TestHistoryID(t *testing.T) {
	id1 := model.HistoryID("w1:p1", "session-uuid", "query", "response")
	id2 := model.HistoryID("w1:p1", "session-uuid", "query", "response")
	if id1 != id2 {
		t.Errorf("HistoryID should be deterministic, got %s != %s", id1, id2)
	}
	if len(id1) != 16 {
		t.Errorf("HistoryID length should be 16, got %d (%s)", len(id1), id1)
	}
}

func TestHistoryItemQuerySenderJSON(t *testing.T) {
	item := model.HistoryItem{
		ID:       "h1",
		PaneID:   "t1cx",
		Agent:    "claude",
		Label:    "coordinador",
		Query:    "Two bugs in x.rs",
		Response: "Looking into them.",
		Source:   "transcript",
		QuerySender: &model.QuerySender{
			Kind:   "agent",
			PaneID: "t7",
			Host:   "home",
			Label:  "review",
		},
		CompletedAt: "2026-11-26T22:00:00Z",
	}
	raw, err := json.Marshal(item)
	if err != nil {
		t.Fatalf("marshal: %v", err)
	}
	var got model.HistoryItem
	if err := json.Unmarshal(raw, &got); err != nil {
		t.Fatalf("unmarshal: %v", err)
	}
	if got.QuerySender == nil || *got.QuerySender != *item.QuerySender {
		t.Fatalf("QuerySender round-trip = %+v, want %+v", got.QuerySender, item.QuerySender)
	}

	// Owner turn omits query_sender.
	owner := model.HistoryItem{ID: "h2", PaneID: "t1cx", Response: "ok", Source: "transcript", CompletedAt: "2026-11-26T22:00:00Z"}
	ownerRaw, err := json.Marshal(owner)
	if err != nil {
		t.Fatalf("marshal owner: %v", err)
	}
	if strings.Contains(string(ownerRaw), "query_sender") {
		t.Errorf("owner item should omit query_sender: %s", ownerRaw)
	}
	if strings.Contains(string(ownerRaw), "response_kind") {
		t.Errorf("normal reply should omit response_kind: %s", ownerRaw)
	}

	errItem := model.HistoryItem{
		ID:           "h3",
		PaneID:       "t1cx",
		Response:     "API Error: 529 Overloaded",
		ResponseKind: "error",
		Source:       "transcript",
		CompletedAt:  "2026-12-07T12:00:00Z",
	}
	errRaw, err := json.Marshal(errItem)
	if err != nil {
		t.Fatalf("marshal error item: %v", err)
	}
	var gotErr model.HistoryItem
	if err := json.Unmarshal(errRaw, &gotErr); err != nil {
		t.Fatalf("unmarshal error item: %v", err)
	}
	if gotErr.ResponseKind != "error" {
		t.Errorf("ResponseKind round-trip = %q, want %q", gotErr.ResponseKind, "error")
	}
}

func TestTruncateUTF8(t *testing.T) {
	s := "Hello World"
	if got := model.TruncateUTF8(s, 20); got != s {
		t.Errorf("TruncateUTF8 with max > len = %q, want %q", got, s)
	}

	// Multi-byte runes: ñ is 2 bytes (0xC3, 0xB1)
	// "ñññ" is 6 bytes.
	ñ3 := "ñññ"
	// Truncating to 5 bytes: must cut at 4 bytes (2 characters), not in middle of 3rd char
	cut := model.TruncateUTF8(ñ3, 5)
	want := "ññ\n\n…[truncated]"
	if cut != want {
		t.Errorf("TruncateUTF8 multi-byte = %q, want %q", cut, want)
	}
}

func TestSortAgents(t *testing.T) {
	agents := []model.AgentState{
		{Label: "Z", Status: model.StatusIdle},
		{Label: "B", Status: model.StatusBlocked},
		{Label: "A", Status: model.StatusBlocked},
		{Label: "D", Status: model.StatusDone},
		{Label: "W", Status: model.StatusWorking},
		{Label: "U", Status: model.StatusUnknown},
	}

	model.SortAgents(agents)

	// Expected order:
	// 1. Blocked: A, B (label asc)
	// 2. Done: D
	// 3. Working: W
	// 4. Idle: Z
	// 5. Unknown: U
	expectedLabels := []string{"A", "B", "D", "W", "Z", "U"}
	for i, a := range agents {
		if a.Label != expectedLabels[i] {
			t.Errorf("SortAgents[%d] = %s (status %s), want %s", i, a.Label, a.Status, expectedLabels[i])
		}
	}
}

func TestErrorCodeHTTPStatus(t *testing.T) {
	cases := []struct {
		code       model.ErrorCode
		wantStatus int
	}{
		{model.ErrInvalidRequest, http.StatusBadRequest},
		{model.ErrUnauthorized, http.StatusUnauthorized},
		{model.ErrPairCodeInvalid, http.StatusForbidden},
		{model.ErrNotAllowed, http.StatusForbidden},
		{model.ErrUnknownPane, http.StatusNotFound},
		{model.ErrStaleState, http.StatusConflict},
		{model.ErrPromptChanged, http.StatusConflict},
		{model.ErrAgentBusy, http.StatusConflict},
		{model.ErrAgentBlocked, http.StatusConflict},
		{model.ErrAgentStateUnknown, http.StatusConflict},
		{model.ErrUnknownOption, http.StatusConflict},
		{model.ErrHostRequired, http.StatusConflict},
		{model.ErrRateLimited, http.StatusTooManyRequests},
		{model.ErrHostOffline, http.StatusServiceUnavailable},
		{model.ErrHerdrOffline, http.StatusServiceUnavailable},
		{model.ErrTimeout, http.StatusGatewayTimeout},
		{model.ErrInternal, http.StatusInternalServerError},
	}

	for _, c := range cases {
		if got := c.code.HTTPStatus(); got != c.wantStatus {
			t.Errorf("ErrorCode(%s).HTTPStatus() = %d, want %d", c.code, got, c.wantStatus)
		}
	}
}

// The largest reply measured over 4 199 real turns (21 KB, 2026-10-01) fits
// whole: the cap is a bound against a runaway reply, not a cut of real ones.
func TestMaxResponseBytesKeepsRealReplies(t *testing.T) {
	reply := strings.Repeat("a", 21*1024)
	if got := model.TruncateUTF8(reply, model.MaxResponseBytes); got != reply {
		t.Errorf("a 21 KB reply was cut to %d bytes", len(got))
	}
}

// contracts.md §1.5, §1.6, §2.3: the host fields' JSON shapes. A relay that
// predates hosts omits them; the bridge never sets host.
func TestHostShapes(t *testing.T) {
	cases := []struct {
		name string
		v    any
		want string
	}{
		{"snapshot with hosts", model.AgentsSnapshot{
			HostOnline: true, HerdrOnline: true,
			Hosts:  []model.HostInfo{{ID: "main", Name: "Mac", Online: true, HerdrOnline: true}},
			Agents: []model.AgentState{}, GeneratedAt: "2026-10-10T00:00:00Z",
		}, `{"host_online":true,"herdr_online":true,"hosts":[{"id":"main","name":"Mac","online":true,"herdr_online":true}],"agents":[],"generated_at":"2026-10-10T00:00:00Z"}`},
		{"snapshot without hosts", model.AgentsSnapshot{Agents: []model.AgentState{}},
			`{"host_online":false,"herdr_online":false,"agents":[],"generated_at":""}`},
		{"agent removed", model.AgentRemovedEvent{Host: "main", PaneID: "w1:p1"}, `{"host":"main","pane_id":"w1:p1"}`},
		{"agent removed, no host", model.AgentRemovedEvent{PaneID: "w1:p1"}, `{"pane_id":"w1:p1"}`},
		{"host event", model.HostEvent{HostOnline: true, Hosts: []model.HostInfo{{ID: "box", Name: "box"}}},
			`{"host_online":true,"herdr_online":false,"hosts":[{"id":"box","name":"box","online":false,"herdr_online":false}]}`},
		{"history item", model.HistoryItem{ID: "x", PaneID: "w1:p1", Host: "main", Agent: "claude", Label: "l", Response: "r", Source: "screen", CompletedAt: "t"},
			`{"id":"x","pane_id":"w1:p1","host":"main","agent":"claude","label":"l","response":"r","source":"screen","completed_at":"t"}`},
	}
	for _, c := range cases {
		got, err := json.Marshal(c.v)
		if err != nil {
			t.Fatalf("%s: %v", c.name, err)
		}
		if string(got) != c.want {
			t.Errorf("%s:\n got %s\nwant %s", c.name, got, c.want)
		}
	}
}

// contracts.md §1.7, §2.2: async prompt request, response, and message delivery status shapes.
func TestMessageStatusShapes(t *testing.T) {
	req := model.PromptRequest{
		Text:            "run tests",
		ExpectedSeq:     12,
		ClientMessageID: "msg-123",
		Async:           true,
	}
	rawReq, err := json.Marshal(req)
	if err != nil {
		t.Fatalf("marshal PromptRequest: %v", err)
	}
	wantReq := `{"text":"run tests","expected_seq":12,"client_message_id":"msg-123","async":true}`
	if string(rawReq) != wantReq {
		t.Errorf("PromptRequest:\n got %s\nwant %s", rawReq, wantReq)
	}

	resp := model.CommandResponse{OK: true, MessageID: "msg-123", Status: string(model.MessageStatusAccepted)}
	rawResp, err := json.Marshal(resp)
	if err != nil {
		t.Fatalf("marshal CommandResponse: %v", err)
	}
	wantResp := `{"ok":true,"message_id":"msg-123","status":"accepted"}`
	if string(rawResp) != wantResp {
		t.Errorf("CommandResponse:\n got %s\nwant %s", rawResp, wantResp)
	}

	st := model.MessageStatus{
		ID:          "msg-123",
		Host:        "main",
		PaneID:      "t2",
		Status:      model.MessageStatusDelivered,
		CreatedAt:   "2026-12-05T00:00:00Z",
		UpdatedAt:   "2026-12-05T00:00:01Z",
		DeliveredAt: "2026-12-05T00:00:01Z",
	}
	rawSt, err := json.Marshal(st)
	if err != nil {
		t.Fatalf("marshal MessageStatus: %v", err)
	}
	wantSt := `{"id":"msg-123","host":"main","pane_id":"t2","status":"delivered","created_at":"2026-12-05T00:00:00Z","updated_at":"2026-12-05T00:00:01Z","delivered_at":"2026-12-05T00:00:01Z"}`
	if string(rawSt) != wantSt {
		t.Errorf("MessageStatus:\n got %s\nwant %s", rawSt, wantSt)
	}
}

func TestExtendedPromptAndAnswerContracts(t *testing.T) {
	ms := model.PendingPrompt{
		Kind:        model.PromptQuestion,
		Title:       "Pick features",
		Options:     []model.PromptOption{{ID: "opt-1", Label: "Logs", Role: model.RoleChoice, Selected: true}},
		Fingerprint: "fp1",
		MultiSelect: true,
		Step:        "2 of 4",
		Steps: []model.AgentStep{
			{Title: "Stack", Status: model.StepDone},
			{Title: "Features", Status: model.StepInProgress},
			{Title: "Submit", Status: model.StepPending},
		},
		CanGoBack: true,
	}
	rawMS, err := json.Marshal(ms)
	if err != nil {
		t.Fatalf("marshal multi-select prompt: %v", err)
	}
	var gotMS model.PendingPrompt
	if err := json.Unmarshal(rawMS, &gotMS); err != nil {
		t.Fatalf("unmarshal multi-select prompt: %v", err)
	}
	if !gotMS.MultiSelect || gotMS.Step != "2 of 4" || !gotMS.Options[0].Selected || !gotMS.CanGoBack || !reflect.DeepEqual(gotMS.Steps, ms.Steps) {
		t.Errorf("round-trip multi-select prompt = %+v", gotMS)
	}

	navReq := model.AnswerRequest{
		Navigate:    model.PromptNavigateBack,
		ExpectedSeq: 12,
		Fingerprint: "fp1",
	}
	rawNav, err := json.Marshal(navReq)
	if err != nil {
		t.Fatalf("marshal navigate AnswerRequest: %v", err)
	}
	var gotNav model.AnswerRequest
	if err := json.Unmarshal(rawNav, &gotNav); err != nil || gotNav.Navigate != model.PromptNavigateBack {
		t.Errorf("round-trip navigate AnswerRequest = %+v, %v", gotNav, err)
	}

	auth := model.PendingPrompt{
		Kind:        model.PromptAuth,
		Title:       "Sign in required",
		Options:     []model.PromptOption{},
		Fingerprint: "fp2",
		AuthURL:     "https://accounts.google.com/o/oauth2/auth",
		AcceptsText: true,
	}
	rawAuth, err := json.Marshal(auth)
	if err != nil {
		t.Fatalf("marshal auth prompt: %v", err)
	}
	var gotAuth model.PendingPrompt
	if err := json.Unmarshal(rawAuth, &gotAuth); err != nil {
		t.Fatalf("unmarshal auth prompt: %v", err)
	}
	if gotAuth.Kind != model.PromptAuth || gotAuth.AuthURL != auth.AuthURL || !gotAuth.AcceptsText {
		t.Errorf("round-trip auth prompt = %+v", gotAuth)
	}

	cmd := model.CommandMsg{
		Type:        model.WireCommand,
		RequestID:   "r1",
		Action:      model.ActionAnswer,
		PaneID:      "t1",
		ExpectedSeq: 10,
		OptionIDs:   []string{"opt-1", "opt-2"},
		Fingerprint: "fp1",
	}
	rawCmd, err := json.Marshal(cmd)
	if err != nil {
		t.Fatalf("marshal CommandMsg: %v", err)
	}
	decoded, err := model.DecodeWire(rawCmd)
	if err != nil {
		t.Fatalf("DecodeWire CommandMsg: %v", err)
	}
	gotCmd, ok := decoded.(model.CommandMsg)
	if !ok || len(gotCmd.OptionIDs) != 2 || gotCmd.OptionIDs[1] != "opt-2" {
		t.Errorf("decoded CommandMsg = %#v", decoded)
	}
}
