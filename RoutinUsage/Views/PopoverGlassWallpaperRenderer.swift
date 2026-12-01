import AppKit
import CoreImage
import Foundation

/// 弹窗在屏幕上的位置与壁纸信息，由 AppKit 探针在窗口就位后读取。
struct PopoverGlassScreenContext: Equatable {
    let screenFrame: CGRect
    let contentFrame: CGRect
    let backingScale: CGFloat
    let wallpaperURL: URL?
    let wallpaperModified: TimeInterval
}

/// 玻璃底图缓存键：壁纸文件、屏幕、弹窗 frame、明暗/主题与缩放。
/// 只在弹出、移动、换壁纸或切换主题时变化，滚动与动画不会触发重建。
struct PopoverGlassWallpaperKey: Hashable {
    let wallpaperPath: String
    let wallpaperModified: TimeInterval
    let screenX: Double
    let screenY: Double
    let screenWidth: Double
    let screenHeight: Double
    let contentX: Double
    let contentY: Double
    let contentWidth: Double
    let contentHeight: Double
    let pointWidth: Double
    let pointHeight: Double
    let scale: Double
    let family: AppThemeFamily
    let dark: Bool

    init(
        context: PopoverGlassScreenContext,
        pointSize: CGSize,
        scale: CGFloat,
        family: AppThemeFamily,
        dark: Bool
    ) {
        wallpaperPath = context.wallpaperURL?.path ?? ""
        wallpaperModified = context.wallpaperModified
        screenX = Double(context.screenFrame.minX)
        screenY = Double(context.screenFrame.minY)
        screenWidth = Double(context.screenFrame.width)
        screenHeight = Double(context.screenFrame.height)
        contentX = Double(context.contentFrame.minX)
        contentY = Double(context.contentFrame.minY)
        contentWidth = Double(context.contentFrame.width)
        contentHeight = Double(context.contentFrame.height)
        pointWidth = Double(pointSize.width)
        pointHeight = Double(pointSize.height)
        self.scale = Double(scale)
        self.family = family
        self.dark = dark
    }

    var screenFrame: CGRect {
        CGRect(x: screenX, y: screenY, width: screenWidth, height: screenHeight)
    }

    var contentFrame: CGRect {
        CGRect(x: contentX, y: contentY, width: contentWidth, height: contentHeight)
    }

    var pointSize: CGSize {
        CGSize(width: pointWidth, height: pointHeight)
    }
}

@MainActor
final class PopoverGlassImageCache {
    static let shared = PopoverGlassImageCache()

    private var images: [PopoverGlassWallpaperKey: NSImage] = [:]
    private var order: [PopoverGlassWallpaperKey] = []
    private let limit = 8

    func image(for key: PopoverGlassWallpaperKey) -> NSImage? {
        images[key]
    }

    func store(_ image: NSImage, for key: PopoverGlassWallpaperKey) {
        if images[key] == nil {
            order.append(key)
        }
        images[key] = image
        while order.count > limit {
            images[order.removeFirst()] = nil
        }
    }
}

/// 按设计稿 `paintGlass()` 生成液态玻璃底图：
/// 取屏幕壁纸在弹窗位置的内容，1.4pt 轻模糊，按主题 wash 染色，
/// 再用圆角矩形距离场做折射位移与边缘高光。
enum PopoverGlassWallpaperRenderer {
    static let blurRadiusPoints: CGFloat = 1.4

    static func makeImage(
        for key: PopoverGlassWallpaperKey,
        palette: AppThemePalette
    ) -> CGImage? {
        guard !key.wallpaperPath.isEmpty else { return nil }
        let url = URL(fileURLWithPath: key.wallpaperPath)
        guard let wallpaper = PopoverGlassWallpaperSource.shared.image(
            url: url,
            modified: key.wallpaperModified
        ) else {
            return nil
        }

        return render(
            wallpaper: wallpaper,
            palette: palette,
            dark: key.dark,
            screenFrame: key.screenFrame,
            contentFrame: key.contentFrame,
            pointSize: key.pointSize,
            scale: CGFloat(key.scale)
        )
    }

