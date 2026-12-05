package push

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"sort"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

// Event describes the notification type.
type Event string

const (
	EventBlocked Event = "blocked"
	EventDone    Event = "done"
	EventDigest  Event = "digest"
	// EventResolved tells the app to withdraw the notification of a blocked
	// push whose agent is no longer blocked.
	EventResolved Event = "resolved"
)

const (
	defaultDebounce = 5 * time.Second
	defaultWindow   = 10 * time.Second
	// maxShownBlocked caps Dispatcher.blockedShown.
	maxShownBlocked = 1024
)

// Message is the push notification payload forwarded to Senders.
type Message struct {
	Event  Event
	PaneID string
	// Host is the pane's host id; empty for a digest.
	Host string
	// HostName is the host's display name, set when the message goes out
	// (Dispatcher.HostName); empty for a digest and for resolved.
	HostName       string
	Agent          string
	Label          string
	Title          string
	Body           string
	StateChangeSeq uint64
	Fingerprint    string
	AllowOptionID  string
	DenyOptionID   string
	// Kind is the blocked prompt's kind (permission, question, unknown).
	Kind string
	// Options are a question's one-tap answers for the notification.
	Options []Choice
	// AnyBlocked is set on a digest that covers at least one blocked agent:
	// it waits for an approval, so it is as urgent as a blocked push.
	AnyBlocked bool
	// IsSubsession is true when this notification originates from a child
	// sub-session (AgentState.ParentPaneID != ""), or a digest of only
	// sub-sessions. Used to apply per-device subsession_push filters.
	IsSubsession bool
}

// Choice is one answer a notification may offer as a one-tap action.
type Choice struct {
	ID    string `json:"id"`
	Label string `json:"label"`
}

// Limits of a notification's one-tap answers.
const (
	maxChoices     = 4
	maxChoiceRunes = 40
)

// Sender delivers a push notification to a platform.
type Sender interface {
	Name() string
	Send(ctx context.Context, m Message) error
}

// ResolvedSender is a Sender whose app can withdraw a notification it already
// shows. Only senders whose SendsResolved reports true get EventResolved
// messages: the others (ntfy, or FCM until it is enabled) cannot take a
// notification back, and would show a bogus one instead.
type ResolvedSender interface {
	Sender
	SendsResolved() bool
}

func sendsResolved(s Sender) bool {
	rs, ok := s.(ResolvedSender)
	return ok && rs.SendsResolved()
}

// noRetryError marks a Send error that the Dispatcher must not retry.
type noRetryError struct {
	err error
}

func (e noRetryError) Error() string { return e.err.Error() }
func (e noRetryError) Unwrap() error { return e.err }

// NoRetry marks err so the Dispatcher does not call Send again. A sender with
// several targets returns it once it has retried each failed target itself:
// retrying the whole Send would deliver twice to the targets that succeeded.
// NoRetry(nil) is nil.
func NoRetry(err error) error {
	if err == nil {
		return nil
	}
	return noRetryError{err: err}
}

// Dispatcher processes agent updates, filters them, applies debounce/digest windows,
// and delivers messages to registered senders.
type Dispatcher struct {
	Senders          []Sender
	Now              func() time.Time
	Logger           *slog.Logger
	DebounceDuration time.Duration
	WindowDuration   time.Duration
	// ReplyWait is how long a done push waits for its pane's reply (the
	// history item the bridge sends right after the transition), so the
	// notification shows the reply instead of "Task finished". 0 pushes at
	// once, without it. The relay sets DefaultReplyWait.
	ReplyWait time.Duration
	// PresenceIdle is how long without input on the host the owner counts as
	// away (AW_PUSH_PRESENCE_IDLE). While they are there, blocked and done
	// pushes are held back (contracts.md §4.3). 0 turns presence off.
	PresenceIdle time.Duration
	// Current returns a pane's current state on a host (the relay's
	// State.Get), for the catch-up when presence ends. nil: no catch-up.
	Current func(host, paneID string) (model.AgentState, bool)
	// HostOnline reports whether a host's bridge is connected (the relay's
	// State.HostOnline): the catch-up leaves an offline host's panes held
	// back. nil: every host is online.
	HostOnline func(host string) bool
	// HostName returns a host's display name and how many hosts the relay
	// knows (the relay's State.HostName). With more than one, titles start
	// with the host's name. nil: the host id, one host.
	HostName func(host string) (name string, hosts int)

	mu        sync.Mutex
	afterFunc func(time.Duration, func()) stopper // time.AfterFunc; tests fake it
	lastPush  map[pushKey]time.Time               // pruned past DebounceDuration
	lastPrune time.Time

	// The current window. Its first message went out right away; the later
	// ones wait in held until the window timer flushes them.
	timer      stopper // nil while no window is open
	windowGen  uint64  // tells a stale timer from the current window's
	windowSent int     // messages of this window already sent
	held       []Message
	latest     map[paneKey]model.AgentState // newest state of every pane in held

	// blockedShown holds the panes whose own blocked push went out and was
	// not withdrawn yet, with when it went out. Capped at maxShownBlocked:
	// a pane removed while blocked is never seen leaving blocked.
	blockedShown map[paneKey]shownPrompt

	// pendingDone holds the done pushes waiting for their pane's reply.
	pendingDone map[paneKey]*pendingDone

	presence presenceState // guarded by mu; presence.go

	wg sync.WaitGroup
}

