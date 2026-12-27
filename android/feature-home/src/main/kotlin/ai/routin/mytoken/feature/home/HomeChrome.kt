package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenBrandMark
import ai.routin.mytoken.core.ui.MyTokenRadius
import ai.routin.mytoken.core.ui.MyTokenSize
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenUpdateStarIcon
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.ProviderLogoPlate
import ai.routin.mytoken.core.ui.isMyTokenDarkTheme
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.launch

internal enum class HomeHealthTone { Normal, Warning, Critical }

internal fun homeHealthLabel(tone: HomeHealthTone): String = when (tone) {
    HomeHealthTone.Normal -> "正常"
    HomeHealthTone.Warning -> "需注意"
    HomeHealthTone.Critical -> "已超限"
}

/**
 * 卡片健康：失败/不可用为 critical，warning 次之；待刷新与加载默认保持中性。
 * 例外：缓存已过期、但上次抓到的指标本身已告警/异常时，按指标等级计入告警，
 * 避免报告把「过期 + 96%」的卡片显示成「用量正常」。
 */
internal fun homeHealthTone(card: CredentialCardUi): HomeHealthTone {
    val health = usageCardHealth(card)
    if (health == UsageCardHealth.Stale) {
        val tones = card.snapshot?.metrics.orEmpty().mapNotNull(::metricHealthTone)
        return when {
            tones.any { it == UsageCardHealth.Critical } -> HomeHealthTone.Critical
            tones.any { it == UsageCardHealth.Warning } -> HomeHealthTone.Warning
            else -> HomeHealthTone.Normal
        }
    }
    return when (health) {
        UsageCardHealth.Critical, UsageCardHealth.Failed -> HomeHealthTone.Critical
        UsageCardHealth.Warning -> HomeHealthTone.Warning
        UsageCardHealth.Normal,
        UsageCardHealth.Loading,
        UsageCardHealth.Disabled,
        -> HomeHealthTone.Normal

        UsageCardHealth.Stale -> HomeHealthTone.Normal
    }
}

