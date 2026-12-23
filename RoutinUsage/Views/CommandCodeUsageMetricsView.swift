import SwiftUI

struct CommandCodeMetricLayout: Equatable {
    let fiveHour: NormalizedUsageMetric?
    let weekly: NormalizedUsageMetric?
    let monthly: NormalizedUsageMetric?
    let requestCount: NormalizedUsageMetric?
    let purchasedRemaining: NormalizedUsageMetric?
    let freeRemaining: NormalizedUsageMetric?

    var displayedMetrics: [NormalizedUsageMetric] {
        [
            fiveHour,
            weekly,
            monthly,
            requestCount,
            purchasedRemaining,
            freeRemaining
        ].compactMap { $0 }
    }
}

enum CommandCodeMetricLayoutPolicy {
    struct ProgressDetailLine: Equatable {
        let text: String
        let highlights: Bool

        init(text: String, highlights: Bool = false) {
            self.text = text
            self.highlights = highlights
        }
    }

    static func progressDetailLines(
        for metric: NormalizedUsageMetric,
        now: Date,
        showsRemainingDuration: Bool = true
    ) -> [ProgressDetailLine] {
        var lines = [
            ProgressDetailLine(
                text: "已用 \(CommandCodeMetricFormatter.currencyAmount(metric.used)) / \(CommandCodeMetricFormatter.currencyAmount(metric.limit))"
            ),
            ProgressDetailLine(
                text: "剩余 \(CommandCodeMetricFormatter.currencyAmount(metric.remaining))"
            )
        ]
        if let windowEnd = metric.windowEnd {
            lines.append(ProgressDetailLine(
                text: "重置 \(UsageFormatter.resetTime(windowEnd, now: now))"
            ))
            if showsRemainingDuration {
                lines.append(ProgressDetailLine(
                    text: "剩余 \(UsageFormatter.remainingDurationText(until: windowEnd, now: now))",
                    highlights: UsageFormatter.shouldHighlightRemainingDuration(
                        for: metric,
                        now: now
                    )
                ))
            }
        }
        return lines
    }

    static func layout(metrics: [NormalizedUsageMetric]) -> CommandCodeMetricLayout {
        CommandCodeMetricLayout(
            fiveHour: metric(id: "five-hour", in: metrics),
            weekly: metric(id: "weekly", in: metrics),
            monthly: metric(id: "credit-progress", in: metrics),
            requestCount: metric(id: "request-count", in: metrics),
            purchasedRemaining: metric(id: "purchased-remaining", in: metrics),
            freeRemaining: metric(id: "free-remaining", in: metrics)
        )
    }

    private static func metric(
        id: String,
        in metrics: [NormalizedUsageMetric]
    ) -> NormalizedUsageMetric? {
        metrics.first { $0.id == id }
    }
}

enum CommandCodeMetricFormatter {
    static func amount(_ value: Decimal?) -> String {
        guard let value else { return "—" }
        return formatted(value, minimumFractionDigits: 2, maximumFractionDigits: 2)
    }

    static func number(_ value: Decimal?) -> String {
        UsageFormatter.numberText(value)
    }

    static func currencyAmount(_ value: Decimal?) -> String {
        guard let value else { return "—" }
        return "$\(amount(value))"
    }

    private static func formatted(
        _ value: Decimal,
        minimumFractionDigits: Int,
        maximumFractionDigits: Int
    ) -> String {
        let formatter = NumberFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.numberStyle = .decimal
        formatter.usesGroupingSeparator = false
        formatter.roundingMode = .halfUp
        formatter.minimumFractionDigits = minimumFractionDigits
        formatter.maximumFractionDigits = maximumFractionDigits
        return formatter.string(from: NSDecimalNumber(decimal: value))
            ?? NSDecimalNumber(decimal: value).stringValue
    }
}

enum CommandCodeUsageMetricsDisplayMode: Equatable {
    case card
    case details
}

enum CommandCodeUsageMetricsText {
    static func summaryAmount(_ metric: NormalizedUsageMetric?, label: String) -> String {
        UsageFormatter.currencyTextWithUnit(
            metric?.value,
            currencyCode: metric?.currencyCode,
            context: label
        )
    }

