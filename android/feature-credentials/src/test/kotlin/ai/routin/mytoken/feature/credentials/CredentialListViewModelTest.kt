package ai.routin.mytoken.feature.credentials

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.ProviderId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CredentialListViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: FakeCredentialRepository
    private lateinit var orderStore: FakeCredentialOrderStore
    private lateinit var alertThresholdStore: FakeCredentialAlertThresholdStore

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = FakeCredentialRepository()
        orderStore = FakeCredentialOrderStore()
        alertThresholdStore = FakeCredentialAlertThresholdStore()
    }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun credential(id: String, name: String) = Credential(
        id = UUID.randomUUID(),
        providerId = ProviderId.Routin,
        credentialKind = CredentialKind.BearerApiKey,
        name = name,
    )

    @Test
    fun providerNamesIncludeGrsai() {
        assertEquals("Grsai", ProviderNames.displayName(ProviderId.Grsai))
    }

    @Test
    fun globalMovePersistsOrder() = runTest(dispatcher) {
        val a = credential("1", "A"); val b = credential("2", "B")
        repository.credentials.value = listOf(a, b)
        val vm = CredentialListViewModel(repository, orderStore, alertThresholdStore)
        advanceUntilIdle()
        vm.move(0, 1); advanceUntilIdle()
        assertEquals(listOf("B", "A"), vm.state.value.items.map { it.name })
        assertEquals(1, orderStore.savedOrders)
    }

    @Test
    fun deletingCredentialClearsItsAlertThresholdOverride() = runTest(dispatcher) {
        val target = credential("1", "A")
        repository.credentials.value = listOf(target)
        alertThresholdStore.setOverride(target.id, ai.routin.mytoken.core.alerts.AlertThresholds(70, 90))
        val vm = CredentialListViewModel(repository, orderStore, alertThresholdStore)
        advanceUntilIdle()

        vm.requestDelete(target)
        vm.confirmDelete()
        advanceUntilIdle()

        assertEquals(listOf(target.id), repository.deletedIds.value)
        assertEquals(emptyMap<java.util.UUID, ai.routin.mytoken.core.alerts.AlertThresholds>(), alertThresholdStore.state.value)
        assertEquals(null, vm.state.value.errorMessage)
    }

    @Test
    fun failedDeleteReportsErrorAndKeepsOrderThresholdAndRow() = runTest(dispatcher) {
        val target = credential("1", "A")
        repository.credentials.value = listOf(target)
        repository.deleteError = ai.routin.mytoken.domain.model.AppError.Storage("corrupted secret")
        orderStore.orderState.value = listOf(target.id.toString())
        orderStore.pinnedState.value = setOf(target.id.toString())
        alertThresholdStore.setOverride(target.id, ai.routin.mytoken.core.alerts.AlertThresholds(70, 90))
        val vm = CredentialListViewModel(repository, orderStore, alertThresholdStore)
        advanceUntilIdle()

        vm.requestDelete(target)
        vm.confirmDelete()
        advanceUntilIdle()

        assertEquals("删除失败，请重试", vm.state.value.errorMessage)
        assertEquals(listOf(target.id), vm.state.value.items.map { it.id })
        assertEquals(listOf(target.id.toString()), orderStore.orderState.value)
        assertEquals(setOf(target.id.toString()), orderStore.pinnedState.value)
        assertTrue(alertThresholdStore.state.value.containsKey(target.id))

        // 后续成功操作会清空错误提示。
        repository.deleteError = null
        vm.requestDelete(target)
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(null, vm.state.value.errorMessage)
        assertTrue(vm.state.value.items.isEmpty())
    }

    @Test
    fun failedToggleAndSortSurfaceErrorMessage() = runTest(dispatcher) {
        val a = credential("1", "A"); val b = credential("2", "B")
        repository.credentials.value = listOf(a, b)
        repository.secrets.value = mapOf(a.id to ai.routin.mytoken.domain.model.CredentialSecret.BearerToken("plan-test"))
        repository.saveError = ai.routin.mytoken.domain.model.AppError.Storage("simulated save failure")
        orderStore.saveOrderError = IllegalStateException("disk full")
        val vm = CredentialListViewModel(repository, orderStore, alertThresholdStore)
        advanceUntilIdle()

        vm.toggleEnabled(a)
        advanceUntilIdle()
        assertEquals("保存失败，请重试", vm.state.value.errorMessage)

        vm.move(0, 1)
        advanceUntilIdle()
        assertEquals("排序保存失败，请重试", vm.state.value.errorMessage)
    }
}
