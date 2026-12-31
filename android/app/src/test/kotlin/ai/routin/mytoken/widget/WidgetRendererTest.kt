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
import kotlin.math.ceil
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        barStyle: WidgetSizePolicy.CredentialBarStyle = WidgetSizePolicy.CREDENTIAL_BAR_STYLE_DEFAULT,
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
            credentialBarStyle = barStyle,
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
    fun `signal grid progress bar description matches bar style`() {
        // 第三轮默认 = 粗 12 段刻度：无障碍文案「已用 22%，12 格中亮 2 格」（22% × 12 = 2.64 → 亮 2 格 + 部分第 3 格）。
        val segmented = inflate(buildRequest(WidgetKind.Credential, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
        val seg = findById(segmented, R.id.row_dots)
        assertNotNull(seg)
        assertEquals("已用 22%，12 格中亮 2 格", seg!!.contentDescription?.toString())
        // 主排进度图宽度 = 卡片内容宽（只随卡片宽度缩放），非硬编码。
        val segBitmap = (seg as ImageView).drawable as? android.graphics.drawable.BitmapDrawable
        assertNotNull(segBitmap)
        val density = segmented.resources.displayMetrics.density
        assertEquals((WidgetSizePolicy.credentialMainDotsWidthDp(WidgetTier.Grid2, 300) * density).toInt(), segBitmap!!.bitmap.width)
        assertEquals((WidgetSizePolicy.CREDENTIAL_MAIN_BAR_HEIGHT_DP * density).toInt(), segBitmap.bitmap.height)
        // 连续粗条样式仍可通过 credentialBarStyle 显式选择：无障碍文案「已用 22%」。
        val continuous = inflate(
            buildRequest(
                WidgetKind.Credential, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal,
                barStyle = WidgetSizePolicy.CredentialBarStyle.Continuous,
            ),
        )
        val bar = findById(continuous, R.id.row_dots)
        assertEquals("已用 22%", bar!!.contentDescription?.toString())
        val bitmap = (bar as ImageView).drawable as? android.graphics.drawable.BitmapDrawable
        assertNotNull(bitmap)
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
                val heightDp = if (tier == WidgetTier.Strip) 110 else tier.designHeightDp
                val req = buildRequest(
                    WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal,
                    heightDp = heightDp,
                ).copy(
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
        assertEquals((WidgetSizePolicy.MICRO_BAR_WIDTH_DP * density).toInt(), (dots.drawable as android.graphics.drawable.BitmapDrawable).bitmap.width)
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
                        if (w >= 280 && h >= 110 && plan.profile != OverviewProfile.Dense) {
                            // stack/stack2/tall 的可读下限：alias ≥ 9dp、主 % ≥ 10dp（方向 F 规格）。
                            assertTrue("plan $count ${w}x$h fs=$fs alias=${plan.aliasDp}", plan.aliasDp >= 9f - 0.01f)
                            assertTrue("plan $count ${w}x$h fs=$fs lead=${plan.leadDp}", plan.leadDp >= 10f - 0.01f)
                        }
                        assertTrue("plan $count ${w}x$h fs=$fs barCells", plan.barCells in 4..12)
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
    fun `overview period order is lead then chips and uses coarse segment rail`() {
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
        // 主周期 = 规范化顺序第 1 个（5h）；第 2/3 个周期作 chip 按序排在其左（从左到右 5h → 周 → 月）。
        assertEquals("22%", text(root, R.id.item_lead))
        assertEquals("41%", text(root, R.id.item_chip_1_pct))
        assertEquals("96%", text(root, R.id.item_chip_2_pct))
        // 一行一条满宽粗刻度（不再是每周期一个小格）。
        val bar = findById(root, R.id.item_bar) as ImageView
        val desc = bar.contentDescription?.toString().orEmpty()
        assertTrue("overview bar description must be 12-segment: $desc", desc.contains("12 格中亮"))
        assertTrue("overview bar uses tick bitmap", bar.drawable is android.graphics.drawable.BitmapDrawable)
        // 告警色：96% critical、41% warning、22% ink。
        val theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false)
        assertEquals(theme.critical, (findById(root, R.id.item_chip_2_pct) as TextView).currentTextColor)
        assertEquals(theme.warning, (findById(root, R.id.item_chip_1_pct) as TextView).currentTextColor)
        assertEquals(theme.ink, (findById(root, R.id.item_lead) as TextView).currentTextColor)
        // 周期 icon 与 % 成对，且不出现续期倒计时文本。
        assertEquals(View.VISIBLE, findById(root, R.id.item_chip_1_icon)?.visibility)
        assertTrue(collectTexts(root).none { it.contains("后") || it.contains("剩") })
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
        val bar = collectVisibleViews(root).first { it.id == R.id.item_bar } as ImageView
        val bitmap = (bar.drawable as android.graphics.drawable.BitmapDrawable).bitmap
        val theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false)
        val width = bitmap.width
        val height = bitmap.height
        // 50% = 6 格全亮 + 第 7 格部分亮（0.08 阈值内）。逐格中心像素判断亮/轨道。
        val cells = WidgetSizePolicy.OVERVIEW_BAR_CELLS
        val density = root.resources.displayMetrics.density
        val gapPx = OverviewSpec.BAR_SEGMENT_GAP * density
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

    // ------------------------------------------------------------------ round 2 feedback tests

    private fun boundsOf(root: View, target: View): Bounds {
        var left = 0
        var top = 0
        var cur: View? = target
        while (cur != null && cur !== root) {
            left += cur.left
            top += cur.top
            cur = cur.parent as? View
        }
        return Bounds(left, top, left + target.width, top + target.height)
    }

    private fun intersects(a: Bounds, b: Bounds): Boolean =
        a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /** 断言同一父容器内所有可见子视图的水平区间互不重叠（百分比不得被挤出/覆盖）。 */
    private fun assertNoHorizontalOverlap(root: View, label: String) {
        fun walk(v: View) {
            if (v is ViewGroup) {
                // 44×44 刷新热区是透明容器，允许叠在内容之上（只检查其可见图标是否与文字重叠）。
                val children = (0 until v.childCount).map { v.getChildAt(it) }
                    .filter { it.visibility == View.VISIBLE && it.width > 0 && it.id != R.id.refresh_hotspot }
                for (i in children.indices) {
                    for (j in i + 1 until children.size) {
                        val a = boundsOf(root, children[i])
                        val b = boundsOf(root, children[j])
                        assertTrue(
                            "$label: ${viewName(children[i])} $a overlaps ${viewName(children[j])} $b",
                            !intersects(a, b),
                        )
                    }
                }
                children.forEach { walk(it) }
            }
        }
        walk(root)
    }

    private fun assertNoTextClipping(root: View, label: String) {
        collectTextViews(root).forEach { tv ->
            val text = tv.text?.toString().orEmpty()
            if (text.isEmpty()) return@forEach
            val layout = tv.layout ?: return@forEach
            if (tv.visibility != View.VISIBLE) return@forEach
            // 百分比数字/短名/倒计时不得被省略；长别名允许单行省略。
            val isPercent = Regex("^\\d+%$|^—$").matches(text)
            if (isPercent) {
                // getEllipsisCount 对 "100%"（无空格单 run）在 Robolectric 原生字体下恒为 0，需用实际行宽判定是否被截断。
                val lineWidth = layout.getLineRight(0) - layout.getLineLeft(0)
                assertTrue(
                    "$label: percent '$text' must not be clipped (line=${lineWidth.toInt()} > view=${tv.width})",
                    lineWidth <= tv.width + 2,
                )
            }
            if (!tv.isEllipsized()) {
                val width = layout.getLineRight(0) - layout.getLineLeft(0)
                assertTrue("$label: text '$text' wider than view (${width.toInt()} > ${tv.width})", width <= tv.width + 2)
            }
            // 文本视图宽度 0 即被完全挤压（仅允许长别名在极窄条目如 1×1 Micro 中让位给右侧金额）；
            // 百分比/金额/状态文本不得被挤压为 0。
            if (tv.width == 0) {
                assertTrue("$label: non-alias text '$text' has zero width (${viewName(tv)})", tv.id == R.id.alias || tv.id == R.id.item_alias)
            }
        }
    }

    /** 卡片内容区必须全部落在 data_wrap 内（win_block 不被 weight 容器压缩/裁切），且进度条保持预期粗度。 */
    private fun assertCredentialContentFits(root: View, tier: WidgetTier, label: String) {
        val dataWrap = findById(root, R.id.data_wrap) ?: return
        val wrapBounds = boundsOf(root, dataWrap)
        collectVisibleViews(root).filter { it.id == R.id.win_block || it.id == R.id.balance_block || it.id == R.id.values_block || it.id == R.id.state_block }
            .forEach { block ->
                val b = boundsOf(root, block)
                assertTrue("$label: block ${viewName(block)} bottom=${b.bottom} exceeds data_wrap bottom=${wrapBounds.bottom}", b.bottom <= wrapBounds.bottom + 2)
                assertTrue("$label: block ${viewName(block)} top=${b.top} above data_wrap top=${wrapBounds.top}", b.top >= wrapBounds.top - 2)
            }
        val win = findById(root, R.id.win_block)
        if (win != null && win.visibility == View.VISIBLE) {
            val winBounds = boundsOf(root, win)
            val rowDots = findById(root, R.id.row_dots)
            if (rowDots != null && rowDots.visibility == View.VISIBLE) {
                val bar = boundsOf(root, rowDots)
                assertTrue("$label: main bar bottom=${bar.bottom} exceeds win_block bottom=${winBounds.bottom}", bar.bottom <= winBounds.bottom + 2)
                val expected = (WidgetSizePolicy.CREDENTIAL_MAIN_BAR_HEIGHT_DP * root.resources.displayMetrics.density).toInt()
                assertEquals("$label: main bar view height kept (not squashed)", expected, rowDots.height)
            }
            // 次排各格与主排同质感：条高保持 6dp，不越出 win_block。
            collectVisibleViews(root).filter { it.id == R.id.row_dots && it !== rowDots }.forEach { dots ->
                val expected = (WidgetSizePolicy.CREDENTIAL_SECONDARY_BAR_HEIGHT_DP * root.resources.displayMetrics.density).toInt()
                assertEquals("$label: secondary bar view height kept", expected, dots.height)
                assertTrue("$label: secondary bar bottom exceeds win_block", boundsOf(root, dots).bottom <= winBounds.bottom + 2)
            }
        }
    }

    private fun richCredentials(): List<WidgetSnapshotCredential> {
        val critical = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Volcengine, name = "火山方舟华东生产环境团队主账号", sortOrder = 0),
            listOf(
                WidgetTestFixtures.progress("five-hour", "5 小时用量", 100, health = UsageMetricHealthState.Critical),
                WidgetTestFixtures.progress("weekly", "每周用量", 82, health = UsageMetricHealthState.Warning),
                WidgetTestFixtures.progress("monthly", "每月用量", 96, health = UsageMetricHealthState.Critical),
            ),
        )
        val balanceLong = WidgetTestFixtures.balanceCredential(
            name = "DeepSeek 企业预付",
            total = "1234567.89",
            toppedUp = "1000000.00",
            granted = "234567.89",
        )
        val points = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Grsai, name = "Grsai 设计团队主账号", sortOrder = 2),
            listOf(
                WidgetTestFixtures.balance("3800", currency = "积分", label = "剩余积分"),
                WidgetTestFixtures.valueMetric("key-remaining", "本 Key 剩余积分", "1200", currency = "积分"),
            ),
        )
        val values = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.NewAPI, name = "New API · 自建", sortOrder = 3),
            listOf(
                WidgetTestFixtures.valueMetric("today", "今日", "12.30"),
                WidgetTestFixtures.valueMetric("day24", "24h", "45.60"),
                WidgetTestFixtures.valueMetric("d7", "7d", "210.00"),
                WidgetTestFixtures.valueMetric("d30", "30d", "880.00"),
            ),
        )
        return listOf(critical, balanceLong, points, values, WidgetTestFixtures.windowsCredential(sortOrder = 4))
    }

    @Test
    fun `credential enlarged logo alias and thick progress bars with no overlap across tiers states and fonts`() {
        val density = context.resources.displayMetrics.density
        val sizes = listOf(
            WidgetTier.Micro to (70 to 70),
            WidgetTier.Strip to (300 to 80),
            WidgetTier.Strip to (300 to 110),
            WidgetTier.Strip to (300 to 120),
            WidgetTier.Card to (148 to 148),
            WidgetTier.Card to (110 to 110),
            WidgetTier.Grid2 to (300 to 148),
            WidgetTier.Grid2 to (300 to 130),
            WidgetTier.Grid4 to (300 to 200),
            WidgetTier.Grid4 to (300 to 300),
        )
        val styles = WidgetSizePolicy.CredentialBarStyle.entries
        styles.forEach { style ->
            sizes.forEach { (tier, wh) ->
                listOf(1f, 1.3f, 2.0f).forEach { scale ->
                    listOf(false, true).forEach { dark ->
                        val base = buildRequest(
                            WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal,
                            fontScale = scale, widthDp = wh.first, heightDp = wh.second, barStyle = style,
                        )
                        richCredentials().forEachIndexed { index, cred ->
                            val req = base.copy(
                                config = WidgetConfig(credentialId = java.util.UUID.fromString(cred.id)),
                                snapshot = WidgetTestFixtures.snapshot(listOf(cred)),
                            )
                            val root = inflate(req)
                            val label = "$style ${cred.name} $tier ${wh.first}x${wh.second} fs=$scale dark=$dark"
                            assertNoOverflow(root, tier, label, widthDp = wh.first, heightDp = wh.second)
                            assertNoHorizontalOverlap(root, label)
                            assertNoTextClipping(root, label)
                            assertCredentialContentFits(root, tier, label)
                            // logo 放大：非 Micro 24dp、Micro 16dp（视图与位图一致）。
                            val logo = findById(root, R.id.logo)!!
                            val expectedLogo = (if (tier == WidgetTier.Micro) WidgetSizePolicy.MICRO_LOGO_DP else WidgetSizePolicy.CREDENTIAL_LOGO_DP) * density
                            assertEquals("$label: logo width", expectedLogo.toInt(), logo.width)
                            assertEquals("$label: logo height", expectedLogo.toInt(), logo.height)
                            // 别名放大：14.5sp（Micro 9.5sp），加粗（semibold/bold）。
                            val alias = findById(root, R.id.alias) as TextView
                            val expectedAlias = if (tier == WidgetTier.Micro) WidgetSizePolicy.MICRO_ALIAS_SP else WidgetSizePolicy.CREDENTIAL_ALIAS_SP * WidgetSizePolicy.effectiveTextScale(scale)
                            assertEquals("$label: alias text size", expectedAlias, alias.textSize / density, 0.25f)
                            assertTrue("$label: alias is bold/semibold", alias.typeface?.isBold == true)
                            // 刷新热区仍 44×44dp。
                            val hotspot = findById(root, R.id.refresh_hotspot)!!
                            assertEquals("$label: refresh hotspot 44dp", (44 * density).toInt(), hotspot.width)
                            assertEquals("$label: refresh hotspot 44dp", (44 * density).toInt(), hotspot.height)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `credential progress bars are thick continuous or thick segmented`() {
        val density = context.resources.displayMetrics.density
        // 第三轮：默认样式 = 窄格自适应粗刻度 SegmentedAdaptive（宽排 12/10 格、窄排减格保持粗刻度）。
        assertEquals(WidgetSizePolicy.CredentialBarStyle.SegmentedAdaptive, WidgetSizePolicy.CREDENTIAL_BAR_STYLE_DEFAULT)
        val sizes = listOf(
            Triple(WidgetTier.Grid2, 300, 148),
            Triple(WidgetTier.Grid4, 300, 300),
            Triple(WidgetTier.Strip, 300, 110),
            Triple(WidgetTier.Card, 148, 148),
            Triple(WidgetTier.Card, 110, 110),
            Triple(WidgetTier.Micro, 70, 70),
        )
        sizes.forEach { (tier, width, height) ->
            val normal = inflate(
                buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal, widthDp = width, heightDp = height),
            )
            val theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false)
            val main = findById(normal, R.id.row_dots) ?: findById(normal, R.id.micro_dots)!!
            val expectedBarDp = if (tier == WidgetTier.Micro) WidgetSizePolicy.MICRO_BAR_HEIGHT_DP else WidgetSizePolicy.CREDENTIAL_MAIN_BAR_HEIGHT_DP
            assertEquals("$tier main bar view height", expectedBarDp * density, main.height.toFloat(), 1f)
            val mainBitmap = (main as ImageView).drawable as android.graphics.drawable.BitmapDrawable
            val label = "$tier ${width}dp"
            // 默认（SegmentedAdaptive）主排：Grid/Strip/Card（含最小宽 110dp）12 段、Micro 8 段粗刻度（默认不再退化连续条）。
            val expectedMainCells = if (tier == WidgetTier.Micro) 8 else 12
            assertEquals("$label default main is segmented ticks", expectedMainCells, segmentedCells(main.contentDescription?.toString()))
            val mainSpec = WidgetSizePolicy.credentialMainBarSpec(WidgetSizePolicy.CredentialBarStyle.SegmentedAdaptive, tier, width)
            assertTrue("$label default main spec segmented", mainSpec.segmented)
            assertEquals("$label default main spec cells", expectedMainCells, mainSpec.cells)
            assertSegmentedGaps(label + " main", mainBitmap.bitmap, mainSpec, theme, density)
            // 条高（绘制像素）保持粗度：主 8dp → 16px @xhdpi，Micro 6dp → 12px。
            // 刻度条取首格中心列（避免取到格间隙的 surface 底色）统计绘制厚度。
            val sampleX = if (mainSpec.segmented) {
                ((mainBitmap.bitmap.width - mainSpec.gapDp * density * (mainSpec.cells - 1)) / mainSpec.cells / 2).toInt().coerceIn(0, mainBitmap.bitmap.width - 1)
            } else {
                mainBitmap.bitmap.width / 2
            }
            var painted = 0
            for (y in 0 until mainBitmap.bitmap.height) {
                val px = mainBitmap.bitmap.getPixel(sampleX, y)
                // 刻度条首格可能已亮（填充/告警色）或未亮（track），均与 surface 底色不同。
                if (colorDistance(px, theme.surface) > 24) painted++
            }
            assertEquals("$label main bar painted thickness px", (expectedBarDp * density).toInt(), painted)
            // 次排：6dp 粗条；默认样式全部为粗刻度——Grid/Strip 132dp → 12 格(1.5dp 格距，9.63dp/格)，
            // Card 2×2 次排 56dp → 9 格(1dp 格距，5.33dp/格)，Card 最小宽 110dp 次排 37dp → 6 格(1dp 格距，5.33dp/格)。
            if (tier == WidgetTier.Card || tier == WidgetTier.Grid2 || tier == WidgetTier.Grid4) {
                val expectedSecCells = when {
                    tier == WidgetTier.Card && width == 148 -> 9
                    tier == WidgetTier.Card && width == 110 -> 6
                    else -> 12
                }
                val expectedSecGap = if (tier == WidgetTier.Card) 1f else 1.5f
                val secondary = collectVisibleViews(normal).filter { it.id == R.id.row_dots && it !== main }
                assertEquals("$label secondary bars", 2, secondary.size)
                secondary.forEach { bar ->
                    assertEquals("$label secondary bar view height", (WidgetSizePolicy.CREDENTIAL_SECONDARY_BAR_HEIGHT_DP * density).toInt(), bar.height)
                    val spec = WidgetSizePolicy.credentialSecondaryBarSpec(WidgetSizePolicy.CredentialBarStyle.SegmentedAdaptive, tier, width)
                    assertEquals("$label default secondary cells", expectedSecCells, spec.cells)
                    assertEquals("$label default secondary gap", expectedSecGap, spec.gapDp, 0.001f)
                    assertEquals("$label secondary announces actual cells", expectedSecCells, segmentedCells(bar.contentDescription?.toString()))
                    val bitmap = (bar as ImageView).drawable as android.graphics.drawable.BitmapDrawable
                    assertSegmentedGaps(label + " secondary", bitmap.bitmap, spec, theme, density)
                }
            }
            // 显式 Continuous 样式：整段填充无间隙（旧行为保留供对比）。
            val contRoot = inflate(
                buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal, widthDp = width, heightDp = height, barStyle = WidgetSizePolicy.CredentialBarStyle.Continuous),
            )
            val contBar = findById(contRoot, R.id.row_dots) ?: findById(contRoot, R.id.micro_dots)!!
            assertEquals("$label continuous description", "已用 22%", contBar.contentDescription?.toString())
            val contBitmap = (contBar as ImageView).drawable as android.graphics.drawable.BitmapDrawable
            val cy = contBitmap.bitmap.height / 2
            val w = contBitmap.bitmap.width
            val midFill = contBitmap.bitmap.getPixel((w * 0.15f).toInt(), cy)
            assertTrue("$label continuous fill has no gap", colorDistance(midFill, theme.fill) < 40)
        }
    }

    /** 无障碍文案「已用 X%，N 格中亮 M 格」解析 N；非刻度返回 -1。 */
    private fun segmentedCells(description: String?): Int {
        val desc = description.orEmpty()
        if (!desc.contains("格中亮")) return -1
        return Regex("(\\d+) 格中亮").find(desc)?.groupValues?.get(1)?.toInt() ?: -1
    }

    /** 位图实测：按 spec 计算格宽/格距，断言每道间隙中心是 surface 底色且 12 格中心为 track/填充色。 */
    private fun assertSegmentedGaps(label: String, bitmap: Bitmap, spec: WidgetSizePolicy.CredentialBarSpec, theme: WidgetVisualTheme, density: Float) {
        val gapPx = spec.gapDp * density
        val cellPx = (bitmap.width - gapPx * (spec.cells - 1)) / spec.cells
        val cy = bitmap.height / 2
        var gaps = 0
        for (i in 0 until spec.cells - 1) {
            val gapX = ((i + 1) * cellPx + i * gapPx + gapPx / 2f).toInt().coerceIn(0, bitmap.width - 1)
            val px = bitmap.getPixel(gapX, cy)
            if (colorDistance(px, theme.surface) <= 24) gaps++
        }
        assertTrue("$label visible surface gaps ($gaps/${spec.cells - 1})", gaps >= spec.cells - 1 - 1)
        // 每格中心必须是 track（未亮）或填充/告警色（已亮），即真实刻度块而非空槽。
        for (i in 0 until spec.cells) {
            val cx = (i * (cellPx + gapPx) + cellPx / 2f).toInt().coerceIn(0, bitmap.width - 1)
            val px = bitmap.getPixel(cx, cy)
            val isTrack = colorDistance(px, theme.track) <= 24
            val isLit = colorDistance(px, theme.fill) <= 60 || colorDistance(px, theme.warning) <= 80 || colorDistance(px, theme.critical) <= 80
            assertTrue("$label cell $i center must be track or lit (px=${Integer.toHexString(px)})", isTrack || isLit)
        }
    }

    @Test
    fun `overview items follow direction F spacing equal widths and planned outer margins`() {
        val density = context.resources.displayMetrics.density
        val many = (1..8).map { index -> WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index) }
        val snapshot = WidgetTestFixtures.snapshot(many)
        data class Case(val width: Int, val height: Int, val scale: Float)
        val cases = listOf(
            Case(300, 300, 1f), Case(300, 300, 1.3f), Case(300, 300, 2f),
            Case(300, 200, 1f), Case(300, 200, 1.3f),
            Case(300, 148, 1f), Case(300, 130, 1f), Case(300, 110, 1f), Case(300, 110, 1.3f), Case(300, 110, 2f),
            Case(148, 148, 1f), Case(110, 110, 1f), Case(70, 70, 1f),
        )
        cases.forEach { (w, h, scale) ->
            val tier = WidgetSizePolicy.tierFor(w, h, WidgetKind.Overview)
            val req = buildRequest(
                WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal,
                fontScale = scale, widthDp = w, heightDp = h,
            ).copy(snapshot = snapshot)
            // 与真实渲染同一套求解（内容感知，8 项 windows 默认内容与默认富样例档位可能不同）。
            val plan = WidgetRenderer.overviewPlanFor(req)
            val label = "overview 8 ${w}x$h fs=$scale ${plan.profile}"
            // 左右外边距对称（F 规格：轨道 14 / 兜底 12(窄 4)），顶/底按 plan 的 12/10（紧凑 10/8 或 5/5）。
            assertEquals("$label padLeft=padRight", plan.padStartDp, plan.padEndDp)
            assertTrue("$label padStart ${plan.padStartDp}", plan.padStartDp in 4..14)
            // 行距 / 列距：轨道 3 / 8；兜底 4 / 6（窄 3）。
            if (plan.profile == OverviewProfile.Stack || plan.profile == OverviewProfile.Stack2) {
                assertEquals("$label rail row gap", 3, plan.rowGapDp)
                assertEquals("$label rail col gap", 8, plan.columnGapDp)
                assertTrue("$label rail bar gap ${plan.barGapDp}", plan.barGapDp == 2f || plan.barGapDp == 1f)
                assertTrue("$label rail bar height ${plan.barHeightDp}", plan.barHeightDp == 5f || plan.barHeightDp == 4f)
            } else {
                assertEquals("$label dense row gap", 4, plan.rowGapDp)
            }
            if (w >= 110) {
                assertTrue("$label header gap ≥ 4", plan.headerGapDp >= 4)
                assertTrue("$label has header", plan.hasHeader)
            } else {
                assertFalse("$label narrow has no header", plan.hasHeader)
            }
            val root = inflate(req)
            assertNoOverflow(root, tier, label, widthDp = w, heightDp = h)
            assertNoHorizontalOverlap(root, label)
            val content = findById(root, R.id.widget_content)!!
            val contentBounds = boundsOf(root, content)
            val visible = collectVisibleViews(root)
            val items = visible.filter { it.id == R.id.overview_item_root }
            assertEquals("$label all 8 items", 8, items.size)
            val itemBounds = items.map { boundsOf(root, it) }.sortedWith(compareBy({ it.top }, { it.left }))
            val firstRowTop = itemBounds.minOf { it.top }
            val lastRowBottom = itemBounds.maxOf { it.bottom }
            val leftEdge = itemBounds.minOf { it.left }
            val rightEdge = itemBounds.maxOf { it.right }
            val header = findById(root, R.id.header)?.takeIf { it.visibility == View.VISIBLE }
            assertEquals("$label content left pad", plan.padStartDp * density, leftEdge.toFloat(), 1f)
            assertEquals("$label content right pad", plan.padEndDp * density, (w * density - rightEdge).toFloat(), 1f)
            assertTrue("$label content inside card", itemBounds.all { it.left >= contentBounds.left && it.right <= contentBounds.right })
            if (header != null) {
                val headerBounds = boundsOf(root, header)
                assertEquals("$label top pad", plan.padTopDp * density, headerBounds.top.toFloat(), 1f)
                val gap = firstRowTop - headerBounds.bottom
                assertTrue("$label header gap ${gap}px ≥ ${plan.headerGapDp}dp", gap >= plan.headerGapDp * density - 1.5f)
                assertTrue("$label content bottom inside card", (h * density - lastRowBottom) >= plan.padBottomDp * density - 1)
            } else {
                assertEquals("$label narrow top pad", plan.padTopDp * density, firstRowTop.toFloat(), 1f)
            }
            // 行间空隙 = 行距（同一列上下两项之间的空隙按计划的行距）。
            val rows = itemBounds.groupBy { it.top }
            val rowTops = rows.keys.sorted()
            if (rowTops.size >= 2) {
                for (i in 0 until rowTops.size - 1) {
                    val rowBottom = rows.getValue(rowTops[i]).maxOf { it.bottom }
                    val gap = rowTops[i + 1] - rowBottom
                    assertTrue("$label row gap $gap px < rowGapDp=${plan.rowGapDp}", gap >= plan.rowGapDp * density - 1)
                }
            }
            // 列间距 = 列距（同一行相邻列之间的空隙）。
            rows.values.forEach { row ->
                val sorted = row.sortedBy { it.left }
                for (i in 0 until sorted.size - 1) {
                    val gap = sorted[i + 1].left - sorted[i].right
                    assertTrue("$label column gap $gap px < columnGapDp=${plan.columnGapDp}", gap >= plan.columnGapDp * density - 1)
                }
            }
            // 同一列条目宽度严格相等（列宽一致）。
            if (rows.values.any { it.size > 1 }) {
                val widths = itemBounds.map { it.right - it.left }
                assertTrue("$label equal column widths (Δ=${widths.max() - widths.min()}px)", widths.max() - widths.min() <= 1)
            }
        }
    }

    @Test
    fun `overview all eight items fit at real minimum height across fonts`() {
        val many = (1..8).map { index -> WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index) }
        val snapshot = WidgetTestFixtures.snapshot(many)
        listOf(300, 200, 148, 130, 110).forEach { height ->
            listOf(1f, 1.3f, 2.0f).forEach { scale ->
                val req = buildRequest(
                    WidgetKind.Overview, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, false,
                    WidgetDisplayState.Normal, fontScale = scale, widthDp = 300, heightDp = height,
                ).copy(snapshot = snapshot)
                val root = inflate(req)
                val label = "overview 8 h=$height fs=$scale"
                assertEquals("$label shows all 8 items", 8, collectVisibleViews(root).count { it.id == R.id.overview_item_root })
                assertNoOverflow(root, WidgetTier.Grid2, label, widthDp = 300, heightDp = height)
                assertNoHorizontalOverlap(root, label)
                assertNoTextClipping(root, label)
                // 方向 F：每个周期项一条满宽粗刻度（按 plan.barCells 格，默认 12 格）；状态/兜底项无刻度。
                val plan = WidgetRenderer.overviewPlanFor(req)
                val bars = collectVisibleViews(root).filter { it.id == R.id.item_bar }
                assertEquals("$label every windows item keeps one coarse bar (${plan.profile})", 8, bars.size)
                bars.forEach {
                    assertTrue(
                        "$label bar description uses ${plan.barCells} cells",
                        it.contentDescription?.toString()?.contains("${plan.barCells} 格中亮") == true,
                    )
                }
            }
        }
    }

    @Test
    fun `bars in segmented candidate pick continuous on too narrow cells`() {
        // 显式 PR #163 Segmented 候选：Card 次排 56dp（12 格每格 3.29dp < 5.4 阈值）自动退回连续条（仅保留作旧候选对照）。
        val legacyRoot = inflate(
            buildRequest(
                WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal,
                barStyle = WidgetSizePolicy.CredentialBarStyle.Segmented,
            ),
        )
        val legacyMain = findById(legacyRoot, R.id.row_dots)!!
        assertEquals("Card main 120dp stays segmented", "已用 22%，12 格中亮 2 格", legacyMain.contentDescription?.toString())
        val legacySecondary = collectVisibleViews(legacyRoot).filter { it.id == R.id.row_dots && it !== legacyMain }
        assertEquals(2, legacySecondary.size)
        legacySecondary.forEach {
            val desc = it.contentDescription?.toString().orEmpty()
            assertTrue("legacy Segmented Card secondary 56dp falls back continuous: $desc", desc.startsWith("已用 ") && !desc.contains("格中亮"))
        }

        // 第三轮默认（SegmentedAdaptive）：同一 Card 2×2 次排 56dp 减到 9 格（1dp 格距、每格 5.33dp），仍为粗刻度；
        // 无障碍文案按实际格数朗读「已用 22%，9 格中亮 2 格」（9 × 0.22 = 1.98 → 亮 1 格 + 第 2 格部分亮）。
        val adaptiveRoot = inflate(
            buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal),
        )
        val adaptiveMain = findById(adaptiveRoot, R.id.row_dots)!!
        assertEquals("已用 22%，12 格中亮 2 格", adaptiveMain.contentDescription?.toString())
        val adaptiveSecondary = collectVisibleViews(adaptiveRoot).filter { it.id == R.id.row_dots && it !== adaptiveMain }
        assertEquals(2, adaptiveSecondary.size)
        // 次排按视图树顺序 = 第 2、3 个周期（默认 fixture：weekly 54%、monthly 31%）：
        // 9 格：9×0.54=4.86 → 亮 4 格；9×0.31=2.79 → 亮 2 格（文案为 floor 计数）。
        assertEquals(
            listOf("已用 54%，9 格中亮 4 格", "已用 31%，9 格中亮 2 格"),
            adaptiveSecondary.map { it.contentDescription?.toString() },
        )
        // Card 最小宽 110dp 次排 37dp → 6 格（每格 5.33dp）：6×0.54=3.24 → 亮 3 格；6×0.31=1.86 → 亮 1 格。
        val minwRoot = inflate(
            buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal, widthDp = 110, heightDp = 110),
        )
        val minwMain = findById(minwRoot, R.id.row_dots)!!
        assertEquals("已用 22%，12 格中亮 2 格", minwMain.contentDescription?.toString())
        val minwSecondary = collectVisibleViews(minwRoot).filter { it.id == R.id.row_dots && it !== minwMain }
        assertEquals(
            listOf("已用 54%，6 格中亮 3 格", "已用 31%，6 格中亮 1 格"),
            minwSecondary.map { it.contentDescription?.toString() },
        )
        // Micro 50dp → 8 格（1dp 格距、5.375dp/格）：8 × 0.22 = 1.76 → 亮 1 格。
        val microRoot = inflate(buildRequest(WidgetKind.Credential, WidgetTier.Micro, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal))
        assertEquals("已用 22%，8 格中亮 1 格", findById(microRoot, R.id.micro_dots)!!.contentDescription?.toString())
    }

    @Test
    fun `narrow adaptive segments light cells proportionally across states`() {
        // 减少格数后亮格/部分亮仍按 percent 连续填充：50% 在 6 格 = 3 整格、在 9 格 = 4 整格 + 第 5 格半亮；不量化到整格 50% 亮/灭边界。
        /** 取次排第 1 格条（第 2 个周期 = weekly，使用传入 percent）或 Micro 主条。 */
        fun inspect(tier: WidgetTier, width: Int, height: Int, percent: Int, health: UsageMetricHealthState, pickSecondary: Boolean): Pair<WidgetSizePolicy.CredentialBarSpec, Bitmap> {
            val cred = WidgetTestFixtures.windowsCredential(
                name = "比例凭证",
                metrics = listOf(
                    WidgetTestFixtures.progress("five-hour", "5 小时用量", 22, health = health),
                    WidgetTestFixtures.progress("weekly", "每周用量", percent, health = health),
                    WidgetTestFixtures.progress("monthly", "每月用量", 31),
                ),
            )
            val req = buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal, widthDp = width, heightDp = height).copy(
                config = WidgetConfig(credentialId = java.util.UUID.fromString(cred.id)),
                snapshot = WidgetTestFixtures.snapshot(listOf(cred)),
            )
            val root = inflate(req)
            val main = findById(root, R.id.row_dots) ?: findById(root, R.id.micro_dots)!!
            val secondary = collectVisibleViews(root).filter { it.id == R.id.row_dots && it !== main }
            val bar = if (pickSecondary && secondary.isNotEmpty()) secondary.first() else main
            val spec = if (pickSecondary && secondary.isNotEmpty()) {
                WidgetSizePolicy.credentialSecondaryBarSpec(WidgetSizePolicy.CREDENTIAL_BAR_STYLE_DEFAULT, tier, width)
            } else {
                WidgetSizePolicy.credentialMainBarSpec(WidgetSizePolicy.CREDENTIAL_BAR_STYLE_DEFAULT, tier, width)
            }
            val bitmap = (bar as ImageView).drawable as android.graphics.drawable.BitmapDrawable
            return spec to bitmap.bitmap
        }
        fun litFraction(bitmap: Bitmap, spec: WidgetSizePolicy.CredentialBarSpec, density: Float, litColor: Int, trackColor: Int): Float {
            val gapPx = spec.gapDp * density
            val cellPx = (bitmap.width - gapPx * (spec.cells - 1)) / spec.cells
            val cy = bitmap.height / 2
            var total = 0f
            for (i in 0 until spec.cells) {
                val left = i * (cellPx + gapPx)
                val right = left + cellPx
                val mid = ((left + right) / 2f).toInt().coerceIn(0, bitmap.width - 1)
                val centerLit = colorDistance(bitmap.getPixel(mid, cy), litColor) < colorDistance(bitmap.getPixel(mid, cy), trackColor)
                when {
                    !centerLit -> { /* 0 */ }
                    else -> {
                        // 判定整格或部分亮：格子最右端（右-2px）也亮 → 整格；否则按次格与远端采样估计比例
                        val edge = (right - 2f).toInt().coerceIn(0, bitmap.width - 1)
                        val edgeLit = colorDistance(bitmap.getPixel(edge, cy), litColor) < colorDistance(bitmap.getPixel(edge, cy), trackColor)
                        if (edgeLit) total += 1f else {
                            // 找到格内填充边界：从 left 向右找首次变 track 的 x
                            var frac = 0f
                            for (x in left.toInt() until right.toInt()) {
                                if (colorDistance(bitmap.getPixel(x.coerceIn(0, bitmap.width - 1), cy), trackColor) < colorDistance(bitmap.getPixel(x.coerceIn(0, bitmap.width - 1), cy), litColor)) {
                                    frac = (x - left) / cellPx
                                    break
                                }
                            }
                            total += frac
                        }
                    }
                }
            }
            return total
        }
        val density = context.resources.displayMetrics.density
        // Card 2×2 次排 56dp → 9 格；取第二个周期（默认 fixture weekly 54%）作为副条：9 × 0.54 = 4.86 → 亮约 4.86 格。
        listOf(
            Triple(WidgetTier.Card, 148, 148),
            Triple(WidgetTier.Card, 110, 110),
        ).forEach { (tier, w, h) ->
            val (spec, bitmap) = inspect(tier, w, h, 54, UsageMetricHealthState.Normal, pickSecondary = true)
            assertTrue("${tier} ${w} secondary segmented ${spec}", spec.segmented)
            assertEquals(if (w == 148) 9 else 6, spec.cells)
            val theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false)
            val frac = litFraction(bitmap, spec, density, theme.fill, theme.track)
            val expected = spec.cells * 0.54f
            assertTrue("${tier} ${w} lit fraction $frac ≈ $expected", kotlin.math.abs(frac - expected) <= 1.1f)
            // 50% 比例连续填充：9 格 → 4.5 格（第 5 格半亮），6 格 → 3 格整亮。
            val (s50, b50) = inspect(tier, w, h, 50, UsageMetricHealthState.Normal, pickSecondary = true)
            val f50 = litFraction(b50, s50, density, theme.fill, theme.track)
            val e50 = s50.cells * 0.5f
            assertTrue("${tier} ${w} 50% lit fraction $f50 ≈ $e50", kotlin.math.abs(f50 - e50) <= 0.75f)
        }
        // Micro 8 格，主周期 22%：8 × 0.22 = 1.76 → 约 1.76 格。
        val (mSpec, mBitmap) = inspect(WidgetTier.Micro, 70, 70, 22, UsageMetricHealthState.Normal, pickSecondary = false)
        assertEquals(8, mSpec.cells)
        val mTheme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false)
        val mFrac = litFraction(mBitmap, mSpec, density, mTheme.fill, mTheme.track)
        assertTrue("micro lit fraction $mFrac ≈ 1.76", kotlin.math.abs(mFrac - 1.76f) <= 1.1f)
        // 告警色：82% warning 在 9 格 → 亮格用 warning 色（非 fill）。
        val (wSpec, wBitmap) = inspect(WidgetTier.Card, 148, 148, 82, UsageMetricHealthState.Warning, pickSecondary = true)
        val wTheme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false)
        val wFrac = litFraction(wBitmap, wSpec, density, wTheme.warning, wTheme.track)
        assertTrue("warning lit fraction $wFrac ≈ ${wSpec.cells * 0.82f}", kotlin.math.abs(wFrac - wSpec.cells * 0.82f) <= 1.1f)
    }

    @Test
    fun `overview rich content long names amounts and statuses do not overlap or overflow`() {
        val many = (1..4).map { index -> WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index) }
        val items = (richCredentials().take(4) + many).take(8)
        data class Case(val tier: WidgetTier, val w: Int, val h: Int)
        val cases = listOf(
            Case(WidgetTier.Grid4, 300, 300), Case(WidgetTier.Grid2, 300, 148), Case(WidgetTier.Grid2, 300, 110),
            Case(WidgetTier.Strip, 300, 110), Case(WidgetTier.Strip, 300, 80),
            Case(WidgetTier.Card, 148, 148), Case(WidgetTier.Micro, 70, 70),
        )
        cases.forEach { (tier, w, h) ->
            listOf(false, true).forEach { dark ->
                listOf(1f, 1.3f, 2f).forEach { scale ->
                    val req = buildRequest(
                        WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal,
                        fontScale = scale, widthDp = w, heightDp = h,
                    ).copy(snapshot = WidgetTestFixtures.snapshot(items))
                    val root = inflate(req)
                    val label = "rich overview $tier ${w}x$h fs=$scale dark=$dark"
                    assertNoOverflow(root, tier, label, widthDp = w, heightDp = h)
                    assertNoHorizontalOverlap(root, label)
                    assertNoTextClipping(root, label)
                }
            }
        }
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

    /** 第二轮反馈专项截图（仅当设置 MYTOKEN_WIDGET_R2_DIR 时输出）：候选样式（Segmented）全矩阵 + 真实高度/状态/内容专项。 */
    @Test
    fun `generate round2 feedback screenshots`() {
        val base = System.getenv("MYTOKEN_WIDGET_R2_DIR") ?: return
        val root = File(base)
        val continuousDir = File(root, "after").apply { mkdirs() }
        val segmentedDir = File(root, "candidates/segmented").apply { mkdirs() }
        val continuous = WidgetSizePolicy.CredentialBarStyle.Continuous
        val segmented = WidgetSizePolicy.CredentialBarStyle.Segmented

        // 1) 两候选 × 单凭证核心矩阵（5 档 × 6 家族 × 浅深 × 状态）：after/ 与 candidates/segmented/。
        listOf(continuous to continuousDir, segmented to segmentedDir).forEach { (style, dir) ->
            val prefix = if (style == segmented) "segmented_" else ""
            WidgetTier.entries.forEach { tier ->
                MyTokenThemeFamily.entries.forEach { family ->
                    listOf(false, true).forEach { dark ->
                        val mode = if (dark) "dark" else "light"
                        val states = if (family == MyTokenThemeFamily.AMBER) allStates else listOf(WidgetDisplayState.Normal, WidgetDisplayState.Refreshing, WidgetDisplayState.Failed, WidgetDisplayState.Stale)
                        states.forEach { state ->
                            val req = buildRequest(WidgetKind.Credential, tier, family, dark, state, barStyle = style)
                            writeBitmap(req, File(dir, "${prefix}credential_${tier.name.lowercase()}_${family.name.lowercase()}_${mode}_${state.name.lowercase()}.png"))
                        }
                    }
                }
            }
            // 真实高度：Strip 110/120dp（真机 minHeight=110dp）与 80dp 设计画布对照。
            listOf(80, 110, 120).forEach { h ->
                listOf(false, true).forEach { dark ->
                    val req = buildRequest(
                        WidgetKind.Credential, WidgetTier.Strip, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal,
                        widthDp = 300, heightDp = h, barStyle = style,
                    )
                    writeBitmap(req, File(dir, "${prefix}scenario_credential_strip_h${h}_${if (dark) "dark" else "light"}.png"))
                }
            }
            // 内容专项：告警/低余额（critical/warning）、余额长额、积分、New API 数值列、长别名。
            richCredentials().forEachIndexed { index, cred ->
                listOf(WidgetTier.Grid2, WidgetTier.Grid4, WidgetTier.Card, WidgetTier.Strip, WidgetTier.Micro).forEach { tier ->
                    listOf(false, true).forEach { dark ->
                        val h = if (tier == WidgetTier.Strip) 110 else tier.designHeightDp
                        val req = buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, heightDp = h, barStyle = style)
                            .copy(
                                config = WidgetConfig(credentialId = java.util.UUID.fromString(cred.id)),
                                snapshot = WidgetTestFixtures.snapshot(listOf(cred)),
                            )
                        writeBitmap(req, File(dir, "${prefix}scenario_credential_rich${index}_${cred.name.take(6).replace(" ", "")}_${tier.name.lowercase()}_${if (dark) "dark" else "light"}.png"))
                    }
                }
            }
            // 总览压缩场景（候选两种样式相同，只写 continuous）。
            if (style == continuous) {
                val many = (1..8).map { index -> WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index) }
                listOf(300, 200, 148, 130, 110).forEach { h ->
                    listOf(false, true).forEach { dark ->
                        listOf(1f, 1.3f).forEach { fs ->
                            val req = buildRequest(
                                WidgetKind.Overview, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal,
                                fontScale = fs, widthDp = 300, heightDp = h,
                            ).copy(snapshot = WidgetTestFixtures.snapshot(many))
                            writeBitmap(req, File(dir, "scenario_overview_8items_h${h}_fs${"%.1f".format(fs)}_${if (dark) "dark" else "light"}.png"))
                        }
                    }
                }
                listOf(1, 2, 4, 6, 8).forEach { count ->
                    val req = buildRequest(WidgetKind.Overview, WidgetTier.Grid4, MyTokenThemeFamily.AMBER, false, WidgetDisplayState.Normal)
                        .copy(snapshot = WidgetTestFixtures.snapshot(many.take(count)))
                    writeBitmap(req, File(dir, "scenario_overview_${count}items_grid4.png"))
                }
                listOf(WidgetTier.Grid4, WidgetTier.Grid2, WidgetTier.Strip, WidgetTier.Card, WidgetTier.Micro).forEach { tier ->
                    listOf(false, true).forEach { dark ->
                        // 真机总览最小高度 110dp（Strip/Card 合成画布 80/148 下只放 4 项），Grid 放 8 项。
                        val items = richCredentials().take(if (tier == WidgetTier.Grid4 || tier == WidgetTier.Grid2) 8 else 4)
                        val req = buildRequest(
                            WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal,
                            heightDp = if (tier == WidgetTier.Strip) 110 else tier.designHeightDp,
                        ).copy(snapshot = WidgetTestFixtures.snapshot(items))
                        writeBitmap(req, File(dir, "scenario_overview_rich_${tier.name.lowercase()}_${if (dark) "dark" else "light"}.png"))
                    }
                }
            }
        }
        assertTrue(File(continuousDir, "scenario_credential_strip_h110_light.png").length() > 0)
        assertTrue(File(segmentedDir, "segmented_scenario_credential_strip_h110_light.png").length() > 0)
    }

    private fun writeBitmap(req: WidgetRenderRequest, file: File) {
        writeBitmapFromView(req, inflate(req), file)
    }

    private fun writeBitmapFromView(req: WidgetRenderRequest, view: View, file: File) {
        val density = view.resources.displayMetrics.density
        val widthPx = (req.widthDp * density).toInt()
        val heightPx = (req.heightDp * density).toInt()
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(if (req.theme.dark) 0xFF20242C.toInt() else 0xFFD7DDE8.toInt())
        view.draw(canvas)
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        assertTrue("screenshot ${file.name} written", file.length() > 0)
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

    // ------------------------------------------------------------------ round 3

    /** 第三轮混排夹具：周期项（1/2/3 周期）、余额项、数值项、状态项（认证失败/停用）、长别名。 */
    private fun equalHeightMix(): List<WidgetSnapshotCredential> {
        val onePeriod = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Volcengine, name = "火山方舟 · 单个周期", sortOrder = 0),
            listOf(WidgetTestFixtures.progress("five-hour", "5 小时用量", 44)),
        )
        val twoPeriods = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Xiaomi, name = "小米 · 两个周期", sortOrder = 1),
            listOf(
                WidgetTestFixtures.progress("weekly", "每周用量", 54),
                WidgetTestFixtures.progress("monthly", "每月用量", 73),
            ),
        )
        val threePeriods = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Volcengine, name = "火山方舟华东生产环境团队主账号", sortOrder = 2),
            listOf(
                WidgetTestFixtures.progress("five-hour", "5 小时用量", 100, health = UsageMetricHealthState.Critical),
                WidgetTestFixtures.progress("weekly", "每周用量", 82, health = UsageMetricHealthState.Warning),
                WidgetTestFixtures.progress("monthly", "每月用量", 96, health = UsageMetricHealthState.Critical),
            ),
        )
        val balance = WidgetTestFixtures.balanceCredential(
            name = "DeepSeek 企业预付",
            total = "1234567.89",
            toppedUp = "1000000.00",
            granted = "234567.89",
        )
        val points = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Grsai, name = "Grsai 设计团队主账号", sortOrder = 4),
            listOf(
                WidgetTestFixtures.balance("3800", currency = "积分", label = "剩余积分"),
                WidgetTestFixtures.valueMetric("key-remaining", "本 Key 剩余积分", "1200", currency = "积分"),
            ),
        )
        val values = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.NewAPI, name = "New API · 自建", sortOrder = 5),
            listOf(
                WidgetTestFixtures.valueMetric("today", "今日", "12.30"),
                WidgetTestFixtures.valueMetric("day24", "24h", "45.60"),
                WidgetTestFixtures.valueMetric("d7", "7d", "210.00"),
                WidgetTestFixtures.valueMetric("d30", "30d", "880.00"),
            ),
        )
        val authFailed = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.DeepSeek, name = "认证失败凭证", sortOrder = 6),
            listOf(WidgetTestFixtures.progress("five-hour", "5 小时用量", 33)),
            attempt = WidgetAttemptResult.Auth,
        )
        val disabled = WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Glm, name = "已停用凭证", sortOrder = 7),
            listOf(
                WidgetTestFixtures.progress("five-hour", "5 小时用量", 22),
                WidgetTestFixtures.progress("weekly", "每周用量", 54),
            ),
            enabled = false,
        )
        // 长别名 + 长金额余额（right_text 最长）。
        val longBalance = WidgetTestFixtures.balanceCredential(
            name = "超长别名余额供应商充值账户名称测试",
            total = "9876543.21",
            toppedUp = "9000000.00",
            granted = "876543.21",
        )
        return listOf(onePeriod, twoPeriods, threePeriods, balance, points, values, authFailed, disabled, longBalance)
    }

    @Test
    fun `overview items share the same height across rows columns and mixed content`() {
        val density = context.resources.displayMetrics.density
        val mix = equalHeightMix()
        data class Case(val width: Int, val height: Int)
        val cases = listOf(
            // Room 标准、Compact、单行兜底 Micro（含 8 项压缩到 110/130dp）与各档位画布。
            Case(300, 300), Case(300, 200), Case(300, 148), Case(300, 130), Case(300, 110),
            Case(148, 148), Case(110, 110), Case(300, 80), Case(70, 70),
        )
        var checked = 0
        cases.forEach { (w, h) ->
            listOf(1f, 1.3f, 2.0f).forEach { scale ->
                listOf(false, true).forEach { dark ->
                    listOf(1, 2, 4, 6, 8).forEach { count ->
                        val items = mix.take(count)
                        val tier = WidgetSizePolicy.tierFor(w, h, WidgetKind.Overview)
                        val req = buildRequest(
                            WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal,
                            fontScale = scale, widthDp = w, heightDp = h,
                        ).copy(
                            // 手动选择：已停用凭证也展示（显示「已停用」），保证混排里含停用状态项且全量展示。
                            config = WidgetConfig(
                                kind = WidgetKind.Overview,
                                overviewSource = WidgetOverviewSource.Manual,
                                overviewCredentialIds = items.map { java.util.UUID.fromString(it.id) },
                            ),
                            snapshot = WidgetTestFixtures.snapshot(items),
                        )
                        val root = inflate(req)
                        val label = "overview equal-height ${w}x$h fs=$scale dark=$dark count=$count"
                        val plan = WidgetRenderer.overviewPlanFor(req)
                        val itemViews = collectVisibleViews(root).filter { it.id == R.id.overview_item_root }
                        assertEquals("$label renders all items", count, itemViews.size)
                        assertNoOverflow(root, tier, label, widthDp = w, heightDp = h)
                        assertNoHorizontalOverlap(root, label)
                        assertNoTextClipping(root, label)
                        val bounds = itemViews.map { boundsOf(root, it) }
                        // 1) 所有条目（同行并排、上下行、左右列、不同内容类型）高度完全一致。
                        val heights = bounds.map { it.bottom - it.top }
                        assertEquals("$label all item heights equal (${heights.distinct()})", 1, heights.distinct().size)
                        val total = heights.first()
                        assertTrue("$label item height ≥ plan.itemHeightDp*${plan.itemHeightDp}", total >= ceil(plan.itemHeightDp * density - 0.001f).toInt() - 1)
                        // 2) 行 A 最小高度 = plan.rowADp（stack/stack2 写入 setMinimumHeight，内容垂直居中；tall/dense 自然高即可）。
                        val rowAViews = itemViews.map { findById(it, R.id.item_row_a)!! }
                        if (plan.profile == OverviewProfile.Stack || plan.profile == OverviewProfile.Stack2) {
                            rowAViews.forEach { rowA ->
                                assertTrue("$label row A height ≥ plan.rowADp", rowA.height >= ceil(plan.rowADp * density - 0.001f).toInt() - 1)
                            }
                        }
                        // 3) 同行条目 top/bottom 完全对齐；跨行条目起点间距 = 条目高 + 行距（等比行网格）。
                        val rowGroups = bounds.groupBy { it.top }.values.map { it.sortedBy { b -> b.left } }
                        rowGroups.forEach { row ->
                            assertEquals("$label same-row items share top", 1, row.map { it.top }.distinct().size)
                            assertEquals("$label same-row items share bottom", 1, row.map { it.bottom }.distinct().size)
                        }
                        if (rowGroups.size >= 2) {
                            val tops = rowGroups.map { it.first().top }.sorted()
                            val deltas = tops.zipWithNext { a, b -> b - a }
                            assertEquals("$label row pitch uniform ($deltas vs item=$total)", 1, deltas.distinct().size)
                            assertTrue("$label row pitch = item + rowGap", deltas.first() >= total + plan.rowGapDp * density - 1)
                        }
                        // 4) 内容垂直对齐一致：同一行每个 row A 在条目内的偏移相同（顶部对齐）。
                        val topOffsets = itemViews.zip(bounds).map { (v, b) -> boundsOf(root, findById(v, R.id.item_row_a)!!).top - b.top }
                        assertEquals("$label top-row offset uniform", 1, topOffsets.distinct().size)
                        // 5) 周期项刻度起点对齐：可见刻度在条目内的相对 top 相同（兜底 dense 无行 B 的项不参与）。
                        val barOffsets = collectVisibleViews(root).filter { it.id == R.id.item_bar }.map { bar ->
                            val item = generateSequence(bar.parent as? View) { it.parent as? View }.first { it.id == R.id.overview_item_root }
                            boundsOf(root, bar).top - boundsOf(root, item).top
                        }.distinct()
                        if (barOffsets.size > 1) {
                            assertTrue("$label bar offsets consistent ($barOffsets)", barOffsets.max() - barOffsets.min() <= 2)
                        }
                        checked++
                    }
                }
            }
        }
        assertTrue("matrix ran", checked >= 9 * 3 * 2 * 5)
    }

    @Test
    fun `generate round3 feedback screenshots`() {
        val base = System.getenv("MYTOKEN_WIDGET_R3_DIR") ?: return
        val root = File(base)
        val afterDir = File(root, "after").apply { mkdirs() }
        val overviewDir = File(root, "after").apply { mkdirs() }
        val beforeDir = File(root, "before_preview3").apply { mkdirs() }
        // 总览截图同时输出条目实测几何（Robolectric 渲染后的真实 bounds，供 verify.py 对照像素）：
        // overview_bounds.tsv 列：file, width, height, fs, count, cols, rows, itemHeightsPx, itemWidthsPx, topsPx, leftsPx, topOffsetsPx, barOffsetsPx, rowGapDp, colGapDp, padDp, mode, itemHeightDp
        val boundsRows = mutableListOf("file\twidth\theight\tfs\tcount\tplanCols\tplanRows\titemHeightsPx\titemWidthsPx\ttopsPx\tleftsPx\ttopOffsetsPx\tbarOffsetsPx\trowGapDp\tcolGapDp\tpadDp\tmode\titemHeightDp")
        fun toDir(dir: File, req: WidgetRenderRequest, name: String) {
            val view = inflate(req)
            writeBitmapFromView(req, view, File(dir, name))
            if (req.kind == WidgetKind.Overview) {
                val items = collectVisibleViews(view).filter { it.id == R.id.overview_item_root }
                if (items.isNotEmpty()) {
                    val plan = WidgetRenderer.overviewPlanFor(req)
                    val bs = items.map { boundsOf(view, it) }
                    val topOffsets = items.zip(bs).map { (v, b) -> boundsOf(view, findById(v, R.id.item_row_a)!!).top - b.top }
                    val barOffsets = collectVisibleViews(view).filter { it.id == R.id.item_bar }.map { bar ->
                        val item = generateSequence(bar.parent as? View) { it.parent as? View }.first { it.id == R.id.overview_item_root }
                        boundsOf(view, bar).top - boundsOf(view, item).top
                    }
                    boundsRows += listOf(
                        name, "${req.widthDp}", "${req.heightDp}", "%.1f".format(req.fontScale), "${items.size}",
                        "${plan.columns}", "${plan.rows}",
                        bs.joinToString(",") { "${it.bottom - it.top}" },
                        bs.joinToString(",") { "${it.right - it.left}" },
                        bs.joinToString(",") { "${it.top}" },
                        bs.joinToString(",") { "${it.left}" },
                        topOffsets.joinToString(","),
                        barOffsets.distinct().sorted().joinToString(","),
                        "${plan.rowGapDp}", "${plan.columnGapDp}", "${plan.padStartDp}", plan.profile.name, "%.2f".format(plan.itemHeightDp),
                    ).joinToString("\t")
                }
            }
        }

        // 1) 单凭证核心矩阵（5 档 × 6 家族 × 浅深 × 9 状态）：after/。
        WidgetTier.entries.forEach { tier ->
            MyTokenThemeFamily.entries.forEach { family ->
                listOf(false, true).forEach { dark ->
                    val mode = if (dark) "dark" else "light"
                    val states = if (family == MyTokenThemeFamily.AMBER) allStates else listOf(WidgetDisplayState.Normal, WidgetDisplayState.Refreshing, WidgetDisplayState.Failed, WidgetDisplayState.Stale)
                    states.forEach { state ->
                        val req = buildRequest(WidgetKind.Credential, tier, family, dark, state)
                        toDir(afterDir, req, "credential_${tier.name.lowercase()}_${family.name.lowercase()}_${mode}_${state.name.lowercase()}.png")
                    }
                }
            }
        }
        // 2) 真实高度：Strip 80/110/120dp；Card 最小宽 110dp；Grid2 130dp。
        val narrowHeights = listOf(80, 110, 120)
        narrowHeights.forEach { h ->
            listOf(false, true).forEach { dark ->
                val req = buildRequest(WidgetKind.Credential, WidgetTier.Strip, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, widthDp = 300, heightDp = h)
                toDir(afterDir, req, "scenario_credential_strip_h${h}_${if (dark) "dark" else "light"}.png")
            }
        }
        listOf(false, true).forEach { dark ->
            toDir(afterDir, buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, widthDp = 110, heightDp = 110), "scenario_credential_card_minw110_${if (dark) "dark" else "light"}.png")
            toDir(afterDir, buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, widthDp = 148, heightDp = 148), "scenario_credential_card_148_${if (dark) "dark" else "light"}.png")
            toDir(afterDir, buildRequest(WidgetKind.Credential, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, widthDp = 300, heightDp = 130), "scenario_credential_grid2_h130_${if (dark) "dark" else "light"}.png")
        }
        // 3) 内容专项（与第二轮 rich 相同）：告警/低余额、余额长额、积分、New API 数值列、长别名。
        richCredentials().forEachIndexed { index, cred ->
            listOf(WidgetTier.Grid2, WidgetTier.Grid4, WidgetTier.Card, WidgetTier.Strip, WidgetTier.Micro).forEach { tier ->
                listOf(false, true).forEach { dark ->
                    val h = if (tier == WidgetTier.Strip) 110 else tier.designHeightDp
                    val req = buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, heightDp = h)
                        .copy(config = WidgetConfig(credentialId = java.util.UUID.fromString(cred.id)), snapshot = WidgetTestFixtures.snapshot(listOf(cred)))
                    toDir(afterDir, req, "scenario_credential_rich${index}_${cred.name.take(6).replace(" ", "")}_${tier.name.lowercase()}_${if (dark) "dark" else "light"}.png")
                }
            }
        }
        // 4) 总览：8 项压缩矩阵（h=300/200/148/130/110 × fs 1.0/1.3/2.0 × 浅深）、1/2/4/6/8 项 Grid4、rich 混排、各档位。
        val many = (1..8).map { index -> WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index) }
        listOf(300, 200, 148, 130, 110).forEach { h ->
            listOf(false, true).forEach { dark ->
                listOf(1f, 1.3f, 2.0f).forEach { fs ->
                    val req = buildRequest(WidgetKind.Overview, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, fontScale = fs, widthDp = 300, heightDp = h)
                        .copy(snapshot = WidgetTestFixtures.snapshot(many))
                    toDir(overviewDir, req, "scenario_overview_8items_h${h}_fs${"%.1f".format(fs)}_${if (dark) "dark" else "light"}.png")
                }
            }
        }
        listOf(1, 2, 4, 6, 8).forEach { count ->
            listOf(false, true).forEach { dark ->
                val req = buildRequest(WidgetKind.Overview, WidgetTier.Grid4, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal)
                    .copy(snapshot = WidgetTestFixtures.snapshot(many.take(count)))
                toDir(overviewDir, req, "scenario_overview_${count}items_grid4_${if (dark) "dark" else "light"}.png")
            }
        }
        listOf(WidgetTier.Grid4, WidgetTier.Grid2, WidgetTier.Strip, WidgetTier.Card, WidgetTier.Micro).forEach { tier ->
            listOf(false, true).forEach { dark ->
                val items = richCredentials().take(if (tier == WidgetTier.Grid4 || tier == WidgetTier.Grid2) 8 else 4)
                val req = buildRequest(WidgetKind.Overview, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, heightDp = if (tier == WidgetTier.Strip) 110 else tier.designHeightDp)
                    .copy(snapshot = WidgetTestFixtures.snapshot(items))
                toDir(overviewDir, req, "scenario_overview_rich_${tier.name.lowercase()}_${if (dark) "dark" else "light"}.png")
            }
        }
        // 5) 总览：1/2 周期、余额、状态、长别名混排在 300×300 / 300×148 / 300×110。
        val mixStates = richCredentials().take(4) + listOf(
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ProviderId.Volcengine, name = "火山方舟 · 单个周期", sortOrder = 5),
                listOf(WidgetTestFixtures.progress("five-hour", "5 小时用量", 44)),
            ),
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ProviderId.Xiaomi, name = "小米 · 两个周期", sortOrder = 6),
                listOf(WidgetTestFixtures.progress("weekly", "每周用量", 54), WidgetTestFixtures.progress("monthly", "每月用量", 73)),
            ),
            WidgetTestFixtures.windowsCredential(name = "凭证 7", sortOrder = 7),
            WidgetTestFixtures.windowsCredential(name = "凭证 8", sortOrder = 8),
        )
        listOf(300, 200, 148, 130, 110).forEach { h ->
            listOf(false, true).forEach { dark ->
                val req = buildRequest(WidgetKind.Overview, WidgetTier.Grid2, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, widthDp = 300, heightDp = h)
                    .copy(snapshot = WidgetTestFixtures.snapshot(mixStates))
                toDir(overviewDir, req, "scenario_overview_mixed_h${h}_${if (dark) "dark" else "light"}.png")
            }
        }
        // 6) 窄格对照：显式 PR #163 Segmented 候选（窄排退回连续条）截图：candidates/legacy_segmented/；
        //    默认（SegmentedAdaptive）已在 after/ 与 after/adaptive 中。另出窄排各状态（告警 82/96、严重 100、停用、认证失败、低余额）截图。
        val legacyDir = File(root, "candidates/legacy_segmented").apply { mkdirs() }
        listOf(false, true).forEach { dark ->
            WidgetTier.entries.forEach { tier ->
                val mode = if (dark) "dark" else "light"
                toDir(legacyDir, buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, barStyle = WidgetSizePolicy.CredentialBarStyle.Segmented), "legacy_segmented_credential_${tier.name.lowercase()}_${mode}_normal.png")
            }
            toDir(legacyDir, buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, widthDp = 110, heightDp = 110, barStyle = WidgetSizePolicy.CredentialBarStyle.Segmented), "legacy_segmented_scenario_credential_card_minw110_${if (dark) "dark" else "light"}.png")
            toDir(legacyDir, buildRequest(WidgetKind.Credential, WidgetTier.Card, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, widthDp = 148, heightDp = 148, barStyle = WidgetSizePolicy.CredentialBarStyle.Segmented), "legacy_segmented_scenario_credential_card_148_${if (dark) "dark" else "light"}.png")
        }
        // 窄排状态：Card 2×2（次排 9 格）、Card 最小宽 110（次排 6 格）、Micro（8 格）——告警/严重/停用/认证失败/低余额。
        val narrowStates = listOf(
            WidgetDisplayState.Normal, WidgetDisplayState.Disabled, WidgetDisplayState.AuthFailed,
            WidgetDisplayState.Stale, WidgetDisplayState.Failed, WidgetDisplayState.Refreshing,
        )
        listOf(Triple(WidgetTier.Card, 148, 148), Triple(WidgetTier.Card, 110, 110), Triple(WidgetTier.Micro, 70, 70)).forEach { (tier, w, h) ->
            listOf(false, true).forEach { dark ->
                narrowStates.forEach { state ->
                    toDir(
                        afterDir,
                        buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, dark, state, widthDp = w, heightDp = h),
                        "narrow_state_${tier.name.lowercase()}_${w}_${state.name.lowercase()}_${if (dark) "dark" else "light"}.png",
                    )
                }
                // 告警 82（warning）/ 严重 100+82(告警) 的 rich 凭证在窄排的表现。
                richCredentials().take(2).forEachIndexed { index, cred ->
                    val req = buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, widthDp = w, heightDp = h)
                        .copy(config = WidgetConfig(credentialId = java.util.UUID.fromString(cred.id)), snapshot = WidgetTestFixtures.snapshot(listOf(cred)))
                    toDir(afterDir, req, "narrow_alert${index}_${tier.name.lowercase()}_${w}_${if (dark) "dark" else "light"}.png")
                }
            }
        }
        // 7) preview 3 对照（单凭证 Continuous）：当前分支按显式 Continuous 画一份（文件名前缀 preview3_）。
        listOf(false, true).forEach { dark ->
            WidgetTier.entries.forEach { tier ->
                val req = buildRequest(WidgetKind.Credential, tier, MyTokenThemeFamily.AMBER, dark, WidgetDisplayState.Normal, barStyle = WidgetSizePolicy.CredentialBarStyle.Continuous)
                toDir(beforeDir, req, "preview3_credential_${tier.name.lowercase()}_${if (dark) "dark" else "light"}.png")
            }
        }
        // 8) 条规格表（供 verify.py 对照）：每档主排/次排实际（样式, 格数, 格距, 每格宽）。
        val specRows = mutableListOf<String>()
        fun specLine(label: String, tier: WidgetTier, width: Int, style: WidgetSizePolicy.CredentialBarStyle, spec: WidgetSizePolicy.CredentialBarSpec, barWidth: Float) {
            specRows += listOf(label, style.name, spec.segmented.toString(), spec.cells.toString(), spec.gapDp.toString(), "%.2f".format(spec.cellWidthDp(barWidth)), "${barWidth}").joinToString("\t")
        }
        listOf(
            Triple(WidgetTier.Grid4, 300, 300), Triple(WidgetTier.Grid2, 300, 148), Triple(WidgetTier.Strip, 300, 80),
            Triple(WidgetTier.Strip, 300, 110), Triple(WidgetTier.Card, 148, 148), Triple(WidgetTier.Card, 110, 110),
            Triple(WidgetTier.Micro, 70, 70),
        ).forEach { (tier, w, h) ->
            WidgetSizePolicy.CredentialBarStyle.entries.forEach { style ->
                val mainSpec = WidgetSizePolicy.credentialMainBarSpec(style, tier, w)
                val mainWidth = if (tier == WidgetTier.Micro) WidgetSizePolicy.MICRO_BAR_WIDTH_DP else WidgetSizePolicy.credentialMainDotsWidthDp(tier, w)
                specLine("credential main $tier ${w}x$h", tier, w, style, mainSpec, mainWidth)
                if (WidgetSizePolicy.credentialSecondaryVisible(tier, 1f, h)) {
                    val secSpec = WidgetSizePolicy.credentialSecondaryBarSpec(style, tier, w)
                    specLine("credential secondary $tier ${w}x$h", tier, w, style, secSpec, WidgetSizePolicy.credentialSecondaryDotsWidthDp(tier, w))
                }
            }
        }
        File(root, "bar_specs.tsv").writeText(specRows.joinToString("\n") + "\n")
        // 9) 总览布局计划表（供 verify.py 对照，取渲染时真实采用的 plan 与条目实测高度）。
        val planRows = mutableListOf<String>()
        listOf(300, 200, 148, 130, 110).forEach { h ->
            listOf(1f, 1.3f, 2.0f).forEach { fs ->
                listOf(1, 2, 4, 6, 8).forEach { count ->
                    val plan = WidgetSizePolicy.overviewPlan(count, 300, h, fs)
                    planRows += listOf("$h", "$fs", "$count", "300", plan.profile.name, "${plan.columns}", "${plan.rows}", "%.2f".format(plan.itemHeightDp), "%.2f".format(plan.rowADp), "%.2f".format(plan.barHeightDp), "%.2f".format(plan.estimatedHeightDp), "${plan.padStartDp}", "${plan.rowGapDp}", "${plan.columnGapDp}").joinToString("\t")
                }
            }
        }
        File(root, "overview_plans.tsv").writeText("height	fs	count	width	mode	cols	rows	itemHeight	topRow	barH	estimated	pad	rowGap	colGap\n" + planRows.joinToString("\n") + "\n")
        File(root, "overview_bounds.tsv").writeText(boundsRows.joinToString("\n") + "\n")
        assertTrue(File(afterDir, "credential_grid2_amber_light_normal.png").length() > 0)
        assertTrue(File(overviewDir, "scenario_overview_8items_h300_fs1.0_light.png").length() > 0)
    }


}
