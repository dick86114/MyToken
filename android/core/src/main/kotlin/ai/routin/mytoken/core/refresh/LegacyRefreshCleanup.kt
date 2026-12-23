package ai.routin.mytoken.core.refresh

import android.content.Context
import androidx.work.WorkManager

/**
 * 后台周期刷新已正式移除。仅在升级后的进程启动时取消旧版本遗留的
 * WorkManager 周期任务，避免升级用户继续运行已废弃的 Worker。
 */
object LegacyRefreshCleanup {
    const val LEGACY_UNIQUE_WORK_NAME = "mytoken-background-refresh"

    fun cancel(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(LEGACY_UNIQUE_WORK_NAME)
        }.onFailure { failure ->
            println("MyToken: failed to cancel legacy refresh work: ${failure.javaClass.simpleName}")
        }
    }
}
