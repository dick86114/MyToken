package ai.routin.mytoken.widget

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** 总览条目形态（方向 F「粗刻度轨道 Rail List」）：stack → stack2 → tall → dense（共用兜底）。 */
enum class OverviewProfile {
    /** 单列轨道：logo + 别名 + 其余周期 chip + 主 %，下方一条满宽粗刻度（5dp），行间 1dp 发丝分隔线。 */
    Stack,

    /** 紧凑轨道（2–4 列）：去掉 chip，保留主 %，刻度 4dp，上下内边距 1dp，行间 1dp 分隔线。 */
    Stack2,

    /** 兜底双行小格：logo 12 + 别名（行 1）/ 主读数 + 满格粗刻度 4dp（行 2），圆角 10dp 小卡。 */
    Tall,

    /** 共用单行小格兜底：logo 12 + 主读数，细刻度 2.5dp，圆角 6dp 小卡。 */
    Dense,
}

enum class OverviewShapeKind {
    Windows,
    Balance,
    Values,
    Message,
}

/** 轨道 chip（第 2/3 个周期）：图标（或自定义周期短字）+ 百分比。 */
data class OverviewChipShape(
    val label: String,
    val pctText: String,
    val textGlyph: Boolean,
    val period: WidgetPeriodKind = WidgetPeriodKind.Clock,
)

/**
 * 总览条目在布局计算与渲染中共享的内容摘要（由快照 + 状态推导，纯数据）：
 * - [kind] = Message 时表示认证失败/无数据/无指标/已停用/未配置（显示状态行，无刻度）；
 * - Windows：主周期 [leadText] + 其余周期 [chips]；
 * - Balance：完整金额 [amountFull] 与紧凑金额 [amountCompact]（按列宽 72% 规则二选一）；
 * - Values：最多 4 列（标签，值），stack 全显示、stack2/tall 只显示第 1 列、dense 显示第 1 列的值。
 */
data class OverviewItemShape(
    val kind: OverviewShapeKind,
    val message: String = "",
    val criticalMessage: Boolean = false,
    val leadText: String = "—",
    val chips: List<OverviewChipShape> = emptyList(),
    val amountFull: String = "—",
    val amountCompact: String = "—",
    val values: List<Pair<String, String>> = emptyList(),
)

/** 与设计稿方向 F（direction-f.html / src/f-render.js、dense.js）一致的几何与字号。 */
internal object OverviewSpec {
    // 轨道公共几何（dp）
    const val PAD_L = 14f
    const val PAD_R = 14f
    const val PAD_TOP = 12f
    const val PAD_BOTTOM = 10f
    const val HEADER_GAP = 8f
    const val TIGHT_HEADER_GAP = 4f
    const val TIGHT_PAD_TOP = 10f
    const val TIGHT_PAD_BOTTOM = 8f
    const val TITLE_BASE = 11f
    const val COUNT_BASE = 10.5f
    const val ALIAS_BASE = 12f
    const val LEAD_BASE = 16f
    const val AMOUNT_BASE = 14f
    const val CHIP_PCT_BASE = 10f
    const val CHIP_ICON_BASE = 11f
    const val VALUE_LABEL_BASE = 8.5f
    const val VALUE_VALUE_BASE = 10.5f
    const val STATE_TEXT_BASE = 10f
    const val STATE_ICON_BASE = 11f
    const val LOGO = 16
    const val LOGO_SMALL = 14
    const val LOGO_TALL = 12
    const val LOGO_DENSE = 12
    const val LOGO_GAP = 6f
    const val LEAD_GAP = 6f
    const val CHIP_GAP = 4f
    const val ROW_PAD_X = 6
    const val ROW_PAD_Y = 2
    const val TIGHT_ROW_PAD_Y = 1
    const val BAR_H = 5f
    const val BAR_GAP = 2f
    const val TIGHT_BAR_H = 4f
    const val TIGHT_BAR_GAP = 1f
    const val ROW_GAP = 3
    const val COL_GAP = 8
    const val BAR_SEGMENT_GAP = 1f
    const val AMOUNT_MAX_RATIO = 0.72f

    // 标签/计数
    const val MIN_ALIAS = 9f
    const val MIN_LEAD = 10f
    const val MIN_AMOUNT = 9.5f
    const val MIN_CHIP_PCT = 7.4f
    const val MIN_CHIP_ICON = 8f
    const val MIN_VALUE_LABEL = 7f
    const val MIN_VALUE_VALUE = 8f
    const val MIN_STATE_TEXT = 7.5f
    const val MIN_STATE_ICON = 8f
    const val MIN_TITLE = 9.5f
    const val MIN_COUNT = 9f

    // stack/stack2 行高估算系数（与设计稿 f-render.js 一致：CJK 1.42 / 数字 1.25 / 混合 1.3）
    const val CJK_RATIO = 1.42f
    const val NUM_RATIO = 1.25f
    const val MIX_RATIO = 1.3f
    /** Android Robolectric/真机 CJK 回退字体实测行高（≈1.43–1.45×，如 9.12dp 别名 13.5dp）。 */
    const val ANDROID_CJK_RATIO = 1.45f

    // tall 兜底小格（字号不随 fontScale 放大，与设计稿 dense.js 一致；上下内边距按 Android 实测行高收为 2dp）
    const val TALL_PAD_X = 4
    const val TALL_PAD_Y = 2
    const val TALL_ALIAS = 9.5f
    const val TALL_LEAD = 12f
    const val TALL_AMOUNT = 11f
    const val TALL_VALUE_LABEL = 8f
    const val TALL_VALUE_VALUE = 10f
    const val TALL_STATE_ICON = 10f
    const val TALL_STATE_TEXT = 9.5f
    /** 行 1 最小高：logo 12 / 别名 9.5 CJK 行高（Android 实测 14，估算 15 留余量）。 */
    const val TALL_ROW_TOP = 15f
    const val TALL_ROW_WINDOWS = 15f
    /** 余额行含「积分」等单位 CJK 字符（11dp 行高实测 16.5，估算 17）。 */
    const val TALL_ROW_BALANCE = 17f
    const val TALL_ROW_VALUES = 15f
    const val TALL_ROW_MESSAGE = 15f
    const val TALL_ROW_GAP = 2f
    const val TALL_BAR_H = 4f
    const val TALL_BAR_GAP = 2f
    const val TALL_RADIUS = 10

    // dense（单行）兜底小格
    const val DENSE_PAD_X = 2
    const val DENSE_PAD_Y = 1
    const val DENSE_LOGO = 12
    const val DENSE_LOGO_GAP = 2f
    const val DENSE_TEXT_START = 9f
    const val DENSE_TEXT_MIN = 5.5f
    const val DENSE_BAR_H = 2.5f
    const val DENSE_BAR_GAP = 0.5f
    const val DENSE_RADIUS = 6
    const val DENSE_ROW_GAP = 4
    const val DENSE_COL_GAP = 6
    const val DENSE_COL_GAP_NARROW = 3

    // 设计稿搜索序列（与 f-render.js plan 一致）
    val STACK_SCALES = floatArrayOf(1.12f, 1.06f, 1.0f, 0.94f, 0.88f, 0.82f, 0.76f, 0.7f, 0.64f)
    val STACK2_MULTI_SCALES = floatArrayOf(1.0f, 0.94f, 0.88f, 0.82f, 0.76f)
    val STACK2_SINGLE_SCALES = floatArrayOf(0.94f, 0.88f, 0.82f, 0.76f, 0.7f)
    val STACK2_SMALL_SCALES = floatArrayOf(0.7f, 0.64f, 0.58f, 0.52f)
    val NARROW_SINGLE_SCALES = floatArrayOf(1.0f, 0.92f, 0.84f, 0.76f, 0.7f)
    val NARROW_DOUBLE_SCALES = floatArrayOf(0.84f, 0.76f, 0.7f, 0.64f)

    fun defaultRichShapes(n: Int): List<OverviewItemShape> {
        val pool = listOf(
            OverviewItemShape(
                kind = OverviewShapeKind.Windows,
                leadText = "100%",
                chips = listOf(
                    OverviewChipShape("周", "82%", textGlyph = false),
                    OverviewChipShape("月", "96%", textGlyph = false),
                ),
            ),
            OverviewItemShape(OverviewShapeKind.Windows, leadText = "96%", chips = listOf(OverviewChipShape("周", "41%", textGlyph = false))),
            OverviewItemShape(OverviewShapeKind.Balance, amountFull = "¥1,234,567.89", amountCompact = "¥1.23M"),
            OverviewItemShape(OverviewShapeKind.Windows, leadText = "88%", chips = listOf(OverviewChipShape("周", "54%", textGlyph = false))),
            OverviewItemShape(OverviewShapeKind.Windows, leadText = "54%", chips = listOf(OverviewChipShape("月", "73%", textGlyph = false))),
            OverviewItemShape(OverviewShapeKind.Values, values = listOf("今日" to "1.2M", "24h" to "5.4M", "7d" to "32M", "30d" to "120M")),
            OverviewItemShape(OverviewShapeKind.Balance, amountFull = "3.8k 积分", amountCompact = "3.8k 积分"),
            OverviewItemShape(OverviewShapeKind.Windows, leadText = "12%", chips = listOf(OverviewChipShape("周", "9%", textGlyph = false))),
        )
        return (0 until n).map { pool[it % pool.size] }
    }
}

/** 总览轨道形态下一组候选的字号（dp，已按 fontScale 上限 1.3× 放大）。 */
data class OverviewSizing(
    val title: Float,
    val count: Float,
    val alias: Float,
    val lead: Float,
    val amount: Float,
    val chipPct: Float,
    val chipIcon: Float,
    val valueLabel: Float,
    val valueValue: Float,
    val stateText: Float,
    val stateIcon: Float,
)

/**
 * 总览布局计划（纯函数结果，与 `widget_overview_item_*` 布局几何一一对应）：
 * - 展示全部所选凭证：rows * columns >= itemCount，不隐藏、不出现 `+N`；
 * - 形态链按方向 F：stack（单列轨道带 chip）→ stack2（2–4 列紧凑轨道去 chip）→ tall（双行小格）→ dense（单行小格兜底）；
 * - 所有字号以 dp 显式输出（渲染以 DIP 单位写入，系统大字体不会撑破固定高度卡片）；
 * - 条目等高（`setMinimumHeight`），只使用 API 16 起可用的 RemoteViews 能力。
 */
