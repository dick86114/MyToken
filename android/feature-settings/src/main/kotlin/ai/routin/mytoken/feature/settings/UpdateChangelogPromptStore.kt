package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import ai.routin.mytoken.data.preferences.UpdateChangelogClaimResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 更新日志弹窗所需的持久化状态：上次启动/处理过的版本号与版本名。 */
data class UpdateChangelogPromptState(
    val lastLaunchedVersionCode: Long? = null,
    val lastLaunchedVersionName: String? = null,
)

/**
 * 更新日志弹窗的领取与基线落盘。判定与写入在同一次 DataStore edit 中原子完成，
 * 保证旋转、重建、进程重启都不会重复弹窗。
 */
interface UpdateChangelogPromptStore {
    val state: Flow<UpdateChangelogPromptState>

    suspend fun claimPrompt(
        currentVersionCode: Long,
        currentVersionName: String,
        isFreshInstall: Boolean,
    ): UpdateChangelogClaimResult
}

class AppPreferencesUpdateChangelogPromptStore(
    private val preferencesRepository: AppPreferencesRepository,
) : UpdateChangelogPromptStore {

    override val state: Flow<UpdateChangelogPromptState> =
        preferencesRepository.preferences.map { prefs ->
            UpdateChangelogPromptState(
                lastLaunchedVersionCode = prefs.lastLaunchedVersionCode,
                lastLaunchedVersionName = prefs.lastLaunchedVersionName,
            )
        }

    override suspend fun claimPrompt(
        currentVersionCode: Long,
        currentVersionName: String,
        isFreshInstall: Boolean,
    ): UpdateChangelogClaimResult = preferencesRepository.claimUpdateChangelog(
        currentVersionCode = currentVersionCode,
        currentVersionName = currentVersionName,
        isFreshInstall = isFreshInstall,
    )
}
