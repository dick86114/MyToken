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

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    qualifiers = "w400dp-h1100dp",
    application = WarmDebugChangelogFlowTestApplication::class,
)
class UpdateChangelogPromptFlowWarmDebugTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val testApplication: WarmDebugChangelogFlowTestApplication
        get() = ApplicationProvider.getApplicationContext<Context>() as WarmDebugChangelogFlowTestApplication

    private val updateChangelogStore get() = testApplication.testUpdateChangelogStore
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

    private fun sendWarmDebugIntent(force: Boolean, suppress: Boolean) {
        val intent = android.content.Intent(composeRule.activity, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_DEBUG_FORCE_CHANGELOG, force)
            putExtra(MainActivity.EXTRA_DEBUG_SUPPRESS_CHANGELOG, suppress)
        }
        // Robolectric 的 ActivityScenario 在直接触发 Activity.onNewIntent/setIntent 后 teardown
        // 会卡住，这里调用 onNewIntent 共用的 applyIntent 来验证 warm 状态下的开关生效链路。
        composeRule.activity.applyIntent(intent)
        composeRule.waitForIdle()
    }

    @Test
    fun warmOnNewIntentDebugFlagsTakeEffectWithoutColdRestart() {
        composeRule.waitUntil(5_000) { updateChangelogStore.claimCalls.get() >= 1 }
        assertTagAbsent("update_changelog_dialog")
        assertTagAbsent("usage_analytics_prompt")
        assertEquals(1, updateChangelogStore.claimCalls.get())
        assertEquals(0, fakeRepository.loadCalls.get())

        val debuggable =
            (composeRule.activity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (debuggable) {
            // 运行中通过 onNewIntent 传 debugForceChangelog：立即展示当前版本内置日志，不写基线。
            sendWarmDebugIntent(force = true, suppress = false)
            awaitTag("update_changelog_dialog")
            composeRule.onNodeWithText("已更新到 v6.6.4").assertIsDisplayed()
            composeRule.onNodeWithText("更新日志").assertIsDisplayed()
            assertEquals(1, fakeRepository.loadCalls.get())
            assertEquals(1, updateChangelogStore.claimCalls.get())

            // 再传 debugSuppressChangelog：弹窗立即隐藏，仍然不写基线。
            sendWarmDebugIntent(force = false, suppress = true)
            awaitTagGone("update_changelog_dialog")
            assertEquals(1, fakeRepository.loadCalls.get())
            assertEquals(1, updateChangelogStore.claimCalls.get())
        } else {
            // release 构建不可 debuggable：同样必须忽略 warm 调试 extras，不加载日志、不弹窗。
            sendWarmDebugIntent(force = true, suppress = false)
            assertTagAbsent("update_changelog_dialog")
            assertEquals(0, fakeRepository.loadCalls.get())
            assertEquals(1, updateChangelogStore.claimCalls.get())
            sendWarmDebugIntent(force = false, suppress = true)
            assertTagAbsent("update_changelog_dialog")
            assertEquals(0, fakeRepository.loadCalls.get())
        }
    }
}
