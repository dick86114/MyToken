import Foundation
import XCTest
@testable import RoutinUsage

final class AlertCopyTests: XCTestCase {
    private let fixedWindowEnd = Date(timeIntervalSince1970: 50_400)
    private let fixedTimeZone = TimeZone(secondsFromGMT: 0)!

    func test通知标题使用MyToken而非旧产品名() throws {
        let alert = try makeAlert(label: "5 小时用量", valueSource: .usedPercent, percent: 100)

        XCTAssertEqual(alert.notificationTitle, "MyToken 用量预警")
    }

    func test所有供应商用量标签不出现用量重复() throws {
        let cases: [(label: String, expected: String)] = [
            ("5 小时用量", "主账号 · 5 小时用量已达 100%，窗口将在 14:00 重置"),
            ("每周用量", "主账号 · 每周用量已达 100%，窗口将在 14:00 重置"),
            ("近 5 小时用量", "主账号 · 近 5 小时用量已达 100%，窗口将在 14:00 重置"),
            ("近一周用量", "主账号 · 近一周用量已达 100%，窗口将在 14:00 重置"),
            ("近一月用量", "主账号 · 近一月用量已达 100%，窗口将在 14:00 重置"),
            ("3 小时用量", "主账号 · 3 小时用量已达 100%，窗口将在 14:00 重置"),
            ("2 天用量", "主账号 · 2 天用量已达 100%，窗口将在 14:00 重置"),
            ("600 秒用量", "主账号 · 600 秒用量已达 100%，窗口将在 14:00 重置"),
            ("MCP 调用量", "主账号 · MCP 调用量已达 100%，窗口将在 14:00 重置"),
            ("模型调用量", "主账号 · 模型调用量已达 100%，窗口将在 14:00 重置"),
            ("套餐总量", "主账号 · 套餐总量已达 100%，窗口将在 14:00 重置"),
            ("本月额度", "主账号 · 本月额度已达 100%，窗口将在 14:00 重置")
        ]

        for entry in cases {
            let alert = try makeAlert(label: entry.label, valueSource: .usedPercent, percent: 100)
            let body = alert.notificationBody(timeZone: fixedTimeZone)
            XCTAssertEqual(body, entry.expected, "标签：\(entry.label)")
            XCTAssertFalse(body.contains("用量用量"), "标签：\(entry.label) -> \(body)")
            XCTAssertFalse(body.contains("量用量"), "标签：\(entry.label) -> \(body)")
            XCTAssertFalse(body.contains("额度用量"), "标签：\(entry.label) -> \(body)")
        }
    }

    func test周与Token及短标签映射不回归() throws {
        let cases: [(label: String, expected: String)] = [
            ("5 小时", "主账号 · 5 小时用量已达 100%，窗口将在 14:00 重置"),
            ("周", "主账号 · 周用量已达 100%，窗口将在 14:00 重置"),
            ("Token", "主账号 · Token 用量已达 100%，窗口将在 14:00 重置"),
            ("月", "主账号 · 月用量已达 100%，窗口将在 14:00 重置")
        ]

        for entry in cases {
            let alert = try makeAlert(label: entry.label, valueSource: .usedPercent, percent: 100)
            XCTAssertEqual(
                alert.notificationBody(timeZone: fixedTimeZone),
                entry.expected,
                "标签：\(entry.label)"
            )
        }
    }

    func test健康状态标签不出现状态重复且不显示无意义百分比() throws {
        let cases: [(label: String, expected: String)] = [
            ("账户状态", "主账号 · 账户状态异常"),
            ("订阅状态", "主账号 · 订阅状态异常"),
            ("凭证", "主账号 · 凭证状态异常"),
            (" 账户状态 ", "主账号 · 账户状态异常")
        ]

        for entry in cases {
            let alert = try makeAlert(label: entry.label, valueSource: .healthState)
            let body = alert.notificationBody(timeZone: fixedTimeZone)
            XCTAssertEqual(body, entry.expected, "标签：\(entry.label)")
            XCTAssertFalse(body.contains("状态状态"), "标签：\(entry.label) -> \(body)")
            XCTAssertFalse(body.contains("0%"), "标签：\(entry.label) -> \(body)")
        }
    }

