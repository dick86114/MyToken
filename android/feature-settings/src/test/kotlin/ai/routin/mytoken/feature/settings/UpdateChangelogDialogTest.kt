package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

internal val SAMPLE_UPDATE_CHANGELOG = UpdateChangelogContent(
    versionName = "6.6.5",
    versionCode = 6605L,
    publishedAt = "2026-12-28T00:00:00Z",
    items = listOf(
        UpdateChangelogItem(
            UpdateChangelogCategory.Added,
            "每次更新后首次启动自动展示当前版本更新日志",
        ),
        UpdateChangelogItem(
            UpdateChangelogCategory.Fixed,
            "部分场景下打开设置页更新设置弹层后滚动位置异常",
        ),
        UpdateChangelogItem(
            UpdateChangelogCategory.Improved,
            "更新日志随版本离线内置，无网络也可查看",
        ),
        UpdateChangelogItem(UpdateChangelogCategory.Other, "其他说明"),
    ),
)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp")
class UpdateChangelogDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun longContent(count: Int = 30): UpdateChangelogContent =
        SAMPLE_UPDATE_CHANGELOG.copy(
            items = List(count) { index ->
                UpdateChangelogItem(
                    UpdateChangelogCategory.Added,
                    "第 ${index + 1} 条很长的更新日志内容，用于验证滚动区域在矮屏与大字体下仍可到达。",
                )
            },
        )

    @Test
    fun lightThemeShowsTitleSubtitleSectionItemsDonationAndDismiss() {
        var donationClicks = 0
        var dismissClicks = 0
        composeRule.setContent {
            MyTokenTheme(darkTheme = false) {
                UpdateChangelogDialog(
                    visible = true,
                    donationVisible = false,
                    currentVersionName = "6.6.5",
                    previousVersionName = "6.6.4",
                    content = SAMPLE_UPDATE_CHANGELOG,
                    onOpenDonation = { donationClicks += 1 },
                    onCloseDonation = {},
                    onDismiss = { dismissClicks += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("update_changelog_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_title")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Heading, Unit))
        composeRule.onNodeWithText("已更新到 v6.6.5").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_subtitle").assertIsDisplayed()
        composeRule.onNodeWithText("自 v6.6.4 以来的更新").assertIsDisplayed()
        composeRule.onNodeWithText(UPDATE_CHANGELOG_SECTION_TITLE).assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_version").assertIsDisplayed()
        composeRule.onNodeWithText("v6.6.5").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_date").assertIsDisplayed()
        composeRule.onNodeWithText("2026-12-28").assertIsDisplayed()

        SAMPLE_UPDATE_CHANGELOG.items.forEach { item ->
            composeRule.onNodeWithContentDescription("${item.category.label}，${item.text}")
                .assertIsDisplayed()
        }

        composeRule.onNodeWithTag("update_changelog_donation")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        composeRule.onNodeWithContentDescription("赞赏支持").assertIsDisplayed()
        // 只有图标无文字：圆形按钮无内部文本节点。
        composeRule.onNodeWithText("赞赏").assertDoesNotExist()

        val donationBounds = composeRule.onNodeWithTag("update_changelog_donation")
            .getUnclippedBoundsInRoot()
        val dismissBounds = composeRule.onNodeWithTag("update_changelog_dismiss")
            .getUnclippedBoundsInRoot()
        val donationWidth = donationBounds.right - donationBounds.left
        val donationHeight = donationBounds.bottom - donationBounds.top
        val dismissWidth = dismissBounds.right - dismissBounds.left
        assertTrue("赞赏圆钮直径应 >= 48dp，实际 $donationWidth", donationWidth >= 48.dp)
        assertTrue("赞赏圆钮触控高度应 >= 48dp，实际 $donationHeight", donationHeight >= 48.dp)
        assertTrue("赞赏圆钮应位于「知道了」左侧", donationBounds.right <= dismissBounds.left)
        assertTrue("「知道了」应占剩余宽度", dismissWidth > donationWidth)

        composeRule.onNodeWithTag("update_changelog_dismiss")
            .assertIsDisplayed()
            .assertHasClickAction()
        composeRule.onNodeWithText("知道了").assertIsDisplayed()

        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        assertEquals(1, donationClicks)
        composeRule.onNodeWithTag("update_changelog_dismiss").performClick()
        assertEquals(1, dismissClicks)
    }

    @Test
    fun nullPreviousVersionAndMissingDateUseFallbackCopy() {
        composeRule.setContent {
            MyTokenTheme(darkTheme = false) {
                UpdateChangelogDialog(
                    visible = true,
                    donationVisible = false,
                    currentVersionName = "6.6.5",
                    previousVersionName = null,
                    content = SAMPLE_UPDATE_CHANGELOG.copy(publishedAt = null),
                    onOpenDonation = {},
                    onCloseDonation = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("查看本次版本的更新内容").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_date").assertDoesNotExist()
        composeRule.onNodeWithTag("update_changelog_version").assertIsDisplayed()
    }

    @Test
    fun emptyItemsRenderDefensiveEmptyMessage() {
        composeRule.setContent {
            MyTokenTheme(darkTheme = true) {
                UpdateChangelogDialog(
                    visible = true,
                    donationVisible = false,
                    currentVersionName = "6.6.5",
                    previousVersionName = "6.6.4",
                    content = SAMPLE_UPDATE_CHANGELOG.copy(items = emptyList()),
                    onOpenDonation = {},
                    onCloseDonation = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("update_changelog_empty").assertIsDisplayed()
        composeRule.onNodeWithText(UPDATE_CHANGELOG_EMPTY).assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_item_0").assertDoesNotExist()
        composeRule.onNodeWithTag("update_changelog_dismiss").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_donation").assertIsDisplayed()
    }

    @Test
    fun darkThemeShowsChangelogAndControls() {
        composeRule.setContent {
            MyTokenTheme(darkTheme = true) {
                UpdateChangelogDialog(
                    visible = true,
                    donationVisible = false,
                    currentVersionName = "6.6.5",
                    previousVersionName = "6.6.4",
                    content = SAMPLE_UPDATE_CHANGELOG,
                    onOpenDonation = {},
                    onCloseDonation = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("update_changelog_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("已更新到 v6.6.5").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("优化，更新日志随版本离线内置，无网络也可查看")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dismiss").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_donation").assertIsDisplayed()
    }

    @Test
    fun longLogScrollsToLastItemInsideDialog() {
        composeRule.setContent {
            MyTokenTheme(darkTheme = false) {
                UpdateChangelogDialog(
                    visible = true,
                    donationVisible = false,
                    currentVersionName = "6.6.5",
                    previousVersionName = "6.6.4",
                    content = longContent(),
                    onOpenDonation = {},
                    onCloseDonation = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("update_changelog_item_29")
            .performScrollTo()
            .assertIsDisplayed()
        // 按钮固定在滚动区之外，滚动后仍可见。
        composeRule.onNodeWithTag("update_changelog_dismiss").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_donation").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun smallScreenAndLargeFontKeepButtonsVisibleAndScrollReachable() {
        var dismissClicks = 0
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                MyTokenTheme(darkTheme = false) {
                    UpdateChangelogDialog(
                        visible = true,
                        donationVisible = false,
                        currentVersionName = "6.6.5",
                        previousVersionName = "6.6.4",
                        content = longContent(12),
                        onOpenDonation = {},
                        onCloseDonation = {},
                        onDismiss = { dismissClicks += 1 },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("update_changelog_title").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dismiss").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_donation").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_item_11")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dismiss").performClick()
        assertEquals(1, dismissClicks)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun smallScreenAndFontScale2KeepsActionsVisibleAndContentScrollable() {
        var dismissClicks = 0
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
            ) {
                MyTokenTheme(darkTheme = false) {
                    UpdateChangelogDialog(
                        visible = true,
                        donationVisible = false,
                        currentVersionName = "6.6.5",
                        previousVersionName = "6.6.4",
                        content = longContent(12),
                        onOpenDonation = {},
                        onCloseDonation = {},
                        onDismiss = { dismissClicks += 1 },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("update_changelog_title").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dismiss").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_donation").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_item_11")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dismiss").performClick()
        assertEquals(1, dismissClicks)
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp")
    fun landscapeKeepsActionsFixedWhileContentScrolls() {
        composeRule.setContent {
            MyTokenTheme(darkTheme = false) {
                UpdateChangelogDialog(
                    visible = true,
                    donationVisible = false,
                    currentVersionName = "6.6.5",
                    previousVersionName = "6.6.4",
                    content = longContent(20),
                    onOpenDonation = {},
                    onCloseDonation = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("update_changelog_title").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dismiss").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_donation").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_item_19")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dismiss").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp")
    fun wideScreenCentersCardWithin420dp() {
        composeRule.setContent {
            MyTokenTheme(darkTheme = false) {
                UpdateChangelogDialog(
                    visible = true,
                    donationVisible = false,
                    currentVersionName = "6.6.5",
                    previousVersionName = "6.6.4",
                    content = SAMPLE_UPDATE_CHANGELOG,
                    onOpenDonation = {},
                    onCloseDonation = {},
                    onDismiss = {},
                )
            }
        }

        val bounds = composeRule.onNodeWithTag("update_changelog_dialog").getUnclippedBoundsInRoot()
        val width = bounds.right.value - bounds.left.value
        val center = (bounds.left.value + bounds.right.value) / 2f
        assertTrue("宽屏卡片宽度应 <= 420dp，实际 $width", width <= 420.5f)
        assertEquals(360f, center, 1.5f)
    }

    @Test
    fun hiddenDialogRendersNothing() {
        composeRule.setContent {
            MyTokenTheme(darkTheme = false) {
                UpdateChangelogDialog(
                    visible = false,
                    donationVisible = false,
                    currentVersionName = "6.6.5",
                    previousVersionName = "6.6.4",
                    content = SAMPLE_UPDATE_CHANGELOG,
                    onOpenDonation = {},
                    onCloseDonation = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("update_changelog_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("update_changelog_dismiss").assertDoesNotExist()
    }
}
