package ai.routin.mytoken.widget

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** 测试夹具：全部虚构数据，不含真实凭证/密钥。 */
internal object WidgetTestFixtures {
    val NOW: Long = Instant.parse("2026-12-30T12:00:00Z").toEpochMilli()
    val FETCHED: Long = NOW - 10 * 60 * 1000L

    fun credential(
        providerId: ProviderId = ProviderId.Glm,
        name: String = "GLM Coding Max",
        id: UUID = UUID.nameUUIDFromBytes(name.toByteArray()),
        enabled: Boolean = true,
        sortOrder: Int = 0,
    ): Credential = Credential(
        id = id,
        providerId = providerId,
        credentialKind = CredentialKind.ApiKey,
        name = name,
        isEnabled = enabled,
        sortOrder = sortOrder,
    )

    fun progress(
        id: String,
        label: String,
        percent: Number,
        resetAt: Instant? = Instant.ofEpochMilli(NOW + 3 * 3600_000L + 7 * 60_000L),
        health: UsageMetricHealthState = UsageMetricHealthState.Normal,
    ): UsageMetric = UsageMetric(
        id = id,
        label = label,
        used = BigDecimal.valueOf(percent.toDouble()),
        limit = BigDecimal.valueOf(100),
        remaining = BigDecimal.valueOf(100 - percent.toDouble()),
        unit = UsageMetricUnit.Token,
        windowEnd = resetAt,
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = health,
    )

    fun balance(
        value: String,
        currency: String = "CNY",
        label: String = "余额",
    ): UsageMetric = UsageMetric(
        id = "balance",
        label = label,
        value = BigDecimal(value),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Balance,
        semantic = UsageMetricSemantic.Balance,
        currencyCode = currency,
        healthState = UsageMetricHealthState.Normal,
    )

    fun valueMetric(
        id: String,
        label: String,
        value: String,
        unit: UsageMetricUnit = UsageMetricUnit.Currency,
        currency: String = "CNY",
    ): UsageMetric = UsageMetric(
        id = id,
        label = label,
        value = BigDecimal(value),
        unit = unit,
        presentation = UsageMetricPresentation.Value,
        semantic = UsageMetricSemantic.Value,
        currencyCode = currency,
        healthState = UsageMetricHealthState.Normal,
    )

    fun snapshot(credential: Credential, metrics: List<UsageMetric>, fetchedAt: Long = FETCHED): UsageSnapshot =
        UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = Instant.ofEpochMilli(fetchedAt),
            metrics = metrics,
        )

    fun snapCredential(
        credential: Credential,
        metrics: List<UsageMetric>,
        fetchedAt: Long = FETCHED,
        isStale: Boolean = false,
        attempt: WidgetAttemptResult? = WidgetAttemptResult.Success,
        enabled: Boolean = credential.isEnabled,
    ): WidgetSnapshotCredential = WidgetPresentationBuilder.buildCredential(
        credential = credential.copy(isEnabled = enabled),
        snapshot = snapshot(credential, metrics, fetchedAt),
        lastAttemptResult = attempt,
        lastAttemptAtEpochMs = if (attempt == null) null else NOW,
        isStale = isStale,
    )

    fun windowsCredential(
        name: String = "GLM Coding Max",
        provider: ProviderId = ProviderId.Glm,
        metrics: List<UsageMetric> = listOf(
            progress("five-hour", "5 小时用量", 22),
            progress("weekly", "每周用量", 54),
            progress("monthly", "每月用量", 31),
        ),
        sortOrder: Int = 0,
    ): WidgetSnapshotCredential = snapCredential(
        credential(provider, name, sortOrder = sortOrder),
        metrics,
    )

    fun balanceCredential(
        name: String = "DeepSeek 充值",
        provider: ProviderId = ProviderId.DeepSeek,
        total: String = "12.40",
        toppedUp: String = "10.00",
        granted: String = "2.40",
    ): WidgetSnapshotCredential = snapCredential(
        credential(provider, name),
        listOf(
            balance(total),
            valueMetric("grantedBalance", "赠金余额", granted),
            valueMetric("toppedUpBalance", "充值余额", toppedUp),
        ),
    )

    fun snapshot(
        credentials: List<WidgetSnapshotCredential>,
        refreshStartedAt: Long? = null,
        revision: Long = 1,
        themeFamily: String = "AMBER",
    ): WidgetSnapshot = WidgetSnapshot(
        revision = revision,
        generatedAtEpochMs = NOW,
        themeFamily = themeFamily,
        refreshStartedAtEpochMs = refreshStartedAt,
        credentials = credentials,
    )
}
