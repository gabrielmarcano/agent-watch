package agents

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

type claudeAdapter struct {
	*genericAdapter
	cfg Config
	// tailWindows are the transcript tail sizes LastTurn reads, smallest
	// first: a turn with many tool calls can put the user's message
	// megabytes before the end of the file.
	tailWindows []int64
	turnEnds    turnEndCache
	// taskWindow is the transcript tail BackgroundTasks reads (§3.4).
	taskWindow int64
	tasks      taskCache
	paths      sessionPathCache
	titles     titleCache
	// now is the clock monitor deadlines are checked against; nil: time.Now.
	now func() time.Time
}

func newClaudeAdapter(cfg Config) *claudeAdapter {
	return &claudeAdapter{
		genericAdapter: newGenericAdapter(),
		cfg:            cfg,
		tailWindows:    []int64{256 << 10, 1 << 20, 4 << 20},
		taskWindow:     backgroundTaskWindow,
	}
}

func (c *claudeAdapter) Name() string {
	return "claude"
}

func (c *claudeAdapter) PromptWhileWorking() bool {
	return true
}

func (c *claudeAdapter) ParsePrompt(screen string) (Prompt, bool) {
	lines := screenLines(screen)
	keysFor := digitKeys

	m, ok := findMenu(screen)
	multiSelect := false
	totalRows := 0
	cursorRow := 0
	cursorOnRegular := true
	var selectedFlags []bool

	if !ok {
		m, ok = findArrowMenu(lines, "❯", func(lower string) bool {
			return strings.Contains(lower, "enter to confirm") || strings.Contains(lower, "enter to select")
		})
		if !ok {
			return Prompt{}, false
		}
		keysFor = arrowKeys
	} else {
		// Check whether this is a Claude MultiSelect checkbox block
		// ("1. [ ] Foo", "2. [✓] Bar") with an optional Next/Submit button row.
		checkboxCount := 0
		flags := make([]bool, len(m.Options))
		cleanLabels := make([]string, len(m.Options))
		for i, opt := range m.Options {
			lbl, checked, isBox := stripCheckboxPrefix(opt.Label)
			if isBox {
				checkboxCount++
				flags[i] = checked
				cleanLabels[i] = lbl
			} else {
				cleanLabels[i] = opt.Label
			}
			if opt.Cursor {
				cursorRow = i
			}
		}
		if checkboxCount >= 2 {
			multiSelect = true
			totalRows = len(m.Options)
			selectedFlags = flags
			for i := range m.Options {
				m.Options[i].Label = cleanLabels[i]
			}
			// In Claude Code v2.1.353+, "Next"/"Submit" sits at the same column
			// as the last option's label, so findMenu folds it into the last
			// option's Description and includes it in m.EndLine. Strip it back
			// out and detect if it had focus; otherwise probe below m.EndLine
			// for the older shallower-indent Next/Submit row.
			if m.EndLine >= 0 && m.EndLine < len(lines) {
				if isSubmit, focused := parseClaudeSubmitLine(lines[m.EndLine]); isSubmit {
					lastOpt := &m.Options[len(m.Options)-1]
					lastOpt.Description = trimTrailingSubmitWord(lastOpt.Description)
					if focused {
						cursorRow = totalRows
					}
				} else if submitLine, focused := findClaudeSubmitRow(lines, m.EndLine); submitLine > m.EndLine {
					m.EndLine = submitLine
					if focused {
						cursorRow = totalRows
					}
				}
			}
			cursorOnRegular = cursorRow >= 0 && cursorRow < len(m.Options) && !isClaudeFreeTextOption(m.Options[cursorRow].Label)
		} else {
			// Single-select previously answered option (when stepping back in
			// Claude AskUserQuestion) carries a trailing " ✔" / " ✓" checkmark.
			flags := make([]bool, len(m.Options))
			anyChecked := false
			for i := range m.Options {
				if clean, checked := stripTrailingCheckmark(m.Options[i].Label); checked {
					m.Options[i].Label = clean
					flags[i] = true
					anyChecked = true
				}
				if m.Options[i].Cursor {
					cursorRow = i
				}
			}
			if anyChecked {
				selectedFlags = flags
			}
			cursorOnRegular = cursorRow >= 0 && cursorRow < len(m.Options) && !isClaudeFreeTextOption(m.Options[cursorRow].Label)
		}

		// Claude hides its input box ("❯" between two rules) while a dialog is
		// open. A numbered list with the input box below it is part of an answer.
		if !dialogAtBottom(lines, m, "❯") {
			return Prompt{}, false
		}
	}

	isSubmitReview := isClaudeSubmitReviewMenu(m.Options)

	// Find the top border of the Claude prompt box above m.StartLine (solid line, not dashed diff border)
	topSep := -1
	for j := m.StartLine - 1; j >= 0; j-- {
		if isBoxOrSepLine(lines[j]) && !strings.Contains(lines[j], "╌") {
			topSep = j
			break
		}
	}

	var title string
	var step string
	var steps []model.AgentStep
	var singleAskHeader string
	hasAskHeader := false
	var detailLines []string

	if topSep >= 0 && topSep+1 < m.StartLine {
		// Line right after top divider is either the AskUserQuestion tab bar /
		// single-question header, or the prompt title.
		lineIdx := topSep + 1
		for lineIdx < m.StartLine && strings.TrimSpace(lines[lineIdx]) == "" {
			lineIdx++
		}

		if lineIdx < m.StartLine {
			headerLine := cleanBoxChars(lines[lineIdx])
			if parsedSteps, parsedStep, ok := parseClaudeQuestionTabBar(headerLine, isSubmitReview); ok {
				hasAskHeader = true
				steps = parsedSteps
				step = parsedStep
				for lineIdx++; lineIdx < m.StartLine && strings.TrimSpace(lines[lineIdx]) == ""; lineIdx++ {
				}
			} else if hdr, ok := parseClaudeSingleAskHeader(headerLine); ok {
				hasAskHeader = true
				singleAskHeader = hdr
				for lineIdx++; lineIdx < m.StartLine && strings.TrimSpace(lines[lineIdx]) == ""; lineIdx++ {
				}
			}
		}

		if isSubmitReview && hasAskHeader {
			// On the Submit review screen, every line below the header is a
			// "Question: Answer" summary line; give the prompt a clean title
			// and keep all summary lines intact in Detail.
			if singleAskHeader != "" {
				title = "Review · " + singleAskHeader
			} else {
				title = "Review answers"
			}
			for k := lineIdx; k < m.StartLine; k++ {
				cleaned := cleanBoxChars(strings.TrimRight(lines[k], " \t"))
				if cleaned == "" || isBoxOrSepLine(lines[k]) {
					continue
				}
				detailLines = append(detailLines, cleaned)
			}
		} else if lineIdx < m.StartLine {
			rawTitle := cleanBoxChars(lines[lineIdx])
			// Strip Claude question indicator markers (e.g. ☐ or [ ])
			rawTitle = strings.TrimPrefix(rawTitle, "☐")
			rawTitle = strings.TrimPrefix(rawTitle, "[ ]")
			titleParts := []string{strings.TrimSpace(rawTitle)}
			nextIdx := lineIdx + 1

			// A long AskUserQuestion wraps across contiguous non-empty lines
			// directly under the Ask header; fold those wrapped lines into Title.
			if hasAskHeader {
				for nextIdx < m.StartLine {
					cleaned := cleanBoxChars(strings.TrimRight(lines[nextIdx], " \t"))
					if cleaned == "" || isBoxOrSepLine(lines[nextIdx]) {
						break
					}
					titleParts = append(titleParts, cleaned)
					nextIdx++
				}
			}
			title = strings.TrimSpace(strings.Join(titleParts, " "))

			inDiff := false
			for k := nextIdx; k < m.StartLine; k++ {
				curr := strings.TrimRight(lines[k], " \t")
				cleaned := cleanBoxChars(curr)

				// Toggle diff block
				if strings.Contains(curr, "╌╌") {
					inDiff = !inDiff
					continue
				}
				if inDiff {
					continue
				}

				// Skip empty lines, Claude UI tips, and confirmation questions
				if cleaned == "" || isBoxOrSepLine(curr) {
					continue
				}
				if strings.HasPrefix(cleaned, "Tip:") {
					continue
				}
				if strings.HasPrefix(cleaned, "Do you want to ") {
					continue
				}

				detailLines = append(detailLines, cleaned)
			}
		}
	}

	if title != "" {
		m.Title = title
		m.Detail = strings.Join(detailLines, "\n") // buildPrompt caps it on a rune boundary
	}

	built := buildPrompt(m, keysFor)
	if len(selectedFlags) > 0 {
		for i := range built.Public.Options {
			if i < len(selectedFlags) {
				built.Public.Options[i].Selected = selectedFlags[i]
			}
		}
	}

	// "Type something." / "Type something else" (AskUserQuestion) opens a text
	// field that key presses cannot fill.
	p := withoutOptions(built, func(o model.PromptOption) bool {
		return isClaudeFreeTextOption(o.Label)
	})
	if step != "" {
		p.Public.Step = step
	}
	if len(steps) > 0 {
		p.Public.Steps = steps
	}
	if claudeCanGoBack(lines, m.EndLine, steps, isSubmitReview) {
		p.Public.CanGoBack = true
		p.BackKeys = claudeBackKeys(cursorRow, cursorOnRegular)
	}
	if multiSelect {
		p.Public.MultiSelect = true
		p.Public.Kind = model.PromptQuestion
		p.Public.Fingerprint = model.Fingerprint(p.Public.Kind, p.Public.Title, p.Public.Detail, optionTexts(p.Public.Options))

		optsCopy := append([]model.PromptOption(nil), p.Public.Options...)
		keysCopy := make(map[string][]string, len(p.Keys))
		for k, v := range p.Keys {
			keysCopy[k] = append([]string(nil), v...)
		}
		rows := totalRows
		curRow := cursorRow
		onReg := cursorOnRegular
		p.MultiSelectKeys = func(selectedIDs []string) ([]string, error) {
			return claudeMultiSelectKeys(optsCopy, keysCopy, rows, curRow, onReg, selectedIDs)
		}
	}
	return p, true
}

