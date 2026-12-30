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
        static let cardVerticalPadding: CGFloat = 6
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
        static let avatarSize: CGFloat = 18
        static let headerSpacing: CGFloat = 5
        static let aliasSize: CGFloat = 12
        static let headerContentSpacing: CGFloat = 10
        /// 别名文本框左缘（卡片坐标）：左内边距 + logo + 头部间距。
        static var aliasStartPt: CGFloat { cardHorizontalPadding + avatarSize + headerSpacing }
        /// 别名墨迹右缘与余额组左缘的最小净距（pt）：报告要求「别名墨迹右缘 + 2 ≤ 余额组左缘」。
        static let balanceAliasClearance: CGFloat = 2
        /// 布局间距 10pt 对应的可见间距下限（pt）：扣除字形侧距 / 抗锯齿余量。
        static let balanceAliasGap: CGFloat = 8
        static let balanceAmountSize: CGFloat = 14
        static let balanceCompositionSize: CGFloat = 10
        /// 居中总额与右下角构成小字的布局间距（pt）。
        static let balanceCompositionSpacing: CGFloat = 10
        /// 布局间距 10pt 对应的可见间距下限（pt）：扣除字形侧距 / 抗锯齿余量。
        static let balanceCompositionVisibleGap: CGFloat = 8
        /// 余额态别名最小保留宽（pt）。
        static let balanceAliasMinimumWidth: CGFloat = 64
        /// 总额宽度上限（pt）：内容宽 388 − 2 ×（logo 18 + 头部间距 5 + 别名最小宽 64 + 间距 10）。
        static var balanceAmountMaxWidth: CGFloat {
            (cardWidth - 2 * cardHorizontalPadding)
                - 2 * (avatarSize + headerSpacing + balanceAliasMinimumWidth + headerContentSpacing)
        }
        /// 构成小字贴内容区右下角：内容区右缘（卡片坐标，pt）。
        static var contentRightPt: CGFloat { cardWidth - cardHorizontalPadding }
        /// 构成小字贴内容区底边：内容区底缘（卡片坐标，pt）。
        static var contentBottomPt: CGFloat { cardHeight - cardVerticalPadding }
        /// 图标身份：各周期图标的像素包围盒（pt，ImageRenderer @2x 实测）；自定义短字回退不设。
        static func iconBoundingBoxPt(
            _ icon: MinimalUsageCardPresentation.PeriodPresentation.Icon
        ) -> (width: CGFloat, height: CGFloat)? {
            switch icon {
            case .clock: return (12, 12)
            case .weekCalendar: return (10, 11)
            case .calendar: return (12, 11)
            case .flame: return (9, 12)
            case .text: return nil
            }
        }
        /// 自绘「7」日历页墨迹起点（图标框坐标）：日历外框左缘 / 装订线顶端的线宽外沿。
        static let weekCalendarInkOriginX: CGFloat = 0.975
        static let weekCalendarInkOriginY: CGFloat = 0.575

        static func progressWidth(for columnCount: Int) -> CGFloat {
            switch columnCount {
            case 1: return oneColumnProgressWidth
            case 2: return twoColumnProgressWidth
            default: return progressColumnWidth
            }
        }

        // MARK: 自适应别名列宽（计划 §6：MIN_COL=84 表格口径，M = clamp(ceil(maxW + 1), 48, 355 − progressMin(K))）
        static let aliasColumnMin: CGFloat = 48
        static let rowBudget: CGFloat = 355
        static let aliasFallback: CGFloat = 83

        static func progressMin(forK maxColumns: Int) -> CGFloat {
            switch maxColumns {
            case 3...: return 272
            case 2: return 240
            case 1: return 200
            default: return 272
            }
        }

        static func maxAliasLimit(forK maxColumns: Int) -> CGFloat {
            rowBudget - progressMin(forK: maxColumns)
        }

        /// 按别名自然宽最大值（AppKit 12pt semibold，测试侧独立度量）与 K 计算 M；K ≤ 0 回退 83。
        static func adaptiveAliasWidth(maxW: CGFloat, maxColumns k: Int) -> CGFloat {
            guard k > 0 else { return aliasFallback }
            let candidate = (maxW + 1).rounded(.up)
            return min(max(candidate, aliasColumnMin), maxAliasLimit(forK: k))
        }

        /// 自适应布局参数（M、remaining = 355 − M、组左缘 x = 45 + M）。
        struct Adaptive {
            let maxW: CGFloat
            let k: Int
            let m: CGFloat
            let remaining: CGFloat
            let x: CGFloat

            func columnWidth(for n: Int) -> CGFloat {
                switch n {
                case 0: return 0
                case 1: return remaining
                case 2: return (remaining - Spec.columnSpacing) / 2
                default: return (remaining - 2 * Spec.columnSpacing) / 3
                }
            }

            /// 指定 n 列的自适应进度区列宽（n 由调用方卡的实际进度列数给出）。
            var groupWidth: CGFloat { remaining }
        }
    }

    /// 与卡片别名一致的字体度量（AppKit 12pt semibold，不含 tracking；生产缓存同口径）。
    private func specAliasWidth(_ alias: String) -> CGFloat {
        textWidth(alias, size: Spec.aliasSize, weight: .semibold)
    }

    private func specAdaptive(
        aliases: [String],
        maxColumns k: Int
    ) -> Spec.Adaptive {
        let maxW = aliases.map { specAliasWidth($0) }.max() ?? 0
        let m = Spec.adaptiveAliasWidth(maxW: maxW, maxColumns: k)
        return Spec.Adaptive(
            maxW: maxW,
            k: k,
            m: m,
            remaining: Spec.rowBudget - m,
            x: Spec.cardHorizontalPadding
                + Spec.avatarSize
                + Spec.headerSpacing
                + m
                + Spec.headerContentSpacing
        )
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
    func test极简余额型实际渲染总额居中且构成贴右下角居右() throws {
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
        let expectedCenterX = Spec.cardCenterX * scale
        let yRange = balanceContentYRange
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
            // 总额自然宽（AppKit 字体度量，不引用生产常量）：居中时应原样绘制、不压缩。
            let expectedAmountWidthPt = textWidth(
                balance.amountText,
                size: Spec.balanceAmountSize,
                weight: .bold,
                monospacedDigit: true
            )
            let expectedCompositionWidthPt = balance.compositionText.map {
                textWidth($0, size: Spec.balanceCompositionSize, weight: .regular)
            }
            for colorScheme in [ColorScheme.light, .dark] {
                let image = try renderCard(state: state, colorScheme: colorScheme)
                let amount = try amountBounds(in: image)
                let centerX = (amount.minX + amount.maxX) / 2
                XCTAssertEqual(
                    centerX,
                    expectedCenterX,
                    accuracy: 6,
                    "\(testCase.name) \(colorScheme) 总额应在卡片内容区水平居中"
                )
                XCTAssertEqual(
                    (amount.maxX - amount.minX) / scale,
                    expectedAmountWidthPt,
                    accuracy: 4,
                    "\(testCase.name) \(colorScheme) 总额宽应为自然宽（不压缩、不缩字）"
                )
                XCTAssertGreaterThan(
                    amount.maxX - amount.minX,
                    20 * scale,
                    "\(testCase.name) \(colorScheme) 应实际绘制 14pt 绿色总额"
                )
                let composition = compositionBoundsIfPresent(
                    in: image,
                    amountMaxX: amount.maxX
                )
                if let expectedCompositionWidthPt {
                    let compositionBounds = try XCTUnwrap(
                        composition,
                        "\(testCase.name) \(colorScheme) 总额右侧应绘制构成小字"
                    )
                    XCTAssertGreaterThanOrEqual(
                        compositionBounds.minX - amount.maxX,
                        Spec.balanceCompositionVisibleGap * scale,
                        "\(testCase.name) \(colorScheme) 构成小字与总额应保留可见水平净距（不重叠）"
                    )
                    XCTAssertEqual(
                        compositionBounds.maxX / scale,
                        Spec.contentRightPt,
                        accuracy: 3,
                        "\(testCase.name) \(colorScheme) 构成小字应右对齐贴内容区右缘"
                    )
                    XCTAssertGreaterThan(
                        compositionBounds.maxY,
                        amount.maxY,
                        "\(testCase.name) \(colorScheme) 构成小字应位于总额下方（右下角而非同排）"
                    )
                    XCTAssertGreaterThan(
                        compositionBounds.minY,
                        amount.minY,
                        "\(testCase.name) \(colorScheme) 构成小字整体应低于总额顶缘（右下角而非同排）"
                    )
                    XCTAssertLessThanOrEqual(
                        compositionBounds.maxY / scale,
                        Spec.contentBottomPt + 0.5,
                        "\(testCase.name) \(colorScheme) 构成小字不得越出内容区底边"
                    )
                    XCTAssertEqual(
                        (compositionBounds.maxX - compositionBounds.minX) / scale,
                        expectedCompositionWidthPt,
                        accuracy: 4,
                        "\(testCase.name) \(colorScheme) 构成小字应按自然宽完整绘制（不缩字、不截断）"
                    )
                } else {
                    XCTAssertNil(
                        composition,
                        "\(testCase.name) \(colorScheme) 无构成时总额右侧应保持空白"
                    )
                }
                // 短别名：与单字符别名基线逐像素求差得到别名墨迹右缘，必须在总额左侧并留出间距。
                let baseline = try renderCard(
                    state: makeState(
                        name: "x",
                        providerID: testCase.provider,
                        metrics: testCase.metrics,
                        metadata: testCase.metadata
                    ),
                    colorScheme: colorScheme
                )
                let aliasRightEdgePt = CGFloat(
                    rightmostDifferingPixelEdge(
                        in: image,
                        comparedTo: baseline,
                        xRange: 0..<image.pixelsWide,
                        yRange: yRange
                    )
                ) / scale
                let amountLeftPt = amount.minX / scale
                XCTAssertLessThanOrEqual(
                    aliasRightEdgePt + Spec.balanceAliasClearance,
                    amountLeftPt,
                    "\(testCase.name) \(colorScheme) 别名墨迹右缘 + 2pt 应不大于总额左缘"
                )
                XCTAssertGreaterThanOrEqual(
                    amountLeftPt - aliasRightEdgePt,
                    Spec.balanceAliasGap,
                    "\(testCase.name) \(colorScheme) 别名与总额应保留可见间距"
                )
                print(
                    "MINIMAL_BALANCE_METRIC name=\(testCase.name) scheme=\(colorScheme == .dark ? "dark" : "light") centerPt=\(centerX / scale) expectedCenterPt=\(expectedCenterX / scale) amountPt=\(amount.minX / scale)..\(amount.maxX / scale) amountWidthPt=\((amount.maxX - amount.minX) / scale) expectedAmountWidthPt=\(expectedAmountWidthPt) amountInkPt=\(amount.minY / scale)..\(amount.maxY / scale) compositionPt=\(composition.map { "\($0.minX / scale)..\($0.maxX / scale)" } ?? "none") compositionInkPt=\(composition.map { "\($0.minY / scale)..\($0.maxY / scale)" } ?? "none") expectedCompositionWidthPt=\(expectedCompositionWidthPt ?? 0) aliasRightEdgePt=\(aliasRightEdgePt) aliasGapPt=\(amountLeftPt - aliasRightEdgePt) rightMarginPt=\((Spec.cardWidth * scale - amount.maxX) / scale)"
                )
            }
        }
    }

    /// 构成形态矩阵：无构成 / 单构成 / 双构成 / 六项超长构成；总额恒居中、构成恒贴右下角且不压总额。
    @MainActor
    func test极简余额型构成形态矩阵总额居中且构成右下角不重叠() throws {
        let cases: [(label: String, metrics: [NormalizedUsageMetric], expectsComposition: Bool)] = [
            ("无构成", [balanceMetric(label: "余额", value: decimal("12.40"), currencyCode: "CNY")], false),
            (
                "单构成-充值",
                [
                    balanceMetric(label: "余额", value: decimal("12.40"), currencyCode: "CNY"),
                    valueMetric(id: "toppedUpBalance", label: "充值余额", value: 10)
                ],
                true
            ),
            (
                "单构成-赠金",
                [
                    balanceMetric(label: "余额", value: decimal("12.40"), currencyCode: "CNY"),
                    valueMetric(id: "grantedBalance", label: "赠金余额", value: decimal("2.40"))
                ],
                true
            ),
            ("双构成", deepseekMetrics(), true),
            (
                "六项超长构成",
                [
                    balanceMetric(label: "余额", value: decimal("12345.67"), currencyCode: "CNY"),
                    valueMetric(id: "toppedUpBalance", label: "充值余额", value: 10000),
                    valueMetric(id: "grantedBalance", label: "赠金余额", value: decimal("2345.67")),
                    valueMetric(id: "cash-balance", label: "现金余额", value: decimal("888.88")),
                    valueMetric(id: "gift-balance", label: "赠送余额", value: decimal("777.77")),
                    valueMetric(id: "cashBalance", label: "现金", value: decimal("666.66")),
                    valueMetric(id: "voucherBalance", label: "代金券", value: decimal("555.55"))
                ],
                true
            )
        ]
        let expectedCenterX = Spec.cardCenterX * scale
        for testCase in cases {
            let model = MinimalUsageCardPresentation.content(
                providerID: .deepseek,
                metadata: [:],
                metrics: testCase.metrics,
                now: now
            )
            guard case let .balance(balance) = model else {
                XCTFail("\(testCase.label) 应为余额行")
                continue
            }
            XCTAssertEqual(
                balance.compositionText != nil,
                testCase.expectsComposition,
                "\(testCase.label) 构成存在性应与夹具一致"
            )
            let expectedAmountWidthPt = textWidth(
                balance.amountText,
                size: Spec.balanceAmountSize,
                weight: .bold,
                monospacedDigit: true
            )
            let expectedCompositionWidthPt = balance.compositionText.map {
                textWidth($0, size: Spec.balanceCompositionSize, weight: .regular)
            }
            for colorScheme in [ColorScheme.light, .dark] {
                let image = try renderCard(
                    state: makeState(
                        name: "DeepSeek",
                        providerID: .deepseek,
                        metrics: testCase.metrics
                    ),
                    colorScheme: colorScheme
                )
                let amount = try amountBounds(in: image)
                XCTAssertEqual(
                    (amount.minX + amount.maxX) / 2,
                    expectedCenterX,
                    accuracy: 6,
                    "\(testCase.label) \(colorScheme) 总额应水平居中"
                )
                XCTAssertEqual(
                    (amount.maxX - amount.minX) / scale,
                    expectedAmountWidthPt,
                    accuracy: 4,
                    "\(testCase.label) \(colorScheme) 总额应按自然宽完整绘制（优先保证总额可读）"
                )
                let composition = compositionBoundsIfPresent(
                    in: image,
                    amountMaxX: amount.maxX
                )
                guard let expectedCompositionWidthPt else {
                    XCTAssertNil(composition, "\(testCase.label) \(colorScheme) 无构成时右侧应空白")
                    continue
                }
                let compositionBounds = try XCTUnwrap(
                    composition,
                    "\(testCase.label) \(colorScheme) 应绘制构成小字"
                )
                let availablePt = (Spec.contentRightPt - Spec.balanceCompositionSpacing)
                    - amount.maxX / scale
                XCTAssertGreaterThanOrEqual(
                    compositionBounds.minX - amount.maxX,
                    Spec.balanceCompositionVisibleGap * scale,
                    "\(testCase.label) \(colorScheme) 构成不得压到总额上"
                )
                XCTAssertEqual(
                    compositionBounds.maxX / scale,
                    Spec.contentRightPt,
                    accuracy: 3,
                    "\(testCase.label) \(colorScheme) 构成应右对齐贴内容区右缘"
                )
                XCTAssertGreaterThan(
                    compositionBounds.maxY,
                    amount.maxY,
                    "\(testCase.label) \(colorScheme) 构成应位于总额下方"
                )
                XCTAssertLessThanOrEqual(
                    (compositionBounds.maxX - compositionBounds.minX) / scale,
                    min(expectedCompositionWidthPt, availablePt) + 3,
                    "\(testCase.label) \(colorScheme) 构成宽度不得超过可用宽（缩字 / 截断后不越界）"
                )
                XCTAssertGreaterThan(
                    compositionBounds.maxX - compositionBounds.minX,
                    20 * scale,
                    "\(testCase.label) \(colorScheme) 构成仍应实际绘制（缩字 / 截断后仍可见）"
                )
                print(
                    "MINIMAL_BALANCE_COMPOSITION label=\(testCase.label) scheme=\(colorScheme == .dark ? "dark" : "light") composition=\(balance.compositionText ?? "nil") amountPt=\(amount.minX / scale)..\(amount.maxX / scale) compositionPt=\(compositionBounds.minX / scale)..\(compositionBounds.maxX / scale) compositionInkPt=\(compositionBounds.minY / scale)..\(compositionBounds.maxY / scale) expectedCompositionWidthPt=\(expectedCompositionWidthPt) availablePt=\(availablePt) gapPt=\((compositionBounds.minX - amount.maxX) / scale)"
                )
            }
        }
    }

    @MainActor
    func test极简余额型长别名与大额余额不压到居中总额与右下角构成() throws {
        let names = [
            "DeepSeek",
            "DeepSeek 主力号",
            "深索长别名",
            "这是一段很长的凭证别名示例文本啊"
        ]
        let balanceCases: [
            (label: String, metrics: [NormalizedUsageMetric], names: [String])
        ] = [
            ("¥12.40", deepseekMetrics(), names),
            (
                "¥1234.56",
                deepseekMetrics(
                    balance: decimal("1234.56"),
                    toppedUp: 1000,
                    granted: decimal("234.56")
                ),
                names
            ),
            (
                "¥12345.67",
                deepseekMetrics(
                    balance: decimal("12345.67"),
                    toppedUp: 10000,
                    granted: decimal("2345.67")
                ),
                names
            ),
            (
                "¥1234567.89",
                deepseekMetrics(
                    balance: decimal("1234567.89"),
                    toppedUp: 1_000_000,
                    granted: decimal("234567.89")
                ),
                [names[0], names[3]]
            )
        ]
        let yRange = balanceContentYRange
        let expectedRight = Spec.progressGroupRight * scale
        for balanceCase in balanceCases {
            for colorScheme in [ColorScheme.light, .dark] {
                // 短别名基线（报告 §9 方法）：总额与 logo 像素完全相同，差异即别名像素。
                let baseline = try renderCard(
                    state: makeState(
                        name: "DeepSeek",
                        providerID: .deepseek,
                        metrics: balanceCase.metrics
                    ),
                    colorScheme: colorScheme
                )
                let baselineAmount = try amountBounds(in: baseline)
                for name in balanceCase.names {
                    let image = try renderCard(
                        state: makeState(
                            name: name,
                            providerID: .deepseek,
                            metrics: balanceCase.metrics
                        ),
                        colorScheme: colorScheme
                    )
                    let amount = try amountBounds(in: image)
                    // 别名墨迹右缘：固定窗口「别名起点 − 2pt .. 总额左缘 − 1px」内的最右墨迹；
                    // 窗口右侧（总额区域内）再与短别名基线逐像素求差，捕捉越过窗口的别名墨迹。
                    // 求差范围以别名自然宽右缘 + 8pt 为界（别名不可能比自然宽更宽），短别名时为空。
                    let windowEdge = try aliasWindowRightEdge(in: image, groupLeft: amount.minX)
                    let windowEnd = Int(amount.minX) - 1
                    let naturalRightPx = Int(
                        (Spec.aliasStartPt + textWidth(name, size: Spec.aliasSize, weight: .semibold) + 8) * scale
                    )
                    let invadingRange = windowEnd..<max(windowEnd, min(image.pixelsWide, naturalRightPx))
                    let invadingEdge = rightmostDifferingPixelEdge(
                        in: image,
                        comparedTo: baseline,
                        xRange: invadingRange,
                        yRange: yRange
                    )
                    let aliasRightEdgePt = max(windowEdge, CGFloat(invadingEdge)) / scale
                    let amountLeftPt = amount.minX / scale
                    let centerPt = (amount.minX + amount.maxX) / 2 / scale
                    let amountWidthPt = (amount.maxX - amount.minX) / scale

                    XCTAssertEqual(
                        amount.minX,
                        baselineAmount.minX,
                        accuracy: 1,
                        "\(name) \(balanceCase.label) \(colorScheme) 总额左缘不应随别名长度变化"
                    )
                    XCTAssertEqual(
                        amount.maxX,
                        baselineAmount.maxX,
                        accuracy: 1,
                        "\(name) \(balanceCase.label) \(colorScheme) 总额右缘不应随别名长度变化"
                    )
                    XCTAssertLessThanOrEqual(
                        aliasRightEdgePt + Spec.balanceAliasClearance,
                        amountLeftPt,
                        "\(name) \(balanceCase.label) \(colorScheme) 别名墨迹右缘 + 2pt 应不大于总额左缘"
                    )
                    XCTAssertGreaterThanOrEqual(
                        amountLeftPt - aliasRightEdgePt,
                        Spec.balanceAliasGap,
                        "\(name) \(balanceCase.label) \(colorScheme) 别名与总额应保留可见间距"
                    )
                    XCTAssertEqual(
                        centerPt,
                        Spec.cardCenterX,
                        accuracy: 4,
                        "\(name) \(balanceCase.label) \(colorScheme) 总额中心应为 206±4pt"
                    )
                    XCTAssertLessThanOrEqual(
                        amountWidthPt,
                        Spec.balanceAmountMaxWidth + 2,
                        "\(name) \(balanceCase.label) \(colorScheme) 总额宽不应超过上限（大额余额缩字 / 截断）"
                    )
                    XCTAssertLessThan(
                        amount.maxX,
                        expectedRight - 40 * scale,
                        "\(name) \(balanceCase.label) \(colorScheme) 总额不应贴右"
                    )
                    XCTAssertGreaterThan(
                        amount.maxX - amount.minX,
                        20 * scale,
                        "\(name) \(balanceCase.label) \(colorScheme) 大额余额仍应实际绘制绿色总额"
                    )
                    XCTAssertGreaterThan(
                        aliasRightEdgePt,
                        Spec.aliasStartPt + 40,
                        "\(name) \(balanceCase.label) \(colorScheme) 长别名仍应可见（不被压成零宽）"
                    )
                    let composition = try XCTUnwrap(
                        compositionBoundsIfPresent(in: image, amountMaxX: amount.maxX),
                        "\(name) \(balanceCase.label) \(colorScheme) 应绘制右下角构成小字"
                    )
                    XCTAssertGreaterThanOrEqual(
                        composition.minX - amount.maxX,
                        Spec.balanceCompositionVisibleGap * scale,
                        "\(name) \(balanceCase.label) \(colorScheme) 构成不得压到总额上"
                    )
                    XCTAssertEqual(
                        composition.maxX / scale,
                        Spec.contentRightPt,
                        accuracy: 3,
                        "\(name) \(balanceCase.label) \(colorScheme) 构成应右对齐贴内容区右缘"
                    )
                    XCTAssertGreaterThan(
                        composition.maxY,
                        amount.maxY,
                        "\(name) \(balanceCase.label) \(colorScheme) 构成应位于总额下方"
                    )
                    print(
                        "MINIMAL_BALANCE_ALIAS_METRIC name=\(name) balance=\(balanceCase.label) scheme=\(colorScheme == .dark ? "dark" : "light") aliasRightEdgePt=\(aliasRightEdgePt) windowEdgePt=\(windowEdge / scale) invadingEdgePt=\(CGFloat(invadingEdge) / scale) amountPt=\(amountLeftPt)..\(amount.maxX / scale) amountWidthPt=\(amountWidthPt) centerPt=\(centerPt) aliasGapPt=\(amountLeftPt - aliasRightEdgePt) compositionPt=\(composition.minX / scale)..\(composition.maxX / scale) compositionGapPt=\((composition.minX - amount.maxX) / scale)"
                    )
                }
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
                // 图标身份：按图标断言包围盒尺寸（clock 12×12 与 flame 9×12 等互不相同），
                // 画错图标 / 互换符号会被杀死，而不只是「有像素」。
                if let expected = Spec.iconBoundingBoxPt(iconColumn.period.icon) {
                    XCTAssertEqual(
                        stats.widthPt,
                        expected.width,
                        accuracy: 1,
                        "\(iconColumn.period.title) 图标宽度应约 \(expected.width)pt"
                    )
                    XCTAssertEqual(
                        stats.heightPt,
                        expected.height,
                        accuracy: 1,
                        "\(iconColumn.period.title) 图标高度应约 \(expected.height)pt"
                    )
                }
                if iconColumn.period.icon == .weekCalendar {
                    let seven = weekCalendarSevenStroke(in: image, stats: stats)
                    XCTAssertEqual(
                        seven.inkedPoints,
                        3,
                        "自绘「7」斜笔画中心线三点应有墨（只画日历外框 / 表头线时应为 0）"
                    )
                    XCTAssertEqual(
                        seven.clearPoints,
                        3,
                        "日历框内三处对照点应无墨（未误画其它笔画）"
                    )
                }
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

    /// 余额/积分布局截图（总额居中 + 构成右下角）：短别名 / 积分卡 / 大额 / 长别名 × 浅深。
    /// 未设置 `MYTOKEN_MINIMAL_BALANCE_SCREENSHOT_DIR` 时直接 return（CI 下为 no-op）。
    @MainActor
    func test极简余额布局截图与元数据输出() throws {
        guard let reportDirectory = ProcessInfo.processInfo.environment[
            "MYTOKEN_MINIMAL_BALANCE_SCREENSHOT_DIR"
        ], !reportDirectory.isEmpty else {
            return
        }
        let directoryURL = URL(fileURLWithPath: reportDirectory, isDirectory: true)
        try FileManager.default.createDirectory(
            at: directoryURL,
            withIntermediateDirectories: true
        )
        let singleComposition = [
            balanceMetric(label: "余额", value: decimal("12.40"), currencyCode: "CNY"),
            valueMetric(id: "toppedUpBalance", label: "充值余额", value: 10)
        ]
        let openDesignBalance = deepseekMetrics().filter { $0.id == "balance" }
        let sheets: [(file: String, states: [KeyUsageState])] = [
            (
                "balance",
                [
                    makeState(name: "DeepSeek", providerID: .deepseek, metrics: deepseekMetrics()),
                    makeState(name: "DeepSeek-单构成", providerID: .deepseek, metrics: singleComposition),
                    makeState(name: "OpenDesign", providerID: .opendesign, metrics: openDesignBalance)
                ]
            ),
            (
                "balance-points",
                [
                    makeState(name: "Grsai", providerID: .grsai, metrics: grsaiMetrics()),
                    makeState(
                        name: "Grsai-主力号",
                        providerID: .grsai,
                        metrics: [
                            balanceMetric(label: "剩余积分", value: 380_000, currencyCode: "积分")
                        ]
                    )
                ]
            ),
            (
                "balance-large",
                [
                    makeState(
                        name: "DeepSeek",
                        providerID: .deepseek,
                        metrics: deepseekMetrics(
                            balance: decimal("1234.56"),
                            toppedUp: 1000,
                            granted: decimal("234.56")
                        )
                    ),
                    makeState(
                        name: "DeepSeek",
                        providerID: .deepseek,
                        metrics: deepseekMetrics(
                            balance: decimal("12345.67"),
                            toppedUp: 10000,
                            granted: decimal("2345.67")
                        )
                    ),
                    makeState(
                        name: "DeepSeek",
                        providerID: .deepseek,
                        metrics: deepseekMetrics(
                            balance: decimal("123456.78"),
                            toppedUp: 100_000,
                            granted: decimal("23456.78")
                        )
                    )
                ]
            ),
            (
                "balance-long-alias",
                [
                    makeState(name: "DeepSeek 主力号", providerID: .deepseek, metrics: deepseekMetrics()),
                    makeState(
                        name: "这是一段很长的凭证别名示例文本啊",
                        providerID: .deepseek,
                        metrics: deepseekMetrics()
                    ),
                    makeState(
                        name: "这是一段很长的凭证别名示例文本啊",
                        providerID: .deepseek,
                        metrics: deepseekMetrics(
                            balance: decimal("12345.67"),
                            toppedUp: 10000,
                            granted: decimal("2345.67")
                        )
                    )
                ]
            )
        ]
        for colorScheme in [ColorScheme.light, .dark] {
            let suffix = colorScheme == .dark ? "dark" : "light"
            for sheet in sheets {
                let cardCount = CGFloat(sheet.states.count)
                let height = cardCount * Spec.cardHeight + (cardCount - 1) * 7 + 28
                let image = try writeScreenshot(
                    content: renderedBalanceSheet(
                        states: sheet.states,
                        colorScheme: colorScheme,
                        height: height
                    ),
                    width: 440,
                    height: height,
                    directoryURL: directoryURL,
                    fileName: "\(sheet.file)-\(suffix).png"
                )
                XCTAssertEqual(image.pixelsWide, 880)
                XCTAssertEqual(image.pixelsHigh, Int(height) * 2)
            }
        }
    }

    // MARK: - 别名列宽自适应（计划 §6：MIN_COL=84，M = clamp(ceil(maxW + 1), 48, 355 − progressMin(K))）

    struct AdaptiveScenario {
        let id: String
        let states: [KeyUsageState]
        let expectedK: Int
        let expectedM: CGFloat
        let expectedRemaining: CGFloat
        let expectedX: CGFloat
    }

    private func adaptiveScenarios() -> [AdaptiveScenario] {
        let worstVolcMetrics = [
            progressMetric(
                id: "fiveHour",
                label: "近 5 小时",
                used: 100,
                windowEnd: now.addingTimeInterval((4 * 60 + 7) * 60)
            ),
            progressMetric(
                id: "weekly",
                label: "周",
                used: 83,
                windowEnd: now.addingTimeInterval((3 * 24 + 12) * 3600)
            ),
            progressMetric(
                id: "monthly",
                label: "月",
                used: 28,
                windowEnd: now.addingTimeInterval(18 * 86400)
            )
        ]
        let balanceLarge = deepseekMetrics(
            balance: decimal("12345.67"),
            toppedUp: 10000,
            granted: decimal("2345.67")
        )
        return [
            // A 全短：maxW=亮-qq 32.879 → 夹 MIN_ALIAS=48；remaining=307；x=93。
            AdaptiveScenario(
                id: "A",
                states: [
                    makeState(name: "亮-qq", providerID: .opencode, metrics: openCodeMetrics()),
                    makeState(
                        name: "小米",
                        providerID: .xiaomi,
                        metrics: xiaomiMetrics(),
                        metadata: ["usageKind": "plan"]
                    ),
                    makeState(name: "GLM", providerID: .glm, metrics: glmMetrics())
                ],
                expectedK: 3,
                expectedM: 48,
                expectedRemaining: 307,
                expectedX: 93
            ),
            // B 混合：maxW=火山方舟-主力团队 101.103 → 夹 MAX_ALIAS(3)=83；与现状逐像素一致。
            AdaptiveScenario(
                id: "B",
                states: [
                    makeState(name: "GLM", providerID: .glm, metrics: glmMetrics()),
                    makeState(name: "火山方舟-主力", providerID: .volcengine, metrics: volcengineMetrics()),
                    makeState(name: "火山方舟-主力团队", providerID: .volcengine, metrics: volcengineMetrics())
                ],
                expectedK: 3,
                expectedM: 83,
                expectedRemaining: 272,
                expectedX: 128
            ),
            // C 16 字：maxW=190.693 → 夹 83；与现状逐像素一致（别名 0.78 缩字 + 尾截断 + .help）。
            AdaptiveScenario(
                id: "C",
                states: [
                    makeState(
                        name: "火山方舟团队主力凭证华东专用节点",
                        providerID: .volcengine,
                        metrics: volcengineMetrics()
                    ),
                    makeState(name: "亮-qq", providerID: .opencode, metrics: openCodeMetrics()),
                    makeState(name: "GLM", providerID: .glm, metrics: glmMetrics())
                ],
                expectedK: 3,
                expectedM: 83,
                expectedRemaining: 272,
                expectedX: 128
            ),
            // D1 单列：maxW=MiMo-办公室主力账号 121.233 → ceil(122.233)=123（+1 余量）；remaining=232；x=168。
            AdaptiveScenario(
                id: "D1",
                states: [
                    makeState(
                        name: "小米",
                        providerID: .xiaomi,
                        metrics: xiaomiMetrics(),
                        metadata: ["usageKind": "plan"]
                    ),
                    makeState(
                        name: "小米备用号",
                        providerID: .xiaomi,
                        metrics: xiaomiMetrics(),
                        metadata: ["usageKind": "plan"]
                    ),
                    makeState(
                        name: "MiMo-办公室主力账号",
                        providerID: .xiaomi,
                        metrics: xiaomiMetrics(),
                        metadata: ["usageKind": "plan"]
                    )
                ],
                expectedK: 1,
                expectedM: 123,
                expectedRemaining: 232,
                expectedX: 168
            ),
            // D2 双列长：maxW=StepFun 团队套餐-备用 129.480 → 夹 MAX_ALIAS(2)=115；2 列各 115；x=160。
            AdaptiveScenario(
                id: "D2",
                states: [
                    makeState(name: "GLM", providerID: .glm, metrics: glmMetrics()),
                    makeState(name: "Routin", providerID: .routin, metrics: routinMetrics()),
                    makeState(
                        name: "StepFun 团队套餐-备用",
                        providerID: .stepfun,
                        metrics: stepfunMetrics(),
                        metadata: ["usageKind": "plan"]
                    )
                ],
                expectedK: 2,
                expectedM: 115,
                expectedRemaining: 240,
                expectedX: 160
            ),
            // D2S 双列短：maxW=OpenDesign 72.140 → ceil(73.140)=74；2 列各 135.5；x=119。
            AdaptiveScenario(
                id: "D2S",
                states: [
                    makeState(name: "GLM", providerID: .glm, metrics: glmMetrics()),
                    makeState(name: "Routin", providerID: .routin, metrics: routinMetrics()),
                    makeState(name: "OpenDesign", providerID: .opendesign, metrics: openDesignMetrics())
                ],
                expectedK: 2,
                expectedM: 74,
                expectedRemaining: 281,
                expectedX: 119
            ),
            // E 余额+进度：maxW=火山方舟-主力 77.266 → ceil(78.266)=79；remaining=276；x=124。
            AdaptiveScenario(
                id: "E",
                states: [
                    makeState(name: "DeepSeek", providerID: .deepseek, metrics: deepseekMetrics()),
                    makeState(name: "亮-qq", providerID: .opencode, metrics: openCodeMetrics()),
                    makeState(name: "火山方舟-主力", providerID: .volcengine, metrics: volcengineMetrics()),
                    makeState(name: "GLM", providerID: .glm, metrics: glmMetrics())
                ],
                expectedK: 3,
                expectedM: 79,
                expectedRemaining: 276,
                expectedX: 124
            ),
            // E2 大额余额边界：maxW=16 字 190.693 → 夹 83；x=128。
            AdaptiveScenario(
                id: "E2",
                states: [
                    makeState(name: "DeepSeek 企业主账号余额", providerID: .deepseek, metrics: balanceLarge),
                    makeState(
                        name: "火山方舟团队主力凭证华东专用节点",
                        providerID: .volcengine,
                        metrics: volcengineMetrics()
                    ),
                    makeState(name: "亮-qq", providerID: .opencode, metrics: openCodeMetrics()),
                    makeState(name: "GLM", providerID: .glm, metrics: glmMetrics())
                ],
                expectedK: 3,
                expectedM: 83,
                expectedRemaining: 272,
                expectedX: 128
            ),
            // E3 大额余额+单列：maxW=MiMo 主力账号（办公室专用）158.401 → 夹 MAX_ALIAS(1)=155；1 列 200；x=200。
            AdaptiveScenario(
                id: "E3",
                states: [
                    makeState(name: "DeepSeek 企业主账号余额", providerID: .deepseek, metrics: balanceLarge),
                    makeState(
                        name: "MiMo 主力账号（办公室专用）",
                        providerID: .xiaomi,
                        metrics: xiaomiMetrics(),
                        metadata: ["usageKind": "plan"]
                    )
                ],
                expectedK: 1,
                expectedM: 155,
                expectedRemaining: 200,
                expectedX: 200
            ),
            // F 3 列最坏顶行：maxW=16 字 190.693 → 夹 83；x=128；3 列 84（顶行不缩字不溢出）。
            AdaptiveScenario(
                id: "F",
                states: [
                    makeState(
                        name: "火山方舟团队主力凭证华东专用节点",
                        providerID: .volcengine,
                        metrics: worstVolcMetrics
                    ),
                    makeState(name: "亮-qq", providerID: .opencode, metrics: openCodeMetrics()),
                    makeState(name: "GLM", providerID: .glm, metrics: glmMetrics())
                ],
                expectedK: 3,
                expectedM: 83,
                expectedRemaining: 272,
                expectedX: 128
            )
        ]
    }

    @MainActor
    private func verifyAdaptiveLayout(
        scenario: AdaptiveScenario,
        file: StaticString = #filePath,
        line: UInt = #line
    ) throws -> (layout: MinimalAliasLayout, expected: Spec.Adaptive) {
        // 生产纯函数按别名集合 + K 计算，与测试侧硬编码 Spec 独立测量结果对照。
        let aliases = scenario.states.map { $0.configuration.displayName }
        let maxW = aliases.map { specAliasWidth($0) }.max() ?? 0
        let expected = Spec.Adaptive(
            maxW: maxW,
            k: scenario.expectedK,
            m: Spec.adaptiveAliasWidth(maxW: maxW, maxColumns: scenario.expectedK),
            remaining: Spec.rowBudget - Spec.adaptiveAliasWidth(
                maxW: maxW,
                maxColumns: scenario.expectedK
            ),
            x: Spec.cardHorizontalPadding
                + Spec.avatarSize
                + Spec.headerSpacing
                + Spec.adaptiveAliasWidth(maxW: maxW, maxColumns: scenario.expectedK)
                + Spec.headerContentSpacing
        )
        XCTAssertEqual(expected.m, scenario.expectedM, accuracy: 0.001, "\(scenario.id) 测试侧 M 期望", file: file, line: line)
        XCTAssertEqual(expected.remaining, scenario.expectedRemaining, accuracy: 0.001, "\(scenario.id) 测试侧 remaining", file: file, line: line)
        XCTAssertEqual(expected.x, scenario.expectedX, accuracy: 0.001, "\(scenario.id) 测试侧 x", file: file, line: line)

        let layout = MinimalAliasLayout.adaptiveLayout(states: scenario.states, now: now)
        XCTAssertEqual(layout.maxColumns, scenario.expectedK, "\(scenario.id) 生产 K", file: file, line: line)
        XCTAssertEqual(layout.maxAliasWidth, maxW, accuracy: 0.001, "\(scenario.id) 生产 maxW", file: file, line: line)
        XCTAssertEqual(layout.aliasColumnWidth, scenario.expectedM, accuracy: 0.001, "\(scenario.id) 生产 M", file: file, line: line)
        XCTAssertEqual(layout.progressGroupWidth, scenario.expectedRemaining, accuracy: 0.001, "\(scenario.id) 生产 remaining", file: file, line: line)
        XCTAssertEqual(layout.progressGroupLeftX, scenario.expectedX, accuracy: 0.001, "\(scenario.id) 生产 x", file: file, line: line)
        XCTAssertEqual(layout.progressGroupLeftX + layout.progressGroupWidth, 400, accuracy: 0.001, "\(scenario.id) 组右缘 400", file: file, line: line)
        XCTAssertEqual(layout.aliasColumnWidth, expected.m, accuracy: 0.001, "\(scenario.id) 生产/测试 M 一致", file: file, line: line)
        XCTAssertFalse(layout.isFallback, "\(scenario.id) 不应回退", file: file, line: line)
        return (layout, expected)
    }

    /// 进度卡逐像素几何断言：列宽、组左缘 x、右缘 400、列距 10、顶行贴列缘且不越列、别名不侵入进度区。
    @MainActor
    private func verifyAdaptiveProgressCard(
        state: KeyUsageState,
        scenario: AdaptiveScenario,
        layout: MinimalAliasLayout,
        colorScheme: ColorScheme,
        file: StaticString = #filePath,
        line: UInt = #line
    ) throws -> NSBitmapImageRep {
        let content = MinimalUsageCardPresentation.content(
            providerID: state.configuration.providerID,
            metadata: state.configuration.metadata,
            metrics: state.snapshot?.normalizedMetrics ?? [],
            now: now
        )
        guard case let .windows(columns) = content else {
            XCTFail("\(scenario.id) \(state.configuration.displayName) 应为窗口列", file: file, line: line)
            return try renderCard(state: state, colorScheme: colorScheme, layout: layout)
        }
        let progressCount = columns.filter { $0.presentation == .progress }.count
        let expectedColW = layout.columnWidth(for: progressCount)
        XCTAssertEqual(
            expectedColW,
            Spec.Adaptive(
                maxW: layout.maxAliasWidth,
                k: layout.maxColumns,
                m: layout.aliasColumnWidth,
                remaining: layout.progressGroupWidth,
                x: layout.progressGroupLeftX
            ).columnWidth(for: progressCount),
            accuracy: 0.001,
            "\(scenario.id) 列宽公式",
            file: file, line: line
        )
        XCTAssertGreaterThanOrEqual(expectedColW, 84, "\(scenario.id) 列宽 ≥ MIN_COL=84", file: file, line: line)
        let expectedRight = 400 * scale
        let expectedLeft = layout.progressGroupLeftX * scale
        let image = try renderCard(state: state, colorScheme: colorScheme, layout: layout)
        let runs = try barRuns(
            in: image,
            expectedColumns: progressCount,
            expectedWidthPt: expectedColW
        )
        XCTAssertEqual(runs.count, progressCount, "\(scenario.id) 列数", file: file, line: line)
        for (index, run) in runs.enumerated() {
            let widthPt = CGFloat(run.end - run.start + 1) / scale
            XCTAssertEqual(
                widthPt,
                expectedColW,
                accuracy: 2,
                "\(scenario.id) \(state.configuration.displayName) \(colorScheme) 第 \(index) 列列宽应 \(expectedColW)pt",
                file: file, line: line
            )
            if index > 0 {
                let gap = CGFloat(run.start - runs[index - 1].end - 1) / scale
                XCTAssertEqual(gap, Spec.columnSpacing, accuracy: 2, "\(scenario.id) 列距 10pt", file: file, line: line)
            }
        }
        let firstRun = try XCTUnwrap(runs.first)
        let lastRun = try XCTUnwrap(runs.last)
        XCTAssertEqual(
            CGFloat(firstRun.start),
            expectedLeft,
            accuracy: 4,
            "\(scenario.id) \(state.configuration.displayName) \(colorScheme) 进度条左缘应 \(layout.progressGroupLeftX)pt",
            file: file, line: line
        )
        XCTAssertEqual(
            CGFloat(lastRun.end + 1),
            expectedRight,
            accuracy: 4,
            "\(scenario.id) \(state.configuration.displayName) \(colorScheme) 进度条右缘应 400pt",
            file: file, line: line
        )
        // 顶行整体贴统一左缘 x、右缘 400。
        let topRow = try topRowContentBounds(
            in: image,
            scanStartX: Int((layout.progressGroupLeftX - 4) * scale),
            scanEndX: image.pixelsWide - Int(4 * scale),
            yRange: Int(7 * scale)..<Int(18 * scale)
        )
        XCTAssertEqual(
            topRow.minX,
            expectedLeft,
            accuracy: 8,
            "\(scenario.id) \(state.configuration.displayName) \(colorScheme) 顶行左簇应贴统一左缘 x=\(layout.progressGroupLeftX)",
            file: file, line: line
        )
        let hasResetTime = columns.contains { $0.resetText != nil }
        if hasResetTime {
            XCTAssertEqual(
                topRow.maxX,
                expectedRight,
                accuracy: 8,
                "\(scenario.id) \(state.configuration.displayName) \(colorScheme) 末列顶行应贴 400pt",
                file: file, line: line
            )
        } else {
            // 无重置时间（如小米套餐、无窗口截止）：顶行以左簇收尾，不越右缘，仍显示左簇。
            XCTAssertLessThan(
                topRow.maxX,
                expectedRight - 30 * scale,
                "\(scenario.id) \(state.configuration.displayName) \(colorScheme) 无重置时间时顶行以左簇收尾",
                file: file, line: line
            )
            XCTAssertGreaterThanOrEqual(
                topRow.maxX - topRow.minX,
                20 * scale,
                "\(scenario.id) \(state.configuration.displayName) 无重置时仍应显示周期图标与百分比左簇",
                file: file, line: line
            )
        }
        // 逐列顶行不得越出本列边界（不压列间 10pt 空隙）。
        var colLeft = layout.progressGroupLeftX
        for (index, run) in runs.enumerated() {
            let runLeft = CGFloat(run.start) / scale
            let runRight = CGFloat(run.end + 1) / scale
            XCTAssertEqual(runLeft, colLeft, accuracy: 2, "\(scenario.id) 第 \(index) 列左缘", file: file, line: line)
            let colTop = try topRowContentBounds(
                in: image,
                scanStartX: Int((runLeft - 3) * scale),
                scanEndX: min(image.pixelsWide - Int(4 * scale), Int((runRight + 3) * scale)),
                yRange: Int(7 * scale)..<Int(18 * scale)
            )
            XCTAssertGreaterThanOrEqual(
                colTop.minX,
                (runLeft - 1.5) * scale,
                "\(scenario.id) 第 \(index) 列顶行不得越过列左缘",
                file: file, line: line
            )
            XCTAssertLessThanOrEqual(
                colTop.maxX,
                (runRight + 1.5) * scale,
                "\(scenario.id) 第 \(index) 列顶行不得越过列右缘（不溢出 / 不压邻列）",
                file: file, line: line
            )
            colLeft += expectedColW + Spec.columnSpacing
        }
        // 别名墨迹：起点在 logo 之后（≥35pt），右缘不越过别名槽右缘（x − 10），更不侵入进度区。
        let aliasRightLimit = (layout.progressGroupLeftX - Spec.headerContentSpacing) * scale
        let aliasBounds = try contentBounds(
            in: image,
            xRange: Int((Spec.aliasStartPt - 2) * scale)..<Int(aliasRightLimit + 2),
            yRange: Int(7 * scale)..<Int(18 * scale)
        )
        XCTAssertGreaterThanOrEqual(
            aliasBounds.minX,
            (Spec.aliasStartPt - 1) * scale,
            "\(scenario.id) \(state.configuration.displayName) 别名墨迹起点应在 logo 之后",
            file: file, line: line
        )
        XCTAssertLessThanOrEqual(
            aliasBounds.maxX,
            aliasRightLimit + 3,
            "\(scenario.id) \(state.configuration.displayName) 别名墨迹不得越过别名槽右缘（x−10）",
            file: file, line: line
        )
        XCTAssertLessThanOrEqual(
            aliasBounds.maxX / scale + Spec.balanceAliasClearance,
            layout.progressGroupLeftX,
            "\(scenario.id) \(state.configuration.displayName) 别名墨迹右缘 + 2pt ≤ 进度区左缘",
            file: file, line: line
        )
        print(
            "MINIMAL_ALIAS_METRIC scenario=\(scenario.id) name=\(state.configuration.displayName) scheme=\(colorScheme == .dark ? "dark" : "light") K=\(layout.maxColumns) M=\(layout.aliasColumnWidth) remaining=\(layout.progressGroupWidth) x=\(layout.progressGroupLeftX) cols=\(progressCount) colW=\(expectedColW) runs=\(runs.map { "\($0.start)..\($0.end)" }.joined(separator: ",")) topRow=\(topRow.minX / scale)..\(topRow.maxX / scale) aliasInk=\(aliasBounds.minX / scale)..\(aliasBounds.maxX / scale)"
        )
        return image
    }

    @MainActor
    func test极简自适应场景A全短别名进度区左移列变宽() throws {
        let scenarios = adaptiveScenarios()
        let scenarioA = try XCTUnwrap(scenarios.first { $0.id == "A" })
        let (layout, expected) = try verifyAdaptiveLayout(scenario: scenarioA)
        XCTAssertEqual(expected.m, 48, accuracy: 0.001)
        XCTAssertEqual(layout.progressGroupWidth, 307, accuracy: 0.001)
        XCTAssertEqual(layout.progressGroupLeftX, 93, accuracy: 0.001)
        // 进度区左移 35pt（128 → 93），列宽 3 列 95.667 / 1 列 307 / 2 列 148.5。
        XCTAssertEqual(128 - layout.progressGroupLeftX, 35, accuracy: 0.001)
        XCTAssertEqual(layout.columnWidth(for: 3), (307 - 20) / 3, accuracy: 0.001)
        XCTAssertEqual(layout.columnWidth(for: 1), 307, accuracy: 0.001)
        XCTAssertEqual(layout.columnWidth(for: 2), 148.5, accuracy: 0.001)
        for colorScheme in [ColorScheme.light, .dark] {
            for state in scenarioA.states {
                _ = try verifyAdaptiveProgressCard(
                    state: state,
                    scenario: scenarioA,
                    layout: layout,
                    colorScheme: colorScheme
                )
            }
        }
    }

    @MainActor
    func test极简自适应场景B混合与场景C超长别名保持现状口径且逐像素一致() throws {
        let scenarios = adaptiveScenarios()
        for id in ["B", "C"] {
            let scenario = try XCTUnwrap(scenarios.first { $0.id == id })
            let (layout, _) = try verifyAdaptiveLayout(scenario: scenario)
            XCTAssertEqual(layout.aliasColumnWidth, 83, accuracy: 0.001, "\(id) 触 MAX_ALIAS(3)=83")
            XCTAssertEqual(layout.progressGroupWidth, 272, accuracy: 0.001, "\(id) remaining 272")
            XCTAssertEqual(layout.progressGroupLeftX, 128, accuracy: 0.001, "\(id) x 128")
            for colorScheme in [ColorScheme.light, .dark] {
                for state in scenario.states {
                    let adaptive = try verifyAdaptiveProgressCard(
                        state: state,
                        scenario: scenario,
                        layout: layout,
                        colorScheme: colorScheme
                    )
                    // 与现状（未注入自适应布局 = 回退常量 M=83 / 272 / x=128）逐像素一致。
                    let legacy = try renderCard(state: state, colorScheme: colorScheme)
                    let diff = differingPixelCount(in: adaptive, comparedTo: legacy, threshold: 0.008)
                    XCTAssertEqual(
                        diff,
                        0,
                        "\(id) \(state.configuration.displayName) \(colorScheme) 应于现状逐像素一致（diff=\(diff)，允许 ±0.008 RGB 抖动）"
                    )
                }
            }
        }
        // C 场景 16 字别名：槽 83pt（35..118），墨迹缩字/截断后填满槽且不越过槽右缘；.help 由源码断言钉住。
        let scenarioC = try XCTUnwrap(scenarios.first { $0.id == "C" })
        let layoutC = MinimalAliasLayout.adaptiveLayout(states: scenarioC.states, now: now)
        let longState = scenarioC.states[0]
        XCTAssertEqual(longState.configuration.displayName, "火山方舟团队主力凭证华东专用节点")
        for colorScheme in [ColorScheme.light, .dark] {
            let image = try renderCard(state: longState, colorScheme: colorScheme, layout: layoutC)
            let slotEnd = (MinimalUsageCardMetrics.cardHorizontalPadding
                + MinimalUsageCardMetrics.avatarSize
                + MinimalUsageCardMetrics.headerSpacing
                + layoutC.aliasColumnWidth) * scale
            let bounds = try contentBounds(
                in: image,
                xRange: Int((Spec.aliasStartPt - 2) * scale)..<Int(slotEnd + 2),
                yRange: Int(7 * scale)..<Int(18 * scale)
            )
            let inkWidthPt = (bounds.maxX - bounds.minX) / scale
            XCTAssertLessThanOrEqual(bounds.maxX, slotEnd + 3, "C 别名墨迹不得越过 83pt 槽右缘")
            XCTAssertGreaterThanOrEqual(bounds.minX, (Spec.aliasStartPt - 1) * scale, "C 别名起点在 logo 之后")
            // 自然宽 190.69pt 在 83pt 槽内：缩字 + 尾截断后墨迹明显填满槽（> 70pt）但小于自然宽。
            XCTAssertGreaterThan(inkWidthPt, 70, "C 长别名缩字/截断后应填满槽")
            XCTAssertLessThan(inkWidthPt, specAliasWidth(longState.configuration.displayName) - 50, "C 长别名必须被缩字/截断")
            print("MINIMAL_ALIAS_METRIC scenario=C-long scheme=\(colorScheme == .dark ? "dark" : "light") slotEndPt=\(slotEnd / scale) inkPt=\(bounds.minX / scale)..\(bounds.maxX / scale) inkWidthPt=\(inkWidthPt)")
        }
    }

    @MainActor
    func test极简自适应场景D单列双列上限与实测宽度() throws {
        let scenarios = adaptiveScenarios()
        for id in ["D1", "D2", "D2S"] {
            let scenario = try XCTUnwrap(scenarios.first { $0.id == id })
            let (layout, expected) = try verifyAdaptiveLayout(scenario: scenario)
            switch id {
            case "D1":
                // 单列 M=123（121.233 + 1 上取整）→ remaining 232、x=168。
                XCTAssertEqual(expected.m, 123, accuracy: 0.001)
                XCTAssertEqual(layout.columnWidth(for: 1), 232, accuracy: 0.001)
            case "D2":
                // 双列长别名触 MAX_ALIAS(2)=115：2 列各 (240−10)/2=115、x=160。
                XCTAssertEqual(expected.m, 115, accuracy: 0.001)
                XCTAssertEqual(layout.columnWidth(for: 2), 115, accuracy: 0.001)
            default:
                // 双列不触上限：M=74（72.140 + 1 上取整）→ remaining 281、2 列各 135.5、x=119。
                XCTAssertEqual(expected.m, 74, accuracy: 0.001)
                XCTAssertEqual(layout.columnWidth(for: 2), 135.5, accuracy: 0.001)
            }
            for colorScheme in [ColorScheme.light, .dark] {
                for state in scenario.states {
                    _ = try verifyAdaptiveProgressCard(
                        state: state,
                        scenario: scenario,
                        layout: layout,
                        colorScheme: colorScheme
                    )
                }
            }
        }
        // D2 长别名（StepFun 团队套餐-备用 129.48pt）在 115 槽内缩字但不越槽；D2S OpenDesign 原号完整。
        let d2 = try XCTUnwrap(scenarios.first { $0.id == "D2" })
        let d2Layout = MinimalAliasLayout.adaptiveLayout(states: d2.states, now: now)
        let d2Long = d2.states[2]
        for colorScheme in [ColorScheme.light, .dark] {
            let image = try renderCard(state: d2Long, colorScheme: colorScheme, layout: d2Layout)
            let slotEnd = (35 + d2Layout.aliasColumnWidth) * scale
            let bounds = try contentBounds(
                in: image,
                xRange: Int((Spec.aliasStartPt - 2) * scale)..<Int(slotEnd + 2),
                yRange: Int(7 * scale)..<Int(18 * scale)
            )
            let inkWidthPt = (bounds.maxX - bounds.minX) / scale
            XCTAssertLessThanOrEqual(bounds.maxX, slotEnd + 3, "D2 长别名不得越过 115pt 槽右缘")
            XCTAssertGreaterThan(inkWidthPt, 95, "D2 长别名在 115pt 槽内应接近填满（缩字约 ×0.9）")
        }
    }

    @MainActor
    func test极简自适应场景E余额卡与进度卡同屏不变量() throws {
        let scenarios = adaptiveScenarios()
        let yRange = balanceContentYRange
        for id in ["E", "E2", "E3"] {
            let scenario = try XCTUnwrap(scenarios.first { $0.id == id })
            let (layout, _) = try verifyAdaptiveLayout(scenario: scenario)
            let balanceState = scenario.states[0]
            XCTAssertEqual(balanceState.configuration.providerID, .deepseek)
            for colorScheme in [ColorScheme.light, .dark] {
                // 进度卡：E 有 3 列 / 2 列两张；E2 三张进度卡（3/3/2 列）；E3 一张 1 列。
                for state in scenario.states.dropFirst() {
                    _ = try verifyAdaptiveProgressCard(
                        state: state,
                        scenario: scenario,
                        layout: layout,
                        colorScheme: colorScheme
                    )
                }
                // 余额卡：总额居中 206 不变、构成右下角 400 不变（与现状同位置）。
                let legacy = try renderCard(state: balanceState, colorScheme: colorScheme)
                let adaptive = try renderCard(state: balanceState, colorScheme: colorScheme, layout: layout)
                let legacyAmount = try amountBounds(in: legacy)
                let amount = try amountBounds(in: adaptive)
                XCTAssertEqual(amount.minX, legacyAmount.minX, accuracy: 2, "\(id) \(colorScheme) 余额总额左缘不随 M 改变")
                XCTAssertEqual(amount.maxX, legacyAmount.maxX, accuracy: 2, "\(id) \(colorScheme) 余额总额右缘不随 M 改变")
                let centerPt = (amount.minX + amount.maxX) / 2 / scale
                XCTAssertEqual(centerPt, Spec.cardCenterX, accuracy: 4, "\(id) \(colorScheme) 余额总额中心 206pt")
                XCTAssertEqual(amount.minX, legacyAmount.minX, accuracy: 1, "\(id) \(colorScheme) 余额总额零位移")
                let legacyComposition = try XCTUnwrap(
                    compositionBoundsIfPresent(in: legacy, amountMaxX: legacyAmount.maxX),
                    "\(id) \(colorScheme) 现状应绘制构成"
                )
                let composition = try XCTUnwrap(
                    compositionBoundsIfPresent(in: adaptive, amountMaxX: amount.maxX),
                    "\(id) \(colorScheme) 自适应应绘制构成"
                )
                XCTAssertEqual(composition.minX, legacyComposition.minX, accuracy: 2, "\(id) \(colorScheme) 构成左缘零位移")
                XCTAssertEqual(composition.maxX, legacyComposition.maxX, accuracy: 2, "\(id) \(colorScheme) 构成右缘零位移")
                XCTAssertEqual(composition.maxX / scale, Spec.contentRightPt, accuracy: 3, "\(id) \(colorScheme) 构成右缘 400pt")
                XCTAssertGreaterThanOrEqual(
                    composition.minX - amount.maxX,
                    Spec.balanceCompositionVisibleGap * scale,
                    "\(id) \(colorScheme) 构成不压总额"
                )
                // 别名墨迹右缘 + 2pt ≤ 总额左缘（不重叠、不越界）。
                let windowEdge = try aliasWindowRightEdge(in: adaptive, groupLeft: amount.minX)
                let naturalWidth = specAliasWidth(balanceState.configuration.displayName)
                let availableSlot = amount.minX / scale - Spec.headerContentSpacing
                    - Spec.cardHorizontalPadding - Spec.avatarSize - Spec.headerSpacing
                let expectedSlot = min(layout.aliasColumnWidth, availableSlot)
                if id == "E3" {
                    // 大额余额可让出槽 121.5 < M=155：别名槽被余额收紧，余额卡与现状逐像素一致。
                    XCTAssertEqual(expectedSlot, availableSlot, accuracy: 0.001, "E3 别名槽被余额左槽收紧")
                    XCTAssertLessThan(expectedSlot, layout.aliasColumnWidth - 20, "E3 余额左槽明显小于 M")
                } else {
                    XCTAssertEqual(
                        expectedSlot,
                        layout.aliasColumnWidth,
                        accuracy: 0.001,
                        "\(id) 余额可让出槽 ≥ M 时按 M 封顶"
                    )
                }
                let slotEndPt = Spec.aliasStartPt + expectedSlot
                let windowEnd = Int(amount.minX) - 1
                let naturalRightPx = Int(
                    (Spec.aliasStartPt + min(naturalWidth, expectedSlot) + 8) * scale
                )
                let invadingRange = windowEnd..<max(windowEnd, min(adaptive.pixelsWide, naturalRightPx))
                let baseline = try renderCard(
                    state: makeState(
                        name: "x",
                        providerID: balanceState.configuration.providerID,
                        metrics: balanceState.snapshot?.normalizedMetrics ?? []
                    ),
                    colorScheme: colorScheme
                )
                let invadingEdge = rightmostDifferingPixelEdge(
                    in: adaptive,
                    comparedTo: baseline,
                    xRange: invadingRange,
                    yRange: yRange
                )
                let aliasRightEdgePt = max(windowEdge, CGFloat(invadingEdge)) / scale
                XCTAssertLessThanOrEqual(
                    aliasRightEdgePt + Spec.balanceAliasClearance,
                    amount.minX / scale,
                    "\(id) \(colorScheme) 余额卡别名墨迹右缘 + 2pt ≤ 总额左缘"
                )
                XCTAssertGreaterThanOrEqual(
                    amount.minX / scale - aliasRightEdgePt,
                    Spec.balanceAliasGap,
                    "\(id) \(colorScheme) 余额卡别名与总额保留可见间距"
                )
                XCTAssertLessThanOrEqual(
                    aliasRightEdgePt,
                    slotEndPt + 1.0,
                    "\(id) \(colorScheme) 余额卡别名墨迹不越过 min(M, 余额左槽) 槽右缘"
                )
                // E：M=79 > 别名自然宽 59.6 → 别名完整、整卡与现状逐像素一致。
                if id == "E" {
                    let diff = differingPixelCount(in: adaptive, comparedTo: legacy, threshold: 0.008)
                    XCTAssertEqual(diff, 0, "E \(colorScheme) 余额卡整卡应与现状逐像素一致（diff=\(diff)）")
                }
                print(
                    "MINIMAL_ALIAS_BALANCE_METRIC scenario=\(id) scheme=\(colorScheme == .dark ? "dark" : "light") M=\(layout.aliasColumnWidth) x=\(layout.progressGroupLeftX) amountPt=\(amount.minX / scale)..\(amount.maxX / scale) centerPt=\(centerPt) compositionPt=\(composition.minX / scale)..\(composition.maxX / scale) aliasRightEdgePt=\(aliasRightEdgePt) aliasGapPt=\(amount.minX / scale - aliasRightEdgePt) slotEndPt=\(slotEndPt)"
                )
            }
        }
        // E3：大额余额可让出左槽 121.5 < M=155 → 别名槽被余额收紧到 121.5，余额卡与现状逐像素一致。
        let e3 = try XCTUnwrap(scenarios.first { $0.id == "E3" })
        let e3Layout = MinimalAliasLayout.adaptiveLayout(states: e3.states, now: now)
        for colorScheme in [ColorScheme.light, .dark] {
            let legacy = try renderCard(state: e3.states[0], colorScheme: colorScheme)
            let adaptive = try renderCard(state: e3.states[0], colorScheme: colorScheme, layout: e3Layout)
            let diff = differingPixelCount(in: adaptive, comparedTo: legacy, threshold: 0.008)
            XCTAssertEqual(diff, 0, "E3 \(colorScheme) 余额卡别名槽被余额收紧到 121.5，应与现状逐像素一致（diff=\(diff)）")
        }
        // E2：M=83 → 余额卡别名槽封顶 83（现状 121.5），墨迹明显短于现状但总额/构成零位移。
        let e2 = try XCTUnwrap(scenarios.first { $0.id == "E2" })
        let e2Layout = MinimalAliasLayout.adaptiveLayout(states: e2.states, now: now)
        for colorScheme in [ColorScheme.light, .dark] {
            let legacy = try renderCard(state: e2.states[0], colorScheme: colorScheme)
            let adaptive = try renderCard(state: e2.states[0], colorScheme: colorScheme, layout: e2Layout)
            let legacyAmount = try amountBounds(in: legacy)
            let amount = try amountBounds(in: adaptive)
            let legacyEdge = try aliasWindowRightEdge(in: legacy, groupLeft: legacyAmount.minX) / scale
            let adaptiveEdge = try aliasWindowRightEdge(in: adaptive, groupLeft: amount.minX) / scale
            XCTAssertLessThan(
                adaptiveEdge,
                legacyEdge - 20,
                "E2 \(colorScheme) 余额别名槽由 121.5 收紧到 83（墨迹右缘应明显左移）"
            )
            XCTAssertLessThanOrEqual(
                adaptiveEdge,
                Spec.aliasStartPt + 83 + 1.0,
                "E2 \(colorScheme) 余额别名墨迹不得越过 83pt 槽右缘"
            )
            XCTAssertGreaterThan(adaptiveEdge, 60, "E2 \(colorScheme) 余额别名仍应可见")
        }
    }

    @MainActor
    func test极简自适应场景F最坏顶行84pt列不溢出且极端组合兜底() throws {
        let scenarios = adaptiveScenarios()
        let scenarioF = try XCTUnwrap(scenarios.first { $0.id == "F" })
        let (layout, _) = try verifyAdaptiveLayout(scenario: scenarioF)
        XCTAssertEqual(layout.columnWidth(for: 3), 84, accuracy: 0.001)
        // 三列最坏顶行：100% 5h 4h07m / 83% 周 3d12h / 28% 月 18d 在 84pt 列内不减字满号绘制。
        let worstState = scenarioF.states[0]
        for colorScheme in [ColorScheme.light, .dark] {
            let image = try verifyAdaptiveProgressCard(
                state: worstState,
                scenario: scenarioF,
                layout: layout,
                colorScheme: colorScheme
            )
            // 首列左簇（图标 12 + 2.5 + 100% 25.0）墨迹高度 ≥ 6.5pt：未触发 minimumScaleFactor(0.7)。
            let cluster = try contentBounds(
                in: image,
                xRange: Int(layout.progressGroupLeftX * scale)..<Int((layout.progressGroupLeftX + 38) * scale),
                yRange: Int(7 * scale)..<Int(18 * scale)
            )
            let inkHeightPt = (cluster.maxY - cluster.minY) / scale
            XCTAssertGreaterThanOrEqual(
                inkHeightPt,
                6.5,
                "F \(colorScheme) 首列 100% 5h 4h07m 应按 9.5pt 满号绘制（不缩字，墨迹高 \(inkHeightPt)pt）"
            )
            print("MINIMAL_ALIAS_TOPROW_METRIC scenario=F scheme=\(colorScheme == .dark ? "dark" : "light") colW=84 clusterInkPt=\(cluster.minX / scale)..\(cluster.maxX / scale) heightPt=\(inkHeightPt)")
        }
        // 合法 10 组边界（含 F 三列）在 84pt 列字体度量余量 ≥ 0.5pt（既有口径）。
        let legal: [(name: String, metric: NormalizedUsageMetric, reset: String)] = [
            ("100% 5h 4h07m", progressMetric(id: "fiveHour", label: "近 5 小时", used: 100, windowEnd: now.addingTimeInterval((4 * 60 + 7) * 60)), "4h07m"),
            ("83% 周 3d12h", progressMetric(id: "weekly", label: "周", used: 83, windowEnd: now.addingTimeInterval((3 * 24 + 12) * 3600)), "3d12h"),
            ("28% 月 18d", progressMetric(id: "monthly", label: "月", used: 28, windowEnd: now.addingTimeInterval(18 * 86400)), "18d")
        ]
        visualCheckLoop: for item in legal {
            let period = MinimalUsageCardPresentation.period(for: item.metric)
            let leadingWidth: CGFloat = period.icon == .text
                ? textWidth(period.title, size: MinimalUsageCardMetrics.periodFallbackSize, weight: .semibold, monospacedDigit: true)
                : MinimalUsageCardMetrics.periodIconSize
            let percentWidth = textWidth(UsageFormatter.displayPercentText(item.metric.displayedPercent ?? 0), size: MinimalUsageCardMetrics.percentSize, weight: .semibold, monospacedDigit: true)
            let resetWidth = textWidth(item.reset, size: MinimalUsageCardMetrics.resetSize, weight: .medium, monospacedDigit: true)
            let required = leadingWidth + MinimalUsageCardMetrics.periodClusterSpacing + percentWidth
                + MinimalUsageCardMetrics.periodMinimumGap + resetWidth
            XCTAssertLessThanOrEqual(required, 84, "\(item.name) 应在 84pt 列内放下")
            XCTAssertGreaterThanOrEqual(84 - required, 0.5, "\(item.name) 应保留 ≥0.5pt 余量")
            _ = item.metric
            continue visualCheckLoop
        }
        // 极端合成组合 `100% 30天 4h07m`（自然宽约 88.95pt > 84pt）：沿用既有 minimumScaleFactor(0.7) 兜底，
        // 在 84pt 列内缩字后不溢出、不越列（保持既有行为并断言不失败）。
        let extremeMetric = progressMetric(
            id: "period-2592000",
            label: "30 天用量",
            used: 100,
            windowEnd: now.addingTimeInterval((4 * 60 + 7) * 60)
        )
        let extremeColumn = presentationColumn(metric: extremeMetric, percent: 100, resetText: "4h07m")
        for colorScheme in [ColorScheme.light, .dark] {
            let columnImage = try renderColumn(extremeColumn, colorScheme: colorScheme)
            let bounds = try contentBounds(
                in: columnImage,
                xRange: 0..<columnImage.pixelsWide,
                yRange: Int(7 * scale)..<Int(18 * scale)
            )
            XCTAssertGreaterThanOrEqual(bounds.minX, -1, "极端组合 30天 左簇不越左缘")
            XCTAssertLessThanOrEqual(
                bounds.maxX,
                84 * scale + 3,
                "极端组合 100% 30天 4h07m 在 84pt 列内缩字兜底不溢出列右缘"
            )
            XCTAssertLessThan(
                (bounds.maxX - bounds.minX) / scale,
                textWidth("100% 30天 4h07m", size: MinimalUsageCardMetrics.percentSize, weight: .semibold, monospacedDigit: true)
                    + 45,
                "极端组合应缩字（不按自然宽溢出）"
            )
            print("MINIMAL_ALIAS_TOPROW_METRIC scenario=F-extreme scheme=\(colorScheme == .dark ? "dark" : "light") colW=84 inkPt=\(bounds.minX / scale)..\(bounds.maxX / scale)")
        }
    }

    @MainActor
    func test极简自适应布局动态重算与纯余额纯数值回退渲染() throws {
        let scenarios = adaptiveScenarios()
        let a = try XCTUnwrap(scenarios.first { $0.id == "A" })
        let b = try XCTUnwrap(scenarios.first { $0.id == "B" })
        let d2s = try XCTUnwrap(scenarios.first { $0.id == "D2S" })
        let aLayout = MinimalAliasLayout.adaptiveLayout(states: a.states, now: now)
        let bLayout = MinimalAliasLayout.adaptiveLayout(states: b.states, now: now)
        let d2sLayout = MinimalAliasLayout.adaptiveLayout(states: d2s.states, now: now)

        // 同一张 GLM 卡（2 列）：在 A（M=48, x=93）/ B（M=83, x=128）/ D2S（M=74, x=119）下进度区左缘随之重算，
        // 说明 M 随当前可见列表/别名变化逐帧注入，不是卡片自身常量。
        let glmState = try XCTUnwrap(a.states.first { $0.configuration.providerID == .glm })
        let cases: [(layout: MinimalAliasLayout, cols: Int)] = [
            (aLayout, 2), (bLayout, 2), (d2sLayout, 2)
        ]
        for colorScheme in [ColorScheme.light, .dark] {
            for entry in cases {
                let image = try renderCard(state: glmState, colorScheme: colorScheme, layout: entry.layout)
                let runs = try barRuns(
                    in: image,
                    expectedColumns: entry.cols,
                    expectedWidthPt: entry.layout.columnWidth(for: entry.cols)
                )
                XCTAssertEqual(
                    CGFloat(runs[0].start) / scale,
                    entry.layout.progressGroupLeftX,
                    accuracy: 2,
                    "动态布局：同一 GLM 卡在 M=\(entry.layout.aliasColumnWidth) 下左缘应 \(entry.layout.progressGroupLeftX)"
                )
                XCTAssertEqual(
                    CGFloat(runs.last!.end + 1) / scale,
                    400,
                    accuracy: 2,
                    "动态布局：右缘恒 400"
                )
            }
        }

        // 纯余额 / 纯数值 / 空列表 → 回退现状常数（M=83, remaining=272, x=128），不注入或注入 legacy 均一致。
        let balanceStates = [
            makeState(name: "DeepSeek 企业主账号余额", providerID: .deepseek, metrics: deepseekMetrics()),
            makeState(name: "Grsai", providerID: .grsai, metrics: grsaiMetrics())
        ]
        let balanceLayout = MinimalAliasLayout.adaptiveLayout(states: balanceStates, now: now)
        XCTAssertEqual(balanceLayout, .legacy)
        XCTAssertTrue(balanceLayout.isFallback)
        // 纯余额长别名不被 83pt 槽额外截断（回退现状：与未注入环境逐像素一致）。
        for state in balanceStates {
            for colorScheme in [ColorScheme.light, .dark] {
                let legacy = try renderCard(state: state, colorScheme: colorScheme)
                let injected = try renderCard(state: state, colorScheme: colorScheme, layout: balanceLayout)
                let diff = differingPixelCount(in: injected, comparedTo: legacy, threshold: 0.008)
                XCTAssertEqual(diff, 0, "纯余额回退 \(state.configuration.displayName) \(colorScheme) 应与现状逐像素一致（diff=\(diff)）")
            }
        }

        // 纯数值（NewAPI 4 个 54pt 列）：即使注入自适应布局（K=0 → legacy），数值列仍 54pt、右缘 400。
        let newAPIState = makeState(name: "NewAPI", providerID: .newAPI, metrics: newAPIMetrics())
        let newAPILayout = MinimalAliasLayout.adaptiveLayout(states: [newAPIState], now: now)
        XCTAssertEqual(newAPILayout, .legacy)
        let expectedRight = Spec.contentRightPt * scale
        let expectedFirstLeft = expectedRight - (4 * Spec.valueColumnWidth + 3 * Spec.columnSpacing) * scale
        for colorScheme in [ColorScheme.light, .dark] {
            let legacy = try renderCard(state: newAPIState, colorScheme: colorScheme)
            let injected = try renderCard(state: newAPIState, colorScheme: colorScheme, layout: newAPILayout)
            let diff = differingPixelCount(in: injected, comparedTo: legacy, threshold: 0.008)
            XCTAssertEqual(diff, 0, "纯数值 NewAPI \(colorScheme) 应与现状逐像素一致（diff=\(diff)）")
            let bounds = try topRowContentBounds(
                in: injected,
                scanStartX: Int(80 * scale),
                scanEndX: injected.pixelsWide - Int(4 * scale),
                yRange: Int(7 * scale)..<Int(18 * scale)
            )
            XCTAssertEqual(bounds.minX, expectedFirstLeft, accuracy: 8, "NewAPI 4 数值列首列左缘 154pt")
            XCTAssertEqual(bounds.maxX, expectedRight, accuracy: 8, "NewAPI 4 数值列右缘 400pt")
            // 4 列各 54pt：每列窗口内应有顶行墨迹；列间 10pt 间隙内应无墨（列不越界、不粘连）。
            for index in 0..<4 {
                let colLeft = 154 + CGFloat(index) * (Spec.valueColumnWidth + Spec.columnSpacing)
                let colRight = colLeft + Spec.valueColumnWidth
                let ink = contentBoundsIfPresent(
                    in: injected,
                    xRange: Int(colLeft * scale)..<Int((colRight - 0.5) * scale),
                    yRange: Int(7 * scale)..<Int(18 * scale)
                )
                XCTAssertNotNil(ink, "NewAPI 第 \(index) 列 54pt 窗口内应有顶行墨迹")
                if index < 3 {
                    let gap = contentBoundsIfPresent(
                        in: injected,
                        xRange: Int((colRight + 1.5) * scale)..<Int((colRight + Spec.columnSpacing - 1.5) * scale),
                        yRange: Int(7 * scale)..<Int(18 * scale)
                    )
                    XCTAssertNil(gap, "NewAPI 第 \(index) 与 \(index + 1) 列间 10pt 间隙内应无墨（列宽不超 54pt）")
                }
            }
        }

        // 无快照状态行（statusRow）也不进入进度列几何：注入自适应布局时身份区仍按可用宽度，不崩不溢出。
        let noSnapshot = KeyUsageState(
            configuration: KeyConfiguration(
                id: UUID(),
                name: "火山方舟团队主力凭证华东专用节点",
                keySuffix: "test",
                sortOrder: 0,
                providerID: .opencode,
                credentialKind: .apiKey
            ),
            snapshot: nil,
            lastSuccessAt: nil,
            isRefreshing: false,
            isStale: false,
            error: nil
        )
        let statusLayout = MinimalAliasLayout.adaptiveLayout(states: a.states + [noSnapshot], now: now)
        for colorScheme in [ColorScheme.light, .dark] {
            let image = try renderCard(state: noSnapshot, colorScheme: colorScheme, layout: statusLayout)
            XCTAssertEqual(image.pixelsWide, Int(Spec.cardWidth * scale))
        }
    }

    /// 自适应场景截图（A–F × 浅/深）：测试侧按弹窗同口径（`MinimalAliasLayout.adaptiveLayout(states:now:)`）
    /// 一次算出整张 sheet 的统一布局，经 `renderedSheet` 注入环境后渲染真实 `MinimalUsageCardView`。
    /// 未设置 `MYTOKEN_MINIMAL_ALIAS_SCREENSHOT_DIR` 时直接 return（CI 下为 no-op）。
    @MainActor
    func test极简自适应别名列宽截图与元数据输出() throws {
        guard let reportDirectory = ProcessInfo.processInfo.environment["MYTOKEN_MINIMAL_ALIAS_SCREENSHOT_DIR"],
              !reportDirectory.isEmpty else {
            return
        }
        let directoryURL = URL(fileURLWithPath: reportDirectory, isDirectory: true)
        try FileManager.default.createDirectory(
            at: directoryURL,
            withIntermediateDirectories: true
        )
        for scenario in adaptiveScenarios() {
            let layout = MinimalAliasLayout.adaptiveLayout(states: scenario.states, now: now)
            let cardCount = CGFloat(scenario.states.count)
            let height = cardCount * Spec.cardHeight + (cardCount - 1) * 7 + 28
            for colorScheme in [ColorScheme.light, .dark] {
                let suffix = colorScheme == .dark ? "dark" : "light"
                let image = try writeScreenshot(
                    content: renderedSheet(
                        states: scenario.states,
                        colorScheme: colorScheme,
                        height: height,
                        layout: layout
                    ),
                    width: 440,
                    height: height,
                    directoryURL: directoryURL,
                    fileName: "\(scenario.id)-\(suffix).png"
                )
                XCTAssertEqual(image.pixelsWide, 880)
                XCTAssertEqual(image.pixelsHigh, Int(height) * 2)
                let aliases = scenario.states.map { $0.configuration.displayName }
                let meta: [String: Any] = [
                    "scenario": scenario.id,
                    "scheme": suffix,
                    "K": layout.maxColumns,
                    "maxW": layout.maxAliasWidth,
                    "M": layout.aliasColumnWidth,
                    "remaining": layout.progressGroupWidth,
                    "x": layout.progressGroupLeftX,
                    "colW1": layout.columnWidth(for: 1),
                    "colW2": layout.columnWidth(for: 2),
                    "colW3": layout.columnWidth(for: 3),
                    "cardCount": scenario.states.count,
                    "aliases": aliases
                ]
                if let data = try? JSONSerialization.data(withJSONObject: meta, options: [.sortedKeys]),
                   let text = String(data: data, encoding: .utf8) {
                    print("MINIMAL_ALIAS_SCENARIO_META \(text)")
                }
            }
        }
    }

    // MARK: - Rendering helpers

    /// 渲染单卡：默认不注入 `minimalAliasLayout`（沿用回退现状常数 M=83 / remaining=272 / x=128）；
    /// 传入 `layout` 时模拟弹窗按当前可见列表注入的统一布局（自适应路径）。
    @MainActor
    private func renderCard(
        state: KeyUsageState,
        colorScheme: ColorScheme,
        layout: MinimalAliasLayout? = nil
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
            .environment(\.minimalAliasLayout, layout ?? .legacy)
        let renderer = ImageRenderer(content: card)
        renderer.scale = scale
        renderer.proposedSize = ProposedViewSize(
            width: Spec.cardWidth,
            height: Spec.cardHeight
        )
        let cgImage = try XCTUnwrap(renderer.cgImage)
        return NSBitmapImageRep(cgImage: cgImage)
    }

    /// 卡片 sheet：与弹窗一致，按当前可见凭证集合一次计算统一布局并经环境下发（同一帧所有卡同一 M / x）。
    @MainActor
    private func sheetLayout(states: [KeyUsageState]) -> MinimalAliasLayout {
        MinimalAliasLayout.adaptiveLayout(states: states, now: now)
    }

    @MainActor
    private func renderedSheet(
        states: [KeyUsageState],
        colorScheme: ColorScheme,
        height: CGFloat,
        layout: MinimalAliasLayout? = nil
    ) -> some View {
        let renderDate = now
        let resolvedLayout = layout ?? sheetLayout(states: states)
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
        .environment(\.minimalAliasLayout, resolvedLayout)
    }

    @MainActor
    private func renderedBalanceSheet(
        states: [KeyUsageState],
        colorScheme: ColorScheme,
        height: CGFloat
    ) -> some View {
        let renderDate = now
        // 余额 / 积分 sheet 为纯余额 → 弹窗布局回退现状常数（M=83、x=128），别名槽不额外封顶。
        let resolvedLayout = MinimalAliasLayout.adaptiveLayout(states: states, now: now)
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
        .environment(\.minimalAliasLayout, resolvedLayout)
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

    private var balanceContentYRange: Range<Int> {
        Int(6 * scale)..<Int(26 * scale)
    }

    /// 总额像素包围盒：固定窗口（logo 右侧到卡片右缘）内的绿色像素，与别名自然宽无关。
    private func amountBounds(
        in bitmap: NSBitmapImageRep
    ) throws -> (minX: CGFloat, maxX: CGFloat, minY: CGFloat, maxY: CGFloat) {
        try greenPixelBounds(
            in: bitmap,
            xRange: Int((Spec.aliasStartPt - 2) * scale)..<Int((Spec.cardWidth - 4) * scale),
            yRange: balanceContentYRange
        )
    }

    /// 构成小字像素包围盒：只扫「总额绿色墨迹右缘 + 2pt」以右的区域，避开总额框右侧的
    /// 字形侧距 / 抗锯齿余量（它们不属于构成）；区域内无墨时返回 nil。
    /// 构成一旦压到总额上，扫描起点即有墨，「净距 ≥ 8pt」的断言随即失败（不空洞）。
    private func compositionBoundsIfPresent(
        in bitmap: NSBitmapImageRep,
        amountMaxX: CGFloat
    ) -> (minX: CGFloat, maxX: CGFloat, minY: CGFloat, maxY: CGFloat)? {
        let startX = Int(amountMaxX) + Int(2 * scale)
        let endX = Int((Spec.cardWidth - 4) * scale)
        guard startX < endX else { return nil }
        return contentBoundsIfPresent(
            in: bitmap,
            xRange: startX..<endX,
            yRange: balanceContentYRange
        )
    }

    /// 固定窗口「别名起点 − 2pt .. 总额左缘 − 1px」内的最右墨迹（px 右缘）。
    /// 窗口右端紧贴总额左缘：别名一旦逼近总额，「右缘 + 2pt ≤ 总额左缘」的断言即失败（不空洞）。
    private func aliasWindowRightEdge(
        in bitmap: NSBitmapImageRep,
        groupLeft: CGFloat
    ) throws -> CGFloat {
        let startX = Int((Spec.aliasStartPt - 2) * scale)
        let endX = max(startX + 1, Int(groupLeft) - 1)
        return try contentBounds(
            in: bitmap,
            xRange: startX..<endX,
            yRange: balanceContentYRange
        ).maxX
    }

    /// 与基线逐像素求差，返回 `xRange` 内最右侧差异像素的右缘（px）；无差异时返回 0。
    private func rightmostDifferingPixelEdge(
        in bitmap: NSBitmapImageRep,
        comparedTo baseline: NSBitmapImageRep,
        xRange: Range<Int>,
        yRange: Range<Int>
    ) -> Int {
        var maxDiffX = -1
        for y in yRange where y < bitmap.pixelsHigh && y < baseline.pixelsHigh {
            for x in xRange
            where x < bitmap.pixelsWide && x < baseline.pixelsWide
                && colorDistance(rgb(bitmap, x: x, y: y), rgb(baseline, x: x, y: y)) > 0.02 {
                maxDiffX = max(maxDiffX, x)
            }
        }
        return maxDiffX + 1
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
        /// 图标墨迹包围盒左上角（px）。
        let minX: Int
        let minY: Int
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
        return IconRegionStats(
            pixelCount: count,
            widthPt: widthPt,
            heightPt: heightPt,
            minX: minX,
            minY: minY
        )
    }

    /// 像素点（卡片坐标，pt）周围 3×3px 邻域内是否有墨。
    private func hasInk(
        in bitmap: NSBitmapImageRep,
        xPt: CGFloat,
        yPt: CGFloat
    ) -> Bool {
        let background = rgb(bitmap, x: 0, y: 0)
        let centerX = Int(xPt * scale)
        let centerY = Int(yPt * scale)
        for y in (centerY - 1)...(centerY + 1) where y >= 0 && y < bitmap.pixelsHigh {
            for x in (centerX - 1)...(centerX + 1) where x >= 0 && x < bitmap.pixelsWide {
                if colorDistance(rgb(bitmap, x: x, y: y), background) > 0.04 {
                    return true
                }
            }
        }
        return false
    }

    /// 自绘「7」日历页点采样（图标框坐标，12×12）：斜笔画中心线三点必须有墨，
    /// 日历框内三处对照点必须无墨。只画外框 / 表头线（抹掉「7」笔画）时斜笔画三点无墨。
    /// 图标框原点由墨迹包围盒左上角反推（日历外框左缘 / 装订线顶端的墨迹起点）。
    private func weekCalendarSevenStroke(
        in bitmap: NSBitmapImageRep,
        stats: IconRegionStats
    ) -> (inkedPoints: Int, clearPoints: Int) {
        let originX = CGFloat(stats.minX) / scale - Spec.weekCalendarInkOriginX
        let originY = CGFloat(stats.minY) / scale - Spec.weekCalendarInkOriginY
        let strokePoints: [(x: CGFloat, y: CGFloat)] = [(7.375, 6.75), (6.95, 7.6), (6.525, 8.45)]
        let clearPoints: [(x: CGFloat, y: CGFloat)] = [(3.2, 7.6), (8.8, 7.6), (4.5, 8.8)]
        let inked = strokePoints.filter {
            hasInk(in: bitmap, xPt: originX + $0.x, yPt: originY + $0.y)
        }.count
        let clear = clearPoints.filter {
            !hasInk(in: bitmap, xPt: originX + $0.x, yPt: originY + $0.y)
        }.count
        return (inked, clear)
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

    /// 两图逐像素差异数（RGB 通道最大差 > threshold 记为差异）。
    private func differingPixelCount(
        in bitmap: NSBitmapImageRep,
        comparedTo baseline: NSBitmapImageRep,
        threshold: CGFloat
    ) -> Int {
        guard bitmap.pixelsWide == baseline.pixelsWide,
              bitmap.pixelsHigh == baseline.pixelsHigh else {
            return Int.max
        }
        var count = 0
        for y in 0..<bitmap.pixelsHigh {
            for x in 0..<bitmap.pixelsWide
            where colorDistance(rgb(bitmap, x: x, y: y), rgb(baseline, x: x, y: y)) > threshold {
                count += 1
            }
        }
        return count
    }

    private func barRuns(
        in bitmap: NSBitmapImageRep,
        expectedColumns: Int
    ) throws -> [(start: Int, end: Int)] {
        try barRuns(
            in: bitmap,
            expectedColumns: expectedColumns,
            expectedWidthPt: Spec.progressWidth(for: expectedColumns)
        )
    }

    /// 按预期列宽（pt）识别进度条像素段：第 n 列列宽由调用方按列宽公式给出（自适应 / 回退现状）。
    private func barRuns(
        in bitmap: NSBitmapImageRep,
        expectedColumns: Int,
        expectedWidthPt: CGFloat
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
            let expectedBarWidthPx = Int(expectedWidthPt * scale)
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
        guard let bounds = contentBoundsIfPresent(in: bitmap, xRange: xRange, yRange: yRange) else {
            throw NSError(
                domain: "MinimalUsageCardRenderingTests",
                code: 4,
                userInfo: [NSLocalizedDescriptionKey: "应能识别内容像素"]
            )
        }
        return bounds
    }

    /// 与 `contentBounds` 同口径，但区域内无墨时返回 nil（用于断言「该区域必须为空」）。
    private func contentBoundsIfPresent(
        in bitmap: NSBitmapImageRep,
        xRange: Range<Int>,
        yRange: Range<Int>
    ) -> (minX: CGFloat, maxX: CGFloat, minY: CGFloat, maxY: CGFloat)? {
        guard !xRange.isEmpty else { return nil }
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
        guard maxX >= 0 else { return nil }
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

    private func deepseekMetrics(
        balance: Decimal = Decimal(string: "12.40") ?? 0,
        toppedUp: Decimal = 10,
        granted: Decimal = Decimal(string: "2.40") ?? 0
    ) -> [NormalizedUsageMetric] {
        [
            balanceMetric(
                label: "余额",
                value: balance,
                currencyCode: "CNY"
            ),
            valueMetric(
                id: "toppedUpBalance",
                label: "充值余额",
                value: toppedUp
            ),
            valueMetric(
                id: "grantedBalance",
                label: "赠金余额",
                value: granted
            )
        ]
    }

    private func decimal(_ text: String) -> Decimal {
        Decimal(string: text) ?? 0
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
