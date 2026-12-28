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
    private let scale: CGFloat = 2
    private let screenshotEnvironmentKey = "MYTOKEN_DONATION_RELOCATION_SCREENSHOT_DIR"

    private var reportDirectory: String? {
        let value = ProcessInfo.processInfo.environment[screenshotEnvironmentKey]
        guard let value, !value.isEmpty else { return nil }
        return value
    }

    @MainActor
    func test更新完成弹窗渲染含深棕打赏入口并位于主按钮左侧() throws {
        let notice = UpdateCompletionNotice(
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
        let size = UpdateCompletionNoticeView.windowSize(for: notice)
        XCTAssertEqual(size.width, UpdateNoticeStyle.cardWidth + UpdateNoticeStyle.outerInset * 2, accuracy: 0.01)

        for colorScheme in [ColorScheme.light, .dark] {
            let schemeName = colorScheme == .dark ? "dark" : "light"
            let rep = try renderUpdateCompletion(
                notice: notice,
                colorScheme: colorScheme,
                size: size
            )
            let pixelScale = CGFloat(rep.pixelsWide) / size.width
            XCTAssertEqual(rep.pixelsWide, Int(size.width * scale))
            XCTAssertEqual(rep.pixelsHigh, Int(size.height * scale))

            // 底部操作行里只应有打赏入口呈深棕色；定位其包围盒用于断言位置与可读性。
            let width = rep.pixelsWide
            let height = rep.pixelsHigh
            let rowStart = Int(Double(height) * 0.68)
            let rowEnd = Int(Double(height) * 0.98)
            var bounds = PixelBoundsAccumulator()

            for y in stride(from: rowStart, to: rowEnd, by: 1) {
                for x in stride(from: 0, to: width, by: 1) {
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

            let box = try XCTUnwrap(
                bounds.result(),
                "\(schemeName) 更新完成弹窗操作行应渲染出深棕咖啡入口像素"
            )
            let contentRight = size.width - UpdateNoticeStyle.outerInset - UpdateNoticeStyle.contentHorizontalInset
            let maxXPt = CGFloat(box.maxX) / pixelScale
            let minXPt = CGFloat(box.minX) / pixelScale
            let centerX = CGFloat(box.minX + box.maxX) / 2 / pixelScale
            let centerY = CGFloat(box.minY + box.maxY) / 2 / pixelScale
            XCTAssertGreaterThan(
                Double(box.count) / Double(pixelScale * pixelScale),
                40,
                "\(schemeName) 深棕咖啡图标应有足够可见像素"
            )
            XCTAssertLessThanOrEqual(maxXPt, contentRight - 56, "\(schemeName) 打赏入口应位于右下角主按钮左侧")
            XCTAssertGreaterThan(centerY, size.height * 0.72, "\(schemeName) 打赏入口应与底部操作行垂直居中对齐")
            XCTAssertGreaterThan(centerX, size.width * 0.6, "\(schemeName) 打赏入口应靠近右下角操作行")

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
                    + " pixels=\(rep.pixelsWide)x\(rep.pixelsHigh)"
                    + " brownPixels=\(box.count)"
                    + " brownBoxPt=[\(String(format: "%.1f", minXPt)),\(String(format: "%.1f", CGFloat(box.minY) / pixelScale))]-[\(String(format: "%.1f", maxXPt)),\(String(format: "%.1f", CGFloat(box.maxY) / pixelScale))]"
                    + " centerPt=(\(String(format: "%.1f", centerX)),\(String(format: "%.1f", centerY)))"
                    + " contentRightPt=\(String(format: "%.1f", contentRight))"
                    + " windowPt=\(Int(size.width))x\(Int(size.height))"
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

            let width = rep.pixelsWide
            let height = rep.pixelsHigh
            let centerX = width / 2
            let halfWidth = Int(160 * pixelScale)
            var badgeFillPixels = 0
            var badgeHeartPixels = 0
            var qrDarkPixels = 0
            var qrBrightPixels = 0
            var yellowPixels = 0
            var goldPixels = 0
            var footerInkPixels = 0

            let badgeLuminance = WCAGContrast.relativeLuminance(palette.badgeFill)
            let heartLuminance = WCAGContrast.relativeLuminance(palette.badgeHeart)
            let footerHeartLuminance = WCAGContrast.relativeLuminance(palette.footerHeart)
            let darkInk = colorScheme == .dark

            for y in stride(from: 0, to: height, by: 1) {
                let yPt = Double(y) / Double(pixelScale)
                let scansStarCard = yPt >= 500 && yPt <= 700
                let xStart = scansStarCard ? 0 : max(0, centerX - halfWidth)
                let xEnd = scansStarCard ? width : min(width, centerX + halfWidth)
                for x in stride(from: xStart, to: xEnd, by: 1) {
                    guard let color = rep.colorAt(x: x, y: y)?.usingColorSpace(.sRGB) else { continue }
                    let red = color.redComponent
                    let green = color.greenComponent
                    let blue = color.blueComponent
                    let luminance = 0.2126 * Self.linear(red) + 0.7152 * Self.linear(green) + 0.0722 * Self.linear(blue)

                    if yPt >= 15, yPt <= 140 {
                        if abs(luminance - badgeLuminance) < 0.06 {
                            badgeFillPixels += 1
                        }
                        if abs(luminance - heartLuminance) < 0.06 {
                            badgeHeartPixels += 1
                        }
                    }

                    if yPt >= 240, yPt <= 520 {
                        if luminance < 0.22 {
                            qrDarkPixels += 1
                        }
                        if luminance > 0.85 {
                            qrBrightPixels += 1
                        }
                    }

                    if yPt >= 520, yPt <= 690 {
                        if red > 0.85, green > 0.68, blue < 0.58 {
                            yellowPixels += 1
                        }
                        if red > 0.45, red < 0.78, green > 0.28, green < 0.58, blue < 0.18 {
                            goldPixels += 1
                        }
                    }

                    if yPt >= 640, yPt <= 780 {
                        if darkInk {
                            if luminance > 0.55 {
                                footerInkPixels += 1
                            }
                        } else if luminance < 0.35 {
                            footerInkPixels += 1
                        }
                    }
                }
            }

            // 按实际像素倍率归一化，兼容 1x / 2x 屏幕的 CI runner。
            let areaScale = Double(pixelScale * pixelScale)
            XCTAssertGreaterThan(Double(badgeFillPixels) / areaScale, 1000, "\(schemeName) 顶部应渲染圆形标志底")
            XCTAssertGreaterThan(Double(badgeHeartPixels) / areaScale, 500, "\(schemeName) 顶部应渲染爱心图标")
            XCTAssertGreaterThan(Double(qrDarkPixels) / areaScale, 1500, "\(schemeName) 中间应渲染二维码深色模块")
            XCTAssertGreaterThan(Double(qrBrightPixels) / areaScale, 1500, "\(schemeName) 中间应渲染二维码白色静区/卡片")
            XCTAssertGreaterThan(Double(yellowPixels) / areaScale, 800, "\(schemeName) 点星卡片应渲染黄色圆底")
            XCTAssertGreaterThan(Double(goldPixels) / areaScale, 100, "\(schemeName) 点星卡片应渲染金色五角星")
            XCTAssertGreaterThan(Double(footerInkPixels) / areaScale, 20, "\(schemeName) 页脚应渲染文字与爱心")

            let footerContrast = WCAGContrast.ratio(palette.footerHeart, over: palette.pageBackground)
            XCTAssertGreaterThanOrEqual(footerContrast, 3)
            print(
                "DONATION_RELOCATION_METRIC support scheme=\(schemeName)"
                    + " pixels=\(rep.pixelsWide)x\(rep.pixelsHigh)"
                    + " badgeFillPixels=\(badgeFillPixels)"
                    + " badgeHeartPixels=\(badgeHeartPixels)"
                    + " qrDarkPixels=\(qrDarkPixels)"
                    + " qrBrightPixels=\(qrBrightPixels)"
                    + " yellowPixels=\(yellowPixels)"
                    + " goldPixels=\(goldPixels)"
                    + " footerInkPixels=\(footerInkPixels)"
                    + " footerHeartLuminance=\(String(format: "%.2f", footerHeartLuminance))"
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

    @MainActor
    private func renderUpdateCompletion(
        notice: UpdateCompletionNotice,
        colorScheme: ColorScheme,
        size: NSSize
    ) throws -> NSBitmapImageRep {
        let view = UpdateCompletionNoticeView(
            notice: notice,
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
        let rep = try XCTUnwrap(host.bitmapImageRepForCachingDisplay(in: host.bounds))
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
