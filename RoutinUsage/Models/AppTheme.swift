import SwiftUI

/// 主题配色家族。`.standard` 保留现有白/灰底与系统蓝点缀，其余六套来自设计稿。
enum AppThemeFamily: String, Codable, CaseIterable, Identifiable, Sendable {
    case standard = "default"
    case amber
    case obsidian
    case fjord
    case celadon
    case sand
    case iris

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .standard: return "默认"
        case .amber: return "经典琥珀"
        case .obsidian: return "曜石钛灰"
        case .fjord: return "峡湾雾蓝"
        case .celadon: return "松烟青瓷"
        case .sand: return "燕麦暖砂"
        case .iris: return "暮雾丁香"
        }
    }

    var subtitle: String {
        switch self {
        case .standard: return "白灰底与系统蓝点缀"
        case .amber: return "暖金票头，高辨识度"
        case .obsidian: return "精密硬件面板质感"
        case .fjord: return "冰川雾纸与矿石深蓝"
        case .celadon: return "宋瓷淡青与松林暗翠"
        case .sand: return "亚麻羊皮纸与焦糖深褐"
        case .iris: return "灰调熏衣草与暮色靛紫"
        }
    }

    func palette(dark: Bool) -> AppThemePalette {
        dark ? darkPalette : lightPalette
    }

    func palette(for scheme: ColorScheme) -> AppThemePalette {
        palette(dark: scheme == .dark)
    }

    /// 低用量环的主题色：深色直接用 accent，浅色按设计稿与近黑墨色混合，
    /// 保证在白卡上比纯 accent 更沉稳、可读。
    func ringNormalColor(dark: Bool) -> ThemeColor {
        palette(dark: dark).ringNormal(dark: dark)
    }

    /// 刻度进度条未点亮格：主题 accent 以 42% 叠在卡片底色上。
    func gaugeTickColor(dark: Bool) -> ThemeColor {
        let cardBase = dark ? ThemeColor(0x121821) : ThemeColor(0xFFFFFF)
        return palette(dark: dark).accent.composited(over: cardBase, opacity: 0.42)
    }

    /// 聚焦环未点亮刻度：沿用中性进度轨道，避免与点亮主题色同色系抢视觉。
    /// 深色暖金的轨道接近黑色，与深色仪表底几乎重合，改用浅色中性轨道保证 12 段可辨认。
    func focusRingTrack(dark: Bool) -> ThemeColor {
        let track = palette(dark: dark).progressTrack(dark: dark)
        guard dark else { return track }
        let luminance = 0.2126 * track.red + 0.7152 * track.green + 0.0722 * track.blue
        guard luminance < 0.2 else { return track }
        return .rgba(255, 255, 255, 0.16)
    }
}

/// 弹窗用量环样式。focus 为设计稿/Android 的 12 段聚焦环，progress 保留现有圆环。
enum AppRingStyle: String, Codable, CaseIterable, Identifiable, Sendable {
    case focus
    case progress

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .focus: return "聚焦环"
        case .progress: return "进度环"
        }
    }

    var caption: String {
        switch self {
        case .focus: return "12 段仪表，按占比点亮"
        case .progress: return "连续圆弧，读数更直接"
        }
    }
}

/// 弹窗用量进度条样式。line 为现有连续进度条，segment 为 Android 的 12 格刻度条。
enum AppProgressStyle: String, Codable, CaseIterable, Identifiable, Sendable {
    case line
    case segment

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .line: return "线条"
        case .segment: return "刻度"
        }
    }

    var caption: String {
        switch self {
        case .line: return "连续线条，端头圆润"
        case .segment: return "12 格刻度，按占比点亮"
        }
    }
}

