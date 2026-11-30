import SwiftUI

/// 12 格刻度进度条的几何与点亮规则，与 Android `UsageSegmentMeter.kt` 对齐。
enum SegmentMeterGeometry {
    static let segmentCount = 12
    /// 连续线条模式可能只有 3pt；刻度条至少 8pt 才能让段距与圆角保持清晰。
    static let minimumHeight: CGFloat = 8
    static let spacing: CGFloat = 1
    static let inset: CGFloat = 2

    static func resolvedHeight(for height: CGFloat) -> CGFloat {
        max(height, minimumHeight)
    }

    /// 点亮格数 = round(percent / 100 * 12)；非正数不点亮，极小正数至少点亮一格。
    static func litSegments(percent: Double?) -> Int {
        guard let percent, percent.isFinite else { return 0 }
        let clamped = min(max(percent, 0), 100)
        guard clamped > 0 else { return 0 }
        return max(1, Int((clamped / 100 * Double(segmentCount)).rounded()))
    }
}

/// 主机面板式分段进度条：12 格、段间留缝、两端圆角。
/// 点亮格跟随当前用量状态色；未点亮格使用主题 accent 42% 叠卡片色。
struct SegmentProgressBar: View {
    let percent: Double?
    let litColor: Color
    let height: CGFloat

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.appThemeFamily) private var themeFamily

    var body: some View {
        let resolvedHeight = SegmentMeterGeometry.resolvedHeight(for: height)
        let litSegments = SegmentMeterGeometry.litSegments(percent: percent)
        let tickColor = themeFamily.gaugeTickColor(dark: colorScheme == .dark).color
        let cornerRadius = resolvedHeight / 2

        HStack(spacing: SegmentMeterGeometry.spacing) {
            ForEach(0..<SegmentMeterGeometry.segmentCount, id: \.self) { index in
                RoundedRectangle(cornerRadius: 1, style: .continuous)
                    .fill(index < litSegments ? litColor : tickColor)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .padding(.horizontal, SegmentMeterGeometry.inset)
        .padding(.vertical, SegmentMeterGeometry.inset)
        .background {
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .fill(Color.primary.opacity(0.08))
        }
        .overlay {
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .strokeBorder(
                    CompactPopoverPalette.cardStroke(colorScheme),
                    lineWidth: 1
                )
        }
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .frame(height: resolvedHeight)
        .accessibilityHidden(true)
    }
}
