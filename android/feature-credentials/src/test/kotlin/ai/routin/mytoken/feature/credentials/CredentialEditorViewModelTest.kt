package ai.routin.mytoken.feature.credentials

import ai.routin.mytoken.core.alerts.AlertThresholds
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.usage.UsageProvider
import ai.routin.mytoken.domain.usage.UsageProviderException
import androidx.lifecycle.viewModelScope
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CredentialEditorViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: StaticCredentialRepository
    private lateinit var routinProvider: FakeUsageProvider
    private lateinit var providers: MutableMap<ProviderId, UsageProvider>
    private lateinit var alertThresholdStore: FakeCredentialAlertThresholdStore

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = StaticCredentialRepository()
        routinProvider = FakeUsageProvider(ProviderId.Routin)
        providers = mutableMapOf(ProviderId.Routin to routinProvider)
        alertThresholdStore = FakeCredentialAlertThresholdStore()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun existingCredential(
        provider: ProviderId = ProviderId.Routin,
        kind: CredentialKind = CredentialKind.BearerApiKey,
        secret: CredentialSecret = CredentialSecret.BearerToken("plan-existing-8F2A"),
    ): Credential {
        val credential = Credential(
            id = UUID.randomUUID(),
            providerId = provider,
            credentialKind = kind,
            name = "已有 Key",
            isEnabled = false,
            sortOrder = 3,
            metadata = mapOf(CredentialMetadataKey.PlanType to "agent"),
        )
        repository = StaticCredentialRepository(listOf(credential), mapOf(credential.id to secret))
        return credential
    }

    private fun newViewModel(providers: Map<ProviderId, UsageProvider> = this.providers) =
        CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            credentialId = null,
        )

    @Test
    fun newEditorDefaultsToRoutinAndNotSaving() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.isNew)
        assertFalse(state.isLoading)
        assertEquals(ProviderId.Routin, state.providerId)
        assertEquals(CredentialKind.BearerApiKey, state.credentialKind)
        assertFalse(state.isSecretVisible)
    }

    @Test
    fun selectingMiniMaxDefaultsToPlanMode() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.setProviderId(ProviderId.MiniMax)

        assertEquals(CredentialKind.ApiKey, vm.state.value.credentialKind)
        assertEquals("plan", vm.state.value.xiaomiUsageKind)
    }

    @Test
    fun selectingOpenDesignDefaultsToApiKeyWithoutUsageKind() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.setProviderId(ProviderId.OpenDesign)

        assertEquals(CredentialKind.ApiKey, vm.state.value.credentialKind)
        assertEquals("", vm.state.value.workspaceId)
        // OpenDesign 单凭证：切换供应商不注入 usageKind 默认值。
        assertEquals("api", vm.state.value.xiaomiUsageKind)
    }

    @Test
    fun openDesignEditorPrefillsWorkspaceIdAndBalanceThreshold() = runTest(dispatcher) {
        val credential = Credential(
            id = UUID.randomUUID(),
            providerId = ProviderId.OpenDesign,
            credentialKind = CredentialKind.ApiKey,
            name = "OpenDesign 主力",
            metadata = mapOf(
                CredentialMetadataKey.WorkspaceID to "ws-manual",
                CredentialMetadataKey.BalanceWarningThreshold to "5",
            ),
        )
        repository = StaticCredentialRepository(
            listOf(credential),
            mapOf(credential.id to CredentialSecret.ApiKey("vela_ctrl_key-0001")),
        )
        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            credentialId = credential.id,
        )
        advanceUntilIdle()

        assertEquals("ws-manual", vm.state.value.workspaceId)
        assertEquals("5", vm.state.value.balanceWarningThreshold)
        assertEquals("vela_ctrl_key-0001", vm.state.value.apiKey)
    }

    @Test
    fun selectingGrsaiDefaultsToApiKeyWithoutUsageKind() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.setProviderId(ProviderId.Grsai)

        assertEquals(CredentialKind.ApiKey, vm.state.value.credentialKind)
        // Grsai 为单凭证纯余额型，不注入 usageKind。
        assertEquals("api", vm.state.value.xiaomiUsageKind)
    }

    @Test
    fun grsaiEditorPrefillsBalanceThresholdAndApiKey() = runTest(dispatcher) {
        val credential = Credential(
            id = UUID.randomUUID(),
            providerId = ProviderId.Grsai,
            credentialKind = CredentialKind.ApiKey,
            name = "Grsai 主力",
            metadata = mapOf(
                CredentialMetadataKey.BalanceWarningThreshold to "500",
            ),
        )
        repository = StaticCredentialRepository(
            listOf(credential),
            mapOf(credential.id to CredentialSecret.ApiKey("sk-grsai-fake")),
        )
        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            credentialId = credential.id,
        )
        advanceUntilIdle()

        assertEquals("500", vm.state.value.balanceWarningThreshold)
        assertEquals("sk-grsai-fake", vm.state.value.apiKey)
        // 纯余额型不显示百分比提醒阈值覆盖。
        assertFalse(vm.state.value.customAlertThresholdEnabled)
    }

    @Test
    fun saveFailsValidationAndPreservesForm() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.setName("主账号")
        vm.setApiKey("sk-invalid")
        vm.save()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals("Key 必须以 plan- 开头", state.validationError)
        assertFalse(state.saveCompleted)
        assertEquals("主账号", state.name)
        assertEquals("sk-invalid", state.apiKey)
        assertTrue(repository.saved.value.isEmpty())
    }

    @Test
    fun saveSucceedsForValidNewRoutinCredentialWithNextSortOrder() = runTest(dispatcher) {
        val existing = Credential(
            id = UUID.randomUUID(),
            providerId = ProviderId.DeepSeek,
            credentialKind = CredentialKind.ApiKey,
            name = "DS",
            sortOrder = 7,
        )
        repository = StaticCredentialRepository(listOf(existing))
        val vm = newViewModel()
        advanceUntilIdle()

        vm.setName("主账号")
        vm.setApiKey("plan-main-8F2A")
        vm.save()
        advanceUntilIdle()

        val state = vm.state.value
        assertNull(state.validationError)
        assertTrue(state.saveCompleted)

        val saved = repository.saved.value.single()
        assertEquals("主账号", saved.first.name)
        assertEquals(CredentialKind.BearerApiKey, saved.first.credentialKind)
        assertEquals(8, saved.first.sortOrder)
        assertTrue(saved.first.isEnabled)
        assertEquals("plan-main-8F2A", (saved.second as CredentialSecret.BearerToken).token)
    }

    @Test
    fun editLoadsExistingCredentialAndPreservesIdEnabledAndSortOrder() = runTest(dispatcher) {
        val existing = existingCredential()
        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            credentialId = existing.id,
        )
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.isNew)
        assertEquals("已有 Key", state.name)
        assertEquals("plan-existing-8F2A", state.apiKey)

        vm.setName("改名")
        vm.save()
        advanceUntilIdle()

        val saved = repository.saved.value.single()
        assertEquals(existing.id, saved.first.id)
        assertFalse(saved.first.isEnabled)
        assertEquals(3, saved.first.sortOrder)
        assertEquals("改名", saved.first.name)
        assertEquals("plan-existing-8F2A", (saved.second as CredentialSecret.BearerToken).token)
    }

    @Test
    fun secretIsMaskedByDefaultAndToggleReveals() = runTest(dispatcher) {
        existingCredential()
        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            credentialId = repository.credentials.value.single().id,
        )
        advanceUntilIdle()

        assertFalse(vm.state.value.isSecretVisible)
        vm.toggleSecretVisible()
        assertTrue(vm.state.value.isSecretVisible)
        vm.toggleSecretVisible()
        assertFalse(vm.state.value.isSecretVisible)
    }

    @Test
    fun testConnectionReportsSuccessFromMatchingProvider() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()
        routinProvider.enqueue(Result.success(snapshot(UUID.randomUUID())))

        vm.setName("主账号")
        vm.setApiKey("plan-main-8F2A")
        vm.testConnection()
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.testSucceeded!!)
        assertEquals("连接成功", state.testResultMessage)
        assertFalse(state.isTestingConnection)

        val (credential, secret) = routinProvider.requests.value.single()
        assertEquals("主账号", credential.name)
        assertEquals("plan-main-8F2A", (secret as CredentialSecret.BearerToken).token)
    }

    @Test
    fun testConnectionShowsFailureButStillAllowsSave() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()
        routinProvider.enqueue(Result.failure(UsageProviderException.Unauthorized()))

        vm.setName("主账号")
        vm.setApiKey("plan-main-8F2A")
        vm.testConnection()
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.testSucceeded!!)
        assertEquals("凭证无效或没有该供应商权限", state.testResultMessage)

        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.saveCompleted)
        assertEquals(1, repository.saved.value.size)
    }

    @Test
    fun testConnectionWithoutProviderShowsUnsupportedMessage() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()
        vm.setProviderId(ProviderId.Volcengine)
        vm.setName("方舟")
        vm.setAccessKeyID("AKTP")
        vm.setSecretAccessKey("c2VjcmV0")

        vm.testConnection()
        advanceUntilIdle()

        assertFalse(vm.state.value.testSucceeded!!)
        assertEquals("暂不支持该供应商的用量查询", vm.state.value.testResultMessage)
    }

    @Test
    fun testConnectionFailsValidationWithoutSavingAnything() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.setName("主账号")
        vm.testConnection()
        advanceUntilIdle()

        assertFalse(vm.state.value.testSucceeded!!)
        assertEquals("请输入 plan Key", vm.state.value.testResultMessage)
        assertTrue(routinProvider.requests.value.isEmpty())
    }

    @Test
    fun switchingProviderUpdatesKindAndClearsTestResult() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.setApiKey("plan-main-8F2A")
        vm.setProviderId(ProviderId.Volcengine)
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(CredentialKind.AccessKeyPair, state.credentialKind)
        assertNull(state.testResultMessage)
        assertNull(state.testSucceeded)
    }

    @Test
    fun editPrefillsCustomThresholdSwitchAndRangeFromOverride() = runTest(dispatcher) {
        val existing = existingCredential()
        alertThresholdStore.state.value = mapOf(existing.id to AlertThresholds(70, 90))

        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            credentialId = existing.id,
        )
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.customAlertThresholdEnabled)
        assertEquals(70, state.alertThresholdLowPercent)
        assertEquals(90, state.alertThresholdHighPercent)
    }

    @Test
    fun newCredentialDefaultsToGlobalThresholdsWithCustomOff() = runTest(dispatcher) {
        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            globalAlertThresholds = AlertThresholds(60, 85),
            credentialId = null,
        )
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.customAlertThresholdEnabled)
        assertEquals(60, state.alertThresholdLowPercent)
        assertEquals(85, state.alertThresholdHighPercent)
        assertEquals(60, state.globalAlertThresholdLowPercent)
        assertEquals(85, state.globalAlertThresholdHighPercent)
    }

    @Test
    fun savePersistsCustomThresholdRangeForNewCredential() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.setName("主账号")
        vm.setApiKey("plan-main-8F2A")
        vm.setCustomAlertThresholdEnabled(true)
        vm.setAlertThresholdRange(75, 92)
        vm.save()
        advanceUntilIdle()

        assertTrue(vm.state.value.saveCompleted)
        val saved = repository.saved.value.single().first
        assertEquals(AlertThresholds(75, 92), alertThresholdStore.state.value[saved.id])
    }

    @Test
    fun thresholdRangeSetterKeepsLowBelowHigh() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()

        vm.setCustomAlertThresholdEnabled(true)
        vm.setAlertThresholdRange(95, 95)
        assertEquals(95, vm.state.value.alertThresholdLowPercent)
        assertEquals(96, vm.state.value.alertThresholdHighPercent)

        vm.setAlertThresholdRange(99, 99)
        assertEquals(98, vm.state.value.alertThresholdLowPercent)
        assertEquals(99, vm.state.value.alertThresholdHighPercent)
    }

    @Test
    fun customOffClearsExistingOverrideOnSave() = runTest(dispatcher) {
        val existing = existingCredential()
        alertThresholdStore.state.value = mapOf(existing.id to AlertThresholds(70, 90))
        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            credentialId = existing.id,
        )
        advanceUntilIdle()

        vm.setCustomAlertThresholdEnabled(false)
        vm.save()
        advanceUntilIdle()

        assertTrue(vm.state.value.saveCompleted)
        assertTrue(alertThresholdStore.state.value.isEmpty())
    }

    @Test
    fun editingBalanceCredentialPreservesDecimalUntilSliderMoves() = runTest(dispatcher) {
        val existing = Credential(
            id = UUID.randomUUID(),
            providerId = ProviderId.DeepSeek,
            credentialKind = CredentialKind.ApiKey,
            name = "DeepSeek",
            metadata = mapOf(CredentialMetadataKey.BalanceWarningThreshold to "8.5"),
        )
        repository = StaticCredentialRepository(
            listOf(existing),
            mapOf(existing.id to CredentialSecret.ApiKey("sk-deepseek")),
        )
        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            credentialId = existing.id,
        )
        advanceUntilIdle()

        assertEquals("8.5", vm.state.value.balanceWarningThreshold)
        vm.save()
        advanceUntilIdle()
        assertEquals(
            "8.5",
            repository.saved.value.single().first
                .metadata[CredentialMetadataKey.BalanceWarningThreshold],
        )

        // Slider position 0 removes the metadata on the next save.
        vm.setBalanceWarningThreshold("")
        vm.save()
        advanceUntilIdle()
        assertFalse(
            repository.saved.value.last().first
                .metadata.containsKey(CredentialMetadataKey.BalanceWarningThreshold),
        )
    }

    @Test
    fun editingGlmDropsLegacyBalanceWarningOnSave() = runTest(dispatcher) {
        val existing = Credential(
            id = UUID.randomUUID(),
            providerId = ProviderId.Glm,
            credentialKind = CredentialKind.ApiKey,
            name = "GLM",
            metadata = mapOf(CredentialMetadataKey.BalanceWarningThreshold to "10"),
        )
        repository = StaticCredentialRepository(
            listOf(existing),
            mapOf(existing.id to CredentialSecret.ApiKey("sk-glm")),
        )
        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            credentialId = existing.id,
        )
        advanceUntilIdle()

        vm.save()
        advanceUntilIdle()

        assertTrue(vm.state.value.saveCompleted)
        assertFalse(
            repository.saved.value.single().first
                .metadata.containsKey(CredentialMetadataKey.BalanceWarningThreshold),
        )
    }

    @Test
    fun balanceOnlyProviderIgnoresHiddenThresholdsAndClearsOverride() = runTest(dispatcher) {
        val existing = existingCredential(
            provider = ProviderId.DeepSeek,
            kind = CredentialKind.ApiKey,
            secret = CredentialSecret.ApiKey("sk-deepseek"),
        )
        alertThresholdStore.state.value = mapOf(existing.id to AlertThresholds(70, 90))
        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            globalAlertThresholds = AlertThresholds(60, 85),
            credentialId = existing.id,
        )
        advanceUntilIdle()

        // Balance-only credentials do not surface custom thresholds, nor prefill a stale override.
        val state = vm.state.value
        assertFalse(state.customAlertThresholdEnabled)
        assertEquals(60, state.alertThresholdLowPercent)
        assertEquals(85, state.alertThresholdHighPercent)

        vm.setCustomAlertThresholdEnabled(true)
        vm.save()
        advanceUntilIdle()

        assertTrue(vm.state.value.saveCompleted)
        assertTrue(alertThresholdStore.state.value.isEmpty())
    }
    @Test
    fun savingNewAPIPlainHttpRequiresExplicitConfirmation() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()
        vm.setProviderId(ProviderId.NewAPI)
        vm.setName("中转")
        vm.setApiKey("sk-newapi")
        vm.setBaseURL("http://192.168.1.10:3000/api/")
        vm.setUserID("42")
        advanceUntilIdle()
        assertTrue(vm.state.value.usesPlainHttpNewAPI)

        vm.save()
        advanceUntilIdle()

        val pending = vm.state.value
        assertFalse(pending.saveCompleted)
        assertTrue(pending.pendingPlainHttpConfirmation)
        assertTrue(repository.saved.value.isEmpty())
        assertNull(pending.validationError)

        vm.confirmPlainHttpSave()
        advanceUntilIdle()

        val savedState = vm.state.value
        assertTrue(savedState.saveCompleted)
        assertFalse(savedState.pendingPlainHttpConfirmation)
        val saved = repository.saved.value.single().first
        assertEquals(ProviderId.NewAPI, saved.providerId)
        assertEquals("http://192.168.1.10:3000", saved.metadata[CredentialMetadataKey.BaseURL])
        assertEquals("42", saved.metadata[CredentialMetadataKey.UserID])
    }

    @Test
    fun savingNewAPIHttpsSkipsPlainHttpConfirmation() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()
        vm.setProviderId(ProviderId.NewAPI)
        vm.setName("中转")
        vm.setApiKey("sk-newapi")
        vm.setBaseURL("https://api.example.com/v1")
        vm.setUserID("42")
        advanceUntilIdle()
        assertFalse(vm.state.value.usesPlainHttpNewAPI)

        vm.save()
        advanceUntilIdle()

        assertTrue(vm.state.value.saveCompleted)
        assertFalse(vm.state.value.pendingPlainHttpConfirmation)
        assertEquals(
            "https://api.example.com/v1",
            repository.saved.value.single().first.metadata[CredentialMetadataKey.BaseURL],
        )
    }

    @Test
    fun dismissingPlainHttpConfirmationKeepsFormAndSkipsSave() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()
        vm.setProviderId(ProviderId.NewAPI)
        vm.setName("中转")
        vm.setApiKey("sk-newapi")
        vm.setBaseURL("http://192.168.1.10:3000")
        vm.setUserID("42")
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.pendingPlainHttpConfirmation)

        vm.dismissPlainHttpConfirmation()
        advanceUntilIdle()

        assertFalse(vm.state.value.pendingPlainHttpConfirmation)
        assertFalse(vm.state.value.saveCompleted)
        assertTrue(repository.saved.value.isEmpty())
        assertEquals("http://192.168.1.10:3000", vm.state.value.baseURL)
    }

    @Test
    fun editingBaseURLOrProviderClearsPendingPlainHttpConfirmation() = runTest(dispatcher) {
        val vm = newViewModel()
        advanceUntilIdle()
        vm.setProviderId(ProviderId.NewAPI)
        vm.setName("中转")
        vm.setApiKey("sk-newapi")
        vm.setBaseURL("http://192.168.1.10:3000")
        vm.setUserID("42")
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.pendingPlainHttpConfirmation)

        vm.setBaseURL("https://api.example.com")
        advanceUntilIdle()
        assertFalse(vm.state.value.pendingPlainHttpConfirmation)
        assertFalse(vm.state.value.usesPlainHttpNewAPI)

        vm.setBaseURL("http://192.168.1.10:3000")
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.pendingPlainHttpConfirmation)
        vm.setProviderId(ProviderId.DeepSeek)
        advanceUntilIdle()
        assertFalse(vm.state.value.pendingPlainHttpConfirmation)
    }

    @Test
    fun editingExistingPlainHttpNewAPICredentialIsNotInvalidatedAndConfirmsOnSave() = runTest(dispatcher) {
        val existing = Credential(
            id = UUID.randomUUID(),
            providerId = ProviderId.NewAPI,
            credentialKind = CredentialKind.BearerApiKey,
            name = "局域网中转",
            isEnabled = true,
            sortOrder = 0,
            metadata = mapOf(
                CredentialMetadataKey.BaseURL to "http://192.168.1.10:3000",
                CredentialMetadataKey.UserID to "42",
            ),
        )
        repository = StaticCredentialRepository(
            listOf(existing),
            mapOf(existing.id to CredentialSecret.BearerToken("sk-newapi")),
        )
        val vm = CredentialEditorViewModel(
            repository = repository,
            providers = providers,
            alertThresholdStore = alertThresholdStore,
            credentialId = existing.id,
        )
        advanceUntilIdle()

        val loaded = vm.state.value
        assertFalse(loaded.isNew)
        assertTrue(loaded.usesPlainHttpNewAPI)
        assertEquals("http://192.168.1.10:3000", loaded.baseURL)
        assertEquals("sk-newapi", loaded.apiKey)
        // 打开已有 http 凭证不会改写或阻断；仅保存时要求显式确认。
        assertTrue(repository.saved.value.isEmpty())

        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.pendingPlainHttpConfirmation)
        assertTrue(repository.saved.value.isEmpty())

        vm.confirmPlainHttpSave()
        advanceUntilIdle()
        assertTrue(vm.state.value.saveCompleted)
        assertEquals(existing.id, repository.saved.value.single().first.id)
        assertEquals(
            "http://192.168.1.10:3000",
            repository.saved.value.single().first.metadata[CredentialMetadataKey.BaseURL],
        )
    }
}
