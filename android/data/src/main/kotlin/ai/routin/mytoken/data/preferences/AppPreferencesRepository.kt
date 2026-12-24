package ai.routin.mytoken.data.preferences

import ai.routin.mytoken.domain.model.UsageHealthThresholds
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/** App settings, mirroring the preferences block of transfer-schema-v1.json (subset). */
data class AppPreferences(
    val autoRefreshEnabled: Boolean = true,
    val refreshIntervalMinutes: Int = DEFAULT_REFRESH_INTERVAL_MINUTES,
    val wifiOnly: Boolean = false,
    val openAppRefresh: Boolean = true,
    val retryOnFailure: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val alertLowThresholdPercent: Int = DEFAULT_ALERT_LOW_THRESHOLD_PERCENT,
    val alertHighThresholdPercent: Int = DEFAULT_ALERT_HIGH_THRESHOLD_PERCENT,
    val credentialFailureAlertsEnabled: Boolean = true,
    /** 匿名使用统计默认关闭；只有用户主动开启后才上报。 */
    val usageAnalyticsEnabled: Boolean = false,
) {
    companion object {
        const val DEFAULT_REFRESH_INTERVAL_MINUTES = 15
        val ALLOWED_REFRESH_INTERVAL_MINUTES = setOf(1, 5, 15, 30)
        val DEFAULT_ALERT_LOW_THRESHOLD_PERCENT = UsageHealthThresholds.WARNING_USED_PERCENT
        val DEFAULT_ALERT_HIGH_THRESHOLD_PERCENT = UsageHealthThresholds.CRITICAL_USED_PERCENT
    }
}

private val Context.preferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mytoken_settings"
)

