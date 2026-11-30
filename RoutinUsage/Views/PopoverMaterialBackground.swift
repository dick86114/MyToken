import AppKit
import SwiftUI

// MARK: - 缓存

struct PopoverMaterialImageKey: Hashable {
    let material: AppDecoration
    let family: AppThemeFamily
    let dark: Bool
    let pixelWidth: Int
    let pixelHeight: Int
    let scale: CGFloat
}

/// 材质纹理缓存：按材质、主题、明暗、像素尺寸和缩放复用 NSImage。
/// 纹理只在首次生成、窗口 resize、主题/明暗切换时重绘，滚动与动画不触发。
@MainActor
final class PopoverMaterialImageCache {
    static let shared = PopoverMaterialImageCache()

    private var images: [PopoverMaterialImageKey: NSImage] = [:]
    private var order: [PopoverMaterialImageKey] = []
    private let limit = 8

    func image(for key: PopoverMaterialImageKey) -> NSImage? {
        images[key]
    }

    func store(_ image: NSImage, for key: PopoverMaterialImageKey) {
        if images[key] == nil {
            order.append(key)
        }
        images[key] = image
        while order.count > limit {
            images[order.removeFirst()] = nil
        }
    }
}

// MARK: - 材质填充

enum PopoverGlassBackdrop: Equatable {
    /// 弹窗：交给系统在窗口背后做真实壁纸模糊。
    case system
    /// 设置缩略图 / 实时预览：透出调用方已经画好的底板。
    case none
}

/// 一块覆盖整个弹窗底面的材质。非纹理材质返回 wash 渐变，玻璃返回系统模糊 + tint + 折光。
struct PopoverMaterialFill: View {
    let material: AppDecoration
    let family: AppThemeFamily
    let palette: AppThemePalette
    var glassBackdrop: PopoverGlassBackdrop = .none

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    @ViewBuilder
    var body: some View {
        switch material {
        case .none:
            palette.wash.verticalGradient
        case .paper, .metal, .crease:
            PopoverMaterialTextureView(
                material: material,
                family: family,
                palette: palette,
                dark: colorScheme == .dark
            )
        case .glass:
            PopoverGlassSurface(
                palette: palette,
                dark: colorScheme == .dark,
                backdrop: reduceTransparency ? .none : glassBackdrop,
                reduceTransparency: reduceTransparency
            )
        }
    }
}

// MARK: - 静态纹理

private struct PopoverMaterialTextureView: View {
    let material: AppDecoration
    let family: AppThemeFamily
    let palette: AppThemePalette
    let dark: Bool

    @Environment(\.displayScale) private var displayScale
    @State private var rendered: RenderedTexture?

    private struct RenderedTexture {
        let key: PopoverMaterialImageKey
        let image: NSImage
    }

    var body: some View {
        GeometryReader { geometry in
            let size = geometry.size
            let scale = min(max(displayScale, 1), 2)
            let key = PopoverMaterialImageKey(
                material: material,
                family: family,
                dark: dark,
                pixelWidth: max(1, Int((size.width * scale).rounded())),
                pixelHeight: max(1, Int((size.height * scale).rounded())),
                scale: scale
            )
            let cached = PopoverMaterialImageCache.shared.image(for: key)
            let image = cached ?? (rendered?.key == key ? rendered?.image : nil)

            ZStack {
                // 生成期间先用 wash 占位，避免弹窗出现空白或卡顿。
                palette.wash.verticalGradient
                if let image {
                    Image(nsImage: image)
                        .resizable()
                        .interpolation(.none)
                        .frame(width: size.width, height: size.height)
                }
            }
            .task(id: key) {
                guard cached == nil else { return }
                rendered = nil
                let generated = await Task.detached(priority: .userInitiated) {
                    PopoverMaterialRenderer.image(
                        material: material,
                        palette: palette,
                        pointSize: size,
                        scale: scale
                    )
                }.value
                guard let generated, !Task.isCancelled else { return }
                let image = NSImage(cgImage: generated, size: size)
                PopoverMaterialImageCache.shared.store(image, for: key)
                rendered = RenderedTexture(key: key, image: image)
            }
        }
    }
}

// MARK: - 液态玻璃

private struct PopoverGlassSurface: View {
    let palette: AppThemePalette
    let dark: Bool
    let backdrop: PopoverGlassBackdrop
    let reduceTransparency: Bool

