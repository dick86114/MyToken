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
    var liquidGlassLightPoint: UnitPoint? = nil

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
                family: family,
                dark: colorScheme == .dark,
                backdrop: reduceTransparency ? .none : glassBackdrop,
                reduceTransparency: reduceTransparency
            )
        case .liquidGlass:
            PopoverLiquidGlassSurface(
                palette: palette,
                family: family,
                dark: colorScheme == .dark,
                backdrop: reduceTransparency ? .none : glassBackdrop,
                reduceTransparency: reduceTransparency,
                externalLightPoint: liquidGlassLightPoint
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
    let family: AppThemeFamily
    let dark: Bool
    let backdrop: PopoverGlassBackdrop
    let reduceTransparency: Bool

    @Environment(\.displayScale) private var displayScale
    @State private var context: PopoverGlassScreenContext?
    @State private var rendered: RenderedGlass?

    private struct RenderedGlass {
        let key: PopoverGlassWallpaperKey
        let image: NSImage
    }

    var body: some View {
        GeometryReader { geometry in
            let size = geometry.size
            if reduceTransparency {
                // 降低透明度：去掉壁纸与 blur，用近乎不透明的 wash 保证可读性。
                palette.wash.verticalGradient
                    .opacity(PopoverGlassStyle.reduceTransparencyOpacity)
            } else if backdrop == .system {
                wallpaperGlass(size: size)
            } else {
                simulatedGlass(size: size)
            }
        }
    }

    /// 设置页缩略图/实时预览：透出调用方底板，用同一套 tint 与折光。
    private func simulatedGlass(size: CGSize) -> some View {
        ZStack {
            PopoverGlassWash(palette: palette, dark: dark, height: max(1, size.height))
            PopoverGlassRim(dark: dark)
            PopoverGlassEdgeOverlay(dark: dark)
        }
    }

    /// 弹窗：取当前桌面壁纸在弹窗位置的画面，按设计稿做轻模糊、染色与圆角折射。
    @ViewBuilder
    private func wallpaperGlass(size: CGSize) -> some View {
        let scale = min(max(context?.backingScale ?? displayScale, 1), 2)
        let key = context.map {
            PopoverGlassWallpaperKey(
                context: $0,
                pointSize: size,
                scale: scale,
                family: family,
                dark: dark
            )
        }
        let cached = key.flatMap { PopoverGlassImageCache.shared.image(for: $0) }
        let image = cached ?? (rendered?.key == key ? rendered?.image : nil)

        ZStack {
            if image == nil {
                // 壁纸未就绪、读不到或背后不是桌面时的通透兜底。
                PopoverFallbackGlassMaterial(palette: palette, dark: dark)
            }
            if let image {
                Image(nsImage: image)
                    .resizable()
                    .interpolation(.high)
                    .frame(width: size.width, height: size.height)
            }
            PopoverGlassEdgeOverlay(dark: dark)
        }
        .background {
            PopoverGlassWindowProbe { newContext in
                if newContext != context {
                    context = newContext
                }
            }
        }
        .task(id: key) {
            guard let key, let context, context.wallpaperURL != nil else { return }
            guard cached == nil else { return }
            rendered = nil
            guard PopoverGlassDesktopProbe.isDesktopVisible(
                behind: context.contentFrame
            ) else {
                return
            }
            let generated = await Task.detached(priority: .userInitiated) {
                PopoverGlassWallpaperRenderer.makeImage(for: key, palette: palette)
            }.value
            guard let generated, !Task.isCancelled else { return }
            let image = NSImage(cgImage: generated, size: size)
            PopoverGlassImageCache.shared.store(image, for: key)
            rendered = RenderedGlass(key: key, image: image)
        }
    }
}

/// 系统材质兜底：比 underWindowBackground 更通透的一档，再叠同样的 tint 与折光。
private struct PopoverFallbackGlassMaterial: View {
    let palette: AppThemePalette
    let dark: Bool

