package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.repository.CredentialRepository
import ai.routin.mytoken.domain.usage.CredentialUsageState
import ai.routin.mytoken.domain.usage.RefreshCredentialsUseCase
import ai.routin.mytoken.domain.usage.RefreshStatus
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Data freshness buckets, mirroring the macOS popover freshness semantics. */
enum class FreshnessLevel { NEVER, JUST_NOW, RECENT, OLD, EXPIRED }

@Immutable
data class Freshness(val level: FreshnessLevel, val text: String)

/** Formats snapshot age into user-visible freshness labels (刚刚/相对时间/已过期/从未刷新). */
object FreshnessFormatter {
    fun of(fetchedAt: Instant?, now: Instant): Freshness {
        if (fetchedAt == null) return Freshness(FreshnessLevel.NEVER, "从未刷新")
        val duration = Duration.between(fetchedAt, now)
        val minutes = duration.toMinutes()
        return when {
            minutes < 2 -> Freshness(FreshnessLevel.JUST_NOW, "刚刚更新")
            minutes < 60 -> Freshness(FreshnessLevel.RECENT, "${minutes}分钟前更新")
            duration.toHours() < 24 -> Freshness(FreshnessLevel.OLD, "${duration.toHours()}小时前更新")
            else -> Freshness(FreshnessLevel.EXPIRED, "数据已过期")
        }
    }
}

/** Presentation state of one credential card on the home screen. */
@Immutable
data class CredentialCardUi(
    val credential: Credential,
    val status: RefreshStatus,
    val snapshot: UsageSnapshot?,
    val isStale: Boolean,
    val error: AppError?,
    val freshness: Freshness,
)

/** One collapsible provider section on the home screen. */
@Immutable
data class ProviderGroupUi(
    val providerId: ProviderId,
    val displayName: String,
    val isCollapsed: Boolean,
    val cards: List<CredentialCardUi>,
)

/** Whole-screen state rendered by [HomeScreen]. Single source: [HomeViewModel.state]. */
@Immutable
data class HomeUiState(
    val isLoading: Boolean = true,
    val usageCardDensity: UsageCardDensity = UsageCardDensity.FULL,
    val cards: List<CredentialCardUi> = emptyList(),
    val groups: List<ProviderGroupUi> = emptyList(),
    val credentialCount: Int = 0,
    val isRefreshingAll: Boolean = false,
    val lastUpdatedAt: Instant? = null,
    val lastUpdatedText: String? = null,
)

/**
 * Home dashboard state holder. Unidirectional flow:
 * CredentialRepository + RefreshCredentialsUseCase states -> [state] (StateFlow) -> Compose.
 */
