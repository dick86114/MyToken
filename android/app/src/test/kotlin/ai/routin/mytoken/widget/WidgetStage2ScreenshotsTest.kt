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
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 阶段 2（方向 F + 排序）截图生成器：仅当设置 `MYTOKEN_WIDGET_STAGE2_DIR` 时输出，平时直接返回。
 * 输出目录结构：
 * - `f/`：方向 F 全档位 × fontScale × 浅/深 × 项数 × 状态 × 内容混排；
 * - `sorting/`：自动（风险优先）vs 手动顺序（浅/深、多档位、AllEnabled/Manual 选择）；
 * - `overview_bounds_f.tsv` / `sorting_order.tsv`：Robolectric 实测几何与渲染顺序（供 verify script 对照，不靠肉眼看图）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetStage2ScreenshotsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun ctx(fs: Float): Context {
        if (fs == 1f) return context
        val c = Configuration(context.resources.configuration).apply { fontScale = fs }
        return context.createConfigurationContext(c)
    }

    private fun pool(): List<WidgetSnapshotCredential> = listOf(
        WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Volcengine, name = "火山方舟华东生产环境团队主账号", sortOrder = 0),
            listOf(
                WidgetTestFixtures.progress("five-hour", "5 小时用量", 100, health = UsageMetricHealthState.Critical),
                WidgetTestFixtures.progress("weekly", "每周用量", 82, health = UsageMetricHealthState.Warning),
                WidgetTestFixtures.progress("monthly", "每月用量", 96, health = UsageMetricHealthState.Critical),
            ),
        ),
        WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Glm, name = "GLM", sortOrder = 1),
            listOf(WidgetTestFixtures.progress("five-hour", "5 小时用量", 22)),
        ),
        WidgetTestFixtures.balanceCredential(
            name = "DeepSeek 企业预付充值账户",
            total = "1234567.89",
            toppedUp = "1000000.00",
            granted = "234567.89",
        ).copy(sortOrder = 2),
        WidgetTestFixtures.balanceCredential(name = "DeepSeek 充值", total = "12.40", toppedUp = "10.00", granted = "2.40").copy(sortOrder = 3),
        WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.Grsai, name = "Grsai 设计团队主账号", sortOrder = 4),
            listOf(
                WidgetTestFixtures.balance("3800", currency = "积分", label = "剩余积分"),
                WidgetTestFixtures.valueMetric("key-remaining", "本 Key 剩余积分", "1200", currency = "积分"),
            ),
        ),
        WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.NewAPI, name = "New API · 自建", sortOrder = 5),
            listOf(
                WidgetTestFixtures.valueMetric("today", "今日", "12.30"),
                WidgetTestFixtures.valueMetric("day24", "24h", "45.60"),
                WidgetTestFixtures.valueMetric("d7", "7d", "210.00"),
                WidgetTestFixtures.valueMetric("d30", "30d", "880.00"),
            ),
        ),
        WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.OpenDesign, name = "OpenDesign 团队", sortOrder = 6),
            listOf(
                WidgetTestFixtures.progress("period-2592000", "30 天用量", 73),
                WidgetTestFixtures.progress("bonus-bonus", "加油包额度", 12),
            ),
        ),
        WidgetTestFixtures.snapCredential(
            WidgetTestFixtures.credential(ProviderId.DeepSeek, name = "认证失败凭证", sortOrder = 7),
            listOf(WidgetTestFixtures.progress("five-hour", "5 小时用量", 33)),
            attempt = WidgetAttemptResult.Auth,
        ),
    )

    private fun stateSnapshot(state: WidgetDisplayState, creds: List<WidgetSnapshotCredential>): Pair<WidgetSnapshot, WidgetConfig> {
        val manual = WidgetConfig(
            kind = WidgetKind.Overview,
            overviewSource = WidgetOverviewSource.Manual,
            overviewCredentialIds = creds.map { UUID.fromString(it.id) },
        )
        val all = WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled)
        return when (state) {
            WidgetDisplayState.Unconfigured -> WidgetTestFixtures.snapshot(emptyList()) to
                WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.Manual, overviewCredentialIds = emptyList())
            WidgetDisplayState.Disabled -> WidgetTestFixtures.snapshot(creds.map { it.copy(isEnabled = false) }) to manual
            WidgetDisplayState.Stale -> WidgetTestFixtures.snapshot(creds.map { it.copy(isStale = true) }) to all
            WidgetDisplayState.Refreshing -> WidgetTestFixtures.snapshot(creds, refreshStartedAt = WidgetTestFixtures.NOW - 1000L) to all
            WidgetDisplayState.Failed -> WidgetTestFixtures.snapshot(creds.map { it.copy(lastAttemptResult = WidgetAttemptResult.Network, isStale = true) }) to all
            WidgetDisplayState.AuthFailed -> WidgetTestFixtures.snapshot(creds.map { it.copy(lastAttemptResult = WidgetAttemptResult.Auth) }) to all
            WidgetDisplayState.NoData -> WidgetTestFixtures.snapshot(
                creds.map {
                    WidgetPresentationBuilder.buildCredential(
                        WidgetTestFixtures.credential(ProviderId.Glm, name = it.name, id = UUID.fromString(it.id), sortOrder = it.sortOrder),
                        snapshot = null,
                        lastAttemptResult = WidgetAttemptResult.Network,
                    )
                },
            ) to all
            WidgetDisplayState.NoMetrics -> WidgetTestFixtures.snapshot(
                creds.map {
                    val c = WidgetTestFixtures.credential(ProviderId.Glm, name = it.name, id = UUID.fromString(it.id), sortOrder = it.sortOrder)
                    WidgetPresentationBuilder.buildCredential(c, snapshot = WidgetTestFixtures.snapshot(c, emptyList()))
                },
            ) to all
            else -> WidgetTestFixtures.snapshot(creds) to all
        }
    }

    private fun request(
        creds: List<WidgetSnapshotCredential>,
        tier: WidgetTier,
        w: Int,
        h: Int,
        fs: Float,
        dark: Boolean,
        state: WidgetDisplayState = WidgetDisplayState.Normal,
        config: WidgetConfig? = null,
        snapshot: WidgetSnapshot? = null,
    ): WidgetRenderRequest {
        val (stateSnap, stateConfig) = stateSnapshot(state, creds)
        return WidgetRenderRequest(
            context = ctx(fs),
            appWidgetId = 42,
            kind = WidgetKind.Overview,
            tier = tier,
            config = config ?: stateConfig,
            snapshot = snapshot ?: stateSnap,
            theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, dark),
            fontScale = fs,
            nowMs = WidgetTestFixtures.NOW,
            widthDp = w,
            heightDp = h,
        )
    }

    private fun inflate(req: WidgetRenderRequest): View {
        val rv = WidgetRenderer.render(req)
        val c = req.context
        val view = rv.apply(c, FrameLayout(c))
        val d = c.resources.displayMetrics.density
        val w = (req.widthDp * d).toInt()
        val h = (req.heightDp * d).toInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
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

    private fun boundsOf(root: View, target: View): IntArray {
        var left = 0
        var top = 0
        var cur: View? = target
        while (cur != null && cur !== root) {
            left += cur.left
            top += cur.top
            cur = cur.parent as? View
        }
        return intArrayOf(left, top, left + target.width, top + target.height)
    }

    private val boundsRows = mutableListOf(
        "file\twidth\theight\tfs\tdark\tcount\tstate\tprofile\tplanCols\tplanRows\tscale\titemHeightDp\titemHeightsPx\titemWidthsPx\ttopsPx\tleftsPx\trowGapDp\tcolGapDp\tpadDp\tbarCells\tbarHeightsPx\taliasOrder"
    )

    private fun capture(dir: File, req: WidgetRenderRequest, name: String, dark: Boolean, state: WidgetDisplayState = WidgetDisplayState.Normal) {
        val view = inflate(req)
        val d = view.resources.displayMetrics.density
        val w = (req.widthDp * d).toInt()
        val h = (req.heightDp * d).toInt()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(if (dark) 0xFF20242C.toInt() else 0xFFD7DDE8.toInt())
        view.draw(canvas)
        val file = File(dir, "$name.png")
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        assertTrue("stage2 screenshot ${file.name} written", file.length() > 0)

        val plan = WidgetRenderer.overviewPlanFor(req)
        val items = visible(view).filter { it.id == R.id.overview_item_root }
        val bs = items.map { boundsOf(view, it) }
        val topOffsets = items.mapIndexed { i, item ->
            val rowA = visible(item).firstOrNull { it.id == R.id.item_row_a }
            if (rowA != null) boundsOf(view, rowA)[1] - bs[i][1] else -1
        }
        val bars = visible(view).filter { it.id == R.id.item_bar }
        val barHeights = bars.map { it.height }.distinct().sorted().joinToString(",")
        val aliases = items.map { item ->
            item.contentDescription?.toString()?.substringBefore("，").orEmpty()
        }
        boundsRows += listOf(
            name, "${req.widthDp}", "${req.heightDp}", "%.1f".format(req.fontScale), if (dark) "dark" else "light",
            "${items.size}", state.name.lowercase(), plan.profile.name, "${plan.columns}", "${plan.rows}",
            "%.2f".format(plan.scale), "%.2f".format(plan.itemHeightDp),
            bs.joinToString(",") { "${it[3] - it[1]}" },
            bs.joinToString(",") { "${it[2] - it[0]}" },
            bs.joinToString(",") { "${it[1]}" },
            bs.joinToString(",") { "${it[0]}" },
            "${plan.rowGapDp}", "${plan.columnGapDp}", "${plan.padStartDp}", "${plan.barCells}", barHeights,
            aliases.joinToString("|"),
        ).joinToString("\t")
    }

    @Test
    fun `generate stage2 direction F screenshots and sorting comparison`() {
        val base = System.getenv("MYTOKEN_WIDGET_STAGE2_DIR") ?: return
        val root = File(base)
        val fDir = File(root, "f").apply { mkdirs() }
        val sortingDir = File(root, "sorting").apply { mkdirs() }
        val creds = pool()

        // 1) 全档位 × fontScale × 浅/深 × 项数（1/2/4/6/8，混排内容池按顺序截取）。
        val sizes = listOf(
            Triple(WidgetTier.Grid4, 300, 300),
            Triple(WidgetTier.Grid4, 300, 200),
            Triple(WidgetTier.Grid2, 300, 148),
            Triple(WidgetTier.Grid2, 300, 130),
            Triple(WidgetTier.Grid2, 300, 110),
            Triple(WidgetTier.Card, 148, 148),
            Triple(WidgetTier.Strip, 300, 80),
            Triple(WidgetTier.Micro, 70, 70),
        )
        sizes.forEach { (tier, w, h) ->
            listOf(1f, 1.3f, 2.0f).forEach { fs ->
                listOf(false, true).forEach { dark ->
                    listOf(1, 2, 4, 6, 8).forEach { count ->
                        val chosen = creds.take(count)
                        val req = request(chosen, tier, w, h, fs, dark)
                        capture(fDir, req, "f_${w}x${h}_fs${fs}_${if (dark) "dark" else "light"}_n${count}", dark)
                    }
                }
            }
        }

        // 2) 状态矩阵（9 状态 × 主要尺寸 × 8 项 × 浅/深）。
        val stateSizes = listOf(
            Triple(WidgetTier.Grid4, 300, 300),
            Triple(WidgetTier.Grid4, 300, 200),
            Triple(WidgetTier.Grid2, 300, 148),
            Triple(WidgetTier.Card, 148, 148),
            Triple(WidgetTier.Micro, 70, 70),
        )
        listOf(
            WidgetDisplayState.Normal, WidgetDisplayState.Refreshing, WidgetDisplayState.Failed,
            WidgetDisplayState.AuthFailed, WidgetDisplayState.Disabled, WidgetDisplayState.Stale,
            WidgetDisplayState.NoData, WidgetDisplayState.NoMetrics, WidgetDisplayState.Unconfigured,
        ).forEach { state ->
            stateSizes.forEach { (tier, w, h) ->
                listOf(false, true).forEach { dark ->
                    val req = request(creds, tier, w, h, 1f, dark, state = state)
                    capture(fDir, req, "state_${state.name.lowercase()}_${w}x${h}_${if (dark) "dark" else "light"}", dark, state)
                }
            }
        }

        // 3) 内容专项：单条内容（长/短别名、3/1 周期、余额长短、积分、New API 四列、混排 4/8 项）。
        listOf(WidgetTier.Grid4, WidgetTier.Grid2, WidgetTier.Card, WidgetTier.Strip, WidgetTier.Micro).forEach { tier ->
            val (w, h) = when (tier) {
                WidgetTier.Strip -> 300 to 110
                WidgetTier.Micro -> 70 to 70
                else -> tier.designWidthDp to tier.designHeightDp
            }
            creds.forEachIndexed { index, cred ->
                listOf(false, true).forEach { dark ->
                    val req = request(listOf(cred), tier, w, h, 1f, dark)
                    capture(fDir, req, "content_${index}_${w}x${h}_${if (dark) "dark" else "light"}", dark)
                }
            }
        }

        // 4) 排序对比：同一组 8 项，自动（风险优先）vs 手动顺序（手动顺序 = 与风险顺序明显不同的倒序），浅/深 × 多档位。
        val orderIds = creds.reversed().map { UUID.fromString(it.id) }
        val manualConfig = WidgetConfig(
            kind = WidgetKind.Overview,
            overviewSource = WidgetOverviewSource.AllEnabled,
            overviewSortMode = WidgetOverviewSortMode.Manual,
            overviewOrder = orderIds,
        )
        val autoConfig = WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled)
        val sortingSizes = listOf(
            Triple(WidgetTier.Grid4, 300, 300),
            Triple(WidgetTier.Grid4, 300, 200),
            Triple(WidgetTier.Grid2, 300, 148),
            Triple(WidgetTier.Grid2, 300, 110),
            Triple(WidgetTier.Card, 148, 148),
        )
        val orderRows = mutableListOf("file\tmode\twidth\theight\tdark\taliasOrder")
        sortingSizes.forEach { (tier, w, h) ->
            listOf(false, true).forEach { dark ->
                listOf("auto" to autoConfig, "manual" to manualConfig).forEach { (mode, cfg) ->
                    val req = request(creds, tier, w, h, 1f, dark, config = cfg, snapshot = WidgetTestFixtures.snapshot(creds))
                    val name = "sort_${mode}_${w}x${h}_${if (dark) "dark" else "light"}"
                    capture(sortingDir, req, name, dark)
                    val view = inflate(req)
                    val aliases = visible(view).filter { it.id == R.id.overview_item_root }.map { it.contentDescription?.toString()?.substringBefore("，").orEmpty() }
                    orderRows += listOf(name, mode, "$w", "$h", if (dark) "dark" else "light", aliases.joinToString("|")).joinToString("\t")
                }
            }
        }
        // 5) 手动选择 + 含停用项：手动顺序保留停用项在指定位置。
        val manualSelected = WidgetConfig(
            kind = WidgetKind.Overview,
            overviewSource = WidgetOverviewSource.Manual,
            overviewCredentialIds = listOf(creds[2], creds[7], creds[0]).map { UUID.fromString(it.id) },
            overviewSortMode = WidgetOverviewSortMode.Manual,
            overviewOrder = listOf(creds[7], creds[0], creds[2]).map { UUID.fromString(it.id) },
        )
        val manualSnap = WidgetTestFixtures.snapshot(creds.mapIndexed { index, c -> if (index == 7) c.copy(isEnabled = false) else c })
        listOf(false, true).forEach { dark ->
            val req = request(creds, WidgetTier.Grid4, 300, 300, 1f, dark, config = manualSelected, snapshot = manualSnap)
            capture(sortingDir, req, "sort_manual_selection_300x300_${if (dark) "dark" else "light"}", dark)
            val view = inflate(req)
            val aliases = visible(view).filter { it.id == R.id.overview_item_root }.map { it.contentDescription?.toString()?.substringBefore("，").orEmpty() }
            orderRows += listOf("sort_manual_selection_300x300_${if (dark) "dark" else "light"}", "manual-selection", "300", "300", if (dark) "dark" else "light", aliases.joinToString("|")).joinToString("\t")
        }

        File(root, "overview_bounds_f.tsv").writeText(boundsRows.joinToString("\n") + "\n")
        File(root, "sorting_order.tsv").writeText(orderRows.joinToString("\n") + "\n")
    }
}