    var body: some View {
        GeometryReader { geometry in
            ZStack {
                PopoverTransparentVisualEffectBackground()
                PopoverGlassWash(palette: palette, dark: dark, height: max(1, geometry.size.height))
                PopoverGlassRim(dark: dark)
            }
        }
    }
}

private struct PopoverTransparentVisualEffectBackground: NSViewRepresentable {
    func makeNSView(context: Context) -> NSVisualEffectView {
        let view = NSVisualEffectView()
        view.material = .selection
        view.blendingMode = .behindWindow
        view.state = .active
        view.isEmphasized = false
        return view
    }

    func updateNSView(_ nsView: NSVisualEffectView, context: Context) {}
}

/// 读取弹窗窗口的屏幕位置、缩放与壁纸 URL；窗口移动/换屏/换壁纸时重新上报。
private struct PopoverGlassWindowProbe: NSViewRepresentable {
    let onChange: (PopoverGlassScreenContext?) -> Void

    func makeNSView(context: Context) -> PopoverGlassProbeView {
        let view = PopoverGlassProbeView()
        view.onChange = onChange
        return view
    }

    func updateNSView(_ nsView: PopoverGlassProbeView, context: Context) {
        nsView.onChange = onChange
        nsView.scheduleRefresh(after: 0)
    }

    static func dismantleNSView(_ nsView: PopoverGlassProbeView, coordinator: ()) {
        nsView.stop()
    }
}

private final class PopoverGlassProbeView: NSView {
    var onChange: ((PopoverGlassScreenContext?) -> Void)?
    private var observers: [NSObjectProtocol] = []

    override func hitTest(_ point: NSPoint) -> NSView? { nil }

    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        installObservers()
        // 弹窗在内容创建后才移动到最终位置，补几次读取即可，不做逐帧轮询。
        scheduleRefresh(after: 0)
        scheduleRefresh(after: 0.12)
        scheduleRefresh(after: 0.35)
    }

    override func viewDidChangeBackingProperties() {
        super.viewDidChangeBackingProperties()
        scheduleRefresh(after: 0)
    }

    func scheduleRefresh(after delay: TimeInterval) {
        DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
            self?.refresh()
        }
    }

    func stop() {
        removeObservers()
        onChange = nil
    }

    private func installObservers() {
        removeObservers()
        guard let window else { return }
        let center = NotificationCenter.default
        for name in [
            NSWindow.didMoveNotification,
            NSWindow.didResizeNotification,
            NSWindow.didChangeScreenNotification
        ] {
            observers.append(
                center.addObserver(forName: name, object: window, queue: .main) { [weak self] _ in
                    self?.scheduleRefresh(after: 0)
                }
            )
        }
        observers.append(
            center.addObserver(
                forName: NSApplication.didChangeScreenParametersNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.scheduleRefresh(after: 0.1)
            }
        )
    }

    private func removeObservers() {
        for observer in observers {
            NotificationCenter.default.removeObserver(observer)
        }
        observers.removeAll()
    }

    private func refresh() {
        guard let window,
              let screen = window.screen,
              let content = window.contentView
        else {
            onChange?(nil)
            return
        }

        let contentFrame = window.convertToScreen(
            content.convert(content.bounds, to: nil)
        )
        let wallpaperURL = NSWorkspace.shared.desktopImageURL(for: screen)
        var modified: TimeInterval = 0
        if let wallpaperURL,
           let values = try? wallpaperURL.resourceValues(
               forKeys: [.contentModificationDateKey]
           ),
           let date = values.contentModificationDate {
            modified = date.timeIntervalSince1970
        }

        onChange?(
            PopoverGlassScreenContext(
                screenFrame: screen.frame,
                contentFrame: contentFrame,
                backingScale: window.backingScaleFactor,
                wallpaperURL: wallpaperURL,
                wallpaperModified: modified
            )
        )
    }
}

/// 设计稿 `.glass-surface::after` 的 1px 内描边与顶部内高光、底部内暗边。
private struct PopoverGlassEdgeOverlay: View {
    let dark: Bool

