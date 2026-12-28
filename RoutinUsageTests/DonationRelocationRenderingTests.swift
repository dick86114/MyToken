import AppKit
import SwiftUI
import XCTest
@testable import RoutinUsage

private final class RelocationCredentialStore: CredentialStoring, @unchecked Sendable {
    private let lock = NSLock()
    private var secrets: [UUID: String] = [:]

    func save(_ secret: String, for id: UUID) throws {
        lock.withLock { secrets[id] = secret }
    }

    func read(for id: UUID) throws -> String? {
        lock.withLock { secrets[id] }
    }

    func delete(for id: UUID) throws {
        _ = lock.withLock { secrets.removeValue(forKey: id) }
    }
}

private struct RelocationNotificationSender: NotificationSending {
    func requestAuthorization() async throws -> Bool { false }
    func send(_ alert: UsageAlert) async throws {}
}

private struct RelocationPixelBounds {
    let minX: Int
    let minY: Int
    let maxX: Int
    let maxY: Int
    let count: Int

    var width: Int { maxX - minX + 1 }
    var height: Int { maxY - minY + 1 }
}

final class DonationRelocationRenderingTests: XCTestCase {
    private let screenshotEnvironmentKey = "MYTOKEN_DONATION_RELOCATION_SCREENSHOT_DIR"
    private let scaleEnvironmentKey = "MYTOKEN_DONATION_RELOCATION_RENDER_SCALE"

    /// 默认 2x；本地可通过环境变量强制 1x 模拟 CI runner，验证阈值与几何断言在两种倍率下稳定。
    private var scale: CGFloat {
        if let raw = ProcessInfo.processInfo.environment[scaleEnvironmentKey],
           let value = Double(raw),
           value > 0 {
            return CGFloat(value)
        }
        return 2
    }

    private var reportDirectory: String? {
        let value = ProcessInfo.processInfo.environment[screenshotEnvironmentKey]
        guard let value, !value.isEmpty else { return nil }
        return value
    }

