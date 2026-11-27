package main

import (
	"encoding/json"
	"path/filepath"
	"strings"
	"testing"

	"github.com/gabrielmarcano/agent-monitor/pkg/bridge"
)

func TestConfigShowAndApply(t *testing.T) {
	ta := newTestApp(t, "app")
	cfgPath := filepath.Join(ta.home, "config.toml")

	// Missing config: returns configured=false, has_host_token=false.
	if err := ta.cmdConfig([]string{"show", "--json", "--config", cfgPath}); err != nil {
		t.Fatalf("config show (missing): %v", err)
	}
	var view configView
	if err := json.Unmarshal(ta.out.Bytes(), &view); err != nil {
		t.Fatalf("decode view: %v", err)
	}
	if view.Configured || view.HasHostToken {
		t.Errorf("missing config: configured=%v has_host_token=%v", view.Configured, view.HasHostToken)
	}

	// Apply initial config via stdin.
	ta.out.Reset()
	ta.stdin = strings.NewReader(`{
		"relay_url": "wss://relay.example.com",
		"host_token": "` + testToken + `",
		"host_name": "studio",
		"push_presence": true,
		"session_roots": ["/Users/me/Code"],
		"session_kinds": ["claude", "agy"]
	}`)
	if err := ta.cmdConfig([]string{"apply", "--config", cfgPath}); err != nil {
		t.Fatalf("config apply: %v", err)
	}
	if strings.Contains(ta.out.String()+ta.errOut.String(), testToken) {
		t.Error("config apply printed the host token")
	}

	// Show never leaks the host token.
	ta.out.Reset()
	if err := ta.cmdConfig([]string{"show", "--json", "--config", cfgPath}); err != nil {
		t.Fatalf("config show: %v", err)
	}
	if strings.Contains(ta.out.String(), testToken) {
		t.Error("config show leaked the host token")
	}
	if err := json.Unmarshal(ta.out.Bytes(), &view); err != nil {
		t.Fatalf("decode view: %v", err)
	}
	if !view.Configured || !view.HasHostToken || view.RelayURL != "wss://relay.example.com/v1/host" ||
		view.HostName != "studio" || !view.PushPresence || len(view.SessionRoots) != 1 || len(view.SessionKinds) != 2 {
		t.Errorf("unexpected view: %+v", view)
	}

	// Re-apply with empty host_token keeps the existing token.
	ta.out.Reset()
	ta.stdin = strings.NewReader(`{
		"relay_url": "wss://relay2.example.com",
		"host_name": "macbook",
		"push_presence": false,
		"session_roots": [],
		"session_kinds": ["claude"]
	}`)
	if err := ta.cmdConfig([]string{"apply", "--config", cfgPath}); err != nil {
		t.Fatalf("config apply (keep token): %v", err)
	}
	loaded, err := bridge.CheckConfig(cfgPath)
	if err != nil {
		t.Fatalf("CheckConfig: %v", err)
	}
	if loaded.HostToken != testToken || loaded.RelayURL != "wss://relay2.example.com/v1/host" || loaded.HostName != "macbook" || loaded.PushPresence {
		t.Errorf("unexpected loaded config: %+v", loaded)
	}
}
