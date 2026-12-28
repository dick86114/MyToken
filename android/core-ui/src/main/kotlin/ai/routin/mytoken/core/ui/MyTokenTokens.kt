package ai.routin.mytoken.core.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * “安静的仪表”颜色单一来源（设计文档 §6.1）。
 *
 * 角色划分：`canvas/surface/subtle/line` 承载结构，`ink/muted` 承载文字，
 * `action*` 只做交互，`positive/warning/critical` 只做数据与异常，
 * `cat1/2/3` 是墨色深浅，用于构成条分类。
 */
@Immutable
data class MyTokenColors(
    val canvas: Color,
    val surface: Color,
    /** 对话框、底部弹层、菜单等浮层底色，以及卡片上的选项块；比卡片再亮一档。 */
    val overlay: Color,
    val subtle: Color,
    val line: Color,
    val ink: Color,
    val muted: Color,
    val actionFill: Color,
    val actionText: Color,
    val onAction: Color,
    val positiveFill: Color,
    val positiveText: Color,
    val warningFill: Color,
    val warningText: Color,
    val criticalFill: Color,
    val criticalText: Color,
    /** 中性信息提示（非错误/警告）的标记与标题色。 */
    val infoFill: Color,
    val infoText: Color,
    val cat1: Color,
    val cat2: Color,
    val cat3: Color,
    val track: Color,
    /** 首页浮起白卡的发丝描边（设计稿 §6：0.5dp #E7E9EE）。 */
    val hairline: Color,
    /** 左轨供应商 logo 底盘（上缘）：浅色外观沿用白卡，深色外观使用柔和浅灰。 */
    val railLogoPlateTop: Color,
    /** 左轨 logo 底盘（下缘）：与 [railLogoPlateTop] 构成极轻的竖向渐变，像材质而非白贴纸。 */
    val railLogoPlateBottom: Color,
    /** 左轨 logo 底盘的描边；浅色沿用发丝线，深色浅底盘使用更柔和的浅灰。 */
    val railLogoPlateBorder: Color,
    /** 范围滑块未选中轨道（设计稿 §7：#E2E4E9）。 */
    val controlTrack: Color,
    /** 范围滑块手柄描边（设计稿 §7：#D4D7DE）。 */
    val controlBorder: Color,
    /** 范围滑块手柄填充：设计稿固定为白色，深色外观也保留白手柄。 */
    val controlHandle: Color,
    /** 浮起表面与滑块手柄的阴影色，alpha 表示“很轻”的一层。 */
    val cardShadow: Color,
    /** 侧栏 / 详情浮层后面的遮罩底色；透明度由调用方按主题决定。 */
    val scrim: Color,
    val statusDotNormal: Color,
    // 首页琥珀报告：正文区使用凭证卡片的 surface（浅色卡片白 / 深色卡片色），票据主区固定为琥珀纸色。
    val reportSurface: Color,
    val reportInk: Color,
    val reportMuted: Color,
    val reportLine: Color,
    val reportAccent: Color,
    val reportCritical: Color,
    // 详情重置卡与设置铭牌沿用的票根：仍与主题反相，浅色黑、深色白。
    val ticketStubSurface: Color,
    val ticketStubInk: Color,
    val ticketStubMuted: Color,
    val reportTicket: Color,
    val reportTicketInk: Color,
    val reportTicketMuted: Color,
    val reportNavCritical: Color,
    val reportDialTrack: Color,
    /** 赞赏入口/弹窗的咖啡图标颜色：浅色深棕 #5D4037，深色暖棕 #B08968（来自 macOS 更新完成弹窗口径）。 */
    val donationIcon: Color,
    /** 微信赞赏二维码白卡底色：两套外观都保持纯白，保证可扫。 */
    val donationQrCard: Color,
    /** 微信赞赏二维码白卡描边：浅色沿用发丝线，深色使用极淡白线。 */
    val donationQrCardBorder: Color,
)

