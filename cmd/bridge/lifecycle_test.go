package main

import (
	"bytes"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestStart_FromOutsideHerdrKeepsInstalledDefinition(t *testing.T) {
	ta := newTestApp(t, "systemd")
	customBin := writeExecutable(t, filepath.Join(ta.home, "custom", "bin", "agent-watch-bridge"))
	cfg := filepath.Join(ta.home, ".config", "agent-watch", "config.toml")
	writeConfig(t, cfg, "wss://relay.example.com")
	installedSpecV := ServiceSpec{
		Binary:     customBin,
		ConfigPath: cfg,
		SocketPath: filepath.Join(ta.home, ".local", "state", "herdr-core", "default", "default.sock"),
		StateDir:   filepath.Join(ta.home, ".local", "state", "agent-watch"),
	}
	install(t, ta, installedSpecV)

	if err := ta.cmdStart(nil); err != nil {
		t.Fatalf("start: %v\n%s", err, ta.errOut)
	}
	if got := installedSpec(t, ta); got != installedSpecV {
		t.Errorf("start rewrote the definition:\n got %+v\nwant %+v", got, installedSpecV)
	}
	wantCalls := []string{
		"systemctl --user daemon-reload",
		"systemctl --user enable agent-watch-bridge",
		"systemctl --user restart agent-watch-bridge",
	}
	if got := ta.runner.Calls(); strings.Join(got, "\n") != strings.Join(wantCalls, "\n") {
		t.Errorf("systemctl calls:\n%s\nwant:\n%s", strings.Join(got, "\n"), strings.Join(wantCalls, "\n"))
	}
	if !strings.HasPrefix(ta.out.String(), "started\n") {
		t.Errorf("output = %q, want it to start with \"started\"", ta.out)
	}
}

// When environment variables are set, start uses them even over an older definition.
func TestStart_FromEnvironmentOverridesConfigAndState(t *testing.T) {
	ta := newTestApp(t, "systemd")
	plugCfgDir := filepath.Join(ta.home, "custom-config")
	writeConfig(t, filepath.Join(plugCfgDir, "config.toml"), "wss://relay.example.com")
	install(t, ta, ServiceSpec{
		Binary:     "/gone/agent-watch-bridge",
		ConfigPath: filepath.Join(ta.home, "old", "config.toml"),
		SocketPath: "/old/herdr.sock",
		StateDir:   filepath.Join(ta.home, ".local", "state", "agent-watch"),
	})
	ta.env = map[string]string{
		"AW_CONFIG_DIR":      plugCfgDir,
		"AW_STATE_DIR":       filepath.Join(ta.home, "custom-state"),
		"HC_TERMINAL_SOCKET": filepath.Join(ta.home, "hc.sock"),
	}

	if err := ta.cmdStart(nil); err != nil {
		t.Fatalf("start: %v\n%s", err, ta.errOut)
	}
	want := ServiceSpec{
		Binary:     ta.exe,
		ConfigPath: filepath.Join(plugCfgDir, "config.toml"),
		SocketPath: filepath.Join(ta.home, "hc.sock"),
		StateDir:   filepath.Join(ta.home, "custom-state"),
	}
	if got := installedSpec(t, ta); got != want {
		t.Errorf("definition:\n got %+v\nwant %+v", got, want)
	}
}

// A bad or missing config must not produce a crash-looping service: start
// refuses before writing or loading anything.
func TestStart_RefusesInvalidConfig(t *testing.T) {
	for name, setup := range map[string]func(t *testing.T, ta *testApp){
		"missing": func(t *testing.T, ta *testApp) {},
		"invalid": func(t *testing.T, ta *testApp) {
			path := ta.defaults().ConfigPath
			if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
				t.Fatal(err)
			}
			if err := os.WriteFile(path, []byte("relay_url = \"http://x\"\nhost_token = \"short\"\n"), 0o600); err != nil {
				t.Fatal(err)
			}
		},
	} {
		t.Run(name, func(t *testing.T) {
			ta := newTestApp(t, "systemd")
			setup(t, ta)
			err := ta.cmdStart(nil)
			if err == nil || !strings.Contains(err.Error(), "config") {
				t.Fatalf("start with a %s config: err = %v, want a config error", name, err)
			}
			if _, statErr := os.Stat(ta.svc.DefinitionPath()); !errors.Is(statErr, os.ErrNotExist) {
				t.Errorf("a definition was written despite the bad config")
			}
			if calls := ta.runner.Calls(); len(calls) != 0 {
				t.Errorf("systemctl was called: %v", calls)
			}
		})
	}
}

func TestStart_FreshInstallUsesDefaults(t *testing.T) {
	ta := newTestApp(t, "systemd")
	writeConfig(t, ta.defaults().ConfigPath, "wss://relay.example.com")
	if err := ta.cmdStart(nil); err != nil {
		t.Fatalf("start: %v", err)
	}
	want := ServiceSpec{
		Binary:     ta.exe,
		ConfigPath: filepath.Join(ta.home, ".config", "agent-watch", "config.toml"),
		SocketPath: filepath.Join(ta.home, ".local", "state", "herdr-core", "default", "default.sock"),
		StateDir:   filepath.Join(ta.home, ".local", "state", "agent-watch"),
	}
	if got := installedSpec(t, ta); got != want {
		t.Errorf("definition:\n got %+v\nwant %+v", got, want)
	}
	if fi, err := os.Stat(ta.svc.DefinitionPath()); err != nil || fi.Mode().Perm() != 0o644 {
		t.Errorf("unit mode = %v (%v), want 0644", fi.Mode().Perm(), err)
	}
}

