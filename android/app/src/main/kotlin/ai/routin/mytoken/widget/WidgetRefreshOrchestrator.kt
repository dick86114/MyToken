package ai.routin.mytoken.widget

import ai.routin.mytoken.MyTokenApplication
import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.usage.RefreshStatus
import android.content.Context
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

enum class WidgetRefreshSource(val wire: String) {
    Manual("manual"),
    Periodic("periodic"),
    Config("config"),
}

data class WidgetRefreshTarget(
    val credentialIds: Set<UUID> = emptySet(),
    val includeAllEnabled: Boolean = false,
)

data class WidgetRefreshResult(
    val refreshedCount: Int,
    val failedCount: Int,
    val authFailedCount: Int,
) {
    val allSucceeded: Boolean get() = failedCount == 0 && authFailedCount == 0
}

/**
 * 刷新编排器（唯一、可重入）：
 * - 并发上限 3；同一凭证进程内去重（第二个调用方等待第一个结果）；
 * - 单凭证超时 20s、失败重试最多 2 次（认证失败不重试）；
 * - finally 里一定清理「刷新中」、把失败结果落盘并重绘组件；
 * - 日志只写计数/耗时/触发源，不含凭证名、密钥或错误正文。
 */
class WidgetRefreshOrchestrator(
    private val snapshotStore: WidgetSnapshotStore,
    private val loadCredentials: suspend () -> List<Credential>,
    private val refreshCredential: suspend (Credential) -> RefreshStatus,
    private val errorOf: (UUID) -> Throwable? = { null },
    private val syncSnapshot: suspend () -> Unit = {},
    private val redraw: suspend () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val timeoutMs: Long = 20_000L,
    private val maxConcurrency: Int = 3,
    private val maxAttempts: Int = 2,
    private val retryDelayMs: Long = 250L,
    private val logger: (String, String) -> Unit = { event, details ->
        AppLog.log(AppLogLevel.Info, event, details)
    },
) {
    private data class Outcome(
        val credentialId: UUID,
        val success: Boolean,
        val authFailed: Boolean,
        val failureResult: WidgetAttemptResult?,
    )

    suspend fun refresh(
        trigger: WidgetRefreshSource,
        target: WidgetRefreshTarget,
        showRefreshing: Boolean = true,
    ): WidgetRefreshResult {
        val startedAt = clock()
        logger("widget_refresh_started", "trigger=${trigger.wire}")
        if (showRefreshing) {
            runCatching { snapshotStore.markRefreshing(true) }
        }
        var refreshedCount = 0
        var failedCount = 0
        var authFailedCount = 0
        val failedMarks = ConcurrentHashMap<UUID, WidgetAttemptResult>()
        try {
            val credentials = loadCredentials()
            val targets = if (target.includeAllEnabled) {
                credentials.filter { it.isEnabled }
            } else {
                credentials.filter { it.isEnabled && it.id in target.credentialIds }
            }.distinctBy { it.id }
            coroutineScope {
                val semaphore = Semaphore(maxConcurrency)
                val outcomes = targets.map { credential ->
                    async { refreshOne(credential, semaphore) }
                }.awaitAll()
                outcomes.forEach { outcome ->
                    when {
                        outcome.success -> refreshedCount++
                        outcome.authFailed -> {
                            authFailedCount++
                            failedMarks[outcome.credentialId] = WidgetAttemptResult.Auth
                        }
                        else -> {
                            failedCount++
                            failedMarks[outcome.credentialId] =
                                outcome.failureResult ?: WidgetAttemptResult.Other
                        }
                    }
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            failedCount++
            logger("widget_refresh_error", "trigger=${trigger.wire} class=${failure.javaClass.simpleName}")
        } finally {
            withContext(NonCancellable) {
                if (showRefreshing) {
                    runCatching { snapshotStore.markRefreshing(false) }
                }
                runCatching { syncSnapshot() }.onFailure {
                    logger("widget_snapshot_sync_failed", "class=${it.javaClass.simpleName}")
                }
                failedMarks.forEach { (credentialId, result) ->
                    runCatching {
                        snapshotStore.markAttemptFailure(credentialId.toString(), result, clock())
                    }
                }
                runCatching { redraw() }.onFailure {
                    logger("widget_redraw_failed", "class=${it.javaClass.simpleName}")
                }
                logger(
                    "widget_refresh_finished",
                    "trigger=${trigger.wire} refreshed=$refreshedCount failed=$failedCount " +
                        "auth=$authFailedCount durationMs=${clock() - startedAt}",
                )
            }
        }
        return WidgetRefreshResult(
            refreshedCount = refreshedCount,
            failedCount = failedCount,
            authFailedCount = authFailedCount,
        )
    }

    private suspend fun refreshOne(
        credential: Credential,
        semaphore: Semaphore,
    ): Outcome {
        val (deferred, isOwner) = inFlightMutex.withLock {
            inFlight[credential.id]?.let { return@withLock it to false }
            CompletableDeferred<Outcome>().also { inFlight[credential.id] = it } to true
        }
        if (!isOwner) {
            return deferred.await()
        }
        var outcome = Outcome(credential.id, success = false, authFailed = false, failureResult = WidgetAttemptResult.Other)
        try {
            semaphore.withPermit {
                var attempt = 1
                while (true) {
                    var timedOut = false
                    val status = try {
                        withTimeout(timeoutMs) { refreshCredential(credential) }
                    } catch (timeout: TimeoutCancellationException) {
                        timedOut = true
                        RefreshStatus.Failed
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Throwable) {
                        RefreshStatus.Failed
                    }
                    if (status == RefreshStatus.Ready) {
                        outcome = Outcome(credential.id, success = true, authFailed = false, failureResult = null)
                        break
                    }
                    val error = if (timedOut) null else errorOf(credential.id)
                    if (error is AppError.Authentication) {
                        outcome = Outcome(credential.id, success = false, authFailed = true, failureResult = WidgetAttemptResult.Auth)
                        break
                    }
                    if (attempt >= maxAttempts) {
                        outcome = Outcome(
                            credentialId = credential.id,
                            success = false,
                            authFailed = false,
                            failureResult = when (error) {
                                is AppError.Network -> WidgetAttemptResult.Network
                                else -> WidgetAttemptResult.Other
                            },
                        )
                        break
                    }
                    attempt++
                    delay(retryDelayMs)
                }
            }
        } catch (cancellation: CancellationException) {
            outcome = Outcome(credential.id, success = false, authFailed = false, failureResult = WidgetAttemptResult.Other)
            deferred.complete(outcome)
            throw cancellation
        } finally {
            inFlightMutex.withLock {
                if (inFlight[credential.id] === deferred) {
                    inFlight.remove(credential.id)
                }
            }
        }
        deferred.complete(outcome)
        return outcome
    }

    companion object {
        private val inFlightMutex = Mutex()
        private val inFlight = mutableMapOf<UUID, CompletableDeferred<Outcome>>()

        fun forApp(context: Context): WidgetRefreshOrchestrator {
            val application = context.applicationContext as MyTokenApplication
            val graph = application.graph
            return WidgetRefreshOrchestrator(
                snapshotStore = WidgetSnapshotStore(application),
                loadCredentials = { graph.credentialRepository.observeCredentials().first() },
                refreshCredential = { credential ->
                    graph.refreshUseCase.refresh(credential)
                    graph.refreshUseCase.states.value[credential.id]?.status ?: RefreshStatus.Failed
                },
                errorOf = { id -> graph.refreshUseCase.states.value[id]?.error },
                syncSnapshot = { WidgetSnapshotWriter.syncFromGraph(application) },
                redraw = { WidgetUpdateDispatcher.updateAll(application) },
            )
        }
    }
}

/** 根据真实存在的 widget id 与配置计算刷新目标凭证集合。 */
object WidgetRefreshTargetResolver {
    fun fromConfigs(configs: List<WidgetConfig>): WidgetRefreshTarget {
        val includeAllEnabled = configs.any {
            it.kind == WidgetKind.Overview && it.overviewSource == WidgetOverviewSource.AllEnabled
        }
        val ids = mutableSetOf<UUID>()
        configs.forEach { config ->
            when (config.kind) {
                WidgetKind.Credential -> config.credentialId?.let(ids::add)
                WidgetKind.Overview -> ids.addAll(config.limitedOverviewCredentialIds)
            }
        }
        return WidgetRefreshTarget(
            credentialIds = ids,
            includeAllEnabled = includeAllEnabled,
        )
    }

    fun resolve(context: Context, appWidgetId: Int?): WidgetRefreshTarget {
        val store = WidgetConfigStore(context)
        if (appWidgetId != null) {
            val kind = WidgetUpdateDispatcher.resolveKind(context, appWidgetId)
            return fromConfigs(listOf(store.load(appWidgetId, kind)))
        }
        val manager = android.appwidget.AppWidgetManager.getInstance(context)
        val credentialIds = manager.getAppWidgetIds(
            android.content.ComponentName(context, CredentialWidgetProvider::class.java)
        )
        val overviewIds = manager.getAppWidgetIds(
            android.content.ComponentName(context, OverviewWidgetProvider::class.java)
        )
        val configs = buildList {
            credentialIds.forEach { id -> add(store.load(id, WidgetKind.Credential)) }
            overviewIds.forEach { id -> add(store.load(id, WidgetKind.Overview)) }
        }
        return fromConfigs(configs)
    }
}
