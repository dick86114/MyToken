package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricPresentation

/**
 * 简洁卡片字段策略：与 macOS UsageCardDensityPolicy 保持同一套指标 ID 和
 * 短周期 → 长周期顺序；完整模式不走该策略。
 */
internal object UsageCardCompactSpec {

    fun orderedMetrics(
        providerId: ProviderId,
        metadata: Map<CredentialMetadataKey, String>,
        metrics: List<UsageMetric>,
    ): List<UsageMetric> {
        val usageKind = metadata[CredentialMetadataKey.UsageKind]
        val ids = when (providerId) {
            ProviderId.Routin -> if (usageKind == "tokenPack") {
                listOf("token")
            } else {
                listOf("fiveHour", "weekly")
            }
            ProviderId.DeepSeek -> listOf("balance")
            ProviderId.Xiaomi -> if (usageKind == "plan") {
                listOf("plan-total")
            } else {
                listOf("account-balance")
            }
            ProviderId.Glm -> listOf("five-hour", "weekly")
            ProviderId.Volcengine -> listOf("fiveHour", "weekly", "monthly")
            ProviderId.NewAPI -> listOf(
                "today-token",
                "one-day-token",
                "seven-day-token",
                "thirty-day-token",
            )
            ProviderId.CommandCode -> listOf("five-hour", "weekly", "credit-progress")
            ProviderId.OpenCode -> listOf("fiveHour", "weekly", "monthly")
            ProviderId.StepFun -> if (usageKind == "plan") {
                listOf("plan-total", "bonus-bonus")
            } else {
                // 余额卡只取主余额，充值 / 赠金由 CompactBalanceCompositionPolicy 组合，
                // 与 MiniMax api 简洁卡同形态。
                listOf("balance")
            }
            ProviderId.MiniMax -> if (usageKind == "api") {
                // 余额卡只取主余额，现金 / 代金券由 CompactBalanceCompositionPolicy 组合。
                listOf("balance")
            } else {
                // 缺省按套餐处理，与 MiniMaxUsageProvider 的默认 usageKind 一致。
                listOf("five-hour", "weekly")
            }
            // 与 MiniMax / GLM 等订阅卡同形态：简洁卡只显示双窗口，余额留给完整模式；
            // 未开通无窗口时由下方余额回退兜底。
            ProviderId.OpenDesign -> listOf("five-hour", "weekly")
            ProviderId.Grsai -> listOf("balance")
        }
        val byId = metrics.associateBy { it.id }
        val ordered = ids.mapNotNull { byId[it] }
        if (ordered.isNotEmpty()) return ordered

        // 多币种账户的指标 id 带币种后缀（如 balance-CNY），
        // 简洁模式取首个余额型指标，避免整卡空白。
        if (providerId == ProviderId.DeepSeek) {
            return listOfNotNull(metrics.firstOrNull { it.presentation == UsageMetricPresentation.Balance })
        }
        // OpenDesign 未开通 Coding Plan 时只有钱包余额，简洁卡仍要显示余额而不是空白。
        if (providerId == ProviderId.OpenDesign) {
            return listOfNotNull(
                metrics.firstOrNull { it.presentation == UsageMetricPresentation.Balance },
            )
        }
        return ordered
    }
}

/** 密度切换时给排序测试和 UI 共用的最小入口。 */
internal fun UsageCardDensity.isCompact(): Boolean = this == UsageCardDensity.COMPACT
