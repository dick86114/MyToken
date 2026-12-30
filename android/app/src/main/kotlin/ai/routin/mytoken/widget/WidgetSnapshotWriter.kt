package ai.routin.mytoken.widget

import ai.routin.mytoken.MyTokenApplication
import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.CredentialUsageState
import ai.routin.mytoken.domain.usage.RefreshStatus
import android.content.Context
import java.util.UUID
import kotlinx.coroutines.flow.first

/**
 * 把凭证仓储 + 用量状态 + 主题家族归一化写入单一快照仓库。
 * 调用方（应用监听器 / Provider / Worker / 配置页）都只在 IO 路径调用它，
 * 渲染层本身永远只读 [WidgetSnapshotStore]。
 */
object WidgetSnapshotWriter {

    suspend fun syncFromGraph(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): WidgetSnapshot? {
        val application = context.applicationContext as? MyTokenApplication ?: return null
        return runCatching { syncFromApplication(application, nowMs) }
            .onFailure { AppLog.logThrowable("widget_snapshot_sync_failed", it) }
            .getOrNull()
    }

    private suspend fun syncFromApplication(
        application: MyTokenApplication,
        nowMs: Long,
    ): WidgetSnapshot {
        val graph = application.graph
        val credentials = graph.credentialRepository.observeCredentials().first()
        val states = graph.refreshUseCase.states.value
        val cached = mutableMapOf<UUID, UsageSnapshot?>()
        credentials.forEach { credential ->
            if (states[credential.id]?.snapshot == null) {
                cached[credential.id] = runCatching {
                    graph.credentialRepository.cachedSnapshot(credential.id)
                }.getOrNull()
            }
        }
        val family = runCatching {
            graph.displaySettingsStore.settings.first().themeFamily
        }.getOrDefault(MyTokenThemeFamily.default)
        val store = WidgetSnapshotStore(application)
        return store.update { existing ->
            buildSnapshot(
                existing = existing,
                credentials = credentials,
                states = states,
                cachedSnapshots = cached,
                themeFamily = family,
                nowMs = nowMs,
            )
        }
    }

    /** 纯函数式快照构建：保留上次尝试结果、刷新态与主题家族，可单测。 */
    fun buildSnapshot(
        existing: WidgetSnapshot,
        credentials: List<Credential>,
        states: Map<UUID, CredentialUsageState>,
        cachedSnapshots: Map<UUID, UsageSnapshot?>,
        themeFamily: MyTokenThemeFamily,
        nowMs: Long,
    ): WidgetSnapshot {
        val built = credentials.map { credential ->
            buildCredential(
                credential = credential,
                state = states[credential.id],
                cachedSnapshot = cachedSnapshots[credential.id],
                existing = existing.credential(credential.id.toString()),
                nowMs = nowMs,
            )
        }
        return WidgetSnapshot(
            schemaVersion = WidgetSnapshot.SCHEMA_VERSION,
            revision = existing.revision,
            generatedAtEpochMs = existing.generatedAtEpochMs,
            themeFamily = themeFamily.name,
            refreshStartedAtEpochMs = existing.refreshStartedAtEpochMs,
            credentials = built,
        )
    }

    private fun buildCredential(
        credential: Credential,
        state: CredentialUsageState?,
        cachedSnapshot: UsageSnapshot?,
        existing: WidgetSnapshotCredential?,
        nowMs: Long,
    ): WidgetSnapshotCredential {
        var source: UsageSnapshot? = null
        var isStale = false
        var attempt: WidgetAttemptResult? = existing?.lastAttemptResult
        var attemptAt: Long? = existing?.lastAttemptAtEpochMs

        when {
            state?.snapshot != null && state.status == RefreshStatus.Ready -> {
                source = state.snapshot
                isStale = state.isStale
                if (!state.isStale) {
                    attempt = WidgetAttemptResult.Success
                    attemptAt = nowMs
                }
            }
            state?.status == RefreshStatus.Failed -> {
                source = state.snapshot ?: cachedSnapshot
                isStale = true
                attempt = failureResult(state.error)
                attemptAt = nowMs
            }
            state?.status == RefreshStatus.Disabled -> {
                source = cachedSnapshot
                isStale = true
            }
            state?.snapshot != null -> {
                source = state.snapshot
                isStale = state.isStale || existing?.isStale == true
            }
            else -> {
                source = cachedSnapshot
                isStale = if (source != null) {
                    true
                } else {
                    existing?.isStale ?: false
                }
            }
        }

        return WidgetPresentationBuilder.buildCredential(
            credential = credential,
            snapshot = source,
            lastAttemptResult = attempt,
            lastAttemptAtEpochMs = attemptAt,
            isStale = isStale,
            existing = existing,
        )
    }

    private fun failureResult(error: Throwable?): WidgetAttemptResult = when (error) {
        is AppError.Authentication -> WidgetAttemptResult.Auth
        is AppError.Network -> WidgetAttemptResult.Network
        else -> WidgetAttemptResult.Other
    }
}
