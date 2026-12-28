package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.DONATION_ENTRY_CONTENT_DESCRIPTION
import ai.routin.mytoken.core.ui.DONATION_QR_CONTENT_DESCRIPTION
import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp")
class MyTokenDonationDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setDonationHost(
        darkTheme: Boolean = false,
        fontScale: Float = 1f,
        onDismiss: () -> Unit = {},
        onOpenDonation: () -> Unit = {},
        openedUris: MutableList<String> = mutableListOf(),
    ) {
        val fakeUriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUris += uri
            }
        }
        composeRule.setContent {
            var donationVisible by remember { mutableStateOf(false) }
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalUriHandler provides fakeUriHandler,
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                MyTokenTheme(darkTheme = darkTheme) {
                    UpdateChangelogDialog(
                        visible = true,
                        donationVisible = donationVisible,
                        currentVersionName = "6.6.5",
                        previousVersionName = "6.6.4",
                        content = SAMPLE_UPDATE_CHANGELOG,
                        onOpenDonation = {
                            onOpenDonation()
                            donationVisible = true
                        },
                        onCloseDonation = { donationVisible = false },
                        onDismiss = onDismiss,
                    )
                }
            }
        }
    }

    @Test
    fun lightDonationLayerShowsNewCopyQrCardGithubStarAndClose() {
        val openedUris = mutableListOf<String>()
        var openCalls = 0
        var dismissCalls = 0
        setDonationHost(
            darkTheme = false,
            onDismiss = { dismissCalls += 1 },
            onOpenDonation = { openCalls += 1 },
            openedUris = openedUris,
        )

        composeRule.onNodeWithTag("update_changelog_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        assertEquals(1, openCalls)

        composeRule.onNodeWithTag("donation_dialog").assertIsDisplayed()
        composeRule.onNodeWithText(DONATION_DIALOG_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(DONATION_DIALOG_SUBTITLE).assertIsDisplayed()
        composeRule.onNodeWithText(DONATION_INTRO).assertIsDisplayed()
        composeRule.onNodeWithTag("donation_qr_card").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_qr_code")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(DONATION_QR_CONTENT_DESCRIPTION)
        composeRule.onNodeWithText(DONATION_QR_CAPTION_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(DONATION_QR_CAPTION_SUB).assertIsDisplayed()
        composeRule.onNodeWithText(DONATION_QR_CAPTION_HINT).assertIsDisplayed()
        composeRule.onNodeWithText(DONATION_GITHUB_STAR_COPY).assertIsDisplayed()
        composeRule.onNodeWithTag("donation_star_copy").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_github_star").assertIsDisplayed()
        composeRule.onNodeWithText(DONATION_GITHUB_STAR_BUTTON).assertIsDisplayed()
        composeRule.onNodeWithTag("donation_close").assertIsDisplayed()
        composeRule.onNodeWithText(DONATION_CLOSE).assertIsDisplayed()

        // 新文案逐字校验，不包含旧句与「我们从不期待经济支持。」。
        assertEquals(
            "MyToken完全免费，在本地运行，没有广告。如果它帮到了你，欢迎扫码赞赏支持它的开发。",
            DONATION_INTRO,
        )
        assertEquals(
            "在 GitHub 点一颗星能让更多人发现MyToken，也会切实帮助它继续发展。",
            DONATION_GITHUB_STAR_COPY,
        )
        composeRule.onNodeWithText("我们从不期待经济支持", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("无任何广告与数据追踪", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("MyToken 完全免费", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("发现 MyToken", substring = true).assertDoesNotExist()

        // 下层更新日志卡片隐藏无障碍且不可点。
        composeRule.onNodeWithTag("update_changelog_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("update_changelog_title").assertDoesNotExist()
        composeRule.onNodeWithTag("update_changelog_donation").assertDoesNotExist()
        composeRule.onNodeWithTag("update_changelog_dismiss").assertDoesNotExist()
        composeRule.onNodeWithTag("update_changelog_scrim").assertDoesNotExist()

        // GitHub 点星按钮仅打开仓库地址，弹层保持打开。
        composeRule.onNodeWithTag("donation_github_star").performClick()
        assertEquals(listOf(DONATION_GITHUB_URL), openedUris)
        composeRule.onNodeWithTag("donation_dialog").assertIsDisplayed()

        // 「关闭」回到更新日志弹窗。
        composeRule.onNodeWithTag("donation_close").performClick()
        composeRule.onNodeWithTag("donation_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("update_changelog_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_title").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dismiss").performClick()
        assertEquals(1, dismissCalls)
    }

    @Test
    fun outsideTapClosesDonationFirstThenChangelog() {
        var dismissCalls = 0
        setDonationHost(onDismiss = { dismissCalls += 1 })

        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        composeRule.onNodeWithTag("donation_dialog").assertIsDisplayed()

        // 点击赞赏层外部：只关闭赞赏层，更新日志弹窗保留。
        composeRule.onNodeWithTag("donation_scrim").performTouchInput {
            click(Offset(2f, 2f))
        }
        composeRule.onNodeWithTag("donation_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("update_changelog_dialog").assertIsDisplayed()
        assertEquals(0, dismissCalls)

        // 再点更新日志层外部才触发关闭回调。
        composeRule.onNodeWithTag("update_changelog_scrim").performTouchInput {
            click(Offset(2f, 2f))
        }
        assertEquals(1, dismissCalls)
    }

    @Test
    fun tappingCardDoesNotDismissDialog() {
        var dismissCalls = 0
        setDonationHost(onDismiss = { dismissCalls += 1 })

        composeRule.onNodeWithTag("update_changelog_dialog").performTouchInput {
            click(center)
        }
        composeRule.onNodeWithTag("update_changelog_dialog").assertIsDisplayed()
        assertEquals(0, dismissCalls)

        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        composeRule.onNodeWithTag("donation_dialog").performTouchInput { click(center) }
        composeRule.onNodeWithTag("donation_dialog").assertIsDisplayed()
        assertEquals(0, dismissCalls)
    }

    @Test
    fun darkThemeKeepsWhiteQrCardAndDonationPalette() {
        var capturedQrCard: Color? = null
        var capturedBorderAlpha = 0f
        val fakeUriHandler = object : UriHandler {
            override fun openUri(uri: String) {}
        }
        composeRule.setContent {
            var donationVisible by remember { mutableStateOf(false) }
            CompositionLocalProvider(LocalUriHandler provides fakeUriHandler) {
                MyTokenTheme(darkTheme = true) {
                    val colors = MyTokenThemeTokens.colors
                    capturedQrCard = colors.donationQrCard
                    capturedBorderAlpha = colors.donationQrCardBorder.alpha
                    UpdateChangelogDialog(
                        visible = true,
                        donationVisible = donationVisible,
                        currentVersionName = "6.6.5",
                        previousVersionName = "6.6.4",
                        content = SAMPLE_UPDATE_CHANGELOG,
                        onOpenDonation = { donationVisible = true },
                        onCloseDonation = { donationVisible = false },
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        composeRule.onNodeWithTag("donation_dialog").assertIsDisplayed()
        composeRule.onNodeWithText(DONATION_INTRO).assertIsDisplayed()
        composeRule.onNodeWithTag("donation_qr_card").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_qr_code")
            .assertContentDescriptionEquals(DONATION_QR_CONTENT_DESCRIPTION)
        composeRule.onNodeWithTag("donation_github_star").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_close").assertIsDisplayed()

        // 深色主题下二维码白卡仍使用纯白 token，不做反色；描边为极淡白线。
        assertEquals(Color.White, capturedQrCard)
        assertTrue(capturedBorderAlpha in 0.01f..0.3f)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun smallScreenAndLargeFontAllowScrollingToStarButtonAndKeepCloseVisible() {
        setDonationHost(darkTheme = false, fontScale = 1.5f)

        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        composeRule.onNodeWithTag("donation_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_close").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_intro").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_github_star")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("donation_close").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun smallScreenAndFontScale2KeepsCloseFixedAndScrollReachesStarButton() {
        setDonationHost(darkTheme = true, fontScale = 2.0f)

        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        composeRule.onNodeWithTag("donation_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_close").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_github_star")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("donation_close").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp")
    fun landscapeKeepsCloseFixedAndScrollReachesStarButton() {
        setDonationHost(darkTheme = false)

        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        composeRule.onNodeWithTag("donation_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_close").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_github_star")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("donation_close").assertIsDisplayed()
    }

    @Test
    fun entryButtonUsesDonationContentDescription() {
        setDonationHost()

        composeRule.onNodeWithContentDescription(DONATION_ENTRY_CONTENT_DESCRIPTION)
            .assertIsDisplayed()
    }
}