    /// 壁纸以 object-fit: cover、object-position: 50% 48% 铺满屏幕后，
    /// 弹窗区域对应的原图像素裁剪矩形（左上角原点）。
    static func wallpaperCropRect(
        screenFrame: CGRect,
        contentFrame: CGRect,
        imageSize: CGSize
    ) -> CGRect {
        guard screenFrame.width > 0,
              screenFrame.height > 0,
              imageSize.width > 0,
              imageSize.height > 0
        else {
            return .zero
        }

        let cover = max(
            screenFrame.width / imageSize.width,
            screenFrame.height / imageSize.height
        )
        let displayedWidth = imageSize.width * cover
        let displayedHeight = imageSize.height * cover
        let originX = (screenFrame.width - displayedWidth) * 0.5
        let originY = (screenFrame.height - displayedHeight) * 0.48
        let localX = contentFrame.minX - screenFrame.minX
        let localTop = screenFrame.maxY - contentFrame.maxY

        return CGRect(
            x: (localX - originX) / cover,
            y: (localTop - originY) / cover,
            width: contentFrame.width / cover,
            height: contentFrame.height / cover
        )
    }

    // MARK: - 渲染

    private static func render(
        wallpaper: CGImage,
        palette: AppThemePalette,
        dark: Bool,
        screenFrame: CGRect,
        contentFrame: CGRect,
        pointSize: CGSize,
        scale: CGFloat
    ) -> CGImage? {
        let resolvedScale = min(max(scale, 1), 2)
        let pixelWidth = max(1, Int((pointSize.width * resolvedScale).rounded()))
        let pixelHeight = max(1, Int((pointSize.height * resolvedScale).rounded()))
        guard pointSize.width > 1, pointSize.height > 1 else { return nil }

        let crop = wallpaperCropRect(
            screenFrame: screenFrame,
            contentFrame: contentFrame,
            imageSize: CGSize(width: wallpaper.width, height: wallpaper.height)
        )
        guard crop.width > 0, crop.height > 0 else { return nil }

        guard let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) else { return nil }
        guard var basePixels = drawCroppedWallpaper(
            wallpaper,
            crop: crop,
            pixelWidth: pixelWidth,
            pixelHeight: pixelHeight,
            colorSpace: colorSpace
        ) else {
            return nil
        }

        // 设计稿的模糊只有 1.4px（@1.5x），这里按设备像素等比放大。
        guard let blurred = blur(
            pixels: &basePixels,
            pixelWidth: pixelWidth,
            pixelHeight: pixelHeight,
            radius: Double(blurRadiusPoints * resolvedScale),
            colorSpace: colorSpace
        ) else {
            return nil
        }

