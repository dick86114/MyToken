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

        // 右侧距卡片边 12–14pt，不顶右边框；所有列固定等宽（52–56pt）且列距一致。
        XCTAssertGreaterThanOrEqual(MinimalUsageCardMetrics.cardHorizontalPadding, 12)
        XCTAssertLessThanOrEqual(MinimalUsageCardMetrics.cardHorizontalPadding, 14)
        XCTAssertEqual(MinimalUsageCardMetrics.cardHorizontalPadding, 12, accuracy: 0.01)
        XCTAssertGreaterThanOrEqual(MinimalUsageCardMetrics.columnWidth, 52)
        XCTAssertLessThanOrEqual(MinimalUsageCardMetrics.columnWidth, 56)
        XCTAssertEqual(MinimalUsageCardMetrics.columnWidth, 54, accuracy: 0.01)
        XCTAssertEqual(MinimalUsageCardMetrics.columnSpacing, 10, accuracy: 0.01)
        XCTAssertEqual(
            MinimalUsageCardMetrics.usageAreaWidth(2),
            2 * MinimalUsageCardMetrics.columnWidth + MinimalUsageCardMetrics.columnSpacing,
            accuracy: 0.01
        )
        XCTAssertEqual(
            MinimalUsageCardMetrics.usageAreaWidth(3),
            3 * MinimalUsageCardMetrics.columnWidth
                + 2 * MinimalUsageCardMetrics.columnSpacing,
            accuracy: 0.01
        )
        XCTAssertEqual(MinimalUsageCardMetrics.usageAreaWidth(0), 0, accuracy: 0.01)

        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "MinimalUsageCardView.swift"
        ])
        // 左侧 logo + 别名占剩余宽度，右侧用量区以固定宽度整体右对齐。
        XCTAssertTrue(source.contains(
            "HStack(alignment: .center, spacing: MinimalUsageCardMetrics.headerContentSpacing)"
        ))
        XCTAssertTrue(source.contains(
            "HStack(alignment: .center, spacing: MinimalUsageCardMetrics.headerSpacing)"
        ))
        XCTAssertTrue(source.contains(
            ".frame(maxWidth: .infinity, alignment: .leading)"
        ))
        XCTAssertTrue(source.contains("contentRow\n                .layoutPriority(1)"))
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
        // 每列固定等宽，列内进度条随列宽等长；列行本身按固定内容宽度贴右。
        XCTAssertTrue(source.contains(
            ".frame(width: MinimalUsageCardMetrics.columnWidth, alignment: .leading)"
        ))
        XCTAssertTrue(source.contains(
            "HStack(alignment: .center, spacing: MinimalUsageCardMetrics.columnSpacing)"
        ))
        XCTAssertTrue(source.contains(
            ".fixedSize(horizontal: true, vertical: false)"
        ))
        XCTAssertFalse(source.contains(".frame(maxWidth: .infinity, alignment: .leading)\n    }"))
        XCTAssertFalse(source.contains("statusDot"))
        XCTAssertFalse(source.contains("statusDotSize"))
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
        // 余额型行同样跟随右侧用量区右对齐，不强制左对齐铺满。
        let balanceRow = try XCTUnwrap(
            source.range(of: "struct MinimalBalanceRow: View")
        )
        let balanceSlice = source[balanceRow.lowerBound...]
        XCTAssertFalse(balanceSlice.contains("frame(maxWidth: .infinity, alignment: .leading)"))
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
        XCTAssertEqual(fullColumns[0].resetText, "剩 2h")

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
        XCTAssertEqual(glmColumns[0].resetText, "剩 2h13m")
        XCTAssertEqual(glmColumns[1].resetText, "剩 4d02h")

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
        XCTAssertEqual(openColumns[0].resetText, "剩 1h58m")
        XCTAssertEqual(openColumns[1].resetText, "剩 6d11h")

        // 聚合型极简卡不渲染行尾余额，无障碍摘要也不含余额。
        let openLabel = MinimalUsageCardPresentation.accessibilityLabel(
            displayName: "OpenDesign",
            hasSnapshot: true,
            content: aggregate
        )
        XCTAssertFalse(openLabel.contains("余额"))
        XCTAssertFalse(openLabel.contains("$"))
        XCTAssertFalse(openLabel.contains("1.20"))
        XCTAssertTrue(openLabel.contains("5h"))
        XCTAssertTrue(openLabel.contains("剩 1h58m"))
        XCTAssertTrue(openLabel.contains("周"))
        XCTAssertTrue(openLabel.contains("剩 6d11h"))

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
        guard case let .windows(columns) = model else {
            return XCTFail("应渲染为窗口列")
        }
        let column = columns[0]
        XCTAssertNil(column.valueText)
        XCTAssertEqual(column.resetText, "剩 2h")
        XCTAssertFalse((column.title + (column.resetText ?? "")).contains("%"))
    }

    func test极简视图无独立刷新按钮且点击logo刷新不渲染百分比文案() throws {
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
        // 极简卡片只以条长和颜色表达进度，不渲染任何百分比数字。
        XCTAssertFalse(source.contains("displayPercentText"))
        XCTAssertFalse(source.contains("compactPercentText"))
        XCTAssertFalse(source.contains("%"))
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