// claudeMultiSelectKeys computes the atomic key sequence for Claude Code's
// MultiSelect component (verified live on Claude Code v2.1.353):
//  1. If any checkboxes need toggling and focus is currently off a regular
//     checkbox row (e.g. on "Type something else" or "Next"/"Submit"), move Up
//     to row 0 first (digit toggles are ignored on Next/Submit and typed as
//     text on "Type something else").
//  2. Toggle every option whose desired selection differs from its current
//     [ ]/[✓] state via its digit key (digits toggle in place without moving
//     focus).
//  3. Press Down (totalRows - cur) times so focus lands on the Next/Submit row.
//  4. Press Enter to confirm Next/Submit.
func claudeMultiSelectKeys(opts []model.PromptOption, keyMap map[string][]string, totalRows, cursorRow int, cursorOnRegular bool, selectedIDs []string) ([]string, error) {
	desired := make(map[string]bool, len(selectedIDs))
	valid := make(map[string]bool, len(opts))
	for _, o := range opts {
		valid[o.ID] = true
	}
	for _, id := range selectedIDs {
		if !valid[id] {
			return nil, fmt.Errorf("option %q not found in current prompt", id)
		}
		desired[id] = true
	}

	var toggles []string
	for _, o := range opts {
		if desired[o.ID] != o.Selected {
			toggles = append(toggles, keyMap[o.ID]...)
		}
	}

	var keys []string
	cur := cursorRow
	if len(toggles) > 0 {
		if !cursorOnRegular && cur > 0 {
			for i := 0; i < cur; i++ {
				keys = append(keys, "Up")
			}
			cur = 0
		}
		keys = append(keys, toggles...)
	}
	downs := totalRows - cur
	for i := 0; i < downs; i++ {
		keys = append(keys, "Down")
	}
	keys = append(keys, "Enter")
	return keys, nil
}

