import Foundation
import SwiftUI

/// 赞赏弹窗与金色咖啡图标的主题 token。
/// 浅色外观使用白色弹窗卡片，深色外观使用黑色弹窗卡片；二维码本身始终放在白底卡片上保证可扫。
enum DonationAppearance {
    struct Palette: Equatable, Sendable {
        let card: ThemeColor
        let qrCard: ThemeColor
        let accent: ThemeColor
        let icon: ThemeColor
        let iconGlow: ThemeColor
        let title: ThemeColor
        let body: ThemeColor
        let secondary: ThemeColor
        let border: ThemeColor
        let closeButtonFill: ThemeColor
        let closeButtonFillHover: ThemeColor
        let closeButtonBorder: ThemeColor
        let scrimOpacity: Double
        let shadowOpacity: Double

        func replacingIcon(
            icon: ThemeColor,
            glow: ThemeColor,
            accent: ThemeColor? = nil
        ) -> Palette {
            Palette(
                card: card,
                qrCard: qrCard,
                accent: accent ?? self.accent,
                icon: icon,
                iconGlow: glow,
                title: title,
                body: body,
                secondary: secondary,
                border: border,
                closeButtonFill: closeButtonFill,
                closeButtonFillHover: closeButtonFillHover,
                closeButtonBorder: closeButtonBorder,
                scrimOpacity: scrimOpacity,
                shadowOpacity: shadowOpacity
            )
        }
    }

    static let iconSymbol = "cup.and.saucer.fill"
    static let qrAssetName = "DonationQRCode"
    /// 更新完成弹窗打赏入口专用的深棕色图标 token：
    /// 浅色外观用深棕 #5D4037，深色外观用暖棕 #B08968，保证与卡片背景对比度 ≥ 3:1。
    static let updateNoticeIconLight = ThemeColor(0x5D4037)
    static let updateNoticeIconDark = ThemeColor(0xB08968)
    static let updateNoticeGlowLight = ThemeColor(0x6D4C41)
    static let updateNoticeGlowDark = ThemeColor(0xB08968)
    /// 对比度校验用的代表性卡片背景：浅色近白、深色近深蓝黑。
    static let updateNoticeBackgroundLight = ThemeColor(0xF7F8FA)
    static let updateNoticeBackgroundDark = ThemeColor(0x0F141B)
    /// 咖啡图标慢呼吸周期（秒），落在 2.4–3.2 秒的舒缓区间。
    static let breathingPeriod: Double = 2.8
    static let breathingMinimumOpacity: Double = 0.55
    /// 热气的循环周期（秒），落在 2.4–3.2 秒的舒缓区间。
    static let steamPeriod: Double = 2.6
    static let canvasSize: CGFloat = 28

    /// 更新完成弹窗打赏入口主题：复用赞赏弹窗的卡片/文字 token，仅把图标与悬停强调色换成深棕。
    static func updateNoticePalette(dark: Bool) -> Palette {
        let icon = dark ? updateNoticeIconDark : updateNoticeIconLight
        let glow = dark ? updateNoticeGlowDark : updateNoticeGlowLight
        return palette(dark: dark).replacingIcon(icon: icon, glow: glow, accent: icon)
    }

