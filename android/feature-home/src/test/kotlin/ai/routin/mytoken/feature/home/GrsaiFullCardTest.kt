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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Grsai 纯余额卡：账户剩余积分为主视觉，限额 Key 时附带本 Key 剩余积分，不伪造构成。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1200dp")
class GrsaiFullCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun balance(value: String = "3800") = UsageMetric(
        id = "balance",
        label = "剩余积分",
        value = BigDecimal(value),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Balance,
        semantic = UsageMetricSemantic.Balance,
        currencyCode = "积分",
        healthState = UsageMetricHealthState.Normal,
    )

    private fun keyRemaining(value: String = "1200") = UsageMetric(
        id = "key-remaining",
        label = "本 Key 剩余积分",
        value = BigDecimal(value),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Value,
        semantic = UsageMetricSemantic.Value,
        currencyCode = "积分",
        healthState = UsageMetricHealthState.Normal,
    )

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
    fun fullCardType0ShowsOnlyAccountBalanceWithoutFabricatedComposition() {
        setContent(card(listOf(balance())), UsageCardDensity.FULL)

        composeRule.onNodeWithText("剩余积分", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("3.8k", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithContentDescription("3,800 积分", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("本 Key 剩余积分", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("余额构成", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("充值", substring = true, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("赠金", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun fullCardType1ShowsKeyRemainingAlongsideAccountBalance() {
        setContent(card(listOf(balance(), keyRemaining())), UsageCardDensity.FULL)

        composeRule.onNodeWithText("剩余积分", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("3.8k", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("本 Key 剩余积分", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("1.2k", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithContentDescription("3,800 积分", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithContentDescription("1,200 积分", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("余额构成", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun compactCardShowsAccountBalanceOnlyWithoutKeyRemaining() {
        setContent(card(listOf(balance(), keyRemaining())), UsageCardDensity.COMPACT)

        composeRule.onNodeWithText("3.8k", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithContentDescription("3,800 积分", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("1.2k", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("本 Key 剩余积分", useUnmergedTree = true).assertDoesNotExist()
    }
}
