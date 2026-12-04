import SwiftUI

/// 一次刻度条填充结果：完整点亮的格数，以及最后一格按比例填充的宽度占比。
/// 与聚焦环 `FocusRingFill` 使用同一套「前 N 格全亮 + 最后一格按比例」规则。
struct SegmentMeterFill: Equatable {
    let fullSegments: Int
    /// 最后一格的填充比例（0…1）；没有部分格时为 0。
    let partialFraction: Double

    var hasPartialSegment: Bool { partialFraction > 0 }

    /// 保持轨道色的格数：既未全亮、也不是部分格。
    var trackSegments: Int {
        SegmentMeterGeometry.segmentCount
            - fullSegments
            - (hasPartialSegment ? 1 : 0)
    }
}

/// 12 格刻度进度条的几何与点亮规则，与 Android `UsageSegmentMeter.kt` 对齐。
enum SegmentMeterGeometry {
    static let segmentCount = 12
    /// 连续线条模式可能只有 3pt；刻度条至少 8pt 才能让段距与圆角保持清晰。
    static let minimumHeight: CGFloat = 8
    static let spacing: CGFloat = 1
    static let inset: CGFloat = 2
    /// 非零极小值也要能看到的最小部分格，对应聚焦环 1.5° / 18.1° ≈ 8.3%。
    static let minimumPartialFraction: Double = 0.083

    static func resolvedHeight(for height: CGFloat) -> CGFloat {
        max(height, minimumHeight)
    }

    /// percent 先 clamp 到 0…100，value = percent / 100 × 12；
    /// full = floor(value) 格全亮，剩余 frac 作为下一格（0 基下标 full）的部分填充：
    /// fraction = clamp(frac, 8.3%, 100%)。
    /// percent = 0 时不点亮；full = 12 时整条点亮、无部分格。
    static func fill(percent: Double?) -> SegmentMeterFill {
        guard let percent, percent.isFinite else {
            return SegmentMeterFill(fullSegments: 0, partialFraction: 0)
        }
        let clamped = min(max(percent, 0), 100)
        let value = clamped / 100 * Double(segmentCount)
        let fullSegments = min(max(Int(value.rounded(.down)), 0), segmentCount)
        guard fullSegments < segmentCount else {
            return SegmentMeterFill(fullSegments: segmentCount, partialFraction: 0)
        }
        let fraction = value - Double(fullSegments)
        guard fraction > 0 else {
            return SegmentMeterFill(fullSegments: fullSegments, partialFraction: 0)
        }
        let partial = min(max(fraction, minimumPartialFraction), 1)
        return SegmentMeterFill(fullSegments: fullSegments, partialFraction: partial)
    }
}

/// 主机面板式分段进度条：12 格、段间留缝、两端圆角。
/// 前 N 格整格点亮，最后一格在格子内部按比例填充；极小非零值保留最小可见宽度。
/// 点亮格跟随当前用量状态色；未点亮格使用主题 accent 42% 叠卡片色。
struct SegmentProgressBar: View {
    let percent: Double?
    let litColor: Color
    let height: CGFloat

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.appThemeFamily) private var themeFamily

    var body: some View {
        let resolvedHeight = SegmentMeterGeometry.resolvedHeight(for: height)
        let fill = SegmentMeterGeometry.fill(percent: percent)
        let tickColor = themeFamily.gaugeTickColor(dark: colorScheme == .dark).color
        let cornerRadius = resolvedHeight / 2

        HStack(spacing: SegmentMeterGeometry.spacing) {
            ForEach(0..<SegmentMeterGeometry.segmentCount, id: \.self) { index in
                cell(
                    at: index,
                    fill: fill,
                    litColor: litColor,
                    tickColor: tickColor
                )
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

    /// 单格：轨道色打底，点亮部分从左侧按比例填充，并裁切在格子圆角内。
    private func cell(
        at index: Int,
        fill: SegmentMeterFill,
        litColor: Color,
        tickColor: Color
    ) -> some View {
        let fraction: Double
        if index < fill.fullSegments {
            fraction = 1
        } else if index == fill.fullSegments {
            fraction = fill.partialFraction
        } else {
            fraction = 0
        }

        return GeometryReader { geometry in
            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: 1, style: .continuous)
                    .fill(tickColor)
                if fraction > 0 {
                    Rectangle()
                        .fill(litColor)
                        .frame(width: geometry.size.width * fraction)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 1, style: .continuous))
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}
