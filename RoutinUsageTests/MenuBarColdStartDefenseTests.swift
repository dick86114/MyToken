import AppKit
import XCTest
@testable import RoutinUsage

final class MenuBarColdStartDefenseTests: XCTestCase {
    func test短码字体无效或缺失时回退可用系统字体() throws {
        let normal = MenuBarMultiUsageIcon.codeFont(for: 2)
        XCTAssertTrue(MenuBarMultiUsageIcon.isUsableFont(normal))
        XCTAssertEqual(normal.pointSize, 8.4, accuracy: 0.01)

        let invalidFont = try XCTUnwrap(NSFont(name: "Helvetica", size: .infinity))
        XCTAssertFalse(MenuBarMultiUsageIcon.isUsableFont(invalidFont))
        XCTAssertFalse(MenuBarMultiUsageIcon.isUsableFont(nil))

        let emptyPreferred = MenuBarMultiUsageIcon.codeFont(
            for: 2,
            preferredProvider: { _ in nil }
        )
        XCTAssertTrue(MenuBarMultiUsageIcon.isUsableFont(emptyPreferred))
        XCTAssertEqual(emptyPreferred.pointSize, 8.4, accuracy: 0.01)
        XCTAssertEqual(
            emptyPreferred.fontName,
            NSFont.systemFont(ofSize: 8.4, weight: .bold).fontName
        )

        let invalidPreferred = MenuBarMultiUsageIcon.codeFont(
            for: 3,
            preferredProvider: { _ in invalidFont }
        )
        XCTAssertTrue(MenuBarMultiUsageIcon.isUsableFont(invalidPreferred))
        XCTAssertEqual(invalidPreferred.pointSize, 7, accuracy: 0.01)
        XCTAssertEqual(
            invalidPreferred.fontName,
            NSFont.systemFont(ofSize: 7, weight: .bold).fontName
        )

        let bothMissing = MenuBarMultiUsageIcon.codeFont(
            for: 1,
            preferredProvider: { _ in nil },
            fallbackProvider: { _ in nil }
        )
        XCTAssertTrue(MenuBarMultiUsageIcon.isUsableFont(bothMissing))
        XCTAssertEqual(bothMissing.pointSize, 9.5, accuracy: 0.01)
        XCTAssertEqual(
            bothMissing.fontName,
            NSFont.systemFont(ofSize: 9.5).fontName
        )
    }

    func test短码属性构造nil安全且所有值有效() throws {
        let attributes = MenuBarMultiUsageIcon.shortCodeTextAttributes(
            font: nil,
            foregroundColor: nil,
            characterCount: 2
        )
        let font = try XCTUnwrap(attributes[.font] as? NSFont)
        XCTAssertTrue(MenuBarMultiUsageIcon.isUsableFont(font))
        XCTAssertEqual(font.pointSize, 8.4, accuracy: 0.01)
        let color = try XCTUnwrap(attributes[.foregroundColor] as? NSColor)
        XCTAssertNotNil(color.usingColorSpace(.sRGB))
        for (_, value) in attributes {
            XCTAssertFalse(value is NSNull)
        }
        let size = NSString(string: "A").size(withAttributes: attributes)
        XCTAssertTrue(size.width.isFinite && size.width > 0)
        XCTAssertTrue(size.height.isFinite && size.height > 0)

        let invalidFont = try XCTUnwrap(NSFont(name: "Helvetica", size: .infinity))
        let invalidAttributes = MenuBarMultiUsageIcon.shortCodeTextAttributes(
            font: invalidFont,
            foregroundColor: .black,
            characterCount: 3
        )
        let fallbackFont = try XCTUnwrap(invalidAttributes[.font] as? NSFont)
        XCTAssertTrue(MenuBarMultiUsageIcon.isUsableFont(fallbackFont))
        XCTAssertEqual(fallbackFont.pointSize, 7, accuracy: 0.01)
        XCTAssertEqual(invalidAttributes[.foregroundColor] as? NSColor, .black)
        let invalidSize = NSString(string: "G").size(withAttributes: invalidAttributes)
        XCTAssertTrue(invalidSize.width.isFinite && invalidSize.width > 0)

        let textAttributes = MenuBarMultiUsageIcon.textAttributes(
            font: nil,
            color: nil,
            tracking: 0.75
        )
        XCTAssertEqual(textAttributes[.kern] as? CGFloat, 0.75)
        XCTAssertNotNil(textAttributes[.font] as? NSFont)
        XCTAssertNotNil(textAttributes[.foregroundColor] as? NSColor)
    }