class AppPreferencesRepository(
    context: Context,
    private val dataStore: DataStore<Preferences> = context.preferencesDataStore,
) {

    /**
     * 旧版本曾持久化的 CDN 镜像前缀（`updateMirrorBase`）已废弃：更新回退只走 GitHub
     * 官方直连。首次读取或收集偏好时移除该历史键，避免升级后仍残留或被误用。
     * 旧版 `releaseNotesCache`（v1）同理清理，确保升级后不会复用旧 GitHub 历史缓存。
     */
    val preferences: Flow<AppPreferences> = dataStore.data
        .onEach { prefs ->
            val legacyKeys = listOf(LEGACY_UPDATE_MIRROR_BASE, LEGACY_RELEASE_NOTES_CACHE)
            if (legacyKeys.any { prefs.contains(it) }) {
                dataStore.edit { prefsToClean ->
                    legacyKeys.forEach { prefsToClean.remove(it) }
                }
            }
        }
        .map { prefs ->
            AppPreferences(
                autoRefreshEnabled = prefs[AUTO_REFRESH_ENABLED] ?: true,
                refreshIntervalMinutes = prefs[REFRESH_INTERVAL_MINUTES]
                    ?: AppPreferences.DEFAULT_REFRESH_INTERVAL_MINUTES,
                wifiOnly = prefs[WIFI_ONLY] ?: false,
                openAppRefresh = prefs[OPEN_APP_REFRESH] ?: true,
                retryOnFailure = prefs[RETRY_ON_FAILURE] ?: true,
                notificationsEnabled = prefs[NOTIFICATIONS_ENABLED] ?: true,
                alertLowThresholdPercent = prefs[ALERT_LOW_THRESHOLD_PERCENT]
                    ?: AppPreferences.DEFAULT_ALERT_LOW_THRESHOLD_PERCENT,
                alertHighThresholdPercent = prefs[ALERT_HIGH_THRESHOLD_PERCENT]
                    ?: AppPreferences.DEFAULT_ALERT_HIGH_THRESHOLD_PERCENT,
                credentialFailureAlertsEnabled = prefs[CREDENTIAL_FAILURE_ALERTS_ENABLED] ?: true,
                usageAnalyticsEnabled = prefs[USAGE_ANALYTICS_ENABLED] ?: false,
            )
        }

    suspend fun setAutoRefreshEnabled(enabled: Boolean) {
        dataStore.edit { it[AUTO_REFRESH_ENABLED] = enabled }
    }

    suspend fun setRefreshIntervalMinutes(minutes: Int) {
        require(minutes in AppPreferences.ALLOWED_REFRESH_INTERVAL_MINUTES) {
            "refreshIntervalMinutes must be one of ${AppPreferences.ALLOWED_REFRESH_INTERVAL_MINUTES}"
        }
        dataStore.edit { it[REFRESH_INTERVAL_MINUTES] = minutes }
    }

    suspend fun setWifiOnly(enabled: Boolean) {
        dataStore.edit { it[WIFI_ONLY] = enabled }
    }

    suspend fun setOpenAppRefresh(enabled: Boolean) {
        dataStore.edit { it[OPEN_APP_REFRESH] = enabled }
    }

    suspend fun setRetryOnFailure(enabled: Boolean) {
        dataStore.edit { it[RETRY_ON_FAILURE] = enabled }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { it[NOTIFICATIONS_ENABLED] = enabled }
    }

    /** Usage alert thresholds; low must be lower than high (macOS parity). */
    suspend fun setAlertThresholds(lowPercent: Int, highPercent: Int) {
        require(lowPercent in 1..99 && highPercent in 1..99 && lowPercent < highPercent) {
            "alert thresholds must satisfy 0 < low < high <= 99"
        }
        dataStore.edit {
            it[ALERT_LOW_THRESHOLD_PERCENT] = lowPercent
            it[ALERT_HIGH_THRESHOLD_PERCENT] = highPercent
        }
    }

    suspend fun setCredentialFailureAlertsEnabled(enabled: Boolean) {
        dataStore.edit { it[CREDENTIAL_FAILURE_ALERTS_ENABLED] = enabled }
    }

    /** 匿名使用统计开关；关闭时只停发请求，不清除已生成的 installId 与节流记录。 */
    suspend fun setUsageAnalyticsEnabled(enabled: Boolean) {
        dataStore.edit { it[USAGE_ANALYTICS_ENABLED] = enabled }
    }

    /** 匿名使用统计的本地状态，供上报器读取。 */
    val usageAnalyticsState: Flow<UsageAnalyticsStoredState> = dataStore.data.map { prefs ->
        UsageAnalyticsStoredState(
            enabled = prefs[USAGE_ANALYTICS_ENABLED] ?: false,
            installId = prefs[USAGE_ANALYTICS_INSTALL_ID]?.takeIf(String::isNotBlank),
            lastAttemptAtMillis = prefs[USAGE_ANALYTICS_LAST_ATTEMPT_AT],
            lastReportedVersion = prefs[USAGE_ANALYTICS_LAST_REPORTED_VERSION]
                ?.takeIf(String::isNotBlank),
        )
    }

    /**
     * 首次请求时生成并持久化匿名 installId；已有值时保持不变。
     * 读写放在同一次 edit 里，避免并发调用产生两个不同的 ID。
     */
    suspend fun getOrCreateUsageAnalyticsInstallId(
        generator: () -> String = { UUID.randomUUID().toString() },
    ): String {
        dataStore.data.first()[USAGE_ANALYTICS_INSTALL_ID]
            ?.takeIf(String::isNotBlank)
            ?.let { return it }
        var resolved: String? = null
        dataStore.edit { prefs ->
            val existing = prefs[USAGE_ANALYTICS_INSTALL_ID]?.takeIf(String::isNotBlank)
            if (existing != null) {
                resolved = existing
            } else {
                val created = generator()
                prefs[USAGE_ANALYTICS_INSTALL_ID] = created
                resolved = created
            }
        }
        return requireNotNull(resolved)
    }

    /** 成功或失败都记录本次尝试，避免失败后在同一版本上反复重试。 */
    suspend fun recordUsageAnalyticsAttempt(attemptAtMillis: Long, version: String) {
        dataStore.edit {
            it[USAGE_ANALYTICS_LAST_ATTEMPT_AT] = attemptAtMillis
            it[USAGE_ANALYTICS_LAST_REPORTED_VERSION] = version
        }
    }

    /** 更新日志缓存（v2）：与旧 GitHub 历史缓存隔离，首次读取不继承旧值。 */
    val releaseNotesCacheV2: Flow<String> = dataStore.data.map { prefs ->
        prefs[RELEASE_NOTES_CACHE_V2].orEmpty()
    }

    suspend fun setReleaseNotesCacheV2(json: String) {
        dataStore.edit {
            it[RELEASE_NOTES_CACHE_V2] = json
            it.remove(LEGACY_RELEASE_NOTES_CACHE)
        }
    }

    private companion object {
        val AUTO_REFRESH_ENABLED = booleanPreferencesKey("autoRefreshEnabled")
        val REFRESH_INTERVAL_MINUTES = intPreferencesKey("refreshIntervalMinutes")
        val WIFI_ONLY = booleanPreferencesKey("wifiOnly")
        val OPEN_APP_REFRESH = booleanPreferencesKey("openAppRefresh")
        val RETRY_ON_FAILURE = booleanPreferencesKey("retryOnFailure")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notificationsEnabled")
        val ALERT_LOW_THRESHOLD_PERCENT = intPreferencesKey("alertLowThresholdPercent")
        val ALERT_HIGH_THRESHOLD_PERCENT = intPreferencesKey("alertHighThresholdPercent")
        val CREDENTIAL_FAILURE_ALERTS_ENABLED = booleanPreferencesKey("credentialFailureAlertsEnabled")
        val USAGE_ANALYTICS_ENABLED = booleanPreferencesKey("usageAnalyticsEnabled")
        val USAGE_ANALYTICS_INSTALL_ID = stringPreferencesKey("usageAnalyticsInstallId")
        val USAGE_ANALYTICS_LAST_ATTEMPT_AT = longPreferencesKey("usageAnalyticsLastAttemptAt")
        val USAGE_ANALYTICS_LAST_REPORTED_VERSION =
            stringPreferencesKey("usageAnalyticsLastReportedVersion")
        /** 旧版 CDN 镜像前缀键，仅用于一次性迁移清理。 */
        val LEGACY_UPDATE_MIRROR_BASE = stringPreferencesKey("updateMirrorBase")
        /** 旧版 GitHub 历史缓存键，升级后忽略并清理。 */
        val LEGACY_RELEASE_NOTES_CACHE = stringPreferencesKey("releaseNotesCache")
        val RELEASE_NOTES_CACHE_V2 = stringPreferencesKey("releaseNotesCacheV2")
    }
}

/** 匿名使用统计的本地状态：开关默认关闭；installId 首次上报时生成后保持稳定。 */
data class UsageAnalyticsStoredState(
    val enabled: Boolean = false,
    val installId: String? = null,
    val lastAttemptAtMillis: Long? = null,
    val lastReportedVersion: String? = null,
)
