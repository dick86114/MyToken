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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.time.Instant

/** 极简卡尺寸：整卡最小高 52dp、四角 16dp、视觉左内距 12dp / 右内距 14dp。 */
internal object MinimalUsageCardMetrics {
    val cardMinHeight = 52.dp
    val cardCornerRadius = 16.dp

    /**
     * logo 触控区从卡片行起点开始占 44×52dp，内部头像与环形进度整体右移 2dp：
     * 视觉左内边距 = 2dp 偏移 + (44 - 24) / 2 = 12dp；头像视觉右缘到别名起点正好 8dp。
     * 这样既保留 44dp 触控宽度，配合 4 列窄屏 46dp 等宽列 + 4dp 密列距，别名槽仍保留
     * 66dp 可读宽度，而不是把左区挤到卡片边缘。
     */
    val cardStartPadding = 0.dp
    val cardEndPadding = 14.dp
    val logoButtonWidth = 44.dp
    val logoContentOffset = 2.dp
    val avatarSize = 24.dp
    val avatarShapeRadius = 7.dp
    val logoSpinnerSize = 28.dp
    val logoSpinnerStrokeWidth = 2.dp
    val failureBadgeSize = 11.dp
    val failureBadgeBorder = 2.dp

    val columnWidth = 52.dp
    val columnSpacing = 10.dp

    /**
     * 仅 4 列（New API）在窄屏启用：列距收紧到 4dp，列宽按可用宽度在 46–52dp 间等长自适应
     * （360dp 时 4 列均 46dp，为别名留出 66dp 槽；411dp/宽屏仍 52dp）。2/3 列始终 52dp/10dp。
     */
    val columnSpacingDense = 4.dp
    val columnWidthDenseNarrow = 46.dp
    val denseAliasMinSlot = 66.dp
    val columnHeadMinHeight = 12.dp
    val columnHeadGap = 2.dp
    val columnHeadStackGap = 1.dp
    val columnStackGap = 3.dp
    val barHeight = 5.dp

    /** 左区与右用量区最小间距：2/3 列及余额卡 10dp，4 列密排卡片 8dp（满足 ≥8dp 红线）。 */
    val leftRightGap = 10.dp
    val leftRightGapDense = 8.dp
    val balanceGap = 6.dp
    val balanceStackGap = 1.dp

    /**
     * 别名在极窄 4 列 / 大字体下的可读字号下限（物理 dp）：4 列 360dp 配合 46dp 列宽/66dp 槽，
     * 常用长英文词（DeepSeek / OpenCode / OpenDesign）与混合名在 ≥10dp 仍整词完整。
     */
    const val aliasMinPhysicalFontDp = 10f
    const val aliasMinLineChars = 3
    const val aliasMinPureChineseChars = 6
    const val aliasMinMixedChineseChars = 3

    /** 倒计时单行收缩下限（sp，按系统缩放前）；大字体下优先换行而非隐藏。 */
    const val columnResetMinFontSp = 6f

    /** 骨架占位两列，与真实双列同宽。 */
    const val skeletonColumnCount = 2
}

/** 极简卡字体统一来自 core-ui 的 [MyTokenType] token，不在 feature 内联字号。 */

private fun logoSummaryHint(
    isEnabled: Boolean,
    status: RefreshStatus,
    hasFailure: Boolean,
): String? = when {
    !isEnabled || status == RefreshStatus.Disabled -> "logo 已停用"
    status == RefreshStatus.Loading -> "正在刷新，请稍候"
    hasFailure || status == RefreshStatus.Failed -> "点 logo 重试"
    else -> "点 logo 刷新"
}

