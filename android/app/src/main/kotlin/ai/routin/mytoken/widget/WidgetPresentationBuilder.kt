package ai.routin.mytoken.widget

import ai.routin.mytoken.core.currency.CurrencyFormatting
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.feature.home.ProviderCatalog
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToInt

data class WidgetPeriod(
    val short: String,
    val full: String,
    val kind: WidgetPeriodKind,
)

data class WidgetCredentialContent(
    val kind: WidgetCredentialContentKind,
    val metrics: List<WidgetMetricData> = emptyList(),
    val balance: WidgetBalanceData? = null,
    val values: List<WidgetValueData> = emptyList(),
)

/**
 * 快照驱动的展示构建器：把领域 [Credential] + [UsageSnapshot] 归一化为快照里的
 * 渲染就绪数据（百分比/严重度/倒计时截止时间/余额构成/数值列），不持有任何凭证材料。
 */
object WidgetPresentationBuilder {

    fun buildCredential(
        credential: Credential,
        snapshot: UsageSnapshot?,
        lastAttemptResult: WidgetAttemptResult? = null,
        lastAttemptAtEpochMs: Long? = null,
        isStale: Boolean = false,
        existing: WidgetSnapshotCredential? = null,
    ): WidgetSnapshotCredential {
        val content = snapshot?.let { contentFromSnapshot(credential.providerId, it) }
            ?: existing?.let {
                WidgetCredentialContent(
                    kind = it.contentKind,
                    metrics = it.metrics,
                    balance = it.balance,
                    values = it.values,
                )
            }
            ?: WidgetCredentialContent(WidgetCredentialContentKind.Windows)
        return WidgetSnapshotCredential(
            id = credential.id.toString(),
            providerId = credential.providerId.rawValue,
            providerName = ProviderCatalog.displayName(credential.providerId),
            name = credential.name,
            planName = snapshot?.planName ?: existing?.planName.orEmpty(),
            isEnabled = credential.isEnabled,
            sortOrder = credential.sortOrder,
            fetchedAtEpochMs = snapshot?.fetchedAt?.toEpochMilli() ?: existing?.fetchedAtEpochMs,
            isStale = isStale,
            lastAttemptResult = lastAttemptResult,
            lastAttemptAtEpochMs = lastAttemptAtEpochMs,
            contentKind = content.kind,
            metrics = content.metrics,
            balance = content.balance,
            values = content.values,
        )
    }

    fun contentFromSnapshot(
        providerId: ProviderId,
        snapshot: UsageSnapshot,
    ): WidgetCredentialContent {
        val metrics = snapshot.metrics
        if (metrics.isEmpty()) {
            return WidgetCredentialContent(WidgetCredentialContentKind.Windows)
        }
        val ordered = WidgetMetricRanker.ordered(providerId, metrics)

        if (providerId == ProviderId.NewAPI) {
            val tokenValues = NEW_API_TOKEN_IDS.mapNotNull { id ->
                metrics.firstOrNull { it.id == id }?.let { metric ->
                    WidgetValueData(
                        label = NEW_API_VALUE_LABELS[id] ?: metric.label,
                        value = valueText(metric),
                    )
                }
            }
            if (tokenValues.isNotEmpty()) {
                return WidgetCredentialContent(
                    kind = WidgetCredentialContentKind.Values,
                    values = tokenValues,
                )
            }
        }

        val progress = ordered.filter { it.presentation == UsageMetricPresentation.Progress }
        if (progress.isNotEmpty()) {
            return WidgetCredentialContent(
                kind = WidgetCredentialContentKind.Windows,
                metrics = riskFirst(progress).take(MAX_PROGRESS_METRICS).map(::metricData),
            )
        }

        val balanceMetric = ordered.firstOrNull { it.presentation == UsageMetricPresentation.Balance }
            ?: metrics.firstOrNull { it.presentation == UsageMetricPresentation.Balance }
        if (balanceMetric != null) {
            return WidgetCredentialContent(
                kind = WidgetCredentialContentKind.Balance,
                balance = balanceData(balanceMetric, ordered),
            )
        }

        val values = valueMetrics(ordered).take(MAX_VALUE_METRICS).map { metric ->
            WidgetValueData(
                label = valueLabel(metric),
                value = valueText(metric),
            )
        }
        if (values.isNotEmpty()) {
            return WidgetCredentialContent(
                kind = WidgetCredentialContentKind.Values,
                values = values,
            )
        }
        return WidgetCredentialContent(WidgetCredentialContentKind.Windows)
    }

