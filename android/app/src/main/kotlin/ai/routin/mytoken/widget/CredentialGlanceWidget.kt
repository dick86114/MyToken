package ai.routin.mytoken.widget

import ai.routin.mytoken.MyTokenApplication
import ai.routin.mytoken.core.ui.MyTokenWidgetTheme
import ai.routin.mytoken.domain.model.AppError
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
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
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import kotlinx.coroutines.flow.first

/**
 * 单凭证组件：按四档尺寸独立排版。
 * Compact 主指标大字 + 迷你进度条；Wide 横排 logo + 主指标环/条；Standard/Expanded
 * 展示 2~3 个进度指标与重置时间；余额型凭证统一显示大余额 + 标签。
 */
class CredentialGlanceWidget : MyTokenGlanceWidget() {
    override val widgetKind: WidgetKind = WidgetKind.Credential

    override suspend fun makePresentation(
        context: Context,
        config: WidgetConfig,
        size: WidgetSizeKind,
    ): WidgetPresentation {
        val empty = WidgetPresentation(WidgetDisplayStyle.FocusRing, size, emptyList())
        val credentialId = config.credentialId ?: return empty
        val graph = (context.applicationContext as MyTokenApplication).graph
        val credential = graph.credentialRepository.observeCredentials()
            .first()
            .firstOrNull { it.id == credentialId }
            ?: return empty
        val usageState = graph.refreshUseCase.states.value[credentialId]
        val snapshotResolution = resolveWidgetUsageSnapshot(
            usageState = usageState,
            cachedSnapshot = graph.credentialRepository.cachedSnapshot(credentialId),
            normalize = { cached ->
                ai.routin.mytoken.domain.usage.UsageHealthNormalizer.normalize(
                    cached,
                    graph.healthThresholdSource.thresholdsFor(credentialId),
                )
            },
        )
        val snapshot = snapshotResolution.snapshot
        val base = WidgetPresentationBuilder.makeCredentialPresentation(
            credential = credential,
            snapshot = snapshot,
            size = size,
        )
        val failure = when {
            usageState?.error is AppError.Authentication ->
                WidgetFailureKind.Authentication
            usageState?.error != null -> WidgetFailureKind.Other
            else -> null
        }
        val status = WidgetPresentationStateResolver.resolve(
            isEnabled = credential.isEnabled,
            hasSnapshot = snapshot != null,
            isStale = snapshotResolution.isStale,
            isRefreshing = usageState?.status == ai.routin.mytoken.domain.usage.RefreshStatus.Loading,
            failure = failure,
            metricCount = snapshot?.metrics?.size ?: 0,
            fixedMetricUnavailable = base.credential?.fixedMetricUnavailable == true,
        )
        return base.copy(
            credentials = base.credentials.map { it.copy(status = status) },
        )
    }

