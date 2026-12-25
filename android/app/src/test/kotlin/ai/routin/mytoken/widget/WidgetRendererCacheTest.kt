package ai.routin.mytoken.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetRendererCacheTest {

    @Test
    fun `ring bitmap cache is bounded and evicts least recently used entries without recycling`() {
        val capacity = WidgetRingRenderer.CACHE_CAPACITY
        assertEquals(32, capacity)

        val first = WidgetRingRenderer.bitmap(percent = 0, color = 1, trackColor = 2, sizePx = 8)
        val rest = (1 until capacity).map { percent ->
            WidgetRingRenderer.bitmap(percent = percent, color = 1, trackColor = 2, sizePx = 8)
        }
        assertEquals(capacity, WidgetRingRenderer.cachedEntryCount())
        val second = rest.first()

        // 命中最早写入的条目，使其成为最近使用；随后再插入一条应淘汰 second。
        assertSame(
            first,
            WidgetRingRenderer.bitmap(percent = 0, color = 1, trackColor = 2, sizePx = 8),
        )
        val overflow = WidgetRingRenderer.bitmap(percent = 100, color = 1, trackColor = 2, sizePx = 8)

        assertEquals(capacity, WidgetRingRenderer.cachedEntryCount())
        // 被淘汰的条目下次请求会重建新位图，但旧位图只从缓存移除、不 recycle。
        assertNotSame(
            second,
            WidgetRingRenderer.bitmap(percent = 1, color = 1, trackColor = 2, sizePx = 8),
        )
        assertSame(
            first,
            WidgetRingRenderer.bitmap(percent = 0, color = 1, trackColor = 2, sizePx = 8),
        )
        assertSame(
            overflow,
            WidgetRingRenderer.bitmap(percent = 100, color = 1, trackColor = 2, sizePx = 8),
        )
        assertFalse("淘汰的位图不能被 recycle", second.isRecycled)
        assertFalse(first.isRecycled)
        assertFalse(overflow.isRecycled)
    }

    @Test
    fun `ticket strip bitmap cache is bounded and evicts without recycling`() {
        val capacity = WidgetTicketRenderer.CACHE_CAPACITY
        assertEquals(32, capacity)

        fun color(index: Int) = 0xFF000000.toInt() or index
        val first = WidgetTicketRenderer.stripBitmap(listOf(color(0)), widthPx = 8, heightPx = 4)
        val rest = (1 until capacity).map { index ->
            WidgetTicketRenderer.stripBitmap(listOf(color(index)), widthPx = 8, heightPx = 4)
        }
        assertEquals(capacity, WidgetTicketRenderer.cachedEntryCount())
        val second = rest.first()

        assertSame(
            first,
            WidgetTicketRenderer.stripBitmap(listOf(color(0)), widthPx = 8, heightPx = 4),
        )
        val overflow = WidgetTicketRenderer.stripBitmap(listOf(color(100)), widthPx = 8, heightPx = 4)

        assertEquals(capacity, WidgetTicketRenderer.cachedEntryCount())
        assertNotSame(
            second,
            WidgetTicketRenderer.stripBitmap(listOf(color(1)), widthPx = 8, heightPx = 4),
        )
        assertSame(
            first,
            WidgetTicketRenderer.stripBitmap(listOf(color(0)), widthPx = 8, heightPx = 4),
        )
        assertSame(
            overflow,
            WidgetTicketRenderer.stripBitmap(listOf(color(100)), widthPx = 8, heightPx = 4),
        )
        assertFalse("淘汰的位图不能被 recycle", second.isRecycled)
        assertFalse(first.isRecycled)
        assertFalse(overflow.isRecycled)
    }
}
