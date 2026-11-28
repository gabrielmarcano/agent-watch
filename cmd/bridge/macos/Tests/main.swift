import AppKit
import Foundation

// Test harness for cmd/bridge/macos/BarLogic.swift (no XCTest, no Xcode project).
// Run it with `make app-test`, which compiles BarLogic.swift + Tests/main.swift
// and passes a freshly built agent-watch-bridge binary + empty temp HOME.

var failures = 0
var checks = 0

@MainActor func check(_ cond: Bool, _ msg: String, line: Int = #line) {
    checks += 1
    if !cond {
        failures += 1
        print("FAIL (line \(line)): \(msg)")
    }
}

let args = CommandLine.arguments
let cli = args.count > 2 ? args[1] : ""
let fakeHome = args.count > 2 ? args[2] : ""

// Refuse to run the CLI against the real home directory.
if !cli.isEmpty {
    let realHome = String(cString: getpwuid(getuid()).pointee.pw_dir)
    let fake = URL(fileURLWithPath: fakeHome).resolvingSymlinksInPath().path
    let real = URL(fileURLWithPath: realHome).resolvingSymlinksInPath().path
    if fake == real || real.hasPrefix(fake + "/") {
        print("refusing to run: the fake HOME \(fakeHome) is (or contains) the real home \(realHome)")
        exit(2)
    }
}
let tmp = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("apptests-\(getpid())")
try? FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)

// MARK: decoding

let full = """
{
  "installed": false, "definition_error": "", "configured": true, "config_error": "",
  "running": true, "stale": false, "relay_connected": true, "herdr_online": true,
  "agents": 9, "blocked": 2, "last_error": "", "relay_error": "", "herdr_error": "",
  "relay_host": "relay.example.com", "push_presence": true, "pid": 1159, "updated_at": "2026-09-25T14:51:06Z",
  "age_seconds": 2, "version": "0.11.0 (c8aa72e)", "daemon_version": "0.11.0 (c8aa72e)",
  "relay_version": "0.9.1 (5a32851)", "service": "app",
  "definition_path": "",
  "binary": "/Applications/Agent Watch Bridge.app/Contents/Helpers/agent-watch-bridge",
  "config_path": "/Users/u/.config/agent-watch/config.toml",
  "state_dir": "/Users/u/.local/state/agent-watch",
  "status_path": "/Users/u/.local/state/agent-watch/status.json",
  "log_path": "/Users/u/Library/Logs/agent-watch-bridge.log",
  "relay_status": {"host_online": true}
}
"""
let decoded = decodeLocalStatus(full)
check(decoded != nil, "full status decodes")
check(decoded?.blocked == 2 && decoded?.agents == 9 && decoded?.relayHost == "relay.example.com", "fields decode: \(String(describing: decoded))")
check(decoded?.logPath == "/Users/u/Library/Logs/agent-watch-bridge.log", "log path decodes")
check(decoded?.pushPresence == true, "push_presence decodes")
check(decoded?.service == "app", "service decodes as app")
check(decoded?.relayVersion == "0.9.1 (5a32851)" && decoded?.daemonVersion == "0.11.0 (c8aa72e)",
      "versions decode: \(String(describing: decoded?.relayVersion))")
