import AppKit
import XCTest
@testable import RoutinUsage

final class StatusBarIconRenderTests: XCTestCase {
    func test告警区间指标只渲染模板色且不出现规则色() throws {
        var rules = MenuBarColorRules.standard
        rules.warningColor = .init(red: 0.9, green: 0.5, blue: 0.1)
        rules.criticalColor = .init(red: 0.95, green: 0.1, blue: 0.2)
        let indicators = [
            MenuBarIndicatorModel(
                shortCode: "GLM",
                percent: 85,
                healthState: .warning,
                accessibilityLabel: "GLM，已使用 85%"
            ),
            MenuBarIndicatorModel(
                shortCode: "DS",
                percent: 96,
                healthState: .critical,
                accessibilityLabel: "DeepSeek，已使用 96%",
                style: .stacked
            ),
            MenuBarIndicatorModel(
                shortCode: "BAL",
                percent: nil,
                healthState: .critical,
                accessibilityLabel: "余额不足",
                balanceCurrencyText: "¥1",
                content: .balance("1")
            )
        ]

        let image = MenuBarMultiUsageIcon.image(indicators: indicators)

        XCTAssertFalse(image.isTemplate)
        let darkBitmap = try renderedBitmap(
            image,
            appearance: try XCTUnwrap(NSAppearance(named: .darkAqua))
        )
        let lightBitmap = try renderedBitmap(
            image,
            appearance: try XCTUnwrap(NSAppearance(named: .aqua))
        )

        assertOnlyTemplatePixels(in: darkBitmap)
        assertOnlyTemplatePixels(in: lightBitmap)
        XCTAssertTrue(try hasOpaquePixel(in: darkBitmap) { color in
            luminance(of: color) > 0.8
        })
        XCTAssertTrue(try hasOpaquePixel(in: lightBitmap) { color in
            luminance(of: color) < 0.2
        })
        for bitmap in [darkBitmap, lightBitmap] {
            XCTAssertFalse(
                try containsColor(
                    in: bitmap,
                    contains: rules.warningColor,
                    tolerance: 0.02
                )
            )
            XCTAssertFalse(
                try containsColor(
                    in: bitmap,
                    contains: rules.criticalColor,
                    tolerance: 0.02
                )
            )
        }
    }

    func test多指标图标生成有效图片和像素数据() throws {
        let indicators = [
            MenuBarIndicatorModel(shortCode: "ROU", percent: 40, healthState: .normal, accessibilityLabel: "Routin"),
            MenuBarIndicatorModel(shortCode: "DS", percent: nil, healthState: .warning, accessibilityLabel: "DeepSeek")
        ]
        let image = MenuBarMultiUsageIcon.image(indicators: indicators)

        XCTAssertGreaterThan(image.size.height, 0)
        let bitmap = try renderedBitmap(image)
        let byteCount = bitmap.bytesPerRow * bitmap.pixelsHigh
        XCTAssertGreaterThan(byteCount, 0)
        let hasPixel = bitmap.bitmapData.map { pointer in
            (0..<byteCount).contains { pointer[$0] != 0 }
        } ?? false
        XCTAssertTrue(hasPixel)
        XCTAssertGreaterThan(image.size.width, 0)
    }

    func test同一个多指标图标可分别适配明暗菜单栏() throws {
        let indicator = MenuBarIndicatorModel(
            shortCode: "CC",
            percent: 0,
            healthState: .normal,
            accessibilityLabel: "Command Code，已使用 0%"
        )
        let image = MenuBarMultiUsageIcon.image(indicators: [indicator])
        let darkBitmap = try renderedBitmap(
            image,
            appearance: try XCTUnwrap(NSAppearance(named: .darkAqua))
        )
        let lightBitmap = try renderedBitmap(
            image,
            appearance: try XCTUnwrap(NSAppearance(named: .aqua))
        )

        XCTAssertTrue(try hasOpaquePixel(in: darkBitmap) { color in
            luminance(of: color) > 0.8
        })

        XCTAssertTrue(try hasOpaquePixel(in: lightBitmap) { color in
            luminance(of: color) < 0.2
        })
        assertOnlyTemplatePixels(in: darkBitmap)
        assertOnlyTemplatePixels(in: lightBitmap)
    }

    func test同一个品牌图标可分别适配明暗菜单栏() throws {
        let image = MenuBarMonoBrandLogo.image()
        let darkBitmap = try renderedBitmap(
            image,
            appearance: try XCTUnwrap(NSAppearance(named: .darkAqua))
        )
        let lightBitmap = try renderedBitmap(
            image,
            appearance: try XCTUnwrap(NSAppearance(named: .aqua))
        )

        XCTAssertTrue(try hasOpaquePixel(in: darkBitmap) { color in
            luminance(of: color) > 0.8
        })
        XCTAssertTrue(try hasOpaquePixel(in: lightBitmap) { color in
            luminance(of: color) < 0.2
        })
    }

