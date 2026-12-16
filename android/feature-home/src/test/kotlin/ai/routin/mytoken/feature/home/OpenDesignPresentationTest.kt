package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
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

/** OpenDesign 在简洁卡、详情文案与分享卡上的表现策略。 */
class OpenDesignPresentationTest {

    private fun credential(metadata: Map<CredentialMetadataKey, String> = emptyMap()) = Credential(
        id = UUID.randomUUID(),
        providerId = ProviderId.OpenDesign,
        credentialKind = CredentialKind.ApiKey,
        name = "OpenDesign",
        metadata = metadata,
    )

    private fun card(
        metrics: List<UsageMetric>,
        planName: String = "",
        statusText: String? = null,
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
    ): CredentialCardUi {
        val id = UUID.randomUUID()
        return CredentialCardUi(
            credential = credential(metadata),
            status = RefreshStatus.Ready,
            snapshot = UsageSnapshot(
                credentialId = id,
                fetchedAt = Instant.parse("2026-12-16T08:09:10Z"),
                metrics = metrics,
                planName = planName,
                statusText = statusText,
            ),
            isStale = false,
            error = null,
            freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
        )
    }

    private fun progress(id: String, label: String, used: String, limit: String): UsageMetric =
        UsageMetric(
            id = id,
            label = label,
            used = BigDecimal(used),
            limit = BigDecimal(limit),
            remaining = BigDecimal(limit) - BigDecimal(used),
            unit = UsageMetricUnit.Currency,
            windowEnd = Instant.parse("2026-12-16T05:00:00Z"),
            presentation = UsageMetricPresentation.Progress,
            semantic = UsageMetricSemantic.UsedQuota,
            currencyCode = "USD",
            healthState = UsageMetricHealthState.Normal,
        )

    private fun balance(value: String): UsageMetric = UsageMetric(
        id = "balance",
        label = "可用余额",
        value = BigDecimal(value),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Balance,
        semantic = UsageMetricSemantic.Balance,
        currencyCode = "USD",
        healthState = UsageMetricHealthState.Normal,
    )

    @Test
    fun compactCardKeepsDualWindowsOnlyAndMatchesSubscriptionShape() {
        val metrics = listOf(balance("0.6375"), progress("weekly", "每周用量", "12", "220"), progress("five-hour", "5 小时用量", "0.5", "5"))
        val ordered = UsageCardCompactSpec.orderedMetrics(ProviderId.OpenDesign, emptyMap(), metrics)
        // 简洁卡只取双窗口，余额不进简洁卡清单（留给完整模式）。
        assertEquals(listOf("five-hour", "weekly"), ordered.map { it.id })
        // 与 MiniMax / StepFun plan 等订阅卡同一渲染形态：聚焦环 + 次窗口进度条。
        assertEquals(
            CompactUsageArrangement.RingWithWindows,
            CompactUsageCardPresentation.arrangement(ordered),
        )
        val minimaxPlan = UsageCardCompactSpec.orderedMetrics(
            ProviderId.MiniMax,
            mapOf(ai.routin.mytoken.domain.model.CredentialMetadataKey.UsageKind to "plan"),
            metrics,
        )
        assertEquals(
            CompactUsageCardPresentation.arrangement(minimaxPlan),
            CompactUsageCardPresentation.arrangement(ordered),
        )
    }

    @Test
    fun compactCardFallsBackToBalanceWhenPlanIsIneligible() {
        val metrics = listOf(balance("3.25"))
        assertEquals(
            listOf("balance"),
            UsageCardCompactSpec.orderedMetrics(ProviderId.OpenDesign, emptyMap(), metrics)
                .map { it.id },
        )
        assertEquals(
            CompactUsageArrangement.Balance,
            CompactUsageCardPresentation.arrangement(
                UsageCardCompactSpec.orderedMetrics(ProviderId.OpenDesign, emptyMap(), metrics),
            ),
        )
    }

    @Test
    fun planNameFallsBackToCodingPlan() {
        assertEquals("Coding Plan", planName(card(emptyList(), planName = "")))
        assertEquals("OpenDesign Go", planName(card(emptyList(), planName = "OpenDesign Go")))
    }

    @Test
    fun credentialKindAndMetadataLabelsMatchTheEditor() {
        assertEquals("Control Key", credentialKindLabel(CredentialKind.ApiKey, ProviderId.OpenDesign))
        assertEquals("API Key", credentialKindLabel(CredentialKind.ApiKey, ProviderId.MiniMax))
        assertEquals(
            "Workspace ID",
            metadataLabel(CredentialMetadataKey.WorkspaceID),
        )
        assertEquals(
            "ws-manual",
            metadataValue(CredentialMetadataKey.WorkspaceID, "ws-manual", ProviderId.OpenDesign),
        )
    }

    @Test
    fun shareCardKeepsPercentHeadlinesAndUsdAmounts() {
        val content = requireNotNull(
            UsageShareContentBuilder.build(
                card(
                    listOf(
                        progress("five-hour", "5 小时用量", "0.5", "5"),
                        progress("weekly", "每周用量", "12", "220"),
                        balance("0.6375"),
                    ),
                    planName = "OpenDesign Go",
                ),
            ),
        )

        assertEquals(listOf("10%", "5%", "$0.64"), content.metrics.map { it.headline })
        assertTrue(
            content.metrics[0].amountDetails.any { it.contains("$0.50 / $5.00") },
        )
        assertEquals("OpenDesign · OpenDesign Go", content.subtitle)
    }

    @Test
    fun densitySwitchForOpenDesignFollowsGenericPolicy() {
        assertTrue(UsageCardDensity.COMPACT.isCompact())
        assertTrue(!UsageCardDensity.FULL.isCompact())
    }
}