let sparse = decodeLocalStatus(#"{"running": true, "relay_connected": false}"#)
check(sparse?.running == true && sparse?.ageSeconds == -1 && sparse?.relayHost == "" && sparse?.relayVersion == "",
      "missing keys keep defaults")
check(decodeLocalStatus("not json") == nil, "garbage does not decode")

// MARK: backoff

check(restartBackoff(failures: 0) == 2, "backoff 0 -> 2")
check(restartBackoff(failures: 1) == 2, "backoff 1 -> 2")
check(restartBackoff(failures: 2) == 5, "backoff 2 -> 5")
check(restartBackoff(failures: 3) == 10, "backoff 3 -> 10")
check(restartBackoff(failures: 4) == 30, "backoff 4 -> 30")
check(restartBackoff(failures: 9) == 30, "backoff clamps at 30")

// MARK: the real CLI, with a throwaway HOME

if !cli.isEmpty {
    var env = ProcessInfo.processInfo.environment
    env["HOME"] = fakeHome
    env["HERDR_PLUGIN_STATE_DIR"] = "/should/be/stripped"
    let r = runProcess(executable: cli, arguments: ["status", "--json", "--local"], timeout: 5,
                       environment: childEnvironment(env))
    check(r.ok, "CLI status ran: \(r.failureDescription)")
    let st = decodeLocalStatus(r.stdout)
    check(st != nil, "CLI JSON decodes: \(r.stdout.prefix(200))")
    if let st {
        check(st.service == "app", "macOS CLI reports service=app, got \(st.service)")
        check(!st.configured && !st.running, "fresh home: not configured/running")
        check(st.stateDir.hasPrefix(fakeHome) && !st.stateDir.contains("should/be/stripped"), "HERDR_* stripped, state dir from HOME: \(st.stateDir)")
        check(deriveState(binaryFound: true, status: st, pollError: nil) == .notConfigured(st.configError), "fresh home is notConfigured")
    }
    let pr = runProcess(executable: cli, arguments: ["pair", "--json"], timeout: 5, environment: childEnvironment(env))
    check(!pr.ok && pr.failureDescription.contains("configure"), "pair without config fails with a hint: \(pr.failureDescription)")
}

// MARK: state derivation

func st(_ mutate: (inout LocalStatus) -> Void) -> LocalStatus {
    var s = LocalStatus()
    s.configured = true; s.running = true; s.pid = 4242
    s.relayConnected = true; s.herdrOnline = true
    s.agents = 9; s.relayHost = "relay.example.com"; s.version = "0.11.0"; s.daemonVersion = "0.11.0"
    s.logPath = "/l.log"; s.configPath = "/c.toml"; s.ageSeconds = 2; s.service = "app"
    mutate(&s)
    return s
}

let cases: [(String, LocalStatus?, String?, Bool, Int32?, String, BarState)] = [
    ("binary missing", nil, nil, false, nil, "", .binaryMissing),
    ("poll error", nil, "timed out", true, nil, "", .statusUnavailable("timed out")),
    ("connected (owned)", st { _ in }, nil, true, 4242, "", .connected),
    ("connecting (owned)", st { $0.relayConnected = false }, nil, true, 4242, "", .connecting),
    ("connecting (just spawned, status.json still stopped)", st { $0.running = false }, nil, true, 4242, "", .connecting),
    ("relay error", st { $0.relayConnected = false; $0.relayError = "relay rejected the host token (HTTP 401)"; $0.lastError = $0.relayError }, nil, true, 4242, "", .relayError("relay rejected the host token (HTTP 401)")),
    ("herdr offline", st { $0.herdrOnline = false; $0.herdrError = "herdr unreachable at /s" }, nil, true, 4242, "", .herdrOffline("herdr unreachable at /s")),
    ("stale", st { $0.stale = true; $0.ageSeconds = 40 }, nil, true, 4242, "", .stale(40)),
    ("external instance (not owned)", st { $0.pid = 9999 }, nil, true, nil, "", .externalInstance(9999)),
    ("external instance (different PID)", st { $0.pid = 9999 }, nil, true, 4242, "", .externalInstance(9999)),
    ("stopped", st { $0.running = false; $0.lastError = "" }, nil, true, nil, "", .stopped("")),
    ("stopped with status error", st { $0.running = false; $0.lastError = "config gone" }, nil, true, nil, "", .stopped("config gone")),
    ("stopped with supervisor error", st { $0.running = false; $0.lastError = "" }, nil, true, nil, "Bridge exited with status 1", .stopped("Bridge exited with status 1")),
    ("not configured", st { $0.running = false; $0.configured = false; $0.configError = "config missing" }, nil, true, nil, "", .notConfigured("config missing")),
    ("running beats a broken config", st { $0.configured = false }, nil, true, 4242, "", .connected),
]
for (name, status, err, found, ownedPID, supErr, want) in cases {
    let got = deriveState(binaryFound: found, status: status, pollError: err, ownedPID: ownedPID, supervisorError: supErr)
    check(got == want, "\(name): got \(got), want \(want)")
}

// MARK: presentation

let connected2 = st { $0.blocked = 2 }
let p2 = present(state: .connected, status: connected2, ownedRunning: true)
let p2Text = ([p2.headline, p2.tooltip, p2.hint ?? ""] + p2.details).joined(separator: " ").lowercased()
check(!p2Text.contains("block") && !p2Text.contains("agents") && !p2Text.contains("waiting"), "no agent/blocked talk: \(p2Text)")
check(p2.headline == "Connected to relay.example.com", "connected headline: \(p2.headline)")

let p0 = present(state: .connected, status: st { _ in }, ownedRunning: true)
check(p0.tooltip == "Agent Watch Bridge: connected to relay.example.com", "tooltip: \(p0.tooltip)")
check(p0.canStop && p0.canRestart && p0.canPair && !p0.canStart, "running: stop/restart/pair, no start")

let pNC = present(state: .notConfigured("config missing"), status: st { $0.running = false; $0.configured = false })
check(!pNC.canStart && !pNC.canPair && !pNC.canRestart, "not configured: Start/Pair/Restart disabled")
check(pNC.hint?.contains("configure") == true, "not configured: hint to run configure")

let stoppedStatus = st { $0.running = false }
let pStopped = present(state: .stopped(""), status: stoppedStatus)
check(pStopped.canStart && pStopped.canPair && !pStopped.canStop && !pStopped.canRestart, "stopped: Start and Pair")

let pExt = present(state: .externalInstance(9999), status: st { $0.pid = 9999 }, ownedRunning: false)
check(!pExt.canStart && !pExt.canStop && !pExt.canRestart && !pExt.switchOn && !pExt.switchEnabled, "external instance disables switch/restart")
check(pExt.dot == .yellow && pExt.headline == "Running externally", "external instance presentation: \(pExt.headline)")

let pErr = present(state: .relayError("relay rejected the host token (HTTP 401)"), status: st { $0.relayConnected = false }, ownedRunning: true)
check(pErr.details.first == "The relay rejected the host token" && pErr.detailHelp == "relay rejected the host token (HTTP 401)", "relay error summary + tooltip: \(pErr.details)")

let pMissing = present(state: .binaryMissing, status: nil)
check(!pMissing.canStart && !pMissing.canStop && !pMissing.canPair && pMissing.hint != nil, "binary missing: nothing to run")

let pBusy = present(state: .connected, status: connected2, ownedRunning: true, busy: "Restarting")
check(!pBusy.canStart && !pBusy.canStop && !pBusy.canRestart && !pBusy.canPair && pBusy.headline == "Restarting…", "busy disables actions")

// States must be distinguishable at a glance.
let glance: [(String, BarState, LocalStatus, Bool)] = [
    ("not configured", .notConfigured(""), st { $0.running = false; $0.configured = false }, false),
    ("external", .externalInstance(9999), st { $0.pid = 9999 }, false),
    ("stopped", .stopped(""), stoppedStatus, false),
    ("connected", .connected, st { _ in }, true),
    ("connecting", .connecting, st { $0.relayConnected = false }, true),
    ("relay error", .relayError("x"), st { $0.relayConnected = false }, true),
    ("herdr offline", .herdrOffline(""), st { $0.herdrOnline = false }, true),
    ("stale", .stale(40), st { $0.stale = true }, true),
]
var seen: [String: String] = [:]
for (name, state, status, owned) in glance {
    let p = present(state: state, status: status, ownedRunning: owned)
    let key = p.headline
    if let other = seen[key] { check(false, "\(name) reads like \(other) in the menu: \(key)") }
    seen[key] = name
}

// Every symbol exists on this system.
for name in Symbols.all {
    check(NSImage(systemSymbolName: name, accessibilityDescription: nil) != nil, "SF Symbol \(name) exists")
}

// MARK: the on/off switch

let switchCases: [(String, BarState, LocalStatus?, Bool, String?, Bool, Bool)] = [
    ("connected", .connected, st { _ in }, true, nil, true, true),
    ("relay error", .relayError("x"), st { $0.relayConnected = false }, true, nil, true, true),
    ("stale still runs", .stale(40), st { $0.stale = true }, true, nil, true, true),
    ("stopped", .stopped(""), st { $0.running = false }, false, nil, false, true),
    ("external", .externalInstance(9999), st { $0.pid = 9999 }, false, nil, false, false),
    ("not configured", .notConfigured("c"), st { $0.running = false; $0.configured = false }, false, nil, false, false),
    ("binary missing", .binaryMissing, nil, false, nil, false, false),
    ("busy", .connected, st { _ in }, true, "Stopping", true, false),
]
for (name, state, status, owned, busy, on, enabled) in switchCases {
    let p = present(state: state, status: status, ownedRunning: owned, busy: busy)
    check(p.switchOn == on && p.switchEnabled == enabled, "switch \(name): on \(p.switchOn) enabled \(p.switchEnabled), want \(on) \(enabled)")
}

// MARK: Only Notify When Away

let awayCases: [(String, LocalStatus?, Bool, String?, Bool, Bool)] = [
    ("on", st { $0.pushPresence = true }, true, nil, true, true),
    ("off", st { _ in }, true, nil, false, true),
    ("stopped", st { $0.running = false; $0.pushPresence = true }, false, nil, true, true),
    ("not configured", st { $0.running = false; $0.configured = false }, false, nil, false, false),
    ("no status", nil, false, nil, false, false),
    ("busy", st { $0.pushPresence = true }, true, "Saving", true, false),
]
for (name, status, owned, busy, on, enabled) in awayCases {
    let state = status == nil ? BarState.binaryMissing : deriveState(binaryFound: true, status: status, pollError: nil, ownedPID: owned ? 4242 : nil)
    let p = present(state: state, status: status, ownedRunning: owned, busy: busy)
    check(p.awayOnlyOn == on && p.canToggleAwayOnly == enabled, "away-only \(name): on \(p.awayOnlyOn) enabled \(p.canToggleAwayOnly), want \(on) \(enabled)")
}

// MARK: short error lines

let dialTimeout = "relay unreachable: failed to WebSocket dial: failed to send handshake request: Get \"https://relay.example.com/v1/host\": context deadline exceeded"
let errorCases: [(String, String)] = [
    (dialTimeout, "Relay unreachable (timed out)"),
    ("relay unreachable: failed to WebSocket dial: failed to send handshake request: Get \"https://relay.example.com/v1/host\": dial tcp 1.2.3.4:443: connect: connection refused", "Relay unreachable (connection refused)"),
    ("relay unreachable: failed to WebSocket dial: failed to send handshake request: Get \"https://relay.example.com/v1/host\": dial tcp: lookup relay.example.com: no such host", "Relay unreachable (host not found)"),
    ("relay unreachable: failed to WebSocket dial: Get \"https://relay.example.com/v1/host\": dial tcp 1.2.3.4:443: connect: network is unreachable", "Relay unreachable (no network)"),
    ("relay unreachable: failed to WebSocket dial: Get \"https://relay.example.com/v1/host\": tls: failed to verify certificate: x509: certificate has expired", "Relay unreachable (TLS certificate)"),
    ("relay unreachable: failed to WebSocket dial: expected handshake response status code 101 but got 502", "Relay unreachable"),
    ("relay connection lost: failed to get reader: failed to read frame header: EOF", "Connection to the relay lost"),
    ("relay rejected the host token (HTTP 401); re-run configure with the relay's AW_HOST_TOKEN", "The relay rejected the host token"),
    ("herdr unreachable at /s", "herdr unreachable at /s"),
    ("config gone", "config gone"),
]
for (raw, want) in errorCases {
    let got = errorSummary(raw)
    check(got == want, "errorSummary: got \(got), want \(want) for \(raw.prefix(60))")
}
let longUnknown = String(repeating: "word ", count: 40)
let longSummary = errorSummary(longUnknown)
check(longSummary.count <= maxMenuLine && longSummary.hasSuffix("…"), "a long unknown error is cut: \(longSummary)")
check(errorSummary("first line\nsecond line") == "first line", "only the first line")

let pRelay = present(state: .relayError(dialTimeout), status: st { $0.relayConnected = false; $0.relayError = dialTimeout }, ownedRunning: true)
check(pRelay.details.first == "Relay unreachable (timed out)", "relay error detail is the summary: \(pRelay.details)")
check(pRelay.detailHelp == dialTimeout, "the raw error is the detail's tooltip")
check(pRelay.tooltip == "Agent Watch Bridge: Relay unreachable (timed out)", "icon tooltip is short: \(pRelay.tooltip)")

let longStates: [BarState] = [
    .relayError(dialTimeout), .stopped(dialTimeout), .statusUnavailable(dialTimeout),
    .notConfigured(dialTimeout), .herdrOffline(dialTimeout + dialTimeout),
    .stale(42), .externalInstance(99999), .binaryMissing,
]
for state in longStates {
    let p = present(state: state, status: st { $0.relayConnected = false; $0.running = false })
    for line in [p.headline, p.hint ?? ""] + p.details {
        check(line.count <= maxMenuLine, "\(state): line too long (\(line.count)): \(line)")
    }
}

// MARK: pairing

let pair = decodePairInfo(#"{"code":"417293","expires_at":"2026-09-25T15:05:00Z","expires_in_seconds":300,"relay_host":"relay.example.com"}"#)
check(pair?.code == "417293" && pair?.expiresInSeconds == 300, "pair JSON decodes")
check(spacedCode("417293") == "4 1 7 · 2 9 3", "spaced code")
if let pair {
    let text = pairExpiryText(pair, timeZone: TimeZone(identifier: "UTC")!)
    check(text == "Expires at 15:05 (in 5 min).", "expiry text: \(text)")
}
check(decodePairInfo(#"{"code":""}"#) == nil, "empty code rejected")

// MARK: finding the embedded helper

let exe = tmp.appendingPathComponent("bin/agent-watch-bridge")
try? FileManager.default.createDirectory(at: exe.deletingLastPathComponent(), withIntermediateDirectories: true)
FileManager.default.createFile(atPath: exe.path, contents: Data("#!/bin/sh\n".utf8), attributes: [.posixPermissions: 0o755])
let bundle = tmp.appendingPathComponent("bin/Agent Watch Bridge.app")
let isExec: (String) -> Bool = { FileManager.default.isExecutableFile(atPath: $0) }

let helper = bundle.appendingPathComponent("Contents/Helpers/agent-watch-bridge")
try? FileManager.default.createDirectory(at: helper.deletingLastPathComponent(), withIntermediateDirectories: true)
FileManager.default.createFile(atPath: helper.path, contents: Data("#!/bin/sh\n".utf8), attributes: [.posixPermissions: 0o755])

check(locateBridgeBinary(appBundle: bundle, isExecutable: isExec) == helper.path, "embedded helper preferred")
try? FileManager.default.removeItem(at: helper)
check(locateBridgeBinary(appBundle: bundle, isExecutable: isExec) == exe.path, "missing helper falls back to sibling")
try? FileManager.default.removeItem(at: exe)
check(locateBridgeBinary(appBundle: bundle, isExecutable: isExec) == nil, "nothing found: nil")

check(childEnvironment(["HERDR_SOCKET_PATH": "x", "AW_STATE_DIR": "y", "HC_TERMINAL_SOCKET": "z", "PATH": "/bin"]) == ["PATH": "/bin"], "HERDR_*, AW_*, HC_* stripped")

// MARK: process runner

let big = runProcess(executable: "/bin/sh", arguments: ["-c", "head -c 300000 /dev/zero | tr '\\0' a; echo done >&2"], timeout: 10)
check(big.ok && big.stdout.count == 300000 && big.stderr == "done\n", "300 KB of output without a pipe deadlock")

let t0 = Date()
let slow = runProcess(executable: "/bin/sleep", arguments: ["5"], timeout: 0.3)
check(slow.timedOut && !slow.ok, "timeout is reported")
check(Date().timeIntervalSince(t0) < 3, "timeout returns promptly")

let failing = runProcess(executable: "/bin/sh", arguments: ["-c", "echo boom >&2; exit 3"], timeout: 5)
check(!failing.ok && failing.exitCode == 3 && failing.failureDescription.contains("boom") && failing.failureDescription.contains("Exit status 3"), "failure keeps output")

let missing = runProcess(executable: "/nonexistent/agent-watch-bridge", arguments: [], timeout: 5)
check(missing.launchError != nil && !missing.ok, "launch error is reported")

let echoed = runProcess(executable: "/bin/cat", arguments: [], timeout: 5, stdin: Data("hello-stdin".utf8))
check(echoed.ok && echoed.stdout == "hello-stdin", "runProcess pipes stdin cleanly: \(echoed.stdout)")

// MARK: config show / apply JSON

let cfgView = decodeConfigView(#"{"config_path":"/c.toml","configured":true,"relay_url":"wss://r.example.com/v1/host","has_host_token":true,"host_name":"studio","push_presence":true,"session_roots":["/Users/u/Code"],"session_kinds":["claude","agy"]}"#)
check(cfgView?.configured == true && cfgView?.hasHostToken == true && cfgView?.relayURL == "wss://r.example.com/v1/host" && cfgView?.sessionRoots == ["/Users/u/Code"], "config view decodes: \(String(describing: cfgView))")
let encodedApply = encodeConfigApply(BridgeConfigApply(relayUrl: "wss://r.example.com", hostToken: "", hostName: "mac", pushPresence: true, sessionRoots: ["/Users/u/Code"], sessionKinds: ["claude"]))
let encodedStr = encodedApply.map { String(decoding: $0, as: UTF8.self) } ?? ""
check(encodedStr.contains("\"relay_url\":\"wss:\\/\\/r.example.com\"") && encodedStr.contains("\"push_presence\":true"), "config apply encodes snake_case: \(encodedStr)")

// MARK: unified versions section (always 2 rows: Bridge + Relay)

let vRun = versionLines(appVersion: "0.11.0", status: st { $0.version = "0.11.0"; $0.daemonVersion = "0.11.0 (abc1234)" })
check(vRun == ["Bridge 0.11.0 (abc1234)", "Relay —"], "versions while running without relay version: \(vRun)")
let vOff = versionLines(appVersion: "0.11.0", status: st { $0.running = false; $0.daemonVersion = ""; $0.version = "0.11.0 (abc1234)" })
check(vOff == ["Bridge 0.11.0 (abc1234)", "Relay —"], "versions while stopped: \(vOff)")
check(versionLines(appVersion: "0.11.0", status: nil) == ["Bridge 0.11.0", "Relay —"], "no status falls back to appVersion")
check(versionLines(appVersion: "", status: nil) == ["Bridge unknown", "Relay —"], "no status, no bundle version")

let vRelay = versionLines(appVersion: "0.11.0", status: st {
    $0.version = "0.11.0 (c8aa72e)"; $0.daemonVersion = "0.11.0 (c8aa72e)"; $0.relayVersion = "0.9.1 (5a32851)"
})
check(vRelay == ["Bridge 0.11.0 (c8aa72e)", "Relay 0.9.1 (5a32851)"], "versions with relay: \(vRelay)")
let vStoppedRelay = versionLines(appVersion: "0.11.0", status: st {
    $0.running = false; $0.daemonVersion = ""; $0.version = "0.11.0 (c8aa72e)"; $0.relayVersion = "0.9.1 (5a32851)"
})
check(vStoppedRelay == ["Bridge 0.11.0 (c8aa72e)", "Relay —"], "bridge stopped: relay shows em-dash: \(vStoppedRelay)")

// MARK: status dots

let dotCases: [(BarState, StatusDot, String)] = [
    (.connected, .green, "connected"),
    (.connecting, .yellow, "connecting"),
    (.herdrOffline(""), .yellow, "herdr offline"),
    (.externalInstance(9999), .yellow, "external instance"),
    (.relayError("401 unauthorized"), .red, "relay error"),
    (.stale(40), .red, "stale status"),
    (.stopped("load config: missing host_token"), .red, "failed start"),
    (.statusUnavailable("timeout"), .red, "status unavailable"),
    (.binaryMissing, .red, "binary missing"),
    (.stopped(""), .gray, "stopped on purpose"),
    (.notConfigured(""), .gray, "not configured"),
]
for (state, want, name) in dotCases {
    let got = present(state: state, status: st { _ in }).dot
    check(got == want, "dot for \(name): got \(got), want \(want)")
}
check(present(state: .connected, status: st { $0.blocked = 2 }, ownedRunning: true).dot == .green, "blocked agents keep the green dot")

// MARK: SettingsWindowController UI construction smoke test

_ = NSApplication.shared
let settingsCtrl = SettingsWindowController()
if let cfgView {
    settingsCtrl.load(cfgView, bridgeRunning: true)
}
settingsCtrl.centerOnActiveScreen()
check(settingsCtrl.window?.title == "Agent Watch Bridge Settings", "settings window builds without layout exceptions")

try? FileManager.default.removeItem(at: tmp)
print("\(checks) checks, \(failures) failures")
exit(failures == 0 ? 0 : 1)