/**
 * 极简单行卡（第三档密度，按 2026-12-27 确认样式稿改版）：
 * 一行从左到右 = 供应商 logo（点击刷新，刷新中环形进度 / 失败红点重试）→ 两行别名 →
 * 右对齐用量区（周期列 52dp 等长 12 段刻度条，360dp 4 列为 46dp，或余额大字 + 构成）。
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
        logoHint = logoSummaryHint(
            isEnabled = card.credential.isEnabled,
            status = card.status,
            hasFailure = hasFailure,
        ),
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
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val density = LocalDensity.current
            val contentWidthPx = constraints.maxWidth -
                with(density) {
                    MinimalUsageCardMetrics.cardStartPadding.roundToPx() +
                        MinimalUsageCardMetrics.cardEndPadding.roundToPx()
                }
            val denseColumnCount = if (
                content is MinimalCardContent.Windows && content.columns.size >= 4
            ) {
                content.columns.size
            } else {
                0
            }
            val isDenseColumns = denseColumnCount >= 4
            val rightGap = if (isDenseColumns) {
                MinimalUsageCardMetrics.leftRightGapDense
            } else {
                MinimalUsageCardMetrics.leftRightGap
            }
            val windowColumnWidth = if (isDenseColumns) {
                val columnCount = denseColumnCount
                val columnSpacingPx = with(density) {
                    MinimalUsageCardMetrics.columnSpacingDense.roundToPx() * (columnCount - 1)
                }
                val minSlotPx = with(density) {
                    MinimalUsageCardMetrics.denseAliasMinSlot.roundToPx()
                }
                val logoPx = with(density) {
                    MinimalUsageCardMetrics.logoButtonWidth.roundToPx()
                }
                val gapPx = with(density) { rightGap.roundToPx() }
                val maxColumnPx = with(density) {
                    MinimalUsageCardMetrics.columnWidth.roundToPx()
                }
                val minColumnPx = with(density) {
                    MinimalUsageCardMetrics.columnWidthDenseNarrow.roundToPx()
                }
                val usableForColumns = contentWidthPx - gapPx - logoPx - minSlotPx - columnSpacingPx
                val computed = (usableForColumns / columnCount).coerceIn(minColumnPx, maxColumnPx)
                with(density) { computed.toDp() }
            } else {
                MinimalUsageCardMetrics.columnWidth
            }
            val balanceLayout = if (!showsSkeleton && content is MinimalCardContent.Balance) {
                val measurer = rememberTextMeasurer()
                val aliasStyle = MyTokenType.minimalAlias
                val amountStyle = MyTokenType.minimalBalanceAmount
                val compositionStyle = MyTokenType.minimalBalanceComposition
                val name = card.credential.name
                val amountText = content.balance.amountText
                val composition = content.balance.compositionText
                val aliasMinWidthPx = remember(name, aliasStyle, measurer, density) {
                    measurer.minimalAliasMinWidthPx(name, aliasStyle, density)
                }
                val amountWidthPx = remember(amountText, amountStyle, measurer, density) {
                    measurer.singleLineWidth(amountText, amountStyle)
                }
                val compositionWidthPx = remember(composition, compositionStyle, measurer, density) {
                    composition?.let {
                        measurer.singleLineWidth(it, compositionStyle)
                    } ?: 0
                }
                remember(
                    content.balance,
                    contentWidthPx,
                    rightGap,
                    aliasMinWidthPx,
                    amountWidthPx,
                    compositionWidthPx,
                    density,
                ) {
                    planBalanceLayout(
                        amountWidthPx = amountWidthPx,
                        compositionWidthPx = compositionWidthPx,
                        contentWidthPx = contentWidthPx,
                        leftRightGapPx = with(density) { rightGap.roundToPx() },
                        logoWidthPx = with(density) { MinimalUsageCardMetrics.logoButtonWidth.roundToPx() },
                        balanceGapPx = with(density) { MinimalUsageCardMetrics.balanceGap.roundToPx() },
                        aliasMinWidthPx = aliasMinWidthPx,
                    )
                }
            } else {
                null
            }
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
                Spacer(modifier = Modifier.width(rightGap))
                when {
                    showsSkeleton -> MinimalSkeleton()
                    content is MinimalCardContent.Balance -> MinimalBalanceRow(
                        balance = content.balance,
                        layout = balanceLayout ?: error("balance layout missing"),
                        modifier = Modifier.widthIn(
                            max = with(density) {
                                (balanceLayout?.rightWidthPx ?: 0).toDp()
                            },
                        ),
                    )

                    isEmptyWindows -> MinimalStatusText(text = emptyVisualText)
                    content is MinimalCardContent.Windows -> MinimalWindowColumnsRow(
                        columns = content.columns,
                        columnWidth = windowColumnWidth,
                    )
                }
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
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .clearAndSetSemantics { },
        ) {
            val availablePx = constraints.maxWidth
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val baseStyle = MyTokenType.minimalAlias
            val name = card.credential.name
            val fittedStyle = remember(name, baseStyle, availablePx, measurer, density) {
                measurer.fittedAliasStyle(name, baseStyle, availablePx, density)
            }
            Text(
                text = name,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("credential_name_${card.credential.id}"),
                style = fittedStyle,
                color = MyTokenThemeTokens.colors.ink,
                // 最多两行；按词边界 + 平衡换行避免拆英文单词与孤字。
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
        Box(
            modifier = Modifier
                .size(MinimalUsageCardMetrics.avatarSize)
                .offset(x = MinimalUsageCardMetrics.logoContentOffset),
        ) {
            ProviderLogoPlate(
                painter = painterResource(ProviderCatalog.logoRes(credential.providerId)),
                contentDescription = null,
                size = MinimalUsageCardMetrics.avatarSize,
                shape = RoundedCornerShape(MinimalUsageCardMetrics.avatarShapeRadius),
                contentPadding = 3.dp,
                modifier = Modifier.testTag("credential_avatar_${credential.id}"),
            )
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
        // 直接作为外层 44×52dp 触控容器的子节点：28dp 环不经过 24dp 头像约束，
        // 不会像嵌套在头像盒内那样被 clamp 成 24dp，也不撑开卡片高度。
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(MinimalUsageCardMetrics.logoSpinnerSize)
                    .offset(x = MinimalUsageCardMetrics.logoContentOffset)
                    .align(Alignment.Center)
                    .clearAndSetSemantics {
                        testTag = "minimal_logo_spinner_${credential.id}"
                    },
                color = colors.warningFill,
                strokeWidth = MinimalUsageCardMetrics.logoSpinnerStrokeWidth,
            )
        }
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
    columnWidth: Dp,
) {
    val spacing = if (columns.size >= 4) {
        MinimalUsageCardMetrics.columnSpacingDense
    } else {
        MinimalUsageCardMetrics.columnSpacing
    }
    // 大字体下周期列统一改为两行表头（标签在上、倒计时在下），行列头高一致以保证
    // 各列刻度条仍在同一水平线；倒计时不再因同排放不下而被隐藏。
    val stackedHeads = LocalDensity.current.fontScale > 1.05f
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
                stackedHead = stackedHeads,
                modifier = Modifier.width(columnWidth),
            )
        }
    }
}

@Composable
private fun MinimalWindowColumn(
    column: MinimalColumn,
    stackedHead: Boolean,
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
            MinimalColumnHead(column = column, stacked = stackedHead)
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
private fun MinimalColumnHead(column: MinimalColumn, stacked: Boolean) {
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
        val stackedGapPx = with(density) {
            MinimalUsageCardMetrics.columnHeadStackGap.roundToPx()
        }
        val labelWidth = remember(column.title, labelStyle, measurer, density) {
            measurer.singleLineWidth(column.title, labelStyle)
        }
        val resetWidth = remember(resetText, resetStyle, measurer, density) {
            resetText?.let { measurer.singleLineWidth(it, resetStyle) } ?: 0
        }
        val labelHeightPx = remember(labelStyle, measurer, density) {
            measurer.measure(
                AnnotatedString("周"),
                labelStyle,
                maxLines = 1,
                softWrap = false,
            ).size.height
        }
        val resetHeightPx = remember(resetStyle, measurer, density) {
            measurer.measure(
                AnnotatedString("剩 0d00h"),
                resetStyle,
                maxLines = 1,
                softWrap = false,
            ).size.height
        }
        if (stacked) {
            // 大字体：标签与倒计时分成两行，倒计时按列宽自适应收缩（保底 6sp），
            // 不隐藏；所有周期列共用同一两行表头高度，刻度条保持水平对齐。
            val fittedLabelStyle = fitSingleLineStyle(
                base = labelStyle,
                measuredWidthPx = labelWidth,
                availablePx = availablePx,
                minFontSizeSp = 8f,
                scaleLineHeight = false,
            )
            val fittedResetStyle = fitSingleLineStyle(
                base = resetStyle,
                measuredWidthPx = resetWidth,
                availablePx = availablePx,
                minFontSizeSp = MinimalUsageCardMetrics.columnResetMinFontSp,
                scaleLineHeight = false,
            )
            val headHeightPx = maxOf(
                labelHeightPx + stackedGapPx + resetHeightPx,
                with(density) { MinimalUsageCardMetrics.columnHeadMinHeight.roundToPx() },
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(with(density) { headHeightPx.toDp() }),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = column.title,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("minimal_label_${column.id}"),
                    style = fittedLabelStyle,
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                )
                if (resetText != null && resetWidth > 0) {
                    Spacer(modifier = Modifier.height(MinimalUsageCardMetrics.columnHeadStackGap))
                    Text(
                        text = resetText,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("minimal_reset_${column.id}"),
                        style = fittedResetStyle,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        } else {
            val headHeightPx = maxOf(
                labelHeightPx,
                resetHeightPx,
                with(density) { MinimalUsageCardMetrics.columnHeadMinHeight.roundToPx() },
            )
            val contentBudgetPx = (availablePx - gapPx).coerceAtLeast(0)
            val rawContentPx = labelWidth + resetWidth
            val scale = if (resetText != null && resetWidth > 0 && rawContentPx > contentBudgetPx) {
                (contentBudgetPx * 0.94f) / rawContentPx.toFloat()
            } else {
                1f
            }
            val fittedLabelStyle = scaledTextStyle(labelStyle, scale)
            val fittedResetStyle = scaledTextStyle(resetStyle, scale)
            // 用 Box 两端对齐而不是 Row 权重：两个 Text 都拿到完整列宽约束，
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
                if (resetText != null && resetWidth > 0) {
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

/** 单行文字放不下时按可用宽度等比缩小字号（有下限），保证不截断、不溢出。 */
private fun fitSingleLineStyle(
    base: TextStyle,
    measuredWidthPx: Int,
    availablePx: Int,
    minFontSizeSp: Float = 8f,
    scaleLineHeight: Boolean = true,
): TextStyle {
    if (measuredWidthPx <= 0 || availablePx <= 0 || measuredWidthPx <= availablePx) return base
    // 留 10% 余量：部分字体在 sp→px 取整后实测宽度会略高于 TextMeasurer 单行估计。
    val ratio = (availablePx * 0.90f) / measuredWidthPx.toFloat()
    val fontSize = (base.fontSize.value * ratio).coerceAtLeast(minFontSizeSp)
    val lineHeight = if (scaleLineHeight) {
        (base.lineHeight.value * ratio).coerceAtLeast(fontSize * 1.15f)
    } else {
        base.lineHeight.value
    }
    return base.copy(fontSize = fontSize.sp, lineHeight = lineHeight.sp)
}

