# Contracts Reference (source of truth for every JSON shape)

Every JSON object that crosses a process boundary is defined here.

- **The shapes the watch sends or receives (§1–§2)** must match this file exactly in the Go structs (`pkg/model/`), the Kotlin models (`android/`) and the Swift models (`watchos-app/`; the watchOS app's state: `docs/STATUS.md`). To change one, follow the `schema-sync` skill: it lists every copy.
- **§3** exists only in Go (`pkg/model/wire.go`). **§4**'s data keys are parsed by the shared Android `:core` layer (`android/core/src/main/java/com/gabriel/agentwatch/network/PushMessages.kt`). **§5** is the relay's environment and data dir. **§6** (the bridge's config, local files and CLI output) is defined in `pkg/bridge` and `cmd/bridge`, not in `pkg/model`.

**Conventions (apply everywhere):**
- JSON keys are `snake_case`.
- Timestamps are RFC 3339 in UTC, e.g. `2026-09-23T17:04:05Z`. In Go, produce them with `model.Now()`.
- Optional fields use `omitempty` in Go and are nullable in the clients.
- Unknown JSON fields must be **ignored** by every decoder, never rejected. This lets the relay add fields without breaking old watches.
- IDs are opaque strings. Never parse them.

---

## 1. Agent state (`pkg/model/agent.go`)

### 1.1 `AgentStatus`

Herdr's enum, copied verbatim. Never rename, never remap, never add values.

| Value | Meaning |
|---|---|
| `idle` | Agent waits for a prompt |
| `working` | Agent is processing |
| `blocked` | Agent waits for the user to answer a menu (permission, question, plan approval) |
| `done` | Agent finished a turn and nobody has looked at it yet |
| `unknown` | Herdr cannot tell |

**Severity order** (used for the `agents` order, §1.5, and by the watch's list, complication and tile): `blocked > done > working > idle > unknown`.

### 1.2 `AgentState`

```go
type AgentState struct {
    PaneID         string         `json:"pane_id"`
    Host           string         `json:"host,omitempty"`
    ParentPaneID   string         `json:"parent_pane_id,omitempty"`
    Agent          string         `json:"agent"`
    Label          string         `json:"label"`
    Name           string         `json:"name,omitempty"`
    Title          string         `json:"title,omitempty"`
    CWD            string         `json:"cwd,omitempty"`
    WorkspaceID    string         `json:"workspace_id"`
    Workspace      string         `json:"workspace,omitempty"`
    Status         AgentStatus    `json:"status"`
    Focused        bool           `json:"focused"`
    StateChangeSeq uint64         `json:"state_change_seq"`
    Prompt         *PendingPrompt `json:"prompt,omitempty"`
    BackgroundAgents int          `json:"background_agents,omitempty"`
    BackgroundShells int          `json:"background_shells,omitempty"`
    BackgroundMonitors int        `json:"background_monitors,omitempty"`
    Model          string         `json:"model,omitempty"`
    Effort         string         `json:"effort,omitempty"`
    Steps          []AgentStep    `json:"steps,omitempty"`
    UpdatedAt      string         `json:"updated_at"`
}

type StepStatus string

const (
    StepPending    StepStatus = "pending"
    StepInProgress StepStatus = "in_progress"
    StepDone       StepStatus = "done"
    StepSkipped    StepStatus = "skipped"
    StepFailed     StepStatus = "failed"
)

type AgentStep struct {
    Title  string     `json:"title"`
    Status StepStatus `json:"status"`
}
```

| Field | Source (bridge side) | Rule |
|---|---|---|
| `pane_id` | herdr-core `address` (`t2`, `t26`, …) | Unique only within one host: every core numbers its own terminals alike, so the key is `(host, pane_id)`. An older host's ids look like `w5:pAW` and need percent-encoding in a path (§2) |
| `host` | **relay** | The id of the host whose connection sent the agent (§1.6), stamped by the relay from the connection's host token. The bridge leaves it empty. Clients key an agent by `(host, pane_id)`; an older relay omits it (one host) |
| `parent_pane_id` | herdr-core `parent` | The parent terminal's `pane_id` on the same host when this agent was spawned as a sub-session (`hc run --bg` child or pane with `parent`), otherwise omitted |
| `agent` | the id `pkg/herdr` derives for the pane (`status.app`, else the foreground process) | Lowercase id: `claude`, `agy`, `opencode`, `codex`, … Never empty: a terminal that names no agent is not tracked (the relay gets `agent_removed`) |
| `label` | computed | The name the owner gave, first non-empty of: herdr-core `name`; the tab's label from `labels["where"]` (never a bare number); `title`; `basename(cwd)`; `pane_id`. Agents that share a tab share its label |
| `name` | herdr-core `name` | Explicit terminal name or slug if set, otherwise omitted |
| `title` | herdr-core `title`, through the adapter's `TaskTitle` | The agent's own task title (e.g. the one Claude Code sets); omitted when empty or when it only names the program (`OpenCode`, `agy --conversation …`) |
| `cwd` | herdr-core `foreground.cwd`, else `cwd` | Omit if both are empty |
| `workspace_id` | herdr-core `labels["herdr.space"]` | Opaque workspace ID (`sp…`) |
| `workspace` | `labels["where"]`'s first part, else `labels["herdr.workspace_label"]` | Human workspace name (e.g. `my-project`), otherwise omitted |
| `status` | herdr-core `status.state`, with `error` published as `unknown` | |
| `focused` | **nobody** | Always `false`: herdr-core reports no focus. Kept in the shape so older clients and the Wear OS tile need no branch |
| `state_change_seq` | `status_ms + turn` when the core reports `status_ms`, else `turn` | Used as the optimistic-concurrency token for commands |
| `prompt` | parsed by the adapter | Present **only** when `status == "blocked"`, otherwise omitted |
| `background_agents` | the adapter's turn-end reader (Claude only: `agents.md` §3.4) | The background agents (sub-agents) the agent's last turn left running, **while the agent only waits on them**: its turn has ended, no newer turn has started, and herdr still reports `working`. Present **only** with `status == "working"` and a count > 0, otherwise omitted (0). Refreshed by the bridge's periodic turn check, so it can lag up to that interval (`agents.md` §1). Clients show such an agent as done with the count; `status` stays herdr's |
| `background_shells` | the adapter's background-task reader (Claude only: `agents.md` §3.4) | The shell commands the agent still runs in the background, by its transcript. Informational: present with any status when the count is > 0, otherwise omitted (0); `status` stays herdr's, and clients do not show the agent as done for it. Read again on each `working` → `done`/`idle` transition and by the periodic turn check while `working`. A task stopped from the agent's own UI leaves no record and keeps counting until the agent's next turn moves it out of the read |
| `background_monitors` | the same reader | The monitors (background watches that report events) the agent still runs; same rules as `background_shells` |
| `model` | adapter (`ScreenModel`, `ArgvModel`, or transcript) | Display name or id of the active model when known (e.g. `Gemini 4 Neon`, `Opus 5.5`), otherwise omitted |
| `effort` | the same | Active reasoning effort level when known (`low`, `medium`, `high`, `xhigh`, `max`), otherwise omitted |
| `steps` | adapter's working-turn observer (`agy` `update_steps`) | Ordered task plan steps the agent publishes while working on the current turn (`title`, `status`: `pending` / `in_progress` / `done` / `skipped` / `failed`; at most 12). Present only while `status == "working"` (or `"blocked"` mid-turn) when non-empty, otherwise omitted; cleared when the turn finishes |
| `updated_at` | bridge clock | Set each time the bridge rebuilds the state from a herdr change, publishes a newly parsed prompt, a new `background_agents`, a new task count, new `steps`, or a new `model`/`effort`; a workspace rename alone does not change it |

**Example:**

```json
{
  "pane_id": "w5:pAE",
  "host": "main",
  "agent": "claude",
  "label": "my-app",
  "name": "my-app",
  "title": "Fix the login loop",
  "cwd": "/Users/me/Code/app",
  "workspace_id": "w5",
  "workspace": "work",
  "status": "blocked",
  "focused": false,
  "state_change_seq": 334,
  "prompt": {
    "kind": "permission",
    "title": "Bash command",
    "detail": "go test ./...",
    "options": [
      { "id": "opt-1", "label": "Yes", "role": "allow_once" },
      { "id": "opt-2", "label": "Yes, and don't ask again for go test commands", "role": "allow_always" },
      { "id": "opt-3", "label": "No, and tell Claude what to do differently", "role": "deny" }
    ],
    "fingerprint": "fd6ff7388739252d"
  },
  "updated_at": "2026-09-23T17:04:05Z"
}
```

A Claude agent whose turn ended while two of its background agents still run (only the fields that differ):

```json
{ "status": "working", "background_agents": 2 }
```

A Claude agent whose turn ended with a background shell and a monitor still running (herdr reports it `done`):

```json
{ "status": "done", "background_shells": 1, "background_monitors": 1 }
```

The `fingerprint` above is the real `model.Fingerprint` of this prompt (§1.3); `TestFingerprintKnownAnswers` in `pkg/agents` checks it. The golden file `pkg/model/testdata/agent_state.json` carries the same value.

The example's `pane_id` and `workspace_id` keep the older `w5:pAE` / `w5` shape because it is that golden file's test vector; a herdr-core address is `t2` and its space id `sp0123…` (§1.2).

### 1.3 `PendingPrompt` and `PromptOption`

```go
type PromptKind string

const (
    PromptPermission PromptKind = "permission" // allow/deny style menu (including workspace trust)
    PromptQuestion   PromptKind = "question"   // multiple choice (AskUserQuestion, plan approval, …)
    PromptAuth       PromptKind = "auth"       // sign-in challenge (login method selector, OAuth URL + code paste, …)
    PromptUnknown    PromptKind = "unknown"    // could not parse; RawTail is set
)

type OptionRole string

const (
    RoleAllowOnce   OptionRole = "allow_once"
    RoleAllowAlways OptionRole = "allow_always"
    RoleDeny        OptionRole = "deny"
    RoleChoice      OptionRole = "choice"
)

type PromptOption struct {
    ID          string     `json:"id"`
    Label       string     `json:"label"`
    Description string     `json:"description,omitempty"` // lines printed under the label, if any
    Role        OptionRole `json:"role"`
    Selected    bool       `json:"selected,omitempty"`    // true when currently selected or pre-checked
}

type PendingPrompt struct {
    Kind        PromptKind     `json:"kind"`
    Title       string         `json:"title"`
    Detail      string         `json:"detail,omitempty"`
    Options     []PromptOption `json:"options"`
    Fingerprint string         `json:"fingerprint"`
    RawTail     string         `json:"raw_tail,omitempty"`
    MultiSelect bool           `json:"multi_select,omitempty"` // true when multiple options may be toggled and submitted together via option_ids
    Step        string         `json:"step,omitempty"`         // optional step indicator for multi-step prompts (e.g. "2 of 4")
    Steps       []AgentStep    `json:"steps,omitempty"`        // optional ordered wizard steps/tabs ("done" | "in_progress" | "pending")
    CanGoBack   bool           `json:"can_go_back,omitempty"`  // true when the prompt supports stepping back via AnswerRequest.navigate = "back"
    AuthURL     string         `json:"auth_url,omitempty"`     // unwrapped sign-in URL for auth prompts
    AcceptsText bool           `json:"accepts_text,omitempty"` // true when the prompt accepts text input via AnswerRequest.text (auth codes/keys only)
}
```

**Rules:**
- **`kind` is decided by the roles** (unless the adapter explicitly sets `auth` for a sign-in screen):
  - `permission` if at least one option is `allow_once` or `allow_always` **and** at least one is `deny` (including workspace trust prompts).
  - `question` if options were parsed but that condition fails.
  - `auth` when the adapter parses a sign-in challenge (may have selectable `options`, an unwrapped `auth_url`, `accepts_text: true`, or none of those for a local-browser loopback wait).
  - `unknown` if nothing could be parsed.
- **`id` is `opt-<n>`**, where `<n>` is the number printed in the menu. If the menu has no numbers, `<n>` is the 1-based position.
- **`options` is never null.** For `unknown` (and text-only `auth` steps) it is an empty array `[]`.
- **`raw_tail` is set only for `unknown`.** It holds the last 12 non-empty lines of the visible screen, each trimmed of trailing spaces.
- **`multi_select` and `selected`:** when `multi_select` is `true`, clients let the user toggle multiple options locally (pre-populated from `selected`) and submit the chosen ids together via `AnswerRequest.option_ids`.
- **`step`, `steps`, and `can_go_back`:** optional multi-step wizard metadata parsed from a tab bar or review screen (`step`: concise string such as `"2 of 4"`; `steps`: ordered tab list reusing `AgentStep` with `done` / `in_progress` / `pending`; `can_go_back`: `true` when stepping back with `AnswerRequest.navigate = "back"` is supported on the current screen).
- **`auth_url` and `accepts_text`:** set only on `auth` prompts. `auth_url` is the line-unwrapped OAuth URL the user can open in their phone browser; `accepts_text: true` signals that the bridge accepts `AnswerRequest.text` (authorization code / API key) while blocked, gated by live screen re-parse and `fingerprint`.
- **`label` and `description`:** `label` is the option's first line; `description` holds the lines printed under it (the description Claude and OpenCode questions show for each answer, or the rest of a label that wrapped), joined with spaces. It is omitted when there are none. An option's **text** is `label`, plus a space and `description` when present: roles are derived from the text (a "don't ask again" on the second line still makes `allow_always`). Exception: OpenCode's buttons have fixed roles (agents.md §5.1).
- **Options the watch cannot answer are left out**: a free-text entry (Claude's "Type something.", OpenCode's "Type your own answer") opens a text field that keys cannot fill. The other options keep their ids.
- **`fingerprint`** is the first 16 hex characters of `sha256(kind + "\n" + title + "\n" + detail + "\n" + text_1 + "\n" + … + text_n)`, with each option's text as defined above. It lets the bridge detect that the menu on screen changed between display and tap.
- **Keys are never part of this object.** The bridge keeps the option → keys map privately.

### 1.4 `HistoryItem`

```go
type QuerySender struct {
    Kind   string `json:"kind"`              // "agent" | "system"
    PaneID string `json:"pane_id,omitempty"` // sender pane address on the machine (e.g. "t7")
    Host   string `json:"host,omitempty"`    // sender host when cross-machine (e.g. "home")
    Label  string `json:"label,omitempty"`   // human-readable sender name (e.g. "review")
}

type HistoryItem struct {
    ID           string       `json:"id"`
    PaneID       string       `json:"pane_id"`
    Host         string       `json:"host,omitempty"`
    Agent        string       `json:"agent"`
    Label        string       `json:"label"`
    Query        string       `json:"query,omitempty"`
    QuerySender  *QuerySender `json:"query_sender,omitempty"`
    Response     string       `json:"response"`
    ResponseKind string       `json:"response_kind,omitempty"` // "" (agent reply) | "system" | "error"
    Source       string       `json:"source"`                  // "transcript" | "screen"
    AskedAt      string       `json:"asked_at,omitempty"`
    CompletedAt  string       `json:"completed_at"`
}
```

- **`id`** is the first 16 hex characters of `sha256(pane_id + "\n" + session_value + "\n" + query + "\n" + response)`. It is deterministic, so a resent item deduplicates on the relay, which keeps history per `(host, pane_id)`.
- **`host`**: as in `AgentState` (§1.2), stamped by the relay.
- **`query_sender`**: omitted when the owner typed the message. Set when `query` was delivered as a peer message from another agent (`kind = "agent"`, parsed from `<hc from="…">`) or a system notification (`kind = "system"`). `query` holds the clean unwrapped text. When `pane_id` is set and `host` is omitted, clients resolve the sender on the same host as the `HistoryItem`.
- **`asked_at`** is when the user sent the query, RFC 3339 UTC, as the agent's transcript records it. Omitted when the source cannot tell (a screen capture, or a relay that predates the field): clients then fall back to `completed_at` for where the turn sits in the conversation.
- **`completed_at`** is when the turn finished, from the transcript when it records it (`turn_duration` in Claude, the response step's time elsewhere), else when the bridge captured it (a screen capture, a transcript without a timestamp).
- **`response`** is truncated to 65 536 bytes (`model.MaxResponseBytes`; why that bound: its comment) on a UTF-8 boundary, with `\n\n…[truncated]` appended when cut.
- **`response_kind`**: omitted for normal agent replies. Set to `"error"` when the turn ended with a provider/API/network/auth error (e.g. Claude `isApiErrorMessage`, Agy `ERROR_MESSAGE` / `PLANNER_RESPONSE` error, OpenCode non-aborted error finish), or `"system"` for automated system notices. Clients render these as centered notice pills rather than assistant reply bubbles.
- **`source`:**
  - `"transcript"` means `response` is the agent's own markdown.
  - `"screen"` means `response` is plain terminal text, so clients must not render it as markdown. One exception: a table the agent drew with box characters arrives as a markdown pipe table (header, `| --- |` separator, one line per row), and clients render those lines as a table (agents.md §6).

### 1.5 `AgentsSnapshot`

```go
type AgentsSnapshot struct {
    HostOnline  bool            `json:"host_online"`
    HerdrOnline bool            `json:"herdr_online"`
    Hosts       []HostInfo      `json:"hosts,omitempty"`
    Agents      []AgentState    `json:"agents"`
    Messages    []MessageStatus `json:"messages,omitempty"`
    GeneratedAt string          `json:"generated_at"`
}
```

- **`agents` order:** by severity (see 1.1), then `label` ascending, every host's agents in one list. It is never null.
- **`hosts`:** every host the relay knows (§1.6), in that order; omitted only by a relay that predates hosts. A client shows one page per host, its agents being those with the same `host`.
- **`host_online`:** at least one host is connected. `false`: no bridge is connected; `agents` is then the last known list, and clients grey it out.
- **`herdr_online`:** every connected host reaches its herdr (`false` with no host connected). With one host, both flags mean what they always did; a client that reads `hosts` uses each host's own flags instead.

### 1.6 `HostInfo`

```go
type HostInfo struct {
    ID          string `json:"id"`
    Name        string `json:"name"`
    Online      bool   `json:"online"`
    HerdrOnline bool   `json:"herdr_online"`
}
```

- **`id`:** `[a-z0-9-]{1,32}`, chosen by the owner when the host is registered on the relay, stable. It is what `host` holds in §1.2 and §1.4, and the `{host}` of §2.1's paths.
- **`name`:** what clients show (e.g. `Mac`); the `id` when none was given.
- **`online`:** the host's bridge is connected. `false`: its agents are the last known ones; clients grey that host's page.
- **`herdr_online`:** the bridge is connected and reaches its herdr. `false` whenever `online` is.
- **Order:** by `name`, then `id`.

### 1.7 `MessageStatus`

Tracks asynchronous prompt delivery across the relay → bridge → agent-session hops without carrying prompt text. Included in `AgentsSnapshot.messages` (recent/active deliveries, bounded to 10 minutes / 200 entries) and streamed over SSE as `message_status` (§2.3).

```go
type MessageDeliveryStatus string

const (
    MessageStatusAccepted  MessageDeliveryStatus = "accepted"  // relay accepted; awaiting agent session delivery
    MessageStatusDelivered MessageDeliveryStatus = "delivered" // bridge + herdr-core confirmed arrival on agent session
    MessageStatusFailed    MessageDeliveryStatus = "failed"    // bridge or relay rejected delivery (error_code set)
)

type MessageStatus struct {
    ID          string                `json:"id"`
    Host        string                `json:"host,omitempty"`
    PaneID      string                `json:"pane_id"`
    Status      MessageDeliveryStatus `json:"status"` // "accepted" | "delivered" | "failed"
    ErrorCode   string                `json:"error_code,omitempty"`
    Error       string                `json:"error,omitempty"`
    CreatedAt   string                `json:"created_at"`
    UpdatedAt   string                `json:"updated_at"`
    DeliveredAt string                `json:"delivered_at,omitempty"`
}
```

- **State progression:** strictly monotonic (`accepted` → `delivered` or `failed`). Clients never downgrade a terminal status (`delivered`/`failed`) back to `accepted`.
- **Idempotency:** `id` is the client's `client_message_id` (or a relay-generated id when omitted). Re-submitting the same `client_message_id` for the same `(host, pane_id)` returns the existing status without dispatching a duplicate prompt.
- **Offline host hold:** when `async: true` arrives while the target host's bridge is temporarily offline, the relay holds the prompt in `accepted` for up to 5 minutes (`maxHeldPerPane = 10`, else `429 rate_limited`). When the host reconnects and reports `herdr_online`, the relay dispatches it using the original `expected_seq` (so the bridge still rejects if the pane changed, closed, or became `blocked`). If the host does not reconnect in time (or is revoked), the relay transitions it to `failed` with `error_code = "host_offline"`.

---

## 2. Watch-facing HTTP API (`pkg/model/api.go`)

Base URL: `https://relay.<domain>`. All paths are prefixed with `/v1`.

**Authentication:**

| Caller | Header |
|---|---|
| Watch or phone (every endpoint except `POST /v1/pair` and `GET /v1/healthz`) | `Authorization: Bearer <device_token>` |
| Bridge (`/v1/host` WebSocket and `/v1/host/*`) | `Authorization: Bearer <host_token>` |

Never accept a token in the query string.

**`{pane_id}` in paths is percent-encoded by clients** (`w5:pAW` → `w5%3ApAW`; a herdr-core address such as `t2` needs none). In Go, read it with `r.PathValue("pane_id")`, which returns it decoded.

### 2.1 Endpoints

| Method + path | Auth | Request body | Success response |
|---|---|---|---|
| `POST /v1/pair` | none (rate-limited) | `PairRequest` | `200 PairResponse` |
| `POST /v1/host/pair-code` | host | — | `200 PairCodeResponse` |
| `GET /v1/host/status` | host | — | `200 HostStatusResponse` |
| `GET /v1/agents` | device | — | `200 AgentsSnapshot` |
| `GET /v1/events` | device | — | `200 text/event-stream` (see 2.3) |
| `GET /v1/history?host=&pane_id=&limit=` | device | — | `200 HistoryResponse` |
| `POST /v1/hosts/{host}/agents/{pane_id}/prompt` | device | `PromptRequest` | `200` (sync) or `202` (`async: true`) `CommandResponse` |
| `POST /v1/hosts/{host}/agents/{pane_id}/answer` | device | `AnswerRequest` | `200 CommandResponse` |
| `POST /v1/hosts/{host}/agents/{pane_id}/cancel` | device | `CancelRequest` | `200 CommandResponse` |
| `POST /v1/hosts/{host}/agents/{pane_id}/model` | device | `SetModelRequest` | `200 CommandResponse` |
| `GET /v1/hosts/{host}/sessions/options` | device | — | `200 SessionOptionsResponse` |
| `GET /v1/hosts/{host}/folders?path=` | device | — | `200 FolderListResponse` |
| `POST /v1/hosts/{host}/sessions` | device | `SessionCreateRequest` | `200 SessionCreated` |
| `POST /v1/agents/{pane_id}/prompt` | device | `PromptRequest` | `200 CommandResponse` |
| `POST /v1/agents/{pane_id}/answer` | device | `AnswerRequest` | `200 CommandResponse` |
| `POST /v1/agents/{pane_id}/cancel` | device | `CancelRequest` | `200 CommandResponse` |
| `POST /v1/agents/{pane_id}/model` | device | `SetModelRequest` | `200 CommandResponse` |
| `POST /v1/push/register` | device | `PushRegisterRequest` | `200 CommandResponse` |
| `GET /v1/updates/{app}` | device | — | `200 UpdateInfo` |
| `GET /v1/updates/{app}/apk` | device | — | `200 application/vnd.android.package-archive` |
| `POST /v1/bug-reports` | device | `multipart/form-data` (`note`, `context`, `attachment` ×0–3) | `201 BugReportResponse` |
| `GET /v1/healthz` | none | — | `200 {"ok":true}` |

**Commands name the host.** A client that has `host` on the agent uses the `/v1/hosts/{host}/…` paths. The older `/v1/agents/{pane_id}/…` paths stay for clients that predate hosts: the relay sends the command to the one connected host whose agents include `pane_id`, and answers `409 host_required` when several connected hosts do. When no connected host does, it answers `host_offline` if an offline host's agents include it (an offline host's agents stay listed), `unknown_pane` otherwise.

`GET /v1/history` parameters:
- `host` and `pane_id` are optional. Without `pane_id`, the response mixes all panes (of `host`, when given). `pane_id` without `host` matches that pane on every host.
- `limit` defaults to 20, maximum 200. A missing, invalid or ≤ 0 value means 20.
- Items are sorted newest first.

**History retention** (`pkg/relay/store.go`): the relay keeps at most 100 items per pane (per `(host, pane_id)`) and 500 in total (the oldest go first), and, each time a history item arrives, drops every pane whose newest item is older than 30 days. So a request with `pane_id` never returns more than 100.

**New sessions** (`POST /v1/hosts/{host}/sessions`, `GET …/sessions/options`, `GET …/folders`):

- The bridge starts a session only for a `kind` in its `session_kinds` (§6) and a `cwd` inside one of its `session_roots`; otherwise it answers `not_allowed`, which the relay returns as `403 not_allowed`. With no `session_roots` configured, session creation is off on that host (`roots` is empty in the options).
- One herdr workspace per folder: the bridge reuses the workspace that already has a pane in `cwd`, else creates one labelled with the folder's name. Each session starts one agent in its own terminal, in that workspace and a tab of its own (the labels `herdr.space` and `where` make `Herdr.app` adopt it and assign `herdr.tab`), under a herdr-core terminal name unique across the host. `terminal.run` has no focus argument, so nothing on the host changes what the person is looking at.
- `label` names the tab and the agent; default: the folder's name. When that name is already used in the workspace, the bridge appends ` 2`, ` 3`, … and returns the name it used.
- **Never retry a create that timed out:** the session may exist. The budgets nest from the inside out: bridge 35 s < relay 40 s < phone 45 s (a `timeout` means the bridge has already given up). Inside the bridge's 35 s, the `terminal.run` call gets 27 s (`agentStartTimeoutMS` 25 s, its budget for the agent to become interactive, plus the calls around it).
- `GET …/folders` without `path` lists the roots themselves (`path` is `""` and `entries` are the roots). A `path` must be equal to or under a root (symlinks resolved), else `not_allowed`. Only directories are listed, sorted by name, at most 500 (`truncated: true` when there are more); unreadable entries are skipped. `parent` is empty at a root.
- These three endpoints need the host connected and its herdr reachable: `host_offline` / `herdr_offline`. They take the normal 7 s relay budget, except `POST …/sessions` (40 s).

**Pairing limits** (`pkg/relay/auth.go`): a code lives 5 minutes and works once; at most 3 codes are active (a new one evicts the oldest). `POST /v1/pair` allows 5 attempts per client IP and 20 in total per 10 minutes, and counts every attempt it lets through, successful ones included; past that it answers `429 rate_limited`.

**Android updates** (`GET /v1/updates/{app}` and `…/apk`):

- `{app}` is the closed set `phone` or `watch`; any other value is `400 invalid_request`.
- The metadata comes from `<AW_UPDATE_DIR>/<app>.json` (§5). With no file, or no such build, the relay answers `404 update_not_available`.
- The APK response is the file that JSON names, with `Content-Type: application/vnd.android.package-archive`, `Content-Disposition: attachment` and `Cache-Control: no-store`. The relay checks that the file's size matches the metadata before serving it.
- Clients compare `version_code` with their own `BuildConfig.VERSION_CODE`, download only when it is greater, verify `sha256` and `size`, and let Android verify the APK's signer. A different signer cannot install over the existing app.
- Both endpoints use the normal device token in `Authorization`; the phone and the watch download their own app. No token appears in a URL.

**Bug reports** (`POST /v1/bug-reports`):

- Internal mobile diagnostic intake (`GLOSSARY.md` — **Bug report**), authenticated with the normal device token in `Authorization`.
- `multipart/form-data`, capped at **25 MiB** total:
  - `note` (optional text, ≤ 4 000 characters),
  - `context` (optional JSON blob, ≤ 256 KiB; active screen, app/OS version, connection state, active `AgentState`, recent history, pending messages — never auth tokens),
  - `attachment` (0–3 file parts; allowed MIME types: `image/jpeg`, `image/png`, `image/webp`, `video/mp4`, `video/webm`).
- At least one of `note` (non-blank) or `attachment` (≥ 1) is required; otherwise `400 invalid_request`.
- Stored privately under `<AW_DATA_DIR>/reports/<YYYYMMDDTHHMMSSZ>-<id>/` (`0700` dir, `0600` files, never served over HTTP). The relay keeps the newest **50** reports and prunes older ones.

### 2.2 Bodies

```go
type PairRequest struct {
    Code       string `json:"code"`        // 6 digits
    DeviceName string `json:"device_name"` // e.g. "Pixel Watch 2"
}
type PairResponse struct {
    DeviceID    string `json:"device_id"`
    DeviceToken string `json:"device_token"` // 64 hex chars; shown once, stored hashed
}
type PairCodeResponse struct {
    Code      string `json:"code"`
    ExpiresAt string `json:"expires_at"` // now + 5 minutes
}
type HostStatusResponse struct {
    Host        string `json:"host,omitempty"` // the calling host's id (§1.6)
    HostOnline  bool   `json:"host_online"`    // the calling host
    HerdrOnline bool   `json:"herdr_online"`   // the calling host
    Devices     int    `json:"devices"`        // every paired device (devices are not per host)
    Agents      int    `json:"agents"`         // the calling host's agents
}
type HistoryResponse struct {
    Items []HistoryItem `json:"items"`
}
type PromptRequest struct {
    Text            string `json:"text"`                       // 1..4000 characters (Unicode code points, not bytes)
    ExpectedSeq     uint64 `json:"expected_seq"`
    ClientMessageID string `json:"client_message_id,omitempty"` // optional opaque idempotency key (<= 64 chars)
    Async           bool   `json:"async,omitempty"`             // true: return 202 Accepted immediately and stream message_status via SSE
}
type AnswerRequest struct {
    OptionID    string   `json:"option_id,omitempty"`  // single-option answer
    OptionIDs   []string `json:"option_ids,omitempty"` // multi_select checkbox answer (atomic toggle + submit)
    Text        string   `json:"text,omitempty"`       // text input for accepts_text auth prompts (never logged or persisted)
    Navigate    string   `json:"navigate,omitempty"`   // prompt step navigation: "back" (when prompt.can_go_back is true)
    ExpectedSeq uint64   `json:"expected_seq"`
    Fingerprint string   `json:"fingerprint"`
}
type CancelRequest struct {
    ExpectedSeq uint64 `json:"expected_seq"`
    Fingerprint string `json:"fingerprint,omitempty"` // optional: the prompt the watch showed
}
type SetModelRequest struct {
    Model       string `json:"model,omitempty"`  // optional model id from SessionOptionsResponse.Models[kind]
    Effort      string `json:"effort,omitempty"` // optional effort level
    ExpectedSeq uint64 `json:"expected_seq"`
}
type PushRegisterRequest struct {
    Platform       string `json:"platform"`                  // only "fcm" for now
    Token          string `json:"token"`
    SubsessionPush string `json:"subsession_push,omitempty"` // "none" (default) | "blocked" | "all"
}
type ModelOption struct {
    ID      string   `json:"id"`                // opaque model id/slug passed back in SessionCreateRequest.Model
    Label   string   `json:"label"`             // human-readable name shown in the picker
    Efforts []string `json:"efforts,omitempty"` // effort levels valid for this model (empty = fixed or unsupported)
}
type SessionOptionsResponse struct {
    Kinds  []string                 `json:"kinds"`            // agent kinds the bridge may start, in the owner's order
    Roots  []string                 `json:"roots"`            // absolute roots, resolved; empty: session creation is off on this host
    Models map[string][]ModelOption `json:"models,omitempty"` // selectable models per agent kind (omitted when none known)
}
type FolderEntry struct {
    Name string `json:"name"`
    Path string `json:"path"`
}
type FolderListResponse struct {
    Path      string        `json:"path"`             // resolved directory listed; "" when listing the roots
    Parent    string        `json:"parent,omitempty"` // next folder up, when it is still inside a root
    Roots     []string      `json:"roots"`
    Entries   []FolderEntry `json:"entries"` // subdirectories by name; the roots when path is ""
    Truncated bool          `json:"truncated,omitempty"`
}
type SessionCreateRequest struct {
    Kind   string `json:"kind"`
    Cwd    string `json:"cwd"`              // absolute; must be inside a configured root
    Label  string `json:"label,omitempty"`  // tab and agent name; default: the folder's name
    Model  string `json:"model,omitempty"`  // optional model id from SessionOptionsResponse.Models[kind]
    Effort string `json:"effort,omitempty"` // optional effort level for that model
}
type SessionCreated struct {
    Host        string `json:"host,omitempty"` // stamped by the relay
    PaneID      string `json:"pane_id"`
    WorkspaceID string `json:"workspace_id"`
    TabID       string `json:"tab_id"`
    Kind        string `json:"kind"`
    Label       string `json:"label"` // the name actually used, possibly suffixed
}
type UpdateInfo struct {
    App         string `json:"app"`          // "phone" | "watch"
    VersionCode int    `json:"version_code"` // Android versionCode; strictly increases
    VersionName string `json:"version_name"`
    SHA256      string `json:"sha256"` // lowercase hex of the APK
    Size        int64  `json:"size"`   // bytes
}
type CommandResponse struct {
    OK        bool   `json:"ok"`                   // always true on 2xx
    MessageID string `json:"message_id,omitempty"` // set on async prompt tracking
    Status    string `json:"status,omitempty"`     // "accepted" | "delivered" (omitted on sync commands)
}
type ErrorResponse struct {
    Error ErrorBody `json:"error"`
}
type ErrorBody struct {
    Code    string `json:"code"`
    Message string `json:"message"`
}
type BugReportResponse struct {
    ID          string `json:"id"`
    ReceivedAt  string `json:"received_at"`
    Attachments int    `json:"attachments"`
}
```

**Command body fields** (the relay copies them into `CommandMsg`, §3; the bridge re-validates them):

| Field | Bodies | Rule |
|---|---|---|
| `text` | prompt | 1 to 4000 **characters**, counted as Unicode code points after JSON decoding (`é` and `😀` count 1 each), never bytes. Outside that range, or blank (whitespace only) → `invalid_request` (blank text is refused by the bridge). The prompt body may be up to 64 KiB, so 4000 characters fit however the client escapes them |
| `expected_seq` | prompt, answer, cancel | The `state_change_seq` the watch showed. A mismatch → `stale_state` |
| `option_id` | answer | An `id` from `prompt.options`. Not in the current prompt → `unknown_option`. Exactly one of `option_id`, `option_ids`, `text`, or `navigate` must be set |
| `navigate` | answer | Closed set: `"back"`. Steps back to the previous wizard question/screen when `prompt.can_go_back` is `true` (otherwise `prompt_changed`) |
| `fingerprint` | answer (required), cancel (optional) | The `prompt.fingerprint` the watch showed. A mismatch → `prompt_changed`. On cancel, when it is omitted the bridge compares against the prompt it published for `expected_seq` |

**Example** (`POST /v1/agents/t2/cancel`):

```json
{ "expected_seq": 334, "fingerprint": "fd6ff7388739252d" }
```

**Example** (`GET /v1/updates/phone`):

```json
{
  "app": "phone",
  "version_code": 5,
  "version_name": "0.4.0",
  "sha256": "8f14e45fceea167a5a36dedd4bea2543f0f5d1c9ae4b5d6f8f9a0b1c2d3e4f50",
  "size": 12345678
}
```

### 2.3 Server-Sent Events (`GET /v1/events`)

Response headers:
- `Content-Type: text/event-stream`
- `Cache-Control: no-cache`
- `X-Accel-Buffering: no`

Every 15 s the relay writes the comment line `:` followed by a blank line, as a keepalive. Each write has a 10 s deadline: a client that stops reading is disconnected (it reconnects), and a slow one never blocks the others.

| `event:` | `data:` (one JSON line) | When |
|---|---|---|
| `snapshot` | `AgentsSnapshot` | Immediately on connect; after any host sends its snapshot (on every bridge (re)connect); after a host is revoked |
| `agent` | `AgentState` | An agent was added or changed |
| `agent_removed` | `AgentRemovedEvent`: `{"host": "...", "pane_id": "..."}` | A pane closed or lost its agent. `host` is omitted by a relay that predates hosts |
| `host` | `HostEvent`: `{"host_online": bool, "herdr_online": bool, "hosts": [HostInfo]}` | A host connected or disconnected, its herdr flag changed, or a host was registered (`hosts add`, §5) or renamed. Every `host` event carries the full list in `hosts`, as in the snapshot, not only the host that changed; the two flags are the aggregates of §1.5. (A revoked host leaves through a `snapshot` event instead.) |
| `history` | `HistoryItem` | A new history item was stored (never for a resent duplicate, same `id`) |
| `message_status` | `MessageStatus` | An async prompt was accepted by the relay, delivered to the agent session, or failed (§1.7) |

```go
type AgentRemovedEvent struct {
    Host   string `json:"host,omitempty"`
    PaneID string `json:"pane_id"`
}
type HostEvent struct {
    HostOnline  bool       `json:"host_online"`
    HerdrOnline bool       `json:"herdr_online"`
    Hosts       []HostInfo `json:"hosts,omitempty"`
}
```

**Client rules:**
- On any disconnect, reconnect with backoff (1 s, 2 s, 4 s … max 30 s) and **replace** local state with the next `snapshot`.
- **Silence is a disconnect.** A stream with no bytes for 45 s (three missed keepalives) is dead, often a half-open socket: drop it and reconnect. The Wear OS app does this with the SSE read timeout, and marks its list stale until the next `snapshot`.

### 2.4 Error codes

Every non-200 response of the endpoints in §2.1 carries an `ErrorResponse`. A path or method the relay does not serve gets Go's plain-text `404`/`405`, and `/v1/host` answers a plain-text `503` while the relay shuts down: decode the body only when it is JSON.

| Code | HTTP | Meaning |
|---|---|---|
| `invalid_request` | 400 | Malformed body or bad parameter |
| `unauthorized` | 401 | Missing or unknown token |
| `unknown_pane` | 404 | Pane is not in the relay's list (for that host, or an unknown host); or herdr's list no longer has it, or it has no agent (bridge) |
| `update_not_available` | 404 | No published Android build for that app, or its metadata or APK is missing or incomplete |
| `host_required` | 409 | A command on `/v1/agents/{pane_id}/…` for a `pane_id` that several connected hosts have: use `/v1/hosts/{host}/agents/{pane_id}/…` |
| `stale_state` | 409 | `expected_seq` no longer matches; also `answer`/`cancel` to an agent that is not `blocked`, or a repeated command |
| `prompt_changed` | 409 | Fingerprint mismatch; the menu is no longer on the screen; a cancel without `fingerprint` for which the bridge published no prompt; or, for OpenCode, the focus on the host is not on the button the keys assume (the `message` says to answer on the Mac; nothing was pressed) |
| `agent_busy` | 409 | Prompt sent while `working` to an agent that cannot queue |
| `agent_blocked` | 409 | Prompt sent while `blocked`, or while a menu is open on the pane although herdr reports another status, or herdr refused the prompt as blocked |
| `agent_state_unknown` | 409 | Prompt sent while the agent's state does not accept prompts (e.g. `unknown`) |
| `unknown_option` | 409 | `option_id` is not in the current prompt |
| `not_allowed` | 403 | New session refused by the host's configuration: kind not in `session_kinds`, `cwd` outside `session_roots`, or no roots configured; also a folder outside the roots for the picker |
| `pair_code_invalid` | 403 | Wrong or expired code |
| `rate_limited` | 429 | Too many attempts |
| `host_offline` | 503 | The agent's host is not connected, or its bridge disconnected (or was replaced) before answering a command |
| `herdr_offline` | 503 | Bridge connected, herdr unreachable |
| `timeout` | 504 | The relay's 7 s budget ran out (one budget for sending the command and waiting for `command_result`), or the bridge's own 6 s budget did (e.g. waiting behind another command on the same pane). Timeouts nest from the inside out, bridge 6 s < relay 7 s < watch 8 s, so a `timeout` means the bridge has already given up. `set_model` uses bridge 20 s < relay 22 s < client 25 s (herdr-core's `terminal.send` waits ~6 s per slash command that stays idle). `session.create` uses bridge 35 s < relay 40 s < phone 45 s |
| `internal` | 500 | Bug, or herdr-core failed `terminal.send` / `terminal.keys` for an unclassified reason (the text or keys may have reached the pane) |

What the Wear OS app shows for each code: `commandErrorFeedback` in `android/core/src/main/java/com/gabriel/agentwatch/approval/CommandFeedback.kt`.

---

## 3. Bridge ↔ relay WebSocket (`pkg/model/wire.go`)

URL: `wss://relay.<domain>/v1/host`, with the header `Authorization: Bearer <host_token>`.

**Handshake response:** once the host token is verified, the relay's `101 Switching Protocols` carries its version in `X-Agent-Watch-Relay-Version: <version>` (format below; absent from a relay that predates it). A rejected handshake (`401`) never carries it, and no watch-facing endpoint exposes it (`/v1/healthz` stays `{"ok":true}`). The bridge keeps the value of its last successful handshake and reports it as `relay_version` (§6.1, §6.2).

**Version strings** (`hello.version`, the relay header, `status.json`, `status --json`, the `version` commands): the component's version from `VERSIONS` at the repo root, plus the commit the binary was built from, which Go stamps on its own: `x.y.z (<commit>)`, `x.y.z (<commit>, modified)` for a build with uncommitted changes, or just `x.y.z` for a build without the VCS stamp. A plain `go build` without the Makefile's ldflags reports `dev (…)`. They are display strings: never parse or compare them for ordering.

- Every frame is one JSON text message with a `type` field.
- To decode, first unmarshal into `struct{ Type string \`json:"type"\` }`, then unmarshal again into the concrete type.
- **One connection per host.** The relay knows which host (§1.6) a connection is from by its host token (§5), never by what the bridge sends (`hello.host` is only logged).
  - A second connection with the same host's token replaces the first: the relay closes the old one with status 4000 `replaced`. Connections of different hosts coexist.
  - A host revoked on the relay (`hosts revoke`, §5) is closed with status 1008; its token then gets `401`.
- **The relay stamps the host's id** (`host`, §1.2, §1.4) on every agent and history item the connection sends. The bridge leaves it empty, and the wire messages below carry no host.

```go
type HelloMsg struct {
    Type          string `json:"type"` // "hello"
    Version       string `json:"version"`        // bridge version with its commit, e.g. "x.y.z (<commit>)"
    Host          string `json:"host"`           // host_name or os.Hostname()
    HerdrVersion  string `json:"herdr_version"`  // from herdr "ping"
    HerdrProtocol int    `json:"herdr_protocol"` // from herdr "ping"
    HerdrOnline   bool   `json:"herdr_online"`
}
type HerdrStatusMsg struct {
    Type        string `json:"type"` // "herdr_status"
    HerdrOnline bool   `json:"herdr_online"`
}
type HostPresenceMsg struct {
    Type        string `json:"type"` // "host_presence"
    IdleSeconds uint64 `json:"idle_seconds"`
    Locked      bool   `json:"locked"`
}
type SnapshotMsg struct {
    Type   string       `json:"type"` // "snapshot"
    Agents []AgentState `json:"agents"`
}
type AgentUpdateMsg struct {
    Type  string     `json:"type"` // "agent_update"
    Agent AgentState `json:"agent"`
}
type AgentRemovedMsg struct {
    Type   string `json:"type"` // "agent_removed"
    PaneID string `json:"pane_id"`
}
type HistoryItemMsg struct {
    Type     string      `json:"type"` // "history_item"
    Item     HistoryItem `json:"item"`
    Backfill bool        `json:"backfill,omitempty"` // an older turn read at startup
}
type CommandMsg struct {
    Type        string `json:"type"`       // "command"
    RequestID   string `json:"request_id"` // random 16 hex chars
    Action      string `json:"action"`     // "prompt" | "answer" | "cancel" | "set_model" | "session.create" | "session.options" | "folders.list"
    PaneID      string `json:"pane_id,omitempty"`
    ExpectedSeq uint64 `json:"expected_seq,omitempty"`
    Text        string   `json:"text,omitempty"`        // prompt; answer (accepts_text auth prompts)
    OptionID    string   `json:"option_id,omitempty"`   // answer (single option)
    OptionIDs   []string `json:"option_ids,omitempty"`  // answer (multi_select options)
    Fingerprint string   `json:"fingerprint,omitempty"` // answer; cancel when the watch sent one
    Kind        string `json:"kind,omitempty"`        // session.create
    Cwd         string `json:"cwd,omitempty"`         // session.create
    Label       string `json:"label,omitempty"`       // session.create
    Model       string `json:"model,omitempty"`       // session.create
    Effort      string `json:"effort,omitempty"`      // session.create
    Path        string `json:"path,omitempty"`        // folders.list
}
type CommandResultMsg struct {
    Type      string `json:"type"` // "command_result"
    RequestID string `json:"request_id"`
    OK        bool   `json:"ok"`
    ErrorCode string `json:"error_code,omitempty"` // codes from §2.4
    Message   string `json:"message,omitempty"`
    Session *SessionCreated        `json:"session,omitempty"` // session.create
    Options *SessionOptionsResponse `json:"options,omitempty"` // session.options
    Folders *FolderListResponse     `json:"folders,omitempty"` // folders.list
}
type ResyncMsg struct {
    Type string `json:"type"` // "resync"
}
```

**Pane commands and host requests:** `prompt`, `answer` and `cancel` name a pane; the bridge re-lists, re-reads and re-validates before acting (§4, `.agents/rules/herdr-integration.md`). `session.options`, `folders.list` and `session.create` are host-level: no `pane_id`, no `expected_seq`, and their result carries the payload in `options`, `folders` or `session`. They share the request ids, the per-host budget and the duplicate-request guard. The bridge serialises `session.create` calls on one host, so two creates cannot race for the same workspace.

**Backfilled turns:** when the bridge first sees a pane, or a new session reference in it, it reads the last finished turns from the transcript (`agents.md` §1) and sends them oldest first with `backfill: true`. The relay stores and broadcasts them like any other `history_item`, but never uses one as the reply of a pending `done` push (§4.3). A turn the live capture also sends carries the same `id`, so the relay drops one.

**Sequence on connect:**
1. The bridge sends `hello`.
2. The bridge sends `snapshot`.
3. From then on, it sends `agent_update`, `agent_removed`, `history_item` and `herdr_status` as things change.
4. On macOS, while the owner has "Only Notify When Away" on (`push_presence`, §6; off by default), the bridge sends `host_presence` right after `snapshot`, then every 15 s while connected (the relay's use: §4.3). Each read is bounded to 2 s (`presenceTimeout`, `pkg/bridge/presence.go`); a failed read sends nothing. Turning it off sends one last report that reads as away (`idle_seconds` 31536000, `PresenceOffIdleSeconds`), then none.

On a `resync` the bridge sends `hello` and `snapshot` again (the current relay never sends one).

**Relay rules:**
- If no `hello` arrives within 5 s, close the socket with status 4001.
- Reply to unknown `type` values by ignoring them (forward compatibility).

**Keepalive:** both sides send a WebSocket ping every 30 s and expect the pong within 10 s.
- **Bridge:** no pong → it reconnects.
- **Relay:** no pong → it drops the host: closes the socket, broadcasts `host` with that host offline, and fails the host's in-flight commands with `host_offline`.

**In-flight commands** fail with `host_offline` as soon as their host disconnects, is dropped, is revoked, or is replaced by a new connection, without waiting for the command budget (§2.4).

**Reconnect backoff** (bridge side): 1 s, 2 s, 4 s … up to 60 s, each ±20 % jitter. The backoff resets after 60 s of healthy connection. A host token the relay rejects (401/403) waits the maximum backoff (60 s, same jitter) before the next try.

---

## 4. Push payloads (`pkg/push`)

### 4.1 FCM (Wear OS and the Android phone) — data-only message

All values are strings (FCM data maps allow only strings). No `notification` block: the clients build the notification themselves.

Both Android clients parse these fields locally (`:core`'s `PushMessages`, `android/core`). The phone app (`:mobile`) shows one conversation per `(host, pane_id)` as a `MessagingStyle` notification, grouped under a summary, and sets `setLocalOnly(true)` so Android never mirrors a chat to the watch. Its approving actions (`ALLOW`, and a question's `ANSWER`) are behind the device lock: `setAuthenticationRequired(true)` and a keyguard check in the receiver refuse them while locked; `DENY`, `CANCEL` and `PROMPT` stay available. A `resolved` dismisses the phone's approval too.

| Key | Example | Notes |
|---|---|---|
| `event` | `blocked` | `blocked` \| `done` \| `digest` (and `resolved`, below) |
| `pane_id` | `t2` | Empty for `digest` |
| `host` | `main` | The agent's host id (§1.6). Empty for `digest`; absent from a relay that predates hosts. The app keys the notification by `(host, pane_id)` |
| `host_name` | `Mac` | The host's name. Empty for `digest`. `title` already carries it when more than one host is registered |
| `agent` | `claude` | |
| `label` | `my-app` | |
| `title` | `my-app needs approval` | Ready to display (`<label> needs sign-in` for `auth`, `<label> needs approval` otherwise). With more than one host registered it starts with the host's name: `Mac · my-app needs approval` |
| `body` | `Bash command: go test ./...` | ≤ 240 chars. For `blocked`: `<title>: <detail>` (the title alone without a detail), the title alone (never `auth_url`) for `auth`, or a fixed invitation to open the app for an `unknown` prompt. For `done`: the agent's reply as one line (markdown markers dropped; a markdown table becomes one line per row, `first cell: other cells · …`, without its header); a longer reply is its first line (≤ 110 chars), ` … ` and its end (`replyPreview`, `pkg/push/push.go`); or `Task finished` when no reply arrived in time (§4.3) |
| `state_change_seq` | `334` | Decimal string, always a number (`0` for `digest`) |
| `fingerprint` | `fd6ff7388739252d` | Empty except for `blocked` |
| `allow_option_id` | `opt-1` | First `allow_once` option (empty for `auth` and `multi_select`), else empty |
| `deny_option_id` | `opt-3` | First `deny` option (empty for `auth` and `multi_select`), else empty |
| `kind` | `question` | Only for `blocked`: the prompt's kind (`permission`, `question`, `auth`, `unknown`) |
| `options` | `[{"id":"opt-1","label":"Rojo"}]` | Only for `blocked`: a single-select `question`'s one-tap answers as a JSON array string, `""` otherwise (including `multi_select` and `auth`, which require opening the app). At most 4, in menu order, never an `allow_always` option (the notification cannot ask for the confirmation the app asks for); labels ≤ 40 characters |

**`resolved`: withdraw a `blocked` notification.**

> ⚠️ **Disabled by default.** The relay sends `resolved` only when the FCM sender's `EnableResolved` is set (`AW_PUSH_RESOLVED`, §5). Enable it **only once every installed watch app handles `resolved`**: older apps show an unknown event as an approval on the pane's notification id, which replaces a real approval with a bogus one. Whether it is on: `docs/STATUS.md`.

It carries **only** these keys (`host` since hosts), and never a notification block:

```json
{"message":{"token":"<device fcm token>",
            "data":{"event":"resolved","host":"main","pane_id":"t2","state_change_seq":"335"},
            "android":{"priority":"normal","ttl":"600s"}}}
```

| Key | Example | Notes |
|---|---|---|
| `event` | `resolved` | |
| `host` | `main` | The pane's host (absent from a relay that predates hosts) |
| `pane_id` | `t2` | The pane whose `blocked` notification the app removes |
| `state_change_seq` | `335` | Seq of the update that left `blocked`, so greater than the `blocked` push's seq |

- FCM does not guarantee delivery order. The app ignores a `blocked` for a pane whose `state_change_seq` is ≤ the last `resolved` seq it got for that `(host, pane_id)`.
- Apps must ignore an `event` value they do not know, like unknown JSON fields.

FCM message options:
- `android.priority = "high"` for `blocked` and for a `digest` covering at least one `blocked` agent (otherwise Doze may hold an approval). `"normal"` otherwise: `done`, a `done`-only `digest`, `resolved`.
- `android.ttl = "600s"`.

**Dead tokens:** the relay unregisters a device's FCM token only when FCM says the token itself is dead:
- error code `UNREGISTERED`, on a 404 or a 400;
- or `400 INVALID_ARGUMENT` whose field violation is `message.token`.

Any other error keeps the token, a bare 404 included (a wrong project id must not wipe every device).

### 4.2 ntfy (watchOS via iPhone)

`POST {AW_NTFY_URL}/{AW_NTFY_TOPIC}`. The body is the plain-text message; everything else goes in headers.

| Header | Value |
|---|---|
| `Title` | Same as FCM `title` |
| `Priority` | `5` for `blocked`, `3` for `done`, `4` for `digest` |
| `Tags` | `warning` for `blocked`, `white_check_mark` for `done`, `bell` for `digest` |
| `Authorization` | `Bearer {AW_NTFY_TOKEN}` (only when the token is set) |

ntfy never gets `resolved`: it cannot withdraw a notification it already delivered. ntfy messages carry no actions and no click URL: approvals happen in the watch app.

### 4.3 When to push (relay)

| Transition (per pane, from `agent_update`) | Event |
|---|---|
| any → `blocked` | `blocked` |
| `blocked` (`nil` / `unknown` prompt) → `blocked` (parsed `permission` / `question` / `auth` prompt) | `blocked` (bypasses per-pane debounce to replace the generic alert; `parsed` → `parsed` steps stay silent) |
| `working` → `done` | `done` |
| `blocked` → any other status, when that pane's own `blocked` push went out | `resolved` (FCM only, and only when enabled: §4.1) |
| anything else (e.g. `working` → `working` with a new `background_agents`, a new task count, or `blocked` stepping between parsed prompts) | no push |

- **`resolved`** goes out at once, once per `blocked` push:
  - no debounce, no window, never counted toward or included in a `digest`, never sent to ntfy;
  - a pane whose `blocked` push was dropped, or covered by a `digest`, gets none: the watch shows no notification of its own for it.
- **Removed and snapshot panes:** a pane whose `blocked` push went out and that is removed (`agent_removed` or omitted from a `snapshot`) or whose status in a reconnect `snapshot` is no longer `blocked` gets its `resolved` push immediately (at `state_change_seq` from the new snapshot, or the shown prompt's seq if removed).

- **Held back while the owner is at a host** (`AW_PUSH_PRESENCE_IDLE`, §5): presence is one state for the whole relay (the owner's decision), taken from the last `host_presence` (§3) any host sent. While that report is under 45 s old, its screen is unlocked and its last input is under that threshold, no host's `blocked` and `done` pushes are sent. When presence ends (the threshold passes, the screen locks, or no report for 45 s), each pane whose `blocked` push was held back and that the relay still shows `blocked` gets one, built from its current state, through the debounce, window and digest below. A held-back `done` is not sent later. The catch-up skips the panes of hosts that are offline: they stay held back until presence ends again with their host connected. When the host that sent the last report disconnects, presence ends: the panes held back for the hosts still connected are caught up at once (Linux hosts never report, so nothing else would end it for them), and that host's own wait for its next report (a reconnected bridge reports right after its snapshot). Another host disconnecting changes nothing. A relay restart forgets it. A push already held in a window, or a `done` waiting for its reply, still goes out when its wait ends, whatever the presence is then. While no host reports ("Only Notify When Away" off, Linux hosts, an older bridge), nothing is held back.
- **A revoked host** (`hosts revoke`, §5) gets no push from then on: what was held for it (in the window, waiting for a reply, held back by presence) is dropped, and each of its `blocked` notifications still shown gets its `resolved` (at the shown push's `state_change_seq`; FCM only, when enabled), connected or not.
- **Per agent:** every rule in this section (transitions, `resolved`, the reply wait, the debounce, no duplicates, the window's one push per agent) applies per `(host, pane_id)`. The digest and the window are relay-wide.
- **Turns that end while the pane stays `working`** (background agents still running, §1.2) push nothing: their reply reaches the watch as a `history_item`, and the agent shows as done with its count. The `done` push comes once herdr reports `working` → `done`, after the last background agent's report turn, with that turn's reply. Why: a coordinator gets one report turn per finished agent, and a push for each would be noise.
- **`done` waits for the reply:** the bridge sends the turn's `history_item` right after the transition. The relay holds the `done` push up to 3 s for that pane's next new history item and uses its response as the body; when none arrives, it pushes with `Task finished`. The debounce and the window below apply when it goes out.
- **Debounce** (the same pane pushed the same event less than 5 s ago):
  - `done`: skip it. The pane's notification already says it finished.
  - `blocked`: **hold it** until the window ends (trailing edge), never drop it. A new prompt right after an answer is never lost.
- **No duplicates:** a `blocked` push is never sent for the prompt the pane's notification already shows (same `state_change_seq` **and** `fingerprint`). This applies at once and at the end of the window.
- **Window:** the first push of a 10 s window goes out at once (latency matters for `blocked`). Later ones are held until the window ends.
  - A push held by the debounce opens a window if none is open.
  - The first push that is not held still goes out at once.
- **End of the window:** each held agent gets at most one push, built from its **current** state, and only if it is still in the state a held push announced (`blocked` or `done`).
  - An agent that left that state gets nothing: the watch never offers to approve a prompt that was already answered.
  - An agent that answered and blocked again gets the push for its current prompt (fingerprint and option ids included).
- **Digest:** if more than 3 pushes would go out in the window (the first one included), the held ones go out as one `digest` push instead:
  - title `N agents need you` if any of them is `blocked`, `N agents finished` if all are `done`;
  - N counts **agents**, not messages;
  - body = the distinct labels joined with `, `, ≤ 240 chars.

---

## 5. Relay configuration (environment variables)

The relay reads them from `/etc/agent-watch-relay/env` (systemd `EnvironmentFile=`). `make deploy-relay ARGS=--sync-env` can set them there from `agent-watch.env` (`deploy/relay/README.md` § `--sync-env`).

| Variable | Required | Default | Meaning |
|---|---|---|---|
| `AW_LISTEN` | no | `:8080` | Listen address. Bind it to the address the reverse proxy reaches, never to a public interface (the value per proxy topology: `deploy/relay/README.md`) |
| `AW_HOST_TOKEN` | **until a host is registered** | — | 64 hex chars; the same value goes in the config of the bridge of host `AW_HOST_ID`. Optional once `store.json` holds a host (`hosts add`, below); with neither, the relay refuses to start. A token that a registered host also has (another machine's `agent-watch.env` synced, §7) stays that host's: the relay starts, logs an error naming both host ids, and ignores `AW_HOST_TOKEN` |
| `AW_HOST_ID` | no | `main` | The id (§1.6) of `AW_HOST_TOKEN`'s host, which is not in `store.json`; also the host of the history a version 1 `store.json` held. A registered host with the same id stops startup |
| `AW_HOST_NAME` | no | `AW_HOST_ID` | The name clients show for that host (§1.6): at most 64 characters, no control characters |
| `AW_DATA_DIR` | no | `/var/lib/agent-watch-relay` | Holds `store.json`, `relay.lock` and `admin.sock` (see below) |
| `AW_UPDATE_DIR` | no | `<AW_DATA_DIR>/updates` | Directory the relay reads published Android builds from (`GET /v1/updates/…`, §2.1). It only reads it; `make publish-android` writes it (`deploy/relay/README.md`). Must be readable by the relay user |
| `AW_FCM_CREDENTIALS` | no | — | Path to the Firebase service-account JSON. FCM is disabled if unset |
| `AW_NTFY_URL` | no | — | e.g. `https://ntfy.sh`. ntfy is disabled if unset |
| `AW_NTFY_TOPIC` | with ntfy | — | Random, unguessable topic name |
| `AW_NTFY_TOKEN` | no | — | ntfy access token |
| `AW_PUSH_RESOLVED` | no | `false` | `1`/`true` sends the FCM `resolved` push that withdraws an answered approval (§4.1 says when it is safe to enable) |
| `AW_PUSH_PRESENCE_IDLE` | no | `10m` | Input idle time on the host after which the owner counts as away; pushes are held back while they are there (§4.3). A Go duration (`90s`, `10m`); `0` turns it off |
| `AW_TRUSTED_PROXIES` | no | empty | Comma-separated CIDRs (a bare IP counts as one host) of the reverse proxies allowed to report the client IP. Empty: the TCP peer address is the client IP and every forwarding header is ignored |
| `AW_CLIENT_IP_HEADER` | no | empty | A single-IP header, e.g. `CF-Connecting-IP`, honored from a trusted proxy before `X-Forwarded-For`. Requires `AW_TRUSTED_PROXIES`. Set it only when nothing but that CDN can reach the proxy, or clients can spoof it |

**Client IP** (used by the `POST /v1/pair` rate limiter):

1. The TCP peer is not in `AW_TRUSTED_PROXIES` → the peer address. Headers are ignored.
2. The peer is trusted → the first usable of:
   - `AW_CLIENT_IP_HEADER`, when set and a valid IP;
   - the rightmost `X-Forwarded-For` entry that is not itself a trusted proxy (entries left of it are client-supplied and never used; a malformed entry stops the walk);
   - `X-Real-IP`;
   - the peer address.

`AW_TRUST_CF_IP` was removed. If it is still set, the relay ignores it and logs one warning at startup.

**Files in `AW_DATA_DIR`** (the directory is `0700`):

| File | Meaning |
|---|---|
| `store.json` | Hosts (id, name, token hash, created and last-seen times), devices (device-token hashes only, plus each device's FCM push token) and history (per host and pane, keyed `<host>/<pane_id>`). `0600`, owned by the service user. **Version 2.** A version 1 file (a relay before hosts) is migrated when the relay or the CLI opens it, its history going to `AW_HOST_ID`, except a key that already starts with a valid `<host>/` (herdr pane ids contain no `/`), which keeps its host (a file saved by a rolled-back relay; a pane that ends up with both keys gets their items merged); a newer version, or a malformed host or history key, stops startup |
| `relay.lock` | Exclusive `flock` held by the running relay for its whole life. A second relay on the same directory refuses to start |
| `admin.sock` | Local admin API, a `0600` Unix socket that exists only while the relay runs. Never exposed over TCP |

**Android update directory** (`AW_UPDATE_DIR`, default `<AW_DATA_DIR>/updates`; not part of `store.json`): one metadata file and one APK per app. The metadata is a local file, not an API body; the relay turns it into `UpdateInfo` (§2.2), leaving out `apk`:

```json
{"app":"phone","version_code":5,"version_name":"0.4.0","sha256":"…lowercase hex…","size":12345678,"apk":"phone-5.apk"}
```

`apk` must be a bare file name in the same directory (no `/`), beginning `<app>-` and ending `.apk`; the relay refuses anything else. The relay reads the metadata on every request, so publishing needs no restart. Old APKs are kept for a short grace period by the publish script; the relay never deletes anything.

**Admin API on `admin.sock`** (`pkg/relay/admin.go`; used by `agent-watch-relay devices` and `agent-watch-relay hosts`, whose behaviour is in `deploy/relay/README.md` § Devices and § Hosts):

| Request | Response |
|---|---|
| `GET /devices` | `200`, a JSON array of `{"id", "name", "created_at", "last_seen"}`: never the token hash or the push token |
| `DELETE /devices/{id}` | `204`; `404 {"error": "…"}` for an unknown id; `500 {"error": "…"}` when the store cannot be saved |
| `GET /hosts` | `200`, a JSON array of `{"id", "name", "created_at", "last_seen", "online", "env"}`, never a token or its hash. `env: true` marks `AW_HOST_TOKEN`'s host (no times); `last_seen` is its last connect or disconnect |
| `POST /hosts` with `{"id", "name", "token_hash"}` | `201` with the host as in `GET /hosts`; `400 {"error": "…"}` for a bad id (§1.6), name (as `AW_HOST_NAME`) or an empty hash; `409 {"error": "…"}` for an id already registered or equal to `AW_HOST_ID`. The CLI generates the token (32 random bytes, hex) and sends only its `sha256` |
| `DELETE /hosts/{id}` | `204`: the token is rejected from then on, the host's connection is closed (1008, §3), its agents leave the snapshot; its history stays until it ages out. `404` for an unknown id, `409` for `AW_HOST_ID`, `500` when the store cannot be saved |

---

## 6. Bridge configuration (`config.toml`)

- **Location:** `$AW_CONFIG_FILE`, `$AW_CONFIG_DIR/config.toml`, or `~/.config/agent-watch/config.toml`.
- **Mode:** `0600`, in a `0700` directory. Both are enforced on every write, also for a file that already exists.
- **Written by:** `agent-watch-bridge configure` (atomically). Without `--config` it writes the config the environment names, else the one the installed service uses, else the default above.
  - `--env-file <agent-watch.env>` (what `make configure-bridge` runs) takes `relay_url = wss://<AW_RELAY_DOMAIN>/v1/host` and `host_token = AW_HOST_TOKEN` from the file (§7), so the token never appears in argv. `--relay-url` / `--host-token` override it value by value.
  - It rewrites the whole file. When that drops a previous `host_name` or `claude_config_dirs`, it prints a `note:` on stderr; pass `--host-name` / `--claude-config-dir` again to keep them. It keeps `push_presence`.
- **`push_presence`** ("Only Notify When Away", off by default) is set by `agent-watch-bridge presence [--config PATH] on|off` (the menu bar's item of that name runs it), which keeps the rest of the file; `presence` alone prints `on` or `off`. The running bridge reads it before each presence report (§3), so it applies within 15 s, without a restart.
- **`relay_url`:** `wss://` (`ws://` only for `localhost` / `127.0.0.1`). A URL without a path gets `/v1/host` appended.

```toml
relay_url  = "wss://relay.example.com/v1/host"   # https:// is derived for /v1/host/* calls
host_token = "…64 hex chars…"
host_name  = ""                          # empty → os.Hostname()
claude_config_dirs = []                  # extra Claude profiles; which ones are found without it: agents.md §3.2
push_presence = true                     # written only when on: "Only Notify When Away"
session_roots = ["/Users/me/Code", "…"]  # where the phone may start new sessions; empty (default): off
session_kinds = ["claude", "agy", "opencode"] # kinds it may start; empty: those three
```

- **`session_roots`** must be absolute. Each is resolved through symlinks when used; a session's `cwd` must be equal to or under one of them, and the folder picker cannot leave them. A root that does not exist is skipped (it comes back when the path exists).
- **`session_kinds`** defaults to `claude`, `agy`, `opencode` when omitted or empty. Any agent kind works, but the bridge starts only what is listed here.
- `configure` rewrites the whole file: pass `--session-root` and `--session-kind` again to keep them; it prints a `note:` when they would be dropped.

### 6.1 `status.json` (written by `agent-watch-bridge run`)

- **Path:** `$AW_STATE_DIR/status.json`, else `~/.local/state/agent-watch/status.json`. The installed service pins `AW_STATE_DIR` in its definition, and `status` reads the installed service's state dir first.
- **Written** atomically at start, every 5 s, and once more on exit.
- **Every key is always present** (no `omitempty`): older readers decode the first six unconditionally.

```json
{ "pid": 4242, "relay_connected": true, "herdr_online": true, "agents": 11, "blocked": 1,
  "last_error": "", "relay_error": "", "herdr_error": "", "version": "x.y.z (<commit>)",
  "relay_version": "x.y.z (<commit>)", "updated_at": "2026-09-23T17:04:05Z" }
```

| Key | Meaning |
|---|---|
| `pid` | The running bridge's pid. **`0` means not running**: a clean stop writes `pid: 0` with an empty `last_error`; a start that failed (e.g. an invalid config) writes `pid: 0` with the reason in `last_error` |
| `relay_connected`, `herdr_online` | Link state |
| `agents`, `blocked` | Agents tracked; how many are `blocked` |
| `relay_error` | Why the relay is not connected (a rejected token, a failed dial). Never contains the token |
| `herdr_error` | Why herdr is offline |
| `last_error` | `relay_error` and `herdr_error` joined with `; `, or the start failure. `""` when healthy |
| `version` | Version of the bridge that wrote the file, with its commit (§3 version strings) |
| `relay_version` | The relay's version from the last successful handshake (§3), kept while the relay is unreachable. `""` before the first connection, from a relay that does not send it, and in the stopped status (`pid: 0`) |

A reader must not trust `pid` alone: a file left by a crash names a dead pid. `status` checks that the pid is alive and that the file is fresh (15 s).

### 6.2 `agent-watch-bridge status --json [--local]`

`--local` reads local files only (service definition, config, `status.json`, a pid check): no network and no `launchctl` / `systemctl`. The macOS menu bar polls it. Every key is always present.

```json
{
  "installed": true, "definition_error": "",
  "configured": true, "config_error": "",
  "running": true, "stale": false,
  "relay_connected": true, "herdr_online": true,
  "agents": 11, "blocked": 1,
  "last_error": "", "relay_error": "", "herdr_error": "",
  "relay_host": "relay.example.com", "push_presence": false,
  "pid": 4242, "updated_at": "2026-09-23T17:04:05Z", "age_seconds": 3,
  "version": "x.y.z (<commit>)", "daemon_version": "x.y.z (<commit>)",
  "relay_version": "x.y.z (<commit>)",
  "service": "app",
  "definition_path": "",
  "binary": "/Applications/Agent Watch Bridge.app/Contents/Helpers/agent-watch-bridge",
  "config_path": "/Users/me/.config/agent-watch/config.toml",
  "state_dir": "/Users/me/.local/state/agent-watch",
  "status_path": "/Users/me/.local/state/agent-watch/status.json",
  "log_path": "/Users/me/Library/Logs/agent-watch-bridge.log"
}
```

- **`running`:** `status.json` names a live pid. While not running, `relay_connected`, `relay_version`, `herdr_online`, `agents` and `blocked` are reported as `false` / `""` / `0`, whatever the file says.
- **`stale`:** running, but `status.json` is older than 15 s.
- **`age_seconds`:** `-1` when unknown. **`version`** is the CLI; **`daemon_version`** is the bridge that wrote `status.json`. Both carry the commit (§3 version strings), so a CLI and a daemon built from different commits differ even with the same `BRIDGE_VERSION`.
- **`push_presence`:** the config's `push_presence` (`false` while not configured).
- **`relay_host`:** `host[:port]` of `relay_url`, never a token. **`service`:** `app` (macOS `Agent Watch Bridge.app`) or `systemd` (Linux); on Linux `log_path` is a `journalctl` command.
- **Without `--local`** the output adds `relay_status` (the relay's `HostStatusResponse`, §2.2) or `relay_status_error`.
- The human form (no `--json`) exits with status 1 when the bridge is not running.

### 6.3 `agent-watch-bridge pair --json`

```json
{"code":"417293","expires_at":"2026-09-23T17:09:05Z","expires_in_seconds":300,"relay_host":"relay.example.com"}
```

`expires_at` is the relay's `PairCodeResponse.expires_at`; `expires_in_seconds` is computed from it (`0` if it cannot be parsed or has passed). `pair` needs only the config and the relay, not a running bridge.

---

## 7. Shared configuration file (`agent-watch.env`)

One file at the repo root holds everything a deployment needs. `agent-watch.env.example` is committed and documents every key; `agent-watch.env` is git-ignored, mode `0600`, refused by the guards, and created by `make config` (which also generates `AW_HOST_TOKEN`).

**Syntax** (the Makefile `-include`s the file, so these are make's rules, and every reader applies them):

- `KEY=value`, one per line; no `export`, no quotes (the value is the rest of the line, trimmed, taken literally).
- `#` starts a comment anywhere on a line, so a value cannot contain `#`.
- The last assignment of a key wins.

| Key | Read by | Meaning |
|---|---|---|
| `AW_RELAY_DOMAIN` | bridge `configure --env-file`, Wear OS build, `make watchos-config` | Relay host (`host[:port]`, no scheme or path). Derived: `wss://<domain>/v1/host` (bridge), `https://<domain>` (watch pairing default) |
| `AW_HOST_TOKEN` | bridge `configure --env-file`, `deploy.sh --sync-env` | 64 hex chars shared by the relay (§5) and the bridge (§6). `make config` fills it when empty and never prints it. On a machine whose host was registered with `hosts add`, it holds that host's token, and `AW_HOST_ID` that host's id: `deploy.sh --sync-env` refuses a file whose `AW_HOST_ID` (default `main`) is not the relay's |
| `AW_RELAY_SSH` | `make deploy-relay` / `deploy.sh` without a target | SSH target of the VPS (root) |
| `AW_RELAY_SSH_OPTS` | same | Extra `ssh`/`scp` options, word-split (`-i <key> -o Port=<n>`). `SSH_OPTS` in the environment overrides it |
| `AW_HOST_ID`, `AW_HOST_NAME`, `AW_LISTEN`, `AW_TRUSTED_PROXIES`, `AW_CLIENT_IP_HEADER`, `AW_PUSH_RESOLVED`, `AW_PUSH_PRESENCE_IDLE`, `AW_UPDATE_DIR`, `AW_FCM_CREDENTIALS`, `AW_NTFY_URL`, `AW_NTFY_TOPIC`, `AW_NTFY_TOKEN` | `deploy.sh --sync-env` only | Relay variables (§5). Commented out in the example; `AW_FCM_CREDENTIALS` is a path **on the server** |
| `AW_WATCHOS_BUNDLE_ID` | `make watchos-config` | Bundle id for the Phase 6 watchOS project. Empty: the project's own |

How `deploy.sh --sync-env` copies the relay keys to the server: `deploy/relay/README.md` § `--sync-env`.

**Wear OS:** `BuildConfig.DEFAULT_RELAY_URL` is `"https://<AW_RELAY_DOMAIN>"`, or `""` without the file or the key. A malformed domain fails the build. The application id stays `com.gabriel.agentwatch`.

**watchOS:** `make watchos-config` writes the git-ignored `watchos-app/Config.generated.xcconfig` (`AW_RELAY_DOMAIN`, `AW_RELAY_URL`, `PRODUCT_BUNDLE_IDENTIFIER` when set). Only the rewritten watchOS project reads it, as its base configuration (Phase 6; state in `docs/STATUS.md`).
