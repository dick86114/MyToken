package ai.routin.mytoken.core.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 主题 token 的解析、默认值和叠加规则。 */
class MyTokenThemePaletteTest {

    @Test
    fun `parses hex and rgba colors`() {
        assertEquals(Color(0xFFF3CB73), parseThemeColor("#F3CB73"))
        assertEquals(
            Color(23 / 255f, 24 / 255f, 26 / 255f, 0.18f),
            parseThemeColor("rgba(23,24,26,0.18)"),
        )
        assertEquals(
            Color(255 / 255f, 255 / 255f, 255 / 255f, 0.52f),
            parseThemeColor("rgba(255,255,255,0.52)"),
        )
    }

    @Test
    fun `parses the design gradient into angle and stops`() {
        val header = parseThemeGradient(
            "linear-gradient(135deg, #F6D78F 0%, #ECC062 100%)",
        )
        assertEquals(135f, header.angleDegrees)
        assertEquals(2, header.stops.size)
        assertEquals(0f, header.stops[0].offset, 0.0001f)
        assertEquals(Color(0xFFF6D78F), header.stops[0].color)
        assertEquals(1f, header.stops[1].offset, 0.0001f)
        assertEquals(Color(0xFFECC062), header.stops[1].color)

        val wash = parseThemeGradient(
            "linear-gradient(180deg, #F3CB73 0%, #F3CB73 12%, #F4F5F8 100%)",
        )
        assertEquals(180f, wash.angleDegrees)
        assertEquals(3, wash.stops.size)
        assertEquals(Color(0xFFF3CB73), wash.stops[1].color)
        assertEquals(Color(0xFFF4F5F8), wash.colorAt(1f))
    }

    @Test
    fun `unknown gradient or color fails instead of rendering black`() {
        var colorFailed = false
        try {
            parseThemeColor("hsl(10, 10%, 10%)")
        } catch (_: IllegalArgumentException) {
            colorFailed = true
        } catch (_: IllegalStateException) {
            colorFailed = true
        }
        assertTrue(colorFailed)

        var gradientFailed = false
        try {
            parseThemeGradient("#FFFFFF 0%, #000000 100%")
        } catch (_: IllegalStateException) {
            gradientFailed = true
        }
        assertTrue(gradientFailed)
    }

    @Test
    fun `theme family storage defaults to amber`() {
        assertEquals(MyTokenThemeFamily.AMBER, MyTokenThemeFamily.default)
        assertEquals(MyTokenThemeFamily.AMBER, MyTokenThemeFamily.fromStorage(null))
        assertEquals(MyTokenThemeFamily.AMBER, MyTokenThemeFamily.fromStorage(""))
        assertEquals(MyTokenThemeFamily.AMBER, MyTokenThemeFamily.fromStorage("unknown"))
        assertEquals(MyTokenThemeFamily.IRIS, MyTokenThemeFamily.fromStorage("IRIS"))
    }

    @Test
    fun `all six families expose distinct light and dark palettes`() {
        assertEquals(6, MyTokenThemes.families.size)
        assertEquals(MyTokenThemeFamily.entries, MyTokenThemes.families)
        MyTokenThemes.families.forEach { family ->
            val light = MyTokenThemes.palette(family, darkTheme = false)
            val dark = MyTokenThemes.palette(family, darkTheme = true)
            assertEquals(family, light.family)
            assertEquals(family, dark.family)
            assertFalse(light.dark)
            assertTrue(dark.dark)
            assertNotEquals(light.solid, dark.solid)
            assertNotEquals(light.accent, dark.accent)
        }
        // 设计稿六套 solid 互不相同，色卡才能区分。
        val solids = MyTokenThemes.families
            .map { MyTokenThemes.palette(it, darkTheme = false).solid }
            .toSet()
        assertEquals(6, solids.size)
    }

