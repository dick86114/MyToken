package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialSecret
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerSyncViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: FakeServerSyncRepository
    private lateinit var store: FakeServerSyncSettingsStore

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = FakeServerSyncRepository()
        store = FakeServerSyncSettingsStore()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = ServerSyncViewModel(repository, store)

    private val addressA = ServerSyncAddress.parse("http://192.168.1.10:8080")
    private val addressB = ServerSyncAddress.parse("http://192.168.1.10:8081")

    @Test
    fun `empty store opens empty form and never auto connects`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAppear()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals("", state.address)
        assertEquals("", state.password)
        assertFalse(state.rememberPassword)
        assertNull(state.errorMessage)
        assertTrue(repository.fetchCalls.isEmpty())
    }

    @Test
    fun `saved address only prefills form without auto connecting`() = runTest(dispatcher) {
        store.lastAddress = ServerSyncAddress.parse("HTTP://Example.COM:80/")
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAppear()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals("http://example.com", state.address)
        assertEquals("", state.password)
        assertFalse(state.rememberPassword)
        assertTrue(repository.fetchCalls.isEmpty())
    }

    @Test
    fun `saved address and password auto connects once into preview`() = runTest(dispatcher) {
        store.lastAddress = ServerSyncAddress.parse("HTTP://Example.COM:80/")
        store.passwords["http://example.com"] = "saved-password"
        val serverCred = ServerSyncFixtures.credential(name = "服务端主力", secret = "sk-server-secret")
        repository.fetchHandler = { _, _, _ ->
            Result.success(ServerSyncBackup(1, listOf(serverCred)))
        }
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("http://example.com", vm.state.value.address)
        assertEquals("saved-password", vm.state.value.password)
        assertTrue(vm.state.value.rememberPassword)
        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)

        vm.onAppear()
        vm.onAppear()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.PREVIEW, state.phase)
        assertEquals("http://example.com", state.previewAddress)
        assertEquals(1, state.plan!!.items.size)
        assertEquals("服务端主力", state.plan!!.items.single().serverCredential.name)
        assertNull(state.errorMessage)
        assertEquals(1, repository.fetchCalls.size)
        assertEquals("http://example.com", repository.fetchCalls.single().address)
        assertEquals("saved-password", repository.fetchCalls.single().password)
        assertEquals("http://example.com", store.lastAddress?.canonicalString)
        assertEquals("saved-password", store.passwords["http://example.com"])
    }

    @Test
    fun `onAppear before restore completes still triggers auto connect once`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.passwords[addressA.canonicalString] = "saved-password"
        val vm = viewModel()
        vm.onAppear()
        advanceUntilIdle()

        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        assertEquals(1, repository.fetchCalls.size)
    }

    @Test
    fun `auto connect 401 clears saved password and remember toggle but keeps address`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.passwords[addressA.canonicalString] = "stale-password"
        repository.fetchHandler = { _, _, _ -> Result.failure(ServerSyncFailure.InvalidPassword) }
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAppear()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals("http://192.168.1.10:8080", state.address)
        assertEquals("", state.password)
        assertFalse(state.rememberPassword)
        assertEquals(ServerSyncFailure.InvalidPassword.userMessage, state.errorMessage)
        assertNull(store.passwords[addressA.canonicalString])
        assertEquals(addressA, store.lastAddress)
        assertEquals(1, repository.fetchCalls.size)

        // No automatic retry loop.
        vm.onAppear()
        advanceUntilIdle()
        assertEquals(1, repository.fetchCalls.size)
        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)
    }

    @Test
    fun `auto connect network errors keep address and password and do not loop`() = runTest(dispatcher) {
        for (failure in listOf(ServerSyncFailure.Unreachable, ServerSyncFailure.Timeout)) {
            store.lastAddress = addressA
            store.passwords[addressA.canonicalString] = "saved-password"
            repository.fetchCalls.clear()
            repository.fetchHandler = { _, _, _ -> Result.failure(failure) }
            val vm = viewModel()
            advanceUntilIdle()
            vm.onAppear()
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(ServerSyncPhase.FORM, state.phase)
            assertEquals("http://192.168.1.10:8080", state.address)
            assertEquals("saved-password", state.password)
            assertTrue(state.rememberPassword)
            assertEquals(failure.userMessage, state.errorMessage)
            assertEquals("saved-password", store.passwords[addressA.canonicalString])
            assertEquals(addressA, store.lastAddress)
            assertEquals(1, repository.fetchCalls.size)

            vm.onAppear()
            advanceUntilIdle()
            assertEquals(1, repository.fetchCalls.size)
        }
    }

    @Test
    fun `manual connect success stores canonical address and avoids saving password by default`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange("  HTTP://Example.COM:80/ ")
        vm.onPasswordChange("one-time-password")
        assertFalse(vm.state.value.rememberPassword)
        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)

        vm.startConnect()
        assertEquals(ServerSyncPhase.CONNECTING, vm.state.value.phase)
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.PREVIEW, state.phase)
        assertEquals("http://example.com", state.previewAddress)
        assertEquals("http://example.com", store.lastAddress?.canonicalString)
        assertNull(store.passwords["http://example.com"])
        assertEquals(1, repository.fetchCalls.size)
        assertEquals("http://example.com", repository.fetchCalls.single().address)
        assertEquals("one-time-password", repository.fetchCalls.single().password)
    }

    @Test
    fun `remember password saves only on success and toggling off removes it`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("typed-password")
        vm.onRememberPasswordChange(true)
        advanceUntilIdle()
        assertTrue(store.passwords.isEmpty())

        vm.startConnect()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        assertEquals("typed-password", store.passwords[addressA.canonicalString])

        vm.returnToForm()
        vm.onRememberPasswordChange(false)
        advanceUntilIdle()
        assertFalse(vm.state.value.rememberPassword)
        assertEquals(addressA, store.lastAddress)
        assertNull(store.passwords[addressA.canonicalString])

        // Next open only prefills address and does not auto connect.
        repository.fetchCalls.clear()
        val second = viewModel()
        advanceUntilIdle()
        second.onAppear()
        advanceUntilIdle()
        assertEquals("http://192.168.1.10:8080", second.state.value.address)
        assertEquals("", second.state.value.password)
        assertFalse(second.state.value.rememberPassword)
        assertTrue(repository.fetchCalls.isEmpty())
    }

    @Test
    fun `successful connect without remember removes previously saved password`() = runTest(dispatcher) {
        store.passwords[addressA.canonicalString] = "old-password"
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        advanceUntilIdle()
        // Saved password is loaded when the address becomes associated.
        assertEquals("old-password", vm.state.value.password)
        assertTrue(vm.state.value.rememberPassword)
        vm.onRememberPasswordChange(false)
        advanceUntilIdle()
        assertNull(store.passwords[addressA.canonicalString])
        vm.onPasswordChange("new-password")
        vm.startConnect()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        assertNull(store.passwords[addressA.canonicalString])
    }

    @Test
    fun `clearing address removes stored address and saved password`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.passwords[addressA.canonicalString] = "saved-password"
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("saved-password", vm.state.value.password)

        vm.onAddressChange("")
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals("", state.address)
        assertEquals("", state.password)
        assertFalse(state.rememberPassword)
        assertNull(store.lastAddress)
        assertNull(store.passwords[addressA.canonicalString])
        assertEquals(ServerSyncPhase.FORM, state.phase)
    }

    @Test
    fun `address change loads password stored for the new address and no auto connect`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.passwords[addressA.canonicalString] = "password-a"
        store.passwords[addressB.canonicalString] = "password-b"
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("password-a", vm.state.value.password)
        assertTrue(vm.state.value.rememberPassword)

        vm.onAddressChange(addressB.canonicalString)
        advanceUntilIdle()
        assertEquals("password-b", vm.state.value.password)
        assertTrue(vm.state.value.rememberPassword)
        assertTrue(repository.fetchCalls.isEmpty())

        val addressC = "http://192.168.1.10:8082"
        vm.onAddressChange(addressC)
        advanceUntilIdle()
        assertEquals("", vm.state.value.password)
        assertFalse(vm.state.value.rememberPassword)
        assertTrue(repository.fetchCalls.isEmpty())
    }

    @Test
    fun `return to form from preview keeps input and saved records while clearing preview`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.passwords[addressA.canonicalString] = "saved-password"
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAppear()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        assertNotNull(vm.state.value.plan)

        vm.returnToForm()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertNull(state.plan)
        assertEquals("", state.previewAddress)
        assertNull(state.errorMessage)
        assertEquals("http://192.168.1.10:8080", state.address)
        assertEquals("saved-password", state.password)
        assertTrue(state.rememberPassword)
        assertEquals(addressA, store.lastAddress)
        assertEquals("saved-password", store.passwords[addressA.canonicalString])
    }

    @Test
    fun `return to form during connect cancels stale result`() = runTest(dispatcher) {
        repository.fetchHandler = { _, _, _ ->
            delay(10_000)
            Result.success(ServerSyncBackup(1, listOf(ServerSyncFixtures.credential())))
        }
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("typed-password")
        vm.startConnect()
        assertEquals(ServerSyncPhase.CONNECTING, vm.state.value.phase)
        runCurrent()
        assertEquals(1, repository.fetchCalls.size)

        vm.returnToForm()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals("http://192.168.1.10:8080", state.address)
        assertEquals("typed-password", state.password)
        assertNull(state.plan)
        assertEquals(1, repository.fetchCalls.size)
        assertNull(store.lastAddress)
    }

    @Test
    fun `connecting reports progress messages in order`() = runTest(dispatcher) {
        repository.progressDelayMs = 100
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("pw")
        vm.startConnect()
        assertEquals(ServerSyncPhase.CONNECTING, vm.state.value.phase)
        assertEquals("正在连接服务端…", vm.state.value.connectingMessage)

        runCurrent()
        assertEquals(ServerSyncProgress.CheckingServer.message, vm.state.value.connectingMessage)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(ServerSyncProgress.SigningIn.message, vm.state.value.connectingMessage)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(ServerSyncProgress.DownloadingCredentials.message, vm.state.value.connectingMessage)

        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
    }

    @Test
    fun `invalid address or empty password fails inline without network call`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange("ftp://host")
        vm.onPasswordChange("pw")
        vm.startConnect()
        advanceUntilIdle()
        assertEquals(ServerSyncFailure.InvalidAddress.userMessage, vm.state.value.errorMessage)
        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)
        assertTrue(repository.fetchCalls.isEmpty())

        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("")
        vm.startConnect()
        advanceUntilIdle()
        assertEquals("请输入管理员密码", vm.state.value.errorMessage)
        assertTrue(repository.fetchCalls.isEmpty())
    }

    @Test
    fun `password change clears inline error only when non-empty`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.passwords[addressA.canonicalString] = "stale-password"
        repository.fetchHandler = { _, _, _ -> Result.failure(ServerSyncFailure.InvalidPassword) }
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAppear()
        advanceUntilIdle()
        assertNotNull(vm.state.value.errorMessage)

        vm.onPasswordChange("")
        assertEquals(ServerSyncFailure.InvalidPassword.userMessage, vm.state.value.errorMessage)
        vm.onPasswordChange("x")
        assertNull(vm.state.value.errorMessage)
    }

    @Test
    fun `connect failure does not overwrite saved address`() = runTest(dispatcher) {
        val oldAddress = ServerSyncAddress.parse("http://old.example.com")
        store.lastAddress = oldAddress
        repository.fetchHandler = { _, _, _ -> Result.failure(ServerSyncFailure.Unreachable) }
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("http://old.example.com", vm.state.value.address)

        vm.onAddressChange("http://new.example.com")
        advanceUntilIdle()
        vm.onPasswordChange("new-password")
        vm.startConnect()
        advanceUntilIdle()

        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)
        assertEquals("http://new.example.com", vm.state.value.address)
        assertEquals("new-password", vm.state.value.password)
        assertEquals("http://old.example.com", store.lastAddress?.canonicalString)
        assertEquals(ServerSyncFailure.Unreachable.userMessage, vm.state.value.errorMessage)
    }

    @Test
    fun `mode change rebuilds plan for selected mode`() = runTest(dispatcher) {
        val localId = UUID.randomUUID()
        val serverOnlyId = UUID.randomUUID()
        repository.localCredentials = listOf(
            ServerSyncFixtures.localCredential(id = localId, name = "本地独有", sortOrder = 0)
        )
        repository.fetchHandler = { _, _, _ ->
            Result.success(
                ServerSyncBackup(
                    1,
                    listOf(
                        ServerSyncFixtures.credential(
                            id = serverOnlyId,
                            name = "服务端",
                            secret = "sk",
                            sortOrder = 0,
                            providerId = ai.routin.mytoken.domain.model.ProviderId.Glm,
                        )
                    ),
                )
            )
        }
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("pw")
        vm.startConnect()
        advanceUntilIdle()
        assertEquals(ServerSyncMode.MERGE, vm.state.value.mode)
        assertEquals(ServerSyncMode.MERGE, vm.state.value.plan!!.mode)
        assertEquals(1, vm.state.value.plan!!.localOnly.size)

        vm.onModeChange(ServerSyncMode.OVERWRITE)
        assertNull("plan should be cleared while rebuilding", vm.state.value.plan)
        assertEquals(ServerSyncMode.OVERWRITE, vm.state.value.mode)
        advanceUntilIdle()

        val plan = vm.state.value.plan
        assertNotNull(plan)
        assertEquals(ServerSyncMode.OVERWRITE, plan!!.mode)
        assertEquals(1, plan.finalCounts.removed)
        assertEquals(ServerSyncMode.OVERWRITE, repository.buildPlanCalls.last().second)
        assertEquals(2, repository.buildPlanCalls.size)
    }

    @Test
    fun `apply success moves to completed and clears sensitive password`() = runTest(dispatcher) {
        repository.applyResult = ServerSyncApplyResult(added = 2, updated = 1, skipped = 1, removed = 0)
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("typed-password")
        vm.startConnect()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)

        vm.apply()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.COMPLETED, state.phase)
        assertEquals(ServerSyncApplyResult(2, 1, 1, 0), state.applyResult)
        assertEquals("", state.password)
        assertFalse(state.passwordVisible)
        assertNull(state.plan)
        assertEquals("服务器同步完成：新增 2，更新 1，跳过 1，删除 0。", state.applyResult!!.summaryText)
        assertEquals(1, repository.applyCalls.size)
        assertEquals(ServerSyncMode.MERGE, repository.applyCalls.single().mode)
    }

    @Test
    fun `apply failure stays in preview with inline error and keeps plan`() = runTest(dispatcher) {
        repository.applyError = AppError.Storage("injected")
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("pw")
        vm.startConnect()
        advanceUntilIdle()
        val planBefore = vm.state.value.plan
        assertNotNull(planBefore)

        vm.apply()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.PREVIEW, state.phase)
        assertFalse(state.isApplying)
        assertEquals("应用同步失败，未保存任何更改，请稍后重试", state.errorMessage)
        assertEquals(planBefore, state.plan)
        assertEquals(1, repository.applyCalls.size)
    }

    @Test
    fun `build plan failure after connect falls back to form with inline error`() = runTest(dispatcher) {
        repository.buildPlanError = AppError.Storage("cannot read")
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("pw")
        vm.startConnect()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertNotNull(state.errorMessage)
        assertNull(state.plan)
        assertEquals("http://192.168.1.10:8080", state.address)
    }

    @Test
    fun `cancel clears sensitive state and returns to form`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("pw")
        vm.startConnect()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)

        vm.cancel()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals("", state.password)
        assertNull(state.plan)
        assertEquals("", state.previewAddress)
        assertNull(state.applyResult)
    }

    @Test
    fun `plain http detection follows parsed address`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertFalse(vm.state.value.usesPlainHttp)
        vm.onAddressChange("http://192.168.1.10:8080")
        assertTrue(vm.state.value.usesPlainHttp)
        vm.onAddressChange("https://mytoken.example.com")
        assertFalse(vm.state.value.usesPlainHttp)
        vm.onAddressChange("not a url")
        assertFalse(vm.state.value.usesPlainHttp)
    }

    @Test
    fun `password visibility toggles`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertFalse(vm.state.value.passwordVisible)
        vm.togglePasswordVisibility()
        assertTrue(vm.state.value.passwordVisible)
        vm.togglePasswordVisibility()
        assertFalse(vm.state.value.passwordVisible)
    }

    @Test
    fun `username is trimmed passed to fetch and saved with address after success`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onUsernameChange("  Alice  ")
        vm.onPasswordChange("typed-password")
        vm.onRememberPasswordChange(true)
        vm.startConnect()
        advanceUntilIdle()

        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        val call = repository.fetchCalls.single()
        assertEquals(addressA.canonicalString, call.address)
        assertEquals("typed-password", call.password)
        assertEquals("Alice", call.username)
        assertEquals(addressA, store.lastAddress)
        assertEquals("Alice", store.lastUsernames[addressA.canonicalString])
        assertEquals(
            "typed-password",
            store.passwords[accountStorageKey(addressA, "Alice")],
        )
    }

    @Test
    fun `restores last username and password for that account and auto connects with username`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.lastUsernames[addressA.canonicalString] = "bob"
        store.passwords[accountStorageKey(addressA, "bob")] = "bob-password"
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("bob", vm.state.value.username)
        assertEquals("bob-password", vm.state.value.password)
        assertTrue(vm.state.value.rememberPassword)

        vm.onAppear()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        val call = repository.fetchCalls.single()
        assertEquals("bob", call.username)
        assertEquals("bob-password", call.password)
    }

    @Test
    fun `changing username loads saved password for the same address account without touching siblings`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.lastUsernames[addressA.canonicalString] = "alice"
        store.passwords[accountStorageKey(addressA, "alice")] = "alice-password"
        store.passwords[accountStorageKey(addressA, "bob")] = "bob-password"
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("alice", vm.state.value.username)
        assertEquals("alice-password", vm.state.value.password)

        vm.onUsernameChange("bob")
        advanceUntilIdle()
        assertEquals("bob", vm.state.value.username)
        assertEquals("bob-password", vm.state.value.password)
        assertTrue(vm.state.value.rememberPassword)
        assertTrue(repository.fetchCalls.isEmpty())

        vm.onUsernameChange("carol")
        advanceUntilIdle()
        assertEquals("carol", vm.state.value.username)
        assertEquals("", vm.state.value.password)
        assertFalse(vm.state.value.rememberPassword)

        // Switching back to an existing account is case-insensitive and keeps both saved passwords.
        vm.onUsernameChange(" ALICE ")
        advanceUntilIdle()
        assertEquals("alice-password", vm.state.value.password)
        assertTrue(vm.state.value.rememberPassword)
        assertEquals("alice-password", store.passwords[accountStorageKey(addressA, "alice")])
        assertEquals("bob-password", store.passwords[accountStorageKey(addressA, "bob")])
    }

    @Test
    fun `changing address restores last username saved for that address`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.lastUsernames[addressA.canonicalString] = "alice"
        store.passwords[accountStorageKey(addressA, "alice")] = "alice-password"
        store.lastUsernames[addressB.canonicalString] = "bob"
        store.passwords[accountStorageKey(addressB, "bob")] = "bob-password"
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("alice", vm.state.value.username)
        assertEquals("alice-password", vm.state.value.password)

        vm.onAddressChange(addressB.canonicalString)
        advanceUntilIdle()
        assertEquals("bob", vm.state.value.username)
        assertEquals("bob-password", vm.state.value.password)
        assertTrue(vm.state.value.rememberPassword)

        val addressC = "http://192.168.1.10:8082"
        vm.onAddressChange(addressC)
        advanceUntilIdle()
        assertEquals("", vm.state.value.username)
        assertEquals("", vm.state.value.password)
        assertFalse(vm.state.value.rememberPassword)
        assertTrue(repository.fetchCalls.isEmpty())
    }

    @Test
    fun `remember off removes only the current account password on next success`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.lastUsernames[addressA.canonicalString] = "alice"
        store.passwords[accountStorageKey(addressA, "alice")] = "old-alice"
        store.passwords[accountStorageKey(addressA, "bob")] = "keep-bob"
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("old-alice", vm.state.value.password)

        vm.onRememberPasswordChange(false)
        advanceUntilIdle()
        assertNull(store.passwords[accountStorageKey(addressA, "alice")])
        assertEquals("keep-bob", store.passwords[accountStorageKey(addressA, "bob")])

        vm.onPasswordChange("new-alice")
        vm.startConnect()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        assertNull(store.passwords[accountStorageKey(addressA, "alice")])
        assertEquals("keep-bob", store.passwords[accountStorageKey(addressA, "bob")])
        assertEquals("alice", store.lastUsernames[addressA.canonicalString])
        assertEquals("new-alice", repository.fetchCalls.single().password)
        assertEquals("alice", repository.fetchCalls.single().username)
    }

    @Test
    fun `clearing address clears username and current account password`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.lastUsernames[addressA.canonicalString] = "alice"
        store.passwords[accountStorageKey(addressA, "alice")] = "alice-password"
        store.passwords[accountStorageKey(addressA, "bob")] = "bob-password"
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("alice", vm.state.value.username)

        vm.onAddressChange("")
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals("", state.address)
        assertEquals("", state.username)
        assertEquals("", state.password)
        assertFalse(state.rememberPassword)
        assertNull(store.lastAddress)
        assertNull(store.lastUsernames[addressA.canonicalString])
        assertNull(store.passwords[accountStorageKey(addressA, "alice")])
        assertEquals("bob-password", store.passwords[accountStorageKey(addressA, "bob")])
    }

    @Test
    fun `auto connect 401 clears only the current account saved password`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.lastUsernames[addressA.canonicalString] = "alice"
        store.passwords[accountStorageKey(addressA, "alice")] = "stale-password"
        store.passwords[accountStorageKey(addressA, "bob")] = "bob-password"
        repository.fetchHandler = { _, _, _ -> Result.failure(ServerSyncFailure.InvalidPassword) }
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAppear()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals(addressA.canonicalString, state.address)
        assertEquals("alice", state.username)
        assertEquals("", state.password)
        assertFalse(state.rememberPassword)
        assertEquals(ServerSyncFailure.InvalidPassword.userMessage, state.errorMessage)
        assertNull(store.passwords[accountStorageKey(addressA, "alice")])
        assertEquals("bob-password", store.passwords[accountStorageKey(addressA, "bob")])
        assertEquals(addressA, store.lastAddress)
        assertEquals("alice", store.lastUsernames[addressA.canonicalString])
        assertEquals(1, repository.fetchCalls.size)
        assertEquals("alice", repository.fetchCalls.single().username)
    }

    @Test
    fun `username required failure shows multi account prompt and keeps password`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.passwords[accountStorageKey(addressA, "")] = "saved-password"
        repository.fetchHandler = { _, _, _ -> Result.failure(ServerSyncFailure.UsernameRequired) }
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAppear()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals("服务端已启用多账号，请填写用户名", state.errorMessage)
        assertEquals("saved-password", state.password)
        assertTrue(state.rememberPassword)
        assertEquals("saved-password", store.passwords[accountStorageKey(addressA, "")])
        assertEquals(1, repository.fetchCalls.size)

        // Entering a username clears the inline prompt and loads that account's saved password.
        vm.onUsernameChange("alice")
        advanceUntilIdle()
        assertNull(vm.state.value.errorMessage)
        assertEquals("", vm.state.value.password)
        assertFalse(vm.state.value.rememberPassword)
    }

    @Test
    fun `account disabled failure shows disabled prompt inline`() = runTest(dispatcher) {
        repository.fetchHandler = { _, _, _ -> Result.failure(ServerSyncFailure.AccountDisabled) }
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onUsernameChange("alice")
        vm.onPasswordChange("pw")
        vm.startConnect()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals(ServerSyncFailure.AccountDisabled.userMessage, state.errorMessage)
        assertTrue(state.errorMessage!!.contains("禁用"))
        assertEquals("alice", state.username)
    }
}