private val MinimalAliasWordRegex = Regex("[A-Za-z0-9]+(?:[._'-][A-Za-z0-9]+)*")

private fun Char.isFullWidthCjk(): Boolean = code in 0x3400..0x9FFF

/**
 * 别名两行排版所需的最小单行宽度：
 * - 最长英文 / 数字单词必须完整放在一行内，不拆词；
 * - 中文按全角字计，混合名每行至少 [aliasMinMixedChineseChars] 个；纯中文每行至少
 *   [aliasMinLineChars] 个（两行合计 [aliasMinPureChineseChars] 字）。
 */
private fun TextMeasurer.minimalAliasMinWidthPx(
    name: String,
    style: TextStyle,
    density: Density,
): Int {
    val cjkCount = name.count { it.isFullWidthCjk() }
    val hasLatin = MinimalAliasWordRegex.containsMatchIn(name)
    val targetPerLine = if (hasLatin) {
        minOf(MinimalUsageCardMetrics.aliasMinMixedChineseChars, cjkCount)
    } else {
        minOf(MinimalUsageCardMetrics.aliasMinLineChars, cjkCount)
    }
    val cjkWidth = if (targetPerLine > 0) {
        singleLineWidth("国".repeat(targetPerLine), style)
    } else {
        0
    }
    val longestWordWidth = MinimalAliasWordRegex.findAll(name)
        .maxOfOrNull { singleLineWidth(it.value, style) }
        ?: 0
    return maxOf(cjkWidth, longestWordWidth)
}

