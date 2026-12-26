package ai.routin.mytoken.feature.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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

private class FakeUsageAnalyticsPromptStore(
    initial: UsageAnalyticsPromptState = UsageAnalyticsPromptState(),
) : UsageAnalyticsPromptStore {
    val stateFlow = MutableStateFlow(initial)
    override val state: Flow<UsageAnalyticsPromptState> = stateFlow
    var claimCalls = 0
    var acceptCalls = 0
    var declineCalls = 0

    override suspend fun claimPrompt(): Boolean {
        claimCalls += 1
        val snapshot = stateFlow.value
        if (snapshot.analyticsEnabled || snapshot.promptShown || snapshot.promptDeclined) {
            if (!snapshot.promptShown) {
                stateFlow.update { it.copy(promptShown = true) }
            }
            return false
        }
        stateFlow.update { it.copy(promptShown = true) }
        return true
    }

    override suspend fun markPromptAccepted() {
        acceptCalls += 1
        stateFlow.update { it.copy(promptShown = true, promptDeclined = false) }
    }

    override suspend fun markPromptDeclined() {
        declineCalls += 1
        stateFlow.update { it.copy(promptShown = true, promptDeclined = true) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class UsageAnalyticsPromptViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(store: UsageAnalyticsPromptStore) = UsageAnalyticsPromptViewModel(store)

    @Test
    fun hostReadyShowsPromptOnceAndPersistsShownBeforeVisible() = runTest(dispatcher) {
        val store = FakeUsageAnalyticsPromptStore()
        val vm = viewModel(store)
        assertFalse(vm.state.value.visible)
        assertEquals(0, vm.state.value.guideRequestId)

        vm.onHostReady()
        vm.onHostReady()
        advanceUntilIdle()

        assertTrue(vm.state.value.visible)
        assertTrue(store.stateFlow.value.promptShown)
        assertFalse(store.stateFlow.value.promptDeclined)
        assertFalse(store.stateFlow.value.analyticsEnabled)
        assertEquals(1, store.claimCalls)
    }

    @Test
    fun enabledAnalyticsNeverShowsPrompt() = runTest(dispatcher) {
        val store = FakeUsageAnalyticsPromptStore(
            UsageAnalyticsPromptState(analyticsEnabled = true)
        )
        val vm = viewModel(store)
        vm.onHostReady()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertEquals(0, vm.state.value.guideRequestId)
        assertEquals(1, store.claimCalls)
        assertTrue(store.stateFlow.value.analyticsEnabled)
        assertEquals(0, store.acceptCalls)
        assertEquals(0, store.declineCalls)
    }

    @Test
    fun alreadyShownPromptNeverShowsAgain() = runTest(dispatcher) {
        val store = FakeUsageAnalyticsPromptStore(
            UsageAnalyticsPromptState(promptShown = true, promptDeclined = true)
        )
        val vm = viewModel(store)
        vm.onHostReady()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertEquals(1, store.claimCalls)
        assertEquals(0, store.acceptCalls)
        assertEquals(0, store.declineCalls)
    }

    @Test
    fun declinedWithoutShownNeverShowsPrompt() = runTest(dispatcher) {
        val store = FakeUsageAnalyticsPromptStore(
            UsageAnalyticsPromptState(promptDeclined = true)
        )
        val vm = viewModel(store)
        vm.onHostReady()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertEquals(1, store.claimCalls)
        assertTrue(store.stateFlow.value.promptShown)
        assertTrue(store.stateFlow.value.promptDeclined)
        assertFalse(store.stateFlow.value.analyticsEnabled)
    }

    @Test
    fun guideFinishedClearsRequestWithoutReacceptingOrPersisting() = runTest(dispatcher) {
        val store = FakeUsageAnalyticsPromptStore()
        val vm = viewModel(store)
        vm.onHostReady()
        advanceUntilIdle()
        vm.accept()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.guideRequestId)
        assertEquals(1, store.acceptCalls)

        vm.onGuideFinished()
        assertEquals(0, vm.state.value.guideRequestId)
        advanceUntilIdle()

        assertEquals(1, store.acceptCalls)
        assertEquals(0, store.declineCalls)
        assertEquals(1, store.claimCalls)
        assertTrue(store.stateFlow.value.promptShown)
        assertFalse(store.stateFlow.value.promptDeclined)

        // 重复结束、再次主界面就绪、或新 ViewModel 读取存储都不会重放指引或弹窗。
        vm.onGuideFinished()
        vm.onHostReady()
        advanceUntilIdle()
        assertEquals(0, vm.state.value.guideRequestId)
        assertEquals(1, store.claimCalls)
        assertEquals(1, store.acceptCalls)

        val restarted = viewModel(store)
        restarted.onHostReady()
        advanceUntilIdle()
        assertFalse(restarted.state.value.visible)
        assertEquals(0, restarted.state.value.guideRequestId)
    }

    @Test
    fun acceptHidesPromptRequestsGuideAndDoesNotEnableAnalytics() = runTest(dispatcher) {
        val store = FakeUsageAnalyticsPromptStore()
        val vm = viewModel(store)
        vm.onHostReady()
        advanceUntilIdle()
        assertTrue(vm.state.value.visible)

        vm.accept()
        assertFalse(vm.state.value.visible)
        assertEquals(1, vm.state.value.guideRequestId)
        advanceUntilIdle()

        assertEquals(1, store.acceptCalls)
        assertEquals(0, store.declineCalls)
        assertFalse(store.stateFlow.value.analyticsEnabled)
        assertTrue(store.stateFlow.value.promptShown)
        assertFalse(store.stateFlow.value.promptDeclined)

        // 重复点击/再次主界面就绪都不会重新弹窗或重复请求指引。
        vm.accept()
        vm.onHostReady()
        advanceUntilIdle()
        assertFalse(vm.state.value.visible)
        assertEquals(1, vm.state.value.guideRequestId)
        assertEquals(1, store.claimCalls)
        assertEquals(1, store.acceptCalls)
    }

    @Test
    fun declineAndDismissPersistDeclinedWithoutGuideRequestOrEnabling() = runTest(dispatcher) {
        val store = FakeUsageAnalyticsPromptStore()
        val vm = viewModel(store)
        vm.onHostReady()
        advanceUntilIdle()
        assertTrue(vm.state.value.visible)

        vm.decline()
        assertFalse(vm.state.value.visible)
        assertEquals(0, vm.state.value.guideRequestId)
        advanceUntilIdle()

        assertEquals(0, store.acceptCalls)
        assertEquals(1, store.declineCalls)
        assertFalse(store.stateFlow.value.analyticsEnabled)
        assertTrue(store.stateFlow.value.promptShown)
        assertTrue(store.stateFlow.value.promptDeclined)

        // 模拟重启：新的 ViewModel 读取同一份持久化状态后不再弹窗。
        val restarted = viewModel(store)
        restarted.onHostReady()
        advanceUntilIdle()
        assertFalse(restarted.state.value.visible)
        assertEquals(2, store.claimCalls)
        assertEquals(1, store.declineCalls)
    }

    @Test
    fun acceptedDecisionPersistsSoRestartNeverShowsAgain() = runTest(dispatcher) {
        val store = FakeUsageAnalyticsPromptStore()
        val vm = viewModel(store)
        vm.onHostReady()
        advanceUntilIdle()
        vm.accept()
        advanceUntilIdle()

        val restarted = viewModel(store)
        restarted.onHostReady()
        advanceUntilIdle()

        assertFalse(restarted.state.value.visible)
        assertEquals(0, restarted.state.value.guideRequestId)
        assertEquals(1, store.acceptCalls)
        assertEquals(0, store.declineCalls)
        assertFalse(store.stateFlow.value.analyticsEnabled)
    }

    @Test
    fun decisionsAreIgnoredWhilePromptIsHidden() = runTest(dispatcher) {
        val store = FakeUsageAnalyticsPromptStore()
        val vm = viewModel(store)

        vm.accept()
        vm.decline()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertEquals(0, vm.state.value.guideRequestId)
        assertEquals(0, store.acceptCalls)
        assertEquals(0, store.declineCalls)
        assertEquals(0, store.claimCalls)
    }

    @Test
    fun claimFailureKeepsPromptHiddenAndAllowsNoDuplicateClaim() = runTest(dispatcher) {
        val failingStore = object : UsageAnalyticsPromptStore {
            override val state: Flow<UsageAnalyticsPromptState> = MutableStateFlow(UsageAnalyticsPromptState())
            var claimCalls = 0
            override suspend fun claimPrompt(): Boolean {
                claimCalls += 1
                throw IllegalStateException("disk full")
            }
            override suspend fun markPromptAccepted() = Unit
            override suspend fun markPromptDeclined() = Unit
        }
        val vm = viewModel(failingStore)
        vm.onHostReady()
        advanceUntilIdle()
        assertFalse(vm.state.value.visible)
        assertEquals(1, failingStore.claimCalls)
        vm.onHostReady()
        advanceUntilIdle()
        assertEquals(1, failingStore.claimCalls)
    }
}
