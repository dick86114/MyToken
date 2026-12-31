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
    val columnGapDp: Int,
    /**
     * 统一条目最小高度（dp）：渲染时写入每个条目的 `setMinimumHeight`，让同行并排、上下行、
     * 左右列的条目严格等高（周期项 / 余额项 / 数值项 / 状态项混排也不参差）。
     */
    val itemHeightDp: Float,
    /** 统一条目顶部行（logo + 别名 + 右侧文本）最小高度（dp）：所有条目顶部内容在同一高度框内垂直居中。 */
    val topRowDp: Float,
    /** 刻度条绘制高度（dp，与 `widget_overview_cell_*` 视图高一致，供位图与估算共用）。 */
    val barHeightDp: Float,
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
     * 尺寸变化只让进度条变短（宽度随卡片宽度变小）。唯一字号例外：2×2 Card 主百分比 20sp
     * （比其余档 22sp 轻降 2sp，仍为大字）。Micro（1×1，70×70）因物理空间极限保留紧凑模板
     * （差异见 REPORT.md 各档差异表）。
     */
    const val CREDENTIAL_MAIN_PCT_SP = 22f
    const val CREDENTIAL_CARD_MAIN_PCT_SP = 20f
    fun credentialMainPctSp(tier: WidgetTier): Float =
        if (tier == WidgetTier.Card) CREDENTIAL_CARD_MAIN_PCT_SP else CREDENTIAL_MAIN_PCT_SP

    const val CREDENTIAL_ALIAS_SP = 14.5f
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
    const val MICRO_ALIAS_SP = 9.5f
    const val MICRO_MAIN_PCT_SP = 17f
    const val MICRO_STATE_TEXT_SP = 9.5f
    const val MICRO_VALUE_SP = 17f
    const val MICRO_VALUE_LABEL_SP = 9f
    const val MICRO_BALANCE_SP = 15f

    /** 单凭证共享几何（dp）：非 Micro 档全档一致（logo 放大到 24dp，刷新热区仍 44×44dp）。 */
    const val CREDENTIAL_LOGO_DP = 24f
    const val MICRO_LOGO_DP = 16f
    const val CREDENTIAL_REFRESH_ICON_DP = 14f
    const val MICRO_REFRESH_ICON_DP = 11f

    /**
     * 进度条样式（第三轮反馈：主人要「刻度效果、而且是粗刻度」，默认见 [CREDENTIAL_BAR_STYLE_DEFAULT]）：
     * - [Continuous]：连续粗胶囊条（旧 Glance `LinearProgressIndicator` 血统加粗）；
     * - [Segmented]：PR #163 的粗 12 段候选——窄小格按 `条宽/格数` 阈值（主/次 5.4dp、Micro 4.8dp）退回连续条；
     * - [SegmentedAdaptive]（**生产默认**）：粗刻度 + 窄格自适应——宽排保持 12 段/2dp（次排 1.5dp）格距与
     *   Micro 10 段/1.4dp 格距不变；窄排除外（实际每格宽 < [ADAPTIVE_MIN_SEGMENT_CELL_DP] 4.8dp）时先收窄格距到
     *   [ADAPTIVE_NARROW_SEGMENT_GAP_DP] 1dp，仍不足则减少格数（最少 [ADAPTIVE_MIN_SEGMENT_CELLS] 4 格），
     *   让 Card 次排 / Card 最小宽次排 / Micro 也保持粗刻度观感；仅在极端窄条（4 格仍 < 4.8dp，合成尺寸）退回连续条。
     * 三者共用同一视图高度与视图 id（`row_dots` / `micro_dots`），只在位图绘制上不同；
     * 刻度亮格按 percent 连续填充（整格 + 下一格按比例部分亮），格数减少不改变填入比例。
     */
    enum class CredentialBarStyle { Continuous, Segmented, SegmentedAdaptive }

    /** 生产默认样式（第三轮反馈主人拍板：选窄格自适应粗刻度 SegmentedAdaptive）。 */
    val CREDENTIAL_BAR_STYLE_DEFAULT = CredentialBarStyle.SegmentedAdaptive

    /** 进度条视图高度（dp；连续条=胶囊厚度居中，分段条=刻度高度）。主排加粗到 8dp，次排 6dp。 */
    const val CREDENTIAL_MAIN_BAR_HEIGHT_DP = 8f
    const val CREDENTIAL_SECONDARY_BAR_HEIGHT_DP = 6f
    const val MICRO_BAR_HEIGHT_DP = 6f

    /** 12 段粗刻度格距（dp，按条高约 1/8，粗分段候选使用）。 */
    const val CREDENTIAL_MAIN_SEGMENT_GAP_DP = 2f
    const val CREDENTIAL_SECONDARY_SEGMENT_GAP_DP = 1.5f
    const val MICRO_SEGMENT_GAP_DP = 1.4f
    const val CREDENTIAL_SEGMENT_CELLS = 12
    const val MICRO_SEGMENT_CELLS = 10
    /** 细分隔（窄条如 Card 次排 56dp 宽、大字体时）足够窄时不画 12 段、仍用连续条保持辨识度。 */
    const val SEGMENT_MIN_CELL_WIDTH_DP = 5.4f
    /** Micro 1×1 条宽 50dp / 10 格 = 5.0dp 格宽，仍保留 10 段粗刻度。 */
    const val MICRO_SEGMENT_MIN_CELL_WIDTH_DP = 4.8f
    const val MICRO_SEGMENT_WIDTH_DP = 50f
    const val MICRO_BAR_WIDTH_DP = 50f

    /** 窄格自适应候选（[CredentialBarStyle.SegmentedAdaptive]）：格距下限与每格实际宽度下限（dp）。 */
    const val ADAPTIVE_NARROW_SEGMENT_GAP_DP = 1f
    const val ADAPTIVE_MIN_SEGMENT_CELL_DP = 4.8f
    const val ADAPTIVE_MIN_SEGMENT_CELLS = 4

    /** 单条进度条实际绘制规格（样式判定结果）。 */
    data class CredentialBarSpec(
        val segmented: Boolean,
        val cells: Int,
        val gapDp: Float,
    ) {
        /** 给定条宽下每格实际绘制宽度（dp，已扣除全部格距）。 */
        fun cellWidthDp(widthDp: Float): Float =
            if (cells <= 1) widthDp else (widthDp - gapDp * (cells - 1)) / cells
    }

    /**
     * 按样式与条宽解析进度条绘制规格：
     * - [CredentialBarStyle.Segmented]：沿用 PR #163 规则——`条宽 / 格数 ≥ legacyRatioThreshold`
     *   （主/次排 5.4、Micro 4.8）才画刻度，否则退回连续条；
     * - [CredentialBarStyle.SegmentedAdaptive]（生产默认）：先按原格距/格数画；实际格宽不足
     *   [ADAPTIVE_MIN_SEGMENT_CELL_DP] 时收窄格距到 [ADAPTIVE_NARROW_SEGMENT_GAP_DP]，仍不足则减少格数
     *   （最少 [ADAPTIVE_MIN_SEGMENT_CELLS]），保证每格宽度 ≥ 4.8dp 不出现细竖条；
     *   仅当 4 格仍 < 4.8dp（极端合成尺寸）才退回连续条。
     */
    fun credentialBarSpec(
        style: CredentialBarStyle,
        widthDp: Float,
        cells: Int,
        gapDp: Float,
        legacyRatioThreshold: Float,
    ): CredentialBarSpec = when (style) {
        CredentialBarStyle.Continuous -> CredentialBarSpec(false, cells, gapDp)
        CredentialBarStyle.Segmented -> CredentialBarSpec(
            segmented = widthDp / cells >= legacyRatioThreshold,
            cells = cells,
            gapDp = gapDp,
        )
        CredentialBarStyle.SegmentedAdaptive -> {
            var gap = gapDp
            var count = cells
            fun cell(n: Int, g: Float) = if (n <= 1) widthDp else (widthDp - g * (n - 1)) / n
            if (cell(count, gap) < ADAPTIVE_MIN_SEGMENT_CELL_DP) {
                gap = ADAPTIVE_NARROW_SEGMENT_GAP_DP
                while (count > ADAPTIVE_MIN_SEGMENT_CELLS && cell(count, gap) < ADAPTIVE_MIN_SEGMENT_CELL_DP) {
                    count--
                }
            }
            CredentialBarSpec(segmented = cell(count, gap) >= ADAPTIVE_MIN_SEGMENT_CELL_DP, cells = count, gapDp = gap)
        }
    }

    /** 单凭证主排进度条规格。 */
    fun credentialMainBarSpec(
        style: CredentialBarStyle,
        tier: WidgetTier,
        widthDp: Int,
    ): CredentialBarSpec {
        val barWidth = credentialMainDotsWidthDp(tier, widthDp)
        return if (tier == WidgetTier.Micro) {
            credentialBarSpec(
                style = style,
                widthDp = MICRO_BAR_WIDTH_DP,
                cells = MICRO_SEGMENT_CELLS,
                gapDp = MICRO_SEGMENT_GAP_DP,
                legacyRatioThreshold = MICRO_SEGMENT_MIN_CELL_WIDTH_DP,
            )
        } else {
            credentialBarSpec(
                style = style,
                widthDp = barWidth,
                cells = CREDENTIAL_SEGMENT_CELLS,
                gapDp = CREDENTIAL_MAIN_SEGMENT_GAP_DP,
                legacyRatioThreshold = SEGMENT_MIN_CELL_WIDTH_DP,
            )
        }
    }

    /** 单凭证次排小格进度条规格。 */
    fun credentialSecondaryBarSpec(
        style: CredentialBarStyle,
        tier: WidgetTier,
        widthDp: Int,
    ): CredentialBarSpec = credentialBarSpec(
        style = style,
        widthDp = credentialSecondaryDotsWidthDp(tier, widthDp),
        cells = CREDENTIAL_SEGMENT_CELLS,
        gapDp = CREDENTIAL_SECONDARY_SEGMENT_GAP_DP,
        legacyRatioThreshold = SEGMENT_MIN_CELL_WIDTH_DP,
    )

    const val CREDENTIAL_MAIN_RESET_GONE_WIDTH_DP = 140f
    /** 主排短名省略阈值：内容宽不足时省掉短名（图标 + 大百分比优先，避免 100% 被挤）。 */
    const val CREDENTIAL_MAIN_NAME_MIN_WIDTH_DP = 96f
    const val SECONDARY_CELL_MARGIN_DP = 4f

    /** 次排小格宽度低于阈值时省略短名 / 倒计时文本（周期图标与 % 始终保留）。 */
    const val SECONDARY_NAME_MIN_WIDTH_DP = 84f
    const val SECONDARY_RESET_MIN_WIDTH_DP = 104f
    /** 主排可用宽度低于阈值时省略倒计时文本（图标/短名/百分比保留）。 */
    const val MAIN_RESET_MIN_WIDTH_DP = CREDENTIAL_MAIN_RESET_GONE_WIDTH_DP

    /**
     * 单凭证次排（第 2、3 个周期）是否显示：
     * - 4×1 Strip 高度仅 80dp（设计画布 / 真机 minHeight 110dp 以下）时，放大后的 logo（24dp）、别名（14.5sp）、
     *   主排（22sp % + 8dp 粗条）与次排（14.5sp + 6dp 粗条）纵向总高超出 80dp，只保留主排，避免裁切；
     *   真机 Strip 高度 110–129dp 时主排 + 次排完整显示（沿用第一轮「大字体 Strip 减条」口径）；
     * - 系统字体放大（> 1.0×）时 Strip 同样只保留主排。
     */
    fun credentialSecondaryVisible(tier: WidgetTier, fontScale: Float, heightDp: Int = tier.designHeightDp): Boolean =
        when (tier) {
            WidgetTier.Strip -> effectiveTextScale(fontScale) <= 1.0f && heightDp >= STRIP_SECONDARY_MIN_HEIGHT_DP
            WidgetTier.Micro -> false
            else -> true
        }

    /** Strip 显示次排所需的最小高度（dp）：80dp 画布只画主排，真机 110dp 起完整。 */
    const val STRIP_SECONDARY_MIN_HEIGHT_DP = 104

    /** 单凭证数据区最多可见周期数（Micro 1 / 其余主排 1 + 次排 2，Strip 亚最小高度或大字体减为主排）。 */
    fun credentialMaxMetrics(tier: WidgetTier, fontScale: Float, heightDp: Int = tier.designHeightDp): Int = when {
        tier == WidgetTier.Micro -> 1
        credentialSecondaryVisible(tier, fontScale, heightDp) -> 3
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
    const val OVERVIEW_CELL_MARGIN_DP = 4
    const val OVERVIEW_CELL_ICON_DP = 10
    const val OVERVIEW_CELLS = 3
    const val OVERVIEW_BAR_CELLS = 12

    /*
     * 第二轮反馈（总览条目太挤、四周边距不均）：
     * - 四周边距统一为同一 [outerPad]（上/下/左/右严格相等），标题行与内容区共用；
     * - 条目之间留明显间距：行距 [rowGap]、列距 [columnGap]（含 Compact 与单行兜底 Micro 形态），
     *   列距通过相邻列之间的固定宽 gap 占位实现（不靠条目 padding，条目 View 宽严格相等）；
     * - 不再使用 overview_rows 的非对称左右 padding 与条目左侧 padding。
     */

    // 形态几何（与 widget_overview_item_{room,compact,micro}.xml、widget_overview_cell_{room,compact}.xml 同步）
    const val OVERVIEW_ROOM_LOGO_DP = 16
    const val OVERVIEW_COMPACT_LOGO_DP = 12
    const val OVERVIEW_MICRO_LOGO_DP = 8
    const val OVERVIEW_ROOM_BAR_HEIGHT_DP = 4f
    const val OVERVIEW_COMPACT_BAR_HEIGHT_DP = 3f
    const val OVERVIEW_ROOM_BAR_GAP_DP = 1.2f
    const val OVERVIEW_COMPACT_BAR_GAP_DP = 0.6f
    const val OVERVIEW_ROOM_BAR_TOP_DP = 2
    const val OVERVIEW_COMPACT_BAR_TOP_DP = 1
    const val OVERVIEW_ROOM_CELLS_TOP_DP = 3
    const val OVERVIEW_COMPACT_CELLS_TOP_DP = 0

    // 四边统一外边距（Room/Compact/Micro 各自一档；同形态四个方向相等）
    const val OVERVIEW_ROOM_OUTER_PAD_DP = 14
    const val OVERVIEW_COMPACT_OUTER_PAD_DP = 10
    const val OVERVIEW_MICRO_OUTER_PAD_DP = 8
    // 标题行与内容区之间的间距（四档形态按可用高度压缩）
    const val OVERVIEW_ROOM_HEADER_GAP_DP = 8
    const val OVERVIEW_COMPACT_HEADER_GAP_DP = 4
    const val OVERVIEW_MICRO_HEADER_GAP_DP = 4
    // 条目行距（≥ 6dp 级；极端高度压缩时保留 ≥ 6dp，不牺牲间距换密度，改降形态）
    const val OVERVIEW_ROOM_ROW_GAP_DP = 8
    const val OVERVIEW_COMPACT_ROW_GAP_DP = 6
    const val OVERVIEW_MICRO_ROW_GAP_DP = 6
    // 列距：Room/Compact 与单行兜底一致 8/6dp
    const val OVERVIEW_ROOM_COLUMN_GAP_DP = 8
    const val OVERVIEW_COMPACT_COLUMN_GAP_DP = 6
    const val OVERVIEW_MICRO_COLUMN_GAP_DP = 6
    /** 标题行右侧为刷新图标预留（44dp 热区）：标题行 paddingEnd = max(0, 44 − outerPad)。 */
    const val OVERVIEW_REFRESH_HOTSPOT_DP = 44
    /** 单行兜底形态最大列数（300dp 下最多 6 列 ≈ 42dp/项，仍可辨 12 段刻度；仅在列数更多才放得下时采用）。 */
    const val MICRO_MAX_COLUMNS = 6
    /** 单行兜底小格刻度条与百分比行之间的间距（与 widget_overview_cell_compact.xml `cell_bar marginTop` 一致）。 */
    const val MICRO_CELL_BAR_TOP_DP = 1f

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
     * - 宽 ≥ 280dp 最多 3 列，180..279 最多 2 列，110..179 为 1 列；宽 < 110 走 Micro 单行兜底；
     * - 依次尝试 字号缩放 [1.0, 0.9, 0.8] × 形态 [Room, Compact] × 列数 1..上限；
     * - 间距不压缩到 0：Room 外边距 14 / 标题间距 8 / 行距 8 / 列距 8，Compact 10 / 4 / 6 / 6，
     *   单行兜底 Micro 外边距 8 / 标题间距 4 / 行距 6 / 列距 6；高度不够时降形态（Room → Compact → Micro），
     *   不靠把间距挤没来硬塞；
     * - 要求每周期小格宽度 ≥ 周期图标 + 间距 + 最宽 "100%" 数字宽（粗体约 2.35em），保证数字不截断；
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
        // 先按字号缩放 1.0 → 0.9 → 0.8 尝试 Room → Compact（双行条目，含 3 个周期小格），
        // 再在同一字号档下尝试单行形态 Micro（每项主周期 + 12 段刻度、更省高度）。
        // 这样只要高度容得下双行格，就优先保留 3 个周期；仅高度确实放不下时才退到单行兜底。
        val scaleSteps = floatArrayOf(1f, 0.9f, 0.8f)
        scaleSteps.forEach { scale ->
            listOf(OverviewMode.Room, OverviewMode.Compact).forEach { mode ->
                // 同一字号/形态下列数取少（条目更宽、刻度更长），仅在行数放不下时增列。
                for (columns in 1..min(n, maxColumns)) {
                    val plan = buildPlan(mode, columns, n, safeWidth, effScale, scale) ?: continue
                    if (plan.estimatedHeightDp <= safeHeight + 0.5f) return plan
                }
            }
            if (safeWidth >= 180) {
                for (columns in 1..min(n, MICRO_MAX_COLUMNS)) {
                    val plan = buildMicroPlan(n, columns, safeWidth, effScale, scale)
                    if (plan.estimatedHeightDp <= safeHeight + 0.5f) return plan
                }
            }
        }
        // 兜底：生产宽度（≥ 180dp，总览最小宽固定 300dp）高度极端不足时，单行形态取最少可行列数/可读下限；
        // 窄于 180dp（非生产宽度）同样走单行列表。始终 rows * columns >= itemCount，不截断、无 +N。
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
        val pad = if (room) OVERVIEW_ROOM_OUTER_PAD_DP else OVERVIEW_COMPACT_OUTER_PAD_DP
        val headerGap = if (room) OVERVIEW_ROOM_HEADER_GAP_DP else OVERVIEW_COMPACT_HEADER_GAP_DP
        val rowGap = if (room) OVERVIEW_ROOM_ROW_GAP_DP else OVERVIEW_COMPACT_ROW_GAP_DP
        val colGap = if (room) OVERVIEW_ROOM_COLUMN_GAP_DP else OVERVIEW_COMPACT_COLUMN_GAP_DP
        val title = scaledText(if (room) 11f else 10f, fontScale, scale, MIN_TITLE_DP)
        val count = scaledText(if (room) 10.5f else 10f, fontScale, scale, MIN_COUNT_DP)
        val alias = scaledText(if (room) 12f else 10f, fontScale, scale, MIN_ALIAS_DP)
        val pct = scaledText(if (room) 11f else 9.5f, fontScale, scale, MIN_PCT_DP)
        val right = scaledText(if (room) 13f else 10.5f, fontScale, scale, MIN_RIGHT_DP)
        val logo = if (room) OVERVIEW_ROOM_LOGO_DP else OVERVIEW_COMPACT_LOGO_DP
        val cellsTop = if (room) OVERVIEW_ROOM_CELLS_TOP_DP else OVERVIEW_COMPACT_CELLS_TOP_DP
        val barH = if (room) OVERVIEW_ROOM_BAR_HEIGHT_DP else OVERVIEW_COMPACT_BAR_HEIGHT_DP
        val barTop = if (room) OVERVIEW_ROOM_BAR_TOP_DP else OVERVIEW_COMPACT_BAR_TOP_DP

        val contentWidth = (widthDp - pad * 2).coerceAtLeast(1)
        val itemWidth = (contentWidth - colGap * (columns - 1)).coerceAtLeast(1).toFloat() / columns
        // 每周期小格实际宽（条目宽扣掉每个小格 4dp 左侧间距后等分 3 格）。
        val cellWidth = ((itemWidth - OVERVIEW_CELL_MARGIN_DP * OVERVIEW_CELLS) / OVERVIEW_CELLS).coerceAtLeast(1f)
        if (widthDp >= 180) {
            // 宽度下限：Room 必须保留周期图标 + 百分比；Compact 允许省图标（只剩百分比）。
            // 粗体 "100%" 实测约 2.35em；Room 需同时容纳 10dp 图标 + 2dp 间距，Compact 可省图标。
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
        val headerHeight = pad + textH(title) + headerGap
        // 估算留安全余量（实测 Robolectric 行高比估算高约 1–2dp，避免刚好卡边被裁切）。
        val safety = if (room) 2f else 1f
        val estimated = headerHeight + rows * itemHeight + (rows - 1) * rowGap + pad + safety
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
            padStartDp = pad,
            padTopDp = pad,
            padEndDp = pad,
            padBottomDp = pad,
            headerGapDp = headerGap,
            rowGapDp = rowGap,
            cellsTopGapDp = cellsTop,
            columnGapDp = colGap,
            itemHeightDp = itemHeight,
            topRowDp = topRowH,
            barHeightDp = barH,
            estimatedHeightDp = estimated,
        )
    }

    /**
     * 总览「单行兜底」形态（宽 < 110dp 的 1×1 Micro，或生产宽度极端超矮/条目过多时）：
     * 每项一行「logo + 别名 + 主周期 %」并在下方保留 12 段刻度（不隐藏所选凭证、不出现 +N）；
     * 四边统一外边距 [OVERVIEW_MICRO_OUTER_PAD_DP]、行距/列距 ≥ 6dp；列数最多 4（按宽度自动选择 1..4 列与可读字号）。
     */
    private fun microPlan(
        itemCount: Int,
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
    ): OverviewPlan {
        val hasHeader = widthDp >= 110
        // 正常宽度（≥280dp）最多 6 列（默认 300dp 下 4 列 ≈ 66dp/项；仅当条目多、高度紧时才会用到 5–6 列）；
        // 110–279dp 窄卡最多 2 列（每列 ≥ ~45dp）。
        val maxColumns = when {
            widthDp >= 280 -> MICRO_MAX_COLUMNS
            widthDp >= 110 -> 2
            else -> (widthDp / 28).coerceIn(1, 4)
        }
        // 列数优先于字号：先在最小可读字号（scale 0.2，alias/pct 仍守住 7–8dp 可读下限）下按列数 1..上限找
        // 能放下的最少列数（条目尽可能宽、不压缩字号）；任何字号档都只尝试到可读下限，不出现 4.5sp 的不可读兜底
        // （除非高度低于生产最小 110dp 的合成尺寸）。
        val scaleSteps = floatArrayOf(1f, 0.6f, 0.2f)
        var best: OverviewPlan? = null
        scaleSteps.forEach { scale ->
            if (best != null) return@forEach
            for (columns in 1..min(itemCount, maxColumns)) {
                val candidate = buildMicroPlan(itemCount, columns, widthDp, fontScale, scale)
                if (candidate.estimatedHeightDp <= heightDp + 0.5f) {
                    best = candidate
                    return@forEach
                }
            }
        }
        if (best != null) return best!!
        // 极端兜底（低于生产最小高度 110dp 的合成尺寸）：最小字号、最大列数（仅保证全部展示不越界）。
        val fallbackColumns = if (hasHeader) min(itemCount, maxColumns) else min(itemCount, maxColumns)
        val fallbackRows = ceil(itemCount.toFloat() / fallbackColumns).toInt().coerceAtLeast(1)
        val fallbackPad = 1
        // 极端兜底（低于生产最小 300×110 的合成尺寸）：内容字号已缩到可读下限（4.5–5dp），
        // 按实测自然行高 17dp 统一条目高（含 ~1dp 字体行高余量），保证全量展示时条目仍等高。
        val fallbackTopRowH = max(8f, textH(4.5f))
        val fallbackItemH = 17f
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
            padStartDp = fallbackPad,
            padTopDp = fallbackPad,
            padEndDp = fallbackPad,
            padBottomDp = fallbackPad,
            headerGapDp = 0,
            rowGapDp = 0,
            cellsTopGapDp = 0,
            columnGapDp = 2,
            itemHeightDp = fallbackItemH,
            topRowDp = fallbackTopRowH,
            barHeightDp = 2f,
            estimatedHeightDp = fallbackPad + fallbackPad + fallbackRows * fallbackItemH,
        )
    }

    private fun buildMicroPlan(
        itemCount: Int,
        columns: Int,
        widthDp: Int,
        fontScale: Float,
        scale: Float,
    ): OverviewPlan {
        val hasHeader = widthDp >= 110
        val pad = if (hasHeader) OVERVIEW_MICRO_OUTER_PAD_DP else 2
        val headerGap = if (hasHeader) OVERVIEW_MICRO_HEADER_GAP_DP else 0
        val rowGap = if (hasHeader) OVERVIEW_MICRO_ROW_GAP_DP else 0
        val colGap = if (hasHeader) OVERVIEW_MICRO_COLUMN_GAP_DP else 2
        val title = if (hasHeader) scaledText(10f, fontScale, 0.8f, 8f) else 5f
        val itemWidth = ((widthDp - pad * 2 - colGap * (columns - 1)).coerceAtLeast(1).toFloat()) / columns
        // 窄条目里百分比必须能放进 itemWidth − 2dp（cell marginStart 2dp）。
        val alias = scaledText(if (hasHeader) 10f else 8f, fontScale, scale, if (hasHeader) 7f else 4.5f)
        val right = scaledText(if (hasHeader) 10f else 8.5f, fontScale, scale, if (hasHeader) 8f else 5f)
        val pctMin = if (hasHeader) 8f else 4.5f
        val pctBase = scaledText(if (hasHeader) 9.5f else 8.5f, fontScale, scale, pctMin)
        val widthPct = max(pctMin, (itemWidth - 2f) / 2.35f)
        val finalPct = min(pctBase, widthPct)
        val barH = if (finalPct >= 8f) 3f else 2f
        val logo = if (hasHeader) OVERVIEW_MICRO_LOGO_DP else 8
        val topRowH = max(logo.toFloat(), max(textH(alias), textH(right)))
        // 单行兜底：小格 = 百分比行 + 1dp 间距（cell_bar marginTop）+ 刻度条，估算含 1dp 间距与 0.5dp 读数余量。
        val rowH = topRowH + pctH(finalPct) + MICRO_CELL_BAR_TOP_DP + barH + 0.5f
        val rows = ceil(itemCount.toFloat() / columns).toInt().coerceAtLeast(1)
        val headerH: Float = if (hasHeader) pad + textH(title) + headerGap else (pad + pad).toFloat()
        val estimated = headerH + rows * rowH + (rows - 1) * rowGap + pad + 1f
        return OverviewPlan(
            columns = columns,
            rows = rows,
            mode = OverviewMode.Micro,
            aliasDp = alias,
            pctDp = finalPct,
            rightDp = right,
            titleDp = title,
            countDp = max(title, 8f),
            logoDp = logo,
            padStartDp = pad,
            padTopDp = pad,
            padEndDp = pad,
            padBottomDp = pad,
            headerGapDp = headerGap,
            rowGapDp = rowGap,
            cellsTopGapDp = 0,
            columnGapDp = colGap,
            itemHeightDp = rowH,
            topRowDp = topRowH,
            barHeightDp = barH,
            estimatedHeightDp = estimated,
        )
    }

    /** 条目实际宽度（dp）：内容宽（卡片宽 − 四边统一外边距 ×2）去掉 (列数−1)×列距后均分。 */
    fun overviewItemWidthDp(plan: OverviewPlan, widthDp: Int): Float {
        val contentWidth = (widthDp - plan.padStartDp - plan.padEndDp).coerceAtLeast(1)
        return max(1f, (contentWidth - plan.columnGapDp * (plan.columns - 1)).toFloat() / plan.columns)
    }

    /** 条目内某个周期小格的宽度（dp）：n 个周期格等分剩余宽度（每格 marginStart 4dp）。 */
    fun overviewCellWidthDp(plan: OverviewPlan, widthDp: Int, cells: Int): Float {
        val n = cells.coerceAtLeast(1)
        val itemWidth = overviewItemWidthDp(plan, widthDp)
        return max(1f, (itemWidth - OVERVIEW_CELL_MARGIN_DP * n) / n)
    }
}
