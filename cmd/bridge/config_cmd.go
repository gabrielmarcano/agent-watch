package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"strings"

	"github.com/gabrielmarcano/agent-monitor/pkg/bridge"
)

// configView is the safe JSON shape returned by `agent-watch-bridge config show --json`.
// It never includes the host token; HasHostToken indicates whether one is saved.
type configView struct {
	ConfigPath       string   `json:"config_path"`
	Configured       bool     `json:"configured"`
	ConfigError      string   `json:"config_error,omitempty"`
	RelayURL         string   `json:"relay_url"`
	HasHostToken     bool     `json:"has_host_token"`
	HostName         string   `json:"host_name"`
	PushPresence     bool     `json:"push_presence"`
	SessionRoots     []string `json:"session_roots"`
	SessionKinds     []string `json:"session_kinds"`
	ClaudeConfigDirs []string `json:"claude_config_dirs"`
}

// configApplyRequest is the JSON payload read from stdin by `agent-watch-bridge config apply`.
// Reading from stdin keeps host_token out of process argv.
type configApplyRequest struct {
	RelayURL         string   `json:"relay_url"`
	HostToken        string   `json:"host_token,omitempty"` // empty keeps the existing saved token
	HostName         string   `json:"host_name"`
	PushPresence     *bool    `json:"push_presence,omitempty"`
	SessionRoots     []string `json:"session_roots"`
	SessionKinds     []string `json:"session_kinds"`
	ClaudeConfigDirs []string `json:"claude_config_dirs,omitempty"`
}

func (a *app) cmdConfig(args []string) error {
	if len(args) < 1 {
		return errors.New("usage: agent-watch-bridge config <show|apply> [flags]")
	}
	switch args[0] {
	case "show":
		return a.cmdConfigShow(args[1:])
	case "apply":
		return a.cmdConfigApply(args[1:])
	default:
		return fmt.Errorf("unknown config subcommand: %s (want show or apply)", args[0])
	}
}

func (a *app) cmdConfigShow(args []string) error {
	fs := a.flagSet("config show")
	asJSON := fs.Bool("json", false, "print JSON")
	configPath := fs.String("config", "", "config file path")
	if err := fs.Parse(args); err != nil {
		return err
	}

	r := a.resolveForRead(ServiceSpec{ConfigPath: *configPath})
	target := r.spec.ConfigPath

	view := configView{
		ConfigPath:       target,
		SessionRoots:     []string{},
		SessionKinds:     []string{},
		ClaudeConfigDirs: []string{},
	}

	if cfg, err := bridge.LoadConfig(target); err == nil {
		view.RelayURL = cfg.RelayURL
		view.HasHostToken = strings.TrimSpace(cfg.HostToken) != ""
		view.HostName = cfg.HostName
		view.PushPresence = cfg.PushPresence
		if len(cfg.SessionRoots) > 0 {
			view.SessionRoots = cfg.SessionRoots
		}
		if len(cfg.SessionKinds) > 0 {
			view.SessionKinds = cfg.SessionKinds
		}
		if len(cfg.ClaudeConfigDirs) > 0 {
			view.ClaudeConfigDirs = cfg.ClaudeConfigDirs
		}
		if err := bridge.ValidateConfig(cfg); err != nil {
			view.ConfigError = err.Error()
		} else {
			view.Configured = true
		}
	} else if !errors.Is(err, os.ErrNotExist) {
		if _, checkErr := bridge.CheckConfig(target); checkErr != nil {
			view.ConfigError = checkErr.Error()
		}
	}

	if *asJSON {
		enc := json.NewEncoder(a.stdout)
		enc.SetIndent("", "  ")
		return enc.Encode(view)
	}
	fmt.Fprintf(a.stdout, "config:       %s\n", view.ConfigPath)
	fmt.Fprintf(a.stdout, "relay_url:    %s\n", view.RelayURL)
	fmt.Fprintf(a.stdout, "host_token:   %v\n", view.HasHostToken)
	fmt.Fprintf(a.stdout, "host_name:    %s\n", view.HostName)
	fmt.Fprintf(a.stdout, "presence:     %v\n", view.PushPresence)
	return nil
}

func (a *app) cmdConfigApply(args []string) error {
	fs := a.flagSet("config apply")
	configPath := fs.String("config", "", "config file path")
	if err := fs.Parse(args); err != nil {
		return err
	}

	r := a.resolveForStart(ServiceSpec{ConfigPath: *configPath})
	target := r.spec.ConfigPath

	in := a.stdin
	if in == nil {
		in = os.Stdin
	}
	raw, err := io.ReadAll(io.LimitReader(in, 1<<20))
	if err != nil {
		return fmt.Errorf("read config input: %w", err)
	}
	var req configApplyRequest
	if err := json.Unmarshal(raw, &req); err != nil {
		return fmt.Errorf("decode config JSON: %w", err)
	}

	existing, _ := bridge.LoadConfig(target)

	token := strings.TrimSpace(req.HostToken)
	if token == "" && existing != nil {
		token = existing.HostToken
	}

	pushPresence := false
	if req.PushPresence != nil {
		pushPresence = *req.PushPresence
	} else if existing != nil {
		pushPresence = existing.PushPresence
	}

	claudeDirs := req.ClaudeConfigDirs
	if claudeDirs == nil && existing != nil {
		claudeDirs = existing.ClaudeConfigDirs
	}

	relayURL := strings.TrimSpace(req.RelayURL)
	if relayURL != "" {
		relayURL = bridge.NormalizeRelayURL(relayURL)
	}

	var roots []string
	for _, root := range req.SessionRoots {
		if s := strings.TrimSpace(root); s != "" {
			roots = append(roots, s)
		}
	}
	var kinds []string
	for _, kind := range req.SessionKinds {
		if s := strings.TrimSpace(kind); s != "" {
			kinds = append(kinds, s)
		}
	}

	cfg := &bridge.Config{
		RelayURL:         relayURL,
		HostToken:        token,
		HostName:         strings.TrimSpace(req.HostName),
		PushPresence:     pushPresence,
		SessionRoots:     roots,
		SessionKinds:     kinds,
		ClaudeConfigDirs: claudeDirs,
	}
	if err := bridge.ValidateConfig(cfg); err != nil {
		return err
	}
	if err := bridge.SaveConfig(target, cfg); err != nil {
		return err
	}
	fmt.Fprintln(a.stdout, target)
	return nil
}
