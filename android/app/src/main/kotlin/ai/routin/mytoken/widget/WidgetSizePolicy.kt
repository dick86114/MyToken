package ai.routin.mytoken.widget

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** 组件随桌面实际尺寸自动归类的五档（四档阈值 + Grid 4×2 / 4×4 细分）。 */
enum class WidgetTier(
    val designWidthDp: Int,
    val designHeightDp: Int,
    val radiusDp: Int,
) {
    Micro(70, 70, 18),
    Strip(300, 80, 22),
    Card(148, 148, 22),
    Grid2(300, 148, 22),
    Grid4(300, 300, 22),
}

/** 总览条目压缩形态：Room（标准双行）→ Compact（紧凑双行）→ Micro（宽 < 110dp 的单行兜底）。 */
enum class OverviewMode {
    Room,
    Compact,
    Micro,
}

/**
 * 总览布局计划（纯函数结果，与 `widget_overview*` 布局几何一一对应）：
 * - 展示全部所选凭证：rows * columns >= itemCount，不隐藏、不出现 `+N`；
 * - 按可用高度依次尝试 Room → Compact、字号逐级缩小（保持可读下限）、列数 1..3；
 * - 文本字号以 dp 显式输出（按 fontScale 放大后受可读下限与列宽约束），渲染以 DIP 单位写入，
 *   行高可精确估算，系统大字体不会撑破固定高度卡片；
 * - 只使用 API 16 起可用的 RemoteViews 能力（setViewPadding / setTextViewTextSize），
 *   不使用 API 31 的 setViewLayoutMargin 等，兼容 minSdk 29 的 Android 10/11。
 */
data class OverviewPlan(
    val columns: Int,
    val rows: Int,
    val mode: OverviewMode,
    val aliasDp: Float,
    val pctDp: Float,
    val rightDp: Float,
    val titleDp: Float,
    val countDp: Float,
    val logoDp: Int,
    val padStartDp: Int,
    val padTopDp: Int,
    val padEndDp: Int,
    val padBottomDp: Int,
    val headerGapDp: Int,
    val rowGapDp: Int,
    val cellsTopGapDp: Int,
    val itemMarginStartDp: Int,
    /** 估算总高度（dp），用于判定是否放得下。 */
    val estimatedHeightDp: Float,
)

/**
 * 尺寸阈值与多档模板（纯函数，可单测）：
 * - Micro：宽 < 110（约 1×1，设计画布 70×70）
 * - Strip：宽 ≥ 180 且 高 < 130（约 2×1 / 4×1，设计画布 300×80）
 * - Grid 4×4：宽 ≥ 280 且 高 ≥ 200（设计画布 300×300）
 * - Grid 4×2：宽 ≥ 280 且 高 < 200（设计画布 300×148）
 * - Card：其余（约 2×2，设计画布 148×148 与 launcher 默认 110dp 最小尺寸）
 */
object WidgetSizePolicy {
    fun tierFor(widthDp: Int, heightDp: Int): WidgetTier = when {
        widthDp < 110 || (heightDp < 110 && widthDp < 180) -> WidgetTier.Micro
        widthDp >= 180 && heightDp < 130 -> WidgetTier.Strip
        widthDp >= 280 && heightDp >= 200 -> WidgetTier.Grid4
        widthDp >= 280 -> WidgetTier.Grid2
        else -> WidgetTier.Card
    }

    fun defaultTier(kind: WidgetKind): WidgetTier = when (kind) {
        WidgetKind.Credential -> WidgetTier.Card
        WidgetKind.Overview -> WidgetTier.Grid2
    }

    fun tierFor(
        widthDp: Int,
        heightDp: Int,
        kind: WidgetKind,
    ): WidgetTier = if (widthDp <= 0 || heightDp <= 0) {
        defaultTier(kind)
    } else {
        tierFor(widthDp, heightDp)
    }

    // ------------------------------------------------------------------ 周期规范顺序

    /** 规范周期顺序：5h(Clock) → 周(Week) → 月(Calendar) → 加油(Flame) → 自定义(Text)。 */
    fun periodRank(kind: WidgetPeriodKind): Int = when (kind) {
        WidgetPeriodKind.Clock -> 0
        WidgetPeriodKind.Week -> 1
        WidgetPeriodKind.Calendar -> 2
        WidgetPeriodKind.Flame -> 3
        WidgetPeriodKind.Text -> 4
    }

