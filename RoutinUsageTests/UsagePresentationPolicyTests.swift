import XCTest
@testable import RoutinUsage

final class UsagePresentationPolicyTests: XCTestCase {
    func test供应商栅格策略过滤GLMZCode并按供应商分栏() {
        func metric(_ id: String) -> NormalizedUsageMetric {
            NormalizedUsageMetric(
                id: id,
                label: id,
                unit: .request,
                presentation: .value,
                semantic: .value
            )
        }

        let metrics = [
            metric("five-hour"),
            metric("weekly"),
            metric("model-calls"),
            metric("zcode-mcp")
        ]

        XCTAssertEqual(
            UsageMetricGridPolicy.layout(providerID: .glm, metrics: metrics),
            UsageMetricGridLayout(
                metrics: [
                    metric("five-hour"),
                    metric("weekly"),
                    metric("model-calls"),
                    metric("zcode-mcp")
                ],
                columns: 2,
                showsAmountDetails: false
            )
        )
        XCTAssertEqual(UsageMetricGridPolicy.layout(providerID: .volcengine, metrics: metrics).columns, 3)
        XCTAssertEqual(UsageMetricGridPolicy.layout(providerID: .deepseek, metrics: metrics).columns, 2)
        XCTAssertEqual(UsageMetricGridPolicy.layout(providerID: .routin, metrics: metrics).columns, 2)
        XCTAssertEqual(UsageMetricGridPolicy.layout(providerID: .newAPI, metrics: metrics).columns, 2)

        let xiaomiMetrics = [
            NormalizedUsageMetric(
                id: "plan-total",
                label: "套餐总量",
                unit: .request,
                presentation: .progress,
                semantic: .usedQuota
            ),
            NormalizedUsageMetric(
                id: "plan-status",
                label: "订阅状态",
                unit: .boolean,
                presentation: .status,
                semantic: .status
            )
        ]
        let xiaomiLayout = UsageMetricGridPolicy.layout(
            providerID: .xiaomi,
            metrics: xiaomiMetrics
        )
        XCTAssertEqual(xiaomiLayout.metrics.map(\.id), ["plan-total"])
        XCTAssertEqual(xiaomiLayout.columns, 1)
    }

    func test简洁模式按供应商返回写死字段() {
        XCTAssertEqual(
            UsageCardDensityPolicy.compactSpec(providerID: .routin, metadata: [:]).metricIDs,
            ["fiveHour", "weekly"]
        )
        XCTAssertEqual(
            UsageCardDensityPolicy.compactSpec(
                providerID: .routin,
                metadata: ["usageKind": "tokenPack"]
            ).metricIDs,
            ["token"]
        )
        XCTAssertEqual(
            UsageCardDensityPolicy.compactSpec(providerID: .deepseek, metadata: [:]).metricIDs,
            ["balance"]
        )
        XCTAssertEqual(
            UsageCardDensityPolicy.compactSpec(
                providerID: .xiaomi,
                metadata: ["usageKind": "api"]
            ).metricIDs,
            ["account-balance"]
        )
        let xiaomiPlan = UsageCardDensityPolicy.compactSpec(
            providerID: .xiaomi,
            metadata: ["usageKind": "plan"]
        )
        XCTAssertEqual(xiaomiPlan.metricIDs, ["plan-total"])
        XCTAssertFalse(xiaomiPlan.showsResetTime)
        XCTAssertEqual(
            UsageCardDensityPolicy.compactSpec(providerID: .glm, metadata: [:]).metricIDs,
            ["five-hour", "weekly"]
        )
        XCTAssertEqual(
            UsageCardDensityPolicy.compactSpec(providerID: .volcengine, metadata: [:]).metricIDs,
            ["fiveHour", "weekly", "monthly"]
        )
        XCTAssertEqual(
            UsageCardDensityPolicy.compactSpec(providerID: .newAPI, metadata: [:]).metricIDs,
            ["today-token", "one-day-token", "seven-day-token", "thirty-day-token"]
        )
        XCTAssertEqual(
            UsageCardDensityPolicy.compactSpec(providerID: .commandCode, metadata: [:]).metricIDs,
            ["five-hour", "weekly", "credit-progress"]
        )
        XCTAssertEqual(
            UsageCardDensityPolicy.compactSpec(providerID: .opencode, metadata: [:]).metricIDs,
            ["fiveHour", "weekly", "monthly"]
        )
        XCTAssertTrue(
            UsageCardDensityPolicy.compactSpec(providerID: .opencode, metadata: [:]).showsResetTime
        )
        XCTAssertTrue(
            UsageCardDensityPolicy.compactSpec(providerID: .glm, metadata: [:]).showsResetTime
        )
    }

