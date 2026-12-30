package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.alerts.AlertThresholds
import ai.routin.mytoken.core.ui.MyTokenBrandMark
import ai.routin.mytoken.core.ui.MyTokenGradient
import ai.routin.mytoken.core.ui.MyTokenGradientStop
import ai.routin.mytoken.core.ui.MyTokenLayoutMode
import ai.routin.mytoken.core.ui.MyTokenMotion
import ai.routin.mytoken.core.ui.MyTokenThemePalette
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.ProviderLogoPlate
import ai.routin.mytoken.core.ui.rememberMyTokenMotionEnabled
import ai.routin.mytoken.core.ui.rememberProviderLogoIsDark
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.ArrowCircleUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * 大屏：左侧供应商轨 + 手机同款左右分页卡片区 + 报告收合 + 右侧详情浮层。
 *
 * 卡片区复用手机竖屏的极简 / 简洁 / 完整三页、密度开关联动与滚动收合；
 * 详情改为悬浮抽屉，首页不缩放、不缩窄。
 */
@Composable
internal fun WideHomeScreen(
    state: HomeUiState,
    allCards: List<CredentialCardUi>,
    visibleCards: List<CredentialCardUi>,
    providers: List<ProviderId>,
    providerCounts: Map<ProviderId, Int>,
    selectedProvider: ProviderId?,
    onSelectProvider: (ProviderId?) -> Unit,
    usageCardDensity: UsageCardDensity,
    onToggleUsageCardDensity: () -> Unit,
    onSelectUsageCardDensity: ((UsageCardDensity) -> Unit)? = null,
    layoutMode: MyTokenLayoutMode,
    selectedDetailId: UUID?,
    onSelectDetail: (UUID?) -> Unit,
    onRefreshAll: () -> Unit,
    onRefreshCredential: (UUID) -> Unit,
    onRetryCredential: (UUID) -> Unit,
    onManageCredentials: () -> Unit,
    onOpenSettings: () -> Unit,
    onImportFromMac: () -> Unit,
    onAddManually: () -> Unit,
    globalAlertThresholds: AlertThresholds,
    alertThresholdOverrides: Map<UUID, AlertThresholds>,
    onEditCredential: (UUID) -> Unit,
    onDeleteCredential: (UUID) -> Unit,
    hasUpdateAvailable: Boolean,
    onOpenUpdate: () -> Unit,
    homeScrollStates: HomeScrollStates,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    val motionEnabled = rememberMyTokenMotionEnabled()
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val scope = rememberCoroutineScope()

    // 整窗比例：Configuration 的可用高度不含系统栏，补回后才不会把 4:3 推成 16:9。
    val configuration = LocalConfiguration.current
    val layoutDirection = LocalLayoutDirection.current
    val systemBars = WindowInsets.systemBars
    val windowWidthDp = configuration.screenWidthDp + with(density) {
        (systemBars.getLeft(this, layoutDirection) + systemBars.getRight(this, layoutDirection))
            .toDp()
            .value
    }
    val windowHeightDp = configuration.screenHeightDp + with(density) {
        (systemBars.getTop(this) + systemBars.getBottom(this)).toDp().value
    }
    val isLandscape = windowWidthDp > windowHeightDp
    val railWidth = WideHomeSpec.railWidth(layoutMode)
    val reportOrientation = WideHomeSpec.reportOrientation(isLandscape)
    val systemBarTopDp = with(density) { systemBars.getTop(density).toDp() }
    val systemBarBottomDp = with(density) { systemBars.getBottom(density).toDp() }
    val systemBarEndDp = with(density) {
        systemBars.getRight(density, layoutDirection).toDp()
    }
    // 收合头部只有顶部一条不透明琥珀 app bar（状态栏 + 报告行）；
    // 其下的琥珀→画布渐变放在整窗背景里、位于卡片背后，一直铺到导航栏上方，
    // 按当前窗口可用高度计算终点，不再使用固定 200dp 的半屏渐变。
    val headerBarHeight = WideHomeSpec.headerBarHeight

    val pagerState = rememberPagerState(
        initialPage = usageCardDensity.pageIndex(),
        pageCount = { 3 },
    )
    var pagerHasUserInput by remember { mutableStateOf(false) }
    var headerHeightPx by remember { mutableIntStateOf(0) }
    var windowHeightPx by remember { mutableIntStateOf(0) }
    // 收合后顶部行（状态栏 + logo/报告条）与下方列表必须共用同一条纵向渐变：
    // 把 washBg 的实色平台对齐到这一行的底边，再让剩余色标铺满下方整段高度。
    val headerFraction = if (windowHeightPx > 0) {
        with(density) { (systemBarTopDp + headerBarHeight).toPx() } / windowHeightPx
    } else {
        0f
    }
    val wideWash = remember(palette, headerFraction) {
        wideWashGradient(palette, headerFraction)
    }
    var collapsedPx by remember { mutableFloatStateOf(0f) }
    var highlightedCredentialId by remember { mutableStateOf<UUID?>(null) }
    var flashTick by remember { mutableIntStateOf(0) }
    var pendingLocateId by remember { mutableStateOf<UUID?>(null) }
    var deleteTarget by remember { mutableStateOf<CredentialCardUi?>(null) }

    val chromeVisible = !state.isLoading && allCards.isNotEmpty()
    val latestDensity by rememberUpdatedState(usageCardDensity)
    val latestToggleDensity by rememberUpdatedState(onToggleUsageCardDensity)
    val latestSelectDensity by rememberUpdatedState(onSelectUsageCardDensity)
    // 三档分段：优先直接选择；旧调用方仅提供 toggle 时只在简洁/完整间互切兜底，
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
    // 收起后的一行短票与手机竖屏导航摘要同口径：报告包含全部凭证。
    val reportFindings = remember(allCards) { homeReportFindings(allCards) }
    val collapsedHeadline = if (reportFindings.isEmpty()) allCards.size else reportFindings.size
    val collapsedTail = remember(reportFindings) { homeReportTail(reportFindings) }
    val collapsedTone = remember(reportFindings) { homeReportTone(reportFindings) }
    // 与手机竖屏收合报告同口径：告警凭证对应的供应商（去重、最多 4 个）直接显示在 app bar 上。
    val collapsedAlertProviders = remember(reportFindings) {
        reportFindings.map { it.providerId }.distinct().take(4)
    }
    // 卡片集合（筛选/凭证增删）变化时重建瀑布流状态：Compose 瀑布流按「索引」记忆列位，
    // 沿用旧状态会让剩余卡片留在原列、中间留下空洞；重建后按新集合从最左列重新铺排。
    val visibleCardIds = remember(visibleCards) { visibleCards.map { it.credential.id } }
    LaunchedEffect(visibleCardIds) {
        homeScrollStates.syncCardSet(visibleCardIds)
    }
    val syncLabel = state.lastUpdatedText ?: "刚刚同步"

    fun pageDensity(page: Int): UsageCardDensity = usageCardDensityForPage(page)

    fun scrollModeFor(cardDensity: UsageCardDensity): HomeScrollMode = when {
        cardDensity.isMinimal() -> HomeScrollMode.MinimalList
        cardDensity.isCompact() -> HomeScrollMode.CompactGrid
        else -> HomeScrollMode.FullWideGrid
    }

    fun activeScrollMode(): HomeScrollMode = scrollModeFor(pageDensity(pagerState.currentPage))

    fun activeScrollableState(): ScrollableState = when (activeScrollMode()) {
        HomeScrollMode.MinimalList -> homeScrollStates.minimal
        HomeScrollMode.CompactGrid -> homeScrollStates.compact
        HomeScrollMode.FullWideGrid -> homeScrollStates.fullWide
        HomeScrollMode.FullList -> homeScrollStates.full
    }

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

    fun collapseTargetFromList(cardDensity: UsageCardDensity = pageDensity(pagerState.currentPage)): Float {
        val max = headerHeightPx.toFloat()
        if (max <= 0f) return 0f
        val mode = scrollModeFor(cardDensity)
        val visible = when (mode) {
            HomeScrollMode.MinimalList -> homeScrollStates.minimal.layoutInfo.visibleItemsInfo
            HomeScrollMode.CompactGrid -> homeScrollStates.compact.layoutInfo.visibleItemsInfo
            HomeScrollMode.FullWideGrid -> homeScrollStates.fullWide.layoutInfo.visibleItemsInfo
            HomeScrollMode.FullList -> homeScrollStates.full.layoutInfo.visibleItemsInfo
        }
        val firstCardOffset = when (mode) {
            HomeScrollMode.MinimalList ->
                homeScrollStates.minimal.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == 0 }?.offset
            HomeScrollMode.CompactGrid ->
                homeScrollStates.compact.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == 0 }?.offset?.y
            HomeScrollMode.FullWideGrid ->
                homeScrollStates.fullWide.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == 0 }?.offset?.y
            HomeScrollMode.FullList ->
                homeScrollStates.full.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == 0 }?.offset
        }
        return collapseTargetForVisibleItems(max, firstCardOffset, visible.isNotEmpty())
    }

    // 报告/控制条是可收合的覆盖层；卡片列表原生滚动，头部只跟随位移。
    val headerScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val max = headerHeightPx.toFloat()
                if (max <= 0f) return Offset.Zero
                if (consumed.y < 0f) {
                    collapsedPx = (collapsedPx - consumed.y).coerceIn(0f, max)
                    return Offset.Zero
                }
                if (consumed.y > 0f && activePageFirstCardFullyVisible()) {
                    collapsedPx = (collapsedPx - consumed.y).coerceIn(0f, max)
                    return Offset.Zero
                }
                if (collapsedPx > 0f && available.y > 0f && !activePageCanScrollBackward()) {
                    val expand = min(available.y, collapsedPx)
                    collapsedPx -= expand
                    return Offset(0f, expand)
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

    // 三页各自保留滚动位置；落页后把头部对齐到新页，并持久化密度。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val settled = pageDensity(page)
                collapsedPx = collapseTargetFromList(settled)
                commitDensity(settled)
            }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling) pagerHasUserInput = true
            }
    }
    LaunchedEffect(usageCardDensity) {
        if (pagerHasUserInput) return@LaunchedEffect
        val target = usageCardDensity.pageIndex()
        if (pagerState.settledPage != target) {
            if (motionEnabled) {
                pagerState.animateScrollToPage(
                    target,
                    animationSpec = tween(
                        durationMillis = MyTokenMotion.modeSwitchDurationMillis(true),
                        easing = FastOutSlowInEasing,
                    ),
                )
            } else {
                pagerState.scrollToPage(target)
            }
        }
    }

    val headerHeightDp = with(density) { headerHeightPx.toDp() }
    // 收起进度只在绘制/图层阶段读取；滚动时这里不会整页重组。
    val collapseProgressState = remember {
        derivedStateOf {
            if (headerHeightPx <= 0) 0f else (collapsedPx / headerHeightPx).coerceIn(0f, 1f)
        }
    }
    val collapseProgress: () -> Float = { collapseProgressState.value }
    // 收合到一半后密度开关停靠进顶部琥珀条；滚动时只在越过阈值时重组一次。
    val pinnedDensityVisible by remember {
        derivedStateOf { collapseProgress() > 0.55f }
    }
    // 收合后卡片与顶部琥珀条的交界处用一条柔和渐隐过渡，替代硬边分割线。
    val collapsedEdgeVisible by remember {
        derivedStateOf {
            collapseProgress() > 0.5f &&
                when (scrollModeFor(pageDensity(pagerState.currentPage))) {
                    HomeScrollMode.MinimalList ->
                        homeScrollStates.minimal.firstVisibleItemIndex > 0 ||
                            homeScrollStates.minimal.firstVisibleItemScrollOffset > 0

                    HomeScrollMode.CompactGrid ->
                        homeScrollStates.compact.firstVisibleItemIndex > 0 ||
                            homeScrollStates.compact.firstVisibleItemScrollOffset > 0

                    HomeScrollMode.FullWideGrid ->
                        homeScrollStates.fullWide.firstVisibleItemIndex > 0 ||
                            homeScrollStates.fullWide.firstVisibleItemScrollOffset > 0

                    HomeScrollMode.FullList ->
                        homeScrollStates.full.firstVisibleItemIndex > 0 ||
                            homeScrollStates.full.firstVisibleItemScrollOffset > 0
                }
        }
    }

    // 全窗背景：顶部（状态栏 + 报告行）整块不透明主题实色，向下使用 washBg 渐变到画布色。
    // 预渲染成整窗位图，滚动时只贴一张图，不逐帧新建 shader。
    val gradientCache = remember(palette) {
        WideGradientBitmapCache()
    }
    val view = LocalView.current
    val activity = remember(view) { view.context.findActivity() }
    val latestDetailId by rememberUpdatedState(selectedDetailId)
    LaunchedEffect(activity, view, colors.canvas, palette) {
        val window = activity?.window ?: return@LaunchedEffect
        // 状态栏图标深浅跟随状态栏后面的渐变颜色；只在跨过明暗阈值时写一次。
        snapshotFlow {
            if (latestDetailId != null) {
                // 详情遮罩把整窗压暗，系统栏改用浅色图标。
                Triple(false, false, true)
            } else {
                val p = collapseProgressState.value
                val statusDark =
                    lerp(colors.canvas, palette.solid, p).luminance() > 0.5f
                // 导航栏/手势条始终是画布色，图标深浅只跟画布明暗走，不再跟随收合变主题色。
                val navDark = colors.canvas.luminance() > 0.5f
                Triple(statusDark, navDark, false)
            }
        }
            .distinctUntilChanged()
            .collect { (statusDark, navDark, detailOpen) ->
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = statusDark
                controller.isAppearanceLightNavigationBars = navDark
                // 系统导航栏也设成画布色；只有详情遮罩打开时才用遮罩色。
                window.navigationBarColor = if (detailOpen) {
                    colors.scrim.toArgb()
                } else {
                    colors.canvas.toArgb()
                }
            }
    }
    DisposableEffect(activity, view) {
        val window = activity?.window
        // 三键导航默认会给透明导航栏加一层对比度遮罩，会盖住收合后的琥珀色。
        // 大屏自己保证背景对比度，因此关闭这层系统遮罩。
        val previousContrast = window?.isNavigationBarContrastEnforced
        val previousNavColor = window?.navigationBarColor
        window?.isNavigationBarContrastEnforced = false
        onDispose {
            if (window == null) return@onDispose
            val controller = WindowCompat.getInsetsController(window, view)
            val canvasDark = colors.canvas.luminance() > 0.5f
            controller.isAppearanceLightStatusBars = canvasDark
            controller.isAppearanceLightNavigationBars = canvasDark
            if (previousContrast != null) {
                window.isNavigationBarContrastEnforced = previousContrast
            }
            if (previousNavColor != null) {
                window.navigationBarColor = previousNavColor
            }
        }
    }

    fun selectDensity(targetDensity: UsageCardDensity) {
        val target = targetDensity.pageIndex()
        scope.launch {
            if (motionEnabled) {
                // 固定时长的 tween 比默认弹簧尾段更短，减少模式切换的耗时帧。
                pagerState.animateScrollToPage(
                    target,
                    animationSpec = tween(
                        durationMillis = MyTokenMotion.modeSwitchDurationMillis(true),
                        easing = FastOutSlowInEasing,
                    ),
                )
            } else {
                pagerState.scrollToPage(target)
            }
        }
    }

    val densityProgress: () -> Float = {
        (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 2f)
    }

    fun locateNow(id: UUID) {
        val index = visibleCards.indexOfFirst { it.credential.id == id }
        if (index < 0) return
        val currentMode = activeScrollMode()
        scope.launch {
            // 定位滚动不会派发 nested scroll，让头部跟随定位过程同步收起。
            val collapseTracker = launch {
                snapshotFlow { collapseTargetFromList() }
                    .distinctUntilChanged()
                    .collect { collapsedPx = it }
            }
            locateCard(
                states = homeScrollStates,
                mode = currentMode,
                index = index,
                // 宽屏列表铺满窗口，contentPadding 的顶部留白由定位函数内部补偿；
                // 目标在可见区内居中即可，不再叠加报告高度。
                centerBiasPx = 0f,
                durationMillis = MyTokenMotion.locateDurationMillis(motionEnabled),
            )
            collapseTracker.cancel()
            collapsedPx = collapseTargetFromList()
            highlightedCredentialId = id
            flashTick += 1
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
            // 报告口径始终是全部凭证；定位被筛掉的卡片时先恢复全部。
            onSelectProvider(null)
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

    val requestedDetailCard = allCards.firstOrNull { it.credential.id == selectedDetailId }
    // 凭证被删除或集合变化导致目标消失时收起详情；加载中先等卡片恢复。
    LaunchedEffect(selectedDetailId, requestedDetailCard, state.isLoading) {
        if (!state.isLoading && selectedDetailId != null && requestedDetailCard == null) {
            onSelectDetail(null)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            // 整窗统一背景：左轨、卡片区和系统栏后面都是同一张画布 + 票面黄渐变。
            // 滚动时 drawBehind 只贴一张缓存位图，不重组、不逐帧新建 shader。
            .background(colors.canvas)
            .onSizeChanged { windowHeightPx = it.height }
            .drawBehind {
                val p = collapseProgress()
                if (p > 0.001f) {
                    // 顶部状态栏 + 报告行整块保持不透明票面黄，再向下渐变到画布色。
                    // 整窗同一张背景图：左轨与内容区共用，不会出现左右两条渐变。
                    val headerPx = systemBarTopDp.toPx() + headerBarHeight.toPx()
                    // 渐变终点 = 当前窗口底部再减去系统导航栏高度，即导航栏上方的可用底边；
                    // 高度随窗口/横竖屏变化，1280/1024/800 都是整屏渐变。
                    val gradientBottomPx = (size.height - systemBarBottomDp.toPx())
                        .coerceAtLeast(headerPx + 1f)
                        .coerceAtMost(size.height)
                    val target = IntSize(
                        size.width.toInt().coerceAtLeast(1),
                        size.height.toInt().coerceAtLeast(1),
                    )
                    val cached = gradientCache.bitmap
                    val bitmap = if (
                        cached != null &&
                        gradientCache.size == target &&
                        gradientCache.headerPx == headerPx &&
                        gradientCache.gradientBottomPx == gradientBottomPx &&
                        gradientCache.wash == wideWash
                    ) {
                        cached
                    } else {
                        val created = ImageBitmap(target.width, target.height)
                        CanvasDrawScope().draw(
                            density = this,
                            layoutDirection = layoutDirection,
                            canvas = Canvas(created),
                            size = Size(target.width.toFloat(), target.height.toFloat()),
                        ) {
                            // 整窗只画这一条渐变：实色平台已按 headerFraction 对齐到
                            // 顶部行底边，下方直接连续过渡到画布色，不再另叠实色块。
                            drawRect(brush = wideWash.toBrush())
                        }
                        gradientCache.bitmap = created
                        gradientCache.size = target
                        gradientCache.headerPx = headerPx
                        gradientCache.gradientBottomPx = gradientBottomPx
                        gradientCache.wash = wideWash
                        created
                    }
                    drawImage(
                        image = bitmap,
                        dstSize = target,
                        alpha = p,
                    )
                }
            },
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            WideProviderRail(
                providers = providers,
                counts = providerCounts,
                selectedProvider = selectedProvider,
                onSelectProvider = {
                    pendingLocateId = null
                    onSelectProvider(it)
                },
                allTotal = allCards.size,
                isRefreshing = state.isRefreshingAll,
                hasUpdateAvailable = hasUpdateAvailable,
                onRefreshAll = onRefreshAll,
                onOpenSettings = onOpenSettings,
                onUpdateClick = onOpenUpdate,
                railWidth = railWidth,
                collapseProgress = collapseProgress,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clipToBounds(),
            ) {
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

                    else -> {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(
                                    start = 16.dp,
                                    end = 16.dp + systemBarEndDp,
                                ),
                        ) {
                            val compactColumns = remember(maxWidth, fontScale) {
                                WideHomeSpec.compactColumns(maxWidth, fontScale)
                            }
                            val fullColumns = remember(maxWidth, fontScale) {
                                WideHomeSpec.fullColumns(maxWidth, fontScale)
                            }
                            HorizontalPager(
                                state = pagerState,
                                // 三档密度的相邻页提前组合并测量：切换密度时只做图层位移动画，
                                // 不会在按钮按下时才开始组合另一页的卡片。
                                beyondViewportPageCount = 1,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .nestedScroll(headerScrollConnection)
                                    .testTag("home_pager"),
                                key = { page -> page },
                            ) { page ->
                                val pageDensity = pageDensity(page)
                                // 静止时只有当前页进入无障碍树和测试语义树。
                                val pageActive by remember {
                                    derivedStateOf {
                                        pagerState.isScrollInProgress ||
                                            pagerState.settledPage == page
                                    }
                                }
                                val pageSemantics = if (pageActive) {
                                    Modifier.testTag("home_page_active")
                                } else {
                                    Modifier.clearAndSetSemantics { }
                                }
                                Box(modifier = Modifier.fillMaxSize().then(pageSemantics)) {
                                    WideCardsPage(
                                        density = pageDensity,
                                        columns = when {
                                            pageDensity.isMinimal() -> 1
                                            pageDensity.isCompact() -> compactColumns
                                            else -> fullColumns
                                        },
                                        cards = visibleCards,
                                        layoutMode = layoutMode,
                                        selectedDetailId = selectedDetailId,
                                        highlightedCredentialId = highlightedCredentialId,
                                        flashTick = flashTick,
                                        headerHeightDp = headerHeightDp,
                                        bottomInset = systemBarBottomDp,
                                        scrollStates = homeScrollStates,
                                        onOpenCard = { id ->
                                            onSelectDetail(if (selectedDetailId == id) null else id)
                                        },
                                        onRefreshCard = onRefreshCredential,
                                        onRetryCard = onRetryCredential,
                                        onManageCredentials = onManageCredentials,
                                    )
                                }
                            }

                            if (chromeVisible) {
                                // 报告和工具条是覆盖层：只做图层位移，不改变分页区高度。
                                // 背景统一由整窗渐变承担，这里不再额外叠一层底衬。
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        // 先量完整高度（含状态栏避让），卡片顶部留白才能
                                        // 与报告 + 控制条的真实底部对齐。
                                        .onSizeChanged { headerHeightPx = it.height }
                                        // 状态栏后面的背景由整窗渐变负责；内容避开状态栏，
                                        // 收起后卡片可以继续滚到状态栏后面。
                                        .windowInsetsPadding(
                                            WindowInsets.systemBars.only(
                                                WindowInsetsSides.Top,
                                            ),
                                        )
                                        .graphicsLayer {
                                            translationY = -headerHeightPx * collapseProgress()
                                        }
                                        // 与小屏一致：报告区域自带不透明底衬（画布色 + 同一条
                                        // washBg 切片），上滑时整块“纸面”一起藏到导航条和状态栏
                                        // 后面，下方卡片不会从报告中间透出来造成两层交错。
                                        .drawBehind {
                                            val p = collapseProgress()
                                            drawRect(colors.canvas)
                                            val pageHeight = windowHeightPx.toFloat()
                                            if (p > 0.001f && pageHeight > 0f) {
                                                val topPx = -headerHeightPx * p
                                                val startFraction =
                                                    (topPx / pageHeight).coerceIn(0f, 1f)
                                                val endFraction =
                                                    ((topPx + size.height) / pageHeight)
                                                        .coerceIn(0f, 1f)
                                                drawRect(
                                                    brush = wideWash.verticalSlice(
                                                        startFraction = startFraction,
                                                        endFraction = endFraction,
                                                    ),
                                                    alpha = p,
                                                )
                                            }
                                        }
                                        // 报告本身不可滚动：在头部直接上/下拖也驱动当前列表滚动。
                                        .pointerInput(Unit) {
                                            detectVerticalDragGestures { change, dragAmount ->
                                                if (dragAmount < 0f) {
                                                    // dispatchRawDelta 正值向列表尾部滚动，与手势方向相反。
                                                    val consumed = activeScrollableState()
                                                        .dispatchRawDelta(-dragAmount)
                                                    collapsedPx = (collapsedPx + consumed)
                                                        .coerceIn(0f, headerHeightPx.toFloat())
                                                } else if (!activePageCanScrollBackward()) {
                                                    if (collapsedPx > 0f) {
                                                        collapsedPx = (collapsedPx - dragAmount)
                                                            .coerceIn(0f, headerHeightPx.toFloat())
                                                    } else {
                                                        val consumed = activeScrollableState()
                                                            .dispatchRawDelta(-dragAmount)
                                                        if (activePageFirstCardFullyVisible()) {
                                                            collapsedPx = (collapsedPx + consumed)
                                                                .coerceIn(0f, headerHeightPx.toFloat())
                                                        }
                                                    }
                                                } else {
                                                    val consumed = activeScrollableState()
                                                        .dispatchRawDelta(-dragAmount)
                                                    if (activePageFirstCardFullyVisible()) {
                                                        collapsedPx = (collapsedPx + consumed)
                                                            .coerceIn(0f, headerHeightPx.toFloat())
                                                    }
                                                }
                                                change.consume()
                                            }
                                        }
                                        .testTag("home_wide_collapsing_header"),
                                ) {
                                    WideReportHeader(
                                        cards = allCards,
                                        syncText = state.lastUpdatedText ?: "刚刚同步",
                                        orientation = reportOrientation,
                                        onLocate = ::requestLocate,
                                        density = usageCardDensity,
                                        onSelectDensity = ::selectDensity,
                                        densityProgress = densityProgress,
                                        showDensitySwitch = !pinnedDensityVisible,
                                    )
                                }
                                // 顶部导航条画在报告之上：上滑时报告整块滑到它后面，
                                // 状态栏区域也不会露出报告内容，减少两层交错。
                                // 顶部只保留这一条不透明琥珀 app bar（状态栏 + 48dp 报告行）：
                                // 卡片从它下方立刻出现，向上滚动经过时被它完全盖住。
                                // 淡入随收合进度推进，但会在第一张卡片可能进入 app bar 区域
                                // 之前就达到完全不透明，因此任何卡片都不会透过 app bar 显示。
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(systemBarTopDp + headerBarHeight)
                                        .drawBehind {
                                            val p = collapseProgress()
                                            if (p > 0.001f) {
                                                // 顶部导航条尽早变实：上滑一开始就把报告压在它后面，
                                                // 而不是长时间半透明、与下面的卡片互相透叠。
                                                val alpha = (p / 0.15f).coerceIn(0f, 1f)
                                                drawRect(
                                                    color = palette.solid,
                                                    alpha = alpha,
                                                )
                                            }
                                        }
                                        .testTag("home_wide_app_bar"),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (chromeVisible) {
            // 收合后的报告行直接落在不透明实色渐变头上，不再有独立底板/圆角票。
            WideCollapsedReportTicket(
                headlineCount = collapsedHeadline,
                tail = collapsedTail,
                tone = collapsedTone,
                syncText = syncLabel,
                alertProviders = collapsedAlertProviders,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(
                        start = railWidth,
                        top = systemBarTopDp,
                        end = systemBarEndDp,
                    )
                    .fillMaxWidth()
                    .height(headerBarHeight)
                    .graphicsLayer {
                        // 在密度控制条仍位于顶部琥珀条内时就完成淡入，
                        // 让收合报告条与右侧密度开关同排时都是清晰可读的状态。
                        alpha = ((collapseProgress() - 0.35f) / 0.35f).coerceIn(0f, 1f)
                    }
                    .testTag("home_wide_collapsed_ticket"),
            )
            // 收合后密度开关停靠在顶部琥珀条右侧，与左侧报告胶囊同高、同圆角、垂直居中；
            // 未收合时仍使用报告下方的控制条，避免两套控件同时可点。
            if (pinnedDensityVisible) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = systemBarTopDp, end = systemBarEndDp + 16.dp)
                        .height(headerBarHeight)
                        .testTag("home_wide_pinned_density"),
                    contentAlignment = Alignment.Center,
                ) {
                    DensityModeSwitch(
                        density = usageCardDensity,
                        onSelect = ::selectDensity,
                        progress = densityProgress,
                        trackTestTag = "usage_density_toggle_pinned",
                    )
                }
            }
            // 收合后卡片顶部渐隐到琥珀条，接近小屏的模糊过渡，避免交界处割裂。
            if (collapsedEdgeVisible) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(
                            start = railWidth + 16.dp,
                            top = systemBarTopDp + headerBarHeight,
                            end = systemBarEndDp + 16.dp,
                        )
                        .fillMaxWidth()
                        .height(12.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(colors.line, colors.line.copy(alpha = 0f)),
                            ),
                        )
                        .testTag("home_scroll_edge"),
                )
            }
            // 底部导航栏/手势条区域保持画布色，收合时也不跟着变琥珀。
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(systemBarBottomDp)
                    .background(colors.canvas)
                    .testTag("home_wide_nav_bar_tint"),
            )
        }

        WideDetailDrawer(
            selectedCard = requestedDetailCard,
            layoutMode = layoutMode,
            globalAlertThresholds = globalAlertThresholds,
            alertThresholdOverrides = alertThresholdOverrides,
            onClose = { onSelectDetail(null) },
            onRefresh = onRefreshCredential,
            onEdit = onEditCredential,
            onDelete = { deleteTarget = it },
        )
    }

    deleteTarget?.let { target ->
        CredentialDeleteDialog(
            target = target.credential,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                onDeleteCredential(target.credential.id)
            },
        )
    }
}

