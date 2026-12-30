package ai.routin.mytoken.widget

import ai.routin.mytoken.core.ui.ProviderLogos
import ai.routin.mytoken.domain.model.ProviderId
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 组件渲染用轻量位图（全部走 LRU 缓存、不手动 recycle）：
 * - 点阵信号排 / 连续细条：RGB_565、不透明底色（surface），每排一张小位图；
 * - 票头细线 / 刷新环弧 / 失败红点：ARGB_8888 小位图（需要圆角/透明）；
 * - logo 底盘：按档位尺寸预算很小（15–26dp），RGB 原色。
 * 同一次渲染内相同 key 返回同一个 Bitmap 实例，减少 RemoteViews 序列化体积。
 */
internal object WidgetBitmapFactory {
    const val CACHE_CAPACITY = 64

    private val cache = object : LruCache<String, Bitmap>(CACHE_CAPACITY) {}

    @Synchronized
    fun cachedEntryCount(): Int = cache.size()

    @Synchronized
    fun clearCache() = cache.evictAll()

    @Synchronized
    fun dots(
        context: Context,
        percent: Int?,
        litColor: Int,
        trackColor: Int,
        surfaceColor: Int,
        cells: Int,
        heightDp: Float,
        widthDp: Float,
        gapDp: Float,
        allowPartial: Boolean = true,
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val widthPx = max(1, ceil(widthDp * density).toInt())
        val heightPx = max(1, ceil(heightDp * density).toInt())
        val gapPx = gapDp * density
        val key = "dots:$widthPx:$heightPx:$cells:${gapPx.toInt()}:$percent:$litColor:$trackColor:$surfaceColor:$allowPartial"
        cache.get(key)?.let { return it }
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.drawColor(surfaceColor)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cellWidth = (widthPx - gapPx * (cells - 1)) / cells
        val radius = heightPx * CELL_RADIUS_RATIO
        val value = (percent ?: 0).coerceIn(0, 100)
        val exact = (value / 100.0) * cells
        val full = floor(exact).toInt()
        val part = exact - full
        for (index in 0 until cells) {
            val left = index * (cellWidth + gapPx)
            val right = left + cellWidth
            paint.color = trackColor
            canvas.drawRoundRect(left, 0f, right, heightPx.toFloat(), radius, radius, paint)
            val fullCell = index < full
            val partialCell = index == full && part > PART_THRESHOLD && allowPartial
            if (fullCell || partialCell) {
                val litRight = if (fullCell) right else left + (cellWidth * part).toFloat()
                if (litRight > left + 0.5f) {
                    paint.color = litColor
                    canvas.drawRoundRect(left, 0f, litRight, heightPx.toFloat(), radius, radius, paint)
                }
            }
        }
        cache.put(key, bitmap)
        return bitmap
    }

    @Synchronized
    fun bar(
        context: Context,
        percent: Int?,
        fillColor: Int,
        trackColor: Int,
        surfaceColor: Int,
        heightDp: Float,
        widthDp: Float,
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val widthPx = max(1, ceil(widthDp * density).toInt())
        val heightPx = max(1, ceil(heightDp * density).toInt())
        val key = "bar:$widthPx:$heightPx:$percent:$fillColor:$trackColor:$surfaceColor"
        cache.get(key)?.let { return it }
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.drawColor(surfaceColor)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = heightPx / 2f
        paint.color = trackColor
        canvas.drawRoundRect(0f, 0f, widthPx.toFloat(), heightPx.toFloat(), radius, radius, paint)
        val value = (percent ?: 0).coerceIn(0, 100)
        if (value > 0) {
            val fillWidth = max(heightPx.toFloat(), widthPx * (value / 100f))
            paint.color = fillColor
            canvas.drawRoundRect(0f, 0f, fillWidth.coerceAtMost(widthPx.toFloat()), heightPx.toFloat(), radius, radius, paint)
        }
        cache.put(key, bitmap)
        return bitmap
    }