private data class FetchCall(val address: String, val password: String, val username: String = "")

private class FakeServerSyncRepository : ServerSyncRepository {
    var localCredentials: List<Credential> = emptyList()
    var localSecrets: Map<UUID, CredentialSecret> = emptyMap()
    var fetchHandler: suspend (ServerSyncAddress, String, (ServerSyncProgress) -> Unit) -> Result<ServerSyncBackup> =
        { _, _, _ ->
            Result.success(
                ServerSyncBackup(
                    schemaVersion = 1,
                    credentials = listOf(ServerSyncFixtures.credential()),
                )
            )
        }
    val fetchCalls = mutableListOf<FetchCall>()
    val buildPlanCalls = mutableListOf<Pair<List<ServerSyncCredential>, ServerSyncMode>>()
    val applyCalls = mutableListOf<ServerSyncPlan>()
    var buildPlanError: Throwable? = null
    var applyError: Throwable? = null
    var applyResult = ServerSyncApplyResult(added = 1, updated = 0, skipped = 0, removed = 0)
    var progressSteps: List<ServerSyncProgress> = listOf(
        ServerSyncProgress.CheckingServer,
        ServerSyncProgress.SigningIn,
        ServerSyncProgress.DownloadingCredentials,
    )
    var progressDelayMs: Long = 0

