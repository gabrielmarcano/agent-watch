# Agent Guidelines (`AGENTS.md`)

Rules for every AI agent working in this repository: Claude Code, Antigravity, OpenCode, Codex, Cursor and others. This file holds only what applies everywhere. Everything else has **exactly one home**, listed in §0.

**Never copy a fact from its home into another doc: link to it.** When you change a fact, change it in its home and remove any copy you find (replace it with a link). The code wins over any doc. Two docs that disagree mean one of them holds a copy: fix that in the same commit.

**Anti-drift rules (keep context trustworthy for agents):**
- **`docs/STATUS.md` is a live dashboard, never a changelog.** Never append slice/release logs there (`git log` is the history), and never repeat deployed versions outside its single **Deployed** table.
- **Phase guides (`docs/phases/`) are temporary.** Delete a phase guide as soon as its work ships; move any lasting architecture or UX rules into `android/ARCHITECTURE.md`, `docs/adr/`, or the component's README in the same commit.
- **`docs/GUIDE.md` covers setup and operations only.** Link to `android/ARCHITECTURE.md` and component READMEs for UI/feature behavior instead of duplicating feature lists that go stale.

---

## 0. Where Everything Lives

| What | Its one home |
|---|---|
| System-wide architecture overview and component boundaries | [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) |
| Architectural Decision Records (why key trade-offs were chosen) | [`docs/adr/`](docs/adr/) |
| Domain vocabulary (canonical terms and terms to avoid) | [`GLOSSARY.md`](GLOSSARY.md) |
| State: phases, claims (also for work outside a phase), open items, blockers, next steps, what is deployed | [`docs/STATUS.md`](docs/STATUS.md) |
| Guides for the open phases | [`docs/phases/`](docs/phases/) |
| Every JSON shape, endpoint, error code, push payload, config key, machine-readable CLI output (`--json`, version strings), and product env vars (relay `AW_*`, `agent-watch.env` keys) | [`docs/reference/contracts.md`](docs/reference/contracts.md) |
| Timeouts, limits and intervals | the doc of their layer: `contracts.md` (relay, bridge, watch protocol; pairing and history limits), `herdr-socket-api.md` (herdr side and the bridge's herdr policy), `agents.md` (transcript reads and screen captures), `android/ARCHITECTURE.md` (the watch app's own timers); other components: their README (`cmd/bridge/macos/README.md`, `deploy/relay/README.md`) |
| The herdr socket: methods, events, keys, verified behaviour, and the bridge's herdr policy | [`docs/reference/herdr-socket-api.md`](docs/reference/herdr-socket-api.md) |
| Per agent: menus, option roles, keys, transcripts | [`docs/reference/agents.md`](docs/reference/agents.md) |
| Android clients (:core, :app, :mobile) internals, client rules, screens, notifications and UX decisions | [`android/ARCHITECTURE.md`](android/ARCHITECTURE.md) |
| Exact texts the watch shows | the code: `android/app/src/main/res/values/strings.xml`, `android/core/src/main/java/com/gabriel/agentwatch/approval/CommandFeedback.kt`, and the notification builders in `network/AgentNotifications.kt`, `MyFirebaseMessagingService.kt`, `NotificationActionReceiver.kt` |
| The pitch and a quick start: a short version of `docs/GUIDE.md`'s setup, kept on purpose (the owner's decision) | [`README.md`](README.md) |
| Installing, operating and troubleshooting the bridge and client apps; the tool minimums users need; releases and CI; security model; known issues (symptom and workaround only) | [`docs/GUIDE.md`](docs/GUIDE.md) |
| Relay operations: VPS setup, deploys, rollback, the relay CLI, proxy, devices, backups | [`deploy/relay/README.md`](deploy/relay/README.md) |
| macOS Bridge app (`Agent Watch Bridge.app`) | [`cmd/bridge/macos/README.md`](cmd/bridge/macos/README.md) |
| What the guards block, their setup and tests | [`tools/guards/README.md`](tools/guards/README.md) |
| Component versions and when to bump them | [`VERSIONS`](VERSIONS) |
| Toolchain versions | the build files: `go.mod`, the Gradle files |
| Tool-specific env vars (`SSH_OPTS`, `APP_DIR`, guard escape hatches, `HERDR_*`) | the doc of that tool |
| Repo layout | §2 |
| Rules per area, with their build and test commands | `.agents/rules/*.md` (§4) |
| Procedures | `.agents/skills/*/SKILL.md`: `capture-fixture` (capture and audit agent CLIs; the checklist after a herdr upgrade), `add-agent-adapter`, `schema-sync`, `herdr-probe`, `wearos-deploy`, `relay-deploy` |
| Agent skills configuration | [`docs/agents/`](docs/agents/) |
| Reporting a vulnerability | [`SECURITY.md`](SECURITY.md) |

