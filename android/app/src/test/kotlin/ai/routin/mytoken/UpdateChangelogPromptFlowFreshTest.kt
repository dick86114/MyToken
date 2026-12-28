package ai.routin.mytoken

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    qualifiers = "w400dp-h1100dp",
    application = FreshChangelogFlowTestApplication::class,
)
class UpdateChangelogPromptFlowFreshTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val testApplication: FreshChangelogFlowTestApplication
        get() = ApplicationProvider.getApplicationContext<Context>() as FreshChangelogFlowTestApplication

    private val repository get() = testApplication.testRepository
    private val updateChangelogStore get() = testApplication.testUpdateChangelogStore
    private val usageAnalyticsStore get() = testApplication.testUsageAnalyticsStore
    private val fakeRepository get() = testApplication.fakeUpdateChangelogRepository

    @Test
    fun freshInstallDoesNotShowChangelogWritesBaselineAndKeepsAnalyticsPromptBehavior() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("usage_analytics_prompt").fetchSemanticsNodes().isNotEmpty()
        }

        // 全新安装不弹更新日志，不读取日志内容，只静默记基线。
        assertEquals(0, composeRule.onAllNodesWithTag("update_changelog_dialog").fetchSemanticsNodes().size)
        assertEquals(1, updateChangelogStore.claimCalls.get())
        assertEquals(0, fakeRepository.loadCalls.get())
        assertEquals(1, usageAnalyticsStore.claimCalls.get())

        composeRule.onNodeWithTag("usage_analytics_prompt").assertIsDisplayed()
        composeRule.onNodeWithText("愿意帮助改进 MyToken 吗？").assertIsDisplayed()

        composeRule.waitUntil(5_000) {
            runBlocking {
                val prefs = repository.preferences.first()
                prefs.lastLaunchedVersionCode == 6604L &&
                    prefs.lastLaunchedVersionName == "6.6.4" &&
                    prefs.usageAnalyticsPromptShown
            }
        }
        val prefs = runBlocking { repository.preferences.first() }
        assertEquals(6604L, prefs.lastLaunchedVersionCode)
        assertEquals("6.6.4", prefs.lastLaunchedVersionName)
        assertTrue(prefs.usageAnalyticsPromptShown)
        assertFalse(prefs.usageAnalyticsPromptDeclined)
        assertFalse(prefs.usageAnalyticsEnabled)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    qualifiers = "w400dp-h1100dp",
    application = SameVersionChangelogFlowTestApplication::class,
)
class UpdateChangelogPromptFlowSameVersionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val testApplication: SameVersionChangelogFlowTestApplication
        get() = ApplicationProvider.getApplicationContext<Context>() as SameVersionChangelogFlowTestApplication

    private val repository get() = testApplication.testRepository
    private val updateChangelogStore get() = testApplication.testUpdateChangelogStore
    private val usageAnalyticsStore get() = testApplication.testUsageAnalyticsStore
    private val fakeRepository get() = testApplication.fakeUpdateChangelogRepository

    @Test
    fun sameVersionRestartDoesNotReplayChangelogAndStillShowsAnalyticsPrompt() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("usage_analytics_prompt").fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals(0, composeRule.onAllNodesWithTag("update_changelog_dialog").fetchSemanticsNodes().size)
        assertEquals(1, updateChangelogStore.claimCalls.get())
        assertEquals(0, fakeRepository.loadCalls.get())
        assertEquals(1, usageAnalyticsStore.claimCalls.get())

        composeRule.waitUntil(5_000) {
            runBlocking { repository.preferences.first().usageAnalyticsPromptShown }
        }
        val prefs = runBlocking { repository.preferences.first() }
        assertEquals(6604L, prefs.lastLaunchedVersionCode)
        assertEquals("6.6.4", prefs.lastLaunchedVersionName)
        assertFalse(prefs.usageAnalyticsPromptDeclined)
    }
}
