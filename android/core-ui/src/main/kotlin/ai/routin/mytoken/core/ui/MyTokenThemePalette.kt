package ai.routin.mytoken.core.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import java.util.concurrent.ConcurrentHashMap

/**
 * 六套主题配色家族。
 *
 * 主题只改变“票头 / 渐变 / 收合条 / 强调色”这一层；卡片底色与绿/红/琥珀语义色
 * 仍由 [MyTokenColors] 的中性 token 承担，切换主题不会改变告警含义。
 * 默认 [AMBER] 与此前观感保持一致。
 */
enum class MyTokenThemeFamily(
    val displayName: String,
    val tag: String,
    val description: String,
) {
    AMBER(
        displayName = "经典琥珀",
        tag = "现行保留",
        description = "保留高辨识度暖金票头，深色降至柔和矿金以减少夜间刺眼感。",
    ),
    OBSIDIAN(
        displayName = "曜石钛灰",
        tag = "推荐 · 极简默认候选",
        description = "精密硬件面板质感，彻底去掉彩色倾向，专注数据本身的高级克制灰。",
    ),
    FJORD(
        displayName = "峡湾雾蓝",
        tag = "推荐 · 开发者冷调",
        description = "浅色如冰川雾纸清透，深色切至低眩光矿石深蓝，全天候久看不疲劳。",
    ),
    CELADON(
        displayName = "松烟青瓷",
        tag = "护眼自然",
        description = "宋瓷淡青与松林暗翠，温和护眼且天然区分于告警红与正常绿灯。",
    ),
    SAND(
        displayName = "燕麦暖砂",
        tag = "温润替代黄",
        description = "以亚麻羊皮纸与焦糖深褐取代高饱和亮黄，既暖润又告别刺眼感。",
    ),
    IRIS(
        displayName = "暮雾丁香",
        tag = "克制紫灰",
        description = "灰调熏衣草与深暮靛紫，高级精致不浮夸，和纯白/深墨卡片自然相融。",
    );

    companion object {
        val default: MyTokenThemeFamily = AMBER

        /** 读取持久化值；旧版本没有该键或值损坏时回落到默认琥珀。 */
        fun fromStorage(value: String?): MyTokenThemeFamily =
            entries.firstOrNull { it.name == value } ?: default
    }
}

/**
 * 一套主题在某个外观（浅色/深色）下的完整 token。
 *
 * `headerBrush` / `washBrush` 直接来自设计稿的 CSS 渐变，已解析成 Compose Brush，
 * 业务代码不再自己拼渐变或 alpha。
 */
@Immutable
data class MyTokenThemePalette(
    val family: MyTokenThemeFamily,
    val dark: Boolean,
    val headerBrush: Brush,
    /** 票头渐变的纯数据色标，供无法直接使用 Compose Brush 的地方（如桌面组件位图）使用。 */
    val headerGradient: MyTokenGradient,
    val solid: Color,
    val ink: Color,
    val sub: Color,
    val gauge: Color,
    val gaugeTrack: Color,
    val accent: Color,
    val accentInk: Color,
    /** 中性表面上的强调文字色：由 accent / sub / ink 按对比度推导。 */
    val accentText: Color,
    val decStroke: Color,
    val decFill: Color,
    val glowA: Color,
    val glowB: Color,
    val rim: Color,
    val perf: Color,
    val pillBg: Color,
    val washBrush: Brush,
    val washGradient: MyTokenGradient,
    val collapsedPillBg: Color,
    /** 票头为深底时 logo/图标需要反白。 */
    val lightInk: Boolean,
)

@Immutable
data class MyTokenGradientStop(val offset: Float, val color: Color)

/**
 * 设计稿 CSS 渐变的 Compose 形态；额外支持按页面比例切出一段，
 * 供手机首页的收合遮罩复用同一条 washBg，而不是重新拼色。
 */