    @Test
    fun `palette values match the design tokens`() {
        val amberLight = MyTokenThemes.palette(MyTokenThemeFamily.AMBER, darkTheme = false)
        assertEquals(Color(0xFFF3CB73), amberLight.solid)
        assertEquals(Color(0xFF17181A), amberLight.ink)
        assertEquals(Color(0xFF5A4922), amberLight.sub)
        assertEquals(Color(0xFFF3CB73), amberLight.accent)
        assertEquals(Color(0xFF17181A), amberLight.accentInk)
        assertEquals(Color(0xFF5A4922), amberLight.accentText)
        assertFalse(amberLight.lightInk)
        assertEquals(5, amberLight.washGradient.stops.size)
        assertEquals(180f, amberLight.washGradient.angleDegrees)

        val amberDark = MyTokenThemes.palette(MyTokenThemeFamily.AMBER, darkTheme = true)
        assertEquals(Color(0xFFE2B960), amberDark.solid)
        assertEquals(Color(0xFFE2B960), amberDark.accent)

        val obsidianLight = MyTokenThemes.palette(MyTokenThemeFamily.OBSIDIAN, darkTheme = false)
        assertEquals(Color(0xFF1F232B), obsidianLight.solid)
        assertEquals(Color(0xFFF3F5F8), obsidianLight.ink)
        assertTrue(obsidianLight.lightInk)

        val fjordDark = MyTokenThemes.palette(MyTokenThemeFamily.FJORD, darkTheme = true)
        assertEquals(Color(0xFF1D324A), fjordDark.solid)
        assertEquals(Color(0xFF3B6FA8), fjordDark.accent)
        assertEquals(Color(0xFF8FAFD2), fjordDark.accentText)
        assertTrue(fjordDark.lightInk)

        val celadonLight = MyTokenThemes.palette(MyTokenThemeFamily.CELADON, darkTheme = false)
        assertEquals(Color(0xFF266D55), celadonLight.accent)
        assertEquals(Color(0xFF266D55), celadonLight.accentText)
        assertEquals(Color(0xFFDCEAE3), celadonLight.solid)

        val sand = MyTokenThemes.palette(MyTokenThemeFamily.SAND, darkTheme = false)
        assertEquals(Color(0xFF7C5935), sand.accent)
        assertEquals(Color(0xFF7C5935), sand.accentText)

        val iris = MyTokenThemes.palette(MyTokenThemeFamily.IRIS, darkTheme = true)
        assertEquals(Color(0xFF28253C), iris.solid)
        assertEquals(Color(0xFFA8A1CF), iris.accentText)
    }

    @Test
    fun `applying a palette replaces ticket and accent roles but keeps neutral surfaces`() {
        val palette = MyTokenThemes.palette(MyTokenThemeFamily.CELADON, darkTheme = false)
        val applied = myTokenColorsFor(MyTokenLightColors, palette)

        assertEquals(palette.accent, applied.actionFill)
        assertEquals(palette.accentText, applied.actionText)
        assertEquals(palette.solid, applied.reportTicket)
        assertEquals(palette.ink, applied.reportTicketInk)
        assertEquals(palette.sub, applied.reportTicketMuted)
        assertEquals(palette.gaugeTrack, applied.reportDialTrack)

        // 卡片底色与绿/红/琥珀语义色不随主题变化。
        assertEquals(MyTokenLightColors.surface, applied.surface)
        assertEquals(MyTokenLightColors.canvas, applied.canvas)
        assertEquals(MyTokenLightColors.positiveFill, applied.positiveFill)
        assertEquals(MyTokenLightColors.warningFill, applied.warningFill)
        assertEquals(MyTokenLightColors.criticalFill, applied.criticalFill)
    }

    @Test
    fun `wash gradient slice keeps the page colors`() {
        val palette = MyTokenThemes.palette(MyTokenThemeFamily.AMBER, darkTheme = false)
        val wash = palette.washGradient
        // 12% 前是纯 solid，之后开始过渡。
        assertEquals(palette.solid, wash.colorAt(0f))
        assertEquals(palette.solid, wash.colorAt(0.12f))
        assertEquals(palette.solid, wash.colorAt(0.01f))
        // 末段回到设计稿的画布色。
        assertEquals(Color(0xFFF4F5F8), wash.colorAt(1f))
        assertNotEquals(palette.solid, wash.colorAt(0.8f))
    }
}
