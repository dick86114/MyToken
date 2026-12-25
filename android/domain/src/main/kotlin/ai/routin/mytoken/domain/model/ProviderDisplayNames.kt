package ai.routin.mytoken.domain.model

/**
 * 供应商显示名的唯一真源（首页、凭证页、服务端同步、通知与小组件共用）。
 * 保持 when 枚举 O(1) 分发，不引入每调用 Map/List 分配。
 */
object ProviderDisplayNames {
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
}