    override suspend fun fetchBackup(
        address: ServerSyncAddress,
        password: String,
        username: String,
        onProgress: (ServerSyncProgress) -> Unit,
    ): Result<ServerSyncBackup> {
        fetchCalls.add(FetchCall(address.canonicalString, password, username))
        for (step in progressSteps) {
            onProgress(step)
            if (progressDelayMs > 0) delay(progressDelayMs)
        }
        return fetchHandler(address, password, onProgress)
    }

    override suspend fun buildPlan(
        serverCredentials: List<ServerSyncCredential>,
        mode: ServerSyncMode,
    ): Result<ServerSyncPlan> {
        buildPlanCalls.add(serverCredentials to mode)
        buildPlanError?.let { return Result.failure(it) }
        return Result.success(
            ServerSyncPlanner.makePlan(localCredentials, serverCredentials, mode) { id ->
                localSecrets[id]
            }
        )
    }

    override suspend fun apply(plan: ServerSyncPlan): Result<ServerSyncApplyResult> {
        applyCalls.add(plan)
        applyError?.let { return Result.failure(it) }
        return Result.success(applyResult)
    }

    var localCredentialsForPush: List<ServerSyncLocalCredential> = listOf(
        ServerSyncLocalCredential(
            credential = ServerSyncFixtures.localCredential(),
            secret = CredentialSecret.ApiKey("sk-test-secret"),
        )
    )
    var loadLocalError: Throwable? = null
    var loadLocalCalls = 0
    val preparePushCalls = mutableListOf<PreparePushCall>()
    var preparePushError: Throwable? = null
    var preparePushProgressSteps: List<ServerSyncProgress> = listOf(
        ServerSyncProgress.CheckingServer,
        ServerSyncProgress.SigningIn,
        ServerSyncProgress.DownloadingCredentials,
        ServerSyncProgress.PreparingPush,
    )
    var preparePushProgressDelayMs: Long = 0
    var pushPreparationFactory: (
        ServerSyncAddress,
        List<ServerSyncLocalCredential>,
    ) -> ServerSyncPushPreparation = { address, locals ->
        val previewItems = locals.mapIndexed { index, local ->
            ServerSyncImportItem(
                id = local.credential.id,
                name = local.credential.name,
                providerId = local.credential.providerId.rawValue,
                credentialKind = local.credential.credentialKind.rawValue,
                keySuffix = "cret",
                sortOrder = index,
                enabled = local.credential.isEnabled,
            )
        }
        ServerSyncPushPreparation(
            address = address,
            serverCredentials = emptyList(),
            duplicates = emptyList(),
            uploadCredentialIDs = locals.map { it.credential.id },
            serverPreview = ServerSyncImportPreview(
                dryRun = true,
                mode = ServerSyncMode.MERGE.wireValue,
                added = previewItems,
            ),
            uploadDocumentData = byteArrayOf(),
            sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
        )
    }
    val applyPushCalls = mutableListOf<Pair<ServerSyncPushPreparation, ServerSyncMode>>()
    var applyPushError: Throwable? = null
    var applyPushHandler: suspend (ServerSyncPushPreparation, ServerSyncMode) -> Result<ServerSyncImportPreview> =
        { _, mode ->
            Result.success(
                ServerSyncImportPreview(dryRun = false, mode = mode.wireValue)
            )
        }

