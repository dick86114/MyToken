import XCTest
@testable import RoutinUsage

final class ProviderUsageMetricTextTests: XCTestCase {
    func testXiaomi非人民币币种在主值与无障碍保留单位() {
        let metric = NormalizedUsageMetric(
            id: "account-balance",
            label: "账户余额",
            value: Decimal(3800),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )

        XCTAssertEqual(XiaomiAPIMetricsView.valueText(for: metric), "3.8k 积分")
        XCTAssertEqual(XiaomiAPIMetricsView.accessibilityText(for: metric), "3,800 积分")
        XCTAssertEqual(XiaomiAPIMetricsView.valueText(for: nil), "—")
    }

    func testDeepSeek未知币种可见值与无障碍保留单位() {
        let metric = NormalizedUsageMetric(
            id: "balance",
            label: "余额",
            value: Decimal(3800),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "积分",
            healthState: .normal
        )

        XCTAssertEqual(
            DeepSeekMetricsView.valueText(for: metric, context: "余额"),
            "3.8k 积分"
        )
        XCTAssertEqual(
            DeepSeekMetricsView.accessibilityText(for: metric, context: "余额"),
            "3,800 积分"
        )
        XCTAssertEqual(
            DeepSeekMetricsView.valueText(for: metric, context: "剩余积分"),
            "3.8k"
        )
        XCTAssertEqual(
            DeepSeekMetricsView.accessibilityText(for: metric, context: "剩余积分"),
            "3,800"
        )
    }

    func testNewAPI自定义币种与额度模式统一格式化() {
        let consumption = NormalizedUsageMetric(
            id: "today-token",
            label: "今日 Token",
            value: Decimal(1234567),
            unit: .token,
            presentation: .value,
            semantic: .value,
            healthState: .normal
        )
        let cost = NormalizedUsageMetric(
            id: "today-token-cost",
            label: "今日消费",
            value: Decimal(string: "12.36"),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )

        XCTAssertEqual(
            NewAPIUsageMetricsView.costText(for: consumption, allMetrics: [consumption, cost]),
            "12.36 积分"
        )
        XCTAssertEqual(
            NewAPIUsageMetricsView.quotaText(
                value: Decimal(3800),
                currencyCode: "积分",
                displaysRawQuota: false,
                context: "账户额度"
            ),
            "3.8k 积分"
        )
        XCTAssertEqual(
            NewAPIUsageMetricsView.quotaText(
                value: Decimal(3800),
                currencyCode: "CNY",
                displaysRawQuota: false,
                context: "账户额度"
            ),
            "¥3800.00"
        )
        XCTAssertEqual(
            NewAPIUsageMetricsView.quotaText(
                value: Decimal(1000),
                currencyCode: "额度",
                displaysRawQuota: true,
                context: "账户额度"
            ),
            "1K"
        )
        XCTAssertEqual(
            NewAPIUsageMetricsView.quotaText(
                value: Decimal(1000),
                currencyCode: "¥",
                displaysRawQuota: false,
                context: "账户额度"
            ),
            "¥1000.00"
        )
    }
}