func installForRestart(t *testing.T, ta *testApp) []byte {
	t.Helper()
	cfg := filepath.Join(ta.home, "cfg", "config.toml")
	writeConfig(t, cfg, "wss://relay.example.com")
	install(t, ta, ServiceSpec{
		Binary:     writeExecutable(t, filepath.Join(ta.home, "plugin", "agent-watch-bridge")),
		ConfigPath: cfg,
		SocketPath: "/herdr/herdr.sock",
		StateDir:   "/herdr/state",
	})
	data, err := os.ReadFile(ta.svc.DefinitionPath())
	if err != nil {
		t.Fatal(err)
	}
	old := time.Now().Add(-time.Hour)
	if err := os.Chtimes(ta.svc.DefinitionPath(), old, old); err != nil {
		t.Fatal(err)
	}
	return data
}

func assertDefinitionUntouched(t *testing.T, ta *testApp, before []byte) {
	t.Helper()
	after, err := os.ReadFile(ta.svc.DefinitionPath())
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(before, after) {
		t.Error("restart rewrote the definition")
	}
	if fi, err := os.Stat(ta.svc.DefinitionPath()); err == nil && time.Since(fi.ModTime()) < 30*time.Minute {
		t.Error("restart touched the definition file")
	}
}

func TestRestart_NotInstalled(t *testing.T) {
	ta := newTestApp(t, "systemd")
	err := ta.cmdRestart(nil)
	if !errors.Is(err, errNotInstalled) {
		t.Errorf("err = %v, want errNotInstalled", err)
	}
	if calls := ta.runner.Calls(); len(calls) != 0 {
		t.Errorf("calls = %v, want none", calls)
	}
}

func TestRestart_RefusesInvalidConfig(t *testing.T) {
	ta := newTestApp(t, "systemd")
	installForRestart(t, ta)
	spec := installedSpec(t, ta)
	if err := os.Remove(spec.ConfigPath); err != nil {
		t.Fatal(err)
	}
	if err := ta.cmdRestart(nil); err == nil || !strings.Contains(err.Error(), "config") {
		t.Errorf("err = %v, want a config error", err)
	}
	if calls := ta.runner.Calls(); len(calls) != 0 {
		t.Errorf("calls = %v, want none", calls)
	}
}

func TestSystemd_StartAndRestart(t *testing.T) {
	ta := newTestApp(t, "systemd")
	writeConfig(t, ta.defaults().ConfigPath, "wss://relay.example.com")
	if err := ta.cmdStart(nil); err != nil {
		t.Fatalf("start: %v", err)
	}
	wantStart := []string{
		"systemctl --user daemon-reload",
		"systemctl --user enable agent-watch-bridge",
		"systemctl --user restart agent-watch-bridge",
	}
	if got := ta.runner.Calls(); strings.Join(got, "\n") != strings.Join(wantStart, "\n") {
		t.Errorf("start calls = %v, want %v", got, wantStart)
	}
	before, _ := os.ReadFile(ta.svc.DefinitionPath())
	if err := ta.cmdRestart(nil); err != nil {
		t.Fatalf("restart: %v", err)
	}
	if got := ta.runner.Calls(); got[len(got)-1] != "systemctl --user restart agent-watch-bridge" || len(got) != 4 {
		t.Errorf("restart calls = %v", got)
	}
	after, _ := os.ReadFile(ta.svc.DefinitionPath())
	if !bytes.Equal(before, after) {
		t.Error("restart rewrote the unit")
	}
}

func TestSystemd_Stop(t *testing.T) {
	ta := newTestApp(t, "systemd")
	if err := ta.cmdStop(nil); err != nil {
		t.Fatalf("stop: %v", err)
	}
	if ta.out.String() != "stopped\n" {
		t.Errorf("output = %q", ta.out)
	}
	want := []string{
		"systemctl --user stop agent-watch-bridge",
		"systemctl --user disable agent-watch-bridge",
	}
	if got := ta.runner.Calls(); strings.Join(got, "\n") != strings.Join(want, "\n") {
		t.Errorf("systemctl calls = %v, want %v", got, want)
	}
}

// On macOS the bridge service is owned by Agent Watch Bridge.app, so
// start/restart/stop return a clear message instead of touching launchd.
func TestDarwinAppManager_PointsToApp(t *testing.T) {
	ta := newTestApp(t, "app")
	for name, fn := range map[string]func([]string) error{
		"start":   ta.cmdStart,
		"restart": ta.cmdRestart,
		"stop":    ta.cmdStop,
	} {
		err := fn(nil)
		if !errors.Is(err, errManagedByApp) {
			t.Errorf("%s: err = %v, want errManagedByApp", name, err)
		}
	}
}
