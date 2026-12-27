package ai.routin.mytoken.feature.home

import android.animation.ValueAnimator
import ai.routin.mytoken.core.ui.MyTokenLayoutMode
import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.RefreshStatus
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1100dp")
class MinimalHomeScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun activeNode(tag: String) = composeRule
        .onAllNodesWithTag(tag, useUnmergedTree = true)
        .filterToOne(hasAnyAncestor(hasTestTag("home_page_active")))

    private fun activeExists(tag: String): Boolean = runCatching {
        activeNode(tag).fetchSemanticsNode()
    }.isSuccess

    private fun card(name: String, provider: ProviderId = ProviderId.Glm): CredentialCardUi {
        val credential = Credential(
            id = UUID.randomUUID(),
            providerId = provider,
            credentialKind = CredentialKind.ApiKey,
            name = name,
        )
        val now = Instant.now()
        val metrics = when (provider) {
            ProviderId.DeepSeek -> listOf(
                UsageMetric(
                    id = "balance",
                    label = "可用余额",
                    value = BigDecimal("12.40"),
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Balance,
                    semantic = UsageMetricSemantic.Balance,
                    currencyCode = "CNY",
                    healthState = UsageMetricHealthState.Normal,
                ),
            )
            else -> listOf(
                windowMetric("five-hour", "5 小时用量", 68.0, now.plusSeconds(2 * 3600)),
                windowMetric("weekly", "每周用量", 12.0, now.plusSeconds(4 * 86400)),
            )
        }
        return CredentialCardUi(
            credential = credential,
            status = RefreshStatus.Ready,
            snapshot = UsageSnapshot(
                credentialId = credential.id,
                fetchedAt = now,
                metrics = metrics,
                planName = "测试套餐",
            ),
            isStale = false,
            error = null,
            freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
        )
    }

    private fun windowMetric(id: String, label: String, percent: Double, end: Instant) = UsageMetric(
        id = id,
        label = label,
        used = BigDecimal.valueOf(percent),
        limit = BigDecimal.valueOf(100),
        remaining = BigDecimal.valueOf(100 - percent),
        unit = UsageMetricUnit.Token,
        windowEnd = end,
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun setHome(
        cards: List<CredentialCardUi>,
        density: UsageCardDensity,
        onSelectDensity: (UsageCardDensity) -> Unit = {},
        onOpenCredential: (UUID) -> Unit = {},
        onRefreshCredential: (UUID) -> Unit = {},
        onReorder: (Int, Int) -> Unit = { _, _ -> },
        layoutMode: MyTokenLayoutMode = MyTokenLayoutMode.Compact,
        scrollStates: HomeScrollStates? = null,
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
                    layoutMode = layoutMode,
                    usageCardDensity = density,
                    onSelectUsageCardDensity = onSelectDensity,
                    homeScrollStates = scrollStates ?: rememberHomeScrollStates(),
                    onRefreshAll = {},
                    onRefreshCredential = onRefreshCredential,
                    onOpenCredential = onOpenCredential,
                    onImportFromMac = {},
                    onAddManually = {},
                    onReorderCredentials = onReorder,
                )
            }
        }
    }

    @Test
    fun `three segment toggle orders minimal compact full and switches pages with persistence callback`() {
        val cards = listOf(card("GLM 主账号"), card("GLM 二号"))
        var density by mutableStateOf(UsageCardDensity.COMPACT)
        val selected = mutableListOf<UsageCardDensity>()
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
                    onSelectUsageCardDensity = {
                        selected += it
                        density = it
                    },
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                )
            }
        }

        val toggle = composeRule.onNodeWithTag("usage_density_toggle", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals(110f, toggle.right.value - toggle.left.value, 1f)
        assertEquals(32f, toggle.bottom.value - toggle.top.value, 1f)
        val optionTags = listOf(
            "usage_density_option_minimal" to "极简模式",
            "usage_density_option_compact" to "简洁模式",
            "usage_density_option_full" to "完整模式",
        )
        val optionBounds = optionTags.map { (tag, label) ->
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            node.assertContentDescriptionContains(label)
            val b = node.getUnclippedBoundsInRoot()
            assertEquals("$tag 宽 34dp", 34f, b.right.value - b.left.value, 1f)
            assertEquals("$tag 高 28dp", 28f, b.bottom.value - b.top.value, 1f)
            tag to b
        }
        optionBounds.zipWithNext().forEach { (a, b) ->
            assertTrue("${a.first} 应在 ${b.first} 左侧", a.second.right.value <= b.second.left.value + 0.5f)
        }

        // 初始仍为简洁，默认顺序未被改变。
        composeRule.onNodeWithTag("usage_density_option_compact").assertIsSelected()
        composeRule.waitUntil(5_000) { activeExists("home_grid_2_columns") }

        composeRule.onNodeWithTag("usage_density_option_minimal").performClick()
        composeRule.waitUntil(5_000) { density == UsageCardDensity.MINIMAL }
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        composeRule.onNodeWithTag("usage_density_option_minimal").assertIsSelected()
        activeNode("credential_card_${cards[0].credential.id}").assertIsDisplayed()

        composeRule.onNodeWithTag("usage_density_option_full").performClick()
        composeRule.waitUntil(5_000) { density == UsageCardDensity.FULL }
        composeRule.waitUntil(5_000) { activeExists("home_list_full") }
        composeRule.onNodeWithTag("usage_density_option_full").assertIsSelected()

        composeRule.onNodeWithTag("usage_density_option_compact").performClick()
        composeRule.waitUntil(5_000) { density == UsageCardDensity.COMPACT }
        composeRule.waitUntil(5_000) { activeExists("home_grid_2_columns") }
        composeRule.onNodeWithTag("usage_density_option_compact").assertIsSelected()

        assertEquals(
            listOf(
                UsageCardDensity.MINIMAL,
                UsageCardDensity.FULL,
                UsageCardDensity.COMPACT,
            ),
            selected,
        )
    }

    @Test
    fun `minimal mode is a single column list on phone`() {
        val cards = (1..3).map { card("GLM $it") }
        setHome(cards, UsageCardDensity.MINIMAL)
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        val first = activeNode("credential_card_${cards[0].credential.id}")
            .getUnclippedBoundsInRoot()
        val second = activeNode("credential_card_${cards[1].credential.id}")
            .getUnclippedBoundsInRoot()
        val third = activeNode("credential_card_${cards[2].credential.id}")
            .getUnclippedBoundsInRoot()
        assertEquals("极简单列全宽", first.left.value, second.left.value, 1f)
        assertEquals("极简单列全宽", second.left.value, third.left.value, 1f)
        assertTrue("第二张应在第一张下方", second.top.value >= first.bottom.value)
        assertTrue("第三张应在第二张下方", third.top.value >= second.bottom.value)
    }

    @Test
    @Config(qualifiers = "w900dp-h1100dp")
    fun `wide screen minimal mode keeps single column with max width`() {
        val cards = (1..3).map { card("宽屏 GLM $it") }
        setHome(cards, UsageCardDensity.MINIMAL, layoutMode = MyTokenLayoutMode.Expanded)
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        val pager = composeRule.onNodeWithTag("home_pager").getUnclippedBoundsInRoot()
        val list = activeNode("home_list_minimal").getUnclippedBoundsInRoot()
        val first = activeNode("credential_card_${cards[0].credential.id}")
            .getUnclippedBoundsInRoot()
        val second = activeNode("credential_card_${cards[1].credential.id}")
            .getUnclippedBoundsInRoot()
        val width = first.right.value - first.left.value
        assertTrue("宽屏极简卡应限宽 ≤720dp，实际 $width", width <= 720f + 1f)
        assertTrue("宽屏极简单列应窄于内容区", list.right.value - list.left.value <= 720f + 1f)
        assertTrue("宽屏仍保持单列，不铺多列", second.top.value >= first.bottom.value)
        assertEquals(
            "宽屏极简单列限宽后在分页区内居中",
            (pager.left.value + pager.right.value) / 2f,
            (list.left.value + list.right.value) / 2f,
            2f,
        )
    }

    @Test
    fun `long press drag on minimal list commits reorder and suppresses click`() {
        val a = card("A")
        val b = card("B")
        val c = card("C")
        var cards by mutableStateOf(listOf(a, b, c))
        val reorders = mutableListOf<Pair<Int, Int>>()
        var opened: UUID? = null
        composeRule.setContent {
            MyTokenTheme {
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = cards,
                        groups = emptyList(),
                        credentialCount = cards.size,
                    ),
                    usageCardDensity = UsageCardDensity.MINIMAL,
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = { opened = it },
                    onImportFromMac = {},
                    onAddManually = {},
                    onReorderCredentials = { from, to ->
                        reorders += from to to
                        cards = cards.toMutableList().apply { add(to, removeAt(from)) }
                    },
                )
            }
        }
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }

        val aNode = activeNode("credential_card_${a.credential.id}")
        val aBounds = aNode.getUnclippedBoundsInRoot()
        val bBounds = activeNode("credential_card_${b.credential.id}")
            .getUnclippedBoundsInRoot()
        val deltaY = ((bBounds.top.value + bBounds.bottom.value) / 2f) -
            ((aBounds.top.value + aBounds.bottom.value) / 2f)
        aNode.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        aNode.performTouchInput {
            moveBy(Offset(0f, deltaY / 2f))
            advanceEventTime(16)
            moveBy(Offset(0f, deltaY / 2f))
        }
        composeRule.mainClock.advanceTimeBy(100)
        aNode.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(listOf(0 to 1), reorders)
        assertEquals(listOf("B", "A", "C"), cards.map { it.credential.name })
        assertNull("长按拖拽后松手不应误触进入详情", opened)
    }

    @Test
    fun `long press drag then in place release over logo suppresses refresh`() {
        val a = card("A")
        val b = card("B")
        var cards by mutableStateOf(listOf(a, b))
        val refreshes = mutableListOf<UUID>()
        var opened: UUID? = null
        composeRule.setContent {
            MyTokenTheme {
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = cards,
                        groups = emptyList(),
                        credentialCount = cards.size,
                    ),
                    usageCardDensity = UsageCardDensity.MINIMAL,
                    onRefreshAll = {},
                    onRefreshCredential = { refreshes += it },
                    onOpenCredential = { opened = it },
                    onImportFromMac = {},
                    onAddManually = {},
                    onReorderCredentials = { from, to ->
                        cards = cards.toMutableList().apply { add(to, removeAt(from)) }
                    },
                )
            }
        }
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }

        val logoNode = activeNode("minimal_logo_${a.credential.id}")
        // 长按起拖后不移动，原地松手仍落在 logo 触控区。
        logoNode.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        logoNode.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals("拖拽起手后原地松手不得误触 logo 刷新", 0, refreshes.size)
        assertNull("拖拽起手后原地松手不得误进详情", opened)
        // 抑制只消费一次：之后正常点 logo 仍可刷新。
        logoNode.performClick()
        assertEquals(listOf(a.credential.id), refreshes)
    }

    @Test
    fun `minimal scroll position and order survive switching modes`() {
        val initial = (1..20).map { card("滚动 $it") }
        var cards by mutableStateOf(initial)
        var density by mutableStateOf(UsageCardDensity.MINIMAL)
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
                    usageCardDensity = density,
                    onSelectUsageCardDensity = { density = it },
                    homeScrollStates = remembered,
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                    onReorderCredentials = { from, to ->
                        cards = cards.toMutableList().apply { add(to, removeAt(from)) }
                    },
                )
            }
        }
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }

        // 拖拽调整顺序（A → B 下方），验证切档后顺序保留。
        val aNode = activeNode("credential_card_${cards[0].credential.id}")
        val aBounds = aNode.getUnclippedBoundsInRoot()
        val bBounds = activeNode("credential_card_${cards[1].credential.id}")
            .getUnclippedBoundsInRoot()
        val deltaY = ((bBounds.top.value + bBounds.bottom.value) / 2f) -
            ((aBounds.top.value + aBounds.bottom.value) / 2f)
        aNode.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(600)
        aNode.performTouchInput {
            moveBy(Offset(0f, deltaY / 2f))
            advanceEventTime(16)
            moveBy(Offset(0f, deltaY / 2f))
        }
        composeRule.mainClock.advanceTimeBy(100)
        aNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(listOf("滚动 2", "滚动 1"), cards.take(2).map { it.credential.name })

        // 滚动极简列表后切到简洁再切回极简：滚动位置与顺序都应保留。
        activeNode("home_list_minimal").performScrollToIndex(15)
        composeRule.waitForIdle()
        val target = states!!
        val before = target.minimal.firstVisibleItemIndex
        assertTrue("极简列表应已向下滚动，实际 $before", before > 0 || target.minimal.firstVisibleItemScrollOffset > 0)

        composeRule.onNodeWithTag("usage_density_option_compact").performClick()
        composeRule.waitUntil(5_000) { density == UsageCardDensity.COMPACT }
        composeRule.waitUntil(5_000) { activeExists("home_grid_2_columns") }
        composeRule.onNodeWithTag("usage_density_option_minimal").performClick()
        composeRule.waitUntil(5_000) { density == UsageCardDensity.MINIMAL }
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        composeRule.waitForIdle()

        assertEquals("切档后极简滚动索引应保留", before, target.minimal.firstVisibleItemIndex)
        assertEquals(listOf("滚动 2", "滚动 1"), cards.take(2).map { it.credential.name })
        // 回到顶部确认排序已反映在极简列表渲染中。
        activeNode("home_list_minimal").performScrollToIndex(0)
        composeRule.waitForIdle()
        val firstBounds = activeNode("credential_card_${cards[0].credential.id}")
            .getUnclippedBoundsInRoot()
        val secondBounds = activeNode("credential_card_${cards[1].credential.id}")
            .getUnclippedBoundsInRoot()
        assertTrue("排序保留：滚动 2 应在滚动 1 上方", firstBounds.top.value < secondBounds.top.value)
    }

    @Test
    fun `minimal card refresh and open detail callbacks are wired`() {
        val item = card("回调账号")
        val refreshed = mutableListOf<UUID>()
        val opened = mutableListOf<UUID>()
        setHome(
            listOf(item),
            UsageCardDensity.MINIMAL,
            onOpenCredential = { opened += it },
            onRefreshCredential = { refreshed += it },
        )
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        activeNode("minimal_logo_${item.credential.id}").performClick()
        assertEquals(listOf(item.credential.id), refreshed)
        activeNode("credential_card_${item.credential.id}").performClick()
        assertEquals(listOf(item.credential.id), opened)
    }

    @Test
    fun `minimal card shows balance row inside home list`() {
        val item = card("DeepSeek 主账号", ProviderId.DeepSeek)
        setHome(listOf(item), UsageCardDensity.MINIMAL)
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        activeNode("minimal_balance_amount").assertExists().assertTextEquals("¥12.40")
    }

    @Test
    fun `quick reverse swipe between compact and full still settles back`() {
        // 三页布局下，简洁（1）↔ 完整（2）既有手势行为不变；生产路径走 onSelect。
        var density by mutableStateOf(UsageCardDensity.COMPACT)
        composeRule.setContent {
            MyTokenTheme {
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = (1..6).map { card("手势 $it") },
                        groups = emptyList(),
                        credentialCount = 6,
                    ),
                    usageCardDensity = density,
                    onSelectUsageCardDensity = { density = it },
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                )
            }
        }
        composeRule.waitUntil(5_000) { activeExists("home_grid_2_columns") }
        composeRule.onNodeWithTag("home_pager").performTouchInput {
            swipeLeft(startX = width * 0.9f, endX = width * 0.1f, durationMillis = 180)
        }
        composeRule.waitUntil(5_000) { activeExists("home_list_full") }
        assertEquals(UsageCardDensity.FULL, density)
        composeRule.onNodeWithTag("home_pager").performTouchInput {
            swipeRight(startX = width * 0.1f, endX = width * 0.9f, durationMillis = 180)
        }
        composeRule.waitUntil(5_000) { activeExists("home_grid_2_columns") }
        assertEquals(UsageCardDensity.COMPACT, density)
    }

    @Test
    fun `legacy toggle only callback is not invoked when settling on minimal`() {
        var density by mutableStateOf(UsageCardDensity.COMPACT)
        var toggles = 0
        composeRule.setContent {
            MyTokenTheme {
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = (1..4).map { card("旧回调 $it") },
                        groups = emptyList(),
                        credentialCount = 4,
                    ),
                    usageCardDensity = density,
                    onToggleUsageCardDensity = {
                        toggles += 1
                        density = if (density == UsageCardDensity.COMPACT) {
                            UsageCardDensity.FULL
                        } else {
                            UsageCardDensity.COMPACT
                        }
                    },
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                )
            }
        }
        composeRule.waitUntil(5_000) { activeExists("home_grid_2_columns") }
        // 旧 toggle 回调无法表达极简，切到极简时不得误调用 toggle 把状态带回完整。
        composeRule.onNodeWithTag("usage_density_option_minimal").performClick()
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        composeRule.waitForIdle()
        assertEquals("极简落页不应调用旧 toggle", 0, toggles)
        assertEquals(UsageCardDensity.COMPACT, density)
    }

    @Test
    fun `motion off minimal to full switch keeps phone header expanded`() {
        setAnimatorsEnabled(false)
        val cards = (1..6).map { card("动效 $it") }
        var density by mutableStateOf(UsageCardDensity.MINIMAL)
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
                    onSelectUsageCardDensity = { density = it },
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                )
            }
        }
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        composeRule.waitForIdle()
        fun reportExpanded(): Boolean {
            val nav = composeRule.onNodeWithTag("home_toolbar").getUnclippedBoundsInRoot()
            val report = composeRule.onNodeWithTag("home_health_report").getUnclippedBoundsInRoot()
            return report.bottom.value > nav.bottom.value + 20f
        }
        assertTrue("初始极简报告应展开", reportExpanded())
        composeRule.onNodeWithTag("usage_density_option_full").performClick()
        composeRule.waitUntil(5_000) { density == UsageCardDensity.FULL }
        composeRule.waitUntil(5_000) { activeExists("home_list_full") }
        composeRule.waitForIdle()
        assertTrue("关动画 极简→完整 后头部不应被误收起", reportExpanded())
        composeRule.onNodeWithTag("usage_density_option_minimal").performClick()
        composeRule.waitUntil(5_000) { density == UsageCardDensity.MINIMAL }
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        composeRule.waitForIdle()
        assertTrue("关动画 完整→极简 后头部不应被误收起", reportExpanded())
    }

    @Test
    @Config(qualifiers = "w900dp-h1000dp")
    fun `motion off minimal to full switch keeps wide header expanded`() {
        setAnimatorsEnabled(false)
        val cards = (1..6).map { card("宽屏动效 $it") }
        var density by mutableStateOf(UsageCardDensity.MINIMAL)
        composeRule.setContent {
            MyTokenTheme {
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = cards,
                        groups = emptyList(),
                        credentialCount = cards.size,
                    ),
                    layoutMode = MyTokenLayoutMode.Expanded,
                    usageCardDensity = density,
                    onSelectUsageCardDensity = { density = it },
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                )
            }
        }
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        composeRule.waitForIdle()
        fun wideHeaderExpanded(): Boolean {
            val appBar = composeRule.onNodeWithTag("home_wide_app_bar", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val header = composeRule.onNodeWithTag("home_wide_collapsing_header", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            return header.bottom.value > appBar.bottom.value + 4f
        }
        assertTrue("初始宽屏极简头部应展开", wideHeaderExpanded())
        composeRule.onNodeWithTag("usage_density_option_full").performClick()
        composeRule.waitUntil(5_000) { density == UsageCardDensity.FULL }
        composeRule.waitUntil(5_000) { activeExists("home_grid_2_columns") }
        composeRule.waitForIdle()
        assertTrue("关动画 宽屏极简→完整 后头部不应被误收起", wideHeaderExpanded())
        composeRule.onNodeWithTag("usage_density_option_minimal").performClick()
        composeRule.waitUntil(5_000) { density == UsageCardDensity.MINIMAL }
        composeRule.waitUntil(5_000) { activeExists("home_list_minimal") }
        composeRule.waitForIdle()
        assertTrue("关动画 宽屏完整→极简 后头部不应被误收起", wideHeaderExpanded())
    }

    private fun setAnimatorsEnabled(enabled: Boolean) {
        try {
            val method = ValueAnimator::class.java.getDeclaredMethod(
                "setDurationScale",
                Float::class.javaPrimitiveType,
            )
            method.isAccessible = true
            method.invoke(null, if (enabled) 1f else 0f)
        } catch (_: Throwable) {
            val field = ValueAnimator::class.java.getDeclaredField("sDurationScale")
            field.isAccessible = true
            field.setFloat(null, if (enabled) 1f else 0f)
        }
        assertEquals(enabled, ValueAnimator.areAnimatorsEnabled())
    }

    @After
    fun restoreAnimators() {
        setAnimatorsEnabled(true)
    }
}
