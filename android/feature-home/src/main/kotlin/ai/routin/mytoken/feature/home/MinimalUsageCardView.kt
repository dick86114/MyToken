package ai.routin.mytoken.feature.home

import android.widget.Toast
import ai.routin.mytoken.core.ui.MyTokenMotion
import ai.routin.mytoken.core.ui.MyTokenSurface
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.MyTokenVisualPolicy
import ai.routin.mytoken.core.ui.ProviderLogoPlate
import ai.routin.mytoken.core.ui.myTokenPressScale
import ai.routin.mytoken.core.ui.rememberMyTokenMotionEnabled
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.usage.RefreshStatus
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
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

/** 极简单行卡尺寸：整卡高 48dp，头像/刷新保持 ≥40dp 触控宽度。 */
internal object MinimalUsageCardMetrics {
    val cardMinHeight = 48.dp
    val cardHorizontalPadding = 2.dp
    val logoButtonWidth = 44.dp
    val refreshButtonWidth = 40.dp
    val avatarSize = 24.dp
    val avatarShapeRadius = 7.dp
    val columnSpacing = 6.dp
    val columnSpacingDense = 3.dp
    val columnTopSpacing = 2.dp
    val columnStackGap = 1.dp
    val columnTopMinHeight = 14.dp
    val barHeight = 5.dp
    val barRadius = 2.5.dp
    val balanceGap = 8.dp
    val balanceStackGap = 1.dp
    val failureBadgeSize = 13.dp
    val refreshIconSize = 16.dp
    val refreshSpinnerSize = 12.dp
    val aliasHorizontalPadding = 2.dp
    val usageStartPadding = 2.dp

    /** 别名至少保留约 6 个可见字符（必要时两行合计），避免被截到 2–3 字符。 */
    const val minAliasChars = 6

    /** 别名最多占可用文字宽度的 34%，其余让给用量列（短别名仍完整显示）。 */
    const val aliasMaxShare = 0.34f
}

/** 极简卡字体统一来自 core-ui 的 [MyTokenType] token，不在 feature 内联字号。 */

/**
 * 极简单行卡（第三档密度，触屏适配）：
 * 一行从左到右 = 供应商 logo（点击进官网/失败详情）→ 别名 → 常驻紧凑刷新 → 用量列。
 * 不显示状态圆点，也不显示分享/跳转按钮；进度只以短横条长度与健康度颜色表达。
 */