// DefaultReplyWait is how long the relay lets a done push wait for its reply.
const DefaultReplyWait = 3 * time.Second

// paneKey identifies an agent: herdr numbers its own panes, so a pane id is
// unique only within one host. Every per-pane map is keyed by it.
type paneKey struct {
	host string
	pane string
}

func keyOf(m Message) paneKey { return paneKey{host: m.Host, pane: m.PaneID} }

func agentKey(a model.AgentState) paneKey { return paneKey{host: a.Host, pane: a.PaneID} }

// pushKey is what the debounce remembers: a pane pushed an event.
type pushKey struct {
	pane  paneKey
	event Event
}

// pendingDone is a done push waiting for its pane's reply.
type pendingDone struct {
	msg   Message
	cur   model.AgentState
	timer stopper
}

// stopper is the part of *time.Timer the Dispatcher uses.
type stopper interface {
	Stop() bool
}

func realAfterFunc(d time.Duration, f func()) stopper {
	return time.AfterFunc(d, f)
}

// NewDispatcher creates a new Dispatcher.
func NewDispatcher(senders []Sender, now func() time.Time, logger *slog.Logger) *Dispatcher {
	if now == nil {
		now = time.Now
	}
	if logger == nil {
		logger = slog.Default()
	}
	return &Dispatcher{
		Senders:          senders,
		Now:              now,
		Logger:           logger,
		DebounceDuration: defaultDebounce,
		WindowDuration:   defaultWindow,
		afterFunc:        realAfterFunc,
		lastPush:         make(map[pushKey]time.Time),
		latest:           make(map[paneKey]model.AgentState),
		blockedShown:     make(map[paneKey]shownPrompt),
	}
}

// initLocked gives a Dispatcher built without NewDispatcher (or with zero
// fields) the same defaults, so it never panics on a nil clock or logger.
func (d *Dispatcher) initLocked() {
	if d.Now == nil {
		d.Now = time.Now
	}
	if d.Logger == nil {
		d.Logger = slog.Default()
	}
	if d.DebounceDuration <= 0 {
		d.DebounceDuration = defaultDebounce
	}
	if d.WindowDuration <= 0 {
		d.WindowDuration = defaultWindow
	}
	if d.afterFunc == nil {
		d.afterFunc = realAfterFunc
	}
	if d.lastPush == nil {
		d.lastPush = make(map[pushKey]time.Time)
	}
	if d.latest == nil {
		d.latest = make(map[paneKey]model.AgentState)
	}
	if d.blockedShown == nil {
		d.blockedShown = make(map[paneKey]shownPrompt)
	}
	if d.pendingDone == nil {
		d.pendingDone = make(map[paneKey]*pendingDone)
	}
	if d.presence.quiet == nil {
		d.presence.quiet = make(map[paneKey]struct{})
	}
}

// TruncateRunes cuts s to at most maxRunes on a rune boundary and appends "…" when cut.
func TruncateRunes(s string, maxRunes int) string {
	if maxRunes <= 0 {
		return "…"
	}
	if utf8.RuneCountInString(s) <= maxRunes {
		return s
	}

	target := maxRunes - 1
	count := 0
	for i := range s {
		if count == target {
			return s[:i] + "…"
		}
		count++
	}
	return s + "…"
}