    /** 按规范周期顺序稳定排序；风险/告警只影响颜色与文案，不再改变周期位置。 */
    fun sortedByPeriod(metrics: List<WidgetMetricData>): List<WidgetMetricData> =
        metrics.sortedBy { periodRank(it.period) }

    // ------------------------------------------------------------------ 文字缩放

    /** 大字体上限：系统 fontScale 1.3/1.5/2.0 下组件文字最多放大到 1.3×（可读且不溢出）。 */
    const val TEXT_SCALE_CAP = 1.3f

    fun effectiveTextScale(fontScale: Float): Float {
        val safe = if (fontScale > 0f && fontScale.isFinite()) fontScale else 1f
        return safe.coerceIn(1f, TEXT_SCALE_CAP)
    }

    /** 基准字号（sp）按上限 1.3× 换算出的实际绘制字号（dp，渲染时以 DIP 单位写入 TextView）。 */
    fun textDp(baseSp: Float, fontScale: Float): Float = baseSp * effectiveTextScale(fontScale)

    // ------------------------------------------------------------------ 单凭证统一模板

    /**
     * 单凭证（非 Micro 档）共用同一布局模板 widget_credential_signal.xml：字号与元素几何全档一致，
     * 尺寸变化只让点阵排变短（宽度随卡片宽度变小）。唯一字号例外：2×2 Card 主百分比 20sp
     * （比其余档 22sp 轻降 2sp，仍为大字）。Micro（1×1，70×70）因物理空间极限保留紧凑模板
     * （差异见 REPORT.md 各档差异表）。
     */
    const val CREDENTIAL_MAIN_PCT_SP = 22f
    const val CREDENTIAL_CARD_MAIN_PCT_SP = 20f
    fun credentialMainPctSp(tier: WidgetTier): Float =
        if (tier == WidgetTier.Card) CREDENTIAL_CARD_MAIN_PCT_SP else CREDENTIAL_MAIN_PCT_SP

    const val CREDENTIAL_ALIAS_SP = 12.5f
    const val CREDENTIAL_MAIN_NAME_SP = 12f
    const val CREDENTIAL_MAIN_RESET_SP = 10f
    const val CREDENTIAL_SECONDARY_NAME_SP = 10f
    const val CREDENTIAL_SECONDARY_RESET_SP = 9.5f
    const val CREDENTIAL_SECONDARY_PCT_SP = 11.5f
    const val CREDENTIAL_FOOT_SP = 9.5f
    const val CREDENTIAL_BALANCE_COMP_SP = 9.5f
    const val CREDENTIAL_VALUE_SP = 13f
    const val CREDENTIAL_VALUE_LABEL_SP = 9f
    const val CREDENTIAL_STATE_TEXT_SP = 12.5f

    /** Micro（1×1）紧凑档专用字号。 */
    const val MICRO_ALIAS_SP = 9f
    const val MICRO_MAIN_PCT_SP = 17f
    const val MICRO_STATE_TEXT_SP = 9.5f
    const val MICRO_VALUE_SP = 17f
    const val MICRO_VALUE_LABEL_SP = 9f
    const val MICRO_BALANCE_SP = 15f

    /** 单凭证共享几何（dp）：非 Micro 档全档一致。 */
    const val CREDENTIAL_LOGO_DP = 20f
    const val MICRO_LOGO_DP = 15f
    const val CREDENTIAL_REFRESH_ICON_DP = 14f
    const val MICRO_REFRESH_ICON_DP = 11f
    const val CREDENTIAL_MAIN_DOTS_HEIGHT_DP = 5f
    const val CREDENTIAL_SECONDARY_DOTS_HEIGHT_DP = 4f
    const val CREDENTIAL_MAIN_DOTS_GAP_DP = 1.5f
    const val CREDENTIAL_SECONDARY_DOTS_GAP_DP = 1.5f
    const val CREDENTIAL_DOTS_CELLS = 12
    const val MICRO_DOTS_CELLS = 10
    const val MICRO_DOTS_HEIGHT_DP = 4f
    const val MICRO_DOTS_WIDTH_DP = 50f
    const val MICRO_DOTS_GAP_DP = 1.4f
    const val SECONDARY_CELL_MARGIN_DP = 4f

