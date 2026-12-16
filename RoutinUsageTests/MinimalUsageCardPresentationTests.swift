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
        XCTAssertTrue(source.contains("arrow.up.right.square"))
        XCTAssertTrue(source.contains("BalanceCompositionPolicy"))

        // 极简卡片只以条长和颜色表达进度，不渲染任何百分比数字。
        XCTAssertFalse(source.contains("displayPercentText"))
        XCTAssertFalse(source.contains("compactPercentText"))
        XCTAssertFalse(source.contains("%"))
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

        XCTAssertTrue(segmented.contains("UsageCardDensity.allCases"))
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
