package agents

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

type agyAdapter struct {
	*genericAdapter
	cfg Config
	// tailWindows are the transcript tail sizes LastTurn reads, smallest
	// first: tool-heavy turns can push USER_INPUT megabytes before the end.
	tailWindows []int64
	// pidOpenFiles returns the file paths currently open by pid. Overridden in tests.
	pidOpenFiles func(ctx context.Context, pid int) ([]string, error)
	// listModels runs `agy models` and returns its stdout. Overridden in tests.
	listModels func(ctx context.Context) (string, error)
	// now returns the current time for model-cache TTL checks. Overridden in tests.
	now func() time.Time

	modelsMu       sync.Mutex
	cachedModels   []model.ModelOption
	cachedVariants map[string]map[string]string
	cachedAt       time.Time

	stepsMu    sync.Mutex
	stepsCache map[string]agyStepsCacheEntry
}

type agyStepsCacheEntry struct {
	size    int64
	modTime time.Time
	steps   []model.AgentStep
}

func newAgyAdapter(cfg Config) *agyAdapter {
	a := &agyAdapter{
		genericAdapter: newGenericAdapter(),
		cfg:            cfg,
		tailWindows:    []int64{256 << 10, 1 << 20, 4 << 20},
		pidOpenFiles:   defaultPIDOpenFiles,
		now:            time.Now,
	}
	a.listModels = a.defaultListModels
	return a
}

// SplitScreenTurn implements ScreenTurnReader: agy echoes the user's message
// as "> text", wrapped lines indented by 2, and prints its reply under it.
func (a *agyAdapter) SplitScreenTurn(lines []string) (string, []string, bool) {
	return echoedMessage(lines, "> ")
}

func (a *agyAdapter) TaskTitle(rawTitle string) string {
	t := strings.TrimSpace(rawTitle)
	if strings.HasPrefix(t, "agy --conversation") {
		return ""
	}
	return t
}

func (a *agyAdapter) ScreenTurn(screen string) *model.HistoryItem {
	lines := screenBody(screen)
	if query, reply, ok := a.SplitScreenTurn(lines); ok {
		if reply = dedent(reply); len(reply) > 0 {
			return screenItem(query, reply)
		}
		return nil
	}
	return screenItem("", lines)
}

func (a *agyAdapter) ObserveSettledTurn(ctx context.Context, ref SessionRef) (*model.HistoryItem, BackgroundTasks, error) {
	item, err := a.LastTurn(ctx, ref)
	return item, BackgroundTasks{}, err
}

// maxAgySteps caps the number of task plan steps published per turn.
const maxAgySteps = 12

// ObserveWorkingTurn reads the active turn's latest update_steps tool call from
// agy's transcript. It stats the file first and returns the cached slice when
// size and mtime are unchanged, keeping periodic working-pane checks cheap.
func (a *agyAdapter) ObserveWorkingTurn(ctx context.Context, ref SessionRef) (TurnEnd, BackgroundTasks, bool, error) {
	path := a.resolvePath(ctx, ref)
	if path == "" {
		return TurnEnd{}, BackgroundTasks{}, true, nil
	}
	fi, err := os.Stat(path)
	if err != nil {
		return TurnEnd{}, BackgroundTasks{}, true, ErrNoTranscript
	}

	a.stepsMu.Lock()
	if cached, ok := a.stepsCache[path]; ok && cached.size == fi.Size() && cached.modTime.Equal(fi.ModTime()) {
		steps := append([]model.AgentStep(nil), cached.steps...)
		a.stepsMu.Unlock()
		return TurnEnd{Steps: steps}, BackgroundTasks{}, true, nil
	}
	a.stepsMu.Unlock()

	windows := a.tailWindows
	if len(windows) == 0 {
		windows = []int64{256 << 10, 1 << 20, 4 << 20}
	}

	var steps []model.AgentStep
	for i, window := range windows {
		content, err := TailFile(path, window)
		if err != nil {
			return TurnEnd{}, BackgroundTasks{}, true, ErrNoTranscript
		}
		var foundBoundary bool
		steps, foundBoundary, err = parseAgyActiveSteps(ctx, content)
		if err != nil {
			return TurnEnd{}, BackgroundTasks{}, true, err
		}
		if len(steps) > 0 || foundBoundary || fi.Size() <= window || i == len(windows)-1 {
			break
		}
	}

	a.stepsMu.Lock()
	if a.stepsCache == nil {
		a.stepsCache = make(map[string]agyStepsCacheEntry)
	}
	a.stepsCache[path] = agyStepsCacheEntry{
		size:    fi.Size(),
		modTime: fi.ModTime(),
		steps:   append([]model.AgentStep(nil), steps...),
	}
	a.stepsMu.Unlock()

	return TurnEnd{Steps: steps}, BackgroundTasks{}, true, nil
}