// claudeBackKeys computes the key sequence to step back in Claude Code's
// AskUserQuestion wizard: if focus is on "Type something else" or Next/Submit
// (where Left does not switch tabs), move Up to row 0 first, then press Left.
func claudeBackKeys(cursorRow int, cursorOnRegular bool) []string {
	var keys []string
	if !cursorOnRegular && cursorRow > 0 {
		for i := 0; i < cursorRow; i++ {
			keys = append(keys, "Up")
		}
	}
	keys = append(keys, "Left")
	return keys
}

// isClaudeFreeTextOption reports whether label is Claude's free-text write-in
// option ("Type something." or "Type something else").
func isClaudeFreeTextOption(label string) bool {
	l := strings.ToLower(strings.TrimSpace(label))
	return l == "type something." || l == "type something else" || l == "type something"
}

// stripCheckboxPrefix strips a Claude multi-select checkbox prefix from label
// and reports whether it was checked and whether a checkbox prefix was present.
func stripCheckboxPrefix(label string) (clean string, checked, ok bool) {
	for _, p := range []struct {
		prefix  string
		checked bool
	}{
		{"[✓] ", true},
		{"[✔] ", true},
		{"[x] ", true},
		{"[X] ", true},
		{"[ ] ", false},
		{"☑ ", true},
		{"☐ ", false},
	} {
		if strings.HasPrefix(label, p.prefix) {
			return strings.TrimSpace(strings.TrimPrefix(label, p.prefix)), p.checked, true
		}
	}
	return label, false, false
}

// stripTrailingCheckmark strips Claude's answered-choice marker (" ✔" or " ✓")
// from a single-select option label (shown when stepping back to a prior tab).
func stripTrailingCheckmark(label string) (string, bool) {
	for _, suffix := range []string{" ✔", " ✓"} {
		if strings.HasSuffix(label, suffix) {
			return strings.TrimSpace(strings.TrimSuffix(label, suffix)), true
		}
	}
	return label, false
}

// parseClaudeSubmitLine reports whether line is Claude's multi-select "Next" or
// "Submit" button row, and whether it carries the ❯ focus marker.
func parseClaudeSubmitLine(line string) (isSubmit, focused bool) {
	_, content := lineContent(line)
	if content == "" {
		return false, false
	}
	rest := content
	if strings.HasPrefix(rest, "❯") {
		focused = true
		rest = strings.TrimSpace(strings.TrimPrefix(rest, "❯"))
	}
	if rest == "Next" || rest == "Submit" {
		return true, focused
	}
	return false, false
}

// trimTrailingSubmitWord strips a swallowed "Next" or "Submit" button word from
// the end of a continuation description.
func trimTrailingSubmitWord(desc string) string {
	d := strings.TrimSpace(desc)
	for _, w := range []string{"Next", "Submit"} {
		if d == w {
			return ""
		}
		if strings.HasSuffix(d, " "+w) {
			return strings.TrimSpace(strings.TrimSuffix(d, " "+w))
		}
	}
	return desc
}

// findClaudeSubmitRow checks up to 2 lines immediately below endLine for
// Claude's multi-select "Next" / "Submit" button row (optionally preceded by ❯).
func findClaudeSubmitRow(lines []string, endLine int) (lineIdx int, focused bool) {
	for i := endLine + 1; i < len(lines) && i <= endLine+2; i++ {
		_, content := lineContent(lines[i])
		if content == "" {
			continue
		}
		if isSubmit, isFocused := parseClaudeSubmitLine(lines[i]); isSubmit {
			return i, isFocused
		}
		break
	}
	return endLine, false
}

// isClaudeSubmitReviewMenu reports whether the menu is Claude's AskUserQuestion
// Submit confirmation screen ("1. Submit answers", "2. Cancel").
func isClaudeSubmitReviewMenu(opts []menuOption) bool {
	return len(opts) == 2 &&
		strings.EqualFold(strings.TrimSpace(opts[0].Label), "Submit answers") &&
		strings.EqualFold(strings.TrimSpace(opts[1].Label), "Cancel")
}

// parseClaudeSingleAskHeader matches Claude Code v2.1.353's single-question
// header ("Ask · Alerts") and returns the topic label ("Alerts").
func parseClaudeSingleAskHeader(s string) (string, bool) {
	for _, prefix := range []string{"Ask · ", "Ask ·"} {
		if strings.HasPrefix(s, prefix) {
			hdr := strings.TrimSpace(strings.TrimPrefix(s, prefix))
			if hdr != "" {
				return hdr, true
			}
		}
	}
	return "", false
}

// splitMultiSpaces splits s on runs of 2 or more ASCII spaces, trimming each
// non-empty token. Single spaces inside tab labels ("Qué cubre", "41 antiguas")
// are preserved.
func splitMultiSpaces(s string) []string {
	var parts []string
	var cur strings.Builder
	spaces := 0
	flush := func() {
		if t := strings.TrimSpace(cur.String()); t != "" {
			parts = append(parts, t)
		}
		cur.Reset()
	}
	for _, r := range s {
		if r == ' ' || r == '\t' {
			spaces++
			continue
		}
		if spaces >= 2 {
			flush()
		} else if spaces == 1 && cur.Len() > 0 {
			cur.WriteByte(' ')
		}
		spaces = 0
		cur.WriteRune(r)
	}
	flush()
	return parts
}

