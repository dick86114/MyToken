import Foundation
@preconcurrency import UserNotifications

enum AlertLevel: String, Codable, Equatable, Sendable {
    case low
    case high
}

/// 用户通过通知「知道了」确认后，在本次窗口 / 异常 episode 内整窗静默的状态记录。
/// 独立存于 `usageAlertAcknowledgements`，不进入凭证偏好、备份或同步 schema。
struct AlertAcknowledgement: Codable, Equatable, Sendable {
    let keyID: UUID
    let metricID: String
    let windowIdentifier: String?
    let windowEnd: Date?
    var lastSeenWindowEnd: Date?
    /// 指标窗口长度（秒），用于确认合并时复用与评估一致的漂移容差。
    var windowLength: TimeInterval?
    let acknowledgedAt: Date

    init(
        keyID: UUID,
        metricID: String,
        windowIdentifier: String? = nil,
        windowEnd: Date?,
        lastSeenWindowEnd: Date? = nil,
        windowLength: TimeInterval? = nil,
        acknowledgedAt: Date = Date()
    ) {
        self.keyID = keyID
        self.metricID = metricID
        self.windowIdentifier = windowIdentifier
        self.windowEnd = windowEnd
        self.lastSeenWindowEnd = lastSeenWindowEnd
        self.windowLength = windowLength
        self.acknowledgedAt = acknowledgedAt
    }
}

/// 通知窗口 episode 身份：同一逻辑窗口内允许重置时间轻微漂移，仍视为同一窗口。
enum AlertWindowEpisode {
    static let defaultDriftTolerance: TimeInterval = 15 * 60
    static let windowLengthFraction: Double = 0.05
    static let minimumDriftTolerance: TimeInterval = 1

    static func driftTolerance(for metric: NormalizedUsageMetric) -> TimeInterval {
        if let windowStart = metric.windowStart, let windowEnd = metric.windowEnd {
            let length = windowEnd.timeIntervalSince(windowStart)
            if length > 0 {
                return driftTolerance(forWindowLength: length)
            }
        }
        return driftTolerance(forWindowLength: inferredWindowLength(for: metric))
    }

    /// 容差按窗口长度 5% 计算，夹在 [1s, 900s]；缺失长度时退回 900s。
    static func driftTolerance(forWindowLength length: TimeInterval?) -> TimeInterval {
        guard let length, length > 0 else {
            return defaultDriftTolerance
        }
        return min(
            defaultDriftTolerance,
            max(minimumDriftTolerance, length * windowLengthFraction)
        )
    }

    /// 缺失 windowStart 时推断窗口长度：优先 metric id 的 `period-<秒>`，其次 label 的时长线索。
    /// 都缺失时返回 nil，由调用方退回 900s 默认容差。
    static func inferredWindowLength(for metric: NormalizedUsageMetric) -> TimeInterval? {
        if let windowStart = metric.windowStart, let windowEnd = metric.windowEnd {
            let length = windowEnd.timeIntervalSince(windowStart)
            if length > 0 {
                return length
            }
        }
        return inferredWindowLength(metricID: metric.id, label: metric.label)
    }

    /// 只有 metric id（无 label）的场景（如确认合并）复用同一推断：仅识别 `period-<秒>`。
    static func inferredWindowLength(metricID: String, label: String? = nil) -> TimeInterval? {
        let periodPrefix = "period-"
        if metricID.hasPrefix(periodPrefix),
           let seconds = TimeInterval(metricID.dropFirst(periodPrefix.count)),
           seconds.isFinite,
           seconds > 0
        {
            return seconds
        }
        guard let label else { return nil }
        return windowLengthHint(in: label)
    }

    static func latestWindowEnd(_ first: Date?, _ second: Date?) -> Date? {
        switch (first, second) {
        case let (lhs?, rhs?): return max(lhs, rhs)
        case let (lhs?, nil): return lhs
        case let (nil, rhs?): return rhs
        case (nil, nil): return nil
        }
    }

    private static func windowLengthHint(in label: String) -> TimeInterval? {
        let trimmed = label.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let lowered = trimmed.lowercased()
        let pattern = #"(\d+(?:\.\d+)?)\s*([a-z\u4e00-\u9fff]+)"#
        guard let regex = try? NSRegularExpression(pattern: pattern) else {
            return nil
        }
        let units: [(tokens: [String], seconds: TimeInterval)] = [
            (["秒", "seconds", "second", "secs", "sec", "s"], 1),
            (["分钟", "minutes", "minute", "mins", "min", "m"], 60),
            (["小时", "hours", "hour", "hrs", "hr", "h"], 3_600),
            (["天", "days", "day", "d"], 86_400),
            (["周", "weeks", "week", "w"], 604_800),
            (["月", "months", "month", "mo"], 2_592_000)
        ]
        // 逐个数字+单位片段尝试，取第一个能识别单位的片段（如「套餐 3 档 · 60 秒用量」取 60 秒）。
        for match in regex.matches(in: lowered, range: NSRange(lowered.startIndex..., in: lowered)) {
            guard
                let numberRange = Range(match.range(at: 1), in: lowered),
                let unitRange = Range(match.range(at: 2), in: lowered),
                let number = TimeInterval(lowered[numberRange])
            else {
                continue
            }
            let unit = String(lowered[unitRange])
            for entry in units {
                for token in entry.tokens where isUnit(unit, matching: token) {
                    return number * entry.seconds
                }
            }
        }
        return nil
    }

    /// 单位匹配：单位串以 token 开头且其后不紧跟英文字母，
    /// 既允许「小时用量」这类中文后缀，也避免「3.5 sonnet」「100ms」被误判为秒/分钟。
    private static func isUnit(_ unit: String, matching token: String) -> Bool {
        guard unit.hasPrefix(token) else { return false }
        guard let next = unit.dropFirst(token.count).first else { return true }
        return !(next.isASCII && next.isLetter)
    }

    static func isSameEpisode(
        current: Date,
        reference: Date,
        tolerance: TimeInterval
    ) -> Bool {
        abs(current.timeIntervalSince(reference)) <= tolerance
    }
}

struct UsageAlert: Equatable, Sendable {
    let keyID: UUID
    let keyName: String
    let providerName: String
    let metricID: String
    let metricLabel: String
    let valueSource: MetricAlertValueSource
    let currentValue: Decimal?
    let level: AlertLevel
    let percent: Double
    let windowEnd: Date?
    let balanceAmount: Decimal?
    let currencyCode: String?
    fileprivate let ruleID: String
    fileprivate let windowIdentifier: String
    fileprivate let windowLength: TimeInterval?
    fileprivate let threshold: Int
    fileprivate let reservationID: UUID
    fileprivate let triggeredWindows: Set<AlertWindowKey>
    fileprivate let replacedReservationOwners: [AlertWindowKey: UUID]