        return compose(
            wallpaper: blurred,
            pixelWidth: pixelWidth,
            pixelHeight: pixelHeight,
            scale: resolvedScale,
            palette: palette,
            dark: dark,
            colorSpace: colorSpace
        )
    }

    fileprivate static func drawCroppedWallpaper(
        _ wallpaper: CGImage,
        crop: CGRect,
        pixelWidth: Int,
        pixelHeight: Int,
        colorSpace: CGColorSpace
    ) -> [UInt8]? {
        var pixels = [UInt8](repeating: 0, count: pixelWidth * pixelHeight * 4)
        let drew = pixels.withUnsafeMutableBytes { raw -> Bool in
            guard let context = CGContext(
                data: raw.baseAddress,
                width: pixelWidth,
                height: pixelHeight,
                bitsPerComponent: 8,
                bytesPerRow: pixelWidth * 4,
                space: colorSpace,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else {
                return false
            }

            context.setFillColor(CGColor(gray: 0.5, alpha: 1))
            context.fill(CGRect(x: 0, y: 0, width: pixelWidth, height: pixelHeight))
            context.interpolationQuality = .high

            let factorX = Double(pixelWidth) / Double(crop.width)
            let factorY = Double(pixelHeight) / Double(crop.height)
            let imageWidth = Double(wallpaper.width) * factorX
            let imageHeight = Double(wallpaper.height) * factorY
            let drawX = -Double(crop.minX) * factorX
            let drawTop = -Double(crop.minY) * factorY
            let drawY = Double(pixelHeight) - drawTop - imageHeight
            context.draw(
                wallpaper,
                in: CGRect(
                    x: drawX,
                    y: drawY,
                    width: imageWidth,
                    height: imageHeight
                )
            )
            return true
        }
        return drew ? pixels : nil
    }

    fileprivate static func blur(
        pixels: inout [UInt8],
        pixelWidth: Int,
        pixelHeight: Int,
        radius: Double,
        colorSpace: CGColorSpace
    ) -> CGImage? {
        guard let provider = CGDataProvider(data: Data(pixels) as CFData),
              let base = CGImage(
                  width: pixelWidth,
                  height: pixelHeight,
                  bitsPerComponent: 8,
                  bitsPerPixel: 32,
                  bytesPerRow: pixelWidth * 4,
                  space: colorSpace,
                  bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedLast.rawValue),
                  provider: provider,
                  decode: nil,
                  shouldInterpolate: false,
                  intent: .defaultIntent
              )
        else {
            return nil
        }

        let input = CIImage(cgImage: base)
        let output = input
            .clampedToExtent()
            .applyingFilter(
                "CIGaussianBlur",
                parameters: [kCIInputRadiusKey: radius]
            )
            .cropped(to: input.extent)
        return Self.ciContext.createCGImage(output, from: input.extent)
    }

    private static func compose(
        wallpaper: CGImage,
        pixelWidth: Int,
        pixelHeight: Int,
        scale: CGFloat,
        palette: AppThemePalette,
        dark: Bool,
        colorSpace: CGColorSpace
    ) -> CGImage? {
        var source = [UInt8](repeating: 0, count: pixelWidth * pixelHeight * 4)
        let drew = source.withUnsafeMutableBytes { raw -> Bool in
            guard let context = CGContext(
                data: raw.baseAddress,
                width: pixelWidth,
                height: pixelHeight,
                bitsPerComponent: 8,
                bytesPerRow: pixelWidth * 4,
                space: colorSpace,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else {
                return false
            }
            context.draw(
                wallpaper,
                in: CGRect(x: 0, y: 0, width: pixelWidth, height: pixelHeight)
            )
            return true
        }
        guard drew else { return nil }

        let wash = palette.wash.stops.map { stop in
            (
                location: Double(stop.location),
                red: Float(stop.color.red * 255),
                green: Float(stop.color.green * 255),
                blue: Float(stop.color.blue * 255)
            )
        }
        guard wash.count >= 2 else { return nil }

        var tints = [Float](repeating: 0, count: pixelHeight)
        var washR = [Float](repeating: 0, count: pixelHeight)
        var washG = [Float](repeating: 0, count: pixelHeight)
        var washB = [Float](repeating: 0, count: pixelHeight)
        var stopIndex = 0
        for y in 0..<pixelHeight {
            let position = Double(y) / Double(max(1, pixelHeight - 1))
            while stopIndex < wash.count - 2, position > wash[stopIndex + 1].location {
                stopIndex += 1
            }
            let first = wash[stopIndex]
            let last = wash[stopIndex + 1]
            let mix = (position - first.location) / (last.location - first.location)
            washR[y] = first.red + (last.red - first.red) * Float(mix)
            washG[y] = first.green + (last.green - first.green) * Float(mix)
            washB[y] = first.blue + (last.blue - first.blue) * Float(mix)
            tints[y] = Float(
                PopoverGlassStyle.tint(
                    offsetFromTop: Double(y) / Double(scale),
                    height: Double(pixelHeight) / Double(scale),
                    dark: dark
                )
            )
        }

        let usesBrightInk = palette.prefersLightInk
        let darkAdaptation = dark && !usesBrightInk
        let corner = Float(PopoverGlassStyle.cornerRadius * scale)
        let edgeWidth = Float(PopoverGlassStyle.edgeWidth * scale)
        let refraction = Float(PopoverGlassStyle.refractionOffset(rim: 1, scale: scale))
        let halfWidth = Float(pixelWidth) * 0.5
        let halfHeight = Float(pixelHeight) * 0.5
        let width = pixelWidth

        var output = [UInt8](repeating: 255, count: pixelWidth * pixelHeight * 4)
        source.withUnsafeBufferPointer { sourceBuffer in
            output.withUnsafeMutableBufferPointer { outputBuffer in
                guard let sourceBase = sourceBuffer.baseAddress,
                      let outputBase = outputBuffer.baseAddress
                else {
                    return
                }
                DispatchQueue.concurrentPerform(iterations: pixelHeight) { y in
                    let tint = tints[y]
                    let wR = washR[y]
                    let wG = washG[y]
                    let wB = washB[y]
                    let t = Float(y) / Float(max(1, pixelHeight - 1))
                    let rowOffset = y * width * 4

                    for x in 0..<width {
                        let rx = Float(x) - halfWidth
                        let ry = Float(y) - halfHeight
                        let horizontal = abs(rx) - halfWidth + corner
                        let vertical = abs(ry) - halfHeight + corner
                        let maxHV = max(horizontal, vertical)
                        let cx = max(0, horizontal)
                        let cy = max(0, vertical)

                        let distance: Float
                        var nx: Float = 0
                        var ny: Float = 0
                        if cx > 0 || cy > 0 {
                            let cornerDistance = sqrtf(cx * cx + cy * cy)
                            if cornerDistance > 0 {
                                nx = (rx < 0 ? -1 : (rx > 0 ? 1 : 0)) * cx / cornerDistance
                                ny = (ry < 0 ? -1 : (ry > 0 ? 1 : 0)) * cy / cornerDistance
                            }
                            distance = corner - cornerDistance - min(0, maxHV)
                        } else {
                            distance = corner - maxHV
                        }

                        let rim = max(0, 1 - max(0, distance) / edgeWidth)
                        var sampleX = x
                        var sampleY = y
                        var highlight: Float = 0
                        if rim > 0 {
                            let offset = refraction * powf(rim, 2.12)
                            let incidence = -0.46 * nx - 0.87 * ny
                            highlight = 23 * powf(rim, 4) * max(0, incidence)
                                - 10 * rim * rim * max(0, -incidence)
                            sampleX = clamp(
                                Int((Float(x) - rx * 0.022 - nx * offset).rounded()),
                                upper: width - 1
                            )
                            sampleY = clamp(
                                Int((Float(y) - ry * 0.022 - ny * offset).rounded()),
                                upper: pixelHeight - 1
                            )
                        }

                        let sourceIndex = sampleY * width * 4 + sampleX * 4
                        var red = Float(sourceBase[sourceIndex])
                        var green = Float(sourceBase[sourceIndex + 1])
                        var blue = Float(sourceBase[sourceIndex + 2])
                        if usesBrightInk {
                            let gain = 0.66 + 0.17 * t
                            red *= gain
                            green *= gain
                            blue *= gain
                        } else {
                            red = red * 0.88 + 255 * 0.12
                            green = green * 0.88 + 255 * 0.12
                            blue = blue * 0.88 + 255 * 0.12
                        }
                        if darkAdaptation, t > 0.65 {
                            let gain = 1 - 0.37 * (t - 0.65) / 0.35
                            red *= gain
                            green *= gain
                            blue *= gain
                        }

                        let inverse = 1 - tint
                        let index = rowOffset + x * 4
                        outputBase[index] = channel(red * inverse + wR * tint + highlight)
                        outputBase[index + 1] = channel(green * inverse + wG * tint + highlight)
                        outputBase[index + 2] = channel(blue * inverse + wB * tint + highlight)
                        outputBase[index + 3] = 255
                    }
                }
            }
        }

        guard let provider = CGDataProvider(data: Data(output) as CFData) else { return nil }
        return CGImage(
            width: pixelWidth,
            height: pixelHeight,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: pixelWidth * 4,
            space: colorSpace,
            bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
            provider: provider,
            decode: nil,
            shouldInterpolate: true,
            intent: .defaultIntent
        )
    }

    @inline(__always)
    fileprivate static func clamp(_ value: Int, upper: Int) -> Int {
        min(max(value, 0), upper)
    }

    @inline(__always)
    fileprivate static func channel(_ value: Float) -> UInt8 {
        UInt8(Int(min(255, max(0, value.rounded()))))
    }

    fileprivate static let ciContext = CIContext(options: [.cacheIntermediates: false])
}

