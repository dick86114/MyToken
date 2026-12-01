import AppKit
import CoreGraphics
import Foundation

/// 静态背景材质渲染器。
///
/// 算法与设计稿 `paintTexture()` 一致：固定种子 9173 的 LCG、四张值噪声网格
/// （broad / flecks / 预留网格 / streaks）、七条折痕参数和亮度补偿规则。
/// 输出与设计稿一样按 8 位 sRGB 合成，缩放上限 2。
enum PopoverMaterialRenderer {
    static let seed: UInt32 = 9173

    // MARK: - 对外入口

    static func image(
        material: AppDecoration,
        palette: AppThemePalette,
        pointSize: CGSize,
        scale: CGFloat
    ) -> CGImage? {
        guard material.usesTexture else { return nil }
        guard pointSize.width > 1, pointSize.height > 1 else { return nil }

        let resolvedScale = min(max(scale, 1), 2)
        let pixelWidth = max(1, Int((pointSize.width * resolvedScale).rounded()))
        let pixelHeight = max(1, Int((pointSize.height * resolvedScale).rounded()))

        return render(
            material: material,
            stops: palette.wash.stops,
            pixelWidth: pixelWidth,
            pixelHeight: pixelHeight,
            pointSize: pointSize,
            scale: resolvedScale
        )
    }

    /// 测试与同尺寸复用：直接按像素尺寸生成。
    static func render(
        material: AppDecoration,
        stops: [ThemeGradient.Stop],
        pixelWidth: Int,
        pixelHeight: Int,
        pointSize: CGSize,
        scale: CGFloat
    ) -> CGImage? {
        guard material.usesTexture else { return nil }
        guard pixelWidth > 0, pixelHeight > 0, stops.count >= 2 else { return nil }

        let wash = stops.map { stop in
            WashStop(
                location: Double(stop.location),
                red: stop.color.red * 255,
                green: stop.color.green * 255,
                blue: stop.color.blue * 255
            )
        }

        var random = RandomGenerator(seed: seed)
        // 网格创建顺序会消耗随机数，必须与设计稿完全一致。
        let broad = makeGrid(
            cellX: 28, cellY: 24,
            pixelWidth: pixelWidth, pixelHeight: pixelHeight,
            scale: scale, random: &random
        )
        let flecks = makeGrid(
            cellX: 3.6, cellY: 3.1,
            pixelWidth: pixelWidth, pixelHeight: pixelHeight,
            scale: scale, random: &random
        )
        // 设计稿为保持既有拉丝铝样本不变，预留了这张网格的随机数。
        _ = makeGrid(
            cellX: 1.15, cellY: 1.15,
            pixelWidth: pixelWidth, pixelHeight: pixelHeight,
            scale: scale, random: &random
        )
        let streaks = makeGrid(
            cellX: 145, cellY: 0.96,
            pixelWidth: pixelWidth, pixelHeight: pixelHeight,
            scale: scale, random: &random
        )

        var pixels = [UInt8](repeating: 0, count: pixelWidth * pixelHeight * 4)
        let materialKind = material

        pixels.withUnsafeMutableBufferPointer { buffer in
            var stopIndex = 0
            for y in 0..<pixelHeight {
                let position = Double(y) / Double(max(1, pixelHeight - 1))
                while stopIndex < wash.count - 2, position > wash[stopIndex + 1].location {
                    stopIndex += 1
                }
                let first = wash[stopIndex]
                let last = wash[stopIndex + 1]
                let mix = (position - first.location) / (last.location - first.location)
                let red = first.red + (last.red - first.red) * mix
                let green = first.green + (last.green - first.green) * mix
                let blue = first.blue + (last.blue - first.blue) * mix
                let luma = 0.2126 * red + 0.7152 * green + 0.0722 * blue
                let strength = 1 - 0.21 * position

                for x in 0..<pixelWidth {
                    let grit = random.next() - 0.5
                    var shade: Double
                    switch materialKind {
                    case .metal:
                        shade = sample(streaks, x: x, y: y) * 15 + grit * 7
                    case .paper:
                        shade = sample(broad, x: x, y: y) * 8
                            + sample(flecks, x: x, y: y) * 8
                            + grit * 11
                    case .crease:
                        let u = Double(x) / Double(max(1, pixelWidth - 1))
                        var foldLight = 0.0
                        for fold in folds {
                            let dx = u - fold.x
                            let dy = position - fold.y
                            let along = dx * fold.cos + dy * fold.sin
                            let span = along / fold.length
                            if abs(span) >= 1 { continue }
                            let cross = -dx * fold.sin + dy * fold.cos - fold.bend * along * along
                            let profile = cross / fold.width
                            if abs(profile) > 3.5 { continue }
                            let taper = 1 - span * span
                            let lit = exp(-pow(profile + 0.34, 2) * 2.9)
                            let shadow = exp(-pow(profile - 0.56, 2) * 1.18)
                            foldLight += (lit - 0.82 * shadow) * taper * taper * fold.weight
                        }
                        shade = foldLight * 24 + sample(broad, x: x, y: y) * 4 + grit * 2.8
                    case .none, .glass, .liquidGlass:
                        shade = 0
                    }

                    // 亮底把正阴影压暗、暗底把高光提亮，避免纹理糊成一片。
                    let exposure: Double
                    if shade > 0 {
                        exposure = luma > 210 ? 0.72 : 1.04
                    } else {
                        exposure = luma < 45 ? 0.75 : 1.13
                    }
                    let delta = shade * strength * exposure
                    let index = (y * pixelWidth + x) * 4
                    buffer[index] = channel(red + delta)
                    buffer[index + 1] = channel(green + delta)
                    buffer[index + 2] = channel(blue + delta)
                    buffer[index + 3] = 255
                }
            }
        }

        guard let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) else { return nil }
        let baseImage = makeImage(
            pixels: pixels,
            width: pixelWidth,
            height: pixelHeight,
            colorSpace: colorSpace
        )
        guard material == .paper, let baseImage else { return baseImage }