data class OverviewPlan(
    val profile: OverviewProfile,
    val columns: Int,
    val rows: Int,
    /** 轨道字号缩放系数（tall/dense 固定 1）。 */
    val scale: Float,
    val itemWidthDp: Float,
    val itemHeightDp: Float,
    /** 条目内容宽（去左右内边距；刻度位图宽度与文本限宽按此计算）。 */
    val contentWidthDp: Float,
    /** 行 A 右簇/金额判断用宽度（轨道为设计稿 g = itemW − 2*rowPadX − 2，含 1dp 描边余量）。 */
    val fitWidthDp: Float,
    val logoDp: Int,
    val aliasDp: Float,
    val leadDp: Float,
    val amountDp: Float,
    val chipPctDp: Float,
    val chipIconDp: Float,
    val valueLabelDp: Float,
    val valueValueDp: Float,
    val stateTextDp: Float,
    val stateIconDp: Float,
    val titleDp: Float,
    val countDp: Float,
    /** 行 A 统一最小高度（dp）：logo / 别名 / chip / 主读数在同一高度框内垂直居中。 */
    val rowADp: Float,
    /** 行 A 与刻度条间距（stack 2 / stack2 1 / tall 2 / dense 0.5）。 */
    val barGapDp: Float,
    /** 刻度条高度（stack 5 / stack2 4 / tall 4 / dense 2.5）。 */
    val barHeightDp: Float,
    /** 粗刻度格数：每格 ≥ 4.8dp 时 12，否则按 10/9/8/6/4 递减（与单凭证自适应同规则）。 */
    val barCells: Int,
    val padStartDp: Int,
    val padTopDp: Int,
    val padEndDp: Int,
    val padBottomDp: Int,
    val hasHeader: Boolean,
    val titleHeightDp: Float,
    val headerGapDp: Int,
    val rowGapDp: Int,
    val columnGapDp: Int,
    val tilePadXDp: Int,
    val tilePadYDp: Int,
    /** 估算总高度（dp），用于判定是否放得下。 */
    val estimatedHeightDp: Float,
)

/**
 * 方向 F 总览布局求解器（纯函数，可单测）：
 * - 轨道（stack/stack2）按设计稿搜索 (形态, 列数, 缩放) 候选：行 A 右簇（chip + 主 % / 金额 / 数值列 / 状态行）
 *   与最小别名「凭证名」必须放得下；行高按可用高度拉伸填满（条目等高）；
 * - 放不下任何轨道时进入共用兜底（tall 双行小格优先，否则 dense 单行小格），列数 1..n 逐一尝试；
 * - 宽 < 110dp 的 1×1 无表头、按窄卡候选；任何输入都返回 rows*columns >= itemCount 且所有条目等高。
 */
object OverviewPlanBuilder {
    fun plan(
        itemCount: Int,
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        shapes: List<OverviewItemShape>? = null,
        rich: Boolean = true,
    ): OverviewPlan {
        val n = itemCount.coerceAtLeast(1)
        val w = widthDp.coerceAtLeast(1)
        val h = heightDp.coerceAtLeast(1)
        val fs = WidgetSizePolicy.effectiveTextScale(fontScale)
        val items = itemShapes(n, shapes, rich)
        val rail = railPlan(n, w, h, fs, items)
        if (rail != null) return rail
        return densePlan(n, w, h, fs, items)
    }

    private fun itemShapes(n: Int, shapes: List<OverviewItemShape>?, rich: Boolean): List<OverviewItemShape> {
        if (shapes != null && shapes.isNotEmpty()) {
            return (0 until n).map { index -> shapes[index % shapes.size] }
        }
        return (0 until n).map { index ->
            if (rich) OverviewSpec.defaultRichShapes(n)[index]
            else OverviewItemShape(kind = OverviewShapeKind.Message, message = "—")
        }
    }

    // ------------------------------------------------------------------ text width model

    fun r2(value: Float): Float = floor(value * 100f + 0.5f) / 100f

    /**
     * 文本宽度估算（dp）：ASCII 0x20..0x7E 与货币/省略符号逐字符 em 表（无头 Chromium 系统字体实测，
     * 粗体 700 / 中等 500，按字号 7–18dp 分段线性插值；CJK 与未知字符 1.0em）。
     * 与设计稿 `MT.tw` 同口径，差异 < 2%，宁可略保守避免放不下。
     */
    fun textWidthDp(text: String, sizeDp: Float, bold: Boolean = true, medium: Boolean = false): Float {
        if (text.isEmpty()) return 0f
        val useMedium = medium && !bold
        val tables = if (useMedium) EM_MEDIUM else EM_BOLD
        val size = sizeDp.coerceIn(EM_SIZES.first(), EM_SIZES.last())
        var lo = 0
        while (lo < EM_SIZES.size - 2 && size > EM_SIZES[lo + 1]) lo++
        val t = (size - EM_SIZES[lo]) / (EM_SIZES[lo + 1] - EM_SIZES[lo])
        val a = tables[lo]
        val b = tables[lo + 1]
        fun emAt(table: FloatArray, idx: Int): Float = table[idx]
        var em = 0f
        for (ch in text) {
            val code = ch.code
            val idx = when {
                code in 0x20..0x7E -> code - 0x20
                ch == '¥' -> 97
                ch == '€' -> 98
                ch == '£' -> 99
                ch == '—' -> 100
                ch == '…' -> 101
                ch == '·' -> 102
                else -> -1
            }
            em += if (idx >= 0) emAt(a, idx) * (1f - t) + emAt(b, idx) * t else 1.0f
        }
        return em * size
    }

    fun lineCjk(sizeDp: Float): Float = ceil(sizeDp * 1.5f - 0.001f)

    fun lineLatin(sizeDp: Float): Float = ceil(sizeDp * 1.2f - 0.001f)

    fun sizing(scale: Float, fs: Float): OverviewSizing {
        val k = scale * fs
        return OverviewSizing(
            title = max(OverviewSpec.MIN_TITLE, r2(OverviewSpec.TITLE_BASE * fs)),
            count = max(OverviewSpec.MIN_COUNT, r2(OverviewSpec.COUNT_BASE * fs)),
            alias = max(OverviewSpec.MIN_ALIAS, r2(OverviewSpec.ALIAS_BASE * k)),
            lead = max(OverviewSpec.MIN_LEAD, r2(OverviewSpec.LEAD_BASE * k)),
            amount = max(OverviewSpec.MIN_AMOUNT, r2(OverviewSpec.AMOUNT_BASE * k)),
            chipPct = max(OverviewSpec.MIN_CHIP_PCT, r2(OverviewSpec.CHIP_PCT_BASE * k)),
            chipIcon = max(OverviewSpec.MIN_CHIP_ICON, r2(OverviewSpec.CHIP_ICON_BASE * min(k, 1.15f))),
            valueLabel = max(OverviewSpec.MIN_VALUE_LABEL, r2(OverviewSpec.VALUE_LABEL_BASE * k)),
            valueValue = max(OverviewSpec.MIN_VALUE_VALUE, r2(OverviewSpec.VALUE_VALUE_BASE * k)),
            stateText = max(OverviewSpec.MIN_STATE_TEXT, r2(OverviewSpec.STATE_TEXT_BASE * k)),
            stateIcon = max(OverviewSpec.MIN_STATE_ICON, r2(OverviewSpec.STATE_ICON_BASE * k)),
        )
    }

    /** 状态行宽：图标固定 11dp（XML 固定）+ 2dp 间距 + 状态文字。 */
    private fun stateWidth(message: String, s: OverviewSizing): Float =
        OverviewSpec.STATE_ICON_BASE + 2f + textWidthDp(message, s.stateText)

    /** chip 宽：图标固定 11dp（自定义周期为文字） + 2dp + 百分比。 */
    private fun chipWidth(chip: OverviewChipShape, s: OverviewSizing): Float {
        val lead = if (chip.textGlyph) {
            textWidthDp(chip.label, max(6f, s.chipPct - 0.5f))
        } else {
            OverviewSpec.CHIP_ICON_BASE
        }
        return lead + 2f + textWidthDp(chip.pctText, s.chipPct)
    }

    private fun valuesWidth(cols: List<Pair<String, String>>, s: OverviewSizing): Float {
        if (cols.isEmpty()) return 0f
        var total = 0f
        cols.forEach { (label, value) ->
            total += textWidthDp(label, s.valueLabel, bold = false, medium = true) + 3f +
                textWidthDp(value, s.valueValue)
        }
        total += 4f * (cols.size - 1) + 1f
        return total
    }

    /** 金额宽度（与设计稿 MT.amtW 一致：前缀 0.78em、数值 1em、单位 0.62em + 0.18em 间距）。 */
    private fun amountWidth(text: String, sizeDp: Float): Float {
        val parts = splitAmount(text)
        var w = 0f
        if (parts.first.isNotEmpty()) w += textWidthDp(parts.first, sizeDp * 0.78f)
        w += textWidthDp(parts.second, sizeDp)
        if (parts.third.isNotEmpty()) w += textWidthDp(parts.third, sizeDp * 0.62f) + sizeDp * 0.18f
        return w
    }

    /** 拆分金额：货币前缀（¥/$）、数值、空格后的单位（积分）。 */
    fun splitAmount(text: String): Triple<String, String, String> {
        var pre = ""
        var body = text
        val first = text.firstOrNull()
        if (first == '¥' || first == '$') {
            pre = first.toString()
            body = text.substring(1)
        }
        val space = body.lastIndexOf(' ')
        return if (space > 0) Triple(pre, body.substring(0, space), body.substring(space + 1))
        else Triple(pre, body, "")
    }

    /** 行 A 右簇宽度（余额项按 72% 列宽容差在完整/紧凑金额间切换）。 */
    private fun rightWidth(shape: OverviewItemShape, s: OverviewSizing, g: Float, withChips: Boolean): Float =
        when (shape.kind) {
            OverviewShapeKind.Message -> stateWidth(shape.message, s)
            OverviewShapeKind.Windows -> {
                var w = textWidthDp(shape.leadText, s.lead)
                if (withChips && shape.chips.isNotEmpty()) {
                    w += OverviewSpec.LEAD_GAP
                    w += shape.chips.sumOf { chipWidth(it, s).toDouble() }.toFloat()
                    w += OverviewSpec.CHIP_GAP * (shape.chips.size - 1)
                }
                w
            }
            OverviewShapeKind.Balance -> {
                val full = amountWidth(shape.amountFull, s.amount)
                if (full <= g * OverviewSpec.AMOUNT_MAX_RATIO) full else amountWidth(shape.amountCompact, s.amount)
            }
            OverviewShapeKind.Values -> {
                val cols = if (withChips) shape.values.take(4) else shape.values.take(1)
                valuesWidth(cols, s)
            }
        }

