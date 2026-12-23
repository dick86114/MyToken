import XCTest
@testable import RoutinUsage

final class UsageRowViewAccessibilityTests: XCTestCase {
    func testGrsai非百分比货币指标VoiceOver朗读精确金额() throws {
        let balance = NormalizedUsageMetric(
            id: "balance",
            label: "剩余积分",
            value: Decimal(30_301_762),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "积分",
            healthState: .normal
        )
        let keyRemaining = NormalizedUsageMetric(
            id: "key-remaining",
            label: "本 Key 剩余积分",
            value: Decimal(3800),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )
        let state = makeState(
            providerID: .grsai,
            displayName: "Grsai",
            metrics: [balance, keyRemaining]
        )

        let label = try XCTUnwrap(
            UsageRowAccessibility.rowAccessibilityLabel(
                state: state,
                now: Date(timeIntervalSince1970: 100)
            )
        )

        XCTAssertTrue(label.contains("余额 30,301,762 积分"), label)
        XCTAssertTrue(label.contains("本 Key 剩余积分，3,800"), label)
    }

    func test非百分比货币指标VoiceOver包含精确金额与缺失单位() throws {
        let metric = NormalizedUsageMetric(
            id: "key-remaining",
            label: "账户余额",
            value: Decimal(3800),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )
        let state = makeState(
            providerID: .newAPI,
            displayName: "New API",
            metrics: [metric]
        )
        let now = Date(timeIntervalSince1970: 100)

        XCTAssertEqual(
            UsageRowAccessibility.compactAccessibilityText(for: metric, now: now),
            "账户余额，3,800 积分"
        )
        let label = try XCTUnwrap(
            UsageRowAccessibility.rowAccessibilityLabel(state: state, now: now)
        )
        XCTAssertTrue(label.contains("账户余额，3,800 积分"), label)
    }

    func test紧凑数值文本未知单位在标签缺失时补单位() {
        let metric = NormalizedUsageMetric(
            id: "key-remaining",
            label: "账户余额",
            value: Decimal(3800),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )
        XCTAssertEqual(
            UsageRowAccessibility.compactValueText(for: metric),
            "3.8k 积分"
        )

        let labeled = NormalizedUsageMetric(
            id: "key-remaining",
            label: "本 Key 剩余积分",
            value: Decimal(3800),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )
        XCTAssertEqual(
            UsageRowAccessibility.compactValueText(for: labeled),
            "3.8k"
        )
    }

    private func makeState(
        providerID: ProviderID,
        displayName: String,
        metrics: [NormalizedUsageMetric]
    ) -> KeyUsageState {
        KeyUsageState(
            configuration: KeyConfiguration(
                id: UUID(),
                name: displayName,
                keySuffix: "",
                sortOrder: 0,
                providerID: providerID,
                credentialKind: .apiKey
            ),
            snapshot: UsageSnapshot(
                planName: displayName,
                kind: .periodic,
                fiveHour: nil,
                weekly: nil,
                token: nil,
                allowedModels: [],
                fetchedAt: .now,
                providerID: providerID,
                metrics: metrics
            ),
            lastSuccessAt: .now,
            isRefreshing: false,
            isStale: false,
            error: nil
        )
    }
}
