import AppKit
import XCTest
@testable import RoutinUsage

final class MenuBarStackedSpacingTests: XCTestCase {
    private func progress(
        _ code: String,
        _ percent: Double,
        hidesUnits: Bool = false
    ) -> MenuBarIndicatorModel {
        MenuBarIndicatorModel(
            shortCode: code,
            percent: percent,
            healthState: .normal,
            accessibilityLabel: code,
            content: .progress(percent),
            style: .stacked,
            hidesUnits: hidesUnits
        )
    }

    private func balance(
        _ code: String,
        _ text: String,
        currency: String,
        hidesUnits: Bool = false
    ) -> MenuBarIndicatorModel {
        MenuBarIndicatorModel(
            shortCode: code,
            percent: nil,
            healthState: .normal,
            accessibilityLabel: code,
            balanceCurrencyText: hidesUnits ? nil : currency + text,
            content: .balance(text),
            style: .stacked,
            hidesUnits: hidesUnits
        )
    }

    func test混合百分比与余额条目使用统一可见间距() {
        // 覆盖用户截图中的五类条目：百分比、货币符号、1–3 位数值、
        // K/M/B 数量级、隐藏单位，以及两字母和三字母短码。
        let indicators = [
            progress("CMD", 3, hidesUnits: true),
            progress("GLM", 48, hidesUnits: true),
            progress("MIM", 16, hidesUnits: true),
            balance("DS", "16", currency: "$", hidesUnits: true),
            balance("MIM", "12", currency: "¥", hidesUnits: true),
            progress("GLM", 100),
            balance("DS", "999", currency: "¥"),
            balance("MIM", "1k", currency: "$"),
            balance("DS", "20k", currency: "¥"),
            balance("MIM", "1B", currency: "$"),
            progress("OC", 7),
        ]

        for indicator in indicators {
            let contentWidth = MenuBarMultiUsageIcon.stackedContentWidth(for: indicator)
            let unitWidth = MenuBarMultiUsageIcon.unitWidth(for: indicator)
            XCTAssertEqual(
                (unitWidth - contentWidth) / 2,
                MenuBarMultiUsageIcon.stackedHorizontalPadding,
                accuracy: 0.001,
                "\(indicator.shortCode) 的左右留白与条目间距不一致"
            )
            XCTAssertEqual(
                unitWidth,
                MenuBarMultiUsageIcon.stackedUnitWidth(for: indicator),
                accuracy: 0.001
            )
        }
    }

    func test条目宽度随数值位数与数量级增长且总宽紧凑() {
        let shorter = progress("GLM", 5, hidesUnits: true)
        let medium = progress("GLM", 52, hidesUnits: true)
        let longer = progress("GLM", 100)

        XCTAssertLessThan(
            MenuBarMultiUsageIcon.stackedContentWidth(for: shorter),
            MenuBarMultiUsageIcon.stackedContentWidth(for: medium)
        )
        XCTAssertLessThan(
            MenuBarMultiUsageIcon.stackedContentWidth(for: medium),
            MenuBarMultiUsageIcon.stackedContentWidth(for: longer)
        )

        let oneDigit = MenuBarMultiUsageIcon.stackedContentWidth(
            for: balance("DS", "9", currency: "$")
        )
        let twoDigits = MenuBarMultiUsageIcon.stackedContentWidth(
            for: balance("DS", "99", currency: "$")
        )
        let threeDigits = MenuBarMultiUsageIcon.stackedContentWidth(
            for: balance("DS", "999", currency: "$")
        )
        XCTAssertLessThan(oneDigit, twoDigits)
        XCTAssertLessThan(twoDigits, threeDigits)

        let kilo = MenuBarMultiUsageIcon.stackedContentWidth(
            for: balance("DS", "1k", currency: "$")
        )
        let twentyKilo = MenuBarMultiUsageIcon.stackedContentWidth(
            for: balance("DS", "20k", currency: "$")
        )
        let twoHundredKilo = MenuBarMultiUsageIcon.stackedContentWidth(
            for: balance("DS", "200k", currency: "$")
        )
        XCTAssertLessThan(kilo, twentyKilo)
        XCTAssertLessThan(twentyKilo, twoHundredKilo)

        let screenshotIndicators = [
            progress("CMD", 3, hidesUnits: true),
            progress("GLM", 48, hidesUnits: true),
            progress("MIM", 16, hidesUnits: true),
            balance("DS", "16", currency: "$", hidesUnits: true),
            balance("MIM", "12", currency: "¥", hidesUnits: true),
        ]
        let expectedWidth = MenuBarMultiUsageIcon.outerPadding * 2
            + screenshotIndicators.reduce(0) { total, indicator in
                total + MenuBarMultiUsageIcon.unitWidth(for: indicator)
            }
        XCTAssertEqual(
            MenuBarMultiUsageIcon.imageWidth(for: screenshotIndicators),
            expectedWidth,
            accuracy: 0.01
        )
        // 旧实现固定使用 38pt 百分比槽与 24pt 余额槽，五条总宽 165pt；
        // 新实现按内容定宽，同一组条目必须明显更紧凑。
        XCTAssertLessThan(
            MenuBarMultiUsageIcon.imageWidth(for: screenshotIndicators),
            140
        )
    }

    func test上下样式文本保留固定边距且不被裁切() throws {
        let indicators = [
            progress("GLM", 100),
            progress("CMD", 7, hidesUnits: true),
            balance("DS", "999", currency: "¥"),
            balance("MIM", "1k", currency: "$"),
        ]
        let image = MenuBarMultiUsageIcon.image(indicators: indicators)
        let bitmap = try XCTUnwrap(
            NSBitmapImageRep(data: try XCTUnwrap(image.tiffRepresentation))
        )
        let scale = CGFloat(bitmap.pixelsWide) / image.size.width
        // 每个条目左右各 3.5pt 留白；检查最外侧 1.5pt 内没有任何字形像素。
        let margin = max(1, Int((1.5 * scale).rounded(.down)))

        var cursor = MenuBarMultiUsageIcon.outerPadding
        for indicator in indicators {
            let unitWidth = MenuBarMultiUsageIcon.unitWidth(for: indicator)
            let start = Int((cursor * scale).rounded())
            let end = Int(((cursor + unitWidth) * scale).rounded())

            for x in start..<(start + margin) {
                XCTAssertFalse(
                    hasOpaquePixel(in: bitmap, column: x),
                    "\(indicator.shortCode) 的左侧留白被文字侵入"
                )
            }
            for x in (end - margin)..<end {
                XCTAssertFalse(
                    hasOpaquePixel(in: bitmap, column: x),
                    "\(indicator.shortCode) 的右侧留白被文字侵入"
                )
            }
            XCTAssertTrue(
                (start..<end).contains { hasOpaquePixel(in: bitmap, column: $0) },
                "\(indicator.shortCode) 的内容没有绘制出来"
            )
            cursor += unitWidth
        }

        XCTAssertEqual(
            cursor,
            MenuBarMultiUsageIcon.imageWidth(for: indicators)
                - MenuBarMultiUsageIcon.outerPadding,
            accuracy: 0.01
        )
    }

    private func hasOpaquePixel(
        in bitmap: NSBitmapImageRep,
        column: Int
    ) -> Bool {
        guard column >= 0, column < bitmap.pixelsWide else { return false }
        for y in 0..<bitmap.pixelsHigh {
            if let color = bitmap.colorAt(x: column, y: y),
               color.alphaComponent > 0.05 {
                return true
            }
        }
        return false
    }
}
