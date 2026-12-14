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

    func test全局快捷键弹窗未显示时唤起菜单栏弹窗且忽略已打开的设置窗口() throws {
        let body = try activatePopoverBody()

        // 复用现有弹窗展示逻辑（activatePopover 只负责分发）。
        XCTAssertTrue(body.contains("togglePopover(from: button)"))
        XCTAssertTrue(body.contains("popover.isShown"))
        // 不再因设置窗口已打开而跳到设置窗口。
        XCTAssertFalse(body.contains("settingsWindow"))
        XCTAssertFalse(body.contains("openSettingsWindow"))
        XCTAssertFalse(body.contains("deminiaturize"))
    }

    func test全局快捷键弹窗已显示时收起弹窗() throws {
        let body = try activatePopoverBody()
        let shownStart = try XCTUnwrap(body.range(of: "if popover.isShown"))
        let shownEnd = try XCTUnwrap(
            body.range(
                of: "togglePopover(from: button)",
                range: shownStart.lowerBound..<body.endIndex
            )
        )
        let shownBranch = body[shownStart.lowerBound..<shownEnd.lowerBound]

        // 已显示时走既有 closePopover 收起，而不是只把弹窗聚焦。
        XCTAssertTrue(shownBranch.contains("closePopover()"))
        XCTAssertFalse(shownBranch.contains("performClose"))
        XCTAssertFalse(shownBranch.contains("NSApp.activate"))
        XCTAssertFalse(shownBranch.contains("makeKeyAndOrderFront"))
    }

    func test全局快捷键注册回调触发弹窗开关() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "App", "StatusBarController.swift"
        ])

        XCTAssertTrue(source.contains("self?.activatePopover()"))
        XCTAssertFalse(source.contains("activateMainWindow"))
    }

    private func activatePopoverBody() throws -> Substring {
        let source = try TestSourceReader.read([
            "RoutinUsage", "App", "StatusBarController.swift"
        ])
        let start = try XCTUnwrap(source.range(of: "func activatePopover()"))
        let remainder = source[start.lowerBound...]
        let end = try XCTUnwrap(
            remainder.range(of: "private func updateStatusButton")
        )
        return remainder[..<end.lowerBound]
    }
}
