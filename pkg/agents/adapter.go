package agents

import (
	"context"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

// ErrNoTranscript is returned when an agent transcript cannot be found, read, or parsed.
// The bridge uses this to fall back to screen-capture history (ScreenTurn).
var ErrNoTranscript = errors.New("no transcript available")

// ErrNoReply is returned when the pane's last turn has no reply to publish
// yet (it waits on a question, for instance). The bridge then publishes
// nothing, not even a screen capture: the screen would show no reply either.
var ErrNoReply = errors.New("no reply yet")

// SessionRef is what herdr knows about the agent's session (already filtered by TrustedSession).
type SessionRef struct {
	Agent string // herdr agent id
	Kind  string // "id" | "path"
	Value string
	PID   int    // foreground process id (herdr-core foreground.pid)
	CWD   string // pane cwd; Claude uses it to build the project slug
	// Title is the pane's terminal title (herdr's terminal_title_stripped).
	// Claude uses it to check that the session is the one the pane shows.
	Title string
}

// TurnEndReader is implemented by adapters that can tell, from the agent's
// own transcript, that a turn ended while herdr still reports the pane
// working (Claude with background agents running: herdr then never reports
// done). The bridge asks it periodically, only for panes herdr reports
// working.
type TurnEndReader interface {
	// LastCompletedTurn returns the last turn that has ended (TurnEnd). A
	// turn still being written is never returned. Reads are bounded and
	// cheap when nothing changed.
	LastCompletedTurn(ctx context.Context, ref SessionRef) (TurnEnd, error)
}

// TurnEnd is what a TurnEndReader found at the last turn end.
type TurnEnd struct {
	// Item is that turn's reply; nil when it has none.
	Item *model.HistoryItem
	// Marker changes whenever a newer turn ends; "" while none has.
	Marker string
	// Background counts the background agents that turn left running, while
	// the agent only waits on them: 0 once a newer turn has started (the
	// agent is generating again) or when none run.
	Background int
	// Steps is the agent's live task plan for the active turn (e.g. agy's
	// update_steps), when supported and non-empty.
	Steps []model.AgentStep
}

// BackgroundTaskReader is implemented by adapters that can count, from the
// agent's own transcript, the shell commands and monitors the agent still
// runs in the background (Claude). The bridge asks it on each working →
// done|idle transition and in the periodic check while the pane is working.
type BackgroundTaskReader interface {
	// BackgroundTasks counts the tasks still running. Reads are bounded and
	// cheap when nothing changed.
	BackgroundTasks(ctx context.Context, ref SessionRef) (BackgroundTasks, error)
}

// BackgroundTasks is what a BackgroundTaskReader counted.
type BackgroundTasks struct {
	Shells   int
	Monitors int
}

// ViewDetector is implemented by adapters whose TUI can fill the pane with
// something other than a conversation (Claude Code's agents view). While a
// pane shows such a view, the bridge publishes no history for it, and it
// captures the pane's last reply again when the pane is back on a
// conversation.
type ViewDetector interface {
	// ShowsConversation reports whether a pane with this terminal title
	// shows a conversation. Unknown titles count as a conversation.
	ShowsConversation(title string) bool
	// ConversationScreen reports whether a screen capture shows a
	// conversation, the same way.
	ConversationScreen(screen string) bool
}

// SessionConfigurator is implemented by adapters that expose selectable models
// and effort levels for new sessions and mid-session switches, translating
// them into CLI arguments or TUI slash commands.
type SessionConfigurator interface {
	// SessionModels returns the selectable models (and valid effort levels per
	// model) for starting a new session of this agent. Returns nil when none
	// are known or discovery fails.
	SessionModels(ctx context.Context) []model.ModelOption
	// SessionArgs returns the extra CLI arguments (after argv[0]) to pass when
	// launching a new session with the given optional model and effort.
	SessionArgs(modelID, effort string) ([]string, error)
	// MidSessionCommands returns the slash command line(s) to send to an open
	// idle/done pane to switch model and/or effort without restarting it.
	MidSessionCommands(modelID, effort string) ([]string, error)
}

// ModelInfo holds the active model and reasoning effort observed for a pane.
// Either field may be empty when not currently known.
type ModelInfo struct {
	Model  string // human-readable display name or model id
	Effort string // canonical effort level when known ("low", "medium", "high", "xhigh", "max")
}

// Merge fills any empty field of m from fallback and returns the combined result.
func (m ModelInfo) Merge(fallback ModelInfo) ModelInfo {
	if m.Model == "" {
		m.Model = fallback.Model
	}
	if m.Effort == "" {
		m.Effort = fallback.Effort
	}
	return m
}

// ModelReader is optionally implemented by adapters that can detect a pane's
// active model and reasoning effort from its visible screen or CLI arguments.
type ModelReader interface {
	ScreenModel(screen string) ModelInfo
	ArgvModel(argv []string) ModelInfo
}

// TranscriptModelReader is optionally implemented by adapters that can detect
// a pane's active model and reasoning effort from its transcript when the
// visible screen does not show them.
type TranscriptModelReader interface {
	TranscriptModel(ctx context.Context, ref SessionRef) ModelInfo
}

// AuthSettler is optionally implemented by adapters whose CLI briefly emits
// status.kind == "auth" during startup before silent auth finishes (e.g. agy).
// The bridge waits up to AuthSettleGrace() only when status.kind == "auth" and
// ParsePrompt has not matched a real prompt on screen yet.
type AuthSettler interface {
	AuthSettleGrace() time.Duration
}

// Prompt = public model + private key map. Keys never leave the Mac.
type Prompt struct {
	Public     model.PendingPrompt
	Keys       map[string][]string // option id → keys
	CancelKeys []string            // optional per-prompt override (e.g. Antigravity edit prompt quirk)
	// BackKeys is the key sequence to step back to the previous question/screen
	// when Public.CanGoBack is true (e.g. Claude AskUserQuestion "Left").
	BackKeys []string
	// MultiSelectKeys computes the atomic key sequence (toggles + submit) for a
	// multi_select prompt from the freshly parsed screen. Nil for single-select.
	MultiSelectKeys func(selectedIDs []string) ([]string, error)
}

// EffectiveCancelKeys returns the prompt's CancelKeys override if non-empty,
// or falls back to the adapter's CancelKeys().
func (p Prompt) EffectiveCancelKeys(a Adapter) []string {
	if len(p.CancelKeys) > 0 {
		return p.CancelKeys
	}
	return a.CancelKeys()
}

// Adapter defines the agent-specific capabilities for a coding agent.
type Adapter interface {
	Name() string
	// ParsePrompt returns the menu of the dialog open on the visible screen.
	// ok is false when no dialog is open, even if the screen shows a numbered
	// list: the bridge also uses it to refuse dictation while a menu is up.
	ParsePrompt(screen string) (Prompt, bool)
	CancelKeys() []string
	PromptWhileWorking() bool
	// TaskTitle returns a clean title for display, or "" if rawTitle names the
	// agent itself rather than a specific task.
	TaskTitle(rawTitle string) string
	// ShowsConversation reports whether a pane with this terminal title shows
	// a conversation. Unknown titles count as a conversation.
	ShowsConversation(title string) bool
	// ScreenTurn formats terminal screen text into a HistoryItem for this agent,
	// or returns nil if the screen shows no conversation or an in-progress turn.
	ScreenTurn(screen string) *model.HistoryItem
	// LastTurn fills Query, Response, Source="transcript", and AskedAt and
	// CompletedAt when the transcript records them. ID, PaneID, Agent and
	// Label belong to the caller, which computes ID with model.HistoryID
	// using ref.Value as the session value (CompletedAt is stamped when the
	// transcript has no time).
	LastTurn(ctx context.Context, ref SessionRef) (*model.HistoryItem, error)
	// RecentTurns reads finished turns from a transcript beyond the last one,
	// for the backfill the bridge publishes when it first sees a pane.
	RecentTurns(ctx context.Context, ref SessionRef, max int) ([]model.HistoryItem, error)
	// ObserveWorkingTurn checks for a turn that completed while herdr reports
	// the pane working (e.g. background agents running), returning its reply and
	// any background tasks. ok reports whether this adapter supports working-turn
	// observation.
	ObserveWorkingTurn(ctx context.Context, ref SessionRef) (TurnEnd, BackgroundTasks, bool, error)
	// ObserveSettledTurn returns the settled turn's reply and any background tasks
	// still running, resolving the session transcript once.
	ObserveSettledTurn(ctx context.Context, ref SessionRef) (*model.HistoryItem, BackgroundTasks, error)
}

// HistoryReader is implemented by adapters that can read finished turns from
// a transcript beyond the last one, for the backfill the bridge publishes when
// it first sees a pane (AGENTS.md §1.1). Items are newest first and only hold
// turns with a query and an answer; AskedAt and CompletedAt are set when the
// transcript records them. Same errors as LastTurn: ErrNoTranscript when there
// is nothing to read, and ctx.Err() when the context is cancelled.
type HistoryReader interface {
	RecentTurns(ctx context.Context, ref SessionRef, max int) ([]model.HistoryItem, error)
}

// Config specifies host paths for reading agent transcripts.
type Config struct {
	// Home is where Claude profiles are discovered (~/.claude, ~/.claude-*);
	// NewRegistry defaults it to the user's home, "" discovers none.
	Home             string
	ClaudeConfigDirs []string // extra Claude profiles, searched first; expanded (no "~")
	OpenCodeDBPath   string   // default ~/.local/share/opencode/opencode.db
	AgyBrainDir      string   // default ~/.gemini/antigravity-cli/brain
}

// Registry maps agent names to adapters, falling back to genericAdapter.
type Registry struct {
	adapters map[string]Adapter
	generic  Adapter
}

// NewRegistry initializes an agent registry with configured paths and default adapters.
func NewRegistry(cfg Config) *Registry {
	home, _ := os.UserHomeDir()
	if cfg.Home == "" {
		cfg.Home = home
	}
	// Default OpenCode DB path if not provided
	if cfg.OpenCodeDBPath == "" && home != "" {
		cfg.OpenCodeDBPath = filepath.Join(home, ".local", "share", "opencode", "opencode.db")
	}
	// Default Antigravity brain dir if not provided
	if cfg.AgyBrainDir == "" && home != "" {
		cfg.AgyBrainDir = filepath.Join(home, ".gemini", "antigravity-cli", "brain")
	}

	gen := newGenericAdapter()
	return &Registry{
		adapters: map[string]Adapter{
			"claude":   newClaudeAdapter(cfg),
			"agy":      newAgyAdapter(cfg),
			"opencode": newOpenCodeAdapter(cfg),
		},
		generic: gen,
	}
}

// For returns the adapter for the named agent, or the generic adapter if unknown.
func (r *Registry) For(agent string) Adapter {
	if r == nil {
		return newGenericAdapter()
	}
	if a, ok := r.adapters[agent]; ok {
		return a
	}
	return r.generic
}

// FallbackAuthPrompt builds a non-interactive Kind=auth prompt when herdr
// reports status.kind == "auth" but the screen has no parseable login menu or
// code-paste box (e.g. waiting on a local browser loopback callback).
func FallbackAuthPrompt(title string) Prompt {
	t := strings.TrimSpace(title)
	if t == "" {
		t = "Sign in required"
	}
	return Prompt{
		Public: model.PendingPrompt{
			Kind:        model.PromptAuth,
			Title:       t,
			Options:     []model.PromptOption{},
			Fingerprint: model.Fingerprint(model.PromptAuth, t, "", nil),
		},
		Keys: make(map[string][]string),
	}
}

// UnknownPrompt builds the Kind=unknown prompt with RawTail (last 12 non-empty lines, right-trimmed).
func UnknownPrompt(screen string) Prompt {
	lines := strings.Split(strings.ReplaceAll(screen, "\r\n", "\n"), "\n")
	var nonEmpty []string
	for _, l := range lines {
		trimmed := strings.TrimRight(l, " \t")
		if trimmed != "" {
			nonEmpty = append(nonEmpty, trimmed)
		}
	}

	start := 0
	if len(nonEmpty) > 12 {
		start = len(nonEmpty) - 12
	}
	rawTail := strings.Join(nonEmpty[start:], "\n")

	return Prompt{
		Public: model.PendingPrompt{
			Kind:        model.PromptUnknown,
			Title:       "",
			Detail:      "",
			Options:     []model.PromptOption{},
			Fingerprint: model.Fingerprint(model.PromptUnknown, "", "", nil),
			RawTail:     rawTail,
		},
		Keys: make(map[string][]string),
	}
}

// transcriptTime normalizes a transcript timestamp (RFC 3339 with or without
// fractional seconds) to the contracts' RFC 3339 UTC form. It returns "" when
// the value does not parse: the field is optional, never an error.
func transcriptTime(s string) string {
	if s == "" {
		return ""
	}
	t, err := time.Parse(time.RFC3339Nano, s)
	if err != nil {
		return ""
	}
	return t.UTC().Format(time.RFC3339)
}

// millisTime formats a Unix time in milliseconds (OpenCode's time_created) as
// RFC 3339 UTC; "" for 0.
func millisTime(ms int64) string {
	if ms <= 0 {
		return ""
	}
	return time.UnixMilli(ms).UTC().Format(time.RFC3339)
}
