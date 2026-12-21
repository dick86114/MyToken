package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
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
class ServerSyncPushViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: PushFakeRepository
    private lateinit var store: PushFakeSettingsStore

    private val addressA = ServerSyncAddress.parse("http://192.168.1.10:8080")
    private val localId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val serverOnlyId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val duplicateLocalId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val duplicateSourceId = UUID.fromString("44444444-4444-4444-8444-444444444444")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = PushFakeRepository()
        repository.localCredentials = listOf(localCredential())
        store = PushFakeSettingsStore()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = ServerSyncViewModel(repository, store)

    private fun localCredential(id: UUID = localId, name: String = "本机凭证"): ServerSyncLocalCredential =
        ServerSyncLocalCredential(
            credential = Credential(
                id = id,
                providerId = ProviderId.DeepSeek,
                credentialKind = ai.routin.mytoken.domain.model.CredentialKind.ApiKey,
                name = name,
            ),
            secret = CredentialSecret.ApiKey("sk-test-secret"),
        )

    private fun previewItem(
        id: UUID = localId,
        name: String = "本机新增",
        providerId: String = "deepseek",
        sortOrder: Int = 0,
    ): ServerSyncImportItem = ServerSyncImportItem(
        id = id,
        name = name,
        providerId = providerId,
        credentialKind = "apiKey",
        keySuffix = "cret",
        sortOrder = sortOrder,
        enabled = true,
    )

    private fun preparation(
        address: ServerSyncAddress,
        uploadIDs: List<UUID> = listOf(localId),
        duplicates: List<ServerSyncPushDuplicate> = emptyList(),
        added: List<ServerSyncImportItem> = listOf(previewItem()),
        serverCredentials: List<ServerSyncSavedCredential> = listOf(
            ServerSyncSavedCredential(localId, "服务端旧名", "deepseek", "apiKey", "cret"),
            ServerSyncSavedCredential(serverOnlyId, "服务端独有", "deepseek", "apiKey", "cret"),
        ),
    ): ServerSyncPushPreparation = ServerSyncPushPreparation(
        address = address,
        serverCredentials = serverCredentials,
        duplicates = duplicates,
        uploadCredentialIDs = uploadIDs,
        serverPreview = ServerSyncImportPreview(
            dryRun = true,
            mode = "merge",
            added = added,
        ),
        uploadDocumentData = "{}".toByteArray(),
        sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
    )

    private fun connectPush(
        vm: ServerSyncViewModel,
        password: String = "typed-password",
        remember: Boolean = false,
    ) {
        vm.onDirectionChange(ServerSyncDirection.PUSH)
        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange(password)
        if (remember) vm.onRememberPasswordChange(true)
        vm.startConnect()
    }

    @Test
    fun `direction defaults to pull and switching resets to form keeping input without auto connect before appear`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(ServerSyncDirection.PULL, vm.state.value.direction)

        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("typed-password")
        vm.onRememberPasswordChange(true)
        vm.onDirectionChange(ServerSyncDirection.PUSH)
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncDirection.PUSH, state.direction)
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals(ServerSyncMode.MERGE, state.mode)
        assertEquals(addressA.canonicalString, state.address)
        assertEquals("typed-password", state.password)
        assertTrue(state.rememberPassword)
        assertNull(state.plan)
        assertNull(state.pushPlan)
        assertNull(state.errorMessage)
        assertEquals(0, repository.loadLocalCalls)
        assertTrue(repository.preparePushCalls.isEmpty())
        assertNull(store.lastAddress)

        vm.onDirectionChange(ServerSyncDirection.PULL)
        advanceUntilIdle()
        assertEquals(ServerSyncDirection.PULL, vm.state.value.direction)
        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)
        assertEquals("typed-password", vm.state.value.password)
    }

    @Test
    fun `push connect loads local credentials prepares preview and saves address and password`() = runTest(dispatcher) {
        repository.localCredentials = listOf(localCredential())
        val vm = viewModel()
        advanceUntilIdle()
        connectPush(vm, password = "typed-password", remember = true)
        assertEquals(ServerSyncPhase.CONNECTING, vm.state.value.phase)
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.PREVIEW, state.phase)
        assertEquals(ServerSyncDirection.PUSH, state.direction)
        assertEquals(addressA.canonicalString, state.previewAddress)
        assertNull(state.plan)
        assertNotNull(state.pushPlan)
        assertEquals(1, state.pushPlan!!.rows.size)
        assertNull(state.errorMessage)
        assertEquals(1, repository.loadLocalCalls)
        val call = repository.preparePushCalls.single()
        assertEquals(addressA.canonicalString, call.address)
        assertEquals("typed-password", call.password)
        assertEquals(listOf(localId), call.credentialIds)
        assertEquals(addressA, store.lastAddress)
        assertEquals("typed-password", store.passwords[addressA.canonicalString])
    }

    @Test
    fun `push connecting reports progress messages in order`() = runTest(dispatcher) {
        repository.progressDelayMs = 100
        val vm = viewModel()
        advanceUntilIdle()
        connectPush(vm)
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
        advanceTimeBy(100)
        runCurrent()
        assertEquals(ServerSyncProgress.PreparingPush.message, vm.state.value.connectingMessage)
        assertEquals("正在生成推送预览…", ServerSyncProgress.PreparingPush.message)

        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
    }

    @Test
    fun `push connect with no local credentials fails inline without network call`() = runTest(dispatcher) {
        repository.localCredentials = emptyList()
        val vm = viewModel()
        advanceUntilIdle()
        connectPush(vm)
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals("本机没有可推送的凭证，请先添加凭证后再试", state.errorMessage)
        assertEquals(1, repository.loadLocalCalls)
        assertTrue(repository.preparePushCalls.isEmpty())
        assertNull(store.lastAddress)
    }

    @Test
    fun `push connect local credential read failure fails inline`() = runTest(dispatcher) {
        repository.loadLocalError = AppError.Storage("boom")
        val vm = viewModel()
        advanceUntilIdle()
        connectPush(vm)
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals("读取本机凭证失败，请稍后重试", state.errorMessage)
        assertTrue(repository.preparePushCalls.isEmpty())
    }

    @Test
    fun `push saved password auto connects after appear and 401 clears saved password`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.passwords[addressA.canonicalString] = "saved-password"
        repository.preparePushError = ServerSyncFailure.InvalidPassword
        val vm = viewModel()
        advanceUntilIdle()
        vm.onDirectionChange(ServerSyncDirection.PUSH)
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)
        assertTrue(repository.preparePushCalls.isEmpty())

        vm.onAppear()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals(addressA.canonicalString, state.address)
        assertEquals("", state.password)
        assertFalse(state.rememberPassword)
        assertEquals(ServerSyncFailure.InvalidPassword.userMessage, state.errorMessage)
        assertEquals(1, repository.preparePushCalls.size)
        assertEquals("saved-password", repository.preparePushCalls.single().password)
        assertNull(store.passwords[addressA.canonicalString])
        assertEquals(addressA, store.lastAddress)

        vm.onAppear()
        advanceUntilIdle()
        assertEquals(1, repository.preparePushCalls.size)
        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)
    }

    @Test
    fun `push auto connect network errors keep address and password and do not loop`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.passwords[addressA.canonicalString] = "saved-password"
        repository.preparePushError = ServerSyncFailure.Unreachable
        val vm = viewModel()
        advanceUntilIdle()
        vm.onDirectionChange(ServerSyncDirection.PUSH)
        vm.onAppear()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals(addressA.canonicalString, state.address)
        assertEquals("saved-password", state.password)
        assertTrue(state.rememberPassword)
        assertEquals(ServerSyncFailure.Unreachable.userMessage, state.errorMessage)
        assertEquals(1, repository.preparePushCalls.size)
        assertEquals("saved-password", store.passwords[addressA.canonicalString])

        vm.onAppear()
        advanceUntilIdle()
        assertEquals(1, repository.preparePushCalls.size)
    }

    @Test
    fun `switching direction after appear with remembered password auto connects push`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.passwords[addressA.canonicalString] = "saved-password"
        repository.fetchHandler = { _, _, _ -> Result.failure(ServerSyncFailure.Unreachable) }
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAppear()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)
        assertEquals("saved-password", vm.state.value.password)
        assertEquals(1, repository.fetchCalls.size)

        vm.onDirectionChange(ServerSyncDirection.PUSH)
        advanceUntilIdle()

        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        assertEquals(ServerSyncDirection.PUSH, vm.state.value.direction)
        assertEquals(1, repository.preparePushCalls.size)
        assertEquals("saved-password", repository.preparePushCalls.single().password)
    }

    @Test
    fun `switching direction after appear without remember password does not auto connect`() = runTest(dispatcher) {
        store.lastAddress = addressA
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAppear()
        advanceUntilIdle()
        vm.onPasswordChange("typed-password")
        vm.onDirectionChange(ServerSyncDirection.PUSH)
        advanceUntilIdle()

        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)
        assertTrue(repository.preparePushCalls.isEmpty())
    }

    @Test
    fun `push mode change rebuilds plan locally without network`() = runTest(dispatcher) {
        repository.localCredentials = listOf(localCredential())
        repository.preparationFactory = { address, _ ->
            preparation(
                address = address,
                duplicates = listOf(
                    ServerSyncPushDuplicate(
                        localID = duplicateLocalId,
                        name = "本机重复",
                        providerId = ProviderId.Glm,
                        keySuffix = "cret",
                        existingServerID = duplicateSourceId,
                        existingServerName = "服务端已有",
                    )
                ),
            )
        }
        val vm = viewModel()
        advanceUntilIdle()
        connectPush(vm)
        advanceUntilIdle()

        val mergePlan = vm.state.value.pushPlan!!
        assertEquals(ServerSyncMode.MERGE, mergePlan.mode)
        assertEquals(1, mergePlan.counts.serverOnly)
        assertEquals(0, mergePlan.counts.removed)
        assertEquals(3, mergePlan.counts.resultingServerTotal)

        vm.onModeChange(ServerSyncMode.OVERWRITE)

        val overwriteState = vm.state.value
        assertEquals(ServerSyncMode.OVERWRITE, overwriteState.mode)
        val overwritePlan = overwriteState.pushPlan
        assertNotNull(overwritePlan)
        assertEquals(ServerSyncMode.OVERWRITE, overwritePlan!!.mode)
        assertEquals(1, overwritePlan.counts.serverOnly)
        assertEquals(1, overwritePlan.counts.removed)
        assertEquals(1, overwritePlan.counts.resultingServerTotal)
        assertEquals(1, repository.preparePushCalls.size)
        assertTrue(repository.applyPushCalls.isEmpty())

        vm.onModeChange(ServerSyncMode.MERGE)
        assertEquals(ServerSyncMode.MERGE, vm.state.value.pushPlan!!.mode)
        assertEquals(0, vm.state.value.pushPlan!!.counts.removed)
    }

    @Test
    fun `push apply success completes with summary and clears password`() = runTest(dispatcher) {
        repository.localCredentials = listOf(localCredential())
        repository.preparationFactory = { address, _ ->
            preparation(
                address = address,
                duplicates = listOf(
                    ServerSyncPushDuplicate(
                        localID = duplicateLocalId,
                        name = "本机重复",
                        providerId = ProviderId.Glm,
                        keySuffix = "cret",
                        existingServerID = duplicateSourceId,
                        existingServerName = "服务端已有",
                    )
                ),
            )
        }
        repository.applyPushHandler = { _, mode ->
            Result.success(
                ServerSyncImportPreview(
                    dryRun = false,
                    mode = mode.wireValue,
                    added = listOf(previewItem()),
                    warnings = listOf("metadata warning"),
                )
            )
        }
        val vm = viewModel()
        advanceUntilIdle()
        connectPush(vm, password = "typed-password")
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)

        vm.apply()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.COMPLETED, state.phase)
        val result = state.pushApplyResult
        assertNotNull(result)
        assertEquals(ServerSyncMode.MERGE, result!!.mode)
        assertEquals(1, result.added)
        assertEquals(0, result.updated)
        assertEquals(0, result.skippedConflict)
        assertEquals(1, result.skippedDuplicate)
        assertEquals(0, result.removed)
        assertEquals(listOf("metadata warning"), result.warnings)
        assertEquals("推送到服务器完成：新增 1，更新 0，冲突跳过 0，重复跳过 1。", result.summaryText)
        assertEquals("", state.password)
        assertFalse(state.passwordVisible)
        assertNull(state.pushPlan)
        assertFalse(state.isApplying)
        assertEquals(1, repository.applyPushCalls.size)
        assertEquals(ServerSyncMode.MERGE, repository.applyPushCalls.single().second)
    }

    @Test
    fun `push overwrite apply reports removed server only credentials`() = runTest(dispatcher) {
        repository.localCredentials = listOf(localCredential())
        repository.preparationFactory = { address, _ -> preparation(address = address) }
        repository.applyPushHandler = { _, mode ->
            Result.success(
                ServerSyncImportPreview(
                    dryRun = false,
                    mode = mode.wireValue,
                    added = listOf(previewItem()),
                )
            )
        }
        val vm = viewModel()
        advanceUntilIdle()
        connectPush(vm)
        advanceUntilIdle()
        vm.onModeChange(ServerSyncMode.OVERWRITE)
        vm.apply()
        advanceUntilIdle()

        val result = vm.state.value.pushApplyResult!!
        assertEquals(ServerSyncMode.OVERWRITE, result.mode)
        assertEquals(1, result.removed)
        assertEquals(
            "推送到服务器完成：新增 1，更新 0，冲突跳过 0，重复跳过 0，删除服务端独有 1 条。",
            result.summaryText,
        )
        assertEquals(ServerSyncMode.OVERWRITE, repository.applyPushCalls.single().second)
    }

    @Test
    fun `push apply failure stays in preview with inline error and keeps plan`() = runTest(dispatcher) {
        repository.localCredentials = listOf(localCredential())
        repository.applyPushError = ServerSyncFailure.SessionExpired
        val vm = viewModel()
        advanceUntilIdle()
        connectPush(vm)
        advanceUntilIdle()
        val planBefore = vm.state.value.pushPlan
        assertNotNull(planBefore)

        vm.apply()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.PREVIEW, state.phase)
        assertFalse(state.isApplying)
        assertEquals(ServerSyncFailure.SessionExpired.userMessage, state.errorMessage)
        assertEquals(planBefore, state.pushPlan)
        assertEquals(1, repository.applyPushCalls.size)
    }

    @Test
    fun `push apply is a no-op when all local credentials are duplicates`() = runTest(dispatcher) {
        repository.localCredentials = listOf(localCredential(id = duplicateLocalId))
        repository.preparationFactory = { address, _ ->
            preparation(
                address = address,
                uploadIDs = emptyList(),
                added = emptyList(),
                duplicates = listOf(
                    ServerSyncPushDuplicate(
                        localID = duplicateLocalId,
                        name = "本机重复",
                        providerId = ProviderId.Glm,
                        keySuffix = "cret",
                        existingServerID = duplicateSourceId,
                        existingServerName = "服务端已有",
                    )
                ),
            )
        }
        val vm = viewModel()
        advanceUntilIdle()
        connectPush(vm)
        advanceUntilIdle()

        val plan = vm.state.value.pushPlan!!
        assertFalse(plan.canApply)
        vm.apply()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        assertTrue(repository.applyPushCalls.isEmpty())
    }

    @Test
    fun `returnToForm and cancel clear push preview state`() = runTest(dispatcher) {
        repository.localCredentials = listOf(localCredential())
        val vm = viewModel()
        advanceUntilIdle()
        connectPush(vm, password = "typed-password")
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)

        vm.returnToForm()
        val returned = vm.state.value
        assertEquals(ServerSyncPhase.FORM, returned.phase)
        assertNull(returned.pushPlan)
        assertNull(returned.pushApplyResult)
        assertNull(returned.plan)
        assertEquals("typed-password", returned.password)
        assertEquals(ServerSyncDirection.PUSH, returned.direction)

        vm.startConnect()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        vm.cancel()
        val cancelled = vm.state.value
        assertEquals(ServerSyncPhase.FORM, cancelled.phase)
        assertEquals("", cancelled.password)
        assertNull(cancelled.pushPlan)
        assertNull(cancelled.pushApplyResult)
        assertEquals(ServerSyncDirection.PUSH, cancelled.direction)
    }

    @Test
    fun `push connect forwards username saves last username and password per account`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onDirectionChange(ServerSyncDirection.PUSH)
        vm.onAddressChange(addressA.canonicalString)
        vm.onUsernameChange("  Alice  ")
        vm.onPasswordChange("typed-password")
        vm.onRememberPasswordChange(true)
        vm.startConnect()
        advanceUntilIdle()

        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        val call = repository.preparePushCalls.single()
        assertEquals(addressA.canonicalString, call.address)
        assertEquals("typed-password", call.password)
        assertEquals("Alice", call.username)
        assertEquals(addressA, store.lastAddress)
        assertEquals("Alice", store.lastUsernames[addressA.canonicalString])
        assertEquals(
            "typed-password",
            store.passwords[pushAccountStorageKey(addressA, "Alice")],
        )
    }

    @Test
    fun `push auto connect restores username and removes only that account password on 401`() = runTest(dispatcher) {
        store.lastAddress = addressA
        store.lastUsernames[addressA.canonicalString] = "alice"
        store.passwords[pushAccountStorageKey(addressA, "alice")] = "saved-password"
        store.passwords[pushAccountStorageKey(addressA, "bob")] = "bob-password"
        repository.preparePushError = ServerSyncFailure.InvalidPassword
        val vm = viewModel()
        advanceUntilIdle()
        vm.onDirectionChange(ServerSyncDirection.PUSH)
        vm.onAppear()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(ServerSyncPhase.FORM, state.phase)
        assertEquals(addressA.canonicalString, state.address)
        assertEquals("alice", state.username)
        assertEquals("", state.password)
        assertFalse(state.rememberPassword)
        assertEquals(1, repository.preparePushCalls.size)
        assertEquals("alice", repository.preparePushCalls.single().username)
        assertEquals("saved-password", repository.preparePushCalls.single().password)
        assertNull(store.passwords[pushAccountStorageKey(addressA, "alice")])
        assertEquals("bob-password", store.passwords[pushAccountStorageKey(addressA, "bob")])
        assertEquals("alice", store.lastUsernames[addressA.canonicalString])
    }

    @Test
    fun `direction switch from pull preview resets plans and switches back`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onAddressChange(addressA.canonicalString)
        vm.onPasswordChange("pw")
        vm.startConnect()
        advanceUntilIdle()
        assertEquals(ServerSyncPhase.PREVIEW, vm.state.value.phase)
        assertNotNull(vm.state.value.plan)

        vm.onDirectionChange(ServerSyncDirection.PUSH)
        val pushState = vm.state.value
        assertEquals(ServerSyncPhase.FORM, pushState.phase)
        assertEquals(ServerSyncDirection.PUSH, pushState.direction)
        assertEquals(ServerSyncMode.MERGE, pushState.mode)
        assertNull(pushState.plan)
        assertNull(pushState.pushPlan)

        vm.onDirectionChange(ServerSyncDirection.PULL)
        assertEquals(ServerSyncDirection.PULL, vm.state.value.direction)
        assertEquals(ServerSyncPhase.FORM, vm.state.value.phase)
    }
}