    /** 次排小格宽度低于阈值时省略短名 / 倒计时文本（周期图标与 % 始终保留）。 */
    const val SECONDARY_NAME_MIN_WIDTH_DP = 84f
    const val SECONDARY_RESET_MIN_WIDTH_DP = 104f
    /** 主排可用宽度低于阈值时省略倒计时文本（图标/短名/百分比保留）。 */
    const val MAIN_RESET_MIN_WIDTH_DP = 140f

    /**
     * 单凭证次排（第 2、3 个周期）是否显示：4×1 Strip 高度仅 80dp，系统字体一旦放大（> 1.0×）
     * 主排放大后剩余高度不足以无溢出容纳次排，故只保留主排（沿用既有「大字体减条」口径；
     * Card / Grid 高度足够，1.3/1.5/2.0 均保留主排+次排）。
     */
    fun credentialSecondaryVisible(tier: WidgetTier, fontScale: Float): Boolean =
        !(tier == WidgetTier.Strip && effectiveTextScale(fontScale) > 1.0f)

    /** 单凭证数据区最多可见周期数（Micro 1 / 其余主排 1 + 次排 2，大字体 Strip 减为主排）。 */
    fun credentialMaxMetrics(tier: WidgetTier, fontScale: Float): Int = when {
        tier == WidgetTier.Micro -> 1
        credentialSecondaryVisible(tier, fontScale) -> 3
        else -> 1
    }

    /** 单凭证内容内边距（dp：start, top, end, bottom）；横向全档统一 14，进度排长度只随卡片宽度变化，
     *  纵向仅按可用高度调整留白（不改变字号与元素）。 */
    fun credentialPadding(tier: WidgetTier): IntArray = when (tier) {
        WidgetTier.Micro -> intArrayOf(7, 0, 7, 1)
        WidgetTier.Strip -> intArrayOf(14, 2, 14, 2)
        WidgetTier.Card -> intArrayOf(14, 8, 14, 6)
        WidgetTier.Grid2 -> intArrayOf(14, 10, 14, 8)
        WidgetTier.Grid4 -> intArrayOf(14, 10, 14, 8)
    }

    /** 单凭证内容宽（dp）：卡片实际宽 − 左右内边距（横向 14×2）。 */
    fun credentialContentWidthDp(tier: WidgetTier, widthDp: Int): Float {
        val pad = credentialPadding(tier)
        val basis = if (widthDp > 0) widthDp else tier.designWidthDp
        return max(24f, (basis - pad[0] - pad[2]).toFloat())
    }

    /** 单凭证主排点阵宽（dp）= 内容宽；随卡片宽度缩放。 */
    fun credentialMainDotsWidthDp(tier: WidgetTier, widthDp: Int): Float =
        credentialContentWidthDp(tier, widthDp)

    /** 单凭证次排每个小格的宽度（dp）：内容宽去掉 2 个 4dp 格间距后对半分。 */
    fun credentialSecondaryCellWidthDp(tier: WidgetTier, widthDp: Int): Float =
        max(16f, (credentialContentWidthDp(tier, widthDp) - 2 * SECONDARY_CELL_MARGIN_DP) / 2f)

    /** 单凭证次排点阵宽（dp）= 小格宽。 */
    fun credentialSecondaryDotsWidthDp(tier: WidgetTier, widthDp: Int): Float =
        credentialSecondaryCellWidthDp(tier, widthDp)

    /** 单凭证是否显示脚注：Micro / Strip 高度不足（4×1 仅 80dp）沿用旧口径不显示。 */
    fun credentialFootVisible(tier: WidgetTier): Boolean =
        tier == WidgetTier.Card || tier == WidgetTier.Grid2 || tier == WidgetTier.Grid4

    // ------------------------------------------------------------------ 总览布局常量（与 XML 同步）

    const val OVERVIEW_MIN_WIDTH_DP = 300
    const val OVERVIEW_MIN_HEIGHT_DP = 110
    const val OVERVIEW_ROW_START_PAD_DP = 2
    const val OVERVIEW_ROW_END_PAD_DP = 8
    const val OVERVIEW_CELL_MARGIN_DP = 4
    const val OVERVIEW_CELL_ICON_DP = 10
    const val OVERVIEW_CELLS = 3
    const val OVERVIEW_BAR_CELLS = 12

