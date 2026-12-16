import XCTest
@testable import RoutinUsage

final class StepFunPresentationTests: XCTestCase {
    func test按量简洁卡取余额指标() {
        let spec = UsageCardDensityPolicy.compactSpec(providerID: .stepfun, metadata: ["usageKind": "api"])
        XCTAssertEqual(spec.metricIDs, ["balance"])

        let metrics = [
            NormalizedUsageMetric(id: "balance", label: "余额", value: 128, unit: .currency, presentation: .balance, semantic: .balance, currencyCode: "CNY"),
            NormalizedUsageMetric(id: "toppedUpBalance", label: "充值余额", value: 100, unit: .currency, presentation: .value, semantic: .value, currencyCode: "CNY"),
            NormalizedUsageMetric(id: "grantedBalance", label: "赠金余额", value: 28, unit: .currency, presentation: .value, semantic: .value, currencyCode: "CNY"),
            NormalizedUsageMetric(id: "availability", label: "账户状态", value: 1, unit: .boolean, presentation: .status, semantic: .status)
        ]
        let ordered = UsageCardDensityPolicy.orderedMetrics(
            providerID: .stepfun,
            metadata: ["usageKind": "api"],
            metrics: metrics
        )
        // 与 MiniMax api 简洁卡同形态：只取主余额，充值 / 赠金交给构成明细。
        XCTAssertEqual(ordered.map(\.id), ["balance"])
        XCTAssertEqual(CompactUsageCardPresentation.arrangement(for: ordered), .balance)

        let composition = BalanceCompositionPolicy.fullCardComposition(
            balance: metrics[0],
            in: metrics,
            isMultiCurrency: false
        )
        XCTAssertEqual(composition.toppedUp?.id, "toppedUpBalance")
        XCTAssertEqual(composition.toppedUpLabel, "充值")
        XCTAssertEqual(composition.granted?.id, "grantedBalance")
        XCTAssertEqual(composition.grantedLabel, "赠金")
        XCTAssertEqual(
            BalanceCompositionPolicy.compactMetrics(in: metrics).map(BalanceCompositionPolicy.compactEntry(for:)).map(\.compactLabel),
            ["充值", "赠金"]
        )
    }

    func testPlan简洁卡取本月额度并显示重置时间() {
        let spec = UsageCardDensityPolicy.compactSpec(providerID: .stepfun, metadata: ["usageKind": "plan"])
        XCTAssertEqual(spec.metricIDs, ["plan-total", "bonus-bonus"])
        XCTAssertTrue(spec.showsResetTime)

        let bonus = NormalizedUsageMetric(id: "bonus-bonus", label: "加油包额度", used: 5, limit: 10, remaining: 5, unit: .token, windowEnd: Date(timeIntervalSince1970: 1_000), presentation: .progress, semantic: .usedQuota)
        let total = NormalizedUsageMetric(id: "plan-total", label: "本月额度", used: 38, limit: 100, remaining: 62, unit: .token, windowEnd: Date(timeIntervalSince1970: 2_000), presentation: .progress, semantic: .usedQuota)
        let status = NormalizedUsageMetric(id: "plan-status", label: "订阅状态", value: 1, unit: .boolean, presentation: .status, semantic: .status)

        // Go 按到期时间排序，加油包先到期时排在 plan-total 前面；简洁卡仍以 plan-total 为主仪表。
        let withBonus = UsageCardDensityPolicy.orderedMetrics(
            providerID: .stepfun,
            metadata: ["usageKind": "plan"],
            metrics: [bonus, total, status]
        )
        XCTAssertEqual(withBonus.map(\.id), ["plan-total", "bonus-bonus"])
        // 与 MiniMax plan 简洁卡同形态（竖排仪表），不退回数值格。
        XCTAssertEqual(CompactUsageCardPresentation.arrangement(for: withBonus), .verticalGauges)

        // 无加油包时只剩主额度单仪表。
        let withoutBonus = UsageCardDensityPolicy.orderedMetrics(
            providerID: .stepfun,
            metadata: ["usageKind": "plan"],
            metrics: [total, status]
        )
        XCTAssertEqual(withoutBonus.map(\.id), ["plan-total"])
        XCTAssertEqual(CompactUsageCardPresentation.arrangement(for: withoutBonus), .horizontalGauges)
    }

