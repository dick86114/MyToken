package ai.routin.mytoken.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** 票面装饰的虚线接缝位置。 */
enum class MyTokenTicketPerforation { Bottom, End, None }

/**
 * 凭证报告的“精密票券”装饰：同心轨线、表盘刻度、底部游标尺、虚线齿孔和柔光。
 *
 * 全部来自当前主题的 decStroke / decFill / glowA / glowB / rim / perf token，
 * 只在票头绘制，不影响正文卡片的可读性。
 */
@Composable
fun MyTokenTicketDecoration(
    modifier: Modifier = Modifier,
    perforation: MyTokenTicketPerforation = MyTokenTicketPerforation.Bottom,
    dialEndPadding: Dp = 60.dp,
    showRuler: Boolean = true,
) {
    val palette = MyTokenThemeTokens.palette
    Canvas(modifier = modifier) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        val center = Offset(
            x = width - dialEndPadding.toPx(),
            y = height / 2f,
        )
        // 设计稿以 108 高的票头为基准；紧凑票头按比例缩小，避免装饰盖过文字。
        val scale = (height / 108.dp.toPx()).coerceIn(0.55f, 1.5f)
        val radius = 70.dp.toPx() * scale
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.glowA, Color.Transparent),
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.glowB, Color.Transparent),
                center = center,
                radius = radius * 0.82f,
            ),
            radius = radius * 0.82f,
            center = center,
        )
        drawCircle(
            color = palette.decFill,
            radius = 36.dp.toPx() * scale,
            center = center,
        )

        if (height >= 56.dp.toPx()) {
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
            // 表盘外圈 24 枚刻度，每三枚加长。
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

        // 底部游标尺：模拟票券的印刷刻度；过矮的票头省略。
        if (showRuler && height >= 72.dp.toPx()) {
            val step = 8.dp.toPx()
            val start = 14.dp.toPx()
            val end = width - 12.dp.toPx()
            var index = 0
            var x = start
            while (x < end) {
                val tall = index % 5 == 0
                drawLine(
                    color = palette.decStroke,
                    start = Offset(x, height),
                    end = Offset(x, height - (if (tall) 6.dp.toPx() else 3.dp.toPx())),
                    strokeWidth = 0.9.dp.toPx(),
                )
                x += step
                index += 1
            }
        }

        // 顶部内侧高光。
        drawLine(
            color = palette.rim,
            start = Offset(0f, 0.5.dp.toPx()),
            end = Offset(width, 0.5.dp.toPx()),
            strokeWidth = 1.dp.toPx(),
        )

        when (perforation) {
            MyTokenTicketPerforation.Bottom -> drawLine(
                color = palette.perf,
                start = Offset(0f, height - 0.5.dp.toPx()),
                end = Offset(width, height - 0.5.dp.toPx()),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(4.dp.toPx(), 3.dp.toPx()),
                ),
            )

            MyTokenTicketPerforation.End -> drawLine(
                color = palette.perf,
                start = Offset(width - 0.5.dp.toPx(), 0f),
                end = Offset(width - 0.5.dp.toPx(), height),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(4.dp.toPx(), 3.dp.toPx()),
                ),
            )

            MyTokenTicketPerforation.None -> Unit
        }
    }
}
