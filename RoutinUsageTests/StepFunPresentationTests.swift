import XCTest
@testable import RoutinUsage

final class StepFunPresentationTests: XCTestCase {
    func test按量简洁卡取余额指标() {
        let spec = UsageCardDensityPolicy.compactSpec(providerID: .stepfun, metadata: ["usageKind": "api"])
        XCTAssertEqual(spec.metricIDs, ["balance"])
    }

    func testPlan简洁卡取本月额度并显示重置时间() {
        let spec = UsageCardDensityPolicy.compactSpec(providerID: .stepfun, metadata: ["usageKind": "plan"])
        XCTAssertEqual(spec.metricIDs, ["plan-total"])
        XCTAssertTrue(spec.showsResetTime)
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
