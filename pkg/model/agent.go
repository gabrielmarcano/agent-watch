package model

import (
	"crypto/sha256"
	"encoding/hex"
	"sort"
	"strings"
	"time"
	"unicode/utf8"
)

// AgentStatus represents the lifecycle state of an agent in a herdr pane.
// Herdr's enum, copied verbatim: idle, working, blocked, done, unknown.
type AgentStatus string

const (
	StatusIdle    AgentStatus = "idle"
	StatusWorking AgentStatus = "working"
	StatusBlocked AgentStatus = "blocked"
	StatusDone    AgentStatus = "done"
	StatusUnknown AgentStatus = "unknown"
)

// Severity returns a sort weight: blocked=4, done=3, working=2, idle=1, unknown=0.
func (s AgentStatus) Severity() int {
	switch s {
	case StatusBlocked:
		return 4
	case StatusDone:
		return 3
	case StatusWorking:
		return 2
	case StatusIdle:
		return 1
	default:
		return 0
	}
}

// PromptKind classifies the kind of pending prompt.
type PromptKind string

const (
	PromptPermission PromptKind = "permission" // allow/deny style menu (including workspace trust)
	PromptQuestion   PromptKind = "question"   // multiple choice (AskUserQuestion, plan approval, …)
	PromptAuth       PromptKind = "auth"       // sign-in challenge (method selector, OAuth URL + code paste, …)
	PromptUnknown    PromptKind = "unknown"    // could not parse; RawTail is set
)

// OptionRole defines the semantic role of a prompt option.
type OptionRole string

const (
	RoleAllowOnce   OptionRole = "allow_once"
	RoleAllowAlways OptionRole = "allow_always"
	RoleDeny        OptionRole = "deny"
	RoleChoice      OptionRole = "choice"
)

// PromptOption is a single selectable choice in an approval or question prompt.
// Label is the option's first line; Description holds the lines printed under
// it (Claude and OpenCode questions describe each answer), if any.
type PromptOption struct {
	ID          string     `json:"id"`
	Label       string     `json:"label"`
	Description string     `json:"description,omitempty"`
	Role        OptionRole `json:"role"`
	Selected    bool       `json:"selected,omitempty"`
}

// Text is the option's full text: Label, then a space and Description when
// there is one. Roles are derived from it, and the fingerprint hashes it.
func (o PromptOption) Text() string {
	if o.Description == "" {
		return o.Label
	}
	return o.Label + " " + o.Description
}

// PendingPrompt is the parsed prompt awaiting user interaction on a blocked agent.
type PendingPrompt struct {
	Kind        PromptKind     `json:"kind"`
	Title       string         `json:"title"`
	Detail      string         `json:"detail,omitempty"`
	Options     []PromptOption `json:"options"`
	Fingerprint string         `json:"fingerprint"`
	RawTail     string         `json:"raw_tail,omitempty"`
	MultiSelect bool           `json:"multi_select,omitempty"`
	Step        string         `json:"step,omitempty"`
	Steps       []AgentStep    `json:"steps,omitempty"`
	CanGoBack   bool           `json:"can_go_back,omitempty"`
	AuthURL     string         `json:"auth_url,omitempty"`
	AcceptsText bool           `json:"accepts_text,omitempty"`
}

// StepStatus is the lifecycle state of a single step in an agent's live task plan.
type StepStatus string

const (
	StepPending    StepStatus = "pending"
	StepInProgress StepStatus = "in_progress"
	StepDone       StepStatus = "done"
	StepSkipped    StepStatus = "skipped"
	StepFailed     StepStatus = "failed"
)

// AgentStep is one ordered item in an agent's live task plan while working.
type AgentStep struct {
	Title  string     `json:"title"`
	Status StepStatus `json:"status"`
}

// AgentState represents the state of a single agent pane.
type AgentState struct {
	PaneID string `json:"pane_id"`
	// Host is the id of the host whose connection sent the agent, stamped by
	// the relay; the bridge leaves it empty. The key is (Host, PaneID).
	Host           string         `json:"host,omitempty"`
	ParentPaneID   string         `json:"parent_pane_id,omitempty"`
	Agent          string         `json:"agent"`
	Label          string         `json:"label"`
	Name           string         `json:"name,omitempty"`
	Title          string         `json:"title,omitempty"`
	CWD            string         `json:"cwd,omitempty"`
	WorkspaceID    string         `json:"workspace_id"`
	Workspace      string         `json:"workspace,omitempty"`
	Status         AgentStatus    `json:"status"`
	Focused        bool           `json:"focused"`
	StateChangeSeq uint64         `json:"state_change_seq"`
	Prompt         *PendingPrompt `json:"prompt,omitempty"`
	// BackgroundAgents counts the background agents (sub-agents) the
	// agent's last turn left running, while the agent only waits on them:
	// set only with StatusWorking, after a completed turn and before the
	// next one starts. 0 (omitted) otherwise.
	BackgroundAgents int `json:"background_agents,omitempty"`
	// BackgroundShells and BackgroundMonitors count the shell commands and
	// the monitors the agent still runs in the background, by its
	// transcript. Informational, with any status; 0 (omitted) when none.
	BackgroundShells   int         `json:"background_shells,omitempty"`
	BackgroundMonitors int         `json:"background_monitors,omitempty"`
	Model              string      `json:"model,omitempty"`
	Effort             string      `json:"effort,omitempty"`
	Steps              []AgentStep `json:"steps,omitempty"`
	UpdatedAt          string      `json:"updated_at"`
}

