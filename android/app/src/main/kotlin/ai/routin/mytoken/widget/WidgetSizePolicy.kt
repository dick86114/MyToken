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

    // ------------------------------------------------------------------ 总览（方向 F 粗刻度轨道）常量

    const val OVERVIEW_MIN_WIDTH_DP = 300
    const val OVERVIEW_MIN_HEIGHT_DP = 110
    /** 总览刻度最多格数（每格 ≥4.8dp 时取 12 格，否则按 10/9/8/6/4 递减）。 */
    const val OVERVIEW_BAR_CELLS = 12
    /** 标题行右侧为刷新图标预留（44dp 热区）：标题行 paddingEnd = max(0, 44 − outerPad)。 */
    const val OVERVIEW_REFRESH_HOTSPOT_DP = 44
    /** 发丝分隔线高度（dp，条目之间；最后一条不画）。 */
    const val OVERVIEW_DIVIDER_DP = 1

    /**
     * 总览布局计划（方向 F「粗刻度轨道 Rail List」，纯函数）：
     * - 形态链 stack（单列轨道带 chip）→ stack2（2–4 列紧凑轨道去 chip）→ tall（双行小格）→ dense（单行小格兜底）；
     * - 展示全部所选凭证（rows*columns >= itemCount，不截断、无 +N）；仅垂直缩放（宽固定 300dp）；
     * - 字号以 dp 显式输出（fontScale 上限 1.3×，DIP 写入），条目等高（setMinimumHeight）；
     * - [shapes] 为各条目内容摘要（渲染时由快照/状态推导）；省略时按设计稿默认 8 项富混排估算。
     */
    fun overviewPlan(
        itemCount: Int,
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        shapes: List<OverviewItemShape>? = null,
        rich: Boolean = true,
    ): OverviewPlan = OverviewPlanBuilder.plan(itemCount, widthDp, heightDp, fontScale, shapes, rich)

    /** 条目实际宽度（dp）：内容宽（卡片宽 − 左右外边距）去掉 (列数−1)×列距后均分（与 plan.itemWidthDp 一致）。 */
    fun overviewItemWidthDp(plan: OverviewPlan, widthDp: Int): Float {
        val contentWidth = (widthDp - plan.padStartDp - plan.padEndDp).coerceAtLeast(1)
        return max(1f, (contentWidth - plan.columnGapDp * (plan.columns - 1)).toFloat() / plan.columns)
    }
}