    override suspend fun loadLocalCredentialsForPush(): Result<List<ServerSyncLocalCredential>> {
        loadLocalCalls += 1
        loadLocalError?.let { return Result.failure(it) }
        return Result.success(localCredentialsForPush)
    }

    override suspend fun preparePush(
        address: ServerSyncAddress,
        password: String,
        localCredentials: List<ServerSyncLocalCredential>,
        username: String,
        onProgress: (ServerSyncProgress) -> Unit,
    ): Result<ServerSyncPushPreparation> {
        preparePushCalls.add(
            PreparePushCall(
                address.canonicalString,
                password,
                username,
                localCredentials.map { it.credential.id },
            )
        )
        for (step in preparePushProgressSteps) {
            onProgress(step)
            if (preparePushProgressDelayMs > 0) delay(preparePushProgressDelayMs)
        }
        preparePushError?.let { return Result.failure(it) }
        return Result.success(pushPreparationFactory(address, localCredentials))
    }

    override suspend fun applyPush(
        preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode,
    ): Result<ServerSyncImportPreview> {
        applyPushCalls.add(preparation to mode)
        applyPushError?.let { return Result.failure(it) }
        return applyPushHandler(preparation, mode)
    }
}

private data class PreparePushCall(
    val address: String,
    val password: String,
    val username: String = "",
    val credentialIds: List<UUID>,
)