type agyToolCall struct {
	Name string          `json:"name"`
	Args json.RawMessage `json:"args"`
}

type agyUpdateStepsArgs struct {
	Steps []struct {
		Title  string `json:"title"`
		Status string `json:"status"`
	} `json:"steps"`
}

func normalizeStepStatus(s string) model.StepStatus {
	switch model.StepStatus(strings.ToLower(strings.TrimSpace(s))) {
	case model.StepDone:
		return model.StepDone
	case model.StepInProgress:
		return model.StepInProgress
	case model.StepSkipped:
		return model.StepSkipped
	case model.StepFailed:
		return model.StepFailed
	default:
		return model.StepPending
	}
}

// parseAgyActiveSteps extracts the latest update_steps checklist emitted after
// the last USER_INPUT in content. foundBoundary is true when a USER_INPUT line
// was present in the tail window.
func parseAgyActiveSteps(ctx context.Context, content string) ([]model.AgentStep, bool, error) {
	var current []model.AgentStep
	foundBoundary := false

	for _, l := range strings.Split(content, "\n") {
		if err := ctx.Err(); err != nil {
			return nil, false, err
		}
		if !strings.Contains(l, `"USER_INPUT"`) && !strings.Contains(l, `"update_steps"`) {
			continue
		}
		trimmed := strings.TrimSpace(l)
		if trimmed == "" {
			continue
		}
		var row agyStep
		if err := json.Unmarshal([]byte(trimmed), &row); err != nil {
			continue
		}
		if row.Type == "USER_INPUT" {
			foundBoundary = true
			current = nil
			continue
		}
		if row.Type != "PLANNER_RESPONSE" || len(row.ToolCalls) == 0 {
			continue
		}
		var calls []agyToolCall
		if err := json.Unmarshal(row.ToolCalls, &calls); err != nil {
			continue
		}
		for _, tc := range calls {
			if tc.Name != "update_steps" || len(tc.Args) == 0 {
				continue
			}
			var args agyUpdateStepsArgs
			if err := json.Unmarshal(tc.Args, &args); err != nil {
				continue
			}
			parsed := make([]model.AgentStep, 0, len(args.Steps))
			for _, st := range args.Steps {
				title := strings.TrimSpace(st.Title)
				if title == "" {
					continue
				}
				parsed = append(parsed, model.AgentStep{
					Title:  title,
					Status: normalizeStepStatus(st.Status),
				})
				if len(parsed) >= maxAgySteps {
					break
				}
			}
			current = parsed
		}
	}
	return current, foundBoundary, nil
}

func (a *agyAdapter) Name() string {
	return "agy"
}

func (a *agyAdapter) PromptWhileWorking() bool {
	return true
}

// AuthSettleGrace implements AuthSettler: agy briefly emits OSC 7501
// status.kind="auth" ("Sign in required") during startup before silent auth
// finishes. Waiting up to 2s only while nothing parseable is on screen absorbs
// that flash with zero latency impact on real prompts.
func (a *agyAdapter) AuthSettleGrace() time.Duration {
	return 2 * time.Second
}

