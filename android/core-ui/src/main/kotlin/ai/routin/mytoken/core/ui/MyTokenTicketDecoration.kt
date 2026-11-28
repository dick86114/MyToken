package ai.routin.mytoken.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** 票面装饰的虚线接缝位置。 */
enum class MyTokenTicketPerforation { Bottom, End, None }

/**
 * 凭证报告票头装饰，5 种方案全部来自设计稿 `mytoken-decorations.json`。
 *
 * 只画在票头区域内并由 [clipShape] 裁剪；颜色只取当前主题的
 * decStroke / decFill / glowA / glowB / gauge / perf token。装饰永远画在文字下层，
 * 并通过低透明度避免干扰可读性。
 *
 * [decoration] 传 null 时读取当前主题设置，报告页面无需逐层传参。
 */
@Composable
fun MyTokenTicketDecoration(
    modifier: Modifier = Modifier,
    decoration: MyTokenDecoration? = null,
    perforation: MyTokenTicketPerforation = MyTokenTicketPerforation.Bottom,
    dialEndPadding: Dp = 60.dp,
    showRuler: Boolean = true,
    clipShape: Shape = RectangleShape,
) {
    val palette = MyTokenThemeTokens.palette
    val activeDecoration = decoration ?: MyTokenThemeTokens.decoration
    Canvas(modifier = modifier.clip(clipShape)) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        val center = Offset(
            x = width - dialEndPadding.toPx(),
            y = height / 2f,
        )
        // 设计稿以 108 高的票头为基准；紧凑票头按比例缩小，避免装饰盖过文字。
        val scale = (height / 108.dp.toPx()).coerceIn(0.55f, 1.5f)

        when (activeDecoration) {
            MyTokenDecoration.NONE -> Unit
            MyTokenDecoration.GUILLOCHE -> {
                drawGuilloche(palette = palette, center = center, scale = scale, showRuler = showRuler)
                drawPerforation(palette = palette, edge = perforation)
            }

            MyTokenDecoration.AURORA -> drawAurora(
                palette = palette,
                center = center,
                scale = scale,
            )

            MyTokenDecoration.FACET -> drawFacet(
                palette = palette,
                scale = scale,
            )

            MyTokenDecoration.CONTOUR -> drawContour(
                palette = palette,
                scale = scale,
            )
        }
    }
}

/** A · 精密票券蚀刻：表盘同心轨线、24 枚刻度、底部游标尺和齿孔接缝。 */
private fun DrawScope.drawGuilloche(
    palette: MyTokenThemePalette,
    center: Offset,
    scale: Float,
    showRuler: Boolean,
) {
    if (size.height >= 56.dp.toPx()) {
        val thin = 0.85.dp.toPx()
        drawCircle(
            color = palette.decStroke,
            radius = 39.dp.toPx() * scale,
            center = center,
            style = Stroke(
                width = thin,
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(2.5.dp.toPx(), 3.5.dp.toPx()),
                ),
            ),
        )
        drawCircle(
            color = palette.decStroke,
            radius = 53.dp.toPx() * scale,
            center = center,
            style = Stroke(width = 0.7.dp.toPx()),
        )
        drawCircle(
            color = palette.decStroke.copy(alpha = palette.decStroke.alpha * 0.7f),
            radius = 67.dp.toPx() * scale,
            center = center,
            style = Stroke(
                width = 0.6.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(1.5.dp.toPx(), 5.dp.toPx()),
                ),
            ),
        )
        repeat(24) { index ->
            val angle = Math.toRadians((index * 15).toDouble())
            val inner = 44.dp.toPx() * scale
            val outer = (if (index % 3 == 0) 48.5f else 46.5f).dp.toPx() * scale
            drawLine(
                color = palette.decStroke,
                start = Offset(
                    x = center.x + inner * cos(angle).toFloat(),
                    y = center.y + inner * sin(angle).toFloat(),
                ),
                end = Offset(
                    x = center.x + outer * cos(angle).toFloat(),
                    y = center.y + outer * sin(angle).toFloat(),
                ),
                strokeWidth = 0.9.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }

    if (showRuler && size.height >= 72.dp.toPx()) {
        val step = 8.dp.toPx()
        val start = 14.dp.toPx()
        val end = size.width - 12.dp.toPx()
        var index = 0
        var x = start
        while (x < end) {
            val tall = index % 5 == 0
            drawLine(
                color = palette.decStroke,
                start = Offset(x, size.height),
                end = Offset(x, size.height - (if (tall) 6.dp.toPx() else 3.dp.toPx())),
                strokeWidth = 0.9.dp.toPx(),
            )
            x += step
            index += 1
        }
    }
}

