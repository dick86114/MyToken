import AppKit
import SwiftUI
import XCTest
@testable import RoutinUsage

final class MinimalUsageCardRenderingTests: XCTestCase {
    /// 验收规格硬编码（不引用 `MinimalUsageCardMetrics`，避免实现常量变更时测试自引用仍通过）。
    private enum Spec {
        static let cardWidth: CGFloat = 412
        static let cardCenterX: CGFloat = 206
        static let cardHeight: CGFloat = 32
        static let cardHorizontalPadding: CGFloat = 12
        static let progressGroupLeft: CGFloat = 128
        static let progressGroupRight: CGFloat = 400
        static let progressGroupWidth: CGFloat = 272
        static let progressColumnWidth: CGFloat = 84
        static let oneColumnProgressWidth: CGFloat = 272
        static let twoColumnProgressWidth: CGFloat = 131
        static let valueColumnWidth: CGFloat = 54
        static let columnSpacing: CGFloat = 10
        static let segmentBarHeight: CGFloat = 8
        static let segmentCount = 12

        static func progressWidth(for columnCount: Int) -> CGFloat {
            switch columnCount {
            case 1: return oneColumnProgressWidth
            case 2: return twoColumnProgressWidth
            default: return progressColumnWidth
            }
        }
    }

    private let now = Date(timeIntervalSince1970: 1_800_000_000)
    private let renderedCardWidth: CGFloat = 412
    private let scale: CGFloat = 2

