package ai.routin.mytoken.core.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 桌面小组件纯数据主题：六套家族 × 浅/深色，语义色保持中性。 */
class MyTokenWidgetThemeTest {

    @Test
    fun `widget theme mirrors palette and neutral base tokens`() {
        MyTokenThemes.families.forEach { family ->
            val light = MyTokenThemes.widgetTheme(family, darkTheme = false)
            val dark = MyTokenThemes.widgetTheme(family, darkTheme = true)
            val lightPalette = MyTokenThemes.palette(family, darkTheme = false)
            val darkPalette = MyTokenThemes.palette(family, darkTheme = true)

            assertEquals(family, light.family)
            assertFalse(light.dark)
            assertEquals(family, dark.family)
            assertTrue(dark.dark)

            assertEquals(Color(0xFFFFFFFF), light.surface)
            assertEquals(Color(0xFFF6F7F9), light.subtle)
            assertEquals(Color(0xFFE7E9EE), light.line)
            assertEquals(Color(0xFF17181A), light.ink)
            assertEquals(Color(0xFF6B7076), light.muted)
            assertEquals(Color(0xFFE9EBEE), light.track)
            assertEquals(Color(0xFFFFFFFF), light.logoPlate)

            assertEquals(Color(0xFF1B1E24), dark.surface)
            assertEquals(Color(0xFF252931), dark.subtle)
            assertEquals(Color(0xFF343A44), dark.line)
            assertEquals(Color(0xFFE6E8EC), dark.ink)
            assertEquals(Color(0xFFA7ADB7), dark.muted)
            assertEquals(Color(0xFF2A2F38), dark.track)
            assertEquals(Color(0xFFE2E5E9), dark.logoPlate)

            assertEquals(lightPalette.accent, light.accent)
            assertEquals(lightPalette.accentText, light.accentText)
            assertEquals(lightPalette.accentInk, light.onAccent)
            assertEquals(lightPalette.headerGradient.stops, light.headerGradientStops)
            assertEquals(lightPalette.headerGradient.angleDegrees, light.headerGradientAngleDegrees)
            assertEquals(lightPalette.solid, light.solid)
            assertEquals(lightPalette.rim, light.rim)
            assertEquals(lightPalette.lightInk, light.lightInk)

            assertEquals(darkPalette.accent, dark.accent)
            assertEquals(darkPalette.accentText, dark.accentText)
            assertEquals(darkPalette.accentInk, dark.onAccent)
            assertEquals(darkPalette.headerGradient.stops, dark.headerGradientStops)
            assertNotEquals(light.surface, dark.surface)
            assertNotEquals(light.accent, dark.accent)
        }
    }

    @Test
    fun `semantic alert colors stay neutral across theme families`() {
        MyTokenThemes.families.forEach { family ->
            val light = MyTokenThemes.widgetTheme(family, darkTheme = false)
            assertEquals(Color(0xFF30C48D), light.positiveFill)
            assertEquals(Color(0xFFF5A524), light.warningFill)
            assertEquals(Color(0xFFE5484D), light.criticalFill)
            assertEquals(Color(0xFF8A8F96), light.unavailable)

            val dark = MyTokenThemes.widgetTheme(family, darkTheme = true)
            assertEquals(Color(0xFF35D399), dark.positiveFill)
            assertEquals(Color(0xFFFFB340), dark.warningFill)
            assertEquals(Color(0xFFFF6369), dark.criticalFill)
            assertEquals(Color(0xFFA7ADB7), dark.unavailable)
        }
    }

    @Test
    fun `theme families keep distinct header gradient stops and accent`() {
        val headers = MyTokenThemes.families.map { family ->
            MyTokenThemes.widgetTheme(family, darkTheme = false).headerGradientStops
        }
        assertEquals(6, headers.toSet().size)
        val amber = MyTokenThemes.widgetTheme(MyTokenThemeFamily.AMBER, darkTheme = false)
        assertEquals(Color(0xFFF6D78F), amber.headerGradientStops.first().color)
        assertEquals(Color(0xFFECC062), amber.headerGradientStops.last().color)
        assertEquals(135f, amber.headerGradientAngleDegrees)
    }

    @Test
    fun `widget theme is cached per family and appearance`() {
        val first = MyTokenThemes.widgetTheme(MyTokenThemeFamily.FJORD, darkTheme = true)
        val second = MyTokenThemes.widgetTheme(MyTokenThemeFamily.FJORD, darkTheme = true)
        assertSame(first, second)
    }
}