/// 弹窗底面材质。材质覆盖整个弹窗，内容卡片保持不透明；纯色不绘制任何纹理。
enum AppDecoration: String, Codable, CaseIterable, Identifiable, Sendable {
    case none
    case paper
    case metal
    case glass
    case liquidGlass
    case crease

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .none: return "纯色"
        case .paper: return "棉纸"
        case .metal: return "拉丝铝"
        case .glass: return "毛玻璃"
        case .liquidGlass: return "液态玻璃"
        case .crease: return "纸张褶皱"
        }
    }

    var caption: String {
        switch self {
        case .none: return "不添加纹理，只保留主题渐变"
        case .paper: return "短纤维散在整个底面，带一点纸浆压纹"
        case .metal: return "细密横向发丝纹贯穿弹窗两侧和卡片间隙"
        case .glass: return "透出桌面壁纸的颜色和轮廓，圆角处轻微折光"
        case .liquidGlass: return "高通透水滴玻璃，清晰透出桌面并带圆角折光与镜面高光"
        case .crease: return "舒展的折痕，一侧受光，一侧落下柔影"
        }
    }

    /// 是否需要离屏生成静态纹理。
    var usesTexture: Bool {
        switch self {
        case .paper, .metal, .crease: return true
        case .none, .glass, .liquidGlass: return false
        }
    }

    /// 旧版四种票头装饰的原始值；升级或导入备份时统一迁移到棉纸。
    static let legacyRawValues: Set<String> = [
        "guilloche",
        "aurora",
        "facet",
        "contour"
    ]

    /// 兼容旧持久化值：新材质原样返回，旧装饰映射到棉纸，未知值返回 nil。
    init?(migrating rawValue: String) {
        if let material = AppDecoration(rawValue: rawValue) {
            self = material
        } else if Self.legacyRawValues.contains(rawValue) {
            self = .paper
        } else {
            return nil
        }
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        let rawValue = try container.decode(String.self)
        guard let material = AppDecoration(migrating: rawValue) else {
            throw DecodingError.dataCorruptedError(
                in: container,
                debugDescription: "未知的弹窗材质：\(rawValue)"
            )
        }
        self = material
    }
}

/// 可测试的 RGBA 颜色 token；视图通过 `.color` 转成 SwiftUI Color。
struct ThemeColor: Equatable, Sendable {
    let red: Double
    let green: Double
    let blue: Double
    let alpha: Double

    init(red: Double, green: Double, blue: Double, alpha: Double = 1) {
        self.red = red
        self.green = green
        self.blue = blue
        self.alpha = alpha
    }

    init(hex: UInt32, alpha: Double = 1) {
        red = Double((hex >> 16) & 0xFF) / 255
        green = Double((hex >> 8) & 0xFF) / 255
        blue = Double(hex & 0xFF) / 255
        self.alpha = alpha
    }

    init(_ hex: UInt32, alpha: Double = 1) {
        self.init(hex: hex, alpha: alpha)
    }

    static func rgba(_ red: Int, _ green: Int, _ blue: Int, _ alpha: Double) -> ThemeColor {
        ThemeColor(
            red: Double(red) / 255,
            green: Double(green) / 255,
            blue: Double(blue) / 255,
            alpha: alpha
        )
    }

    var color: Color {
        Color(.sRGB, red: red, green: green, blue: blue, opacity: alpha)
    }

    func withAlpha(_ alpha: Double) -> ThemeColor {
        ThemeColor(red: red, green: green, blue: blue, alpha: alpha)
    }

    /// 将自身按比例叠在不透明底色上，得到可直接绘制的不透明颜色。
    func composited(over base: ThemeColor, opacity: Double = 1) -> ThemeColor {
        let blendedAlpha = min(max(alpha * opacity, 0), 1)
        let remaining = 1 - blendedAlpha
        return ThemeColor(
            red: red * blendedAlpha + base.red * remaining,
            green: green * blendedAlpha + base.green * remaining,
            blue: blue * blendedAlpha + base.blue * remaining,
            alpha: blendedAlpha + base.alpha * remaining
        )
    }
}

