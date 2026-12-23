import SwiftUI

/// Grsai 纯余额完整卡展示：账户剩余积分作为主金额，限额 Key 的本 Key 剩余积分作为次级明细行。
struct GrsaiMetricsView: View {
    @Environment(\.colorScheme) private var colorScheme
    let metrics: [NormalizedUsageMetric]
    var visualStyle: UsageMetricsVisualStyle = .standard

    private var balance: NormalizedUsageMetric? {
        metrics.first { $0.presentation == .balance }
    }

    private var keyRemaining: NormalizedUsageMetric? {
        metrics.first { $0.id == "key-remaining" }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: visualStyle.rowSpacing) {
            if let balance {
                let amount = UsageFormatter.currencyTextWithUnit(
                    balance.value,
                    currencyCode: balance.currencyCode,
                    context: balance.label
                )
                let exactAmount = UsageFormatter.exactCurrencyText(
                    balance.value,
                    currencyCode: balance.currencyCode
                )
                let accessibilityAmount = UsageFormatter.exactCurrencyText(
                    balance.value,
                    currencyCode: balance.currencyCode,
                    context: balance.label
                )
                VStack(alignment: .leading, spacing: 4) {
                    Text(balance.label)
                        .font(.system(size: visualStyle.valueLabelSize))
                        .foregroundStyle(.secondary)
                    Text(amount)
                        .font(.system(size: visualStyle.balanceAmountSize, weight: .semibold, design: .monospaced))
                        .foregroundStyle(color(balance.healthState))
                        .monospacedDigit()
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .help(exactAmount)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(balance.label)，\(accessibilityAmount)")
            }

            if let keyRemaining {
                let amount = UsageFormatter.currencyTextWithUnit(
                    keyRemaining.value,
                    currencyCode: keyRemaining.currencyCode,
                    context: keyRemaining.label
                )
                let exactAmount = UsageFormatter.exactCurrencyText(
                    keyRemaining.value,
                    currencyCode: keyRemaining.currencyCode
                )
                let accessibilityAmount = UsageFormatter.exactCurrencyText(
                    keyRemaining.value,
                    currencyCode: keyRemaining.currencyCode,
                    context: keyRemaining.label
                )
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text(keyRemaining.label)
                        .font(.system(size: visualStyle.valueLabelSize))
                        .foregroundStyle(.secondary)
                    Spacer(minLength: 4)
                    Text(amount)
                        .font(.system(size: visualStyle.valueSize, weight: .semibold, design: .monospaced))
                        .foregroundStyle(color(keyRemaining.healthState))
                        .monospacedDigit()
                        .help(exactAmount)
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(keyRemaining.label)，\(accessibilityAmount)")
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func color(_ state: UsageMetricHealthState) -> Color {
        CompactPopoverPalette.healthColor(for: state, colorScheme)
    }
}
