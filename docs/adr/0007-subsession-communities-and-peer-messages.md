---
status: accepted
---

# Sub-Session Communities and Peer Agent Messages

Modern coding-agent workflows routinely spawn child sub-agents via `herdr` (`hc run --bg`) and exchange messages directly between peer agents (`<hc from="…">`). Rendering every spawned sub-session as an equal top-level chat floods the mobile chat list and obscures which parent session owns them, while displaying raw peer wrappers as if the owner typed them misrepresents who triggered a turn.

We model multi-agent relationships cleanly in the shared contract and mobile UI (`contracts.md` §1.2, §1.4; `android/ARCHITECTURE.md` §5d):

1. **Sub-session communities (`parent_pane_id`):** When `herdr-core` reports a terminal's `parent`, the bridge publishes `parent_pane_id` on `AgentState`. On `:mobile`, a parent chat with one or more live child sub-sessions collapses into a single WhatsApp-Communities-style row in `ChatListScreen` showing the most urgent status and sub-session count. Opening it enters `SessionHubScreen` (Main session + live Sub-sessions), and any chat inside the family exposes a top-bar switcher sheet; if all sub-sessions exit, the hub automatically collapses into the parent chat.
2. **Per-device sub-session push policy:** Sub-agents frequently finish or pause without needing mobile alerts, so devices opt into `"none"` (default), `"blocked"`, or `"all"` sub-session pushes via `/v1/push/register`.
3. **Structured peer messages (`query_sender`):** When a turn's prompt originated from another agent or system notification rather than the owner, the adapter unwraps the clean text into `HistoryItem.query` and populates `query_sender` (`kind`, `pane_id`, `host`, `label`). Mobile renders it as a distinct tertiary-tinted collapsed card (never a right-aligned owner bubble) with one-tap navigation to the sender's chat when active.

## Consequences

- Top-level search still searches across all individual chats (including sub-sessions) so any child agent remains directly reachable.
- `parent_pane_id` and `query_sender` are additive optional fields: Wear OS and older clients safely ignore them without breaking.
