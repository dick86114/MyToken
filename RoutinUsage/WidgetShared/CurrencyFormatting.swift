import Foundation

/// 主 App 与 Widget 扩展共享的币种/紧凑数值格式化规则。
///
/// 该文件同时被 `RoutinUsage` 与 `RoutinUsageWidget` 两个 target 编译，
/// 仅依赖 Foundation，不引用 App 专属类型，确保两端展示口径保持一致。
enum CurrencyFormatting {
    // CURRENCY_CONTRACT_TABLE_BEGIN
    /// 已知货币代码/别名到符号的映射；与 shared/currency-contracts/currency-format-v1.json 对齐。
    static let contractSymbols: [String: String] = [
        "CNY": "¥",
        "RMB": "¥",
        "¥": "¥",
        "￥": "¥",
        "人民币": "¥",
        "元": "¥",
        "USD": "$",
        "$": "$",
        "US$": "$",
        "EUR": "€",
        "€": "€",
        "GBP": "£",
        "£": "£",
        "JPY": "JP¥",
        "HKD": "HK$"
    ]
    // CURRENCY_CONTRACT_TABLE_END

    // CURRENCY_CONTRACT_UNSYMBOLIZED_BEGIN
    /// 无符号但仍是已知单位的币种码，按「CODE + 空格 + 金额」显示，不进入紧凑格式。
    static let contractUnsymbolizedCodes: Set<String> = [
        "单位"
    ]
    // CURRENCY_CONTRACT_UNSYMBOLIZED_END

