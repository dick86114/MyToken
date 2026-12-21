import SwiftUI

enum UsageMetricTone: Equatable {
    case normal
    case warning
    case critical
}

/// 量指标在不同页面的排版层级；弹窗完整视图采用设计稿的紧凑规格。
enum UsageMetricsVisualStyle: Equatable {
    case standard
    case popover

    var progressLabelSize: CGFloat {
        switch self {
        case .standard: return 11
        case .popover: return 11
        }
    }

    var valueLabelSize: CGFloat {
        switch self {
        case .standard: return 12
        case .popover: return 11
        }
    }

    var valueSize: CGFloat {
        switch self {
        case .standard: return 14
        case .popover: return 12
        }
    }

    var detailSize: CGFloat {
        switch self {
        case .standard: return 10.5
        case .popover: return 11
        }
    }

    var progressHeight: CGFloat {
        switch self {
        case .standard: return 3
        // 完整模式卡片直接用 3pt：2pt 在浅色/深色外观下都偏细，端头也容易发虚。
        case .popover: return 3
        }
    }

    var columnSpacing: CGFloat {
        switch self {
        case .standard: return 16
        case .popover: return 7
        }
    }

    var rowSpacing: CGFloat {
        switch self {
        case .standard: return 14
        case .popover: return 10
        }
    }

    var balanceAmountSize: CGFloat {
        switch self {
        case .standard: return 20
        case .popover: return 16
        }
    }

    var compactValueLabelSize: CGFloat {
        switch self {
        case .standard: return 10
        case .popover: return 10
        }
    }

    var compactValueSize: CGFloat {
        switch self {
        case .standard: return 14
        case .popover: return 11
        }
    }
}

enum UsageMetricPresentation {
    static func tone(for percent: Double, rules: MenuBarColorRules) -> UsageMetricTone {
        switch MenuBarUsageRisk.level(for: percent, rules: rules) {
        case .normal:
            return .normal
        case .warning:
            return .warning
        case .critical:
            return .critical
        }
    }

    static func color(
        for percent: Double,
        scheme: ColorScheme,
        rules: MenuBarColorRules
    ) -> Color {
        Color(nsColor: rules.color(for: MenuBarUsageRisk.level(for: percent, rules: rules)))
    }

    static func color(for tone: UsageMetricTone, rules: MenuBarColorRules) -> Color {
        let level: MenuBarUsageRisk
        switch tone {
        case .normal: level = .normal
        case .warning: level = .warning
        case .critical: level = .critical
        }
        return Color(nsColor: rules.color(for: level))
    }
    static func clampedPercent(_ percent: Double) -> Double {
        guard percent.isFinite else {
            return 0
        }
        return min(max(percent, 0), 100)
    }

    static func tone(for percent: Double) -> UsageMetricTone {
        switch MenuBarUsageRisk.level(for: percent) {
        case .normal:
            return .normal
        case .warning:
            return .warning
        case .critical:
            return .critical
        }
    }

    static func color(for percent: Double, scheme: ColorScheme) -> Color {
        switch tone(for: percent) {
        case .normal:
            return CompactPopoverPalette.brand(scheme)
        case .warning:
            return CompactPopoverPalette.warningColor
        case .critical:
            return CompactPopoverPalette.criticalColor
        }
    }
}

struct UsageMetricProgressBar: View {
    @Environment(\.menuBarColorRules) private var menuBarColorRules
    @Environment(\.appThemeFamily) private var themeFamily
    @Environment(\.appProgressStyle) private var progressStyle
    @Environment(\.colorScheme) private var colorScheme
    let percent: Double
    let height: CGFloat

    init(percent: Double, height: CGFloat = 6) {
        self.percent = percent
        self.height = height
    }

    init(metric: UsageMetric, height: CGFloat = 6) {
        percent = metric.percent
        self.height = height
    }

    var body: some View {
        Group {
            switch progressStyle {
            case .line:
                lineBar
            case .segment:
                SegmentProgressBar(
                    percent: percent,
                    litColor: litColor,
                    height: height
                )
            }
        }
        .accessibilityHidden(true)
    }

    private var litColor: Color {
        CompactPopoverPalette.statusColor(
            for: UsageMetricPresentation.tone(
                for: percent,
                rules: menuBarColorRules
            ),
            colorScheme,
            theme: themeFamily
        )
    }

    private var lineBar: some View {
        GeometryReader { geometry in
            let clampedPercent = UsageMetricPresentation.clampedPercent(percent)
            ZStack(alignment: .leading) {
                Capsule()
                    .fill(Color.primary.opacity(0.12))
                Capsule()
                    .fill(litColor)
                    .frame(
                        width: max(
                            // 极小占比保留一个完整端头，圆角半径始终是厚度的一半。
                            clampedPercent == 0 ? 0 : height,
                            geometry.size.width * clampedPercent / 100
                        )
                    )
            }
        }
        .frame(height: height)
    }
}

private struct MenuBarColorRulesKey: EnvironmentKey {
    static let defaultValue: MenuBarColorRules = .standard
}

extension EnvironmentValues {
    var menuBarColorRules: MenuBarColorRules {
        get { self[MenuBarColorRulesKey.self] }
        set { self[MenuBarColorRulesKey.self] = newValue }
    }
}

enum ProviderTheme {
    static func accentColor(for providerID: ProviderID) -> Color {
        switch providerID {
        case .routin:
            return .blue
        case .deepseek:
            return .indigo
        case .glm:
            return .green
        case .volcengine:
            return .orange
        case .newAPI:
            return .purple
        case .commandCode:
            return .teal
        case .xiaomi:
            return .pink
        case .opencode:
            return Color(red: 0.80, green: 0.91, blue: 0.20)
        case .stepfun:
            return Color(red: 0.08, green: 0.24, blue: 0.70)
        case .minimax:
            // MiniMax 官方品牌色 #E2167E。
            return Color(red: 0.886, green: 0.086, blue: 0.494)
        case .opendesign:
            // OpenDesign 官方品牌色 #26251E（取自 docs/brand/opendesign.png 主导色）。
            return Color(red: 38.0 / 255.0, green: 37.0 / 255.0, blue: 30.0 / 255.0)
        case .grsai:
            // Grsai 黑色标志配暖棕金主题色，和其余供应商色保持可辨识间距。
            return Color(red: 0.72, green: 0.42, blue: 0.12)
        }
    }

    static func background(for providerID: ProviderID) -> Color {
        accentColor(for: providerID).opacity(0.10)
    }

    static func borderColor(for providerID: ProviderID) -> Color {
        accentColor(for: providerID).opacity(0.18)
    }
}
