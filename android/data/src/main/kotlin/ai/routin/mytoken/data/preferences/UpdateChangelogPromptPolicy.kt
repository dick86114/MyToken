package ai.routin.mytoken.data.preferences

/** 更新后更新日志弹窗的领取结果：展示（可能带上一版本名）或静默跳过。 */
sealed interface UpdateChangelogClaimResult {
    /** 展示当前版本的更新日志；[previousVersionName] 用于副标题「自 vX 以来的更新」。 */
    data class Show(val previousVersionName: String?) : UpdateChangelogClaimResult

    /** 全新安装、同版本重开、降级或当前版本无效：不展示。 */
    data object Skip : UpdateChangelogClaimResult
}

/**
 * 更新后首次启动展示当前版本更新日志的判定规则（纯函数，便于单测）。
 *
 * - 全新安装（含时间戳未知）：不弹，静默写入当前版本基线；
 * - 老用户升级到首个带此功能的版本（无存储基线但判定为升级）：弹一次，上一版本为 null；
 * - 每次 `currentVersionCode > storedVersionCode` 升级弹一次；
 * - 同版本启动/重建/进程重开不重弹；降级静默更新基线；
 * - `currentVersionCode <= 0` 直接跳过且不写基线（避免写入 0 导致下次误判）。
 */
object UpdateChangelogPromptPolicy {

    /** `firstInstallTime` 与 `lastUpdateTime` 的容差：10 秒内视为同一次全新安装。 */
    const val FRESH_INSTALL_TOLERANCE_MILLIS = 10_000L

    fun isFreshInstall(firstInstallTime: Long, lastUpdateTime: Long): Boolean =
        firstInstallTime <= 0L ||
            lastUpdateTime <= 0L ||
            kotlin.math.abs(lastUpdateTime - firstInstallTime) <= FRESH_INSTALL_TOLERANCE_MILLIS

    fun decide(
        storedVersionCode: Long?,
        storedVersionName: String?,
        currentVersionCode: Long,
        isFreshInstall: Boolean,
    ): UpdateChangelogClaimResult {
        if (currentVersionCode <= 0L) return UpdateChangelogClaimResult.Skip
        val previousName = storedVersionName?.takeIf { it.isNotBlank() }
        return when {
            storedVersionCode == null ->
                if (isFreshInstall) {
                    UpdateChangelogClaimResult.Skip
                } else {
                    UpdateChangelogClaimResult.Show(previousVersionName = null)
                }

            storedVersionCode == currentVersionCode -> UpdateChangelogClaimResult.Skip

            storedVersionCode < currentVersionCode ->
                UpdateChangelogClaimResult.Show(previousVersionName = previousName)

            // 降级/回退：不弹，但仍把基线更新为当前版本，下次正常升级可再次触发。
            else -> UpdateChangelogClaimResult.Skip
        }
    }

    /** 只有有效的当前版本才写入基线；`<= 0` 时不写。 */
    fun shouldWriteBaseline(currentVersionCode: Long): Boolean = currentVersionCode > 0L
}