@Immutable
data class MyTokenGradient(
    val angleDegrees: Float,
    val stops: List<MyTokenGradientStop>,
) {
    fun toBrush(): Brush {
        val colorStops = stops.map { it.offset to it.color }.toTypedArray()
        return when (angleDegrees) {
            // 设计稿只使用 135deg（左上→右下）和 180deg（自上而下）。
            180f -> Brush.verticalGradient(*colorStops)
            else -> Brush.linearGradient(*colorStops)
        }
    }

    /** 按页面比例 [startFraction]..[endFraction] 截取竖向渐变。 */
    fun verticalSlice(startFraction: Float, endFraction: Float): Brush {
        val start = startFraction.coerceIn(0f, 1f)
        val end = endFraction.coerceIn(start, 1f)
        if (end - start < 0.0001f) {
            val color = colorAt(start)
            return Brush.verticalGradient(0f to color, 1f to color)
        }
        val colorStops = buildList {
            add(0f to colorAt(start))
            stops.forEach { stop ->
                if (stop.offset > start && stop.offset < end) {
                    add((stop.offset - start) / (end - start) to stop.color)
                }
            }
            add(1f to colorAt(end))
        }.toTypedArray()
        return Brush.verticalGradient(*colorStops)
    }

    fun colorAt(fraction: Float): Color {
        if (stops.isEmpty()) return Color.Transparent
        val value = fraction.coerceIn(0f, 1f)
        if (value <= stops.first().offset) return stops.first().color
        if (value >= stops.last().offset) return stops.last().color
        val right = stops.first { it.offset >= value }
        val left = stops.last { it.offset <= value }
        if (right.offset <= left.offset) return right.color
        val progress = (value - left.offset) / (right.offset - left.offset)
        return androidx.compose.ui.graphics.lerp(left.color, right.color, progress)
    }
}

/** 主题 token 的唯一入口；按家族 + 明暗缓存解析结果。 */
object MyTokenThemes {

    val families: List<MyTokenThemeFamily> = MyTokenThemeFamily.entries

    fun palette(
        family: MyTokenThemeFamily,
        darkTheme: Boolean,
    ): MyTokenThemePalette = cache.computeIfAbsent(family.ordinal * 2 + if (darkTheme) 1 else 0) {
        buildPalette(family, darkTheme)
    }

    /**
     * 桌面小组件（Glance RemoteViews）可用的纯数据主题：只返回 ARGB/Compose Color，
     * 不依赖 Compose Brush 或资源 id。告警语义色保持中性，主题只影响强调色与票头。
     */
    fun widgetTheme(
        family: MyTokenThemeFamily,
        darkTheme: Boolean,
    ): MyTokenWidgetTheme = widgetThemeCache.computeIfAbsent(
        family.ordinal * 2 + if (darkTheme) 1 else 0
    ) {
        buildWidgetTheme(family, darkTheme)
    }

    private val cache = ConcurrentHashMap<Int, MyTokenThemePalette>()
    private val widgetThemeCache = ConcurrentHashMap<Int, MyTokenWidgetTheme>()
}

internal fun buildWidgetTheme(
    family: MyTokenThemeFamily,
    darkTheme: Boolean,
): MyTokenWidgetTheme {
    val palette = MyTokenThemes.palette(family, darkTheme)
    val base = if (darkTheme) MyTokenDarkColors else MyTokenLightColors
    return MyTokenWidgetTheme(
        family = family,
        dark = darkTheme,
        surface = base.surface,
        canvas = base.canvas,
        subtle = base.subtle,
        line = base.hairline,
        ink = base.ink,
        muted = base.muted,
        accent = palette.accent,
        accentText = palette.accentText,
        onAccent = palette.accentInk,
        track = base.track,
        positiveFill = base.positiveFill,
        warningFill = base.warningFill,
        criticalFill = base.criticalFill,
        unavailable = base.cat2,
        headerGradientStops = palette.headerGradient.stops,
        headerGradientAngleDegrees = palette.headerGradient.angleDegrees,
        solid = palette.solid,
        rim = palette.rim,
        lightInk = palette.lightInk,
        logoPlate = if (darkTheme) base.railLogoPlateTop else base.surface,
        logoPlateBorder = if (darkTheme) base.railLogoPlateBorder else base.hairline,
    )
}

