package agents

import (
	"context"
	"errors"
	"reflect"
	"testing"
	"time"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

const sampleAgyModelsOutput = "\r⠋ Fetching available models...\r⠙ Fetching available models...\rgemini-4-neon-high             Gemini 4 Neon (High)\n" +
	"gemini-4-neon-xhigh            Gemini 4 Neon (XHigh)\n" +
	"gemini-4-neon-medium           Gemini 4 Neon (Medium)\n" +
	"gemini-4-neon-low              Gemini 4 Neon (Low)\n" +
	"gemini-pro-orchestrator-neon   Orchestrator (Neon)\n" +
	"claude-opus-5-5-low            Claude Opus 5.5 (Low)\n" +
	"claude-opus-5-5-high           Claude Opus 5.5 (High)\n"

func TestParseAgyModels(t *testing.T) {
	opts, variants := parseAgyModels(sampleAgyModelsOutput)

	want := []model.ModelOption{
		{ID: "gemini-4-neon", Label: "Gemini 4 Neon", Efforts: []string{"low", "medium", "high", "xhigh"}},
		{ID: "gemini-pro-orchestrator-neon", Label: "Orchestrator (Neon)"},
		{ID: "claude-opus-5-5", Label: "Claude Opus 5.5", Efforts: []string{"low", "high"}},
	}
	if !reflect.DeepEqual(opts, want) {
		t.Fatalf("parseAgyModels() =\n%#v\nwant\n%#v", opts, want)
	}
	if got := variants["gemini-4-neon"]["xhigh"]; got != "gemini-4-neon-xhigh" {
		t.Errorf("variant gemini-4-neon/xhigh = %q, want gemini-4-neon-xhigh", got)
	}
	if _, ok := variants["gemini-pro-orchestrator-neon"]; ok {
		t.Errorf("standalone model should not be in variants map")
	}
}

func TestAgySessionModelsCacheAndArgs(t *testing.T) {
	calls := 0
	now := time.Date(2026, 11, 30, 12, 0, 0, 0, time.UTC)

	a := newAgyAdapter(Config{})
	a.now = func() time.Time { return now }
	a.listModels = func(context.Context) (string, error) {
		calls++
		return sampleAgyModelsOutput, nil
	}

	got := a.SessionModels(context.Background())
	if len(got) != 3 || calls != 1 {
		t.Fatalf("first SessionModels len=%d calls=%d, want 3 and 1", len(got), calls)
	}

	// Second call within TTL hits cache.
	_ = a.SessionModels(context.Background())
	if calls != 1 {
		t.Fatalf("expected cache hit, got calls=%d", calls)
	}

	// After TTL expires, refreshes; on error, returns stale cache.
	now = now.Add(20 * time.Minute)
	a.listModels = func(context.Context) (string, error) {
		calls++
		return "", errors.New("boom")
	}
	stale := a.SessionModels(context.Background())
	if len(stale) != 3 || calls != 2 {
		t.Fatalf("stale fallback len=%d calls=%d, want 3 and 2", len(stale), calls)
	}

	cases := []struct {
		name    string
		modelID string
		effort  string
		want    []string
		wantErr bool
	}{
		{"default", "", "", nil, false},
		{"grouped with effort", "gemini-4-neon", "xhigh", []string{"--model", "gemini-4-neon-xhigh"}, false},
		{"grouped default effort prefers medium", "gemini-4-neon", "", []string{"--model", "gemini-4-neon-medium"}, false},
		{"grouped unsupported effort", "claude-opus-5-5", "xhigh", nil, true},
		{"standalone model", "gemini-pro-orchestrator-neon", "", []string{"--model", "gemini-pro-orchestrator-neon"}, false},
		{"effort only", "", "high", []string{"--effort", "high"}, false},
		{"flag injection rejected", "--dangerously-skip-permissions", "", nil, true},
		{"invalid effort rejected", "gemini-4-neon", "turbo", nil, true},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			args, err := a.SessionArgs(tc.modelID, tc.effort)
			if (err != nil) != tc.wantErr {
				t.Fatalf("SessionArgs(%q, %q) err=%v, wantErr=%v", tc.modelID, tc.effort, err, tc.wantErr)
			}
			if !reflect.DeepEqual(args, tc.want) {
				t.Errorf("SessionArgs(%q, %q) = %v, want %v", tc.modelID, tc.effort, args, tc.want)
			}
		})
	}
}

func TestClaudeSessionModelsAndArgs(t *testing.T) {
	c := newClaudeAdapter(Config{})
	opts := c.SessionModels(context.Background())
	if len(opts) != 3 {
		t.Fatalf("claude SessionModels len=%d, want 3", len(opts))
	}
	args, err := c.SessionArgs("opus", "high")
	if err != nil {
		t.Fatalf("SessionArgs: %v", err)
	}
	want := []string{"--model", "opus", "--effort", "high"}
	if !reflect.DeepEqual(args, want) {
		t.Errorf("got %v, want %v", args, want)
	}
	if _, err := c.SessionArgs("-bad", ""); err == nil {
		t.Errorf("expected error for leading dash model")
	}
	cmds, err := c.MidSessionCommands("sonnet", "high")
	if err != nil {
		t.Fatalf("MidSessionCommands: %v", err)
	}
	if wantCmds := []string{"/model sonnet", "/effort high"}; !reflect.DeepEqual(cmds, wantCmds) {
		t.Errorf("MidSessionCommands = %v, want %v", cmds, wantCmds)
	}
}

func TestAgyMidSessionCommands(t *testing.T) {
	a := newAgyAdapter(Config{})
	a.listModels = func(context.Context) (string, error) { return sampleAgyModelsOutput, nil }
	_ = a.SessionModels(context.Background())

	cases := []struct {
		name    string
		modelID string
		effort  string
		want    []string
		wantErr bool
	}{
		{"empty rejected", "", "", nil, true},
		{"grouped model and effort", "gemini-4-neon", "high", []string{"/model gemini-4-neon-high"}, false},
		{"grouped model default effort", "gemini-4-neon", "", []string{"/model gemini-4-neon-medium"}, false},
		{"effort only", "", "xhigh", []string{"/effort xhigh"}, false},
		{"standalone model", "gemini-pro-orchestrator-neon", "", []string{"/model gemini-pro-orchestrator-neon"}, false},
		{"unsupported effort", "claude-opus-5-5", "xhigh", nil, true},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			got, err := a.MidSessionCommands(tc.modelID, tc.effort)
			if (err != nil) != tc.wantErr {
				t.Fatalf("MidSessionCommands(%q, %q) err=%v, wantErr=%v", tc.modelID, tc.effort, err, tc.wantErr)
			}
			if !reflect.DeepEqual(got, tc.want) {
				t.Errorf("MidSessionCommands(%q, %q) = %v, want %v", tc.modelID, tc.effort, got, tc.want)
			}
		})
	}
}
