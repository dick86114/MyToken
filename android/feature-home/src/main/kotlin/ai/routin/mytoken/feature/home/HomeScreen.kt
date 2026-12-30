package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.alerts.AlertThresholds
import ai.routin.mytoken.core.ui.MyTokenAdaptiveContent
import ai.routin.mytoken.core.ui.MyTokenBrandMark
import ai.routin.mytoken.core.ui.MyTokenButton
import ai.routin.mytoken.core.ui.MyTokenButtonTone
import ai.routin.mytoken.core.ui.MyTokenLayoutMode
import ai.routin.mytoken.core.ui.MyTokenMotion
import ai.routin.mytoken.core.ui.MyTokenRadius
import ai.routin.mytoken.core.ui.MyTokenSize
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenUpdateDialog
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.findMyTokenActivity
import ai.routin.mytoken.core.ui.rememberMyTokenMotionEnabled
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
import ai.routin.mytoken.domain.usage.RefreshStatus
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    onRefreshAll: () -> Unit,
    onRefreshCredential: (UUID) -> Unit,
    onRetryCredential: (UUID) -> Unit = onRefreshCredential,
    onOpenCredential: (UUID) -> Unit,
    onImportFromMac: () -> Unit,
    onAddManually: () -> Unit,
    onOpenCredentials: () -> Unit = {},
    onManageCredentials: () -> Unit = onOpenCredentials,
    onOpenSettings: () -> Unit = {},
    hasUpdateAvailable: Boolean = false,
    updateVersion: String? = null,
    updateReleaseNotes: String? = null,
    updateConfirmLabel: String = "下载并安装",
    isUpdateDownloading: Boolean = false,
    updateDownloadProgress: Float? = null,
    isUpdateReadyToInstall: Boolean = false,
    isUpdateNeedsInstallPermission: Boolean = false,
    onConfirmUpdate: () -> Unit = onOpenSettings,
    layoutMode: MyTokenLayoutMode = MyTokenLayoutMode.Compact,
    usageCardDensity: UsageCardDensity = UsageCardDensity.FULL,
    onToggleUsageCardDensity: () -> Unit = {},
    /** 三档直接选择（极简/简洁/完整）；未提供时沿用旧的二段 toggle 回调。 */
    onSelectUsageCardDensity: ((UsageCardDensity) -> Unit)? = null,
    homeScrollStates: HomeScrollStates = rememberHomeScrollStates(),
    globalAlertThresholds: AlertThresholds = AlertThresholds.DEFAULT,
    alertThresholdOverrides: Map<UUID, AlertThresholds> = emptyMap(),
    onEditCredential: (UUID) -> Unit = {},
    onDeleteCredential: (UUID) -> Unit = {},
    /** Commits a full-list drag move using indices into [HomeUiState.cards]. */
    onReorderCredentials: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    var selectedProvider by remember { mutableStateOf<ProviderId?>(null) }
    val allCards = remember(state.cards) {
        state.cards.filter { it.status != RefreshStatus.Disabled }
    }
    val providerCounts = remember(allCards) {
        allCards.groupingBy { it.credential.providerId }.eachCount()
    }
    val visibleProviders = remember(state.groups, providerCounts) {
        state.groups.map { it.providerId }.filter { (providerCounts[it] ?: 0) > 0 }
    }
    val visibleCards = remember(allCards, selectedProvider) {
        selectedProvider
            ?.let { provider -> allCards.filter { it.credential.providerId == provider } }
            ?: allCards
    }
    // 固定导航收起后展示与报告一致的摘要；报警凭证的供应商 logo 横向跟随。
    val reportFindings = remember(allCards) { homeReportFindings(allCards) }
    val navHeadlineCount = if (reportFindings.isEmpty()) allCards.size else reportFindings.size
    val navSummaryTone = remember(reportFindings) { homeReportTone(reportFindings) }
    val navSummaryTail = remember(reportFindings) { homeReportTail(reportFindings) }
    val navAlertProviders = remember(reportFindings) {
        reportFindings.map { it.providerId }.distinct().take(4)
    }

    val motionEnabled = rememberMyTokenMotionEnabled()
    val scope = rememberCoroutineScope()
    var highlightedCredentialId by remember { mutableStateOf<UUID?>(null) }
    var flashTick by remember { mutableIntStateOf(0) }
    var headerHeightPx by remember { mutableIntStateOf(0) }
    var rootHeightPx by remember { mutableFloatStateOf(0f) }
    var collapsedPx by remember { mutableFloatStateOf(0f) }
    var pullOffsetPx by remember { mutableFloatStateOf(0f) }
    var pullArmed by remember { mutableStateOf(false) }
    var pullTriggered by remember { mutableStateOf(false) }
    var pullSettleJob by remember { mutableStateOf<Job?>(null) }
    var pendingLocateId by remember { mutableStateOf<UUID?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateDownloadStarted by remember { mutableStateOf(false) }
    var shownUpdateVersion by remember { mutableStateOf<String?>(null) }
    var pagerHasUserInput by remember { mutableStateOf(false) }
    // 大屏右侧详情的选中项；折叠/旋转后仍保留，切回 compact 时交给现有整页详情。
    var wideDetailId by rememberSaveable { mutableStateOf<UUID?>(null) }
    // 手机完整模式拖拽卡浮层：渲染在分页语义容器外，跟随手指且不受条目回收影响。
    val fullListOverlay = remember { FullListDragOverlayState() }
    val pageAreaBounds = remember { mutableStateOf(Rect.Zero) }

    // 下载期间保持弹窗打开并展示进度；下载结束（成功或失败）后自动收起，
    // 但缺安装权限时保留弹窗，引导用户去系统授权。
    LaunchedEffect(showUpdateDialog, isUpdateDownloading, isUpdateNeedsInstallPermission) {
        if (!showUpdateDialog) {
            updateDownloadStarted = false
            return@LaunchedEffect
        }
        if (isUpdateDownloading) {
            updateDownloadStarted = true
        } else if (updateDownloadStarted) {
            if (!isUpdateNeedsInstallPermission) {
                showUpdateDialog = false
            }
            updateDownloadStarted = false
        }
    }

    // 折叠或旋转回普通手机宽度时，把已打开的侧栏详情交还给整页详情导航。
    LaunchedEffect(layoutMode, wideDetailId) {
        val id = wideDetailId
        if (layoutMode == MyTokenLayoutMode.Compact && id != null) {
            wideDetailId = null
            onOpenCredential(id)
        }
    }

    if (layoutMode != MyTokenLayoutMode.Compact) {
        // 右侧详情是浮层，系统返回先收起它，不离开首页。
        BackHandler(enabled = wideDetailId != null) {
            wideDetailId = null
        }
        // 大屏不再套 Scaffold：整窗渐变要画到状态栏、导航栏和左轨后面。
        // 系统栏避让由 WideHomeScreen 内部的 insets 处理。
        WideHomeScreen(
            state = state,
            allCards = allCards,
            visibleCards = visibleCards,
            providers = visibleProviders,
            providerCounts = providerCounts,
            selectedProvider = selectedProvider,
            onSelectProvider = {
                pendingLocateId = null
                selectedProvider = it
            },
            usageCardDensity = usageCardDensity,
            onToggleUsageCardDensity = onToggleUsageCardDensity,
            onSelectUsageCardDensity = onSelectUsageCardDensity,
            layoutMode = layoutMode,
            selectedDetailId = wideDetailId,
            onSelectDetail = { wideDetailId = it },
            onRefreshAll = onRefreshAll,
            onRefreshCredential = onRefreshCredential,
            onRetryCredential = onRetryCredential,
            onManageCredentials = onManageCredentials,
            onOpenSettings = onOpenSettings,
            onImportFromMac = onImportFromMac,
            onAddManually = onAddManually,
            globalAlertThresholds = globalAlertThresholds,
            alertThresholdOverrides = alertThresholdOverrides,
            onEditCredential = onEditCredential,
            onDeleteCredential = onDeleteCredential,
            hasUpdateAvailable = hasUpdateAvailable,
            onOpenUpdate = {
                shownUpdateVersion = updateVersion
                showUpdateDialog = true
            },
            homeScrollStates = homeScrollStates,
            modifier = Modifier.fillMaxSize(),
        )
        HomeUpdateDialogHost(
            show = showUpdateDialog,
            shownVersion = shownUpdateVersion,
            updateVersion = updateVersion,
            releaseNotes = updateReleaseNotes,
            confirmLabel = updateConfirmLabel,
            downloading = isUpdateDownloading,
            progress = updateDownloadProgress,
            readyToInstall = isUpdateReadyToInstall,
            needsInstallPermission = isUpdateNeedsInstallPermission,
            onConfirmUpdate = onConfirmUpdate,
            onDismiss = { if (!isUpdateDownloading) showUpdateDialog = false },
        )
        return
    }

    val density = LocalDensity.current
    val topNavHeightPx = with(density) { 60.dp.toPx() }
    val pullThresholdPx = with(density) { 56.dp.toPx() }
    val pullMaxPx = with(density) { 96.dp.toPx() }
    val pullHoldPx = with(density) { 56.dp.toPx() }
    val chromeVisible = !state.isLoading && allCards.isNotEmpty()
    val latestRefreshing by rememberUpdatedState(state.isRefreshingAll)
    val latestRefreshAll by rememberUpdatedState(onRefreshAll)
    // 刷新仍在后台进行，但用户一旦上滑就立即收起顶部指示器，避免它长期残留在页面顶端。
    fun dismissPullIndicator() {
        if (pullOffsetPx <= 0f && !pullTriggered) return
        pullSettleJob?.cancel()
        pullSettleJob = null
        pullTriggered = false
        pullOffsetPx = 0f
    }

    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val pagerState = rememberPagerState(
        initialPage = usageCardDensity.pageIndex(),
        pageCount = { 3 },
    )

    fun activeScrollMode(): HomeScrollMode {
        val pageDensity = usageCardDensityForPage(pagerState.currentPage)
        return homeScrollMode(pageDensity, screenWidthDp)
    }

    /** 第一张卡片完整露出（在报告下沿以下）后，报告才开始跟随下拉。 */
    fun activePageFirstCardFullyVisible(): Boolean {
        val visibleHeaderBottom = (headerHeightPx - collapsedPx).coerceAtLeast(0f)
        return when (activeScrollMode()) {
            HomeScrollMode.MinimalList -> {
                val info = homeScrollStates.minimal.layoutInfo
                info.visibleItemsInfo.firstOrNull { it.index == 0 }
                    ?.let { it.offset + info.beforeContentPadding >= visibleHeaderBottom } ?: false
            }

            HomeScrollMode.CompactGrid -> {
                val info = homeScrollStates.compact.layoutInfo
                info.visibleItemsInfo.firstOrNull { it.index == 0 }
                    ?.let { it.offset.y + info.beforeContentPadding >= visibleHeaderBottom } ?: false
            }

            HomeScrollMode.FullWideGrid -> {
                val info = homeScrollStates.fullWide.layoutInfo
                info.visibleItemsInfo.firstOrNull { it.index == 0 }
                    ?.let { it.offset.y + info.beforeContentPadding >= visibleHeaderBottom } ?: false
            }

            HomeScrollMode.FullList -> {
                val info = homeScrollStates.full.layoutInfo
                info.visibleItemsInfo.firstOrNull { it.index == 0 }
                    ?.let { it.offset + info.beforeContentPadding >= visibleHeaderBottom } ?: false
            }
        }
    }

    fun activePageCanScrollBackward(): Boolean = when (activeScrollMode()) {
        HomeScrollMode.MinimalList -> homeScrollStates.minimal.canScrollBackward
        HomeScrollMode.CompactGrid -> homeScrollStates.compact.canScrollBackward
        HomeScrollMode.FullWideGrid -> homeScrollStates.fullWide.canScrollBackward
        HomeScrollMode.FullList -> homeScrollStates.full.canScrollBackward
    }

    // 列表原生滚动；头部在 onPostScroll 里同步跟随，不再拦截 fling。
    val pullConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.y < 0f) {
                    pullArmed = false
                    dismissPullIndicator()
                    return Offset.Zero
                }
                if (!pullArmed || latestRefreshing || collapsedPx > 0f) {
                    return Offset.Zero
                }
                val remaining = (pullMaxPx - pullOffsetPx).coerceAtLeast(0f)
                if (remaining <= 0f) return Offset.Zero
                pullOffsetPx += min(available.y * 0.55f, remaining)
                return Offset(0f, available.y)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val max = headerHeightPx.toFloat()
                if (max > 0f) {
                    if (consumed.y < 0f) {
                        // 上滑时头部跟随卡片收起。
                        collapsedPx = (collapsedPx - consumed.y).coerceIn(0f, max)
                        return Offset.Zero
                    }
                    if (consumed.y > 0f && activePageFirstCardFullyVisible()) {
                        // 第一张卡片完整露出后，列表下移多少，报告就展开多少，
                        // 两块区域一起向下移动，不再出现报告盖住卡片。
                        collapsedPx = (collapsedPx - consumed.y).coerceIn(0f, max)
                        return Offset.Zero
                    }
                    if (collapsedPx > 0f && available.y > 0f && !activePageCanScrollBackward()) {
                        // 列表已在顶部但头部仍有收起量：用剩余下拉补齐报告。
                        val expand = min(available.y, collapsedPx)
                        collapsedPx -= expand
                        return Offset(0f, expand)
                    }
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(chromeVisible) {
        if (!chromeVisible) {
            headerHeightPx = 0
            collapsedPx = 0f
        }
    }
    LaunchedEffect(headerHeightPx) {
        if (collapsedPx > headerHeightPx) {
            collapsedPx = headerHeightPx.toFloat()
        }
    }

    val fontScale = density.fontScale
    val latestDensity by rememberUpdatedState(usageCardDensity)
    val latestToggleDensity by rememberUpdatedState(onToggleUsageCardDensity)
    val latestSelectDensity by rememberUpdatedState(onSelectUsageCardDensity)

    // 三档分段：优先走直接选择回调；旧调用方只提供 toggle 时仅在简洁/完整间互切兜底，
    // 极简不触发 toggle，避免完整 → 极简误切回简洁。
    fun commitDensity(settled: UsageCardDensity) {
        if (settled == latestDensity) return
        val select = latestSelectDensity
        if (select != null) {
            select(settled)
        } else if (legacyToggleAllowed(latestDensity, settled)) {
            latestToggleDensity()
        }
    }

    fun activeScrollableState(): ScrollableState = when (activeScrollMode()) {
        HomeScrollMode.MinimalList -> homeScrollStates.minimal
        HomeScrollMode.CompactGrid -> homeScrollStates.compact
        HomeScrollMode.FullWideGrid -> homeScrollStates.fullWide
        HomeScrollMode.FullList -> homeScrollStates.full
    }

    // 程序化定位不会派发 nested scroll；直接读第一张卡的布局位移来同步头部。
    // 首卡 offset 恰为负的列表滚动量，offset 缺失即已滚过整块头部。
    fun collapseTargetFromList(density: UsageCardDensity = usageCardDensity): Float {
        val max = headerHeightPx.toFloat()
        if (max <= 0f) return 0f
        val mode = homeScrollMode(density, screenWidthDp)
        val visible = when (mode) {
            HomeScrollMode.MinimalList -> homeScrollStates.minimal.layoutInfo.visibleItemsInfo
            HomeScrollMode.FullList -> homeScrollStates.full.layoutInfo.visibleItemsInfo
            HomeScrollMode.FullWideGrid -> homeScrollStates.fullWide.layoutInfo.visibleItemsInfo
            HomeScrollMode.CompactGrid -> homeScrollStates.compact.layoutInfo.visibleItemsInfo
        }
        val firstCardOffset = when (mode) {
            HomeScrollMode.MinimalList ->
                homeScrollStates.minimal.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == 0 }?.offset
            HomeScrollMode.FullList ->
                homeScrollStates.full.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == 0 }?.offset
            HomeScrollMode.FullWideGrid ->
                homeScrollStates.fullWide.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == 0 }?.offset?.y
            HomeScrollMode.CompactGrid ->
                homeScrollStates.compact.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == 0 }?.offset?.y
        }
        return collapseTargetForVisibleItems(max, firstCardOffset, visible.isNotEmpty())
    }

    val headerHeightDp = with(density) { headerHeightPx.toDp() }

    // 收起进度只读同步累积的位移；读取发生在布局/绘制阶段，不触发整页重组。
    val collapseProgressState = remember {
        derivedStateOf {
            if (headerHeightPx <= 0) 0f else (collapsedPx / headerHeightPx).coerceIn(0f, 1f)
        }
    }
    val collapseProgress: () -> Float = { collapseProgressState.value }

    // 状态栏图标跟随顶部实际颜色：浅色票头用深色图标，深色票头反白。
    val view = LocalView.current
    val activity = remember(view) { view.context.findMyTokenActivity() }
    LaunchedEffect(activity, view, palette, colors.canvas) {
        val window = activity?.window ?: return@LaunchedEffect
        snapshotFlow {
            val progress = collapseProgress()
            if (progress > 0.02f) {
                palette.solid.luminance() > 0.5f
            } else {
                colors.canvas.luminance() > 0.5f
            }
        }
            .distinctUntilChanged()
            .collect { darkIcons ->
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = darkIcons
            }
    }
    DisposableEffect(activity, view, colors.canvas) {
        onDispose {
            val window = activity?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars =
                    colors.canvas.luminance() > 0.5f
            }
        }
    }

    // 手势拖动由 Pager 自然跟手；只有真正停稳后才把落点页同步回持久化的模式。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val settled = usageCardDensityForPage(page)
                // 三页各自保留滚动位置；切页后头部必须对齐新页，而不是沿用上一页的收起量。
                collapsedPx = collapseTargetFromList(settled)
                commitDensity(settled)
            }
    }

    // 用户一旦亲手滑过分页，就由手势与落页结果决定模式；晚到的旧密度回调不能抢回页面。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling) pagerHasUserInput = true
            }
    }

    // 顶部按钮切换模式时，让整页平滑滑到目标页而不是直接跳变；同时覆盖
    // 连续点击（动画进行中反向点击）的情况，targetPage 不同就重新定向。
    // 用户已经滑过分页后跳过，避免与快速反滑或延迟落库的旧回调打架。
    LaunchedEffect(usageCardDensity) {
        if (pagerHasUserInput) return@LaunchedEffect
        val target = usageCardDensity.pageIndex()
        if (pagerState.settledPage != target || pagerState.targetPage != target) {
            if (motionEnabled) pagerState.animateScrollToPage(target) else pagerState.scrollToPage(target)
        }
    }

    suspend fun animatePullTo(target: Float) {
        val start = pullOffsetPx
        if (!motionEnabled || start == target) {
            pullOffsetPx = target
            return
        }
        animate(
            initialValue = start,
            targetValue = target,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        ) { value, _ ->
            pullOffsetPx = value
        }
    }

    fun settlePull(allowRefresh: Boolean) {
        val shouldRefresh =
            allowRefresh && pullOffsetPx >= pullThresholdPx && !latestRefreshing
        pullSettleJob?.cancel()
        pullSettleJob = scope.launch {
            if (!shouldRefresh) {
                animatePullTo(0f)
                return@launch
            }
            pullTriggered = true
            latestRefreshAll()
            // 等待刷新状态真正开始，再保持指示器；短请求也不会卡在展开态。
            val started = withTimeoutOrNull(900) {
                snapshotFlow { latestRefreshing }.first { it }
            }
            if (started == true) {
                animatePullTo(pullHoldPx)
                snapshotFlow { latestRefreshing }.first { !it }
            }
            animatePullTo(0f)
            pullTriggered = false
        }
    }

    val pullGestureModifier = Modifier.pointerInput(
        pagerState,
        homeScrollStates,
        screenWidthDp,
    ) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            if (!pullTriggered) pullSettleJob?.cancel()
            pullArmed = !latestRefreshing && collapsedPx <= 0f &&
                !activePageCanScrollBackward()
            do {
                val event = awaitPointerEvent()
            } while (event.changes.any { it.pressed })
            val shouldSettle = pullArmed || pullOffsetPx > 0f
            val allowRefresh = pullArmed
            pullArmed = false
            if (shouldSettle) settlePull(allowRefresh)
        }
    }

    fun locateNow(id: UUID) {
        val index = visibleCards.indexOfFirst { it.credential.id == id }
        if (index < 0) return
        scope.launch {
            // 定位滚动不会派发 nested scroll，让头部跟随定位过程同步收起。
            val collapseTracker = launch {
                snapshotFlow { collapseTargetFromList() }
                    .distinctUntilChanged()
                    .collect { collapsedPx = it }
            }
            locateCard(
                states = homeScrollStates,
                mode = homeScrollMode(usageCardDensity, screenWidthDp),
                index = index,
                // 定位过程中头部会同步收起，最终可见区就是导航条以下的整个分页区；
                // 只需补偿分页区相对整窗下移的导航高度的一半，不能再叠加报告高度，
                // 否则小屏上目标会被推到视口上方（表现为定位失效）。
                centerBiasPx = topNavHeightPx / 2f,
                durationMillis = MyTokenMotion.locateDurationMillis(motionEnabled),
            )
            collapseTracker.cancel()
            collapsedPx = collapseTargetFromList()
            highlightedCredentialId = id
            flashTick += 1
            // 与卡片内 3 次呼吸动画同窗；减少动画时退化为短提示。
            delay(
                MyTokenMotion.locateHighlightWindowMillis(
                    enabled = motionEnabled,
                    pulses = MyTokenMotion.wideLocatePulseCount,
                ).toLong(),
            )
            if (highlightedCredentialId == id) {
                highlightedCredentialId = null
            }
        }
    }

    fun requestLocate(id: UUID) {
        if (visibleCards.any { it.credential.id == id }) {
            locateNow(id)
        } else {
            // 报告口径是全部凭证；定位被筛选隐藏的卡片时先清除筛选。
            selectedProvider = null
            pendingLocateId = id
        }
    }

    LaunchedEffect(pendingLocateId, selectedProvider) {
        val id = pendingLocateId ?: return@LaunchedEffect
        if (selectedProvider == null && visibleCards.any { it.credential.id == id }) {
            pendingLocateId = null
            locateNow(id)
        }
    }

    @Composable
    fun cardItem(
        card: CredentialCardUi,
        density: UsageCardDensity,
        onOpen: (() -> Unit)? = null,
        onRefresh: (() -> Unit)? = null,
    ) {
        val isHighlighted = highlightedCredentialId == card.credential.id
        CredentialUsageCard(
            card = card,
            metricColumns = 2,
            layoutMode = layoutMode,
            usageCardDensity = density,
            highlightSignal = if (isHighlighted) flashTick else 0,
            onOpen = onOpen ?: { onOpenCredential(card.credential.id) },
            onRefresh = onRefresh ?: { onRefreshCredential(card.credential.id) },
            onRetry = { onRetryCredential(card.credential.id) },
        )
    }

    @Composable
    fun modePage(pageDensity: UsageCardDensity) {
        val pageMode = homeScrollMode(pageDensity, screenWidthDp)
        val pageColumns = homeGridColumns(pageMode, screenWidthDp, fontScale)
        val pageTag = homeGridTag(pageMode, pageColumns)
        val isScrolled by remember(pageMode) {
            derivedStateOf {
                when (pageMode) {
                    HomeScrollMode.MinimalList ->
                        homeScrollStates.minimal.firstVisibleItemIndex > 0 ||
                            homeScrollStates.minimal.firstVisibleItemScrollOffset > 0

                    HomeScrollMode.FullList ->
                        homeScrollStates.full.firstVisibleItemIndex > 0 ||
                            homeScrollStates.full.firstVisibleItemScrollOffset > 0

                    HomeScrollMode.CompactGrid ->
                        homeScrollStates.compact.firstVisibleItemIndex > 0 ||
                            homeScrollStates.compact.firstVisibleItemScrollOffset > 0

                    HomeScrollMode.FullWideGrid ->
                        homeScrollStates.fullWide.firstVisibleItemIndex > 0 ||
                            homeScrollStates.fullWide.firstVisibleItemScrollOffset > 0
                }
            }
        }

        val contentPadding = PaddingValues(top = headerHeightDp + 2.dp, bottom = 12.dp)
        val spacing = when {
            pageDensity.isMinimal() -> 6.dp
            pageDensity.isCompact() -> 8.dp
            else -> 12.dp
        }

        val autoScrollHotZonePx = with(density) { 72.dp.toPx() }
        val autoScrollMaxSpeedPxPerSec = with(density) { 1000.dp.toPx() }

        // 两个瀑布流模式共用：长按拖拽排序只在可见卡片间生效，复用 FullList 的
        // 长按触发、震动、点击抑制与 mapDragMoveToFullOrder 落位语义。
        // 拖拽中本地 dragOrder 实时重排，其他卡片用 staggered grid 位移动画让位。
        @Suppress("DEPRECATION")
        @OptIn(ExperimentalFoundationApi::class)
        @Composable
        fun gridPage(
            dragState: GridLiveReorderState,
            gridState: LazyStaggeredGridState,
            pageDensity: UsageCardDensity,
            pageColumns: Int,
            pageTag: String,
            onReorderCredentials: (fromIndex: Int, toIndex: Int) -> Unit,
        ) {
            val haptic = LocalHapticFeedback.current
            val cardShape = remember { RoundedCornerShape(MyTokenRadius.card) }
            val dragElevationPx = with(density) { 12.dp.toPx() }
            val placementSpec = remember {
                spring<IntOffset>(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
            }
            val visibleCardIds = remember(visibleCards) {
                visibleCards.map { it.credential.id.toString() }
            }
            val allCardIds = remember(state.cards) {
                state.cards.map { it.credential.id.toString() }
            }
            val cardById = remember(visibleCards) {
                visibleCards.associateBy { it.credential.id.toString() }
            }
            val latestVisibleCardIds by rememberUpdatedState(visibleCardIds)
            val latestAllCardIds by rememberUpdatedState(allCardIds)
            val latestCardById by rememberUpdatedState(cardById)
            val latestOnReorder by rememberUpdatedState(onReorderCredentials)
            // 布局回调在根坐标系里记录各卡槽位边界；拖拽与自动滚动期间持续刷新。
            val boundsById = remember { mutableStateMapOf<String, Rect>() }
            val hostBounds = remember { mutableStateOf(Rect.Zero) }
            val layoutPass = remember { intArrayOf(0) }
            val reorderGate = remember { intArrayOf(-1) }
            // 手指相对位置（按下点 + 累计位移），用于边缘热区判定。
            val pointerY = remember { mutableFloatStateOf(0f) }

            fun snapshotBounds(order: List<String>): List<GridCardBounds> =
                order.mapIndexedNotNull { index, cardId ->
                    boundsById[cardId]?.let { rect ->
                        GridCardBounds(
                            id = cardId,
                            index = index,
                            left = rect.left,
                            top = rect.top,
                            right = rect.right,
                            bottom = rect.bottom,
                        )
                    }
                }

            fun evaluateReorder() {
                if (!dragState.isDragging) return
                // 换位后至少等一次布局刷新，避免用换位前的旧槽位边界反复横跳。
                if (reorderGate[0] >= 0 && layoutPass[0] <= reorderGate[0]) return
                val currentOrder = dragState.order
                if (currentOrder.isEmpty()) return
                val target = dragState.reorderTarget(
                    fingerCenterX = dragState.fingerCenterX,
                    fingerCenterY = dragState.fingerCenterY,
                    cardBounds = snapshotBounds(currentOrder),
                    currentIndex = dragState.currentIndex,
                ) ?: return
                val from = dragState.currentIndex
                if (target == from || target !in currentOrder.indices) return
                dragState.applyOrderMove(currentOrder, from, target)
                reorderGate[0] = layoutPass[0]
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }

            val latestEvaluate = rememberUpdatedState<() -> Unit>({ evaluateReorder() })
            val gestureCallbacks = HomeDragGestureCallbacks(
                onStartAt = { rootX, rootY ->
                    val hitId = boundsById.entries
                        .firstOrNull { it.value.contains(Offset(rootX, rootY)) }
                        ?.key
                    val card = hitId?.let { latestCardById[it] }
                    val ids = latestVisibleCardIds
                    val rect = hitId?.let { boundsById[it] }
                    if (hitId == null || card == null || rect == null || ids.size < 2 ||
                        !isHomeCardDraggable(card, ids.size)
                    ) {
                        false
                    } else {
                        dragState.start(
                            orderedIds = ids,
                            draggedId = hitId,
                            startCenterX = (rect.left + rect.right) / 2f,
                            startCenterY = (rect.top + rect.bottom) / 2f,
                            bounds = snapshotBounds(ids),
                        ).also { started ->
                            if (started) {
                                dragState.suppressClick(hitId)
                                reorderGate[0] = -1
                                pointerY.floatValue = rootY
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }
                    }
                },
                onMove = { dx, dy ->
                    dragState.updateFinger(dx, dy)
                    pointerY.floatValue += dy
                    latestEvaluate.value()
                },
                onEnd = {
                    val startOrder = dragState.initialOrder
                    val draggedId = dragState.draggingId
                    val move = dragState.finish()
                    if (move != null) {
                        mapDragMoveToFullOrder(
                            visibleIds = startOrder,
                            allIds = latestAllCardIds,
                            fromVisibleIndex = move.first,
                            toVisibleIndex = move.second,
                        )?.let { (fromGlobal, toGlobal) ->
                            latestOnReorder(fromGlobal, toGlobal)
                        }
                    }
                    reorderGate[0] = -1
                    pointerY.floatValue = 0f
                    // 长按后原地松手仍可能触发卡片 clickable，
                    // 等抬手事件分发完再解除点击抑制，避免误进详情。
                    if (draggedId != null) {
                        scope.launch {
                            withFrameNanos { }
                            dragState.clearSuppressedClick(draggedId)
                        }
                    }
                },
                onCancel = {
                    val draggedId = dragState.draggingId
                    dragState.cancel()
                    reorderGate[0] = -1
                    pointerY.floatValue = 0f
                    if (draggedId != null) dragState.clearSuppressedClick(draggedId)
                },
            )
            val latestGesture by rememberUpdatedState(gestureCallbacks)
            // 拖拽过程中卡片集合变化（筛选、删除、同步导入）时放弃本次拖拽，不落库；
            // 实时重排只改本地 dragOrder，按起始快照 id 集合比较避免误取消。
            LaunchedEffect(visibleCardIds) {
                if (dragState.isDragging &&
                    visibleCardIds.toSet() != dragState.initialOrder.toSet()
                ) {
                    val draggedId = dragState.draggingId
                    dragState.cancel()
                    reorderGate[0] = -1
                    pointerY.floatValue = 0f
                    if (draggedId != null) dragState.clearSuppressedClick(draggedId)
                }
            }

            val renderOrder = if (dragState.isDragging) dragState.order else visibleCardIds
            val renderCards = remember(visibleCards, renderOrder) {
                if (renderOrder == visibleCardIds) {
                    visibleCards
                } else {
                    val byId = visibleCards.associateBy { it.credential.id.toString() }
                    renderOrder.mapNotNull { byId[it] }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { coordinates ->
                        val rect = coordinates.boundsInRoot()
                        if (hostBounds.value != rect) hostBounds.value = rect
                    }
                    .pointerInput(Unit) {
                        detectHomeDragAfterLongPress(
                            hostOrigin = { hostBounds.value.topLeft },
                            callbacks = { latestGesture },
                        )
                    },
            ) {
                fun currentAutoScrollVelocity(): Float {
                    val viewportTop = hostBounds.value.top +
                        (headerHeightPx - collapsedPx + pullOffsetPx).coerceAtLeast(0f)
                    return dragAutoScrollVelocity(
                        centerY = pointerY.floatValue,
                        viewportTop = viewportTop,
                        viewportBottom = hostBounds.value.bottom,
                        hotZonePx = autoScrollHotZonePx,
                        maxSpeedPxPerSec = autoScrollMaxSpeedPxPerSec,
                    )
                }
                LaunchedEffect(dragState.isDragging) {
                    if (!dragState.isDragging) return@LaunchedEffect
                    var skipCurrentEmission = false
                    while (isActive) {
                        // 只在探针进入热区时请求帧；离开热区或滚到边界即停，不空转帧。
                        val velocityFlow = snapshotFlow { currentAutoScrollVelocity() }
                        if (skipCurrentEmission) {
                            velocityFlow.drop(1).first { it != 0f }
                        } else {
                            velocityFlow.first { it != 0f }
                        }
                        var lastFrameNanos = withFrameNanos { it }
                        var atBoundary = false
                        var scrolledAny = false
                        while (isActive) {
                            val now = withFrameNanos { it }
                            val dt = ((now - lastFrameNanos) / 1_000_000_000f)
                                .coerceIn(0f, 0.1f)
                            lastFrameNanos = now
                            // 对照上一帧布局刷新后的槽位边界求目标。
                            latestEvaluate.value()
                            val velocity = currentAutoScrollVelocity()
                            if (velocity == 0f) break
                            val consumed = if (dt > 0f) {
                                gridState.scrollBy(velocity * dt)
                            } else {
                                0f
                            }
                            if (consumed != 0f) scrolledAny = true
                            if (consumed == 0f) {
                                atBoundary = true
                                break
                            }
                        }
                        if (scrolledAny && isActive) {
                            // 最后一帧滚动后的布局边界变化再补一次目标判定。
                            withFrameNanos { }
                            latestEvaluate.value()
                        }
                        skipCurrentEmission = atBoundary
                    }
                }
                // 换位后等一帧布局刷新槽位边界，手指不动时也能继续向下一目标让位。
                LaunchedEffect(dragState.isDragging, dragState.order) {
                    if (!dragState.isDragging) return@LaunchedEffect
                    withFrameNanos { }
                    latestEvaluate.value()
                }

                LazyVerticalStaggeredGrid(
                    state = gridState,
                    columns = StaggeredGridCells.Fixed(pageColumns),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(pageTag),
                    contentPadding = contentPadding,
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalItemSpacing = spacing,
                    // 拖拽期间暂停用户滚动，由拖拽状态循环驱动边缘自动滚动。
                    userScrollEnabled = !dragState.isDragging,
                ) {
                    staggeredItems(
                        items = renderCards,
                        key = { it.credential.id },
                        contentType = { "credential-usage-card" },
                    ) { card ->
                        val cardId = card.credential.id
                        val cardIdString = cardId.toString()
                        val isDraggingCard = dragState.draggingId == cardIdString
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(if (isDraggingCard) 1f else 0f)
                                // onGloballyPositioned 在动画层与拖拽位移层外层：
                                // 记录的是网格槽位边界，不会随位移动画漂移。
                                .onGloballyPositioned { coordinates ->
                                    boundsById[cardIdString] = unclippedBoundsInRoot(coordinates)
                                    layoutPass[0] += 1
                                }
                                .animateItemPlacement(
                                    animationSpec = if (isDraggingCard || !motionEnabled) {
                                        snap()
                                    } else {
                                        placementSpec
                                    },
                                )
                                .graphicsLayer {
                                    if (isDraggingCard) {
                                        // 探针视觉中心固定跟随手指；槽位滚动或换位造成的
                                        // 布局中心变化由 translation 补偿吸收，视觉不跳。
                                        val slot = boundsById[cardIdString]
                                        if (slot != null) {
                                            translationX = dragState.fingerCenterX - slot.center.x
                                            translationY = dragState.fingerCenterY - slot.center.y
                                        }
                                        val scale = 1.02f
                                        scaleX = scale
                                        scaleY = scale
                                        // 抬起态沿用卡片圆角与阴影色，松手后显式复位。
                                        shape = cardShape
                                        shadowElevation = dragElevationPx
                                    } else {
                                        val scale = 1f
                                        scaleX = scale
                                        scaleY = scale
                                        shape = RectangleShape
                                        shadowElevation = 0f
                                    }
                                },
                        ) {
                            DisposableEffect(cardIdString) {
                                onDispose { boundsById.remove(cardIdString) }
                            }
                            cardItem(
                                card = card,
                                density = pageDensity,
                                onOpen = {
                                    if (!dragState.consumeSuppressedClick(cardIdString)) {
                                        onOpenCredential(cardId)
                                    }
                                },
                            )
                        }
                    }
                    item(
                        key = "credential_end",
                        contentType = "credential-end",
                        span = StaggeredGridItemSpan.FullLine,
                    ) {
                        CredentialEndActions(onManage = onManageCredentials)
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            when (pageMode) {
                    // 极简模式固定单列单行列表，宽屏也不铺成多列瀑布流。
                    // 别名列宽按当前可见列表最长别名自适应，同帧所有进度卡共用同一 M。
                    HomeScrollMode.MinimalList -> {
                        MinimalAliasLayoutHost(
                            cards = visibleCards,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            MinimalHomeListPage(
                                cards = visibleCards,
                                allCards = state.cards,
                                listState = homeScrollStates.minimal,
                                pageDensity = pageDensity,
                                pageTag = pageTag,
                                contentPadding = contentPadding,
                                spacing = spacing,
                                headerHeightPx = headerHeightPx,
                                collapsedPx = collapsedPx,
                                pullOffsetPx = pullOffsetPx,
                                pageAreaBounds = pageAreaBounds.value,
                                overlay = fullListOverlay,
                                motionEnabled = motionEnabled,
                                autoScrollHotZonePx = autoScrollHotZonePx,
                                autoScrollMaxSpeedPxPerSec = autoScrollMaxSpeedPxPerSec,
                                onOpenCredential = onOpenCredential,
                                onRefreshCredential = onRefreshCredential,
                                onManageCredentials = onManageCredentials,
                                onReorderCredentials = onReorderCredentials,
                                cardItem = { card, cardDensity, onOpen, onRefresh ->
                                    cardItem(card, cardDensity, onOpen, onRefresh)
                                },
                            )
                        }
                    }

                    // 手机完整模式是单列列表，按行槽位上下拖拽排序；两个瀑布流模式
                    // 共用 gridPage 的 2D 探针拖拽排序。
                    HomeScrollMode.FullList -> {
                        val dragState = remember { HomeDragState() }
                        val haptic = LocalHapticFeedback.current
                        val cardShape = remember { RoundedCornerShape(MyTokenRadius.card) }
                        val itemSpacingPx = with(density) { spacing.toPx() }
                        val dragElevationPx = with(density) { 12.dp.toPx() }
                        val visibleCardIds = remember(visibleCards) {
                            visibleCards.map { it.credential.id.toString() }
                        }
                        val allCardIds = remember(state.cards) {
                            state.cards.map { it.credential.id.toString() }
                        }
                        val cardById = remember(visibleCards) {
                            visibleCards.associateBy { it.credential.id.toString() }
                        }
                        val latestVisibleCardIds by rememberUpdatedState(visibleCardIds)
                        val latestAllCardIds by rememberUpdatedState(allCardIds)
                        val latestCardById by rememberUpdatedState(cardById)
                        val latestOnReorder by rememberUpdatedState(onReorderCredentials)
                        // 槽位边界只在按下命中卡片与定位浮层起点时使用；布局不重排。
                        val boundsById = remember { mutableMapOf<String, Rect>() }
                        val hostBounds = remember { mutableStateOf(Rect.Zero) }
                        // 手指相对位置（按下点 + 累计位移），用于边缘热区判定。
                        val pointerY = remember { mutableFloatStateOf(0f) }
                        val dragStartIds = remember { mutableStateOf<List<String>>(emptyList()) }

                        val gestureCallbacks = HomeDragGestureCallbacks(
                            onStartAt = { rootX, rootY ->
                                val hitId = boundsById.entries
                                    .firstOrNull { it.value.contains(Offset(rootX, rootY)) }
                                    ?.key
                                val card = hitId?.let { latestCardById[it] }
                                val ids = latestVisibleCardIds
                                val index = if (hitId != null) ids.indexOf(hitId) else -1
                                val rect = hitId?.let { boundsById[it] }
                                val slotHeight = if (rect != null) rect.height + itemSpacingPx else 0f
                                if (hitId == null || card == null || rect == null ||
                                    index < 0 || ids.size < 2 || slotHeight <= 0f ||
                                    !isHomeCardDraggable(card, ids.size)
                                ) {
                                    false
                                } else {
                                    fullListOverlay.originX =
                                        rect.left - pageAreaBounds.value.left
                                    fullListOverlay.originY =
                                        rect.top - pageAreaBounds.value.top
                                    fullListOverlay.fingerDeltaY = 0f
                                    fullListOverlay.density = pageDensity
                                    fullListOverlay.card = card
                                    pointerY.floatValue = rootY
                                    dragStartIds.value = ids.toList()
                                    dragState.start(
                                        id = hitId,
                                        index = index,
                                        slotHeightPx = slotHeight,
                                        itemCount = ids.size,
                                    )
                                    dragState.suppressClick(hitId)
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    true
                                }
                            },
                            onMove = { _, dy ->
                                // 浮层视觉中心只跟手指：自动滚动不改变 fingerDeltaY。
                                fullListOverlay.fingerDeltaY += dy
                                pointerY.floatValue += dy
                                dragState.drag(dy, latestVisibleCardIds.size)
                            },
                            onEnd = {
                                val draggedId = dragState.draggingId
                                val move = dragState.finish()
                                if (move != null && move.first != move.second) {
                                    mapDragMoveToFullOrder(
                                        visibleIds = latestVisibleCardIds,
                                        allIds = latestAllCardIds,
                                        fromVisibleIndex = move.first,
                                        toVisibleIndex = move.second,
                                    )?.let { (fromGlobal, toGlobal) ->
                                        latestOnReorder(fromGlobal, toGlobal)
                                    }
                                }
                                dragStartIds.value = emptyList()
                                fullListOverlay.fingerDeltaY = 0f
                                fullListOverlay.card = null
                                pointerY.floatValue = 0f
                                // 长按后原地松手仍可能触发卡片 clickable，
                                // 等抬手事件分发完再解除点击抑制，避免误进详情。
                                if (draggedId != null) {
                                    scope.launch {
                                        withFrameNanos { }
                                        dragState.clearSuppressedClick(draggedId)
                                    }
                                }
                            },
                            onCancel = {
                                val draggedId = dragState.draggingId
                                dragState.cancel()
                                dragStartIds.value = emptyList()
                                fullListOverlay.fingerDeltaY = 0f
                                fullListOverlay.card = null
                                pointerY.floatValue = 0f
                                if (draggedId != null) dragState.clearSuppressedClick(draggedId)
                            },
                        )
                        val latestGesture by rememberUpdatedState(gestureCallbacks)
                        // 拖拽过程中卡片集合变化（筛选、删除、同步导入）时放弃本次拖拽，不落库。
                        LaunchedEffect(visibleCardIds) {
                            if (dragState.isDragging &&
                                visibleCardIds.toSet() != dragStartIds.value.toSet()
                            ) {
                                val draggedId = dragState.draggingId
                                dragState.cancel()
                                dragStartIds.value = emptyList()
                                fullListOverlay.fingerDeltaY = 0f
                                fullListOverlay.card = null
                                pointerY.floatValue = 0f
                                if (draggedId != null) {
                                    dragState.clearSuppressedClick(draggedId)
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .onGloballyPositioned { coordinates ->
                                    val rect = coordinates.boundsInRoot()
                                    if (hostBounds.value != rect) hostBounds.value = rect
                                }
                                .pointerInput(Unit) {
                                    detectHomeDragAfterLongPress(
                                        hostOrigin = { hostBounds.value.topLeft },
                                        callbacks = { latestGesture },
                                    )
                                },
                        ) {
                            fun currentAutoScrollVelocity(): Float {
                                val viewportTop = hostBounds.value.top +
                                    (headerHeightPx - collapsedPx + pullOffsetPx)
                                        .coerceAtLeast(0f)
                                return dragAutoScrollVelocity(
                                    centerY = pointerY.floatValue,
                                    viewportTop = viewportTop,
                                    viewportBottom = hostBounds.value.bottom,
                                    hotZonePx = autoScrollHotZonePx,
                                    maxSpeedPxPerSec = autoScrollMaxSpeedPxPerSec,
                                )
                            }
                            LaunchedEffect(dragState.isDragging) {
                                if (!dragState.isDragging) return@LaunchedEffect
                                var skipCurrentEmission = false
                                while (isActive) {
                                    // 只在探针进入热区时请求帧；离开热区或滚到边界即停。
                                    val velocityFlow = snapshotFlow {
                                        currentAutoScrollVelocity()
                                    }
                                    if (skipCurrentEmission) {
                                        velocityFlow.drop(1).first { it != 0f }
                                    } else {
                                        velocityFlow.first { it != 0f }
                                    }
                                    var lastFrameNanos = withFrameNanos { it }
                                    var atBoundary = false
                                    while (isActive) {
                                        val now = withFrameNanos { it }
                                        val dt = ((now - lastFrameNanos) / 1_000_000_000f)
                                            .coerceIn(0f, 0.1f)
                                        lastFrameNanos = now
                                        val velocity = currentAutoScrollVelocity()
                                        if (velocity == 0f) break
                                        val consumed = if (dt > 0f) {
                                            homeScrollStates.full.scrollBy(velocity * dt)
                                        } else {
                                            0f
                                        }
                                        if (consumed != 0f) {
                                            // 槽位随滚动上移/下移，校正偏移并重算目标。
                                            dragState.applyAutoScroll(consumed)
                                        } else {
                                            atBoundary = true
                                            break
                                        }
                                    }
                                    skipCurrentEmission = atBoundary
                                }
                            }

                            LazyColumn(
                                state = homeScrollStates.full,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag(pageTag),
                                contentPadding = contentPadding,
                                verticalArrangement = Arrangement.spacedBy(spacing),
                                // 拖拽期间暂停用户滚动，由拖拽状态循环驱动边缘自动滚动。
                                userScrollEnabled = !dragState.isDragging,
                            ) {
                                itemsIndexed(
                                    items = visibleCards,
                                    key = { _, card -> card.credential.id },
                                    contentType = { _, _ -> "credential-usage-card" },
                                ) { index, card ->
                                    val cardId = card.credential.id
                                    val cardIdString = cardId.toString()
                                    val isDragging = dragState.draggingId == cardIdString
                                    val shiftTarget = dragState.shiftFor(index)
                                    val animatedShift by animateFloatAsState(
                                        targetValue = shiftTarget,
                                        animationSpec = if (dragState.isDragging && motionEnabled) {
                                            spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow,
                                            )
                                        } else {
                                            snap()
                                        },
                                        label = "home-drag-shift",
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .zIndex(if (isDragging) 1f else 0f)
                                            .onGloballyPositioned { coordinates ->
                                                boundsById[cardIdString] =
                                                    unclippedBoundsInRoot(coordinates)
                                            }
                                            // pointerInput 已提升到视口容器：条目被回收或
                                            // 自动滚动时手势不中断，坐标也不受布局变化影响。
                                            .graphicsLayer {
                                                // 被拖卡由视口浮层绘制，原槽位只保留占位高度。
                                                alpha = if (isDragging) 0f else 1f
                                                translationY = animatedShift
                                                val scale = 1f
                                                scaleX = scale
                                                scaleY = scale
                                                shape = RectangleShape
                                                shadowElevation = 0f
                                            },
                                    ) {
                                        DisposableEffect(cardIdString) {
                                            onDispose { boundsById.remove(cardIdString) }
                                        }
                                        cardItem(
                                            card = card,
                                            density = pageDensity,
                                            onOpen = {
                                                if (!dragState.consumeSuppressedClick(cardIdString)) {
                                                    onOpenCredential(cardId)
                                                }
                                            },
                                        )
                                    }
                                }
                                item(key = "credential_end", contentType = "credential-end") {
                                    CredentialEndActions(onManage = onManageCredentials)
                                }
                            }

                        }
                    }

                    HomeScrollMode.FullWideGrid -> {
                        val dragState = remember { GridLiveReorderState() }
                        gridPage(
                            dragState = dragState,
                            gridState = homeScrollStates.fullWide,
                            pageDensity = pageDensity,
                            pageColumns = pageColumns,
                            pageTag = pageTag,
                            onReorderCredentials = onReorderCredentials,
                        )
                    }

                    // 简洁卡高度随内容自适应，用瀑布流避免相邻列因行数不同而对不齐。
                    HomeScrollMode.CompactGrid -> {
                        val dragState = remember { GridLiveReorderState() }
                        gridPage(
                            dragState = dragState,
                            gridState = homeScrollStates.compact,
                            pageDensity = pageDensity,
                            pageColumns = pageColumns,
                            pageTag = pageTag,
                            onReorderCredentials = onReorderCredentials,
                        )
                    }
                }

            if (isScrolled) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(12.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(colors.line, Color.Transparent),
                            ),
                        )
                        .testTag("home_scroll_edge"),
                )
            }
        }
    }

    Scaffold { padding ->
        Box(
            // 背景层铺满整个窗口（含状态栏），内容区再按系统栏内边距避让。
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { rootHeightPx = it.height.toFloat() }
                // 整页背景使用主题 washBg 的向下渐变，按收起进度淡入；深色即主题深色渐变。
                .drawBehind {
                    drawRect(colors.canvas)
                    val progress = collapseProgress()
                    if (progress > 0.001f) {
                        drawRect(brush = palette.washBrush, alpha = progress)
                    }
                },
        ) {
            MyTokenAdaptiveContent(
                maxWidth = 1440.dp,
                horizontalPadding = 16.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    HomeToolbar(
                        credentialCount = state.cards.size,
                        headlineCount = navHeadlineCount,
                        summaryTail = navSummaryTail,
                        summaryTone = navSummaryTone,
                        alertProviders = navAlertProviders,
                        collapseProgress = collapseProgress,
                        onOpenCredentials = onOpenCredentials,
                        onOpenSettings = onOpenSettings,
                        hasUpdateAvailable = hasUpdateAvailable,
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clipToBounds()
                            .nestedScroll(pullConnection)
                            .then(pullGestureModifier)
                            .onGloballyPositioned { coordinates ->
                                val rect = coordinates.boundsInRoot()
                                if (pageAreaBounds.value != rect) pageAreaBounds.value = rect
                            },
                    ) {
                        HorizontalPager(
                            state = pagerState,
                            // 三档密度中相邻页提前组合并测量，首次滑动不会像“重新加载”一页。
                            beyondViewportPageCount = 1,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { translationY = pullOffsetPx }
                                .testTag("home_pager"),
                            key = { page -> page },
                        ) { page ->
                            val pageDensity = usageCardDensityForPage(page)
                            // 提前组合的页面中；静止时只有当前页进入无障碍树和测试语义树。
                            val pageActive = pagerState.isScrollInProgress || pagerState.settledPage == page
                            val pageSemantics = if (pageActive) {
                                Modifier.testTag("home_page_active")
                            } else {
                                Modifier.clearAndSetSemantics { }
                            }
                            Box(modifier = Modifier.fillMaxSize().then(pageSemantics)) {
                                when {
                                    state.isLoading -> Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator()
                                    }

                                    allCards.isEmpty() -> EmptyState(
                                        modifier = Modifier.fillMaxSize(),
                                        onImportFromMac = onImportFromMac,
                                        onAddManually = onAddManually,
                                    )

                                    else -> modePage(pageDensity = pageDensity)
                                }
                            }
                        }

                        val overlayCard = fullListOverlay.card
                        if (overlayCard != null) {
                            val overlayCardShape = remember { RoundedCornerShape(MyTokenRadius.card) }
                            val overlayShadowPx = with(density) { 12.dp.toPx() }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .fillMaxWidth()
                                    .zIndex(2f)
                                    .clearAndSetSemantics { }
                                    .graphicsLayer {
                                        translationX = fullListOverlay.originX
                                        translationY = fullListOverlay.originY +
                                            fullListOverlay.fingerDeltaY
                                        scaleX = 1.02f
                                        scaleY = 1.02f
                                        shape = overlayCardShape
                                        shadowElevation = overlayShadowPx
                                    },
                            ) {
                                // 拖拽浮层与列表同宽同布局，避免拖动时别名列回退到固定槽而跳动。
                                MinimalAliasLayoutHost(
                                    cards = visibleCards,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    cardItem(
                                        card = overlayCard,
                                        density = fullListOverlay.density,
                                        onOpen = {},
                                    )
                                }
                            }
                        }

                        if (chromeVisible) {
                            // 报告和工具条是覆盖层：只做位移动画，不改变分页区高度。
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    // 只用图层位移，滚动时不会让整块头部重新测量。
                                    .graphicsLayer {
                                        translationY =
                                            pullOffsetPx - headerHeightPx * collapseProgress()
                                    }
                                    // 遮罩必须放在图层内，否则收起后仍以原尺寸盖住下方卡片。
                                    // 绘制整页渐变的对应切片，既挡住下方卡片又不出现接缝。
                                    .drawBehind {
                                        val headerTopPx =
                                            padding.calculateTopPadding().toPx() +
                                                topNavHeightPx +
                                                pullOffsetPx -
                                                headerHeightPx * collapseProgress()
                                        val pageHeight = rootHeightPx
                                        val startFraction = if (pageHeight > 0f) {
                                            (headerTopPx / pageHeight).coerceIn(0f, 1f)
                                        } else {
                                            0f
                                        }
                                        val endFraction = if (pageHeight > 0f) {
                                            ((headerTopPx + size.height) / pageHeight)
                                                .coerceIn(0f, 1f)
                                        } else {
                                            0f
                                        }
                                        // 先铺画布色再叠当前进度的同一条 washBg 切片：
                                        // 与整页背景完全一致，同时保持不透明以挡住滚动到下方的卡片。
                                        drawRect(colors.canvas)
                                        val progress = collapseProgress()
                                        if (progress > 0.001f) {
                                            drawRect(
                                                brush = palette.washGradient.verticalSlice(
                                                    startFraction = startFraction,
                                                    endFraction = endFraction,
                                                ),
                                                alpha = progress,
                                            )
                                        }
                                    }
                                    // 完全收起后不再绘制整块报告，深列表快速 fling 更轻。
                                    .drawWithContent {
                                        if (collapseProgress() < 1f) drawContent()
                                    }
                                    .onSizeChanged { headerHeightPx = it.height }
                                    // 报告本身不可滚动：在头部直接上/下拖也驱动当前列表滚动，
                                    // 与在卡片列表上的纵向手势保持一致。
                                    .pointerInput(Unit) {
                                        detectVerticalDragGestures { change, dragAmount ->
                                            if (dragAmount < 0f) {
                                                // 同一次手势只要向上滚过，就要求重新起手才能下拉刷新。
                                                pullArmed = false
                                                dismissPullIndicator()
                                                // dispatchRawDelta 正值向列表尾部滚动，与手势方向相反。
                                                val consumed = activeScrollableState().dispatchRawDelta(-dragAmount)
                                                collapsedPx = (collapsedPx + consumed)
                                                    .coerceIn(0f, headerHeightPx.toFloat())
                                            } else if (!activePageCanScrollBackward()) {
                                                if (collapsedPx > 0f) {
                                                    collapsedPx = (collapsedPx - dragAmount)
                                                        .coerceIn(0f, headerHeightPx.toFloat())
                                                } else if (
                                                    pullArmed &&
                                                    !latestRefreshing &&
                                                    !pullTriggered
                                                ) {
                                                    val remaining = (
                                                        pullMaxPx - pullOffsetPx
                                                        ).coerceAtLeast(0f)
                                                    if (remaining > 0f) {
                                                        pullOffsetPx += min(
                                                            dragAmount * 0.55f,
                                                            remaining,
                                                        )
                                                    }
                                                }
                                            } else {
                                                val consumed = activeScrollableState().dispatchRawDelta(-dragAmount)
                                                if (activePageFirstCardFullyVisible()) {
                                                    collapsedPx = (collapsedPx + consumed)
                                                        .coerceIn(0f, headerHeightPx.toFloat())
                                                }
                                            }
                                            change.consume()
                                        }
                                    }
                                    .testTag("home_collapsing_header"),
                            ) {
                                if (hasUpdateAvailable) {
                                    HomeUpdateBanner(
                                        version = updateVersion,
                                        onOpenUpdate = {
                                            shownUpdateVersion = updateVersion
                                            showUpdateDialog = true
                                        },
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                                HomeHealthReport(
                                    cards = allCards,
                                    syncText = state.lastUpdatedText ?: "刚刚同步",
                                    isRefreshing = state.isRefreshingAll,
                                    onRefresh = onRefreshAll,
                                    onLocate = ::requestLocate,
                                )
                                HomeProviderToolbar(
                                    selectedProvider = selectedProvider,
                                    providers = visibleProviders,
                                    counts = providerCounts,
                                    allTotal = allCards.size,
                                    onSelect = {
                                        pendingLocateId = null
                                        selectedProvider = it
                                    },
                                    density = usageCardDensity,
                                    // 点击只驱动分页动画；落页后再持久化模式，
                                    // 避免选中态先跳变造成整块闪烁。
                                    onSelectDensity = { targetDensity ->
                                        val targetPage = targetDensity.pageIndex()
                                        scope.launch {
                                            if (motionEnabled) {
                                                pagerState.animateScrollToPage(targetPage)
                                            } else {
                                                pagerState.scrollToPage(targetPage)
                                            }
                                        }
                                    },
                                    densityProgress = {
                                        (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                                            .coerceIn(0f, 2f)
                                    },
                                )
                            }
                        }

                        if (pullOffsetPx > 0.5f || pullTriggered) {
                            HomePullIndicator(
                                offsetPx = pullOffsetPx,
                                thresholdPx = pullThresholdPx,
                                refreshing = pullTriggered,
                                motionEnabled = motionEnabled,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    HomeUpdateDialogHost(
        show = showUpdateDialog,
        shownVersion = shownUpdateVersion,
        updateVersion = updateVersion,
        releaseNotes = updateReleaseNotes,
        confirmLabel = updateConfirmLabel,
        downloading = isUpdateDownloading,
        progress = updateDownloadProgress,
        readyToInstall = isUpdateReadyToInstall,
        needsInstallPermission = isUpdateNeedsInstallPermission,
        onConfirmUpdate = onConfirmUpdate,
        onDismiss = { if (!isUpdateDownloading) showUpdateDialog = false },
    )
}

/** 手机与大屏共用的更新弹窗；下载结束后的收起规则保持一致。 */
@Composable
private fun HomeUpdateDialogHost(
    show: Boolean,
    shownVersion: String?,
    updateVersion: String?,
    releaseNotes: String?,
    confirmLabel: String,
    downloading: Boolean,
    progress: Float?,
    readyToInstall: Boolean,
    needsInstallPermission: Boolean,
    onConfirmUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (!show) return
    MyTokenUpdateDialog(
        version = shownVersion ?: updateVersion,
        releaseNotes = releaseNotes,
        confirmLabel = confirmLabel,
        downloading = downloading,
        downloadProgress = progress,
        needsInstallPermission = needsInstallPermission,
        onConfirm = {
            onConfirmUpdate()
            if (readyToInstall) onDismiss()
        },
        onDismiss = onDismiss,
        modifier = Modifier.testTag("home_update_dialog"),
        confirmTag = "home_update_confirm",
    )
}

/** 下拉刷新指示器：透明图标直接出现在报告上方，不铺整行底色。 */
@Composable
private fun HomePullIndicator(
    offsetPx: Float,
    thresholdPx: Float,
    refreshing: Boolean,
    motionEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val progress = (offsetPx / thresholdPx).coerceIn(0f, 1f)
    val infinite = rememberInfiniteTransition(label = "pull-refresh")
    val spin by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 900, easing = LinearEasing)),
        label = "pull-refresh-spin",
    )
    val rotation = if (refreshing && motionEnabled) spin else progress * 270f
    Box(
        modifier = modifier
            .size(40.dp)
            .graphicsLayer {
                alpha = if (refreshing) 1f else progress
                val scale = 0.72f + 0.28f * progress
                scaleX = scale
                scaleY = scale
            }
            .semantics {
                contentDescription = if (refreshing) {
                    "正在刷新全部凭证"
                } else {
                    "下拉刷新全部凭证"
                }
            }
            .testTag("home_pull_indicator"),
        contentAlignment = Alignment.Center,
    ) {
        ReportRefreshGlyph(
            tint = colors.actionText,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer { rotationZ = rotation },
        )
    }
}

/** 卡片末尾的小胶囊入口：集中管理已有凭证。 */
@Composable
internal fun CredentialEndActions(
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val shape = RoundedCornerShape(MyTokenRadius.pill)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(MyTokenSize.touch)
                .clip(shape)
                .clickable(role = Role.Button, onClick = onManage)
                .semantics { contentDescription = "管理凭证" }
                .testTag("home_manage_credentials"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .height(32.dp)
                    .clip(shape)
                    .background(colors.surface)
                    .border(1.dp, colors.line, shape)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.CreditCard,
                    contentDescription = null,
                    tint = colors.muted,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = "管理凭证",
                    style = MyTokenType.caption,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
            }
        }
    }
}

@Composable
internal fun EmptyState(
    modifier: Modifier = Modifier,
    onImportFromMac: () -> Unit,
    onAddManually: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        MyTokenBrandMark(size = 54.dp)
        Text(
            text = "暂无凭证",
            modifier = Modifier.padding(top = 18.dp),
            style = MyTokenType.title,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(24.dp))
        MyTokenButton(
            onClick = onImportFromMac,
            tone = MyTokenButtonTone.Primary,
            text = "从 Mac 导入",
        )
        Spacer(modifier = Modifier.height(8.dp))
        MyTokenButton(
            onClick = onAddManually,
            text = "添加凭证",
        )
    }
}

/**
 * Callbacks for the container-level home drag gesture. Bound once per
 * composition and read through `rememberUpdatedState`, so the live gesture can
 * outlive item recompositions (and, in the full list, item disposal while its
 * original slot scrolls off screen).
 */

/** Full layout bounds in root coordinates, not clipped by scrolling viewports. */
internal fun unclippedBoundsInRoot(coordinates: androidx.compose.ui.layout.LayoutCoordinates): Rect {
    val position = coordinates.positionInRoot()
    val width = coordinates.size.width.toFloat()
    val height = coordinates.size.height.toFloat()
    return Rect(
        left = position.x,
        top = position.y,
        right = position.x + width,
        bottom = position.y + height,
    )
}

internal class HomeDragGestureCallbacks(
    val onStartAt: (rootX: Float, rootY: Float) -> Boolean,
    val onMove: (dx: Float, dy: Float) -> Unit,
    val onEnd: () -> Unit,
    val onCancel: () -> Unit,
)

/**
 * Long-press drag detector attached to the whole list/grid viewport instead of
 * individual cards. The pointer is observed in the Initial pass so that, once
 * the long press is armed, drag movement is consumed before the list scrollable
 * can claim it, and so layout changes (live reorders, auto-scrolling) never
 * alter the gesture coordinate space.
 */
internal suspend fun PointerInputScope.detectHomeDragAfterLongPress(
    hostOrigin: () -> Offset,
    callbacks: () -> HomeDragGestureCallbacks,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val pointerId = down.id
        val downPosition = down.position
        val longPressed = awaitHomeLongPressOrCancel(pointerId, downPosition)
        if (!longPressed) return@awaitEachGesture
        val origin = hostOrigin()
        val current = callbacks()
        if (!current.onStartAt(origin.x + downPosition.x, origin.y + downPosition.y)) {
            return@awaitEachGesture
        }
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == pointerId }
                if (change == null) {
                    current.onCancel()
                    return@awaitEachGesture
                }
                if (!change.pressed) {
                    change.consume()
                    current.onEnd()
                    return@awaitEachGesture
                }
                val delta = change.positionChange()
                change.consume()
                if (delta.x != 0f || delta.y != 0f) current.onMove(delta.x, delta.y)
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            current.onCancel()
            throw c
        }
    }
}

