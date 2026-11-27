import AppKit
import Foundation
import ServiceManagement

// Agent Watch Bridge (macOS). Owns and supervises the embedded
// `Contents/Helpers/agent-watch-bridge` process directly; all presentation
// decisions live in BarLogic.swift and process supervision in BridgeSupervisor.swift.
//
// Threading: the delegate is @MainActor and owns all state. Every file and
// one-shot helper call runs off the main thread (runInBackground) and hands
// back a Sendable value that is applied on the main actor.

/// The menu bar icon with a small status circle in its bottom-right corner.
/// The symbol is tinted with the menu bar's text colour when it is drawn, so it
/// follows light and dark menu bars like a template image; the circle keeps its
/// own colour and is separated from the symbol by a thin transparent ring.
func statusIcon(symbolName: String, dot: StatusDot) -> NSImage? {
    guard let probe = NSImage(systemSymbolName: symbolName, accessibilityDescription: nil)
        ?? NSImage(systemSymbolName: Symbols.neutral, accessibilityDescription: nil) else { return nil }
    let diameter: CGFloat = 5
    let ring: CGFloat = 1.25
    let symbolSize = probe.size
    let size = NSSize(width: symbolSize.width + diameter / 2, height: symbolSize.height)
    let image = NSImage(size: size, flipped: false) { rect in
        guard let symbol = NSImage(systemSymbolName: symbolName, accessibilityDescription: nil)
            ?? NSImage(systemSymbolName: Symbols.neutral, accessibilityDescription: nil) else { return false }
        let symbolRect = NSRect(origin: .zero, size: symbolSize)
        symbol.draw(in: symbolRect)
        NSColor.labelColor.set()
        symbolRect.fill(using: .sourceAtop)

        let dotRect = NSRect(x: rect.maxX - diameter, y: 0, width: diameter, height: diameter)
        NSGraphicsContext.current?.compositingOperation = .clear
        NSBezierPath(ovalIn: dotRect.insetBy(dx: -ring, dy: -ring)).fill()
        NSGraphicsContext.current?.compositingOperation = .sourceOver
        switch dot {
        case .green: NSColor.systemGreen.setFill()
        case .yellow: NSColor.systemYellow.setFill()
        case .red: NSColor.systemRed.setFill()
        case .gray: NSColor.systemGray.setFill()
        }
        NSBezierPath(ovalIn: dotRect).fill()
        return true
    }
    image.isTemplate = false
    image.accessibilityDescription = "Agent Watch Bridge, status \(dot.rawValue)"
    return image
}