// parseClaudeQuestionTabBar parses both Claude Code's v2.1.301 tab bar
// ("←  ☒ Stack  ☐ Features  ☐ Deploy  ✔ Submit  →") and its v2.1.353+ tab bar
// ("Ask  Stack ✔   Features   Deploy   Submit") into ordered wizard steps and
// a concise step string ("2 of 3", "Review").
func parseClaudeQuestionTabBar(s string, isSubmitReview bool) ([]model.AgentStep, string, bool) {
	type rawTab struct {
		title    string
		answered bool
		isSubmit bool
	}
	var tabs []rawTab

	switch {
	case strings.HasPrefix(s, "←") && (strings.Contains(s, "☒") || strings.Contains(s, "☐")):
		trimmed := strings.TrimSpace(strings.TrimSuffix(strings.TrimPrefix(s, "←"), "→"))
		for _, tok := range splitMultiSpaces(trimmed) {
			switch {
			case strings.HasPrefix(tok, "☒"):
				tabs = append(tabs, rawTab{title: strings.TrimSpace(strings.TrimPrefix(tok, "☒")), answered: true})
			case strings.HasPrefix(tok, "☐"):
				tabs = append(tabs, rawTab{title: strings.TrimSpace(strings.TrimPrefix(tok, "☐")), answered: false})
			case strings.HasPrefix(tok, "✔"), strings.HasPrefix(tok, "✓"):
				lbl := strings.TrimSpace(strings.TrimPrefix(strings.TrimPrefix(tok, "✔"), "✓"))
				tabs = append(tabs, rawTab{title: lbl, isSubmit: strings.EqualFold(lbl, "Submit")})
			default:
				tabs = append(tabs, rawTab{title: tok, isSubmit: strings.EqualFold(tok, "Submit")})
			}
		}

	case strings.HasPrefix(s, "Ask  "):
		tokens := splitMultiSpaces(s)
		if len(tokens) < 3 || tokens[0] != "Ask" {
			return nil, "", false
		}
		for _, tok := range tokens[1:] {
			if strings.EqualFold(tok, "Submit") {
				tabs = append(tabs, rawTab{title: "Submit", isSubmit: true})
				continue
			}
			clean, checked := stripTrailingCheckmark(tok)
			if clean != "" {
				tabs = append(tabs, rawTab{title: clean, answered: checked})
			}
		}

	default:
		return nil, "", false
	}

	questionCount := 0
	for _, t := range tabs {
		if !t.isSubmit {
			questionCount++
		}
	}
	if questionCount < 2 {
		return nil, "", false
	}

	firstUnanswered := -1
	for i, t := range tabs {
		if !t.isSubmit && !t.answered {
			firstUnanswered = i
			break
		}
	}

	steps := make([]model.AgentStep, 0, len(tabs))
	for i, t := range tabs {
		status := model.StepPending
		switch {
		case t.isSubmit:
			if isSubmitReview {
				status = model.StepInProgress
			}
		case isSubmitReview:
			if t.answered {
				status = model.StepDone
			}
		case t.answered:
			status = model.StepDone
		case i == firstUnanswered:
			status = model.StepInProgress
		}
		steps = append(steps, model.AgentStep{Title: t.title, Status: status})
	}

	var step string
	switch {
	case isSubmitReview:
		step = "Review"
	case firstUnanswered >= 0:
		// Question index among non-submit tabs (1-based).
		qIdx := 0
		for i := 0; i <= firstUnanswered; i++ {
			if !tabs[i].isSubmit {
				qIdx++
			}
		}
		step = fmt.Sprintf("%d of %d", qIdx, questionCount)
	}
	return steps, step, true
}

// claudeCanGoBack reports whether the current Claude AskUserQuestion dialog
// supports stepping back with Left (on the Submit review screen, on any single
// question confirmation showing "← to go back", or on a multi-step wizard
// once at least one question tab has been answered).
func claudeCanGoBack(lines []string, endLine int, steps []model.AgentStep, isSubmitReview bool) bool {
	hasSwitchHint := false
	for i := endLine + 1; i < len(lines); i++ {
		_, content := lineContent(lines[i])
		if content == "" {
			continue
		}
		lower := strings.ToLower(content)
		if strings.Contains(lower, "← to go back") {
			return true
		}
		if strings.Contains(lower, "←/→ to switch") || strings.Contains(lower, "tab/arrow keys to navigate") {
			hasSwitchHint = true
		}
	}
	if !hasSwitchHint && len(steps) == 0 {
		return false
	}
	if isSubmitReview {
		return true
	}
	for _, s := range steps {
		if s.Status == model.StepDone {
			return true
		}
	}
	return false
}

// The glyphs Claude animates in its status line ("✻ Booping…", "✢ Cooking…").
const claudeSpinnerGlyphs = "✻✳✶✢✽·*"

func (c *claudeAdapter) ScreenTurn(screen string) *model.HistoryItem {
	if !c.ConversationScreen(screen) {
		return nil
	}
	lines := screenBody(screen)
	if query, reply, ok := c.SplitScreenTurn(lines); ok {
		if reply = dedent(reply); len(reply) > 0 {
			return screenItem(query, reply)
		}
		return nil
	}
	return screenItem("", lines)
}

// SplitScreenTurn implements ScreenTurnReader: Claude echoes the user's
// message as "❯ text" (wrapped lines indented by 2), marks its reply with "⏺"
// and closes the turn with a status line such as "✻ Worked for 1s · done
// 10:25 AM". Only that closing line makes a turn complete: the last echo with
// only live progress under it is the pane's running turn, or a queued
// message, and yields no reply. The reply is what lies between the echo and
// the closing line; what follows the closing line — a recap, an update
// notice, the titled rule over the input box — is not part of it. With no
// echo on the screen, the reply alone is kept, without the chrome over the
// box.
func (c *claudeAdapter) SplitScreenTurn(lines []string) (string, []string, bool) {
	query, rest, ok := echoedMessage(lines, "❯ ")
	if !ok {
		if body := trimClaudeChrome(lines); len(body) > 0 {
			reply := make([]string, len(body))
			for i, l := range body {
				reply[i] = strings.Replace(l, "⏺ ", "  ", 1)
			}
			return "", reply, true
		}
		return "", nil, true
	}
	end := -1
	for i, l := range rest {
		if claudeTurnEndLine(l) {
			end = i
		}
	}
	if end < 0 {
		return "", nil, true
	}
	var reply []string
	for _, l := range rest[:end] {
		if claudeStatusLine(l) {
			continue
		}
		reply = append(reply, strings.Replace(l, "⏺ ", "  ", 1))
	}
	return query, reply, true
}

