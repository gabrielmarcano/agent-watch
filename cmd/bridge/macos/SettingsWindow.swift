import AppKit
import Foundation

/// Native macOS Settings window for Agent Watch Bridge.
/// Reads configuration via `config show --json` (never exposing the saved token)
/// and writes via `config apply` over stdin (keeping the token out of argv).
@MainActor
final class SettingsWindowController: NSWindowController, NSTableViewDataSource, NSTableViewDelegate {
    private let relayField = NSTextField()
    private let tokenField = NSSecureTextField()
    private let hostNameField = NSTextField()
    private let rootsTable = NSTableView()
    private let removeRootButton = NSButton()
    private let claudeCheck = NSButton(checkboxWithTitle: "Claude Code (claude)", target: nil, action: nil)
    private let agyCheck = NSButton(checkboxWithTitle: "Antigravity (agy)", target: nil, action: nil)
    private let opencodeCheck = NSButton(checkboxWithTitle: "OpenCode (opencode)", target: nil, action: nil)
    private let awayCheck = NSButton(checkboxWithTitle: "Only Notify When Away", target: nil, action: nil)
    private let errorLabel = NSTextField(wrappingLabelWithString: "")
    private let saveButton = NSButton()
    private let cancelButton = NSButton()
    private let revealButton = NSButton()

    private var roots: [String] = []
    private var configPath = ""
    private var hasHostToken = false
    private var isSaving = false

    var onSave: ((BridgeConfigApply, @escaping @MainActor (String?) -> Void) -> Void)?
    var onRevealConfig: ((String) -> Void)?

