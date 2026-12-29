import Foundation
import XCTest
@testable import RoutinUsage

final class MenuBarStyleAutoSwitchEvaluatorTests: XCTestCase {
    // MARK: - 阈值跨越

    func testGLMv1低于显示阈值时不切换() {
        let preferences = makePreferences()

        let updated = apply(
            preferences,
            current: percentSnapshot(percent: 37)
        )

        XCTAssertEqual(updated, preferences)
        XCTAssertEqual(updated.menuBarStyle, .progressBar)
        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
    }

    func test用量向上跨过阈值时切换为百分比() {
        let updated = apply(
            makePreferences(),
            current: percentSnapshot(percent: 81)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
    }

    func test等于阈值算跨过() {
        let updated = apply(
            makePreferences(),
            current: percentSnapshot(percent: 80)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test向下移动不会把进度条切换成百分比() {
        let updated = apply(
            makePreferences(),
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
            current: percentSnapshot(percent: 79)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test回落到阈值下方两个百分点边界不恢复进度条() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            current: percentSnapshot(percent: 78)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test回落到阈值下方超过两个百分点恢复进度条() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            current: percentSnapshot(percent: 77)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test已切换后回落到滞回线下恢复进度条() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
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
            current: percentSnapshot(percent: 0)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test低阈值时窗口重置仍能恢复进度条() {
        var preferences = makePreferences(threshold: 1)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            current: percentSnapshot(percent: 0, threshold: 1)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test阈值等于回差时窗口重置仍能恢复进度条() {
        var preferences = makePreferences(threshold: 2)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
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

    func test阈值低于当前用量时评估即切换() {
        let preferences = makePreferences(threshold: 50)

        let updated = apply(
            preferences,
            current: percentSnapshot(percent: 60, threshold: 50)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test阈值调高到当前用量以上时按滞回恢复百分比() {
        var preferences = makePreferences(threshold: 90)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            current: percentSnapshot(percent: 85, threshold: 90)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test阈值调高但当前用量仍在滞回区间内不恢复百分比() {
        var preferences = makePreferences(threshold: 86)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            current: percentSnapshot(percent: 85, threshold: 86)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test剩余配额阈值调高后按新阈值滞回判定() {
        var preferences = makePreferences(threshold: 10)
        preferences.menuBarStyle = .stacked

        let recovered = apply(
            preferences,
            current: percentSnapshot(percent: 15, semantic: .remainingQuota, threshold: 10)
        )
        let stillStacked = apply(
            preferences,
            current: percentSnapshot(percent: 11, semantic: .remainingQuota, threshold: 10)
        )

        XCTAssertEqual(recovered.menuBarStyle, .progressBar)
        XCTAssertEqual(stillStacked.menuBarStyle, .stacked)
    }

    // MARK: - 0% 关闭

    func test显示阈值为零时关闭自动切换() {
        let updated = apply(
            makePreferences(threshold: 0),
            current: percentSnapshot(percent: 81, threshold: 0)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test显示阈值为零时关闭自动恢复() {
        var preferences = makePreferences(threshold: 0)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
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
            current: percentSnapshot(percent: 37)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    // MARK: - 剩余配额方向

    func test剩余配额向上跨过阈值时切换() {
        let updated = apply(
            makePreferences(threshold: 20),
            current: percentSnapshot(percent: 19, semantic: .remainingQuota, threshold: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test剩余配额等于阈值算跨过() {
        let updated = apply(
            makePreferences(threshold: 20),
            current: percentSnapshot(percent: 20, semantic: .remainingQuota, threshold: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test剩余配额回落到滞回线上恢复进度条() {
        var preferences = makePreferences(threshold: 20)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            current: percentSnapshot(percent: 26, semantic: .remainingQuota, threshold: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test剩余配额小幅回升不恢复进度条() {
        var preferences = makePreferences(threshold: 20)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            current: percentSnapshot(percent: 21, semantic: .remainingQuota, threshold: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test高剩余阈值满额时恢复进度条() {
        var preferences = makePreferences(threshold: 99)
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            current: percentSnapshot(percent: 100, semantic: .remainingQuota, threshold: 99)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    // MARK: - 指标缺失/变化 / 首次评估

    func test指标变化时按当前值判定切换() {
        let updated = apply(
            makePreferences(menuBarMetricID: "weekly"),
            current: percentSnapshot(percent: 81, metricID: "weekly", selectedMetricID: "weekly")
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test语义变化时按当前语义判定切换() {
        let updated = apply(
            makePreferences(),
            current: percentSnapshot(percent: 79, semantic: .remainingQuota)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test剩余语义当前值高于阈值时不切换() {
        let updated = apply(
            makePreferences(),
            current: percentSnapshot(percent: 81, semantic: .remainingQuota)
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test缺少当前快照不触发() {
        let updated = apply(
            makePreferences(),
            current: nil
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test缺少当前快照不恢复() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked

        let updated = apply(preferences, current: nil)

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test首次评估当前已达到阈值即切换() {
        let updated = apply(
            makePreferences(),
            current: percentSnapshot(percent: 81)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test首次评估剩余配额当前达到阈值即切换() {
        let updated = apply(
            makePreferences(threshold: 20),
            current: percentSnapshot(percent: 20, semantic: .remainingQuota, threshold: 20)
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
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

    // MARK: - 回退指标不参与判定

    func test所选指标缺失时快照标记为回退() {
        let fallback = percentSnapshot(
            percent: 95,
            metricID: "five-hour",
            selectedMetricID: "monthly"
        )
        let direct = percentSnapshot(
            percent: 95,
            metricID: "monthly",
            selectedMetricID: "monthly"
        )

        XCTAssertEqual(fallback?.metricID, "five-hour")
        XCTAssertEqual(fallback?.isFallback, true)
        XCTAssertEqual(direct?.isFallback, false)
    }

    func test回退指标当前超过阈值时不切换() {
        let updated = apply(
            makePreferences(menuBarMetricID: "monthly"),
            current: percentSnapshot(
                percent: 95,
                metricID: "five-hour",
                selectedMetricID: "monthly"
            )
        )

        XCTAssertEqual(updated.menuBarStyle, .progressBar)
        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
    }

    func test回退指标低于滞回线时不恢复() {
        var preferences = makePreferences(menuBarMetricID: "monthly")
        preferences.menuBarStyle = .stacked

        let updated = apply(
            preferences,
            current: percentSnapshot(
                percent: 20,
                metricID: "five-hour",
                selectedMetricID: "monthly"
            )
        )

        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test旧锁存遇到回退指标时保持待迁移() {
        var preferences = makePreferences(menuBarMetricID: "monthly")
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .legacyAutoSwitch

        let migrated = MenuBarStyleAutoSwitchEvaluator.migrateLegacyPreferences(
            preferences: preferences,
            current: percentSnapshot(
                percent: 37,
                metricID: "five-hour",
                selectedMetricID: "monthly"
            )
        )

        XCTAssertEqual(migrated.menuBarStyle, .stacked)
        XCTAssertEqual(migrated.menuBarStyleOwnership, .legacyAutoSwitch)
    }

    // MARK: - 恢复自动样式入口

    func test恢复自动时当前达到阈值立即切为百分比() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .progressBar
        preferences.menuBarStyleOwnership = .manual

        let updated = MenuBarStyleAutoSwitchEvaluator.enableAutomaticControl(
            preferences: preferences,
            current: percentSnapshot(percent: 85)
        )

        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test恢复自动时当前低于滞回线立即恢复进度条() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .manual

        let updated = MenuBarStyleAutoSwitchEvaluator.enableAutomaticControl(
            preferences: preferences,
            current: percentSnapshot(percent: 20)
        )

        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test恢复自动时当前仍在滞回区间保持百分比() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .manual

        let updated = MenuBarStyleAutoSwitchEvaluator.enableAutomaticControl(
            preferences: preferences,
            current: percentSnapshot(percent: 79)
        )

        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test恢复自动时未达到阈值保持进度条并交还控制权() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .progressBar
        preferences.menuBarStyleOwnership = .manual

        let updated = MenuBarStyleAutoSwitchEvaluator.enableAutomaticControl(
            preferences: preferences,
            current: percentSnapshot(percent: 60)
        )

        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test恢复自动时阈值关闭保留当前样式仅交还控制权() {
        var preferences = makePreferences(threshold: 0)
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .manual

        let updated = MenuBarStyleAutoSwitchEvaluator.enableAutomaticControl(
            preferences: preferences,
            current: percentSnapshot(percent: 20, threshold: 0)
        )

        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(updated.menuBarStyle, .stacked)
    }

    func test恢复自动时缺少当前快照保留当前样式仅交还控制权() {
        var preferences = makePreferences()
        preferences.menuBarStyle = .progressBar
        preferences.menuBarStyleOwnership = .manual

        let updated = MenuBarStyleAutoSwitchEvaluator.enableAutomaticControl(
            preferences: preferences,
            current: nil
        )

        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    func test恢复自动时回退指标不归一化样式() {
        var preferences = makePreferences(menuBarMetricID: "monthly")
        preferences.menuBarStyle = .progressBar
        preferences.menuBarStyleOwnership = .manual

        let updated = MenuBarStyleAutoSwitchEvaluator.enableAutomaticControl(
            preferences: preferences,
            current: percentSnapshot(
                percent: 95,
                metricID: "five-hour",
                selectedMetricID: "monthly"
            )
        )

        XCTAssertEqual(updated.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(updated.menuBarStyle, .progressBar)
    }

    // MARK: - 手动接管提示

    func test手动接管且阈值开启时提示可见() {
        var preferences = makePreferences(threshold: 80)
        preferences.menuBarStyleOwnership = .manual

        XCTAssertTrue(preferences.isAutoSwitchManuallyOverridden)
    }

    func test手动接管但阈值关闭时不提示() {
        var preferences = makePreferences(threshold: 0)
        preferences.menuBarStyleOwnership = .manual

        XCTAssertFalse(preferences.isAutoSwitchManuallyOverridden)
    }

    func test自动控制时不显示手动接管提示() {
        let preferences = makePreferences(threshold: 80)

        XCTAssertFalse(preferences.isAutoSwitchManuallyOverridden)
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
        menuBarMetricID: String? = "five-hour",
        alertRules: [MetricAlertRule] = [
            .usedPercent(metricID: "five-hour", isEnabled: true, low: 80, high: 95)
        ]
    ) -> CredentialUsagePreferences {
        CredentialUsagePreferences(
            menuBarMetricID: menuBarMetricID,
            menuBarStyle: .progressBar,
            menuBarStyleOwnership: .automatic,
            menuBarAutoSwitchThreshold: threshold,
            notificationsEnabled: true,
            alertRules: alertRules
        )
    }

    func apply(
        _ preferences: CredentialUsagePreferences,
        current: MenuBarPercentSnapshot?
    ) -> CredentialUsagePreferences {
        MenuBarStyleAutoSwitchEvaluator.apply(
            preferences: preferences,
            current: current
        )
    }

    func percentSnapshot(
        percent: Double,
        semantic: NormalizedUsageMetricSemantic = .usedQuota,
        metricID: String = "five-hour",
        threshold: Int = 80,
        selectedMetricID: String? = "five-hour"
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
            preferences: makePreferences(threshold: threshold, menuBarMetricID: selectedMetricID),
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
