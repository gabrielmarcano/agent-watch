# Agent Knowledge Reference (for `pkg/agents`)

Everything that depends on **which** coding agent runs in a pane lives in `pkg/agents` and is documented here:

- how its approval menu looks
- which keys answer it
- how to cancel it
- where its transcript lives
- how to read the last turn from that transcript

The rest of the system (`pkg/herdr`, the relay, the clients) must stay agent-agnostic.

Facts below are verified against Claude Code (2.1.353), Antigravity CLI (1.5.18), and OpenCode (1.x and 2.x), running under **`herdr-core`** (`hc` 0.1.23). Captured test fixtures live in `pkg/agents/testdata/<agent>/`.

Pane status is reported by the agents via OSC 7501 ([`herdr-socket-api.md` §3](herdr-socket-api.md)); the menus, key mappings, and transcript formats below come directly from the agents' TUIs and CLIs.

---

## 1. Adapter contract

The `Adapter` interface: `pkg/agents/adapter.go`.

- **Registry:** an exact match on the agent id `pkg/herdr` derives for the pane (herdr-core's `status.app`, else the foreground process: [`herdr-socket-api.md` §3](herdr-socket-api.md)). Anything not registered uses `genericAdapter`.
- **Task title (`TaskTitle`):** sanitizes the terminal title into a glanceable task description (or `""` when the title is only the agent name or CLI invocation). The generic adapter trims whitespace; `agyAdapter` drops `"agy --conversation..."`; `opencodeAdapter` drops `"OpenCode"`.
- **Turn-end, background & task-plan observation (`ObserveWorkingTurn`, `ObserveSettledTurn`):** implemented by `claude` (§3.4) and `agy` (live `update_steps` task plan). Every 4 s (`TurnCheckInterval`, `pkg/bridge/engine.go`) the bridge asks it, for each pane herdr reports `working` (and showing a conversation), using a `stat`-first cache so unchanged transcripts do no file I/O. For `claude`, it reads the last ended turn and `background_agents`; when its marker is new, the bridge publishes that reply like one captured on `working` → `done` (same id, so neither the bridge nor the relay sends it twice), and republishes when `background_agents` changes. For `agy`, it reads the active turn's latest `update_steps` call and republishes `AgentState.steps` (`contracts.md` §1.2) whenever the checklist changes (cleared on `working` → `done`/`idle`). On `working` → `done`/`idle` transition, `ObserveSettledTurn` captures the last turn along with background shell and monitor tasks (`background_shells`, `background_monitors`, `contracts.md` §1.2).
- **View detector (`ShowsConversation`):** only `claude` overrides it (its agents view, §3.1; default is `true`). While the pane's title says it shows no conversation, the bridge publishes no history for it; when the title comes back to a conversation with the agent `done` or `idle`, the bridge captures the pane's last reply (its turns can finish while out of sight). A screen capture that shows no conversation is never published (§6).
- **Screen turn fallback (`ScreenTurn`):** converts the visible screen into a history turn item on conversation view when no transcript is available.
- **Active model & effort (`ModelReader`, `TranscriptModelReader`):** implemented by `claude` (footer `· /effort`, inline `/model`/`/effort` confirmations, banner, argv, and bounded 256 KiB transcript tail), `agy` (bottom status bar `[mode · ]<Model> · <effort>`, inline confirmations, banner, and argv), and `opencode` (input-box footer above `╹▀▀▀` and argv) in `pkg/agents/model_detect.go`. Probed once on pane discovery, refreshed on screen/transcript reads and right after `set_model`, and published on `AgentState.model` / `AgentState.effort` (`contracts.md` §1.2).
- **Overrides:** adapters embed the generic behaviour and override only what differs.
- **Missing transcript:** `LastTurn` / `RecentTurns` returns `ErrNoTranscript` (possibly wrapped with the reason, ids only) when it cannot find or read one; a cancelled context returns `ctx.Err()` (opencode only when it is cancelled before its query; mid-query, `ErrNoTranscript`). On any error the bridge falls back to a screen capture (§6), except `ErrNoReply`.
- **No reply yet:** `LastTurn` / `ObserveSettledTurn` returns `ErrNoReply` when the last turn has no reply to publish yet (claude: §3.2 step 5). The bridge then publishes nothing, not even a screen capture.
- **Recent turns (`RecentTurns`):** `claude`, `agy` and `opencode` implement it: up to `max` finished turns of the same transcript, newest first, only turns with a query and an answer, with `asked_at` and `completed_at` when the transcript records them. The bridge asks for 20 when it first sees a pane, or a new session reference in it, and the pane's view shows a conversation; it sends the items oldest first marked `backfill` (`contracts.md` §3) and reads again only when the session changes. A failed read publishes nothing (the live capture covers the last turn); a turn the live capture also sends carries the same `id`, so the relay drops one.

---

## 2. Generic behaviour (all agents unless overridden)

| Aspect | Generic rule |
|---|---|
| Menu detection | The **last** block of ≥ 2 consecutive lines matching `^(?:[❯›>▶●]\s*)?(\d+)[.)]\s+(.+?)\s*$` on the visible screen, after stripping indentation and vertical borders (`│ ┃ ║`) from both ends, so `  │ 1. Yes │` and `  ┃  1. red` match. Up to 2 continuation lines (no number) may follow an option; they are its `description` (joined with spaces), and roles are derived from label + description. A continuation line starts at the label's column (up to 4 deeper); a line at the options' own indentation (a footer such as `  Esc to cancel`) ends the block. Key hints under an option (`shift+tab to …`, `ctrl+…`, `esc to …`) are skipped, not appended. **The adapters for claude, agy and opencode also require the block to be the open dialog** (§3.1, §4.1, §5.1): a numbered list in an answer is not a menu |
| Cursor row | The option line that starts with a marker `❯ › > ▶ ●`. If none has one, assume the first |
| Title | If a box or separator line lies within 15 lines above the menu: the nearest non-blank line above it, else the first non-empty line below it. Otherwise: the first line of the contiguous non-empty block right above the menu. Box characters and surrounding whitespace trimmed. Claude and agy override it (`claude.go`, `agy.go`) |
| Detail | The other non-empty, non-box lines between the title and the menu, joined with `\n`, trimmed, max 400 characters (runes; never cut inside a UTF-8 sequence) |
| Role by label | lowercase the label and turn typographic apostrophes (`’`) into `'`, then: contains `don't ask again`, `always`, `for this session`, `all edits`, `for all`, `auto mode`, `auto-approve` → `allow_always`; else is `yes` or starts with `yes` + space, `,`, `.` or `-`, or contains `allow`, `approve`, `proceed`, `accept` → `allow_once`; else the same test with `no`, or contains `deny`, `reject`, `cancel`, `decline` → `deny`; else `choice`. OpenCode's buttons have fixed roles (§5.1) |
| Keys for option n | `[fmt.Sprint(n)]` (digit selection) |
| Cancel | `["esc"]` |
| Prompt while working | `false` |
| History | none — always `ErrNoTranscript`; no `HistoryReader` |

**Hard rules:**
- **Never map options by position.** Always use the label.
- **With no `deny` option parsed,** the Deny button uses `CancelKeys()`.
- **With no menu found,** return `ok=false`. The bridge then publishes `Kind=unknown` with `RawTail`, and the watch offers **only** Cancel.

---

## 3. Claude Code (`claude`)

### 3.1 Menus

| Item | Status | Value |
|---|---|---|
| Permission menu | ✅ | `Yes` … `No`, numbered. **The number and wording of the options vary by tool and version** (2 to 4 options, e.g. `don't ask again for …`, `always allow access to …`, `switch to auto mode`, `switch to accept edits (…) for this session (shift+tab)`, `No, and tell Claude what to do differently (esc)`). The real screens are the `permission-*.txt` fixtures |
| Selected-row marker | ✅ | `❯` |
| Digit selects immediately | ✅ | Confirmed: typing the option digit selects immediately (no Enter needed). |
| Cancel | ✅ | `esc` rejects the tool call |
| Dialog detection | ✅ (2026-12-20) | While a dialog is open Claude hides its input box (`❯` between two rules). A numbered block counts as a menu only if at most 6 non-empty lines follow it and none of them is the input line (`❯` alone or `❯ ` + text; `screenLines` and `screenBody` normalize U+00A0 non-breaking spaces that Claude Code 2.1.353 prints after `❯` to ASCII spaces). Negative fixtures: `no-menu-idle-numbered-list.txt` (idle), `no-menu-working-numbered-list.txt` (working). Positive with a numbered list and numbered diff lines above the dialog: `permission-write-numbered-list.txt` |
| Typographic apostrophe | ✅ (2026-09-25) | Some menus write `Yes, and don’t ask again for: mv *` with U+2019 (`permission-bash-dont-ask-again.txt`). It is `allow_always` |
| WebFetch | ✅ (2026-09-25) | Title `Fetch`, detail = `url: …`, `prompt: …` and `Claude wants to fetch content from <domain>`; options `Yes` / `Yes, and don't ask again for <domain>` / `No, and tell Claude what to do differently (esc)`; no footer line. Digit 3 denied. `permission-webfetch.txt` |
| AskUserQuestion | ✅ (2026-12-20) | Numbered menu with digit selection; the line under each option is its `description`. `Type something.` and `Type something else` (free-text fields) are left out of the options; the others keep their ids. Previously chosen single-select options (`1. Go ✔` when stepping back) have their trailing `✔` stripped into `selected: true`. Mapped to `kind: "question"`. Multi-question dialogs head the screen with a tab bar — v2.1.301 `← ☒ Nombre ☐ Estados ✔ Submit →` or v2.1.353+ `Ask  Stack ✔   Features   Deploy   Submit` (single-question header: `Ask · Alerts`): the bar is parsed into `steps` (`done` / `in_progress` / `pending`) and `step` (`"2 of 3"`, `"Review"`), contiguous wrapped question lines under it become `title`, and the final `Submit answers` / `Cancel` review screen uses `"Review answers"` (or `"Review · <Header>"`) with its `Key: Value` summary in `detail`. When the screen supports stepping back (`←/→ to switch` after ≥1 answered tab or on Submit, or `← to go back`), `can_go_back: true` is set with `BackKeys = ["Left"]` (moving `Up` to row 0 first if focus is off a regular row). Multi-select (`multiSelect: true`) renders `[ ]` / `[✓]` / `[✔]` checkboxes plus a `Next`/`Submit` row (which v2.1.353 indents to the option label column): prefixes are stripped into `selected`, swallowed `Next`/`Submit` is stripped from the last option's description, `multi_select: true` is set, and `MultiSelectKeys` toggles changed digits FIRST while focused on a regular checkbox row (moving `Up` to row 0 first if focused on `Type something else` or `Next`/`Submit`, since digits are ignored on `Next`/`Submit` and typed as text on `Type something else`), then presses `Down` onto `Next`/`Submit` and `Enter`. Verified live on 2.1.353 in `aw=sandbox`; captured in `question-multiple.txt`, `question-plan-mode.txt`, `question-multiselect.txt`, `question-v2-multiselect.txt`, and `question-v2-submit.txt` |
| Plan approval (ExitPlanMode) | ✅ (2026-09-25) | `Claude has written up a plan and is ready to execute. Would you like to proceed?` with `1. Yes, and use auto mode` (`allow_always`), `2. Yes, manually approve edits` (`allow_once`), `3. Tell Claude what to change` (`choice`; its hint line `shift+tab to approve with this feedback` is not part of the label). No deny option → `kind: "question"`, Deny uses `esc`. The plan's own numbered steps above the dialog are not the menu. Digit 2 approved immediately. `plan-approval.txt` |
| Workspace trust | ✅ (2026-12-05) | Unnumbered arrow-key menu under `Accessing workspace:` (`❯ No, exit` / `Yes, I trust this folder`, footer `Enter to confirm · Esc to cancel`). `No, exit` starts focused, so `arrowKeys` maps `No, exit` → `["Enter"]` (`deny`) and `Yes, I trust this folder` → `["Down", "Enter"]` (`allow_once`); `esc` cancels. Verified live on 2.1.337 (`Down` + `Enter` trusted the sandbox folder and entered `idle`). `trust-folder.txt` |
| Prompt while working | ✅ | Claude queues typed messages while working → `PromptWhileWorking() = true` |
| Agents view (`← for agents`) | ✅ (2026-10-05) | `←` on an empty input (`/exit` did the same in this test) moves the conversation to the background: Claude's daemon resumes it as a fork with a new session id (the old transcript ends with `continued-in`, §3.2), and the pane shows Claude's agents list (`Needs input` / `Working` / `Completed`, with the owner's other background sessions) above a `❯ describe a task for a new session` box; `enter` opens the selected conversation (typing a task there starts a new background session), which then shows its name in the top rule. `ctrl+x` (pressed again to confirm) stops the selected session; a stopped one is removed from the list the same way. **The pane's title** (herdr-core's `title`) is `claude agents`, or `<n> awaiting input · claude agents`, while the list is up, and the shown conversation's title otherwise. **Pressing `←` mid-turn** makes herdr report `working` → `done` with the list on screen; the turn goes on in the background. **The pane's session reference keeps naming its first session** whatever the pane opens next: herdr-core reports none, and `pkg/herdr` takes it from `--resume`/`--session-id` in the foreground process's arguments, which the agents view does not rewrite: §3.3. Captures: `agents-view.txt` (visible), `agents-view-recent.txt` (`recent_unwrapped`, what the history fallback reads). **A dialog raised while the conversation is in the background is not on screen** (the list only says e.g. `approve Web Search`): the legacy `herdr` reported `done` (rule `live_prompt_box`, also with its 0.9.3 CLI) and nothing parses, so the watch cannot see or answer it; not re-checked on `herdr-core`. Back in the conversation the same dialog was `blocked` and parsed. Reopened conversations behave like normal ones (a dialog there was `blocked` by upstream's `bash_permission_prompt`) |

### 3.2 Transcript

| Item | Status | Value |
|---|---|---|
| Session reference | ✅ | herdr-core reports none: the bridge hands the adapter `kind="id"` with the session UUID from `--resume`/`--session-id` in the pane's `foreground.argv` (or `argv`), else the foreground PID, which `populateFromPID` resolves through `<config_dir>/sessions/<pid>.json`. The reader also accepts `kind="path"` |
| File location | ✅ | `<config_dir>/projects/<slug>/<session_uuid>.jsonl` |
| Slug | ✅ | The session's cwd with every `/` and `.` replaced by `-` (e.g. `/Users/me/Code/app` → `-Users-me-Code-app`) |
| Config dirs | ✅ | `claude_config_dirs` from the bridge config first, then every `~/.claude*` dir (`~/.claude`, `~/.claude-*`, …) holding a `projects` dir (a user's `CLAUDE_CONFIG_DIR` profiles), listed again on each lookup so a new profile needs no restart. `claude_config_dirs` is only for profiles outside that pattern. Try `<dir>/projects/<slug>/<uuid>.jsonl` in every dir; if none exists, glob `<dir>/projects/*/<uuid>.jsonl`. Several matches (a session copied into a backup profile): the most recently modified wins. An id with `/`, `\`, `*`, `?` or `[` is refused |
| Continued sessions | ✅ (2026-10-01) | Claude Code can continue a conversation in a new session and write `{"type":"continued-in","continuedInSessionId":"<uuid>",…}` as the old file's last line; a `--resume`ed pane keeps naming the old id. The reader follows these pointers (at most 8 hops, no loops, valid ids only) to the file the chain ends at (`followContinuation`, `pkg/agents/claude.go`) |
| Format | ✅ | JSONL. Each line has `type`, `uuid`, `timestamp`, `sessionId`, `isSidechain`, `message` |

| Titles | ✅ (2026-10-05) | `{"type":"ai-title","aiTitle":"…","sessionId":…}` at every user message, and in background sessions `{"type":"agent-name","agentName":"…",…}` with the same text. The latest one is the pane's terminal title while the conversation is on screen (all 14 live panes on 2026-10-05); a conversation without one yet shows `Claude Code` |

**Line kinds seen** (`type`): `user`, `assistant`, `attachment`, `system`, `queue-operation`, `last-prompt`, `ai-title`, `agent-name`, `continued-in`, plus others. `LastTurn` ignores every type except `user` and `assistant`; the title lines serve §3.3.

`message.content` is a string **or** an array of blocks with a `type` field:

| Line `type` | Block types seen | Meaning |
|---|---|---|
| `user` | string | A real user prompt |
| `user` | `tool_result` | Tool output — **not** a user prompt |
| `assistant` | `text` | Visible answer text |
| `assistant` | `tool_use`, `thinking` | Not answer text |

**`LastTurn` algorithm:**
0. Pick the transcript of the conversation the pane shows (§3.3).
1. Tail-read the file in growing windows, 256 KiB, then 1 MiB, then 4 MiB, until the window holds the query (step 3) or the whole file. Drop the first, partial line. A turn with many tool calls can put the query megabytes before the end (seen: 1.4 MB).
2. Skip lines with `isSidechain == true` (sub-agents).
3. **Query** = the last `user` line whose content is a string, or an array containing at least one `text` block and no `tool_result` block, and that is not a command wrapper (text starting with `<command-`, `<local-command-`, `<bash-` or `<system-reminder>`). Join its `text` blocks with `\n`. If even the 4 MiB window holds none, the query is empty and step 4 walks the whole window. A line with `isMeta: true` is Claude Code's own text, never the query: right after a turn end (`turn_duration`, §3.4; e.g. a background agent's notification) it starts a turn whose query is empty, or the summaries of the task notifications it holds (tagged with `query_sender: {kind: "system", label: "Claude"}`); anywhere else (e.g. a skill's text after its tool call) it is skipped. A background task's report (a user string starting with `<task-notification>`: a shell or an agent that finished, a monitor's event) is not the user's message either: its query is the `<summary>` of each notification in it, one per line (empty when it has none), and when non-empty carries `query_sender: {kind: "system", label: "Claude"}`.
4. **Response** = walk forward from the query line and collect `text` blocks from `assistant` lines. Whenever a `tool_use` block appears, reset the collection. Join the remaining blocks with `\n\n`. This yields the **final** answer segment after the last tool call. If the final assistant segment comes from `isApiErrorMessage: true` (API/network/auth error), `response_kind` is set to `"error"`; a subsequent non-error assistant text block supersedes it and leaves `response_kind` empty.
5. If the response is empty:
   - a `tool_use` (by `id`) that no `tool_result` (by `tool_use_id`) answered and no text after it: the turn waits on that call (an `AskUserQuestion`, or a permission herdr did not report as `blocked`) — `ErrNoReply`, naming the tool;
   - otherwise, with a query (step 3): the message is in the transcript and its answer is not — the turn still runs, or it ended with no text — `ErrNoReply`;
   - with no query either: no turn in the file — `ErrNoTranscript` (a screen capture would show nothing either).

   `ErrNoReply` publishes nothing, never a screen capture: the screen would hold the running turn's live progress, a message queued in the composer or the chrome over the input box (§6).
6. `LastTurn` fills `query`, `response`, `source`, and `asked_at` (the query line's `timestamp`) and `completed_at` (the turn's last timestamped line, normally its `turn_duration`) when the transcript has them. The bridge computes `HistoryItem.id` with `SessionRef.Value` as `session_value` (the UUID for `kind="id"`, the path for `kind="path"`), herdr's session even when §3.3 picked another, and stamps `completed_at` only when it is empty.

**`RecentTurns` (backfill)** reads the largest tail window (4 MiB) once and parses it as `LastTurn` does. It takes the last `max` main-chain `turn_duration` lines, newest first; for each, the query is the last user line after the previous turn end, the answer is `LastTurn` steps 3–4 on the slice up to this one, and `asked_at`/`completed_at` are the query line's and the `turn_duration` line's `timestamp`. A turn whose query lies before the window, or whose answer has no text, is skipped; an interrupted turn has no `turn_duration` and is never backfilled.

### 3.3 Which session the pane shows

The session reference the bridge has for a pane can name another conversation than the one on screen: in the agents view (§3.1) it keeps naming the pane's first session while the pane opens others, Claude's background workers inherit the `HERDR_PANE_ID` of the pane that started the daemon (seen: a spare carrying a pane that no longer exists), and the PID index can list a session the pane has already moved on from. Reading it then gives an older reply or none. The pane's title (`SessionRef.Title`, from herdr-core's `title`) is the shown conversation's title (§3.2), so `sessionPath` (`pkg/agents/claude_session.go`) checks it. Read-only, on the same history trigger, by the exception in `AGENTS.md` §1.1:

1. Resolve the session as §3.2 says (argv, else the PID index; following `continued-in`). No pane title, or a title equal to the transcript's latest `aiTitle` or `agentName` (tail windows as in step 1 of `LastTurn`): use it.
2. Otherwise find the **profile**: the config dir above its transcript (`<dir>/projects/<slug>/<id>.jsonl`), else the one whose session index lists the id (a background worker with no transcript yet). Neither: `ErrNoTranscript`. Other profiles are never searched.
3. Read that profile's **session index**: `<dir>/sessions/<pid>.json`, one per running Claude process (`kind` `interactive` or `bg`; fields used: `sessionId`, `cwd`; samples: `testdata/claude/session-index-*.json`). Only file names of digits + `.json` (never the `.key` files next to them), at most 256 entries of at most 64 KiB. An interactive entry keeps its first `sessionId` after `←` (it may also hold `parkedJobId`); its `continued-in` chain leads to the live session. `daemon/roster.json` is never read (it carries auth material).
4. For each entry, resolve its transcript in that profile, follow `continued-in`, and keep those whose latest title is the pane's title (counted once per final file).
5. One match: read it. Several: the one whose entry `cwd` is the pane's cwd, else `ErrNoTranscript` (ambiguous). None:
   - the reference has no transcript: `ErrNoTranscript`;
   - the pane title is `Claude Code` (untitled) while its transcript has a title: `ErrNoTranscript` (another conversation);
   - otherwise nothing contradicts the reference (terminal titles turned off, a title set by something else): use it.

Every `ErrNoTranscript` here carries its reason with session ids only (first 8 characters), never titles; the bridge logs it and falls back to the screen, which shows the pane's own conversation. Verified live (read-only) on 2026-10-05 on 11 Claude panes (with the legacy `herdr`, which reported the session itself), and the agents-view case in `aw-sandbox`: the pane's session kept naming its first session while the pane showed a second background session; the title found it (`TestClaudeSessionPath_AgentsView` reproduces it).

### 3.4 Turns that end while the pane stays `working`

| Item | Status | Value |
|---|---|---|
| The gap | ✅ | With background agents or tasks running, a pane can stay `working` even after a turn ends, so no status transition marks it. The bridge checks working panes every 4 s (`TurnCheckInterval`, `pkg/bridge/engine.go`) to detect turn ends and live task plan steps directly from the transcript |
| Turn-end record | ✅ (2026-10-05) | Right after a turn's final answer (`stop_reason: end_turn`) Claude writes `{"type":"system","subtype":"turn_duration","durationMs":…,"messageCount":…,"pendingBackgroundAgentCount":…,"uuid":…,…}` (`pendingBackgroundAgentCount` only while background agents run), then a `stop_hook_summary` line. A background agent's report starts the next turn as an `isMeta` user line |
| Background count | ✅ (2026-10-05) | `pendingBackgroundAgentCount` is written **only at turn ends**; nothing in between says an agent finished. It stays current anyway because Claude, idle, starts a turn for every report it gets (an `isMeta` user line, or a user string starting with `<task-notification>`, after an `enqueue`/`dequeue` pair of `queue-operation` lines), and that turn ends with the new count. Reports that arrive mid-turn are absorbed by that turn (`queue-operation` `remove`, reason `absorbed_mid_turn`). On the owner's transcripts that use background agents (≈10 400 pairs of consecutive turn ends): after a turn end with a count > 0, the next turn started from a report 1 477 times and from a prompt 36 times; the count fell 859 times, always at a turn end. A report can leave the count unchanged (a background shell task's, or a new agent launched in that turn). The coordinator pane's replay (1 155 lines) went 1 → 4 → 4 → 4 → 3 → 2 → 1 → 1 → (none) with a report turn between each. A report-driven turn end can also carry **no** count while agents still run (`absent` on 2.1.301), and the reader reports 0 for any end a newer turn has already followed (step 4 of `LastCompletedTurn`), so a wait whose reports arrive faster than the bridge's 15 s check can stay uncounted: a 2026-10-16 sandbox run with two subagents (transcript counts 1 and 2) published no `background agents changed` at all through the wait. The owner's panes, whose subagents report only when they finish, publish normally (`wA:p34 from=0 to=1`, 2026-10-15). Between turn ends, after the bridge's 15 s check, the count can lag; an agent stopped without a report would never be subtracted (not observed) |
| Turn interrupted | ✅ (2026-10-05) | `esc` mid-turn writes `[Request interrupted by user…]` and, 93 times out of 104, no `turn_duration`. The count then stays 0 until the next turn end: the watch shows `Working` |
| Background shells and monitors | ✅ (2026-10-07) | Claude writes no count for them. Starts: a `Bash` result with `toolUseResult.backgroundTaskId` (also a foreground command moved to the background when it timed out: `timedOutAfterMs`), a `Monitor` result with `taskId`, `timeoutMs` and `persistent`. Ends: a `<task-notification>` with a `<status>` (in a user line, or, when it arrives mid-turn, in `queue-operation` and `queued_command` lines; one orphan summary lists several ids), a `TaskStop` result's `task_id`, a monitor's `[Monitor expired…]` event, or its `timeoutMs`. Replayed on the owner's 1 038 main transcripts: 7 359 tasks, 22 with no end (4 persistent monitors whose transcript went on for over 6 h, probably stopped from the UI, which leaves no marker). The start of a task still running lay more than 4 MiB before the end of its transcript for 230 tasks (72 over 16 MiB). herdr does **not** keep the pane `working` for them: with only a background shell left, the pane went `done` 4 s after the turn end (one sample, this repo's pane) |

**`LastCompletedTurn`** (`pkg/agents/claude_turnend.go`, the `TurnEndReader` of §1):
1. If the transcript picked for the same `SessionRef` last time has the same size and modification time, return the cached result (no read).
2. Otherwise pick the transcript (§3.3) and tail-read it in the windows of §3.2 step 1 until the window holds the last main-chain (`isSidechain` false) `turn_duration` line and the user message before it.
3. Cut the content where that line starts, and run steps 2–4 of `LastTurn` on what precedes it: a turn still being written is never read. The marker is that line's `uuid` (else its `timestamp`). An ended turn with no text gives a marker and no item. No `turn_duration` in the window: no marker.
4. **Background** = that line's `pendingBackgroundAgentCount` (absent: 0), unless a newer turn has started after it: then 0 (Claude is generating). A newer turn has started when a main-chain line after it is an `assistant` line, or a `user` line with text that is not a command wrapper (§3.2 step 3's list: a local command such as `/model`, `!` shell input and their outputs start no turn). `isMeta` lines (a report) and `<task-notification>` strings start one.

Replayed read-only on the owner's pane (2026-10-05): each of its last five turn ends, none of them seen by herdr, gave a new marker and its reply; a check costs 2–28 ms cold and microseconds when nothing changed.

**`BackgroundTasks`** (`pkg/agents/claude_tasks.go`, the background-task reader of §1):
1. If the transcript picked for the same `SessionRef` last time has the same size and modification time, count the cached tasks again (a monitor past its deadline drops out without a read).
2. Otherwise pick the transcript (§3.3, following `continued-in`) and read its last **16 MiB** (`backgroundTaskWindow`). Only lines that name `backgroundTaskId`, `taskId`, `task_id` or `task-notification` are parsed, and only on the main chain.
3. Replay them in order. **Start:** a user line whose `toolUseResult` has `backgroundTaskId` (a shell), or `taskId` and `timeoutMs` (a monitor; its deadline is the line's `timestamp` + `timeoutMs`, none when `persistent` or 0). **End:** a `<task-notification>` with a `<status>` or a `[Monitor expired` event, in a `queue-operation` `content`, a `queued_command` attachment's `prompt` or a user string (never in tool output), every `<task-id>` it lists; a `toolUseResult` whose `task_id` comes with a `Successfully stopped` message (`TaskStop`).
4. **Count** = the shells started and not ended, and the monitors started, not ended and not past their deadline.

Limits: a task started before the 16 MiB, or in the file a `continued-in` record points away from, is not counted (an undercount); a task stopped from Claude's UI leaves no record and counts until it leaves the window. Checked against a Python replay of the same rules on the owner's 1 038 transcripts (2026-10-07): the same counts for every file without a continuation; a 16 MiB read of the largest (107 MiB) costs about 30 ms.

---

## 4. Antigravity CLI (`agy`)

### 4.1 Menus

| Item | Status | Value |
|---|---|---|
| Approval menu | ✅ | Numbered vertical list inside a box. Header indicates tool/kind (e.g. `Command`, `Pending edit`, `Create file`). Captured in `permission-bash.txt`, `permission-edit.txt` and `permission-create.txt` (2026-10-05: `Allow creation of this file?` with `Yes, allow creation` / `No, deny creation`; its path line is not parsed into `detail`). Plan approval is unsupported (`.missing.md`) |
| Question | ✅ (2026-10-05) | New in 1.2.17 (`ask_question`): title `Question`, `Question 1/1: …`, numbered answers plus `Write-in...`, footer `↑/↓ Navigate · enter Select · esc Skip`. The digit answers at once; `esc` skips. `Write-in...` opens a `Your answer:` field that herdr reports `done` while the menu still parses, so the watch can neither answer nor dictate there. The question line is not parsed into `detail`. `question-multiple.txt` |
| Workspace trust | ✅ (2026-12-05) | Unnumbered arrow-key menu under `Accessing workspace:` (`> Yes, I trust this folder` / `No, exit`, footer `↑/↓ Navigate · enter Confirm`). Parsed via `arrowKeys` (`["Enter"]` / `["Down", "Enter"]` relative to `>`), `Yes, I trust this folder` → `allow_once`, `No, exit` → `deny`, `esc` exits cleanly. Verified live in `aw=sandbox`. `trust-folder.txt` |
| Startup auth flicker (`AuthSettleGrace`) | ✅ (2026-12-05) | `agy` briefly emits OSC 7501 `status.kind="auth"` (`Sign in required`) during startup before silent auth restores. `agyAdapter` implements `AuthSettler` (`2s`), so the bridge polls up to 2 s while nothing parseable is on screen before falling back to a non-interactive `kind: "auth"` prompt |
| Remote sign-in (`AuthModel`) | ✅ (2026-12-05) | Step 1 (`Select login method:`, `> 1. Google OAuth` / `2. Use a Google Cloud project`) is numbered but verified live to use arrow keys + `Enter` (`digit` does nothing), parsed as `kind: "auth"` with `arrowKeys`. Step 2 shows a line-wrapped `https://accounts.google.com/o/oauth2/auth?...` URL (redirecting to `https://antigravity.google/oauth-callback`) and an `authorization code...` paste box: parsed as `kind: "auth"` with unwrapped `auth_url` and `accepts_text: true`; `esc` returns to Step 1. Fixtures: `auth-method.txt`, `auth-code.txt` |
| Dialog detection | ✅ (2026-09-25) | The dialog replaces the input box (`>` between two rules); its tail is `↑/↓ Navigate · …` and `esc to cancel`. Same rule as Claude with `>` as the input line. Negative: `no-menu-idle-numbered-list.txt`; `no-menu-working.txt` is now captured while really working (`Generating...` spinner, herdr `working`) |
| herdr status with the dialog open | ✅ (2026-10-05) | `blocked` with herdr's own manifest `agy` 2026.10.05.1 (`Command`, `Create file` and `Question` checked live). Older manifests (before 2026.10.05.1) reported `done` (`permission-bash-herdr-done.txt`), or `working` with a background task running (`permission-bash-herdr-working.txt`). The bridge refuses dictation whenever `ParsePrompt` finds a menu, so these screens must parse |
| Digit selection vs arrows | ✅ | Digit selects immediately without Enter. |
| Cancel | ✅ | `esc` cancels/rejects standard commands (and `Create file`, 2026-10-05). **Crucial quirk:** In `Pending edit` file edits, Esc is explicitly disabled by the TUI (`"Esc disabled during file edits — press 1 to accept or 2 to reject."`), so `cancel_keys` for file edits is `["2"]`. |
| Prompt while working | ✅ | Agy queues typed prompts while working → `PromptWhileWorking() = true`. |

### 4.2 Transcript

| Item | Status | Value |
|---|---|---|
| Session reference | ✅ | `kind = "id"` from `--conversation` in the pane's `foreground.argv` (or `argv`), else `kind = "path"`; when the reference has no explicit id or path, the adapter resolves the conversation UUID strictly from the foreground PID's own open file descriptors (`presence/<uuid>.lock` → `conversations/<uuid>.db*` → `brain/<uuid>` via `lsof` on macOS or `/proc/<pid>/fd` on Linux). It never guesses by workspace CWD (`last_conversations.json` / `conversation_metadata.json`), so multiple `agy` panes in the same directory or a new pane before its first turn never cross-bleed histories |
| File location | ✅ | `~/.gemini/antigravity-cli/brain/<conversation_uuid>/.system_generated/logs/transcript_full.jsonl`. With `kind="id"`, build this path from the id |
| Format | ✅ | JSONL. Keys: `type`, `content`, `created_at`, `source`, `status`, `step_index`; `PLANNER_RESPONSE` also has `thinking`, `tool_calls` |
| Step types seen | ✅ | `USER_INPUT`, `PLANNER_RESPONSE`, `GENERIC`, `SYSTEM_MESSAGE` |

**`LastTurn` algorithm:**
1. Tail-read the file in growing windows (`256 KiB`, `1 MiB`, `4 MiB`) until the window holds the last `USER_INPUT` step (or the whole file).
2. **Query** = the last `USER_INPUT` step's `content` inside `<USER_REQUEST>…</USER_REQUEST>`, trimmed (or empty if `USER_INPUT` lies before the largest window). Antigravity 1.2.x appends `<ADDITIONAL_METADATA>` (local time) and sometimes `<USER_SETTINGS_CHANGE>` after it; content without the wrapper is used as is.
3. **Response** = `content` of the last `PLANNER_RESPONSE` after that query (or in the largest window) that has a non-empty `content` and an empty or missing `tool_calls`. `PLANNER_RESPONSE` steps with tool calls have no `content`. If an `ERROR_MESSAGE` step or a `PLANNER_RESPONSE` with `status == "ERROR"` carries an `error` string and no later successful `PLANNER_RESPONSE` follows, `response` is that `error` text with `response_kind = "error"`.
4. If there is no such response, return `ErrNoReply` when the transcript has steps (so the bridge does not fall back to a screen capture), or `ErrNoTranscript` when the file is missing/empty.
5. **Times:** `asked_at` = the `USER_INPUT` step's `created_at` (when in the window); `completed_at` = the chosen response step's `created_at`.

**`RecentTurns` (backfill)** splits the `4 MiB` tail at `USER_INPUT` steps; for each, the query and answer follow steps 2–3, and the times step 5. A turn with no text answer is skipped, and only the newest `max` are returned, newest first.

---

## 5. OpenCode (`opencode`)

### 5.1 Menus

| Item | Status | Value |
|---|---|---|
| Approval UI | ✅ (2026-09-25) | Drawn inside a `┃` frame at the bottom, in place of the input box (which ends with a `╹▀▀▀` line). `△ Permission required`, then `<icon> <action>`, a body, and a horizontal button bar `Allow once   Allow always   Reject` (footer `ctrl+f fullscreen  ⇆ select  enter confirm`). Icons/actions (from the 1.18.32 source; the first, second and fourth captured): `# Shell command` + `$ <command>`, `→ Edit <file>` + a diff, `→ Read <file>`, `← Access external directory <dir>` + `Patterns` / `- <glob>`, `% WebFetch <url>`, `✱ Glob/Grep "<pattern>"`, `⚙ Call tool <name>`. Detail = action, then any `$ …` / `Path: …` line, then `Patterns: …`. Captured: `permission-bash.txt`, `permission-edit.txt`, `permission-external-directory.txt`.<br>**V2 (2026-10-10):** same frame and title; the buttons are `Allow once   Always allow   Reject`. A shell request shows only `$ <command>` (no `# Shell command` line), so the detail is that line; an edit shows `→ Edit <file>` and a diff. Captured: `permission-bash-v2.txt`, `permission-edit-v2.txt` |
| Default permissions (V2) | ✅ (2026-10-10) | **V2 asks for nothing by default**: shell commands, edits and reads outside the project run without a dialog. Dialogs appear only with `"ask"` in the `permission` config (the captures used `shell`, `edit`, `external_directory` and `webfetch` set to `ask` in the sandbox's `opencode.json`) |
| Dialog detection | ✅ (2026-09-25) | Only the framed dialog counts: the button bar (or question footer) must be in the `┃` frame with no `╹` input-box line below it. There is **no** generic numbered fallback (it matched numbered lists in answers: `no-menu-idle-numbered-list.txt`) |
| Keys | ✅ (2026-09-25) | Buttons, not digits. Bindings (from the 1.18.32 source, checked live): Left/`h` previous, Right/`l` next, **both wrap** (Left on `Allow once` goes to `Reject`); Enter selects; esc = Reject. herdr has no Home/End keys (`invalid_key`), and there are no per-option shortcuts. **No key sequence reaches an allow button whatever the focus**, so keys assume the focus OpenCode sets when the dialog mounts: `Allow once` (reset on every new request and when coming back from the confirm stage; verified). `Allow once` = `["Enter"]`. `Allow always` opens a second stage (`△ Always allow`, `This will allow the following patterns until OpenCode is restarted`, `- <pattern>`, buttons `Confirm   Cancel`, Confirm focused), so it is `["Right", "Enter", "Enter"]` (`Right, Enter` alone left the dialog on that stage). `Reject` = `["esc"]`, focus-independent.<br>**V2 (2026-10-10):** same bindings, wrap and mount focus; esc rejects. **There is no Confirm stage:** Enter on `Always allow` applies it (the same command ran again without a dialog), so `Always allow` = `["Right", "Enter"]`. The parser tells the versions apart by the button label |
| Always-allow stage (V1 only) | ✅ (2026-09-25) | Parsed as its own prompt: `Confirm` (`allow_always`, `["Enter"]`), `Cancel` (`deny` by label, `["esc"]`). Its esc goes back to the first stage; it does not reject. `permission-always-confirm.txt` |
| Question tool | ✅ (2026-09-25) | Framed numbered list, description under each option (the option's `description`), last option `Type your own answer` (a free-text field, left out of the options), footer `↑↓ select  enter submit  esc dismiss`. Digits 1–9 pick an answer; a single question is submitted at once (digit 2 answered). esc dismisses (rejects) it. `question-multiple.txt`.<br>**V2 (2026-10-10):** the same, under a `Questions` heading; the title is still the question. Digit 2 answered. `question-multiple-v2.txt` |
| Cancel | ✅ | `esc` rejects the permission request / dismisses the question. For a sub-agent's permission, Reject opens a `Reject permission` stage with a text box (from the source; not captured). |
| Prompt while working | ✅ | OpenCode queues typed prompts while working and executes them when the current turn finishes → `PromptWhileWorking() = true`. V2: the same (2026-10-10). |

### 5.2 Transcript (SQLite)

| Item | Status | Value |
|---|---|---|
| Session reference | ✅ | `kind = "id"`, `value` = OpenCode session id (format `ses_…`), from `--session`/`-s` in the pane's `foreground.argv` (or `argv`). **A pane started without it has no reference** (herdr-core reports none, and OpenCode keeps no per-PID index), so `LastTurn` returns `ErrNoTranscript` and history falls back to the screen. Starting a pane with `opencode --session <id>` restores it |
| Database | ✅ | `~/.local/share/opencode/opencode.db` (WAL mode). OpenCode 1.18.32; the same file in 2.0.25 |
| Tables | ✅ | `message(id, session_id, time_created, time_updated, data)`, `part(id, message_id, session_id, time_created, time_updated, data)` |
| `message.data` JSON | ✅ | Has `role` (`user` / `assistant`), `time`, `modelID`, `providerID`, `finish`, … |
| `part.data` JSON | ✅ | `type` ∈ `text`, `reasoning`, `tool`, `step-start`, `step-finish`, `patch`, …; only `text` is read. Text is in `text` |

**Driver:** `modernc.org/sqlite` (pure Go, keeps the binary static). Open it read-only with `file:<path>?mode=ro&_pragma=busy_timeout(2000)`. Never write to this DB.

**`LastTurn` algorithm:**
```sql
SELECT id, time_created, data FROM message
WHERE session_id = ?
ORDER BY time_created DESC, id DESC
LIMIT 40;
```
1. **Query message** = the newest message whose `data.role == "user"`.
2. **Response message** = the newest message whose `data.role == "assistant"`, that is newer than the query message and that has text. OpenCode stores one assistant message per step; earlier steps are tool calls, with or without a line of text before them (`session-multistep.json`).
3. For each of the two, read its parts:

   ```sql
   SELECT data FROM part WHERE message_id = ? ORDER BY time_created, id
   ```

4. Join the `text` of the parts whose `type == "text"`. Skip `reasoning` and `tool`.
5. If either side is empty, return `ErrNoTranscript`.
6. **Times:** `asked_at` and `completed_at` are the two messages' `time_created` (Unix milliseconds), as RFC 3339 UTC.

**V2 (2.0.25, 2026-10-10):** V2 writes to `session_message(id, session_id, type, seq, time_created, time_updated, data)` and keeps the V1 tables (V1 sessions were copied over; their new turns go only to `session_message`). `type` ∈ `user`, `assistant` (one row per step), `synthetic` (e.g. a restart notice), `system`, `idle`, `compaction`. A user row's `data.text` is the message; an assistant row's `data.content` is a list like V1's parts (`text`, `reasoning`, `tool`). Sample: `session-v2.json`.

**V2 `LastTurn`**, tried first; the V1 algorithm runs only when the database has no `session_message` table or no user row for the session:
1. **Query** = `SELECT seq, time_created, data FROM session_message WHERE session_id = ? AND type = 'user' ORDER BY seq DESC LIMIT 1`, its `text`. Looked up alone, because a turn can have more than 40 steps (one had 43).
2. **Response** = the newest of `SELECT time_created, data FROM session_message WHERE session_id = ? AND type = 'assistant' AND seq > <query seq> ORDER BY seq DESC LIMIT 40` whose `content` has text (its `text` items joined), or — when a newer step finished with `finish == "error"` and a non-`"aborted"` `error.message` (API/network/provider error) — that error message with `response_kind = "error"`.
3. Empty query → `ErrNoTranscript`; query present with no assistant text/error yet → `ErrNoReply`.
4. **Times:** `asked_at` and `completed_at` are the two rows' `time_created` (Unix milliseconds), as RFC 3339 UTC.

**`RecentTurns` (backfill)** reads the last `max` user rows and, for each, the newest assistant row with text between it and the next user row (`session_message`); when V2 has no user row it takes the last `max`×8 messages of the V1 window (at most 400) and pairs each user with the newest assistant step with text before the next user. Turns without text are skipped; the items are newest first, with the times above.

⚠️ This schema is internal to OpenCode and may change between versions. On any SQL error, return `ErrNoTranscript`; a row whose JSON does not decode is skipped. Never crash. The screen fallback covers it.

---

## 6. Screen-capture fallback (every agent)

Used when an agent has no transcript reader, when the bridge has neither a session reference nor a foreground PID (`sessionRefFor`; herdr-core reports no session, so the reference comes from the pane's arguments: [`herdr-socket-api.md` §3](herdr-socket-api.md)), or when the reader returns an error other than `ErrNoReply`. Budgets (`pkg/bridge/engine.go`): 3 s for `LastTurn`, 3 s for the capture and, if it fails (a busy herdr took longer than that on 2026-10-05), one retry with 8 s; 15 s for the whole history capture.

1. Read the screen as `herdr-socket-api.md` §2.1 describes for history (the `recent_unwrapped` source, as text).
   - **No conversation on screen** (a `ViewDetector` says so: claude's agents view, recognised by `❯ describe a task for a new session`, `· space to reply ·`, `ctrl+x to delete` or `ctrl+x to confirm` among the last 4 non-empty lines): publish nothing.
2. Trim trailing blank lines.
3. Drop the agent's input box: cut everything from the last run of lines that contain only box-drawing characters (light or heavy: `─ │ ┃ ╹ ▀ …`), a prompt marker (`❯`, `>`) or a `┃` frame downwards, if found within the last 15 lines. The status lines under the box go with it.
4. **Last turn only** when the adapter recognises the user's message (`ScreenTurnReader`): the message becomes `query` and only what follows it the `response`, dedented:
   - **claude:** the message is echoed as `❯ text` (wrapped lines indented by 2); `⏺` marks the reply. A turn is complete only when a closing status line (`✻ <Verb> for <N>s · done <time>`, 2.1.301) follows the reply: the last echo with only live progress under it is the running turn, a message queued in the composer, or a dialog whose turn has no answer yet — no item, nothing is published. The reply is what lies between the echo and the closing line; the recap line, the update notice and the titled rule over the box come after it and are never part of it, and live-progress lines (`✢ Cooking… (10s · ↓ 121 tokens)`, `⎿  Tip: …`) are dropped. With no echo on the screen (the message scrolled off, a partial reply), the reply alone is kept, without that chrome. Fixtures: `no-menu-working-queued.txt` (a queued draft over the running turn: nothing), `no-menu-idle-queued-merged.txt` (the queued message answered: it is the turn's query).
   - **agy:** the message is echoed as `> text` (wrapped lines indented by 2).
   - **opencode:** the message is the last `┃`-framed block that is not a tool's; the `Thought · …` line and the footer (`▣  <mode> · <model> · <time>` in V1, `<mode> · <model> · <time> · <speed>` in V2) are dropped, and so is the sidebar on the right (text after a gap of 4+ spaces, or starting at column 40 or further). V2 frames tool calls too (`$ ls -la` and its output, `← Edit note.txt`, an answered `# Questions`): a block whose first line starts with a symbol and a space is a tool's, and framed lines are left out of the reply. A user message that starts that way (`- fix it`, `> note`, an emoji), in V1 too, is taken for a tool's: the query is then an older message on the screen, with everything after it as the reply; with none on the screen, the whole screen is kept. Fixtures: `no-menu-idle-shell-v2.txt`, `no-menu-idle-declined-v2.txt`.
   Otherwise the whole screen above the input box is kept.
5. **Tables drawn with box characters become markdown tables** (`pkg/agents/boxtable.go`), so clients handle one table form. A grid needs a top border with at least one junction (`┌─┬─┐`, also rounded, heavy or double) and rows whose cells match it; anything else, such as a one-column dialog box, stays as it is. Claude Code draws a separator under every row, so each group of lines between separators is one row, its wrapped lines joined per column. With a separator under the header only (or none), each line is a row, and a line with an empty first cell continues the row above. A missing bottom border (cut with the input box) ends the table at its last row. Fixture: `testdata/claude/table-box.txt`.
6. Keep the last 80 lines.
7. `HistoryItem{Source: "screen", Query: <message or "">, Response: <text>}`. A screen capture has no `asked_at`, and no `completed_at` either: the bridge stamps `completed_at` when it publishes the item.

---

## 7. Capturing fixtures

The procedure (cases, key checks, golden format, transcript samples, scrubbing) is the `capture-fixture` skill: `.agents/skills/capture-fixture/SKILL.md`.