internal val MyTokenLightColors = MyTokenColors(
    canvas = Color(0xFFEEF0F2),
    surface = Color(0xFFFFFFFF),
    overlay = Color(0xFFFFFFFF),
    subtle = Color(0xFFF6F7F9),
    line = Color(0xFFE5E7EB),
    ink = Color(0xFF17181A),
    muted = Color(0xFF6B7076),
    // 交互强调与报告票面共用同一块黄纸；深色墨字保证浅色表面上的对比度。
    actionFill = Color(0xFFF3CB73),
    actionText = Color(0xFF625126),
    onAction = Color(0xFFFFFFFF),
    positiveFill = Color(0xFF30C48D),
    positiveText = Color(0xFF14805A),
    warningFill = Color(0xFFF5A524),
    warningText = Color(0xFF9A5B00),
    criticalFill = Color(0xFFE5484D),
    criticalText = Color(0xFFC0272D),
    infoFill = Color(0xFF3B82F6),
    infoText = Color(0xFF1D4ED8),
    cat1 = Color(0xFF2B2D31),
    cat2 = Color(0xFF8A8F96),
    cat3 = Color(0xFFC9CDD3),
    track = Color(0xFFE9EBEE),
    hairline = Color(0xFFE7E9EE),
    railLogoPlateTop = Color(0xFFFFFFFF),
    railLogoPlateBottom = Color(0xFFFFFFFF),
    railLogoPlateBorder = Color(0xFFE7E9EE),
    controlTrack = Color(0xFFE2E4E9),
    controlBorder = Color(0xFFD4D7DE),
    controlHandle = Color(0xFFFFFFFF),
    cardShadow = Color(0x0B000000),
    scrim = Color(0xFF17222C),
    statusDotNormal = Color(0xFFA3A9B0),
    // 首页报告正文使用凭证卡片的 surface：浅色卡片白、深色卡片色；琥珀票头在两套外观中共用。
    reportSurface = Color(0xFFFFFFFF),
    reportInk = Color(0xFF17181A),
    reportMuted = Color(0xFF6B7076),
    reportLine = Color(0xFFE5E7EB),
    reportAccent = Color(0xFF9A5B00),
    reportCritical = Color(0xFFC0272D),
    // 票根/铭牌固定反相：浅色外观用黑票根配白字。
    ticketStubSurface = Color(0xFF17181A),
    ticketStubInk = Color(0xFFF5F6F7),
    ticketStubMuted = Color(0xFFB6BCC4),
    reportTicket = Color(0xFFF3CB73),
    reportTicketInk = Color(0xFF17181A),
    reportTicketMuted = Color(0xFF625126),
    reportNavCritical = Color(0xFFA3151A),
    reportDialTrack = Color(0xFFB4A071),
    donationIcon = Color(0xFF5D4037),
    donationQrCard = Color(0xFFFFFFFF),
    donationQrCardBorder = Color(0xFFE5E7EB),
)