/** B · 极光柔雾：双层径向柔光 + 表盘中心光晕 + 右侧渐隐微点阵。 */
private fun DrawScope.drawAurora(
    palette: MyTokenThemePalette,
    center: Offset,
    scale: Float,
) {
    val width = size.width
    val height = size.height
    val reach = max(width, height)

    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(palette.glowA, Color.Transparent),
            center = Offset(width * 0.14f, height * 0.12f),
            radius = reach * 0.72f,
        ),
    )
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(palette.glowB, Color.Transparent),
            center = Offset(width * 0.86f, height * 0.85f),
            radius = reach * 0.64f,
        ),
    )
    val haloRadius = 42.dp.toPx() * scale
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(palette.glowA, Color.Transparent),
            center = center,
            radius = haloRadius,
        ),
        radius = haloRadius,
        center = center,
    )

    // 微点阵只铺右半侧，并随距离柔化，左侧文字区保持干净。
    val step = 8.dp.toPx()
    val dotRadius = 1.05.dp.toPx() * scale.coerceAtMost(1.2f)
    val maskCenter = Offset(width * 0.82f, height * 0.52f)
    val maskRadius = reach * 0.52f
    var y = step / 2f
    while (y < height) {
        var x = width * 0.42f
        while (x < width) {
            val dx = x - maskCenter.x
            val dy = y - maskCenter.y
            val distance = sqrt(dx * dx + dy * dy)
            if (distance < maskRadius) {
                val fade = (1f - distance / maskRadius).pow(1.3f)
                drawCircle(
                    color = palette.decStroke,
                    radius = dotRadius,
                    center = Offset(x, y),
                    alpha = (fade * 0.9f).coerceIn(0f, 0.9f),
                )
            }
            x += step
        }
        y += step
    }
}

