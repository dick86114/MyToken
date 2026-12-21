package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.core.ui.MyTokenAdaptiveContent
import ai.routin.mytoken.core.ui.MyTokenButton
import ai.routin.mytoken.core.ui.MyTokenButtonTone
import ai.routin.mytoken.core.ui.MyTokenDialog
import ai.routin.mytoken.core.ui.MyTokenDialogTone
import ai.routin.mytoken.core.ui.MyTokenLayoutMode
import ai.routin.mytoken.core.ui.MyTokenRadius
import ai.routin.mytoken.core.ui.MyTokenSegmented
import ai.routin.mytoken.core.ui.MyTokenSize
import ai.routin.mytoken.core.ui.MyTokenSpacing
import ai.routin.mytoken.core.ui.MyTokenSurface
import ai.routin.mytoken.core.ui.MyTokenSwitch
import ai.routin.mytoken.core.ui.MyTokenTextField
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.MyTokenVisualPolicy
import ai.routin.mytoken.core.ui.SectionCard
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 「从服务器同步」整屏界面：表单 → 连接中 → 预览 → 完成摘要。
 * 状态与回调全部由 [ServerSyncViewModel] 驱动；本文件保持无状态便于 Compose 测试。
 */
@Composable
fun ServerSyncScreen(
    state: ServerSyncUiState,
    onAddressChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onRememberPasswordChange: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onReturnToForm: () -> Unit,
    onModeChange: (ServerSyncMode) -> Unit,
    onApply: () -> Unit,
    onDone: () -> Unit,
    onClose: () -> Unit,
    onDirectionChange: (ServerSyncDirection) -> Unit = {},
    layoutMode: MyTokenLayoutMode = MyTokenLayoutMode.Compact,
) {
    val maxWidth = if (layoutMode == MyTokenLayoutMode.Expanded) 960.dp else 720.dp
    Scaffold(
        topBar = { ServerSyncTopBar(direction = state.direction, onBack = onClose) },
    ) { padding ->
        MyTokenAdaptiveContent(
            maxWidth = maxWidth,
            horizontalPadding = 16.dp,
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                ServerSyncDirectionPicker(
                    direction = state.direction,
                    onDirectionChange = onDirectionChange,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    when (state.phase) {
                        ServerSyncPhase.FORM -> ServerSyncFormContent(
                            state = state,
                            onAddressChange = onAddressChange,
                            onUsernameChange = onUsernameChange,
                            onPasswordChange = onPasswordChange,
                            onTogglePasswordVisibility = onTogglePasswordVisibility,
                            onRememberPasswordChange = onRememberPasswordChange,
                            onConnect = onConnect,
                            onClose = onClose,
                        )
                        ServerSyncPhase.CONNECTING -> ServerSyncConnectingContent(
                            state = state,
                            onReturnToForm = onReturnToForm,
                            onClose = onClose,
                        )
                        ServerSyncPhase.PREVIEW -> if (state.direction == ServerSyncDirection.PUSH) {
                            ServerSyncPushPreviewContent(
                                state = state,
                                onReturnToForm = onReturnToForm,
                                onModeChange = onModeChange,
                                onApply = onApply,
                                onClose = onClose,
                            )
                        } else {
                            ServerSyncPreviewContent(
                                state = state,
                                onReturnToForm = onReturnToForm,
                                onModeChange = onModeChange,
                                onApply = onApply,
                                onClose = onClose,
                            )
                        }
                        ServerSyncPhase.COMPLETED -> if (state.direction == ServerSyncDirection.PUSH) {
                            ServerSyncPushCompletedContent(
                                state = state,
                                onDone = onDone,
                            )
                        } else {
                            ServerSyncCompletedContent(
                                state = state,
                                onDone = onDone,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerSyncDirectionPicker(
    direction: ServerSyncDirection,
    onDirectionChange: (ServerSyncDirection) -> Unit,
    modifier: Modifier = Modifier,
) {
    MyTokenSegmented(
        options = ServerSyncDirection.entries.map { it.title },
        selectedIndex = if (direction == ServerSyncDirection.PULL) 0 else 1,
        onSelect = { index ->
            onDirectionChange(if (index == 0) ServerSyncDirection.PULL else ServerSyncDirection.PUSH)
        },
        modifier = modifier
            .fillMaxWidth()
            .testTag("server_sync_direction"),
    )
}

@Composable
private fun ServerSyncTopBar(
    direction: ServerSyncDirection,
    onBack: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .statusBarsPadding()
            .height(MyTokenSize.header),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(MyTokenSize.touch)
                .testTag("server_sync_back")
                .clickable(onClick = onBack)
                .semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = colors.ink,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = if (direction == ServerSyncDirection.PUSH) "推送到服务器" else "从服务器同步",
            style = MyTokenType.listTitle.copy(fontWeight = FontWeight(650)),
            color = colors.ink,
        )
    }
}

@Composable
private fun ServerSyncFormContent(
    state: ServerSyncUiState,
    onAddressChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onRememberPasswordChange: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .verticalScroll(rememberScrollState())
            .testTag("server_sync_form_content")
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "连接 MyToken 服务端",
                style = MyTokenType.title,
                color = colors.ink,
            )
            Text(
                text = if (state.direction == ServerSyncDirection.PUSH) {
                    "将本机凭证推送到 MyToken Docker 服务端；只写服务端凭证，不改服务端偏好设置"
                } else {
                    "从 MyToken Docker 服务端拉取已配置凭证；只同步凭证，不套用服务端偏好设置。"
                },
                style = MyTokenType.body,
                color = colors.muted,
            )
        }

        SectionCard(
            title = "连接服务端",
            modifier = Modifier.testTag("server_sync_form"),
        ) {
            MyTokenTextField(
                value = state.address,
                onValueChange = onAddressChange,
                label = "服务端地址",
                supportingText = "填写 MyToken Docker 服务端的访问地址，仅支持 http:// 或 https://；上次使用的地址会自动记住。",
                keyboardType = KeyboardType.Uri,
                modifier = Modifier.testTag("server_sync_address"),
            )

            if (state.usesPlainHttp) {
                ServerSyncNotice(
                    title = "连接未加密",
                    message = "http:// 会以明文传输管理员密码和凭证密钥。建议改用 HTTPS，或仅在可信局域网中使用。",
                    tone = ServerSyncNoticeTone.Warning,
                    modifier = Modifier.testTag("server_sync_http_warning"),
                )
            }

            MyTokenTextField(
                value = state.username,
                onValueChange = onUsernameChange,
                label = "账号（用户名）",
                supportingText = "多账号实例请填写用户名；单管理员实例可留空，兼容旧版单管理员登录。",
                keyboardType = KeyboardType.Text,
                modifier = Modifier.testTag("server_sync_username"),
            )

            MyTokenTextField(
                value = state.password,
                onValueChange = onPasswordChange,
                label = "管理员密码",
                supportingText = "使用服务端网页端的管理员密码登录；密码不会写入日志。",
                visualTransformation = if (state.passwordVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    IconButton(
                        onClick = onTogglePasswordVisibility,
                        modifier = Modifier.testTag("server_sync_toggle_password"),
                    ) {
                        Icon(
                            imageVector = if (state.passwordVisible) {
                                Icons.Filled.VisibilityOff
                            } else {
                                Icons.Filled.Visibility
                            },
                            contentDescription = if (state.passwordVisible) "隐藏密码" else "显示密码",
                        )
                    }
                },
                keyboardType = KeyboardType.Password,
                modifier = Modifier.testTag("server_sync_password"),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "记住密码",
                        style = MyTokenType.body,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                    Text(
                        text = "默认关闭。勾选后密码使用系统 Keystore 加密保存在本机（按服务端地址 + 账号区分）；取消勾选或清空地址会删除记录。",
                        style = MyTokenType.caption,
                        color = colors.muted,
                    )
                }
                MyTokenSwitch(
                    checked = state.rememberPassword,
                    onCheckedChange = onRememberPasswordChange,
                    contentDescription = "记住密码",
                    modifier = Modifier.testTag("server_sync_remember_password"),
                )
            }

            if (state.direction == ServerSyncDirection.PUSH) {
                ServerSyncNotice(
                    title = "仅推送凭证",
                    message = "推送只写服务端凭证，不改服务端偏好设置；服务端现有偏好会原样保留。",
                    tone = ServerSyncNoticeTone.Info,
                    modifier = Modifier.testTag("server_sync_push_notice"),
                )
            }

            state.errorMessage?.let { message ->
                ServerSyncNotice(
                    message = message,
                    tone = ServerSyncNoticeTone.Error,
                    modifier = Modifier.testTag("server_sync_error"),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            MyTokenButton(
                onClick = onClose,
                text = "取消",
                modifier = Modifier.testTag("server_sync_cancel"),
            )
            MyTokenButton(
                onClick = onConnect,
                tone = MyTokenButtonTone.Primary,
                text = "连接并预览",
                modifier = Modifier.testTag("server_sync_connect"),
            )
        }
    }
}

@Composable
private fun ServerSyncConnectingContent(
    state: ServerSyncUiState,
    onReturnToForm: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("server_sync_connecting_content"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Text(
            text = state.connectingMessage,
            style = MyTokenType.body,
            color = colors.muted,
            modifier = Modifier
                .padding(top = 14.dp)
                .testTag("server_sync_connecting"),
        )
        Row(
            modifier = Modifier.padding(top = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MyTokenButton(
                onClick = onReturnToForm,
                text = "重新填写",
                modifier = Modifier.testTag("server_sync_return_to_form"),
            )
            MyTokenButton(
                onClick = onClose,
                text = "取消",
                modifier = Modifier.testTag("server_sync_cancel"),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerSyncPreviewContent(
    state: ServerSyncUiState,
    onReturnToForm: () -> Unit,
    onModeChange: (ServerSyncMode) -> Unit,
    onApply: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val plan = state.plan
    var showOverwriteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(state.mode, plan) {
        if (state.mode != ServerSyncMode.OVERWRITE || plan == null) {
            showOverwriteConfirm = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .verticalScroll(rememberScrollState())
            .testTag("server_sync_preview_content")
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard(
            title = "同步方式",
            supportingText = "增量合并只新增或更新，覆盖本地会删除本地独有凭证。",
            modifier = Modifier.testTag("server_sync_mode_section"),
        ) {
            MyTokenSegmented(
                options = listOf(ServerSyncMode.MERGE.title, ServerSyncMode.OVERWRITE.title),
                selectedIndex = if (state.mode == ServerSyncMode.MERGE) 0 else 1,
                onSelect = { index ->
                    onModeChange(if (index == 0) ServerSyncMode.MERGE else ServerSyncMode.OVERWRITE)
                },
                modifier = Modifier.testTag("server_sync_mode"),
            )
            Text(
                text = state.mode.subtitle,
                style = MyTokenType.caption,
                color = colors.muted,
            )
        }

        if (plan != null) {
            val counts = plan.finalCounts
            SectionCard(
                title = "同步预览",
                supportingText = "服务端：${state.previewAddress}，共 ${plan.items.size} 条凭证",
                modifier = Modifier.testTag("server_sync_summary"),
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatBadge(
                        label = "新增",
                        count = counts.added,
                        modifier = Modifier.testTag("server_sync_stat_added"),
                    )
                    StatBadge(
                        label = "更新",
                        count = counts.updated,
                        modifier = Modifier.testTag("server_sync_stat_updated"),
                    )
                    StatBadge(
                        label = "冲突跳过",
                        count = counts.skippedConflict,
                        modifier = Modifier.testTag("server_sync_stat_conflict"),
                    )
                    StatBadge(
                        label = "重复跳过",
                        count = counts.skippedDuplicate,
                        modifier = Modifier.testTag("server_sync_stat_duplicate"),
                    )
                    if (plan.mode == ServerSyncMode.OVERWRITE) {
                        StatBadge(
                            label = "将删除",
                            count = counts.removed,
                            modifier = Modifier.testTag("server_sync_stat_removed"),
                        )
                    } else {
                        StatBadge(
                            label = "仅本地保留",
                            count = counts.localOnly,
                            modifier = Modifier.testTag("server_sync_stat_local_only"),
                        )
                    }
                }
            }

            if (plan.mode == ServerSyncMode.OVERWRITE) {
                ServerSyncNotice(
                    title = "覆盖本地为破坏性操作",
                    message = ServerSyncCopy.overwriteWarningMessage(plan),
                    tone = ServerSyncNoticeTone.Warning,
                    modifier = Modifier.testTag("server_sync_overwrite_warning"),
                )
            }

            if (plan.mode == ServerSyncMode.OVERWRITE || plan.localOnly.isNotEmpty()) {
                val title = if (plan.mode == ServerSyncMode.OVERWRITE) {
                    "将删除的本地凭证（${plan.localOnly.size}）"
                } else {
                    "仅本地保留的凭证（${plan.localOnly.size}）"
                }
                SectionCard(
                    title = title,
                    modifier = Modifier.testTag("server_sync_local_only"),
                ) {
                    if (plan.localOnly.isEmpty()) {
                        Text(
                            text = "没有本地独有凭证。",
                            style = MyTokenType.body,
                            color = colors.muted,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            plan.localOnly.forEachIndexed { index, credential ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("server_sync_local_only_row_$index"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = credential.name,
                                        style = MyTokenType.body,
                                        fontWeight = FontWeight(550),
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = ServerSyncProviderNames.displayName(credential.providerId),
                                        style = MyTokenType.caption,
                                        color = colors.muted,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            SectionCard(
                title = "凭证明细",
                supportingText = "按服务端顺序列出；跳过项不会改动本地。",
                modifier = Modifier.testTag("server_sync_items"),
            ) {
                if (plan.items.isEmpty()) {
                    Text(
                        text = "服务端没有可同步的凭证。",
                        style = MyTokenType.body,
                        color = colors.muted,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        plan.items.forEachIndexed { index, item ->
                            ServerSyncItemRow(item = item, index = index)
                        }
                    }
                }
            }
        } else {
            SectionCard(
                title = "同步预览",
                modifier = Modifier.testTag("server_sync_plan_loading"),
            ) {
                Text(
                    text = "正在生成同步预览…",
                    style = MyTokenType.body,
                    color = colors.muted,
                )
            }
        }

        state.errorMessage?.let { message ->
            ServerSyncNotice(
                message = message,
                tone = ServerSyncNoticeTone.Error,
                modifier = Modifier.testTag("server_sync_error"),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MyTokenButton(
                onClick = onReturnToForm,
                text = "更换服务器",
                enabled = !state.isApplying,
                modifier = Modifier.testTag("server_sync_change_server"),
            )
            MyTokenButton(
                onClick = onClose,
                text = "取消",
                enabled = !state.isApplying,
                modifier = Modifier.testTag("server_sync_cancel"),
            )
            MyTokenButton(
                onClick = {
                    if (state.mode == ServerSyncMode.OVERWRITE) {
                        showOverwriteConfirm = true
                    } else {
                        onApply()
                    }
                },
                tone = MyTokenButtonTone.Primary,
                enabled = plan != null && !state.isApplying,
                text = if (state.isApplying) "应用中…" else "应用",
                modifier = Modifier.testTag("server_sync_apply"),
            )
        }
    }

    if (showOverwriteConfirm && plan != null && state.mode == ServerSyncMode.OVERWRITE) {
        MyTokenDialog(
            title = "确定覆盖本地凭证？",
            subtitle = ServerSyncCopy.overwriteConfirmationMessage(plan),
            icon = Icons.Outlined.WarningAmber,
            tone = MyTokenDialogTone.Warning,
            onDismissRequest = { showOverwriteConfirm = false },
            modifier = Modifier.testTag("server_sync_overwrite_dialog"),
            content = {
                // 确认说明已放在 subtitle，正文保持简洁。
            },
            actions = {
                MyTokenButton(
                    onClick = { showOverwriteConfirm = false },
                    text = "取消",
                    modifier = Modifier.testTag("server_sync_overwrite_cancel"),
                )
                MyTokenButton(
                    onClick = {
                        showOverwriteConfirm = false
                        onApply()
                    },
                    tone = MyTokenButtonTone.Destructive,
                    text = "覆盖本地并导入 ${plan.items.size} 条",
                    modifier = Modifier.testTag("server_sync_overwrite_confirm"),
                )
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerSyncPushPreviewContent(
    state: ServerSyncUiState,
    onReturnToForm: () -> Unit,
    onModeChange: (ServerSyncMode) -> Unit,
    onApply: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val plan = state.pushPlan
    var showOverwriteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(state.mode, plan) {
        if (state.mode != ServerSyncMode.OVERWRITE || plan == null) {
            showOverwriteConfirm = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .verticalScroll(rememberScrollState())
            .testTag("server_sync_push_preview_content")
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ServerSyncNotice(
            title = "仅推送凭证",
            message = "推送只写服务端凭证，不改服务端偏好设置；上传文档的偏好设置会原样使用服务端当前值。",
            tone = ServerSyncNoticeTone.Info,
            modifier = Modifier.testTag("server_sync_push_notice"),
        )

        SectionCard(
            title = "推送方式",
            supportingText = "增量合并只新增或更新服务端凭证，覆盖服务端会删除服务端独有凭证。",
            modifier = Modifier.testTag("server_sync_push_mode_section"),
        ) {
            MyTokenSegmented(
                options = listOf(ServerSyncMode.MERGE.pushTitle, ServerSyncMode.OVERWRITE.pushTitle),
                selectedIndex = if (state.mode == ServerSyncMode.MERGE) 0 else 1,
                onSelect = { index ->
                    onModeChange(if (index == 0) ServerSyncMode.MERGE else ServerSyncMode.OVERWRITE)
                },
                modifier = Modifier.testTag("server_sync_push_mode"),
            )
            Text(
                text = state.mode.pushSubtitle,
                style = MyTokenType.caption,
                color = colors.muted,
            )
        }

        if (plan != null) {
            val counts = plan.counts
            SectionCard(
                title = "推送预览",
                supportingText = "服务端：${state.previewAddress}，将上传 ${counts.uploadTotal} 条凭证，推送后服务端共 ${counts.resultingServerTotal} 条",
                modifier = Modifier.testTag("server_sync_push_summary"),
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatBadge(
                        label = "新增",
                        count = counts.added,
                        modifier = Modifier.testTag("server_sync_push_stat_added"),
                    )
                    StatBadge(
                        label = "更新",
                        count = counts.updated,
                        modifier = Modifier.testTag("server_sync_push_stat_updated"),
                    )
                    StatBadge(
                        label = "冲突跳过",
                        count = counts.skippedConflict,
                        modifier = Modifier.testTag("server_sync_push_stat_conflict"),
                    )
                    StatBadge(
                        label = "重复跳过",
                        count = counts.skippedDuplicate,
                        modifier = Modifier.testTag("server_sync_push_stat_duplicate"),
                    )
                    if (plan.mode == ServerSyncMode.OVERWRITE) {
                        StatBadge(
                            label = "服务端将删除",
                            count = counts.removed,
                            modifier = Modifier.testTag("server_sync_push_stat_removed"),
                        )
                    } else {
                        StatBadge(
                            label = "服务端独有保留",
                            count = counts.serverOnly,
                            modifier = Modifier.testTag("server_sync_push_stat_server_only"),
                        )
                    }
                }
            }

            if (!plan.canApply) {
                ServerSyncNotice(
                    title = "无需推送",
                    message = "本机凭证均已在服务端存在同密钥凭证，没有需要推送的凭证。",
                    tone = ServerSyncNoticeTone.Info,
                    modifier = Modifier.testTag("server_sync_push_noop"),
                )
            }

            if (plan.mode == ServerSyncMode.OVERWRITE) {
                ServerSyncNotice(
                    title = "覆盖服务端为破坏性操作",
                    message = ServerSyncPushCopy.overwriteWarningMessage(plan),
                    tone = ServerSyncNoticeTone.Warning,
                    modifier = Modifier.testTag("server_sync_push_overwrite_warning"),
                )
            }

            if (plan.mode == ServerSyncMode.OVERWRITE || plan.serverOnly.isNotEmpty()) {
                val title = if (plan.mode == ServerSyncMode.OVERWRITE) {
                    "服务端将删除的凭证（${plan.serverOnly.size}）"
                } else {
                    "服务端独有保留的凭证（${plan.serverOnly.size}）"
                }
                SectionCard(
                    title = title,
                    modifier = Modifier.testTag("server_sync_push_server_only"),
                ) {
                    if (plan.serverOnly.isEmpty()) {
                        Text(
                            text = "服务端没有独有凭证。",
                            style = MyTokenType.body,
                            color = colors.muted,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            plan.serverOnly.forEachIndexed { index, credential ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("server_sync_push_server_only_row_$index"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = credential.name,
                                        style = MyTokenType.body,
                                        fontWeight = FontWeight(550),
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = pushCredentialSubtitle(
                                            providerId = credential.providerId,
                                            keySuffix = credential.keySuffix,
                                        ),
                                        style = MyTokenType.caption,
                                        color = colors.muted,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            SectionCard(
                title = "推送明细",
                supportingText = "按服务端预览列出；跳过项不会写入服务端。",
                modifier = Modifier.testTag("server_sync_push_items"),
            ) {
                if (plan.rows.isEmpty()) {
                    Text(
                        text = "没有可推送的凭证。",
                        style = MyTokenType.body,
                        color = colors.muted,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        plan.rows.forEachIndexed { index, row ->
                            ServerSyncPushItemRow(row = row, index = index)
                        }
                    }
                }
            }
        } else {
            SectionCard(
                title = "推送预览",
                modifier = Modifier.testTag("server_sync_push_plan_loading"),
            ) {
                Text(
                    text = "正在生成推送预览…",
                    style = MyTokenType.body,
                    color = colors.muted,
                )
            }
        }

        state.errorMessage?.let { message ->
            ServerSyncNotice(
                message = message,
                tone = ServerSyncNoticeTone.Error,
                modifier = Modifier.testTag("server_sync_error"),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MyTokenButton(
                onClick = onReturnToForm,
                text = "更换服务器",
                enabled = !state.isApplying,
                modifier = Modifier.testTag("server_sync_change_server"),
            )
            MyTokenButton(
                onClick = onClose,
                text = "取消",
                enabled = !state.isApplying,
                modifier = Modifier.testTag("server_sync_cancel"),
            )
            MyTokenButton(
                onClick = {
                    if (state.mode == ServerSyncMode.OVERWRITE) {
                        showOverwriteConfirm = true
                    } else {
                        onApply()
                    }
                },
                tone = MyTokenButtonTone.Primary,
                enabled = plan != null && plan.canApply && !state.isApplying,
                text = if (state.isApplying) "推送中…" else "应用",
                modifier = Modifier.testTag("server_sync_apply"),
            )
        }
    }

    if (showOverwriteConfirm && plan != null && state.mode == ServerSyncMode.OVERWRITE) {
        MyTokenDialog(
            title = "确定覆盖服务端凭证？",
            subtitle = ServerSyncPushCopy.overwriteConfirmationMessage(plan),
            icon = Icons.Outlined.WarningAmber,
            tone = MyTokenDialogTone.Warning,
            onDismissRequest = { showOverwriteConfirm = false },
            modifier = Modifier.testTag("server_sync_push_overwrite_dialog"),
            content = {
                // 确认说明已放在 subtitle，正文保持简洁。
            },
            actions = {
                MyTokenButton(
                    onClick = { showOverwriteConfirm = false },
                    text = "取消",
                    modifier = Modifier.testTag("server_sync_push_overwrite_cancel"),
                )
                MyTokenButton(
                    onClick = {
                        showOverwriteConfirm = false
                        onApply()
                    },
                    tone = MyTokenButtonTone.Destructive,
                    text = "覆盖服务端并推送 ${plan.counts.uploadTotal} 条",
                    modifier = Modifier.testTag("server_sync_push_overwrite_confirm"),
                )
            },
        )
    }
}

@Composable
private fun ServerSyncPushItemRow(
    row: ServerSyncPushRow,
    index: Int,
) {
    val colors = MyTokenThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("server_sync_push_item_$index"),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = row.name,
                style = MyTokenType.body,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pushCredentialSubtitle(
                    providerId = row.providerId,
                    keySuffix = row.keySuffix,
                ),
                style = MyTokenType.caption,
                color = colors.muted,
            )
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            ServerSyncPushActionBadge(action = row.action)
            row.reason?.let { reason ->
                Text(
                    text = reason,
                    style = MyTokenType.caption,
                    color = colors.muted,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 250.dp),
                )
            }
        }
    }
}

@Composable
private fun ServerSyncPushActionBadge(action: ServerSyncPushAction) {
    val colors = MyTokenThemeTokens.colors
    val contentColor = when (action) {
        is ServerSyncPushAction.Add -> colors.positiveText
        is ServerSyncPushAction.Update -> colors.actionText
        is ServerSyncPushAction.SkipConflict, is ServerSyncPushAction.SkipDuplicate -> colors.warningText
    }
    MyTokenSurface(
        surfaceRole = MyTokenVisualPolicy.SurfaceRole.Control,
        shape = RoundedCornerShape(MyTokenRadius.pill),
    ) {
        Text(
            text = action.title,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MyTokenType.caption,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
        )
    }
}

private fun pushCredentialSubtitle(providerId: String, keySuffix: String): String {
    val providerName = ServerSyncProviderNames.displayName(providerId)
    val trimmedSuffix = keySuffix.trim()
    if (trimmedSuffix.isEmpty()) return providerName
    return "$providerName · 尾号 $trimmedSuffix"
}

@Composable
private fun ServerSyncItemRow(
    item: ServerSyncPlanItem,
    index: Int,
) {
    val colors = MyTokenThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("server_sync_item_$index"),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.serverCredential.name,
                style = MyTokenType.body,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = ServerSyncProviderNames.displayName(item.serverCredential.providerId),
                style = MyTokenType.caption,
                color = colors.muted,
            )
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            ActionBadge(action = item.action)
            item.skipReason?.let { reason ->
                Text(
                    text = reason,
                    style = MyTokenType.caption,
                    color = colors.muted,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 250.dp),
                )
            }
        }
    }
}

@Composable
private fun ActionBadge(action: ServerSyncAction) {
    val colors = MyTokenThemeTokens.colors
    val contentColor = when (action) {
        is ServerSyncAction.Add -> colors.positiveText
        is ServerSyncAction.Update -> colors.actionText
        is ServerSyncAction.SkipConflict, is ServerSyncAction.SkipDuplicate -> colors.warningText
    }
    MyTokenSurface(
        surfaceRole = MyTokenVisualPolicy.SurfaceRole.Control,
        shape = RoundedCornerShape(MyTokenRadius.pill),
    ) {
        Text(
            text = action.title,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MyTokenType.caption,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun StatBadge(
    label: String,
    count: Int,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    MyTokenSurface(
        modifier = modifier,
        surfaceRole = MyTokenVisualPolicy.SurfaceRole.Control,
        shape = RoundedCornerShape(MyTokenRadius.inner),
    ) {
        Text(
            text = "$label $count",
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MyTokenType.label,
            fontWeight = FontWeight.SemiBold,
            color = colors.ink,
            maxLines = 1,
        )
    }
}

private enum class ServerSyncNoticeTone {
    Warning,
    Error,
    Info,
}

@Composable
private fun ServerSyncNotice(
    message: String,
    tone: ServerSyncNoticeTone,
    modifier: Modifier = Modifier,
    title: String? = null,
) {
    val colors = MyTokenThemeTokens.colors
    val markerColor = when (tone) {
        ServerSyncNoticeTone.Warning -> colors.warningFill
        ServerSyncNoticeTone.Error -> colors.criticalFill
        ServerSyncNoticeTone.Info -> colors.infoFill
    }
    val titleColor = when (tone) {
        ServerSyncNoticeTone.Warning -> colors.warningText
        ServerSyncNoticeTone.Error -> colors.criticalText
        ServerSyncNoticeTone.Info -> colors.infoText
    }
    MyTokenSurface(
        modifier = modifier.fillMaxWidth(),
        surfaceRole = MyTokenVisualPolicy.SurfaceRole.Control,
        shape = RoundedCornerShape(MyTokenRadius.inner),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MyTokenSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(MyTokenSpacing.sm),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 5.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(markerColor),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (title != null) {
                    Text(
                        text = title,
                        style = MyTokenType.label,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                    )
                }
                Text(
                    text = message,
                    style = MyTokenType.body,
                    color = colors.ink,
                )
            }
        }
    }
}

@Composable
private fun ServerSyncCompletedContent(
    state: ServerSyncUiState,
    onDone: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("server_sync_completed_content"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "同步完成",
            style = MyTokenType.title,
            color = colors.ink,
        )
        Text(
            text = state.applyResult?.summaryText ?: "服务器同步完成。",
            style = MyTokenType.body,
            color = colors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(top = 8.dp)
                .testTag("server_sync_result_summary"),
        )
        Text(
            text = "仅同步了凭证，未改动本机设置。",
            style = MyTokenType.caption,
            color = colors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
        )
        MyTokenButton(
            onClick = onDone,
            tone = MyTokenButtonTone.Primary,
            text = "完成",
            modifier = Modifier.testTag("server_sync_done"),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerSyncPushCompletedContent(
    state: ServerSyncUiState,
    onDone: () -> Unit,
) {
    val colors = MyTokenThemeTokens.colors
    val result = state.pushApplyResult
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .verticalScroll(rememberScrollState())
            .testTag("server_sync_completed_content")
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "推送完成",
            style = MyTokenType.title,
            color = colors.ink,
        )
        Text(
            text = result?.summaryText ?: "推送到服务器完成。",
            style = MyTokenType.body,
            color = colors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("server_sync_result_summary"),
        )
        if (result != null) {
            SectionCard(
                title = "推送结果",
                modifier = Modifier.testTag("server_sync_push_result"),
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatBadge(
                        label = "新增",
                        count = result.added,
                        modifier = Modifier.testTag("server_sync_push_result_added"),
                    )
                    StatBadge(
                        label = "更新",
                        count = result.updated,
                        modifier = Modifier.testTag("server_sync_push_result_updated"),
                    )
                    StatBadge(
                        label = "冲突跳过",
                        count = result.skippedConflict,
                        modifier = Modifier.testTag("server_sync_push_result_conflict"),
                    )
                    StatBadge(
                        label = "重复跳过",
                        count = result.skippedDuplicate,
                        modifier = Modifier.testTag("server_sync_push_result_duplicate"),
                    )
                    if (result.mode == ServerSyncMode.OVERWRITE) {
                        StatBadge(
                            label = "服务端删除",
                            count = result.removed,
                            modifier = Modifier.testTag("server_sync_push_result_removed"),
                        )
                    }
                }
            }
            if (result.warnings.isNotEmpty()) {
                SectionCard(
                    title = "服务端提示（${result.warnings.size}）",
                    modifier = Modifier.testTag("server_sync_push_warnings"),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        result.warnings.forEach { warning ->
                            Text(
                                text = warning,
                                style = MyTokenType.caption,
                                color = colors.muted,
                            )
                        }
                    }
                }
            }
        }
        Text(
            text = "推送只写服务端凭证，未改动服务端偏好设置。",
            style = MyTokenType.caption,
            color = colors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
        )
        MyTokenButton(
            onClick = onDone,
            tone = MyTokenButtonTone.Primary,
            text = "完成",
            modifier = Modifier.testTag("server_sync_done"),
        )
    }
}
