package ai.routin.mytoken.core.alerts

import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.CredentialUsageState
import ai.routin.mytoken.domain.usage.RefreshStatus
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM coverage of the threshold semantics ported from the macOS
 * AlertEvaluator / MetricAlertRuleResolver: shared 80/95 defaults, per-credential
 * overrides, notify-once with re-arm on reset, and invalid-credential alerts.
 */
class MetricAlertEvaluatorTest {

    private val evaluator = MetricAlertEvaluator()
    private val credentialId = UUID.fromString("00000000-0000-0000-0000-000000000001")

    // ---- helpers ------------------------------------------------------------

    private fun credential(
        name: String = "测试凭证",
        providerId: ProviderId = ProviderId.Routin,
    ) = Credential(
        id = credentialId,
        providerId = providerId,
        credentialKind = CredentialKind.BearerApiKey,
        name = name,
    )

    private fun quotaMetric(
        id: String = "m1",
        label: String = "日用量",
        used: BigDecimal,
        limit: BigDecimal,
        windowEnd: Instant? = Instant.parse("2026-09-07T16:00:00Z"),
        semantic: UsageMetricSemantic = UsageMetricSemantic.UsedQuota,
    ) = UsageMetric(
        id = id,
        label = label,
        used = used,
        limit = limit,
        remaining = limit - used,
        unit = UsageMetricUnit.Currency,
        windowStart = null,
        windowEnd = windowEnd,
        presentation = UsageMetricPresentation.Progress,
        semantic = semantic,
        currencyCode = "USD",
    )

    private fun readyState(vararg metrics: UsageMetric) = CredentialUsageState(
        status = RefreshStatus.Ready,
        snapshot = UsageSnapshot(
            credentialId = credentialId,
            fetchedAt = Instant.parse("2026-09-07T12:00:00Z"),
            metrics = metrics.toList(),
        ),
    )

    private val emptyState = AlertNotificationState()

    @Test
    fun providerDisplayNamesIncludeGrsai() {
        assertEquals("Grsai", providerDisplayName(ProviderId.Grsai))
    }

    // ---- used-percent thresholds --------------------------------------------

    @Test
    fun defaultThresholdsMatchSharedContract() {
        assertEquals(80, AlertThresholds.DEFAULT.lowPercent)
        assertEquals(95, AlertThresholds.DEFAULT.highPercent)
    }

