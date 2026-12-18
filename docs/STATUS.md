# Status

Live dashboard for Agent Watch: what is deployed right now, what is open, and what is known debt. **Never use this file as a changelog** (`git log` is the history) and **never repeat versions outside the Deployed table** (`VERSIONS` holds source versions; component READMEs and `android/ARCHITECTURE.md` hold how each component works).

**Workflow for agents:** before starting multi-commit work, add your name and date in **Claimed by** (or under **Open items**) and commit that change alone. When done, update the **Deployed** row (if deployed) and remove closed items. When a phase finishes, move any lasting facts to their home (`AGENTS.md` §0) and **delete its file in `docs/phases/`**.

---

## Deployed (2026-12-18)

| Target | Version | Commit | Notes |
|---|---|---|---|
| **Relay** (VPS `general-vps`) | `0.17.0` | `dc007e6` | `AW_PUSH_RESOLVED=1` enabled; private mobile bug-report inbox (`POST /v1/bug-reports`, 25 MiB, 50 retained), `AgentState.steps` (live task plan), `HistoryItem.response_kind` (`"error"` / `"system"`), `AgentState.model`/`effort`, `set_model` 22 s timeout budget, snapshots, SSE, async 3-stage prompt delivery, `option_ids`/`text` answer modes, `unknown → parsed` push upgrades, offline-host hold, FCM push, Android OTA |
| **Mac Bridge** (`/Applications/Agent Watch Bridge.app`) | `0.17.1` | `dc007e6` | Unified macOS app (`ADR-0002`, supervised child helper, SwiftUI Settings, no LaunchAgent); `herdr-core` `0.1.23` / `Herdr.app` `0.1.17`; *Only Notify When Away* on; `agy` live `update_steps` task plan (4 s `stat`-first watch), multiline Bash prompt lookahead, `Write-in…` filter, `ErrNoReply` on `agy`/`opencode` interrupted turns, Claude compaction & `[Request interrupted…]` filters, `<task-notification>` as `system`, API/network error turns (`response_kind="error"`), active model/effort detection, `set_model` 20 s budget, workspace trust, multi-select, remote auth, `agy` auth settle grace |
| **`home` Bridge** (Ubuntu server) | `0.17.1` | `dc007e6` | `systemd --user`, `herdr-core` `0.1.23`, `/run/user/1000/herdr-core/default.sock`, roots `~`; `agy` live `update_steps` task plan (4 s `stat`-first watch), multiline Bash prompt lookahead, `Write-in…` filter, `ErrNoReply` on `agy`/`opencode` interrupted turns, Claude compaction & `[Request interrupted…]` filters, `<task-notification>` as `system`, API/network error turns (`response_kind="error"`), active model/effort detection, `set_model` 20 s budget, workspace trust, multi-select, remote auth, `agy` auth settle grace |
| **`bazzite` Bridge** (Fedora / Bazzite) | `0.17.1` | `dc007e6` | `systemd --user`, `herdr-core` `0.1.23`, `/run/user/1000/herdr-core/default.sock`, roots `~/Code`, kinds `agy`/`opencode`; `agy` live `update_steps` task plan (4 s `stat`-first watch), multiline Bash prompt lookahead, `Write-in…` filter, `ErrNoReply` on `agy`/`opencode` interrupted turns, Claude compaction & `[Request interrupted…]` filters, `<task-notification>` as `system`, API/network error turns (`response_kind="error"`), active model/effort detection, `set_model` 20 s budget, workspace trust, multi-select, remote auth, `agy` auth settle grace |
| **Android Phone (`:mobile`)** | `0.14.0` (code 45) | `dc007e6` | Release-signed, published to relay OTA; internal Bug Reporter (Android 14+ screenshot detection banner, up to 3 images/videos, native red-pen annotation editor, full active diagnostic context, Settings entry), collapsible Herdr-style live task plan `steps` inside `Working` bubble, unified WhatsApp-style notice pills for dates/system/error turns, full weekday & long date format (`Today` / `Yesterday` / `Saturday` / `November 29, 2026`), sticky scroll date header (1 s auto-hide), upgraded Machines view, active model/effort display & `set_model` 25 s budget, single live-tail slot with upper-left genie-tuck prompt dismissal, multi-select checkboxes + Submit, step/Cancel UX, remote `auth` card, optimistic send + 3-hop `clock → ✓ → ✓✓`, FCM push |
| **Wear OS Watch (`:app`)** | `1.3.1` (code 12) | — | **Debug-signed** build on Pixel Watch 2; release `1.5.0` (code 15, `a2d9c72`) published to relay OTA; replacing debug build requires uninstall + re-pair |
| **watchOS** (`watchos-app/`) | — | — | **STOPPED / LEGACY** (frozen, not synced on contract changes) |

