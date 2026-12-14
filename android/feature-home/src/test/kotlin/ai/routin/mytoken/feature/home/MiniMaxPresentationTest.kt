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

/** MiniMax 双模式在简洁卡、详情文案与指标排序上的表现策略。 */
class MiniMaxPresentationTest {

    private fun card(usageKind: String?, metrics: List<UsageMetric>): CredentialCardUi {
        val id = UUID.randomUUID()
        val metadata = if (usageKind == null) {
            emptyMap()
        } else {
            mapOf(CredentialMetadataKey.UsageKind to usageKind)
        }
        return CredentialCardUi(
            credential = Credential(
                id = id,
                providerId = ProviderId.MiniMax,
                credentialKind = CredentialKind.ApiKey,
                name = "MiniMax",
                metadata = metadata,
            ),
            status = RefreshStatus.Ready,
            snapshot = UsageSnapshot(
                credentialId = id,
                fetchedAt = Instant.parse("2026-12-14T08:09:10Z"),
                metrics = metrics,
                // 空 planName 用来验证详情页按计费方式回退文案。
                planName = "",
                usageKind = usageKind ?: "plan",
            ),
            isStale = false,
            error = null,
            freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
        )
    }

    private fun progress(id: String, label: String, used: String): UsageMetric = UsageMetric(
        id = id,
        label = label,
        used = BigDecimal(used),
        limit = BigDecimal("100"),
        remaining = BigDecimal("100") - BigDecimal(used),
        unit = UsageMetricUnit.Token,
        windowEnd = Instant.parse("2026-12-15T08:00:00Z"),
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun balanceMetrics(): List<UsageMetric> = listOf(
        UsageMetric(
            id = "balance",
            label = "可用余额",
            value = BigDecimal("128.40"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Balance,
            semantic = UsageMetricSemantic.Balance,
            currencyCode = "CNY",
            healthState = UsageMetricHealthState.Normal,
        ),
        UsageMetric(
            id = "cashBalance",
            label = "现金余额",
            value = BigDecimal("100.00"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Value,
            semantic = UsageMetricSemantic.Value,
            currencyCode = "CNY",
            healthState = UsageMetricHealthState.Normal,
        ),
        UsageMetric(
            id = "voucherBalance",
            label = "代金券",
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

    @Test
    fun `compact plan card keeps the two percent windows`() {
        val metrics = listOf(
            progress("five-hour", "5 小时用量", "8"),
            progress("weekly", "每周用量", "42"),
        )

        assertEquals(
            listOf("five-hour", "weekly"),
            UsageCardCompactSpec.orderedMetrics(
                ProviderId.MiniMax,
                mapOf(CredentialMetadataKey.UsageKind to "plan"),
                metrics,
            ).map { it.id },
        )
        // 缺少 usageKind 时按套餐处理。
        assertEquals(
            listOf("five-hour", "weekly"),
            UsageCardCompactSpec.orderedMetrics(ProviderId.MiniMax, emptyMap(), metrics)
                .map { it.id },
        )
    }

    @Test
    fun `compact api card keeps the balance composition`() {
        assertEquals(
            listOf("balance"),
            UsageCardCompactSpec.orderedMetrics(
                ProviderId.MiniMax,
                mapOf(CredentialMetadataKey.UsageKind to "api"),
                balanceMetrics(),
            ).map { it.id },
        )
    }

    @Test
    fun `compact balance composition recognises minimax cash and voucher metrics`() {
        assertEquals(
            listOf("cashBalance", "voucherBalance"),
            CompactBalanceCompositionPolicy.segments(balanceMetrics()).map { it.id },
        )
        assertEquals(
            listOf("现金", "代金券"),
            CompactBalanceCompositionPolicy.segments(balanceMetrics()).map { it.label },
        )
    }

    @Test
    fun `plan name falls back to the billing mode`() {
        assertEquals("M Plan 套餐", planName(card("plan", emptyList())))
        assertEquals("按量余额", planName(card("api", emptyList())))
    }

    @Test
    fun `share card keeps percentages and hides fake absolute amounts`() {
        val content = requireNotNull(
            UsageShareContentBuilder.build(
                card(
                    "plan",
                    listOf(
                        progress("five-hour", "5 小时用量", "8"),
                        progress("weekly", "每周用量", "42"),
                    ),
                ),
            ),
        )

        assertEquals(listOf("8%", "42%"), content.metrics.map { it.headline })
        assertTrue(content.metrics.all { it.amountDetails.isEmpty() })
    }

    @Test
    fun `config metadata renders minimax billing labels`() {
        assertEquals(
            "M Plan 套餐",
            metadataValue(CredentialMetadataKey.UsageKind, "plan", ProviderId.MiniMax),
        )
        assertEquals(
            "按量余额",
            metadataValue(CredentialMetadataKey.UsageKind, "api", ProviderId.MiniMax),
        )
        // 其他供应商沿用既有文案。
        assertEquals("API 按量", metadataValue(CredentialMetadataKey.UsageKind, "api"))
    }
}
