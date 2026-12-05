package agents

import (
	"context"
	"os"
	"path/filepath"
	"testing"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

func TestAgyScreenModel_Fixtures(t *testing.T) {
	a := newAgyAdapter(Config{})

	cases := []struct {
		name       string
		file       string
		wantModel  string
		wantEffort string
	}{
		{"idle 1.2.10", "testdata/agy/no-menu-idle-numbered-list.txt", "Gemini 3.8 Flash", "high"},
		{"working 1.2.10", "testdata/agy/no-menu-working.txt", "Gemini 3.8 Flash", "high"},
		{"working with tasks", "testdata/agy/permission-bash-herdr-working.txt", "Gemini 3.8 Flash", "high"},
		{"trust 1.5.25", "testdata/agy/trust-folder.txt", "Gemini 4 Neon", "high"},
		{"auth method no model", "testdata/agy/auth-method.txt", "", ""},
		{"auth code no model", "testdata/agy/auth-code.txt", "", ""},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			raw, err := os.ReadFile(tc.file)
			if err != nil {
				t.Fatalf("read %s: %v", tc.file, err)
			}
			got := a.ScreenModel(string(raw))
			if got.Model != tc.wantModel || got.Effort != tc.wantEffort {
				t.Errorf("ScreenModel(%s) = %+v, want {Model:%q Effort:%q}", tc.file, got, tc.wantModel, tc.wantEffort)
			}
		})
	}
}

func TestAgyScreenModel_InlineConfirmationAndArgv(t *testing.T) {
	a := newAgyAdapter(Config{})
	a.cachedModels = []model.ModelOption{
		{ID: "gemini-4-neon", Label: "Gemini 4 Neon", Efforts: []string{"low", "medium", "high", "xhigh"}},
	}
	a.cachedVariants = map[string]map[string]string{
		"gemini-4-neon": {"high": "gemini-4-neon-high"},
	}

	screen := "> /model\n  ⎿  Model set to Gemini 4 Neon (High)\n\n────────────────────────────────\n>\n────────────────────────────────\n? for shortcuts                     auto · Gemini 4 Neon · high\n"
	got := a.ScreenModel(screen)
	if got.Model != "Gemini 4 Neon" || got.Effort != "high" {
		t.Errorf("ScreenModel = %+v, want Gemini 4 Neon / high", got)
	}

	argv := a.ArgvModel([]string{"agy", "--model", "gemini-4-neon-high"})
	if argv.Model != "Gemini 4 Neon" || argv.Effort != "high" {
		t.Errorf("ArgvModel(cached slug) = %+v, want Gemini 4 Neon / high", argv)
	}

	uncached := newAgyAdapter(Config{}).ArgvModel([]string{"agy", "--model=gemini-4-neon-xhigh"})
	if uncached.Model != "gemini-4-neon" || uncached.Effort != "xhigh" {
		t.Errorf("ArgvModel(uncached slug) = %+v, want gemini-4-neon / xhigh", uncached)
	}
}

func TestClaudeScreenModel_FixturesAndLiveCaptures(t *testing.T) {
	c := newClaudeAdapter(Config{})

	t.Run("idle fixture banner", func(t *testing.T) {
		raw, err := os.ReadFile("testdata/claude/no-menu-idle-numbered-list.txt")
		if err != nil {
			t.Fatalf("read fixture: %v", err)
		}
		got := c.ScreenModel(string(raw))
		if got.Model != "Sonnet 5" || got.Effort != "xhigh" {
			t.Errorf("ScreenModel = %+v, want Sonnet 5 / xhigh", got)
		}
	})

	t.Run("claude 2.1.337 footer and confirmations", func(t *testing.T) {
		screen := ` ▐▛███▛█   Claude Code v2.1.337
▝▜██████▀  Sonnet 5.5 with high effort · API Usage Billing
 ▝▝   ▝▝   /tmp/project

❯ /model sonnet
  ⎿  Set model to Sonnet 5.5 and saved as your default for new sessions

❯ /effort high
  ⎿  Set effort level to high (saved as your default for new sessions): Comprehensive implementation

────────────────────────────────────────────────────────────────────────────────
❯
────────────────────────────────────────────────────────────────────────────────
  ⏸ manual mode on · ? for shortcuts · ← for agents                                       Not logged in · run /login
                                                                                                   ● high · /effort
`
		got := c.ScreenModel(screen)
		if got.Model != "Sonnet 5.5" || got.Effort != "high" {
			t.Errorf("ScreenModel = %+v, want Sonnet 5.5 / high", got)
		}
	})

	t.Run("footer effort only when banner scrolled off", func(t *testing.T) {
		screen := "⏺ All done.\n\n────────────────────────\n❯\n────────────────────────\n  ⏸ manual mode on\n                                              ◐ medium · /effort\n"
		got := c.ScreenModel(screen)
		if got.Model != "" || got.Effort != "medium" {
			t.Errorf("ScreenModel = %+v, want empty model and medium effort", got)
		}
	})

	t.Run("argv", func(t *testing.T) {
		got := c.ArgvModel([]string{"claude", "--model", "claude-opus-5-5", "--effort", "high"})
		if got.Model != "Opus 5.5" || got.Effort != "high" {
			t.Errorf("ArgvModel = %+v, want Opus 5.5 / high", got)
		}
		alias := c.ArgvModel([]string{"claude", "--model=sonnet"})
		if alias.Model != "Sonnet" || alias.Effort != "" {
			t.Errorf("ArgvModel(alias) = %+v, want Sonnet / empty", alias)
		}
	})
}

func TestClaudeTranscriptModel(t *testing.T) {
	c := newClaudeAdapter(Config{})
	abs, err := filepath.Abs("testdata/claude/transcript.jsonl")
	if err != nil {
		t.Fatalf("abs: %v", err)
	}
	got := c.TranscriptModel(context.Background(), SessionRef{
		Agent: "claude",
		Kind:  "path",
		Value: abs,
	})
	if got.Model != "Opus 5.5" || got.Effort != "xhigh" {
		t.Errorf("TranscriptModel = %+v, want Opus 5.5 / xhigh", got)
	}
}

func TestOpenCodeScreenModel_Fixtures(t *testing.T) {
	o := newOpenCodeAdapter(Config{})
	for _, file := range []string{
		"testdata/opencode/no-menu-idle-declined-v2.txt",
		"testdata/opencode/no-menu-idle-numbered-list.txt",
		"testdata/opencode/no-menu-working-v2.txt",
	} {
		t.Run(filepath.Base(file), func(t *testing.T) {
			raw, err := os.ReadFile(file)
			if err != nil {
				t.Fatalf("read %s: %v", file, err)
			}
			got := o.ScreenModel(string(raw))
			if got.Model != "Muse Spark 1.3 Free" {
				t.Errorf("ScreenModel(%s) = %+v, want Muse Spark 1.3 Free", file, got)
			}
		})
	}
}
