import Foundation

// Pure decision logic for Agent Watch Bridge.app: no AppKit, no global state.
// main.swift wires it to the UI and BridgeSupervisor.

// MARK: - CLI output

/// Mirrors `agent-watch-bridge status --json --local` (pkg/bridge LocalStatus).
/// Decoding is tolerant: a missing key keeps its default, so an older or
/// newer CLI never breaks the app.
struct LocalStatus: Decodable, Equatable, Sendable {
    var installed = false
    var definitionError = ""
    var configured = false
    var configError = ""
    var running = false
    var stale = false
    var relayConnected = false
    var herdrOnline = false
    var agents = 0
    var blocked = 0
    var lastError = ""
    var relayError = ""
    var herdrError = ""
    var relayHost = ""
    var pushPresence = false
    var pid = 0
    var updatedAt = ""
    var ageSeconds = -1
    var version = ""
    var daemonVersion = ""
    var relayVersion = ""
    var service = ""
    var definitionPath = ""
    var binary = ""
    var configPath = ""
    var stateDir = ""
    var statusPath = ""
    var logPath = ""

    enum CodingKeys: String, CodingKey {
        case installed, definitionError, configured, configError, running, stale
        case relayConnected, herdrOnline, agents, blocked, lastError, relayError, herdrError
        case relayHost, pushPresence, pid, updatedAt, ageSeconds, version, daemonVersion, relayVersion, service
        case definitionPath, binary, configPath, stateDir, statusPath, logPath
    }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func str(_ k: CodingKeys) -> String { ((try? c.decodeIfPresent(String.self, forKey: k)) ?? nil) ?? "" }
        func bool(_ k: CodingKeys) -> Bool { ((try? c.decodeIfPresent(Bool.self, forKey: k)) ?? nil) ?? false }
        func int(_ k: CodingKeys, _ d: Int = 0) -> Int { ((try? c.decodeIfPresent(Int.self, forKey: k)) ?? nil) ?? d }
        installed = bool(.installed)
        definitionError = str(.definitionError)
        configured = bool(.configured)
        configError = str(.configError)
        running = bool(.running)
        stale = bool(.stale)
        relayConnected = bool(.relayConnected)
        herdrOnline = bool(.herdrOnline)
        agents = int(.agents)
        blocked = int(.blocked)
        lastError = str(.lastError)
        relayError = str(.relayError)
        herdrError = str(.herdrError)
        relayHost = str(.relayHost)
        pushPresence = bool(.pushPresence)
        pid = int(.pid)
        updatedAt = str(.updatedAt)
        ageSeconds = int(.ageSeconds, -1)
        version = str(.version)
        daemonVersion = str(.daemonVersion)
        relayVersion = str(.relayVersion)
        service = str(.service)
        definitionPath = str(.definitionPath)
        binary = str(.binary)
        configPath = str(.configPath)
        stateDir = str(.stateDir)
        statusPath = str(.statusPath)
        logPath = str(.logPath)
    }
}

/// Mirrors `agent-watch-bridge pair --json`.
struct PairInfo: Decodable, Equatable, Sendable {
    var code: String
    var expiresAt: String
    var expiresInSeconds: Int
    var relayHost: String
}

/// Mirrors `agent-watch-bridge config show --json` (never includes host_token).
struct BridgeConfigView: Decodable, Equatable, Sendable {
    var configPath = ""
    var configured = false
    var configError = ""
    var relayURL = ""
    var hasHostToken = false
    var hostName = ""
    var pushPresence = false
    var sessionRoots: [String] = []
    var sessionKinds: [String] = []
    var claudeConfigDirs: [String] = []

