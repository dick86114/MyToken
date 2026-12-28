package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.DonationEntryButton
import ai.routin.mytoken.core.ui.DonationQrCard
import ai.routin.mytoken.core.ui.DonationStarButton
import ai.routin.mytoken.core.ui.MyTokenButton
import ai.routin.mytoken.core.ui.MyTokenButtonTone
import ai.routin.mytoken.core.ui.MyTokenDialogSection
import ai.routin.mytoken.core.ui.MyTokenRadius
import ai.routin.mytoken.core.ui.MyTokenSurface
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.MyTokenVisualPolicy
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal const val UPDATE_CHANGELOG_SECTION_TITLE = "更新日志"
internal const val UPDATE_CHANGELOG_DISMISS = "知道了"
internal const val UPDATE_CHANGELOG_SUBTITLE_FALLBACK = "查看本次版本的更新内容"
internal const val UPDATE_CHANGELOG_EMPTY = "此版本未提供更新日志"

internal const val DONATION_DIALOG_TITLE = "赞赏支持 · MyToken"
internal const val DONATION_DIALOG_SUBTITLE = "请作者喝杯咖啡 ☕"
internal const val DONATION_INTRO =
    "MyToken完全免费，在本地运行，没有广告。如果它帮到了你，欢迎扫码赞赏支持它的开发。"
internal const val DONATION_QR_CAPTION_TITLE = "请迪克喝杯咖啡 ☕"
internal const val DONATION_QR_CAPTION_SUB = "微信赞赏码 · 感谢您的支持与鼓励"
internal const val DONATION_QR_CAPTION_HINT = "可截屏保存，使用微信扫一扫识别"
internal const val DONATION_GITHUB_STAR_COPY =
    "在 GitHub 点一颗星能让更多人发现MyToken，也会切实帮助它继续发展。"
internal const val DONATION_GITHUB_STAR_BUTTON = "在 GitHub 为 MyToken 点星"
internal const val DONATION_CLOSE = "关闭"
internal const val DONATION_GITHUB_URL = "https://github.com/dick86114/MyToken"

internal fun updateChangelogTitle(versionName: String): String = "已更新到 v$versionName"

internal fun updateChangelogSubtitle(previousVersionName: String?): String =
    previousVersionName?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { "自 v$it 以来的更新" }
        ?: UPDATE_CHANGELOG_SUBTITLE_FALLBACK

internal fun updateChangelogDate(publishedAt: String?): String? =
    publishedAt?.trim()?.take(10)?.takeIf { it.length == 10 }

/**
 * 更新后首次启动的更新日志弹窗 + 赞赏二维码覆盖层（单 Dialog 宿主）。
 *
 * - 更新日志层：标题「已更新到 vX」/副标题、可滚动的分类日志分节、底部圆形咖啡赞赏入口 +
 *   主按钮「知道了」；卡片最大宽 420dp 居中，内容区在矮屏/大字体下滚动、按钮固定可见。
 * - 赞赏层：同一 Dialog 内的覆盖层，下层更新日志卡片压暗并隐藏无障碍、不可点击；
 *   返回键 / 点外部 / 「关闭」先关闭赞赏层回到更新日志弹窗。仅静态二维码与 GitHub 仓库链接。
 */