    func test多指标图标最多绘制五个() {
        let indicators = (0..<6).map { index in
            MenuBarIndicatorModel(
                shortCode: "K\(index)",
                percent: Double(index * 15),
                healthState: .normal,
                accessibilityLabel: "指标\(index)"
            )
        }

        let image = MenuBarMultiUsageIcon.image(indicators: indicators)
        let expectedWidth = MenuBarMultiUsageIcon.imageWidth(for: 5)

        XCTAssertEqual(image.size.width, expectedWidth)
    }

    private func renderedBitmap(_ image: NSImage) throws -> NSBitmapImageRep {
        let pixelScale = 2
        let bitmap = try XCTUnwrap(
            NSBitmapImageRep(
                bitmapDataPlanes: nil,
                pixelsWide: Int(image.size.width) * pixelScale,
                pixelsHigh: Int(image.size.height) * pixelScale,
                bitsPerSample: 8,
                samplesPerPixel: 4,
                hasAlpha: true,
                isPlanar: false,
                colorSpaceName: .calibratedRGB,
                bytesPerRow: 0,
                bitsPerPixel: 0
            )
        )
        bitmap.size = image.size
        let context = try XCTUnwrap(NSGraphicsContext(bitmapImageRep: bitmap))

        NSGraphicsContext.saveGraphicsState()
        NSGraphicsContext.current = context
        image.draw(
            in: NSRect(origin: .zero, size: image.size),
            from: NSRect(origin: .zero, size: image.size),
            operation: .sourceOver,
            fraction: 1
        )
        NSGraphicsContext.restoreGraphicsState()

        return bitmap
    }

    private func renderedBitmap(
        _ image: NSImage,
        appearance: NSAppearance
    ) throws -> NSBitmapImageRep {
        var result: NSBitmapImageRep?
        var renderError: Error?
        appearance.performAsCurrentDrawingAppearance {
            do {
                result = try renderedBitmap(image)
            } catch {
                renderError = error
            }
        }
        if let renderError {
            throw renderError
        }
        return try XCTUnwrap(result)
    }

    private func hasOpaquePixel(
        in bitmap: NSBitmapImageRep,
        matching predicate: (NSColor) -> Bool
    ) throws -> Bool {
        for x in 0..<bitmap.pixelsWide {
            for y in 0..<bitmap.pixelsHigh {
                guard let color = bitmap.colorAt(x: x, y: y),
                      color.alphaComponent > 0.8
                else {
                    continue
                }
                if predicate(color) {
                    return true
                }
            }
        }
        return false
    }

    private func luminance(of color: NSColor) -> CGFloat {
        let rgb = color.usingColorSpace(.sRGB) ?? color
        return 0.2126 * rgb.redComponent
            + 0.7152 * rgb.greenComponent
            + 0.0722 * rgb.blueComponent
    }

    private func containsColor(
        in bitmap: NSBitmapImageRep,
        contains expected: MenuBarColorComponents,
        tolerance: Double
    ) throws -> Bool {
        for x in 0..<bitmap.pixelsWide {
            for y in 0..<bitmap.pixelsHigh {
                guard
                    let color = bitmap.colorAt(x: x, y: y),
                    let rgb = color.usingColorSpace(.sRGB)
                else { continue }

                if abs(rgb.redComponent - expected.red) < tolerance,
                   abs(rgb.greenComponent - expected.green) < tolerance,
                   abs(rgb.blueComponent - expected.blue) < tolerance,
                   rgb.alphaComponent > 0.9 {
                    return true
                }
            }
        }
        return false
    }

    private func colorMatches(
        _ color: NSColor,
        expected: MenuBarColorComponents
    ) -> Bool {
        guard let rgb = color.usingColorSpace(.sRGB) else { return false }
        return abs(rgb.redComponent - expected.red) < 0.05
            && abs(rgb.greenComponent - expected.green) < 0.05
            && abs(rgb.blueComponent - expected.blue) < 0.05
            && rgb.alphaComponent > 0.9
    }
    func test余额单元比进度单元更宽且混合宽度按实际单元累加() {
        let progress = MenuBarIndicatorModel(
            shortCode: "GLM",
            percent: 60,
            healthState: .normal,
            accessibilityLabel: "GLM",
            content: .progress(60)
        )
        let balance = MenuBarIndicatorModel(
            shortCode: "DS",
            percent: nil,
            healthState: .normal,
            accessibilityLabel: "DeepSeek",
            content: .balance("12")
        )

        XCTAssertGreaterThan(
            MenuBarMultiUsageIcon.imageWidth(for: [balance]),
            MenuBarMultiUsageIcon.imageWidth(for: [progress])
        )
        XCTAssertEqual(
            MenuBarMultiUsageIcon.imageWidth(for: [progress, balance]),
            MenuBarMultiUsageIcon.outerPadding * 2
                + MenuBarMultiUsageIcon.unitWidth
                + MenuBarMultiUsageIcon.balanceUnitWidth
                + MenuBarMultiUsageIcon.gap
        )
    }

