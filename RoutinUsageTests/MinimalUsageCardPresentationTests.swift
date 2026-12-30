import XCTest
@testable import RoutinUsage

final class MinimalUsageCardPresentationTests: XCTestCase {
    func test密度新增极简第三档且保持旧值编解码兼容() throws {
        XCTAssertEqual(UsageCardDensity.minimal.rawValue, "minimal")
        XCTAssertEqual(UsageCardDensity.minimal.title, "极简")
        XCTAssertEqual(UsageCardDensity.compact.title, "简洁")
        XCTAssertEqual(UsageCardDensity.full.title, "完整")
        XCTAssertEqual(UsageCardDensity.allCases.count, 3)
        XCTAssertTrue(UsageCardDensity.allCases.contains(.minimal))
        XCTAssertEqual(UsageCardDensity.allCases, [.minimal, .compact, .full])

        let encoded = try JSONEncoder().encode(UsageCardDensity.minimal)
        XCTAssertEqual(String(data: encoded, encoding: .utf8), "\"minimal\"")
        XCTAssertEqual(
            try JSONDecoder().decode(UsageCardDensity.self, from: encoded),
            .minimal
        )
        XCTAssertEqual(UsageCardDensity(rawValue: "compact"), .compact)
        XCTAssertEqual(UsageCardDensity(rawValue: "full"), .full)
        XCTAssertNil(UsageCardDensity(rawValue: "dense"))
    }

    func test分段顺序改为极简简洁完整并覆盖点击拖拽与键盘映射() {
        XCTAssertEqual(UsageCardDensity.displayOrder, [.minimal, .compact, .full])
        XCTAssertEqual(UsageCardDensity.displayOrder.map(\.title), ["极简", "简洁", "完整"])
        XCTAssertEqual(UsageCardDensity.displayIndex(of: .minimal), 0)
        XCTAssertEqual(UsageCardDensity.displayIndex(of: .compact), 1)
        XCTAssertEqual(UsageCardDensity.displayIndex(of: .full), 2)
        XCTAssertEqual(UsageCardDensity.density(atDisplayIndex: 0), .minimal)
        XCTAssertEqual(UsageCardDensity.density(atDisplayIndex: 1), .compact)
        XCTAssertEqual(UsageCardDensity.density(atDisplayIndex: 2), .full)
        XCTAssertEqual(UsageCardDensity.density(atDisplayIndex: -3), .minimal)
        XCTAssertEqual(UsageCardDensity.density(atDisplayIndex: 9), .full)

        // 点击、键盘左右方向键与辅助功能增减统一按展示顺序步进并在两端夹取。
        XCTAssertEqual(UsageCardDensity.minimal.stepped(by: 1), .compact)
        XCTAssertEqual(UsageCardDensity.compact.stepped(by: -1), .minimal)
        XCTAssertEqual(UsageCardDensity.compact.stepped(by: 1), .full)
        XCTAssertEqual(UsageCardDensity.minimal.stepped(by: -1), .minimal)
        XCTAssertEqual(UsageCardDensity.full.stepped(by: 1), .full)
        XCTAssertEqual(UsageCardDensity.minimal.cycled(), .compact)
        XCTAssertEqual(UsageCardDensity.compact.cycled(), .full)
        XCTAssertEqual(UsageCardDensity.full.cycled(), .minimal)

        // 拖拽时指示器与图标高亮按 segmentWidth 线性插值，越界夹在轨道内。
        let segmentWidth: CGFloat = 27
        XCTAssertEqual(
            UsageCardDensity.displayedIndex(
                selectedIndex: 0,
                translation: 0,
                segmentWidth: segmentWidth
            ),
            0
        )
        XCTAssertEqual(
            UsageCardDensity.displayedIndex(
                selectedIndex: 0,
                translation: segmentWidth,
                segmentWidth: segmentWidth
            ),
            1
        )
        XCTAssertEqual(
            UsageCardDensity.displayedIndex(
                selectedIndex: 2,
                translation: -2 * segmentWidth,
                segmentWidth: segmentWidth
            ),
            0
        )
        XCTAssertEqual(
            UsageCardDensity.displayedIndex(
                selectedIndex: 0,
                translation: -segmentWidth,
                segmentWidth: segmentWidth
            ),
            0
        )
        XCTAssertEqual(
            UsageCardDensity.displayedIndex(
                selectedIndex: 1,
                translation: 0.4 * segmentWidth,
                segmentWidth: segmentWidth
            ),
            1
        )
        XCTAssertEqual(
            UsageCardDensity.displayedIndex(
                selectedIndex: 1,
                translation: 0.6 * segmentWidth,
                segmentWidth: segmentWidth
            ),
            2
        )

        // 松手落点按预测终点位移取整并夹取，再映射回对应档位。
        XCTAssertEqual(
            UsageCardDensity.dragTargetIndex(
                selectedIndex: 0,
                projectedTranslation: segmentWidth * 1.4,
                segmentWidth: segmentWidth
            ),
            1
        )
        XCTAssertEqual(
            UsageCardDensity.dragTargetIndex(
                selectedIndex: 1,
                projectedTranslation: -segmentWidth * 0.4,
                segmentWidth: segmentWidth
            ),
            1
        )
        XCTAssertEqual(
            UsageCardDensity.dragTargetIndex(
                selectedIndex: 2,
                projectedTranslation: segmentWidth * 5,
                segmentWidth: segmentWidth
            ),
            2
        )
        XCTAssertEqual(
            UsageCardDensity.dragTargetIndex(
                selectedIndex: 0,
                projectedTranslation: -segmentWidth * 5,
                segmentWidth: segmentWidth
            ),
            0
        )
        let target = UsageCardDensity.dragTargetIndex(
            selectedIndex: 0,
            projectedTranslation: segmentWidth,
            segmentWidth: segmentWidth
        )
        XCTAssertEqual(UsageCardDensity.density(atDisplayIndex: target), .compact)
    }

