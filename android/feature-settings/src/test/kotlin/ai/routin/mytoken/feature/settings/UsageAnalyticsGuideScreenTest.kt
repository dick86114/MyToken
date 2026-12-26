package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1100dp")
class UsageAnalyticsGuideScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setContent(
        initialGuideRequested: Boolean = true,
        usageAnalyticsEnabled: Boolean = false,
        darkTheme: Boolean = false,
        drawerMode: Boolean = false,
        onUsageAnalyticsEnabledChange: (Boolean) -> Unit = {},
        onGuideFinished: () -> Unit = {},
    ) {
        composeRule.setContent {
            var guideRequested by remember { mutableStateOf(initialGuideRequested) }
            MyTokenTheme(darkTheme = darkTheme) {
                SettingsScreen(
                    state = SettingsUiState(
                        isLoading = false,
                        update = UpdateSettings(usageAnalyticsEnabled = usageAnalyticsEnabled),
                    ),
                    appVersion = "0.1.0",
                    onOpenAppRefreshChange = {},
                    onRetryOnFailureChange = {},
                    onOpenTransfer = {},
                    onUsageAnalyticsEnabledChange = onUsageAnalyticsEnabledChange,
                    drawerMode = drawerMode,
                    onClose = {},
                    usageAnalyticsGuideRequested = guideRequested,
                    onUsageAnalyticsGuideFinished = {
                        guideRequested = false
                        onGuideFinished()
                    },
                )
            }
        }
    }

    private fun awaitUpdateSettingsDialog() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("settings_update_settings_dialog", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun guideRequestOpensUpdateSettingsDialogScrollsAndHighlightsSwitchWithoutEnabling() {
        var finished = 0
        var toggled: Boolean? = null
        setContent(
            onUsageAnalyticsEnabledChange = { toggled = it },
            onGuideFinished = { finished += 1 },
        )
        awaitUpdateSettingsDialog()

        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_setting", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_guide_hint", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("请在这里打开「匿名使用统计」开关", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription("匿名使用统计").assertIsOff()
        assertEquals(0, finished)

        // 用户自己找到并拨动开关后，指引高亮/提示立即撤掉并结束本次引导，弹窗保持打开。
        composeRule.onNodeWithContentDescription("匿名使用统计").performClick()
        composeRule.waitForIdle()

        assertEquals(true, toggled)
        assertEquals(1, finished)
        composeRule.onNodeWithTag("usage_analytics_guide_hint", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun closingDialogClearsGuideAndManualReopenHasNoHighlight() {
        var finished = 0
        setContent(onGuideFinished = { finished += 1 })
        awaitUpdateSettingsDialog()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertExists()

        composeRule.onNodeWithText("取消", useUnmergedTree = true).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("settings_update_settings_dialog", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        }
        assertEquals(1, finished)
        composeRule.onNodeWithTag("usage_analytics_guide_hint", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertDoesNotExist()

        // 从「关于 → 更新设置」正常打开：只有弹窗，没有引导高亮。
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("关于"))
        composeRule.onNodeWithTag("settings_update_settings")
            .performScrollTo()
            .performClick()
        awaitUpdateSettingsDialog()
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_guide_hint", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertDoesNotExist()
        assertEquals(1, finished)
    }

    @Test
    fun normalEntryDoesNotShowGuideOrHighlights() {
        var finished = 0
        setContent(initialGuideRequested = false, onGuideFinished = { finished += 1 })
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("关于"))
        composeRule.onNodeWithTag("settings_update_settings")
            .performScrollTo()
            .performClick()
        awaitUpdateSettingsDialog()
        composeRule.onNodeWithTag("usage_analytics_guide_hint", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertDoesNotExist()
        assertEquals(0, finished)
    }

    @Test
    @Config(qualifiers = "w343dp-h420dp")
    fun guideRemainsVisibleOnSmallScreenAndDrawerModeInDarkTheme() {
        setContent(darkTheme = true, drawerMode = true)
        awaitUpdateSettingsDialog()

        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_setting", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_guide_hint", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription("匿名使用统计").assertIsOff()
        val settingBounds = composeRule.onNodeWithTag("usage_analytics_setting", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue((settingBounds.bottom - settingBounds.top).value > 0f)
    }
}