// OnAgentUpdate implements relay.Notifier.
func (d *Dispatcher) OnAgentUpdate(prev *model.AgentState, cur model.AgentState) {
	upgrade := isUnknownUpgrade(prev, cur)
	msg, shouldPush := d.buildMessage(prev, cur)

	d.mu.Lock()
	defer d.mu.Unlock()
	d.initLocked()
	key := agentKey(cur)

	// A held message is checked against its pane's newest state at flush.
	if _, held := d.latest[key]; held {
		d.latest[key] = cur
	}

	// An unknown -> parsed blocked upgrade replaces the earlier generic alert
	// immediately rather than sitting behind the per-pane debounce.
	if upgrade {
		delete(d.lastPush, pushKey{key, EventBlocked})
	}

	// The pane's blocked notification is stale once the pane leaves blocked
	// (answered on the Mac, on another watch, or canceled): withdraw it right
	// away. No debounce, no window, no digest.
	if _, shown := d.blockedShown[key]; shown && cur.Status != model.StatusBlocked {
		delete(d.blockedShown, key)
		d.dispatchLocked(Message{Event: EventResolved, Host: cur.Host, PaneID: cur.PaneID, StateChangeSeq: cur.StateChangeSeq})
	}

	// A held-back prompt is stale once its pane leaves blocked.
	if _, held := d.presence.quiet[key]; held && cur.Status != model.StatusBlocked {
		delete(d.presence.quiet, key)
	}

	// A done push waiting for its reply follows the pane's newest state.
	if p, ok := d.pendingDone[key]; ok {
		p.cur = cur
	}

	if shouldPush && d.heldBackLocked(msg) {
		return
	}
	if shouldPush {
		if msg.Event == EventDone && d.ReplyWait > 0 {
			d.waitForReplyLocked(msg, cur)
		} else {
			d.enqueueLocked(msg, cur)
		}
	}
}

// OnAgentRemoved implements relay.Notifier: a pane was closed or removed.
// Single-pane state is cleaned up: held messages, pending reply waits,
// quiet presence state, debounce timers, and any active blocked notification
// is withdrawn with EventResolved.
func (d *Dispatcher) OnAgentRemoved(host, paneID string) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.initLocked()

	d.agentRemovedLocked(paneKey{host: host, pane: paneID})
}

func (d *Dispatcher) agentRemovedLocked(key paneKey) {
	held := d.held[:0]
	for _, m := range d.held {
		if !(m.Host == key.host && m.PaneID == key.pane) {
			held = append(held, m)
		}
	}
	clear(d.held[len(held):])
	d.held = held

	delete(d.latest, key)

	if p, ok := d.pendingDone[key]; ok {
		p.timer.Stop()
		delete(d.pendingDone, key)
	}

	delete(d.presence.quiet, key)

	for pk := range d.lastPush {
		if pk.pane == key {
			delete(d.lastPush, pk)
		}
	}

	if shown, ok := d.blockedShown[key]; ok {
		delete(d.blockedShown, key)
		d.dispatchLocked(Message{
			Event:          EventResolved,
			Host:           key.host,
			PaneID:         key.pane,
			StateChangeSeq: shown.seq,
		})
	}
}

