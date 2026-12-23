package ai.routin.mytoken.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetSizeResolverTest {

    @Test
    fun `preference larger than actual desktop size degrades to actual size kind`() {
        // 实际 110x110 → Compact：任何更大的偏好都必须降级到 Compact。
        for (preference in WidgetSizePreference.entries) {
            assertEquals(
                WidgetSizeKind.Compact,
                WidgetSizeResolver.resolve(preference, 110, 110),
            )
        }
        // 实际 250x110 → Wide
        assertEquals(WidgetSizeKind.Compact, WidgetSizeResolver.resolve(WidgetSizePreference.Compact, 250, 110))
        assertEquals(WidgetSizeKind.Wide, WidgetSizeResolver.resolve(WidgetSizePreference.Wide, 250, 110))
        assertEquals(WidgetSizeKind.Wide, WidgetSizeResolver.resolve(WidgetSizePreference.Standard, 250, 110))
        assertEquals(WidgetSizeKind.Wide, WidgetSizeResolver.resolve(WidgetSizePreference.Expanded, 250, 110))
        // 实际 180x180 → Standard
        assertEquals(WidgetSizeKind.Compact, WidgetSizeResolver.resolve(WidgetSizePreference.Compact, 180, 180))
        assertEquals(WidgetSizeKind.Wide, WidgetSizeResolver.resolve(WidgetSizePreference.Wide, 180, 180))
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Standard, 180, 180))
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Expanded, 180, 180))
        // 实际 320x320 → Expanded：小于实际的偏好仍被尊重。
        assertEquals(WidgetSizeKind.Compact, WidgetSizeResolver.resolve(WidgetSizePreference.Compact, 320, 320))
        assertEquals(WidgetSizeKind.Wide, WidgetSizeResolver.resolve(WidgetSizePreference.Wide, 320, 320))
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Standard, 320, 320))
        assertEquals(WidgetSizeKind.Expanded, WidgetSizeResolver.resolve(WidgetSizePreference.Expanded, 320, 320))
    }

    @Test
    fun `known dimensions clamp every preference and unknown dimensions keep the preference`() {
        val actualFor = mapOf(
            (110 to 110) to WidgetSizeKind.Compact,
            (250 to 110) to WidgetSizeKind.Wide,
            (180 to 180) to WidgetSizeKind.Standard,
            (320 to 320) to WidgetSizeKind.Expanded,
        )
        for (preference in WidgetSizePreference.entries) {
            val preferred = preference.toSizeKind() ?: continue
            actualFor.forEach { (dimensions, actual) ->
                val expected = if (preferred.rank > actual.rank) actual else preferred
                assertEquals(
                    "preference=$preference dims=$dimensions",
                    expected,
                    WidgetSizeResolver.resolve(preference, dimensions.first, dimensions.second),
                )
            }
            // 未知实际尺寸（0/负数）时保留用户偏好；Auto 才回落 Standard。
            assertEquals(preferred, WidgetSizeResolver.resolve(preference, 0, 0))
            assertEquals(preferred, WidgetSizeResolver.resolve(preference, -10, 180))
        }
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 0, 0))
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 0, 180))
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 320, 0))
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, -1, -1))
    }

    @Test
    fun `auto preference follows actual desktop dimensions`() {
        assertEquals(WidgetSizeKind.Compact, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 110, 110))
        assertEquals(WidgetSizeKind.Compact, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 179, 180))
        assertEquals(WidgetSizeKind.Wide, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 180, 110))
        assertEquals(WidgetSizeKind.Wide, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 320, 149))
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 180, 180))
        assertEquals(WidgetSizeKind.Expanded, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 320, 180))
        assertEquals(WidgetSizeKind.Expanded, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 320, 320))
    }

    @Test
    fun `preference maps to the expected size kinds`() {
        assertNull(WidgetSizePreference.Auto.toSizeKind())
        assertEquals(WidgetSizeKind.Compact, WidgetSizePreference.Compact.toSizeKind())
        assertEquals(WidgetSizeKind.Wide, WidgetSizePreference.Wide.toSizeKind())
        assertEquals(WidgetSizeKind.Standard, WidgetSizePreference.Standard.toSizeKind())
        assertEquals(WidgetSizeKind.Expanded, WidgetSizePreference.Expanded.toSizeKind())
    }

    @Test
    fun `storage parsing falls back to auto for missing and unknown values`() {
        assertEquals(WidgetSizePreference.Auto, WidgetSizePreference.fromStorage(null))
        assertEquals(WidgetSizePreference.Auto, WidgetSizePreference.fromStorage(""))
        assertEquals(WidgetSizePreference.Auto, WidgetSizePreference.fromStorage("FutureSize"))
        WidgetSizePreference.entries.forEach { preference ->
            assertEquals(preference, WidgetSizePreference.fromStorage(preference.name))
        }
    }

    @Test
    fun `desktop size overload clamps preference to desktop capacity`() {
        assertEquals(
            WidgetSizeKind.Compact,
            WidgetSizeResolver.resolve(WidgetSizePreference.Expanded, WidgetSizeKind.Compact),
        )
        assertEquals(
            WidgetSizeKind.Compact,
            WidgetSizeResolver.resolve(WidgetSizePreference.Compact, WidgetSizeKind.Expanded),
        )
        assertEquals(
            WidgetSizeKind.Wide,
            WidgetSizeResolver.resolve(WidgetSizePreference.Wide, WidgetSizeKind.Expanded),
        )
        assertEquals(
            WidgetSizeKind.Wide,
            WidgetSizeResolver.resolve(WidgetSizePreference.Standard, WidgetSizeKind.Wide),
        )
        assertEquals(
            WidgetSizeKind.Expanded,
            WidgetSizeResolver.resolve(WidgetSizePreference.Expanded, WidgetSizeKind.Expanded),
        )
        assertEquals(
            WidgetSizeKind.Wide,
            WidgetSizeResolver.resolve(WidgetSizePreference.Auto, WidgetSizeKind.Wide),
        )
    }

    private val WidgetSizeKind.rank: Int
        get() = when (this) {
            WidgetSizeKind.Compact -> 0
            WidgetSizeKind.Wide -> 1
            WidgetSizeKind.Standard -> 2
            WidgetSizeKind.Expanded -> 3
        }
}