@Composable
fun UpdateChangelogDialog(
    visible: Boolean,
    donationVisible: Boolean,
    currentVersionName: String,
    previousVersionName: String?,
    content: UpdateChangelogContent?,
    onOpenDonation: () -> Unit,
    onCloseDonation: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible || content == null) return
    val uriHandler = LocalUriHandler.current
    val displayVersion = currentVersionName.trim().takeIf { it.isNotEmpty() } ?: content.versionName
    Dialog(
        onDismissRequest = {
            if (donationVisible) onCloseDonation() else onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 更新日志层：赞赏层打开时仅作为压暗背景保留，语义清空、禁止 Compose 焦点进入，
            // 并由上层全屏 scrim 拦截触摸。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (donationVisible) {
                            Modifier
                                .clearAndSetSemantics {}
                                .focusProperties { canFocus = false }
                        } else {
                            Modifier
                        }
                    ),
            ) {
                DialogScrim(
                    testTag = "update_changelog_scrim",
                    onClick = onDismiss,
                    enabled = !donationVisible,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 20.dp, vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    UpdateChangelogCard(
                        versionName = displayVersion,
                        previousVersionName = previousVersionName,
                        content = content,
                        onOpenDonation = onOpenDonation,
                        onDismiss = onDismiss,
                        interactive = !donationVisible,
                        modifier = Modifier.graphicsLayer {
                            alpha = if (donationVisible) 0.16f else 1f
                        },
                    )
                }
            }
            if (donationVisible) {
                Box(modifier = Modifier.fillMaxSize()) {
                    DialogScrim(testTag = "donation_scrim", onClick = onCloseDonation)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(horizontal = 20.dp, vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        DonationCard(
                            onClose = onCloseDonation,
                            onOpenGitHub = {
                                runCatching { uriHandler.openUri(DONATION_GITHUB_URL) }
                            },
                            modifier = Modifier,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogScrim(testTag: String, onClick: () -> Unit, enabled: Boolean = true) {
    val interactionSource = remember { MutableInteractionSource() }
    val baseModifier = Modifier
        .fillMaxSize()
        .clearAndSetSemantics {
            this[SemanticsProperties.TestTag] = testTag
        }
    Box(
        modifier = if (enabled) {
            baseModifier.clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
        } else {
            baseModifier.focusProperties { canFocus = false }
        },
    )
}

/** 让卡片成为命中目标以拦截点击，避免穿透到底层 scrim；不消费事件，不影响子控件滚动/点击。 */
private fun Modifier.blockTaps(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Final)
        }
    }
}

@Composable
private fun UpdateChangelogCard(
    versionName: String,
    previousVersionName: String?,
    content: UpdateChangelogContent,
    onOpenDonation: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
) {
    MyTokenSurface(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .blockTaps()
            .testTag("update_changelog_dialog"),
        surfaceRole = MyTokenVisualPolicy.SurfaceRole.Modal,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DialogHeader(
                icon = Icons.Outlined.AutoAwesome,
                iconTint = MyTokenThemeTokens.colors.ink,
                title = updateChangelogTitle(versionName),
                titleTag = "update_changelog_title",
                subtitle = updateChangelogSubtitle(previousVersionName),
                subtitleTag = "update_changelog_subtitle",
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .testTag("update_changelog_list"),
            ) {
                ChangelogSection(content = content)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DonationEntryButton(
                    onClick = onOpenDonation,
                    modifier = Modifier.testTag("update_changelog_donation"),
                    enabled = interactive,
                )
                MyTokenButton(
                    text = UPDATE_CHANGELOG_DISMISS,
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("update_changelog_dismiss")
                        .then(
                            if (interactive) {
                                Modifier
                            } else {
                                Modifier.focusProperties { canFocus = false }
                            }
                        ),
                    tone = MyTokenButtonTone.Primary,
                    enabled = interactive,
                )
            }
        }
    }
}

@Composable
private fun ChangelogSection(content: UpdateChangelogContent) {
    val colors = MyTokenThemeTokens.colors
    MyTokenDialogSection(
        title = UPDATE_CHANGELOG_SECTION_TITLE,
        modifier = Modifier.testTag("update_changelog_section"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "v${content.versionName}",
                modifier = Modifier.testTag("update_changelog_version"),
                style = MyTokenType.listTitle,
                color = colors.ink,
            )
            updateChangelogDate(content.publishedAt)?.let { date ->
                Text(
                    text = date,
                    modifier = Modifier.testTag("update_changelog_date"),
                    style = MyTokenType.caption,
                    color = colors.muted,
                )
            }
        }
        if (content.items.isEmpty()) {
            Text(
                text = UPDATE_CHANGELOG_EMPTY,
                modifier = Modifier.testTag("update_changelog_empty"),
                style = MyTokenType.caption,
                color = colors.muted,
            )
        } else {
            content.items.forEachIndexed { index, item ->
                ChangelogRow(item = item, index = index)
            }
        }
    }
}