// claudeTurnEndLine reports the line that closes a turn: "✻ Cogitated for
// 14s · done 2:26 AM · 1 shell still running". The "· done " marker keeps any
// other "✻ …" line from closing one.
func claudeTurnEndLine(s string) bool {
	t := strings.TrimSpace(s)
	return strings.HasPrefix(t, "✻ ") && strings.Contains(t, "· done ")
}

// claudeStatusLine reports a Claude status or live-progress line above its
// input box: "✻ Waiting for 1 background agent to finish", "✢ Cooking… (10s ·
// ↓ 121 tokens)", the turn's closing "✻ Worked for 34s · done 3:41 AM". A
// reply never starts with one of the spinner glyphs and a space; "· " and "* "
// only count with the "…" of a live status.
func claudeStatusLine(s string) bool {
	rs := []rune(strings.TrimSpace(s))
	if len(rs) < 3 || rs[1] != ' ' || !strings.ContainsRune(claudeSpinnerGlyphs, rs[0]) {
		return false
	}
	if rs[0] == '·' || rs[0] == '*' {
		return strings.ContainsRune(string(rs[2:]), '…')
	}
	return true
}

// claudeTitledRule reports the rule Claude draws over its input box with the
// conversation's title inside: "──── rename-note-to-notes ────".
func claudeTitledRule(s string) bool {
	rs := []rune(strings.TrimSpace(s))
	i := 0
	for i < len(rs) && claudeRuleRune(rs[i]) {
		i++
	}
	if i < 3 {
		return false
	}
	for i < len(rs) && rs[i] == ' ' {
		i++
	}
	title := i
	for i < len(rs) && !claudeRuleRune(rs[i]) {
		i++
	}
	if strings.TrimSpace(string(rs[title:i])) == "" {
		return false
	}
	tail := 0
	for i < len(rs) && claudeRuleRune(rs[i]) {
		i++
		tail++
	}
	for i < len(rs) && rs[i] == ' ' {
		i++
	}
	return tail >= 3 && i == len(rs)
}

func claudeRuleRune(r rune) bool {
	return strings.ContainsRune("─━═╌┄┈", r)
}

// claudeTipLine reports the tip Claude shows under its live status:
// "⎿  Tip: Use /feedback to help us improve!".
func claudeTipLine(t string) bool {
	if !strings.HasPrefix(t, "⎿") {
		return false
	}
	return strings.HasPrefix(strings.TrimSpace(strings.TrimPrefix(t, "⎿")), "Tip:")
}

// trimClaudeChrome drops the chrome Claude leaves over its input box from the
// end of lines: live progress, the closing status line, a recap, an update
// notice, the titled rule. What is left ends at the reply's last line.
func trimClaudeChrome(lines []string) []string {
	for len(lines) > 0 {
		t := strings.TrimSpace(lines[len(lines)-1])
		switch {
		case t == "",
			claudeStatusLine(t),
			claudeTitledRule(t),
			claudeTipLine(t),
			strings.HasPrefix(t, "※ recap:"),
			strings.Contains(t, "(disable recaps in /config)"),
			strings.Contains(t, "Update available"),
			strings.Contains(t, "currentVersion:"),
			t == "Press up to edit queued messages",
			strings.HasPrefix(t, "ctrl+") && strings.HasSuffix(t, "to send now"):
			lines = lines[:len(lines)-1]
		default:
			return lines
		}
	}
	return lines
}

type claudeLine struct {
	Type             string          `json:"type"`
	UUID             string          `json:"uuid"`
	SessionID        string          `json:"sessionId"`
	IsSidechain      bool            `json:"isSidechain"`
	IsMeta           bool            `json:"isMeta"`
	IsCompactSummary bool            `json:"isCompactSummary"`
	IsAPIError       bool            `json:"isApiErrorMessage"`
	Subtype          string          `json:"subtype"`
	Timestamp        string          `json:"timestamp"`
	Message          json.RawMessage `json:"message"`
}

type claudeMessage struct {
	Role    string          `json:"role"`
	Content json.RawMessage `json:"content"`
}

type claudeContentBlock struct {
	Type      string `json:"type"`
	Text      string `json:"text"`
	ID        string `json:"id"`          // tool_use
	Name      string `json:"name"`        // tool_use
	ToolUseID string `json:"tool_use_id"` // tool_result
}

// LastTurn reads the transcript of the conversation the pane shows
// (sessionPath), growing the tail read through tailWindows until the user's
// last message is in it. If even the largest window does not reach it, the
// item holds the final answer without its query. A turn that ends in a tool
// call still waiting for its result (a question, or a permission herdr did
// not report as blocked) has no reply yet: ErrNoReply. So does a turn whose
// answer is not in the transcript yet (it still runs, or it ended with no
// text): a screen capture would only show its live progress.
func (c *claudeAdapter) LastTurn(ctx context.Context, ref SessionRef) (*model.HistoryItem, error) {
	path, err := c.sessionPath(ctx, ref)
	if err != nil {
		return nil, err
	}
	fi, err := os.Stat(path)
	if err != nil {
		return nil, ErrNoTranscript
	}
	return c.lastTurnWithPath(ctx, path, fi.Size())
}

