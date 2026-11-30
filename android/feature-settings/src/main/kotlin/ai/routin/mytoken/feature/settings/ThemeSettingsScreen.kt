package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenDecoration
import ai.routin.mytoken.core.ui.MyTokenDecorationPreview
import ai.routin.mytoken.core.ui.MyTokenRadius
import ai.routin.mytoken.core.ui.MyTokenSection
import ai.routin.mytoken.core.ui.MyTokenSize
import ai.routin.mytoken.core.ui.MyTokenSpacing
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.core.ui.MyTokenThemePalette
import ai.routin.mytoken.core.ui.MyTokenThemePreviewColors
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenThemes
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.isMyTokenDarkTheme
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 设置抽屉/面板内的「主题设置」下级页：外观模式、六套主题配色、五种报告装饰
 * 和三套应用图标。它不单独占满窗口，切换内容后仍在原设置面板内，返回即回到
 * 设置主列表。选中即写入 DataStore 并由 MainActivity 重新提供 CompositionLocal。
 */
@Composable
internal fun ThemeSettingsPane(
    display: DisplaySettings,
    drawerMode: Boolean,
    onBack: () -> Unit,
    onClose: (() -> Unit)?,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onThemeFamilyChange: (MyTokenThemeFamily) -> Unit,
    onDecorationChange: (MyTokenDecoration) -> Unit,
    onAppIconChange: (AppIconVariant) -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(if (drawerMode) Modifier.navigationBarsPadding() else Modifier),
    ) {
        // 返回入口固定在顶部，滚动配色/装饰列表时仍然可见。
        ThemeSettingsHeader(
            drawerMode = drawerMode,
            onBack = onBack,
            onClose = onClose,
            modifier = Modifier.padding(top = 12.dp),
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("theme_settings_list"),
            contentPadding = PaddingValues(
                top = 8.dp,
                bottom = if (drawerMode) 24.dp else 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(MyTokenSpacing.settingsSectionCompact),
        ) {
        item(key = "appearance") {
            MyTokenSection(
                title = "外观",
                modifier = Modifier.testTag("theme_settings_appearance"),
                contentPadding = MyTokenSpacing.cardCompact,
                contentSpacing = MyTokenSpacing.sm,
            ) {
                ThemeModeSelector(
                    selected = display.themeMode,
                    onSelect = onThemeModeChange,
                )
            }
        }
        item(key = "family") {
            MyTokenSection(
                title = "主题配色",
                modifier = Modifier.testTag("theme_settings_family"),
                contentPadding = MyTokenSpacing.cardCompact,
                contentSpacing = MyTokenSpacing.sm,
            ) {
                ThemeFamilySelector(
                    selected = display.themeFamily,
                    onSelect = onThemeFamilyChange,
                )
            }
        }
        item(key = "decoration") {
            MyTokenSection(
                title = "报告装饰",
                modifier = Modifier.testTag("theme_settings_decoration"),
                contentPadding = MyTokenSpacing.cardCompact,
                contentSpacing = MyTokenSpacing.sm,
            ) {
                DecorationSelector(
                    selected = display.decoration,
                    onSelect = onDecorationChange,
                )
            }
        }
        item(key = "appIcon") {
            MyTokenSection(
                title = "应用图标",
                modifier = Modifier.testTag("theme_settings_app_icon"),
                contentPadding = MyTokenSpacing.cardCompact,
                contentSpacing = MyTokenSpacing.sm,
            ) {
                AppIconSelector(
                    selected = display.appIcon,
                    onSelect = onAppIconChange,
                )
                Text(
                    text = "切换后桌面图标可能短暂消失或延迟刷新，属系统行为。",
                    style = MyTokenType.caption,
                    color = MyTokenThemeTokens.colors.muted,
                )
            }
        }
        }
    }
}

