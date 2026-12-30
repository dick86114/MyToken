package ai.routin.mytoken.widget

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
    Grid4(300, 300, 22);

    val baseOverviewCapacity: Int
        get() = when (this) {
            Micro -> 1
            Strip -> 2
            Card -> 2
            Grid2 -> 4
            Grid4 -> 6
        }
}

/**
 * 尺寸阈值与容量（纯函数，可单测）：
 * - Micro：宽 < 110（约 1×1，设计画布 70×70）
 * - Strip：宽 ≥ 180 且 高 < 130（约 2×1 / 4×1，设计画布 300×80）
 * - Grid 4×4：宽 ≥ 280 且 高 ≥ 200（设计画布 300×300）
 * - Grid 4×2：宽 ≥ 280 且 高 < 200（设计画布 300×148）
 * - Card：其余（约 2×2，设计画布 148×148 与 launcher 默认 110dp 最小尺寸）
 *
 * 设计稿 §3.4 的原始规则（宽 < 180 或高 < 110 即 Micro）会把 2×2（148×148）误判为
 * Micro，因此按「真实 options 复核」口径修正为上述阈值。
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

    /**
     * 总览容量：Micro 1 / Strip 2 / Card 2 / Grid 4×2 4 / Grid 4×4 6；
     * 大字体（>1.3× / >1.5×）时按设计 §5.4 自动减条，超出部分进入 `+N`。
     */
    fun overviewCapacity(tier: WidgetTier, fontScale: Float): Int = when (tier) {
        WidgetTier.Micro -> 1
        WidgetTier.Strip -> if (fontScale >= 1.3f) 1 else 2
        WidgetTier.Card -> if (fontScale >= 1.3f) 1 else 2
        WidgetTier.Grid2 -> if (fontScale >= 1.5f) 2 else 4
        WidgetTier.Grid4 -> if (fontScale >= 1.3f) 4 else 6
    }

    /** 总览条目内最多并排的指标小格数（Direction A：>1.3× 时 3 列降为 2 列）。 */
    fun maxOverviewCells(tier: WidgetTier, fontScale: Float): Int = when (tier) {
        WidgetTier.Micro -> 1
        WidgetTier.Strip -> 2
        WidgetTier.Card -> 2
        WidgetTier.Grid2, WidgetTier.Grid4 -> if (fontScale >= 1.3f) 2 else 3
    }

    /** Direction C：Grid 4×2 次周期在 >1.3× 时由 2 列并为 1 列。 */
    fun grid2SecondaryColumns(fontScale: Float): Int = if (fontScale >= 1.3f) 1 else 2
}
