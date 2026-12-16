import AppKit
import XCTest
@testable import RoutinUsage

final class MiniMaxPresentationTests: XCTestCase {
    func test主题色为官方品牌色() {
        let accent = NSColor(ProviderTheme.accentColor(for: .minimax))
            .usingColorSpace(.sRGB)!

        // #E2167E
        XCTAssertEqual(accent.redComponent, 226 / 255, accuracy: 0.002)
        XCTAssertEqual(accent.greenComponent, 22 / 255, accuracy: 0.002)
        XCTAssertEqual(accent.blueComponent, 126 / 255, accuracy: 0.002)
    }

    func test套餐简洁卡取双窗口() {
        let spec = UsageCardDensityPolicy.compactSpec(providerID: .minimax, metadata: ["usageKind": "plan"])
        XCTAssertEqual(spec.metricIDs, ["five-hour", "weekly"])
        XCTAssertTrue(spec.showsResetTime)
    }

    func test缺省模式按套餐处理() {
        let spec = UsageCardDensityPolicy.compactSpec(providerID: .minimax, metadata: [:])
        XCTAssertEqual(spec.metricIDs, ["five-hour", "weekly"])
    }

    func test按量简洁卡取余额指标() {
        let spec = UsageCardDensityPolicy.compactSpec(providerID: .minimax, metadata: ["usageKind": "api"])
        XCTAssertEqual(spec.metricIDs, ["balance"])
    }

    func test套餐指标网格隐藏状态与绝对额度明细() {
        let metrics = [
            NormalizedUsageMetric(id: "five-hour", label: "5 小时用量", used: 8, limit: 100, remaining: 92, unit: .token, windowEnd: Date(timeIntervalSince1970: 1_000), presentation: .progress, semantic: .usedQuota),
            NormalizedUsageMetric(id: "weekly", label: "每周用量", used: 42, limit: 100, remaining: 58, unit: .token, windowEnd: Date(timeIntervalSince1970: 2_000), presentation: .progress, semantic: .usedQuota),
            NormalizedUsageMetric(id: "plan-status", label: "订阅状态", value: 1, unit: .boolean, presentation: .status, semantic: .status)
        ]
        let layout = UsageMetricGridPolicy.layout(
            providerID: .minimax,
            metadata: ["usageKind": "plan"],
            metrics: metrics
        )
        XCTAssertEqual(layout.metrics.map(\.id), ["five-hour", "weekly"])
        XCTAssertEqual(layout.columns, 2)
        XCTAssertFalse(layout.showsAmountDetails)
    }

    func test按量指标网格保留余额明细() {
        let metrics = [
            NormalizedUsageMetric(id: "balance", label: "可用余额", value: 128, unit: .currency, presentation: .balance, semantic: .balance, currencyCode: "CNY"),
            NormalizedUsageMetric(id: "cashBalance", label: "现金余额", value: 100, unit: .currency, presentation: .value, semantic: .value, currencyCode: "CNY")
        ]
        let layout = UsageMetricGridPolicy.layout(
            providerID: .minimax,
            metadata: ["usageKind": "api"],
            metrics: metrics
        )
        XCTAssertEqual(layout.metrics.map(\.id), ["balance", "cashBalance"])
        XCTAssertEqual(layout.columns, 2)
        XCTAssertTrue(layout.showsAmountDetails)
    }

    func test副标题按模式回退为MPlan或按量余额() {
        let plan = KeyConfiguration(
            id: UUID(), name: "MiniMax", keySuffix: "test", sortOrder: 0,
            providerID: .minimax, credentialKind: .apiKey, metadata: ["usageKind": "plan"]
        )
        XCTAssertEqual(
            UsageRowPresentation.accountDescription(configuration: plan, snapshot: nil),
            "MiniMax · M Plan 套餐"
        )

        let api = KeyConfiguration(
            id: UUID(), name: "MiniMax", keySuffix: "test", sortOrder: 0,
            providerID: .minimax, credentialKind: .apiKey, metadata: ["usageKind": "api"]
        )
        XCTAssertEqual(
            UsageRowPresentation.accountDescription(configuration: api, snapshot: nil),
            "MiniMax · 按量余额"
        )
    }

    func test小组件排名优先双窗口再余额() {
        let metrics = [
            WidgetSnapshotMetric(id: "balance", label: "可用余额", value: 128, unit: .currency, presentation: .balance, semantic: .balance, currencyCode: "CNY", healthState: .normal),
            WidgetSnapshotMetric(id: "weekly", label: "每周用量", used: 42, limit: 100, remaining: 58, unit: .token, presentation: .progress, semantic: .usedQuota, healthState: .normal),
            WidgetSnapshotMetric(id: "five-hour", label: "5 小时用量", used: 8, limit: 100, remaining: 92, unit: .token, presentation: .progress, semantic: .usedQuota, healthState: .normal)
        ]
        let selection = WidgetMetricRanker.rank(
            providerID: "minimax",
            metrics: metrics,
            fixedMetricID: nil,
            capacity: 3
        )
        XCTAssertEqual(selection.primary?.id, "five-hour")
        XCTAssertEqual(selection.secondary.map(\.id), ["weekly", "balance"])
    }