/** 将主题 token 叠加到中性基础色板：只替换强调/票面角色，卡片与语义色保持中性。 */
internal fun myTokenColorsFor(
    base: MyTokenColors,
    palette: MyTokenThemePalette,
): MyTokenColors = base.copy(
    actionFill = palette.accent,
    actionText = palette.accentText,
    reportTicket = palette.solid,
    reportTicketInk = palette.ink,
    reportTicketMuted = palette.sub,
    reportDialTrack = palette.gaugeTrack,
)

private val HexColorPattern = Regex("""^#([0-9a-fA-F]{6})$""")
private val RgbaColorPattern = Regex(
    """^rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*(?:,\s*(\d+(?:\.\d+)?)\s*)?\)$""",
)
private val GradientAnglePattern = Regex("""^linear-gradient\(\s*(\d+(?:\.\d+)?)deg\s*,""")
private val GradientStopPattern = Regex(
    """(#[0-9a-fA-F]{6}|rgba?\([^)]*\))\s+(\d+(?:\.\d+)?)%""",
)

/** 解析 `#RRGGBB` 与 `rgba(r,g,b,a)`；未知格式直接失败，避免静默换成黑色。 */
internal fun parseThemeColor(raw: String): Color {
    val value = raw.trim()
    HexColorPattern.matchEntire(value)?.let { match ->
        val rgb = match.groupValues[1].toLong(16)
        return Color(0xFF000000L or rgb)
    }
    RgbaColorPattern.matchEntire(value)?.let { match ->
        val red = match.groupValues[1].toInt()
        val green = match.groupValues[2].toInt()
        val blue = match.groupValues[3].toInt()
        val alpha = match.groupValues[4].takeIf { it.isNotEmpty() }?.toFloat() ?: 1f
        require(red in 0..255 && green in 0..255 && blue in 0..255) {
            "Theme color channel out of range: $raw"
        }
        require(alpha in 0f..1f) { "Theme color alpha out of range: $raw" }
        return Color(red / 255f, green / 255f, blue / 255f, alpha)
    }
    error("Unsupported theme color: $raw")
}

/** 解析设计稿的 `linear-gradient(...)`，保留角度与百分比色标。 */
internal fun parseThemeGradient(raw: String): MyTokenGradient {
    val value = raw.trim()
    val angleMatch = GradientAnglePattern.find(value)
        ?: error("Unsupported theme gradient: $raw")
    val angle = angleMatch.groupValues[1].toFloat()
    val body = value.substring(angleMatch.range.last + 1).substringBeforeLast(')')
    val stops = GradientStopPattern.findAll(body).map { match ->
        MyTokenGradientStop(
            offset = (match.groupValues[2].toFloat() / 100f).coerceIn(0f, 1f),
            color = parseThemeColor(match.groupValues[1]),
        )
    }.toList()
    require(stops.size >= 2) { "Theme gradient needs at least two stops: $raw" }
    return MyTokenGradient(angleDegrees = angle, stops = stops)
}

/** 在中性表面上挑选可读的强调文字色。 */
internal fun accentTextColor(
    accent: Color,
    sub: Color,
    ink: Color,
    surface: Color,
): Color {
    fun contrast(a: Color, b: Color): Float {
        val lighter = maxOf(a.luminance(), b.luminance())
        val darker = minOf(a.luminance(), b.luminance())
        return (lighter + 0.05f) / (darker + 0.05f)
    }
    return when {
        contrast(accent, surface) >= 4.5f -> accent
        contrast(sub, surface) >= 4.5f -> sub
        else -> ink
    }
}

private data class ThemeTokenSet(
    val headerBg: String,
    val solid: String,
    val ink: String,
    val sub: String,
    val gauge: String,
    val gaugeTrack: String,
    val accent: String,
    val accentInk: String,
    val decStroke: String,
    val decFill: String,
    val glowA: String,
    val glowB: String,
    val rim: String,
    val perf: String,
    val pillBg: String,
    val washBg: String,
    val collapsedPillBg: String,
    val lightInk: Boolean,
)

