package ai.routin.mytoken.core.alerts

import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageHealthThresholds
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.usage.CredentialUsageState
import ai.routin.mytoken.domain.usage.RefreshStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val resetClockFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** Severity of an alert, mirroring the macOS `AlertLevel`. */
enum class AlertLevel { Low, High }

/**
 * Notification thresholds (percent of quota). Defaults mirror the shared health
 * contract (80% warning / 95% critical), but the Settings screen may override them
 * independently of the home-screen colors. Per-credential overrides are supported
 * by [MetricAlertSettings].
 */
data class AlertThresholds(val lowPercent: Int, val highPercent: Int) {
    init {
        require(lowPercent in MIN_PERCENT..MAX_PERCENT) { "lowPercent must be in 1..99" }
        require(highPercent in MIN_PERCENT..MAX_PERCENT) { "highPercent must be in 1..99" }
        require(lowPercent < highPercent) { "lowPercent must be lower than highPercent" }
    }

    companion object {
        const val MIN_PERCENT = 1
        const val MAX_PERCENT = 99
        val DEFAULT = AlertThresholds(
            lowPercent = UsageHealthThresholds.WARNING_USED_PERCENT,
            highPercent = UsageHealthThresholds.CRITICAL_USED_PERCENT,
        )
    }
}

data class MetricAlertSettings(
    val thresholds: AlertThresholds = AlertThresholds.DEFAULT,
    val perCredential: Map<UUID, AlertThresholds> = emptyMap(),
)

/**
 * Deduplication key for "notify once" semantics: one threshold crossing per
 * credential × metric × window × threshold. Serializable for DataStore persistence.
 */
data class AlertWindowKey(
    val credentialId: UUID,
    val metricId: String,
    val windowIdentifier: String,
    val threshold: Int,
) {
    fun encoded(): String = "$credentialId|$metricId|$windowIdentifier|$threshold"

    companion object {
        fun decode(value: String): AlertWindowKey? {
            val parts = value.split("|")
            if (parts.size != 4) return null
            return runCatching {
                AlertWindowKey(
                    credentialId = UUID.fromString(parts[0]),
                    metricId = parts[1],
                    windowIdentifier = parts[2],
                    threshold = parts[3].toInt(),
                )
            }.getOrNull()
        }
    }
}

/** Notification bookkeeping carried between evaluations. */
data class AlertNotificationState(
    val triggeredWindows: Set<AlertWindowKey> = emptySet(),
    val invalidNotifiedCredentials: Set<UUID> = emptySet(),
)

/**
 * Persists [AlertNotificationState] so "notify once" survives process restarts
 * (a periodic worker may run in a cold process). DataStore-backed in :data.
 */
interface AlertStateStore {
    suspend fun load(): AlertNotificationState
    suspend fun save(state: AlertNotificationState)
}

enum class MetricAlertSource { UsedPercent, RemainingPercent, HealthState }

/**
 * A usage alert ready to post. Carries only alias, provider and redacted metric
 * values — never secrets or raw request payloads.
 */
data class MetricAlert(
    val credentialId: UUID,
    val credentialName: String,
    val providerId: ProviderId,
    val metricId: String,
    val metricLabel: String,
    val source: MetricAlertSource,
    val level: AlertLevel,
    val percent: Double,
    val windowEnd: Instant?,
    val currencyCode: String?,
) {
    /** Notification title: severity for quota alerts, balance/status wording for health alerts. */
    val notificationTitle: String
        get() = when {
            isBalanceHealthAlert ->
                if (level == AlertLevel.High) "余额已用尽" else "余额偏低"
            source == MetricAlertSource.HealthState -> "凭证状态异常"
            level == AlertLevel.High -> "用量已达上限"
            else -> "用量接近上限"
        }

    fun notificationBody(timeZone: ZoneId = ZoneId.systemDefault()): String {
        val base = when (source) {
            MetricAlertSource.UsedPercent ->
                "$credentialName · $metricLabel · ${formattedPercent()}% 已用"
            MetricAlertSource.RemainingPercent ->
                "$credentialName · $metricLabel · 剩余 ${formattedPercent()}%"
            MetricAlertSource.HealthState ->
                if (isBalanceHealthAlert) {
                    "$credentialName · " +
                        if (level == AlertLevel.High) "余额已用尽" else "余额偏低"
                } else {
                    val label = metricLabel.trim()
                    // 状态类指标的 label 常已含「状态」（账户状态/订阅状态），避免拼出「状态状态异常」。
                    val anomaly = if (label.endsWith("状态")) "${label}异常" else "${label}状态异常"
                    "$credentialName · $anomaly"
                }
        }
        if (source == MetricAlertSource.HealthState || windowEnd == null) return base
        val formatter = resetClockFormatter.withZone(timeZone)
        return "$base，窗口将在 ${formatter.format(windowEnd)} 重置"
    }

    private val isBalanceHealthAlert: Boolean
        get() = source == MetricAlertSource.HealthState &&
            (currencyCode != null || metricLabel.contains("余额"))

    private fun formattedPercent(): String {
        val rounded = percent.toInt()
        return if (percent - rounded == 0.0) {
            rounded.toString()
        } else {
            String.format(java.util.Locale.US, "%.1f", percent)
        }
    }
}