    fun metricData(metric: UsageMetric): WidgetMetricData {
        val period = period(metric)
        return WidgetMetricData(
            id = metric.id,
            label = period.short,
            fullName = period.full,
            period = period.kind,
            percent = progressPercent(metric)?.roundToInt()?.coerceIn(0, 100),
            severity = severity(metric),
            resetAtEpochMs = metric.windowEnd?.toEpochMilli(),
        )
    }

    /** P2 周期映射（与 App 极简卡同口径）：5h 时钟、周 7 日历、月日历、加油火焰、自定义短字。 */
    fun period(metric: UsageMetric): WidgetPeriod {
        val identifier = metric.id.lowercase()
        val label = metric.label
        if (identifier.contains("bonus") || label.contains("加油")) {
            return WidgetPeriod(short = "加油", full = "加油包", kind = WidgetPeriodKind.Flame)
        }
        when (identifier) {
            "five-hour", "fivehour" ->
                return WidgetPeriod(short = "5h", full = "5 小时", kind = WidgetPeriodKind.Clock)
            "weekly" ->
                return WidgetPeriod(short = "周", full = "周", kind = WidgetPeriodKind.Week)
            "monthly", "plan-total", "credit-progress" ->
                return WidgetPeriod(short = "月", full = "月", kind = WidgetPeriodKind.Calendar)
            "today-token" ->
                return WidgetPeriod(short = "今日", full = "今日", kind = WidgetPeriodKind.Text)
            "one-day-token" ->
                return WidgetPeriod(short = "24h", full = "24 小时", kind = WidgetPeriodKind.Text)
            "seven-day-token" ->
                return WidgetPeriod(short = "7d", full = "7 天", kind = WidgetPeriodKind.Week)
            "thirty-day-token" ->
                return WidgetPeriod(short = "30d", full = "30 天", kind = WidgetPeriodKind.Text)
        }
        val compactLabel = metric.label.trim()
        return when (compactLabel) {
            "5 小时", "5小时" -> WidgetPeriod("5h", "5 小时", WidgetPeriodKind.Clock)
            "每周", "周" -> WidgetPeriod("周", "周", WidgetPeriodKind.Week)
            "每月", "月" -> WidgetPeriod("月", "月", WidgetPeriodKind.Calendar)
            "7d" -> WidgetPeriod("7d", "7 天", WidgetPeriodKind.Week)
            "7天" -> WidgetPeriod("周", "周", WidgetPeriodKind.Week)
            else -> {
                val short = customPeriodShortText(compactLabel)
                val full = compactLabel.removeSuffix("用量").trim().ifEmpty { short }
                WidgetPeriod(short = short, full = full, kind = WidgetPeriodKind.Text)
            }
        }
    }

    /** 归一化周期短字：去空白、去尾部「用量」，并归一 5小时 / 每周 / 每月。 */
    private fun customPeriodShortText(raw: String): String {
        var text = raw.replace(" ", "").replace("　", "").trim()
        if (text.endsWith("用量")) text = text.dropLast(2)
        return when (text) {
            "5小时" -> "5h"
            "每周" -> "周"
            "每月" -> "月"
            "" -> "—"
            else -> text
        }
    }

    private fun riskFirst(metrics: List<UsageMetric>): List<UsageMetric> {
        if (metrics.isEmpty()) return emptyList()
        val bestIndex = metrics.indices.minByOrNull { riskOrder(severity(metrics[it])) } ?: 0
        if (bestIndex == 0) return metrics
        return listOf(metrics[bestIndex]) + metrics.filterIndexed { index, _ -> index != bestIndex }
    }

    private fun riskOrder(severity: WidgetMetricSeverity): Int = when (severity) {
        WidgetMetricSeverity.Critical -> 0
        WidgetMetricSeverity.Warning -> 1
        WidgetMetricSeverity.Normal -> 2
        WidgetMetricSeverity.Unavailable -> 3
    }

