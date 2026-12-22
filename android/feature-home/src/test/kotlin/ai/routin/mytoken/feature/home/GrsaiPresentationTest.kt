package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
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

/** Grsai（纯余额模板）在简洁卡、详情文案与分享卡上的表现策略。 */
class GrsaiPresentationTest {

    private fun metric(
        id: String,
        label: String,
        value: String,
        presentation: UsageMetricPresentation = UsageMetricPresentation.Balance,
        semantic: UsageMetricSemantic = if (presentation == UsageMetricPresentation.Balance) {
            UsageMetricSemantic.Balance
        } else {
            UsageMetricSemantic.Value
        },
    ): UsageMetric = UsageMetric(
        id = id,
        label = label,
        value = BigDecimal(value),
        unit = UsageMetricUnit.Currency,
        presentation = presentation,
        semantic = semantic,
        currencyCode = "积分",
        healthState = UsageMetricHealthState.Normal,
    )

    private fun balance(value: String = "3800") =
        metric("balance", "剩余积分", value)

    private fun keyRemaining(value: String = "1200") =
        metric("key-remaining", "本 Key 剩余积分", value, UsageMetricPresentation.Value)

    private fun card(metrics: List<UsageMetric>): CredentialCardUi {
        val id = UUID.randomUUID()
        return CredentialCardUi(
            credential = Credential(
                id = id,
                providerId = ProviderId.Grsai,
                credentialKind = CredentialKind.ApiKey,
                name = "Grsai",
            ),
            status = RefreshStatus.Ready,
            snapshot = UsageSnapshot(
                credentialId = id,
                fetchedAt = Instant.parse("2026-12-22T08:00:00Z"),
                metrics = metrics,
                planName = "",
            ),
            isStale = false,
            error = null,
            freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
        )
    }

    @Test
    fun compactCardKeepsOnlyMainBalanceEvenWhenKeyRemainingExists() {
        val metrics = listOf(balance(), keyRemaining())
        val ordered = UsageCardCompactSpec.orderedMetrics(ProviderId.Grsai, emptyMap(), metrics)

        assertEquals(listOf("balance"), ordered.map { it.id })
        assertEquals(
            CompactUsageArrangement.Balance,
            CompactUsageCardPresentation.arrangement(ordered),
        )
    }

    @Test
    fun planNameFallsBackToIntegralBalance() {
        assertEquals("积分余额", planName(card(listOf(balance()))))
    }

    @Test
    fun formatCurrencyShowsCompactIntegralWithoutUnit() {
        assertEquals("3.8k", formatCurrency(BigDecimal("3800"), "积分"))
        assertEquals("30.3M", formatCurrency(BigDecimal("30301762"), "积分"))
        assertEquals("3,800 积分", formatCurrencyExact(BigDecimal("3800"), "积分"))
    }

    @Test
    fun detailShowsKeyRemainingAsUsageDetailValue() {
        val metrics = listOf(balance(), keyRemaining())
        val presentations = metrics.filter {
            it.presentation == UsageMetricPresentation.Value ||
                it.presentation == UsageMetricPresentation.Status
        }
        assertEquals(listOf("key-remaining"), presentations.map { it.id })
        assertEquals("1.2k", formatDetailMetricValue(presentations.single()))
    }

    @Test
    fun shareCardUsesIntegralHeadlinesAndProviderName() {
        val content = requireNotNull(
            UsageShareContentBuilder.build(card(listOf(balance(), keyRemaining()))),
        )

        assertEquals("Grsai", content.providerName)
        assertEquals("Grsai", content.subtitle)
        assertEquals(listOf("3.8k", "1.2k"), content.metrics.map { it.headline })
        assertEquals(listOf("剩余积分", "本 Key 剩余积分"), content.metrics.map { it.title })
        assertEquals(ProviderId.Grsai, content.providerId)
        assertTrue(content.passCode.startsWith("PASS #TK-"))
    }
}
