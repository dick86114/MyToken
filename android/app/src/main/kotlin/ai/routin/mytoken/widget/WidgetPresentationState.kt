package ai.routin.mytoken.widget

import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.CredentialUsageState

enum class WidgetPresentationStatus {
    Ready,
    Loading,
    Stale,
    RefreshFailed,
    AuthenticationFailed,
    Disabled,
    MissingCredential,
    NoMetrics,
    FixedMetricUnavailable,
}

enum class WidgetFailureKind {
    Authentication,
    Other,
}

object WidgetPresentationStateResolver {
    fun resolve(
        isEnabled: Boolean,
        hasSnapshot: Boolean,
        isStale: Boolean,
        isRefreshing: Boolean,
        failure: WidgetFailureKind?,
        metricCount: Int,
        fixedMetricUnavailable: Boolean,
    ): WidgetPresentationStatus {
        if (!isEnabled) return WidgetPresentationStatus.Disabled
        if (failure == WidgetFailureKind.Authentication) {
            return WidgetPresentationStatus.AuthenticationFailed
        }
        if (!hasSnapshot || isRefreshing) return WidgetPresentationStatus.Loading
        if (failure != null) return WidgetPresentationStatus.RefreshFailed
        if (isStale) return WidgetPresentationStatus.Stale
        if (metricCount == 0) return WidgetPresentationStatus.NoMetrics
        if (fixedMetricUnavailable) return WidgetPresentationStatus.FixedMetricUnavailable
        return WidgetPresentationStatus.Ready
    }

    fun copy(status: WidgetPresentationStatus): String = when (status) {
        WidgetPresentationStatus.Ready -> "数据已更新"
        WidgetPresentationStatus.Loading -> "正在获取"
        WidgetPresentationStatus.Stale -> "缓存数据"
        WidgetPresentationStatus.RefreshFailed -> "更新失败 · 显示上次成功数据"
        WidgetPresentationStatus.AuthenticationFailed -> "需要重新登录/更换凭证"
        WidgetPresentationStatus.Disabled -> "已停用 · 显示缓存"
        WidgetPresentationStatus.MissingCredential -> "凭证不存在，请重新配置"
        WidgetPresentationStatus.NoMetrics -> "该套餐暂无可用指标"
        WidgetPresentationStatus.FixedMetricUnavailable -> "主指标暂不可用"
    }

    /** 组件空间有限时的精简状态文案；正常状态不占文字。 */
    fun shortCopy(status: WidgetPresentationStatus): String = when (status) {
        WidgetPresentationStatus.Ready -> ""
        WidgetPresentationStatus.Loading -> "正在获取"
        WidgetPresentationStatus.Stale -> "缓存数据"
        WidgetPresentationStatus.RefreshFailed -> "更新失败"
        WidgetPresentationStatus.AuthenticationFailed -> "需重新登录"
        WidgetPresentationStatus.Disabled -> "已停用"
        WidgetPresentationStatus.MissingCredential -> "凭证不存在"
        WidgetPresentationStatus.NoMetrics -> "暂无可用指标"
        WidgetPresentationStatus.FixedMetricUnavailable -> "主指标不可用"
    }

    /** 状态脚注：精简状态 + 「更新于 HH:mm」；均无时回落到完整文案。 */
    fun footnote(status: WidgetPresentationStatus, updatedAtText: String?): String =
        listOfNotNull(
            shortCopy(status).takeIf { it.isNotBlank() },
            updatedAtText?.takeIf { it.isNotBlank() },
        ).joinToString(" · ").ifBlank { copy(status) }

    fun usesHighUsageColor(status: WidgetPresentationStatus): Boolean =
        status != WidgetPresentationStatus.Stale

    fun isErrorStatus(status: WidgetPresentationStatus): Boolean = when (status) {
        WidgetPresentationStatus.RefreshFailed,
        WidgetPresentationStatus.AuthenticationFailed,
        WidgetPresentationStatus.MissingCredential,
        -> true
        else -> false
    }
}

/** 冷进程 Widget 解析后的快照来源：进程内实时快照，或按当前阈值归一化后的缓存兜底。 */
data class WidgetSnapshotResolution(
    val snapshot: UsageSnapshot?,
    val isStale: Boolean,
    val usedCacheFallback: Boolean,
)

/**
 * Widget 冷启动时 `refreshUseCase.states` 可能为空；此时回退 `cachedSnapshot`
 * 必须视为 stale，并用当前阈值重新归一化健康状态，避免把缓存误标为「数据已更新」。
 */
fun resolveWidgetUsageSnapshot(
    usageState: CredentialUsageState?,
    cachedSnapshot: UsageSnapshot?,
    normalize: (UsageSnapshot) -> UsageSnapshot,
): WidgetSnapshotResolution {
    val liveSnapshot = usageState?.snapshot
    if (liveSnapshot != null) {
        return WidgetSnapshotResolution(
            snapshot = liveSnapshot,
            isStale = usageState.isStale,
            usedCacheFallback = false,
        )
    }
    if (cachedSnapshot != null) {
        val normalized = runCatching { normalize(cachedSnapshot) }.getOrDefault(cachedSnapshot)
        return WidgetSnapshotResolution(
            snapshot = normalized,
            isStale = true,
            usedCacheFallback = true,
        )
    }
    return WidgetSnapshotResolution(
        snapshot = null,
        isStale = usageState?.isStale == true,
        usedCacheFallback = false,
    )
}
