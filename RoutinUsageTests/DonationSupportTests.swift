import AppKit
import XCTest
@testable import RoutinUsage

final class DonationSupportTests: XCTestCase {
    func test咖啡金色配色与浅色白底深色黑底主题() {
        let light = DonationAppearance.palette(dark: false)
        let dark = DonationAppearance.palette(dark: true)

        // 浅色外观使用白色弹窗背景，深色外观使用黑色弹窗背景。
        XCTAssertEqual(light.card, ThemeColor(0xFFFFFF))
        XCTAssertEqual(dark.card, ThemeColor(0x000000))
        // 二维码本身始终放在白底卡片上，保证高对比可扫。
        XCTAssertEqual(light.qrCard, ThemeColor(0xFFFFFF))
        XCTAssertEqual(dark.qrCard, ThemeColor(0xFFFFFF))

        // 咖啡图标与点缀为金色/琥珀色，不是告警红或状态色。
        for palette in [light, dark] {
            XCTAssertGreaterThan(palette.icon.red, palette.icon.green)
            XCTAssertGreaterThan(palette.icon.green, palette.icon.blue)
            XCTAssertGreaterThan(palette.accent.red, palette.accent.green)
            XCTAssertGreaterThan(palette.accent.green, palette.accent.blue)
            XCTAssertGreaterThan(palette.iconGlow.green, 0.5)
        }

        // 弹窗标题、正文与辅助说明在浅色/深色卡片上都满足 WCAG AA 文字对比度。
        for palette in [light, dark] {
            for ink in [palette.title, palette.body, palette.secondary] {
                XCTAssertGreaterThanOrEqual(
                    contrastRatio(ink, over: palette.card),
                    4.5,
                    "文字颜色 \(ink) 在卡片 \(palette.card) 上对比度不足"
                )
            }
        }

        // 浅深外观的强调色与弹窗阴影都有区分，避免混用。
        XCTAssertNotEqual(light.icon, dark.icon)
        XCTAssertNotEqual(light.scrimOpacity, dark.scrimOpacity)
        XCTAssertGreaterThan(light.shadowOpacity, 0)
        XCTAssertGreaterThan(dark.shadowOpacity, 0)
    }

