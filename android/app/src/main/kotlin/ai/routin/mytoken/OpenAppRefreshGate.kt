package ai.routin.mytoken

/**
 * 「打开应用刷新」每次进程只允许触发一次。
 *
 * Activity 因旋转屏幕、折叠屏展开等配置变化重建时，MyTokenApp 会重新组合并把
 * `settingsState.isLoading` 再走一遍 true → false；若只看设置是否加载完成，就会
 * 误判为一次新的启动并触发全量刷新。把消费标记挂在 Application 级的 AppGraph 上，
 * 配置变化不会重置它，只有进程真正重启才会重新获得一次机会。
 */
internal class OpenAppRefreshGate {

    private var consumed = false

    /** 返回本次是否应执行打开应用刷新；无论开关是否开启，每次进程只消费一次。 */
    fun consume(enabled: Boolean): Boolean {
        if (consumed) return false
        consumed = true
        return enabled
    }
}
