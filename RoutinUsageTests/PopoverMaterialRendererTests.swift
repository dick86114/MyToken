import AppKit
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