private data class ThemeSpec(
    val light: ThemeTokenSet,
    val dark: ThemeTokenSet,
)

private fun tokenSet(
    headerBg: String,
    solid: String,
    ink: String,
    sub: String,
    gauge: String,
    gaugeTrack: String,
    accent: String,
    accentInk: String,
    decStroke: String,
    decFill: String,
    glowA: String,
    glowB: String,
    rim: String,
    perf: String,
    pillBg: String,
    washBg: String,
    collapsedPillBg: String,
    lightInk: Boolean,
) = ThemeTokenSet(
    headerBg = headerBg,
    solid = solid,
    ink = ink,
    sub = sub,
    gauge = gauge,
    gaugeTrack = gaugeTrack,
    accent = accent,
    accentInk = accentInk,
    decStroke = decStroke,
    decFill = decFill,
    glowA = glowA,
    glowB = glowB,
    rim = rim,
    perf = perf,
    pillBg = pillBg,
    washBg = washBg,
    collapsedPillBg = collapsedPillBg,
    lightInk = lightInk,
)

/**
 * 设计稿 `mytoken-themes.json` 的 Kotlin 镜像。
 *
 * 保持字符串形态是为了让单测直接校验解析结果，也让与设计稿的差异一目了然。
 */
private val themeSpecs: Map<MyTokenThemeFamily, ThemeSpec> = mapOf(
    MyTokenThemeFamily.AMBER to ThemeSpec(
        light = tokenSet(
            headerBg = "linear-gradient(135deg, #F6D78F 0%, #ECC062 100%)",
            solid = "#F3CB73",
            ink = "#17181A",
            sub = "#5A4922",
            gauge = "#17181A",
            gaugeTrack = "rgba(23,24,26,0.18)",
            accent = "#F3CB73",
            accentInk = "#17181A",
            decStroke = "rgba(23,24,26,0.16)",
            decFill = "rgba(255,255,255,0.34)",
            glowA = "rgba(255,248,220,0.68)",
            glowB = "rgba(214,154,38,0.30)",
            rim = "rgba(255,255,255,0.52)",
            perf = "rgba(23,24,26,0.18)",
            pillBg = "rgba(23,24,26,0.08)",
            washBg = "linear-gradient(180deg, #F3CB73 0%, #F3CB73 12%, #F4D899 36%, #F3E6C9 70%, #F4F5F8 100%)",
            collapsedPillBg = "rgba(232,184,78,0.42)",
            lightInk = false,
        ),
        dark = tokenSet(
            headerBg = "linear-gradient(135deg, #E8C26E 0%, #D7AC50 100%)",
            solid = "#E2B960",
            ink = "#17181A",
            sub = "#503F1B",
            gauge = "#17181A",
            gaugeTrack = "rgba(23,24,26,0.20)",
            accent = "#E2B960",
            accentInk = "#17181A",
            decStroke = "rgba(23,24,26,0.16)",
            decFill = "rgba(255,255,255,0.24)",
            glowA = "rgba(255,245,214,0.45)",
            glowB = "rgba(176,125,24,0.30)",
            rim = "rgba(255,255,255,0.36)",
            perf = "rgba(23,24,26,0.20)",
            pillBg = "rgba(23,24,26,0.09)",
            washBg = "linear-gradient(180deg, #E2B960 0%, #E2B960 11%, #6E5D38 34%, #2B271F 68%, #121418 100%)",
            collapsedPillBg = "rgba(240,204,118,0.36)",
            lightInk = false,
        ),
    ),
    MyTokenThemeFamily.OBSIDIAN to ThemeSpec(
        light = tokenSet(
            headerBg = "linear-gradient(135deg, #272C36 0%, #191D24 100%)",
            solid = "#1F232B",
            ink = "#F3F5F8",
            sub = "#A0A8B6",
            gauge = "#ECEFF4",
            gaugeTrack = "rgba(255,255,255,0.16)",
            accent = "#1F232B",
            accentInk = "#FFFFFF",
            decStroke = "rgba(255,255,255,0.14)",
            decFill = "rgba(255,255,255,0.08)",
            glowA = "rgba(190,204,226,0.20)",
            glowB = "rgba(102,116,142,0.20)",
            rim = "rgba(255,255,255,0.18)",
            perf = "rgba(255,255,255,0.16)",
            pillBg = "rgba(255,255,255,0.11)",
            washBg = "linear-gradient(180deg, #1F232B 0%, #1F232B 12%, #6D7482 34%, #CFD4DD 68%, #F4F5F8 100%)",
            collapsedPillBg = "rgba(255,255,255,0.11)",
            lightInk = true,
        ),
        dark = tokenSet(
            headerBg = "linear-gradient(135deg, #323845 0%, #242933 100%)",
            solid = "#2B303B",
            ink = "#F0F2F6",
            sub = "#9CA4B2",
            gauge = "#E2E6EE",
            gaugeTrack = "rgba(255,255,255,0.14)",
            accent = "#E2E6EE",
            accentInk = "#17181A",
            decStroke = "rgba(255,255,255,0.14)",
            decFill = "rgba(255,255,255,0.07)",
            glowA = "rgba(210,220,238,0.16)",
            glowB = "rgba(120,134,160,0.15)",
            rim = "rgba(255,255,255,0.18)",
            perf = "rgba(255,255,255,0.14)",
            pillBg = "rgba(255,255,255,0.10)",
            washBg = "linear-gradient(180deg, #2D3340 0%, #2D3340 12%, #222630 40%, #171A20 74%, #121418 100%)",
            collapsedPillBg = "rgba(255,255,255,0.08)",
            lightInk = true,
        ),
    ),
    MyTokenThemeFamily.FJORD to ThemeSpec(
        light = tokenSet(
            headerBg = "linear-gradient(135deg, #E5EEF9 0%, #CFDFF1 100%)",
            solid = "#DCE7F5",
            ink = "#13263E",
            sub = "#405D80",
            gauge = "#245691",
            gaugeTrack = "rgba(20,52,92,0.14)",
            accent = "#265894",
            accentInk = "#FFFFFF",
            decStroke = "rgba(25,65,115,0.14)",
            decFill = "rgba(255,255,255,0.48)",
            glowA = "rgba(255,255,255,0.75)",
            glowB = "rgba(90,148,218,0.22)",
            rim = "rgba(255,255,255,0.75)",
            perf = "rgba(25,65,115,0.16)",
            pillBg = "rgba(20,52,92,0.08)",
            washBg = "linear-gradient(180deg, #D8E5F5 0%, #D8E5F5 13%, #E3ECF8 42%, #ECF1F8 74%, #F4F5F8 100%)",
            collapsedPillBg = "rgba(38,88,148,0.10)",
            lightInk = false,
        ),
        dark = tokenSet(
            headerBg = "linear-gradient(135deg, #233B57 0%, #18293D 100%)",
            solid = "#1D324A",
            ink = "#E5EFFA",
            sub = "#8FAFD2",
            gauge = "#7BB3F0",
            gaugeTrack = "rgba(155,200,250,0.16)",
            accent = "#3B6FA8",
            accentInk = "#F4F9FF",
            decStroke = "rgba(155,200,250,0.16)",
            decFill = "rgba(155,200,250,0.08)",
            glowA = "rgba(116,174,242,0.22)",
            glowB = "rgba(52,110,178,0.22)",
            rim = "rgba(180,215,255,0.18)",
            perf = "rgba(155,200,250,0.16)",
            pillBg = "rgba(155,200,250,0.12)",
            washBg = "linear-gradient(180deg, #1E344E 0%, #1E344E 12%, #19293D 38%, #141C27 72%, #121418 100%)",
            collapsedPillBg = "rgba(123,179,240,0.12)",
            lightInk = true,
        ),
    ),
    MyTokenThemeFamily.CELADON to ThemeSpec(
        light = tokenSet(
            headerBg = "linear-gradient(135deg, #E6F1EB 0%, #CFE2D9 100%)",
            solid = "#DCEAE3",
            ink = "#142E25",
            sub = "#3E6254",
            gauge = "#266D55",
            gaugeTrack = "rgba(20,66,50,0.14)",
            accent = "#266D55",
            accentInk = "#FFFFFF",
            decStroke = "rgba(24,78,58,0.14)",
            decFill = "rgba(255,255,255,0.48)",
            glowA = "rgba(255,255,255,0.74)",
            glowB = "rgba(82,168,136,0.20)",
            rim = "rgba(255,255,255,0.74)",
            perf = "rgba(24,78,58,0.16)",
            pillBg = "rgba(20,66,50,0.08)",
            washBg = "linear-gradient(180deg, #D8E9E1 0%, #D8E9E1 13%, #E3F0EA 42%, #ECF3F0 74%, #F4F5F8 100%)",
            collapsedPillBg = "rgba(38,109,85,0.10)",
            lightInk = false,
        ),
        dark = tokenSet(
            headerBg = "linear-gradient(135deg, #223C33 0%, #172A23 100%)",
            solid = "#1C322A",
            ink = "#E3F2EB",
            sub = "#8BB6A4",
            gauge = "#6DC4A2",
            gaugeTrack = "rgba(135,215,182,0.16)",
            accent = "#357F65",
            accentInk = "#F2FBF7",
            decStroke = "rgba(135,215,182,0.16)",
            decFill = "rgba(135,215,182,0.08)",
            glowA = "rgba(106,196,160,0.20)",
            glowB = "rgba(45,126,96,0.22)",
            rim = "rgba(165,232,204,0.18)",
            perf = "rgba(135,215,182,0.16)",
            pillBg = "rgba(135,215,182,0.12)",
            washBg = "linear-gradient(180deg, #1D352C 0%, #1D352C 12%, #182923 38%, #141C1A 72%, #121418 100%)",
            collapsedPillBg = "rgba(109,196,162,0.12)",
            lightInk = true,
        ),
    ),
    MyTokenThemeFamily.SAND to ThemeSpec(
        light = tokenSet(
            headerBg = "linear-gradient(135deg, #F2ECE1 0%, #E1D8C7 100%)",
            solid = "#EAE3D6",
            ink = "#29221A",
            sub = "#665847",
            gauge = "#866039",
            gaugeTrack = "rgba(74,54,32,0.14)",
            accent = "#7C5935",
            accentInk = "#FFFFFF",
            decStroke = "rgba(92,66,38,0.14)",
            decFill = "rgba(255,255,255,0.48)",
            glowA = "rgba(255,252,245,0.74)",
            glowB = "rgba(186,144,96,0.20)",
            rim = "rgba(255,255,255,0.70)",
            perf = "rgba(92,66,38,0.16)",
            pillBg = "rgba(74,54,32,0.08)",
            washBg = "linear-gradient(180deg, #E8E0D2 0%, #E8E0D2 13%, #EFEAE0 42%, #F2F0EC 74%, #F4F5F8 100%)",
            collapsedPillBg = "rgba(124,89,53,0.10)",
            lightInk = false,
        ),
        dark = tokenSet(
            headerBg = "linear-gradient(135deg, #39322A 0%, #29231D 100%)",
            solid = "#312B24",
            ink = "#F2ECE2",
            sub = "#B6A693",
            gauge = "#D7B082",
            gaugeTrack = "rgba(225,192,150,0.16)",
            accent = "#9A744B",
            accentInk = "#FFFBF5",
            decStroke = "rgba(225,192,150,0.16)",
            decFill = "rgba(225,192,150,0.08)",
            glowA = "rgba(224,186,138,0.18)",
            glowB = "rgba(148,108,64,0.22)",
            rim = "rgba(242,216,184,0.16)",
            perf = "rgba(225,192,150,0.16)",
            pillBg = "rgba(225,192,150,0.12)",
            washBg = "linear-gradient(180deg, #332C24 0%, #332C24 12%, #26221D 38%, #191817 72%, #121418 100%)",
            collapsedPillBg = "rgba(215,176,130,0.12)",
            lightInk = true,
        ),
    ),
    MyTokenThemeFamily.IRIS to ThemeSpec(
        light = tokenSet(
            headerBg = "linear-gradient(135deg, #EEEAF9 0%, #DBD6ED 100%)",
            solid = "#E5E2F3",
            ink = "#201B3B",
            sub = "#554D7D",
            gauge = "#54479C",
            gaugeTrack = "rgba(48,38,104,0.14)",
            accent = "#54479C",
            accentInk = "#FFFFFF",
            decStroke = "rgba(65,52,132,0.14)",
            decFill = "rgba(255,255,255,0.48)",
            glowA = "rgba(255,255,255,0.74)",
            glowB = "rgba(136,120,214,0.22)",
            rim = "rgba(255,255,255,0.74)",
            perf = "rgba(65,52,132,0.16)",
            pillBg = "rgba(48,38,104,0.08)",
            washBg = "linear-gradient(180deg, #E3DFF3 0%, #E3DFF3 13%, #ECEAF7 42%, #F1F0F8 74%, #F4F5F8 100%)",
            collapsedPillBg = "rgba(84,71,156,0.10)",
            lightInk = false,
        ),
        dark = tokenSet(
            headerBg = "linear-gradient(135deg, #302C48 0%, #221F34 100%)",
            solid = "#28253C",
            ink = "#EDEBF9",
            sub = "#A8A1CF",
            gauge = "#A598EE",
            gaugeTrack = "rgba(182,172,245,0.16)",
            accent = "#6B5EC0",
            accentInk = "#F8F7FF",
            decStroke = "rgba(182,172,245,0.16)",
            decFill = "rgba(182,172,245,0.08)",
            glowA = "rgba(164,152,240,0.20)",
            glowB = "rgba(98,84,186,0.22)",
            rim = "rgba(204,196,255,0.16)",
            perf = "rgba(182,172,245,0.16)",
            pillBg = "rgba(182,172,245,0.12)",
            washBg = "linear-gradient(180deg, #2A2640 0%, #2A2640 12%, #211E32 38%, #171620 72%, #121418 100%)",
            collapsedPillBg = "rgba(165,152,238,0.12)",
            lightInk = true,
        ),
    ),
)

