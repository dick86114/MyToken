package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.data.preferences.UpdateChangelogClaimResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private val SAMPLE_CONTENT = UpdateChangelogContent(
    versionName = "6.6.5",
    versionCode = 6605L,
    publishedAt = "2026-12-28T00:00:00Z",
    items = listOf(
        UpdateChangelogItem(UpdateChangelogCategory.Added, "更新日志弹窗"),
        UpdateChangelogItem(UpdateChangelogCategory.Fixed, "滚动异常"),
    ),
)

private class FakeUpdateChangelogPromptStore(
    var claimResult: UpdateChangelogClaimResult = UpdateChangelogClaimResult.Skip,
    var showOnlyOnce: Boolean = false,
    var failure: Exception? = null,
    private val events: MutableList<String> = mutableListOf(),
) : UpdateChangelogPromptStore {
    val stateFlow = MutableStateFlow(UpdateChangelogPromptState())
    override val state: Flow<UpdateChangelogPromptState> = stateFlow
    var claimCalls = 0
    var lastVersionCode: Long? = null
    var lastVersionName: String? = null
    var lastFreshInstall: Boolean? = null

    override suspend fun claimPrompt(
        currentVersionCode: Long,
        currentVersionName: String,
        isFreshInstall: Boolean,
    ): UpdateChangelogClaimResult {
        claimCalls += 1
        lastVersionCode = currentVersionCode
        lastVersionName = currentVersionName
        lastFreshInstall = isFreshInstall
        events += "claim"
        failure?.let { throw it }
        val result = claimResult
        if (showOnlyOnce && result is UpdateChangelogClaimResult.Show) {
            claimResult = UpdateChangelogClaimResult.Skip
            stateFlow.value = UpdateChangelogPromptState(
                lastLaunchedVersionCode = currentVersionCode,
                lastLaunchedVersionName = currentVersionName,
            )
        }
        return result
    }
}