    // 形态几何（与 widget_overview_item_{room,compact}.xml、widget_overview_cell_{room,compact}.xml 同步）
    const val OVERVIEW_ROOM_LOGO_DP = 16
    const val OVERVIEW_COMPACT_LOGO_DP = 12
    const val OVERVIEW_MICRO_LOGO_DP = 10
    const val OVERVIEW_ITEM_MARGIN_START_DP = 4
    const val OVERVIEW_ROOM_ROW_GAP_DP = 4
    const val OVERVIEW_COMPACT_ROW_GAP_DP = 1
    const val OVERVIEW_MICRO_ROW_GAP_DP = 0
    const val OVERVIEW_ROOM_BAR_HEIGHT_DP = 4f
    const val OVERVIEW_COMPACT_BAR_HEIGHT_DP = 3f
    const val OVERVIEW_ROOM_BAR_GAP_DP = 1.2f
    const val OVERVIEW_COMPACT_BAR_GAP_DP = 0.6f
    const val OVERVIEW_ROOM_BAR_TOP_DP = 2
    const val OVERVIEW_COMPACT_BAR_TOP_DP = 1
    const val OVERVIEW_ROOM_CELLS_TOP_DP = 3
    const val OVERVIEW_COMPACT_CELLS_TOP_DP = 0
    const val OVERVIEW_ROOM_PAD_START_DP = 14
    const val OVERVIEW_ROOM_PAD_TOP_DP = 8
    const val OVERVIEW_ROOM_PAD_BOTTOM_DP = 8
    const val OVERVIEW_ROOM_HEADER_GAP_DP = 4
    const val OVERVIEW_COMPACT_PAD_START_DP = 10
    const val OVERVIEW_COMPACT_PAD_TOP_DP = 1
    const val OVERVIEW_COMPACT_PAD_BOTTOM_DP = 0
    const val OVERVIEW_COMPACT_HEADER_GAP_DP = 0
    const val OVERVIEW_MICRO_PAD_START_DP = 6
    const val OVERVIEW_MICRO_PAD_TOP_DP = 4
    const val OVERVIEW_MICRO_PAD_BOTTOM_DP = 4
    const val OVERVIEW_MICRO_HEADER_GAP_DP = 1
    const val OVERVIEW_HEADER_PADDING_END_DP = 30

    private const val MIN_ALIAS_DP = 9f
    private const val MIN_PCT_DP = 8.5f
    private const val MIN_RIGHT_DP = 10f
    private const val MIN_TITLE_DP = 9.5f
    private const val MIN_COUNT_DP = 9f

    /**
     * 行高估算（Robolectric 实测，留安全余量）：
     * - 别名/标题/右侧文本可能含中文，CJK 回退字体单行高约 1.45–1.48× 字号 → 取 1.48；
     * - 周期百分比只含数字与 %，单行高约 1.21× → 取 1.25。
     */
    private fun textH(dp: Float): Float = dp * 1.48f
    private fun pctH(dp: Float): Float = dp * 1.25f

    private fun scaledText(base: Float, fontScale: Float, scale: Float, minDp: Float): Float =
        max(base * fontScale * scale, minDp)

