package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenDecoration
import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 独立主题设置页：外观、六套配色、五种报告装饰。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1100dp")
class ThemeSettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setContent(
        initial: DisplaySettings = DisplaySettings(),
        onBack: () -> Unit = {},
        onDisplayChange: (DisplaySettings) -> Unit = {},
    ) {
        composeRule.setContent {
            var display by remember { mutableStateOf(initial) }
            MyTokenTheme {
                ThemeSettingsScreen(
                    display = display,
                    onBack = onBack,
                    onThemeModeChange = {
                        display = display.copy(themeMode = it)
                        onDisplayChange(display)
                    },
                    onThemeFamilyChange = {
                        display = display.copy(themeFamily = it)
                        onDisplayChange(display)
                    },
                    onDecorationChange = {
                        display = display.copy(decoration = it)
                        onDisplayChange(display)
                    },
                )
            }
        }
    }

    @Test
    fun rendersAllAppearanceThemeAndDecorationOptions() {
        setContent()

        composeRule.onNodeWithTag("theme_settings_header").assertIsDisplayed()
        listOf("theme_option_SYSTEM", "theme_option_LIGHT", "theme_option_DARK").forEach {
            composeRule.onNodeWithTag(it).assertIsDisplayed()
        }

        MyTokenThemeFamily.entries.forEach { family ->
            composeRule.onNodeWithTag("theme_settings_list")
                .performScrollToNode(hasTestTag("theme_family_${family.name}"))
            composeRule.onNodeWithTag("theme_family_${family.name}").assertIsDisplayed()
            composeRule.onNodeWithTag(
                "theme_family_swatch_${family.name}",
                useUnmergedTree = true,
            ).assertIsDisplayed()
        }

        MyTokenDecoration.entries.forEach { decoration ->
            composeRule.onNodeWithTag("theme_settings_list")
                .performScrollToNode(hasTestTag("decoration_option_${decoration.storageValue}"))
            composeRule.onNodeWithTag("decoration_option_${decoration.storageValue}")
                .assertIsDisplayed()
            composeRule.onNodeWithTag(
                "decoration_preview_${decoration.storageValue}",
                useUnmergedTree = true,
            ).assertIsDisplayed()
        }
    }

    @Test
    fun selectionsUpdateStateImmediately() {
        var latest = DisplaySettings()
        setContent(onDisplayChange = { latest = it })

        composeRule.onNodeWithTag("theme_option_DARK").performClick().assertIsSelected()
        assertEquals(AppThemeMode.DARK, latest.themeMode)

        composeRule.onNodeWithTag("theme_settings_list")
            .performScrollToNode(hasTestTag("theme_family_FJORD"))
        composeRule.onNodeWithTag("theme_family_FJORD").performClick().assertIsSelected()
        assertEquals(MyTokenThemeFamily.FJORD, latest.themeFamily)

        composeRule.onNodeWithTag("theme_settings_list")
            .performScrollToNode(hasTestTag("decoration_option_aurora"))
        composeRule.onNodeWithTag("decoration_option_aurora").performClick().assertIsSelected()
        assertEquals(MyTokenDecoration.AURORA, latest.decoration)
    }

    @Test
    fun backInvokesCallback() {
        var backs = 0
        setContent(onBack = { backs++ })

        composeRule.onNodeWithTag("theme_settings_back").performClick()
        assertEquals(1, backs)
    }
}
