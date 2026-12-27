package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenLayoutMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/** 报告排布：横屏（宽 > 高）左右横排，竖屏（含 1:1）竖排。 */
internal enum class WideReportOrientation { Horizontal, Vertical }

/**
 * 大屏三栏的尺寸单一来源。
 *
 * 详情抽屉与设置页共用同一套宽度规则：窗口宽度的 88%，上限 420dp。
 *
 * 卡片宽度以手机竖屏简洁/完整两档卡片为基准（简洁 176dp / 完整 360dp），
 * 只允许最多 12% 的拉伸来铺满行，避免大屏卡片被拉得过宽。
 */
internal object WideHomeSpec {
    val railWidthMedium = 64.dp
    val railWidthExpanded = 72.dp

    val compactBaseCardWidth = 176.dp
    val fullBaseCardWidth = 360.dp
    val compactCardSpacing = 8.dp
    val fullCardSpacing = 12.dp
    const val maxCardStretch = 1.12f
    const val maxCardColumns = 8

    /** 与 `MyTokenEdgeDrawerHost` 的设置/凭证抽屉保持一致。 */
    val maxDrawerWidth = 420.dp
    const val drawerWidthFraction = 0.88f

    val normalReportHeight = 80.dp
    val alertReportHeight = 110.dp

    /** 收合后的报告条高度；与左轨 logo 行保持一致。 */
    val headerBarHeight = 48.dp

    /**
     * 报告下方的密度/操作条高度；密度开关始终横排右对齐。
     * 与收合报告条同高，上滑收合时密度条正好填满顶部琥珀条，两行上下沿齐平。
     */
    val reportControlsHeight = headerBarHeight

    /** 三段式密度开关（极简/简洁/完整）轨道宽度：2 + 34*3 + 2*2 + 2 = 110dp。 */
    val densitySwitchWidth = 110.dp

    /** 密度开关轨道高度；收合报告胶囊与其同高，默认圆角取高度的一半。 */
    val densitySwitchHeight = 32.dp

    /** 极简单列列表在宽屏/平板上的限宽，保持单行卡可读性。 */
    val minimalListMaxWidth = 720.dp
    val minimalCardSpacing = 6.dp

    /** 收合后的报告胶囊高度：与右侧密度开关完全一致。 */
    val collapsedTicketHeight = densitySwitchHeight

    fun railWidth(layoutMode: MyTokenLayoutMode): Dp =
        if (layoutMode == MyTokenLayoutMode.Expanded) railWidthExpanded else railWidthMedium

    fun drawerWidth(availableWidth: Dp): Dp =
        minOf(availableWidth * drawerWidthFraction, maxDrawerWidth)

    fun reportOrientation(isLandscape: Boolean): WideReportOrientation =
        if (isLandscape) WideReportOrientation.Horizontal else WideReportOrientation.Vertical

    /**
     * 以手机竖屏卡宽为基准，按可用宽度选列数；最多拉伸 12% 来铺满整行。
     * 动态字体放大时基准卡宽同步放大，避免大字号下文字被压缩。
     */
    fun columnCount(
        availableWidth: Dp,
        baseWidth: Dp,
        spacing: Dp,
        fontScale: Float,
    ): Int {
        if (availableWidth <= 0.dp || baseWidth <= 0.dp) return 1
        val scaledBase = baseWidth * fontScale.coerceAtLeast(1f)
        val maxWidth = scaledBase * maxCardStretch
        val columns = ceil(((availableWidth + spacing) / (maxWidth + spacing)).toFloat()).toInt()
        return columns.coerceIn(1, maxCardColumns)
    }

    fun compactColumns(availableWidth: Dp, fontScale: Float): Int = columnCount(
        availableWidth = availableWidth,
        baseWidth = compactBaseCardWidth,
        spacing = compactCardSpacing,
        fontScale = fontScale,
    )

    fun fullColumns(availableWidth: Dp, fontScale: Float): Int = columnCount(
        availableWidth = availableWidth,
        baseWidth = fullBaseCardWidth,
        spacing = fullCardSpacing,
        fontScale = fontScale,
    )
}
