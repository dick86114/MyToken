package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/**
 * 主题刻度色：卡片仪表未点亮刻度与简洁/完整切换器选中块共用的颜色。
 *
 * 取当前主题 accent 以固定透明度叠在卡片 surface 上，得到深浅外观都可读的
 * 主题色刻度；比未点亮的灰色 track 更有主题感，又不与已点亮的 accent 抢视觉。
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