@Composable
internal fun MinimalUsageCard(
    card: CredentialCardUi,
    onOpen: () -> Unit,
    onRefresh: () -> Unit,
    onShowFailure: () -> Unit,
    modifier: Modifier = Modifier,
    flat: Boolean = false,
    now: Instant = Instant.now(),
) {
    val colors = MyTokenThemeTokens.colors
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
    val isEmptyWindows = content is MinimalCardContent.Windows &&
        content.columns.isEmpty() &&
        content.trailingBalance == null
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
        shape = RoundedCornerShape(MyTokenVisualPolicy.outerRadiusDp),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val layoutDensity = LocalDensity.current
            val measurer = rememberTextMeasurer()
            val aliasStyle = remember {
                MyTokenType.label.copy(fontWeight = FontWeight(650))
            }
            val alias = card.credential.name
            val aliasFullWidthPx = remember(alias, aliasStyle, measurer) {
                measurer.singleLineWidth(alias, aliasStyle)
            }
            // 两行布局时每行至少容纳一半可见字符（+ 省略号），合计保证至少 6 字符可读。
            val aliasMinLineChars = (MinimalUsageCardMetrics.minAliasChars + 1) / 2
            val aliasMinPerLinePx = remember(alias, aliasStyle, measurer) {
                val codePoints = alias.codePointCount(0, alias.length)
                if (codePoints <= aliasMinLineChars) {
                    aliasFullWidthPx
                } else {
                    val end = alias.offsetByCodePoints(0, aliasMinLineChars)
                    measurer.singleLineWidth(alias.substring(0, end) + "…", aliasStyle)
                }
            }
            val aliasPadPx = with(layoutDensity) {
                MinimalUsageCardMetrics.aliasHorizontalPadding.roundToPx()
            } * 2
            val fixedPx = with(layoutDensity) {
                MinimalUsageCardMetrics.logoButtonWidth.roundToPx() +
                    MinimalUsageCardMetrics.refreshButtonWidth.roundToPx() +
                    MinimalUsageCardMetrics.cardHorizontalPadding.roundToPx() * 2 +
                    MinimalUsageCardMetrics.usageStartPadding.roundToPx() +
                    aliasPadPx
            }
            val availableAliasPx = (constraints.maxWidth - fixedPx).coerceAtLeast(0)
            val aliasSharePx = (availableAliasPx * MinimalUsageCardMetrics.aliasMaxShare).toInt()
            // 别名在 40% 份额内尽量多展示，必要时允许两行；窄屏/大字体优先保住 6 字符可读下限。
            val aliasTextTargetPx = minOf(
                aliasFullWidthPx,
                maxOf(aliasMinPerLinePx, aliasSharePx),
            ).coerceAtMost(availableAliasPx)
            val aliasWidth = with(layoutDensity) {
                (aliasTextTargetPx + aliasPadPx).toDp()
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = MinimalUsageCardMetrics.cardMinHeight)
                    .padding(horizontal = MinimalUsageCardMetrics.cardHorizontalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MinimalLogoButton(
                    card = card,
                    providerName = providerName,
                    hasFailure = hasFailure,
                    onShowFailure = onShowFailure,
                )
                Box(
                    modifier = Modifier
                        .width(aliasWidth)
                        .clearAndSetSemantics { },
                ) {
                    Text(
                        text = alias,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MinimalUsageCardMetrics.aliasHorizontalPadding)
                            .testTag("credential_name_${card.credential.id}"),
                        style = aliasStyle,
                        color = colors.ink,
                        // 别名至少 6 字符可读（必要时两行），超出两行才省略，卡片高度自适应。
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                MinimalRefreshButton(
                    card = card,
                    health = health,
                    onRefresh = onRefresh,
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = MinimalUsageCardMetrics.usageStartPadding),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    when {
                        showsSkeleton -> MinimalSkeleton()
                        content is MinimalCardContent.Balance -> MinimalBalanceRow(content.balance)
                        isEmptyWindows -> MinimalStatusText(text = emptyVisualText)
                        content is MinimalCardContent.Windows -> MinimalWindowColumnsRow(
                            columns = content.columns,
                            trailingBalance = content.trailingBalance,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MinimalLogoButton(
    card: CredentialCardUi,
    providerName: String,
    hasFailure: Boolean,
    onShowFailure: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val credential = card.credential
    val action = MinimalUsageCardPresentation.logoAction(hasFailure, credential)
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
            if (hasFailure) {
                MinimalFailureBadge(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 4.dp, y = (-4).dp)
                        .testTag("minimal_logo_failure_badge_${credential.id}"),
                )
            }
        }
    }
    val baseModifier = Modifier
        .size(
            width = MinimalUsageCardMetrics.logoButtonWidth,
            height = MinimalUsageCardMetrics.cardMinHeight,
        )
        .testTag("minimal_logo_${credential.id}")
    val clickModifier = when (action) {
        MinimalLogoAction.FailureDetails -> baseModifier
            .semantics { contentDescription = "查看刷新失败详情" }
            .clickable(role = Role.Button, onClick = onShowFailure)

        is MinimalLogoAction.OpenUrl -> baseModifier
            .semantics { contentDescription = "打开 $providerName 官网" }
            .clickable(role = Role.Button) {
                runCatching { uriHandler.openUri(action.url) }.onFailure {
                    Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
                }
            }

        MinimalLogoAction.Disabled -> baseModifier
    }
    Box(modifier = clickModifier, contentAlignment = Alignment.Center) {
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
            .border(1.dp, colors.surface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "!",
            modifier = Modifier.clearAndSetSemantics { },
            style = MyTokenType.minimalFailureBadge.copy(color = Color.White),
        )
    }
}

@Composable
private fun MinimalRefreshButton(
    card: CredentialCardUi,
    health: UsageCardHealth,
    onRefresh: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val enabled = card.status != RefreshStatus.Loading && card.credential.isEnabled
    val refreshTone = usageCardRefreshTone(card, health)
    Box(
        modifier = Modifier
            .size(
                width = MinimalUsageCardMetrics.refreshButtonWidth,
                height = MinimalUsageCardMetrics.cardMinHeight,
            )
            .testTag("credential_refresh_${card.credential.id}")
            .semantics { contentDescription = "刷新 ${card.credential.name}" }
            .clickable(enabled = enabled, role = Role.Button, onClick = onRefresh),
        contentAlignment = Alignment.Center,
    ) {
        if (card.status == RefreshStatus.Loading) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(MinimalUsageCardMetrics.refreshSpinnerSize)
                    .testTag("credential_refresh_icon_${card.credential.id}"),
                strokeWidth = 1.8.dp,
            )
        } else {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = null,
                tint = when (refreshTone) {
                    UsageCardHealth.Warning -> colors.warningFill
                    UsageCardHealth.Critical, UsageCardHealth.Failed -> colors.criticalFill
                    else -> colors.muted
                },
                modifier = Modifier
                    .size(MinimalUsageCardMetrics.refreshIconSize)
                    .testTag("credential_refresh_icon_${card.credential.id}"),
            )
        }
    }
}