    func test简洁模式指标按短周期到长周期排序() {
        func metric(_ id: String) -> NormalizedUsageMetric {
            NormalizedUsageMetric(
                id: id,
                label: id,
                unit: .currency,
                presentation: .progress,
                semantic: .usedQuota
            )
        }

        let ordered = UsageCardDensityPolicy.orderedMetrics(
            providerID: .commandCode,
            metadata: [:],
            metrics: [
                metric("credit-progress"),
                metric("weekly"),
                metric("five-hour"),
                metric("request-count")
            ]
        )

        XCTAssertEqual(ordered.map(\.id), ["five-hour", "weekly", "credit-progress"])

        let volcengine = UsageCardDensityPolicy.orderedMetrics(
            providerID: .volcengine,
            metadata: [:],
            metrics: [
                metric("monthly"),
                metric("fiveHour"),
                metric("weekly")
            ]
        )

        XCTAssertEqual(volcengine.map(\.id), ["fiveHour", "weekly", "monthly"])
    }

    func testOpenCodeMetricsUseDollarFormattingAndResetTime() throws {
        let metrics = [
            "fiveHour", "weekly", "monthly"
        ].map { id in
            NormalizedUsageMetric(
                id: id,
                label: id,
                used: 1,
                limit: 4,
                remaining: 3,
                unit: .currency,
                windowEnd: Date(timeIntervalSince1970: 1_000),
                presentation: .progress,
                semantic: .usedQuota,
                currencyCode: "$"
            )
        }

        let layout = UsageMetricGridPolicy.layout(providerID: .opencode, metrics: metrics)

        XCTAssertEqual(layout.metrics.map(\.id), ["fiveHour", "weekly", "monthly"])
        XCTAssertEqual(layout.columns, 3)
        XCTAssertTrue(layout.metrics.allSatisfy { $0.currencyCode == "$" })
        XCTAssertTrue(layout.metrics.allSatisfy { $0.windowEnd != nil })

        let source = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("NormalizedUsageMetricGrid.swift"),
            encoding: .utf8
        )
        XCTAssertTrue(source.contains("case .opencode:"))
    }

    func testOpenCodeCredentialFormUsesConsoleAPIKeyLabel() throws {
        let source = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("CredentialEditorView.swift"),
            encoding: .utf8
        )

        XCTAssertTrue(source.contains(#"return "OpenCode Console API Key""#))
        XCTAssertTrue(source.contains("SettingsLabeledTextField("))
        XCTAssertTrue(source.contains("isSecret: true"))
        XCTAssertTrue(source.contains("credentialGroupSubtitle"))
    }

    func testOpenCodeSubscriptionEndLabelDistinguishesRenewalAndExpiry() {
        XCTAssertEqual(
            UsageRowPresentation.subscriptionEndLabel(
                providerID: .opencode,
                billingMode: "自动续费"
            ),
            "续费"
        )
        XCTAssertEqual(
            UsageRowPresentation.subscriptionEndLabel(
                providerID: .opencode,
                billingMode: "取消续订"
            ),
            "到期"
        )
        XCTAssertEqual(
            UsageRowPresentation.subscriptionEndLabel(
                providerID: .routin,
                billingMode: "自动续费"
            ),
            "订阅结束"
        )
    }

    func test弹窗为CommandCode接入专用指标视图() throws {
        let source = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("UsageRowView.swift"),
            encoding: .utf8
        )

        XCTAssertTrue(source.contains("providerID == .commandCode"))
        XCTAssertTrue(source.contains("CommandCodeUsageMetricsView("))
        let detailSource = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("Settings")
                .appendingPathComponent("CredentialDetailsView.swift"),
            encoding: .utf8
        )
        XCTAssertTrue(detailSource.contains("CommandCodeUsageMetricsView("))
        XCTAssertTrue(detailSource.contains("providerID == .commandCode"))
    }

    func testCommandCode指标按三行布局排列并隐藏额外摘要() {
        let metrics = [
            "credit-progress", "credit-balance", "monthly-remaining",
            "purchased-remaining", "free-remaining", "period-spent",
            "request-count", "five-hour", "weekly"
        ].map { id in
            NormalizedUsageMetric(
                id: id,
                label: id,
                unit: .currency,
                presentation: .value,
                semantic: .value
            )
        }

        let layout = CommandCodeMetricLayoutPolicy.layout(metrics: metrics)

        XCTAssertEqual(layout.fiveHour?.id, "five-hour")
        XCTAssertEqual(layout.weekly?.id, "weekly")
        XCTAssertEqual(layout.monthly?.id, "credit-progress")
        XCTAssertEqual(layout.requestCount?.id, "request-count")
        XCTAssertEqual(layout.purchasedRemaining?.id, "purchased-remaining")
        XCTAssertEqual(layout.freeRemaining?.id, "free-remaining")
        XCTAssertEqual(layout.displayedMetrics.map(\.id), [
            "five-hour", "weekly", "credit-progress", "request-count",
            "purchased-remaining", "free-remaining"
        ])
    }

    func testCommandCode周期详情按纵向顺序输出四行() throws {
        let now = Date(timeIntervalSince1970: 1_789_048_800)
        let metric = NormalizedUsageMetric(
            id: "five-hour",
            label: "5 小时",
            used: 2.56,
            limit: 14,
            remaining: 11.44,
            unit: .currency,
            windowEnd: now.addingTimeInterval(23 * 60),
            presentation: .progress,
            semantic: .usedQuota,
            currencyCode: "$"
        )

        let lines = CommandCodeMetricLayoutPolicy.progressDetailLines(for: metric, now: now)

        XCTAssertEqual(lines.map(\.text), [
            "已用 $2.56 / $14.00",
            "剩余 $11.44",
            "重置 \(UsageFormatter.resetTime(metric.windowEnd!, now: now))",
            "剩余 23分钟"
        ])
        XCTAssertTrue(lines.last?.highlights == true)
    }

    func testCommandCode摘要卡保留请求次数并使用详情行() throws {
        let source = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("CommandCodeUsageMetricsView.swift"),
            encoding: .utf8
        )

        XCTAssertFalse(source.contains("额度单位：美元（USD）"))
        XCTAssertTrue(source.contains("private var summaryMetricsCell: some View"))
        XCTAssertTrue(source.contains("case .card:"))
        XCTAssertTrue(source.contains("requestCountSummaryCell(layout.requestCount)"))
        XCTAssertTrue(source.contains("case .details:"))
        XCTAssertTrue(source.contains("requestCountCell(layout.requestCount)"))
        XCTAssertTrue(source.contains("valueCell(layout.purchasedRemaining, fallbackLabel: \"购买剩余\")"))
        XCTAssertTrue(source.contains("valueCell(layout.freeRemaining, fallbackLabel: \"赠送剩余\")"))
        XCTAssertTrue(source.contains("Text(metric.label.isEmpty ? \"累计请求\" : metric.label)"))
        XCTAssertTrue(source.contains("progressDetailStack(metric)"))
        let creditMetric = NormalizedUsageMetric(
            id: "purchased-remaining",
            label: "购买剩余",
            value: Decimal(3800),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )
        XCTAssertEqual(CommandCodeUsageMetricsText.valueCell(creditMetric), "3.8k 积分")
        XCTAssertEqual(CommandCodeUsageMetricsText.valueCellAccessibility(creditMetric), "3,800 积分")
        XCTAssertEqual(
            CommandCodeUsageMetricsText.summaryAmount(creditMetric, label: "购买剩余"),
            "3.8k 积分"
        )
    }

    func testCommandCode月卡片复用重置和剩余时长详情() throws {
        let source = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("CommandCodeUsageMetricsView.swift"),
            encoding: .utf8
        )
        let monthlyStart = try XCTUnwrap(source.range(of: "private func monthlyCell("))
        let monthlyEnd = try XCTUnwrap(
            source.range(
                of: "private func requestCountCell(",
                range: monthlyStart.lowerBound..<source.endIndex
            )
        )
        let monthly = source[monthlyStart.lowerBound..<monthlyEnd.lowerBound]

        XCTAssertTrue(monthly.contains("progressDetailStack(metric)"))
    }

    func testCommandCode金额四舍五入保留两位小数() {
        XCTAssertEqual(
            CommandCodeMetricFormatter.amount(Decimal(string: "12.345")),
            "12.35"
        )
        XCTAssertEqual(
            CommandCodeMetricFormatter.amount(Decimal(string: "7.2")),
            "7.20"
        )
    }

    func test弹窗按供应商使用统一栅格并隐藏GLMZCode指标() throws {
        let popoverRow = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("UsageRowView.swift"),
            encoding: .utf8
        )

        XCTAssertTrue(popoverRow.contains("UsageMetricGridPolicy.layout("))
        XCTAssertTrue(popoverRow.contains("NormalizedUsageMetricGrid("))
        XCTAssertFalse(popoverRow.contains("ForEach(snapshot.normalizedMetrics)"))
    }

    func test凭证管理页保持轻量且不复制完整用量栅格() throws {
        let source = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("Settings")
                .appendingPathComponent("CredentialManagementView.swift"),
            encoding: .utf8
        )

        XCTAssertFalse(source.contains("UsageMetricGridPolicy.layout("))
        XCTAssertFalse(source.contains("NormalizedUsageMetricGrid("))
    }

    func test通用用量卡片使用Routin小字号并完整单独显示重置时间() throws {
        let source = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("NormalizedUsageMetricGrid.swift"),
            encoding: .utf8
        )

        XCTAssertTrue(
            source.contains(".font(.system(size: visualStyle.valueLabelSize))")
        )
        XCTAssertFalse(source.contains(".font(.body)"))
        XCTAssertTrue(
            source.contains("Text(\"重置 \\(UsageFormatter.fullDateTime(windowEnd))\")")
        )
        XCTAssertTrue(source.contains("case .relativeDuration"))
        XCTAssertTrue(
            source.contains("UsageFormatter.remainingDurationText(until: windowEnd, now: now)")
        )
        XCTAssertTrue(
            source.contains("UsageFormatter.shouldHighlightRemainingDuration(")
        )
        XCTAssertTrue(
            source.contains("? CompactPopoverPalette.positive(colorScheme) : Color.secondary")
        )
        XCTAssertTrue(source.contains("case .relativeDuration"))
        XCTAssertTrue(
            source.contains("UsageFormatter.remainingDurationText(until: windowEnd, now: now)")
        )
    }

    func test简洁进度格只渲染重置时刻() throws {
        let source = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage/Views/NormalizedUsageMetricGrid.swift"),
            encoding: .utf8
        )

        XCTAssertTrue(source.contains("case .resetTimeOnly"))
        XCTAssertTrue(source.contains("UsageFormatter.resetTime(windowEnd, now: now)"))
    }

    func test弹窗通用卡片按Routin逻辑显示重置剩余时长() throws {
        let source = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("UsageRowView.swift"),
            encoding: .utf8
        )

        XCTAssertTrue(source.contains("normalizedMetricsContent(snapshot: snapshot, now: now)"))
        XCTAssertTrue(source.contains("resetTimeStyle: .relativeDuration"))
        XCTAssertTrue(source.contains("now: now"))
    }

    func test弹窗卡片按密度渲染并默认完整以免详情页误伤() throws {
        let row = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage/Views/UsageRowView.swift"),
            encoding: .utf8
        )
        let popover = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage/Views/UsagePopoverView.swift"),
            encoding: .utf8
        )

        XCTAssertTrue(row.contains("var density: UsageCardDensity = .full"))
        XCTAssertTrue(popover.contains("density: .compact"))
        XCTAssertTrue(popover.contains("density: .full"))
        XCTAssertTrue(popover.contains("density: density"))
        XCTAssertFalse(row.contains("groupMultiplierText(currentGroupMultiplier)"))
    }

    func test弹窗完整GLM默认收起并在展开后显示补充信息() throws {
        let row = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage/Views/UsageRowView.swift"),
            encoding: .utf8
        )

        XCTAssertTrue(row.contains("showsSupplementaryMetrics: isDetailsExpanded"))
        XCTAssertTrue(row.contains("visualStyle: .popover"))
        XCTAssertTrue(row.contains("onTapGesture"))
        XCTAssertTrue(row.contains("chevron.down"))
    }

    func test完整卡片保留内边距() throws {
        let row = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage/Views/UsageRowView.swift"),
            encoding: .utf8
        )
        let fullStart = try XCTUnwrap(row.range(of: "private func fullCard(now: Date)"))
        let compactStart = try XCTUnwrap(row.range(of: "private func compactCard(now: Date)"))
        let fullBody = row[fullStart.lowerBound..<compactStart.lowerBound]

        XCTAssertTrue(fullBody.contains(".padding(.vertical, 10)"))
        XCTAssertTrue(fullBody.contains(".padding(.horizontal, CompactPopoverMetrics.fullCardHorizontalPadding)"))
    }

    func test简洁卡片统一纵向排列指标() throws {
        let sections = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage/Views/ProviderUsageMetricSections.swift"),
            encoding: .utf8
        )
        let command = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage/Views/CommandCodeUsageMetricsView.swift"),
            encoding: .utf8
        )
        let row = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage/Views/UsageRowView.swift"),
            encoding: .utf8
        )
        let details = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage/Views/Settings/CredentialDetailsView.swift"),
            encoding: .utf8
        )

        XCTAssertFalse(sections.contains("var density: UsageCardDensity"))
        XCTAssertFalse(command.contains("var density: UsageCardDensity"))
        XCTAssertTrue(row.contains("func compactCard(now: Date)"))
        XCTAssertTrue(row.contains("func compactMetricRow(_ metric: NormalizedUsageMetric, now: Date)"))
        XCTAssertTrue(row.contains("UsageCardDensityPolicy.orderedMetrics("))
        XCTAssertFalse(details.contains("density: .compact"))
    }

    func test弹窗供应商信息显示供应商与套餐() throws {
        XCTAssertEqual(
            UsageRowPresentation.subscriptionDescription(providerID: .glm, planName: "Coding Plan"),
            "GLM · Coding Plan"
        )
        XCTAssertEqual(
            UsageRowPresentation.subscriptionDescription(providerID: .routin, planName: "成长版"),
            "Routin · 成长版"
        )
        XCTAssertEqual(
            UsageRowPresentation.subscriptionDescription(providerID: .routin, planName: ""),
            "Routin"
        )
    }

    func test供应商副标题组合套餐计费币种并去重() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let openCodeConfiguration = KeyConfiguration(
            id: UUID(),
            name: "洋2",
            keySuffix: "8F2A",
            sortOrder: 0,
            providerID: .opencode
        )
        let openCodeSnapshot = UsageSnapshot(
            planName: "OpenCode Go Plus",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            billingMode: "自动续费"
        )
        XCTAssertEqual(
            UsageRowPresentation.accountDescription(
                configuration: openCodeConfiguration,
                snapshot: openCodeSnapshot
            ),
            "OpenCode · Go Plus · 自动续费"
        )

        let deepSeekConfiguration = KeyConfiguration(
            id: UUID(),
            name: "亮",
            keySuffix: "8F2A",
            sortOrder: 0,
            providerID: .deepseek
        )
        let balance = NormalizedUsageMetric(
            id: "balance",
            label: "余额",
            value: 18.16,
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "CNY",
            healthState: .normal
        )
        let deepSeekSnapshot = UsageSnapshot(
            planName: "API 余额",
            kind: .tokenPack,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            metrics: [balance]
        )
        XCTAssertEqual(
            UsageRowPresentation.accountDescription(
                configuration: deepSeekConfiguration,
                snapshot: deepSeekSnapshot
            ),
            "DeepSeek · API 余额 · CNY"
        )

        let xiaomiConfiguration = KeyConfiguration(
            id: UUID(),
            name: "亮",
            keySuffix: "8F2A",
            sortOrder: 0,
            providerID: .xiaomi,
            metadata: ["usageKind": "api"]
        )
        let xiaomiSnapshot = UsageSnapshot(
            planName: "按量计费",
            kind: .tokenPack,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            billingMode: "按量计费",
            metrics: [balance]
        )
        XCTAssertEqual(
            UsageRowPresentation.accountDescription(
                configuration: xiaomiConfiguration,
                snapshot: xiaomiSnapshot
            ),
            "小米 MiMo · 按量计费 · CNY"
        )
    }

    func testCommandCode完整视图隐藏冗余剩余时长() {
        let metric = NormalizedUsageMetric(
            id: "five-hour",
            label: "5 小时",
            used: 1,
            limit: 4,
            remaining: 3,
            unit: .currency,
            windowEnd: Date(timeIntervalSince1970: 1_800_000_000),
            presentation: .progress,
            semantic: .usedQuota,
            currencyCode: "USD"
        )

        XCTAssertEqual(
            CommandCodeMetricLayoutPolicy.progressDetailLines(
                for: metric,
                now: Date(timeIntervalSince1970: 1_799_999_000),
                showsRemainingDuration: false
            ).count,
            3
        )
    }

    func test凭证卡片供应商名称恢复官网链接交互() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsageRowView.swift"
        ])

        let identityStart = try XCTUnwrap(source.range(of: "private func compactIdentity"))
        let identityEnd = try XCTUnwrap(
            source.range(
                of: "private var compactActionButtons",
                range: identityStart.lowerBound..<source.endIndex
            )
        )
        let identity = String(source[identityStart.lowerBound..<identityEnd.lowerBound])

        XCTAssertFalse(identity.contains("Text(UsageRowPresentation.subscriptionDescription("))
        XCTAssertTrue(identity.contains("providerSubtitle"))
        XCTAssertFalse(identity.contains(".lineLimit(showsPlanBelowProvider ? 1 : 2)"))
        XCTAssertFalse(identity.contains("VStack(alignment: .leading, spacing: 1)"))
        XCTAssertFalse(identity.contains("HStack(alignment: .firstTextBaseline, spacing: 3)"))

        let balanceStart = try XCTUnwrap(source.range(of: "private func compactBalanceCard"))
        let headerStart = try XCTUnwrap(source.range(of: "private func compactHeader"))
        let balanceCard = String(source[balanceStart.lowerBound..<headerStart.lowerBound])
        XCTAssertTrue(balanceCard.contains("compactHeader()"))
        XCTAssertTrue(balanceCard.contains("CompactBalanceStrip("))
        XCTAssertFalse(balanceCard.contains("caption: balanceCaption"))
        XCTAssertFalse(balanceCard.contains("caption:"))
        XCTAssertFalse(balanceCard.contains("compactIdentity(showsPlanBelowProvider: true"))

        let standardStart = try XCTUnwrap(source.range(of: "private func compactStandardCard"))
        let standardCard = String(source[standardStart.lowerBound..<balanceStart.lowerBound])
        XCTAssertTrue(standardCard.contains("compactHeader()"))

        let headerEnd = try XCTUnwrap(
            source.range(
                of: "private func compactIdentity",
                range: headerStart.lowerBound..<source.endIndex
            )
        )
        let header = String(source[headerStart.lowerBound..<headerEnd.lowerBound])
        XCTAssertTrue(header.contains("compactIdentity()"))
        XCTAssertFalse(header.contains("remainingText"))

        let componentStart = try XCTUnwrap(source.range(of: "private struct ProviderWebsiteLink"))
        let component = String(source[componentStart.lowerBound...])
        XCTAssertTrue(component.contains("Link(destination: destination)"))
        XCTAssertTrue(component.contains("Text(subtitle)"))
        XCTAssertTrue(component.contains(".help(\"打开 \\(providerName) 官网\")"))
        XCTAssertTrue(component.contains("Image(systemName: \"arrow.up.right\")"))
        XCTAssertFalse(component.contains("Capsule()"))
        XCTAssertTrue(component.contains("NSCursor.pointingHand.push()"))
        XCTAssertTrue(component.contains("NSCursor.pop()"))
        XCTAssertTrue(component.contains(".onDisappear"))

        let subtitleStart = try XCTUnwrap(source.range(of: "func providerSubtitle"))
        let subtitleEnd = try XCTUnwrap(
            source.range(
                of: "var avatarWithStatus",
                range: subtitleStart.lowerBound..<source.endIndex
            )
        )
        let subtitle = String(source[subtitleStart.lowerBound..<subtitleEnd.lowerBound])
        XCTAssertTrue(subtitle.contains("UsageRowPresentation.accountDescription("))
        XCTAssertTrue(subtitle.contains("ProviderWebsiteLink("))
    }

    func test设置窗口存在时显示Dock图标关闭后恢复菜单栏形态() throws {
        let coordinator = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("App")
                .appendingPathComponent("SettingsWindowActivationPolicy.swift"),
            encoding: .utf8
        )
        let app = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("App")
                .appendingPathComponent("RoutinUsageApp.swift"),
            encoding: .utf8
        )
        let settings = try String(
            contentsOf: URL(fileURLWithPath: #filePath)
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("RoutinUsage")
                .appendingPathComponent("Views")
                .appendingPathComponent("Settings")
                .appendingPathComponent("SettingsWindowView.swift"),
            encoding: .utf8
        )

        XCTAssertTrue(coordinator.contains(".regular : .accessory"))
        XCTAssertTrue(app.contains("SettingsWindowActivationPolicy.refresh()"))
        XCTAssertTrue(settings.contains("SettingsWindowDockIconAnchor()"))
    }
}