    init(
        keyID: UUID,
        keyName: String,
        providerName: String,
        metricID: String,
        metricLabel: String,
        valueSource: MetricAlertValueSource,
        currentValue: Decimal?,
        level: AlertLevel,
        percent: Double,
        windowEnd: Date?,
        balanceAmount: Decimal?,
        currencyCode: String?,
        ruleID: String,
        windowIdentifier: String,
        windowLength: TimeInterval? = nil,
        threshold: Int,
        reservationID: UUID,
        triggeredWindows: Set<AlertWindowKey>,
        replacedReservationOwners: [AlertWindowKey: UUID]
    ) {
        self.keyID = keyID
        self.keyName = keyName
        self.providerName = providerName
        self.metricID = metricID
        self.metricLabel = metricLabel
        self.valueSource = valueSource
        self.currentValue = currentValue
        self.level = level
        self.percent = percent
        self.windowEnd = windowEnd
        self.balanceAmount = balanceAmount
        self.currencyCode = currencyCode
        self.ruleID = ruleID
        self.windowIdentifier = windowIdentifier
        self.windowLength = windowLength
        self.threshold = threshold
        self.reservationID = reservationID
        self.triggeredWindows = triggeredWindows
        self.replacedReservationOwners = replacedReservationOwners
    }

    var notificationUserInfo: [String: Any] {
        var userInfo: [String: Any] = [
            UsageAlertNotificationPayload.credentialIDKey: keyID.uuidString.lowercased(),
            UsageAlertNotificationPayload.legacyKeyIDKey: keyID.uuidString.lowercased(),
            UsageAlertNotificationPayload.metricIDKey: metricID,
            UsageAlertNotificationPayload.ruleIDKey: ruleID,
            UsageAlertNotificationPayload.thresholdKey: threshold,
            UsageAlertNotificationPayload.windowIdentifierKey: windowIdentifier,
            UsageAlertNotificationPayload.alertTypeKey: valueSource.rawValue,
            UsageAlertNotificationPayload.levelKey: level.rawValue
        ]
        if let windowEnd {
            userInfo[UsageAlertNotificationPayload.windowEndKey] = windowEnd.timeIntervalSince1970
        }
        if let windowLength {
            userInfo[UsageAlertNotificationPayload.windowLengthKey] = windowLength
        }
        return userInfo
    }

    var notificationRequestIdentifier: String {
        UsageAlertNotification.requestIdentifier(
            keyID: keyID,
            metricID: metricID,
            windowIdentifier: windowIdentifier,
            threshold: threshold
        )
    }

    var notificationTitle: String {
        "\(RoutinUsageApp.applicationName) 用量预警"
    }

    func notificationBody(timeZone: TimeZone = .autoupdatingCurrent) -> String {
        if let balanceAmount {
            let amount = UsageFormatter.exactCurrencyText(
                balanceAmount,
                currencyCode: currencyCode
            )
            return "\(keyName) · 余额低于预警值，当前 \(amount)"
        }
        switch valueSource {
        case .usedPercent:
            let label = Self.quantityLabel(for: metricLabel)
            let action = label.hasSuffix("用量") || label.hasSuffix("量") || label.hasSuffix("额度")
                ? "已达"
                : "用量已达"
            let base = "\(keyName) · \(label)\(action) \(formattedPercent)%"
            return appendingWindowReset(base, windowEnd: windowEnd, timeZone: timeZone)
        case .remainingPercent:
            let label = Self.quantityLabel(for: metricLabel)
            let action = label.hasSuffix("剩余")
                || label.hasSuffix("用量")
                || label.hasSuffix("量")
                || label.hasSuffix("额度")
                ? "仅剩"
                : "剩余低于"
            let base = "\(keyName) · \(label)\(action) \(formattedPercent)%"
            return appendingWindowReset(base, windowEnd: windowEnd, timeZone: timeZone)
        case .healthState:
            // 状态类指标的 label 常已含「状态」（账户状态/订阅状态），与 Android 对齐避免「状态状态」。
            let label = metricLabel.trimmingCharacters(in: .whitespacesAndNewlines)
            let action = label.hasSuffix("状态") ? "异常" : "状态异常"
            return "\(keyName) · \(label)\(action)"
        case .absoluteValue:
            // 余额类告警已在上方格式化；兜底保留状态异常措辞。
            let label = metricLabel.trimmingCharacters(in: .whitespacesAndNewlines)
            let action = label.hasSuffix("状态") ? "异常" : "状态异常"
            return "\(keyName) · \(label)\(action)"
        }
    }

    private static func quantityLabel(for metricLabel: String) -> String {
        let trimmed = metricLabel.trimmingCharacters(in: .whitespacesAndNewlines)
        switch trimmed {
        case "周": return "周用量"
        case "Token": return "Token 用量"
        default: return trimmed
        }
    }

    private func appendingWindowReset(
        _ base: String,
        windowEnd: Date?,
        timeZone: TimeZone
    ) -> String {
        guard let windowEnd else {
            return base
        }

        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = timeZone
        formatter.dateFormat = "HH:mm"
        return "\(base)，窗口将在 \(formatter.string(from: windowEnd)) 重置"
    }

    private var formattedPercent: String {
        guard percent.isSafeNotificationPercent else {
            return "—"
        }
        let rounded = percent.rounded()
        if abs(percent - rounded) < 0.000_001 {
            return String(Int(rounded))
        }
        return String(format: "%.1f", locale: Locale(identifier: "en_US_POSIX"), percent)
    }
}

struct AlertWindowKey: Codable, Hashable, Sendable {
    let keyID: UUID
    let metricID: String
    let ruleID: String
    let windowIdentifier: String
    let threshold: Int

    init(
        keyID: UUID,
        metricID: String,
        ruleID: String,
        windowIdentifier: String,
        threshold: Int
    ) {
        self.keyID = keyID
        self.metricID = metricID
        self.ruleID = ruleID
        self.windowIdentifier = windowIdentifier
        self.threshold = threshold
    }
}

private struct AlertPeriodicWindowWatermark: Codable, Hashable, Sendable {
    let keyID: UUID
    let metricID: String
    let ruleID: String
    let windowIdentifier: String
}

enum UsageAlertNotification {
    static let categoryIdentifier = "MYTOKEN_USAGE_ALERT"
    static let acknowledgeActionIdentifier = "mytoken.usage.ack"
    static let acknowledgeActionTitle = "知道了"
    static let requestIdentifierPrefix = "usage-alert-"

    static var category: UNNotificationCategory {
        let action = UNNotificationAction(
            identifier: acknowledgeActionIdentifier,
            title: acknowledgeActionTitle,
            options: []
        )
        return UNNotificationCategory(
            identifier: categoryIdentifier,
            actions: [action],
            intentIdentifiers: [],
            options: []
        )
    }

    static func requestIdentifier(
        keyID: UUID,
        metricID: String,
        windowIdentifier: String,
        threshold: Int
    ) -> String {
        "\(requestIdentifierPrefix)\(keyID.uuidString.lowercased())-\(metricID)-\(windowIdentifier)-\(threshold)"
    }

    /// 点击「知道了」时一并移除的已投递通知：被点击的通知本身，以及同凭证、同指标下
    /// 同窗口其它阈值与更旧窗口的通知（避免残留旧横幅再次被点）；更新窗口的通知保留。
    static func acknowledgementRemovalIdentifiers(
        clickedIdentifier: String,
        keyID: UUID,
        metricID: String,
        deliveredIdentifiers: [String]
    ) -> [String] {
        let prefix = "\(requestIdentifierPrefix)\(keyID.uuidString.lowercased())-\(metricID)-"
        var identifiers = [clickedIdentifier]
        // 被点击标识不符合本格式时只移除它本身，不触碰其它通知。
        guard let clickedWindow = windowIdentifier(in: clickedIdentifier, prefix: prefix) else {
            return identifiers
        }
        for delivered in deliveredIdentifiers where delivered != clickedIdentifier {
            guard
                delivered.hasPrefix(prefix),
                let window = windowIdentifier(in: delivered, prefix: prefix),
                window == clickedWindow || isOlderWindow(window, than: clickedWindow)
            else {
                continue
            }
            identifiers.append(delivered)
        }
        return identifiers
    }

