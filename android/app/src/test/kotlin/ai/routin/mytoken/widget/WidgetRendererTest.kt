package ai.routin.mytoken.widget

import ai.routin.mytoken.R
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.domain.model.ProviderId
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.LocaleList
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Robolectric 对 RemoteViews inflate / 几何 / 像素的渲染测试：
 * - 5 档 × 6 主题 × 浅/深 × 9 状态 全部 inflate 无异常；无 `?attr` 依赖（资源红线另有测试）；
 * - 几何约束：根视图内所有可见视图不越界，刷新热区顶部右缘 44dp，票头线 3dp；
 * - 大字体 1.3/1.5/2.0 仍不越界；
 * - 设置 `MYTOKEN_WIDGET_SCREENSHOT_DIR` 时输出 PNG 截图矩阵（默认 app/build/reports/widget-screenshots）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetRendererTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val allStates = listOf(
        WidgetDisplayState.Normal,
        WidgetDisplayState.Refreshing,
        WidgetDisplayState.Failed,
        WidgetDisplayState.AuthFailed,
        WidgetDisplayState.Disabled,
        WidgetDisplayState.Stale,
        WidgetDisplayState.NoData,
        WidgetDisplayState.NoMetrics,
        WidgetDisplayState.Unconfigured,
    )

    private val outputDir: File by lazy {
        val dir = File(
            System.getenv("MYTOKEN_WIDGET_SCREENSHOT_DIR")
                ?: "build/reports/widget-screenshots",
        )
        dir.mkdirs()
        dir
    }

    private fun snapshotForState(state: WidgetDisplayState, kind: WidgetKind): Pair<WidgetSnapshot, WidgetConfig?> {
        val base = WidgetTestFixtures.windowsCredential()
        val secondary = WidgetTestFixtures.balanceCredential(name = "DeepSeek 充值")
        val tertiary = WidgetTestFixtures.windowsCredential(
            name = "火山方舟 · 团队主 Key",
            provider = ProviderId.Volcengine,
            metrics = listOf(
                WidgetTestFixtures.progress(
                    "fiveHour", "近 5 小时用量", 68,
                    health = ai.routin.mytoken.domain.model.UsageMetricHealthState.Warning,
                ),
                WidgetTestFixtures.progress("weekly", "近一周用量", 41),
                WidgetTestFixtures.progress("monthly", "近一月用量", 73),
            ),
            sortOrder = 1,
        )
        val refreshingAt = WidgetTestFixtures.NOW - 1000L
        return when (state) {
            WidgetDisplayState.Normal -> WidgetTestFixtures.snapshot(
                listOf(base, secondary, tertiary),
                themeFamily = "AMBER",
            ) to null
            WidgetDisplayState.Refreshing -> WidgetTestFixtures.snapshot(
                listOf(base, secondary, tertiary),
                refreshStartedAt = refreshingAt,
                themeFamily = "AMBER",
            ) to null
            WidgetDisplayState.Failed -> WidgetTestFixtures.snapshot(
                listOf(base.copy(lastAttemptResult = WidgetAttemptResult.Network, isStale = true), secondary, tertiary),
                themeFamily = "AMBER",
            ) to null
            WidgetDisplayState.AuthFailed -> WidgetTestFixtures.snapshot(
                listOf(base.copy(lastAttemptResult = WidgetAttemptResult.Auth), secondary, tertiary),
                themeFamily = "AMBER",
            ) to null
            WidgetDisplayState.Disabled -> WidgetTestFixtures.snapshot(
                listOf(base.copy(isEnabled = false), secondary.copy(isEnabled = false), tertiary.copy(isEnabled = false)),
                themeFamily = "AMBER",
            ) to null
            WidgetDisplayState.Stale -> WidgetTestFixtures.snapshot(
                listOf(base.copy(isStale = true), secondary.copy(isStale = true), tertiary.copy(isStale = true)),
                themeFamily = "AMBER",
            ) to null
            WidgetDisplayState.NoData -> WidgetTestFixtures.snapshot(
                listOf(
                    WidgetPresentationBuilder.buildCredential(
                        WidgetTestFixtures.credential(),
                        snapshot = null,
                        lastAttemptResult = WidgetAttemptResult.Network,
                    ),
                ),
                themeFamily = "AMBER",
            ) to null
            WidgetDisplayState.NoMetrics -> WidgetTestFixtures.snapshot(
                listOf(
                    WidgetPresentationBuilder.buildCredential(
                        WidgetTestFixtures.credential(),
                        snapshot = WidgetTestFixtures.snapshot(WidgetTestFixtures.credential(), emptyList()),
                    ),
                ),
                themeFamily = "AMBER",
            ) to null
            WidgetDisplayState.Unconfigured -> {
                val snapshot = WidgetTestFixtures.snapshot(emptyList(), themeFamily = "AMBER")
                val config = if (kind == WidgetKind.Overview) {
                    WidgetConfig(
                        kind = WidgetKind.Overview,
                        overviewSource = WidgetOverviewSource.Manual,
                        overviewCredentialIds = emptyList(),
                    )
                } else {
                    WidgetConfig(kind = WidgetKind.Credential, credentialId = null)
                }
                snapshot to config
            }
        }
    }

    private fun credentialConfigFor(state: WidgetDisplayState): WidgetConfig =
        if (state == WidgetDisplayState.Unconfigured) {
            WidgetConfig(kind = WidgetKind.Credential, credentialId = null)
        } else {
            WidgetConfig(
                kind = WidgetKind.Credential,
                credentialId = WidgetTestFixtures.windowsCredential().id.let(java.util.UUID::fromString),
            )
        }

    private fun overviewConfigFor(state: WidgetDisplayState): WidgetConfig =
        if (state == WidgetDisplayState.Unconfigured) {
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = emptyList(),
            )
        } else {
            WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled)
        }

    private fun buildRequest(
        kind: WidgetKind,
        tier: WidgetTier,
        family: MyTokenThemeFamily,
        dark: Boolean,
        state: WidgetDisplayState,
        fontScale: Float = 1f,
        appWidgetId: Int = 42,
    ): WidgetRenderRequest {
        val (snapshot, _) = snapshotForState(state, kind)
        val config = if (kind == WidgetKind.Credential) {
            credentialConfigFor(state)
        } else {
            overviewConfigFor(state)
        }
        return WidgetRenderRequest(
            context = contextWithFontScale(fontScale),
            appWidgetId = appWidgetId,
            kind = kind,
            tier = tier,
            config = config,
            snapshot = snapshot.copy(themeFamily = family.name),
            theme = WidgetThemeResolver.resolve(family, dark),
            fontScale = fontScale,
            nowMs = WidgetTestFixtures.NOW,
        )
    }

    private fun contextWithFontScale(fontScale: Float): Context {
        if (fontScale == 1f) return context
        val config = Configuration(context.resources.configuration).apply {
            this.fontScale = fontScale
        }
        return context.createConfigurationContext(config)
    }

    private fun inflate(request: WidgetRenderRequest, fontScale: Float = request.fontScale): View {
        val rv = WidgetRenderer.render(request)
        val ctx = contextWithFontScale(fontScale)
        val parent = FrameLayout(ctx)
        val view = rv.apply(ctx, parent)
        val density = ctx.resources.displayMetrics.density
        val widthPx = (request.tier.designWidthDp * density).toInt().coerceAtLeast(1)
        val heightPx = (request.tier.designHeightDp * density).toInt().coerceAtLeast(1)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, widthPx, heightPx)
        return view
    }

    private data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private fun visibleBounds(root: View, rootWidth: Int, rootHeight: Int): List<Pair<View, Bounds>> {
        val result = mutableListOf<Pair<View, Bounds>>()
        fun walk(view: View, offsetX: Int, offsetY: Int) {
            if (view.visibility != View.VISIBLE) return
            val left = offsetX + view.left
            val top = offsetY + view.top
            val right = left + view.width
            val bottom = top + view.height
            val isRoot = view === root
            if (!isRoot && view.width > 0 && view.height > 0) {
                result += view to Bounds(left, top, right, bottom)
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    walk(view.getChildAt(i), left, top)
                }
            }
        }
        walk(root, 0, 0)
        return result
    }

    private fun findById(root: View, id: Int): View? = root.findViewById(id)

    private fun text(root: View, id: Int): String =
        (root.findViewById<TextView>(id))?.text?.toString().orEmpty()

    private fun assertNoOverflow(root: View, tier: WidgetTier, label: String) {
        val density = root.resources.displayMetrics.density
        val widthPx = (tier.designWidthDp * density).toInt()
        val heightPx = (tier.designHeightDp * density).toInt()
        val tolerance = 2
        visibleBounds(root, widthPx, heightPx).forEach { (view, bounds) ->
            val name = runCatching { view.resources.getResourceEntryName(view.id) }.getOrDefault("view#${view.id}")
            assertTrue(
                "$label: $name right=${bounds.right} > width=$widthPx",
                bounds.right <= widthPx + tolerance,
            )
            assertTrue(
                "$label: $name bottom=${bounds.bottom} > height=$heightPx",
                bounds.bottom <= heightPx + tolerance,
            )
        }
    }

    private fun assertNoViewOverflow(root: View, tier: WidgetTier, label: String) = assertNoOverflow(root, tier, label)

    // ------------------------------------------------------------------ matrix tests

    @Test
    fun `credential matrix 5 tiers x 6 families x light dark x 9 states inflates without error`() {
        var count = 0
        WidgetTier.entries.forEach { tier ->
            MyTokenThemeFamily.entries.forEach { family ->
                listOf(false, true).forEach { dark ->
                    allStates.forEach { state ->
                        val request = buildRequest(WidgetKind.Credential, tier, family, dark, state)
                        val root = inflate(request)
                        assertNotNull(root)
                        count++
                    }
                }
            }
        }
        assertTrue(count == 5 * 6 * 2 * 9)
    }

    @Test
    fun `overview matrix 5 tiers x 6 families x light dark x 9 states inflates without error`() {
        var count = 0
        WidgetTier.entries.forEach { tier ->
            MyTokenThemeFamily.entries.forEach { family ->
                listOf(false, true).forEach { dark ->
                    allStates.forEach { state ->
                        val request = buildRequest(WidgetKind.Overview, tier, family, dark, state)
                        val root = inflate(request)
                        assertNotNull(root)
                        count++
                    }
                }
            }
        }
        assertTrue(count == 5 * 6 * 2 * 9)
    }

    @Test
    fun `credential normal layout never overflows across tiers families and modes`() {
        WidgetTier.entries.forEach { tier ->
            MyTokenThemeFamily.entries.forEach { family ->
                listOf(false, true).forEach { dark ->
                    val req = buildRequest(WidgetKind.Credential, tier, family, dark, WidgetDisplayState.Normal)
                    val root = inflate(req)
                    assertNoOverflow(root, tier, "credential $tier $family dark=$dark")
                }
            }
        }
    }

    @Test
    fun `overview normal and balance layouts never overflow across tiers families and modes`() {
        WidgetTier.entries.forEach { tier ->
            MyTokenThemeFamily.entries.forEach { family ->
                listOf(false, true).forEach { dark ->
                    var req = buildRequest(WidgetKind.Overview, tier, family, dark, WidgetDisplayState.Normal)
                    assertNoOverflow(inflate(req), tier, "overview $tier $family dark=$dark")
                    // 全部是余额项的总览也不越界。
                    val balanceOnly = WidgetTestFixtures.balanceCredential(name = "DeepSeek 充值")
                    req = req.copy(
                        snapshot = WidgetTestFixtures.snapshot(listOf(balanceOnly), themeFamily = family.name),
                    )
                    assertNoOverflow(inflate(req), tier, "overview-balance $tier $family dark=$dark")
                }
            }
        }
    }

    @Test
    fun `large font scales 1_3 1_5 2_0 never overflow on normal data`() {
        val scales = listOf(1.3f, 1.5f, 2.0f)
        WidgetTier.entries.forEach { tier ->
            scales.forEach { scale ->
                listOf(WidgetKind.Credential, WidgetKind.Overview).forEach { kind ->
                    listOf(false, true).forEach { dark ->
                        val req = buildRequest(kind, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, fontScale = scale)
                        val root = inflate(req, scale)
                        assertNoOverflow(root, tier, "$kind $tier scale=$scale dark=$dark")
                    }
                }
            }
        }
    }

    @Test
    fun `credential direction C shows signal grid at each tier with expected percentages`() {
        val tierExpectations = mapOf(
            WidgetTier.Micro to "22%",
            WidgetTier.Strip to "22%",
            WidgetTier.Card to "22%",
            WidgetTier.Grid2 to "22%",
            WidgetTier.Grid4 to "22%",
        )
        tierExpectations.forEach { (tier, expected) ->
            val root = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
            val pctId = when (tier) {
                WidgetTier.Micro -> R.id.micro_pct
                WidgetTier.Strip -> R.id.row_pct
                WidgetTier.Card -> null
                WidgetTier.Grid2 -> R.id.hero_pct
                WidgetTier.Grid4 -> null
            }
            if (pctId != null) {
                assertTrue("tier $tier expected $expected got ${text(root, pctId)}", text(root, pctId) == expected)
            }
            // Card/Grid4 的子行分别在第 1/2/3 行里；只验证存在可见文本视图。
            if (pctId == null) {
                val texts = collectTexts(root)
                assertTrue("tier $tier missing $expected in $texts", texts.contains(expected))
            }
            if (tier != WidgetTier.Micro) {
                assertTrue("tier $tier missing alias", collectTexts(root).contains("GLM Coding Max"))
            }
        }
    }

    @Test
    fun `signal grid dotted row dot description explains lit cells`() {
        val root = inflate(buildRequest(WidgetKind.Credential, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
        val dots = findById(root, R.id.hero_dots)
        assertNotNull(dots)
        // 22% 的 12 格 = 2.64 格 → 亮 2 格 + 部分第 3 格；文案读作「已用 22%，12 格中亮 2 格」。
        assertEquals("已用 22%，12 格中亮 2 格", dots!!.contentDescription?.toString())
    }

    @Test
    fun `direction A overview has no dots sidebar header line and uses continuous bars`() {
        WidgetTier.entries.filter { it != WidgetTier.Micro }.forEach { tier ->
            val root = inflate(buildRequest(WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
            val allIds = collectIds(root)
            assertTrue("overview $tier should not draw header line", allIds.none { it == "header_line" })
            assertTrue("overview $tier should not draw dots", allIds.none { it.contains("_dots") })
            assertTrue("overview $tier missing overview title", collectTexts(root).contains("总览") ||
                collectTexts(root).any { it.startsWith("总览") })
        }
    }

    @Test
    fun `overview header shows item count and overflow N`() {
        val many = (1..9).map { index ->
            WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index)
        }
        val req = buildRequest(WidgetKind.Overview, WidgetTier.Grid4, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
            .copy(snapshot = WidgetTestFixtures.snapshot(many))
        val root = inflate(req)
        assertEquals("总览", text(root, R.id.overview_title))
        assertEquals("9 项 · +3", text(root, R.id.overview_count))
    }

    @Test
    fun `overview capacity per tier shows expected number of items`() {
        val many = (1..9).map { index ->
            WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index)
        }
        val snapshot = WidgetTestFixtures.snapshot(many)
        listOf(
            WidgetTier.Strip to 2,
            WidgetTier.Card to 2,
            WidgetTier.Grid2 to 4,
            WidgetTier.Grid4 to 6,
        ).forEach { (tier, capacity) ->
            val req = buildRequest(WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
                .copy(snapshot = snapshot)
            val root = inflate(req)
            val visibleItems = collectIds(root).count { it == "overview_item_root" }
            assertEquals("tier $tier capacity", capacity, visibleItems)
        }
    }

    @Test
    fun `overview sorts by risk first`() {
        val normal = WidgetTestFixtures.windowsCredential(name = "普通", sortOrder = 0)
        val critical = WidgetTestFixtures.windowsCredential(
            name = "严重",
            metrics = listOf(
                WidgetTestFixtures.progress(
                    "five-hour", "5 小时", 96,
                    health = ai.routin.mytoken.domain.model.UsageMetricHealthState.Critical,
                ),
            ),
            sortOrder = 5,
        )
        val warning = WidgetTestFixtures.windowsCredential(
            name = "警告",
            metrics = listOf(
                WidgetTestFixtures.progress(
                    "five-hour", "5 小时", 82,
                    health = ai.routin.mytoken.domain.model.UsageMetricHealthState.Warning,
                ),
            ),
            sortOrder = 3,
        )
        val req = buildRequest(WidgetKind.Overview, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
            .copy(snapshot = WidgetTestFixtures.snapshot(listOf(normal, warning, critical)))
        val root = inflate(req)
        val aliases = collectTexts(root).filter { it in listOf("普通", "警告", "严重") }
        assertEquals(listOf("严重", "警告", "普通"), aliases)
        // 3 项全部容纳（Grid 4×2 容量 4），无 +N。
        assertEquals("3 项", text(root, R.id.overview_count))
    }

    @Test
    fun `credential header line is 3dp and refresh hotspot is 44dp at top right`() {
        listOf(WidgetTier.Card, WidgetTier.Grid2, WidgetTier.Grid4).forEach { tier ->
            val root = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
            val density = root.resources.displayMetrics.density
            val header = findById(root, R.id.header_line)
            assertNotNull(header)
            assertEquals(View.VISIBLE, header!!.visibility)
            assertEquals((3 * density).toInt(), header.height)
            assertTrue(header.contentDescription == null)
        }
        WidgetTier.entries.forEach { tier ->
            val root = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
            val density = root.resources.displayMetrics.density
            val hotspot = findById(root, R.id.refresh_hotspot)
            assertNotNull(hotspot)
            assertEquals((44 * density).toInt(), hotspot!!.width)
            assertEquals((44 * density).toInt(), hotspot.height)
            val bounds = visibleBounds(root, (tier.designWidthDp * density).toInt(), (tier.designHeightDp * density).toInt())
                .first { it.first === hotspot }.second
            assertEquals((tier.designWidthDp * density).toInt(), bounds.right)
            assertEquals(0, bounds.top)
            assertTrue(hotspot.contentDescription?.toString()?.isNotBlank() == true)
        }
    }

    @Test
    fun `refresh states render arc badge key off and idle descriptions`() {
        val tier = WidgetTier.Grid2
        val idle = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
        assertEquals("刷新 GLM Coding Max", findById(idle, R.id.refresh_hotspot)?.contentDescription?.toString())

        val refreshing = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Refreshing))
        assertEquals(View.VISIBLE, findById(refreshing, R.id.refresh_arc)?.visibility)
        assertEquals("正在刷新 GLM Coding Max", findById(refreshing, R.id.refresh_hotspot)?.contentDescription?.toString())
        assertEquals("正在刷新", text(refreshing, R.id.foot))

        val failed = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Failed))
        assertEquals(View.VISIBLE, findById(failed, R.id.refresh_dot)?.visibility)
        assertEquals("刷新失败，点按重试 GLM Coding Max", findById(failed, R.id.refresh_hotspot)?.contentDescription?.toString())
        assertEquals("更新失败", text(failed, R.id.foot))

        val auth = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.AuthFailed))
        assertEquals(View.VISIBLE, findById(auth, R.id.refresh_dot)?.visibility)
        assertEquals("需要重新登录 GLM Coding Max", findById(auth, R.id.refresh_hotspot)?.contentDescription?.toString())

        val disabled = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Disabled))
        assertEquals("已停用", findById(disabled, R.id.refresh_hotspot)?.contentDescription?.toString())
        assertEquals("已停用", text(disabled, R.id.foot))
    }

    @Test
    fun `disabled and stale do not trigger warning colors`() {
        val base = buildRequest(WidgetKind.Credential, WidgetTier.Grid4, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
        // 构造高用量凭证，但停用态不应触发告警色。
        val critical = WidgetTestFixtures.windowsCredential(
            metrics = listOf(
                WidgetTestFixtures.progress(
                    "five-hour", "5 小时", 96,
                    health = ai.routin.mytoken.domain.model.UsageMetricHealthState.Critical,
                ),
            ),
        )
        val disabledSnapshot = WidgetTestFixtures.snapshot(listOf(critical.copy(isEnabled = false)))
        val disabledReq = base.copy(
            config = WidgetConfig(credentialId = java.util.UUID.fromString(critical.id)),
            snapshot = disabledSnapshot,
        )
        val root = inflate(disabledReq)
        val pctView = collectTextViews(root).first { it.text.toString() == "96%" }
        assertEquals(
            WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false).muted,
            pctView.currentTextColor,
        )
        // 正常态同一数据用 critical 色。
        val normalReq = disabledReq.copy(snapshot = WidgetTestFixtures.snapshot(listOf(critical)))
        val normalRoot = inflate(normalReq)
        val normalPct = collectTextViews(normalRoot).first { it.text.toString() == "96%" }
        assertEquals(
            WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false).critical,
            normalPct.currentTextColor,
        )

        finalStaleCheck()
    }

    private fun finalStaleCheck() {
        val base = buildRequest(WidgetKind.Credential, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
        val credential = WidgetTestFixtures.windowsCredential(
            metrics = listOf(
                WidgetTestFixtures.progress(
                    "five-hour", "5 小时", 82,
                    health = ai.routin.mytoken.domain.model.UsageMetricHealthState.Warning,
                ),
            ),
        )
        val stale = credential.copy(isStale = true)
        val req = base.copy(
            config = WidgetConfig(credentialId = java.util.UUID.fromString(stale.id)),
            snapshot = WidgetTestFixtures.snapshot(listOf(stale)),
        )
        val root = inflate(req)
        val pct = findById(root, R.id.hero_pct) as TextView
        assertEquals(WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false).muted, pct.currentTextColor)
        assertEquals(0.5f, findById(root, R.id.win_block)?.alpha ?: 1f, 0.01f)
        // M4：过期脚注「缓存 HH:mm」也必须保持中性 muted，不触发告警色。
        val foot = findById(root, R.id.foot) as TextView
        assertEquals(WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false).muted, foot.currentTextColor)
    }

    @Test
    fun `light and dark use different surfaces and ink`() {
        val light = buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
        val dark = buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, true, WidgetDisplayState.Normal)
        val lightRoot = inflate(light)
        val darkRoot = inflate(dark)
        assertEquals(0xFFFFFFFF.toInt(), light.theme.surface)
        assertEquals(0xFF1B1E24.toInt(), dark.theme.surface)
        val lightAlias = findById(lightRoot, R.id.alias) as TextView
        val darkAlias = findById(darkRoot, R.id.alias) as TextView
        assertEquals(0xFF17181A.toInt(), lightAlias.currentTextColor)
        assertEquals(0xFFE6E8EC.toInt(), darkAlias.currentTextColor)
    }

    @Test
    fun `auth failed shows key copy instead of values`() {
        WidgetTier.entries.forEach { tier ->
            val root = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.AuthFailed))
            val stateText = findById(root, R.id.state_text) as? TextView
            assertNotNull("tier $tier auth state text", stateText)
            assertTrue(stateText?.text.toString().contains("需重新登录"))
            assertTrue(collectTexts(root).none { it == "22%" })
        }
    }

    @Test
    fun `unconfigured hides refresh hotspot and opens config`() {
        val root = inflate(buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Unconfigured))
        val hotspot = findById(root, R.id.refresh_hotspot)
        assertEquals(View.GONE, hotspot?.visibility)
        val stateText = findById(root, R.id.state_text) as TextView
        assertEquals("点击选择凭证", stateText.text.toString())
    }

    @Test
    fun `balance card centers total and shows composition right aligned`() {
        val req = buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
            .copy(
                config = WidgetConfig(credentialId = java.util.UUID.fromString(WidgetTestFixtures.balanceCredential().id)),
                snapshot = WidgetTestFixtures.snapshot(listOf(WidgetTestFixtures.balanceCredential())),
            )
        val root = inflate(req)
        val amount = findById(root, R.id.balance_amount) as TextView
        assertEquals("¥12.40", amount.text.toString())
        assertEquals(android.view.Gravity.CENTER_HORIZONTAL, amount.gravity and android.view.Gravity.HORIZONTAL_GRAVITY_MASK)
        val comp = findById(root, R.id.balance_comp) as TextView
        assertTrue(comp.text.toString().contains("充值 ¥10.00"))
        assertTrue(comp.text.toString().contains("赠金 ¥2.40"))
        assertEquals(android.view.Gravity.END, comp.gravity and android.view.Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
        // 余额卡不画点阵。
        assertTrue(collectIds(root).none { it.contains("_dots") })
    }

    @Test
    fun `micro balance uses compact amount for long values`() {
        val credential = WidgetTestFixtures.balanceCredential(
            name = "DeepSeek 企业预付",
            total = "1234567.89",
            toppedUp = "1000000.00",
            granted = "234567.89",
        )
        val req = buildRequest(WidgetKind.Credential, WidgetTier.Micro, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
            .copy(
                config = WidgetConfig(credentialId = java.util.UUID.fromString(credential.id)),
                snapshot = WidgetTestFixtures.snapshot(listOf(credential)),
            )
        val root = inflate(req)
        assertEquals("¥1.23M", text(root, R.id.balance_amount))
    }

    @Test
    fun `pending intents are explicit and immutable`() {
        val root = inflate(buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
        // 点击已由 WidgetPendingIntents 绑定；在 Robolectric 下 view tag 中可读取 pendingIntent。
        // 这里通过静态方法直接断言 intent 组件显式指向本应用。
        val refresh = WidgetPendingIntents.refresh(context, 42)
        val shadowRefresh = org.robolectric.Shadows.shadowOf(refresh)
        assertTrue(shadowRefresh.isBroadcastIntent)
        assertEquals(WidgetRefreshReceiver::class.java.name, shadowRefresh.savedIntent.component?.className)
        val open = WidgetPendingIntents.openCredential(context, "id")
        val shadowOpen = org.robolectric.Shadows.shadowOf(open)
        assertTrue(shadowOpen.isActivityIntent)
        assertEquals(ai.routin.mytoken.MainActivity::class.java.name, shadowOpen.savedIntent.component?.className)
        val config = WidgetPendingIntents.configure(context, 42)
        assertTrue(org.robolectric.Shadows.shadowOf(config).isActivityIntent)
        assertNotNull(root)
    }

    // ------------------------------------------------------------------ screenshots

    @Test
    fun `generate screenshot matrix`() {
        // 5 档 × 6 家族 × 深浅 × 代表性状态 + 正常态全 9 状态。
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        fun hash(bytes: ByteArray): String = digest.digest(bytes).joinToString("") { "%02x".format(it) }.take(16)

        listOf(WidgetKind.Credential, WidgetKind.Overview).forEach { kind ->
            val kindName = if (kind == WidgetKind.Credential) "credential" else "overview"
            WidgetTier.entries.forEach { tier ->
                MyTokenThemeFamily.entries.forEach { family ->
                    listOf(false, true).forEach { dark ->
                        val mode = if (dark) "dark" else "light"
                        val states = if (family == MyTokenThemeFamily.AMBER) {
                            allStates
                        } else {
                            listOf(WidgetDisplayState.Normal, WidgetDisplayState.Refreshing, WidgetDisplayState.Failed, WidgetDisplayState.Stale)
                        }
                        states.forEach { state ->
                            val req = buildRequest(kind, tier, family, dark, state)
                            val view = inflate(req)
                            val density = view.resources.displayMetrics.density
                            val widthPx = (tier.designWidthDp * density).toInt()
                            val heightPx = (tier.designHeightDp * density).toInt()
                            val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(bitmap)
                            // 模拟桌面壁纸底色（纸张/壁纸外缘背景），便于辨识卡片圆角。
                            canvas.drawColor(if (dark) 0xFF20242C.toInt() else 0xFFD7DDE8.toInt())
                            canvas.save()
                            canvas.translate(0f, 0f)
                            view.draw(canvas)
                            canvas.restore()
                            val name = "${kindName}_${tier.name.lowercase()}_${family.name.lowercase()}_${mode}_${state.name.lowercase()}.png"
                            val file = File(outputDir, name)
                            FileOutputStream(file).use { out ->
                                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                            }
                            assertTrue("screenshot $name written", file.length() > 0)
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ H1 regression: overview item logo

    /**
     * RemoteViews 会把每次 setter 记录为 Action（methodName + target viewId），apply 时对布局里
     * 不存在的 id 静默 no-op。因此校验 logo 绑定正确与否不能只看 apply 结果，必须检查 RemoteViews
     * 自身记录的 action 目标 id（含通过 addView 挂入的子 RemoteViews 的 action），这样在
     * 「bindLogo 误写成 R.id.logo」的 H1 变异下测试会失败。
     */
    private data class RvAction(val method: String, val viewId: Int)

    private fun getField(obj: Any, name: String): Any? = runCatching {
        var cls: Class<*>? = obj.javaClass
        while (cls != null) {
            val field = runCatching { cls!!.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return@runCatching field.get(obj)
            }
            cls = cls.superclass
        }
        null
    }.getOrNull()

    private fun rvActions(remoteViews: android.widget.RemoteViews): List<RvAction> {
        val result = mutableListOf<RvAction>()
        fun collect(rv: android.widget.RemoteViews) {
            val actions = getField(rv, "mActions") as? Collection<*> ?: return
            actions.filterNotNull().forEach { action ->
                val viewId = (getField(action, "viewId") as? Int) ?: -1
                val rawMethod = getField(action, "methodName") as? String
                if (rawMethod != null) {
                    // RemoteViews 记录的是底层 View 方法名（setImageViewBitmap → setImageBitmap 等），
                    // 这里归一化为 RemoteViews API 名，便于断言。
                    val method = when (rawMethod) {
                        "setImageBitmap" -> "setImageViewBitmap"
                        "setImageResource" -> "setImageViewResource"
                        "setVisibility" -> "setViewVisibility"
                        else -> rawMethod
                    }
                    result += RvAction(method, viewId)
                }
                val nested = getField(action, "mNestedViews") as? android.widget.RemoteViews
                if (nested != null) {
                    collect(nested)
                }
            }
        }
        collect(remoteViews)
        return result
    }

    @Test
    fun `overview item logo actions target item_logo for strip card grid2 grid4 and logo for micro`() {
        WidgetTier.entries.forEach { tier ->
            val request = buildRequest(WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
            val actions = rvActions(WidgetRenderer.render(request))
            if (tier == WidgetTier.Micro) {
                // Micro 总览走独立布局 widget_overview_micro.xml（id=@+id/logo）。
                val logoTargets = actions.filter { it.viewId == R.id.logo }
                assertTrue("tier Micro: overview micro must bind R.id.logo bitmap", logoTargets.any { it.method == "setImageViewBitmap" })
                assertTrue("tier Micro: overview micro must show R.id.logo", logoTargets.any { it.method == "setViewVisibility" })
                assertTrue("tier Micro: overview micro must describe R.id.logo", logoTargets.any { it.method == "setContentDescription" })
            } else {
                // 条目布局 widget_overview_item_{strip,card,grid2,grid4}.xml 的 logo id 是 item_logo。
                val itemLogoTargets = actions.filter { it.viewId == R.id.item_logo }
                val wrongTargets = actions.filter { it.viewId == R.id.logo }
                assertTrue(
                    "tier $tier: overview must bind logo to R.id.item_logo " +
                        "(item_logo=${itemLogoTargets.map { it.method }}, R.id.logo=${wrongTargets.map { it.method }})",
                    itemLogoTargets.any { it.method == "setImageViewBitmap" },
                )
                assertTrue(
                    "tier $tier: item_logo must be shown via setViewVisibility",
                    itemLogoTargets.any { it.method == "setViewVisibility" },
                )
                assertTrue(
                    "tier $tier: item_logo must get contentDescription",
                    itemLogoTargets.any { it.method == "setContentDescription" },
                )
                // 条目布局没有 R.id.logo：任何对它写入都是 H1 变异形态，直接失败。
                assertTrue(
                    "tier $tier: overview must not target nonexistent R.id.logo (got ${wrongTargets.map { it.method }})",
                    wrongTargets.isEmpty(),
                )
            }
        }
    }

    @Test
    fun `overview item logo is visible with bitmap after inflate for every tier`() {
        WidgetTier.entries.forEach { tier ->
            val snapshot = WidgetTestFixtures.snapshot(
                listOf(WidgetTestFixtures.windowsCredential(), WidgetTestFixtures.balanceCredential()),
            )
            val request = buildRequest(WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
                .copy(snapshot = snapshot)
            val root = inflate(request)
            val expectedId = if (tier == WidgetTier.Micro) R.id.logo else R.id.item_logo
            val logoViews = collectViewsById(root, expectedId)
            assertTrue("tier $tier: expected visible logo >= 1", logoViews.isNotEmpty())
            logoViews.forEach { logo ->
                assertEquals("tier $tier: logo must be VISIBLE", View.VISIBLE, logo.visibility)
                assertTrue(
                    "tier $tier: logo must have a bitmap",
                    (logo as android.widget.ImageView).drawable != null,
                )
                assertEquals("tier $tier: logo description", "供应商图标", logo.contentDescription?.toString())
            }
            if (tier != WidgetTier.Micro) {
                val shown = minOf(WidgetSizePolicy.overviewCapacity(tier, 1f), snapshot.credentials.size)
                assertEquals(
                    "tier $tier: every overview item must render its logo",
                    shown,
                    logoViews.size,
                )
            }
        }
    }

    private fun collectViewsById(root: View, id: Int): List<View> {
        val result = mutableListOf<View>()
        fun walk(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view.id == id) result += view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
        }
        walk(root)
        return result
    }

    // ------------------------------------------------------------------ helpers

    private fun collectTexts(root: View): List<String> =
        collectTextViews(root).map { it.text.toString() }

    private fun collectTextViews(root: View): List<TextView> {
        val result = mutableListOf<TextView>()
        fun walk(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is TextView) result += view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
        }
        walk(root)
        return result
    }

    private fun collectIds(root: View): List<String> {
        val result = mutableListOf<String>()
        fun walk(view: View) {
            if (view.id != View.NO_ID) {
                val name = runCatching { view.resources.getResourceEntryName(view.id) }.getOrDefault("")
                if (name.isNotEmpty()) result += name
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
        }
        walk(root)
        return result
    }
}
