package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.ProviderLogos
import ai.routin.mytoken.domain.model.ProviderDisplayNames
import ai.routin.mytoken.domain.model.ProviderId
import androidx.annotation.DrawableRes

/**
 * Provider display names and logo resources. 颜色只来自 MyTokenColors token，
 * 不再提供供应商主题色。
 *
 * 显示名唯一真源在 domain 的 [ProviderDisplayNames]，logo 资源与映射归 core-ui 的
 * [ProviderLogos]；本对象保留为薄委托，兼容现有调用点。
 */
object ProviderCatalog {
    fun displayName(providerId: ProviderId): String =
        ProviderDisplayNames.displayName(providerId)

    @DrawableRes
    fun logoRes(providerId: ProviderId): Int = ProviderLogos.logoRes(providerId)

    /**
     * 供应商默认控制台地址（极简卡点击 logo 的兜底目标），与 macOS
     * `ProviderID.defaultConsoleURL` 保持同表；New API 为自建服务，无默认地址，
     * 只使用凭证自己配置的官网地址。
     */
    fun defaultConsoleUrl(providerId: ProviderId): String? = when (providerId) {
        ProviderId.Routin -> "https://routin.ai/dashboard"
        ProviderId.DeepSeek -> "https://platform.deepseek.com"
        ProviderId.Glm -> "https://open.bigmodel.cn"
        ProviderId.Volcengine -> "https://console.volcengine.com/ark"
        ProviderId.NewAPI -> null
        ProviderId.CommandCode -> "https://commandcode.ai"
        ProviderId.Xiaomi -> "https://platform.xiaomimimo.com"
        ProviderId.OpenCode -> "https://opencode.ai/console"
        ProviderId.StepFun -> "https://platform.stepfun.com"
        ProviderId.MiniMax -> "https://platform.minimax.cn"
        ProviderId.OpenDesign -> "https://open-design.ai"
        ProviderId.Grsai -> "https://grsai.com"
    }
}
