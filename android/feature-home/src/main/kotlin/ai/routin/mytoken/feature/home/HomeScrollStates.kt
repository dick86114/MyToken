package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenMotion

import ai.routin.mytoken.domain.model.UsageCardDensity
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridItemInfo
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.delay

/** 首页四种滚动容器各自持有状态，离开首页再返回时保留位置。 */
@Stable
class HomeScrollStates(
    compact: LazyStaggeredGridState = LazyStaggeredGridState(),
    full: LazyListState = LazyListState(),
    fullWide: LazyStaggeredGridState = LazyStaggeredGridState(),
    minimal: LazyListState = LazyListState(),
) {
    var compact: LazyStaggeredGridState by mutableStateOf(compact)
        private set
    var full: LazyListState by mutableStateOf(full)
        private set
    var fullWide: LazyStaggeredGridState by mutableStateOf(fullWide)
        private set

    /** 极简模式单列列表；与简洁/完整各自保留滚动位置，切档不丢位置与排序。 */
    var minimal: LazyListState by mutableStateOf(minimal)
        private set

    /** 上一次瀑布流使用的凭证集合；只在集合变化时重建，保证返回首页仍保留滚动位置。 */
    private var lastCardSet: List<UUID>? = null

    /**
     * 瀑布流按「索引」记忆列分配（LazyStaggeredGridLaneInfo）：凭证集合变化（筛选/增删）
     * 后若沿用旧状态，剩余卡片会留在原列，中间留下空洞。集合变化时重建两套瀑布流状态，
     * 让新集合按最短列优先从最左列重新铺排；首次调用只记录集合，不打断滚动恢复。
     */
    fun syncCardSet(cardIds: List<UUID>) {
        val previous = lastCardSet
        lastCardSet = cardIds
        if (previous == null || previous == cardIds) return
        compact = LazyStaggeredGridState()
        fullWide = LazyStaggeredGridState()
    }
}

@Composable
fun rememberHomeScrollStates(): HomeScrollStates {
    val compact = rememberLazyStaggeredGridState()
    val full = rememberLazyListState()
    val fullWide = rememberLazyStaggeredGridState()
    val minimal = rememberLazyListState()
    return remember(compact, full, fullWide, minimal) {
        HomeScrollStates(compact, full, fullWide, minimal)
    }
}

internal enum class HomeScrollMode { MinimalList, CompactGrid, FullList, FullWideGrid }

internal fun homeScrollMode(
    density: UsageCardDensity,
    screenWidthDp: Int,
): HomeScrollMode = when {
    // 极简始终是单列单行列表，宽屏/平板也不铺成多列瀑布流。
    density.isMinimal() -> HomeScrollMode.MinimalList
    density.isCompact() -> HomeScrollMode.CompactGrid
    screenWidthDp >= 700 -> HomeScrollMode.FullWideGrid
    else -> HomeScrollMode.FullList
}

internal fun homeGridColumns(
    mode: HomeScrollMode,
    screenWidthDp: Int,
    fontScale: Float,
): Int = when (mode) {
    HomeScrollMode.MinimalList -> 1
    HomeScrollMode.FullList -> 1
    HomeScrollMode.FullWideGrid -> 2
    HomeScrollMode.CompactGrid -> when {
        // 动态字体放大到 1.3× 时，简洁模式退回单列，避免文字被压缩。
        fontScale >= 1.3f -> 1
        screenWidthDp >= 840 -> 4
        screenWidthDp >= 600 -> 3
        else -> 2
    }
}

internal fun homeGridTag(mode: HomeScrollMode, columns: Int): String = when (mode) {
    HomeScrollMode.MinimalList -> "home_list_minimal"
    HomeScrollMode.FullList -> "home_list_full"
    else -> "home_grid_${columns}_columns"
}

