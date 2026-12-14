import AppKit
import Foundation

/// 一个全局快捷键组合，按 Carbon 虚拟键码和修饰键保存，便于注册系统热键。
struct GlobalShortcut: Codable, Equatable, Hashable, Sendable {
    /// `kVK_*` 虚拟键码（对应 `NSEvent.keyCode`）。
    var keyCode: UInt32
    /// `NSEvent.ModifierFlags` 中受支持修饰键的原始值。
    var modifiers: UInt
    /// 用于界面展示的键名，例如 "M"、"F5"、"Space"。
    var keyLabel: String

    static let defaultShortcut = GlobalShortcut(
        keyCode: 46, // kVK_ANSI_M
        modifiers: [.option, .command],
        keyLabel: "M"
    )

    /// 允许参与全局快捷键的修饰键。
    static let supportedModifiers: NSEvent.ModifierFlags = [.command, .option, .control, .shift]
    /// 缺少这些修饰键（只按 Shift 也算无效）的热键会拦截全局输入，因此不允许注册。
    static let requiredModifiers: NSEvent.ModifierFlags = [.command, .option, .control]

    init(keyCode: UInt32, modifiers: NSEvent.ModifierFlags, keyLabel: String) {
        self.keyCode = keyCode
        self.modifiers = modifiers.intersection(Self.supportedModifiers).rawValue
        self.keyLabel = keyLabel
    }

    var modifierFlags: NSEvent.ModifierFlags {
        NSEvent.ModifierFlags(rawValue: modifiers)
            .intersection(Self.supportedModifiers)
    }

    var hasRequiredModifier: Bool {
        !modifierFlags.intersection(Self.requiredModifiers).isEmpty
    }

    /// Carbon `RegisterEventHotKey` 使用的修饰键掩码。
    var carbonModifiers: UInt32 {
        var result: UInt32 = 0
        if modifierFlags.contains(.command) { result |= 0x0100 } // cmdKey
        if modifierFlags.contains(.shift) { result |= 0x0200 } // shiftKey
        if modifierFlags.contains(.option) { result |= 0x0800 } // optionKey
        if modifierFlags.contains(.control) { result |= 0x1000 } // controlKey
        return result
    }

    /// 按 macOS 习惯顺序（⌃⌥⇧⌘）展示。
    var displayString: String {
        var result = ""
        if modifierFlags.contains(.control) { result += "⌃" }
        if modifierFlags.contains(.option) { result += "⌥" }
        if modifierFlags.contains(.shift) { result += "⇧" }
        if modifierFlags.contains(.command) { result += "⌘" }
        return result + keyLabel
    }

    /// 从按键事件得到可展示的键名；功能键等没有可读字符的键使用符号。
    static func keyLabel(for event: NSEvent) -> String {
        if let label = specialKeyLabels[event.keyCode] {
            return label
        }
        if let characters = event.charactersIgnoringModifiers, !characters.isEmpty {
            return characters.uppercased()
        }
        return "Key \(event.keyCode)"
    }

    static func shortcut(for event: NSEvent) -> GlobalShortcut {
        GlobalShortcut(
            keyCode: UInt32(event.keyCode),
            modifiers: event.modifierFlags,
            keyLabel: keyLabel(for: event)
        )
    }

    static let specialKeyLabels: [UInt16: String] = [
        36: "↩", 76: "↩",
        48: "⇥",
        49: "Space",
        51: "⌫",
        53: "⎋",
        71: "⌧",
        117: "⌦",
        115: "↖",
        119: "↘",
        116: "⇞",
        121: "⇟",
        123: "←",
        124: "→",
        125: "↓",
        126: "↑",
        122: "F1",
        120: "F2",
        99: "F3",
        118: "F4",
        96: "F5",
        97: "F6",
        98: "F7",
        100: "F8",
        101: "F9",
        109: "F10",
        103: "F11",
        111: "F12",
        105: "F13",
        107: "F14",
        113: "F15",
        106: "F16",
        64: "F17",
        79: "F18",
        80: "F19",
        90: "F20"
    ]
}
