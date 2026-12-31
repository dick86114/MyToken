package ai.routin.mytoken.widget

import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.domain.model.Credential
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.test.core.app.ApplicationProvider
import android.content.ComponentName
import androidx.activity.ComponentActivity
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Shadows
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 配置页「排序」区域（Compose + Robolectric）：
 * - 默认「自动（风险优先）」选中，说明文案正确；
 * - 切到「手动顺序」时若 overviewOrder 为空，用手动列表当前顺序初始化并显示上/下箭头（≥44dp 触控）；
 * - 首项上移禁用、末项下移禁用；中间项可上下移动；
 * - 保存写出的 WidgetConfig：overviewSortMode / overviewOrder 正确（手动顺序按调整后的顺序归一化）；
 * - 全部启用 / 手动选择两种展示范围下手动列表一致。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2000dp")
class WidgetConfigSortingScreenTest {

    /** 测试宿主 Activity：仅测试源码存在，Robolectric 中动态登记到 PackageManager 供 Compose rule 启动。 */
    class SortHostActivity : ComponentActivity()

    private val composeRule = createAndroidComposeRule<SortHostActivity>()

    private val registerHostRule = TestRule { base: Statement, _: Description ->
        object : Statement() {
            override fun evaluate() {
                val app = ApplicationProvider.getApplicationContext<android.app.Application>()
                Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(
                    ComponentName(app, SortHostActivity::class.java),
                )
                base.evaluate()
            }
        }
    }

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerHostRule).around(composeRule)

    private val credentials: List<Credential> = listOf(
        Credential(
            id = UUID.nameUUIDFromBytes("A".toByteArray()),
            providerId = ai.routin.mytoken.domain.model.ProviderId.Glm,
            credentialKind = ai.routin.mytoken.domain.model.CredentialKind.ApiKey,
            name = "凭证 A",
            isEnabled = true,
            sortOrder = 0,
        ),
        Credential(
            id = UUID.nameUUIDFromBytes("B".toByteArray()),
            providerId = ai.routin.mytoken.domain.model.ProviderId.DeepSeek,
            credentialKind = ai.routin.mytoken.domain.model.CredentialKind.ApiKey,
            name = "凭证 B",
            isEnabled = true,
            sortOrder = 1,
        ),
        Credential(
            id = UUID.nameUUIDFromBytes("C".toByteArray()),
            providerId = ai.routin.mytoken.domain.model.ProviderId.Volcengine,
            credentialKind = ai.routin.mytoken.domain.model.CredentialKind.ApiKey,
            name = "凭证 C",
            isEnabled = true,
            sortOrder = 2,
        ),
    )

    private var saved: WidgetConfig? = null

    private fun setContent(initial: WidgetConfig) {
        composeRule.setContent {
            MyTokenTheme(darkTheme = false, themeFamily = MyTokenThemeFamily.AMBER) {
                WidgetConfigurationScreen(
                    appWidgetId = 42,
                    kind = WidgetKind.Overview,
                    initialConfig = initial,
                    credentials = credentials,
                    snapshot = WidgetSnapshot.EMPTY,
                    themeFamily = MyTokenThemeFamily.AMBER,
                    systemDark = false,
                    initialTier = WidgetTier.Grid4,
                    onSave = { saved = it },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `auto mode selected by default and manual switch initialises order from current list`() {
        setContent(WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled))
        composeRule.onNodeWithText("自动（风险优先）").assertIsDisplayed()
        composeRule.onNodeWithText("手动顺序").performClick()
        composeRule.waitForIdle()
        // 手动列表三行都出现，并带上下箭头 contentDescription。
        composeRule.onNodeWithText("凭证 A").assertIsDisplayed()
        composeRule.onNodeWithText("凭证 B").assertIsDisplayed()
        composeRule.onNodeWithText("凭证 C").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("上移 凭证 A").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("下移 凭证 A").assertIsEnabled()
        composeRule.onNodeWithContentDescription("上移 凭证 C").assertIsEnabled()
        composeRule.onNodeWithContentDescription("下移 凭证 C").assertIsNotEnabled()
        // 首项上移 / 末项下移点击无效。
        composeRule.onNodeWithContentDescription("上移 凭证 A").performClick()
        composeRule.onNodeWithContentDescription("下移 凭证 C").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("保存").performClick()
        composeRule.waitForIdle()
        val config = requireNotNull(saved)
        assertEquals(WidgetOverviewSortMode.Manual, config.overviewSortMode)
        assertEquals(credentials.map { it.id }, config.overviewOrder)
    }

    @Test
    fun `moving middle item up reorders saved overview order`() {
        val a = credentials[0].id
        val b = credentials[1].id
        val c = credentials[2].id
        setContent(
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.AllEnabled,
                overviewSortMode = WidgetOverviewSortMode.Manual,
                overviewOrder = listOf(a, b, c),
            ),
        )
        // B 上移 → A B C 变 B A C。
        composeRule.onNodeWithContentDescription("上移 凭证 B").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("保存").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(b, a, c), requireNotNull(saved).overviewOrder)
        assertEquals(WidgetOverviewSortMode.Manual, saved!!.overviewSortMode)
    }

    @Test
    fun `moving first item down reorders saved overview order`() {
        val a = credentials[0].id
        val b = credentials[1].id
        val c = credentials[2].id
        setContent(
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.AllEnabled,
                overviewSortMode = WidgetOverviewSortMode.Manual,
                overviewOrder = listOf(a, b, c),
            ),
        )
        // A 下移 → B A C。
        composeRule.onNodeWithContentDescription("下移 凭证 A").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("保存").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(b, a, c), requireNotNull(saved).overviewOrder)
    }

    @Test
    fun `auto mode save keeps auto and user choice can switch back from manual`() {
        setContent(
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = credentials.map { it.id },
                overviewSortMode = WidgetOverviewSortMode.Manual,
                overviewOrder = listOf(credentials[2].id, credentials[0].id, credentials[1].id),
            ),
        )
        composeRule.onNodeWithText("自动（风险优先）").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("保存").performClick()
        composeRule.waitForIdle()
        val config = requireNotNull(saved)
        assertEquals(WidgetOverviewSortMode.Auto, config.overviewSortMode)
        // 自动模式下保留已保存的手动顺序（切回手动时继续可用）。
        assertEquals(listOf(credentials[2].id, credentials[0].id, credentials[1].id), config.overviewOrder)
    }

    @Test
    fun `manual selection mode sort list only exposes selected credentials`() {
        val a = credentials[0].id
        val c = credentials[2].id
        setContent(
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = listOf(a, c),
                overviewSortMode = WidgetOverviewSortMode.Manual,
                overviewOrder = listOf(c, a),
            ),
        )
        composeRule.waitForIdle()
        // 排序列表只出现已选 A、C（凭证 B 未选，不在排序列表里；选择区里仍可见但 contentDescription 箭头只针对已选）。
        composeRule.onNodeWithContentDescription("上移 凭证 C").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("下移 凭证 C").assertIsEnabled()
        composeRule.onNodeWithContentDescription("上移 凭证 A").assertIsEnabled()
        composeRule.onNodeWithContentDescription("下移 凭证 A").assertIsNotEnabled()
        composeRule.onAllNodesWithContentDescription("上移 凭证 B").fetchSemanticsNodes().let { nodes ->
            assertTrue("未选凭证不应出现在排序列表", nodes.isEmpty())
        }
        // 移动 A 上移 → A C。
        composeRule.onNodeWithContentDescription("上移 凭证 A").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("保存").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(a, c), requireNotNull(saved).overviewOrder)
    }

    @Test
    fun `manual sort rows expose 44dp touch targets`() {
        setContent(
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.AllEnabled,
                overviewSortMode = WidgetOverviewSortMode.Manual,
                overviewOrder = credentials.map { it.id },
            ),
        )
        composeRule.onNodeWithContentDescription("下移 凭证 A")
        val bounds = composeRule.onNodeWithContentDescription("下移 凭证 A").fetchSemanticsNode().boundsInRoot
        val density = ApplicationProvider.getApplicationContext<android.content.Context>().resources.displayMetrics.density
        assertTrue("上/下箭头触控高度 ≥ 44dp", bounds.height / density >= 43.5f)
        assertTrue("上/下箭头触控宽度 ≥ 44dp", bounds.width / density >= 43.5f)
    }
}