    /// 取标识中 `<prefix><windowIdentifier>-<threshold>` 的 windowIdentifier 部分。
    private static func windowIdentifier(in identifier: String, prefix: String) -> String? {
        guard identifier.hasPrefix(prefix) else { return nil }
        let remainder = identifier.dropFirst(prefix.count)
        guard let lastDash = remainder.lastIndex(of: "-") else { return nil }
        let window = String(remainder[..<lastDash])
        return window.isEmpty ? nil : window
    }

    /// 仅当两侧窗口标识都是数值（窗口类）时比较先后；无法比较时返回 false（不视为更旧）。
    private static func isOlderWindow(_ window: String, than reference: String) -> Bool {
        guard let value = Double(window), let referenceValue = Double(reference) else {
            return false
        }
        return value < referenceValue
    }
}

/// 通知 userInfo 中携带的脱敏标识：足以定位凭证 + 指标 + 窗口，不包含名称、尾号、密钥或响应内容。
struct UsageAlertNotificationPayload: Equatable, Sendable {
    static let credentialIDKey = "credentialID"
    static let legacyKeyIDKey = "keyID"
    static let metricIDKey = "metricID"
    static let ruleIDKey = "ruleID"
    static let thresholdKey = "threshold"
    static let windowIdentifierKey = "windowIdentifier"
    static let windowEndKey = "windowEnd"
    static let windowLengthKey = "windowLength"
    static let alertTypeKey = "alertType"
    static let levelKey = "level"

    let keyID: UUID
    let metricID: String
    let ruleID: String?
    let threshold: Int?
    let windowIdentifier: String?
    let windowEnd: Date?
    let windowLength: TimeInterval?
    let valueSource: MetricAlertValueSource?
    let level: AlertLevel?

    init?(
        keyID: UUID,
        metricID: String,
        ruleID: String? = nil,
        threshold: Int? = nil,
        windowIdentifier: String? = nil,
        windowEnd: Date? = nil,
        windowLength: TimeInterval? = nil,
        valueSource: MetricAlertValueSource? = nil,
        level: AlertLevel? = nil
    ) {
        guard !metricID.isEmpty else { return nil }
        self.keyID = keyID
        self.metricID = metricID
        self.ruleID = ruleID
        self.threshold = threshold
        self.windowIdentifier = windowIdentifier
        self.windowEnd = windowEnd
        self.windowLength = windowLength
        self.valueSource = valueSource
        self.level = level
    }

    init?(userInfo: [AnyHashable: Any]) {
        let rawKeyID = (userInfo[Self.credentialIDKey] ?? userInfo[Self.legacyKeyIDKey]) as? String
        guard
            let rawKeyID,
            let keyID = UUID(uuidString: rawKeyID),
            let metricID = userInfo[Self.metricIDKey] as? String,
            !metricID.isEmpty
        else {
            return nil
        }
        self.keyID = keyID
        self.metricID = metricID
        ruleID = userInfo[Self.ruleIDKey] as? String
        threshold = Self.intValue(userInfo[Self.thresholdKey])
        windowIdentifier = userInfo[Self.windowIdentifierKey] as? String
        if let seconds = Self.doubleValue(userInfo[Self.windowEndKey]) {
            windowEnd = Date(timeIntervalSince1970: seconds)
        } else {
            windowEnd = nil
        }
        if let length = Self.doubleValue(userInfo[Self.windowLengthKey]), length > 0 {
            windowLength = length
        } else {
            windowLength = nil
        }
        valueSource = (userInfo[Self.alertTypeKey] as? String)
            .flatMap(MetricAlertValueSource.init(rawValue:))
        level = (userInfo[Self.levelKey] as? String)
            .flatMap(AlertLevel.init(rawValue:))
    }

    private static func intValue(_ value: Any?) -> Int? {
        if let number = value as? NSNumber {
            return number.intValue
        }
        return value as? Int
    }

    private static func doubleValue(_ value: Any?) -> Double? {
        if let number = value as? NSNumber {
            return number.doubleValue
        }
        return value as? Double
    }
}

enum UsageAlertNotificationEvent: Equatable, Sendable {
    case acknowledge(payload: UsageAlertNotificationPayload, requestIdentifier: String?)
    case open(payload: UsageAlertNotificationPayload?)
    case dismiss
    case unknown(String)
}

final class AlertDeliveryCoordinator: @unchecked Sendable {
    static let processShared = AlertDeliveryCoordinator()

    let lock = NSLock()
    var reservationOwners: [AlertWindowKey: UUID] = [:]
    var inFlightReservations: Set<UUID> = []
    var pendingResetWindows: [AlertWindowKey: UUID] = [:]
    var failedSupersededReservations: Set<UUID> = []
}

final class AlertEvaluator: @unchecked Sendable {
    private static let persistedKey = "usageAlertTriggeredWindows"
    private static let periodicWatermarksKey = "usageAlertLatestPeriodicWindows"
    private static let acknowledgementsKey = "usageAlertAcknowledgements"
    private let defaults: UserDefaults
    private let deliveryCoordinator: AlertDeliveryCoordinator

    init(
        defaults: UserDefaults = .standard,
        deliveryCoordinator: AlertDeliveryCoordinator = .processShared
    ) {
        self.defaults = defaults
        self.deliveryCoordinator = deliveryCoordinator
    }

    func acknowledge(notificationPayload payload: UsageAlertNotificationPayload) {
        let isWindowed: Bool
        if let valueSource = payload.valueSource {
            isWindowed = valueSource == .usedPercent || valueSource == .remainingPercent
        } else {
            isWindowed = payload.windowEnd != nil
        }
        acknowledge(
            keyID: payload.keyID,
            metricID: payload.metricID,
            windowIdentifier: isWindowed ? payload.windowIdentifier : nil,
            windowEnd: isWindowed ? payload.windowEnd : nil,
            windowLength: isWindowed ? payload.windowLength : nil
        )
    }