    private fun okRow(shape: OverviewItemShape, s: OverviewSizing, g: Float, withChips: Boolean): Boolean {
        val minAlias = textWidthDp("凭证名", s.alias)
        val rw = rightWidth(shape, s, g, withChips)
        if (OverviewSpec.LOGO + OverviewSpec.LOGO_GAP + minAlias + OverviewSpec.LEAD_GAP + rw > g + 0.5f) return false
        if (shape.kind == OverviewShapeKind.Balance &&
            amountWidth(shape.amountCompact, s.amount) > g * OverviewSpec.AMOUNT_MAX_RATIO
        ) {
            return false
        }
        return true
    }

    /**
     * 行 A 高度（stack）：设计稿 rowAH（logo 16、CJK 1.42、数字 1.25）过头后按 Android 实测行高（CJK 回退字体
     * 可达 1.45×）补足：别名 / 状态行 / chip% / 带「积分」等 CJK 单位的金额按 1.45×，纯数字主 % 按 1.25×。
     */
    private fun rowAH(s: OverviewSizing, items: List<OverviewItemShape>): Float {
        val hasCjkAmount = items.any { it.kind == OverviewShapeKind.Balance && it.amountFull.any { c -> c.code > 0x7F && c != '¥' && c != '$' } }
        return maxOf(
            OverviewSpec.LOGO.toFloat(),
            ceil(s.alias * OverviewSpec.ANDROID_CJK_RATIO),
            ceil(s.lead * OverviewSpec.NUM_RATIO),
            ceil(s.amount * (if (hasCjkAmount) OverviewSpec.ANDROID_CJK_RATIO else OverviewSpec.NUM_RATIO)),
            ceil(s.stateText * OverviewSpec.ANDROID_CJK_RATIO),
            ceil(s.chipPct * OverviewSpec.ANDROID_CJK_RATIO),
            ceil(s.valueLabel * OverviewSpec.ANDROID_CJK_RATIO),
            ceil(s.valueValue * OverviewSpec.NUM_RATIO),
        )
    }

    /** 行 A 高度（stack2 紧凑轨道）：设计稿 tightAH（Android 实测行高补足）。 */
    private fun tightAH(s: OverviewSizing): Float = maxOf(
        16f,
        ceil(s.alias * OverviewSpec.ANDROID_CJK_RATIO),
        ceil(s.lead * OverviewSpec.NUM_RATIO),
    )

    private fun rowNeed(shape: OverviewItemShape, s: OverviewSizing, rowA: Float): Float {
        val a = rowA
        val bar = if (shape.kind == OverviewShapeKind.Windows) OverviewSpec.BAR_GAP + OverviewSpec.BAR_H else 0f
        return a + bar + OverviewSpec.ROW_PAD_Y * 2 + 2f
    }

    private fun rowNeedTight(shape: OverviewItemShape, s: OverviewSizing): Float {
        val a = tightAH(s)
        val bar = if (shape.kind == OverviewShapeKind.Windows) OverviewSpec.TIGHT_BAR_GAP + OverviewSpec.TIGHT_BAR_H else 0f
        return a + bar + OverviewSpec.TIGHT_ROW_PAD_Y * 2 + 2f
    }

    /** 粗刻度格数：每格 ≥ 4.8dp 优先 12，否则按 10/9/8/6/4 递减（与单凭证自适应同规则）。 */
    fun cellsFor(barWidthDp: Float, gapDp: Float = OverviewSpec.BAR_SEGMENT_GAP): Int {
        for (cells in intArrayOf(12, 10, 9, 8, 6, 4)) {
            if ((barWidthDp - gapDp * (cells - 1)) / cells >= WidgetSizePolicy.ADAPTIVE_MIN_SEGMENT_CELL_DP) return cells
        }
        return 4
    }

    // ------------------------------------------------------------------ rail search

    private data class RailCandidate(val profile: OverviewProfile, val cols: Int, val scale: Float)

    private fun railCandidates(widthDp: Int, n: Int): List<RailCandidate> {
        val out = ArrayList<RailCandidate>()
        if (widthDp >= 180) {
            OverviewSpec.STACK_SCALES.forEach { out += RailCandidate(OverviewProfile.Stack, 1, it) }
            OverviewSpec.STACK2_MULTI_SCALES.forEach { sc ->
                listOf(2, 3, 4).forEach { cols -> out += RailCandidate(OverviewProfile.Stack2, cols, sc) }
            }
            OverviewSpec.STACK2_SINGLE_SCALES.forEach { out += RailCandidate(OverviewProfile.Stack2, 1, it) }
            OverviewSpec.STACK2_SMALL_SCALES.forEach { sc ->
                listOf(2, 1).forEach { cols -> out += RailCandidate(OverviewProfile.Stack2, cols, sc) }
            }
        } else {
            OverviewSpec.NARROW_SINGLE_SCALES.forEach { out += RailCandidate(OverviewProfile.Stack2, 1, it) }
            OverviewSpec.NARROW_DOUBLE_SCALES.forEach { out += RailCandidate(OverviewProfile.Stack2, 2, it) }
        }
        return out
    }

    private fun railPlan(
        n: Int,
        widthDp: Int,
        heightDp: Int,
        fs: Float,
        items: List<OverviewItemShape>,
    ): OverviewPlan? {
        val hasHeader = widthDp >= 110
        var best: OverviewPlan? = null
        var bestTier = Float.NEGATIVE_INFINITY
        railCandidates(widthDp, n).forEach { cand ->
            val cols = min(cand.cols, n)
            val rows = ceil(n.toFloat() / cols).toInt().coerceAtLeast(1)
            val s = sizing(cand.scale, fs)
            val inner = widthDp - OverviewSpec.PAD_L - OverviewSpec.PAD_R
            val itemW = floor(((inner - OverviewSpec.COL_GAP * (cols - 1)) / cols) * 2f) / 2f
            val g = itemW - 2f * OverviewSpec.ROW_PAD_X - 2f
            if (g < 36f) return@forEach
            val stack = cand.profile == OverviewProfile.Stack
            if (items.any { !okRow(it, s, g, withChips = stack) }) return@forEach
            val aH = if (stack) rowAH(s, items) else tightAH(s)
            val need = items.maxOf { if (stack) rowNeed(it, s, aH) else rowNeedTight(it, s) }
            val titleH = if (hasHeader) lineCjk(s.title) else 0f
            val headerGap = if (hasHeader) (if (stack) OverviewSpec.HEADER_GAP else OverviewSpec.TIGHT_HEADER_GAP) else 0f
            val padTop = if (hasHeader) (if (stack) OverviewSpec.PAD_TOP else OverviewSpec.TIGHT_PAD_TOP) else 5f
            val padBottom = if (hasHeader) (if (stack) OverviewSpec.PAD_BOTTOM else OverviewSpec.TIGHT_PAD_BOTTOM) else 5f
            val rowGap = OverviewSpec.ROW_GAP
            val avail = heightDp - padTop - padBottom - titleH - headerGap
            if (rows * need + (rows - 1) * rowGap > avail + 0.5f) return@forEach
            val fillH = max(need, floor(((avail - (rows - 1) * rowGap) / rows) * 2f) / 2f)
            val tier = if (stack) (if (cand.scale >= 0.74f - 1e-6f) 10f + cand.scale else cand.scale) else cand.scale
            val better = best == null || tier > bestTier + 1e-6f ||
                (kotlin.math.abs(tier - bestTier) < 1e-6f && cols < best!!.columns)
            if (better) {
                val rowPadY = if (stack) OverviewSpec.ROW_PAD_Y else OverviewSpec.TIGHT_ROW_PAD_Y
                val barGap = if (stack) OverviewSpec.BAR_GAP else OverviewSpec.TIGHT_BAR_GAP
                val barH = if (stack) OverviewSpec.BAR_H else OverviewSpec.TIGHT_BAR_H
                val contentW = itemW - 2f * OverviewSpec.ROW_PAD_X
                bestTier = tier
                best = OverviewPlan(
                    profile = cand.profile,
                    columns = cols,
                    rows = rows,
                    scale = cand.scale,
                    itemWidthDp = itemW,
                    itemHeightDp = fillH,
                    contentWidthDp = contentW,
                    fitWidthDp = g,
                    logoDp = if (aH >= 18f) OverviewSpec.LOGO else OverviewSpec.LOGO_SMALL,
                    aliasDp = s.alias,
                    leadDp = s.lead,
                    amountDp = s.amount,
                    chipPctDp = s.chipPct,
                    chipIconDp = s.chipIcon,
                    valueLabelDp = s.valueLabel,
                    valueValueDp = s.valueValue,
                    stateTextDp = s.stateText,
                    stateIconDp = s.stateIcon,
                    titleDp = s.title,
                    countDp = s.count,
                    rowADp = aH,
                    barGapDp = barGap,
                    barHeightDp = barH,
                    barCells = cellsFor(contentW),
                    padStartDp = OverviewSpec.PAD_L.toInt(),
                    padTopDp = padTop.toInt(),
                    padEndDp = OverviewSpec.PAD_R.toInt(),
                    padBottomDp = padBottom.toInt(),
                    hasHeader = hasHeader,
                    titleHeightDp = titleH,
                    headerGapDp = headerGap.toInt(),
                    rowGapDp = rowGap,
                    columnGapDp = OverviewSpec.COL_GAP,
                    tilePadXDp = OverviewSpec.ROW_PAD_X,
                    tilePadYDp = rowPadY,
                    estimatedHeightDp = padTop + titleH + headerGap + rows * fillH + (rows - 1) * rowGap + padBottom,
                )
            }
        }
        return best
    }

    // ------------------------------------------------------------------ dense floor (tall / dense)

    /** dense 单行小格显示文本（与设计稿 dense.js 一致：状态文字 / 主 % / 紧凑金额 / 首列值）。 */
    fun denseFlatText(shape: OverviewItemShape): String = when (shape.kind) {
        OverviewShapeKind.Message -> shape.message
        OverviewShapeKind.Windows -> shape.leadText
        OverviewShapeKind.Balance -> shape.amountCompact
        OverviewShapeKind.Values -> shape.values.firstOrNull()?.second ?: "—"
    }

