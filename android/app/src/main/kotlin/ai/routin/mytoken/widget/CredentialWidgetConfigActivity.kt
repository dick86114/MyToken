package ai.routin.mytoken.widget

import ai.routin.mytoken.MyTokenApplication
import ai.routin.mytoken.core.ui.MyTokenButton
import ai.routin.mytoken.core.ui.MyTokenButtonTone
import ai.routin.mytoken.core.ui.MyTokenRadius
import ai.routin.mytoken.core.ui.MyTokenSection
import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.feature.home.ProviderCatalog
import ai.routin.mytoken.feature.settings.DisplaySettings
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 组件配置页：
 * - `exported=true` + `APPWIDGET_CONFIGURE`（第三方启动器可拉起）；
 * - DayNight 窗口主题；取消结果也携带 `EXTRA_APPWIDGET_ID`；
 * - 预览与真实组件共用 [WidgetRenderer]；无固定尺寸选项（自动随桌面）；
 * - 保存立即落盘 + 直接重绘 + 入队刷新 + 同步自动刷新调度。
 */
class CredentialWidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        // 取消（含返回键）也带 EXTRA_APPWIDGET_ID 返回。
        setResult(
            Activity.RESULT_CANCELED,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
        )
        // 只接受系统/桌面发出的配置动作，避免被任意显式启动改写其他组件配置。
        if (intent?.action != AppWidgetManager.ACTION_APPWIDGET_CONFIGURE) {
            finish()
            return
        }
        // 只配置本应用已绑定的组件：未绑定/伪造 id（widgetInfo == null）、其他包 Provider、
        // 或不属于本应用两个 Provider 之一的 id 全部拒绝，避免导出 Activity 被任意拉起产生孤儿配置。
        val widgetInfo = runCatching {
            AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)
        }.getOrNull()
        if (!isOwnedWidgetProvider(packageName, widgetInfo?.provider)) {
            finish()
            return
        }

        val graph = (application as MyTokenApplication).graph
        val store = WidgetConfigStore(this)
        val kind = WidgetUpdateDispatcher.resolveKind(this, appWidgetId)
        val initialConfig = store.load(appWidgetId, kind)
        val initialTier = resolveInitialTier(appWidgetId, kind)
        val saveUseCase = WidgetConfigurationSaveUseCase(
            save = store::save,
            markRefreshing = { WidgetSnapshotStore(this).markRefreshing(true) },
            redrawWidget = { id -> WidgetUpdateDispatcher.updateWidget(this, id, kind) },
            enqueueRefresh = { id -> WidgetRefresher.enqueue(this, id) },
            syncAutoRefresh = { WidgetRefreshScheduler.sync(this) },
            log = ::logWidgetConfigSaved,
        )

        setContent {
            val displaySettings by graph.displaySettingsStore.settings
                .collectAsState(initial = DisplaySettings())
            val systemDark = isSystemInDarkTheme()
            val credentials by remember { graph.credentialRepository.observeCredentials() }
                .collectAsState(initial = emptyList())
            var snapshot by remember { mutableStateOf(WidgetSnapshotStore(this).read()) }
            LaunchedEffect(credentials) {
                runCatching { WidgetSnapshotWriter.syncFromGraph(this@CredentialWidgetConfigActivity) }
                snapshot = WidgetSnapshotStore(this@CredentialWidgetConfigActivity).read()
            }
            MyTokenTheme(darkTheme = systemDark, themeFamily = displaySettings.themeFamily) {
                WidgetConfigurationScreen(
                    appWidgetId = appWidgetId,
                    kind = kind,
                    initialConfig = initialConfig,
                    credentials = credentials.filter(Credential::isEnabled),
                    snapshot = snapshot,
                    themeFamily = displaySettings.themeFamily,
                    systemDark = systemDark,
                    initialTier = initialTier,
                    onSave = { config ->
                        saveUseCase.apply(appWidgetId, config)
                        (application as MyTokenApplication).appScope.launch {
                            runCatching {
                                WidgetSnapshotWriter.syncFromGraph(this@CredentialWidgetConfigActivity)
                            }
                            runCatching {
                                WidgetUpdateDispatcher.updateWidget(
                                    this@CredentialWidgetConfigActivity,
                                    appWidgetId,
                                    kind,
                                )
                            }
                        }
                        setResult(
                            Activity.RESULT_OK,
                            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
                        )
                        finish()
                    },
                )
            }
        }
    }

    private fun resolveInitialTier(appWidgetId: Int, kind: WidgetKind): WidgetTier = runCatching {
        val options = AppWidgetManager.getInstance(this).getAppWidgetOptions(appWidgetId)
        val sizes = WidgetOptionsPolicy.sizesFor(
            options = options,
            apiLevel = Build.VERSION.SDK_INT,
            orientation = resources.configuration.orientation,
        )
        if (sizes.isNotEmpty()) {
            WidgetSizePolicy.tierFor(
                widthDp = sizes.first().first.roundToInt(),
                heightDp = sizes.first().second.roundToInt(),
                kind = kind,
            )
        } else {
            WidgetSizePolicy.defaultTier(kind)
        }
    }.getOrDefault(WidgetSizePolicy.defaultTier(kind))
}

