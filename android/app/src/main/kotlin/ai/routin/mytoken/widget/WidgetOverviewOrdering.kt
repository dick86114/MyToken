package ai.routin.mytoken.widget

import java.util.UUID

/** 配置页排序列表用的轻量排序键（UUID + 自动排序所需的天地/风险分）。 */
data class OverviewOrderKey(
    val id: UUID,
    val riskScore: Int,
    val sortOrder: Int,
)

/**
 * 总览条目排序（纯函数，可单测）：
 * - [WidgetOverviewSortMode.Auto]：现状风险优先——`riskScore` 升序（Unavailable 0 → Critical 2 → Warning 3 → Normal 4，
 *   无数据 1），同分按 `sortOrder` 升序；
 * - [WidgetOverviewSortMode.Manual]：按 `overviewOrder` 中列出的 id 顺序在前（重复 id 只取首次出现），
 *   未列出的凭证（新增 / 新启用 / 旧配置缺失）按自动规则追加在后；
 * - 排序只改变顺序，不改变风险着色与内容；
 * - 全选（AllEnabled）与手动选择（Manual）共用同一策略：AllEnabled 时“已选”= 全部启用凭证，
 *   手动顺序中列出的按序在前，未列出的按自动规则追加；手动选择时未列出的已选凭证同理兜底。
 */
object OverviewOrdering {
    private val autoComparator: Comparator<WidgetSnapshotCredential> =
        compareBy<WidgetSnapshotCredential>({ it.riskScore }, { it.sortOrder })

    fun order(
        selected: List<WidgetSnapshotCredential>,
        sortMode: WidgetOverviewSortMode,
        overviewOrder: List<UUID>,
    ): List<WidgetSnapshotCredential> {
        if (sortMode == WidgetOverviewSortMode.Auto || overviewOrder.isEmpty()) {
            return selected.sortedWith(autoComparator)
        }
        val byId = selected.associateBy { it.id }
        val result = ArrayList<WidgetSnapshotCredential>(selected.size)
        val used = HashSet<String>()
        overviewOrder.forEach { id ->
            val key = id.toString()
            val credential = byId[key]
            if (credential != null && used.add(key)) result += credential
        }
        selected.asSequence()
            .filter { it.id !in used }
            .sortedWith(autoComparator)
            .forEach { result += it }
        return result
    }

    fun order(selected: List<WidgetSnapshotCredential>, config: WidgetConfig): List<WidgetSnapshotCredential> =
        order(selected, config.overviewSortMode, config.overviewOrder)

    /** 配置页排序列表用：按 (riskScore, sortOrder) 与手动顺序产出最终 id 顺序。 */
    fun orderKeys(
        keys: List<OverviewOrderKey>,
        sortMode: WidgetOverviewSortMode,
        overviewOrder: List<UUID>,
    ): List<OverviewOrderKey> {
        val auto = compareBy<OverviewOrderKey>({ it.riskScore }, { it.sortOrder })
        if (sortMode == WidgetOverviewSortMode.Auto || overviewOrder.isEmpty()) {
            return keys.sortedWith(auto)
        }
        val byId = keys.associateBy { it.id }
        val result = ArrayList<OverviewOrderKey>(keys.size)
        val used = HashSet<UUID>()
        overviewOrder.forEach { id ->
            val key = byId[id]
            if (key != null && used.add(id)) result += key
        }
        keys.asSequence()
            .filter { it.id !in used }
            .sortedWith(auto)
            .forEach { result += it }
        return result
    }
}
