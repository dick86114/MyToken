import Foundation
import XCTest
@testable import RoutinUsage

final class AlertAcknowledgementTests: XCTestCase {
    // MARK: - 整窗静默

    func test确认后同窗口不再发送包括更高阈值回落再升与轻微漂移() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 10_000)

        let firstAlerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 85, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        XCTAssertEqual(firstAlerts.map(\.level), [.low])
        markDelivered(firstAlerts, evaluator: context.evaluator)

        context.evaluator.acknowledge(
            keyID: key.id,
            metricID: "fiveHour",
            windowEnd: windowEnd
        )
        let acknowledgement = try XCTUnwrap(
            context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour")
        )
        XCTAssertEqual(acknowledgement.windowEnd, windowEnd)
        XCTAssertEqual(acknowledgement.lastSeenWindowEnd, windowEnd)

        // 更高阈值 95% 不再发送
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: windowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
        // 百分比回落再升不发送
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 70, windowEnd: windowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: windowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
        // 窗口重置时间轻微漂移（+几秒/+60s/+300s）仍静默且不误清确认
        for drift in [5.0, 60.0, 300.0] {
            XCTAssertEqual(
                context.evaluator.evaluate(
                    key: key,
                    snapshot: snapshot(percent: 96, windowEnd: windowEnd.addingTimeInterval(drift)),
                    rules: thresholds(low: 80, high: 95)
                ),
                [],
                "漂移 \(drift)s 不应重新提醒"
            )
            let current = try XCTUnwrap(
                context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour")
            )
            XCTAssertEqual(
                current.lastSeenWindowEnd,
                windowEnd.addingTimeInterval(drift)
            )
        }
    }

    func test确认跨重启保持且在手动刷新时不清除() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 10_000)
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        markDelivered(alerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(keyID: key.id, metricID: "fiveHour", windowEnd: windowEnd)

        let restarted = AlertEvaluator(
            defaults: context.defaults,
            deliveryCoordinator: AlertDeliveryCoordinator()
        )
        XCTAssertNotNil(restarted.acknowledgement(for: key.id, metricID: "fiveHour"))
        // 手动刷新等价于再次评估：不清除确认、不重新提醒
        XCTAssertEqual(
            restarted.evaluate(
                key: key,
                snapshot: snapshot(percent: 99, windowEnd: windowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
        XCTAssertNotNil(restarted.acknowledgement(for: key.id, metricID: "fiveHour"))
    }

    func test新窗口自动失效确认并重新提醒() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let oldWindowEnd = Date(timeIntervalSince1970: 10_000)
        let newWindowEnd = Date(timeIntervalSince1970: 20_000)
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: oldWindowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        markDelivered(alerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(keyID: key.id, metricID: "fiveHour", windowEnd: oldWindowEnd)

        let newAlerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: newWindowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        XCTAssertEqual(newAlerts.map(\.level), [.high])
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour"))
    }

    func test新窗口低于阈值时也清除确认并记录水位() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let oldWindowEnd = Date(timeIntervalSince1970: 10_000)
        let newWindowEnd = Date(timeIntervalSince1970: 20_000)
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: oldWindowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        markDelivered(alerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(keyID: key.id, metricID: "fiveHour", windowEnd: oldWindowEnd)

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 70, windowEnd: newWindowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour"))
        // 迟到旧窗口不应补发
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: oldWindowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
        // 同一新窗口重新达到阈值可提醒
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: newWindowEnd),
                rules: thresholds(low: 80, high: 95)
            ).map(\.level),
            [.high]
        )
    }

    func test不同凭证与不同指标确认互不影响() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let firstKey = makeKey()
        let secondKey = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 10_000)
        let firstAlerts = context.evaluator.evaluate(
            key: firstKey,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        markDelivered(firstAlerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(
            keyID: firstKey.id,
            metricID: "fiveHour",
            windowEnd: windowEnd
        )

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: secondKey,
                snapshot: snapshot(percent: 96, windowEnd: windowEnd),
                rules: thresholds(low: 80, high: 95)
            ).map(\.level),
            [.high]
        )

        let weeklyAlerts = context.evaluator.evaluate(
            key: firstKey,
            snapshot: snapshot(
                percent: 96,
                windowEnd: Date(timeIntervalSince1970: 30_000),
                metricID: "weekly"
            ),
            rules: [.usedPercent(metricID: "weekly", isEnabled: true, low: 80, high: 95)]
        )
        XCTAssertEqual(weeklyAlerts.map(\.level), [.high])
    }

    func test恢复提醒清除确认且不立刻补发当前已命中阈值() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 10_000)
        let firstAlerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 80, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        XCTAssertEqual(firstAlerts.map(\.level), [.low])
        markDelivered(firstAlerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(keyID: key.id, metricID: "fiveHour", windowEnd: windowEnd)

        // 确认期间升到 96% 被静默，但仍标记 80/95 已处理
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: windowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
        let persisted = try persistedWindowKeys(from: context.defaults)
            .filter { $0.keyID == key.id && $0.metricID == "fiveHour" }
        XCTAssertEqual(Set(persisted.map(\.threshold)), [80, 95])

        context.evaluator.clearAcknowledgement(for: key.id, metricID: "fiveHour")
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour"))

        // 恢复后同一百分比不立刻补发
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: windowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
        // 新增更高阈值后按新阈值提醒
        let newThresholdAlerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 99, windowEnd: windowEnd),
            rules: thresholds(low: 98, high: 99)
        )
        XCTAssertEqual(newThresholdAlerts.map(\.level), [.high])
    }

    func test恢复提醒后新窗口仍按规则提醒() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 10_000)
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        markDelivered(alerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(keyID: key.id, metricID: "fiveHour", windowEnd: windowEnd)
        context.evaluator.clearAcknowledgement(for: key.id, metricID: "fiveHour")

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: Date(timeIntervalSince1970: 20_000)),
                rules: thresholds(low: 80, high: 95)
            ).map(\.level),
            [.high]
        )
    }

    func test清除凭证状态会同时清除确认() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let firstKey = makeKey()
        let secondKey = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 10_000)
        let firstAlerts = context.evaluator.evaluate(
            key: firstKey,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        markDelivered(firstAlerts, evaluator: context.evaluator)
        let secondAlerts = context.evaluator.evaluate(
            key: secondKey,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        markDelivered(secondAlerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(keyID: firstKey.id, metricID: "fiveHour", windowEnd: windowEnd)
        context.evaluator.acknowledge(keyID: secondKey.id, metricID: "fiveHour", windowEnd: windowEnd)

        context.evaluator.clearState(for: firstKey.id)

        XCTAssertNil(context.evaluator.acknowledgement(for: firstKey.id, metricID: "fiveHour"))
        XCTAssertNotNil(context.evaluator.acknowledgement(for: secondKey.id, metricID: "fiveHour"))
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: firstKey,
                snapshot: snapshot(percent: 96, windowEnd: windowEnd),
                rules: thresholds(low: 80, high: 95)
            ).map(\.level),
            [.high]
        )
    }

    // MARK: - 无窗口 / 健康 / 余额

    func test无窗口资源包确认在回落到阈值以下后清除并可再次提醒() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let tokenSnapshot = tokenPackSnapshot(percent: 96)
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: tokenSnapshot,
            rules: [.usedPercent(metricID: "token", isEnabled: true, low: 80, high: 95)]
        )
        XCTAssertEqual(alerts.map(\.level), [.high])
        markDelivered(alerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(keyID: key.id, metricID: "token", windowEnd: nil)

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: tokenPackSnapshot(percent: 96),
                rules: [.usedPercent(metricID: "token", isEnabled: true, low: 80, high: 95)]
            ),
            []
        )
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: tokenPackSnapshot(percent: 90),
                rules: [.usedPercent(metricID: "token", isEnabled: true, low: 80, high: 95)]
            ),
            []
        )
        XCTAssertNotNil(context.evaluator.acknowledgement(for: key.id, metricID: "token"))

        // 回落到最低阈值以下：恢复，清除确认
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: tokenPackSnapshot(percent: 70),
                rules: [.usedPercent(metricID: "token", isEnabled: true, low: 80, high: 95)]
            ),
            []
        )
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "token"))

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: tokenPackSnapshot(percent: 81),
                rules: [.usedPercent(metricID: "token", isEnabled: true, low: 80, high: 95)]
            ).map(\.level),
            [.low]
        )
    }

    func test健康状态确认后恢复正常清除并可再次提醒() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let rule = MetricAlertRule.unhealthyState(metricID: "status", isEnabled: true)
        let unhealthy = statusSnapshot(healthState: .warning)
        let alerts = context.evaluator.evaluate(key: key, snapshot: unhealthy, rules: [rule])
        XCTAssertEqual(alerts.map(\.level), [.high])
        markDelivered(alerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(keyID: key.id, metricID: "status", windowEnd: nil)

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: statusSnapshot(healthState: .critical),
                rules: [rule]
            ),
            []
        )
        XCTAssertNotNil(context.evaluator.acknowledgement(for: key.id, metricID: "status"))

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: statusSnapshot(healthState: .normal),
                rules: [rule]
            ),
            []
        )
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "status"))

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: statusSnapshot(healthState: .warning),
                rules: [rule]
            ).map(\.level),
            [.high]
        )
    }

    func test余额确认后回到阈值以上清除并可再次提醒() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let rule = MetricAlertRule.absoluteValue(
            metricID: "balance",
            isEnabled: true,
            threshold: 10,
            currencyCode: "CNY"
        )
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: balanceSnapshot(value: 5),
            rules: [rule]
        )
        XCTAssertEqual(alerts.map(\.level), [.low])
        markDelivered(alerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(keyID: key.id, metricID: "balance", windowEnd: nil)

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: balanceSnapshot(value: 3),
                rules: [rule]
            ),
            []
        )
        XCTAssertNotNil(context.evaluator.acknowledgement(for: key.id, metricID: "balance"))

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: balanceSnapshot(value: 12),
                rules: [rule]
            ),
            []
        )
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "balance"))

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: balanceSnapshot(value: 5),
                rules: [rule]
            ).map(\.level),
            [.low]
        )
    }

    func test余额确认不会因更低值或健康状态变化误清() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let rule = MetricAlertRule.absoluteValue(
            metricID: "balance",
            isEnabled: true,
            threshold: 10,
            currencyCode: "CNY"
        )
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: balanceSnapshot(value: 8),
            rules: [rule]
        )
        markDelivered(alerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(keyID: key.id, metricID: "balance", windowEnd: nil)

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: balanceSnapshot(value: 1, healthState: .critical),
                rules: [rule]
            ),
            []
        )
        XCTAssertNotNil(context.evaluator.acknowledgement(for: key.id, metricID: "balance"))
    }

    // MARK: - 存储与并发

    func test确认写入独立UserDefaults且损坏数据回退为空() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        context.evaluator.acknowledge(
            keyID: key.id,
            metricID: "fiveHour",
            windowEnd: Date(timeIntervalSince1970: 10_000)
        )
        let data = try XCTUnwrap(context.defaults.data(forKey: "usageAlertAcknowledgements"))
        let decoded = try JSONDecoder().decode([AlertAcknowledgement].self, from: data)
        XCTAssertEqual(decoded.count, 1)
        XCTAssertNil(context.defaults.data(forKey: "credentialUsagePreferences.v1"))

        context.defaults.set(Data("not-json".utf8), forKey: "usageAlertAcknowledgements")
        let restarted = AlertEvaluator(
            defaults: context.defaults,
            deliveryCoordinator: AlertDeliveryCoordinator()
        )
        XCTAssertNil(restarted.acknowledgement(for: key.id, metricID: "fiveHour"))
        XCTAssertEqual(
            restarted.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: Date(timeIntervalSince1970: 10_000)),
                rules: thresholds(low: 80, high: 95)
            ).map(\.level),
            [.high]
        )
    }

    func test确认写入按payload解析且非窗口类型不记窗口结束时间() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let payload = try XCTUnwrap(UsageAlertNotificationPayload(userInfo: [
            "credentialID": key.id.uuidString.lowercased(),
            "metricID": "status",
            "ruleID": "status:healthState",
            "threshold": 0,
            "windowIdentifier": "status",
            "windowEnd": 10_000.0,
            "alertType": MetricAlertValueSource.healthState.rawValue,
            "level": AlertLevel.high.rawValue
        ]))
        context.evaluator.acknowledge(notificationPayload: payload)
        let stored = try XCTUnwrap(context.evaluator.acknowledgement(for: key.id, metricID: "status"))
        XCTAssertNil(stored.windowEnd)
        XCTAssertNil(stored.lastSeenWindowEnd)

        let windowedPayload = try XCTUnwrap(UsageAlertNotificationPayload(userInfo: [
            "credentialID": key.id.uuidString.lowercased(),
            "metricID": "fiveHour",
            "ruleID": "fiveHour:usedPercent",
            "threshold": 95,
            "windowIdentifier": "10000.0",
            "windowEnd": 10_000.0,
            "alertType": MetricAlertValueSource.usedPercent.rawValue,
            "level": AlertLevel.high.rawValue
        ]))
        context.evaluator.acknowledge(notificationPayload: windowedPayload)
        let windowed = try XCTUnwrap(context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour"))
        XCTAssertEqual(windowed.windowEnd, Date(timeIntervalSince1970: 10_000))
        XCTAssertEqual(windowed.lastSeenWindowEnd, Date(timeIntervalSince1970: 10_000))
    }

    func test无效payload不会解析() {
        XCTAssertNil(UsageAlertNotificationPayload(userInfo: [:]))
        XCTAssertNil(UsageAlertNotificationPayload(userInfo: ["metricID": "fiveHour"]))
        XCTAssertNil(UsageAlertNotificationPayload(userInfo: [
            "credentialID": "not-a-uuid",
            "metricID": "fiveHour"
        ]))
        XCTAssertNil(UsageAlertNotificationPayload(userInfo: [
            "credentialID": UUID().uuidString,
            "metricID": ""
        ]))
    }

    func test多凭证多指标并发写入确认不互相覆盖() async throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let keys = (0..<6).map { index in
            KeyConfiguration(
                id: UUID(),
                name: "账号 \(index)",
                keySuffix: "abcd",
                sortOrder: index
            )
        }
        let coordinator = context.coordinator
        let defaults = context.defaults
        await withTaskGroup(of: Void.self) { group in
            for key in keys {
                for metricID in ["fiveHour", "weekly"] {
                    group.addTask {
                        let evaluator = AlertEvaluator(
                            defaults: defaults,
                            deliveryCoordinator: coordinator
                        )
                        evaluator.acknowledge(
                            keyID: key.id,
                            metricID: metricID,
                            windowEnd: Date(timeIntervalSince1970: 10_000)
                        )
                    }
                }
            }
        }
        let stored = AlertEvaluator(
            defaults: context.defaults,
            deliveryCoordinator: AlertDeliveryCoordinator()
        )
        for key in keys {
            XCTAssertEqual(
                stored.acknowledgements(for: key.id).map(\.metricID).sorted(),
                ["fiveHour", "weekly"]
            )
        }
    }

    // MARK: - 窗口漂移容差

    func test窗口漂移容差按窗口长度与默认上限计算() {
        func metric(windowStart: Date?, windowEnd: Date?) -> NormalizedUsageMetric {
            NormalizedUsageMetric(
                id: "fiveHour",
                label: "5 小时用量",
                used: 50,
                limit: 100,
                remaining: 50,
                unit: .token,
                windowStart: windowStart,
                windowEnd: windowEnd,
                presentation: .progress,
                semantic: .usedQuota
            )
        }
        let end = Date(timeIntervalSince1970: 100_000)
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(for: metric(windowStart: nil, windowEnd: end)),
            900
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(for: metric(windowStart: end.addingTimeInterval(-18_000), windowEnd: end)),
            900
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(for: metric(windowStart: end.addingTimeInterval(-604_800), windowEnd: end)),
            900
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(for: metric(windowStart: end.addingTimeInterval(-2_592_000), windowEnd: end)),
            900
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(for: metric(windowStart: end.addingTimeInterval(-60), windowEnd: end)),
            3,
            accuracy: 0.000_001
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(for: metric(windowStart: end.addingTimeInterval(-3_600), windowEnd: end)),
            180,
            accuracy: 0.000_001
        )
    }

    func test漂移容差边界正负() throws {
        let tolerance = AlertWindowEpisode.defaultDriftTolerance
        let reference = Date(timeIntervalSince1970: 100_000)
        XCTAssertTrue(AlertWindowEpisode.isSameEpisode(
            current: reference.addingTimeInterval(tolerance),
            reference: reference,
            tolerance: tolerance
        ))
        XCTAssertFalse(AlertWindowEpisode.isSameEpisode(
            current: reference.addingTimeInterval(tolerance + 1),
            reference: reference,
            tolerance: tolerance
        ))
        XCTAssertTrue(AlertWindowEpisode.isSameEpisode(
            current: reference.addingTimeInterval(-tolerance),
            reference: reference,
            tolerance: tolerance
        ))
        XCTAssertFalse(AlertWindowEpisode.isSameEpisode(
            current: reference.addingTimeInterval(-(tolerance + 1)),
            reference: reference,
            tolerance: tolerance
        ))
    }

    func test同一窗口轻微漂移不重发且真实新窗口仍提醒() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 100_000)
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        XCTAssertEqual(alerts.map(\.level), [.high])
        markDelivered(alerts, evaluator: context.evaluator)

        for drift in [3.0, 60.0, 300.0] {
            XCTAssertEqual(
                context.evaluator.evaluate(
                    key: key,
                    snapshot: snapshot(percent: 96, windowEnd: windowEnd.addingTimeInterval(drift)),
                    rules: thresholds(low: 80, high: 95)
                ),
                [],
                "漂移 \(drift)s 不应重发"
            )
        }

        // 真实新窗口（5 小时后）
        let nextWindow = windowEnd.addingTimeInterval(18_000)
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: nextWindow),
                rules: thresholds(low: 80, high: 95)
            ).map(\.level),
            [.high]
        )
    }

    func test漂移恰好等于容差归并超出容差视为新窗口() throws {
        let tolerance = AlertWindowEpisode.defaultDriftTolerance
        let windowEnd = Date(timeIntervalSince1970: 100_000)

        let inside = makeContext()
        defer { inside.cleanUp() }
        let insideKey = makeKey()
        let insideAlert = inside.evaluator.evaluate(
            key: insideKey,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        markDelivered(insideAlert, evaluator: inside.evaluator)
        XCTAssertEqual(
            inside.evaluator.evaluate(
                key: insideKey,
                snapshot: snapshot(percent: 96, windowEnd: windowEnd.addingTimeInterval(tolerance)),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )

        let outside = makeContext()
        defer { outside.cleanUp() }
        let outsideKey = makeKey()
        let outsideAlert = outside.evaluator.evaluate(
            key: outsideKey,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        markDelivered(outsideAlert, evaluator: outside.evaluator)
        XCTAssertEqual(
            outside.evaluator.evaluate(
                key: outsideKey,
                snapshot: snapshot(percent: 96, windowEnd: windowEnd.addingTimeInterval(tolerance + 1)),
                rules: thresholds(low: 80, high: 95)
            ).map(\.level),
            [.high]
        )
    }

    func test负向轻微漂移同样归并() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 100_000)
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd),
            rules: thresholds(low: 80, high: 95)
        )
        markDelivered(alerts, evaluator: context.evaluator)

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: windowEnd.addingTimeInterval(-60)),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
    }

    func test带窗口起点的短窗口不误并真实新窗口() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 100_000)
        let windowStart = windowEnd.addingTimeInterval(-60)
        let rules = thresholds(low: 80, high: 95)
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd, windowStart: windowStart),
            rules: rules
        )
        XCTAssertEqual(alerts.map(\.level), [.high])
        markDelivered(alerts, evaluator: context.evaluator)

        // 容差为 3s：+2s 归并
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(
                    percent: 96,
                    windowEnd: windowEnd.addingTimeInterval(2),
                    windowStart: windowStart
                ),
                rules: rules
            ),
            []
        )
        // 真实下一个 60s 窗口（+60s）必须提醒
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(
                    percent: 96,
                    windowEnd: windowEnd.addingTimeInterval(60),
                    windowStart: windowEnd
                ),
                rules: rules
            ).map(\.level),
            [.high]
        )
    }

    func test带窗口起点的漂移不会误清新窗口记录() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 1_000_000)
        let windowStart = windowEnd.addingTimeInterval(-18_000)
        let rules = thresholds(low: 80, high: 95)
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: windowEnd, windowStart: windowStart),
            rules: rules
        )
        markDelivered(alerts, evaluator: context.evaluator)

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(
                    percent: 96,
                    windowEnd: windowEnd.addingTimeInterval(300),
                    windowStart: windowStart
                ),
                rules: rules
            ),
            []
        )
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(
                    percent: 96,
                    windowEnd: windowEnd.addingTimeInterval(18_000 + 300),
                    windowStart: windowEnd.addingTimeInterval(300)
                ),
                rules: rules
            ).map(\.level),
            [.high]
        )
    }

    // MARK: - 确认合并与短窗口回归

    func test旧窗口通知确认不会覆盖新窗口确认() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let oldWindowEnd = Date(timeIntervalSince1970: 10_000)
        let newWindowEnd = Date(timeIntervalSince1970: 20_000)

        context.evaluator.acknowledge(notificationPayload: try acknowledgePayload(
            keyID: key.id,
            windowIdentifier: "20000.0",
            windowEnd: newWindowEnd,
            windowLength: 18_000
        ))
        context.evaluator.acknowledge(notificationPayload: try acknowledgePayload(
            keyID: key.id,
            windowIdentifier: "10000.0",
            windowEnd: oldWindowEnd,
            windowLength: 18_000,
            threshold: 80
        ))

        let stored = try XCTUnwrap(
            context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour")
        )
        XCTAssertEqual(stored.windowEnd, newWindowEnd)
        XCTAssertEqual(stored.windowIdentifier, "20000.0")
        XCTAssertEqual(stored.lastSeenWindowEnd, newWindowEnd)
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: newWindowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: oldWindowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
    }

    func test同窗口旧阈值通知不回退最大已见窗口且不删除确认() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 10_000)
        let driftedWindowEnd = Date(timeIntervalSince1970: 10_600)
        let rules = thresholds(low: 80, high: 95)

        let initialAlerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 85, windowEnd: windowEnd),
            rules: rules
        )
        XCTAssertEqual(initialAlerts.map(\.level), [.low])
        markDelivered(initialAlerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(notificationPayload: try acknowledgePayload(
            keyID: key.id,
            windowIdentifier: "10000.0",
            windowEnd: windowEnd,
            threshold: 80
        ))
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: driftedWindowEnd),
                rules: rules
            ),
            []
        )
        let beforeStaleClick = try XCTUnwrap(
            context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour")
        )
        XCTAssertEqual(beforeStaleClick.windowEnd, windowEnd)
        XCTAssertEqual(beforeStaleClick.lastSeenWindowEnd, driftedWindowEnd)

        // 旧阈值横幅仍携带原始 windowEnd：合并后不得回退 lastSeenWindowEnd 或删除确认。
        context.evaluator.acknowledge(notificationPayload: try acknowledgePayload(
            keyID: key.id,
            windowIdentifier: "10000.0",
            windowEnd: windowEnd,
            threshold: 80
        ))

        let stored = try XCTUnwrap(
            context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour")
        )
        XCTAssertEqual(stored.windowEnd, windowEnd)
        XCTAssertEqual(stored.windowIdentifier, "10000.0")
        XCTAssertEqual(stored.lastSeenWindowEnd, driftedWindowEnd)
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: driftedWindowEnd),
                rules: rules
            ),
            []
        )
        let newWindowAlerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: Date(timeIntervalSince1970: 20_000)),
            rules: rules
        )
        XCTAssertEqual(newWindowAlerts.map(\.level), [.high])
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour"))
    }

    func test乱序确认旧新新旧序列保持最新窗口静默且设置摘要正确() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let oldWindowEnd = Date(timeIntervalSince1970: 10_000)
        let newWindowEnd = Date(timeIntervalSince1970: 20_000)
        let oldPayload = try acknowledgePayload(
            keyID: key.id,
            windowIdentifier: "10000.0",
            windowEnd: oldWindowEnd,
            windowLength: 18_000
        )
        let newPayload = try acknowledgePayload(
            keyID: key.id,
            windowIdentifier: "20000.0",
            windowEnd: newWindowEnd,
            windowLength: 18_000
        )

        context.evaluator.acknowledge(notificationPayload: oldPayload)
        context.evaluator.acknowledge(notificationPayload: newPayload)
        context.evaluator.acknowledge(notificationPayload: oldPayload)

        let stored = try XCTUnwrap(
            context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour")
        )
        XCTAssertEqual(stored.windowEnd, newWindowEnd)
        XCTAssertEqual(stored.windowIdentifier, "20000.0")
        XCTAssertEqual(stored.lastSeenWindowEnd, newWindowEnd)
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: newWindowEnd),
                rules: thresholds(low: 80, high: 95)
            ),
            []
        )
        let rule = MetricAlertRule.usedPercent(
            metricID: "fiveHour",
            isEnabled: true,
            low: 80,
            high: 95
        )
        let timeZone = try XCTUnwrap(TimeZone(secondsFromGMT: 0))
        XCTAssertEqual(
            AlertAcknowledgementPresentation.summary(
                for: stored,
                rule: rule,
                timeZone: timeZone
            ),
            "本窗口已确认，至 05:33 前不再提醒"
        )
        let restarted = AlertEvaluator(
            defaults: context.defaults,
            deliveryCoordinator: AlertDeliveryCoordinator()
        )
        XCTAssertEqual(
            restarted.acknowledgement(for: key.id, metricID: "fiveHour")?.windowEnd,
            newWindowEnd
        )
    }

    func test确认合并容差按窗口长度与评估一致() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let start = Date(timeIntervalSince1970: 10_000)
        let firstPayload = try acknowledgePayload(
            keyID: key.id,
            metricID: "period-60",
            windowIdentifier: "10000.0",
            windowEnd: start,
            windowLength: 60
        )
        XCTAssertEqual(firstPayload.windowLength, 60)
        context.evaluator.acknowledge(notificationPayload: firstPayload)

        // 60s 窗口容差 3s：+2s 仍为同 episode，保留锚点并推进 lastSeen。
        context.evaluator.acknowledge(notificationPayload: try acknowledgePayload(
            keyID: key.id,
            metricID: "period-60",
            windowIdentifier: "10002.0",
            windowEnd: start.addingTimeInterval(2),
            windowLength: 60
        ))
        let drifted = try XCTUnwrap(
            context.evaluator.acknowledgement(for: key.id, metricID: "period-60")
        )
        XCTAssertEqual(drifted.windowIdentifier, "10000.0")
        XCTAssertEqual(drifted.windowEnd, start)
        XCTAssertEqual(drifted.lastSeenWindowEnd, start.addingTimeInterval(2))

        // 下一个真实 60s 窗口（+60s）必须替换而非按 900s 误并。
        context.evaluator.acknowledge(notificationPayload: try acknowledgePayload(
            keyID: key.id,
            metricID: "period-60",
            windowIdentifier: "10060.0",
            windowEnd: start.addingTimeInterval(60),
            windowLength: 60
        ))
        let next = try XCTUnwrap(
            context.evaluator.acknowledgement(for: key.id, metricID: "period-60")
        )
        XCTAssertEqual(next.windowIdentifier, "10060.0")
        XCTAssertEqual(next.windowEnd, start.addingTimeInterval(60))
        XCTAssertEqual(next.lastSeenWindowEnd, start.addingTimeInterval(60))
    }

    func test旧版通知确认无窗口长度时按指标id推断容差() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let start = Date(timeIntervalSince1970: 10_000)

        // 旧版本投递的通知不带 windowLength：period-60 仍按 60s（3s 容差）合并，
        // 下一个真实 60s 窗口必须替换，而不是按 900s 误并。
        context.evaluator.acknowledge(notificationPayload: try acknowledgePayload(
            keyID: key.id,
            metricID: "period-60",
            windowIdentifier: "10000.0",
            windowEnd: start
        ))
        context.evaluator.acknowledge(notificationPayload: try acknowledgePayload(
            keyID: key.id,
            metricID: "period-60",
            windowIdentifier: "10060.0",
            windowEnd: start.addingTimeInterval(60)
        ))

        let stored = try XCTUnwrap(
            context.evaluator.acknowledgement(for: key.id, metricID: "period-60")
        )
        XCTAssertEqual(stored.windowIdentifier, "10060.0")
        XCTAssertEqual(stored.windowEnd, start.addingTimeInterval(60))
        XCTAssertEqual(stored.lastSeenWindowEnd, start.addingTimeInterval(60))
        XCTAssertEqual(stored.windowLength, 60)
    }

    func test缺少windowStart的短窗口连续三轮均按新episode提醒且确认失效() {
        for length in [60.0, 600.0] {
            // 两种可推断时长的来源：metric id 的 `period-<秒>`，或 label 中的时长。
            let variants: [(metricID: String, label: String)] = [
                ("period-\(Int(length))", "用量"),
                ("short-window", "\(Int(length)) 秒用量")
            ]
            for variant in variants {
                let context = makeContext()
                let key = makeKey()
                let metricID = variant.metricID
                let label = variant.label
                let rules = [MetricAlertRule.usedPercent(
                    metricID: metricID,
                    isEnabled: true,
                    low: 80,
                    high: 95
                )]
                let driftInside: TimeInterval = length == 60 ? 2 : 20
                let description = "长度 \(length)s（\(metricID)/\(label)）"

                for index in 0..<3 {
                    let windowEnd = Date(
                        timeIntervalSince1970: 100_000 + Double(index) * length
                    )
                    let currentSnapshot = snapshot(
                        percent: 96,
                        windowEnd: windowEnd,
                        metricID: metricID,
                        metricLabel: label
                    )
                    let alerts = context.evaluator.evaluate(
                        key: key,
                        snapshot: currentSnapshot,
                        rules: rules
                    )
                    XCTAssertEqual(
                        alerts.map(\.level),
                        [.high],
                        "\(description) 第 \(index + 1) 个窗口应提醒"
                    )
                    if index > 0 {
                        XCTAssertNil(
                            context.evaluator.acknowledgement(for: key.id, metricID: metricID),
                            "\(description) 新窗口应使旧确认失效"
                        )
                    }
                    markDelivered(alerts, evaluator: context.evaluator)
                    context.evaluator.acknowledge(
                        keyID: key.id,
                        metricID: metricID,
                        windowIdentifier: String(windowEnd.timeIntervalSince1970),
                        windowEnd: windowEnd,
                        windowLength: length
                    )
                    XCTAssertNotNil(
                        context.evaluator.acknowledgement(for: key.id, metricID: metricID)
                    )
                    XCTAssertEqual(
                        context.evaluator.evaluate(
                            key: key,
                            snapshot: currentSnapshot,
                            rules: rules
                        ),
                        [],
                        "\(description) 已确认窗口应静默"
                    )
                    XCTAssertEqual(
                        context.evaluator.evaluate(
                            key: key,
                            snapshot: snapshot(
                                percent: 96,
                                windowEnd: windowEnd.addingTimeInterval(driftInside),
                                metricID: metricID,
                                metricLabel: label
                            ),
                            rules: rules
                        ),
                        [],
                        "\(description) 容差内漂移不应提醒"
                    )
                }
                context.cleanUp()
            }
        }
    }

    func test缺失windowStart时时长线索只识别完整单位() {
        let end = Date(timeIntervalSince1970: 100_000)
        func tolerance(id: String, label: String) -> TimeInterval {
            AlertWindowEpisode.driftTolerance(for: NormalizedUsageMetric(
                id: id,
                label: label,
                used: 50,
                limit: 100,
                remaining: 50,
                unit: .token,
                windowStart: nil,
                windowEnd: end,
                presentation: .progress,
                semantic: .usedQuota
            ))
        }

        // 数字后紧跟的英文不是单位：不误判（否则会把 5 小时窗口的容差压到 1s 而反复提醒）。
        XCTAssertEqual(tolerance(id: "sonnet", label: "Claude 3.5 Sonnet 用量"), 900)
        XCTAssertEqual(tolerance(id: "latency", label: "100ms 延迟"), 900)
        XCTAssertEqual(tolerance(id: "model", label: "GPT-4o 用量"), 900)
        XCTAssertEqual(tolerance(id: "weekly", label: "每周用量"), 900)
        // 完整英文单位、中文单位（含后续中文后缀）可识别。
        XCTAssertEqual(tolerance(id: "m", label: "30 mins 用量"), 90, accuracy: 0.000_001)
        XCTAssertEqual(tolerance(id: "h", label: "5h 用量"), 900)
        XCTAssertEqual(tolerance(id: "h", label: "5 hours"), 900)
        // 多个数字片段时取第一个能识别单位的片段。
        XCTAssertEqual(
            tolerance(id: "multi", label: "套餐 3 档 · 60 秒用量"),
            3,
            accuracy: 0.000_001
        )
        // metric id 优先于 label。
        XCTAssertEqual(tolerance(id: "period-600", label: "用量"), 30, accuracy: 0.000_001)

        XCTAssertEqual(AlertWindowEpisode.inferredWindowLength(metricID: "period-60"), 60)
        XCTAssertNil(AlertWindowEpisode.inferredWindowLength(metricID: "period-spent"))
        XCTAssertNil(AlertWindowEpisode.inferredWindowLength(metricID: "period-inf"))
        XCTAssertNil(AlertWindowEpisode.inferredWindowLength(metricID: "period-nan"))
        XCTAssertNil(AlertWindowEpisode.inferredWindowLength(metricID: "period--60"))
        XCTAssertNil(AlertWindowEpisode.inferredWindowLength(metricID: "period-0"))
        XCTAssertNil(AlertWindowEpisode.inferredWindowLength(metricID: "five-hour", label: nil))
    }

    func test漂移容差一秒下限与非法长度回退默认() {
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(forWindowLength: nil),
            AlertWindowEpisode.defaultDriftTolerance
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(forWindowLength: 0),
            AlertWindowEpisode.defaultDriftTolerance
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(forWindowLength: -60),
            AlertWindowEpisode.defaultDriftTolerance
        )
        XCTAssertEqual(AlertWindowEpisode.driftTolerance(forWindowLength: 1), 1)
        XCTAssertEqual(AlertWindowEpisode.driftTolerance(forWindowLength: 10), 1)
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(forWindowLength: 60),
            3,
            accuracy: 0.000_001
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(forWindowLength: 600),
            30,
            accuracy: 0.000_001
        )
        XCTAssertEqual(AlertWindowEpisode.driftTolerance(forWindowLength: 18_000), 900)

        let end = Date(timeIntervalSince1970: 100_000)
        func metric(id: String, label: String, start: Date?) -> NormalizedUsageMetric {
            NormalizedUsageMetric(
                id: id,
                label: label,
                used: 50,
                limit: 100,
                remaining: 50,
                unit: .token,
                windowStart: start,
                windowEnd: end,
                presentation: .progress,
                semantic: .usedQuota
            )
        }
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(
                for: metric(
                    id: "period-60",
                    label: "用量",
                    start: end.addingTimeInterval(-10)
                )
            ),
            1
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(
                for: metric(id: "period-60", label: "用量", start: nil)
            ),
            3,
            accuracy: 0.000_001
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(
                for: metric(id: "metric", label: "60 秒用量", start: nil)
            ),
            3,
            accuracy: 0.000_001
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(
                for: metric(id: "metric", label: "600 秒用量", start: nil)
            ),
            30,
            accuracy: 0.000_001
        )
        XCTAssertEqual(
            AlertWindowEpisode.driftTolerance(
                for: metric(id: "fiveHour", label: "5 小时用量", start: nil)
            ),
            900
        )
    }

    func test周期窗口水位随连续漂移累积推进不误并新窗口() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let baseWindowEnd = Date(timeIntervalSince1970: 10_000)
        let rules = thresholds(low: 80, high: 95)
        let initialAlerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: baseWindowEnd),
            rules: rules
        )
        XCTAssertEqual(initialAlerts.map(\.level), [.high])
        markDelivered(initialAlerts, evaluator: context.evaluator)

        for offset in [600.0, 1_200.0] {
            XCTAssertEqual(
                context.evaluator.evaluate(
                    key: key,
                    snapshot: snapshot(
                        percent: 96,
                        windowEnd: baseWindowEnd.addingTimeInterval(offset)
                    ),
                    rules: rules
                ),
                [],
                "累计漂移 +\(offset)s 仍应归并"
            )
        }
        let watermarkData = try XCTUnwrap(
            context.defaults.data(forKey: "usageAlertLatestPeriodicWindows")
        )
        let watermarks = try XCTUnwrap(
            JSONSerialization.jsonObject(with: watermarkData) as? [[String: Any]]
        )
        XCTAssertTrue(
            watermarks.contains { $0["windowIdentifier"] as? String == "11200.0" },
            "同 episode 水位应推进为最新原始 windowEnd"
        )
        let persistedKeys = try persistedWindowKeys(from: context.defaults)
            .filter { $0.keyID == key.id && $0.metricID == "fiveHour" }
        XCTAssertEqual(Set(persistedKeys.map(\.windowIdentifier)), ["10000.0"])

        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(
                    percent: 96,
                    windowEnd: Date(timeIntervalSince1970: 20_000)
                ),
                rules: rules
            ).map(\.level),
            [.high]
        )
    }

    func test剩余百分比新窗口清除确认并重新提醒() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let oldWindowEnd = Date(timeIntervalSince1970: 10_000)
        let newWindowEnd = Date(timeIntervalSince1970: 20_000)
        let rules = [MetricAlertRule.remainingPercent(
            metricID: "fiveHour",
            isEnabled: true,
            low: 20,
            high: 5
        )]
        let initialAlerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: oldWindowEnd),
            rules: rules
        )
        XCTAssertEqual(initialAlerts.map(\.level), [.high])
        markDelivered(initialAlerts, evaluator: context.evaluator)
        context.evaluator.acknowledge(notificationPayload: try acknowledgePayload(
            keyID: key.id,
            windowIdentifier: "10000.0",
            windowEnd: oldWindowEnd,
            windowLength: 18_000,
            valueSource: .remainingPercent
        ))
        XCTAssertNotNil(context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour"))
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot(percent: 96, windowEnd: oldWindowEnd),
                rules: rules
            ),
            []
        )
        let newAlerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: newWindowEnd),
            rules: rules
        )
        XCTAssertEqual(newAlerts.map(\.level), [.high])
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour"))
    }

    func test窗口类确认缺少窗口时间时评估会清理并重新提醒() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        context.evaluator.acknowledge(
            keyID: key.id,
            metricID: "fiveHour",
            windowIdentifier: "10000.0",
            windowEnd: nil
        )
        XCTAssertNotNil(context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour"))
        let alerts = context.evaluator.evaluate(
            key: key,
            snapshot: snapshot(percent: 96, windowEnd: Date(timeIntervalSince1970: 10_000)),
            rules: thresholds(low: 80, high: 95)
        )
        XCTAssertEqual(alerts.map(\.level), [.high])
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour"))
    }

    func test旧版确认JSON缺少窗口长度字段仍可读取() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let key = makeKey()
        let windowEnd = Date(timeIntervalSince1970: 10_000)
        let legacy = [
            LegacyAcknowledgementJSON(
                keyID: key.id,
                metricID: "fiveHour",
                windowIdentifier: "10000.0",
                windowEnd: windowEnd,
                lastSeenWindowEnd: windowEnd,
                acknowledgedAt: windowEnd
            )
        ]
        context.defaults.set(
            try JSONEncoder().encode(legacy),
            forKey: "usageAlertAcknowledgements"
        )
        let stored = try XCTUnwrap(
            context.evaluator.acknowledgement(for: key.id, metricID: "fiveHour")
        )
        XCTAssertNil(stored.windowLength)
        XCTAssertEqual(stored.windowEnd, windowEnd)
        XCTAssertEqual(stored.lastSeenWindowEnd, windowEnd)
    }

    // MARK: - Helpers

    private func makeContext() -> AckTestContext {
        let suiteName = "ai.routin.usage-monitor.ack-tests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defaults.removePersistentDomain(forName: suiteName)
        let coordinator = AlertDeliveryCoordinator()
        return AckTestContext(
            suiteName: suiteName,
            defaults: defaults,
            evaluator: AlertEvaluator(
                defaults: defaults,
                deliveryCoordinator: coordinator
            ),
            coordinator: coordinator
        )
    }

    private func makeKey() -> KeyConfiguration {
        KeyConfiguration(id: UUID(), name: "主账号", keySuffix: "abcd", sortOrder: 0)
    }

    private func thresholds(low: Double, high: Double) -> [MetricAlertRule] {
        [.usedPercent(
            metricID: "fiveHour",
            isEnabled: true,
            low: Decimal(low),
            high: Decimal(high)
        )]
    }

    private func acknowledgePayload(
        keyID: UUID,
        metricID: String = "fiveHour",
        windowIdentifier: String,
        windowEnd: Date?,
        windowLength: TimeInterval? = nil,
        threshold: Int = 95,
        valueSource: MetricAlertValueSource = .usedPercent
    ) throws -> UsageAlertNotificationPayload {
        var userInfo: [AnyHashable: Any] = [
            "credentialID": keyID.uuidString.lowercased(),
            "keyID": keyID.uuidString.lowercased(),
            "metricID": metricID,
            "ruleID": "\(metricID):\(valueSource.rawValue)",
            "threshold": threshold,
            "windowIdentifier": windowIdentifier,
            "alertType": valueSource.rawValue,
            "level": AlertLevel.high.rawValue
        ]
        if let windowEnd {
            userInfo["windowEnd"] = windowEnd.timeIntervalSince1970
        }
        if let windowLength {
            userInfo["windowLength"] = windowLength
        }
        return try XCTUnwrap(UsageAlertNotificationPayload(userInfo: userInfo))
    }

    private func snapshot(
        percent: Double,
        windowEnd: Date?,
        windowStart: Date? = nil,
        metricID: String = "fiveHour",
        metricLabel: String = "5 小时用量"
    ) -> UsageSnapshot {
        UsageSnapshot(
            planName: "Pro",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1),
            providerID: .glm,
            metrics: [NormalizedUsageMetric(
                id: metricID,
                label: metricLabel,
                used: Decimal(percent),
                limit: 100,
                remaining: Decimal(100 - percent),
                unit: .token,
                windowStart: windowStart,
                windowEnd: windowEnd,
                presentation: .progress,
                semantic: .usedQuota
            )]
        )
    }

    private func tokenPackSnapshot(percent: Double) -> UsageSnapshot {
        UsageSnapshot(
            planName: "资源包",
            kind: .tokenPack,
            fiveHour: nil,
            weekly: nil,
            token: UsageMetric(
                used: Decimal(percent),
                limit: 100,
                remaining: Decimal(100 - percent),
                percent: percent,
                unit: .token,
                windowEnd: nil
            ),
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1),
            providerID: .glm,
            metrics: [NormalizedUsageMetric(
                id: "token",
                label: "Token 用量",
                used: Decimal(percent),
                limit: 100,
                remaining: Decimal(100 - percent),
                unit: .token,
                presentation: .progress,
                semantic: .usedQuota
            )]
        )
    }

    private func statusSnapshot(healthState: UsageMetricHealthState) -> UsageSnapshot {
        UsageSnapshot(
            planName: "套餐",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1),
            providerID: .deepseek,
            metrics: [NormalizedUsageMetric(
                id: "status",
                label: "账户状态",
                unit: .boolean,
                presentation: .status,
                semantic: .status,
                healthState: healthState
            )]
        )
    }

    private func balanceSnapshot(
        value: Decimal,
        healthState: UsageMetricHealthState = .warning
    ) -> UsageSnapshot {
        UsageSnapshot(
            planName: "API 余额",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1),
            providerID: .deepseek,
            metrics: [NormalizedUsageMetric(
                id: "balance",
                label: "余额",
                value: value,
                unit: .currency,
                presentation: .balance,
                semantic: .balance,
                currencyCode: "CNY",
                healthState: healthState
            )]
        )
    }

    private func markDelivered(_ alerts: [UsageAlert], evaluator: AlertEvaluator) {
        for alert in alerts {
            XCTAssertTrue(evaluator.beginDelivery(of: alert))
            evaluator.finishDelivery(of: alert)
        }
    }

    private func persistedWindowKeys(from defaults: UserDefaults) throws -> Set<AlertWindowKey> {
        let data = try XCTUnwrap(defaults.data(forKey: "usageAlertTriggeredWindows"))
        return try JSONDecoder().decode(Set<AlertWindowKey>.self, from: data)
    }
}

private struct LegacyAcknowledgementJSON: Encodable {
    let keyID: UUID
    let metricID: String
    let windowIdentifier: String?
    let windowEnd: Date?
    let lastSeenWindowEnd: Date?
    let acknowledgedAt: Date
}

private struct AckTestContext {
    let suiteName: String
    let defaults: UserDefaults
    let evaluator: AlertEvaluator
    let coordinator: AlertDeliveryCoordinator

    func cleanUp() {
        defaults.removePersistentDomain(forName: suiteName)
    }
}