**To start work:** claim it in `docs/STATUS.md` when its workflow line asks for a claim (not every fix needs one), then read the phase's guide or the rule and skill for the area.

> ⚠️ **The herdr on the development Mac runs the owner's real agent sessions.** Before any herdr command, read `.agents/rules/herdr-integration.md` § Safety.

---

## Agent skills

### Issue tracker

Issues and specs live in GitHub Issues (`gh` CLI). See [`docs/agents/issue-tracker.md`](docs/agents/issue-tracker.md).

### Triage labels

Canonical 5-role triage vocabulary. See [`docs/agents/triage-labels.md`](docs/agents/triage-labels.md).

### Domain docs

Single-context layout (`GLOSSARY.md` + `docs/adr/`). See [`docs/agents/domain.md`](docs/agents/domain.md).

---

## 1. Prime Directives

### 1.1 herdr is the control plane (zero legacy)
- **Strictly prohibited:**
  - Warp-specific code
  - AppleScript keystrokes (`osascript`)
  - the Claude Code plugin and hook webhooks (`claude-plugin/`, `/webhook`)
  - legacy single-agent endpoints (`/state`, `/input`)
  - the Node.js bridge
  - file-tailing sidecars (`agy-sidecar.js`)
- herdr (the socket API at `$HERDR_SOCKET_PATH`) is the **sole source of truth** for agent detection, lifecycle status, and input/key delivery. Talk to the socket directly; do not shell out to the `herdr` CLI from Go. Why: the socket already offers list, read, prompt, send_keys and events, with typed errors and no subprocess per call.
- Do **NOT** add backward-compatibility shims, dual-write adapters, or fallback modes for non-herdr environments. An agent running outside herdr is out of scope.
- Reading an agent's **own transcript** for history is allowed, under three conditions:
  - it happens inside a `pkg/agents` adapter;
  - it is triggered on demand by a herdr status transition, or, only while herdr reports the pane `working`, by a periodic bounded check for a turn that ended without a transition (a stat first, a bounded tail read only when the file changed: [`docs/reference/agents.md` §3.4](docs/reference/agents.md));
  - the file is the one herdr's `agent_session` names (a path, or a session id the adapter resolves to that session's file), or the continuation that file itself points to.

  Scanning directories for the "latest file" and continuous tailing are not allowed. Why transcripts at all: herdr exposes no reply text, and a screen capture loses the markdown.
