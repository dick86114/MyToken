package ai.routin.mytoken.feature.settings

import android.content.Context
import ai.routin.mytoken.core.ui.MyTokenDecoration
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.domain.model.UsageCardDensity
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class AppThemeMode { SYSTEM, LIGHT, DARK }

/** Android-only home display preferences; none of these sync to the Mac. */
data class DisplaySettings(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    /** 主题配色家族；默认琥珀，未设置过的旧版本保持原观感。 */
    val themeFamily: MyTokenThemeFamily = MyTokenThemeFamily.default,
    /** 凭证报告票头装饰；默认精密票券蚀刻。 */
    val decoration: MyTokenDecoration = MyTokenDecoration.default,
    /** 桌面应用图标；默认恢复到黄黑系列之前的原版图标。 */
    val appIcon: AppIconVariant = AppIconVariant.default,
    val usageCardDensity: UsageCardDensity = UsageCardDensity.COMPACT,
    val showDisabledCredentials: Boolean = true,
    val defaultExpandGroups: Boolean = true,
    val showUsageProgress: Boolean = true,
    val showBalance: Boolean = true,
    val showResetTime: Boolean = true,
)

interface DisplaySettingsStore {
    val settings: Flow<DisplaySettings>
    suspend fun setThemeMode(mode: AppThemeMode)
    suspend fun setThemeFamily(family: MyTokenThemeFamily)
    suspend fun setDecoration(decoration: MyTokenDecoration)
    suspend fun setAppIcon(variant: AppIconVariant)
    suspend fun setUsageCardDensity(density: UsageCardDensity)
    suspend fun setShowDisabledCredentials(enabled: Boolean)
    suspend fun setDefaultExpandGroups(enabled: Boolean)
    suspend fun setShowUsageProgress(enabled: Boolean)
    suspend fun setShowBalance(enabled: Boolean)
    suspend fun setShowResetTime(enabled: Boolean)
}

private val Context.displaySettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mytoken_display_settings"
)

class DataStoreDisplaySettingsStore(
    private val context: Context,
    private val dataStore: DataStore<Preferences> = context.displaySettingsDataStore,
) : DisplaySettingsStore {

    override val settings: Flow<DisplaySettings> = dataStore.data.map { prefs ->
        DisplaySettings(
            themeMode = prefs[THEME_MODE]?.let { stored ->
                AppThemeMode.entries.firstOrNull { it.name == stored }
            } ?: AppThemeMode.SYSTEM,
            themeFamily = MyTokenThemeFamily.fromStorage(prefs[THEME_FAMILY]),
            decoration = MyTokenDecoration.fromStorage(prefs[REPORT_DECORATION]),
            appIcon = AppIconVariant.fromStorage(prefs[APP_ICON]),
            usageCardDensity = prefs[USAGE_CARD_DENSITY]?.let { stored ->
                UsageCardDensity.entries.firstOrNull { it.name == stored }
            } ?: if (prefs.asMap().isEmpty()) UsageCardDensity.COMPACT else UsageCardDensity.FULL,
            showDisabledCredentials = prefs[SHOW_DISABLED] ?: true,
            defaultExpandGroups = prefs[DEFAULT_EXPAND] ?: true,
            showUsageProgress = prefs[SHOW_USAGE_PROGRESS] ?: true,
            showBalance = prefs[SHOW_BALANCE] ?: true,
            showResetTime = prefs[SHOW_RESET_TIME] ?: true,
        )
    }

    override suspend fun setThemeMode(mode: AppThemeMode) =
        edit { it[THEME_MODE] = mode.name }

    override suspend fun setThemeFamily(family: MyTokenThemeFamily) =
        edit { it[THEME_FAMILY] = family.name }

    override suspend fun setDecoration(decoration: MyTokenDecoration) =
        edit { it[REPORT_DECORATION] = decoration.storageValue }

    override suspend fun setAppIcon(variant: AppIconVariant) =
        edit { it[APP_ICON] = variant.storageValue }

    override suspend fun setUsageCardDensity(density: UsageCardDensity) =
        edit { it[USAGE_CARD_DENSITY] = density.name }

    override suspend fun setShowDisabledCredentials(enabled: Boolean) =
        edit { it[SHOW_DISABLED] = enabled }

    override suspend fun setDefaultExpandGroups(enabled: Boolean) =
        edit { it[DEFAULT_EXPAND] = enabled }

    override suspend fun setShowUsageProgress(enabled: Boolean) =
        edit { it[SHOW_USAGE_PROGRESS] = enabled }

    override suspend fun setShowBalance(enabled: Boolean) =
        edit { it[SHOW_BALANCE] = enabled }

    override suspend fun setShowResetTime(enabled: Boolean) =
        edit { it[SHOW_RESET_TIME] = enabled }

    private suspend fun edit(transform: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        dataStore.edit(transform)
    }

    private companion object {
        val THEME_MODE = stringPreferencesKey("themeMode")
        val THEME_FAMILY = stringPreferencesKey("themeFamily")
        val REPORT_DECORATION = stringPreferencesKey("reportDecoration")
        val APP_ICON = stringPreferencesKey("appIcon")
        val USAGE_CARD_DENSITY = stringPreferencesKey("usageCardDensity")
        val SHOW_DISABLED = booleanPreferencesKey("showDisabledCredentials")
        val DEFAULT_EXPAND = booleanPreferencesKey("defaultExpandGroups")
        val SHOW_USAGE_PROGRESS = booleanPreferencesKey("showUsageProgress")
        val SHOW_BALANCE = booleanPreferencesKey("showBalance")
        val SHOW_RESET_TIME = booleanPreferencesKey("showResetTime")
    }
}
