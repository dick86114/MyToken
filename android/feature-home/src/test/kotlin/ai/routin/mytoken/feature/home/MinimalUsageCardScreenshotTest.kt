package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.RefreshStatus
import android.graphics.Bitmap
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 极简卡截图与几何自检（不读图）：浅 / 深色与边界卡型各出一张 PNG，并把实测几何、
 * 像素断言结果写入 `verify.json`。输出目录取环境变量 `MYTOKEN_SCREENSHOT_DIR`，
 * 未设置时落到 `feature-home/build/reports/minimal-screenshots`。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h1200dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MinimalUsageCardScreenshotTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val now = Instant.parse("2027-01-15T08:00:00Z")

    private val outputDir: File by lazy {
        val dir = File(
            System.getenv("MYTOKEN_SCREENSHOT_DIR")
                ?: "build/reports/minimal-screenshots",
        )
        dir.mkdirs()
        dir
    }

    private val verifyEntries = mutableListOf<String>()

    private fun credential(
        name: String,
        provider: ProviderId,
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
    ) = Credential(
        id = UUID.randomUUID(),
        providerId = provider,
        credentialKind = CredentialKind.ApiKey,
        name = name,
        metadata = metadata,
        isEnabled = true,
    )

    private fun progress(
        id: String,
        label: String,
        percent: Double,
        end: Instant?,
        health: UsageMetricHealthState = UsageMetricHealthState.Normal,
    ) = UsageMetric(
        id = id,
        label = label,
        used = BigDecimal.valueOf(percent),
        limit = BigDecimal.valueOf(100),
        remaining = BigDecimal.valueOf(100 - percent),
        unit = UsageMetricUnit.Token,
        windowEnd = end,
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = health,
    )

    private fun balance(value: String, currency: String = "CNY", label: String = "可用余额") =
        UsageMetric(
            id = "balance",
            label = label,
            value = BigDecimal(value),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Balance,
            semantic = UsageMetricSemantic.Balance,
            currencyCode = currency,
            healthState = UsageMetricHealthState.Normal,
        )

    private fun currencyValue(id: String, label: String, value: String, currency: String = "CNY") =
        UsageMetric(
            id = id,
            label = label,
            value = BigDecimal(value),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Value,
            semantic = UsageMetricSemantic.Value,
            currencyCode = currency,
            healthState = UsageMetricHealthState.Normal,
        )

    private fun card(credential: Credential, metrics: List<UsageMetric>) = CredentialCardUi(
        credential = credential,
        status = RefreshStatus.Ready,
        snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = now,
            metrics = metrics,
        ),
        isStale = false,
        error = null,
        freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
    )

    private fun endIn(minutes: Long): Instant = now.plusSeconds(minutes * 60 + 30)

    private fun bounds(tag: String, cardTag: String? = null): DpRect =
        if (cardTag == null) {
            composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        } else {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
                .filterToOne(hasAnyAncestor(hasTestTag(cardTag)))
                .getUnclippedBoundsInRoot()
        }

    private fun width(rect: DpRect): Float = rect.right.value - rect.left.value

    private fun writePng(name: String, bitmap: Bitmap) {
        val file = File(outputDir, name)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        assertTrue("截图 $name 应写入磁盘", file.length() > 0)
    }

    /**
     * Robolectric 下 `captureToImage` 依赖真实窗口重绘（PixelCopy），不可用；
     * 改为把测试 Activity 的 decor view 直接绘制到 Bitmap（与 composeRule 同一棵组合树）。
     */
    private fun rootBitmap(): Bitmap {
        val decor = composeRule.activity.window.decorView
        if (!decor.isLaidOut || decor.width <= 0 || decor.height <= 0) {
            val metrics = composeRule.activity.resources.displayMetrics
            decor.measure(
                View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY),
            )
            decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)
        }
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        decor.draw(android.graphics.Canvas(bitmap))
        return bitmap
    }

    private fun crop(bitmap: Bitmap, rect: DpRect): Bitmap {
        val density = composeRule.density.density
        // 语义 bounds 以组合根为原点；decor view 里组合根位于 action bar 之下，需补上偏移。
        val content = composeRule.activity.window.decorView.findViewById<View>(android.R.id.content)
        val location = IntArray(2)
        content.getLocationInWindow(location)
        val left = (rect.left.value * density).toInt() + location[0]
        val top = (rect.top.value * density).toInt() + location[1]
        val right = ((rect.right.value * density).toInt() + location[0]).coerceIn(left + 1, bitmap.width)
        val bottom = ((rect.bottom.value * density).toInt() + location[1]).coerceIn(top + 1, bitmap.height)
        return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
    }

    private fun captureRoot(name: String, contentTag: String = "screenshot_column") {
        val bitmap = rootBitmap()
        val content = bounds(contentTag)
        writePng(name, crop(bitmap, content))
    }

    private fun captureNode(tag: String, name: String, cardTag: String? = null): Bitmap {
        val bitmap = rootBitmap()
        val cropped = crop(bitmap, bounds(tag, cardTag))
        writePng(name, cropped)
        return cropped
    }

    private fun entry(name: String, vararg fields: Pair<String, Any>) {
        val body = fields.joinToString(",") { (key, value) ->
            val rendered = when (value) {
                is Number, is Boolean -> value.toString()
                else -> "\"$value\""
            }
            "\"$key\":$rendered"
        }
        verifyEntries += "{\"name\":\"$name\",$body}"
    }

    private fun round(value: Float): Double =
        BigDecimal.valueOf(value.toDouble()).setScale(2, java.math.RoundingMode.HALF_UP).toDouble()

    @Composable
    private fun Cards(cards: List<CredentialCardUi>, darkTheme: Boolean) {
        MyTokenTheme(darkTheme = darkTheme) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("screenshot_column")
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 与首页极简列表一致：按当前可见卡片的自适应别名布局下发同一 M。
                MinimalAliasLayoutHost(
                    cards = cards,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        cards.forEach { item ->
                            CredentialUsageCard(
                                card = item,
                                usageCardDensity = UsageCardDensity.MINIMAL,
                                onOpen = {},
                                onRefresh = {},
                                onRetry = {},
                            )
                        }
                    }
                }
            }
        }
    }

    private fun recordWindowCard(
        name: String,
        credential: Credential,
        columnIds: List<String>,
        expectedM: Float? = null,
    ) {
        val cardTag = "credential_card_${credential.id}"
        val card = bounds(cardTag)
        val columns = bounds("minimal_usage_columns", cardTag)
        val logoRight = bounds("minimal_logo_${credential.id}").right.value
        val alias = bounds("credential_name_${credential.id}", cardTag)
        val aliasWidth = round(width(alias))
        val progressRemaining = round(width(columns))
        val widths = columnIds.map { id -> round(width(bounds("minimal_column_$id", cardTag))) }
        val spacings = columnIds.zipWithNext().map { (a, b) ->
            round(bounds("minimal_column_$b", cardTag).left.value - bounds("minimal_column_$a", cardTag).right.value)
        }
        val headAligned = columnIds.all { id ->
            val column = bounds("minimal_column_$id", cardTag)
            val icon = bounds("minimal_period_icon_$id", cardTag)
            val resetRight = if (hasTag("minimal_reset_$id", cardTag)) {
                bounds("minimal_reset_$id", cardTag).right.value
            } else {
                column.right.value
            }
            kotlin.math.abs(icon.left.value - column.left.value) <= 0.6f &&
                kotlin.math.abs(resetRight - column.right.value) <= 0.6f
        }
        val barsEqualColumns = columnIds.all { id ->
            kotlin.math.abs(width(bounds("minimal_bar_$id", cardTag)) - width(bounds("minimal_column_$id", cardTag))) <= 0.6f
        }
        entry(
            name,
            "cardWidthDp" to round(width(card)),
            "cardHeightDp" to round(card.bottom.value - card.top.value),
            "aliasSlotWidthDp" to aliasWidth,
            "progressAreaLeftFromLogoDp" to round(columns.left.value - logoRight),
            "progressAreaLeftFromCardDp" to round(columns.left.value - card.left.value),
            "progressAreaWidthDp" to progressRemaining,
            "progressAreaRightInsetDp" to round(card.right.value - columns.right.value),
            "columnWidthsDp" to widths.joinToString("|"),
            "columnSpacingsDp" to spacings.joinToString("|"),
            "headLeftRightAligned" to headAligned,
            "barsEqualColumnWidth" to barsEqualColumns,
        )
        assertTrue("$name 顶行左右对齐", headAligned)
        assertTrue("$name 进度条与列等宽", barsEqualColumns)
        assertTrue("$name 进度区右缘距卡右 14dp", kotlin.math.abs(card.right.value - columns.right.value - 14f) <= 0.6f)
        assertTrue(
            "$name 别名右缘 + 10dp 间距 ≤ 进度区左缘（实 ${alias.right.value} vs ${columns.left.value}）",
            alias.right.value <= columns.left.value - 10f + 0.6f,
        )
        if (expectedM != null) {
            assertTrue(
                "$name 别名槽宽 $aliasWidth 应 ≈ M=$expectedM",
                kotlin.math.abs(aliasWidth - expectedM) <= 0.6f,
            )
            assertTrue(
                "$name 进度区左缘相对卡左 ${round(columns.left.value - card.left.value)} 应为 54 + M = ${54f + expectedM}",
                kotlin.math.abs(columns.left.value - card.left.value - (54f + expectedM)) <= 0.8f,
            )
            assertEquals(
                "$name 进度区宽应为内容宽 − 54 − M",
                round(width(card) - 14f - 54f - expectedM),
                progressRemaining,
                0.8,
            )
        }
    }

    private fun hasTag(tag: String, cardTag: String? = null): Boolean {
        val nodes = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
        return if (cardTag == null) {
            nodes.isNotEmpty()
        } else {
            nodes.any { node ->
                var parent = node.parent
                var found = false
                while (parent != null && !found) {
                    if (parent.config.contains(SemanticsProperties.TestTag) &&
                        parent.config[SemanticsProperties.TestTag] == cardTag
                    ) {
                        found = true
                    }
                    parent = parent.parent
                }
                found
            }
        }
    }

    private fun recordBalanceCard(name: String, credential: Credential, expectedAliasCapDp: Float? = null) {
        val cardTag = "credential_card_${credential.id}"
        val card = bounds(cardTag)
        val amount = bounds("minimal_balance_amount", cardTag)
        val alias = bounds("credential_name_${credential.id}", cardTag)
        val contentCenter = card.left.value + (width(card) - 14f) / 2f
        val amountCenterOffset = (amount.left.value + amount.right.value) / 2f - contentCenter
        val hasComposition = hasTag("minimal_balance_composition", cardTag)
        val compositionRightInset = if (hasComposition) {
            card.right.value - bounds("minimal_balance_composition", cardTag).right.value
        } else {
            -1f
        }
        val compositionBottomInset = if (hasComposition) {
            card.bottom.value - bounds("minimal_balance_composition", cardTag).bottom.value
        } else {
            -1f
        }
        val gap = if (hasComposition) {
            bounds("minimal_balance_composition", cardTag).left.value - amount.right.value
        } else {
            -1f
        }
        entry(
            name,
            "cardWidthDp" to round(width(card)),
            "aliasSlotWidthDp" to round(width(alias)),
            "aliasAmountGapDp" to round(amount.left.value - alias.right.value),
            "amountCenterOffsetDp" to round(amountCenterOffset),
            "amountRightInsetDp" to round(card.right.value - amount.right.value),
            "hasComposition" to hasComposition,
            "compositionRightInsetDp" to round(compositionRightInset),
            "compositionBottomInsetDp" to round(compositionBottomInset),
            "amountCompositionGapDp" to round(gap),
        )
        assertTrue("$name 总额水平居中（偏差 $amountCenterOffset）", kotlin.math.abs(amountCenterOffset) <= 1f)
        assertTrue(
            "$name 别名不得进入总额区域：aliasRight=${alias.right.value} amountLeft=${amount.left.value}",
            alias.right.value <= amount.left.value - 10f + 0.6f,
        )
        if (expectedAliasCapDp != null) {
            assertTrue(
                "$name 余额别名槽 ${width(alias)} 应 ≤ M=$expectedAliasCapDp",
                width(alias) <= expectedAliasCapDp + 0.6f,
            )
        }
        if (hasComposition) {
            assertTrue("$name 构成右对齐", kotlin.math.abs(compositionRightInset - 14f) <= 0.6f)
            assertTrue("$name 构成贴底 8dp", kotlin.math.abs(compositionBottomInset - 8f) <= 0.6f)
            assertTrue("$name 构成不压总额", gap >= 10f - 0.6f)
        }
    }

    private data class Scene(
        val key: String,
        val cards: List<CredentialCardUi>,
        val expectedM: Float,
        /** 进度卡：(card, columnIds)。 */
        val progress: List<Pair<Credential, List<String>>>,
        /** 余额卡：(card, 别名槽上限)。 */
        val balances: List<Pair<Credential, Float>>,
    )

    private fun threeMetrics() = listOf(
        progress("fiveHour", "近 5 小时", 45.0, endIn(4 * 60 + 7)),
        progress("weekly", "周", 60.0, endIn((5 * 24 + 3) * 60)),
        progress("monthly", "月", 30.0, endIn(11 * 24 * 60)),
    )

    private fun twoMetrics() = listOf(
        progress("five-hour", "5 小时用量", 68.0, endIn(2 * 60 + 13)),
        progress("weekly", "每周用量", 12.0, endIn((4 * 24 + 2) * 60)),
    )

    private fun oneMetric() = listOf(progress("plan-total", "套餐总量", 38.0, endIn(12 * 24 * 60)))

    private fun balanceMetrics(amount: String = "12.40") = listOf(
        balance(amount),
        currencyValue("toppedUpBalance", "充值余额", "10.00"),
        currencyValue("grantedBalance", "赠金余额", "2.40"),
    )

    /**
     * A–F 场景（浅 / 深各一组；卡宽 379dp = 411dp 屏 − 左右 16dp，内容宽 365dp）：
     * A 全短（K=3，M=48）；B 混合（K=3，长别名触上限 M=72）；C 超长 16 字（K=3，M=72）；
     * D1 单列（K=1，MiMo-办公室主力账号 133.67 → M=135）；D2 双列长（K=2，StepFun 139 → M=104）；
     * E 余额 + 进度同屏（K=3，M=72 → 余额别名槽 min(72, 左槽) = 72）。
     */
    private fun buildScenarios(): List<Scene> {
        val aShort = credential("亮-qq", ProviderId.Glm)
        val aMid = credential("小米", ProviderId.Volcengine)
        val aOne = credential("GLM", ProviderId.Xiaomi, mapOf(CredentialMetadataKey.UsageKind to "plan"))
        val bMid = credential("火山方舟-主力", ProviderId.Glm)
        val bLong = credential("火山方舟-主力团队", ProviderId.Volcengine)
        val cLong = credential("火山方舟团队主力凭证华东专用节点", ProviderId.Volcengine)
        val cShort = credential("GLM", ProviderId.Glm)
        val d1Long = credential("MiMo-办公室主力账号", ProviderId.Xiaomi, mapOf(CredentialMetadataKey.UsageKind to "plan"))
        val d1Short = credential("小米备用号", ProviderId.Xiaomi, mapOf(CredentialMetadataKey.UsageKind to "plan"))
        val d2Long = credential("StepFun 团队套餐-备用", ProviderId.Glm)
        val d2Short = credential("Routin", ProviderId.Glm)
        val eBalance = credential("DeepSeek 企业主账号余额", ProviderId.DeepSeek)
        val eProgress = credential("火山方舟-主力", ProviderId.Volcengine)
        val eShort = credential("亮-qq", ProviderId.Glm)
        return listOf(
            Scene(
                key = "A-short",
                cards = listOf(
                    card(aMid, threeMetrics()),
                    card(aShort, twoMetrics()),
                    card(aOne, oneMetric()),
                ),
                expectedM = 48f,
                progress = listOf(
                    aMid to listOf("fiveHour", "weekly", "monthly"),
                    aShort to listOf("five-hour", "weekly"),
                    aOne to listOf("plan-total"),
                ),
                balances = emptyList(),
            ),
            Scene(
                key = "B-mixed",
                cards = listOf(card(bMid, twoMetrics()), card(bLong, threeMetrics())),
                expectedM = 72f,
                progress = listOf(
                    bMid to listOf("five-hour", "weekly"),
                    bLong to listOf("fiveHour", "weekly", "monthly"),
                ),
                balances = emptyList(),
            ),
            Scene(
                key = "C-overlong",
                cards = listOf(card(cLong, threeMetrics()), card(cShort, twoMetrics())),
                expectedM = 72f,
                progress = listOf(
                    cLong to listOf("fiveHour", "weekly", "monthly"),
                    cShort to listOf("five-hour", "weekly"),
                ),
                balances = emptyList(),
            ),
            Scene(
                key = "D1-single",
                cards = listOf(card(d1Long, oneMetric()), card(d1Short, oneMetric())),
                expectedM = 135f,
                progress = listOf(
                    d1Long to listOf("plan-total"),
                    d1Short to listOf("plan-total"),
                ),
                balances = emptyList(),
            ),
            Scene(
                key = "D2-double",
                cards = listOf(card(d2Long, twoMetrics()), card(d2Short, twoMetrics())),
                expectedM = 104f,
                progress = listOf(
                    d2Long to listOf("five-hour", "weekly"),
                    d2Short to listOf("five-hour", "weekly"),
                ),
                balances = emptyList(),
            ),
            Scene(
                key = "E-balance-progress",
                cards = listOf(
                    card(eBalance, balanceMetrics()),
                    card(eProgress, threeMetrics()),
                    card(eShort, twoMetrics()),
                ),
                expectedM = 72f,
                progress = listOf(
                    eProgress to listOf("fiveHour", "weekly", "monthly"),
                    eShort to listOf("five-hour", "weekly"),
                ),
                balances = listOf(eBalance to 72f),
            ),
        )
    }

    private fun recordScenario(scene: Scene, dark: Boolean) {
        val prefix = "${scene.key}-${if (dark) "dark" else "light"}"
        scene.progress.forEachIndexed { index, (credential, columnIds) ->
            recordWindowCard("$prefix-progress-$index", credential, columnIds, expectedM = scene.expectedM)
        }
        scene.balances.forEachIndexed { index, (credential, cap) ->
            recordBalanceCard("$prefix-balance-$index", credential, expectedAliasCapDp = cap)
        }
        // 同帧统一左缘：所有进度卡进度区左缘相对卡左 = 54 + M（容差 0.8dp）。
        scene.progress.forEach { (credential, _) ->
            val cardTag = "credential_card_${credential.id}"
            val card = bounds(cardTag)
            val columns = bounds("minimal_usage_columns", cardTag)
            val left = round(columns.left.value - card.left.value)
            assertTrue(
                "$prefix ${credential.name} 统一左缘 $left 应为 ${54f + scene.expectedM}",
                kotlin.math.abs(left - (54f + scene.expectedM)) <= 0.8f,
            )
        }
    }

    @Test
    fun `capture minimal cards in light and dark with geometry verification`() {
        val scenarios = buildScenarios()
        val customColumns = listOf(
            MinimalUsageCardPresentation.column(
                progress("bonus-bonus", "加油包额度", 70.0, endIn(9 * 24 * 60)),
                showsResetTime = true,
                now = now,
            ),
            MinimalUsageCardPresentation.column(
                progress("period-30", "30 天用量", 34.0, endIn(11 * 24 * 60)),
                showsResetTime = true,
                now = now,
            ),
        )
        val three = credential("火山方舟 主账号", ProviderId.Volcengine)
        val two = credential("GLM 主账号", ProviderId.Glm)
        val one = credential("小米套餐", ProviderId.Xiaomi, mapOf(CredentialMetadataKey.UsageKind to "plan"))
        val deepSeek = credential("DeepSeek 主账号", ProviderId.DeepSeek)
        val grsai = credential("Grsai", ProviderId.Grsai)
        val longAlias = credential("火山方舟团队主力凭证（华东节点）", ProviderId.Volcengine)
        val largeAmount = credential("DeepSeek 主力号", ProviderId.DeepSeek)
        val cards = listOf(
            card(
                three,
                listOf(
                    progress("fiveHour", "近 5 小时", 45.0, endIn(4 * 60 + 7)),
                    progress("weekly", "周", 60.0, endIn((5 * 24 + 3) * 60)),
                    progress("monthly", "月", 30.0, endIn(11 * 24 * 60)),
                ),
            ),
            card(
                two,
                listOf(
                    progress("five-hour", "5 小时用量", 68.0, endIn(2 * 60 + 13)),
                    progress("weekly", "每周用量", 12.0, endIn((4 * 24 + 2) * 60)),
                ),
            ),
            card(one, listOf(progress("plan-total", "套餐总量", 38.0, endIn(12 * 24 * 60)))),
            card(
                deepSeek,
                listOf(
                    balance("12.40"),
                    currencyValue("toppedUpBalance", "充值余额", "10.00"),
                    currencyValue("grantedBalance", "赠金余额", "2.40"),
                ),
            ),
            card(
                grsai,
                listOf(
                    balance("3800", currency = "积分", label = "剩余积分"),
                    currencyValue("key-remaining", "本 Key 剩余积分", "1200", currency = "积分"),
                ),
            ),
            card(
                longAlias,
                listOf(
                    progress("fiveHour", "近 5 小时", 100.0, endIn(4 * 60 + 7)),
                    progress("weekly", "周", 78.0, endIn((5 * 24 + 3) * 60)),
                    progress("monthly", "月", 34.0, endIn(11 * 24 * 60)),
                ),
            ),
            card(
                largeAmount,
                listOf(
                    balance("123456.78"),
                    currencyValue("toppedUpBalance", "充值余额", "123456.00"),
                    currencyValue("grantedBalance", "赠金余额", "0.78"),
                ),
            ),
        )

        // setContent 每个测试只能调用一次：浅色 / 深色 / 自定义周期列 / A–F 场景用状态切换。
        // 主列表含 16 字超长别名（215.33dp）→ K=3 上限 M=72dp（现网 3 列不变形）。
        var mode by mutableStateOf(0)
        var sceneIndex by mutableStateOf(0)
        var sceneDark by mutableStateOf(false)
        composeRule.setContent {
            when (mode) {
                0 -> Cards(cards = cards, darkTheme = false)
                1 -> Cards(cards = cards, darkTheme = true)
                2 -> MyTokenTheme(darkTheme = false) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("screenshot_custom")
                            .padding(16.dp),
                    ) {
                        MinimalWindowColumnsRow(
                            columns = customColumns,
                            fill = true,
                            columnWidth = 52.dp,
                            columnWidthPx = 300,
                            progressAreaWidth = 300.dp,
                        )
                    }
                }
                else -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("screenshot_scene"),
                ) {
                    Cards(cards = scenarios[sceneIndex].cards, darkTheme = sceneDark)
                }
            }
        }
        captureRoot("after-light-all.png")
        // 主列表含 15 字超长别名：K=3 → M=72（上限），进度区 x=126、remaining=239、3 列 73dp。
        recordWindowCard("light-3col", three, listOf("fiveHour", "weekly", "monthly"), expectedM = 72f)
        recordWindowCard("light-2col", two, listOf("five-hour", "weekly"), expectedM = 72f)
        recordWindowCard("light-1col-no-reset", one, listOf("plan-total"), expectedM = 72f)
        recordWindowCard("light-3col-long-alias", longAlias, listOf("fiveHour", "weekly", "monthly"), expectedM = 72f)
        recordBalanceCard("light-balance", deepSeek, expectedAliasCapDp = 72f)
        recordBalanceCard("light-points", grsai)
        recordBalanceCard("light-large-amount-long-composition", largeAmount, expectedAliasCapDp = 72f)

        // 逐图标截图 + 像素身份：四个图标两两不同，周图标在「7」笔画处有墨迹。
        val iconIds = listOf("fiveHour" to "clock", "weekly" to "week", "monthly" to "calendar")
        val iconBitmaps = iconIds.map { (id, name) ->
            val tag = "minimal_period_icon_$id"
            captureNode(tag, "after-icon-$name.png", cardTag = "credential_card_${three.id}")
        }
        val distinct = (0 until iconBitmaps.size).flatMap { a ->
            (a + 1 until iconBitmaps.size).map { b -> a to b }
        }.all { (a, b) -> !iconBitmaps[a].sameAs(iconBitmaps[b]) }
        assertTrue("时钟 / 周 / 月 图标像素应两两不同", distinct)
        val week = iconBitmaps[1]
        fun inked(gridX: Float, gridY: Float): Boolean {
            val x = (gridX / 12f * week.width).toInt().coerceIn(0, week.width - 1)
            val y = (gridY / 12f * week.height).toInt().coerceIn(0, week.height - 1)
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val px = (x + dx).coerceIn(0, week.width - 1)
                    val py = (y + dy).coerceIn(0, week.height - 1)
                    if (android.graphics.Color.alpha(week.getPixel(px, py)) > 0) return true
                }
            }
            return false
        }
        val sevenStrokes = listOf(4.8f to 5.9f, 6.3f to 5.9f, 7.8f to 5.9f, 7.0f to 7.6f, 6.1f to 9.3f)
        assertTrue("自绘「7」日历页应在 7 的笔画处有墨迹", sevenStrokes.all { (x, y) -> inked(x, y) })
        entry(
            "icons",
            "distinct" to distinct,
            "weekSevenStrokesInked" to true,
            "iconSizeDp" to round(
                width(bounds("minimal_period_icon_weekly", "credential_card_${three.id}")),
            ),
        )

        // 深色主题。
        composeRule.runOnIdle { mode = 1 }
        composeRule.waitForIdle()
        captureRoot("after-dark-all.png")
        recordWindowCard("dark-3col", three, listOf("fiveHour", "weekly", "monthly"), expectedM = 72f)
        recordBalanceCard("dark-balance", deepSeek, expectedAliasCapDp = 72f)

        // 自定义周期短字 + 加油火焰（真实供应商清单到不了的列，单独渲染进度区）。
        composeRule.runOnIdle { mode = 2 }
        composeRule.waitForIdle()
        captureRoot("after-light-custom-period-flame.png", contentTag = "screenshot_custom")
        captureNode("minimal_period_icon_bonus-bonus", "after-icon-flame.png")
        assertTrue("加油列应有火焰图标", hasTag("minimal_period_icon_bonus-bonus"))
        assertTrue("自定义周期列应回退短字", hasTag("minimal_label_period-30"))

        // A–F 场景（全短 / 混合 / 超长 / 单列 / 双列 / 余额+进度）：浅 / 深各一组渲染图与几何自检。
        scenarios.forEachIndexed { index, scene ->
            listOf(false, true).forEach { dark ->
                composeRule.runOnIdle {
                    sceneIndex = index
                    sceneDark = dark
                    mode = 3
                }
                composeRule.waitForIdle()
                recordScenario(scene, dark)
                captureRoot(
                    "scene-${scene.key}-${if (dark) "dark" else "light"}.png",
                    contentTag = "screenshot_scene",
                )
            }
        }

        val file = File(outputDir, "verify.json")
        file.writeText(
            "{\n  \"density\": ${composeRule.density.density},\n" +
                "  \"fontScale\": ${composeRule.density.fontScale},\n" +
                "  \"entries\": [\n    ${verifyEntries.joinToString(",\n    ")}\n  ]\n}\n",
        )
        assertTrue("verify.json 应写入磁盘", file.length() > 0)
    }
}
