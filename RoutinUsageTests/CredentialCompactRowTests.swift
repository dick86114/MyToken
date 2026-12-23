import XCTest
@testable import RoutinUsage

final class CredentialCompactRowTests: XCTestCase {
    func test余额缺失时可见摘要与悬停提示都回退标签() {
        let metric = NormalizedUsageMetric(
            id: "balance",
            label: "剩余积分",
            remaining: nil,
            value: nil,
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "积分",
            healthState: .normal
        )

        XCTAssertEqual(CredentialCompactRow.metricSummary(for: metric), "剩余积分")
        XCTAssertEqual(CredentialCompactRow.metricHelp(for: metric), "剩余积分")
        XCTAssertFalse(CredentialCompactRow.metricHelp(for: metric).contains("—"))
    }

    func test数值缺失时可见摘要与悬停提示都回退标签() {
        let metric = NormalizedUsageMetric(
            id: "key-remaining",
            label: "本 Key 剩余积分",
            value: nil,
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )

        XCTAssertEqual(CredentialCompactRow.metricSummary(for: metric), "本 Key 剩余积分")
        XCTAssertEqual(CredentialCompactRow.metricHelp(for: metric), "本 Key 剩余积分")
    }

    func test有值时悬停提示仍输出精确金额与单位() {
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

        XCTAssertEqual(CredentialCompactRow.metricSummary(for: metric), "余额 3.8k 积分")
        XCTAssertEqual(CredentialCompactRow.metricHelp(for: metric), "3,800 积分")
    }
}