    @Test
    fun usedQuotaBelowLowThresholdProducesNoAlert() {
        val evaluation = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("12"), limit = BigDecimal("100"))),
            MetricAlertSettings(),
            emptyState,
        )
        assertTrue(evaluation.usageAlerts.isEmpty())
    }

    @Test
    fun usedQuotaAtLowThresholdFiresLowAlert() {
        val evaluation = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("82"), limit = BigDecimal("100"))),
            MetricAlertSettings(),
            emptyState,
        )
        val alert = evaluation.usageAlerts.single()
        assertEquals(AlertLevel.Low, alert.level)
        assertEquals(82.0, alert.percent, 0.001)
        assertEquals("日用量", alert.metricLabel)
        assertEquals("测试凭证", alert.credentialName)
        assertEquals(ProviderId.Routin, alert.providerId)
        assertEquals(MetricAlertSource.UsedPercent, alert.source)
    }

    @Test
    fun usedQuotaAtHighThresholdFiresHighAlert() {
        val evaluation = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("96"), limit = BigDecimal("100"))),
            MetricAlertSettings(),
            emptyState,
        )
        val alert = evaluation.usageAlerts.single()
        assertEquals(AlertLevel.High, alert.level)
    }

    @Test
    fun crossingBothThresholdsFiresOnlyTheHighest() {
        // 0 -> 96 skips past 80 and 95 in one refresh: only the High alert is emitted.
        val evaluation = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("96"), limit = BigDecimal("100"))),
            MetricAlertSettings(),
            emptyState,
        )
        assertEquals(listOf(AlertLevel.High), evaluation.usageAlerts.map { it.level })
        // Both thresholds are marked triggered so a later 85% refresh does not re-notify Low.
        val second = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("85"), limit = BigDecimal("100"))),
            MetricAlertSettings(),
            evaluation.state,
        )
        assertTrue(second.usageAlerts.isEmpty())
    }

    @Test
    fun alertNotifiesOnlyOnceUntilThresholdFallsBackBelow() {
        val settings = MetricAlertSettings()
        // Windowless metric: re-arm happens when the percent falls back below.
        fun metric(used: String) = quotaMetric(
            used = BigDecimal(used),
            limit = BigDecimal("100"),
            windowEnd = null,
        )
        val first = evaluator.evaluate(credential(), readyState(metric("85")), settings, emptyState)
        assertEquals(1, first.usageAlerts.size)

        // Same window, still above threshold: no repeat notification.
        val second = evaluator.evaluate(credential(), readyState(metric("90")), settings, first.state)
        assertTrue(second.usageAlerts.isEmpty())

        // Reset: usage drops back below 80% — the threshold re-arms.
        val reset = evaluator.evaluate(credential(), readyState(metric("20")), settings, second.state)
        assertTrue(reset.usageAlerts.isEmpty())
        assertTrue(reset.state.triggeredWindows.isEmpty())

        val rearmed = evaluator.evaluate(credential(), readyState(metric("85")), settings, reset.state)
        assertEquals(1, rearmed.usageAlerts.size)
    }

    @Test
    fun newWindowReArmsWindowedMetric() {
        val settings = MetricAlertSettings()
        val windowOne = Instant.parse("2026-09-07T16:00:00Z")
        val windowTwo = Instant.parse("2026-09-08T16:00:00Z")
        val first = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("96"), limit = BigDecimal("100"), windowEnd = windowOne)),
            settings,
            emptyState,
        )
        assertEquals(1, first.usageAlerts.size)

        // Same window, still above threshold → silent.
        val repeat = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("97"), limit = BigDecimal("100"), windowEnd = windowOne)),
            settings,
            first.state,
        )
        assertTrue(repeat.usageAlerts.isEmpty())

        // Next window: fresh threshold, notifies again.
        val nextWindow = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("96"), limit = BigDecimal("100"), windowEnd = windowTwo)),
            settings,
            repeat.state,
        )
        assertEquals(1, nextWindow.usageAlerts.size)
    }

    @Test
    fun customThresholdsReplaceDefaults() {
        val settings = MetricAlertSettings(thresholds = AlertThresholds(lowPercent = 70, highPercent = 90))
        val evaluation = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("75"), limit = BigDecimal("100"))),
            settings,
            emptyState,
        )
        assertEquals(AlertLevel.Low, evaluation.usageAlerts.single().level)
    }

    @Test
    fun perCredentialOverrideWinsOverGlobal() {
        val settings = MetricAlertSettings(
            thresholds = AlertThresholds.DEFAULT,
            perCredential = mapOf(credentialId to AlertThresholds(lowPercent = 20, highPercent = 90)),
        )
        // 30% is below the global low (80) but above the per-credential override (20).
        val evaluation = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("30"), limit = BigDecimal("100"))),
            settings,
            emptyState,
        )
        assertEquals(AlertLevel.Low, evaluation.usageAlerts.single().level)
    }

    @Test
    fun otherCredentialsAreNotAffectedByOverride() {
        val settings = MetricAlertSettings(
            thresholds = AlertThresholds.DEFAULT,
            perCredential = mapOf(UUID.fromString("00000000-0000-0000-0000-000000000002") to AlertThresholds(20, 90)),
        )
        val evaluation = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("30"), limit = BigDecimal("100"))),
            settings,
            emptyState,
        )
        assertTrue(evaluation.usageAlerts.isEmpty())
    }

    // ---- remaining-percent thresholds ---------------------------------------

    @Test
    fun remainingQuotaMirrorsUsedThresholds() {
        // remaining 18% <= (100 - 80): Low alert with "剩余低于 80%" semantics.
        val low = evaluator.evaluate(
            credential(),
            readyState(
                quotaMetric(
                    id = "m2",
                    used = BigDecimal("82"),
                    limit = BigDecimal("100"),
                    semantic = UsageMetricSemantic.RemainingQuota,
                ),
            ),
            MetricAlertSettings(),
            emptyState,
        )
        val lowAlert = low.usageAlerts.single()
        assertEquals(AlertLevel.Low, lowAlert.level)
        assertEquals(MetricAlertSource.RemainingPercent, lowAlert.source)
        assertEquals(18.0, lowAlert.percent, 0.001)

        // remaining 4% <= (100 - 95): High alert.
        val high = evaluator.evaluate(
            credential(),
            readyState(
                quotaMetric(
                    id = "m2",
                    used = BigDecimal("96"),
                    limit = BigDecimal("100"),
                    semantic = UsageMetricSemantic.RemainingQuota,
                ),
            ),
            MetricAlertSettings(),
            emptyState,
        )
        assertEquals(AlertLevel.High, high.usageAlerts.single().level)
    }

    // ---- health-state metrics (balance / status) ----------------------------

    @Test
    fun unhealthyBalanceMetricFiresHealthAlertOnceAndReArms() {
        fun balanceMetric(health: UsageMetricHealthState) = UsageMetric(
            id = "balance",
            label = "余额",
            value = BigDecimal("1.5"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Balance,
            semantic = UsageMetricSemantic.Balance,
            currencyCode = "CNY",
            healthState = health,
        )

        val warning = evaluator.evaluate(
            credential(),
            readyState(balanceMetric(UsageMetricHealthState.Warning)),
            MetricAlertSettings(),
            emptyState,
        )
        val alert = warning.usageAlerts.single()
        assertEquals(MetricAlertSource.HealthState, alert.source)
        assertEquals(AlertLevel.Low, alert.level)

        val repeat = evaluator.evaluate(
            credential(),
            readyState(balanceMetric(UsageMetricHealthState.Warning)),
            MetricAlertSettings(),
            warning.state,
        )
        assertTrue(repeat.usageAlerts.isEmpty())

        val recovered = evaluator.evaluate(
            credential(),
            readyState(balanceMetric(UsageMetricHealthState.Normal)),
            MetricAlertSettings(),
            repeat.state,
        )
        assertTrue(recovered.usageAlerts.isEmpty())

        val rearmed = evaluator.evaluate(
            credential(),
            readyState(balanceMetric(UsageMetricHealthState.Critical)),
            MetricAlertSettings(),
            recovered.state,
        )
        assertEquals(1, rearmed.usageAlerts.size)
    }

    // ---- degenerate metric values -------------------------------------------

    @Test
    fun metricWithoutLimitIsSkipped() {
        val metric = UsageMetric(
            id = "m3",
            label = "状态",
            unit = UsageMetricUnit.Request,
            presentation = UsageMetricPresentation.Value,
            semantic = UsageMetricSemantic.Value,
        )
        val evaluation = evaluator.evaluate(credential(), readyState(metric), MetricAlertSettings(), emptyState)
        assertTrue(evaluation.usageAlerts.isEmpty())
    }

    @Test
    fun zeroLimitIsSkipped() {
        val evaluation = evaluator.evaluate(
            credential(),
            readyState(quotaMetric(used = BigDecimal("0"), limit = BigDecimal("0"))),
            MetricAlertSettings(),
            emptyState,
        )
        assertTrue(evaluation.usageAlerts.isEmpty())
    }

    @Test
    fun missingSnapshotProducesNoAlerts() {
        val evaluation = evaluator.evaluate(
            credential(),
            CredentialUsageState(status = RefreshStatus.Loading),
            MetricAlertSettings(),
            emptyState,
        )
        assertTrue(evaluation.usageAlerts.isEmpty())
        assertTrue(evaluation.invalidCredentialAlerts.isEmpty())
    }

    // ---- invalid credential alerts ------------------------------------------

    private fun failedState(error: AppError) = CredentialUsageState(
        status = RefreshStatus.Failed,
        error = error,
    )

    @Test
    fun authenticationFailureNotifiesCredentialInvalidOnce() {
        val first = evaluator.evaluate(
            credential(name = "Routin 主号"),
            failedState(AppError.Authentication("凭证已失效")),
            MetricAlertSettings(),
            emptyState,
        )
        val alert = first.invalidCredentialAlerts.single()
        assertEquals(credentialId, alert.credentialId)
        assertEquals("Routin 主号", alert.credentialName)
        assertEquals("凭证已失效", alert.reason)

        val repeat = evaluator.evaluate(
            credential(name = "Routin 主号"),
            failedState(AppError.Authentication("凭证已失效")),
            MetricAlertSettings(),
            first.state,
        )
        assertTrue(repeat.invalidCredentialAlerts.isEmpty())
    }

    @Test
    fun nonAuthenticationFailureDoesNotNotifyInvalidCredential() {
        val evaluation = evaluator.evaluate(
            credential(),
            failedState(AppError.Network("连接超时")),
            MetricAlertSettings(),
            emptyState,
        )
        assertTrue(evaluation.invalidCredentialAlerts.isEmpty())
    }

    @Test
    fun failureWhileSwitchOffAlertsOnceTheSwitchIsTurnedOn() {
        // Switch off: no alert emitted and no notify-once marker written.
        val off = evaluator.evaluate(
            credential(),
            failedState(AppError.Authentication("凭证已失效")),
            MetricAlertSettings(),
            emptyState,
            credentialFailureAlertsEnabled = false,
        )
        assertTrue(off.invalidCredentialAlerts.isEmpty())
        assertTrue(off.state.invalidNotifiedCredentials.isEmpty())

        // Still failing, switch now on: the alert fires (exactly once).
        val on = evaluator.evaluate(
            credential(),
            failedState(AppError.Authentication("凭证已失效")),
            MetricAlertSettings(),
            off.state,
            credentialFailureAlertsEnabled = true,
        )
        assertEquals(1, on.invalidCredentialAlerts.size)

        val repeat = evaluator.evaluate(
            credential(),
            failedState(AppError.Authentication("凭证已失效")),
            MetricAlertSettings(),
            on.state,
            credentialFailureAlertsEnabled = true,
        )
        assertTrue(repeat.invalidCredentialAlerts.isEmpty())
    }

    @Test
    fun successfulRefreshReArmsInvalidCredentialAlert() {
        var state = emptyState
        state = evaluator.evaluate(
            credential(), failedState(AppError.Authentication("401")), MetricAlertSettings(), state,
        ).state
        state = evaluator.evaluate(
            credential(), readyState(quotaMetric(used = BigDecimal("10"), limit = BigDecimal("100"))),
            MetricAlertSettings(), state,
        ).state
        assertTrue(state.invalidNotifiedCredentials.isEmpty())

        val rearmed = evaluator.evaluate(
            credential(), failedState(AppError.Authentication("401")), MetricAlertSettings(), state,
        )
        assertEquals(1, rearmed.invalidCredentialAlerts.size)
    }

    // ---- notification text ---------------------------------------------------

    @Test
    fun notificationBodyContainsOnlyAliasMetricAndRedactedPercent() {
        val alert = MetricAlert(
            credentialId = credentialId,
            credentialName = "测试凭证",
            providerId = ProviderId.Routin,
            metricId = "m1",
            metricLabel = "日用量",
            source = MetricAlertSource.UsedPercent,
            level = AlertLevel.High,
            percent = 85.0,
            windowEnd = Instant.parse("2026-09-07T16:00:00Z"),
            currencyCode = "USD",
        )
        val body = alert.notificationBody(java.time.ZoneId.of("UTC"))
        assertEquals("测试凭证 · 日用量 · 85% 已用，窗口将在 16:00 重置", body)
        // No secret-bearing material can appear: the alert model has no such field,
        // but pin the redaction contract against accidental schema growth.
        assertFalse(body.contains("sk-"))
        assertFalse(body.contains("Bearer"))
    }

    @Test
    fun quotaAlertTitlesDescribeWarningVersusLimit() {
        fun alert(level: AlertLevel) = MetricAlert(
            credentialId = credentialId,
            credentialName = "GLM Coding",
            providerId = ProviderId.Glm,
            metricId = "m1",
            metricLabel = "5 小时用量",
            source = MetricAlertSource.UsedPercent,
            level = level,
            percent = 83.0,
            windowEnd = null,
            currencyCode = null,
        )
        assertEquals("用量接近上限", alert(AlertLevel.Low).notificationTitle)
        assertEquals("用量已达上限", alert(AlertLevel.High).notificationTitle)
        assertEquals("GLM Coding · 5 小时用量 · 83% 已用", alert(AlertLevel.Low).notificationBody())
    }

    @Test
    fun usedPercentBodyAppendsWindowResetTime() {
        val alert = MetricAlert(
            credentialId = credentialId,
            credentialName = "测试凭证",
            providerId = ProviderId.Routin,
            metricId = "m1",
            metricLabel = "日用量",
            source = MetricAlertSource.UsedPercent,
            level = AlertLevel.High,
            percent = 85.0,
            windowEnd = Instant.parse("2026-09-07T16:00:00Z"),
            currencyCode = null,
        )
        assertTrue(alert.notificationBody().contains("重置"))
    }

    @Test
    fun remainingPercentBodyUsesRemainingWording() {
        val alert = MetricAlert(
            credentialId = credentialId,
            credentialName = "测试凭证",
            providerId = ProviderId.DeepSeek,
            metricId = "m2",
            metricLabel = "日用量",
            source = MetricAlertSource.RemainingPercent,
            level = AlertLevel.Low,
            percent = 45.0,
            windowEnd = null,
            currencyCode = null,
        )
        assertTrue(alert.notificationBody().contains("剩余 45%"))
    }

    @Test
    fun balanceHealthAlertUsesBalanceWording() {
        fun alert(level: AlertLevel) = MetricAlert(
            credentialId = credentialId,
            credentialName = "测试凭证",
            providerId = ProviderId.Glm,
            metricId = "balance",
            metricLabel = "余额",
            source = MetricAlertSource.HealthState,
            level = level,
            percent = 0.0,
            windowEnd = null,
            currencyCode = "CNY",
        )
        assertEquals("余额偏低", alert(AlertLevel.Low).notificationTitle)
        assertEquals("测试凭证 · 余额偏低", alert(AlertLevel.Low).notificationBody())
        assertEquals("余额已用尽", alert(AlertLevel.High).notificationTitle)
        assertEquals("测试凭证 · 余额已用尽", alert(AlertLevel.High).notificationBody())
    }

    @Test
    fun statusHealthAlertUsesStatusWording() {
        val alert = MetricAlert(
            credentialId = credentialId,
            credentialName = "测试凭证",
            providerId = ProviderId.Glm,
            metricId = "status",
            metricLabel = "订阅",
            source = MetricAlertSource.HealthState,
            level = AlertLevel.Low,
            percent = 0.0,
            windowEnd = null,
            currencyCode = null,
        )
        assertEquals("凭证状态异常", alert.notificationTitle)
        assertEquals("测试凭证 · 订阅状态异常", alert.notificationBody())
    }

    // ---- MiniMax 双模式 --------------------------------------------------------

    @Test
    fun miniMaxPlanPercentWindowFiresQuotaAlert() {
        val evaluation = evaluator.evaluate(
            credential(name = "MiniMax", providerId = ProviderId.MiniMax),
            readyState(
                quotaMetric(
                    id = "five-hour",
                    label = "5 小时用量",
                    used = BigDecimal("96"),
                    limit = BigDecimal("100"),
                ),
            ),
            MetricAlertSettings(),
            emptyState,
        )

        val alert = evaluation.usageAlerts.single()
        assertEquals(AlertLevel.High, alert.level)
        assertEquals(ProviderId.MiniMax, alert.providerId)
        assertEquals("5 小时用量", alert.metricLabel)
        assertEquals(MetricAlertSource.UsedPercent, alert.source)
        assertEquals("用量已达上限", alert.notificationTitle)
    }

    @Test
    fun miniMaxBalanceHealthFiresBalanceAlert() {
        val evaluation = evaluator.evaluate(
            credential(name = "MiniMax Admin", providerId = ProviderId.MiniMax),
            readyState(
                UsageMetric(
                    id = "balance",
                    label = "可用余额",
                    value = BigDecimal("-1"),
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Balance,
                    semantic = UsageMetricSemantic.Balance,
                    currencyCode = "CNY",
                    healthState = UsageMetricHealthState.Critical,
                ),
            ),
            MetricAlertSettings(),
            emptyState,
        )

        val alert = evaluation.usageAlerts.single()
        assertEquals(MetricAlertSource.HealthState, alert.source)
        // Critical 余额应升级为 High 并提示「余额已用尽」，而不是「余额偏低」。
        assertEquals(AlertLevel.High, alert.level)
        assertEquals("余额已用尽", alert.notificationTitle)
        assertEquals("MiniMax Admin · 余额已用尽", alert.notificationBody())
    }

    @Test
    fun balanceHealthStateTableDrivesLevelsUpgradeAndReArm() {
        fun balance(health: UsageMetricHealthState) = UsageMetric(
            id = "balance",
            label = "余额",
            value = BigDecimal("1.5"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Balance,
            semantic = UsageMetricSemantic.Balance,
            currencyCode = "CNY",
            healthState = health,
        )
        fun evaluate(health: UsageMetricHealthState, state: AlertNotificationState) =
            evaluator.evaluate(credential(), readyState(balance(health)), MetricAlertSettings(), state)

        // Normal → Warning: Low。
        val warning = evaluate(UsageMetricHealthState.Warning, emptyState)
        val warningAlert = warning.usageAlerts.single()
        assertEquals(AlertLevel.Low, warningAlert.level)
        assertEquals("余额偏低", warningAlert.notificationTitle)

        // Warning → Critical: 同窗口内升级为 High。
        val critical = evaluate(UsageMetricHealthState.Critical, warning.state)
        val criticalAlert = critical.usageAlerts.single()
        assertEquals(AlertLevel.High, criticalAlert.level)
        assertEquals("余额已用尽", criticalAlert.notificationTitle)

        // Critical → Unavailable: 两个健康态都已是 High 级别，不重复轰炸。
        val unavailable = evaluate(UsageMetricHealthState.Unavailable, critical.state)
        assertTrue(unavailable.usageAlerts.isEmpty())

        // Normal 直接跳到 Critical: 只发一条 High。
        val directCritical = evaluate(UsageMetricHealthState.Critical, emptyState)
        assertEquals(listOf(AlertLevel.High), directCritical.usageAlerts.map { it.level })

        // 恢复 Normal 后两个 key 都重新武装，再次 Critical 会重新提醒。
        val recovered = evaluate(UsageMetricHealthState.Normal, critical.state)
        assertTrue(recovered.usageAlerts.isEmpty())
        val rearmed = evaluate(UsageMetricHealthState.Critical, recovered.state)
        assertEquals(AlertLevel.High, rearmed.usageAlerts.single().level)
    }

    @Test
    fun statusHealthAlertsMapCriticalToHighAndAvoidDuplicatedStatusWording() {
        fun status(label: String, health: UsageMetricHealthState) = UsageMetric(
            id = "status",
            label = label,
            value = BigDecimal.ONE,
            unit = UsageMetricUnit.Boolean_,
            presentation = UsageMetricPresentation.Status,
            semantic = UsageMetricSemantic.Status,
            healthState = health,
        )
        val warning = evaluator.evaluate(
            credential(),
            readyState(status("账户状态", UsageMetricHealthState.Warning)),
            MetricAlertSettings(),
            emptyState,
        )
        val warningAlert = warning.usageAlerts.single()
        assertEquals(AlertLevel.Low, warningAlert.level)
        assertEquals("测试凭证 · 账户状态异常", warningAlert.notificationBody())

        val critical = evaluator.evaluate(
            credential(),
            readyState(status("账户状态", UsageMetricHealthState.Critical)),
            MetricAlertSettings(),
            warning.state,
        )
        val criticalAlert = critical.usageAlerts.single()
        assertEquals(AlertLevel.High, criticalAlert.level)
        assertEquals("测试凭证 · 账户状态异常", criticalAlert.notificationBody())

        val directUnavailable = evaluator.evaluate(
            credential(),
            readyState(status("订阅状态", UsageMetricHealthState.Unavailable)),
            MetricAlertSettings(),
            emptyState,
        )
        assertEquals(AlertLevel.High, directUnavailable.usageAlerts.single().level)
        assertEquals(
            "测试凭证 · 订阅状态异常",
            directUnavailable.usageAlerts.single().notificationBody(),
        )
    }

    // ---- window key encoding --------------------------------------------------

    @Test
    fun alertWindowKeyEncodingRoundTrips() {
        val key = AlertWindowKey(credentialId, "m1", "1788281600", 80)
        assertEquals(key, AlertWindowKey.decode(key.encoded()))
    }

    @Test
    fun alertWindowKeyDecodeRejectsGarbage() {
        assertNull(AlertWindowKey.decode("not-a-key"))
        assertNull(AlertWindowKey.decode("x|y|z|NaN"))
    }

    // ---- threshold validation --------------------------------------------------

    @Test
    fun invalidThresholdsAreRejected() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            AlertThresholds(lowPercent = 80, highPercent = 50)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            AlertThresholds(lowPercent = 0, highPercent = 80)
        }
    }
}