class HomeViewModel(
    private val repository: CredentialRepository,
    private val refreshUseCase: RefreshCredentialsUseCase,
    private val credentialOrderIds: Flow<List<String>> = emptyFlow(),
    usageCardDensityFlow: Flow<UsageCardDensity> = flowOf(UsageCardDensity.FULL),
    private val onUsageCardDensityChange: suspend (UsageCardDensity) -> Unit = {},
    /** Persists the home card order; wired to CredentialOrderStore.saveOrder. */
    private val onCredentialOrderChange: suspend (List<String>) -> Unit = {},
    private val clock: Clock = Clock.systemUTC(),
    refreshOnStart: Boolean = true,
    private val retryOnFailure: Boolean = false,
    /**
     * Runs once after a foreground refresh pass has settled (states already
     * updated). The app layer wires this to notification dispatch; keeping it a
     * callback avoids a feature -> app dependency. Failures are swallowed so
     * notification delivery can never break the refresh UI.
     */
    private val onRefreshCompleted: suspend () -> Unit = {},
    private val nowTickIntervalMillis: Long? = DEFAULT_NOW_TICK_MILLIS,
    // Ticking happens off the main dispatcher: an infinite delay loop on the
    // main looper keeps Robolectric/Compose idle detection from ever settling.
    nowTickDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val collapsedGroups = MutableStateFlow<Set<ProviderId>>(emptySet())
    private val isRefreshingAll = MutableStateFlow(false)
    private val nowTickCounter = MutableStateFlow(0L)

    /** Relative-time re-render tick counter; exposed for tests. */
    internal val nowTick: StateFlow<Long> = nowTickCounter.asStateFlow()

    private val nowTickEnabled = MutableStateFlow(true)

    /** 卡片密度：来自本地显示设置，切换后立即反映到首页。 */
    val usageCardDensity: StateFlow<UsageCardDensity> = usageCardDensityFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = UsageCardDensity.FULL,
        )

    fun setUsageCardDensity(density: UsageCardDensity) {
        viewModelScope.launch { onUsageCardDensityChange(density) }
    }

    /**
     * Optimistic home order while a drag drop is being persisted. It is
     * released once the persisted [credentialOrderIds] flow echoes the new
     * order, or on save failure / timeout.
     */
    private val pendingCredentialOrder = MutableStateFlow<List<String>?>(null)

    private val orderedCredentialsFlow = combine(
        repository.observeCredentials(),
        credentialOrderIds,
        pendingCredentialOrder,
    ) { credentials, orderIds, localOrder ->
        orderCredentials(credentials, localOrder ?: orderIds)
    }

    /**
     * Lifecycle-aware ticker switch: the app layer pauses ticking while the
     * activity is not resumed so backgrounded windows do no re-render work.
     */
    fun setNowTickEnabled(enabled: Boolean) {
        nowTickEnabled.value = enabled
    }

    /** Credential IDs whose refresh is currently in flight (guarded by [inFlightMutex]). */
    private val inFlight = mutableSetOf<UUID>()
    private val inFlightMutex = Mutex()
    private val lastKnownEnabled = mutableMapOf<UUID, Boolean>()

    /** Atomically claims [id]; returns false when a refresh for it is already running. */
    private suspend fun tryBeginRefresh(id: UUID): Boolean = inFlightMutex.withLock {
        inFlight.add(id)
    }

    private suspend fun endRefresh(id: UUID) {
        inFlightMutex.withLock { inFlight.remove(id) }
    }

    init {
        // Re-render relative freshness labels periodically (when resumed);
        // disabled in tests via null interval.
        if (nowTickIntervalMillis != null) {
            viewModelScope.launch(nowTickDispatcher) {
                while (isActive) {
                    delay(nowTickIntervalMillis)
                    if (nowTickEnabled.value) {
                        nowTickCounter.update { it + 1 }
                    }
                }
            }
        }
        viewModelScope.launch {
            // Show last-known data (Ready + stale) before any network round trip.
            refreshUseCase.restoreFromCache()
            if (refreshOnStart) {
                refreshAll(retryOnFailure)
            }
        }
        // Re-enabled credentials auto-refresh: the credential page toggles
        // isEnabled but nobody triggers a network round trip on the way back.
        viewModelScope.launch {
            var initial = true
            orderedCredentialsFlow
                .map { credentials -> credentials.associate { it.id to it.isEnabled } }
                .distinctUntilChanged()
                .collect { enabledMap ->
                    val previous = lastKnownEnabled.toMap()
                    lastKnownEnabled.putAll(enabledMap)
                    if (initial) {
                        initial = false
                        return@collect
                    }
                    val reEnabledIds = enabledMap
                        .filter { (id, enabled) -> enabled && previous[id] == false }
                        .keys
                    if (reEnabledIds.isEmpty()) return@collect
                    val reEnabled = repository.observeCredentials().first()
                        .filter { it.id in reEnabledIds }
                    reEnabled.forEach { credential ->
                        launch {
                            refreshCredentialAndAwait(credential)
                        }
                    }
                }
        }
    }

    val state: StateFlow<HomeUiState> =
        combine(
            orderedCredentialsFlow,
            refreshUseCase.states,
            collapsedGroups,
            isRefreshingAll,
            nowTick,
        ) { credentials, usageStates, collapsed, refreshingAll, _ ->
            buildState(credentials, usageStates, collapsed, refreshingAll)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = HomeUiState(isLoading = true),
        )

    /**
     * Refreshes every enabled credential. Duplicate suppression:
     * - a second [refreshAll] while one is running is a no-op (CAS on the flag);
     * - a credential already being refreshed (by this call or by [refreshCredential])
     *   is skipped, so no duplicate concurrent provider request is issued.
     */
    fun refreshAll() {
        refreshAll(retryOnFailure)
    }

    fun refreshAll(retryOnFailure: Boolean) {
        if (!isRefreshingAll.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                val credentials = repository.observeCredentials().first()
                coroutineScope {
                    credentials.forEach { credential ->
                        if (tryBeginRefresh(credential.id)) {
                            launch {
                                try {
                                    refreshWithRetry(credential, retryOnFailure)
                                } finally {
                                    endRefresh(credential.id)
                                }
                            }
                        }
                    }
                }
            } finally {
                isRefreshingAll.value = false
            }
            // All credential refreshes inside coroutineScope have settled here,
            // so the dispatcher sees the final per-credential states.
            notifyRefreshCompleted()
        }
    }

    /**
     * 新增/编辑凭证和 Mac 迁移导入都会直接写入凭证仓储。首页刷新前重新读取
     * 最新集合，避免只刷新旧快照，同时覆盖迁移时复用原 UUID 的覆盖写入。
     */
    fun refreshAfterExternalChange() {
        refreshAll(retryOnFailure)
    }

    /**
     * Moves the home card at [fromIndex] to [toIndex] in the currently rendered
     * card list ([HomeUiState.cards]) and persists the whole resulting order.
     *
     * Writing the full rendered order also folds credentials that are not in
     * the stored order yet (for example imported by server sync) into it. The
     * persisted order stays a flat id list, matching the existing pinned
     * semantics. Indices that are out of range or a no-op write nothing.
     */
    fun reorderCredentials(fromIndex: Int, toIndex: Int) {
        val renderedIds = state.value.cards.map { it.credential.id.toString() }
        val currentIds = pendingCredentialOrder.value ?: renderedIds
        if (fromIndex !in currentIds.indices || toIndex !in currentIds.indices || fromIndex == toIndex) {
            return
        }
        val reordered = currentIds.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        // Optimistic: the home list reflects the drop immediately. The pending
        // order is released once the persisted flow echoes these ids so a later
        // reorder from the credential page is not masked by a stale override.
        pendingCredentialOrder.value = reordered
        viewModelScope.launch {
            try {
                onCredentialOrderChange(reordered)
                withTimeoutOrNull(ORDER_ECHO_TIMEOUT_MILLIS) {
                    credentialOrderIds.first { it == reordered }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                // Best-effort: the persisted order stays authoritative on failure.
            } finally {
                if (pendingCredentialOrder.value == reordered) {
                    pendingCredentialOrder.value = null
                }
            }
        }
    }

    /**
     * Uses the same phone-local order persisted by the credential page. IDs that
     * have not been ordered yet keep repository order after the ordered prefix.
     */
    private fun orderCredentials(
        credentials: List<Credential>,
        orderIds: List<String>,
    ): List<Credential> {
        val byId = credentials.associateBy { it.id.toString() }
        val ordered = orderIds
            .asSequence()
            .distinct()
            .mapNotNull(byId::get)
            .toList()
        val orderedIdSet = ordered.mapTo(mutableSetOf()) { it.id.toString() }
        val remainder = credentials.filter { it.id.toString() !in orderedIdSet }
        return ordered + remainder
    }

    /**
     * Refreshes one credential; failures keep its last snapshot and mark it stale.
     * A call while the same credential is already refreshing is a no-op.
     */
    fun refreshCredential(credential: Credential) {
        viewModelScope.launch { refreshCredentialAndAwait(credential) }
    }

    /** Refreshes one credential and suspends until its state settles. */
    suspend fun refreshCredentialAndAwait(credential: Credential) {
        if (tryBeginRefresh(credential.id)) {
            try {
                refreshWithRetry(credential, retryOnFailure)
            } finally {
                endRefresh(credential.id)
            }
            // notify-once in the evaluator deduplicates overlapping credential passes.
            notifyRefreshCompleted()
        }
    }

    /** Notification dispatch is best-effort; it must never surface as a refresh failure. */
    private suspend fun notifyRefreshCompleted() {
        try {
            onRefreshCompleted()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            // Non-fatal: the refresh itself already updated the UI.
        }
    }

    private suspend fun refreshWithRetry(credential: Credential, retryOnFailure: Boolean) {
        refreshUseCase.refresh(credential)
        if (retryOnFailure && refreshUseCase.states.value[credential.id]?.status == RefreshStatus.Failed) {
            delay(FAILURE_RETRY_DELAY_MILLIS)
            refreshUseCase.refresh(credential)
        }
    }

    fun toggleGroup(providerId: ProviderId) {
        collapsedGroups.update { current ->
            if (providerId in current) current - providerId else current + providerId
        }
    }

    private fun buildState(
        credentials: List<Credential>,
        usageStates: Map<UUID, CredentialUsageState>,
        collapsed: Set<ProviderId>,
        isRefreshingAll: Boolean,
    ): HomeUiState {
        val now = clock.instant()
        val allCards = credentials.map { it.toCardUi(usageStates[it.id], now) }
        val groups = ProviderId.entries
            .filter { providerId -> credentials.any { it.providerId == providerId } }
            .map { providerId ->
                val cards = credentials
                    .filter { it.providerId == providerId }
                    .map { it.toCardUi(usageStates[it.id], now) }
                ProviderGroupUi(
                    providerId = providerId,
                    displayName = ProviderCatalog.displayName(providerId),
                    isCollapsed = providerId in collapsed,
                    cards = cards,
                )
            }
        val lastUpdatedAt = usageStates.values.mapNotNull { it.snapshot?.fetchedAt }.maxOrNull()
        return HomeUiState(
            isLoading = false,
            cards = allCards,
            groups = groups,
            credentialCount = credentials.size,
            isRefreshingAll = isRefreshingAll,
            lastUpdatedAt = lastUpdatedAt,
            lastUpdatedText = lastUpdatedAt?.let { FreshnessFormatter.of(it, now).text },
        )
    }

    private fun Credential.toCardUi(
        usageState: CredentialUsageState?,
        now: Instant,
    ): CredentialCardUi {
        val snapshot = usageState?.snapshot
        val status = if (!isEnabled) RefreshStatus.Disabled else usageState?.status ?: RefreshStatus.Loading
        // A failed refresh keeps the last successful snapshot; that data is stale regardless
        // of its fetch time because the authoritative refresh did not succeed.
        val freshness = if (usageState?.status == RefreshStatus.Failed && snapshot != null) {
            Freshness(FreshnessLevel.EXPIRED, "数据已过期")
        } else {
            FreshnessFormatter.of(snapshot?.fetchedAt, now)
        }
        return CredentialCardUi(
            credential = this,
            status = status,
            snapshot = snapshot,
            isStale = usageState?.isStale ?: false,
            error = usageState?.error,
            freshness = freshness,
        )
    }

    private companion object {
        const val DEFAULT_NOW_TICK_MILLIS: Long = 30_000L
        const val FAILURE_RETRY_DELAY_MILLIS: Long = 1_000L
        const val ORDER_ECHO_TIMEOUT_MILLIS: Long = 1_000L
    }
}
