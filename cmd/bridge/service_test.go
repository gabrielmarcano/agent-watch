package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// Paths with spaces, quotes, "%" and "$" must survive a render and parse unchanged.
var awkwardSpec = ServiceSpec{
	Binary:     `/home/t/My Code/back\slash/agent-watch-bridge`,
	ConfigPath: `/home/t/.config/agent-watch/agent's & co/config.toml`,
	SocketPath: `/home/t/100% $HOME/herdr.sock`,
	StateDir:   `/home/t/state dir/<herdr>`,
	LogPath:    "", // journald
}

func TestSystemd_RenderQuotesAndRoundTrips(t *testing.T) {
	m := &systemdManager{home: t.TempDir()}
	spec := awkwardSpec
	rendered, err := m.Render(spec)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(rendered, `ExecStart="/home/t/My Code/back\\slash/agent-watch-bridge" run --config "`) {
		t.Errorf("ExecStart is not quoted:\n%s", rendered)
	}
	if !strings.Contains(rendered, `100%% $HOME`) {
		t.Errorf("%% not escaped in Environment=:\n%s", rendered)
	}
	got, err := m.Parse([]byte(rendered))
	if err != nil {
		t.Fatal(err)
	}
	if got != spec {
		t.Errorf("round trip:\n got %+v\nwant %+v\n%s", got, spec, rendered)
	}
	if _, err := m.Render(ServiceSpec{Binary: "/a\nb", ConfigPath: "/c", SocketPath: "/s", StateDir: "/d"}); err == nil {
		t.Error("a line break in a path was accepted")
	}
}

// Units written by earlier versions (unquoted) still parse.
func TestSystemd_ParsesUnquotedUnit(t *testing.T) {
	unit := "[Service]\nExecStart=/opt/aw/agent-watch-bridge run --config /home/u/.config/aw/config.toml\n" +
		"Environment=HERDR_SOCKET_PATH=/home/u/.local/state/herdr-core/default/default.sock\n" +
		"Environment=AW_STATE_DIR=/home/u/.local/state/aw\n"
	got, err := (&systemdManager{}).Parse([]byte(unit))
	if err != nil {
		t.Fatal(err)
	}
	want := ServiceSpec{
		Binary: "/opt/aw/agent-watch-bridge", ConfigPath: "/home/u/.config/aw/config.toml",
		SocketPath: "/home/u/.local/state/herdr-core/default/default.sock", StateDir: "/home/u/.local/state/aw",
	}
	if got != want {
		t.Errorf("got %+v\nwant %+v", got, want)
	}
}

// start resolves each value from, in order: flag, environment,
// the installed definition, the default. An installed binary that no
// longer exists is not reused.
func TestResolveForStart(t *testing.T) {
	ta := newTestApp(t, "systemd")
	otherBin := writeExecutable(t, filepath.Join(ta.home, "bin", "agent-watch-bridge"))
	installedAll := ServiceSpec{
		Binary:     otherBin,
		ConfigPath: "/inst/config.toml",
		SocketPath: "/inst/herdr.sock",
		StateDir:   "/inst/state",
	}
	defaults := ta.defaults()

	cases := []struct {
		name      string
		installed *ServiceSpec
		env       map[string]string
		flags     ServiceSpec
		want      ServiceSpec
	}{
		{
			name: "fresh install from a terminal uses defaults",
			want: ServiceSpec{Binary: ta.exe, ConfigPath: defaults.ConfigPath, SocketPath: defaults.SocketPath, StateDir: defaults.StateDir},
		},
		{
			name:      "terminal reuses every installed value",
			installed: &installedAll,
			want:      installedAll,
		},
		{
			name:      "a herdr pane only pins the socket",
			installed: &installedAll,
			env:       map[string]string{"HERDR_SOCKET_PATH": "/pane/herdr.sock"},
			want:      ServiceSpec{Binary: otherBin, ConfigPath: "/inst/config.toml", SocketPath: "/pane/herdr.sock", StateDir: "/inst/state"},
		},
		{
			name:      "AW_* environment overrides config and state",
			installed: &installedAll,
			env: map[string]string{
				"AW_CONFIG_DIR":      "/custom/config",
				"AW_STATE_DIR":       "/custom/state",
				"HC_TERMINAL_SOCKET": "/custom/hc.sock",
			},
			want: ServiceSpec{Binary: otherBin, ConfigPath: "/custom/config/config.toml", SocketPath: "/custom/hc.sock", StateDir: "/custom/state"},
		},
		{
			name:      "flags win",
			installed: &installedAll,
			env:       map[string]string{"AW_STATE_DIR": "/custom/state"},
			flags:     ServiceSpec{Binary: otherBin, ConfigPath: "/f/c.toml", SocketPath: "/f/s.sock", StateDir: "/f/state", LogPath: "/f/l.log"},
			want:      ServiceSpec{Binary: otherBin, ConfigPath: "/f/c.toml", SocketPath: "/f/s.sock", StateDir: "/f/state", LogPath: "/f/l.log"},
		},
		{
			name: "a missing installed binary is replaced by this one",
			installed: &ServiceSpec{
				Binary: "/gone/agent-watch-bridge", ConfigPath: "/inst/config.toml",
				SocketPath: "/inst/herdr.sock", StateDir: "/inst/state",
			},
			want: ServiceSpec{Binary: ta.exe, ConfigPath: "/inst/config.toml", SocketPath: "/inst/herdr.sock", StateDir: "/inst/state"},
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			_ = os.Remove(ta.svc.DefinitionPath())
			if tc.installed != nil {
				install(t, ta, *tc.installed)
			}
			ta.env = tc.env
			if ta.env == nil {
				ta.env = map[string]string{}
			}
			r := ta.resolveForStart(tc.flags)
			if r.spec != tc.want {
				t.Errorf("resolved\n got %+v\nwant %+v", r.spec, tc.want)
			}
		})
	}
}
