package ai.routin.mytoken.widget

import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.core.ui.MyTokenThemes
import ai.routin.mytoken.feature.settings.AppThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 组件明暗解析（跟随应用 / 浅色 / 深色）与主题语义色映射。 */
class WidgetThemeResolverTest {

    @Test
    fun `follow app delegates to app theme mode and system night flag`() {
        assertFalse(
            WidgetThemeResolver.isDark(AppThemeMode.SYSTEM, WidgetThemeMode.FollowApp, systemDark = false)
        )
        assertTrue(
            WidgetThemeResolver.isDark(AppThemeMode.SYSTEM, WidgetThemeMode.FollowApp, systemDark = true)
        )
        assertFalse(
            WidgetThemeResolver.isDark(AppThemeMode.LIGHT, WidgetThemeMode.FollowApp, systemDark = true)
        )
        assertTrue(
            WidgetThemeResolver.isDark(AppThemeMode.DARK, WidgetThemeMode.FollowApp, systemDark = false)
        )
    }

    @Test
    fun `explicit widget appearance overrides app and system`() {
        assertTrue(WidgetThemeResolver.isDark(AppThemeMode.LIGHT, WidgetThemeMode.Dark, systemDark = false))
        assertFalse(WidgetThemeResolver.isDark(AppThemeMode.DARK, WidgetThemeMode.Light, systemDark = true))
        assertTrue(WidgetThemeResolver.isDark(AppThemeMode.SYSTEM, WidgetThemeMode.Dark, systemDark = false))
        assertFalse(WidgetThemeResolver.isDark(AppThemeMode.SYSTEM, WidgetThemeMode.Light, systemDark = true))
    }

    @Test
    fun `resolved widget theme always uses the app theme family`() {
        MyTokenThemeFamily.entries.forEach { family ->
            val light = WidgetThemeResolver.resolve(
                appThemeMode = AppThemeMode.SYSTEM,
                widgetThemeMode = WidgetThemeMode.Light,
                themeFamily = family,
                systemDark = true,
            )
            val dark = WidgetThemeResolver.resolve(
                appThemeMode = AppThemeMode.SYSTEM,
                widgetThemeMode = WidgetThemeMode.Dark,
                themeFamily = family,
                systemDark = false,
            )
            assertEquals(family, light.family)
            assertFalse(light.dark)
            assertEquals(family, dark.family)
            assertTrue(dark.dark)
            assertEquals(MyTokenThemes.widgetTheme(family, darkTheme = false), light)
            assertEquals(MyTokenThemes.widgetTheme(family, darkTheme = true), dark)
        }
    }

    @Test
    fun `progress colors use theme accent for normal and neutral semantics for alerts`() {
        val amber = MyTokenThemes.widgetTheme(MyTokenThemeFamily.AMBER, darkTheme = false)
        val fjord = MyTokenThemes.widgetTheme(MyTokenThemeFamily.FJORD, darkTheme = false)
        val amberColors = WidgetProgressColors(amber)
        val fjordColors = WidgetProgressColors(fjord)

        assertEquals(amber.accent, amberColors.composeColor(WidgetMetricSeverity.Normal))
        assertEquals(amber.accent, amberColors.composeColor(null))
        assertEquals(amber.warningFill, amberColors.composeColor(WidgetMetricSeverity.Warning))
        assertEquals(amber.criticalFill, amberColors.composeColor(WidgetMetricSeverity.Critical))
        assertEquals(amber.unavailable, amberColors.composeColor(WidgetMetricSeverity.Unavailable))
        assertEquals(amber.track, amberColors.trackComposeColor)

        // 强调色随主题变化，告警语义色保持中性一致。
        assertNotEquals(
            amberColors.composeColor(WidgetMetricSeverity.Normal),
            fjordColors.composeColor(WidgetMetricSeverity.Normal),
        )
        assertEquals(amber.warningFill, fjordColors.composeColor(WidgetMetricSeverity.Warning))
        assertEquals(amber.criticalFill, fjordColors.composeColor(WidgetMetricSeverity.Critical))
        assertEquals(amber.unavailable, fjordColors.composeColor(WidgetMetricSeverity.Unavailable))
    }
}