    @MainActor
    func test更新完成弹窗渲染含深棕打赏入口并位于主按钮左侧() throws {
        let notice = makeNotice()
        let size = UpdateCompletionNoticeView.windowSize(for: notice)
        XCTAssertEqual(size.width, UpdateNoticeStyle.cardWidth + UpdateNoticeStyle.outerInset * 2, accuracy: 0.01)

        for colorScheme in [ColorScheme.light, .dark] {
            let schemeName = colorScheme == .dark ? "dark" : "light"
            let rep = try renderUpdateCompletion(
                notice: notice,
                presentation: .updateCompleted,
                colorScheme: colorScheme,
                size: size
            )
            let pixelScale = CGFloat(rep.pixelsWide) / size.width
            XCTAssertEqual(pixelScale, scale, accuracy: 0.01)
            XCTAssertEqual(rep.pixelsWide, Int((size.width * scale).rounded()))
            XCTAssertEqual(rep.pixelsHigh, Int((size.height * scale).rounded()))

            let box = try XCTUnwrap(
                brownPixelBounds(in: rep),
                "\(schemeName) 更新完成弹窗操作行应渲染出深棕咖啡入口像素"
            )
            let components = actionRowButtonComponents(in: rep, size: size, pixelScale: pixelScale)
            XCTAssertEqual(
                components.count,
                3,
                "\(schemeName) 操作行应有 [查看完整更新内容][赞赏支持][知道了] 三个独立按钮"
            )
            guard components.count == 3 else { continue }
            let fullNotes = components[0]
            let coffee = components[1]
            let primary = components[2]

            let contentRight = size.width - UpdateNoticeStyle.outerInset - UpdateNoticeStyle.contentHorizontalInset
            let fullNotesMinXPt = CGFloat(fullNotes.minX) / pixelScale
            let fullNotesMaxXPt = CGFloat(fullNotes.maxX) / pixelScale
            let coffeeMinXPt = CGFloat(coffee.minX) / pixelScale
            let coffeeMaxXPt = CGFloat(coffee.maxX) / pixelScale
            let primaryMinXPt = CGFloat(primary.minX) / pixelScale
            let primaryMaxXPt = CGFloat(primary.maxX) / pixelScale
            let coffeeWidthPt = CGFloat(coffee.width) / pixelScale
            let primaryWidthPt = CGFloat(primary.width) / pixelScale
            let notesWidthPt = CGFloat(fullNotes.width) / pixelScale
            let brownMinXPt = CGFloat(box.minX) / pixelScale
            let brownMaxXPt = CGFloat(box.maxX) / pixelScale
            let centerX = CGFloat(box.minX + box.maxX) / 2 / pixelScale
            let centerY = CGFloat(box.minY + box.maxY) / 2 / pixelScale
            let coffeeCenterX = (coffeeMinXPt + coffeeMaxXPt) / 2
            let gapNotesToCoffee = coffeeMinXPt - fullNotesMaxXPt
            let gapCoffeeToPrimary = primaryMinXPt - coffeeMaxXPt

            // 三个按钮按视觉顺序从左到右排列且彼此留有空隙；1x 抗锯齿/CI 控件外扩下仍保留独立间隔（≥2pt）。
            XCTAssertLessThan(fullNotesMaxXPt, coffeeMinXPt, "\(schemeName) 查看完整更新内容应在打赏入口左侧")
            XCTAssertLessThan(coffeeMaxXPt, primaryMinXPt, "\(schemeName) 打赏入口应在主按钮左侧")
            XCTAssertGreaterThanOrEqual(gapNotesToCoffee, 2, "\(schemeName) 查看完整更新内容与入口应保留独立间隔（≥2pt）")
            XCTAssertGreaterThanOrEqual(gapCoffeeToPrimary, 2, "\(schemeName) 入口与主按钮应保留独立间隔（≥2pt）")
            XCTAssertGreaterThanOrEqual(notesWidthPt, 60, "\(schemeName) 查看完整更新内容按钮宽度应正常")
            XCTAssertGreaterThanOrEqual(coffeeWidthPt, 18, "\(schemeName) 打赏入口按钮宽度应正常")
            XCTAssertLessThanOrEqual(coffeeWidthPt, 34, "\(schemeName) 打赏入口按钮宽度应符合 28pt 布局")
            XCTAssertGreaterThanOrEqual(primaryWidthPt, 30, "\(schemeName) 主按钮宽度应正常")
            XCTAssertGreaterThanOrEqual(primaryMaxXPt, contentRight - 6, "\(schemeName) 主按钮应贴内容右缘")
            XCTAssertLessThanOrEqual(primaryMaxXPt, contentRight + 8, "\(schemeName) 主按钮不应大幅超出内容右缘")

            // 深棕图标像素应落在打赏入口按钮矩形内，中心位于主按钮左缘左侧至少 6pt。
            XCTAssertLessThanOrEqual(
                centerX,
                primaryMinXPt - 6,
                "\(schemeName) 入口中心应位于主按钮左缘左侧至少 6pt"
            )
            XCTAssertLessThanOrEqual(
                brownMaxXPt,
                primaryMinXPt - 2,
                "\(schemeName) 深棕入口像素不应进入主按钮矩形"
            )
            XCTAssertGreaterThanOrEqual(
                brownMinXPt,
                coffeeMinXPt - 1.5,
                "\(schemeName) 深棕入口像素应位于入口按钮矩形内"
            )
            XCTAssertLessThanOrEqual(
                brownMaxXPt,
                coffeeMaxXPt + 1.5,
                "\(schemeName) 深棕入口像素应位于入口按钮矩形内"
            )
            XCTAssertLessThanOrEqual(
                abs(centerX - coffeeCenterX),
                3,
                "\(schemeName) 深棕图标应与入口按钮水平居中"
            )
            XCTAssertGreaterThan(centerY, size.height * 0.72, "\(schemeName) 打赏入口应与底部操作行垂直居中对齐")
            XCTAssertGreaterThanOrEqual(
                Double(box.count) / Double(pixelScale * pixelScale),
                40,
                "\(schemeName) 深棕咖啡图标应有足够可见像素"
            )

            let token = colorScheme == .dark
                ? DonationAppearance.updateNoticeIconDark
                : DonationAppearance.updateNoticeIconLight
            let background = colorScheme == .dark
                ? DonationAppearance.updateNoticeBackgroundDark
                : DonationAppearance.updateNoticeBackgroundLight
            let contrast = WCAGContrast.ratio(token, over: background)
            XCTAssertGreaterThanOrEqual(contrast, 3, "\(schemeName) 深棕图标对比度应 ≥ 3:1")

            print(
                "DONATION_RELOCATION_METRIC updateNotice scheme=\(schemeName)"
                    + " scale=\(scale)"
                    + " pixels=\(rep.pixelsWide)x\(rep.pixelsHigh)"
                    + " brownPixels=\(box.count)"
                    + " brownBoxPt=[\(String(format: "%.1f", brownMinXPt)),\(String(format: "%.1f", CGFloat(box.minY) / pixelScale))]-[\(String(format: "%.1f", brownMaxXPt)),\(String(format: "%.1f", CGFloat(box.maxY) / pixelScale))]"
                    + " centerPt=(\(String(format: "%.1f", centerX)),\(String(format: "%.1f", centerY)))"
                    + " buttonsPt=[\(String(format: "%.1f", fullNotesMinXPt))..\(String(format: "%.1f", fullNotesMaxXPt)),"
                    + "\(String(format: "%.1f", coffeeMinXPt))..\(String(format: "%.1f", coffeeMaxXPt)),"
                    + "\(String(format: "%.1f", primaryMinXPt))..\(String(format: "%.1f", primaryMaxXPt))]"
                    + " gapsPt=(\(String(format: "%.1f", gapNotesToCoffee)),\(String(format: "%.1f", gapCoffeeToPrimary)))"
                    + " contentRightPt=\(String(format: "%.1f", contentRight))"
                    + " contrast=\(String(format: "%.2f", contrast))"
            )

            try writeScreenshot(
                rep: rep,
                fileName: colorScheme == .dark
                    ? "update-completion-dark.png"
                    : "update-completion-light.png"
            )
        }
    }

