# Agent Watch Bridge (macOS)

The unified macOS Bridge application (`Agent Watch Bridge.app`). It embeds the universal `agent-watch-bridge` binary at `Contents/Helpers/agent-watch-bridge`, supervises `agent-watch-bridge run` directly as a child process (no LaunchAgent), shows live relay/herdr health in the menu bar, and pairs watches and phones.

Architectural decision: [`docs/adr/0002-unified-macos-bridge-app.md`](../../../docs/adr/0002-unified-macos-bridge-app.md).

## Build and install

```bash
make app            # builds bin/Agent Watch Bridge.app (universal UI + embedded universal bridge)
make install-app    # installs to /Applications/Agent Watch Bridge.app and launches it
make dist-mac       # packages bin/Agent Watch Bridge.app into .zip and .dmg in bin/
make app-test       # runs Swift logic tests against a temp HOME
```

- Universal (Apple silicon + Intel), macOS 13 or later, ad-hoc signed.
- Its icon is drawn at build time from the Wear OS launcher icon's vector drawables (`make-icon.swift`), so the apps share one artwork.
- Both the bundle version (`CFBundleShortVersionString` / `CFBundleVersion`) and the embedded helper use `BRIDGE_VERSION` from `VERSIONS`. `build.sh` writes it into `Info.plist` before signing; the committed `Info.plist` holds a `0.0.0` placeholder.
- `APP_DIR=/path/AgentWatchBridge.app cmd/bridge/macos/build.sh` builds somewhere else; `BRIDGE_VERSION=x.y.z` overrides the version for one build.
- `make app-test` tests the decision logic (`BarLogic.swift`) with the harness in `Tests/`: it runs the freshly built CLI with an empty temp dir as `HOME`, and never launches the app or touches the real home.

## Lifecycle and Launch at Login

- **Supervised child process:** When `Agent Watch Bridge.app` opens and `config.toml` is valid, it automatically starts `Contents/Helpers/agent-watch-bridge run` with stdout/stderr appended to `~/Library/Logs/agent-watch-bridge.log`. If the child exits unexpectedly while switched on, it restarts with exponential backoff (2 s → 5 s → 10 s → 30 s). Turning the switch off or choosing **Quit Agent Watch Bridge** sends `SIGTERM` (up to 5 s before `SIGKILL`).
- **Duplicate protection:** If another `agent-watch-bridge` process is already running outside the app, the menu warns instead of starting a second instance.
- **Open at Login:** Turns `SMAppService.mainApp` on and off, producing a single entry (**Agent Watch Bridge**) in System Settings → General → Login Items & Extensions. While macOS waits for approval, the item shows a dash and opens Login Items settings.

## What the icon says

The menu bar reports bridge and relay health, and pairs watches and phones. It never shows agents or blocked counts: that is the mobile/watch app's job. Next to the clock there is only the icon and a small status circle: **green** connected, **yellow** running or starting but not fully connected yet, **red** it should be working and is not, **gray** off on purpose.

| Icon | Dot | Menu says | What to do |
|---|---|---|---|
| watch with waves | green | Connected to *relay* | Nothing |
| watch | yellow | Connecting to *relay*… | Wait |
| watch | yellow | herdr is not running | Start herdr |
| watch with `!` | yellow | Running externally | Stop the external PID, then turn the switch on |
| watch with `!` | red | Relay error, with a short reason | Fix the cause; it keeps retrying |
| watch with `!` | red | Not responding (status file stale: `contracts.md` §6) | Restart |
| crossed watch | gray, or red if it failed | Stopped (and why, if it failed) | Turn the switch on |
| crossed watch | gray | Not configured; the switch is disabled | Run `make configure-bridge` (or `agent-watch-bridge configure --env-file agent-watch.env`) in a terminal |
| watch with `!` | red | App bundle incomplete, or Status unavailable | Reinstall or rebuild with `make app` |

The **Versions** section of the menu shows:

- **Bridge:** the running daemon's version, or the embedded helper / bundle version when stopped.
- **Relay:** what the relay reported in its last handshake with the running bridge (`relay_version`), kept while the relay is unreachable.

## Menu actions

- **The switch** in the first row (next to "Agent Watch Bridge" and the state): on starts the embedded bridge, off stops it cleanly with `SIGTERM`.
- **Restart Bridge** (⌘R): stops and restarts the embedded bridge process cleanly.
- **Pair a Device…** (⌘P): runs `Contents/Helpers/agent-watch-bridge pair --json`; shows the code and its real expiry. "Copy Code" marks the clipboard entry as concealed.
- **Open Bridge Log** (⌘L): opens `~/Library/Logs/agent-watch-bridge.log`.
- **Settings…** (⌘,): opens the native settings window to edit Relay URL, Host Token (written via stdin, never argv), Host Name, allowed project folders and agent kinds for remote phone sessions, and *Only Notify When Away*, plus a **Show in Finder** button for `config.toml`.
- **Only Notify When Away**: runs `presence on|off`; checked while `config.toml` has `push_presence = true`.
- **Open at Login**: § Lifecycle and Launch at Login.
- **Quit Agent Watch Bridge** (⌘Q): stops the embedded bridge cleanly and exits the app.
