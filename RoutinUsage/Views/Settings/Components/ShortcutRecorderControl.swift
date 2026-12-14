import AppKit
import SwiftUI

/// 通用设置中的快捷键录制控件：点击后按下组合键完成录制，支持清除和恢复默认。
struct ShortcutRecorderControl: View {
    @Binding var shortcut: GlobalShortcut?
    var isEnabled: Bool

    @State private var isRecording = false
    @State private var invalidMessage: String?

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(alignment: .trailing, spacing: 4) {
            HStack(spacing: 6) {
                recorderButton

                SettingsHoverIconButton(
                    systemImage: "xmark",
                    size: 24,
                    iconSize: 10,
                    help: "清除快捷键",
                    accessibilityLabel: "清除快捷键",
                    action: clearShortcut
                )
                .disabled(!isEnabled || shortcut == nil)
                .opacity(isEnabled && shortcut != nil ? 1 : 0.35)

                SettingsHoverIconButton(
                    systemImage: "arrow.counterclockwise",
                    size: 24,
                    iconSize: 10,
                    help: "恢复默认快捷键",
                    accessibilityLabel: "恢复默认快捷键",
                    action: resetShortcut
                )
                .disabled(!isEnabled || shortcut == .defaultShortcut)
                .opacity(isEnabled && shortcut != .defaultShortcut ? 1 : 0.35)
            }

            if let invalidMessage {
                Text(invalidMessage)
                    .font(SettingsTypography.caption)
                    .foregroundStyle(CompactPopoverPalette.criticalColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityLabel("错误：\(invalidMessage)")
            }
        }
    }

    private var recorderButton: some View {
        Button {
            guard isEnabled else { return }
            invalidMessage = nil
            isRecording.toggle()
        } label: {
            Text(labelText)
                .font(.system(size: 12, weight: .semibold, design: .monospaced))
                .foregroundStyle(isRecording ? Color.accentColor : Color.primary)
                .frame(minWidth: 74, minHeight: 24)
                .padding(.horizontal, 10)
                .background {
                    RoundedRectangle(cornerRadius: SettingsDesign.controlCornerRadius, style: .continuous)
                        .fill(SettingsDesign.fieldFill(colorScheme))
                }
                .overlay {
                    RoundedRectangle(cornerRadius: SettingsDesign.controlCornerRadius, style: .continuous)
                        .strokeBorder(
                            isRecording
                                ? Color.accentColor.opacity(0.78)
                                : SettingsDesign.fieldBorder(colorScheme),
                            lineWidth: isRecording ? 1.5 : 1
                        )
                }
        }
        .buttonStyle(SettingsPressFeedbackButtonStyle(pressedScale: 0.97))
        .disabled(!isEnabled)
        .opacity(isEnabled ? 1 : 0.5)
        .background {
            ShortcutKeyCaptureViewRepresentable(
                isRecording: $isRecording,
                onCapture: { captured in
                    invalidMessage = nil
                    shortcut = captured
                },
                onClear: clearShortcut,
                onCancel: { isRecording = false },
                onInvalid: { invalidMessage = $0 }
            )
        }
        .accessibilityLabel("唤起快捷键")
        .accessibilityValue(labelText)
        .help("点击后按下组合键，按 Esc 取消")
    }

    private var labelText: String {
        if isRecording {
            return "按下快捷键…"
        }
        guard let shortcut else {
            return "未设置"
        }
        return shortcut.displayString
    }

    private func clearShortcut() {
        invalidMessage = nil
        shortcut = nil
        isRecording = false
    }

    private func resetShortcut() {
        invalidMessage = nil
        shortcut = .defaultShortcut
        isRecording = false
    }
}

private struct ShortcutKeyCaptureViewRepresentable: NSViewRepresentable {
    @Binding var isRecording: Bool
    let onCapture: (GlobalShortcut) -> Void
    let onClear: () -> Void
    let onCancel: () -> Void
    let onInvalid: (String) -> Void

    func makeNSView(context: Context) -> ShortcutKeyCaptureView {
        let view = ShortcutKeyCaptureView()
        updateCallbacks(on: view)
        return view
    }

    func updateNSView(_ nsView: ShortcutKeyCaptureView, context: Context) {
        updateCallbacks(on: nsView)
        if isRecording {
            nsView.beginRecording()
        } else {
            nsView.endRecording()
        }
    }

    private func updateCallbacks(on view: ShortcutKeyCaptureView) {
        view.onCapture = onCapture
        view.onClear = onClear
        view.onCancel = onCancel
        view.onInvalid = onInvalid
    }
}

/// 透明视图只负责成为第一响应者并截获按键，点击继续交给 SwiftUI 按钮。
private final class ShortcutKeyCaptureView: NSView {
    var onCapture: ((GlobalShortcut) -> Void)?
    var onClear: (() -> Void)?
    var onCancel: (() -> Void)?
    var onInvalid: ((String) -> Void)?

    private var isRecording = false

    override var acceptsFirstResponder: Bool {
        true
    }

    /// 不参与命中测试，避免挡住上层的 SwiftUI 按钮。
    override func hitTest(_ point: NSPoint) -> NSView? {
        nil
    }

    func beginRecording() {
        guard !isRecording else { return }
        isRecording = true
        window?.makeKey()
        window?.makeFirstResponder(self)
    }

    func endRecording() {
        guard isRecording else { return }
        isRecording = false
        if window?.firstResponder === self {
            window?.makeFirstResponder(nil)
        }
    }

    override func resignFirstResponder() -> Bool {
        if isRecording {
            isRecording = false
            onCancel?()
        }
        return true
    }

    override func keyDown(with event: NSEvent) {
        guard isRecording else {
            super.keyDown(with: event)
            return
        }

        switch event.keyCode {
        case 53: // Esc
            finishRecording()
            onCancel?()
            return
        case 51, 117: // Delete / Forward Delete
            if event.modifierFlags.intersection(GlobalShortcut.supportedModifiers).isEmpty {
                finishRecording()
                onClear?()
                return
            }
        default:
            break
        }

        let shortcut = GlobalShortcut.shortcut(for: event)
        guard shortcut.hasRequiredModifier else {
            NSSound.beep()
            onInvalid?("请同时按下 ⌘、⌥ 或 ⌃ 键")
            return
        }
        finishRecording()
        onCapture?(shortcut)
    }

    override func performKeyEquivalent(with event: NSEvent) -> Bool {
        guard isRecording, event.type == .keyDown else {
            return super.performKeyEquivalent(with: event)
        }
        keyDown(with: event)
        return true
    }

    override func cancelOperation(_ sender: Any?) {
        guard isRecording else {
            super.cancelOperation(sender)
            return
        }
        finishRecording()
        onCancel?()
    }

    private func finishRecording() {
        isRecording = false
        if window?.firstResponder === self {
            window?.makeFirstResponder(nil)
        }
    }
}