    enum CodingKeys: String, CodingKey {
        case configPath, configured, configError, relayURL = "relayUrl", hasHostToken
        case hostName, pushPresence, sessionRoots, sessionKinds, claudeConfigDirs
    }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        configPath = ((try? c.decodeIfPresent(String.self, forKey: .configPath)) ?? nil) ?? ""
        configured = ((try? c.decodeIfPresent(Bool.self, forKey: .configured)) ?? nil) ?? false
        configError = ((try? c.decodeIfPresent(String.self, forKey: .configError)) ?? nil) ?? ""
        relayURL = ((try? c.decodeIfPresent(String.self, forKey: .relayURL)) ?? nil) ?? ""
        hasHostToken = ((try? c.decodeIfPresent(Bool.self, forKey: .hasHostToken)) ?? nil) ?? false
        hostName = ((try? c.decodeIfPresent(String.self, forKey: .hostName)) ?? nil) ?? ""
        pushPresence = ((try? c.decodeIfPresent(Bool.self, forKey: .pushPresence)) ?? nil) ?? false
        sessionRoots = ((try? c.decodeIfPresent([String].self, forKey: .sessionRoots)) ?? nil) ?? []
        sessionKinds = ((try? c.decodeIfPresent([String].self, forKey: .sessionKinds)) ?? nil) ?? []
        claudeConfigDirs = ((try? c.decodeIfPresent([String].self, forKey: .claudeConfigDirs)) ?? nil) ?? []
    }
}

/// Mirrors `agent-watch-bridge config apply` stdin JSON payload.
struct BridgeConfigApply: Encodable, Equatable, Sendable {
    var relayUrl: String
    var hostToken: String
    var hostName: String
    var pushPresence: Bool
    var sessionRoots: [String]
    var sessionKinds: [String]
}

private func snakeCaseDecoder() -> JSONDecoder {
    let d = JSONDecoder()
    d.keyDecodingStrategy = .convertFromSnakeCase
    return d
}

private func snakeCaseEncoder() -> JSONEncoder {
    let e = JSONEncoder()
    e.keyEncodingStrategy = .convertToSnakeCase
    return e
}

func decodeLocalStatus(_ json: String) -> LocalStatus? {
    guard let data = json.data(using: .utf8) else { return nil }
    return try? snakeCaseDecoder().decode(LocalStatus.self, from: data)
}

func decodePairInfo(_ json: String) -> PairInfo? {
    guard let data = json.data(using: .utf8),
          let info = try? snakeCaseDecoder().decode(PairInfo.self, from: data),
          !info.code.isEmpty else { return nil }
    return info
}

func decodeConfigView(_ json: String) -> BridgeConfigView? {
    guard let data = json.data(using: .utf8) else { return nil }
    return try? snakeCaseDecoder().decode(BridgeConfigView.self, from: data)
}

func encodeConfigApply(_ req: BridgeConfigApply) -> Data? {
    try? snakeCaseEncoder().encode(req)
}

// MARK: - Supervision backoff

/// Exponential backoff (seconds) between automatic restarts after unexpected exits.
func restartBackoff(failures: Int) -> TimeInterval {
    let steps: [TimeInterval] = [2, 5, 10, 30]
    guard failures > 0 else { return steps[0] }
    return steps[min(failures - 1, steps.count - 1)]
}

// MARK: - State

/// What the menu bar shows. Every case must be recognisable at a glance.
enum BarState: Equatable, Sendable {
    case binaryMissing
    case statusUnavailable(String)
    case notConfigured(String)
    case externalInstance(Int) // PID of another bridge running outside this app
    case stopped(String)       // last_error or supervisor exit error, maybe empty
    case stale(Int)            // seconds since status.json was written
    case relayError(String)
    case connecting
    case herdrOffline(String)
    case connected
}

