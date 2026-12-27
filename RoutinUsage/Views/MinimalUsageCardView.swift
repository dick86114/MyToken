import SwiftUI

enum MinimalUsageCardMetrics {
    /// 卡片内容与左右边框的间距；右侧保持 12–14pt，进度条不顶右边框。
    static let cardHorizontalPadding: CGFloat = 12
    static let cardVerticalPadding: CGFloat = 6
    /// 整卡单行内容高度：13pt 小字行 + 2pt 间距 + 5pt 进度条。
    static let cardContentHeight: CGFloat = 20
    static let headerSpacing: CGFloat = 5
    static let avatarSize: CGFloat = 18
    /// logo 点击/悬停透明热区边长（≥24pt）；负 padding 抵消外扩，视觉头像与布局尺寸保持 18pt。
    static let logoHitTargetSize: CGFloat = 24
    static var logoHitExpansion: CGFloat { (logoHitTargetSize - avatarSize) / 2 }
    /// 刷新中 logo 外圈环形进度的尺寸：以 overlay 方式绘制，不参与布局、不撑开卡片。
    static let logoSpinnerSize: CGFloat = 24
    static let logoSpinnerLineWidth: CGFloat = 1.6
    static let headerContentSpacing: CGFloat = 10
    /// 所有周期列的进度条使用同一固定列宽，条长跨卡/跨列一致。
    static let columnWidth: CGFloat = 54
    static let columnSpacing: CGFloat = 10
    static let usageAreaWidth: (CGFloat) -> CGFloat = { columnCount in
        guard columnCount > 0 else { return 0 }
        return CGFloat(columnCount) * columnWidth
            + CGFloat(columnCount - 1) * columnSpacing
    }
    static let columnTopHeight: CGFloat = 13
    static let columnTopSpacing: CGFloat = 2
    static let barHeight: CGFloat = 5
    static let nameSize: CGFloat = 12
    static let labelSize: CGFloat = 10
    static let resetSize: CGFloat = 9.5
    static let valueSize: CGFloat = 10.5
    static let balanceAmountSize: CGFloat = 14
    static let compositionSize: CGFloat = 10
    static var cardHeight: CGFloat { cardContentHeight + cardVerticalPadding * 2 }
}

/// 极简卡片的纯展示规则：列选择沿用简洁卡清单，进度只交给条长和健康度颜色。
enum MinimalUsageCardPresentation {
    struct Column: Equatable, Identifiable {
        let id: String
        let title: String
        let presentation: NormalizedUsageMetricPresentation
        let metric: NormalizedUsageMetric
        let valueText: String?
        let resetText: String?
    }

    struct Balance: Equatable {
        let id: String
        let amountText: String
        let exactAmountText: String
        let compositionText: String?
    }

    enum Content: Equatable {
        case balance(Balance)
        /// 极简档只展示周期指标列；聚合型（OpenDesign 等）的行尾余额不再渲染。
        case windows(columns: [Column])
    }

    enum LogoAction: Equatable {
        case failureDetails
        case refresh
        case disabled
    }

    /// 极简卡 logo 即刷新入口：刷新中/停用不可点，失败态打开刷新失败详情，其余点击刷新。
    static func logoAction(
        isEnabled: Bool,
        isRefreshing: Bool,
        hasError: Bool
    ) -> LogoAction {
        if !isEnabled || isRefreshing { return .disabled }
        if hasError { return .failureDetails }
        return .refresh
    }

    /// logo 无障碍语义：正常态为「刷新 <别名>」，刷新中/失败/停用直接写入状态。
    static func logoAccessibilityLabel(
        displayName: String,
        isEnabled: Bool,
        isRefreshing: Bool,
        hasError: Bool
    ) -> String {
        if !isEnabled { return "刷新 \(displayName)，已停用" }
        if isRefreshing { return "正在刷新 \(displayName)" }
        if hasError { return "查看刷新失败详情" }
        return "刷新 \(displayName)"
    }

    /// logo 悬停提示：正常态提示刷新，失败态沿用现有失败原因提示。
    static func logoHelpText(
        displayName: String,
        isEnabled: Bool,
        isRefreshing: Bool,
        hasError: Bool,
        failureTooltip: String
    ) -> String {
        if !isEnabled { return "刷新 \(displayName)，已停用" }
        if isRefreshing { return "正在刷新 \(displayName)" }
        if hasError { return failureTooltip }
        return "刷新 \(displayName)"
    }

