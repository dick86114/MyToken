package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenAdaptiveContent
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 独立「主题设置」页：外观模式、六套主题配色和五种报告装饰集中在这里，
 * 选中即写入 DataStore 并由 MainActivity 重新提供 CompositionLocal。
 */
@Composable
fun ThemeSettingsScreen(
    display: DisplaySettings,
    onBack: () -> Unit,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onThemeFamilyChange: (MyTokenThemeFamily) -> Unit,
    onDecorationChange: (MyTokenDecoration) -> Unit,
) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        MyTokenAdaptiveContent(
            maxWidth = 920.dp,
            horizontalPadding = 16.dp,
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("theme_settings_list"),
                contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(MyTokenSpacing.settingsSection),
            ) {
                item(key = "header") {
                    ThemeSettingsHeader(onBack = onBack)
                }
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
                        Text(
                            text = "跟随深浅色设置；卡片底色保持中性。",
                            style = MyTokenType.caption,
                            color = MyTokenThemeTokens.colors.muted,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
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
                        Text(
                            text = "只画在凭证报告票头内，低透明度且不遮挡文字。",
                            style = MyTokenType.caption,
                            color = MyTokenThemeTokens.colors.muted,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        DecorationSelector(
                            selected = display.decoration,
                            onSelect = onDecorationChange,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeSettingsHeader(onBack: () -> Unit) {
    val colors = MyTokenThemeTokens.colors
    Row(
        modifier = Modifier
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
        Column(modifier = Modifier.padding(start = 6.dp)) {
            Text(
                text = "主题设置",
                style = MyTokenType.section,
                color = colors.ink,
            )
            Text(
                text = "外观、配色与报告票头装饰",
                style = MyTokenType.caption,
                color = colors.muted,
            )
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
 * 主题配色选择：每套给出 solid / headerBg / accent 拼成的色卡、名称、标签和一句话说明。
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
        MyTokenThemes.families.chunked(2).forEach { rowFamilies ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowFamilies.forEach { family ->
                    ThemeFamilyCard(
                        family = family,
                        selected = family == selected,
                        darkTheme = darkTheme,
                        onSelect = { onSelect(family) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowFamilies.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ThemeFamilyCard(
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
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeFamilySwatch(
                palette = palette,
                modifier = Modifier
                    .width(38.dp)
                    .height(28.dp)
                    .testTag("theme_family_swatch_${family.name}"),
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = family.displayName,
                        style = MyTokenType.label,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selected) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            tint = colors.actionFill,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Text(
                    text = family.tag,
                    style = MyTokenType.micro,
                    fontWeight = FontWeight(600),
                    color = palette.accentText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = family.description,
            style = MyTokenType.caption,
            color = colors.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 主题色卡：主题色票头渐变 + 底部 solid 条 + 中心 accent 圆点。 */
@Composable
private fun ThemeFamilySwatch(
    palette: MyTokenThemePalette,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(palette.headerBrush)
            .border(1.dp, palette.decStroke, shape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(9.dp)
                .background(palette.solid),
        )
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(palette.accent)
                .border(1.dp, palette.rim, CircleShape),
        )
    }
}

/** 五种报告装饰：左侧小预览，右侧名称与设计说明。 */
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
        MyTokenDecoration.entries.forEach { decoration ->
            val isSelected = decoration == selected
            val shape = RoundedCornerShape(12.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.subtle)
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) colors.actionFill else colors.line,
                        shape = shape,
                    )
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelect(decoration) },
                    )
                    .semantics {
                        stateDescription = if (isSelected) "已选" else "未选"
                    }
                    .testTag("decoration_option_${decoration.storageValue}")
                    .padding(horizontal = 9.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MyTokenDecorationPreview(
                    decoration = decoration,
                    modifier = Modifier
                        .width(100.dp)
                        .height(60.dp)
                        .testTag("decoration_preview_${decoration.storageValue}"),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = decoration.displayName,
                            style = MyTokenType.label,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = colors.actionFill,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    Text(
                        text = decoration.note,
                        modifier = Modifier.padding(top = 2.dp),
                        style = MyTokenType.caption,
                        color = colors.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
