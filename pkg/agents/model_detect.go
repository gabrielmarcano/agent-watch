package agents

import (
	"context"
	"encoding/json"
	"regexp"
	"strings"
)

var (
	multiSpaceRE       = regexp.MustCompile(`\s{2,}`)
	claudeEffortFootRE = regexp.MustCompile(`(?i)\b(low|medium|high|xhigh|max)\s*·\s*/effort\b`)
	claudeSetModelRE   = regexp.MustCompile(`Set model to\s+([^\n]+)`)
	claudeSetEffortRE  = regexp.MustCompile(`(?i)Set effort level to\s+(low|medium|high|xhigh|max)\b`)
	claudeHeaderWithRE = regexp.MustCompile(`(?i)^(.+?)\s+with\s+(low|medium|high|xhigh|max)\s+effort$`)
	claudeIDModelRE    = regexp.MustCompile(`^claude-(opus|sonnet|haiku)-(\d+)-(\d+)(?:-\d{8})?(?:\[[^\]]+\])?$`)
	agySetModelRE      = regexp.MustCompile(`Model set to\s+([^\n]+)`)
	agySetEffortRE     = regexp.MustCompile(`(?i)Effort(?:\s+level)?\s+set to\s+(low|medium|high|xhigh|max)\b`)
	agyBannerParenRE   = regexp.MustCompile(`(?i)^(.+?)\s*\((low|medium|high|xhigh|max)\)$`)
	agyTasksTokenRE    = regexp.MustCompile(`(?i)^\d+\s+task\(s\)$`)
)

// parseArgvFlag finds the value of a CLI flag (e.g. --model, -m) in argv,
// supporting both `--flag value` and `--flag=value`.
func parseArgvFlag(argv []string, names ...string) string {
	for i := 0; i < len(argv); i++ {
		arg := argv[i]
		for _, name := range names {
			if arg == name && i+1 < len(argv) {
				return strings.TrimSpace(argv[i+1])
			}
			prefix := name + "="
			if strings.HasPrefix(arg, prefix) {
				return strings.TrimSpace(strings.TrimPrefix(arg, prefix))
			}
		}
	}
	return ""
}

// formatClaudeModel converts Claude CLI aliases and API model IDs into concise
// human labels (e.g. "claude-opus-5-5" -> "Opus 5.5", "sonnet" -> "Sonnet").
func formatClaudeModel(raw string) string {
	s := strings.TrimSpace(raw)
	if s == "" {
		return ""
	}
	switch strings.ToLower(s) {
	case "opus":
		return "Opus"
	case "sonnet":
		return "Sonnet"
	case "haiku":
		return "Haiku"
	}
	if m := claudeIDModelRE.FindStringSubmatch(strings.ToLower(s)); m != nil {
		family := strings.ToUpper(m[1][:1]) + m[1][1:]
		return family + " " + m[2] + "." + m[3]
	}
	return s
}

func cleanClaudeSetModelName(raw string) string {
	s := strings.TrimSpace(raw)
	for _, cut := range []string{
		" and saved",
		" (saved",
		" (",
		" · ",
	} {
		if idx := strings.Index(strings.ToLower(s), cut); idx >= 0 {
			s = strings.TrimSpace(s[:idx])
		}
	}
	return formatClaudeModel(s)
}

// ArgvModel implements ModelReader for Claude Code.
func (c *claudeAdapter) ArgvModel(argv []string) ModelInfo {
	var info ModelInfo
	if m := parseArgvFlag(argv, "--model"); m != "" {
		info.Model = formatClaudeModel(m)
	}
	if e := strings.ToLower(parseArgvFlag(argv, "--effort")); isValidEffort(e) {
		info.Effort = e
	}
	return info
}