/** A credential whose authentication failed and needs user action. */
data class InvalidCredentialAlert(
    val credentialId: UUID,
    val credentialName: String,
    val providerId: ProviderId,
    val reason: String?,
) {
    fun notificationBody(): String {
        val provider = providerDisplayName(providerId)
        val reasonText = reason?.let { "：$it" } ?: ""
        return "「$credentialName」($provider) 认证失败，请更新凭证$reasonText"
    }
}

data class MetricAlertEvaluation(
    val usageAlerts: List<MetricAlert>,
    val invalidCredentialAlerts: List<InvalidCredentialAlert>,
    val state: AlertNotificationState,
)

/**
 * Pure threshold evaluation ported from the macOS `AlertEvaluator` (simplified to
 * the Android metric model):
 * - usedQuota → percent ≥ the configured low/high thresholds (default 80/95)
 * - remainingQuota → mirrored percent ≤ (100 − low)/(100 − high)
 * - balance / status metrics → health-state (warning/critical/unavailable) alerts
 * - authentication failures → invalid-credential alerts (once, re-armed on recovery);
 *   the notify-once marker is only written when the user's
 *   [MetricAlertEvaluator.evaluate] `credentialFailureAlertsEnabled` switch allows
 *   delivery, so a failure while the switch is off still alerts after it is enabled
 *
 * "Notify once" is tracked per [AlertWindowKey]: a crossing notifies once per window
 * (windowed metrics re-arm on the next window); windowless percent metrics re-arm
 * once the percent falls back below the threshold (i.e. after a reset).
 */
class MetricAlertEvaluator {

    fun evaluate(
        credential: Credential,
        usageState: CredentialUsageState?,
        settings: MetricAlertSettings,
        previousState: AlertNotificationState,
        credentialFailureAlertsEnabled: Boolean = true,
    ): MetricAlertEvaluation {
        val triggered = previousState.triggeredWindows.toMutableSet()
        var invalidNotified = previousState.invalidNotifiedCredentials
        val usageAlerts = mutableListOf<MetricAlert>()
        val invalidAlerts = mutableListOf<InvalidCredentialAlert>()

        val thresholds = settings.perCredential[credential.id] ?: settings.thresholds
        val snapshot = usageState?.snapshot
        if (usageState?.status == RefreshStatus.Ready && snapshot != null) {
            for (metric in snapshot.metrics) {
                evaluateMetric(credential, metric, thresholds, triggered, usageAlerts)
            }
        }

        val error = usageState?.error
        when {
            // The notify-once marker is only written when the alert can actually be
            // delivered: a failure while the switch is off must not be swallowed once
            // the user later enables the switch (they still get the next evaluation's
            // alert while the credential is still failing).
            usageState?.status == RefreshStatus.Failed &&
                error is AppError.Authentication &&
                credentialFailureAlertsEnabled -> {
                if (credential.id !in invalidNotified) {
                    invalidNotified = invalidNotified + credential.id
                    invalidAlerts += InvalidCredentialAlert(
                        credentialId = credential.id,
                        credentialName = credential.name,
                        providerId = credential.providerId,
                        reason = error.message,
                    )
                }
            }
            usageState?.status == RefreshStatus.Ready || usageState?.status == RefreshStatus.Disabled -> {
                // Recovery or deliberate disable re-arms the invalid-credential alert.
                invalidNotified = invalidNotified - credential.id
            }
        }

        return MetricAlertEvaluation(
            usageAlerts = usageAlerts,
            invalidCredentialAlerts = invalidAlerts,
            state = AlertNotificationState(triggered, invalidNotified),
        )
    }

    private data class ThresholdMatch(
        val key: Int,
        val level: AlertLevel,
        val matched: Boolean,
        val displayPercent: Int,
        val source: MetricAlertSource,
    )

    private fun evaluateMetric(
        credential: Credential,
        metric: UsageMetric,
        thresholds: AlertThresholds,
        triggered: MutableSet<AlertWindowKey>,
        output: MutableList<MetricAlert>,
    ) {
        val percent = percentOf(metric)
        val matches = matchesFor(metric, thresholds, percent) ?: return
        if (matches.isEmpty()) return

        val windowIdentifier = metric.windowEnd?.epochSecond?.toString() ?: metric.id

        // Drop bookkeeping for windows that no longer exist.
        triggered.removeAll {
            it.credentialId == credential.id && it.metricId == metric.id &&
                it.windowIdentifier != windowIdentifier
        }

        val matched = matches.filter { it.matched }
        if (matched.isEmpty()) {
            // Windowless metrics re-arm as soon as the value falls back below.
            if (metric.windowEnd == null) {
                matches.forEach { match ->
                    triggered.remove(AlertWindowKey(credential.id, metric.id, windowIdentifier, match.key))
                }
            }
            return
        }

        val keyFor: (ThresholdMatch) -> AlertWindowKey = { match ->
            AlertWindowKey(credential.id, metric.id, windowIdentifier, match.key)
        }
        val newlyReached = matched.filterNot { keyFor(it) in triggered }
        if (newlyReached.isEmpty()) return

        if (metric.windowEnd == null) {
            // Re-arm the thresholds that are no longer matched.
            matches.filterNot { it.matched }.forEach { match -> triggered.remove(keyFor(match)) }
        }
        newlyReached.forEach { triggered += keyFor(it) }

        val highest = newlyReached.maxBy { if (it.level == AlertLevel.High) 1 else 0 }
        output += MetricAlert(
            credentialId = credential.id,
            credentialName = credential.name,
            providerId = credential.providerId,
            metricId = metric.id,
            metricLabel = metric.label,
            source = highest.source,
            level = highest.level,
            percent = if (highest.source == MetricAlertSource.HealthState) 0.0 else percent ?: 0.0,
            windowEnd = metric.windowEnd,
            currencyCode = metric.currencyCode,
        )
    }