@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate, NSMenuDelegate {
    private var statusItem: NSStatusItem?
    private let menu = NSMenu()
    private let supervisor = BridgeSupervisor()

    // Built once; render() only updates titles, visibility and enablement.
    private let headerItem = NSMenuItem()
    private var header: HeaderView?
    private var detailItems: [NSMenuItem] = []
    private var versionItems: [NSMenuItem] = []
    private let appVersion = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    private let hintItem = NSMenuItem(title: "", action: nil, keyEquivalent: "")
    private var restartItem = NSMenuItem()
    private var pairItem = NSMenuItem()
    private var logsItem = NSMenuItem()
    private var settingsItem = NSMenuItem()
    private var loginItem = NSMenuItem()
    private var awayItem = NSMenuItem()
    private var settingsController: SettingsWindowController?

    private var timer: Timer?
    private var sigtermSource: DispatchSourceSignal?
    private var appBeforeMenu: NSRunningApplication?
    private var restoreFocusWork: DispatchWorkItem?
    private var pollInFlight = false
    private var autoStartAttempted = false
    private var binary: String?
    private var status: LocalStatus?
    private var pollError: String?
    private var busy: String?
    private var lastPresentation: Presentation?

    private let pollInterval: TimeInterval = 2.5
    private let statusTimeout: TimeInterval = 5
    private let actionTimeout: TimeInterval = 20

    func applicationDidFinishLaunching(_ notification: Notification) {
        // Handle SIGTERM cleanly (e.g. `make install-app` / `pkill -TERM`) by
        // stopping the child bridge synchronously and exiting immediately
        // (NSApp.terminate(nil) can stall on an inactive accessory runloop).
        signal(SIGTERM, SIG_IGN)
        let sig = DispatchSource.makeSignalSource(signal: SIGTERM, queue: .main)
        sig.setEventHandler { [weak self] in
            Task { @MainActor in
                self?.timer?.invalidate()
                self?.supervisor.stopSync()
                exit(0)
            }
        }
        sig.resume()
        sigtermSource = sig

        let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        item.button?.imagePosition = .imageOnly
        statusItem = item

        supervisor.onStateChange = { [weak self] in
            self?.render()
            self?.poll()
        }

        buildMenu()
        item.menu = menu
        render()
        poll()

        // .common mode keeps polling while the menu is open (event tracking).
        let t = Timer(timeInterval: pollInterval, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.poll() }
        }
        RunLoop.main.add(t, forMode: .common)
        timer = t
    }

    func applicationWillTerminate(_ notification: Notification) {
        timer?.invalidate()
        supervisor.stopSync()
    }

    // MARK: Menu

    private func buildMenu() {
        menu.autoenablesItems = false
        menu.minimumWidth = 310
        menu.delegate = self

        let h = HeaderView(target: self, action: #selector(toggleBridge(_:)))
        header = h
        headerItem.view = h
        menu.addItem(headerItem)
        for _ in 0..<3 {
            let d = NSMenuItem(title: "", action: nil, keyEquivalent: "")
            d.isEnabled = false
            d.isHidden = true
            detailItems.append(d)
            menu.addItem(d)
        }
        hintItem.isEnabled = false
        hintItem.isHidden = true
        menu.addItem(hintItem)

        menu.addItem(.separator())
        restartItem = addAction("Restart Bridge", #selector(restartBridge), "r")
        menu.addItem(.separator())
        pairItem = addAction("Pair a Device…", #selector(pairDevice), "p")
        menu.addItem(.separator())
        logsItem = addAction("Open Bridge Log", #selector(openLogs), "l")
        settingsItem = addAction("Settings…", #selector(openSettings), ",")
        menu.addItem(.separator())
        let versionsHeader = NSMenuItem(title: "Versions", action: nil, keyEquivalent: "")
        versionsHeader.isEnabled = false
        menu.addItem(versionsHeader)
        for _ in 0..<2 { // bridge, relay (versionLines)
            let v = NSMenuItem(title: "", action: nil, keyEquivalent: "")
            v.isEnabled = false
            v.isHidden = true
            versionItems.append(v)
            menu.addItem(v)
        }
        menu.addItem(.separator())
        awayItem = addAction("Only Notify When Away", #selector(toggleAwayOnly), "")
        awayItem.toolTip = "Your devices get no pushes while you are using this computer; their lists stay live."
        loginItem = addAction("Open at Login", #selector(toggleOpenAtLogin), "")
        renderLoginItem()
        _ = addAction("Quit Agent Watch Bridge", #selector(quit), "q")
    }

    private func addAction(_ title: String, _ action: Selector, _ key: String) -> NSMenuItem {
        let item = NSMenuItem(title: title, action: action, keyEquivalent: key)
        item.target = self
        menu.addItem(item)
        return item
    }

    func menuWillOpen(_ menu: NSMenu) {
        restoreFocusWork?.cancel()
        restoreFocusWork = nil
        // The switch shows its accent only while the app is active. The
        // cooperative NSApp.activate() is refused here, so force it, and
        // give the focus back when the menu closes.
        let front = NSWorkspace.shared.frontmostApplication
        appBeforeMenu = front?.processIdentifier == ProcessInfo.processInfo.processIdentifier ? nil : front
        (self as ForceActivating).forceActivate()
        poll() // refresh right away; items update in place while the menu is open
        renderLoginItem() // it can change in System Settings while the app runs
    }

    func menuDidClose(_ menu: NSMenu) {
        guard let previous = appBeforeMenu else { return }
        appBeforeMenu = nil
        restoreFocusWork?.cancel()
        let work = DispatchWorkItem {
            guard NSApp.isActive, NSApp.modalWindow == nil,
                  !NSApp.windows.contains(where: { $0.isVisible && $0.canBecomeKey }) else { return }
            if #available(macOS 14.0, *) {
                NSApp.yieldActivation(to: previous)
                previous.activate()
            } else {
                previous.activate(options: [])
            }
        }
        restoreFocusWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3, execute: work)
    }

    // MARK: Polling

    private var cliEnvironment: [String: String] {
        childEnvironment(ProcessInfo.processInfo.environment)
    }

    private var defaultLogPath: String {
        if let p = status?.logPath, !p.isEmpty { return p }
        return FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent("Library/Logs/agent-watch-bridge.log").path
    }

    private func poll() {
        guard !pollInFlight else { return }
        pollInFlight = true
        let bundleURL = Bundle.main.bundleURL
        let env = cliEnvironment
        let timeout = statusTimeout
        Task {
            let (bin, result) = await runInBackground { () -> (String?, ProcessResult?) in
                guard let bin = locateBridgeBinary(
                    appBundle: bundleURL,
                    isExecutable: { FileManager.default.isExecutableFile(atPath: $0) }
                ) else { return (nil, nil) }
                return (bin, runProcess(executable: bin, arguments: ["status", "--json", "--local"],
                                        timeout: timeout, environment: env))
            }
            self.apply(binary: bin, result: result)
            self.pollInFlight = false
        }
    }

    private func apply(binary bin: String?, result: ProcessResult?) {
        binary = bin
        if bin == nil {
            status = nil
            pollError = nil
        } else if let result {
            if let decoded = decodeLocalStatus(result.stdout) {
                status = decoded
                pollError = nil
            } else {
                pollError = result.ok ? "unreadable output from bridge helper" : result.failureDescription
            }
        }

        // Auto-start the embedded bridge once on launch if configured and no
        // other bridge instance is already running.
        if !autoStartAttempted, let bin, let s = status {
            autoStartAttempted = true
            if s.configured && !s.running && !supervisor.isRunning {
                startBridgeProcess(binary: bin)
            }
        }

        render()
    }

    // MARK: Rendering

    private func render() {
        let state = deriveState(
            binaryFound: binary != nil,
            status: status,
            pollError: pollError,
            ownedPID: supervisor.childPID,
            supervisorError: supervisor.lastExitError
        )
        let p = present(
            state: state,
            status: status,
            ownedRunning: supervisor.isRunning || supervisor.desiredRunning,
            busy: busy,
            appVersion: appVersion
        )
        guard p != lastPresentation else { return }
        lastPresentation = p

        if let button = statusItem?.button {
            button.image = statusIcon(symbolName: p.symbolName, dot: p.dot)
            button.title = ""
            button.toolTip = p.tooltip
        }

        header?.subtitle.stringValue = p.headline
        header?.toggle.state = p.switchOn ? .on : .off
        header?.toggle.isEnabled = p.switchEnabled
        for (i, item) in detailItems.enumerated() {
            let text = i < p.details.count ? p.details[i] : ""
            item.title = "   " + text
            item.isHidden = text.isEmpty
            item.toolTip = i == 0 ? p.detailHelp : nil
        }
        for (i, item) in versionItems.enumerated() {
            let text = i < p.versions.count ? p.versions[i] : ""
            item.title = "   " + text
            item.isHidden = text.isEmpty
        }
        hintItem.title = "   " + (p.hint ?? "")
        hintItem.isHidden = p.hint == nil

        restartItem.isEnabled = p.canRestart
        pairItem.isEnabled = p.canPair
        logsItem.isEnabled = p.canOpenLogs
        settingsItem.isEnabled = binary != nil
        awayItem.state = p.awayOnlyOn ? .on : .off
        awayItem.isEnabled = p.canToggleAwayOnly && binary != nil
    }

    // MARK: Actions

    private func startBridgeProcess(binary bin: String) {
        if let err = supervisor.start(binary: bin, logPath: defaultLogPath, environment: cliEnvironment) {
            showAlert("Could not start the bridge", err)
        }
    }

    /// The header switch: on starts the embedded bridge, off stops it cleanly.
    @objc private func toggleBridge(_ sender: NSSwitch) {
        guard busy == nil, let bin = binary else {
            lastPresentation = nil
            render()
            return
        }
        if sender.state == .on {
            if let s = status, s.running, supervisor.childPID == nil {
                lastPresentation = nil
                render()
                return
            }
            startBridgeProcess(binary: bin)
        } else {
            busy = "Stopping"
            render()
            supervisor.stop { [weak self] in
                self?.busy = nil
                self?.render()
                self?.poll()
            }
        }
    }

    @objc private func restartBridge() {
        guard busy == nil, let bin = binary else { return }
        busy = "Restarting"
        render()
        supervisor.restart(binary: bin, logPath: defaultLogPath, environment: cliEnvironment) { [weak self] err in
            guard let self else { return }
            self.busy = nil
            if let err {
                self.showAlert("Could not restart the bridge", err)
            }
            self.render()
            self.poll()
        }
    }

    /// "Only Notify When Away": agent-watch-bridge presence on|off, which the
    /// running bridge picks up on its next report.
    @objc private func toggleAwayOnly() {
        let turnOn = !(status?.pushPresence ?? false)
        runCLI(["presence", turnOn ? "on" : "off"], busy: "Saving", failure: "Could not change Only Notify When Away")
    }

    /// Runs one helper CLI action off the main thread and reports any failure.
    @discardableResult
    private func runCLI(_ args: [String], busy label: String, failure: String) -> Bool {
        guard let bin = binary, busy == nil else { return false }
        busy = label
        render()
        let env = cliEnvironment
        let timeout = actionTimeout
        Task {
            let result = await runInBackground {
                runProcess(executable: bin, arguments: args, timeout: timeout, environment: env)
            }
            self.busy = nil
            if !result.ok {
                self.showAlert(failure, result.failureDescription)
            }
            self.render()
            self.poll()
        }
        return true
    }

    @objc private func pairDevice() {
        guard let bin = binary, busy == nil else { return }
        busy = "Generating code"
        render()
        let env = cliEnvironment
        Task {
            let result = await runInBackground {
                runProcess(executable: bin, arguments: ["pair", "--json"], timeout: 20, environment: env)
            }
            self.busy = nil
            self.render()
            guard result.ok, let info = decodePairInfo(result.stdout) else {
                self.showAlert("Could not get a pairing code", result.failureDescription)
                return
            }
            self.showPairCode(info)
        }
    }

    private func showPairCode(_ info: PairInfo) {
        let alert = NSAlert()
        alert.messageText = "Device pairing code"
        alert.informativeText = "Enter it in Agent Watch on your watch or phone.\n\(pairExpiryText(info))"
        let code = NSTextField(labelWithString: spacedCode(info.code))
        code.font = NSFont.monospacedDigitSystemFont(ofSize: 30, weight: .semibold)
        code.isSelectable = true
        code.sizeToFit()
        alert.accessoryView = code
        alert.addButton(withTitle: "Done")
        alert.addButton(withTitle: "Copy Code")
        activate()
        if alert.runModal() == .alertSecondButtonReturn {
            copyConcealed(info.code)
        }
    }

    /// Copies the code marked as concealed, so clipboard managers skip it.
    private func copyConcealed(_ text: String) {
        let pb = NSPasteboard.general
        let concealed = NSPasteboard.PasteboardType("org.nspasteboard.ConcealedType")
        pb.clearContents()
        pb.declareTypes([.string, concealed], owner: nil)
        pb.setString(text, forType: .string)
        pb.setString(text, forType: concealed)
    }

    @objc private func openLogs() {
        let path = defaultLogPath
        guard FileManager.default.fileExists(atPath: path) else {
            showAlert("No bridge log yet", "\(path) does not exist. It appears once the bridge has run.")
            return
        }
        if !NSWorkspace.shared.open(URL(fileURLWithPath: path)) {
            showAlert("Could not open the bridge log", path)
        }
    }

    /// Opens the native Settings window populated from `config show --json`.
    @objc private func openSettings() {
        guard let bin = binary else { return }
        // Cancel menuDidClose's focus return (menuDidClose fires before menu item actions).
        restoreFocusWork?.cancel()
        restoreFocusWork = nil
        appBeforeMenu = nil
        let env = cliEnvironment
        let running = supervisor.isRunning || supervisor.desiredRunning
        Task { [weak self] in
            let result = await runInBackground {
                runProcess(executable: bin, arguments: ["config", "show", "--json"], timeout: 5, environment: env)
            }
            guard let self else { return }
            guard result.ok, let view = decodeConfigView(result.stdout) else {
                self.showAlert("Could not load settings", result.failureDescription)
                return
            }
            let controller = self.settingsController ?? {
                let c = SettingsWindowController()
                c.onRevealConfig = { [weak self] path in self?.revealConfigPath(path) }
                c.onSave = { [weak self] req, done in self?.applySettings(req, done: done) }
                self.settingsController = c
                return c
            }()
            controller.load(view, bridgeRunning: running)
            controller.centerOnActiveScreen()
            (self as ForceActivating).forceActivate()
            controller.showWindow(nil)
            controller.window?.makeKeyAndOrderFront(nil)
        }
    }

    private func applySettings(_ req: BridgeConfigApply, done: @escaping @MainActor (String?) -> Void) {
        guard let bin = binary, let payload = encodeConfigApply(req) else {
            done("Could not encode settings.")
            return
        }
        let env = cliEnvironment
        Task {
            let result = await runInBackground {
                runProcess(executable: bin, arguments: ["config", "apply"], timeout: 10, environment: env, stdin: payload)
            }
            guard result.ok else {
                done(result.failureDescription)
                return
            }
            done(nil)
            if self.supervisor.isRunning || self.supervisor.desiredRunning {
                self.restartBridge()
            } else {
                self.startBridgeProcess(binary: bin)
                self.poll()
            }
        }
    }

    /// Reveals config.toml in Finder instead of opening the token file in an editor.
    private func revealConfigPath(_ path: String) {
        guard !path.isEmpty else { return }
        let url = URL(fileURLWithPath: path)
        if FileManager.default.fileExists(atPath: path) {
            NSWorkspace.shared.activateFileViewerSelecting([url])
            return
        }
        let dir = url.deletingLastPathComponent()
        if FileManager.default.fileExists(atPath: dir.path) {
            NSWorkspace.shared.activateFileViewerSelecting([dir])
        }
        showAlert("No configuration yet", "\(path) does not exist.\n\n\(configureHelp)")
    }

    /// Registers or removes this app as a login item (SMAppService.mainApp, macOS 13+).
    /// When macOS wants the owner's approval, it opens Login Items settings.
    @objc private func toggleOpenAtLogin() {
        let service = SMAppService.mainApp
        if service.status == .requiresApproval {
            SMAppService.openSystemSettingsLoginItems()
            return
        }
        let wasEnabled = service.status == .enabled
        do {
            if wasEnabled {
                try service.unregister()
            } else {
                try service.register()
            }
        } catch {
            showAlert(wasEnabled ? "Could not stop opening at login" : "Could not open at login",
                      error.localizedDescription)
        }
        if service.status == .requiresApproval {
            SMAppService.openSystemSettingsLoginItems()
        }
        renderLoginItem()
    }

    /// Checked when enabled; a dash while macOS waits for approval in System Settings.
    private func renderLoginItem() {
        switch SMAppService.mainApp.status {
        case .enabled: loginItem.state = .on
        case .requiresApproval: loginItem.state = .mixed
        default: loginItem.state = .off
        }
    }

    @objc private func quit() {
        NSApp.terminate(nil)
    }

    // MARK: Alerts

    /// An accessory app's alerts open behind other windows unless it is activated first.
    private func activate() {
        if #available(macOS 14.0, *) {
            NSApp.activate()
        } else {
            NSApp.activate(ignoringOtherApps: true)
        }
    }

    private func showAlert(_ title: String, _ text: String) {
        let alert = NSAlert()
        alert.alertStyle = .warning
        alert.messageText = title
        alert.informativeText = text.isEmpty ? "No output." : text
        alert.addButton(withTitle: "OK")
        activate()
        alert.runModal()
    }
}

/// activate(ignoringOtherApps:) is deprecated since macOS 14, but it is the
/// call that still activates a menu bar app from its own menu. Called
/// through this protocol so the one deliberate use does not warn.
@MainActor
private protocol ForceActivating {
    func forceActivate()
}

extension AppDelegate: ForceActivating {
    @available(macOS, deprecated: 14.0)
    func forceActivate() {
        NSApp.activate(ignoringOtherApps: true)
    }
}

// Top-level code runs on the main thread; say so in both Swift 5 and 6 modes.
MainActor.assumeIsolated {
    let app = NSApplication.shared
    let delegate = AppDelegate()
    app.delegate = delegate
    app.setActivationPolicy(.accessory) // menu bar only, no Dock icon
    app.run() // never returns; keeps `delegate` alive (NSApplication holds it weakly)
}