    @MainActor
    func test当前版本详情渲染不显示打赏入口且主按钮保持右对齐() throws {
        let notice = makeNotice()
        let size = UpdateCompletionNoticeView.windowSize(for: notice)
        let contentRight = size.width - UpdateNoticeStyle.outerInset - UpdateNoticeStyle.contentHorizontalInset

        for colorScheme in [ColorScheme.light, .dark] {
            let schemeName = colorScheme == .dark ? "dark" : "light"
            let rep = try renderUpdateCompletion(
                notice: notice,
                presentation: .currentVersion,
                colorScheme: colorScheme,
                size: size
            )
            let pixelScale = CGFloat(rep.pixelsWide) / size.width
            XCTAssertEqual(pixelScale, scale, accuracy: 0.01)
            XCTAssertEqual(rep.pixelsWide, Int((size.width * scale).rounded()))
            XCTAssertEqual(rep.pixelsHigh, Int((size.height * scale).rounded()))

            // 当前版本详情不渲染打赏入口：操作行无深棕像素。
            XCTAssertNil(
                brownPixelBounds(in: rep),
                "\(schemeName) 当前版本详情操作行不应出现深棕打赏入口像素"
            )

            // 先以更新完成弹窗为基准取得 [查看完整更新内容][赞赏支持][知道了] 三个按钮矩形。
            let updateCompletedRep = try renderUpdateCompletion(
                notice: notice,
                presentation: .updateCompleted,
                colorScheme: colorScheme,
                size: size
            )
            let updateComponents = actionRowButtonComponents(
                in: updateCompletedRep,
                size: size,
                pixelScale: pixelScale
            )
            XCTAssertEqual(updateComponents.count, 3, "\(schemeName) 更新完成弹窗应有三个按钮作为基准")
            guard updateComponents.count == 3 else { continue }
            let updateNotes = updateComponents[0]
            let updatePrimary = updateComponents[2]
            let updatePrimaryMinXPt = CGFloat(updatePrimary.minX) / pixelScale
            let updatePrimaryMaxXPt = CGFloat(updatePrimary.maxX) / pixelScale
            let updatePrimaryWidthPt = CGFloat(updatePrimary.width) / pixelScale
            XCTAssertGreaterThanOrEqual(
                updatePrimaryWidthPt,
                30,
                "\(schemeName) 基准主按钮宽度应正常"
            )
            XCTAssertGreaterThanOrEqual(
                updatePrimaryMaxXPt,
                contentRight - 6,
                "\(schemeName) 基准主按钮应贴内容右缘"
            )
            XCTAssertLessThanOrEqual(
                updatePrimaryMaxXPt,
                contentRight + 8,
                "\(schemeName) 基准主按钮不应大幅超出内容右缘"
            )

            // 当前版本详情只有两个按钮：本地/1x 渲染间隙可见时拆成 2 个组件；
            // 若原生控件外扩使两按钮背景差分相连则退化为 1 个合并组件，仍严格要求只有 1–2 个。
            let components = actionRowButtonComponents(in: rep, size: size, pixelScale: pixelScale)
            XCTAssertTrue(
                (1...2).contains(components.count),
                "\(schemeName) 当前版本详情操作行只应渲染 [查看完整更新内容][知道了] 两个按钮，实际 \(components.count) 个"
            )
            guard let leftmost = components.first, let rightmost = components.last else { continue }

            // 移除咖啡入口后「查看完整更新内容」应右移 咖啡按钮 28pt + HStack 间距 12pt = 40pt；
            // 若仍保留占位空洞则右移量为 0 或异常。
            let notesShiftPt = (CGFloat(leftmost.minX) - CGFloat(updateNotes.minX)) / pixelScale
            XCTAssertEqual(
                notesShiftPt,
                40,
                accuracy: 2.5,
                "\(schemeName) 查看完整更新内容应右移入口宽度与间距之和（无遗留占位）"
            )
            XCTAssertEqual(
                CGFloat(rightmost.maxX) / pixelScale,
                updatePrimaryMaxXPt,
                accuracy: 3,
                "\(schemeName) 最右按钮应与更新完成弹窗主按钮同右缘"
            )

            let primaryMinXPt: Double
            let primaryMaxXPt: Double
            let gapDescription: String
            if components.count == 2 {
                let notes = components[0]
                let primary = components[1]
                let gap = (CGFloat(primary.minX) - CGFloat(notes.maxX)) / pixelScale
                let gapPixels = primary.minX - notes.maxX - 1
                primaryMinXPt = Double(CGFloat(primary.minX) / pixelScale)
                primaryMaxXPt = Double(CGFloat(primary.maxX) / pixelScale)
                // 独立组件计数（2 个）+ 正间距 + 上限 20pt：正常 12.5pt 间距在 1x/2x 均有空白像素列，
                // 上限可拦截入口移除后遗留占位空洞；半像素抗锯齿由组件边界与 ≥2pt 下限覆盖。
                XCTAssertGreaterThanOrEqual(gap, 2, "\(schemeName) 按钮间距不应小于 2pt")
                XCTAssertLessThanOrEqual(gap, 20, "\(schemeName) 按钮间距不应因移除入口而出现空洞")
                XCTAssertGreaterThanOrEqual(
                    gapPixels,
                    Int(pixelScale.rounded(.down)),
                    "\(schemeName) 按钮之间应保留空白像素列"
                )
                XCTAssertEqual(
                    CGFloat(primary.minX) / pixelScale,
                    CGFloat(updatePrimary.minX) / pixelScale,
                    accuracy: 3,
                    "\(schemeName) 主按钮左缘应与更新完成弹窗一致"
                )
                XCTAssertEqual(
                    CGFloat(primary.maxX) / pixelScale,
                    CGFloat(updatePrimary.maxX) / pixelScale,
                    accuracy: 3,
                    "\(schemeName) 主按钮右缘应与更新完成弹窗一致"
                )
                XCTAssertEqual(
                    CGFloat(primary.minY) / pixelScale,
                    CGFloat(updatePrimary.minY) / pixelScale,
                    accuracy: 3,
                    "\(schemeName) 主按钮顶缘应与更新完成弹窗一致"
                )
                XCTAssertEqual(
                    CGFloat(primary.maxY) / pixelScale,
                    CGFloat(updatePrimary.maxY) / pixelScale,
                    accuracy: 3,
                    "\(schemeName) 主按钮底缘应与更新完成弹窗一致"
                )
                gapDescription = String(format: "%.1f", gap) + "/px" + String(gapPixels)
            } else {
                primaryMinXPt = updatePrimaryMinXPt
                primaryMaxXPt = updatePrimaryMaxXPt
                gapDescription = "merged"
            }

            // 主按钮矩形内像素应与更新完成弹窗一致（同一渲染环境，仅允许 2% 以内的抗锯齿/底噪差异）。
            let mismatch = pixelMismatchFraction(
                rep,
                updateCompletedRep,
                rect: updatePrimary
            )
            XCTAssertLessThanOrEqual(
                mismatch,
                0.02,
                "\(schemeName) 当前版本详情主按钮区域应与更新完成弹窗一致（实际差异比例 \(mismatch)）"
            )

            print(
                "DONATION_RELOCATION_METRIC currentVersion scheme=\(schemeName)"
                    + " scale=\(scale)"
                    + " pixels=\(rep.pixelsWide)x\(rep.pixelsHigh)"
                    + " brownPixels=0"
                    + " components=\(components.count)"
                    + " notesShiftPt=\(String(format: "%.1f", notesShiftPt))"
                    + " actionGapPt=\(gapDescription)"
                    + " primaryBoxPt=[\(String(format: "%.1f", primaryMinXPt)),\(String(format: "%.1f", CGFloat(updatePrimary.minY) / pixelScale))]-[\(String(format: "%.1f", primaryMaxXPt)),\(String(format: "%.1f", CGFloat(updatePrimary.maxY) / pixelScale))]"
                    + " primaryRegionMismatch=\(String(format: "%.4f", mismatch))"
                    + " contentRightPt=\(String(format: "%.1f", contentRight))"
            )

            try writeScreenshot(
                rep: rep,
                fileName: colorScheme == .dark
                    ? "current-version-dark.png"
                    : "current-version-light.png"
            )
        }
    }

