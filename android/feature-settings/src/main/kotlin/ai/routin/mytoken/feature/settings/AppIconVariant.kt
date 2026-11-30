package ai.routin.mytoken.feature.settings

import android.content.ComponentName

/**
 * 桌面启动图标的可选变体。每个变体对应 AndroidManifest 里的一个
 * activity-alias，切换时只启用选中 alias、禁用其它 alias。
 *
 * [aliasSimpleName] 必须与 manifest 中 `android:name=".LauncherXxx"` 的后缀
 * 一致。注意 ComponentName 的两部分来源不同：
 * - package 是运行时 applicationId（debug 为 `ai.routin.mytoken.debug`）；
 * - className 是 manifest 相对名按 namespace 展开后的
 *   `ai.routin.mytoken.LauncherXxx`，不带 `.debug` 后缀。
 */
enum class AppIconVariant(
    val storageValue: String,
    val displayName: String,
    val aliasSimpleName: String,
) {
    ORIGINAL("original", "原版", "LauncherOriginal"),
    YELLOW("yellow", "黄黑", "LauncherYellow"),
    WHITE("white", "白底黄黑", "LauncherWhite"),
    ;

    fun componentName(
        applicationPackage: String,
        componentNamespace: String,
    ): ComponentName = ComponentName(
        applicationPackage,
        "$componentNamespace.$aliasSimpleName",
    )

    companion object {
        val default: AppIconVariant = ORIGINAL

        fun fromStorage(raw: String?): AppIconVariant =
            entries.firstOrNull { it.storageValue == raw } ?: default

        /** 恰好一个 alias 启用：选中的为 true，其余为 false。 */
        fun enabledAliases(selected: AppIconVariant): Map<AppIconVariant, Boolean> =
            entries.associateWith { it == selected }
    }
}

/**
 * 由 app 模块实现：把选中的图标变体同步到 PackageManager。
 * feature-settings 只负责设置项与持久化，不直接持有 ComponentName 细节。
 */
fun interface AppIconChanger {
    fun apply(variant: AppIconVariant)
}