    static func palette(dark: Bool) -> Palette {
        if dark {
            return Palette(
                card: ThemeColor(0x000000),
                qrCard: ThemeColor(0xFFFFFF),
                accent: ThemeColor(0xF2C15C),
                icon: ThemeColor(0xF5C766),
                iconGlow: ThemeColor(0xF5C766),
                title: ThemeColor(0xFFFFFF),
                body: ThemeColor(0xE6E6EA),
                secondary: ThemeColor(0xB4B4BC),
                border: ThemeColor.rgba(242, 193, 92, 0.34),
                closeButtonFill: ThemeColor.rgba(255, 255, 255, 0.10),
                closeButtonFillHover: ThemeColor.rgba(255, 255, 255, 0.18),
                closeButtonBorder: ThemeColor.rgba(255, 255, 255, 0.18),
                scrimOpacity: 0.56,
                shadowOpacity: 0.55
            )
        }
        return Palette(
            card: ThemeColor(0xFFFFFF),
            qrCard: ThemeColor(0xFFFFFF),
            accent: ThemeColor(0x9C6510),
            icon: ThemeColor(0x9C6510),
            iconGlow: ThemeColor(0xE0A93F),
            title: ThemeColor(0x17181A),
            body: ThemeColor(0x3A3D42),
            secondary: ThemeColor(0x5E6470),
            border: ThemeColor.rgba(156, 101, 16, 0.30),
            closeButtonFill: ThemeColor.rgba(23, 24, 26, 0.06),
            closeButtonFillHover: ThemeColor.rgba(23, 24, 26, 0.12),
            closeButtonBorder: ThemeColor.rgba(23, 24, 26, 0.10),
            scrimOpacity: 0.34,
            shadowOpacity: 0.22
        )
    }
}

/// 打赏入口的咖啡按钮：原菜单栏弹窗入口已迁至更新完成弹窗右下角。
/// 与设置齿轮同尺寸的 28pt 圆形按钮，图标慢呼吸发光；减少动态效果时保持静态。
/// `.updateCompletion` 样式复用同一套热气动效，但图标与悬停强调改用深棕 token。
struct DonationCoffeeButton: View {
    enum Style: Equatable, Sendable {
        case popover
        case updateCompletion
    }

    let action: () -> Void
    var style: Style = .popover

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.appThemeFamily) private var themeFamily
    @Environment(\.appDecoration) private var appDecoration
    @State private var isHovered = false
    @State private var isPressed = false

    private var usesLiquidGlass: Bool {
        style == .popover && appDecoration == .liquidGlass && !reduceTransparency
    }

    private var resolvedPalette: DonationAppearance.Palette {
        switch style {
        case .popover:
            return DonationAppearance.palette(dark: colorScheme == .dark)
        case .updateCompletion:
            return DonationAppearance.updateNoticePalette(dark: colorScheme == .dark)
        }
    }

    var body: some View {
        let band = themeFamily.bandStyle(dark: colorScheme == .dark)
        let palette = resolvedPalette

        return Button {
            action()
        } label: {
            DonationCoffeeIcon(palette: palette, isHovered: isHovered)
                .frame(width: 28, height: 28)
                .background {
                    buttonBackground(band: band, palette: palette)
                }
                .overlay {
                    Circle()
                        .strokeBorder(
                            style == .updateCompletion
                                ? palette.accent.color.opacity(colorScheme == .dark ? 0.42 : 0.28)
                                : (usesLiquidGlass
                                    ? Color.white.opacity(colorScheme == .dark ? 0.32 : 0.78)
                                    : band.stroke),
                            lineWidth: 1
                        )
                }
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .simultaneousGesture(
            DragGesture(minimumDistance: 0)
                .onChanged { _ in isPressed = true }
                .onEnded { _ in isPressed = false }
        )
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.15), value: isHovered)
        .onHover { isHovered = $0 }
        .help("请作者喝杯咖啡")
        .accessibilityLabel("赞赏支持")
        .accessibilityHint("打开微信赞赏二维码")
    }

    @ViewBuilder
    private func buttonBackground(
        band: PopoverBandStyle,
        palette: DonationAppearance.Palette
    ) -> some View {
        let shape = Circle()
        if style == .updateCompletion {
            shape.fill(
                isPressed
                    ? palette.accent.color.opacity(0.24)
                    : (isHovered
                        ? palette.accent.color.opacity(0.16)
                        : Color.primary.opacity(colorScheme == .dark ? 0.08 : 0.05))
            )
        } else if usesLiquidGlass {
            let dark = colorScheme == .dark
            let baseAlpha = PopoverLiquidGlassStyle.pillOpacity(dark: dark)
            let alpha = isPressed ? baseAlpha + 0.14 : (isHovered ? baseAlpha + 0.08 : baseAlpha)
            let tint = Color.white.opacity(alpha)
            if #available(macOS 26.0, *) {
                shape
                    .fill(Color.clear)
                    .glassEffect(.clear.tint(tint).interactive(), in: shape)
            } else {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(tint)
                }
            }
        } else {
            shape
                .fill(
                    isPressed
                        ? palette.accent.color.opacity(0.24)
                        : (isHovered ? palette.accent.color.opacity(0.16) : band.pill)
                )
        }
    }
}