private fun buildPalette(
    family: MyTokenThemeFamily,
    darkTheme: Boolean,
): MyTokenThemePalette {
    val tokens = themeSpecs.getValue(family).let { if (darkTheme) it.dark else it.light }
    val accent = parseThemeColor(tokens.accent)
    val sub = parseThemeColor(tokens.sub)
    val ink = parseThemeColor(tokens.ink)
    val surface = if (darkTheme) MyTokenDarkColors.surface else MyTokenLightColors.surface
    val headerGradient = parseThemeGradient(tokens.headerBg)
    val washGradient = parseThemeGradient(tokens.washBg)
    return MyTokenThemePalette(
        family = family,
        dark = darkTheme,
        headerBrush = headerGradient.toBrush(),
        headerGradient = headerGradient,
        solid = parseThemeColor(tokens.solid),
        ink = ink,
        sub = sub,
        gauge = parseThemeColor(tokens.gauge),
        gaugeTrack = parseThemeColor(tokens.gaugeTrack),
        accent = accent,
        accentInk = parseThemeColor(tokens.accentInk),
        accentText = accentTextColor(accent = accent, sub = sub, ink = ink, surface = surface),
        decStroke = parseThemeColor(tokens.decStroke),
        decFill = parseThemeColor(tokens.decFill),
        glowA = parseThemeColor(tokens.glowA),
        glowB = parseThemeColor(tokens.glowB),
        rim = parseThemeColor(tokens.rim),
        perf = parseThemeColor(tokens.perf),
        pillBg = parseThemeColor(tokens.pillBg),
        washBrush = washGradient.toBrush(),
        washGradient = washGradient,
        collapsedPillBg = parseThemeColor(tokens.collapsedPillBg),
        lightInk = tokens.lightInk,
    )
}
