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
    val openAppRefresh: Boolean = true,
    val retryOnFailure: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val alertLowThresholdPercent: Int = DEFAULT_ALERT_LOW_THRESHOLD_PERCENT,
    val alertHighThresholdPercent: Int = DEFAULT_ALERT_HIGH_THRESHOLD_PERCENT,
    val credentialFailureAlertsEnabled: Boolean = true,
    /** 匿名使用统计默认关闭；只有用户主动开启后才上报。 */
    val usageAnalyticsEnabled: Boolean = false,
    /** 匿名使用统计引导弹窗是否已弹出/已处理；写入后不再弹。 */
    val usageAnalyticsPromptShown: Boolean = false,
    /** 用户在引导弹窗选择了「暂不开启」或关闭了弹窗。 */
    val usageAnalyticsPromptDeclined: Boolean = false,
    /** 上次启动/处理的版本号与版本名：用于判断是否升级后首次启动并展示更新日志。 */
    val lastLaunchedVersionCode: Long? = null,
    val lastLaunchedVersionName: String? = null,
) {
    companion object {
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
     * 已移除的后台周期刷新偏好（`autoRefreshEnabled`/`refreshIntervalMinutes`/`wifiOnly`）
     * 也在这条升级清理路径中移除，避免升级后残留。
     */
    val preferences: Flow<AppPreferences> = dataStore.data
        .onEach { prefs ->
            val legacyKeys = listOf(
                LEGACY_UPDATE_MIRROR_BASE,
                LEGACY_RELEASE_NOTES_CACHE,
                LEGACY_AUTO_REFRESH_ENABLED,
                LEGACY_REFRESH_INTERVAL_MINUTES,
                LEGACY_WIFI_ONLY,
            )
            if (legacyKeys.any { prefs.contains(it) }) {
                dataStore.edit { prefsToClean ->
                    legacyKeys.forEach { prefsToClean.remove(it) }
                }
            }
        }
        .map { prefs ->
            AppPreferences(
                openAppRefresh = prefs[OPEN_APP_REFRESH] ?: true,
                retryOnFailure = prefs[RETRY_ON_FAILURE] ?: true,
                notificationsEnabled = prefs[NOTIFICATIONS_ENABLED] ?: true,
                alertLowThresholdPercent = prefs[ALERT_LOW_THRESHOLD_PERCENT]
                    ?: AppPreferences.DEFAULT_ALERT_LOW_THRESHOLD_PERCENT,
                alertHighThresholdPercent = prefs[ALERT_HIGH_THRESHOLD_PERCENT]
                    ?: AppPreferences.DEFAULT_ALERT_HIGH_THRESHOLD_PERCENT,
                credentialFailureAlertsEnabled = prefs[CREDENTIAL_FAILURE_ALERTS_ENABLED] ?: true,
                usageAnalyticsEnabled = prefs[USAGE_ANALYTICS_ENABLED] ?: false,
                usageAnalyticsPromptShown = prefs[USAGE_ANALYTICS_PROMPT_SHOWN] ?: false,
                usageAnalyticsPromptDeclined = prefs[USAGE_ANALYTICS_PROMPT_DECLINED] ?: false,
                lastLaunchedVersionCode = prefs[LAST_LAUNCHED_VERSION_CODE],
                lastLaunchedVersionName = prefs[LAST_LAUNCHED_VERSION_NAME],
            )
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
     * 原子领取匿名使用统计引导弹窗的展示资格：仅当开关未开启且从未处理过时返回 true，
     * 并在同一次 edit 中先写入 `usageAnalyticsPromptShown=true`，保证旋转/重建/进程重启
     * 都不会重复弹窗。已开启统计的旧安装直接记为已处理（永不打扰），不改变开关状态。
     */
    suspend fun claimUsageAnalyticsPrompt(): Boolean {
        var shouldShow = false
        dataStore.edit { prefs ->
            val enabled = prefs[USAGE_ANALYTICS_ENABLED] ?: false
            val shown = prefs[USAGE_ANALYTICS_PROMPT_SHOWN] ?: false
            val declined = prefs[USAGE_ANALYTICS_PROMPT_DECLINED] ?: false
            if (shown) return@edit
            shouldShow = UsageAnalyticsPromptPolicy.shouldShow(enabled, shown, declined)
            // 未开启展示，或已开启/已拒绝直接视为无需引导；两种情况都落盘为已处理。
            prefs[USAGE_ANALYTICS_PROMPT_SHOWN] = true
        }
        return shouldShow
    }

    /** 用户选择「愿意，去开启」：仅记录决定，不自动开启统计开关。 */
    suspend fun markUsageAnalyticsPromptAccepted() {
        dataStore.edit {
            it[USAGE_ANALYTICS_PROMPT_SHOWN] = true
            it[USAGE_ANALYTICS_PROMPT_DECLINED] = false
        }
    }

    /** 用户选择「暂不开启」或关闭弹窗：记录已弹且拒绝，不改变统计开关。 */
    suspend fun markUsageAnalyticsPromptDeclined() {
        dataStore.edit {
            it[USAGE_ANALYTICS_PROMPT_SHOWN] = true
            it[USAGE_ANALYTICS_PROMPT_DECLINED] = true
        }
    }

    /**
     * 原子领取更新后更新日志弹窗的展示资格：在同一次 DataStore edit 中读取上次启动版本、
     * 判定是否展示（[UpdateChangelogPromptPolicy]）并写入当前版本基线，保证旋转/重建/进程重启
     * 不会重复弹窗；展示前已完成落盘（宁可极端情况下少弹一次，不重复打扰）。
     * `currentVersionCode <= 0`（读取失败）直接跳过且不写入任何基线。
     */
    suspend fun claimUpdateChangelog(
        currentVersionCode: Long,
        currentVersionName: String,
        isFreshInstall: Boolean,
    ): UpdateChangelogClaimResult {
        if (!UpdateChangelogPromptPolicy.shouldWriteBaseline(currentVersionCode)) {
            return UpdateChangelogClaimResult.Skip
        }
        var result: UpdateChangelogClaimResult = UpdateChangelogClaimResult.Skip
        dataStore.edit { prefs ->
            val storedCode = prefs[LAST_LAUNCHED_VERSION_CODE]
            val storedName = prefs[LAST_LAUNCHED_VERSION_NAME]
            result = UpdateChangelogPromptPolicy.decide(
                storedVersionCode = storedCode,
                storedVersionName = storedName,
                currentVersionCode = currentVersionCode,
                isFreshInstall = isFreshInstall,
            )
            prefs[LAST_LAUNCHED_VERSION_CODE] = currentVersionCode
            val trimmedName = currentVersionName.trim()
            if (trimmedName.isNotEmpty()) {
                prefs[LAST_LAUNCHED_VERSION_NAME] = trimmedName
            } else {
                prefs.remove(LAST_LAUNCHED_VERSION_NAME)
            }
        }
        return result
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
        val OPEN_APP_REFRESH = booleanPreferencesKey("openAppRefresh")
        val RETRY_ON_FAILURE = booleanPreferencesKey("retryOnFailure")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notificationsEnabled")
        val ALERT_LOW_THRESHOLD_PERCENT = intPreferencesKey("alertLowThresholdPercent")
        val ALERT_HIGH_THRESHOLD_PERCENT = intPreferencesKey("alertHighThresholdPercent")
        val CREDENTIAL_FAILURE_ALERTS_ENABLED = booleanPreferencesKey("credentialFailureAlertsEnabled")
        val USAGE_ANALYTICS_ENABLED = booleanPreferencesKey("usageAnalyticsEnabled")
        val USAGE_ANALYTICS_PROMPT_SHOWN = booleanPreferencesKey("usageAnalyticsPromptShown")
        val USAGE_ANALYTICS_PROMPT_DECLINED = booleanPreferencesKey("usageAnalyticsPromptDeclined")
        val USAGE_ANALYTICS_INSTALL_ID = stringPreferencesKey("usageAnalyticsInstallId")
        val USAGE_ANALYTICS_LAST_ATTEMPT_AT = longPreferencesKey("usageAnalyticsLastAttemptAt")
        val USAGE_ANALYTICS_LAST_REPORTED_VERSION =
            stringPreferencesKey("usageAnalyticsLastReportedVersion")
        /** 旧版 CDN 镜像前缀键，仅用于一次性迁移清理。 */
        val LEGACY_UPDATE_MIRROR_BASE = stringPreferencesKey("updateMirrorBase")
        /** 旧版 GitHub 历史缓存键，升级后忽略并清理。 */
        val LEGACY_RELEASE_NOTES_CACHE = stringPreferencesKey("releaseNotesCache")
        /** 已移除的后台周期刷新偏好键，仅用于升级清理。 */
        val LEGACY_AUTO_REFRESH_ENABLED = booleanPreferencesKey("autoRefreshEnabled")
        val LEGACY_REFRESH_INTERVAL_MINUTES = intPreferencesKey("refreshIntervalMinutes")
        val LEGACY_WIFI_ONLY = booleanPreferencesKey("wifiOnly")
        val RELEASE_NOTES_CACHE_V2 = stringPreferencesKey("releaseNotesCacheV2")
        val LAST_LAUNCHED_VERSION_CODE = longPreferencesKey("lastLaunchedVersionCode")
        val LAST_LAUNCHED_VERSION_NAME = stringPreferencesKey("lastLaunchedVersionName")
    }
}

/** 匿名使用统计的本地状态：开关默认关闭；installId 首次上报时生成后保持稳定。 */
data class UsageAnalyticsStoredState(
    val enabled: Boolean = false,
    val installId: String? = null,
    val lastAttemptAtMillis: Long? = null,
    val lastReportedVersion: String? = null,
)
