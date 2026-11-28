package ai.routin.mytoken.core.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

/** 从 Compose 的 Context 里找到宿主 Activity；找不到时返回 null（预览/测试环境）。 */
tailrec fun Context.findMyTokenActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findMyTokenActivity()
    else -> null
}