- **One exception (the owner's decision, 2026-10-05):** the Claude adapter may read, read-only and on the same on-demand trigger, Claude Code's session index (`<config dir>/sessions/<pid>.json`), only in the config dir that holds herdr's `agent_session` (its transcript or its index entry), and only to find which session a pane really shows when herdr's session does not match the pane (Claude's agents view switches conversations without telling herdr). It then reads that session's transcript under the same conditions. Nothing else in Claude's config dir (e.g. `daemon/roster.json`, the `.key` files). How: [`docs/reference/agents.md` §3.3](docs/reference/agents.md).

### 1.2 Multi-agent by design
- Priority agents: **Claude (`claude`), Antigravity (`agy`), OpenCode (`opencode`)**. Every other agent herdr detects works through the **generic adapter** until it gets its own adapter (`add-agent-adapter` skill), which makes it first-class.
- **All agent-specific knowledge lives in `pkg/agents`** and nowhere else: menu layout, key mapping, cancel keys, transcript format, and whether a prompt can be queued while working. `pkg/herdr`, the bridge core, the relay and the clients stay agent-agnostic.
- **Never map prompt options by position.** Roles (`allow_once`, `allow_always`, `deny`, `choice`) come from the option **label**. Why: in Claude Code, `2` means "Yes, and don't ask again".

### 1.3 Two Go binaries, one module
- One Go module (`go.mod`; its name: §2).
- `agent-watch-bridge`: static binary on the Mac/Linux host. Keep it thin: herdr ↔ relay translation, on-demand transcript reads, and (macOS only, opt-in, the owner's decisions of 2026-10-05 and 2026-10-06) the host's input idle time and screen lock, read with `ioreg`, for push presence (`contracts.md` §4.3).
  - The long-running process is `agent-watch-bridge run`, supervised by `Agent Watch Bridge.app` on macOS ([`ADR-0002`](docs/adr/0002-unified-macos-bridge-app.md)) or `systemd --user` on Linux.
- `agent-watch-relay`: static Linux binary on the VPS. It owns state aggregation, history storage, push, pairing and auth. History lives on the relay so the watch can read it while the host sleeps.

### 1.4 Outbound relay, no VPN
- Watches must **never** require Tailscale, a VPN or a LAN IP.
- The bridge dials **outbound** to the relay; watches use HTTPS + SSE on the relay. No inbound ports on the host.

### 1.5 Clients: Android (phone + Wear OS) active; watchOS stopped/legacy
- **Android (`:mobile` phone and `:app` Wear OS) are the active clients.**
- **watchOS (`watchos-app/`) is STOPPED / LEGACY:** frozen in place, not synced on contract changes, and never blocks a phase or release.

### 1.6 Scope
- **No terminal emulator or SSH client** (Moshi covers that).
- **Phone-first messaging + wrist-first glanceability:** the Android phone app (`:mobile`) is the primary daily client (WhatsApp-style chat UI, voice dictation, inline MD3 approvals, peer messages, remote session launching, settings); the Wear OS app (`:app`) provides wrist-first glanceable status, one-tap approvals, quick dictation, complications and tiles.
- **A phone app is a first-class relay client**, never a watch companion: Wear OS already reaches the relay through the phone's Bluetooth connection.
- **No APNs** until a paid Apple Developer account exists; watchOS alerts go through ntfy.

---

## 2. Directory Layout

```
agent-watch/                      # the Go module keeps its old name, github.com/gabrielmarcano/agent-monitor
├── go.mod · go.sum · Makefile    # build, test, configure and deploy targets
├── agent-watch.env.example       # the one deployment config file, documented; the real agent-watch.env is git-ignored (secret)
├── VERSIONS                      # component versions
├── .github/workflows/            # CI and releases
├── cmd/
│   ├── bridge/                   # host daemon, CLI, and macOS app (cmd/bridge/macos/)
│   └── relay/                    # VPS relay and its CLI
├── pkg/
│   ├── model/                    # shared contracts: state, API DTOs, wire envelopes
│   ├── herdr/                    # socket client — agent-agnostic
│   ├── herdrtest/                # fake herdr socket for tests
│   ├── agents/                   # agent adapters, generic included (+ testdata/)
│   ├── bridge/                   # bridge core: engine, command executor, config, status file
│   ├── buildinfo/                # version + commit stamped into the binaries
│   ├── relayclient/              # bridge side of the WSS link
│   ├── relay/                    # relay server: hub, api, sse, auth, store
│   └── push/                     # Dispatcher (a relay.Notifier) and senders: FCM v1 (Android/Wear OS), ntfy (legacy watchOS)
├── deploy/
│   └── relay/                    # systemd unit, env/proxy examples, deploy.sh, Dockerfile, README.md (operations)
├── tools/config/                 # awenv.sh: agent-watch.env reader for the Makefile and deploy.sh (+ test_awenv.sh)
├── tools/guards/                 # guard implementation (hooks, pre-commit)
├── android/                      # Android clients: :core (shared Kotlin data layer), :app (Wear OS), :mobile (phone)
└── watchos-app/                  # STOPPED / LEGACY watchOS client (Swift)
```

---

## 3. Secrets

- **Never commit credentials:**
  - `firebase-service-account.json`, `google-services.json`
  - host tokens, device tokens, pairing codes
  - ntfy topics and tokens
  - Cloudflare tokens, SSH keys
  - `.env` files and the bridge `config.toml`
  - `agent-watch.env` (only `agent-watch.env.example` is committed)
- **Never read, print or write `agent-watch.env`.** The owner creates it with `make config`. Tools take secrets from it directly (`configure --env-file`, `deploy.sh --sync-env`), never through argv, logs or output.
- **Never log** tokens, `Authorization` headers, prompt text or transcript content; log lengths and ids.
- **Tokens travel only in the `Authorization` header**, never in URLs or query strings (they end up in proxy logs).
- **`******` where a credential-like string would be** (e.g. an `Authorization` header value) is your tool masking it on display; the file is fine. Don't "fix" it.
- **Personal deployment details** (the owner's domain, SSH target, IPs, device ids, project names) never go into tracked files: use placeholders such as `relay.<domain>`.
- **Deploys and the owner's machines (the owner's decision):** agents may deploy the relay, run commands on the VPS over SSH, and roll it back whenever their task needs it, and **must say so in their report** (and update `docs/STATUS.md` "Deployed"). "Deployed" names commits on `main`: PRs are squash-merged, so a branch commit never reaches `main`. A binary built from a branch (to try it before merging) is rebuilt and deployed again from `main` right after its PR merges, and "Deployed" is updated to `main`'s commit; until then, keep the branch. **Post-deploy hygiene (mandatory):** commit `VERSIONS` *before* running `deploy.sh` or `publish-android.sh` (both refuse a dirty tree), immediately commit the `docs/STATUS.md` "Deployed" update right after a deploy succeeds, and push `main` when the owner asked to ship/deploy (with `AW_OWNER_APPROVED_PUSH=1`) so the next task never starts on uncommitted or unpushed deploy artifacts. Still the owner's: `hc server stop` / `hc server restart` and `hc update` (the guards refuse them; they end or restart his sessions), Cloudflare dashboard changes, revoking his watch, rebooting the host, and pausing shared infrastructure such as the proxy container.
- The security design (hashed tokens, pairing limits, the bridge's checks before pressing keys) is described in [`docs/GUIDE.md` § Security Model](docs/GUIDE.md#security-model); the rules that implement it are in `relay-security.md` and `herdr-integration.md`.

---

## 4. Area Rules

Each rule's first lines say what it applies to.

- [`herdr-integration.md`](.agents/rules/herdr-integration.md): herdr safety, protocol and the bridge's commands
- [`contracts.md`](.agents/rules/contracts.md): JSON shapes and their copies
- [`go-backend.md`](.agents/rules/go-backend.md): Go conventions and checks
- [`agent-adapters.md`](.agents/rules/agent-adapters.md): `pkg/agents`
- [`relay-security.md`](.agents/rules/relay-security.md): the relay, push and deploy
- [`android.md`](.agents/rules/android.md): the Android clients (Wear OS `:app` and phone `:mobile`)
- [`watchos.md`](.agents/rules/watchos.md): the watchOS app

How they load:
- **Antigravity CLI:** by each file's `trigger`/`glob` frontmatter.
- **OpenCode:** all of them, through `opencode.json`.
- **Claude Code:** through `.claude/rules` (a link to `.agents/rules`): a rule with `paths:` in its frontmatter loads when you work on matching files, the others always. Skills reach it through `.claude/skills` (a link to `.agents/skills`).
- **Any other agent:** read the ones for the files you touch.

---

## 5. Guards, Git and Language

- **Guards:** one implementation (`tools/guards/guards.py`), wired into the agent tools and the git pre-commit hook. Which tools load which guards, what they block and how to set them up: [`tools/guards/README.md`](tools/guards/README.md). If a guard blocks you, its message says the legitimate way forward: take it, or stop and tell the owner; never work around it.
- **A tool with only the pre-commit hook** (that README lists which) has nothing stopping it from sending input to the owner's herdr panes, so `herdr-integration.md` § Safety is entirely on it.
- **The working tree is shared with other sessions:**
  - at task start, check `git status --short` and `git status -sb` so leftover uncommitted edits or unpushed post-deploy commits are spotted early (and never silently folded into your commit);
  - commit only the paths you changed, by name (never `git add -A`, `-u` or `.`, nor `git commit -a`);
  - never `git commit --amend` or `--no-verify`;
  - commit after each verified step (grouped logically by concern), so other sessions don't overwrite your work and deploy scripts never hit a dirty tree;
  - never `git push` unless the owner asks (or asked to ship/deploy/release on `main`, using `AW_OWNER_APPROVED_PUSH=1` after verification passes).
- **English only, everywhere:** code, comments, docs, commit messages, branch names, PR and issue titles, descriptions and comments, and release notes, whatever language the owner writes to you in. Non-English text is allowed only as test data (e.g. multi-byte input).

---

## 6. Before Claiming Done

1. The checks of every area rule you touched pass (Go: `go-backend.md` § Before claiming done; Android: `android.md`'s build line).
2. No legacy reference (§1.1) came back.
3. If you changed `tools/guards/`, `.agents/hooks.json`, `.opencode/`, `.claude/settings.json` or `.githooks/`: `bash tools/guards/test_guards.sh`.
4. Every fact you changed is changed in its home (§0), and no copy of it is left elsewhere.
5. `docs/STATUS.md` is up to date: your phase's state, and the open items you closed or found.
6. Nothing is left behind: no uncommitted scratch files, version bumps, `docs/STATUS.md` edits, or secrets; only your own paths committed, and `origin/main` pushed whenever you deployed or shipped on `main`.
