import SwiftUI

enum MinimalUsageCardMetrics {
    static let cardHorizontalPadding: CGFloat = 10
    static let cardVerticalPadding: CGFloat = 6
    /// 整卡单行内容高度：13pt 小字行 + 2pt 间距 + 5pt 进度条。
    static let cardContentHeight: CGFloat = 20
    static let headerSpacing: CGFloat = 5
    static let avatarSize: CGFloat = 18
    /// 名称列定宽，保证不同长度名称的卡片在用量列左边缘跨卡对齐。
    static let nameWidth: CGFloat = 60
    static let statusDotSize: CGFloat = 5
    static let actionSize: CGFloat = 20
    /// 悬停按钮槽位定宽（刷新 + 分享），显隐不引起头部宽度变化。
    static var actionSlotWidth: CGFloat { actionSize * 2 }
    static var headerWidth: CGFloat {
        avatarSize + nameWidth + statusDotSize + actionSlotWidth + headerSpacing * 3
    }
    static let headerContentSpacing: CGFloat = 10
    static let columnSpacing: CGFloat = 10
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

    struct TrailingBalance: Equatable {
        let id: String
        let amountText: String
    }

    struct Balance: Equatable {
        let id: String
        let amountText: String
        let compositionText: String?
    }

    enum Content: Equatable {
        case balance(Balance)
        case windows(columns: [Column], trailingBalance: TrailingBalance?)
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
            Column(
                id: metric.id,
                title: columnTitle(for: metric),
                presentation: metric.presentation,
                metric: metric,
                valueText: metric.presentation == .progress ? nil : valueText(for: metric),
                resetText: metric.presentation == .progress && spec.showsResetTime
                    ? remainingText(until: metric.windowEnd, now: now)
                    : nil
            )
        }

        let trailingMetric = metrics.first { metric in
            metric.presentation == .balance
                && !ordered.contains(where: { $0.id == metric.id })
        }
        let trailingBalance = trailingMetric.map { metric in
            TrailingBalance(
                id: metric.id,
                amountText: UsageFormatter.currencyText(
                    metric.value,
                    currencyCode: metric.currencyCode
                )
            )
        }
        return .windows(columns: columns, trailingBalance: trailingBalance)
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

