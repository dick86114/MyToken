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
        XCTAssertTrue(controller.presentIfEligible(isAnalyticsEnabled: false))
        XCTAssertTrue(controller.hasBeenPrompted)
        XCTAssertFalse(controller.shouldPresent(isAnalyticsEnabled: false))
        XCTAssertTrue(defaults.bool(forKey: UsageAnalyticsPreference.promptShownKey))
        XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.promptDecisionKey))

        let reloaded = UsageAnalyticsPromptController(defaults: defaults)
        XCTAssertTrue(reloaded.hasBeenPrompted)
        XCTAssertFalse(reloaded.shouldPresent(isAnalyticsEnabled: false))
        XCTAssertFalse(reloaded.presentIfEligible(isAnalyticsEnabled: false))
    }

    func test待重启更新存在时仍允许引导且仅一次落盘() throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let controller = UsageAnalyticsPromptController(defaults: defaults)
        let readyToInstall = UsageAnalyticsPromptContext(
            isAnalyticsEnabled: false,
            isUpdateReadyToInstall: true,
            isInstallingUpdate: false,
            isUpdateDetailsPresented: false
        )

        // 待重启更新（.readyToInstall）不再作为阻断条件：仅安装进行中或更新详情弹窗才让路。
        XCTAssertTrue(controller.shouldPresent(in: readyToInstall))
        XCTAssertTrue(controller.presentIfEligible(in: readyToInstall))
        XCTAssertTrue(defaults.bool(forKey: UsageAnalyticsPreference.promptShownKey))
        XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.promptDecisionKey))
        XCTAssertFalse(controller.presentIfEligible(in: readyToInstall))

        let reloaded = UsageAnalyticsPromptController(defaults: defaults)
        XCTAssertFalse(reloaded.presentIfEligible(in: readyToInstall))
    }

    func test更新安装中或详情弹窗时不弹不落盘且状态解除后补弹() throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let controller = UsageAnalyticsPromptController(defaults: defaults)
        XCTAssertFalse(controller.presentIfEligible(in: UsageAnalyticsPromptContext(
            isAnalyticsEnabled: false,
            isInstallingUpdate: true,
            isUpdateDetailsPresented: false
        )))
        XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.promptShownKey))
        XCTAssertFalse(controller.hasBeenPrompted)

        XCTAssertFalse(controller.presentIfEligible(in: UsageAnalyticsPromptContext(
            isAnalyticsEnabled: false,
            isInstallingUpdate: false,
            isUpdateDetailsPresented: true
        )))
        XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.promptShownKey))
        XCTAssertFalse(controller.hasBeenPrompted)

        // 安装或详情弹窗状态解除后补弹一次并落盘。
        let cleared = UsageAnalyticsPromptContext(isAnalyticsEnabled: false)
        XCTAssertTrue(controller.presentIfEligible(in: cleared))
        XCTAssertTrue(defaults.bool(forKey: UsageAnalyticsPreference.promptShownKey))
        XCTAssertTrue(controller.hasBeenPrompted)
        XCTAssertFalse(controller.presentIfEligible(in: cleared))
    }

    func testmarkPresented幂等且recordDecision无需预先展示且不会被markPresented覆盖() throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let controller = UsageAnalyticsPromptController(defaults: defaults)
        controller.markPresented()
        controller.markPresented()
        XCTAssertTrue(controller.hasBeenPrompted)
        XCTAssertNil(controller.decision)
        XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.promptDecisionKey))
        XCTAssertTrue(defaults.bool(forKey: UsageAnalyticsPreference.promptShownKey))

        let (secondSuite, secondDefaults) = try makeDefaults()
        defer { secondDefaults.removePersistentDomain(forName: secondSuite) }
        let direct = UsageAnalyticsPromptController(defaults: secondDefaults)
        direct.recordDecision(.accepted)
        XCTAssertTrue(direct.hasBeenPrompted)
        XCTAssertEqual(direct.decision, .accepted)
        XCTAssertTrue(secondDefaults.bool(forKey: UsageAnalyticsPreference.promptShownKey))
        XCTAssertEqual(
            secondDefaults.string(forKey: UsageAnalyticsPreference.promptDecisionKey),
            UsageAnalyticsPromptController.Decision.accepted.rawValue
        )

        // 已记录决策后再次 markPresented 不应清掉或覆盖用户选择。
        direct.markPresented()
        XCTAssertEqual(direct.decision, .accepted)
        XCTAssertEqual(
            secondDefaults.string(forKey: UsageAnalyticsPreference.promptDecisionKey),
            UsageAnalyticsPromptController.Decision.accepted.rawValue
        )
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
        XCTAssertFalse(controller.presentIfEligible(isAnalyticsEnabled: true))
        XCTAssertNil(defaults.object(forKey: UsageAnalyticsPreference.promptShownKey))
    }

    func test引导弹窗主次按钮在浅深外观与悬停态均满足WCAGAA对比度() {
        for isDark in [false, true] {
            let palette = UsageAnalyticsPromptAppearance.buttonPalette(dark: isDark)

            XCTAssertGreaterThanOrEqual(
                WCAGContrast.ratio(palette.primaryForeground, over: palette.primaryBackground),
                4.5,
                "深色=\(isDark) 主按钮常态对比度不足"
            )
            XCTAssertGreaterThanOrEqual(
                WCAGContrast.ratio(palette.primaryForeground, over: palette.primaryHoverBackground),
                4.5,
                "深色=\(isDark) 主按钮悬停对比度不足"
            )
            XCTAssertGreaterThanOrEqual(
                WCAGContrast.ratio(palette.secondaryForeground, over: palette.secondaryBackground),
                4.5,
                "深色=\(isDark) 次按钮常态对比度不足"
            )
            XCTAssertGreaterThanOrEqual(
                WCAGContrast.ratio(palette.secondaryForeground, over: palette.secondaryHoverBackground),
                4.5,
                "深色=\(isDark) 次按钮悬停对比度不足"
            )
        }
    }

    func test设置高亮token生命周期在过期关闭与切页时正确清理() {
        var state = AnalyticsHighlightState()
        XCTAssertFalse(state.isActive)
        XCTAssertNil(state.token)

        let first = UUID()
        state.activate(token: first)
        XCTAssertEqual(state.token, first)
        XCTAssertTrue(state.isActive)

        // 非当前 token 的过期回调不应清掉高亮。
        state.expire(UUID())
        XCTAssertEqual(state.token, first)

        state.expire(first)
        XCTAssertNil(state.token)
        XCTAssertFalse(state.isActive)

        // 新 token 顶替旧 token 后，旧 token 的延迟过期回调失效。
        let second = UUID()
        let third = UUID()
        state.activate(token: second)
        state.activate(token: third)
        state.expire(second)
        XCTAssertEqual(state.token, third)
        state.expire(third)
        XCTAssertNil(state.token)

        // 关闭窗口/离开帮助页整体清空。
        state.activate(token: UUID())
        state.clear()
        XCTAssertNil(state.token)
        XCTAssertFalse(state.isActive)
    }

    func test更新日志就绪状态与滚动重试策略() {
        XCTAssertFalse(AnalyticsHighlightScrollPolicy.isReleaseHistoryReady(.idle))
        XCTAssertFalse(AnalyticsHighlightScrollPolicy.isReleaseHistoryReady(.loading))
        XCTAssertTrue(AnalyticsHighlightScrollPolicy.isReleaseHistoryReady(.failed("网络失败")))
        XCTAssertTrue(AnalyticsHighlightScrollPolicy.isReleaseHistoryReady(.loaded([])))

        XCTAssertGreaterThan(AnalyticsHighlightScrollPolicy.maxReadinessPolls, 0)
        XCTAssertGreaterThan(AnalyticsHighlightScrollPolicy.maxProxyPolls, 0)
        XCTAssertGreaterThan(AnalyticsHighlightScrollPolicy.maxRescrolls, 0)
        XCTAssertGreaterThan(AnalyticsHighlightScrollPolicy.readinessPollIntervalMilliseconds, 0)

        XCTAssertTrue(AnalyticsHighlightScrollPolicy.shouldRescroll(
            isHighlighted: true,
            releaseHistoryState: .loaded([]),
            retryCount: 0
        ))
        XCTAssertTrue(AnalyticsHighlightScrollPolicy.shouldRescroll(
            isHighlighted: true,
            releaseHistoryState: .loaded([]),
            retryCount: AnalyticsHighlightScrollPolicy.maxRescrolls - 1
        ))
        XCTAssertFalse(AnalyticsHighlightScrollPolicy.shouldRescroll(
            isHighlighted: true,
            releaseHistoryState: .loaded([]),
            retryCount: AnalyticsHighlightScrollPolicy.maxRescrolls
        ))
        XCTAssertFalse(AnalyticsHighlightScrollPolicy.shouldRescroll(
            isHighlighted: true,
            releaseHistoryState: .loading,
            retryCount: 0
        ))
        XCTAssertFalse(AnalyticsHighlightScrollPolicy.shouldRescroll(
            isHighlighted: false,
            releaseHistoryState: .loaded([]),
            retryCount: 0
        ))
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
        let activationPolicy = try TestSourceReader.read([
            "RoutinUsage", "App", "SettingsWindowActivationPolicy.swift"
        ])
        let help = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "HelpUpdateView.swift"
        ])
        let docs = try TestSourceReader.read(["docs", "首次运行说明.md"])

        // 触发条件：未开启且未弹过；待重启更新不再阻断；展示即持久化；同意仅路由、不自动开启。
        XCTAssertTrue(popover.contains("presentAnalyticsPromptIfNeeded()"))
        XCTAssertTrue(popover.contains("controller.presentIfEligible(in: UsageAnalyticsPromptContext("))
        XCTAssertTrue(popover.contains("isAnalyticsEnabled: usageAnalyticsEnabled"))
        XCTAssertTrue(popover.contains("isUpdateReadyToInstall: updateStatus.readyToInstallUpdate != nil"))
        XCTAssertTrue(popover.contains("isInstallingUpdate: isInstallingUpdate"))
        XCTAssertTrue(popover.contains("isUpdateDetailsPresented: selectedUpdate != nil"))
        XCTAssertTrue(popover.contains("analyticsPromptController?.recordDecision(.accepted)"))
        XCTAssertTrue(popover.contains("analyticsPromptController?.recordDecision(.declined)"))
        XCTAssertTrue(popover.contains("openAnalyticsSettings()"))
        XCTAssertFalse(popover.contains("updateStatus.readyToInstallUpdate == nil"))
        XCTAssertFalse(popover.contains("onChange(of: updateStatus.readyToInstallUpdate)"))
        XCTAssertTrue(popover.contains("onChange(of: isInstallingUpdate)"))
        XCTAssertTrue(popover.contains("onChange(of: selectedUpdate != nil)"))
        XCTAssertFalse(popover.contains("setEnabled(true)"))
        XCTAssertTrue(popover.contains("showsAnalyticsPrompt"))
        XCTAssertTrue(popover.contains(".accessibilityHidden(showsAnalyticsPrompt)"))
        XCTAssertFalse(popover.contains("isAnalyticsOrDonationOverlayPresented"))

        XCTAssertTrue(controller.contains("UsageAnalyticsPreference.promptShownKey"))
        XCTAssertTrue(controller.contains("UsageAnalyticsPreference.promptDecisionKey"))
        XCTAssertTrue(controller.contains("func markPresented()"))
        XCTAssertTrue(controller.contains("func presentIfEligible(in context: UsageAnalyticsPromptContext)"))
        XCTAssertTrue(controller.contains("func shouldPresent(in context: UsageAnalyticsPromptContext)"))
        XCTAssertTrue(controller.contains("func recordDecision(_ decision: Decision)"))
        XCTAssertTrue(controller.contains("!context.isAnalyticsEnabled"))
        XCTAssertTrue(controller.contains("!hasBeenPrompted"))
        XCTAssertTrue(controller.contains("isUpdateReadyToInstall"))
        XCTAssertTrue(controller.contains("!context.isInstallingUpdate"))
        XCTAssertTrue(controller.contains("!context.isUpdateDetailsPresented"))
        XCTAssertTrue(reporter.contains("promptShownKey"))
        XCTAssertTrue(reporter.contains("promptDecisionKey"))
        XCTAssertTrue(environment.contains("UsageAnalyticsPromptController(defaults: defaults)"))

        // 文案与无障碍：清晰说明默认关闭与不上传个人数据，支持关闭、减少动态效果与模态隔离。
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
        XCTAssertTrue(popup.contains(".accessibilityAddTraits(.isModal)"))
        XCTAssertTrue(popup.contains("UsageAnalyticsPromptAppearance.buttonPalette"))
        XCTAssertTrue(popup.contains("buttonPalette.primaryForeground.color"))
        XCTAssertTrue(popup.contains("buttonPalette.primaryBackground.color"))
        XCTAssertTrue(popup.contains("buttonPalette.primaryHoverBackground.color"))
        XCTAssertTrue(popup.contains("buttonPalette.secondaryForeground.color"))
        XCTAssertTrue(popup.contains("buttonPalette.secondaryBackground.color"))
        XCTAssertTrue(popup.contains("buttonPalette.secondaryHoverBackground.color"))
        XCTAssertFalse(popup.contains("accent.opacity(isAcceptHovered"))
        XCTAssertFalse(popup.contains("usageAnalyticsReporter"))
        XCTAssertFalse(popup.contains("setEnabled"))

        // 路由与高亮：设置窗口切到帮助页，滚动并高亮匿名统计开关行；关闭/切页清理 token。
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
        XCTAssertTrue(settingsWindow.contains("AnalyticsHighlightState"))
        XCTAssertTrue(settingsWindow.contains("analyticsHighlight.activate(token: token)"))
        XCTAssertTrue(settingsWindow.contains("analyticsHighlight.expire(token)"))
        XCTAssertTrue(settingsWindow.contains("private func clearAnalyticsHighlight()"))
        XCTAssertTrue(settingsWindow.contains("analyticsHighlight.clear()"))
        XCTAssertTrue(settingsWindow.contains("clearAnalyticsHighlight()"))
        XCTAssertTrue(settingsWindow.contains("myTokenSettingsWindowWillClose"))
        XCTAssertTrue(settingsWindow.contains("section != .help"))
        XCTAssertTrue(activationPolicy.contains("myTokenSettingsWindowWillClose"))
        XCTAssertTrue(help.contains("analyticsHighlightToken"))
        XCTAssertTrue(help.contains("scrollTo(Self.analyticsRowAnchor"))
        XCTAssertTrue(help.contains("scrollToAnalyticsRow(animated:"))
        XCTAssertTrue(help.contains("isAnalyticsHighlighted"))
        XCTAssertTrue(help.contains("AnalyticsRowHighlight"))
        XCTAssertTrue(help.contains("在这里开启"))
        XCTAssertTrue(help.contains("accessibilityReduceMotion"))
        XCTAssertTrue(help.contains("paused: reduceMotion"))
        XCTAssertTrue(help.contains("AnalyticsHighlightScrollPolicy"))
        XCTAssertTrue(help.contains("isReleaseHistoryReady("))
        XCTAssertTrue(help.contains("onChange(of: environment.releaseHistoryState)"))
        XCTAssertTrue(help.contains("scheduleAnalyticsRescrollIfNeeded"))
        XCTAssertFalse(help.contains("milliseconds(160)"))

        XCTAssertTrue(docs.contains("愿意帮助改进 MyToken 吗？"))
        XCTAssertTrue(docs.contains("usageAnalyticsPromptShown"))
        XCTAssertTrue(docs.contains("usageAnalyticsPromptShown=true"))
        XCTAssertTrue(docs.contains("usageAnalyticsPromptDecision=declined"))
        XCTAssertTrue(docs.contains("`usageAnalyticsPromptDecision` 保持为空"))
        XCTAssertTrue(docs.contains("schemaVersion"))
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