/// 单缕热气的风格参数，由相位纯函数计算，动态与静态热气共用。
struct SteamWispStyle: Equatable, Sendable {
    let opacity: Double
    let rise: CGFloat
    let sway: CGFloat
    let waveAmplitude: CGFloat
    let span: CGFloat
}

/// 单缕热气的几何折线与透明度；坐标基于 28×28 画布左上角原点。
struct SteamWisp: Equatable, Sendable {
    let phase: Double
    let baseX: CGFloat
    let points: [CGPoint]
    let opacity: Double

    var start: CGPoint { points.first ?? .zero }
    var end: CGPoint { points.last ?? .zero }
}

/// 动态与静态热气共用的纯函数几何。
enum DonationSteam {
    static let phaseOffsets: [Double] = [0, 1.0 / 3.0, 2.0 / 3.0]
    static let staticPhases: [Double] = [0.35, 0.65]
    static let staticOpacity: Double = 0.65
    static let dynamicBaseOffsets: [CGFloat] = [-3.0, 0, 3.0]
    static let staticBaseOffsets: [CGFloat] = [-2.8, 2.8]
    static let lineWidth: CGFloat = 1.3
    static let maximumOpacity: Double = 0.86
    static let riseDistance: CGFloat = 4.1
    static let swayAmplitude: CGFloat = 0.44
    static let swayCycles: Double = 1.5
    static let waveAmplitude: CGFloat = 0.54
    static let waveTaper: CGFloat = 0.35
    static let waveCycles: Double = 1.0
    static let baseSpan: CGFloat = 3.4
    static let spanShrink: CGFloat = 0.35
    static let mouthY: CGFloat = 9.0
    static let sampleSegments: Int = 10

    static func wispStyle(phase: Double) -> SteamWispStyle {
        let t = min(max(phase, 0), 1)
        let eased = 1 - (1 - t) * (1 - t)
        let opacity = (t == 0 || t == 1) ? 0 : maximumOpacity * sin(Double.pi * t)
        let sway = swayAmplitude * CGFloat(sin(2 * Double.pi * swayCycles * t))
        let wave = waveAmplitude * CGFloat(1 - waveTaper * t)
        let span = baseSpan * CGFloat(1 - spanShrink * t)
        return SteamWispStyle(
            opacity: opacity,
            rise: riseDistance * CGFloat(eased),
            sway: sway,
            waveAmplitude: wave,
            span: span
        )
    }

    static func wisp(phase: Double, baseX: CGFloat, opacityOverride: Double? = nil) -> SteamWisp {
        let style = wispStyle(phase: phase)
        let points = (0...sampleSegments).map { index in
            let v = CGFloat(index) / CGFloat(sampleSegments)
            let wave = style.waveAmplitude * CGFloat(sin(2 * Double.pi * waveCycles * Double(v)))
            return CGPoint(
                x: baseX + style.sway + wave,
                y: mouthY - style.rise - style.span * v
            )
        }
        return SteamWisp(
            phase: phase,
            baseX: baseX,
            points: points,
            opacity: opacityOverride ?? style.opacity
        )
    }

    /// 动态热气：3 缕相位错开 0、1/3、2/3 周期，随 `time` 秒循环。
    static func steamWisps(at time: Double) -> [SteamWisp] {
        let remainder = time.truncatingRemainder(dividingBy: DonationAppearance.steamPeriod)
        let basePhase = remainder / DonationAppearance.steamPeriod
        let midX = DonationAppearance.canvasSize / 2
        return phaseOffsets.enumerated().map { index, offset in
            let phase = (basePhase + offset).truncatingRemainder(dividingBy: 1)
            return wisp(phase: phase < 0 ? phase + 1 : phase, baseX: midX + dynamicBaseOffsets[index])
        }
    }