    @Synchronized
    fun headerLine(
        context: Context,
        headerA: Int,
        headerB: Int,
        lineColor: Int,
        widthDp: Float,
        heightDp: Float = 3f,
        topRadiusDp: Float = 22f,
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val widthPx = max(1, ceil(widthDp * density).toInt())
        val heightPx = max(1, ceil(heightDp * density).toInt())
        val key = "header:$widthPx:$heightPx:$headerA:$headerB:$lineColor:${topRadiusDp.toInt()}"
        cache.get(key)?.let { return it }
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = topRadiusDp * density
        val clip = Path()
        clip.addRoundRect(
            RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat()),
            floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f),
            Path.Direction.CW,
        )
        canvas.save()
        canvas.clipPath(clip)
        val linePx = max(1f, density)
        val gradientHeight = max(1f, heightPx - linePx)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f,
            0f,
            widthPx.toFloat(),
            gradientHeight,
            headerA,
            headerB,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, widthPx.toFloat(), gradientHeight, paint)
        paint.shader = null
        paint.color = lineColor
        canvas.drawRect(0f, gradientHeight, widthPx.toFloat(), heightPx.toFloat(), paint)
        canvas.restore()
        cache.put(key, bitmap)
        return bitmap
    }

    @Synchronized
    fun logoPlate(
        context: Context,
        providerId: String?,
        sizeDp: Float,
        plateColor: Int,
        borderColor: Int,
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val sizePx = max(1, ceil(sizeDp * density).toInt())
        val key = "logo:$sizePx:$providerId:$plateColor:$borderColor"
        cache.get(key)?.let { return it }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = sizePx * 0.30f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = plateColor
        val rect = RectF(0.5f, 0.5f, sizePx - 0.5f, sizePx - 0.5f)
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1f, density)
        paint.color = borderColor
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL
        val provider = providerId?.let(ProviderId::fromRawValue)
        if (provider != null) {
            val drawable = runCatching {
                androidx.core.content.res.ResourcesCompat.getDrawable(
                    context.resources,
                    ProviderLogos.logoRes(provider),
                    context.theme,
                )
            }.getOrNull()
            if (drawable != null) {
                val inset = (sizePx * LOGO_INSET_RATIO).roundToInt()
                drawable.setBounds(inset, inset, sizePx - inset, sizePx - inset)
                drawable.draw(canvas)
            }
        }
        cache.put(key, bitmap)
        return bitmap
    }

    @Synchronized
    fun refreshArc(
        context: Context,
        fillColor: Int,
        trackColor: Int,
        sizeDp: Float = 44f,
        radiusDp: Float = 12f,
        strokeDp: Float = 2.6f,
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val sizePx = max(1, ceil(sizeDp * density).toInt())
        val key = "arc:$sizePx:$fillColor:$trackColor:${radiusDp.toInt()}"
        cache.get(key)?.let { return it }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = sizePx / 2f
        val radius = radiusDp * density
        val stroke = strokeDp * density
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = trackColor
        canvas.drawCircle(center, center, radius, paint)
        paint.color = fillColor
        paint.strokeCap = Paint.Cap.ROUND
        val rect = RectF(center - radius, center - radius, center + radius, center + radius)
        canvas.drawArc(rect, -90f, ARC_SWEEP_DEGREES, false, paint)
        cache.put(key, bitmap)
        return bitmap
    }

    @Synchronized
    fun badgeDot(
        context: Context,
        fillColor: Int,
        ringColor: Int,
        innerDp: Float = 7f,
        ringDp: Float = 1.5f,
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val sizePx = max(1, ceil((innerDp + ringDp * 2) * density).toInt())
        val key = "dot:$sizePx:$fillColor:$ringColor"
        cache.get(key)?.let { return it }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = sizePx / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = ringColor
        canvas.drawCircle(center, center, sizePx / 2f, paint)
        paint.color = fillColor
        canvas.drawCircle(center, center, innerDp * density / 2f, paint)
        cache.put(key, bitmap)
        return bitmap
    }

    const val CELL_RADIUS_RATIO = 0.20f
    private const val PART_THRESHOLD = 0.08
    private const val LOGO_INSET_RATIO = 0.11f
    private const val ARC_SWEEP_DEGREES = 267f
}
