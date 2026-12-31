package ai.routin.mytoken.widget

import ai.routin.mytoken.core.ui.ProviderLogos
import ai.routin.mytoken.domain.model.ProviderId
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 组件渲染用轻量位图（全部走 LRU 缓存、不手动 recycle）：
 * - 点阵信号排（单凭证 12 格 / 总览 12 段刻度共用）：RGB_565、不透明底色（surface），每排一张小位图；
 * - 刷新环弧 / 失败红点：ARGB_8888 小位图（需要圆角/透明）；
 * - logo 底盘：按档位尺寸预算很小（15–26dp），RGB 原色。
 * 同一次渲染内相同 key 返回同一个 Bitmap 实例，减少 RemoteViews 序列化体积。
 */
internal object WidgetBitmapFactory {
    const val CACHE_CAPACITY = 128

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
        // 缓存 key 含精确格距（dp），避免 1.0/1.2/1.4dp 等小数格距取整后撞 key。
        val key = "dots:$widthPx:$heightPx:$cells:$gapDp:$percent:$litColor:$trackColor:$surfaceColor:$allowPartial"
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

    /**
     * 连续粗进度条（胶囊圆角，填充比例精确）：位图高度 [heightDp] 为 ImageView 视图高，
     * 彩条本身厚度 [thicknessDp] 在视图内垂直居中，上下以 surface 色铺底（与卡片底色一致、无痕）。
     * 这样同一布局（固定视图高）可同时承载「连续粗条」与「粗分段刻度」两种候选样式。
     */
    @Synchronized
    fun bar(
        context: Context,
        percent: Int?,
        fillColor: Int,
        trackColor: Int,
        surfaceColor: Int,
        heightDp: Float,
        widthDp: Float,
        thicknessDp: Float = heightDp,
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val widthPx = max(1, ceil(widthDp * density).toInt())
        val heightPx = max(1, ceil(heightDp * density).toInt())
        val thicknessPx = max(1, ceil(thicknessDp * density).toInt()).coerceAtMost(heightPx)
        val key = "bar:$widthPx:$heightPx:$thicknessPx:$percent:$fillColor:$trackColor:$surfaceColor"
        cache.get(key)?.let { return it }
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.drawColor(surfaceColor)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val top = ((heightPx - thicknessPx) / 2f).coerceAtLeast(0f)
        val bottom = top + thicknessPx
        val radius = thicknessPx / 2f
        paint.color = trackColor
        canvas.drawRoundRect(0f, top, widthPx.toFloat(), bottom, radius, radius, paint)
        val value = (percent ?: 0).coerceIn(0, 100)
        if (value > 0) {
            val fillWidth = max(thicknessPx.toFloat(), widthPx * (value / 100f))
            paint.color = fillColor
            canvas.drawRoundRect(0f, top, fillWidth.coerceAtMost(widthPx.toFloat()), bottom, radius, radius, paint)
        }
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