    private fun balanceData(
        balanceMetric: UsageMetric,
        ordered: List<UsageMetric>,
    ): WidgetBalanceData {
        val currencyCode = balanceMetric.currencyCode?.trim()
        val value = balanceMetric.value
        val unknownUnit = CurrencyFormatting.isUnknownCurrencyCode(currencyCode)
        val prefix: String
        val core: String
        val unit: String
        if (value == null) {
            prefix = ""
            core = "-"
            unit = ""
        } else if (unknownUnit) {
            prefix = ""
            core = CurrencyFormatting.formatCompactIntegral(value)
            unit = currencyCode.orEmpty()
        } else {
            prefix = CurrencyFormatting.currencySymbolFor(currencyCode) ?: currencyCode?.takeIf { it.isNotBlank() }?.let { "$it " }.orEmpty()
            core = groupedAmount(value)
            unit = ""
        }
        val display = when {
            unit.isEmpty() -> prefix + core
            prefix.isEmpty() -> "$core $unit"
            else -> "$prefix$core $unit"
        }
        val compact = compactBalance(prefix, core, unit, value)
        return WidgetBalanceData(
            amountPrefix = prefix,
            amountCore = core,
            amountUnit = unit,
            display = display,
            compact = compact,
            composition = composition(balanceMetric, ordered),
        )
    }