func (a *agyAdapter) ParsePrompt(screen string) (Prompt, bool) {
	lines := screenLines(screen)

	if p, ok := a.parseAuthCodePrompt(lines); ok {
		return p, true
	}

	m, ok := findMenu(screen)
	if !ok {
		return a.parseArrowPrompt(lines)
	}

	// Antigravity replaces its input box (">" between two rules) with the
	// dialog. herdr may report the pane as done or working while the dialog is
	// open, so the screen, not the status, decides.
	if !dialogAtBottom(lines, m, ">") {
		return Prompt{}, false
	}

	// Unauthenticated Step 1 ("Select login method:"): numbered options, but
	// verified live in aw=sandbox to require arrow keys + Enter (digits do nothing).
	if p, ok := a.parseAuthMethodMenu(lines, m); ok {
		return p, true
	}

	// Find the separator line above the menu
	sepIdx := -1
	for j := m.StartLine - 1; j >= 0; j-- {
		if isBoxOrSepLine(lines[j]) {
			sepIdx = j
			break
		}
	}

	var title string
	var detail string

	if sepIdx > 0 {
		// Title is the line above the separator
		above := sepIdx - 1
		for above >= 0 && strings.TrimSpace(lines[above]) == "" {
			above--
		}
		if above >= 0 {
			title = cleanBoxChars(lines[above])
		}

		if title == "Command" {
			// Find "Requesting permission for:" then next non-empty line
			for k := sepIdx + 1; k < m.StartLine; k++ {
				cleaned := cleanBoxChars(lines[k])
				if strings.Contains(cleaned, "Requesting permission for:") {
					for l := k + 1; l < m.StartLine; l++ {
						cmd := cleanBoxChars(lines[l])
						if cmd != "" && !strings.HasPrefix(cmd, "Run this command?") {
							detail = cmd
							break
						}
					}
					break
				}
			}
		} else if title == "Pending edit" {
			// First non-empty line below separator is file path + diff count
			for k := sepIdx + 1; k < m.StartLine; k++ {
				cleaned := cleanBoxChars(lines[k])
				if cleaned != "" {
					detail = cleaned
					break
				}
			}
		}
	}

	if title != "" {
		m.Title = title
		m.Detail = detail
	} else if (strings.HasPrefix(m.Title, "… (") || strings.HasPrefix(m.Title, "... (")) && strings.HasSuffix(m.Title, "hidden)") && m.Detail != "" {
		parts := strings.SplitN(m.Detail, "\n", 2)
		m.Title = strings.TrimSpace(parts[0])
		if len(parts) > 1 {
			m.Detail = strings.TrimSpace(parts[1])
		} else {
			m.Detail = ""
		}
	}

	built := buildPrompt(m, digitKeys)
	// "Write-in..." (agy question prompt) opens a free-text field the phone/watch cannot fill.
	p := withoutOptions(built, func(o model.PromptOption) bool {
		l := strings.ToLower(strings.TrimSpace(o.Label))
		return l == "write-in..." || l == "write-in…" || strings.HasPrefix(l, "write-in...") || strings.HasPrefix(l, "write-in…")
	})

	// Quirk: Antigravity disables Esc during file edits and uses option 2 to reject
	if title == "Pending edit" {
		p.CancelKeys = []string{"2"}
	}

	return p, true
}

// parseAuthMethodMenu detects Antigravity's login method selector
// ("Select login method: > 1. Google OAuth / 2. Use a Google Cloud project").
func (a *agyAdapter) parseAuthMethodMenu(lines []string, m parsedMenu) (Prompt, bool) {
	isLoginMethod := strings.EqualFold(strings.TrimSuffix(strings.TrimSpace(m.Title), ":"), "Select login method")
	if !isLoginMethod {
		return Prompt{}, false
	}

	var intro string
	for i := 0; i < m.StartLine; i++ {
		c := cleanBoxChars(lines[i])
		if strings.Contains(c, "not signed in") {
			intro = c
			break
		}
	}

	m.Title = "Select login method"
	m.Detail = intro
	p := buildPrompt(m, arrowKeys)
	p.Public.Kind = model.PromptAuth
	p.Public.Fingerprint = model.Fingerprint(p.Public.Kind, p.Public.Title, p.Public.Detail, optionTexts(p.Public.Options))
	return p, true
}

