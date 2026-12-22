package ai.routin.mytoken.core.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * 桌面小组件使用的一套纯数据主题 token。
 *
 * 组件运行在 Glance/RemoteViews 中，不能直接读取 CompositionLocal 或主题资源；
 * 这里把 [MyTokenThemePalette] 与中性基础色板（[MyTokenLightColors]/[MyTokenDarkColors]）
 * 映射成普通 [Color]，供组件与配置页预览共用同一套视觉语言。
 *
 * 设计规则与 App 一致：主题只影响强调色与票头渐变；正常/警告/严重/不可用等
 * 告警语义色保持中性，不随主题家族变化。
 */
@Immutable
data class MyTokenWidgetTheme(
    val family: MyTokenThemeFamily,
    val dark: Boolean,
    val surface: Color,
    val canvas: Color,
    val subtle: Color,
    /** 卡片发丝描边（App 的 hairline）。 */
    val line: Color,
    val ink: Color,
    val muted: Color,
    /** 主题强调色（actionFill），用于正常进度环/条与手绘元素。 */
    val accent: Color,
    /** 中性表面上的强调文字色。 */
    val accentText: Color,
    /** 强调色底上的文字色（accentInk）。 */
    val onAccent: Color,
    /** 进度轨道的中性底色。 */
    val track: Color,
    val positiveFill: Color,
    val warningFill: Color,
    val criticalFill: Color,
    /** 指标不可用时的中性灰。 */
    val unavailable: Color,
    /** 票头渐变（来自主题 headerBg 色标）。 */
    val headerGradientStops: List<MyTokenGradientStop>,
    val headerGradientAngleDegrees: Float,
    val solid: Color,
    val rim: Color,
    val lightInk: Boolean,
    /** 供应商 logo 底盘色：浅色白卡、深色柔和浅灰。 */
    val logoPlate: Color,
    val logoPlateBorder: Color,
)