@Composable
private fun ChangelogRow(item: UpdateChangelogItem, index: Int) {
    val colors = MyTokenThemeTokens.colors
    val labelColor = when (item.category) {
        UpdateChangelogCategory.Added -> colors.positiveText
        UpdateChangelogCategory.Fixed -> colors.warningText
        UpdateChangelogCategory.Improved -> colors.actionText
        UpdateChangelogCategory.Other -> colors.muted
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = "${item.category.label}，${item.text}"
                this[SemanticsProperties.TestTag] = "update_changelog_item_$index"
            },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = item.category.label,
            modifier = Modifier
                .widthIn(min = 24.dp)
                .padding(top = 2.dp),
            style = MyTokenType.caption,
            fontWeight = FontWeight.SemiBold,
            color = labelColor,
            maxLines = 1,
        )
        Text(
            text = item.text,
            modifier = Modifier.weight(1f),
            style = MyTokenType.body,
            color = colors.ink,
        )
    }
}

@Composable
private fun DonationCard(
    onClose: () -> Unit,
    onOpenGitHub: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val palette = MyTokenThemeTokens.palette
    MyTokenSurface(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .blockTaps()
            .testTag("donation_dialog"),
        surfaceRole = MyTokenVisualPolicy.SurfaceRole.Modal,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DialogHeader(
                icon = Icons.Filled.Favorite,
                iconTint = colors.donationIcon,
                title = DONATION_DIALOG_TITLE,
                titleTag = "donation_title",
                subtitle = DONATION_DIALOG_SUBTITLE,
                subtitleTag = "donation_subtitle",
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .testTag("donation_scroll"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = DONATION_INTRO,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("donation_intro"),
                        style = MyTokenType.body,
                        color = colors.ink,
                        textAlign = TextAlign.Center,
                    )
                    DonationQrCard()
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = DONATION_QR_CAPTION_TITLE,
                            modifier = Modifier.testTag("donation_qr_caption_title"),
                            style = MyTokenType.body,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = DONATION_QR_CAPTION_SUB,
                            modifier = Modifier.testTag("donation_qr_caption_sub"),
                            style = MyTokenType.caption,
                            color = colors.muted,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = DONATION_QR_CAPTION_HINT,
                            style = MyTokenType.caption,
                            color = colors.muted,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                MyTokenDialogSection(modifier = Modifier.testTag("donation_star_section")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(palette.accent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Star,
                                contentDescription = null,
                                tint = palette.accentInk,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = DONATION_GITHUB_STAR_COPY,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("donation_star_copy"),
                            style = MyTokenType.listTitle,
                            color = colors.ink,
                        )
                    }
                    DonationStarButton(
                        text = DONATION_GITHUB_STAR_BUTTON,
                        onClick = onOpenGitHub,
                        modifier = Modifier.testTag("donation_github_star"),
                    )
                }
            }
            MyTokenButton(
                text = DONATION_CLOSE,
                onClick = onClose,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("donation_close"),
                tone = MyTokenButtonTone.Primary,
            )
        }
    }
}

@Composable
private fun DialogHeader(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    titleTag: String,
    subtitle: String,
    subtitleTag: String,
) {
    val colors = MyTokenThemeTokens.colors
    val plateShape = RoundedCornerShape(MyTokenRadius.inner)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(plateShape)
                .background(colors.subtle)
                .border(1.dp, colors.line, plateShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(21.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                modifier = Modifier
                    .testTag(titleTag)
                    .semantics { heading() },
                style = MyTokenType.detailTitle,
                color = colors.ink,
            )
            Text(
                text = subtitle,
                modifier = Modifier
                    .padding(top = 3.dp)
                    .testTag(subtitleTag),
                style = MyTokenType.label,
                color = colors.muted,
            )
        }
    }
}
