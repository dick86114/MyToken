package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h900dp")
class UsageAnalyticsPromptDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lightThemeShowsPrivacyCopyAndAcceptButton() {
        var accepted = 0
        var declined = 0
        composeRule.setContent {
            MyTokenTheme(darkTheme = false) {
                UsageAnalyticsPromptDialog(
                    visible = true,
                    onAccept = { accepted += 1 },
                    onDecline = { declined += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("usage_analytics_prompt").assertIsDisplayed()
        composeRule.onNodeWithText(USAGE_ANALYTICS_PROMPT_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(USAGE_ANALYTICS_PROMPT_BODY).assertIsDisplayed()
        composeRule.onNodeWithText(USAGE_ANALYTICS_PROMPT_ACCEPT).assertIsDisplayed()
        composeRule.onNodeWithText(USAGE_ANALYTICS_PROMPT_DECLINE).assertIsDisplayed()
        composeRule.onNodeWithText("默认关闭", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("不包含账号、密钥、Token、用量、余额或任何个人数据", substring = true)
            .assertIsDisplayed()

        composeRule.onNodeWithTag("usage_analytics_prompt_accept").performClick()

        assertEquals(1, accepted)
        assertEquals(0, declined)
    }

    @Test
    fun darkThemeShowsPromptAndDeclineButton() {
        var accepted = 0
        var declined = 0
        composeRule.setContent {
            MyTokenTheme(darkTheme = true) {
                UsageAnalyticsPromptDialog(
                    visible = true,
                    onAccept = { accepted += 1 },
                    onDecline = { declined += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("usage_analytics_prompt").assertIsDisplayed()
        composeRule.onNodeWithText(USAGE_ANALYTICS_PROMPT_BODY).assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_prompt_decline").performClick()

        assertEquals(0, accepted)
        assertEquals(1, declined)
    }

    @Test
    fun hiddenPromptRendersNothing() {
        composeRule.setContent {
            MyTokenTheme {
                UsageAnalyticsPromptDialog(
                    visible = false,
                    onAccept = {},
                    onDecline = {},
                )
            }
        }

        composeRule.onNodeWithTag("usage_analytics_prompt").assertDoesNotExist()
        composeRule.onNodeWithText(USAGE_ANALYTICS_PROMPT_TITLE).assertDoesNotExist()
    }
}
