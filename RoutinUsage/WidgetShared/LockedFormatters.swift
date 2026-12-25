import Foundation

/// 共享静态数字格式化器：每个格式规则持有独立实例，初始化后不再修改配置；
/// 格式化调用在各自锁内串行，避免跨线程共享可变 NumberFormatter。
final class LockedNumberFormatter: @unchecked Sendable {
    private let lock = NSLock()
    private let formatter: NumberFormatter

    init(
        locale: Locale,
        usesGroupingSeparator: Bool,
        minimumFractionDigits: Int,
        maximumFractionDigits: Int,
        roundingMode: NumberFormatter.RoundingMode,
        groupingSeparator: String? = nil,
        decimalSeparator: String? = nil
    ) {
        let formatter = NumberFormatter()
        formatter.locale = locale
        formatter.numberStyle = .decimal
        formatter.usesGroupingSeparator = usesGroupingSeparator
        formatter.minimumFractionDigits = minimumFractionDigits
        formatter.maximumFractionDigits = maximumFractionDigits
        formatter.roundingMode = roundingMode
        if let groupingSeparator {
            formatter.groupingSeparator = groupingSeparator
        }
        if let decimalSeparator {
            formatter.decimalSeparator = decimalSeparator
        }
        self.formatter = formatter
    }

    func string(from value: NSDecimalNumber) -> String {
        lock.lock()
        defer { lock.unlock() }
        return formatter.string(from: value) ?? value.stringValue
    }

    func string(from value: Double) -> String {
        lock.lock()
        defer { lock.unlock() }
        return formatter.string(from: NSNumber(value: value))
            ?? NSDecimalNumber(value: value).stringValue
    }
}

/// 共享静态日期格式化器：每个格式规则持有独立 DateFormatter 实例。
/// 配置在创建时一次写入；调用方时区变化时在锁内重建实例，不修改已有实例配置。
final class LockedDateFormatter: @unchecked Sendable {
    private let lock = NSLock()
    private let locale: Locale
    private let dateFormat: String
    private var timeZone: TimeZone?
    private var formatter: DateFormatter?

    init(locale: Locale, dateFormat: String) {
        self.locale = locale
        self.dateFormat = dateFormat
    }

    func string(from date: Date, timeZone: TimeZone) -> String {
        lock.lock()
        defer { lock.unlock() }
        if let formatter, self.timeZone == timeZone {
            return formatter.string(from: date)
        }
        let created = DateFormatter()
        created.locale = locale
        created.dateFormat = dateFormat
        created.timeZone = timeZone
        formatter = created
        self.timeZone = timeZone
        return created.string(from: date)
    }
}