    func acknowledge(
        keyID: UUID,
        metricID: String,
        windowIdentifier: String? = nil,
        windowEnd: Date?,
        windowLength: TimeInterval? = nil,
        now: Date = Date()
    ) {
        deliveryCoordinator.lock.lock()
        defer { deliveryCoordinator.lock.unlock() }

        var acknowledgements = Self.loadAcknowledgements(from: defaults)
        if let index = acknowledgements.firstIndex(where: {
            $0.keyID == keyID && $0.metricID == metricID
        }) {
            let existing = acknowledgements[index]
            let effectiveLength = windowLength
                ?? existing.windowLength
                ?? AlertWindowEpisode.inferredWindowLength(metricID: metricID)
            let tolerance = AlertWindowEpisode.driftTolerance(forWindowLength: effectiveLength)
            let existingReference = existing.lastSeenWindowEnd ?? existing.windowEnd
            if
                let windowEnd,
                let existingReference,
                AlertWindowEpisode.isSameEpisode(
                    current: windowEnd,
                    reference: existingReference,
                    tolerance: tolerance
                )
            {
                // 同一 episode：保留既有窗口锚点与最大已见 windowEnd，旧阈值或迟到通知不得回退确认。
                acknowledgements[index] = AlertAcknowledgement(
                    keyID: keyID,
                    metricID: metricID,
                    windowIdentifier: existing.windowIdentifier ?? windowIdentifier,
                    windowEnd: existing.windowEnd ?? windowEnd,
                    lastSeenWindowEnd: AlertWindowEpisode.latestWindowEnd(
                        existingReference,
                        windowEnd
                    ) ?? windowEnd,
                    windowLength: effectiveLength,
                    acknowledgedAt: now
                )
                persistAcknowledgements(acknowledgements)
                return
            }
            // 不同 episode 仅接受更晚的窗口；更旧或缺失窗口信息的过期通知按 no-op 忽略。
            if let existingReference {
                if let windowEnd {
                    guard windowEnd > existingReference else { return }
                } else if existing.windowEnd != nil || existing.lastSeenWindowEnd != nil {
                    return
                }
            }
            acknowledgements[index] = AlertAcknowledgement(
                keyID: keyID,
                metricID: metricID,
                windowIdentifier: windowIdentifier,
                windowEnd: windowEnd,
                lastSeenWindowEnd: windowEnd,
                windowLength: effectiveLength,
                acknowledgedAt: now
            )
        } else {
            acknowledgements.append(AlertAcknowledgement(
                keyID: keyID,
                metricID: metricID,
                windowIdentifier: windowIdentifier,
                windowEnd: windowEnd,
                lastSeenWindowEnd: windowEnd,
                windowLength: windowLength ?? AlertWindowEpisode.inferredWindowLength(metricID: metricID),
                acknowledgedAt: now
            ))
        }
        persistAcknowledgements(acknowledgements)
    }

    func acknowledgements(for keyID: UUID) -> [AlertAcknowledgement] {
        deliveryCoordinator.lock.lock()
        defer { deliveryCoordinator.lock.unlock() }
        return Self.loadAcknowledgements(from: defaults)
            .filter { $0.keyID == keyID }
            .sorted { $0.metricID < $1.metricID }
    }

    func acknowledgement(for keyID: UUID, metricID: String) -> AlertAcknowledgement? {
        deliveryCoordinator.lock.lock()
        defer { deliveryCoordinator.lock.unlock() }
        return Self.loadAcknowledgements(from: defaults)
            .last { $0.keyID == keyID && $0.metricID == metricID }
    }

    func clearAcknowledgement(for keyID: UUID, metricID: String) {
        deliveryCoordinator.lock.lock()
        defer { deliveryCoordinator.lock.unlock() }
        var acknowledgements = Self.loadAcknowledgements(from: defaults)
        let beforeCount = acknowledgements.count
        acknowledgements.removeAll { $0.keyID == keyID && $0.metricID == metricID }
        guard acknowledgements.count != beforeCount else { return }
        persistAcknowledgements(acknowledgements)
    }