    @Composable
    override fun Content(
        context: Context,
        config: WidgetConfig,
        theme: MyTokenWidgetTheme,
        presentation: WidgetPresentation,
    ) {
        val credential = presentation.credential
        val styles = WidgetGlanceStyles(theme)
        val colors = WidgetProgressColors(theme)
        val openDetail = actionStartActivity(
            if (credential != null) {
                widgetCredentialIntent(context, credential.id)
            } else {
                widgetOverviewIntent(context)
            }
        )
        WidgetCard(theme) {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .clickable(openDetail),
            ) {
                if (credential == null) {
                    Box(
                        modifier = GlanceModifier.fillMaxSize().padding(10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        WidgetStateMessage(
                            theme = theme,
                            title = "点击选择凭证",
                            message = "打开应用添加凭证",
                        )
                    }
                } else {
                    when (presentation.size) {
                        WidgetSizeKind.Compact -> CredentialCompact(
                            context, credential, presentation, theme, styles, colors,
                        )
                        WidgetSizeKind.Wide -> CredentialWide(
                            context, credential, presentation, theme, styles, colors,
                        )
                        WidgetSizeKind.Standard -> CredentialStandard(
                            context, credential, presentation, theme, styles, colors,
                        )
                        WidgetSizeKind.Expanded -> CredentialExpanded(
                            context, credential, presentation, theme, styles, colors,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun CredentialCompact(
        context: Context,
        credential: WidgetCredentialPresentation,
        presentation: WidgetPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
    ) {
        val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Compact)
        val footnote = WidgetPresentationStateResolver.footnote(
            credential.status,
            presentation.updatedAtText,
        )
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                ProviderLogoBadge(credential.providerId, credential.providerName, theme, 16.dp)
                Spacer(modifier = GlanceModifier.width(4.dp))
                Text(
                    text = credential.name,
                    modifier = GlanceModifier.defaultWeight(),
                    style = styles.ink(spec.titleFontSp.sp, FontWeight.Bold),
                    maxLines = 1,
                )
                WidgetRefreshControl(context, theme, 20.dp)
            }
            Spacer(modifier = GlanceModifier.height(4.dp))
            when {
                credential.status == WidgetPresentationStatus.Loading && credential.primary == null ->
                    WidgetLoadingSkeleton(theme, GlanceModifier.fillMaxWidth())
                credential.primary == null ->
                    Text(
                        text = WidgetPresentationStateResolver.shortCopy(credential.status)
                            .ifBlank { WidgetPresentationStateResolver.copy(credential.status) },
                        style = styles.muted(9.sp),
                        maxLines = 1,
                    )
                credential.isBalanceOnly -> {
                    Text(text = credential.primary.label, style = styles.muted(8.sp), maxLines = 1)
                    Text(
                        text = credential.primary.valueText,
                        style = styles.ink(spec.primaryValueFontSp.sp, FontWeight.Bold, mono = true),
                        maxLines = 1,
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(text = footnote, style = styles.status(credential.status, 8.sp), maxLines = 1)
                }
                else -> {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Vertical.CenterVertically,
                    ) {
                        Text(
                            text = credential.primary.valueText,
                            style = styles.ink(spec.primaryValueFontSp.sp, FontWeight.Bold, mono = true),
                            maxLines = 1,
                        )
                        Spacer(modifier = GlanceModifier.width(4.dp))
                        Text(
                            text = credential.primary.label,
                            modifier = GlanceModifier.defaultWeight(),
                            style = styles.muted(8.sp),
                            maxLines = 1,
                        )
                    }
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    WidgetProgressBar(credential.primary, colors, 4.dp)
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(text = footnote, style = styles.status(credential.status, 8.sp), maxLines = 1)
                }
            }
        }
    }

    @Composable
    private fun CredentialWide(
        context: Context,
        credential: WidgetCredentialPresentation,
        presentation: WidgetPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
    ) {
        val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Wide)
        val footnote = WidgetPresentationStateResolver.footnote(
            credential.status,
            presentation.updatedAtText,
        )
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                ProviderLogoBadge(credential.providerId, credential.providerName, theme, 22.dp)
                Spacer(modifier = GlanceModifier.width(6.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = credential.name,
                        style = styles.ink(spec.titleFontSp.sp, FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = credentialSubtitle(credential),
                        style = styles.muted(8.sp),
                        maxLines = 1,
                    )
                }
                WidgetRefreshControl(context, theme, 22.dp)
            }
            Spacer(modifier = GlanceModifier.height(4.dp))
            val primary = credential.primary
            Row(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    when {
                        credential.status == WidgetPresentationStatus.Loading && primary == null ->
                            WidgetLoadingSkeleton(theme, GlanceModifier.fillMaxWidth())
                        primary == null ->
                            Text(
                                text = WidgetPresentationStateResolver.copy(credential.status),
                                style = styles.muted(9.sp),
                                maxLines = 1,
                            )
                        credential.isBalanceOnly -> {
                            Text(text = primary.label, style = styles.muted(9.sp), maxLines = 1)
                            Text(
                                text = primary.valueText,
                                style = styles.ink(24.sp, FontWeight.Bold, mono = true),
                                maxLines = 1,
                            )
                        }
                        else -> {
                            Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                                Text(text = primary.label, style = styles.muted(9.sp), maxLines = 1)
                                Spacer(modifier = GlanceModifier.width(4.dp))
                                Text(
                                    text = primary.valueText,
                                    style = styles.ink(16.sp, FontWeight.Bold, mono = true),
                                    maxLines = 1,
                                )
                            }
                            Spacer(modifier = GlanceModifier.height(2.dp))
                            WidgetProgressBar(primary, colors, spec.barHeightDp.dp)
                        }
                    }
                    if (!(credential.status == WidgetPresentationStatus.Loading && primary == null)) {
                        Spacer(modifier = GlanceModifier.height(2.dp))
                        Text(text = footnote, style = styles.status(credential.status, 8.sp), maxLines = 1)
                    }
                }
                if (
                    !credential.isBalanceOnly &&
                    primary != null &&
                    primary.progressPercent != null &&
                    credential.status != WidgetPresentationStatus.Loading
                ) {
                    Spacer(modifier = GlanceModifier.width(8.dp))
                    Box(contentAlignment = Alignment.Center) {
                        WidgetRingImage(primary, colors, spec.ringSizeDp.dp)
                        Column(horizontalAlignment = Alignment.Horizontal.CenterHorizontally) {
                            Text(
                                text = primary.valueText,
                                style = styles.ink(
                                    spec.ringValueFontSp.sp,
                                    FontWeight.Bold,
                                    mono = true,
                                    align = TextAlign.Center,
                                ),
                                maxLines = 1,
                            )
                            Text(
                                text = primary.label,
                                style = styles.muted(spec.labelFontSp.sp, align = TextAlign.Center),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun CredentialStandard(
        context: Context,
        credential: WidgetCredentialPresentation,
        presentation: WidgetPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
    ) {
        val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Standard)
        val footnote = WidgetPresentationStateResolver.footnote(
            credential.status,
            presentation.updatedAtText,
        )
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                ProviderLogoBadge(credential.providerId, credential.providerName, theme, 24.dp)
                Spacer(modifier = GlanceModifier.width(8.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = credential.name,
                        style = styles.ink(spec.titleFontSp.sp, FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = credentialSubtitle(credential),
                        style = styles.muted(9.sp),
                        maxLines = 1,
                    )
                }
                WidgetRefreshControl(context, theme, 24.dp)
            }
            Spacer(modifier = GlanceModifier.height(6.dp))
            WidgetGradientStrip(theme)
            Spacer(modifier = GlanceModifier.height(8.dp))
            Box(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                contentAlignment = Alignment.Center,
            ) {
                CredentialBody(
                    credential = credential,
                    theme = theme,
                    styles = styles,
                    colors = colors,
                    spec = spec,
                )
            }
            Text(
                text = footnote,
                style = styles.status(credential.status, spec.footnoteFontSp.sp),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun CredentialExpanded(
        context: Context,
        credential: WidgetCredentialPresentation,
        presentation: WidgetPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
    ) {
        val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Expanded)
        val footnote = WidgetPresentationStateResolver.footnote(
            credential.status,
            presentation.updatedAtText,
        )
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                ProviderLogoBadge(credential.providerId, credential.providerName, theme, 28.dp)
                Spacer(modifier = GlanceModifier.width(10.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = credential.name,
                        style = styles.ink(spec.titleFontSp.sp, FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = credentialSubtitle(credential),
                        style = styles.muted(spec.labelFontSp.sp),
                        maxLines = 1,
                    )
                }
                WidgetRefreshControl(context, theme, 28.dp)
            }
            Spacer(modifier = GlanceModifier.height(8.dp))
            WidgetGradientStrip(theme)
            Spacer(modifier = GlanceModifier.height(8.dp))
            Box(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                contentAlignment = Alignment.Center,
            ) {
                CredentialBody(
                    credential = credential,
                    theme = theme,
                    styles = styles,
                    colors = colors,
                    spec = spec,
                )
            }
            Text(
                text = footnote,
                style = styles.status(credential.status, spec.footnoteFontSp.sp),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun CredentialBody(
        credential: WidgetCredentialPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
        spec: WidgetLayoutSpec,
    ) {
        val primary = credential.primary
        when {
            credential.status == WidgetPresentationStatus.Loading && primary == null ->
                WidgetLoadingSkeleton(theme, GlanceModifier.fillMaxWidth())
            primary == null -> WidgetStateMessage(
                theme = theme,
                title = WidgetPresentationStateResolver.copy(credential.status),
            )
            credential.isBalanceOnly -> Column(
                modifier = GlanceModifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Horizontal.CenterHorizontally,
            ) {
                Text(
                    text = primary.label,
                    style = styles.muted(spec.labelFontSp.sp, align = TextAlign.Center),
                    maxLines = 1,
                )
                Text(
                    text = primary.valueText,
                    style = styles.ink(
                        spec.primaryValueFontSp.sp,
                        FontWeight.Bold,
                        mono = true,
                        align = TextAlign.Center,
                    ),
                    maxLines = 1,
                )
            }
            else -> {
                val metrics = WidgetFocusRingPolicy.metrics(credential).take(spec.maxMetrics)
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Vertical.Top,
                ) {
                    metrics.forEach { metric ->
                        Column(
                            modifier = GlanceModifier.defaultWeight().padding(horizontal = 2.dp),
                            horizontalAlignment = Alignment.Horizontal.CenterHorizontally,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                WidgetRingImage(metric, colors, spec.ringSizeDp.dp)
                                Column(horizontalAlignment = Alignment.Horizontal.CenterHorizontally) {
                                    Text(
                                        text = metric.valueText,
                                        style = styles.ink(
                                            spec.ringValueFontSp.sp,
                                            FontWeight.Bold,
                                            mono = true,
                                            align = TextAlign.Center,
                                        ),
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = metric.label,
                                        style = styles.muted(spec.labelFontSp.sp, align = TextAlign.Center),
                                        maxLines = 1,
                                    )
                                }
                            }
                            metric.resetClockText?.let { clock ->
                                Spacer(modifier = GlanceModifier.height(3.dp))
                                Text(
                                    text = "重置 $clock",
                                    style = styles.muted(spec.labelFontSp.sp, align = TextAlign.Center),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    repeat((WidgetFocusRingPolicy.MAX_RINGS - metrics.size).coerceAtLeast(0)) {
                        Spacer(modifier = GlanceModifier.defaultWeight())
                    }
                }
            }
        }
    }

    private fun credentialSubtitle(credential: WidgetCredentialPresentation): String {
        val plan = credential.planName.takeIf {
            it.isNotBlank() && !it.equals(credential.name, ignoreCase = true)
        }
        return listOfNotNull(credential.providerName, plan).joinToString(" · ")
    }
}
