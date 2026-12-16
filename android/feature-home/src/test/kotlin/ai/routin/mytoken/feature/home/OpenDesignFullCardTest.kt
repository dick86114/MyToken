package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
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

/** 完整/简洁卡回归：OpenDesign 双窗口 + 余额、未开通状态都必须渲染。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1200dp")
class OpenDesignFullCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun card(
        metrics: List<UsageMetric>,
        planName: String = "OpenDesign Go",
        statusText: String? = null,
        density: UsageCardDensity = UsageCardDensity.FULL,
    ): Pair<CredentialCardUi, UsageCardDensity> {
        val id = UUID.randomUUID()
        return CredentialCardUi(
            credential = Credential(
                id = id,
                providerId = ProviderId.OpenDesign,
                credentialKind = CredentialKind.ApiKey,
                name = "OpenDesign",
            ),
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
        ) to density
    }

    private fun percent(id: String, label: String, used: String, limit: String): UsageMetric =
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

    private fun setContent(card: CredentialCardUi, density: UsageCardDensity) {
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
    fun fullCardRendersBothWindowsAndBalanceFooter() {
        val (card, density) = card(
            listOf(
                percent("five-hour", "5 小时用量", "0.5", "5"),
                percent("weekly", "每周用量", "12", "220"),
                balance("0.6375"),
            ),
        )
        setContent(card, density)

        composeRule.onNodeWithText("5 小时用量", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("本周用量", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("可用余额", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("$0.64", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("刚刚更新", substring = true, useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun compactCardRendersFocusRingAndWeeklyBarWithoutBalance() {
        val (card, density) = card(
            metrics = listOf(
                percent("five-hour", "5 小时用量", "0.5", "5"),
                percent("weekly", "每周用量", "12", "220"),
                balance("0.6375"),
            ),
            density = UsageCardDensity.COMPACT,
        )
        setContent(card, density)

        // 与 MiniMax / StepFun plan 简洁卡同形态：聚焦环主指标 + 次窗口进度条，不显示余额。
        composeRule.onNodeWithTag("compact_ring_primary", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("5 小时", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("compact_window_row_weekly", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("5%", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("$0.64", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("可用余额", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun compactIneligiblePlanFallsBackToBalanceInsteadOfBlank() {
        val (card, density) = card(
            metrics = listOf(balance("3.25")),
            statusText = "Coding Plan 未开通或不可用",
            density = UsageCardDensity.COMPACT,
        )
        setContent(card, density)

        composeRule.onNodeWithText("$3.25", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("compact_ring_primary", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun ineligiblePlanShowsBalanceAndStatusText() {
        val (card, density) = card(
            metrics = listOf(balance("3.25")),
            statusText = "Coding Plan 未开通或不可用",
        )
        setContent(card, density)

        composeRule.onNodeWithText("账户余额 · USD", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("$3.25", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("Coding Plan 未开通或不可用", useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun fullCardPeriodWindowUsesItsOwnLabel() {
        val period = UsageMetric(
            id = "period-2592000",
            label = "30 天用量",
            used = BigDecimal("0.05"),
            limit = BigDecimal("0.1"),
            remaining = BigDecimal("0.05"),
            unit = UsageMetricUnit.Currency,
            windowEnd = Instant.parse("2027-01-15T00:00:00Z"),
            presentation = UsageMetricPresentation.Progress,
            semantic = UsageMetricSemantic.UsedQuota,
            currencyCode = "USD",
            healthState = UsageMetricHealthState.Normal,
        )
        val (card, density) = card(
            metrics = listOf(period, balance("1.5")),
            planName = "OpenDesign Go Max",
        )
        setContent(card, density)

        composeRule.onNodeWithText("30 天用量", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("full_ring_primary", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("$1.50", useUnmergedTree = true).assertExists()
    }
}