    func test空短码安全返回且不绘制无效内容() throws {
        let empty = MenuBarIndicatorModel(
            shortCode: "",
            percent: nil,
            healthState: .normal,
            accessibilityLabel: "",
            content: .none
        )
        let bitmap = try renderedBitmap(
            MenuBarMultiUsageIcon.image(indicators: [empty])
        )
        for x in 0..<bitmap.pixelsWide {
            for y in 0..<bitmap.pixelsHigh {
                let alpha = bitmap.colorAt(x: x, y: y)?.alphaComponent ?? 0
                XCTAssertLessThanOrEqual(alpha, 0.05)
            }
        }

        let emptyProgress = MenuBarIndicatorModel(
            shortCode: "",
            percent: 60,
            healthState: .normal,
            accessibilityLabel: "",
            content: .progress(60)
        )
        XCTAssertNoThrow(try renderedBitmap(
            MenuBarMultiUsageIcon.image(indicators: [emptyProgress])
        ))

        let emptyStacked = MenuBarIndicatorModel(
            shortCode: "",
            percent: nil,
            healthState: .normal,
            accessibilityLabel: "",
            content: .status,
            style: .stacked
        )
        XCTAssertEqual(
            MenuBarMultiUsageIcon.stackedContentWidth(for: emptyStacked),
            0,
            accuracy: 0.01
        )
        XCTAssertNoThrow(try renderedBitmap(
            MenuBarMultiUsageIcon.image(indicators: [emptyStacked])
        ))
    }

    func test冷启动首帧在激活前避让并激活后补绘() {
        var gate = MenuBarFirstFrameGate()
        XCTAssertFalse(gate.allowsRendering)

        XCTAssertEqual(
            gate.handle(.updateRequested(isApplicationActive: false)),
            [.deferRender, .scheduleFallback]
        )
        XCTAssertFalse(gate.allowsRendering)
        XCTAssertEqual(
            gate.handle(.updateRequested(isApplicationActive: false)),
            [.deferRender]
        )
        XCTAssertFalse(gate.allowsRendering)

        XCTAssertEqual(
            gate.handle(.applicationDidBecomeActive),
            [.cancelFallback, .renderNow]
        )
        XCTAssertTrue(gate.allowsRendering)

        XCTAssertEqual(
            gate.handle(.updateRequested(isApplicationActive: true)),
            [.renderNow]
        )
        XCTAssertEqual(
            gate.handle(.applicationDidBecomeActive),
            [.renderNow]
        )
        XCTAssertEqual(gate.handle(.fallbackTimeoutFired), [])
    }

    func test应用已激活时首帧直接放行() {
        var gate = MenuBarFirstFrameGate()
        XCTAssertEqual(
            gate.handle(.updateRequested(isApplicationActive: true)),
            [.renderNow]
        )
        XCTAssertTrue(gate.allowsRendering)
        XCTAssertEqual(
            gate.handle(.updateRequested(isApplicationActive: true)),
            [.renderNow]
        )
    }

    func test未收到激活通知时兜底超时放行首帧() {
        var gate = MenuBarFirstFrameGate()
        XCTAssertEqual(
            gate.handle(.updateRequested(isApplicationActive: false)),
            [.deferRender, .scheduleFallback]
        )
        XCTAssertEqual(
            gate.handle(.fallbackTimeoutFired),
            [.cancelFallback, .renderNow]
        )
        XCTAssertTrue(gate.allowsRendering)
        XCTAssertEqual(
            gate.handle(.updateRequested(isApplicationActive: false)),
            [.renderNow]
        )
    }

    func test状态栏控制器在激活前延迟装配图标并在激活后补绘() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "App", "StatusBarController.swift"
        ])
        XCTAssertTrue(source.contains("private var firstFrameGate = MenuBarFirstFrameGate()"))
        XCTAssertTrue(source.contains("NSApplication.didBecomeActiveNotification"))
        XCTAssertTrue(source.contains("firstFrameGate.handle(.applicationDidBecomeActive)"))
        XCTAssertTrue(source.contains(
            "firstFrameGate.handle(.updateRequested(isApplicationActive: NSApp.isActive))"
        ))
    }

    private func renderedBitmap(_ image: NSImage) throws -> NSBitmapImageRep {
        let pixelScale = 2
        let bitmap = try XCTUnwrap(
            NSBitmapImageRep(
                bitmapDataPlanes: nil,
                pixelsWide: max(1, Int(image.size.width) * pixelScale),
                pixelsHigh: max(1, Int(image.size.height) * pixelScale),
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
}