// ScreenModel implements ModelReader for Claude Code.
func (c *claudeAdapter) ScreenModel(screen string) ModelInfo {
	lines := screenLines(screen)
	var info ModelInfo

	// 1. Bottom effort indicator (Claude 2.1.337+: "◐ medium · /effort").
	nonEmptySeen := 0
	for i := len(lines) - 1; i >= 0 && nonEmptySeen < 6; i-- {
		line := strings.TrimSpace(lines[i])
		if line == "" {
			continue
		}
		nonEmptySeen++
		if info.Effort == "" {
			if m := claudeEffortFootRE.FindStringSubmatch(line); m != nil {
				info.Effort = strings.ToLower(m[1])
			}
		}
	}

	// 2. Most recent inline /model or /effort confirmation (bottom to top).
	for i := len(lines) - 1; i >= 0; i-- {
		line := strings.TrimSpace(lines[i])
		if line == "" {
			continue
		}
		if info.Model == "" {
			if m := claudeSetModelRE.FindStringSubmatch(line); m != nil {
				info.Model = cleanClaudeSetModelName(m[1])
			}
		}
		if info.Effort == "" {
			if m := claudeSetEffortRE.FindStringSubmatch(line); m != nil {
				info.Effort = strings.ToLower(m[1])
			}
		}
		if info.Model != "" && info.Effort != "" {
			return info
		}
	}

	// 3. Startup header banner (bottom-most banner wins if restarted in pane):
	//    "▝▜██████▀  Sonnet 5 with xhigh effort · Claude Max"
	//    "▝▜██████▀  Opus 5.5 · API Usage Billing"
	for i := len(lines) - 1; i >= 0; i-- {
		line := lines[i]
		idx := strings.Index(line, "▝▜")
		if idx < 0 {
			continue
		}
		rest := line[idx:]
		// Skip the block logo token up to two spaces.
		parts := multiSpaceRE.Split(strings.TrimSpace(rest), 2)
		if len(parts) < 2 {
			continue
		}
		banner := strings.TrimSpace(parts[1])
		if sep := strings.Index(banner, " · "); sep >= 0 {
			banner = strings.TrimSpace(banner[:sep])
		}
		if banner == "" {
			continue
		}
		if m := claudeHeaderWithRE.FindStringSubmatch(banner); m != nil {
			if info.Model == "" {
				info.Model = strings.TrimSpace(m[1])
			}
			if info.Effort == "" {
				info.Effort = strings.ToLower(m[2])
			}
		} else if info.Model == "" {
			info.Model = banner
		}
		break
	}

	return info
}

// TranscriptModel implements TranscriptModelReader for Claude Code.
// Reads the last 256 KiB of the resolved transcript to find the newest
// assistant model/effort or local /model /effort command output.
func (c *claudeAdapter) TranscriptModel(ctx context.Context, ref SessionRef) ModelInfo {
	if ctx.Err() != nil {
		return ModelInfo{}
	}
	path, err := c.sessionPath(ctx, ref)
	if err != nil {
		return ModelInfo{}
	}
	raw, err := TailFile(path, 256<<10)
	if err != nil {
		return ModelInfo{}
	}

	var info ModelInfo
	lines := strings.Split(raw, "\n")
	for i := len(lines) - 1; i >= 0; i-- {
		line := strings.TrimSpace(lines[i])
		if line == "" {
			continue
		}
		if !strings.Contains(line, `"assistant"`) &&
			!strings.Contains(line, "Set model to") &&
			!strings.Contains(line, "Set effort level to") {
			continue
		}
		var rec struct {
			Type          string `json:"type"`
			IsSidechain   bool   `json:"isSidechain"`
			Effort        string `json:"effort"`
			PerTurnEffort string `json:"perTurnEffort"`
			Message       *struct {
				Model   string          `json:"model"`
				Content json.RawMessage `json:"content"`
			} `json:"message"`
		}
		if err := json.Unmarshal([]byte(line), &rec); err != nil || rec.IsSidechain {
			continue
		}
		if rec.Type == "assistant" {
			if info.Model == "" && rec.Message != nil && rec.Message.Model != "" {
				info.Model = formatClaudeModel(rec.Message.Model)
			}
			if info.Effort == "" {
				eff := strings.ToLower(strings.TrimSpace(rec.PerTurnEffort))
				if !isValidEffort(eff) {
					eff = strings.ToLower(strings.TrimSpace(rec.Effort))
				}
				if isValidEffort(eff) {
					info.Effort = eff
				}
			}
		} else if rec.Type == "user" && rec.Message != nil && len(rec.Message.Content) > 0 {
			var s string
			if err := json.Unmarshal(rec.Message.Content, &s); err == nil && strings.Contains(s, "local-command-stdout") {
				if info.Model == "" {
					if m := claudeSetModelRE.FindStringSubmatch(s); m != nil {
						name := m[1]
						if cut := strings.Index(name, "<"); cut >= 0 {
							name = name[:cut]
						}
						info.Model = cleanClaudeSetModelName(name)
					}
				}
				if info.Effort == "" {
					if m := claudeSetEffortRE.FindStringSubmatch(s); m != nil {
						info.Effort = strings.ToLower(m[1])
					}
				}
			}
		}
		if info.Model != "" && info.Effort != "" {
			break
		}
	}
	return info
}

func isAgyModeToken(s string) bool {
	switch strings.ToLower(strings.TrimSpace(s)) {
	case "auto", "manual", "plan", "ask", "default", "review", "safe":
		return true
	}
	return false
}

func isAgyIgnoredStatusToken(s string) bool {
	lower := strings.ToLower(strings.TrimSpace(s))
	if lower == "" {
		return true
	}
	if agyTasksTokenRE.MatchString(lower) || strings.HasPrefix(lower, "/") {
		return true
	}
	for _, needle := range []string{
		"for shortcuts", "esc to cancel", "navigate", "select", "confirm",
		"skip", "amend", "full diff", "shift+", "ctrl+", "alt+",
	} {
		if strings.Contains(lower, needle) {
			return true
		}
	}
	return false
}

