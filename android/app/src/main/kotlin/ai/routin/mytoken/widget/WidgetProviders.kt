package ai.routin.mytoken.widget

import ai.routin.mytoken.MyTokenApplication
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.launch

/**
 * 方案 B：经典 `AppWidgetProvider + RemoteViews`。
 * 保留原 Provider 类名，旧桌面组件 id 与配置继续有效。
 *
 * - `onUpdate`：先用当前快照同步重绘（不阻塞广播），再异步从仓储同步快照后补绘；
 * - `onAppWidgetOptionsChanged`：resize 立即按新尺寸重排（读 options，无网络/DB 读）；
 * - `onDeleted`：删除该 id 配置并同步周期调度。
 */
abstract class WidgetProviderBase(
    protected val widgetKind: WidgetKind,
) : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            runCatching { WidgetUpdateDispatcher.updateWidget(context, id, widgetKind) }
        }
        WidgetRefreshScheduler.sync(context)
        val application = context.applicationContext as? MyTokenApplication ?: return
        val appContext = context.applicationContext
        application.appScope.launch {
            runCatching { WidgetSnapshotWriter.syncFromGraph(appContext) }
            appWidgetIds.forEach { id ->
                runCatching { WidgetUpdateDispatcher.updateWidget(appContext, id, widgetKind) }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        runCatching { WidgetUpdateDispatcher.updateWidget(context, appWidgetId, widgetKind) }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetRefreshScheduler.sync(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetRefreshScheduler.sync(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = WidgetConfigStore(context)
        appWidgetIds.forEach(store::remove)
        super.onDeleted(context, appWidgetIds)
        WidgetRefreshScheduler.sync(context)
    }
}

/** 单凭证组件（方向 C 信号卡）；保留原类名兼容旧组件 id。 */
class CredentialWidgetProvider : WidgetProviderBase(WidgetKind.Credential)

/** 总览组件（方向 F 粗刻度轨道 Rail List）；保留原类名兼容旧组件 id。 */
class OverviewWidgetProvider : WidgetProviderBase(WidgetKind.Overview)