// parseAuthCodePrompt detects Antigravity's OAuth URL + authorization-code paste
// screen ("Open the URL below in your browser:" + wrapped https://... URL +
// "authorization code..."). Like all dialog parsers, it verifies agy's ">"
// input box is absent below the prompt so quoted OAuth text in a normal reply
// never false-positives and blocks dictation.
func (a *agyAdapter) parseAuthCodePrompt(lines []string) (Prompt, bool) {
	urlHeaderIdx := -1
	codeLineIdx := -1
	for i, l := range lines {
		c := cleanBoxChars(l)
		lower := strings.ToLower(c)
		if strings.Contains(lower, "open the url below in your browser") ||
			strings.Contains(lower, "open this url in your local browser") {
			urlHeaderIdx = i
		}
		if strings.Contains(lower, "authorization code") ||
			strings.Contains(lower, "paste your api key") {
			codeLineIdx = i
		}
	}
	if urlHeaderIdx < 0 || codeLineIdx <= urlHeaderIdx {
		return Prompt{}, false
	}
	if !dialogAtBottom(lines, parsedMenu{EndLine: codeLineIdx}, ">") {
		return Prompt{}, false
	}

	// Collect wrapped URL lines starting with https:// right after urlHeaderIdx
	// until the closing box rule or blank line.
	var urlParts []string
	inURL := false
	for i := urlHeaderIdx + 1; i < len(lines); i++ {
		c := cleanBoxChars(lines[i])
		if isBoxOrSepLine(lines[i]) {
			if inURL {
				break
			}
			continue
		}
		if c == "" {
			if inURL {
				break
			}
			continue
		}
		if !inURL {
			if strings.HasPrefix(c, "https://") || strings.HasPrefix(c, "http://") {
				inURL = true
				urlParts = append(urlParts, c)
			}
			continue
		}
		// Wrapped URL continuation lines never contain spaces.
		if strings.ContainsRune(c, ' ') {
			break
		}
		urlParts = append(urlParts, c)
	}

	authURL := strings.Join(urlParts, "")
	if authURL == "" {
		return Prompt{}, false
	}

	title := "Sign in required"
	detail := "Open the URL in your browser, then paste the authorization code below."
	return Prompt{
		Public: model.PendingPrompt{
			Kind:        model.PromptAuth,
			Title:       title,
			Detail:      detail,
			Options:     []model.PromptOption{},
			Fingerprint: model.Fingerprint(model.PromptAuth, title, detail, nil),
			AuthURL:     authURL,
			AcceptsText: true,
		},
		Keys: make(map[string][]string),
	}, true
}

// parseArrowPrompt parses Antigravity's unnumbered arrow-key dialogs (e.g. the
// workspace trust screen with "> Yes, I trust this folder" / "No, exit" and
// footer "↑/↓ Navigate · enter Confirm").
func (a *agyAdapter) parseArrowPrompt(lines []string) (Prompt, bool) {
	m, ok := findArrowMenu(lines, ">", func(lower string) bool {
		return strings.Contains(lower, "↑/↓") &&
			(strings.Contains(lower, "enter confirm") || strings.Contains(lower, "enter select"))
	})
	if !ok {
		return Prompt{}, false
	}

	// Workspace trust screen: "Accessing workspace:\n\n<path>\n\nDo you trust ...?"
	var workspacePath, question string
	for i := 0; i < m.StartLine; i++ {
		c := cleanBoxChars(lines[i])
		if c == "" {
			continue
		}
		if c == "Accessing workspace:" {
			for j := i + 1; j < m.StartLine; j++ {
				if p := cleanBoxChars(lines[j]); p != "" {
					workspacePath = p
					break
				}
			}
		} else if strings.HasSuffix(c, "?") {
			question = c
		}
	}
	if workspacePath != "" && question != "" {
		m.Title = question
		m.Detail = workspacePath
	}

	return buildPrompt(m, arrowKeys), true
}

type agyStep struct {
	Type      string          `json:"type"`
	Status    string          `json:"status"`
	Error     string          `json:"error"`
	Content   string          `json:"content"`
	CreatedAt string          `json:"created_at"`
	ToolCalls json.RawMessage `json:"tool_calls,omitempty"`
}

// agyEntry is one parsed step of an agy transcript.
type agyEntry struct {
	stepType  string
	status    string
	errText   string
	content   string
	createdAt string
	toolCalls bool
}

