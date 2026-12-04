package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenMotion
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.rememberMyTokenMotionEnabled
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.Text
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.floor

/** 主机面板式仪表：270° 内 12 段刻度，外圈表框、内圈轴心。 */
private const val SegmentCount = 12
private const val ArcStartAngle = 135f
private const val ArcSweepAngle = 270f
private const val SegmentSweepAngle = 18.1f
private const val SegmentGapDegrees = 2.2f
private const val BezelRadiusRatio = 31.4f / 64f
private const val SegmentRadiusRatio = 26f / 64f
private const val HubRadiusRatio = 17.2f / 64f
private const val SegmentStrokeRatio = 6f / 64f
private const val HairlineRatio = 0.9f / 64f
private const val SegmentHighlightRadiusRatio = 27.4f / 64f
private const val SegmentHighlightSweep = 15.1f
private const val SegmentHighlightInset = 1.5f

/** 非零极小值也要能看到的最小部分弧（与 macOS/Web 对齐）。 */
private const val MinimumPartialSweepAngle = 1.5f

/** 一次填充结果：完整点亮的段数，以及最后一段的部分弧角度。 */
internal data class UsageRingFill(
    val fullSegments: Int,
    val partialSweepDegrees: Float,
)

/**
 * 聚焦环几何，与 macOS `FocusRingGeometry.fill`、Web `ringFill` 保持一致：
 * percent 先 clamp 到 0…100，value = percent / 100 × 12；
 * full = floor(value) 段全亮，剩余 frac 绘制为下一段的部分弧。
 */
internal object UsageRingGeometry {
    fun fill(percent: Float): UsageRingFill {
        val safe = if (!percent.isFinite()) 0.0 else percent.toDouble().coerceIn(0.0, 100.0)
        val value = safe / 100.0 * SegmentCount
        val fullSegments = floor(value).toInt().coerceIn(0, SegmentCount)
        val fraction = value - fullSegments
        val partialSweep = if (fullSegments < SegmentCount && fraction > 0.0) {
            (fraction * SegmentSweepAngle).coerceIn(
                MinimumPartialSweepAngle.toDouble(),
                SegmentSweepAngle.toDouble(),
            ).toFloat()
        } else {
            0f
        }
        return UsageRingFill(fullSegments = fullSegments, partialSweepDegrees = partialSweep)
    }

    fun segmentStartAngle(index: Int): Float =
        ArcStartAngle + index * (ArcSweepAngle / SegmentCount) + SegmentGapDegrees

    /** 未点亮连续轨道的终点：135 + 270 - 2.2。 */
    val unlitTrackEndAngle: Float
        get() = ArcStartAngle + ArcSweepAngle - SegmentGapDegrees

    /** 未点亮轨道从「部分弧结束处」开始；percent = 0 时就是第 0 格起点。 */
    fun unlitTrackStartAngle(fill: UsageRingFill): Float =
        segmentStartAngle(fill.fullSegments) + fill.partialSweepDegrees

    /** 部分段高光沿用整段的两端 1.5° 内缩，空间不足时不画。 */
    fun partialHighlightSweep(partialSweepDegrees: Float): Float =
        (partialSweepDegrees - 2f * SegmentHighlightInset)
            .coerceIn(0f, SegmentHighlightSweep)
}

