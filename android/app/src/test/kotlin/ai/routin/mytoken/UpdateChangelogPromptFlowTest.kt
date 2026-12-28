package ai.routin.mytoken

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    qualifiers = "w400dp-h1100dp",
    application = UpgradeChangelogFlowTestApplication::class,
)
class UpdateChangelogPromptFlowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val testApplication: UpgradeChangelogFlowTestApplication
        get() = ApplicationProvider.getApplicationContext<Context>() as UpgradeChangelogFlowTestApplication

    private val repository get() = testApplication.testRepository
    private val updateChangelogStore get() = testApplication.testUpdateChangelogStore
    private val usageAnalyticsStore get() = testApplication.testUsageAnalyticsStore
    private val fakeRepository get() = testApplication.fakeUpdateChangelogRepository

    private fun awaitTag(tag: String) {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitTagGone(tag: String) {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun assertTagAbsent(tag: String) {
        assertEquals(0, composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().size)
    }

    private fun recreateActivity() {
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()
    }

    private fun prefs(): ai.routin.mytoken.data.preferences.AppPreferences =
        runBlocking { repository.preferences.first() }

    @Test
    fun upgradeShowsChangelogThenDonationLayerAndReleasesSerializedAnalyticsPromptAfterDismiss() {
        awaitTag("update_changelog_dialog")
        assertEquals(1, updateChangelogStore.claimCalls.get())
        assertEquals(1, fakeRepository.loadCalls.get())
        assertEquals(0, usageAnalyticsStore.claimCalls.get())

        composeRule.onNodeWithTag("update_changelog_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("已更新到 v6.6.4").assertIsDisplayed()
        composeRule.onNodeWithText("自 v6.6.3 以来的更新").assertIsDisplayed()
        composeRule.onNodeWithText("更新日志").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_version").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_date").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(
            "新增，每次更新后首次启动自动展示当前版本更新日志"
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_donation").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dismiss").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("赞赏支持").assertIsDisplayed()

        // 更新日志展示前已原子落盘基线；匿名统计引导尚未领取，且不与更新日志叠加。
        composeRule.waitUntil(5_000) {
            runBlocking {
                val prefs = repository.preferences.first()
                prefs.lastLaunchedVersionCode == 6604L && prefs.lastLaunchedVersionName == "6.6.4"
            }
        }
        assertFalse(prefs().usageAnalyticsPromptShown)
        assertTagAbsent("usage_analytics_prompt")

        // 点击赞赏圆钮打开赞赏层；下层更新日志隐藏无障碍。
        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        awaitTag("donation_dialog")
        composeRule.onNodeWithText(
            "MyToken完全免费，在本地运行，没有广告。如果它帮到了你，欢迎扫码赞赏支持它的开发。"
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            "在 GitHub 点一颗星能让更多人发现MyToken，也会切实帮助它继续发展。"
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("donation_github_star").assertIsDisplayed()
        composeRule.onNodeWithText("在 GitHub 为 MyToken 点星").assertIsDisplayed()
        composeRule.onNodeWithTag("donation_qr_card").assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dialog").assertDoesNotExist()
        assertTagAbsent("usage_analytics_prompt")

        composeRule.onNodeWithTag("donation_close").performClick()
        awaitTagGone("donation_dialog")
        composeRule.onNodeWithTag("update_changelog_dialog").assertIsDisplayed()
        assertEquals(0, usageAnalyticsStore.claimCalls.get())

        // 点外部先关闭赞赏层，更新日志仍在。
        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        awaitTag("donation_dialog")
        composeRule.onNodeWithTag("donation_scrim").performTouchInput { click(Offset(2f, 2f)) }
        awaitTagGone("donation_dialog")
        composeRule.onNodeWithTag("update_changelog_dialog").assertIsDisplayed()
        assertTagAbsent("usage_analytics_prompt")

        // 「知道了」关闭更新日志后才放行匿名统计引导。
        composeRule.onNodeWithTag("update_changelog_dismiss").performClick()
        awaitTagGone("update_changelog_dialog")
        awaitTag("usage_analytics_prompt")
        assertEquals(1, updateChangelogStore.claimCalls.get())
        assertEquals(1, fakeRepository.loadCalls.get())
        assertEquals(1, usageAnalyticsStore.claimCalls.get())

        composeRule.waitUntil(5_000) {
            runBlocking { repository.preferences.first().usageAnalyticsPromptShown }
        }
        val finalPrefs = prefs()
        assertEquals(6604L, finalPrefs.lastLaunchedVersionCode)
        assertEquals("6.6.4", finalPrefs.lastLaunchedVersionName)
        assertFalse(finalPrefs.usageAnalyticsPromptDeclined)
    }

    @Test
    fun recreationKeepsChangelogAndDonationLayerWithoutReclaimingOrReplaying() {
        awaitTag("update_changelog_dialog")
        assertEquals(1, updateChangelogStore.claimCalls.get())
        assertEquals(1, fakeRepository.loadCalls.get())

        recreateActivity()
        awaitTag("update_changelog_dialog")
        composeRule.onNodeWithText("已更新到 v6.6.4").assertIsDisplayed()
        composeRule.onNodeWithText("自 v6.6.3 以来的更新").assertIsDisplayed()
        assertEquals(1, updateChangelogStore.claimCalls.get())
        assertEquals(1, fakeRepository.loadCalls.get())
        assertEquals(0, usageAnalyticsStore.claimCalls.get())
        assertTagAbsent("usage_analytics_prompt")

        // 赞赏层也跨配置变化保留，下层依然隐藏无障碍。
        composeRule.onNodeWithTag("update_changelog_donation").performClick()
        awaitTag("donation_dialog")
        recreateActivity()
        awaitTag("donation_dialog")
        composeRule.onNodeWithText(
            "MyToken完全免费，在本地运行，没有广告。如果它帮到了你，欢迎扫码赞赏支持它的开发。"
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("update_changelog_dialog").assertDoesNotExist()
        assertEquals(1, updateChangelogStore.claimCalls.get())
        assertEquals(0, usageAnalyticsStore.claimCalls.get())

        composeRule.onNodeWithTag("donation_close").performClick()
        awaitTagGone("donation_dialog")
        composeRule.onNodeWithTag("update_changelog_dismiss").performClick()
        awaitTagGone("update_changelog_dialog")
        awaitTag("usage_analytics_prompt")
        assertEquals(1, usageAnalyticsStore.claimCalls.get())

        // 关闭后重建不再重弹更新日志，统计引导状态由自身 ViewModel 保留。
        recreateActivity()
        composeRule.waitForIdle()
        assertTagAbsent("update_changelog_dialog")
        composeRule.onNodeWithTag("usage_analytics_prompt").assertIsDisplayed()
        assertEquals(1, updateChangelogStore.claimCalls.get())
        assertEquals(1, usageAnalyticsStore.claimCalls.get())
    }
}
