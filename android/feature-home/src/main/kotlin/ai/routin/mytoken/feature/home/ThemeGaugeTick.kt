package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/**
 * 主题刻度色：简洁/完整切换器选中块、分段仪表与余额构成图例共用的颜色。
 *
 * 取当前主题 accent 以固定透明度叠在卡片 surface 上，得到深浅外观都可读的
 * 主题色刻度；聚焦环的未点亮刻度已改用中性 track，不再使用该颜色。
 */
@Composable
@ReadOnlyComposable
internal fun themeGaugeTickColor(): Color = themeAccentTint(ThemeGaugeTick.alpha)

/** 主题 accent 的任意透明度叠卡片底色；供需要多档主题色的构成条复用。 */
@Composable
@ReadOnlyComposable
internal fun themeAccentTint(alpha: Float): Color {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    return palette.accent.copy(alpha = alpha).compositeOver(colors.surface)
}

internal object ThemeGaugeTick {
    const val alpha = 0.42f
}