    func evaluate(
        key: KeyConfiguration,
        snapshot: UsageSnapshot,
        rules: [MetricAlertRule]
    ) -> [UsageAlert] {
        deliveryCoordinator.lock.lock()
        defer { deliveryCoordinator.lock.unlock() }

        let deliveredWindows = Self.loadTriggeredWindows(from: defaults)
        var triggeredWindows = deliveredWindows.union(deliveryCoordinator.reservationOwners.keys)
        var alerts: [UsageAlert] = []
        let metricsByID = Dictionary(uniqueKeysWithValues: snapshot.normalizedMetrics.map { ($0.id, $0) })
        var periodicWatermarks = Self.loadPeriodicWatermarks(from: defaults)
        var acknowledgements = Self.loadAcknowledgements(from: defaults)
        var acknowledgementsChanged = false
        var suppressedWindows = Set<AlertWindowKey>()

        for rule in rules where rule.isEnabled {
            guard let metric = metricsByID[rule.metricID] else { continue }
            let matchedThresholds: [MetricAlertThreshold]
            let percent: Double
            let isPercentSource = rule.valueSource == .usedPercent
                || rule.valueSource == .remainingPercent
            let isWindowedPercent = isPercentSource && metric.windowEnd != nil

            switch rule.valueSource {
            case .usedPercent:
                guard let used = metric.used, let limit = metric.limit, limit > 0 else { continue }
                percent = Self.percent(used: used, limit: limit)
                matchedThresholds = rule.thresholds.filter { threshold in
                    guard let value = threshold.value else { return false }
                    return percent >= NSDecimalNumber(decimal: value).doubleValue
                }
            case .remainingPercent:
                guard let remaining = metric.remaining, let limit = metric.limit, limit > 0 else { continue }
                percent = Self.percent(used: remaining, limit: limit)
                matchedThresholds = rule.thresholds.filter { threshold in
                    guard let value = threshold.value else { return false }
                    return percent <= NSDecimalNumber(decimal: value).doubleValue
                }
            case .absoluteValue:
                guard
                    let value = metric.value,
                    rule.currencyCode == metric.currencyCode,
                    let threshold = rule.thresholds.first?.value
                else { continue }
                percent = 0
                matchedThresholds = value <= threshold ? rule.thresholds : []
            case .healthState:
                percent = 0
                matchedThresholds = [.warning, .critical, .unavailable].contains(metric.healthState)
                    ? [MetricAlertThreshold(level: .high, value: nil)]
                    : []
            }

            let rawWindowIdentifier: String
            let numericWindow: Double?
            if isWindowedPercent, let windowEnd = metric.windowEnd {
                rawWindowIdentifier = String(windowEnd.timeIntervalSince1970)
                numericWindow = windowEnd.timeIntervalSince1970
            } else {
                rawWindowIdentifier = metric.id
                numericWindow = nil
            }
            let driftTolerance = AlertWindowEpisode.driftTolerance(for: metric)
            let windowLength = isWindowedPercent
                ? AlertWindowEpisode.inferredWindowLength(for: metric)
                : nil
            let ruleWindowKeys = triggeredWindows.filter {
                $0.keyID == key.id && $0.ruleID == rule.id
            }
            let matchingWatermarks = periodicWatermarks.filter {
                $0.keyID == key.id && $0.metricID == rule.metricID && $0.ruleID == rule.id
            }
            var windowIdentifier = rawWindowIdentifier

            if let numericWindow {
                let historicWindows = (
                    ruleWindowKeys.compactMap { Double($0.windowIdentifier) }
                        + matchingWatermarks.compactMap { Double($0.windowIdentifier) }
                ).max()
                if let historicWindows, abs(numericWindow - historicWindows) <= driftTolerance {
                    // 同一逻辑窗口的轻微漂移：沿用既有窗口标识，避免误删去重记录或清掉确认。
                    if let canonical = ruleWindowKeys
                        .compactMap({ windowKey -> (String, Double)? in
                            guard let value = Double(windowKey.windowIdentifier) else { return nil }
                            return (windowKey.windowIdentifier, value)
                        })
                        .min(by: { abs($0.1 - numericWindow) < abs($1.1 - numericWindow) })?.0
                    {
                        windowIdentifier = canonical
                    } else if let watermarkIdentifier = matchingWatermarks
                        .first(where: { Double($0.windowIdentifier) != nil })?.windowIdentifier
                    {
                        windowIdentifier = watermarkIdentifier
                    }
                } else {
                    guard historicWindows == nil || numericWindow >= historicWindows! else {
                        continue
                    }
                    let obsoleteWindowKeys = ruleWindowKeys.filter {
                        $0.windowIdentifier != rawWindowIdentifier
                    }
                    removeState(for: obsoleteWindowKeys, triggeredWindows: &triggeredWindows)
                }
                periodicWatermarks.subtract(matchingWatermarks)
                periodicWatermarks.insert(AlertPeriodicWindowWatermark(
                    keyID: key.id,
                    metricID: rule.metricID,
                    ruleID: rule.id,
                    windowIdentifier: rawWindowIdentifier
                ))
            } else {
                let obsoleteWindowKeys = ruleWindowKeys.filter {
                    $0.windowIdentifier != windowIdentifier
                }
                removeState(for: obsoleteWindowKeys, triggeredWindows: &triggeredWindows)
            }

            // 确认记录：窗口类按同一 episode 容差匹配并更新已见 windowEnd；新 episode 自动失效。
            var acknowledgement: AlertAcknowledgement?
            if let index = acknowledgements.firstIndex(where: {
                $0.keyID == key.id && $0.metricID == rule.metricID
            }) {
                var current = acknowledgements[index]
                var keep = true
                if isWindowedPercent, let windowEnd = metric.windowEnd {
                    let referenceEnd = current.lastSeenWindowEnd ?? current.windowEnd
                    if let referenceEnd {
                        if AlertWindowEpisode.isSameEpisode(
                            current: windowEnd,
                            reference: referenceEnd,
                            tolerance: driftTolerance
                        ) {
                            let mergedLastSeen = AlertWindowEpisode.latestWindowEnd(
                                referenceEnd,
                                windowEnd
                            ) ?? windowEnd
                            let effectiveLength = windowLength ?? current.windowLength
                            if current.windowEnd == nil
                                || current.windowIdentifier == nil
                                || current.lastSeenWindowEnd != mergedLastSeen
                                || current.windowLength != effectiveLength
                            {
                                current = AlertAcknowledgement(
                                    keyID: current.keyID,
                                    metricID: current.metricID,
                                    windowIdentifier: current.windowIdentifier ?? windowIdentifier,
                                    windowEnd: current.windowEnd ?? windowEnd,
                                    lastSeenWindowEnd: mergedLastSeen,
                                    windowLength: effectiveLength,
                                    acknowledgedAt: current.acknowledgedAt
                                )
                                acknowledgements[index] = current
                                acknowledgementsChanged = true
                            }
                        } else {
                            acknowledgements.remove(at: index)
                            acknowledgementsChanged = true
                            keep = false
                        }
                    } else {
                        acknowledgements.remove(at: index)
                        acknowledgementsChanged = true
                        keep = false
                    }
                }
                if keep {
                    acknowledgement = current
                }
            }

            guard !matchedThresholds.isEmpty else {
                let isWindowlessPercent = metric.windowEnd == nil && isPercentSource
                if !isWindowlessPercent {
                    removeState(for: ruleWindowKeys, triggeredWindows: &triggeredWindows)
                } else {
                    for windowKey in ruleWindowKeys where Double(windowKey.threshold) > percent {
                        if
                            let reservationID = deliveryCoordinator.reservationOwners[windowKey],
                            deliveryCoordinator.inFlightReservations.contains(reservationID)
                        {
                            deliveryCoordinator.pendingResetWindows[windowKey] = reservationID
                        } else {
                            removeState(for: [windowKey], triggeredWindows: &triggeredWindows)
                        }
                    }
                }
                let clearsAcknowledgementOnRecovery = rule.valueSource == .healthState
                    || rule.valueSource == .absoluteValue
                    || (isWindowlessPercent && snapshot.kind == .tokenPack)
                if clearsAcknowledgementOnRecovery,
                   let index = acknowledgements.firstIndex(where: {
                       $0.keyID == key.id && $0.metricID == rule.metricID
                   })
                {
                    acknowledgements.remove(at: index)
                    acknowledgementsChanged = true
                }
                continue
            }
            if metric.windowEnd == nil
                && isPercentSource {
                for windowKey in ruleWindowKeys where Double(windowKey.threshold) > percent {
                    if
                        let reservationID = deliveryCoordinator.reservationOwners[windowKey],
                        deliveryCoordinator.inFlightReservations.contains(reservationID)
                    {
                        deliveryCoordinator.pendingResetWindows[windowKey] = reservationID
                    } else {
                        removeState(for: [windowKey], triggeredWindows: &triggeredWindows)
                    }
                }
            }

            guard
                metric.windowEnd != nil
                    || snapshot.kind == .tokenPack
                    || (rule.valueSource != .usedPercent && rule.valueSource != .remainingPercent)
            else {
                continue
            }

            if acknowledgement != nil {
                // 本窗口已确认：抑制所有阈值的后续提醒，同时把已命中阈值记为已处理，
                // 避免用户点击「恢复提醒」后立刻补发当前状态。
                let matchedWindowKeys = Set(matchedThresholds.map { threshold in
                    AlertWindowKey(
                        keyID: key.id,
                        metricID: rule.metricID,
                        ruleID: rule.id,
                        windowIdentifier: windowIdentifier,
                        threshold: NSDecimalNumber(decimal: threshold.value ?? 0).intValue
                    )
                })
                for windowKey in matchedWindowKeys where !triggeredWindows.contains(windowKey) {
                    triggeredWindows.insert(windowKey)
                }
                suppressedWindows.formUnion(matchedWindowKeys)
                let obsoleteThresholdKeys = ruleWindowKeys.filter {
                    $0.windowIdentifier == windowIdentifier
                        && !matchedWindowKeys.contains($0)
                        && deliveryCoordinator.reservationOwners[$0] == nil
                }
                removeState(for: obsoleteThresholdKeys, triggeredWindows: &triggeredWindows)
                continue
            }

            let newlyReached = matchedThresholds.filter { threshold in
                let windowKey = AlertWindowKey(
                    keyID: key.id,
                    metricID: rule.metricID,
                    ruleID: rule.id,
                    windowIdentifier: windowIdentifier,
                    threshold: NSDecimalNumber(decimal: threshold.value ?? 0).intValue
                )
                return !triggeredWindows.contains(windowKey)
            }
            guard let highestThreshold = newlyReached.last else {
                continue
            }

            let reservationID = UUID()
            var reservedWindows = Set<AlertWindowKey>()
            var replacedReservationOwners: [AlertWindowKey: UUID] = [:]

            for threshold in newlyReached {
                let windowKey = AlertWindowKey(
                    keyID: key.id,
                    metricID: rule.metricID,
                    ruleID: rule.id,
                    windowIdentifier: windowIdentifier,
                    threshold: NSDecimalNumber(decimal: threshold.value ?? 0).intValue
                )
                if !triggeredWindows.contains(windowKey) {
                    triggeredWindows.insert(windowKey)
                } else if let previousOwner = deliveryCoordinator.reservationOwners[windowKey],
                          previousOwner != reservationID {
                    replacedReservationOwners[windowKey] = previousOwner
                }
                reservedWindows.insert(windowKey)
                deliveryCoordinator.reservationOwners[windowKey] = reservationID
                if replacedReservationOwners[windowKey] == nil {
                    deliveryCoordinator.pendingResetWindows.removeValue(forKey: windowKey)
                }
            }

            for previousKey in ruleWindowKeys
            where previousKey.windowIdentifier == windowIdentifier && !reservedWindows.contains(previousKey) {
                if let previousOwner = deliveryCoordinator.reservationOwners[previousKey] {
                    reservedWindows.insert(previousKey)
                    replacedReservationOwners[previousKey] = previousOwner
                    deliveryCoordinator.reservationOwners[previousKey] = reservationID
                }
            }
            let obsoleteThresholdKeys = ruleWindowKeys.filter {
                $0.windowIdentifier == windowIdentifier && !reservedWindows.contains($0)
            }
            removeState(for: obsoleteThresholdKeys, triggeredWindows: &triggeredWindows)

            alerts.append(UsageAlert(
                keyID: key.id,
                keyName: key.displayName,
                providerName: Self.providerName(for: key.providerID),
                metricID: metric.id,
                metricLabel: metric.label,
                valueSource: rule.valueSource,
                currentValue: rule.valueSource == .absoluteValue ? metric.value : nil,
                level: highestThreshold.level,
                percent: percent,
                windowEnd: metric.windowEnd,
                balanceAmount: rule.valueSource == .absoluteValue ? metric.value : nil,
                currencyCode: metric.currencyCode,
                ruleID: rule.id,
                windowIdentifier: windowIdentifier,
                windowLength: windowLength,
                threshold: NSDecimalNumber(decimal: highestThreshold.value ?? 0).intValue,
                reservationID: reservationID,
                triggeredWindows: reservedWindows,
                replacedReservationOwners: replacedReservationOwners
            ))
        }

        persistTriggeredWindows(
            deliveredWindows.intersection(triggeredWindows)
                .union(suppressedWindows.intersection(triggeredWindows))
        )
        persistPeriodicWatermarks(periodicWatermarks)
        if acknowledgementsChanged {
            persistAcknowledgements(acknowledgements)
        }
        return alerts
    }

