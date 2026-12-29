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
            ("亮-qq", .opencode, openCodeMetrics(), 3),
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
    func test极简单列进度列实际渲染铺满可用宽度() throws {
        let state = makeState(
            name: "Command Code",
            providerID: .commandCode,
            metrics: commandCodeMonthlyMetrics()
        )
        for colorScheme in [ColorScheme.light, .dark] {
            let image = try renderCard(state: state, colorScheme: colorScheme)
            let runs = try barRuns(in: image, expectedColumns: 1)
            XCTAssertEqual(runs.count, 1, "单列月卡应只有一条进度条")
            let expectedRight = (
                renderedCardWidth - MinimalUsageCardMetrics.cardHorizontalPadding
            ) * scale
            let lastRight = CGFloat(runs[0].end + 1)
            XCTAssertEqual(
                lastRight,
                expectedRight,
                accuracy: 4,
                "单列进度条右缘应保持 12pt 安全边距"
            )
            let widthPt = CGFloat(runs[0].end - runs[0].start + 1) / scale
            XCTAssertGreaterThan(widthPt, MinimalUsageCardMetrics.columnWidth, "单列进度条应宽于多列固定列宽")
            XCTAssertEqual(
                widthPt,
                264.17,
                accuracy: 6,
                "单列月卡应铺满可用宽度（约 264.17pt）"
            )
            print(
                "MINIMAL_P2_METRIC singleColumn scheme=\(colorScheme == .dark ? "dark" : "light") widthPt=\(widthPt) right=\(lastRight)"
            )
        }
    }

    @MainActor
    func test极简P2顶行最坏组合与边界列字体度量不缩字不溢出() {
        let metrics: [(name: String, metric: NormalizedUsageMetric, percent: Double, reset: String)] = [
            (
                "22% 5h 4h07m",
                progressMetric(id: "five-hour", label: "5 小时用量", used: 22, windowEnd: now),
                22, "4h07m"
            ),
            (
                "100% 5h 4h07m",
                progressMetric(id: "five-hour", label: "5 小时用量", used: 100, windowEnd: now),
                100, "4h07m"
            ),
            (
                "97% 5h 38m",
                progressMetric(id: "fiveHour", label: "近 5 小时", used: 97, windowEnd: now),
                97, "38m"
            ),
            (
                "83% 周 3d12h",
                progressMetric(id: "weekly", label: "每周用量", used: 83, windowEnd: now),
                83, "3d12h"
            ),
            (
                "100% 月 5d03h",
                progressMetric(id: "monthly", label: "月", used: 100, windowEnd: now),
                100, "5d03h"
            ),
            (
                "70% 加油 9d",
                progressMetric(id: "bonus-bonus", label: "加油包额度", used: 70, windowEnd: now),
                70, "9d"
            ),
            (
                "100% 加油 4h07m",
                progressMetric(id: "bonus-bonus", label: "加油包额度", used: 100, windowEnd: now),
                100, "4h07m"
            ),
            (
                "34% 30天 11d",
                progressMetric(id: "period-2592000", label: "30 天用量", used: 34, windowEnd: now),
                34, "11d"
            ),
            (
                "100% 30天 11d",
                progressMetric(id: "period-2592000", label: "30 天用量", used: 100, windowEnd: now),
                100, "11d"
            ),
            (
                "34% 30天 4h07m",
                progressMetric(id: "period-2592000", label: "30 天用量", used: 34, windowEnd: now),
                34, "4h07m"
            )
        ]

        for item in metrics {
            let period = MinimalUsageCardPresentation.period(for: item.metric)
            let percentText = UsageFormatter.displayPercentText(item.percent)
            let leadingWidth: CGFloat
            if period.icon == .text {
                leadingWidth = textWidth(
                    period.title,
                    size: MinimalUsageCardMetrics.periodFallbackSize,
                    weight: .semibold,
                    monospacedDigit: true
                )
            } else {
                leadingWidth = MinimalUsageCardMetrics.periodIconSize
            }
            let percentWidth = textWidth(
                percentText,
                size: MinimalUsageCardMetrics.percentSize,
                weight: .semibold,
                monospacedDigit: true
            )
            let resetWidth = textWidth(
                item.reset,
                size: MinimalUsageCardMetrics.resetSize,
                weight: .medium,
                monospacedDigit: true
            )
            let required = leadingWidth
                + MinimalUsageCardMetrics.periodClusterSpacing
                + percentWidth
                + MinimalUsageCardMetrics.periodMinimumGap
                + resetWidth
            let margin = MinimalUsageCardMetrics.columnWidth - required
            print(
                "MINIMAL_P2_METRIC head=\(item.name) leading=\(leadingWidth) percent=\(percentWidth) reset=\(resetWidth) required=\(required) margin=\(margin)"
            )
            XCTAssertLessThanOrEqual(
                required,
                MinimalUsageCardMetrics.columnWidth,
                "\(item.name) 应在 84pt 列内放下（不缩字 / 不溢出）"
            )
            XCTAssertGreaterThanOrEqual(
                margin,
                0.5,
                "\(item.name) 应保留最小可读间隙"
            )
        }
        XCTAssertEqual(MinimalUsageCardMetrics.periodIconSize, 12, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.periodClusterSpacing, 2.5, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.periodIconLineWidth, 1.25, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.percentSize, 9.5, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.resetSize, 9.5, accuracy: 0.01)
        XCTAssertGreaterThanOrEqual(
            MinimalUsageCardMetrics.columnTopHeight,
            MinimalUsageCardMetrics.periodIconSize
        )
    }

    @MainActor
    func test极简P2边界卡与周期图标实际渲染() throws {
        let worstGLM = makeState(
            name: "GLM-团队令牌",
            providerID: .glm,
            metrics: glmMetrics()
        )
        let stepfun = makeState(
            name: "StepFun-套餐",
            providerID: .stepfun,
            metrics: stepfunMetrics(),
            metadata: ["usageKind": "plan"]
        )
        let worstColumns = MinimalUsageCardPresentation.content(
            providerID: .glm,
            metadata: [:],
            metrics: glmMetrics(),
            now: now
        )
        guard case let .windows(glmColumns) = worstColumns else {
            return XCTFail("GLM 应渲染为窗口列")
        }
        XCTAssertEqual(glmColumns[0].resetText, "4h07m")
        XCTAssertEqual(glmColumns[0].percentText, "22%")
        XCTAssertEqual(glmColumns[0].period.icon, .clock)
        XCTAssertEqual(glmColumns[1].period.icon, .weekCalendar)

        let stepColumns = MinimalUsageCardPresentation.content(
            providerID: .stepfun,
            metadata: ["usageKind": "plan"],
            metrics: stepfunMetrics(),
            now: now
        )
        guard case let .windows(bonusColumns) = stepColumns else {
            return XCTFail("StepFun 应渲染为窗口列")
        }
        XCTAssertEqual(bonusColumns[1].period.icon, .flame)
        XCTAssertEqual(bonusColumns[1].period.title, "加油")
        XCTAssertEqual(bonusColumns[1].resetText, "9d")

        let customMetric = progressMetric(
            id: "period-2592000",
            label: "30 天用量",
            used: 34,
            windowEnd: now.addingTimeInterval(11 * 86400)
        )
        let customPeriod = MinimalUsageCardPresentation.period(for: customMetric)
        XCTAssertEqual(customPeriod.icon, .text)
        XCTAssertEqual(customPeriod.title, "30天")
        XCTAssertEqual(customPeriod.helpText, "30 天")
        let customColumn = MinimalUsageCardPresentation.Column(
            id: customMetric.id,
            period: customPeriod,
            presentation: .progress,
            metric: customMetric,
            percentText: "34%",
            valueText: nil,
            resetText: "11d"
        )

        for colorScheme in [ColorScheme.light, .dark] {
            // 边界组合：最坏 22% 5h 4h07m（真实卡）、加油火焰（真实卡）、自定义 30 天短字回退列。
            let worstCard = try renderCard(state: worstGLM, colorScheme: colorScheme)
            XCTAssertEqual(worstCard.pixelsWide, Int(renderedCardWidth * scale))
            XCTAssertEqual(worstCard.pixelsHigh, Int(MinimalUsageCardMetrics.cardHeight * scale))
            let bonusCard = try renderCard(state: stepfun, colorScheme: colorScheme)
            XCTAssertEqual(bonusCard.pixelsWide, Int(renderedCardWidth * scale))
            let customColumnImage = try renderColumn(
                customColumn,
                expandsHorizontally: false,
                colorScheme: colorScheme
            )
            XCTAssertGreaterThan(
                nonBackgroundPixelCount(in: customColumnImage),
                20,
                "自定义 30 天短字回退列应有可见内容"
            )
            for iconColumn in columnsForAllPeriodIcons() {
                let image = try renderColumn(
                    iconColumn,
                    expandsHorizontally: false,
                    colorScheme: colorScheme
                )
                XCTAssertGreaterThan(
                    nonBackgroundPixelCount(in: image),
                    20,
                    "\(iconColumn.period.title) 周期图标与读数应可渲染"
                )
            }
        }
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
            makeState(name: "亮-qq", providerID: .opencode, metrics: openCodeMetrics()),
            makeState(name: "Routin", providerID: .routin, metrics: routinMetrics()),
            makeState(name: "火山方舟-主力", providerID: .volcengine, metrics: volcengineMetrics()),
            makeState(name: "Command Code", providerID: .commandCode, metrics: commandCodeMonthlyMetrics()),
            makeState(name: "GLM-团队令牌", providerID: .glm, metrics: glmMetrics()),
            makeState(
                name: "StepFun-套餐",
                providerID: .stepfun,
                metrics: stepfunMetrics(),
                metadata: ["usageKind": "plan"]
            ),
            makeState(name: "DeepSeek", providerID: .deepseek, metrics: deepseekMetrics()),
            makeState(name: "OpenDesign", providerID: .opendesign, metrics: openDesignMetrics())
        ]
        let boundaryStates = [
            makeState(name: "GLM-团队令牌", providerID: .glm, metrics: glmMetrics()),
            makeState(
                name: "StepFun-套餐",
                providerID: .stepfun,
                metrics: stepfunMetrics(),
                metadata: ["usageKind": "plan"]
            )
        ]
        let customMetric = progressMetric(
            id: "period-2592000",
            label: "30 天用量",
            used: 34,
            windowEnd: now.addingTimeInterval(11 * 86400)
        )
        let customColumn = MinimalUsageCardPresentation.Column(
            id: customMetric.id,
            period: MinimalUsageCardPresentation.period(for: customMetric),
            presentation: .progress,
            metric: customMetric,
            percentText: "34%",
            valueText: nil,
            resetText: "11d"
        )
        for colorScheme in [ColorScheme.light, .dark] {
            let sheet = renderedSheet(states: states, colorScheme: colorScheme, height: 333)
            let sheetImage = try writeScreenshot(
                content: sheet,
                width: 440,
                height: 333,
                directoryURL: directoryURL,
                fileName: colorScheme == .dark ? "minimal-p2-dark.png" : "minimal-p2-light.png"
            )
            XCTAssertEqual(sheetImage.pixelsWide, 880)
            XCTAssertEqual(sheetImage.pixelsHigh, 666)

            let boundarySheet = renderedBoundarySheet(
                states: boundaryStates,
                customColumn: customColumn,
                colorScheme: colorScheme
            )
            let boundaryImage = try writeScreenshot(
                content: boundarySheet,
                width: 440,
                height: 138,
                directoryURL: directoryURL,
                fileName: colorScheme == .dark
                    ? "minimal-p2-boundary-dark.png"
                    : "minimal-p2-boundary-light.png"
            )
            XCTAssertEqual(boundaryImage.pixelsWide, 880)
            XCTAssertEqual(boundaryImage.pixelsHigh, 276)
            print(
                "MINIMAL_RENDER_SCREENSHOT scheme=\(colorScheme == .dark ? "dark" : "light") dir=\(directoryURL.path)"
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
        colorScheme: ColorScheme,
        height: CGFloat
    ) -> some View {
        let renderDate = now
        return VStack(spacing: 7) {
            ForEach(Array(states.enumerated()), id: \.offset) { item in
                MinimalUsageCardView(state: item.element, now: renderDate)
            }
        }
        .padding(14)
        .frame(width: 440, height: height, alignment: .top)
        .background(
            colorScheme == .dark
                ? CompactPopoverPalette.darkCanvas
                : CompactPopoverPalette.lightCanvas
        )
        .environment(\.colorScheme, colorScheme)
    }

    @MainActor
    private func renderedBoundarySheet(
        states: [KeyUsageState],
        customColumn: MinimalUsageCardPresentation.Column,
        colorScheme: ColorScheme
    ) -> some View {
        let renderDate = now
        let customState = makeState(
            name: "OpenDesign-30天",
            providerID: .opendesign,
            metrics: openDesignMetrics()
        )
        return VStack(spacing: 7) {
            ForEach(Array(states.enumerated()), id: \.offset) { item in
                MinimalUsageCardView(state: item.element, now: renderDate)
            }
            boundaryCustomCard(column: customColumn, state: customState)
        }
        .padding(14)
        .frame(width: 440, height: 138, alignment: .top)
        .background(
            colorScheme == .dark
                ? CompactPopoverPalette.darkCanvas
                : CompactPopoverPalette.lightCanvas
        )
        .environment(\.colorScheme, colorScheme)
    }

    @MainActor
    private func boundaryCustomCard(
        column: MinimalUsageCardPresentation.Column,
        state: KeyUsageState
    ) -> some View {
        HStack(
            alignment: .center,
            spacing: MinimalUsageCardMetrics.headerContentSpacing
        ) {
            HStack(
                alignment: .center,
                spacing: MinimalUsageCardMetrics.headerSpacing
            ) {
                CompactAccountAvatar(
                    providerID: state.configuration.providerID,
                    size: MinimalUsageCardMetrics.avatarSize
                )
                Text(state.configuration.displayName)
                    .font(.system(
                        size: MinimalUsageCardMetrics.nameSize,
                        weight: .semibold
                    ))
                    .lineLimit(1)
                    .minimumScaleFactor(0.78)
                    .truncationMode(.tail)
            }
            MinimalWindowColumn(
                column: column,
                expandsHorizontally: true
            )
        }
        .frame(height: MinimalUsageCardMetrics.cardContentHeight)
        .padding(.horizontal, MinimalUsageCardMetrics.cardHorizontalPadding)
        .padding(.vertical, MinimalUsageCardMetrics.cardVerticalPadding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .modifier(UsageCardChrome(state: state, isExpired: false))
    }

    @MainActor
    private func writeScreenshot<Content: View>(
        content: Content,
        width: CGFloat,
        height: CGFloat,
        directoryURL: URL,
        fileName: String
    ) throws -> NSBitmapImageRep {
        let renderer = ImageRenderer(content: content)
        renderer.scale = scale
        renderer.proposedSize = ProposedViewSize(width: width, height: height)
        let cgImage = try XCTUnwrap(renderer.cgImage)
        let bitmap = NSBitmapImageRep(cgImage: cgImage)
        let data = try XCTUnwrap(bitmap.representation(using: .png, properties: [:]))
        let fileURL = directoryURL.appendingPathComponent(fileName)
        try data.write(to: fileURL, options: .atomic)
        print(
            "MINIMAL_RENDER_SCREENSHOT file=\(fileURL.path) pixels=\(bitmap.pixelsWide)x\(bitmap.pixelsHigh) bytes=\(data.count)"
        )
        return bitmap
    }

    @MainActor
    private func renderColumn(
        _ column: MinimalUsageCardPresentation.Column,
        expandsHorizontally: Bool,
        colorScheme: ColorScheme
    ) throws -> NSBitmapImageRep {
        let width = MinimalUsageCardMetrics.columnWidth
        let height = MinimalUsageCardMetrics.cardContentHeight
        let view = MinimalWindowColumn(
            column: column,
            expandsHorizontally: expandsHorizontally
        )
        .frame(width: width, height: height)
        .background(CompactPopoverPalette.surface(.card, colorScheme))
        .environment(\.colorScheme, colorScheme)
        let renderer = ImageRenderer(content: view)
        renderer.scale = scale
        renderer.proposedSize = ProposedViewSize(width: width, height: height)
        let cgImage = try XCTUnwrap(renderer.cgImage)
        return NSBitmapImageRep(cgImage: cgImage)
    }

    private func nonBackgroundPixelCount(in bitmap: NSBitmapImageRep) -> Int {
        let background = rgb(bitmap, x: 0, y: 0)
        var count = 0
        for y in 0..<bitmap.pixelsHigh {
            for x in 0..<bitmap.pixelsWide {
                if colorDistance(rgb(bitmap, x: x, y: y), background) > 0.04 {
                    count += 1
                }
            }
        }
        return count
    }

    private func textWidth(
        _ text: String,
        size: CGFloat,
        weight: NSFont.Weight,
        monospacedDigit: Bool = false
    ) -> CGFloat {
        let font = monospacedDigit
            ? NSFont.monospacedDigitSystemFont(ofSize: size, weight: weight)
            : NSFont.systemFont(ofSize: size, weight: weight)
        return (text as NSString).size(withAttributes: [.font: font]).width
    }

    private func presentationColumn(
        metric: NormalizedUsageMetric,
        percent: Double,
        resetText: String
    ) -> MinimalUsageCardPresentation.Column {
        MinimalUsageCardPresentation.Column(
            id: metric.id,
            period: MinimalUsageCardPresentation.period(for: metric),
            presentation: .progress,
            metric: metric,
            percentText: UsageFormatter.displayPercentText(percent),
            valueText: nil,
            resetText: resetText
        )
    }

    private func columnsForAllPeriodIcons() -> [MinimalUsageCardPresentation.Column] {
        [
            presentationColumn(
                metric: progressMetric(
                    id: "five-hour",
                    label: "5 小时用量",
                    used: 22,
                    windowEnd: now.addingTimeInterval((4 * 60 + 7) * 60)
                ),
                percent: 22,
                resetText: "4h07m"
            ),
            presentationColumn(
                metric: progressMetric(
                    id: "weekly",
                    label: "每周用量",
                    used: 83,
                    windowEnd: now.addingTimeInterval((3 * 24 + 12) * 3600)
                ),
                percent: 83,
                resetText: "3d12h"
            ),
            presentationColumn(
                metric: progressMetric(
                    id: "monthly",
                    label: "月",
                    used: 28,
                    windowEnd: now.addingTimeInterval(18 * 86400)
                ),
                percent: 28,
                resetText: "18d"
            ),
            presentationColumn(
                metric: progressMetric(
                    id: "bonus-bonus",
                    label: "加油包额度",
                    used: 70,
                    windowEnd: now.addingTimeInterval(9 * 86400)
                ),
                percent: 70,
                resetText: "9d"
            ),
            presentationColumn(
                metric: progressMetric(
                    id: "period-2592000",
                    label: "30 天用量",
                    used: 34,
                    windowEnd: now.addingTimeInterval(11 * 86400)
                ),
                percent: 34,
                resetText: "11d"
            )
        ]
    }

    private func barRuns(
        in bitmap: NSBitmapImageRep,
        expectedColumns: Int
    ) throws -> [(start: Int, end: Int)] {
        let width = bitmap.pixelsWide
        let height = bitmap.pixelsHigh
        let backgroundX = Int((renderedCardWidth - 6) * scale)
        let scanStartX = Int(80 * scale)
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
            guard widths.allSatisfy({ $0 >= 60 && $0 <= 600 }) else { continue }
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
        metrics: [NormalizedUsageMetric],
        metadata: [String: String] = [:]
    ) -> KeyUsageState {
        let configuration = KeyConfiguration(
            id: UUID(),
            name: name,
            keySuffix: "test",
            sortOrder: 0,
            providerID: providerID,
            credentialKind: .apiKey,
            metadata: metadata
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
                used: 22,
                windowEnd: now.addingTimeInterval((4 * 60 + 7) * 60)
            ),
            progressMetric(
                id: "weekly",
                label: "每周用量",
                used: 83,
                windowEnd: now.addingTimeInterval((3 * 24 + 12) * 3600)
            )
        ]
    }

    private func volcengineMetrics() -> [NormalizedUsageMetric] {
        [
            progressMetric(
                id: "fiveHour",
                label: "近 5 小时",
                used: 97,
                windowEnd: now.addingTimeInterval(38 * 60)
            ),
            progressMetric(
                id: "weekly",
                label: "周",
                used: 65,
                windowEnd: now.addingTimeInterval(2 * 86400)
            ),
            progressMetric(
                id: "monthly",
                label: "月",
                used: 28,
                windowEnd: now.addingTimeInterval(18 * 86400)
            )
        ]
    }

    private func openCodeMetrics() -> [NormalizedUsageMetric] {
        [
            progressMetric(
                id: "fiveHour",
                label: "5 小时用量",
                used: 54,
                windowEnd: now.addingTimeInterval((1 * 60 + 47) * 60)
            ),
            progressMetric(
                id: "weekly",
                label: "每周用量",
                used: 78,
                windowEnd: now.addingTimeInterval((5 * 24 + 3) * 3600)
            ),
            progressMetric(
                id: "monthly",
                label: "月",
                used: 91,
                windowEnd: now.addingTimeInterval(12 * 86400)
            )
        ]
    }

    private func routinMetrics() -> [NormalizedUsageMetric] {
        [
            progressMetric(
                id: "fiveHour",
                label: "5 小时用量",
                used: 68,
                windowEnd: now.addingTimeInterval((2 * 60 + 13) * 60)
            ),
            progressMetric(
                id: "weekly",
                label: "每周用量",
                used: 42,
                windowEnd: now.addingTimeInterval((4 * 24 + 2) * 3600)
            )
        ]
    }

    private func commandCodeMonthlyMetrics() -> [NormalizedUsageMetric] {
        [
            progressMetric(
                id: "credit-progress",
                label: "月",
                used: 34,
                windowEnd: now.addingTimeInterval(11 * 86400)
            )
        ]
    }

    private func stepfunMetrics() -> [NormalizedUsageMetric] {
        [
            progressMetric(
                id: "plan-total",
                label: "本月额度",
                used: 57,
                windowEnd: now.addingTimeInterval(25 * 86400)
            ),
            progressMetric(
                id: "bonus-bonus",
                label: "加油包额度",
                used: 70,
                windowEnd: now.addingTimeInterval(9 * 86400)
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
