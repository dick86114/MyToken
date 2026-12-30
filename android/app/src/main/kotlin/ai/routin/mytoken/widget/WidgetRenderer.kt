package ai.routin.mytoken.widget

import ai.routin.mytoken.R
import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import kotlin.math.floor

internal enum class WidgetTone {
    Normal,
    Warning,
    Critical,
    Unavailable,
}

internal object WidgetTonePolicy {
    fun of(severity: WidgetMetricSeverity, dim: Boolean): WidgetTone =
        if (dim) {
            WidgetTone.Unavailable
        } else {
            when (severity) {
                WidgetMetricSeverity.Critical -> WidgetTone.Critical
                WidgetMetricSeverity.Warning -> WidgetTone.Warning
                WidgetMetricSeverity.Unavailable -> WidgetTone.Unavailable
                WidgetMetricSeverity.Normal -> WidgetTone.Normal
            }
        }

    fun textColor(theme: WidgetVisualTheme, tone: WidgetTone): Int = when (tone) {
        WidgetTone.Normal -> theme.ink
        WidgetTone.Warning -> theme.warning
        WidgetTone.Critical -> theme.critical
        WidgetTone.Unavailable -> theme.muted
    }

    fun fillColor(theme: WidgetVisualTheme, tone: WidgetTone): Int = when (tone) {
        WidgetTone.Normal -> theme.fill
        WidgetTone.Warning -> theme.warning
        WidgetTone.Critical -> theme.critical
        WidgetTone.Unavailable -> theme.muted
    }
}

data class WidgetRenderRequest(
    val context: Context,
    val appWidgetId: Int,
    val kind: WidgetKind,
    val tier: WidgetTier,
    val config: WidgetConfig,
    val snapshot: WidgetSnapshot,
    val theme: WidgetVisualTheme,
    val fontScale: Float,
    val nowMs: Long,
)

/**
 * 方案 B 渲染层：纯函数式生成 RemoteViews。
 * - 单凭证 = 方向 C「信号卡 Signal Grid」（12 格点阵 + 3dp 票头细线）
 * - 总览 = 方向 A「极简行 Icon-first Ribbon」（logo + 别名 + 连续细条，无点阵/无票头线）
 * 所有颜色用显式 ARGB 传入，XML 不出现 `?attr`；位图全部经 [WidgetBitmapFactory] 缓存复用。
 */
object WidgetRenderer {
    fun render(request: WidgetRenderRequest): RemoteViews = when (request.kind) {
        WidgetKind.Credential -> renderCredential(request)
        WidgetKind.Overview -> renderOverview(request)
    }

    // ------------------------------------------------------------------ credential