    var body: some View {
        GeometryReader { geometry in
            let radius = min(
                PopoverVisualPolicy.cornerRadius(for: .outer),
                min(geometry.size.width, geometry.size.height) / 2
            )
            let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)

            ZStack {
                shape.strokeBorder(
                    Color.white.opacity(dark ? 0.30 : 0.27),
                    lineWidth: 1
                )

                VStack(spacing: 0) {
                    Rectangle()
                        .fill(Color.white.opacity(dark ? 0.33 : 0.50))
                        .frame(height: 1)

                    Spacer(minLength: 0)

                    Rectangle()
                        .fill(
                            dark
                                ? ThemeColor(0x13253E).color.opacity(0.40)
                                : ThemeColor(0x283E56).color.opacity(0.14)
                        )
                        .frame(height: 1)
                }
            }
            .clipShape(shape)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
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

// MARK: - 极透液态玻璃（方案 A：macOS 26/27 Clear）

private struct PopoverLiquidGlassSurface: View {
    let palette: AppThemePalette
    let family: AppThemeFamily
    let dark: Bool
    let backdrop: PopoverGlassBackdrop
    let reduceTransparency: Bool
    var externalLightPoint: UnitPoint? = nil

    @Environment(\.displayScale) private var displayScale
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var context: PopoverGlassScreenContext?
    @State private var desktopVisible = true
    @State private var rendered: RenderedLiquidGlass?
    @State private var pointerLightPoint = PopoverLiquidGlassRimOverlay.defaultLightPoint

    private struct RenderedLiquidGlass {
        let key: PopoverGlassWallpaperKey
        let image: NSImage
    }

    private var activeLightPoint: UnitPoint {
        if reduceMotion {
            return PopoverLiquidGlassRimOverlay.defaultLightPoint
        }
        return externalLightPoint ?? pointerLightPoint
    }

    var body: some View {
        let tintOpacity = PopoverLiquidGlassStyle.tintOpacity(dark: dark)
        if reduceTransparency {
            palette.wash.verticalGradient
                .opacity(PopoverGlassStyle.reduceTransparencyOpacity)
        } else if backdrop == .system {
            GeometryReader { geometry in
                systemLiquidGlass(size: geometry.size, tintOpacity: tintOpacity)
            }
        } else {
            ZStack {
                palette.wash.verticalGradient
                    .opacity(tintOpacity)
                PopoverLiquidGlassRimOverlay(dark: dark, lightPoint: activeLightPoint)
            }
        }
    }

    @ViewBuilder
    private func systemLiquidGlass(size: CGSize, tintOpacity: Double) -> some View {
        let scale = min(max(context?.backingScale ?? displayScale, 1), 2)
        let key = context.map {
            PopoverGlassWallpaperKey(
                context: $0,
                pointSize: size,
                scale: scale,
                family: family,
                dark: dark
            )
        }
        let cached = key.flatMap { PopoverLiquidGlassImageCache.shared.image(for: $0) }
        let image = desktopVisible
            ? (cached ?? (rendered?.key == key ? rendered?.image : nil))
            : nil

        ZStack {
            if image == nil {
                fallbackClearGlass(tintOpacity: tintOpacity)
            }
            if let image {
                Image(nsImage: image)
                    .resizable()
                    .interpolation(.high)
                    .frame(width: size.width, height: size.height)
            }
            PopoverLiquidGlassRimOverlay(dark: dark, lightPoint: activeLightPoint)
        }
        .background {
            PopoverGlassWindowProbe { newContext in
                if newContext != context {
                    context = newContext
                }
            }
            if !reduceMotion, externalLightPoint == nil {
                PopoverLiquidGlassPointerTracker(
                    onMove: { point in
                        pointerLightPoint = point
                    },
                    onExit: {
                        withAnimation(.spring(response: 0.45, dampingFraction: 0.85)) {
                            pointerLightPoint = PopoverLiquidGlassRimOverlay.defaultLightPoint
                        }
                    }
                )
            }
        }
        .task(id: key) {
            guard let key, let context, context.wallpaperURL != nil else { return }
            guard PopoverGlassDesktopProbe.isDesktopVisible(behind: context.contentFrame) else {
                desktopVisible = false
                rendered = nil
                return
            }
            desktopVisible = true
            guard cached == nil else { return }
            rendered = nil
            let generated = await Task.detached(priority: .userInitiated) {
                PopoverLiquidGlassWallpaperRenderer.makeImage(for: key, palette: palette)
            }.value
            guard let generated, !Task.isCancelled else { return }
            let image = NSImage(cgImage: generated, size: size)
            PopoverLiquidGlassImageCache.shared.store(image, for: key)
            rendered = RenderedLiquidGlass(key: key, image: image)
        }
    }

    @ViewBuilder
    private func fallbackClearGlass(tintOpacity: Double) -> some View {
        if #available(macOS 26.0, *) {
            let baseColor = palette.wash.stops.first?.color ?? palette.solid
            let tintColor = NSColor(
                srgbRed: baseColor.red,
                green: baseColor.green,
                blue: baseColor.blue,
                alpha: tintOpacity
            )
            PopoverNativeClearGlassBackground(tintColor: tintColor)
        } else {
            ZStack {
                PopoverTransparentVisualEffectBackground()
                palette.wash.verticalGradient
                    .opacity(tintOpacity)
            }
        }
    }
}

/// `effectIsInteractive` 仅在 macOS 27 SDK 中声明，CI 仍使用 macOS 26 SDK，
/// 编译期直接引用该成员会报错。这里通过 Objective-C 运行时按需访问：
/// 运行在 macOS 27 时保留可交互玻璃效果，旧系统与旧 SDK 下自动跳过。
@available(macOS 26.0, *)
@MainActor
private enum PopoverGlassEffectInteractivity {
    private static var getterSelector: Selector { NSSelectorFromString("effectIsInteractive") }
    private static var setterSelector: Selector { NSSelectorFromString("setEffectIsInteractive:") }

