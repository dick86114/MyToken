package ai.routin.mytoken.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** 应用内刷新后合并成一波再写快照并重绘组件，避免“主应用更新了但组件还是旧数据”。 */
internal const val WIDGET_SYNC_DEBOUNCE_MILLIS = 1_500L

/**
 * 监听用量状态变化，静默 [debounceMillis] 之后统一执行一次 [onChanged]（写快照 + 重绘）。
 */
internal fun CoroutineScope.syncWidgetsOnUsageChanges(
    states: Flow<*>,
    debounceMillis: Long = WIDGET_SYNC_DEBOUNCE_MILLIS,
    redrawAll: suspend () -> Unit,
): Job = launch {
    states.collectLatest {
        delay(debounceMillis)
        runCatching { redrawAll() }
    }
}

/**
 * 监听凭证仓储变化（删除/启停/改名/编辑保存），去重并 debounce 后清理失效组件配置
 * 并写入快照/重绘。即使删除最后一条凭证（列表变为空）也会触发一次。
 */
internal fun CoroutineScope.syncWidgetsOnCredentialChanges(
    credentials: Flow<List<ai.routin.mytoken.domain.model.Credential>>,
    debounceMillis: Long = WIDGET_SYNC_DEBOUNCE_MILLIS,
    pruneConfig: suspend (Set<java.util.UUID>) -> Unit = {},
    redrawAll: suspend () -> Unit,
): Job = launch {
    credentials
        .distinctUntilChanged()
        .drop(1)
        .collectLatest { list ->
            delay(debounceMillis)
            val existingIds = list.mapTo(HashSet()) { it.id }
            runCatching { pruneConfig(existingIds) }
            runCatching { redrawAll() }
        }
}

/** 组件入口（Provider/刷新动作）共用的组件列表辅助。 */
internal object WidgetAppWidgetIds {
    fun forKind(context: Context, kind: WidgetKind): IntArray {
        val manager = AppWidgetManager.getInstance(context)
        val component = when (kind) {
            WidgetKind.Credential -> android.content.ComponentName(
                context,
                CredentialWidgetProvider::class.java,
            )
            WidgetKind.Overview -> android.content.ComponentName(
                context,
                OverviewWidgetProvider::class.java,
            )
        }
        return manager.getAppWidgetIds(component)
    }
}