    /// 减少动态效果时的 2 缕静态热气，复用同一几何纯函数。
    static var staticWisps: [SteamWisp] {
        let midX = DonationAppearance.canvasSize / 2
        return staticPhases.enumerated().map { index, phase in
            wisp(
                phase: phase,
                baseX: midX + staticBaseOffsets[index],
                opacityOverride: staticOpacity
            )
        }
    }
}

/// 纯渲染层：杯碟与指定热气缕；动态帧与 reduceMotion 静态帧共用。
struct DonationCoffeeArtwork: View {
    let palette: DonationAppearance.Palette
    let isHovered: Bool
    let progress: Double
    let reduceMotion: Bool
    let wisps: [SteamWisp]

    var body: some View {
        let minimum = DonationAppearance.breathingMinimumOpacity
        let opacity = reduceMotion ? 1 : minimum + (1 - minimum) * progress

        ZStack {
            Image(systemName: DonationAppearance.iconSymbol)
                .font(.system(size: 13.5, weight: .semibold))
                .foregroundStyle(palette.icon.color)
                .opacity(opacity)
                .scaleEffect(reduceMotion ? 1 : 0.98 + 0.06 * progress)
                .offset(y: 2)
            DonationSteamLayer(wisps: wisps, color: palette.icon.color)
        }
        .frame(
            width: DonationAppearance.canvasSize,
            height: DonationAppearance.canvasSize
        )
        .shadow(
            color: palette.iconGlow.color.opacity(isHovered ? 0.65 : 0.32),
            radius: isHovered ? 4 : 2
        )
        .accessibilityHidden(true)
    }
}

private struct DonationSteamLayer: View {
    let wisps: [SteamWisp]
    let color: Color

    var body: some View {
        Canvas { context, _ in
            for wisp in wisps where wisp.opacity > 0.001 {
                guard let first = wisp.points.first else { continue }
                var path = Path()
                path.move(to: first)
                for point in wisp.points.dropFirst() {
                    path.addLine(to: point)
                }
                context.stroke(
                    path,
                    with: .color(color.opacity(wisp.opacity)),
                    style: StrokeStyle(
                        lineWidth: DonationSteam.lineWidth,
                        lineCap: .round,
                        lineJoin: .round
                    )
                )
            }
        }
        .frame(
            width: DonationAppearance.canvasSize,
            height: DonationAppearance.canvasSize
        )
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

private struct DonationCoffeeIcon: View {
    let palette: DonationAppearance.Palette
    let isHovered: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        TimelineView(
            .animation(
                minimumInterval: 1.0 / 30.0,
                paused: reduceMotion
            )
        ) { timeline in
            let progress = reduceMotion ? 1 : breathProgress(at: timeline.date)
            let wisps = reduceMotion
                ? DonationSteam.staticWisps
                : DonationSteam.steamWisps(
                    at: timeline.date.timeIntervalSinceReferenceDate
                )

            DonationCoffeeArtwork(
                palette: palette,
                isHovered: isHovered,
                progress: progress,
                reduceMotion: reduceMotion,
                wisps: wisps
            )
        }
        .scaleEffect(isHovered && !reduceMotion ? 1.12 : 1)
        .animation(reduceMotion ? nil : .easeOut(duration: 0.16), value: isHovered)
    }

    private func breathProgress(at date: Date) -> Double {
        let period = DonationAppearance.breathingPeriod
        let phase = date.timeIntervalSinceReferenceDate
            .truncatingRemainder(dividingBy: period) / period
        return (1 - cos(phase * 2 * .pi)) / 2
    }
}

/// 赞赏弹窗：在菜单栏弹窗内以模态覆盖层呈现，只展示静态微信赞赏码，不发起网络请求或支付逻辑。
struct DonationPopup: View {
    let onClose: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isTopCloseHovered = false
    @State private var isCloseHovered = false

    private var palette: DonationAppearance.Palette {
        DonationAppearance.palette(dark: colorScheme == .dark)
    }

