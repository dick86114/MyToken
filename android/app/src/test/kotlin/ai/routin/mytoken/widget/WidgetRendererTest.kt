package ai.routin.mytoken.widget

import ai.routin.mytoken.R
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.FileOutputStream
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
 * - 几何约束：根视图内所有可见视图不越界，刷新热区顶部右缘 44dp；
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

    private fun snapshotForState(state: WidgetDisplayState): Pair<WidgetSnapshot, WidgetConfig?> {
        val base = WidgetTestFixtures.windowsCredential()
        val secondary = WidgetTestFixtures.balanceCredential(name = "DeepSeek 充值")
        val tertiary = WidgetTestFixtures.windowsCredential(
            name = "火山方舟 · 团队主 Key",
            provider = ProviderId.Volcengine,
            metrics = listOf(
                WidgetTestFixtures.progress(
                    "fiveHour", "近 5 小时用量", 68,
                    health = UsageMetricHealthState.Warning,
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
                val config = WidgetConfig(
                    kind = WidgetKind.Credential,
                    credentialId = null,
                )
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
        widthDp: Int = tier.designWidthDp,
        heightDp: Int = tier.designHeightDp,
    ): WidgetRenderRequest {
        val (snapshot, _) = snapshotForState(state)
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
            widthDp = widthDp,
            heightDp = heightDp,
        )
    }

    private fun contextWithFontScale(fontScale: Float): Context {
        if (fontScale == 1f) return context
        val config = Configuration(context.resources.configuration).apply {
            this.fontScale = fontScale
        }
        return context.createConfigurationContext(config)
    }

    private fun inflate(request: WidgetRenderRequest): View {
        val rv = WidgetRenderer.render(request)
        val ctx = request.context
        val parent = FrameLayout(ctx)
        val view = rv.apply(ctx, parent)
        val density = ctx.resources.displayMetrics.density
        val widthPx = (request.widthDp * density).toInt().coerceAtLeast(1)
        val heightPx = (request.heightDp * density).toInt().coerceAtLeast(1)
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

    private fun assertNoOverflow(root: View, tier: WidgetTier, label: String, widthDp: Int = tier.designWidthDp, heightDp: Int = tier.designHeightDp) {
        val density = root.resources.displayMetrics.density
        val widthPx = (widthDp * density).toInt()
        val heightPx = (heightDp * density).toInt()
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

    private fun assertNoTextOverflow(root: View, label: String) {
        collectTextViews(root).forEach { tv ->
            val text = tv.text?.toString().orEmpty()
            if (text.isEmpty()) return@forEach
            val layout = tv.layout ?: return@forEach
            if (tv.visibility != View.VISIBLE) return@forEach
            val avail = layout.getLineWidth(0)
            val width = layout.getLineRight(0) - layout.getLineLeft(0)
            // Ellipsized long aliases are allowed; numeric/short labels must fit their view width.
            if (!tv.isEllipsized()) {
                assertTrue(
                    "$label: text '$text' wider than view (${width.toInt()} > ${tv.width})",
                    width <= tv.width + 2,
                )
            }
            assertTrue("$label: line width $avail exceeds view ${tv.width} for '$text'", avail <= tv.width + 2)
        }
    }

    private fun TextView.isEllipsized(): Boolean = ellipsize != null && layout?.getEllipsisCount(0) ?: 0 > 0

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
                        assertNoOverflow(root, tier, "credential $tier $family dark=$dark $state")
                        count++
                    }
                }
            }
        }
        assertEquals(5 * 6 * 2 * 9, count)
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
        assertEquals(5 * 6 * 2 * 9, count)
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
                        val root = inflate(req)
                        assertNoOverflow(root, tier, "$kind $tier scale=$scale dark=$dark")
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ credential tests

    @Test
    fun `credential shows main percentage at each tier`() {
        WidgetTier.entries.forEach { tier ->
            val root = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
            val pctId = if (tier == WidgetTier.Micro) R.id.micro_pct else R.id.row_pct
            assertEquals("tier $tier main percentage", "22%", text(root, pctId))
            assertTrue("tier $tier missing alias", collectTexts(root).contains("GLM Coding Max"))
        }
    }

    @Test
    fun `credential has no header line view or bitmap action`() {
        val headerId = context.resources.getIdentifier("header_line", "id", context.packageName)
        assertEquals(0, headerId)
        WidgetTier.entries.forEach { tier ->
            val root = inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
            assertTrue("credential $tier should not draw header_line: ${collectIds(root)}", collectIds(root).none { it == "header_line" })
            val actions = rvActions(WidgetRenderer.render(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)))
            assertTrue("credential $tier must not bind header bitmap", actions.none { it.viewId == headerId && it.method == "setImageViewBitmap" })
            // 顶部不再有 3dp 细线残留：卡内最顶部内容为 logo / 刷新热区 / 别名。
            val topViews = collectVisibleViews(root).filter { visibleTop(root, it) == 0 }
            assertTrue("tier $tier top views: ${topViews.map { viewName(it) }}", topViews.all { viewName(it) !in setOf("header_line") })
        }
    }

    @Test
    fun `signal grid dotted row dot description explains lit cells`() {
        val root = inflate(buildRequest(WidgetKind.Credential, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
        val dots = findById(root, R.id.row_dots)
        assertNotNull(dots)
        // 22% 的 12 格 = 2.64 格 → 亮 2 格 + 部分第 3 格；文案读作「已用 22%，12 格中亮 2 格」。
        assertEquals("已用 22%，12 格中亮 2 格", dots!!.contentDescription?.toString())
        // 主排点阵图宽度 = 卡片内容宽（只随卡片宽度缩放），非硬编码。
        val bitmap = (dots as ImageView).drawable as? android.graphics.drawable.BitmapDrawable
        assertNotNull(bitmap)
        val density = root.resources.displayMetrics.density
        assertEquals((WidgetSizePolicy.credentialMainDotsWidthDp(WidgetTier.Grid2, 300) * density).toInt(), bitmap!!.bitmap.width)
    }

    @Test
    fun `period order is canonical regardless of risk`() {
        fun credential(vararg metrics: Pair<String, Pair<Int, UsageMetricHealthState>>): WidgetSnapshotCredential {
            val cred = WidgetTestFixtures.credential(ProviderId.Volcengine, name = "火山方舟 · 团队主 Key")
            return WidgetTestFixtures.snapCredential(
                cred,
                metrics.map { (id, spec) ->
                    WidgetTestFixtures.progress(id, id, spec.first, health = spec.second)
                },
            )
        }
        data class Case(val name: String, val credential: WidgetSnapshotCredential, val expected: List<String>)

        val cases = listOf(
            // 月最危险（Critical 96%）但必须排在最后；5h 首位。
            Case(
                "5h+周+月 风险乱序",
                credential(
                    "monthly" to (96 to UsageMetricHealthState.Critical),
                    "weekly" to (41 to UsageMetricHealthState.Warning),
                    "fiveHour" to (22 to UsageMetricHealthState.Normal),
                ),
                listOf("22%", "41%", "96%"),
            ),
            // 无 5h：周做主排、月在次排左（规范顺序取第 1 个做主排，其余从左到右）。
            Case(
                "周+月",
                credential(
                    "monthly" to (73 to UsageMetricHealthState.Critical),
                    "weekly" to (41 to UsageMetricHealthState.Normal),
                ),
                listOf("41%", "73%"),
            ),
            // 5h + 月：5h 主排、月次排左（无周）。
            Case(
                "5h+月",
                credential(
                    "monthly" to (96 to UsageMetricHealthState.Critical),
                    "fiveHour" to (22 to UsageMetricHealthState.Normal),
                ),
                listOf("22%", "96%"),
            ),
            // 加油（Flame）排月之后：周 → 月 → 加油。
            Case(
                "周+月+加油",
                credential(
                    "bonus-bonus" to (12 to UsageMetricHealthState.Normal),
                    "monthly" to (31 to UsageMetricHealthState.Normal),
                    "weekly" to (54 to UsageMetricHealthState.Normal),
                ),
                listOf("54%", "31%", "12%"),
            ),
            // 自定义（Text）排最后：5h → 加油 → 自定义。
            Case(
                "5h+加油+自定义",
                credential(
                    "period-2592000" to (73 to UsageMetricHealthState.Normal),
                    "bonus-bonus" to (12 to UsageMetricHealthState.Normal),
                    "fiveHour" to (22 to UsageMetricHealthState.Normal),
                ),
                listOf("22%", "12%", "73%"),
            ),
        )

        cases.forEach { case ->
            listOf(WidgetTier.Grid2, WidgetTier.Grid4, WidgetTier.Card, WidgetTier.Strip).forEach { tier ->
                val req = buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
                    .copy(
                        config = WidgetConfig(credentialId = java.util.UUID.fromString(case.credential.id)),
                        snapshot = WidgetTestFixtures.snapshot(listOf(case.credential)),
                    )
                val root = inflate(req)
                val order = periodTextsInOrder(root)
                assertEquals("${case.name} @$tier", case.expected, order.take(case.expected.size))
            }
        }
    }

    @Test
    fun `risk only changes colour not position`() {
        val cred = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Volcengine, name = "火山方舟 · 团队主 Key"),
            listOf(
                WidgetTestFixtures.progress("monthly", "近一月用量", 96, health = UsageMetricHealthState.Critical),
                WidgetTestFixtures.progress("weekly", "近一周用量", 41, health = UsageMetricHealthState.Warning),
                WidgetTestFixtures.progress("fiveHour", "近 5 小时用量", 22, health = UsageMetricHealthState.Normal),
            ),
        )
        val req = buildRequest(WidgetKind.Credential, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
            .copy(
                config = WidgetConfig(credentialId = java.util.UUID.fromString(cred.id)),
                snapshot = WidgetTestFixtures.snapshot(listOf(cred)),
            )
        val root = inflate(req)
        val theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false)
        val mainPct = root.findViewById<TextView>(R.id.row_pct)
        assertEquals("22%", mainPct.text.toString())
        assertEquals(theme.ink, mainPct.currentTextColor)
        val texts = collectTextViews(root)
        val pct96 = texts.first { it.text.toString() == "96%" }
        assertEquals(theme.critical, pct96.currentTextColor)
        val pct41 = texts.first { it.text.toString() == "41%" }
        assertEquals(theme.warning, pct41.currentTextColor)
    }

    @Test
    fun `shrinking size only shortens progress row while logo alias refresh and text sizes stay`() {
        val tiers = listOf(WidgetTier.Grid4, WidgetTier.Grid2, WidgetTier.Card, WidgetTier.Strip)
        val refs = tiers.associateWith { tier ->
            inflate(buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
        }
        val density = context.resources.displayMetrics.density
        val aliasSp = refs.mapValues { (_, root) -> (findById(root, R.id.alias) as TextView).textSize / density }
        val mainPctSp = refs.mapValues { (_, root) -> (findById(root, R.id.row_pct) as TextView).textSize / density }
        val secondaryPctSp = refs.mapValues { (_, root) ->
            collectTextViews(root).filter { it.text.toString() == "54%" || it.text.toString() == "31%" }.map { it.textSize / density }.toSet()
        }
        val mainNameSp = refs.mapValues { (_, root) ->
            collectTextViews(root).first { it.text.toString() == "5h" }.textSize / density
        }
        val logoSizes = refs.mapValues { (_, root) -> findById(root, R.id.logo)!!.width }
        val refreshIconSizes = refs.mapValues { (_, root) -> findById(root, R.id.refresh_icon)!!.width }
        val mainDotsHeights = refs.mapValues { (_, root) -> findById(root, R.id.row_dots)!!.height }
        val mainDotsWidths = refs.mapValues { (tier, root) ->
            ((findById(root, R.id.row_dots) as ImageView).drawable as android.graphics.drawable.BitmapDrawable).bitmap.width
        }
        val secondaryDotsWidths = refs.mapValues { (_, root) ->
            collectVisibleViews(root).filter { it.id == R.id.row_dots && it !== findById(root, R.id.row_dots) }
                .map { ((it as ImageView).drawable as android.graphics.drawable.BitmapDrawable).bitmap.width }
        }

        // logo / 刷新图标 / 点阵格高 / 文字字号 跨档一致。
        assertEquals(1, logoSizes.values.toSet().size)
        assertEquals(1, refreshIconSizes.values.toSet().size)
        assertEquals(1, mainDotsHeights.values.toSet().size)
        assertEquals(1, aliasSp.values.map { it.toInt() }.toSet().size)
        assertEquals(1, mainNameSp.values.map { it.toInt() }.toSet().size)
        assertEquals(1, secondaryPctSp.values.map { set -> set.map { it.toInt() }.toSet() }.flatten().toSet().size)
        // 唯一字号例外：2×2 Card 主百分比轻降 2sp（仍显著大于次要 11.5sp）。
        assertEquals(22f, mainPctSp[WidgetTier.Grid4]!!, 0.2f)
        assertEquals(22f, mainPctSp[WidgetTier.Grid2]!!, 0.2f)
        assertEquals(20f, mainPctSp[WidgetTier.Card]!!, 0.2f)
        assertEquals(22f, mainPctSp[WidgetTier.Strip]!!, 0.2f)
        assertTrue(22f - mainPctSp[WidgetTier.Card]!! <= 2.01f)
        // 点阵排长度：Grid(300) > Card(148) > Strip? Strip 宽 300 同 Grid；Card 最窄；次排小格随卡片变窄。
        assertEquals(mainDotsWidths[WidgetTier.Grid4], mainDotsWidths[WidgetTier.Grid2])
        assertEquals(mainDotsWidths[WidgetTier.Grid4], mainDotsWidths[WidgetTier.Strip])
        assertTrue(mainDotsWidths[WidgetTier.Grid4]!! > mainDotsWidths[WidgetTier.Card]!!)
        assertTrue(secondaryDotsWidths[WidgetTier.Grid4]!!.first() > secondaryDotsWidths[WidgetTier.Card]!!.first())
        // 所有非 Micro 档共用同一布局（统一模板）。
        refs.forEach { (tier, root) ->
            assertNotNull("tier $tier must use unified signal template", findById(root, R.id.widget_content))
            assertNotNull("tier $tier must have alias", findById(root, R.id.alias))
            assertNotNull("tier $tier must have refresh hotspot", findById(root, R.id.refresh_hotspot))
        }
    }

    @Test
    fun `micro keeps logo alias and refresh visible with shorter dots`() {
        val root = inflate(buildRequest(WidgetKind.Credential, WidgetTier.Micro, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
        val alias = findById(root, R.id.alias) as TextView
        assertEquals(View.VISIBLE, alias.visibility)
        assertEquals("GLM Coding Max", alias.text.toString())
        assertEquals(View.VISIBLE, findById(root, R.id.logo)?.visibility)
        assertEquals(View.VISIBLE, findById(root, R.id.refresh_hotspot)?.visibility)
        val dots = findById(root, R.id.micro_dots) as ImageView
        val density = root.resources.displayMetrics.density
        assertEquals((WidgetSizePolicy.MICRO_DOTS_WIDTH_DP * density).toInt(), (dots.drawable as android.graphics.drawable.BitmapDrawable).bitmap.width)
        // Micro 不画次排，点阵只有 10 格且长度 50dp < Card 主排 128dp。
        assertTrue(dots.width < findById(inflate(buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)), R.id.row_dots)!!.width)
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
    fun `refresh hotspot is 44dp at top right on every tier`() {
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
    fun `disabled and stale do not trigger warning colors`() {
        val base = buildRequest(WidgetKind.Credential, WidgetTier.Grid4, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
        // 构造高用量凭证，但停用态不应触发告警色。
        val critical = WidgetTestFixtures.windowsCredential(
            metrics = listOf(
                WidgetTestFixtures.progress(
                    "five-hour", "5 小时", 96,
                    health = UsageMetricHealthState.Critical,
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
                    health = UsageMetricHealthState.Warning,
                ),
            ),
        )
        val stale = credential.copy(isStale = true)
        val req = base.copy(
            config = WidgetConfig(credentialId = java.util.UUID.fromString(stale.id)),
            snapshot = WidgetTestFixtures.snapshot(listOf(stale)),
        )
        val root = inflate(req)
        val pct = findById(root, R.id.row_pct) as TextView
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
        val refresh = WidgetPendingIntents.refresh(context, 42)
        val refreshIntent = org.robolectric.Shadows.shadowOf(refresh).savedIntent
        assertNotNull(refreshIntent.component)
        assertEquals(WidgetRefreshReceiver::class.java.name, refreshIntent.component?.className)
        val open = WidgetPendingIntents.openCredential(context, "id")
        val openIntent = org.robolectric.Shadows.shadowOf(open).savedIntent
        assertNotNull(openIntent.component)
        assertEquals(ai.routin.mytoken.MainActivity::class.java.name, openIntent.component?.className)
        val config = WidgetPendingIntents.configure(context, 42)
        val configIntent = org.robolectric.Shadows.shadowOf(config).savedIntent
        assertNotNull(configIntent.component)
        assertEquals(CredentialWidgetConfigActivity::class.java.name, configIntent.component?.className)
        // 三个 PendingIntent 均显式组件 + IMMUTABLE + UPDATE_CURRENT（shadow 记录创建时的 flags）。
        listOf(refresh, open, config).forEach { pi ->
            val shadow = org.robolectric.Shadows.shadowOf(pi)
            val flags = (getField(shadow, "flags") as? Int) ?: 0
            assertTrue("PendingIntent must be FLAG_IMMUTABLE (flags=$flags)", flags and 0x04000000 != 0)
            assertTrue("PendingIntent must be FLAG_UPDATE_CURRENT (flags=$flags)", flags and 0x08000000 != 0)
        }
        assertNotNull(root)
    }

    // ------------------------------------------------------------------ overview tests

    @Test
    fun `overview shows all selected items for 1 2 4 6 8 with no plus N`() {
        listOf(1, 2, 4, 6, 8).forEach { count ->
            val many = (1..count).map { index ->
                WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index)
            }
            listOf(WidgetTier.Grid4, WidgetTier.Grid2, WidgetTier.Strip, WidgetTier.Card, WidgetTier.Micro).forEach { tier ->
                val req = buildRequest(WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
                    .copy(snapshot = WidgetTestFixtures.snapshot(many))
                val root = inflate(req)
                val items = collectVisibleViews(root).count { it.id == R.id.overview_item_root }
                assertEquals("tier $tier count $count all items shown", count, items)
                val texts = collectTexts(root)
                assertTrue("tier $tier count $count must not contain +N: $texts", texts.none { it.contains("+") })
                if (tier != WidgetTier.Micro) {
                    assertTrue("tier $tier count $count header", texts.contains("$count 项"))
                }
                assertNoOverflow(root, tier, "overview count=$count tier=$tier")
            }
        }
    }

    @Test
    fun `overview compresses all eight items at narrow heights without overflow`() {
        val many = (1..8).map { index ->
            WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index)
        }
        val snapshot = WidgetTestFixtures.snapshot(many)
        listOf(300, 200, 148, 130, 110).forEach { height ->
            listOf(1f, 1.3f, 2.0f).forEach { scale ->
                val req = buildRequest(
                    WidgetKind.Overview, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false,
                    WidgetDisplayState.Normal, fontScale = scale, widthDp = 300, heightDp = height,
                ).copy(snapshot = snapshot)
                val root = inflate(req)
                val items = collectVisibleViews(root).count { it.id == R.id.overview_item_root }
                assertEquals("height $height scale $scale shows all 8 items", 8, items)
                val texts = collectTexts(root)
                assertTrue("height $height scale $scale no +N", texts.none { it.contains("+") })
                assertNoOverflow(root, WidgetTier.Grid2, "overview 8 items h=$height scale=$scale", widthDp = 300, heightDp = height)
            }
        }
    }

    @Test
    fun `overview layout plan never drops items and keeps readable sizes`() {
        val widths = listOf(300, 280, 250, 200, 179, 148, 110, 90)
        val heights = listOf(300, 200, 148, 130, 110, 80, 60)
        val scales = listOf(1f, 1.3f, 1.5f, 2.0f)
        listOf(1, 2, 4, 6, 8).forEach { count ->
            widths.forEach { w ->
                heights.forEach { h ->
                    scales.forEach { fs ->
                        val plan = WidgetSizePolicy.overviewPlan(count, w, h, fs)
                        assertTrue("plan $count x$w x$h fs=$fs rows*cols", plan.rows * plan.columns >= count)
                        if (w >= 280 && h >= 110 && plan.mode != OverviewMode.Micro) {
                            // Compact/Room 双行格的可读下限：alias ≥ 9sp、pct ≥ 8.5sp；
                            // 极端超矮（8 项 × h<134dp）才退到单行 Micro 兜底（alias 8sp）。
                            assertTrue("plan $count ${w}x$h fs=$fs alias=${plan.aliasDp}", plan.aliasDp >= 9f - 0.01f)
                            assertTrue("plan $count ${w}x$h fs=$fs pct=${plan.pctDp}", plan.pctDp >= 8.5f - 0.01f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `overview widget info is vertical only with fixed 300dp minimum width`() {
        val pm = context.packageManager
        val providers = pm.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_RECEIVERS or android.content.pm.PackageManager.GET_META_DATA,
        ).receivers.orEmpty()
        val receiver = providers.first { it.name.endsWith("OverviewWidgetProvider") }
        val meta = receiver.metaData!!
        val info = meta.getInt("android.appwidget.provider")
        val xml = context.resources.getXml(info)
        val attrs = mutableMapOf<String, String>()
        var event = xml.eventType
        while (event != android.content.res.XmlResourceParser.END_DOCUMENT) {
            if (event == android.content.res.XmlResourceParser.START_TAG) {
                for (i in 0 until xml.attributeCount) {
                    attrs[xml.getAttributeName(i)] = xml.getAttributeValue(i)
                }
            }
            event = xml.next()
        }
        // 二进制 XML 中 resizeMode 为 bitmask：2 = vertical（不含 horizontal=1）。
        // AppWidgetProviderInfo.RESIZE_MODE_VERTICAL = 2，RESIZE_MODE_HORIZONTAL = 1（框架隐藏常量，按值断言）。
        assertEquals("0x2", attrs["resizeMode"])
        val resizeMode = attrs["resizeMode"]!!.removePrefix("0x").toInt(16)
        assertEquals("vertical flag set", 2, resizeMode and 2)
        assertEquals("horizontal flag must be clear", 0, resizeMode and 1)
        // 二进制 XML 中尺寸为 px（density 无关的 px 值）或以字符串声明；均按 dp 断言 ≥ 300。
        val density = context.resources.displayMetrics.density
        fun dpOf(key: String): Float {
            val raw = attrs[key] ?: return -1f
            return when {
                raw.endsWith("dip") -> raw.removeSuffix("dip").toFloatOrNull() ?: -1f
                raw.endsWith("dp") -> raw.removeSuffix("dp").toFloatOrNull() ?: -1f
                raw.endsWith("px") -> raw.removeSuffix("px").toFloatOrNull()?.div(density) ?: -1f
                else -> raw.toFloatOrNull()?.div(density) ?: -1f
            }
        }
        assertTrue("minWidth=${attrs["minWidth"]}", dpOf("minWidth") >= 300f - 0.5f)
        assertTrue("minResizeWidth=${attrs["minResizeWidth"]}", dpOf("minResizeWidth") >= 300f - 0.5f)
        assertTrue("maxResizeWidth=${attrs["maxResizeWidth"]}", dpOf("maxResizeWidth") >= 300f - 0.5f)
    }

    @Test
    fun `overview period cells follow canonical order left to right and use 12 segment ticks`() {
        val cred = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Volcengine, name = "火山方舟 · 团队主 Key"),
            listOf(
                WidgetTestFixtures.progress("monthly", "近一月用量", 96, health = UsageMetricHealthState.Critical),
                WidgetTestFixtures.progress("weekly", "近一周用量", 41, health = UsageMetricHealthState.Warning),
                WidgetTestFixtures.progress("fiveHour", "近 5 小时用量", 22, health = UsageMetricHealthState.Normal),
            ),
        )
        val req = buildRequest(WidgetKind.Overview, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
            .copy(snapshot = WidgetTestFixtures.snapshot(listOf(cred)))
        val root = inflate(req)
        val pctTexts = collectVisibleViews(root)
            .filter { it.id == R.id.cell_pct }
            .map { (it as TextView).text.toString() }
        assertEquals(listOf("22%", "41%", "96%"), pctTexts)
        val barViews = collectVisibleViews(root).filter { it.id == R.id.cell_bar }
        assertEquals(3, barViews.size)
        barViews.forEach { bar ->
            val desc = bar.contentDescription?.toString().orEmpty()
            assertTrue("overview bar description must be 12-segment: $desc", desc.contains("12 格中亮"))
            assertTrue("overview bar uses tick bitmap with 12 cells", (bar as ImageView).drawable is android.graphics.drawable.BitmapDrawable)
        }
        // 告警色：96% critical、41% warning、22% ink。
        val theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false)
        val tv96 = collectVisibleViews(root).first { it.id == R.id.cell_pct && (it as TextView).text == "96%" } as TextView
        val tv41 = collectVisibleViews(root).first { it.id == R.id.cell_pct && (it as TextView).text == "41%" } as TextView
        val tv22 = collectVisibleViews(root).first { it.id == R.id.cell_pct && (it as TextView).text == "22%" } as TextView
        assertEquals(theme.critical, tv96.currentTextColor)
        assertEquals(theme.warning, tv41.currentTextColor)
        assertEquals(theme.ink, tv22.currentTextColor)
    }

    @Test
    fun `overview twelve segment bar lights cells matching percentage`() {
        val cred = WidgetTestFixtures.windowsCredential(
            name = "50% 凭证",
            metrics = listOf(WidgetTestFixtures.progress("five-hour", "5 小时用量", 50)),
        )
        val req = buildRequest(WidgetKind.Overview, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
            .copy(snapshot = WidgetTestFixtures.snapshot(listOf(cred)))
        val root = inflate(req)
        val bar = collectVisibleViews(root).first { it.id == R.id.cell_bar } as ImageView
        val bitmap = (bar.drawable as android.graphics.drawable.BitmapDrawable).bitmap
        val theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false)
        val width = bitmap.width
        val height = bitmap.height
        // 50% = 6 格全亮 + 第 7 格部分亮（0.08 阈值内）。逐格中心像素判断亮/轨道。
        val cells = WidgetSizePolicy.OVERVIEW_BAR_CELLS
        val density = root.resources.displayMetrics.density
        val gapPx = WidgetSizePolicy.OVERVIEW_ROOM_BAR_GAP_DP * density
        val cellWidth = (width - gapPx * (cells - 1)) / cells
        var fullyLit = 0
        for (index in 0 until cells) {
            val left = (index * (cellWidth + gapPx)).toFloat() + 1f
            val right = (left + cellWidth).coerceAtMost(width.toFloat()) - 1f
            val center = ((left + right) / 2f).toInt()
            val pixel = bitmap.getPixel(center, height / 2)
            val lit = colorDistance(pixel, theme.fill) < colorDistance(pixel, theme.track)
            val sixth = left + (right - left) * 0.75f
            if (lit && center < sixth.toInt()) fullyLit++
        }
        assertEquals(6, fullyLit)
    }

    private fun colorDistance(a: Int, b: Int): Int {
        val dr = ((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)
        val dg = ((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)
        val db = (a and 0xFF) - (b and 0xFF)
        return dr * dr + dg * dg + db * db
    }

    @Test
    fun `overview item logo actions target item_logo for every layout mode`() {
        val many = (1..4).map { index -> WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index) }
        listOf(
            WidgetTier.Grid4 to 300,
            WidgetTier.Card to 148,
            WidgetTier.Strip to 300,
            WidgetTier.Micro to 70,
        ).forEach { (tier, width) ->
            val request = buildRequest(WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
                .copy(snapshot = WidgetTestFixtures.snapshot(many))
            val actions = rvActions(WidgetRenderer.render(request))
            val itemLogoTargets = actions.filter { it.viewId == R.id.item_logo }
            assertTrue(
                "tier $tier: overview must bind logo to R.id.item_logo (${itemLogoTargets.map { it.method }})",
                itemLogoTargets.any { it.method == "setImageViewBitmap" },
            )
            assertTrue(itemLogoTargets.any { it.method == "setViewVisibility" })
            assertTrue(itemLogoTargets.any { it.method == "setContentDescription" })
            assertTrue("tier $tier: overview must not target R.id.logo", actions.none { it.viewId == R.id.logo })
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
            val logoViews = collectVisibleViews(root).filter { it.id == R.id.item_logo }
            assertEquals("tier $tier: every overview item must render its logo", 2, logoViews.size)
            logoViews.forEach { logo ->
                assertEquals("tier $tier: logo must be VISIBLE", View.VISIBLE, logo.visibility)
                assertTrue(
                    "tier $tier: logo must have a bitmap",
                    (logo as ImageView).drawable != null,
                )
                assertEquals("tier $tier: logo description", "供应商图标", logo.contentDescription?.toString())
            }
        }
    }

    @Test
    fun `overview no header line and no dots view ids remain`() {
        WidgetTier.entries.forEach { tier ->
            val root = inflate(buildRequest(WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
            val allIds = collectIds(root)
            assertTrue("overview $tier should not draw header line", allIds.none { it == "header_line" })
            assertTrue("overview $tier should not draw single-credential dots", allIds.none { it.contains("_dots") })
            // 1×1 Micro 兜底（宽 < 110dp，非生产尺寸）省去表头，高度全部留给条目。
            if (tier != WidgetTier.Micro) {
                assertTrue("overview $tier missing overview title", collectTexts(root).any { it == "总览" })
            }
        }
    }

    @Test
    fun `overview sorts credentials by risk first`() {
        val normal = WidgetTestFixtures.windowsCredential(name = "普通", sortOrder = 0)
        val critical = WidgetTestFixtures.windowsCredential(
            name = "严重",
            metrics = listOf(
                WidgetTestFixtures.progress("five-hour", "5 小时", 96, health = UsageMetricHealthState.Critical),
            ),
            sortOrder = 5,
        )
        val warning = WidgetTestFixtures.windowsCredential(
            name = "警告",
            metrics = listOf(
                WidgetTestFixtures.progress("five-hour", "5 小时", 82, health = UsageMetricHealthState.Warning),
            ),
            sortOrder = 3,
        )
        val req = buildRequest(WidgetKind.Overview, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
            .copy(snapshot = WidgetTestFixtures.snapshot(listOf(normal, warning, critical)))
        val root = inflate(req)
        val aliases = collectVisibleViews(root)
            .filter { it.id == R.id.item_alias }
            .map { (it as TextView).text.toString() }
        assertEquals(listOf("严重", "警告", "普通"), aliases)
        assertEquals("3 项", text(root, R.id.overview_count))
    }

    // ------------------------------------------------------------------ helpers

    private fun viewName(v: View): String = runCatching { v.resources.getResourceEntryName(v.id) }.getOrDefault("view#${v.id}")

    private fun visibleTop(root: View, target: View): Int {
        var top = 0
        var cur: View? = target
        while (cur != null && cur !== root) {
            val parent = cur.parent as? View
            top += cur.top
            cur = parent
        }
        return top
    }

    /** 按视图树顺序收集周期数字文本（主排 + 次排，跳过别名与倒计时等）。 */
    private fun periodTextsInOrder(root: View): List<String> {
        val result = mutableListOf<String>()
        val percent = Regex("^\\d+%$|^—$")
        collectVisibleViews(root).forEach { view ->
            if (view is TextView && view.id != R.id.alias && view.id != R.id.row_reset && view.id != R.id.foot &&
                view.id != R.id.state_text
            ) {
                val t = view.text.toString()
                if (percent.matches(t)) result += t
            }
        }
        return result
    }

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

    private fun collectTexts(root: View): List<String> =
        collectTextViews(root).map { it.text.toString() }

    private fun collectTextViews(root: View): List<TextView> =
        collectVisibleViews(root).filterIsInstance<TextView>()

    private fun collectVisibleViews(root: View): List<View> {
        val result = mutableListOf<View>()
        fun walk(view: View) {
            if (view.visibility != View.VISIBLE) return
            result += view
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

    // ------------------------------------------------------------------ screenshots

    @Test
    fun `generate screenshot matrix`() {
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
                            val widthPx = (req.widthDp * density).toInt()
                            val heightPx = (req.heightDp * density).toInt()
                            val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(bitmap)
                            canvas.drawColor(if (dark) 0xFF20242C.toInt() else 0xFFD7DDE8.toInt())
                            view.draw(canvas)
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

        // 试用反馈专项场景截图：全量总览压缩、周期顺序、缩尺寸五连档。
        val many = (1..8).map { index -> WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index) }
        listOf(300, 200, 148, 130, 110).forEach { height ->
            listOf(false, true).forEach { dark ->
                val req = buildRequest(
                    WidgetKind.Overview, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal,
                    widthDp = 300, heightDp = height,
                ).copy(snapshot = WidgetTestFixtures.snapshot(many))
                writeScenario(req, "scenario_overview_8items_h${height}_${if (dark) "dark" else "light"}.png")
            }
        }
        listOf(1, 2, 4, 6, 8).forEach { count ->
            val req = buildRequest(WidgetKind.Overview, WidgetTier.Grid4, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
                .copy(snapshot = WidgetTestFixtures.snapshot(many.take(count)))
            writeScenario(req, "scenario_overview_${count}items_grid4.png")
        }
        val volc = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Volcengine, name = "火山方舟 · 团队主 Key"),
            listOf(
                WidgetTestFixtures.progress("monthly", "近一月用量", 96, health = UsageMetricHealthState.Critical),
                WidgetTestFixtures.progress("weekly", "近一周用量", 41, health = UsageMetricHealthState.Warning),
                WidgetTestFixtures.progress("fiveHour", "近 5 小时用量", 22, health = UsageMetricHealthState.Normal),
            ),
        )
        WidgetTier.entries.forEach { tier ->
            val req = buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
                .copy(
                    config = WidgetConfig(credentialId = java.util.UUID.fromString(volc.id)),
                    snapshot = WidgetTestFixtures.snapshot(listOf(volc)),
                )
            writeScenario(req, "scenario_credential_shrink_${tier.name.lowercase()}_order.png")
        }
        val shuffle = listOf(
            WidgetTestFixtures.windowsCredential(name = "5h+周+月 风险乱序", sortOrder = 0).let { c ->
                WidgetTestFixtures.snapCredential(
                    WidgetTestFixtures.credential(ProviderId.Volcengine, name = c.name),
                    listOf(
                        WidgetTestFixtures.progress("monthly", "近一月用量", 96, health = UsageMetricHealthState.Critical),
                        WidgetTestFixtures.progress("weekly", "近一周用量", 41, health = UsageMetricHealthState.Warning),
                        WidgetTestFixtures.progress("fiveHour", "近 5 小时用量", 22),
                    ),
                )
            },
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ProviderId.Xiaomi, name = "周+月"),
                listOf(
                    WidgetTestFixtures.progress("monthly", "月", 73, health = UsageMetricHealthState.Critical),
                    WidgetTestFixtures.progress("weekly", "周", 41),
                ),
            ),
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ProviderId.OpenDesign, name = "加油+自定义"),
                listOf(
                    WidgetTestFixtures.progress("period-2592000", "30 天用量", 73),
                    WidgetTestFixtures.progress("bonus-bonus", "加油包额度", 12),
                ),
            ),
        )
        WidgetTier.entries.forEach { tier ->
            val req = buildRequest(WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
                .copy(snapshot = WidgetTestFixtures.snapshot(shuffle))
            writeScenario(req, "scenario_overview_order_${tier.name.lowercase()}.png")
        }
    }

    private fun writeScenario(req: WidgetRenderRequest, fileName: String) {
        val view = inflate(req)
        val density = view.resources.displayMetrics.density
        val widthPx = (req.widthDp * density).toInt()
        val heightPx = (req.heightDp * density).toInt()
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(if (req.theme.dark) 0xFF20242C.toInt() else 0xFFD7DDE8.toInt())
        view.draw(canvas)
        val file = File(outputDir, fileName)
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        assertTrue("scenario $fileName written", file.length() > 0)
    }
}
