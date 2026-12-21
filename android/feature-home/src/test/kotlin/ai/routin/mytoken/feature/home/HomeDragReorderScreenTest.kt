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
        val node = activeCard(card.credential.id)
        node.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        node.performTouchInput {
            moveBy(Offset(0f, deltaY / 2f))
            advanceEventTime(16)
            moveBy(Offset(0f, deltaY / 2f))
        }
        composeRule.mainClock.advanceTimeBy(100)
        node.performTouchInput { up() }
        composeRule.waitForIdle()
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
    fun `compact grid does not start drag reorder`() {
        val a = sampleCard("A", ProviderId.Routin)
        val b = sampleCard("B", ProviderId.Routin)
        val reorders = mutableListOf<Pair<Int, Int>>()
        setFullListContent(
            cards = listOf(a, b),
            density = UsageCardDensity.COMPACT,
            onReorder = { from, to -> reorders += from to to },
        )

        val node = activeCard(a.credential.id)
        val bounds = node.getUnclippedBoundsInRoot()
        val delta = with(composeRule.density) { (bounds.bottom - bounds.top).toPx() }
        node.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        node.performTouchInput {
            moveBy(Offset(0f, delta / 2f))
            advanceEventTime(16)
            moveBy(Offset(0f, delta / 2f))
        }
        composeRule.mainClock.advanceTimeBy(100)
        node.performTouchInput { up() }
        composeRule.waitForIdle()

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
    fun `home screen wires long press drag haptics and pauses list scroll`() {
        val home = sourceText("HomeScreen.kt")
        val fullListBranch = home
            .substring(home.lastIndexOf("HomeScrollMode.FullList -> {"))
            .substringBefore("HomeScrollMode.FullWideGrid -> LazyVerticalStaggeredGrid")
        assertTrue("使用长按拖拽手势", fullListBranch.contains("detectDragGesturesAfterLongPress"))
        assertTrue("长按触发震动反馈", fullListBranch.contains("HapticFeedbackType.LongPress"))
        assertTrue("拖拽期间暂停列表滚动", fullListBranch.contains("userScrollEnabled = !dragState.isDragging"))
        assertTrue("其余条目让位使用动画", fullListBranch.contains("animateFloatAsState"))
        assertTrue("拖拽时卡片抬起缩放", fullListBranch.contains("scaleX = scale"))

        val wideGridBranch = home
            .substringAfter("HomeScrollMode.FullWideGrid -> LazyVerticalStaggeredGrid")
            .substringBefore("HomeScrollMode.CompactGrid ->")
        assertTrue("宽屏网格不接入拖拽", !wideGridBranch.contains("detectDragGesturesAfterLongPress"))
        val compactBranch = home
            .substringAfter("HomeScrollMode.CompactGrid -> LazyVerticalStaggeredGrid")
            .substringBefore("if (isScrolled)")
        assertTrue("简洁瀑布流不接入拖拽", !compactBranch.contains("detectDragGesturesAfterLongPress"))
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