private class FakeUpdateChangelogRepository(
    var content: UpdateChangelogContent? = SAMPLE_CONTENT,
    var failure: Exception? = null,
    private val events: MutableList<String> = mutableListOf(),
) : UpdateChangelogRepository {
    var loadCalls = 0
    var lastVersionCode: Long? = null
    var lastVersionName: String? = null

    override suspend fun loadCurrentContent(
        versionCode: Long,
        versionName: String,
    ): UpdateChangelogContent? {
        loadCalls += 1
        lastVersionCode = versionCode
        lastVersionName = versionName
        events += "load"
        failure?.let { throw it }
        return content
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateChangelogPromptViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        store: UpdateChangelogPromptStore,
        repository: UpdateChangelogRepository,
        currentVersionCode: Long = 6605L,
        currentVersionName: String = "6.6.5",
        isFreshInstall: Boolean = false,
        forceShow: Boolean = false,
        suppress: Boolean = false,
    ) = UpdateChangelogPromptViewModel(
        store = store,
        repository = repository,
        currentVersionCode = currentVersionCode,
        currentVersionName = currentVersionName,
        isFreshInstall = isFreshInstall,
        forceShow = forceShow,
        suppress = suppress,
    )

    @Test
    fun hostReadyClaimsOnceBeforeShowingAndSetsDecisionCompleted() = runTest(dispatcher) {
        val events = mutableListOf<String>()
        val store = FakeUpdateChangelogPromptStore(
            claimResult = UpdateChangelogClaimResult.Show(previousVersionName = "6.6.4"),
            events = events,
        )
        val repository = FakeUpdateChangelogRepository(events = events)
        val vm = viewModel(store = store, repository = repository)
        assertFalse(vm.state.value.visible)
        assertFalse(vm.state.value.decisionCompleted)
        assertEquals("6.6.5", vm.state.value.currentVersionName)

        vm.onHostReady()
        // claim / 读取日志都是异步的，展示前先落盘；在协程跑完前不展示。
        assertFalse(vm.state.value.visible)
        vm.onHostReady()
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.visible)
        assertTrue(state.decisionCompleted)
        assertFalse(state.donationVisible)
        assertEquals("6.6.4", state.previousVersionName)
        assertEquals(SAMPLE_CONTENT, state.content)
        assertEquals(listOf("claim", "load"), events)
        assertEquals(1, store.claimCalls)
        assertEquals(1, repository.loadCalls)
        assertEquals(6605L, store.lastVersionCode)
        assertEquals("6.6.5", store.lastVersionName)
        assertFalse(store.lastFreshInstall!!)
        assertEquals(6605L, repository.lastVersionCode)
        assertEquals("6.6.5", repository.lastVersionName)
    }

    @Test
    fun skipDoesNotLoadContentAndStillCompletesDecision() = runTest(dispatcher) {
        val store = FakeUpdateChangelogPromptStore(claimResult = UpdateChangelogClaimResult.Skip)
        val repository = FakeUpdateChangelogRepository()
        val vm = viewModel(store = store, repository = repository, isFreshInstall = true)
        vm.onHostReady()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertTrue(vm.state.value.decisionCompleted)
        assertNull(vm.state.value.content)
        assertEquals(1, store.claimCalls)
        assertEquals(0, repository.loadCalls)
    }

    @Test
    fun showWithoutEntrySkipsEmptyPopup() = runTest(dispatcher) {
        val store = FakeUpdateChangelogPromptStore(claimResult = UpdateChangelogClaimResult.Show(null))
        val repository = FakeUpdateChangelogRepository(content = null)
        val vm = viewModel(store = store, repository = repository)
        vm.onHostReady()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertTrue(vm.state.value.decisionCompleted)
        assertNull(vm.state.value.content)
        assertEquals(1, repository.loadCalls)
    }

    @Test
    fun showWithEmptyItemsSkipsEmptyPopup() = runTest(dispatcher) {
        val store = FakeUpdateChangelogPromptStore(claimResult = UpdateChangelogClaimResult.Show(null))
        val repository = FakeUpdateChangelogRepository(
            content = SAMPLE_CONTENT.copy(items = emptyList())
        )
        val vm = viewModel(store = store, repository = repository)
        vm.onHostReady()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertTrue(vm.state.value.decisionCompleted)
        assertEquals(1, repository.loadCalls)
    }

    @Test
    fun claimFailureKeepsPopupHiddenAndCompletesDecisionOnce() = runTest(dispatcher) {
        val store = FakeUpdateChangelogPromptStore(failure = IllegalStateException("disk full"))
        val repository = FakeUpdateChangelogRepository()
        val vm = viewModel(store = store, repository = repository)
        vm.onHostReady()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertTrue(vm.state.value.decisionCompleted)
        assertEquals(1, store.claimCalls)
        assertEquals(0, repository.loadCalls)

        vm.onHostReady()
        advanceUntilIdle()
        assertEquals(1, store.claimCalls)
    }

    @Test
    fun contentFailureKeepsPopupHiddenAndCompletesDecision() = runTest(dispatcher) {
        val store = FakeUpdateChangelogPromptStore(claimResult = UpdateChangelogClaimResult.Show("6.6.4"))
        val repository = FakeUpdateChangelogRepository(failure = IllegalArgumentException("bad asset"))
        val vm = viewModel(store = store, repository = repository)
        vm.onHostReady()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertTrue(vm.state.value.decisionCompleted)
        assertEquals(1, store.claimCalls)
        assertEquals(1, repository.loadCalls)
    }

    @Test
    fun donationAndDismissActionsFollowVisibilityRulesWithoutPersistingAgain() = runTest(dispatcher) {
        val store = FakeUpdateChangelogPromptStore(
            claimResult = UpdateChangelogClaimResult.Show("6.6.4"),
        )
        val repository = FakeUpdateChangelogRepository()
        val vm = viewModel(store = store, repository = repository)

        // 弹窗不可见时动作全部忽略。
        vm.openDonation()
        vm.closeDonation()
        vm.dismiss()
        advanceUntilIdle()
        assertFalse(vm.state.value.visible)
        assertFalse(vm.state.value.donationVisible)
        assertEquals(0, store.claimCalls)

        vm.onHostReady()
        advanceUntilIdle()
        assertTrue(vm.state.value.visible)

        vm.openDonation()
        assertTrue(vm.state.value.donationVisible)
        assertTrue(vm.state.value.visible)

        vm.closeDonation()
        assertFalse(vm.state.value.donationVisible)
        assertTrue(vm.state.value.visible)

        vm.openDonation()
        vm.dismiss()
        assertFalse(vm.state.value.visible)
        assertFalse(vm.state.value.donationVisible)

        vm.openDonation()
        vm.closeDonation()
        vm.dismiss()
        advanceUntilIdle()
        assertEquals(1, store.claimCalls)
        assertEquals(1, repository.loadCalls)
    }

    @Test
    fun newViewModelAfterShownDoesNotReplaySameVersion() = runTest(dispatcher) {
        val store = FakeUpdateChangelogPromptStore(
            claimResult = UpdateChangelogClaimResult.Show("6.6.4"),
            showOnlyOnce = true,
        )
        val repository = FakeUpdateChangelogRepository()
        val first = viewModel(store = store, repository = repository)
        first.onHostReady()
        advanceUntilIdle()
        assertTrue(first.state.value.visible)
        first.dismiss()

        // 模拟进程重启：新的 ViewModel 读取同一份存储，同版本不再弹。
        val restarted = viewModel(store = store, repository = repository)
        restarted.onHostReady()
        advanceUntilIdle()
        assertFalse(restarted.state.value.visible)
        assertTrue(restarted.state.value.decisionCompleted)
        assertEquals(2, store.claimCalls)
        assertEquals(1, repository.loadCalls)

        // 下一次版本升级再次弹，并显示上一版本。
        store.claimResult = UpdateChangelogClaimResult.Show("6.6.5")
        val upgraded = viewModel(
            store = store,
            repository = repository,
            currentVersionCode = 6606L,
            currentVersionName = "6.6.6",
        )
        upgraded.onHostReady()
        advanceUntilIdle()
        assertTrue(upgraded.state.value.visible)
        assertEquals("6.6.5", upgraded.state.value.previousVersionName)
        assertEquals("6.6.6", upgraded.state.value.currentVersionName)
        assertEquals(2, repository.loadCalls)
    }

    @Test
    fun suppressSkipsClaimAndContentEntirely() = runTest(dispatcher) {
        val store = FakeUpdateChangelogPromptStore(claimResult = UpdateChangelogClaimResult.Show("6.6.4"))
        val repository = FakeUpdateChangelogRepository()
        val vm = viewModel(store = store, repository = repository, suppress = true)
        vm.onHostReady()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertTrue(vm.state.value.decisionCompleted)
        assertEquals(0, store.claimCalls)
        assertEquals(0, repository.loadCalls)
    }

    @Test
    fun forceShowLoadsContentWithoutClaimingBaseline() = runTest(dispatcher) {
        val store = FakeUpdateChangelogPromptStore(claimResult = UpdateChangelogClaimResult.Skip)
        val repository = FakeUpdateChangelogRepository()
        val vm = viewModel(
            store = store,
            repository = repository,
            currentVersionName = "6.6.4",
            currentVersionCode = 6604L,
            isFreshInstall = true,
            forceShow = true,
        )
        vm.onHostReady()
        advanceUntilIdle()

        assertTrue(vm.state.value.visible)
        assertTrue(vm.state.value.decisionCompleted)
        assertNull(vm.state.value.previousVersionName)
        assertEquals(SAMPLE_CONTENT, vm.state.value.content)
        assertEquals(0, store.claimCalls)
        assertEquals(1, repository.loadCalls)
    }

    @Test
    fun forceShowWithoutContentCompletesDecisionWithoutPopup() = runTest(dispatcher) {
        val store = FakeUpdateChangelogPromptStore()
        val repository = FakeUpdateChangelogRepository(content = null)
        val vm = viewModel(
            store = store,
            repository = repository,
            forceShow = true,
        )
        vm.onHostReady()
        advanceUntilIdle()

        assertFalse(vm.state.value.visible)
        assertTrue(vm.state.value.decisionCompleted)
        assertEquals(1, repository.loadCalls)
    }
}
