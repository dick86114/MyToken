package ai.routin.mytoken

import ai.routin.mytoken.core.alerts.AlertThresholds
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.feature.credentials.CredentialEditorScreen
import ai.routin.mytoken.feature.credentials.CredentialEditorViewModel
import ai.routin.mytoken.feature.credentials.CredentialListScreen
import ai.routin.mytoken.feature.credentials.CredentialListViewModel
import ai.routin.mytoken.feature.home.CredentialDeleteDialog
import ai.routin.mytoken.feature.home.HomeScreen
import ai.routin.mytoken.feature.home.HomeViewModel
import ai.routin.mytoken.feature.home.CredentialDetailScreen
import ai.routin.mytoken.feature.settings.AppUpdateUiState
import ai.routin.mytoken.feature.settings.SettingsScreen
import ai.routin.mytoken.feature.settings.SettingsViewModel
import ai.routin.mytoken.feature.settings.UpdateChangelogDialog
import ai.routin.mytoken.feature.settings.UpdateChangelogPromptViewModel
import ai.routin.mytoken.feature.settings.UsageAnalyticsPromptDialog
import ai.routin.mytoken.feature.settings.UsageAnalyticsPromptViewModel
import ai.routin.mytoken.feature.serversync.ServerSyncPhase
import ai.routin.mytoken.feature.serversync.ServerSyncScreen
import ai.routin.mytoken.feature.serversync.ServerSyncViewModel
import ai.routin.mytoken.feature.transfer.ImportConflictMode
import ai.routin.mytoken.feature.transfer.TransferCompletedScreen
import ai.routin.mytoken.feature.transfer.TransferPreviewScreen
import ai.routin.mytoken.feature.transfer.TransferScannerScreen
import ai.routin.mytoken.feature.transfer.TransferUiState
import ai.routin.mytoken.feature.transfer.TransferViewModel
import ai.routin.mytoken.core.ui.MyTokenEdgeDrawerHost
import ai.routin.mytoken.core.ui.MyTokenEdgeDrawerSide
import ai.routin.mytoken.core.ui.MyTokenLayoutMode
import ai.routin.mytoken.core.ui.MyTokenRadius
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.rememberMyTokenLayoutMode
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import android.widget.Toast
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 首页 + 详情/编辑/迁移的轻量返回栈。 */
sealed interface AppScreen {
    data object Home : AppScreen
    data class Detail(val credentialId: UUID) : AppScreen
    data class Editor(val credentialId: UUID?) : AppScreen
    data object Transfer : AppScreen
    data object ServerSync : AppScreen
}

/** 首页卡片末尾的两个凭证入口；都从底部滑入。 */
private enum class HomeCredentialSheet { Add, Manage }

/**
 * 首页是唯一主轴；凭证与设置分别从左右两侧以工具抽屉浮出。
 * 详情、编辑和迁移仍使用轻量返回栈，保证系统返回键语义清晰。
 */