    func test余额圆圈文字使用短码前景色而非健康状态色() throws {
        var rules = MenuBarColorRules.standard
        rules.normalColor = .init(red: 0.1, green: 0.9, blue: 0.3)
        rules.criticalColor = .init(red: 0.95, green: 0.1, blue: 0.2)
        let indicator = MenuBarIndicatorModel(
            shortCode: "DS",
            percent: nil,
            healthState: .normal,
            accessibilityLabel: "余额正常",
            content: .balance("99")
        )
        let bitmap = try renderedBitmap(
            MenuBarMultiUsageIcon.image(indicators: [indicator])
        )

        XCTAssertFalse(
            try containsColor(
                in: bitmap,
                contains: rules.normalColor,
                tolerance: 0.05
            )
        )
        XCTAssertFalse(
            try containsColor(
                in: bitmap,
                contains: rules.criticalColor,
                tolerance: 0.05
            )
        )
    }

    func test进度填充与边框之间保留空隙() throws {
        var rules = MenuBarColorRules.standard
        rules.normalColor = .init(red: 0.1, green: 0.9, blue: 0.3)
        let indicator = MenuBarIndicatorModel(
            shortCode: "GLM",
            percent: 100,
            healthState: .normal,
            accessibilityLabel: "GLM，已使用 100%",
            content: .progress(100)
        )
        let bitmap = try renderedBitmap(
            MenuBarMultiUsageIcon.image(indicators: [indicator])
        )
        let imageWidth = MenuBarMultiUsageIcon.imageWidth(for: [indicator])
        let pixelScale = Double(bitmap.pixelsWide) / imageWidth
        let trackX = MenuBarMultiUsageIcon.outerPadding + 9.5
        let gapX = Int(((trackX + 1) * pixelScale).rounded())
        let centerY = Int((13 * pixelScale).rounded())
        let gapColor = try XCTUnwrap(bitmap.colorAt(x: gapX, y: centerY))

        XCTAssertLessThan(gapColor.alphaComponent, 0.8)
        XCTAssertFalse(colorMatches(gapColor, expected: rules.normalColor))
        assertOnlyTemplatePixels(in: bitmap)
    }

    func test上下百分比和余额文字使用短码前景色() throws {
        var rules = MenuBarColorRules.standard
        rules.normalColor = .init(red: 0.1, green: 0.9, blue: 0.3)
        rules.warningColor = .init(red: 0.9, green: 0.5, blue: 0.1)
        let indicators = [
            MenuBarIndicatorModel(
                shortCode: "GLM",
                percent: 85,
                healthState: .warning,
                accessibilityLabel: "GLM，已使用 85%",
                content: .progress(85),
                style: .stacked
            ),
            MenuBarIndicatorModel(
                shortCode: "DS",
                percent: nil,
                healthState: .warning,
                accessibilityLabel: "DeepSeek，余额不足",
                balanceCurrencyText: "¥1",
                content: .balance("1"),
                style: .stacked
            )
        ]
        let image = MenuBarMultiUsageIcon.image(indicators: indicators)
        let darkBitmap = try renderedBitmap(
            image,
            appearance: try XCTUnwrap(NSAppearance(named: .darkAqua))
        )
        let lightBitmap = try renderedBitmap(
            image,
            appearance: try XCTUnwrap(NSAppearance(named: .aqua))
        )

        XCTAssertTrue(
            try hasOpaquePixel(in: darkBitmap) { color in
                luminance(of: color) > 0.8
            }
        )
        XCTAssertTrue(
            try hasOpaquePixel(in: lightBitmap) { color in
                luminance(of: color) < 0.2
            }
        )
        XCTAssertFalse(
            try containsColor(
                in: darkBitmap,
                contains: rules.warningColor,
                tolerance: 0.08
            )
        )
        XCTAssertFalse(
            try containsColor(
                in: darkBitmap,
                contains: rules.normalColor,
                tolerance: 0.05
            )
        )
        assertOnlyTemplatePixels(in: darkBitmap)
        assertOnlyTemplatePixels(in: lightBitmap)
    }

    func test菜单栏图标渲染不再读取告警颜色规则() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "MenuBarLabelView.swift"
        ])

        XCTAssertFalse(source.contains("colorRules"))
        XCTAssertFalse(source.contains(".color(for:"))
        XCTAssertFalse(source.contains("warningColor"))
        XCTAssertFalse(source.contains("criticalColor"))
        XCTAssertFalse(source.contains("normalColor"))
    }

    /// 模板色断言：所有可见像素必须是中性灰阶，不能残留任何规则颜色。
    private func assertOnlyTemplatePixels(
        in bitmap: NSBitmapImageRep,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        for x in 0..<bitmap.pixelsWide {
            for y in 0..<bitmap.pixelsHigh {
                guard
                    let color = bitmap.colorAt(x: x, y: y)?.usingColorSpace(.sRGB),
                    color.alphaComponent > 0.05
                else { continue }
                XCTAssertEqual(
                    color.redComponent,
                    color.greenComponent,
                    accuracy: 0.02,
                    "红色分量应等于绿色分量",
                    file: file,
                    line: line
                )
                XCTAssertEqual(
                    color.greenComponent,
                    color.blueComponent,
                    accuracy: 0.02,
                    "绿色分量应等于蓝色分量",
                    file: file,
                    line: line
                )
            }
        }
    }

}
