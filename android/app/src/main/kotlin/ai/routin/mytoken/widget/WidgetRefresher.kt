package ai.routin.mytoken.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf

/** 桌面组件刷新入口：手动加急一次刷新（与自动周期任务互不取消）。 */
internal object WidgetRefresher {

    const val ACTION_REFRESH = "ai.routin.mytoken.action.WIDGET_REFRESH"
    const val EXTRA_WIDGET_ID = "appWidgetId"
    internal const val UNIQUE_WORK_NAME = "mytoken-widget-refresh-all"

    /** Worker 通过该入参区分手动加急刷新与周期自动刷新。 */
    const val KEY_MANUAL_REFRESH = "manual_refresh"

    /**
     * 同一时刻只保留一个全局刷新任务。KEEP 语义保证连点刷新不会取消正在进行的
     * 网络请求，也不会重复排队，任务结束后再次点击即可重新入队。
     */
    val existingWorkPolicy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP

    internal fun manualInputData() = workDataOf(KEY_MANUAL_REFRESH to true)

    internal fun periodicInputData() = workDataOf(KEY_MANUAL_REFRESH to false)

    internal fun isManualRefresh(inputData: androidx.work.Data): Boolean =
        inputData.getBoolean(KEY_MANUAL_REFRESH, false)

    fun refreshPendingIntent(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(context, CredentialWidgetProvider::class.java)
            .setAction(ACTION_REFRESH)
            .putExtra(EXTRA_WIDGET_ID, appWidgetId)
        return PendingIntent.getBroadcast(
            context,
            appWidgetId + 200_000,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun enqueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(manualInputData())
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            existingWorkPolicy,
            request,
        )
    }
}

/** 检查桌面上是否还有任意 MyToken 组件，避免没有组件时无意义重绘。 */
internal object WidgetPresence {
    fun hasAnyWidgets(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        val credentialProvider = ComponentName(context, CredentialWidgetProvider::class.java)
        val overviewProvider = ComponentName(context, OverviewWidgetProvider::class.java)
        return manager.getAppWidgetIds(credentialProvider).isNotEmpty() ||
            manager.getAppWidgetIds(overviewProvider).isNotEmpty()
    }
}
