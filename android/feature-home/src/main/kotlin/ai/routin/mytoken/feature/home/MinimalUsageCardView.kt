package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenSurface
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.MyTokenVisualPolicy
import ai.routin.mytoken.core.ui.ProviderLogoPlate
import ai.routin.mytoken.core.ui.myTokenPressScale
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.usage.RefreshStatus
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.time.Instant

/** 极简卡尺寸：整卡最小高 52dp、四角 16dp、视觉左内距 12dp / 右内距 14dp。 */
internal object MinimalUsageCardMetrics {
    val cardMinHeight = 52.dp
    val cardCornerRadius = 16.dp

    /**
     * 行起点 2dp + 44dp logo 触控位内 24dp 头像居中的 10dp 留白 = 视觉左内边距 12dp。
     * 这样 logo 触控区仍有 44×52dp，又不会把头像或别名推离样式稿位置。
     */
    val cardStartPadding = 2.dp
    val cardEndPadding = 14.dp
    val logoButtonWidth = 44.dp
    val avatarSize = 24.dp
    val avatarShapeRadius = 7.dp
    val logoSpinnerSize = 28.dp
    val logoSpinnerStrokeWidth = 2.dp
    val failureBadgeSize = 11.dp
    val failureBadgeBorder = 2.dp

    val columnWidth = 52.dp
    val columnSpacing = 10.dp

    /** 仅 4 列（New API）在 360dp 窄屏启用，避免把两行别名压到 2–3 个字符；2/3 列始终 10dp。 */
    val columnSpacingDense = 4.dp
    val columnHeadMinHeight = 12.dp
    val columnHeadGap = 2.dp
    val columnStackGap = 3.dp
    val barHeight = 5.dp

    val leftRightGap = 8.dp
    val balanceGap = 6.dp
    val balanceStackGap = 1.dp

    /** 余额型左侧别名与右侧余额的宽度配比：右 59.2%（weight 1 : 1.45）。 */
    const val balanceRightWeight = 1.45f

    /** 骨架占位两列，与真实双列同宽。 */
    const val skeletonColumnCount = 2
}

/** 极简卡字体统一来自 core-ui 的 [MyTokenType] token，不在 feature 内联字号。 */

/**
 * 极简单行卡（第三档密度，按 2026-12-27 确认样式稿改版）：
 * 一行从左到右 = 供应商 logo（点击刷新，刷新中环形进度 / 失败红点重试）→ 两行别名 →
 * 右对齐用量区（周期列 52dp 等长 12 段刻度条，或余额大字 + 构成）。
 * 不显示独立刷新按钮、状态圆点与百分比数字；聚合型行尾余额已移除。
 */
