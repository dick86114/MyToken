package ai.routin.mytoken.widget

import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.core.ui.MyTokenThemes
import androidx.compose.ui.graphics.toArgb
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** 组件渲染使用的 ARGB token（由 core-ui 主题与中性色板推导，六家族 × 浅/深）。 */
data class WidgetVisualTheme(
    val family: MyTokenThemeFamily,
    val dark: Boolean,
    val surface: Int,
    val line: Int,
    val ink: Int,
    val muted: Int,
    val track: Int,
    /** 正常态点阵/细条笔触色。 */
    val fill: Int,
    /** 正常态轨道/刷新环底：accent 以 30% 叠在 surface 上。 */
    val fillTrack: Int,
    /** 告警/严重（浅色用深色 *Text，深色用 *Fill）。 */
    val warning: Int,
    val critical: Int,
    val accent: Int,
    val accentText: Int,
    val onAccent: Int,
    val unavailable: Int,
    val headerA: Int,
    val headerB: Int,
    val logoPlate: Int,
    val logoPlateBorder: Int,
)

/**
 * 主题解析（与主人拍板一致）：
 * - 外观默认跟随手机系统深浅（`FollowApp` = SYSTEM 语义）；浅/深可覆盖；
 * - 主题家族跟随 App 当前设置（默认 AMBER），渲染时从快照读取。
 */
object WidgetThemeResolver {
    private const val LIGHT_WARNING = 0xFF9A5B00.toInt()
    private const val LIGHT_CRITICAL = 0xFFC0272D.toInt()

    fun isDark(widgetThemeMode: WidgetThemeMode, systemDark: Boolean): Boolean =
        when (widgetThemeMode) {
            WidgetThemeMode.FollowApp -> systemDark
            WidgetThemeMode.Light -> false
            WidgetThemeMode.Dark -> true
        }

    fun familyFromSnapshot(snapshot: WidgetSnapshot): MyTokenThemeFamily =
        MyTokenThemeFamily.fromStorage(snapshot.themeFamily)

    fun resolve(
        themeFamily: MyTokenThemeFamily,
        widgetThemeMode: WidgetThemeMode,
        systemDark: Boolean,
    ): WidgetVisualTheme = resolve(themeFamily, isDark(widgetThemeMode, systemDark))

    fun resolve(themeFamily: MyTokenThemeFamily, dark: Boolean): WidgetVisualTheme {
        val theme = MyTokenThemes.widgetTheme(themeFamily, dark)
        val surface = theme.surface.toArgb()
        val track = theme.track.toArgb()
        val accent = theme.accent.toArgb()
        val accentText = theme.accentText.toArgb()
        val fill = when {
            contrast(accent, track) >= 4.0 -> accent
            themeFamily == MyTokenThemeFamily.AMBER && !dark -> LIGHT_WARNING
            else -> accentText
        }
        val fillTrack = blend(accent, surface, 0.30f)
        val stops = theme.headerGradientStops
        val headerA = stops.firstOrNull()?.color?.toArgb() ?: theme.accent.toArgb()
        val headerB = stops.lastOrNull()?.color?.toArgb() ?: theme.accent.toArgb()
        return WidgetVisualTheme(
            family = themeFamily,
            dark = dark,
            surface = surface,
            line = theme.line.toArgb(),
            ink = theme.ink.toArgb(),
            muted = theme.muted.toArgb(),
            track = track,
            fill = fill,
            fillTrack = fillTrack,
            warning = if (dark) theme.warningFill.toArgb() else LIGHT_WARNING,
            critical = if (dark) theme.criticalFill.toArgb() else LIGHT_CRITICAL,
            accent = accent,
            accentText = accentText,
            onAccent = theme.onAccent.toArgb(),
            unavailable = theme.unavailable.toArgb(),
            headerA = headerA,
            headerB = headerB,
            logoPlate = theme.logoPlate.toArgb(),
            logoPlateBorder = theme.logoPlateBorder.toArgb(),
        )
    }

    internal fun blend(foreground: Int, background: Int, alpha: Float): Int {
        val fgA = (foreground ushr 24) and 0xFF
        val fgR = (foreground ushr 16) and 0xFF
        val fgG = (foreground ushr 8) and 0xFF
        val fgB = foreground and 0xFF
        val bgR = (background ushr 16) and 0xFF
        val bgG = (background ushr 8) and 0xFF
        val bgB = background and 0xFF
        val r = (fgR * alpha + bgR * (1 - alpha)).roundToInt().coerceIn(0, 255)
        val g = (fgG * alpha + bgG * (1 - alpha)).roundToInt().coerceIn(0, 255)
        val b = (fgB * alpha + bgB * (1 - alpha)).roundToInt().coerceIn(0, 255)
        return (fgA shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** WCAG 相对亮度对比度（与设计稿 tokens.js 同公式）。 */
    fun contrast(first: Int, second: Int): Double {
        val l1 = luminance(first)
        val l2 = luminance(second)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun luminance(color: Int): Double {
        val r = channel((color ushr 16) and 0xFF)
        val g = channel((color ushr 8) and 0xFF)
        val b = channel(color and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun channel(value: Int): Double {
        val normalized = value / 255.0
        return if (normalized <= 0.03928) {
            normalized / 12.92
        } else {
            ((normalized + 0.055) / 1.055).pow(2.4)
        }
    }
}
