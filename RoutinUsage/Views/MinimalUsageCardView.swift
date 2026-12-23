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
    static let actionSize: CGFloat = 20
    /// 头部只保留 logo + 定宽别名 + 单个刷新按钮，宽度收窄，余量交给用量列。
    static var headerWidth: CGFloat {
        avatarSize + nameWidth + actionSize + headerSpacing * 2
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
        let exactAmountText: String
    }

    struct Balance: Equatable {
        let id: String
        let amountText: String
        let exactAmountText: String
        let compositionText: String?
    }

    enum Content: Equatable {
        case balance(Balance)
        case windows(columns: [Column], trailingBalance: TrailingBalance?)
    }

    enum LogoAction: Equatable {
        case failureDetails
        case open(URL)
        case disabled
    }

    /// 极简卡 logo 点击目标：优先凭证自定义官网，其次供应商默认控制台；均无则不可点击。
    static func logoDestination(for configuration: KeyConfiguration) -> URL? {
        if let websiteURL = configuration.websiteURL {
            return websiteURL
        }
        guard let rawValue = configuration.providerID.defaultConsoleURL,
              let url = URL(string: rawValue)
        else {
            return nil
        }
        return url
    }

    /// 失败态优先于官网跳转：出错时点击 logo 仍打开刷新失败详情。
    static func logoAction(
        hasError: Bool,
        configuration: KeyConfiguration
    ) -> LogoAction {
        if hasError { return .failureDetails }
        guard let destination = logoDestination(for: configuration) else {
            return .disabled
        }
        return .open(destination)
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

        let trailingMetric = metrics.first { metric in
            metric.presentation == .balance
                && !ordered.contains(where: { $0.id == metric.id })
        }
        let trailingBalance = trailingMetric.map { metric in
            TrailingBalance(
                id: metric.id,
                amountText: UsageFormatter.currencyTextWithUnit(
                    metric.value,
                    currencyCode: metric.currencyCode
                ),
                exactAmountText: UsageFormatter.exactCurrencyText(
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
    @Environment(\.openURL) private var openURL
    @State private var isHovered = false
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

    var body: some View {
        // v3/v4：头部（logo + 别名 + 悬停刷新按钮）与用量列合并为同一行、垂直居中。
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
        // v4 头部顺序：供应商 logo → 定宽别名 → 刷新按钮（仅悬停显隐，紧跟别名之后）；
        // 头部定宽收窄后余量留给用量列，多卡之间列左边缘仍保持对齐。
        HStack(alignment: .center, spacing: 0) {
            logoButton

            Text(state.configuration.displayName)
                .font(.system(size: MinimalUsageCardMetrics.nameSize, weight: .semibold))
                .tracking(-0.01)
                .lineLimit(1)
                .minimumScaleFactor(0.78)
                .frame(width: MinimalUsageCardMetrics.nameWidth, alignment: .leading)
                .padding(.leading, MinimalUsageCardMetrics.headerSpacing)

            refreshButton
                .padding(.leading, MinimalUsageCardMetrics.headerSpacing)
        }
        .frame(width: MinimalUsageCardMetrics.headerWidth, height: MinimalUsageCardMetrics.cardContentHeight)
    }

    private var refreshButton: some View {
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
        .opacity(isHovered ? 1 : 0)
        .allowsHitTesting(isHovered)
    }

    @ViewBuilder
    private var logoButton: some View {
        let avatar = CompactAccountAvatar(
            providerID: state.configuration.providerID,
            size: MinimalUsageCardMetrics.avatarSize
        )
        let providerName = UsageRowPresentation.providerName(
            for: state.configuration.providerID
        )
        let action = MinimalUsageCardPresentation.logoAction(
            hasError: state.error != nil,
            configuration: state.configuration
        )

        switch action {
        case .failureDetails:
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
        case let .open(url):
            Button {
                openURL(url)
            } label: {
                avatar
                    .contentShape(
                        RoundedRectangle(
                            cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button),
                            style: .continuous
                        )
                    )
            }
            .buttonStyle(.plain)
            .pointingHandCursorOnHover()
            .help("打开 \(providerName) 官网")
            .accessibilityLabel("打开 \(providerName) 官网")
        case .disabled:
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
                return "\(name)，余额 \(balance.exactAmountText)，\(composition)"
            }
            return "\(name)，余额 \(balance.exactAmountText)"
        case let .windows(columns, trailingBalance):
            var parts = columns.map { column in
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
            if let trailingBalance {
                parts.append("余额 \(trailingBalance.exactAmountText)")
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
                .help(balance.exactAmountText)
        }
        .font(.system(size: MinimalUsageCardMetrics.resetSize, weight: .medium))
        .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
        .lineLimit(1)
        .fixedSize(horizontal: true, vertical: false)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("余额 \(balance.exactAmountText)")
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
        .frame(maxWidth: .infinity, alignment: .leading)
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
