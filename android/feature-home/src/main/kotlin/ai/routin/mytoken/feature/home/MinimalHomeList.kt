package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.UsageCardDensity
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.util.UUID
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 极简模式单列列表：全宽单行卡 + 长按拖拽排序（复用完整列表的手势、让位动画、
 * 边缘自动滚动与 [mapDragMoveToFullOrder] → `reorderCredentials` 落位语义）。
 */
@Composable
internal fun MinimalHomeListPage(
    cards: List<CredentialCardUi>,
    allCards: List<CredentialCardUi>,
    listState: LazyListState,
    pageDensity: UsageCardDensity,
    pageTag: String,
    contentPadding: PaddingValues,
    spacing: Dp,
    headerHeightPx: Int,
    collapsedPx: Float,
    pullOffsetPx: Float,
    pageAreaBounds: Rect,
    overlay: FullListDragOverlayState,
    motionEnabled: Boolean,
    autoScrollHotZonePx: Float,
    autoScrollMaxSpeedPxPerSec: Float,
    onOpenCredential: (UUID) -> Unit,
    onRefreshCredential: (UUID) -> Unit,
    onManageCredentials: () -> Unit,
    onReorderCredentials: (fromIndex: Int, toIndex: Int) -> Unit,
    cardItem: @Composable (
        CredentialCardUi,
        UsageCardDensity,
        (() -> Unit)?,
        (() -> Unit)?,
    ) -> Unit,
) {
    val dragState = remember { HomeDragState() }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val itemSpacingPx = with(androidx.compose.ui.platform.LocalDensity.current) { spacing.toPx() }
    val dragElevationPx = with(androidx.compose.ui.platform.LocalDensity.current) { 12.dp.toPx() }
    val visibleCardIds = remember(cards) { cards.map { it.credential.id.toString() } }
    val allCardIds = remember(allCards) { allCards.map { it.credential.id.toString() } }
    val cardById = remember(cards) { cards.associateBy { it.credential.id.toString() } }
    val latestVisibleCardIds by rememberUpdatedState(visibleCardIds)
    val latestAllCardIds by rememberUpdatedState(allCardIds)
    val latestCardById by rememberUpdatedState(cardById)
    val latestOnReorder by rememberUpdatedState(onReorderCredentials)
    val latestOnOpen by rememberUpdatedState(onOpenCredential)
    val latestOnRefresh by rememberUpdatedState(onRefreshCredential)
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
                overlay.originX = rect.left - pageAreaBounds.left
                overlay.originY = rect.top - pageAreaBounds.top
                overlay.fingerDeltaY = 0f
                overlay.density = pageDensity
                overlay.card = card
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
            overlay.fingerDeltaY += dy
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
            overlay.fingerDeltaY = 0f
            overlay.card = null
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
            overlay.fingerDeltaY = 0f
            overlay.card = null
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
            overlay.fingerDeltaY = 0f
            overlay.card = null
            pointerY.floatValue = 0f
            if (draggedId != null) dragState.clearSuppressedClick(draggedId)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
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
                val velocityFlow = snapshotFlow { currentAutoScrollVelocity() }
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
                    val consumed = if (dt > 0f) listState.scrollBy(velocity * dt) else 0f
                    if (consumed != 0f) {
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
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag(pageTag),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(spacing),
            // 拖拽期间暂停用户滚动，由拖拽状态循环驱动边缘自动滚动。
            userScrollEnabled = !dragState.isDragging,
        ) {
            itemsIndexed(
                items = cards,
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
                    label = "minimal-drag-shift",
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDragging) 1f else 0f)
                        .onGloballyPositioned { coordinates ->
                            boundsById[cardIdString] = unclippedBoundsInRoot(coordinates)
                        }
                        .graphicsLayer {
                            // 被拖卡由视口浮层绘制，原槽位只保留占位高度。
                            alpha = if (isDragging) 0f else 1f
                            translationY = animatedShift
                            scaleX = 1f
                            scaleY = 1f
                            shape = RectangleShape
                            shadowElevation = 0f
                        },
                ) {
                    DisposableEffect(cardIdString) {
                        onDispose { boundsById.remove(cardIdString) }
                    }
                    cardItem(
                        card,
                        pageDensity,
                        {
                            if (!dragState.consumeSuppressedClick(cardIdString)) {
                                latestOnOpen(cardId)
                            }
                        },
                        {
                            if (!dragState.consumeSuppressedClick(cardIdString)) {
                                latestOnRefresh(cardId)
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
