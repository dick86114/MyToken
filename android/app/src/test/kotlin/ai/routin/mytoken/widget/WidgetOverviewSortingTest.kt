package ai.routin.mytoken.widget

import ai.routin.mytoken.R
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 总览排序（自动/手动）：
 * - 纯函数 [OverviewOrdering]：Auto = 风险优先（现状）；Manual = overviewOrder，未列出按自动规则兜底；
 * - 全选 / 手动选择、缺失 id / 新增 id / 空列表 / 重复 id / 已停用凭证；
 * - [OverviewSortUi]：配置页手动列表与上移/下移边界；
 * - 渲染顺序断言：Manual 下 RemoteViews 条目别名顺序符合 overviewOrder、Auto 不变、排序不改颜色；
 * - [WidgetConfigStore]：新字段往返、旧 JSON 缺省、未知枚举回落、prune 过滤 overviewOrder。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetOverviewSortingTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun cred(
        name: String,
        sortOrder: Int,
        risk: UsageMetricHealthState = UsageMetricHealthState.Normal,
        percent: Int = 22,
        enabled: Boolean = true,
        provider: ProviderId = ProviderId.Glm,
    ): WidgetSnapshotCredential = WidgetTestFixtures.snapCredential(
        WidgetTestFixtures.credential(provider, name = name, sortOrder = sortOrder),
        listOf(WidgetTestFixtures.progress("five-hour", "5 小时用量", percent, health = risk)),
        enabled = enabled,
    )

    private fun uuid(c: WidgetSnapshotCredential): UUID = UUID.fromString(c.id)

    // ------------------------------------------------------------------ pure ordering

    @Test
    fun `auto mode keeps risk first then sort order`() {
        val normal = cred("普通", 0)
        val critical = cred("严重", 5, UsageMetricHealthState.Critical, 96)
        val warning = cred("警告", 3, UsageMetricHealthState.Warning, 82)
        val auto = OverviewOrdering.order(listOf(normal, warning, critical), WidgetOverviewSortMode.Auto, emptyList())
        assertEquals(listOf("严重", "警告", "普通"), auto.map { it.name })
        // 传入非空 overviewOrder 但模式为 Auto 时同样按风险优先（旧配置/切换回自动行为不变）。
        val autoWithOrder = OverviewOrdering.order(
            listOf(normal, warning, critical),
            WidgetOverviewSortMode.Auto,
            listOf(uuid(normal), uuid(warning), uuid(critical)),
        )
        assertEquals(listOf("严重", "警告", "普通"), autoWithOrder.map { it.name })
    }

    @Test
    fun `manual mode follows overview order and keeps risk colors independent`() {
        val normal = cred("普通", 0)
        val critical = cred("严重", 5, UsageMetricHealthState.Critical, 96)
        val warning = cred("警告", 3, UsageMetricHealthState.Warning, 82)
        val mode = WidgetOverviewSortMode.Manual
        assertEquals(
            listOf("普通", "严重", "警告"),
            OverviewOrdering.order(listOf(normal, warning, critical), mode, listOf(uuid(normal), uuid(critical), uuid(warning))).map { it.name },
        )
        assertEquals(
            listOf("警告", "普通", "严重"),
            OverviewOrdering.order(listOf(normal, warning, critical), mode, listOf(uuid(warning), uuid(normal), uuid(critical))).map { it.name },
        )
    }

    @Test
    fun `manual mode falls back to auto rule for missing new and duplicate ids`() {
        val normal = cred("普通", 0)
        val critical = cred("严重", 5, UsageMetricHealthState.Critical, 96)
        val warning = cred("警告", 3, UsageMetricHealthState.Warning, 82)
        val newOne = cred("新增", 9)
        val newCritical = cred("新增严重", 8, UsageMetricHealthState.Critical, 97)
        val missing = UUID.randomUUID()
        val mode = WidgetOverviewSortMode.Manual

        // 空列表 → 全部按自动规则（风险优先）。
        assertEquals(
            listOf("严重", "警告", "普通"),
            OverviewOrdering.order(listOf(normal, warning, critical), mode, emptyList()).map { it.name },
        )
        // 缺失 id 忽略；未列出的新增凭证按自动规则（风险优先）追加在后。
        val withMissing = OverviewOrdering.order(
            listOf(normal, warning, critical, newOne, newCritical),
            mode,
            listOf(missing, uuid(warning), uuid(normal)),
        )
        assertEquals(listOf("警告", "普通", "严重", "新增严重", "新增"), withMissing.map { it.name })
        // 重复 id 只取首次出现，不丢不重。
        val withDup = OverviewOrdering.order(
            listOf(normal, critical, warning),
            mode,
            listOf(uuid(normal), uuid(normal), uuid(critical), uuid(normal)),
        )
        assertEquals(listOf("普通", "严重", "警告"), withDup.map { it.name })
        // 列表里只有部分 id（旧配置/新增）→ 其余按自动规则。
        assertEquals(
            listOf("警告", "严重", "普通"),
            OverviewOrdering.order(listOf(normal, warning, critical), mode, listOf(uuid(warning))).map { it.name },
        )
    }

    @Test
    fun `manual mode works for all enabled and manual selection including disabled credentials`() {
        val a = cred("启用 A", 0)
        val b = cred("启用 B", 1)
        val disabled = cred("已停用 C", 2, enabled = false)
        val mode = WidgetOverviewSortMode.Manual
        // 全选（AllEnabled）：候选 = 启用凭证；手动顺序列出的按序在前，未列出的启用凭证按自动规则追加。
        val allEnabled = OverviewOrdering.order(
            listOf(a, b),
            WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled, overviewSortMode = mode, overviewOrder = listOf(uuid(b))),
        )
        assertEquals(listOf("启用 B", "启用 A"), allEnabled.map { it.name })
        // 手动选择（Manual）：已选凭证含已停用项也展示（显示「已停用」）且按 overviewOrder 排。
        val manual = OverviewOrdering.order(
            listOf(a, disabled, b),
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = listOf(uuid(disabled), uuid(a), uuid(b)),
                overviewSortMode = mode,
                overviewOrder = listOf(uuid(disabled), uuid(b)),
            ),
        )
        assertEquals(listOf("已停用 C", "启用 B", "启用 A"), manual.map { it.name })
    }

    @Test
    fun `sort ui helper orders displays and moves with boundary no-ops`() {
        val ids = listOf(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
        // 空 overviewOrder：按当前展示顺序；列出部分：列出的按序在前，其余按当前顺序追加。
        assertEquals(ids, OverviewSortUi.displayedOrder(ids, emptyList()))
        val partial = listOf(ids[2], UUID.randomUUID(), ids[0])
        assertEquals(listOf(ids[2], ids[0], ids[1], ids[3]), OverviewSortUi.displayedOrder(ids, partial))
        // 上移/下移边界：首项上移 = no-op；末项下移 = no-op；中间互换。
        val order = OverviewSortUi.displayedOrder(ids, emptyList())
        assertEquals(order, OverviewSortUi.move(ids, order, ids[0], -1))
        assertEquals(order, OverviewSortUi.move(ids, order, ids[3], +1))
        assertEquals(listOf(ids[1], ids[0], ids[2], ids[3]), OverviewSortUi.move(ids, order, ids[1], -1))
        assertEquals(listOf(ids[0], ids[2], ids[1], ids[3]), OverviewSortUi.move(ids, order, ids[1], +1))
        // normalizeOrder 清理不在展示集合的 id、保留已列顺序并补齐未列出的展示凭证。
        val removed = UUID.randomUUID()
        assertEquals(
            listOf(ids[1], ids[0], ids[2], ids[3]),
            OverviewSortUi.normalizeOrder(ids, listOf(ids[1], removed, ids[0])),
        )
        assertEquals(ids, OverviewSortUi.normalizeOrder(ids, emptyList()))
    }

    @Test
    fun `order keys helper mirrors credential ordering for config page`() {
        val keys = listOf(
            OverviewOrderKey(UUID.randomUUID(), riskScore = 4, sortOrder = 0),
            OverviewOrderKey(UUID.randomUUID(), riskScore = 2, sortOrder = 5),
            OverviewOrderKey(UUID.randomUUID(), riskScore = 3, sortOrder = 3),
        )
        assertEquals(listOf(keys[1], keys[2], keys[0]), OverviewOrdering.orderKeys(keys, WidgetOverviewSortMode.Auto, emptyList()))
        assertEquals(
            listOf(keys[0], keys[1], keys[2]),
            OverviewOrdering.orderKeys(keys, WidgetOverviewSortMode.Manual, listOf(keys[0].id, keys[1].id)),
        )
    }

    // ------------------------------------------------------------------ config store persistence

    @Test
    fun `config store round trips sort mode and order`() {
        val prefs = context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = WidgetConfigStore(context)
        val ids = (0 until 3).map { UUID.randomUUID() }
        val config = WidgetConfig(
            kind = WidgetKind.Overview,
            overviewSource = WidgetOverviewSource.Manual,
            overviewCredentialIds = listOf(ids[2], ids[0]),
            overviewSortMode = WidgetOverviewSortMode.Manual,
            overviewOrder = listOf(ids[2], ids[0], ids[1]),
        )
        store.save(5, config)
        val loaded = store.load(5, WidgetKind.Overview)
        assertEquals(config, loaded)
        val raw = JSONObject(prefs.getString("config_5", null)!!)
        assertEquals("Manual", raw.getString("overviewSortMode"))
        assertEquals(listOf(ids[2].toString(), ids[0].toString(), ids[1].toString()), (0 until raw.getJSONArray("overviewOrder").length()).map { raw.getJSONArray("overviewOrder").getString(it) })
    }

    @Test
    fun `old json without sort keys defaults to auto and empty order while keeping other fields`() {
        val prefs = context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        val oldJson = """
            {
              "kind": "Overview",
              "credentialId": null,
              "overviewCredentialIds": ["$first", "$second"],
              "overviewSource": "Manual",
              "themeMode": "Dark",
              "autoRefreshInterval": "Min60"
            }
        """.trimIndent()
        prefs.edit().putString("config_31", oldJson).commit()
        val loaded = WidgetConfigStore(context).load(31, WidgetKind.Overview)
        assertEquals(WidgetOverviewSortMode.Auto, loaded.overviewSortMode)
        assertEquals(emptyList<UUID>(), loaded.overviewOrder)
        assertEquals(listOf(first, second), loaded.overviewCredentialIds)
        assertEquals(WidgetOverviewSource.Manual, loaded.overviewSource)
        assertEquals(WidgetThemeMode.Dark, loaded.themeMode)
        assertEquals(WidgetAutoRefreshInterval.Min60, loaded.autoRefreshInterval)
        // 旧 JSON 原样保留（不主动改写配置键）。
        assertFalse(JSONObject(prefs.getString("config_31", null)!!).has("overviewSortMode"))
    }

    @Test
    fun `unknown enum value and malformed order entries fall back safely`() {
        val prefs = context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val good = UUID.randomUUID()
        val weird = """
            {
              "kind": "Overview",
              "overviewSource": "Manual",
              "overviewCredentialIds": ["$good"],
              "overviewSortMode": "Random",
              "overviewOrder": ["not-a-uuid", "", "$good", 42, null]
            }
        """.trimIndent()
        prefs.edit().putString("config_32", weird).commit()
        val loaded = WidgetConfigStore(context).load(32, WidgetKind.Overview)
        assertEquals(WidgetOverviewSortMode.Auto, loaded.overviewSortMode)
        assertEquals(listOf(good), loaded.overviewOrder)
    }

    @Test
    fun `prune missing credentials filters overview order and keeps rest`() {
        val prefs = context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = WidgetConfigStore(context)
        val keep = UUID.randomUUID()
        val drop = UUID.randomUUID()
        store.save(
            7,
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = listOf(keep, drop),
                overviewSortMode = WidgetOverviewSortMode.Manual,
                overviewOrder = listOf(drop, keep),
            ),
        )
        store.pruneMissingCredentials(setOf(keep))
        val loaded = store.load(7, WidgetKind.Overview)
        assertEquals(listOf(keep), loaded.overviewCredentialIds)
        assertEquals(listOf(keep), loaded.overviewOrder)
        assertEquals(WidgetOverviewSortMode.Manual, loaded.overviewSortMode)
    }

    @Test
    fun `manual overview cap and distinct behavior does not regress`() {
        val prefs = context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = WidgetConfigStore(context)
        val ids = List(10) { UUID.randomUUID() }
        store.save(
            9,
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewCredentialIds = ids + ids.first(),
                overviewOrder = ids + ids.first(),
            ),
        )
        val loaded = store.load(9, WidgetKind.Overview)
        assertEquals(ids.take(8), loaded.overviewCredentialIds)
        assertEquals(ids, loaded.overviewOrder)
    }

    // ------------------------------------------------------------------ rendered order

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

    private fun collectVisible(root: View): List<View> {
        val out = mutableListOf<View>()
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun request(
        credentials: List<WidgetSnapshotCredential>,
        config: WidgetConfig,
        tier: WidgetTier = WidgetTier.Grid4,
        dark: Boolean = false,
        widthDp: Int = tier.designWidthDp,
        heightDp: Int = tier.designHeightDp,
    ): WidgetRenderRequest = WidgetRenderRequest(
        context = context,
        appWidgetId = 42,
        kind = WidgetKind.Overview,
        tier = tier,
        config = config,
        snapshot = WidgetTestFixtures.snapshot(credentials),
        theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, dark),
        fontScale = 1f,
        nowMs = WidgetTestFixtures.NOW,
        widthDp = widthDp,
        heightDp = heightDp,
    )

    private fun aliasOrder(request: WidgetRenderRequest): List<String> {
        val root = inflate(request)
        return collectVisible(root).filter { it.id == R.id.item_alias }.map { (it as TextView).text.toString() }
    }

    @Test
    fun `manual order renders remote views in overview order while auto stays risk first`() {
        val normal = cred("普通", 0, percent = 22)
        val critical = cred("严重", 5, UsageMetricHealthState.Critical, 96)
        val warning = cred("警告", 3, UsageMetricHealthState.Warning, 82)
        val creds = listOf(normal, warning, critical)
        val autoCfg = WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled)
        assertEquals(listOf("严重", "警告", "普通"), aliasOrder(request(creds, autoCfg)))
        val manualCfg = WidgetConfig(
            kind = WidgetKind.Overview,
            overviewSource = WidgetOverviewSource.AllEnabled,
            overviewSortMode = WidgetOverviewSortMode.Manual,
            overviewOrder = listOf(uuid(normal), uuid(warning), uuid(critical)),
        )
        assertEquals(listOf("普通", "警告", "严重"), aliasOrder(request(creds, manualCfg)))
        // 300×148（stack2 双列）同样按行优先顺序：第 1 项左上。
        val manualGrid2 = aliasOrder(request(creds + listOf(cred("第四", 9), cred("第五", 10)), manualCfg, tier = WidgetTier.Grid2))
        assertEquals(listOf("普通", "警告", "严重", "第四", "第五"), manualGrid2)
    }

    @Test
    fun `manual order keeps alert colours with the credential not the position`() {
        val normal = cred("普通", 0, percent = 22)
        val critical = cred("严重", 5, UsageMetricHealthState.Critical, 96)
        val warning = cred("警告", 3, UsageMetricHealthState.Warning, 82)
        val creds = listOf(normal, warning, critical)
        val cfg = WidgetConfig(
            kind = WidgetKind.Overview,
            overviewSource = WidgetOverviewSource.AllEnabled,
            overviewSortMode = WidgetOverviewSortMode.Manual,
            overviewOrder = listOf(uuid(normal), uuid(critical), uuid(warning)),
        )
        val root = inflate(request(creds, cfg))
        val theme = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false)
        val items = collectVisible(root).filter { it.id == R.id.overview_item_root }
        assertEquals(listOf("普通", "严重", "警告"), items.map { item ->
            collectVisible(item).first { it.id == R.id.item_alias }.let { (it as TextView).text.toString() }
        })
        // 第 2 项「严重」96% critical；第 3 项「警告」82% warning；第 1 项「普通」22% ink。
        val pctOfItem = items.map { item ->
            collectVisible(item).first { it.id == R.id.item_lead }.let { (it as TextView) to it.text.toString() }
        }
        assertEquals(theme.ink, pctOfItem[0].first.currentTextColor)
        assertEquals("96%", pctOfItem[1].second)
        assertEquals(theme.critical, pctOfItem[1].first.currentTextColor)
        assertEquals("82%", pctOfItem[2].second)
        assertEquals(theme.warning, pctOfItem[2].first.currentTextColor)
        // 自动模式同一组凭证颜色一致，只是位置不同。
        val autoRoot = inflate(request(creds, WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled)))
        val autoItems = collectVisible(autoRoot).filter { it.id == R.id.overview_item_root }
        val autoColors = autoItems.associate { item ->
            val alias = collectVisible(item).first { it.id == R.id.item_alias }.let { (it as TextView).text.toString() }
            val lead = collectVisible(item).first { it.id == R.id.item_lead } as TextView
            alias to (lead.currentTextColor to lead.text.toString())
        }
        assertEquals(theme.critical to "96%", autoColors["严重"])
        assertEquals(theme.warning to "82%", autoColors["警告"])
        assertEquals(theme.ink to "22%", autoColors["普通"])
    }

    @Test
    fun `all enabled with manual order appends newly enabled credentials by auto rule`() {
        val a = cred("A", 0)
        val b = cred("B", 1)
        val newNormal = cred("新增普通", 5)
        val newCritical = cred("新增严重", 6, UsageMetricHealthState.Critical, 97)
        val cfg = WidgetConfig(
            kind = WidgetKind.Overview,
            overviewSource = WidgetOverviewSource.AllEnabled,
            overviewSortMode = WidgetOverviewSortMode.Manual,
            overviewOrder = listOf(uuid(b)),
        )
        // 全选模式下新增启用的凭证追加在后（按自动规则：风险优先），已列出的 B 在前。
        assertEquals(
            listOf("B", "新增严重", "A", "新增普通"),
            aliasOrder(request(listOf(a, b, newNormal, newCritical), cfg)),
        )
    }

    @Test
    fun `manual selection mode renders disabled selected credentials in overview order`() {
        val a = cred("A", 0)
        val disabled = cred("已停用 C", 2, enabled = false)
        val b = cred("B", 1)
        val cfg = WidgetConfig(
            kind = WidgetKind.Overview,
            overviewSource = WidgetOverviewSource.Manual,
            overviewCredentialIds = listOf(uuid(disabled), uuid(a), uuid(b)),
            overviewSortMode = WidgetOverviewSortMode.Manual,
            overviewOrder = listOf(uuid(disabled), uuid(b)),
        )
        assertEquals(listOf("已停用 C", "B", "A"), aliasOrder(request(listOf(a, disabled, b), cfg)))
    }

    @Test
    fun `deleted credential and empty order are tolerated in rendering`() {
        val a = cred("A", 0)
        val b = cred("B", 1)
        val deleted = UUID.randomUUID()
        val cfg = WidgetConfig(
            kind = WidgetKind.Overview,
            overviewSource = WidgetOverviewSource.Manual,
            overviewCredentialIds = listOf(uuid(a), uuid(b)),
            overviewSortMode = WidgetOverviewSortMode.Manual,
            overviewOrder = listOf(deleted, uuid(b)),
            themeMode = WidgetThemeMode.FollowApp,
        )
        assertEquals(listOf("B", "A"), aliasOrder(request(listOf(a, b), cfg)))
        // 列出的凭证被取消勾选（不在 selected 中）也不出现。
        val onlyA = WidgetConfig(
            kind = WidgetKind.Overview,
            overviewSource = WidgetOverviewSource.Manual,
            overviewCredentialIds = listOf(uuid(a)),
            overviewSortMode = WidgetOverviewSortMode.Manual,
            overviewOrder = listOf(uuid(b), uuid(a)),
        )
        assertEquals(listOf("A"), aliasOrder(request(listOf(a, b), onlyA)))
    }
}