        return drawPaperFibers(
            over: baseImage,
            pixels: pixels,
            pixelWidth: pixelWidth,
            pixelHeight: pixelHeight,
            pointSize: pointSize,
            scale: scale,
            colorSpace: colorSpace,
            random: &random
        ) ?? baseImage
    }

    // MARK: - 随机数与网格

    struct RandomGenerator {
        private var state: UInt32

        init(seed: UInt32) {
            state = seed
        }

        /// 与设计稿相同的 32 位 LCG（Math.imul 语义）。
        mutating func next() -> Double {
            state = state &* 1_664_525 &+ 1_013_904_223
            return Double(state) / 4_294_967_296
        }
    }

    struct ValueGrid {
        let columns: Int
        let dx: Double
        let dy: Double
        let values: [Float]
    }

    static func makeGrid(
        cellX: Double,
        cellY: Double,
        pixelWidth: Int,
        pixelHeight: Int,
        scale: CGFloat,
        random: inout RandomGenerator
    ) -> ValueGrid {
        let scale = Double(scale)
        let columns = Int(ceil(Double(pixelWidth) / (cellX * scale))) + 2
        let rows = Int(ceil(Double(pixelHeight) / (cellY * scale))) + 2
        var values = [Float]()
        values.reserveCapacity(columns * rows)
        for _ in 0..<(columns * rows) {
            values.append(Float(random.next() - 0.5))
        }
        return ValueGrid(columns: columns, dx: cellX * scale, dy: cellY * scale, values: values)
    }

    @inline(__always)
    static func sample(_ grid: ValueGrid, x: Int, y: Int) -> Double {
        let gx = Double(x) / grid.dx
        let gy = Double(y) / grid.dy
        let ix = Int(gx)
        let iy = Int(gy)
        let u = gx - Double(ix)
        let v = gy - Double(iy)
        let index = iy * grid.columns + ix
        let top = Double(grid.values[index]) * (1 - u)
            + Double(grid.values[index + 1]) * u
        let bottom = Double(grid.values[index + grid.columns]) * (1 - u)
            + Double(grid.values[index + grid.columns + 1]) * u
        return top * (1 - v) + bottom * v
    }

    // MARK: - 折痕参数

    struct Fold {
        let x: Double
        let y: Double
        let angle: Double
        let length: Double
        let width: Double
        let bend: Double
        let weight: Double
        let cos: Double
        let sin: Double

        init(
            x: Double, y: Double, angle: Double,
            length: Double, width: Double, bend: Double, weight: Double
        ) {
            self.x = x
            self.y = y
            self.angle = angle
            self.length = length
            self.width = width
            self.bend = bend
            self.weight = weight
            cos = Foundation.cos(angle)
            sin = Foundation.sin(angle)
        }
    }

    static let folds: [Fold] = [
        Fold(x: 0.10, y: 0.21, angle: -0.91, length: 0.33, width: 0.016, bend: 0.24, weight: 1),
        Fold(x: 0.69, y: 0.12, angle: 0.69, length: 0.36, width: 0.014, bend: -0.19, weight: 0.95),
        Fold(x: 0.94, y: 0.38, angle: 1.14, length: 0.33, width: 0.017, bend: 0.25, weight: 0.85),
        Fold(x: 0.13, y: 0.58, angle: 0.81, length: 0.38, width: 0.019, bend: -0.25, weight: 1.02),
        Fold(x: 0.79, y: 0.69, angle: -0.65, length: 0.35, width: 0.016, bend: 0.21, weight: 0.94),
        Fold(x: 0.38, y: 0.94, angle: -0.53, length: 0.49, width: 0.018, bend: 0.21, weight: 1),
        Fold(x: 0.08, y: 0.91, angle: 1.00, length: 0.19, width: 0.013, bend: -0.18, weight: 0.65)
    ]

    // MARK: - 位图与纤维

    private struct WashStop {
        let location: Double
        let red: Double
        let green: Double
        let blue: Double
    }

    @inline(__always)
    private static func channel(_ value: Double) -> UInt8 {
        UInt8(Int(min(255, max(0, value.rounded()))))
    }

    private static func makeImage(
        pixels: [UInt8],
        width: Int,
        height: Int,
        colorSpace: CGColorSpace
    ) -> CGImage? {
        guard let provider = CGDataProvider(data: Data(pixels) as CFData) else { return nil }
        return CGImage(
            width: width,
            height: height,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
            provider: provider,
            decode: nil,
            shouldInterpolate: false,
            intent: .defaultIntent
        )
    }

    private static func drawPaperFibers(
        over baseImage: CGImage,
        pixels: [UInt8],
        pixelWidth: Int,
        pixelHeight: Int,
        pointSize: CGSize,
        scale: CGFloat,
        colorSpace: CGColorSpace,
        random: inout RandomGenerator
    ) -> CGImage? {
        guard let context = CGContext(
            data: nil,
            width: pixelWidth,
            height: pixelHeight,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else { return nil }

        context.interpolationQuality = .none
        context.draw(
            baseImage,
            in: CGRect(x: 0, y: 0, width: pixelWidth, height: pixelHeight)
        )

        // 与设计稿一致：canvas 先放大到设备像素，再按点坐标绘制纤维。
        context.saveGState()
        context.translateBy(x: 0, y: CGFloat(pixelHeight))
        context.scaleBy(x: scale, y: -scale)
        context.setLineCap(.round)

        let darkInk = CGColor(
            red: 20.0 / 255,
            green: 18.0 / 255,
            blue: 16.0 / 255,
            alpha: 0.105
        )
        let lightInk = CGColor(
            red: 244.0 / 255,
            green: 243.0 / 255,
            blue: 239.0 / 255,
            alpha: 0.13
        )

        let width = Double(pointSize.width)
        let height = Double(pointSize.height)
        for _ in 0..<1000 {
            let x = random.next() * width
            let y = random.next() * height
            let angle = random.next() * Double.pi
            let length = 1 + random.next() * 3.9
            let sampleY = min(
                pixelHeight - 1,
                Int((y * Double(scale)).rounded())
            )
            let base = pixels[(sampleY * pixelWidth) * 4]
            context.setStrokeColor(base > 140 ? darkInk : lightInk)
            context.setLineWidth(0.36 + random.next() * 0.35)
            context.beginPath()
            context.move(to: CGPoint(x: x, y: y))
            context.addQuadCurve(
                to: CGPoint(
                    x: x + Foundation.cos(angle) * length,
                    y: y + Foundation.sin(angle) * length
                ),
                control: CGPoint(
                    x: x + Foundation.cos(angle) * length * 0.5 + 0.65,
                    y: y + Foundation.sin(angle) * length * 0.5
                )
            )
            context.strokePath()
        }
        context.restoreGState()

        return context.makeImage()
    }
}

