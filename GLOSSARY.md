# Agent Watch

Remote monitoring, approval, and conversation control for coding agents running under `herdr` across one or more machines, from Android phones and Wear OS watches.

## Language

**Chat**:
A single conversation thread backed by one coding agent running in a `herdr` terminal pane.
_Avoid_: Session (in user-facing mobile UI)

**Machine**:
A computer (Mac or Linux host) running `herdr` and the bridge that hosts coding agents and allowed project roots.
_Avoid_: Device (when referring to a host computer), Host (in user-facing mobile UI)

**Agent**:
A coding agent CLI process (such as Claude, Antigravity, or OpenCode) managed inside a `herdr` pane.

**Prompt**:
An interactive approval, question, or sign-in challenge presented by a blocked agent that requires the owner's decision or input.
_Avoid_: Dialog, Alert

**Turn**:
One completed message (from the owner or a peer message from another agent) and agent reply pair recorded in a chat's history.
_Avoid_: Exchange, Entry

**Task plan**:
An ordered list of live progress steps an **Agent** publishes while working on a **Turn**, cleared once the turn finishes.
_Avoid_: Prompt step, Todo list, Roadmap

**Bug report**:
A diagnostic report captured from a mobile client with an optional note, screenshots or screen recordings, and active screen state, stored privately on the **Relay** for later triage.
_Avoid_: Feedback ticket, Crash dump

**Peer message**:
A message delivered to a chat by another agent (child, parent, sibling, or in another space) via `herdr` rather than typed by the owner.
_Avoid_: Child report, Relay message

**Sub-session**:
A child agent chat spawned by a parent chat inside `herdr` and linked to it by `parent_pane_id`.
_Avoid_: Child thread, Worker tab

**Community**:
A parent chat grouped together with its active sub-sessions into a single entry on the mobile chat list, opening into a session hub.
_Avoid_: Group chat, Folder

**Bridge**:
The host component that translates `herdr` socket state, commands, and on-demand transcripts to and from the relay. On macOS it runs as the unified desktop app (`Agent Watch Bridge.app`); on Linux it runs headless as a `systemd --user` daemon (`agent-watch-bridge`).
_Avoid_: Menu bar companion, Menu bar app

**Relay**:
The always-online server that aggregates live state across machines, stores chat history, manages pairing, and dispatches push notifications to clients.