private fun accountStorageKey(address: ServerSyncAddress, username: String = ""): String {
    val normalized = username.trim().lowercase(Locale.ROOT)
    return if (normalized.isEmpty()) address.canonicalString else "${address.canonicalString}|$normalized"
}

private class FakeServerSyncSettingsStore : ServerSyncSettingsStore {
    var lastAddress: ServerSyncAddress? = null
    val lastUsernames = LinkedHashMap<String, String>()
    val passwords = LinkedHashMap<String, String>()

    override suspend fun readLastAddress(): ServerSyncAddress? = lastAddress

    override suspend fun saveLastAddress(address: ServerSyncAddress) {
        lastAddress = address
    }

    override suspend fun removeLastAddress() {
        lastAddress = null
    }

    override suspend fun readLastUsername(address: ServerSyncAddress): String? =
        lastUsernames[address.canonicalString]?.takeIf { it.isNotBlank() }

    override suspend fun saveLastUsername(address: ServerSyncAddress, username: String) {
        val trimmed = username.trim()
        if (trimmed.isEmpty()) {
            lastUsernames.remove(address.canonicalString)
        } else {
            lastUsernames[address.canonicalString] = trimmed
        }
    }

    override suspend fun removeLastUsername(address: ServerSyncAddress) {
        lastUsernames.remove(address.canonicalString)
    }

    override suspend fun readPassword(address: ServerSyncAddress, username: String): String? =
        passwords[accountStorageKey(address, username)]

    override suspend fun savePassword(address: ServerSyncAddress, username: String, password: String) {
        val key = accountStorageKey(address, username)
        if (password.isEmpty()) {
            passwords.remove(key)
        } else {
            passwords[key] = password
        }
    }

    override suspend fun removePassword(address: ServerSyncAddress, username: String) {
        passwords.remove(accountStorageKey(address, username))
    }
}