internal val MyTokenDarkColors = MyTokenColors(
    // 深色外观：正文 #E6E8EC 对背景 #121418 的对比度约 15:1。
    canvas = Color(0xFF121418),
    surface = Color(0xFF1B1E24),
    overlay = Color(0xFF252931),
    subtle = Color(0xFF252931),
    line = Color(0xFF2E333C),
    ink = Color(0xFFE6E8EC),
    muted = Color(0xFFA7ADB7),
    actionFill = Color(0xFFF3CB73),
    actionText = Color(0xFFF3CB73),
    onAction = Color(0xFF061326),
    positiveFill = Color(0xFF35D399),
    positiveText = Color(0xFF5BE0AC),
    warningFill = Color(0xFFFFB340),
    warningText = Color(0xFFFFC266),
    criticalFill = Color(0xFFFF6369),
    criticalText = Color(0xFFFF8A8E),
    infoFill = Color(0xFF60A5FA),
    infoText = Color(0xFF93C5FD),
    cat1 = Color(0xFFE6E8EC),
    cat2 = Color(0xFFA7ADB7),
    cat3 = Color(0xFF4A4F56),
    track = Color(0xFF2A2F38),
    hairline = Color(0xFF343A44),
    // 深色外观的柔和 logo 底盘：#E2E5E9 → #D9DDE2 的极轻竖向渐变，
    // 纯黑 logo 对最暗处仍有约 15.4:1；描边同步柔化到 #C9CDD4。
    railLogoPlateTop = Color(0xFFE2E5E9),
    railLogoPlateBottom = Color(0xFFD9DDE2),
    railLogoPlateBorder = Color(0xFFC9CDD4),
    controlTrack = Color(0xFF2A2F38),
    controlBorder = Color(0xFF3C424D),
    controlHandle = Color(0xFFFFFFFF),
    cardShadow = Color(0x40000000),
    scrim = Color(0xFF000000),
    statusDotNormal = Color(0xFF8A909A),
    // 深色报告正文使用凭证卡片的 surface #1B1E24（不是画布黑），文字改用深色主题的浅色墨。
    reportSurface = Color(0xFF1B1E24),
    reportInk = Color(0xFFE6E8EC),
    reportMuted = Color(0xFFA7ADB7),
    reportLine = Color(0xFF2E333C),
    reportAccent = Color(0xFFFFC266),
    reportCritical = Color(0xFFFF8A8E),
    // 票根/铭牌固定反相：深色外观用白票根配黑字。
    ticketStubSurface = Color(0xFFF5F6F7),
    ticketStubInk = Color(0xFF17181A),
    ticketStubMuted = Color(0xFF696D73),
    reportTicket = Color(0xFFF3CB73),
    reportTicketInk = Color(0xFF17181A),
    reportTicketMuted = Color(0xFF625126),
    reportNavCritical = Color(0xFFA3151A),
    reportDialTrack = Color(0xFFB4A071),
    donationIcon = Color(0xFFB08968),
    donationQrCard = Color(0xFFFFFFFF),
    donationQrCardBorder = Color(0x1FFFFFFF),
)

internal val LocalMyTokenColors: ProvidableCompositionLocal<MyTokenColors> =
    staticCompositionLocalOf { MyTokenLightColors }

/** 当前主题配色的票面/渐变/强调 token；默认琥珀浅色，与旧观感一致。 */
internal val LocalMyTokenThemePalette: ProvidableCompositionLocal<MyTokenThemePalette> =
    staticCompositionLocalOf { MyTokenThemes.palette(MyTokenThemeFamily.default, darkTheme = false) }

/** 当前报告票头装饰；默认精密票券蚀刻。 */
internal val LocalMyTokenThemeDecoration: ProvidableCompositionLocal<MyTokenDecoration> =
    staticCompositionLocalOf { MyTokenDecoration.default }

/**
 * 设置页主题预览卡的固定场景色：无论当前外观如何，预览卡都要展示
 * 浅色、深色和跟随系统的真实对比，因此不能取自当前主题。
 */
object MyTokenThemePreviewColors {
    val lightScene = Color(0xFFFFFFFF)
    val darkScene = Color(0xFF16181C)
    val lightLine = Color(0xFFC9CDD3)
    val lightCard = Color(0xFFEEF0F2)
    val darkLine = Color(0xFF4A4F56)
    val darkCard = Color(0xFF292D33)
    val darkBorder = Color(0xFF292D33)
    val systemLine = Color(0xFF9BA1A8)
    val systemCard = Color(0xFF9BA1A8)
    val sceneBorder = Color(0xFFE5E7EB)
}

/** 业务代码读取颜色的唯一入口。 */
object MyTokenThemeTokens {
    val colors: MyTokenColors
        @Composable
        @ReadOnlyComposable
        get() = LocalMyTokenColors.current

    /** 票头、滚动渐变、收合胶囊与强调色的主题 token。 */
    val palette: MyTokenThemePalette
        @Composable
        @ReadOnlyComposable
        get() = LocalMyTokenThemePalette.current

    /** 当前报告票头装饰方案。 */
    val decoration: MyTokenDecoration
        @Composable
        @ReadOnlyComposable
        get() = LocalMyTokenThemeDecoration.current
}
