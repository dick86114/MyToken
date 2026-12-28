package ai.routin.mytoken.core.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** 赞赏入口的无障碍描述与长按提示文案。 */
const val DONATION_ENTRY_CONTENT_DESCRIPTION = "赞赏支持"

/** 微信赞赏二维码图片的无障碍描述。 */
const val DONATION_QR_CONTENT_DESCRIPTION = "微信赞赏二维码，使用微信扫一扫识别"

/**
 * 更新日志弹窗底部的圆形咖啡赞赏入口：仅图标无文字、48dp 圆形触控区，
 * 浅色深棕 / 深色暖棕图标，底色与描边沿用 canvas / line token；不引入循环动画。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DonationEntryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = DONATION_ENTRY_CONTENT_DESCRIPTION,
    enabled: Boolean = true,
) {
    val colors = MyTokenThemeTokens.colors
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(MyTokenSize.touch)
            .myTokenPressScale(interactionSource, pressedScale = 0.97f)
            .clip(CircleShape)
            .background(colors.canvas)
            .border(1.dp, colors.line, CircleShape)
            .then(
                if (enabled) {
                    Modifier
                } else {
                    Modifier.focusProperties { canFocus = false }
                }
            )
            .combinedClickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = "打开微信赞赏二维码",
                onLongClickLabel = contentDescription,
                onLongClick = onClick,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Coffee,
            contentDescription = null,
            tint = colors.donationIcon,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * 微信赞赏二维码白底卡：208dp 白卡 + 10dp 静区 + 188dp 原图，始终白底保证可扫。
 * 不重绘二维码、不压缩原图；资源来自 `drawable-nodpi/donation_qr_code.png`。
 */
@Composable
fun DonationQrCard(
    modifier: Modifier = Modifier,
    contentDescription: String = DONATION_QR_CONTENT_DESCRIPTION,
) {
    val colors = MyTokenThemeTokens.colors
    val shape = RoundedCornerShape(MyTokenRadius.inner)
    Box(
        modifier = modifier
            .size(208.dp)
            .shadow(
                elevation = 6.dp,
                shape = shape,
                ambientColor = colors.cardShadow,
                spotColor = colors.cardShadow,
            )
            .clip(shape)
            .background(colors.donationQrCard)
            .border(1.dp, colors.donationQrCardBorder, shape)
            .padding(10.dp)
            .testTag("donation_qr_card"),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.donation_qr_code),
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(188.dp)
                .testTag("donation_qr_code"),
        )
    }
}

/**
 * 赞赏弹窗内的 GitHub 点星按钮：全宽次按钮（canvas 底 + line 描边），
 * 最小 48dp 触控且允许文字随大字体换行增高；星形图标使用 actionText。
 */
@Composable
fun DonationStarButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MyTokenThemeTokens.colors
    val shape = RoundedCornerShape(MyTokenRadius.inner)
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MyTokenSize.touch)
            .myTokenPressScale(interactionSource, pressedScale = 0.97f)
            .clip(shape)
            .background(colors.canvas)
            .border(1.dp, colors.line, shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = null,
                tint = colors.actionText,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = text,
                style = MyTokenType.label,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
            )
        }
    }
}