    /**
     * 总览布局计划：
     * - 宽 ≥ 280dp 最多 3 列，180..279 最多 2 列，110..179 为 1 列（Compact），宽 < 110 走 Micro 单行兜底；
     * - 依次尝试 字号缩放 [1.0, 0.85, 0.7, 0.55, 0.4, 0.25] × 形态 [Room, Compact] × 列数 1..上限；
     * - 要求每周期小格宽度 ≥ 周期图标 + 间距 + 最宽 "100%" 数字宽（粗体约 2.2em），保证数字不截断；
     * - 任何情况下返回的 rows * columns >= itemCount（全部所选凭证都展示，不截断、无 +N）。
     */
    fun overviewPlan(
        itemCount: Int,
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
    ): OverviewPlan {
        val n = itemCount.coerceAtLeast(1)
        val safeWidth = widthDp.coerceAtLeast(1)
        val safeHeight = heightDp.coerceAtLeast(1)
        val effScale = effectiveTextScale(fontScale)
        if (safeWidth < 110) return microPlan(n, safeWidth, safeHeight, effScale)
        val maxColumns = when {
            safeWidth >= 280 -> 3
            safeWidth >= 180 -> 2
            else -> 1
        }
        // 最小缩放比例 0.8：按 fontScale 放大后再缩到不低于 80% 基准字号（基准 alias 12/10、pct 11/9.5），
        // 即任何生产宽度/高度下 alias ≥ 8sp、pct ≥ 7.6sp 的可读下限。
        val scaleSteps = floatArrayOf(1f, 0.9f, 0.8f)
        scaleSteps.forEach { scale ->
            listOf(OverviewMode.Room, OverviewMode.Compact).forEach { mode ->
                // 同一字号/形态下列数取少（条目更宽、刻度更长），仅在行数放不下时增列。
                for (columns in 1..min(n, maxColumns)) {
                    val plan = buildPlan(mode, columns, n, safeWidth, effScale, scale) ?: continue
                    if (plan.estimatedHeightDp <= safeHeight + 0.5f) return plan
                }
            }
        }
        // 兜底 1：生产宽度（≥ 180dp，总览最小宽固定 300dp）极端超矮/超多条目：最小字号、最大可行列数的 Compact 双行格。
        if (safeWidth >= 180) {
            var fallbackColumns = min(n, maxColumns)
            while (fallbackColumns > 1 && buildPlan(OverviewMode.Compact, fallbackColumns, n, safeWidth, effScale, 0.8f) == null) {
                fallbackColumns--
            }
            val fallback = buildPlan(OverviewMode.Compact, fallbackColumns, n, safeWidth, effScale, 0.8f)!!
            if (fallback.estimatedHeightDp <= safeHeight + 0.5f) return fallback
            // 仍放不下（合成极端尺寸）：退到单行列表（无刻度排），保证全部展示不越界。
            val micro = microPlan(n, safeWidth, safeHeight, effScale)
            if (micro.estimatedHeightDp <= safeHeight + 0.5f) return micro
            return fallback
        }
        // 兜底 2：窄于 180dp（非生产宽度，如 launcher 未遵守 minResizeWidth）：Room/Compact 放不下时走单行列表（无 +N、不越界）。
        return microPlan(n, safeWidth, safeHeight, effScale)
    }

