package ai.routin.mytoken.widget

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import android.content.ComponentName
import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/** 检查桌面上是否还有任意 MyToken 组件，以及列出真实存在的 widget id。 */
internal object WidgetPresence {
    fun realWidgetEntries(context: Context): List<Pair<Int, WidgetKind>> {
        val manager = android.appwidget.AppWidgetManager.getInstance(context)
        val credentialIds = manager.getAppWidgetIds(
            ComponentName(context, CredentialWidgetProvider::class.java)
        )
        val overviewIds = manager.getAppWidgetIds(
            ComponentName(context, OverviewWidgetProvider::class.java)
        )
        return credentialIds.map { it to WidgetKind.Credential } +
            overviewIds.map { it to WidgetKind.Overview }
    }

    fun hasAnyWidgets(context: Context): Boolean = runCatching {
        realWidgetEntries(context).isNotEmpty()
    }.getOrDefault(false)
}

/** 手动刷新入口：显式 PendingIntent 广播 → 刷新中快照 → 唯一一次 Worker。 */
internal object WidgetRefresher {
    const val UNIQUE_WORK_NAME = "mytoken-widget-refresh-manual"
    const val KEY_MANUAL_REFRESH = "manual_refresh"
    const val KEY_APPWIDGET_ID = "appwidget_id"
    const val INVALID_APPWIDGET_ID = android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID

    /** 同一时刻只保留一个手动刷新任务：KEEP 不会取消进行中的请求，也不会重复排队。 */
    val existingWorkPolicy = androidx.work.ExistingWorkPolicy.KEEP

    fun manualInputData(appWidgetId: Int? = null) = workDataOf(
        KEY_MANUAL_REFRESH to true,
        KEY_APPWIDGET_ID to (appWidgetId ?: INVALID_APPWIDGET_ID),
    )

    fun periodicInputData() = workDataOf(
        KEY_MANUAL_REFRESH to false,
        KEY_APPWIDGET_ID to INVALID_APPWIDGET_ID,
    )

    fun isManualRefresh(inputData: androidx.work.Data): Boolean =
        inputData.getBoolean(KEY_MANUAL_REFRESH, false)

    fun appWidgetId(inputData: androidx.work.Data): Int? =
        inputData.getInt(KEY_APPWIDGET_ID, INVALID_APPWIDGET_ID)
            .takeIf { it != INVALID_APPWIDGET_ID }

    /**
     * 手动刷新请求：不调用 `setExpedited`（Android 10/11 上 expedited 需要
     * `getForegroundInfo`，缺失会在运行期失败），统一走普通一次性任务。
     */
    fun buildManualRequest(appWidgetId: Int?): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
            .setInputData(manualInputData(appWidgetId))
            .build()

    fun enqueue(context: Context, appWidgetId: Int?) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            existingWorkPolicy,
            buildManualRequest(appWidgetId),
        )
        AppLog.log(
            AppLogLevel.Info,
            "widget_refresh_enqueued",
            "trigger=manual widgetId=${appWidgetId ?: INVALID_APPWIDGET_ID}",
        )
    }
}

/** 调度器依赖的 WorkManager 最小操作面，便于单测验证决策。 */
internal interface WidgetAutoRefreshGateway {
    fun enqueuePeriodic(minutes: Long)
    fun cancelPeriodic()
}

/**
 * 周期自动刷新（15/30/60/关）：
 * - 只按真实存在的 widget id 读取配置（`AppWidgetManager.getAppWidgetIds ∩ WidgetConfigStore`）；
 * - 取最短非 Off 周期，唯一周期任务运行 [WidgetRefreshWorker]，约束网络可用；
 * - 全部 Off / 无组件时取消任务。
 */
object WidgetRefreshScheduler {
    const val UNIQUE_WORK_NAME = "mytoken-widget-auto-refresh"
    const val MIN_PERIODIC_INTERVAL_MINUTES = 15L

    fun shortestInterval(configs: List<WidgetConfig>): WidgetAutoRefreshInterval? =
        configs.asSequence()
            .map { it.autoRefreshInterval }
            .filter { it.minutes != null }
            .minByOrNull { it.minutes ?: Long.MAX_VALUE }

    /** 真实存在组件的配置（按真实 widget id 读取，孤儿配置不驱动周期调度）。 */
    internal fun realConfigs(context: Context): List<WidgetConfig> {
        val store = WidgetConfigStore(context)
        return WidgetPresence.realWidgetEntries(context).map { (id, kind) -> store.load(id, kind) }
    }

    fun sync(context: Context) {
        val configs = realConfigs(context)
        val interval = shortestInterval(configs)
        apply(WorkManagerAutoRefreshGateway(context.applicationContext), interval)
        AppLog.log(
            AppLogLevel.Info,
            "widget_scheduler_sync",
            "widgetCount=${configs.size} interval=${interval?.name ?: "Off"} " +
                "action=${if (interval?.minutes == null) "cancel" else "enqueue"}",
        )
    }

    internal fun syncWithGateway(
        context: Context,
        gateway: WidgetAutoRefreshGateway,
        configsProvider: () -> List<WidgetConfig> = { realConfigs(context) },
    ) {
        apply(gateway, shortestInterval(configsProvider()))
    }

    internal fun apply(gateway: WidgetAutoRefreshGateway, interval: WidgetAutoRefreshInterval?) {
        val minutes = interval?.minutes
        if (minutes == null) {
            gateway.cancelPeriodic()
        } else {
            gateway.enqueuePeriodic(minutes.coerceAtLeast(MIN_PERIODIC_INTERVAL_MINUTES))
        }
    }

    internal fun buildRequest(minutes: Long): PeriodicWorkRequest {
        val resolvedMinutes = minutes.coerceAtLeast(MIN_PERIODIC_INTERVAL_MINUTES)
        return PeriodicWorkRequestBuilder<WidgetRefreshWorker>(resolvedMinutes, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setInputData(WidgetRefresher.periodicInputData())
            .build()
    }
}

private class WorkManagerAutoRefreshGateway(context: Context) : WidgetAutoRefreshGateway {
    private val workManager = WorkManager.getInstance(context)

    override fun enqueuePeriodic(minutes: Long) {
        workManager.enqueueUniquePeriodicWork(
            WidgetRefreshScheduler.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            WidgetRefreshScheduler.buildRequest(minutes),
        )
    }

    override fun cancelPeriodic() {
        workManager.cancelUniqueWork(WidgetRefreshScheduler.UNIQUE_WORK_NAME)
    }
}
