package ai.routin.mytoken.widget

import android.appwidget.AppWidgetManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetOptionsPolicyTest {

    @Test
    fun `api 31 plus reads OPTION_APPWIDGET_SIZES list`() {
        val options = Bundle().apply {
            putParcelableArrayList(
                AppWidgetManager.OPTION_APPWIDGET_SIZES,
                arrayListOf(SizeF(148f, 148f), SizeF(300f, 148f), SizeF(300f, 300f)),
            )
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 99)
        }

        val sizes = WidgetOptionsPolicy.sizesFor(options, Build.VERSION_CODES.S, Configuration.ORIENTATION_PORTRAIT)

        assertEquals(listOf(148f to 148f, 300f to 148f, 300f to 300f), sizes)
    }

    @Test
    fun `pre api 31 uses orientation-aware min max fallback`() {
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 300)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 420)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 80)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 140)
        }

        val portrait = WidgetOptionsPolicy.sizesFor(options, Build.VERSION_CODES.Q, Configuration.ORIENTATION_PORTRAIT)
        val landscape = WidgetOptionsPolicy.sizesFor(options, Build.VERSION_CODES.Q, Configuration.ORIENTATION_LANDSCAPE)

        assertEquals(listOf(300f to 140f), portrait)
        assertEquals(listOf(420f to 80f), landscape)
    }

    @Test
    fun `empty options yields empty sizes and defaults are applied upstream`() {
        val sizes = WidgetOptionsPolicy.sizesFor(Bundle.EMPTY, 29, Configuration.ORIENTATION_PORTRAIT)
        assertTrue(sizes.isEmpty())
        assertEquals(null, WidgetOptionsPolicy.fallbackDimensions(Bundle.EMPTY, Configuration.ORIENTATION_PORTRAIT))
        assertEquals(
            WidgetTier.Card,
            WidgetSizePolicy.tierFor(0, 0, WidgetKind.Credential),
        )
        assertEquals(
            WidgetTier.Grid2,
            WidgetSizePolicy.tierFor(0, 0, WidgetKind.Overview),
        )
    }

    @Test
    fun `api 31 fallback to min max when sizes key missing`() {
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 300)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 80)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 300)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 80)
        }
        val sizes = WidgetOptionsPolicy.sizesFor(options, Build.VERSION_CODES.S, Configuration.ORIENTATION_PORTRAIT)
        assertEquals(listOf(300f to 80f), sizes)
    }
}
