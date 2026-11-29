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

/// 按设计稿的 `bandDecoration()` 几何绘制票头装饰，仅应放在票头内容后面。
struct HeaderDecorationView: View {
    let decoration: AppDecoration
    let palette: AppThemePalette

    var body: some View {
        Canvas { context, size in
            guard size.width > 0, size.height > 0 else { return }
            switch decoration {
            case .none:
                break
            case .guilloche:
                drawGuilloche(context: &context, size: size)
            case .aurora:
                drawAurora(context: &context, size: size)
            case .facet:
                drawFacet(context: &context, size: size)
            case .contour:
                drawContour(context: &context, size: size)
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    // MARK: 票券

    private func drawGuilloche(context: inout GraphicsContext, size: CGSize) {
        let strokeColor = palette.decStroke.color
        let perfX = size.width * (1 - 88.0 / 432.0)
        let verticalScale = size.height / 140
        let dotRadius = max(0.6, size.width * (1.15 / 432.0))
        let step = max(4, 9 * verticalScale)
        var y = 18 * verticalScale
        let endY = (140 - 10) * verticalScale

        while y < endY {
            context.fill(
                Path(ellipseIn: CGRect(
                    x: perfX - dotRadius,
                    y: y - dotRadius,
                    width: dotRadius * 2,
                    height: dotRadius * 2
                )),
                with: .color(strokeColor)
            )
            y += step
        }

        // 右下角同心弧
        let center = CGPoint(
            x: size.width - size.width * (6.0 / 432.0),
            y: size.height - 6 * verticalScale
        )
        drawRing(
            context: &context,
            center: center,
            radius: 46 * verticalScale,
            lineWidth: 0.9 * verticalScale,
            dash: [2.4 * verticalScale, 4.2 * verticalScale],
            color: strokeColor
        )
        drawRing(
            context: &context,
            center: center,
            radius: 66 * verticalScale,
            lineWidth: 0.75 * verticalScale,
            color: strokeColor
        )
        drawRing(
            context: &context,
            center: center,
            radius: 86 * verticalScale,
            lineWidth: 0.6 * verticalScale,
            color: strokeColor.opacity(0.6)
        )
    }

    private func drawRing(
        context: inout GraphicsContext,
        center: CGPoint,
        radius: CGFloat,
        lineWidth: CGFloat,
        dash: [CGFloat] = [],
        color: Color
    ) {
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
            style: StrokeStyle(
                lineWidth: max(0.4, lineWidth),
                lineCap: .round,
                dash: dash
            )
        )
    }

    // MARK: 极光

    private func drawAurora(context: inout GraphicsContext, size: CGSize) {
        let rect = CGRect(origin: .zero, size: size)
        let topGlow = Gradient(stops: [
            Gradient.Stop(color: palette.glowA.color, location: 0),
            Gradient.Stop(color: palette.glowB.color.opacity(0.5), location: 0.55),
            Gradient.Stop(color: palette.glowB.color.opacity(0), location: 1)
        ])
        context.fill(
            Path(rect),
            with: .radialGradient(
                topGlow,
                center: CGPoint(x: size.width * 0.86, y: -size.height * 0.06),
                startRadius: 0,
                endRadius: max(size.width, size.height) * 0.78
            )
        )

        let bottomGlow = Gradient(stops: [
            Gradient.Stop(color: palette.glowB.color.opacity(0.65), location: 0),
            Gradient.Stop(color: palette.glowB.color.opacity(0), location: 1)
        ])
        context.fill(
            Path(rect),
            with: .radialGradient(
                bottomGlow,
                center: CGPoint(x: size.width * 0.04, y: size.height * 1.08),
                startRadius: 0,
                endRadius: max(size.width, size.height) * 0.46
            )
        )

        let sheenHeight = size.height * (26.0 / 140.0)
        let sheen = Gradient(stops: [
            Gradient.Stop(color: Color.white.opacity(0.22), location: 0),
            Gradient.Stop(color: Color.white.opacity(0), location: 1)
        ])
        context.fill(
            Path(CGRect(x: 0, y: 0, width: size.width, height: sheenHeight)),
            with: .linearGradient(
                sheen,
                startPoint: .zero,
                endPoint: CGPoint(x: 0, y: sheenHeight)
            )
        )
    }

    // MARK: 几何切面

    private func drawFacet(context: inout GraphicsContext, size: CGSize) {
        let width = size.width
        let height = size.height
        let stroke = palette.decStroke.color
        let fill = palette.decFill.color
        let lineScale = max(0.6, min(width / 432, height / 140))

        func point(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: x * width, y: y * height)
        }

        var firstFacet = Path()
        firstFacet.move(to: point(0.42, 0))
        firstFacet.addLine(to: point(1, 0))
        firstFacet.addLine(to: point(1, 1))
        firstFacet.addLine(to: point(0.62, 1))
        firstFacet.closeSubpath()
        context.fill(firstFacet, with: .color(fill.opacity(0.62)))

        var secondFacet = Path()
        secondFacet.move(to: point(0.78, 0))
        secondFacet.addLine(to: point(1, 0))
        secondFacet.addLine(to: point(1, 1))
        secondFacet.addLine(to: point(0.92, 1))
        secondFacet.closeSubpath()
        context.fill(secondFacet, with: .color(fill.opacity(0.55)))

        var facetEdge = Path()
        facetEdge.move(to: point(0.42, 0))
        facetEdge.addLine(to: point(0.62, 1))
        context.stroke(facetEdge, with: .color(stroke), lineWidth: lineScale)

        // 右下角山形线框
        var glyph = context
        glyph.translateBy(x: width - width * (84.0 / 432.0), y: height - height * (66.0 / 140.0))
        let glyphScale = min(width / 432, height / 140)
        glyph.scaleBy(x: glyphScale, y: glyphScale)
        glyph.opacity = 0.85
        var mountain = Path()
        mountain.move(to: CGPoint(x: 4, y: 52))
        mountain.addLine(to: CGPoint(x: 14, y: 14))
        mountain.addLine(to: CGPoint(x: 26, y: 36))
        mountain.addLine(to: CGPoint(x: 38, y: 14))
        mountain.addLine(to: CGPoint(x: 46, y: 52))
        var mountainBase = Path()
        mountainBase.move(to: CGPoint(x: 35, y: 16))
        mountainBase.addLine(to: CGPoint(x: 60, y: 16))
        mountainBase.move(to: CGPoint(x: 47.5, y: 16))
        mountainBase.addLine(to: CGPoint(x: 47.5, y: 52))
        let glyphStyle = StrokeStyle(
            lineWidth: 1.4,
            lineCap: .round,
            lineJoin: .round
        )
        glyph.stroke(mountain, with: .color(stroke), style: glyphStyle)
        glyph.stroke(mountainBase, with: .color(stroke), style: glyphStyle)

        // 三角角标
        let scaleX = width / 432
        let scaleY = height / 140
        var corners = Path()
        corners.move(to: CGPoint(x: 12 * scaleX, y: 20 * scaleY))
        corners.addLine(to: CGPoint(x: 12 * scaleX, y: 12 * scaleY))
        corners.addLine(to: CGPoint(x: 20 * scaleX, y: 12 * scaleY))
        corners.move(to: CGPoint(x: width - 20 * scaleX, y: 12 * scaleY))
        corners.addLine(to: CGPoint(x: width - 12 * scaleX, y: 12 * scaleY))
        corners.addLine(to: CGPoint(x: width - 12 * scaleX, y: 20 * scaleY))
        corners.move(to: CGPoint(x: 12 * scaleX, y: height - 20 * scaleY))
        corners.addLine(to: CGPoint(x: 12 * scaleX, y: height - 12 * scaleY))
        corners.addLine(to: CGPoint(x: 20 * scaleX, y: height - 12 * scaleY))
        context.stroke(corners, with: .color(stroke), lineWidth: 1.1 * lineScale)
    }

    // MARK: 脉动波纹

    private func drawContour(context: inout GraphicsContext, size: CGSize) {
        let width = size.width
        let height = size.height
        let stroke = palette.decStroke.color
        let fill = palette.decFill.color
        let scale = width / 432
        let lineScale = max(0.6, min(width / 432, height / 140))

        func point(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: x * width, y: height - y * height / 140)
        }

        var filled = Path()
        filled.move(to: point(0, 20))
        filled.addQuadCurve(to: point(0.54, 24), control: point(0.26, 44))
        filled.addQuadCurve(to: point(1, 36), control: CGPoint(
            x: width * 0.82,
            y: height - 4 * height / 140
        ))
        filled.addLine(to: CGPoint(x: width, y: height))
        filled.addLine(to: CGPoint(x: 0, y: height))
        filled.closeSubpath()
        context.fill(filled, with: .color(fill.opacity(0.48)))

        let curves: [(start: CGPoint, control: CGPoint, mid: CGPoint, control2: CGPoint, end: CGPoint, width: CGFloat)] = [
            (
                point(0, 42),
                point(0.24, 68),
                point(0.52, 42),
                CGPoint(x: width * 0.80, y: height - 16 * height / 140),
                point(1, 57),
                1.1
            ),
            (
                point(0, 29),
                point(0.28, 52),
                point(0.56, 29),
                CGPoint(x: width * 0.84, y: height - 6 * height / 140),
                point(1, 42),
                1.2
            ),
            (
                point(0, 14),
                point(0.30, 33),
                point(0.58, 13),
                CGPoint(x: width * 0.86, y: height + 7 * height / 140),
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
                style: StrokeStyle(lineWidth: curve.width * lineScale, lineCap: .round)
            )
        }

        let dotCenter = point(0.52, 42)
        context.fill(
            Path(ellipseIn: CGRect(
                x: dotCenter.x - 2.6 * scale,
                y: dotCenter.y - 2.6 * scale,
                width: 5.2 * scale,
                height: 5.2 * scale
            )),
            with: .color(palette.gauge.color.opacity(0.55))
        )

        let ringCenter = point(0.79, 51)
        drawRing(
            context: &context,
            center: ringCenter,
            radius: 4 * scale,
            lineWidth: 1.1 * lineScale,
            color: stroke
        )
        context.fill(
            Path(ellipseIn: CGRect(
                x: ringCenter.x - 1.7 * scale,
                y: ringCenter.y - 1.7 * scale,
                width: 3.4 * scale,
                height: 3.4 * scale
            )),
            with: .color(palette.gauge.color.opacity(0.7))
        )
    }
}