/**
 * 目标列表落页后头部应保持的收起量：
 * - 首卡已布局：按首卡负位移还原滚动量；
 * - 列表已有可见项但首卡不可见：已滚过首卡，头部完全收起；
 * - 目标页列表尚未布局（visibleItemsInfo 为空）：保持展开，避免关动画直跳非相邻档时
 *   头部被误判为完全收起、列表顶部却仍留出空白。
 */
internal fun collapseTargetForVisibleItems(
    maxPx: Float,
    firstCardOffset: Int?,
    hasVisibleItems: Boolean,
): Float = when {
    maxPx <= 0f -> 0f
    firstCardOffset != null -> (-firstCardOffset).toFloat().coerceIn(0f, maxPx)
    hasVisibleItems -> maxPx
    else -> 0f
}

/** 报告风险项定位：滚动到目标卡片并把卡片中心对准屏幕中心（含固定头部偏移）。 */
internal suspend fun locateCard(
    states: HomeScrollStates,
    mode: HomeScrollMode,
    index: Int,
    centerBiasPx: Float,
    durationMillis: Int = MyTokenMotion.locateMillis,
) {
    when (mode) {
        HomeScrollMode.MinimalList ->
            locateInList(states.minimal, index, centerBiasPx, durationMillis)
        HomeScrollMode.CompactGrid ->
            locateInStaggeredGrid(states.compact, index, centerBiasPx, durationMillis)
        HomeScrollMode.FullWideGrid ->
            locateInStaggeredGrid(states.fullWide, index, centerBiasPx, durationMillis)
        HomeScrollMode.FullList -> locateInList(states.full, index, centerBiasPx, durationMillis)
    }
}

internal suspend fun locateInStaggeredGrid(
    state: LazyStaggeredGridState,
    index: Int,
    centerBiasPx: Float,
    durationMillis: Int,
) {
    val item = ensureStaggeredItemVisible(state, index) ?: return
    val layout = state.layoutInfo
    val viewportCenter = layout.viewportSize.height / 2f
    // item.offset 不含 contentPadding；顶部留白（报告覆盖层高度）要补进来才是屏幕上的真实位置。
    val itemCenter = item.offset.y + layout.beforeContentPadding + item.size.height / 2f
    val delta = itemCenter - (viewportCenter - centerBiasPx)
    if (abs(delta) > 1f) {
        state.animateScrollBy(delta, tween(durationMillis, easing = FastOutSlowInEasing))
    }
}

/**
 * 先让目标项真正进入可视区再算居中位移。
 * Lazy 列表对未测量项的高度只是估算，一次 animateScrollToItem 可能落在目标之前，
 * 目标未组合时 visibleItemsInfo 里找不到它，直接放弃会表现为“定位没反应”。
 */
private suspend fun ensureStaggeredItemVisible(
    state: LazyStaggeredGridState,
    index: Int,
): LazyStaggeredGridItemInfo? {
    state.animateScrollToItem(index, 0)
    repeat(6) {
        state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.let { return it }
        delay(16)
    }
    // 估算落点不够时再直接定位一次，已测量的项会给出准确位置。
    state.scrollToItem(index, 0)
    repeat(6) {
        state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.let { return it }
        delay(16)
    }
    return state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
}

private suspend fun locateInList(state: LazyListState, index: Int, centerBiasPx: Float, durationMillis: Int) {
    val item = ensureListItemVisible(state, index) ?: return
    val layout = state.layoutInfo
    val viewportCenter = layout.viewportSize.height / 2f
    val itemCenter = item.offset + layout.beforeContentPadding + item.size / 2f
    val delta = itemCenter - (viewportCenter - centerBiasPx)
    if (abs(delta) > 1f) {
        state.animateScrollBy(delta, tween(durationMillis, easing = FastOutSlowInEasing))
    }
}

private suspend fun ensureListItemVisible(
    state: LazyListState,
    index: Int,
): LazyListItemInfo? {
    state.animateScrollToItem(index, 0)
    repeat(6) {
        state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.let { return it }
        delay(16)
    }
    state.scrollToItem(index, 0)
    repeat(6) {
        state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.let { return it }
        delay(16)
    }
    return state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
}