    @MainActor
    func test支持页渲染含黑圆白心图标二维码点星卡片与页脚() throws {
        let pageSize = NSSize(width: 900, height: 800)
        XCTAssertNotNil(
            NSImage(named: DonationAppearance.qrAssetName),
            "DonationQRCode 资源应可从应用包加载"
        )

        for colorScheme in [ColorScheme.light, .dark] {
            let schemeName = colorScheme == .dark ? "dark" : "light"
            let palette = SupportPageDesign.palette(dark: colorScheme == .dark)
            let rep = try snapshot(SupportView(), size: pageSize, colorScheme: colorScheme)
            let pixelScale = CGFloat(rep.pixelsWide) / pageSize.width
            XCTAssertGreaterThanOrEqual(pixelScale, 1)
            let areaScale = Double(pixelScale * pixelScale)
            let width = rep.pixelsWide
            let height = rep.pixelsHigh
            let pageCenterX = Double(pageSize.width / 2)

            func colorAt(_ x: Int, _ y: Int) -> NSColor? {
                guard let color = rep.colorAt(x: x, y: y)?.usingColorSpace(.sRGB),
                      color.alphaComponent > 0.5
                else { return nil }
                return color
            }
            func luminance(_ color: NSColor) -> Double {
                Self.relativeLuminance(
                    red: Double(color.redComponent),
                    green: Double(color.greenComponent),
                    blue: Double(color.blueComponent)
                )
            }

            // 顶部 104pt 标志：只在圆内采样，深色外观不再被深色页面背景污染爱心计数。
            let badgeCenterX = pageCenterX
            let badgeCenterY = Double(
                SettingsDesign.pageTopPadding + SupportPageDesign.badgeSize / 2
            )
            let badgeRadius = Double(SupportPageDesign.badgeSize / 2 - 2)
            let badgeFillLuminance = WCAGContrast.relativeLuminance(palette.badgeFill)
            let badgeHeartLuminance = WCAGContrast.relativeLuminance(palette.badgeHeart)
            let badgeFillIsLighter = badgeFillLuminance > badgeHeartLuminance
            let badgeMidLuminance = (badgeFillLuminance + badgeHeartLuminance) / 2
            var badgeFillPixels = 0
            var badgeHeartPixels = 0
            let badgeStartY = Int(((badgeCenterY - badgeRadius) * Double(pixelScale)).rounded(.down))
            let badgeEndY = Int(((badgeCenterY + badgeRadius) * Double(pixelScale)).rounded(.up))
            let badgeStartX = Int(((badgeCenterX - badgeRadius) * Double(pixelScale)).rounded(.down))
            let badgeEndX = Int(((badgeCenterX + badgeRadius) * Double(pixelScale)).rounded(.up))
            for y in stride(from: badgeStartY, through: badgeEndY, by: 1) {
                let yPt = Double(y) / Double(pixelScale)
                for x in stride(from: badgeStartX, through: badgeEndX, by: 1) {
                    let xPt = Double(x) / Double(pixelScale)
                    guard (xPt - badgeCenterX) * (xPt - badgeCenterX)
                        + (yPt - badgeCenterY) * (yPt - badgeCenterY)
                        <= badgeRadius * badgeRadius,
                        let color = colorAt(x, y)
                    else { continue }
                    let value = luminance(color)
                    if abs(value - badgeHeartLuminance) < 0.06 {
                        badgeHeartPixels += 1
                    } else if (badgeFillIsLighter
                        ? value > badgeMidLuminance
                        : value < badgeMidLuminance) {
                        badgeFillPixels += 1
                    }
                }
            }

            // 二维码：先定位白卡矩形（约 220×220pt），再只在白卡矩形内统计深色模块与白底。
            let qrSearchHalfWidth = Double(
                SupportPageDesign.qrSize / 2 + SupportPageDesign.qrPadding + 40
            )
            let qrSearchTop = 220.0
            let qrSearchBottom = 500.0
            var qrWhiteBounds = PixelBoundsAccumulator()
            let qrXStart = Int(((pageCenterX - qrSearchHalfWidth) * Double(pixelScale)).rounded(.down))
            let qrXEnd = Int(((pageCenterX + qrSearchHalfWidth) * Double(pixelScale)).rounded(.up))
            let qrYStart = Int((qrSearchTop * Double(pixelScale)).rounded(.down))
            let qrYEnd = Int((qrSearchBottom * Double(pixelScale)).rounded(.up))
            for y in stride(from: qrYStart, through: qrYEnd, by: 1) {
                for x in stride(from: qrXStart, through: qrXEnd, by: 1) {
                    guard let color = colorAt(x, y),
                          min(color.redComponent, color.greenComponent, color.blueComponent) >= 0.98
                    else { continue }
                    qrWhiteBounds.add(x: x, y: y)
                }
            }
            let qrCardBox = try XCTUnwrap(
                qrWhiteBounds.result(),
                "\(schemeName) 中间应渲染白底二维码卡片"
            )
            let qrCardWidthPt = Double(qrCardBox.width) / Double(pixelScale)
            let qrCardHeightPt = Double(qrCardBox.height) / Double(pixelScale)
            let qrCardCenterX = Double(qrCardBox.minX + qrCardBox.maxX) / 2 / Double(pixelScale)
            let expectedQRCardSize = Double(
                SupportPageDesign.qrSize + SupportPageDesign.qrPadding * 2
            )
            XCTAssertEqual(qrCardWidthPt, expectedQRCardSize, accuracy: 4, "\(schemeName) 二维码白卡宽度应约 220pt")
            XCTAssertEqual(qrCardHeightPt, expectedQRCardSize, accuracy: 4, "\(schemeName) 二维码白卡高度应约 220pt")
            XCTAssertEqual(qrCardCenterX, pageCenterX, accuracy: 2.5, "\(schemeName) 二维码白卡应水平居中")

            var qrDarkPixels = 0
            var qrBrightPixels = 0
            for y in qrCardBox.minY...qrCardBox.maxY {
                for x in qrCardBox.minX...qrCardBox.maxX {
                    guard let color = colorAt(x, y) else { continue }
                    let value = luminance(color)
                    if value < 0.25 {
                        qrDarkPixels += 1
                    } else if value > 0.95 {
                        qrBrightPixels += 1
                    }
                }
            }

            // 点星卡片：只统计卡片区域内的黄色圆底与金色星形。
            var yellowPixels = 0
            var goldPixels = 0
            let starStartY = Int((520 * Double(pixelScale)).rounded(.down))
            let starEndY = Int((690 * Double(pixelScale)).rounded(.up))
            for y in stride(from: starStartY, through: min(starEndY, height - 1), by: 1) {
                for x in stride(from: 0, to: width, by: 1) {
                    guard let color = colorAt(x, y) else { continue }
                    let red = Double(color.redComponent)
                    let green = Double(color.greenComponent)
                    let blue = Double(color.blueComponent)
                    if red > 0.85, green > 0.68, blue < 0.58 {
                        yellowPixels += 1
                    }
                    if red > 0.45, red < 0.78, green > 0.28, green < 0.58, blue < 0.18 {
                        goldPixels += 1
                    }
                }
            }

            // 页脚：只在页脚行内按亮度区间分别统计文字与黑色/浅色爱心。
            let footerHeartLuminance = WCAGContrast.relativeLuminance(palette.footerHeart)
            let pageBackgroundLuminance = WCAGContrast.relativeLuminance(palette.pageBackground)
            let footerTextLower = min(footerHeartLuminance, pageBackgroundLuminance) + 0.06
            let footerTextUpper = max(footerHeartLuminance, pageBackgroundLuminance) - 0.06
            var footerTextPixels = 0
            var footerHeartPixels = 0
            let footerStartY = Int((688 * Double(pixelScale)).rounded(.down))
            let footerEndY = Int((714 * Double(pixelScale)).rounded(.up))
            let footerHalfWidth = 160.0 * Double(pixelScale)
            let footerXStart = Int((Double(rep.pixelsWide) / 2 - footerHalfWidth).rounded(.down))
            let footerXEnd = Int((Double(rep.pixelsWide) / 2 + footerHalfWidth).rounded(.up))
            for y in stride(from: footerStartY, to: min(footerEndY, height), by: 1) {
                for x in stride(from: max(0, footerXStart), to: min(width, footerXEnd), by: 1) {
                    guard let color = colorAt(x, y) else { continue }
                    let value = luminance(color)
                    if abs(value - footerHeartLuminance) < 0.06 {
                        footerHeartPixels += 1
                    } else if value > footerTextLower, value < footerTextUpper {
                        footerTextPixels += 1
                    }
                }
            }

            // 按实际像素倍率归一化，兼容 1x / 2x 屏幕的 CI runner。
            XCTAssertGreaterThan(Double(badgeFillPixels) / areaScale, 3000, "\(schemeName) 顶部标志圆内应渲染底色")
            XCTAssertGreaterThan(Double(badgeHeartPixels) / areaScale, 600, "\(schemeName) 顶部标志圆内应渲染爱心图标")
            XCTAssertGreaterThan(Double(qrDarkPixels) / areaScale, 3000, "\(schemeName) 二维码白卡内应渲染深色模块")
            XCTAssertGreaterThan(Double(qrBrightPixels) / areaScale, 3000, "\(schemeName) 二维码白卡内应渲染白色静区/卡片")
            XCTAssertGreaterThan(Double(yellowPixels) / areaScale, 800, "\(schemeName) 点星卡片应渲染黄色圆底")
            XCTAssertGreaterThan(Double(goldPixels) / areaScale, 100, "\(schemeName) 点星卡片应渲染金色五角星")
            XCTAssertGreaterThan(Double(footerTextPixels) / areaScale, 250, "\(schemeName) 页脚应渲染文字")
            XCTAssertGreaterThan(Double(footerHeartPixels) / areaScale, 40, "\(schemeName) 页脚应渲染爱心")

            let badgeContrast = WCAGContrast.ratio(palette.badgeHeart, over: palette.badgeFill)
            let footerContrast = WCAGContrast.ratio(palette.footerHeart, over: palette.pageBackground)
            XCTAssertGreaterThanOrEqual(badgeContrast, 4.5)
            XCTAssertGreaterThanOrEqual(footerContrast, 3)
            print(
                "DONATION_RELOCATION_METRIC support scheme=\(schemeName)"
                    + " pixels=\(rep.pixelsWide)x\(rep.pixelsHigh)"
                    + " badgeCircleRadiusPt=\(badgeRadius)"
                    + " badgeFillPixels=\(badgeFillPixels)"
                    + " badgeHeartPixels=\(badgeHeartPixels)"
                    + " badgeFillLuminance=\(String(format: "%.3f", badgeFillLuminance))"
                    + " badgeHeartLuminance=\(String(format: "%.3f", badgeHeartLuminance))"
                    + " qrCardBoxPt=[\(String(format: "%.1f", Double(qrCardBox.minX) / Double(pixelScale))),\(String(format: "%.1f", Double(qrCardBox.minY) / Double(pixelScale)))]-["
                    + "\(String(format: "%.1f", Double(qrCardBox.maxX) / Double(pixelScale))),\(String(format: "%.1f", Double(qrCardBox.maxY) / Double(pixelScale)))]"
                    + " qrCardSizePt=\(String(format: "%.1f", qrCardWidthPt))x\(String(format: "%.1f", qrCardHeightPt))"
                    + " qrDarkPixels=\(qrDarkPixels)"
                    + " qrBrightPixels=\(qrBrightPixels)"
                    + " yellowPixels=\(yellowPixels)"
                    + " goldPixels=\(goldPixels)"
                    + " footerTextPixels=\(footerTextPixels)"
                    + " footerHeartPixels=\(footerHeartPixels)"
                    + " footerHeartLuminance=\(String(format: "%.3f", footerHeartLuminance))"
                    + " footerTextRange=\(String(format: "%.2f", footerTextLower))..\(String(format: "%.2f", footerTextUpper))"
            )

            try writeScreenshot(
                rep: rep,
                fileName: colorScheme == .dark ? "support-dark.png" : "support-light.png"
            )
        }
    }

