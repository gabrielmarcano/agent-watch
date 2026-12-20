package model

import (
	"encoding/json"
	"errors"
	"fmt"
)

// Wire message types.
const (
	WireHello         = "hello"
	WireHerdrStatus   = "herdr_status"
	WireHostPresence  = "host_presence"
	WireSnapshot      = "snapshot"
	WireAgentUpdate   = "agent_update"
	WireAgentRemoved  = "agent_removed"
	WireHistoryItem   = "history_item"
	WireCommand       = "command"
	WireCommandResult = "command_result"
	WireResync        = "resync"
)

// ErrUnknownType indicates an unrecognised wire message type.
var ErrUnknownType = errors.New("unknown wire message type")

// HelloMsg is the handshake message sent by the bridge on WebSocket connection.
type HelloMsg struct {
	Type          string `json:"type"` // "hello"
	Version       string `json:"version"`
	Host          string `json:"host"`
	HerdrVersion  string `json:"herdr_version"`
	HerdrProtocol int    `json:"herdr_protocol"`
	HerdrOnline   bool   `json:"herdr_online"`
}

// HerdrStatusMsg notifies the relay when the bridge's connection to herdr changes.
type HerdrStatusMsg struct {
	Type        string `json:"type"` // "herdr_status"
	HerdrOnline bool   `json:"herdr_online"`
}

// HostPresenceMsg reports whether the owner is using the host (macOS only):
// whole seconds since the last keyboard or mouse input, and whether the
// screen is locked. The relay holds back pushes while the owner is there.
type HostPresenceMsg struct {
	Type        string `json:"type"` // "host_presence"
	IdleSeconds uint64 `json:"idle_seconds"`
	Locked      bool   `json:"locked"`
}

// SnapshotMsg transmits the full set of active agents from bridge to relay.
type SnapshotMsg struct {
	Type   string       `json:"type"` // "snapshot"
	Agents []AgentState `json:"agents"`
}

// AgentUpdateMsg notifies the relay of an added or modified agent.
type AgentUpdateMsg struct {
	Type  string     `json:"type"` // "agent_update"
	Agent AgentState `json:"agent"`
}

// AgentRemovedMsg notifies the relay that a pane closed or lost its agent.
type AgentRemovedMsg struct {
	Type   string `json:"type"` // "agent_removed"
	PaneID string `json:"pane_id"`
}

// HistoryItemMsg delivers a completed turn to the relay.
type HistoryItemMsg struct {
	Type string      `json:"type"` // "history_item"
	Item HistoryItem `json:"item"`
	// Backfill marks an older turn the bridge read from the transcript when
	// it first saw the pane: the relay stores and shows it like any other
	// item but must not take it for the reply of a pending "done" push.
	Backfill bool `json:"backfill,omitempty"`
}

// Command actions. The first four act on one pane; the last three are
// host-level requests that create or inspect agent sessions.
const (
	ActionPrompt         = "prompt"
	ActionAnswer         = "answer"
	ActionCancel         = "cancel"
	ActionSetModel       = "set_model"
	ActionSessionCreate  = "session.create"
	ActionSessionOptions = "session.options"
	ActionFoldersList    = "folders.list"
)

// CommandMsg is forwarded from the relay to the bridge to perform an action.
type CommandMsg struct {
	Type        string   `json:"type"`       // "command"
	RequestID   string   `json:"request_id"` // random 16 hex chars
	Action      string   `json:"action"`     // ActionPrompt | ActionAnswer | ActionCancel | ActionSessionCreate | ActionSessionOptions | ActionFoldersList
	PaneID      string   `json:"pane_id,omitempty"`
	ExpectedSeq uint64   `json:"expected_seq,omitempty"`
	Text        string   `json:"text,omitempty"`        // prompt; answer (accepts_text auth prompts)
	OptionID    string   `json:"option_id,omitempty"`   // answer (single option)
	OptionIDs   []string `json:"option_ids,omitempty"`  // answer (multi_select options)
	Navigate    string   `json:"navigate,omitempty"`    // answer (wizard navigation, e.g. "back")
	Fingerprint string   `json:"fingerprint,omitempty"` // answer; cancel when the watch sent one
	Kind        string   `json:"kind,omitempty"`        // session.create
	Cwd         string   `json:"cwd,omitempty"`         // session.create
	Label       string   `json:"label,omitempty"`       // session.create
	Model       string   `json:"model,omitempty"`       // session.create
	Effort      string   `json:"effort,omitempty"`      // session.create
	Path        string   `json:"path,omitempty"`        // folders.list
}

// CommandResultMsg reports command execution outcome from bridge to relay.
type CommandResultMsg struct {
	Type      string `json:"type"` // "command_result"
	RequestID string `json:"request_id"`
	OK        bool   `json:"ok"`
	ErrorCode string `json:"error_code,omitempty"`
	Message   string `json:"message,omitempty"`
	// Payloads of the host-level actions. A pane command leaves all three nil.
	Session *SessionCreated         `json:"session,omitempty"` // session.create
	Options *SessionOptionsResponse `json:"options,omitempty"` // session.options
	Folders *FolderListResponse     `json:"folders,omitempty"` // folders.list
}

// ResyncMsg asks the bridge to re-send its full snapshot.
type ResyncMsg struct {
	Type string `json:"type"` // "resync"
}

// DecodeWire parses a raw JSON WebSocket frame into a concrete message struct.
func DecodeWire(data []byte) (any, error) {
	var header struct {
		Type string `json:"type"`
	}
	if err := json.Unmarshal(data, &header); err != nil {
		return nil, fmt.Errorf("decode wire type: %w", err)
	}

	switch header.Type {
	case WireHello:
		var msg HelloMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return nil, fmt.Errorf("decode hello: %w", err)
		}
		return msg, nil
	case WireHerdrStatus:
		var msg HerdrStatusMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return nil, fmt.Errorf("decode herdr_status: %w", err)
		}
		return msg, nil
	case WireHostPresence:
		var msg HostPresenceMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return nil, fmt.Errorf("decode host_presence: %w", err)
		}
		return msg, nil
	case WireSnapshot:
		var msg SnapshotMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return nil, fmt.Errorf("decode snapshot: %w", err)
		}
		return msg, nil
	case WireAgentUpdate:
		var msg AgentUpdateMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return nil, fmt.Errorf("decode agent_update: %w", err)
		}
		return msg, nil
	case WireAgentRemoved:
		var msg AgentRemovedMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return nil, fmt.Errorf("decode agent_removed: %w", err)
		}
		return msg, nil
	case WireHistoryItem:
		var msg HistoryItemMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return nil, fmt.Errorf("decode history_item: %w", err)
		}
		return msg, nil
	case WireCommand:
		var msg CommandMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return nil, fmt.Errorf("decode command: %w", err)
		}
		return msg, nil
	case WireCommandResult:
		var msg CommandResultMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return nil, fmt.Errorf("decode command_result: %w", err)
		}
		return msg, nil
	case WireResync:
		var msg ResyncMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return nil, fmt.Errorf("decode resync: %w", err)
		}
		return msg, nil
	default:
		return nil, fmt.Errorf("%w: %q", ErrUnknownType, header.Type)
	}
}