    func test剩余百分比文案不重复且带窗口重置时间() throws {
        let cases: [(label: String, percent: Double, expected: String)] = [
            ("剩余额度", 5, "主账号 · 剩余额度仅剩 5%，窗口将在 14:00 重置"),
            ("本期用量", 20, "主账号 · 本期用量仅剩 20%，窗口将在 14:00 重置"),
            ("周", 5, "主账号 · 周用量仅剩 5%，窗口将在 14:00 重置"),
            ("Token", 5, "主账号 · Token 用量仅剩 5%，窗口将在 14:00 重置"),
            ("月度剩余", 15, "主账号 · 月度剩余仅剩 15%，窗口将在 14:00 重置"),
            ("调用量", 15, "主账号 · 调用量仅剩 15%，窗口将在 14:00 重置"),
            ("剩余", 15, "主账号 · 剩余仅剩 15%，窗口将在 14:00 重置"),
            ("月", 15, "主账号 · 月剩余低于 15%，窗口将在 14:00 重置")
        ]

        for entry in cases {
            let alert = try makeAlert(
                label: entry.label,
                valueSource: .remainingPercent,
                remainingPercent: entry.percent
            )
            let body = alert.notificationBody(timeZone: fixedTimeZone)
            XCTAssertEqual(body, entry.expected, "标签：\(entry.label)")
            XCTAssertFalse(body.contains("剩余额度剩余"), "标签：\(entry.label) -> \(body)")
            XCTAssertFalse(body.contains("周用量剩余"), "标签：\(entry.label) -> \(body)")
            XCTAssertFalse(body.contains("用量剩余"), "标签：\(entry.label) -> \(body)")
        }
    }

    func test余额文案保持原有格式且不包含百分比() throws {
        let alert = try makeAlert(label: "余额", valueSource: .absoluteValue, balance: 5)

        XCTAssertEqual(
            alert.notificationBody(timeZone: fixedTimeZone),
            "主账号 · 余额低于预警值，当前 ¥5.00"
        )
        XCTAssertFalse(alert.notificationBody(timeZone: fixedTimeZone).contains("0%"))
    }

    func test百分比显示保持整数与一位小数且异常值显示破折号() throws {
        let integer = try makeAlert(label: "每周用量", valueSource: .usedPercent, percent: 100)
        XCTAssertTrue(integer.notificationBody(timeZone: fixedTimeZone).contains(" 100%"))

        let fractional = try makeAlert(label: "每周用量", valueSource: .usedPercent, percent: 95.5)
        XCTAssertTrue(fractional.notificationBody(timeZone: fixedTimeZone).contains(" 95.5%"))

        let abnormal = try makeAlert(
            label: "剩余额度",
            valueSource: .remainingPercent,
            remainingPercent: -5
        )
        XCTAssertEqual(
            abnormal.notificationBody(timeZone: fixedTimeZone),
            "主账号 · 剩余额度仅剩 —%，窗口将在 14:00 重置"
        )
    }

    func test空白标签会被裁剪不产生重复用量或双空格() throws {
        let trailing = try makeAlert(label: "5 小时用量 ", valueSource: .usedPercent, percent: 100)
        XCTAssertEqual(
            trailing.notificationBody(timeZone: fixedTimeZone),
            "主账号 · 5 小时用量已达 100%，窗口将在 14:00 重置"
        )

        let blankUsed = try makeAlert(label: "   ", valueSource: .usedPercent, percent: 100)
        XCTAssertEqual(
            blankUsed.notificationBody(timeZone: fixedTimeZone),
            "主账号 · 用量已达 100%，窗口将在 14:00 重置"
        )

        let blankRemaining = try makeAlert(
            label: " ",
            valueSource: .remainingPercent,
            remainingPercent: 5
        )
        XCTAssertEqual(
            blankRemaining.notificationBody(timeZone: fixedTimeZone),
            "主账号 · 剩余低于 5%，窗口将在 14:00 重置"
        )

        for body in [
            trailing.notificationBody(timeZone: fixedTimeZone),
            blankUsed.notificationBody(timeZone: fixedTimeZone),
            blankRemaining.notificationBody(timeZone: fixedTimeZone)
        ] {
            XCTAssertFalse(body.contains("用量 用量"))
            XCTAssertFalse(body.contains("  "))
        }
    }