/// Derives the state from the last poll and the supervisor's state.
/// When `ownedPID` is non-nil, the app itself launched the bridge; if `status.json`
/// reports a live PID that does not match `ownedPID`, another bridge is running
/// outside this app.
func deriveState(
    binaryFound: Bool,
    status: LocalStatus?,
    pollError: String?,
    ownedPID: Int32? = nil,
    supervisorError: String = ""
) -> BarState {
    guard binaryFound else { return .binaryMissing }
    if let pollError { return .statusUnavailable(pollError) }
    guard let s = status else { return .statusUnavailable("no status yet") }

    if s.running {
        if s.pid > 0, let owned = ownedPID, Int32(s.pid) != owned {
            return .externalInstance(s.pid)
        }
        if s.pid > 0, ownedPID == nil {
            return .externalInstance(s.pid)
        }
        if s.stale { return .stale(s.ageSeconds) }
        if !s.relayConnected {
            let err = s.relayError.isEmpty ? s.lastError : s.relayError
            return err.isEmpty ? .connecting : .relayError(err)
        }
        if !s.herdrOnline { return .herdrOffline(s.herdrError) }
        return .connected
    }

    // Our child just started and hasn't written its first status.json yet.
    if ownedPID != nil {
        return .connecting
    }

    if !s.configured { return .notConfigured(s.configError) }
    let err = supervisorError.isEmpty ? s.lastError : supervisorError
    return .stopped(err)
}

// MARK: - Presentation

/// The small status circle drawn on the menu bar icon.
/// green: connected · yellow: running, not fully connected yet ·
/// red: should be working and is not · gray: off on purpose.
enum StatusDot: String, Equatable, Sendable {
    case green, yellow, red, gray
}

struct Presentation: Equatable, Sendable {
    var symbolName: String
    var dot: StatusDot
    var versions: [String]  // the "Versions" menu section
    var tooltip: String
    var headline: String
    var details: [String]
    var detailHelp: String? // the raw error behind the first detail line, as its tooltip
    var hint: String?       // what to do next, when the user must act outside the app
    var canStart: Bool
    var canStop: Bool
    var canRestart: Bool
    var canPair: Bool
    var canOpenLogs: Bool
    var canRevealConfig: Bool
    // The on/off switch at the top of the menu: on while the supervised bridge runs.
    var switchOn: Bool
    var switchEnabled: Bool
    // "Only Notify When Away" (the bridge config's push_presence).
    var awayOnlyOn: Bool
    var canToggleAwayOnly: Bool
}

enum Symbols {
    static let connected = "applewatch.radiowaves.left.and.right"
    static let neutral = "applewatch"
    static let off = "applewatch.slash"
    static let problem = "exclamationmark.applewatch"
    static let all = [connected, neutral, off, problem]
}

/// The "Versions" menu section: always two rows (Bridge and Relay) so the
/// menu height never jumps when toggling between stopped, connecting, and connected.
func versionLines(appVersion: String, status: LocalStatus?) -> [String] {
    let bridge: String
    let relay: String
    if let s = status {
        let b = (s.running && !s.daemonVersion.isEmpty) ? s.daemonVersion
            : (!s.version.isEmpty ? s.version : appVersion)
        bridge = b.isEmpty ? "unknown" : b
        relay = (s.running && !s.relayVersion.isEmpty) ? s.relayVersion : "—"
    } else {
        bridge = appVersion.isEmpty ? "unknown" : appVersion
        relay = "—"
    }
    return ["Bridge \(bridge)", "Relay \(relay)"]
}

/// The longest line the menu shows: kept compact so no text stretches the
/// fixed-width menu (310 pt). The full error stays in the bridge log and tooltip.
let maxMenuLine = 46

/// The menu's short form of configureHelp.
let configureHint = "Open Settings (⌘,) to configure."
let configureHelp = "Open Settings (⌘,) to configure your relay URL and host token, or run make configure-bridge in a terminal."

