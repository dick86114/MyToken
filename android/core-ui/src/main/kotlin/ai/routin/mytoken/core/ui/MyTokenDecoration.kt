package ai.routin.mytoken.core.ui

/**
 * 凭证报告票头的装饰方案；与设计稿 `mytoken-decorations.json` 一一对应。
 * 默认 [GUILLOCHE]，与选定主题的票头 token 组合渲染。
 */
enum class MyTokenDecoration(
    val storageValue: String,
    val shortLabel: String,
    val displayName: String,
    val note: String,
) {
    NONE(
        storageValue = "none",
        shortLabel = "现行纯色",
        displayName = "现行纯色",
        note = "仅保留纯色渐变底，作为对照组参考。",
    ),
    GUILLOCHE(
        storageValue = "guilloche",
        shortLabel = "A 精密票券",
        displayName = "A · 精密票券蚀刻",
        note = "表盘同心轨线 + 底部游标刻度 + 虚线齿孔接缝，零模糊高性能，把「凭证券」质感做实。",
    ),
    AURORA(
        storageValue = "aurora",
        shortLabel = "B 极光柔雾",
        displayName = "B · 极光柔雾光晕",
        note = "双层纯矢量径向柔光 + 右侧渐隐微点阵，左侧文字区 0 干扰，轻盈呼吸感。",
    ),
    FACET(
        storageValue = "facet",
        shortLabel = "C 几何切面",
        displayName = "C · 建筑几何切面",
        note = "118° 半透明光面切割 + 右下角大号 MT 暗纹线标 + 仪器角标，硬朗极客硬件风。",
    ),
    CONTOUR(
        storageValue = "contour",
        shortLabel = "D 脉动波纹",
        displayName = "D · 脉动等高波纹",
        note = "三条层叠遥测等高线 + 波峰脉冲锚点 + 轻量化状态微标，体现配额实时流动感。",
    );

    companion object {
        val default: MyTokenDecoration = GUILLOCHE

        /** 旧版本没有该键或值损坏时回落到默认精密票券。 */
        fun fromStorage(value: String?): MyTokenDecoration =
            entries.firstOrNull { it.storageValue == value } ?: default
    }
}
