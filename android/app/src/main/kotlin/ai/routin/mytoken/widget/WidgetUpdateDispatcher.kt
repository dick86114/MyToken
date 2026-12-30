package ai.routin.mytoken.widget

import ai.routin.mytoken.R
import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import kotlin.math.roundToInt

/** 尺寸 options 解析（API 31+ 优先 `OPTION_APPWIDGET_SIZES`，pre-31 按横竖屏 min/max 回退）。 */
object WidgetOptionsPolicy {
    /**
     * 返回所有可用尺寸（dp）；API 31+ 每个 Launcher 声明的可用尺寸都返回，
     * 低版本或缺失时回退到单个当前横竖屏尺寸；仍不可得返回空列表。
     */
    fun sizesFor(
        options: Bundle,
        apiLevel: Int,
        orientation: Int,
    ): List<Pair<Float, Float>> {
        if (apiLevel >= Build.VERSION_CODES.S) {
            val sizes = readSizeF(options)
            if (sizes.isNotEmpty()) {
                return sizes.map { it.width to it.height }
            }
        }
        return fallbackDimensions(options, orientation)?.let { listOf(it.first.toFloat() to it.second.toFloat()) }.orEmpty()
    }

    fun fallbackDimensions(options: Bundle, orientation: Int): Pair<Int, Int>? {
        val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
        val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        val landscape = orientation == Configuration.ORIENTATION_LANDSCAPE
        val width = if (landscape) maxWidth.takeIf { it > 0 } ?: minWidth else minWidth.takeIf { it > 0 } ?: maxWidth
        val height = if (landscape) minHeight.takeIf { it > 0 } ?: maxHeight else maxHeight.takeIf { it > 0 } ?: minHeight
        return if (width > 0 && height > 0) width to height else null
    }

    @Suppress("DEPRECATION")
    fun readSizeF(options: Bundle): List<SizeF> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyList()
        val raw = runCatching {
            options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
        }.getOrNull().orEmpty()
        return raw.filterNotNull().filter { it.width > 0f && it.height > 0f }
    }
}

/**
 * 更新分发：所有刷新/配置/resize/系统事件最终都直接调用 `AppWidgetManager.updateAppWidget`。
 * 渲染只读快照 + 配置 + 轻量主题解析，不读 Room/DataStore 异步状态。
 */
object WidgetUpdateDispatcher {

    fun updateAll(context: Context) {
        WidgetPresence.realWidgetEntries(context).forEach { (id, kind) ->
            updateWidget(context, id, kind)
        }
    }

    fun updateWidgets(context: Context, appWidgetIds: IntArray, kind: WidgetKind) {
        appWidgetIds.forEach { id -> updateWidget(context, id, kind) }
    }

    fun updateWidget(context: Context, appWidgetId: Int) {
        updateWidget(context, appWidgetId, resolveKind(context, appWidgetId))
    }

    fun updateWidget(context: Context, appWidgetId: Int, kind: WidgetKind) {
        val manager = AppWidgetManager.getInstance(context)
        try {
            val options = runCatching { manager.getAppWidgetOptions(appWidgetId) }.getOrDefault(Bundle.EMPTY)
            val remoteViews = buildRemoteViews(context, appWidgetId, kind, options)
            manager.updateAppWidget(appWidgetId, remoteViews)
        } catch (failure: Throwable) {
            AppLog.logThrowable("widget_render_failed", failure)
            runCatching {
                manager.updateAppWidget(appWidgetId, buildFallback(context))
            }
        }
    }

    /** 供配置页预览/测试复用的渲染入口：与真实更新共用同一套 [WidgetRenderer]。 */
    internal fun renderRemoteViews(
        context: Context,
        appWidgetId: Int,
        kind: WidgetKind,
        tier: WidgetTier,
        config: WidgetConfig,
        snapshot: WidgetSnapshot,
        theme: WidgetVisualTheme,
        fontScale: Float,
        nowMs: Long,
        widthDp: Int = tier.designWidthDp,
        heightDp: Int = tier.designHeightDp,
    ): RemoteViews = WidgetRenderer.render(
        WidgetRenderRequest(
            context = context,
            appWidgetId = appWidgetId,
            kind = kind,
            tier = tier,
            config = config,
            snapshot = snapshot,
            theme = theme,
            fontScale = fontScale,
            nowMs = nowMs,
            widthDp = widthDp,
            heightDp = heightDp,
        )
    )

