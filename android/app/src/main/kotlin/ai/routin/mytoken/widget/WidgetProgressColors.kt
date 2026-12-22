package ai.routin.mytoken.widget

import ai.routin.mytoken.core.ui.MyTokenWidgetTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.glance.unit.ColorProvider

/**
 * 组件统一的进度配色：正常用主题强调色，警告/严重/不可用用中性语义色，
 * 不随主题家族改变告警含义。
 */
class WidgetProgressColors(val theme: MyTokenWidgetTheme) {
    val trackColorInt: Int = theme.track.toArgb()

    val trackComposeColor: Color = theme.track

    fun colorInt(severity: WidgetMetricSeverity?): Int = composeColor(severity).toArgb()

    /**
     * RemoteViews 只能通过资源 id 或 ARGB 色值设置颜色。
     * 这里必须传 [Color]（色值），传 [Int] 会被当成资源 id 解析并导致组件加载失败。
     */
    fun provider(severity: WidgetMetricSeverity?): ColorProvider = ColorProvider(composeColor(severity))

    fun composeColor(severity: WidgetMetricSeverity?): Color = when (severity) {
        WidgetMetricSeverity.Warning -> theme.warningFill
        WidgetMetricSeverity.Critical -> theme.criticalFill
        WidgetMetricSeverity.Unavailable -> theme.unavailable
        WidgetMetricSeverity.Normal, null -> theme.accent
    }
}