    @MainActor
    func test菜单栏弹窗工具栏渲染仅保留模式切换与设置() throws {
        guard let directory = reportDirectory, !directory.isEmpty else { return }
        let suiteName = "DonationRelocationRenderingTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let settings = AppSettings(defaults: defaults)
        settings.notificationsEnabled = false
        let credentialStore = RelocationCredentialStore()
        let store = UsageStore(
            keyRepository: KeyRepository(defaults: defaults, localStore: credentialStore),
            localStore: credentialStore,
            apiClient: ScriptedUsageFetcher(responses: [:]),
            cache: InMemoryUsageCache(),
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: RelocationNotificationSender(),
            defaults: defaults,
            refreshMinutes: settings.refreshMinutes,
            notificationsEnabled: false,
            metricCapabilitiesProvider: { _ in [] },
            providerRegistry: nil,
            now: { Date(timeIntervalSince1970: 1_800_000_000) }
        )
        let view = UsagePopoverView(
            store: store,
            settings: settings,
            updateStatus: .idle,
            openSettings: {},
            openAnalyticsSettings: {},
            showVersionDetails: {}
        )
        .environment(\.colorScheme, .light)
        .frame(width: 440, height: 230, alignment: .top)

        let renderer = ImageRenderer(content: view)
        renderer.scale = scale
        renderer.proposedSize = ProposedViewSize(width: 440, height: 230)
        let image = try XCTUnwrap(renderer.cgImage)
        let rep = NSBitmapImageRep(cgImage: image)
        try writeScreenshot(rep: rep, fileName: "popover-toolbar-after.png")
        print(
            "DONATION_RELOCATION_METRIC popoverToolbar pixels=\(rep.pixelsWide)x\(rep.pixelsHigh)"
                + " file=\(URL(fileURLWithPath: directory).appendingPathComponent("popover-toolbar-after.png").path)"
        )
    }