    static func isInteractive(of view: NSGlassEffectView) -> Bool? {
        guard view.responds(to: getterSelector) else { return nil }
        return view.value(forKey: "effectIsInteractive") as? Bool
    }

    static func set(_ isInteractive: Bool, on view: NSGlassEffectView) {
        guard view.responds(to: setterSelector) else { return }
        view.setValue(isInteractive, forKey: "effectIsInteractive")
    }

    static func enable(on view: NSGlassEffectView) {
        set(true, on: view)
    }
}

@available(macOS 26.0, *)
private struct PopoverNativeClearGlassBackground: NSViewRepresentable {
    let tintColor: NSColor

    func makeNSView(context: Context) -> PopoverClearGlassHostView {
        let view = PopoverClearGlassHostView()
        view.style = .clear
        view.tintColor = tintColor
        view.cornerRadius = PopoverVisualPolicy.cornerRadius(for: .outer)
        PopoverGlassEffectInteractivity.enable(on: view)
        return view
    }

    func updateNSView(_ nsView: PopoverClearGlassHostView, context: Context) {
        nsView.style = .clear
        nsView.tintColor = tintColor
        nsView.cornerRadius = PopoverVisualPolicy.cornerRadius(for: .outer)
        PopoverGlassEffectInteractivity.enable(on: nsView)
        nsView.applyClearStyleToPopoverFrame()
    }

    static func dismantleNSView(_ nsView: PopoverClearGlassHostView, coordinator: ()) {
        nsView.restorePopoverFrameGlassStyle()
    }
}

@available(macOS 26.0, *)
private final class PopoverClearGlassHostView: NSGlassEffectView {
    private struct SavedFrameGlassState {
        let view: NSGlassEffectView
        let style: NSGlassEffectView.Style
        let tintColor: NSColor?
        let isInteractive: Bool?
    }

    private var savedFrameStyles: [ObjectIdentifier: SavedFrameGlassState] = [:]

    override func viewWillMove(toWindow newWindow: NSWindow?) {
        if newWindow == nil {
            restorePopoverFrameGlassStyle()
        }
        super.viewWillMove(toWindow: newWindow)
    }

    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        applyClearStyleToPopoverFrame()
    }

