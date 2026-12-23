package ai.routin.mytoken.widget

import ai.routin.mytoken.MyTokenApplication
import ai.routin.mytoken.core.ui.MyTokenWidgetTheme
import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.usage.RefreshStatus
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.flow.first

/**
 * 总览组件：按四档尺寸展示多凭证摘要。
 * Compact 1 条；Wide 1~2 条横排；Standard 2 条；Expanded 最多 4 条 2×2 网格。
 * 风险优先 + 配置顺序排序，超出容量显示 `+N`，每条可点击进入对应凭证详情。
 */
class OverviewGlanceWidget : MyTokenGlanceWidget() {
    override val widgetKind: WidgetKind = WidgetKind.Overview

    override suspend fun makePresentation(
        context: Context,
        config: WidgetConfig,
        size: WidgetSizeKind,
    ): WidgetPresentation {
        val graph = (context.applicationContext as MyTokenApplication).graph
        val credentials = graph.credentialRepository.observeCredentials().first()
        val byId = credentials.associateBy { it.id }
        val selected = when (config.overviewSource) {
            WidgetOverviewSource.AllEnabled -> credentials.filter { it.isEnabled }
            WidgetOverviewSource.Manual -> config.limitedOverviewCredentialIds.mapNotNull(byId::get)
        }
        val states = selected.associate { credential ->
            credential.id to graph.refreshUseCase.states.value[credential.id]
        }
        val resolutions = selected.associate { credential ->
            credential.id to resolveWidgetUsageSnapshot(
                usageState = states[credential.id],
                cachedSnapshot = graph.credentialRepository.cachedSnapshot(credential.id),
                normalize = { cached ->
                    ai.routin.mytoken.domain.usage.UsageHealthNormalizer.normalize(
                        cached,
                        graph.healthThresholdSource.thresholdsFor(credential.id),
                    )
                },
            )
        }
        val entries = selected.map { credential ->
            credential to resolutions.getValue(credential.id).snapshot
        }
        val base = WidgetPresentationBuilder.makeOverviewPresentation(
            entries = entries,
            size = size,
        )
        val credentialById = selected.associateBy { it.id }
        return base.copy(
            credentials = base.credentials.map { item ->
                val credential = credentialById[item.id] ?: return@map item
                val usageState = states[item.id]
                val resolution = resolutions.getValue(item.id)
                val snapshot = resolution.snapshot
                val failure = when {
                    usageState?.error is AppError.Authentication -> WidgetFailureKind.Authentication
                    usageState?.error != null -> WidgetFailureKind.Other
                    else -> null
                }
                val status = WidgetPresentationStateResolver.resolve(
                    isEnabled = credential.isEnabled,
                    hasSnapshot = snapshot != null,
                    isStale = resolution.isStale,
                    isRefreshing = usageState?.status == RefreshStatus.Loading,
                    failure = failure,
                    metricCount = snapshot?.metrics?.size ?: 0,
                    fixedMetricUnavailable = item.fixedMetricUnavailable,
                )
                item.copy(status = status)
            },
        )
    }

    @Composable
    override fun Content(
        context: Context,
        config: WidgetConfig,
        theme: MyTokenWidgetTheme,
        presentation: WidgetPresentation,
    ) {
        val styles = WidgetGlanceStyles(theme)
        val colors = WidgetProgressColors(theme)
        val firstCredential = presentation.credentials.firstOrNull()
        val openIntent = actionStartActivity(
            if (firstCredential != null) {
                widgetCredentialIntent(context, firstCredential.id)
            } else {
                widgetOverviewIntent(context)
            }
        )
        WidgetCard(theme) {
            if (presentation.credentials.isEmpty()) {
                Box(
                    modifier = GlanceModifier.fillMaxSize().clickable(openIntent).padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    WidgetStateMessage(
                        theme = theme,
                        title = "打开应用添加凭证",
                        message = "没有可展示的启用凭证",
                    )
                }
            } else {
                when (presentation.size) {
                    WidgetSizeKind.Compact -> OverviewCompact(
                        context, presentation, theme, styles, colors,
                    )
                    WidgetSizeKind.Wide -> OverviewWide(
                        context, presentation, theme, styles, colors,
                    )
                    WidgetSizeKind.Standard -> OverviewStandard(
                        context, presentation, theme, styles, colors,
                    )
                    WidgetSizeKind.Expanded -> OverviewExpanded(
                        context, presentation, theme, styles, colors,
                    )
                }
            }
        }
    }