@Composable
private fun MinimalSkeleton() {
    val colors = MyTokenThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp)
            .testTag("minimal_card_skeleton"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(2) { index ->
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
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
                        .clip(RoundedCornerShape(4.dp))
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
    trailingBalance: MinimalTrailingBalance?,
) {
    val columnSpacing = if (columns.size >= 4) {
        MinimalUsageCardMetrics.columnSpacingDense
    } else {
        MinimalUsageCardMetrics.columnSpacing
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // 展示文本已汇总进卡片总述；清除子语义避免 TalkBack 重复朗读。
            .clearAndSetSemantics { testTag = "minimal_usage_columns" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(columnSpacing),
    ) {
        columns.forEach { column ->
            MinimalWindowColumn(
                column = column,
                modifier = Modifier.weight(1f),
            )
        }
        if (trailingBalance != null) {
            MinimalTrailingBalanceView(trailingBalance)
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
    val labelStyle = MyTokenType.minimalColumnLabel
    val resetStyle = MyTokenType.minimalColumnReset
    val valueStyle = MyTokenType.minimalColumnValue
    val isProgress = column.presentation == UsageMetricPresentation.Progress
    val valueText = column.valueText ?: "—"
    // 整列视觉文本会被卡片可点击节点的合并语义吸收；卡片总述包含完整百分比与倒计时，
    // 进度条仅为装饰、不带语义，因此 TalkBack 不会重复朗读。
    BoxWithConstraints(
        modifier = modifier.testTag("minimal_column_${column.id}"),
    ) {
        val availablePx = constraints.maxWidth
        val labelWidth = remember(column.title, labelStyle, measurer) {
            measurer.singleLineWidth(column.title, labelStyle)
        }
        val resetText = column.resetText
        val resetWidth = remember(resetText, resetStyle, measurer) {
            resetText?.let { measurer.singleLineWidth(it, resetStyle) } ?: 0
        }
        val valueWidth = remember(valueText, valueStyle, measurer) {
            if (isProgress) 0 else measurer.singleLineWidth(valueText, valueStyle)
        }
        val gapPx = with(LocalDensity.current) { 2.dp.toPx() }.toInt()
        // 列宽不足（窄屏或系统字体放大）时按优先级收缩：
        // 1) 进度列隐藏倒计时，保留周期标签与短横条；2) 数值列把数值收到标签下方；
        // 3) 标签/数值仍放不下时等比缩小字号，避免截断、重叠或挤出屏幕。
        val showReset = isProgress && resetText != null && resetWidth > 0 &&
            labelWidth + gapPx + resetWidth <= availablePx
        val valueOnSameRow = !isProgress && labelWidth + gapPx + valueWidth <= availablePx
        val fittedLabelStyle = fitSingleLineStyle(labelStyle, labelWidth, availablePx)
        Column(modifier = Modifier.fillMaxWidth()) {
            when {
                isProgress -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = MinimalUsageCardMetrics.columnTopMinHeight),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = column.title,
                            modifier = Modifier.testTag("minimal_label_${column.id}"),
                            style = fittedLabelStyle,
                            color = colors.muted,
                            maxLines = 1,
                        )
                        if (showReset) {
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = resetText,
                                modifier = Modifier.testTag("minimal_reset_${column.id}"),
                                style = resetStyle,
                                color = colors.muted,
                                maxLines = 1,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(MinimalUsageCardMetrics.columnTopSpacing))
                    MinimalProgressBar(
                        percent = progressPercent(column.metric),
                        tone = CompactUsageCardPresentation.tone(column.metric),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("minimal_bar_${column.id}"),
                    )
                }

                valueOnSameRow -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = MinimalUsageCardMetrics.columnTopMinHeight),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = column.title,
                            modifier = Modifier.testTag("minimal_label_${column.id}"),
                            style = fittedLabelStyle,
                            color = colors.muted,
                            maxLines = 1,
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = valueText,
                            modifier = Modifier
                                .padding(start = 2.dp)
                                .testTag("minimal_value_${column.id}"),
                            style = valueStyle,
                            color = colors.ink,
                            maxLines = 1,
                        )
                    }
                }

                else -> {
                    Text(
                        text = column.title,
                        modifier = Modifier.testTag("minimal_label_${column.id}"),
                        style = fittedLabelStyle,
                        color = colors.muted,
                        maxLines = 1,
                    )
                    Spacer(modifier = Modifier.height(MinimalUsageCardMetrics.columnStackGap))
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
}

private fun TextMeasurer.singleLineWidth(text: String, style: TextStyle): Int =
    measure(
        text = AnnotatedString(text),
        style = style,
        maxLines = 1,
        softWrap = false,
    ).size.width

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
private fun MinimalProgressBar(
    percent: Double?,
    tone: UsageMetricTone,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val motionEnabled = rememberMyTokenMotionEnabled()
    val target = ((percent ?: 0.0).coerceIn(0.0, 100.0) / 100.0).toFloat()
    val animated by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(
            durationMillis = MyTokenMotion.ringDurationMillis(motionEnabled),
        ),
        label = "minimalProgressBar",
    )
    val fillColor = when (tone) {
        UsageMetricTone.Normal -> colors.positiveFill
        UsageMetricTone.Warning -> colors.warningFill
        UsageMetricTone.Critical -> colors.criticalFill
    }
    val shape = RoundedCornerShape(MinimalUsageCardMetrics.barRadius)
    Box(
        modifier = modifier
            .height(MinimalUsageCardMetrics.barHeight)
            .clip(shape)
            .background(colors.track),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animated.coerceIn(0f, 1f))
                .fillMaxHeight()
                .clip(shape)
                .background(fillColor),
        )
    }
}

