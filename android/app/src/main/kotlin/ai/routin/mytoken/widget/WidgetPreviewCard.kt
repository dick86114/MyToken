package ai.routin.mytoken.widget

import ai.routin.mytoken.R
import ai.routin.mytoken.core.ui.MyTokenWidgetTheme
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.feature.home.ProviderCatalog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 配置页实时预览：复用与 Glance 组件相同的 presentation / theme / layout spec，
 * 用 Compose 画出各尺寸档下的同一套排版、主题色与状态文案。
 */
@Composable
internal fun WidgetPreviewCard(
    kind: WidgetKind,
    presentation: WidgetPresentation?,
    size: WidgetSizeKind,
    theme: MyTokenWidgetTheme,
    modifier: Modifier = Modifier,
) {
    val aspect = when (size) {
        WidgetSizeKind.Compact -> 1f
        WidgetSizeKind.Wide -> 2f
        WidgetSizeKind.Standard -> 0.9f
        WidgetSizeKind.Expanded -> 1.25f
    }
    Box(
        modifier = modifier
            .aspectRatio(aspect)
            .clip(RoundedCornerShape(22.dp))
            .background(theme.surface)
            .border(1.dp, theme.line, RoundedCornerShape(22.dp)),
    ) {
        if (presentation == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "暂无预览",
                    color = theme.muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
        } else if (kind == WidgetKind.Credential) {
            val credential = presentation.credential
            if (credential == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(text = "点击选择凭证", color = theme.muted, fontSize = 12.sp, maxLines = 1)
                }
            } else {
                when (size) {
                    WidgetSizeKind.Compact -> CredentialPreviewCompact(credential, presentation, theme)
                    WidgetSizeKind.Wide -> CredentialPreviewWide(credential, presentation, theme)
                    WidgetSizeKind.Standard -> CredentialPreviewStandard(credential, presentation, theme, size)
                    WidgetSizeKind.Expanded -> CredentialPreviewStandard(credential, presentation, theme, size)
                }
            }
        } else {
            val credentials = presentation.credentials
            if (credentials.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(text = "打开应用添加凭证", color = theme.muted, fontSize = 12.sp, maxLines = 1)
                }
            } else {
                when (size) {
                    WidgetSizeKind.Compact -> OverviewPreviewCompact(presentation, theme)
                    WidgetSizeKind.Wide -> OverviewPreviewWide(presentation, theme)
                    WidgetSizeKind.Standard -> OverviewPreviewStandard(presentation, theme)
                    WidgetSizeKind.Expanded -> OverviewPreviewExpanded(presentation, theme)
                }
            }
        }
    }
}

@Composable
private fun PreviewLogo(providerId: String, providerName: String, theme: MyTokenWidgetTheme, size: Dp) {
    val logoRes = ProviderId.fromRawValue(providerId)?.let(ProviderCatalog::logoRes)
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(theme.logoPlate)
            .border(1.dp, theme.logoPlateBorder, RoundedCornerShape(6.dp))
            .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (logoRes != null) {
            Image(
                painter = painterResource(logoRes),
                contentDescription = providerName,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = providerName.take(1).uppercase().ifBlank { "?" },
                color = theme.accentText,
                fontSize = (size.value * 0.45f).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PreviewRefresh(theme: MyTokenWidgetTheme, size: Dp) {
    Icon(
        painter = painterResource(R.drawable.ic_widget_refresh),
        contentDescription = null,
        tint = theme.muted,
        modifier = Modifier.size(size),
    )
}

@Composable
private fun PreviewGradientStrip(theme: MyTokenWidgetTheme) {
    val colors = theme.headerGradientStops.map { it.color }
        .ifEmpty { listOf(theme.accent, theme.accent) }
        .let { if (it.size == 1) listOf(it[0], it[0]) else it }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Brush.horizontalGradient(colors)),
    )
}

private fun severityColor(severity: WidgetMetricSeverity, theme: MyTokenWidgetTheme): Color = when (severity) {
    WidgetMetricSeverity.Warning -> theme.warningFill
    WidgetMetricSeverity.Critical -> theme.criticalFill
    WidgetMetricSeverity.Unavailable -> theme.unavailable
    WidgetMetricSeverity.Normal -> theme.accent
}

@Composable
private fun PreviewRing(
    metric: WidgetMetricPresentation,
    theme: MyTokenWidgetTheme,
    size: Dp,
    valueSp: TextUnit,
    labelSp: TextUnit,
) {
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = this.size.minDimension * 0.12f
            val inset = stroke / 2f
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(
                color = theme.track,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            val sweep = ((metric.progressPercent ?: 0).coerceIn(0, 100) / 100f) * 360f
            if (sweep > 0f) {
                drawArc(
                    color = severityColor(metric.severity, theme),
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = metric.valueText,
                color = theme.ink,
                fontSize = valueSp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = metric.label,
                color = theme.muted,
                fontSize = labelSp,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PreviewBar(
    metric: WidgetMetricPresentation,
    theme: MyTokenWidgetTheme,
    height: Dp,
) {
    val percent = metric.progressPercent ?: return
    val shape = RoundedCornerShape(height / 2)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(theme.track),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(percent.coerceIn(0, 100) / 100f)
                .fillMaxHeight()
                .background(severityColor(metric.severity, theme), shape),
        )
    }
}

@Composable
private fun PreviewSkeleton(theme: MyTokenWidgetTheme) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(theme.subtle),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(theme.subtle),
        )
    }
}

