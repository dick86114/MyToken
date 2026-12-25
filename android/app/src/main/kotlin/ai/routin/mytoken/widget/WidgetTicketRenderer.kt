package ai.routin.mytoken.widget

import ai.routin.mytoken.core.ui.MyTokenWidgetTheme
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.toArgb

/**
 * Glance 不能直接使用 Compose Brush，这里把主题票头渐变预渲染成圆角小条位图，
 * 与 [WidgetRingRenderer] 一样走 bitmap + ImageProvider。
 */
object WidgetTicketRenderer {
    private const val STRIP_WIDTH_PX = 240
    private const val STRIP_HEIGHT_PX = 16

    /** 缓存上限：条带位图很小（240×16×4B），32 条封顶同 WidgetRingRenderer。 */
    internal const val CACHE_CAPACITY = 32

    private val cache = object : LinkedHashMap<String, Bitmap>(CACHE_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > CACHE_CAPACITY
    }

    @Synchronized
    internal fun cachedEntryCount(): Int = cache.size

    @Synchronized
    fun stripBitmap(
        theme: MyTokenWidgetTheme,
        widthPx: Int = STRIP_WIDTH_PX,
        heightPx: Int = STRIP_HEIGHT_PX,
    ): Bitmap {
        val colors = theme.headerGradientStops.map { it.color.toArgb() }
            .ifEmpty { listOf(theme.accent.toArgb(), theme.accent.toArgb()) }
            .let { if (it.size == 1) listOf(it[0], it[0]) else it }
        return stripBitmap(colors, widthPx, heightPx)
    }

    @Synchronized
    fun stripBitmap(
        colors: List<Int>,
        widthPx: Int = STRIP_WIDTH_PX,
        heightPx: Int = STRIP_HEIGHT_PX,
    ): Bitmap {
        val resolved = when {
            colors.isEmpty() -> listOf(0xFF000000.toInt(), 0xFF000000.toInt())
            colors.size == 1 -> listOf(colors[0], colors[0])
            else -> colors
        }
        val key = "${resolved.joinToString(",")}|${widthPx}x$heightPx"
        cache[key]?.let { return it }
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val positions = FloatArray(resolved.size) { index ->
            index.toFloat() / (resolved.size - 1).toFloat()
        }
        paint.shader = LinearGradient(
            0f,
            0f,
            widthPx.toFloat(),
            0f,
            resolved.toIntArray(),
            positions,
            Shader.TileMode.CLAMP,
        )
        val radius = heightPx / 2f
        canvas.drawRoundRect(
            RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat()),
            radius,
            radius,
            paint,
        )
        cache[key] = bitmap
        return bitmap
    }
}