    /** Returns the usage percent for quota-based metrics; health-state metrics have none. */
    private fun percentOf(metric: UsageMetric): Double? {
        if (metric.semantic != UsageMetricSemantic.UsedQuota &&
            metric.semantic != UsageMetricSemantic.RemainingQuota
        ) {
            return null
        }
        val numerator = if (metric.semantic == UsageMetricSemantic.RemainingQuota) {
            metric.remaining ?: metric.used
        } else {
            metric.used ?: metric.remaining
        } ?: return null
        val limit = metric.limit ?: return null
        if (limit.signum() <= 0) return null
        return numerator.toDouble() / limit.toDouble() * 100.0
    }

    private fun matchesFor(
        metric: UsageMetric,
        thresholds: AlertThresholds,
        percent: Double?,
    ): List<ThresholdMatch>? = when (metric.semantic) {
        UsageMetricSemantic.UsedQuota -> {
            val value = percent ?: return null
            listOf(
                ThresholdMatch(
                    key = thresholds.lowPercent,
                    level = AlertLevel.Low,
                    matched = value >= thresholds.lowPercent,
                    displayPercent = thresholds.lowPercent,
                    source = MetricAlertSource.UsedPercent,
                ),
                ThresholdMatch(
                    key = thresholds.highPercent,
                    level = AlertLevel.High,
                    matched = value >= thresholds.highPercent,
                    displayPercent = thresholds.highPercent,
                    source = MetricAlertSource.UsedPercent,
                ),
            )
        }
        UsageMetricSemantic.RemainingQuota -> {
            val value = percent ?: return null
            val lowRemaining = 100 - thresholds.lowPercent
            val highRemaining = 100 - thresholds.highPercent
            listOf(
                ThresholdMatch(
                    key = thresholds.lowPercent,
                    level = AlertLevel.Low,
                    matched = value <= lowRemaining,
                    displayPercent = lowRemaining,
                    source = MetricAlertSource.RemainingPercent,
                ),
                ThresholdMatch(
                    key = thresholds.highPercent,
                    level = AlertLevel.High,
                    matched = value <= highRemaining,
                    displayPercent = highRemaining,
                    source = MetricAlertSource.RemainingPercent,
                ),
            )
        }
        UsageMetricSemantic.Balance, UsageMetricSemantic.Status -> {
            // Balance/status alerts are health-state based:
            // - Warning → Low「余额偏低」/状态异常；
            // - Critical/Unavailable → High「余额已用尽」，并使用独立 key 让
            //   Warning → Critical/Unavailable 在同窗口内升级提醒。
            val unhealthy = metric.healthState in UNHEALTHY_STATES
            val critical = metric.healthState in CRITICAL_HEALTH_STATES
            listOf(
                ThresholdMatch(
                    key = HEALTH_WARNING_KEY,
                    level = AlertLevel.Low,
                    matched = unhealthy,
                    displayPercent = 0,
                    source = MetricAlertSource.HealthState,
                ),
                ThresholdMatch(
                    key = HEALTH_CRITICAL_KEY,
                    level = AlertLevel.High,
                    matched = critical,
                    displayPercent = 0,
                    source = MetricAlertSource.HealthState,
                ),
            )
        }
        UsageMetricSemantic.Value -> null
    }

    private companion object {
        val UNHEALTHY_STATES = setOf(
            UsageMetricHealthState.Warning,
            UsageMetricHealthState.Critical,
            UsageMetricHealthState.Unavailable,
        )
        val CRITICAL_HEALTH_STATES = setOf(
            UsageMetricHealthState.Critical,
            UsageMetricHealthState.Unavailable,
        )
        // Threshold keys stay outside the 1..99 alert-percent range; 0 remains
        // compatible with previously persisted warning-only bookkeeping.
        const val HEALTH_WARNING_KEY = 0
        const val HEALTH_CRITICAL_KEY = 100
    }
}

/** Display names mirrored from :feature-home's ProviderCatalog (kept dependency-free). */
fun providerDisplayName(providerId: ProviderId): String = when (providerId) {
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
