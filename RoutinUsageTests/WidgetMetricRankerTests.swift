import XCTest
@testable import RoutinUsage

final class WidgetMetricRankerTests: XCTestCase {
    func test_ranker_preserves_provider_metric_priority() throws {
        let fixture = try WidgetContractFixture.load(bundle: Bundle(for: Self.self))

        for testCase in fixture.cases {
            let selection = WidgetMetricRanker.rank(
                providerID: testCase.providerID,
                metrics: testCase.credential.metrics,
                fixedMetricID: testCase.fixedMetricID,
                capacity: testCase.capacity
            )

            XCTAssertEqual(
                selection.orderedMetrics.map(\.id),
                testCase.expectedMetricIDs,
                testCase.id
            )
            XCTAssertEqual(
                selection.primary?.id,
                testCase.expectedPrimaryMetricID,
                testCase.id
            )
            XCTAssertEqual(
                selection.fixedMetricUnavailable,
                testCase.expectedFixedMetricUnavailable,
                testCase.id
            )
        }
    }

    func test_ranker_reports_missing_fixed_metric_without_dropping_other_metrics() throws {
        let fixture = try WidgetContractFixture.load(bundle: Bundle(for: Self.self))
        let testCase = try XCTUnwrap(fixture.cases.first { $0.id == "command-code-fixed-missing" })

        let selection = WidgetMetricRanker.rank(
            providerID: testCase.providerID,
            metrics: testCase.credential.metrics,
            fixedMetricID: testCase.fixedMetricID,
            capacity: testCase.capacity
        )

        XCTAssertTrue(selection.fixedMetricUnavailable)
        XCTAssertEqual(selection.primary?.id, "five-hour")
        XCTAssertEqual(
            selection.orderedMetrics.map(\.id),
            ["five-hour", "weekly", "request-count", "purchased-remaining"]
        )
    }

    func test_ranker_keeps_balance_primary_for_multi_currency_deepseek() {
        let balanceCNY = WidgetSnapshotMetric(
            id: "balance-CNY",
            label: "余额（CNY）",
            value: Decimal(10),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "CNY",
            healthState: .normal
        )
        let balanceUSD = WidgetSnapshotMetric(
            id: "balance-USD",
            label: "余额（USD）",
            value: Decimal(10),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "USD",
            healthState: .normal
        )
        let availability = WidgetSnapshotMetric(
            id: "availability",
            label: "账户状态",
            value: Decimal(1),
            unit: .boolean,
            presentation: .status,
            semantic: .status,
            healthState: .normal
        )

        let selection = WidgetMetricRanker.rank(
            providerID: "deepseek",
            metrics: [balanceCNY, balanceUSD, availability],
            fixedMetricID: nil,
            capacity: 3
        )

        // 多币种时余额仍应排在账户状态之前，避免主指标退化成状态。
        XCTAssertEqual(selection.primary?.id, "balance-CNY")
        XCTAssertEqual(
            selection.orderedMetrics.map(\.id),
            ["balance-CNY", "balance-USD", "availability"]
        )
    }

    func test_ranker_orders_grsai_balance_before_key_remaining() {
        let keyRemaining = WidgetSnapshotMetric(
            id: "key-remaining",
            label: "本 Key 剩余积分",
            value: Decimal(1200),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )
        let balance = WidgetSnapshotMetric(
            id: "balance",
            label: "剩余积分",
            value: Decimal(50000),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "积分",
            healthState: .normal
        )

        let selection = WidgetMetricRanker.rank(
            providerID: "grsai",
            metrics: [keyRemaining, balance],
            fixedMetricID: nil,
            capacity: 3
        )

        XCTAssertEqual(selection.primary?.id, "balance")
        XCTAssertEqual(selection.orderedMetrics.map(\.id), ["balance", "key-remaining"])
    }

    func test_ranker_cases_cover_every_provider_and_stepfun_orders_plan_status() throws {
        let fixture = try WidgetContractFixture.load(bundle: Bundle(for: Self.self))
        let capabilitiesURL = try XCTUnwrap(
            Bundle(for: Self.self).url(forResource: "provider-capabilities", withExtension: "json"),
            "缺少 provider-capabilities.json 测试资源"
        )
        let root = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(contentsOf: capabilitiesURL)) as? [String: Any]
        )
        let providers = try XCTUnwrap(root["providers"] as? [[String: Any]])
        let expectedProviderIDs = Set(try providers.map { try XCTUnwrap($0["providerId"] as? String) })
        let coveredProviderIDs = Set(fixture.cases.map(\.providerID))
        XCTAssertEqual(coveredProviderIDs, expectedProviderIDs)

        let metrics = [
            WidgetSnapshotMetric(
                id: "period-2592000",
                label: "30 天用量",
                used: Decimal(50),
                limit: Decimal(100),
                remaining: Decimal(50),
                unit: .token,
                presentation: .progress,
                semantic: .usedQuota,
                healthState: .normal
            ),
            WidgetSnapshotMetric(
                id: "plan-status",
                label: "订阅状态",
                value: Decimal(1),
                unit: .boolean,
                presentation: .status,
                semantic: .status,
                healthState: .normal
            ),
            WidgetSnapshotMetric(
                id: "availability",
                label: "账户状态",
                value: Decimal(1),
                unit: .boolean,
                presentation: .status,
                semantic: .status,
                healthState: .normal
            ),
            WidgetSnapshotMetric(
                id: "bonus-bonus",
                label: "加油包额度",
                used: Decimal(44),
                limit: Decimal(100),
                remaining: Decimal(56),
                unit: .token,
                presentation: .progress,
                semantic: .usedQuota,
                healthState: .normal
            ),
            WidgetSnapshotMetric(
                id: "plan-total",
                label: "本月额度",
                used: Decimal(63),
                limit: Decimal(100),
                remaining: Decimal(37),
                unit: .token,
                presentation: .progress,
                semantic: .usedQuota,
                healthState: .normal
            ),
        ]
        let selection = WidgetMetricRanker.rank(
            providerID: "stepfun",
            metrics: metrics,
            fixedMetricID: nil,
            capacity: 5
        )
        XCTAssertEqual(
            selection.orderedMetrics.map(\.id),
            ["plan-total", "bonus-bonus", "availability", "plan-status", "period-2592000"]
        )
    }
}

struct WidgetContractFixture: Decodable {
    let schemaVersion: Int
    let cases: [WidgetContractCase]

    static func load(bundle: Bundle) throws -> WidgetContractFixture {
        let url = try XCTUnwrap(
            bundle.url(forResource: "widget-cases", withExtension: "json"),
            "缺少 widget-cases.json 测试资源"
        )
        return try JSONDecoder().decode(WidgetContractFixture.self, from: Data(contentsOf: url))
    }
}

struct WidgetContractCase: Decodable {
    let id: String
    let providerID: String
    let fixedMetricID: String?
    let capacity: Int
    let credential: WidgetSnapshotCredential
    let expectedPrimaryMetricID: String
    let expectedMetricIDs: [String]
    let expectedFixedMetricUnavailable: Bool
    let expectedValueTexts: [String: String]
}