---

## Phases

**Done:** Phases 0–4b (fixtures, foundation, herdr client, adapters, bridge, relay, push, Wear OS client), Phase 7 (Android `:core` extraction, `:mobile` phone client with MD3/WhatsApp UI, voice dictation, remote sessions, push, OTA, Settings — architecture in [`android/ARCHITECTURE.md`](../android/ARCHITECTURE.md) §5 and [`ADR-0001`](adr/0001-mobile-md3-whatsapp-alignment.md)), unified macOS Bridge app ([`ADR-0002`](adr/0002-unified-macos-bridge-app.md)), shared `agent-watch.env`, CI and releases.

| Phase | State | Claimed by |
|---|---|---|
| **[5 End-to-end](phases/5-e2e.md) (release gate)** | **open** — full matrix and security spot checks not yet run | — |
| 6 watchOS | **STOPPED / LEGACY** | — |
| **[8 Several hosts on one relay](phases/8-multi-host.md)** | **steps 1–3 done** (`home` and `bazzite` live); **step 4 (watch on-wrist)** open | — |

---

## Open items

### Android Phone (`:mobile`)
- Tracked follow-ups in GitHub Issues: `#39` (file/image attachments), `#40` (optional cloud STT for mixed-language technical dictation), `#42` (persisted bounded resolved prompt answers in chat history), and `#43` (unified mobile error display & feedback spec).
- Back up the release keystore and git-ignored `android/keystore.properties` ([`docs/GUIDE.md`](GUIDE.md#android-updates-phone-and-watch)).

### Wear OS Watch (`:app`) — watch day
- Uninstall debug `1.3.1` (`adb uninstall com.gabriel.agentwatch`), install release-signed `:app`, re-pair, and verify push, relay OTA / unknown-sources installer, and multi-host pages (Phase 8 step 4).
- Shorten remaining long single-line texts in `AgentsTileService.kt` and complications (`android/ARCHITECTURE.md` §4c).

### Unverified live checks (behavioural only)
- **Phase 5 release gate:** run [`phases/5-e2e.md`](phases/5-e2e.md) end-to-end.
- **Only Notify When Away:** live end-to-end check of 10 min idle holdback, screen-lock push within 15 s, and immediate release when turned off.
- **Claude queued composer turn** on watch (`0.8.1`), **OpenCode 2 `Allow` dialog** on watch (needs `"ask"` permission config), and first live run of **`make deploy-relay ARGS=--sync-env`**.

---

## Known debt (non-blocking)

- **`AW_ANDROID_APPLICATION_ID`:** wire into `android/app/build.gradle.kts`, CI placeholder `google-services.json`, `wearos-deploy` skill, and docs.
- **OpenCode transcripts:** requires `opencode --session <id>` in argv; plain `opencode` (including phone-launched sessions) falls back to screen capture (`docs/reference/agents.md` §5.2).
- **Claude & agy edge cases:** background dialogs in Claude's agents view and generic untitled `Claude Code` panes (`docs/reference/agents.md` §3.1, §3.3); `agy` 1.2.17 `Create file` / `Question` detail and `Write-in...` text input (`docs/reference/agents.md` §4.1); screen-capture fallback slower than `push.DefaultReplyWait`.
- **Ops & tests:** relay deploy is `amd64`-only (`deploy/relay/README.md`); tiles/complication 401 may not revoke pairing (`android/ARCHITECTURE.md` §3); `TestGoldenFixtures` walks a fixed agent list; `pkg/relay/state_test.go` and `pkg/bridge/engine_test.go` sleep longer than `go-backend.md` recommends; Codex/Cursor rely on pre-commit hook only (`AGENTS.md` §5).
- **Later ideas:** Linux tray app (over `systemd --user`), Telegram bot / Discord webhooks, dedicated adapters for Codex/Pi/Amp, and watch-side read marks.
