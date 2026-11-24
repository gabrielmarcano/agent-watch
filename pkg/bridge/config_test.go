package bridge

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestConfig_Validation(t *testing.T) {
	validToken := "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

	tests := []struct {
		name    string
		cfg     *Config
		wantErr bool
	}{
		{
			name: "valid wss",
			cfg: &Config{
				RelayURL:  "wss://relay.example.com/v1/host",
				HostToken: validToken,
			},
			wantErr: false,
		},
		{
			name: "valid ws localhost",
			cfg: &Config{
				RelayURL:  "ws://localhost:8080/v1/host",
				HostToken: validToken,
			},
			wantErr: false,
		},
		{
			name: "valid ws 127.0.0.1",
			cfg: &Config{
				RelayURL:  "ws://127.0.0.1:8080/v1/host",
				HostToken: validToken,
			},
			wantErr: false,
		},
		{
			name: "invalid ws remote",
			cfg: &Config{
				RelayURL:  "ws://relay.example.com/v1/host",
				HostToken: validToken,
			},
			wantErr: true,
		},
		{
			name: "invalid scheme http",
			cfg: &Config{
				RelayURL:  "https://relay.example.com",
				HostToken: validToken,
			},
			wantErr: true,
		},
		{
			name: "token too short",
			cfg: &Config{
				RelayURL:  "wss://relay.example.com",
				HostToken: "0123456789abcdef",
			},
			wantErr: true,
		},
		{
			name: "token non-hex",
			cfg: &Config{
				RelayURL:  "wss://relay.example.com",
				HostToken: "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdeg",
			},
			wantErr: true,
		},
		{
			name: "session roots must be absolute",
			cfg: &Config{
				RelayURL:     "wss://relay.example.com",
				HostToken:    validToken,
				SessionRoots: []string{"Code"},
			},
			wantErr: true,
		},
		{
			name: "session kinds must not be blank",
			cfg: &Config{
				RelayURL:     "wss://relay.example.com",
				HostToken:    validToken,
				SessionKinds: []string{"claude", " "},
			},
			wantErr: true,
		},
		{
			name: "valid session config",
			cfg: &Config{
				RelayURL:     "wss://relay.example.com",
				HostToken:    validToken,
				SessionRoots: []string{"/Users/me/Code"},
				SessionKinds: []string{"claude", "opencode"},
			},
			wantErr: false,
		},
		{
			name:    "nil config",
			cfg:     nil,
			wantErr: true,
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			err := ValidateConfig(tc.cfg)
			if (err != nil) != tc.wantErr {
				t.Errorf("ValidateConfig() error = %v, wantErr %v", err, tc.wantErr)
			}
		})
	}
}

func TestConfig_SaveAndLoad(t *testing.T) {
	tmpDir := t.TempDir()
	cfgPath := filepath.Join(tmpDir, "sub", "config.toml")

	validToken := "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
	orig := &Config{
		RelayURL:         "wss://relay.example.com",
		HostToken:        validToken,
		HostName:         "test-host",
		ClaudeConfigDirs: []string{"/custom/claude"},
		SessionRoots:     []string{"/Users/me/Code", "/Users/me/Personal"},
		SessionKinds:     []string{"claude", "agy"},
	}

	if err := SaveConfig(cfgPath, orig); err != nil {
		t.Fatalf("SaveConfig failed: %v", err)
	}

	fi, err := os.Stat(cfgPath)
	if err != nil {
		t.Fatalf("Stat config failed: %v", err)
	}
	// Check mode 0600 (ignoring extra OS permission bits if any)
	perm := fi.Mode().Perm()
	if perm != 0o600 {
		t.Errorf("config file mode = %o, want 0600", perm)
	}

	loaded, err := LoadConfig(cfgPath)
	if err != nil {
		t.Fatalf("LoadConfig failed: %v", err)
	}

	if loaded.RelayURL != orig.RelayURL || loaded.HostToken != orig.HostToken || loaded.HostName != orig.HostName {
		t.Errorf("loaded config does not match orig: %+v vs %+v", loaded, orig)
	}
	if len(loaded.ClaudeConfigDirs) != 1 || loaded.ClaudeConfigDirs[0] != "/custom/claude" {
		t.Errorf("ClaudeConfigDirs mismatch: %v", loaded.ClaudeConfigDirs)
	}
	if len(loaded.SessionRoots) != 2 || loaded.SessionRoots[1] != "/Users/me/Personal" {
		t.Errorf("SessionRoots mismatch: %v", loaded.SessionRoots)
	}
	if len(loaded.SessionKinds) != 2 || loaded.SessionKinds[0] != "claude" {
		t.Errorf("SessionKinds mismatch: %v", loaded.SessionKinds)
	}
}

func TestConfig_HTTPSBase(t *testing.T) {
	tests := []struct {
		url     string
		want    string
		wantErr bool
	}{
		{"wss://relay.example.com/v1/host", "https://relay.example.com", false},
		{"wss://relay.example.com:8443/v1/host", "https://relay.example.com:8443", false},
		{"ws://localhost:8080/v1/host", "http://localhost:8080", false},
		{"ftp://example.com", "", true},
	}

	for _, tc := range tests {
		got, err := HTTPSBase(tc.url)
		if (err != nil) != tc.wantErr {
			t.Errorf("HTTPSBase(%q) err = %v, wantErr %v", tc.url, err, tc.wantErr)
			continue
		}
		if got != tc.want {
			t.Errorf("HTTPSBase(%q) = %q, want %q", tc.url, got, tc.want)
		}
	}
}

