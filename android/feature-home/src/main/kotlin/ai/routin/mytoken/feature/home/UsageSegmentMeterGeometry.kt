package ai.routin.mytoken.feature.home

/** 一次刻度条填充结果：完整点亮的格数，以及最后一格按比例填充的宽度占比。 */
internal data class UsageSegmentMeterFill(
    val fullSegments: Int,
    val partialFraction: Float,
) {
    val hasPartialSegment: Boolean get() = partialFraction > 0f

    /** 保持轨道色的格数：既未全亮、也不是部分格。 */
    val trackSegments: Int
        get() = SegmentCells - fullSegments - if (hasPartialSegment) 1 else 0
}

/**
 * 12 格刻度进度条的几何与点亮规则，与 macOS `SegmentProgressBar.swift` 的
 * `SegmentMeterGeometry` 及聚焦环的「前 N 段全亮 + 最后一格按比例」规则对齐。
 */
internal object UsageSegmentMeterGeometry {
    /** 非零极小值也要能看到的最小部分格，对应聚焦环 1.5° / 18.1° ≈ 8.3%。 */
    const val minimumPartialFraction = 0.083f

    /**
     * percent 先 clamp 到 0…100，value = percent / 100 × 12；
     * full = floor(value) 格全亮，剩余 frac 作为下一格（0 基下标 full）的部分填充：
     * fraction = clamp(frac, 8.3%, 100%)。
     * percent = 0 时不点亮；full = 12 时整条点亮、无部分格。
     */
    fun fill(percent: Float?): UsageSegmentMeterFill {
        if (percent == null || !percent.isFinite() || percent <= 0f) {
            return UsageSegmentMeterFill(fullSegments = 0, partialFraction = 0f)
        }
        val clamped = percent.coerceAtMost(100f)
        val value = clamped / 100f * SegmentCells
        val fullSegments = value.toInt().coerceIn(0, SegmentCells)
        if (fullSegments >= SegmentCells) {
            return UsageSegmentMeterFill(fullSegments = SegmentCells, partialFraction = 0f)
        }
        val fraction = value - fullSegments
        if (fraction <= 0f) {
            return UsageSegmentMeterFill(fullSegments = fullSegments, partialFraction = 0f)
        }
        return UsageSegmentMeterFill(
            fullSegments = fullSegments,
            partialFraction = fraction.coerceIn(minimumPartialFraction, 1f),
        )
    }
}
