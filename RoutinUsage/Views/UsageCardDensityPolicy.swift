import Foundation

struct UsageCardCompactSpec: Equatable {
    var metricIDs: [String]
    var showsResetTime: Bool
}

enum UsageCardDensityPolicy {
    static func compactSpec(
        providerID: ProviderID,
        metadata: [String: String]
    ) -> UsageCardCompactSpec {
        switch providerID {
        case .routin:
            return UsageCardCompactSpec(
                metricIDs: metadata["usageKind"] == "tokenPack" ? ["token"] : ["fiveHour", "weekly"],
                showsResetTime: true
            )
        case .deepseek:
            return UsageCardCompactSpec(metricIDs: ["balance"], showsResetTime: true)
        case .xiaomi:
            let isPlan = metadata["usageKind"] == "plan"
            return UsageCardCompactSpec(
                metricIDs: [isPlan ? "plan-total" : "account-balance"],
                showsResetTime: !isPlan
            )
        case .glm:
            return UsageCardCompactSpec(metricIDs: ["five-hour", "weekly"], showsResetTime: true)
        case .volcengine:
            return UsageCardCompactSpec(
                metricIDs: ["fiveHour", "weekly", "monthly"],
                showsResetTime: true
            )
        case .newAPI:
            return UsageCardCompactSpec(
                metricIDs: ["today-token", "one-day-token", "seven-day-token", "thirty-day-token"],
                showsResetTime: true
            )
        case .commandCode:
            return UsageCardCompactSpec(
                metricIDs: ["five-hour", "weekly", "credit-progress"],
                showsResetTime: true
            )
        case .opencode:
            return UsageCardCompactSpec(
                metricIDs: ["fiveHour", "weekly", "monthly"],
                showsResetTime: true
            )
        case .stepfun:
            return UsageCardCompactSpec(
                // 套餐简洁卡：主额度 + 加油包窗口（与 Android 简洁卡一致），余额模式只取主余额。
                metricIDs: metadata["usageKind"] == "plan"
                    ? ["plan-total", "bonus-bonus"]
                    : ["balance"],
                showsResetTime: true
            )
        case .minimax:
            let isPlan = (metadata["usageKind"] ?? MiniMaxUsageProvider.defaultUsageKind) == "plan"
            return UsageCardCompactSpec(
                metricIDs: isPlan ? ["five-hour", "weekly"] : ["balance"],
                showsResetTime: true
            )
        case .opendesign:
            // 简洁卡与 MiniMax / GLM 等订阅卡同形态：只显示 5 小时与周窗口，余额留给完整模式。
            return UsageCardCompactSpec(
                metricIDs: ["five-hour", "weekly"],
                showsResetTime: true
            )
        case .grsai:
            // 纯余额模式：简洁/极简卡只显示账户剩余积分，本 Key 剩余积分留给完整卡明细。
            return UsageCardCompactSpec(metricIDs: ["balance"], showsResetTime: true)
        }
    }

    static func orderedMetrics(
        providerID: ProviderID,
        metadata: [String: String],
        metrics: [NormalizedUsageMetric]
    ) -> [NormalizedUsageMetric] {
        let byID = Dictionary(
            uniqueKeysWithValues: metrics.map { ($0.id, $0) }
        )
        let ordered = compactSpec(providerID: providerID, metadata: metadata)
            .metricIDs
            .compactMap { byID[$0] }
        if !ordered.isEmpty {
            return ordered
        }

        // 多币种账户的指标 id 带币种后缀（如 balance-CNY），
        // 简洁模式取首个余额型指标，避免整卡空白。
        if providerID == .deepseek {
            return metrics.filter { $0.presentation == .balance }.prefix(1).map { $0 }
        }
        // OpenDesign 未开通 Coding Plan 时没有窗口指标，简洁卡回退显示钱包余额，避免空白。
        if providerID == .opendesign {
            return metrics.filter { $0.presentation == .balance }.prefix(1).map { $0 }
        }
        return ordered
    }
}