    func test咖啡图标慢呼吸动画参数与减少动态效果() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "DonationSupportView.swift"
        ])
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])

        XCTAssertGreaterThanOrEqual(DonationAppearance.breathingPeriod, 2.4)
        XCTAssertLessThanOrEqual(DonationAppearance.breathingPeriod, 3.2)
        XCTAssertEqual(DonationAppearance.breathingMinimumOpacity, 0.55, accuracy: 0.001)
        XCTAssertEqual(DonationAppearance.iconSymbol, "cup.and.saucer.fill")
        XCTAssertEqual(DonationAppearance.qrAssetName, "DonationQRCode")

        XCTAssertTrue(source.contains("TimelineView("))
        XCTAssertTrue(source.contains("minimumInterval: 1.0 / 30.0"))
        XCTAssertTrue(source.contains("paused: reduceMotion"))
        XCTAssertTrue(source.contains("accessibilityReduceMotion"))
        XCTAssertTrue(source.contains("accessibilityReduceTransparency"))
        XCTAssertTrue(source.contains("reduceMotion ? 1 : 0.98 + 0.06 * progress"))
        XCTAssertTrue(source.contains("breathingMinimumOpacity"))
        XCTAssertTrue(source.contains("DonationAppearance.iconSymbol"))
        XCTAssertTrue(source.contains(".onHover"))
        XCTAssertTrue(source.contains("请作者喝杯咖啡"))
        XCTAssertTrue(source.contains("accessibilityLabel(\"赞赏支持\")"))
        XCTAssertTrue(source.contains("accessibilityHint(\"打开微信赞赏二维码\")"))

        // 呼吸动画只存在于独立的图标子视图，且弹窗关闭后随内容释放。
        XCTAssertTrue(popover.contains("DonationCoffeeButton(action: openDonationPopup)"))
        XCTAssertTrue(popover.contains("private func openDonationPopup()"))
        XCTAssertTrue(popover.contains("private func closeDonationPopup()"))
    }

    func test咖啡图标位于模式切换左侧且模式切换与设置按钮顺序不变() throws {
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let toolbarStart = try XCTUnwrap(popover.range(of: "var toolbar: some View"))
        let toolbar = String(popover[toolbarStart.lowerBound...])

        let donationIndex = try XCTUnwrap(
            toolbar.range(of: "DonationCoffeeButton(")
        ).lowerBound
        let densityIndex = try XCTUnwrap(
            toolbar.range(of: "UsageCardDensitySegmentedControl(")
        ).lowerBound
        let gearIndex = try XCTUnwrap(
            toolbar.range(of: "GlassIconButton(")
        ).lowerBound

        XCTAssertLessThan(donationIndex, densityIndex)
        XCTAssertLessThan(densityIndex, gearIndex)
        XCTAssertTrue(toolbar.contains("keyboardShortcut(\",\")"))
        XCTAssertTrue(toolbar.contains("help: \"设置\""))
    }

    func test赞赏弹窗默认关闭点击咖啡图标打开并可关闭() throws {
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let popup = try TestSourceReader.read([
            "RoutinUsage", "Views", "DonationSupportView.swift"
        ])

        XCTAssertTrue(popover.contains("@State private var showsDonation = false"))
        XCTAssertTrue(popover.contains("if showsDonation"))
        XCTAssertTrue(popover.contains("DonationPopup(onClose: closeDonationPopup)"))
        XCTAssertTrue(popover.contains("showsDonation = true"))
        XCTAssertTrue(popover.contains("showsDonation = false"))

        XCTAssertTrue(popup.contains("let onClose: () -> Void"))
        XCTAssertTrue(popup.contains("Button(action: onClose)"))
        XCTAssertTrue(popup.contains("onTapGesture(perform: onClose)"))
        XCTAssertTrue(popup.contains("onExitCommand(perform: onClose)"))
        XCTAssertTrue(popup.contains("accessibilityLabel(\"关闭赞赏弹窗\")"))
    }

    func test赞赏弹窗结构与主题背景文案及无障碍() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "DonationSupportView.swift"
        ])
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])

        XCTAssertTrue(source.contains("DonationAppearance.palette(dark: colorScheme == .dark)"))
        XCTAssertTrue(source.contains("赞赏支持 · MyToken"))
        XCTAssertTrue(source.contains("heart.fill"))
        XCTAssertTrue(source.contains("MyToken 完全免费，无任何广告与数据追踪"))
        XCTAssertTrue(source.contains("欢迎请作者喝杯咖啡"))
        XCTAssertTrue(source.contains("Image(DonationAppearance.qrAssetName)"))
        XCTAssertTrue(source.contains("微信赞赏码 · 感谢您的支持与鼓励"))
        XCTAssertTrue(source.contains("手机端可长按二维码保存或用微信扫一扫识别"))
        XCTAssertTrue(source.contains("请迪克喝杯咖啡 ☕"))
        XCTAssertTrue(source.contains("Text(\"关闭\")"))
        XCTAssertTrue(source.contains("RoundedRectangle("))
        XCTAssertTrue(source.contains(".fill(palette.card.color)"))
        XCTAssertTrue(source.contains("palette.qrCard"))
        XCTAssertTrue(source.contains("accessibilityLabel(\"微信赞赏二维码\")"))
        XCTAssertTrue(source.contains("accessibilityHint(\"使用微信扫一扫识别，或长按保存二维码\")"))
        XCTAssertTrue(source.contains("accessibilityAddTraits(.isHeader)"))
        XCTAssertTrue(source.contains("accessibilityReduceMotion"))
        XCTAssertTrue(source.contains(".animation(reduceMotion ? nil :"))

        // 只展示静态赞赏码：不发起网络请求、不接支付 SDK。
        XCTAssertFalse(source.contains("URLSession"))
        XCTAssertFalse(source.contains("StoreKit"))
        XCTAssertFalse(source.contains("SKPayment"))
        XCTAssertFalse(source.contains("http://"))
        XCTAssertFalse(source.contains("https://"))
        XCTAssertTrue(popover.contains("if showsDonation"))
        XCTAssertTrue(popover.contains("showsAnalyticsPrompt"))
        XCTAssertTrue(popover.contains("reduceMotion ? nil : .easeOut(duration: 0.18)"))
    }

    func test赞赏二维码资源存在且保留完整二维码与白色留白() throws {
        let projectRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
        let imagesetURL = projectRoot.appendingPathComponent(
            "RoutinUsage/Assets.xcassets/DonationQRCode.imageset"
        )
        let contentsURL = imagesetURL.appendingPathComponent("Contents.json")
        let contentsData = try Data(contentsOf: contentsURL)
        let object = try XCTUnwrap(
            JSONSerialization.jsonObject(with: contentsData) as? [String: Any]
        )
        let images = try XCTUnwrap(object["images"] as? [[String: Any]])
        XCTAssertEqual(images.count, 1)
        let imageEntry = try XCTUnwrap(images.first)
        XCTAssertEqual(imageEntry["idiom"] as? String, "universal")
        XCTAssertEqual(imageEntry["scale"] as? String, "1x")
        let filename = try XCTUnwrap(imageEntry["filename"] as? String)
        XCTAssertEqual(filename, "donation-qr-code.png")

        let imageURL = imagesetURL.appendingPathComponent(filename)
        let data = try Data(contentsOf: imageURL)
        let rep = try XCTUnwrap(NSBitmapImageRep(data: data))
        // 从 1262×1338 源图裁切白色卡片区域后的 813×813 资源，未缩放/未反色。
        XCTAssertEqual(rep.pixelsWide, 813)
        XCTAssertEqual(rep.pixelsHigh, 813)

        func luminance(_ color: NSColor?) -> CGFloat {
            guard let color = color?.usingColorSpace(.sRGB) else { return 0 }
            return 0.2126 * color.redComponent
                + 0.7152 * color.greenComponent
                + 0.0722 * color.blueComponent
        }

        // 四周边缘应保持白色静区，保证扫码识别所需的留白。
        for coordinate in [(0, 0), (812, 0), (0, 812), (812, 812), (406, 0), (406, 812), (0, 406), (812, 406)] {
            let color = rep.colorAt(x: coordinate.0, y: coordinate.1)
            XCTAssertGreaterThan(luminance(color), 0.9, "二维码边缘 \(coordinate) 应为白色留白")
        }

        // 内部仍保留完整深色二维码模块，且未被覆盖或反色。
        var darkSamples = 0
        var brightSamples = 0
        for y in stride(from: 31, to: 783, by: 4) {
            for x in stride(from: 31, to: 783, by: 4) {
                let value = luminance(rep.colorAt(x: x, y: y))
                if value < 0.25 { darkSamples += 1 }
                if value > 0.9 { brightSamples += 1 }
            }
        }
        XCTAssertGreaterThan(darkSamples, 1000, "二维码深色模块应完整保留")
        XCTAssertGreaterThan(brightSamples, 1000, "二维码白色模块应完整保留")
    }
}

private extension DonationSupportTests {
    func contrastRatio(_ foreground: ThemeColor, over background: ThemeColor) -> Double {
        let foregroundLuminance = relativeLuminance(foreground)
        let backgroundLuminance = relativeLuminance(background)
        let lighter = max(foregroundLuminance, backgroundLuminance)
        let darker = min(foregroundLuminance, backgroundLuminance)
        return (lighter + 0.05) / (darker + 0.05)
    }

    func relativeLuminance(_ color: ThemeColor) -> Double {
        func channel(_ value: Double) -> Double {
            value <= 0.03928
                ? value / 12.92
                : pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(color.red)
            + 0.7152 * channel(color.green)
            + 0.0722 * channel(color.blue)
    }
}
