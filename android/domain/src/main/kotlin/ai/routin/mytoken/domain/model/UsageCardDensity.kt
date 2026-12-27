package ai.routin.mytoken.domain.model

/** 凭证卡片信息密度；安卓本地偏好，不同步到 Mac。 */
enum class UsageCardDensity {
    /** 极简单行：一行展示头像、别名、刷新与短横条用量列（第三档）。 */
    MINIMAL,
    COMPACT,
    FULL,
}
