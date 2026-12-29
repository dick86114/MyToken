import Foundation

/// 菜单栏样式的控制权。把「自动切换」和「用户手动选择」明确分开，
/// 避免旧版一次性锁存后无法判断样式是自动还是手动造成的。
enum MenuBarStyleOwnership: String, Codable, Equatable, Sendable {
    /// App 可以根据用量跨越自动切换/恢复样式。
    case automatic
    /// 用户手动选过样式，之后永不自动改动。
    case manual
    /// 旧版自动切换留下的锁存（menuBarStyleAutoSwitchCompleted = true 且样式为百分比）。
    /// 仅用于解码升级前的数据；拿到当前百分比后由迁移逻辑转成 automatic。
    case legacyAutoSwitch
}

struct CredentialUsagePreferences: Codable, Equatable, Sendable {
    var menuBarMetricID: String?
    var menuBarStyle: MenuBarIndicatorStyle
    /// 菜单栏样式的控制权；旧数据由 `init(from:)` 推断。
    var menuBarStyleOwnership: MenuBarStyleOwnership
    /// 菜单栏展示指标达到该百分比时自动切换为数字样式。与提醒设置完全独立。
    /// `0` 表示关闭自动切换。
    var menuBarAutoSwitchThreshold: Int
    var notificationsEnabled: Bool
    var alertRules: [MetricAlertRule]

    static let defaultMenuBarAutoSwitchThreshold = 80
    static let menuBarAutoSwitchThresholdRange = 0...99

    /// 手动样式接管且阈值开启时，自动阈值当前不生效，界面需要给出明确提示与恢复自动入口。
    var isAutoSwitchManuallyOverridden: Bool {
        menuBarStyleOwnership == .manual && menuBarAutoSwitchThreshold > 0
    }

    static let defaultValue = Self(
        menuBarMetricID: nil,
        menuBarStyle: .progressBar,
        menuBarStyleOwnership: .automatic,
        menuBarAutoSwitchThreshold: defaultMenuBarAutoSwitchThreshold,
        notificationsEnabled: true,
        alertRules: []
    )

    private enum CodingKeys: String, CodingKey {
        case menuBarMetricID
        case menuBarStyle
        case menuBarStyleOwnership
        case menuBarAutoSwitchThreshold
        /// 仅用于读取旧版本数据，新数据不再写入。
        case menuBarStyleAutoSwitchCompleted
        case notificationsEnabled
        case alertRules
    }

    init(
        menuBarMetricID: String? = nil,
        menuBarStyle: MenuBarIndicatorStyle = .progressBar,
        menuBarStyleOwnership: MenuBarStyleOwnership = .automatic,
        menuBarAutoSwitchThreshold: Int = defaultMenuBarAutoSwitchThreshold,
        notificationsEnabled: Bool = true,
        alertRules: [MetricAlertRule] = []
    ) {
        self.menuBarMetricID = menuBarMetricID
        self.menuBarStyle = menuBarStyle
        self.menuBarStyleOwnership = menuBarStyleOwnership
        self.menuBarAutoSwitchThreshold = Self.normalizedMenuBarAutoSwitchThreshold(
            menuBarAutoSwitchThreshold
        )
        self.notificationsEnabled = notificationsEnabled
        self.alertRules = alertRules
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        menuBarMetricID = try container.decodeIfPresent(String.self, forKey: .menuBarMetricID)
        let style = try container.decodeIfPresent(
            MenuBarIndicatorStyle.self,
            forKey: .menuBarStyle
        ) ?? .progressBar
        menuBarStyle = style
        menuBarAutoSwitchThreshold = Self.normalizedMenuBarAutoSwitchThreshold(
            try container.decodeIfPresent(
                Int.self,
                forKey: .menuBarAutoSwitchThreshold
            ) ?? Self.defaultMenuBarAutoSwitchThreshold
        )
        if let rawOwnership = try container.decodeIfPresent(
            String.self,
            forKey: .menuBarStyleOwnership
        ), let ownership = MenuBarStyleOwnership(rawValue: rawOwnership) {
            menuBarStyleOwnership = ownership
        } else {
            menuBarStyleOwnership = Self.legacyOwnership(
                style: style,
                legacyCompleted: try container.decodeIfPresent(
                    Bool.self,
                    forKey: .menuBarStyleAutoSwitchCompleted
                )
            )
        }
        notificationsEnabled = try container.decode(
            Bool.self,
            forKey: .notificationsEnabled
        )
        alertRules = try container.decode(
            [MetricAlertRule].self,
            forKey: .alertRules
        )
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encodeIfPresent(menuBarMetricID, forKey: .menuBarMetricID)
        try container.encode(menuBarStyle, forKey: .menuBarStyle)
        try container.encode(menuBarStyleOwnership, forKey: .menuBarStyleOwnership)
        try container.encode(menuBarAutoSwitchThreshold, forKey: .menuBarAutoSwitchThreshold)
        try container.encode(notificationsEnabled, forKey: .notificationsEnabled)
        try container.encode(alertRules, forKey: .alertRules)
    }