    private static func percent(used: Decimal, limit: Decimal) -> Double {
        NSDecimalNumber(decimal: used)
            .dividing(by: NSDecimalNumber(decimal: limit))
            .multiplying(by: 100)
            .doubleValue
    }

    private static func providerName(for id: ProviderID) -> String {
        ProviderRegistry.descriptor(for: id).displayName
    }


    func restoreEligibility(for alerts: ArraySlice<UsageAlert>) {
        deliveryCoordinator.lock.lock()
        defer { deliveryCoordinator.lock.unlock() }

        let deliveredWindows = Self.loadTriggeredWindows(from: defaults)
        var triggeredWindows = deliveredWindows.union(deliveryCoordinator.reservationOwners.keys)
        for alert in alerts {
            deliveryCoordinator.inFlightReservations.remove(alert.reservationID)
            let wasSuperseded = alert.triggeredWindows.contains { windowKey in
                guard let owner = deliveryCoordinator.reservationOwners[windowKey] else {
                    return false
                }
                return owner != alert.reservationID
            }
            if wasSuperseded {
                deliveryCoordinator.failedSupersededReservations.insert(alert.reservationID)
            }
            for windowKey in alert.triggeredWindows
                where deliveryCoordinator.reservationOwners[windowKey] == alert.reservationID {
                guard let previousOwner = alert.replacedReservationOwners[windowKey] else {
                    triggeredWindows.remove(windowKey)
                    deliveryCoordinator.reservationOwners.removeValue(forKey: windowKey)
                    deliveryCoordinator.pendingResetWindows.removeValue(forKey: windowKey)
                    continue
                }

                if deliveryCoordinator.failedSupersededReservations.contains(previousOwner) {
                    triggeredWindows.remove(windowKey)
                    deliveryCoordinator.reservationOwners.removeValue(forKey: windowKey)
                    deliveryCoordinator.pendingResetWindows.removeValue(forKey: windowKey)
                    continue
                }

                let pendingResetOwner = deliveryCoordinator.pendingResetWindows[windowKey]
                if
                    pendingResetOwner != nil,
                    !deliveryCoordinator.inFlightReservations.contains(previousOwner)
                {
                    triggeredWindows.remove(windowKey)
                    deliveryCoordinator.reservationOwners.removeValue(forKey: windowKey)
                    deliveryCoordinator.pendingResetWindows.removeValue(forKey: windowKey)
                    continue
                }

                deliveryCoordinator.reservationOwners[windowKey] = previousOwner
                if pendingResetOwner == alert.reservationID {
                    deliveryCoordinator.pendingResetWindows[windowKey] = previousOwner
                }
            }
            deliveryCoordinator.failedSupersededReservations.subtract(
                alert.replacedReservationOwners.values
            )
        }
        persistTriggeredWindows(deliveredWindows.intersection(triggeredWindows))
    }

    func restoreEligibility(for alerts: [UsageAlert]) {
        restoreEligibility(for: alerts[...])
    }

    func beginDelivery(of alert: UsageAlert) -> Bool {
        deliveryCoordinator.lock.lock()
        defer { deliveryCoordinator.lock.unlock() }

        let triggeredWindows = Self.loadTriggeredWindows(from: defaults)
            .union(deliveryCoordinator.reservationOwners.keys)
        let isCurrent = alert.triggeredWindows.allSatisfy { windowKey in
            triggeredWindows.contains(windowKey)
                && deliveryCoordinator.reservationOwners[windowKey] == alert.reservationID
        }
        guard isCurrent else {
            return false
        }

        deliveryCoordinator.inFlightReservations.insert(alert.reservationID)
        return true
    }

    func finishDelivery(of alert: UsageAlert) {
        deliveryCoordinator.lock.lock()
        defer { deliveryCoordinator.lock.unlock() }

        var triggeredWindows = Self.loadTriggeredWindows(from: defaults)
        deliveryCoordinator.inFlightReservations.remove(alert.reservationID)
        for windowKey in alert.triggeredWindows
            where deliveryCoordinator.reservationOwners[windowKey] == alert.reservationID {
            if deliveryCoordinator.pendingResetWindows[windowKey] == alert.reservationID {
                triggeredWindows.remove(windowKey)
            } else {
                triggeredWindows.insert(windowKey)
            }
            deliveryCoordinator.pendingResetWindows.removeValue(forKey: windowKey)
            deliveryCoordinator.reservationOwners.removeValue(forKey: windowKey)
        }
        deliveryCoordinator.failedSupersededReservations.subtract(
            alert.replacedReservationOwners.values
        )
        persistTriggeredWindows(triggeredWindows)
    }

