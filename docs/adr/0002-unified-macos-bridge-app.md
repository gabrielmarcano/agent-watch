---
status: accepted
---

# Unified macOS Bridge App (`Agent Watch Bridge.app`)

On macOS, Agent Watch previously split host responsibilities across two artifacts: a standalone `agent-watch-bridge` binary supervised by a user `LaunchAgent` (`~/Library/LaunchAgents/com.gabrielmarcano.agent-watch-bridge.plist`), and a separate menu bar companion (`Agent Watch.app`) that polled and controlled it via the CLI. Because the app is ad-hoc signed without an Apple Developer ID, macOS ignored `AssociatedBundleIdentifiers` and listed two separate entries in *Login Items & Extensions* (`Agent Watch` plus a generic `agent-watch-bridge` executable), while the companion app and the installed bridge binary routinely drifted out of sync.

We unify them into a single macOS application, **`Agent Watch Bridge.app`** (`com.gabrielmarcano.AgentWatchBridge`), built from `cmd/bridge/macos/` with the universal `agent-watch-bridge` binary embedded at `Contents/Helpers/agent-watch-bridge`:

1. **Supervised child process (Docker Desktop / Tailscale model):** `Agent Watch Bridge.app` launches and supervises `Contents/Helpers/agent-watch-bridge run` directly as a child process, redirecting stdout/stderr to `~/Library/Logs/agent-watch-bridge.log`, auto-restarting with exponential backoff on unexpected exits, and sending `SIGTERM` on toggle-off or app quit. We explicitly reject `SMAppService.agent` to avoid static bundle plists and ad-hoc signing re-approval quirks on rebuilds.
2. **Single service owner per OS:** `Agent Watch Bridge.app` is the sole service owner on macOS (`SMAppService.mainApp` provides the single *Open at Login* item). `cmd/bridge` removes `launchd` service management (`launchd.go`, `plist.go`, `deploy/launchd/`) while keeping `systemd --user` intact for headless Linux hosts.
3. **Single `BRIDGE_VERSION`:** `MENUBAR_VERSION` is removed from `VERSIONS`. Both `Agent Watch Bridge.app` and the standalone Linux `agent-watch-bridge` binary share `BRIDGE_VERSION`, eliminating version drift.

## Consequences

- Quitting `Agent Watch Bridge.app` stops the bridge on macOS, matching Docker Desktop's lifecycle model.
- `agent-watch-bridge start|stop|restart` is Linux-only (`systemd --user`); on macOS it points the user to `Agent Watch Bridge.app`.
- Updating the bridge on macOS means rebuilding and reinstalling `Agent Watch Bridge.app` (`make install-app`), which keeps the UI and embedded Go binary strictly in lockstep.
- `BRIDGE_VERSION` in `VERSIONS` must stay a strict `MAJOR.MINOR.PATCH` version so macOS `CFBundleShortVersionString` accepts it.