/// One menu line for a bridge error: what failed and, for an unreachable
/// relay, why, in a few words; anything else is cut to maxMenuLine.
/// The bridge's wording: pkg/relayclient (relay), pkg/bridge (herdr, config).
func errorSummary(_ raw: String) -> String {
    let line = raw.split(separator: "\n", omittingEmptySubsequences: true).first
        .map { $0.trimmingCharacters(in: .whitespaces) } ?? ""
    let lower = line.lowercased()
    if lower.contains("rejected the host token") { return "The relay rejected the host token" }
    if lower.hasPrefix("relay connection lost") { return "Connection to the relay lost" }
    if lower.hasPrefix("relay unreachable") {
        let causes: [(String, [String])] = [
            ("timed out", ["deadline exceeded", "timeout", "timed out"]),
            ("connection refused", ["connection refused"]),
            ("host not found", ["no such host"]),
            ("no network", ["network is unreachable", "no route to host"]),
            ("TLS certificate", ["x509", "certificate"]),
        ]
        for (label, needles) in causes where needles.contains(where: { lower.contains($0) }) {
            return "Relay unreachable (\(label))"
        }
        return "Relay unreachable"
    }
    return line.count <= maxMenuLine ? line : String(line.prefix(maxMenuLine - 1)) + "…"
}

/// The detail line and its tooltip for a raw error: the tooltip only when
/// the line had to be shortened.
private func errorLine(_ raw: String) -> (line: String, help: String?) {
    let line = errorSummary(raw)
    return (line, line == raw ? nil : raw)
}

func present(
    state: BarState,
    status: LocalStatus?,
    ownedRunning: Bool = false,
    busy: String? = nil,
    appVersion: String = ""
) -> Presentation {
    let s = status ?? LocalStatus()
    let host = s.relayHost.isEmpty ? "the relay" : s.relayHost
    let isExternal: Bool = {
        if case .externalInstance = state { return true }
        return false
    }()

    var p = Presentation(
        symbolName: Symbols.neutral, dot: .gray, versions: versionLines(appVersion: appVersion, status: status),
        tooltip: "", headline: "", details: [], detailHelp: nil,
        hint: nil,
        canStart: false,
        canStop: ownedRunning,
        canRestart: ownedRunning && s.configured,
        canPair: s.configured,
        canOpenLogs: !s.logPath.isEmpty,
        canRevealConfig: !s.configPath.isEmpty,
        switchOn: false, switchEnabled: false,
        awayOnlyOn: s.pushPresence, canToggleAwayOnly: s.configured
    )

    switch state {
    case .binaryMissing:
        p.symbolName = Symbols.problem
        p.dot = .red
        p.headline = "App bundle incomplete"
        p.details = ["Embedded bridge helper is missing."]
        p.hint = "Reinstall or rebuild with make app."
        p.canStop = false; p.canRestart = false; p.canPair = false
        p.canOpenLogs = false; p.canRevealConfig = false
    case .statusUnavailable(let err):
        p.symbolName = Symbols.problem
        p.dot = .red
        p.headline = "Status unavailable"
        let e = errorLine(err)
        p.details = [e.line]; p.detailHelp = e.help
    case .notConfigured(let err):
        p.symbolName = Symbols.off
        p.headline = "Not configured"
        p.details = ["No valid config.toml found."]
        p.detailHelp = err.isEmpty ? nil : err
        p.hint = configureHint
        p.canRestart = false
    case .externalInstance(let pid):
        p.symbolName = Symbols.problem
        p.dot = .yellow
        p.headline = "Running externally"
        p.details = ["Process PID \(pid) started outside this app."]
        p.hint = "Stop PID \(pid) to manage it here."
        p.canStart = false; p.canStop = false; p.canRestart = false
    case .stopped(let err):
        p.symbolName = Symbols.off
        p.dot = err.isEmpty ? .gray : .red
        p.headline = "Stopped"
        if !err.isEmpty {
            let e = errorLine(err)
            p.details = [e.line]; p.detailHelp = e.help
        }
        p.canStart = true
    case .stale(let age):
        p.symbolName = Symbols.problem
        p.dot = .red
        p.headline = "Not responding"
        p.details = [age >= 0 ? "No heartbeat for \(age) s." : "Status file has no valid timestamp."]
        p.hint = "Try Restart Bridge, or check the log."
    case .relayError(let err):
        p.symbolName = Symbols.problem
        p.dot = .red
        p.headline = "Relay error"
        let e = errorLine(err)
        p.details = [e.line, "Retrying \(host)…"]; p.detailHelp = e.help
    case .connecting:
        p.symbolName = Symbols.neutral
        p.dot = .yellow
        p.headline = "Connecting to \(host)…"
        p.details = []
    case .herdrOffline(let err):
        p.symbolName = Symbols.neutral
        p.dot = .yellow
        p.headline = "herdr is not running"
        p.details = ["Start herdr to sync your agents."]
        p.detailHelp = err.isEmpty ? nil : err
    case .connected:
        p.symbolName = Symbols.connected
        p.dot = .green
        p.headline = "Connected to \(host)"
        p.details = []
    }

    p.canStart = p.canStart && s.configured && !ownedRunning && !isExternal

    p.tooltip = tooltip(state: state, status: s)

    p.switchOn = ownedRunning
    p.switchEnabled = ownedRunning ? p.canStop : p.canStart

    if let busy {
        p.headline = "\(busy)…"
        p.canStart = false; p.canStop = false; p.canRestart = false; p.canPair = false
        p.switchEnabled = false
        p.canToggleAwayOnly = false
    }
    return p
}

