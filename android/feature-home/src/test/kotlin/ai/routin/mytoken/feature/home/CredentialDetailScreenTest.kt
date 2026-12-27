package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.alerts.AlertThresholds
import ai.routin.mytoken.core.ui.MyTokenTheme
import android.content.ClipboardManager
import android.content.Context
import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageGroupMultiplier
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageResetCard
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.RefreshStatus
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import java.math.BigDecimal
import java.time.Instant
import androidx.compose.ui.unit.dp
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1100dp")
class CredentialDetailScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val fetchedAt = Instant.parse("2026-09-14T08:30:00Z")

    private fun credential(
        provider: ProviderId = ProviderId.Routin,
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
    ) = Credential(
        id = UUID.fromString("00000001-0000-0000-0000-000000000000"),
        providerId = provider,
        credentialKind = CredentialKind.BearerApiKey,
        name = "主力账户",
        metadata = metadata,
    )

    private fun progress(id: String = "fiveHour") = UsageMetric(
        id = id,
        label = "5 小时",
        used = BigDecimal("42"),
        limit = BigDecimal("100"),
        remaining = BigDecimal("58"),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        currencyCode = "USD",
        healthState = UsageMetricHealthState.Normal,
    )

    private fun card(
        credential: Credential = credential(),
        metrics: List<UsageMetric> = listOf(progress()),
        status: RefreshStatus = RefreshStatus.Ready,
        error: AppError? = null,
        isStale: Boolean = false,
        allowedModels: List<String> = emptyList(),
        groupMultipliers: List<UsageGroupMultiplier> = emptyList(),
        hasSnapshot: Boolean = true,
        statusText: String? = null,
    ) = CredentialCardUi(
        credential = credential,
        status = status,
        snapshot = if (hasSnapshot) {
            UsageSnapshot(
                credentialId = credential.id,
                fetchedAt = fetchedAt,
                metrics = metrics,
                planName = "成长版",
                allowedModels = allowedModels,
                groupMultipliers = groupMultipliers,
                statusText = statusText,
            )
        } else {
            null
        },
        isStale = isStale,
        error = error,
        freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
    )

    @Test
    fun heroShowsUpdateTimeOnceAndNoDataTimeRow() {
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(),
                    nextRefreshAt = fetchedAt.plusSeconds(300),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithTag("detail_hero", useUnmergedTree = true).assertExists()
        assertEquals(
            "更新时间只出现一次，且包含下次刷新",
            1,
            composeRule.onAllNodesWithText("更新", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .size,
        )
        composeRule.onNodeWithText("下次刷新", substring = true, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("数据时间", substring = true).assertDoesNotExist()
    }

    @Test
    fun failedDetailKeepsDataAndShowsRetry() {
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(
                        status = RefreshStatus.Failed,
                        error = AppError.Network("连接超时"),
                    ),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        assertTrue(
            "失败时仍保留缓存的剩余额度",
            composeRule.onAllNodesWithText("剩余 58%", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
        assertTrue(
            "失败状态应可见",
            composeRule.onAllNodesWithText("更新失败", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
        composeRule.onNodeWithTag("detail_refresh_now", useUnmergedTree = true).assertExists()
    }

    @Test
    fun failedDetailShowsSpecificErrorReasonWithSnapshotStatusAndWithoutSnapshot() {
        var hasSnapshot by mutableStateOf(true)
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(
                        status = RefreshStatus.Failed,
                        error = AppError.Authentication("凭证无效"),
                        isStale = true,
                        hasSnapshot = hasSnapshot,
                        // 以前有快照且 statusText 非空时会把具体错误原因挤掉；
                        // 无论有/无快照，失败原因都必须可见。
                        statusText = "服务正常",
                    ),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }
        fun assertReasonVisible() {
            composeRule.onNodeWithTag("detail_failure_reason", useUnmergedTree = true)
                .assertExists()
                .assertTextEquals("失败原因：凭证无效")
            assertTrue(
                "失败原因文本应实际展示：${hasSnapshot}",
                composeRule.onAllNodesWithText("失败原因：凭证无效", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty(),
            )
        }
        assertReasonVisible()
        if (hasSnapshot) {
            assertTrue(
                "有快照时套餐状态也应优先展示错误原因",
                composeRule.onAllNodesWithText("凭证无效", substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes().size >= 2,
            )
        }

        composeRule.runOnIdle { hasSnapshot = false }
        composeRule.waitForIdle()
        assertReasonVisible()
        assertTrue(
            "无快照时仍有位置显示失败原因和暂无用量数据",
            composeRule.onAllNodesWithText("暂无用量数据", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun failedDetailTreatsBlankErrorReasonAsMissingInBannerAndFacts() {
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(
                        status = RefreshStatus.Failed,
                        error = AppError.Network("   "),
                        hasSnapshot = true,
                        statusText = "服务正常",
                    ),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }
        composeRule.onNodeWithTag("detail_failure_reason", useUnmergedTree = true).assertDoesNotExist()
        assertTrue(
            "空白错误原因不应进入事实状态行，应回退到快照状态",
            composeRule.onAllNodesWithText("服务正常", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun balanceDetailShowsCompositionWithoutWindowsSection() {
        val balanceCard = card(
            credential = credential(ProviderId.DeepSeek),
            metrics = listOf(
                balance("balance-CNY", 120.0, "CNY"),
                balance("toppedUpBalance-CNY", 80.0, "CNY"),
                balance("grantedBalance-CNY", 40.0, "CNY"),
            ),
        )
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = balanceCard,
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithText("¥120.00", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("充值 ¥80.00", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("赠金 ¥40.00", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("全部窗口", useUnmergedTree = true).assertDoesNotExist()
        assertTrue(
            "余额构成应使用分段条",
            composeRule.onAllNodesWithTag("usage_composition_meter", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
    }

    @Test
    fun xiaomiBalanceDetailShowsCashAndGiftValues() {
        val balanceCard = card(
            credential = credential(ProviderId.Xiaomi),
            metrics = listOf(
                balance("account-balance", 12.5, "CNY"),
                balanceComponent("cash-balance", "现金余额", 10.0, "CNY"),
                balanceComponent("gift-balance", "赠送余额", 2.5, "CNY"),
            ),
        )
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = balanceCard,
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithText("充值 ¥10.00", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("赠金 ¥2.50", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("充值 -", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("赠金 -", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun grsaiDetailShowsIntegralBalanceWithoutFabricatedCompositionAndListsKeyRemaining() {
        val grsaiMetrics = listOf(
            UsageMetric(
                id = "balance",
                label = "剩余积分",
                value = BigDecimal("3800"),
                unit = UsageMetricUnit.Currency,
                presentation = UsageMetricPresentation.Balance,
                semantic = UsageMetricSemantic.Balance,
                currencyCode = "积分",
                healthState = UsageMetricHealthState.Normal,
            ),
            UsageMetric(
                id = "key-remaining",
                label = "本 Key 剩余积分",
                value = BigDecimal("1200"),
                unit = UsageMetricUnit.Currency,
                presentation = UsageMetricPresentation.Value,
                semantic = UsageMetricSemantic.Value,
                currencyCode = "积分",
                healthState = UsageMetricHealthState.Normal,
            ),
        )
        val grsaiCard = card(
            credential = credential(ProviderId.Grsai).copy(credentialKind = CredentialKind.ApiKey),
            metrics = grsaiMetrics,
        ).let { it.copy(snapshot = it.snapshot?.copy(planName = "")) }
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = grsaiCard,
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithText("账户余额 · 积分", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("3.8k", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithContentDescription("3,800 积分", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("充值", substring = true, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("赠金", substring = true, useUnmergedTree = true).assertDoesNotExist()
        assertTrue(
            "没有构成明细时不应渲染伪造的构成条",
            composeRule.onAllNodesWithTag("usage_composition_meter", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        composeRule.onNodeWithText("用量明细", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("本 Key 剩余积分", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("1.2k", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription("1,200 积分", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun detailWindowsUseSegmentedMeter() {
        val metric = progress("five-hour").copy(
            label = "5 小时用量",
            windowEnd = fetchedAt.plusSeconds(3600),
        )
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(metrics = listOf(metric)),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        assertTrue(
            "详情页进度条应使用十二格分段仪表",
            composeRule.onAllNodesWithTag("usage_segment_meter", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
    }

    @Test
    fun detailShowsAllRemainingMetricValues() {
        fun value(id: String, label: String, value: Double, unit: UsageMetricUnit) = UsageMetric(
            id = id,
            label = label,
            value = BigDecimal.valueOf(value),
            unit = unit,
            presentation = UsageMetricPresentation.Value,
            semantic = UsageMetricSemantic.Value,
            healthState = UsageMetricHealthState.Normal,
        )
        val card = card(
            credential = credential(ProviderId.Glm),
            metrics = listOf(
                progress("five-hour").copy(label = "5 小时用量"),
                value("model-calls", "模型调用量", 22.0, UsageMetricUnit.Request),
                value("activity-total-tokens", "累计 Token 数", 1_890_000_000.0, UsageMetricUnit.Token),
                value("zcode-mcp", "MCP 调用量", 461.0, UsageMetricUnit.Request),
            ),
        )
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card,
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithText("用量明细", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        listOf("模型调用量", "22 次", "累计 Token 数", "1.89B tokens", "MCP 调用量", "461 次")
            .forEach { text ->
                composeRule.onNodeWithText(text, useUnmergedTree = true)
                    .performScrollTo()
                    .assertIsDisplayed()
            }
    }

    @Test
    fun detailBottomActionsPutRefreshOnTheRightAsPrimary() {
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        val edit = composeRule.onNodeWithTag("detail_edit", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val refresh = composeRule.onNodeWithTag("detail_refresh_now", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("立即刷新应在编辑右侧", refresh.left > edit.left)
    }

    @Test
    fun detailShareDeleteAndBackAre48() {
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        listOf("分享用量", "删除凭证", "返回").forEach { description ->
            val bounds = composeRule.onNodeWithContentDescription(description, useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "$description 触控高度应 ≥48dp",
                bounds.bottom - bounds.top >= 48.dp,
            )
        }
        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val delete = composeRule.onNodeWithContentDescription("删除凭证", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "删除按钮应离开右边缘，root.right=${root.right.value} delete.right=${delete.right.value}",
            root.right.value - delete.right.value >= 8f,
        )
        composeRule.onNodeWithContentDescription("更多操作", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun heroDefaultsToShortestWindowMetric() {
        val weekly = progress("weekly").copy(
            label = "周",
            windowStart = fetchedAt.minusSeconds(7 * 86_400),
            windowEnd = fetchedAt,
        )
        val fiveHour = progress("five-hour").copy(
            label = "5 小时",
            windowStart = fetchedAt.minusSeconds(5 * 3_600),
            windowEnd = fetchedAt,
        )

        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(metrics = listOf(weekly, fiveHour)),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithTag("detail_hero_metric_label", useUnmergedTree = true)
            .assertTextEquals("5 小时用量")
    }

    @Test
    fun detailWindowsShowResetCardsAsTickets() {
        val first = Instant.parse("2026-12-01T08:00:00Z")
        val second = Instant.parse("2026-12-15T08:00:00Z")
        val metric = progress("five-hour").copy(
            label = "5 小时用量",
            resetCards = listOf(UsageResetCard(first), UsageResetCard(second)),
        )

        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(metrics = listOf(metric)),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        val tickets = composeRule.onAllNodesWithTag("detail_reset_ticket", useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertEquals("重置卡应按张数拆成票据", 2, tickets.size)
        listOf("重置卡 1", "重置卡 2").forEach { label ->
            composeRule.onNodeWithText(label, useUnmergedTree = true).assertExists()
        }
        assertEquals(
            "每张重置卡票据都应展示到期时间",
            2,
            composeRule.onAllNodesWithText("到期时间", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .size,
        )
        composeRule.onNodeWithText(formatResetCardCompact(first), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText("重置卡 2 张 ·", substring = true, useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun detailModelsUseStackedDeckAndExpandToGrid() {
        val models = (1..12).map { "glm-5.$it" }

        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(
                        allowedModels = models,
                        groupMultipliers = listOf(
                            UsageGroupMultiplier("编程组", BigDecimal("1.0")),
                        ),
                    ),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithText("分组倍率").assertDoesNotExist()
        val deck = composeRule.onNodeWithTag("detail_models_more", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("glm-5.1").assertExists()
        composeRule.onNodeWithText("另有 11 个模型", substring = true, useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithContentDescription("复制模型 ID glm-5.2").assertDoesNotExist()

        deck.performClick()
        composeRule.waitForIdle()
        val first = composeRule.onNodeWithContentDescription("复制模型 ID glm-5.1")
            .performScrollTo()
            .getUnclippedBoundsInRoot()
        val second = composeRule.onNodeWithContentDescription("复制模型 ID glm-5.2")
            .getUnclippedBoundsInRoot()
        assertEquals("展开后模型应排成两列", first.top, second.top)
        assertTrue("第二个模型应在右侧一列", second.left > first.left)
        composeRule.onNodeWithContentDescription("复制模型 ID glm-5.12")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag("detail_models_collapse", useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("detail_models_more", useUnmergedTree = true).assertExists()
    }

    @Test
    fun detailHidesModelsSectionAndUsesDashForMissingFacts() {
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithText("账户与模型", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("接口未返回", substring = true, useUnmergedTree = true)
            .assertDoesNotExist()
        assertTrue(
            "缺失的计费/开始/结束应显示 -",
            composeRule.onAllNodesWithText("-", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .size >= 3,
        )
    }

    @Test
    fun detailModelsWithSingleModelShowDirectCopyRow() {
        val models = listOf("glm-5.3-air")

        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(allowedModels = models),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithTag("detail_models_more", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("复制模型 ID glm-5.3-air")
            .performScrollTo()
            .assertIsDisplayed()
    }

    private fun setConfigDetail(
        credential: Credential,
        globalAlertThresholds: AlertThresholds = AlertThresholds.DEFAULT,
        alertThresholdOverride: AlertThresholds? = null,
    ) {
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(credential = credential),
                    globalAlertThresholds = globalAlertThresholds,
                    alertThresholdOverride = alertThresholdOverride,
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }
    }

    @Test
    fun configShowsCustomAlertThresholds() {
        setConfigDetail(
            credential = credential(ProviderId.Routin),
            globalAlertThresholds = AlertThresholds(55, 95),
            alertThresholdOverride = AlertThresholds(10, 20),
        )

        composeRule.onNodeWithTag("detail_alert_threshold", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("detail_alert_threshold_value", useUnmergedTree = true)
            .assertTextEquals("低 10% · 高 20%（自定义）")
    }

    @Test
    fun configFallsBackToGlobalAlertThresholds() {
        setConfigDetail(
            credential = credential(ProviderId.Routin),
            globalAlertThresholds = AlertThresholds(55, 95),
        )

        composeRule.onNodeWithTag("detail_alert_threshold", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("detail_alert_threshold_value", useUnmergedTree = true)
            .assertTextEquals("低 55% · 高 95%（跟随全局）")
    }

    @Test
    fun configUpdatesWhenOverrideChanges() {
        var override by mutableStateOf<AlertThresholds?>(null)
        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(credential = credential(ProviderId.Routin)),
                    globalAlertThresholds = AlertThresholds(55, 95),
                    alertThresholdOverride = override,
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }
        composeRule.onNodeWithTag("detail_alert_threshold_value", useUnmergedTree = true)
            .assertTextEquals("低 55% · 高 95%（跟随全局）")

        override = AlertThresholds(10, 20)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("detail_alert_threshold_value", useUnmergedTree = true)
            .assertTextEquals("低 10% · 高 20%（自定义）")
    }

    @Test
    fun configShowsConfiguredBalanceWarningValue() {
        setConfigDetail(
            credential = credential(
                ProviderId.DeepSeek,
                metadata = mapOf(CredentialMetadataKey.BalanceWarningThreshold to "40"),
            ),
        )
        composeRule.onNodeWithTag("detail_balance_warning", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("detail_balance_warning_value", useUnmergedTree = true)
            .assertTextEquals("40")
    }

    @Test
    fun configShowsNoReminderWhenBalanceWarningIsUnset() {
        setConfigDetail(credential = credential(ProviderId.DeepSeek))

        composeRule.onNodeWithTag("detail_balance_warning", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("detail_balance_warning_value", useUnmergedTree = true)
            .assertTextEquals("不提醒")
    }

    @Test
    fun configHidesGlmLegacyBalanceWarning() {
        setConfigDetail(
            credential = credential(
                ProviderId.Glm,
                metadata = mapOf(CredentialMetadataKey.BalanceWarningThreshold to "40"),
            ),
        )

        composeRule.onNodeWithTag("detail_balance_warning", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText("低余额预警值", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun configKeepsOtherMetadataRows() {
        val baseURL = "https://api.example.com"
        setConfigDetail(
            credential = credential(
                ProviderId.NewAPI,
                metadata = mapOf(
                    CredentialMetadataKey.BaseURL to baseURL,
                    CredentialMetadataKey.UserID to "42",
                    CredentialMetadataKey.BalanceWarningThreshold to "10",
                ),
            ),
        )

        composeRule.onNodeWithText("接口地址", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(baseURL, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("用户 ID", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("42", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("低余额预警值", useUnmergedTree = true).assertExists()
    }

    @Test
    fun configShowsEncryptedSecretPlaceholder() {
        setConfigDetail(credential = credential(ProviderId.Routin))

        composeRule.onNodeWithTag("detail_secret", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("凭证密钥", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("已加密保存", useUnmergedTree = true).assertExists()
    }

    @Test
    fun deepSeekConfigShowsBalanceWarningButNoAlertThresholdsOrOldRow() {
        setConfigDetail(
            credential = credential(
                ProviderId.DeepSeek,
                metadata = mapOf(CredentialMetadataKey.BalanceWarningThreshold to "80"),
            ),
            globalAlertThresholds = AlertThresholds(55, 95),
        )

        composeRule.onNodeWithTag("detail_alert_threshold", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText("低额度预警值", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("detail_balance_warning", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("detail_balance_warning_value", useUnmergedTree = true)
            .assertTextEquals("80")
    }

    @Test
    fun xiaomiApiConfigShowsBalanceButNotAlertThresholds() {
        setConfigDetail(
            credential = credential(
                ProviderId.Xiaomi,
                metadata = mapOf(
                    CredentialMetadataKey.UsageKind to "api",
                    CredentialMetadataKey.BalanceWarningThreshold to "12.5",
                ),
            ),
        )

        composeRule.onNodeWithTag("detail_alert_threshold", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("detail_balance_warning", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("detail_balance_warning_value", useUnmergedTree = true)
            .assertTextEquals("12.5")
    }

    @Test
    fun xiaomiPlanConfigShowsAlertThresholdsButNotBalanceWarning() {
        setConfigDetail(
            credential = credential(
                ProviderId.Xiaomi,
                metadata = mapOf(
                    CredentialMetadataKey.UsageKind to "plan",
                    CredentialMetadataKey.BalanceWarningThreshold to "12.5",
                ),
            ),
        )

        composeRule.onNodeWithTag("detail_alert_threshold", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("detail_balance_warning", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun detailWebsiteLongPressCopiesUrlAndToasts() {
        val url = "https://example.com/console"
        val credential = credential(
            metadata = mapOf(CredentialMetadataKey.WebsiteURL to url),
        )

        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(credential = credential),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        composeRule.onNodeWithTag("detail_website_url", useUnmergedTree = true)
            .performScrollTo()
            .performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertEquals("复制成功", ShadowToast.getTextOfLatestToast())
        val clipboard = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(ClipboardManager::class.java)
        assertEquals(
            "长按应复制完整官网地址",
            url,
            clipboard.primaryClip?.getItemAt(0)?.text?.toString(),
        )
    }

    @Test
    fun detailConfigWrapsLongWebsiteUrl() {
        // Robolectric 每个字形约 1px，URL 需要足够长才能触发换行。
        val url = "https://example.com/" +
            (1..40).joinToString("/") { "very-long-segment-$it" } +
            "?token=abcdefghijklmnop"
        val credential = credential(
            metadata = mapOf(CredentialMetadataKey.WebsiteURL to url),
        )

        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(credential = credential),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        val results = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithTag("detail_website_url", useUnmergedTree = true)
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                action(results)
            }
        val layout = results.single()
        assertEquals("官网地址不应限制行数", Int.MAX_VALUE, layout.layoutInput.maxLines)
        assertEquals("官网地址不能用省略号截断", TextOverflow.Clip, layout.layoutInput.overflow)
        assertEquals(
            "官网地址应完整展示",
            url,
            layout.layoutInput.text.text.replace("\u200B", ""),
        )
        assertFalse("官网地址不应被截断", layout.hasVisualOverflow)
    }

    @Test
    fun detailWindowsAlwaysPutMonthLast() {
        val monthly = progress("credit-progress").copy(label = "月")
        val weekly = progress("weekly").copy(label = "周")
        val fiveHour = progress("five-hour").copy(label = "5 小时")

        composeRule.setContent {
            MyTokenTheme {
                CredentialDetailScreen(
                    card = card(metrics = listOf(monthly, weekly, fiveHour)),
                    onBack = {},
                    onRefresh = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        val tops = listOf("5 小时", "周", "月").map { label ->
            composeRule.onNodeWithText(label, useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
                .top
                .value
        }
        assertTrue(
            "全部窗口应按 5 小时 → 周 → 月 排列，实际 $tops",
            tops[0] < tops[1] && tops[1] < tops[2],
        )
    }

    private fun balanceComponent(
        id: String,
        label: String,
        value: Double,
        currency: String,
    ) = UsageMetric(
        id = id,
        label = label,
        value = BigDecimal.valueOf(value),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Value,
        semantic = UsageMetricSemantic.Value,
        currencyCode = currency,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun balance(id: String, value: Double, currency: String) = UsageMetric(
        id = id,
        label = "余额",
        value = BigDecimal.valueOf(value),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Balance,
        semantic = UsageMetricSemantic.Balance,
        currencyCode = currency,
        healthState = UsageMetricHealthState.Normal,
    )
}