    static func valueCell(_ metric: NormalizedUsageMetric) -> String {
        UsageFormatter.currencyTextWithUnit(
            metric.value,
            currencyCode: metric.currencyCode,
            context: metric.label
        )
    }

    static func valueCellAccessibility(_ metric: NormalizedUsageMetric) -> String {
        UsageFormatter.exactCurrencyText(
            metric.value,
            currencyCode: metric.currencyCode,
            context: metric.label
        )
    }
}

struct CommandCodeUsageMetricsView: View {
    @Environment(\.colorScheme) private var colorScheme
    let metrics: [NormalizedUsageMetric]
    let now: Date
    let displayMode: CommandCodeUsageMetricsDisplayMode
    let visualStyle: UsageMetricsVisualStyle

    init(
        metrics: [NormalizedUsageMetric],
        now: Date,
        displayMode: CommandCodeUsageMetricsDisplayMode = .details,
        visualStyle: UsageMetricsVisualStyle = .standard
    ) {
        self.metrics = metrics
        self.now = now
        self.displayMode = displayMode
        self.visualStyle = visualStyle
    }

    private var layout: CommandCodeMetricLayout {
        CommandCodeMetricLayoutPolicy.layout(metrics: metrics)
    }

    var body: some View {
        Group {
            switch displayMode {
            case .card:
                VStack(alignment: .leading, spacing: 14) {
                    HStack(alignment: .top, spacing: 16) {
                        progressCell(layout.fiveHour, fallbackLabel: "5 小时")
                        progressCell(layout.weekly, fallbackLabel: "周")
                    }

                    HStack(alignment: .top, spacing: 16) {
                        monthlyCell(layout.monthly)
                        requestCountSummaryCell(layout.requestCount)
                    }
                }
            case .details:
                VStack(alignment: .leading, spacing: 7) {
                    HStack(alignment: .top, spacing: visualStyle.columnSpacing) {
                        progressCell(layout.fiveHour, fallbackLabel: "5 小时")
                        progressCell(layout.weekly, fallbackLabel: "周")
                        progressCell(layout.monthly, fallbackLabel: "月")
                    }

                    summaryLine
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func requestCountSummaryCell(_ metric: NormalizedUsageMetric?) -> some View {
        if let metric {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Text(metric.label.isEmpty ? "累计请求" : metric.label)
                    .font(.system(size: visualStyle.valueLabelSize))
                    .foregroundStyle(.tertiary)
                Spacer(minLength: 12)
                Text("\(numberText(metric.value)) 次")
                    .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                    .foregroundStyle(.primary)
                    .monospacedDigit()
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(
                "\(metric.label)，\(numberText(metric.value)) 次"
            )
        } else {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Text("累计请求")
                    .font(.system(size: visualStyle.valueLabelSize))
                    .foregroundStyle(.tertiary)
                Spacer(minLength: 12)
                Text("—")
                    .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var summaryMetricsCell: some View {
        HStack(alignment: .top, spacing: 12) {
            requestCountCell(layout.requestCount)
            valueCell(layout.purchasedRemaining, fallbackLabel: "购买剩余")
            valueCell(layout.freeRemaining, fallbackLabel: "赠送剩余")
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var summaryLine: some View {
        HStack(spacing: 5) {
            if let requestCount = layout.requestCount {
                Text("累计请求 \(numberText(requestCount.value)) 次")
            }
            if let purchased = layout.purchasedRemaining {
                summarySeparator
                Text("购买剩余 \(CommandCodeUsageMetricsText.summaryAmount(purchased, label: "购买剩余"))")
            }
            if let free = layout.freeRemaining {
                summarySeparator
                Text("赠送剩余 \(CommandCodeUsageMetricsText.summaryAmount(free, label: "赠送剩余"))")
            }
        }
        .font(.system(size: visualStyle.detailSize))
        .foregroundStyle(.tertiary)
        .monospacedDigit()
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .accessibilityElement(children: .combine)
    }

    private var summarySeparator: some View {
        Text("·")
            .foregroundStyle(Color.secondary.opacity(0.5))
    }

    @ViewBuilder
    private func progressCell(
        _ metric: NormalizedUsageMetric?,
        fallbackLabel: String
    ) -> some View {
        if let metric {
            VStack(alignment: .leading, spacing: 5) {
                cellHeader(metric, fallbackLabel: fallbackLabel)
                UsageMetricProgressBar(
                    percent: metric.displayedPercent ?? 0,
                    height: visualStyle.progressHeight
                )
                progressDetailStack(metric)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            placeholderCell(label: fallbackLabel)
        }
    }

    @ViewBuilder
    private func monthlyCell(_ metric: NormalizedUsageMetric?) -> some View {
        if let metric {
            VStack(alignment: .leading, spacing: 5) {
                cellHeader(metric, fallbackLabel: "月")
            UsageMetricProgressBar(
                percent: metric.displayedPercent ?? 0,
                height: visualStyle.progressHeight
            )
                progressDetailStack(metric)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            placeholderCell(label: "月")
        }
    }

    @ViewBuilder
    private func requestCountCell(_ metric: NormalizedUsageMetric?) -> some View {
        if let metric {
            VStack(alignment: .leading, spacing: 5) {
                Text(metric.label.isEmpty ? "累计请求" : metric.label)
                    .font(.system(size: visualStyle.valueLabelSize))
                    .foregroundStyle(.tertiary)
                Text("\(numberText(metric.value)) 次")
                    .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                    .foregroundStyle(.primary)
                    .monospacedDigit()
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(
                "\(metric.label)，\(numberText(metric.value)) 次"
            )
        } else {
            placeholderCell(label: "累计请求")
        }
    }

    private func progressDetailStack(_ metric: NormalizedUsageMetric) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            ForEach(
                CommandCodeMetricLayoutPolicy.progressDetailLines(
                    for: metric,
                    now: now,
                    showsRemainingDuration: displayMode == .card
                ),
                id: \.text
            ) { line in
                Text(line.text)
                    .foregroundStyle(
                        line.highlights
                            ? CompactPopoverPalette.positive(colorScheme)
                            : Color.secondary
                    )
            }
        }
        .font(.system(size: visualStyle.detailSize))
        .monospacedDigit()
    }

    @ViewBuilder
    private func valueCell(
        _ metric: NormalizedUsageMetric?,
        fallbackLabel: String
    ) -> some View {
        if let metric {
            VStack(alignment: .leading, spacing: 5) {
                Text(metric.label.isEmpty ? fallbackLabel : metric.label)
                    .font(.system(size: visualStyle.valueLabelSize))
                    .foregroundStyle(.tertiary)
                Text(CommandCodeUsageMetricsText.valueCell(metric))
                    .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                    .foregroundStyle(color(metric.healthState))
                    .monospacedDigit()
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(
                "\(metric.label)，\(CommandCodeUsageMetricsText.valueCellAccessibility(metric))"
            )
        } else {
            placeholderCell(label: fallbackLabel)
        }
    }

    private func cellHeader(
        _ metric: NormalizedUsageMetric,
        fallbackLabel: String
    ) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            Text(metric.label.isEmpty ? fallbackLabel : metric.label)
                .font(.system(size: visualStyle.valueLabelSize))
                .foregroundStyle(.tertiary)
            Spacer(minLength: 4)
            Text(percentText(metric))
                .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                .foregroundStyle(color(metric.healthState))
                .monospacedDigit()
        }
    }

    private func placeholderCell(label: String) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            Text(label)
                .font(.system(size: visualStyle.valueLabelSize))
                .foregroundStyle(.tertiary)
            Text("—")
                .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func percentText(_ metric: NormalizedUsageMetric) -> String {
        UsageFormatter.displayPercentText(metric.displayedPercent)
    }

    private func amountText(_ value: Decimal?) -> String {
        CommandCodeMetricFormatter.amount(value)
    }

    private func numberText(_ value: Decimal?) -> String {
        CommandCodeMetricFormatter.number(value)
    }

    private func color(_ state: UsageMetricHealthState) -> Color {
        CompactPopoverPalette.healthColor(for: state, colorScheme)
    }
}