func tooltip(state: BarState, status s: LocalStatus) -> String {
    let host = s.relayHost.isEmpty ? "the relay" : s.relayHost
    switch state {
    case .connected:
        return "Agent Watch Bridge: connected to \(host)"
    case .connecting:
        return "Agent Watch Bridge: connecting to \(host)"
    case .relayError(let err):
        return "Agent Watch Bridge: \(errorSummary(err))"
    case .herdrOffline:
        return "Agent Watch Bridge: herdr is not running"
    case .stale:
        return "Agent Watch Bridge: bridge not responding"
    case .externalInstance(let pid):
        return "Agent Watch Bridge: another bridge is running (PID \(pid))"
    case .stopped:
        return "Agent Watch Bridge: stopped"
    case .notConfigured:
        return "Agent Watch Bridge: not configured"
    case .statusUnavailable(let err):
        return "Agent Watch Bridge: status unavailable: \(errorSummary(err))"
    case .binaryMissing:
        return "Agent Watch Bridge: embedded helper not found"
    }
}

// MARK: - Pairing

/// "417293" -> "4 1 7 · 2 9 3"
func spacedCode(_ code: String) -> String {
    let chars = Array(code)
    guard chars.count == 6 else { return code }
    return chars[0..<3].map(String.init).joined(separator: " ") + " · " + chars[3..<6].map(String.init).joined(separator: " ")
}

/// "Expires at 15:05 (in 5 min)." from the CLI's pair --json output.
func pairExpiryText(_ info: PairInfo, timeZone: TimeZone = .current) -> String {
    let secs = max(0, info.expiresInSeconds)
    let remaining = secs >= 60 ? "\((secs + 30) / 60) min" : "\(secs) s"
    let iso = ISO8601DateFormatter()
    guard let date = iso.date(from: info.expiresAt) else { return "Expires in \(remaining)." }
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.timeZone = timeZone
    f.dateFormat = "HH:mm"
    return "Expires at \(f.string(from: date)) (in \(remaining))."
}

// MARK: - Finding the embedded bridge binary

/// Locates the bridge helper embedded inside the app bundle
/// (`Contents/Helpers/agent-watch-bridge`), falling back to a sibling binary
/// next to the app bundle during local development.
func locateBridgeBinary(appBundle: URL, isExecutable: (String) -> Bool) -> String? {
    let helper = appBundle.appendingPathComponent("Contents/Helpers/agent-watch-bridge").path
    if isExecutable(helper) {
        return helper
    }
    let sibling = appBundle.deletingLastPathComponent().appendingPathComponent("agent-watch-bridge").path
    return isExecutable(sibling) ? sibling : nil
}

/// The environment for the bridge process and helper CLI calls: herdr and AW
/// override variables are stripped so the bridge resolves standard paths cleanly.
func childEnvironment(_ base: [String: String]) -> [String: String] {
    base.filter { !$0.key.hasPrefix("HERDR_") && !$0.key.hasPrefix("AW_") && !$0.key.hasPrefix("HC_") }
}

