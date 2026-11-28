package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenTheme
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
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Command Code 完整卡：购买剩余 / 赠送剩余图例与换行表现。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1200dp")
class CommandCodeFullCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun metric(
        id: String,
        label: String,
        used: Double? = null,
        limit: Double? = null,
        remaining: Double? = null,
        value: Double? = null,
        unit: UsageMetricUnit = UsageMetricUnit.Currency,
    ) = UsageMetric(
        id = id,
        label = label,
        used = used?.toBigDecimal(),
        limit = limit?.toBigDecimal(),
        remaining = remaining?.toBigDecimal(),
        value = value?.toBigDecimal(),
        unit = unit,
        presentation = if (used != null) {
            UsageMetricPresentation.Progress
        } else {
            UsageMetricPresentation.Value
        },
        semantic = if (used != null) UsageMetricSemantic.UsedQuota else UsageMetricSemantic.Value,
        currencyCode = if (unit == UsageMetricUnit.Currency) "$" else null,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun commandCodeCard(withBreakdown: Boolean = true): CredentialCardUi {
        val now = Instant.parse("2026-09-10T12:00:00Z")
        val credential = Credential(
            id = UUID.randomUUID(),
            providerId = ProviderId.CommandCode,
            credentialKind = CredentialKind.BearerApiKey,
            name = "Command Code",
        )
        val metrics = buildList {
            add(metric("five-hour", "5 小时", used = 2.45, limit = 14.0, remaining = 11.55))
            add(metric("weekly", "周", used = 2.45, limit = 35.0, remaining = 32.55))
            add(metric("credit-progress", "月", used = 24.11, limit = 70.0, remaining = 45.89))
            if (withBreakdown) {
                add(metric("purchased-remaining", "购买剩余", value = 12.5))
                add(metric("free-remaining", "赠送剩余", value = 3.0))
            }
            add(metric("request-count", "累计请求", value = 9700.0, unit = UsageMetricUnit.Request))
        }
        return CredentialCardUi(
            credential = credential,
            status = RefreshStatus.Ready,
            snapshot = UsageSnapshot(
                credentialId = credential.id,
                fetchedAt = now,
                metrics = metrics,
                planName = "GOAT",
                statusText = "有效",
                usageKind = "periodic",
                allowedModels = emptyList(),
            ),
            isStale = false,
            error = null,
            freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
        )
    }

    private fun setContent(card: CredentialCardUi) {
        composeRule.setContent {
            MyTokenTheme {
                CredentialUsageCard(card, onOpen = {}, onRetry = {})
            }
        }
    }

    @Test
    fun showsPurchasedAndFreeRemainingFromProviderMetrics() {
        setContent(commandCodeCard())

        // Robolectric 对 FlowRow 的可见性判定不稳定，这里用存在性 + 坐标比较。
        composeRule.onNodeWithTag("command_code_balance_breakdown", useUnmergedTree = true).assertExists()
        // Robolectric 对 FlowRow 内文本的测量宽度偏小，图例用存在性断言，
        // 是否同处一行交给下面的坐标比较。
        composeRule.onNodeWithText("购买剩余 \$12.50", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("赠送剩余 \$3.00", useUnmergedTree = true).assertExists()
        val purchased = composeRule.onNodeWithText("购买剩余 \$12.50", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val free = composeRule.onNodeWithText("赠送剩余 \$3.00", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals(
            "常态宽度下两项应在同一行",
            purchased.top.value,
            free.top.value,
            1f,
        )
    }

    @Test
    fun hidesBalanceBreakdownWhenProviderHasNoBreakdownMetrics() {
        setContent(commandCodeCard(withBreakdown = false))

        composeRule.onNodeWithTag("command_code_balance_breakdown", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("购买剩余", substring = true, useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText("赠送剩余", substring = true, useUnmergedTree = true)
            .assertDoesNotExist()
    }
}
