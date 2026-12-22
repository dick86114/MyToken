import SwiftUI

struct UsageMetricGridLayout: Equatable {
    let metrics: [NormalizedUsageMetric]
    let columns: Int
    var showsAmountDetails: Bool = true
}

enum NormalizedUsageMetricResetStyle {
    case fullDateTime
    case relativeDuration
    case resetTimeOnly
}

enum UsageMetricGridPolicy {
    static func layout(
        providerID: ProviderID,
        metadata: [String: String] = [:],
        metrics: [NormalizedUsageMetric]
    ) -> UsageMetricGridLayout {
        switch providerID {
        case .glm:
            return UsageMetricGridLayout(
                metrics: metrics,
                columns: 2,
                showsAmountDetails: false
            )
        case .volcengine:
            return UsageMetricGridLayout(
                metrics: metrics,
                columns: metrics.count >= 3 ? 3 : 2
            )
        case .deepseek:
            return UsageMetricGridLayout(
                metrics: metrics,
                columns: metrics.count == 1 ? 1 : 2
            )
        case .routin:
            return UsageMetricGridLayout(
                metrics: metrics,
                columns: metrics.count == 1 ? 1 : 2
            )
        case .newAPI:
            return UsageMetricGridLayout(metrics: metrics, columns: 2)
        case .commandCode:
            return UsageMetricGridLayout(metrics: metrics, columns: 3)
        case .xiaomi:
            let visibleMetrics = metrics.filter { $0.presentation != .status }
            return UsageMetricGridLayout(
                metrics: visibleMetrics,
                columns: visibleMetrics.count == 1 ? 1 : 2
            )
        case .opencode:
            return UsageMetricGridLayout(metrics: metrics, columns: 3)
        case .stepfun:
            if metadata["usageKind"] == "plan" {
                let visibleMetrics = metrics.filter { $0.presentation != .status }
                return UsageMetricGridLayout(
                    metrics: visibleMetrics,
                    columns: visibleMetrics.count == 1 ? 1 : 2
                )
            }
            return UsageMetricGridLayout(
                metrics: metrics,
                columns: metrics.count == 1 ? 1 : 2
            )
        case .minimax:
            let isPlan = (metadata["usageKind"] ?? MiniMaxUsageProvider.defaultUsageKind) == "plan"
            let visibleMetrics = isPlan
                ? metrics.filter { $0.presentation != .status }
                : metrics
            return UsageMetricGridLayout(
                metrics: visibleMetrics,
                columns: visibleMetrics.count == 1 ? 1 : 2,
                // 套餐只有百分比，隐藏「8 / 100」这类会被误读为绝对额度的明细。
                showsAmountDetails: !isPlan
            )
        case .opendesign:
            return UsageMetricGridLayout(
                metrics: metrics,
                columns: metrics.count == 1 ? 1 : 2
            )
        case .grsai:
            return UsageMetricGridLayout(
                metrics: metrics,
                columns: metrics.count == 1 ? 1 : 2
            )
        }
    }
}

struct NormalizedUsageMetricGrid: View {
    let metrics: [NormalizedUsageMetric]
    let columns: Int
    var resetTimeStyle: NormalizedUsageMetricResetStyle = .fullDateTime
    var now: Date = .now
    var showsAmountDetails: Bool = true
    var showsRemainingDuration: Bool = true
    var visualStyle: UsageMetricsVisualStyle = .standard
    var showsResetCards: Bool = true

    var body: some View {
        let rows = stride(from: 0, to: metrics.count, by: columns).map {
            Array(metrics[$0..<min($0 + columns, metrics.count)])
        }

        VStack(alignment: .leading, spacing: visualStyle.rowSpacing) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                if row.count == 1, let metric = row.first, metric.id == "monthly" {
                    NormalizedUsageMetricCell(
                        metric: metric,
                        resetTimeStyle: resetTimeStyle,
                        now: now,
                        showsAmountDetails: showsAmountDetails,
                        showsRemainingDuration: showsRemainingDuration,
                        spansAllColumns: true,
                        visualStyle: visualStyle,
                        showsResetCards: showsResetCards
                    )
                    .frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    HStack(alignment: .top, spacing: visualStyle.columnSpacing) {
                        ForEach(0..<columns, id: \.self) { columnIndex in
                            if columnIndex < row.count {
                                NormalizedUsageMetricCell(
                                    metric: row[columnIndex],
                                    resetTimeStyle: resetTimeStyle,
                                    now: now,
                                    showsAmountDetails: showsAmountDetails,
                                    showsRemainingDuration: showsRemainingDuration,
                                    visualStyle: visualStyle,
                                    showsResetCards: showsResetCards
                                )
                                .frame(maxWidth: .infinity, alignment: .leading)
                            } else {
                                Color.clear
                                    .frame(maxWidth: .infinity)
                            }
                        }
                    }
                }
            }
        }
    }
}