@Composable
private fun MinimalTrailingBalanceView(balance: MinimalTrailingBalance) {
    val colors = MyTokenThemeTokens.colors
    Row(
        modifier = Modifier.testTag("minimal_trailing_balance"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "余额",
            style = MyTokenType.minimalColumnReset,
            color = colors.muted,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = balance.amountText,
            modifier = Modifier
                .currencyValueSemantics(balance.value, balance.currencyCode)
                .testTag("minimal_trailing_balance_amount"),
            style = MyTokenType.minimalColumnValue,
            color = colors.ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun MinimalBalanceRow(balance: MinimalBalance) {
    val colors = MyTokenThemeTokens.colors
    val measurer = rememberTextMeasurer()
    val amountStyle = MyTokenType.minimalBalanceAmount
    val compStyle = MyTokenType.minimalBalanceComposition
    val composition = balance.compositionText
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            // 余额大字与构成已进入卡片总述，清除子语义避免重复朗读。
            .clearAndSetSemantics { testTag = "minimal_balance_row" },
    ) {
        val availablePx = constraints.maxWidth
        val gapPx = with(LocalDensity.current) {
            MinimalUsageCardMetrics.balanceGap.toPx()
        }.toInt()
        val amountWidth = remember(balance.amountText, amountStyle, measurer) {
            measurer.measure(
                AnnotatedString(balance.amountText),
                amountStyle,
                maxLines = 1,
            ).size.width
        }
        val compositionWidth = remember(composition, compStyle, measurer) {
            composition?.let {
                measurer.measure(
                    AnnotatedString(it),
                    compStyle,
                    maxLines = 1,
                ).size.width
            } ?: 0
        }
        // 常规宽度下一行「余额大字 + 构成小字」；窄屏或大字体放不下时上下排列，不截断构成。
        val fittedAmountStyle = fitSingleLineStyle(amountStyle, amountWidth, availablePx)
        val fitsOneRow = composition == null || amountWidth + gapPx + compositionWidth <= availablePx
        if (fitsOneRow) {
            Row(verticalAlignment = Alignment.CenterVertically) {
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