@Composable
internal fun MinimalUsageCard(
    card: CredentialCardUi,
    onOpen: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    flat: Boolean = false,
    now: Instant = Instant.now(),
) {
    val interactionSource = remember { MutableInteractionSource() }
    val health = usageCardHealth(card)
    val showsSkeleton = health == UsageCardHealth.Loading &&
        card.snapshot?.metrics.isNullOrEmpty()
    val hasFailure = card.error != null || card.status == RefreshStatus.Failed
    val content = MinimalUsageCardPresentation.content(
        providerId = card.credential.providerId,
        metadata = card.credential.metadata,
        metrics = card.snapshot?.metrics.orEmpty(),
        now = now,
    )
    val providerName = ProviderCatalog.displayName(card.credential.providerId)
    val isEmptyWindows = content is MinimalCardContent.Windows && content.columns.isEmpty()
    // 极简空态：Ready 且无快照/无指标时显示「暂无用量数据」而不是「正常」。
    val statusText = if (isEmptyWindows && health == UsageCardHealth.Normal) {
        "暂无用量数据"
    } else {
        usageCardStatusText(health)
    }
    val emptyVisualText = when {
        !isEmptyWindows -> statusText
        health == UsageCardHealth.Normal || card.snapshot != null -> "暂无用量数据"
        else -> statusText
    }
    val description = MinimalUsageCardPresentation.cardDescription(
        name = card.credential.name,
        providerName = providerName,
        statusText = statusText,
        content = content,
    )
    val press = if (flat) {
        Modifier
    } else {
        Modifier.myTokenPressScale(interactionSource, pressedScale = 0.99f)
    }

    MyTokenSurface(
        modifier = modifier
            .fillMaxWidth()
            .then(press)
            .semantics { contentDescription = description }
            .testTag("credential_card_${card.credential.id}")
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onOpen,
            ),
        surfaceRole = if (flat) {
            MyTokenVisualPolicy.SurfaceRole.Card
        } else {
            MyTokenVisualPolicy.SurfaceRole.FloatingCard
        },
        shape = RoundedCornerShape(MinimalUsageCardMetrics.cardCornerRadius),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MinimalUsageCardMetrics.cardMinHeight)
                .padding(
                    start = MinimalUsageCardMetrics.cardStartPadding,
                    end = MinimalUsageCardMetrics.cardEndPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MinimalLeftCluster(
                card = card,
                hasFailure = hasFailure,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(MinimalUsageCardMetrics.leftRightGap))
            when {
                showsSkeleton -> MinimalSkeleton()
                content is MinimalCardContent.Balance -> MinimalBalanceRow(
                    balance = content.balance,
                    modifier = Modifier.weight(MinimalUsageCardMetrics.balanceRightWeight),
                )

                isEmptyWindows -> MinimalStatusText(text = emptyVisualText)
                content is MinimalCardContent.Windows -> MinimalWindowColumnsRow(
                    columns = content.columns,
                )
            }
        }
    }
}

@Composable
private fun MinimalLeftCluster(
    card: CredentialCardUi,
    hasFailure: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MinimalLogoButton(
            card = card,
            hasFailure = hasFailure,
            onRefresh = onRefresh,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .clearAndSetSemantics { },
        ) {
            Text(
                text = card.credential.name,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("credential_name_${card.credential.id}"),
                style = MyTokenType.minimalAlias,
                color = MyTokenThemeTokens.colors.ink,
                // 两行自然折行（360dp / 大字体不截成 2–3 字），仍超长才省略号。
                maxLines = 2,
                softWrap = true,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MinimalLogoButton(
    card: CredentialCardUi,
    hasFailure: Boolean,
    onRefresh: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val credential = card.credential
    val enabled = card.status != RefreshStatus.Loading &&
        card.status != RefreshStatus.Disabled &&
        credential.isEnabled
    val loading = card.status == RefreshStatus.Loading
    val description = MinimalUsageCardPresentation.logoRefreshDescription(
        name = credential.name,
        status = card.status,
        isEnabled = credential.isEnabled,
        hasError = hasFailure,
    )
    val avatar = @Composable {
        Box(Modifier.size(MinimalUsageCardMetrics.avatarSize)) {
            ProviderLogoPlate(
                painter = painterResource(ProviderCatalog.logoRes(credential.providerId)),
                contentDescription = null,
                size = MinimalUsageCardMetrics.avatarSize,
                shape = RoundedCornerShape(MinimalUsageCardMetrics.avatarShapeRadius),
                contentPadding = 3.dp,
                modifier = Modifier.testTag("credential_avatar_${credential.id}"),
            )
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(MinimalUsageCardMetrics.logoSpinnerSize)
                        .align(Alignment.Center)
                        .clearAndSetSemantics {
                            testTag = "minimal_logo_spinner_${credential.id}"
                        },
                    color = colors.warningFill,
                    strokeWidth = MinimalUsageCardMetrics.logoSpinnerStrokeWidth,
                )
            }
            if (hasFailure) {
                MinimalFailureBadge(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 4.dp, y = (-4).dp)
                        .clearAndSetSemantics {
                            testTag = "minimal_logo_failure_badge_${credential.id}"
                        },
                )
            }
        }
    }
    Box(
        modifier = Modifier
            .size(
                width = MinimalUsageCardMetrics.logoButtonWidth,
                height = MinimalUsageCardMetrics.cardMinHeight,
            )
            .testTag("minimal_logo_${credential.id}")
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onRefresh),
        contentAlignment = Alignment.Center,
    ) {
        avatar()
    }
}