/**
 * 别名自适应字号：
 * 1. 初始字号保证最长英文单词和每行最小中文宽度都放得下（绝不拆词、不溢出）；
 * 2. 以两行排版仿真，只有同时满足以下条件才提前停止：
 *    - 全文完整显示；或
 *    - 所有拉丁单词整词可见、无孤字行，且中文可见数达到目标
 *      （混合名 ≥3 个全角汉字，纯中文 ≥6 个）；
 * 3. 否则逐步缩小字号，可读下限为物理 [MinimalUsageCardMetrics.aliasMinPhysicalFontDp] dp，
 *    但若可用槽位连一个最长单词都放不下，会继续缩到能整词放下为止。
 * 行内换行策略来自 [MyTokenType.minimalAlias] 的 `LineBreak.Heading`（平衡换行）。
 */
private fun TextMeasurer.fittedAliasStyle(
    name: String,
    baseStyle: TextStyle,
    availablePx: Int,
    density: Density,
): TextStyle {
    if (name.isEmpty() || availablePx <= 0) return baseStyle
    val minLineWidthPx = minimalAliasMinWidthPx(name, baseStyle, density)
    val maxRatio = if (minLineWidthPx > availablePx) {
        (availablePx * 0.98f) / minLineWidthPx.toFloat()
    } else {
        1f
    }
    // 字号上限同时受“最长单词不拆行”约束，避免可读下限反过来把单词挤出槽位。
    val longestWordWidthPx = MinimalAliasWordRegex.findAll(name)
        .maxOfOrNull { singleLineWidth(it.value, baseStyle) }
        ?: 0
    val wordFitRatio = if (longestWordWidthPx > availablePx) {
        (availablePx * 0.98f) / longestWordWidthPx.toFloat()
    } else {
        1f
    }
    val fontScale = density.fontScale.coerceAtLeast(0.1f)
    val readableFloorRatio = (MinimalUsageCardMetrics.aliasMinPhysicalFontDp /
        (baseStyle.fontSize.value * fontScale)).coerceAtLeast(0.1f)
    val upperRatio = minOf(1f, maxRatio, wordFitRatio)
    val minRatio = minOf(readableFloorRatio, upperRatio).coerceAtLeast(0.1f)
    var ratio = upperRatio.coerceAtLeast(minRatio)
    var style = aliasStyleAt(baseStyle, ratio)

    val words = MinimalAliasWordRegex.findAll(name).map { it.value }.toList()
    val cjkCount = name.count { it.isFullWidthCjk() }
    val targetCjk = if (words.isNotEmpty()) {
        minOf(MinimalUsageCardMetrics.aliasMinMixedChineseChars, cjkCount)
    } else {
        minOf(MinimalUsageCardMetrics.aliasMinPureChineseChars, cjkCount)
    }
    var bestStyle: TextStyle? = null
    var bestRatio = -1f

    repeat(24) {
        val layout = measure(
            text = AnnotatedString(name),
            style = style,
            overflow = TextOverflow.Clip,
            softWrap = true,
            maxLines = 2,
            constraints = Constraints(maxWidth = availablePx),
        )
        val lastLine = layout.lineCount - 1
        val visibleLines = if (lastLine >= 0) {
            (0..lastLine).map { line ->
                val start = layout.getLineStart(line)
                val end = layout.getLineEnd(line, visibleEnd = true)
                if (end > start) name.substring(start, end) else ""
            }
        } else {
            emptyList()
        }
        val fullyVisible = lastLine >= 0 &&
            layout.lineCount <= 2 &&
            layout.getLineEnd(lastLine, visibleEnd = false) >= name.length
        val visibleCjk = visibleLines.sumOf { line -> line.count { it.isFullWidthCjk() } }
        val allWordsVisible = words.all { word -> visibleLines.any { it.contains(word) } }
        val orphanFree = visibleLines.size <= 1 || visibleLines.all { line ->
            line.count { !it.isWhitespace() } >= 2
        }
        if (allWordsVisible && orphanFree && ratio > bestRatio) {
            bestStyle = style
            bestRatio = ratio
        }
        val atFloor = ratio <= minRatio + 0.0001f
        val meetsMinimum = visibleCjk >= targetCjk && allWordsVisible && orphanFree
        // 优先尝试通过小幅缩字把名字完整放下；只有缩到可读下限仍放不下时，
        // 才接受“整词完整 + 中文达到目标字数”的最低可读结果。
        if ((fullyVisible && orphanFree) || (meetsMinimum && atFloor)) {
            return style
        }
        val nextRatio = (ratio * 0.94f).coerceAtLeast(minRatio)
        if (nextRatio >= ratio - 0.0001f) return bestStyle ?: style
        ratio = nextRatio
        style = aliasStyleAt(baseStyle, ratio)
    }
    return bestStyle ?: style
}