// OnSnapshot implements relay.Notifier: a host sent a full snapshot of its agents.
// A snapshot never triggers new blocked or done pushes. For panes already tracked
// on this host, it reconciles their state: missing panes are cleaned up as removed
// (with EventResolved if blocked was shown), and present panes update held/quiet state
// and withdraw blocked notifications if no longer blocked.
func (d *Dispatcher) OnSnapshot(host string, agents []model.AgentState) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.initLocked()

	newAgents := make(map[string]model.AgentState, len(agents))
	for _, a := range agents {
		a.Host = host
		newAgents[a.PaneID] = a
	}

	tracked := make(map[string]struct{})
	for k := range d.blockedShown {
		if k.host == host {
			tracked[k.pane] = struct{}{}
		}
	}
	for k := range d.presence.quiet {
		if k.host == host {
			tracked[k.pane] = struct{}{}
		}
	}
	for k := range d.pendingDone {
		if k.host == host {
			tracked[k.pane] = struct{}{}
		}
	}
	for k := range d.latest {
		if k.host == host {
			tracked[k.pane] = struct{}{}
		}
	}
	for _, m := range d.held {
		if m.Host == host {
			tracked[m.PaneID] = struct{}{}
		}
	}
	for pk := range d.lastPush {
		if pk.pane.host == host {
			tracked[pk.pane.pane] = struct{}{}
		}
	}

	paneIDs := make([]string, 0, len(tracked))
	for paneID := range tracked {
		paneIDs = append(paneIDs, paneID)
	}
	sort.Strings(paneIDs)

	for _, paneID := range paneIDs {
		key := paneKey{host: host, pane: paneID}
		cur, present := newAgents[paneID]
		if !present {
			d.agentRemovedLocked(key)
			continue
		}

		if _, held := d.latest[key]; held {
			d.latest[key] = cur
		}
		if _, quiet := d.presence.quiet[key]; quiet && cur.Status != model.StatusBlocked {
			delete(d.presence.quiet, key)
		}
		if p, ok := d.pendingDone[key]; ok {
			p.cur = cur
		}

		if shown, ok := d.blockedShown[key]; ok && cur.Status != model.StatusBlocked {
			delete(d.blockedShown, key)
			seq := cur.StateChangeSeq
			if seq < shown.seq {
				seq = shown.seq
			}
			d.dispatchLocked(Message{
				Event:          EventResolved,
				Host:           host,
				PaneID:         paneID,
				StateChangeSeq: seq,
			})
		}
	}
}

// OnHistoryItem implements relay.Notifier: a pane's new reply. A done push
// waiting for it goes out now, with the reply as its body.
func (d *Dispatcher) OnHistoryItem(item model.HistoryItem) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.initLocked()

	key := paneKey{host: item.Host, pane: item.PaneID}
	p, ok := d.pendingDone[key]
	if !ok {
		return
	}
	p.timer.Stop()
	delete(d.pendingDone, key)
	if body := replyPreview(item.Response); body != "" {
		p.msg.Body = body
	}
	d.enqueueLocked(p.msg, p.cur)
}

// waitForReplyLocked holds done push m until its pane's reply arrives or
// ReplyWait ends. A newer done for the same pane replaces it.
func (d *Dispatcher) waitForReplyLocked(m Message, cur model.AgentState) {
	key := keyOf(m)
	if old, ok := d.pendingDone[key]; ok {
		old.timer.Stop()
	}
	p := &pendingDone{msg: m, cur: cur}
	p.timer = d.afterFunc(d.ReplyWait, func() { d.releaseDone(key, p) })
	d.pendingDone[key] = p
}

// releaseDone is the reply-wait timer's callback: no reply came, so the done
// push goes out with its generic body. It does nothing if the reply came first
// or a newer done replaced p.
func (d *Dispatcher) releaseDone(pane paneKey, p *pendingDone) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.pendingDone[pane] != p {
		return
	}
	delete(d.pendingDone, pane)
	d.enqueueLocked(p.msg, p.cur)
}

// Reply previews fit in previewRunes. A longer reply keeps its first line, up
// to previewHeadRunes, and its end: the first line usually holds the
// conclusion and the end the question or the next step; the middle is detail.
const (
	previewRunes     = 240
	previewHeadRunes = 110
	previewCut       = " … "
)

// replyPreview turns an agent's reply into notification text: markdown
// markers dropped, lines joined, at most previewRunes; a longer reply is its
// first line, previewCut and its end. A markdown table becomes one line per
// row, "first cell: other cells · …", without its header.
func replyPreview(response string) string {
	text := strings.NewReplacer("**", "", "__", "", "`", "").Replace(response)
	lines := strings.Split(text, "\n")
	type part struct {
		text string
		row  bool // a table row: it stays on its own line
	}
	var parts []part
	for i := 0; i < len(lines); i++ {
		if rows, n := tableRows(lines[i:]); n > 0 {
			for _, r := range rows {
				parts = append(parts, part{r, true})
			}
			i += n - 1
			continue
		}
		line := strings.TrimSpace(strings.TrimLeft(strings.TrimSpace(lines[i]), "#>*-•"))
		if line != "" {
			parts = append(parts, part{line, false})
		}
	}
	join := func(ps []part) string {
		var b strings.Builder
		ownLine := false // the last part was a table row
		for _, p := range ps {
			if b.Len() > 0 {
				if p.row || ownLine {
					b.WriteByte('\n')
				} else {
					b.WriteByte(' ')
				}
			}
			b.WriteString(p.text)
			ownLine = p.row
		}
		return b.String()
	}

	full := join(parts)
	if utf8.RuneCountInString(full) <= previewRunes {
		return full
	}
	head := TruncateRunes(parts[0].text, previewHeadRunes)
	rest := join(parts[1:])
	if rest == "" { // one long paragraph: its own end
		rest = parts[0].text
	}
	budget := previewRunes - utf8.RuneCountInString(head) - utf8.RuneCountInString(previewCut)
	return head + previewCut + lastRunes(rest, budget)
}