    internal fun buildRemoteViews(
        context: Context,
        appWidgetId: Int,
        kind: WidgetKind,
        options: Bundle,
    ): RemoteViews {
        val store = WidgetConfigStore(context)
        val config = store.load(appWidgetId, kind)
        val snapshot = WidgetSnapshotStore(context).read()
        val family = WidgetThemeResolver.familyFromSnapshot(snapshot)
        val theme = WidgetThemeResolver.resolve(
            themeFamily = family,
            widgetThemeMode = config.themeMode,
            systemDark = isSystemDark(context),
        )
        val fontScale = context.resources.configuration.fontScale
        val nowMs = System.currentTimeMillis()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sizes = WidgetOptionsPolicy.readSizeF(options)
            if (sizes.isNotEmpty()) {
                return buildSizedRemoteViews(
                    context, appWidgetId, kind, config, snapshot, theme, fontScale, nowMs, sizes,
                )
            }
        }
        val orientation = context.resources.configuration.orientation
        val fallback = WidgetOptionsPolicy.fallbackDimensions(options, orientation)
        val tier = if (fallback != null) {
            WidgetSizePolicy.tierFor(fallback.first, fallback.second, kind)
        } else {
            WidgetSizePolicy.defaultTier(kind)
        }
        return renderRemoteViews(
            context, appWidgetId, kind, tier, config, snapshot, theme, fontScale, nowMs,
            widthDp = fallback?.first ?: tier.designWidthDp,
            heightDp = fallback?.second ?: tier.designHeightDp,
        )
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun buildSizedRemoteViews(
        context: Context,
        appWidgetId: Int,
        kind: WidgetKind,
        config: WidgetConfig,
        snapshot: WidgetSnapshot,
        theme: WidgetVisualTheme,
        fontScale: Float,
        nowMs: Long,
        sizes: List<SizeF>,
    ): RemoteViews {
        val map = LinkedHashMap<SizeF, RemoteViews>()
        sizes.forEach { size ->
            val widthDp = size.width.roundToInt()
            val heightDp = size.height.roundToInt()
            val tier = WidgetSizePolicy.tierFor(
                widthDp = widthDp,
                heightDp = heightDp,
                kind = kind,
            )
            map[size] = renderRemoteViews(
                context, appWidgetId, kind, tier, config, snapshot, theme, fontScale, nowMs,
                widthDp = widthDp,
                heightDp = heightDp,
            )
        }
        return RemoteViews(map)
    }

    internal fun resolveKind(context: Context, appWidgetId: Int): WidgetKind {
        val info = runCatching {
            AppWidgetManager.getInstance(context).getAppWidgetInfo(appWidgetId)
        }.getOrNull()
        val provider = info?.provider?.className.orEmpty()
        return when {
            provider.endsWith("OverviewWidgetProvider") -> WidgetKind.Overview
            provider.endsWith("CredentialWidgetProvider") -> WidgetKind.Credential
            else -> WidgetConfigStore(context).peekKind(appWidgetId) ?: WidgetKind.Credential
        }
    }

    internal fun isSystemDark(context: Context): Boolean {
        val nightMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMode == Configuration.UI_MODE_NIGHT_YES
    }

    internal fun buildFallback(context: Context): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_fallback)
        rv.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_card_light_r22)
        rv.setTextColor(R.id.fallback_text, Color.BLACK)
        rv.setOnClickPendingIntent(
            R.id.widget_root,
            WidgetPendingIntents.openCredential(context, null),
        )
        return rv
    }

    /** 配置页预览使用的快照/主题读取（不触发网络）。 */
    internal fun previewSnapshot(context: Context): WidgetSnapshot = WidgetSnapshotStore(context).read()

    internal fun themeFor(
        family: MyTokenThemeFamily,
        themeMode: WidgetThemeMode,
        systemDark: Boolean,
    ): WidgetVisualTheme = WidgetThemeResolver.resolve(family, themeMode, systemDark)
}