    func test通知正文不包含凭证名称外的密钥尾号() throws {
        let key = KeyConfiguration(
            id: UUID(),
            name: "主账号",
            keySuffix: "secret-suffix-9F2A",
            sortOrder: 0
        )
        let alert = try makeAlert(label: "5 小时用量", valueSource: .usedPercent, percent: 100, key: key)

        XCTAssertFalse(alert.notificationBody(timeZone: fixedTimeZone).contains(key.keySuffix))
    }

    // MARK: - Helpers

    private func makeAlert(
        label: String,
        valueSource: MetricAlertValueSource,
        percent: Double = 100,
        remainingPercent: Double? = nil,
        balance: Decimal? = nil,
        includeWindow: Bool = true,
        key: KeyConfiguration? = nil
    ) throws -> UsageAlert {
        let suiteName = "alert-copy-tests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }
        let evaluator = AlertEvaluator(defaults: defaults)
        let configuration = key ?? KeyConfiguration(
            id: UUID(),
            name: "主账号",
            keySuffix: "abcd",
            sortOrder: 0,
            providerID: .glm,
            credentialKind: .apiKey
        )
        let window: Date? = (valueSource == .usedPercent || valueSource == .remainingPercent) && includeWindow
            ? fixedWindowEnd
            : nil
        let metric: NormalizedUsageMetric
        let rule: MetricAlertRule

        switch valueSource {
        case .usedPercent:
            metric = NormalizedUsageMetric(
                id: "metric",
                label: label,
                used: percent.isFinite ? Decimal(percent) : nil,
                limit: 100,
                remaining: percent.isFinite ? Decimal(100 - percent) : nil,
                unit: .token,
                windowEnd: window,
                presentation: .progress,
                semantic: .usedQuota
            )
            rule = .usedPercent(metricID: "metric", isEnabled: true, low: 80, high: 95)
        case .remainingPercent:
            let remaining = remainingPercent ?? 5
            metric = NormalizedUsageMetric(
                id: "metric",
                label: label,
                used: Decimal(100 - remaining),
                limit: 100,
                remaining: Decimal(remaining),
                unit: .token,
                windowEnd: window,
                presentation: .progress,
                semantic: .remainingQuota
            )
            rule = .remainingPercent(metricID: "metric", isEnabled: true, low: 20, high: 5)
        case .absoluteValue:
            metric = NormalizedUsageMetric(
                id: "metric",
                label: label,
                value: balance ?? 5,
                unit: .currency,
                presentation: .balance,
                semantic: .balance,
                currencyCode: "CNY",
                healthState: .warning
            )
            rule = .absoluteValue(metricID: "metric", isEnabled: true, threshold: 10, currencyCode: "CNY")
        case .healthState:
            metric = NormalizedUsageMetric(
                id: "metric",
                label: label,
                unit: .text,
                presentation: .status,
                semantic: .status,
                healthState: .warning
            )
            rule = .unhealthyState(metricID: "metric", isEnabled: true)
        }

        let snapshot = UsageSnapshot(
            planName: "套餐",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 50_000),
            providerID: .glm,
            metrics: [metric]
        )
        let alert = evaluator.evaluate(key: configuration, snapshot: snapshot, rules: [rule]).first
        return try XCTUnwrap(alert)
    }
}
