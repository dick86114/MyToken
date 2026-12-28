import AppKit
import SwiftUI
import XCTest
@testable import RoutinUsage

private struct DonationPixelBox {
    let minX: Int
    let minY: Int
    let maxX: Int
    let maxY: Int
}

private struct DonationSteamPixelMetrics {
    let steamCorePixels: Int
    let steamAlphaSum: Double
    let steamCentroidY: Double
    let coreBoundingBox: DonationPixelBox?
    let steamAlphaSignature: [UInt8]
}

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
                    WCAGContrast.ratio(ink, over: palette.card),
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
        let notice = try TestSourceReader.read([
            "RoutinUsage", "Views", "UpdateCompletionNoticeView.swift"
        ])
        XCTAssertFalse(popover.contains("DonationCoffeeButton(action: openDonationPopup)"))
        XCTAssertFalse(popover.contains("DonationCoffeeButton"))
        XCTAssertTrue(
            notice.contains(
                "DonationCoffeeButton(action: openDonationPopup, style: .updateCompletion)"
            )
        )
        XCTAssertTrue(notice.contains("private func openDonationPopup()"))
        XCTAssertTrue(notice.contains("private func closeDonationPopup()"))
    }

    func test热气周期与相位错开及包络透明度() {
        XCTAssertGreaterThanOrEqual(DonationAppearance.steamPeriod, 2.4)
        XCTAssertLessThanOrEqual(DonationAppearance.steamPeriod, 3.2)
        XCTAssertEqual(DonationSteam.phaseOffsets, [0, 1.0 / 3.0, 2.0 / 3.0])

        let first = DonationSteam.steamWisps(at: 0)
        XCTAssertEqual(first.count, 3)
        for (wisp, expected) in zip(first, DonationSteam.phaseOffsets) {
            XCTAssertEqual(wisp.phase, expected, accuracy: 1e-9)
        }

        let shifted = DonationSteam.steamWisps(at: DonationAppearance.steamPeriod / 3)
        for (index, wisp) in shifted.enumerated() {
            XCTAssertEqual(
                wisp.phase,
                DonationSteam.phaseOffsets[(index + 1) % 3],
                accuracy: 1e-9
            )
        }

        let repeated = DonationSteam.steamWisps(at: DonationAppearance.steamPeriod)
        for (lhs, rhs) in zip(first, repeated) {
            XCTAssertEqual(lhs.phase, rhs.phase, accuracy: 1e-9)
        }

        XCTAssertEqual(DonationSteam.wispStyle(phase: 0).opacity, 0, accuracy: 1e-9)
        XCTAssertEqual(DonationSteam.wispStyle(phase: 1).opacity, 0, accuracy: 1e-9)
        let peak = DonationSteam.wispStyle(phase: 0.5).opacity
        XCTAssertGreaterThan(peak, 0.6)
        XCTAssertGreaterThanOrEqual(peak, 0.8)
        XCTAssertLessThanOrEqual(peak, 0.9)

        var previous = 0.0
        for step in 1...20 {
            let opacity = DonationSteam.wispStyle(phase: Double(step) / 40).opacity
            XCTAssertGreaterThan(opacity, previous)
            previous = opacity
        }
        var falling = peak
        for step in 21...39 {
            let opacity = DonationSteam.wispStyle(phase: Double(step) / 40).opacity
            XCTAssertLessThan(opacity, falling)
            falling = opacity
        }
    }

    func test热气上升位移单调横向摆动有界且不越界() {
        let start = DonationSteam.wispStyle(phase: 0)
        let end = DonationSteam.wispStyle(phase: 1)
        XCTAssertEqual(start.rise, 0, accuracy: 1e-9)
        XCTAssertGreaterThanOrEqual(end.rise, 4)
        XCTAssertLessThanOrEqual(end.rise, 6)
        XCTAssertGreaterThanOrEqual(DonationSteam.swayCycles, 1)
        XCTAssertLessThanOrEqual(DonationSteam.swayCycles, 1.5)
        XCTAssertGreaterThan(end.span, 0)
        XCTAssertLessThan(end.span, start.span)
        XCTAssertLessThan(end.waveAmplitude, start.waveAmplitude)

        var previousRise: CGFloat = -1
        var previousSpan = CGFloat.greatestFiniteMagnitude
        var previousWave = CGFloat.greatestFiniteMagnitude
        for step in 0...50 {
            let style = DonationSteam.wispStyle(phase: Double(step) / 50)
            XCTAssertGreaterThanOrEqual(style.rise, previousRise)
            previousRise = style.rise
            XCTAssertLessThanOrEqual(style.span, previousSpan)
            previousSpan = style.span
            XCTAssertLessThanOrEqual(style.waveAmplitude, previousWave)
            previousWave = style.waveAmplitude
            XCTAssertLessThanOrEqual(abs(style.sway), 1)
            XCTAssertGreaterThanOrEqual(style.opacity, 0)
            XCTAssertLessThanOrEqual(style.opacity, 0.9)
        }

        let safeMinimum: CGFloat = 2
        let safeMaximum: CGFloat = 26
        for step in 0...40 {
            let time = Double(step) / 40 * DonationAppearance.steamPeriod
            let wisps = DonationSteam.steamWisps(at: time) + DonationSteam.staticWisps
            for wisp in wisps {
                XCTAssertGreaterThanOrEqual(wisp.points.count, 4)
                XCTAssertGreaterThan(wisp.start.y, wisp.end.y)
                for point in wisp.points {
                    XCTAssertGreaterThanOrEqual(point.x, safeMinimum)
                    XCTAssertLessThanOrEqual(point.x, safeMaximum)
                    XCTAssertGreaterThanOrEqual(point.y, safeMinimum)
                    XCTAssertLessThanOrEqual(point.y, safeMaximum)
                    XCTAssertLessThanOrEqual(abs(point.x - wisp.baseX), 1.0 + 1e-6)
                }
            }
        }

        let first = DonationSteam.wisp(phase: 0, baseX: 14)
        let last = DonationSteam.wisp(phase: 1, baseX: 14)
        XCTAssertEqual(first.start.y, DonationSteam.mouthY, accuracy: 1e-6)
        XCTAssertEqual(first.start.y - last.start.y, DonationSteam.riseDistance, accuracy: 1e-6)

        let middle = DonationSteam.wisp(phase: 0.5, baseX: 14)
        let middleStyle = DonationSteam.wispStyle(phase: 0.5)
        let waveDeviation = middle.points
            .map { abs($0.x - middle.baseX - middleStyle.sway) }
            .max() ?? 0
        XCTAssertGreaterThan(waveDeviation, 0.1)
        XCTAssertLessThanOrEqual(waveDeviation, 1.0 + 1e-6)
    }

    func test减少动态效果绘制两缕固定相位静态热气() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "DonationSupportView.swift"
        ])
        let wisps = DonationSteam.staticWisps
        XCTAssertEqual(wisps.count, 2)
        XCTAssertEqual(wisps[0].phase, 0.35, accuracy: 1e-9)
        XCTAssertEqual(wisps[1].phase, 0.65, accuracy: 1e-9)
        for wisp in wisps {
            XCTAssertGreaterThanOrEqual(wisp.opacity, 0.55)
            XCTAssertLessThanOrEqual(wisp.opacity, 0.75)
        }
        XCTAssertEqual(wisps[0].opacity, wisps[1].opacity, accuracy: 1e-9)
        XCTAssertNotEqual(wisps[0].baseX, wisps[1].baseX)
        let dynamicGeometry = DonationSteam.wisp(phase: 0.35, baseX: wisps[0].baseX)
        XCTAssertEqual(wisps[0].points, dynamicGeometry.points)

        XCTAssertTrue(source.contains("TimelineView("))
        XCTAssertTrue(source.contains("minimumInterval: 1.0 / 30.0"))
        XCTAssertTrue(source.contains("paused: reduceMotion"))
        XCTAssertTrue(source.contains("reduceMotion ? 1 : breathProgress(at: timeline.date)"))
        XCTAssertTrue(source.contains("DonationSteam.staticWisps"))
        XCTAssertTrue(source.contains("DonationSteam.steamWisps("))
        XCTAssertTrue(source.contains("DonationCoffeeArtwork("))
        XCTAssertTrue(source.contains(".accessibilityHidden(true)"))
        XCTAssertTrue(source.contains(".help(\"请作者喝杯咖啡\")"))
        XCTAssertTrue(source.contains(".accessibilityLabel(\"赞赏支持\")"))
        XCTAssertTrue(source.contains(".accessibilityHint(\"打开微信赞赏二维码\")"))
        XCTAssertTrue(source.contains(".frame(width: 28, height: 28)"))
        XCTAssertTrue(source.contains("accessibilityReduceMotion"))
        XCTAssertFalse(source.contains("Timer"))
        XCTAssertFalse(source.contains("Combine"))
        XCTAssertFalse(source.contains("onReceive"))
    }

    @MainActor
    func test热气图标渲染截图与程序化像素检查() throws {
        struct FrameSpec {
            let name: String
            let time: Double?
            let reduceMotion: Bool
        }
        let specs = [
            FrameSpec(
                name: "phase-015",
                time: 0.15 * DonationAppearance.steamPeriod,
                reduceMotion: false
            ),
            FrameSpec(
                name: "phase-040",
                time: 0.40 * DonationAppearance.steamPeriod,
                reduceMotion: false
            ),
            FrameSpec(
                name: "phase-065",
                time: 0.65 * DonationAppearance.steamPeriod,
                reduceMotion: false
            ),
            FrameSpec(name: "reduce-motion", time: nil, reduceMotion: true)
        ]
        let reportDirectory = ProcessInfo.processInfo
            .environment["MYTOKEN_DONATION_RENDER_DIR"]
        if let reportDirectory {
            try FileManager.default.createDirectory(
                atPath: reportDirectory,
                withIntermediateDirectories: true
            )
        }

        let palette = DonationAppearance.palette(dark: false)
        var signatures: [String: [UInt8]] = [:]
        var reportLines: [String] = []

        for spec in specs {
            for scale in [CGFloat(1), CGFloat(2)] {
                let image = try renderCoffeeIcon(
                    time: spec.time ?? 0,
                    reduceMotion: spec.reduceMotion,
                    palette: palette,
                    scale: scale
                )
                let rep = NSBitmapImageRep(cgImage: image)
                let expectedSide = Int(DonationAppearance.canvasSize * scale)
                XCTAssertEqual(rep.pixelsWide, expectedSide, "\(spec.name)@\(scale)x 宽度")
                XCTAssertEqual(rep.pixelsHigh, expectedSide, "\(spec.name)@\(scale)x 高度")
                XCTAssertEqual(image.width, expectedSide)
                XCTAssertEqual(image.height, expectedSide)

                let metrics = measureSteamPixels(in: rep, scale: scale)
                let label = "\(spec.name)@\(Int(scale))x"
                XCTAssertGreaterThan(metrics.steamCorePixels, 0, "\(label) 应有可见热气像素")
                let box = try XCTUnwrap(metrics.coreBoundingBox, "\(label) 应有核心像素包围盒")
                XCTAssertGreaterThanOrEqual(
                    CGFloat(box.minX) / scale,
                    2 - 0.01,
                    "\(label) 左侧应留 2pt 内边距"
                )
                XCTAssertGreaterThanOrEqual(
                    CGFloat(box.minY) / scale,
                    2 - 0.01,
                    "\(label) 顶部应留 2pt 内边距"
                )
                XCTAssertLessThanOrEqual(
                    CGFloat(box.maxX + 1) / scale,
                    26 + 0.01,
                    "\(label) 右侧应留 2pt 内边距"
                )
                XCTAssertLessThanOrEqual(
                    CGFloat(box.maxY + 1) / scale,
                    26 + 0.01,
                    "\(label) 底部应留 2pt 内边距"
                )
                XCTAssertTrue(
                    hasGoldenSteamPixel(in: rep, scale: scale),
                    "\(label) 热气核心像素应使用金色 token"
                )

                signatures[label] = metrics.steamAlphaSignature
                let bboxText = String(
                    format: "[%.2f,%.2f]-[%.2f,%.2f]",
                    Double(box.minX) / Double(scale),
                    Double(box.minY) / Double(scale),
                    Double(box.maxX + 1) / Double(scale),
                    Double(box.maxY + 1) / Double(scale)
                )
                let line = "\(label).png size=\(rep.pixelsWide)x\(rep.pixelsHigh)"
                    + " steamCorePixels=\(metrics.steamCorePixels)"
                    + " steamAlphaSum=\(String(format: "%.2f", metrics.steamAlphaSum))"
                    + " steamCentroidY=\(String(format: "%.2f", metrics.steamCentroidY))"
                    + " coreBBoxPt=\(bboxText)"
                reportLines.append(line)

                if let reportDirectory {
                    let png = try XCTUnwrap(
                        rep.representation(using: .png, properties: [:])
                    )
                    let fileURL = URL(fileURLWithPath: reportDirectory)
                        .appendingPathComponent("\(label).png")
                    try png.write(to: fileURL)
                }
            }
        }

        for scale in [1, 2] {
            let phase015 = try XCTUnwrap(signatures["phase-015@\(scale)x"])
            let phase040 = try XCTUnwrap(signatures["phase-040@\(scale)x"])
            let phase065 = try XCTUnwrap(signatures["phase-065@\(scale)x"])
            let staticFrame = try XCTUnwrap(signatures["reduce-motion@\(scale)x"])
            XCTAssertNotEqual(phase015, phase040, "\(scale)x 不同相位像素分布应不同")
            XCTAssertNotEqual(phase015, phase065, "\(scale)x 不同相位像素分布应不同")
            XCTAssertNotEqual(phase040, phase065, "\(scale)x 不同相位像素分布应不同")
            XCTAssertNotEqual(staticFrame, phase015, "\(scale)x 静态帧应与动态相位不同")
            XCTAssertNotEqual(staticFrame, phase040)
            XCTAssertNotEqual(staticFrame, phase065)
        }

        if let reportDirectory {
            let reportText = reportLines.joined(separator: "\n") + "\n"
            try reportText.write(
                to: URL(fileURLWithPath: reportDirectory)
                    .appendingPathComponent("metrics.txt"),
                atomically: true,
                encoding: .utf8
            )
        }
        for line in reportLines {
            print("STEAM_RENDER_METRIC \(line)")
        }
    }

    @MainActor
    private func renderCoffeeIcon(
        time: Double,
        reduceMotion: Bool,
        palette: DonationAppearance.Palette,
        scale: CGFloat
    ) throws -> CGImage {
        let wisps = reduceMotion
            ? DonationSteam.staticWisps
            : DonationSteam.steamWisps(at: time)
        let content = DonationCoffeeArtwork(
            palette: palette,
            isHovered: false,
            progress: 1,
            reduceMotion: reduceMotion,
            wisps: wisps
        )
        let renderer = ImageRenderer(content: content)
        renderer.scale = scale
        renderer.proposedSize = ProposedViewSize(
            width: DonationAppearance.canvasSize,
            height: DonationAppearance.canvasSize
        )
        return try XCTUnwrap(renderer.cgImage)
    }

    private func measureSteamPixels(
        in rep: NSBitmapImageRep,
        scale: CGFloat
    ) -> DonationSteamPixelMetrics {
        let width = rep.pixelsWide
        let height = rep.pixelsHigh
        let steamRowLimit = Int((DonationSteam.mouthY * scale).rounded())
        let coreThreshold = 0.5
        var steamCorePixels = 0
        var steamAlphaSum = 0.0
        var weightedY = 0.0
        var alphaWeight = 0.0
        var signature: [UInt8] = []
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1

        for y in 0..<height {
            for x in 0..<width {
                let alpha = Double(
                    rep.colorAt(x: x, y: y)?.usingColorSpace(.sRGB)?.alphaComponent ?? 0
                )
                if y < steamRowLimit {
                    let clamped = min(max(alpha, 0), 1)
                    signature.append(UInt8((clamped * 255).rounded()))
                    if alpha >= 0.1 {
                        steamAlphaSum += alpha
                        weightedY += alpha * Double(y)
                        alphaWeight += alpha
                    }
                    if alpha > coreThreshold {
                        steamCorePixels += 1
                    }
                }
                if alpha > coreThreshold {
                    minX = min(minX, x)
                    minY = min(minY, y)
                    maxX = max(maxX, x)
                    maxY = max(maxY, y)
                }
            }
        }

        let box = maxX >= 0
            ? DonationPixelBox(minX: minX, minY: minY, maxX: maxX, maxY: maxY)
            : nil
        return DonationSteamPixelMetrics(
            steamCorePixels: steamCorePixels,
            steamAlphaSum: steamAlphaSum,
            steamCentroidY: alphaWeight > 0 ? weightedY / alphaWeight : 0,
            coreBoundingBox: box,
            steamAlphaSignature: signature
        )
    }

    private func hasGoldenSteamPixel(
        in rep: NSBitmapImageRep,
        scale: CGFloat
    ) -> Bool {
        let steamRowLimit = Int((DonationSteam.mouthY * scale).rounded())
        for y in 0..<steamRowLimit {
            for x in 0..<rep.pixelsWide {
                guard let color = rep.colorAt(x: x, y: y)?.usingColorSpace(.sRGB),
                      color.alphaComponent > 0.5
                else { continue }
                if color.redComponent > color.greenComponent,
                   color.greenComponent > color.blueComponent {
                    return true
                }
            }
        }
        return false
    }

    func test模式切换与设置按钮顺序不变且工具栏移除打赏入口() throws {
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let toolbarStart = try XCTUnwrap(popover.range(of: "var toolbar: some View"))
        let toolbar = String(popover[toolbarStart.lowerBound...])

        let densityIndex = try XCTUnwrap(
            toolbar.range(of: "UsageCardDensitySegmentedControl(")
        ).lowerBound
        let gearIndex = try XCTUnwrap(
            toolbar.range(of: "GlassIconButton(")
        ).lowerBound

        XCTAssertLessThan(densityIndex, gearIndex)
        XCTAssertTrue(toolbar.contains("keyboardShortcut(\",\")"))
        XCTAssertTrue(toolbar.contains("help: \"设置\""))

        // 菜单栏弹窗工具栏不再包含打赏/咖啡入口，右侧组只保留模式切换与设置齿轮。
        XCTAssertFalse(toolbar.contains("DonationCoffeeButton"))
        XCTAssertFalse(toolbar.contains("DonationPopup"))
        XCTAssertFalse(popover.contains("DonationCoffeeButton"))
        XCTAssertFalse(popover.contains("DonationPopup"))
        XCTAssertFalse(popover.contains("showsDonation"))
        let rightGroupStart = try XCTUnwrap(toolbar.range(of: "HStack(spacing: 6)"))
        let rightGroup = String(toolbar[rightGroupStart.lowerBound...])
        XCTAssertTrue(rightGroup.contains("UsageCardDensitySegmentedControl("))
        XCTAssertTrue(rightGroup.contains("GlassIconButton("))
        XCTAssertFalse(rightGroup.contains("Donation"))
    }

    func test更新完成弹窗默认关闭点击咖啡图标打开赞赏弹窗并可关闭() throws {
        let notice = try TestSourceReader.read([
            "RoutinUsage", "Views", "UpdateCompletionNoticeView.swift"
        ])
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let popup = try TestSourceReader.read([
            "RoutinUsage", "Views", "DonationSupportView.swift"
        ])

        XCTAssertFalse(popover.contains("showsDonation"))
        XCTAssertFalse(popover.contains("DonationPopup"))
        XCTAssertTrue(notice.contains("@State private var showsDonation = false"))
        XCTAssertTrue(notice.contains("if isDonationPopupPresented"))
        XCTAssertTrue(notice.contains("DonationPopup(onClose: closeDonationPopup)"))
        XCTAssertTrue(notice.contains("showsDonation = true"))
        XCTAssertTrue(notice.contains("showsDonation = false"))
        XCTAssertTrue(notice.contains("private func openDonationPopup()"))
        XCTAssertTrue(notice.contains("private func closeDonationPopup()"))
        XCTAssertTrue(
            notice.contains(
                "DonationCoffeeButton(action: openDonationPopup, style: .updateCompletion)"
            )
        )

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
        XCTAssertTrue(source.contains("accessibilityAddTraits(.isModal)"))
        XCTAssertTrue(source.contains("accessibilityLabel(\"关闭赞赏\")"))
        XCTAssertTrue(source.contains("accessibilityLabel(\"关闭赞赏弹窗\")"))
        XCTAssertTrue(source.contains("accessibilityReduceMotion"))
        XCTAssertTrue(source.contains(".animation(reduceMotion ? nil :"))

        // 只展示静态赞赏码：不发起网络请求、不接支付 SDK。
        XCTAssertFalse(source.contains("URLSession"))
        XCTAssertFalse(source.contains("StoreKit"))
        XCTAssertFalse(source.contains("SKPayment"))
        XCTAssertFalse(source.contains("http://"))
        XCTAssertFalse(source.contains("https://"))
        XCTAssertTrue(popover.contains("showsAnalyticsPrompt"))
        XCTAssertTrue(popover.contains(".accessibilityHidden(showsAnalyticsPrompt)"))
        XCTAssertFalse(popover.contains("showsDonation"))
        XCTAssertFalse(popover.contains("DonationCoffeeButton"))
        XCTAssertFalse(popover.contains("DonationPopup"))
        XCTAssertTrue(popover.contains("reduceMotion ? nil : .easeOut(duration: 0.18)"))
    }

    @MainActor
    func test更新完成弹窗打赏入口使用深棕token且对比度达标() throws {
        let light = DonationAppearance.updateNoticePalette(dark: false)
        let dark = DonationAppearance.updateNoticePalette(dark: true)
        let goldenLight = DonationAppearance.palette(dark: false)
        let goldenDark = DonationAppearance.palette(dark: true)

        XCTAssertEqual(light.icon, ThemeColor(0x5D4037))
        XCTAssertEqual(light.icon, DonationAppearance.updateNoticeIconLight)
        XCTAssertEqual(dark.icon, DonationAppearance.updateNoticeIconDark)
        XCTAssertNotEqual(light.icon, dark.icon)
        XCTAssertNotEqual(light.icon, goldenLight.icon)
        XCTAssertNotEqual(dark.icon, goldenDark.icon)
        XCTAssertEqual(light.accent, light.icon)
        XCTAssertEqual(dark.accent, dark.icon)

        for palette in [light, dark] {
            XCTAssertGreaterThan(palette.icon.red, palette.icon.green)
            XCTAssertGreaterThan(palette.icon.green, palette.icon.blue)
            XCTAssertLessThan(palette.icon.red, 0.8, "深棕图标不应回到原金色")
        }

        let lightContrast = WCAGContrast.ratio(
            light.icon,
            over: DonationAppearance.updateNoticeBackgroundLight
        )
        let darkContrast = WCAGContrast.ratio(
            dark.icon,
            over: DonationAppearance.updateNoticeBackgroundDark
        )
        XCTAssertGreaterThanOrEqual(lightContrast, 3, "浅色深棕图标对背景对比度应 ≥ 3:1")
        XCTAssertGreaterThanOrEqual(darkContrast, 3, "深色暖棕图标对背景对比度应 ≥ 3:1")
        print(
            String(
                format: "DONATION_BROWN_METRIC light=#5D4037 contrast=%.2f dark=#B08968 contrast=%.2f",
                lightContrast,
                darkContrast
            )
        )

        for (palette, scheme) in [(light, "light"), (dark, "dark")] {
            let image = try renderCoffeeIcon(
                time: 0.4 * DonationAppearance.steamPeriod,
                reduceMotion: false,
                palette: palette,
                scale: 2
            )
            let rep = NSBitmapImageRep(cgImage: image)
            var brownPixels = 0
            for y in 0..<rep.pixelsHigh {
                for x in 0..<rep.pixelsWide {
                    guard let color = rep.colorAt(x: x, y: y)?.usingColorSpace(.sRGB),
                          color.alphaComponent > 0.5
                    else { continue }
                    if color.redComponent > color.greenComponent,
                       color.greenComponent > color.blueComponent,
                       color.redComponent < 0.8 {
                        brownPixels += 1
                    }
                }
            }
            XCTAssertGreaterThan(brownPixels, 50, "\(scheme) 深棕咖啡图标应渲染出棕色像素")
            print("DONATION_BROWN_RENDER scheme=\(scheme) brownPixels=\(brownPixels)")
        }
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