    @MainActor
    func test极简窗口列实际渲染占满三列总宽且右对齐() throws {
        let commandCodeMetrics = [
            progressMetric(
                id: "five-hour",
                label: "5 小时用量",
                used: 25,
                windowEnd: now.addingTimeInterval(2 * 3600)
            ),
            progressMetric(
                id: "weekly",
                label: "每周用量",
                used: 40,
                windowEnd: now.addingTimeInterval(5 * 86400)
            ),
            progressMetric(
                id: "credit-progress",
                label: "月",
                used: 50,
                windowEnd: now.addingTimeInterval(20 * 86400)
            )
        ]
        let cases: [
            (
                name: String,
                provider: ProviderID,
                metrics: [NormalizedUsageMetric],
                metadata: [String: String],
                expectedColumns: Int
            )
        ] = [
            ("亮-qq", .opencode, openCodeMetrics(), [:], 3),
            ("火山方舟", .volcengine, volcengineMetrics(), [:], 3),
            ("Command Code", .commandCode, commandCodeMetrics, [:], 3),
            ("GLM", .glm, glmMetrics(), [:], 2),
            ("StepFun-套餐", .stepfun, stepfunMetrics(), ["usageKind": "plan"], 2),
            ("这是一段很长的凭证别名示例文本", .glm, glmMetrics(), [:], 2),
            ("OpenDesign", .opendesign, openDesignMetrics(), [:], 2)
        ]

        for colorScheme in [ColorScheme.light, .dark] {
            for testCase in cases {
                let state = makeState(
                    name: testCase.name,
                    providerID: testCase.provider,
                    metrics: testCase.metrics,
                    metadata: testCase.metadata
                )
                let image = try renderCard(state: state, colorScheme: colorScheme)
                let runs = try barRuns(
                    in: image,
                    expectedColumns: testCase.expectedColumns
                )
                let expectedWidth = Spec.progressWidth(for: testCase.expectedColumns) * scale
                let expectedGap = Spec.columnSpacing * scale
                let expectedRight = Spec.progressGroupRight * scale
                let expectedFirstLeft = Spec.progressGroupLeft * scale

                XCTAssertEqual(runs.count, testCase.expectedColumns, "\(testCase.name) 列数应与 compactSpec 一致")
                for (index, run) in runs.enumerated() {
                    let width = CGFloat(run.end - run.start + 1)
                    XCTAssertEqual(
                        width,
                        expectedWidth,
                        accuracy: 4,
                        "\(testCase.name) \(colorScheme) 第 \(index) 列进度条应等宽 \(expectedWidth / scale)pt"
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
                let firstRun = try XCTUnwrap(runs.first)
                let lastRun = try XCTUnwrap(runs.last)
                let lastRight = CGFloat(lastRun.end + 1)
                XCTAssertEqual(
                    lastRight,
                    expectedRight,
                    accuracy: 4,
                    "\(testCase.name) \(colorScheme) 用量区应距卡片右边 12pt"
                )
                let firstLeft = CGFloat(firstRun.start)
                XCTAssertEqual(
                    firstLeft,
                    expectedFirstLeft,
                    accuracy: 4,
                    "\(testCase.name) \(colorScheme) 用量区应整体贴右并占满 272pt 三列总宽"
                )
                let topRow = try topRowContentBounds(
                    in: image,
                    scanStartX: Int((Spec.progressGroupLeft - 4) * scale),
                    scanEndX: image.pixelsWide - Int(4 * scale),
                    yRange: Int(7 * scale)..<Int(18 * scale)
                )
                XCTAssertEqual(
                    topRow.minX,
                    expectedFirstLeft,
                    accuracy: 8,
                    "\(testCase.name) \(colorScheme) 首列 P2 顶行左簇应贴三列总宽左缘"
                )
                XCTAssertEqual(
                    topRow.maxX,
                    expectedRight,
                    accuracy: 8,
                    "\(testCase.name) \(colorScheme) 末列顶行重置时间应贴 12pt 安全边距"
                )
                print(
                    "MINIMAL_RENDER_METRIC provider=\(testCase.provider.rawValue) name=\(testCase.name) scheme=\(colorScheme == .dark ? "dark" : "light") columns=\(testCase.expectedColumns) runs=\(runs.map { "\($0.start)..\($0.end)" }.joined(separator: ",")) widthPt=\(expectedWidth / scale) gap=\(expectedGap / scale) group=\(firstLeft / scale)..\(lastRight / scale) topRow=\(topRow.minX / scale)..\(topRow.maxX / scale)"
                )
            }
        }
    }

    @MainActor
    func test极简余额型实际渲染总值与构成居中且不贴右() throws {
        let openDesignBalance = deepseekMetrics().filter { $0.id == "balance" }
        let cases: [
            (
                name: String,
                provider: ProviderID,
                metrics: [NormalizedUsageMetric],
                metadata: [String: String],
                expectedComposition: String?
            )
        ] = [
            ("DeepSeek", .deepseek, deepseekMetrics(), [:], "充值 ¥10.00 / 赠金 ¥2.40"),
            ("Grsai", .grsai, grsaiMetrics(), [:], nil),
            ("OpenDesign", .opendesign, openDesignBalance, [:], nil)
        ]
        for testCase in cases {
            let model = MinimalUsageCardPresentation.content(
                providerID: testCase.provider,
                metadata: testCase.metadata,
                metrics: testCase.metrics,
                now: now
            )
            guard case let .balance(balance) = model else {
                XCTFail("\(testCase.name) 应为余额行")
                continue
            }
            XCTAssertEqual(balance.compositionText, testCase.expectedComposition)
            let state = makeState(
                name: testCase.name,
                providerID: testCase.provider,
                metrics: testCase.metrics,
                metadata: testCase.metadata
            )
            let aliasEndPt = Spec.cardHorizontalPadding
                + MinimalUsageCardMetrics.avatarSize
                + MinimalUsageCardMetrics.headerSpacing
                + textWidth(
                    testCase.name,
                    size: MinimalUsageCardMetrics.nameSize,
                    weight: .semibold
                )
                + 4
            let scanStartX = Int(aliasEndPt * scale)
            let scanEndX = Int((Spec.cardWidth - 4) * scale)
            let yRange = Int(7 * scale)..<Int(25 * scale)
            let expectedCenterX = Spec.cardCenterX * scale
            let expectedRight = Spec.progressGroupRight * scale
            for colorScheme in [ColorScheme.light, .dark] {
                let image = try renderCard(state: state, colorScheme: colorScheme)
                let group = try contentBounds(
                    in: image,
                    xRange: scanStartX..<scanEndX,
                    yRange: yRange
                )
                let centerX = (group.minX + group.maxX) / 2
                XCTAssertEqual(
                    centerX,
                    expectedCenterX,
                    accuracy: 8,
                    "\(testCase.name) \(colorScheme) 余额行整体应在卡片内容区水平居中"
                )
                XCTAssertLessThan(
                    group.maxX,
                    expectedRight - 40 * scale,
                    "\(testCase.name) \(colorScheme) 余额行不应贴右对齐"
                )
                let amount = try greenPixelBounds(
                    in: image,
                    xRange: Int(group.minX)..<Int(group.maxX),
                    yRange: yRange
                )
                XCTAssertGreaterThan(
                    amount.maxX - amount.minX,
                    20 * scale,
                    "\(testCase.name) \(colorScheme) 应实际绘制 14pt 绿色总金额"
                )
                XCTAssertGreaterThanOrEqual(
                    amount.minX,
                    group.minX - 2 * scale,
                    "\(testCase.name) 总值应位于居中组内"
                )
                if testCase.expectedComposition != nil {
                    XCTAssertGreaterThan(
                        group.maxX - amount.maxX,
                        8 * scale,
                        "\(testCase.name) \(colorScheme) 构成应排在总值之后且整体居中"
                    )
                } else {
                    XCTAssertLessThan(
                        abs(group.maxX - amount.maxX),
                        4 * scale,
                        "\(testCase.name) \(colorScheme) 无构成时居中组仅包含总值"
                    )
                }
                print(
                    "MINIMAL_BALANCE_METRIC name=\(testCase.name) scheme=\(colorScheme == .dark ? "dark" : "light") centerPt=\(centerX / scale) expectedCenterPt=\(expectedCenterX / scale) groupPt=\(group.minX / scale)..\(group.maxX / scale) amountPt=\(amount.minX / scale)..\(amount.maxX / scale) rightMarginPt=\((Spec.cardWidth * scale - group.maxX) / scale)"
                )
            }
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
    func test极简单列进度列占满三列总宽272pt并保持P2顶行() throws {
        let stepfunSingle = stepfunMetrics().filter { $0.id == "plan-total" }
        let openDesignSingle = openDesignMetrics().filter { $0.id == "weekly" }
        let cases: [
            (
                name: String,
                provider: ProviderID,
                metrics: [NormalizedUsageMetric],
                metadata: [String: String],
                expectedReset: String?
            )
        ] = [
            (
                "Command Code",
                .commandCode,
                commandCodeMonthlyMetrics(),
                [:],
                "11d"
            ),
            (
                "小米 MiMo",
                .xiaomi,
                xiaomiMetrics(),
                ["usageKind": "plan"],
                nil
            ),
            (
                "StepFun-套餐-单列",
                .stepfun,
                stepfunSingle,
                ["usageKind": "plan"],
                "25d"
            ),
            (
                "OpenDesign-单列",
                .opendesign,
                openDesignSingle,
                [:],
                "6d11h"
            ),
            (
                "这是一段很长的凭证别名示例文本",
                .commandCode,
                commandCodeMonthlyMetrics(),
                [:],
                "11d"
            )
        ]
        let expectedLeft = Spec.progressGroupLeft * scale
        let expectedRight = Spec.progressGroupRight * scale
        for testCase in cases {
            let model = MinimalUsageCardPresentation.content(
                providerID: testCase.provider,
                metadata: testCase.metadata,
                metrics: testCase.metrics,
                now: now
            )
            guard case let .windows(columns) = model else {
                XCTFail("\(testCase.name) 应为窗口列")
                continue
            }
            XCTAssertEqual(columns.count, 1, "\(testCase.name) 应只有一列进度条")
            XCTAssertEqual(columns[0].resetText, testCase.expectedReset)
            let state = makeState(
                name: testCase.name,
                providerID: testCase.provider,
                metrics: testCase.metrics,
                metadata: testCase.metadata
            )
            for colorScheme in [ColorScheme.light, .dark] {
                let image = try renderCard(state: state, colorScheme: colorScheme)
                let runs = try barRuns(in: image, expectedColumns: 1)
                XCTAssertEqual(runs.count, 1, "\(testCase.name) 应只有一条进度条")
                let run = try XCTUnwrap(runs.first)
                let widthPt = CGFloat(run.end - run.start + 1) / scale
                XCTAssertEqual(
                    widthPt,
                    Spec.oneColumnProgressWidth,
                    accuracy: 2,
                    "\(testCase.name) 单列条宽应为 272pt 三列总宽（不回到 84pt / 261pt）"
                )
                let barLeft = CGFloat(run.start)
                let barRight = CGFloat(run.end + 1)
                XCTAssertEqual(
                    barLeft,
                    expectedLeft,
                    accuracy: 4,
                    "\(testCase.name) \(colorScheme) 单列条左缘应贴三列总宽左缘 128pt"
                )
                XCTAssertEqual(
                    barRight,
                    expectedRight,
                    accuracy: 4,
                    "\(testCase.name) \(colorScheme) 单列条右缘应保留 12pt 安全边距"
                )
                let topRow = try topRowContentBounds(
                    in: image,
                    scanStartX: Int((Spec.progressGroupLeft - 4) * scale),
                    scanEndX: image.pixelsWide - Int(4 * scale),
                    yRange: Int(7 * scale)..<Int(18 * scale)
                )
                XCTAssertEqual(
                    topRow.minX,
                    expectedLeft,
                    accuracy: 8,
                    "\(testCase.name) \(colorScheme) 单列 P2 顶行左簇应贴总宽左缘"
                )
                if testCase.expectedReset != nil {
                    XCTAssertEqual(
                        topRow.maxX,
                        expectedRight,
                        accuracy: 8,
                        "\(testCase.name) \(colorScheme) 重置时间应位于顶行右侧并贴 12pt 安全边距"
                    )
                } else {
                    XCTAssertLessThan(
                        topRow.maxX,
                        expectedRight - 30 * scale,
                        "\(testCase.name) \(colorScheme) 无重置时间时顶行以左簇收尾"
                    )
                    XCTAssertGreaterThanOrEqual(
                        topRow.maxX - topRow.minX,
                        20 * scale,
                        "\(testCase.name) \(colorScheme) 无重置时仍应显示周期图标与百分比左簇"
                    )
                }
                print(
                    "MINIMAL_P2_METRIC singleColumn name=\(testCase.name) scheme=\(colorScheme == .dark ? "dark" : "light") barLeftPt=\(barLeft / scale) barRightPt=\(barRight / scale) widthPt=\(widthPt) topRowPt=\(topRow.minX / scale)..\(topRow.maxX / scale) hasReset=\(testCase.expectedReset != nil)"
                )
            }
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
            XCTAssertEqual(worstCard.pixelsHigh, Int(Spec.cardHeight * scale))
            let bonusCard = try renderCard(state: stepfun, colorScheme: colorScheme)
            XCTAssertEqual(bonusCard.pixelsWide, Int(renderedCardWidth * scale))
            let customColumnImage = try renderColumn(
                customColumn,
                colorScheme: colorScheme
            )
            let customStats = iconRegionStats(in: customColumnImage)
            XCTAssertGreaterThanOrEqual(
                customStats.pixelCount,
                80,
                "自定义 30 天短字回退首 12pt 窗应有可见字形像素"
            )
            for iconColumn in columnsForAllPeriodIcons() {
                let image = try renderColumn(
                    iconColumn,
                    colorScheme: colorScheme
                )
                let stats = iconRegionStats(in: image)
                print(
                    "MINIMAL_ICON_METRIC icon=\(iconColumn.period.icon) title=\(iconColumn.period.title) scheme=\(colorScheme == .dark ? "dark" : "light") pixels=\(stats.pixelCount) bboxPt=\(stats.widthPt)x\(stats.heightPt)"
                )
                XCTAssertGreaterThanOrEqual(
                    stats.pixelCount,
                    80,
                    "\(iconColumn.period.title) 图标 / 短字区域应实际绘制像素"
                )
                XCTAssertGreaterThanOrEqual(
                    stats.widthPt,
                    8,
                    "\(iconColumn.period.title) 图标 / 首 12pt 窗宽度"
                )
                XCTAssertGreaterThanOrEqual(
                    stats.heightPt,
                    7,
                    "\(iconColumn.period.title) 图标 / 首 12pt 窗高度"
                )
            }
        }
    }

    @MainActor
    func test极简segment样式进度条实际渲染为12段8pt高() throws {
        let state = makeState(name: "GLM", providerID: .glm, metrics: glmMetrics())
        for colorScheme in [ColorScheme.light, .dark] {
            let image = try renderCard(state: state, colorScheme: colorScheme)
            let runs = try barRuns(in: image, expectedColumns: 2)
            XCTAssertEqual(runs.count, 2)
            for (index, run) in runs.enumerated() {
                let band = try barBandRows(in: image, xStart: run.start, xEnd: run.end)
                let heightPt = CGFloat(band.upperBound - band.lowerBound + 1) / scale
                XCTAssertEqual(
                    heightPt,
                    Spec.segmentBarHeight,
                    accuracy: 0.5,
                    "极简第 \(index + 1) 列分段条高度应为 8pt（segment 样式解析后）"
                )
                let midRow = (band.lowerBound + band.upperBound) / 2
                let segments = try segmentCellRuns(
                    in: image,
                    row: midRow,
                    xStart: run.start,
                    xEnd: run.end
                )
                XCTAssertEqual(
                    segments.count,
                    Spec.segmentCount,
                    "极简第 \(index + 1) 列应渲染 12 段刻度"
                )
                XCTAssertTrue(
                    segments.allSatisfy { $0.count >= Int(2 * scale) },
                    "每段刻度应有可见宽度"
                )
                print(
                    "MINIMAL_SEGMENT_METRIC scheme=\(colorScheme == .dark ? "dark" : "light") col=\(index) barHeightPt=\(heightPt) segments=\(segments.count) widthsPx=\(segments.map { $0.count })"
                )
            }
        }
    }

    @MainActor
    func test极简NewAPI四个数值列保持54pt且右对齐() throws {
        let state = makeState(name: "NewAPI", providerID: .newAPI, metrics: newAPIMetrics())
        let model = MinimalUsageCardPresentation.content(
            providerID: .newAPI,
            metadata: [:],
            metrics: newAPIMetrics(),
            now: now
        )
        guard case let .windows(columns) = model else {
            return XCTFail("NewAPI 应渲染为数值窗口列")
        }
        XCTAssertEqual(columns.map(\.title), ["今日", "24h", "7d", "30d"])
        XCTAssertEqual(columns.map(\.presentation), [.value, .value, .value, .value])
        XCTAssertTrue(columns.allSatisfy { $0.valueText != nil && $0.percentText == nil && $0.resetText == nil })

        let expectedRight = (Spec.cardWidth - Spec.cardHorizontalPadding) * scale
        let expectedFirstLeft = expectedRight
            - (
                4 * Spec.valueColumnWidth + 3 * Spec.columnSpacing
            ) * scale
        for colorScheme in [ColorScheme.light, .dark] {
            let image = try renderCard(state: state, colorScheme: colorScheme)
            let bounds = try topRowContentBounds(
                in: image,
                scanStartX: Int(130 * scale),
                scanEndX: image.pixelsWide - Int(4 * scale),
                yRange: Int(7 * scale)..<Int(18 * scale)
            )
            XCTAssertEqual(
                bounds.minX,
                expectedFirstLeft,
                accuracy: 6,
                "4 列数值列总宽应为 4×54+3×10=246pt，首列左缘 154pt"
            )
            XCTAssertEqual(
                bounds.maxX,
                expectedRight,
                accuracy: 4,
                "4 列数值列右缘应贴 12pt 安全边距"
            )
            print(
                "MINIMAL_VALUE_COLUMNS_METRIC scheme=\(colorScheme == .dark ? "dark" : "light") minX=\(bounds.minX) maxX=\(bounds.maxX) expectedFirstLeft=\(expectedFirstLeft) expectedRight=\(expectedRight)"
            )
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
            ),
            makeState(
                name: "小米 MiMo",
                providerID: .xiaomi,
                metrics: xiaomiMetrics(),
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
                height: 177,
                directoryURL: directoryURL,
                fileName: colorScheme == .dark
                    ? "minimal-p2-boundary-dark.png"
                    : "minimal-p2-boundary-light.png"
            )
            XCTAssertEqual(boundaryImage.pixelsWide, 880)
            XCTAssertEqual(boundaryImage.pixelsHigh, 354)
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
            .frame(width: Spec.cardWidth, height: Spec.cardHeight)
            .background(
                colorScheme == .dark
                    ? CompactPopoverPalette.darkCanvas
                    : CompactPopoverPalette.lightCanvas
            )
            .environment(\.colorScheme, colorScheme)
            .environment(\.appProgressStyle, .segment)
        let renderer = ImageRenderer(content: card)
        renderer.scale = scale
        renderer.proposedSize = ProposedViewSize(
            width: Spec.cardWidth,
            height: Spec.cardHeight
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
        .environment(\.appProgressStyle, .segment)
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
        .frame(width: 440, height: 177, alignment: .top)
        .background(
            colorScheme == .dark
                ? CompactPopoverPalette.darkCanvas
                : CompactPopoverPalette.lightCanvas
        )
        .environment(\.colorScheme, colorScheme)
        .environment(\.appProgressStyle, .segment)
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
                    .tracking(-0.01)
                    .lineLimit(1)
                    .minimumScaleFactor(0.78)
                    .truncationMode(.tail)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            MinimalWindowColumnsRow(columns: [column])
                .layoutPriority(1)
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
        colorScheme: ColorScheme
    ) throws -> NSBitmapImageRep {
        let width = Spec.progressColumnWidth
        let height = Spec.cardHeight
        let view = MinimalWindowColumn(column: column)
        .frame(width: width, height: height)
        .background(CompactPopoverPalette.surface(.card, colorScheme))
        .environment(\.colorScheme, colorScheme)
        .environment(\.appProgressStyle, .segment)
        let renderer = ImageRenderer(content: view)
        renderer.scale = scale
        renderer.proposedSize = ProposedViewSize(width: width, height: height)
        let cgImage = try XCTUnwrap(renderer.cgImage)
        return NSBitmapImageRep(cgImage: cgImage)
    }

    private func topRowContentBounds(
        in bitmap: NSBitmapImageRep,
        scanStartX: Int,
        scanEndX: Int,
        yRange: Range<Int>
    ) throws -> (minX: CGFloat, maxX: CGFloat) {
        let backgroundX = Int((Spec.cardWidth - 6) * scale)
        var minX = Int.max
        var maxX = -1
        for y in yRange {
            let background = rgb(bitmap, x: backgroundX, y: y)
            for x in scanStartX..<scanEndX where colorDistance(rgb(bitmap, x: x, y: y), background) > 0.04 {
                minX = min(minX, x)
                maxX = max(maxX, x + 1)
            }
        }
        guard maxX >= 0 else {
            throw NSError(
                domain: "MinimalUsageCardRenderingTests",
                code: 2,
                userInfo: [NSLocalizedDescriptionKey: "应能识别顶行内容像素"]
            )
        }
        return (CGFloat(minX), CGFloat(maxX))
    }

    private func barBandRows(
        in bitmap: NSBitmapImageRep,
        xStart: Int,
        xEnd: Int
    ) throws -> ClosedRange<Int> {
        let height = bitmap.pixelsHigh
        let backgroundX = Int((Spec.cardWidth - 6) * scale)
        var bands: [ClosedRange<Int>] = []
        var start: Int?
        let xFrom = max(0, xStart + Int(1 * scale))
        let xTo = min(bitmap.pixelsWide, xEnd - Int(1 * scale))
        for y in 0..<height {
            let background = rgb(bitmap, x: backgroundX, y: y)
            var onCount = 0
            var total = 0
            for x in xFrom..<xTo {
                total += 1
                if colorDistance(rgb(bitmap, x: x, y: y), background) > 0.04 {
                    onCount += 1
                }
            }
            let ratio = total > 0 ? Double(onCount) / Double(total) : 0
            if ratio >= 0.72 {
                if start == nil { start = y }
            } else if let bandStart = start {
                if y - bandStart >= 3 {
                    bands.append(bandStart...(y - 1))
                }
                start = nil
            }
        }
        if let bandStart = start, height - bandStart >= 3 {
            bands.append(bandStart...(height - 1))
        }
        guard let band = bands.max(by: { $0.count < $1.count }) else {
            throw NSError(
                domain: "MinimalUsageCardRenderingTests",
                code: 3,
                userInfo: [NSLocalizedDescriptionKey: "应能识别进度条垂直像素带"]
            )
        }
        return band
    }

    private func segmentCellRuns(
        in bitmap: NSBitmapImageRep,
        row: Int,
        xStart: Int,
        xEnd: Int
    ) throws -> [ClosedRange<Int>] {
        let containerBackground = rgb(
            bitmap,
            x: min(bitmap.pixelsWide - 1, xStart + Int(1.5 * scale)),
            y: row
        )
        let inset = Int(2 * scale)
        let from = xStart + inset
        let to = xEnd - inset + 1
        var runs: [ClosedRange<Int>] = []
        var start: Int?
        for x in from..<to {
            let on = colorDistance(
                rgb(bitmap, x: x, y: row),
                containerBackground
            ) > 0.04
            if on {
                if start == nil { start = x }
            } else if let runStart = start {
                if x - runStart >= 3 {
                    runs.append(runStart...(x - 1))
                }
                start = nil
            }
        }
        if let runStart = start, to - runStart >= 3 {
            runs.append(runStart...(to - 1))
        }
        return runs
    }

    private struct IconRegionStats {
        let pixelCount: Int
        let widthPt: CGFloat
        let heightPt: CGFloat
    }

    private func iconRegionStats(
        in bitmap: NSBitmapImageRep,
        iconWidthPt: CGFloat = 12
    ) -> IconRegionStats {
        let background = rgb(bitmap, x: 0, y: 0)
        let xMax = min(bitmap.pixelsWide, Int(iconWidthPt * scale))
        let yMax = min(bitmap.pixelsHigh, Int(18 * scale))
        var count = 0
        var minX = Int.max
        var maxX = -1
        var minY = Int.max
        var maxY = -1
        for y in 0..<yMax {
            for x in 0..<xMax where colorDistance(rgb(bitmap, x: x, y: y), background) > 0.04 {
                count += 1
                minX = min(minX, x)
                maxX = max(maxX, x)
                minY = min(minY, y)
                maxY = max(maxY, y)
            }
        }
        let widthPt = maxX >= 0 ? CGFloat(maxX - minX + 1) / scale : 0
        let heightPt = maxY >= 0 ? CGFloat(maxY - minY + 1) / scale : 0
        return IconRegionStats(pixelCount: count, widthPt: widthPt, heightPt: heightPt)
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
            let expectedBarWidthPx = Int(Spec.progressWidth(for: expectedColumns) * scale)
            runs = runs.filter { abs(($0.end - $0.start + 1) - expectedBarWidthPx) <= 8 }
            guard runs.count == expectedColumns else { continue }
            let widths = runs.map { $0.end - $0.start + 1 }
            let total = widths.reduce(0, +)
            if total > bestTotal {
                bestTotal = total
                bestRuns = runs
            }
        }
        guard !bestRuns.isEmpty else {
            throw NSError(
                domain: "MinimalUsageCardRenderingTests",
                code: 1,
                userInfo: [
                    NSLocalizedDescriptionKey: "应能识别出与列数一致的进度条像素段"
                ]
            )
        }
        return bestRuns
    }

    private func contentBounds(
        in bitmap: NSBitmapImageRep,
        xRange: Range<Int>,
        yRange: Range<Int>
    ) throws -> (minX: CGFloat, maxX: CGFloat, minY: CGFloat, maxY: CGFloat) {
        let backgroundX = Int((Spec.cardWidth - 6) * scale)
        var minX = Int.max
        var maxX = -1
        var minY = Int.max
        var maxY = -1
        for y in yRange {
            let background = rgb(bitmap, x: backgroundX, y: y)
            for x in xRange where colorDistance(rgb(bitmap, x: x, y: y), background) > 0.04 {
                minX = min(minX, x)
                maxX = max(maxX, x + 1)
                minY = min(minY, y)
                maxY = max(maxY, y + 1)
            }
        }
        guard maxX >= 0 else {
            throw NSError(
                domain: "MinimalUsageCardRenderingTests",
                code: 4,
                userInfo: [NSLocalizedDescriptionKey: "应能识别内容像素"]
            )
        }
        return (CGFloat(minX), CGFloat(maxX), CGFloat(minY), CGFloat(maxY))
    }

    private func greenPixelBounds(
        in bitmap: NSBitmapImageRep,
        xRange: Range<Int>,
        yRange: Range<Int>
    ) throws -> (minX: CGFloat, maxX: CGFloat, minY: CGFloat, maxY: CGFloat) {
        var minX = Int.max
        var maxX = -1
        var minY = Int.max
        var maxY = -1
        for y in yRange {
            for x in xRange {
                let color = rgb(bitmap, x: x, y: y)
                guard color.1 - color.0 > 0.06,
                      color.1 - color.2 > 0.03 else { continue }
                minX = min(minX, x)
                maxX = max(maxX, x + 1)
                minY = min(minY, y)
                maxY = max(maxY, y + 1)
            }
        }
        guard maxX >= 0 else {
            throw NSError(
                domain: "MinimalUsageCardRenderingTests",
                code: 5,
                userInfo: [NSLocalizedDescriptionKey: "应能识别余额总值绿色像素"]
            )
        }
        return (CGFloat(minX), CGFloat(maxX), CGFloat(minY), CGFloat(maxY))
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

    private func tokenValueMetric(
        id: String,
        label: String,
        value: Decimal
    ) -> NormalizedUsageMetric {
        NormalizedUsageMetric(
            id: id,
            label: label,
            value: value,
            unit: .token,
            presentation: .value,
            semantic: .value,
            healthState: .normal
        )
    }

    private func newAPIMetrics() -> [NormalizedUsageMetric] {
        [
            tokenValueMetric(id: "today-token", label: "今日 Token", value: 1200),
            tokenValueMetric(id: "one-day-token", label: "近 24 小时 Token", value: 3400),
            tokenValueMetric(id: "seven-day-token", label: "近 7 天 Token", value: 12300),
            tokenValueMetric(id: "thirty-day-token", label: "近 30 天 Token", value: 45600)
        ]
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

    private func xiaomiMetrics() -> [NormalizedUsageMetric] {
        [
            progressMetric(
                id: "plan-total",
                label: "套餐总量",
                used: 38,
                windowEnd: now.addingTimeInterval(12 * 86400)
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
