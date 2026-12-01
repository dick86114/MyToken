import AppKit
import ImageIO
import XCTest
@testable import RoutinUsage

final class PopoverMaterialRendererTests: XCTestCase {
    func test旧装饰原始值迁移到棉纸() {
        for legacy in ["guilloche", "aurora", "facet", "contour"] {
            XCTAssertEqual(AppDecoration(migrating: legacy), .paper)
        }
        for material in AppDecoration.allCases {
            XCTAssertEqual(AppDecoration(migrating: material.rawValue), material)
        }
        XCTAssertNil(AppDecoration(migrating: "stripes"))
        XCTAssertNil(AppDecoration(migrating: ""))
    }

    func test旧备份通过Decodable自动迁移为棉纸() throws {
        let legacy = try JSONDecoder().decode(
            AppDecoration.self,
            from: Data("\"facet\"".utf8)
        )
        XCTAssertEqual(legacy, .paper)

        let current = try JSONDecoder().decode(
            AppDecoration.self,
            from: Data("\"crease\"".utf8)
        )
        XCTAssertEqual(current, .crease)

        XCTAssertThrowsError(
            try JSONDecoder().decode(AppDecoration.self, from: Data("\"neon\"".utf8))
        )
    }

    func test固定种子LCG与设计稿一致() {
        var random = PopoverMaterialRenderer.RandomGenerator(
            seed: PopoverMaterialRenderer.seed
        )
        let expected: [Double] = [
            3_397_690_160 / 4_294_967_296,
            1_306_549_455 / 4_294_967_296,
            2_785_354_722 / 4_294_967_296,
            940_560_857 / 4_294_967_296,
            3_775_533_412 / 4_294_967_296
        ]
        for value in expected {
            XCTAssertEqual(random.next(), value, accuracy: 0.000_000_000_1)
        }
    }

    func test值噪声网格尺寸按点值与缩放计算() {
        var random = PopoverMaterialRenderer.RandomGenerator(seed: 1)
        let grid = PopoverMaterialRenderer.makeGrid(
            cellX: 28,
            cellY: 24,
            pixelWidth: 880,
            pixelHeight: 1400,
            scale: 2,
            random: &random
        )
        XCTAssertEqual(grid.columns, 18)
        XCTAssertEqual(grid.values.count, 18 * 32)
        XCTAssertEqual(grid.dx, 56, accuracy: 0.0001)
        XCTAssertEqual(grid.dy, 48, accuracy: 0.0001)
    }

    func test纹理仅在三种材质下生成且尺寸与缩放正确() throws {
        let palette = AppThemeFamily.fjord.palette(dark: false)
        let size = CGSize(width: 120, height: 80)

        XCTAssertNil(
            PopoverMaterialRenderer.image(
                material: .none,
                palette: palette,
                pointSize: size,
                scale: 2
            )
        )
        XCTAssertNil(
            PopoverMaterialRenderer.image(
                material: .glass,
                palette: palette,
                pointSize: size,
                scale: 2
            )
        )
        XCTAssertNil(
            PopoverMaterialRenderer.image(
                material: .liquidGlass,
                palette: palette,
                pointSize: size,
                scale: 2
            )
        )

        for material in [AppDecoration.paper, .metal, .crease] {
            let image = try XCTUnwrap(
                PopoverMaterialRenderer.image(
                    material: material,
                    palette: palette,
                    pointSize: size,
                    scale: 2
                ),
                "\(material)"
            )
            XCTAssertEqual(image.width, 240)
            XCTAssertEqual(image.height, 160)
        }
    }

    func test缩放上限为二() throws {
        let palette = AppThemeFamily.standard.palette(dark: true)
        let image = try XCTUnwrap(
            PopoverMaterialRenderer.image(
                material: .metal,
                palette: palette,
                pointSize: CGSize(width: 100, height: 50),
                scale: 3
            )
        )
        XCTAssertEqual(image.width, 200)
        XCTAssertEqual(image.height, 100)
    }

    func test相同输入生成完全相同的纹理() throws {
        let palette = AppThemeFamily.celadon.palette(dark: false)
        let size = CGSize(width: 96, height: 64)

        for material in [AppDecoration.paper, .metal, .crease] {
            let first = try XCTUnwrap(
                PopoverMaterialRenderer.image(
                    material: material,
                    palette: palette,
                    pointSize: size,
                    scale: 2
                )
            )
            let second = try XCTUnwrap(
                PopoverMaterialRenderer.image(
                    material: material,
                    palette: palette,
                    pointSize: size,
                    scale: 2
                )
            )
            let firstData = try XCTUnwrap(
                NSBitmapImageRep(cgImage: first).representation(using: .png, properties: [:])
            )
            let secondData = try XCTUnwrap(
                NSBitmapImageRep(cgImage: second).representation(using: .png, properties: [:])
            )
            XCTAssertEqual(firstData, secondData, "\(material) 应为确定性纹理")
        }
    }