// MARK: - Running one-shot helper commands

struct ProcessResult: Equatable, Sendable {
    var exitCode: Int32 = -1
    var stdout = ""
    var stderr = ""
    var timedOut = false
    var launchError: String?

    var ok: Bool { launchError == nil && !timedOut && exitCode == 0 }

    /// Text for an error alert.
    var failureDescription: String {
        if let launchError { return "Could not run the bridge helper: \(launchError)" }
        var parts: [String] = []
        if timedOut { parts.append("The command timed out.") }
        let out = (stderr + (stderr.isEmpty || stdout.isEmpty ? "" : "\n") + stdout)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if !out.isEmpty { parts.append(String(out.prefix(2000))) }
        if !timedOut { parts.append("Exit status \(exitCode).") }
        return parts.joined(separator: "\n\n")
    }
}

/// Collects a pipe's bytes from a background reader.
private final class DataSink: @unchecked Sendable {
    private let lock = NSLock()
    private var data = Data()
    func set(_ d: Data) { lock.lock(); data = d; lock.unlock() }
    var value: Data { lock.lock(); defer { lock.unlock() }; return data }
}

/// Runs a command and returns its output. Both pipes are drained on
/// background threads while the process runs, so output larger than the
/// pipe buffer (64 KB) cannot deadlock it; the process is terminated after
/// `timeout` seconds. Blocking: call it off the main thread.
func runProcess(executable: String, arguments: [String], timeout: TimeInterval,
                environment: [String: String]? = nil, stdin: Data? = nil) -> ProcessResult {
    let process = Process()
    process.executableURL = URL(fileURLWithPath: executable)
    process.arguments = arguments
    if let environment { process.environment = environment }
    var inPipe: Pipe?
    if stdin != nil {
        let p = Pipe()
        process.standardInput = p
        inPipe = p
    } else {
        process.standardInput = FileHandle.nullDevice
    }
    let outPipe = Pipe()
    let errPipe = Pipe()
    process.standardOutput = outPipe
    process.standardError = errPipe

    let finished = DispatchSemaphore(value: 0)
    process.terminationHandler = { _ in finished.signal() }
    do {
        try process.run()
    } catch {
        return ProcessResult(launchError: error.localizedDescription)
    }
    if let inPipe, let stdin {
        inPipe.fileHandleForWriting.write(stdin)
        try? inPipe.fileHandleForWriting.close()
    }
    // Our copies of the write ends must be closed for the readers to see EOF.
    try? outPipe.fileHandleForWriting.close()
    try? errPipe.fileHandleForWriting.close()

    let readers = DispatchGroup()
    let outSink = DataSink()
    let errSink = DataSink()
    for (handle, sink) in [(outPipe.fileHandleForReading, outSink), (errPipe.fileHandleForReading, errSink)] {
        readers.enter()
        DispatchQueue.global(qos: .utility).async {
            sink.set(handle.readDataToEndOfFile())
            readers.leave()
        }
    }

    var result = ProcessResult()
    if finished.wait(timeout: .now() + timeout) == .timedOut {
        result.timedOut = true
        process.terminate()
        if finished.wait(timeout: .now() + 2) == .timedOut {
            kill(process.processIdentifier, SIGKILL)
            _ = finished.wait(timeout: .now() + 2)
        }
    }
    _ = readers.wait(timeout: .now() + 2)
    result.exitCode = process.isRunning ? -1 : process.terminationStatus
    result.stdout = String(decoding: outSink.value, as: UTF8.self)
    result.stderr = String(decoding: errSink.value, as: UTF8.self)
    return result
}

/// Runs blocking work on a background queue and resumes with its result.
func runInBackground<T: Sendable>(_ work: @escaping @Sendable () -> T) async -> T {
    await withCheckedContinuation { continuation in
        DispatchQueue.global(qos: .userInitiated).async {
            continuation.resume(returning: work())
        }
    }
}
