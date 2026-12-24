package ai.routin.mytoken.feature.settings

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var refreshStore: FakeRefreshSettingsStore
    private lateinit var displayStore: FakeDisplaySettingsStore
    private lateinit var notificationStore: FakeNotificationSettingsStore
    private lateinit var updateController: FakeAppUpdateController
    private lateinit var updateStore: FakeUpdateSettingsStore
    private lateinit var gitHubTokenStore: FakeGitHubTokenStore

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        refreshStore = FakeRefreshSettingsStore()
        displayStore = FakeDisplaySettingsStore()
        notificationStore = FakeNotificationSettingsStore()
        updateController = FakeAppUpdateController()
        updateStore = FakeUpdateSettingsStore()
        gitHubTokenStore = FakeGitHubTokenStore()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        appIconChanger: AppIconChanger = AppIconChanger { },
        onUsageAnalyticsEnabledChanged: (Boolean) -> Unit = {},
    ) = SettingsViewModel(
        refreshStore,
        displayStore,
        notificationStore,
        updateStore,
        gitHubTokenStore,
        updateController,
        appIconChanger,
        onUsageAnalyticsEnabledChanged,
    )

    @Test
    fun initialStateLoadsDefaults() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.isLoading)
        assertTrue(state.refresh.openAppRefresh)
        assertTrue(state.refresh.retryOnFailure)
        assertTrue(state.display.showDisabledCredentials)
    }

    @Test
    fun releaseHistoryLoadForwardsToController() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.loadReleaseHistory()

        assertEquals(1, updateController.releaseHistoryLoaded)
    }

    @Test
    fun refreshTogglesPersistToStore() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.setOpenAppRefresh(false)
        vm.setRetryOnFailure(false)
        advanceUntilIdle()

        val refresh = refreshStore.state.value
        assertFalse(refresh.openAppRefresh)
        assertFalse(refresh.retryOnFailure)
    }

    @Test
    fun displayChangesPersistToStore() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.setShowDisabledCredentials(false)
        vm.setDefaultExpandGroups(false)
        vm.setShowUsageProgress(false)
        vm.setShowBalance(false)
        vm.setShowResetTime(false)
        vm.setThemeFamily(ai.routin.mytoken.core.ui.MyTokenThemeFamily.IRIS)
        vm.setDecoration(ai.routin.mytoken.core.ui.MyTokenDecoration.CONTOUR)
        advanceUntilIdle()

        val display = displayStore.state.value
        assertFalse(display.showDisabledCredentials)
        assertFalse(display.defaultExpandGroups)
        assertFalse(display.showUsageProgress)
        assertFalse(display.showBalance)
        assertFalse(display.showResetTime)
        assertEquals(ai.routin.mytoken.core.ui.MyTokenThemeFamily.IRIS, display.themeFamily)
        assertEquals(ai.routin.mytoken.core.ui.MyTokenDecoration.CONTOUR, display.decoration)
    }

    @Test
    fun appIconSelectionPersistsAndAppliesAlias() = runTest(dispatcher) {
        val applied = mutableListOf<AppIconVariant>()
        val vm = viewModel(AppIconChanger { applied += it })
        advanceUntilIdle()

        vm.setAppIcon(AppIconVariant.YELLOW)
        advanceUntilIdle()

        assertEquals(AppIconVariant.YELLOW, displayStore.state.value.appIcon)
        assertEquals(listOf(AppIconVariant.YELLOW), applied)
    }

    @Test
    fun whiteAppIconSelectionPersistsAndAppliesAlias() = runTest(dispatcher) {
        val applied = mutableListOf<AppIconVariant>()
        val vm = viewModel(AppIconChanger { applied += it })
        advanceUntilIdle()

        vm.setAppIcon(AppIconVariant.WHITE)
        advanceUntilIdle()

        assertEquals(AppIconVariant.WHITE, displayStore.state.value.appIcon)
        assertEquals(listOf(AppIconVariant.WHITE), applied)
    }

    @Test
    fun initialStateLoadsNotificationDefaults() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        val notifications = vm.state.value.notifications
        assertTrue(notifications.notificationsEnabled)
        assertTrue(notifications.credentialFailureAlertsEnabled)
        assertEquals(80, notifications.lowThresholdPercent)
        assertEquals(95, notifications.highThresholdPercent)
    }

    @Test
    fun notificationTogglesPersistToStore() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.setNotificationsEnabled(false)
        vm.setAlertThresholds(70, 90)
        vm.setCredentialFailureAlertsEnabled(false)
        advanceUntilIdle()

        val settings = notificationStore.state.value
        assertFalse(settings.notificationsEnabled)
        assertEquals(70, settings.lowThresholdPercent)
        assertEquals(90, settings.highThresholdPercent)
        assertFalse(settings.credentialFailureAlertsEnabled)
    }

    @Test
    fun githubTokenSavesMaskAndRemovesSecureValue() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.setGitHubToken(" ghp_1234567890abcd ")
        advanceUntilIdle()

        assertEquals("ghp_…abcd", vm.state.value.update.githubTokenMask)
        assertEquals("ghp_1234567890abcd", gitHubTokenStore.token)

        vm.removeGitHubToken()
        advanceUntilIdle()

        assertEquals(null, vm.state.value.update.githubTokenMask)
        assertEquals(null, gitHubTokenStore.token)
    }

    @Test
    fun githubTokenStorageFailureShowsRetryError() = runTest(dispatcher) {
        gitHubTokenStore.failOperations = true
        val vm = viewModel()
        advanceUntilIdle()

        vm.setGitHubToken("ghp_1234567890abcd")
        advanceUntilIdle()

        assertEquals("GitHub 令牌保存失败，请重试", vm.state.value.update.githubTokenError)
    }

    @Test
    fun usageAnalyticsDefaultsOffPersistsAndNotifiesReporter() = runTest(dispatcher) {
        val events = mutableListOf<Boolean>()
        val vm = viewModel(onUsageAnalyticsEnabledChanged = { events += it })
        advanceUntilIdle()

        assertFalse(vm.state.value.update.usageAnalyticsEnabled)
        assertEquals(emptyList<Boolean>(), events)

        vm.setUsageAnalyticsEnabled(true)
        advanceUntilIdle()

        assertTrue(updateStore.state.value.usageAnalyticsEnabled)
        assertTrue(vm.state.value.update.usageAnalyticsEnabled)
        assertEquals(listOf(true), events)

        vm.setUsageAnalyticsEnabled(false)
        advanceUntilIdle()

        assertFalse(updateStore.state.value.usageAnalyticsEnabled)
        assertFalse(vm.state.value.update.usageAnalyticsEnabled)
        assertEquals(listOf(true, false), events)
    }

}
