import Foundation

enum BalanceCompositionKind: Equatable {
    case toppedUp
    case granted
}

struct BalanceCompositionEntry: Equatable {
    let metric: NormalizedUsageMetric
    let compactLabel: String
    let kind: BalanceCompositionKind
}

/// 余额卡构成明细的共享口径：与 Android `CompactBalanceCompositionPolicy` 保持同一套
/// 指标 ID、顺序和短标签，覆盖 DeepSeek / StepFun（充值、赠金）、MiniMax（现金、代金券）
/// 与 Xiaomi（现金、赠送）。
enum BalanceCompositionPolicy {
    /// 简洁余额卡的构成明细顺序。
    static let compactMetricIDs = [
        "toppedUpBalance",
        "grantedBalance",
        "cash-balance",
        "gift-balance",
        "cashBalance",
        "voucherBalance"
    ]

    /// 只展示大于 0 的明细，避免零余额占据简洁卡片空间。
    static func compactMetrics(in metrics: [NormalizedUsageMetric]) -> [NormalizedUsageMetric] {
        compactMetricIDs.compactMap { metricID in
            metrics.first { $0.id == metricID && ($0.value ?? 0) > 0 }
        }
    }

    static func compactEntry(for metric: NormalizedUsageMetric) -> BalanceCompositionEntry {
        switch metric.id {
        case "toppedUpBalance":
            return BalanceCompositionEntry(metric: metric, compactLabel: "充值", kind: .toppedUp)
        case "grantedBalance":
            return BalanceCompositionEntry(metric: metric, compactLabel: "赠金", kind: .granted)
        case "cash-balance", "cashBalance":
            return BalanceCompositionEntry(metric: metric, compactLabel: "现金", kind: .toppedUp)
        case "gift-balance":
            return BalanceCompositionEntry(metric: metric, compactLabel: "赠送", kind: .granted)
        case "voucherBalance":
            return BalanceCompositionEntry(metric: metric, compactLabel: "代金券", kind: .granted)
        default:
            return BalanceCompositionEntry(metric: metric, compactLabel: metric.label, kind: .toppedUp)
        }
    }

    struct FullCardComposition: Equatable {
        let toppedUp: NormalizedUsageMetric?
        let toppedUpLabel: String
        let granted: NormalizedUsageMetric?
        let grantedLabel: String
    }

    /// 完整余额卡的「余额 / 充值或现金 / 赠金或代金券」三列组成。
    static func fullCardComposition(
        balance: NormalizedUsageMetric,
        in metrics: [NormalizedUsageMetric],
        isMultiCurrency: Bool
    ) -> FullCardComposition {
        let currency = balance.currencyCode?.uppercased() ?? ""
        let suffix = isMultiCurrency && !currency.isEmpty ? "-\(currency)" : ""
        let toppedUp = metrics.first { $0.id == "toppedUpBalance\(suffix)" }
            ?? metrics.first { !isMultiCurrency && $0.id == "toppedUpBalance" }
            ?? metrics.first { $0.id == "cashBalance" }
        let granted = metrics.first { $0.id == "grantedBalance\(suffix)" }
            ?? metrics.first { !isMultiCurrency && $0.id == "grantedBalance" }
            ?? metrics.first { $0.id == "voucherBalance" }
        return FullCardComposition(
            toppedUp: toppedUp,
            toppedUpLabel: toppedUp?.id == "cashBalance" ? "现金" : "充值",
            granted: granted,
            grantedLabel: granted?.id == "voucherBalance" ? "代金券" : "赠金"
        )
    }
}