    private fun groupedAmount(value: BigDecimal): String {
        val format = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))
        format.roundingMode = RoundingMode.HALF_UP
        return format.format(value)
    }

    private fun compactBalance(
        prefix: String,
        core: String,
        unit: String,
        value: BigDecimal?,
    ): String {
        if (value == null) return prefix + core
        val number = value.abs().toDouble()
        val compactCore = when {
            number >= 1_000_000 -> compactMantissa(number / 1_000_000, "M")
            number >= 10_000 -> compactMantissa(number / 1_000, "k")
            else -> core
        }
        val sign = if (value.signum() < 0) "-" else ""
        val body = sign + compactCore
        return when {
            unit.isEmpty() -> prefix + body
            prefix.isEmpty() -> "$body $unit"
            else -> "$prefix$body $unit"
        }
    }

    private fun compactMantissa(value: Double, suffix: String): String {
        val text = when {
            value >= 100 -> String.format(Locale.US, "%.0f", value)
            value >= 10 -> {
                val one = String.format(Locale.US, "%.1f", value)
                if (one.endsWith(".0")) one.dropLast(2) else one
            }
            else -> {
                var two = String.format(Locale.US, "%.2f", value)
                while (two.endsWith("0")) two = two.dropLast(1)
                if (two.endsWith(".")) two = two.dropLast(1)
                two
            }
        }
        return text + suffix
    }

    private fun composition(
        balanceMetric: UsageMetric,
        ordered: List<UsageMetric>,
    ): List<WidgetCompositionPart> {
        val parts = COMPOSITION_IDS.mapNotNull { (metricId, label) ->
            val metric = ordered.firstOrNull { it.id == metricId || it.id.startsWith("$metricId-") }
                ?: return@mapNotNull null
            val value = metric.value ?: return@mapNotNull null
            if (value.signum() <= 0) return@mapNotNull null
            WidgetCompositionPart(
                label = label,
                value = currencyTextWithUnit(value, metric.currencyCode ?: balanceMetric.currencyCode),
            )
        }
        if (parts.isNotEmpty()) return parts.take(2)
        val currency = balanceMetric.currencyCode
        return ordered.asSequence()
            .filter { it.id != balanceMetric.id }
            .filter { it.presentation == UsageMetricPresentation.Value }
            .filterNot { it.id == "availability" }
            .filter { !it.id.endsWith("-cost") }
            .mapNotNull { metric ->
                val value = metric.value ?: return@mapNotNull null
                WidgetCompositionPart(
                    label = metric.label,
                    value = currencyTextWithUnit(value, metric.currencyCode ?: currency),
                )
            }
            .take(2)
            .toList()
    }

    private fun valueMetrics(ordered: List<UsageMetric>): List<UsageMetric> {
        val knownIds = ordered.mapTo(mutableSetOf()) { it.id }
        return ordered.filter { metric ->
            (metric.presentation == UsageMetricPresentation.Value ||
                metric.presentation == UsageMetricPresentation.Status) &&
                !(metric.id.endsWith("-cost") && metric.id.removeSuffix("-cost") in knownIds)
        }
    }

    private fun valueLabel(metric: UsageMetric): String = when (metric.id) {
        "today-token" -> "今日"
        "one-day-token" -> "24h"
        "seven-day-token" -> "7d"
        "thirty-day-token" -> "30d"
        "rpm" -> "RPM"
        "tpm" -> "TPM"
        "request-count" -> "请求"
        else -> metric.label
            .removeSuffix(" Token")
            .removeSuffix(" token")
            .trim()
            .ifEmpty { metric.id }
    }

    fun valueText(metric: UsageMetric): String {
        val value = metric.value
        return when (metric.presentation) {
            UsageMetricPresentation.Progress -> progressPercent(metric)?.roundToInt()?.let { "$it%" } ?: "—"
            UsageMetricPresentation.Balance -> currencyTextWithUnit(value, metric.currencyCode)
            UsageMetricPresentation.Status ->
                if (metric.healthState == UsageMetricHealthState.Unavailable) "不可用" else "可用"
            UsageMetricPresentation.Value -> {
                if (value == null) {
                    "-"
                } else {
                    when (metric.unit) {
                        UsageMetricUnit.Currency -> currencyTextWithUnit(value, metric.currencyCode)
                        UsageMetricUnit.Request -> CurrencyFormatting.formatCompactIntegral(value) + "次"
                        UsageMetricUnit.Boolean_ -> if (value.compareTo(BigDecimal.ZERO) == 0) "否" else "是"
                        UsageMetricUnit.Token -> CurrencyFormatting.formatCompactIntegral(value)
                        UsageMetricUnit.Text -> plainDecimal(value)
                    }
                }
            }
        }
    }

    /** 已知币种沿用符号精确格式；未知单位（如「积分」）用紧凑格式并补可见单位。 */
    private fun currencyTextWithUnit(
        value: BigDecimal?,
        currencyCode: String?,
    ): String {
        if (value == null) return "-"
        if (!CurrencyFormatting.isUnknownCurrencyCode(currencyCode)) {
            return CurrencyFormatting.formatCurrency(value, currencyCode)
        }
        val compact = CurrencyFormatting.formatCompactIntegral(value)
        val code = currencyCode?.trim().orEmpty()
        if (code.isEmpty()) return compact
        return "$compact $code"
    }

    private fun plainDecimal(value: BigDecimal): String {
        val stripped = value.stripTrailingZeros()
        return if (stripped.scale() <= 0) stripped.toBigInteger().toString() else stripped.toPlainString()
    }

    private fun progressPercent(metric: UsageMetric): Double? {
        val limit = metric.limit ?: return null
        if (limit.compareTo(BigDecimal.ZERO) == 0) return null
        val amount = when (metric.semantic) {
            UsageMetricSemantic.UsedQuota -> metric.used
            UsageMetricSemantic.RemainingQuota -> metric.remaining
            else -> null
        } ?: return null
        return amount.divide(limit, 8, RoundingMode.HALF_UP)
            .multiply(BigDecimal(100))
            .toDouble()
    }

    private fun severity(metric: UsageMetric): WidgetMetricSeverity = when (metric.healthState) {
        UsageMetricHealthState.Unavailable -> WidgetMetricSeverity.Unavailable
        UsageMetricHealthState.Critical -> WidgetMetricSeverity.Critical
        UsageMetricHealthState.Warning -> WidgetMetricSeverity.Warning
        else -> WidgetMetricSeverity.Normal
    }

    private const val MAX_PROGRESS_METRICS = 3
    private const val MAX_VALUE_METRICS = 4

    private val NEW_API_TOKEN_IDS = listOf(
        "today-token",
        "one-day-token",
        "seven-day-token",
        "thirty-day-token",
    )

    private val NEW_API_VALUE_LABELS = mapOf(
        "today-token" to "今日",
        "one-day-token" to "24h",
        "seven-day-token" to "7d",
        "thirty-day-token" to "30d",
    )

    private val COMPOSITION_IDS = listOf(
        "toppedUpBalance" to "充值",
        "grantedBalance" to "赠金",
        "cash-balance" to "现金",
        "gift-balance" to "赠送",
        "cashBalance" to "现金",
        "voucherBalance" to "代金券",
    )
}