private data class PushPrepareCall(
    val address: String,
    val password: String,
    val credentialIds: List<UUID>,
    val username: String = "",
)

private class PushFakeRepository : ServerSyncRepository {
    var localCredentials: List<ServerSyncLocalCredential> = emptyList()
    var loadLocalError: Throwable? = null
    var loadLocalCalls = 0
    val preparePushCalls = mutableListOf<PushPrepareCall>()
    var preparePushError: Throwable? = null
    var progressSteps: List<ServerSyncProgress> = listOf(
        ServerSyncProgress.CheckingServer,
        ServerSyncProgress.SigningIn,
        ServerSyncProgress.DownloadingCredentials,
        ServerSyncProgress.PreparingPush,
    )
    var progressDelayMs: Long = 0
    var preparationFactory: (ServerSyncAddress, List<ServerSyncLocalCredential>) -> ServerSyncPushPreparation =
        { address, locals ->
            ServerSyncPushPreparation(
                address = address,
                serverCredentials = emptyList(),
                duplicates = emptyList(),
                uploadCredentialIDs = locals.map { it.credential.id },
                serverPreview = ServerSyncImportPreview(
                    dryRun = true,
                    mode = ServerSyncMode.MERGE.wireValue,
                    added = locals.mapIndexed { index, local ->
                        ServerSyncImportItem(
                            id = local.credential.id,
                            name = local.credential.name,
                            providerId = local.credential.providerId.rawValue,
                            credentialKind = local.credential.credentialKind.rawValue,
                            keySuffix = "cret",
                            sortOrder = index,
                            enabled = local.credential.isEnabled,
                        )
                    },
                ),
                uploadDocumentData = "{}".toByteArray(),
                sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
            )
        }
    val applyPushCalls = mutableListOf<Pair<ServerSyncPushPreparation, ServerSyncMode>>()
    var applyPushError: Throwable? = null
    var applyPushHandler: suspend (ServerSyncPushPreparation, ServerSyncMode) -> Result<ServerSyncImportPreview> =
        { _, mode -> Result.success(ServerSyncImportPreview(dryRun = false, mode = mode.wireValue)) }

