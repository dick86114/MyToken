import SwiftUI

/// 聚焦环几何：与 Android `UsageRing.kt` 的 12 段 270° 仪表保持一致。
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

    /// 点亮段数 = round(percent / 100 * 12)；非正数不点亮，极小正数至少点亮一段。
    static func litSegments(percent: Double?) -> Int {
        guard let percent, percent.isFinite else { return 0 }
        let clamped = min(max(percent, 0), 100)
        guard clamped > 0 else { return 0 }
        return max(1, Int((clamped / 100 * Double(segmentCount)).rounded()))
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

    /// 未点亮连续轨道从第 litSegments 格的起点画到最后一段结束；满分时不画。
    static func unlitTrackSweep(litSegments: Int) -> Double {
        let clamped = min(max(litSegments, 0), segmentCount)
        guard clamped < segmentCount else { return 0 }
        return unlitTrackEndAngle - segmentStartAngle(clamped)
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

        let litSegments = FocusRingGeometry.litSegments(percent: percent)
        let tickColor = themeFamily.focusRingTrack(dark: colorScheme == .dark).color

        // 未点亮部分画成一条连续浅色弧，不再按 12 格逐段绘制。
        if litSegments < FocusRingGeometry.segmentCount {
            context.stroke(
                arcPath(
                    center: center,
                    radius: segmentRadius,
                    start: FocusRingGeometry.segmentStartAngle(litSegments),
                    sweep: FocusRingGeometry.unlitTrackSweep(litSegments: litSegments)
                ),
                with: .color(tickColor),
                style: StrokeStyle(lineWidth: segmentStroke, lineCap: .round)
            )
        }

        for index in 0..<litSegments {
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
