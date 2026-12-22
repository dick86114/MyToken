import Foundation

enum WidgetPresentationBuilder {
    static func makeCredentialPresentation(
        credential: WidgetSnapshotCredential,
        style: WidgetDisplayStyle,
        size: WidgetSizeKind,
        fixedMetricID: String? = nil
    ) -> WidgetPresentation {
        let resolvedStyle = resolveStyle(
            style,
            size: size,
            component: .credential
        )
        return WidgetPresentation(
            style: resolvedStyle,
            size: size,
            credentials: [
                makeCredential(
                    credential,
                    capacity: size.credentialMetricCapacity,
                    fixedMetricID: fixedMetricID
                )
            ]
        )
    }

    static func makeOverviewPresentation(
        credentials: [WidgetSnapshotCredential],
        style: WidgetDisplayStyle,
        size: WidgetSizeKind
    ) -> WidgetPresentation {
        let resolvedStyle = resolveStyle(
            style,
            size: size,
            component: .overview
        )
        let visibleCredentials = credentials
            .filter(\.isEnabled)
            .sorted(by: overviewSort)
            .prefix(size.overviewCredentialCapacity)
        return WidgetPresentation(
            style: resolvedStyle,
            size: size,
            credentials: visibleCredentials.map {
                makeCredential($0, capacity: size.credentialMetricCapacity)
            }
        )
    }

    private enum Component {
        case credential
        case overview
    }

    private static func resolveStyle(
        _ style: WidgetDisplayStyle,
        size: WidgetSizeKind,
        component: Component
    ) -> WidgetDisplayStyle {
        guard style == .auto else { return style }
        if component == .overview { return .scanBand }
        switch size {
        case .compact, .standard: return .focusRing
        case .expanded: return .signalTiles
        }
    }

    private static func makeCredential(
        _ credential: WidgetSnapshotCredential,
        capacity: Int,
        fixedMetricID: String? = nil
    ) -> WidgetCredentialPresentation {
        let selection = WidgetMetricRanker.rank(
            providerID: credential.providerID,
            metrics: credential.metrics,
            fixedMetricID: fixedMetricID,
            capacity: capacity
        )
        return WidgetCredentialPresentation(
            id: credential.id,
            providerID: credential.providerID,
            providerName: credential.providerName,
            name: credential.name,
            planName: credential.planName,
            fetchedAt: credential.fetchedAt,
            isStale: credential.isStale,
            primary: selection.primary.map(WidgetMetricFormatter.makePresentation),
            secondary: selection.secondary.map(WidgetMetricFormatter.makePresentation),
            fixedMetricUnavailable: selection.fixedMetricUnavailable,
            status: WidgetPresentationStateResolver.resolve(
                isEnabled: credential.isEnabled,
                hasSnapshot: credential.lastSuccessAt != nil || credential.fetchedAt != nil,
                isStale: credential.isStale,
                isRefreshing: credential.isRefreshing,
                failure: credential.failure,
                metricCount: credential.metrics.count,
                fixedMetricUnavailable: selection.fixedMetricUnavailable
            )
        )
    }

    private static func overviewSort(
        _ lhs: WidgetSnapshotCredential,
        _ rhs: WidgetSnapshotCredential
    ) -> Bool {
        let lhsRisk = overviewRisk(lhs)
        let rhsRisk = overviewRisk(rhs)
        if lhsRisk != rhsRisk { return lhsRisk < rhsRisk }
        return lhs.sortOrder < rhs.sortOrder
    }

    private static func overviewRisk(_ credential: WidgetSnapshotCredential) -> Int {
        if credential.isStale { return 3 }
        if credential.metrics.contains(where: { $0.healthState == .unavailable }) { return 1 }
        if credential.metrics.contains(where: { $0.healthState == .critical }) { return 2 }
        if credential.metrics.contains(where: { $0.healthState == .warning }) { return 4 }
        return 5
    }
}

private enum WidgetMetricFormatter {
    static func makePresentation(_ metric: WidgetSnapshotMetric) -> WidgetMetricPresentation {
        let valueText = valueText(metric)
        return WidgetMetricPresentation(
            id: metric.id,
            label: metric.label,
            valueText: valueText,
            detailText: detailText(metric),
            resetText: metric.windowEnd.map { "重置 \(shortTime($0))" },
            progressPercent: progressPercent(metric),
            severity: severity(metric),
            accessibilityText: accessibilityText(metric, valueText: valueText)
        )
    }

