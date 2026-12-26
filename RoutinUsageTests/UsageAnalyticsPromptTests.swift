import XCTest
@testable import RoutinUsage

@MainActor
final class UsageAnalyticsPromptTests: XCTestCase {
    func test默认未弹且统计关闭时才允许引导() throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let controller = UsageAnalyticsPromptController(defaults: defaults)

        XCTAssertFalse(controller.hasBeenPrompted)
        XCTAssertNil(controller.decision)
        XCTAssertTrue(controller.shouldPresent(isAnalyticsEnabled: false))
        XCTAssertFalse(controller.shouldPresent(isAnalyticsEnabled: true))
        XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.promptShownKey))
        XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.promptDecisionKey))
    }

    func test弹窗展示后立即持久化且重启后不再弹() throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let controller = UsageAnalyticsPromptController(defaults: defaults)
        XCTAssertTrue(controller.shouldPresent(isAnalyticsEnabled: false))

        controller.markPresented()
        XCTAssertTrue(controller.hasBeenPrompted)
        XCTAssertFalse(controller.shouldPresent(isAnalyticsEnabled: false))
        XCTAssertTrue(defaults.bool(forKey: UsageAnalyticsPreference.promptShownKey))
        XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.promptDecisionKey))

        let reloaded = UsageAnalyticsPromptController(defaults: defaults)
        XCTAssertTrue(reloaded.hasBeenPrompted)
        XCTAssertFalse(reloaded.shouldPresent(isAnalyticsEnabled: false))
    }

    func test同意或拒绝后持久化决策且重启后不再弹也不自动开启统计() throws {
        for decision in [UsageAnalyticsPromptController.Decision.accepted, .declined] {
            let (suiteName, defaults) = try makeDefaults()
            defer { defaults.removePersistentDomain(forName: suiteName) }

            let controller = UsageAnalyticsPromptController(defaults: defaults)
            controller.markPresented()
            controller.recordDecision(decision)

            XCTAssertTrue(controller.hasBeenPrompted)
            XCTAssertEqual(controller.decision, decision)
            XCTAssertFalse(controller.shouldPresent(isAnalyticsEnabled: false))
            XCTAssertTrue(defaults.bool(forKey: UsageAnalyticsPreference.promptShownKey))
            XCTAssertEqual(
                defaults.string(forKey: UsageAnalyticsPreference.promptDecisionKey),
                decision.rawValue
            )

            // 记录引导选择不会改动匿名统计开关，也不会写出开启标记或 installId。
            XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.enabledKey))
            XCTAssertNil(defaults.string(forKey: UsageAnalyticsPreference.installIDKey))
            let reporter = UsageAnalyticsReporter(defaults: defaults, appVersion: "6.6.0")
            XCTAssertFalse(reporter.isEnabled)

            let reloaded = UsageAnalyticsPromptController(defaults: defaults)
            XCTAssertTrue(reloaded.hasBeenPrompted)
            XCTAssertEqual(reloaded.decision, decision)
            XCTAssertFalse(reloaded.shouldPresent(isAnalyticsEnabled: false))
            XCTAssertFalse(reporter.isEnabled)
        }
    }

    func test已开启用户即使从未弹过也不显示引导() throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)

        let controller = UsageAnalyticsPromptController(defaults: defaults)
        XCTAssertFalse(controller.hasBeenPrompted)
        XCTAssertFalse(controller.shouldPresent(isAnalyticsEnabled: true))
        XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.promptShownKey))
    }

    func test引导弹窗文案隐私说明与同意后设置路由高亮实现() throws {
        let popover = try TestSourceReader.read(["RoutinUsage", "Views", "UsagePopoverView.swift"])
        let popup = try TestSourceReader.read(["RoutinUsage", "Views", "UsageAnalyticsPromptPopup.swift"])
        let controller = try TestSourceReader.read([
            "RoutinUsage", "Analytics", "UsageAnalyticsPromptController.swift"
        ])
        let reporter = try TestSourceReader.read([
            "RoutinUsage", "Analytics", "UsageAnalyticsReporter.swift"
        ])
        let environment = try TestSourceReader.read(["RoutinUsage", "App", "AppEnvironment.swift"])
        let statusBar = try TestSourceReader.read(["RoutinUsage", "App", "StatusBarController.swift"])
        let settingsWindow = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "SettingsWindowView.swift"
        ])
        let help = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "HelpUpdateView.swift"
        ])
        let docs = try TestSourceReader.read(["docs", "首次运行说明.md"])

        // 触发条件：未开启且未弹过；展示即持久化；同意仅路由、不自动开启。
        XCTAssertTrue(popover.contains("presentAnalyticsPromptIfNeeded()"))
        XCTAssertTrue(popover.contains("controller.shouldPresent(isAnalyticsEnabled: usageAnalyticsEnabled)"))
        XCTAssertTrue(popover.contains("controller.markPresented()"))
        XCTAssertTrue(popover.contains("analyticsPromptController?.recordDecision(.accepted)"))
        XCTAssertTrue(popover.contains("analyticsPromptController?.recordDecision(.declined)"))
        XCTAssertTrue(popover.contains("openAnalyticsSettings()"))
        XCTAssertTrue(popover.contains("updateStatus.readyToInstallUpdate == nil"))
        XCTAssertTrue(popover.contains("onChange(of: updateStatus.readyToInstallUpdate)"))
        XCTAssertFalse(popover.contains("setEnabled(true)"))

        XCTAssertTrue(controller.contains("UsageAnalyticsPreference.promptShownKey"))
        XCTAssertTrue(controller.contains("UsageAnalyticsPreference.promptDecisionKey"))
        XCTAssertTrue(controller.contains("func markPresented()"))
        XCTAssertTrue(controller.contains("func recordDecision(_ decision: Decision)"))
        XCTAssertTrue(controller.contains("!isAnalyticsEnabled && !hasBeenPrompted"))
        XCTAssertTrue(reporter.contains("promptShownKey"))
        XCTAssertTrue(reporter.contains("promptDecisionKey"))

        // 文案与无障碍：清晰说明默认关闭与不上传个人数据，支持关闭与减少动态效果。
        XCTAssertTrue(popup.contains("愿意帮助改进 MyToken 吗？"))
        XCTAssertTrue(popup.contains("愿意，去开启"))
        XCTAssertTrue(popup.contains("暂不开启"))
        XCTAssertTrue(popup.contains("不包含账号、密钥、Token、用量、余额或任何个人数据"))
        XCTAssertTrue(popup.contains("默认关闭"))
        XCTAssertTrue(popup.contains("accessibilityReduceMotion"))
        XCTAssertTrue(popup.contains("onExitCommand"))
        XCTAssertTrue(popup.contains("accessibilityLabel(\"愿意，去开启\")"))
        XCTAssertTrue(popup.contains("accessibilityLabel(\"暂不开启\")"))
        XCTAssertTrue(popup.contains("accessibilityLabel(\"关闭并暂不开启\")"))
        XCTAssertFalse(popup.contains("usageAnalyticsReporter"))
        XCTAssertFalse(popup.contains("setEnabled"))

        // 路由与高亮：设置窗口切到帮助页，滚动并高亮匿名统计开关行。
        XCTAssertTrue(environment.contains("requestAnalyticsSettingHighlight()"))
        XCTAssertTrue(environment.contains("consumeAnalyticsSettingHighlight(_ token: UUID)"))
        XCTAssertTrue(statusBar.contains("func presentAnalyticsSetting()"))
        XCTAssertTrue(statusBar.contains("environment.requestAnalyticsSettingHighlight()"))
        XCTAssertTrue(statusBar.contains("myTokenRevealAnalyticsSetting"))
        XCTAssertTrue(statusBar.contains("openAnalyticsSettings: { [weak self] in"))
        XCTAssertTrue(statusBar.contains("self?.presentAnalyticsSetting()"))
        XCTAssertTrue(statusBar.contains("usageAnalyticsEnabled: environment.usageAnalyticsReporter.isEnabled"))
        XCTAssertTrue(settingsWindow.contains("myTokenRevealAnalyticsSetting"))
        XCTAssertTrue(settingsWindow.contains("selectedSection = .help"))
        XCTAssertTrue(settingsWindow.contains("analyticsHighlightToken"))
        XCTAssertTrue(settingsWindow.contains("applyPendingAnalyticsHighlight()"))
        XCTAssertTrue(help.contains("analyticsHighlightToken"))
        XCTAssertTrue(help.contains("scrollTo(Self.analyticsRowAnchor"))
        XCTAssertTrue(help.contains("isAnalyticsHighlighted"))
        XCTAssertTrue(help.contains("AnalyticsRowHighlight"))
        XCTAssertTrue(help.contains("在这里开启"))
        XCTAssertTrue(help.contains("accessibilityReduceMotion"))
        XCTAssertTrue(help.contains("paused: reduceMotion"))

        XCTAssertTrue(docs.contains("愿意帮助改进 MyToken 吗？"))
        XCTAssertTrue(docs.contains("usageAnalyticsPromptShown"))
        XCTAssertTrue(docs.contains("不会自动打开开关"))
    }
}

private extension UsageAnalyticsPromptTests {
    func makeDefaults() throws -> (suiteName: String, defaults: UserDefaults) {
        let suiteName = "UsageAnalyticsPromptTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        return (suiteName, defaults)
    }
}
