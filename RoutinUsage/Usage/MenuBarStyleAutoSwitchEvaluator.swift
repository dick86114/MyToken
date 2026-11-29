import Foundation

/// 一次刷新时菜单栏指标的健康快照，用来判断「从正常跨入告警」。
struct MenuBarHealthSnapshot: Equatable, Sendable {
    let metricID: String
    let state: UsageMetricHealthState
    let numericStyle: MenuBarIndicatorStyle?
}

/// 菜单栏样式自动切换策略。
///
/// 凭证用量从「正常」跨入提醒区间时，如果该凭证的菜单栏样式仍是进度条，
/// 就换成更精确的数字/百分比样式。每个凭证只自动切换一次；用户手动改过样式后
/// 视为接管，之后不再自动切换。
enum MenuBarStyleAutoSwitchEvaluator {
    /// 解析菜单栏当前展示指标的健康状态；非百分比指标或没有数据时返回 nil。
    static func healthSnapshot(
        preferences: CredentialUsagePreferences,
        snapshot: UsageSnapshot?,
        capabilities: [UsageMetricCapability]
    ) -> MenuBarHealthSnapshot? {
        guard
            let snapshot,
            let metric = MenuBarMetricResolver.resolve(
                selectedMetricID: preferences.menuBarMetricID,
                metrics: snapshot.normalizedMetrics,
                capabilities: capabilities
            ).metric,
            let state = healthState(for: metric, rules: preferences.alertRules)
        else {
            return nil
        }
        return MenuBarHealthSnapshot(
            metricID: metric.id,
            state: state,
            numericStyle: MenuBarIndicatorStyle.numericStyle(for: metric)
        )
    }

    /// 评估一次刷新结果。未触发切换时原样返回，便于调用方直接写回。
    static func apply(
        preferences: CredentialUsagePreferences,
        previousHealth: MenuBarHealthSnapshot?,
        currentHealth: MenuBarHealthSnapshot?
    ) -> CredentialUsagePreferences {
        guard
            !preferences.menuBarStyleAutoSwitchCompleted,
            preferences.menuBarStyle == .progressBar,
            let previousHealth,
            let currentHealth,
            previousHealth.metricID == currentHealth.metricID,
            previousHealth.state == .normal,
            currentHealth.state == .warning || currentHealth.state == .critical,
            let numericStyle = currentHealth.numericStyle
        else {
            return preferences
        }

        var updated = preferences
        updated.menuBarStyle = numericStyle
        updated.menuBarStyleAutoSwitchCompleted = true
        return updated
    }

    /// 百分比型指标在凭证自定义提醒规则下的健康状态；非百分比指标返回 nil。
    static func healthState(
        for metric: NormalizedUsageMetric,
        rules: [MetricAlertRule]
    ) -> UsageMetricHealthState? {
        guard
            metric.semantic == .usedQuota || metric.semantic == .remainingQuota,
            let percent = metric.displayedPercent
        else {
            return nil
        }

        let valueSource: MetricAlertValueSource = metric.semantic == .usedQuota
            ? .usedPercent
            : .remainingPercent
        if let rule = rules.first(where: {
            $0.metricID == metric.id && $0.valueSource == valueSource
        }) {
            return healthState(for: percent, rule: rule)
        }

        switch metric.healthState {
        case .normal, .warning, .critical:
            return metric.healthState
        default:
            break
        }
        guard let usedPercent = usedPercent(for: metric) else {
            return .normal
        }
        switch UsageHealthThresholds.healthState(forUsedPercent: usedPercent) {
        case .warning:
            return .warning
        case .critical:
            return .critical
        default:
            return .normal
        }
    }

    private static func healthState(
        for percent: Double,
        rule: MetricAlertRule
    ) -> UsageMetricHealthState {
        guard percent.isFinite else {
            return .normal
        }

        var highest: UsageMetricHealthState = .normal
        for threshold in rule.thresholds {
            guard let value = threshold.value else {
                continue
            }
            let target = NSDecimalNumber(decimal: value).doubleValue
            let isMatched: Bool
            switch rule.valueSource {
            case .usedPercent:
                isMatched = percent >= target
            case .remainingPercent:
                isMatched = percent <= target
            case .absoluteValue, .healthState:
                isMatched = false
            }
            guard isMatched else {
                continue
            }
            switch threshold.level {
            case .low:
                if highest == .normal {
                    highest = .warning
                }
            case .high:
                highest = .critical
            }
        }
        return highest
    }

    private static func usedPercent(for metric: NormalizedUsageMetric) -> Double? {
        guard let limit = metric.limit, limit > 0 else {
            return nil
        }
        let amount: Decimal
        if let used = metric.used {
            amount = used
        } else if metric.semantic == .remainingQuota, let remaining = metric.remaining {
            amount = limit - remaining
        } else {
            return nil
        }
        return NSDecimalNumber(decimal: amount)
            .dividing(by: NSDecimalNumber(decimal: limit))
            .multiplying(by: 100)
            .doubleValue
    }
}

extension CredentialUsagePreferences {
    /// 用户手动选择菜单栏样式即视为接管，此后不再自动切换。
    mutating func applyManualMenuBarStyle(_ style: MenuBarIndicatorStyle) {
        menuBarStyle = style
        menuBarStyleAutoSwitchCompleted = true
    }
}
