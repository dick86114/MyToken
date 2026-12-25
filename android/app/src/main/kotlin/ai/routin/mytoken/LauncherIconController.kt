package ai.routin.mytoken

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.feature.settings.AppIconChanger
import ai.routin.mytoken.feature.settings.AppIconVariant
import ai.routin.mytoken.feature.settings.DisplaySettings
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** 包一层 PackageManager，便于单测覆盖 alias 选择与启动自愈。 */
internal interface AliasStateEditor {
    /** 显式启用返回 true，显式禁用返回 false，未设置/默认返回 null。 */
    fun isExplicitlyEnabled(component: ComponentName): Boolean?
    fun setEnabled(component: ComponentName, enabled: Boolean)
}

internal class PackageManagerAliasStateEditor(
    private val packageManager: PackageManager,
) : AliasStateEditor {

    override fun isExplicitlyEnabled(component: ComponentName): Boolean? =
        when (packageManager.getComponentEnabledSetting(component)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
            else -> null
        }

    override fun setEnabled(component: ComponentName, enabled: Boolean) {
        packageManager.setComponentEnabledSetting(
            component,
            if (enabled) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            },
            PackageManager.DONT_KILL_APP,
        )
    }
}

/**
 * 把主题设置里的图标变体同步到 manifest 中的 activity-alias。
 *
 * ComponentName 由两部分拼成：package 用运行时 applicationId（debug 为
 * `ai.routin.mytoken.debug`），className 用 manifest 相对名按 namespace
 * 展开后的 `ai.routin.mytoken.LauncherOriginal`。两者混用会得到
 * “Unknown component”，因此分别取 [Context.getPackageName] 与
 * [MainActivity] 的包名。
 */
class LauncherIconController internal constructor(
    private val aliasStateEditor: AliasStateEditor,
    private val applicationPackage: String,
    internal val componentNamespace: String,
) : AppIconChanger {

    constructor(context: Context) : this(
        aliasStateEditor = PackageManagerAliasStateEditor(
            context.applicationContext.packageManager
        ),
        applicationPackage = context.applicationContext.packageName,
        componentNamespace = MainActivity::class.java.name.substringBeforeLast('.'),
    )

    override fun apply(variant: AppIconVariant) {
        // 先启用目标 alias，再禁用其它：避免出现没有任何桌面入口的瞬间。
        AppIconVariant.enabledAliases(variant)
            .entries
            .sortedByDescending { it.value }
            .forEach { (alias, enabled) ->
                val component = alias.componentName(applicationPackage, componentNamespace)
                try {
                    if (aliasStateEditor.isExplicitlyEnabled(component) == enabled) {
                        return@forEach
                    }
                    aliasStateEditor.setEnabled(component, enabled)
                } catch (cause: IllegalArgumentException) {
                    // manifest 未注册该 alias 时不让应用崩溃；日志留下排查线索。
                    AppLog.logThrowableAsync("launcher_alias_missing", cause)
                } catch (cause: SecurityException) {
                    AppLog.logThrowableAsync("launcher_alias_denied", cause)
                }
            }
    }

    /** 启动自愈：alias 状态与持久化设置不一致时纠正。 */
    fun sync(settings: DisplaySettings) = apply(settings.appIcon)
}