    static func content(
        providerID: ProviderID,
        metadata: [String: String],
        metrics: [NormalizedUsageMetric],
        now: Date,
        timeZone: TimeZone = .current
    ) -> Content {
        let spec = UsageCardDensityPolicy.compactSpec(
            providerID: providerID,
            metadata: metadata
        )
        let ordered = UsageCardDensityPolicy.orderedMetrics(
            providerID: providerID,
            metadata: metadata,
            metrics: metrics
        )

        if ordered.count == 1, ordered[0].presentation == .balance {
            return .balance(balanceModel(for: ordered[0], metrics: metrics))
        }
        if ordered.isEmpty, let balance = metrics.first(where: { $0.presentation == .balance }) {
            return .balance(balanceModel(for: balance, metrics: metrics))
        }

        let columns = ordered.map { metric in
            let title = columnTitle(for: metric)
            return Column(
                id: metric.id,
                title: title,
                presentation: metric.presentation,
                metric: metric,
                valueText: metric.presentation == .progress ? nil : valueText(for: metric, context: title),
                resetText: metric.presentation == .progress && spec.showsResetTime
                    ? remainingText(until: metric.windowEnd, now: now)
                    : nil
            )
        }

        return .windows(columns: columns)
    }

    /// 卡片总述：余额型含余额与构成；周期列只读各列周期/倒计时/数值，聚合型不再朗读余额。
    static func accessibilityLabel(
        displayName: String,
        hasSnapshot: Bool,
        content: Content
    ) -> String {
        guard hasSnapshot else { return displayName }
        switch content {
        case let .balance(balance):
            if let composition = balance.compositionText {
                return "\(displayName)，余额 \(balance.exactAmountText)，\(composition)"
            }
            return "\(displayName)，余额 \(balance.exactAmountText)"
        case let .windows(columns):
            let parts = columns.map(columnAccessibilityLabel)
            return parts.isEmpty
                ? displayName
                : "\(displayName)，\(parts.joined(separator: "，"))"
        }
    }

    static func columnAccessibilityLabel(_ column: Column) -> String {
        if let resetText = column.resetText {
            return "\(column.title)，\(resetText)"
        }
        if column.presentation != .progress, column.metric.unit == .currency {
            let amount = UsageFormatter.exactCurrencyText(
                column.metric.value,
                currencyCode: column.metric.currencyCode,
                context: column.title
            )
            return "\(column.title)，\(amount)"
        }
        if let valueText = column.valueText, !valueText.isEmpty {
            return "\(column.title)，\(valueText)"
        }
        return column.title
    }

    static func columnTitle(for metric: NormalizedUsageMetric) -> String {
        let identifier = metric.id.lowercased()
        let label = metric.label
        if identifier.hasPrefix("bonus-") || label.contains("加油") {
            return "加油"
        }
        switch identifier {
        case "five-hour", "fivehour":
            return "5h"
        case "weekly":
            return "周"
        case "monthly", "plan-total", "credit-progress":
            return "月"
        case "today-token":
            return "今日"
        case "one-day-token":
            return "24h"
        case "seven-day-token":
            return "7d"
        case "thirty-day-token":
            return "30d"
        default:
            break
        }
        let compactLabel = CompactUsageCardPresentation.compactPeriodLabel(for: metric)
        switch compactLabel {
        case "5小时":
            return "5h"
        case "周":
            return "周"
        case "月":
            return "月"
        default:
            return compactLabel
        }
    }

    /// 紧凑倒计时：沿用现有相对时长拆分，只把文案压成 2h13m / 4d02h 这类短格式。
    static func remainingText(until end: Date?, now: Date) -> String? {
        guard let end else { return nil }
        guard end > now else { return "已结束" }

        let totalMinutes = max(1, Int(end.timeIntervalSince(now) / 60))
        let dayMinutes = 24 * 60
        let days = totalMinutes / dayMinutes
        let remainingMinutes = totalMinutes - days * dayMinutes
        let hours = remainingMinutes / 60
        let minutes = remainingMinutes - hours * 60

        if days > 0 {
            return hours > 0 ? "剩 \(days)d\(twoDigit(hours))h" : "剩 \(days)d"
        }
        if hours > 0 {
            return minutes > 0 ? "剩 \(hours)h\(twoDigit(minutes))m" : "剩 \(hours)h"
        }
        return "剩 \(minutes)m"
    }

