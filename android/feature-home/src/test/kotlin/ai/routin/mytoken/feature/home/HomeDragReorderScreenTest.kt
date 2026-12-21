package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1100dp")
class HomeDragReorderScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun activeCard(id: UUID) = composeRule
        .onAllNodesWithTag("credential_card_$id", useUnmergedTree = true)
        .filterToOne(hasAnyAncestor(hasTestTag("home_page_active")))

    private fun setFullListContent(
        cards: List<CredentialCardUi>,
        density: UsageCardDensity = UsageCardDensity.FULL,
        onReorder: (Int, Int) -> Unit = { _, _ -> },
        onOpen: (UUID) -> Unit = {},
        onRefreshAll: () -> Unit = {},
    ) {
        composeRule.setContent {
            MyTokenTheme {
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = cards,
                        groups = emptyList(),
                        credentialCount = cards.size,
                    ),
                    usageCardDensity = density,
                    onRefreshAll = onRefreshAll,
                    onRefreshCredential = {},
                    onOpenCredential = onOpen,
                    onImportFromMac = {},
                    onAddManually = {},
                    onReorderCredentials = onReorder,
                )
            }
        }
    }

    private fun slotHeightPx(card: CredentialCardUi): Float {
        val bounds = activeCard(card.credential.id).getUnclippedBoundsInRoot()
        return with(composeRule.density) {
            (bounds.bottom - bounds.top).toPx() + 12.dp.toPx()
        }
    }

    private fun longPressDrag(card: CredentialCardUi, deltaY: Float) {
        longPressDragBy(card, Offset(0f, deltaY))
    }

    private fun longPressDragBy(card: CredentialCardUi, delta: Offset) {
        val node = activeCard(card.credential.id)
        node.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        node.performTouchInput {
            moveBy(Offset(delta.x / 2f, delta.y / 2f))
            advanceEventTime(16)
            moveBy(Offset(delta.x / 2f, delta.y / 2f))
        }
        composeRule.mainClock.advanceTimeBy(100)
        node.performTouchInput { up() }
        composeRule.waitForIdle()
    }

    private fun centerDeltaPx(from: CredentialCardUi, to: CredentialCardUi): Offset {
        val fromBounds = activeCard(from.credential.id).getUnclippedBoundsInRoot()
        val toBounds = activeCard(to.credential.id).getUnclippedBoundsInRoot()
        return with(composeRule.density) {
            Offset(
                x = (toBounds.left + toBounds.right).toPx() / 2f -
                    (fromBounds.left + fromBounds.right).toPx() / 2f,
                y = (toBounds.top + toBounds.bottom).toPx() / 2f -
                    (fromBounds.top + fromBounds.bottom).toPx() / 2f,
            )
        }
    }

    @Test
    fun `long press drag down reorders card in full list`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val c = sampleCard("C", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        var opened: UUID? = null
        setFullListContent(
            cards = listOf(a, b, c),
            onReorder = { from, to -> reorders += from to to },
            onOpen = { opened = it },
        )

        longPressDrag(a, slotHeightPx(a))

        assertEquals(listOf(0 to 1), reorders)
        assertNull(opened)
    }

    @Test
    fun `long press drag up reorders last card toward top`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val c = sampleCard("C", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        setFullListContent(
            cards = listOf(a, b, c),
            onReorder = { from, to -> reorders += from to to },
        )

        longPressDrag(c, -slotHeightPx(c))

        assertEquals(listOf(2 to 1), reorders)
    }

    @Test
    fun `short click still opens credential detail`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        var opened: UUID? = null
        setFullListContent(
            cards = listOf(a, b),
            onReorder = { from, to -> reorders += from to to },
            onOpen = { opened = it },
        )

        activeCard(a.credential.id).performClick()
        composeRule.waitForIdle()

        assertEquals(a.credential.id, opened)
        assertTrue(reorders.isEmpty())
    }

    @Test
    fun `long press release without moving neither reorders nor opens detail`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        var opened: UUID? = null
        setFullListContent(
            cards = listOf(a, b),
            onReorder = { from, to -> reorders += from to to },
            onOpen = { opened = it },
        )

        val node = activeCard(a.credential.id)
        node.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        node.performTouchInput { up() }
        composeRule.waitForIdle()

        assertTrue(reorders.isEmpty())
        assertNull(opened)

        // 后续正常点击仍能进入详情（点击抑制不会残留）。
        activeCard(b.credential.id).performClick()
        composeRule.waitForIdle()
        assertEquals(b.credential.id, opened)
    }

    @Test
    fun `long press drag across columns reorders card in compact grid`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val c = sampleCard("C", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        var opened: UUID? = null
        setFullListContent(
            cards = listOf(a, b, c),
            density = UsageCardDensity.COMPACT,
            onReorder = { from, to -> reorders += from to to },
            onOpen = { opened = it },
        )

        longPressDragBy(a, centerDeltaPx(a, b))

        assertEquals(listOf(0 to 1), reorders)
        assertNull(opened)
    }

    @Test
    fun `long press drag onto second row reorders card in compact grid`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val c = sampleCard("C", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        setFullListContent(
            cards = listOf(a, b, c),
            density = UsageCardDensity.COMPACT,
            onReorder = { from, to -> reorders += from to to },
        )

        longPressDragBy(a, centerDeltaPx(a, c))

        assertEquals(listOf(0 to 2), reorders)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h1100dp")
    fun `long press drag across columns reorders card in full wide grid`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val c = sampleCard("C", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        var opened: UUID? = null
        setFullListContent(
            cards = listOf(a, b, c),
            density = UsageCardDensity.FULL,
            onReorder = { from, to -> reorders += from to to },
            onOpen = { opened = it },
        )

        longPressDragBy(a, centerDeltaPx(a, b))

        assertEquals(listOf(0 to 1), reorders)
        assertNull(opened)
    }

    @Test
    fun `compact grid long press release without moving neither reorders nor opens detail`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        var opened: UUID? = null
        setFullListContent(
            cards = listOf(a, b),
            density = UsageCardDensity.COMPACT,
            onReorder = { from, to -> reorders += from to to },
            onOpen = { opened = it },
        )

        val node = activeCard(a.credential.id)
        node.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        node.performTouchInput { up() }
        composeRule.waitForIdle()

        assertTrue(reorders.isEmpty())
        assertNull(opened)

        // 后续正常点击仍能进入详情（点击抑制不会残留）。
        activeCard(b.credential.id).performClick()
        composeRule.waitForIdle()
        assertEquals(b.credential.id, opened)
    }

    @Test
    fun `compact grid skeleton card does not start drag reorder`() {
        val skeleton = sampleCard("Loading", ProviderId.Routin).copy(
            status = ai.routin.mytoken.domain.usage.RefreshStatus.Loading,
            snapshot = null,
        )
        val b = sampleCard("B", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        setFullListContent(
            cards = listOf(skeleton, b),
            density = UsageCardDensity.COMPACT,
            onReorder = { from, to -> reorders += from to to },
        )

        longPressDragBy(skeleton, Offset(0f, 200f))

        assertTrue(reorders.isEmpty())
    }

    @Test
    fun `single card list does not start drag reorder`() {
        val only = sampleCard("Only", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        setFullListContent(
            cards = listOf(only),
            onReorder = { from, to -> reorders += from to to },
        )

        longPressDrag(only, 200f)

        assertTrue(reorders.isEmpty())
    }

    @Test
    fun `dragging a card down at the list top does not trigger pull to refresh`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        var refreshCalls = 0
        setFullListContent(
            cards = listOf(a, b),
            onReorder = { from, to -> reorders += from to to },
            onRefreshAll = { refreshCalls += 1 },
        )

        longPressDrag(a, slotHeightPx(a))

        assertEquals(listOf(0 to 1), reorders)
        assertEquals(0, refreshCalls)
    }

    @Test
    fun `skeleton card does not start drag reorder`() {
        val skeleton = sampleCard("Loading", ProviderId.Routin).copy(
            status = ai.routin.mytoken.domain.usage.RefreshStatus.Loading,
            snapshot = null,
        )
        val b = sampleCard("B", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        setFullListContent(
            cards = listOf(skeleton, b),
            onReorder = { from, to -> reorders += from to to },
        )

        longPressDrag(skeleton, 200f)

        assertTrue(reorders.isEmpty())
    }

    @Test
    fun `drop commits order that host applies immediately`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val c = sampleCard("C", ProviderId.Routin)
        val cards = androidx.compose.runtime.mutableStateOf(listOf(a, b, c))
        composeRule.setContent {
            MyTokenTheme {
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = cards.value,
                        groups = emptyList(),
                        credentialCount = cards.value.size,
                    ),
                    usageCardDensity = UsageCardDensity.FULL,
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                    onReorderCredentials = { from, to ->
                        val updated = cards.value.toMutableList().apply { add(to, removeAt(from)) }
                        cards.value = updated
                    },
                )
            }
        }

        longPressDrag(a, slotHeightPx(a))

        assertEquals(
            listOf("B", "A", "C"),
            cards.value.map { it.credential.name },
        )
        val topA = activeCard(a.credential.id).getUnclippedBoundsInRoot().top
        val topB = activeCard(b.credential.id).getUnclippedBoundsInRoot().top
        assertTrue("松手后 A 应排到 B 下方，实际 A=$topA B=$topB", topA > topB)
    }

    @Test
    fun `dragging a compact grid card to the bottom hot zone auto scrolls and reorders live`() {
        val cards = (0 until 12).map { sampleCard("Card$it", ProviderId.Routin) }
        val reorders = mutableListOf<Pair<Int, Int>>()
        var states: HomeScrollStates? = null
        composeRule.setContent {
            MyTokenTheme {
                val remembered = rememberHomeScrollStates()
                states = remembered
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = cards,
                        groups = emptyList(),
                        credentialCount = cards.size,
                    ),
                    usageCardDensity = UsageCardDensity.COMPACT,
                    homeScrollStates = remembered,
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                    onReorderCredentials = { from, to -> reorders += from to to },
                )
            }
        }
        composeRule.waitForIdle()

        val first = activeCard(cards.first().credential.id)
        val firstBounds = first.getUnclippedBoundsInRoot()
        val pagerBottom = composeRule
            .onNodeWithTag("home_pager")
            .getUnclippedBoundsInRoot()
            .bottom
        val deltaY = with(composeRule.density) {
            (pagerBottom.toPx() - 12f) -
                ((firstBounds.top + firstBounds.bottom).toPx() / 2f)
        }
        composeRule.mainClock.autoAdvance = false
        first.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        first.performTouchInput {
            moveBy(Offset(0f, deltaY / 2f))
            advanceEventTime(16)
            moveBy(Offset(0f, deltaY / 2f))
        }
        composeRule.mainClock.advanceTimeBy(160)

        val scrolled = states!!.compact.firstVisibleItemIndex > 0 ||
            states!!.compact.firstVisibleItemScrollOffset > 0
        assertTrue("网格底部热区应触发自动滚动", scrolled)

        first.performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertTrue("松手应落位到更靠后的卡片: $reorders", reorders.isNotEmpty())
        assertTrue("落位目标应晚于起始索引: $reorders", reorders.first().second > 0)
    }

    @Test
    fun `dragging a full list card to the bottom hot zone auto scrolls and lands later`() {
        val cards = (0 until 7).map { sampleCard("Card$it", ProviderId.Routin) }
        val reorders = mutableListOf<Pair<Int, Int>>()
        var states: HomeScrollStates? = null
        composeRule.setContent {
            MyTokenTheme {
                val remembered = rememberHomeScrollStates()
                states = remembered
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = cards,
                        groups = emptyList(),
                        credentialCount = cards.size,
                    ),
                    usageCardDensity = UsageCardDensity.FULL,
                    homeScrollStates = remembered,
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                    onReorderCredentials = { from, to -> reorders += from to to },
                )
            }
        }
        composeRule.waitForIdle()

        val first = activeCard(cards.first().credential.id)
        val firstBounds = first.getUnclippedBoundsInRoot()
        val pagerBottom = composeRule
            .onNodeWithTag("home_pager")
            .getUnclippedBoundsInRoot()
            .bottom
        val deltaY = with(composeRule.density) {
            (pagerBottom.toPx() - 12f) -
                ((firstBounds.top + firstBounds.bottom).toPx() / 2f)
        }
        composeRule.mainClock.autoAdvance = false
        first.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        first.performTouchInput {
            moveBy(Offset(0f, deltaY / 2f))
            advanceEventTime(16)
            moveBy(Offset(0f, deltaY / 2f))
        }
        composeRule.mainClock.advanceTimeBy(160)

        val scrolled = states!!.full.firstVisibleItemIndex > 0 ||
            states!!.full.firstVisibleItemScrollOffset > 0
        assertTrue("底部热区应触发列表自动滚动", scrolled)

        first.performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertTrue("松手应落位到更靠后的卡片: $reorders", reorders.isNotEmpty())
        assertTrue("落位目标应晚于起始索引: $reorders", reorders.first().second > 0)
    }

    @Test
    fun `compact grid reorders live during drag and commits the same move`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val c = sampleCard("C", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        var opened: UUID? = null
        setFullListContent(
            cards = listOf(a, b, c),
            density = UsageCardDensity.COMPACT,
            onReorder = { from, to -> reorders += from to to },
            onOpen = { opened = it },
        )

        val aStart = activeCard(a.credential.id).getUnclippedBoundsInRoot()
        val bStart = activeCard(b.credential.id).getUnclippedBoundsInRoot()
        val delta = centerDeltaPx(a, b)
        val node = activeCard(a.credential.id)
        node.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        node.performTouchInput {
            moveBy(Offset(delta.x / 2f, delta.y / 2f))
            advanceEventTime(16)
            moveBy(Offset(delta.x / 2f, delta.y / 2f))
        }
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.waitForIdle()

        // 松手前其他卡片已实时让位：B 进入 A 原来的槽位，A 移到 B 原来的槽位。
        val bMid = activeCard(b.credential.id).getUnclippedBoundsInRoot()
        val aMid = activeCard(a.credential.id).getUnclippedBoundsInRoot()
        with(composeRule.density) {
            assertTrue(
                "B 应实时让位到左侧旧 A 槽位，实际 ${bMid.left} vs ${aStart.left}",
                kotlin.math.abs(bMid.left.toPx() - aStart.left.toPx()) < 8f,
            )
            assertTrue(
                "A 应移到旧 B 槽位，实际 ${aMid.left} vs ${bStart.left}",
                kotlin.math.abs(aMid.left.toPx() - bStart.left.toPx()) < 24f,
            )
        }

        node.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(listOf(0 to 1), reorders)
        assertNull(opened)
    }

    @Test
    fun `compact grid collection change cancels live drag without committing`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val c = sampleCard("C", ProviderId.Routin)
        val cards = androidx.compose.runtime.mutableStateOf(listOf(a, b, c))
        val reorders = mutableListOf<Pair<Int, Int>>()
        composeRule.setContent {
            MyTokenTheme {
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = cards.value,
                        groups = emptyList(),
                        credentialCount = cards.value.size,
                    ),
                    usageCardDensity = UsageCardDensity.COMPACT,
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                    onReorderCredentials = { from, to -> reorders += from to to },
                )
            }
        }

        val bStart = activeCard(b.credential.id).getUnclippedBoundsInRoot()
        val delta = centerDeltaPx(a, b)
        val node = activeCard(a.credential.id)
        node.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        node.performTouchInput {
            moveBy(Offset(delta.x / 2f, delta.y / 2f))
            advanceEventTime(16)
            moveBy(Offset(delta.x / 2f, delta.y / 2f))
        }
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.waitForIdle()

        // 拖拽中卡片集合变化（删除 C）取消本次拖拽并恢复原显示顺序。
        cards.value = listOf(a, b)
        composeRule.waitForIdle()
        val bAfter = activeCard(b.credential.id).getUnclippedBoundsInRoot()
        with(composeRule.density) {
            assertTrue(
                "取消后 B 应回到原右侧槽位，实际 ${bAfter.left} vs ${bStart.left}",
                kotlin.math.abs(bAfter.left.toPx() - bStart.left.toPx()) < 8f,
            )
        }

        node.performTouchInput { up() }
        composeRule.waitForIdle()

        assertTrue(reorders.isEmpty())
    }

    @Test
    fun `home screen wires long press drag haptics and pauses list scroll`() {
        val home = sourceText("HomeScreen.kt")
        val wideGridStart = home.lastIndexOf("HomeScrollMode.FullWideGrid -> {")
        val compactGridStart = home.lastIndexOf("HomeScrollMode.CompactGrid -> {")
        val fullListBranch = home
            .substring(home.lastIndexOf("HomeScrollMode.FullList -> {"))
            .substringBefore("HomeScrollMode.FullWideGrid -> {")
        assertTrue("使用长按拖拽手势", fullListBranch.contains("detectHomeDragAfterLongPress"))
        assertTrue("长按触发震动反馈", fullListBranch.contains("HapticFeedbackType.LongPress"))
        assertTrue("拖拽期间暂停列表滚动", fullListBranch.contains("userScrollEnabled = !dragState.isDragging"))
        assertTrue("其余条目让位使用动画", fullListBranch.contains("animateFloatAsState"))
        assertTrue("完整列表接入边缘自动滚动速度", fullListBranch.contains("dragAutoScrollVelocity"))
        assertTrue("完整列表自动滚动调用 scrollBy", fullListBranch.contains("scrollBy"))
        assertTrue(
            "完整列表滚动后校正拖拽偏移",
            fullListBranch.contains("dragState.applyAutoScroll(consumed)"),
        )
        assertTrue("完整列表经 mapDragMoveToFullOrder 落位", fullListBranch.contains("mapDragMoveToFullOrder"))
        assertTrue("完整列表落位回调", fullListBranch.contains("latestOnReorder("))
        assertTrue(
            "拖拽中卡片集合变化取消本次拖拽",
            fullListBranch.contains("LaunchedEffect(visibleCardIds)") &&
                fullListBranch.contains("dragState.cancel()"),
        )
        assertTrue(
            "长按松手抑制误触点击",
            fullListBranch.contains("suppressClick") &&
                fullListBranch.contains("consumeSuppressedClick"),
        )
        assertTrue(
            "完整列表拖拽卡由浮层渲染并跟随手指",
            home.contains("fullListOverlay.originY") &&
                home.contains("fullListOverlay.fingerDeltaY"),
        )
        assertTrue(
            "被拖卡抬起缩放与阴影",
            home.contains("scaleX = 1.02f") && home.contains("shadowElevation = overlayShadowPx"),
        )

        // 两个瀑布流分支各自持有实时重排状态并接入落位回调，共用 gridPage 的拖拽实现。
        assertTrue("宽屏网格分支在简洁网格分支之前", wideGridStart in 0 until compactGridStart)
        val wideGridBranch = home.substring(wideGridStart, compactGridStart)
        assertTrue("宽屏完整模式接入网格实时重排状态", wideGridBranch.contains("GridLiveReorderState()"))
        assertTrue("宽屏完整模式复用拖拽网格", wideGridBranch.contains("gridPage("))
        assertTrue("宽屏完整模式使用双列瀑布流状态", wideGridBranch.contains("homeScrollStates.fullWide"))
        assertTrue(
            "宽屏完整模式接入落位回调",
            wideGridBranch.contains("onReorderCredentials = onReorderCredentials"),
        )
        val compactBranch = home
            .substring(compactGridStart)
            .substringBefore("if (isScrolled)")
        assertTrue("简洁瀑布流接入网格实时重排状态", compactBranch.contains("GridLiveReorderState()"))
        assertTrue("简洁瀑布流复用拖拽网格", compactBranch.contains("gridPage("))
        assertTrue("简洁瀑布流使用简洁瀑布流状态", compactBranch.contains("homeScrollStates.compact"))
        assertTrue(
            "简洁瀑布流接入落位回调",
            compactBranch.contains("onReorderCredentials = onReorderCredentials"),
        )

        val gridPage = home
            .substringAfter("fun gridPage(")
            .substringBefore("Box(modifier = Modifier.fillMaxSize())")
        assertTrue("网格使用长按拖拽手势", gridPage.contains("detectHomeDragAfterLongPress"))
        assertTrue("网格长按触发震动反馈", gridPage.contains("HapticFeedbackType.LongPress"))
        assertTrue("网格换位触发轻震动", gridPage.contains("HapticFeedbackType.TextHandleMove"))
        assertTrue("网格拖拽期间暂停滚动", gridPage.contains("userScrollEnabled = !dragState.isDragging"))
        assertTrue(
            "网格记录卡片槽位边界",
            gridPage.contains("onGloballyPositioned") &&
                gridPage.contains("unclippedBoundsInRoot(coordinates)"),
        )
        assertTrue("网格接入边缘自动滚动速度", gridPage.contains("dragAutoScrollVelocity"))
        assertTrue("网格自动滚动调用 scrollBy", gridPage.contains("gridState.scrollBy"))
        assertTrue(
            "网格按本地 dragOrder 渲染",
            gridPage.contains("dragState.order") && gridPage.contains("renderCards"),
        )
        assertTrue(
            "网格其他卡片用 staggered 位移动画让位",
            gridPage.contains("animateItemPlacement") && gridPage.contains("motionEnabled"),
        )
        assertTrue(
            "网格被拖卡用 translation 补偿槽位变化跟随手指",
            gridPage.contains("translationX = dragState.fingerCenterX - slot.center.x") &&
                gridPage.contains("translationY = dragState.fingerCenterY - slot.center.y"),
        )
        assertTrue("拖拽时卡片抬起缩放", gridPage.contains("scaleX = scale"))
        assertTrue(
            "拖拽时卡片抬起阴影",
            gridPage.contains("shadowElevation = dragElevationPx"),
        )
        assertTrue(
            "实时让位后不再使用目标描边高亮",
            !gridPage.contains("Modifier.border(2.dp, colors.actionFill, cardShape)"),
        )
        assertTrue(
            "网格拖拽经 mapDragMoveToFullOrder 落位",
            gridPage.contains("mapDragMoveToFullOrder") &&
                gridPage.contains("latestOnReorder(fromGlobal, toGlobal)"),
        )
        assertTrue("网格拖拽不重排布局", !gridPage.contains("dragShiftSlot"))
        assertTrue(
            "拖拽中卡片集合变化取消本次拖拽",
            gridPage.contains("LaunchedEffect(visibleCardIds)") &&
                gridPage.contains("dragState.cancel()"),
        )
        assertTrue(
            "长按松手抑制误触点击",
            gridPage.contains("suppressClick") && gridPage.contains("consumeSuppressedClick"),
        )
    }

    @Test
    fun `home drag does not add a third party drag library`() {
        val build = sourceFile(
            "build.gradle.kts",
            "android/feature-home/build.gradle.kts",
        )
        assertTrue("不引入第三方拖拽库", !build.contains("reorderable"))
        val home = sourceText("HomeScreen.kt")
        assertTrue("首页不依赖 reorderable 库", !home.contains("sh.calvin.reorderable"))
    }

    @Test
    fun `app wires home reorder to credential order store`() {
        val app = sourceFile(
            "../app/src/main/kotlin/ai/routin/mytoken/MyTokenApp.kt",
            "app/src/main/kotlin/ai/routin/mytoken/MyTokenApp.kt",
            "android/app/src/main/kotlin/ai/routin/mytoken/MyTokenApp.kt",
        )
        assertTrue(
            "首页排序写入 CredentialOrderStore.saveOrder",
            app.contains("onCredentialOrderChange = graph.credentialOrderStore::saveOrder"),
        )
        assertTrue(
            "首页卡片拖拽提交到 HomeViewModel.reorderCredentials",
            app.contains("onReorderCredentials = homeViewModel::reorderCredentials"),
        )
    }

    private fun sourceText(name: String): String = sourceFile(
        "src/main/kotlin/ai/routin/mytoken/feature/home/$name",
        "android/feature-home/src/main/kotlin/ai/routin/mytoken/feature/home/$name",
    )

    private fun sourceFile(vararg relativePaths: String): String {
        val workingDir = File(System.getProperty("user.dir") ?: error("缺少 user.dir"))
        val candidates = relativePaths.map(workingDir::resolve)
        val file = candidates.firstOrNull(File::isFile) ?: error("找不到源文件：${relativePaths.toList()}")
        return file.readText()
    }
}