/** C · 建筑几何切面：两块半透明多边形、切面线、右下 MT 线标和仪器角标。 */
private fun DrawScope.drawFacet(
    palette: MyTokenThemePalette,
    scale: Float,
) {
    val width = size.width
    val height = size.height
    val x1 = width * 0.42f
    val x2 = width * 0.62f
    val x3 = width * 0.78f

    fun polygon(vararg points: Float, alpha: Float) {
        val path = Path().apply {
            moveTo(points[0], points[1])
            var index = 2
            while (index < points.size) {
                lineTo(points[index], points[index + 1])
                index += 2
            }
            close()
        }
        drawPath(path = path, color = palette.decFill, alpha = alpha)
    }

    polygon(x1, 0f, width, 0f, width, height, x2, height, alpha = 0.62f)
    polygon(x3, 0f, width, 0f, width, height, width * 0.92f, height, alpha = 0.55f)
    drawLine(
        color = palette.decStroke,
        start = Offset(x1, 0f),
        end = Offset(x2, height),
        strokeWidth = 0.9.dp.toPx(),
    )

    // 右下角 MT 线标：与设计稿的折线 M + T 结构一致。
    val left = width - 62.dp.toPx() * scale
    val top = height - 54.dp.toPx() * scale
    withTransform({
        translate(left = left, top = top)
        scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
    }) {
        val monogram = Path().apply {
            moveTo(4.dp.toPx(), 52.dp.toPx())
            lineTo(14.dp.toPx(), 14.dp.toPx())
            lineTo(26.dp.toPx(), 36.dp.toPx())
            lineTo(38.dp.toPx(), 14.dp.toPx())
            lineTo(46.dp.toPx(), 52.dp.toPx())
        }
        val tee = Path().apply {
            moveTo(35.dp.toPx(), 16.dp.toPx())
            lineTo(60.dp.toPx(), 16.dp.toPx())
            moveTo(47.5.dp.toPx(), 16.dp.toPx())
            lineTo(47.5.dp.toPx(), 52.dp.toPx())
        }
        drawPath(
            path = monogram,
            color = palette.decStroke,
            style = Stroke(
                width = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
        drawPath(
            path = tee,
            color = palette.decStroke,
            style = Stroke(
                width = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }

    // 三个仪器角标：左上、右上、左下。
    val inset = 10.dp.toPx() * scale
    val arm = 6.dp.toPx() * scale
    fun bracket(corner: Offset, horizontal: Float, vertical: Float) {
        drawLine(
            color = palette.decStroke,
            start = corner,
            end = Offset(corner.x + horizontal, corner.y),
            strokeWidth = 1.1.dp.toPx(),
        )
        drawLine(
            color = palette.decStroke,
            start = corner,
            end = Offset(corner.x, corner.y + vertical),
            strokeWidth = 1.1.dp.toPx(),
        )
    }
    bracket(Offset(inset, inset + arm), horizontal = arm, vertical = -arm)
    bracket(Offset(width - inset, inset + arm), horizontal = -arm, vertical = -arm)
    bracket(Offset(inset, height - inset - arm), horizontal = arm, vertical = arm)
}

/** D · 脉动等高波纹：三条层叠遥测线、底部填充波面、波峰脉冲锚点。 */
private fun DrawScope.drawContour(
    palette: MyTokenThemePalette,
    scale: Float,
) {
    val width = size.width
    val height = size.height
    fun y(value: Float): Float = height - value.dp.toPx() * scale

    fun smoothWave(
        startY: Float,
        controlY: Float,
        midY: Float,
        endY: Float,
        midFraction: Float,
        alpha: Float,
        strokeWidth: Float,
    ) {
        val midX = width * midFraction
        val endX = width * (midFraction * 2f)
        val path = Path().apply {
            moveTo(0f, startY)
            quadraticBezierTo(midX, controlY, endX, midY)
            val reflectedX = width * (midFraction * 3f)
            val reflectedY = 2f * midY - controlY
            quadraticBezierTo(reflectedX.coerceIn(0f, width), reflectedY, width, endY)
        }
        drawPath(
            path = path,
            color = palette.decStroke,
            alpha = alpha,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )
    }

    // 底部填充波面。
    val fill = Path().apply {
        moveTo(0f, y(16f))
        quadraticBezierTo(width * 0.26f, y(34f), width * 0.54f, y(18f))
        quadraticBezierTo(
            (width * 0.82f).coerceIn(0f, width),
            y(2f),
            width,
            y(28f),
        )
        lineTo(width, height)
        lineTo(0f, height)
        close()
    }
    drawPath(path = fill, color = palette.decFill, alpha = 0.48f)

    smoothWave(
        startY = y(22f),
        controlY = y(40f),
        midY = y(22f),
        endY = y(32f),
        midFraction = 0.28f,
        alpha = 0.95f,
        strokeWidth = 1.1.dp.toPx(),
    )
    smoothWave(
        startY = y(32f),
        controlY = y(52f),
        midY = y(32f),
        endY = y(44f),
        midFraction = 0.24f,
        alpha = 0.9f,
        strokeWidth = 1f,
    )
    smoothWave(
        startY = y(11f),
        controlY = y(25f),
        midY = y(10f),
        endY = y(18f),
        midFraction = 0.30f,
        alpha = 0.7f,
        strokeWidth = 0.9.dp.toPx(),
    )

    // 波峰脉冲锚点。
    drawCircle(
        color = palette.gauge,
        radius = 2.2.dp.toPx() * scale,
        center = Offset(width * 0.52f, y(32f)),
        alpha = 0.55f,
    )
    drawCircle(
        color = palette.decStroke,
        radius = 3.4.dp.toPx() * scale,
        center = Offset(width * 0.79f, y(39f)),
        style = Stroke(width = 1.dp.toPx()),
    )
    drawCircle(
        color = palette.gauge,
        radius = 1.4.dp.toPx() * scale,
        center = Offset(width * 0.79f, y(39f)),
        alpha = 0.7f,
    )
}

/** 票头与正文之间的虚线齿孔；只在精密票券装饰下绘制。 */
private fun DrawScope.drawPerforation(
    palette: MyTokenThemePalette,
    edge: MyTokenTicketPerforation,
) {
    val dash = PathEffect.dashPathEffect(
        floatArrayOf(4.dp.toPx(), 3.dp.toPx()),
    )
    when (edge) {
        MyTokenTicketPerforation.Bottom -> drawLine(
            color = palette.perf,
            start = Offset(0f, size.height - 0.5.dp.toPx()),
            end = Offset(size.width, size.height - 0.5.dp.toPx()),
            strokeWidth = 1.dp.toPx(),
            pathEffect = dash,
        )

        MyTokenTicketPerforation.End -> drawLine(
            color = palette.perf,
            start = Offset(size.width - 0.5.dp.toPx(), 0f),
            end = Offset(size.width - 0.5.dp.toPx(), size.height),
            strokeWidth = 1.dp.toPx(),
            pathEffect = dash,
        )

        MyTokenTicketPerforation.None -> Unit
    }
}

/** 设置页的装饰小预览：主题票头渐变 + 缩小后的装饰本体。 */
@Composable
fun MyTokenDecorationPreview(
    decoration: MyTokenDecoration,
    modifier: Modifier = Modifier,
) {
    val palette = MyTokenThemeTokens.palette
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(palette.headerBrush)
            .border(1.dp, palette.decStroke, shape),
    ) {
        MyTokenTicketDecoration(
            modifier = Modifier.matchParentSize(),
            decoration = decoration,
            perforation = MyTokenTicketPerforation.None,
            // 预览把表盘中心左移，让同心圆和刻度完整落在小色卡里。
            dialEndPadding = 26.dp,
            showRuler = false,
            clipShape = shape,
        )
    }
}