@Composable
internal fun UsageArcGauge(
    percent: Double?,
    tone: UsageMetricTone,
    diameter: Dp,
    inactive: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    // 未点亮刻度用中性浅轨道色，和已点亮的主题 accent 拉开层次。
    val tickColor = colors.track
    val accent = when {
        inactive -> colors.track
        tone == UsageMetricTone.Warning -> colors.warningFill
        tone == UsageMetricTone.Critical -> colors.criticalFill
        // 低用量区间不再用黑/白墨色，改用当前主题的 accent，深浅色下都与卡片协调。
        else -> colors.actionFill
    }
    val clamped = ((percent ?: 0.0).coerceIn(0.0, 100.0)).toFloat()
    // 数值变化时弧线平滑过渡；系统关闭动画时退化为瞬间跳变。
    val motionEnabled = rememberMyTokenMotionEnabled()
    val animatedPercent by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(
            durationMillis = MyTokenMotion.ringDurationMillis(motionEnabled),
            easing = FastOutSlowInEasing,
        ),
        label = "usageArcPercent",
    )
    // 动态字体放大时同步放大仪表，避免圆心数字被 52dp 直径裁切。
    val scaledDiameter = diameter * LocalDensity.current.fontScale.coerceIn(1f, 1.35f)
    val numberStyle = when {
        scaledDiameter >= 80.dp -> MyTokenType.detailRing
        scaledDiameter >= 64.dp -> MyTokenType.ringFull
        else -> MyTokenType.ringCompact
    }
    val numberText = CompactUsageCardPresentation.compactPercentNumberText(percent)
    val contentColor = if (inactive) colors.muted else colors.ink

    Box(
        modifier = modifier.size(scaledDiameter),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val side = size.minDimension
            val center = Offset(size.width / 2f, size.height / 2f)
            val bezelRadius = side * BezelRadiusRatio
            val segmentRadius = side * SegmentRadiusRatio
            val hubRadius = side * HubRadiusRatio
            val segmentStroke = side * SegmentStrokeRatio
            val hairline = side * HairlineRatio
            val highlightRadius = side * SegmentHighlightRadiusRatio

            // 外圈表框：浅底 + 细描边 + 上下两道高光/阴影。
            drawCircle(color = colors.subtle, radius = bezelRadius, center = center)
            drawCircle(
                color = colors.line,
                radius = bezelRadius,
                center = center,
                style = Stroke(width = hairline),
            )
            drawArc(
                color = colors.surface.copy(alpha = 0.7f),
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(center.x - bezelRadius, center.y - bezelRadius),
                size = Size(bezelRadius * 2f, bezelRadius * 2f),
                style = Stroke(width = hairline, cap = StrokeCap.Round),
            )
            drawArc(
                color = colors.ink.copy(alpha = 0.08f),
                startAngle = 22f,
                sweepAngle = 136f,
                useCenter = false,
                topLeft = Offset(center.x - bezelRadius, center.y - bezelRadius),
                size = Size(bezelRadius * 2f, bezelRadius * 2f),
                style = Stroke(width = hairline, cap = StrokeCap.Round),
            )

            val fill = UsageRingGeometry.fill(animatedPercent)
            val trackEnd = UsageRingGeometry.unlitTrackEndAngle
            // 未点亮部分画成一条连续浅色弧，从部分弧结束处延伸到最后一个格子结束。
            if (fill.fullSegments < SegmentCount) {
                val trackStart = UsageRingGeometry.unlitTrackStartAngle(fill)
                drawArc(
                    color = tickColor,
                    startAngle = trackStart,
                    sweepAngle = trackEnd - trackStart,
                    useCenter = false,
                    topLeft = Offset(center.x - segmentRadius, center.y - segmentRadius),
                    size = Size(segmentRadius * 2f, segmentRadius * 2f),
                    style = Stroke(width = segmentStroke, cap = StrokeCap.Round),
                )
            }
            repeat(fill.fullSegments) { index ->
                val start = UsageRingGeometry.segmentStartAngle(index)
                drawArc(
                    color = accent,
                    startAngle = start,
                    sweepAngle = SegmentSweepAngle,
                    useCenter = false,
                    topLeft = Offset(center.x - segmentRadius, center.y - segmentRadius),
                    size = Size(segmentRadius * 2f, segmentRadius * 2f),
                    style = Stroke(width = segmentStroke, cap = StrokeCap.Round),
                )
                drawArc(
                    color = colors.surface.copy(alpha = 0.38f),
                    startAngle = start + SegmentHighlightInset,
                    sweepAngle = SegmentHighlightSweep,
                    useCenter = false,
                    topLeft = Offset(center.x - highlightRadius, center.y - highlightRadius),
                    size = Size(highlightRadius * 2f, highlightRadius * 2f),
                    style = Stroke(width = hairline * 0.9f, cap = StrokeCap.Round),
                )
            }

            // 最后一段按比例部分填充；极小非零值至少保留 1.5° 可见弧。
            if (fill.partialSweepDegrees > 0f) {
                val start = UsageRingGeometry.segmentStartAngle(fill.fullSegments)
                drawArc(
                    color = accent,
                    startAngle = start,
                    sweepAngle = fill.partialSweepDegrees,
                    useCenter = false,
                    topLeft = Offset(center.x - segmentRadius, center.y - segmentRadius),
                    size = Size(segmentRadius * 2f, segmentRadius * 2f),
                    style = Stroke(width = segmentStroke, cap = StrokeCap.Round),
                )
                val highlightSweep = UsageRingGeometry.partialHighlightSweep(fill.partialSweepDegrees)
                if (highlightSweep > 0f) {
                    drawArc(
                        color = colors.surface.copy(alpha = 0.38f),
                        startAngle = start + SegmentHighlightInset,
                        sweepAngle = highlightSweep,
                        useCenter = false,
                        topLeft = Offset(center.x - highlightRadius, center.y - highlightRadius),
                        size = Size(highlightRadius * 2f, highlightRadius * 2f),
                        style = Stroke(width = hairline * 0.9f, cap = StrokeCap.Round),
                    )
                }
            }

            // 内圈轴心：surface 底 + 细描边 + 内阴影弧。
            drawCircle(color = colors.surface, radius = hubRadius, center = center)
            drawCircle(
                color = colors.line,
                radius = hubRadius,
                center = center,
                style = Stroke(width = hairline),
            )
            drawArc(
                color = colors.ink.copy(alpha = 0.10f),
                startAngle = 150f,
                sweepAngle = 240f,
                useCenter = false,
                topLeft = Offset(center.x - hubRadius, center.y - hubRadius),
                size = Size(hubRadius * 2f, hubRadius * 2f),
                style = Stroke(width = hairline * 0.8f, cap = StrokeCap.Round),
            )
        }
        Text(
            text = buildAnnotatedString {
                append(numberText)
                withStyle(SpanStyle(fontSize = MyTokenType.percentMark.fontSize)) {
                    append("%")
                }
            },
            style = numberStyle,
            color = contentColor,
            maxLines = 1,
        )
    }
}