/// 渐变 token；通过 `verticalGradient`（180°）或 `diagonalGradient`（135°）绘制。
struct ThemeGradient: Equatable, Sendable {
    struct Stop: Equatable, Sendable {
        let color: ThemeColor
        let location: CGFloat
    }

    let stops: [Stop]

    init(_ stops: [(ThemeColor, CGFloat)]) {
        self.stops = stops.map { Stop(color: $0.0, location: $0.1) }
    }

    private var gradient: Gradient {
        Gradient(stops: stops.map {
            Gradient.Stop(color: $0.color.color, location: $0.location)
        })
    }

    var verticalGradient: LinearGradient {
        LinearGradient(gradient: gradient, startPoint: .top, endPoint: .bottom)
    }

    var diagonalGradient: LinearGradient {
        LinearGradient(gradient: gradient, startPoint: .topLeading, endPoint: .bottomTrailing)
    }
}

/// 一套主题在某一外观下的完整 token。
struct AppThemePalette: Equatable, Sendable {
    let header: ThemeGradient
    let wash: ThemeGradient
    let solid: ThemeColor
    let ink: ThemeColor
    let sub: ThemeColor
    let gauge: ThemeColor
    let gaugeTrack: ThemeColor
    let accent: ThemeColor
    let accentInk: ThemeColor
    let decStroke: ThemeColor
    let decFill: ThemeColor
    let glowA: ThemeColor
    let glowB: ThemeColor
    let rim: ThemeColor
    let perf: ThemeColor
    let pill: ThemeColor
    let prefersLightInk: Bool

    /// 低用量环正常色：浅色主题与近黑墨色混合，深色直接用 accent。
    func ringNormal(dark: Bool) -> ThemeColor {
        guard !dark else { return accent }
        return accent.composited(over: ThemeColor(0x101318), opacity: 0.84)
    }

    /// 设置页选中描边：浅色下过亮的 accent（如琥珀）压暗，保证白底可辨认。
    func selectionAccent(dark: Bool) -> ThemeColor {
        guard !dark else { return accent }
        let luminance = 0.2126 * accent.red + 0.7152 * accent.green + 0.0722 * accent.blue
        guard luminance > 0.55 else { return accent }
        return accent.composited(over: ThemeColor(0x101318), opacity: 0.55)
    }

    /// 进度环轨道：浅色主题若票头是亮字（如曜石），设计稿会把轨道压暗以保证可见。
    func progressTrack(dark: Bool) -> ThemeColor {
        if !dark, prefersLightInk {
            return ThemeColor.rgba(16, 24, 40, 0.10)
        }
        return gaugeTrack
    }
}

// MARK: - Token 表