@Composable
fun MyTokenApp(
    graph: AppGraph,
    appVersion: String,
    versionInfo: AppVersionInfo = AppVersionInfo(
        versionName = appVersion,
        versionCode = 0L,
        isFreshInstall = true,
    ),
    notificationPermissionGranted: Boolean = true,
    onRequestNotificationPermission: () -> Unit = {},
    openCredentialId: UUID? = null,
    onOpenCredentialConsumed: () -> Unit = {},
    /** 仅 debug 包使用：通过 adb extra 强制展示更新提示，便于截图与验收。 */
    debugForceUpdate: Boolean = false,
    /** 仅 debug 包使用：屏蔽真实更新检查，便于截取“无更新”状态。 */
    debugSuppressUpdate: Boolean = false,
    /** 仅 debug 包使用：强制展示/隐藏更新后更新日志弹窗，便于截图与验收。 */
    debugForceChangelog: Boolean = false,
    debugSuppressChangelog: Boolean = false,
) {
    var screen by remember { mutableStateOf<AppScreen>(AppScreen.Home) }
    var drawerSide by remember { mutableStateOf<MyTokenEdgeDrawerSide?>(null) }
    var homeSheet by remember { mutableStateOf<HomeCredentialSheet?>(null) }
    var pageDirection by remember { mutableIntStateOf(1) }
    val homeScrollStates = ai.routin.mytoken.feature.home.rememberHomeScrollStates()
    val backStack = remember { mutableStateListOf<AppScreen>() }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    // 长按「关于」导出诊断日志：真机不方便连 adb 时也能把日志发出来。
    val logExportController = remember {
        ai.routin.mytoken.diagnostics.LogExportController(
            context = context.applicationContext,
            scope = scope,
        )
    }
    val logExportState by logExportController.state.collectAsState()

    fun navigate(target: AppScreen) {
        pageDirection = 1
        drawerSide = null
        homeSheet = null
        backStack.add(screen)
        screen = target
    }

    fun goBack() {
        pageDirection = -1
        drawerSide = null
        homeSheet = null
        screen = backStack.removeLastOrNull() ?: AppScreen.Home
    }

    val drawerIsVisible = screen == AppScreen.Home && drawerSide != null
    BackHandler(enabled = drawerIsVisible || backStack.isNotEmpty()) {
        if (drawerIsVisible) {
            drawerSide = null
        } else {
            goBack()
        }
    }

    val homeViewModel = remember {
            HomeViewModel(
                repository = graph.credentialRepository,
                refreshUseCase = graph.refreshUseCase,
                credentialOrderIds = graph.credentialOrderStore.order,
                usageCardDensityFlow = graph.displaySettingsStore.settings
                    .map { it.usageCardDensity },
                onUsageCardDensityChange = { density ->
                    graph.displaySettingsStore.setUsageCardDensity(density)
                },
                onCredentialOrderChange = graph.credentialOrderStore::saveOrder,
                refreshOnStart = false,
                // Foreground refresh is the only live trigger today (no periodic
                // WorkManager scheduling yet); dispatch after its states settle.
                onRefreshCompleted = {
                    withContext(Dispatchers.IO) {
                        graph.usageAlertDispatcher.dispatchAfterRefresh()
                    }
                },
            )
    }

    // Lifecycle-aware freshness ticker: relative-time labels re-render every
    // 30s while the activity is resumed, and the ticker is paused while the
    // app is in the background. The tick loop itself runs off the main
    // dispatcher so it never keeps the main looper (or test idle detection) busy.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(homeViewModel, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> homeViewModel.setNowTickEnabled(true)
                Lifecycle.Event.ON_PAUSE -> homeViewModel.setNowTickEnabled(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val credentialListViewModel = remember {
        CredentialListViewModel(
            repository = graph.credentialRepository,
            orderStore = graph.credentialOrderStore,
            alertThresholdStore = graph.credentialAlertThresholdStore,
            deletionUseCase = graph.credentialDeletionUseCase,
        )
    }
    val settingsViewModel = remember {
        SettingsViewModel(
            refreshStore = graph.refreshSettingsStore,
            displayStore = graph.displaySettingsStore,
            notificationStore = graph.notificationSettingsStore,
            updateStore = graph.updateSettingsStore,
            gitHubTokenStore = graph.gitHubTokenStore,
            updateController = graph.appUpdateController,
            appIconChanger = graph.launcherIconController,
            onUsageAnalyticsEnabledChanged = { enabled ->
                // 仅在用户打开开关时立即尝试上报一次；关闭后不再发请求。
                if (enabled) graph.triggerUsageAnalyticsOnEnable()
            },
        )
    }
    // 用真正的 ViewModel 跨配置变化（旋转/折叠/分屏）保留弹窗与引导状态；
    // 重建后不会再次 claim，也不会重复写决定。
    val usageAnalyticsPromptViewModel: UsageAnalyticsPromptViewModel = viewModel(
        factory = remember(graph) {
            viewModelFactory {
                initializer {
                    UsageAnalyticsPromptViewModel(graph.usageAnalyticsPromptStore)
                }
            }
        },
    )
    // 更新后更新日志弹窗同样由真正的 ViewModel 跨配置变化保留：重建不重放、不再 claim。
    // debug 标志进入 key：warm 状态下 onNewIntent 切换调试开关时重建判定实例并立即生效；
    // release 包两个标志恒为 false，key 保持稳定，行为与普通 ViewModel 一致。
    val updateChangelogViewModel: UpdateChangelogPromptViewModel = viewModel(
        key = "UpdateChangelogPromptViewModel:$debugForceChangelog:$debugSuppressChangelog",
        factory = remember(graph, versionInfo, debugForceChangelog, debugSuppressChangelog) {
            viewModelFactory {
                initializer {
                    UpdateChangelogPromptViewModel(
                        store = graph.updateChangelogPromptStore,
                        repository = graph.updateChangelogRepository,
                        currentVersionCode = versionInfo.versionCode,
                        currentVersionName = versionInfo.versionName,
                        isFreshInstall = versionInfo.isFreshInstall,
                        forceShow = debugForceChangelog,
                        suppress = debugSuppressChangelog,
                    )
                }
            }
        },
    )
    var usageAnalyticsGuideRequested by remember { mutableStateOf(false) }

    val homeState by homeViewModel.state.collectAsStateWithLifecycle()
    val usageCardDensity by homeViewModel.usageCardDensity.collectAsStateWithLifecycle()
    val listState by credentialListViewModel.state.collectAsStateWithLifecycle()
    val settingsState by settingsViewModel.state.collectAsStateWithLifecycle()
    val usageAnalyticsPromptState by usageAnalyticsPromptViewModel.state
        .collectAsStateWithLifecycle()
    val updateChangelogState by updateChangelogViewModel.state
        .collectAsStateWithLifecycle()
    // 详情页实时展示每凭证阈值覆盖；DataStore flow 变化会直接触发重组。
    val alertThresholdOverrides by graph.credentialAlertThresholdStore.overrides
        .collectAsStateWithLifecycle(initialValue = emptyMap<UUID, AlertThresholds>())
    val updateState by settingsViewModel.updateState.collectAsStateWithLifecycle()
    val releaseHistoryState by settingsViewModel.releaseHistoryState.collectAsStateWithLifecycle()
    val pendingUpdateVersion = when (val update = updateState) {
        is AppUpdateUiState.Available -> update.version
        is AppUpdateUiState.Downloading -> update.version
        is AppUpdateUiState.NeedsInstallPermission -> update.version
        is AppUpdateUiState.ReadyToInstall -> update.version
        else -> null
    }
    val debugUpdateVersion = if (debugForceUpdate) "9.9.9" else null
    val effectiveUpdateVersion = when {
        debugSuppressUpdate -> null
        debugUpdateVersion != null -> debugUpdateVersion
        else -> pendingUpdateVersion
    }
    val pendingUpdateNotes = (updateState as? AppUpdateUiState.Available)?.releaseNotes
    val isUpdateDownloading = updateState is AppUpdateUiState.Downloading
    val updateDownloadProgress = (updateState as? AppUpdateUiState.Downloading)?.progress
    val isUpdateReadyToInstall =
        updateState is AppUpdateUiState.ReadyToInstall ||
            updateState is AppUpdateUiState.NeedsInstallPermission
    val isUpdateNeedsInstallPermission =
        updateState is AppUpdateUiState.NeedsInstallPermission
    val pendingUpdateConfirmLabel = when (updateState) {
        is AppUpdateUiState.ReadyToInstall,
        is AppUpdateUiState.NeedsInstallPermission,
        -> "安装更新"
        else -> "下载并安装"
    }
    val confirmPendingUpdate: () -> Unit = when (val update = updateState) {
        is AppUpdateUiState.Available -> {
            { settingsViewModel.downloadAndInstall(update.version, update.downloadUrl) }
        }
        is AppUpdateUiState.ReadyToInstall,
        is AppUpdateUiState.NeedsInstallPermission,
        -> {
            { settingsViewModel.installDownloadedUpdate() }
        }
        else -> {
            {}
        }
    }

    LaunchedEffect(settingsState.isLoading) {
        if (settingsState.isLoading) return@LaunchedEffect
        // 屏幕旋转、折叠屏展开会重建 Activity 并让设置重新经历加载态；
        // 打开应用刷新由进程级闸门控制，每次进程只触发一次，避免配置变化引发全量刷新。
        if (graph.openAppRefreshGate.consume(settingsState.refresh.openAppRefresh)) {
            homeViewModel.refreshAll(settingsState.refresh.retryOnFailure)
        }
    }

    // 匿名使用统计：默认关闭，应用启动后非阻塞在 IO 协程尝试一次；不阻塞启动与更新检查。
    LaunchedEffect(Unit) {
        graph.startUsageAnalyticsOnLaunch()
    }

    // 主界面可见、设置加载完成且无抽屉/弹层/凭证深链遮挡时：更新日志弹窗优先判定一次。
    val baseHostReady = !settingsState.isLoading &&
        screen == AppScreen.Home &&
        drawerSide == null &&
        homeSheet == null &&
        openCredentialId == null
    LaunchedEffect(baseHostReady, updateChangelogViewModel) {
        if (baseHostReady) {
            updateChangelogViewModel.onHostReady()
        }
    }
    // 匿名使用统计引导与更新日志弹窗串行互斥：更新日志判定完成且不可见后才放行，
    // 避免两个自动弹窗叠放；全新安装不弹更新日志，仍按既有规则触发统计引导。
    val usageAnalyticsPromptHostReady = baseHostReady &&
        updateChangelogState.decisionCompleted &&
        !updateChangelogState.visible
    LaunchedEffect(usageAnalyticsPromptHostReady) {
        if (usageAnalyticsPromptHostReady) {
            usageAnalyticsPromptViewModel.onHostReady()
        }
    }
    // 用户同意后：回到首页并打开右侧设置抽屉，再自动展开「更新设置」并定位开关。
    LaunchedEffect(usageAnalyticsPromptState.guideRequestId) {
        if (usageAnalyticsPromptState.guideRequestId > 0) {
            pageDirection = 1
            homeSheet = null
            backStack.clear()
            screen = AppScreen.Home
            usageAnalyticsGuideRequested = true
            drawerSide = MyTokenEdgeDrawerSide.End
        }
    }

    val layoutMode = rememberMyTokenLayoutMode()

    suspend fun deleteCredential(target: Credential): Boolean = try {
        // 统一删除用例：仓库删除成功后才清理排序/置顶与提醒阈值覆盖等附属状态。
        graph.credentialDeletionUseCase.delete(target.id)
        homeViewModel.refreshAll()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        Toast.makeText(context, "删除失败，请重试", Toast.LENGTH_SHORT).show()
        false
    }

    LaunchedEffect(openCredentialId) {
        openCredentialId?.let { credentialId ->
            pageDirection = 1
            drawerSide = null
            screen = AppScreen.Detail(credentialId)
            backStack.clear()
            onOpenCredentialConsumed()
        }
    }

    AnimatedContent(
        targetState = screen,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val forward = pageDirection >= 0
            val enter = slideInHorizontally(
                animationSpec = spring(
                    dampingRatio = 1f,
                    stiffness = Spring.StiffnessMedium,
                ),
                initialOffsetX = { width -> if (forward) width else -width / 6 },
            ) + fadeIn(animationSpec = tween(durationMillis = 180))
            val exit = slideOutHorizontally(
                animationSpec = spring(
                    dampingRatio = 1f,
                    stiffness = Spring.StiffnessMedium,
                ),
                targetOffsetX = { width -> if (forward) -width / 6 else width },
            ) + fadeOut(animationSpec = tween(durationMillis = 140))
            enter togetherWith exit
        },
        label = "appScreenTransition",
    ) { current ->
        when (current) {
        AppScreen.Home -> {
            MyTokenEdgeDrawerHost(
                drawerSide = drawerSide,
                onDismissRequest = { drawerSide = null },
                startDrawer = {
                    CredentialListScreen(
                        state = listState,
                        layoutMode = MyTokenLayoutMode.Compact,
                        drawerMode = true,
                        onToggleEnabled = credentialListViewModel::toggleEnabled,
                        onMove = credentialListViewModel::move,
                        onEditCredential = { id -> navigate(AppScreen.Editor(id)) },
                        onRequestDelete = credentialListViewModel::requestDelete,
                        onDismissDelete = credentialListViewModel::dismissDelete,
                        onConfirmDelete = credentialListViewModel::confirmDelete,
                        onImportFromMac = { navigate(AppScreen.Transfer) },
                        onAddManually = { navigate(AppScreen.Editor(null)) },
                    )
                },
                endDrawer = {
                    SettingsScreen(
                        state = settingsState,
                        layoutMode = MyTokenLayoutMode.Compact,
                        drawerMode = true,
                        appVersion = appVersion,
                        updateState = updateState,
                        releaseHistoryState = releaseHistoryState,
                        onOpenAppRefreshChange = settingsViewModel::setOpenAppRefresh,
                        onRetryOnFailureChange = settingsViewModel::setRetryOnFailure,
                        onThemeModeChange = settingsViewModel::setThemeMode,
                        onThemeFamilyChange = settingsViewModel::setThemeFamily,
                        onDecorationChange = settingsViewModel::setDecoration,
                        onAppIconChange = settingsViewModel::setAppIcon,
                        onOpenTransfer = { navigate(AppScreen.Transfer) },
                        onOpenServerSync = { navigate(AppScreen.ServerSync) },
                        onCredentialFailureAlertsChange = settingsViewModel::setCredentialFailureAlertsEnabled,
                        onNotificationsEnabledChange = settingsViewModel::setNotificationsEnabled,
                        onAlertThresholdsChange = settingsViewModel::setAlertThresholds,
                        notificationPermissionGranted = notificationPermissionGranted,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        onCheckForUpdates = settingsViewModel::checkForUpdates,
                        onLoadReleaseHistory = settingsViewModel::loadReleaseHistory,
                        onLoadCachedReleaseHistory = settingsViewModel::loadCachedReleaseHistory,
                        onDownloadAndInstall = settingsViewModel::downloadAndInstall,
                        onOpenInstallPermissionSettings = settingsViewModel::openInstallPermissionSettings,
                        onInstallDownloadedUpdate = settingsViewModel::installDownloadedUpdate,
                        onGitHubTokenSave = settingsViewModel::setGitHubToken,
                        onGitHubTokenRemove = settingsViewModel::removeGitHubToken,
                        onUsageAnalyticsEnabledChange = settingsViewModel::setUsageAnalyticsEnabled,
                        logExportState = logExportState,
                        onExportLogs = logExportController::export,
                        onShareLogs = logExportController::share,
                        onDismissLogExport = logExportController::dismiss,
                        onClose = { drawerSide = null },
                        usageAnalyticsGuideRequested = usageAnalyticsGuideRequested,
                        onUsageAnalyticsGuideFinished = {
                            usageAnalyticsGuideRequested = false
                            usageAnalyticsPromptViewModel.onGuideFinished()
                        },
                    )
                },
            ) {
                HomeScreen(
                    state = homeState,
                    layoutMode = layoutMode,
                    usageCardDensity = usageCardDensity,
                    onSelectUsageCardDensity = { density ->
                        homeViewModel.setUsageCardDensity(density)
                    },
                    onRefreshAll = {
                        homeViewModel.refreshAll(settingsState.refresh.retryOnFailure)
                    },
                    onRefreshCredential = { id ->
                        homeState.groups.flatMap { it.cards }
                            .firstOrNull { it.credential.id == id }
                            ?.let { homeViewModel.refreshCredential(it.credential) }
                    },
                    onRetryCredential = { id ->
                        val credential = homeState.groups.flatMap { it.cards }
                            .firstOrNull { it.credential.id == id }
                            ?.credential
                        credential?.let {
                            homeViewModel.refreshCredential(it)
                        }
                    },
                    onOpenCredential = { id -> navigate(AppScreen.Detail(id)) },
                    onImportFromMac = { navigate(AppScreen.Transfer) },
                    onAddManually = { homeSheet = HomeCredentialSheet.Add },
                    onOpenCredentials = { drawerSide = MyTokenEdgeDrawerSide.Start },
                    onManageCredentials = { homeSheet = HomeCredentialSheet.Manage },
                    onOpenSettings = { drawerSide = MyTokenEdgeDrawerSide.End },
                    hasUpdateAvailable = effectiveUpdateVersion != null,
                    updateVersion = effectiveUpdateVersion,
                    updateReleaseNotes = pendingUpdateNotes,
                    updateConfirmLabel = pendingUpdateConfirmLabel,
                    isUpdateDownloading = isUpdateDownloading,
                    updateDownloadProgress = updateDownloadProgress,
                    isUpdateReadyToInstall = isUpdateReadyToInstall,
                    isUpdateNeedsInstallPermission = isUpdateNeedsInstallPermission,
                    onConfirmUpdate = confirmPendingUpdate,
                    homeScrollStates = homeScrollStates,
                    globalAlertThresholds = AlertThresholds(
                        lowPercent = settingsState.notifications.lowThresholdPercent,
                        highPercent = settingsState.notifications.highThresholdPercent,
                    ),
                    alertThresholdOverrides = alertThresholdOverrides,
                    onReorderCredentials = homeViewModel::reorderCredentials,
                    onEditCredential = { id -> navigate(AppScreen.Editor(id)) },
                    onDeleteCredential = { id ->
                        homeState.groups
                            .flatMap { it.cards }
                            .firstOrNull { it.credential.id == id }
                            ?.let { target ->
                                scope.launch { deleteCredential(target.credential) }
                            }
                    },
                )            }
        }

        is AppScreen.Detail -> {
            val card = homeState.groups
                .flatMap { it.cards }
                .firstOrNull { it.credential.id == current.credentialId }
            var deletionTarget by remember(current.credentialId) {
                mutableStateOf<Credential?>(null)
            }
            CredentialDetailScreen(
                card = card,
                globalAlertThresholds = AlertThresholds(
                    lowPercent = settingsState.notifications.lowThresholdPercent,
                    highPercent = settingsState.notifications.highThresholdPercent,
                ),
                alertThresholdOverride = alertThresholdOverrides[current.credentialId],
                onBack = { goBack() },
                onRefresh = { card?.let { homeViewModel.refreshCredential(it.credential) } },
                onEdit = { navigate(AppScreen.Editor(current.credentialId)) },
                onDelete = { deletionTarget = card?.credential },
            )
            deletionTarget?.let { target ->
                CredentialDeleteDialog(
                    target = target,
                    onDismiss = { deletionTarget = null },
                    onConfirm = {
                        deletionTarget = null
                        scope.launch {
                            // 失败时保留当前详情页并展示错误提示，不提前回首页。
                            if (deleteCredential(target)) {
                                pageDirection = -1
                                drawerSide = null
                                screen = AppScreen.Home
                                backStack.clear()
                            }
                        }
                    },
                )
            }
        }

        is AppScreen.Editor -> {
            CredentialEditorRoute(
                graph = graph,
                credentialId = current.credentialId,
                globalAlertThresholds = AlertThresholds(
                    lowPercent = settingsState.notifications.lowThresholdPercent,
                    highPercent = settingsState.notifications.highThresholdPercent,
                ),
                layoutMode = layoutMode,
                topBarStatusPadding = true,
                onBack = { goBack() },
                onSaved = {
                    homeViewModel.refreshAfterExternalChange()
                    goBack()
                },
            )
        }

        AppScreen.ServerSync -> {
            val serverSyncViewModel = remember {
                ServerSyncViewModel(graph.serverSyncRepository, graph.serverSyncSettingsStore)
            }
            val serverSyncState by serverSyncViewModel.state.collectAsStateWithLifecycle()
            DisposableEffect(serverSyncViewModel) {
                onDispose { serverSyncViewModel.cancel() }
            }
            LaunchedEffect(Unit) {
                serverSyncViewModel.onAppear()
            }
            LaunchedEffect(serverSyncState.phase, serverSyncState.applyResult) {
                if (serverSyncState.phase == ServerSyncPhase.COMPLETED) {
                    homeViewModel.refreshAfterExternalChange()
                }
            }
            ServerSyncScreen(
                state = serverSyncState,
                layoutMode = layoutMode,
                onAddressChange = serverSyncViewModel::onAddressChange,
                onUsernameChange = serverSyncViewModel::onUsernameChange,
                onPasswordChange = serverSyncViewModel::onPasswordChange,
                onTogglePasswordVisibility = serverSyncViewModel::togglePasswordVisibility,
                onRememberPasswordChange = serverSyncViewModel::onRememberPasswordChange,
                onConnect = serverSyncViewModel::startConnect,
                onReturnToForm = serverSyncViewModel::returnToForm,
                onModeChange = serverSyncViewModel::onModeChange,
                onApply = serverSyncViewModel::apply,
                onDirectionChange = serverSyncViewModel::onDirectionChange,
                onDone = {
                    serverSyncViewModel.cancel()
                    goBack()
                },
                onClose = {
                    serverSyncViewModel.cancel()
                    goBack()
                },
            )
        }

        AppScreen.Transfer -> {
            val transferViewModel = remember {
                TransferViewModel(graph.transferRepository)
            }
            val transferState by transferViewModel.state.collectAsStateWithLifecycle()
            when (val state = transferState) {
                is TransferUiState.Idle -> TransferScannerScreen(
                    isActive = true,
                    layoutMode = layoutMode,
                    onQrCodeScanned = transferViewModel::onQrCodeScanned,
                    onCancel = { goBack() },
                )
                is TransferUiState.Connecting, is TransferUiState.Importing -> Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text(text = if (state is TransferUiState.Connecting) "连接中…" else "导入中…")
                }
                is TransferUiState.PreviewReady -> TransferPreviewScreen(
                    state = state,
                    layoutMode = layoutMode,
                    onConfirm = { mode: ImportConflictMode -> transferViewModel.confirmImport(mode) },
                    onCancel = transferViewModel::cancel,
                )
                is TransferUiState.Completed -> {
                    LaunchedEffect(state) {
                        homeViewModel.refreshAfterExternalChange()
                    }
                    TransferCompletedScreen(
                        summary = state.summary,
                        layoutMode = layoutMode,
                        onDone = { goBack() },
                    )
                }
                is TransferUiState.Failed -> Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(text = state.message, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = transferViewModel::cancel) {
                        Text(text = "返回")
                    }
                }
            }
        }
        }
    }

    when (homeSheet) {
        HomeCredentialSheet.Add -> HomeCredentialSheet(
            heightFraction = 0.92f,
            testTag = "home_sheet_add",
            onDismiss = { homeSheet = null },
        ) { dismiss ->
            CredentialEditorRoute(
                graph = graph,
                credentialId = null,
                globalAlertThresholds = AlertThresholds(
                    lowPercent = settingsState.notifications.lowThresholdPercent,
                    highPercent = settingsState.notifications.highThresholdPercent,
                ),
                layoutMode = layoutMode,
                topBarStatusPadding = false,
                onBack = { dismiss { } },
                onSaved = {
                    homeViewModel.refreshAfterExternalChange()
                    dismiss { }
                },
            )
        }

        HomeCredentialSheet.Manage -> HomeCredentialSheet(
            heightFraction = 0.88f,
            testTag = "home_sheet_manage",
            onDismiss = { homeSheet = null },
        ) { dismiss ->
            CredentialListScreen(
                state = listState,
                layoutMode = MyTokenLayoutMode.Compact,
                drawerMode = true,
                applyWindowInsets = false,
                onToggleEnabled = credentialListViewModel::toggleEnabled,
                onMove = credentialListViewModel::move,
                onEditCredential = { id -> dismiss { navigate(AppScreen.Editor(id)) } },
                onRequestDelete = credentialListViewModel::requestDelete,
                onDismissDelete = credentialListViewModel::dismissDelete,
                onConfirmDelete = credentialListViewModel::confirmDelete,
                onImportFromMac = { dismiss { navigate(AppScreen.Transfer) } },
                onAddManually = { dismiss { homeSheet = HomeCredentialSheet.Add } },
            )
        }

        null -> Unit
    }

    UpdateChangelogDialog(
        visible = updateChangelogState.visible,
        donationVisible = updateChangelogState.donationVisible,
        currentVersionName = updateChangelogState.currentVersionName,
        previousVersionName = updateChangelogState.previousVersionName,
        content = updateChangelogState.content,
        onOpenDonation = updateChangelogViewModel::openDonation,
        onCloseDonation = updateChangelogViewModel::closeDonation,
        onDismiss = updateChangelogViewModel::dismiss,
    )

    UsageAnalyticsPromptDialog(
        visible = usageAnalyticsPromptState.visible,
        onAccept = usageAnalyticsPromptViewModel::accept,
        onDecline = usageAnalyticsPromptViewModel::decline,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeCredentialSheet(
    heightFraction: Float,
    testTag: String,
    onDismiss: () -> Unit,
    content: @Composable ((after: () -> Unit) -> Unit) -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val dismissThen: ((after: () -> Unit) -> Unit) = { after ->
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            onDismiss()
            after()
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.overlay,
        shape = RoundedCornerShape(
            topStart = MyTokenRadius.sheetTop,
            topEnd = MyTokenRadius.sheetTop,
        ),
        dragHandle = {
            Box(modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)) {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(MyTokenRadius.pill))
                        .background(colors.line),
                )
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(heightFraction)
                .testTag(testTag),
        ) {
            content(dismissThen)
        }
    }
}

