package ai.routin.mytoken.core.ui

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MyTokenDonationTest {

    private fun contrast(fg: Color, bg: Color): Float {
        val lighter = maxOf(fg.luminance(), bg.luminance())
        val darker = minOf(fg.luminance(), bg.luminance())
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    @Test
    fun `donation icon token uses approved dark brown palette`() {
        assertEquals(Color(0xFF5D4037), MyTokenLightColors.donationIcon)
        assertEquals(Color(0xFFB08968), MyTokenDarkColors.donationIcon)
        assertEquals(Color(0xFFFFFFFF), MyTokenLightColors.donationQrCard)
        assertEquals(Color(0xFFFFFFFF), MyTokenDarkColors.donationQrCard)
        assertEquals(Color(0xFFE5E7EB), MyTokenLightColors.donationQrCardBorder)
        assertEquals(Color(0x1FFFFFFF), MyTokenDarkColors.donationQrCardBorder)
    }

    @Test
    fun `donation icon reaches three to one contrast on surfaces`() {
        listOf(
            "light canvas" to (MyTokenLightColors.donationIcon to MyTokenLightColors.canvas),
            "light overlay" to (MyTokenLightColors.donationIcon to MyTokenLightColors.overlay),
            "light subtle" to (MyTokenLightColors.donationIcon to MyTokenLightColors.subtle),
            "dark canvas" to (MyTokenDarkColors.donationIcon to MyTokenDarkColors.canvas),
            "dark overlay" to (MyTokenDarkColors.donationIcon to MyTokenDarkColors.overlay),
            "dark subtle" to (MyTokenDarkColors.donationIcon to MyTokenDarkColors.subtle),
        ).forEach { (label, colors) ->
            val ratio = contrast(colors.first, colors.second)
            assertTrue("$label contrast $ratio should be >= 3.0", ratio >= 3f)
        }
    }

    @Test
    fun `donation qr resource decodes as 813 square png`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bitmap = BitmapFactory.decodeResource(context.resources, R.drawable.donation_qr_code)
        assertTrue("donation_qr_code should decode", bitmap != null)
        requireNotNull(bitmap)
        assertEquals(813, bitmap.width)
        assertEquals(813, bitmap.height)
        // 二维码必须有大量深色模块，避免被错误压缩成空白图。
        var darkPixels = 0
        var sampled = 0
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val luminance = ((pixel shr 16 and 0xFF) + (pixel shr 8 and 0xFF) + (pixel and 0xFF)) / 3
                if (luminance < 128) darkPixels += 1
                sampled += 1
                x += 17
            }
            y += 17
        }
        assertTrue("QR bitmap should contain dark modules", sampled > 0 && darkPixels > sampled / 20)
    }
}