@Composable
internal fun WidgetConfigurationScreen(
    appWidgetId: Int,
    kind: WidgetKind,
    initialConfig: WidgetConfig,
    credentials: List<Credential>,
    snapshot: WidgetSnapshot,
    themeFamily: MyTokenThemeFamily,
    systemDark: Boolean,
    initialTier: WidgetTier,
    onSave: (WidgetConfig) -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    var selectedCredentialId by remember { mutableStateOf(initialConfig.credentialId) }
    var overviewSource by remember { mutableStateOf(initialConfig.overviewSource) }
    var overviewIds by remember { mutableStateOf(initialConfig.limitedOverviewCredentialIds) }
    var overviewSortMode by remember { mutableStateOf(initialConfig.overviewSortMode) }
    var overviewOrder by remember { mutableStateOf(initialConfig.overviewOrder) }
    var themeMode by remember { mutableStateOf(initialConfig.themeMode) }
    var autoRefreshInterval by remember { mutableStateOf(initialConfig.autoRefreshInterval) }

    val previewConfig = initialConfig.copy(
        kind = kind,
        credentialId = selectedCredentialId,
        overviewCredentialIds = overviewIds,
        overviewSource = overviewSource,
        overviewSortMode = overviewSortMode,
        overviewOrder = overviewOrder,
        themeMode = themeMode,
        autoRefreshInterval = autoRefreshInterval,
    )
    val uiState = resolveConfigurationUiState(
        config = previewConfig,
        credentials = credentials,
        previewTier = initialTier,
    )
    val previewTheme = remember(themeFamily, themeMode, systemDark) {
        WidgetThemeResolver.resolve(
            themeFamily = themeFamily,
            widgetThemeMode = themeMode,
            systemDark = systemDark,
        )
    }
    val selectedInOverview = overviewIds.filter { id -> credentials.any { it.id == id } }
    val canSave = kind == WidgetKind.Overview || selectedCredentialId != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (kind == WidgetKind.Overview) "MyToken 总览组件" else "MyToken 凭证组件",
                        style = MyTokenType.title,
                        fontWeight = FontWeight.Bold,
                        color = colors.ink,
                    )
                    Text(
                        text = "主题家族跟随应用设置；外观默认跟随手机深浅模式；组件尺寸随桌面自动适配。",
                        style = MyTokenType.caption,
                        color = colors.muted,
                    )
                }
            }

            item {
                MyTokenSection(title = "实时预览") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(MyTokenRadius.card))
                            .background(colors.canvas)
                            .padding(14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        WidgetRemotePreview(
                            appWidgetId = appWidgetId,
                            kind = kind,
                            tier = uiState.previewTier,
                            config = previewConfig,
                            snapshot = snapshot,
                            theme = previewTheme,
                            modifier = Modifier.fillMaxWidth(0.9f),
                        )
                    }
                    Text(
                        text = "当前约 ${uiState.previewTier.displayName()}（预览与桌面组件使用同一套渲染器）；" +
                            "拖拽拉伸后自动切换 Micro / Strip / Card / Grid 4×2 / Grid 4×4。",
                        style = MyTokenType.caption,
                        color = colors.muted,
                    )
                }
            }

            item {
                MyTokenSection(title = "外观") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WidgetThemeMode.entries.forEach { mode ->
                            SelectionChip(
                                label = mode.displayName(),
                                selected = themeMode == mode,
                                onClick = { themeMode = mode },
                            )
                        }
                    }
                    Text(
                        text = "主题配色跟随应用设置：${themeFamily.displayName}；「跟随应用」按手机系统深浅模式实时切换。",
                        style = MyTokenType.caption,
                        color = colors.muted,
                    )
                }
            }

            item {
                MyTokenSection(title = "自动刷新") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WidgetAutoRefreshInterval.entries.forEach { interval ->
                            SelectionChip(
                                label = interval.displayName(),
                                selected = autoRefreshInterval == interval,
                                onClick = { autoRefreshInterval = interval },
                            )
                        }
                    }
                    Text(
                        text = "系统后台最短约 15 分钟一次；省电模式或厂商策略可能延迟。",
                        style = MyTokenType.caption,
                        color = colors.muted,
                    )
                }
            }

            if (kind == WidgetKind.Credential) {
                item {
                    MyTokenSection(title = "凭证（按供应商分组）") {
                        if (uiState.credentialGroups.isEmpty()) {
                            Text(
                                text = "打开应用添加凭证",
                                style = MyTokenType.body,
                                color = colors.muted,
                            )
                        } else {
                            uiState.credentialGroups.forEach { group ->
                                ProviderGroupHeader(group)
                                group.credentials.forEach { credential ->
                                    CredentialChoiceRow(
                                        name = credential.name,
                                        selected = credential.id == selectedCredentialId,
                                        enabled = true,
                                        onClick = { selectedCredentialId = credential.id },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                item {
                    MyTokenSection(title = "展示范围") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            WidgetOverviewSource.entries.forEach { source ->
                                SelectionChip(
                                    label = if (source == WidgetOverviewSource.AllEnabled) "全部启用" else "手动选择",
                                    selected = overviewSource == source,
                                    onClick = { overviewSource = source },
                                )
                            }
                        }
                        Text(
                            text = if (overviewSource == WidgetOverviewSource.AllEnabled) {
                                "将展示全部已启用凭证（${uiState.overviewCredentials.size} 个），全部展示、不截断。"
                            } else {
                                "已选 ${selectedInOverview.size} / ${WidgetConfig.MAX_OVERVIEW_CREDENTIALS}"
                            },
                            style = MyTokenType.caption,
                            color = colors.muted,
                        )
                    }
                }
                if (overviewSource == WidgetOverviewSource.Manual) {
                    item {
                        MyTokenSection(title = "选择凭证（最多 ${WidgetConfig.MAX_OVERVIEW_CREDENTIALS} 个）") {
                            if (uiState.credentialGroups.isEmpty()) {
                                Text(
                                    text = "打开应用添加凭证",
                                    style = MyTokenType.body,
                                    color = colors.muted,
                                )
                            } else {
                                uiState.credentialGroups.forEach { group ->
                                    ProviderGroupHeader(group)
                                    group.credentials.forEach { credential ->
                                        val selected = credential.id in overviewIds
                                        val canSelectMore = selected ||
                                            selectedInOverview.size < WidgetConfig.MAX_OVERVIEW_CREDENTIALS
                                        CredentialChoiceRow(
                                            name = credential.name,
                                            selected = selected,
                                            enabled = canSelectMore,
                                            onClick = {
                                                overviewIds = if (selected) {
                                                    overviewIds - credential.id
                                                } else if (selectedInOverview.size < WidgetConfig.MAX_OVERVIEW_CREDENTIALS) {
                                                    overviewIds + credential.id
                                                } else {
                                                    overviewIds
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    val displayedIds = uiState.overviewCredentials.map { it.id }
                    val orderNow = OverviewSortUi.displayedOrder(displayedIds, overviewOrder)
                    val byId = uiState.overviewCredentials.associateBy { it.id }
                    MyTokenSection(title = "排序") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            WidgetOverviewSortMode.entries.forEach { mode ->
                                SelectionChip(
                                    label = if (mode == WidgetOverviewSortMode.Auto) "自动（风险优先）" else "手动顺序",
                                    selected = overviewSortMode == mode,
                                    onClick = {
                                        overviewSortMode = mode
                                        if (mode == WidgetOverviewSortMode.Manual && overviewOrder.isEmpty()) {
                                            overviewOrder = displayedIds
                                        }
                                    },
                                )
                            }
                        }
                        Text(
                            text = if (overviewSortMode == WidgetOverviewSortMode.Auto) {
                                "按风险优先自动排序（严重 → 警告 → 正常）。"
                            } else {
                                "按下方顺序展示；新增凭证排在末尾。手动顺序在配置页调整，保存后生效。"
                            },
                            style = MyTokenType.caption,
                            color = colors.muted,
                        )
                        if (overviewSortMode == WidgetOverviewSortMode.Manual) {
                            if (orderNow.isEmpty()) {
                                Text(
                                    text = "暂无可排序的凭证",
                                    style = MyTokenType.body,
                                    color = colors.muted,
                                )
                            } else {
                                orderNow.forEachIndexed { index, id ->
                                    val credential = byId[id] ?: return@forEachIndexed
                                    OverviewSortRow(
                                        name = credential.name,
                                        canMoveUp = index > 0,
                                        canMoveDown = index < orderNow.size - 1,
                                        onMoveUp = {
                                            overviewOrder = OverviewSortUi.move(displayedIds, orderNow, id, -1)
                                        },
                                        onMoveDown = {
                                            overviewOrder = OverviewSortUi.move(displayedIds, orderNow, id, +1)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.canvas)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            MyTokenButton(
                text = "保存",
                onClick = {
                    onSave(
                        initialConfig.copy(
                            kind = kind,
                            credentialId = if (kind == WidgetKind.Credential) {
                                selectedCredentialId
                            } else {
                                initialConfig.credentialId
                            },
                            overviewCredentialIds = if (kind == WidgetKind.Overview) {
                                WidgetConfig(
                                    kind = kind,
                                    overviewCredentialIds = overviewIds,
                                ).limitedOverviewCredentialIds
                            } else {
                                initialConfig.overviewCredentialIds
                            },
                            overviewSource = if (kind == WidgetKind.Overview) {
                                overviewSource
                            } else {
                                initialConfig.overviewSource
                            },
                            overviewSortMode = if (kind == WidgetKind.Overview) {
                                overviewSortMode
                            } else {
                                initialConfig.overviewSortMode
                            },
                            overviewOrder = if (kind == WidgetKind.Overview) {
                                val displayedIds = uiState.overviewCredentials.map { it.id }
                                if (overviewSortMode == WidgetOverviewSortMode.Manual) {
                                    OverviewSortUi.normalizeOrder(displayedIds, overviewOrder)
                                } else {
                                    // 自动模式仍保留已保存的手动顺序（用户切回手动时继续可用），只清理已不存在的凭证。
                                    overviewOrder.filter { id -> credentials.any { it.id == id } }.distinct()
                                }
                            } else {
                                initialConfig.overviewOrder
                            },
                            themeMode = themeMode,
                            autoRefreshInterval = autoRefreshInterval,
                        )
                    )
                },
                tone = MyTokenButtonTone.Primary,
                enabled = canSave,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun WidgetRemotePreview(
    appWidgetId: Int,
    kind: WidgetKind,
    tier: WidgetTier,
    config: WidgetConfig,
    snapshot: WidgetSnapshot,
    theme: WidgetVisualTheme,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val fontScale = context.resources.configuration.fontScale
    val bitmap = remember(appWidgetId, kind, tier, config, snapshot, theme, fontScale) {
        runCatching {
            WidgetPreviewBitmapRenderer.render(
                context = context,
                appWidgetId = appWidgetId,
                kind = kind,
                tier = tier,
                config = config,
                snapshot = snapshot,
                theme = theme,
                fontScale = fontScale,
            )
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "组件实时预览",
            contentScale = ContentScale.Fit,
            modifier = modifier.aspectRatio(
                tier.designWidthDp.toFloat() / tier.designHeightDp.toFloat(),
            ),
        )
    } else {
        Text(
            text = "预览暂不可用",
            style = MyTokenType.caption,
            color = MyTokenThemeTokens.colors.muted,
            modifier = modifier,
        )
    }
}

@Composable
private fun SelectionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    val shape = RoundedCornerShape(MyTokenRadius.inner)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) palette.accent.copy(alpha = 0.18f) else colors.surface)
            .border(1.dp, if (selected) palette.accent else colors.line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MyTokenType.caption,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) palette.accentText else colors.ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun ProviderGroupHeader(group: ProviderCredentialGroup) {
    val colors = MyTokenThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surface)
                .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
                .padding(3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(ProviderCatalog.logoRes(group.providerId)),
                contentDescription = group.providerName,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(
            text = group.providerName,
            style = MyTokenType.caption,
            fontWeight = FontWeight.SemiBold,
            color = colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OverviewSortRow(
    name: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    val shape = RoundedCornerShape(MyTokenRadius.inner)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.subtle)
            .border(1.dp, colors.line, shape)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            modifier = Modifier.weight(1f),
            style = MyTokenType.listTitle,
            fontWeight = FontWeight.SemiBold,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        SortArrowButton(
            up = true,
            enabled = canMoveUp,
            onClick = onMoveUp,
            contentDescription = "上移 $name",
        )
        SortArrowButton(
            up = false,
            enabled = canMoveDown,
            onClick = onMoveDown,
            contentDescription = "下移 $name",
        )
    }
}

@Composable
private fun SortArrowButton(
    up: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    val shape = RoundedCornerShape(MyTokenRadius.inner)
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.line, shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (up) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
            contentDescription = contentDescription,
            tint = if (enabled) palette.accentText else colors.muted.copy(alpha = 0.35f),
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun CredentialChoiceRow(
    name: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    val shape = RoundedCornerShape(MyTokenRadius.inner)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) palette.accent.copy(alpha = 0.14f) else colors.subtle)
            .border(1.dp, if (selected) palette.accent else colors.line, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            modifier = Modifier.weight(1f),
            style = MyTokenType.listTitle,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) colors.ink else colors.muted.copy(alpha = 0.6f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "已选",
                tint = palette.accentText,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun WidgetThemeMode.displayName(): String = when (this) {
    WidgetThemeMode.FollowApp -> "跟随系统"
    WidgetThemeMode.Light -> "浅色"
    WidgetThemeMode.Dark -> "深色"
}

private fun WidgetAutoRefreshInterval.displayName(): String = when (this) {
    WidgetAutoRefreshInterval.Off -> "关闭"
    WidgetAutoRefreshInterval.Min15 -> "15 分钟"
    WidgetAutoRefreshInterval.Min30 -> "30 分钟"
    WidgetAutoRefreshInterval.Min60 -> "1 小时"
}

private fun WidgetTier.displayName(): String = when (this) {
    WidgetTier.Micro -> "Micro 1×1"
    WidgetTier.Strip -> "Strip 4×1"
    WidgetTier.Card -> "Card 2×2"
    WidgetTier.Grid2 -> "Grid 4×2"
    WidgetTier.Grid4 -> "Grid 4×4"
}

/** 配置页只接受本应用两个小组件 Provider 绑定的 appWidgetId（与 resolveKind 一致）。 */
internal fun isOwnedWidgetProvider(
    packageName: String,
    provider: android.content.ComponentName?,
): Boolean =
    provider != null &&
        provider.packageName == packageName &&
        (provider.className.endsWith("CredentialWidgetProvider") ||
            provider.className.endsWith("OverviewWidgetProvider"))