    /** dense 单行小格文本拟合（9 → 5.5dp，步进 0.25）；返回 (字号, 是否放得下)。 */
    fun fitDenseText(text: String, contentWidthDp: Float): Pair<Float, Boolean> {
        val textArea = contentWidthDp - 2f - OverviewSpec.DENSE_LOGO - 2f
        var size = OverviewSpec.DENSE_TEXT_START
        while (size > OverviewSpec.DENSE_TEXT_MIN && textWidthDp(text, size) > textArea && text.length > 1) {
            size -= 0.25f
        }
        return r2(size) to (textWidthDp(text, size) <= textArea + 0.4f)
    }

    /** tall 双行小格第二行（文字, 字号）：Windows 主 % / 状态文字 / 完整或紧凑金额 / 首列标签。 */
    fun tallSecondLine(shape: OverviewItemShape, contentWidthDp: Float): Pair<String, Float> = when (shape.kind) {
        OverviewShapeKind.Message -> shape.message to OverviewSpec.TALL_STATE_TEXT
        OverviewShapeKind.Windows -> shape.leadText to OverviewSpec.TALL_LEAD
        OverviewShapeKind.Balance -> {
            val g = contentWidthDp - 2f
            val full = amountWidth(shape.amountFull, OverviewSpec.TALL_AMOUNT)
            (if (full <= g) shape.amountFull else shape.amountCompact) to OverviewSpec.TALL_AMOUNT
        }
        OverviewShapeKind.Values -> (shape.values.firstOrNull()?.first ?: "—") to OverviewSpec.TALL_VALUE_VALUE
    }

    /** 金额完整文本是否能在给定列宽下按 72% 规则完整显示（否则用紧凑形式）。 */
    fun useFullAmount(shape: OverviewItemShape, sizeDp: Float, fitWidthDp: Float): Boolean =
        amountWidth(shape.amountFull, sizeDp) <= fitWidthDp * OverviewSpec.AMOUNT_MAX_RATIO

    private sealed class DensePart {
        abstract val shape: OverviewItemShape

        data class Tall(
            override val shape: OverviewItemShape,
            val line2H: Float,
            val line2Text: String,
            val line2Size: Float,
            val amountText: String,
        ) : DensePart()

        data class Flat(
            override val shape: OverviewItemShape,
            val text: String,
            val sizeDp: Float,
            val fits: Boolean,
        ) : DensePart()
    }

    private data class DenseCandidate(
        val profile: OverviewProfile,
        val cols: Int,
        val rows: Int,
        val tileW: Float,
        val cellH: Float,
        val parts: List<DensePart>,
        val score: Float,
        val contentW: Float,
    )

    /** tall 第二行高度（Robolectric/真机实测自然行高上限；padding 2 + 行 15/14 + 间距 2 + 刻度 2+4）。 */
    private fun tallLine2(shape: OverviewItemShape): Float = when (shape.kind) {
        OverviewShapeKind.Windows -> OverviewSpec.TALL_ROW_WINDOWS
        OverviewShapeKind.Balance -> OverviewSpec.TALL_ROW_BALANCE
        OverviewShapeKind.Values -> OverviewSpec.TALL_ROW_VALUES
        OverviewShapeKind.Message -> OverviewSpec.TALL_ROW_MESSAGE
    }

    private fun tallNeed(shape: OverviewItemShape): Float {
        var h = OverviewSpec.TALL_PAD_Y * 2f + OverviewSpec.TALL_ROW_TOP + OverviewSpec.TALL_ROW_GAP + tallLine2(shape)
        if (shape.kind == OverviewShapeKind.Windows) h += OverviewSpec.TALL_BAR_GAP + OverviewSpec.TALL_BAR_H
        return h
    }

    /**
     * 共用兜底（tall 双行小格优先，否则 dense 单行小格）：与设计稿 dense.js 同构——
     * 列数 1..min(n,8) 逐一尝试；tall 要求每个条目两行内容都放得下；flat 的文字在 9→5.5dp 内拟合；
     * 每格内容宽 g = 格宽 − 2×内边距 − 2（额外 2dp 余量，防字体度量差导致截断）；评分 tall 优先（格子越大越好）、
     * flat 取列数多且格宽大的；行高按可用高度平分、行距 4dp、列距 6dp（窄卡 3dp）。
     */
    private fun densePlan(
        n: Int,
        widthDp: Int,
        heightDp: Int,
        fs: Float,
        items: List<OverviewItemShape>,
    ): OverviewPlan {
        val hasHeader = widthDp >= 110
        val padX = if (hasHeader) 12 else 4
        val padY = if (hasHeader) 10 else 5
        val colGap = if (hasHeader) OverviewSpec.DENSE_COL_GAP else OverviewSpec.DENSE_COL_GAP_NARROW
        val headerGap = if (hasHeader) 4 else 0
        val titleDp = if (hasHeader) min(12f, r2(10.5f * fs)) else 0f
        val countDp = if (hasHeader) max(9f, titleDp - 0.5f) else 0f
        val titleH = if (hasHeader) lineCjk(titleDp) else 0f
        val availW = widthDp - padX * 2
        val availH = heightDp - padY * 2 - (if (hasHeader) titleH + headerGap else 0f)
        val rowGap = OverviewSpec.DENSE_ROW_GAP
        var best: DenseCandidate? = null
        for (cols in 1..min(n, 8)) {
            val rows = ceil(n.toFloat() / cols).toInt().coerceAtLeast(1)
            val tileW = floor(((availW - colGap * (cols - 1)) / cols) * 2f) / 2f
            val cellH = floor(((availH - rowGap * (rows - 1)) / rows) * 2f) / 2f
            val contentW = tileW - OverviewSpec.DENSE_PAD_X * 2
            val g = contentW - 2f
            if (g < 8f || cellH < 11f) continue

            // ---- tall（双行小格）：仅当每个条目的两行内容都放得下 ----
            run {
                var ok = true
                val parts = ArrayList<DensePart>(n)
                for (shape in items) {
                    val line2 = tallLine2(shape)
                    val line2Text: String
                    val line2Size: Float
                    val amountText = if (shape.kind == OverviewShapeKind.Balance) {
                        val full = amountWidth(shape.amountFull, OverviewSpec.TALL_AMOUNT)
                        if (full <= g) shape.amountFull else shape.amountCompact
                    } else ""
                    val l2w: Float = when (shape.kind) {
                        OverviewShapeKind.Message -> {
                            line2Text = shape.message
                            line2Size = OverviewSpec.TALL_STATE_TEXT
                            OverviewSpec.TALL_STATE_ICON + 2f + textWidthDp(shape.message, OverviewSpec.TALL_STATE_TEXT)
                        }
                        OverviewShapeKind.Windows -> {
                            line2Text = shape.leadText
                            line2Size = OverviewSpec.TALL_LEAD
                            textWidthDp(shape.leadText, OverviewSpec.TALL_LEAD)
                        }
                        OverviewShapeKind.Balance -> {
                            line2Text = amountText
                            line2Size = OverviewSpec.TALL_AMOUNT
                            amountWidth(amountText, OverviewSpec.TALL_AMOUNT)
                        }
                        OverviewShapeKind.Values -> {
                            val pair = shape.values.firstOrNull() ?: ("—" to "—")
                            line2Text = pair.first
                            line2Size = OverviewSpec.TALL_VALUE_VALUE
                            textWidthDp(pair.first, OverviewSpec.TALL_VALUE_LABEL, bold = false, medium = true) + 3f +
                                textWidthDp(pair.second, OverviewSpec.TALL_VALUE_VALUE)
                        }
                    }
                    val w1 = OverviewSpec.LOGO_TALL + 4f + textWidthDp("凭证", OverviewSpec.TALL_ALIAS)
                    if (w1 > g + 0.5f || l2w > g + 0.5f || tallNeed(shape) > cellH + 0.5f) {
                        ok = false
                        break
                    }
                    parts += DensePart.Tall(shape, line2, line2Text, line2Size, amountText)
                }
                if (ok) {
                    val score = 1000f + min(cellH, 80f) + min(g, 160f) * 0.4f
                    val cand = DenseCandidate(OverviewProfile.Tall, cols, rows, tileW, cellH, parts, score, contentW)
                    if (isBetterDense(cand, best)) best = cand
                }
            }

            // ---- flat（单行小格）：logo 12 + 拟合文字 + 细刻度 ----
            run {
                var ok = true
                val parts = ArrayList<DensePart>(n)
                for (shape in items) {
                    val text = when (shape.kind) {
                        OverviewShapeKind.Message -> shape.message
                        OverviewShapeKind.Windows -> shape.leadText
                        OverviewShapeKind.Balance -> shape.amountCompact
                        OverviewShapeKind.Values -> shape.values.firstOrNull()?.second ?: "—"
                    }
                    val textArea = g - OverviewSpec.DENSE_LOGO - 2f
                    var size = OverviewSpec.DENSE_TEXT_START
                    while (size > OverviewSpec.DENSE_TEXT_MIN &&
                        textWidthDp(text, size) > textArea &&
                        text.length > 1
                    ) {
                        size -= 0.25f
                    }
                    val fits = textWidthDp(text, size) <= textArea + 0.4f
                    val line = ceil(size * 1.25f)
                    val need = OverviewSpec.DENSE_PAD_Y * 2f + max(OverviewSpec.DENSE_LOGO.toFloat(), line) +
                        if (shape.kind == OverviewShapeKind.Windows) OverviewSpec.DENSE_BAR_GAP + OverviewSpec.DENSE_BAR_H else 0f
                    if (need > cellH + 0.6f) {
                        ok = false
                        break
                    }
                    parts += DensePart.Flat(shape, text, r2(size), fits)
                }
                if (ok) {
                    val score = OverviewSpec.DENSE_LOGO * 2f + cols * 0.6f + min(tileW, 90f) * 0.1f
                    val cand = DenseCandidate(OverviewProfile.Dense, cols, rows, tileW, cellH, parts, score, contentW)
                    if (isBetterDense(cand, best)) best = cand
                }
            }
        }
        val chosen = best ?: extremeFallback(n, widthDp, heightDp, hasHeader, items, padX, padY, colGap, headerGap, titleH)
        return buildDensePlan(chosen, hasHeader, padX, padY, colGap, headerGap, titleDp, countDp, titleH)
    }

