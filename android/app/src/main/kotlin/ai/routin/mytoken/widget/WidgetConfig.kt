package ai.routin.mytoken.widget

import java.util.UUID

enum class WidgetKind {
    Credential,
    Overview,
}

enum class WidgetOverviewSource {
    AllEnabled,
    Manual;

    companion object {
        fun fromStorage(raw: String?): WidgetOverviewSource =
            entries.firstOrNull { it.name == raw } ?: AllEnabled
    }
}

/** 组件外观：默认跟随手机系统深浅模式（SYSTEM 语义）；主题家族始终跟随应用设置。 */
enum class WidgetThemeMode {
    FollowApp,
    Light,
    Dark;

    companion object {
        fun fromStorage(raw: String?): WidgetThemeMode =
            entries.firstOrNull { it.name == raw } ?: FollowApp
    }
}

/** 组件自动刷新周期；Android WorkManager 最小周期为 15 分钟。 */
enum class WidgetAutoRefreshInterval(val minutes: Long?) {
    Off(null),
    Min15(15),
    Min30(30),
    Min60(60);

    companion object {
        val default: WidgetAutoRefreshInterval = Min30

        fun fromStorage(raw: String?): WidgetAutoRefreshInterval =
            entries.firstOrNull { it.name == raw } ?: default
    }
}

/**
 * v2 组件配置。
 *
 * 旧版本持久化的 `style` / `primaryMetricId` / `sizePreference` 字段不再生效：
 * 布局由桌面实际尺寸自动决定，读取旧配置时这些字段被忽略，其余字段与旧
 * widget id 原样保留。
 */
data class WidgetConfig(
    val kind: WidgetKind = WidgetKind.Credential,
    val credentialId: UUID? = null,
    val overviewCredentialIds: List<UUID> = emptyList(),
    val overviewSource: WidgetOverviewSource = WidgetOverviewSource.AllEnabled,
    val themeMode: WidgetThemeMode = WidgetThemeMode.FollowApp,
    val autoRefreshInterval: WidgetAutoRefreshInterval = WidgetAutoRefreshInterval.default,
) {
    val limitedOverviewCredentialIds: List<UUID>
        get() = overviewCredentialIds.distinct().take(MAX_OVERVIEW_CREDENTIALS)

    companion object {
        const val MAX_OVERVIEW_CREDENTIALS = 8
    }
}