    static func valueText(for metric: NormalizedUsageMetric) -> String {
        switch metric.presentation {
        case .balance:
            return UsageFormatter.currencyText(
                metric.value,
                currencyCode: metric.currencyCode
            )
        case .value:
            switch metric.unit {
            case .currency:
                return UsageFormatter.currencyText(
                    metric.value,
                    currencyCode: metric.currencyCode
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
            let amount = UsageFormatter.currencyText(
                metric.value,
                currencyCode: currencyCode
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
            amountText: UsageFormatter.currencyText(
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
    @State private var isHovered = false
    @State private var showsFailureDetails = false

    let state: KeyUsageState
    let now: Date
    var refreshCredential: () -> Void = {}
    var retryCredential: () -> Void = {}
    var onShare: (() -> Void)? = nil

    private var content: MinimalUsageCardPresentation.Content {
        MinimalUsageCardPresentation.content(
            providerID: state.configuration.providerID,
            metadata: state.configuration.metadata,
            metrics: state.snapshot?.normalizedMetrics ?? [],
            now: now
        )
    }

    var body: some View {
        // v3：头部（头像 + 名称 + 状态点 + 悬停按钮）与用量列合并为同一行、垂直居中。
        HStack(alignment: .center, spacing: MinimalUsageCardMetrics.headerContentSpacing) {
            header
            contentRow
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(height: MinimalUsageCardMetrics.cardContentHeight)
        .padding(.horizontal, MinimalUsageCardMetrics.cardHorizontalPadding)
        .padding(.vertical, MinimalUsageCardMetrics.cardVerticalPadding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .modifier(UsageCardChrome(state: state, isExpired: isSubscriptionExpired))
        .contentShape(Rectangle())
        .onHover { hovering in
            isHovered = hovering
        }
        .animation(.easeOut(duration: 0.15), value: isHovered)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(accessibilityLabel)
    }

    @ViewBuilder
    private var contentRow: some View {
        if state.snapshot != nil {
            switch content {
            case let .balance(balance):
                MinimalBalanceRow(model: balance)
            case let .windows(columns, trailingBalance):
                if columns.isEmpty && trailingBalance == nil {
                    statusRow
                } else {
                    MinimalWindowColumnsRow(
                        columns: columns,
                        trailingBalance: trailingBalance
                    )
                }
            }
        } else {
            statusRow
        }
    }

    private var header: some View {
        // 固定头部宽度由头像 + 名称列 + 状态点 + 悬停按钮槽位组成；
        // 剩余间距留给列间 Spacer，使各卡用量列左边缘对齐且按钮不溢出。
        HStack(alignment: .center, spacing: 0) {
            avatarWithStatus

            Text(state.configuration.displayName)
                .font(.system(size: MinimalUsageCardMetrics.nameSize, weight: .semibold))
                .tracking(-0.01)
                .lineLimit(1)
                .minimumScaleFactor(0.78)
                .frame(width: MinimalUsageCardMetrics.nameWidth, alignment: .leading)
                .padding(.leading, MinimalUsageCardMetrics.headerSpacing)

            statusDot
                .padding(.leading, MinimalUsageCardMetrics.headerSpacing)

            Spacer(minLength: 0)

            actionButtons
                .frame(width: MinimalUsageCardMetrics.actionSlotWidth, alignment: .trailing)
                .opacity(isHovered ? 1 : 0)
                .allowsHitTesting(isHovered)
        }
        .frame(width: MinimalUsageCardMetrics.headerWidth, height: MinimalUsageCardMetrics.cardContentHeight)
    }

    private var actionButtons: some View {
        HStack(spacing: 0) {
            MinimalCardActionButton(
                action: refreshCredential,
                help: "刷新 \(state.configuration.displayName)",
                disabled: state.isRefreshing || !state.configuration.isEnabled
            ) {
                Group {
                    if state.isRefreshing {
                        ProgressView()
                            .controlSize(.mini)
                    } else {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 10.5, weight: .semibold))
                    }
                }
            }
            .accessibilityLabel("刷新 \(state.configuration.displayName)")

            if onShare != nil {
                MinimalCardActionButton(
                    action: { onShare?() },
                    help: "分享 \(state.configuration.displayName) 当前用量",
                    disabled: state.snapshot == nil
                ) {
                    Image(systemName: "arrow.up.right.square")
                        .font(.system(size: 10.5, weight: .medium))
                }
                .accessibilityLabel("分享 \(state.configuration.displayName) 当前用量")
            }
        }
    }

    @ViewBuilder
    private var avatarWithStatus: some View {
        let avatar = CompactAccountAvatar(
            providerID: state.configuration.providerID,
            size: MinimalUsageCardMetrics.avatarSize
        )

        if state.error != nil {
            Button {
                showsFailureDetails = true
            } label: {
                avatar
                    .overlay(alignment: .topTrailing) {
                        failureBadge
                    }
                    .contentShape(
                        RoundedRectangle(
                            cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button),
                            style: .continuous
                        )
                    )
            }
            .buttonStyle(.plain)
            .popover(isPresented: $showsFailureDetails, arrowEdge: .bottom) {
                RefreshFailurePopover(
                    state: state,
                    retry: {
                        showsFailureDetails = false
                        retryCredential()
                    }
                )
            }
            .help(UsageFormatter.refreshFailureTooltip(state: state))
            .accessibilityLabel("查看刷新失败详情")
        } else {
            avatar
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

    private var statusDot: some View {
        Circle()
            .fill(cardStatusColor)
            .frame(
                width: MinimalUsageCardMetrics.statusDotSize,
                height: MinimalUsageCardMetrics.statusDotSize
            )
            .overlay {
                Circle()
                    .stroke(cardStatusColor.opacity(0.16), lineWidth: 2)
            }
            .accessibilityHidden(true)
    }

    private var cardStatusColor: Color {
        if state.error != nil {
            return CompactPopoverPalette.criticalColor
        }
        if state.isStale {
            return CompactPopoverPalette.warningColor
        }

        let healthStates = state.snapshot?.normalizedMetrics.map(\.healthState) ?? []
        if healthStates.contains(where: { $0 == .critical || $0 == .unavailable }) {
            return CompactPopoverPalette.criticalColor
        }
        if healthStates.contains(.warning) {
            return CompactPopoverPalette.warningColor
        }
        if healthStates.contains(.normal) {
            return CompactPopoverPalette.positive(colorScheme)
        }
        return Color.secondary.opacity(0.55)
    }

    private var statusRow: some View {
        Text(UsageFormatter.statusText(state: state))
            .font(.system(size: 10.5))
            .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var isSubscriptionExpired: Bool {
        guard let end = state.snapshot?.subscriptionEndAt else { return false }
        return end <= now
    }

    private var accessibilityLabel: String {
        let name = state.configuration.displayName
        guard state.snapshot != nil else { return name }
        switch content {
        case let .balance(balance):
            if let composition = balance.compositionText {
                return "\(name)，余额 \(balance.amountText)，\(composition)"
            }
            return "\(name)，余额 \(balance.amountText)"
        case let .windows(columns, trailingBalance):
            var parts = columns.map { column in
                if let resetText = column.resetText {
                    return "\(column.title)，\(resetText)"
                }
                if let valueText = column.valueText, !valueText.isEmpty {
                    return "\(column.title)，\(valueText)"
                }
                return column.title
            }
            if let trailingBalance {
                parts.append("余额 \(trailingBalance.amountText)")
            }
            return parts.isEmpty ? name : "\(name)，\(parts.joined(separator: "，"))"
        }
    }
}

private struct MinimalCardActionButton<Label: View>: View {
    var action: () -> Void
    var help: String
    var disabled: Bool = false
    @ViewBuilder var label: () -> Label

    @State private var isHovered = false

    var body: some View {
        Button(action: action) {
            label()
                .foregroundStyle(isHovered ? Color.primary : Color.secondary)
                .frame(
                    width: MinimalUsageCardMetrics.actionSize,
                    height: MinimalUsageCardMetrics.actionSize
                )
                .background {
                    Circle()
                        .fill(Color.primary.opacity(isHovered ? 0.08 : 0.001))
                }
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(disabled)
        .onHover { isHovered = $0 }
        .help(help)
    }
}

private struct MinimalWindowColumnsRow: View {
    @Environment(\.colorScheme) private var colorScheme
    let columns: [MinimalUsageCardPresentation.Column]
    let trailingBalance: MinimalUsageCardPresentation.TrailingBalance?

    var body: some View {
        HStack(alignment: .center, spacing: MinimalUsageCardMetrics.columnSpacing) {
            ForEach(columns) { column in
                MinimalWindowColumn(column: column)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            if let trailingBalance {
                trailingBalanceView(trailingBalance)
            }
        }
        .frame(height: MinimalUsageCardMetrics.cardContentHeight)
    }

    private func trailingBalanceView(
        _ balance: MinimalUsageCardPresentation.TrailingBalance
    ) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 3) {
            Text("余额")
            Text(balance.amountText)
                .font(.system(
                    size: MinimalUsageCardMetrics.resetSize,
                    weight: .semibold,
                    design: .monospaced
                ))
                .monospacedDigit()
                .foregroundStyle(.primary)
        }
        .font(.system(size: MinimalUsageCardMetrics.resetSize, weight: .medium))
        .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
        .lineLimit(1)
        .fixedSize(horizontal: true, vertical: false)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("余额 \(balance.amountText)")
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
        .frame(maxWidth: .infinity, alignment: .leading)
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
        }
        .frame(height: MinimalUsageCardMetrics.columnTopHeight, alignment: .center)
        .frame(height: MinimalUsageCardMetrics.cardContentHeight, alignment: .top)
    }

    private var accessibilityLabel: String {
        if let resetText = column.resetText {
            return "\(column.title)，\(resetText)"
        }
        if let valueText = column.valueText, !valueText.isEmpty {
            return "\(column.title)，\(valueText)"
        }
        return column.title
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

            if let compositionText = model.compositionText {
                Text(compositionText)
                    .font(.system(size: MinimalUsageCardMetrics.compositionSize))
                    .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
                    .lineLimit(1)
                    .minimumScaleFactor(0.72)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityLabel)
    }

    private var accessibilityLabel: String {
        if let compositionText = model.compositionText {
            return "余额 \(model.amountText)，\(compositionText)"
        }
        return "余额 \(model.amountText)"
    }
}
