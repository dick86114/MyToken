package ai.routin.mytoken.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

object WidgetRingRenderer {
    private const val DEFAULT_SIZE_PX = 192

    /** 缓存上限：32 条 × 256px×4B ≈ 8MB；淘汰只移出缓存，不 recycle 仍可能被 RemoteViews 引用的位图。 */
    internal const val CACHE_CAPACITY = 32

    private data class RingKey(
        val percent: Int?,
        val color: Int,
        val trackColor: Int,
        val sizePx: Int,
    )

    private val cache = object : LinkedHashMap<RingKey, Bitmap>(CACHE_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<RingKey, Bitmap>?): Boolean =
            size > CACHE_CAPACITY
    }

    @Synchronized
    internal fun cachedEntryCount(): Int = cache.size

    fun sweepAngle(percent: Int?): Float =
        ((percent ?: 0).coerceIn(0, 100) / 100f) * 360f

    @Synchronized
    fun bitmap(
        percent: Int?,
        color: Int,
        trackColor: Int,
        sizePx: Int = DEFAULT_SIZE_PX,
    ): Bitmap {
        val key = RingKey(
            percent = percent?.coerceIn(0, 100),
            color = color,
            trackColor = trackColor,
            sizePx = sizePx,
        )
        cache[key]?.let { return it }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stroke = sizePx * 0.12f
        val inset = stroke / 2f
        val rect = RectF(inset, inset, sizePx - inset, sizePx - inset)
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            this.color = trackColor
        }
        val progress = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            this.color = color
        }
        canvas.drawArc(rect, 0f, 360f, false, track)
        val sweep = sweepAngle(percent)
        if (sweep > 0f) {
            canvas.drawArc(rect, -90f, sweep, false, progress)
        }
        cache[key] = bitmap
        return bitmap
    }
}
