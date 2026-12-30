package ai.routin.mytoken.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 显式 PendingIntent 广播的刷新接收器（不导出，仅本应用可触发）。 */
class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != WidgetPendingIntents.ACTION_WIDGET_REFRESH) return
        val appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        WidgetRefreshTrigger.trigger(context.applicationContext, appWidgetId)
    }
}

/** 刷新点击编排：立即写「刷新中」快照并直接重绘，然后入队唯一一次刷新任务。 */
internal object WidgetRefreshTrigger {
    fun trigger(context: Context, appWidgetId: Int) {
        triggerWith(
            appWidgetId = appWidgetId,
            markRefreshing = { WidgetSnapshotStore(context).markRefreshing(true) },
            redraw = { id -> WidgetUpdateDispatcher.updateWidget(context, id) },
            enqueue = { id -> WidgetRefresher.enqueue(context, id) },
        )
    }

    internal fun triggerWith(
        appWidgetId: Int,
        markRefreshing: () -> Unit,
        redraw: (Int) -> Unit,
        enqueue: (Int) -> Unit,
    ) {
        runCatching { markRefreshing() }
        runCatching { redraw(appWidgetId) }
        enqueue(appWidgetId)
    }
}
