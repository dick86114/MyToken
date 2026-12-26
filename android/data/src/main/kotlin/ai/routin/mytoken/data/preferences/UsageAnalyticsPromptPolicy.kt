package ai.routin.mytoken.data.preferences

/**
 * 匿名使用统计引导弹窗的判定规则：
 * 仅当开关未开启且用户从未被弹过（未处理过）时才展示；已开启用户永不打扰。
 */
object UsageAnalyticsPromptPolicy {
    fun shouldShow(analyticsEnabled: Boolean, promptShown: Boolean): Boolean =
        !analyticsEnabled && !promptShown
}