    private fun buildPlan(
        mode: OverviewMode,
        columns: Int,
        itemCount: Int,
        widthDp: Int,
        fontScale: Float,
        scale: Float,
    ): OverviewPlan? {
        val room = mode == OverviewMode.Room
        val rows = ceil(itemCount.toFloat() / columns).toInt().coerceAtLeast(1)
        val padStart = if (room) OVERVIEW_ROOM_PAD_START_DP else OVERVIEW_COMPACT_PAD_START_DP
        val padTop = if (room) OVERVIEW_ROOM_PAD_TOP_DP else OVERVIEW_COMPACT_PAD_TOP_DP
        val padBottom = if (room) OVERVIEW_ROOM_PAD_BOTTOM_DP else OVERVIEW_COMPACT_PAD_BOTTOM_DP
        val headerGap = if (room) OVERVIEW_ROOM_HEADER_GAP_DP else OVERVIEW_COMPACT_HEADER_GAP_DP
        val title = scaledText(10.5f, fontScale, scale, MIN_TITLE_DP)
        val count = scaledText(10f, fontScale, scale, MIN_COUNT_DP)
        val alias = scaledText(if (room) 12f else 10f, fontScale, scale, MIN_ALIAS_DP)
        val pct = scaledText(if (room) 11f else 9.5f, fontScale, scale, MIN_PCT_DP)
        val right = scaledText(if (room) 13f else 10.5f, fontScale, scale, MIN_RIGHT_DP)
        val logo = if (room) OVERVIEW_ROOM_LOGO_DP else OVERVIEW_COMPACT_LOGO_DP
        val itemMargin = OVERVIEW_ITEM_MARGIN_START_DP
        val rowGap = if (room) OVERVIEW_ROOM_ROW_GAP_DP else OVERVIEW_COMPACT_ROW_GAP_DP
        val cellsTop = if (room) OVERVIEW_ROOM_CELLS_TOP_DP else OVERVIEW_COMPACT_CELLS_TOP_DP
        val barH = if (room) OVERVIEW_ROOM_BAR_HEIGHT_DP else OVERVIEW_COMPACT_BAR_HEIGHT_DP
        val barTop = if (room) OVERVIEW_ROOM_BAR_TOP_DP else OVERVIEW_COMPACT_BAR_TOP_DP

        val contentWidth = (widthDp - padStart - padStart).coerceAtLeast(1)
        val rowInner = (contentWidth - OVERVIEW_ROW_START_PAD_DP - OVERVIEW_ROW_END_PAD_DP).coerceAtLeast(1)
        val itemWidth = (rowInner - itemMargin * columns).coerceAtLeast(1).toFloat() / columns
        val cellWidth = (itemWidth - OVERVIEW_CELL_MARGIN_DP * OVERVIEW_CELLS) / OVERVIEW_CELLS
        if (widthDp >= 180) {
            // 宽度下限：Room 必须保留周期图标 + 百分比；Compact 允许省图标（只剩百分比）。
            // 粗体 "100%" 实测约 2.2em；Room 需同时容纳 10dp 图标 + 2dp 间距，Compact 可省图标。
            val minCell = if (room) {
                OVERVIEW_CELL_ICON_DP + 2f + 2.35f * pct
            } else {
                2.35f * pct + 1.5f
            }
            if (cellWidth < minCell) return null
        }

        val topRowH = max(logo.toFloat(), max(textH(alias), textH(right)))
        val headH = max(OVERVIEW_CELL_ICON_DP.toFloat(), pctH(pct))
        val itemHeight = topRowH + cellsTop + headH + barTop + barH
        val headerHeight = padTop + padBottom + textH(title) + headerGap
        val estimated = headerHeight + rows * (itemHeight + rowGap)
        return OverviewPlan(
            columns = columns,
            rows = rows,
            mode = mode,
            aliasDp = alias,
            pctDp = pct,
            rightDp = right,
            titleDp = title,
            countDp = count,
            logoDp = logo,
            padStartDp = padStart,
            padTopDp = padTop,
            padEndDp = padStart,
            padBottomDp = padBottom,
            headerGapDp = headerGap,
            rowGapDp = rowGap,
            cellsTopGapDp = cellsTop,
            itemMarginStartDp = itemMargin,
            estimatedHeightDp = estimated,
        )
    }

