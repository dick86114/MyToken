package ai.routin.mytoken.widget

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** 刷新一批凭证后的收尾动作。 */
internal enum class WidgetRefreshOutcome {
    Success,
    Retry,
    GiveUp,
}

internal const val MAX_REFRESH_ATTEMPTS = 2

/** 最多重试 [MAX_REFRESH_ATTEMPTS] 次；否则唯一任务会长期占位，新点击永远排不进去。 */
internal fun widgetRefreshOutcome(succeeded: Boolean, runAttemptCount: Int): WidgetRefreshOutcome = when {
    succeeded -> WidgetRefreshOutcome.Success
    runAttemptCount < MAX_REFRESH_ATTEMPTS - 1 -> WidgetRefreshOutcome.Retry
    else -> WidgetRefreshOutcome.GiveUp
}

/** 刷新编排器工厂的测试接缝：默认从 MyTokenApplication 的依赖图构建。 */
internal object WidgetRefreshRuntime {
    @Volatile
    var orchestratorFactory: ((Context) -> WidgetRefreshOrchestrator)? = null

    fun orchestrator(context: Context): WidgetRefreshOrchestrator =
        orchestratorFactory?.invoke(context)
            ?: WidgetRefreshOrchestrator.forApp(context)
}

/**
 * 单次刷新 Worker（手动点击与周期任务共用）：
 * 通过 [WidgetRefreshOrchestrator] 并发刷新目标凭证，更新快照并直接重绘组件。
 * 手动刷新不点亮周期态；成功/失败都已在编排器 finally 中落盘与重绘。
 */
class WidgetRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val manual = WidgetRefresher.isManualRefresh(inputData)
        val appWidgetId = WidgetRefresher.appWidgetId(inputData)
        val trigger = if (manual) WidgetRefreshSource.Manual else WidgetRefreshSource.Periodic
        val target = runCatching {
            WidgetRefreshTargetResolver.resolve(applicationContext, appWidgetId)
        }.getOrDefault(WidgetRefreshTarget())
        val result = try {
            WidgetRefreshRuntime.orchestrator(applicationContext).refresh(
                trigger = trigger,
                target = target,
                showRefreshing = manual,
            )
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            AppLog.logThrowable("widget_refresh_failed", failure)
            WidgetRefreshResult(refreshedCount = 0, failedCount = 1, authFailedCount = 0)
        }
        val outcome = widgetRefreshOutcome(result.allSucceeded, runAttemptCount)
        AppLog.log(
            AppLogLevel.Info,
            "widget_refresh_outcome",
            "manual=$manual refreshed=${result.refreshedCount} failed=${result.failedCount} " +
                "auth=${result.authFailedCount} attempt=$runAttemptCount outcome=$outcome",
        )
        return when (outcome) {
            WidgetRefreshOutcome.Success -> Result.success()
            WidgetRefreshOutcome.Retry -> Result.retry()
            WidgetRefreshOutcome.GiveUp -> Result.failure()
        }
    }
}
