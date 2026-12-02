import Foundation

/// 一次刷新时菜单栏指标的百分比快照，用来判断「这次刷新是否真的跨过了显示阈值」。
struct MenuBarPercentSnapshot: Equatable, Sendable {
    let metricID: String
    let displayedPercent: Double
    let semantic: NormalizedUsageMetricSemantic
    let numericStyle: MenuBarIndicatorStyle?
    /// 生成该快照时生效的显示阈值；阈值改动本身不触发样式变化。
    let threshold: Int
}

/// 菜单栏样式自动切换策略。
///
/// 与提醒规则完全解耦：只看菜单栏当前指标相邻两次的 `displayedPercent` 是否跨过
/// 凭证自己的 `menuBarAutoSwitchThreshold`。用户手动选过样式后（ownership == .manual）
/// 不再自动切换或恢复。旧版一次性锁存的数据先经过 `migrateLegacyPreferences` 迁移。
enum MenuBarStyleAutoSwitchEvaluator {
    /// 回落恢复的滞回区间（百分点）。阈值附近的小幅抖动不立即切回进度条：
    /// 80% 阈值下 79% 仍保持百分比，低于 78% 才恢复；真正的回落
    /// （如 85% → 20% 或 5 小时窗口重置到 0）仍会恢复。
    static let recoveryMargin: Double = 2

    /// 解析菜单栏当前展示指标及其百分比；非配额指标或没有数据时返回 nil。
    static func percentSnapshot(
        preferences: CredentialUsagePreferences,
        snapshot: UsageSnapshot?,
        capabilities: [UsageMetricCapability]
    ) -> MenuBarPercentSnapshot? {
        guard
            let snapshot,
            let metric = MenuBarMetricResolver.resolve(
                selectedMetricID: preferences.menuBarMetricID,
                metrics: snapshot.normalizedMetrics,
                capabilities: capabilities
            ).metric,
            metric.semantic == .usedQuota || metric.semantic == .remainingQuota,
            let percent = metric.displayedPercent,
            percent.isFinite
        else {
            return nil
        }
        return MenuBarPercentSnapshot(
            metricID: metric.id,
            displayedPercent: percent,
            semantic: metric.semantic,
            numericStyle: MenuBarIndicatorStyle.numericStyle(for: metric),
            threshold: preferences.menuBarAutoSwitchThreshold
        )
    }

    /// 评估一次刷新结果。未触发切换/恢复时原样返回，便于调用方直接写回。
    static func apply(
        preferences: CredentialUsagePreferences,
        previous: MenuBarPercentSnapshot?,
        current: MenuBarPercentSnapshot?
    ) -> CredentialUsagePreferences {
        guard
            preferences.menuBarStyleOwnership == .automatic,
            let previous,
            let current,
            previous.metricID == current.metricID,
            previous.semantic == current.semantic,
            // 阈值本身变化只更新基线，不产生切换或恢复。
            previous.threshold == current.threshold,
            // 0% 表示关闭自动切换。
            current.threshold > 0
        else {
            return preferences
        }

        let threshold = Double(current.threshold)
        var updated = preferences

        if preferences.menuBarStyle == .progressBar {
            guard crossedIntoAutoSwitchRange(
                previous: previous,
                current: current,
                threshold: threshold
            ), let numericStyle = current.numericStyle else {
                return preferences
            }
            updated.menuBarStyle = numericStyle
            return updated
        }

        if preferences.menuBarStyle == .stacked {
            guard crossedOutOfAutoSwitchRange(current: current, threshold: threshold) else {
                return preferences
            }
            updated.menuBarStyle = .progressBar
            return updated
        }

        return preferences
    }

    /// 把旧版「只切一次」的锁存迁移成新语义。
    ///
    /// - 当前百分比低于显示阈值：恢复进度条并转为自动控制；
    /// - 当前百分比仍在阈值及以上：保留百分比，转为自动控制（之后回落到滞回线下会恢复）；
    /// - 拿不到当前百分比：保持 legacyAutoSwitch，等下一次有数据时再迁移。
    /// 迁移后 ownership 不再是 legacyAutoSwitch，因此只会执行一次。
    static func migrateLegacyPreferences(
        preferences: CredentialUsagePreferences,
        current: MenuBarPercentSnapshot?
    ) -> CredentialUsagePreferences {
        guard preferences.menuBarStyleOwnership == .legacyAutoSwitch else {
            return preferences
        }
        guard let current else {
            return preferences
        }

        var updated = preferences
        updated.menuBarStyleOwnership = .automatic
        // 自动切换已关闭时只清掉旧锁存，保留用户当前看到的样式。
        guard current.threshold > 0 else {
            return updated
        }
        if isBelowAutoSwitchRange(
            percent: current.displayedPercent,
            threshold: Double(current.threshold),
            semantic: current.semantic
        ) {
            updated.menuBarStyle = .progressBar
        }
        return updated
    }

    private static func crossedIntoAutoSwitchRange(
        previous: MenuBarPercentSnapshot,
        current: MenuBarPercentSnapshot,
        threshold: Double
    ) -> Bool {
        switch current.semantic {
        case .usedQuota:
            return previous.displayedPercent < threshold
                && current.displayedPercent >= threshold
        case .remainingQuota:
            return previous.displayedPercent > threshold
                && current.displayedPercent <= threshold
        case .balance, .status, .value:
            return false
        }
    }

    private static func crossedOutOfAutoSwitchRange(
        current: MenuBarPercentSnapshot,
        threshold: Double
    ) -> Bool {
        switch current.semantic {
        case .usedQuota:
            // 严格低于“阈值 - 回差”才恢复（80/2 时 78 仍保持，77 恢复）。
            // 低阈值（如 1%）时把恢复线钳到 0，窗口重置到 0 仍然可以恢复。
            let recoveryLine = max(0, threshold - recoveryMargin)
            return current.displayedPercent < recoveryLine
                || (recoveryLine == 0 && current.displayedPercent <= 0)
        case .remainingQuota:
            // 严格高于“阈值 + 回差”才恢复（20/2 时 22 仍保持，23 恢复）。
            // 高阈值（如 99%）时把恢复线钳到 100，满额重置仍然可以恢复。
            let recoveryLine = min(100, threshold + recoveryMargin)
            return current.displayedPercent > recoveryLine
                || (recoveryLine == 100 && current.displayedPercent >= 100)
        case .balance, .status, .value:
            return false
        }
    }

    private static func isBelowAutoSwitchRange(
        percent: Double,
        threshold: Double,
        semantic: NormalizedUsageMetricSemantic
    ) -> Bool {
        switch semantic {
        case .usedQuota:
            return percent < threshold
        case .remainingQuota:
            return percent > threshold
        case .balance, .status, .value:
            return false
        }
    }
}

extension CredentialUsagePreferences {
    /// 用户手动选择菜单栏样式即视为接管，此后不再自动切换或恢复。
    mutating func applyManualMenuBarStyle(_ style: MenuBarIndicatorStyle) {
        menuBarStyle = style
        menuBarStyleOwnership = .manual
    }
}
