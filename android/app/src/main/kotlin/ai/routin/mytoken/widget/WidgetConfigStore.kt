package ai.routin.mytoken.widget

import android.content.Context
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Persists one v2 widget configuration per app widget id and migrates legacy selections. */
class WidgetConfigStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)

    fun load(appWidgetId: Int, kind: WidgetKind): WidgetConfig {
        preferences.getString(configKey(appWidgetId), null)?.let { raw ->
            runCatching { decode(JSONObject(raw)) }.getOrNull()?.let { return it }
        }
        return migrateLegacySelection(appWidgetId, kind)
    }

    /** 只读取配置中记录的 kind，供不知道组件类型的入口（如刷新广播）使用。 */
    fun peekKind(appWidgetId: Int): WidgetKind? {
        val raw = preferences.getString(configKey(appWidgetId), null) ?: return null
        return runCatching {
            WidgetKind.entries.firstOrNull {
                it.name == JSONObject(raw).optString("kind", WidgetKind.Credential.name)
            }
        }.getOrNull()
    }

    fun migrateLegacySelection(
        appWidgetId: Int,
        kind: WidgetKind = WidgetKind.Credential,
    ): WidgetConfig {
        val credentialId = preferences.getString(legacyKey(appWidgetId), null)
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val config = WidgetConfig(
            kind = kind,
            credentialId = credentialId,
        )
        if (credentialId != null) {
            save(appWidgetId, config)
        }
        return config
    }

    fun save(appWidgetId: Int, config: WidgetConfig) {
        val normalized = config.copy(
            overviewCredentialIds = config.limitedOverviewCredentialIds,
            overviewOrder = config.overviewOrder.distinct(),
        )
        preferences.edit()
            .putString(configKey(appWidgetId), encode(normalized).toString())
            .apply()
    }

    fun remove(appWidgetId: Int) {
        preferences.edit()
            .remove(configKey(appWidgetId))
            .remove(legacyKey(appWidgetId))
            .apply()
    }

    /**
     * 清除指向已删除凭证的组件配置：
     * - 单凭证组件把失效的 credentialId 置空（组件显示“点击选择凭证”，不残留旧数据）；
     * - 总览手动选择列表过滤掉失效 ID；
     * - 旧版 `credential_<id>` 键指向失效凭证时直接移除。
     */
    fun pruneMissingCredentials(existingIds: Set<UUID>) {
        val editor = preferences.edit()
        var changed = false
        preferences.all.keys.toList().forEach { key ->
            when {
                key.startsWith(CONFIG_PREFIX) -> {
                    val raw = preferences.getString(key, null) ?: return@forEach
                    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return@forEach
                    val config = runCatching { decode(json) }.getOrNull() ?: return@forEach
                    val pruned = pruneConfig(config, existingIds)
                    if (pruned != config) {
                        editor.putString(key, encode(pruned).toString())
                        changed = true
                    }
                }
                key.startsWith(LEGACY_PREFIX) -> {
                    val raw = preferences.getString(key, null) ?: return@forEach
                    val credentialId = runCatching { UUID.fromString(raw) }.getOrNull()
                    if (credentialId != null && credentialId !in existingIds) {
                        editor.remove(key)
                        changed = true
                    }
                }
            }
        }
        if (changed) editor.apply()
    }

    private fun pruneConfig(config: WidgetConfig, existingIds: Set<UUID>): WidgetConfig {
        val credentialId = config.credentialId?.takeIf { it in existingIds }
        val overviewIds = config.limitedOverviewCredentialIds.filter { it in existingIds }
        val overviewOrder = config.overviewOrder.filter { it in existingIds }
        if (credentialId == config.credentialId &&
            overviewIds == config.overviewCredentialIds &&
            overviewOrder == config.overviewOrder
        ) {
            return config
        }
        return config.copy(
            credentialId = credentialId,
            overviewCredentialIds = overviewIds,
            overviewOrder = overviewOrder,
        )
    }

    /** 读取全部已配置（含仅剩旧版 `credential_<id>` 键）的组件配置，供调度与刷新汇总。 */
    fun loadAll(): List<WidgetConfig> {
        val entries = preferences.all
        val result = mutableListOf<WidgetConfig>()
        entries.forEach { (key, value) ->
            if (!key.startsWith(CONFIG_PREFIX) || value !is String) return@forEach
            runCatching { decode(JSONObject(value)) }.getOrNull()?.let(result::add)
        }
        entries.forEach { (key, value) ->
            if (!key.startsWith(LEGACY_PREFIX) || value !is String) return@forEach
            val appWidgetId = key.removePrefix(LEGACY_PREFIX).toIntOrNull() ?: return@forEach
            if (preferences.contains(configKey(appWidgetId))) return@forEach
            val credentialId = runCatching { UUID.fromString(value) }.getOrNull()
            result += WidgetConfig(kind = WidgetKind.Credential, credentialId = credentialId)
        }
        return result
    }

    fun requiredCredentialIds(): Set<UUID> {
        val result = mutableSetOf<UUID>()
        loadAll().forEach { config ->
            when (config.kind) {
                WidgetKind.Credential -> config.credentialId?.let(result::add)
                WidgetKind.Overview -> result.addAll(config.limitedOverviewCredentialIds)
            }
        }
        return result
    }

    fun requiresAllEnabledCredentials(): Boolean =
        loadAll().any { config ->
            config.kind == WidgetKind.Overview && config.overviewSource == WidgetOverviewSource.AllEnabled
        }

    private fun encode(config: WidgetConfig): JSONObject = JSONObject()
        .put("kind", config.kind.name)
        .put("credentialId", config.credentialId?.toString() ?: JSONObject.NULL)
        .put(
            "overviewCredentialIds",
            JSONArray(config.limitedOverviewCredentialIds.map(UUID::toString)),
        )
        .put("overviewSource", config.overviewSource.name)
        .put("overviewSortMode", config.overviewSortMode.name)
        .put(
            "overviewOrder",
            JSONArray(config.overviewOrder.map(UUID::toString)),
        )
        .put("themeMode", config.themeMode.name)
        .put("autoRefreshInterval", config.autoRefreshInterval.name)

    private fun decode(json: JSONObject): WidgetConfig = WidgetConfig(
        kind = WidgetKind.entries.firstOrNull {
            it.name == json.optString("kind", WidgetKind.Credential.name)
        } ?: WidgetKind.Credential,
        credentialId = json.optString("credentialId")
            .takeIf { it.isNotBlank() && it != "null" }
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() },
        overviewCredentialIds = json.optJSONArray("overviewCredentialIds")
            ?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    array.optString(index)
                        .takeIf(String::isNotBlank)
                        ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                }
            }
            .orEmpty(),
        overviewSource = WidgetOverviewSource.fromStorage(
            json.optString("overviewSource", WidgetOverviewSource.AllEnabled.name)
        ),
        overviewSortMode = WidgetOverviewSortMode.fromStorage(
            json.optString("overviewSortMode").takeIf { it.isNotBlank() && it != "null" }
        ),
        overviewOrder = json.optJSONArray("overviewOrder")
            ?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    array.optString(index)
                        .takeIf(String::isNotBlank)
                        ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                }
            }
            .orEmpty(),
        themeMode = WidgetThemeMode.fromStorage(
            json.optString("themeMode").takeIf { it.isNotBlank() && it != "null" }
        ),
        autoRefreshInterval = WidgetAutoRefreshInterval.fromStorage(
            json.optString("autoRefreshInterval").takeIf { it.isNotBlank() && it != "null" }
        ),
    )

    private fun configKey(appWidgetId: Int) = "$CONFIG_PREFIX$appWidgetId"

    private fun legacyKey(appWidgetId: Int) = "$LEGACY_PREFIX$appWidgetId"

    private companion object {
        const val CONFIG_PREFIX = "config_"
        const val LEGACY_PREFIX = "credential_"
    }
}
