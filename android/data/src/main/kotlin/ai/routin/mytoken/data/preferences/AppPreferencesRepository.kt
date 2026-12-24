package ai.routin.mytoken.data.preferences

import ai.routin.mytoken.domain.model.UsageHealthThresholds
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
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
    val credentialFailureAlertsEnabled: Boolean = true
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
                credentialFailureAlertsEnabled = prefs[CREDENTIAL_FAILURE_ALERTS_ENABLED] ?: true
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
        /** 旧版 CDN 镜像前缀键，仅用于一次性迁移清理。 */
        val LEGACY_UPDATE_MIRROR_BASE = stringPreferencesKey("updateMirrorBase")
        /** 旧版 GitHub 历史缓存键，升级后忽略并清理。 */
        val LEGACY_RELEASE_NOTES_CACHE = stringPreferencesKey("releaseNotesCache")
        val RELEASE_NOTES_CACHE_V2 = stringPreferencesKey("releaseNotesCacheV2")
    }
}
