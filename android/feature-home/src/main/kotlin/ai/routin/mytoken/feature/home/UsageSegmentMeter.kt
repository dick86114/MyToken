package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenMotion
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.rememberMyTokenMotionEnabled
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal const val SegmentCells = 12

/** 分段刻度条配色：简洁 / 完整 / 极简共用同一套点亮色与轨道色 token。 */
internal data class UsageSegmentMeterPalette(
    val lit: Color,
    val track: Color,
)

@Composable
@ReadOnlyComposable
internal fun usageSegmentMeterPalette(tone: UsageMetricTone): UsageSegmentMeterPalette {
    val colors = MyTokenThemeTokens.colors
    val litColor = when (tone) {
        UsageMetricTone.Warning -> colors.warningFill
        UsageMetricTone.Critical -> colors.criticalFill
        // 正常刻度跟随主题 accent，替代此前的黑/白墨色。
        UsageMetricTone.Normal -> colors.actionFill
    }
    return UsageSegmentMeterPalette(lit = litColor, track = themeGaugeTickColor())
}

/**
 * 主机面板式分段进度条：12 格刻度，对应设计稿的硬件仪表。
 *
 * 默认参数保持简洁 / 完整 / 详情档的既有外观与像素输出；极简卡只传入尺寸与
 * 无框样式参数（仍复用同一 12 格绘制逻辑与 [usageSegmentMeterPalette] 颜色）。
 */
@Composable
internal fun UsageSegmentMeter(
    percent: Double?,
    tone: UsageMetricTone,
    modifier: Modifier = Modifier,
    height: Dp = 9.dp,
    framed: Boolean = true,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = usageSegmentMeterPalette(tone)
    val litColor = palette.lit
    val tickColor = palette.track
    val clamped = ((percent ?: 0.0).coerceIn(0.0, 100.0)).toFloat()
    val motionEnabled = rememberMyTokenMotionEnabled()
    val animatedPercent by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(
            durationMillis = MyTokenMotion.ringDurationMillis(motionEnabled),
        ),
        label = "usageSegmentMeter",
    )
    val fill = UsageSegmentMeterGeometry.fill(animatedPercent)
    var rowModifier = modifier
        .fillMaxWidth()
        .height(height)
    if (framed) {
        val shape = RoundedCornerShape(4.dp)
        rowModifier = rowModifier
            .clip(shape)
            .background(colors.subtle)
            .border(1.dp, colors.line, shape)
            .padding(2.dp)
    }
    Row(
        modifier = rowModifier.testTag("usage_segment_meter"),
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        repeat(SegmentCells) { index ->
            val cellColor = if (index < fill.fullSegments) litColor else tickColor
            val partialFraction = if (index == fill.fullSegments) fill.partialFraction else 0f
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(1.dp))
                    .background(cellColor),
            ) {
                // 部分格在格子内部裁切，从左侧按比例填充，不溢出到相邻格。
                if (partialFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(partialFraction)
                            .fillMaxHeight()
                            .background(litColor),
                    )
                }
            }
        }
    }
}

internal data class UsageMeterSegment(
    val weight: Double,
    val color: Color,
)

/** 三段 Token 构成的分段条：与用量条共用 12 格硬件面板样式。 */
@Composable
internal fun UsageMultiSegmentMeter(
    segments: List<UsageMeterSegment>,
    modifier: Modifier = Modifier,
    height: Dp = 11.dp,
) {
    val colors = MyTokenThemeTokens.colors
    val motionEnabled = rememberMyTokenMotionEnabled()
    val weights = segments.map { segment ->
        animateFloatAsState(
            targetValue = segment.weight.coerceAtLeast(0.0).toFloat(),
            animationSpec = tween(
                durationMillis = MyTokenMotion.ringDurationMillis(motionEnabled),
            ),
            label = "usageMultiSegmentMeter",
        ).value
    }
    val total = weights.sum()
    val cellColors = MutableList(SegmentCells) { colors.track }
    if (total > 0f) {
        var boundary = 0
        var cumulative = 0f
        weights.forEachIndexed { index, weight ->
            cumulative += weight
            val next = ((cumulative / total) * SegmentCells)
                .roundToInt()
                .coerceIn(boundary, SegmentCells)
            for (cell in boundary until next) {
                cellColors[cell] = segments[index].color
            }
            boundary = next
        }
    }
    val shape = RoundedCornerShape(4.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(colors.subtle)
            .border(1.dp, colors.line, shape)
            .padding(2.dp)
            .testTag("usage_token_meter"),
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        repeat(SegmentCells) { index ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(1.dp))
                    .background(cellColors[index]),
            )
        }
    }
}

/**
 * 余额构成的分段条：左段主题 accent 表示充值/现金，右段主题刻度色表示赠送。
 * [primaryWeight] 为 null 时整条回到主题刻度色（没有可拆分的构成）。
 */
@Composable
internal fun UsageCompositionMeter(
    primaryWeight: Double?,
    modifier: Modifier = Modifier,
    height: Dp = 9.dp,
) {
    val colors = MyTokenThemeTokens.colors
    val secondaryColor = themeGaugeTickColor()
    val motionEnabled = rememberMyTokenMotionEnabled()
    val target = (primaryWeight ?: 0.0).coerceIn(0.0, 1.0).toFloat()
    val animatedWeight by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(
            durationMillis = MyTokenMotion.ringDurationMillis(motionEnabled),
        ),
        label = "usageCompositionMeter",
    )
    val primaryCells = if (primaryWeight == null) {
        0
    } else {
        (animatedWeight * SegmentCells).roundToInt().coerceIn(0, SegmentCells)
    }
    val shape = RoundedCornerShape(4.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(colors.subtle)
            .border(1.dp, colors.line, shape)
            .padding(2.dp)
            .testTag("usage_composition_meter"),
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        repeat(SegmentCells) { index ->
            val color = when {
                primaryWeight == null -> secondaryColor
                index < primaryCells -> colors.actionFill
                else -> secondaryColor
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(1.dp))
                    .background(color),
            )
        }
    }
}
