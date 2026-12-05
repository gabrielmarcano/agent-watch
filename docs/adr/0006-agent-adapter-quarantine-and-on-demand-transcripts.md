---
status: accepted
---

# Agent Adapter Quarantine and On-Demand Transcripts

Coding agent CLIs (`claude`, `agy`, `opencode`, `codex`, …) differ widely in their approval menus, key mappings, cancel sequences, prompt-while-working support, and transcript file formats, and they evolve frequently. Spreading CLI-specific assumptions across `pkg/herdr`, the bridge engine, the relay, or Android clients makes every CLI upgrade fragile.

We enforce two strict architectural boundaries (`AGENTS.md` §1.1–§1.2, `docs/reference/agents.md`):

1. **All agent-specific knowledge lives exclusively in `pkg/agents`:** Every CLI's menu parser, option-role classifier, key mapping, cancel keys, prompt-queueing capability, and transcript reader lives behind the `AgentAdapter` interface. Any agent `herdr-core` detects without a dedicated adapter still works via the generic adapter until promoted to first-class (`add-agent-adapter` skill). `pkg/herdr`, `pkg/bridge`, `pkg/relay`, and all clients remain strictly agent-agnostic.
2. **On-demand transcripts, never directory scanning or continuous tailing:** `herdr-core` exposes no reply text, and terminal screen captures lose markdown formatting. Adapters may read an agent's transcript *only* on demand (triggered by a `herdr` status transition, or a bounded stat-then-tail check while `herdr` reports `working`), and *only* the file named by `herdr`'s `agent_session` (plus its own continuation chain). Scanning directories for the newest file and continuous file-tailing sidecars are prohibited.
   - **Explicit narrow exception:** The Claude adapter may read `<config_dir>/sessions/<pid>.json` (read-only, on the same on-demand trigger, within the config dir of `agent_session`) solely to resolve conversation switches inside Claude's agents view that `herdr` does not observe (`docs/reference/agents.md` §3.3).
3. **Screen-capture fallback:** When a transcript is unavailable (e.g. plain `opencode` without `--session`), the bridge falls back to a bounded terminal screen capture tagged `source: "screen"` so clients render it verbatim in monospace rather than parsing it as markdown.

## Consequences

- Adding or fixing an agent adapter requires captured fixtures in `pkg/agents/testdata` (`capture-fixture` skill) and touches zero relay or client code.
- `pkg/agents` must not import `pkg/herdr`, and `pkg/relay` must not import `pkg/agents` or `pkg/herdr`.