    func test极简单行布局度量满足32pt与右对齐等长列约束() throws {
        XCTAssertEqual(MinimalUsageCardMetrics.cardHeight, 32, accuracy: 0.01)
        XCTAssertEqual(
            MinimalUsageCardMetrics.cardContentHeight
                + MinimalUsageCardMetrics.cardVerticalPadding * 2,
            32,
            accuracy: 0.01
        )
        XCTAssertEqual(
            MinimalUsageCardMetrics.columnTopHeight
                + MinimalUsageCardMetrics.columnTopSpacing
                + MinimalUsageCardMetrics.barHeight,
            MinimalUsageCardMetrics.cardContentHeight,
            accuracy: 0.01
        )
        XCTAssertEqual(MinimalUsageCardMetrics.barHeight, 5)
        // logo 透明热区 ≥24pt，外扩由负 padding 抵消，视觉头像尺寸与布局仍为 18pt。
        XCTAssertGreaterThanOrEqual(MinimalUsageCardMetrics.logoHitTargetSize, 24)
        XCTAssertLessThanOrEqual(MinimalUsageCardMetrics.logoHitTargetSize, 28)
        XCTAssertEqual(MinimalUsageCardMetrics.avatarSize, 18, accuracy: 0.01)
        XCTAssertEqual(
            MinimalUsageCardMetrics.logoHitTargetSize
                - MinimalUsageCardMetrics.logoHitExpansion * 2,
            MinimalUsageCardMetrics.avatarSize,
            accuracy: 0.01
        )
        XCTAssertEqual(MinimalUsageCardMetrics.logoHitExpansion, 3, accuracy: 0.01)

        // 右侧距卡片边 12–14pt，不顶右边框；进度区固定三列总宽 272pt（3×84 + 2×10），列距 10pt。
        XCTAssertGreaterThanOrEqual(MinimalUsageCardMetrics.cardHorizontalPadding, 12)
        XCTAssertLessThanOrEqual(MinimalUsageCardMetrics.cardHorizontalPadding, 14)
        XCTAssertEqual(MinimalUsageCardMetrics.cardHorizontalPadding, 12, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.columnWidth, 84, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.columnSpacing, 10, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.progressGroupWidth, 272, accuracy: 0.01)
        // 1/2/3 列进度条都占满三列总宽 272pt：1 列 272、2 列各 131、3 列各 84。
        XCTAssertEqual(MinimalUsageCardMetrics.progressColumnWidth(for: 1), 272, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.progressColumnWidth(for: 2), 131, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.progressColumnWidth(for: 3), 84, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.progressColumnWidth(for: 0), 0, accuracy: 0.01)
        // 紧凑数值列（NewAPI 4 列）保持 54pt，避免 4×84 挤掉左侧身份区。
        XCTAssertEqual(MinimalUsageCardMetrics.valueColumnWidth, 54, accuracy: 0.01)
        // P2 左右组最小间距固定为 1pt（非自引用对比）。
        XCTAssertEqual(MinimalUsageCardMetrics.periodMinimumGap, 1, accuracy: 0.01)

        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "MinimalUsageCardView.swift"
        ])
        // 左侧 logo + 别名占剩余宽度，右侧用量区整体右对齐；
        // 余额/积分内容走独立居中 overlay，不挤占进度区几何。
        XCTAssertTrue(source.contains(
            "HStack(alignment: .center, spacing: MinimalUsageCardMetrics.headerContentSpacing)"
        ))
        XCTAssertTrue(source.contains(
            "HStack(alignment: .center, spacing: MinimalUsageCardMetrics.headerSpacing)"
        ))
        XCTAssertTrue(source.contains(
            ".frame(maxWidth: .infinity, alignment: .leading)"
        ))
        XCTAssertTrue(source.contains("contentRow"))
        XCTAssertTrue(source.contains(".layoutPriority(1)"))
        XCTAssertTrue(source.contains("if let balance = balanceContent"))
        XCTAssertTrue(source.contains(
            ".padding(.horizontal, MinimalUsageCardMetrics.cardHorizontalPadding)"
        ))
        // 透明热区 24pt 与负 padding 抵消同时存在，头像视觉仍调用 18pt 尺寸。
        XCTAssertTrue(source.contains("private var logoHitContent: some View"))
        XCTAssertTrue(source.contains(
            "width: MinimalUsageCardMetrics.logoHitTargetSize"
        ))
        XCTAssertTrue(source.contains(
            "height: MinimalUsageCardMetrics.logoHitTargetSize"
        ))
        XCTAssertTrue(source.contains(".contentShape(Rectangle())"))
        XCTAssertTrue(source.contains(
            ".padding(-MinimalUsageCardMetrics.logoHitExpansion)"
        ))
        let logoHit = try XCTUnwrap(
            source.range(of: "private var logoHitContent: some View")
        )
        let logoHitSlice = source[logoHit.lowerBound...]
        XCTAssertTrue(logoHitSlice.contains("logoAvatar"))
        XCTAssertTrue(source.contains(
            "size: MinimalUsageCardMetrics.avatarSize"
        ))
        // 不再使用定宽名称列或头部总宽来对齐用量列，别名按可用宽度自然占用。
        XCTAssertFalse(source.contains("nameWidth"))
        XCTAssertFalse(source.contains("headerWidth"))
        XCTAssertFalse(source.contains(
            ".frame(width: MinimalUsageCardMetrics.nameWidth"
        ))
        // 所有窗口列统一走 MinimalWindowColumnsRow：回退现状时 1/2/3 列进度条按三列总宽 272pt 分配
        // （272/131/84）；自适应时按弹窗下发的 progressGroupWidth（remaining = 355 − M）均分。
        XCTAssertTrue(source.contains("struct MinimalWindowColumnsRow: View"))
        XCTAssertTrue(source.contains("frame(width: preferredWidth, alignment: .leading)"))
        XCTAssertTrue(source.contains(
            "HStack(alignment: .center, spacing: MinimalUsageCardMetrics.columnSpacing)"
        ))
        XCTAssertTrue(source.contains(
            ".fixedSize(horizontal: true, vertical: false)"
        ))
        XCTAssertTrue(source.contains(
            "var progressWidth: CGFloat = MinimalUsageCardMetrics.columnWidth"
        ))
        XCTAssertTrue(source.contains(
            "var progressGroupWidth: CGFloat = MinimalUsageCardMetrics.progressGroupWidth"
        ))
        XCTAssertTrue(source.contains(
            "MinimalWindowColumn(column: column, progressWidth: progressColumnWidth)"
        ))
        XCTAssertFalse(source.contains("expandsHorizontally"))
        XCTAssertFalse(source.contains("expandsSingleColumn"))
        XCTAssertFalse(source.contains("isSingleProgressColumn"))
        XCTAssertFalse(source.contains("MinimalSingleProgressRow"))
        XCTAssertTrue(source.contains("MinimalWindowColumnsRow(columns: columns)"))
        XCTAssertTrue(source.contains("progressGroupWidth: aliasLayout.progressGroupWidth"))
        let multiRowStart = try XCTUnwrap(
            source.range(of: "struct MinimalWindowColumnsRow: View")
        ).lowerBound
        let multiRowEnd = try XCTUnwrap(
            source.range(of: "struct MinimalWindowColumn: View")
        ).lowerBound
        let multiRowSource = source[multiRowStart..<multiRowEnd]
        XCTAssertTrue(multiRowSource.contains("progressCount"))
        XCTAssertTrue(multiRowSource.contains(
            "MinimalUsageCardMetrics.progressColumnWidth("
        ))
        XCTAssertTrue(multiRowSource.contains("groupWidth: progressGroupWidth"))
        XCTAssertTrue(multiRowSource.contains(
            "MinimalWindowColumn(column: column, progressWidth: progressColumnWidth)"
        ))
        XCTAssertTrue(multiRowSource.contains(".fixedSize(horizontal: true, vertical: false)"))
        XCTAssertFalse(multiRowSource.contains("maxWidth: .infinity"))
        XCTAssertFalse(multiRowSource.contains("expandsHorizontally"))
        let columnStart = try XCTUnwrap(
            source.range(of: "struct MinimalWindowColumn: View")
        ).lowerBound
        let balanceRowStart = try XCTUnwrap(
            source.range(of: "struct MinimalBalanceAmountText: View")
        ).lowerBound
        let multiColumnSource = source[columnStart..<balanceRowStart]
        XCTAssertTrue(multiColumnSource.contains("UsageMetricProgressBar("))
        XCTAssertTrue(multiColumnSource.contains("progressWidth"))
        XCTAssertTrue(multiColumnSource.contains(".accessibilityElement(children: .ignore)"))
        XCTAssertTrue(multiColumnSource.contains(
            "MinimalUsageCardPresentation.columnAccessibilityLabel(column)"
        ))
        XCTAssertTrue(multiColumnSource.contains(".accessibilityLabel(accessibilityLabel)"))
        XCTAssertTrue(multiColumnSource.contains(".help(column.period.helpText)"))
        XCTAssertFalse(source.contains("statusDot"))
        XCTAssertFalse(source.contains("statusDotSize"))
        // 列内：P2 顶行「左簇（图标 + 百分比）… 右侧去『剩』时间」，下方进度条。
        XCTAssertTrue(source.contains("periodClusterSpacing"))
        XCTAssertTrue(source.contains("percentText"))
        XCTAssertTrue(source.contains("MinimalPeriodLeadingView"))
        XCTAssertTrue(source.contains(".help(column.period.helpText)"))
        XCTAssertTrue(source.contains("height: MinimalUsageCardMetrics.barHeight"))
        let progressColumn = try XCTUnwrap(
            source.range(of: "private var progressColumn: some View")
        )
        let progressSlice = source[progressColumn.lowerBound...]
        let resetIndex = try XCTUnwrap(
            progressSlice.range(of: "if let resetText = column.resetText")
        ).lowerBound
        let barIndex = try XCTUnwrap(
            progressSlice.range(of: "UsageMetricProgressBar(")
        ).lowerBound
        XCTAssertTrue(resetIndex < barIndex)
        // 余额/积分型：总额在卡片内容区水平居中，构成小字贴右下角并整体右对齐。
        let balanceRow = try XCTUnwrap(
            source.range(of: "struct MinimalBalanceAmountText: View")
        )
        let compositionView = try XCTUnwrap(
            source.range(of: "struct MinimalBalanceCompositionText: View")
        )
        XCTAssertTrue(source.contains("if let balance = balanceContent"))
        XCTAssertTrue(source.contains("MinimalBalanceAmountText(model: balance)"))
        XCTAssertTrue(source.contains("MinimalBalanceCompositionText(text: compositionText)"))
        XCTAssertTrue(source.contains("if let compositionText = balance.compositionText"))
        // 总额 / 构成都不再用「铺满 + 居中/左对齐」的 frame 排布，位置由布局决定。
        XCTAssertFalse(source.contains("frame(maxWidth: .infinity, alignment: .center)"))
        let amountSlice = source[balanceRow.lowerBound..<compositionView.lowerBound]
        XCTAssertFalse(amountSlice.contains("frame(maxWidth: .infinity"))
        // 总额与构成各自合并为一个可访问元素，并都提供完整信息（.help）。
        XCTAssertTrue(amountSlice.contains(".help(model.exactAmountText)"))
        XCTAssertTrue(amountSlice.contains(".accessibilityElement(children: .ignore)"))
        XCTAssertTrue(amountSlice.contains("余额 \\(model.exactAmountText)"))
        let compositionSlice = source[compositionView.lowerBound...]
        XCTAssertTrue(compositionSlice.contains(".help(text)"))
        XCTAssertTrue(compositionSlice.contains(".accessibilityElement(children: .ignore)"))
        XCTAssertTrue(compositionSlice.contains(".accessibilityLabel(text)"))
        XCTAssertTrue(compositionSlice.contains(".truncationMode(.tail)"))
        // 余额态由 MinimalBalanceHeaderLayout 让身份区、总额与构成协商宽度：
        // 总额按自然宽度居中（过宽时压缩并保持居中），别名可用宽 = 总额左缘 − 间距，
        // 构成可用宽 = 总额右缘 + 间距 → 内容区右缘并贴右下角；别名最小保留宽固定 64pt。
        XCTAssertEqual(MinimalUsageCardMetrics.balanceAliasMinimumWidth, 64, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.balanceCompositionSpacing, 10, accuracy: 0.01)
        XCTAssertTrue(source.contains("MinimalBalanceHeaderLayout("))
        XCTAssertTrue(source.contains("MinimalUsageCardMetrics.balanceAliasMinimumWidth"))
        XCTAssertTrue(source.contains("MinimalUsageCardMetrics.balanceCompositionSpacing"))
        let balanceLayoutStart = try XCTUnwrap(
            source.range(of: "struct MinimalBalanceHeaderLayout: Layout")
        ).lowerBound
        let balanceLayoutSource = source[balanceLayoutStart..<balanceRow.lowerBound]
        XCTAssertTrue(balanceLayoutSource.contains("amount.sizeThatFits("))
        XCTAssertTrue(balanceLayoutSource.contains("minimumHeaderWidth"))
        XCTAssertTrue(balanceLayoutSource.contains("compositionSpacing"))
        XCTAssertTrue(balanceLayoutSource.contains("header.place("))
        XCTAssertTrue(balanceLayoutSource.contains("amount.place("))
        XCTAssertTrue(balanceLayoutSource.contains("composition.place("))
        XCTAssertTrue(balanceLayoutSource.contains("anchor: .bottomTrailing"))
        // 余额态下 contentRow 只处理窗口列（余额态走居中布局，不会进入右侧用量区）。
        let contentRowStart = try XCTUnwrap(
            source.range(of: "private var contentRow: some View")
        ).lowerBound
        let contentRowEnd = try XCTUnwrap(
            source.range(of: "private var logoButton: some View")
        ).lowerBound
        let contentRowSource = source[contentRowStart..<contentRowEnd]
        XCTAssertTrue(contentRowSource.contains("case let .windows(columns) = content"))
    }

    func test极简CommandCode在窗口指标存在时展示三列且缺失时退回月度() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let creditProgress = progressMetric(
            id: "credit-progress",
            label: "月",
            percent: 50,
            windowEnd: now.addingTimeInterval(20 * 86400)
        )
        let fiveHour = progressMetric(
            id: "five-hour",
            label: "5 小时",
            percent: 25,
            windowEnd: now.addingTimeInterval(2 * 3600)
        )
        let weekly = progressMetric(
            id: "weekly",
            label: "周",
            percent: 40,
            windowEnd: now.addingTimeInterval(5 * 86400)
        )

        let full = MinimalUsageCardPresentation.content(
            providerID: .commandCode,
            metadata: [:],
            metrics: [creditProgress, fiveHour, weekly],
            now: now
        )
        guard case let .windows(fullColumns) = full else {
            return XCTFail("CommandCode 带窗口指标时应展示三列")
        }
        XCTAssertEqual(fullColumns.map(\.id), ["five-hour", "weekly", "credit-progress"])
        XCTAssertEqual(fullColumns.map(\.title), ["5h", "周", "月"])
        XCTAssertEqual(fullColumns[0].resetText, "2h")

        let monthlyOnly = MinimalUsageCardPresentation.content(
            providerID: .commandCode,
            metadata: [:],
            metrics: [creditProgress],
            now: now
        )
        guard case let .windows(monthColumns) = monthlyOnly else {
            return XCTFail("无窗口指标时应退回月度列")
        }
        XCTAssertEqual(monthColumns.map(\.id), ["credit-progress"])
        XCTAssertEqual(monthColumns.map(\.title), ["月"])
    }

    func test极简列选择复用简洁清单并按指标数展开() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let fiveHour = progressMetric(
            id: "five-hour",
            label: "5 小时用量",
            percent: 68,
            windowEnd: now.addingTimeInterval((2 * 60 + 13) * 60)
        )
        let weekly = progressMetric(
            id: "weekly",
            label: "每周用量",
            percent: 12,
            windowEnd: now.addingTimeInterval((4 * 24 + 2) * 3600)
        )
        let glm = MinimalUsageCardPresentation.content(
            providerID: .glm,
            metadata: [:],
            metrics: [
                progressMetric(id: "zcode-mcp", label: "MCP 调用", percent: 34, windowEnd: nil),
                fiveHour,
                weekly
            ],
            now: now
        )
        guard case let .windows(glmColumns) = glm else {
            return XCTFail("GLM 应渲染为窗口列")
        }
        XCTAssertEqual(glmColumns.map(\.id), ["five-hour", "weekly"])
        XCTAssertEqual(glmColumns.map(\.title), ["5h", "周"])
        XCTAssertEqual(glmColumns[0].resetText, "2h13m")
        XCTAssertEqual(glmColumns[1].resetText, "4d02h")

        let volcengine = MinimalUsageCardPresentation.content(
            providerID: .volcengine,
            metadata: [:],
            metrics: [
                progressMetric(id: "fiveHour", label: "近 5 小时", percent: 45, windowEnd: now.addingTimeInterval(3600)),
                progressMetric(id: "weekly", label: "周", percent: 60, windowEnd: now.addingTimeInterval(2 * 86400)),
                progressMetric(id: "monthly", label: "月", percent: 30, windowEnd: now.addingTimeInterval(18 * 86400))
            ],
            now: now
        )
        guard case let .windows(volcColumns) = volcengine else {
            return XCTFail("火山三窗口应渲染为三列")
        }
        XCTAssertEqual(volcColumns.map(\.title), ["5h", "周", "月"])
        XCTAssertEqual(volcColumns.count, 3)

        let stepfun = MinimalUsageCardPresentation.content(
            providerID: .stepfun,
            metadata: ["usageKind": "plan"],
            metrics: [
                progressMetric(
                    id: "plan-total",
                    label: "本月额度",
                    percent: 38,
                    windowEnd: now.addingTimeInterval(12 * 86400)
                ),
                progressMetric(
                    id: "bonus-bonus",
                    label: "加油包额度",
                    percent: 50,
                    windowEnd: now.addingTimeInterval(18 * 86400)
                ),
                NormalizedUsageMetric(
                    id: "plan-status",
                    label: "订阅状态",
                    value: 1,
                    unit: .boolean,
                    presentation: .status,
                    semantic: .status,
                    healthState: .normal
                )
            ],
            now: now
        )
        guard case let .windows(stepColumns) = stepfun else {
            return XCTFail("阶跃套餐应渲染为窗口列")
        }
        XCTAssertEqual(stepColumns.map(\.id), ["plan-total", "bonus-bonus"])
        XCTAssertEqual(stepColumns.map(\.title), ["月", "加油"])
    }

    func test极简窗口列隐藏不展示的倒计时行() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let xiaomi = MinimalUsageCardPresentation.content(
            providerID: .xiaomi,
            metadata: ["usageKind": "plan"],
            metrics: [
                progressMetric(
                    id: "plan-total",
                    label: "套餐总量",
                    percent: 38,
                    windowEnd: now.addingTimeInterval(12 * 86400)
                )
            ],
            now: now
        )
        guard case let .windows(xiaomiColumns) = xiaomi else {
            return XCTFail("小米套餐应渲染为单列")
        }
        XCTAssertEqual(xiaomiColumns.map(\.title), ["月"])
        XCTAssertNil(xiaomiColumns[0].resetText)

        let noWindowEnd = MinimalUsageCardPresentation.content(
            providerID: .glm,
            metadata: [:],
            metrics: [progressMetric(id: "five-hour", label: "5 小时用量", percent: 10, windowEnd: nil)],
            now: now
        )
        guard case let .windows(glmNoEndColumns) = noWindowEnd else {
            return XCTFail("窗口列仍应存在")
        }
        XCTAssertNil(glmNoEndColumns[0].resetText)
    }

    func test极简余额变体复用构成口径并输出余额大字() {
        let balance = NormalizedUsageMetric(
            id: "balance",
            label: "余额",
            value: Decimal(string: "12.40"),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "CNY",
            healthState: .normal
        )
        let deepseek = MinimalUsageCardPresentation.content(
            providerID: .deepseek,
            metadata: [:],
            metrics: [
                balance,
                NormalizedUsageMetric(
                    id: "grantedBalance",
                    label: "赠金余额",
                    value: Decimal(string: "2.40"),
                    unit: .currency,
                    presentation: .value,
                    semantic: .value,
                    currencyCode: "CNY",
                    healthState: .normal
                ),
                NormalizedUsageMetric(
                    id: "toppedUpBalance",
                    label: "充值余额",
                    value: 10,
                    unit: .currency,
                    presentation: .value,
                    semantic: .value,
                    currencyCode: "CNY",
                    healthState: .normal
                ),
                NormalizedUsageMetric(
                    id: "availability",
                    label: "账户状态",
                    value: 1,
                    unit: .boolean,
                    presentation: .status,
                    semantic: .status,
                    healthState: .normal
                )
            ],
            now: .now
        )
        guard case let .balance(deepseekBalance) = deepseek else {
            return XCTFail("DeepSeek 应为余额行")
        }
        XCTAssertEqual(deepseekBalance.amountText, "¥12.40")
        XCTAssertEqual(deepseekBalance.compositionText, "充值 ¥10.00 / 赠金 ¥2.40")
        XCTAssertEqual(
            MinimalUsageCardPresentation.accessibilityLabel(
                displayName: "DeepSeek",
                hasSnapshot: true,
                content: deepseek
            ),
            "DeepSeek，余额 ¥12.40，充值 ¥10.00 / 赠金 ¥2.40"
        )

        let minimax = MinimalUsageCardPresentation.content(
            providerID: .minimax,
            metadata: ["usageKind": "api"],
            metrics: [
                balance,
                NormalizedUsageMetric(
                    id: "cashBalance",
                    label: "现金余额",
                    value: 100,
                    unit: .currency,
                    presentation: .value,
                    semantic: .value,
                    currencyCode: "CNY",
                    healthState: .normal
                ),
                NormalizedUsageMetric(
                    id: "voucherBalance",
                    label: "代金券",
                    value: Decimal(string: "28.40"),
                    unit: .currency,
                    presentation: .value,
                    semantic: .value,
                    currencyCode: "CNY",
                    healthState: .normal
                )
            ],
            now: .now
        )
        guard case let .balance(minimaxBalance) = minimax else {
            return XCTFail("MiniMax 按量应为余额行")
        }
        XCTAssertEqual(minimaxBalance.amountText, "¥12.40")
        XCTAssertEqual(minimaxBalance.compositionText, "现金 ¥100.00 / 代金券 ¥28.40")
    }

    func test极简聚合型窗口列不渲染余额且未开通回退余额行() throws {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let balance = NormalizedUsageMetric(
            id: "balance",
            label: "可用余额",
            value: Decimal(string: "1.20"),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "USD",
            healthState: .normal
        )
        let aggregate = MinimalUsageCardPresentation.content(
            providerID: .opendesign,
            metadata: [:],
            metrics: [
                progressMetric(
                    id: "five-hour",
                    label: "5 小时用量",
                    percent: 2,
                    windowEnd: now.addingTimeInterval((1 * 60 + 58) * 60)
                ),
                progressMetric(
                    id: "weekly",
                    label: "每周用量",
                    percent: 7,
                    windowEnd: now.addingTimeInterval((6 * 24 + 11) * 3600)
                ),
                balance
            ],
            now: now
        )
        guard case let .windows(openColumns) = aggregate else {
            return XCTFail("OpenDesign 聚合型应渲染窗口列")
        }
        XCTAssertEqual(openColumns.map(\.id), ["five-hour", "weekly"])
        XCTAssertEqual(openColumns.map(\.title), ["5h", "周"])
        XCTAssertEqual(openColumns[0].resetText, "1h58m")
        XCTAssertEqual(openColumns[1].resetText, "6d11h")

        // 聚合型极简卡不渲染行尾余额，无障碍摘要也不含余额。
        let openLabel = MinimalUsageCardPresentation.accessibilityLabel(
            displayName: "OpenDesign",
            hasSnapshot: true,
            content: aggregate
        )
        XCTAssertFalse(openLabel.contains("余额"))
        XCTAssertFalse(openLabel.contains("$"))
        XCTAssertFalse(openLabel.contains("1.20"))
        XCTAssertTrue(openLabel.contains("5 小时"))
        XCTAssertTrue(openLabel.contains("已用 2%"))
        XCTAssertTrue(openLabel.contains("1 小时 58 分钟后重置"))
        XCTAssertTrue(openLabel.contains("周"))
        XCTAssertTrue(openLabel.contains("已用 7%"))
        XCTAssertTrue(openLabel.contains("6 天 11 小时后重置"))

        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "MinimalUsageCardView.swift"
        ])
        XCTAssertFalse(source.contains("TrailingBalance"))
        XCTAssertFalse(source.contains("trailingBalance"))
        XCTAssertFalse(source.contains("trailingBalanceView"))

        let fallback = MinimalUsageCardPresentation.content(
            providerID: .opendesign,
            metadata: [:],
            metrics: [balance],
            now: now
        )
        guard case let .balance(fallbackBalance) = fallback else {
            return XCTFail("未开通应回退余额行")
        }
        XCTAssertEqual(fallbackBalance.amountText, "$1.20")
        XCTAssertNil(fallbackBalance.compositionText)
        let fallbackLabel = MinimalUsageCardPresentation.accessibilityLabel(
            displayName: "OpenDesign",
            hasSnapshot: true,
            content: fallback
        )
        XCTAssertEqual(fallbackLabel, "OpenDesign，余额 $1.20")
    }

    func test极简紧凑倒计时内部格式与P2展示变形矩阵() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        // 现有内部短格式（保持「剩 」前缀，作为展示变形的输入）。
        XCTAssertEqual(
            MinimalUsageCardPresentation.remainingText(
                until: now.addingTimeInterval((2 * 60 + 13) * 60),
                now: now
            ),
            "剩 2h13m"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.remainingText(
                until: now.addingTimeInterval((4 * 24 + 2) * 3600),
                now: now
            ),
            "剩 4d02h"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.remainingText(
                until: now.addingTimeInterval(6 * 86400),
                now: now
            ),
            "剩 6d"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.remainingText(
                until: now.addingTimeInterval(3600),
                now: now
            ),
            "剩 1h"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.remainingText(
                until: now.addingTimeInterval(45 * 60),
                now: now
            ),
            "剩 45m"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.remainingText(
                until: now.addingTimeInterval((2 * 60 + 5) * 60),
                now: now
            ),
            "剩 2h05m"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.remainingText(
                until: now.addingTimeInterval(-60),
                now: now
            ),
            "已结束"
        )
        XCTAssertNil(MinimalUsageCardPresentation.remainingText(until: nil, now: now))

        // P2 展示变形：去「剩」、0d 省略、单值去前导零、复合保留两位小单位。
        let cases: [(legacy: String, display: String)] = [
            ("剩 1h47m", "1h47m"),
            ("剩 5d03h", "5d03h"),
            ("剩 2d02h", "2d02h"),
            ("剩 4h07m", "4h07m"),
            ("剩 03h", "3h"),
            ("剩 0d03h", "3h"),
            ("剩 38m", "38m"),
            ("剩 2d", "2d"),
            ("剩 12d", "12d"),
            ("剩 1h", "1h"),
            ("剩 1h0m", "1h"),
            ("剩 2d00h", "2d"),
            ("剩 1h5m", "1h05m"),
            ("剩 0m", "0m"),
            ("剩 0d0h0m", "0m"),
            ("已结束", "已结束")
        ]
        for item in cases {
            XCTAssertEqual(
                MinimalUsageCardPresentation.displayRemainingText(from: item.legacy),
                item.display,
                "\(item.legacy) 应展示为 \(item.display)"
            )
        }

        // 非「剩 …」、负数与未知输入安全回退原样，不崩溃。
        XCTAssertEqual(MinimalUsageCardPresentation.displayRemainingText(from: "已结束"), "已结束")
        XCTAssertEqual(MinimalUsageCardPresentation.displayRemainingText(from: "剩"), "剩")
        XCTAssertEqual(MinimalUsageCardPresentation.displayRemainingText(from: "剩 "), "剩 ")
        XCTAssertEqual(MinimalUsageCardPresentation.displayRemainingText(from: "剩　"), "剩　")
        XCTAssertEqual(
            MinimalUsageCardPresentation.displayRemainingText(from: "剩余 2h"),
            "剩余 2h"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.displayRemainingText(from: "剩 -1h"),
            "剩 -1h"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.displayRemainingText(from: "剩 abc"),
            "剩 abc"
        )
        XCTAssertEqual(MinimalUsageCardPresentation.displayRemainingText(from: ""), "")
        XCTAssertEqual(
            MinimalUsageCardPresentation.displayRemainingText(from: "剩 2h30"),
            "剩 2h30"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.displayRemainingText(from: "剩 1h2h"),
            "剩 1h2h"
        )

        // 不足 1 分钟保留 1m；到点 / 已过点输出「已结束」；nil 保持 nil。
        XCTAssertEqual(
            MinimalUsageCardPresentation.displayRemainingText(
                until: now.addingTimeInterval(30),
                now: now
            ),
            "1m"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.displayRemainingText(
                until: now,
                now: now
            ),
            "已结束"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.displayRemainingText(
                until: now.addingTimeInterval(-60),
                now: now
            ),
            "已结束"
        )
        XCTAssertNil(
            MinimalUsageCardPresentation.displayRemainingText(until: nil, now: now)
        )
    }

    func test极简P2口语化重置文案与VoiceOver合并标签() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        XCTAssertEqual(MinimalUsageCardPresentation.spokenResetText(from: "4h07m"), "4 小时 7 分钟后重置")
        XCTAssertEqual(MinimalUsageCardPresentation.spokenResetText(from: "5d03h"), "5 天 3 小时后重置")
        XCTAssertEqual(MinimalUsageCardPresentation.spokenResetText(from: "2d"), "2 天后重置")
        XCTAssertEqual(MinimalUsageCardPresentation.spokenResetText(from: "3h"), "3 小时后重置")
        XCTAssertEqual(MinimalUsageCardPresentation.spokenResetText(from: "38m"), "38 分钟后重置")
        XCTAssertEqual(MinimalUsageCardPresentation.spokenResetText(from: "已结束"), "已结束")
        XCTAssertEqual(MinimalUsageCardPresentation.spokenResetText(from: "0m"), "0 分钟后重置")
        XCTAssertNil(MinimalUsageCardPresentation.spokenResetText(from: nil))

        let model = MinimalUsageCardPresentation.content(
            providerID: .glm,
            metadata: [:],
            metrics: [
                progressMetric(
                    id: "five-hour",
                    label: "5 小时用量",
                    percent: 22,
                    windowEnd: now.addingTimeInterval((4 * 60 + 7) * 60)
                )
            ],
            now: now
        )
        guard case let .windows(columns) = model else {
            return XCTFail("应渲染为窗口列")
        }
        let column = columns[0]
        XCTAssertEqual(
            MinimalUsageCardPresentation.columnAccessibilityLabel(column),
            "5 小时，已用 22%，4 小时 7 分钟后重置"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.accessibilityLabel(
                displayName: "GLM",
                hasSnapshot: true,
                content: model
            ),
            "GLM，5 小时，已用 22%，4 小时 7 分钟后重置"
        )

        // 加油列：火焰图标、advisory 全称「加油包」、口语后重置。
        let bonusModel = MinimalUsageCardPresentation.content(
            providerID: .stepfun,
            metadata: ["usageKind": "plan"],
            metrics: [
                progressMetric(
                    id: "plan-total",
                    label: "本月额度",
                    percent: 57,
                    windowEnd: now.addingTimeInterval(25 * 86400)
                ),
                progressMetric(
                    id: "bonus-bonus",
                    label: "加油包额度",
                    percent: 70,
                    windowEnd: now.addingTimeInterval(9 * 86400)
                )
            ],
            now: now
        )
        guard case let .windows(bonusColumns) = bonusModel else {
            return XCTFail("StepFun 套餐应渲染为窗口列")
        }
        XCTAssertEqual(bonusColumns[1].period.icon, .flame)
        XCTAssertEqual(bonusColumns[1].period.title, "加油")
        XCTAssertEqual(bonusColumns[1].period.helpText, "加油包")
        XCTAssertEqual(bonusColumns[1].resetText, "9d")
        XCTAssertEqual(
            MinimalUsageCardPresentation.columnAccessibilityLabel(bonusColumns[1]),
            "加油包，已用 70%，9 天后重置"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.columnAccessibilityLabel(bonusColumns[0]),
            "月，已用 57%，25 天后重置"
        )

        // 自定义 30 天：无专属图标，短字回退「30天」，全称「30 天」。
        let customMetric = progressMetric(
            id: "period-2592000",
            label: "30 天用量",
            percent: 34,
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
        XCTAssertEqual(
            MinimalUsageCardPresentation.columnAccessibilityLabel(customColumn),
            "30 天，已用 34%，11 天后重置"
        )
    }

    func test极简窗口列展示P2图标映射与左簇百分比() {
        let cases: [
            (metric: NormalizedUsageMetric, icon: MinimalUsageCardPresentation.PeriodPresentation.Icon, title: String, fullName: String, systemImage: String?)
        ] = [
            (
                progressMetric(id: "five-hour", label: "5 小时用量", percent: 54, windowEnd: nil),
                .clock, "5h", "5 小时", "clock"
            ),
            (
                progressMetric(id: "fiveHour", label: "近 5 小时", percent: 22, windowEnd: nil),
                .clock, "5h", "5 小时", "clock"
            ),
            (
                progressMetric(id: "weekly", label: "每周用量", percent: 78, windowEnd: nil),
                .weekCalendar, "周", "周", nil
            ),
            (
                progressMetric(id: "seven-day-token", label: "近 7 天 Token", percent: 40, windowEnd: nil),
                .weekCalendar, "7d", "7 天", nil
            ),
            (
                progressMetric(id: "monthly", label: "月", percent: 28, windowEnd: nil),
                .calendar, "月", "月", "calendar"
            ),
            (
                progressMetric(id: "plan-total", label: "本月额度", percent: 57, windowEnd: nil),
                .calendar, "月", "月", "calendar"
            ),
            (
                progressMetric(id: "credit-progress", label: "月", percent: 34, windowEnd: nil),
                .calendar, "月", "月", "calendar"
            ),
            (
                progressMetric(id: "bonus-bonus", label: "加油包额度", percent: 70, windowEnd: nil),
                .flame, "加油", "加油包", "flame"
            ),
            (
                progressMetric(id: "bonus", label: "额外额度", percent: 70, windowEnd: nil),
                .flame, "加油", "加油包", "flame"
            ),
            (
                progressMetric(id: "period-2592000", label: "30 天用量", percent: 34, windowEnd: nil),
                .text, "30天", "30 天", nil
            ),
            (
                progressMetric(id: "custom-extra", label: "加油", percent: 70, windowEnd: nil),
                .flame, "加油", "加油包", "flame"
            ),
            (
                progressMetric(id: "period-604800", label: "7 天用量", percent: 40, windowEnd: nil),
                .weekCalendar, "周", "周", nil
            ),
            (
                progressMetric(id: "custom-seven-label", label: "7d", percent: 40, windowEnd: nil),
                .weekCalendar, "7d", "7 天", nil
            ),
            (
                progressMetric(id: "custom-seven-day", label: "7天", percent: 40, windowEnd: nil),
                .weekCalendar, "周", "周", nil
            ),
            (
                progressMetric(id: "period-empty", label: "", percent: 0, windowEnd: nil),
                .text, "—", "—", nil
            )
        ]
        for item in cases {
            let period = MinimalUsageCardPresentation.period(for: item.metric)
            XCTAssertEqual(period.icon, item.icon, "\(item.metric.id) 图标映射")
            XCTAssertEqual(period.title, item.title, "\(item.metric.id) 短标题")
            XCTAssertEqual(period.fullName, item.fullName, "\(item.metric.id) 全称 / help")
            XCTAssertEqual(period.systemImageName, item.systemImage, "\(item.metric.id) SF Symbol")
            XCTAssertEqual(MinimalUsageCardPresentation.columnTitle(for: item.metric), item.title)
        }

        // 进度列：valueText 为 nil（不再走数值列），百分比 / 重置文案直接产出。
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let progressModel = MinimalUsageCardPresentation.content(
            providerID: .glm,
            metadata: [:],
            metrics: [
                progressMetric(
                    id: "five-hour",
                    label: "5 小时用量",
                    percent: 68,
                    windowEnd: now.addingTimeInterval(2 * 3600)
                )
            ],
            now: now
        )
        guard case let .windows(progressColumns) = progressModel else {
            return XCTFail("应渲染为窗口列")
        }
        XCTAssertNil(progressColumns[0].valueText)
        XCTAssertEqual(progressColumns[0].percentText, "68%")
        XCTAssertEqual(progressColumns[0].resetText, "2h")
        XCTAssertEqual(
            MinimalUsageCardPresentation.columnAccessibilityLabel(progressColumns[0]),
            "5 小时，已用 68%，2 小时后重置"
        )
    }

    func test极简VoiceOver百分比缺失已结束与无倒计时精确文案() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)

        // 已结束：倒计时原样保留，不再追加「后重置」。
        let endedModel = MinimalUsageCardPresentation.content(
            providerID: .glm,
            metadata: [:],
            metrics: [
                progressMetric(
                    id: "five-hour",
                    label: "5 小时用量",
                    percent: 100,
                    windowEnd: now.addingTimeInterval(-60)
                )
            ],
            now: now
        )
        guard case let .windows(endedColumns) = endedModel else {
            return XCTFail("应渲染为窗口列")
        }
        XCTAssertEqual(endedColumns[0].resetText, "已结束")
        XCTAssertEqual(
            MinimalUsageCardPresentation.columnAccessibilityLabel(endedColumns[0]),
            "5 小时，已用 100%，已结束"
        )

        // 周列完整精确 label。
        let weeklyModel = MinimalUsageCardPresentation.content(
            providerID: .glm,
            metadata: [:],
            metrics: [
                progressMetric(
                    id: "weekly",
                    label: "每周用量",
                    percent: 78,
                    windowEnd: now.addingTimeInterval((5 * 24 + 3) * 3600)
                )
            ],
            now: now
        )
        guard case let .windows(weeklyColumns) = weeklyModel else {
            return XCTFail("应渲染为窗口列")
        }
        XCTAssertEqual(weeklyColumns[0].period.icon, .weekCalendar)
        XCTAssertEqual(weeklyColumns[0].resetText, "5d03h")
        XCTAssertEqual(
            MinimalUsageCardPresentation.columnAccessibilityLabel(weeklyColumns[0]),
            "周，已用 78%，5 天 3 小时后重置"
        )

        // 百分比缺失（used 为 nil）→ 视觉「—」，VoiceOver 省略「已用」片段。
        let missingPercentMetric = NormalizedUsageMetric(
            id: "five-hour",
            label: "5 小时用量",
            used: nil,
            limit: 100,
            remaining: nil,
            unit: .request,
            windowEnd: now.addingTimeInterval(2 * 3600),
            presentation: .progress,
            semantic: .usedQuota,
            healthState: .normal
        )
        let missingPercentModel = MinimalUsageCardPresentation.content(
            providerID: .glm,
            metadata: [:],
            metrics: [missingPercentMetric],
            now: now
        )
        guard case let .windows(missingPercentColumns) = missingPercentModel else {
            return XCTFail("应渲染为窗口列")
        }
        XCTAssertEqual(missingPercentColumns[0].percentText, "—")
        XCTAssertNil(missingPercentColumns[0].valueText)
        XCTAssertEqual(missingPercentColumns[0].resetText, "2h")
        XCTAssertEqual(
            MinimalUsageCardPresentation.columnAccessibilityLabel(missingPercentColumns[0]),
            "5 小时，2 小时后重置"
        )

        // 小米套餐不展示倒计时（showsResetTime false）：label 只有周期 + 百分比。
        let noResetModel = MinimalUsageCardPresentation.content(
            providerID: .xiaomi,
            metadata: ["usageKind": "plan"],
            metrics: [
                progressMetric(
                    id: "plan-total",
                    label: "套餐总量",
                    percent: 38,
                    windowEnd: now.addingTimeInterval(12 * 86400)
                )
            ],
            now: now
        )
        guard case let .windows(noResetColumns) = noResetModel else {
            return XCTFail("小米套餐应渲染为单列")
        }
        XCTAssertNil(noResetColumns[0].resetText)
        XCTAssertEqual(
            MinimalUsageCardPresentation.columnAccessibilityLabel(noResetColumns[0]),
            "月，已用 38%"
        )
    }

    func test极简视图无独立刷新按钮且P2图标百分比与无障碍语义完整() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "MinimalUsageCardView.swift"
        ])

        XCTAssertTrue(source.contains("UsageMetricProgressBar("))
        XCTAssertTrue(source.contains("CompactAccountAvatar("))
        XCTAssertTrue(source.contains("BalanceCompositionPolicy"))
        // 点击 logo 触发刷新回调；刷新中/停用由 logoAction 返回 disabled 而不渲染可点按钮。
        XCTAssertTrue(source.contains("Button(action: refreshCredential)"))
        XCTAssertTrue(source.contains("MinimalUsageCardPresentation.logoAction("))
        XCTAssertTrue(source.contains("MinimalLogoRefreshRing()"))
        XCTAssertTrue(source.contains("LogoAction"))
        XCTAssertTrue(source.contains("case .refresh"))
        XCTAssertTrue(source.contains("case .failureDetails"))
        XCTAssertTrue(source.contains("case .disabled"))
        // hover 手型光标、tooltip 与刷新语义无障碍标签。
        XCTAssertTrue(source.contains("pointingHandCursorOnHover()"))
        XCTAssertTrue(source.contains(".help(logoHelpText)"))
        XCTAssertTrue(source.contains(".accessibilityLabel(logoAccessibilityLabel)"))
        XCTAssertTrue(source.contains("MinimalUsageCardPresentation.logoHelpText("))
        XCTAssertTrue(source.contains("MinimalUsageCardPresentation.logoAccessibilityLabel("))
        XCTAssertTrue(source.contains("刷新 \\(displayName)"))
        // 失败态保留失败徽章、失败详情弹窗与其中重试入口。
        XCTAssertTrue(source.contains("RefreshFailurePopover("))
        XCTAssertTrue(source.contains("查看刷新失败详情"))
        XCTAssertTrue(source.contains("showsFailureDetails = true"))
        XCTAssertTrue(source.contains("retryCredential()"))
        let rowSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsageRowView.swift"
        ])
        let failurePopover = try XCTUnwrap(
            rowSource.range(of: "struct RefreshFailurePopover: View")
        )
        let popoverSlice = rowSource[failurePopover.lowerBound...]
        XCTAssertTrue(popoverSlice.contains("Label(\"重试\", systemImage: \"arrow.clockwise\")"))
        XCTAssertTrue(popoverSlice.contains("Button(action: retry)"))
        // 独立刷新按钮、悬停占位与旧「点 logo 打开官网/控制台」入口已移除。
        XCTAssertFalse(source.contains("refreshButton"))
        XCTAssertFalse(source.contains("MinimalCardActionButton"))
        XCTAssertFalse(source.contains("arrow.clockwise"))
        XCTAssertFalse(source.contains("arrow.up.right.square"))
        XCTAssertFalse(source.contains("onShare"))
        XCTAssertFalse(source.contains("openURL"))
        XCTAssertFalse(source.contains("logoDestination"))
        XCTAssertFalse(source.contains("defaultConsoleURL"))
        XCTAssertFalse(source.contains("官网"))
        XCTAssertFalse(source.contains(".opacity(isHovered ? 1 : 0)"))
        XCTAssertFalse(source.contains(".allowsHitTesting(isHovered)"))
        XCTAssertFalse(source.contains("isHovered"))
        // P2 顶行左簇：周期图标 / 自定义短字 + 百分比，右侧去「剩」时间；图标隐藏语义。
        XCTAssertTrue(source.contains("Text(column.percentText ?? \"—\")"))
        XCTAssertTrue(source.contains("MinimalPeriodLeadingView"))
        XCTAssertTrue(source.contains("periodClusterSpacing"))
        XCTAssertTrue(source.contains("symbolIcon(\"clock\")"))
        XCTAssertTrue(source.contains("symbolIcon(\"calendar\")"))
        XCTAssertTrue(source.contains("symbolIcon(\"flame\")"))
        XCTAssertTrue(source.contains("MinimalWeekCalendarIcon"))
        XCTAssertTrue(source.contains("Canvas { context, size in"))
        XCTAssertTrue(source.contains("periodIconLineWidth"))
        XCTAssertTrue(source.contains(".help(column.period.helpText)"))
        // 逐图标 / 回退短字分别隐藏，避免单处删除被其它同串掩盖。
        let periodLeadingStart = try XCTUnwrap(
            source.range(of: "private struct MinimalPeriodLeadingView: View")
        ).lowerBound
        let iconViewStart = try XCTUnwrap(
            source.range(of: "private struct MinimalPeriodIconView: View")
        ).lowerBound
        let periodLeadingSource = source[periodLeadingStart..<iconViewStart]
        XCTAssertEqual(
            periodLeadingSource.components(separatedBy: ".accessibilityHidden(true)").count - 1,
            2,
            "MinimalPeriodLeadingView 的短字回退与图标视图都应 .accessibilityHidden(true)"
        )
        let canvasStart = try XCTUnwrap(
            source.range(of: "private struct MinimalWeekCalendarIcon: View")
        ).lowerBound
        let balanceStart = try XCTUnwrap(
            source.range(of: "struct MinimalBalanceAmountText: View")
        ).lowerBound
        let iconViewSource = source[iconViewStart..<canvasStart]
        XCTAssertEqual(
            iconViewSource.components(separatedBy: ".accessibilityHidden(true)").count - 1,
            1,
            "MinimalPeriodIconView（clock/calendar/flame）应 .accessibilityHidden(true)"
        )
        let canvasSource = source[canvasStart..<balanceStart]
        XCTAssertEqual(
            canvasSource.components(separatedBy: ".accessibilityHidden(true)").count - 1,
            1,
            "MinimalWeekCalendarIcon（自绘 7 日历）应 .accessibilityHidden(true)"
        )
        XCTAssertTrue(source.contains(".accessibilityElement(children: .ignore)"))
        XCTAssertTrue(source.contains("MinimalUsageCardPresentation.columnAccessibilityLabel(column)"))
        XCTAssertTrue(source.contains("displayRemainingText(until:"))
        XCTAssertTrue(source.contains("static func displayRemainingText(from remainingText: String)"))
        XCTAssertTrue(source.contains("static func spokenResetText(from displayText: String?)"))
        XCTAssertTrue(source.contains("period(for: metric)"))
        // 不改动简洁 / 完整档与其它端；仅极简卡视图内消费这些规则。
        XCTAssertFalse(source.contains("Text(\"剩 "))
        XCTAssertFalse(source.contains("plus.circle"))
        XCTAssertTrue(source.contains("UsageFormatter.displayPercentText(metric.displayedPercent)"))
        XCTAssertFalse(source.contains("compactPercentText"))
    }

    func test极简logo点击刷新与失败重试交互() {
        // 正常态点击 logo = 刷新；刷新中/停用不可重复点击；失败态打开刷新失败详情。
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAction(
                isEnabled: true,
                isRefreshing: false,
                hasError: false
            ),
            .refresh
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAction(
                isEnabled: true,
                isRefreshing: true,
                hasError: false
            ),
            .disabled
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAction(
                isEnabled: true,
                isRefreshing: true,
                hasError: true
            ),
            .disabled
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAction(
                isEnabled: false,
                isRefreshing: false,
                hasError: false
            ),
            .disabled
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAction(
                isEnabled: true,
                isRefreshing: false,
                hasError: true
            ),
            .failureDetails
        )

        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAccessibilityLabel(
                displayName: "GLM",
                isEnabled: true,
                isRefreshing: false,
                hasError: false
            ),
            "刷新 GLM"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAccessibilityLabel(
                displayName: "GLM",
                isEnabled: true,
                isRefreshing: true,
                hasError: false
            ),
            "正在刷新 GLM"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAccessibilityLabel(
                displayName: "GLM",
                isEnabled: true,
                isRefreshing: false,
                hasError: true
            ),
            "查看刷新失败详情"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAccessibilityLabel(
                displayName: "GLM",
                isEnabled: false,
                isRefreshing: false,
                hasError: false
            ),
            "刷新 GLM，已停用"
        )

        XCTAssertEqual(
            MinimalUsageCardPresentation.logoHelpText(
                displayName: "GLM",
                isEnabled: true,
                isRefreshing: false,
                hasError: false,
                failureTooltip: "网络连接失败"
            ),
            "刷新 GLM"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoHelpText(
                displayName: "GLM",
                isEnabled: true,
                isRefreshing: true,
                hasError: false,
                failureTooltip: "网络连接失败"
            ),
            "正在刷新 GLM"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoHelpText(
                displayName: "GLM",
                isEnabled: true,
                isRefreshing: false,
                hasError: true,
                failureTooltip: "网络连接失败"
            ),
            "网络连接失败"
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoHelpText(
                displayName: "GLM",
                isEnabled: false,
                isRefreshing: false,
                hasError: false,
                failureTooltip: "网络连接失败"
            ),
            "刷新 GLM，已停用"
        )
    }

    func test极简入口接入分段控件与弹窗开关() throws {
        let segmented = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsageCardDensitySegmentedControl.swift"
        ])
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let row = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsageRowView.swift"
        ])

        XCTAssertTrue(segmented.contains("UsageCardDensity.displayOrder"))
        XCTAssertTrue(segmented.contains("UsageCardDensity.dragTargetIndex"))
        XCTAssertTrue(segmented.contains("UsageCardDensity.displayedIndex"))
        XCTAssertTrue(segmented.contains("selection.stepped(by: -1)"))
        XCTAssertTrue(segmented.contains("selection.stepped(by: 1)"))
        XCTAssertTrue(segmented.contains("selection.cycled()"))
        XCTAssertTrue(segmented.contains("使用左右方向键切换极简、简洁或完整模式"))
        XCTAssertFalse(segmented.contains("切换简洁、完整或极简"))
        XCTAssertFalse(segmented.contains("UsageCardDensity.allCases"))
        XCTAssertTrue(segmented.contains("case .minimal:"))
        XCTAssertTrue(popover.contains("minimalCardViews"))
        XCTAssertTrue(popover.contains("density: .minimal"))
        XCTAssertTrue(row.contains("case .minimal:"))
    }

    @MainActor
    func test极简密度可持久化并进入备份() throws {
        let suiteName = "MinimalUsageCardPresentationTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let settings = AppSettings(defaults: defaults)
        settings.usageCardDensity = .minimal

        XCTAssertEqual(defaults.string(forKey: "usageCardDensity"), "minimal")
        XCTAssertEqual(AppSettings(defaults: defaults).usageCardDensity, .minimal)

        let restored = AppSettings(defaults: defaults)
        restored.applyBackup(settings.backupSettings)
        XCTAssertEqual(restored.usageCardDensity, .minimal)
    }

    // MARK: - 别名列宽自适应（计划 §6：MIN_COL=84 表格口径，+1pt 余量）

    func test极简别名自适应度量常量与分档() {
        // MIN_COL=84 表格口径：progressMin(K)=272/240/200 → MAX_ALIAS(K)=83/115/155。
        XCTAssertEqual(MinimalUsageCardMetrics.aliasColumnMin, 48, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.adaptiveRowBudget, 355, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.aliasColumnFallback, 83, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.progressMin(for: 0), 272, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.progressMin(for: 1), 200, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.progressMin(for: 2), 240, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.progressMin(for: 3), 272, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.progressMin(for: 4), 272, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.maxAliasLimit(for: 0), 83, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.maxAliasLimit(for: 1), 155, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.maxAliasLimit(for: 2), 115, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.maxAliasLimit(for: 3), 83, accuracy: 0.001)
        // 回退现状口径常量（272 / 131 / 84）保持不变，供无进度卡 / 未注入环境使用。
        XCTAssertEqual(MinimalUsageCardMetrics.progressColumnWidth(for: 1), 272, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.progressColumnWidth(for: 2), 131, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.progressColumnWidth(for: 3), 84, accuracy: 0.001)
        // 指定组宽均分：n=1 整条；n=2 (W−10)/2；n=3 (W−20)/3。
        XCTAssertEqual(
            MinimalUsageCardMetrics.progressColumnWidth(for: 1, groupWidth: 307),
            307,
            accuracy: 0.001
        )
        XCTAssertEqual(
            MinimalUsageCardMetrics.progressColumnWidth(for: 2, groupWidth: 307),
            148.5,
            accuracy: 0.001
        )
        XCTAssertEqual(
            MinimalUsageCardMetrics.progressColumnWidth(for: 3, groupWidth: 307),
            95.666666,
            accuracy: 0.001
        )
        XCTAssertEqual(
            MinimalUsageCardMetrics.progressColumnWidth(for: 0, groupWidth: 307),
            0,
            accuracy: 0.001
        )
    }

    func test极简自适应别名宽度公式含加一余量与上下限夹取() {
        // M = clamp(ceil(maxAliasWidth + 1), 48, MAX_ALIAS(K))：逐档验证 +1pt 余量、MIN_ALIAS 与 MAX_ALIAS 夹取。
        func width(_ maxW: CGFloat, _ k: Int) -> CGFloat {
            MinimalUsageCardMetrics.adaptiveAliasWidth(maxAliasWidth: maxW, maxColumns: k)
        }
        // MIN_ALIAS=48 夹取（短别名列表）。
        XCTAssertEqual(width(0, 3), 48)
        XCTAssertEqual(width(32.879, 3), 48)
        XCTAssertEqual(width(46.0, 3), 48)
        XCTAssertEqual(width(47.0, 3), 48)
        // ceil(maxW + 1) 边界：47.001 → 49（+1 余量进入结果），47.673（火山方舟）→ 49。
        XCTAssertEqual(width(47.001, 3), 49)
        XCTAssertEqual(width(47.673, 3), 49)
        XCTAssertEqual(width(81.0, 3), 82)
        XCTAssertEqual(width(81.5, 3), 83)
        XCTAssertEqual(width(82.0, 3), 83)
        // MAX_ALIAS(K=3)=83 夹取。
        XCTAssertEqual(width(82.5, 3), 83)
        XCTAssertEqual(width(101.103, 3), 83)
        XCTAssertEqual(width(190.693, 3), 83)
        // K=2：MAX_ALIAS=115。
        XCTAssertEqual(width(72.14, 2), 74)
        XCTAssertEqual(width(113.0, 2), 114)
        XCTAssertEqual(width(113.5, 2), 115)
        XCTAssertEqual(width(114.0, 2), 115)
        XCTAssertEqual(width(114.5, 2), 115)
        XCTAssertEqual(width(129.48, 2), 115)
        // K=1：MAX_ALIAS=155。
        XCTAssertEqual(width(121.233, 1), 123)
        XCTAssertEqual(width(153.0, 1), 154)
        XCTAssertEqual(width(153.5, 1), 155)
        XCTAssertEqual(width(154.0, 1), 155)
        XCTAssertEqual(width(154.5, 1), 155)
        XCTAssertEqual(width(158.401, 1), 155)
        // K=3 中段正常值：E 场景 火山方舟-主力 77.266 → ceil(78.266)=79。
        XCTAssertEqual(width(77.266, 3), 79)
        // K ≤ 0 回退现状 83。
        XCTAssertEqual(width(190.693, 0), 83)
        XCTAssertEqual(width(0, 0), 83)
    }

    func test极简自适应布局纯函数场景与列宽公式() {
        // 任务口径纯函数 adaptiveLayout(maxAliasWidth:maxColumns:)：M、remaining=355−M、x=45+M、colW 公式。
        func layout(_ maxW: CGFloat, _ k: Int) -> MinimalAliasLayout {
            MinimalAliasLayout.adaptiveLayout(maxAliasWidth: maxW, maxColumns: k)
        }
        struct Case {
            let name: String
            let maxW: CGFloat
            let k: Int
            let m: CGFloat
            let remaining: CGFloat
            let x: CGFloat
        }
        let cases: [Case] = [
            // A 全短：maxW=亮-qq 32.879 → 夹 MIN_ALIAS=48。
            Case(name: "A", maxW: 32.879, k: 3, m: 48, remaining: 307, x: 93),
            // B 混合：maxW=火山方舟-主力团队 101.103 → 夹 MAX_ALIAS(3)=83。
            Case(name: "B", maxW: 101.103, k: 3, m: 83, remaining: 272, x: 128),
            // C 16 字：maxW=190.693 → 夹 83。
            Case(name: "C", maxW: 190.693, k: 3, m: 83, remaining: 272, x: 128),
            // D1 单列：maxW=121.233 → ceil(122.233)=123（+1 余量口径，阶段 1 报表为 122）。
            Case(name: "D1", maxW: 121.233, k: 1, m: 123, remaining: 232, x: 168),
            // D2 双列长：maxW=129.480 → 夹 MAX_ALIAS(2)=115。
            Case(name: "D2", maxW: 129.480, k: 2, m: 115, remaining: 240, x: 160),
            // D2S 双列短：maxW=OpenDesign 72.140 → ceil(73.140)=74（阶段 1 报表为 73）。
            Case(name: "D2S", maxW: 72.140, k: 2, m: 74, remaining: 281, x: 119),
            // E 余额+进度：maxW=火山方舟-主力 77.266 → ceil(78.266)=79（阶段 1 报表为 78）。
            Case(name: "E", maxW: 77.266, k: 3, m: 79, remaining: 276, x: 124),
            // E2 大额余额边界：maxW=190.693 → 夹 83。
            Case(name: "E2", maxW: 190.693, k: 3, m: 83, remaining: 272, x: 128),
            // E3 大额余额+单列：maxW=158.401 → 夹 MAX_ALIAS(1)=155。
            Case(name: "E3", maxW: 158.401, k: 1, m: 155, remaining: 200, x: 200),
            // F 最坏顶行：maxW=190.693 → 夹 83。
            Case(name: "F", maxW: 190.693, k: 3, m: 83, remaining: 272, x: 128)
        ]
        for item in cases {
            let value = layout(item.maxW, item.k)
            XCTAssertEqual(value.maxColumns, item.k, "\(item.name) K")
            XCTAssertEqual(value.maxAliasWidth, item.maxW, accuracy: 0.001, "\(item.name) maxW")
            XCTAssertEqual(value.aliasColumnWidth, item.m, accuracy: 0.001, "\(item.name) M")
            XCTAssertEqual(value.progressGroupWidth, item.remaining, accuracy: 0.001, "\(item.name) remaining")
            XCTAssertEqual(value.progressGroupLeftX, item.x, accuracy: 0.001, "\(item.name) x")
            XCTAssertFalse(value.isFallback, "\(item.name) 非回退")
            // 不变量：remaining = 355 − M；x = 45 + M；右缘恒 400（x + remaining）。
            XCTAssertEqual(value.progressGroupWidth, 355 - value.aliasColumnWidth, accuracy: 0.001)
            XCTAssertEqual(value.progressGroupLeftX, 12 + 18 + 5 + value.aliasColumnWidth + 10, accuracy: 0.001)
            XCTAssertEqual(value.progressGroupLeftX + value.progressGroupWidth, 400, accuracy: 0.001)
            // colW 公式：n=1 整条 remaining；n=2 (remaining−10)/2；n=3 (remaining−20)/3。
            XCTAssertEqual(value.columnWidth(for: 1), item.remaining, accuracy: 0.001)
            XCTAssertEqual(value.columnWidth(for: 2), (item.remaining - 10) / 2, accuracy: 0.001)
            XCTAssertEqual(value.columnWidth(for: 3), (item.remaining - 20) / 3, accuracy: 0.001)
            XCTAssertEqual(value.columnWidth(for: 0), 0, accuracy: 0.001)
            // MIN_COL=84 保护：该档最大列数 K 的列宽不低于 84pt（K=2 实际 ≥ 115、K=1 ≥ 200）。
            XCTAssertGreaterThanOrEqual(value.columnWidth(for: item.k), 84, "\(item.name) colW(K) ≥ MIN_COL")
            // 任意卡若出现 n ≤ K 的列数也都 ≥ 84。
            for n in 1...max(1, item.k) {
                XCTAssertGreaterThanOrEqual(value.columnWidth(for: n), 84, "\(item.name) colW(\(n)) ≥ 84")
            }
        }
        // 回退现状：K=0（纯余额 / 纯数值 / 空列表）→ M=83、remaining=272、x=128。
        let fallback = layout(190.693, 0)
        XCTAssertEqual(fallback, .legacy)
        XCTAssertTrue(fallback.isFallback)
        XCTAssertEqual(fallback.aliasColumnWidth, 83, accuracy: 0.001)
        XCTAssertEqual(fallback.progressGroupWidth, 272, accuracy: 0.001)
        XCTAssertEqual(fallback.progressGroupLeftX, 128, accuracy: 0.001)
        XCTAssertEqual(fallback.columnWidth(for: 1), 272, accuracy: 0.001)
        XCTAssertEqual(fallback.columnWidth(for: 2), 131, accuracy: 0.001)
        XCTAssertEqual(fallback.columnWidth(for: 3), 84, accuracy: 0.001)
        XCTAssertEqual(MinimalAliasLayout.legacy.progressGroupLeftX, 128, accuracy: 0.001)
        // K > 3 仍按 K=3 口径（含 3 列卡即 K=3）。
        let overK = layout(32.879, 4)
        XCTAssertEqual(overK.aliasColumnWidth, 48, accuracy: 0.001)
        XCTAssertEqual(overK.progressGroupWidth, 307, accuracy: 0.001)
        XCTAssertEqual(overK.progressGroupLeftX, 93, accuracy: 0.001)
    }

    func test极简自适应布局按别名集合计算与缓存度量() {
        // adaptiveLayout(aliases:maxColumns:)：真实字体度量（12pt semibold，参考值 AppKit plain size）。
        let shortList = MinimalAliasLayout.adaptiveLayout(
            aliases: ["亮-qq", "小米", "GLM"],
            maxColumns: 3
        )
        XCTAssertEqual(shortList.aliasColumnWidth, 48, accuracy: 0.001)
        XCTAssertEqual(shortList.progressGroupWidth, 307, accuracy: 0.001)
        XCTAssertEqual(shortList.progressGroupLeftX, 93, accuracy: 0.001)

        let mixedList = MinimalAliasLayout.adaptiveLayout(
            aliases: ["GLM", "火山方舟-主力", "火山方舟-主力团队"],
            maxColumns: 3
        )
        XCTAssertEqual(mixedList.aliasColumnWidth, 83, accuracy: 0.001)
        XCTAssertEqual(mixedList.progressGroupLeftX, 128, accuracy: 0.001)

        let longList = MinimalAliasLayout.adaptiveLayout(
            aliases: ["火山方舟团队主力凭证华东专用节点", "亮-qq", "GLM"],
            maxColumns: 3
        )
        XCTAssertEqual(longList.aliasColumnWidth, 83, accuracy: 0.001)
        XCTAssertEqual(longList.progressGroupLeftX, 128, accuracy: 0.001)

        let singleColumn = MinimalAliasLayout.adaptiveLayout(
            aliases: ["MiMo-办公室主力账号", "小米备用号", "小米"],
            maxColumns: 1
        )
        XCTAssertEqual(singleColumn.aliasColumnWidth, 123, accuracy: 0.001)
        XCTAssertEqual(singleColumn.progressGroupWidth, 232, accuracy: 0.001)
        XCTAssertEqual(singleColumn.progressGroupLeftX, 168, accuracy: 0.001)

        let twoColumn = MinimalAliasLayout.adaptiveLayout(
            aliases: ["GLM", "Routin", "StepFun 团队套餐-备用"],
            maxColumns: 2
        )
        XCTAssertEqual(twoColumn.aliasColumnWidth, 115, accuracy: 0.001)
        XCTAssertEqual(twoColumn.progressGroupWidth, 240, accuracy: 0.001)
        XCTAssertEqual(twoColumn.progressGroupLeftX, 160, accuracy: 0.001)
        XCTAssertEqual(twoColumn.columnWidth(for: 2), 115, accuracy: 0.001)

        let twoColumnShort = MinimalAliasLayout.adaptiveLayout(
            aliases: ["GLM", "Routin", "OpenDesign"],
            maxColumns: 2
        )
        XCTAssertEqual(twoColumnShort.aliasColumnWidth, 74, accuracy: 0.001)
        XCTAssertEqual(twoColumnShort.progressGroupWidth, 281, accuracy: 0.001)
        XCTAssertEqual(twoColumnShort.progressGroupLeftX, 119, accuracy: 0.001)
        XCTAssertEqual(twoColumnShort.columnWidth(for: 2), 135.5, accuracy: 0.001)

        let largeBalanceSingle = MinimalAliasLayout.adaptiveLayout(
            aliases: ["DeepSeek 企业主账号余额", "MiMo 主力账号（办公室专用）"],
            maxColumns: 1
        )
        XCTAssertEqual(largeBalanceSingle.aliasColumnWidth, 155, accuracy: 0.001)
        XCTAssertEqual(largeBalanceSingle.progressGroupWidth, 200, accuracy: 0.001)
        XCTAssertEqual(largeBalanceSingle.progressGroupLeftX, 200, accuracy: 0.001)

        // 空列表 / K ≤ 0 → 回退现状（即使有很长别名）。
        XCTAssertEqual(
            MinimalAliasLayout.adaptiveLayout(aliases: [], maxColumns: 3),
            .legacy
        )
        XCTAssertEqual(
            MinimalAliasLayout.adaptiveLayout(aliases: ["火山方舟团队主力凭证华东专用节点"], maxColumns: 0),
            .legacy
        )

        // 度量缓存：按别名缓存，同值一致；字体 12pt semibold（不含 tracking，较身份区略宽，保守）。
        let expected = ("亮-qq" as NSString).size(
            withAttributes: [.font: NSFont.systemFont(ofSize: 12, weight: .semibold)]
        ).width
        MinimalAliasWidthCache.shared.removeAll()
        let first = MinimalUsageCardMetrics.naturalAliasWidth("亮-qq")
        let second = MinimalUsageCardMetrics.naturalAliasWidth("亮-qq")
        XCTAssertEqual(first, expected, accuracy: 0.001)
        XCTAssertEqual(first, second, accuracy: 0.001)
        XCTAssertEqual(MinimalUsageCardMetrics.nameSize, 12, accuracy: 0.001)
        // 单字符 + 多字符宽度单调。
        XCTAssertLessThan(
            MinimalUsageCardMetrics.naturalAliasWidth("x"),
            MinimalUsageCardMetrics.naturalAliasWidth("火山方舟团队主力凭证华东专用节点")
        )
    }

    @MainActor
    func test极简自适应布局按可见凭证列表动态重算() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        // 空列表 → 回退现状。
        XCTAssertEqual(MinimalAliasLayout.adaptiveLayout(states: [], now: now), .legacy)

        let shortStates = [
            makeState(name: "亮-qq", providerID: .opencode, metrics: openCodeMetrics(now: now), now: now),
            makeState(name: "小米", providerID: .xiaomi, metrics: xiaomiMetrics(now: now), metadata: ["usageKind": "plan"], now: now),
            makeState(name: "GLM", providerID: .glm, metrics: glmMetrics(now: now), now: now)
        ]
        let shortLayout = MinimalAliasLayout.adaptiveLayout(states: shortStates, now: now)
        XCTAssertEqual(shortLayout.maxColumns, 3)
        XCTAssertEqual(shortLayout.aliasColumnWidth, 48, accuracy: 0.001)
        XCTAssertEqual(shortLayout.progressGroupLeftX, 93, accuracy: 0.001)
        XCTAssertEqual(shortLayout.progressGroupWidth, 307, accuracy: 0.001)

        // 重命名一个凭证为长别名（同一集合 K=3）→ 触 MAX_ALIAS(3)=83，M / x 重算。
        var renamed = shortStates
        let renamedConfig = KeyConfiguration(
            id: shortStates[0].configuration.id,
            name: "火山方舟团队主力凭证华东专用节点",
            keySuffix: "test",
            sortOrder: 0,
            providerID: .opencode,
            credentialKind: .apiKey
        )
        renamed[0] = KeyUsageState(
            configuration: renamedConfig,
            snapshot: shortStates[0].snapshot,
            lastSuccessAt: shortStates[0].lastSuccessAt,
            isRefreshing: false,
            isStale: false,
            error: nil
        )
        let renamedLayout = MinimalAliasLayout.adaptiveLayout(states: renamed, now: now)
        XCTAssertEqual(renamedLayout.maxColumns, 3)
        XCTAssertEqual(renamedLayout.aliasColumnWidth, 83, accuracy: 0.001)
        XCTAssertEqual(renamedLayout.progressGroupLeftX, 128, accuracy: 0.001)

        // 删掉 3 列 / 2 列卡，仅剩 1 列卡（K=1）→ 上限放宽到 155，别名按实测宽计算。
        let singleStates = [
            makeState(name: "小米", providerID: .xiaomi, metrics: xiaomiMetrics(now: now), metadata: ["usageKind": "plan"], now: now),
            makeState(name: "MiMo-办公室主力账号", providerID: .xiaomi, metrics: xiaomiMetrics(now: now), metadata: ["usageKind": "plan"], now: now)
        ]
        let singleLayout = MinimalAliasLayout.adaptiveLayout(states: singleStates, now: now)
        XCTAssertEqual(singleLayout.maxColumns, 1)
        XCTAssertEqual(singleLayout.aliasColumnWidth, 123, accuracy: 0.001)
        XCTAssertEqual(singleLayout.progressGroupLeftX, 168, accuracy: 0.001)

        // 纯余额（无进度卡）→ K=0 回退现状常数（M=83 / remaining=272 / x=128）。
        let balanceStates = [
            makeState(name: "DeepSeek 企业主账号余额", providerID: .deepseek, metrics: balanceOnlyMetrics(), now: now),
            makeState(name: "Grsai", providerID: .grsai, metrics: balanceOnlyMetrics(), now: now)
        ]
        let balanceLayout = MinimalAliasLayout.adaptiveLayout(states: balanceStates, now: now)
        XCTAssertTrue(balanceLayout.isFallback)
        XCTAssertEqual(balanceLayout, .legacy)
        XCTAssertEqual(balanceLayout.maxColumns, 0)
        XCTAssertEqual(balanceLayout.aliasColumnWidth, 83, accuracy: 0.001)
        XCTAssertEqual(balanceLayout.progressGroupWidth, 272, accuracy: 0.001)
        XCTAssertEqual(balanceLayout.progressGroupLeftX, 128, accuracy: 0.001)

        // 纯数值列（NewAPI 4 个数值列，无进度列）→ 回退现状。
        let valueStates = [
            makeState(name: "NewAPI", providerID: .newAPI, metrics: newAPIMetrics(), now: now)
        ]
        let valueLayout = MinimalAliasLayout.adaptiveLayout(states: valueStates, now: now)
        XCTAssertTrue(valueLayout.isFallback)
        XCTAssertEqual(valueLayout, .legacy)

        // 混合：余额 + 3 列进度卡 → K=3，别名集合含余额卡别名。
        let mixedStates = [
            makeState(name: "DeepSeek", providerID: .deepseek, metrics: balanceOnlyMetrics(), now: now),
            makeState(name: "火山方舟-主力", providerID: .volcengine, metrics: volcengineMetrics(now: now), now: now)
        ]
        let mixedLayout = MinimalAliasLayout.adaptiveLayout(states: mixedStates, now: now)
        XCTAssertEqual(mixedLayout.maxColumns, 3)
        XCTAssertEqual(mixedLayout.aliasColumnWidth, 79, accuracy: 0.001)
        XCTAssertEqual(mixedLayout.progressGroupLeftX, 124, accuracy: 0.001)

        // 余额 + 1 列：K=1，maxW 可取余额卡别名（147 → 148）。
        let balanceSingleStates = [
            makeState(name: "DeepSeek 企业主账号余额", providerID: .deepseek, metrics: balanceOnlyMetrics(), now: now),
            makeState(name: "小米", providerID: .xiaomi, metrics: xiaomiMetrics(now: now), metadata: ["usageKind": "plan"], now: now)
        ]
        let balanceSingleLayout = MinimalAliasLayout.adaptiveLayout(states: balanceSingleStates, now: now)
        XCTAssertEqual(balanceSingleLayout.maxColumns, 1)
        XCTAssertEqual(balanceSingleLayout.aliasColumnWidth, 148, accuracy: 0.001)
        XCTAssertEqual(balanceSingleLayout.progressGroupLeftX, 193, accuracy: 0.001)

        // 无快照（状态行）卡：不贡献 K（仍为 0），但其别名计入可见列表 maxW；有进度卡时别名集合含状态行别名。
        let snapshotless = KeyUsageState(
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
        let withStatusOnly = MinimalAliasLayout.adaptiveLayout(states: [snapshotless], now: now)
        XCTAssertTrue(withStatusOnly.isFallback)
        let withStatusAndProgress = MinimalAliasLayout.adaptiveLayout(
            states: [snapshotless, makeState(name: "GLM", providerID: .glm, metrics: glmMetrics(now: now), now: now)],
            now: now
        )
        XCTAssertEqual(withStatusAndProgress.maxColumns, 2)
        XCTAssertEqual(withStatusAndProgress.aliasColumnWidth, 115, accuracy: 0.001)
        XCTAssertEqual(withStatusAndProgress.progressGroupLeftX, 160, accuracy: 0.001)
    }

    func test极简别名自适应源码结构帮助提示与弹窗注入() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "MinimalUsageCardView.swift"
        ])
        // 纯函数与常量集中。
        XCTAssertTrue(source.contains("static let aliasColumnMin: CGFloat = 48"))
        XCTAssertTrue(source.contains("static let adaptiveRowBudget: CGFloat = 355"))
        XCTAssertTrue(source.contains("static let aliasColumnFallback: CGFloat = 83"))
        XCTAssertTrue(source.contains("static func progressMin(for maxColumns: Int) -> CGFloat"))
        XCTAssertTrue(source.contains("static func maxAliasLimit(for maxColumns: Int) -> CGFloat"))
        XCTAssertTrue(source.contains("static func adaptiveAliasWidth(maxAliasWidth: CGFloat, maxColumns: Int) -> CGFloat"))
        XCTAssertTrue(source.contains("struct MinimalAliasLayout: Equatable"))
        XCTAssertTrue(source.contains("static func adaptiveLayout(maxAliasWidth: CGFloat, maxColumns: Int) -> MinimalAliasLayout"))
        XCTAssertTrue(source.contains("static func adaptiveLayout(aliases: [String], maxColumns: Int) -> MinimalAliasLayout"))
        XCTAssertTrue(source.contains("static func adaptiveLayout(states: [KeyUsageState], now: Date) -> MinimalAliasLayout"))
        XCTAssertTrue(source.contains("final class MinimalAliasWidthCache"))
        XCTAssertTrue(source.contains("var minimalAliasLayout: MinimalAliasLayout"))
        XCTAssertTrue(source.contains("@Environment(\\.minimalAliasLayout) private var minimalAliasLayout"))
        XCTAssertTrue(source.contains("static let legacy = MinimalAliasLayout("))
        // 进度卡身份区按 M 封顶，与进度区 10pt 间距 → x = 45 + M。
        XCTAssertTrue(source.contains("private var progressIdentityWidth: CGFloat"))
        XCTAssertTrue(source.contains("private var progressIdentityHeader: some View"))
        XCTAssertTrue(source.contains("private var identityColumn: some View"))
        XCTAssertTrue(source.contains("frame(width: progressIdentityWidth, alignment: .leading)"))
        XCTAssertTrue(source.contains("progressGroupWidth: aliasLayout.progressGroupWidth"))
        // 余额卡：别名槽 = min(M, 余额可让出左槽)，回退现状时不封顶（nil）。
        XCTAssertTrue(source.contains("var aliasColumnWidth: CGFloat? = nil"))
        XCTAssertTrue(source.contains("aliasColumnWidth: aliasLayout.isFallback ? nil : aliasLayout.aliasColumnWidth"))
        XCTAssertTrue(source.contains("let cappedIdentityWidth = MinimalUsageCardMetrics.avatarSize"))
        XCTAssertTrue(source.contains("identityWidth = min(availableIdentityWidth, cappedIdentityWidth)"))
        // 别名字段：完整别名 .help 与 0.78 缩字 / 尾截断；VoiceOver 语义沿用卡片合并 label。
        let aliasStart = try XCTUnwrap(source.range(of: "private var aliasText: some View")).lowerBound
        let aliasEnd = try XCTUnwrap(source.range(of: "private var progressIdentityHeader")).lowerBound
        let aliasSlice = source[aliasStart..<aliasEnd]
        XCTAssertTrue(aliasSlice.contains("Text(state.configuration.displayName)"))
        XCTAssertTrue(aliasSlice.contains(".minimumScaleFactor(0.78)"))
        XCTAssertTrue(aliasSlice.contains(".truncationMode(.tail)"))
        XCTAssertTrue(aliasSlice.contains(".help(state.configuration.displayName)"))
        XCTAssertTrue(aliasSlice.contains(".frame(maxWidth: .infinity, alignment: .leading)"))
        XCTAssertFalse(aliasSlice.contains(".accessibilityLabel("))
        XCTAssertFalse(aliasSlice.contains(".accessibilityElement("))

        // 弹窗接入：按当前可见（筛选后）列表的凭证状态计算全局布局，经环境下发全部极简卡，无过渡动画。
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let minimalStart = try XCTUnwrap(popover.range(of: "private var minimalCardViews: some View")).lowerBound
        let minimalEnd = try XCTUnwrap(popover.range(of: "private var cardSpacing: CGFloat")).lowerBound
        let minimalSlice = popover[minimalStart..<minimalEnd]
        XCTAssertTrue(minimalSlice.contains("MinimalAliasLayout.adaptiveLayout("))
        XCTAssertTrue(minimalSlice.contains("filteredPopoverKeyIDs.compactMap { store.state(for: $0) }"))
        XCTAssertTrue(minimalSlice.contains(".environment(\\.minimalAliasLayout, aliasLayout)"))
        XCTAssertTrue(minimalSlice.contains("usageRow(for: id, density: .minimal)"))
        XCTAssertFalse(minimalSlice.contains("animation"))
    }

    // MARK: - 别名自适应测试夹具

    private func makeState(
        name: String,
        providerID: ProviderID,
        metrics: [NormalizedUsageMetric],
        metadata: [String: String] = [:],
        now: Date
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

    private func glmMetrics(now: Date) -> [NormalizedUsageMetric] {
        [
            progressMetric(id: "five-hour", label: "5 小时用量", percent: 22, windowEnd: now.addingTimeInterval(4 * 3600)),
            progressMetric(id: "weekly", label: "每周用量", percent: 83, windowEnd: now.addingTimeInterval(3 * 86400))
        ]
    }

    private func openCodeMetrics(now: Date) -> [NormalizedUsageMetric] {
        [
            progressMetric(id: "fiveHour", label: "5 小时用量", percent: 54, windowEnd: now.addingTimeInterval(3600)),
            progressMetric(id: "weekly", label: "每周用量", percent: 78, windowEnd: now.addingTimeInterval(5 * 86400)),
            progressMetric(id: "monthly", label: "月", percent: 91, windowEnd: now.addingTimeInterval(12 * 86400))
        ]
    }

    private func volcengineMetrics(now: Date) -> [NormalizedUsageMetric] {
        [
            progressMetric(id: "fiveHour", label: "近 5 小时", percent: 97, windowEnd: now.addingTimeInterval(38 * 60)),
            progressMetric(id: "weekly", label: "周", percent: 65, windowEnd: now.addingTimeInterval(2 * 86400)),
            progressMetric(id: "monthly", label: "月", percent: 28, windowEnd: now.addingTimeInterval(18 * 86400))
        ]
    }

    private func xiaomiMetrics(now: Date) -> [NormalizedUsageMetric] {
        [
            progressMetric(id: "plan-total", label: "套餐总量", percent: 38, windowEnd: now.addingTimeInterval(12 * 86400))
        ]
    }

    private func balanceOnlyMetrics() -> [NormalizedUsageMetric] {
        [
            NormalizedUsageMetric(
                id: "balance",
                label: "余额",
                value: Decimal(string: "12345.67") ?? 0,
                unit: .currency,
                presentation: .balance,
                semantic: .balance,
                currencyCode: "CNY",
                healthState: .normal
            )
        ]
    }

    private func newAPIMetrics() -> [NormalizedUsageMetric] {
        [
            NormalizedUsageMetric(
                id: "today-token",
                label: "今日 Token",
                value: 1200,
                unit: .token,
                presentation: .value,
                semantic: .value,
                healthState: .normal
            ),
            NormalizedUsageMetric(
                id: "one-day-token",
                label: "近 24 小时 Token",
                value: 3400,
                unit: .token,
                presentation: .value,
                semantic: .value,
                healthState: .normal
            )
        ]
    }

    // MARK: - 既有辅助

    private func progressMetric(
        id: String,
        label: String,
        percent: Double,
        windowEnd: Date?
    ) -> NormalizedUsageMetric {
        let used = Decimal(percent)
        return NormalizedUsageMetric(
            id: id,
            label: label,
            used: used,
            limit: 100,
            remaining: 100 - used,
            unit: .request,
            windowEnd: windowEnd,
            presentation: .progress,
            semantic: .usedQuota,
            healthState: .normal
        )
    }
}
