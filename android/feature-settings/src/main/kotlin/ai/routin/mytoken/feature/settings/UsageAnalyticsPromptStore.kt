package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 匿名使用统计引导弹窗所需的持久化状态。 */
data class UsageAnalyticsPromptState(
    val analyticsEnabled: Boolean = false,
    val promptShown: Boolean = false,
    val promptDeclined: Boolean = false,
)

/**
 * 引导弹窗的领取与决定记录。领取与 `promptShown` 落盘在同一次 DataStore edit 中完成，
 * 避免旋转、重建或多入口同时展示弹窗。
 */
interface UsageAnalyticsPromptStore {
    val state: Flow<UsageAnalyticsPromptState>

    /** 原子判定并记录已弹：仅当未开启且未处理过时返回 true。 */
    suspend fun claimPrompt(): Boolean

    /** 记录用户选择「愿意，去开启」；不改变统计开关。 */
    suspend fun markPromptAccepted()

    /** 记录用户选择「暂不开启」或关闭弹窗；不改变统计开关。 */
    suspend fun markPromptDeclined()
}

class AppPreferencesUsageAnalyticsPromptStore(
    private val preferencesRepository: AppPreferencesRepository,
) : UsageAnalyticsPromptStore {

    override val state: Flow<UsageAnalyticsPromptState> =
        preferencesRepository.preferences.map { prefs ->
            UsageAnalyticsPromptState(
                analyticsEnabled = prefs.usageAnalyticsEnabled,
                promptShown = prefs.usageAnalyticsPromptShown,
                promptDeclined = prefs.usageAnalyticsPromptDeclined,
            )
        }

    override suspend fun claimPrompt(): Boolean =
        preferencesRepository.claimUsageAnalyticsPrompt()

    override suspend fun markPromptAccepted() =
        preferencesRepository.markUsageAnalyticsPromptAccepted()

    override suspend fun markPromptDeclined() =
        preferencesRepository.markUsageAnalyticsPromptDeclined()
}
