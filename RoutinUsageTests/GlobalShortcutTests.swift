import AppKit
import XCTest
@testable import RoutinUsage

final class GlobalShortcutTests: XCTestCase {
    func test默认快捷键为OptionCommandM() {
        let shortcut = GlobalShortcut.defaultShortcut

        XCTAssertEqual(shortcut.keyCode, 46)
        XCTAssertEqual(shortcut.modifierFlags, [.option, .command])
        XCTAssertEqual(shortcut.displayString, "⌥⌘M")
        XCTAssertTrue(shortcut.hasRequiredModifier)
    }

    func test修饰键按ControlOptionShiftCommand顺序展示() {
        let shortcut = GlobalShortcut(
            keyCode: 49,
            modifiers: [.command, .control, .shift, .option],
            keyLabel: "Space"
        )

        XCTAssertEqual(shortcut.displayString, "⌃⌥⇧⌘Space")
    }

    func testCarbon修饰键掩码映射() {
        XCTAssertEqual(
            GlobalShortcut.defaultShortcut.carbonModifiers,
            0x0100 | 0x0800
        )
        let all = GlobalShortcut(
            keyCode: 0,
            modifiers: [.command, .option, .control, .shift],
            keyLabel: "A"
        )
        XCTAssertEqual(all.carbonModifiers, 0x0100 | 0x0800 | 0x1000 | 0x0200)
    }

    func test仅Shift的快捷键视为无效并丢弃不支持的修饰键() {
        let shortcut = GlobalShortcut(
            keyCode: 0,
            modifiers: [.shift, .capsLock, .function],
            keyLabel: "A"
        )

        XCTAssertFalse(shortcut.hasRequiredModifier)
        XCTAssertEqual(shortcut.modifierFlags, [.shift])
    }

    func test全局快捷键Codable往返() throws {
        let shortcut = GlobalShortcut(
            keyCode: 120,
            modifiers: [.command, .option],
            keyLabel: "F2"
        )
        let data = try JSONEncoder().encode(shortcut)
        let decoded = try JSONDecoder().decode(GlobalShortcut.self, from: data)

        XCTAssertEqual(decoded, shortcut)
        XCTAssertEqual(decoded.displayString, "⌥⌘F2")
    }
}
