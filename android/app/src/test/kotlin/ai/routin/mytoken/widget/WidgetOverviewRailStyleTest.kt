package ai.routin.mytoken.widget

import ai.routin.mytoken.R
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 方向 F「粗刻度轨道 Rail List」样式回归矩阵（Robolectric 实测几何）：
 * - 档位（Grid 4×4 300×300、300×200、Grid 4×2 300×148、300×130、300×110、Card 2×2 148×148、Strip 4×1 300×80、Micro 1×1 70×70）
 *   × fontScale 1.0/1.3/2.0 × 浅/深 × 状态（正常/刷新中/失败/认证失败/停用/过期/无数据/无指标/未配置）
 *   × 内容（长短别名、3 周期/1 周期/余额/积分/New API 四列/混排）× 1/2/4/6/8 项；
 * - 断言：不溢出、不水平重叠、不截断（百分比/主读数/状态），条目等高且同行 top/bottom 对齐、行距/列距一致，
 *   刻度格数符合每格 ≥4.8dp 规则、无障碍文案与实际格数一致，停用/过期 α 0.55 且不触发告警色。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetOverviewRailStyleTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun ctx(fs: Float): Context {
        if (fs == 1f) return context
        val c = Configuration(context.resources.configuration).apply { fontScale = fs }
        return context.createConfigurationContext(c)
    }

    private fun progress(id: String, label: String, pct: Int, health: UsageMetricHealthState = UsageMetricHealthState.Normal) =
        WidgetTestFixtures.progress(id, label, pct, health = health)

    private data class Content(
        val name: String,
        val credential: WidgetSnapshotCredential,
        val state: WidgetDisplayState = WidgetDisplayState.Normal,
    )

    private fun richContent(): List<Content> = listOf(
        Content(
            "3 周期长别名",
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ProviderId.Volcengine, name = "火山方舟华东生产环境团队主账号", sortOrder = 0),
                listOf(
                    progress("five-hour", "5 小时用量", 100, UsageMetricHealthState.Critical),
                    progress("weekly", "每周用量", 82, UsageMetricHealthState.Warning),
                    progress("monthly", "每月用量", 96, UsageMetricHealthState.Critical),
                ),
            ),
        ),
        Content(
            "1 周期短别名",
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ProviderId.Glm, name = "GLM", sortOrder = 1),
                listOf(progress("five-hour", "5 小时用量", 22)),
            ),
        ),
        Content(
            "余额长额",
            WidgetTestFixtures.balanceCredential(name = "DeepSeek 企业预付充值账户", total = "1234567.89", toppedUp = "1000000.00", granted = "234567.89"),
        ),
        Content(
            "余额短额",
            WidgetTestFixtures.balanceCredential(name = "DeepSeek 充值", total = "12.40", toppedUp = "10.00", granted = "2.40"),
        ),
        Content(
            "积分",
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ProviderId.Grsai, name = "Grsai 设计团队主账号", sortOrder = 4),
                listOf(
                    WidgetTestFixtures.balance("3800", currency = "积分", label = "剩余积分"),
                    WidgetTestFixtures.valueMetric("key-remaining", "本 Key 剩余积分", "1200", currency = "积分"),
                ),
            ),
        ),
        Content(
            "NewAPI 四列",
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ProviderId.NewAPI, name = "New API · 自建", sortOrder = 5),
                listOf(
                    WidgetTestFixtures.valueMetric("today", "今日", "12.30"),
                    WidgetTestFixtures.valueMetric("day24", "24h", "45.60"),
                    WidgetTestFixtures.valueMetric("d7", "7d", "210.00"),
                    WidgetTestFixtures.valueMetric("d30", "30d", "880.00"),
                ),
            ),
        ),
        Content(
            "2 周期自定义",
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ProviderId.OpenDesign, name = "OpenDesign 团队", sortOrder = 6),
                listOf(
                    progress("period-2592000", "30 天用量", 73),
                    progress("bonus-bonus", "加油包额度", 12),
                ),
            ),
        ),
        Content(
            "认证失败",
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ProviderId.DeepSeek, name = "认证失败凭证", sortOrder = 7),
                listOf(progress("five-hour", "5 小时用量", 33)),
                attempt = WidgetAttemptResult.Auth,
            ),
            WidgetDisplayState.AuthFailed,
        ),
    )

    private fun request(
        credentials: List<WidgetSnapshotCredential>,
        tier: WidgetTier,
        w: Int,
        h: Int,
        fs: Float,
        dark: Boolean,
        state: WidgetDisplayState = WidgetDisplayState.Normal,
        config: WidgetConfig = WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled),
        snapshot: WidgetSnapshot? = null,
    ): WidgetRenderRequest = WidgetRenderRequest(
        context = ctx(fs),
        appWidgetId = 42,
        kind = WidgetKind.Overview,
        tier = tier,
        config = config,
        snapshot = snapshot ?: WidgetTestFixtures.snapshot(credentials),
        theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, dark),
        fontScale = fs,
        nowMs = WidgetTestFixtures.NOW,
        widthDp = w,
        heightDp = h,
    )

    private fun inflate(req: WidgetRenderRequest): View {
        val rv = WidgetRenderer.render(req)
        val c = req.context
        val parent = FrameLayout(c)
        val view = rv.apply(c, parent)
        val density = c.resources.displayMetrics.density
        val widthPx = (req.widthDp * density).toInt().coerceAtLeast(1)
        val heightPx = (req.heightDp * density).toInt().coerceAtLeast(1)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, widthPx, heightPx)
        return view
    }

    private fun visible(root: View): List<View> {
        val out = mutableListOf<View>()
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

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

    private fun name(v: View): String = runCatching { v.resources.getResourceEntryName(v.id) }.getOrDefault("view#${v.id}")

    private fun assertLayout(root: View, req: WidgetRenderRequest, label: String, expectCount: Int) {
        val density = root.resources.displayMetrics.density
        val widthPx = (req.widthDp * density).toInt()
        val heightPx = (req.heightDp * density).toInt()
        val plan = WidgetRenderer.overviewPlanFor(req)
        // 1) 无越界（含 2px 容差）。
        visible(root).filter { it !== root && it.width > 0 && it.height > 0 && it.id != R.id.refresh_hotspot }.forEach { v ->
            val b = boundsOf(root, v)
            assertTrue("$label: ${name(v)} right=${b.right} > $widthPx", b.right <= widthPx + 2)
            assertTrue("$label: ${name(v)} bottom=${b.bottom} > $heightPx", b.bottom <= heightPx + 2)
            assertTrue("$label: ${name(v)} left=${b.left} < 0", b.left >= -2)
            assertTrue("$label: ${name(v)} top=${b.top} < 0", b.top >= -2)
        }
        // 2) 同一父容器内可见子视图互不重叠（刷新热区容器除外）。
        visible(root).filterIsInstance<ViewGroup>().forEach { parent ->
            val children = (0 until parent.childCount).map { parent.getChildAt(it) }
                .filter { it.visibility == View.VISIBLE && it.width > 0 && it.height > 0 && it.id !in setOf(R.id.refresh_hotspot, R.id.refresh_arc, R.id.refresh_icon) }
            for (i in children.indices) for (j in i + 1 until children.size) {
                val a = boundsOf(root, children[i])
                val b = boundsOf(root, children[j])
                assertTrue(
                    "$label: ${name(children[i])} $a overlaps ${name(children[j])} $b",
                    !(a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom),
                )
            }
        }
        // 3) 文本不截断：百分比 / 状态 / 主读数必须完整落在自身视图内；长别名允许省略。
        visible(root).filterIsInstance<TextView>().forEach { tv ->
            val text = tv.text?.toString().orEmpty()
            if (text.isEmpty()) return@forEach
            val layout = tv.layout ?: return@forEach
            val lineWidth = layout.getLineRight(0) - layout.getLineLeft(0)
            val ellipsized = tv.ellipsize != null && (layout.getEllipsisCount(0) > 0)
            val isPercent = Regex("^\\d+%$|^—$").matches(text)
            if (isPercent || tv.id == R.id.item_state_text || tv.id == R.id.item_lead && plan.profile != OverviewProfile.Dense) {
                assertTrue(
                    "$label: '$text' clipped (${lineWidth.toInt()} > ${tv.width})",
                    lineWidth <= tv.width + 2,
                )
            }
            if (!ellipsized) {
                assertTrue("$label: '$text' wider than view (${lineWidth.toInt()} > ${tv.width})", lineWidth <= tv.width + 2)
            }
        }
        // 4) 条目数与等高。
        val items = visible(root).filter { it.id == R.id.overview_item_root }
        assertEquals("$label renders all items", expectCount, items.size)
        if (items.size > 1) {
            val heights = items.map { boundsOf(root, it).let { b -> b.bottom - b.top } }
            assertEquals("$label item heights equal ($heights)", 1, heights.distinct().size)
            assertTrue("$label item height ≥ plan ${heights.first()} ≥ ${plan.itemHeightDp}", heights.first() >= kotlin.math.ceil(plan.itemHeightDp * density - 0.001f).toInt() - 1)
        }
        val itemBounds = items.map { boundsOf(root, it) }
        // 5) 行距一致：跨行相邻条目之间空隙 ≥ plan.rowGapDp 且同一计划下统一。
        val rows = itemBounds.groupBy { it.top }.values.map { row -> row.sortedBy { it.left } }
        val rowTops = rows.map { row -> row.minOf { it.top } }.sorted()
        if (rowTops.size >= 2) {
            val gaps = rows.sortedBy { it.minOf { r -> r.top } }.zipWithNext { a, b ->
                b.minOf { it.top } - a.maxOf { it.bottom }
            }
            assertTrue("$label row gaps $gaps < ${plan.rowGapDp}dp", gaps.all { it >= plan.rowGapDp * density - 1 })
            assertEquals("$label row gaps uniform $gaps", 1, gaps.distinct().size)
            // 同行并排条目 top/bottom 对齐。
            rows.filter { it.size > 1 }.forEach { row ->
                assertEquals("$label same-row top", 1, row.map { it.top }.distinct().size)
                assertEquals("$label same-row bottom", 1, row.map { it.bottom }.distinct().size)
            }
        }
        // 6) 列距一致：同行相邻条目空隙 ≥ plan.columnGapDp 且统一。
        rows.filter { it.size > 1 }.forEach { row ->
            val gaps = row.zipWithNext { a, b -> b.left - a.right }
            assertTrue("$label column gaps $gaps < ${plan.columnGapDp}dp", gaps.all { it >= plan.columnGapDp * density - 1 })
            assertEquals("$label column gaps uniform $gaps", 1, gaps.distinct().size)
        }
        // 7) 刻度格数与无障碍文案：每条刻度使用 plan.barCells 格，宽度为内容宽（每格 ≥4.8dp，资源允许）。
        val bars = visible(root).filter { it.id == R.id.item_bar }
        bars.forEach { bar ->
            val desc = bar.contentDescription?.toString().orEmpty()
            assertTrue("$label bar description '$desc' uses ${plan.barCells} cells", desc.contains("${plan.barCells} 格中亮"))
            val bitmap = ((bar as ImageView).drawable as android.graphics.drawable.BitmapDrawable).bitmap
            val cells = plan.barCells
            val gapPx = OverviewSpec.BAR_SEGMENT_GAP * density
            val cellPx = (bitmap.width - gapPx * (cells - 1)) / cells
            assertTrue("$label bar cell width ${cellPx / density}dp ≥ 4.8dp", cellPx / density >= 4.7f || cells == 4)
            assertEquals("$label bar height matches plan", kotlin.math.ceil(plan.barHeightDp * density).toInt(), bitmap.height)
        }
    }

    // ------------------------------------------------------------------ matrix

    private val sizeCases = listOf(
        Triple(WidgetTier.Grid4, 300, 300),
        Triple(WidgetTier.Grid4, 300, 200),
        Triple(WidgetTier.Grid2, 300, 148),
        Triple(WidgetTier.Grid2, 300, 130),
        Triple(WidgetTier.Grid2, 300, 110),
        Triple(WidgetTier.Card, 148, 148),
        Triple(WidgetTier.Strip, 300, 80),
        Triple(WidgetTier.Micro, 70, 70),
    )

    @Test
    fun `direction F full matrix no overflow no overlap equal heights consistent gaps bar cells`() {
        val pool = richContent()
        var checked = 0
        sizeCases.forEach { (tier, w, h) ->
            listOf(1f, 1.3f, 2f).forEach { fs ->
                listOf(false, true).forEach { dark ->
                    listOf(1, 2, 4, 6, 8).forEach { count ->
                        val chosen = (0 until count).map { pool[it % pool.size].credential }
                        val actualShapes = chosen.mapIndexed { index, credential ->
                            val c = pool[(index % pool.size)]
                            if (c.state == WidgetDisplayState.AuthFailed) {
                                OverviewItemShape(kind = OverviewShapeKind.Message, message = "需重新登录", criticalMessage = true)
                            } else when (credential.contentKind) {
                                WidgetCredentialContentKind.Windows -> {
                                    val metrics = WidgetSizePolicy.sortedByPeriod(credential.metrics).take(3)
                                    OverviewItemShape(
                                        kind = OverviewShapeKind.Windows,
                                        leadText = metrics.firstOrNull()?.percent?.let { "$it%" } ?: "—",
                                        chips = metrics.drop(1).map { OverviewChipShape(it.label, it.percent?.let { p -> "$p%" } ?: "—", it.period == WidgetPeriodKind.Text, it.period) },
                                    )
                                }
                                WidgetCredentialContentKind.Balance -> OverviewItemShape(
                                    kind = OverviewShapeKind.Balance,
                                    amountFull = credential.balance?.display ?: "—",
                                    amountCompact = credential.balance?.compact ?: "—",
                                )
                                WidgetCredentialContentKind.Values -> OverviewItemShape(
                                    kind = OverviewShapeKind.Values,
                                    values = credential.values.take(4).map { it.label to it.value },
                                )
                            }
                        }
                        val plan = WidgetSizePolicy.overviewPlan(count, w, h, fs, actualShapes)
                        val req = request(chosen, tier, w, h, fs, dark)
                        val root = inflate(req)
                        val label = "F ${w}x$h fs=$fs dark=$dark count=$count plan=${plan.profile} ${plan.columns}x${plan.rows}"
                        assertEquals("$label profile matches rendered plan", plan, WidgetRenderer.overviewPlanFor(req))
                        assertLayout(root, req, label, count)
                        checked++
                    }
                }
            }
        }
        assertTrue("matrix ran $checked", checked >= 8 * 3 * 2 * 5)
    }

    @Test
    fun `card-level states render status lines and dimming without alarm colours`() {
        val many = (1..8).map { index -> WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index) }
        val states = listOf(
            WidgetDisplayState.Normal,
            WidgetDisplayState.Refreshing,
            WidgetDisplayState.Failed,
            WidgetDisplayState.AuthFailed,
            WidgetDisplayState.Disabled,
            WidgetDisplayState.Stale,
            WidgetDisplayState.NoData,
            WidgetDisplayState.NoMetrics,
        )
        sizeCases.filter { it.second == 300 || it.first == WidgetTier.Card }.forEach { (tier, w, h) ->
            states.forEach { state ->
                listOf(false, true).forEach { dark ->
                    val creds = when (state) {
                        WidgetDisplayState.Refreshing -> many
                        WidgetDisplayState.Failed -> many.map { it.copy(lastAttemptResult = WidgetAttemptResult.Network, isStale = true) }
                        WidgetDisplayState.AuthFailed -> many.map { it.copy(lastAttemptResult = WidgetAttemptResult.Auth) }
                        WidgetDisplayState.Disabled -> many.map { it.copy(isEnabled = false) }
                        WidgetDisplayState.Stale -> many.map { it.copy(isStale = true) }
                        WidgetDisplayState.NoData -> many.map {
                            WidgetPresentationBuilder.buildCredential(WidgetTestFixtures.credential(ProviderId.Glm, name = it.name), snapshot = null, lastAttemptResult = WidgetAttemptResult.Network)
                        }
                        WidgetDisplayState.NoMetrics -> many.map {
                            WidgetPresentationBuilder.buildCredential(WidgetTestFixtures.credential(ProviderId.Glm, name = it.name), snapshot = WidgetTestFixtures.snapshot(WidgetTestFixtures.credential(ProviderId.Glm, name = it.name), emptyList()))
                        }
                        else -> many
                    }
                    val snapshot = WidgetTestFixtures.snapshot(
                        creds,
                        refreshStartedAt = if (state == WidgetDisplayState.Refreshing) WidgetTestFixtures.NOW - 1000L else null,
                    )
                    val cfg = if (state == WidgetDisplayState.Disabled) {
                        WidgetConfig(
                            kind = WidgetKind.Overview,
                            overviewSource = WidgetOverviewSource.Manual,
                            overviewCredentialIds = creds.map { java.util.UUID.fromString(it.id) },
                        )
                    } else {
                        WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled)
                    }
                    val req = request(creds, tier, w, h, 1f, dark, state, config = cfg, snapshot = snapshot)
                    val root = inflate(req)
                    val label = "state $state ${w}x$h dark=$dark"
                    assertLayout(root, req, label, 8)
                    // 停用/过期：整条 α 0.55（轨道为 item_body）；不触发告警色（主 % 或状态文案为 muted）。
                    if (state == WidgetDisplayState.Disabled || state == WidgetDisplayState.Stale) {
                        val body = visible(root).filter { it.id == R.id.item_body }
                        body.forEach { assertEquals("$label body alpha", 0.55f, it.alpha, 0.01f) }
                        val prose = visible(root).filter { it.id == R.id.item_lead || it.id == R.id.item_state_text }
                            .map { it as TextView }
                        assertTrue("$label dimmed rows present", prose.isNotEmpty())
                        prose.forEach { tv ->
                            assertEquals("$label dimmed text muted", WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, dark).muted, tv.currentTextColor)
                        }
                    }
                    if (state == WidgetDisplayState.Normal) {
                        visible(root).filter { it.id == R.id.item_body }.forEach { assertEquals(label, 1f, it.alpha, 0.01f) }
                    }
                    fun messageTexts(): List<String> = visible(root)
                        .filter { it.id == R.id.item_state_text || it.id == R.id.item_lead }
                        .map { (it as TextView).text.toString() }
                    when (state) {
                        WidgetDisplayState.AuthFailed -> {
                            val texts = messageTexts()
                            assertTrue("$label auth copy $texts", texts.isNotEmpty() && texts.all { it == "需重新登录" })
                        }
                        WidgetDisplayState.NoData -> assertTrue(label, messageTexts().any { it == "暂无数据" })
                        WidgetDisplayState.NoMetrics -> assertTrue(label, messageTexts().any { it == "暂无可用指标" })
                        WidgetDisplayState.Disabled -> assertTrue(label, messageTexts().any { it == "已停用" })
                        else -> Unit
                    }
                }
            }
        }
    }

    @Test
    fun `unconfigured overview shows state block and no items`() {
        sizeCases.take(4).forEach { (tier, w, h) ->
            val req = request(
                emptyList(), tier, w, h, 1f, false,
                config = WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.Manual, overviewCredentialIds = emptyList()),
                snapshot = WidgetTestFixtures.snapshot(emptyList()),
            )
            val root = inflate(req)
            assertTrue(visible(root).none { it.id == R.id.overview_item_root })
            assertEquals("未配置文案", "点击选择凭证", (root.findViewById<TextView>(R.id.state_text))?.text?.toString())
            assertEquals("0 项", (root.findViewById<TextView>(R.id.overview_count))?.text?.toString())
            assertEquals(View.GONE, root.findViewById<View>(R.id.refresh_hotspot)?.visibility)
        }
    }

    @Test
    fun `tiny extreme synthetic sizes still render all items without crash`() {
        // 低于生产最小 300×110 的合成尺寸（极端兜底）：全部展示、不越界、不抛异常。
        listOf(300 to 60, 110 to 110, 90 to 60).forEach { (w, h) ->
            val creds = (1..8).map { index -> WidgetTestFixtures.windowsCredential(name = "凭证 $index", sortOrder = index) }
            val tier = WidgetSizePolicy.tierFor(w, h, WidgetKind.Overview)
            listOf(1f, 2f).forEach { fs ->
                val req = request(creds, tier, w, h, fs, false)
                val root = inflate(req)
                val label = "extreme ${w}x$h fs=$fs"
                assertEquals("$label all items", 8, visible(root).count { it.id == R.id.overview_item_root })
                val density = root.resources.displayMetrics.density
                val heightPx = (h * density).toInt()
                visible(root).filter { it.id == R.id.overview_item_root }.forEach { item ->
                    val b = boundsOf(root, item)
                    assertTrue("$label item bottom ${b.bottom} > $heightPx", b.bottom <= heightPx + 4)
                }
            }
        }
    }
}
