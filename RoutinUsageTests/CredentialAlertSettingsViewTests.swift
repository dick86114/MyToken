import XCTest
@testable import RoutinUsage

@MainActor
final class CredentialAlertSettingsViewTests: XCTestCase {
    func test凭证提醒设置默认开启并只展示可预警指标() {
        let usedMetric = NormalizedUsageMetric(
            id: "weekly",
            label: "周用量",
            used: 40,
            limit: 100,
            remaining: 60,
            unit: .token,
            presentation: .progress,
            semantic: .usedQuota
        )
        let valueMetric = NormalizedUsageMetric(
            id: "requests",
            label: "请求次数",
            value: 20,
            unit: .request,
            presentation: .value,
            semantic: .value
        )
        let capabilities = [
            UsageMetricCapability(
                metricID: "weekly",
                label: "周用量",
                presentation: .progress,
                semantic: .usedQuota,
                isMenuBarSelectable: true,
                menuBarPriority: 0,
                defaultAlertEnabled: true,
                defaultAbsoluteAlertThreshold: nil
            ),
            UsageMetricCapability(
                metricID: "requests",
                label: "请求次数",
                presentation: .value,
                semantic: .value,
                isMenuBarSelectable: false,
                menuBarPriority: nil,
                defaultAlertEnabled: false,
                defaultAbsoluteAlertThreshold: nil
            )
        ]
        var saved: CredentialUsagePreferences?
        let model = CredentialAlertSettingsModel(
            credentialID: UUID(),
            preferences: .defaultValue,
            metrics: [usedMetric, valueMetric],
            capabilities: capabilities,
            save: { saved = $0 }
        )

        XCTAssertTrue(model.notificationsEnabled)
        XCTAssertEqual(model.rules.map(\.metricID), [usedMetric.id])
        XCTAssertNil(saved)

        var rule = try! XCTUnwrap(model.rules.first)
        rule.isEnabled = false
        model.updateRule(rule)

        XCTAssertFalse(model.preferences.alertRules.first?.isEnabled ?? true)
        XCTAssertFalse(saved?.alertRules.first?.isEnabled ?? true)
    }

    func test凭证提醒设置窗口右上角提供关闭按钮() throws {
        let source = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("Settings")
                .appendingPathComponent("CredentialAlertSettingsView.swift"),
            encoding: .utf8
        )

