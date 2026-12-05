# Agent Watch — System Architecture

Agent Watch provides remote monitoring, approval, and WhatsApp-style conversation control for coding agents running under `herdr-core` across one or more machines, from Android phones and Wear OS watches — without a VPN, Tailscale, or inbound host ports.

This document is the **system-wide map**. Each layer owns its own detailed specification (`AGENTS.md` §0); follow the links below rather than expecting constants or schemas to be repeated here.

---

## 1. Topology

```
  Machine(s) (macOS / Linux)             Cloud VPS                          Clients (Android)
  ┌───────────────────────────┐          ┌───────────────────────────┐      ┌────────────────────────┐
  │ coding agents (Claude,    │          │ agent-watch-relay         │      │ Phone (:mobile)        │
  │ AGY, OpenCode, …)         │          │  • multi-host state hub   │◄────►│  HTTPS + SSE /v1       │
  │   ▲                       │          │  • history store (30 d)   │      │  FCM data push + OTA   │
  │   │ PTY / status          │          │  • async delivery tracker │      └────────────────────────┘
  │   ▼                       │   WSS    │  • pairing & hashed auth  │
  │ herdr-core (default.sock) │ outbound │  • push dispatcher (FCM)  │      ┌────────────────────────┐
  │   ▲                       │─────────►│  • Android OTA APK host   │◄────►│ Watch (:app, Wear OS)  │
  │   │ JSON-RPC / NDJSON     │  /v1/host│                           │      │  HTTPS + SSE /v1       │
  │   ▼                       │          └───────────────────────────┘      │  FCM data push + OTA   │
  │ agent-watch-bridge        │                                             └────────────────────────┘
  │  (macOS: .app wrapper;    │
  │   Linux: systemd --user)  │
  └───────────────────────────┘
```

---

## 2. Component Boundaries

| Component | Package / Dir | Owns | Single Home for Details |
|---|---|---|---|
| **Shared contracts** | `pkg/model/`, `android/core/.../model/` | Additive JSON shapes for REST, SSE, and bridge WebSocket | [`docs/reference/contracts.md`](reference/contracts.md) |
| **herdr client** | `pkg/herdr/`, `pkg/herdrtest/` | Agent-agnostic JSON-RPC socket client and fake socket for tests | [`docs/reference/herdr-socket-api.md`](reference/herdr-socket-api.md) |
| **Agent adapters** | `pkg/agents/` | All agent-specific behavior: menu parsing, option roles, keys, on-demand transcripts, screen fallback | [`docs/reference/agents.md`](reference/agents.md) |
| **Host Bridge** | `pkg/bridge/`, `cmd/bridge/`, `pkg/relayclient/` | `herdr` ↔ relay translation, live safety validation before acting, macOS presence (`ioreg`), macOS unified app (`Agent Watch Bridge.app`) | [`cmd/bridge/macos/README.md`](../cmd/bridge/macos/README.md), [`ADR-0002`](adr/0002-unified-macos-bridge-app.md) |
| **Cloud Relay** | `pkg/relay/`, `pkg/push/`, `cmd/relay/` | Multi-host state aggregation keyed by `(host, pane_id)`, history retention while hosts sleep, async prompt delivery tracking, pairing/auth, FCM push dispatch, OTA APK hosting | [`deploy/relay/README.md`](../deploy/relay/README.md), [`contracts.md`](reference/contracts.md) |
| **Android Clients** | `android/` (`:core`, `:mobile`, `:app`) | Independent first-class phone and Wear OS apps sharing `:core` (network, SSE engine, models, OTA update state machine, notification dismissal) | [`android/ARCHITECTURE.md`](../android/ARCHITECTURE.md) |

---

## 3. Core Flows

1. **Live State & History:** `herdr-core` emits terminal lifecycle events → Bridge performs debounced `terminal.list` (and on-demand screen/transcript reads) → Bridge pushes `snapshot` / `agent_update` / `history_item` over outbound WSS → Relay stamps the authenticated `host` id, persists history, and fans out SSE events (`snapshot`, `agent`, `agent_removed`, `host`, `history`, `message_status`) to all paired devices.
2. **Async Prompt Delivery:** Phone submits `POST /v1/hosts/{host}/agents/{pane_id}/prompt` with `async: true` and `client_message_id` → Relay replies `202 Accepted` (`✓`) and dispatches to the host bridge (holding briefly if the host is offline) → Bridge re-validates live state and runs `herdr-core terminal.send` → Relay streams SSE `message_status` (`delivered` → `✓✓`, or `failed`). See [`ADR-0003`](adr/0003-three-hop-async-message-delivery.md).
3. **Approvals & Questions:** Always synchronous. Clients send `(expected_seq, fingerprint, option_id)` — never raw keystrokes. Bridge re-lists, re-reads the visible screen, re-parses the prompt, verifies the fingerprint, claims the action once (`DoClaim`), and maps `option_id` to keys inside `pkg/agents`. See [`ADR-0004`](adr/0004-command-safety-and-optimistic-concurrency.md).
4. **Push & Presence:** Relay dispatches data-only FCM pushes with anti-spam debouncing, `resolved` dismissal events, and host-presence holdback (*Only Notify When Away*); each Android client builds its own local-only notifications so phone alerts never mirror onto the watch. See [`ADR-0005`](adr/0005-data-only-push-and-presence-holdback.md).

---

## 4. Architecture Decision Records

| ADR | Decision |
|---|---|
| [`ADR-0001`](adr/0001-mobile-md3-whatsapp-alignment.md) | Mobile Material Design 3 and WhatsApp ergonomics alignment |
| [`ADR-0002`](adr/0002-unified-macos-bridge-app.md) | Unified macOS Bridge app (`Agent Watch Bridge.app`) |
| [`ADR-0003`](adr/0003-three-hop-async-message-delivery.md) | Three-hop async message delivery (`clock → ✓ → ✓✓`) and idempotency |
| [`ADR-0004`](adr/0004-command-safety-and-optimistic-concurrency.md) | Command safety, role-by-label parsing, and optimistic concurrency |
| [`ADR-0005`](adr/0005-data-only-push-and-presence-holdback.md) | Data-only local push notifications and host presence holdback |
| [`ADR-0006`](adr/0006-agent-adapter-quarantine-and-on-demand-transcripts.md) | Agent adapter quarantine and on-demand transcript reads |
| [`ADR-0007`](adr/0007-subsession-communities-and-peer-messages.md) | Sub-session communities and peer agent messages |