    val fetchCalls = mutableListOf<Pair<String, String>>()
    var fetchHandler: suspend (ServerSyncAddress, String, (ServerSyncProgress) -> Unit) -> Result<ServerSyncBackup> =
        { _, _, _ ->
            Result.success(
                ServerSyncBackup(
                    schemaVersion = 1,
                    credentials = listOf(ServerSyncFixtures.credential()),
                )
            )
        }

    override suspend fun fetchBackup(
        address: ServerSyncAddress,
        password: String,
        username: String,
        onProgress: (ServerSyncProgress) -> Unit,
    ): Result<ServerSyncBackup> {
        fetchCalls.add(address.canonicalString to password)
        return fetchHandler(address, password, onProgress)
    }

    override suspend fun buildPlan(
        serverCredentials: List<ServerSyncCredential>,
        mode: ServerSyncMode,
    ): Result<ServerSyncPlan> = Result.success(
        ServerSyncPlanner.makePlan(emptyList(), serverCredentials, mode)
    )

    override suspend fun apply(plan: ServerSyncPlan): Result<ServerSyncApplyResult> =
        Result.success(ServerSyncApplyResult(added = 0, updated = 0, skipped = 0, removed = 0))

    override suspend fun loadLocalCredentialsForPush(): Result<List<ServerSyncLocalCredential>> {
        loadLocalCalls += 1
        loadLocalError?.let { return Result.failure(it) }
        return Result.success(localCredentials)
    }