/** 固定头部：品牌 / 凭证入口 + 设置入口。 */
@Composable
internal fun HomeToolbar(
    credentialCount: Int,
    headlineCount: Int,
    summaryTail: String,
    summaryTone: HomeHealthTone,
    alertProviders: List<ProviderId>,
    collapseProgress: () -> Float,
    onOpenCredentials: () -> Unit,
    onOpenSettings: () -> Unit,
    hasUpdateAvailable: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    val darkTheme = isMyTokenDarkTheme()
    // 进度只在绘制/图层阶段读取；滚动时这里不会整棵导航重组。
    fun progress(): Float = collapseProgress().coerceIn(0f, 1f)

    val summaryVisible by remember {
        derivedStateOf { progress() > 0.01f }
    }
    val collapsed by remember {
        derivedStateOf { progress() > 0.5f }
    }
    // 页面上滑时整页背景由画布色过渡到报告票面黄，导航保持透明；
    // 品牌字标上移淡出，报告摘要与报警供应商 logo 从右侧淡入。
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .testTag("home_toolbar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .height(48.dp)
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onOpenCredentials)
                .semantics {
                    contentDescription = if (collapsed) {
                        "MyToken，$headlineCount 个凭证$summaryTail，打开凭证列表"
                    } else {
                        "MyToken，打开凭证列表，共 $credentialCount 个凭证"
                    }
                }
                .testTag("home_open_credentials"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(28.dp)) {
                if (darkTheme == palette.lightInk) {
                    MyTokenBrandMark(
                        size = 28.dp,
                        darkTheme = darkTheme,
                        modifier = Modifier.testTag("home_brand"),
                    )
                } else {
                    MyTokenBrandMark(
                        size = 28.dp,
                        darkTheme = darkTheme,
                        modifier = Modifier
                            .graphicsLayer { alpha = 1f - progress() }
                            .testTag("home_brand"),
                    )
                    // 收合后票头换成主题色，品牌标按主题明暗反色。
                    MyTokenBrandMark(
                        size = 28.dp,
                        darkTheme = palette.lightInk,
                        modifier = Modifier.graphicsLayer { alpha = progress() },
                    )
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    // 收合摘要与产品 Logo 之间留出更明确的间距，顶部三段视觉更均衡。
                    .padding(start = 14.dp)
                    // 收合后的摘要使用主题胶囊底，随滚动进度淡入，不额外撑高布局。
                    .drawBehind {
                        val p = progress()
                        if (p <= 0.001f) return@drawBehind
                        // 与同一行右侧设置按钮的 34dp 胶囊同高、同 10dp 圆角；
                        // 左沿不再向 Logo 方向负向扩展，保留 14dp 呼吸间距。
                        val verticalInset = 7.dp.toPx()
                        val corner = 10.dp.toPx()
                        drawRoundRect(
                            color = palette.collapsedPillBg,
                            topLeft = Offset(0f, verticalInset),
                            size = Size(size.width, size.height - verticalInset * 2f),
                            cornerRadius = CornerRadius(corner),
                            alpha = p,
                        )
                        drawRoundRect(
                            color = palette.decStroke,
                            topLeft = Offset(0f, verticalInset),
                            size = Size(size.width, size.height - verticalInset * 2f),
                            cornerRadius = CornerRadius(corner),
                            style = Stroke(width = 1.dp.toPx()),
                            alpha = p,
                        )
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = "MyToken",
                    modifier = Modifier
                        .graphicsLayer {
                            val p = progress()
                            alpha = (1f - p * 2.2f).coerceIn(0f, 1f)
                            translationY = -6.dp.toPx() * p
                        }
                        .testTag("home_wordmark"),
                    style = MyTokenType.section,
                    fontWeight = FontWeight(700),
                    color = colors.ink,
                    maxLines = 1,
                )
                if (summaryVisible) {
                    Row(
                        modifier = Modifier
                            // 收合胶囊内留出左右内边距，文字和告警 logo 不贴边框。
                            .padding(start = 10.dp, end = 10.dp)
                            .graphicsLayer {
                                val p = progress()
                                val alpha = ((p - 0.45f) / 0.55f).coerceIn(0f, 1f)
                                this.alpha = alpha
                                translationY = (1f - alpha) * 4.dp.toPx()
                            }
                            .testTag("home_nav_summary"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = "${headlineCount}个凭证",
                            modifier = Modifier.testTag("home_nav_summary_count"),
                            style = MyTokenType.label,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink,
                            maxLines = 1,
                        )
                        Text(
                            text = summaryTail,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .testTag("home_nav_summary_tail"),
                            style = MyTokenType.caption,
                            fontWeight = FontWeight.Medium,
                            color = severityAccent(
                                summaryTone,
                                palette.sub,
                                colors.reportNavCritical,
                            ),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        alertProviders.take(4).forEachIndexed { index, provider ->
                            ProviderLogoPlate(
                                painter = painterResource(ProviderCatalog.logoRes(provider)),
                                contentDescription = null,
                                size = 20.dp,
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = 2.dp,
                                modifier = Modifier.testTag("home_nav_alert_logo_$index"),
                            )
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .size(MyTokenSize.touch)
                .clickable(role = Role.Button, onClick = onOpenSettings)
                .semantics {
                    contentDescription = if (hasUpdateAvailable) {
                        "打开设置，有可用更新"
                    } else {
                        "打开设置"
                    }
                }
                // 收合后只保留图标本身：琥珀条已是完整底衬，不再额外画胶囊外框。
                .testTag("home_open_settings"),
            contentAlignment = Alignment.Center,
        ) {
            if (colors.ink == palette.ink) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { alpha = 1f - progress() },
                )
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = null,
                    tint = palette.ink,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { alpha = progress() },
                )
            }
            if (hasUpdateAvailable) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 9.dp, end = 9.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(palette.accent)
                        .border(1.dp, colors.surface, CircleShape)
                        .testTag("home_update_badge"),
                )
            }
        }
    }
}

