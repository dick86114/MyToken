import Foundation
import XCTest
@testable import RoutinUsage

final class MenuBarStyleAutoSwitchEvaluatorTests: XCTestCase {
    func test用量从正常跨入提醒时切换为百分比并记录标记() {
        let preferences = CredentialUsagePreferences(
            alertRules: [usedPercentRule()]
        )

        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previousHealth: health(state: .normal),
            currentHealth: health(state: .warning)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
        XCTAssertTrue(updated.menuBarStyleAutoSwitchCompleted)
    }

    func test严重区间同样触发自动切换() {
        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: CredentialUsagePreferences(alertRules: [usedPercentRule()]),
            previousHealth: health(state: .normal),
            currentHealth: health(state: .critical)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
        XCTAssertTrue(updated.menuBarStyleAutoSwitchCompleted)
    }

    func test本来就在提醒区间内不重复触发() {
        let preferences = CredentialUsagePreferences(
            alertRules: [usedPercentRule()]
        )

        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previousHealth: health(state: .warning),
            currentHealth: health(state: .critical)
        )

        XCTAssertEqual(updated, preferences)
        XCTAssertFalse(updated.menuBarStyleAutoSwitchCompleted)
    }

    func test已自动切换过的凭证不再切换() {
        var preferences = CredentialUsagePreferences(
            alertRules: [usedPercentRule()]
        )
        preferences.menuBarStyleAutoSwitchCompleted = true

        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previousHealth: health(state: .normal),
            currentHealth: health(state: .critical)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test用户手动改回进度条后不再自动切换() {
        var preferences = CredentialUsagePreferences(
            alertRules: [usedPercentRule()]
        )
        preferences.applyManualMenuBarStyle(.progressBar)
        XCTAssertTrue(preferences.menuBarStyleAutoSwitchCompleted)

        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previousHealth: health(state: .normal),
            currentHealth: health(state: .critical)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test用户手动改成其他样式同样视为接管() {
        var preferences = CredentialUsagePreferences.defaultValue

        preferences.applyManualMenuBarStyle(.stacked)

        XCTAssertEqual(preferences.menuBarStyle, .stacked)
        XCTAssertTrue(preferences.menuBarStyleAutoSwitchCompleted)
    }

    func test菜单栏不是进度条时既不切换也不记录标记() {
        var preferences = CredentialUsagePreferences(
            alertRules: [usedPercentRule()]
        )
        preferences.menuBarStyle = .stacked

        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previousHealth: health(state: .normal),
            currentHealth: health(state: .critical)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
        XCTAssertFalse(updated.menuBarStyleAutoSwitchCompleted)
    }

    func test缺少历史状态时不触发() {
        let preferences = CredentialUsagePreferences(
            alertRules: [usedPercentRule()]
        )

        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previousHealth: nil,
            currentHealth: health(state: .critical)
        )

        XCTAssertEqual(updated, preferences)
    }

    func test菜单栏指标变化时不误判为跨入提醒() {
        let preferences = CredentialUsagePreferences(
            alertRules: [usedPercentRule()]
        )

        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previousHealth: health(metricID: "five-hour", state: .normal),
            currentHealth: health(metricID: "weekly", state: .critical)
        )

        XCTAssertEqual(updated, preferences)
    }

    func test凭证自定义提醒阈值同样生效() {
        let preferences = CredentialUsagePreferences(
            alertRules: [usedPercentRule(low: 50, high: 90)]
        )
        let previous = healthSnapshot(
            preferences: preferences,
            snapshot: makeSnapshot(percent: 40)
        )
        let current = healthSnapshot(
            preferences: preferences,
            snapshot: makeSnapshot(percent: 60)
        )

        XCTAssertEqual(previous?.state, .normal)
        XCTAssertEqual(current?.state, .warning)

        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previousHealth: previous,
            currentHealth: current
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
        XCTAssertTrue(updated.menuBarStyleAutoSwitchCompleted)
    }

    func test没有自定义规则时按默认阈值判断() {
        let preferences = CredentialUsagePreferences.defaultValue
        let previous = healthSnapshot(
            preferences: preferences,
            snapshot: makeSnapshot(percent: 70)
        )
        let current = healthSnapshot(
            preferences: preferences,
            snapshot: makeSnapshot(percent: 81)
        )

        XCTAssertEqual(previous?.state, .normal)
        XCTAssertEqual(current?.state, .warning)

        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previousHealth: previous,
            currentHealth: current
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test剩余百分比指标按剩余阈值触发() {
        let preferences = CredentialUsagePreferences(
            alertRules: [
                MetricAlertRule.remainingPercent(
                    metricID: "weekly",
                    isEnabled: true,
                    low: 20,
                    high: 5
                )
            ]
        )
        let previous = healthSnapshot(
            preferences: preferences,
            snapshot: makeSnapshot(percent: 50, semantic: .remainingQuota, id: "weekly")
        )
        let current = healthSnapshot(
            preferences: preferences,
            snapshot: makeSnapshot(percent: 15, semantic: .remainingQuota, id: "weekly")
        )

        XCTAssertEqual(previous?.state, .normal)
        XCTAssertEqual(current?.state, .warning)

        let updated = MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previousHealth: previous,
            currentHealth: current
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
        XCTAssertTrue(updated.menuBarStyleAutoSwitchCompleted)
    }

    func test非百分比指标没有健康快照() {
        let snapshot = makeSnapshot(
            percent: 0,
            semantic: .status,
            id: "availability"
        )

        XCTAssertNil(
            healthSnapshot(
                preferences: CredentialUsagePreferences.defaultValue,
                snapshot: snapshot
            )
        )
    }

    func test旧偏好缺少标记时默认未接管() throws {
        let data = Data(
            #"{"menuBarStyle":"shortCodePercent","notificationsEnabled":true,"alertRules":[]}"#.utf8
        )

        let preferences = try JSONDecoder().decode(CredentialUsagePreferences.self, from: data)

        XCTAssertFalse(preferences.menuBarStyleAutoSwitchCompleted)
    }

    func test自动切换标记可持久化() throws {
        var preferences = CredentialUsagePreferences.defaultValue
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleAutoSwitchCompleted = true

        let decoded = try JSONDecoder().decode(
            CredentialUsagePreferences.self,
            from: JSONEncoder().encode(preferences)
        )

        XCTAssertEqual(decoded, preferences)
    }
}