/// 液态玻璃的解析式亮度：与设计稿 `paintGlass()` 的 tint 计算一致。
enum PopoverGlassStyle {
    /// 圆角折光的基础圆角（点）。
    static let cornerRadius: CGFloat = 17
    /// 折射带宽度（点）。
    static let edgeWidth: CGFloat = 19
    /// 折射位移相对圆角的比例。
    static let refractionScale: Double = 0.9

    static func tint(offsetFromTop: Double, height: Double, dark: Bool) -> Double {
        let headerVeil = exp(-pow(offsetFromTop / 76, 2))
        let footerVeil = exp(-pow((height - offsetFromTop) / 31, 2))
        return min(
            0.83,
            0.35 + 0.33 * headerVeil + 0.36 * footerVeil + (dark ? 0.08 : 0)
        )
    }

    /// 距离场 rim 处的折射位移（设备像素）。
    static func refractionOffset(rim: Double, scale: CGFloat) -> Double {
        refractionScale * Double(cornerRadius) * Double(scale) * pow(rim, 2.12)
    }

    /// 系统「降低透明度」时玻璃退回近乎纯色的 wash。
    static let reduceTransparencyOpacity: Double = 0.985
}

/// 极透液态玻璃（方案 C：极透外壳 + 轻透浮卡）光学参数。
enum PopoverLiquidGlassStyle {
    static let cornerRadius: CGFloat = 20
    static let cardCornerRadius: CGFloat = 15
    static let edgeWidth: CGFloat = 26
    static let blurRadiusPoints: CGFloat = 2.0
    static let refractionPixels: Double = 28
    static let chromaticDispersion: Double = 0.30

    static func tintOpacity(dark: Bool) -> Double {
        dark ? 0.13 : 0.08
    }

    static func cardOpacity(dark: Bool) -> Double {
        dark ? 0.48 : 0.54
    }

    static func metricTileOpacity(dark: Bool) -> Double {
        dark ? 0.48 : 0.52
    }

    static func pillOpacity(dark: Bool) -> Double {
        dark ? 0.14 : 0.36
    }

    static func refractionOffset(rim: Double, scale: CGFloat) -> Double {
        let clamped = min(max(rim, 0), 1)
        return refractionPixels * Double(scale) * pow(clamped, 1.95)
    }
}