/// 壁纸原图解码缓存。键包含文件路径与修改时间，换壁纸后自动失效。
final class PopoverGlassWallpaperSource: @unchecked Sendable {
    static let shared = PopoverGlassWallpaperSource()

    private final class Box {
        let image: CGImage

        init(_ image: CGImage) {
            self.image = image
        }
    }

    private let cache: NSCache<NSString, Box> = {
        let cache = NSCache<NSString, Box>()
        cache.countLimit = 4
        return cache
    }()

    func image(url: URL, modified: TimeInterval) -> CGImage? {
        let key = "\(url.path)#\(modified)" as NSString
        if let cached = cache.object(forKey: key) {
            return cached.image
        }
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let image = CGImageSourceCreateImageAtIndex(
                  source,
                  0,
                  [kCGImageSourceShouldCacheImmediately: true] as CFDictionary
              )
        else {
            return nil
        }
        cache.setObject(Box(image), forKey: key)
        return image
    }
}

@MainActor
final class PopoverLiquidGlassImageCache {
    static let shared = PopoverLiquidGlassImageCache()

    private var images: [PopoverGlassWallpaperKey: NSImage] = [:]
    private var order: [PopoverGlassWallpaperKey] = []
    private let limit = 8

    func image(for key: PopoverGlassWallpaperKey) -> NSImage? {
        images[key]
    }

