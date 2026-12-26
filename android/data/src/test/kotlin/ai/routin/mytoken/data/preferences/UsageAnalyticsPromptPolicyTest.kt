package ai.routin.mytoken.data.preferences

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageAnalyticsPromptPolicyTest {

    @Test
    fun disabledAndNeverShownShowsPrompt() {
        assertTrue(
            UsageAnalyticsPromptPolicy.shouldShow(
                analyticsEnabled = false,
                promptShown = false,
                promptDeclined = false,
            )
        )
    }

    @Test
    fun enabledUsersNeverSeePrompt() {
        assertFalse(
            UsageAnalyticsPromptPolicy.shouldShow(
                analyticsEnabled = true,
                promptShown = false,
                promptDeclined = false,
            )
        )
        assertFalse(
            UsageAnalyticsPromptPolicy.shouldShow(
                analyticsEnabled = true,
                promptShown = true,
                promptDeclined = false,
            )
        )
    }

    @Test
    fun alreadyShownUsersNeverSeePromptAgain() {
        assertFalse(
            UsageAnalyticsPromptPolicy.shouldShow(
                analyticsEnabled = false,
                promptShown = true,
                promptDeclined = false,
            )
        )
    }

    @Test
    fun declinedUsersNeverSeePromptEvenWithoutShownFlag() {
        assertFalse(
            UsageAnalyticsPromptPolicy.shouldShow(
                analyticsEnabled = false,
                promptShown = false,
                promptDeclined = true,
            )
        )
    }
}
