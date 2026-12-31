package ai.routin.mytoken.widget

import ai.routin.mytoken.R
import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import kotlin.math.ceil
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
    /** 卡片真实宽度（dp）；≤ 0 时退回该档设计画布宽。 */
    val widthDp: Int = tier.designWidthDp,
    /** 卡片真实高度（dp）；≤ 0 时退回该档设计画布高。 */
    val heightDp: Int = tier.designHeightDp,
    /** 单凭证进度条候选样式（生产走 [WidgetSizePolicy.CREDENTIAL_BAR_STYLE_DEFAULT]；测试/对比图可切 Segmented）。 */
    val credentialBarStyle: WidgetSizePolicy.CredentialBarStyle = WidgetSizePolicy.CREDENTIAL_BAR_STYLE_DEFAULT,
)

/**
 * 方案 B 渲染层：纯函数式生成 RemoteViews。
 * - 单凭证 = 方向 C「信号卡 Signal Grid」：12 格点阵信号排（无票头线）；非 Micro 档统一一套模板
 *   `widget_credential_signal.xml`，缩小尺寸只让点阵排变短（仅 2×2 Card 主百分比轻降 2sp）；
 * - 总览 = 方向 A「极简行」：展示全部所选凭证（无 `+N`），每项 12 段刻度，按可用高度自动压缩/换列。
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
        val fontScale = request.fontScale
        val layout = if (tier == WidgetTier.Micro) {
            R.layout.widget_credential_micro
        } else {
            R.layout.widget_credential_signal
        }
        val rv = RemoteViews(context.packageName, layout)
        rv.setInt(R.id.widget_root, "setBackgroundResource", cardBackgroundRes(theme, tier))
        if (tier != WidgetTier.Micro) {
            val pad = WidgetSizePolicy.credentialPadding(tier)
            rv.setViewPadding(R.id.widget_content, dp(context, pad[0]), dp(context, pad[1]), dp(context, pad[2]), dp(context, pad[3]))
        }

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
        rv.setContentDescription(R.id.widget_root, credentialDescription(credential, visual, tier, request.fontScale, request.nowMs, request.heightDp))

        // logo 与别名在所有档（含 Micro）都保持可见（不因尺寸变小而隐藏元素）。
        bindLogo(rv, request, credential?.providerId, credentialLogoSizes(tier), show = credential != null)
        rv.setTextViewText(R.id.alias, credential?.name.orEmpty())
        rv.setTextColor(R.id.alias, theme.ink)
        rv.setTextViewTextSize(
            R.id.alias,
            TypedValue.COMPLEX_UNIT_DIP,
            if (tier == WidgetTier.Micro) {
                WidgetSizePolicy.MICRO_ALIAS_SP
            } else {
                WidgetSizePolicy.textDp(WidgetSizePolicy.CREDENTIAL_ALIAS_SP, fontScale)
            },
        )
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
                bindCredentialWindows(rv, request, credential, tier, fontScale, dim)
                setBlockAlpha(rv, R.id.win_block, alpha)
            }
            WidgetCredentialContentKind.Balance -> {
                bindCredentialBalance(rv, request, credential?.balance, tier, fontScale, dim)
                setBlockAlpha(rv, R.id.balance_block, alpha)
            }
            WidgetCredentialContentKind.Values -> {
                bindCredentialValues(rv, request, credential?.values.orEmpty(), tier, fontScale, dim)
                setBlockAlpha(rv, R.id.values_block, alpha)
            }
        }
        bindFoot(rv, request, visual)
        return rv
    }

    /** logo 尺寸：非 Micro 档全部 24dp（放大）；Micro（1×1）16dp（按 1×1 适配）。 */
    private fun credentialLogoSizes(tier: WidgetTier): Float =
        if (tier == WidgetTier.Micro) WidgetSizePolicy.MICRO_LOGO_DP else WidgetSizePolicy.CREDENTIAL_LOGO_DP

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
        fontScale: Float,
        dim: Boolean,
    ) {
        // 周期位置固定按规范顺序 5h → 周 → 月 → 加油 → 自定义（老快照里风险优先的顺序也在此归一）。
        val metrics = WidgetSizePolicy.sortedByPeriod(credential?.metrics.orEmpty())
            .take(WidgetSizePolicy.credentialMaxMetrics(tier, fontScale, request.heightDp))
        val nowMs = request.nowMs
        rv.setViewVisibility(R.id.win_block, View.VISIBLE)
        rv.setViewVisibility(R.id.balance_block, View.GONE)
        rv.setViewVisibility(R.id.values_block, View.GONE)
        if (tier == WidgetTier.Micro) {
            bindMicroWindows(rv, request, metrics.firstOrNull(), dim)
            return
        }
        rv.removeAllViews(R.id.main_slot)
        rv.removeAllViews(R.id.secondary_slot)
        val primary = metrics.firstOrNull()
        if (primary != null) {
            val tone = WidgetTonePolicy.of(primary.severity, dim)
            rv.addView(R.id.main_slot, buildMainRow(request, primary, tone, tier))
        }
        val secondary = metrics.drop(1).take(2)
        rv.setViewVisibility(
            R.id.secondary_slot,
            if (secondary.isEmpty()) View.GONE else View.VISIBLE,
        )
        secondary.forEach { metric ->
            val tone = WidgetTonePolicy.of(metric.severity, dim)
            rv.addView(R.id.secondary_slot, buildSecondaryCell(request, metric, tone, tier))
        }
    }

    private fun bindMicroWindows(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        metric: WidgetMetricData?,
        dim: Boolean,
    ) {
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
        val microSpec = WidgetSizePolicy.credentialMainBarSpec(request.credentialBarStyle, WidgetTier.Micro, request.widthDp)
        bindProgress(
            rv = rv,
            viewId = R.id.micro_dots,
            request = request,
            percent = metric?.percent,
            tone = tone,
            widthDp = WidgetSizePolicy.MICRO_BAR_WIDTH_DP,
            heightDp = WidgetSizePolicy.MICRO_BAR_HEIGHT_DP,
            segmented = microSpec.segmented,
            cells = microSpec.cells,
            gapDp = microSpec.gapDp,
        )
        // Micro 1×1 物理极限：主百分比固定 17dp（布局 autoSize 在 12..17 间适配宽度，不随系统大字体放大）。
        rv.setTextViewTextSize(R.id.micro_pct, TypedValue.COMPLEX_UNIT_DIP, WidgetSizePolicy.MICRO_MAIN_PCT_SP)
    }

    /** 主排信号行（非 Micro）：周期头（图标/短名/倒计时 + 大百分比）+ 满宽粗进度条。 */
    private fun buildMainRow(
        request: WidgetRenderRequest,
        metric: WidgetMetricData,
        tone: WidgetTone,
        tier: WidgetTier,
    ): RemoteViews {
        val theme = request.theme
        val context = request.context
        val row = RemoteViews(context.packageName, R.layout.widget_signal_row)
        val contentWidth = WidgetSizePolicy.credentialContentWidthDp(tier, request.widthDp)
        val showName = contentWidth >= WidgetSizePolicy.CREDENTIAL_MAIN_NAME_MIN_WIDTH_DP
        bindPeriod(
            rv = row,
            iconId = R.id.row_icon,
            labelId = R.id.row_name,
            metric = metric,
            iconColor = theme.muted,
            labelColor = theme.muted,
            alwaysShowName = showName,
        )
        val reset = WidgetTimeFormatter.countdown(metric.resetAtEpochMs, request.nowMs)
        val showReset = showName && !reset.isNullOrEmpty() && contentWidth >= WidgetSizePolicy.MAIN_RESET_MIN_WIDTH_DP
        row.setViewVisibility(R.id.row_reset, if (showReset) View.VISIBLE else View.GONE)
        if (showReset) {
            row.setTextViewText(R.id.row_reset, reset)
            row.setTextColor(R.id.row_reset, theme.muted)
        }
        row.setTextViewTextSize(R.id.row_name, TypedValue.COMPLEX_UNIT_DIP, WidgetSizePolicy.textDp(WidgetSizePolicy.CREDENTIAL_MAIN_NAME_SP, request.fontScale))
        row.setTextViewTextSize(R.id.row_reset, TypedValue.COMPLEX_UNIT_DIP, WidgetSizePolicy.textDp(WidgetSizePolicy.CREDENTIAL_MAIN_RESET_SP, request.fontScale))
        row.setTextViewText(R.id.row_pct, percentText(metric))
        row.setTextColor(R.id.row_pct, WidgetTonePolicy.textColor(theme, tone))
        // 主百分比：全档统一 22sp，仅 2×2 Card 允许轻降 2sp。
        row.setTextViewTextSize(
            R.id.row_pct,
            TypedValue.COMPLEX_UNIT_DIP,
            WidgetSizePolicy.textDp(WidgetSizePolicy.credentialMainPctSp(tier), request.fontScale),
        )
        val barWidth = WidgetSizePolicy.credentialMainDotsWidthDp(tier, request.widthDp)
        val mainSpec = WidgetSizePolicy.credentialMainBarSpec(request.credentialBarStyle, tier, request.widthDp)
        bindProgress(
            rv = row,
            viewId = R.id.row_dots,
            request = request,
            percent = metric.percent,
            tone = tone,
            widthDp = barWidth,
            heightDp = WidgetSizePolicy.CREDENTIAL_MAIN_BAR_HEIGHT_DP,
            segmented = mainSpec.segmented,
            cells = mainSpec.cells,
            gapDp = mainSpec.gapDp,
        )
        return row
    }

    /** 粗进度条绑定：连续粗胶囊条或加粗刻度条，视图形状不变（`row_dots` 沿用原 id）。 */
    private fun bindProgress(
        rv: RemoteViews,
        viewId: Int,
        request: WidgetRenderRequest,
        percent: Int?,
        tone: WidgetTone,
        widthDp: Float,
        heightDp: Float,
        segmented: Boolean,
        cells: Int,
        gapDp: Float,
    ) {
        val bitmap = if (segmented) {
            WidgetBitmapFactory.dots(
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
        } else {
            WidgetBitmapFactory.bar(
                context = request.context,
                percent = percent,
                fillColor = WidgetTonePolicy.fillColor(request.theme, tone),
                trackColor = request.theme.track,
                surfaceColor = request.theme.surface,
                heightDp = heightDp,
                widthDp = widthDp,
            )
        }
        rv.setImageViewBitmap(viewId, bitmap)
        rv.setContentDescription(
            viewId,
            if (segmented) {
                dotsDescription(percent, cells)
            } else {
                percent?.let { "已用 $it%" } ?: "暂无用量"
            },
        )
    }

    /** 次排小格（非 Micro）：第 2、3 个周期按规范顺序从左到右并排，每格周期头 + 12 格点阵排。 */
    private fun buildSecondaryCell(
        request: WidgetRenderRequest,
        metric: WidgetMetricData,
        tone: WidgetTone,
        tier: WidgetTier,
    ): RemoteViews {
        val theme = request.theme
        val context = request.context
        val cell = RemoteViews(context.packageName, R.layout.widget_signal_cell)
        val cellWidth = WidgetSizePolicy.credentialSecondaryCellWidthDp(tier, request.widthDp)
        val showName = cellWidth >= WidgetSizePolicy.SECONDARY_NAME_MIN_WIDTH_DP
        val showReset = cellWidth >= WidgetSizePolicy.SECONDARY_RESET_MIN_WIDTH_DP
        bindPeriod(
            rv = cell,
            iconId = R.id.row_icon,
            labelId = R.id.row_name,
            metric = metric,
            iconColor = theme.muted,
            labelColor = theme.muted,
            alwaysShowName = showName,
        )
        val reset = WidgetTimeFormatter.countdown(metric.resetAtEpochMs, request.nowMs)
        val resetVisible = showReset && !reset.isNullOrEmpty()
        cell.setViewVisibility(R.id.row_reset, if (resetVisible) View.VISIBLE else View.GONE)
        if (resetVisible) {
            cell.setTextViewText(R.id.row_reset, reset)
            cell.setTextColor(R.id.row_reset, theme.muted)
        }
        cell.setTextViewTextSize(R.id.row_name, TypedValue.COMPLEX_UNIT_DIP, WidgetSizePolicy.textDp(WidgetSizePolicy.CREDENTIAL_SECONDARY_NAME_SP, request.fontScale))
        cell.setTextViewTextSize(R.id.row_reset, TypedValue.COMPLEX_UNIT_DIP, WidgetSizePolicy.textDp(WidgetSizePolicy.CREDENTIAL_SECONDARY_RESET_SP, request.fontScale))
        cell.setTextViewText(R.id.row_pct, percentText(metric))
        cell.setTextColor(R.id.row_pct, WidgetTonePolicy.textColor(theme, tone))
        cell.setTextViewTextSize(R.id.row_pct, TypedValue.COMPLEX_UNIT_DIP, WidgetSizePolicy.textDp(WidgetSizePolicy.CREDENTIAL_SECONDARY_PCT_SP, request.fontScale))
        val secondarySpec = WidgetSizePolicy.credentialSecondaryBarSpec(request.credentialBarStyle, tier, request.widthDp)
        bindProgress(
            rv = cell,
            viewId = R.id.row_dots,
            request = request,
            percent = metric.percent,
            tone = tone,
            widthDp = cellWidth,
            heightDp = WidgetSizePolicy.CREDENTIAL_SECONDARY_BAR_HEIGHT_DP,
            segmented = secondarySpec.segmented,
            cells = secondarySpec.cells,
            gapDp = secondarySpec.gapDp,
        )
        return cell
    }

    private fun bindCredentialBalance(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        balance: WidgetBalanceData?,
        tier: WidgetTier,
        fontScale: Float,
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
            rv.setTextViewTextSize(R.id.balance_comp, TypedValue.COMPLEX_UNIT_DIP, WidgetSizePolicy.textDp(WidgetSizePolicy.CREDENTIAL_BALANCE_COMP_SP, fontScale))
        }
        rv.setFloat(R.id.balance_block, "setAlpha", if (dim) 0.5f else 1f)
    }

    private fun bindCredentialValues(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        values: List<WidgetValueData>,
        tier: WidgetTier,
        fontScale: Float,
        dim: Boolean,
    ) {
        val theme = request.theme
        rv.setViewVisibility(R.id.win_block, View.GONE)
        rv.setViewVisibility(R.id.balance_block, View.GONE)
        rv.setViewVisibility(R.id.values_block, View.VISIBLE)
        if (tier == WidgetTier.Micro) {
            val first = values.firstOrNull()
            rv.setTextViewText(R.id.value_label, first?.label.orEmpty())
            rv.setTextColor(R.id.value_label, theme.muted)
            rv.setTextViewTextSize(R.id.value_label, TypedValue.COMPLEX_UNIT_DIP, WidgetSizePolicy.MICRO_VALUE_LABEL_SP)
            rv.setTextViewText(R.id.value_value, first?.value ?: "—")
            rv.setTextColor(R.id.value_value, theme.ink)
            rv.setTextViewTextSize(R.id.value_value, TypedValue.COMPLEX_UNIT_DIP, WidgetSizePolicy.MICRO_VALUE_SP)
            rv.setFloat(R.id.values_block, "setAlpha", if (dim) 0.5f else 1f)
            return
        }
        // 通用模板：数值列最多 4 格，按宽度 1 行或 2 行×2 列。
        rv.removeAllViews(R.id.values_block)
        val columns = if (tier == WidgetTier.Strip) 4 else 2
        val shown = values.take(4)
        val valueDp = WidgetSizePolicy.textDp(WidgetSizePolicy.CREDENTIAL_VALUE_SP, fontScale)
        val labelDp = WidgetSizePolicy.textDp(WidgetSizePolicy.CREDENTIAL_VALUE_LABEL_SP, fontScale)
        shown.chunked(columns).forEach { chunk ->
            val row = RemoteViews(request.context.packageName, R.layout.widget_values_row)
            row.removeAllViews(R.id.values_row)
            chunk.forEach { value ->
                row.addView(R.id.values_row, buildValueCell(request, value, valueDp, labelDp))
            }
            rv.addView(R.id.values_block, row)
        }
        rv.setFloat(R.id.values_block, "setAlpha", if (dim) 0.5f else 1f)
    }

    private fun buildValueCell(
        request: WidgetRenderRequest,
        value: WidgetValueData,
        valueDp: Float,
        labelDp: Float,
    ): RemoteViews {
        val cell = RemoteViews(request.context.packageName, R.layout.widget_value_cell)
        cell.setTextViewText(R.id.value_value, value.value)
        cell.setTextColor(R.id.value_value, request.theme.ink)
        cell.setTextViewTextSize(R.id.value_value, TypedValue.COMPLEX_UNIT_DIP, valueDp)
        cell.setTextViewText(R.id.value_label, value.label)
        cell.setTextColor(R.id.value_label, request.theme.muted)
        cell.setTextViewTextSize(R.id.value_label, TypedValue.COMPLEX_UNIT_DIP, labelDp)
        cell.setContentDescription(R.id.value_value, "${value.label} ${value.value}")
        return cell
    }

    private fun bindFoot(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        visual: WidgetCredentialVisual,
    ) {
        if (!WidgetSizePolicy.credentialFootVisible(request.tier)) return
        val foot = visual.footText
        if (foot.isNullOrBlank()) {
            rv.setViewVisibility(R.id.foot, View.GONE)
            return
        }
        rv.setViewVisibility(R.id.foot, View.VISIBLE)
        rv.setTextViewText(R.id.foot, foot)
        // 停用/过期不触发告警色（中性 muted），与设计稿「过期 50% 透明（中性色）」一致。
        rv.setTextColor(R.id.foot, request.theme.muted)
        rv.setTextViewTextSize(
            R.id.foot,
            TypedValue.COMPLEX_UNIT_DIP,
            WidgetSizePolicy.textDp(WidgetSizePolicy.CREDENTIAL_FOOT_SP, request.fontScale),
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
        val baseSp = if (micro) WidgetSizePolicy.MICRO_STATE_TEXT_SP else WidgetSizePolicy.CREDENTIAL_STATE_TEXT_SP
        rv.setTextViewTextSize(R.id.state_text, TypedValue.COMPLEX_UNIT_DIP, if (micro) baseSp else WidgetSizePolicy.textDp(baseSp, request.fontScale))
        rv.setFloat(R.id.state_block, "setAlpha", if (display == WidgetDisplayState.Disabled) 0.6f else 1f)
        rv.setContentDescription(R.id.state_text, text)
    }

    // ------------------------------------------------------------------ overview

    private fun renderOverview(request: WidgetRenderRequest): RemoteViews {
        val context = request.context
        val theme = request.theme
        val rv = RemoteViews(context.packageName, R.layout.widget_overview)
        rv.setInt(R.id.widget_root, "setBackgroundResource", cardBackgroundRes(theme, request.tier))

        // 总览固定展示全部所选凭证（配置最多 8 项；全部启用模式下为全部启用凭证），不截断、不出现 +N。
        val candidates = overviewCandidates(request)
        val total = candidates.size
        val plan = WidgetSizePolicy.overviewPlan(
            itemCount = total.coerceAtLeast(1),
            widthDp = request.widthDp,
            heightDp = request.heightDp,
            fontScale = request.fontScale,
        )
        val refreshing = request.snapshot.isRefreshing(request.nowMs)
        val itemStates = candidates.associate { credential ->
            credential.id to WidgetStateResolver.overviewItemState(request.snapshot, credential, request.nowMs)
        }
        val unconfigured = request.config.overviewSource == WidgetOverviewSource.Manual && candidates.isEmpty()
        val refreshKind = WidgetStateResolver.overviewRefreshKind(
            visible = candidates,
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
        // 四周边距统一为 plan 的同一 outerPad（上/下/左/右相等）；标题行与内容区共用。
        rv.setViewPadding(
            R.id.widget_content,
            dp(context, plan.padStartDp),
            dp(context, plan.padTopDp),
            dp(context, plan.padEndDp),
            dp(context, plan.padBottomDp),
        )
        val hasHeader = request.widthDp >= 110
        rv.setViewVisibility(R.id.header, if (hasHeader) View.VISIBLE else View.GONE)
        // 标题行右侧为刷新热区（44dp 贴右上）预留，不压到「N 项」。
        val headerReserve = if (hasHeader) maxOf(0, WidgetSizePolicy.OVERVIEW_REFRESH_HOTSPOT_DP - plan.padEndDp) else 0
        rv.setViewPadding(
            R.id.header,
            0,
            0,
            dp(context, headerReserve),
            0,
        )
        rv.setTextViewText(R.id.overview_title, "总览")
        rv.setTextColor(R.id.overview_title, theme.muted)
        rv.setTextViewTextSize(R.id.overview_title, TypedValue.COMPLEX_UNIT_DIP, plan.titleDp)
        rv.setTextViewText(R.id.overview_count, if (unconfigured) "0 项" else "$total 项")
        rv.setTextColor(R.id.overview_count, theme.muted)
        rv.setTextViewTextSize(R.id.overview_count, TypedValue.COMPLEX_UNIT_DIP, plan.countDp)
        // 标题行与内容区间距：overview_rows 顶部 padding = headerGap；内容区左右不加额外 padding。
        // widget_content 四边 padding 均为 plan 的同一 outerPad（上/下/左/右相等）；条目不足一屏时底部留白为富余空间。
        rv.setViewPadding(
            R.id.overview_rows,
            0,
            dp(context, if (hasHeader) plan.headerGapDp else 0),
            0,
            0,
        )
        rv.setContentDescription(
            R.id.widget_root,
            overviewDescription(candidates, itemStates, total, request.nowMs),
        )

        if (candidates.isEmpty()) {
            rv.setViewVisibility(R.id.overview_rows, View.GONE)
            rv.removeAllViews(R.id.overview_rows)
            bindStateBlock(
                rv = rv,
                request = request,
                display = if (unconfigured) WidgetDisplayState.Unconfigured else WidgetDisplayState.NoData,
                micro = false,
            )
            return rv
        }
        rv.setViewVisibility(R.id.state_block, View.GONE)
        rv.setViewVisibility(R.id.overview_rows, View.VISIBLE)
        rv.removeAllViews(R.id.overview_rows)
        // 首行顶部留外边距、各行行距与列距：行距用每行顶部 padding（首行 0，此时由 overview_rows 顶部的 headerGap 承担，
        // 无表头的窄 1×1 形态首行顶部 = outerPad 的一半与外边距协调）；列距用相邻列之间的固定宽 gap 占位，
        // 条目自身 padding 全 0 —— 同列条目 View 宽严格相等，首列贴内容区左缘、末列贴右缘。
        val colGapDp = plan.columnGapDp
        val firstRowGapDp = if (hasHeader) 0 else plan.rowGapDp / 2
        val rows = candidates.chunked(plan.columns)
        rows.forEachIndexed { rowIndex, rowItems ->
            val row = RemoteViews(context.packageName, R.layout.widget_overview_row)
            row.setViewPadding(
                R.id.overview_row_root,
                0,
                dp(context, if (rowIndex == 0) firstRowGapDp else plan.rowGapDp),
                0,
                0,
            )
            rowItems.forEachIndexed { colIndex, credential ->
                if (colIndex > 0 && colGapDp > 0) {
                    val gap = RemoteViews(context.packageName, R.layout.widget_overview_gap)
                    gap.setViewPadding(R.id.overview_gap, dp(context, colGapDp), 0, 0, 0)
                    row.addView(R.id.overview_row_root, gap)
                }
                row.addView(
                    R.id.overview_row_root,
                    buildOverviewItem(
                        request = request,
                        plan = plan,
                        credential = credential,
                        state = itemStates.getValue(credential.id),
                    ),
                )
            }
            // 不满一行的最后一行：补空列占位（0dp + weight=1，无 padding），使已有条目列宽与其他行一致。
            repeat(plan.columns - rowItems.size) { index ->
                if (colGapDp > 0 && (rowItems.size + index) > 0) {
                    val gap = RemoteViews(context.packageName, R.layout.widget_overview_gap)
                    gap.setViewPadding(R.id.overview_gap, dp(context, colGapDp), 0, 0, 0)
                    row.addView(R.id.overview_row_root, gap)
                }
                val placeholder = RemoteViews(context.packageName, R.layout.widget_overview_spacer)
                row.addView(R.id.overview_row_root, placeholder)
            }
            rv.addView(R.id.overview_rows, row)
        }
        return rv
    }

    private fun buildOverviewItem(
        request: WidgetRenderRequest,
        plan: OverviewPlan,
        credential: WidgetSnapshotCredential,
        state: WidgetDisplayState,
    ): RemoteViews {
        val context = request.context
        val theme = request.theme
        val itemLayout = when (plan.mode) {
            OverviewMode.Room -> R.layout.widget_overview_item_room
            OverviewMode.Compact -> R.layout.widget_overview_item_compact
            OverviewMode.Micro -> R.layout.widget_overview_item_micro
        }
        val item = RemoteViews(context.packageName, itemLayout)
        // 第三轮反馈：总览每个条目统一高度——同行并排、上下行、左右列条目等高（周期/余额/数值/状态混排一致）。
        // 条目最小高 = plan.itemHeightDp（原子项高度/刻度估算），顶部行最小高 = plan.topRowDp，
        // 让 logo/别名/右侧文本在所有条目内同一高度框垂直居中，周期项刻度起点对齐。
        item.setInt(R.id.overview_item_root, "setMinimumHeight", dpCeil(context, plan.itemHeightDp))
        item.setInt(R.id.item_top, "setMinimumHeight", dpCeil(context, plan.topRowDp))
        item.setOnClickPendingIntent(
            R.id.overview_item_root,
            WidgetPendingIntents.openCredential(context, credential.id),
        )
        bindLogo(item, request, credential.providerId, plan.logoDp.toFloat(), show = true, logoId = R.id.item_logo)
        item.setTextViewText(R.id.item_alias, credential.name)
        item.setTextColor(R.id.item_alias, theme.ink)
        item.setTextViewTextSize(R.id.item_alias, TypedValue.COMPLEX_UNIT_DIP, plan.aliasDp)
        val dim = WidgetStateResolver.overviewItemDimmed(state)
        item.setFloat(R.id.overview_item_root, "setAlpha", if (dim) 0.55f else 1f)
        // 右侧文本（余额/数值/状态）限制最大宽度并省略号收尾，避免长金额把别名挤成 0 宽或越出条目被裁切。
        val itemWidthDp = WidgetSizePolicy.overviewItemWidthDp(plan, request.widthDp)
        val rightMaxDp = (itemWidthDp * 0.56f).coerceAtLeast(20f).toInt()
        item.setInt(R.id.right_text, "setMaxWidth", dp(context, rightMaxDp))

        fun showRightText(text: String, color: Int, asMessage: Boolean) {
            item.setViewVisibility(R.id.right_text, View.VISIBLE)
            item.setTextViewText(R.id.right_text, text)
            item.setTextColor(R.id.right_text, color)
            val size = if (asMessage) minOf(plan.rightDp, 11f) else plan.rightDp
            item.setTextViewTextSize(R.id.right_text, TypedValue.COMPLEX_UNIT_DIP, size)
            item.setViewVisibility(R.id.item_cells, View.GONE)
        }

        when (state) {
            WidgetDisplayState.AuthFailed -> showRightText("需重新登录", theme.critical, true)
            WidgetDisplayState.Disabled -> showRightText("已停用", theme.muted, true)
            WidgetDisplayState.NoData -> showRightText("暂无数据", theme.muted, true)
            WidgetDisplayState.NoMetrics -> showRightText("暂无可用指标", theme.muted, true)
            WidgetDisplayState.Unconfigured -> showRightText("点击选择凭证", theme.muted, true)
            else -> when (credential.contentKind) {
                WidgetCredentialContentKind.Balance -> showRightText(credential.balance?.display ?: "—", theme.ink, false)
                WidgetCredentialContentKind.Values -> {
                    val first = credential.values.firstOrNull()
                    showRightText(first?.value ?: "—", theme.muted, false)
                }
                WidgetCredentialContentKind.Windows -> {
                    // 条目内多周期从左到右固定按规范顺序 5h → 周 → 月 → 加油 → 自定义。
                    // 单行兜底（Micro / 极端超矮）每项只展示主周期（第 1 个）带 12 段刻度；其余形态最多 3 个周期格。
                    val limit = if (plan.mode == OverviewMode.Micro) 1 else WidgetSizePolicy.OVERVIEW_CELLS
                    // 单行兜底形态只有主周期 1 格，格宽按整行条目宽计算（不再扣 3 格的 marginStart）。
                    val metrics = WidgetSizePolicy.sortedByPeriod(credential.metrics).take(limit)
                    if (metrics.isEmpty()) {
                        showRightText("—", theme.muted, false)
                    } else {
                        item.setViewVisibility(R.id.right_text, View.GONE)
                        item.setViewVisibility(R.id.item_cells, View.VISIBLE)
                        item.removeAllViews(R.id.item_cells)
                        if (plan.mode != OverviewMode.Micro) {
                            item.setViewPadding(R.id.item_cells, 0, dp(context, plan.cellsTopGapDp), 0, 0)
                        }
                        val cellWidth = if (plan.mode == OverviewMode.Micro) {
                            WidgetSizePolicy.overviewItemWidthDp(plan, request.widthDp)
                        } else {
                            WidgetSizePolicy.overviewCellWidthDp(plan, request.widthDp, metrics.size)
                        }
                        metrics.forEach { metric ->
                            val tone = WidgetTonePolicy.of(metric.severity, dim)
                            item.addView(
                                R.id.item_cells,
                                buildOverviewCell(request, metric, tone, plan, cellWidth),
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

    /** 总览条目内的单个周期小格：周期图标 + 百分比 + 12 段刻度（亮格=已用，告警色规则一致）。 */
    private fun buildOverviewCell(
        request: WidgetRenderRequest,
        metric: WidgetMetricData,
        tone: WidgetTone,
        plan: OverviewPlan,
        cellWidthDp: Float,
    ): RemoteViews {
        val theme = request.theme
        val layout = if (plan.mode == OverviewMode.Room) {
            R.layout.widget_overview_cell_room
        } else {
            R.layout.widget_overview_cell_compact
        }
        val cell = RemoteViews(request.context.packageName, layout)
        bindPeriod(
            rv = cell,
            iconId = R.id.cell_icon,
            labelId = null,
            metric = metric,
            iconColor = theme.muted,
            labelColor = theme.muted,
        )
        // 窄小格（Compact 且列数较多）放不下「图标 + 百分比」时省略图标，百分比数字完整保留。
        val cellNeeds = WidgetSizePolicy.OVERVIEW_CELL_ICON_DP + 2f + 2.35f * plan.pctDp
        if (plan.mode == OverviewMode.Micro || cellWidthDp < cellNeeds) {
            cell.setViewVisibility(R.id.cell_icon, View.GONE)
        }
        cell.setTextViewText(R.id.cell_pct, percentText(metric))
        cell.setTextColor(R.id.cell_pct, WidgetTonePolicy.textColor(theme, tone))
        cell.setTextViewTextSize(R.id.cell_pct, TypedValue.COMPLEX_UNIT_DIP, plan.pctDp)
        // 刻度高度由 plan 统一给出（Room 4dp / Compact 3dp / 单行兜底 3dp 或 2dp），估算与绘制一致。
        val barHeight = plan.barHeightDp
        val barGap = if (plan.mode == OverviewMode.Room) {
            WidgetSizePolicy.OVERVIEW_ROOM_BAR_GAP_DP
        } else {
            WidgetSizePolicy.OVERVIEW_COMPACT_BAR_GAP_DP
        }
        val bar = WidgetBitmapFactory.dots(
            context = request.context,
            percent = metric.percent,
            litColor = WidgetTonePolicy.fillColor(theme, tone),
            trackColor = theme.track,
            surfaceColor = theme.surface,
            cells = WidgetSizePolicy.OVERVIEW_BAR_CELLS,
            heightDp = barHeight,
            widthDp = cellWidthDp,
            gapDp = barGap,
            allowPartial = tone != WidgetTone.Unavailable,
        )
        cell.setImageViewBitmap(R.id.cell_bar, bar)
        cell.setContentDescription(R.id.cell_bar, dotsDescription(metric.percent, WidgetSizePolicy.OVERVIEW_BAR_CELLS))
        return cell
    }

    private fun overviewCandidates(request: WidgetRenderRequest): List<WidgetSnapshotCredential> {
        val config = request.config
        val selected = when (config.overviewSource) {
            WidgetOverviewSource.AllEnabled -> request.snapshot.credentials.filter { it.isEnabled }
            WidgetOverviewSource.Manual -> {
                val byId = request.snapshot.credentials.associateBy { it.id }
                // 手动选择的凭证即使已停用也展示（显示「已停用」），不隐藏。
                config.limitedOverviewCredentialIds.mapNotNull { byId[it.toString()] }
            }
        }
        return selected.sortedWith(compareBy({ it.riskScore }, { it.sortOrder }))
    }

    // ------------------------------------------------------------------ shared bindings

    private fun bindLogo(
        rv: RemoteViews,
        request: WidgetRenderRequest,
        providerId: String?,
        sizeDp: Float,
        show: Boolean,
        logoId: Int = R.id.logo,
    ) {
        if (!show || providerId.isNullOrBlank()) {
            rv.setViewVisibility(logoId, View.GONE)
            return
        }
        val bitmap = WidgetBitmapFactory.logoPlate(
            context = request.context,
            providerId = providerId,
            sizeDp = sizeDp,
            plateColor = request.theme.logoPlate,
            borderColor = request.theme.logoPlateBorder,
        )
        rv.setViewVisibility(logoId, View.VISIBLE)
        rv.setImageViewBitmap(logoId, bitmap)
        rv.setContentDescription(logoId, "供应商图标")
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

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    /** dp（浮点）向上取整为 px：最小高度不得向下取整，避免估算与实际差 1px 造成条目参差。 */
    private fun dpCeil(context: Context, valueDp: Float): Int =
        ceil(valueDp * context.resources.displayMetrics.density - 0.001f).toInt().coerceAtLeast(1)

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
        fontScale: Float,
        nowMs: Long,
        heightDp: Int = tier.designHeightDp,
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
                    val maxMetrics = WidgetSizePolicy.credentialMaxMetrics(tier, fontScale, heightDp)
                    WidgetSizePolicy.sortedByPeriod(credential.metrics).take(maxMetrics).forEach { metric ->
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
            WidgetCredentialContentKind.Windows -> WidgetSizePolicy.sortedByPeriod(credential.metrics).take(3).forEach { metric ->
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
}