        XCTAssertTrue(source.contains("let onClose: () -> Void"))
        XCTAssertTrue(source.contains("SettingsModalTitle("))
        XCTAssertTrue(source.contains("SettingsCloseButton(action: onClose)"))
        XCTAssertTrue(source.contains("Spacer()"))
        XCTAssertTrue(source.contains("action: onClose"))
        XCTAssertFalse(source.contains("Button(\"关闭\")"))
        XCTAssertTrue(source.contains("LazyVGrid("))
        XCTAssertTrue(source.contains(".frame(width: 680)"))
        XCTAssertFalse(source.contains("Form {"))
        XCTAssertTrue(source.contains("ViewThatFits(in: .vertical)"))
        XCTAssertTrue(source.contains(".fixedSize(horizontal: false, vertical: true)"))
        XCTAssertTrue(source.contains("ScrollView(.vertical, showsIndicators: false)"))
    }

    func test提醒总开关关闭后隐藏规则并解释恢复方式() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialAlertSettingsView.swift"
        ])

        XCTAssertTrue(source.contains("if model.notificationsEnabled"))
        XCTAssertTrue(source.contains("提醒已关闭"))
        XCTAssertTrue(source.contains("暂无可提醒的指标"))
        XCTAssertTrue(source.contains("开启总开关后"))
        XCTAssertTrue(source.contains("Slider("))
        XCTAssertTrue(source.contains("percentSliderBinding"))
        XCTAssertFalse(source.contains("Stepper("))
    }

    func test确认存在时显示本窗口已确认到HHmm与恢复提醒并清除() throws {
        let metric = NormalizedUsageMetric(
            id: "fiveHour",
            label: "5 小时用量",
            used: 96,
            limit: 100,
            remaining: 4,
            unit: .token,
            windowEnd: Date(timeIntervalSince1970: 50_400),
            presentation: .progress,
            semantic: .usedQuota
        )
        let end = Date(timeIntervalSince1970: 50_400)
        let acknowledgement = AlertAcknowledgement(
            keyID: UUID(),
            metricID: "fiveHour",
            windowIdentifier: "50400.0",
            windowEnd: end,
            lastSeenWindowEnd: end
        )
        var clearedMetricIDs: [String] = []
        let model = CredentialAlertSettingsModel(
            credentialID: UUID(),
            preferences: CredentialUsagePreferences(
                alertRules: [.usedPercent(
                    metricID: "fiveHour",
                    isEnabled: true,
                    low: 80,
                    high: 95
                )]
            ),
            metrics: [metric],
            capabilities: [capability(for: metric, semantic: .usedQuota)],
            acknowledgements: [acknowledgement],
            timeZone: try XCTUnwrap(TimeZone(secondsFromGMT: 0)),
            clearAcknowledgement: { clearedMetricIDs.append($0) }
        )
        let rule = try XCTUnwrap(model.rules.first)

        XCTAssertEqual(model.acknowledgement(for: rule), acknowledgement)
        XCTAssertEqual(
            model.acknowledgementSummary(for: rule),
            "本窗口已确认，至 14:00 前不再提醒"
        )

        model.resumeAlerts(for: rule)

        XCTAssertEqual(clearedMetricIDs, ["fiveHour"])
        XCTAssertNil(model.acknowledgement(for: rule))
        XCTAssertNil(model.acknowledgementSummary(for: rule))
    }

    func test确认摘要取最新漂移后的窗口结束时间() throws {
        let metric = NormalizedUsageMetric(
            id: "fiveHour",
            label: "5 小时用量",
            used: 96,
            limit: 100,
            remaining: 4,
            unit: .token,
            windowEnd: Date(timeIntervalSince1970: 50_700),
            presentation: .progress,
            semantic: .usedQuota
        )
        let acknowledgement = AlertAcknowledgement(
            keyID: UUID(),
            metricID: "fiveHour",
            windowIdentifier: "50400.0",
            windowEnd: Date(timeIntervalSince1970: 50_400),
            lastSeenWindowEnd: Date(timeIntervalSince1970: 50_700)
        )
        let model = CredentialAlertSettingsModel(
            credentialID: UUID(),
            preferences: CredentialUsagePreferences(
                alertRules: [.usedPercent(
                    metricID: "fiveHour",
                    isEnabled: true,
                    low: 80,
                    high: 95
                )]
            ),
            metrics: [metric],
            capabilities: [capability(for: metric, semantic: .usedQuota)],
            acknowledgements: [acknowledgement],
            timeZone: try XCTUnwrap(TimeZone(secondsFromGMT: 0))
        )
        let rule = try XCTUnwrap(model.rules.first)

        XCTAssertEqual(
            model.acknowledgementSummary(for: rule),
            "本窗口已确认，至 14:05 前不再提醒"
        )
    }

    func test无确认时不显示确认摘要() throws {
        let metric = NormalizedUsageMetric(
            id: "fiveHour",
            label: "5 小时用量",
            used: 96,
            limit: 100,
            remaining: 4,
            unit: .token,
            windowEnd: Date(timeIntervalSince1970: 50_400),
            presentation: .progress,
            semantic: .usedQuota
        )
        let model = CredentialAlertSettingsModel(
            credentialID: UUID(),
            preferences: CredentialUsagePreferences(
                alertRules: [.usedPercent(
                    metricID: "fiveHour",
                    isEnabled: true,
                    low: 80,
                    high: 95
                )]
            ),
            metrics: [metric],
            capabilities: [capability(for: metric, semantic: .usedQuota)]
        )
        let rule = try XCTUnwrap(model.rules.first)

        XCTAssertNil(model.acknowledgement(for: rule))
        XCTAssertNil(model.acknowledgementSummary(for: rule))
    }

    func test无窗口类确认使用对应恢复措辞() throws {
        let statusMetric = NormalizedUsageMetric(
            id: "status",
            label: "账户状态",
            unit: .boolean,
            presentation: .status,
            semantic: .status,
            healthState: .warning
        )
        let balanceMetric = NormalizedUsageMetric(
            id: "balance",
            label: "余额",
            value: 5,
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "CNY"
        )
        let tokenMetric = NormalizedUsageMetric(
            id: "token",
            label: "Token 用量",
            used: 96,
            limit: 100,
            remaining: 4,
            unit: .token,
            presentation: .progress,
            semantic: .usedQuota
        )
        let remainingMetric = NormalizedUsageMetric(
            id: "remaining",
            label: "剩余额度",
            used: 95,
            limit: 100,
            remaining: 5,
            unit: .token,
            presentation: .progress,
            semantic: .remainingQuota
        )
        let credentialID = UUID()
        let healthRule = MetricAlertRule.unhealthyState(metricID: "status", isEnabled: true)
        let balanceRule = MetricAlertRule.absoluteValue(
            metricID: "balance",
            isEnabled: true,
            threshold: 10,
            currencyCode: "CNY"
        )
        let tokenRule = MetricAlertRule.usedPercent(metricID: "token", isEnabled: true, low: 80, high: 95)
        let remainingRule = MetricAlertRule.remainingPercent(
            metricID: "remaining",
            isEnabled: true,
            low: 20,
            high: 5
        )
        let model = CredentialAlertSettingsModel(
            credentialID: credentialID,
            preferences: CredentialUsagePreferences(
                alertRules: [healthRule, balanceRule, tokenRule, remainingRule]
            ),
            metrics: [statusMetric, balanceMetric, tokenMetric, remainingMetric],
            capabilities: [
                capability(for: statusMetric, semantic: .status),
                capability(for: balanceMetric, semantic: .balance),
                capability(for: tokenMetric, semantic: .usedQuota),
                capability(for: remainingMetric, semantic: .remainingQuota)
            ],
            acknowledgements: [
                AlertAcknowledgement(keyID: credentialID, metricID: "status", windowEnd: nil),
                AlertAcknowledgement(keyID: credentialID, metricID: "balance", windowEnd: nil),
                AlertAcknowledgement(keyID: credentialID, metricID: "token", windowEnd: nil),
                AlertAcknowledgement(keyID: credentialID, metricID: "remaining", windowEnd: nil)
            ]
        )

        XCTAssertEqual(
            model.acknowledgementSummary(for: healthRule),
            "已确认，状态恢复正常前不再提醒"
        )
        XCTAssertEqual(
            model.acknowledgementSummary(for: balanceRule),
            "已确认，余额回到预警值以上前不再提醒"
        )
        XCTAssertEqual(
            model.acknowledgementSummary(for: tokenRule),
            "已确认，回落到阈值以下前不再提醒"
        )
        XCTAssertEqual(
            model.acknowledgementSummary(for: remainingRule),
            "已确认，回到阈值以上前不再提醒"
        )
    }

    func test规则卡片配置由builder生成摘要并接通恢复提醒回调() throws {
        let metric = NormalizedUsageMetric(
            id: "fiveHour",
            label: "5 小时用量",
            used: 96,
            limit: 100,
            remaining: 4,
            unit: .token,
            windowEnd: Date(timeIntervalSince1970: 50_400),
            presentation: .progress,
            semantic: .usedQuota
        )
        let acknowledgement = AlertAcknowledgement(
            keyID: UUID(),
            metricID: "fiveHour",
            windowIdentifier: "50400.0",
            windowEnd: Date(timeIntervalSince1970: 50_400),
            lastSeenWindowEnd: Date(timeIntervalSince1970: 50_400)
        )
        var clearedMetricIDs: [String] = []
        let model = CredentialAlertSettingsModel(
            credentialID: acknowledgement.keyID,
            preferences: CredentialUsagePreferences(
                alertRules: [.usedPercent(
                    metricID: "fiveHour",
                    isEnabled: true,
                    low: 80,
                    high: 95
                )]
            ),
            metrics: [metric],
            capabilities: [capability(for: metric, semantic: .usedQuota)],
            acknowledgements: [acknowledgement],
            timeZone: try XCTUnwrap(TimeZone(secondsFromGMT: 0)),
            clearAcknowledgement: { clearedMetricIDs.append($0) }
        )
        let rule = try XCTUnwrap(model.rules.first)
        let configuration = AlertRuleEditorConfigurationBuilder.make(
            rule: rule,
            model: model
        )

        XCTAssertEqual(configuration.rule.id, rule.id)
        XCTAssertEqual(configuration.metric?.id, "fiveHour")
        XCTAssertEqual(
            configuration.acknowledgementSummary,
            "本窗口已确认，至 14:00 前不再提醒"
        )

        var disabledRule = rule
        disabledRule.isEnabled = false
        model.updateRule(disabledRule)
        let disabledConfiguration = AlertRuleEditorConfigurationBuilder.make(
            rule: disabledRule,
            model: model
        )
        XCTAssertEqual(
            disabledConfiguration.acknowledgementSummary,
            "本窗口已确认，至 14:00 前不再提醒",
            "禁用规则时仍保留已确认摘要与恢复提醒入口"
        )

        disabledConfiguration.onResumeAlerts()

        XCTAssertEqual(clearedMetricIDs, ["fiveHour"])
        let resumedConfiguration = AlertRuleEditorConfigurationBuilder.make(
            rule: disabledRule,
            model: model
        )
        XCTAssertNil(resumedConfiguration.acknowledgementSummary)
    }

    func test提醒设置弹窗提供确认显示与恢复提醒入口() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialAlertSettingsView.swift"
        ])

        XCTAssertTrue(source.contains("本窗口已确认，至"))
        XCTAssertTrue(source.contains("恢复提醒"))
        XCTAssertTrue(source.contains("acknowledgementSummary"))
        XCTAssertTrue(source.contains("onResumeAlerts"))
        XCTAssertTrue(source.contains("if let acknowledgementSummary"))
        XCTAssertTrue(source.contains("SettingsPressFeedbackButtonStyle"))
        // 视图接线：规则卡片必须把 builder 生成的摘要与恢复回调原样传入编辑器。
        XCTAssertTrue(source.contains("acknowledgementSummary: configuration.acknowledgementSummary"))
        XCTAssertTrue(source.contains("onResumeAlerts: configuration.onResumeAlerts"))
        XCTAssertTrue(source.contains("metric: configuration.metric"))
    }

    private func capability(
        for metric: NormalizedUsageMetric,
        semantic: NormalizedUsageMetricSemantic
    ) -> UsageMetricCapability {
        UsageMetricCapability(
            metricID: metric.id,
            label: metric.label,
            presentation: metric.presentation,
            semantic: semantic,
            isMenuBarSelectable: false,
            menuBarPriority: nil,
            defaultAlertEnabled: false,
            defaultAbsoluteAlertThreshold: nil
        )
    }
}