    func clearState(for keyID: UUID) {
        deliveryCoordinator.lock.lock()
        defer { deliveryCoordinator.lock.unlock() }

        var triggeredWindows = Self.loadTriggeredWindows(from: defaults)
        let removedWindows = Set(triggeredWindows.filter { $0.keyID == keyID }).union(
            deliveryCoordinator.reservationOwners.keys.filter { $0.keyID == keyID }
        )
        triggeredWindows.subtract(removedWindows)

        var periodicWatermarks = Self.loadPeriodicWatermarks(from: defaults)
        periodicWatermarks = periodicWatermarks.filter { $0.keyID != keyID }

        var acknowledgements = Self.loadAcknowledgements(from: defaults)
        let acknowledgementsBefore = acknowledgements.count
        acknowledgements.removeAll { $0.keyID == keyID }

        let removedReservations = Set(removedWindows.compactMap {
            deliveryCoordinator.reservationOwners.removeValue(forKey: $0)
        })
        for window in removedWindows {
            deliveryCoordinator.pendingResetWindows.removeValue(forKey: window)
        }
        let remainingReservations = Set(deliveryCoordinator.reservationOwners.values)
        for reservationID in removedReservations where !remainingReservations.contains(reservationID) {
            deliveryCoordinator.inFlightReservations.remove(reservationID)
            deliveryCoordinator.failedSupersededReservations.remove(reservationID)
        }

        persistTriggeredWindows(triggeredWindows)
        persistPeriodicWatermarks(periodicWatermarks)
        if acknowledgements.count != acknowledgementsBefore {
            persistAcknowledgements(acknowledgements)
        }
    }

    private func removeState(
        for windowKeys: some Sequence<AlertWindowKey>,
        triggeredWindows: inout Set<AlertWindowKey>
    ) {
        var affectedReservations: Set<UUID> = []
        for windowKey in windowKeys {
            triggeredWindows.remove(windowKey)
            deliveryCoordinator.pendingResetWindows.removeValue(forKey: windowKey)
            if let reservationID = deliveryCoordinator.reservationOwners.removeValue(forKey: windowKey) {
                affectedReservations.insert(reservationID)
            }
        }
        let remainingReservations = Set(deliveryCoordinator.reservationOwners.values)
        for reservationID in affectedReservations where !remainingReservations.contains(reservationID) {
            deliveryCoordinator.inFlightReservations.remove(reservationID)
        }
    }

    private func persistTriggeredWindows(_ triggeredWindows: Set<AlertWindowKey>) {
        guard let data = try? JSONEncoder().encode(triggeredWindows) else {
            return
        }
        defaults.set(data, forKey: Self.persistedKey)
    }

    private func persistPeriodicWatermarks(
        _ periodicWatermarks: Set<AlertPeriodicWindowWatermark>
    ) {
        guard let data = try? JSONEncoder().encode(periodicWatermarks) else {
            return
        }
        defaults.set(data, forKey: Self.periodicWatermarksKey)
    }

    private func persistAcknowledgements(_ acknowledgements: [AlertAcknowledgement]) {
        guard !acknowledgements.isEmpty else {
            defaults.removeObject(forKey: Self.acknowledgementsKey)
            return
        }
        guard let data = try? JSONEncoder().encode(acknowledgements) else {
            return
        }
        defaults.set(data, forKey: Self.acknowledgementsKey)
    }

    private static func loadAcknowledgements(from defaults: UserDefaults) -> [AlertAcknowledgement] {
        guard
            let data = defaults.data(forKey: acknowledgementsKey),
            let decoded = try? JSONDecoder().decode([AlertAcknowledgement].self, from: data)
        else {
            return []
        }
        var normalized: [AlertAcknowledgement] = []
        for acknowledgement in decoded {
            if let index = normalized.firstIndex(where: {
                $0.keyID == acknowledgement.keyID && $0.metricID == acknowledgement.metricID
            }) {
                if acknowledgement.acknowledgedAt >= normalized[index].acknowledgedAt {
                    normalized[index] = acknowledgement
                }
            } else {
                normalized.append(acknowledgement)
            }
        }
        return normalized
    }

    private static func loadTriggeredWindows(from defaults: UserDefaults) -> Set<AlertWindowKey> {
        guard
            let data = defaults.data(forKey: persistedKey),
            let values = try? JSONDecoder().decode(Set<AlertWindowKey>.self, from: data)
        else {
            return []
        }
        return values
    }

    private static func loadPeriodicWatermarks(
        from defaults: UserDefaults
    ) -> Set<AlertPeriodicWindowWatermark> {
        guard
            let data = defaults.data(forKey: periodicWatermarksKey),
            let values = try? JSONDecoder().decode(
                Set<AlertPeriodicWindowWatermark>.self,
                from: data
            )
        else {
            return []
        }
        return values
    }
}

private extension Double {
    var isSafeNotificationPercent: Bool {
        isFinite && self >= 0 && rounded() < Double(Int.max)
    }
}

protocol NotificationSending: Sendable {
    func requestAuthorization() async throws -> Bool
    func send(_ alert: UsageAlert) async throws
}

struct AlertManager: Sendable {
    private let evaluator: AlertEvaluator
    private let sender: any NotificationSending

    init(evaluator: AlertEvaluator = AlertEvaluator(), sender: any NotificationSending) {
        self.evaluator = evaluator
        self.sender = sender
    }

    func evaluateAndNotify(
        key: KeyConfiguration,
        snapshot: UsageSnapshot,
        preferences: CredentialUsagePreferences,
        applicationNotificationsEnabled: Bool,
        shouldDeliver: @escaping @Sendable () async -> Bool = { true }
    ) async throws -> [UsageAlert] {
        guard applicationNotificationsEnabled, preferences.notificationsEnabled else {
            return []
        }

        let alerts = evaluator.evaluate(key: key, snapshot: snapshot, rules: preferences.alertRules)
        return try await deliver(
            alerts,
            shouldDeliver: shouldDeliver
        )
    }

    private func deliver(
        _ alerts: [UsageAlert],
        shouldDeliver: @escaping @Sendable () async -> Bool
    ) async throws -> [UsageAlert] {
        guard !alerts.isEmpty else {
            return []
        }
        guard !Task.isCancelled, await shouldDeliver() else {
            evaluator.restoreEligibility(for: alerts)
            return alerts
        }
        let authorized: Bool
        do {
            authorized = try await sender.requestAuthorization()
        } catch {
            evaluator.restoreEligibility(for: alerts)
            throw error
        }
        guard authorized else {
            evaluator.restoreEligibility(for: alerts)
            return alerts
        }
        for (index, alert) in alerts.enumerated() {
            guard !Task.isCancelled, await shouldDeliver() else {
                evaluator.restoreEligibility(for: alerts[index...])
                return alerts
            }
            guard evaluator.beginDelivery(of: alert) else {
                evaluator.restoreEligibility(for: [alert])
                continue
            }
            do {
                try await sender.send(alert)
                evaluator.finishDelivery(of: alert)
            } catch {
                evaluator.restoreEligibility(for: alerts[index...])
                throw error
            }
        }
        return alerts
    }
}

protocol UserNotificationCenterServing: AnyObject {
    var delegate: (any UNUserNotificationCenterDelegate)? { get set }
    func currentAuthorizationStatus() async -> UNAuthorizationStatus
    func requestAuthorization(options: UNAuthorizationOptions) async throws -> Bool
    func add(_ request: UNNotificationRequest) async throws
    func setNotificationCategories(_ categories: Set<UNNotificationCategory>)
    func removeDeliveredNotifications(withIdentifiers identifiers: [String])
    func deliveredNotificationIdentifiers() async -> [String]
}