// lastRunes returns the end of s in at most n runes, starting at a word when
// it is cut, with "…" in front.
func lastRunes(s string, n int) string {
	r := []rune(s)
	if len(r) <= n {
		return s
	}
	tail := r[len(r)-(n-1):]
	if i := strings.IndexAny(string(tail), " \n"); i >= 0 && i < len(string(tail))/3 {
		tail = []rune(strings.TrimLeft(string(tail)[i:], " \n"))
	}
	return "…" + string(tail)
}

// tableRows reads the markdown table lines starts with (a header, a "|---|"
// separator, then rows) and returns each row as preview text and how many
// lines the table spans; n is 0 when lines does not start with a table.
func tableRows(lines []string) (rows []string, n int) {
	if len(lines) < 2 || !strings.HasPrefix(strings.TrimSpace(lines[0]), "|") || !isTableSeparator(lines[1]) {
		return nil, 0
	}
	n = 2
	for ; n < len(lines) && strings.HasPrefix(strings.TrimSpace(lines[n]), "|"); n++ {
		var cells []string
		for _, c := range tableCells(lines[n]) {
			if c != "" {
				cells = append(cells, c)
			}
		}
		switch len(cells) {
		case 0:
		case 1:
			rows = append(rows, cells[0])
		default:
			rows = append(rows, cells[0]+": "+strings.Join(cells[1:], " · "))
		}
	}
	return rows, n
}

func isTableSeparator(line string) bool {
	cells := tableCells(line)
	for _, c := range cells {
		if strings.Trim(c, ":-") != "" || !strings.Contains(c, "--") {
			return false
		}
	}
	return len(cells) > 0
}

// tableCells splits a "| a | b |" line on its unescaped pipes.
func tableCells(line string) []string {
	s := strings.TrimSpace(line)
	s = strings.TrimPrefix(s, "|")
	if strings.HasSuffix(s, "|") && !strings.HasSuffix(s, `\|`) {
		s = s[:len(s)-1]
	}
	var cells []string
	var b strings.Builder
	for i := 0; i < len(s); i++ {
		switch {
		case s[i] == '\\' && i+1 < len(s) && s[i+1] == '|':
			b.WriteByte('|')
			i++
		case s[i] == '|':
			cells = append(cells, strings.TrimSpace(b.String()))
			b.Reset()
		default:
			b.WriteByte(s[i])
		}
	}
	return append(cells, strings.TrimSpace(b.String()))
}

// isUnknownUpgrade reports whether cur stayed blocked while upgrading from an
// unparsed (nil or unknown) prompt to a parsed prompt (ADR-0008).
func isUnknownUpgrade(prev *model.AgentState, cur model.AgentState) bool {
	return prev != nil && prev.Status == model.StatusBlocked && cur.Status == model.StatusBlocked &&
		(prev.Prompt == nil || prev.Prompt.Kind == model.PromptUnknown) &&
		cur.Prompt != nil && cur.Prompt.Kind != model.PromptUnknown
}

// buildMessage determines if a transition should push, and formats the message.
func (d *Dispatcher) buildMessage(prev *model.AgentState, cur model.AgentState) (Message, bool) {
	// Transition 1: (prev == nil || prev.Status != blocked) && cur.Status == blocked
	if (prev == nil || prev.Status != model.StatusBlocked) && cur.Status == model.StatusBlocked {
		return blockedMessage(cur), true
	}

	// Transition 1b: stayed blocked, upgraded from nil/unknown to a parsed prompt
	if isUnknownUpgrade(prev, cur) {
		return blockedMessage(cur), true
	}

	// Transition 2: prev != nil && prev.Status == working && cur.Status == done
	if prev != nil && prev.Status == model.StatusWorking && cur.Status == model.StatusDone {
		return doneMessage(cur), true
	}

	return Message{}, false
}

