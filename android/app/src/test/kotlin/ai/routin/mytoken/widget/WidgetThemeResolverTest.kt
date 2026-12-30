package ai.routin.mytoken.widget

import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetThemeResolverTest {

    @Test
    fun `follow app maps to system dark mode`() {
        assertEquals(false, WidgetThemeResolver.isDark(WidgetThemeMode.FollowApp, systemDark = false))
        assertEquals(true, WidgetThemeResolver.isDark(WidgetThemeMode.FollowApp, systemDark = true))
    }

    @Test
    fun `explicit widget appearance overrides system`() {
        assertEquals(true, WidgetThemeResolver.isDark(WidgetThemeMode.Dark, systemDark = false))
        assertEquals(false, WidgetThemeResolver.isDark(WidgetThemeMode.Light, systemDark = true))
    }

    @Test
    fun `six families resolve distinct fills and comply with design stroke rule`() {
        val lightFills = mutableSetOf<Int>()
        MyTokenThemeFamily.entries.forEach { family ->
            for (dark in listOf(false, true)) {
                val theme = WidgetThemeResolver.resolve(family, dark)
                assertEquals(family, theme.family)
                assertEquals(dark, theme.dark)
                assertTrue(
                    "$family dark=$dark fill/theme track contrast too low",
                    WidgetThemeResolver.contrast(theme.fill, theme.fillTrack) >= 2.5,
                )
                if (!dark) lightFills += theme.fill
                if (family == MyTokenThemeFamily.AMBER && !dark) {
                    assertEquals(0xFF9A5B00.toInt(), theme.fill)
                    assertEquals(0xFF9A5B00.toInt(), theme.warning)
                    assertEquals(0xFFC0272D.toInt(), theme.critical)
                }
                if (family == MyTokenThemeFamily.AMBER && dark) {
                    assertEquals(0xFFFFB340.toInt(), theme.warning)
                    assertEquals(0xFFFF6369.toInt(), theme.critical)
                }
            }
        }
        assertTrue(lightFills.size >= 5)
    }

    @Test
    fun `light warning and critical use deep tokens while dark use fill tokens`() {
        val light = WidgetThemeResolver.resolve(MyTokenThemeFamily.FJORD, dark = false)
        val dark = WidgetThemeResolver.resolve(MyTokenThemeFamily.FJORD, dark = true)
        assertEquals(0xFF9A5B00.toInt(), light.warning)
        assertEquals(0xFFC0272D.toInt(), light.critical)
        assertEquals(0xFFFFB340.toInt(), dark.warning)
        assertEquals(0xFFFF6369.toInt(), dark.critical)
        assertNotEquals(light.surface, dark.surface)
        assertEquals(0xFF17181A.toInt(), WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, false).ink)
        assertEquals(0xFFE6E8EC.toInt(), WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, true).ink)
    }

    @Test
    fun `family follows snapshot and defaults to amber`() {
        assertEquals(
            MyTokenThemeFamily.AMBER,
            WidgetThemeResolver.familyFromSnapshot(WidgetSnapshot.EMPTY),
        )
        assertEquals(
            MyTokenThemeFamily.IRIS,
            WidgetThemeResolver.familyFromSnapshot(WidgetSnapshot.EMPTY.copy(themeFamily = "IRIS")),
        )
    }

    @Test
    fun `header gradient stops come from palette`() {
        val amberLight = WidgetThemeResolver.resolve(MyTokenThemeFamily.AMBER, dark = false)
        assertEquals(0xFFF6D78F.toInt(), amberLight.headerA)
        assertEquals(0xFFECC062.toInt(), amberLight.headerB)
        val fjordDark = WidgetThemeResolver.resolve(MyTokenThemeFamily.FJORD, dark = true)
        assertEquals(0xFF233B57.toInt(), fjordDark.headerA)
        assertEquals(0xFF18293D.toInt(), fjordDark.headerB)
    }

    @Test
    fun `blend and contrast match design formula`() {
        val blended = WidgetThemeResolver.blend(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0.5f)
        assertEquals(0xFF808080.toInt(), blended)
        assertEquals(21.0, WidgetThemeResolver.contrast(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
    }
}
