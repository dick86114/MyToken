package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenTheme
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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 完整模式回归：阶跃星辰（API 按量 / Step Plan）必须在全尺寸卡片里渲染指标，
 * 不能只剩身份与「刚刚更新」页脚。指标形状与 [StepFunUsageProvider] 输出保持一致。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1200dp")
class StepFunFullCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun stepFunCard(
        usageKind: String,
        metrics: List<UsageMetric>,
        billingMode: String? = null,
        statusText: String? = null,
    ): CredentialCardUi {
        val id = UUID.randomUUID()
        return CredentialCardUi(
            credential = Credential(
                id = id,
                providerId = ProviderId.StepFun,
                credentialKind = CredentialKind.ApiKey,
                name = "阶跃星辰",
                metadata = mapOf(CredentialMetadataKey.UsageKind to usageKind),
            ),
            status = RefreshStatus.Ready,
            snapshot = UsageSnapshot(
                credentialId = id,
                fetchedAt = Instant.parse("2026-12-14T08:09:10Z"),
                metrics = metrics,
                planName = if (usageKind == "plan") "Step Plan" else "API 余额",
                statusText = statusText,
                billingMode = billingMode,
                usageKind = usageKind,
                allowedModels = emptyList(),
            ),
            isStale = false,
            error = null,
            freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
        )
    }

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
            add(
                UsageMetric(
                    id = "bonus-bonus",
                    label = "加油包额度",
                    used = BigDecimal("5"),
                    limit = BigDecimal("10"),
                    remaining = BigDecimal("5"),
                    unit = UsageMetricUnit.Token,
                    windowEnd = Instant.parse("2027-02-14T00:00:00Z"),
                    presentation = UsageMetricPresentation.Progress,
                    semantic = UsageMetricSemantic.UsedQuota,
                    healthState = UsageMetricHealthState.Normal,
                ),
            )
        }
        add(
            UsageMetric(
                id = "plan-total",
                label = "本月额度",
                used = BigDecimal("38"),
                limit = BigDecimal("100"),
                remaining = BigDecimal("62"),
                unit = UsageMetricUnit.Token,
                windowEnd = Instant.parse("2027-01-14T00:00:00Z"),
                presentation = UsageMetricPresentation.Progress,
                semantic = UsageMetricSemantic.UsedQuota,
                healthState = UsageMetricHealthState.Normal,
            ),
        )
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

    private fun setContent(card: CredentialCardUi, density: UsageCardDensity = UsageCardDensity.FULL) {
        composeRule.setContent {
            MyTokenTheme {
                CredentialUsageCard(
                    card = card,
                    onOpen = {},
                    onRetry = {},
                    usageCardDensity = density,
                )
            }
        }
    }

    @Test
    fun apiFullCardRendersBalanceAndComposition() {
        setContent(stepFunCard(usageKind = "api", metrics = apiMetrics(), billingMode = "预付费"))

        // 修复前：StepFun 没有完整模式分支，指标区为空，只剩页脚「刚刚更新」。
        composeRule.onNodeWithText("¥128.40", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("充值 ¥100.00", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("赠金 ¥28.40", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("刚刚更新", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun planFullCardRendersQuotaAndBonusBuckets() {
        setContent(stepFunCard(usageKind = "plan", metrics = planMetrics(), billingMode = "月付"))

        composeRule.onNodeWithText("套餐额度", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("加油包额度", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("刚刚更新", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun apiCompactCardShowsMainBalanceAndCompositionOnly() {
        setContent(
            stepFunCard(usageKind = "api", metrics = apiMetrics(), billingMode = "预付费"),
            density = UsageCardDensity.COMPACT,
        )

        // 与 MiniMax api 简洁卡同形态：主余额 + 「含赠金」构成，不再铺成三个数值格。
        composeRule.onNodeWithText("¥128.40", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("含赠金 ¥28.40", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("充值余额", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("赠金余额", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("¥100.00", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("compact_ring_primary", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun planCompactCardShowsFocusRingAndBonusBar() {
        setContent(
            stepFunCard(usageKind = "plan", metrics = planMetrics(withBonus = true), billingMode = "月付"),
            density = UsageCardDensity.COMPACT,
        )

        // Step Plan 简洁卡与 MiniMax / OpenDesign plan 同形态：主额度聚焦环 + 加油包进度行。
        composeRule.onNodeWithTag("compact_ring_primary", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("月", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("compact_window_row_bonus-bonus", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("50%", useUnmergedTree = true).assertExists()
    }

    @Test
    fun planCompactCardWithoutBonusKeepsSingleRing() {
        setContent(
            stepFunCard(usageKind = "plan", metrics = planMetrics(withBonus = false), billingMode = "月付"),
            density = UsageCardDensity.COMPACT,
        )

        composeRule.onNodeWithTag("compact_ring_primary", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("compact_window_row_bonus-bonus", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText("月", useUnmergedTree = true).assertExists()
    }
}