    var body: some View {
        GeometryReader { geometry in
            let height = max(1, geometry.size.height)
            if reduceTransparency {
                // 降低透明度：去掉 blur，用近乎不透明的 wash 保证可读性。
                palette.wash.verticalGradient
                    .opacity(PopoverGlassStyle.reduceTransparencyOpacity)
            } else {
                ZStack {
                    if backdrop == .system {
                        PopoverVisualEffectBackground()
                    }
                    PopoverGlassWash(palette: palette, dark: dark, height: height)
                    PopoverGlassRim(dark: dark)
                }
            }
        }
    }
}

private struct PopoverVisualEffectBackground: NSViewRepresentable {
    func makeNSView(context: Context) -> NSVisualEffectView {
        let view = NSVisualEffectView()
        view.material = .underWindowBackground
        view.blendingMode = .behindWindow
        view.state = .active
        view.isEmphasized = false
        return view
    }

    func updateNSView(_ nsView: NSVisualEffectView, context: Context) {}
}

/// 按设计稿 tint 公式逐行混合 wash：顶部/底部由 veil 抬高不透明度，中部更透。
private struct PopoverGlassWash: View {
    let palette: AppThemePalette
    let dark: Bool
    let height: CGFloat

    var body: some View {
        LinearGradient(stops: stops, startPoint: .top, endPoint: .bottom)
    }

    private var stops: [Gradient.Stop] {
        let count = 24
        return (0...count).map { index in
            let location = CGFloat(index) / CGFloat(count)
            let color = washColor(at: location)
            let tint = PopoverGlassStyle.tint(
                offsetFromTop: Double(location * height),
                height: Double(height),
                dark: dark
            )
            return Gradient.Stop(color: color.opacity(tint), location: location)
        }
    }

    private func washColor(at location: CGFloat) -> Color {
        let stops = palette.wash.stops
        guard let first = stops.first else { return .clear }
        if location <= first.location {
            return first.color.color
        }
        for index in 1..<stops.count {
            let lower = stops[index - 1]
            let upper = stops[index]
            guard location <= upper.location else { continue }
            let span = upper.location - lower.location
            let mix = span > 0 ? (location - lower.location) / span : 0
            return ThemeColor(
                red: lower.color.red + (upper.color.red - lower.color.red) * mix,
                green: lower.color.green + (upper.color.green - lower.color.green) * mix,
                blue: lower.color.blue + (upper.color.blue - lower.color.blue) * mix,
                alpha: lower.color.alpha + (upper.color.alpha - lower.color.alpha) * mix
            ).color
        }
        return stops[stops.count - 1].color.color
    }
}

/// 圆角折光的近似：沿圆角内侧叠加随位置变化的高光与暗边。
private struct PopoverGlassRim: View {
    let dark: Bool

    var body: some View {
        Canvas { context, size in
            guard size.width > 2, size.height > 2 else { return }
            let radius = min(
                PopoverGlassStyle.cornerRadius,
                min(size.width, size.height) / 2
            )
            let topPoint = CGPoint(x: size.width * 0.5, y: 0)
            let bottomPoint = CGPoint(x: size.width * 0.5, y: size.height)

            // 1px 内描边：上方受光、下方落暗，模拟玻璃边缘。
            let borderRect = CGRect(origin: .zero, size: size).insetBy(dx: 0.5, dy: 0.5)
            let border = Path(
                roundedRect: borderRect,
                cornerRadius: max(0, radius - 0.5),
                style: .continuous
            )
            context.stroke(
                border,
                with: .linearGradient(
                    Gradient(stops: [
                        .init(color: Color.white.opacity(dark ? 0.34 : 0.58), location: 0),
                        .init(color: Color.white.opacity(dark ? 0.08 : 0.16), location: 0.44),
                        .init(color: Color.black.opacity(dark ? 0.30 : 0.16), location: 1)
                    ]),
                    startPoint: topPoint,
                    endPoint: bottomPoint
                ),
                lineWidth: 1
            )

            // 内侧折射带：更宽、更淡，让圆角看起来有厚度。
            let innerRect = borderRect.insetBy(dx: 1.5, dy: 1.5)
            let inner = Path(
                roundedRect: innerRect,
                cornerRadius: max(0, radius - 2),
                style: .continuous
            )
            context.stroke(
                inner,
                with: .linearGradient(
                    Gradient(stops: [
                        .init(color: Color.white.opacity(dark ? 0.16 : 0.30), location: 0),
                        .init(color: Color.white.opacity(0.02), location: 0.36),
                        .init(color: Color.black.opacity(dark ? 0.20 : 0.10), location: 1)
                    ]),
                    startPoint: CGPoint(x: 0, y: 0),
                    endPoint: CGPoint(x: size.width, y: size.height)
                ),
                lineWidth: 2.4
            )
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}