    override suspend fun preparePush(
        address: ServerSyncAddress,
        password: String,
        localCredentials: List<ServerSyncLocalCredential>,
        username: String,
        onProgress: (ServerSyncProgress) -> Unit,
    ): Result<ServerSyncPushPreparation> {
        preparePushCalls.add(
            PushPrepareCall(
                address.canonicalString,
                password,
                localCredentials.map { it.credential.id },
                username,
            )
        )
        for (step in progressSteps) {
            onProgress(step)
            if (progressDelayMs > 0) delay(progressDelayMs)
        }
        preparePushError?.let { return Result.failure(it) }
        return Result.success(preparationFactory(address, localCredentials))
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

private fun pushAccountStorageKey(address: ServerSyncAddress, username: String = ""): String {
    val normalized = username.trim().lowercase(Locale.ROOT)
    return if (normalized.isEmpty()) address.canonicalString else "${address.canonicalString}|$normalized"
}

private class PushFakeSettingsStore : ServerSyncSettingsStore {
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
        passwords[pushAccountStorageKey(address, username)]

    override suspend fun savePassword(address: ServerSyncAddress, username: String, password: String) {
        val key = pushAccountStorageKey(address, username)
        if (password.isEmpty()) {
            passwords.remove(key)
        } else {
            passwords[key] = password
        }
    }

    override suspend fun removePassword(address: ServerSyncAddress, username: String) {
        passwords.remove(pushAccountStorageKey(address, username))
    }
}