// blockedMessage announces that cur waits for an answer to its prompt.
func blockedMessage(cur model.AgentState) Message {
	title := fmt.Sprintf("%s needs approval", cur.Label)
	body := ""
	if cur.Prompt == nil || cur.Prompt.Kind == model.PromptUnknown {
		body = "Open Agent Watch to see the question"
	} else if cur.Prompt.Kind == model.PromptAuth {
		title = fmt.Sprintf("%s needs sign-in", cur.Label)
		body = cur.Prompt.Title
		if body == "" {
			body = "Sign in required"
		}
	} else {
		if cur.Prompt.Detail != "" {
			body = fmt.Sprintf("%s: %s", cur.Prompt.Title, cur.Prompt.Detail)
		} else {
			body = cur.Prompt.Title
		}
	}
	body = TruncateRunes(body, 240)

	fingerprint := ""
	allowOpt := ""
	denyOpt := ""
	kind := string(model.PromptUnknown)
	var choices []Choice
	if cur.Prompt != nil {
		fingerprint = cur.Prompt.Fingerprint
		kind = string(cur.Prompt.Kind)
		if cur.Prompt.Kind == model.PromptQuestion && !cur.Prompt.MultiSelect {
			choices = questionChoices(cur.Prompt.Options)
		}
		if cur.Prompt.Kind != model.PromptAuth && !cur.Prompt.MultiSelect {
			for _, opt := range cur.Prompt.Options {
				if allowOpt == "" && opt.Role == model.RoleAllowOnce {
					allowOpt = opt.ID
				}
				if denyOpt == "" && opt.Role == model.RoleDeny {
					denyOpt = opt.ID
				}
			}
		}
	}

	return Message{
		Event:          EventBlocked,
		PaneID:         cur.PaneID,
		Host:           cur.Host,
		Agent:          cur.Agent,
		Label:          cur.Label,
		Title:          title,
		Body:           body,
		StateChangeSeq: cur.StateChangeSeq,
		Fingerprint:    fingerprint,
		AllowOptionID:  allowOpt,
		DenyOptionID:   denyOpt,
		Kind:           kind,
		Options:        choices,
		IsSubsession:   cur.ParentPaneID != "",
	}
}

// questionChoices are the answers a question's notification offers: the
// first maxChoices options that are not allow_always ("don't ask again" needs
// the confirmation only the app can ask for), labels cut to maxChoiceRunes.
func questionChoices(options []model.PromptOption) []Choice {
	var choices []Choice
	for _, o := range options {
		if o.Role == model.RoleAllowAlways {
			continue
		}
		choices = append(choices, Choice{ID: o.ID, Label: TruncateRunes(o.Label, maxChoiceRunes)})
		if len(choices) == maxChoices {
			break
		}
	}
	return choices
}

// doneMessage announces that cur finished its turn.
func doneMessage(cur model.AgentState) Message {
	return Message{
		Event:          EventDone,
		PaneID:         cur.PaneID,
		Host:           cur.Host,
		Agent:          cur.Agent,
		Label:          cur.Label,
		Title:          fmt.Sprintf("%s finished", cur.Label),
		Body:           "Task finished",
		StateChangeSeq: cur.StateChangeSeq,
		IsSubsession:   cur.ParentPaneID != "",
	}
}

// enqueueLocked applies the debounce and the window to m, built from cur.
func (d *Dispatcher) enqueueLocked(m Message, cur model.AgentState) {
	now := d.Now()
	d.pruneLocked(now)

	// The prompt the pane's notification already shows is never pushed again.
	if d.alreadyShownLocked(m) {
		return
	}

	// Debounce: the same pane pushed the same event less than
	// DebounceDuration ago. A done push is dropped: the pane's notification
	// already says it finished. A blocked push is a new prompt and must not
	// be lost, so it is held until the window ends (trailing edge), then
	// pushed if the agent is still blocked, for its prompt at that time.
	if last, ok := d.lastPush[pushKey{keyOf(m), m.Event}]; ok && now.Sub(last) < d.DebounceDuration {
		if m.Event == EventBlocked {
			d.holdLocked(m, cur)
		}
		return
	}

	// Window & digest: latency matters for blocked agents, so the first push
	// of a window goes out immediately and the later ones are held until the
	// window ends. The flush then sends them one by one, or a single digest
	// when more than 3 pushes would go out in the window.
	if d.windowSent == 0 {
		d.sendLocked(m, now)
		d.windowSent = 1
		d.openWindowLocked()
		return
	}
	d.holdLocked(m, cur)
}

