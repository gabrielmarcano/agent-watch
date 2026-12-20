# Agent Watch — Android Architecture (`:core`, `:app`, `:mobile`)

The Android codebase is organized as a multi-module Gradle project under `android/`:
- **`:core`**: Shared Android/Kotlin domain and data layer (network, models, key-value storage, update engine, notification dismissal, relay state machine).
- **`:app`**: The Wear OS wrist client (`androidx.wear.compose.material3`).
- **`:mobile`**: The Android phone messaging-style client (Material 3).

Both clients communicate with the relay's `/v1` API (`docs/reference/contracts.md` §1, §2, §4.1). Neither client talks to the host computer directly nor sends raw keystrokes. Build, install, and device verification procedures live in `.agents/skills/wearos-deploy/SKILL.md` (watch) and `docs/GUIDE.md` (phone).

---

## 1. Stack & Modules

- **`:core`**:
  - Models (`Contracts.kt`, `AgentKey.kt`) matching `pkg/model` with `@Keep` for R8.
  - OkHttp 4 + `okhttp-sse`, Gson.
  - Coroutines & Kotlin StateFlow.
  - `KeyValueStore` seam (`SharedPrefsKeyValueStore` + `InMemoryKeyValueStore`).
  - `UpdateController` 8-phase state machine over `UpdatePlatformPort`.
  - Notification dismissal and identity (`NotificationDismissal.kt`).
- **`:app` (Wear OS)**:
  - Jetpack Compose for Wear OS **Material 3** (`androidx.wear.compose.material3`): `AppScaffold`, `ScreenScaffold` + `TransformingLazyColumn` (native rotary, the clock scrolls away), `EdgeButton`, confirmation and alert dialogs.
  - Two tiles on ProtoLayout Material 3 (`Material3TileService`); complications (`androidx.wear.watchface.complications.datasource`).
  - System text input via `androidx.wear:wear-input` (keyboard, handwriting, voice).
  - Versions and SDK levels: `android/build.gradle.kts` and `app/build.gradle.kts` (its comment explains why Wear Material 3 stays on the 1.6 line).
- **`:mobile` (Phone)**:
  - Jetpack Compose Material 3 with edge-to-edge support (API 37 compile SDK).
  - WhatsApp-style conversation UI, reactive `MobileChatState` (pin/mute/hide, seen marks, optimistic outbox).
  - Local-only grouped notifications (data-only FCM pushes).
  - Multi-host browsing and unified single-screen `NewSessionController` over `SessionTransport` (with persisted recent projects).

---

## 2. Packages

### `:core`

| Package | What lives there |
|---|---|
| `model/` | `Contracts.kt`: mirrors `pkg/model` field by field; `AgentKey.kt`: host + pane id identity, token hashing, target resolution (`resolveTargetAgent`). |
| `data/` | `KeyValueStore`: thread-safe persistence seam (`SharedPrefsKeyValueStore` and `InMemoryKeyValueStore`). `Prefs`: application preferences over `KeyValueStore`, with synchronized atomic `recordResolvedSeq(agent, seq)`. `AgentStore`: merges SSE and refreshes by `AgentKey`. `HistoryMerge`: deduplicates by `id`, sorted newest first, capped at limit. |
| `network/` | `RelayClient`: stateless `/v1` REST/SSE client. `RelayEngine`: core SSE lifecycle, reconnect backoff, per-pane and global history, session options caching, and command execution. `RelayRepository`: Android façade over `RelayEngine`. `UiState`: immutable state containing `agents`, `history`, `paneHistory`, `hosts`, `sessionOptionsByHost`, `auth`, `connection`, `stale`. `NotificationDismissal.kt`: shared notification constants, URI generation, request codes, and dismissal helpers (`dismissResolved`, `dismissStaleApprovals`, `cancelAllNotifications`). |
| `update/` | `UpdateController`: pure 8-phase update state machine (`IDLE`, `CHECKING`, `UP_TO_DATE`, `AVAILABLE`, `DOWNLOADING`, `READY`, `NEEDS_PERMISSION`, `FAILED`) over `UpdatePlatformPort` seam. `UpdateManager`: Android wrapper used by `:app` and `:mobile`. |
| `approval/` | `RelayErrorKind`: client-neutral error classification (`classifyRelayError`) with `refresh` and `clearsOptimisticPrompt` semantics. `CommandFeedback`: maps errors to wrist-sized feedback strings while keeping texts identical. |