@Composable
private fun CredentialEditorRoute(
    graph: AppGraph,
    credentialId: UUID?,
    globalAlertThresholds: AlertThresholds,
    layoutMode: MyTokenLayoutMode,
    topBarStatusPadding: Boolean,
    onBack: () -> Unit,
    onSaved: () -> Unit,
) {
    val editorViewModel = remember(credentialId) {
        CredentialEditorViewModel(
            repository = graph.credentialRepository,
            providers = graph.providers,
            alertThresholdStore = graph.credentialAlertThresholdStore,
            globalAlertThresholds = globalAlertThresholds,
            credentialId = credentialId,
        )
    }
    val editorState by editorViewModel.state.collectAsStateWithLifecycle()
    CredentialEditorScreen(
        state = editorState,
        layoutMode = layoutMode,
        topBarStatusPadding = topBarStatusPadding,
        onBack = onBack,
        onProviderChange = editorViewModel::setProviderId,
        onNameChange = editorViewModel::setName,
        onApiKeyChange = editorViewModel::setApiKey,
        onAccessKeyIDChange = editorViewModel::setAccessKeyID,
        onSecretAccessKeyChange = editorViewModel::setSecretAccessKey,
        onRegionChange = editorViewModel::setRegion,
        onBaseURLChange = editorViewModel::setBaseURL,
        onUserIDChange = editorViewModel::setUserID,
        onXiaomiUsageKindChange = editorViewModel::setXiaomiUsageKind,
        onWebsiteURLChange = editorViewModel::setWebsiteURL,
        onBalanceWarningThresholdChange = editorViewModel::setBalanceWarningThreshold,
        onWorkspaceIDChange = editorViewModel::setWorkspaceID,
        onCustomAlertThresholdChange = editorViewModel::setCustomAlertThresholdEnabled,
        onAlertThresholdRangeChange = editorViewModel::setAlertThresholdRange,
        onToggleSecretVisible = editorViewModel::toggleSecretVisible,
        onTestConnection = editorViewModel::testConnection,
        onSave = editorViewModel::save,
        onConfirmPlainHttpSave = editorViewModel::confirmPlainHttpSave,
        onCancelPlainHttpSave = editorViewModel::dismissPlainHttpConfirmation,
    )
    if (editorState.saveCompleted) {
        LaunchedEffect(editorState.saveCompleted) {
            onSaved()
        }
    }
}
