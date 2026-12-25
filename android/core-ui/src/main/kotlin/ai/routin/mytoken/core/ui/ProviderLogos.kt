package ai.routin.mytoken.core.ui

import ai.routin.mytoken.domain.model.ProviderId
import androidx.annotation.DrawableRes

/** 供应商 logo 资源唯一映射；12 家 drawable 统一归 core-ui 存放。 */
object ProviderLogos {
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
