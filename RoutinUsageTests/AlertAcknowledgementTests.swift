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

    private func snapshot(
        percent: Double,
        windowEnd: Date?,
        windowStart: Date? = nil,
        metricID: String = "fiveHour"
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
                label: "5 小时用量",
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

private struct AckTestContext {
    let suiteName: String
    let defaults: UserDefaults
    let evaluator: AlertEvaluator
    let coordinator: AlertDeliveryCoordinator

    func cleanUp() {
        defaults.removePersistentDomain(forName: suiteName)
    }
}
