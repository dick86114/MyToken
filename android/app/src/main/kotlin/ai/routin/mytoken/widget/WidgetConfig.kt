package ai.routin.mytoken.widget

import java.util.UUID

enum class WidgetKind {
    Credential,
    Overview,
}

/** 旧配置仍会持久化 style / primaryMetricId / overviewSource；布局由尺寸决定，保留字段仅为兼容。 */
enum class WidgetDisplayStyle {
    Auto,
    FocusRing,
    ScanBand,
    SignalTiles;

    companion object {
        fun fromStorage(raw: String?): WidgetDisplayStyle =
            entries.firstOrNull { it.name == raw } ?: Auto
    }
}

enum class WidgetOverviewSource {
    AllEnabled,
    Manual;

    companion object {
        fun fromStorage(raw: String?): WidgetOverviewSource =
            entries.firstOrNull { it.name == raw } ?: AllEnabled
    }
}

enum class WidgetSizeKind {
    Compact,
    Wide,
    Standard,
    Expanded,
}

/** 配置页选择的组件尺寸偏好；Auto 跟随启动器实际尺寸，显式档位固定按该档排版。 */
enum class WidgetSizePreference {
    Auto,
    Compact,
    Wide,
    Standard,
    Expanded;

    fun toSizeKind(): WidgetSizeKind? = when (this) {
        Auto -> null
        Compact -> WidgetSizeKind.Compact
        Wide -> WidgetSizeKind.Wide
        Standard -> WidgetSizeKind.Standard
        Expanded -> WidgetSizeKind.Expanded
    }

    companion object {
        fun fromStorage(raw: String?): WidgetSizePreference =
            entries.firstOrNull { it.name == raw } ?: Auto
    }
}

/** 组件外观：默认跟随应用外观；主题家族始终跟随应用设置。 */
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

data class WidgetConfig(
    val kind: WidgetKind = WidgetKind.Credential,
    val credentialId: UUID? = null,
    val overviewCredentialIds: List<UUID> = emptyList(),
    val style: WidgetDisplayStyle = WidgetDisplayStyle.Auto,
    val primaryMetricId: String? = null,
    val overviewSource: WidgetOverviewSource = WidgetOverviewSource.AllEnabled,
    val themeMode: WidgetThemeMode = WidgetThemeMode.FollowApp,
    val autoRefreshInterval: WidgetAutoRefreshInterval = WidgetAutoRefreshInterval.default,
    val sizePreference: WidgetSizePreference = WidgetSizePreference.Auto,
) {
    val limitedOverviewCredentialIds: List<UUID>
        get() = overviewCredentialIds.distinct().take(MAX_OVERVIEW_CREDENTIALS)

    companion object {
        const val MAX_OVERVIEW_CREDENTIALS = 8
    }
}