    private static func accessibilityText(
        _ metric: WidgetSnapshotMetric,
        valueText: String
    ) -> String {
        let code = metric.currencyCode?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if (metric.presentation == .balance || metric.presentation == .value),
           metric.unit == .currency,
           !code.isEmpty,
           isUnknownCurrencyCode(code),
           let value = metric.value {
            let exact = exactGroupedNumber(value)
            if metric.label.contains(code) {
                return "\(metric.label)，\(exact)"
            }
            return "\(metric.label)，\(exact) \(code)"
        }
        return "\(metric.label)，\(valueText)"
    }

    private static func valueText(_ metric: WidgetSnapshotMetric) -> String {
        switch metric.presentation {
        case .progress:
            guard let percent = metric.displayedPercent else { return "-" }
            return "\(Int(percent.rounded()))%"
        case .balance:
            return currencyText(metric.value, currencyCode: metric.currencyCode)
        case .status:
            return metric.healthState == .unavailable ? "不可用" : "可用"
        case .value:
            switch metric.unit {
            case .currency:
                return currencyText(metric.value, currencyCode: metric.currencyCode)
            case .request:
                return metric.value.map { grouped($0) + " 次" } ?? "-"
            case .boolean:
                return metric.value == 0 ? "否" : "是"
            case .token, .text:
                return metric.value.map(grouped) ?? "-"
            }
        }
    }

    private static func detailText(_ metric: WidgetSnapshotMetric) -> String {
        switch metric.presentation {
        case .progress:
            guard let used = metric.used, let limit = metric.limit else { return "" }
            return "已用 \(plain(used)) / \(plain(limit))"
        case .balance, .status, .value:
            return ""
        }
    }

    private static func progressPercent(_ metric: WidgetSnapshotMetric) -> Int? {
        guard metric.presentation == .progress, let percent = metric.displayedPercent else {
            return nil
        }
        return Int(percent.rounded()).clamped(to: 0...100)
    }

    private static func severity(_ metric: WidgetSnapshotMetric) -> WidgetMetricSeverity {
        if metric.healthState == .unavailable { return .unavailable }
        if metric.healthState == .critical { return .critical }
        if metric.healthState == .warning { return .warning }
        if let percent = metric.displayedPercent {
            if percent >= UsageHealthThresholds.criticalUsedPercent { return .critical }
            if percent >= UsageHealthThresholds.warningUsedPercent { return .warning }
        }
        return .normal
    }

    private static func currencyText(_ value: Decimal?, currencyCode: String?) -> String {
        guard let value else { return "-" }
        let amount = decimalString(value, minimumFractionDigits: 2, maximumFractionDigits: 2)
        switch currencyCode?.uppercased() {
        case "CNY", "RMB", "¥": return "¥\(amount)"
        case "USD", "$": return "$\(amount)"
        case "EUR", "€": return "€\(amount)"
        case let code?:
            if isUnknownCurrencyCode(code) {
                return compactUnknownCurrencyText(value)
            }
            return "\(amount) \(code)"
        case nil: return amount
        }
    }

    /// 与主应用 UsageFormatter.currencyText 的未知币种规则保持一致。
    private static func isUnknownCurrencyCode(_ code: String) -> Bool {
        let trimmed = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        switch trimmed.uppercased() {
        case "CNY", "RMB", "¥", "￥", "人民币", "USD", "$", "US$", "EUR", "€", "单位":
            return false
        default:
            return true
        }
    }

    private static func compactUnknownCurrencyText(_ value: Decimal) -> String {
        if value == 0 {
            return "0"
        }
        let isNegative = value < 0
        let number = compactUnsignedUnknownCurrencyText(abs(value))
        return isNegative ? "-\(number)" : number
    }