    // MARK: - Rendering helpers

    private func makeNotice() -> UpdateCompletionNotice {
        UpdateCompletionNotice(
            version: "6.7.0",
            previousVersion: "6.6.5",
            notes: """
            ## macOS
            ### 新增
            - 支持页与更新完成弹窗打赏入口
            ### 优化
            - 精简菜单栏弹窗工具栏
            """,
            releaseURL: URL(string: "https://github.com/dick86114/MyToken/releases/tag/v6.7.0")!,
            publishedAt: nil
        )
    }

    @MainActor
    private func renderUpdateCompletion(
        notice: UpdateCompletionNotice,
        presentation: UpdateNoticePresentation,
        colorScheme: ColorScheme,
        size: NSSize
    ) throws -> NSBitmapImageRep {
        let view = UpdateCompletionNoticeView(
            notice: notice,
            presentation: presentation,
            surfaceStyle: .offscreenSnapshot,
            onOpenFullNotes: {},
            onDismiss: {}
        )
        .environment(\.colorScheme, colorScheme)
        .frame(width: size.width, height: size.height)
        .background(
            colorScheme == .dark
                ? CompactPopoverPalette.darkCanvas
                : CompactPopoverPalette.lightCanvas
        )
        let renderer = ImageRenderer(content: view)
        renderer.scale = scale
        renderer.proposedSize = ProposedViewSize(width: size.width, height: size.height)
        let cgImage = try XCTUnwrap(renderer.cgImage)
        return NSBitmapImageRep(cgImage: cgImage)
    }

