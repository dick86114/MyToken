package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.ProviderId
import androidx.annotation.DrawableRes

/**
 * Provider display names and logo resources. 颜色只来自 MyTokenColors token，
 * 不再提供供应商主题色。
 */
object ProviderCatalog {
    fun displayName(providerId: ProviderId): String = when (providerId) {
        ProviderId.Routin -> "Routin"
        ProviderId.DeepSeek -> "DeepSeek"
        ProviderId.Glm -> "智谱 GLM"
        ProviderId.Volcengine -> "火山方舟"
        ProviderId.NewAPI -> "New API"
        ProviderId.CommandCode -> "Command Code"
        ProviderId.Xiaomi -> "小米 MiMo"
        ProviderId.OpenCode -> "OpenCode"
        ProviderId.StepFun -> "阶跃星辰"
        ProviderId.MiniMax -> "MiniMax"
        ProviderId.OpenDesign -> "OpenDesign"
        ProviderId.Grsai -> "Grsai"
    }

    /** 各供应商官网/控制台地址，与 macOS `ProviderID.defaultConsoleURL` 对齐。 */
    fun consoleUrl(providerId: ProviderId): String? = when (providerId) {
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

    @DrawableRes
    fun logoRes(providerId: ProviderId): Int = when (providerId) {
        ProviderId.Routin -> R.drawable.share_provider_routin_logo
        ProviderId.DeepSeek -> R.drawable.share_provider_deepseek_logo
        ProviderId.Glm -> R.drawable.share_provider_glm_logo
        ProviderId.Volcengine -> R.drawable.share_provider_volcengine_logo
        ProviderId.NewAPI -> R.drawable.share_provider_newapi_logo
        ProviderId.CommandCode -> R.drawable.share_provider_commandcode_logo
        ProviderId.Xiaomi -> R.drawable.share_provider_xiaomi_logo
        ProviderId.OpenCode -> R.drawable.share_provider_opencode_logo
        ProviderId.StepFun -> R.drawable.share_provider_stepfun_logo
        ProviderId.MiniMax -> R.drawable.share_provider_minimax_logo
        ProviderId.OpenDesign -> R.drawable.share_provider_opendesign_logo
        ProviderId.Grsai -> R.drawable.share_provider_grsai_logo
    }
}