/** 启动时检查到新版本后，压在凭证报告上方的黄色提醒条。 */
@Composable
internal fun HomeUpdateBanner(
    version: String?,
    onOpenUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val shape = RoundedCornerShape(16.dp)
    val title = version
        ?.takeIf { it.isNotBlank() }
        ?.let { "发现新版本 $it" }
        ?: "发现新版本"
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.reportTicket, shape)
            .clickable(role = Role.Button, onClick = onOpenUpdate)
            .semantics { contentDescription = "有新版本可用，查看更新日志并更新" }
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("home_update_banner"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MyTokenUpdateStarIcon(
            modifier = Modifier
                .size(30.dp)
                .testTag("home_update_star"),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MyTokenType.label,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 1,
            )
            Text(
                text = "查看更新日志并确认安装",
                style = MyTokenType.caption,
                color = colors.muted,
                maxLines = 1,
            )
        }
        Text(
            text = "点击更新",
            modifier = Modifier
                .padding(end = 10.dp)
                .testTag("home_update_action"),
            style = MyTokenType.caption,
            fontWeight = FontWeight.SemiBold,
            color = colors.actionText,
            maxLines = 1,
        )
    }
}

/** 报告下方的供应商筛选 + 纯图标密度滑块。 */
@Composable
internal fun HomeProviderToolbar(
    selectedProvider: ProviderId?,
    providers: List<ProviderId>,
    counts: Map<ProviderId, Int>,
    allTotal: Int,
    onSelect: (ProviderId?) -> Unit,
    density: UsageCardDensity,
    onSelectDensity: (UsageCardDensity) -> Unit,
    densityProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .testTag("home_provider_toolbar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ProviderFilter(
            selectedProvider = selectedProvider,
            providers = providers,
            counts = counts,
            allTotal = allTotal,
            onSelect = onSelect,
        )
        DensityModeSwitch(
            density = density,
            onSelect = onSelectDensity,
            progress = densityProgress,
        )
    }
}