    @Composable
    private fun OverviewCompact(
        context: Context,
        presentation: WidgetPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
    ) {
        val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Compact)
        val credential = presentation.credentials.first()
        val primary = credential.primary
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .clickable(actionStartActivity(widgetCredentialIntent(context, credential.id)))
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
                credential.status == WidgetPresentationStatus.Loading && primary == null ->
                    WidgetLoadingSkeleton(theme, GlanceModifier.fillMaxWidth())
                primary == null -> Text(
                    text = WidgetPresentationStateResolver.shortCopy(credential.status)
                        .ifBlank { WidgetPresentationStateResolver.copy(credential.status) },
                    style = styles.muted(9.sp),
                    maxLines = 1,
                )
                credential.isBalanceOnly -> {
                    Text(text = primary.label, style = styles.muted(8.sp), maxLines = 1)
                    Text(
                        text = primary.valueText,
                        style = styles.ink(22.sp, FontWeight.Bold, mono = true),
                        maxLines = 1,
                    )
                }
                else -> {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Vertical.CenterVertically,
                    ) {
                        Text(
                            text = primary.valueText,
                            style = styles.ink(20.sp, FontWeight.Bold, mono = true),
                            maxLines = 1,
                        )
                        Spacer(modifier = GlanceModifier.width(4.dp))
                        Text(
                            text = primary.label,
                            modifier = GlanceModifier.defaultWeight(),
                            style = styles.muted(8.sp),
                            maxLines = 1,
                        )
                    }
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    WidgetProgressBar(primary, colors, 4.dp)
                }
            }
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
                text = footnoteFor(presentation, credential.status),
                style = styles.status(credential.status, 8.sp),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun OverviewWide(
        context: Context,
        presentation: WidgetPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
    ) {
        val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Wide)
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                Text(
                    text = "MyToken 总览",
                    modifier = GlanceModifier.defaultWeight(),
                    style = styles.muted(9.sp),
                    maxLines = 1,
                )
                if (presentation.overflowCount > 0) {
                    Text(
                        text = "+${presentation.overflowCount}",
                        style = styles.accent(9.sp, FontWeight.Bold),
                        maxLines = 1,
                    )
                    Spacer(modifier = GlanceModifier.width(4.dp))
                }
                WidgetRefreshControl(context, theme, 20.dp)
            }
            Spacer(modifier = GlanceModifier.height(2.dp))
            Row(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                presentation.credentials.take(spec.maxOverviewEntries).forEachIndexed { index, credential ->
                    if (index > 0) Spacer(modifier = GlanceModifier.width(8.dp))
                    OverviewWideCell(context, credential, theme, styles, colors, spec, GlanceModifier.defaultWeight())
                }
            }
            Text(
                text = overallFootnote(presentation),
                style = styles.muted(8.sp),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun OverviewWideCell(
        context: Context,
        credential: WidgetCredentialPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
        spec: WidgetLayoutSpec,
        modifier: GlanceModifier,
    ) {
        val primary = credential.primary
        Column(
            modifier = modifier.clickable(
                actionStartActivity(widgetCredentialIntent(context, credential.id))
            ),
        ) {
            Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                ProviderLogoBadge(credential.providerId, credential.providerName, theme, 16.dp)
                Spacer(modifier = GlanceModifier.width(4.dp))
                Text(
                    text = credential.name,
                    modifier = GlanceModifier.defaultWeight(),
                    style = styles.ink(10.5.sp, FontWeight.Bold),
                    maxLines = 1,
                )
            }
            Spacer(modifier = GlanceModifier.height(2.dp))
            when {
                credential.status == WidgetPresentationStatus.Loading && primary == null ->
                    WidgetLoadingSkeleton(theme)
                primary == null -> Text(
                    text = WidgetPresentationStateResolver.shortCopy(credential.status)
                        .ifBlank { WidgetPresentationStateResolver.copy(credential.status) },
                    style = styles.muted(8.sp),
                    maxLines = 1,
                )
                else -> {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Vertical.CenterVertically,
                    ) {
                        Text(
                            text = primary.label,
                            modifier = GlanceModifier.defaultWeight(),
                            style = styles.muted(8.sp),
                            maxLines = 1,
                        )
                        Text(
                            text = primary.valueText,
                            style = styles.ink(12.5.sp, FontWeight.Bold, mono = true),
                            maxLines = 1,
                        )
                    }
                    if (!credential.isBalanceOnly && primary.progressPercent != null) {
                        Spacer(modifier = GlanceModifier.height(2.dp))
                        WidgetProgressBar(primary, colors, spec.barHeightDp.dp)
                    }
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = detailLine(credential),
                        style = styles.status(credential.status, 8.sp),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    @Composable
    private fun OverviewStandard(
        context: Context,
        presentation: WidgetPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
    ) {
        val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Standard)
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                Text(
                    text = "MyToken 总览",
                    modifier = GlanceModifier.defaultWeight(),
                    style = styles.muted(10.sp),
                    maxLines = 1,
                )
                if (presentation.overflowCount > 0) {
                    Text(
                        text = "+${presentation.overflowCount}",
                        style = styles.accent(10.sp, FontWeight.Bold),
                        maxLines = 1,
                    )
                    Spacer(modifier = GlanceModifier.width(4.dp))
                }
                WidgetRefreshControl(context, theme, 24.dp)
            }
            Spacer(modifier = GlanceModifier.height(6.dp))
            WidgetGradientStrip(theme)
            Spacer(modifier = GlanceModifier.height(8.dp))
            Box(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                contentAlignment = Alignment.TopStart,
            ) {
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    presentation.credentials.take(spec.maxOverviewEntries).forEachIndexed { index, credential ->
                        if (index > 0) Spacer(modifier = GlanceModifier.height(8.dp))
                        OverviewStandardRow(context, credential, theme, styles, colors, spec)
                    }
                }
            }
            Text(
                text = overallFootnote(presentation),
                style = styles.muted(spec.footnoteFontSp.sp),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun OverviewStandardRow(
        context: Context,
        credential: WidgetCredentialPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
        spec: WidgetLayoutSpec,
    ) {
        val primary = credential.primary
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .clickable(actionStartActivity(widgetCredentialIntent(context, credential.id))),
            verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
            ProviderLogoBadge(credential.providerId, credential.providerName, theme, 20.dp)
            Spacer(modifier = GlanceModifier.width(6.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Vertical.CenterVertically,
                ) {
                    Text(
                        text = credential.name,
                        modifier = GlanceModifier.defaultWeight(),
                        style = styles.ink(12.sp, FontWeight.Bold),
                        maxLines = 1,
                    )
                    if (primary != null && !credential.isBalanceOnly) {
                        Text(
                            text = primary.label,
                            style = styles.muted(9.sp),
                            maxLines = 1,
                        )
                        Spacer(modifier = GlanceModifier.width(4.dp))
                    }
                    Text(
                        text = primary?.valueText ?: "-",
                        style = styles.ink(12.5.sp, FontWeight.Bold, mono = true),
                        maxLines = 1,
                    )
                }
                if (
                    primary != null &&
                    !credential.isBalanceOnly &&
                    primary.progressPercent != null &&
                    !(credential.status == WidgetPresentationStatus.Loading)
                ) {
                    Spacer(modifier = GlanceModifier.height(3.dp))
                    WidgetProgressBar(primary, colors, spec.barHeightDp.dp)
                }
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = detailLine(credential),
                    style = styles.status(credential.status, 9.sp),
                    maxLines = 1,
                )
            }
        }
    }

    @Composable
    private fun OverviewExpanded(
        context: Context,
        presentation: WidgetPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
    ) {
        val spec = WidgetLayoutPolicy.specFor(WidgetSizeKind.Expanded)
        val visible = presentation.credentials.take(spec.maxOverviewEntries)
        val columns = if (visible.size <= 1) 1 else 2
        val rows = visible.chunked(columns)
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(horizontal = spec.paddingHorizontalDp.dp, vertical = spec.paddingVerticalDp.dp),
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                Text(
                    text = "MyToken 总览",
                    modifier = GlanceModifier.defaultWeight(),
                    style = styles.muted(10.sp),
                    maxLines = 1,
                )
                if (presentation.overflowCount > 0) {
                    Text(
                        text = "+${presentation.overflowCount}",
                        style = styles.accent(10.sp, FontWeight.Bold),
                        maxLines = 1,
                    )
                    Spacer(modifier = GlanceModifier.width(4.dp))
                }
                WidgetRefreshControl(context, theme, 24.dp)
            }
            Spacer(modifier = GlanceModifier.height(4.dp))
            WidgetGradientStrip(theme)
            Spacer(modifier = GlanceModifier.height(6.dp))
            Column(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                rows.forEachIndexed { rowIndex, row ->
                    if (rowIndex > 0) Spacer(modifier = GlanceModifier.height(6.dp))
                    Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                        row.forEachIndexed { cellIndex, credential ->
                            if (cellIndex > 0) Spacer(modifier = GlanceModifier.width(8.dp))
                            OverviewGridCell(
                                context = context,
                                credential = credential,
                                theme = theme,
                                styles = styles,
                                colors = colors,
                                spec = spec,
                                modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
                            )
                        }
                        repeat((columns - row.size).coerceAtLeast(0)) {
                            Spacer(modifier = GlanceModifier.defaultWeight())
                        }
                    }
                }
            }
            Spacer(modifier = GlanceModifier.height(4.dp))
            Text(
                text = overallFootnote(presentation),
                style = styles.muted(spec.footnoteFontSp.sp),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun OverviewGridCell(
        context: Context,
        credential: WidgetCredentialPresentation,
        theme: MyTokenWidgetTheme,
        styles: WidgetGlanceStyles,
        colors: WidgetProgressColors,
        spec: WidgetLayoutSpec,
        modifier: GlanceModifier,
    ) {
        val primary = credential.primary
        Column(
            modifier = modifier
                .clickable(actionStartActivity(widgetCredentialIntent(context, credential.id)))
                .background(ColorProvider(theme.subtle))
                .cornerRadius(12.dp)
                .padding(horizontal = 8.dp, vertical = 5.dp),
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                ProviderLogoBadge(credential.providerId, credential.providerName, theme, 18.dp)
                Spacer(modifier = GlanceModifier.width(4.dp))
                Text(
                    text = credential.name,
                    modifier = GlanceModifier.defaultWeight(),
                    style = styles.ink(10.5.sp, FontWeight.Bold),
                    maxLines = 1,
                )
            }
            Spacer(modifier = GlanceModifier.height(2.dp))
            when {
                credential.status == WidgetPresentationStatus.Loading && primary == null ->
                    WidgetLoadingSkeleton(theme, GlanceModifier.fillMaxWidth())
                primary == null -> Text(
                    text = WidgetPresentationStateResolver.shortCopy(credential.status)
                        .ifBlank { WidgetPresentationStateResolver.copy(credential.status) },
                    style = styles.muted(9.sp),
                    maxLines = 1,
                )
                else -> {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Vertical.CenterVertically,
                    ) {
                        Text(
                            text = detailLine(credential).ifBlank { primary.label },
                            modifier = GlanceModifier.defaultWeight(),
                            style = styles.status(credential.status, 9.sp),
                            maxLines = 1,
                        )
                        Text(
                            text = primary.valueText,
                            style = styles.ink(13.sp, FontWeight.Bold, mono = true),
                            maxLines = 1,
                        )
                    }
                    if (!credential.isBalanceOnly && primary.progressPercent != null) {
                        Spacer(modifier = GlanceModifier.height(2.dp))
                        WidgetProgressBar(primary, colors, spec.barHeightDp.dp)
                    }
                }
            }
        }
    }

    /** 单条凭证的细节行：优先精简状态，其次重置时间；都没有时留空。 */
    private fun detailLine(credential: WidgetCredentialPresentation): String {
        val status = WidgetPresentationStateResolver.shortCopy(credential.status)
        val reset = credential.primary?.resetClockText?.let { "重置 $it" }
        return listOfNotNull(
            status.takeIf { it.isNotBlank() },
            reset,
        ).joinToString(" · ")
    }

    private fun overallFootnote(presentation: WidgetPresentation): String {
        val parts = buildList {
            presentation.updatedAtText?.takeIf { it.isNotBlank() }?.let(::add)
            if (presentation.overflowCount > 0) add("+${presentation.overflowCount} 个")
        }
        return parts.joinToString(" · ").ifBlank { "数据已更新" }
    }

    private fun footnoteFor(
        presentation: WidgetPresentation,
        status: WidgetPresentationStatus,
    ): String {
        val base = WidgetPresentationStateResolver.footnote(status, presentation.updatedAtText)
        val overflow = presentation.overflowCount
        return if (overflow > 0) "$base · +$overflow" else base
    }
}
