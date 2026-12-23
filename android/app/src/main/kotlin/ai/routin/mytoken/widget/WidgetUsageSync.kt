package ai.routin.mytoken.widget

import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** 应用内刷新后合并成一波再重绘组件，避免“主应用更新了但组件还是旧数据”。 */
internal const val WIDGET_SYNC_DEBOUNCE_MILLIS = 1_500L

/**
 * 监听用量状态变化，静默 [debounceMillis] 之后统一重绘一次两种组件。
 * 连续多次状态推送只会触发一次重绘。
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
 * 并统一重绘组件。即使删除最后一条凭证（列表变为空）也会触发一次重绘。
 */
internal fun CoroutineScope.syncWidgetsOnCredentialChanges(
    credentials: Flow<List<ai.routin.mytoken.domain.model.Credential>>,
    debounceMillis: Long = WIDGET_SYNC_DEBOUNCE_MILLIS,
    pruneConfig: suspend (Set<UUID>) -> Unit = {},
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