/** 单页卡片区：按密度选手机同款布局，列宽以手机竖屏卡宽为基准。 */
@Composable
private fun WideCardsPage(
    density: UsageCardDensity,
    columns: Int,
    cards: List<CredentialCardUi>,
    layoutMode: MyTokenLayoutMode,
    selectedDetailId: UUID?,
    highlightedCredentialId: UUID?,
    flashTick: Int,
    headerHeightDp: Dp,
    bottomInset: Dp,
    scrollStates: HomeScrollStates,
    onOpenCard: (UUID) -> Unit,
    onRefreshCard: (UUID) -> Unit,
    onRetryCard: (UUID) -> Unit,
    onManageCredentials: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val spacing = when {
        density.isMinimal() -> WideHomeSpec.minimalCardSpacing
        density.isCompact() -> WideHomeSpec.compactCardSpacing
        else -> WideHomeSpec.fullCardSpacing
    }
    val mode = when {
        density.isMinimal() -> HomeScrollMode.MinimalList
        density.isCompact() -> HomeScrollMode.CompactGrid
        else -> HomeScrollMode.FullWideGrid
    }
    val contentPadding = PaddingValues(
        top = headerHeightDp + 2.dp,
        bottom = 12.dp + bottomInset,
    )
    Box(modifier = Modifier.fillMaxSize()) {
        when (mode) {
            // 极简单列单行列表：宽屏/平板保持单列限宽居中，不铺成多列瀑布流。
            // 别名列宽按当前可见列表最长别名自适应（同帧所有进度卡共用同一 M）。
            HomeScrollMode.MinimalList -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                MinimalAliasLayoutHost(
                    cards = cards,
                    modifier = Modifier
                        .widthIn(max = WideHomeSpec.minimalListMaxWidth)
                        .fillMaxWidth()
                        .fillMaxHeight(),
                ) {
                    LazyColumn(
                        state = scrollStates.minimal,
                        modifier = Modifier
                            .widthIn(max = WideHomeSpec.minimalListMaxWidth)
                            .fillMaxWidth()
                            .fillMaxHeight()
                            .testTag(homeGridTag(mode, 1)),
                        contentPadding = contentPadding,
                        verticalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        itemsIndexed(
                            items = cards,
                            key = { _, card -> card.credential.id },
                            contentType = { _, _ -> "credential-usage-card" },
                        ) { _, card ->
                            CredentialUsageCard(
                                card = card,
                                metricColumns = 2,
                                layoutMode = layoutMode,
                                usageCardDensity = density,
                                selected = selectedDetailId == card.credential.id,
                                highlightSignal =
                                    if (highlightedCredentialId == card.credential.id) flashTick else 0,
                                flat = true,
                                onOpen = { onOpenCard(card.credential.id) },
                                onRefresh = { onRefreshCard(card.credential.id) },
                                onRetry = { onRetryCard(card.credential.id) },
                            )
                        }
                        item(key = "credential_end", contentType = "credential-end") {
                            CredentialEndActions(onManage = onManageCredentials)
                        }
                    }
                }
            }

            HomeScrollMode.CompactGrid -> LazyVerticalStaggeredGrid(
                state = scrollStates.compact,
                columns = StaggeredGridCells.Fixed(columns),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(homeGridTag(mode, columns)),
                contentPadding = contentPadding,
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalItemSpacing = spacing,
            ) {
                staggeredItems(
                    items = cards,
                    key = { it.credential.id },
                    contentType = { "credential-usage-card" },
                ) { card ->
                    CredentialUsageCard(
                        card = card,
                        metricColumns = 2,
                        layoutMode = layoutMode,
                        usageCardDensity = density,
                        selected = selectedDetailId == card.credential.id,
                        highlightSignal =
                            if (highlightedCredentialId == card.credential.id) flashTick else 0,
                        flat = true,
                        onOpen = { onOpenCard(card.credential.id) },
                        onRefresh = { onRefreshCard(card.credential.id) },
                        onRetry = { onRetryCard(card.credential.id) },
                    )
                }
                item(
                    key = "credential_end",
                    contentType = "credential-end",
                    span = StaggeredGridItemSpan.FullLine,
                ) {
                    CredentialEndActions(onManage = onManageCredentials)
                }
            }

            // 完整卡与简洁卡一样走瀑布流：每列按卡片实际高度紧接着排，不再按行对齐留白；
            // 卡片内部仍是手机竖屏的左右分栏（见 CredentialUsageCard 的 FullUsageCardBody）。
            HomeScrollMode.FullWideGrid -> LazyVerticalStaggeredGrid(
                state = scrollStates.fullWide,
                columns = StaggeredGridCells.Fixed(columns),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(homeGridTag(mode, columns)),
                contentPadding = contentPadding,
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalItemSpacing = spacing,
            ) {
                staggeredItems(
                    items = cards,
                    key = { it.credential.id },
                    contentType = { "credential-usage-card" },
                ) { card ->
                    CredentialUsageCard(
                        card = card,
                        metricColumns = 2,
                        layoutMode = layoutMode,
                        usageCardDensity = density,
                        selected = selectedDetailId == card.credential.id,
                        highlightSignal =
                            if (highlightedCredentialId == card.credential.id) flashTick else 0,
                        flat = true,
                        onOpen = { onOpenCard(card.credential.id) },
                        onRefresh = { onRefreshCard(card.credential.id) },
                        onRetry = { onRetryCard(card.credential.id) },
                    )
                }
                item(
                    key = "credential_end",
                    contentType = "credential-end",
                    span = StaggeredGridItemSpan.FullLine,
                ) {
                    CredentialEndActions(onManage = onManageCredentials)
                }
            }

            HomeScrollMode.FullList -> Unit
        }
    }
}

