package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.RefreshStatus
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** StepFun 两种计费模式在简洁卡、分享卡与指标排序上的表现策略。 */
class StepFunPresentationTest {

    private fun progress(
        id: String,
        label: String,
        used: String,
        limit: String = "100",
    ): UsageMetric = UsageMetric(
        id = id,
        label = label,
        used = BigDecimal(used),
        limit = BigDecimal(limit),
        remaining = BigDecimal(limit) - BigDecimal(used),
        unit = UsageMetricUnit.Token,
        windowEnd = Instant.parse("2026-12-15T08:00:00Z"),
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun apiMetrics(): List<UsageMetric> = listOf(
        UsageMetric(
            id = "balance",
            label = "余额",
            value = BigDecimal("128.40"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Balance,
            semantic = UsageMetricSemantic.Balance,
            currencyCode = "CNY",
            healthState = UsageMetricHealthState.Normal,
        ),
        UsageMetric(
            id = "toppedUpBalance",
            label = "充值余额",
            value = BigDecimal("100.00"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Value,
            semantic = UsageMetricSemantic.Value,
            currencyCode = "CNY",
            healthState = UsageMetricHealthState.Normal,
        ),
        UsageMetric(
            id = "grantedBalance",
            label = "赠金余额",
            value = BigDecimal("28.40"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Value,
            semantic = UsageMetricSemantic.Value,
            currencyCode = "CNY",
            healthState = UsageMetricHealthState.Normal,
        ),
        UsageMetric(
            id = "availability",
            label = "账户状态",
            value = BigDecimal.ONE,
            unit = UsageMetricUnit.Boolean_,
            presentation = UsageMetricPresentation.Status,
            semantic = UsageMetricSemantic.Status,
            healthState = UsageMetricHealthState.Normal,
        ),
    )

    private fun planMetrics(withBonus: Boolean = true): List<UsageMetric> = buildList {
        // Go 按到期时间排序，加油包先到期时排在 plan-total 前面。
        if (withBonus) {
            add(progress("bonus-bonus", "加油包额度", "5", "10"))
        }
        add(progress("plan-total", "本月额度", "38", "100"))
        add(
            UsageMetric(
                id = "plan-status",
                label = "订阅状态",
                value = BigDecimal.ONE,
                unit = UsageMetricUnit.Boolean_,
                presentation = UsageMetricPresentation.Status,
                semantic = UsageMetricSemantic.Status,
                healthState = UsageMetricHealthState.Normal,
            ),
        )
    }

    @Test
    fun `compact api card keeps only the main balance like minimax`() {
        val api = UsageCardCompactSpec.orderedMetrics(
            ProviderId.StepFun,
            mapOf(CredentialMetadataKey.UsageKind to "api"),
            apiMetrics(),
        )
        // 简洁卡只取主余额，充值 / 赠金由构成策略组合，不再铺成三个数值格。
        assertEquals(listOf("balance"), api.map { it.id })
        assertEquals(CompactUsageArrangement.Balance, CompactUsageCardPresentation.arrangement(api))

        // 缺省 usageKind 时按 api 处理，与 StepFunUsageProvider 的默认模式一致。
        assertEquals(
            listOf("balance"),
            UsageCardCompactSpec.orderedMetrics(ProviderId.StepFun, emptyMap(), apiMetrics())
                .map { it.id },
        )
        assertEquals(
            listOf("toppedUpBalance", "grantedBalance"),
            CompactBalanceCompositionPolicy.segments(apiMetrics()).map { it.id },
        )
        assertEquals(
            listOf("充值", "赠金"),
            CompactBalanceCompositionPolicy.segments(apiMetrics()).map { it.label },
        )
    }

    @Test
    fun `compact plan card keeps the focus ring shape with or without bonus bucket`() {
        val withBonus = UsageCardCompactSpec.orderedMetrics(
            ProviderId.StepFun,
            mapOf(CredentialMetadataKey.UsageKind to "plan"),
            planMetrics(withBonus = true),
        )
        assertEquals(listOf("plan-total", "bonus-bonus"), withBonus.map { it.id })
        // 主额度为聚焦环，加油包为次窗口迷你进度行，与 MiniMax / OpenDesign plan 同形态。
        assertEquals(
            CompactUsageArrangement.RingWithWindows,
            CompactUsageCardPresentation.arrangement(withBonus),
        )

        val withoutBonus = UsageCardCompactSpec.orderedMetrics(
            ProviderId.StepFun,
            mapOf(CredentialMetadataKey.UsageKind to "plan"),
            planMetrics(withBonus = false),
        )
        assertEquals(listOf("plan-total"), withoutBonus.map { it.id })
        // 没有加油包时只剩主额度单环，仍走 RingWithWindows，不退回数值格。
        assertEquals(
            CompactUsageArrangement.RingWithWindows,
            CompactUsageCardPresentation.arrangement(withoutBonus),
        )

        val minimaxPlan = UsageCardCompactSpec.orderedMetrics(
            ProviderId.MiniMax,
            mapOf(CredentialMetadataKey.UsageKind to "plan"),
            listOf(progress("five-hour", "5 小时用量", "8"), progress("weekly", "每周用量", "42")),
        )
        assertEquals(
            CompactUsageCardPresentation.arrangement(minimaxPlan),
            CompactUsageCardPresentation.arrangement(withBonus),
        )
    }

    @Test
    fun `share card keeps stepfun plan token quantities`() {
        val id = UUID.randomUUID()
        val card = CredentialCardUi(
            credential = Credential(
                id = id,
                providerId = ProviderId.StepFun,
                credentialKind = CredentialKind.ApiKey,
                name = "阶跃星辰",
                metadata = mapOf(CredentialMetadataKey.UsageKind to "plan"),
            ),
            status = RefreshStatus.Ready,
            snapshot = UsageSnapshot(
                credentialId = id,
                fetchedAt = Instant.parse("2026-12-14T08:09:10Z"),
                metrics = listOf(
                    progress("plan-total", "本月额度", "632000000", "1600000000"),
                ),
                planName = "Step Plan",
                usageKind = "plan",
            ),
            isStale = false,
            error = null,
            freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
        )

        val content = requireNotNull(UsageShareContentBuilder.build(card))
        val item = content.metrics.single()
        assertEquals("40%", item.headline)
        // StepFun plan 的已用 / 总量是真实 Token 额度，分享卡保留数量明细。
        assertTrue(item.amountDetails.isNotEmpty())
        assertTrue(item.amountDetails.any { it.contains("632,000,000") })
    }
}
