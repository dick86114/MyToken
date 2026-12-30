package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenSurface
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.MyTokenVisualPolicy
import ai.routin.mytoken.core.ui.ProviderLogoPlate
import ai.routin.mytoken.core.ui.myTokenPressScale
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.usage.RefreshStatus
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import java.time.Instant
import kotlin.math.ceil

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
     * 1–3 列铺满模式的别名槽固定宽：进度区 = 内容宽 − logo 触控宽 − 左右间距 − 别名槽，
     * 进度区再按列数等分（3 列等分 / 2 列等分 / 1 列单条铺满），不再固定 52dp 窄列贴右；
     * 4 列及以上沿用下方密排规则。
     * 72dp 让 412dp 宽卡的 3 列恰为 84dp、进度区 272dp（与 macOS C1 几何一致），
     * 同时保住长英文词整词可读（≥ 4 列密排的 66dp 下限）。
     */
    val aliasSlotWidth = 72.dp

    /**
     * 别名列宽自适应（对齐 macOS PR #159，MIN_COL=84 表格口径）：进度卡别名列宽
     * `M = clamp(ceil(maxAliasWidth + 1dp), aliasColumnMin, MAX_ALIAS(K))`。
     * `MAX_ALIAS(K) = contentWidth − logo − gap − progressMin(K)`，progressMin(K) 以现网
     * 固定 72dp 别名槽的 1–3 列进度区为基准：K=3 保持现网列宽不变形（MAX_ALIAS(3)=72dp），
     * K=2 / K=1 相对现网分别放宽 32dp / 72dp（同 macOS 240/200 差值）→ 104dp / 144dp；
     * 1/2 列另设进度列最低可读下限 [progressColumnMin]（56dp = 360dp 屏 3 列现网列宽）。
     */
    val aliasColumnMin = 48.dp

    /** 1–2 列长别名触顶时进度列的最低可读下限（dp）：360dp 屏现网 3 列列宽 56dp。 */
    val progressColumnMin = 56.dp

    /** 现网固定 72dp 别名槽下的 1–3 列进度区总宽：contentWidth − logo 44 − 间距 10 − 72。 */
    fun fallbackProgressAreaWidth(contentWidth: Dp): Dp = (
        contentWidth - logoButtonWidth - leftRightGap - aliasSlotWidth
        ).coerceAtLeast(0.dp)

    /**
     * 各档最大进度列数 K 的进度区最小总宽 progressMin(K)：
     * K=3 保持现网 3 列口径（现网进度区）；K=2 相对现网 −32dp、K=1 相对现网 −72dp，
     * 但 1/2 列均不低于最低可读列宽 [progressColumnMin]（1 列 ≥56dp，2 列 ≥2×56+10）。
     */
    fun progressMin(maxColumns: Int, contentWidth: Dp): Dp {
        val current = fallbackProgressAreaWidth(contentWidth)
        return when (maxColumns) {
            1 -> maxOf(current - 72.dp, progressColumnMin)
            2 -> maxOf(current - 32.dp, progressColumnMin * 2 + columnSpacing)
            else -> current
        }
    }

    /** MAX_ALIAS(K) = contentWidth − logo − gap − progressMin(K)，且不低于 [aliasColumnMin]。 */
    fun maxAliasLimit(maxColumns: Int, contentWidth: Dp): Dp = (
        contentWidth - logoButtonWidth - leftRightGap - progressMin(maxColumns, contentWidth)
        ).coerceAtLeast(aliasColumnMin)

    /**
     * 别名列宽纯函数：`M = clamp(ceil(maxAliasWidth + 1dp), 48dp, MAX_ALIAS(K))`；
     * K ≤ 0（纯余额 / 纯数值 / 4 列密排 / 空列表）回退现状固定槽 [aliasSlotWidth]。
     */
    fun adaptiveAliasWidth(
        maxAliasWidthDp: Float,
        maxColumns: Int,
        contentWidth: Dp,
    ): Dp {
        if (maxColumns <= 0) return aliasSlotWidth
        val candidate = ceil(maxAliasWidthDp + 1f).dp
        return candidate.coerceIn(aliasColumnMin, maxAliasLimit(maxColumns, contentWidth))
    }

    /** 指定进度区总宽下 n 列列宽：(remaining − 列距×(n−1)) / n；n=1 占满 remaining。 */
    fun progressColumnWidth(
        progressCount: Int,
        remaining: Dp,
        spacing: Dp = columnSpacing,
    ): Dp {
        if (progressCount <= 0) return 0.dp
        val gaps = spacing * (progressCount - 1).toFloat()
        return ((remaining - gaps) / progressCount.toFloat()).coerceAtLeast(0.dp)
    }

    /** P2 左簇：周期图标 12dp、图标与百分比间距 2.5dp、左右两段最小间距 1dp。 */
    val periodIconSize = 12.dp
    val periodIconLineWidth = 1.25.dp
    val periodClusterSpacing = 2.5.dp
    val periodMinimumGap = 1.dp

    /** P2 顶行单行放不下时先等比缩字；低于该比例则整卡改两行表头（刻度条仍对齐）。 */
    const val periodHeadMinScale = 0.7f

    /**
     * 仅 4 列（New API）在窄屏启用：列距收紧到 4dp，列宽按可用宽度在 46–52dp 间等长自适应
     * （360dp 时 4 列均 46dp，为别名留出 66dp 槽；411dp/宽屏仍 52dp）。
     * 1–3 列不再使用该固定列宽，改走 [aliasSlotWidth] 铺满。
     */
    val columnSpacingDense = 4.dp
    val columnWidthDenseNarrow = 46.dp
    val denseAliasMinSlot = 66.dp
    val columnHeadMinHeight = 12.dp
    val columnHeadStackGap = 1.dp
    val columnStackGap = 3.dp
    val barHeight = 5.dp

    /** 左区与右用量区最小间距：2/3 列及余额卡 10dp，4 列密排卡片 8dp（满足 ≥8dp 红线）。 */
    val leftRightGap = 10.dp
    val leftRightGapDense = 8.dp

    /**
     * 余额/积分卡（总额居中 + 构成小字右下角居右）：
     * 别名最小保留宽 64dp（总额上限 = 内容宽 − 2 ×（logo + 该宽 + 间距）），
     * 居中总额与右下角构成小字的最小水平净距 10dp，构成小字距内容区底边 8dp。
     */
    val balanceAliasMinSlot = 64.dp
    val balanceCompositionSpacing = 10.dp
    val balanceCompositionBottomInset = 8.dp

    /**
     * 总额缩字下限（sp，按系统缩放前）；仍放不下时尾截断，总额优先完整可读。
     * 与 macOS `minimumScaleFactor(0.75)` 同比例（15.5sp × 0.75 ≈ 11.6sp）。
     */
    const val balanceAmountMinFontSp = 11.6f

    /**
     * 构成小字缩字下限（sp，按系统缩放前）；仍放不下时尾截断，绝不压到总额。
     * 与 macOS `minimumScaleFactor(0.72)` 同比例（10sp × 0.72 = 7.2sp）。
     */
    const val balanceCompositionMinFontSp = 7.2f

    /**
     * 别名在极窄 4 列 / 大字体下的可读字号下限（物理 dp）：4 列 360dp 配合 46dp 列宽/66dp 槽，
     * 常用长英文词（DeepSeek / OpenCode / OpenDesign）与混合名在 ≥10dp 仍整词完整。
     */
    const val aliasMinPhysicalFontDp = 10f

    /**
     * 极端长拉丁词（≥16 字符）为保持整词不拆行的绝对字号下限（物理 dp）。
     * 正常别名不低于 [aliasMinPhysicalFontDp]；仅整词连 10dp 都放不下时允许降到该下限。
     */
    const val aliasExtremeMinPhysicalFontDp = 4f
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
            val windowColumns = (content as? MinimalCardContent.Windows)?.columns.orEmpty()
            val aliasLayout = LocalMinimalAliasLayout.current
            // 1–3 列：进度区占满内容区可用宽度（3 列等分 / 2 列等分 / 1 列单条铺满）；
            // 别名列宽 M 由当前可见列表自适应（未注入 / 纯余额等回退 72dp）；4 列及以上沿用密排。
            val isDenseColumns = windowColumns.size >= 4
            val fillsProgressArea = windowColumns.size in 1..3
            val rightGap = if (isDenseColumns) {
                MinimalUsageCardMetrics.leftRightGapDense
            } else {
                MinimalUsageCardMetrics.leftRightGap
            }
            val logoPx = with(density) { MinimalUsageCardMetrics.logoButtonWidth.roundToPx() }
            val gapPx = with(density) { rightGap.roundToPx() }
            val aliasSlotPx = with(density) { aliasLayout.aliasColumnWidth.roundToPx() }
            val denseColumnWidth = if (isDenseColumns) {
                val columnCount = windowColumns.size
                val columnSpacingPx = with(density) {
                    MinimalUsageCardMetrics.columnSpacingDense.roundToPx() * (columnCount - 1)
                }
                val minSlotPx = with(density) {
                    MinimalUsageCardMetrics.denseAliasMinSlot.roundToPx()
                }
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
            val progressAreaWidthPx = if (fillsProgressArea) {
                (
                    contentWidthPx - logoPx - gapPx - aliasSlotPx
                    ).coerceAtLeast(0)
            } else {
                0
            }
            val columnSpacingPx = with(density) {
                (
                    if (isDenseColumns) {
                        MinimalUsageCardMetrics.columnSpacingDense
                    } else {
                        MinimalUsageCardMetrics.columnSpacing
                    }
                    ).roundToPx()
            }
            val columnWidthPx = if (fillsProgressArea && windowColumns.isNotEmpty()) {
                (
                    (progressAreaWidthPx - columnSpacingPx * (windowColumns.size - 1)) /
                        windowColumns.size
                    ).coerceAtLeast(0)
            } else {
                with(density) { denseColumnWidth.roundToPx() }
            }
            val rowModifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MinimalUsageCardMetrics.cardMinHeight)
                .padding(
                    start = MinimalUsageCardMetrics.cardStartPadding,
                    end = MinimalUsageCardMetrics.cardEndPadding,
                )
            if (!showsSkeleton && content is MinimalCardContent.Balance) {
                MinimalBalanceContent(
                    card = card,
                    hasFailure = hasFailure,
                    onRefresh = onRefresh,
                    balance = content.balance,
                    contentWidthPx = contentWidthPx,
                    density = density,
                    // 余额/积分卡别名槽 = min(M, 余额可用左槽)：自适应生效（列表含进度卡）时
                    // 封顶到 M；纯余额 / 未注入回退现状不封顶。
                    aliasWidthCapPx = if (aliasLayout.isFallback) null else aliasSlotPx,
                    modifier = rowModifier,
                )
            } else {
                Row(
                    modifier = rowModifier,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MinimalLeftCluster(
                        card = card,
                        hasFailure = hasFailure,
                        onRefresh = onRefresh,
                        modifier = if (fillsProgressArea) {
                            Modifier.width(
                                MinimalUsageCardMetrics.logoButtonWidth +
                                    with(density) { aliasSlotPx.toDp() },
                            )
                        } else {
                            Modifier.weight(1f)
                        },
                    )
                    Spacer(modifier = Modifier.width(rightGap))
                    when {
                        showsSkeleton -> MinimalSkeleton()
                        isEmptyWindows -> MinimalStatusText(text = emptyVisualText)
                        else -> MinimalWindowColumnsRow(
                            columns = windowColumns,
                            fill = fillsProgressArea,
                            columnWidth = denseColumnWidth,
                            columnWidthPx = columnWidthPx,
                            progressAreaWidth = with(density) { progressAreaWidthPx.toDp() },
                        )
                    }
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
    aliasWidthCapPx: Int? = null,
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
            val availablePx = aliasWidthCapPx?.let { cap ->
                minOf(constraints.maxWidth, cap)
            } ?: constraints.maxWidth
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val baseStyle = MyTokenType.minimalAlias
            val name = card.credential.name
            val fittedStyle = remember(name, baseStyle, availablePx, measurer, density) {
                measurer.fittedAliasStyle(name, baseStyle, availablePx, density)
            }
            val availableDp = with(density) { availablePx.toDp() }
            Text(
                text = name,
                modifier = Modifier
                    // 封顶后别名节点宽 = min(可用槽, M)：进度卡恒为 M，余额卡为 min(M, 余额左槽)。
                    .widthIn(max = availableDp)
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
internal fun MinimalWindowColumnsRow(
    columns: List<MinimalColumn>,
    fill: Boolean,
    columnWidth: Dp,
    columnWidthPx: Int,
    progressAreaWidth: Dp,
) {
    val spacing = if (columns.size >= 4) {
        MinimalUsageCardMetrics.columnSpacingDense
    } else {
        MinimalUsageCardMetrics.columnSpacing
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // 大字体下周期列统一改为两行表头（图标 + 百分比在上、倒计时在下）；常规字体下若
    // 单行缩字到下限仍放不下（极窄列 + 长文案），也整卡改两行：倒计时不隐藏，各列刻度条
    // 仍在同一水平线。
    val stackedHeads = density.fontScale > 1.05f || columns.any { column ->
        column.presentation == UsageMetricPresentation.Progress &&
            !minimalHeadFitsSingleLine(column, columnWidthPx, measurer, density)
    }
    Row(
        modifier = (if (fill) Modifier.width(progressAreaWidth) else Modifier)
            // 展示文本已汇总进卡片总述；清除子语义避免 TalkBack 重复朗读。
            .clearAndSetSemantics { testTag = "minimal_usage_columns" },
        // 列顶对齐：不同周期字形行高略有差异，中心对齐会让各列刻度条错位。
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(spacing),
    ) {
        columns.forEach { column ->
            MinimalWindowColumn(
                column = column,
                stackedHead = stackedHeads,
                // 铺满模式按权重等分进度区；4 列及以上沿用固定窄列宽。
                modifier = if (fill) Modifier.weight(1f) else Modifier.width(columnWidth),
            )
        }
    }
}

/**
 * P2 顶行单行可行性：左簇（图标 / 短字 + 百分比）+ 最小间距 + 倒计时在等比缩字后
 * 是否仍不低于 [MinimalUsageCardMetrics.periodHeadMinScale]；否则整卡改两行表头。
 */
private fun minimalHeadFitsSingleLine(
    column: MinimalColumn,
    availablePx: Int,
    measurer: TextMeasurer,
    density: Density,
): Boolean {
    val percentStyle = MyTokenType.minimalPeriodPercent
    val showsShortText = column.period.icon == MinimalPeriodIcon.Text
    val percentWidth = measurer.singleLineWidth(column.percentText ?: "—", percentStyle)
    val shortWidth = if (showsShortText) {
        measurer.singleLineWidth(column.period.title, percentStyle)
    } else {
        0
    }
    val resetWidth = column.resetText?.let {
        measurer.singleLineWidth(it, MyTokenType.minimalColumnReset)
    } ?: 0
    val fixedPx = with(density) {
        (if (showsShortText) 0 else MinimalUsageCardMetrics.periodIconSize.roundToPx()) +
            MinimalUsageCardMetrics.periodClusterSpacing.roundToPx() *
            (if (showsShortText) 2 else 1) +
            MinimalUsageCardMetrics.periodMinimumGap.roundToPx()
    }
    val textPx = percentWidth + shortWidth + resetWidth
    if (textPx <= 0) return true
    val budget = (availablePx - fixedPx).coerceAtLeast(0)
    return budget.toFloat() / textPx.toFloat() >= MinimalUsageCardMetrics.periodHeadMinScale
}

@Composable
internal fun MinimalWindowColumn(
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

/**
 * P2「图标前置·左簇」顶行：左侧周期图标（或自定义周期短字）+ 百分比读数，
 * 右侧去「剩」重置时间右对齐，中间弹性间距；无重置时间时顶行仅左簇。
 * 装饰图标不单独朗读（整列语义由卡片总述合并给出）。
 */
@Composable
private fun MinimalColumnHead(column: MinimalColumn, stacked: Boolean) {
    val colors = MyTokenThemeTokens.colors
    val measurer = rememberTextMeasurer()
    val percentStyle = MyTokenType.minimalPeriodPercent
    val resetStyle = MyTokenType.minimalColumnReset
    val resetText = column.resetText
    val period = column.period
    val showsShortText = period.icon == MinimalPeriodIcon.Text
    val percentText = column.percentText ?: "—"
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val availablePx = constraints.maxWidth
        val density = LocalDensity.current
        val gapPx = with(density) { MinimalUsageCardMetrics.periodMinimumGap.roundToPx() }
        val clusterSpacingPx = with(density) {
            MinimalUsageCardMetrics.periodClusterSpacing.roundToPx()
        }
        val iconPx = with(density) {
            if (showsShortText) 0 else MinimalUsageCardMetrics.periodIconSize.roundToPx()
        }
        val fixedPx = iconPx + clusterSpacingPx * (if (showsShortText) 2 else 1)
        val percentWidth = remember(percentText, percentStyle, measurer, density) {
            measurer.singleLineWidth(percentText, percentStyle)
        }
        val shortWidth = remember(period.title, showsShortText, percentStyle, measurer, density) {
            if (showsShortText) measurer.singleLineWidth(period.title, percentStyle) else 0
        }
        val resetWidth = remember(resetText, resetStyle, measurer, density) {
            resetText?.let { measurer.singleLineWidth(it, resetStyle) } ?: 0
        }
        val clusterHeightPx = remember(percentStyle, measurer, density) {
            measurer.measure(
                AnnotatedString("100%"),
                percentStyle,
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
        val cluster: @Composable (TextStyle) -> Unit = { style ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showsShortText) {
                    Text(
                        text = period.title,
                        modifier = Modifier.testTag("minimal_label_${column.id}"),
                        style = style,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(modifier = Modifier.width(MinimalUsageCardMetrics.periodClusterSpacing))
                } else {
                    MinimalPeriodIcon(
                        icon = period.icon,
                        color = colors.muted,
                        modifier = Modifier.testTag("minimal_period_icon_${column.id}"),
                    )
                    Spacer(modifier = Modifier.width(MinimalUsageCardMetrics.periodClusterSpacing))
                }
                Text(
                    text = percentText,
                    modifier = Modifier.testTag("minimal_percent_${column.id}"),
                    style = style,
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (stacked) {
            // 两行表头：左簇在上、倒计时在下；各自按列宽自适应收缩（倒计时保底 6sp），
            // 不隐藏；所有周期列共用同一两行表头高度，刻度条保持水平对齐。
            val clusterBudgetPx = (availablePx - fixedPx).coerceAtLeast(0)
            val clusterScale = if (shortWidth + percentWidth > clusterBudgetPx) {
                (clusterBudgetPx * 0.94f) / (shortWidth + percentWidth).toFloat()
            } else {
                1f
            }
            val fittedClusterStyle = scaledTextStyle(percentStyle, clusterScale)
            val fittedResetStyle = fitSingleLineStyle(
                base = resetStyle,
                measuredWidthPx = resetWidth,
                availablePx = availablePx,
                minFontSizeSp = MinimalUsageCardMetrics.columnResetMinFontSp,
                scaleLineHeight = false,
            )
            val headHeightPx = maxOf(
                clusterHeightPx + with(density) {
                    MinimalUsageCardMetrics.columnHeadStackGap.roundToPx()
                } + resetHeightPx,
                with(density) { MinimalUsageCardMetrics.columnHeadMinHeight.roundToPx() },
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(with(density) { headHeightPx.toDp() }),
                verticalArrangement = Arrangement.Center,
            ) {
                cluster(fittedClusterStyle)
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
                clusterHeightPx,
                resetHeightPx,
                with(density) { MinimalUsageCardMetrics.periodIconSize.roundToPx() },
                with(density) { MinimalUsageCardMetrics.columnHeadMinHeight.roundToPx() },
            )
            val contentBudgetPx = (availablePx - fixedPx - gapPx).coerceAtLeast(0)
            val rawContentPx = shortWidth + percentWidth + resetWidth
            val scale = if (rawContentPx > contentBudgetPx) {
                (contentBudgetPx * 0.94f) / rawContentPx.toFloat()
            } else {
                1f
            }
            val fittedClusterStyle = scaledTextStyle(percentStyle, scale)
            val fittedResetStyle = scaledTextStyle(resetStyle, scale)
            // 用 Box 两端对齐而不是 Row 权重：两个 Text 都拿到完整列宽约束，
            // 缩放后的左簇 + 倒计时不会因 Row 逐项扣减剩余宽度而被裁切。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(with(density) { headHeightPx.toDp() }),
            ) {
                Box(modifier = Modifier.align(Alignment.CenterStart)) {
                    cluster(fittedClusterStyle)
                }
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

/**
 * P2 周期图标：5h=时钟、周=自绘「7」日历页、月=日历、加油=火焰；自定义周期无图标。
 * 统一 12dp 框、次要色；装饰图标不进入无障碍树（整列由卡片总述合并朗读）。
 */
@Composable
private fun MinimalPeriodIcon(
    icon: MinimalPeriodIcon,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val base = modifier
        .size(MinimalUsageCardMetrics.periodIconSize)
        .clearAndSetSemantics { }
    when (icon) {
        MinimalPeriodIcon.Clock -> Icon(
            imageVector = Icons.Outlined.Schedule,
            contentDescription = null,
            tint = color,
            modifier = base,
        )

        MinimalPeriodIcon.Calendar -> Icon(
            imageVector = Icons.Outlined.DateRange,
            contentDescription = null,
            tint = color,
            modifier = base,
        )

        MinimalPeriodIcon.Flame -> Icon(
            imageVector = Icons.Outlined.LocalFireDepartment,
            contentDescription = null,
            tint = color,
            modifier = base,
        )

        MinimalPeriodIcon.WeekCalendar -> MinimalWeekCalendarIcon(color = color, modifier = base)
        MinimalPeriodIcon.Text -> Unit
    }
}

/**
 * 自绘「7」日历页（周周期）：与 macOS `MinimalWeekCalendarIcon` 同几何
 * （12×12 网格、1.25dp 圆端线宽：圆角日历框、双装订线、表头线、数字 7）。
 */
@Composable
private fun MinimalWeekCalendarIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val sx = size.width / 12f
        val sy = size.height / 12f
        val unit = minOf(sx, sy)
        val lineStyle = Stroke(
            width = MinimalUsageCardMetrics.periodIconLineWidth.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        val body = Path().apply {
            addRoundRect(
                RoundRect(
                    rect = Rect(1.6f * sx, 2.4f * sy, 10.4f * sx, 10.5f * sy),
                    cornerRadius = CornerRadius(1.7f * unit),
                ),
            )
        }
        drawPath(body, color = color, style = lineStyle)
        val structure = Path().apply {
            moveTo(4.2f * sx, 1.2f * sy)
            lineTo(4.2f * sx, 3.4f * sy)
            moveTo(7.8f * sx, 1.2f * sy)
            lineTo(7.8f * sx, 3.4f * sy)
            moveTo(1.6f * sx, 4.7f * sy)
            lineTo(10.4f * sx, 4.7f * sy)
        }
        drawPath(structure, color = color, style = lineStyle)
        val seven = Path().apply {
            moveTo(4.8f * sx, 5.9f * sy)
            lineTo(7.8f * sx, 5.9f * sy)
            lineTo(6.1f * sx, 9.3f * sy)
        }
        drawPath(
            seven,
            color = color,
            style = Stroke(width = 1.15f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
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
 * - 中文按全角字预留行宽：混合名两行合计目标至少 [aliasMinMixedChineseChars] 个全角汉字，
 *   纯中文两行合计目标至少 [aliasMinPureChineseChars] 个；单行按最多 [aliasMinLineChars]
 *   个全角字的宽度预留，两行容量覆盖上述目标。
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
 * 1. 初始字号按最长英文词与最小中文行宽估算，并预留 2% 宽度余量；字距随 ratio 缩放；
 * 2. 以两行 Ellipsis 排版仿真（与真实 Text 一致），优先缩小到全文完整显示；
 * 3. 物理可读下限为 [MinimalUsageCardMetrics.aliasMinPhysicalFontDp] dp（10dp）：
 *    下限处仍放不下全文时，接受“所有拉丁单词整词可见 + 无孤字 + 中文达目标”
 *    （混合名 ≥3 个全角汉字，纯中文 ≥6 个）；
 * 4. 仅当单个最长英文词在 10dp 下限仍放不下时，允许继续缩到极端下限
 *    [MinimalUsageCardMetrics.aliasExtremeMinPhysicalFontDp] dp（4dp）保整词不拆；
 * 5. 若物理下限内确实无法同时满足（如两个长英文词占满两行），在不拆词/无孤字
 *    前提下取可见汉字最多、其次字号最大的兜底方案（文档有边界说明）。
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
    val longestWordWidthPx = MinimalAliasWordRegex.findAll(name)
        .maxOfOrNull { singleLineWidth(it.value, baseStyle) }
        ?: 0
    // 始终留 2% 宽度余量：TextMeasurer 估计与 Compose 实际排版在临界宽度上可能差 1px，
    // 避免“估计刚好放下、实际末字被省略/拆行”。
    fun safeRatio(widthPx: Int): Float = if (widthPx > 0) {
        ((availablePx * 0.98f) / widthPx.toFloat()).coerceAtMost(1f)
    } else {
        1f
    }
    val maxRatio = safeRatio(minLineWidthPx)
    val wordFitRatio = safeRatio(longestWordWidthPx)
    val fontScale = density.fontScale.coerceAtLeast(0.1f)
    val basePhysicalFontDp = baseStyle.fontSize.value * fontScale
    val readableFloorRatio = (MinimalUsageCardMetrics.aliasMinPhysicalFontDp /
        basePhysicalFontDp).coerceAtLeast(0.05f)
    val extremeFloorRatio = (MinimalUsageCardMetrics.aliasExtremeMinPhysicalFontDp /
        basePhysicalFontDp).coerceAtLeast(0.05f).coerceAtMost(readableFloorRatio)
    // 仅当单个最长英文词在 10dp 可读下限处仍放不下时，才允许继续缩到极端下限（4dp）保整词；
    // 普通混合名（含多个长英文词）始终在 10dp 下限内取“整词 + 最多可见汉字”的结果。
    val wordForcesBelowReadableFloor = wordFitRatio < readableFloorRatio - 0.0001f
    val hardFloorRatio = if (wordForcesBelowReadableFloor) extremeFloorRatio else readableFloorRatio
    val upperRatio = minOf(1f, maxRatio, wordFitRatio)
    var ratio = upperRatio.coerceAtLeast(hardFloorRatio)
    var style = aliasStyleAt(baseStyle, ratio)

    val words = MinimalAliasWordRegex.findAll(name).map { it.value }.toList()
    val cjkCount = name.count { it.isFullWidthCjk() }
    val targetCjk = if (words.isNotEmpty()) {
        minOf(MinimalUsageCardMetrics.aliasMinMixedChineseChars, cjkCount)
    } else {
        minOf(MinimalUsageCardMetrics.aliasMinPureChineseChars, cjkCount)
    }
    // 兜底：在“整词不拆 + 无孤字”硬约束内优先可见汉字最多，其次取更大字号。
    var fallbackStyle: TextStyle? = null
    var fallbackCjk = -1
    var fallbackRatio = -1f

    repeat(48) {
        // 与真实 Text 一样使用 Ellipsis 测量：Clip 在超宽时仍会把整行报告为可见，
        // 导致误判“完整显示”而停在临界字号（实际首屏末字被省略或拆行）。
        val layout = measure(
            text = AnnotatedString(name),
            style = style,
            overflow = TextOverflow.Ellipsis,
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
            !layout.isLineEllipsized(lastLine) &&
            layout.getLineEnd(lastLine, visibleEnd = true) >= name.length
        val visibleCjk = visibleLines.sumOf { line -> line.count { it.isFullWidthCjk() } }
        val allWordsVisible = words.all { word -> visibleLines.any { it.contains(word) } }
        val orphanFree = visibleLines.size <= 1 || visibleLines.all { line ->
            line.count { !it.isWhitespace() } >= 2
        }
        if (allWordsVisible && orphanFree) {
            if (visibleCjk > fallbackCjk || (visibleCjk == fallbackCjk && ratio > fallbackRatio)) {
                fallbackStyle = style
                fallbackCjk = visibleCjk
                fallbackRatio = ratio
            }
            // 优先通过小幅缩字争取全文完整显示（保留既有短名/混合名观感）。
            if (fullyVisible) return style
            // 物理可读下限（10dp，或长词强制下的极端下限）处仍放不下全文时，
            // 接受“整词完整 + 无孤字 + 达到中文目标”。
            if (visibleCjk >= targetCjk && ratio <= readableFloorRatio + 0.0001f) return style
        }
        val atHardFloor = ratio <= hardFloorRatio + 0.0001f
        if (atHardFloor) return fallbackStyle ?: style
        val nextRatio = (ratio * 0.94f).coerceAtLeast(hardFloorRatio)
        if (nextRatio >= ratio - 0.0001f) return fallbackStyle ?: style
        ratio = nextRatio
        style = aliasStyleAt(baseStyle, ratio)
    }
    return fallbackStyle ?: style
}

private fun aliasStyleAt(base: TextStyle, ratio: Float): TextStyle {
    if (ratio >= 0.999f) return base
    val fontSize = (base.fontSize.value * ratio).coerceAtLeast(1f)
    val lineHeight = (base.lineHeight.value * ratio).coerceAtLeast(fontSize * 1.12f)
    // 字距也必须随 ratio 缩放：否则长单词的固定 0.1sp 字距不缩小，
    // 会让用于估算的单词宽度偏小，实际排版在临界处把末字挤出槽位或拆词。
    val letterSpacing = if (base.letterSpacing.isSpecified) {
        (base.letterSpacing.value * ratio).sp
    } else {
        base.letterSpacing
    }
    return base.copy(
        fontSize = fontSize.sp,
        lineHeight = lineHeight.sp,
        letterSpacing = letterSpacing,
    )
}

/**
 * 余额/积分卡内容：总额在卡片内容区水平居中，充值/赠金构成小字贴内容区右下角并右对齐。
 * 三者宽度在同一内容区内协商（纯几何、无叠加）：
 * - 总额上限 = 内容宽 − 2 ×（logo 触控宽 + 别名最小保留宽 + 左右间距），大额时总额先缩字再尾截断；
 * - 身份区（logo + 别名）可用宽 = 总额左缘 − 左右间距，别名超出时由既有缩字 / 尾截断兜底；
 * - 构成小字可用宽 = 内容宽 − 总额右缘 − 净距，先缩字再尾截断，水平方向恒有净距、绝不压到总额。
 */
@Composable
private fun MinimalBalanceContent(
    card: CredentialCardUi,
    hasFailure: Boolean,
    onRefresh: () -> Unit,
    balance: MinimalBalance,
    contentWidthPx: Int,
    density: Density,
    aliasWidthCapPx: Int? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val measurer = rememberTextMeasurer()
    val amountStyle = MyTokenType.minimalBalanceAmount
    val compStyle = MyTokenType.minimalBalanceComposition
    val composition = balance.compositionText
    val gapPx = with(density) { MinimalUsageCardMetrics.leftRightGap.roundToPx() }
    val logoPx = with(density) { MinimalUsageCardMetrics.logoButtonWidth.roundToPx() }
    val minIdentityPx = logoPx + with(density) {
        MinimalUsageCardMetrics.balanceAliasMinSlot.roundToPx()
    }
    val spacingPx = with(density) {
        MinimalUsageCardMetrics.balanceCompositionSpacing.roundToPx()
    }
    val amountText = remember(balance.amountText, colors.muted) {
        balanceAmountAnnotated(balance, colors.muted)
    }
    val amountNaturalPx = remember(amountText, amountStyle, measurer, density) {
        measurer.measure(
            text = amountText,
            style = amountStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
    }
    val maxAmountPx = (contentWidthPx - 2 * (minIdentityPx + gapPx)).coerceAtLeast(0)
    val amountWidthPx = minOf(amountNaturalPx, maxAmountPx)
    // 总额居中时左右两侧等宽；取整后两侧各留 sidePx（向下取整），身份区与构成小字
    // 都按这个保守值限宽，保证与总额恒有 ≥ 间距 / 净距，不受居中取整方向影响。
    val sidePx = (contentWidthPx - amountWidthPx) / 2
    val identityWidthPx = (sidePx - gapPx).coerceAtLeast(0)
    val compositionAvailablePx = (sidePx - spacingPx).coerceAtLeast(0)
    val compositionNaturalPx = remember(composition, compStyle, measurer, density) {
        composition?.let { measurer.singleLineWidth(it, compStyle) } ?: 0
    }
    val fittedAmountStyle = fitSingleLineStyle(
        base = amountStyle,
        measuredWidthPx = amountNaturalPx,
        availablePx = amountWidthPx,
        minFontSizeSp = MinimalUsageCardMetrics.balanceAmountMinFontSp,
    )
    val fittedCompositionStyle = fitSingleLineStyle(
        base = compStyle,
        measuredWidthPx = compositionNaturalPx,
        availablePx = compositionAvailablePx,
        minFontSizeSp = MinimalUsageCardMetrics.balanceCompositionMinFontSp,
    )
    Box(modifier = modifier.testTag("minimal_balance_row")) {
        MinimalLeftCluster(
            card = card,
            hasFailure = hasFailure,
            onRefresh = onRefresh,
            aliasWidthCapPx = aliasWidthCapPx,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .width(with(density) { identityWidthPx.toDp() }),
        )
        // 余额大字与构成已进入卡片总述：各自清除子语义避免 TalkBack 重复朗读，
        // 但不能连同左侧 logo 一起清掉（logo 仍是独立的「刷新」无障碍入口）。
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(with(density) { amountWidthPx.toDp() })
                .clearAndSetSemantics { },
            contentAlignment = Alignment.Center,
        ) {
            MinimalBalanceAmount(
                balance = balance,
                amountText = amountText,
                style = fittedAmountStyle,
            )
        }
        if (composition != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = MinimalUsageCardMetrics.balanceCompositionBottomInset)
                    .clearAndSetSemantics { },
            ) {
                Text(
                    text = composition,
                    modifier = Modifier
                        .widthIn(max = with(density) { compositionAvailablePx.toDp() })
                        .testTag("minimal_balance_composition"),
                    style = fittedCompositionStyle,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 总额带单位前后缀（币种符号 / 未知单位）的小字号标注，供测量与渲染共用同一份富文本。 */
private fun balanceAmountAnnotated(balance: MinimalBalance, markColor: Color): AnnotatedString {
    val parts = splitBalanceAmount(balance.amountText)
    val markSpan = SpanStyle(
        fontSize = 0.6.em,
        fontWeight = FontWeight(650),
        color = markColor,
    )
    return buildAnnotatedString {
        if (parts.prefix.isNotEmpty()) {
            withStyle(markSpan) { append(parts.prefix) }
        }
        append(parts.core)
        if (parts.suffix.isNotEmpty()) {
            append(" ")
            withStyle(markSpan) { append(parts.suffix) }
        }
    }
}

@Composable
private fun MinimalBalanceAmount(
    balance: MinimalBalance,
    amountText: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    Text(
        text = amountText,
        modifier = modifier
            .currencyValueSemantics(balance.value, balance.currencyCode)
            .testTag("minimal_balance_amount"),
        style = style,
        color = colors.ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