    init() {
        let win = NSWindow(
            contentRect: NSRect(x: 0, y: 0, width: 480, height: 470),
            styleMask: [.titled, .closable],
            backing: .buffered,
            defer: false
        )
        win.title = "Agent Watch Bridge Settings"
        win.isReleasedWhenClosed = false
        win.collectionBehavior = [.moveToActiveSpace, .fullScreenAuxiliary]
        super.init(window: win)
        buildUI()
        centerOnActiveScreen()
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

    required init?(coder: NSCoder) { nil }

    func load(_ view: BridgeConfigView, bridgeRunning: Bool) {
        configPath = view.configPath
        hasHostToken = view.hasHostToken
        relayField.stringValue = view.relayURL
        tokenField.stringValue = ""
        tokenField.placeholderString = view.hasHostToken
            ? "Saved — leave blank to keep current token"
            : "64-character hex host token"
        hostNameField.stringValue = view.hostName
        awayCheck.state = view.pushPresence ? .on : .off

        roots = view.sessionRoots
        rootsTable.reloadData()
        updateRemoveButton()

        let activeKinds = Set(view.sessionKinds.isEmpty ? ["claude", "agy", "opencode"] : view.sessionKinds)
        claudeCheck.state = activeKinds.contains("claude") ? .on : .off
        agyCheck.state = activeKinds.contains("agy") ? .on : .off
        opencodeCheck.state = activeKinds.contains("opencode") ? .on : .off

        saveButton.title = bridgeRunning ? "Save & Restart" : "Save & Start"
        revealButton.isEnabled = !configPath.isEmpty
        setError(nil)
        setSaving(false)
    }

    // MARK: - UI

    private func buildUI() {
        guard let content = window?.contentView else { return }

        let root = NSStackView()
        root.orientation = .vertical
        root.alignment = .leading
        root.spacing = 14
        root.translatesAutoresizingMaskIntoConstraints = false
        content.addSubview(root)

        NSLayoutConstraint.activate([
            root.topAnchor.constraint(equalTo: content.topAnchor, constant: 18),
            root.leadingAnchor.constraint(equalTo: content.leadingAnchor, constant: 20),
            root.trailingAnchor.constraint(equalTo: content.trailingAnchor, constant: -20),
            root.bottomAnchor.constraint(equalTo: content.bottomAnchor, constant: -16),
        ])

        // Relay section
        root.addArrangedSubview(sectionHeader("Relay Connection"))

        relayField.placeholderString = "wss://relay.example.com/v1/host"
        hostNameField.placeholderString = "Optional (defaults to this Mac's hostname)"

        let form = NSGridView(views: [
            [fieldLabel("Relay URL:"), relayField],
            [fieldLabel("Host Token:"), tokenField],
            [fieldLabel("Host Name:"), hostNameField],
        ])
        form.rowSpacing = 8
        form.columnSpacing = 10
        form.column(at: 0).xPlacement = .trailing
        form.column(at: 0).width = 86
        form.translatesAutoresizingMaskIntoConstraints = false
        root.addArrangedSubview(form)
        form.widthAnchor.constraint(equalTo: root.widthAnchor).isActive = true

        root.addArrangedSubview(divider(matching: root))

        // New Sessions section
        root.addArrangedSubview(sectionHeader("New Sessions from Phone"))

        let foldersHint = NSTextField(labelWithString: "Allowed project folders (leave empty to disable remote session creation):")
        foldersHint.font = .systemFont(ofSize: NSFont.smallSystemFontSize)
        foldersHint.textColor = .secondaryLabelColor
        root.addArrangedSubview(foldersHint)

        let col = NSTableColumn(identifier: NSUserInterfaceItemIdentifier("folder"))
        col.title = "Folder"
        rootsTable.addTableColumn(col)
        rootsTable.headerView = nil
        rootsTable.usesAlternatingRowBackgroundColors = true
        rootsTable.rowHeight = 20
        rootsTable.dataSource = self
        rootsTable.delegate = self

        let scroll = NSScrollView()
        scroll.documentView = rootsTable
        scroll.hasVerticalScroller = true
        scroll.borderType = .bezelBorder
        scroll.translatesAutoresizingMaskIntoConstraints = false
        root.addArrangedSubview(scroll)
        NSLayoutConstraint.activate([
            scroll.widthAnchor.constraint(equalTo: root.widthAnchor),
            scroll.heightAnchor.constraint(equalToConstant: 88),
        ])

        let addBtn = NSButton(title: "+ Add Folder…", target: self, action: #selector(addFolder))
        addBtn.bezelStyle = .rounded
        addBtn.controlSize = .small

        removeRootButton.title = "Remove"
        removeRootButton.target = self
        removeRootButton.action = #selector(removeFolder)
        removeRootButton.bezelStyle = .rounded
        removeRootButton.controlSize = .small
        removeRootButton.isEnabled = false

        let folderButtons = NSStackView(views: [addBtn, removeRootButton])
        folderButtons.orientation = .horizontal
        folderButtons.spacing = 8
        root.addArrangedSubview(folderButtons)

        let kindsRow = NSStackView(views: [claudeCheck, agyCheck, opencodeCheck])
        kindsRow.orientation = .horizontal
        kindsRow.spacing = 12
        root.addArrangedSubview(kindsRow)

        root.addArrangedSubview(divider(matching: root))

        // Notifications section
        root.addArrangedSubview(sectionHeader("Notifications"))
        root.addArrangedSubview(awayCheck)

        let awayCaption = NSTextField(wrappingLabelWithString: "Holds back pushes while you're active at this Mac (10 min idle or screen lock).")
        awayCaption.font = .systemFont(ofSize: NSFont.smallSystemFontSize)
        awayCaption.textColor = .secondaryLabelColor
        root.addArrangedSubview(awayCaption)
        awayCaption.widthAnchor.constraint(equalTo: root.widthAnchor).isActive = true

        // Inline error label
        errorLabel.font = .systemFont(ofSize: NSFont.smallSystemFontSize)
        errorLabel.textColor = .systemRed
        errorLabel.isHidden = true
        root.addArrangedSubview(errorLabel)
        errorLabel.widthAnchor.constraint(equalTo: root.widthAnchor).isActive = true

        // Footer buttons
        revealButton.title = "Show in Finder"
        revealButton.target = self
        revealButton.action = #selector(revealInFinder)
        revealButton.bezelStyle = .rounded

        cancelButton.title = "Cancel"
        cancelButton.target = self
        cancelButton.action = #selector(cancel)
        cancelButton.bezelStyle = .rounded
        cancelButton.keyEquivalent = "\u{1b}"

        saveButton.title = "Save & Restart"
        saveButton.target = self
        saveButton.action = #selector(save)
        saveButton.bezelStyle = .rounded
        saveButton.keyEquivalent = "\r"

        let spacer = NSView()
        spacer.setContentHuggingPriority(.defaultLow, for: .horizontal)
        let footer = NSStackView(views: [revealButton, spacer, cancelButton, saveButton])
        footer.orientation = .horizontal
        footer.spacing = 8
        footer.translatesAutoresizingMaskIntoConstraints = false
        root.addArrangedSubview(footer)
        footer.widthAnchor.constraint(equalTo: root.widthAnchor).isActive = true
    }

    private func sectionHeader(_ text: String) -> NSTextField {
        let label = NSTextField(labelWithString: text)
        label.font = .systemFont(ofSize: NSFont.systemFontSize, weight: .semibold)
        return label
    }

    private func fieldLabel(_ text: String) -> NSTextField {
        let label = NSTextField(labelWithString: text)
        label.alignment = .right
        label.font = .systemFont(ofSize: NSFont.systemFontSize)
        return label
    }

    private func divider(matching container: NSView) -> NSBox {
        let box = NSBox()
        box.boxType = .separator
        box.translatesAutoresizingMaskIntoConstraints = false
        box.widthAnchor.constraint(equalTo: container.widthAnchor).isActive = true
        return box
    }

    private func setError(_ message: String?) {
        if let message, !message.isEmpty {
            errorLabel.stringValue = message
            errorLabel.isHidden = false
        } else {
            errorLabel.stringValue = ""
            errorLabel.isHidden = true
        }
    }

    private func setSaving(_ saving: Bool) {
        isSaving = saving
        saveButton.isEnabled = !saving
        cancelButton.isEnabled = !saving
    }

    private func updateRemoveButton() {
        removeRootButton.isEnabled = rootsTable.selectedRow >= 0 && rootsTable.selectedRow < roots.count
    }

    // MARK: - NSTableViewDataSource / Delegate

    func numberOfRows(in tableView: NSTableView) -> Int {
        roots.count
    }

    func tableView(_ tableView: NSTableView, viewFor tableColumn: NSTableColumn?, row: Int) -> NSView? {
        let id = NSUserInterfaceItemIdentifier("RootCell")
        let cell = (tableView.makeView(withIdentifier: id, owner: self) as? NSTableCellView) ?? {
            let v = NSTableCellView()
            v.identifier = id
            let tf = NSTextField(labelWithString: "")
            tf.lineBreakMode = .byTruncatingMiddle
            tf.translatesAutoresizingMaskIntoConstraints = false
            v.addSubview(tf)
            v.textField = tf
            NSLayoutConstraint.activate([
                tf.leadingAnchor.constraint(equalTo: v.leadingAnchor, constant: 4),
                tf.trailingAnchor.constraint(equalTo: v.trailingAnchor, constant: -4),
                tf.centerYAnchor.constraint(equalTo: v.centerYAnchor),
            ])
            return v
        }()
        cell.textField?.stringValue = roots[row]
        return cell
    }

    func tableViewSelectionDidChange(_ notification: Notification) {
        updateRemoveButton()
    }

    // MARK: - Actions

    @objc private func addFolder() {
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
                if !self.roots.contains(path) {
                    self.roots.append(path)
                    self.rootsTable.reloadData()
                }
            }
        }
    }