    func store(_ image: NSImage, for key: PopoverGlassWallpaperKey) {
        if images[key] == nil {
            order.append(key)
        }
        images[key] = image
        while order.count > limit {
            images[order.removeFirst()] = nil
        }
    }
}

/// 方案 A（macOS 26/27 Clear）极透液态玻璃壁纸渲染器：
/// 1.5pt 微模糊、26pt 凸边棱镜折射与 RGB 色散、1.18x 色彩增强，以及均匀极淡主题染色。
enum PopoverLiquidGlassWallpaperRenderer {
    static func makeImage(
        for key: PopoverGlassWallpaperKey,
        palette: AppThemePalette
    ) -> CGImage? {
        guard !key.wallpaperPath.isEmpty else { return nil }
        let url = URL(fileURLWithPath: key.wallpaperPath)
        guard let wallpaper = PopoverGlassWallpaperSource.shared.image(
            url: url,
            modified: key.wallpaperModified
        ) else {
            return nil
        }

        return render(
            wallpaper: wallpaper,
            palette: palette,
            dark: key.dark,
            screenFrame: key.screenFrame,
            contentFrame: key.contentFrame,
            pointSize: key.pointSize,
            scale: CGFloat(key.scale)
        )
    }

    private static func render(
        wallpaper: CGImage,
        palette: AppThemePalette,
        dark: Bool,
        screenFrame: CGRect,
        contentFrame: CGRect,
        pointSize: CGSize,
        scale: CGFloat
    ) -> CGImage? {
        let resolvedScale = min(max(scale, 1), 2)
        let pixelWidth = max(1, Int((pointSize.width * resolvedScale).rounded()))
        let pixelHeight = max(1, Int((pointSize.height * resolvedScale).rounded()))
        guard pointSize.width > 1, pointSize.height > 1 else { return nil }

        let crop = PopoverGlassWallpaperRenderer.wallpaperCropRect(
            screenFrame: screenFrame,
            contentFrame: contentFrame,
            imageSize: CGSize(width: wallpaper.width, height: wallpaper.height)
        )
        guard crop.width > 0, crop.height > 0 else { return nil }

        guard let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) else { return nil }
        guard var basePixels = PopoverGlassWallpaperRenderer.drawCroppedWallpaper(
            wallpaper,
            crop: crop,
            pixelWidth: pixelWidth,
            pixelHeight: pixelHeight,
            colorSpace: colorSpace
        ) else {
            return nil
        }

