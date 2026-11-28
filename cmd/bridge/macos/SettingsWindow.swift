import AppKit
import Foundation
import SwiftUI

/// Observable state backing the native SwiftUI Settings form.
@MainActor
final class SettingsModel: ObservableObject {
    @Published var relayURL = ""
    @Published var hostToken = ""
    @Published var hostName = ""
    @Published var hasHostToken = false
    @Published var configPath = ""
    @Published var sessionRoots: [String] = []
    @Published var allowClaude = true
    @Published var allowAgy = true
    @Published var allowOpencode = true
    @Published var pushPresence = false
    @Published var bridgeRunning = false
    @Published var isSaving = false
    @Published var errorMessage: String?

    func load(_ view: BridgeConfigView, bridgeRunning: Bool) {
        self.configPath = view.configPath
        self.hasHostToken = view.hasHostToken
        self.relayURL = view.relayURL
        self.hostToken = ""
        self.hostName = view.hostName
        self.pushPresence = view.pushPresence
        self.sessionRoots = view.sessionRoots
        self.bridgeRunning = bridgeRunning
        self.isSaving = false
        self.errorMessage = nil

        let activeKinds = Set(view.sessionKinds.isEmpty ? ["claude", "agy", "opencode"] : view.sessionKinds)
        self.allowClaude = activeKinds.contains("claude")
        self.allowAgy = activeKinds.contains("agy")
        self.allowOpencode = activeKinds.contains("opencode")
    }

    func buildApplyRequest() -> Result<BridgeConfigApply, SettingsValidationError> {
        let url = relayURL.trimmingCharacters(in: .whitespacesAndNewlines)
        let token = hostToken.trimmingCharacters(in: .whitespacesAndNewlines)
        if url.isEmpty {
            return .failure(SettingsValidationError("Relay URL is required."))
        }
        if token.isEmpty && !hasHostToken {
            return .failure(SettingsValidationError("Host Token is required (64 hexadecimal characters)."))
        }
        var kinds: [String] = []
        if allowClaude { kinds.append("claude") }
        if allowAgy { kinds.append("agy") }
        if allowOpencode { kinds.append("opencode") }

        return .success(BridgeConfigApply(
            relayUrl: url,
            hostToken: token,
            hostName: hostName.trimmingCharacters(in: .whitespacesAndNewlines),
            pushPresence: pushPresence,
            sessionRoots: sessionRoots,
            sessionKinds: kinds
        ))
    }
}

struct SettingsValidationError: Error {
    let message: String
    init(_ message: String) { self.message = message }
}

private struct SettingsView: View {
    @ObservedObject var model: SettingsModel
    var onAddFolder: () -> Void
    var onRevealConfig: () -> Void
    var onCancel: () -> Void
    var onSave: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            Form {
                Section("Relay") {
                    TextField("Relay URL", text: $model.relayURL, prompt: Text("wss://relay.example.com/v1/host"))
                        .multilineTextAlignment(.trailing)
                    SecureField(
                        "Host Token",
                        text: $model.hostToken,
                        prompt: Text(model.hasHostToken ? "Saved (leave blank to keep)" : "64-character hex token")
                    )
                    .multilineTextAlignment(.trailing)
                    TextField("Host Name", text: $model.hostName, prompt: Text("Default (this Mac)"))
                        .multilineTextAlignment(.trailing)
                }

                Section {
                    if model.sessionRoots.isEmpty {
                        Text("No folders allowed — remote session creation is off.")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(model.sessionRoots, id: \.self) { root in
                            HStack(spacing: 8) {
                                Image(systemName: "folder.fill")
                                    .foregroundStyle(.blue)
                                Text(root)
                                    .lineLimit(1)
                                    .truncationMode(.middle)
                                Spacer()
                                Button {
                                    model.sessionRoots.removeAll { $0 == root }
                                } label: {
                                    Image(systemName: "minus.circle.fill")
                                        .foregroundStyle(.secondary)
                                }
                                .buttonStyle(.plain)
                                .help("Remove folder")
                            }
                        }
                    }

                    Button(action: onAddFolder) {
                        Label("Add Folder…", systemImage: "plus")
                    }
                    .buttonStyle(.borderless)
                } header: {
                    Text("Allowed Folders")
                } footer: {
                    Text("Project roots where your phone may start new agent sessions.")
                }

                Section("Allowed Agents") {
                    Toggle("Claude Code", isOn: $model.allowClaude)
                    Toggle("Antigravity", isOn: $model.allowAgy)
                    Toggle("OpenCode", isOn: $model.allowOpencode)
                }

                Section {
                    Toggle("Only Notify When Away", isOn: $model.pushPresence)
                } header: {
                    Text("Notifications")
                } footer: {
                    Text("Holds back pushes while you're active at this Mac (10 min idle or screen lock).")
                }
            }
            .formStyle(.grouped)