func TestConfig_StatusFile(t *testing.T) {
	tmpDir := t.TempDir()
	statusPath := filepath.Join(tmpDir, "state", "status.json")

	s := StatusFile{
		PID:            1234,
		RelayConnected: true,
		HerdrOnline:    true,
		Agents:         5,
		LastError:      "",
		UpdatedAt:      "2026-09-24T12:00:00Z",
	}

	if err := WriteStatus(statusPath, s); err != nil {
		t.Fatalf("WriteStatus failed: %v", err)
	}

	read, err := ReadStatus(statusPath)
	if err != nil {
		t.Fatalf("ReadStatus failed: %v", err)
	}

	if read != s {
		t.Errorf("ReadStatus mismatch: got %+v, want %+v", read, s)
	}
}

func TestConfig_NormalizeRelayURL(t *testing.T) {
	tests := []struct {
		input string
		want  string
	}{
		{"wss://relay.example.com", "wss://relay.example.com/v1/host"},
		{"wss://relay.example.com/", "wss://relay.example.com/v1/host"},
		{"wss://relay.example.com/v1/host", "wss://relay.example.com/v1/host"},
		{"ws://localhost:8080", "ws://localhost:8080/v1/host"},
		{"ws://localhost:8080/custom", "ws://localhost:8080/custom"},
	}

	for _, tc := range tests {
		got := NormalizeRelayURL(tc.input)
		if got != tc.want {
			t.Errorf("NormalizeRelayURL(%q) = %q, want %q", tc.input, got, tc.want)
		}
	}
}

func TestConfig_PushPresence(t *testing.T) {
	path := filepath.Join(t.TempDir(), "config.toml")
	cfg := &Config{RelayURL: "wss://relay.example.com/v1/host", HostToken: strings.Repeat("a", 64)}
	if err := SaveConfig(path, cfg); err != nil {
		t.Fatal(err)
	}
	if data, _ := os.ReadFile(path); strings.Contains(string(data), "push_presence") {
		t.Errorf("off is the default and is not written: %s", data)
	}
	cfg.PushPresence = true
	if err := SaveConfig(path, cfg); err != nil {
		t.Fatal(err)
	}
	got, err := LoadConfig(path)
	if err != nil || !got.PushPresence {
		t.Fatalf("LoadConfig = %+v, %v; want push_presence true", got, err)
	}
}

func TestDefaultPaths(t *testing.T) {
	home := "/home/testuser"
	getenv := func(k string) string { return "" }
	if got := DefaultConfigPathFor(home, getenv); got != "/home/testuser/.config/agent-watch/config.toml" {
		t.Errorf("DefaultConfigPathFor = %q, want /home/testuser/.config/agent-watch/config.toml", got)
	}
	if got := DefaultStateDirFor(home, getenv); got != "/home/testuser/.local/state/agent-watch" {
		t.Errorf("DefaultStateDirFor = %q, want /home/testuser/.local/state/agent-watch", got)
	}
	if got := DefaultSocketPathFor(home, getenv); got != "/home/testuser/.local/state/herdr-core/default/default.sock" {
		t.Errorf("DefaultSocketPathFor = %q, want /home/testuser/.local/state/herdr-core/default/default.sock", got)
	}

	envLookup := func(k string) string {
		switch k {
		case "AW_CONFIG_FILE":
			return "/custom/c.toml"
		case "AW_STATE_DIR":
			return "/custom/state"
		case "HC_TERMINAL_SOCKET":
			return "/custom/hc.sock"
		}
		return ""
	}
	if got := DefaultConfigPathFor(home, envLookup); got != "/custom/c.toml" {
		t.Errorf("DefaultConfigPathFor with env = %q, want /custom/c.toml", got)
	}
	if got := DefaultStateDirFor(home, envLookup); got != "/custom/state" {
		t.Errorf("DefaultStateDirFor with env = %q, want /custom/state", got)
	}
	if got := DefaultSocketPathFor(home, envLookup); got != "/custom/hc.sock" {
		t.Errorf("DefaultSocketPathFor with env = %q, want /custom/hc.sock", got)
	}

	hcSocketEnv := func(k string) string {
		if k == "HC_SOCKET" {
			return "/run/custom-hc.sock"
		}
		return envLookup(k)
	}
	if got := DefaultSocketPathFor(home, hcSocketEnv); got != "/run/custom-hc.sock" {
		t.Errorf("DefaultSocketPathFor with HC_SOCKET = %q, want /run/custom-hc.sock", got)
	}

	linuxEnv := func(k string) string {
		switch k {
		case "XDG_RUNTIME_DIR":
			return "/run/user/1000"
		case "HC_SESSION":
			return "work"
		}
		return ""
	}
	if got := DefaultSocketPathFor(home, linuxEnv); got != "/run/user/1000/herdr-core/work.sock" {
		t.Errorf("DefaultSocketPathFor with XDG_RUNTIME_DIR = %q, want /run/user/1000/herdr-core/work.sock", got)
	}
}