    /**
     * 宽 < 110dp（1×1，生产总览最小宽固定 300dp 不会出现）的单行兜底：每项「logo + 别名 + 主周期 % / 余额 / 状态」，
     * 不画刻度排；仍展示全部所选凭证、不出现 +N。
     */
    /**
     * 总览「单行兜底」形态（宽 < 110dp 的 1×1 Micro，或生产宽度极端超矮时）：
     * 每项一行「logo + 别名 + 主周期 % 」并在下方保留 12 段刻度（不隐藏所选凭证、不出现 +N）；
     * 列数最多 4（条目宽 ≥ ~68dp 时 12 段刻度可辨，按宽度自动选择 1..4 列与可读字号）。
     */
    private fun microPlan(
        itemCount: Int,
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
    ): OverviewPlan {
        val hasHeaderWidth = widthDp >= 110
        val maxColumns = if (hasHeaderWidth) (widthDp / 68).coerceIn(1, 4) else (widthDp / 28).coerceIn(1, 4)
        val scaleSteps = floatArrayOf(1f, 0.9f, 0.8f, 0.7f, 0.6f, 0.5f, 0.4f, 0.3f, 0.2f)
        val padStart = if (widthDp >= 110) 10 else 2
        val padTop = if (widthDp >= 110) 2 else 1
        val padBottom = if (widthDp >= 110) 2 else 1
        val headerGap = if (widthDp >= 110) 1 else 0
        val hasHeader = widthDp >= 110
        val title = if (hasHeader) scaledText(10f, fontScale, 0.8f, 8f) else 5f
        var best: OverviewPlan? = null
        scaleSteps.forEach { scale ->
            if (best != null) return@forEach
            for (columns in 1..min(itemCount, maxColumns)) {
                val marginStart = if (hasHeader) OVERVIEW_ITEM_MARGIN_START_DP else 2
                val itemWidth = ((widthDp - padStart * 2 - OVERVIEW_ROW_START_PAD_DP - OVERVIEW_ROW_END_PAD_DP -
                    marginStart * columns).coerceAtLeast(1).toFloat()) / columns
                // 窄条目里百分比必须能放进 itemWidth − 4dp（cell marginStart）。
                val alias = scaledText(if (hasHeader) 10f else 8f, fontScale, scale, if (hasHeader) 7f else 4.5f)
                val right = scaledText(if (hasHeader) 10f else 8.5f, fontScale, scale, if (hasHeader) 8f else 5f)
                val pctMin = if (hasHeader) 8f else 4.5f
                val pctBase = scaledText(if (hasHeader) 9.5f else 8.5f, fontScale, scale, pctMin)
                val widthPct = max(pctMin, (itemWidth - 4f) / 2.35f)
                val finalPct = min(pctBase, widthPct)
                val barH = if (scale >= 0.6f) 3f else 2f
                val rowH = (if (hasHeader) 16f else 8f).coerceAtLeast(max(textH(alias), textH(right))) +
                    pctH(finalPct) + barH + 0.5f
                val rows = ceil(itemCount.toFloat() / columns).toInt().coerceAtLeast(1)
                val headerH: Float = if (hasHeader) padTop + padBottom + textH(title) + headerGap else (padTop + padBottom).toFloat()
                val estimated = headerH + rows * rowH
                if (estimated <= heightDp + 0.5f) {
                    best = OverviewPlan(
                        columns = columns,
                        rows = rows,
                        mode = OverviewMode.Micro,
                        aliasDp = alias,
                        pctDp = finalPct,
                        rightDp = right,
                        titleDp = title,
                        countDp = max(title, 8f),
                        logoDp = if (hasHeader) OVERVIEW_COMPACT_LOGO_DP else 8,
                        padStartDp = padStart,
                        padTopDp = padTop,
                        padEndDp = padStart,
                        padBottomDp = padBottom,
                        headerGapDp = headerGap,
                        rowGapDp = 0,
                        cellsTopGapDp = 0,
                        itemMarginStartDp = marginStart,
                        estimatedHeightDp = estimated,
                    )
                }
            }
        }
        if (best != null) return best!!
        // 极端兜底：最小字号、最大列数（仅保证全部展示不越界）。
        val fallbackColumns = min(itemCount, maxColumns)
        val fallbackRows = ceil(itemCount.toFloat() / fallbackColumns).toInt().coerceAtLeast(1)
        return OverviewPlan(
            columns = fallbackColumns,
            rows = fallbackRows,
            mode = OverviewMode.Micro,
            aliasDp = 4.5f,
            pctDp = 4.5f,
            rightDp = 5f,
            titleDp = 5f,
            countDp = 5f,
            logoDp = 8,
            padStartDp = 1,
            padTopDp = 1,
            padEndDp = 1,
            padBottomDp = 1,
            headerGapDp = 0,
            rowGapDp = 0,
            cellsTopGapDp = 0,
            itemMarginStartDp = 1,
            estimatedHeightDp = padTop + padBottom + fallbackRows * (max(8f, textH(4.5f)) + pctH(4.5f) + 2.5f),
        )
    }

    /** 条目实际宽度（dp）：内容宽 − 行左右 padding（2+8）− 每列间距，均分。 */
    fun overviewItemWidthDp(plan: OverviewPlan, widthDp: Int): Float {
        val contentWidth = (widthDp - plan.padStartDp - plan.padEndDp).coerceAtLeast(1)
        val rowInner = (contentWidth - OVERVIEW_ROW_START_PAD_DP - OVERVIEW_ROW_END_PAD_DP).coerceAtLeast(1)
        return max(1f, (rowInner - plan.itemMarginStartDp * plan.columns).toFloat() / plan.columns)
    }

    /** 条目内某个周期小格的宽度（dp）：n 个周期格等分剩余宽度（每格 marginStart 4dp）。 */
    fun overviewCellWidthDp(plan: OverviewPlan, widthDp: Int, cells: Int): Float {
        val n = cells.coerceAtLeast(1)
        val itemWidth = overviewItemWidthDp(plan, widthDp)
        return max(1f, (itemWidth - OVERVIEW_CELL_MARGIN_DP * n) / n)
    }
}