// parseAgyEntries reads the steps of an agy transcript tail, in order.
func parseAgyEntries(ctx context.Context, content string) ([]agyEntry, error) {
	var entries []agyEntry
	for _, l := range strings.Split(content, "\n") {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
		trimmed := strings.TrimSpace(l)
		if trimmed == "" {
			continue
		}

		var row agyStep
		if err := json.Unmarshal([]byte(trimmed), &row); err != nil {
			continue
		}

		hasToolCalls := false
		if len(row.ToolCalls) > 0 && string(row.ToolCalls) != "null" && string(row.ToolCalls) != "[]" {
			hasToolCalls = true
		}

		entries = append(entries, agyEntry{
			stepType:  row.Type,
			status:    row.Status,
			errText:   row.Error,
			content:   row.Content,
			createdAt: row.CreatedAt,
			toolCalls: hasToolCalls,
		})
	}
	return entries, nil
}

func (a *agyAdapter) LastTurn(ctx context.Context, ref SessionRef) (*model.HistoryItem, error) {
	path := a.resolvePath(ctx, ref)
	if path == "" {
		return nil, ErrNoTranscript
	}

	fi, err := os.Stat(path)
	if err != nil {
		return nil, ErrNoTranscript
	}

	windows := a.tailWindows
	if len(windows) == 0 {
		windows = []int64{256 << 10, 1 << 20, 4 << 20}
	}

	var steps []agyEntry
	lastUserIdx := -1
	for i, window := range windows {
		content, err := TailFile(path, window)
		if err != nil {
			return nil, ErrNoTranscript
		}

		steps, err = parseAgyEntries(ctx, content)
		if err != nil {
			return nil, err
		}

		// Query = content of last USER_INPUT step
		lastUserIdx = -1
		for j := len(steps) - 1; j >= 0; j-- {
			if steps[j].stepType == "USER_INPUT" {
				lastUserIdx = j
				break
			}
		}
		if lastUserIdx >= 0 || fi.Size() <= window || i == len(windows)-1 {
			break
		}
	}

	var query, askedAt string
	var querySender *model.QuerySender
	startIdx := 0
	if lastUserIdx >= 0 {
		query, querySender = NormalizeQuery(steps[lastUserIdx].content, AgyQueryTagRules)
		askedAt = transcriptTime(steps[lastUserIdx].createdAt)
		startIdx = lastUserIdx + 1
	}

	// Response = content of the last PLANNER_RESPONSE after that query (or in
	// the largest tail window if USER_INPUT lies earlier) that has non-empty
	// content and no tool_calls, or the last API/stream error if no reply followed.
	response, responseKind, completedAt := agyTurnResponse(steps, startIdx, len(steps))
	if response == "" {
		if len(steps) > 0 {
			// Valid transcript, but the turn is still running or was interrupted
			// before any final reply: return ErrNoReply so the bridge does not
			// fall back to a raw screen capture.
			return nil, fmt.Errorf("%w: the last turn has no answer yet", ErrNoReply)
		}
		return nil, ErrNoTranscript
	}

	response = model.TruncateUTF8(response, model.MaxResponseBytes)

	return &model.HistoryItem{
		Query:        query,
		QuerySender:  querySender,
		Response:     response,
		ResponseKind: responseKind,
		Source:       "transcript",
		AskedAt:      askedAt,
		CompletedAt:  completedAt,
	}, nil
}