extension UserNotificationCenterServing {
    func deliveredNotificationIdentifiers() async -> [String] {
        []
    }
}

extension UNUserNotificationCenter: UserNotificationCenterServing {
    func currentAuthorizationStatus() async -> UNAuthorizationStatus {
        await withCheckedContinuation { continuation in
            getNotificationSettings { settings in
                continuation.resume(returning: settings.authorizationStatus)
            }
        }
    }

    func deliveredNotificationIdentifiers() async -> [String] {
        await withCheckedContinuation { continuation in
            getDeliveredNotifications { notifications in
                continuation.resume(returning: notifications.map(\.request.identifier))
            }
        }
    }
}

struct NotificationResponseContext {
    let actionIdentifier: String
    let categoryIdentifier: String
    let userInfo: [AnyHashable: Any]
    let requestIdentifier: String?
}

final class ForegroundNotificationDelegate:
    NSObject,
    UNUserNotificationCenterDelegate,
    @unchecked Sendable
{
    typealias EventHandler = @Sendable (UsageAlertNotificationEvent) async -> Void

    static let presentationOptions: UNNotificationPresentationOptions = [
        .banner,
        .list,
        .sound
    ]

    private let eventHandler: EventHandler?

    init(eventHandler: EventHandler? = nil) {
        self.eventHandler = eventHandler
        super.init()
    }

    func userNotificationCenter(
        _: UNUserNotificationCenter,
        willPresent _: UNNotification
    ) async -> UNNotificationPresentationOptions {
        Self.presentationOptions
    }

    func userNotificationCenter(
        _: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        await handle(Self.responseContext(from: response))
    }

    /// 提取响应上下文字段；与 UNNotificationResponse 解耦以便测试覆盖响应映射。
    static func responseContext(from response: UNNotificationResponse) -> NotificationResponseContext {
        let request = response.notification.request
        return responseContext(
            actionIdentifier: response.actionIdentifier,
            categoryIdentifier: request.content.categoryIdentifier,
            userInfo: request.content.userInfo,
            requestIdentifier: request.identifier
        )
    }

    static func responseContext(
        actionIdentifier: String,
        categoryIdentifier: String = "",
        userInfo: [AnyHashable: Any],
        requestIdentifier: String?
    ) -> NotificationResponseContext {
        NotificationResponseContext(
            actionIdentifier: actionIdentifier,
            categoryIdentifier: categoryIdentifier,
            userInfo: userInfo,
            requestIdentifier: requestIdentifier
        )
    }

    /// 处理通知响应；与 UNNotificationResponse 解耦以便单元测试覆盖 action/open/dismiss 分支。
    func handle(
        actionIdentifier: String,
        userInfo: [AnyHashable: Any],
        requestIdentifier: String?,
        categoryIdentifier: String = ""
    ) async {
        await handle(Self.responseContext(
            actionIdentifier: actionIdentifier,
            categoryIdentifier: categoryIdentifier,
            userInfo: userInfo,
            requestIdentifier: requestIdentifier
        ))
    }

    func handle(_ context: NotificationResponseContext) async {
        guard let event = Self.event(for: context) else { return }
        await eventHandler?(event)
    }

    /// 仅用量预警通知的默认点击映射为 `.open`；更新通知等其他默认点击不路由到设置窗口。
    static func event(for context: NotificationResponseContext) -> UsageAlertNotificationEvent? {
        let payload = UsageAlertNotificationPayload(userInfo: context.userInfo)
        switch context.actionIdentifier {
        case UsageAlertNotification.acknowledgeActionIdentifier:
            guard let payload else { return nil }
            return .acknowledge(payload: payload, requestIdentifier: context.requestIdentifier)
        case UNNotificationDefaultActionIdentifier:
            guard isUsageAlertResponse(context) else { return nil }
            return .open(payload: payload)
        case UNNotificationDismissActionIdentifier:
            return .dismiss
        default:
            return .unknown(context.actionIdentifier)
        }
    }

    /// 仅用量预警通知（category 或 identifier 前缀匹配）的默认点击才路由 `.open`；
    /// 更新通知等其它通知保持原行为（仅激活 app），即使携带可解析的 payload 也不打开设置。
    private static func isUsageAlertResponse(_ context: NotificationResponseContext) -> Bool {
        context.categoryIdentifier == UsageAlertNotification.categoryIdentifier
            || context.requestIdentifier?.hasPrefix(UsageAlertNotification.requestIdentifierPrefix) == true
    }
}

private final class NotificationCenterReference: @unchecked Sendable {
    let center: any UserNotificationCenterServing

    init(_ center: any UserNotificationCenterServing) {
        self.center = center
    }
}

final class UserNotificationSender: NotificationSending, @unchecked Sendable {
    private let center: any UserNotificationCenterServing
    private let timeZone: TimeZone
    private let foregroundDelegate: ForegroundNotificationDelegate

    init(
        center: any UserNotificationCenterServing = UNUserNotificationCenter.current(),
        timeZone: TimeZone = .autoupdatingCurrent,
        onAcknowledge: @escaping @Sendable (UsageAlertNotificationPayload) async -> Void = { _ in },
        onOpen: @escaping @Sendable (UUID?) async -> Void = { _ in }
    ) {
        self.center = center
        self.timeZone = timeZone
        center.setNotificationCategories([UsageAlertNotification.category])
        let centerReference = NotificationCenterReference(center)
        let foregroundDelegate = ForegroundNotificationDelegate { event in
            switch event {
            case let .acknowledge(payload, requestIdentifier):
                await onAcknowledge(payload)
                if let requestIdentifier {
                    let delivered = await centerReference.center.deliveredNotificationIdentifiers()
                    let identifiers = UsageAlertNotification.acknowledgementRemovalIdentifiers(
                        clickedIdentifier: requestIdentifier,
                        keyID: payload.keyID,
                        metricID: payload.metricID,
                        deliveredIdentifiers: delivered
                    )
                    centerReference.center.removeDeliveredNotifications(
                        withIdentifiers: identifiers
                    )
                }
            case let .open(payload):
                await onOpen(payload?.keyID)
            case .dismiss, .unknown:
                break
            }
        }
        self.foregroundDelegate = foregroundDelegate
        center.delegate = foregroundDelegate
    }

    func requestAuthorization() async throws -> Bool {
        switch await center.currentAuthorizationStatus() {
        case .notDetermined:
            return try await center.requestAuthorization(options: [.alert, .sound])
        case .authorized, .provisional, .ephemeral:
            return true
        case .denied:
            return false
        @unknown default:
            return false
        }
    }

    func send(_ alert: UsageAlert) async throws {
        let content = UNMutableNotificationContent()
        content.title = alert.notificationTitle
        content.body = alert.notificationBody(timeZone: timeZone)
        content.sound = .default
        content.categoryIdentifier = UsageAlertNotification.categoryIdentifier
        content.userInfo = alert.notificationUserInfo
        let request = UNNotificationRequest(
            identifier: alert.notificationRequestIdentifier,
            content: content,
            trigger: nil
        )
        try await center.add(request)
    }
}
