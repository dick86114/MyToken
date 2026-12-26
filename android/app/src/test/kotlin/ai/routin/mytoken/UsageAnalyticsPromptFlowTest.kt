package ai.routin.mytoken

import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import ai.routin.mytoken.feature.settings.AppPreferencesUsageAnalyticsPromptStore
import ai.routin.mytoken.feature.settings.UsageAnalyticsPromptState
import ai.routin.mytoken.feature.settings.UsageAnalyticsPromptStore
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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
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

class CountingUsageAnalyticsPromptStore(
    private val delegate: UsageAnalyticsPromptStore,
) : UsageAnalyticsPromptStore {
    val claimCalls = AtomicInteger(0)
    val acceptCalls = AtomicInteger(0)
    val declineCalls = AtomicInteger(0)

    override val state: Flow<UsageAnalyticsPromptState>
        get() = delegate.state

    override suspend fun claimPrompt(): Boolean {
        claimCalls.incrementAndGet()
        return delegate.claimPrompt()
    }

    override suspend fun markPromptAccepted() {
        acceptCalls.incrementAndGet()
        delegate.markPromptAccepted()
    }

    override suspend fun markPromptDeclined() {
        declineCalls.incrementAndGet()
        delegate.markPromptDeclined()
    }
}

/**
 * 测试用 Application：把 AppGraph 的偏好仓库与引导弹窗 store 替换成本测试独享的
 * DataStore 文件，并包装计数以断言配置重建不重复 claim/accept/decline。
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

    val testPromptStore: CountingUsageAnalyticsPromptStore by lazy {
        CountingUsageAnalyticsPromptStore(
            AppPreferencesUsageAnalyticsPromptStore(testRepository)
        )
    }

    override fun createGraph(): AppGraph = AppGraph(this, testRepository, testPromptStore)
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
        get() = testApplication.testRepository

    private val promptStore: CountingUsageAnalyticsPromptStore
        get() = testApplication.testPromptStore

    private val testApplication: PromptFlowTestApplication
        get() = ApplicationProvider.getApplicationContext<Context>() as PromptFlowTestApplication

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

    private fun awaitGuideShown() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("settings_update_settings_dialog", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("usage_analytics_guide_hint", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun recreateActivity() {
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()
    }

    @Test
    fun acceptOpensSettingsUpdateDialogWithGuideAndNeverEnablesAnalytics() {
        awaitPrompt()
        assertEquals(1, promptStore.claimCalls.get())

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
        awaitGuideShown()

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
        assertEquals(1, promptStore.acceptCalls.get())
        assertEquals(1, promptStore.claimCalls.get())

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

        // 重建 Activity 后也不会再弹，且不会重复写决定。
        recreateActivity()
        composeRule.onNodeWithTag("home_open_settings").assertIsDisplayed()
        composeRule.onAllNodesWithTag("usage_analytics_prompt").assertCountEquals(0)
        assertEquals(1, promptStore.acceptCalls.get())
        assertEquals(1, promptStore.claimCalls.get())
        assertEquals(0, promptStore.declineCalls.get())
    }

    @Test
    fun promptRemainsVisibleAcrossRecreationWithoutReclaiming() {
        awaitPrompt()
        assertEquals(1, promptStore.claimCalls.get())

        recreateActivity()
        awaitPrompt()
        composeRule.onNodeWithText("愿意帮助改进 MyToken 吗？").assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_prompt_accept").assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_prompt_decline").assertIsDisplayed()

        // 重建只恢复展示，不重新 claim，也不会提前写 declined。
        assertEquals(1, promptStore.claimCalls.get())
        assertEquals(0, promptStore.acceptCalls.get())
        assertEquals(0, promptStore.declineCalls.get())
        runBlocking {
            val prefs = repository.preferences.first()
            assertTrue(prefs.usageAnalyticsPromptShown)
            assertFalse(prefs.usageAnalyticsPromptDeclined)
            assertFalse(prefs.usageAnalyticsEnabled)
        }

        // 恢复后的弹窗仍可正常同意并进入指引。
        composeRule.onNodeWithTag("usage_analytics_prompt_accept").performClick()
        awaitPromptHidden()
        awaitGuideShown()
        assertEquals(1, promptStore.acceptCalls.get())
        assertEquals(1, promptStore.claimCalls.get())
        composeRule.onNodeWithText("请在这里打开「匿名使用统计」开关", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription("匿名使用统计").assertIsOff()
    }

    @Test
    fun acceptedGuideSurvivesRecreationWithoutReacceptingAndDoesNotReplayAfterFinish() {
        awaitPrompt()
        composeRule.onNodeWithTag("usage_analytics_prompt_accept").performClick()
        awaitPromptHidden()
        awaitGuideShown()

        composeRule.onNodeWithTag("edge_drawer_end").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithContentDescription("匿名使用统计").assertIsOff()
        assertEquals(1, promptStore.acceptCalls.get())
        assertEquals(1, promptStore.claimCalls.get())

        // 指引展示中重建：仍是首页 + 设置抽屉 + 更新设置弹窗 + 指引高亮，不重复 accepted/claim。
        recreateActivity()
        awaitGuideShown()
        composeRule.onNodeWithTag("edge_drawer_end").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("请在这里打开「匿名使用统计」开关", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithContentDescription("匿名使用统计").assertIsOff()
        composeRule.onNodeWithTag("usage_analytics_prompt").assertDoesNotExist()
        assertEquals(1, promptStore.acceptCalls.get())
        assertEquals(1, promptStore.claimCalls.get())
        assertEquals(0, promptStore.declineCalls.get())
        runBlocking {
            val prefs = repository.preferences.first()
            assertFalse(prefs.usageAnalyticsEnabled)
            assertTrue(prefs.usageAnalyticsPromptShown)
            assertFalse(prefs.usageAnalyticsPromptDeclined)
        }

        // 用户关闭更新设置弹窗即结束引导；之后重建不再重放指引或弹窗。
        composeRule.onNodeWithText("取消").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("settings_update_settings_dialog", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("usage_analytics_guide_hint", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("usage_analytics_guide_highlight", useUnmergedTree = true)
            .assertDoesNotExist()

        recreateActivity()
        composeRule.onNodeWithTag("home_open_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("edge_drawer_end").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("usage_analytics_prompt").assertDoesNotExist()
        assertEquals(1, promptStore.acceptCalls.get())
        assertEquals(1, promptStore.claimCalls.get())
    }

    @Test
    fun declineDoesNotOpenSettingsAndRecreationNeverPromptsAgain() {
        awaitPrompt()
        assertEquals(1, promptStore.claimCalls.get())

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
        assertEquals(1, promptStore.declineCalls.get())
        assertEquals(1, promptStore.claimCalls.get())

        // 模拟 Activity 重建：同一 ViewModel 保留拒绝结果，不再弹窗也不重复 claim/decline。
        recreateActivity()
        composeRule.onNodeWithTag("home_open_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_prompt").assertDoesNotExist()
        composeRule.onAllNodesWithTag("usage_analytics_prompt").assertCountEquals(0)
        assertEquals(1, promptStore.claimCalls.get())
        assertEquals(1, promptStore.declineCalls.get())
        assertEquals(0, promptStore.acceptCalls.get())
    }
}
