package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.DONATION_ENTRY_CONTENT_DESCRIPTION
import ai.routin.mytoken.core.ui.DONATION_QR_CONTENT_DESCRIPTION
import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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

    private fun assertTouchHeightAtLeast48Dp(tag: String) {
        val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue("$tag 触控高度应 >= 48dp，实际 $height", height >= 48.dp)
    }

    private fun assertQrCardRenderedWhite(darkTheme: Boolean) {
        setDonationHost(darkTheme = darkTheme)
        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        composeRule.onNodeWithTag("donation_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_qr_card").assertIsDisplayed()
        composeRule.waitForIdle()
        val cardBounds = composeRule.onNodeWithTag("donation_qr_card")
            .fetchSemanticsNode()
            .boundsInRoot
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue("应存在赞赏弹窗 Dialog", dialog != null)
        val decorView = requireNotNull(requireNotNull(dialog).window).decorView
        assertTrue("Dialog decorView 应已布局", decorView.width > 0 && decorView.height > 0)
        val bitmap = Bitmap.createBitmap(decorView.width, decorView.height, Bitmap.Config.ARGB_8888)
        decorView.draw(Canvas(bitmap))
        assertTrue(
            "QR 卡绘制区域应落在弹窗画布内: card=$cardBounds, bitmap=${bitmap.width}x${bitmap.height}",
            cardBounds.left >= 0f &&
                cardBounds.top >= 0f &&
                cardBounds.right <= bitmap.width + 0.5f &&
                cardBounds.bottom <= bitmap.height + 0.5f,
        )
        // 208dp 白卡内 QR 为 188dp + 四周 10dp 静区；在四边静区中线（5dp 处）采样必须纯白。
        val inset = (cardBounds.width * 5f / 208f).coerceAtLeast(2f)
        val samples = listOf(
            cardBounds.center.x to cardBounds.top + inset,
            cardBounds.center.x to cardBounds.bottom - inset,
            cardBounds.left + inset to cardBounds.center.y,
            cardBounds.right - inset to cardBounds.center.y,
        )
        samples.forEach { (px, py) ->
            val x = px.toInt().coerceIn(0, bitmap.width - 1)
            val y = py.toInt().coerceIn(0, bitmap.height - 1)
            assertEquals(
                "darkTheme=$darkTheme QR 白卡静区像素 ($x,$y) 应为白色，实际 0x${Integer.toHexString(bitmap.getPixel(x, y))}",
                true,
                isNearWhite(bitmap.getPixel(x, y)),
            )
        }
    }

    private fun isNearWhite(pixel: Int): Boolean =
        android.graphics.Color.red(pixel) >= 252 &&
            android.graphics.Color.green(pixel) >= 252 &&
            android.graphics.Color.blue(pixel) >= 252 &&
            android.graphics.Color.alpha(pixel) == 255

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
        assertTouchHeightAtLeast48Dp("donation_github_star")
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
        assertTouchHeightAtLeast48Dp("donation_github_star")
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
        assertTouchHeightAtLeast48Dp("donation_github_star")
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

    @Test
    fun lightQrCardRendersWhiteQuietZone() {
        assertQrCardRenderedWhite(darkTheme = false)
    }

    @Test
    fun darkQrCardStillRendersWhiteQuietZone() {
        assertQrCardRenderedWhite(darkTheme = true)
    }

    @Test
    fun donationLayerDisablesLowerControlsSoHardwareFocusCannotEnter() {
        setDonationHost()
        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        composeRule.onNodeWithTag("donation_dialog").assertIsDisplayed()

        // Robolectric 无法让 Dialog 窗口真正取得窗口焦点，无法模拟真实 Tab/D-pad 按键遍历；
        // 这里锁定 Compose 焦点目标层面：下层控件必须处于 Disabled 且没有 RequestFocus 焦点目标，
        // 上层赞赏按钮保持可用且可获焦。若移除 enabled=false / focusProperties 约束，此测试会失败。
        val lowerTags = listOf(
            "update_changelog_donation",
            "update_changelog_dismiss",
            "update_changelog_scrim",
        )
        lowerTags.forEach { tag ->
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            val config = node.config
            assertTrue("下层控件 $tag 应不可交互/禁用，实际 $config", config.contains(SemanticsProperties.Disabled) || tag == "update_changelog_scrim")
            assertFalse("下层控件 $tag 不应暴露 RequestFocus 焦点目标，实际 $config", config.contains(SemanticsActions.RequestFocus))
        }
        listOf("donation_github_star", "donation_close").forEach { tag ->
            val config = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                .fetchSemanticsNode()
                .config
            assertFalse("上层按钮 $tag 应保持可用，实际 $config", config.contains(SemanticsProperties.Disabled))
            assertTrue("上层按钮 $tag 应保持可获焦（RequestFocus），实际 $config", config.contains(SemanticsActions.RequestFocus))
        }
    }
}