@Composable
internal fun ProviderFilter(
    selectedProvider: ProviderId?,
    providers: List<ProviderId>,
    counts: Map<ProviderId, Int>,
    allTotal: Int,
    onSelect: (ProviderId?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    var expanded by remember { mutableStateOf(false) }
    val filterLabel = selectedProvider
        ?.let { ProviderCatalog.displayName(it) }
        ?: "全部供应商"
    // 竖屏保持紧凑尺寸（34dp 触控行 / label 字号）；大屏保持 42dp 行与 section 字号。
    val portrait = LocalConfiguration.current.let { it.screenHeightDp >= it.screenWidthDp }
    val touchHeight = if (portrait) 34.dp else 42.dp
    val contentHeight = if (portrait) 30.dp else 42.dp
    val textStyle = if (portrait) MyTokenType.label else MyTokenType.section
    val contentSpacing = if (portrait) 5.dp else 7.dp
    // 筛选控件不再套胶囊底色和描边：文字 + 下拉箭头整体内缩到 32dp
    // 内容线上，与上方报告正文、下方凭证卡片内容左沿对齐。
    // 可读性由头部那层不透明的 canvas + wash 渐变遮罩保证——筛选条位于
    // 报告下方、始终盖在滚动列表之上，滚动时文字下方是遮罩而不是卡片；
    // 若将来筛选取到遮罩之外，应增强顶部渐变遮罩，而不是重新加回胶囊底。
    Box(
        modifier = modifier
            .height(touchHeight)
            .widthIn(min = MyTokenSize.touch)
            .clickable(role = Role.Button) { expanded = true }
            .semantics { selected = selectedProvider != null }
            .testTag("provider_filter_menu"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            // 页面已有 16dp 页边距，这里再缩进 16dp，让文字左沿落到 32dp 内容线。
            modifier = Modifier
                .padding(start = 16.dp)
                .height(contentHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(contentSpacing),
        ) {
            Text(
                text = filterLabel,
                style = textStyle,
                // 竖屏扁平样式下 label 字重加半粗提一点可读性；大屏沿用 section 原字重。
                fontWeight = if (portrait) FontWeight.SemiBold else null,
                color = colors.ink,
                maxLines = 1,
            )
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.muted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
    if (expanded) {
        ProviderPickerSheet(
            selectedProvider = selectedProvider,
            providers = providers,
            counts = counts,
            allTotal = allTotal,
            onSelect = onSelect,
            onDismiss = { expanded = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderPickerSheet(
    selectedProvider: ProviderId?,
    providers: List<ProviderId>,
    counts: Map<ProviderId, Int>,
    allTotal: Int,
    onSelect: (ProviderId?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // 先播放收起动画再移除，避免 dialog 窗口被直接丢弃。
    val dismissThen: (() -> Unit) -> Unit = { action ->
        scope.launch { sheetState.hide() }.invokeOnCompletion { action() }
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
                .testTag("provider_filter_sheet"),
        ) {
            Text(
                text = "选择供应商",
                style = MyTokenType.section,
                fontWeight = FontWeight(700),
                color = colors.ink,
            )
            Text(
                text = "仅筛选下方用量卡片，报告始终展示全部凭证",
                modifier = Modifier.padding(top = 3.dp, bottom = 12.dp),
                style = MyTokenType.caption,
                color = colors.muted,
            )
            ProviderAllTile(
                selected = selectedProvider == null,
                count = allTotal,
                onClick = {
                    onSelect(null)
                    dismissThen(onDismiss)
                },
            )
            Spacer(modifier = Modifier.height(8.dp))
            providers.chunked(2).forEach { rowProviders ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowProviders.forEach { provider ->
                        ProviderSheetTile(
                            provider = provider,
                            count = counts[provider] ?: 0,
                            selected = provider == selectedProvider,
                            onClick = {
                                onSelect(provider)
                                dismissThen(onDismiss)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowProviders.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
            Text(
                text = "取消",
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(MyTokenRadius.pill))
                    .clickable { dismissThen(onDismiss) }
                    .padding(vertical = 12.dp)
                    .testTag("provider_filter_cancel"),
                style = MyTokenType.label,
                fontWeight = FontWeight(600),
                color = colors.muted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ProviderAllTile(
    selected: Boolean,
    count: Int,
    onClick: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(shape)
            // 供应商筛选是底部浮层，选项块属于浮层内的元素。
            .background(colors.overlay)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.actionFill else colors.line,
                shape = shape,
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .testTag("provider_filter_item_all")
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.GridView,
            contentDescription = null,
            tint = colors.ink,
            modifier = Modifier.size(24.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "全部供应商",
                style = MyTokenType.label,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
            )
            Text(
                text = "$count 个凭证",
                modifier = Modifier.padding(top = 2.dp),
                style = MyTokenType.caption,
                color = colors.muted,
            )
        }
        if (selected) {
            SelectedCheck()
        }
    }
}

@Composable
private fun ProviderSheetTile(
    provider: ProviderId,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .heightIn(min = 88.dp)
            .clip(shape)
            .background(colors.overlay)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.actionFill else colors.line,
                shape = shape,
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                this.selected = selected
                contentDescription = "${ProviderCatalog.displayName(provider)}，$count 个凭证"
            }
            .testTag("provider_filter_item_${provider.rawValue}")
            .padding(12.dp),
    ) {
        Column {
            ProviderLogoPlate(
                painter = painterResource(ProviderCatalog.logoRes(provider)),
                contentDescription = null,
                size = 26.dp,
                shape = RoundedCornerShape(7.dp),
                contentPadding = 3.dp,
            )
            Text(
                text = ProviderCatalog.displayName(provider),
                modifier = Modifier.padding(top = 6.dp),
                style = MyTokenType.label,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 1,
            )
            Text(
                text = "$count 个凭证",
                modifier = Modifier.padding(top = 2.dp),
                style = MyTokenType.caption,
                color = colors.muted,
                maxLines = 1,
            )
        }
        if (selected) {
            SelectedCheck(modifier = Modifier.align(Alignment.TopEnd))
        }
    }
}

@Composable
private fun SelectedCheck(modifier: Modifier = Modifier) {
    Icon(
        imageVector = Icons.Filled.Check,
        contentDescription = null,
        tint = MyTokenThemeTokens.colors.actionText,
        modifier = modifier.size(14.dp),
    )
}

/** 密度切换在手机/横屏报告右侧是横条，在大屏报告右上角默认竖排。 */
internal enum class DensitySwitchOrientation { Horizontal, Vertical }

/** 三段式密度切换：极简、简洁、完整（极简最左），沿用 32dp 轨道 + 34×28dp 按钮。 */
private object DensitySwitchSpec {
    val trackWidth = WideHomeSpec.densitySwitchWidth
    val trackHeight = WideHomeSpec.densitySwitchHeight
    val verticalTrackWidth = 32.dp
    val verticalTrackHeight = 110.dp
    val trackRadius = 16.dp
    val padding = 2.dp
    val gap = 2.dp
    val itemWidth = 34.dp
    val itemHeight = 28.dp
    val verticalItemWidth = 28.dp
    val verticalItemHeight = 34.dp
    val itemRadius = 14.dp
    val iconSize = 13.dp
}

private data class DensityOption(
    val density: UsageCardDensity,
    val testTag: String,
    val label: String,
)

/** 顺序按 macOS v3：极简、简洁、完整。 */
private val DensityOptions = listOf(
    DensityOption(UsageCardDensity.MINIMAL, "usage_density_option_minimal", "极简模式"),
    DensityOption(UsageCardDensity.COMPACT, "usage_density_option_compact", "简洁模式"),
    DensityOption(UsageCardDensity.FULL, "usage_density_option_full", "完整模式"),
)

@Composable
internal fun DensityModeSwitch(
    density: UsageCardDensity,
    onSelect: (UsageCardDensity) -> Unit,
    progress: () -> Float,
    modifier: Modifier = Modifier,
    orientation: DensitySwitchOrientation = DensitySwitchOrientation.Horizontal,
    trackTestTag: String = "usage_density_toggle",
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    val vertical = orientation == DensitySwitchOrientation.Vertical
    val trackWidth = if (vertical) {
        DensitySwitchSpec.verticalTrackWidth
    } else {
        DensitySwitchSpec.trackWidth
    }
    val trackHeight = if (vertical) {
        DensitySwitchSpec.verticalTrackHeight
    } else {
        DensitySwitchSpec.trackHeight
    }
    val itemWidth = if (vertical) {
        DensitySwitchSpec.verticalItemWidth
    } else {
        DensitySwitchSpec.itemWidth
    }
    val itemHeight = if (vertical) {
        DensitySwitchSpec.verticalItemHeight
    } else {
        DensitySwitchSpec.itemHeight
    }
    val itemTravelPx = with(LocalDensity.current) {
        val travel = if (vertical) {
            DensitySwitchSpec.verticalItemHeight + DensitySwitchSpec.gap
        } else {
            DensitySwitchSpec.itemWidth + DensitySwitchSpec.gap
        }
        travel.toPx()
    }
    // 选中块取当前主题的「刻度色」：与卡片仪表未点亮刻度同源，
    // 刻度改主题色后切换器自动跟随，不再单独维护正绿/琥珀方案。
    val selectedFill = themeGaugeTickColor()
    fun contrastRatio(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }
    // 从现有墨色 token 里挑对比度最高的一档，保持深浅主题都可读，不引入内联颜色。
    val selectedInk = listOf(colors.ink, palette.accentInk, colors.surface)
        .maxBy { contrastRatio(it, selectedFill) }
    Box(
        modifier = modifier
            .width(trackWidth)
            .height(trackHeight)
            .clip(RoundedCornerShape(DensitySwitchSpec.trackRadius))
            // 轨道用卡片 surface：浅色白底、深色卡片深色，和页面协调。
            .background(colors.surface)
            .testTag(trackTestTag),
    ) {
        Box(
            modifier = Modifier
                .padding(DensitySwitchSpec.padding)
                .width(itemWidth)
                .height(itemHeight)
                // 只用 draw 阶段位移，拖动分页时不会整块重新布局而闪动。
                .graphicsLayer {
                    val p = progress().coerceIn(0f, (DensityOptions.size - 1).toFloat())
                    if (vertical) translationY = itemTravelPx * p else translationX = itemTravelPx * p
                }
                .clip(RoundedCornerShape(DensitySwitchSpec.itemRadius))
                // 选中块使用报告正常刻度的主题色，图标按底色明暗自动取黑/白。
                .background(selectedFill)
                .testTag("usage_density_thumb"),
        )
        if (vertical) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(DensitySwitchSpec.padding)
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(DensitySwitchSpec.gap),
            ) {
                DensityOptions.forEach { option ->
                    val selected = density == option.density
                    DensityIconOption(
                        density = option.density,
                        selected = selected,
                        selectedInk = selectedInk,
                        testTag = option.testTag,
                        label = option.label,
                        onClick = { if (!selected) onSelect(option.density) },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(DensitySwitchSpec.padding)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(DensitySwitchSpec.gap),
            ) {
                DensityOptions.forEach { option ->
                    val selected = density == option.density
                    DensityIconOption(
                        density = option.density,
                        selected = selected,
                        selectedInk = selectedInk,
                        testTag = option.testTag,
                        label = option.label,
                        onClick = { if (!selected) onSelect(option.density) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun DensityIconOption(
    density: UsageCardDensity,
    selected: Boolean,
    selectedInk: Color,
    testTag: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    Box(
        modifier = modifier
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics {
                contentDescription = label
                stateDescription = if (selected) "已选" else "未选"
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        // 分页过程中滑块已跟手；图标直接使用当前选中态，禁止加载动画。
        DensityGlyph(
            density = density,
            tint = if (selected) selectedInk else colors.muted,
            emphasized = selected,
        )
    }
}

/**
 * SF Symbol 风格的密度图标：极简为压扁的单行矩形，简洁为 `app.grid.2x2`，
 * 完整为 `rectangle.grid.1x2`。统一 24×24 几何缩放到 13dp；选中时线宽略增。
 */
@Composable
private fun DensityGlyph(
    density: UsageCardDensity,
    tint: Color,
    emphasized: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(DensitySwitchSpec.iconSize)) {
        val scale = size.width / 24f
        val stroke = Stroke(width = (if (emphasized) 1.9f else 1.7f) * scale)
        val radius = CornerRadius(2.2f * scale)
        when (density) {
            UsageCardDensity.MINIMAL -> {
                // 极简：垂直压扁的单行矩形 + 中心分隔，呼应单行卡。
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(3.5f * scale, 7.5f * scale),
                    size = Size(17f * scale, 9f * scale),
                    cornerRadius = CornerRadius(2.2f * scale),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(6f * scale, 12f * scale),
                    end = Offset(18f * scale, 12f * scale),
                    strokeWidth = stroke.width,
                )
            }

            UsageCardDensity.COMPACT -> {
                val cell = 7.2f * scale
                listOf(3.5f, 13.3f).forEach { x ->
                    listOf(3.5f, 13.3f).forEach { y ->
                        drawRoundRect(
                            color = tint,
                            topLeft = Offset(x * scale, y * scale),
                            size = Size(cell, cell),
                            cornerRadius = radius,
                            style = stroke,
                        )
                    }
                }
            }

            UsageCardDensity.FULL -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(3.5f * scale, 3.5f * scale),
                    size = Size(17f * scale, 17f * scale),
                    cornerRadius = CornerRadius(2.6f * scale),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(3.5f * scale, 12f * scale),
                    end = Offset(20.5f * scale, 12f * scale),
                    strokeWidth = stroke.width,
                )
            }
        }
    }
}
