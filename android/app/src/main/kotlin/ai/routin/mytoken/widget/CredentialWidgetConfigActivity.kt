package ai.routin.mytoken.widget

import ai.routin.mytoken.MyTokenApplication
import ai.routin.mytoken.core.ui.MyTokenButton
import ai.routin.mytoken.core.ui.MyTokenButtonTone
import ai.routin.mytoken.core.ui.MyTokenRadius
import ai.routin.mytoken.core.ui.MyTokenSection
import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenThemes
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.feature.home.ProviderCatalog
import ai.routin.mytoken.feature.settings.AppThemeMode
import ai.routin.mytoken.feature.settings.DisplaySettings
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import java.util.UUID
import kotlinx.coroutines.launch

class CredentialWidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(Activity.RESULT_CANCELED)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val graph = (application as MyTokenApplication).graph
        val store = WidgetConfigStore(this)
        val widgetInfo = AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)
        val kind = if (
            widgetInfo?.provider?.className?.endsWith("OverviewWidgetProvider") == true
        ) {
            WidgetKind.Overview
        } else {
            WidgetKind.Credential
        }
        val initialConfig = store.load(appWidgetId, kind)
        val initialSize = runCatching {
            val options = AppWidgetManager.getInstance(this).getAppWidgetOptions(appWidgetId)
            val widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            val heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            WidgetSizeResolver.resolve(
                sizePreference = WidgetSizePreference.Auto,
                widthDp = widthDp,
                heightDp = heightDp,
            )
        }.getOrDefault(WidgetSizeKind.Standard)

        setContent {
            val displaySettings by graph.displaySettingsStore.settings
                .collectAsState(initial = DisplaySettings())
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (displaySettings.themeMode) {
                AppThemeMode.SYSTEM -> systemDark
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }
            val credentials by remember { graph.credentialRepository.observeCredentials() }
                .collectAsState(initial = emptyList())
            val saveUseCase = remember(kind, appWidgetId) {
                WidgetConfigurationSaveUseCase(
                    save = store::save,
                    enqueueRefresh = {
                        WidgetRefresher.enqueue(this@CredentialWidgetConfigActivity)
                    },
                    redrawWidget = { widgetId ->
                        val widget: GlanceAppWidget = when (kind) {
                            WidgetKind.Credential -> CredentialGlanceWidget()
                            WidgetKind.Overview -> OverviewGlanceWidget()
                        }
                        widget.update(
                            this@CredentialWidgetConfigActivity,
                            GlanceAppWidgetManager(this@CredentialWidgetConfigActivity)
                                .getGlanceIdBy(widgetId),
                        )
                    },
                    syncAutoRefresh = {
                        WidgetAutoRefreshScheduler.sync(this@CredentialWidgetConfigActivity)
                    },
                )
            }

            MyTokenTheme(darkTheme = darkTheme, themeFamily = displaySettings.themeFamily) {
                WidgetConfigurationScreen(
                    kind = kind,
                    initialConfig = initialConfig,
                    credentials = credentials.filter(Credential::isEnabled),
                    appThemeMode = displaySettings.themeMode,
                    themeFamily = displaySettings.themeFamily,
                    systemDark = systemDark,
                    initialSize = initialSize,
                    onSave = { config ->
                        // 先落盘、入队刷新与同步自动刷新调度，然后立刻返回桌面；直接重绘放到
                        // 应用级作用域，这样即使 Glance 合成较慢也不会卡住保存按钮。
                        saveUseCase.apply(appWidgetId, config)
                        (application as MyTokenApplication).appScope.launch {
                            saveUseCase.redraw(appWidgetId)
                            // 首次添加时启动器可能还没登记组件 id，稍后补一次重绘，
                            // 避免离线情况下只有刷新任务而组件保持空白。
                            kotlinx.coroutines.delay(1_200)
                            saveUseCase.redraw(appWidgetId)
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

    companion object {
        const val ACTION_EDIT_WIDGET = "ai.routin.mytoken.action.EDIT_WIDGET_CREDENTIAL"
    }
}

@Composable
private fun WidgetConfigurationScreen(
    kind: WidgetKind,
    initialConfig: WidgetConfig,
    credentials: List<Credential>,
    appThemeMode: AppThemeMode,
    themeFamily: MyTokenThemeFamily,
    systemDark: Boolean,
    initialSize: WidgetSizeKind,
    onSave: (WidgetConfig) -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val context = LocalContext.current
    val graph = (context.applicationContext as MyTokenApplication).graph
    var snapshots by remember { mutableStateOf<Map<UUID, UsageSnapshot?>>(emptyMap()) }
    LaunchedEffect(credentials) {
        snapshots = loadWidgetConfigurationSnapshots(
            credentialIds = credentials.map { it.id },
            stateSnapshot = { id -> graph.refreshUseCase.states.value[id]?.snapshot },
            cachedSnapshot = { id -> graph.credentialRepository.cachedSnapshot(id) },
        )
    }
    var selectedCredentialId by remember { mutableStateOf(initialConfig.credentialId) }
    var overviewSource by remember { mutableStateOf(initialConfig.overviewSource) }
    var overviewIds by remember { mutableStateOf(initialConfig.limitedOverviewCredentialIds) }
    var themeMode by remember { mutableStateOf(initialConfig.themeMode) }
    var autoRefreshInterval by remember { mutableStateOf(initialConfig.autoRefreshInterval) }
    var sizePreference by remember { mutableStateOf(initialConfig.sizePreference) }

    val previewConfig = initialConfig.copy(
        kind = kind,
        credentialId = selectedCredentialId,
        overviewCredentialIds = overviewIds,
        overviewSource = overviewSource,
        themeMode = themeMode,
        autoRefreshInterval = autoRefreshInterval,
        sizePreference = sizePreference,
    )
    val uiState = resolveConfigurationUiState(
        config = previewConfig,
        credentials = credentials,
        snapshots = snapshots,
        size = initialSize,
    )
    val widgetTheme = remember(themeFamily, appThemeMode, themeMode, systemDark) {
        WidgetThemeResolver.resolve(
            appThemeMode = appThemeMode,
            widgetThemeMode = themeMode,
            themeFamily = themeFamily,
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
                        text = "主题跟随应用；组件尺寸可自动随桌面，或固定按某一档排版。",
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
                        WidgetPreviewCard(
                            kind = kind,
                            presentation = uiState.preview,
                            size = uiState.previewSize,
                            theme = widgetTheme,
                            modifier = Modifier.fillMaxWidth(0.92f),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "组件尺寸",
                                style = MyTokenType.caption,
                                color = colors.muted,
                            )
                            SelectionChip(
                                label = WidgetSizePreference.Auto.displayName(),
                                selected = sizePreference == WidgetSizePreference.Auto,
                                onClick = { sizePreference = WidgetSizePreference.Auto },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            WidgetSizeKind.entries.forEach { size ->
                                SelectionChip(
                                    label = size.displayName(),
                                    selected = sizePreference.toSizeKind() == size,
                                    onClick = { sizePreference = size.sizePreference() },
                                )
                            }
                        }
                        Text(
                            text = "「自动」随桌面拉伸切换排版；指定尺寸作为上限，桌面缩小时自动降级。",
                            style = MyTokenType.caption,
                            color = colors.muted,
                        )
                    }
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
                        text = "主题配色跟随应用设置：${themeFamily.displayName}",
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
                                    val selected = credential.id == selectedCredentialId
                                    CredentialChoiceRow(
                                        name = credential.name,
                                        selected = selected,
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
                                "将展示全部已启用凭证（${uiState.overviewCredentials.size} 个），超出尺寸容量时按风险优先显示。"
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
                            themeMode = themeMode,
                            autoRefreshInterval = autoRefreshInterval,
                            sizePreference = sizePreference,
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
    WidgetThemeMode.FollowApp -> "跟随应用"
    WidgetThemeMode.Light -> "浅色"
    WidgetThemeMode.Dark -> "深色"
}

private fun WidgetAutoRefreshInterval.displayName(): String = when (this) {
    WidgetAutoRefreshInterval.Off -> "关闭"
    WidgetAutoRefreshInterval.Min15 -> "15 分钟"
    WidgetAutoRefreshInterval.Min30 -> "30 分钟"
    WidgetAutoRefreshInterval.Min60 -> "1 小时"
}

private fun WidgetSizePreference.displayName(): String = when (this) {
    WidgetSizePreference.Auto -> "自动（随桌面）"
    WidgetSizePreference.Compact -> WidgetSizeKind.Compact.displayName()
    WidgetSizePreference.Wide -> WidgetSizeKind.Wide.displayName()
    WidgetSizePreference.Standard -> WidgetSizeKind.Standard.displayName()
    WidgetSizePreference.Expanded -> WidgetSizeKind.Expanded.displayName()
}

private fun WidgetSizeKind.sizePreference(): WidgetSizePreference = when (this) {
    WidgetSizeKind.Compact -> WidgetSizePreference.Compact
    WidgetSizeKind.Wide -> WidgetSizePreference.Wide
    WidgetSizeKind.Standard -> WidgetSizePreference.Standard
    WidgetSizeKind.Expanded -> WidgetSizePreference.Expanded
}

private fun WidgetSizeKind.displayName(): String = when (this) {
    WidgetSizeKind.Compact -> "1x1"
    WidgetSizeKind.Wide -> "横条"
    WidgetSizeKind.Standard -> "2x2"
    WidgetSizeKind.Expanded -> "大尺寸"
}
