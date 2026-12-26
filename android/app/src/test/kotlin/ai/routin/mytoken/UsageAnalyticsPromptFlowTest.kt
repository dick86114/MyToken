package ai.routin.mytoken

import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 测试用 Application：把 AppGraph 的偏好仓库替换成本测试独享的 DataStore 文件，
 * 避免 Robolectric 同沙箱复用顶层 preferencesDataStore 单例造成测试间状态串扰。
 */
class PromptFlowTestApplication : MyTokenApplication() {
    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    val testRepository: AppPreferencesRepository by lazy {
        val file = File(cacheDir, "prompt-flow-${System.nanoTime()}.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = storeScope,
            produceFile = { file },
        )
        AppPreferencesRepository(this, dataStore)
    }

    override fun createGraph(): AppGraph = AppGraph(this, testRepository)
}

/** 匿名使用统计引导弹窗：真实 MainActivity + 独立 DataStore 的端到端流程。 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    qualifiers = "w400dp-h1100dp",
    application = PromptFlowTestApplication::class,
)
class UsageAnalyticsPromptFlowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val repository: AppPreferencesRepository
        get() = (ApplicationProvider.getApplicationContext<Context>() as PromptFlowTestApplication)
            .testRepository

    private fun awaitPrompt() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("usage_analytics_prompt").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitPromptHidden() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("usage_analytics_prompt").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun acceptOpensSettingsUpdateDialogWithGuideAndNeverEnablesAnalytics() {
        awaitPrompt()

        composeRule.onNodeWithText("愿意帮助改进 MyToken 吗？").assertIsDisplayed()
        composeRule.onNodeWithText(
            "MyToken 匿名使用统计默认关闭；开启后仅发送随机设备 ID、平台、应用版本、版本号、架构、系统版本与语言，用于统计版本分布与更新节奏；不包含账号、密钥、Token、用量、余额或任何个人数据。"
        ).assertIsDisplayed()
        composeRule.onNodeWithText("愿意，去开启").assertIsDisplayed()
        composeRule.onNodeWithText("暂不开启").assertIsDisplayed()

        // 弹窗展示即落盘 promptShown，开关保持关闭。
        composeRule.waitUntil(5_000) {
            runBlocking { repository.preferences.first().usageAnalyticsPromptShown }
        }
        runBlocking {
            val prefs = repository.preferences.first()
            assertFalse(prefs.usageAnalyticsEnabled)
            assertFalse(prefs.usageAnalyticsPromptDeclined)
        }

        composeRule.onNodeWithTag("usage_analytics_prompt_accept").performClick()
        awaitPromptHidden()

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("settings_update_settings_dialog", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("usage_analytics_guide_hint", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("edge_drawer_end").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_setting", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("请在这里打开「匿名使用统计」开关", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithContentDescription("匿名使用统计").assertIsOff()

        composeRule.waitUntil(5_000) {
            runBlocking {
                val prefs = repository.preferences.first()
                prefs.usageAnalyticsPromptShown && !prefs.usageAnalyticsPromptDeclined
            }
        }
        runBlocking {
            val prefs = repository.preferences.first()
            assertTrue(prefs.usageAnalyticsPromptShown)
            assertFalse(prefs.usageAnalyticsPromptDeclined)
            // 同意不会自动打开开关。
            assertFalse(prefs.usageAnalyticsEnabled)
        }

        // 关闭弹窗后不残留高亮/指引，且不改变开关。
        composeRule.onNodeWithText("取消").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("settings_update_settings_dialog", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("usage_analytics_guide_hint", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertDoesNotExist()
        runBlocking { assertFalse(repository.preferences.first().usageAnalyticsEnabled) }

        // 重建 Activity 后也不会再弹。
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_open_settings").assertIsDisplayed()
        composeRule.onAllNodesWithTag("usage_analytics_prompt").assertCountEquals(0)
    }

    @Test
    fun declineDoesNotOpenSettingsAndRecreationNeverPromptsAgain() {
        awaitPrompt()

        composeRule.onNodeWithTag("usage_analytics_prompt_decline").performClick()
        awaitPromptHidden()

        composeRule.waitUntil(5_000) {
            runBlocking {
                val prefs = repository.preferences.first()
                prefs.usageAnalyticsPromptShown && prefs.usageAnalyticsPromptDeclined
            }
        }
        runBlocking { assertFalse(repository.preferences.first().usageAnalyticsEnabled) }
        composeRule.onNodeWithTag("edge_drawer_end").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertDoesNotExist()

        // 模拟 Activity 重建：新组合读取同一份持久化状态，不再弹窗。
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_open_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_prompt").assertDoesNotExist()
        composeRule.onAllNodesWithTag("usage_analytics_prompt").assertCountEquals(0)
    }
}
