package model

import "net/http"

// PairRequest is sent by a watch to pair with the relay.
type PairRequest struct {
	Code       string `json:"code"`        // 6 digits
	DeviceName string `json:"device_name"` // e.g. "Pixel Watch 2"
}

// PairResponse contains the issued device credentials.
type PairResponse struct {
	DeviceID    string `json:"device_id"`
	DeviceToken string `json:"device_token"` // 64 hex chars; shown once, stored hashed
}

// PairCodeResponse is returned to the host when generating a new pairing code.
type PairCodeResponse struct {
	Code      string `json:"code"`
	ExpiresAt string `json:"expires_at"` // now + 5 minutes (RFC 3339 UTC)
}

// HostStatusResponse summarizes the host and relay status.
type HostStatusResponse struct {
	Host        string `json:"host,omitempty"` // the calling host's id
	HostOnline  bool   `json:"host_online"`    // the calling host
	HerdrOnline bool   `json:"herdr_online"`   // the calling host
	Devices     int    `json:"devices"`        // every paired device
	Agents      int    `json:"agents"`         // the calling host's agents
}

// AgentRemovedEvent is the data of the SSE "agent_removed" event.
type AgentRemovedEvent struct {
	Host   string `json:"host,omitempty"`
	PaneID string `json:"pane_id"`
}

// HostEvent is the data of the SSE "host" event: the snapshot's aggregate
// flags and the full host list.
type HostEvent struct {
	HostOnline  bool       `json:"host_online"`
	HerdrOnline bool       `json:"herdr_online"`
	Hosts       []HostInfo `json:"hosts,omitempty"`
}

// HistoryResponse contains a list of history turns.
type HistoryResponse struct {
	Items []HistoryItem `json:"items"`
}

// PromptRequest delivers user input to an agent pane.
type PromptRequest struct {
	Text            string `json:"text"` // 1..4000 characters (Unicode code points, not bytes)
	ExpectedSeq     uint64 `json:"expected_seq"`
	ClientMessageID string `json:"client_message_id,omitempty"` // optional idempotency key (<= 64 chars)
	Async           bool   `json:"async,omitempty"`             // true: return 202 Accepted and stream message_status via SSE
}

// PromptNavigateBack is the closed-set value for AnswerRequest.Navigate to step
// back to the previous question/screen in a multi-step prompt.
const PromptNavigateBack = "back"

// AnswerRequest selects one option, submits multiple selected options for a
// multi_select prompt, submits text for an accepts_text auth prompt, or
// navigates back in a multi-step prompt.
// Exactly one of OptionID, OptionIDs (non-empty), Text, or Navigate must be set.
type AnswerRequest struct {
	OptionID    string   `json:"option_id,omitempty"`
	OptionIDs   []string `json:"option_ids,omitempty"`
	Text        string   `json:"text,omitempty"`
	Navigate    string   `json:"navigate,omitempty"`
	ExpectedSeq uint64   `json:"expected_seq"`
	Fingerprint string   `json:"fingerprint"`
}

// CancelRequest dismisses a prompt or interrupts an agent. Fingerprint is the
// prompt the watch showed; when empty the bridge checks the published prompt.
type CancelRequest struct {
	ExpectedSeq uint64 `json:"expected_seq"`
	Fingerprint string `json:"fingerprint,omitempty"`
}

// SetModelRequest switches the active model and/or reasoning effort of an open
// agent pane while it is idle or done. At least one of Model or Effort must be
// non-empty.
type SetModelRequest struct {
	Model       string `json:"model,omitempty"`
	Effort      string `json:"effort,omitempty"`
	ExpectedSeq uint64 `json:"expected_seq"`
}

// Sub-session push notification policies per device (contracts.md §2.2).
const (
	SubsessionPushNone    = "none"
	SubsessionPushBlocked = "blocked"
	SubsessionPushAll     = "all"
)

// NormalizeSubsessionPush maps an empty value to SubsessionPushNone and
// validates that non-empty values belong to the closed set.
func NormalizeSubsessionPush(v string) (string, bool) {
	switch v {
	case "", SubsessionPushNone:
		return SubsessionPushNone, true
	case SubsessionPushBlocked:
		return SubsessionPushBlocked, true
	case SubsessionPushAll:
		return SubsessionPushAll, true
	default:
		return "", false
	}
}

// PushRegisterRequest registers a device push token and optional per-device
// push preferences with the relay.
type PushRegisterRequest struct {
	Platform       string `json:"platform"` // e.g. "fcm"
	Token          string `json:"token"`
	SubsessionPush string `json:"subsession_push,omitempty"` // "none" | "blocked" | "all"
}

// ModelOption describes one selectable model (and its valid effort levels)
// for starting a new agent session.
type ModelOption struct {
	ID      string   `json:"id"`
	Label   string   `json:"label"`
	Efforts []string `json:"efforts,omitempty"`
}

// SessionOptionsResponse is what a host allows for new agent sessions: the
// agent kinds its bridge may start, the root folders they may use, and any
// selectable models per kind. Empty roots mean session creation is not
// configured on that host.
type SessionOptionsResponse struct {
	Kinds  []string                 `json:"kinds"`
	Roots  []string                 `json:"roots"`
	Models map[string][]ModelOption `json:"models,omitempty"`
}

// FolderEntry is one subdirectory in a FolderListResponse.
type FolderEntry struct {
	Name string `json:"name"`
	Path string `json:"path"`
}

