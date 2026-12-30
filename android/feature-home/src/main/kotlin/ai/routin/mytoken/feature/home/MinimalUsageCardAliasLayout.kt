package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.Instant

/**
 * 极简模式别名列宽自适应布局（对齐 macOS PR #159；纯算术，同一帧内所有进度卡共用同一 M）：
 * - `M = clamp(ceil(maxAliasWidth + 1dp), aliasColumnMin(48dp), MAX_ALIAS(K))`；
 * - `MAX_ALIAS(K) = contentWidth − logo(44dp) − gap(10dp) − progressMin(K)`：
 *   K=3 时 progressMin(3) 即现网固定别名槽 72dp 下的进度区（3 列口径不变形，故 MAX_ALIAS(3)=72dp）；
 *   K=2 / K=1 相对现网分别放宽 32dp / 72dp（与 macOS 的 240/200 差值一致）→ MAX_ALIAS 104dp / 144dp；
 * - 进度区 `remaining = contentWidth − logo − gap − M`，n 列各 `(remaining − 10dp×(n−1)) / n`，1 列占满；
 * - 进度区左缘统一 `x = 44dp + M + 10dp = 54dp + M`（相对卡片左缘，卡左内距 0）；
 * - 无进度卡（纯余额 / 纯数值 / 4 列密排 / 空列表）回退现状常数 M=72dp（[MinimalAliasLayout.Legacy]）。
 */
internal data class MinimalAliasLayout(
    /** 当前可见列表内 1–3 列铺满进度卡的最大列数 K（0 表示回退现状）。 */
    val maxColumns: Int,
    /** 当前可见列表内别名自然宽最大值（dp，13.5sp 半粗单行测量）。 */
    val maxAliasWidthDp: Float,
    /** 全局别名列宽 M。 */
    val aliasColumnWidth: Dp,
    /** 无进度卡 / 未注入时的现状回退（M=72dp）。 */
    val isFallback: Boolean,
) {
    /** 进度区总宽 remaining = contentWidth − logo − gap − M。 */
    fun progressAreaWidth(contentWidth: Dp): Dp = (
        contentWidth -
            MinimalUsageCardMetrics.logoButtonWidth -
            MinimalUsageCardMetrics.leftRightGap -
            aliasColumnWidth
        ).coerceAtLeast(0.dp)

    /** n 列列宽：(remaining − 列距×(n−1)) / n；n=1 占满 remaining。 */
    fun columnWidth(
        columnCount: Int,
        contentWidth: Dp,
        spacing: Dp = MinimalUsageCardMetrics.columnSpacing,
    ): Dp {
        if (columnCount <= 0) return 0.dp
        val remaining = progressAreaWidth(contentWidth)
        val gaps = spacing * (columnCount - 1).toFloat()
        return ((remaining - gaps) / columnCount.toFloat()).coerceAtLeast(0.dp)
    }

    /** 进度区左缘相对卡片左缘：logo 触控宽 + M + 左右间距（卡左内距为 0）。 */
    val progressAreaLeft: Dp
        get() = MinimalUsageCardMetrics.logoButtonWidth +
            aliasColumnWidth +
            MinimalUsageCardMetrics.leftRightGap

    companion object {
        /** 现状固定别名槽 72dp（M=72、remaining=contentWidth−54−72、x=54+72）。 */
        val Legacy = MinimalAliasLayout(
            maxColumns = 0,
            maxAliasWidthDp = 0f,
            aliasColumnWidth = MinimalUsageCardMetrics.aliasSlotWidth,
            isFallback = true,
        )

        /** 由已测量的最大别名自然宽（dp）与最大进度列数 K 计算布局；K ≤ 0 回退现状。 */
        fun adaptiveLayout(
            maxAliasWidthDp: Float,
            maxColumns: Int,
            contentWidth: Dp,
        ): MinimalAliasLayout {
            if (maxColumns <= 0) return Legacy
            return MinimalAliasLayout(
                maxColumns = maxColumns,
                maxAliasWidthDp = maxAliasWidthDp,
                aliasColumnWidth = MinimalUsageCardMetrics.adaptiveAliasWidth(
                    maxAliasWidthDp = maxAliasWidthDp,
                    maxColumns = maxColumns,
                    contentWidth = contentWidth,
                ),
                isFallback = false,
            )
        }

        /** 按别名集合与测量的自然宽（dp）计算布局；空列表或 K ≤ 0 回退现状。 */
        fun adaptiveLayout(
            aliases: List<String>,
            maxColumns: Int,
            contentWidth: Dp,
            measureAliasWidthDp: (String) -> Float,
        ): MinimalAliasLayout {
            if (aliases.isEmpty() || maxColumns <= 0) return Legacy
            val maxWidth = aliases.maxOf { measureAliasWidthDp(it) }
            return adaptiveLayout(maxWidth, maxColumns, contentWidth)
        }

        /**
         * 按当前可见凭证列表计算：别名取全部可见凭证（含余额卡），
         * K 取 1–3 列铺满进度卡的最大列数；纯余额 / 纯数值 / 4 列密排 / 空列表 → 回退现状。
         */
        fun adaptiveLayout(
            cards: List<CredentialCardUi>,
            contentWidth: Dp,
            measureAliasWidthDp: (String) -> Float,
        ): MinimalAliasLayout {
            if (cards.isEmpty()) return Legacy
            val maxColumns = maxProgressColumns(cards)
            if (maxColumns <= 0) return Legacy
            return adaptiveLayout(
                aliases = cards.map { it.credential.name },
                maxColumns = maxColumns,
                contentWidth = contentWidth,
                measureAliasWidthDp = measureAliasWidthDp,
            )
        }

        /**
         * K = 当前可见列表内 1–3 列铺满进度卡的最大列数（列数取整卡列数 n）。
         * 4 列及以上走既有密排规则、纯余额 / 纯数值 / 空列表 / 无快照状态行不计入 → 0 回退。
         */
        fun maxProgressColumns(cards: List<CredentialCardUi>): Int = cards.maxOfOrNull { card ->
            val content = MinimalUsageCardPresentation.content(
                providerId = card.credential.providerId,
                metadata = card.credential.metadata,
                metrics = card.snapshot?.metrics.orEmpty(),
                now = Instant.EPOCH,
            )
            if (content is MinimalCardContent.Windows &&
                content.columns.size in 1..3 &&
                content.columns.any { it.presentation == UsageMetricPresentation.Progress }
            ) {
                content.columns.size
            } else {
                0
            }
        } ?: 0
    }
}