// RecentTurns implements HistoryReader: up to max finished turns, newest
// first, from the transcript's largest tail window. A turn ends where the next
// USER_INPUT starts; its answer is the last PLANNER_RESPONSE with text and no
// tool calls in between.
func (a *agyAdapter) RecentTurns(ctx context.Context, ref SessionRef, max int) ([]model.HistoryItem, error) {
	if max <= 0 {
		return nil, ErrNoTranscript
	}
	path := a.resolvePath(ctx, ref)
	if path == "" {
		return nil, ErrNoTranscript
	}
	window := int64(4 << 20)
	if len(a.tailWindows) > 0 {
		window = a.tailWindows[len(a.tailWindows)-1]
	}
	content, err := TailFile(path, window)
	if err != nil {
		return nil, ErrNoTranscript
	}
	steps, err := parseAgyEntries(ctx, content)
	if err != nil {
		return nil, err
	}

	items := make([]model.HistoryItem, 0, max)
	for i, s := range steps {
		if s.stepType != "USER_INPUT" {
			continue
		}
		query, querySender := NormalizeQuery(s.content, AgyQueryTagRules)
		if query == "" {
			continue
		}
		end := len(steps)
		for j := i + 1; j < len(steps); j++ {
			if steps[j].stepType == "USER_INPUT" {
				end = j
				break
			}
		}
		response, responseKind, completedAt := agyTurnResponse(steps, i+1, end)
		if response == "" {
			continue
		}
		items = append(items, model.HistoryItem{
			Query:        query,
			QuerySender:  querySender,
			Response:     model.TruncateUTF8(response, model.MaxResponseBytes),
			ResponseKind: responseKind,
			Source:       "transcript",
			AskedAt:      transcriptTime(s.createdAt),
			CompletedAt:  completedAt,
		})
	}
	if len(items) == 0 {
		return nil, ErrNoTranscript
	}
	// Oldest first in the file: keep the newest max, newest first.
	if len(items) > max {
		items = items[len(items)-max:]
	}
	for i, j := 0, len(items)-1; i < j; i, j = i+1, j-1 {
		items[i], items[j] = items[j], items[i]
	}
	return items, nil
}

// agyTurnResponse collects the final reply in steps[start:end]: the last
// non-empty PLANNER_RESPONSE without tool calls, or an ERROR_MESSAGE /
// failed PLANNER_RESPONSE (responseKind="error") when no normal reply followed.
func agyTurnResponse(steps []agyEntry, start, end int) (response, responseKind, completedAt string) {
	for i := start; i < end; i++ {
		s := steps[i]
		if s.stepType == "PLANNER_RESPONSE" && !s.toolCalls && strings.TrimSpace(s.content) != "" {
			response, responseKind, completedAt = s.content, "", transcriptTime(s.createdAt)
		} else if (s.stepType == "ERROR_MESSAGE" || (s.stepType == "PLANNER_RESPONSE" && s.status == "ERROR")) && strings.TrimSpace(s.errText) != "" {
			response, responseKind, completedAt = s.errText, "error", transcriptTime(s.createdAt)
		}
	}
	return strings.TrimSpace(response), responseKind, completedAt
}

// agyUserRequest returns what the user typed. Antigravity (1.2.x) stores a
// USER_INPUT step as "<USER_REQUEST>\n…\n</USER_REQUEST>" followed by blocks
// such as <ADDITIONAL_METADATA> (local time) or <USER_SETTINGS_CHANGE>.
// Content without the wrapper is returned as is.
func agyUserRequest(content string) string {
	text, _ := NormalizeQuery(content, AgyQueryTagRules)
	return text
}

func (a *agyAdapter) resolvePath(ctx context.Context, ref SessionRef) string {
	if ref.Kind == "path" && ref.Value != "" {
		return ref.Value
	}

	if ref.Kind == "id" && ref.Value != "" {
		return a.transcriptPath(ref.Value)
	}

	// Never guess an agy conversation by CWD (last_conversations.json or
	// conversation_metadata.json): multiple agy panes in the same workspace —
	// or a newly opened pane before its first turn — would read another chat's
	// transcript and cross-contaminate histories. Resolve strictly from the
	// foreground PID's own open file descriptors.
	if ref.Value == "" && ref.PID > 0 {
		return a.transcriptPath(a.conversationForPID(ctx, ref.PID))
	}

	return ""
}

func (a *agyAdapter) transcriptPath(id string) string {
	if id == "" || !validSessionID(id) || a.cfg.AgyBrainDir == "" {
		return ""
	}
	target := filepath.Join(a.cfg.AgyBrainDir, id, ".system_generated", "logs", "transcript_full.jsonl")
	if _, err := os.Stat(target); err == nil {
		return target
	}
	return ""
}

