---
status: accepted
---

# Extended Prompts: Multi-Select Questions, Multi-Step Progression, and Remote Auth Input

[ADR-0004](0004-command-safety-and-optimistic-concurrency.md) restricted answering a blocked prompt to sending a single semantic `option_id` while refusing all free-text input on blocked panes, and assumed each `StateChangeSeq` corresponded to one static prompt. Real coding-agent flows break those assumptions: Antigravity's headless/OAuth sign-in requires opening a URL and pasting an authorization code while blocked, Claude Code's `AskUserQuestion` supports multi-select checkboxes and multi-step tab wizards at a single `StateChangeSeq`, and agents can transition between blocked states (e.g. startup auth → folder trust) without changing `status_ms`.

We extend the prompt contract and bridge execution rules with four strict boundaries:

1. **Four `PromptKind` values (`permission`, `question`, `auth`, `unknown`):** Workspace trust (`"Yes, I trust this folder"`) maps to `permission` with `allow_once` (still device-unlock gated on notifications). Sign-in challenges use `auth`, with optional selectable `options`, an unwrapped `auth_url`, and `accepts_text: true` when the screen presents a code/key paste box.
2. **Scoped text submission while blocked (`auth` only):** `AnswerRequest.text` is accepted by the bridge *only* when the live re-parsed screen has `accepts_text == true` and matches `expected_seq` + `fingerprint`. Submitted text is never logged (length only), never persisted in history or the chat outbox, never accepted from notifications, and masked with a visibility toggle in the mobile UI. General free-text answers inside `question` prompts remain out of scope for now.
3. **Atomic multi-select answers (`option_ids`):** Multi-select prompts (`multi_select: true`) collect selections locally in the mobile UI and send `option_ids: []string` in one request. The bridge validates the live fingerprint once and dispatches the toggle + submit key sequence atomically under a single `DoClaim`.
4. **In-place blocked progression and adapter-scoped auth settle grace:** The bridge re-parses when `StatusMsg`/`StatusKind` changes at the same `StateChangeSeq` (guarded by a monotonic `promptGen`) and schedules a brief post-answer re-parse while a pane stays blocked so multi-step wizards advance live over SSE. Adapters may declare an `AuthSettleGrace()` (used by `agy` to absorb its brief startup `"Sign in required"` flicker only when `status.kind == "auth"` has no parsed screen yet), keeping `pkg/bridge` agent-agnostic ([ADR-0006](0006-agent-adapter-quarantine-and-on-demand-transcripts.md)). Push notifications ([ADR-0005](0005-data-only-push-and-presence-holdback.md)) re-notify only on `unknown → parsed` upgrades and stay silent on `parsed → parsed` steps.

## Consequences

- Older clients ignore additive fields (`multi_select`, `step`, `selected`, `auth_url`, `accepts_text`) and render `auth` through the `unknown` fallback; Wear OS renders clean glanceable fallback cards for `auth` and `multi_select` while `:mobile` provides full interactive UI.
- Any future support for free-text `question` answers (`"Type something."` / `"Write-in..."`) can build on `accepts_text` + `AnswerRequest.text` without changing the safety model.
