package ai.routin.mytoken.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Whole-screen state rendered by [SettingsScreen]. */
data class SettingsUiState(
    val isLoading: Boolean = true,
    val refresh: RefreshSettings = RefreshSettings(),
    val display: DisplaySettings = DisplaySettings(),
    val notifications: NotificationSettings = NotificationSettings(),
    val update: UpdateSettings = UpdateSettings(),
)

private data class GitHubTokenUiState(
    val mask: String? = null,
    val error: String? = null,
)

/**
 * Settings state holder. All preferences are Android-local; macOS-only options
 * (menu bar style, login item, window behavior) are intentionally absent.
 */
class SettingsViewModel(
    private val refreshStore: RefreshSettingsStore,
    private val displayStore: DisplaySettingsStore,
    private val notificationStore: NotificationSettingsStore,
    private val updateStore: UpdateSettingsStore,
    private val gitHubTokenStore: GitHubTokenStore,
    private val updateController: AppUpdateController,
    /** 由 app 模块注入；单测默认 no-op，避免设置项逻辑依赖 PackageManager。 */
    private val appIconChanger: AppIconChanger = AppIconChanger { },
    /** 匿名使用统计开关变化后通知上报器（由 app 模块接线，默认 no-op）。 */
    private val onUsageAnalyticsEnabledChanged: (Boolean) -> Unit = {},
) : ViewModel() {

    private val gitHubToken = MutableStateFlow(GitHubTokenUiState())

    val state: StateFlow<SettingsUiState> = combine(
        refreshStore.settings,
        displayStore.settings,
        notificationStore.settings,
        updateStore.settings,
        gitHubToken,
    ) { refresh, display, notifications, update, token ->
        SettingsUiState(
            isLoading = false,
            refresh = refresh,
            display = display,
            notifications = notifications,
            update = update.copy(
                githubTokenMask = token.mask,
                githubTokenError = token.error,
            ),
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsUiState())

    init {
        loadGitHubTokenMask()
    }

    val updateState: StateFlow<AppUpdateUiState> = updateController.state

    val releaseHistoryState: StateFlow<AppReleaseHistoryUiState> = updateController.releaseHistoryState

    fun checkForUpdates() = updateController.checkForUpdates()

    fun loadReleaseHistory() = updateController.loadReleaseHistory()

    fun loadCachedReleaseHistory() = updateController.loadCachedReleaseHistory()

    fun downloadAndInstall(version: String, downloadUrl: String) =
        updateController.downloadAndInstall(version, downloadUrl)

    fun openInstallPermissionSettings() = updateController.openInstallPermissionSettings()

    fun installDownloadedUpdate() = updateController.installDownloadedUpdate()

    fun setOpenAppRefresh(enabled: Boolean) = launch { refreshStore.setOpenAppRefresh(enabled) }

    fun setRetryOnFailure(enabled: Boolean) = launch { refreshStore.setRetryOnFailure(enabled) }

    fun setThemeMode(mode: AppThemeMode) = launch { displayStore.setThemeMode(mode) }

    fun setThemeFamily(family: ai.routin.mytoken.core.ui.MyTokenThemeFamily) =
        launch { displayStore.setThemeFamily(family) }

    fun setDecoration(decoration: ai.routin.mytoken.core.ui.MyTokenDecoration) =
        launch { displayStore.setDecoration(decoration) }

    /** 先落盘再切换 alias；alias 应用失败时下次启动自愈会按设置纠正。 */
    fun setAppIcon(variant: AppIconVariant) = launch {
        displayStore.setAppIcon(variant)
        appIconChanger.apply(variant)
    }

    fun setUsageCardDensity(density: ai.routin.mytoken.domain.model.UsageCardDensity) =
        launch { displayStore.setUsageCardDensity(density) }

    fun setShowDisabledCredentials(enabled: Boolean) =
        launch { displayStore.setShowDisabledCredentials(enabled) }

    fun setDefaultExpandGroups(enabled: Boolean) =
        launch { displayStore.setDefaultExpandGroups(enabled) }

    fun setShowUsageProgress(enabled: Boolean) =
        launch { displayStore.setShowUsageProgress(enabled) }

    fun setShowBalance(enabled: Boolean) = launch { displayStore.setShowBalance(enabled) }

    fun setShowResetTime(enabled: Boolean) = launch { displayStore.setShowResetTime(enabled) }

    fun setNotificationsEnabled(enabled: Boolean) =
        launch { notificationStore.setNotificationsEnabled(enabled) }

    fun setAlertThresholds(lowPercent: Int, highPercent: Int) =
        launch { notificationStore.setThresholds(lowPercent, highPercent) }

    fun setCredentialFailureAlertsEnabled(enabled: Boolean) =
        launch { notificationStore.setCredentialFailureAlertsEnabled(enabled) }

    /** 匿名使用统计开关：先持久化再通知上报器立即尝试（关闭时上报器不会发请求）。 */
    fun setUsageAnalyticsEnabled(enabled: Boolean) = launch {
        updateStore.setUsageAnalyticsEnabled(enabled)
        onUsageAnalyticsEnabledChanged(enabled)
    }

    fun setGitHubToken(token: String) {
        val normalized = token.trim()
        if (normalized.isEmpty()) return
        launch {
            gitHubToken.value = try {
                gitHubTokenStore.saveToken(normalized)
                GitHubTokenUiState(mask = gitHubTokenStore.tokenMask())
            } catch (_: Exception) {
                GitHubTokenUiState(
                    mask = gitHubToken.value.mask,
                    error = "GitHub 令牌保存失败，请重试",
                )
            }
        }
    }

    fun removeGitHubToken() = launch {
        gitHubToken.value = try {
            gitHubTokenStore.clearToken()
            GitHubTokenUiState()
        } catch (_: Exception) {
            GitHubTokenUiState(
                mask = gitHubToken.value.mask,
                error = "GitHub 令牌移除失败，请重试",
            )
        }
    }

    private fun loadGitHubTokenMask() {
        launch {
            gitHubToken.value = try {
                GitHubTokenUiState(mask = gitHubTokenStore.tokenMask())
            } catch (_: Exception) {
                GitHubTokenUiState(error = "GitHub 令牌读取失败")
            }
        }
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