    private func brownPixelBounds(in rep: NSBitmapImageRep) -> RelocationPixelBounds? {
        let rowStart = Int(Double(rep.pixelsHigh) * 0.68)
        let rowEnd = Int(Double(rep.pixelsHigh) * 0.98)
        var bounds = PixelBoundsAccumulator()
        for y in stride(from: rowStart, to: rowEnd, by: 1) {
            for x in stride(from: 0, to: rep.pixelsWide, by: 1) {
                guard let color = rep.colorAt(x: x, y: y)?.usingColorSpace(.sRGB),
                      color.alphaComponent > 0.5
                else { continue }
                let red = color.redComponent
                let green = color.greenComponent
                let blue = color.blueComponent
                // 图标慢呼吸最低不透明度约 0.55，与浅/深卡片底混合后仍保持明显的红多蓝少暖棕倾向。
                let isBrown = red > green
                    && green > blue
                    && red < 0.85
                    && (red - blue) > 0.05
                    && (green - blue) > 0.01
                if isBrown {
                    bounds.add(x: x, y: y)
                }
            }
        }
        return bounds.result()
    }

    /// 底部操作行按钮矩形：以同一行左侧空白处（x=200pt）的卡片底色为参照做背景差分，
    /// 按列投影并以 1pt 合并抗锯齿内部孔洞，拆分出彼此相隔约 12pt 的独立按钮（不依赖特定按钮/强调色）。
    private func actionRowButtonComponents(
        in rep: NSBitmapImageRep,
        size: NSSize,
        pixelScale: CGFloat
    ) -> [RelocationPixelBounds] {
        let contentLeft = UpdateNoticeStyle.outerInset + UpdateNoticeStyle.contentHorizontalInset
        let contentRight = size.width - contentLeft
        let xStart = max(0, Int((contentLeft * pixelScale).rounded(.down)))
        let xEnd = min(rep.pixelsWide - 1, Int((contentRight * pixelScale).rounded(.up)))
        let yStart = max(0, Int((398 * pixelScale).rounded(.down)))
        let yEnd = min(rep.pixelsHigh - 1, Int((450 * pixelScale).rounded(.up)))
        let referenceX = min(rep.pixelsWide - 1, max(0, Int((200 * pixelScale).rounded())))
        guard xStart <= xEnd, yStart <= yEnd else { return [] }

        func differingYs(at x: Int) -> [Int] {
            var differingYs: [Int] = []
            for y in stride(from: yStart, through: yEnd, by: 1) {
                guard let background = rep.colorAt(x: referenceX, y: y)?.usingColorSpace(.sRGB),
                      let color = rep.colorAt(x: x, y: y)?.usingColorSpace(.sRGB),
                      color.alphaComponent > 0.5
                else { continue }
                let difference = abs(color.redComponent - background.redComponent)
                    + abs(color.greenComponent - background.greenComponent)
                    + abs(color.blueComponent - background.blueComponent)
                if difference > 0.10 {
                    differingYs.append(y)
                }
            }
            return differingYs
        }

        var columns: [(x: Int, ys: [Int])] = []
        let minimumColumnPixels = max(1, Int(pixelScale.rounded(.down)))
        for x in stride(from: xStart, through: xEnd, by: 1) {
            let ys = differingYs(at: x)
            if ys.count >= minimumColumnPixels {
                columns.append((x, ys))
            }
        }
        guard !columns.isEmpty else { return [] }

        let mergeGapPx = max(1, Int(pixelScale.rounded(.down)))
        var runs: [[(x: Int, ys: [Int])]] = []
        var current: [(x: Int, ys: [Int])] = [columns[0]]
        for column in columns.dropFirst() {
            if column.x - (current.last?.x ?? column.x) - 1 <= mergeGapPx {
                current.append(column)
            } else {
                runs.append(current)
                current = [column]
            }
        }
        runs.append(current)

        let minimumWidthPx = Int((8 * pixelScale).rounded(.down))
        let minimumHeightPx = Int((8 * pixelScale).rounded(.down))
        return runs.compactMap { run in
            guard let first = run.first, let last = run.last else { return nil }
            let width = last.x - first.x + 1
            guard width >= minimumWidthPx else { return nil }
            let allYs = run.flatMap(\.ys)
            guard let minY = allYs.min(),
                  let maxY = allYs.max(),
                  maxY - minY + 1 >= minimumHeightPx
            else { return nil }
            return RelocationPixelBounds(
                minX: first.x,
                minY: minY,
                maxX: last.x,
                maxY: maxY,
                count: allYs.count
            )
        }
        .sorted { $0.minX < $1.minX }
    }