    static func valueText(for metric: NormalizedUsageMetric, context: String? = nil) -> String {
        switch metric.presentation {
        case .balance:
            return UsageFormatter.currencyTextWithUnit(
                metric.value,
                currencyCode: metric.currencyCode,
                context: context
            )
        case .value:
            switch metric.unit {
            case .currency:
                return UsageFormatter.currencyTextWithUnit(
                    metric.value,
                    currencyCode: metric.currencyCode,
                    context: context
                )
            case .token:
                return UsageFormatter.compactMetricValue(metric.value)
            case .request, .boolean, .text:
                return UsageFormatter.numberText(metric.value, grouping: true)
            }
        case .status:
            return metric.healthState == .unavailable ? "不可用" : "可用"
        case .progress:
            return ""
        }
    }

    static func balanceCompositionText(
        balance: NormalizedUsageMetric,
        metrics: [NormalizedUsageMetric]
    ) -> String? {
        let compositionMetrics = BalanceCompositionPolicy.compactMetrics(in: metrics)
        guard !compositionMetrics.isEmpty else { return nil }
        let parts = compositionMetrics.map { metric in
            let entry = BalanceCompositionPolicy.compactEntry(for: metric)
            let currencyCode = metric.currencyCode ?? balance.currencyCode
            let amount = UsageFormatter.currencyTextWithUnit(
                metric.value,
                currencyCode: currencyCode,
                context: entry.compactLabel
            )
            return "\(entry.compactLabel) \(amount)"
        }
        return parts.joined(separator: " / ")
    }

    private static func balanceModel(
        for metric: NormalizedUsageMetric,
        metrics: [NormalizedUsageMetric]
    ) -> Balance {
        Balance(
            id: metric.id,
            amountText: UsageFormatter.currencyTextWithUnit(
                metric.value,
                currencyCode: metric.currencyCode
            ),
            exactAmountText: UsageFormatter.exactCurrencyText(
                metric.value,
                currencyCode: metric.currencyCode
            ),
            compositionText: balanceCompositionText(
                balance: metric,
                metrics: metrics
            )
        )
    }

    private static func twoDigit(_ value: Int) -> String {
        value < 10 ? "0\(value)" : "\(value)"
    }
}

struct MinimalUsageCardView: View {
    @Environment(\.colorScheme) private var colorScheme
    @State private var showsFailureDetails = false

    let state: KeyUsageState
    let now: Date
    var refreshCredential: () -> Void = {}
    var retryCredential: () -> Void = {}

    private var content: MinimalUsageCardPresentation.Content {
        MinimalUsageCardPresentation.content(
            providerID: state.configuration.providerID,
            metadata: state.configuration.metadata,
            metrics: state.snapshot?.normalizedMetrics ?? [],
            now: now
        )
    }

    private var logoAction: MinimalUsageCardPresentation.LogoAction {
        MinimalUsageCardPresentation.logoAction(
            isEnabled: state.configuration.isEnabled,
            isRefreshing: state.isRefreshing,
            hasError: state.error != nil
        )
    }

    private var logoAccessibilityLabel: String {
        MinimalUsageCardPresentation.logoAccessibilityLabel(
            displayName: state.configuration.displayName,
            isEnabled: state.configuration.isEnabled,
            isRefreshing: state.isRefreshing,
            hasError: state.error != nil
        )
    }

    private var logoHelpText: String {
        MinimalUsageCardPresentation.logoHelpText(
            displayName: state.configuration.displayName,
            isEnabled: state.configuration.isEnabled,
            isRefreshing: state.isRefreshing,
            hasError: state.error != nil,
            failureTooltip: UsageFormatter.refreshFailureTooltip(state: state)
        )
    }

