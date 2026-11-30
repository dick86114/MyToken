import AppKit
import XCTest
import Foundation
@testable import RoutinUsage

final class MenuBarLabelViewTests: XCTestCase {
    func test余额圆圈按整数部分缩写并省略小数() {
        XCTAssertEqual(MenuBarBalanceFormatter.compactText(Decimal(string: "12.36")), "12")
        XCTAssertEqual(MenuBarBalanceFormatter.compactText(Decimal(string: "999.95")), "999")
        XCTAssertEqual(MenuBarBalanceFormatter.compactText(Decimal(string: "1500.95")), "1k")
        XCTAssertEqual(MenuBarBalanceFormatter.compactText(Decimal(string: "20999")), "20k")
        XCTAssertEqual(MenuBarBalanceFormatter.compactText(Decimal(string: "200999")), "200k")
        XCTAssertEqual(MenuBarBalanceFormatter.compactText(Decimal(string: "4200000")), "4M")
        XCTAssertEqual(MenuBarBalanceFormatter.compactText(Decimal(string: "-1500")), "-1k")
        XCTAssertEqual(MenuBarBalanceFormatter.compactText(nil), "--")
    }

    func test余额紧凑货币文本包含币种且省略小数() {
        XCTAssertEqual(
            MenuBarBalanceFormatter.compactCurrencyText(
                Decimal(string: "12.36"),
                currencyCode: "CNY"
            ),
            "¥12"
        )
        XCTAssertEqual(
            MenuBarBalanceFormatter.compactCurrencyText(
                Decimal(string: "999"),
                currencyCode: "$"
            ),
            "$999"
        )
        XCTAssertEqual(
            MenuBarBalanceFormatter.compactCurrencyText(nil, currencyCode: "USD"),
            "--"
        )
    }
    func test多指标悬停提示按凭证换行() {
        let indicators = [
            MenuBarIndicatorModel(
                shortCode: "GLM",
                percent: 27,
                healthState: .normal,
                accessibilityLabel: "GLM，武，已使用 27%"
            ),
            MenuBarIndicatorModel(
                shortCode: "DS",
                percent: nil,
                healthState: .normal,
                accessibilityLabel: "DeepSeek，亮，余额 33.19"
            )
        ]

        XCTAssertEqual(
            MenuBarIndicatorModel.hoverSummary(for: indicators),
            "GLM，武，已使用 27%\nDeepSeek，亮，余额 33.19"
        )
    }

    @MainActor
    func test多指标图标不使用系统模板() {
        XCTAssertFalse(MenuBarMultiUsageIcon.image(indicators: []).isTemplate)
    }

    func test菜单栏前景色随菜单栏明暗映射黑白模板色() throws {
        XCTAssertEqual(
            resolvedMenuBarForegroundColor(
                for: try XCTUnwrap(NSAppearance(named: .darkAqua))
            ).usingColorSpace(.sRGB),
            NSColor.white.usingColorSpace(.sRGB)
        )
        XCTAssertEqual(
            resolvedMenuBarForegroundColor(
                for: try XCTUnwrap(NSAppearance(named: .aqua))
            ).usingColorSpace(.sRGB),
            NSColor.black.usingColorSpace(.sRGB)
        )
    }

    func test上下样式的告警百分比仍使用模板前景色() throws {
        let indicator = MenuBarIndicatorModel(
            shortCode: "GLM",
            percent: 96,
            healthState: .critical,
            accessibilityLabel: "",
            style: .stacked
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

        XCTAssertTrue(
            try hasOpaquePixel(in: darkBitmap) { color in
                color.redComponent > 0.8
                    && color.greenComponent > 0.8
                    && color.blueComponent > 0.8
            }
        )
        XCTAssertTrue(
            try hasOpaquePixel(in: lightBitmap) { color in
                color.redComponent < 0.2
                    && color.greenComponent < 0.2
                    && color.blueComponent < 0.2
            }
        )
        for bitmap in [darkBitmap, lightBitmap] {
            for x in 0..<bitmap.pixelsWide {
                for y in 0..<bitmap.pixelsHigh {
                    guard
                        let color = bitmap.colorAt(x: x, y: y)?
                            .usingColorSpace(.sRGB),
                        color.alphaComponent > 0.05
                    else { continue }
                    XCTAssertEqual(
                        color.redComponent,
                        color.greenComponent,
                        accuracy: 0.02
                    )
                    XCTAssertEqual(
                        color.greenComponent,
                        color.blueComponent,
                        accuracy: 0.02
                    )
                }
            }
        }
    }

    private func renderedBitmap(
        _ image: NSImage,
        appearance: NSAppearance
    ) throws -> NSBitmapImageRep {
        var result: NSBitmapImageRep?
        var renderError: Error?
        appearance.performAsCurrentDrawingAppearance {
            do {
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
                let context = try XCTUnwrap(
                    NSGraphicsContext(bitmapImageRep: bitmap)
                )
                NSGraphicsContext.saveGraphicsState()
                NSGraphicsContext.current = context
                image.draw(
                    in: NSRect(origin: .zero, size: image.size),
                    from: NSRect(origin: .zero, size: image.size),
                    operation: .sourceOver,
                    fraction: 1
                )
                NSGraphicsContext.restoreGraphicsState()
                result = bitmap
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
                guard
                    let color = bitmap.colorAt(x: x, y: y)?
                        .usingColorSpace(.sRGB),
                    color.alphaComponent > 0.8
                else { continue }
                if predicate(color) {
                    return true
                }
            }
        }
        return false
    }

    func test状态和无数据指标使用独立内容类型() throws {
       let configuration = KeyConfiguration(
           id: UUID(),
           name: "测试供应商",
           keySuffix: "",
           sortOrder: 0,
           providerID: .glm,
           credentialKind: .apiKey
       )
       let descriptor = try XCTUnwrap(
           ProviderRegistry.builtInDescriptors.first(where: { $0.id == .glm })
       )
       let statusMetric = NormalizedUsageMetric(
           id: "availability",
           label: "账户状态",
           value: nil,
           unit: .boolean,
           presentation: .status,
           semantic: .status,
           healthState: .normal
       )
       let statusState = KeyUsageState(
           configuration: configuration,
           snapshot: UsageSnapshot(
               planName: "测试",
               kind: .periodic,
               fiveHour: nil,
               weekly: nil,
               token: nil,
               allowedModels: [],
               fetchedAt: .now,
               metrics: [statusMetric]
           ),
           lastSuccessAt: .now,
           isRefreshing: false,
           isStale: false,
           error: nil
       )

       XCTAssertEqual(
           MenuBarIndicatorModel.make(state: statusState, descriptor: descriptor, metric: statusMetric).content,
           .status
       )
       XCTAssertEqual(
           MenuBarIndicatorModel.make(state: statusState, descriptor: descriptor, metric: nil).content,
           .none
       )
   }
}