    private fun isBetterDense(cand: DenseCandidate, best: DenseCandidate?): Boolean {
        if (best == null) return true
        val candTall = cand.profile == OverviewProfile.Tall
        val bestTall = best.profile == OverviewProfile.Tall
        if (candTall != bestTall) return candTall
        return cand.score > best.score + 1e-6f
    }

    /** 极端合成尺寸（低于生产最小值 300×110）兜底：单行小格、列数 = 条目数，保证全部展示不越界。 */
    private fun extremeFallback(
        n: Int,
        widthDp: Int,
        heightDp: Int,
        hasHeader: Boolean,
        items: List<OverviewItemShape>,
        padX: Int,
        padY: Int,
        colGap: Int,
        headerGap: Int,
        titleH: Float,
    ): DenseCandidate {
        val cols = min(n, 8).coerceAtLeast(1)
        val rows = ceil(n.toFloat() / cols).toInt().coerceAtLeast(1)
        val availW = (widthDp - padX * 2).coerceAtLeast(cols * 8)
        val availH = (heightDp - padY * 2 - (if (hasHeader) titleH + headerGap else 0f)).coerceAtLeast(rows * 12f)
        val tileW = floor(((availW - colGap * (cols - 1)) / cols) * 2f) / 2f
        val cellH = floor(((availH - OverviewSpec.DENSE_ROW_GAP * (rows - 1)) / rows) * 2f) / 2f
        val contentW = max(8f, tileW - OverviewSpec.DENSE_PAD_X * 2)
        val parts = items.map { shape ->
            DensePart.Flat(shape, "", OverviewSpec.DENSE_TEXT_MIN, fits = false)
        }
        return DenseCandidate(OverviewProfile.Dense, cols, rows, tileW, cellH, parts, 0f, contentW)
    }

    private fun buildDensePlan(
        chosen: DenseCandidate,
        hasHeader: Boolean,
        padX: Int,
        padY: Int,
        colGap: Int,
        headerGap: Int,
        titleDp: Float,
        countDp: Float,
        titleH: Float,
    ): OverviewPlan {
        val rowGap = OverviewSpec.DENSE_ROW_GAP
        val isTall = chosen.profile == OverviewProfile.Tall
        val padT = padY
        val padB = padY
        val estimated = padT + titleH + headerGap + chosen.rows * chosen.cellH + (chosen.rows - 1) * rowGap + padB
        return OverviewPlan(
            profile = chosen.profile,
            columns = chosen.cols,
            rows = chosen.rows,
            scale = 1f,
            itemWidthDp = chosen.tileW,
            itemHeightDp = chosen.cellH,
            contentWidthDp = chosen.contentW,
            fitWidthDp = chosen.contentW,
            logoDp = if (isTall) OverviewSpec.LOGO_TALL else OverviewSpec.LOGO_DENSE,
            aliasDp = OverviewSpec.TALL_ALIAS,
            leadDp = OverviewSpec.TALL_LEAD,
            amountDp = OverviewSpec.TALL_AMOUNT,
            chipPctDp = 0f,
            chipIconDp = 0f,
            valueLabelDp = OverviewSpec.TALL_VALUE_LABEL,
            valueValueDp = OverviewSpec.TALL_VALUE_VALUE,
            stateTextDp = OverviewSpec.TALL_STATE_TEXT,
            stateIconDp = OverviewSpec.TALL_STATE_ICON,
            titleDp = titleDp,
            countDp = countDp,
            rowADp = if (isTall) OverviewSpec.TALL_ROW_TOP else max(OverviewSpec.DENSE_LOGO.toFloat(), 12f),
            barGapDp = if (isTall) OverviewSpec.TALL_BAR_GAP else OverviewSpec.DENSE_BAR_GAP,
            barHeightDp = if (isTall) OverviewSpec.TALL_BAR_H else OverviewSpec.DENSE_BAR_H,
            barCells = cellsFor(chosen.contentW),
            padStartDp = padX,
            padTopDp = padT,
            padEndDp = padX,
            padBottomDp = padB,
            hasHeader = hasHeader,
            titleHeightDp = titleH,
            headerGapDp = headerGap,
            rowGapDp = rowGap,
            columnGapDp = colGap,
            tilePadXDp = if (isTall) OverviewSpec.TALL_PAD_X else OverviewSpec.DENSE_PAD_X,
            tilePadYDp = if (isTall) OverviewSpec.TALL_PAD_Y else OverviewSpec.DENSE_PAD_Y,
            estimatedHeightDp = estimated,
        )
    }

    private val EM_SIZES = floatArrayOf(7.0f, 8.0f, 9.0f, 10.0f, 11.0f, 12.0f, 13.0f, 14.0f, 16.0f, 18.0f)