    private fun renderCredential(request: WidgetRenderRequest): RemoteViews {
        val context = request.context
        val theme = request.theme
        val tier = request.tier
        val layout = when (tier) {
            WidgetTier.Micro -> R.layout.widget_credential_micro
            WidgetTier.Strip -> R.layout.widget_credential_strip
            WidgetTier.Card -> R.layout.widget_credential_card
            WidgetTier.Grid2 -> R.layout.widget_credential_grid2
            WidgetTier.Grid4 -> R.layout.widget_credential_grid4
        }
        val rv = RemoteViews(context.packageName, layout)
        rv.setInt(R.id.widget_root, "setBackgroundResource", cardBackgroundRes(theme, tier))

        val credentialId = request.config.credentialId?.toString()
        val credential = request.snapshot.credential(credentialId)
        val visual = if (credentialId == null || credential == null) {
            WidgetStateResolver.unconfiguredVisual()
        } else {
            WidgetStateResolver.credentialState(request.snapshot, credential, request.nowMs)
        }
        val unconfigured = visual.display == WidgetDisplayState.Unconfigured

        // 点击：未配置 → 配置页；其余 → 对应凭证详情（刷新热区独立不冲突）。
        if (unconfigured) {
            rv.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetPendingIntents.configure(context, request.appWidgetId),
            )
        } else {
            rv.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetPendingIntents.openCredential(context, credentialId),
            )
        }
        rv.setContentDescription(R.id.widget_root, credentialDescription(credential, visual, tier, request.nowMs))

        bindLogo(rv, request, credential?.providerId, credentialLogoSizes(tier), show = credential != null)
        if (tier != WidgetTier.Micro) {
            rv.setTextViewText(R.id.alias, credential?.name.orEmpty())
            rv.setTextColor(R.id.alias, theme.ink)
        }
        if (tier == WidgetTier.Card || tier == WidgetTier.Grid2 || tier == WidgetTier.Grid4) {
            bindHeaderLine(rv, request, dim = visual.dimValues)
        }
        bindRefresh(rv, request, visual.refreshKind, refreshDescription(visual, credential?.name))

        val hasData = credential?.hasData == true
        val showStateBlock = when (visual.display) {
            WidgetDisplayState.AuthFailed,
            WidgetDisplayState.NoData,
            WidgetDisplayState.NoMetrics,
            WidgetDisplayState.Unconfigured,
            -> true
            WidgetDisplayState.Disabled -> !hasData
            else -> false
        }
        if (showStateBlock) {
            hideDataBlocks(rv)
            bindStateBlock(rv, request, visual.display, tier == WidgetTier.Micro)
            bindFoot(rv, request, visual)
            return rv
        }

        rv.setViewVisibility(R.id.state_block, View.GONE)
        val dim = visual.dimValues
        val alpha = if (dim) 0.5f else 1f
        when (credential?.contentKind ?: WidgetCredentialContentKind.Windows) {
            WidgetCredentialContentKind.Windows -> {
                bindCredentialWindows(rv, request, credential, tier, dim)
                setBlockAlpha(rv, R.id.win_block, alpha)
            }
            WidgetCredentialContentKind.Balance -> {
                bindCredentialBalance(rv, request, credential?.balance, tier, dim)
                setBlockAlpha(rv, R.id.balance_block, alpha)
            }
            WidgetCredentialContentKind.Values -> {
                bindCredentialValues(rv, request, credential?.values.orEmpty(), tier, dim)
                setBlockAlpha(rv, R.id.values_block, alpha)
            }
        }
        bindFoot(rv, request, visual)
        return rv
    }

    private fun credentialLogoSizes(tier: WidgetTier): Float = when (tier) {
        WidgetTier.Micro -> 15f
        WidgetTier.Strip -> 20f
        WidgetTier.Card -> 20f
        WidgetTier.Grid2 -> 24f
        WidgetTier.Grid4 -> 26f
    }

    private fun hideDataBlocks(rv: RemoteViews) {
        rv.setViewVisibility(R.id.win_block, View.GONE)
        rv.setViewVisibility(R.id.balance_block, View.GONE)
        rv.setViewVisibility(R.id.values_block, View.GONE)
    }

    private fun setBlockAlpha(rv: RemoteViews, viewId: Int, alpha: Float) {
        rv.setViewVisibility(viewId, View.VISIBLE)
        rv.setFloat(viewId, "setAlpha", alpha)
    }

    private fun bindCredentialWindows(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        credential: WidgetSnapshotCredential?,
        tier: WidgetTier,
        dim: Boolean,
    ) {
        val metrics = credential?.metrics.orEmpty()
        val nowMs = request.nowMs
        rv.setViewVisibility(R.id.win_block, View.VISIBLE)
        rv.setViewVisibility(R.id.balance_block, View.GONE)
        rv.setViewVisibility(R.id.values_block, View.GONE)
        when (tier) {
            WidgetTier.Micro -> {
                val metric = metrics.firstOrNull()
                val tone = WidgetTonePolicy.of(metric?.severity ?: WidgetMetricSeverity.Normal, dim)
                val textColor = WidgetTonePolicy.textColor(request.theme, tone)
                if (metric == null) {
                    rv.setViewVisibility(R.id.micro_icon, View.GONE)
                    rv.setViewVisibility(R.id.micro_label, View.GONE)
                } else {
                    bindPeriod(
                        rv = rv,
                        iconId = R.id.micro_icon,
                        labelId = R.id.micro_label,
                        metric = metric,
                        iconColor = request.theme.muted,
                        labelColor = request.theme.muted,
                    )
                }
                rv.setTextViewText(R.id.micro_pct, percentText(metric))
                rv.setTextColor(R.id.micro_pct, textColor)
                bindDots(
                    rv = rv,
                    dotsId = R.id.micro_dots,
                    request = request,
                    percent = metric?.percent,
                    tone = tone,
                    cells = 10,
                    heightDp = 8f,
                    widthDp = 56f,
                    gapDp = 1.8f,
                )
            }
            WidgetTier.Strip -> {
                val primary = metrics.firstOrNull()
                rv.removeAllViews(R.id.main_row_slot)
                rv.removeAllViews(R.id.others_row)
                if (primary != null) {
                    val tone = WidgetTonePolicy.of(primary.severity, dim)
                    val row = buildStripMainRow(request, primary, tone)
                    rv.addView(R.id.main_row_slot, row)
                }
                val others = metrics.drop(1).take(2)
                rv.setViewVisibility(R.id.others_row, if (others.isEmpty()) View.GONE else View.VISIBLE)
                others.forEach { metric ->
                    val tone = WidgetTonePolicy.of(metric.severity, dim)
                    rv.addView(R.id.others_row, buildStripOtherRow(request, metric, tone))
                }
            }
            WidgetTier.Card -> {
                rv.removeAllViews(R.id.signal_container)
                metrics.take(3).forEach { metric ->
                    val tone = WidgetTonePolicy.of(metric.severity, dim)
                    rv.addView(R.id.signal_container, buildCardRow(request, metric, tone))
                }
            }
            WidgetTier.Grid2 -> {
                val primary = metrics.firstOrNull()
                val heroTone = WidgetTonePolicy.of(primary?.severity ?: WidgetMetricSeverity.Normal, dim)
                if (primary == null) {
                    rv.setViewVisibility(R.id.hero, View.GONE)
                } else {
                    rv.setViewVisibility(R.id.hero, View.VISIBLE)
                    bindPeriod(
                        rv = rv,
                        iconId = R.id.hero_icon,
                        labelId = R.id.hero_label,
                        metric = primary,
                        iconColor = request.theme.muted,
                        labelColor = request.theme.muted,
                    )
                    val reset = WidgetTimeFormatter.countdown(primary.resetAtEpochMs, nowMs)
                    rv.setViewVisibility(
                        R.id.hero_reset,
                        if (reset.isNullOrEmpty()) View.GONE else View.VISIBLE,
                    )
                    if (!reset.isNullOrEmpty()) {
                        rv.setTextViewText(R.id.hero_reset, reset)
                        rv.setTextColor(R.id.hero_reset, request.theme.muted)
                    }
                    rv.setTextViewText(R.id.hero_pct, percentText(primary))
                    rv.setTextColor(R.id.hero_pct, WidgetTonePolicy.textColor(request.theme, heroTone))
                    bindDots(
                        rv = rv,
                        dotsId = R.id.hero_dots,
                        request = request,
                        percent = primary.percent,
                        tone = heroTone,
                        cells = 12,
                        heightDp = 14f,
                        widthDp = 264f,
                        gapDp = 4f,
                    )
                }
                val columns = WidgetSizePolicy.grid2SecondaryColumns(request.fontScale)
                val secondary = metrics.drop(1).take(columns)
                rv.removeAllViews(R.id.sec_slot1)
                rv.removeAllViews(R.id.sec_slot2)
                rv.setViewVisibility(R.id.others_row, if (secondary.isEmpty()) View.GONE else View.VISIBLE)
                secondary.forEachIndexed { index, metric ->
                    val slot = if (index == 0) R.id.sec_slot1 else R.id.sec_slot2
                    val tone = WidgetTonePolicy.of(metric.severity, dim)
                    val row = buildSecondaryGrid2(
                        request = request,
                        metric = metric,
                        tone = tone,
                        nowMs = nowMs,
                        singleColumn = columns == 1,
                    )
                    rv.setViewVisibility(slot, View.VISIBLE)
                    rv.addView(slot, row)
                }
                rv.setViewVisibility(R.id.sec_slot2, if (secondary.size >= 2) View.VISIBLE else View.GONE)
            }
            WidgetTier.Grid4 -> {
                rv.removeAllViews(R.id.signal_container)
                // 大字体下 3 排大信号排会超出 300dp 高度：放大时逐条减排（2.0× 只保留风险最高 1 排）。
                val maxRows = when {
                    request.fontScale >= 2.0f -> 1
                    request.fontScale >= 1.5f -> 2
                    else -> 3
                }
                metrics.take(maxRows).forEach { metric ->
                    val tone = WidgetTonePolicy.of(metric.severity, dim)
                    rv.addView(R.id.signal_container, buildGrid4Row(request, metric, tone, nowMs))
                }
            }
        }
    }

    private fun buildStripMainRow(
        request: WidgetRenderRequest,
        metric: WidgetMetricData,
        tone: WidgetTone,
    ): RemoteViews {
        val theme = request.theme
        val row = RemoteViews(request.context.packageName, R.layout.widget_signal_row_strip_main)
        bindPeriod(
            rv = row,
            iconId = R.id.row_icon,
            labelId = R.id.row_name,
            metric = metric,
            iconColor = theme.muted,
            labelColor = theme.muted,
        )
        val reset = WidgetTimeFormatter.countdown(metric.resetAtEpochMs, request.nowMs)
        row.setViewVisibility(R.id.row_reset, if (reset.isNullOrEmpty()) View.GONE else View.VISIBLE)
        if (!reset.isNullOrEmpty()) {
            row.setTextViewText(R.id.row_reset, reset)
            row.setTextColor(R.id.row_reset, theme.muted)
        }
        row.setTextViewText(R.id.row_pct, percentText(metric))
        row.setTextColor(R.id.row_pct, WidgetTonePolicy.textColor(theme, tone))
        bindDots(
            rv = row,
            dotsId = R.id.row_dots,
            request = request,
            percent = metric.percent,
            tone = tone,
            cells = 12,
            heightDp = 7f,
            widthDp = 272f,
            gapDp = 2f,
        )
        return row
    }

    private fun buildStripOtherRow(
        request: WidgetRenderRequest,
        metric: WidgetMetricData,
        tone: WidgetTone,
    ): RemoteViews {
        val theme = request.theme
        val row = RemoteViews(request.context.packageName, R.layout.widget_signal_other_strip)
        bindPeriod(
            rv = row,
            iconId = R.id.row_icon,
            labelId = R.id.row_label,
            metric = metric,
            iconColor = theme.muted,
            labelColor = theme.muted,
        )
        row.setTextViewText(R.id.row_pct, percentText(metric))
        row.setTextColor(R.id.row_pct, WidgetTonePolicy.textColor(theme, tone))
        bindDots(
            rv = row,
            dotsId = R.id.row_dots,
            request = request,
            percent = metric.percent,
            tone = tone,
            cells = 8,
            heightDp = 5f,
            widthDp = 30f,
            gapDp = 1.4f,
        )
        return row
    }

    private fun buildCardRow(
        request: WidgetRenderRequest,
        metric: WidgetMetricData,
        tone: WidgetTone,
    ): RemoteViews {
        val theme = request.theme
        val row = RemoteViews(request.context.packageName, R.layout.widget_signal_row_card)
        bindPeriod(
            rv = row,
            iconId = R.id.row_icon,
            labelId = R.id.row_name,
            metric = metric,
            iconColor = theme.muted,
            labelColor = theme.muted,
        )
        row.setTextViewText(R.id.row_pct, percentText(metric))
        row.setTextColor(R.id.row_pct, WidgetTonePolicy.textColor(theme, tone))
        bindDots(
            rv = row,
            dotsId = R.id.row_dots,
            request = request,
            percent = metric.percent,
            tone = tone,
            cells = 12,
            heightDp = 6f,
            widthDp = 121f,
            gapDp = 2f,
        )
        return row
    }

    private fun buildSecondaryGrid2(
        request: WidgetRenderRequest,
        metric: WidgetMetricData,
        tone: WidgetTone,
        nowMs: Long,
        singleColumn: Boolean,
    ): RemoteViews {
        val theme = request.theme
        val row = RemoteViews(request.context.packageName, R.layout.widget_signal_secondary_grid2)
        bindPeriod(
            rv = row,
            iconId = R.id.row_icon,
            labelId = R.id.row_name,
            metric = metric,
            iconColor = theme.muted,
            labelColor = theme.muted,
            alwaysShowName = true,
        )
        val reset = WidgetTimeFormatter.countdown(metric.resetAtEpochMs, nowMs)
        row.setViewVisibility(R.id.row_reset, if (reset.isNullOrEmpty()) View.GONE else View.VISIBLE)
        if (!reset.isNullOrEmpty()) {
            row.setTextViewText(R.id.row_reset, reset)
            row.setTextColor(R.id.row_reset, theme.muted)
        }
        row.setTextViewText(R.id.row_pct, percentText(metric))
        row.setTextColor(R.id.row_pct, WidgetTonePolicy.textColor(theme, tone))
        bindDots(
            rv = row,
            dotsId = R.id.row_dots,
            request = request,
            percent = metric.percent,
            tone = tone,
            cells = 12,
            heightDp = 8f,
            widthDp = if (singleColumn) 264f else 120f,
            gapDp = 2.2f,
        )
        return row
    }

    private fun buildGrid4Row(
        request: WidgetRenderRequest,
        metric: WidgetMetricData,
        tone: WidgetTone,
        nowMs: Long,
    ): RemoteViews {
        val theme = request.theme
        val row = RemoteViews(request.context.packageName, R.layout.widget_signal_row_grid4)
        bindPeriod(
            rv = row,
            iconId = R.id.row_icon,
            labelId = R.id.row_name,
            metric = metric,
            iconColor = theme.muted,
            labelColor = theme.muted,
            alwaysShowName = true,
        )
        val reset = WidgetTimeFormatter.countdown(metric.resetAtEpochMs, nowMs)
        row.setViewVisibility(R.id.row_reset, if (reset.isNullOrEmpty()) View.GONE else View.VISIBLE)
        if (!reset.isNullOrEmpty()) {
            row.setTextViewText(R.id.row_reset, reset)
            row.setTextColor(R.id.row_reset, theme.muted)
        }
        row.setTextViewText(R.id.row_pct, percentText(metric))
        row.setTextColor(R.id.row_pct, WidgetTonePolicy.textColor(theme, tone))
        bindDots(
            rv = row,
            dotsId = R.id.row_dots,
            request = request,
            percent = metric.percent,
            tone = tone,
            cells = 12,
            heightDp = 18f,
            widthDp = 264f,
            gapDp = 5f,
        )
        return row
    }

    private fun bindCredentialBalance(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        balance: WidgetBalanceData?,
        tier: WidgetTier,
        dim: Boolean,
    ) {
        val theme = request.theme
        rv.setViewVisibility(R.id.win_block, View.GONE)
        rv.setViewVisibility(R.id.values_block, View.GONE)
        rv.setViewVisibility(R.id.balance_block, View.VISIBLE)
        val amount = when {
            balance == null -> "—"
            tier == WidgetTier.Micro && balance.amountCore.length > 6 -> balance.compact
            else -> balance.display
        }
        rv.setTextViewText(R.id.balance_amount, amount)
        rv.setTextColor(R.id.balance_amount, theme.ink)
        if (tier != WidgetTier.Micro) {
            val composition = balance?.composition.orEmpty()
                .joinToString("  |  ") { "${it.label} ${it.value}" }
            rv.setViewVisibility(
                R.id.balance_comp,
                if (composition.isBlank()) View.GONE else View.VISIBLE,
            )
            rv.setTextViewText(R.id.balance_comp, composition)
            rv.setTextColor(R.id.balance_comp, theme.muted)
        }
        if (dim) {
            rv.setFloat(R.id.balance_block, "setAlpha", 0.5f)
        } else {
            rv.setFloat(R.id.balance_block, "setAlpha", 1f)
        }
    }

    private fun bindCredentialValues(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        values: List<WidgetValueData>,
        tier: WidgetTier,
        dim: Boolean,
    ) {
        val theme = request.theme
        rv.setViewVisibility(R.id.win_block, View.GONE)
        rv.setViewVisibility(R.id.balance_block, View.GONE)
        rv.setViewVisibility(R.id.values_block, View.VISIBLE)
        when (tier) {
            WidgetTier.Micro -> {
                val first = values.firstOrNull()
                rv.setTextViewText(R.id.value_label, first?.label.orEmpty())
                rv.setTextColor(R.id.value_label, theme.muted)
                rv.setTextViewText(R.id.value_value, first?.value ?: "—")
                rv.setTextColor(R.id.value_value, theme.ink)
            }
            WidgetTier.Strip, WidgetTier.Grid2 -> {
                rv.removeAllViews(R.id.values_container)
                val valueSp = if (tier == WidgetTier.Strip) 16f else 22f
                val labelSp = if (tier == WidgetTier.Strip) 10f else 10.5f
                values.take(4).forEach { value ->
                    rv.addView(
                        R.id.values_container,
                        buildValueCell(request, value, valueSp, labelSp, horizontal = true),
                    )
                }
            }
            WidgetTier.Card, WidgetTier.Grid4 -> {
                val valueSp = if (tier == WidgetTier.Card) 17f else 30f
                val labelSp = if (tier == WidgetTier.Card) 9.5f else 11f
                val slots = intArrayOf(R.id.value_slot1, R.id.value_slot2, R.id.value_slot3, R.id.value_slot4)
                slots.forEachIndexed { index, slot ->
                    rv.removeAllViews(slot)
                    val value = values.getOrNull(index)
                    if (value == null) {
                        rv.setViewVisibility(slot, View.GONE)
                    } else {
                        rv.setViewVisibility(slot, View.VISIBLE)
                        rv.addView(
                            slot,
                            buildValueCell(request, value, valueSp, labelSp, horizontal = false),
                        )
                    }
                }
            }
        }
        rv.setFloat(R.id.values_block, "setAlpha", if (dim) 0.5f else 1f)
    }

    private fun buildValueCell(
        request: WidgetRenderRequest,
        value: WidgetValueData,
        valueSp: Float,
        labelSp: Float,
        horizontal: Boolean,
    ): RemoteViews {
        val layout = if (horizontal) {
            R.layout.widget_value_cell_horizontal
        } else {
            R.layout.widget_value_cell
        }
        val cell = RemoteViews(request.context.packageName, layout)
        cell.setTextViewText(R.id.value_value, value.value)
        cell.setTextColor(R.id.value_value, request.theme.ink)
        cell.setTextViewTextSize(R.id.value_value, TypedValue.COMPLEX_UNIT_SP, valueSp)
        cell.setTextViewText(R.id.value_label, value.label)
        cell.setTextColor(R.id.value_label, request.theme.muted)
        cell.setTextViewTextSize(R.id.value_label, TypedValue.COMPLEX_UNIT_SP, labelSp)
        cell.setContentDescription(R.id.value_value, "${value.label} ${value.value}")
        return cell
    }

    private fun bindFoot(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        visual: WidgetCredentialVisual,
    ) {
        if (request.tier != WidgetTier.Card &&
            request.tier != WidgetTier.Grid2 &&
            request.tier != WidgetTier.Grid4
        ) {
            return
        }
        val foot = visual.footText
        if (foot.isNullOrBlank()) {
            rv.setViewVisibility(R.id.foot, View.GONE)
            return
        }
        rv.setViewVisibility(R.id.foot, View.VISIBLE)
        rv.setTextViewText(R.id.foot, foot)
        rv.setTextColor(
            R.id.foot,
            if (visual.display == WidgetDisplayState.Stale) request.theme.warning else request.theme.muted,
        )
    }

    private fun bindStateBlock(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        display: WidgetDisplayState,
        micro: Boolean,
    ) {
        val theme = request.theme
        val (icon, text, critical) = when (display) {
            WidgetDisplayState.NoData -> Triple(R.drawable.ic_widget_clock, "暂无数据", false)
            WidgetDisplayState.NoMetrics -> Triple(R.drawable.ic_widget_alert, "暂无可用指标", false)
            WidgetDisplayState.Unconfigured -> Triple(
                R.drawable.ic_widget_plus,
                if (micro) "点按选择" else "点击选择凭证",
                false,
            )
            WidgetDisplayState.AuthFailed -> Triple(R.drawable.ic_widget_key, "需重新登录", true)
            WidgetDisplayState.Disabled -> Triple(R.drawable.ic_widget_stop, "已停用", false)
            else -> Triple(R.drawable.ic_widget_clock, "暂无数据", false)
        }
        rv.setViewVisibility(R.id.state_block, View.VISIBLE)
        rv.setImageViewResource(R.id.state_icon, icon)
        val color = if (critical) theme.critical else theme.muted
        rv.setInt(R.id.state_icon, "setColorFilter", color)
        rv.setTextViewText(R.id.state_text, text)
        rv.setTextColor(R.id.state_text, color)
        rv.setFloat(R.id.state_block, "setAlpha", if (display == WidgetDisplayState.Disabled) 0.6f else 1f)
        rv.setContentDescription(R.id.state_text, text)
    }

    // ------------------------------------------------------------------ overview

    private fun renderOverview(request: WidgetRenderRequest): RemoteViews {
        val context = request.context
        val theme = request.theme
        val tier = request.tier
        val layout = when (tier) {
            WidgetTier.Micro -> R.layout.widget_overview_micro
            WidgetTier.Strip -> R.layout.widget_overview_strip
            WidgetTier.Card -> R.layout.widget_overview_card
            WidgetTier.Grid2 -> R.layout.widget_overview_grid2
            WidgetTier.Grid4 -> R.layout.widget_overview_grid4
        }
        val rv = RemoteViews(context.packageName, layout)
        rv.setInt(R.id.widget_root, "setBackgroundResource", cardBackgroundRes(theme, tier))

        val candidates = overviewCandidates(request)
        val capacity = WidgetSizePolicy.overviewCapacity(tier, request.fontScale)
        val visible = candidates.take(capacity)
        val total = candidates.size
        val overflow = (total - visible.size).coerceAtLeast(0)
        val refreshing = request.snapshot.isRefreshing(request.nowMs)
        val itemStates = visible.associate { credential ->
            credential.id to WidgetStateResolver.overviewItemState(request.snapshot, credential, request.nowMs)
        }
        val unconfigured = request.config.overviewSource == WidgetOverviewSource.Manual && visible.isEmpty()
        val refreshKind = WidgetStateResolver.overviewRefreshKind(
            visible = visible,
            states = itemStates,
            refreshing = refreshing,
            unconfigured = unconfigured,
        )
        val refreshDesc = when (refreshKind) {
            WidgetRefreshKind.Progress -> "正在刷新"
            WidgetRefreshKind.Badge -> "刷新失败，点按重试"
            WidgetRefreshKind.Key -> "需要重新登录"
            WidgetRefreshKind.Off -> "已停用"
            WidgetRefreshKind.None -> "未配置"
            WidgetRefreshKind.Idle -> "刷新"
        }

        if (tier == WidgetTier.Micro) {
            renderOverviewMicro(
                rv = rv,
                request = request,
                credential = visible.firstOrNull(),
                state = visible.firstOrNull()?.let { itemStates[it.id] },
                refreshKind = refreshKind,
                refreshDesc = refreshDesc,
                unconfigured = unconfigured,
            )
            return rv
        }

        if (unconfigured) {
            rv.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetPendingIntents.configure(context, request.appWidgetId),
            )
        } else {
            rv.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetPendingIntents.openCredential(context, null),
            )
        }
        bindRefresh(rv, request, refreshKind, refreshDesc)
        rv.setTextViewText(R.id.overview_title, "总览")
        rv.setTextColor(R.id.overview_title, theme.muted)
        val countText = if (unconfigured) {
            "0 项"
        } else {
            buildString {
                append(total).append(" 项")
                if (overflow > 0) append(" · +").append(overflow)
            }
        }
        rv.setTextViewText(R.id.overview_count, countText)
        rv.setTextColor(R.id.overview_count, theme.muted)
        rv.setContentDescription(R.id.widget_root, overviewDescription(visible, itemStates, total, request.nowMs))

        if (visible.isEmpty()) {
            rv.setViewVisibility(R.id.items_container, View.GONE)
            bindStateBlock(
                rv = rv,
                request = request,
                display = if (unconfigured) WidgetDisplayState.Unconfigured else WidgetDisplayState.NoData,
                micro = false,
            )
            return rv
        }
        rv.setViewVisibility(R.id.state_block, View.GONE)
        rv.setViewVisibility(R.id.items_container, View.VISIBLE)
        val itemLayout = when (tier) {
            WidgetTier.Strip -> R.layout.widget_overview_item_strip
            WidgetTier.Card -> R.layout.widget_overview_item_card
            WidgetTier.Grid2 -> R.layout.widget_overview_item_grid2
            WidgetTier.Grid4 -> R.layout.widget_overview_item_grid4
            WidgetTier.Micro -> R.layout.widget_overview_item_strip
        }
        val slotIds = overviewSlotIds(tier)
        val maxCells = WidgetSizePolicy.maxOverviewCells(tier, request.fontScale)
        val logoSize = if (tier == WidgetTier.Strip) 18f else 20f
        slotIds.forEachIndexed { index, slot ->
            rv.removeAllViews(slot)
            val credential = visible.getOrNull(index)
            if (credential == null) {
                rv.setViewVisibility(slot, View.GONE)
            } else {
                rv.setViewVisibility(slot, View.VISIBLE)
                val item = buildOverviewItem(
                    request = request,
                    itemLayout = itemLayout,
                    tier = tier,
                    credential = credential,
                    state = itemStates.getValue(credential.id),
                    maxCells = maxCells,
                    logoSize = logoSize,
                )
                rv.addView(slot, item)
            }
        }
        return rv
    }

    private fun renderOverviewMicro(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        credential: WidgetSnapshotCredential?,
        state: WidgetDisplayState?,
        refreshKind: WidgetRefreshKind,
        refreshDesc: String,
        unconfigured: Boolean,
    ) {
        val context = request.context
        val theme = request.theme
        if (unconfigured) {
            rv.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetPendingIntents.configure(context, request.appWidgetId),
            )
        } else if (credential != null) {
            rv.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetPendingIntents.openCredential(context, credential.id),
            )
        } else {
            rv.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetPendingIntents.openCredential(context, null),
            )
        }
        bindRefresh(rv, request, refreshKind, refreshDesc)
        bindLogo(rv, request, credential?.providerId, 16f, show = credential != null)
        val display = when {
            unconfigured -> WidgetDisplayState.Unconfigured
            credential == null || state == null -> WidgetDisplayState.NoData
            else -> state
        }
        val showState = display == WidgetDisplayState.Unconfigured ||
            display == WidgetDisplayState.NoData ||
            display == WidgetDisplayState.NoMetrics ||
            display == WidgetDisplayState.AuthFailed ||
            (display == WidgetDisplayState.Disabled && credential?.hasData != true)
        if (showState) {
            rv.setViewVisibility(R.id.win_block, View.GONE)
            rv.setViewVisibility(R.id.balance_block, View.GONE)
            rv.setViewVisibility(R.id.values_block, View.GONE)
            bindStateBlock(rv, request, display, micro = true)
            rv.setContentDescription(
                R.id.widget_root,
                credential?.let { "${it.name}，${stateText(display)}" } ?: stateText(display),
            )
            return
        }
        rv.setViewVisibility(R.id.state_block, View.GONE)
        val dim = WidgetStateResolver.overviewItemDimmed(display)
        val alpha = if (dim) 0.55f else 1f
        rv.setFloat(R.id.body_wrap, "setAlpha", alpha)
        when (credential?.contentKind ?: WidgetCredentialContentKind.Windows) {
            WidgetCredentialContentKind.Windows -> {
                rv.setViewVisibility(R.id.win_block, View.VISIBLE)
                rv.setViewVisibility(R.id.balance_block, View.GONE)
                rv.setViewVisibility(R.id.values_block, View.GONE)
                val metric = credential?.metrics?.firstOrNull()
                val tone = WidgetTonePolicy.of(metric?.severity ?: WidgetMetricSeverity.Normal, dim)
                rv.setTextViewText(R.id.micro_pct, percentText(metric))
                rv.setTextColor(R.id.micro_pct, WidgetTonePolicy.textColor(theme, tone))
                val bar = WidgetBitmapFactory.bar(
                    context = context,
                    percent = metric?.percent,
                    fillColor = WidgetTonePolicy.fillColor(theme, tone),
                    trackColor = theme.track,
                    surfaceColor = theme.surface,
                    heightDp = 5f,
                    widthDp = 54f,
                )
                rv.setImageViewBitmap(R.id.micro_bar, bar)
                rv.setContentDescription(R.id.micro_bar, dotsDescription(metric?.percent, 12))
                val countdown = WidgetTimeFormatter.countdown(metric?.resetAtEpochMs, request.nowMs)
                rv.setViewVisibility(R.id.micro_reset, if (countdown.isNullOrEmpty()) View.GONE else View.VISIBLE)
                if (!countdown.isNullOrEmpty()) {
                    rv.setTextViewText(R.id.micro_reset, countdown)
                    rv.setTextColor(R.id.micro_reset, theme.muted)
                }
            }
            WidgetCredentialContentKind.Balance -> {
                rv.setViewVisibility(R.id.win_block, View.GONE)
                rv.setViewVisibility(R.id.balance_block, View.VISIBLE)
                rv.setViewVisibility(R.id.values_block, View.GONE)
                val balance = credential?.balance
                val amount = if (balance != null && balance.amountCore.length > 6) balance.compact else balance?.display ?: "—"
                rv.setTextViewText(R.id.balance_amount, amount)
                rv.setTextColor(R.id.balance_amount, theme.ink)
            }
            WidgetCredentialContentKind.Values -> {
                rv.setViewVisibility(R.id.win_block, View.GONE)
                rv.setViewVisibility(R.id.balance_block, View.GONE)
                rv.setViewVisibility(R.id.values_block, View.VISIBLE)
                val first = credential?.values?.firstOrNull()
                rv.setTextViewText(R.id.value_label, first?.label.orEmpty())
                rv.setTextColor(R.id.value_label, theme.muted)
                rv.setTextViewText(R.id.value_value, first?.value ?: "—")
                rv.setTextColor(R.id.value_value, theme.ink)
            }
        }
        rv.setContentDescription(R.id.widget_root, overviewMicroDescription(credential, display, request.nowMs))
    }

    private fun buildOverviewItem(
        request: WidgetRenderRequest,
        itemLayout: Int,
        tier: WidgetTier,
        credential: WidgetSnapshotCredential,
        state: WidgetDisplayState,
        maxCells: Int,
        logoSize: Float,
    ): RemoteViews {
        val context = request.context
        val theme = request.theme
        val item = RemoteViews(context.packageName, itemLayout)
        item.setOnClickPendingIntent(
            R.id.overview_item_root,
            WidgetPendingIntents.openCredential(context, credential.id),
        )
        bindLogo(item, request, credential.providerId, logoSize, show = true)
        item.setTextViewText(R.id.item_alias, credential.name)
        item.setTextColor(R.id.item_alias, theme.ink)
        val dim = WidgetStateResolver.overviewItemDimmed(state)
        item.setFloat(R.id.overview_item_root, "setAlpha", if (dim) 0.55f else 1f)

        fun showRightText(text: String, color: Int, sizeSp: Float) {
            item.setViewVisibility(R.id.right_text, View.VISIBLE)
            item.setTextViewText(R.id.right_text, text)
            item.setTextColor(R.id.right_text, color)
            item.setTextViewTextSize(R.id.right_text, TypedValue.COMPLEX_UNIT_SP, sizeSp)
            if (itemLayout != R.layout.widget_overview_item_strip) {
                item.setViewVisibility(R.id.item_cells, View.GONE)
            }
        }

        when (state) {
            WidgetDisplayState.AuthFailed ->
                showRightText("需重新登录", theme.critical, 11f)
            WidgetDisplayState.Disabled ->
                showRightText("已停用", theme.muted, 11f)
            WidgetDisplayState.NoData ->
                showRightText("暂无数据", theme.muted, 11f)
            WidgetDisplayState.NoMetrics ->
                showRightText("暂无可用指标", theme.muted, 11f)
            WidgetDisplayState.Unconfigured ->
                showRightText("点击选择凭证", theme.muted, 11f)
            else -> when (credential.contentKind) {
                WidgetCredentialContentKind.Balance -> {
                    val amount = credential.balance?.display ?: "—"
                    val size = when (tier) {
                        WidgetTier.Strip -> 13f
                        WidgetTier.Card -> 13f
                        WidgetTier.Grid2 -> 14f
                        WidgetTier.Grid4 -> 15f
                        WidgetTier.Micro -> 15f
                    }
                    showRightText(amount, theme.ink, size)
                }
                WidgetCredentialContentKind.Values -> {
                    val first = credential.values.firstOrNull()
                    showRightText(first?.value ?: "—", theme.muted, 11.5f)
                }
                WidgetCredentialContentKind.Windows -> {
                    val isStrip = itemLayout == R.layout.widget_overview_item_strip
                    val metrics = credential.metrics.take(maxCells)
                    if (isStrip) {
                        // Strip 单行：每列只有 图标 + %（12sp、无条，最早可比）——此时显示右侧文本。
                        item.setViewVisibility(R.id.right_text, View.GONE)
                        item.setViewVisibility(R.id.item_cells, View.VISIBLE)
                        for (index in 0 until 2) {
                            val cellRoot = cellRootId(index)
                            val metric = metrics.getOrNull(index)
                            if (metric == null) {
                                item.setViewVisibility(cellRoot, View.GONE)
                            } else {
                                item.setViewVisibility(cellRoot, View.VISIBLE)
                                val tone = WidgetTonePolicy.of(metric.severity, dim)
                                bindPeriod(
                                    rv = item,
                                    iconId = cellIconId(index),
                                    labelId = cellLabelId(index),
                                    metric = metric,
                                    iconColor = theme.muted,
                                    labelColor = theme.muted,
                                )
                                item.setTextViewText(cellPctId(index), percentText(metric))
                                item.setTextColor(cellPctId(index), WidgetTonePolicy.textColor(theme, tone))
                            }
                        }
                        item.setContentDescription(
                            R.id.overview_item_root,
                            overviewItemDescription(credential, state, request.nowMs),
                        )
                        return item
                    }
                    item.setViewVisibility(R.id.right_text, View.GONE)
                    item.setViewVisibility(R.id.item_cells, View.VISIBLE)
                    val barHeight = when (tier) {
                        WidgetTier.Card, WidgetTier.Grid2 -> 4f
                        else -> 5f
                    }
                    for (index in 0 until 3) {
                        val cellRoot = cellRootId(index)
                        if (index == 2 && itemLayout == R.layout.widget_overview_item_card) break
                        val metric = metrics.getOrNull(index)
                        if (metric == null) {
                            item.setViewVisibility(cellRoot, View.GONE)
                        } else {
                            item.setViewVisibility(cellRoot, View.VISIBLE)
                            val tone = WidgetTonePolicy.of(metric.severity, dim)
                            bindOverviewCell(
                                rv = item,
                                index = index,
                                metric = metric,
                                tone = tone,
                                theme = theme,
                                context = context,
                                hasBar = true,
                                barHeightDp = barHeight,
                            )
                        }
                    }
                }
            }
        }
        item.setContentDescription(
            R.id.overview_item_root,
            overviewItemDescription(credential, state, request.nowMs),
        )
        return item
    }

    private fun bindOverviewCell(
        rv: RemoteViews,
        index: Int,
        metric: WidgetMetricData,
        tone: WidgetTone,
        theme: WidgetVisualTheme,
        context: Context,
        hasBar: Boolean,
        barHeightDp: Float,
    ) {
        val iconId = cellIconId(index)
        val labelId = cellLabelId(index)
        val pctId = cellPctId(index)
        bindPeriod(
            rv = rv,
            iconId = iconId,
            labelId = labelId,
            metric = metric,
            iconColor = theme.muted,
            labelColor = theme.muted,
        )
        rv.setTextViewText(pctId, percentText(metric))
        rv.setTextColor(pctId, WidgetTonePolicy.textColor(theme, tone))
        if (hasBar) {
            val barId = cellBarId(index)
            val bar = WidgetBitmapFactory.bar(
                context = context,
                percent = metric.percent,
                fillColor = WidgetTonePolicy.fillColor(theme, tone),
                trackColor = theme.track,
                surfaceColor = theme.surface,
                heightDp = barHeightDp,
                widthDp = 60f,
            )
            rv.setImageViewBitmap(barId, bar)
            rv.setContentDescription(
                barId,
                metric.percent?.let { "已用 $it%" } ?: "暂无用量",
            )
        }
    }

    private fun overviewCandidates(request: WidgetRenderRequest): List<WidgetSnapshotCredential> {
        val config = request.config
        val selected = when (config.overviewSource) {
            WidgetOverviewSource.AllEnabled -> request.snapshot.credentials.filter { it.isEnabled }
            WidgetOverviewSource.Manual -> {
                val byId = request.snapshot.credentials.associateBy { it.id }
                config.limitedOverviewCredentialIds
                    .mapNotNull { byId[it.toString()] }
                    .filter { it.isEnabled }
            }
        }
        return selected.sortedWith(compareBy({ it.riskScore }, { it.sortOrder }))
    }

    private fun overviewSlotIds(tier: WidgetTier): IntArray = when (tier) {
        WidgetTier.Strip, WidgetTier.Card -> intArrayOf(R.id.item_slot1, R.id.item_slot2)
        WidgetTier.Grid2 -> intArrayOf(R.id.item_slot1, R.id.item_slot2, R.id.item_slot3, R.id.item_slot4)
        WidgetTier.Grid4 -> intArrayOf(
            R.id.item_slot1, R.id.item_slot2, R.id.item_slot3,
            R.id.item_slot4, R.id.item_slot5, R.id.item_slot6,
        )
        WidgetTier.Micro -> intArrayOf()
    }

    // ------------------------------------------------------------------ shared bindings

    private fun bindLogo(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        providerId: String?,
        sizeDp: Float,
        show: Boolean,
    ) {
        if (!show || providerId.isNullOrBlank()) {
            rv.setViewVisibility(R.id.logo, View.GONE)
            return
        }
        val bitmap = WidgetBitmapFactory.logoPlate(
            context = request.context,
            providerId = providerId,
            sizeDp = sizeDp,
            plateColor = request.theme.logoPlate,
            borderColor = request.theme.logoPlateBorder,
        )
        rv.setViewVisibility(R.id.logo, View.VISIBLE)
        rv.setImageViewBitmap(R.id.logo, bitmap)
        rv.setContentDescription(R.id.logo, "供应商图标")
    }

    private fun bindHeaderLine(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        dim: Boolean,
    ) {
        val tier = request.tier
        val bitmap = WidgetBitmapFactory.headerLine(
            context = request.context,
            headerA = request.theme.headerA,
            headerB = request.theme.headerB,
            lineColor = request.theme.line,
            widthDp = tier.designWidthDp.toFloat(),
            heightDp = 3f,
            topRadiusDp = tier.radiusDp.toFloat(),
        )
        rv.setViewVisibility(R.id.header_line, View.VISIBLE)
        rv.setImageViewBitmap(R.id.header_line, bitmap)
        rv.setFloat(R.id.header_line, "setAlpha", if (dim) 0.5f else 1f)
    }

    private fun bindRefresh(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        kind: WidgetRefreshKind,
        description: String,
    ) {
        val theme = request.theme
        if (kind == WidgetRefreshKind.None) {
            rv.setViewVisibility(R.id.refresh_hotspot, View.GONE)
            return
        }
        rv.setViewVisibility(R.id.refresh_hotspot, View.VISIBLE)
        rv.setOnClickPendingIntent(
            R.id.refresh_hotspot,
            WidgetPendingIntents.refresh(request.context, request.appWidgetId),
        )
        rv.setContentDescription(R.id.refresh_hotspot, description)
        rv.setFloat(R.id.refresh_hotspot, "setAlpha", if (kind == WidgetRefreshKind.Off) 0.42f else 1f)
        rv.setViewVisibility(R.id.refresh_arc, View.GONE)
        rv.setViewVisibility(R.id.refresh_dot, View.GONE)
        rv.setViewVisibility(R.id.refresh_icon, View.VISIBLE)
        when (kind) {
            WidgetRefreshKind.Progress -> {
                rv.setImageViewBitmap(
                    R.id.refresh_arc,
                    WidgetBitmapFactory.refreshArc(
                        context = request.context,
                        fillColor = theme.fill,
                        trackColor = theme.fillTrack,
                    ),
                )
                rv.setViewVisibility(R.id.refresh_arc, View.VISIBLE)
                rv.setImageViewResource(R.id.refresh_icon, R.drawable.ic_widget_refresh)
                rv.setInt(R.id.refresh_icon, "setColorFilter", theme.accentText)
            }
            WidgetRefreshKind.Badge -> {
                rv.setImageViewResource(R.id.refresh_icon, R.drawable.ic_widget_refresh)
                rv.setInt(R.id.refresh_icon, "setColorFilter", theme.critical)
                bindDot(rv, request)
            }
            WidgetRefreshKind.Key -> {
                rv.setImageViewResource(R.id.refresh_icon, R.drawable.ic_widget_key)
                rv.setInt(R.id.refresh_icon, "setColorFilter", theme.critical)
                bindDot(rv, request)
            }
            WidgetRefreshKind.Off -> {
                rv.setImageViewResource(R.id.refresh_icon, R.drawable.ic_widget_stop)
                rv.setInt(R.id.refresh_icon, "setColorFilter", theme.muted)
            }
            WidgetRefreshKind.Idle, WidgetRefreshKind.None -> {
                rv.setImageViewResource(R.id.refresh_icon, R.drawable.ic_widget_refresh)
                rv.setInt(R.id.refresh_icon, "setColorFilter", theme.muted)
            }
        }
    }

    private fun bindDot(rv: RemoteViews, request: WidgetRenderRequest) {
        val dot = WidgetBitmapFactory.badgeDot(
            context = request.context,
            fillColor = request.theme.critical,
            ringColor = request.theme.surface,
        )
        rv.setImageViewBitmap(R.id.refresh_dot, dot)
        rv.setViewVisibility(R.id.refresh_dot, View.VISIBLE)
    }

    private fun bindPeriod(
        rv: RemoteViews,
        iconId: Int,
        labelId: Int?,
        metric: WidgetMetricData,
        iconColor: Int,
        labelColor: Int,
        alwaysShowName: Boolean = false,
    ) {
        if (metric.period == WidgetPeriodKind.Text) {
            rv.setViewVisibility(iconId, View.GONE)
            if (labelId != null) {
                rv.setViewVisibility(labelId, View.VISIBLE)
                rv.setTextViewText(labelId, metric.label)
                rv.setTextColor(labelId, labelColor)
            }
        } else {
            rv.setViewVisibility(iconId, View.VISIBLE)
            rv.setImageViewResource(iconId, periodIconRes(metric.period))
            rv.setInt(iconId, "setColorFilter", iconColor)
            if (labelId != null) {
                if (alwaysShowName) {
                    rv.setViewVisibility(labelId, View.VISIBLE)
                    rv.setTextViewText(labelId, metric.label)
                    rv.setTextColor(labelId, labelColor)
                } else {
                    rv.setViewVisibility(labelId, View.GONE)
                }
            }
        }
    }

    private fun bindDots(
        rv: RemoteViews,
        dotsId: Int,
        request: WidgetRenderRequest,
        percent: Int?,
        tone: WidgetTone,
        cells: Int,
        heightDp: Float,
        widthDp: Float,
        gapDp: Float,
    ) {
        val bitmap = WidgetBitmapFactory.dots(
            context = request.context,
            percent = percent,
            litColor = WidgetTonePolicy.fillColor(request.theme, tone),
            trackColor = request.theme.track,
            surfaceColor = request.theme.surface,
            cells = cells,
            heightDp = heightDp,
            widthDp = widthDp,
            gapDp = gapDp,
            allowPartial = tone != WidgetTone.Unavailable,
        )
        rv.setImageViewBitmap(dotsId, bitmap)
        rv.setContentDescription(dotsId, dotsDescription(percent, cells))
    }

    private fun periodIconRes(period: WidgetPeriodKind): Int = when (period) {
        WidgetPeriodKind.Clock -> R.drawable.ic_widget_clock
        WidgetPeriodKind.Week -> R.drawable.ic_widget_week
        WidgetPeriodKind.Calendar -> R.drawable.ic_widget_cal
        WidgetPeriodKind.Flame -> R.drawable.ic_widget_flame
        WidgetPeriodKind.Text -> R.drawable.ic_widget_clock
    }

    private fun cardBackgroundRes(theme: WidgetVisualTheme, tier: WidgetTier): Int = when {
        theme.dark && tier == WidgetTier.Micro -> R.drawable.widget_card_dark_r18
        theme.dark -> R.drawable.widget_card_dark_r22
        tier == WidgetTier.Micro -> R.drawable.widget_card_light_r18
        else -> R.drawable.widget_card_light_r22
    }

    private fun percentText(metric: WidgetMetricData?): String =
        metric?.percent?.let { "$it%" } ?: "—"

    private fun dotsDescription(percent: Int?, cells: Int): String {
        if (percent == null) return "暂无用量"
        val lit = floor((percent.coerceIn(0, 100) / 100.0) * cells).toInt()
        return "已用 $percent%，$cells 格中亮 $lit 格"
    }

    private fun cellRootId(index: Int): Int = when (index) {
        0 -> R.id.cell_1
        1 -> R.id.cell_2
        else -> R.id.cell_3
    }

    private fun cellIconId(index: Int): Int = when (index) {
        0 -> R.id.cell_1_icon
        1 -> R.id.cell_2_icon
        else -> R.id.cell_3_icon
    }

    private fun cellLabelId(index: Int): Int = when (index) {
        0 -> R.id.cell_1_label
        1 -> R.id.cell_2_label
        else -> R.id.cell_3_label
    }

    private fun cellPctId(index: Int): Int = when (index) {
        0 -> R.id.cell_1_pct
        1 -> R.id.cell_2_pct
        else -> R.id.cell_3_pct
    }

    private fun cellBarId(index: Int): Int = when (index) {
        0 -> R.id.cell_1_bar
        1 -> R.id.cell_2_bar
        else -> R.id.cell_3_bar
    }

    // ------------------------------------------------------------------ accessibility

    private fun refreshDescription(visual: WidgetCredentialVisual, name: String?): String {
        val target = name?.takeIf { it.isNotBlank() }
        return when (visual.refreshKind) {
            WidgetRefreshKind.Progress -> "正在刷新" + (target?.let { " $it" } ?: "")
            WidgetRefreshKind.Badge -> "刷新失败，点按重试" + (target?.let { " $it" } ?: "")
            WidgetRefreshKind.Key -> "需要重新登录" + (target?.let { " $it" } ?: "")
            WidgetRefreshKind.Off -> "已停用"
            WidgetRefreshKind.None -> "未配置"
            WidgetRefreshKind.Idle -> "刷新" + (target?.let { " $it" } ?: "")
        }
    }

    private fun stateText(display: WidgetDisplayState): String = when (display) {
        WidgetDisplayState.Normal -> "正常"
        WidgetDisplayState.Refreshing -> "正在刷新"
        WidgetDisplayState.Failed -> "更新失败"
        WidgetDisplayState.AuthFailed -> "需重新登录"
        WidgetDisplayState.Disabled -> "已停用"
        WidgetDisplayState.Stale -> "缓存数据"
        WidgetDisplayState.NoData -> "暂无数据"
        WidgetDisplayState.NoMetrics -> "暂无可用指标"
        WidgetDisplayState.Unconfigured -> "未配置，点击选择凭证"
    }

    private fun credentialDescription(
        credential: WidgetSnapshotCredential?,
        visual: WidgetCredentialVisual,
        tier: WidgetTier,
        nowMs: Long,
    ): String {
        if (credential == null) return stateText(visual.display)
        val parts = mutableListOf(credential.name)
        parts += stateText(visual.display)
        if (visual.display == WidgetDisplayState.Normal ||
            visual.display == WidgetDisplayState.Refreshing ||
            visual.display == WidgetDisplayState.Failed ||
            visual.display == WidgetDisplayState.Stale ||
            (visual.display == WidgetDisplayState.Disabled && credential.hasData)
        ) {
            when (credential.contentKind) {
                WidgetCredentialContentKind.Windows -> {
                    credential.metrics.take(if (tier == WidgetTier.Micro) 1 else 3).forEach { metric ->
                        val pct = metric.percent?.let { "已用 $it%" } ?: "暂无数据"
                        val reset = WidgetTimeFormatter.countdown(metric.resetAtEpochMs, nowMs)
                        parts += if (reset != null) "${metric.fullName}$pct，$reset 后重置" else "${metric.fullName}$pct"
                    }
                }
                WidgetCredentialContentKind.Balance -> {
                    credential.balance?.let { balance ->
                        parts += "余额 ${balance.display}"
                        if (balance.composition.isNotEmpty()) {
                            parts += "构成 " + balance.composition.joinToString("，") { "${it.label} ${it.value}" }
                        }
                    }
                }
                WidgetCredentialContentKind.Values -> {
                    credential.values.take(4).forEach { parts += "${it.label} ${it.value}" }
                }
            }
        }
        return parts.filter { it.isNotBlank() }.joinToString("，")
    }

    private fun overviewItemDescription(
        credential: WidgetSnapshotCredential,
        state: WidgetDisplayState,
        nowMs: Long,
    ): String {
        val parts = mutableListOf(credential.name)
        if (state != WidgetDisplayState.Normal && state != WidgetDisplayState.Refreshing) {
            parts += stateText(state)
        }
        when (credential.contentKind) {
            WidgetCredentialContentKind.Windows -> credential.metrics.firstOrNull()?.let { metric ->
                parts += metric.percent?.let { "${metric.fullName}已用 $it%" } ?: "${metric.fullName}暂无数据"
                WidgetTimeFormatter.countdown(metric.resetAtEpochMs, nowMs)?.let { parts += "$it 后重置" }
            }
            WidgetCredentialContentKind.Balance -> credential.balance?.let { parts += "余额 ${it.display}" }
            WidgetCredentialContentKind.Values -> credential.values.firstOrNull()?.let { parts += "${it.label} ${it.value}" }
        }
        return parts.joinToString("，")
    }

    private fun overviewDescription(
        visible: List<WidgetSnapshotCredential>,
        states: Map<String, WidgetDisplayState>,
        total: Int,
        nowMs: Long,
    ): String {
        val parts = mutableListOf("总览，共 $total 项")
        visible.forEach { credential ->
            parts += overviewItemDescription(credential, states[credential.id] ?: WidgetDisplayState.Normal, nowMs)
        }
        return parts.joinToString("；")
    }

    private fun overviewMicroDescription(
        credential: WidgetSnapshotCredential?,
        state: WidgetDisplayState,
        nowMs: Long,
    ): String = if (credential == null) stateText(state) else overviewItemDescription(credential, state, nowMs)
}