private struct NormalizedUsageMetricCell: View {
    @Environment(\.colorScheme) private var colorScheme
    let metric: NormalizedUsageMetric
    let resetTimeStyle: NormalizedUsageMetricResetStyle
    let now: Date
    var showsAmountDetails: Bool = true
    var showsRemainingDuration: Bool = true
    var spansAllColumns: Bool = false
    var visualStyle: UsageMetricsVisualStyle = .standard
    var showsResetCards: Bool = true

    var body: some View {
        switch metric.presentation {
        case .progress:
            progressCell
        case .balance:
            balanceCell
        case .status:
            statusCell
        case .value:
            valueCell
        }
    }

    private var progressCell: some View {
        let percent = metric.displayedPercent ?? 0
        let percentText = UsageFormatter.displayPercentText(metric.displayedPercent)
        let usesFullWidthDetails = spansAllColumns

        return VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(metric.label)
                    .font(.system(size: visualStyle.progressLabelSize, weight: .medium))
                    .foregroundStyle(.tertiary)
                Spacer(minLength: 4)
                Text(percentText)
                    .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                    .foregroundStyle(.primary)
                    .monospacedDigit()
            }

            UsageMetricProgressBar(percent: percent, height: visualStyle.progressHeight)

            if showsAmountDetails, let used = metric.used, let limit = metric.limit {
                if usesFullWidthDetails {
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        Text("已用 \(decimalText(used)) / \(decimalText(limit))")
                            .font(.system(size: visualStyle.detailSize))
                            .foregroundStyle(.secondary)
                            .monospacedDigit()
                            .fixedSize(horizontal: false, vertical: true)

                        Spacer(minLength: 12)

                        if let remaining = metric.remaining {
                            Text("剩余 \(decimalText(remaining))")
                                .font(.system(size: visualStyle.detailSize))
                                .foregroundStyle(.secondary)
                                .monospacedDigit()
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                } else {
                    Text("已用 \(decimalText(used)) / \(decimalText(limit))")
                        .font(.system(size: visualStyle.detailSize))
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                        .fixedSize(horizontal: false, vertical: true)

                    if let remaining = metric.remaining {
                        Text("剩余 \(decimalText(remaining))")
                            .font(.system(size: visualStyle.detailSize))
                            .foregroundStyle(.secondary)
                            .monospacedDigit()
                    }
                }
            }

            if let windowEnd = metric.windowEnd {
                switch resetTimeStyle {
                case .fullDateTime:
                    Text("重置 \(UsageFormatter.fullDateTime(windowEnd))")
                        .font(.system(size: visualStyle.detailSize))
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                        .fixedSize(horizontal: false, vertical: true)
                case .resetTimeOnly:
                    Text("重置 \(UsageFormatter.resetTime(windowEnd, now: now))")
                        .font(.system(size: visualStyle.detailSize))
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                        .fixedSize(horizontal: false, vertical: true)
                        .help("重置 \(UsageFormatter.fullDateTime(windowEnd))")
                case .relativeDuration:
                    if usesFullWidthDetails && showsRemainingDuration {
                        HStack(alignment: .firstTextBaseline, spacing: 12) {
                            Text("重置 \(UsageFormatter.resetTime(windowEnd, now: now))")
                                .font(.system(size: visualStyle.detailSize))
                                .foregroundStyle(.secondary)
                                .monospacedDigit()
                                .fixedSize(horizontal: false, vertical: true)
                                .help("重置 \(UsageFormatter.fullDateTime(windowEnd))")

                            Spacer(minLength: 12)

                            Text("剩余 \(UsageFormatter.remainingDurationText(until: windowEnd, now: now))")
                                .font(.system(size: visualStyle.detailSize))
                                .foregroundStyle(
                                    UsageFormatter.shouldHighlightRemainingDuration(
                                        for: metric,
                                        now: now
                                    ) ? CompactPopoverPalette.positive(colorScheme) : Color.secondary
                                )
                                .monospacedDigit()
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    } else {
                        Text("重置 \(UsageFormatter.resetTime(windowEnd, now: now))")
                            .font(.system(size: visualStyle.detailSize))
                            .foregroundStyle(.secondary)
                            .monospacedDigit()
                            .fixedSize(horizontal: false, vertical: true)
                            .help("重置 \(UsageFormatter.fullDateTime(windowEnd))")

                        if showsRemainingDuration {
                            Text("剩余 \(UsageFormatter.remainingDurationText(until: windowEnd, now: now))")
                                .font(.system(size: visualStyle.detailSize))
                                .foregroundStyle(
                                    UsageFormatter.shouldHighlightRemainingDuration(
                                        for: metric,
                                        now: now
                                    ) ? CompactPopoverPalette.positive(colorScheme) : Color.secondary
                                )
                                .monospacedDigit()
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
            }
            if showsResetCards, !metric.resetCards.isEmpty {
                UsageResetCardsBadge(
                    resetCards: metric.resetCards,
                    style: .detail,
                    now: now
                )
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            "\(metric.label)，已使用 \(percentText)，剩余 \(decimalText(metric.remaining))\(resetCardsAccessibilityText)"
        )
    }

    private var resetCardsAccessibilityText: String {
        metric.resetCards.isEmpty
            ? ""
            : "，\(UsageResetCardPresentation.accessibilityText(cards: metric.resetCards))"
    }

    @ViewBuilder
    private var balanceCell: some View {
        if isDeepSeekSummary {
            VStack(alignment: .leading, spacing: 4) {
                Text(UsageFormatter.currencyText(metric.value, currencyCode: metric.currencyCode))
                    .font(.system(size: visualStyle.balanceAmountSize, weight: .semibold, design: .monospaced))
                    .foregroundStyle(healthColor)
                    .monospacedDigit()
                    .lineLimit(1)
                    .help(UsageFormatter.exactCurrencyText(metric.value, currencyCode: metric.currencyCode))

                Text("账户余额")
                    .font(.system(size: 10))
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
        } else {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(metric.label)
                    .font(.system(size: visualStyle.valueLabelSize))
                    .foregroundStyle(.tertiary)
                Spacer(minLength: 4)
                Text(UsageFormatter.currencyText(metric.value, currencyCode: metric.currencyCode))
                    .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                    .foregroundStyle(healthColor)
                    .monospacedDigit()
                    .help(UsageFormatter.exactCurrencyText(metric.value, currencyCode: metric.currencyCode))
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            "\(metric.label)，\(UsageFormatter.exactCurrencyText(metric.value, currencyCode: metric.currencyCode, context: metric.label))"
        )
        }
    }

    @ViewBuilder
    private var statusCell: some View {
        if isDeepSeekSummary {
            VStack(alignment: .leading, spacing: 4) {
                Text(metric.healthState == .unavailable ? "不可用" : "可用")
                    .font(.system(size: visualStyle.balanceAmountSize, weight: .semibold, design: .monospaced))
                    .foregroundStyle(metric.healthState == .unavailable ? CompactPopoverPalette.criticalColor : Color.primary)
                    .lineLimit(1)

                Text("账户状态")
                    .font(.system(size: 10))
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("账户状态，\(metric.healthState == .unavailable ? "不可用" : "可用")")
        } else {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(metric.label)
                    .font(.system(size: visualStyle.valueLabelSize))
                    .foregroundStyle(.tertiary)
                Spacer(minLength: 4)
                Text(metric.healthState == .unavailable ? "不可用" : "可用")
                    .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                    .foregroundStyle(healthColor)
            }
            Text("账户状态")
                .font(.system(size: 10))
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            "\(metric.label)，\(metric.healthState == .unavailable ? "不可用" : "可用")"
        )
        }
    }

    @ViewBuilder
    private var valueCell: some View {
        if isDeepSeekSummary {
            VStack(alignment: .leading, spacing: 4) {
                Text(valueText)
                    .font(.system(size: visualStyle.balanceAmountSize, weight: .semibold, design: .monospaced))
                    .foregroundStyle(healthColor)
                    .monospacedDigit()
                    .lineLimit(1)
                    .help(valueHelpText)

                Text(metric.label)
                    .font(.system(size: 10))
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
        } else {
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text(metric.label)
                        .font(.system(size: visualStyle.valueLabelSize))
                        .foregroundStyle(.tertiary)
                    Spacer(minLength: 4)
                    Text(valueText)
                        .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                        .monospacedDigit()
                        .help(valueHelpText)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(metric.label)，\(valueAccessibilityText)")
        }
    }

    private var valueText: String {
        switch metric.unit {
        case .request:
            return "\(decimalText(metric.value)) 次"
        case .currency:
            return UsageFormatter.currencyText(metric.value, currencyCode: metric.currencyCode)
        case .token, .boolean, .text:
            return decimalText(metric.value)
        }
    }

    private var valueHelpText: String {
        switch metric.unit {
        case .currency:
            return UsageFormatter.exactCurrencyText(metric.value, currencyCode: metric.currencyCode)
        case .request, .token, .boolean, .text:
            return valueText
        }
    }

    private var valueAccessibilityText: String {
        switch metric.unit {
        case .currency:
            return UsageFormatter.exactCurrencyText(
                metric.value,
                currencyCode: metric.currencyCode,
                context: metric.label
            )
        case .request, .token, .boolean, .text:
            return valueText
        }
    }

    private var isDeepSeekSummary: Bool {
        // 多币种账户的指标 id 带币种后缀（如 balance-CNY），用前缀匹配保持同一套样式。
        ["balance", "grantedBalance", "toppedUpBalance", "availability"].contains { baseID in
            metric.id == baseID || metric.id.hasPrefix(baseID + "-")
        }
    }

    private var healthColor: Color {
        CompactPopoverPalette.healthColor(for: metric.healthState, colorScheme)
    }

    private func decimalText(_ value: Decimal?) -> String {
        UsageFormatter.numberText(value)
    }
}
