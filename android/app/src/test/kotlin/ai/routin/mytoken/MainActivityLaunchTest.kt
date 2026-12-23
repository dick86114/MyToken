package ai.routin.mytoken

import android.content.Context
import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.core.app.launchActivity
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityLaunchTest {

    @Test
    fun activity_launchesToResumed() {
        launchActivity<MainActivity>().use { scenario: ActivityScenario<MainActivity> ->
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                assertEquals(false, activity.isFinishing)
            }
        }
    }

    @Test
    fun parseCredentialId_ignores_malformed_and_surrounding_whitespace() {
        val expected = UUID.fromString("12345678-0000-0000-0000-000000000000")
        assertNull(MainActivity.parseCredentialId(null))
        assertNull(MainActivity.parseCredentialId(Intent()))
        assertNull(MainActivity.parseCredentialId(intentWithExtra("not-a-uuid")))
        assertNull(MainActivity.parseCredentialId(intentWithExtra("")))
        assertNull(MainActivity.parseCredentialId(intentWithExtra("   ")))
        assertNull(MainActivity.parseCredentialId(intentWithExtra("12345678-0000-0000-0000")))
        assertNull(MainActivity.parseCredentialId(Intent().putExtra(MainActivity.EXTRA_CREDENTIAL_ID, 42)))
        assertEquals(expected, MainActivity.parseCredentialId(intentWithExtra(expected.toString())))
        assertEquals(expected, MainActivity.parseCredentialId(intentWithExtra("  $expected  ")))
    }

    @Test
    fun launchingWithMalformedCredentialIdExtra_doesNotCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val malformed = intentWithExtra("not-a-uuid")
        malformed.setClass(context, MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(malformed).use { scenario ->
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
            }
        }
    }

    private fun intentWithExtra(value: String): Intent =
        Intent().putExtra(MainActivity.EXTRA_CREDENTIAL_ID, value)
}