@Composable
private fun PreviewFootnote(
    status: WidgetPresentationStatus,
    updatedAtText: String?,
    theme: MyTokenWidgetTheme,
    fontSize: TextUnit,
) {
    Text(
        text = WidgetPresentationStateResolver.footnote(status, updatedAtText),
        color = if (WidgetPresentationStateResolver.isErrorStatus(status)) theme.criticalFill else theme.muted,
        fontSize = fontSize,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun credentialSubtitle(credential: WidgetCredentialPresentation): String {
    val plan = credential.planName.takeIf {
        it.isNotBlank() && !it.equals(credential.name, ignoreCase = true)
    }
    return listOfNotNull(credential.providerName, plan).joinToString(" · ")
}

private fun overviewDetailLine(credential: WidgetCredentialPresentation): String {
    val status = WidgetPresentationStateResolver.shortCopy(credential.status)
    val reset = credential.primary?.resetClockText?.let { "重置 $it" }
    return listOfNotNull(status.takeIf { it.isNotBlank() }, reset).joinToString(" · ")
}

private fun overallFootnote(presentation: WidgetPresentation): String {
    val parts = buildList {
        presentation.updatedAtText?.takeIf { it.isNotBlank() }?.let(::add)
        if (presentation.overflowCount > 0) add("+${presentation.overflowCount} 个")
    }
    return parts.joinToString(" · ").ifBlank { "数据已更新" }
}

@Composable
private fun CredentialPreviewCompact(
    credential: WidgetCredentialPresentation,
    presentation: WidgetPresentation,
    theme: MyTokenWidgetTheme,
) {
    val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Compact)
    val primary = credential.primary
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PreviewLogo(credential.providerId, credential.providerName, theme, 16.dp)
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = credential.name,
                modifier = Modifier.weight(1f),
                color = theme.ink,
                fontSize = spec.titleFontSp.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            PreviewRefresh(theme, 16.dp)
        }
        Spacer(modifier = Modifier.height(4.dp))
        when {
            credential.status == WidgetPresentationStatus.Loading && primary == null -> PreviewSkeleton(theme)
            primary == null -> Text(
                text = WidgetPresentationStateResolver.shortCopy(credential.status)
                    .ifBlank { WidgetPresentationStateResolver.copy(credential.status) },
                color = theme.muted,
                fontSize = 9.sp,
                maxLines = 1,
            )
            credential.isBalanceOnly -> {
                Text(text = primary.label, color = theme.muted, fontSize = 8.sp, maxLines = 1)
                Text(
                    text = primary.valueText,
                    color = theme.ink,
                    fontSize = spec.primaryValueFontSp.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = primary.valueText,
                        color = theme.ink,
                        fontSize = spec.primaryValueFontSp.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = primary.label,
                        modifier = Modifier.weight(1f),
                        color = theme.muted,
                        fontSize = 8.sp,
                        maxLines = 1,
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                PreviewBar(primary, theme, 4.dp)
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        PreviewFootnote(credential.status, presentation.updatedAtText, theme, 8.sp)
    }
}

@Composable
private fun CredentialPreviewWide(
    credential: WidgetCredentialPresentation,
    presentation: WidgetPresentation,
    theme: MyTokenWidgetTheme,
) {
    val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Wide)
    val primary = credential.primary
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PreviewLogo(credential.providerId, credential.providerName, theme, 22.dp)
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = credential.name,
                    color = theme.ink,
                    fontSize = spec.titleFontSp.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = credentialSubtitle(credential),
                    color = theme.muted,
                    fontSize = 8.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PreviewRefresh(theme, 18.dp)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                when {
                    credential.status == WidgetPresentationStatus.Loading && primary == null ->
                        PreviewSkeleton(theme)
                    primary == null -> Text(
                        text = WidgetPresentationStateResolver.copy(credential.status),
                        color = theme.muted,
                        fontSize = 9.sp,
                        maxLines = 1,
                    )
                    credential.isBalanceOnly -> {
                        Text(text = primary.label, color = theme.muted, fontSize = 9.sp, maxLines = 1)
                        Text(
                            text = primary.valueText,
                            color = theme.ink,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                    }
                    else -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(text = primary.label, color = theme.muted, fontSize = 9.sp, maxLines = 1)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = primary.valueText,
                                color = theme.ink,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        PreviewBar(primary, theme, spec.barHeightDp.dp)
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                PreviewFootnote(credential.status, presentation.updatedAtText, theme, 8.sp)
            }
            if (
                !credential.isBalanceOnly &&
                primary != null &&
                primary.progressPercent != null &&
                credential.status != WidgetPresentationStatus.Loading
            ) {
                Spacer(modifier = Modifier.width(8.dp))
                PreviewRing(primary, theme, spec.ringSizeDp.dp, spec.ringValueFontSp.sp, spec.labelFontSp.sp)
            }
        }
    }
}