    /**
     * ASCII 0x20..0x7E（97 字符，按 ASCII 顺序）+ 特殊符号 ['¥','€','£','—','…','·']（索引 97..102）的逐字符 em 宽，
     * 按字号 7..18dp 在无头 Chromium 以系统字体（PingFang SC / Helvetica Neue）实测；CJK 与未知字符按 1.0em。
     */
    private val EM_BOLD = arrayOf(
        // 7dp
        floatArrayOf(
            0.2905f, 0.3892f, 0.6016f, 0.7041f, 0.7041f, 1.0684f, 0.7773f, 0.3804f, 0.4614f, 0.4614f, 0.5171f, 0.7041f,
            0.3804f, 0.5171f, 0.3804f, 0.3672f, 0.7173f, 0.5444f, 0.6758f, 0.7017f, 0.7197f, 0.6963f, 0.7163f, 0.6372f,
            0.7266f, 0.7163f, 0.3804f, 0.3804f, 0.7041f, 0.7041f, 0.7041f, 0.5898f, 0.9600f, 0.7651f, 0.7261f, 0.7739f,
            0.7803f, 0.6548f, 0.6304f, 0.7930f, 0.8159f, 0.3511f, 0.6338f, 0.7422f, 0.6274f, 0.9395f, 0.8008f, 0.8193f,
            0.7065f, 0.8193f, 0.7271f, 0.7080f, 0.6929f, 0.7930f, 0.7539f, 1.0420f, 0.7622f, 0.7407f, 0.7085f, 0.4614f,
            0.3672f, 0.4614f, 0.7041f, 0.6602f, 0.5327f, 0.6226f, 0.6841f, 0.6201f, 0.6841f, 0.6338f, 0.4409f, 0.6782f,
            0.6650f, 0.3198f, 0.3198f, 0.6343f, 0.3276f, 0.9648f, 0.6602f, 0.6523f, 0.6797f, 0.6802f, 0.4678f, 0.5991f,
            0.4453f, 0.6602f, 0.6157f, 0.8799f, 0.6133f, 0.6299f, 0.5991f, 0.4614f, 0.3320f, 0.4614f, 0.7041f, 0.7041f,
            0.7339f, 0.7041f, 0.9395f, 0.9868f, 0.3804f,
        ),
        // 8dp
        floatArrayOf(
            0.2837f, 0.3823f, 0.5947f, 0.6973f, 0.6973f, 1.0615f, 0.7705f, 0.3735f, 0.4546f, 0.4546f, 0.5103f, 0.6973f,
            0.3735f, 0.5103f, 0.3735f, 0.3604f, 0.7104f, 0.5376f, 0.6689f, 0.6948f, 0.7129f, 0.6895f, 0.7095f, 0.6304f,
            0.7197f, 0.7095f, 0.3735f, 0.3735f, 0.6973f, 0.6973f, 0.6973f, 0.5830f, 0.9531f, 0.7583f, 0.7192f, 0.7671f,
            0.7734f, 0.6479f, 0.6235f, 0.7861f, 0.8091f, 0.3442f, 0.6270f, 0.7354f, 0.6206f, 0.9326f, 0.7939f, 0.8125f,
            0.6997f, 0.8125f, 0.7202f, 0.7012f, 0.6860f, 0.7861f, 0.7471f, 1.0352f, 0.7554f, 0.7339f, 0.7017f, 0.4546f,
            0.3604f, 0.4546f, 0.6973f, 0.6533f, 0.5259f, 0.6157f, 0.6772f, 0.6133f, 0.6772f, 0.6270f, 0.4341f, 0.6714f,
            0.6582f, 0.3130f, 0.3130f, 0.6274f, 0.3208f, 0.9580f, 0.6533f, 0.6455f, 0.6729f, 0.6733f, 0.4609f, 0.5923f,
            0.4385f, 0.6533f, 0.6089f, 0.8730f, 0.6064f, 0.6230f, 0.5923f, 0.4546f, 0.3252f, 0.4546f, 0.6973f, 0.6973f,
            0.7271f, 0.6973f, 0.9326f, 0.9800f, 0.3735f,
        ),
        // 9dp
        floatArrayOf(
            0.2764f, 0.3750f, 0.5874f, 0.6899f, 0.6899f, 1.0542f, 0.7632f, 0.3662f, 0.4473f, 0.4473f, 0.5029f, 0.6899f,
            0.3662f, 0.5029f, 0.3662f, 0.3530f, 0.7031f, 0.5303f, 0.6616f, 0.6875f, 0.7056f, 0.6821f, 0.7021f, 0.6230f,
            0.7124f, 0.7021f, 0.3662f, 0.3662f, 0.6899f, 0.6899f, 0.6899f, 0.5757f, 0.9458f, 0.7510f, 0.7119f, 0.7598f,
            0.7661f, 0.6406f, 0.6162f, 0.7788f, 0.8018f, 0.3369f, 0.6196f, 0.7280f, 0.6133f, 0.9253f, 0.7866f, 0.8052f,
            0.6924f, 0.8052f, 0.7129f, 0.6938f, 0.6787f, 0.7788f, 0.7397f, 1.0278f, 0.7480f, 0.7266f, 0.6943f, 0.4473f,
            0.3530f, 0.4473f, 0.6899f, 0.6460f, 0.5186f, 0.6084f, 0.6699f, 0.6060f, 0.6699f, 0.6196f, 0.4268f, 0.6641f,
            0.6509f, 0.3057f, 0.3057f, 0.6201f, 0.3135f, 0.9507f, 0.6460f, 0.6382f, 0.6655f, 0.6660f, 0.4536f, 0.5850f,
            0.4312f, 0.6460f, 0.6016f, 0.8657f, 0.5991f, 0.6157f, 0.5850f, 0.4473f, 0.3179f, 0.4473f, 0.6899f, 0.6899f,
            0.7197f, 0.6899f, 0.9253f, 0.9727f, 0.3662f,
        ),
        // 10dp
        floatArrayOf(
            0.2695f, 0.3682f, 0.5806f, 0.6831f, 0.6831f, 1.0474f, 0.7563f, 0.3594f, 0.4404f, 0.4404f, 0.4961f, 0.6831f,
            0.3594f, 0.4961f, 0.3594f, 0.3462f, 0.6963f, 0.5234f, 0.6548f, 0.6807f, 0.6987f, 0.6753f, 0.6953f, 0.6162f,
            0.7056f, 0.6953f, 0.3594f, 0.3594f, 0.6831f, 0.6831f, 0.6831f, 0.5688f, 0.9390f, 0.7441f, 0.7051f, 0.7529f,
            0.7593f, 0.6338f, 0.6094f, 0.7720f, 0.7949f, 0.3301f, 0.6128f, 0.7212f, 0.6064f, 0.9185f, 0.7798f, 0.7983f,
            0.6855f, 0.7983f, 0.7061f, 0.6870f, 0.6719f, 0.7720f, 0.7329f, 1.0210f, 0.7412f, 0.7197f, 0.6875f, 0.4404f,
            0.3462f, 0.4404f, 0.6831f, 0.6392f, 0.5117f, 0.6016f, 0.6631f, 0.5991f, 0.6631f, 0.6128f, 0.4199f, 0.6572f,
            0.6440f, 0.2988f, 0.2988f, 0.6133f, 0.3066f, 0.9438f, 0.6392f, 0.6313f, 0.6587f, 0.6592f, 0.4468f, 0.5781f,
            0.4243f, 0.6392f, 0.5947f, 0.8589f, 0.5923f, 0.6089f, 0.5781f, 0.4404f, 0.3110f, 0.4404f, 0.6831f, 0.6831f,
            0.7129f, 0.6831f, 0.9185f, 0.9658f, 0.3594f,
        ),
        // 11dp
        floatArrayOf(
            0.2637f, 0.3623f, 0.5747f, 0.6772f, 0.6772f, 1.0415f, 0.7505f, 0.3535f, 0.4346f, 0.4346f, 0.4902f, 0.6772f,
            0.3535f, 0.4902f, 0.3535f, 0.3403f, 0.6904f, 0.5176f, 0.6489f, 0.6748f, 0.6929f, 0.6694f, 0.6895f, 0.6104f,
            0.6997f, 0.6895f, 0.3535f, 0.3535f, 0.6772f, 0.6772f, 0.6772f, 0.5630f, 0.9331f, 0.7383f, 0.6992f, 0.7471f,
            0.7534f, 0.6279f, 0.6035f, 0.7661f, 0.7891f, 0.3242f, 0.6069f, 0.7153f, 0.6006f, 0.9126f, 0.7739f, 0.7925f,
            0.6797f, 0.7925f, 0.7002f, 0.6812f, 0.6660f, 0.7661f, 0.7271f, 1.0151f, 0.7354f, 0.7139f, 0.6816f, 0.4346f,
            0.3403f, 0.4346f, 0.6772f, 0.6333f, 0.5059f, 0.5957f, 0.6572f, 0.5933f, 0.6572f, 0.6069f, 0.4141f, 0.6514f,
            0.6382f, 0.2930f, 0.2930f, 0.6074f, 0.3008f, 0.9380f, 0.6333f, 0.6255f, 0.6528f, 0.6533f, 0.4409f, 0.5723f,
            0.4185f, 0.6333f, 0.5889f, 0.8530f, 0.5864f, 0.6030f, 0.5723f, 0.4346f, 0.3052f, 0.4346f, 0.6772f, 0.6772f,
            0.7070f, 0.6772f, 0.9126f, 0.9600f, 0.3535f,
        ),
        // 12dp
        floatArrayOf(
            0.2578f, 0.3564f, 0.5688f, 0.6714f, 0.6714f, 1.0356f, 0.7446f, 0.3477f, 0.4287f, 0.4287f, 0.4844f, 0.6714f,
            0.3477f, 0.4844f, 0.3477f, 0.3345f, 0.6846f, 0.5117f, 0.6431f, 0.6689f, 0.6870f, 0.6636f, 0.6836f, 0.6045f,
            0.6938f, 0.6836f, 0.3477f, 0.3477f, 0.6714f, 0.6714f, 0.6714f, 0.5571f, 0.9272f, 0.7324f, 0.6934f, 0.7412f,
            0.7476f, 0.6221f, 0.5977f, 0.7603f, 0.7832f, 0.3184f, 0.6011f, 0.7095f, 0.5947f, 0.9067f, 0.7681f, 0.7866f,
            0.6738f, 0.7866f, 0.6943f, 0.6753f, 0.6602f, 0.7603f, 0.7212f, 1.0093f, 0.7295f, 0.7080f, 0.6758f, 0.4287f,
            0.3345f, 0.4287f, 0.6714f, 0.6274f, 0.5000f, 0.5898f, 0.6514f, 0.5874f, 0.6514f, 0.6011f, 0.4082f, 0.6455f,
            0.6323f, 0.2871f, 0.2871f, 0.6016f, 0.2949f, 0.9321f, 0.6274f, 0.6196f, 0.6470f, 0.6475f, 0.4351f, 0.5664f,
            0.4126f, 0.6274f, 0.5830f, 0.8472f, 0.5806f, 0.5972f, 0.5664f, 0.4287f, 0.2993f, 0.4287f, 0.6714f, 0.6714f,
            0.7012f, 0.6714f, 0.9067f, 0.9541f, 0.3477f,
        ),
        // 13dp
        floatArrayOf(
            0.2520f, 0.3506f, 0.5630f, 0.6655f, 0.6655f, 1.0298f, 0.7388f, 0.3418f, 0.4229f, 0.4229f, 0.4785f, 0.6655f,
            0.3418f, 0.4785f, 0.3418f, 0.3286f, 0.6787f, 0.5059f, 0.6372f, 0.6631f, 0.6812f, 0.6577f, 0.6777f, 0.5986f,
            0.6880f, 0.6777f, 0.3418f, 0.3418f, 0.6655f, 0.6655f, 0.6655f, 0.5513f, 0.9214f, 0.7266f, 0.6875f, 0.7354f,
            0.7417f, 0.6162f, 0.5918f, 0.7544f, 0.7773f, 0.3125f, 0.5952f, 0.7036f, 0.5889f, 0.9009f, 0.7622f, 0.7808f,
            0.6680f, 0.7808f, 0.6885f, 0.6694f, 0.6543f, 0.7544f, 0.7153f, 1.0034f, 0.7236f, 0.7021f, 0.6699f, 0.4229f,
            0.3286f, 0.4229f, 0.6655f, 0.6216f, 0.4941f, 0.5840f, 0.6455f, 0.5815f, 0.6455f, 0.5952f, 0.4023f, 0.6396f,
            0.6265f, 0.2813f, 0.2813f, 0.5957f, 0.2891f, 0.9263f, 0.6216f, 0.6138f, 0.6411f, 0.6416f, 0.4292f, 0.5605f,
            0.4067f, 0.6216f, 0.5771f, 0.8413f, 0.5747f, 0.5913f, 0.5605f, 0.4229f, 0.2935f, 0.4229f, 0.6655f, 0.6655f,
            0.6953f, 0.6655f, 0.9009f, 0.9482f, 0.3418f,
        ),
        // 14dp
        floatArrayOf(
            0.2471f, 0.3457f, 0.5581f, 0.6606f, 0.6606f, 1.0249f, 0.7339f, 0.3369f, 0.4180f, 0.4180f, 0.4736f, 0.6606f,
            0.3369f, 0.4736f, 0.3369f, 0.3237f, 0.6738f, 0.5010f, 0.6323f, 0.6582f, 0.6763f, 0.6528f, 0.6729f, 0.5938f,
            0.6831f, 0.6729f, 0.3369f, 0.3369f, 0.6606f, 0.6606f, 0.6606f, 0.5464f, 0.9165f, 0.7217f, 0.6826f, 0.7305f,
            0.7368f, 0.6113f, 0.5869f, 0.7495f, 0.7725f, 0.3076f, 0.5903f, 0.6987f, 0.5840f, 0.8960f, 0.7573f, 0.7759f,
            0.6631f, 0.7759f, 0.6836f, 0.6646f, 0.6494f, 0.7495f, 0.7104f, 0.9985f, 0.7188f, 0.6973f, 0.6650f, 0.4180f,
            0.3237f, 0.4180f, 0.6606f, 0.6167f, 0.4893f, 0.5791f, 0.6406f, 0.5767f, 0.6406f, 0.5903f, 0.3975f, 0.6348f,
            0.6216f, 0.2764f, 0.2764f, 0.5908f, 0.2842f, 0.9214f, 0.6167f, 0.6089f, 0.6362f, 0.6367f, 0.4243f, 0.5557f,
            0.4019f, 0.6167f, 0.5723f, 0.8364f, 0.5698f, 0.5864f, 0.5557f, 0.4180f, 0.2886f, 0.4180f, 0.6606f, 0.6606f,
            0.6904f, 0.6606f, 0.8960f, 0.9434f, 0.3369f,
        ),
        // 16dp
        floatArrayOf(
            0.2383f, 0.3369f, 0.5493f, 0.6519f, 0.6519f, 1.0161f, 0.7251f, 0.3281f, 0.4092f, 0.4092f, 0.4648f, 0.6519f,
            0.3281f, 0.4648f, 0.3281f, 0.3149f, 0.6650f, 0.4922f, 0.6235f, 0.6494f, 0.6675f, 0.6440f, 0.6641f, 0.5850f,
            0.6743f, 0.6641f, 0.3281f, 0.3281f, 0.6519f, 0.6519f, 0.6519f, 0.5376f, 0.9077f, 0.7129f, 0.6738f, 0.7217f,
            0.7280f, 0.6025f, 0.5781f, 0.7407f, 0.7637f, 0.2988f, 0.5815f, 0.6899f, 0.5752f, 0.8872f, 0.7485f, 0.7671f,
            0.6543f, 0.7671f, 0.6748f, 0.6558f, 0.6406f, 0.7407f, 0.7017f, 0.9897f, 0.7100f, 0.6885f, 0.6563f, 0.4092f,
            0.3149f, 0.4092f, 0.6519f, 0.6079f, 0.4805f, 0.5703f, 0.6318f, 0.5679f, 0.6318f, 0.5815f, 0.3887f, 0.6260f,
            0.6128f, 0.2676f, 0.2676f, 0.5820f, 0.2754f, 0.9126f, 0.6079f, 0.6001f, 0.6274f, 0.6279f, 0.4155f, 0.5469f,
            0.3931f, 0.6079f, 0.5635f, 0.8276f, 0.5610f, 0.5776f, 0.5469f, 0.4092f, 0.2798f, 0.4092f, 0.6519f, 0.6519f,
            0.6816f, 0.6519f, 0.8872f, 0.9346f, 0.3281f,
        ),
        // 18dp
        floatArrayOf(
            0.2305f, 0.3301f, 0.5391f, 0.6455f, 0.6460f, 1.0044f, 0.7183f, 0.3198f, 0.4023f, 0.4023f, 0.4585f, 0.6460f,
            0.3184f, 0.4580f, 0.3184f, 0.3086f, 0.6587f, 0.4858f, 0.6167f, 0.6426f, 0.6606f, 0.6372f, 0.6577f, 0.5786f,
            0.6675f, 0.6577f, 0.3184f, 0.3184f, 0.6460f, 0.6460f, 0.6460f, 0.5317f, 0.9009f, 0.7061f, 0.6665f, 0.7153f,
            0.7207f, 0.5952f, 0.5708f, 0.7344f, 0.7563f, 0.2915f, 0.5747f, 0.6821f, 0.5679f, 0.8799f, 0.7412f, 0.7603f,
            0.6465f, 0.7603f, 0.6675f, 0.6484f, 0.6333f, 0.7334f, 0.6948f, 0.9829f, 0.7031f, 0.6816f, 0.6489f, 0.4023f,
            0.3086f, 0.4023f, 0.6460f, 0.6006f, 0.4756f, 0.5635f, 0.6245f, 0.5610f, 0.6245f, 0.5742f, 0.3813f, 0.6187f,
            0.6055f, 0.2607f, 0.2603f, 0.5742f, 0.2681f, 0.9048f, 0.6006f, 0.5933f, 0.6201f, 0.6206f, 0.4072f, 0.5396f,
            0.3857f, 0.6006f, 0.5557f, 0.8203f, 0.5537f, 0.5703f, 0.5391f, 0.4023f, 0.2725f, 0.4023f, 0.6460f, 0.6460f,
            0.6743f, 0.6460f, 0.8799f, 0.9175f, 0.3184f,
        ),
    )