/**
 * 别名自然宽缓存：按别名字符串缓存测量结果（dp）；仅在新别名或字体缩放 / 密度变化
 * （fontKey 变化，清空重测）时触发测量，不在每帧 / onDraw 热路径反复测量。
 */
internal class MinimalAliasWidthCache {
    private var fontKey: String? = null
    private val cache = HashMap<String, Float>()

    /** 测试 / 诊断用：累计触发测量的别名次数。 */
    var measureCount: Int = 0
        private set

    fun widthDp(alias: String, fontKey: String, measureDp: (String) -> Float): Float {
        if (this.fontKey != fontKey) {
            cache.clear()
            this.fontKey = fontKey
        }
        return cache.getOrPut(alias) {
            measureCount += 1
            measureDp(alias)
        }
    }

    fun clear() {
        cache.clear()
        fontKey = null
        measureCount = 0
    }
}

/** 当前极简列表的别名自适应布局；未注入（卡片单独渲染 / 纯余额回退）时为 [MinimalAliasLayout.Legacy]。 */
internal val LocalMinimalAliasLayout = compositionLocalOf { MinimalAliasLayout.Legacy }

/**
 * 极简列表级自适应别名布局宿主：按当前可见凭证列表（别名与最大进度列数 K）与
 * 列表实际宽度（即卡片宽度）一次算出 `M' / remaining / x`，经 [LocalMinimalAliasLayout]
 * 下发给同帧全部极简卡；重命名 / 增删 / 筛选 / 切列表 / 字体缩放变化时自动重算。
 *
 * 别名自然宽用与身份区别名同字体的 [MyTokenType.minimalAlias] 单行测量（px→dp），按
 * [aliasCache] 缓存（别名 + 字体缩放 / 密度）；仅在列表别名或字体变化时测量，不在每帧热路径测量。
 */
@Composable
internal fun MinimalAliasLayoutHost(
    cards: List<CredentialCardUi>,
    modifier: Modifier = Modifier,
    aliasCache: MinimalAliasWidthCache = remember { MinimalAliasWidthCache() },
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val style = MyTokenType.minimalAlias
        val cardWidth = with(density) { constraints.maxWidth.toDp() }
        val contentWidth = (cardWidth - MinimalUsageCardMetrics.cardEndPadding).coerceAtLeast(0.dp)
        val aliases = remember(cards) { cards.map { it.credential.name } }
        val maxColumns = remember(cards) { MinimalAliasLayout.maxProgressColumns(cards) }
        val fontKey = remember(density.fontScale, density.density, style.fontSize.value) {
            "${density.fontScale}|${density.density}|${style.fontSize.value}"
        }
        val layout = remember(aliases, maxColumns, contentWidth, fontKey, measurer) {
            if (maxColumns <= 0 || aliases.isEmpty()) {
                MinimalAliasLayout.Legacy
            } else {
                val maxWidthDp = aliases.maxOf { alias ->
                    aliasCache.widthDp(alias, fontKey) { measured ->
                        measurer.measure(
                            text = AnnotatedString(measured),
                            style = style,
                            maxLines = 1,
                            softWrap = false,
                        ).size.width / density.density
                    }
                }
                MinimalAliasLayout.adaptiveLayout(maxWidthDp, maxColumns, contentWidth)
            }
        }
        CompositionLocalProvider(LocalMinimalAliasLayout provides layout) {
            content()
        }
    }
}