    @objc private func removeFolder() {
        let idx = rootsTable.selectedRow
        guard idx >= 0 && idx < roots.count else { return }
        roots.remove(at: idx)
        rootsTable.reloadData()
        updateRemoveButton()
    }

    @objc private func revealInFinder() {
        onRevealConfig?(configPath)
    }

    @objc private func cancel() {
        window?.close()
    }

    @objc private func save() {
        guard !isSaving else { return }
        let url = relayField.stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
        let token = tokenField.stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
        if url.isEmpty {
            setError("Relay URL is required.")
            return
        }
        if token.isEmpty && !hasHostToken {
            setError("Host Token is required (64 hexadecimal characters).")
            return
        }

        var kinds: [String] = []
        if claudeCheck.state == .on { kinds.append("claude") }
        if agyCheck.state == .on { kinds.append("agy") }
        if opencodeCheck.state == .on { kinds.append("opencode") }

        let req = BridgeConfigApply(
            relayUrl: url,
            hostToken: token,
            hostName: hostNameField.stringValue.trimmingCharacters(in: .whitespacesAndNewlines),
            pushPresence: awayCheck.state == .on,
            sessionRoots: roots,
            sessionKinds: kinds
        )

        setError(nil)
        setSaving(true)
        onSave?(req) { [weak self] err in
            guard let self else { return }
            self.setSaving(false)
            if let err {
                self.setError(err)
            } else {
                self.window?.close()
            }
        }
    }
}