### `:app` (Wear OS)

| Package | What lives there |
|---|---|
| `approval/` | `PromptActions`: primary buttons by role (ALLOW only ever maps to `allow_once`; the answered-prompt lock). |
| `ui/theme/` | Fixed palette (no dynamic colour; every text pair ≥ 6.6:1) and `statusStyle()`: icon, word and colours per herdr status. |
| `ui/logic/` | Pure presentation logic with JVM tests: `attentionSections` (list order), `hostPages` and `pageStatus` (the list's pages and each page's notice and dimming, `listStatus`), `headPreview`/`tailPreview`, `ageOf`, relay URL checks. |
| `ui/components/` | `ScreenList` (`ScreenScaffold` + `TransformingLazyColumn`), `transformedItem`, age text, the system input intents (`PromptInput`, `TextInput`), `rememberPaneHistory` (observes `UiState.historyFor(agent)` and refreshes on screen start). |
| `ui/screens/` | Agent list, agent screen + `PromptSection`, dictation confirm (`DictationFlow`), full text, history, reader, pairing, settings. |
| `complication/` | `complicationContent` (state → count and the agent a tap opens, across online hosts), `complicationBadge` (glyph and how many need the user) and data source: `SHORT_TEXT`, `LONG_TEXT`, `MONOCHROMATIC_IMAGE`. |
| `tile/` | Quick Dictate (`tileContent`, `dictationTarget`, `QuickDictateActivity`); Agents (`agentsTile`: the two most urgent agents across online hosts, each opening its screen, and how many more); `TileCommon` (palette, 3 s fetch, launching into app with pane and host). |
| `util/` | `MarkdownFormatter` (plain previews; tables become one line per row), `MarkdownBlocks` (reader's block parser; tables become records). |

### `:mobile` (Phone)

| Package | What lives there |
|---|---|
| `ui/` | `MobileChatState`: process-wide reactive singleton over `ChatStateStorage` (`SharedPrefsChatStateStorage` + `InMemoryChatStateStorage`). `MobileApp` (docked M3 `NavigationBar` + `HorizontalPager` across Chats / Machines / Settings), `ChatListScreen` (search, stadium filter pills, machine sheet, unread count badges, outbox status icons, pin/mute/hide via `ChatSheet`), `ChatScreen` (borderless speech bubbles, `DevDoodlesWallpaper`, optimistic send + spring launch & delivery-icon morphing, exact-bottom scroll, peer message cards with chat-to-chat navigation, cumulative `"Read more"`), `ChatComposer` (morphing `Mic ↔ Send` with press-and-hold / hands-free voice dictation), `PromptPanel` (inline MD3 approval & question cards), `MarkdownReader` (clickable URLs, scrollable code blocks with Copy), `MobileSounds` (`SoundPool` conversation tones over `SoundPrefs`), `MachinesScreen` (fleet overview, pull-to-refresh, health pills, clickable agent status breakdown, available agent brand tags, shortened clickable project roots launching `NewSessionScreen` inside that root), `NewSessionScreen`, `SettingsScreen` (theme, dynamic color, conversation tones, muted/hidden chats, in-app OTA update check, unpair), `PairingScreen`. |
| `ui/logic/` | `NewSessionController` over `SessionTransport`, `Machines` (machine health, agent status breakdown, fleet overview, startability, home-path compaction), `OutboxDispatcher` over `PromptTransport` (optimistic delivery states, sequential per-agent sending, safe offline reconnect flush), `VoiceDictation` (on-device `SpeechRecognizer` state machine), `VoiceLanguage` (multilingual recognition intent config, device + IME language merging, badge formatting), `ChatEntries` (turn grouping, peer sender metadata, day separators), `MobileUiStability` (1.5 s silent reconnect grace period). |
| `ui/theme/` | `ThemePrefs`: theme persistence over `KeyValueStore`. Material 3 dynamic and sky-blue fixed themes (`ADR-0001`). |
| `push/` | `MobileMessagingService`: data-only FCM push receiver; `MobileNotifications`: local-only grouped notifications, quick reply, and unlock-gated approval actions. |

---

## 3. Data Flow & Engine Architecture

```
             GET /v1/agents, /v1/history          POST answer / cancel / prompt
 RelayClient ──────────────────────┐        ┌──────────────── (capped: contracts §2.4)
      ▲                            ▼        │
      │ SSE /v1/events      RelayEngine ── AgentStore + HistoryMerge
      │ (silence =               │
      │  reconnect)              ▼
      └──────────────── MutableStateFlow<UiState> ──► RelayRepository.state ──► UI
                                 │
                   hooks ────────┼──► RelayObservers.onAgentsUpdated (dismiss stale approvals)
                                 ├──► RelayObservers.onAuthCleared (cancel notifications, clear state)
                                 └──► PushRegistration.ensure (on every stream open)
 state collector (RelayRepository.init) ──► RelayObservers.onState (complication / tiles refresh)

 FCM ──► MessagingService ──► blocked / done / digest notifications
                          └──► resolved: dismiss the pane's approval
 Notification action ──► ActionReceiver / Service ──► RelayClient
```

- **One engine per process:** Managed via `RelayRepository.init(context)`. It listens for 401s process-wide (`RelayClient.unauthorizedListener`).
- **`RelayObservers` lifecycle:** Both `AgentWatchApp` and `MobileApplication` install `RelayObservers`:
  - `onAgentsUpdated`: Dismisses approvals that are no longer waiting.
  - `onAuthCleared`: Triggered on HTTP 401 (`onUnauthorized`), user unpairing/forgetting, or fresh pairing. Cancels active notifications and wipes client chat outboxes.
- **SSE lifecycle:** Started in `MainActivity.onStart`, stopped in `onStop` (battery). Notifications cover the background.
- **Network:** HTTPS only; release builds allow no cleartext (the debug build allows a local relay: `src/debug/res/xml/network_security_config.xml`). Host and pane ids are URL-encoded in paths. Commands go to `/v1/hosts/{host}/agents/{pane_id}/…` when the agent has a host, else to the older `/v1/agents/{pane_id}/…` (contracts §1.2).
- **Reconnect:** The backoff and silence rules of `contracts.md` §2.3; only a stream that delivered a `snapshot` resets the backoff. The SSE client's read timeout detects a silent (half-open) stream. First `snapshot` after reconnect re-fetches `GET /v1/history`.
- **Merging:** A refresh never overrides an agent that SSE touched after the refresh started; within an agent the higher `state_change_seq` wins. History from both sources is merged by `id`.
- **Per-pane history caching:** `UiState` owns `paneHistory: Map<AgentKey, List<HistoryItem>>` populated on demand via `RelayRepository.loadPaneHistory(agent, limit)`. `UiState.historyFor(agent)` dynamically merges and deduplicates global and pane history.
- **Host options caching:** `UiState` owns `sessionOptionsByHost: Map<String, SessionOptionsResponse>` loaded via `RelayRepository.loadSessionOptions(hostId)`.

---

## 3a. Several Hosts

Every herdr numbers its own panes, so `w1:p1` can exist on every host (contracts §1.2). An agent's identity is `AgentKey` (host, pane id), never the bare pane id:

- **Everywhere:** The store, Compose `key`s (`AgentKey.token`), nav routes, intent extras (`pane_id` and `host`) and URIs, notification ids, request codes and tags, resolved seqs, the pinned target, tile and complication extras, `SentAnswer`, commands and one agent's history.
- **No host (`""`):** A relay that predates hosts. `AgentKey.token` is then the pane id alone, so ids, URIs and stored values stay as they were. A key without a host from an intent, a tile or a pin saved before hosts finds its pane only while one host has it (`findAgent`), never by guessing between two; the agent screen shows such a pin as set by the same rule (`isPinnedTarget`).
- **Naming a host:** Only while the relay knows two or more (`hostNameFor`): the list page's header, a line on the agent screen and the dictation confirm, the tiles and the complication. With one host nothing names it. Pushes: the relay's `title` already names it (contracts §4.1); the app shows it as it is.
- **Online:** Each host has its own flags (`UiState.hosts`); `hostOnline` and `herdrOnline` are the relay's aggregates (contracts §1.5), used as before when the relay lists no hosts.
- **Tiles, complication and Quick Dictate:** Agents of online hosts only (an offline host's last known agents cannot be answered, so they leave the count and are never the target: `onlineAgents`, `targetCandidates`); "device offline" only when every host is (`allHostsOffline`), and then the Quick Dictate tile still names its target.

---

## 4. Wear OS Client (`:app`)

### 4a. What the Wear UI Must Use

```kotlin
RelayRepository.state: StateFlow<UiState>
data class UiState(connection, hostOnline, herdrOnline, agents, history, paneHistory, sessionOptionsByHost, stale: Boolean, auth: AuthState, hosts)
enum class AuthState { PAIRED, UNPAIRED, REVOKED }

RelayRepository.start(context) / stop()          // foreground only
RelayRepository.restart(context)                 // after pairing or re-pairing
RelayRepository.refresh()
RelayRepository.answer(agent: AgentKey, optionId, expectedSeq, fingerprint)   // agent: the shown AgentState's key
RelayRepository.cancel(agent, expectedSeq, fingerprint)   // pass the shown prompt's fingerprint
RelayRepository.prompt(agent, text, expectedSeq)
commandErrorFeedback(error, surface)             // the message to show for a failed command
```

- **Check `auth` first:** `UNPAIRED` or `REVOKED` → pairing screen, never the device-offline notice or an empty list.
- **`stale`:** The list is not backed by a live stream (before the first snapshot, reconnecting, stopped): dim it and show the connecting or relay-offline notice (`listStatus`), never the device-offline one.
- **Commands:** Use the `state_change_seq` and `fingerprint` of the `AgentState` shown at tap time; disable buttons while in flight and, after success, until the agent's state changes (`isAwaitingUpdate`); never auto-retry after a 409.
- **Pairing:** Save the token, then `RelayRepository.restart(context)`. Do not call `registerPush` or write `fcmRegisteredToken` (ignored); `FcmRegistrar` registers when the stream opens and records it only after the relay accepts it.
- **How the UI uses it:** `MainActivity` observes `auth` at runtime (anything but `PAIRED` → pairing; `REVOKED` adds `session_expired` line); each screen collects only its own slice of `state`; every command error goes through `commandErrorFeedback`.

### 4b. Screens

| Route | Screen |
|---|---|
| `pairing` | Relay URL (default `BuildConfig.DEFAULT_RELAY_URL`, edited with the system keyboard) and the 6-digit code |
| `agents` | One page per host in the relay's `hosts` order (`hostPages`), swiped sideways (`HorizontalPagerScaffold`, with a page indicator); each page: host's name, own notice line (`pageStatus`), only its agents. With 0 or 1 hosts, one page with every agent, no name and no indicator. Each page: sections by attention (`attentionSections`: needs you, done, working, idle, unknown state) across workspaces; each card: status icon, name (2 lines), agent logo and status word, background line when present, workspace; History and Settings |
| `agent/{host}/{paneId}` | `host` is `_` for no host. Name first (the label), then one fact per line: status, background line when present, status age, agent logo with workspace, agent's own title, host name with several hosts; prompt items (command head or `unknown` tail, View all, Deny · Allow, options with description, confirmation for `allow_always`); last reply with Read all (`headTailPreview`); Reply (system input) as edge button; "Pin to tile" |
| `dictation/{host}/{paneId}` | Text entered and target (with host name on own line with several hosts), then Send (Change enters it again) |
| `history?host=&paneId=`, `reader/{historyId}` | Cards with age: across all panes each card is named by session title, then query; one pane's history names session once in header, each card by query; answer rendered block by block |
| `settings` | Pair again, unpair, version |
| `text` | A command or screen tail in full |

### 4c. UX Rules

- **Target agent** for Quick Dictate and tile across online hosts (§3a): pinned agent (set only with "Pin to tile"; host and pane), else latest `done`, else the focused pane, else none (`resolveTarget` in `model/AgentKey.kt`, `resolveTargetAgent` in `model/Contracts.kt`). **The focused step never fires today:** herdr-core reports no focus, so the bridge publishes `focused: false` always (`contracts.md` §1.2), and a relay round-trip cannot tell which pane the person is looking at. With several online hosts it is skipped anyway (the owner's decision, 2026-10-11), so tile and Quick Dictate say there is no agent to dictate to. Never an arbitrary agent.
- **Prompt input** (Reply, Change, Quick Dictate): Wear's system RemoteInput, where the user picks voice, keyboard or handwriting. Not `ACTION_RECOGNIZE_SPEECH`: documented for voice only (`EXTRA_RESULTS`), and a prompt typed from the voice screen's keyboard never reached relay. RemoteInput has no voice-first option, so voice costs one tap. Never drop input silently (`ui/logic/InputResult.kt`): text in any known form goes to confirm screen; only backing out is silent; anything else shows a line and reject haptic. Logs carry result code and extra keys, never text.
- **Approvals:** Deny · Allow with the positive action on the right (Wear convention), full-height buttons 8 dp apart; every other option sits apart under More options, and `allow_always` asks for confirmation. An `unknown` prompt shows the screen tail, a line asking to answer on the device, and Cancel only; `auth` and `multi_select` question prompts show clean glanceable fallback cards (`"Sign in on phone or machine"` / `"Answer on phone or machine"`) and Cancel (`ui/screens/PromptSection.kt`).
- **Waiting on background agents:** A `working` agent with `background_agents` > 0 (`contracts.md` §1.2) has finished its turn: row and screen show done icon, colour and word, with count on background line (`agentStatus`, `ui/logic/AgentSections.kt`). Stays in Working section, while complication, tile and notifications keep `working`.
- **Background line:** What the agent still runs in the background on its own line: `2 agents · 1 shell · 1 monitor` (`background_shells` and `background_monitors`). Shells and monitors change no status, section or surface.
- **Short lines (the owner's rule, 2026-10-05):** A line that does not wrap is unreadable once long. Use short words, one fact per line, and put extra information on a line of its own instead of chaining with ` · `. Chain only short facts that always fit, such as section title and count (`Done · 2`). A long name gets its own line, cut at end.
- **Agent type:** Small monochrome logo, tinted like text beside it and sized in sp (`AgentLogo`; mapped via `agentBrand` in `ui/logic/AgentBrand.kt`), never the agent id as text; content description is agent's name. Converted from lobe-icons monochrome SVGs.
- **Readability and feedback:** Status is icon + word + colour, never truncated, colour never alone; no text under 12 sp, checked at font scale 1.24; feedback where the finger is (confirmation dialog plus haptics, errors right above buttons); no Back buttons (swipe to dismiss).

### 4d. Notifications

- One notification per agent (`AgentKey.token.hashCode()`: pane id's hash without host, §3a); digests use fixed id. Channels: `agent_blocked` (high), `agent_done` (default), `agent_watch_feedback` (low, silent action results).
- Every `PendingIntent` carries a data URI unique per agent and action (`agentwatch://notification/<action>/<pane>?host=<host>`, no query without host), so extras from different agents can never be swapped.
- `resolved` pushes and live state dismiss approvals that no longer match the agent, matched by host and pane; a late `blocked` is dropped against the last `resolved` seq of its (host, pane).
- Buttons (`blockedButtons`): Question answers, permission Allow and Deny, nothing for `unknown` prompt, then Open. Finished agent notification offers Reply (keyboard or voice → `prompt`). Action results: short confirmation (auto-dismissed after 3 s) or error message with Open.

---

## 5. Mobile Phone Client (`:mobile`)

### 5a. Reactive Chat State (`MobileChatState`)

- **Singleton ownership:** Instantiated in `MobileApplication` over `ChatStateStorage` seam (`SharedPrefsChatStateStorage` for production, preserving `"AgentWatchChatFlags"` and `"AgentWatchChatSeen"` SharedPreferences; `InMemoryChatStateStorage` for tests).
- **StateFlow exposure:** Exposes `val state: StateFlow<ChatStateSnapshot>` containing `pinned`, `muted`, `hidden`, `seen: Map<String, SeenMark>`, and `outbox: Map<String, List<PendingMessage>>`.
- **Pure query model:** `isPinned`, `isMuted`, `isHidden`, `shouldSuppressPush`, `seen(agent)`, `seenAt(key)`, and `pendingFor(agent, history, now)`. Never mutates outbox during Compose composition.
- **Synchronized mutations:** `togglePin`, `setMuted`, `unmute`, `setHidden`, `unhide`, `markSeen`, `addOutbox`, `claimOutboxSending`, `markOutboxAccepted`, `markOutboxDelivered`, `markOutboxQueued`, `markOutboxFailed`, `removeOutbox`, `reconcileOutbox`, and `clearAll`.
- **Three-stage optimistic outbox & reconnect flush (`OutboxDispatcher`):** Sending clears the composer immediately and inserts a `PendingMessage` (`SENDING` or `QUEUED`, clock icon = still on phone). The phone submits prompts with `async: true` and `client_message_id` (`contracts.md` §1.7, §2.2): when the relay replies `202 Accepted`, the bubble flips to `ACCEPTED` (single check = reached relay cloud, plays the sent tone); when the host bridge confirms arrival on the agent session (`herdr-core terminal.send`), the relay streams SSE `message_status` (`delivered`) and the bubble flips to `DELIVERED` (double check; `primary`-tinted double check once the completed turn appears in history). Only definitive phone-to-relay transport failures (`IOException` excluding `SocketTimeoutException`, or proxy `502`/`503`) auto-queue locally; timeouts, `409` state mismatches, blocked prompts, and relay-reported failures transition to `FAILED` with inline Retry/Discard and never auto-retry. Older synchronous relays gracefully skip `ACCEPTED` and transition directly to `DELIVERED`.
- **Auth reset:** `clearAll()` is invoked on HTTP 401 (`onUnauthorized`), user unpairing/forgetting, and fresh pairing via `RelayObservers.onAuthCleared`.

### 5b. Notifications

- **Grouped conversation notifications:** One active notification per unmuted chat under a summary group (`DIGEST_ID = 1000`).
- **Inline quick replies:** Uses Android `RemoteInput` for direct in-notification message sending.
- **Approval actions:** Approve and Deny actions marked with `setAuthenticationRequired(true)` to prevent accidental wrist/pocket activations.
- **Dismissal:** Automatically dismissed when agent state changes via `RelayObservers.onAgentsUpdated` and wiped on `RelayObservers.onAuthCleared`.

### 5c. New Chat Flow (`NewSessionController`)

- **State machine seam:** Controlled by `NewSessionController` over `SessionTransport` (`loadSessionOptions`, `listFolders`, `createSession`) and `RecentProjectsStore` over `KeyValueStore`.
- **Single-screen workflow:** Recent projects (pre-fill & confirm, persisted up to 5 deduplicated `(hostId, agentKind, folderPath)` entries, seeded from running agents when empty), inline Machine & Agent pills (with official `:core` brand vectors), collapsible Folder browser with clickable path breadcrumbs, and pinned name + Start bar (disabled when the chosen machine has no configured `session_roots`).
- **Error classification:** Relay errors are classified via `classifyRelayError` into `RelayErrorKind` and mapped to localized `@StringRes` in the phone UI.

### 5d. Conversation, Voice Dictation & Peer Messages

- **Composer & voice dictation (`ChatComposer`, `VoiceDictation`, `VoiceLanguage`, `VoicePrefs`):** `BasicTextField(state = TextFieldState)` composer with `KeyboardCapitalization.Sentences`, `autoCorrectEnabled = true`, and multi-line `TextFieldLineLimits` (the keyboard enter key inserts a newline) so IME composing spans, autocorrect, and swipe typing stay in sync without recomposing `ChatScreen` per keystroke. Morphing `Mic ↔ Send` circular action button backed by on-device Android `SpeechRecognizer`. Press-and-hold dictates and auto-sends on release; slide left cancels; slide up or quick-tap locks into a hands-free bottom tray with live waveform, timer, language switcher pill (`Auto` with API 34+ automatic language detection/switching across system locales and enabled keyboard languages, or an explicit BCP-47 language lock persisted via `VoicePrefs` and editable in both the tray and Settings), transcript preview, Delete, Pause/Resume segment accumulation, and Send.
- **Model & effort display and switching (`ChatScreen`, `ModelEffortSheet`):** Active `AgentState.model` and `AgentState.effort` (`formatModelEffort`) appear in the chat TopAppBar subtitle, Agent Details, and the `ModelEffortSheet` header; mid-session switches call `POST …/model` with the dedicated `set_model` timeout budget (`contracts.md` §2.4).
- **Inline prompts & live tail (`PromptPanel`, `LiveTail`):** Blocked approvals, questions, and sign-in challenges render as inline MD3 cards inside a single persistent `live-tail` slot (`LiveTail`: `Prompt`, `Working`, or `None`) with option labels from `pkg/agents` (never positional), confirmation for `allow_always`, scrollable monospace detail for `permission`/`unknown` vs wrapped prose or structured key-value review cards for `question`, horizontal scrollable wizard step pills (`prompt.steps`) and step badge on multi-step `question` prompts, select-then-submit radio cards (single-choice) and toggleable checkbox cards (`multi_select`) with atomic Submit, optional **Back** navigation (`prompt.can_go_back` → `AnswerRequest.navigate = "back"`) and deduplicated Cancel (`Esc`), and dedicated `auth` cards (login-method buttons, clickable unwrapped OAuth link, masked paste field with show/hide toggle, or clean `"Finish sign-in on <Machine>"` fallback; `ADR-0008`). When a working agent publishes live task plan `steps` (`contracts.md` §1.2), the `Working` bubble expands in place into a collapsible Herdr-style checklist (`1/4 steps · Working…` with `✓` / `●` / `○` rows) and clears automatically when the turn finishes. Once resolved, the prompt card dismisses cleanly with an upper-left genie-tuck animation (`genieDismissTransform`, anchored where the incoming bubble tail and `Working` indicator sit) before any `Working` indicator enters (never overlapping), while multi-step prompts crossfade horizontally in place. `LazyColumn` items set `fadeOutSpec = null` so swapped transient items never leave stuck disappearing layers.
- **Peer, system & error notices (`query_sender`, `response_kind`, sticky dates):** Turns sent by another agent (`query_sender.kind = "agent"`) via `herdr` render as collapsed tertiary-tinted peer cards with one-tap navigation to the sender's chat when that chat is active. Inline day separators (`Today`, `Yesterday`, full weekday within 7 days, else full localized date such as `November 29, 2026`), automated system notifications (`query_sender.kind = "system"` or `response_kind = "system"`), and provider/API/network error turns (`response_kind = "error"`) all share one centered WhatsApp-style notice pill (`ChatNoticePill`, `8 dp` corner radius, neutral `agentBubbleColor()` surface, `onSurfaceVariant` text, tap to expand long notices), and omit `"From …:"` prefixes in chat list previews. While the user scrolls the conversation, a floating sticky date pill pins at the top center showing the topmost visible section's day and fades out 1 s after scrolling stops (hiding automatically when that section's inline separator sits flush at the top).
- **Markdown & links (`MarkdownReader`):** Renders headings, lists, tables, horizontally scrollable fenced code blocks with one-tap **Copy**, cumulative `"Read more"` (`1,200` chars initial, `+2,500`/tap), and highlighted clickable web links.
- **Conversation tones, haptics & motion (`MobileSounds`, `SoundPrefs`, `MobileHaptics`):** Sound effects are intentionally limited to the Tier-1 active conversation loop — `MESSAGE_SENT` (on `clock → ✓`, or direct `clock → ✓✓` on older relays), `MESSAGE_RECEIVED` (live reply in an open chat), and `PROMPT_ARRIVED` (live prompt in an open chat) — played through a preloaded `SoundPool` (`USAGE_ASSISTANCE_SONIFICATION`, never requests audio focus, silent in Vibrate/Silent ringer modes, 180 ms per-sound cooldown) and toggled via **Settings → Notifications → Conversation tones** (default on). Navigation, filter pills, and controls use quiet haptics (`MobileHaptics`) only — never sound effects. Bubble entrance animations run only for live messages created or arriving while the chat is open (never replayed on initial load).
- **Settings (`SettingsScreen`):** Theme mode (System / Light / Dark), Material You Dynamic Color toggle, Conversation tones toggle, muted and hidden chat management, persistent **Check for updates** row with inline spinner and relay OTA install, and **Forget this phone**.

### 5e. Material Design 3 & Dynamic Color Rules (`:mobile`)

The phone client follows official Material Design 3 (M3) guidelines so **Dynamic Color** (Android 12+) adapts cleanly to any system wallpaper without losing contrast or hierarchy:

- **Semantic color roles only under Dynamic Color:** When Dynamic Color is active (`ThemePrefs.dynamicColor`), UI surfaces, bubbles, navigation chrome, chips, and sheets must read strictly from `MaterialTheme.colorScheme` semantic roles — never hardcoded hex values.
- **Tone-based surface container hierarchy (HCT):** M3 encodes depth through neutral tonal steps that invert direction between themes:
  - **Dark theme** steps *lighter* with emphasis (`surfaceContainerLowest` tone 4 → `surface` tone 6 → `surfaceContainerLow` tone 10 → `surfaceContainer` tone 12 → `surfaceContainerHigh` tone 17 → `surfaceContainerHighest` tone 22).
  - **Light theme** steps *darker* with emphasis (`surfaceContainerLowest` tone 100 → `surface` tone 98 → `surfaceContainerLow` tone 96 → `surfaceContainer` tone 94 → `surfaceContainerHigh` tone 92 → `surfaceContainerHighest` tone 90).
  - **Conversation contrast rule:** Never pair adjacent tiers (e.g. `surfaceContainerLow` vs `surface`) for chat canvas vs incoming agent bubble. Under Dynamic Color, dark mode pairs `surfaceContainerLowest` (canvas) with `surfaceContainerHigh` (borderless agent bubble); light mode pairs `surfaceContainer` (canvas) with `surfaceContainerLowest` (borderless agent bubble). Nested table/code cards inside an agent bubble step to `surfaceContainerLow` with a subtle `outlineVariant` hairline.
- **Interactive & paired "on" roles:**
  - `primary` / `onPrimary`: high-emphasis focal actions (Send, Start CTA, FAB, unread badge).
  - `secondaryContainer` / `onSecondaryContainer`: medium-emphasis active states (selected navigation indicator, selected filter chips, filled tonal controls).
  - `outlineVariant`: low-emphasis dividers, hairlines, and unselected borders (never harsh `outline` for decorative framing).
  - Always pair containers with their matching `on*` role (`onSurface`, `onSurfaceVariant`, `onPrimary`, `onPrimaryContainer`, `onSecondaryContainer`); never place hardcoded white/black text on dynamic surfaces or use container roles as text ink.
- **Semantic status exception:** Agent lifecycle status accents (`blocked`, `done`, `working`, `idle` in `Theme.kt`) stay fixed light/dark semantic colors so status meaning never shifts with wallpaper, and the status word always accompanies the color.
- **Modal bottom sheets:** Use M3 `ModalBottomSheet` (`surfaceContainerLow` container, centered drag handle, scrim, full-width on phone, max `640 dp` on large screens) for contextual pickers instead of legacy dropdown menus.
- **Shape, motion & insets:** Use consistent rounded container shapes (no sharp square children inside pill containers), spring-based transitions that respect Android's system animation scale, and explicit edge-to-edge inset handling (`statusBars`, `navigationBars`, `ime`).
- **Agent brand iconography & no emoji chrome:** Reuse `:core`'s official monochrome lobe-icons vector drawables via `agentBrand(agent)` (`ic_agent_claude`, `ic_agent_agy`, `ic_agent_opencode`, etc.) tinted with the paired MD3 `on*` role wherever an agent kind is presented (avatars, chat headers, new-chat agent pickers, recent projects), instead of bare text initials or raw ids alone. Never use raw Unicode emojis (e.g. `📁`, `✓`) as UI chrome or icons; always use crisp vector icons (`Icons.*` or `:core` vector drawables).
- **Approved alignment & overrides:** See [`docs/adr/0001-mobile-md3-whatsapp-alignment.md`](../docs/adr/0001-mobile-md3-whatsapp-alignment.md) (docked M3 `NavigationBar`, borderless stadium filter pills without checkmarks, sky-blue brand fixed palette, `primaryContainer` outgoing bubbles, `onSurface` `BigTitle` under Dynamic Color, and `onSurfaceVariant`-tinted `Dev Doodles`).

---

## 6. Testing & Verification

- **Pure JVM unit tests:**
  - `:core`: `RelayEngineTest`, `RelayEngineHistoryTest`, `RelayEngineAuthTest`, `UpdateControllerTest`, `CommandFeedbackTest`, `PrefsTest`, `KeyValueStoreTest`.
  - `:mobile`: `MobileChatStateTest`, `ChatEntriesTest`, `LiveTailTest`, `MachinesTest`, `OutboxDeliveryTest`, `MobileSoundsTest`, `MobileUiStabilityTest`, `NewSessionTest`, `VoiceDictationTest`, `VoiceLanguageTest`.
  - `:app`: `CommandFeedbackTest`, `AgentSectionsTest`.
- **Full verification** (per module; the root project has no aggregate `test`/`lint`/`assembleDebug` tasks), one Gradle build at a time:
  ```bash
  cd android && ./gradlew :core:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug \
    :app:assembleDebug :mobile:testDebugUnitTest :mobile:lintDebug :mobile:assembleDebug
  ```
