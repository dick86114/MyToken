package ai.routin.mytoken.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppPreferencesRepositoryTest {

    @Test
    fun legacyUpdateMirrorBaseIsClearedOnFirstRead() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "app-preferences-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val legacyKey = stringPreferencesKey("updateMirrorBase")
        try {
            dataStore.edit { it[legacyKey] = "https://ghfast.top" }

            val repository = AppPreferencesRepository(context, dataStore)
            val preferences = repository.preferences.first()

            assertTrue(preferences.autoRefreshEnabled)
            assertNull(dataStore.data.first()[legacyKey])
            assertFalse(dataStore.data.first().contains(legacyKey))

            repository.setRetryOnFailure(false)
            assertFalse(repository.preferences.first().retryOnFailure)
        } finally {
            scope.cancel()
            file.delete()
        }
    }
}
