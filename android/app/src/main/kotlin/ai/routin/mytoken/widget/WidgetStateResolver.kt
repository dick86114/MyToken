package ai.routin.mytoken.widget

enum class WidgetDisplayState {
    Normal,
    Refreshing,
    Failed,
    AuthFailed,
    Disabled,
    Stale,
    NoData,
    NoMetrics,
    Unconfigured,
}

enum class WidgetRefreshKind {
    Idle,
    Progress,
    Badge,
    Key,
    Off,
    None,
}

/** 单凭证一次渲染的视觉状态（由快照 + 当前时间纯函数推导）。 */
data class WidgetCredentialVisual(
    val display: WidgetDisplayState,
    val refreshKind: WidgetRefreshKind,
    val refreshing: Boolean,
    val dimValues: Boolean,
    val footText: String?,
)

/**
 * 状态机（纯函数）：渲染只依赖快照与当前时间，不读 Room/内存实时态。
 *
 * 单凭证优先级：未配置 → 停用 → 认证失败 → 无数据/无指标 → 刷新中 → 失败 → 过期 → 正常。
 * 停用 / 过期不触发告警色（dimValues=true）；失败保留上次数据且不灰化。
 */
object WidgetStateResolver {

    fun isFailed(credential: WidgetSnapshotCredential): Boolean =
        credential.lastAttemptResult == WidgetAttemptResult.Network ||
            credential.lastAttemptResult == WidgetAttemptResult.Other

    fun isAuthFailed(credential: WidgetSnapshotCredential): Boolean =
        credential.lastAttemptResult == WidgetAttemptResult.Auth

    fun unconfiguredVisual(): WidgetCredentialVisual = WidgetCredentialVisual(
        display = WidgetDisplayState.Unconfigured,
        refreshKind = WidgetRefreshKind.None,
        refreshing = false,
        dimValues = false,
        footText = null,
    )

    fun credentialState(
        snapshot: WidgetSnapshot,
        credentialId: String?,
        nowMs: Long,
    ): WidgetCredentialVisual {
        if (credentialId == null) return unconfiguredVisual()
        val credential = snapshot.credential(credentialId) ?: return unconfiguredVisual()
        return credentialState(snapshot, credential, nowMs)
    }

    fun credentialState(
        snapshot: WidgetSnapshot,
        credential: WidgetSnapshotCredential,
        nowMs: Long,
    ): WidgetCredentialVisual {
        val refreshing = snapshot.isRefreshing(nowMs)
        if (!credential.isEnabled) {
            return WidgetCredentialVisual(
                display = WidgetDisplayState.Disabled,
                refreshKind = WidgetRefreshKind.Off,
                refreshing = false,
                dimValues = credential.hasData,
                footText = "已停用",
            )
        }
        if (isAuthFailed(credential)) {
            return WidgetCredentialVisual(
                display = WidgetDisplayState.AuthFailed,
                refreshKind = WidgetRefreshKind.Key,
                refreshing = false,
                dimValues = false,
                footText = "需重新登录",
            )
        }
        if (!credential.hasData) {
            val display = if (credential.hasLoadedSnapshot) {
                WidgetDisplayState.NoMetrics
            } else {
                WidgetDisplayState.NoData
            }
            val failed = isFailed(credential)
            return WidgetCredentialVisual(
                display = display,
                refreshKind = when {
                    refreshing -> WidgetRefreshKind.Progress
                    failed -> WidgetRefreshKind.Badge
                    else -> WidgetRefreshKind.Idle
                },
                refreshing = refreshing,
                dimValues = true,
                footText = if (refreshing) "正在刷新" else null,
            )
        }
        if (refreshing) {
            return WidgetCredentialVisual(
                display = WidgetDisplayState.Refreshing,
                refreshKind = WidgetRefreshKind.Progress,
                refreshing = true,
                dimValues = false,
                footText = "正在刷新",
            )
        }
        if (isFailed(credential)) {
            return WidgetCredentialVisual(
                display = WidgetDisplayState.Failed,
                refreshKind = WidgetRefreshKind.Badge,
                refreshing = false,
                dimValues = false,
                footText = "更新失败",
            )
        }
        if (credential.isStale) {
            return WidgetCredentialVisual(
                display = WidgetDisplayState.Stale,
                refreshKind = WidgetRefreshKind.Idle,
                refreshing = false,
                dimValues = true,
                footText = WidgetTimeFormatter.cachedClock(credential.fetchedAtEpochMs),
            )
        }
        return WidgetCredentialVisual(
            display = WidgetDisplayState.Normal,
            refreshKind = WidgetRefreshKind.Idle,
            refreshing = false,
            dimValues = false,
            footText = null,
        )
    }

    fun overviewItemState(
        snapshot: WidgetSnapshot,
        credential: WidgetSnapshotCredential,
        nowMs: Long,
    ): WidgetDisplayState {
        val refreshing = snapshot.isRefreshing(nowMs)
        if (!credential.isEnabled) return WidgetDisplayState.Disabled
        if (isAuthFailed(credential)) return WidgetDisplayState.AuthFailed
        if (!credential.hasData) {
            return if (credential.hasLoadedSnapshot) {
                WidgetDisplayState.NoMetrics
            } else {
                WidgetDisplayState.NoData
            }
        }
        if (refreshing) return WidgetDisplayState.Refreshing
        if (isFailed(credential)) return WidgetDisplayState.Failed
        if (credential.isStale) return WidgetDisplayState.Stale
        return WidgetDisplayState.Normal
    }

    fun overviewItemDimmed(state: WidgetDisplayState): Boolean =
        state == WidgetDisplayState.Disabled || state == WidgetDisplayState.Stale

    fun overviewRefreshKind(
        visible: List<WidgetSnapshotCredential>,
        states: Map<String, WidgetDisplayState>,
        refreshing: Boolean,
        unconfigured: Boolean,
    ): WidgetRefreshKind = when {
        unconfigured -> WidgetRefreshKind.None
        visible.isEmpty() -> WidgetRefreshKind.Idle
        refreshing -> WidgetRefreshKind.Progress
        visible.any { states[it.id] == WidgetDisplayState.AuthFailed || isAuthFailed(it) } ->
            WidgetRefreshKind.Key
        visible.any { isFailed(it) } -> WidgetRefreshKind.Badge
        visible.all { states[it.id] == WidgetDisplayState.Disabled } -> WidgetRefreshKind.Off
        else -> WidgetRefreshKind.Idle
    }

    /** 总览全局展示状态（供顶栏内容或 Micro 单条使用）。 */
    fun overviewDisplayState(
        visible: List<WidgetSnapshotCredential>,
        states: Map<String, WidgetDisplayState>,
        refreshing: Boolean,
        unconfigured: Boolean,
    ): WidgetDisplayState = when {
        unconfigured -> WidgetDisplayState.Unconfigured
        visible.isEmpty() -> WidgetDisplayState.NoData
        refreshing -> WidgetDisplayState.Refreshing
        visible.any { states[it.id] == WidgetDisplayState.AuthFailed || isAuthFailed(it) } ->
            WidgetDisplayState.AuthFailed
        visible.any { isFailed(it) } -> WidgetDisplayState.Failed
        visible.all { states[it.id] == WidgetDisplayState.Disabled } -> WidgetDisplayState.Disabled
        visible.all { states[it.id] == WidgetDisplayState.Stale } -> WidgetDisplayState.Stale
        else -> WidgetDisplayState.Normal
    }
}
