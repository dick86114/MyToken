package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageAnalyticsGuidePolicyTest {

    @Test
    fun motionEnabledUsesLocateHighlightWindow() {
        val window = usageAnalyticsGuideHighlightWindowMillis(motionEnabled = true)
        assertEquals(
            MyTokenMotion.locateHighlightWindowMillis(true, USAGE_ANALYTICS_GUIDE_PULSE_COUNT),
            window,
        )
        assertTrue(window > 0)
    }

    @Test
    fun reducedMotionKeepsStaticHighlightForReadableDuration() {
        val window = usageAnalyticsGuideHighlightWindowMillis(motionEnabled = false)
        assertEquals(USAGE_ANALYTICS_GUIDE_STATIC_HIGHLIGHT_MILLIS, window)
        assertTrue(window >= 2_000)
    }
}