@Composable
private fun MinimalFailureBadge(modifier: Modifier = Modifier) {
    val colors = MyTokenThemeTokens.colors
    Box(
        modifier = modifier
            .size(MinimalUsageCardMetrics.failureBadgeSize)
            .clip(CircleShape)
            .background(colors.criticalFill)
            .border(MinimalUsageCardMetrics.failureBadgeBorder, colors.surface, CircleShape),
    )
}

@Composable
private fun MinimalSkeleton() {
    val colors = MyTokenThemeTokens.colors
    Row(
        modifier = Modifier
            .height(16.dp)
            .clearAndSetSemantics { testTag = "minimal_card_skeleton" },
        horizontalArrangement = Arrangement.spacedBy(MinimalUsageCardMetrics.columnSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(MinimalUsageCardMetrics.skeletonColumnCount) { index ->
            Column(
                modifier = Modifier.width(MinimalUsageCardMetrics.columnWidth),
                verticalArrangement = Arrangement.spacedBy(MinimalUsageCardMetrics.columnStackGap),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.45f)
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.track),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(if (index == 0) 0.9f else 0.65f)
                        .height(MinimalUsageCardMetrics.barHeight)
                        .clip(RoundedCornerShape(2.5.dp))
                        .background(colors.track),
                )
            }
        }
    }
}