private suspend fun AwaitPointerEventScope.awaitHomeLongPressOrCancel(
    pointerId: androidx.compose.ui.input.pointer.PointerId,
    downPosition: Offset,
): Boolean {
    val timeout = viewConfiguration.longPressTimeoutMillis
    val touchSlop = viewConfiguration.touchSlop
    val completed = withTimeoutOrNull(timeout) {
        var possible = true
        while (possible) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == pointerId }
            if (change == null || !change.pressed) {
                possible = false
            } else if ((change.position - downPosition).getDistance() > touchSlop) {
                possible = false
            }
        }
        false
    }
    return completed == null
}

/**
 * Visual overlay for the dragged full-list card. Hoisted out of the pager page
 * semantics subtree so the original (invisible) list item remains the single
 * semantics node for the card, while the overlay keeps drawing when
 * LazyColumn recycles the item's off-screen slot during auto-scroll.
 */
internal class FullListDragOverlayState {
    var card: CredentialCardUi? by mutableStateOf(null)
    var density: UsageCardDensity by mutableStateOf(UsageCardDensity.FULL)
    var originX: Float by mutableFloatStateOf(0f)
    var originY: Float by mutableFloatStateOf(0f)
    var fingerDeltaY: Float by mutableFloatStateOf(0f)
}