private extension MenuBarStyleAutoSwitchEvaluatorTests {
    func usedPercentRule(
        low: Decimal = 80,
        high: Decimal = 95
    ) -> MetricAlertRule {
        .usedPercent(
            metricID: "five-hour",
            isEnabled: true,
            low: low,
            high: high
        )
    }

    func health(
        metricID: String = "five-hour",
        state: UsageMetricHealthState
    ) -> MenuBarHealthSnapshot {
        MenuBarHealthSnapshot(
            metricID: metricID,
            state: state,
            numericStyle: .stacked
        )
    }

    func healthSnapshot(
        preferences: CredentialUsagePreferences,
        snapshot: UsageSnapshot
    ) -> MenuBarHealthSnapshot? {
        MenuBarStyleAutoSwitchEvaluator.healthSnapshot(
            preferences: preferences,
            snapshot: snapshot,
            capabilities: []
        )
    }

    func makeSnapshot(
        percent: Double,
        semantic: NormalizedUsageMetricSemantic = .usedQuota,
        id: String = "five-hour"
    ) -> UsageSnapshot {
        let metric: NormalizedUsageMetric
        switch semantic {
        case .usedQuota:
            metric = NormalizedUsageMetric(
                id: id,
                label: "5 小时",
                used: Decimal(percent),
                limit: 100,
                remaining: Decimal(100 - percent),
                unit: .token,
                presentation: .progress,
                semantic: .usedQuota
            )
        case .remainingQuota:
            metric = NormalizedUsageMetric(
                id: id,
                label: "周",
                used: Decimal(100 - percent),
                limit: 100,
                remaining: Decimal(percent),
                unit: .token,
                presentation: .progress,
                semantic: .remainingQuota
            )
        case .status:
            metric = NormalizedUsageMetric(
                id: id,
                label: "账户状态",
                unit: .boolean,
                presentation: .status,
                semantic: .status,
                healthState: .warning
            )
        case .balance, .value:
            metric = NormalizedUsageMetric(
                id: id,
                label: "余额",
                value: Decimal(percent),
                unit: .currency,
                presentation: .balance,
                semantic: semantic
            )
        }
        return UsageSnapshot(
            planName: "Pro",
            kind: .tokenPack,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1_000),
            metrics: [metric]
        )
    }
}