private fun aliasStyleAt(base: TextStyle, ratio: Float): TextStyle {
    if (ratio >= 0.999f) return base
    val fontSize = (base.fontSize.value * ratio).coerceAtLeast(1f)
    val lineHeight = (base.lineHeight.value * ratio).coerceAtLeast(fontSize * 1.12f)
    return base.copy(fontSize = fontSize.sp, lineHeight = lineHeight.sp)
}

private data class MinimalBalanceLayout(
    val stacked: Boolean,
    val rightWidthPx: Int,
)

/**
 * 余额区宽度决策：右侧取内容固有宽度而非固定比例权重，优先让别名单行；
 * 若单行余额让别名低于可读下限，则改为金额在上、构成在下（必要时按上限折行），
 * 把空间让给别名。2/3 列列宽 52dp 与 4 列密列距始终不变（4 列窄屏列宽见上方自适应规则）。
 */
private fun planBalanceLayout(
    amountWidthPx: Int,
    compositionWidthPx: Int,
    contentWidthPx: Int,
    leftRightGapPx: Int,
    logoWidthPx: Int,
    balanceGapPx: Int,
    aliasMinWidthPx: Int,
): MinimalBalanceLayout {
    if (compositionWidthPx <= 0) {
        return MinimalBalanceLayout(stacked = false, rightWidthPx = amountWidthPx)
    }
    val maxContentForRight = (contentWidthPx - leftRightGapPx - logoWidthPx).coerceAtLeast(0)
    val oneRowWidth = amountWidthPx + balanceGapPx + compositionWidthPx
    val oneRowAliasWidth = maxContentForRight - oneRowWidth
    if (oneRowWidth <= maxContentForRight && oneRowAliasWidth >= aliasMinWidthPx) {
        return MinimalBalanceLayout(stacked = false, rightWidthPx = oneRowWidth)
    }
    val stackedNaturalWidth = maxOf(amountWidthPx, compositionWidthPx)
    val stackedAliasWidth = maxContentForRight - stackedNaturalWidth
    if (stackedAliasWidth >= aliasMinWidthPx) {
        return MinimalBalanceLayout(stacked = true, rightWidthPx = stackedNaturalWidth)
    }
    // 最窄屏 / 超大字体：把构成小字限制在更窄宽度内折行，给别名留出最低可读宽度。
    val rightForMinAlias = (maxContentForRight - aliasMinWidthPx).coerceAtLeast(0)
    val constrainedComposition = minOf(compositionWidthPx, rightForMinAlias)
    return MinimalBalanceLayout(
        stacked = true,
        rightWidthPx = maxOf(amountWidthPx, constrainedComposition),
    )
}

