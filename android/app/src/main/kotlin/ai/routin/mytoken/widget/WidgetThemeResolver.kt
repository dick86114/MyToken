package ai.routin.mytoken.widget

import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.core.ui.MyTokenThemes
import ai.routin.mytoken.core.ui.MyTokenWidgetTheme
import ai.routin.mytoken.feature.settings.AppThemeMode
import android.content.Context
import android.content.res.Configuration

/** 解析某次渲染应使用的明暗与主题 token：主题家族始终跟随应用设置。 */
object WidgetThemeResolver {
    fun isDark(
        appThemeMode: AppThemeMode,
        widgetThemeMode: WidgetThemeMode,
        systemDark: Boolean,
    ): Boolean = when (widgetThemeMode) {
        WidgetThemeMode.FollowApp -> when (appThemeMode) {
            AppThemeMode.SYSTEM -> systemDark
            AppThemeMode.LIGHT -> false
            AppThemeMode.DARK -> true
        }
        WidgetThemeMode.Light -> false
        WidgetThemeMode.Dark -> true
    }

    fun resolve(
        appThemeMode: AppThemeMode,
        widgetThemeMode: WidgetThemeMode,
        themeFamily: MyTokenThemeFamily,
        systemDark: Boolean,
    ): MyTokenWidgetTheme = MyTokenThemes.widgetTheme(
        family = themeFamily,
        darkTheme = isDark(appThemeMode, widgetThemeMode, systemDark),
    )

    fun isSystemDark(context: Context): Boolean {
        val nightMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMode == Configuration.UI_MODE_NIGHT_YES
    }
}