    var body: some View {
        ZStack {
            Color.black.opacity(palette.scrimOpacity)
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture(perform: onClose)

            card
                .padding(.horizontal, 28)
                .onTapGesture {}
        }
        .onExitCommand(perform: onClose)
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isModal)
    }

    private var card: some View {
        VStack(spacing: 12) {
            header

            Text("MyToken 完全免费，无任何广告与数据追踪。如果它为你带来了便利，欢迎请作者喝杯咖啡 ☕")
                .font(.system(size: 12.5))
                .foregroundStyle(palette.body.color)
                .multilineTextAlignment(.center)
                .lineSpacing(3)
                .fixedSize(horizontal: false, vertical: true)

            qrCode

            Text("请迪克喝杯咖啡 ☕")
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(palette.title.color)

            VStack(spacing: 3) {
                Text("微信赞赏码 · 感谢您的支持与鼓励")
                    .font(.system(size: 11.5))
                    .foregroundStyle(palette.body.color)

                Text("手机端可长按二维码保存或用微信扫一扫识别")
                    .font(.system(size: 11))
                    .foregroundStyle(palette.secondary.color)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }

            closeButton
        }
        .padding(20)
        .frame(width: 344)
        .background {
            RoundedRectangle(
                cornerRadius: SettingsDesign.modalCornerRadius,
                style: .continuous
            )
            .fill(palette.card.color)
        }
        .overlay {
            RoundedRectangle(
                cornerRadius: SettingsDesign.modalCornerRadius,
                style: .continuous
            )
            .strokeBorder(palette.border.color, lineWidth: 1)
            .allowsHitTesting(false)
        }
        .shadow(
            color: .black.opacity(palette.shadowOpacity),
            radius: 22,
            y: 10
        )
        .accessibilityElement(children: .contain)
    }

    private var header: some View {
        HStack(spacing: 8) {
            Image(systemName: "heart.fill")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(palette.accent.color)
                .accessibilityHidden(true)

            Text("赞赏支持 · MyToken")
                .font(.system(size: 17, weight: .bold))
                .foregroundStyle(palette.title.color)
                .accessibilityAddTraits(.isHeader)

            Spacer(minLength: 8)

            topCloseButton
        }
    }

    private var topCloseButton: some View {
        Button(action: onClose) {
            Image(systemName: "xmark")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(
                    isTopCloseHovered ? palette.title.color : palette.secondary.color
                )
                .frame(width: 28, height: 28)
                .background {
                    Circle()
                        .fill(
                            isTopCloseHovered
                                ? palette.closeButtonFillHover.color
                                : Color.clear
                        )
                }
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .onHover { isTopCloseHovered = $0 }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.14), value: isTopCloseHovered)
        .help("关闭赞赏")
        .accessibilityLabel("关闭赞赏")
    }

    private var qrCode: some View {
        Image(DonationAppearance.qrAssetName)
            .resizable()
            .interpolation(.high)
            .scaledToFit()
            .frame(width: 188, height: 188)
            .padding(10)
            .background {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(palette.qrCard.color)
            }
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(palette.border.color, lineWidth: 1)
                    .allowsHitTesting(false)
            }
            .shadow(
                color: .black.opacity(colorScheme == .dark ? 0.35 : 0.10),
                radius: 10,
                y: 4
            )
            .help("微信扫一扫识别赞赏码")
            .accessibilityLabel("微信赞赏二维码")
            .accessibilityHint("使用微信扫一扫识别，或长按保存二维码")
    }

    private var closeButton: some View {
        Button(action: onClose) {
            Text("关闭")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(palette.title.color)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 9)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .background {
            RoundedRectangle(
                cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button),
                style: .continuous
            )
            .fill(
                isCloseHovered
                    ? palette.closeButtonFillHover.color
                    : palette.closeButtonFill.color
            )
        }
        .overlay {
            RoundedRectangle(
                cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button),
                style: .continuous
            )
            .strokeBorder(palette.closeButtonBorder.color, lineWidth: 1)
        }
        .onHover { isCloseHovered = $0 }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.14), value: isCloseHovered)
        .accessibilityLabel("关闭赞赏弹窗")
    }
}
