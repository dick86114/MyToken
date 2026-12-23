import XCTest
@testable import RoutinUsage

final class NormalizedUsageMetricCellPolicyTests: XCTestCase {
    func testDeepSeek摘要样式仅应用于DeepSeek供应商() {
        XCTAssertTrue(
            NormalizedUsageMetricCellPolicy.isDeepSeekSummary(
                providerID: .deepseek,
                metricID: "balance"
            )
        )
        XCTAssertTrue(
            NormalizedUsageMetricCellPolicy.isDeepSeekSummary(
                providerID: .deepseek,
                metricID: "balance-CNY"
            )
        )
        XCTAssertTrue(
            NormalizedUsageMetricCellPolicy.isDeepSeekSummary(
                providerID: .deepseek,
                metricID: "availability"
            )
        )
        XCTAssertFalse(
            NormalizedUsageMetricCellPolicy.isDeepSeekSummary(
                providerID: .grsai,
                metricID: "balance"
            )
        )
        XCTAssertFalse(
            NormalizedUsageMetricCellPolicy.isDeepSeekSummary(
                providerID: nil,
                metricID: "balance"
            )
        )
    }

    func testGrsai余额详情保留指标标签单位与VoiceOver金额() {
        let metric = NormalizedUsageMetric(
            id: "balance",
            label: "剩余积分",
            value: Decimal(3800),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "积分",
            healthState: .normal
        )

        let cell = NormalizedUsageMetricCellPolicy.balanceCell(
            metric: metric,
            providerID: .grsai
        )

        XCTAssertFalse(cell.usesSummaryLayout)
        XCTAssertEqual(cell.valueText, "3.8k")
        XCTAssertNil(cell.subtitleText)
        XCTAssertEqual(cell.helpText, "3,800")
        XCTAssertEqual(cell.accessibilityLabel, "剩余积分，3,800")
    }

    func test未知单位余额在详情可见值带单位且无重复() {
        let metric = NormalizedUsageMetric(
            id: "balance",
            label: "账户余额",
            value: Decimal(3800),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "积分",
            healthState: .normal
        )
        let cell = NormalizedUsageMetricCellPolicy.balanceCell(
            metric: metric,
            providerID: .newAPI
        )
        XCTAssertFalse(cell.usesSummaryLayout)
        XCTAssertEqual(cell.valueText, "3.8k 积分")
        XCTAssertEqual(cell.helpText, "3,800 积分")
        XCTAssertEqual(cell.accessibilityLabel, "账户余额，3,800 积分")
    }

    func testDeepSeek摘要分支保留标签并具备VoiceOver标签() {
        let metric = NormalizedUsageMetric(
            id: "balance-USD",
            label: "余额",
            value: Decimal(string: "12.36"),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "USD",
            healthState: .normal
        )

        let cell = NormalizedUsageMetricCellPolicy.balanceCell(
            metric: metric,
            providerID: .deepseek
        )

        XCTAssertTrue(cell.usesSummaryLayout)
        XCTAssertEqual(cell.valueText, "$12.36")
        XCTAssertEqual(cell.subtitleText, "余额")
        XCTAssertEqual(cell.accessibilityLabel, "余额，$12.36")
    }

    func testDeepSeek数值摘要分支保留标签单位与VoiceOver() {
        let metric = NormalizedUsageMetric(
            id: "balance",
            label: "剩余积分",
            value: Decimal(3800),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )

        let cell = NormalizedUsageMetricCellPolicy.valueCell(
            metric: metric,
            providerID: .deepseek
        )

        XCTAssertTrue(cell.usesSummaryLayout)
        XCTAssertEqual(cell.valueText, "3.8k")
        XCTAssertEqual(cell.subtitleText, "剩余积分")
        XCTAssertEqual(cell.accessibilityLabel, "剩余积分，3,800")

        let valueMetric = NormalizedUsageMetric(
            id: "key-remaining",
            label: "账户余额",
            value: Decimal(3800),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )
        let valueCell = NormalizedUsageMetricCellPolicy.valueCell(
            metric: valueMetric,
            providerID: .newAPI
        )
        XCTAssertFalse(valueCell.usesSummaryLayout)
        XCTAssertEqual(valueCell.valueText, "3.8k 积分")
        XCTAssertEqual(valueCell.accessibilityLabel, "账户余额，3,800 积分")
    }
}