    func test不同主题与明暗生成不同颜色() throws {
        let size = CGSize(width: 80, height: 48)
        let light = try XCTUnwrap(
            PopoverMaterialRenderer.image(
                material: .metal,
                palette: AppThemeFamily.amber.palette(dark: false),
                pointSize: size,
                scale: 2
            )
        )
        let dark = try XCTUnwrap(
            PopoverMaterialRenderer.image(
                material: .metal,
                palette: AppThemeFamily.amber.palette(dark: true),
                pointSize: size,
                scale: 2
            )
        )
        let lightData = try XCTUnwrap(
            NSBitmapImageRep(cgImage: light).representation(using: .png, properties: [:])
        )
        let darkData = try XCTUnwrap(
            NSBitmapImageRep(cgImage: dark).representation(using: .png, properties: [:])
        )
        XCTAssertNotEqual(lightData, darkData)
    }

    func test液态玻璃折射位移与边缘参数符合设计稿() {
        XCTAssertEqual(PopoverGlassStyle.edgeWidth, 19)
        XCTAssertEqual(PopoverGlassStyle.refractionScale, 0.9)
        XCTAssertEqual(PopoverGlassStyle.refractionOffset(rim: 0, scale: 2), 0)
        XCTAssertEqual(
            PopoverGlassStyle.refractionOffset(rim: 1, scale: 2),
            0.9 * 17 * 2,
            accuracy: 0.0001
        )
        XCTAssertLessThan(
            PopoverGlassStyle.refractionOffset(rim: 0.5, scale: 2),
            PopoverGlassStyle.refractionOffset(rim: 1, scale: 2)
        )
    }

    func test壁纸cover裁切按50与48百分比对齐() {
        let crop = PopoverGlassWallpaperRenderer.wallpaperCropRect(
            screenFrame: CGRect(x: 0, y: 0, width: 1600, height: 1000),
            contentFrame: CGRect(x: 1100, y: 700, width: 400, height: 200),
            imageSize: CGSize(width: 1000, height: 500)
        )

        XCTAssertEqual(crop.origin.x, 650, accuracy: 0.001)
        XCTAssertEqual(crop.origin.y, 50, accuracy: 0.001)
        XCTAssertEqual(crop.width, 200, accuracy: 0.001)
        XCTAssertEqual(crop.height, 100, accuracy: 0.001)
    }

    func test桌面探针只在普通窗口遮挡时回退() {
        let frame = CGRect(x: 100, y: 100, width: 200, height: 200)

        let floating = PopoverGlassDesktopProbe.WindowInfo(
            windowNumber: 1,
            layer: 25,
            bounds: frame,
            alpha: 1
        )
        XCTAssertTrue(
            PopoverGlassDesktopProbe.shouldUseWallpaper(
                windows: [floating],
                contentFrame: frame
            )
        )

        let normal = PopoverGlassDesktopProbe.WindowInfo(
            windowNumber: 2,
            layer: 0,
            bounds: CGRect(x: 0, y: 0, width: 500, height: 500),
            alpha: 1
        )
        XCTAssertFalse(
            PopoverGlassDesktopProbe.shouldUseWallpaper(
                windows: [normal],
                contentFrame: frame
            )
        )

        XCTAssertTrue(
            PopoverGlassDesktopProbe.shouldUseWallpaper(
                windows: [normal],
                contentFrame: frame,
                ignoringWindowNumber: 2
            )
        )

        let transparent = PopoverGlassDesktopProbe.WindowInfo(
            windowNumber: 3,
            layer: 0,
            bounds: frame,
            alpha: 0
        )
        XCTAssertTrue(
            PopoverGlassDesktopProbe.shouldUseWallpaper(
                windows: [transparent],
                contentFrame: frame
            )
        )

        let elsewhere = PopoverGlassDesktopProbe.WindowInfo(
            windowNumber: 4,
            layer: 0,
            bounds: CGRect(x: 900, y: 900, width: 100, height: 100),
            alpha: 1
        )
        XCTAssertTrue(
            PopoverGlassDesktopProbe.shouldUseWallpaper(
                windows: [elsewhere],
                contentFrame: frame
            )
        )
    }