// QuerySender identifies the origin of HistoryItem.Query when it was not typed
// directly by the owner (for example, a peer message delivered via herdr <hc>).
type QuerySender struct {
	Kind   string `json:"kind"`              // "agent" | "system"
	PaneID string `json:"pane_id,omitempty"` // sender pane address (e.g. "t7")
	Host   string `json:"host,omitempty"`    // sender host when cross-machine (e.g. "home")
	Label  string `json:"label,omitempty"`   // human-readable sender name (e.g. "review")
}

// HistoryItem represents a single completed query-response turn for a pane.
type HistoryItem struct {
	ID           string       `json:"id"`
	PaneID       string       `json:"pane_id"`
	Host         string       `json:"host,omitempty"` // stamped by the relay, like AgentState.Host
	Agent        string       `json:"agent"`
	Label        string       `json:"label"`
	Query        string       `json:"query,omitempty"`
	QuerySender  *QuerySender `json:"query_sender,omitempty"`
	Response     string       `json:"response"`
	ResponseKind string       `json:"response_kind,omitempty"` // "" (agent reply) | "system" | "error"
	Source       string       `json:"source"`                  // "transcript" | "screen"
	// AskedAt is when the user sent the query, from the agent's transcript;
	// empty for a screen capture or an older relay.
	AskedAt     string `json:"asked_at,omitempty"`
	CompletedAt string `json:"completed_at"`
}

// MessageDeliveryStatus is the closed set of relay-tracked prompt delivery
// states (contracts.md §1.7).
type MessageDeliveryStatus string

const (
	MessageStatusAccepted  MessageDeliveryStatus = "accepted"
	MessageStatusDelivered MessageDeliveryStatus = "delivered"
	MessageStatusFailed    MessageDeliveryStatus = "failed"
)

// MessageStatus tracks asynchronous prompt delivery across the relay -> bridge
// -> agent session hops without carrying prompt text (contracts.md §1.7).
type MessageStatus struct {
	ID          string                `json:"id"`
	Host        string                `json:"host,omitempty"`
	PaneID      string                `json:"pane_id"`
	Status      MessageDeliveryStatus `json:"status"`
	ErrorCode   string                `json:"error_code,omitempty"`
	Error       string                `json:"error,omitempty"`
	CreatedAt   string                `json:"created_at"`
	UpdatedAt   string                `json:"updated_at"`
	DeliveredAt string                `json:"delivered_at,omitempty"`
}

// AgentsSnapshot is the full state snapshot sent to clients on connect.
type AgentsSnapshot struct {
	HostOnline  bool            `json:"host_online"`  // at least one host is connected
	HerdrOnline bool            `json:"herdr_online"` // every connected host reaches its herdr
	Hosts       []HostInfo      `json:"hosts,omitempty"`
	Agents      []AgentState    `json:"agents"`
	Messages    []MessageStatus `json:"messages,omitempty"`
	GeneratedAt string          `json:"generated_at"`
}

// HostInfo is one host (one bridge and its herdr) known to the relay.
type HostInfo struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Online      bool   `json:"online"`
	HerdrOnline bool   `json:"herdr_online"`
}

// SortAgents orders agents by Severity desc, then Label asc. Sorts in place.
func SortAgents(agents []AgentState) {
	sort.Slice(agents, func(i, j int) bool {
		sevI := agents[i].Status.Severity()
		sevJ := agents[j].Status.Severity()
		if sevI != sevJ {
			return sevI > sevJ
		}
		return agents[i].Label < agents[j].Label
	})
}

// Fingerprint implements contracts.md §1.3:
// first 16 hex characters of sha256(kind + "\n" + title + "\n" + detail + "\n" + text_1 + "\n" + … + text_n),
// where text_i is option i's full text (PromptOption.Text).
func Fingerprint(kind PromptKind, title, detail string, labels []string) string {
	var b strings.Builder
	b.WriteString(string(kind))
	b.WriteByte('\n')
	b.WriteString(title)
	b.WriteByte('\n')
	b.WriteString(detail)
	for _, l := range labels {
		b.WriteByte('\n')
		b.WriteString(l)
	}
	h := sha256.Sum256([]byte(b.String()))
	return hex.EncodeToString(h[:8])
}

// HistoryID implements contracts.md §1.4:
// first 16 hex characters of sha256(pane_id + "\n" + session_value + "\n" + query + "\n" + response).
func HistoryID(paneID, sessionValue, query, response string) string {
	payload := paneID + "\n" + sessionValue + "\n" + query + "\n" + response
	h := sha256.Sum256([]byte(payload))
	return hex.EncodeToString(h[:8])
}

// MaxResponseBytes bounds a history reply (HistoryItem.Response). It guards
// against a runaway reply (an agent pasting a whole log), not real ones: the
// largest of 4 199 Claude turns measured on 2026-10-01 was 21 KB (p99 8 KB),
// and this is about three times that. Its worst cases stay small: 200 items
// in the relay's store, 20 per history page on the watch. The hard ceiling is
// the 1 MB WebSocket message between the bridge and the relay.
const MaxResponseBytes = 64 << 10

// TruncateUTF8 cuts s to at most max bytes on a rune boundary and appends "\n\n…[truncated]" when cut.
func TruncateUTF8(s string, max int) string {
	if len(s) <= max {
		return s
	}
	if max <= 0 {
		return "\n\n…[truncated]"
	}

	// Find the last valid rune boundary <= max
	cut := 0
	for i := range s {
		if i > max {
			break
		}
		cut = i
	}

	// In case the rune at cut fits within max
	if cut < len(s) {
		_, size := utf8.DecodeRuneInString(s[cut:])
		if cut+size <= max {
			cut += size
		}
	}

	return s[:cut] + "\n\n…[truncated]"
}

// Now returns the current UTC time in RFC 3339 (the only timestamp format allowed).
func Now() string {
	return time.Now().UTC().Format(time.RFC3339)
}
