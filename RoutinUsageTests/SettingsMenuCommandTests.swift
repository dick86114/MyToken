import XCTest

final class SettingsMenuCommandTests: XCTestCase {
    func test快捷键逗号指向真正的设置窗口() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "App", "RoutinUsageApp.swift"
        ])

        // ⌘, 必须走 CommandGroup 替换默认项，接到真正打开设置窗口的入口，
        // 而不是让系统打开空的 Settings scene（会弹出空白窗口）。
        XCTAssertTrue(source.contains("CommandGroup(replacing: .appSettings)"))
        XCTAssertTrue(source.contains(".keyboardShortcut(\",\")"))
        XCTAssertTrue(source.contains("StatusBarController.shared?.presentSettings()"))
    }
}
