package ai.routin.mytoken.widget

enum class WidgetTextRole {
    ProviderName,
    CredentialName,
    MetricLabel,
    MetricValue,
    StatusText,
}

object WidgetTextLayoutPolicy {
    fun lineLimit(role: WidgetTextRole): Int = 1

    fun usesEllipsis(role: WidgetTextRole): Boolean = when (role) {
        WidgetTextRole.ProviderName,
        WidgetTextRole.CredentialName,
        WidgetTextRole.MetricLabel,
        -> true
        WidgetTextRole.MetricValue,
        WidgetTextRole.StatusText,
        -> false
    }
}

/** 每档尺寸独立排版所需的几何/字号参数；Glance 组件与配置页预览共用。 */
data class WidgetLayoutSpec(
    val ringSizeDp: Int,
    val maxMetrics: Int,
    val maxOverviewEntries: Int,
    val paddingHorizontalDp: Int,
    val paddingVerticalDp: Int,
    val titleFontSp: Int,
    val primaryValueFontSp: Int,
    val ringValueFontSp: Int,
    val labelFontSp: Int,
    val footnoteFontSp: Int,
    val barHeightDp: Int,
)

object WidgetLayoutPolicy {
    /**
     * 四档响应式尺寸：
     * - Compact：宽 < 180dp 或高 < 110dp（约 1x1 / 1x2 竖条）
     * - Wide：非 Compact 且高 < 150dp（约 2x1 / 3x1 / 4x1 横条）
     * - Expanded：宽 ≥ 280dp 且高 ≥ 180dp（约 4x2 / 4x4）
     * - Standard：其余（约 2x2 / 2x3 / 3x3）
     */
    fun kindFor(widthDp: Int, heightDp: Int): WidgetSizeKind = when {
        widthDp < 180 || heightDp < 110 -> WidgetSizeKind.Compact
        heightDp < 150 -> WidgetSizeKind.Wide
        widthDp >= 280 && heightDp >= 180 -> WidgetSizeKind.Expanded
        else -> WidgetSizeKind.Standard
    }

    fun specFor(size: WidgetSizeKind): WidgetLayoutSpec = when (size) {
        WidgetSizeKind.Compact -> WidgetLayoutSpec(
            ringSizeDp = 40,
            maxMetrics = 1,
            maxOverviewEntries = 1,
            paddingHorizontalDp = 10,
            paddingVerticalDp = 9,
            titleFontSp = 11,
            primaryValueFontSp = 22,
            ringValueFontSp = 11,
            labelFontSp = 8,
            footnoteFontSp = 8,
            barHeightDp = 4,
        )
        WidgetSizeKind.Wide -> WidgetLayoutSpec(
            ringSizeDp = 42,
            maxMetrics = 1,
            maxOverviewEntries = 2,
            paddingHorizontalDp = 14,
            paddingVerticalDp = 10,
            titleFontSp = 12,
            primaryValueFontSp = 16,
            ringValueFontSp = 10,
            labelFontSp = 9,
            footnoteFontSp = 8,
            barHeightDp = 5,
        )
        WidgetSizeKind.Standard -> WidgetLayoutSpec(
            ringSizeDp = 48,
            maxMetrics = 3,
            maxOverviewEntries = 2,
            paddingHorizontalDp = 14,
            paddingVerticalDp = 12,
            titleFontSp = 14,
            primaryValueFontSp = 28,
            ringValueFontSp = 12,
            labelFontSp = 8,
            footnoteFontSp = 9,
            barHeightDp = 5,
        )
        WidgetSizeKind.Expanded -> WidgetLayoutSpec(
            ringSizeDp = 72,
            maxMetrics = 3,
            maxOverviewEntries = 4,
            paddingHorizontalDp = 18,
            paddingVerticalDp = 10,
            titleFontSp = 16,
            primaryValueFontSp = 34,
            ringValueFontSp = 16,
            labelFontSp = 11,
            footnoteFontSp = 10,
            barHeightDp = 6,
        )
    }

    /** 声明给 Glance `SizeMode.Responsive` 的尺寸（dp），覆盖 1x1 / 2x1 / 4x1 / 2x2 / 4x2 / 4x4。 */
    val responsiveSizeDps: List<Pair<Int, Int>> = listOf(
        110 to 110,
        180 to 110,
        250 to 110,
        320 to 110,
        180 to 180,
        250 to 180,
        250 to 250,
        320 to 180,
        320 to 250,
        320 to 320,
    )
}

/** 将配置页尺寸偏好与实际桌面尺寸合并为唯一排版档位：偏好作为上限，实际更小时按实际降级。 */
object WidgetSizeResolver {
    fun resolve(
        sizePreference: WidgetSizePreference,
        widthDp: Int,
        heightDp: Int,
    ): WidgetSizeKind {
        val preferred = sizePreference.toSizeKind()
        if (widthDp <= 0 || heightDp <= 0) {
            return preferred ?: WidgetSizeKind.Standard
        }
        val actual = WidgetLayoutPolicy.kindFor(widthDp, heightDp)
        return clampPreference(preferred, actual)
    }

    fun resolve(
        sizePreference: WidgetSizePreference,
        desktopSize: WidgetSizeKind,
    ): WidgetSizeKind = clampPreference(sizePreference.toSizeKind(), desktopSize)

    /** 偏好大于桌面实际可容纳档位时降级到实际档位；偏好小于实际时尊重用户的小档选择。 */
    private fun clampPreference(
        preferred: WidgetSizeKind?,
        actual: WidgetSizeKind,
    ): WidgetSizeKind {
        if (preferred == null) return actual
        return if (preferred.rank() > actual.rank()) actual else preferred
    }

    private fun WidgetSizeKind.rank(): Int = when (this) {
        WidgetSizeKind.Compact -> 0
        WidgetSizeKind.Wide -> 1
        WidgetSizeKind.Standard -> 2
        WidgetSizeKind.Expanded -> 3
    }
}
