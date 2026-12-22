package ai.routin.mytoken.widget

import ai.routin.mytoken.MainActivity
import ai.routin.mytoken.R
import ai.routin.mytoken.core.ui.MyTokenWidgetTheme
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.feature.home.ProviderCatalog
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.glance.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.CircularProgressIndicator
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import java.util.UUID

internal val WidgetCardRadius = 22.dp
internal val WidgetCardInnerRadius = 21.dp

/** 与 App 首页卡片统一的容器：主题 surface + 22dp 圆角 + 1dp 发丝描边（嵌套 Box 实现，无 ?attr）。 */
@Composable
internal fun WidgetCard(
    theme: MyTokenWidgetTheme,
    modifier: GlanceModifier = GlanceModifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ColorProvider(theme.line))
            .cornerRadius(WidgetCardRadius)
            .padding(1.dp),
    ) {
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ColorProvider(theme.surface))
                .cornerRadius(WidgetCardInnerRadius),
        ) {
            content()
        }
    }
}

/** 统一文字层级：ink 主文字、muted 辅助、accentText 强调；数字用等宽字体。 */
internal class WidgetGlanceStyles(private val theme: MyTokenWidgetTheme) {
    fun ink(
        size: TextUnit,
        weight: FontWeight = FontWeight.Normal,
        mono: Boolean = false,
        align: TextAlign = TextAlign.Start,
    ): TextStyle = style(theme.ink, size, weight, mono, align)

    fun muted(
        size: TextUnit,
        weight: FontWeight = FontWeight.Normal,
        mono: Boolean = false,
        align: TextAlign = TextAlign.Start,
    ): TextStyle = style(theme.muted, size, weight, mono, align)

    fun accent(
        size: TextUnit,
        weight: FontWeight = FontWeight.Normal,
        mono: Boolean = false,
        align: TextAlign = TextAlign.Start,
    ): TextStyle = style(theme.accentText, size, weight, mono, align)

    fun status(
        status: WidgetPresentationStatus,
        size: TextUnit,
        align: TextAlign = TextAlign.Start,
    ): TextStyle = style(
        if (WidgetPresentationStateResolver.isErrorStatus(status)) theme.criticalFill else theme.muted,
        size,
        FontWeight.Normal,
        mono = false,
        align = align,
    )

    private fun style(
        color: androidx.compose.ui.graphics.Color,
        size: TextUnit,
        weight: FontWeight,
        mono: Boolean,
        align: TextAlign,
    ) = TextStyle(
        color = ColorProvider(color),
        fontSize = size,
        fontWeight = weight,
        textAlign = align,
        fontFamily = if (mono) FontFamily.Monospace else null,
    )
}

internal fun widgetCredentialIntent(context: Context, credentialId: UUID): Intent =
    Intent(context, MainActivity::class.java)
        .setAction(MainActivity.ACTION_OPEN_CREDENTIAL)
        .putExtra(MainActivity.EXTRA_CREDENTIAL_ID, credentialId.toString())

internal fun widgetOverviewIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java)

/** 主题票头渐变条（预渲染位图，Glance 不能直接使用 Compose Brush）。 */
@Composable
internal fun WidgetGradientStrip(
    theme: MyTokenWidgetTheme,
    modifier: GlanceModifier = GlanceModifier,
) {
    Image(
        provider = ImageProvider(WidgetTicketRenderer.stripBitmap(theme)),
        contentDescription = null,
        modifier = modifier
            .fillMaxWidth()
            .height(4.dp),
        contentScale = ContentScale.FillBounds,
    )
}

/** 供应商 logo：优先真实 PNG logo，未知供应商回落到主题色圆片 + 首字母。 */
@Composable
internal fun ProviderLogoBadge(
    providerId: String,
    providerName: String,
    theme: MyTokenWidgetTheme,
    sizeDp: Dp = 24.dp,
) {
    val logoRes = ProviderId.fromRawValue(providerId)?.let(ProviderCatalog::logoRes)
    Box(
        modifier = GlanceModifier
            .width(sizeDp)
            .height(sizeDp)
            .background(ColorProvider(theme.logoPlate))
            .cornerRadius(6.dp)
            .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (logoRes != null) {
            Image(
                provider = ImageProvider(logoRes),
                contentDescription = providerName,
                modifier = GlanceModifier.fillMaxSize(),
            )
        } else {
            Text(
                text = providerName.take(1).uppercase().ifBlank { "?" },
                style = TextStyle(
                    color = ColorProvider(theme.accentText),
                    fontSize = (sizeDp.value * 0.45f).sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                ),
                maxLines = 1,
            )
        }
    }
}

