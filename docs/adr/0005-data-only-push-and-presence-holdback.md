---
status: accepted
---

# Data-Only Local Push Notifications and Host Presence Holdback

Agent Watch serves two Android clients simultaneously — a phone (`:mobile`) and a Wear OS watch (`:app`) — while the owner is often sitting right in front of the host computer. Sending server-rendered notification payloads or firing immediate pushes on every status change causes duplicate watch alerts (phone notification mirrored onto the watch alongside the watch's own push) and constant buzzes while actively typing at the Mac.

We standardize on four coordinated push decisions (`contracts.md` §4, `android/ARCHITECTURE.md` §4d, §5b):

1. **Data-only FCM payloads:** The relay never sends an FCM `notification` block; all values travel as strings in the `data` map so each client builds, formats, groups, and localizes notifications itself.
2. **Local-only phone notifications:** The phone app builds grouped `MessagingStyle` notifications with `setLocalOnly(true)` so Android never mirrors phone alerts onto the Wear OS watch, which receives and manages its own independent FCM notifications.
3. **Server-side anti-spam and `resolved` dismissal:** The relay's `push.Dispatcher` debounces transient transitions, collapses bursts into digests, and sends `resolved` data pushes so both phone and watch automatically dismiss approval notifications the moment an agent is answered on another device or on the machine itself.
4. **Opt-in host presence holdback (*Only Notify When Away*):** On macOS, the bridge reads input idle time and screen-lock state via `ioreg` and streams `host_presence` to the relay (`contracts.md` §3). While the owner is active at an unlocked Mac, the relay holds back pushes; locking the screen or exceeding the idle threshold releases pending alerts. Sub-session push filtering (`none` | `blocked` | `all`) is stored per device during `/v1/push/register`.

## Consequences

- Phone and watch each maintain independent FCM tokens, notification channels, and dismissal logic through shared `:core` (`NotificationDismissal.kt`).
- Presence holdback is intentionally macOS-only and opt-in; headless Linux hosts always deliver pushes immediately.
- Push failures are isolated and never affect relay state or SSE delivery.