    var body: some View {
        // 单行极简卡：左侧 logo（点击刷新）+ 按可用宽度自适应的别名，右侧用量区整体右对齐。
        HStack(alignment: .center, spacing: MinimalUsageCardMetrics.headerContentSpacing) {
            HStack(alignment: .center, spacing: MinimalUsageCardMetrics.headerSpacing) {
                logoButton

                Text(state.configuration.displayName)
                    .font(.system(size: MinimalUsageCardMetrics.nameSize, weight: .semibold))
                    .tracking(-0.01)
                    .lineLimit(1)
                    .minimumScaleFactor(0.78)
                    .truncationMode(.tail)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            contentRow
                .layoutPriority(1)
        }
        .frame(height: MinimalUsageCardMetrics.cardContentHeight)
        .padding(.horizontal, MinimalUsageCardMetrics.cardHorizontalPadding)
        .padding(.vertical, MinimalUsageCardMetrics.cardVerticalPadding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .modifier(UsageCardChrome(state: state, isExpired: isSubscriptionExpired))
        .contentShape(Rectangle())
        .accessibilityElement(children: .contain)
        .accessibilityLabel(accessibilityLabel)
    }

    @ViewBuilder
    private var contentRow: some View {
        if state.snapshot != nil {
            switch content {
            case let .balance(balance):
                MinimalBalanceRow(model: balance)
            case let .windows(columns):
                if columns.isEmpty {
                    statusRow
                } else {
                    MinimalWindowColumnsRow(columns: columns)
                }
            }
        } else {
            statusRow
        }
    }

    private var logoButton: some View {
        logoButtonContent
            // 热区外扩 3pt 到 24×24pt，负 padding 抵消外扩后的布局尺寸，头像视觉仍 18pt 且列位不变。
            .padding(-MinimalUsageCardMetrics.logoHitExpansion)
    }

    @ViewBuilder
    private var logoButtonContent: some View {
        switch logoAction {
        case .failureDetails:
            Button {
                showsFailureDetails = true
            } label: {
                logoHitContent
            }
            .buttonStyle(.plain)
            .pointingHandCursorOnHover()
            .popover(isPresented: $showsFailureDetails, arrowEdge: .bottom) {
                RefreshFailurePopover(
                    state: state,
                    retry: {
                        showsFailureDetails = false
                        retryCredential()
                    }
                )
            }
            .help(logoHelpText)
            .accessibilityLabel(logoAccessibilityLabel)
        case .refresh:
            Button(action: refreshCredential) {
                logoHitContent
            }
            .buttonStyle(.plain)
            .pointingHandCursorOnHover()
            .help(logoHelpText)
            .accessibilityLabel(logoAccessibilityLabel)
        case .disabled:
            logoHitContent
                .help(logoHelpText)
                .accessibilityLabel(logoAccessibilityLabel)
        }
    }

    /// 透明 24×24pt 热区，内部 18×18pt 头像居中；热区不改变头像视觉尺寸。
    private var logoHitContent: some View {
        logoAvatar
            .frame(
                width: MinimalUsageCardMetrics.logoHitTargetSize,
                height: MinimalUsageCardMetrics.logoHitTargetSize
            )
            .contentShape(Rectangle())
    }

    private var logoAvatar: some View {
        CompactAccountAvatar(
            providerID: state.configuration.providerID,
            size: MinimalUsageCardMetrics.avatarSize
        )
        .overlay(alignment: .topTrailing) {
            if state.error != nil {
                failureBadge
            }
        }
        .overlay {
            if state.isRefreshing {
                MinimalLogoRefreshRing()
            }
        }
    }

    private var failureBadge: some View {
        Image(systemName: "exclamationmark")
            .font(.system(size: 6, weight: .black))
            .foregroundStyle(.white)
            .frame(width: 10, height: 10)
            .background {
                Circle()
                    .fill(CompactPopoverPalette.criticalColor)
            }
            .overlay {
                Circle()
                    .strokeBorder(.white.opacity(0.85), lineWidth: 1)
            }
            .offset(x: 4, y: -4)
    }

    private var statusRow: some View {
        Text(UsageFormatter.statusText(state: state))
            .font(.system(size: 10.5))
            .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
            .lineLimit(1)
            .minimumScaleFactor(0.8)
    }

    private var isSubscriptionExpired: Bool {
        guard let end = state.snapshot?.subscriptionEndAt else { return false }
        return end <= now
    }

    private var accessibilityLabel: String {
        MinimalUsageCardPresentation.accessibilityLabel(
            displayName: state.configuration.displayName,
            hasSnapshot: state.snapshot != nil,
            content: content
        )
    }
}

/// 刷新中 logo 外圈的环形进度：作为 overlay 绘制，不改变头像尺寸或卡片高度。
private struct MinimalLogoRefreshRing: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isSpinning = false

    var body: some View {
        Circle()
            .trim(from: 0, to: 0.72)
            .stroke(
                CompactPopoverPalette.brand(colorScheme),
                style: StrokeStyle(
                    lineWidth: MinimalUsageCardMetrics.logoSpinnerLineWidth,
                    lineCap: .round
                )
            )
            .frame(
                width: MinimalUsageCardMetrics.logoSpinnerSize,
                height: MinimalUsageCardMetrics.logoSpinnerSize
            )
            .rotationEffect(.degrees(isSpinning ? 360 : 0))
            .onAppear {
                guard !reduceMotion else { return }
                withAnimation(.linear(duration: 0.9).repeatForever(autoreverses: false)) {
                    isSpinning = true
                }
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}

private struct MinimalWindowColumnsRow: View {
    @Environment(\.colorScheme) private var colorScheme
    let columns: [MinimalUsageCardPresentation.Column]

    var body: some View {
        HStack(alignment: .center, spacing: MinimalUsageCardMetrics.columnSpacing) {
            ForEach(columns) { column in
                MinimalWindowColumn(column: column)
            }
        }
        .frame(height: MinimalUsageCardMetrics.cardContentHeight)
        .fixedSize(horizontal: true, vertical: false)
    }
}

struct MinimalWindowColumn: View {
    @Environment(\.colorScheme) private var colorScheme
    let column: MinimalUsageCardPresentation.Column

    var body: some View {
        Group {
            switch column.presentation {
            case .progress:
                progressColumn
            case .value, .status, .balance:
                valueColumn
            }
        }
        .frame(width: MinimalUsageCardMetrics.columnWidth, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityLabel)
    }

    /// v3 列内结构：上方小字行「周期居左 · 重置倒计时居右」，下方 5pt 进度条。
    private var progressColumn: some View {
        VStack(alignment: .leading, spacing: MinimalUsageCardMetrics.columnTopSpacing) {
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                Text(column.title)
                    .font(.system(
                        size: MinimalUsageCardMetrics.labelSize,
                        weight: .semibold
                    ))
                    .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)

                Spacer(minLength: 1)

                if let resetText = column.resetText {
                    Text(resetText)
                        .font(.system(
                            size: MinimalUsageCardMetrics.resetSize,
                            weight: .medium
                        ))
                        .monospacedDigit()
                        .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
            }
            .frame(height: MinimalUsageCardMetrics.columnTopHeight, alignment: .center)

            UsageMetricProgressBar(
                percent: column.metric.displayedPercent ?? 0,
                height: MinimalUsageCardMetrics.barHeight
            )
        }
    }

    /// 数值列与进度列共享同一小字行基线：周期居左、数值居右，保持跨列对齐。
    private var valueColumn: some View {
        HStack(alignment: .firstTextBaseline, spacing: 2) {
            Text(column.title)
                .font(.system(
                    size: MinimalUsageCardMetrics.labelSize,
                    weight: .semibold
                ))
                .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
                .lineLimit(1)
                .minimumScaleFactor(0.7)

            Spacer(minLength: 1)

            Text(column.valueText ?? "—")
                .font(.system(
                    size: MinimalUsageCardMetrics.valueSize,
                    weight: .semibold,
                    design: .monospaced
                ))
                .monospacedDigit()
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .help(valueHelpText)
        }
        .frame(height: MinimalUsageCardMetrics.columnTopHeight, alignment: .center)
        .frame(height: MinimalUsageCardMetrics.cardContentHeight, alignment: .top)
    }

    private var valueHelpText: String {
        if column.presentation != .progress, column.metric.unit == .currency {
            return UsageFormatter.exactCurrencyText(
                column.metric.value,
                currencyCode: column.metric.currencyCode
            )
        }
        return column.valueText ?? "—"
    }

    private var accessibilityLabel: String {
        MinimalUsageCardPresentation.columnAccessibilityLabel(column)
    }
}

struct MinimalBalanceRow: View {
    @Environment(\.colorScheme) private var colorScheme
    let model: MinimalUsageCardPresentation.Balance

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Text(model.amountText)
                .font(.system(
                    size: MinimalUsageCardMetrics.balanceAmountSize,
                    weight: .bold
                ))
                .monospacedDigit()
                .foregroundStyle(CompactPopoverPalette.amountGreen(colorScheme))
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .layoutPriority(1)
                .help(model.exactAmountText)

            if let compositionText = model.compositionText {
                Text(compositionText)
                    .font(.system(size: MinimalUsageCardMetrics.compositionSize))
                    .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
                    .lineLimit(1)
                    .minimumScaleFactor(0.72)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityLabel)
    }

    private var accessibilityLabel: String {
        if let compositionText = model.compositionText {
            return "余额 \(model.exactAmountText)，\(compositionText)"
        }
        return "余额 \(model.exactAmountText)"
    }
}