/** 右上角刷新控件：刷新中显示转圈，否则点击触发 [WidgetRefreshAction]。 */
@Composable
internal fun WidgetRefreshControl(
    context: Context,
    theme: MyTokenWidgetTheme,
    iconSizeDp: Dp = 24.dp,
) {
    if (WidgetRefreshStateStore(context).isRefreshing()) {
        CircularProgressIndicator(
            modifier = GlanceModifier
                .width(iconSizeDp)
                .height(iconSizeDp)
                .padding(3.dp),
            color = ColorProvider(theme.accent),
        )
    } else {
        Image(
            provider = ImageProvider(R.drawable.ic_widget_refresh),
            contentDescription = context.getString(R.string.widget_refresh),
            modifier = GlanceModifier
                .width(iconSizeDp)
                .height(iconSizeDp)
                .clickable(actionRunCallback<WidgetRefreshAction>())
                .padding(3.dp),
            colorFilter = ColorFilter.tint(ColorProvider(theme.muted)),
        )
    }
}

/** 进度环：沿用位图渲染器，正常取主题强调色，告警取中性语义色。 */
@Composable
internal fun WidgetRingImage(
    metric: WidgetMetricPresentation,
    colors: WidgetProgressColors,
    sizeDp: Dp,
) {
    Image(
        provider = ImageProvider(
            WidgetRingRenderer.bitmap(
                percent = metric.progressPercent,
                color = colors.colorInt(metric.severity),
                trackColor = colors.trackColorInt,
                sizePx = 256,
            )
        ),
        contentDescription = null,
        modifier = GlanceModifier
            .width(sizeDp)
            .height(sizeDp),
    )
}

/** 迷你进度条：主题轨道 + 语义前景色。 */
@Composable
internal fun WidgetProgressBar(
    metric: WidgetMetricPresentation,
    colors: WidgetProgressColors,
    heightDp: Dp,
    modifier: GlanceModifier = GlanceModifier,
) {
    val percent = metric.progressPercent ?: return
    LinearProgressIndicator(
        progress = percent.coerceIn(0, 100) / 100f,
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp),
        color = colors.provider(metric.severity),
        backgroundColor = ColorProvider(colors.trackComposeColor),
    )
}

@Composable
internal fun WidgetStateMessage(
    theme: MyTokenWidgetTheme,
    title: String,
    message: String? = null,
    modifier: GlanceModifier = GlanceModifier,
) {
    val styles = WidgetGlanceStyles(theme)
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.Horizontal.CenterHorizontally) {
            Text(text = title, style = styles.ink(12.sp, FontWeight.Bold), maxLines = 1)
            if (!message.isNullOrBlank()) {
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(text = message, style = styles.muted(9.sp), maxLines = 1)
            }
        }
    }
}

@Composable
internal fun WidgetLoadingSkeleton(
    theme: MyTokenWidgetTheme,
    modifier: GlanceModifier = GlanceModifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(10.dp)
                .background(ColorProvider(theme.subtle))
                .cornerRadius(5.dp),
        ) {}
        Spacer(modifier = GlanceModifier.height(8.dp))
        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(40.dp)
                .background(ColorProvider(theme.subtle))
                .cornerRadius(10.dp),
        ) {}
    }
}

@Composable
internal fun WidgetTinyLabel(
    text: String,
    styles: WidgetGlanceStyles,
    modifier: GlanceModifier = GlanceModifier,
    maxLines: Int = 1,
    accent: Boolean = false,
) {
    if (accent) {
        Text(text = text, modifier = modifier, style = styles.accent(8.sp, FontWeight.Bold), maxLines = maxLines)
    } else {
        Text(text = text, modifier = modifier, style = styles.muted(8.sp), maxLines = maxLines)
    }
}
