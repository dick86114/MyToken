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
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 设置面板内的主题设置下级页：外观、六套配色（三列）、五种装饰（两列）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1100dp")
class ThemeSettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setContent(
        initial: DisplaySettings = DisplaySettings(),
        onBack: () -> Unit = {},
        onClose: (() -> Unit)? = null,
        drawerMode: Boolean = false,
        onDisplayChange: (DisplaySettings) -> Unit = {},
    ) {
        composeRule.setContent {
            var display by remember { mutableStateOf(initial) }
            MyTokenTheme {
                ThemeSettingsPane(
                    display = display,
                    drawerMode = drawerMode,
                    onBack = onBack,
                    onClose = onClose,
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
                    onAppIconChange = {
                        display = display.copy(appIcon = it)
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
    fun rendersAllAppIconVariantsWithRefreshNote() {
        setContent()

        composeRule.onNodeWithTag("theme_settings_list")
            .performScrollToNode(hasTestTag("theme_settings_app_icon"))
        composeRule.onNodeWithTag("theme_settings_app_icon").assertIsDisplayed()
        AppIconVariant.entries.forEach { variant ->
            composeRule.onNodeWithTag("app_icon_option_${variant.storageValue}")
                .assertIsDisplayed()
            composeRule.onNodeWithTag(
                "app_icon_preview_${variant.storageValue}",
                useUnmergedTree = true,
            ).assertIsDisplayed()
        }
        // 预览标注与设置项名称使用主人定名的文案。
        listOf("原版", "琥珀", "瓷白").forEach { label ->
            composeRule.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        }
        composeRule.onNodeWithText("切换后桌面图标可能短暂消失或延迟刷新，属系统行为。")
            .assertIsDisplayed()
    }

    @Test
    fun selectingAppIconUpdatesStateImmediately() {
        var latest = DisplaySettings()
        setContent(onDisplayChange = { latest = it })

        composeRule.onNodeWithTag("theme_settings_list")
            .performScrollToNode(hasTestTag("app_icon_option_yellow"))
        composeRule.onNodeWithTag("app_icon_option_original").assertIsSelected()
        composeRule.onNodeWithTag("app_icon_option_yellow").performClick().assertIsSelected()
        assertEquals(AppIconVariant.YELLOW, latest.appIcon)

        composeRule.onNodeWithTag("app_icon_option_white").performClick().assertIsSelected()
        assertEquals(AppIconVariant.WHITE, latest.appIcon)

        composeRule.onNodeWithTag("app_icon_option_original").performClick().assertIsSelected()
        assertEquals(AppIconVariant.ORIGINAL, latest.appIcon)
    }

    @Test
    fun appIconVariantsUseThreeColumns() {
        setContent()

        composeRule.onNodeWithTag("theme_settings_list")
            .performScrollToNode(hasTestTag("theme_settings_app_icon"))
        val original = composeRule.onNodeWithTag("app_icon_option_original")
            .getUnclippedBoundsInRoot()
        val yellow = composeRule.onNodeWithTag("app_icon_option_yellow")
            .getUnclippedBoundsInRoot()
        val white = composeRule.onNodeWithTag("app_icon_option_white")
            .getUnclippedBoundsInRoot()

        assertEquals("三套图标应在同一行", original.top.value, yellow.top.value, 1f)
        assertEquals("三套图标应在同一行", original.top.value, white.top.value, 1f)
        assertTrue("瓷白应排在最右侧", white.left > yellow.left)
    }

    @Test
    fun themeColorsUseThreeColumnsAndDecorationsUseTwo() {
        setContent()

        val amber = composeRule.onNodeWithTag("theme_family_AMBER").getUnclippedBoundsInRoot()
        val obsidian = composeRule.onNodeWithTag("theme_family_OBSIDIAN").getUnclippedBoundsInRoot()
        val fjord = composeRule.onNodeWithTag("theme_family_FJORD").getUnclippedBoundsInRoot()
        val celadon = composeRule.onNodeWithTag("theme_family_CELADON").getUnclippedBoundsInRoot()
        assertEquals("主题配色第一行应有三列", amber.top.value, obsidian.top.value, 1f)
        assertEquals("主题配色第一行应有三列", amber.top.value, fjord.top.value, 1f)
        assertTrue("第四个主题应换到第二行", celadon.top.value > amber.bottom.value)

        composeRule.onNodeWithTag("theme_settings_list")
            .performScrollToNode(hasTestTag("decoration_option_contour"))
        val none = composeRule.onNodeWithTag("decoration_option_none").getUnclippedBoundsInRoot()
        val guilloche = composeRule.onNodeWithTag("decoration_option_guilloche")
            .getUnclippedBoundsInRoot()
        val aurora = composeRule.onNodeWithTag("decoration_option_aurora").getUnclippedBoundsInRoot()
        assertEquals("报告装饰第一行应有两列", none.top.value, guilloche.top.value, 1f)
        assertTrue("第三个装饰应换到第二行", aurora.top.value > none.bottom.value)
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

    @Test
    fun drawerModeKeepsCloseAction() {
        var closes = 0
        setContent(drawerMode = true, onClose = { closes++ })

        composeRule.onNodeWithTag("settings_close", useUnmergedTree = true).performClick()
        assertEquals(1, closes)
    }
}