            if let err = model.errorMessage, !err.isEmpty {
                HStack(spacing: 6) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .foregroundStyle(.red)
                    Text(err)
                        .font(.callout)
                        .foregroundStyle(.red)
                        .lineLimit(3)
                    Spacer()
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 8)
                .background(Color.red.opacity(0.08))
            }

            Divider()

            HStack(spacing: 10) {
                Button("Show in Finder", action: onRevealConfig)
                    .disabled(model.configPath.isEmpty)
                Spacer()
                Button("Cancel", action: onCancel)
                    .keyboardShortcut(.cancelAction)
                    .disabled(model.isSaving)
                Button(model.bridgeRunning ? "Save & Restart" : "Save & Start", action: onSave)
                    .keyboardShortcut(.defaultAction)
                    .buttonStyle(.borderedProminent)
                    .disabled(model.isSaving)
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
        }
        .frame(width: 480, height: 560)
    }
}

/// Native macOS Settings window for Agent Watch Bridge, rendered with SwiftUI
/// `.formStyle(.grouped)` to match macOS System Settings.
@MainActor
final class SettingsWindowController: NSWindowController {
    private let model = SettingsModel()

    var onSave: ((BridgeConfigApply, @escaping @MainActor (String?) -> Void) -> Void)?
    var onRevealConfig: ((String) -> Void)?

    init() {
        let win = NSWindow(
            contentRect: NSRect(x: 0, y: 0, width: 480, height: 560),
            styleMask: [.titled, .closable],
            backing: .buffered,
            defer: false
        )
        win.title = "Agent Watch Bridge Settings"
        win.isReleasedWhenClosed = false
        win.collectionBehavior = [.moveToActiveSpace, .fullScreenAuxiliary]
        super.init(window: win)

        let view = SettingsView(
            model: model,
            onAddFolder: { [weak self] in self?.addFolder() },
            onRevealConfig: { [weak self] in
                guard let self else { return }
                self.onRevealConfig?(self.model.configPath)
            },
            onCancel: { [weak self] in self?.window?.close() },
            onSave: { [weak self] in self?.save() }
        )
        let host = NSHostingController(rootView: view)
        win.contentViewController = host
        centerOnActiveScreen()
    }

    required init?(coder: NSCoder) { nil }

    func load(_ view: BridgeConfigView, bridgeRunning: Bool) {
        model.load(view, bridgeRunning: bridgeRunning)
    }

    func centerOnActiveScreen() {
        guard let win = window else { return }
        let mouse = NSEvent.mouseLocation
        let screen = NSScreen.screens.first(where: { NSMouseInRect(mouse, $0.frame, false) })
            ?? NSScreen.main
            ?? NSScreen.screens.first
        guard let visible = screen?.visibleFrame else {
            win.center()
            return
        }
        let size = win.frame.size
        let origin = NSPoint(
            x: visible.midX - size.width / 2,
            y: visible.midY - size.height / 2
        )
        win.setFrameOrigin(origin)
    }

    private func addFolder() {
        let panel = NSOpenPanel()
        panel.canChooseFiles = false
        panel.canChooseDirectories = true
        panel.allowsMultipleSelection = false
        panel.prompt = "Allow Folder"
        guard let win = window else { return }
        panel.beginSheetModal(for: win) { [weak self] resp in
            guard resp == .OK, let url = panel.url else { return }
            Task { @MainActor [weak self] in
                guard let self else { return }
                let path = url.path
                if !self.model.sessionRoots.contains(path) {
                    self.model.sessionRoots.append(path)
                }
            }
        }
    }

    private func save() {
        guard !model.isSaving else { return }
        switch model.buildApplyRequest() {
        case .failure(let err):
            model.errorMessage = err.message
        case .success(let req):
            model.errorMessage = nil
            model.isSaving = true
            onSave?(req) { [weak self] err in
                guard let self else { return }
                self.model.isSaving = false
                if let err {
                    self.model.errorMessage = err
                } else {
                    self.window?.close()
                }
            }
        }
    }
}
