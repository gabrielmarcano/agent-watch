package agents

import (
	"strings"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

// TagAction defines how NormalizeQuery handles a matched XML-like tag block.
type TagAction int

const (
	// TagUnwrap replaces <tag ...>inner</tag> with its inner text.
	TagUnwrap TagAction = iota
	// TagStrip removes <tag ...>...</tag> completely.
	TagStrip
	// TagExtractPeer extracts a *model.QuerySender from <hc from="..."> and unwraps inner text.
	TagExtractPeer
)

// TagRule maps one tag name to its normalization action.
type TagRule struct {
	Name   string
	Action TagAction
}

// CommonQueryTagRules apply to every harness (herdr peer delivery tags).
var CommonQueryTagRules = []TagRule{
	{Name: "hc", Action: TagExtractPeer},
}

// ClaudeQueryTagRules apply to Claude Code user queries.
var ClaudeQueryTagRules = []TagRule{
	{Name: "pasted_content", Action: TagUnwrap},
	{Name: "system-reminder", Action: TagStrip},
	{Name: "local-command-caveat", Action: TagStrip},
	{Name: "hc", Action: TagExtractPeer},
}

// AgyQueryTagRules apply to Antigravity USER_INPUT steps.
var AgyQueryTagRules = []TagRule{
	{Name: "USER_REQUEST", Action: TagUnwrap},
	{Name: "ADDITIONAL_METADATA", Action: TagStrip},
	{Name: "USER_SETTINGS_CHANGE", Action: TagStrip},
	{Name: "hc", Action: TagExtractPeer},
}

// OpenCodeQueryTagRules apply to OpenCode user messages.
var OpenCodeQueryTagRules = CommonQueryTagRules

// ScreenQueryTagRules apply to screen-captured user echoes.
var ScreenQueryTagRules = []TagRule{
	{Name: "pasted_content", Action: TagUnwrap},
	{Name: "hc", Action: TagExtractPeer},
}

// NormalizeQuery applies a harness's declarative tag rules to a raw query string,
// returning the cleaned text and an optional QuerySender when a peer/system tag was found.
func NormalizeQuery(raw string, rules []TagRule) (string, *model.QuerySender) {
	text := raw
	var sender *model.QuerySender

	for pass := 0; pass < 4; pass++ {
		changed := false
		for _, rule := range rules {
			next, extracted, ok := applyTagRule(text, rule)
			if !ok {
				continue
			}
			text = next
			if extracted != nil && sender == nil {
				sender = extracted
			}
			changed = true
		}
		if !changed {
			break
		}
	}

	return strings.TrimSpace(text), sender
}

// applyTagRule applies a single TagRule across all occurrences in s.
// It matches <name> or <name attr="..."> with a matching </name> (or </name ...>
// as emitted by Claude's </pasted_content id="...">).
func applyTagRule(s string, rule TagRule) (string, *model.QuerySender, bool) {
	openPrefix := "<" + rule.Name
	closePrefix := "</" + rule.Name
	if !strings.Contains(s, openPrefix) {
		return s, nil, false
	}

	var b strings.Builder
	var sender *model.QuerySender
	changed := false
	pos := 0

	for pos < len(s) {
		rel := strings.Index(s[pos:], openPrefix)
		if rel < 0 {
			b.WriteString(s[pos:])
			break
		}
		start := pos + rel
		afterName := start + len(openPrefix)
		if afterName >= len(s) {
			b.WriteString(s[pos:])
			break
		}
		// Ensure exact tag name boundary ('>' or whitespace).
		ch := s[afterName]
		if ch != '>' && ch != ' ' && ch != '\t' && ch != '\n' && ch != '\r' {
			b.WriteString(s[pos:afterName])
			pos = afterName
			continue
		}

		openEndRel := strings.IndexByte(s[afterName:], '>')
		if openEndRel < 0 {
			b.WriteString(s[pos:])
			break
		}
		attrs := strings.TrimSpace(s[afterName : afterName+openEndRel])
		innerStart := afterName + openEndRel + 1

		closeStart, closeEnd, foundClose := findClosingTag(s, innerStart, closePrefix)
		if !foundClose {
			// Unterminated block: only unwrap if there is no later tag to preserve,
			// otherwise leave untouched except for USER_REQUEST compatibility.
			if rule.Action == TagUnwrap && rule.Name == "USER_REQUEST" {
				b.WriteString(s[pos:start])
				b.WriteString(strings.TrimSpace(s[innerStart:]))
				changed = true
				break
			}
			b.WriteString(s[pos:innerStart])
			pos = innerStart
			continue
		}

		inner := s[innerStart:closeStart]
		b.WriteString(s[pos:start])
		changed = true

		switch rule.Action {
		case TagStrip:
			// Drop entire block.
		case TagUnwrap:
			b.WriteString(strings.TrimSpace(inner))
		case TagExtractPeer:
			if sender == nil {
				sender = parseHcSender(attrs)
			}
			b.WriteString(strings.TrimSpace(inner))
		}

		pos = closeEnd
	}

	if !changed {
		return s, nil, false
	}
	return b.String(), sender, true
}

// findClosingTag locates </name> or </name ...> starting from fromIdx.
func findClosingTag(s string, fromIdx int, closePrefix string) (start int, end int, ok bool) {
	pos := fromIdx
	for pos < len(s) {
		rel := strings.Index(s[pos:], closePrefix)
		if rel < 0 {
			return 0, 0, false
		}
		idx := pos + rel
		after := idx + len(closePrefix)
		if after >= len(s) {
			return 0, 0, false
		}
		ch := s[after]
		if ch != '>' && ch != ' ' && ch != '\t' && ch != '\n' && ch != '\r' {
			pos = after
			continue
		}
		gtRel := strings.IndexByte(s[after:], '>')
		if gtRel < 0 {
			return 0, 0, false
		}
		return idx, after + gtRel + 1, true
	}
	return 0, 0, false
}

// parseHcSender extracts QuerySender from <hc from="..." [reach="..."]> attributes.
func parseHcSender(attrs string) *model.QuerySender {
	from := strings.TrimSpace(extractAttr(attrs, "from"))
	if from == "" {
		return &model.QuerySender{Kind: "system", Label: "herdr"}
	}

	fields := strings.Fields(from)
	head := fields[0]
	label := strings.TrimSpace(strings.TrimPrefix(from, head))

	if host, paneID, ok := strings.Cut(head, "/"); ok && host != "" && isHerdrPaneAddr(paneID) {
		if label == "" {
			label = paneID
		}
		return &model.QuerySender{
			Kind:   "agent",
			Host:   host,
			PaneID: paneID,
			Label:  label,
		}
	}

	if isHerdrPaneAddr(head) {
		if label == "" {
			label = head
		}
		return &model.QuerySender{
			Kind:   "agent",
			PaneID: head,
			Label:  label,
		}
	}

	return &model.QuerySender{
		Kind:  "system",
		Label: from,
	}
}

func isHerdrPaneAddr(s string) bool {
	if len(s) < 2 || s[0] != 't' {
		return false
	}
	hasDigit := false
	for i := 1; i < len(s); i++ {
		c := s[i]
		if c >= '0' && c <= '9' {
			hasDigit = true
		} else if !((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
			return false
		}
	}
	return hasDigit
}

func extractAttr(attrs, name string) string {
	for _, quote := range []byte{'"', '\''} {
		needle := name + "=" + string(quote)
		idx := strings.Index(attrs, needle)
		if idx < 0 {
			continue
		}
		rest := attrs[idx+len(needle):]
		if end := strings.IndexByte(rest, quote); end >= 0 {
			return rest[:end]
		}
	}
	return ""
}