func parseAgyStatusChunk(chunk string, hasStatusHint bool) ModelInfo {
	// Require a status bar marker: either a middle-dot separator (e.g.
	// "auto · Gemini 4 Neon · high" or "Gemini 3.8 Flash · high") or a known
	// left-side footer hint ("? for shortcuts" / "esc to cancel") on the same line.
	if !strings.Contains(chunk, "·") && !hasStatusHint {
		return ModelInfo{}
	}
	rawParts := strings.Split(chunk, "·")
	var kept []string
	sawMode := false
	for _, p := range rawParts {
		t := strings.TrimSpace(p)
		if t == "" || isAgyIgnoredStatusToken(t) {
			continue
		}
		if len(kept) == 0 && isAgyModeToken(t) {
			sawMode = true
			continue
		}
		kept = append(kept, t)
	}
	if len(kept) == 0 {
		return ModelInfo{}
	}
	var info ModelInfo
	if len(kept) >= 1 {
		last := strings.ToLower(kept[len(kept)-1])
		if isValidEffort(last) {
			info.Effort = last
			kept = kept[:len(kept)-1]
		}
	}
	// Avoid matching arbitrary prose that happens to contain "·" (e.g. footer hints):
	// require either a recognized effort, a recognized mode prefix, or a known left status hint.
	if info.Effort == "" && !sawMode && !hasStatusHint {
		return ModelInfo{}
	}
	if len(kept) > 0 {
		// Rejoin if model label itself somehow contained a separator, otherwise single element.
		modelName := strings.TrimSpace(strings.Join(kept, " · "))
		// Require at least one letter so stray punctuation/numbers never match.
		if strings.IndexFunc(modelName, func(r rune) bool {
			return (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z')
		}) >= 0 {
			info.Model = modelName
		}
	}
	return info
}

// ArgvModel implements ModelReader for Antigravity CLI (`agy`).
func (a *agyAdapter) ArgvModel(argv []string) ModelInfo {
	var info ModelInfo
	rawModel := parseArgvFlag(argv, "--model", "-m")
	if e := strings.ToLower(parseArgvFlag(argv, "--effort")); isValidEffort(e) {
		info.Effort = e
	}
	if rawModel == "" {
		return info
	}

	// Check cached model catalog for an exact display label and effort match.
	a.modelsMu.Lock()
	cachedModels := cloneModelOptions(a.cachedModels)
	cachedVariants := make(map[string]map[string]string, len(a.cachedVariants))
	for k, v := range a.cachedVariants {
		cp := make(map[string]string, len(v))
		for ek, slug := range v {
			cp[ek] = slug
		}
		cachedVariants[k] = cp
	}
	a.modelsMu.Unlock()

	labelByID := make(map[string]string, len(cachedModels))
	for _, m := range cachedModels {
		labelByID[m.ID] = m.Label
		if m.ID == rawModel && m.Label != "" {
			info.Model = m.Label
			return info
		}
	}
	for baseID, variants := range cachedVariants {
		for eff, slug := range variants {
			if slug == rawModel {
				if lbl := labelByID[baseID]; lbl != "" {
					info.Model = lbl
				} else {
					info.Model = baseID
				}
				if info.Effort == "" {
					info.Effort = eff
				}
				return info
			}
		}
	}

	// Fallback: strip trailing -<effort> from slug when not in cache yet.
	lower := strings.ToLower(rawModel)
	for _, e := range effortOrder {
		if strings.HasSuffix(lower, "-"+e) {
			info.Model = rawModel[:len(rawModel)-len(e)-1]
			if info.Effort == "" {
				info.Effort = e
			}
			return info
		}
	}
	info.Model = rawModel
	return info
}

// ScreenModel implements ModelReader for Antigravity CLI (`agy`).
func (a *agyAdapter) ScreenModel(screen string) ModelInfo {
	lines := screenLines(screen)
	var info ModelInfo

	// 1. Bottom status bar (present on idle, working, permission, question, trust):
	//    "? for shortcuts      auto · Gemini 4 Neon · high"
	//    "esc to cancel        Gemini 3.8 Flash · high · 1 task(s) · /tasks"
	nonEmptySeen := 0
	for i := len(lines) - 1; i >= 0 && nonEmptySeen < 4; i-- {
		line := strings.TrimSpace(lines[i])
		if line == "" {
			continue
		}
		nonEmptySeen++
		chunks := multiSpaceRE.Split(line, -1)
		right := strings.TrimSpace(chunks[len(chunks)-1])
		if right == "" {
			continue
		}
		leftLower := strings.ToLower(strings.TrimSpace(chunks[0]))
		hasStatusHint := len(chunks) > 1 && (strings.Contains(leftLower, "for shortcuts") || strings.Contains(leftLower, "esc to cancel"))
		parsed := parseAgyStatusChunk(right, hasStatusHint)
		if parsed.Model != "" || parsed.Effort != "" {
			info = info.Merge(parsed)
			if info.Model != "" && info.Effort != "" {
				return info
			}
		}
	}

	// 2. Inline /model or /effort confirmation (bottom to top).
	for i := len(lines) - 1; i >= 0; i-- {
		line := strings.TrimSpace(lines[i])
		if line == "" {
			continue
		}
		if info.Model == "" {
			if m := agySetModelRE.FindStringSubmatch(line); m != nil {
				val := strings.TrimSpace(m[1])
				if pm := agyBannerParenRE.FindStringSubmatch(val); pm != nil {
					info.Model = strings.TrimSpace(pm[1])
					if info.Effort == "" {
						info.Effort = strings.ToLower(pm[2])
					}
				} else {
					info.Model = val
				}
			}
		}
		if info.Effort == "" {
			if m := agySetEffortRE.FindStringSubmatch(line); m != nil {
				info.Effort = strings.ToLower(m[1])
			}
		}
		if info.Model != "" && info.Effort != "" {
			return info
		}
	}

	// 3. Startup banner: "    ▀▀▀▀▀▀▀▀      Gemini 4 Neon (High)"
	for i := len(lines) - 1; i >= 0; i-- {
		line := strings.TrimSpace(lines[i])
		if !strings.HasPrefix(line, "▀▀▀▀▀▀▀▀") {
			continue
		}
		parts := multiSpaceRE.Split(line, 2)
		if len(parts) < 2 {
			continue
		}
		val := strings.TrimSpace(parts[1])
		if pm := agyBannerParenRE.FindStringSubmatch(val); pm != nil {
			if info.Model == "" {
				info.Model = strings.TrimSpace(pm[1])
			}
			if info.Effort == "" {
				info.Effort = strings.ToLower(pm[2])
			}
		} else if info.Model == "" && val != "" {
			info.Model = val
		}
		break
	}

	return info
}

// ArgvModel implements ModelReader for OpenCode.
func (o *opencodeAdapter) ArgvModel(argv []string) ModelInfo {
	if m := parseArgvFlag(argv, "--model", "-m"); m != "" {
		return ModelInfo{Model: m}
	}
	return ModelInfo{}
}

// ScreenModel implements ModelReader for OpenCode.
// Extracts the active model from the input-box status line right above `╹▀▀▀`,
// e.g. "  ┃  Build · Muse Spark 1.3 Free Default / OpenCode".
func (o *opencodeAdapter) ScreenModel(screen string) ModelInfo {
	lines := screenLines(screen)
	base := -1
	for i := len(lines) - 1; i >= 0 && len(lines)-i <= 10; i-- {
		if strings.Contains(lines[i], "╹▀") {
			base = i
			break
		}
	}
	if base <= 0 {
		return ModelInfo{}
	}
	line := lines[base-1]
	// Strip left border and right sidebar (separated by 4+ spaces).
	line = strings.TrimSpace(line)
	line = strings.TrimPrefix(line, "┃")
	line = strings.TrimSpace(line)
	if idx := strings.Index(line, "    "); idx >= 0 {
		line = strings.TrimSpace(line[:idx])
	}
	parts := strings.Split(line, " · ")
	if len(parts) < 2 {
		return ModelInfo{}
	}
	modelText := strings.TrimSpace(parts[1])
	for _, suffix := range []string{
		" Default / OpenCode",
		" OpenCode Zen",
	} {
		modelText = strings.TrimSuffix(modelText, suffix)
	}
	return ModelInfo{Model: strings.TrimSpace(modelText)}
}

// SelectionModelInfo resolves a requested (modelID, effort) pair into display
// ModelInfo using the adapter's cached SessionModels when available.
func SelectionModelInfo(ad Adapter, modelID, effort string) ModelInfo {
	var info ModelInfo
	modelID = strings.TrimSpace(modelID)
	effort = strings.ToLower(strings.TrimSpace(effort))
	if isValidEffort(effort) {
		info.Effort = effort
	}
	if modelID == "" {
		return info
	}
	if cfg, ok := ad.(SessionConfigurator); ok {
		// Only consult cached/static models without blocking on network/CLI.
		switch typed := cfg.(type) {
		case *agyAdapter:
			typed.modelsMu.Lock()
			for _, m := range typed.cachedModels {
				if m.ID == modelID && m.Label != "" {
					info.Model = m.Label
					break
				}
			}
			typed.modelsMu.Unlock()
		case *claudeAdapter:
			info.Model = formatClaudeModel(modelID)
		}
	}
	if info.Model == "" {
		info.Model = modelID
	}
	return info
}
