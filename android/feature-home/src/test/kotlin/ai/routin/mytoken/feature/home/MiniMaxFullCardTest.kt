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

/** 完整模式回归：MiniMax 套餐双窗口与按量余额都必须渲染，不能只剩页脚。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1200dp")
class MiniMaxFullCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun card(usageKind: String, metrics: List<UsageMetric>): CredentialCardUi {
        val id = UUID.randomUUID()
        return CredentialCardUi(
            credential = Credential(
                id = id,
                providerId = ProviderId.MiniMax,
                credentialKind = CredentialKind.ApiKey,
                name = "MiniMax",
                metadata = mapOf(CredentialMetadataKey.UsageKind to usageKind),
            ),
            status = RefreshStatus.Ready,
            snapshot = UsageSnapshot(
                credentialId = id,
                fetchedAt = Instant.parse("2026-12-14T08:09:10Z"),
                metrics = metrics,
                planName = if (usageKind == "api") "按量余额" else "M Plan",
                usageKind = usageKind,
            ),
            isStale = false,
            error = null,
            freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
        )
    }

    private fun percent(id: String, label: String, used: String): UsageMetric = UsageMetric(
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

    private fun balance(id: String, label: String, value: String): UsageMetric = UsageMetric(
        id = id,
        label = label,
        value = BigDecimal(value),
        unit = UsageMetricUnit.Currency,
        presentation = if (id == "balance") {
            UsageMetricPresentation.Balance
        } else {
            UsageMetricPresentation.Value
        },
        semantic = if (id == "balance") UsageMetricSemantic.Balance else UsageMetricSemantic.Value,
        currencyCode = "CNY",
        healthState = UsageMetricHealthState.Normal,
    )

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
    fun planCardRendersBothPercentWindows() {
        setContent(
            card(
                usageKind = "plan",
                metrics = listOf(
                    percent("five-hour", "5 小时用量", "8"),
                    percent("weekly", "每周用量", "42"),
                ),
            ),
        )

        composeRule.onNodeWithText("5 小时用量", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("本周用量", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("42%", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("刚刚更新", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun apiCardRendersBalanceAndCashVoucherComposition() {
        setContent(
            card(
                usageKind = "api",
                metrics = listOf(
                    balance("balance", "可用余额", "128.40"),
                    balance("cashBalance", "现金余额", "100.00"),
                    balance("voucherBalance", "代金券", "28.40"),
                ),
            ),
        )

        composeRule.onNodeWithText("¥128.40", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("现金 ¥100.00", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("代金券 ¥28.40", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("刚刚更新", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun planCompactCardUsesFocusRingAndWeeklyBar() {
        setContent(
            card(
                usageKind = "plan",
                metrics = listOf(
                    percent("five-hour", "5 小时用量", "8"),
                    percent("weekly", "每周用量", "42"),
                ),
            ),
            density = UsageCardDensity.COMPACT,
        )

        // 与 OpenDesign plan 简洁卡同形态：聚焦环主指标 + 次窗口进度条，不混入余额。
        composeRule.onNodeWithTag("compact_ring_primary", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("compact_window_row_weekly", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("42%", useUnmergedTree = true).assertExists()
    }

    @Test
    fun apiCompactCardShowsMainBalanceAndGrantedCompositionOnly() {
        setContent(
            card(
                usageKind = "api",
                metrics = listOf(
                    balance("balance", "可用余额", "128.40"),
                    balance("cashBalance", "现金余额", "100.00"),
                    balance("voucherBalance", "代金券", "28.40"),
                ),
            ),
            density = UsageCardDensity.COMPACT,
        )

        composeRule.onNodeWithText("¥128.40", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("含赠金 ¥28.40", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("现金余额", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("代金券", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("compact_ring_primary", useUnmergedTree = true).assertDoesNotExist()
    }
}
