package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenButton
import ai.routin.mytoken.core.ui.MyTokenButtonTone
import ai.routin.mytoken.core.ui.MyTokenDialog
import ai.routin.mytoken.core.ui.MyTokenDialogTone
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

internal const val USAGE_ANALYTICS_PROMPT_TITLE = "愿意帮助改进 MyToken 吗？"
internal const val USAGE_ANALYTICS_PROMPT_BODY =
    "MyToken 匿名使用统计默认关闭；开启后仅发送随机设备 ID、平台、应用版本、版本号、架构、系统版本与语言，" +
        "用于统计版本分布与更新节奏；不包含账号、密钥、Token、用量、余额或任何个人数据。"
internal const val USAGE_ANALYTICS_PROMPT_ACCEPT = "愿意，去开启"
internal const val USAGE_ANALYTICS_PROMPT_DECLINE = "暂不开启"

/**
 * 匿名使用统计引导弹窗：说明隐私范围，不诱导、不自动开启开关。
 * 同意后由宿主打开设置页并高亮开关；拒绝或点外部/返回都走 [onDecline]。
 */
@Composable
fun UsageAnalyticsPromptDialog(
    visible: Boolean,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    if (!visible) return
    val colors = MyTokenThemeTokens.colors
    MyTokenDialog(
        title = USAGE_ANALYTICS_PROMPT_TITLE,
        icon = Icons.Outlined.Analytics,
        tone = MyTokenDialogTone.Info,
        onDismissRequest = onDecline,
        modifier = Modifier.testTag("usage_analytics_prompt"),
        content = {
            Text(
                text = USAGE_ANALYTICS_PROMPT_BODY,
                style = MyTokenType.body,
                color = colors.ink,
                modifier = Modifier.testTag("usage_analytics_prompt_body"),
            )
        },
        actions = {
            MyTokenButton(
                text = USAGE_ANALYTICS_PROMPT_DECLINE,
                onClick = onDecline,
                modifier = Modifier
                    .weight(1f)
                    .testTag("usage_analytics_prompt_decline"),
                tone = MyTokenButtonTone.Neutral,
            )
            MyTokenButton(
                text = USAGE_ANALYTICS_PROMPT_ACCEPT,
                onClick = onAccept,
                modifier = Modifier
                    .weight(1f)
                    .testTag("usage_analytics_prompt_accept"),
                tone = MyTokenButtonTone.Primary,
            )
        },
    )
}