    func test按量简洁卡构成含现金与代金券() {
        let metrics = [
            NormalizedUsageMetric(id: "balance", label: "可用余额", value: Decimal(string: "128.40"), unit: .currency, presentation: .balance, semantic: .balance, currencyCode: "CNY"),
            NormalizedUsageMetric(id: "cashBalance", label: "现金余额", value: 100, unit: .currency, presentation: .value, semantic: .value, currencyCode: "CNY"),
            NormalizedUsageMetric(id: "voucherBalance", label: "代金券", value: Decimal(string: "28.40"), unit: .currency, presentation: .value, semantic: .value, currencyCode: "CNY"),
            NormalizedUsageMetric(id: "overdraftLimit", label: "授信额度", value: 50, unit: .currency, presentation: .value, semantic: .value, currencyCode: "CNY")
        ]
        let compact = BalanceCompositionPolicy.compactMetrics(in: metrics)
        XCTAssertEqual(compact.map(\.id), ["cashBalance", "voucherBalance"])
        let entries = compact.map(BalanceCompositionPolicy.compactEntry(for:))
        XCTAssertEqual(entries.map(\.compactLabel), ["现金", "代金券"])
        XCTAssertEqual(entries.map(\.kind), [.toppedUp, .granted])

        // 完整卡三列：余额 / 现金 / 代金券，与 Android FullBalanceHero 一致。
        let composition = BalanceCompositionPolicy.fullCardComposition(
            balance: metrics[0],
            in: metrics,
            isMultiCurrency: false
        )
        XCTAssertEqual(composition.toppedUp?.id, "cashBalance")
        XCTAssertEqual(composition.toppedUpLabel, "现金")
        XCTAssertEqual(composition.granted?.id, "voucherBalance")
        XCTAssertEqual(composition.grantedLabel, "代金券")
    }

    func test套餐分享卡隐藏伪绝对额度() throws {
        let snapshot = UsageSnapshot(
            planName: "M Plan",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: .now,
            providerID: .minimax,
            metrics: [
                NormalizedUsageMetric(id: "five-hour", label: "5 小时用量", used: 8, limit: 100, remaining: 92, unit: .token, windowEnd: Date(timeIntervalSince1970: 1_000), presentation: .progress, semantic: .usedQuota),
                NormalizedUsageMetric(id: "weekly", label: "每周用量", used: 42, limit: 100, remaining: 58, unit: .token, windowEnd: Date(timeIntervalSince1970: 2_000), presentation: .progress, semantic: .usedQuota)
            ]
        )
        let state = KeyUsageState(
            configuration: KeyConfiguration(
                id: UUID(), name: "MiniMax", keySuffix: "test", sortOrder: 0,
                providerID: .minimax, credentialKind: .apiKey, metadata: ["usageKind": "plan"]
            ),
            snapshot: snapshot,
            lastSuccessAt: snapshot.fetchedAt,
            isRefreshing: false,
            isStale: false,
            error: nil
        )
        let content = try XCTUnwrap(
            UsageShareContentBuilder.build(state: state, now: .now)
        )
        XCTAssertEqual(content.metrics.map(\.headline), ["8%", "42%"])
        XCTAssertTrue(content.metrics.allSatisfy { $0.amountDetails.isEmpty })
        XCTAssertTrue(content.metrics.allSatisfy { $0.usedText == nil && $0.limitText == nil && $0.remainingAmountText == nil })

        // 按量余额模式保留金额与币种；stepfun 两种模式都展示真实数量。
        XCTAssertFalse(UsageShareContentBuilder.showsAmountDetails(providerID: .minimax, metadata: [:]))
        XCTAssertFalse(UsageShareContentBuilder.showsAmountDetails(providerID: .minimax, metadata: ["usageKind": "plan"]))
        XCTAssertTrue(UsageShareContentBuilder.showsAmountDetails(providerID: .minimax, metadata: ["usageKind": "api"]))
        XCTAssertTrue(UsageShareContentBuilder.showsAmountDetails(providerID: .stepfun, metadata: ["usageKind": "plan"]))
        XCTAssertTrue(UsageShareContentBuilder.showsAmountDetails(providerID: .stepfun, metadata: ["usageKind": "api"]))
    }
}