extension AppThemeFamily {
    var lightPalette: AppThemePalette {
        switch self {
        case .standard:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0xFFFFFF), 0), (ThemeColor(0xF5F6F8), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0xFFFFFF), 0),
                    (ThemeColor(0xFBFCFE), 0.38),
                    (ThemeColor(0xF3F5F8), 1)
                ]),
                solid: ThemeColor(0xFFFFFF),
                ink: ThemeColor(0x17181A),
                sub: ThemeColor(0x6B7280),
                gauge: ThemeColor(0x17181A),
                gaugeTrack: .rgba(23, 24, 26, 0.12),
                accent: ThemeColor(0x0A7AFF),
                accentInk: ThemeColor(0xFFFFFF),
                decStroke: .rgba(16, 24, 40, 0.10),
                decFill: .rgba(255, 255, 255, 0.50),
                glowA: .rgba(255, 255, 255, 0.62),
                glowB: .rgba(120, 150, 200, 0.12),
                rim: .rgba(255, 255, 255, 0.60),
                perf: .rgba(16, 24, 40, 0.12),
                pill: .rgba(16, 24, 40, 0.06),
                prefersLightInk: false
            )
        case .amber:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0xF6D78F), 0), (ThemeColor(0xECC062), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0xF3CB73), 0),
                    (ThemeColor(0xF3CB73), 0.12),
                    (ThemeColor(0xF4D899), 0.36),
                    (ThemeColor(0xF3E6C9), 0.70),
                    (ThemeColor(0xF4F5F8), 1)
                ]),
                solid: ThemeColor(0xF3CB73),
                ink: ThemeColor(0x17181A),
                sub: ThemeColor(0x5A4922),
                gauge: ThemeColor(0x17181A),
                gaugeTrack: .rgba(23, 24, 26, 0.18),
                accent: ThemeColor(0xF3CB73),
                accentInk: ThemeColor(0x17181A),
                decStroke: .rgba(23, 24, 26, 0.16),
                decFill: .rgba(255, 255, 255, 0.34),
                glowA: .rgba(255, 248, 220, 0.68),
                glowB: .rgba(214, 154, 38, 0.30),
                rim: .rgba(255, 255, 255, 0.52),
                perf: .rgba(23, 24, 26, 0.18),
                pill: .rgba(23, 24, 26, 0.08),
                prefersLightInk: false
            )
        case .obsidian:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0x272C36), 0), (ThemeColor(0x191D24), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0x1F232B), 0),
                    (ThemeColor(0x1F232B), 0.12),
                    (ThemeColor(0x6D7482), 0.34),
                    (ThemeColor(0xCFD4DD), 0.68),
                    (ThemeColor(0xF4F5F8), 1)
                ]),
                solid: ThemeColor(0x1F232B),
                ink: ThemeColor(0xF3F5F8),
                sub: ThemeColor(0xA0A8B6),
                gauge: ThemeColor(0xECEFF4),
                gaugeTrack: .rgba(255, 255, 255, 0.16),
                accent: ThemeColor(0x1F232B),
                accentInk: ThemeColor(0xFFFFFF),
                decStroke: .rgba(255, 255, 255, 0.14),
                decFill: .rgba(255, 255, 255, 0.08),
                glowA: .rgba(190, 204, 226, 0.20),
                glowB: .rgba(102, 116, 142, 0.20),
                rim: .rgba(255, 255, 255, 0.18),
                perf: .rgba(255, 255, 255, 0.16),
                pill: .rgba(255, 255, 255, 0.11),
                prefersLightInk: true
            )
        case .fjord:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0xE5EEF9), 0), (ThemeColor(0xCFDFF1), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0xD8E5F5), 0),
                    (ThemeColor(0xD8E5F5), 0.13),
                    (ThemeColor(0xE3ECF8), 0.42),
                    (ThemeColor(0xECF1F8), 0.74),
                    (ThemeColor(0xF4F5F8), 1)
                ]),
                solid: ThemeColor(0xDCE7F5),
                ink: ThemeColor(0x13263E),
                sub: ThemeColor(0x405D80),
                gauge: ThemeColor(0x245691),
                gaugeTrack: .rgba(20, 52, 92, 0.14),
                accent: ThemeColor(0x265894),
                accentInk: ThemeColor(0xFFFFFF),
                decStroke: .rgba(25, 65, 115, 0.14),
                decFill: .rgba(255, 255, 255, 0.48),
                glowA: .rgba(255, 255, 255, 0.75),
                glowB: .rgba(90, 148, 218, 0.22),
                rim: .rgba(255, 255, 255, 0.75),
                perf: .rgba(25, 65, 115, 0.16),
                pill: .rgba(20, 52, 92, 0.08),
                prefersLightInk: false
            )
        case .celadon:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0xE6F1EB), 0), (ThemeColor(0xCFE2D9), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0xD8E9E1), 0),
                    (ThemeColor(0xD8E9E1), 0.13),
                    (ThemeColor(0xE3F0EA), 0.42),
                    (ThemeColor(0xECF3F0), 0.74),
                    (ThemeColor(0xF4F5F8), 1)
                ]),
                solid: ThemeColor(0xDCEAE3),
                ink: ThemeColor(0x142E25),
                sub: ThemeColor(0x3E6254),
                gauge: ThemeColor(0x266D55),
                gaugeTrack: .rgba(20, 66, 50, 0.14),
                accent: ThemeColor(0x266D55),
                accentInk: ThemeColor(0xFFFFFF),
                decStroke: .rgba(24, 78, 58, 0.14),
                decFill: .rgba(255, 255, 255, 0.48),
                glowA: .rgba(255, 255, 255, 0.74),
                glowB: .rgba(82, 168, 136, 0.20),
                rim: .rgba(255, 255, 255, 0.74),
                perf: .rgba(24, 78, 58, 0.16),
                pill: .rgba(20, 66, 50, 0.08),
                prefersLightInk: false
            )
        case .sand:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0xF2ECE1), 0), (ThemeColor(0xE1D8C7), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0xE8E0D2), 0),
                    (ThemeColor(0xE8E0D2), 0.13),
                    (ThemeColor(0xEFEAE0), 0.42),
                    (ThemeColor(0xF2F0EC), 0.74),
                    (ThemeColor(0xF4F5F8), 1)
                ]),
                solid: ThemeColor(0xEAE3D6),
                ink: ThemeColor(0x29221A),
                sub: ThemeColor(0x665847),
                gauge: ThemeColor(0x866039),
                gaugeTrack: .rgba(74, 54, 32, 0.14),
                accent: ThemeColor(0x7C5935),
                accentInk: ThemeColor(0xFFFFFF),
                decStroke: .rgba(92, 66, 38, 0.14),
                decFill: .rgba(255, 255, 255, 0.48),
                glowA: .rgba(255, 252, 245, 0.74),
                glowB: .rgba(186, 144, 96, 0.20),
                rim: .rgba(255, 255, 255, 0.70),
                perf: .rgba(92, 66, 38, 0.16),
                pill: .rgba(74, 54, 32, 0.08),
                prefersLightInk: false
            )
        case .iris:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0xEEEAF9), 0), (ThemeColor(0xDBD6ED), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0xE3DFF3), 0),
                    (ThemeColor(0xE3DFF3), 0.13),
                    (ThemeColor(0xECEAF7), 0.42),
                    (ThemeColor(0xF1F0F8), 0.74),
                    (ThemeColor(0xF4F5F8), 1)
                ]),
                solid: ThemeColor(0xE5E2F3),
                ink: ThemeColor(0x201B3B),
                sub: ThemeColor(0x554D7D),
                gauge: ThemeColor(0x54479C),
                gaugeTrack: .rgba(48, 38, 104, 0.14),
                accent: ThemeColor(0x54479C),
                accentInk: ThemeColor(0xFFFFFF),
                decStroke: .rgba(65, 52, 132, 0.14),
                decFill: .rgba(255, 255, 255, 0.48),
                glowA: .rgba(255, 255, 255, 0.74),
                glowB: .rgba(136, 120, 214, 0.22),
                rim: .rgba(255, 255, 255, 0.74),
                perf: .rgba(65, 52, 132, 0.16),
                pill: .rgba(48, 38, 104, 0.08),
                prefersLightInk: false
            )
        }
    }

    var darkPalette: AppThemePalette {
        switch self {
        case .standard:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0x262A31), 0), (ThemeColor(0x1B1E24), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0x262A31), 0),
                    (ThemeColor(0x1B1E24), 0.40),
                    (ThemeColor(0x121418), 1)
                ]),
                solid: ThemeColor(0x22262E),
                ink: ThemeColor(0xF2F3F5),
                sub: ThemeColor(0x9AA1AC),
                gauge: ThemeColor(0xE6E9EE),
                gaugeTrack: .rgba(255, 255, 255, 0.14),
                accent: ThemeColor(0x0A84FF),
                accentInk: ThemeColor(0xFFFFFF),
                decStroke: .rgba(255, 255, 255, 0.12),
                decFill: .rgba(255, 255, 255, 0.06),
                glowA: .rgba(120, 160, 255, 0.10),
                glowB: .rgba(80, 110, 170, 0.14),
                rim: .rgba(255, 255, 255, 0.16),
                perf: .rgba(255, 255, 255, 0.12),
                pill: .rgba(255, 255, 255, 0.10),
                prefersLightInk: true
            )
        case .amber:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0xE8C26E), 0), (ThemeColor(0xD7AC50), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0xE2B960), 0),
                    (ThemeColor(0xE2B960), 0.11),
                    (ThemeColor(0x6E5D38), 0.34),
                    (ThemeColor(0x2B271F), 0.68),
                    (ThemeColor(0x121418), 1)
                ]),
                solid: ThemeColor(0xE2B960),
                ink: ThemeColor(0x17181A),
                sub: ThemeColor(0x503F1B),
                gauge: ThemeColor(0x17181A),
                gaugeTrack: .rgba(23, 24, 26, 0.20),
                accent: ThemeColor(0xE2B960),
                accentInk: ThemeColor(0x17181A),
                decStroke: .rgba(23, 24, 26, 0.16),
                decFill: .rgba(255, 255, 255, 0.24),
                glowA: .rgba(255, 245, 214, 0.45),
                glowB: .rgba(176, 125, 24, 0.30),
                rim: .rgba(255, 255, 255, 0.36),
                perf: .rgba(23, 24, 26, 0.20),
                pill: .rgba(23, 24, 26, 0.09),
                prefersLightInk: false
            )
        case .obsidian:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0x323845), 0), (ThemeColor(0x242933), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0x2D3340), 0),
                    (ThemeColor(0x2D3340), 0.12),
                    (ThemeColor(0x222630), 0.40),
                    (ThemeColor(0x171A20), 0.74),
                    (ThemeColor(0x121418), 1)
                ]),
                solid: ThemeColor(0x2B303B),
                ink: ThemeColor(0xF0F2F6),
                sub: ThemeColor(0x9CA4B2),
                gauge: ThemeColor(0xE2E6EE),
                gaugeTrack: .rgba(255, 255, 255, 0.14),
                accent: ThemeColor(0xE2E6EE),
                accentInk: ThemeColor(0x17181A),
                decStroke: .rgba(255, 255, 255, 0.14),
                decFill: .rgba(255, 255, 255, 0.07),
                glowA: .rgba(210, 220, 238, 0.16),
                glowB: .rgba(120, 134, 160, 0.15),
                rim: .rgba(255, 255, 255, 0.18),
                perf: .rgba(255, 255, 255, 0.14),
                pill: .rgba(255, 255, 255, 0.10),
                prefersLightInk: true
            )
        case .fjord:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0x233B57), 0), (ThemeColor(0x18293D), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0x1E344E), 0),
                    (ThemeColor(0x1E344E), 0.12),
                    (ThemeColor(0x19293D), 0.38),
                    (ThemeColor(0x141C27), 0.72),
                    (ThemeColor(0x121418), 1)
                ]),
                solid: ThemeColor(0x1D324A),
                ink: ThemeColor(0xE5EFFA),
                sub: ThemeColor(0x8FAFD2),
                gauge: ThemeColor(0x7BB3F0),
                gaugeTrack: .rgba(155, 200, 250, 0.16),
                accent: ThemeColor(0x3B6FA8),
                accentInk: ThemeColor(0xF4F9FF),
                decStroke: .rgba(155, 200, 250, 0.16),
                decFill: .rgba(155, 200, 250, 0.08),
                glowA: .rgba(116, 174, 242, 0.22),
                glowB: .rgba(52, 110, 178, 0.22),
                rim: .rgba(180, 215, 255, 0.18),
                perf: .rgba(155, 200, 250, 0.16),
                pill: .rgba(155, 200, 250, 0.12),
                prefersLightInk: true
            )
        case .celadon:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0x223C33), 0), (ThemeColor(0x172A23), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0x1D352C), 0),
                    (ThemeColor(0x1D352C), 0.12),
                    (ThemeColor(0x182923), 0.38),
                    (ThemeColor(0x141C1A), 0.72),
                    (ThemeColor(0x121418), 1)
                ]),
                solid: ThemeColor(0x1C322A),
                ink: ThemeColor(0xE3F2EB),
                sub: ThemeColor(0x8BB6A4),
                gauge: ThemeColor(0x6DC4A2),
                gaugeTrack: .rgba(135, 215, 182, 0.16),
                accent: ThemeColor(0x357F65),
                accentInk: ThemeColor(0xF2FBF7),
                decStroke: .rgba(135, 215, 182, 0.16),
                decFill: .rgba(135, 215, 182, 0.08),
                glowA: .rgba(106, 196, 160, 0.20),
                glowB: .rgba(45, 126, 96, 0.22),
                rim: .rgba(165, 232, 204, 0.18),
                perf: .rgba(135, 215, 182, 0.16),
                pill: .rgba(135, 215, 182, 0.12),
                prefersLightInk: true
            )
        case .sand:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0x39322A), 0), (ThemeColor(0x29231D), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0x332C24), 0),
                    (ThemeColor(0x332C24), 0.12),
                    (ThemeColor(0x26221D), 0.38),
                    (ThemeColor(0x191817), 0.72),
                    (ThemeColor(0x121418), 1)
                ]),
                solid: ThemeColor(0x312B24),
                ink: ThemeColor(0xF2ECE2),
                sub: ThemeColor(0xB6A693),
                gauge: ThemeColor(0xD7B082),
                gaugeTrack: .rgba(225, 192, 150, 0.16),
                accent: ThemeColor(0x9A744B),
                accentInk: ThemeColor(0xFFFBF5),
                decStroke: .rgba(225, 192, 150, 0.16),
                decFill: .rgba(225, 192, 150, 0.08),
                glowA: .rgba(224, 186, 138, 0.18),
                glowB: .rgba(148, 108, 64, 0.22),
                rim: .rgba(242, 216, 184, 0.16),
                perf: .rgba(225, 192, 150, 0.16),
                pill: .rgba(225, 192, 150, 0.12),
                prefersLightInk: true
            )
        case .iris:
            return AppThemePalette(
                header: ThemeGradient([(ThemeColor(0x302C48), 0), (ThemeColor(0x221F34), 1)]),
                wash: ThemeGradient([
                    (ThemeColor(0x2A2640), 0),
                    (ThemeColor(0x2A2640), 0.12),
                    (ThemeColor(0x211E32), 0.38),
                    (ThemeColor(0x171620), 0.72),
                    (ThemeColor(0x121418), 1)
                ]),
                solid: ThemeColor(0x28253C),
                ink: ThemeColor(0xEDEBF9),
                sub: ThemeColor(0xA8A1CF),
                gauge: ThemeColor(0xA598EE),
                gaugeTrack: .rgba(182, 172, 245, 0.16),
                accent: ThemeColor(0x6B5EC0),
                accentInk: ThemeColor(0xF8F7FF),
                decStroke: .rgba(182, 172, 245, 0.16),
                decFill: .rgba(182, 172, 245, 0.08),
                glowA: .rgba(164, 152, 240, 0.20),
                glowB: .rgba(98, 84, 186, 0.22),
                rim: .rgba(204, 196, 255, 0.16),
                perf: .rgba(182, 172, 245, 0.16),
                pill: .rgba(182, 172, 245, 0.12),
                prefersLightInk: true
            )
        }
    }
}
