package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenMotion

internal const val USAGE_ANALYTICS_GUIDE_PULSE_COUNT = 3

/** 减少动画时不做脉冲，但保留一段静态高亮，足够用户看清目标开关。 */
internal const val USAGE_ANALYTICS_GUIDE_STATIC_HIGHLIGHT_MILLIS = 2_400

/** 高亮窗口与首页定位呼吸保持一致：动效开启时 3 次呼吸，减少动画时退化为静态高亮。 */
internal fun usageAnalyticsGuideHighlightWindowMillis(motionEnabled: Boolean): Int =
    if (motionEnabled) {
        MyTokenMotion.locateHighlightWindowMillis(true, USAGE_ANALYTICS_GUIDE_PULSE_COUNT)
    } else {
        USAGE_ANALYTICS_GUIDE_STATIC_HIGHLIGHT_MILLIS
    }
