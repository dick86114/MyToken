import SwiftUI

/// 一次聚焦环填充结果：完整点亮的段数，以及最后一段的部分弧角度。
/// 三端（Swift / Kotlin / TypeScript）使用同一套取整与最小弧规则。
struct FocusRingFill: Equatable {
    let fullSegments: Int
    let partialSweepDegrees: Double
}

/// 聚焦环几何：与 Android `UsageRing.kt`、Web `FocusRingGauge.tsx` 的
/// 12 段 270° 仪表保持一致。
enum FocusRingGeometry {
    static let segmentCount = 12
    static let arcStartAngle: Double = 135
    static let arcSweepAngle: Double = 270
    static let segmentSweepAngle: Double = 18.1
    static let segmentGapDegrees: Double = 2.2
    static let bezelRadiusRatio: CGFloat = 31.4 / 64
    static let segmentRadiusRatio: CGFloat = 26 / 64
    static let hubRadiusRatio: CGFloat = 17.2 / 64
    static let segmentStrokeRatio: CGFloat = 6 / 64
    static let hairlineRatio: CGFloat = 0.9 / 64
    static let segmentHighlightRadiusRatio: CGFloat = 27.4 / 64
    static let segmentHighlightSweepAngle: Double = 15.1
    static let segmentHighlightInsetDegrees: Double = 1.5
    /// 非零极小值也要能看到的最小部分弧（与 Android/Web 对齐）。
    static let minimumPartialSweepAngle: Double = 1.5

    /// percent 先 clamp 到 0…100，value = percent / 100 × 12；
    /// full = floor(value) 段全亮，剩余 frac 绘制为下一段的部分弧：
    /// sweep = clamp(frac × 18.1°, 1.5°, 18.1°)。
    /// percent = 0 时不点亮；full = 12 时整环点亮、无部分弧。
    static func fill(percent: Double?) -> FocusRingFill {
        guard let percent, percent.isFinite else {
            return FocusRingFill(fullSegments: 0, partialSweepDegrees: 0)
        }
        let clamped = min(max(percent, 0), 100)
        let value = clamped / 100 * Double(segmentCount)
        let fullSegments = min(max(Int(value.rounded(.down)), 0), segmentCount)
        let fraction = value - Double(fullSegments)
        guard fullSegments < segmentCount, fraction > 0 else {
            return FocusRingFill(fullSegments: fullSegments, partialSweepDegrees: 0)
        }
        let sweep = min(
            max(fraction * segmentSweepAngle, minimumPartialSweepAngle),
            segmentSweepAngle
        )
        return FocusRingFill(fullSegments: fullSegments, partialSweepDegrees: sweep)
    }

    /// 部分段的高光：沿用整段的两端 1.5° 内缩，空间不足时不画。
    static func partialHighlightSweep(partialSweepDegrees: Double) -> Double {
        min(
            max(partialSweepDegrees - 2 * segmentHighlightInsetDegrees, 0),
            segmentHighlightSweepAngle
        )
    }

    static func segmentStartAngle(_ index: Int) -> Double {
        arcStartAngle
            + Double(index) * (arcSweepAngle / Double(segmentCount))
            + segmentGapDegrees
    }

    /// 未点亮连续轨道的终点：最后一个格子的结束角（135 + 270 - 2.2）。
    static var unlitTrackEndAngle: Double {
        arcStartAngle + arcSweepAngle - segmentGapDegrees
    }

    /// 未点亮轨道从「部分弧结束处」开始；percent = 0 时就是第 0 格起点。
    static func unlitTrackStartAngle(fill: FocusRingFill) -> Double {
        segmentStartAngle(fill.fullSegments) + fill.partialSweepDegrees
    }

    /// 未点亮连续轨道画到最后一段结束；full = 12 时不画。
    static func unlitTrackSweep(fill: FocusRingFill) -> Double {
        guard fill.fullSegments < segmentCount else { return 0 }
        return unlitTrackEndAngle - unlitTrackStartAngle(fill: fill)
    }
}

