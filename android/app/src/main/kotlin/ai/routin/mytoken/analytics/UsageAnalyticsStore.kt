package ai.routin.mytoken.analytics

import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import ai.routin.mytoken.data.preferences.UsageAnalyticsStoredState
import kotlinx.coroutines.flow.first

/** 上报器需要的本地偏好读写；单测可注入内存实现。 */
interface UsageAnalyticsStore {
    suspend fun read(): UsageAnalyticsStoredState

    /** 已有 installId 时直接返回；否则生成一个并持久化，关闭开关也不删除。 */
    suspend fun installIdOrCreate(generator: () -> String): String

    /** 无论请求成功与否都记录尝试时间与版本，避免失败后重试风暴。 */
    suspend fun recordAttempt(attemptAtMillis: Long, version: String)
}

/** 复用设置 DataStore：与「匿名使用统计」开关共享同一份偏好文件。 */
class AppPreferencesUsageAnalyticsStore(
    private val repository: AppPreferencesRepository,
) : UsageAnalyticsStore {

    override suspend fun read(): UsageAnalyticsStoredState =
        repository.usageAnalyticsState.first()

    override suspend fun installIdOrCreate(generator: () -> String): String =
        repository.getOrCreateUsageAnalyticsInstallId(generator)

    override suspend fun recordAttempt(attemptAtMillis: Long, version: String) {
        repository.recordUsageAnalyticsAttempt(attemptAtMillis, version)
    }
}