    /// 两个同尺寸渲染结果在指定矩形内的像素差异比例（sRGB 通道差之和 > 0.06 视为差异，忽略 ±1–2 的渲染底噪）。
    private func pixelMismatchFraction(
        _ lhs: NSBitmapImageRep,
        _ rhs: NSBitmapImageRep,
        rect: RelocationPixelBounds
    ) -> Double {
        guard lhs.pixelsWide == rhs.pixelsWide, lhs.pixelsHigh == rhs.pixelsHigh else {
            return 1
        }
        let xStart = max(0, rect.minX)
        let xEnd = min(lhs.pixelsWide - 1, rect.maxX)
        let yStart = max(0, rect.minY)
        let yEnd = min(lhs.pixelsHigh - 1, rect.maxY)
        guard xStart <= xEnd, yStart <= yEnd else { return 1 }
        var total = 0
        var mismatches = 0
        for y in stride(from: yStart, through: yEnd, by: 1) {
            for x in stride(from: xStart, through: xEnd, by: 1) {
                total += 1
                guard let left = lhs.colorAt(x: x, y: y)?.usingColorSpace(.sRGB),
                      let right = rhs.colorAt(x: x, y: y)?.usingColorSpace(.sRGB)
                else {
                    mismatches += 1
                    continue
                }
                let difference = abs(left.redComponent - right.redComponent)
                    + abs(left.greenComponent - right.greenComponent)
                    + abs(left.blueComponent - right.blueComponent)
                if difference > 0.06 {
                    mismatches += 1
                }
            }
        }
        return total > 0 ? Double(mismatches) / Double(total) : 0
    }

    /// 离屏快照：AppKit 图层快照能完整栅格化滚动视图与设置页真实布局，适合截取支持页。
    @MainActor
    private func snapshot<Content: View>(
        _ content: Content,
        size: NSSize,
        colorScheme: ColorScheme
    ) throws -> NSBitmapImageRep {
        let root = ZStack {
            colorScheme == .dark
                ? CompactPopoverPalette.darkCanvas
                : CompactPopoverPalette.lightCanvas
            content
                .environment(\.colorScheme, colorScheme)
        }
        .frame(width: size.width, height: size.height)
        let host = NSHostingView(rootView: root)
        host.frame = NSRect(origin: .zero, size: size)
        host.appearance = NSAppearance(named: colorScheme == .dark ? .darkAqua : .aqua)
        host.layoutSubtreeIfNeeded()
        host.displayIfNeeded()
        let pixelWidth = max(1, Int((size.width * scale).rounded()))
        let pixelHeight = max(1, Int((size.height * scale).rounded()))
        let rep = try XCTUnwrap(
            NSBitmapImageRep(
                bitmapDataPlanes: nil,
                pixelsWide: pixelWidth,
                pixelsHigh: pixelHeight,
                bitsPerSample: 8,
                samplesPerPixel: 4,
                hasAlpha: true,
                isPlanar: false,
                colorSpaceName: .deviceRGB,
                bytesPerRow: 0,
                bitsPerPixel: 0
            )
        )
        rep.size = size
        host.cacheDisplay(in: host.bounds, to: rep)
        return rep
    }

    private func writeScreenshot(rep: NSBitmapImageRep, fileName: String) throws {
        guard let directory = reportDirectory, !directory.isEmpty else { return }
        let directoryURL = URL(fileURLWithPath: directory, isDirectory: true)
        try FileManager.default.createDirectory(
            at: directoryURL,
            withIntermediateDirectories: true
        )
        let data = try XCTUnwrap(rep.representation(using: .png, properties: [:]))
        let fileURL = directoryURL.appendingPathComponent(fileName)
        try data.write(to: fileURL, options: .atomic)
        print(
            "DONATION_RELOCATION_SCREENSHOT file=\(fileURL.path)"
                + " pixels=\(rep.pixelsWide)x\(rep.pixelsHigh)"
                + " bytes=\(data.count)"
        )
    }

    private static func linear(_ channel: Double) -> Double {
        channel <= 0.03928
            ? channel / 12.92
            : pow((channel + 0.055) / 1.055, 2.4)
    }

    private static func relativeLuminance(red: Double, green: Double, blue: Double) -> Double {
        0.2126 * linear(red) + 0.7152 * linear(green) + 0.0722 * linear(blue)
    }
}

private struct PixelBoundsAccumulator {
    private var minX = Int.max
    private var minY = Int.max
    private var maxX = -1
    private var maxY = -1
    private var count = 0

    mutating func add(x: Int, y: Int) {
        minX = min(minX, x)
        minY = min(minY, y)
        maxX = max(maxX, x)
        maxY = max(maxY, y)
        count += 1
    }

    func result() -> RelocationPixelBounds? {
        guard count > 0, maxX >= minX, maxY >= minY else { return nil }
        return RelocationPixelBounds(
            minX: minX,
            minY: minY,
            maxX: maxX,
            maxY: maxY,
            count: count
        )
    }
}