// conversationForPID identifies the exact conversation UUID owned by an agy
// process from its open file descriptors:
//  1. <agyRoot>/presence/<uuid>.lock (active conversation lock)
//  2. <agyRoot>/conversations/<uuid>.db* (open conversation SQLite DB)
//  3. <agyRoot>/brain/<uuid>[/...] (open brain directory or file)
//
// Returns "" when the process has no open conversation (e.g. brand-new pane
// before its first turn) or when multiple distinct UUIDs appear at the same
// priority level (ambiguous).
func (a *agyAdapter) conversationForPID(ctx context.Context, pid int) string {
	if a.cfg.AgyBrainDir == "" || pid <= 0 || a.pidOpenFiles == nil {
		return ""
	}
	paths, err := a.pidOpenFiles(ctx, pid)
	if err != nil || len(paths) == 0 {
		return ""
	}

	cleanBrain := filepath.Clean(a.cfg.AgyBrainDir)
	roots := []string{filepath.Dir(cleanBrain)}
	if resolved, err := filepath.EvalSymlinks(roots[0]); err == nil && resolved != roots[0] {
		roots = append(roots, resolved)
	}

	presenceIDs := make(map[string]struct{})
	convIDs := make(map[string]struct{})
	brainIDs := make(map[string]struct{})

	sep := string(filepath.Separator)
	for _, raw := range paths {
		p := filepath.Clean(raw)
		for _, root := range roots {
			presencePrefix := filepath.Join(root, "presence") + sep
			if strings.HasPrefix(p, presencePrefix) {
				rest := strings.TrimPrefix(p, presencePrefix)
				if !strings.Contains(rest, sep) && strings.HasSuffix(rest, ".lock") {
					id := strings.TrimSuffix(rest, ".lock")
					if validSessionID(id) {
						presenceIDs[id] = struct{}{}
					}
				}
				break
			}

			convPrefix := filepath.Join(root, "conversations") + sep
			if strings.HasPrefix(p, convPrefix) {
				rest := strings.TrimPrefix(p, convPrefix)
				if !strings.Contains(rest, sep) {
					for _, suffix := range []string{".db-wal", ".db-shm", ".db"} {
						if strings.HasSuffix(rest, suffix) {
							id := strings.TrimSuffix(rest, suffix)
							if validSessionID(id) {
								convIDs[id] = struct{}{}
							}
							break
						}
					}
				}
				break
			}

			brainPrefix := filepath.Join(root, "brain") + sep
			if strings.HasPrefix(p, brainPrefix) {
				rest := strings.TrimPrefix(p, brainPrefix)
				id := rest
				if idx := strings.Index(rest, sep); idx >= 0 {
					id = rest[:idx]
				}
				if validSessionID(id) {
					brainIDs[id] = struct{}{}
				}
				break
			}
		}
	}

	for _, bucket := range []map[string]struct{}{presenceIDs, convIDs, brainIDs} {
		if len(bucket) == 1 {
			for id := range bucket {
				return id
			}
		}
		if len(bucket) > 1 {
			return ""
		}
	}
	return ""
}

func defaultPIDOpenFiles(ctx context.Context, pid int) ([]string, error) {
	if pid <= 0 {
		return nil, nil
	}
	switch runtime.GOOS {
	case "linux":
		fdDir := filepath.Join("/proc", strconv.Itoa(pid), "fd")
		entries, err := os.ReadDir(fdDir)
		if err != nil {
			return nil, err
		}
		paths := make([]string, 0, len(entries))
		for _, entry := range entries {
			if target, err := os.Readlink(filepath.Join(fdDir, entry.Name())); err == nil && target != "" {
				paths = append(paths, target)
			}
		}
		return paths, nil

	case "darwin":
		lsofPath, err := exec.LookPath("lsof")
		if err != nil {
			// launchd / macOS app bundles may omit /usr/sbin from PATH.
			if _, statErr := os.Stat("/usr/sbin/lsof"); statErr == nil {
				lsofPath = "/usr/sbin/lsof"
			} else {
				return nil, err
			}
		}
		cmd := exec.CommandContext(ctx, lsofPath, "-a", "-p", strconv.Itoa(pid), "-Fn")
		out, err := cmd.Output()
		if len(out) == 0 && err != nil {
			return nil, err
		}
		var paths []string
		for _, line := range strings.Split(string(out), "\n") {
			if strings.HasPrefix(line, "n/") {
				paths = append(paths, line[1:])
			}
		}
		return paths, nil

	default:
		return nil, nil
	}
}
