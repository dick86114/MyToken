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

    func test极简单行布局度量满足32pt与跨卡对齐约束() throws {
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
        XCTAssertEqual(
            MinimalUsageCardMetrics.headerWidth,
            MinimalUsageCardMetrics.avatarSize
                + MinimalUsageCardMetrics.nameWidth
                + MinimalUsageCardMetrics.actionSize
                + MinimalUsageCardMetrics.headerSpacing * 2,
            accuracy: 0.01
        )
        XCTAssertEqual(MinimalUsageCardMetrics.headerWidth, 108, accuracy: 0.01)

        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "MinimalUsageCardView.swift"
        ])
        // 头部与用量内容在同一水平行、垂直居中。
        XCTAssertTrue(source.contains(
            "HStack(alignment: .center, spacing: MinimalUsageCardMetrics.headerContentSpacing)"
        ))
        XCTAssertTrue(source.contains("header\n            contentRow"))
        // v4：名称列与头部定宽，跨卡用量列左边缘对齐。
        XCTAssertTrue(source.contains(
            ".frame(width: MinimalUsageCardMetrics.nameWidth, alignment: .leading)"
        ))
        XCTAssertTrue(source.contains(
            ".frame(width: MinimalUsageCardMetrics.headerWidth, height: MinimalUsageCardMetrics.cardContentHeight)"
        ))
        // v4：头部顺序为 logo → 别名 → 悬停刷新按钮，无状态圆点、无右侧双按钮槽位。
        let headerStart = try XCTUnwrap(
            source.range(of: "private var header: some View")
        ).lowerBound
        let headerEnd = try XCTUnwrap(
            source.range(of: "private var refreshButton: some View")
        ).lowerBound
        let headerSlice = source[headerStart..<headerEnd]
        let logoIndex = try XCTUnwrap(headerSlice.range(of: "logoButton")).lowerBound
        let nameIndex = try XCTUnwrap(
            headerSlice.range(of: "Text(state.configuration.displayName)")
        ).lowerBound
        let refreshIndex = try XCTUnwrap(
            headerSlice.range(of: "refreshButton")
        ).lowerBound
        XCTAssertTrue(logoIndex < nameIndex)
        XCTAssertTrue(nameIndex < refreshIndex)
        XCTAssertFalse(headerSlice.contains("Spacer"))
        XCTAssertFalse(source.contains("statusDot"))
        XCTAssertFalse(source.contains("statusDotSize"))
        XCTAssertFalse(source.contains("actionSlotWidth"))
        // 列等宽、垂直居中，聚合型余额固定宽度收在行尾。
        XCTAssertTrue(source.contains(
            "HStack(alignment: .center, spacing: MinimalUsageCardMetrics.columnSpacing)"
        ))
        XCTAssertTrue(source.contains(".frame(maxWidth: .infinity, alignment: .leading)"))
        XCTAssertTrue(source.contains(".fixedSize(horizontal: true, vertical: false)"))
        XCTAssertFalse(source.contains(".padding(.top, 13)"))
        // 列内：上方小字行「周期左 · 重置右」，下方 5pt 进度条。
        XCTAssertTrue(source.contains("Spacer(minLength: 1)"))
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
        guard case let .windows(fullColumns, fullTrailing) = full else {
            return XCTFail("CommandCode 带窗口指标时应展示三列")
        }
        XCTAssertEqual(fullColumns.map(\.id), ["five-hour", "weekly", "credit-progress"])
        XCTAssertEqual(fullColumns.map(\.title), ["5h", "周", "月"])
        XCTAssertEqual(fullColumns[0].resetText, "剩 2h")
        XCTAssertNil(fullTrailing)

        let monthlyOnly = MinimalUsageCardPresentation.content(
            providerID: .commandCode,
            metadata: [:],
            metrics: [creditProgress],
            now: now
        )
        guard case let .windows(monthColumns, _) = monthlyOnly else {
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
        guard case let .windows(glmColumns, glmTrailing) = glm else {
            return XCTFail("GLM 应渲染为窗口列")
        }
        XCTAssertEqual(glmColumns.map(\.id), ["five-hour", "weekly"])
        XCTAssertEqual(glmColumns.map(\.title), ["5h", "周"])
        XCTAssertEqual(glmColumns[0].resetText, "剩 2h13m")
        XCTAssertEqual(glmColumns[1].resetText, "剩 4d02h")
        XCTAssertNil(glmTrailing)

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
        guard case let .windows(volcColumns, _) = volcengine else {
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
        guard case let .windows(stepColumns, _) = stepfun else {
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
        guard case let .windows(xiaomiColumns, _) = xiaomi else {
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
        guard case let .windows(glmNoEndColumns, _) = noWindowEnd else {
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

    func test极简聚合型窗口列后带余额小字且未开通回退余额行() {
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
        guard case let .windows(openColumns, trailing) = aggregate else {
            return XCTFail("OpenDesign 聚合型应渲染窗口列")
        }
        XCTAssertEqual(openColumns.map(\.title), ["5h", "周"])
        XCTAssertEqual(trailing?.amountText, "$1.20")
        XCTAssertEqual(trailing?.id, "balance")
        XCTAssertEqual(openColumns[0].resetText, "剩 1h58m")
        XCTAssertEqual(openColumns[1].resetText, "剩 6d11h")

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
    }

    func test极简紧凑倒计时格式覆盖小时天与结束态() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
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
    }

    func test极简窗口列不暴露百分比数字() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let model = MinimalUsageCardPresentation.content(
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
        guard case let .windows(columns, _) = model else {
            return XCTFail("应渲染为窗口列")
        }
        let column = columns[0]
        XCTAssertNil(column.valueText)
        XCTAssertEqual(column.resetText, "剩 2h")
        XCTAssertFalse((column.title + (column.resetText ?? "")).contains("%"))
    }

    func test极简视图悬停显隐操作按钮且不渲染百分比文案() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "MinimalUsageCardView.swift"
        ])

        XCTAssertTrue(source.contains("UsageMetricProgressBar("))
        XCTAssertTrue(source.contains("CompactAccountAvatar("))
        XCTAssertTrue(source.contains(".onHover"))
        XCTAssertTrue(source.contains(".opacity(isHovered ? 1 : 0)"))
        XCTAssertTrue(source.contains(".allowsHitTesting(isHovered)"))
        XCTAssertTrue(source.contains("arrow.clockwise"))
        // v4：分享/跳转按钮已移除，改为点击供应商 logo 打开官网/控制台。
        XCTAssertFalse(source.contains("arrow.up.right.square"))
        XCTAssertFalse(source.contains("onShare"))
        XCTAssertTrue(source.contains("openURL(url)"))
        XCTAssertTrue(source.contains("pointingHandCursorOnHover()"))
        XCTAssertTrue(source.contains(".help(\"打开 \\(providerName) 官网\")"))
        XCTAssertTrue(source.contains(".accessibilityLabel(\"打开 \\(providerName) 官网\")"))
        XCTAssertTrue(source.contains("RefreshFailurePopover("))
        XCTAssertTrue(source.contains("查看刷新失败详情"))
        XCTAssertTrue(source.contains("showsFailureDetails = true"))
        XCTAssertTrue(source.contains("UsageRowPresentation.providerName("))
        XCTAssertTrue(source.contains("MinimalUsageCardPresentation.logoAction("))
        XCTAssertTrue(source.contains("BalanceCompositionPolicy"))

        // 极简卡片只以条长和颜色表达进度，不渲染任何百分比数字。
        XCTAssertFalse(source.contains("displayPercentText"))
        XCTAssertFalse(source.contains("compactPercentText"))
        XCTAssertFalse(source.contains("%"))
    }

    func test极简logo跳转目标解析与失败态优先() {
        let custom = KeyConfiguration(
            id: UUID(),
            name: "GLM 自定义",
            keySuffix: "",
            sortOrder: 0,
            providerID: .glm,
            credentialKind: .apiKey,
            metadata: ["websiteURL": "https://custom.example/console"]
        )
        let customURL = URL(string: "https://custom.example/console")!
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoDestination(for: custom),
            customURL
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAction(hasError: false, configuration: custom),
            .open(customURL)
        )

        let fallback = KeyConfiguration(
            id: UUID(),
            name: "GLM",
            keySuffix: "",
            sortOrder: 1,
            providerID: .glm,
            credentialKind: .apiKey,
            metadata: [:]
        )
        let glmDefault = URL(string: "https://open.bigmodel.cn")!
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoDestination(for: fallback),
            glmDefault
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAction(hasError: false, configuration: fallback),
            .open(glmDefault)
        )

        let blankWebsite = KeyConfiguration(
            id: UUID(),
            name: "GLM 空官网",
            keySuffix: "",
            sortOrder: 2,
            providerID: .glm,
            credentialKind: .apiKey,
            metadata: ["websiteURL": ""]
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoDestination(for: blankWebsite),
            glmDefault
        )

        let commandCode = KeyConfiguration(
            id: UUID(),
            name: "CommandCode",
            keySuffix: "",
            sortOrder: 3,
            providerID: .commandCode,
            credentialKind: .bearerAPIKey,
            metadata: [:]
        )
        let commandCodeURL = URL(string: "https://commandcode.ai")!
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoDestination(for: commandCode),
            commandCodeURL
        )

        let noDestination = KeyConfiguration(
            id: UUID(),
            name: "New API",
            keySuffix: "",
            sortOrder: 4,
            providerID: .newAPI,
            credentialKind: .bearerAPIKey,
            metadata: [:]
        )
        XCTAssertNil(MinimalUsageCardPresentation.logoDestination(for: noDestination))
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAction(hasError: false, configuration: noDestination),
            .disabled
        )

        // 失败态优先于官网跳转，即便配置了自定义官网。
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAction(hasError: true, configuration: custom),
            .failureDetails
        )
        XCTAssertEqual(
            MinimalUsageCardPresentation.logoAction(hasError: true, configuration: noDestination),
            .failureDetails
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
