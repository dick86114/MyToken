package ai.routin.mytoken.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetSizeResolverTest {

    @Test
    fun `explicit preference overrides actual desktop dimensions`() {
        for (preference in WidgetSizePreference.entries) {
            val expected = preference.toSizeKind() ?: continue
            assertEquals(expected, WidgetSizeResolver.resolve(preference, 110, 110))
            assertEquals(expected, WidgetSizeResolver.resolve(preference, 250, 110))
            assertEquals(expected, WidgetSizeResolver.resolve(preference, 180, 180))
            assertEquals(expected, WidgetSizeResolver.resolve(preference, 320, 320))
            assertEquals(expected, WidgetSizeResolver.resolve(preference, 0, 0))
            assertEquals(expected, WidgetSizeResolver.resolve(preference, -10, 180))
        }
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
    fun `auto preference with non positive dimensions falls back to standard`() {
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 0, 0))
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 0, 180))
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, 320, 0))
        assertEquals(WidgetSizeKind.Standard, WidgetSizeResolver.resolve(WidgetSizePreference.Auto, -1, -1))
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
    fun `desktop size overload keeps explicit preference and lets auto follow`() {
        assertEquals(
            WidgetSizeKind.Expanded,
            WidgetSizeResolver.resolve(WidgetSizePreference.Expanded, WidgetSizeKind.Compact),
        )
        assertEquals(
            WidgetSizeKind.Compact,
            WidgetSizeResolver.resolve(WidgetSizePreference.Compact, WidgetSizeKind.Expanded),
        )
        assertEquals(
            WidgetSizeKind.Wide,
            WidgetSizeResolver.resolve(WidgetSizePreference.Auto, WidgetSizeKind.Wide),
        )
    }
}
