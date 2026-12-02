import Foundation
import XCTest
@testable import RoutinUsage

final class MenuBarStyleAutoSwitchEvaluatorTests: XCTestCase {
    // MARK: - 阈值跨越

    func testGLMv1低于显示阈值时不切换() {
        let preferences = makePreferences()

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 20),
            current: percentSnapshot(percent: 37)
        )

        XCTAssertEqual(updated, preferences)
        XCTAssertEqual(updated.menuBarStyle, .progressBar)
        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
    }

    func test用量向上跨过阈值时切换为百分比() {
        let updated = apply(
            makePreferences(),
            previous: percentSnapshot(percent: 79),
            current: percentSnapshot(percent: 81)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
    }

    func test等于阈值算跨过() {
        let updated = apply(
            makePreferences(),
            previous: percentSnapshot(percent: 79),
            current: percentSnapshot(percent: 80)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test向下移动不会把进度条切换成百分比() {
        let updated = apply(
            makePreferences(),
            previous: percentSnapshot(percent: 81),
            current: percentSnapshot(percent: 79)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    // MARK: - 回落恢复与滞回

    func test已切换后小幅回落不恢复进度条() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 81),
            current: percentSnapshot(percent: 79)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test回落到阈值下方两个百分点边界不恢复进度条() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 85),
            current: percentSnapshot(percent: 78)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test回落到阈值下方超过两个百分点恢复进度条() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 85),
            current: percentSnapshot(percent: 77)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test已切换后回落到滞回线下恢复进度条() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 85),
            current: percentSnapshot(percent: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
    }

    func test窗口重置后恢复进度条() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 90),
            current: percentSnapshot(percent: 0)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test低阈值时窗口重置仍能恢复进度条() {
        var preferences = makePreferences(threshold: 1)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 1, threshold: 1),
            current: percentSnapshot(percent: 0, threshold: 1)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test阈值等于回差时窗口重置仍能恢复进度条() {
        var preferences = makePreferences(threshold: 2)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 2, threshold: 2),
            current: percentSnapshot(percent: 0, threshold: 2)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    // MARK: - 手动接管

    func test手动选过进度条后不再自动切换() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .progressBar
        preferences.menuBarStyleOwnership = .manual

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 79),
            current: percentSnapshot(percent: 81)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
        XCTAssertEqual(updated.menuBarStyleOwnership, .manual)
    }

    func test手动选过百分比后回落也不恢复() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .manual

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 85),
            current: percentSnapshot(percent: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
        XCTAssertEqual(updated.menuBarStyleOwnership, .manual)
    }

    func test手动选样式会记录接管() {
        var preferences = CredentialUsagePreferences.defaultValue

        preferences.applyManualMenuBarStyle(.stacked)

        XCTAssertEqual(preferences.menuBarStyle, .stacked)
        XCTAssertEqual(preferences.menuBarStyleOwnership, .manual)
    }

    // MARK: - 阈值改变 / 提醒规则

    func test修改显示阈值本身不触发切换() {
        let preferences = makePreferences(threshold: 50)

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 60, threshold: 50),
            current: percentSnapshot(percent: 60, threshold: 50)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test修改显示阈值本身不恢复百分比() {
        var preferences = makePreferences(threshold: 90)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 85, threshold: 80),
            current: percentSnapshot(percent: 85, threshold: 90)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    // MARK: - 0% 关闭

    func test显示阈值为零时关闭自动切换() {
        let updated = apply(
            makePreferences(threshold: 0),
            previous: percentSnapshot(percent: 79, threshold: 0),
            current: percentSnapshot(percent: 81, threshold: 0)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test显示阈值为零时关闭自动恢复() {
        var preferences = makePreferences(threshold: 0)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 85, threshold: 0),
            current: percentSnapshot(percent: 0, threshold: 0)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test显示阈值为零时旧锁存只清除所有权() {
        var preferences = makePreferences(threshold: 0)
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .legacyAutoSwitch

        let migrated = MenuBarStyleAutoSwitchEvaluator.migrateLegacyPreferences(
            preferences: preferences,
            current: percentSnapshot(percent: 37, threshold: 0)
        )

        XCTAssertEqual(migrated.menuBarStyle, .stacked)
        XCTAssertEqual(migrated.menuBarStyleOwnership, .automatic)
    }

    func test显示阈值范围允许关闭值并回退无效值() {
        XCTAssertEqual(
            CredentialUsagePreferences.normalizedMenuBarAutoSwitchThreshold(0),
            0
        )
        XCTAssertEqual(
            CredentialUsagePreferences.normalizedMenuBarAutoSwitchThreshold(99),
            99
        )
        XCTAssertEqual(
            CredentialUsagePreferences.normalizedMenuBarAutoSwitchThreshold(100),
            80
        )
        XCTAssertEqual(
            CredentialUsagePreferences.normalizedMenuBarAutoSwitchThreshold(-1),
            80
        )
    }

    func test提醒规则不影响显示切换() {
        let preferences = makePreferences(
            alertRules: [
                .usedPercent(metricID: "five-hour", isEnabled: false, low: 1, high: 95)
            ]
        )

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 20),
            current: percentSnapshot(percent: 37)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    // MARK: - 剩余配额方向

    func test剩余配额向上跨过阈值时切换() {
        let updated = apply(
            makePreferences(threshold: 20),
            previous: percentSnapshot(percent: 25, semantic: .remainingQuota, threshold: 20),
            current: percentSnapshot(percent: 19, semantic: .remainingQuota, threshold: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test剩余配额等于阈值算跨过() {
        let updated = apply(
            makePreferences(threshold: 20),
            previous: percentSnapshot(percent: 21, semantic: .remainingQuota, threshold: 20),
            current: percentSnapshot(percent: 20, semantic: .remainingQuota, threshold: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test剩余配额回落到滞回线上恢复进度条() {
        var preferences = makePreferences(threshold: 20)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 19, semantic: .remainingQuota, threshold: 20),
            current: percentSnapshot(percent: 26, semantic: .remainingQuota, threshold: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test剩余配额小幅回升不恢复进度条() {
        var preferences = makePreferences(threshold: 20)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 19, semantic: .remainingQuota, threshold: 20),
            current: percentSnapshot(percent: 21, semantic: .remainingQuota, threshold: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test高剩余阈值满额时恢复进度条() {
        var preferences = makePreferences(threshold: 99)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            previous: percentSnapshot(percent: 99, semantic: .remainingQuota, threshold: 99),
            current: percentSnapshot(percent: 100, semantic: .remainingQuota, threshold: 99)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    // MARK: - 指标缺失/变化

    func test指标变化不触发切换() {
        let updated = apply(
            makePreferences(),
            previous: percentSnapshot(percent: 79, metricID: "five-hour"),
            current: percentSnapshot(percent: 81, metricID: "weekly")
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test语义变化不触发切换() {
        let updated = apply(
            makePreferences(),
            previous: percentSnapshot(percent: 79, semantic: .usedQuota),
            current: percentSnapshot(percent: 81, semantic: .remainingQuota)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test缺少当前快照不触发() {
        let updated = apply(
            makePreferences(),
            previous: percentSnapshot(percent: 79),
            current: nil
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test缺少历史快照不触发() {
        let updated = apply(
            makePreferences(),
            previous: nil,
            current: percentSnapshot(percent: 81)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test非百分比指标没有快照() {
        let status = NormalizedUsageMetric(
            id: "availability",
            label: "账户状态",
            unit: .boolean,
            presentation: .status,
            semantic: .status
        )
        let balance = NormalizedUsageMetric(
            id: "balance",
            label: "余额",
            value: 100,
            unit: .currency,
            presentation: .balance,
            semantic: .balance
        )

        XCTAssertNil(
            MenuBarStyleAutoSwitchEvaluator.percentSnapshot(
                preferences: makePreferences(),
                snapshot: makeSnapshot(metrics: [status, balance]),
                capabilities: []
            )
        )
    }

    // MARK: - 旧数据解码与迁移

    func test旧版自动切换锁存解码为待迁移() throws {
        let preferences = try decode(
            #"{"menuBarStyle":"shortCodePercent","menuBarStyleAutoSwitchCompleted":true,"notificationsEnabled":true,"alertRules":[]}"#
        )

        XCTAssertEqual(preferences.menuBarStyleOwnership, .legacyAutoSwitch)
        XCTAssertEqual(preferences.menuBarStyle, .stacked)
        XCTAssertEqual(preferences.menuBarAutoSwitchThreshold, 80)
    }

    func test旧版手动改回进度条解码为手动接管() throws {
        let preferences = try decode(
            #"{"menuBarStyle":"progressBar","menuBarStyleAutoSwitchCompleted":true,"notificationsEnabled":true,"alertRules":[]}"#
        )

        XCTAssertEqual(preferences.menuBarStyleOwnership, .manual)
    }

    func test旧版关闭锁存但为百分比解码为手动接管() throws {
        let preferences = try decode(
            #"{"menuBarStyle":"shortCodePercent","menuBarStyleAutoSwitchCompleted":false,"notificationsEnabled":true,"alertRules":[]}"#
        )

        XCTAssertEqual(preferences.menuBarStyleOwnership, .manual)
    }

    func test自动切换功能出现前的百分比解码为手动接管() throws {
        let preferences = try decode(
            #"{"menuBarStyle":"shortCodePercent","notificationsEnabled":true,"alertRules":[]}"#
        )

        XCTAssertEqual(preferences.menuBarStyleOwnership, .manual)
    }

    func test旧版普通进度条解码为自动控制() throws {
        let preferences = try decode(
            #"{"menuBarStyle":"progressBar","notificationsEnabled":true,"alertRules":[]}"#
        )

        XCTAssertEqual(preferences.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(preferences.menuBarAutoSwitchThreshold, 80)
    }

    func test新字段解码并保留显示阈值() throws {
        let preferences = try decode(
            #"{"menuBarStyle":"progressBar","menuBarStyleOwnership":"automatic","menuBarAutoSwitchThreshold":65,"notificationsEnabled":true,"alertRules":[]}"#
        )

        XCTAssertEqual(preferences.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(preferences.menuBarAutoSwitchThreshold, 65)
    }

    func test零值阈值可解码且无效阈值回退默认值() throws {
        let zero = try decode(
            #"{"menuBarStyle":"progressBar","menuBarStyleOwnership":"automatic","menuBarAutoSwitchThreshold":0,"notificationsEnabled":true,"alertRules":[]}"#
        )
        let hundred = try decode(
            #"{"menuBarStyle":"progressBar","menuBarStyleOwnership":"automatic","menuBarAutoSwitchThreshold":100,"notificationsEnabled":true,"alertRules":[]}"#
        )

        XCTAssertEqual(zero.menuBarAutoSwitchThreshold, 0)
        XCTAssertEqual(hundred.menuBarAutoSwitchThreshold, 80)
    }

    func test旧锁存低于阈值时迁移回进度条() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .legacyAutoSwitch

        let migrated = MenuBarStyleAutoSwitchEvaluator.migrateLegacyPreferences(
            preferences: preferences,
            current: percentSnapshot(percent: 37)
        )

        XCTAssertEqual(migrated.menuBarStyle, .progressBar)
        XCTAssertEqual(migrated.menuBarStyleOwnership, .automatic)
    }

    func test旧锁存高于阈值时保留百分比() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .legacyAutoSwitch

        let migrated = MenuBarStyleAutoSwitchEvaluator.migrateLegacyPreferences(
            preferences: preferences,
            current: percentSnapshot(percent: 85)
        )

        XCTAssertEqual(migrated.menuBarStyle, .stacked)
        XCTAssertEqual(migrated.menuBarStyleOwnership, .automatic)
    }

    func test旧锁存缺少百分比时保持待迁移() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .legacyAutoSwitch

        let migrated = MenuBarStyleAutoSwitchEvaluator.migrateLegacyPreferences(
            preferences: preferences,
            current: nil
        )

        XCTAssertEqual(migrated.menuBarStyleOwnership, .legacyAutoSwitch)
    }

    func test迁移只执行一次() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .legacyAutoSwitch

        let first = MenuBarStyleAutoSwitchEvaluator.migrateLegacyPreferences(
            preferences: preferences,
            current: percentSnapshot(percent: 37)
        )
        let second = MenuBarStyleAutoSwitchEvaluator.migrateLegacyPreferences(
            preferences: first,
            current: percentSnapshot(percent: 85)
        )

        XCTAssertEqual(first.menuBarStyle, .progressBar)
        XCTAssertEqual(first.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(second, first)
    }

    func test显示阈值默认值可持久化() throws {
        var preferences = CredentialUsagePreferences.defaultValue
        preferences.menuBarAutoSwitchThreshold = 65

        let decoded = try JSONDecoder().decode(
            CredentialUsagePreferences.self,
            from: JSONEncoder().encode(preferences)
        )

        XCTAssertEqual(decoded.menuBarAutoSwitchThreshold, 65)
        XCTAssertEqual(decoded.menuBarStyleOwnership, .automatic)
    }
}

private extension MenuBarStyleAutoSwitchEvaluatorTests {
    func makePreferences(
        threshold: Int = 80,
        alertRules: [MetricAlertRule] = [
            .usedPercent(metricID: "five-hour", isEnabled: true, low: 80, high: 95)
        ]
    ) -> CredentialUsagePreferences {
        CredentialUsagePreferences(
            menuBarMetricID: "five-hour",
            menuBarStyle: .progressBar,
            menuBarStyleOwnership: .automatic,
            menuBarAutoSwitchThreshold: threshold,
            notificationsEnabled: true,
            alertRules: alertRules
        )
    }

    func apply(
        _ preferences: CredentialUsagePreferences,
        previous: MenuBarPercentSnapshot?,
        current: MenuBarPercentSnapshot?
    ) -> CredentialUsagePreferences {
        MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            previous: previous,
            current: current
        )
    }

    func percentSnapshot(
        percent: Double,
        semantic: NormalizedUsageMetricSemantic = .usedQuota,
        metricID: String = "five-hour",
        threshold: Int = 80
    ) -> MenuBarPercentSnapshot? {
        let metric: NormalizedUsageMetric
        switch semantic {
        case .usedQuota:
            metric = NormalizedUsageMetric(
                id: metricID,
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
                id: metricID,
                label: "周",
                used: Decimal(100 - percent),
                limit: 100,
                remaining: Decimal(percent),
                unit: .token,
                presentation: .progress,
                semantic: .remainingQuota
            )
        case .balance:
            metric = NormalizedUsageMetric(
                id: metricID,
                label: "余额",
                value: Decimal(percent),
                unit: .currency,
                presentation: .balance,
                semantic: .balance
            )
        case .status:
            metric = NormalizedUsageMetric(
                id: metricID,
                label: "账户状态",
                unit: .boolean,
                presentation: .status,
                semantic: .status
            )
        case .value:
            metric = NormalizedUsageMetric(
                id: metricID,
                label: "数值",
                value: Decimal(percent),
                unit: .request,
                presentation: .value,
                semantic: .value
            )
        }

        return MenuBarStyleAutoSwitchEvaluator.percentSnapshot(
            preferences: makePreferences(threshold: threshold),
            snapshot: makeSnapshot(metrics: [metric]),
            capabilities: []
        )
    }

    func makeSnapshot(metrics: [NormalizedUsageMetric]) -> UsageSnapshot {
        UsageSnapshot(
            planName: "Coding Plan",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1_000),
            metrics: metrics
        )
    }

    func decode(_ json: String) throws -> CredentialUsagePreferences {
        try JSONDecoder().decode(CredentialUsagePreferences.self, from: Data(json.utf8))
    }
}