// FolderListResponse lists the subdirectories of one folder on a host, for
// the phone's folder picker.
type FolderListResponse struct {
	Path      string        `json:"path"`             // the resolved directory listed; "" when listing the roots
	Parent    string        `json:"parent,omitempty"` // the next folder up, when it is still inside a root
	Roots     []string      `json:"roots"`            // every configured root, resolved
	Entries   []FolderEntry `json:"entries"`          // subdirectories sorted by name; the roots when path is ""
	Truncated bool          `json:"truncated,omitempty"`
}

// SessionCreateRequest asks a host's bridge to start one new agent session in
// cwd. The bridge re-validates kind, cwd, model and effort against its
// configuration and agent adapter.
type SessionCreateRequest struct {
	Kind   string `json:"kind"`
	Cwd    string `json:"cwd"`
	Label  string `json:"label,omitempty"`  // tab and agent name; default: the folder's name
	Model  string `json:"model,omitempty"`  // optional model id from SessionOptionsResponse.Models[kind]
	Effort string `json:"effort,omitempty"` // optional effort level
}

// SessionCreated identifies the agent pane a host started.
type SessionCreated struct {
	Host        string `json:"host,omitempty"` // stamped by the relay
	PaneID      string `json:"pane_id"`
	WorkspaceID string `json:"workspace_id"`
	TabID       string `json:"tab_id"`
	Kind        string `json:"kind"`
	Label       string `json:"label"` // the name actually used, possibly suffixed to stay unique
}

// The Android apps the relay can publish updates for (contracts.md §2.1).
const (
	UpdateAppPhone = "phone"
	UpdateAppWatch = "watch"
)

// ValidUpdateApp reports whether app is one of the update endpoints' closed set.
func ValidUpdateApp(app string) bool {
	return app == UpdateAppPhone || app == UpdateAppWatch
}

// UpdateInfo is one Android app's published build (contracts.md §2.2).
type UpdateInfo struct {
	App         string `json:"app"` // "phone" | "watch"
	VersionCode int    `json:"version_code"`
	VersionName string `json:"version_name"`
	SHA256      string `json:"sha256"`
	Size        int64  `json:"size"` // bytes
}

// BugReportResponse is returned by POST /v1/bug-reports (201 Created, contracts.md §2.2).
type BugReportResponse struct {
	ID          string `json:"id"`
	ReceivedAt  string `json:"received_at"`
	Attachments int    `json:"attachments"`
}

// CommandResponse indicates successful command receipt.
type CommandResponse struct {
	OK        bool   `json:"ok"`                   // always true on 2xx
	MessageID string `json:"message_id,omitempty"` // set on async prompt tracking
	Status    string `json:"status,omitempty"`     // "accepted" | "delivered" (omitted on sync commands)
}

// ErrorBody describes the reason for an API failure.
type ErrorBody struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

// ErrorResponse wraps ErrorBody in non-200 responses.
type ErrorResponse struct {
	Error ErrorBody `json:"error"`
}

// ErrorCode identifies canonical error reasons across the system.
type ErrorCode string

const (
	ErrInvalidRequest    ErrorCode = "invalid_request"
	ErrUnauthorized      ErrorCode = "unauthorized"
	ErrUnknownPane       ErrorCode = "unknown_pane"
	ErrUpdateUnavailable ErrorCode = "update_not_available"
	ErrStaleState        ErrorCode = "stale_state"
	ErrPromptChanged     ErrorCode = "prompt_changed"
	ErrAgentBusy         ErrorCode = "agent_busy"
	ErrAgentBlocked      ErrorCode = "agent_blocked"
	ErrAgentStateUnknown ErrorCode = "agent_state_unknown"
	ErrUnknownOption     ErrorCode = "unknown_option"
	ErrPairCodeInvalid   ErrorCode = "pair_code_invalid"
	ErrRateLimited       ErrorCode = "rate_limited"
	ErrHostOffline       ErrorCode = "host_offline"
	ErrHostRequired      ErrorCode = "host_required"
	ErrHerdrOffline      ErrorCode = "herdr_offline"
	ErrNotAllowed        ErrorCode = "not_allowed"
	ErrTimeout           ErrorCode = "timeout"
	ErrInternal          ErrorCode = "internal"
)

// HTTPStatus returns the HTTP status code for an ErrorCode as defined in contracts.md §2.4.
func (c ErrorCode) HTTPStatus() int {
	switch c {
	case ErrInvalidRequest:
		return http.StatusBadRequest // 400
	case ErrUnauthorized:
		return http.StatusUnauthorized // 401
	case ErrPairCodeInvalid, ErrNotAllowed:
		return http.StatusForbidden // 403
	case ErrUnknownPane, ErrUpdateUnavailable:
		return http.StatusNotFound // 404
	case ErrStaleState, ErrPromptChanged, ErrAgentBusy, ErrAgentBlocked, ErrAgentStateUnknown, ErrUnknownOption, ErrHostRequired:
		return http.StatusConflict // 409
	case ErrRateLimited:
		return http.StatusTooManyRequests // 429
	case ErrHostOffline, ErrHerdrOffline:
		return http.StatusServiceUnavailable // 503
	case ErrTimeout:
		return http.StatusGatewayTimeout // 504
	default:
		return http.StatusInternalServerError // 500
	}
}
