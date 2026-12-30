package ai.routin.mytoken.widget

import ai.routin.mytoken.R
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/** 资源红线：RemoteViews 布局与 drawable 禁止 `?attr` / 主题属性（2026-09 vivo 事故）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetResourceRedlineTest {

    @Test
    fun `no layout or drawable xml references theme attributes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = File(System.getProperty("user.dir") ?: ".", "src/main/res")
        val files = listOf("layout", "drawable", "values", "values-night", "xml")
            .map { File(root, it) }
            .filter { it.exists() }
            .flatMap { it.walkTopDown().filter { f -> f.isFile && f.name.endsWith(".xml") } }

        files.forEach { file ->
            val text = file.readText()
            assertFalse("${file.path} contains ?attr", text.contains("?attr/"))
            assertFalse("${file.path} contains ?android", text.contains("?android:"))
        }
        assertTrue(files.isNotEmpty())
    }

    @Test
    fun `all widget layouts parse and only use remoteviews supported tags`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val allowedTags = setOf(
            "FrameLayout", "LinearLayout", "RelativeLayout", "TextView", "ImageView",
            "ProgressBar", "View", "Space",
        )
        val layoutDir = File(System.getProperty("user.dir") ?: ".", "src/main/res/layout")
        val layoutFiles = layoutDir.listFiles { f -> f.name.startsWith("widget_") && f.name.endsWith(".xml") }!!
        assertTrue(layoutFiles.size >= 12)
        // 资源编译后通过 R 引用逐一加载检查。
        val layoutIds = listOf(
            R.layout.widget_credential_micro,
            R.layout.widget_credential_strip,
            R.layout.widget_credential_card,
            R.layout.widget_credential_grid2,
            R.layout.widget_credential_grid4,
            R.layout.widget_overview_micro,
            R.layout.widget_overview_strip,
            R.layout.widget_overview_card,
            R.layout.widget_overview_grid2,
            R.layout.widget_overview_grid4,
            R.layout.widget_overview_item_strip,
            R.layout.widget_overview_item_card,
            R.layout.widget_overview_item_grid2,
            R.layout.widget_overview_item_grid4,
            R.layout.widget_signal_row_strip_main,
            R.layout.widget_signal_other_strip,
            R.layout.widget_signal_row_card,
            R.layout.widget_signal_secondary_grid2,
            R.layout.widget_signal_row_grid4,
            R.layout.widget_value_cell,
            R.layout.widget_value_cell_horizontal,
            R.layout.widget_fallback,
        )
        layoutIds.forEach { id ->
            val parser = context.resources.getLayout(id)
            val tags = mutableSetOf<String>()
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    tags += parser.name
                    var index = 0
                    while (index < parser.attributeCount) {
                        val name = parser.getAttributeName(index)
                        val value = parser.getAttributeValue(index)
                        assertFalse("layout $id uses attr for $name=$value", value?.contains("?attr/") == true)
                        index++
                    }
                }
                event = parser.next()
            }
            tags.forEach { tag ->
                assertTrue("unsupported RemoteViews tag $tag in layout $id", tag in allowedTags || tag == "requestFocus")
            }
        }
    }

    @Test
    fun `remoteviews compatible drawables exist for cards icons and themes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val drawables = listOf(
            R.drawable.widget_card_light_r22,
            R.drawable.widget_card_dark_r22,
            R.drawable.widget_card_light_r18,
            R.drawable.widget_card_dark_r18,
            R.drawable.ic_widget_clock,
            R.drawable.ic_widget_week,
            R.drawable.ic_widget_cal,
            R.drawable.ic_widget_flame,
            R.drawable.ic_widget_refresh,
            R.drawable.ic_widget_key,
            R.drawable.ic_widget_stop,
            R.drawable.ic_widget_plus,
            R.drawable.ic_widget_alert,
        )
        drawables.forEach { id ->
            assertTrue(context.getDrawable(id) != null)
        }
        // DayNight 配置页主题在 values / values-night 都有定义。
        val attr = android.R.attr.windowBackground
        assertTrue(context.obtainStyledAttributes(R.style.WidgetConfigTheme, intArrayOf(attr)).hasValue(0))
    }
}