    func test玻璃底图从壁纸文件生成并输出设备像素尺寸() throws {
        let wallpaperURL = try makeWallpaperFile(width: 320, height: 200)
        defer { try? FileManager.default.removeItem(at: wallpaperURL) }

        let context = PopoverGlassScreenContext(
            screenFrame: CGRect(x: 0, y: 0, width: 1600, height: 1000),
            contentFrame: CGRect(x: 1100, y: 700, width: 400, height: 200),
            backingScale: 2,
            wallpaperURL: wallpaperURL,
            wallpaperModified: 0
        )
        let key = PopoverGlassWallpaperKey(
            context: context,
            pointSize: CGSize(width: 400, height: 200),
            scale: 2,
            family: .fjord,
            dark: false
        )
        let image = try XCTUnwrap(
            PopoverGlassWallpaperRenderer.makeImage(
                for: key,
                palette: AppThemeFamily.fjord.palette(dark: false)
            )
        )

        XCTAssertEqual(image.width, 800)
        XCTAssertEqual(image.height, 400)
    }

    @MainActor
    func test极透液态玻璃底图从壁纸生成并输出设备像素尺寸() throws {
        let wallpaperURL = try makeWallpaperFile(width: 320, height: 200)
        defer { try? FileManager.default.removeItem(at: wallpaperURL) }

        let context = PopoverGlassScreenContext(
            screenFrame: CGRect(x: 0, y: 0, width: 1600, height: 1000),
            contentFrame: CGRect(x: 1100, y: 700, width: 400, height: 200),
            backingScale: 2,
            wallpaperURL: wallpaperURL,
            wallpaperModified: 0
        )
        let key = PopoverGlassWallpaperKey(
            context: context,
            pointSize: CGSize(width: 400, height: 200),
            scale: 2,
            family: .fjord,
            dark: false
        )
        let image = try XCTUnwrap(
            PopoverLiquidGlassWallpaperRenderer.makeImage(
                for: key,
                palette: AppThemeFamily.fjord.palette(dark: false)
            )
        )

        XCTAssertEqual(image.width, 800)
        XCTAssertEqual(image.height, 400)

        let cache = PopoverLiquidGlassImageCache.shared
        XCTAssertNil(cache.image(for: key))
        cache.store(NSImage(cgImage: image, size: NSSize(width: 400, height: 200)), for: key)
        XCTAssertNotNil(cache.image(for: key))
    }

    @MainActor
    func test玻璃底图缓存按壁纸与弹窗frame区分() {
        let cache = PopoverGlassImageCache.shared
        let wallpaper = URL(fileURLWithPath: "/tmp/mytoken-glass-cache-test.png")
        let context = PopoverGlassScreenContext(
            screenFrame: CGRect(x: 0, y: 0, width: 1600, height: 1000),
            contentFrame: CGRect(x: 1100, y: 700, width: 400, height: 200),
            backingScale: 2,
            wallpaperURL: wallpaper,
            wallpaperModified: 1
        )
        let key = PopoverGlassWallpaperKey(
            context: context,
            pointSize: CGSize(width: 400, height: 200),
            scale: 2,
            family: .fjord,
            dark: false
        )
        XCTAssertNil(cache.image(for: key))
        cache.store(NSImage(size: NSSize(width: 400, height: 200)), for: key)
        XCTAssertNotNil(cache.image(for: key))

        let moved = PopoverGlassScreenContext(
            screenFrame: context.screenFrame,
            contentFrame: CGRect(x: 1100, y: 680, width: 400, height: 200),
            backingScale: 2,
            wallpaperURL: wallpaper,
            wallpaperModified: 1
        )
        XCTAssertNil(
            cache.image(
                for: PopoverGlassWallpaperKey(
                    context: moved,
                    pointSize: CGSize(width: 400, height: 200),
                    scale: 2,
                    family: .fjord,
                    dark: false
                )
            )
        )

        let changedWallpaper = PopoverGlassScreenContext(
            screenFrame: context.screenFrame,
            contentFrame: context.contentFrame,
            backingScale: 2,
            wallpaperURL: wallpaper,
            wallpaperModified: 2
        )
        XCTAssertNil(
            cache.image(
                for: PopoverGlassWallpaperKey(
                    context: changedWallpaper,
                    pointSize: CGSize(width: 400, height: 200),
                    scale: 2,
                    family: .fjord,
                    dark: false
                )
            )
        )
    }