    private static func compactUnsignedUnknownCurrencyText(_ absolute: Decimal) -> String {
        let units: [(threshold: Decimal, divisor: Decimal, suffix: String)] = [
            (Decimal(1_000_000_000), Decimal(1_000_000_000), "B"),
            (Decimal(1_000_000), Decimal(1_000_000), "M"),
            (Decimal(1_000), Decimal(1_000), "k")
        ]
        for (index, unit) in units.enumerated() where absolute >= unit.threshold {
            let scaled = divideDecimal(absolute, by: unit.divisor)
            let rounded = roundedDecimal(scaled, scale: 1)
            if rounded >= Decimal(1_000) {
                if index > 0 {
                    let next = units[index - 1]
                    let escalated = divideDecimal(absolute, by: next.divisor)
                    return decimalText(roundedDecimal(escalated, scale: 1), scale: 1) + next.suffix
                }
                return decimalText(rounded, scale: 1) + unit.suffix
            }
            return decimalText(rounded, scale: 1) + unit.suffix
        }
        if roundedDecimal(absolute, scale: 1) >= Decimal(1_000) {
            return "1k"
        }
        return decimalText(roundedDecimal(absolute, scale: 2), scale: 2)
    }

    private static func divideDecimal(_ value: Decimal, by divisor: Decimal) -> Decimal {
        NSDecimalNumber(decimal: value)
            .dividing(by: NSDecimalNumber(decimal: divisor))
            .decimalValue
    }

    private static func roundedDecimal(_ value: Decimal, scale: Int) -> Decimal {
        var input = value
        var output = Decimal()
        NSDecimalRound(&output, &input, scale, .plain)
        return output
    }

    private static func decimalText(_ value: Decimal, scale: Int) -> String {
        let formatter = NumberFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.numberStyle = .decimal
        formatter.usesGroupingSeparator = false
        formatter.minimumFractionDigits = 0
        formatter.maximumFractionDigits = scale
        formatter.roundingMode = .halfUp
        return formatter.string(from: NSDecimalNumber(decimal: value))
            ?? NSDecimalNumber(decimal: value).stringValue
    }

    private static func exactGroupedNumber(_ value: Decimal) -> String {
        let raw = NSDecimalNumber(decimal: value).stringValue
        let isNegative = raw.hasPrefix("-")
        let unsigned = isNegative ? String(raw.dropFirst()) : raw
        let integerPart: String
        let fractionPart: String
        if let dotIndex = unsigned.firstIndex(of: ".") {
            integerPart = String(unsigned[..<dotIndex])
            var fraction = String(unsigned[unsigned.index(after: dotIndex)...])
            while fraction.last == "0" {
                fraction.removeLast()
            }
            fractionPart = fraction
        } else {
            integerPart = unsigned
            fractionPart = ""
        }
        let groupedInteger = groupedThousands(integerPart)
        let body = fractionPart.isEmpty
            ? groupedInteger
            : "\(groupedInteger).\(fractionPart)"
        return isNegative ? "-\(body)" : body
    }

    private static func groupedThousands(_ digits: String) -> String {
        guard digits.count > 3 else { return digits }
        var groups: [String] = []
        var end = digits.endIndex
        while end > digits.startIndex {
            let start = digits.index(end, offsetBy: -3, limitedBy: digits.startIndex)
                ?? digits.startIndex
            groups.append(String(digits[start..<end]))
            end = start
        }
        return groups.reversed().joined(separator: ",")
    }

    private static func grouped(_ value: Decimal) -> String {
        decimalString(value, minimumFractionDigits: 0, maximumFractionDigits: 2)
    }

    private static func plain(_ value: Decimal) -> String {
        decimalString(value, minimumFractionDigits: 0, maximumFractionDigits: 2)
    }

    private static func decimalString(
        _ value: Decimal,
        minimumFractionDigits: Int,
        maximumFractionDigits: Int
    ) -> String {
        let formatter = NumberFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.numberStyle = .decimal
        formatter.usesGroupingSeparator = true
        formatter.groupingSeparator = ","
        formatter.decimalSeparator = "."
        formatter.minimumFractionDigits = minimumFractionDigits
        formatter.maximumFractionDigits = maximumFractionDigits
        return formatter.string(from: NSDecimalNumber(decimal: value)) ?? "\(value)"
    }

    private static func shortTime(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.dateFormat = "HH:mm"
        return formatter.string(from: date)
    }
}

private extension Comparable {
    func clamped(to range: ClosedRange<Self>) -> Self {
        min(max(self, range.lowerBound), range.upperBound)
    }
}
