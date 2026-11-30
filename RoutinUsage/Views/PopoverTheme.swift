import SwiftUI

// MARK: - 主题环境注入

private struct AppThemeFamilyKey: EnvironmentKey {
    static let defaultValue: AppThemeFamily = .standard
}

private struct AppRingStyleKey: EnvironmentKey {
    static let defaultValue: AppRingStyle = .focus
}

private struct AppDecorationKey: EnvironmentKey {
    static let defaultValue: AppDecoration = .guilloche
}

private struct AppProgressStyleKey: EnvironmentKey {
    static let defaultValue: AppProgressStyle = .line
}

extension EnvironmentValues {
    var appThemeFamily: AppThemeFamily {
        get { self[AppThemeFamilyKey.self] }
        set { self[AppThemeFamilyKey.self] = newValue }
    }

    var appRingStyle: AppRingStyle {
        get { self[AppRingStyleKey.self] }
        set { self[AppRingStyleKey.self] = newValue }
    }

    var appDecoration: AppDecoration {
        get { self[AppDecorationKey.self] }
        set { self[AppDecorationKey.self] = newValue }
    }

    var appProgressStyle: AppProgressStyle {
        get { self[AppProgressStyleKey.self] }
        set { self[AppProgressStyleKey.self] = newValue }
    }
}

/// 票头文字/控件的主题色。
struct PopoverBandStyle {
    let palette: AppThemePalette

    var ink: Color { palette.ink.color }
    var sub: Color { palette.sub.color }
    var pill: Color { palette.pill.color }
    var solid: Color { palette.solid.color }
    var accent: Color { palette.accent.color }
    var stroke: Color { palette.ink.color.opacity(0.12) }
}

extension AppThemeFamily {
    func bandStyle(dark: Bool) -> PopoverBandStyle {
        PopoverBandStyle(palette: palette(dark: dark))
    }
}

// MARK: - 弹窗 wash 背景

/// 整条弹窗使用一张主题 wash：顶部实色渐变到底部中性色。
/// 非降低透明度时叠加系统材质模糊，wash 以 80% 不透明度覆盖，让壁纸隐约透出。
private struct ThemePopoverBackgroundModifier: ViewModifier {
    let family: AppThemeFamily

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    @ViewBuilder
    func body(content: Content) -> some View {
        let palette = family.palette(dark: colorScheme == .dark)

        if reduceTransparency {
            content
                .background {
                    palette.wash.verticalGradient
                        .ignoresSafeArea()
                }
        } else {
            content
                .background {
                    palette.wash.verticalGradient
                        .opacity(0.8)
                        .ignoresSafeArea()
                }
                .background {
                    Rectangle()
                        .fill(.regularMaterial)
                        .ignoresSafeArea()
                }
        }
    }
}

extension View {
    func themePopoverBackground(_ family: AppThemeFamily) -> some View {
        modifier(ThemePopoverBackgroundModifier(family: family))
    }
}

// MARK: - 票头装饰

/// 票头装饰。几何按固定基准（432 × 140）等比缩放并锚定到边缘/角落，
/// 描边宽度保持屏幕常量，避免被不同宽高拉伸变形或冲淡。
struct HeaderDecorationView: View {
    let decoration: AppDecoration
    let palette: AppThemePalette

