package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.usage.RefreshCredentialsUseCase
import ai.routin.mytoken.domain.usage.UsageProvider
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Covers home drag-reorder persistence: the whole rendered order is written so
 * credentials imported by server sync (absent from the stored order) become
 * part of it, and the home list follows the persisted order.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelReorderTest {
    private val dispatcher = StandardTestDispatcher()
    private val now = Instant.parse("2026-09-07T12:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private lateinit var repository: FakeHomeCredentialRepository
    private lateinit var orderStore: FakeHomeCredentialOrderStore
    private val providers = mutableMapOf<ProviderId, UsageProvider>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = FakeHomeCredentialRepository()
        orderStore = FakeHomeCredentialOrderStore()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun credential(name: String, provider: ProviderId = ProviderId.Routin) = Credential(
        id = UUID.randomUUID(),
        providerId = provider,
        credentialKind = CredentialKind.ApiKey,
        name = name,
        isEnabled = true,
        sortOrder = 0,
    )

    private fun addCredential(credential: Credential) {
        repository.credentials[credential.id] = credential
        repository.secrets[credential.id] = CredentialSecret.ApiKey("test-key")
        repository.emit()
    }

    private fun viewModel(
        onCredentialOrderChange: suspend (List<String>) -> Unit = orderStore::saveOrder,
    ) = HomeViewModel(
        repository = repository,
        refreshUseCase = RefreshCredentialsUseCase(repository, providers, clock),
        credentialOrderIds = orderStore.order,
        onCredentialOrderChange = onCredentialOrderChange,
        clock = clock,
        refreshOnStart = false,
        nowTickIntervalMillis = null,
    )

    private fun HomeViewModel.names() = state.value.cards.map { it.credential.name }

    @Test
    fun `reorder down persists the full id order`() = runTest {
        val a = credential("A")
        val b = credential("B")
        val c = credential("C")
        addCredential(a)
        addCredential(b)
        addCredential(c)
        orderStore.order.value = listOf(a.id.toString(), b.id.toString(), c.id.toString())
        val vm = viewModel()
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()
        assertEquals(listOf("A", "B", "C"), vm.names())

        vm.reorderCredentials(fromIndex = 0, toIndex = 2)
        advanceUntilIdle()

        val expected = listOf(b.id.toString(), c.id.toString(), a.id.toString())
        assertEquals(listOf(expected), orderStore.savedOrders)
        assertEquals(listOf("B", "C", "A"), vm.names())
    }

    @Test
    fun `reorder up persists the full id order`() = runTest {
        val a = credential("A")
        val b = credential("B")
        val c = credential("C")
        addCredential(a)
        addCredential(b)
        addCredential(c)
        orderStore.order.value = listOf(a.id.toString(), b.id.toString(), c.id.toString())
        val vm = viewModel()
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()

        vm.reorderCredentials(fromIndex = 2, toIndex = 0)
        advanceUntilIdle()

        val expected = listOf(c.id.toString(), a.id.toString(), b.id.toString())
        assertEquals(listOf(expected), orderStore.savedOrders)
        assertEquals(listOf("C", "A", "B"), vm.names())
    }

    @Test
    fun `dragging a synced new credential writes it into the stored order`() = runTest {
        val a = credential("A")
        val b = credential("B")
        val synced = credential("Synced")
        addCredential(a)
        addCredential(b)
        addCredential(synced)
        // Server sync imported "Synced" after the stored order was saved: it
        // renders at the end through the remainder rule and is absent from order.
        orderStore.order.value = listOf(a.id.toString(), b.id.toString())
        val vm = viewModel()
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()
        assertEquals(listOf("A", "B", "Synced"), vm.names())

        vm.reorderCredentials(fromIndex = 2, toIndex = 0)
        advanceUntilIdle()

        val expected = listOf(synced.id.toString(), a.id.toString(), b.id.toString())
        assertEquals(listOf(expected), orderStore.savedOrders)
        assertEquals(listOf("Synced", "A", "B"), vm.names())
    }

    @Test
    fun `invalid reorder indices do not write`() = runTest {
        val a = credential("A")
        val b = credential("B")
        addCredential(a)
        addCredential(b)
        orderStore.order.value = listOf(a.id.toString(), b.id.toString())
        val vm = viewModel()
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()

        vm.reorderCredentials(0, 0)
        vm.reorderCredentials(-1, 1)
        vm.reorderCredentials(0, 2)
        vm.reorderCredentials(5, 0)
        advanceUntilIdle()

        assertTrue(orderStore.savedOrders.isEmpty())
        assertEquals(listOf("A", "B"), vm.names())
    }

    @Test
    fun `reorder applies optimistically before the save finishes`() = runTest {
        val a = credential("A")
        val b = credential("B")
        val c = credential("C")
        addCredential(a)
        addCredential(b)
        addCredential(c)
        orderStore.order.value = listOf(a.id.toString(), b.id.toString(), c.id.toString())
        val gate = CompletableDeferred<Unit>()
        val vm = viewModel(
            onCredentialOrderChange = { ids ->
                gate.await()
                orderStore.saveOrder(ids)
            },
        )
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()

        vm.reorderCredentials(fromIndex = 0, toIndex = 1)
        runCurrent()

        assertEquals(listOf("B", "A", "C"), vm.names())
        assertTrue(orderStore.savedOrders.isEmpty())

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(b.id.toString(), a.id.toString(), c.id.toString()), orderStore.savedOrders.single())
        assertEquals(listOf("B", "A", "C"), vm.names())
    }

    @Test
    fun `failed save clears the optimistic order`() = runTest {
        val a = credential("A")
        val b = credential("B")
        addCredential(a)
        addCredential(b)
        orderStore.order.value = listOf(a.id.toString(), b.id.toString())
        val vm = viewModel(onCredentialOrderChange = { throw IOException("disk full") })
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()

        vm.reorderCredentials(fromIndex = 0, toIndex = 1)
        advanceUntilIdle()

        assertTrue(orderStore.savedOrders.isEmpty())
        assertEquals(listOf("A", "B"), vm.names())
    }
}

/** In-memory order store mirroring the persisted order/saveOrder contract. */
class FakeHomeCredentialOrderStore {
    val order = MutableStateFlow<List<String>>(emptyList())
    val savedOrders = mutableListOf<List<String>>()

    suspend fun saveOrder(ids: List<String>) {
        savedOrders += ids
        order.value = ids
    }
}