func (c *claudeAdapter) lastTurnWithPath(ctx context.Context, path string, size int64) (*model.HistoryItem, error) {
	for i, window := range c.tailWindows {
		content, err := TailFile(path, window)
		if err != nil {
			return nil, ErrNoTranscript
		}
		turn, err := claudeLastTurn(ctx, content)
		if err != nil {
			return nil, err
		}
		if !turn.found && size > window && i < len(c.tailWindows)-1 {
			continue
		}
		if turn.response == "" {
			if !turn.found {
				// Nothing in the file reads as a turn: not a transcript to
				// publish from.
				return nil, ErrNoTranscript
			}
			if turn.pendingTool != "" {
				return nil, fmt.Errorf("%w: the turn waits on its %s call", ErrNoReply, turn.pendingTool)
			}
			// The answer is not in the transcript yet: the turn still
			// runs, or it ended with no text to publish.
			return nil, fmt.Errorf("%w: the last turn has no answer yet", ErrNoReply)
		}
		q, sender := NormalizeQuery(turn.query, ClaudeQueryTagRules)
		if q != "" && sender == nil {
			sender = turn.querySender
		}
		return &model.HistoryItem{
			Query:        q,
			QuerySender:  sender,
			Response:     model.TruncateUTF8(turn.response, model.MaxResponseBytes),
			ResponseKind: turn.responseKind,
			Source:       "transcript",
			AskedAt:      turn.askedAt,
			CompletedAt:  turn.completedAt,
		}, nil
	}
	return nil, ErrNoTranscript
}

// RecentTurns implements HistoryReader: up to max finished turns of the
// conversation the pane shows, newest first, from the largest tail window.
// Only turns closed by a turn_duration record count (an interrupted turn has
// none); the live capture publishes the last one as it ends.
func (c *claudeAdapter) RecentTurns(ctx context.Context, ref SessionRef, max int) ([]model.HistoryItem, error) {
	if max <= 0 || !c.ShowsConversation(ref.Title) {
		return nil, ErrNoTranscript
	}
	path, err := c.sessionPath(ctx, ref)
	if err != nil {
		return nil, err
	}
	content, err := TailFile(path, c.tailWindows[len(c.tailWindows)-1])
	if err != nil {
		return nil, ErrNoTranscript
	}
	entries, err := parseClaudeEntries(ctx, content)
	if err != nil {
		return nil, err
	}

	var ends []int
	for i, e := range entries {
		if e.turnEnd {
			ends = append(ends, i)
		}
	}
	if len(ends) == 0 {
		return nil, ErrNoTranscript
	}
	if len(ends) > max {
		ends = ends[len(ends)-max:]
	}

	items := make([]model.HistoryItem, 0, len(ends))
	for i := len(ends) - 1; i >= 0; i-- { // newest first
		start := 0
		if i > 0 {
			start = ends[i-1] + 1
		}
		userIdx := -1
		for j := ends[i] - 1; j >= start; j-- {
			if entries[j].isUser {
				userIdx = j
				break
			}
		}
		if userIdx < 0 {
			continue
		}
		turn := claudeTurnIn(entries, userIdx, ends[i]+1)
		q, sender := NormalizeQuery(turn.query, ClaudeQueryTagRules)
		if q == "" || strings.TrimSpace(turn.response) == "" {
			continue
		}
		if sender == nil {
			sender = turn.querySender
		}
		items = append(items, model.HistoryItem{
			Query:        q,
			QuerySender:  sender,
			Response:     model.TruncateUTF8(turn.response, model.MaxResponseBytes),
			ResponseKind: turn.responseKind,
			Source:       "transcript",
			AskedAt:      turn.askedAt,
			CompletedAt:  turn.completedAt,
		})
	}
	if len(items) == 0 {
		return nil, ErrNoTranscript
	}
	return items, nil
}

// isCommandWrapper reports whether a user line's trimmed text is Claude
// Code's wrapper around a slash command, a local command's output, `!` shell
// input or output, or a system reminder: never a message of the user.
func isCommandWrapper(t string) bool {
	return strings.HasPrefix(t, "<command-") ||
		strings.HasPrefix(t, "<local-command-") ||
		strings.HasPrefix(t, "<bash-") ||
		strings.HasPrefix(t, "<system-reminder>") ||
		strings.HasPrefix(t, "[Request interrupted by user")
}

// isCompactSummaryText reports whether a user line's trimmed text is a
// synthetic compaction summary injected by Claude Code when continuing a
// compacted conversation, not a message typed by the user.
func isCompactSummaryText(t string) bool {
	return strings.HasPrefix(t, "<artifact-content-authored-by-others/>") ||
		strings.HasPrefix(t, "This session is being continued from a previous conversation")
}

// taskNotificationTag opens Claude Code's report of a background task (a
// shell, a monitor or an agent) that finished or sent an event.
const taskNotificationTag = "<task-notification>"

// taskNotificationSummary returns the <summary> texts of the task
// notifications in t, one per line, and whether t holds any notification.
// A notification without a summary adds nothing.
func taskNotificationSummary(t string) (string, bool) {
	if !strings.Contains(t, taskNotificationTag) {
		return "", false
	}
	var summaries []string
	for _, block := range strings.Split(t, taskNotificationTag)[1:] {
		block, _, _ = strings.Cut(block, "</task-notification>")
		_, rest, ok := strings.Cut(block, "<summary>")
		if !ok {
			continue
		}
		summary, _, _ := strings.Cut(rest, "</summary>")
		if summary = strings.TrimSpace(summary); summary != "" {
			summaries = append(summaries, summary)
		}
	}
	return strings.Join(summaries, "\n"), true
}

// claudeEntry is one main-chain line of a transcript that history reads.
type claudeEntry struct {
	isUser      bool
	isAssist    bool
	isError     bool // Claude's isApiErrorMessage: true (API/network/auth error)
	queryText   string
	querySender *model.QuerySender // non-nil for Claude-generated notifications (not typed by the user)
	blocks      []claudeContentBlock
	results     []string // the tool_use ids a tool_result line answers
	turnEnd     bool     // Claude's turn_duration record
	timestamp   string   // the line's RFC 3339 time, when it has one
}