    func test小组件排名优先主额度再加油包() {
        let metrics = [
            WidgetSnapshotMetric(id: "plan-status", label: "订阅状态", value: 1, unit: .boolean, presentation: .status, semantic: .status, healthState: .normal),
            WidgetSnapshotMetric(id: "bonus-bonus", label: "加油包额度", used: 5, limit: 10, remaining: 5, unit: .token, presentation: .progress, semantic: .usedQuota, healthState: .normal),
            WidgetSnapshotMetric(id: "plan-total", label: "本月额度", used: 38, limit: 100, remaining: 62, unit: .token, presentation: .progress, semantic: .usedQuota, healthState: .normal)
        ]
        let selection = WidgetMetricRanker.rank(
            providerID: "stepfun",
            metrics: metrics,
            fixedMetricID: nil,
            capacity: 3
        )
        XCTAssertEqual(selection.primary?.id, "plan-total")
        // 加油包窗口排在 plan-status 之前，与 Android 端一致。
        XCTAssertEqual(selection.secondary.map(\.id), ["bonus-bonus", "plan-status"])

        let apiMetrics = [
            WidgetSnapshotMetric(id: "availability", label: "账户状态", value: 1, unit: .boolean, presentation: .status, semantic: .status, healthState: .normal),
            WidgetSnapshotMetric(id: "grantedBalance", label: "赠金余额", value: 28, unit: .currency, presentation: .value, semantic: .value, currencyCode: "CNY", healthState: .normal),
            WidgetSnapshotMetric(id: "toppedUpBalance", label: "充值余额", value: 100, unit: .currency, presentation: .value, semantic: .value, currencyCode: "CNY", healthState: .normal),
            WidgetSnapshotMetric(id: "balance", label: "余额", value: 128, unit: .currency, presentation: .balance, semantic: .balance, currencyCode: "CNY", healthState: .normal)
        ]
        let apiSelection = WidgetMetricRanker.rank(
            providerID: "stepfun",
            metrics: apiMetrics,
            fixedMetricID: nil,
            capacity: 4
        )
        XCTAssertEqual(apiSelection.primary?.id, "balance")
        XCTAssertEqual(
            apiSelection.orderedMetrics.map(\.id),
            ["balance", "toppedUpBalance", "grantedBalance", "availability"]
        )
    }

    func testPlan指标网格隐藏状态并单列() {
        let metrics = [
            NormalizedUsageMetric(id: "plan-total", label: "本月额度", used: 38, limit: 100, remaining: 62, unit: .token, presentation: .progress, semantic: .usedQuota),
            NormalizedUsageMetric(id: "plan-status", label: "订阅状态", value: 1, unit: .boolean, presentation: .status, semantic: .status)
        ]
        let layout = UsageMetricGridPolicy.layout(
            providerID: .stepfun,
            metadata: ["usageKind": "plan"],
            metrics: metrics
        )
        XCTAssertEqual(layout.metrics.map(\.id), ["plan-total"])
        XCTAssertEqual(layout.columns, 1)
    }

    func test副标题与周期说明() {
        let configuration = KeyConfiguration(id: UUID(), name: "阶跃", keySuffix: "test", sortOrder: 0, providerID: .stepfun, credentialKind: .apiKey, metadata: ["usageKind": "plan"])
        let snapshot = UsageSnapshot(
            planName: "Token-Plus-月付",
            kind: .periodic,
            fiveHour: nil, weekly: nil, token: nil,
            allowedModels: [],
            fetchedAt: .now,
            billingMode: "月付",
            subscriptionEndAt: Date(timeIntervalSince1970: 1_769_875_200),
            providerID: .stepfun,
            metrics: []
        )
        XCTAssertTrue(UsageRowPresentation.accountDescription(configuration: configuration, snapshot: snapshot).contains("月付"))
        XCTAssertTrue(UsageRowPresentation.cycleNote(configuration: configuration, snapshot: snapshot)?.contains("订阅至") == true)
    }

    func test按量子标题回退为API按量() {
        let configuration = KeyConfiguration(id: UUID(), name: "阶跃", keySuffix: "test", sortOrder: 0, providerID: .stepfun, credentialKind: .apiKey, metadata: ["usageKind": "api"])
        XCTAssertEqual(
            UsageRowPresentation.accountDescription(configuration: configuration, snapshot: nil),
            "阶跃星辰 · API 按量"
        )
    }
}