// holdLocked keeps m, built from cur, for the end of the window, opening one
// if none is open.
func (d *Dispatcher) holdLocked(m Message, cur model.AgentState) {
	d.openWindowLocked()
	d.held = append(d.held, m)
	d.latest[keyOf(m)] = cur
}

func (d *Dispatcher) openWindowLocked() {
	if d.timer != nil {
		return
	}
	d.windowGen++
	gen := d.windowGen
	d.timer = d.afterFunc(d.WindowDuration, func() { d.flush(gen) })
}

// alreadyShownLocked reports whether m is a blocked push for the very prompt
// its pane's notification shows: same state_change_seq, same fingerprint.
func (d *Dispatcher) alreadyShownLocked(m Message) bool {
	if m.Event != EventBlocked {
		return false
	}
	shown, ok := d.blockedShown[keyOf(m)]
	return ok && shown.seq == m.StateChangeSeq && shown.fingerprint == m.Fingerprint
}

// pruneLocked drops the lastPush entries the debounce can no longer match, so
// the map holds only the panes pushed within the last DebounceDuration. It
// scans at most once per DebounceDuration.
func (d *Dispatcher) pruneLocked(now time.Time) {
	if now.Sub(d.lastPrune) < d.DebounceDuration {
		return
	}
	d.lastPrune = now
	for key, last := range d.lastPush {
		if now.Sub(last) >= d.DebounceDuration {
			delete(d.lastPush, key)
		}
	}
}

// Flush ends the current window now: it sends the held messages that still
// hold, one by one or as one digest.
func (d *Dispatcher) Flush() {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.initLocked()
	d.flushLocked()
}

// flush is the window timer's callback. A timer that fires after its window
// was flushed some other way does nothing.
func (d *Dispatcher) flush(gen uint64) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.timer == nil || d.windowGen != gen {
		return
	}
	d.flushLocked()
}

func (d *Dispatcher) flushLocked() {
	if d.timer != nil {
		d.timer.Stop()
		d.timer = nil
	}
	var due []Message
	for _, m := range dueMessages(d.held, d.latest) {
		// A held prompt that went out in the meantime is not pushed twice.
		if !d.alreadyShownLocked(m) {
			due = append(due, m)
		}
	}
	sent := d.windowSent
	d.held, d.windowSent = nil, 0
	clear(d.latest)

	if sent+len(due) <= 3 {
		now := d.Now()
		for _, m := range due {
			d.sendLocked(m, now)
		}
		return
	}
	// A digest shows no per-pane notification, so there is nothing for a
	// resolved message to withdraw later.
	d.dispatchLocked(digestMessage(due))
}

// sendLocked dispatches a message about one pane and records it: when the
// pane pushed this event (debounce), and for a blocked one which prompt its
// notification shows, to withdraw it when the pane leaves blocked and never
// to push the same prompt twice.
func (d *Dispatcher) sendLocked(m Message, now time.Time) {
	d.dispatchLocked(m)
	key := keyOf(m)
	d.lastPush[pushKey{key, m.Event}] = now
	if m.Event != EventBlocked {
		return
	}
	if _, ok := d.blockedShown[key]; !ok && len(d.blockedShown) >= maxShownBlocked {
		var oldest paneKey
		found := false
		for pane, shown := range d.blockedShown {
			if !found || shown.at.Before(d.blockedShown[oldest].at) {
				oldest, found = pane, true
			}
		}
		delete(d.blockedShown, oldest)
	}
	d.blockedShown[key] = shownPrompt{at: now, seq: m.StateChangeSeq, fingerprint: m.Fingerprint}
}

// shownPrompt is the prompt a pane's blocked notification shows.
type shownPrompt struct {
	at          time.Time
	seq         uint64
	fingerprint string
}