@Composable
private fun CredentialPreviewStandard(
    credential: WidgetCredentialPresentation,
    presentation: WidgetPresentation,
    theme: MyTokenWidgetTheme,
    size: WidgetSizeKind,
) {
    val spec = WidgetLayoutPolicy.specFor(size)
    val primary = credential.primary
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PreviewLogo(
                credential.providerId,
                credential.providerName,
                theme,
                if (size == WidgetSizeKind.Expanded) 28.dp else 24.dp,
            )
            Spacer(modifier = Modifier.width(if (size == WidgetSizeKind.Expanded) 10.dp else 8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = credential.name,
                    color = theme.ink,
                    fontSize = spec.titleFontSp.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = credentialSubtitle(credential),
                    color = theme.muted,
                    fontSize = spec.labelFontSp.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PreviewRefresh(theme, if (size == WidgetSizeKind.Expanded) 20.dp else 18.dp)
        }
        Spacer(modifier = Modifier.height(if (size == WidgetSizeKind.Expanded) 8.dp else 6.dp))
        PreviewGradientStrip(theme)
        Spacer(modifier = Modifier.height(if (size == WidgetSizeKind.Expanded) 10.dp else 8.dp))
        Box(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            when {
                credential.status == WidgetPresentationStatus.Loading && primary == null ->
                    PreviewSkeleton(theme)
                primary == null -> Text(
                    text = WidgetPresentationStateResolver.copy(credential.status),
                    color = theme.muted,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
                credential.isBalanceOnly -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = primary.label,
                        color = theme.muted,
                        fontSize = spec.labelFontSp.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                    Text(
                        text = primary.valueText,
                        color = theme.ink,
                        fontSize = spec.primaryValueFontSp.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
                else -> {
                    val metrics = WidgetFocusRingPolicy.metrics(credential).take(spec.maxMetrics)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        metrics.forEach { metric ->
                            Column(
                                modifier = Modifier.weight(1f).padding(horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                PreviewRing(
                                    metric = metric,
                                    theme = theme,
                                    size = spec.ringSizeDp.dp,
                                    valueSp = spec.ringValueFontSp.sp,
                                    labelSp = spec.labelFontSp.sp,
                                )
                                metric.resetClockText?.let { clock ->
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = "重置 $clock",
                                        color = theme.muted,
                                        fontSize = spec.labelFontSp.sp,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        repeat((WidgetFocusRingPolicy.MAX_RINGS - metrics.size).coerceAtLeast(0)) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        PreviewFootnote(credential.status, presentation.updatedAtText, theme, spec.footnoteFontSp.sp)
    }
}

@Composable
private fun OverviewPreviewCompact(presentation: WidgetPresentation, theme: MyTokenWidgetTheme) {
    val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Compact)
    val credential = presentation.credentials.first()
    val primary = credential.primary
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PreviewLogo(credential.providerId, credential.providerName, theme, 16.dp)
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = credential.name,
                modifier = Modifier.weight(1f),
                color = theme.ink,
                fontSize = spec.titleFontSp.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            PreviewRefresh(theme, 16.dp)
        }
        Spacer(modifier = Modifier.height(4.dp))
        when {
            credential.status == WidgetPresentationStatus.Loading && primary == null -> PreviewSkeleton(theme)
            primary == null -> Text(
                text = WidgetPresentationStateResolver.shortCopy(credential.status)
                    .ifBlank { WidgetPresentationStateResolver.copy(credential.status) },
                color = theme.muted,
                fontSize = 9.sp,
                maxLines = 1,
            )
            credential.isBalanceOnly -> {
                Text(text = primary.label, color = theme.muted, fontSize = 8.sp, maxLines = 1)
                Text(
                    text = primary.valueText,
                    color = theme.ink,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = primary.valueText,
                        color = theme.ink,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = primary.label,
                        modifier = Modifier.weight(1f),
                        color = theme.muted,
                        fontSize = 8.sp,
                        maxLines = 1,
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                PreviewBar(primary, theme, 4.dp)
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        val overflow = presentation.overflowCount
        val base = WidgetPresentationStateResolver.footnote(credential.status, presentation.updatedAtText)
        Text(
            text = if (overflow > 0) "$base · +$overflow" else base,
            color = if (WidgetPresentationStateResolver.isErrorStatus(credential.status)) {
                theme.criticalFill
            } else {
                theme.muted
            },
            fontSize = 8.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OverviewPreviewWide(presentation: WidgetPresentation, theme: MyTokenWidgetTheme) {
    val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Wide)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "MyToken 总览",
                modifier = Modifier.weight(1f),
                color = theme.muted,
                fontSize = 9.sp,
                maxLines = 1,
            )
            if (presentation.overflowCount > 0) {
                Text(
                    text = "+${presentation.overflowCount}",
                    color = theme.accentText,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            PreviewRefresh(theme, 16.dp)
        }
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            presentation.credentials.take(spec.maxOverviewEntries).forEachIndexed { index, credential ->
                if (index > 0) Spacer(modifier = Modifier.width(8.dp))
                OverviewPreviewWideCell(credential, theme, spec, Modifier.weight(1f))
            }
        }
        Text(
            text = overallFootnote(presentation),
            color = theme.muted,
            fontSize = 8.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun OverviewPreviewWideCell(
    credential: WidgetCredentialPresentation,
    theme: MyTokenWidgetTheme,
    spec: WidgetLayoutSpec,
    modifier: Modifier,
) {
    val primary = credential.primary
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PreviewLogo(credential.providerId, credential.providerName, theme, 16.dp)
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = credential.name,
                modifier = Modifier.weight(1f),
                color = theme.ink,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        when {
            credential.status == WidgetPresentationStatus.Loading && primary == null -> PreviewSkeleton(theme)
            primary == null -> Text(
                text = WidgetPresentationStateResolver.shortCopy(credential.status)
                    .ifBlank { WidgetPresentationStateResolver.copy(credential.status) },
                color = theme.muted,
                fontSize = 8.sp,
                maxLines = 1,
            )
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = primary.label,
                        modifier = Modifier.weight(1f),
                        color = theme.muted,
                        fontSize = 8.sp,
                        maxLines = 1,
                    )
                    Text(
                        text = primary.valueText,
                        color = theme.ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                }
                if (!credential.isBalanceOnly && primary.progressPercent != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    PreviewBar(primary, theme, spec.barHeightDp.dp)
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = overviewDetailLine(credential),
                    color = if (WidgetPresentationStateResolver.isErrorStatus(credential.status)) theme.criticalFill else theme.muted,
                    fontSize = 8.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun OverviewPreviewStandard(presentation: WidgetPresentation, theme: MyTokenWidgetTheme) {
    val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Standard)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "MyToken 总览",
                modifier = Modifier.weight(1f),
                color = theme.muted,
                fontSize = 10.sp,
                maxLines = 1,
            )
            if (presentation.overflowCount > 0) {
                Text(
                    text = "+${presentation.overflowCount}",
                    color = theme.accentText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            PreviewRefresh(theme, 18.dp)
        }
        Spacer(modifier = Modifier.height(6.dp))
        PreviewGradientStrip(theme)
        Spacer(modifier = Modifier.height(8.dp))
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.Top,
        ) {
            presentation.credentials.take(spec.maxOverviewEntries).forEachIndexed { index, credential ->
                if (index > 0) Spacer(modifier = Modifier.height(8.dp))
                OverviewPreviewStandardRow(credential, theme, spec)
            }
        }
        Text(
            text = overallFootnote(presentation),
            color = theme.muted,
            fontSize = spec.footnoteFontSp.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun OverviewPreviewStandardRow(
    credential: WidgetCredentialPresentation,
    theme: MyTokenWidgetTheme,
    spec: WidgetLayoutSpec,
) {
    val primary = credential.primary
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PreviewLogo(credential.providerId, credential.providerName, theme, 20.dp)
        Spacer(modifier = Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = credential.name,
                    modifier = Modifier.weight(1f),
                    color = theme.ink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (primary != null && !credential.isBalanceOnly) {
                    Text(text = primary.label, color = theme.muted, fontSize = 9.sp, maxLines = 1)
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = primary?.valueText ?: "-",
                    color = theme.ink,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
            if (
                primary != null &&
                !credential.isBalanceOnly &&
                primary.progressPercent != null &&
                credential.status != WidgetPresentationStatus.Loading
            ) {
                Spacer(modifier = Modifier.height(3.dp))
                PreviewBar(primary, theme, spec.barHeightDp.dp)
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = overviewDetailLine(credential),
                color = if (WidgetPresentationStateResolver.isErrorStatus(credential.status)) theme.criticalFill else theme.muted,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OverviewPreviewExpanded(presentation: WidgetPresentation, theme: MyTokenWidgetTheme) {
    val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Expanded)
    val visible = presentation.credentials.take(spec.maxOverviewEntries)
    val columns = if (visible.size <= 1) 1 else 2
    val rows = visible.chunked(columns)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "MyToken 总览",
                modifier = Modifier.weight(1f),
                color = theme.muted,
                fontSize = 10.sp,
                maxLines = 1,
            )
            if (presentation.overflowCount > 0) {
                Text(
                    text = "+${presentation.overflowCount}",
                    color = theme.accentText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            PreviewRefresh(theme, 18.dp)
        }
        Spacer(modifier = Modifier.height(6.dp))
        PreviewGradientStrip(theme)
        Spacer(modifier = Modifier.height(8.dp))
        Column(modifier = Modifier.fillMaxWidth().weight(1f)) {
            rows.forEachIndexed { rowIndex, row ->
                if (rowIndex > 0) Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    row.forEachIndexed { cellIndex, credential ->
                        if (cellIndex > 0) Spacer(modifier = Modifier.width(8.dp))
                        OverviewPreviewGridCell(
                            credential = credential,
                            theme = theme,
                            spec = spec,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                    repeat((columns - row.size).coerceAtLeast(0)) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = overallFootnote(presentation),
            color = theme.muted,
            fontSize = spec.footnoteFontSp.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun OverviewPreviewGridCell(
    credential: WidgetCredentialPresentation,
    theme: MyTokenWidgetTheme,
    spec: WidgetLayoutSpec,
    modifier: Modifier,
) {
    val primary = credential.primary
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(theme.subtle)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PreviewLogo(credential.providerId, credential.providerName, theme, 18.dp)
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = credential.name,
                modifier = Modifier.weight(1f),
                color = theme.ink,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        when {
            credential.status == WidgetPresentationStatus.Loading && primary == null -> PreviewSkeleton(theme)
            primary == null -> Text(
                text = WidgetPresentationStateResolver.shortCopy(credential.status)
                    .ifBlank { WidgetPresentationStateResolver.copy(credential.status) },
                color = theme.muted,
                fontSize = 9.sp,
                maxLines = 1,
            )
            else -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = overviewDetailLine(credential).ifBlank { primary.label },
                        modifier = Modifier.weight(1f),
                        color = if (WidgetPresentationStateResolver.isErrorStatus(credential.status)) {
                            theme.criticalFill
                        } else {
                            theme.muted
                        },
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = primary.valueText,
                        color = theme.ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                }
                if (!credential.isBalanceOnly && primary.progressPercent != null) {
                    Spacer(modifier = Modifier.height(3.dp))
                    PreviewBar(primary, theme, spec.barHeightDp.dp)
                }
            }
        }
    }
}
