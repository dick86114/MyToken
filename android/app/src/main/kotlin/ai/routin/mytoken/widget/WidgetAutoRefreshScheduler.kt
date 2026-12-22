package ai.routin.mytoken.widget

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** 调度器依赖的 WorkManager 最小操作面，便于在 JVM 单测中验证决策。 */
internal interface WidgetAutoRefreshGateway {
    fun enqueuePeriodic(minutes: Long)
    fun cancelPeriodic()
}

/**
 * 组件自动刷新调度：读取所有已配置组件的周期，取最短的非 Off 周期，
 * 用唯一周期任务运行 [WidgetRefreshWorker]；全部 Off 或无组件时取消。
 *
 * 周期任务与手动点击触发的唯一一次任务（[WidgetRefresher] 的
 * `mytoken-widget-refresh-all`）互不取消。
 */
object WidgetAutoRefreshScheduler {
    const val UNIQUE_WORK_NAME = "mytoken-widget-auto-refresh"

    /** Android WorkManager 允许的最小周期（分钟）；更短设置会被抬到此值。 */
    const val MIN_PERIODIC_INTERVAL_MINUTES = 15L

    fun shortestInterval(configs: List<WidgetConfig>): WidgetAutoRefreshInterval? =
        configs.asSequence()
            .map { it.autoRefreshInterval }
            .filter { it.minutes != null }
            .minByOrNull { it.minutes ?: Long.MAX_VALUE }

    /** 读取全部已配置组件并同步周期任务；配置保存/删除、Provider 回调与启动时调用。 */
    fun sync(context: Context) {
        val configs = WidgetConfigStore(context).loadAll()
        apply(WorkManagerAutoRefreshGateway(context.applicationContext), shortestInterval(configs))
    }

    internal fun syncWithGateway(context: Context, gateway: WidgetAutoRefreshGateway) {
        val configs = WidgetConfigStore(context).loadAll()
        apply(gateway, shortestInterval(configs))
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
            WidgetAutoRefreshScheduler.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            WidgetAutoRefreshScheduler.buildRequest(minutes),
        )
    }

    override fun cancelPeriodic() {
        workManager.cancelUniqueWork(WidgetAutoRefreshScheduler.UNIQUE_WORK_NAME)
    }
}