    private func makeWallpaperFile(width: Int, height: Int) throws -> URL {
        let colorSpace = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let context = try XCTUnwrap(
            CGContext(
                data: nil,
                width: width,
                height: height,
                bitsPerComponent: 8,
                bytesPerRow: 0,
                space: colorSpace,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            )
        )
        context.setFillColor(CGColor(red: 0.2, green: 0.5, blue: 0.9, alpha: 1))
        context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        context.setFillColor(CGColor(red: 0.9, green: 0.2, blue: 0.4, alpha: 1))
        context.fill(CGRect(x: 0, y: 0, width: width / 2, height: height / 2))
        let image = try XCTUnwrap(context.makeImage())

        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("mytoken-glass-\(UUID().uuidString).png")
        let destination = try XCTUnwrap(
            CGImageDestinationCreateWithURL(
                url as CFURL,
                "public.png" as CFString,
                1,
                nil
            )
        )
        CGImageDestinationAddImage(destination, image, nil)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
        return url
    }

    func test液态玻璃tint符合设计稿的上下veil() {
        let top = PopoverGlassStyle.tint(offsetFromTop: 0, height: 600, dark: false)
        let middle = PopoverGlassStyle.tint(offsetFromTop: 300, height: 600, dark: false)
        let bottom = PopoverGlassStyle.tint(offsetFromTop: 600, height: 600, dark: false)

        XCTAssertEqual(top, 0.35 + 0.33, accuracy: 0.0001)
        XCTAssertEqual(middle, 0.35, accuracy: 0.0001)
        XCTAssertEqual(bottom, 0.35 + 0.36, accuracy: 0.0001)

        let darkTop = PopoverGlassStyle.tint(offsetFromTop: 0, height: 600, dark: true)
        XCTAssertEqual(darkTop, min(0.83, 0.35 + 0.33 + 0.08), accuracy: 0.0001)
        XCTAssertLessThanOrEqual(darkTop, 0.83)
        XCTAssertGreaterThan(
            PopoverGlassStyle.reduceTransparencyOpacity,
            0.9
        )
        XCTAssertEqual(PopoverGlassStyle.cornerRadius, 17)
    }

    func test极透液态玻璃样式与折射参数() {
        XCTAssertEqual(PopoverLiquidGlassStyle.cornerRadius, 20)
        XCTAssertEqual(PopoverLiquidGlassStyle.cardCornerRadius, 15)
        XCTAssertEqual(PopoverLiquidGlassStyle.edgeWidth, 26)
        XCTAssertEqual(PopoverLiquidGlassStyle.blurRadiusPoints, 2.0, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.refractionPixels, 28, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.chromaticDispersion, 0.30, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.tintOpacity(dark: false), 0.08, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.tintOpacity(dark: true), 0.13, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.cardOpacity(dark: false), 0.54, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.cardOpacity(dark: true), 0.48, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.metricTileOpacity(dark: false), 0.52, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.metricTileOpacity(dark: true), 0.48, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.pillOpacity(dark: false), 0.36, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.pillOpacity(dark: true), 0.14, accuracy: 0.0001)
        XCTAssertEqual(PopoverLiquidGlassStyle.refractionOffset(rim: 0, scale: 2), 0)
        XCTAssertEqual(
            PopoverLiquidGlassStyle.refractionOffset(rim: 1, scale: 2),
            56,
            accuracy: 0.0001
        )
        XCTAssertLessThan(
            PopoverLiquidGlassStyle.refractionOffset(rim: 0.5, scale: 2),
            PopoverLiquidGlassStyle.refractionOffset(rim: 1, scale: 2)
        )
    }

    @MainActor
    func test纹理缓存按材质主题明暗尺寸缩放命中() throws {
        let cache = PopoverMaterialImageCache.shared
        let key = PopoverMaterialImageKey(
            material: .paper,
            family: .sand,
            dark: false,
            pixelWidth: 321,
            pixelHeight: 123,
            scale: 2
        )
        XCTAssertNil(cache.image(for: key))

        let image = NSImage(size: NSSize(width: 160, height: 61))
        cache.store(image, for: key)
        XCTAssertNotNil(cache.image(for: key))

        let otherMaterial = PopoverMaterialImageKey(
            material: .metal,
            family: .sand,
            dark: false,
            pixelWidth: 321,
            pixelHeight: 123,
            scale: 2
        )
        XCTAssertNil(cache.image(for: otherMaterial))

        let otherScale = PopoverMaterialImageKey(
            material: .paper,
            family: .sand,
            dark: false,
            pixelWidth: 321,
            pixelHeight: 123,
            scale: 1
        )
        XCTAssertNil(cache.image(for: otherScale))
    }
}