/**
 * 报告 + 密度控制条：报告在上，控制条在报告与卡片之间、右对齐。
 * 横屏/竖屏使用同一结构，密度开关始终横排，不再随更新状态改变方向。
 */
@Composable
private fun WideReportHeader(
    cards: List<CredentialCardUi>,
    syncText: String,
    orientation: WideReportOrientation,
    onLocate: (UUID) -> Unit,
    density: UsageCardDensity,
    onSelectDensity: (UsageCardDensity) -> Unit,
    densityProgress: () -> Float,
    showDensitySwitch: Boolean,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        WideHomeHealthReport(
            cards = cards,
            syncText = syncText,
            orientation = orientation,
            onLocate = onLocate,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(WideHomeSpec.reportControlsHeight)
                .testTag("home_wide_report_controls"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            // 停靠开关出现后，原控制条只保留占位高度，避免同屏出现两个开关。
            if (showDensitySwitch) {
                DensityModeSwitch(
                    density = density,
                    onSelect = onSelectDensity,
                    progress = densityProgress,
                )
            }
        }
    }
}

/** 收起后的单行短票：数量 + 结论 + 告警供应商 logo + 最近同步，与左轨 logo 行齐平。 */
@Composable
private fun WideCollapsedReportTicket(
    headlineCount: Int,
    tail: String,
    tone: HomeHealthTone,
    syncText: String,
    alertProviders: List<ProviderId>,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    val pillShape = RoundedCornerShape(WideHomeSpec.collapsedTicketHeight / 2)
    Row(
        modifier = modifier.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 报告胶囊与右侧密度开关同高（32dp）、同圆角（16dp），
        // 两者在同一行内垂直居中，收合后上下沿齐平。
        Row(
            modifier = Modifier
                .weight(1f)
                .height(WideHomeSpec.collapsedTicketHeight)
                .clip(pillShape)
                .background(palette.collapsedPillBg)
                .border(width = 1.dp, color = palette.decStroke, shape = pillShape)
                .padding(horizontal = 12.dp)
                .testTag("home_wide_collapsed_pill"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$headlineCount 个凭证",
                style = MyTokenType.label,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
                maxLines = 1,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = tail,
                style = MyTokenType.caption,
                fontWeight = FontWeight.Medium,
                color = severityAccent(
                    tone,
                    palette.sub,
                    colors.reportNavCritical,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 复用手机竖屏收合报告的告警 logo 呈现：告警凭证对应供应商的图标（去重、最多 4 个）。
            alertProviders.forEachIndexed { index, provider ->
                Spacer(modifier = Modifier.width(5.dp))
                ProviderLogoPlate(
                    painter = painterResource(ProviderCatalog.logoRes(provider)),
                    contentDescription = null,
                    size = 20.dp,
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = 2.dp,
                    modifier = Modifier.testTag("home_wide_alert_logo_$index"),
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "最近同步 ${reportSyncLabel(syncText)}",
                style = MyTokenType.caption,
                color = palette.sub,
                maxLines = 1,
            )
        }
        // 右侧给固定在琥珀条内的密度开关留出同样的宽度，8dp 间距与票面胶囊分隔。
        Spacer(modifier = Modifier.width(WideHomeSpec.densitySwitchWidth + 8.dp))
    }
}

/** 左侧 64/72dp 图标轨：品牌 logo 即“全部”入口，其后是供应商，底部固定刷新/设置/凭证管理。 */
@Composable
private fun WideProviderRail(
    providers: List<ProviderId>,
    counts: Map<ProviderId, Int>,
    selectedProvider: ProviderId?,
    onSelectProvider: (ProviderId?) -> Unit,
    allTotal: Int,
    isRefreshing: Boolean,
    hasUpdateAvailable: Boolean,
    onRefreshAll: () -> Unit,
    onOpenSettings: () -> Unit,
    onUpdateClick: () -> Unit,
    railWidth: Dp,
    collapseProgress: () -> Float,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    val darkTheme = colors.canvas.luminance() < 0.5f
    val motionEnabled = rememberMyTokenMotionEnabled()
    // 只有刷新时才启动旋转动画，避免静止时还有一个无限动画在跑。
    val spin = if (isRefreshing && motionEnabled) {
        val transition = rememberInfiniteTransition(label = "wide-rail-refresh")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
            label = "wide-rail-refresh-spin",
        )
    } else {
        null
    }

    Column(
        modifier = Modifier
            .width(railWidth)
            .fillMaxHeight()
            // 背景透明，让整窗渐变一直铺到左轨；与内容之间不再画竖向分割线。
            .windowInsetsPadding(
                WindowInsets.systemBars.only(
                    WindowInsetsSides.Start +
                        WindowInsetsSides.Top +
                        WindowInsetsSides.Bottom,
                ),
            )
            .testTag("home_wide_rail"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 顶部产品 logo 就是“全部供应商”入口：点击清除供应商筛选、查询全部凭证。
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.RadioButton, onClick = { onSelectProvider(null) })
                .semantics {
                    selected = selectedProvider == null
                    contentDescription = "全部供应商，$allTotal 个凭证"
                }
                .testTag("home_wide_rail_all"),
            contentAlignment = Alignment.Center,
        ) {
            // 品牌入口同样是图标：和供应商图标共用一层卡片底盘；
            // 收起时底盘随进度融回琥珀票面，不压住反色后的黑色商标。
            RailLogoPlate(collapseProgress = collapseProgress) {
                Box(modifier = Modifier.size(30.dp)) {
                    if (darkTheme == palette.lightInk) {
                        MyTokenBrandMark(
                            size = 30.dp,
                            darkTheme = darkTheme,
                            modifier = Modifier.testTag("home_wide_rail_brand"),
                        )
                    } else {
                        MyTokenBrandMark(
                            size = 30.dp,
                            darkTheme = darkTheme,
                            modifier = Modifier
                                .graphicsLayer { alpha = 1f - collapseProgress() }
                                .testTag("home_wide_rail_brand"),
                        )
                        // 收起后底盘融进主题票面，品牌标按票头明暗反色。
                        MyTokenBrandMark(
                            size = 30.dp,
                            darkTheme = palette.lightInk,
                            modifier = Modifier
                                .graphicsLayer { alpha = collapseProgress() }
                                .testTag("home_wide_rail_brand_themed"),
                        )
                    }
                }
            }
            if (selectedProvider == null) {
                // 与供应商按钮一致的选中指示条，表明当前展示的是全部凭证。
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(3.dp)
                        .height(20.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(colors.ink),
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            providers.forEach { provider ->
                val logoRes = ProviderCatalog.logoRes(provider)
                // 方案 B：运行时按 logo 不透明像素的平均亮度判断是否需要浅色底盘；
                // 纯黑 logo 才提亮，蓝色、彩色 logo 继续用与卡片一致的 surface。
                val logoIsDark = rememberProviderLogoIsDark(logoRes)
                RailSelectionButton(
                    selected = selectedProvider == provider,
                    contentDescription =
                        "${ProviderCatalog.displayName(provider)}，${counts[provider] ?: 0} 个凭证",
                    tag = "home_wide_rail_provider_${provider.rawValue}",
                    onClick = {
                        onSelectProvider(if (selectedProvider == provider) null else provider)
                    },
                ) {
                    RailLogoPlate(useLightPlateWhenDark = logoIsDark) {
                        Image(
                            painter = painterResource(logoRes),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .width(28.dp)
                .height(1.dp)
                .background(colors.line),
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (hasUpdateAvailable) {
            // 更新提示移到左轨刷新按钮上方，只有小箭头做呼吸动画。
            RailActionButton(
                contentDescription = "有新版本，查看更新",
                tag = "home_wide_rail_update",
                onClick = onUpdateClick,
            ) {
                BreathingUpdateArrow(
                    tint = colors.actionFill,
                    modifier = Modifier.size(20.dp),
                    motionEnabled = motionEnabled,
                )
            }
        }
        RailActionButton(
            contentDescription = if (isRefreshing) "正在刷新全部凭证" else "刷新全部凭证",
            tag = "home_wide_rail_refresh",
            onClick = onRefreshAll,
        ) {
            ReportRefreshGlyph(
                tint = colors.muted,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = spin?.value ?: 0f },
            )
        }
        RailActionButton(
            contentDescription = "打开设置",
            tag = "home_open_settings",
            onClick = onOpenSettings,
        ) {
            Icon(
                imageVector = Icons.Filled.Settings,
                contentDescription = null,
                tint = colors.muted,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

/** 更新图标：与设置页“检测更新”的 ArrowCircleUp 一致，只让图标呼吸。 */
@Composable
private fun BreathingUpdateArrow(
    tint: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    motionEnabled: Boolean,
) {
    val pulse = if (motionEnabled) {
        val transition = rememberInfiniteTransition(label = "wide-rail-update-breath")
        transition.animateFloat(
            initialValue = 0.4f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_400, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "wide-rail-update-arrow",
        )
    } else {
        null
    }
    Icon(
        imageVector = Icons.Outlined.ArrowCircleUp,
        contentDescription = null,
        tint = tint,
        modifier = modifier.graphicsLayer {
            val p = pulse?.value ?: 1f
            alpha = 0.45f + 0.55f * p
            val scale = 0.9f + 0.1f * p
            scaleX = scale
            scaleY = scale
        },
    )
}

/**
 * 左轨图标底盘：浅色外观使用白卡 surface 与发丝描边，只做承托，
 * 不改变图标尺寸、按钮间距或列宽。
 *
 * [useLightPlateWhenDark] 为 true 时（方案 B 判定的深色 logo），深色外观改用
 * #E2E5E9 → #D9DDE2 的柔和浅灰底盘，并叠一层极轻竖向渐变与 1px 描边，
 * 让纯黑 logo 按原色显示仍可辨认，同时避免纯白贴纸感；
 * 其它 logo 继续沿用卡片 surface，深色页面不会出现整列浅色块。
 *
 * 传入 [collapseProgress] 时（顶部品牌入口），底盘颜色随收起进度融回琥珀票面，
 * 收起后与 app bar 同色，不会压住为琥珀底反色出来的黑色商标。
 */
@Composable
private fun RailLogoPlate(
    collapseProgress: (() -> Float)? = null,
    useLightPlateWhenDark: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val darkTheme = colors.canvas.luminance() < 0.5f
    val lightPlate = darkTheme && useLightPlateWhenDark
    val plateColor = if (lightPlate) colors.railLogoPlateBottom else colors.surface
    val plateBorder = if (lightPlate) colors.railLogoPlateBorder else colors.hairline
    // 浅底盘画极轻的竖向渐变（#E2E5E9 → #D9DDE2）；品牌入口的收起进度仍走纯色插值。
    val plateBrush = if (lightPlate && collapseProgress == null) {
        Brush.verticalGradient(
            colors = listOf(colors.railLogoPlateTop, colors.railLogoPlateBottom),
        )
    } else {
        null
    }
    val radius = 12.dp
    Box(
        modifier = Modifier
            .size(40.dp)
            .drawBehind {
                val progress = collapseProgress?.invoke() ?: 0f
                val corner = CornerRadius(radius.toPx())
                if (plateBrush != null) {
                    drawRoundRect(brush = plateBrush, cornerRadius = corner)
                } else {
                    drawRoundRect(
                        color = lerp(plateColor, colors.reportTicket, progress),
                        cornerRadius = corner,
                    )
                }
                if (progress < 1f) {
                    drawRoundRect(
                        color = plateBorder.copy(alpha = 1f - progress),
                        cornerRadius = corner,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun RailSelectionButton(
    selected: Boolean,
    contentDescription: String,
    tag: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(shape)
            // 不再垫选中/未选中底板：图标直接落在整窗渐变上，只保留左侧选中指示条。
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                this.selected = selected
                this.contentDescription = contentDescription
            }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        content()
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.ink),
            )
        }
    }
}

@Composable
private fun RailActionButton(
    contentDescription: String,
    tag: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** 从 Compose 的 LocalView context 找到宿主 Activity，用于状态栏图标明暗。 */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 大屏整窗 wash：把 washBg 顶部的实色平台重新对齐到 [headerFraction]
 * （状态栏 + 收合报告行的底边），其余色标均摊到下方列表区域。
 *
 * 原始 washBg 的实色平台只占整窗高度约 11–12%；横屏窗口矮，48dp 报告行
 * 占比更大，若直接叠一块实色就会在行底出现「实色 → 已过渡色」的断层。
 * 平台内的色标统一换成 [MyTokenThemePalette.solid]，与 app bar 完全同色，
 * 保证从顶部行到列表底部是一条连续渐变。
 */
internal fun wideWashGradient(
    palette: MyTokenThemePalette,
    headerFraction: Float,
): MyTokenGradient {
    val gradient = palette.washGradient
    val first = gradient.stops.firstOrNull() ?: return gradient
    val plateauEnd = gradient.stops.firstOrNull { it.color != first.color }?.offset
        ?: return gradient
    val header = headerFraction.coerceIn(0f, 0.92f)
    if (header <= 0f || plateauEnd <= 0f || plateauEnd >= 1f) return gradient
    val rest = 1f - plateauEnd
    val stops = gradient.stops.map { stop ->
        val offset = if (stop.offset <= plateauEnd) {
            header * (stop.offset / plateauEnd)
        } else {
            header + (stop.offset - plateauEnd) / rest * (1f - header)
        }
        MyTokenGradientStop(
            offset = offset,
            color = if (stop.offset <= plateauEnd) palette.solid else stop.color,
        )
    }
    return MyTokenGradient(angleDegrees = gradient.angleDegrees, stops = stops)
}

/** 全窗渐变的位图缓存；只在窗口尺寸、头部高度或渐变终点变化时重建。 */
private class WideGradientBitmapCache {
    var bitmap: ImageBitmap? = null
    var size: IntSize = IntSize.Zero
    var headerPx: Float = -1f
    var gradientBottomPx: Float = -1f
    var wash: MyTokenGradient? = null
}
