import Foundation

/// Supervises the embedded `agent-watch-bridge run` child process on macOS.
/// Starts it on demand, redirects stdout/stderr to the bridge log file,
/// restarts with exponential backoff on unexpected exits, and sends SIGTERM
/// on stop or app quit.
@MainActor
final class BridgeSupervisor {
    private var process: Process?
    private var stoppingPID: Int32?
    private var restartWork: DispatchWorkItem?
    private var consecutiveFailures = 0
    private var startedAt: Date?

    private(set) var desiredRunning = false
    private(set) var lastExitError = ""

    var onStateChange: (() -> Void)?

    var isRunning: Bool {
        process?.isRunning ?? false
    }

    var childPID: Int32? {
        if let p = process, p.isRunning { return p.processIdentifier }
        return stoppingPID
    }

    /// Starts the embedded bridge process. If already running, this is a no-op.
    @discardableResult
    func start(binary: String, logPath: String, environment: [String: String]) -> String? {
        restartWork?.cancel()
        restartWork = nil
        desiredRunning = true
        lastExitError = ""

        if let p = process, p.isRunning {
            onStateChange?()
            return nil
        }

        let logURL = URL(fileURLWithPath: logPath)
        let logHandle: FileHandle
        do {
            try FileManager.default.createDirectory(
                at: logURL.deletingLastPathComponent(),
                withIntermediateDirectories: true
            )
            if !FileManager.default.fileExists(atPath: logPath) {
                FileManager.default.createFile(atPath: logPath, contents: nil, attributes: [.posixPermissions: 0o644])
            }
            logHandle = try FileHandle(forWritingTo: logURL)
            try logHandle.seekToEnd()
        } catch {
            let msg = "Could not open bridge log \(logPath): \(error.localizedDescription)"
            lastExitError = msg
            desiredRunning = false
            onStateChange?()
            return msg
        }

        let p = Process()
        p.executableURL = URL(fileURLWithPath: binary)
        p.arguments = ["run"]
        p.environment = environment
        p.standardInput = FileHandle.nullDevice
        p.standardOutput = logHandle
        p.standardError = logHandle

        p.terminationHandler = { [weak self] terminated in
            let code = terminated.terminationStatus
            let reason = terminated.terminationReason
            Task { @MainActor [weak self] in
                self?.handleTermination(
                    terminated,
                    exitCode: code,
                    reason: reason,
                    binary: binary,
                    logPath: logPath,
                    environment: environment
                )
            }
        }

        do {
            try p.run()
        } catch {
            try? logHandle.close()
            let msg = "Could not launch bridge: \(error.localizedDescription)"
            lastExitError = msg
            desiredRunning = false
            onStateChange?()
            return msg
        }
        // The child inherited its own descriptor; close our copy immediately.
        try? logHandle.close()

        process = p
        startedAt = Date()
        onStateChange?()
        return nil
    }

    private func handleTermination(
        _ terminated: Process,
        exitCode: Int32,
        reason: Process.TerminationReason,
        binary: String,
        logPath: String,
        environment: [String: String]
    ) {
        // Ignore stale handlers from a process that was already replaced.
        guard process === terminated else { return }
        let uptime = startedAt.map { Date().timeIntervalSince($0) } ?? 0
        process = nil
        startedAt = nil

        guard desiredRunning else {
            consecutiveFailures = 0
            onStateChange?()
            return
        }

        if uptime >= 30 {
            consecutiveFailures = 1
        } else {
            consecutiveFailures += 1
        }
        lastExitError = reason == .uncaughtSignal
            ? "Bridge terminated by signal \(exitCode)"
            : "Bridge exited with status \(exitCode)"

        let delay = restartBackoff(failures: consecutiveFailures)
        let work = DispatchWorkItem { [weak self] in
            Task { @MainActor [weak self] in
                guard let self, self.desiredRunning, !self.isRunning else { return }
                _ = self.start(binary: binary, logPath: logPath, environment: environment)
            }
        }
        restartWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
        onStateChange?()
    }

    /// Stops the child process asynchronously (SIGTERM, then SIGKILL after 5 s).
    func stop(completion: (@MainActor () -> Void)? = nil) {
        restartWork?.cancel()
        restartWork = nil
        desiredRunning = false
        consecutiveFailures = 0
        lastExitError = ""

        guard let p = process else {
            onStateChange?()
            completion?()
            return
        }
        stoppingPID = p.processIdentifier
        process = nil
        startedAt = nil
        onStateChange?()

        Task {
            await runInBackground {
                Self.terminateProcess(p, timeout: 5)
            }
            self.stoppingPID = nil
            self.onStateChange?()
            completion?()
        }
    }

    /// Stops the child process synchronously on app termination.
    func stopSync() {
        restartWork?.cancel()
        restartWork = nil
        desiredRunning = false
        consecutiveFailures = 0
        guard let p = process else { return }
        process = nil
        startedAt = nil
        Self.terminateProcess(p, timeout: 5)
    }

    /// Stops the current child process cleanly and starts a fresh one.
    func restart(binary: String, logPath: String, environment: [String: String], completion: (@MainActor (String?) -> Void)? = nil) {
        stop { [weak self] in
            guard let self else { return }
            let err = self.start(binary: binary, logPath: logPath, environment: environment)
            completion?(err)
        }
    }

    private nonisolated static func terminateProcess(_ p: Process, timeout: TimeInterval) {
        guard p.isRunning else { return }
        p.terminate()
        let deadline = Date().addingTimeInterval(timeout)
        while p.isRunning && Date() < deadline {
            Thread.sleep(forTimeInterval: 0.05)
        }
        if p.isRunning {
            kill(p.processIdentifier, SIGKILL)
            let killDeadline = Date().addingTimeInterval(1)
            while p.isRunning && Date() < killDeadline {
                Thread.sleep(forTimeInterval: 0.05)
            }
        }
    }
}
