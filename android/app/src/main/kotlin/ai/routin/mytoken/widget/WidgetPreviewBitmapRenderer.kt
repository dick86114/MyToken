package ai.routin.mytoken.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import kotlin.math.ceil

/**
 * 配置页预览：直接调用真实 [WidgetRenderer] 生成 RemoteViews，再 inflate/measure/draw 成 Bitmap，
 * 保证预览与桌面组件是同一套渲染代码（不再维护 Compose 复刻版）。
 */
internal object WidgetPreviewBitmapRenderer {

    fun render(
        context: Context,
        appWidgetId: Int,
        kind: WidgetKind,
        tier: WidgetTier,
        config: WidgetConfig,
        snapshot: WidgetSnapshot,
        theme: WidgetVisualTheme,
        fontScale: Float = context.resources.configuration.fontScale,
        nowMs: Long = System.currentTimeMillis(),
    ): Bitmap {
        val remoteViews = WidgetUpdateDispatcher.renderRemoteViews(
            context = context,
            appWidgetId = appWidgetId,
            kind = kind,
            tier = tier,
            config = config,
            snapshot = snapshot,
            theme = theme,
            fontScale = fontScale,
            nowMs = nowMs,
        )
        val parent = FrameLayout(context)
        val view = remoteViews.apply(context, parent)
        val density = context.resources.displayMetrics.density
        val widthPx = ceil(tier.designWidthDp * density).toInt().coerceAtLeast(1)
        val heightPx = ceil(tier.designHeightDp * density).toInt().coerceAtLeast(1)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, widthPx, heightPx)
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        view.draw(canvas)
        return bitmap
    }
}