@Composable
private fun MinimalBalanceRow(
    balance: MinimalBalance,
    layout: MinimalBalanceLayout,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val measurer = rememberTextMeasurer()
    val amountStyle = MyTokenType.minimalBalanceAmount
    val compStyle = MyTokenType.minimalBalanceComposition
    val composition = balance.compositionText
    BoxWithConstraints(
        modifier = modifier
            // 余额大字与构成已进入卡片总述，清除子语义避免重复朗读。
            .clearAndSetSemantics { testTag = "minimal_balance_row" },
        contentAlignment = Alignment.CenterEnd,
    ) {
        val availablePx = constraints.maxWidth
        val density = LocalDensity.current
        val amountWidth = remember(balance.amountText, amountStyle, measurer, density) {
            measurer.measure(
                AnnotatedString(balance.amountText),
                amountStyle,
                maxLines = 1,
            ).size.width
        }
        val fittedAmountStyle = fitSingleLineStyle(amountStyle, amountWidth, availablePx)
        if (!layout.stacked) {
            Row(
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
                modifier = Modifier.widthIn(
                    max = with(density) { layout.rightWidthPx.toDp() },
                ),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(
                    MinimalUsageCardMetrics.balanceStackGap,
                ),
            ) {
                MinimalBalanceAmount(balance = balance, style = fittedAmountStyle)
                if (composition != null) {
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
