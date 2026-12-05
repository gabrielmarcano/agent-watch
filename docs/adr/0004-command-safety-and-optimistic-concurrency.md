---
status: accepted
---

# Command Safety and Optimistic Concurrency

Because the relay and mobile/watch clients can approve tool permissions and send prompts into live coding agents on the owner's machines, every remote action is treated as a remote-execution boundary (`docs/GUIDE.md` § Security Model, `.agents/rules/herdr-integration.md`).

We enforce a defense-in-depth execution pipeline rather than trusting client-supplied actions or cached state:

1. **Clients never supply raw keys:** Clients send semantic `option_id` values or prompt text; key sequences exist only inside `pkg/agents` on the host bridge. Option roles (`allow_once`, `allow_always`, `deny`, `choice`) are always derived from option **labels**, never by list position (e.g. option `2` in Claude Code is `allow_always`).
2. **Live re-validation on the bridge before acting:** Every command carries the `state_change_seq` (and `fingerprint` for approvals/cancels) shown at tap time. Right before pressing keys or typing text, the bridge runs its own fresh `terminal.list`, verifies `expected_seq`, re-reads the visible terminal screen (`terminal.read`), re-parses the menu, and compares the prompt `fingerprint`. Any mismatch aborts without sending bytes.
3. **At-most-once execution (`DoClaim`) and per-pane serialization:** Commands targeting the same pane execute one at a time, and each action claims `(pane, seq, fingerprint/text hash)` *before* invoking `herdr-core` — double-acting is worse than failing closed.
4. **Nested timeout budgets (inside-out):** Bridge < Relay < Client (`contracts.md` §2.4), so a client timeout implies the bridge has already given up; clients never auto-retry timeouts or `409` state conflicts.
5. **High-impact UX gates:** `allow_always` requires explicit in-app confirmation, `unknown` prompts offer only Cancel, and approving actions on phone notifications (`ALLOW`, `ANSWER`) are gated behind device unlock (`setAuthenticationRequired(true)` plus a keyguard check).

## Consequences

- Clients must always pass the exact `state_change_seq` and `fingerprint` rendered on screen at tap time and disable/lock approval controls until state advances.
- Adding a new agent adapter requires explicit label-to-role parsing and fixture tests; positional shortcuts are prohibited.