    static func normalizedMenuBarAutoSwitchThreshold(_ value: Int) -> Int {
        menuBarAutoSwitchThresholdRange.contains(value)
            ? value
            : defaultMenuBarAutoSwitchThreshold
    }

    private static func legacyOwnership(
        style: MenuBarIndicatorStyle,
        legacyCompleted: Bool?
    ) -> MenuBarStyleOwnership {
        if legacyCompleted == true {
            // 旧版自动切换总会把 completed 置为 true；用户手动选百分比也会置 true。
            // 升级时先视为旧锁存，拿到当前百分比后再决定是否恢复进度条。
            return style == .stacked ? .legacyAutoSwitch : .manual
        }
        if legacyCompleted == false {
            // 自动切换一定同时写 completed = true，因此 false + 百分比只可能是手动选择。
            return style == .stacked ? .manual : .automatic
        }
        // 旧版没有锁存字段：百分比只可能是用户在自动切换功能出现前手动选的。
        return style == .stacked ? .manual : .automatic
    }
}

/// 阈值控件的手动接管提示模型：集中文案与显示条件，避免视图与测试口径漂移。
struct MenuBarAutoSwitchManualOverrideNotice: Equatable, Sendable {
    /// 手动样式接管时阈值 popover、help 与 accessibilityHint 的提示文案。
    static let message = "手动样式已接管，自动阈值未生效"
    static let restoreButtonTitle = "恢复自动"
    static let defaultHelp = "达到阈值自动切换为百分比样式，0% 关闭"

    let text: String

    /// 仅手动接管、阈值开启且指标支持自动切换时提示；非百分比指标不显示，避免误导。
    static func make(
        preferences: CredentialUsagePreferences,
        supportsAutomaticStyle: Bool
    ) -> Self? {
        guard supportsAutomaticStyle, preferences.isAutoSwitchManuallyOverridden else {
            return nil
        }
        return Self(text: message)
    }
}

enum MetricAlertValueSource: String, Codable, Equatable, Sendable {
    case usedPercent
    case remainingPercent
    case absoluteValue
    case healthState
}

enum MetricAlertComparator: String, Codable, Equatable, Sendable {
    case greaterThanOrEqual
    case lessThanOrEqual
    case becomesUnhealthy
}

struct MetricAlertThreshold: Codable, Equatable, Sendable {
    var level: AlertLevel
    var value: Decimal?
}

struct MetricAlertRule: Codable, Equatable, Identifiable, Sendable {
    var id: String
    var metricID: String
    var isEnabled: Bool
    var valueSource: MetricAlertValueSource
    var comparator: MetricAlertComparator
    var thresholds: [MetricAlertThreshold]
    var currencyCode: String?

    static func ruleID(metricID: String, valueSource: MetricAlertValueSource) -> String {
        "\(metricID):\(valueSource.rawValue)"
    }
}

extension MetricAlertRule {
    static func usedPercent(
        metricID: String,
        isEnabled: Bool,
        low: Decimal,
        high: Decimal
    ) -> Self {
        Self(
            id: ruleID(metricID: metricID, valueSource: .usedPercent),
            metricID: metricID,
            isEnabled: isEnabled,
            valueSource: .usedPercent,
            comparator: .greaterThanOrEqual,
            thresholds: percentThresholds(low: low, high: high),
            currencyCode: nil
        )
    }

    static func remainingPercent(
        metricID: String,
        isEnabled: Bool,
        low: Decimal,
        high: Decimal
    ) -> Self {
        Self(
            id: ruleID(metricID: metricID, valueSource: .remainingPercent),
            metricID: metricID,
            isEnabled: isEnabled,
            valueSource: .remainingPercent,
            comparator: .lessThanOrEqual,
            thresholds: percentThresholds(low: low, high: high),
            currencyCode: nil
        )
    }

    static func absoluteValue(
        metricID: String,
        isEnabled: Bool,
        threshold: Decimal,
        currencyCode: String
    ) -> Self {
        Self(
            id: ruleID(metricID: metricID, valueSource: .absoluteValue),
            metricID: metricID,
            isEnabled: isEnabled,
            valueSource: .absoluteValue,
            comparator: .lessThanOrEqual,
            thresholds: [MetricAlertThreshold(level: .low, value: threshold)],
            currencyCode: currencyCode
        )
    }

    static func unhealthyState(metricID: String, isEnabled: Bool) -> Self {
        Self(
            id: ruleID(metricID: metricID, valueSource: .healthState),
            metricID: metricID,
            isEnabled: isEnabled,
            valueSource: .healthState,
            comparator: .becomesUnhealthy,
            thresholds: [],
            currencyCode: nil
        )
    }

    private static func percentThresholds(
        low: Decimal,
        high: Decimal
    ) -> [MetricAlertThreshold] {
        [
            MetricAlertThreshold(level: .low, value: low),
            MetricAlertThreshold(level: .high, value: high)
        ]
    }
}
