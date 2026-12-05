---
status: accepted
---

# Three-Hop Async Message Delivery and Idempotency

Agent Watch previously executed `POST .../prompt` as a single synchronous RPC from phone to relay to bridge to `herdr-core`. That blocked the composer until the full round-trip finished, failed immediately whenever a host bridge was momentarily reconnecting, and made it impossible for the phone to distinguish "left the phone and reached the relay cloud" (`✓`) from "arrived on the agent session" (`✓✓`).

We introduce an additive asynchronous delivery protocol (`contracts.md` §1.7, §2.2) across the relay, `:core`, and `:mobile`:

1. **Truthful three-stage progression:** Every outgoing prompt maps strictly to real network acknowledgements — **clock** (`SENDING`/`QUEUED`, still on phone), **single check** (`accepted` by the relay cloud via `202 Accepted`), and **double check** (`delivered` to the agent session after the host bridge validates safety guards and `herdr-core` accepts `terminal.send`, streamed over SSE `message_status` and reconciled via `AgentsSnapshot.messages`).
2. **Idempotent `client_message_id` and at-most-once bridge dispatch:** Clients send a UUID `client_message_id` so phone retries after a mid-response drop return the existing delivery status instead of duplicating input. Once the relay writes a command to a host WebSocket, an in-flight host disconnect fails rather than re-sending, preserving at-most-once typing on the host.
3. **Bounded offline-host hold with preserved `expected_seq`:** When `async: true` arrives while the target host is temporarily offline, the relay holds the prompt in `accepted` (bounded per pane and by TTL) and dispatches it when the host reconnects with `herdr_online`, using the original `expected_seq`. If the user interacted with that pane locally while offline or the pane became `blocked`, the bridge safely rejects it (`stale_state` / `agent_blocked`).
4. **Sync preserved for approvals and legacy clients:** `answer`, `cancel`, and `set_model` remain strictly synchronous, and omitting `async: true` keeps existing synchronous `200 OK` prompt behavior for Wear OS and notification quick-replies. Newer phones gracefully treat an older relay's synchronous `200 OK` (without `status: "accepted"`) as already `DELIVERED`.

## Consequences

- No bridge binary changes are required: existing bridges already confirm `terminal.send` via `CommandResultMsg`.
- Prompt text is never logged, never broadcast in `MessageStatus`, and is cleared from relay memory as soon as a delivery reaches `delivered` or `failed`.
- Back-to-back messages to the same chat serialize per pane so each prompt carries the fresh `state_change_seq` produced by the prior delivery.