    var body: some View {
        Canvas { context, size in
            guard size.width > 1, size.height > 1 else { return }
            let stroke = palette.decorationStroke.color
            let fill = palette.decorationFill.color

            switch decoration {
            case .none:
                break
            case .guilloche:
                drawGuilloche(context: &context, size: size, stroke: stroke)
            case .aurora:
                drawAurora(context: &context, size: size)
            case .facet:
                drawFacet(context: &context, size: size, stroke: stroke, fill: fill)
            case .contour:
                drawContour(context: &context, size: size, stroke: stroke, fill: fill)
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    // MARK: 票券

    private func drawGuilloche(
        context: inout GraphicsContext,
        size: CGSize,
        stroke: Color
    ) {
        let width = size.width
        let height = size.height

        // 竖向齿孔线固定距右边缘一段距离；点距与点半径不随视图缩放。
        let inset = min(88, width * 0.32)
        let lineX = width - inset
        let dotRadius: CGFloat = 1.2
        var y: CGFloat = 14
        while y < height - 8 {
            context.fill(
                Path(ellipseIn: CGRect(
                    x: lineX - dotRadius,
                    y: y - dotRadius,
                    width: dotRadius * 2,
                    height: dotRadius * 2
                )),
                with: .color(stroke)
            )
            y += 9
        }

        // 右下角同心弧：半径按统一比例缩放，保持正圆；描边不缩放。
        let radiusScale = max(0.18, min(height / 140, width / 260))
        let center = CGPoint(x: width - 4, y: height - 4)
        drawCircle(
            context: &context,
            center: center,
            radius: 46 * radiusScale,
            lineWidth: 0.9,
            dash: [3, 5],
            color: stroke
        )
        drawCircle(
            context: &context,
            center: center,
            radius: 66 * radiusScale,
            lineWidth: 0.75,
            color: stroke
        )
        drawCircle(
            context: &context,
            center: center,
            radius: 86 * radiusScale,
            lineWidth: 0.6,
            color: stroke.opacity(0.7)
        )
    }

    private func drawCircle(
        context: inout GraphicsContext,
        center: CGPoint,
        radius: CGFloat,
        lineWidth: CGFloat,
        dash: [CGFloat] = [],
        color: Color
    ) {
        guard radius > 0 else { return }
        var path = Path()
        path.addArc(
            center: center,
            radius: radius,
            startAngle: .degrees(0),
            endAngle: .degrees(360),
            clockwise: false
        )
        context.stroke(
            path,
            with: .color(color),
            style: StrokeStyle(lineWidth: lineWidth, lineCap: .round, dash: dash)
        )
    }

    // MARK: 极光

    private func drawAurora(context: inout GraphicsContext, size: CGSize) {
        let rect = Path(CGRect(origin: .zero, size: size))
        let glowA = palette.decorationGlowA.color
        let glowB = palette.decorationGlowB.color

        // 右上柔光：明确的右上 → 左下方向。
        let topGlow = Gradient(stops: [
            Gradient.Stop(color: glowA, location: 0),
            Gradient.Stop(color: glowB.opacity(0.55), location: 0.45),
            Gradient.Stop(color: glowB.opacity(0), location: 1)
        ])
        context.fill(
            rect,
            with: .radialGradient(
                topGlow,
                center: CGPoint(x: size.width * 0.88, y: -size.height * 0.08),
                startRadius: 0,
                endRadius: max(size.width * 0.85, size.height * 1.2)
            )
        )

        // 左下极淡回光。
        let bottomGlow = Gradient(stops: [
            Gradient.Stop(color: glowB.opacity(0.75), location: 0),
            Gradient.Stop(color: glowB.opacity(0), location: 1)
        ])
        context.fill(
            rect,
            with: .radialGradient(
                bottomGlow,
                center: CGPoint(x: 0, y: size.height * 1.05),
                startRadius: 0,
                endRadius: max(size.width * 0.55, size.height * 0.9)
            )
        )

        // 顶部高光。
        let sheenHeight = min(24, size.height * 0.35)
        let sheen = Gradient(stops: [
            Gradient.Stop(color: Color.white.opacity(0.22), location: 0),
            Gradient.Stop(color: Color.white.opacity(0.02), location: 1)
        ])
        context.fill(
            Path(CGRect(x: 0, y: 0, width: size.width, height: sheenHeight)),
            with: .linearGradient(
                sheen,
                startPoint: .zero,
                endPoint: CGPoint(x: 0, y: sheenHeight)
            )
        )

        // 一条很淡的斜向光带，强化极光方向。
        let band = Gradient(stops: [
            Gradient.Stop(color: glowA.opacity(0.45), location: 0),
            Gradient.Stop(color: glowA.opacity(0), location: 1)
        ])
        context.fill(
            rect,
            with: .linearGradient(
                band,
                startPoint: CGPoint(x: size.width, y: 0),
                endPoint: CGPoint(x: size.width * 0.45, y: size.height)
            )
        )
    }

    // MARK: 几何切面

    private func drawFacet(
        context: inout GraphicsContext,
        size: CGSize,
        stroke: Color,
        fill: Color
    ) {
        // 以 432 × 140 为基准等比缩放，右/下边缘锚定，窄预览时向左裁切而非压扁。
        let scale = min(max(size.height / 140, 0.24), 1.4)
        let originX = size.width - 432 * scale
        let originY = size.height - 140 * scale

        func point(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: originX + x * scale, y: originY + y * scale)
        }

        var firstFacet = Path()
        firstFacet.move(to: point(181, 0))
        firstFacet.addLine(to: point(432, 0))
        firstFacet.addLine(to: point(432, 140))
        firstFacet.addLine(to: point(268, 140))
        firstFacet.closeSubpath()
        context.fill(firstFacet, with: .color(fill))
        context.fill(firstFacet, with: .color(stroke.opacity(0.06)))

        var secondFacet = Path()
        secondFacet.move(to: point(337, 0))
        secondFacet.addLine(to: point(432, 0))
        secondFacet.addLine(to: point(432, 140))
        secondFacet.addLine(to: point(397, 140))
        secondFacet.closeSubpath()
        context.fill(secondFacet, with: .color(fill.opacity(0.9)))
        context.fill(secondFacet, with: .color(stroke.opacity(0.05)))

        var firstEdge = Path()
        firstEdge.move(to: point(181, 0))
        firstEdge.addLine(to: point(268, 140))
        context.stroke(firstEdge, with: .color(stroke), lineWidth: 1.1)

        var secondEdge = Path()
        secondEdge.move(to: point(337, 0))
        secondEdge.addLine(to: point(397, 140))
        context.stroke(secondEdge, with: .color(stroke.opacity(0.8)), lineWidth: 0.9)

        // 右下角 MT 线标，尺寸与描边保持常量。
        func glyph(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            point(348 + x * 1.25, 74 + y * 1.25)
        }

        var mountain = Path()
        mountain.move(to: glyph(4, 52))
        mountain.addLine(to: glyph(14, 14))
        mountain.addLine(to: glyph(26, 36))
        mountain.addLine(to: glyph(38, 14))
        mountain.addLine(to: glyph(46, 52))

        var tee = Path()
        tee.move(to: glyph(35, 16))
        tee.addLine(to: glyph(60, 16))
        tee.move(to: glyph(47.5, 16))
        tee.addLine(to: glyph(47.5, 52))

        let glyphStyle = StrokeStyle(
            lineWidth: 1.4,
            lineCap: .round,
            lineJoin: .round
        )
        context.stroke(mountain, with: .color(stroke), style: glyphStyle)
        context.stroke(tee, with: .color(stroke), style: glyphStyle)

        // 三角角标。
        func mark(_ x: CGFloat, _ y: CGFloat) -> CGPoint { point(x, y) }
        var corners = Path()
        corners.move(to: mark(12, 20))
        corners.addLine(to: mark(12, 12))
        corners.addLine(to: mark(20, 12))
        corners.move(to: mark(412, 12))
        corners.addLine(to: mark(420, 12))
        corners.addLine(to: mark(420, 20))
        corners.move(to: mark(12, 120))
        corners.addLine(to: mark(12, 128))
        corners.addLine(to: mark(20, 128))
        context.stroke(corners, with: .color(stroke), lineWidth: 1.1)
    }

    // MARK: 脉动波纹

    private func drawContour(
        context: inout GraphicsContext,
        size: CGSize,
        stroke: Color,
        fill: Color
    ) {
        let width = size.width
        let height = size.height
        let amplitude = min(max(height / 140, 0.45), 1.0)

        func point(_ xRatio: CGFloat, _ yFromBottom: CGFloat) -> CGPoint {
            CGPoint(x: xRatio * width, y: height - yFromBottom * amplitude)
        }

        var filled = Path()
        filled.move(to: point(0, 20))
        filled.addQuadCurve(to: point(0.54, 24), control: point(0.26, 44))
        filled.addQuadCurve(
            to: point(1, 36),
            control: CGPoint(x: width * 0.82, y: height - 4 * amplitude)
        )
        filled.addLine(to: CGPoint(x: width, y: height))
        filled.addLine(to: CGPoint(x: 0, y: height))
        filled.closeSubpath()
        context.fill(filled, with: .color(fill))
        context.fill(filled, with: .color(stroke.opacity(0.05)))

        let curves: [(start: CGPoint, control: CGPoint, mid: CGPoint, control2: CGPoint, end: CGPoint, width: CGFloat)] = [
            (
                point(0, 42),
                point(0.24, 68),
                point(0.52, 42),
                CGPoint(x: width * 0.80, y: height - 16 * amplitude),
                point(1, 57),
                1.1
            ),
            (
                point(0, 29),
                point(0.28, 52),
                point(0.56, 29),
                CGPoint(x: width * 0.84, y: height - 6 * amplitude),
                point(1, 42),
                1.2
            ),
            (
                point(0, 14),
                point(0.30, 33),
                point(0.58, 13),
                CGPoint(x: width * 0.86, y: height + 7 * amplitude),
                point(1, 24),
                1.0
            )
        ]

        for curve in curves {
            var path = Path()
            path.move(to: curve.start)
            path.addQuadCurve(to: curve.mid, control: curve.control)
            path.addQuadCurve(to: curve.end, control: curve.control2)
            context.stroke(
                path,
                with: .color(stroke),
                style: StrokeStyle(lineWidth: curve.width, lineCap: .round)
            )
        }

        let dotCenter = point(0.52, 42)
        context.fill(
            Path(ellipseIn: CGRect(
                x: dotCenter.x - 2.4,
                y: dotCenter.y - 2.4,
                width: 4.8,
                height: 4.8
            )),
            with: .color(palette.gauge.color.opacity(0.75))
        )

        let ringCenter = point(0.79, 51)
        drawCircle(
            context: &context,
            center: ringCenter,
            radius: 4,
            lineWidth: 1.1,
            color: stroke
        )
        context.fill(
            Path(ellipseIn: CGRect(
                x: ringCenter.x - 1.7,
                y: ringCenter.y - 1.7,
                width: 3.4,
                height: 3.4
            )),
            with: .color(palette.gauge.color.opacity(0.8))
        )
    }
}
