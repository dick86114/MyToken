import Foundation

/// 同时接受 JSON 数字与字符串的 Decimal 解码，避免供应商偶发把金额或百分比序列化为字符串时整份响应失败。
struct FlexibleDecimal: Decodable {
    let value: Decimal

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let number = try? container.decode(Decimal.self) {
            value = number
            return
        }
        if let string = try? container.decode(String.self),
           let number = FlexibleDecoding.decimal(from: string) {
            value = number
            return
        }
        throw DecodingError.dataCorruptedError(
            in: container,
            debugDescription: "无法解析为 Decimal"
        )
    }
}

/// 与 `FlexibleDecimal` 相同，但兼容千分位逗号（Grsai credits 偶发返回 `"1,234"`）。
struct GroupedFlexibleDecimal: Decodable {
    let value: Decimal

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let number = try? container.decode(Decimal.self) {
            value = number
            return
        }
        if let string = try? container.decode(String.self),
           let number = FlexibleDecoding.decimal(from: string, stripsGroupingSeparators: true) {
            value = number
            return
        }
        throw DecodingError.dataCorruptedError(
            in: container,
            debugDescription: "无法解析为 Decimal"
        )
    }
}

/// 同时接受 JSON 整数与字符串的整数解码（code / type 偶发以字符串序列化）。
struct FlexibleInt: Decodable {
    let value: Int

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let number = try? container.decode(Int.self) {
            value = number
            return
        }
        if let string = try? container.decode(String.self),
           let number = Int(string.trimmingCharacters(in: .whitespacesAndNewlines)) {
            value = number
            return
        }
        if let double = try? container.decode(Double.self),
           double == double.rounded(),
           double >= Double(Int.min),
           double <= Double(Int.max) {
            value = Int(double)
            return
        }
        throw DecodingError.dataCorruptedError(
            in: container,
            debugDescription: "无法解析为整数"
        )
    }
}

/// 时间戳字段容忍 ISO-8601 字符串（含/不含小数秒）与秒/毫秒数字；解析失败时返回 nil。
struct FlexibleDate: Decodable {
    let date: Date?

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let string = try? container.decode(String.self) {
            date = ProviderDateParsing.iso8601(trimming: string)
            return
        }
        if let numeric = try? container.decode(Double.self) {
            date = ProviderDateParsing.epoch(numeric, millisecondsIfAbove: 1_000_000_000_000)
            return
        }
        date = nil
    }
}

/// 供应商响应中的 ISO-8601 与时间戳解析。
///
/// 使用 Sendable 的值类型 `Date.ISO8601FormatStyle`，不跨线程共享可变 `ISO8601DateFormatter`；
/// `Date.ISO8601FormatStyle` 解析出的时间保留到微秒，这里按 `ISO8601DateFormatter` 的行为截断到毫秒以保持输出一致。
/// 仅接受无小数秒的旧解析器（例如小米日期）单独使用加锁的静态 formatter 保持原有严格口径。
enum ProviderDateParsing {
    private static let fractionalStyle = Date.ISO8601FormatStyle(includingFractionalSeconds: true)
    private static let plainStyle = Date.ISO8601FormatStyle()
    private static let plainOnlyFormatter = LockedISO8601DateFormatter(options: [.withInternetDateTime])

    /// 先尝试带小数秒，再尝试普通 ISO-8601；与旧 `ISO8601DateFormatter` 一致地忽略输入中的空白。
    static func iso8601(_ raw: String?) -> Date? {
        guard let raw, !raw.isEmpty, let input = strippingWhitespaceIfNeeded(raw) else { return nil }
        if let date = try? fractionalStyle.parse(truncatedFractionalInput(input)) {
            // 输入已截断到毫秒；再按毫秒归一化，消除 FormatStyle 与 ISO8601DateFormatter 之间的浮点尾差。
            let milliseconds = (date.timeIntervalSince1970 * 1_000).rounded()
            return Date(timeIntervalSince1970: milliseconds / 1_000)
        }
        if let date = try? plainStyle.parse(input) {
            return date
        }
        return nil
    }

    /// 兼容旧调用入口；空白容错已由 `iso8601(_:)` 统一处理。
    static func iso8601(trimming raw: String?) -> Date? {
        iso8601(raw)
    }

    /// 仅接受不带小数秒的 ISO-8601，与 `ISO8601DateFormatter()` 默认口径一致。
    static func plainISO8601(_ raw: String?) -> Date? {
        guard let raw, !raw.isEmpty else { return nil }
        return plainOnlyFormatter.date(from: raw)
    }

    /// 按阈值把数值时间戳区分为毫秒或秒。
    static func epoch(_ value: Double, millisecondsIfAbove threshold: Double) -> Date {
        Date(timeIntervalSince1970: value > threshold ? value / 1_000 : value)
    }

    /// 无空白时不做任何分配；含空白时按旧 `ISO8601DateFormatter` 的容错口径统一剔除。
    private static func strippingWhitespaceIfNeeded(_ raw: String) -> String? {
        guard raw.contains(where: { $0.isWhitespace }) else { return raw }
        let compacted = raw.filter { !$0.isWhitespace }
        return compacted.isEmpty ? nil : compacted
    }

    /// `ISO8601DateFormatter` 只保留到毫秒；超过 3 位的小数秒先截断再解析，保持口径一致。
    private static func truncatedFractionalInput(_ raw: String) -> String {
        guard let dot = raw.firstIndex(of: ".") else { return raw }
        var cursor = raw.index(after: dot)
        var digitCount = 0
        while cursor < raw.endIndex, raw[cursor].isNumber {
            digitCount += 1
            cursor = raw.index(after: cursor)
        }
        guard digitCount > 3 else { return raw }
        let keepEnd = raw.index(dot, offsetBy: 4)
        return String(raw[..<keepEnd]) + String(raw[cursor...])
    }
}

private enum FlexibleDecoding {
    static func decimal(from string: String, stripsGroupingSeparators: Bool = false) -> Decimal? {
        var text = string.trimmingCharacters(in: .whitespacesAndNewlines)
        if stripsGroupingSeparators {
            text = text.replacingOccurrences(of: ",", with: "")
        }
        return Decimal(string: text)
    }
}

private final class LockedISO8601DateFormatter: @unchecked Sendable {
    private let lock = NSLock()
    private let formatter: ISO8601DateFormatter

    init(options: ISO8601DateFormatter.Options) {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = options
        self.formatter = formatter
    }

    func date(from string: String) -> Date? {
        lock.lock()
        defer { lock.unlock() }
        return formatter.date(from: string)
    }
}