        guard let blurred = PopoverGlassWallpaperRenderer.blur(
            pixels: &basePixels,
            pixelWidth: pixelWidth,
            pixelHeight: pixelHeight,
            radius: Double(PopoverLiquidGlassStyle.blurRadiusPoints * resolvedScale),
            colorSpace: colorSpace
        ) else {
            return nil
        }

        return compose(
            wallpaper: blurred,
            pixelWidth: pixelWidth,
            pixelHeight: pixelHeight,
            scale: resolvedScale,
            palette: palette,
            dark: dark,
            colorSpace: colorSpace
        )
    }

    private static func compose(
        wallpaper: CGImage,
        pixelWidth: Int,
        pixelHeight: Int,
        scale: CGFloat,
        palette: AppThemePalette,
        dark: Bool,
        colorSpace: CGColorSpace
    ) -> CGImage? {
        var source = [UInt8](repeating: 0, count: pixelWidth * pixelHeight * 4)
        let drew = source.withUnsafeMutableBytes { raw -> Bool in
            guard let context = CGContext(
                data: raw.baseAddress,
                width: pixelWidth,
                height: pixelHeight,
                bitsPerComponent: 8,
                bytesPerRow: pixelWidth * 4,
                space: colorSpace,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else {
                return false
            }
            context.draw(
                wallpaper,
                in: CGRect(x: 0, y: 0, width: pixelWidth, height: pixelHeight)
            )
            return true
        }
        guard drew else { return nil }

        let wash = palette.wash.stops.map { stop in
            (
                location: Double(stop.location),
                red: Float(stop.color.red * 255),
                green: Float(stop.color.green * 255),
                blue: Float(stop.color.blue * 255)
            )
        }
        guard wash.count >= 2 else { return nil }

        var washR = [Float](repeating: 0, count: pixelHeight)
        var washG = [Float](repeating: 0, count: pixelHeight)
        var washB = [Float](repeating: 0, count: pixelHeight)
        var stopIndex = 0
        for y in 0..<pixelHeight {
            let position = Double(y) / Double(max(1, pixelHeight - 1))
            while stopIndex < wash.count - 2, position > wash[stopIndex + 1].location {
                stopIndex += 1
            }
            let first = wash[stopIndex]
            let last = wash[stopIndex + 1]
            let mix = (position - first.location) / (last.location - first.location)
            washR[y] = first.red + (last.red - first.red) * Float(mix)
            washG[y] = first.green + (last.green - first.green) * Float(mix)
            washB[y] = first.blue + (last.blue - first.blue) * Float(mix)
        }

        let tint = Float(PopoverLiquidGlassStyle.tintOpacity(dark: dark))
        let inverse = 1 - tint
        let corner = Float(PopoverLiquidGlassStyle.cornerRadius * scale)
        let edgeWidth = Float(PopoverLiquidGlassStyle.edgeWidth * scale)
        let refraction = Float(PopoverLiquidGlassStyle.refractionOffset(rim: 1, scale: scale))
        let dispersionScale = Float(PopoverLiquidGlassStyle.chromaticDispersion) * 5.5 * Float(scale)
        let halfWidth = Float(pixelWidth) * 0.5
        let halfHeight = Float(pixelHeight) * 0.5
        let width = pixelWidth
        let saturationBoost: Float = 1.18

        var output = [UInt8](repeating: 255, count: pixelWidth * pixelHeight * 4)
        source.withUnsafeBufferPointer { sourceBuffer in
            output.withUnsafeMutableBufferPointer { outputBuffer in
                guard let sourceBase = sourceBuffer.baseAddress,
                      let outputBase = outputBuffer.baseAddress
                else {
                    return
                }
                DispatchQueue.concurrentPerform(iterations: pixelHeight) { y in
                    let wR = washR[y]
                    let wG = washG[y]
                    let wB = washB[y]
                    let rowOffset = y * width * 4

                    for x in 0..<width {
                        let rx = Float(x) - halfWidth
                        let ry = Float(y) - halfHeight
                        let horizontal = abs(rx) - halfWidth + corner
                        let vertical = abs(ry) - halfHeight + corner
                        let maxHV = max(horizontal, vertical)
                        let cx = max(0, horizontal)
                        let cy = max(0, vertical)

                        let distance: Float
                        var nx: Float = 0
                        var ny: Float = 0
                        if cx > 0 || cy > 0 {
                            let cornerDistance = sqrtf(cx * cx + cy * cy)
                            if cornerDistance > 0 {
                                nx = (rx < 0 ? -1 : (rx > 0 ? 1 : 0)) * cx / cornerDistance
                                ny = (ry < 0 ? -1 : (ry > 0 ? 1 : 0)) * cy / cornerDistance
                            }
                            distance = corner - cornerDistance - min(0, maxHV)
                        } else {
                            if horizontal > vertical {
                                nx = rx < 0 ? -1 : 1
                            } else {
                                ny = ry < 0 ? -1 : 1
                            }
                            distance = corner - maxHV
                        }

                        let rim = max(0, 1 - max(0, distance) / edgeWidth)
                        let baseX = Float(x) - rx * 0.018
                        let baseY = Float(y) - ry * 0.018

                        var red: Float
                        var green: Float
                        var blue: Float
                        if rim > 0 {
                            let offset = refraction * powf(rim, 1.95)
                            let disp = dispersionScale * powf(rim, 2.3)

                            let rX = PopoverGlassWallpaperRenderer.clamp(
                                Int((baseX - nx * (offset + disp)).rounded()),
                                upper: width - 1
                            )
                            let rY = PopoverGlassWallpaperRenderer.clamp(
                                Int((baseY - ny * (offset + disp)).rounded()),
                                upper: pixelHeight - 1
                            )
                            let gX = PopoverGlassWallpaperRenderer.clamp(
                                Int((baseX - nx * offset).rounded()),
                                upper: width - 1
                            )
                            let gY = PopoverGlassWallpaperRenderer.clamp(
                                Int((baseY - ny * offset).rounded()),
                                upper: pixelHeight - 1
                            )
                            let bOffset = max(0, offset - disp)
                            let bX = PopoverGlassWallpaperRenderer.clamp(
                                Int((baseX - nx * bOffset).rounded()),
                                upper: width - 1
                            )
                            let bY = PopoverGlassWallpaperRenderer.clamp(
                                Int((baseY - ny * bOffset).rounded()),
                                upper: pixelHeight - 1
                            )

                            red = Float(sourceBase[rY * width * 4 + rX * 4])
                            green = Float(sourceBase[gY * width * 4 + gX * 4 + 1])
                            blue = Float(sourceBase[bY * width * 4 + bX * 4 + 2])
                        } else {
                            let sampleX = PopoverGlassWallpaperRenderer.clamp(
                                Int(baseX.rounded()),
                                upper: width - 1
                            )
                            let sampleY = PopoverGlassWallpaperRenderer.clamp(
                                Int(baseY.rounded()),
                                upper: pixelHeight - 1
                            )
                            let sourceIndex = sampleY * width * 4 + sampleX * 4
                            red = Float(sourceBase[sourceIndex])
                            green = Float(sourceBase[sourceIndex + 1])
                            blue = Float(sourceBase[sourceIndex + 2])
                        }

                        let luma = 0.2126 * red + 0.7152 * green + 0.0722 * blue
                        red = min(255, max(0, luma + (red - luma) * saturationBoost))
                        green = min(255, max(0, luma + (green - luma) * saturationBoost))
                        blue = min(255, max(0, luma + (blue - luma) * saturationBoost))

                        let index = rowOffset + x * 4
                        outputBase[index] = PopoverGlassWallpaperRenderer.channel(red * inverse + wR * tint)
                        outputBase[index + 1] = PopoverGlassWallpaperRenderer.channel(green * inverse + wG * tint)
                        outputBase[index + 2] = PopoverGlassWallpaperRenderer.channel(blue * inverse + wB * tint)
                        outputBase[index + 3] = 255
                    }
                }
            }
        }

        guard let provider = CGDataProvider(data: Data(output) as CFData) else { return nil }
        return CGImage(
            width: pixelWidth,
            height: pixelHeight,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: pixelWidth * 4,
            space: colorSpace,
            bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
            provider: provider,
            decode: nil,
            shouldInterpolate: true,
            intent: .defaultIntent
        )
    }
}
