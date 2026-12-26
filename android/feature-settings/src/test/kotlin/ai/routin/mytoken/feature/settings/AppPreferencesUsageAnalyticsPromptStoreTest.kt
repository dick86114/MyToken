package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppPreferencesUsageAnalyticsPromptStoreTest {

    @Test
    fun defaultsUnshownThenClaimPersistsShownOnceAcrossReload() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "usage-prompt-store-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val store = AppPreferencesUsageAnalyticsPromptStore(
                AppPreferencesRepository(context, dataStore)
            )
            assertEquals(UsageAnalyticsPromptState(), store.state.first())

            assertTrue(store.claimPrompt())
            val claimed = store.state.first()
            assertFalse(claimed.analyticsEnabled)
            assertTrue(claimed.promptShown)
            assertFalse(claimed.promptDeclined)

            assertFalse(store.claimPrompt())
            val reloaded = AppPreferencesUsageAnalyticsPromptStore(
                AppPreferencesRepository(context, dataStore)
            )
            assertFalse(reloaded.claimPrompt())
            assertEquals(claimed, reloaded.state.first())
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun acceptedAndDeclinedDecisionsPersistWithoutEnablingAnalytics() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val acceptedFile = File(context.cacheDir, "usage-prompt-accept-${System.nanoTime()}.preferences_pb")
        val declinedFile = File(context.cacheDir, "usage-prompt-decline-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        try {
            val acceptedDataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { acceptedFile })
            val acceptedStore = AppPreferencesUsageAnalyticsPromptStore(
                AppPreferencesRepository(context, acceptedDataStore)
            )
            assertTrue(acceptedStore.claimPrompt())
            acceptedStore.markPromptAccepted()
            val accepted = AppPreferencesUsageAnalyticsPromptStore(
                AppPreferencesRepository(context, acceptedDataStore)
            ).state.first()
            assertFalse(accepted.analyticsEnabled)
            assertTrue(accepted.promptShown)
            assertFalse(accepted.promptDeclined)

            val declinedDataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { declinedFile })
            val declinedStore = AppPreferencesUsageAnalyticsPromptStore(
                AppPreferencesRepository(context, declinedDataStore)
            )
            assertTrue(declinedStore.claimPrompt())
            declinedStore.markPromptDeclined()
            val declined = AppPreferencesUsageAnalyticsPromptStore(
                AppPreferencesRepository(context, declinedDataStore)
            ).state.first()
            assertFalse(declined.analyticsEnabled)
            assertTrue(declined.promptShown)
            assertTrue(declined.promptDeclined)
        } finally {
            scope.cancel()
            acceptedFile.delete()
            declinedFile.delete()
        }
    }

    @Test
    fun declinedWithoutShownIsNeverClaimedAndNormalizesShownFlag() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "usage-prompt-declined-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val declinedKey = androidx.datastore.preferences.core.booleanPreferencesKey("usageAnalyticsPromptDeclined")
        try {
            dataStore.edit { it[declinedKey] = true }
            val store = AppPreferencesUsageAnalyticsPromptStore(
                AppPreferencesRepository(context, dataStore)
            )
            assertFalse(store.claimPrompt())
            val state = store.state.first()
            assertFalse(state.analyticsEnabled)
            assertTrue(state.promptShown)
            assertTrue(state.promptDeclined)
            assertFalse(store.claimPrompt())
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun enabledAnalyticsIsMarkedHandledAndNeverClaimedAgain() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "usage-prompt-enabled-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val repository = AppPreferencesRepository(context, dataStore)
            repository.setUsageAnalyticsEnabled(true)
            val store = AppPreferencesUsageAnalyticsPromptStore(repository)
            val initial = store.state.first()
            assertTrue(initial.analyticsEnabled)
            assertFalse(initial.promptShown)

            assertFalse(store.claimPrompt())
            val handled = store.state.first()
            assertTrue(handled.analyticsEnabled)
            assertTrue(handled.promptShown)
            assertFalse(handled.promptDeclined)

            repository.setUsageAnalyticsEnabled(false)
            assertFalse(store.claimPrompt())
            assertTrue(store.state.first().promptShown)
        } finally {
            scope.cancel()
            file.delete()
        }
    }
}