    func applyClearStyleToPopoverFrame() {
        guard let frameRoot = window?.contentView?.superview else {
            isHidden = false
            return
        }
        let frameGlassViews = descendantGlassViews(in: frameRoot).filter { $0 !== self }
        for glassView in frameGlassViews {
            let key = ObjectIdentifier(glassView)
            if savedFrameStyles[key] == nil {
                let interactive = PopoverGlassEffectInteractivity.isInteractive(of: glassView)
                savedFrameStyles[key] = SavedFrameGlassState(
                    view: glassView,
                    style: glassView.style,
                    tintColor: glassView.tintColor,
                    isInteractive: interactive
                )
            }
            if glassView.style != .clear {
                glassView.style = .clear
            }
            glassView.tintColor = tintColor
            PopoverGlassEffectInteractivity.enable(on: glassView)
        }
        // 外框已有 NSGlassEffectView 时隐藏宿主视图，避免弹窗内容与外框叠加两次系统模糊。
        isHidden = !frameGlassViews.isEmpty
    }

    func restorePopoverFrameGlassStyle() {
        for entry in savedFrameStyles.values {
            entry.view.style = entry.style
            entry.view.tintColor = entry.tintColor
            if let isInteractive = entry.isInteractive {
                PopoverGlassEffectInteractivity.set(isInteractive, on: entry.view)
            }
        }
        savedFrameStyles.removeAll()
        isHidden = false
    }

    private func descendantGlassViews(in root: NSView) -> [NSGlassEffectView] {
        var result: [NSGlassEffectView] = []
        if let glass = root as? NSGlassEffectView {
            result.append(glass)
        }
        for subview in root.subviews {
            result.append(contentsOf: descendantGlassViews(in: subview))
        }
        return result
    }
}

/// 零空闲功耗、零点击拦截的鼠标位置探针，用于驱动极透液态玻璃的边缘跟随光效。
private struct PopoverLiquidGlassPointerTracker: NSViewRepresentable {
    let onMove: (UnitPoint) -> Void
    let onExit: () -> Void

    func makeNSView(context: Context) -> PopoverLiquidGlassPointerTrackerView {
        let view = PopoverLiquidGlassPointerTrackerView()
        view.onMove = onMove
        view.onExit = onExit
        return view
    }

    func updateNSView(_ nsView: PopoverLiquidGlassPointerTrackerView, context: Context) {
        nsView.onMove = onMove
        nsView.onExit = onExit
        nsView.installMonitorIfNeeded()
    }

    static func dismantleNSView(_ nsView: PopoverLiquidGlassPointerTrackerView, coordinator: ()) {
        nsView.stop()
    }
}

private final class PopoverLiquidGlassPointerTrackerView: NSView {
    var onMove: ((UnitPoint) -> Void)?
    var onExit: (() -> Void)?
    nonisolated(unsafe) private var eventMonitor: Any?
    private var trackingArea: NSTrackingArea?

    deinit {
        if let eventMonitor {
            NSEvent.removeMonitor(eventMonitor)
        }
    }

    override func hitTest(_ point: NSPoint) -> NSView? { nil }