    /** 同上，medium（500）权重（数值标签等次级文字）。 */
    private val EM_MEDIUM = arrayOf(
        // 7dp
        floatArrayOf(
            0.3062f, 0.3589f, 0.5405f, 0.6763f, 0.6763f, 0.9946f, 0.7554f, 0.3467f, 0.4302f, 0.4302f, 0.5088f, 0.6763f,
            0.3467f, 0.5088f, 0.3467f, 0.3472f, 0.6807f, 0.5127f, 0.6494f, 0.6738f, 0.6909f, 0.6660f, 0.6851f, 0.6138f,
            0.6899f, 0.6851f, 0.3467f, 0.3467f, 0.6763f, 0.6763f, 0.6763f, 0.5601f, 0.9536f, 0.7261f, 0.7021f, 0.7568f,
            0.7661f, 0.6372f, 0.6133f, 0.7837f, 0.7886f, 0.3174f, 0.5918f, 0.7085f, 0.6094f, 0.9175f, 0.7837f, 0.8091f,
            0.6807f, 0.8091f, 0.6997f, 0.6826f, 0.6753f, 0.7778f, 0.7222f, 1.0142f, 0.7285f, 0.7056f, 0.6992f, 0.4302f,
            0.3472f, 0.4302f, 0.6763f, 0.6309f, 0.5327f, 0.5972f, 0.6592f, 0.6016f, 0.6592f, 0.6138f, 0.4102f, 0.6543f,
            0.6357f, 0.2930f, 0.2930f, 0.5952f, 0.2998f, 0.9233f, 0.6309f, 0.6333f, 0.6553f, 0.6548f, 0.4316f, 0.5703f,
            0.4126f, 0.6309f, 0.5884f, 0.8315f, 0.5757f, 0.5938f, 0.5811f, 0.4302f, 0.3052f, 0.4302f, 0.6763f, 0.6763f,
            0.6865f, 0.6763f, 0.9175f, 0.8872f, 0.3467f,
        ),
        // 8dp
        floatArrayOf(
            0.2993f, 0.3521f, 0.5337f, 0.6694f, 0.6694f, 0.9878f, 0.7485f, 0.3398f, 0.4233f, 0.4233f, 0.5020f, 0.6694f,
            0.3398f, 0.5020f, 0.3398f, 0.3403f, 0.6738f, 0.5059f, 0.6426f, 0.6670f, 0.6841f, 0.6592f, 0.6782f, 0.6069f,
            0.6831f, 0.6782f, 0.3398f, 0.3398f, 0.6694f, 0.6694f, 0.6694f, 0.5532f, 0.9468f, 0.7192f, 0.6953f, 0.7500f,
            0.7593f, 0.6304f, 0.6064f, 0.7769f, 0.7817f, 0.3105f, 0.5850f, 0.7017f, 0.6025f, 0.9106f, 0.7769f, 0.8022f,
            0.6738f, 0.8022f, 0.6929f, 0.6758f, 0.6685f, 0.7710f, 0.7153f, 1.0073f, 0.7217f, 0.6987f, 0.6924f, 0.4233f,
            0.3403f, 0.4233f, 0.6694f, 0.6240f, 0.5259f, 0.5903f, 0.6523f, 0.5947f, 0.6523f, 0.6069f, 0.4033f, 0.6475f,
            0.6289f, 0.2861f, 0.2861f, 0.5884f, 0.2930f, 0.9165f, 0.6240f, 0.6265f, 0.6484f, 0.6479f, 0.4248f, 0.5635f,
            0.4058f, 0.6240f, 0.5815f, 0.8247f, 0.5688f, 0.5869f, 0.5742f, 0.4233f, 0.2983f, 0.4233f, 0.6694f, 0.6694f,
            0.6797f, 0.6694f, 0.9106f, 0.8804f, 0.3398f,
        ),
        // 9dp
        floatArrayOf(
            0.2920f, 0.3447f, 0.5264f, 0.6621f, 0.6621f, 0.9805f, 0.7412f, 0.3325f, 0.4160f, 0.4160f, 0.4946f, 0.6621f,
            0.3325f, 0.4946f, 0.3325f, 0.3330f, 0.6665f, 0.4985f, 0.6353f, 0.6597f, 0.6768f, 0.6519f, 0.6709f, 0.5996f,
            0.6758f, 0.6709f, 0.3325f, 0.3325f, 0.6621f, 0.6621f, 0.6621f, 0.5459f, 0.9395f, 0.7119f, 0.6880f, 0.7427f,
            0.7520f, 0.6230f, 0.5991f, 0.7695f, 0.7744f, 0.3032f, 0.5776f, 0.6943f, 0.5952f, 0.9033f, 0.7695f, 0.7949f,
            0.6665f, 0.7949f, 0.6855f, 0.6685f, 0.6611f, 0.7637f, 0.7080f, 1.0000f, 0.7144f, 0.6914f, 0.6851f, 0.4160f,
            0.3330f, 0.4160f, 0.6621f, 0.6167f, 0.5186f, 0.5830f, 0.6450f, 0.5874f, 0.6450f, 0.5996f, 0.3960f, 0.6401f,
            0.6216f, 0.2788f, 0.2788f, 0.5811f, 0.2856f, 0.9092f, 0.6167f, 0.6191f, 0.6411f, 0.6406f, 0.4175f, 0.5562f,
            0.3984f, 0.6167f, 0.5742f, 0.8174f, 0.5615f, 0.5796f, 0.5669f, 0.4160f, 0.2910f, 0.4160f, 0.6621f, 0.6621f,
            0.6724f, 0.6621f, 0.9033f, 0.8730f, 0.3325f,
        ),
        // 10dp
        floatArrayOf(
            0.2852f, 0.3379f, 0.5195f, 0.6553f, 0.6553f, 0.9736f, 0.7344f, 0.3257f, 0.4092f, 0.4092f, 0.4878f, 0.6553f,
            0.3257f, 0.4878f, 0.3257f, 0.3262f, 0.6597f, 0.4917f, 0.6284f, 0.6528f, 0.6699f, 0.6450f, 0.6641f, 0.5928f,
            0.6689f, 0.6641f, 0.3257f, 0.3257f, 0.6553f, 0.6553f, 0.6553f, 0.5391f, 0.9326f, 0.7051f, 0.6812f, 0.7358f,
            0.7451f, 0.6162f, 0.5923f, 0.7627f, 0.7676f, 0.2964f, 0.5708f, 0.6875f, 0.5884f, 0.8965f, 0.7627f, 0.7881f,
            0.6597f, 0.7881f, 0.6787f, 0.6616f, 0.6543f, 0.7568f, 0.7012f, 0.9932f, 0.7075f, 0.6846f, 0.6782f, 0.4092f,
            0.3262f, 0.4092f, 0.6553f, 0.6099f, 0.5117f, 0.5762f, 0.6382f, 0.5806f, 0.6382f, 0.5928f, 0.3892f, 0.6333f,
            0.6147f, 0.2720f, 0.2720f, 0.5742f, 0.2788f, 0.9023f, 0.6099f, 0.6123f, 0.6343f, 0.6338f, 0.4106f, 0.5493f,
            0.3916f, 0.6099f, 0.5674f, 0.8105f, 0.5547f, 0.5728f, 0.5601f, 0.4092f, 0.2842f, 0.4092f, 0.6553f, 0.6553f,
            0.6655f, 0.6553f, 0.8965f, 0.8662f, 0.3257f,
        ),
        // 11dp
        floatArrayOf(
            0.2793f, 0.3320f, 0.5137f, 0.6494f, 0.6494f, 0.9678f, 0.7285f, 0.3198f, 0.4033f, 0.4033f, 0.4819f, 0.6494f,
            0.3198f, 0.4819f, 0.3198f, 0.3203f, 0.6538f, 0.4858f, 0.6226f, 0.6470f, 0.6641f, 0.6392f, 0.6582f, 0.5869f,
            0.6631f, 0.6582f, 0.3198f, 0.3198f, 0.6494f, 0.6494f, 0.6494f, 0.5332f, 0.9268f, 0.6992f, 0.6753f, 0.7300f,
            0.7393f, 0.6104f, 0.5864f, 0.7568f, 0.7617f, 0.2905f, 0.5649f, 0.6816f, 0.5825f, 0.8906f, 0.7568f, 0.7822f,
            0.6538f, 0.7822f, 0.6729f, 0.6558f, 0.6484f, 0.7510f, 0.6953f, 0.9873f, 0.7017f, 0.6787f, 0.6724f, 0.4033f,
            0.3203f, 0.4033f, 0.6494f, 0.6040f, 0.5059f, 0.5703f, 0.6323f, 0.5747f, 0.6323f, 0.5869f, 0.3833f, 0.6274f,
            0.6089f, 0.2661f, 0.2661f, 0.5684f, 0.2729f, 0.8965f, 0.6040f, 0.6064f, 0.6284f, 0.6279f, 0.4048f, 0.5435f,
            0.3857f, 0.6040f, 0.5615f, 0.8047f, 0.5488f, 0.5669f, 0.5542f, 0.4033f, 0.2783f, 0.4033f, 0.6494f, 0.6494f,
            0.6597f, 0.6494f, 0.8906f, 0.8604f, 0.3198f,
        ),
        // 12dp
        floatArrayOf(
            0.2734f, 0.3262f, 0.5078f, 0.6436f, 0.6436f, 0.9619f, 0.7227f, 0.3140f, 0.3975f, 0.3975f, 0.4761f, 0.6436f,
            0.3140f, 0.4761f, 0.3140f, 0.3145f, 0.6479f, 0.4800f, 0.6167f, 0.6411f, 0.6582f, 0.6333f, 0.6523f, 0.5811f,
            0.6572f, 0.6523f, 0.3140f, 0.3140f, 0.6436f, 0.6436f, 0.6436f, 0.5273f, 0.9209f, 0.6934f, 0.6694f, 0.7241f,
            0.7334f, 0.6045f, 0.5806f, 0.7510f, 0.7559f, 0.2847f, 0.5591f, 0.6758f, 0.5767f, 0.8848f, 0.7510f, 0.7764f,
            0.6479f, 0.7764f, 0.6670f, 0.6499f, 0.6426f, 0.7451f, 0.6895f, 0.9814f, 0.6958f, 0.6729f, 0.6665f, 0.3975f,
            0.3145f, 0.3975f, 0.6436f, 0.5981f, 0.5000f, 0.5645f, 0.6265f, 0.5688f, 0.6265f, 0.5811f, 0.3774f, 0.6216f,
            0.6030f, 0.2603f, 0.2603f, 0.5625f, 0.2671f, 0.8906f, 0.5981f, 0.6006f, 0.6226f, 0.6221f, 0.3989f, 0.5376f,
            0.3799f, 0.5981f, 0.5557f, 0.7988f, 0.5430f, 0.5610f, 0.5483f, 0.3975f, 0.2725f, 0.3975f, 0.6436f, 0.6436f,
            0.6538f, 0.6436f, 0.8848f, 0.8545f, 0.3140f,
        ),
        // 13dp
        floatArrayOf(
            0.2676f, 0.3203f, 0.5020f, 0.6377f, 0.6377f, 0.9561f, 0.7168f, 0.3081f, 0.3916f, 0.3916f, 0.4702f, 0.6377f,
            0.3081f, 0.4702f, 0.3081f, 0.3086f, 0.6421f, 0.4741f, 0.6108f, 0.6353f, 0.6523f, 0.6274f, 0.6465f, 0.5752f,
            0.6514f, 0.6465f, 0.3081f, 0.3081f, 0.6377f, 0.6377f, 0.6377f, 0.5215f, 0.9150f, 0.6875f, 0.6636f, 0.7183f,
            0.7275f, 0.5986f, 0.5747f, 0.7451f, 0.7500f, 0.2788f, 0.5532f, 0.6699f, 0.5708f, 0.8789f, 0.7451f, 0.7705f,
            0.6421f, 0.7705f, 0.6611f, 0.6440f, 0.6367f, 0.7393f, 0.6836f, 0.9756f, 0.6899f, 0.6670f, 0.6606f, 0.3916f,
            0.3086f, 0.3916f, 0.6377f, 0.5923f, 0.4941f, 0.5586f, 0.6206f, 0.5630f, 0.6206f, 0.5752f, 0.3716f, 0.6157f,
            0.5972f, 0.2544f, 0.2544f, 0.5566f, 0.2612f, 0.8848f, 0.5923f, 0.5947f, 0.6167f, 0.6162f, 0.3931f, 0.5317f,
            0.3740f, 0.5923f, 0.5498f, 0.7930f, 0.5371f, 0.5552f, 0.5425f, 0.3916f, 0.2666f, 0.3916f, 0.6377f, 0.6377f,
            0.6479f, 0.6377f, 0.8789f, 0.8486f, 0.3081f,
        ),
        // 14dp
        floatArrayOf(
            0.2627f, 0.3154f, 0.4971f, 0.6328f, 0.6328f, 0.9512f, 0.7119f, 0.3032f, 0.3867f, 0.3867f, 0.4653f, 0.6328f,
            0.3032f, 0.4653f, 0.3032f, 0.3037f, 0.6372f, 0.4692f, 0.6060f, 0.6304f, 0.6475f, 0.6226f, 0.6416f, 0.5703f,
            0.6465f, 0.6416f, 0.3032f, 0.3032f, 0.6328f, 0.6328f, 0.6328f, 0.5166f, 0.9102f, 0.6826f, 0.6587f, 0.7134f,
            0.7227f, 0.5938f, 0.5698f, 0.7402f, 0.7451f, 0.2739f, 0.5483f, 0.6650f, 0.5659f, 0.8740f, 0.7402f, 0.7656f,
            0.6372f, 0.7656f, 0.6563f, 0.6392f, 0.6318f, 0.7344f, 0.6787f, 0.9707f, 0.6851f, 0.6621f, 0.6558f, 0.3867f,
            0.3037f, 0.3867f, 0.6328f, 0.5874f, 0.4893f, 0.5537f, 0.6157f, 0.5581f, 0.6157f, 0.5703f, 0.3667f, 0.6108f,
            0.5923f, 0.2495f, 0.2495f, 0.5518f, 0.2563f, 0.8799f, 0.5874f, 0.5898f, 0.6118f, 0.6113f, 0.3882f, 0.5269f,
            0.3691f, 0.5874f, 0.5449f, 0.7881f, 0.5322f, 0.5503f, 0.5376f, 0.3867f, 0.2617f, 0.3867f, 0.6328f, 0.6328f,
            0.6431f, 0.6328f, 0.8740f, 0.8438f, 0.3032f,
        ),
        // 16dp
        floatArrayOf(
            0.2539f, 0.3066f, 0.4883f, 0.6240f, 0.6240f, 0.9424f, 0.7031f, 0.2944f, 0.3779f, 0.3779f, 0.4565f, 0.6240f,
            0.2944f, 0.4565f, 0.2944f, 0.2949f, 0.6284f, 0.4604f, 0.5972f, 0.6216f, 0.6387f, 0.6138f, 0.6328f, 0.5615f,
            0.6377f, 0.6328f, 0.2944f, 0.2944f, 0.6240f, 0.6240f, 0.6240f, 0.5078f, 0.9014f, 0.6738f, 0.6499f, 0.7046f,
            0.7139f, 0.5850f, 0.5610f, 0.7314f, 0.7363f, 0.2651f, 0.5396f, 0.6563f, 0.5571f, 0.8652f, 0.7314f, 0.7568f,
            0.6284f, 0.7568f, 0.6475f, 0.6304f, 0.6230f, 0.7256f, 0.6699f, 0.9619f, 0.6763f, 0.6533f, 0.6470f, 0.3779f,
            0.2949f, 0.3779f, 0.6240f, 0.5786f, 0.4805f, 0.5449f, 0.6069f, 0.5493f, 0.6069f, 0.5615f, 0.3579f, 0.6021f,
            0.5835f, 0.2407f, 0.2407f, 0.5430f, 0.2476f, 0.8711f, 0.5786f, 0.5811f, 0.6030f, 0.6025f, 0.3794f, 0.5181f,
            0.3604f, 0.5786f, 0.5361f, 0.7793f, 0.5234f, 0.5415f, 0.5288f, 0.3779f, 0.2529f, 0.3779f, 0.6240f, 0.6240f,
            0.6343f, 0.6240f, 0.8652f, 0.8350f, 0.2944f,
        ),
        // 18dp
        floatArrayOf(
            0.2456f, 0.2998f, 0.4795f, 0.6182f, 0.6182f, 0.9321f, 0.6963f, 0.2871f, 0.3706f, 0.3706f, 0.4487f, 0.6182f,
            0.2852f, 0.4497f, 0.2852f, 0.2891f, 0.6226f, 0.4541f, 0.5903f, 0.6147f, 0.6318f, 0.6074f, 0.6270f, 0.5557f,
            0.6309f, 0.6270f, 0.2852f, 0.2852f, 0.6182f, 0.6182f, 0.6182f, 0.5020f, 0.8945f, 0.6670f, 0.6426f, 0.6987f,
            0.7070f, 0.5781f, 0.5542f, 0.7251f, 0.7295f, 0.2578f, 0.5327f, 0.6484f, 0.5503f, 0.8584f, 0.7241f, 0.7505f,
            0.6211f, 0.7505f, 0.6401f, 0.6235f, 0.6157f, 0.7183f, 0.6631f, 0.9551f, 0.6694f, 0.6465f, 0.6396f, 0.3706f,
            0.2891f, 0.3706f, 0.6182f, 0.5713f, 0.4756f, 0.5376f, 0.5996f, 0.5420f, 0.5996f, 0.5542f, 0.3501f, 0.5942f,
            0.5762f, 0.2339f, 0.2334f, 0.5352f, 0.2402f, 0.8633f, 0.5713f, 0.5732f, 0.5957f, 0.5952f, 0.3711f, 0.5107f,
            0.3525f, 0.5713f, 0.5283f, 0.7715f, 0.5161f, 0.5342f, 0.5205f, 0.3706f, 0.2456f, 0.3706f, 0.6182f, 0.6182f,
            0.6274f, 0.6182f, 0.8584f, 0.8193f, 0.2852f,
        ),
    )


}