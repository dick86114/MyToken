import AppKit
import SwiftUI
import XCTest
@testable import RoutinUsage

final class MinimalUsageCardRenderingTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)
    private let renderedCardWidth: CGFloat = 412
    private let scale: CGFloat = 2

    @MainActor
    func test极简窗口列实际渲染右对齐且各列条宽相等() throws {
        let cases: [(name: String, provider: ProviderID, metrics: [NormalizedUsageMetric], expectedColumns: Int)] = [
            ("GLM", .glm, glmMetrics(), 2),
            ("这是一段很长的凭证别名示例文本", .glm, glmMetrics(), 2),
            ("火山方舟", .volcengine, volcengineMetrics(), 3),
            ("OpenDesign", .opendesign, openDesignMetrics(), 2)
        ]

        for colorScheme in [ColorScheme.light, .dark] {
            for testCase in cases {
                let state = makeState(
                    name: testCase.name,
                    providerID: testCase.provider,
                    metrics: testCase.metrics
                )
                let image = try renderCard(state: state, colorScheme: colorScheme)
                let runs = try barRuns(
                    in: image,
                    expectedColumns: testCase.expectedColumns
                )
                let expectedWidth = MinimalUsageCardMetrics.columnWidth * scale
                let expectedGap = MinimalUsageCardMetrics.columnSpacing * scale
                let expectedRight = (
                    renderedCardWidth - MinimalUsageCardMetrics.cardHorizontalPadding
                ) * scale
                let expectedFirstLeft = expectedRight
                    - MinimalUsageCardMetrics.usageAreaWidth(CGFloat(testCase.expectedColumns)) * scale

                XCTAssertEqual(runs.count, testCase.expectedColumns, "\(testCase.name) 列数应与 compactSpec 一致")
                for (index, run) in runs.enumerated() {
                    let width = CGFloat(run.end - run.start + 1)
                    XCTAssertEqual(
                        width,
                        expectedWidth,
                        accuracy: 4,
                        "\(testCase.name) \(colorScheme) 第 \(index) 列进度条应等长"
                    )
                    if index > 0 {
                        let gap = CGFloat(run.start - runs[index - 1].end - 1)
                        XCTAssertEqual(
                            gap,
                            expectedGap,
                            accuracy: 4,
                            "\(testCase.name) \(colorScheme) 列距应一致"
                        )
                    }
                }
                let lastRight = CGFloat(runs.last!.end + 1)
                XCTAssertEqual(
                    lastRight,
                    expectedRight,
                    accuracy: 4,
                    "\(testCase.name) \(colorScheme) 用量区应距卡片右边 12pt"
                )
                let firstLeft = CGFloat(runs.first!.start)
                XCTAssertEqual(
                    firstLeft,
                    expectedFirstLeft,
                    accuracy: 4,
                    "\(testCase.name) \(colorScheme) 用量区应整体贴右"
                )
                print(
                    "MINIMAL_RENDER_METRIC provider=\(testCase.provider.rawValue) scheme=\(colorScheme == .dark ? "dark" : "light") runs=\(runs.map { "\($0.start)..\($0.end)" }.joined(separator: ",")) width=\(expectedWidth) gap=\(expectedGap) right=\(lastRight) expectedRight=\(expectedRight)"
                )
            }
        }
    }

    @MainActor
    func test极简余额型实际渲染同样右对齐() throws {
        let cases: [(name: String, provider: ProviderID, metrics: [NormalizedUsageMetric])] = [
            ("DeepSeek", .deepseek, deepseekMetrics()),
            ("Grsai", .grsai, grsaiMetrics())
        ]
        for testCase in cases {
            let state = makeState(
                name: testCase.name,
                providerID: testCase.provider,
                metrics: testCase.metrics
            )
            let image = try renderCard(state: state, colorScheme: .light)
            let rightmost = try rightmostContentPixel(in: image)
            let expectedRight = (
                renderedCardWidth - MinimalUsageCardMetrics.cardHorizontalPadding
            ) * scale
            XCTAssertEqual(
                rightmost,
                expectedRight,
                accuracy: 14,
                "\(testCase.name) 余额内容应贴右对齐"
            )
            print(
                "MINIMAL_RENDER_METRIC provider=\(testCase.provider.rawValue) scheme=light balanceRight=\(rightmost) expectedRight=\(expectedRight)"
            )
        }
    }

    @MainActor
    func test极简logo视觉尺寸保持18pt而透明热区不小于24pt() throws {
        XCTAssertGreaterThanOrEqual(MinimalUsageCardMetrics.logoHitTargetSize, 24)
        XCTAssertLessThanOrEqual(MinimalUsageCardMetrics.logoHitTargetSize, 28)
        XCTAssertEqual(MinimalUsageCardMetrics.avatarSize, 18, accuracy: 0.01)
        XCTAssertEqual(
            MinimalUsageCardMetrics.logoHitTargetSize
                - MinimalUsageCardMetrics.logoHitExpansion * 2,
            MinimalUsageCardMetrics.avatarSize,
            accuracy: 0.01
        )

        let state = makeState(name: "GLM", providerID: .glm, metrics: glmMetrics())
        let image = try renderCard(state: state, colorScheme: .dark)
        let bounds = try brightPixelBounds(
            in: image,
            xRange: Int(8 * scale)..<Int(33 * scale),
            yRange: Int(4 * scale)..<Int(28 * scale)
        )
        let visualWidthPt = CGFloat(bounds.maxX - bounds.minX + 1) / scale
        let visualHeightPt = CGFloat(bounds.maxY - bounds.minY + 1) / scale
        XCTAssertEqual(visualWidthPt, 18, accuracy: 1.5, "logo 视觉宽度应保持 18pt")
        XCTAssertEqual(visualHeightPt, 18, accuracy: 1.5, "logo 视觉高度应保持 18pt")
        XCTAssertEqual(CGFloat(bounds.minX) / scale, 12, accuracy: 1.5, "logo 左缘应保持 12pt 内边距")
        XCTAssertEqual(
            CGFloat(bounds.minY) / scale,
            7,
            accuracy: 1.5,
            "logo 垂直位置应保持居中"
        )
        print(
            "MINIMAL_RENDER_METRIC logoVisual=(\(bounds.minX)..\(bounds.maxX),\(bounds.minY)..\(bounds.maxY)) visualPt=\(visualWidthPt)x\(visualHeightPt) hitPt=\(MinimalUsageCardMetrics.logoHitTargetSize)"
        )
    }

    @MainActor
    func test极简渲染截图与元数据输出() throws {
        guard let reportDirectory = ProcessInfo.processInfo.environment["MYTOKEN_MINIMAL_SCREENSHOT_DIR"],
              !reportDirectory.isEmpty else {
            return
        }
        let directoryURL = URL(fileURLWithPath: reportDirectory, isDirectory: true)
        try FileManager.default.createDirectory(
            at: directoryURL,
            withIntermediateDirectories: true
        )
        let states = [
            makeState(name: "GLM", providerID: .glm, metrics: glmMetrics()),
            makeState(name: "火山方舟", providerID: .volcengine, metrics: volcengineMetrics()),
            makeState(name: "OpenDesign", providerID: .opendesign, metrics: openDesignMetrics()),
            makeState(name: "DeepSeek", providerID: .deepseek, metrics: deepseekMetrics()),
            makeState(name: "Grsai", providerID: .grsai, metrics: grsaiMetrics())
        ]
        for colorScheme in [ColorScheme.light, .dark] {
            let sheet = renderedSheet(states: states, colorScheme: colorScheme)
            let renderer = ImageRenderer(content: sheet)
            renderer.scale = scale
            renderer.proposedSize = ProposedViewSize(width: 440, height: 216)
            let cgImage = try XCTUnwrap(renderer.cgImage)
            let bitmap = NSBitmapImageRep(cgImage: cgImage)
            let data = try XCTUnwrap(bitmap.representation(using: .png, properties: [:]))
            let fileName = colorScheme == .dark ? "minimal-dark.png" : "minimal-light.png"
            let fileURL = directoryURL.appendingPathComponent(fileName)
            try data.write(to: fileURL, options: .atomic)
            print(
                "MINIMAL_RENDER_SCREENSHOT file=\(fileURL.path) pixels=\(bitmap.pixelsWide)x\(bitmap.pixelsHigh) bytes=\(data.count)"
            )
        }
    }

    // MARK: - Rendering helpers

    @MainActor
    private func renderCard(
        state: KeyUsageState,
        colorScheme: ColorScheme
    ) throws -> NSBitmapImageRep {
        let card = MinimalUsageCardView(state: state, now: now)
            .frame(width: renderedCardWidth, height: MinimalUsageCardMetrics.cardHeight)
            .background(
                colorScheme == .dark
                    ? CompactPopoverPalette.darkCanvas
                    : CompactPopoverPalette.lightCanvas
            )
            .environment(\.colorScheme, colorScheme)
        let renderer = ImageRenderer(content: card)
        renderer.scale = scale
        renderer.proposedSize = ProposedViewSize(
            width: renderedCardWidth,
            height: MinimalUsageCardMetrics.cardHeight
        )
        let cgImage = try XCTUnwrap(renderer.cgImage)
        return NSBitmapImageRep(cgImage: cgImage)
    }

    @MainActor
    private func renderedSheet(
        states: [KeyUsageState],
        colorScheme: ColorScheme
    ) -> some View {
        let renderDate = now
        return VStack(spacing: 7) {
            ForEach(Array(states.enumerated()), id: \.offset) { item in
                MinimalUsageCardView(state: item.element, now: renderDate)
            }
        }
        .padding(14)
        .frame(width: 440, height: 216, alignment: .top)
        .background(
            colorScheme == .dark
                ? CompactPopoverPalette.darkCanvas
                : CompactPopoverPalette.lightCanvas
        )
        .environment(\.colorScheme, colorScheme)
    }

    private func barRuns(
        in bitmap: NSBitmapImageRep,
        expectedColumns: Int
    ) throws -> [(start: Int, end: Int)] {
        let width = bitmap.pixelsWide
        let height = bitmap.pixelsHigh
        let backgroundX = Int((renderedCardWidth - 6) * scale)
        let scanStartX = Int(150 * scale)
        let scanEndX = width - Int(4 * scale)
        var bestRuns: [(start: Int, end: Int)] = []
        var bestTotal = 0

        for y in 0..<height {
            let background = rgb(bitmap, x: backgroundX, y: y)
            var runs: [(start: Int, end: Int)] = []
            var start: Int?
            for x in scanStartX..<scanEndX {
                let on = colorDistance(rgb(bitmap, x: x, y: y), background) > 0.04
                if on, start == nil {
                    start = x
                } else if !on, let runStart = start {
                    if x - runStart >= 30 {
                        runs.append((runStart, x - 1))
                    }
                    start = nil
                }
            }
            if let runStart = start, scanEndX - runStart >= 30 {
                runs.append((runStart, scanEndX - 1))
            }
            guard runs.count == expectedColumns else { continue }
            let widths = runs.map { $0.end - $0.start + 1 }
            guard widths.allSatisfy({ $0 >= 60 && $0 <= 130 }) else { continue }
            let total = widths.reduce(0, +)
            if total > bestTotal {
                bestTotal = total
                bestRuns = runs
            }
        }
        XCTAssertFalse(bestRuns.isEmpty, "应能识别出与列数一致的进度条像素段")
        return bestRuns
    }

    private func rightmostContentPixel(in bitmap: NSBitmapImageRep) throws -> CGFloat {
        let width = bitmap.pixelsWide
        let height = bitmap.pixelsHigh
        let backgroundX = Int((renderedCardWidth - 6) * scale)
        let background = rgb(bitmap, x: backgroundX, y: height / 2)
        let scanStartX = Int(120 * scale)
        let scanEndX = width - Int(4 * scale)
        var rightmost = 0
        // 避开 14pt 圆角外的画布区域，仅扫描卡片中部内容行。
        for y in Int(8 * scale)..<(height - Int(8 * scale)) {
            for x in scanStartX..<scanEndX where colorDistance(rgb(bitmap, x: x, y: y), background) > 0.04 {
                rightmost = max(rightmost, x + 1)
            }
        }
        XCTAssertGreaterThan(rightmost, 0, "应能识别余额内容像素")
        return CGFloat(rightmost)
    }

    private func brightPixelBounds(
        in bitmap: NSBitmapImageRep,
        xRange: Range<Int>,
        yRange: Range<Int>
    ) throws -> (minX: Int, maxX: Int, minY: Int, maxY: Int) {
        var minX = Int.max
        var maxX = -1
        var minY = Int.max
        var maxY = -1
        for y in yRange {
            for x in xRange {
                let color = rgb(bitmap, x: x, y: y)
                let brightness = max(color.0, max(color.1, color.2))
                guard brightness > 0.78 else { continue }
                minX = min(minX, x)
                maxX = max(maxX, x)
                minY = min(minY, y)
                maxY = max(maxY, y)
            }
        }
        XCTAssertGreaterThanOrEqual(maxX, 0, "应能识别 logo 亮色像素")
        return (minX, maxX, minY, maxY)
    }

    private func rgb(_ bitmap: NSBitmapImageRep, x: Int, y: Int) -> (CGFloat, CGFloat, CGFloat) {
        guard let color = bitmap.colorAt(x: x, y: y)?.usingColorSpace(.sRGB) else {
            return (0, 0, 0)
        }
        return (color.redComponent, color.greenComponent, color.blueComponent)
    }

    private func colorDistance(
        _ lhs: (CGFloat, CGFloat, CGFloat),
        _ rhs: (CGFloat, CGFloat, CGFloat)
    ) -> CGFloat {
        max(
            abs(lhs.0 - rhs.0),
            max(abs(lhs.1 - rhs.1), abs(lhs.2 - rhs.2))
        )
    }

    // MARK: - Fixtures

    private func makeState(
        name: String,
        providerID: ProviderID,
        metrics: [NormalizedUsageMetric]
    ) -> KeyUsageState {
        let configuration = KeyConfiguration(
            id: UUID(),
            name: name,
            keySuffix: "test",
            sortOrder: 0,
            providerID: providerID,
            credentialKind: .apiKey
        )
        let snapshot = UsageSnapshot(
            planName: name,
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            providerID: providerID,
            credentialID: configuration.id,
            metrics: metrics
        )
        return KeyUsageState(
            configuration: configuration,
            snapshot: snapshot,
            lastSuccessAt: now,
            isRefreshing: false,
            isStale: false,
            error: nil
        )
    }

    private func progressMetric(
        id: String,
        label: String,
        used: Double,
        windowEnd: Date
    ) -> NormalizedUsageMetric {
        NormalizedUsageMetric(
            id: id,
            label: label,
            used: Decimal(used),
            limit: 100,
            remaining: Decimal(100 - used),
            unit: .request,
            windowEnd: windowEnd,
            presentation: .progress,
            semantic: .usedQuota,
            healthState: .normal
        )
    }

    private func valueMetric(
        id: String,
        label: String,
        value: Decimal,
        currencyCode: String = "CNY"
    ) -> NormalizedUsageMetric {
        NormalizedUsageMetric(
            id: id,
            label: label,
            value: value,
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: currencyCode,
            healthState: .normal
        )
    }

    private func balanceMetric(
        id: String = "balance",
        label: String,
        value: Decimal,
        currencyCode: String
    ) -> NormalizedUsageMetric {
        NormalizedUsageMetric(
            id: id,
            label: label,
            value: value,
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: currencyCode,
            healthState: .normal
        )
    }

    private func glmMetrics() -> [NormalizedUsageMetric] {
        [
            progressMetric(
                id: "five-hour",
                label: "5 小时用量",
                used: 68,
                windowEnd: now.addingTimeInterval((2 * 60 + 13) * 60)
            ),
            progressMetric(
                id: "weekly",
                label: "每周用量",
                used: 12,
                windowEnd: now.addingTimeInterval((4 * 24 + 2) * 3600)
            )
        ]
    }

    private func volcengineMetrics() -> [NormalizedUsageMetric] {
        [
            progressMetric(
                id: "fiveHour",
                label: "近 5 小时",
                used: 45,
                windowEnd: now.addingTimeInterval(3600)
            ),
            progressMetric(
                id: "weekly",
                label: "周",
                used: 60,
                windowEnd: now.addingTimeInterval(2 * 86400)
            ),
            progressMetric(
                id: "monthly",
                label: "月",
                used: 30,
                windowEnd: now.addingTimeInterval(18 * 86400)
            )
        ]
    }

    private func openDesignMetrics() -> [NormalizedUsageMetric] {
        [
            progressMetric(
                id: "five-hour",
                label: "5 小时用量",
                used: 2,
                windowEnd: now.addingTimeInterval((1 * 60 + 58) * 60)
            ),
            progressMetric(
                id: "weekly",
                label: "每周用量",
                used: 7,
                windowEnd: now.addingTimeInterval((6 * 24 + 11) * 3600)
            ),
            balanceMetric(
                label: "可用余额",
                value: Decimal(string: "1.20")!,
                currencyCode: "USD"
            )
        ]
    }

    private func deepseekMetrics() -> [NormalizedUsageMetric] {
        [
            balanceMetric(
                label: "余额",
                value: Decimal(string: "12.40")!,
                currencyCode: "CNY"
            ),
            valueMetric(
                id: "toppedUpBalance",
                label: "充值余额",
                value: 10
            ),
            valueMetric(
                id: "grantedBalance",
                label: "赠金余额",
                value: Decimal(string: "2.40")!
            )
        ]
    }

    private func grsaiMetrics() -> [NormalizedUsageMetric] {
        [
            balanceMetric(
                label: "剩余积分",
                value: 3800,
                currencyCode: "积分"
            ),
            valueMetric(
                id: "key-remaining",
                label: "本 Key 剩余积分",
                value: 1200,
                currencyCode: "积分"
            )
        ]
    }
}