// claudeTurn is one turn found in a transcript tail.
type claudeTurn struct {
	query, response string
	querySender     *model.QuerySender
	responseKind    string // "" (normal reply) | "error"
	askedAt         string // the query line's time
	completedAt     string // the turn's last recorded time
	// found is false when no message of the user is in the tail; the
	// response is then the text after the last tool call in all of it.
	found bool
	// pendingTool names the tool of the turn's last call when no
	// tool_result answered it and no text followed it; "" otherwise.
	pendingTool string
}

// parseClaudeEntries reads the main-chain user, assistant and turn-end lines
// of a transcript tail, in order.
func parseClaudeEntries(ctx context.Context, content string) ([]claudeEntry, error) {
	var entries []claudeEntry
	for len(content) > 0 {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
		line := content
		if i := strings.IndexByte(content, '\n'); i >= 0 {
			line, content = content[:i], content[i+1:]
		} else {
			content = ""
		}
		trimmed := strings.TrimSpace(line)
		if trimmed == "" {
			continue
		}
		// Skip progress, snapshot, attachment and metadata lines before
		// invoking encoding/json on megabyte payloads.
		if !strings.Contains(trimmed, `"user"`) &&
			!strings.Contains(trimmed, `"assistant"`) &&
			!strings.Contains(trimmed, `"turn_duration"`) {
			continue
		}

		var row claudeLine
		if err := json.Unmarshal([]byte(trimmed), &row); err != nil {
			continue
		}
		if row.IsSidechain {
			continue
		}
		if row.Type == "system" && row.Subtype == "turn_duration" {
			entries = append(entries, claudeEntry{turnEnd: true, timestamp: row.Timestamp})
			continue
		}
		if row.Type != "user" && row.Type != "assistant" {
			continue
		}

		var msg claudeMessage
		if err := json.Unmarshal(row.Message, &msg); err != nil {
			continue
		}

		if row.Type == "user" {
			// Extract query text
			var textContent string
			// Could be plain string
			var strContent string
			if err := json.Unmarshal(msg.Content, &strContent); err == nil {
				textContent = strContent
			} else {
				// Could be array of blocks
				var blocks []claudeContentBlock
				if err := json.Unmarshal(msg.Content, &blocks); err == nil {
					var textParts []string
					var results []string
					for _, b := range blocks {
						if b.Type == "tool_result" {
							results = append(results, b.ToolUseID)
						}
						if b.Type == "text" && b.Text != "" {
							textParts = append(textParts, b.Text)
						}
					}
					if len(results) > 0 {
						// Tool output, not a message of the user.
						entries = append(entries, claudeEntry{results: results, timestamp: row.Timestamp})
						continue
					}
					if len(textParts) > 0 {
						textContent = strings.Join(textParts, "\n")
					}
				}
			}

			// Filter out command wrappers and system reminders
			t := strings.TrimSpace(textContent)
			switch {
			case row.IsCompactSummary || isCompactSummaryText(t):
				// Synthetic compaction summary written by Claude Code: mark the
				// turn boundary with an empty query so neither the summary text
				// nor pre-compaction replies leak into the next turn.
				entries = append(entries, claudeEntry{
					isUser:    true,
					queryText: "",
					timestamp: row.Timestamp,
				})
			case row.IsMeta:
				// Written by Claude Code, not typed by the user. Right after a
				// turn ended (a background agent's notification) it starts a
				// turn whose query is the notification's summary, if any;
				// inside a turn (a skill's text) it is not a message at all.
				if t != "" && (len(entries) == 0 || entries[len(entries)-1].turnEnd) {
					summary, _ := taskNotificationSummary(t)
					var sender *model.QuerySender
					if summary != "" {
						sender = &model.QuerySender{Kind: "system", Label: "Claude"}
					}
					entries = append(entries, claudeEntry{
						isUser:      true,
						queryText:   summary,
						querySender: sender,
						timestamp:   row.Timestamp,
					})
				}
			case strings.HasPrefix(t, taskNotificationTag):
				// A background task's report, not the user's message: its
				// summary stands for the raw markup.
				summary, _ := taskNotificationSummary(t)
				var sender *model.QuerySender
				if summary != "" {
					sender = &model.QuerySender{Kind: "system", Label: "Claude"}
				}
				entries = append(entries, claudeEntry{
					isUser:      true,
					queryText:   summary,
					querySender: sender,
					timestamp:   row.Timestamp,
				})
			case t != "" && !isCommandWrapper(t):
				entries = append(entries, claudeEntry{
					isUser:    true,
					queryText: textContent,
					timestamp: row.Timestamp,
				})
			}
		} else {
			var blocks []claudeContentBlock
			if err := json.Unmarshal(msg.Content, &blocks); err == nil {
				entries = append(entries, claudeEntry{
					isAssist:  true,
					isError:   row.IsAPIError,
					blocks:    blocks,
					timestamp: row.Timestamp,
				})
			}
		}
	}
	return entries, nil
}

// claudeTurnIn walks forward from the user entry at lastUserIdx (-1: from the
// start) to end (exclusive) and collects the answer after the last tool call.
func claudeTurnIn(entries []claudeEntry, lastUserIdx, end int) claudeTurn {
	var turn claudeTurn
	if lastUserIdx >= 0 {
		turn.query, turn.found = entries[lastUserIdx].queryText, true
		turn.querySender = entries[lastUserIdx].querySender
		turn.askedAt = transcriptTime(entries[lastUserIdx].timestamp)
	}
	for i := end - 1; i > lastUserIdx && i >= 0; i-- {
		if ts := transcriptTime(entries[i].timestamp); ts != "" {
			turn.completedAt = ts
			break
		}
	}

	start := lastUserIdx + 1
	if lastUserIdx < 0 {
		start = 0
	}
	var responseBlocks []string
	isErrorReply := false
	pending := map[string]string{} // tool_use id -> tool name
	lastCall := ""                 // the last tool_use, while no text follows it
	for i := start; i < end; i++ {
		e := entries[i]
		for _, id := range e.results {
			delete(pending, id)
		}
		for _, b := range e.blocks {
			if b.Type == "tool_use" {
				responseBlocks = nil
				isErrorReply = false
				pending[b.ID] = b.Name
				lastCall = b.ID
			} else if b.Type == "text" && b.Text != "" {
				if e.isError != isErrorReply {
					responseBlocks = nil
					isErrorReply = e.isError
				}
				responseBlocks = append(responseBlocks, b.Text)
				lastCall = ""
			}
		}
	}
	if name, ok := pending[lastCall]; ok && lastCall != "" {
		turn.pendingTool = name
		if turn.pendingTool == "" {
			turn.pendingTool = "tool"
		}
	}
	turn.response = strings.TrimSpace(strings.Join(responseBlocks, "\n\n"))
	if turn.response != "" && isErrorReply {
		turn.responseKind = "error"
	}
	return turn
}