@Composable
private fun MinimalStatusText(text: String) {
    Box(modifier = Modifier.clearAndSetSemantics { }) {
        Text(
            text = text,
            modifier = Modifier.testTag("minimal_status_text"),
            style = MyTokenType.caption,
            color = MyTokenThemeTokens.colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MinimalWindowColumnsRow(
    columns: List<MinimalColumn>,
) {
    val spacing = if (columns.size >= 4) {
        MinimalUsageCardMetrics.columnSpacingDense
    } else {
        MinimalUsageCardMetrics.columnSpacing
    }
    Row(
        modifier = Modifier
            // 展示文本已汇总进卡片总述；清除子语义避免 TalkBack 重复朗读。
            .clearAndSetSemantics { testTag = "minimal_usage_columns" },
        // 列顶对齐：不同周期标签字形行高略有差异，中心对齐会让各列刻度条错位。
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(spacing),
    ) {
        columns.forEach { column ->
            MinimalWindowColumn(
                column = column,
                modifier = Modifier.width(MinimalUsageCardMetrics.columnWidth),
            )
        }
    }
}

@Composable
private fun MinimalWindowColumn(
    column: MinimalColumn,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val measurer = rememberTextMeasurer()
    val isProgress = column.presentation == UsageMetricPresentation.Progress
    if (isProgress) {
        Column(
            modifier = modifier.testTag("minimal_column_${column.id}"),
            verticalArrangement = Arrangement.spacedBy(MinimalUsageCardMetrics.columnStackGap),
        ) {
            MinimalColumnHead(column = column)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MinimalUsageCardMetrics.barHeight)
                    .testTag("minimal_bar_${column.id}"),
            ) {
                // 与简洁 / 完整档同一 12 段刻度绘制逻辑与主题强调色 / 轨道色 token。
                UsageSegmentMeter(
                    percent = progressPercent(column.metric),
                    tone = CompactUsageCardPresentation.tone(column.metric),
                    modifier = Modifier.fillMaxWidth(),
                    height = MinimalUsageCardMetrics.barHeight,
                    framed = false,
                )
            }
        }
    } else {
        val labelStyle = MyTokenType.minimalColumnLabel
        val valueStyle = MyTokenType.minimalColumnValue
        val valueText = column.valueText ?: "—"
        BoxWithConstraints(
            modifier = modifier.testTag("minimal_column_${column.id}"),
        ) {
            val availablePx = constraints.maxWidth
            val density = LocalDensity.current
            val labelWidth = remember(column.title, labelStyle, measurer, density) {
                measurer.singleLineWidth(column.title, labelStyle)
            }
            val valueWidth = remember(valueText, valueStyle, measurer, density) {
                measurer.singleLineWidth(valueText, valueStyle)
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(MinimalUsageCardMetrics.columnStackGap),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = MinimalUsageCardMetrics.columnHeadMinHeight),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = column.title,
                        modifier = Modifier.testTag("minimal_label_${column.id}"),
                        style = fitSingleLineStyle(labelStyle, labelWidth, availablePx),
                        color = colors.muted,
                        maxLines = 1,
                    )
                }
                Text(
                    text = valueText,
                    modifier = Modifier.testTag("minimal_value_${column.id}"),
                    style = fitSingleLineStyle(valueStyle, valueWidth, availablePx),
                    color = colors.ink,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MinimalColumnHead(column: MinimalColumn) {
    val colors = MyTokenThemeTokens.colors
    val measurer = rememberTextMeasurer()
    val labelStyle = MyTokenType.minimalColumnLabel
    val resetStyle = MyTokenType.minimalColumnReset
    val resetText = column.resetText
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val availablePx = constraints.maxWidth
        val density = LocalDensity.current
        val gapPx = with(density) {
            MinimalUsageCardMetrics.columnHeadGap.roundToPx()
        }
        val labelWidth = remember(column.title, labelStyle, measurer, density) {
            measurer.singleLineWidth(column.title, labelStyle)
        }
        val resetWidth = remember(resetText, resetStyle, measurer, density) {
            resetText?.let { measurer.singleLineWidth(it, resetStyle) } ?: 0
        }
        // 所有周期列使用同一行高（取标签 / 倒计时基准字形的实际行高，随系统字体缩放），
        // 即使某列倒计时被等比收缩，刻度条也不会上下错位。
        val headHeightPx = remember(density, measurer) {
            val labelHeight = measurer.measure(
                AnnotatedString("周"),
                labelStyle,
                maxLines = 1,
                softWrap = false,
            ).size.height
            val resetHeight = measurer.measure(
                AnnotatedString("剩 0d00h"),
                resetStyle,
                maxLines = 1,
                softWrap = false,
            ).size.height
            maxOf(
                labelHeight,
                resetHeight,
                with(density) { MinimalUsageCardMetrics.columnHeadMinHeight.roundToPx() },
            )
        }
        val contentBudgetPx = (availablePx - gapPx).coerceAtLeast(0)
        val rawContentPx = labelWidth + resetWidth
        val scale = if (resetText != null && resetWidth > 0 && rawContentPx > contentBudgetPx) {
            (contentBudgetPx * 0.94f) / rawContentPx.toFloat()
        } else {
            1f
        }
        // 窄屏或大字体下标签 + 倒计时若需缩到 72% 以下才能同排，则隐藏倒计时保周期标签可读。
        val showReset = resetText != null && resetWidth > 0 &&
            (rawContentPx <= contentBudgetPx || scale >= 0.72f)
        val fittedLabelStyle = scaledTextStyle(labelStyle, if (showReset) scale else 1f)
        val fittedResetStyle = scaledTextStyle(resetStyle, scale)
        // 用 Box 两端对齐而不是 Row 权重：两个 Text 都拿到完整的 52dp 约束，
        // 缩放后的标签 + 倒计时不会因 Row 逐项扣减剩余宽度而被裁切。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(with(density) { headHeightPx.toDp() }),
        ) {
            Text(
                text = column.title,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .testTag("minimal_label_${column.id}"),
                style = fittedLabelStyle,
                color = colors.muted,
                maxLines = 1,
                softWrap = false,
            )
            if (showReset) {
                Text(
                    text = resetText,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .testTag("minimal_reset_${column.id}"),
                    style = fittedResetStyle,
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

private fun TextMeasurer.singleLineWidth(text: String, style: TextStyle): Int =
    measure(
        text = AnnotatedString(text),
        style = style,
        maxLines = 1,
        softWrap = false,
    ).size.width

private fun scaledTextStyle(base: TextStyle, ratio: Float): TextStyle {
    if (ratio >= 0.999f) return base
    val fontSize = (base.fontSize.value * ratio).coerceAtLeast(4f)
    val lineHeight = (base.lineHeight.value * ratio).coerceAtLeast(fontSize * 1.15f)
    return base.copy(fontSize = fontSize.sp, lineHeight = lineHeight.sp)
}

/** 单行文字放不下时按可用宽度等比缩小字号（下限 8sp），保证不截断、不溢出。 */
private fun fitSingleLineStyle(
    base: TextStyle,
    measuredWidthPx: Int,
    availablePx: Int,
): TextStyle {
    if (measuredWidthPx <= 0 || availablePx <= 0 || measuredWidthPx <= availablePx) return base
    val ratio = (availablePx * 0.98f) / measuredWidthPx.toFloat()
    val fontSize = (base.fontSize.value * ratio).coerceAtLeast(8f)
    val lineHeight = (base.lineHeight.value * ratio).coerceAtLeast(fontSize * 1.15f)
    return base.copy(fontSize = fontSize.sp, lineHeight = lineHeight.sp)
}

@Composable
private fun MinimalBalanceRow(
    balance: MinimalBalance,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val measurer = rememberTextMeasurer()
    val amountStyle = MyTokenType.minimalBalanceAmount
    val compStyle = MyTokenType.minimalBalanceComposition
    val composition = balance.compositionText
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            // 余额大字与构成已进入卡片总述，清除子语义避免重复朗读。
            .clearAndSetSemantics { testTag = "minimal_balance_row" },
        contentAlignment = Alignment.CenterEnd,
    ) {
        val availablePx = constraints.maxWidth
        val density = LocalDensity.current
        val gapPx = with(density) {
            MinimalUsageCardMetrics.balanceGap.roundToPx()
        }
        val amountWidth = remember(balance.amountText, amountStyle, measurer, density) {
            measurer.measure(
                AnnotatedString(balance.amountText),
                amountStyle,
                maxLines = 1,
            ).size.width
        }
        val compositionWidth = remember(composition, compStyle, measurer, density) {
            composition?.let {
                measurer.measure(
                    AnnotatedString(it),
                    compStyle,
                    maxLines = 1,
                ).size.width
            } ?: 0
        }
        val fittedAmountStyle = fitSingleLineStyle(amountStyle, amountWidth, availablePx)
        val fitsOneRow = composition == null || amountWidth + gapPx + compositionWidth <= availablePx
        if (fitsOneRow) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MinimalBalanceAmount(balance = balance, style = fittedAmountStyle)
                if (composition != null) {
                    Spacer(modifier = Modifier.width(MinimalUsageCardMetrics.balanceGap))
                    Text(
                        text = composition,
                        modifier = Modifier.testTag("minimal_balance_composition"),
                        style = compStyle,
                        color = colors.muted,
                        maxLines = 1,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(
                    MinimalUsageCardMetrics.balanceStackGap,
                ),
            ) {
                MinimalBalanceAmount(balance = balance, style = fittedAmountStyle)
                Text(
                    text = composition,
                    modifier = Modifier.testTag("minimal_balance_composition"),
                    style = compStyle,
                    color = colors.muted,
                    softWrap = true,
                )
            }
        }
    }
}

@Composable
private fun MinimalBalanceAmount(
    balance: MinimalBalance,
    style: TextStyle,
) {
    val colors = MyTokenThemeTokens.colors
    val parts = splitBalanceAmount(balance.amountText)
    val markSpan = SpanStyle(
        fontSize = 0.6.em,
        fontWeight = FontWeight(650),
        color = colors.muted,
    )
    Text(
        text = buildAnnotatedString {
            if (parts.prefix.isNotEmpty()) {
                withStyle(markSpan) { append(parts.prefix) }
            }
            append(parts.core)
            if (parts.suffix.isNotEmpty()) {
                append(" ")
                withStyle(markSpan) { append(parts.suffix) }
            }
        },
        modifier = Modifier
            .currencyValueSemantics(balance.value, balance.currencyCode)
            .testTag("minimal_balance_amount"),
        style = style,
        color = colors.ink,
        maxLines = 1,
    )
}