    static func normalizedCode(_ currencyCode: String?) -> String {
        currencyCode?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    static func normalizedKey(_ currencyCode: String?) -> String {
        normalizedCode(currencyCode).uppercased()
    }

    /// 已知币种/单位：符号别名、无符号已知码、或 ISO-4217 三字母码（大小写不敏感）。
    static func isKnownCurrencyCode(_ code: String) -> Bool {
        let key = normalizedKey(code)
        guard !key.isEmpty else { return false }
        if contractSymbols[key] != nil { return true }
        if contractUnsymbolizedCodes.contains(key) { return true }
        let scalars = key.unicodeScalars
        return scalars.count == 3 && scalars.allSatisfy { $0.value >= 65 && $0.value <= 90 }
    }

    static func isUnknownCurrencyCode(_ code: String) -> Bool {
        let trimmed = normalizedCode(code)
        guard !trimmed.isEmpty else { return false }
        return !isKnownCurrencyCode(trimmed)
    }

    static func usesUnknownCurrencyUnit(_ currencyCode: String?) -> Bool {
        let code = normalizedCode(currencyCode)
        return !code.isEmpty && isUnknownCurrencyCode(code)
    }

    static func currencySymbol(for currencyCode: String?) -> String {
        let trimmed = normalizedCode(currencyCode)
        if trimmed.isEmpty { return "元" }
        let key = trimmed.uppercased()
        if let symbol = contractSymbols[key] { return symbol }
        // 无符号已知码沿用「CODE + 空格 + 金额」格式。
        return key + " "
    }

    /// 已知币种保留两位小数并前置符号；未知币种按 k/M/B/T 紧凑显示且不带单位。
    static func currencyText(
        _ value: Decimal?,
        currencyCode: String?,
        placeholder: String = "—"
    ) -> String {
        guard let value else { return placeholder }
        let code = normalizedCode(currencyCode)
        guard !code.isEmpty, isUnknownCurrencyCode(code) else {
            return currencyText(value, symbol: currencySymbol(for: currencyCode))
        }
        return compactUnknownCurrencyText(value)
    }

    /// New API 旧展示符号等已知符号场景；保留两位小数，不加千分位。
    static func currencyText(_ value: Decimal?, symbol: String) -> String {
        guard let value else { return "—" }
        return symbol + symbolFormatter.string(from: NSDecimalNumber(decimal: value))
    }

    /// 未知币种用于句子中需要保留单位时（如「余额 30.3M 积分」）；context 已含单位时不重复追加。
    static func currencyTextWithUnit(
        _ value: Decimal?,
        currencyCode: String?,
        context: String? = nil
    ) -> String {
        guard let value else { return "—" }
        let code = normalizedCode(currencyCode)
        guard !code.isEmpty, isUnknownCurrencyCode(code) else {
            return currencyText(value, currencyCode: currencyCode)
        }
        let compact = compactUnknownCurrencyText(value)
        if let context, contextIncludesUnit(context, code: code) {
            return compact
        }
        return "\(compact) \(code)"
    }

    /// 悬停与无障碍使用的完整精确值：未知币种保留千分位和单位（如 `30,301,762 积分`）；
    /// context 已含单位时不重复追加。已知货币保持原有格式。
    static func exactCurrencyText(
        _ value: Decimal?,
        currencyCode: String?,
        context: String? = nil
    ) -> String {
        guard let value else { return "—" }
        let code = normalizedCode(currencyCode)
        guard !code.isEmpty, isUnknownCurrencyCode(code) else {
            return currencyText(value, currencyCode: currencyCode)
        }
        let exact = exactGroupedNumber(value)
        if let context, contextIncludesUnit(context, code: code) {
            return exact
        }
        return "\(exact) \(code)"
    }

    /// 判断展示上下文是否已经包含单位，避免出现 `剩余积分 30.3M 积分`。
    ///
    /// 规则（MAC-15）：
    /// - 单位与上下文都先 trim，并按大小写不敏感比较（`hkd`/`HKD` 均视为同一单位）。
    /// - 含 ASCII 字母/数字的单位（如 `HKD`、`US$`）按 ASCII 词边界匹配，不会命中 `HKDX`。
    /// - 单字符 CJK 单位（如 `分`）要求两侧不是相邻 CJK 文字，避免把「积分」里的「分」误吞。
    /// - 多字符 CJK 单位（如 `积分`）允许与其它中文拼接出现（`剩余积分` 视为已含单位）。
    static func contextIncludesUnit(_ context: String, code: String) -> Bool {
        let trimmedContext = context.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedCode = normalizedCode(code)
        guard !trimmedContext.isEmpty, !trimmedCode.isEmpty else { return false }

        let lowerContext = trimmedContext.lowercased()
        let lowerCode = trimmedCode.lowercased()
        var searchStart = lowerContext.startIndex
        while searchStart < lowerContext.endIndex,
              let range = lowerContext.range(of: lowerCode, range: searchStart..<lowerContext.endIndex) {
            let before = range.lowerBound > lowerContext.startIndex
                ? lowerContext[lowerContext.index(before: range.lowerBound)]
                : nil
            let after = range.upperBound < lowerContext.endIndex
                ? lowerContext[range.upperBound]
                : nil
            if boundariesAllowMatch(before: before, after: after, code: trimmedCode) {
                return true
            }
            searchStart = lowerContext.index(after: range.lowerBound)
        }
        return false
    }

    private static func boundariesAllowMatch(
        before: Character?,
        after: Character?,
        code: String
    ) -> Bool {
        if code.contains(where: { $0.isASCII && ($0.isLetter || $0.isNumber) }) {
            if let before, before.isASCII && (before.isLetter || before.isNumber) { return false }
            if let after, after.isASCII && (after.isLetter || after.isNumber) { return false }
            return true
        }
        if code.count == 1, let character = code.first, character.isLetter {
            // 单字符 CJK 单位不能作为另一个单位词的一部分（例如「积分」中的「分」）。
            if let before, before.isLetter { return false }
            if let after, after.isLetter { return false }
            return true
        }
        return true
    }

    static func compactUnknownCurrencyText(_ value: Decimal) -> String {
        if value == 0 {
            return "0"
        }
        let isNegative = value < 0
        let absolute = abs(value)
        let number = compactUnsignedUnknownCurrencyText(absolute)
        // 极小负数（如 -0.001）舍入后为 0，不应输出 "-0"。
        guard number != "0" else { return "0" }
        return isNegative ? "-\(number)" : number
    }

    static func compactUnsignedUnknownCurrencyText(_ absolute: Decimal) -> String {
        let units: [(threshold: Decimal, divisor: Decimal, suffix: String)] = [
            (Decimal(1_000_000_000_000), Decimal(1_000_000_000_000), "T"),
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
        // 999.95 及以上按 k 单位保留一位小数会进位成 1.0k，避免出现 1000 这类未进位的裸值。
        if roundedDecimal(absolute, scale: 1) >= Decimal(1_000) {
            return "1k"
        }
        return decimalText(roundedDecimal(absolute, scale: 2), scale: 2)
    }

    static func divideDecimal(_ value: Decimal, by divisor: Decimal) -> Decimal {
        NSDecimalNumber(decimal: value)
            .dividing(by: NSDecimalNumber(decimal: divisor))
            .decimalValue
    }

    static func roundedDecimal(_ value: Decimal, scale: Int) -> Decimal {
        var input = value
        var output = Decimal()
        NSDecimalRound(&output, &input, scale, .plain)
        return output
    }

    static func decimalText(_ value: Decimal, scale: Int) -> String {
        let formatter: LockedNumberFormatter
        switch scale {
        case 1:
            formatter = compactOneDecimalFormatter
        case 2:
            formatter = compactTwoDecimalFormatter
        default:
            let adHoc = LockedNumberFormatter(
                locale: stableLocale,
                usesGroupingSeparator: false,
                minimumFractionDigits: 0,
                maximumFractionDigits: scale,
                roundingMode: .halfUp
            )
            return adHoc.string(from: NSDecimalNumber(decimal: value))
        }
        return formatter.string(from: NSDecimalNumber(decimal: value))
    }

    /// 保留原始十进制精度并加千分位，避免精确值与紧凑值之间丢精度。
    static func exactGroupedNumber(_ value: Decimal) -> String {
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

    private static let stableLocale = Locale(identifier: "en_US_POSIX")
    private static let symbolFormatter = LockedNumberFormatter(
        locale: stableLocale,
        usesGroupingSeparator: false,
        minimumFractionDigits: 2,
        maximumFractionDigits: 2,
        roundingMode: .halfUp
    )
    private static let compactOneDecimalFormatter = LockedNumberFormatter(
        locale: stableLocale,
        usesGroupingSeparator: false,
        minimumFractionDigits: 0,
        maximumFractionDigits: 1,
        roundingMode: .halfUp
    )
    private static let compactTwoDecimalFormatter = LockedNumberFormatter(
        locale: stableLocale,
        usesGroupingSeparator: false,
        minimumFractionDigits: 0,
        maximumFractionDigits: 2,
        roundingMode: .halfUp
    )
}