// dueMessages returns what a flush may still push: at most one message per
// agent, built from the agent's newest state, and only while that state is one
// a held message announced. When the agent has left it (the prompt was
// answered, the finished agent is working again) its messages are dropped:
// the watch must never offer to approve a prompt that is gone. A held done
// message keeps its body (the agent's reply) when it is for the turn the
// agent is in now.
func dueMessages(held []Message, latest map[paneKey]model.AgentState) []Message {
	announced := make(map[pushKey]bool)
	doneHeld := make(map[paneKey]Message) // the newest held done message per pane
	var panes []paneKey
	for _, m := range held {
		key := keyOf(m)
		if !announced[pushKey{key, EventBlocked}] && !announced[pushKey{key, EventDone}] {
			panes = append(panes, key)
		}
		announced[pushKey{key, m.Event}] = true
		if m.Event == EventDone {
			doneHeld[key] = m
		}
	}

	var due []Message
	for _, pane := range panes {
		cur, ok := latest[pane]
		switch {
		case !ok:
		case cur.Status == model.StatusBlocked && announced[pushKey{pane, EventBlocked}]:
			due = append(due, blockedMessage(cur))
		case cur.Status == model.StatusDone && announced[pushKey{pane, EventDone}]:
			msg := doneMessage(cur)
			if h := doneHeld[pane]; h.StateChangeSeq == cur.StateChangeSeq && h.Body != "" {
				msg.Body = h.Body
			}
			due = append(due, msg)
		}
	}
	return due
}

// digestMessage covers due, which holds one message per agent. A digest only
// goes out when more than 3 pushes would in a window, and at most one of them
// is already sent, so len(due) >= 3: the title is always plural.
func digestMessage(due []Message) Message {
	anyBlocked := false
	allSubsession := len(due) > 0
	seen := make(map[string]bool)
	var labels []string
	for _, m := range due {
		if m.Event == EventBlocked {
			anyBlocked = true
		}
		if !m.IsSubsession {
			allSubsession = false
		}
		if m.Label != "" && !seen[m.Label] {
			seen[m.Label] = true
			labels = append(labels, m.Label)
		}
	}

	title := fmt.Sprintf("%d agents finished", len(due))
	if anyBlocked {
		title = fmt.Sprintf("%d agents need you", len(due))
	}
	return Message{
		Event:        EventDigest,
		Title:        title,
		Body:         TruncateRunes(strings.Join(labels, ", "), 240),
		AnyBlocked:   anyBlocked,
		IsSubsession: allSubsession,
	}
}

// hostTitleSeparator follows the host's name in a title: "Mac · my-app finished".
const hostTitleSeparator = " · "

// withHostLocked names m's host: HostName always, and the title's prefix when
// the relay knows more than one host. A digest (several agents, maybe of
// several hosts) and resolved (no title) are left alone.
func (d *Dispatcher) withHostLocked(m Message) Message {
	if m.Host == "" || (m.Event != EventBlocked && m.Event != EventDone) {
		return m
	}
	name, hosts := m.Host, 1
	if d.HostName != nil {
		name, hosts = d.HostName(m.Host)
	}
	m.HostName = name
	if hosts > 1 {
		m.Title = name + hostTitleSeparator + m.Title
	}
	return m
}

// dispatchLocked delivers m to all registered senders in separate goroutines with retry.
func (d *Dispatcher) dispatchLocked(m Message) {
	m = d.withHostLocked(m)
	for _, s := range d.Senders {
		if m.Event == EventResolved && !sendsResolved(s) {
			continue
		}
		d.wg.Add(1)
		go func(sender Sender, logger *slog.Logger) {
			defer d.wg.Done()

			ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
			defer cancel()

			if err := sender.Send(ctx, m); err != nil {
				var noRetry noRetryError
				if errors.As(err, &noRetry) {
					logger.Error("push send failed",
						"sender", sender.Name(),
						"event", m.Event,
						"host", m.Host,
						"pane", m.PaneID,
						"err", err,
					)
					return
				}

				logger.Warn("push send failed, retrying once",
					"sender", sender.Name(),
					"event", m.Event,
					"host", m.Host,
					"pane", m.PaneID,
					"err", err,
				)

				retryCtx, retryCancel := context.WithTimeout(context.Background(), 10*time.Second)
				defer retryCancel()

				if retryErr := sender.Send(retryCtx, m); retryErr != nil {
					logger.Error("push retry failed",
						"sender", sender.Name(),
						"event", m.Event,
						"host", m.Host,
						"pane", m.PaneID,
						"err", retryErr,
					)
				}
			}
		}(s, d.Logger)
	}
}

// Wait blocks until all currently active push goroutines finish (useful for tests).
func (d *Dispatcher) Wait() {
	d.wg.Wait()
}