/// 12 段聚焦环，仅负责绘制；数字由调用方叠加，便于设置页复用无数字预览。
struct FocusRingGauge: View {
    let percent: Double?
    let tone: UsageMetricTone
    let size: CGFloat
    /// 低用量区间的主题色；提醒/紧急仍固定琥珀与红。
    let accent: Color

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.appThemeFamily) private var themeFamily

    var body: some View {
        Canvas { context, canvasSize in
            draw(context: &context, canvasSize: canvasSize)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }

    private func draw(context: inout GraphicsContext, canvasSize: CGSize) {
        let side = min(canvasSize.width, canvasSize.height)
        guard side > 0 else { return }
        let center = CGPoint(x: canvasSize.width / 2, y: canvasSize.height / 2)
        let bezelRadius = side * FocusRingGeometry.bezelRadiusRatio
        let segmentRadius = side * FocusRingGeometry.segmentRadiusRatio
        let hubRadius = side * FocusRingGeometry.hubRadiusRatio
        let segmentStroke = side * FocusRingGeometry.segmentStrokeRatio
        let hairline = side * FocusRingGeometry.hairlineRatio
        let highlightRadius = side * FocusRingGeometry.segmentHighlightRadiusRatio

        let metricBackground = CompactPopoverPalette.surface(.metric, colorScheme)
        let cardBackground = CompactPopoverPalette.surface(.card, colorScheme)
        let cardLine = CompactPopoverPalette.cardStroke(colorScheme)

        // 外圈表框：浅底 + 细描边 + 上下两道高光/阴影。
        context.fill(
            Path(ellipseIn: circleRect(center: center, radius: bezelRadius)),
            with: .color(metricBackground)
        )
        context.stroke(
            Path(ellipseIn: circleRect(center: center, radius: bezelRadius)),
            with: .color(cardLine),
            lineWidth: hairline
        )
        context.stroke(
            arcPath(center: center, radius: bezelRadius, start: 200, sweep: 140),
            with: .color(cardBackground.opacity(0.70)),
            style: StrokeStyle(lineWidth: hairline, lineCap: .round)
        )
        context.stroke(
            arcPath(center: center, radius: bezelRadius, start: 22, sweep: 136),
            with: .color(Color.primary.opacity(0.08)),
            style: StrokeStyle(lineWidth: hairline, lineCap: .round)
        )

        let fill = FocusRingGeometry.fill(percent: percent)
        let tickColor = themeFamily.focusRingTrack(dark: colorScheme == .dark).color

        // 未点亮部分画成一条连续浅色弧，从部分弧结束处延伸到最后一个格子结束。
        if fill.fullSegments < FocusRingGeometry.segmentCount {
            context.stroke(
                arcPath(
                    center: center,
                    radius: segmentRadius,
                    start: FocusRingGeometry.unlitTrackStartAngle(fill: fill),
                    sweep: FocusRingGeometry.unlitTrackSweep(fill: fill)
                ),
                with: .color(tickColor),
                style: StrokeStyle(lineWidth: segmentStroke, lineCap: .round)
            )
        }

        for index in 0..<fill.fullSegments {
            let start = FocusRingGeometry.segmentStartAngle(index)
            context.stroke(
                arcPath(
                    center: center,
                    radius: segmentRadius,
                    start: start,
                    sweep: FocusRingGeometry.segmentSweepAngle
                ),
                with: .color(litColor),
                style: StrokeStyle(lineWidth: segmentStroke, lineCap: .round)
            )
            context.stroke(
                arcPath(
                    center: center,
                    radius: highlightRadius,
                    start: start + FocusRingGeometry.segmentHighlightInsetDegrees,
                    sweep: FocusRingGeometry.segmentHighlightSweepAngle
                ),
                with: .color(cardBackground.opacity(0.55)),
                style: StrokeStyle(lineWidth: hairline * 0.9, lineCap: .round)
            )
        }

        // 最后一段按比例部分填充；极小非零值至少保留 1.5° 可见弧。
        if fill.partialSweepDegrees > 0 {
            let start = FocusRingGeometry.segmentStartAngle(fill.fullSegments)
            context.stroke(
                arcPath(
                    center: center,
                    radius: segmentRadius,
                    start: start,
                    sweep: fill.partialSweepDegrees
                ),
                with: .color(litColor),
                style: StrokeStyle(lineWidth: segmentStroke, lineCap: .round)
            )
            let highlightSweep = FocusRingGeometry.partialHighlightSweep(
                partialSweepDegrees: fill.partialSweepDegrees
            )
            if highlightSweep > 0 {
                context.stroke(
                    arcPath(
                        center: center,
                        radius: highlightRadius,
                        start: start + FocusRingGeometry.segmentHighlightInsetDegrees,
                        sweep: highlightSweep
                    ),
                    with: .color(cardBackground.opacity(0.55)),
                    style: StrokeStyle(lineWidth: hairline * 0.9, lineCap: .round)
                )
            }
        }

        // 内圈轴心：卡片底 + 细描边 + 内阴影弧。
        context.fill(
            Path(ellipseIn: circleRect(center: center, radius: hubRadius)),
            with: .color(cardBackground)
        )
        context.stroke(
            Path(ellipseIn: circleRect(center: center, radius: hubRadius)),
            with: .color(cardLine),
            lineWidth: hairline
        )
        context.stroke(
            arcPath(center: center, radius: hubRadius - hairline * 0.6, start: 150, sweep: 240),
            with: .color(Color.primary.opacity(0.10)),
            style: StrokeStyle(lineWidth: hairline * 0.8, lineCap: .round)
        )
    }

    private var litColor: Color {
        switch tone {
        case .normal:
            return accent
        case .warning:
            return CompactPopoverPalette.warningColor
        case .critical:
            return CompactPopoverPalette.criticalColor
        }
    }

    private func circleRect(center: CGPoint, radius: CGFloat) -> CGRect {
        CGRect(
            x: center.x - radius,
            y: center.y - radius,
            width: radius * 2,
            height: radius * 2
        )
    }

    private func arcPath(
        center: CGPoint,
        radius: CGFloat,
        start: Double,
        sweep: Double
    ) -> Path {
        var path = Path()
        path.addArc(
            center: center,
            radius: radius,
            startAngle: .degrees(start),
            endAngle: .degrees(start + sweep),
            clockwise: false
        )
        return path
    }
}