// claudeLastTurn finds, in a transcript tail, the user's last message and the
// answer after the last tool call that follows it.
func claudeLastTurn(ctx context.Context, content string) (claudeTurn, error) {
	entries, err := parseClaudeEntries(ctx, content)
	if err != nil {
		return claudeTurn{}, err
	}
	lastUserIdx := -1
	for i := len(entries) - 1; i >= 0; i-- {
		if entries[i].isUser {
			lastUserIdx = i
			break
		}
	}
	return claudeTurnIn(entries, lastUserIdx, len(entries)), nil
}

func (c *claudeAdapter) resolvePath(ref SessionRef) string {
	path := ""
	switch {
	case ref.Kind == "path" && ref.Value != "":
		path = ref.Value
	case ref.Kind == "id" && validSessionID(ref.Value):
		path = c.findSession(ref.Value, ref.CWD)
	}
	if path == "" {
		return ""
	}
	return c.followContinuation(path, ref.CWD)
}

// validSessionID refuses anything that could leave projects/ or act as a
// glob pattern: a session id is a UUID.
func validSessionID(id string) bool {
	return id != "" && id != ".." && !strings.ContainsAny(id, `/\*?[`)
}

// findSession returns the newest file of session id in the profiles.
func (c *claudeAdapter) findSession(id, cwd string) string {
	return findSessionIn(c.configDirs(), id, cwd)
}

// findSessionIn returns the newest file of session id in dirs, looking first
// in the project of cwd, then in any project (the session's cwd may have
// moved).
func findSessionIn(dirs []string, id, cwd string) string {
	slug := strings.ReplaceAll(strings.ReplaceAll(cwd, "/", "-"), ".", "-")
	var found []string
	for _, dir := range dirs {
		target := filepath.Join(dir, "projects", slug, id+".jsonl")
		if fi, err := os.Stat(target); err == nil && fi.Mode().IsRegular() {
			found = append(found, target)
		}
	}
	if len(found) == 0 {
		for _, dir := range dirs {
			matches, _ := filepath.Glob(filepath.Join(dir, "projects", "*", id+".jsonl"))
			found = append(found, matches...)
		}
	}
	return newestFile(found)
}

// maxContinuationHops bounds the walk through continued-in pointers.
const maxContinuationHops = 8

// followContinuation walks the `continued-in` pointers Claude Code writes as
// the last line of a session it continued in a new one: herdr keeps reporting
// the old session, but the conversation goes on in the file the chain ends
// at. A loop, an invalid id or a missing file ends the walk where it is.
func (c *claudeAdapter) followContinuation(path, cwd string) string {
	seen := map[string]bool{path: true}
	for hop := 0; hop < maxContinuationHops; hop++ {
		next := continuedIn(path)
		if !validSessionID(next) {
			break
		}
		nextPath := c.findSession(next, cwd)
		if nextPath == "" || seen[nextPath] {
			break
		}
		seen[nextPath] = true
		path = nextPath
	}
	return path
}

// continuedIn returns the session id of the last continued-in pointer in the
// tail of path, or "".
func continuedIn(path string) string {
	content, err := TailFile(path, 256<<10)
	if err != nil {
		return ""
	}
	end := len(content)
	for end > 0 {
		start := strings.LastIndexByte(content[:end], '\n') + 1
		l := strings.TrimSpace(content[start:end])
		end = start - 1
		if !strings.Contains(l, `"continued-in"`) {
			continue
		}
		var row struct {
			Type                 string `json:"type"`
			ContinuedInSessionID string `json:"continuedInSessionId"`
		}
		if json.Unmarshal([]byte(l), &row) == nil && row.Type == "continued-in" {
			return row.ContinuedInSessionID
		}
	}
	return ""
}

// configDirs returns the Claude profiles to search: the configured ones,
// then ~/.claude and every ~/.claude-* holding a projects dir (each
// CLAUDE_CONFIG_DIR the user made that way). It is read on every lookup, so
// a new profile works without restarting the bridge.
func (c *claudeAdapter) configDirs() []string {
	var dirs []string
	seen := map[string]bool{}
	add := func(d string) {
		if d = filepath.Clean(d); !seen[d] {
			seen[d] = true
			dirs = append(dirs, d)
		}
	}
	for _, d := range c.cfg.ClaudeConfigDirs {
		add(d)
	}
	if c.cfg.Home != "" {
		matches, _ := filepath.Glob(filepath.Join(c.cfg.Home, ".claude*"))
		for _, m := range matches {
			if fi, err := os.Stat(filepath.Join(m, "projects")); err == nil && fi.IsDir() {
				add(m)
			}
		}
	}
	return dirs
}

// newestFile returns the most recently modified of paths: a session copied
// into a backup profile must not shadow the live one.
func newestFile(paths []string) string {
	newest := ""
	var newestTime time.Time
	for _, p := range paths {
		fi, err := os.Stat(p)
		if err != nil || !fi.Mode().IsRegular() {
			continue
		}
		if newest == "" || fi.ModTime().After(newestTime) {
			newest, newestTime = p, fi.ModTime()
		}
	}
	return newest
}