@Composable
private fun ThemeSettingsHeader(
    drawerMode: Boolean,
    onBack: () -> Unit,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(MyTokenSize.touch)
            .testTag("theme_settings_header"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(MyTokenSize.touch)
                .clip(RoundedCornerShape(MyTokenRadius.pill))
                .clickable(role = Role.Button, onClick = onBack)
                .semantics { contentDescription = "返回设置" }
                .testTag("theme_settings_back"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = colors.ink,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 6.dp),
        ) {
            Text(
                text = "主题设置",
                style = MyTokenType.section,
                color = colors.ink,
            )
            Text(
                text = "外观、配色、图标与报告票头装饰",
                style = MyTokenType.caption,
                color = colors.muted,
            )
        }
        if (drawerMode && onClose != null) {
            Box(
                modifier = Modifier
                    .size(MyTokenSize.header)
                    .clip(RoundedCornerShape(MyTokenRadius.pill))
                    .clickable(onClick = onClose)
                    .semantics { contentDescription = "关闭设置" }
                    .testTag("settings_close"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun ThemeModeSelector(
    selected: AppThemeMode,
    onSelect: (AppThemeMode) -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val options = listOf(
        "跟随系统" to AppThemeMode.SYSTEM,
        "浅色" to AppThemeMode.LIGHT,
        "深色" to AppThemeMode.DARK,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        options.forEach { (label, mode) ->
            val isSelected = mode == selected
            // 外观选项只保留描边反馈，不叠默认的灰色按压遮罩。
            val interactionSource = remember { MutableInteractionSource() }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .testTag("theme_option_${mode.name}")
                    .selectable(
                        selected = isSelected,
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.RadioButton,
                        onClick = { onSelect(mode) },
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ThemePreviewScene(
                    mode = mode,
                    selected = isSelected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("theme_scene_${mode.name}"),
                )
                Text(
                    text = label,
                    modifier = Modifier.padding(top = 7.dp),
                    style = MyTokenType.caption,
                    fontWeight = if (isSelected) FontWeight(650) else FontWeight(550),
                    color = if (isSelected) colors.ink else colors.muted,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 三张主题预览卡：固定展示浅色/深色场景，选中时用主题强调描边。 */
@Composable
private fun ThemePreviewScene(
    mode: AppThemeMode,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val preview = MyTokenThemePreviewColors
    val shape = RoundedCornerShape(10.dp)
    val isSystem = mode == AppThemeMode.SYSTEM
    val isDark = mode == AppThemeMode.DARK
    val baseColor = when (mode) {
        AppThemeMode.DARK -> preview.darkScene
        else -> preview.lightScene
    }
    val lineColor = when {
        isSystem -> preview.systemLine
        isDark -> preview.darkLine
        else -> preview.lightLine
    }
    val cardColor = when {
        isSystem -> preview.systemCard
        isDark -> preview.darkCard
        else -> preview.lightCard
    }
    val borderColor = when {
        selected -> colors.actionFill
        isDark -> preview.darkBorder
        else -> preview.sceneBorder
    }
    Box(
        modifier = modifier
            .height(54.dp)
            .clip(shape)
            .background(baseColor)
            .border(if (selected) 2.dp else 1.dp, borderColor, shape),
    ) {
        if (isSystem) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .background(preview.lightScene),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .background(preview.darkScene),
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 8.dp, top = 9.dp)
                .fillMaxWidth(0.36f)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(lineColor),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 8.dp, end = 8.dp, top = 21.dp)
                .fillMaxWidth()
                .height(11.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(cardColor),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 8.dp, end = 8.dp, top = 36.dp)
                .fillMaxWidth()
                .height(11.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(cardColor),
        )
    }
}

/**
 * 主题配色选择：一行三列，只保留色卡圆圈与主题名称，去掉标签和说明文案。
 * 色卡使用当前深/浅外观下的候选主题 token，选中后立即由 MainActivity 重新提供主题。
 */
@Composable
private fun ThemeFamilySelector(
    selected: MyTokenThemeFamily,
    onSelect: (MyTokenThemeFamily) -> Unit,
) {
    val darkTheme = isMyTokenDarkTheme()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MyTokenThemes.families.chunked(3).forEach { rowFamilies ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowFamilies.forEach { family ->
                    ThemeFamilyTile(
                        family = family,
                        selected = family == selected,
                        darkTheme = darkTheme,
                        onSelect = { onSelect(family) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(3 - rowFamilies.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ThemeFamilyTile(
    family: MyTokenThemeFamily,
    selected: Boolean,
    darkTheme: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = remember(family, darkTheme) {
        MyTokenThemes.palette(family, darkTheme)
    }
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.subtle)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.actionFill else colors.line,
                shape = shape,
            )
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .semantics {
                stateDescription = if (selected) "已选" else "未选"
            }
            .testTag("theme_family_${family.name}")
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ThemeFamilySwatch(
            palette = palette,
            modifier = Modifier
                .size(40.dp)
                .testTag("theme_family_swatch_${family.name}"),
        )
        Text(
            text = family.displayName,
            modifier = Modifier.padding(top = 7.dp),
            style = MyTokenType.caption,
            fontWeight = if (selected) FontWeight(650) else FontWeight(550),
            color = if (selected) colors.ink else colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** 主题色卡圆圈：主题票头渐变 + 中心 accent 圆点。 */
@Composable
private fun ThemeFamilySwatch(
    palette: MyTokenThemePalette,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(palette.headerBrush)
            .border(1.dp, palette.decStroke, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(13.dp)
                .clip(CircleShape)
                .background(palette.accent)
                .border(1.dp, palette.rim, CircleShape),
        )
    }
}

/** 五种报告装饰：一行两列，只保留缩略图与名称。 */
@Composable
private fun DecorationSelector(
    selected: MyTokenDecoration,
    onSelect: (MyTokenDecoration) -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MyTokenDecoration.entries.chunked(2).forEach { rowDecorations ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowDecorations.forEach { decoration ->
                    DecorationTile(
                        decoration = decoration,
                        selected = decoration == selected,
                        onSelect = { onSelect(decoration) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowDecorations.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun DecorationTile(
    decoration: MyTokenDecoration,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.subtle)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.actionFill else colors.line,
                shape = shape,
            )
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .semantics {
                stateDescription = if (selected) "已选" else "未选"
            }
            .testTag("decoration_option_${decoration.storageValue}")
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MyTokenDecorationPreview(
            decoration = decoration,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(5f / 3f)
                .testTag("decoration_preview_${decoration.storageValue}"),
        )
        Text(
            text = decoration.displayName,
            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
            style = MyTokenType.caption,
            fontWeight = if (selected) FontWeight(650) else FontWeight(550),
            color = if (selected) colors.ink else colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** 三套桌面图标：缩略图 + 名称，一行三列。 */
@Composable
private fun AppIconSelector(
    selected: AppIconVariant,
    onSelect: (AppIconVariant) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AppIconVariant.entries.forEach { variant ->
            AppIconTile(
                variant = variant,
                selected = variant == selected,
                onSelect = { onSelect(variant) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun AppIconTile(
    variant: AppIconVariant,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.subtle)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.actionFill else colors.line,
                shape = shape,
            )
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .semantics {
                stateDescription = if (selected) "已选" else "未选"
            }
            .testTag("app_icon_option_${variant.storageValue}")
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(id = variant.previewRes()),
            contentDescription = null,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .testTag("app_icon_preview_${variant.storageValue}"),
        )
        Text(
            text = variant.displayName,
            modifier = Modifier.padding(top = 7.dp),
            style = MyTokenType.caption,
            fontWeight = if (selected) FontWeight(650) else FontWeight(550),
            color = if (selected) colors.ink else colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

private fun AppIconVariant.previewRes(): Int = when (this) {
    AppIconVariant.ORIGINAL -> R.drawable.app_icon_original_preview
    AppIconVariant.YELLOW -> R.drawable.app_icon_yellow_preview
    AppIconVariant.WHITE -> R.drawable.app_icon_white_preview
}
