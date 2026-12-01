package agents

import (
	"context"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strings"
	"time"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

const (
	maxSessionOptionLen = 128
	agyModelsCacheTTL   = 15 * time.Minute
	agyModelsTimeout    = 4 * time.Second
)

var (
	ansiEscapeRE = regexp.MustCompile(`\x1b\[[0-9;]*[a-zA-Z]`)
	effortOrder  = []string{"low", "medium", "high", "xhigh", "max"}
)

func isValidEffort(effort string) bool {
	for _, e := range effortOrder {
		if effort == e {
			return true
		}
	}
	return false
}

// validSessionToken checks that a model or effort token is safe to pass as a
// CLI argument value: bounded length, no leading dash (prevents flag
// injection), and only printable identifier characters.
func validSessionToken(s string) bool {
	if s == "" {
		return true
	}
	if len(s) > maxSessionOptionLen || strings.HasPrefix(s, "-") {
		return false
	}
	for _, r := range s {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') ||
			r == '-' || r == '_' || r == '.' || r == ':' || r == '/' {
			continue
		}
		return false
	}
	return true
}

func (a *agyAdapter) defaultListModels(ctx context.Context) (string, error) {
	bin, err := exec.LookPath("agy")
	if err != nil && a.cfg.Home != "" {
		candidate := filepath.Join(a.cfg.Home, ".local", "bin", "agy")
		if info, statErr := os.Stat(candidate); statErr == nil && !info.IsDir() {
			bin = candidate
			err = nil
		}
	}
	if err != nil {
		return "", err
	}
	runCtx, cancel := context.WithTimeout(ctx, agyModelsTimeout)
	defer cancel()
	out, err := exec.CommandContext(runCtx, bin, "models").Output()
	if err != nil {
		return "", err
	}
	return string(out), nil
}

// parseAgyModels parses `agy models` stdout into grouped ModelOptions and a
// variant map of baseID -> effort -> exact agy model slug.
func parseAgyModels(raw string) ([]model.ModelOption, map[string]map[string]string) {
	type group struct {
		id      string
		label   string
		efforts map[string]string // effort -> exact slug
	}
	var order []string
	groups := make(map[string]*group)

	for _, line := range strings.Split(raw, "\n") {
		// Handle carriage-return spinner prefixes on the same line.
		if idx := strings.LastIndex(line, "\r"); idx >= 0 {
			line = line[idx+1:]
		}
		line = ansiEscapeRE.ReplaceAllString(line, "")
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		fields := strings.Fields(line)
		if len(fields) < 2 {
			continue
		}
		slug := fields[0]
		if !validSessionToken(slug) || !strings.Contains(slug, "-") {
			continue
		}
		label := strings.TrimSpace(strings.TrimPrefix(line, slug))
		if label == "" {
			continue
		}

		baseID, baseLabel, effort := splitAgyModelEffort(slug, label)
		if effort != "" {
			g, exists := groups[baseID]
			if !exists {
				g = &group{
					id:      baseID,
					label:   baseLabel,
					efforts: make(map[string]string),
				}
				groups[baseID] = g
				order = append(order, baseID)
			}
			g.efforts[effort] = slug
		} else {
			if _, exists := groups[slug]; !exists {
				groups[slug] = &group{
					id:    slug,
					label: label,
				}
				order = append(order, slug)
			}
		}
	}

	if len(order) == 0 {
		return nil, nil
	}

	options := make([]model.ModelOption, 0, len(order))
	variants := make(map[string]map[string]string)
	for _, id := range order {
		g := groups[id]
		opt := model.ModelOption{
			ID:    g.id,
			Label: g.label,
		}
		if len(g.efforts) > 0 {
			efforts := make([]string, 0, len(g.efforts))
			for _, e := range effortOrder {
				if _, ok := g.efforts[e]; ok {
					efforts = append(efforts, e)
				}
			}
			opt.Efforts = efforts
			variants[g.id] = g.efforts
		}
		options = append(options, opt)
	}
	return options, variants
}

// splitAgyModelEffort detects an effort suffix on an agy model slug and
// matching parenthetical on its display label, e.g.:
//
//	"gemini-4-neon-high", "Gemini 4 Neon (High)" -> "gemini-4-neon", "Gemini 4 Neon", "high"
func splitAgyModelEffort(slug, label string) (baseID, baseLabel, effort string) {
	lowerSlug := strings.ToLower(slug)
	lowerLabel := strings.ToLower(label)
	for _, e := range effortOrder {
		slugSuffix := "-" + e
		labelSuffix := " (" + e + ")"
		if strings.HasSuffix(lowerSlug, slugSuffix) && strings.HasSuffix(lowerLabel, labelSuffix) {
			return slug[:len(slug)-len(slugSuffix)],
				strings.TrimSpace(label[:len(label)-len(labelSuffix)]),
				e
		}
	}
	return slug, label, ""
}

func cloneModelOptions(in []model.ModelOption) []model.ModelOption {
	if len(in) == 0 {
		return nil
	}
	out := make([]model.ModelOption, len(in))
	for i, m := range in {
		out[i] = model.ModelOption{
			ID:    m.ID,
			Label: m.Label,
		}
		if len(m.Efforts) > 0 {
			out[i].Efforts = append([]string(nil), m.Efforts...)
		}
	}
	return out
}

// SessionModels implements SessionConfigurator for Antigravity CLI (`agy`).
func (a *agyAdapter) SessionModels(ctx context.Context) []model.ModelOption {
	now := time.Now
	if a.now != nil {
		now = a.now
	}

	a.modelsMu.Lock()
	if len(a.cachedModels) > 0 && now().Sub(a.cachedAt) < agyModelsCacheTTL {
		out := cloneModelOptions(a.cachedModels)
		a.modelsMu.Unlock()
		return out
	}
	stale := cloneModelOptions(a.cachedModels)
	listFn := a.listModels
	a.modelsMu.Unlock()

	if listFn == nil {
		return stale
	}
	raw, err := listFn(ctx)
	if err != nil {
		return stale
	}
	parsed, variants := parseAgyModels(raw)
	if len(parsed) == 0 {
		return stale
	}

	a.modelsMu.Lock()
	a.cachedModels = parsed
	a.cachedVariants = variants
	a.cachedAt = now()
	out := cloneModelOptions(parsed)
	a.modelsMu.Unlock()
	return out
}

// SessionArgs implements SessionConfigurator for Antigravity CLI (`agy`).
func (a *agyAdapter) SessionArgs(modelID, effort string) ([]string, error) {
	modelID = strings.TrimSpace(modelID)
	effort = strings.ToLower(strings.TrimSpace(effort))
	if !validSessionToken(modelID) {
		return nil, fmt.Errorf("invalid model %q", modelID)
	}
	if !validSessionToken(effort) || (effort != "" && !isValidEffort(effort)) {
		return nil, fmt.Errorf("invalid effort %q", effort)
	}
	if modelID == "" && effort == "" {
		return nil, nil
	}

	if modelID != "" {
		a.modelsMu.Lock()
		variants := a.cachedVariants[modelID]
		a.modelsMu.Unlock()

		if len(variants) > 0 {
			if effort != "" {
				slug, ok := variants[effort]
				if !ok {
					return nil, fmt.Errorf("effort %q is not supported for model %q", effort, modelID)
				}
				return []string{"--model", slug}, nil
			}
			// Model chosen without an explicit effort: prefer medium, then high, then first canonical.
			for _, preferred := range []string{"medium", "high", "low", "xhigh", "max"} {
				if slug, ok := variants[preferred]; ok {
					return []string{"--model", slug}, nil
				}
			}
		}

		args := []string{"--model", modelID}
		if effort != "" {
			args = append(args, "--effort", effort)
		}
		return args, nil
	}

	return []string{"--effort", effort}, nil
}

// MidSessionCommands implements SessionConfigurator for Antigravity CLI (`agy`).
// Verified live on agy 1.5.20: `/model <slug>` and `/effort <level>` apply
// directly without opening an interactive picker.
func (a *agyAdapter) MidSessionCommands(modelID, effort string) ([]string, error) {
	modelID = strings.TrimSpace(modelID)
	effort = strings.ToLower(strings.TrimSpace(effort))
	if modelID == "" && effort == "" {
		return nil, fmt.Errorf("model or effort is required")
	}
	if !validSessionToken(modelID) {
		return nil, fmt.Errorf("invalid model %q", modelID)
	}
	if !validSessionToken(effort) || (effort != "" && !isValidEffort(effort)) {
		return nil, fmt.Errorf("invalid effort %q", effort)
	}

	if modelID != "" {
		a.modelsMu.Lock()
		variants := a.cachedVariants[modelID]
		a.modelsMu.Unlock()

		if len(variants) > 0 {
			if effort != "" {
				slug, ok := variants[effort]
				if !ok {
					return nil, fmt.Errorf("effort %q is not supported for model %q", effort, modelID)
				}
				return []string{"/model " + slug}, nil
			}
			for _, preferred := range []string{"medium", "high", "low", "xhigh", "max"} {
				if slug, ok := variants[preferred]; ok {
					return []string{"/model " + slug}, nil
				}
			}
		}

		cmds := []string{"/model " + modelID}
		if effort != "" {
			cmds = append(cmds, "/effort "+effort)
		}
		return cmds, nil
	}

	return []string{"/effort " + effort}, nil
}

// SessionModels implements SessionConfigurator for Claude Code (`claude`).
// Claude Code has no `models` CLI subcommand; these are its official moving
// aliases (`claude --help`) which resolve to the latest model for each tier.
func (c *claudeAdapter) SessionModels(_ context.Context) []model.ModelOption {
	return []model.ModelOption{
		{ID: "sonnet", Label: "Sonnet", Efforts: []string{"low", "medium", "high", "max"}},
		{ID: "opus", Label: "Opus", Efforts: []string{"low", "medium", "high", "max"}},
		{ID: "haiku", Label: "Haiku"},
	}
}

// SessionArgs implements SessionConfigurator for Claude Code (`claude`).
func (c *claudeAdapter) SessionArgs(modelID, effort string) ([]string, error) {
	modelID = strings.TrimSpace(modelID)
	effort = strings.ToLower(strings.TrimSpace(effort))
	if !validSessionToken(modelID) {
		return nil, fmt.Errorf("invalid model %q", modelID)
	}
	if !validSessionToken(effort) || (effort != "" && !isValidEffort(effort)) {
		return nil, fmt.Errorf("invalid effort %q", effort)
	}
	var args []string
	if modelID != "" {
		args = append(args, "--model", modelID)
	}
	if effort != "" {
		args = append(args, "--effort", effort)
	}
	return args, nil
}

// MidSessionCommands implements SessionConfigurator for Claude Code (`claude`).
func (c *claudeAdapter) MidSessionCommands(modelID, effort string) ([]string, error) {
	modelID = strings.TrimSpace(modelID)
	effort = strings.ToLower(strings.TrimSpace(effort))
	if modelID == "" && effort == "" {
		return nil, fmt.Errorf("model or effort is required")
	}
	if !validSessionToken(modelID) {
		return nil, fmt.Errorf("invalid model %q", modelID)
	}
	if !validSessionToken(effort) || (effort != "" && !isValidEffort(effort)) {
		return nil, fmt.Errorf("invalid effort %q", effort)
	}
	var cmds []string
	if modelID != "" {
		cmds = append(cmds, "/model "+modelID)
	}
	if effort != "" {
		cmds = append(cmds, "/effort "+effort)
	}
	return cmds, nil
}
