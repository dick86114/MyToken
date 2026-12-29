import Foundation

/// 一次刷新时菜单栏指标的百分比快照，用来判断当前指标是否已达到显示阈值。
struct MenuBarPercentSnapshot: Equatable, Sendable {
    let metricID: String
    let displayedPercent: Double
    let semantic: NormalizedUsageMetricSemantic
    let numericStyle: MenuBarIndicatorStyle?
    /// 生成该快照时生效的显示阈值。
    let threshold: Int
    /// 所选指标缺失时解析器是否回退到了其它指标；回退快照不参与自动切换或恢复。
    let isFallback: Bool
}

/// 菜单栏样式自动切换策略。
///
/// 与提醒规则完全解耦：只看菜单栏当前指标的 `displayedPercent` 是否已达到
/// 凭证自己的 `menuBarAutoSwitchThreshold`（已用配额向上达到、剩余配额向下跌到）。
/// 所在快照来自解析器回退（所选指标缺失）时不切换也不恢复。用户手动选过样式后
/// （ownership == .manual）不再自动切换或恢复。旧版一次性锁存的数据先经过
/// `migrateLegacyPreferences` 迁移。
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
        guard let snapshot else {
            return nil
        }
        let resolution = MenuBarMetricResolver.resolve(
            selectedMetricID: preferences.menuBarMetricID,
            metrics: snapshot.normalizedMetrics,
            capabilities: capabilities
        )
        guard
            let metric = resolution.metric,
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
            threshold: preferences.menuBarAutoSwitchThreshold,
            isFallback: resolution.isFallback
        )
    }

    /// 评估一次刷新结果：当前值达到阈值即切换为数字样式，回落到滞回线下再恢复进度条。
    /// 未触发切换/恢复、或当前快照来自回退指标时原样返回，便于调用方直接写回。
    static func apply(
        preferences: CredentialUsagePreferences,
        current: MenuBarPercentSnapshot?
    ) -> CredentialUsagePreferences {
        guard
            preferences.menuBarStyleOwnership == .automatic,
            let current,
            !current.isFallback,
            // 0% 表示关闭自动切换。
            current.threshold > 0
        else {
            return preferences
        }

        let threshold = Double(current.threshold)
        var updated = preferences

        if preferences.menuBarStyle == .progressBar {
            guard isInAutoSwitchRange(current: current, threshold: threshold),
                  let numericStyle = current.numericStyle
            else {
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

    /// 把样式控制权交还给自动切换；若已有可用当前百分比，立即按阈值归一化当前样式。
    /// 阈值关闭、无当前快照或回退快照时仅交还 ownership，保留用户当前看到的样式。
    static func enableAutomaticControl(
        preferences: CredentialUsagePreferences,
        current: MenuBarPercentSnapshot?
    ) -> CredentialUsagePreferences {
        var updated = preferences
        updated.menuBarStyleOwnership = .automatic
        return apply(preferences: updated, current: current)
    }

    /// 把旧版「只切一次」的锁存迁移成新语义。
    ///
    /// - 当前百分比低于显示阈值：恢复进度条并转为自动控制；
    /// - 当前百分比仍在阈值及以上：保留百分比，转为自动控制（之后回落到滞回线下会恢复）；
    /// - 拿不到当前百分比或快照来自回退指标：保持 legacyAutoSwitch，等所选指标可用后再迁移。
    /// 迁移后 ownership 不再是 legacyAutoSwitch，因此只会执行一次。
    static func migrateLegacyPreferences(
        preferences: CredentialUsagePreferences,
        current: MenuBarPercentSnapshot?
    ) -> CredentialUsagePreferences {
        guard preferences.menuBarStyleOwnership == .legacyAutoSwitch else {
            return preferences
        }
        guard let current, !current.isFallback else {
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

    private static func isInAutoSwitchRange(
        current: MenuBarPercentSnapshot,
        threshold: Double
    ) -> Bool {
        switch current.semantic {
        case .usedQuota:
            return current.displayedPercent >= threshold
        case .remainingQuota:
            return current.displayedPercent <= threshold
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