    override func viewWillMove(toWindow newWindow: NSWindow?) {
        if newWindow == nil {
            removeMonitor()
        }
        super.viewWillMove(toWindow: newWindow)
    }

    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        installMonitorIfNeeded()
    }

    override func updateTrackingAreas() {
        super.updateTrackingAreas()
        if let trackingArea {
            removeTrackingArea(trackingArea)
        }
        let area = NSTrackingArea(
            rect: .zero,
            options: [.mouseEnteredAndExited, .activeAlways, .inVisibleRect],
            owner: self,
            userInfo: nil
        )
        addTrackingArea(area)
        trackingArea = area
    }

    override func mouseExited(with event: NSEvent) {
        super.mouseExited(with: event)
        onExit?()
    }

    func installMonitorIfNeeded() {
        guard window != nil, eventMonitor == nil else { return }
        eventMonitor = NSEvent.addLocalMonitorForEvents(
            matching: [.mouseMoved, .leftMouseDragged]
        ) { [weak self] event in
            self?.handlePointerEvent(event)
            return event
        }
    }

    func stop() {
        removeMonitor()
        onMove = nil
        onExit = nil
    }

    private func removeMonitor() {
        if let eventMonitor {
            NSEvent.removeMonitor(eventMonitor)
            self.eventMonitor = nil
        }
    }

    private func handlePointerEvent(_ event: NSEvent) {
        guard let window, event.window === window else { return }
        guard bounds.width > 1, bounds.height > 1 else { return }
        let localPoint = convert(event.locationInWindow, from: nil)
        guard bounds.contains(localPoint) else { return }
        let unitX = min(max(localPoint.x / bounds.width, 0), 1)
        // AppKit 默认左下为原点，SwiftUI UnitPoint 左上为原点。
        let unitY = min(max(1 - localPoint.y / bounds.height, 0), 1)
        onMove?(UnitPoint(x: unitX, y: unitY))
    }
}

/// 方案 A 的动态液态镜面高光：随鼠标移动的表面微光、双向液态边缘高光与内侧折射辉光。
struct PopoverLiquidGlassRimOverlay: View {
    static let defaultLightPoint = UnitPoint(x: 0.22, y: 0.14)

    let dark: Bool
    var cornerRadius: CGFloat = PopoverVisualPolicy.cornerRadius(for: .outer)
    var lightPoint: UnitPoint = PopoverLiquidGlassRimOverlay.defaultLightPoint

    var body: some View {
        GeometryReader { geometry in
            let radius = min(
                cornerRadius,
                min(geometry.size.width, geometry.size.height) / 2
            )
            let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
            let maxDimension = max(1, max(geometry.size.width, geometry.size.height))
            let oppositePoint = UnitPoint(x: 1 - lightPoint.x, y: 1 - lightPoint.y)

            ZStack {
                shape.fill(
                    RadialGradient(
                        stops: [
                            .init(color: Color.white.opacity(dark ? 0.09 : 0.15), location: 0),
                            .init(color: .clear, location: 1)
                        ],
                        center: lightPoint,
                        startRadius: 0,
                        endRadius: maxDimension * 0.62
                    )
                )

                shape.strokeBorder(
                    Color.white.opacity(dark ? 0.22 : 0.44),
                    lineWidth: 1
                )

                shape.strokeBorder(
                    RadialGradient(
                        stops: [
                            .init(color: Color.white.opacity(dark ? 0.86 : 1.0), location: 0),
                            .init(color: Color.white.opacity(dark ? 0.30 : 0.56), location: 0.48),
                            .init(color: .clear, location: 1)
                        ],
                        center: lightPoint,
                        startRadius: 0,
                        endRadius: maxDimension * 0.48
                    ),
                    lineWidth: 2.0
                )

                shape.strokeBorder(
                    RadialGradient(
                        stops: [
                            .init(color: Color.white.opacity(dark ? 0.32 : 0.54), location: 0),
                            .init(color: .clear, location: 1)
                        ],
                        center: oppositePoint,
                        startRadius: 0,
                        endRadius: maxDimension * 0.34
                    ),
                    lineWidth: 1.4
                )

                RoundedRectangle(cornerRadius: max(0, radius - 2.5), style: .continuous)
                    .strokeBorder(
                        RadialGradient(
                            stops: [
                                .init(color: Color.white.opacity(dark ? 0.30 : 0.52), location: 0),
                                .init(color: Color.white.opacity(dark ? 0.08 : 0.16), location: 0.55),
                                .init(color: .clear, location: 1)
                            ],
                            center: lightPoint,
                            startRadius: 0,
                            endRadius: maxDimension * 0.52
                        ),
                        lineWidth: 3.6
                    )
                    .padding(2.5)
                    .blur(radius: 1.3)
                    .clipShape(shape)
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}
