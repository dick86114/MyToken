import AppKit
import SwiftUI

enum MinimalUsageCardMetrics {
    /// 卡片内容与左右边框的间距；右侧保持 12–14pt，进度条不顶右边框。
    static let cardHorizontalPadding: CGFloat = 12
    static let cardVerticalPadding: CGFloat = 6
    /// 整卡单行内容高度：13pt 小字行 + 2pt 间距 + 5pt 进度条。
    static let cardContentHeight: CGFloat = 20
    static let headerSpacing: CGFloat = 5
    static let avatarSize: CGFloat = 18
    /// logo 点击/悬停透明热区边长（≥24pt）；负 padding 抵消外扩，视觉头像与布局尺寸保持 18pt。
    static let logoHitTargetSize: CGFloat = 24
    static var logoHitExpansion: CGFloat { (logoHitTargetSize - avatarSize) / 2 }
    /// 刷新中 logo 外圈环形进度的尺寸：以 overlay 方式绘制，不参与布局、不撑开卡片。
    static let logoSpinnerSize: CGFloat = 24
    static let logoSpinnerLineWidth: CGFloat = 1.6
    static let headerContentSpacing: CGFloat = 10
    /// 三列进度列时的每列固定宽度（C1：84pt）；1/2 列按三列总宽重新均分。
    static let columnWidth: CGFloat = 84
    static let columnSpacing: CGFloat = 10
    /// 进度区固定三列总宽（3×84 + 2×10 = 272pt）：1/2/3 列都占满该总宽，保持右侧 12pt 安全边距。
    static let progressGroupWidth: CGFloat = 3 * columnWidth + 2 * columnSpacing
    /// 紧凑数值列（如 NewAPI 的 4 个 Token 统计）沿用原 54pt，避免四列挤掉左侧身份区。
    static let valueColumnWidth: CGFloat = 54
    /// 进度列宽：1 列 272pt 铺满；2 列各均分 (272-10)/2 = 131pt；3 列各 84pt；超 3 列回退 84pt。
    static func progressColumnWidth(for progressCount: Int) -> CGFloat {
        progressColumnWidth(for: progressCount, groupWidth: progressGroupWidth)
    }

    /// 指定进度区总宽 `groupWidth` 下的进度列宽：n=1 整条；n=2 各半；n=3 各 1/3（列距 10pt）。
    /// 回退默认 `progressGroupWidth = 272` 时即现状 272 / 131 / 84。
    static func progressColumnWidth(for progressCount: Int, groupWidth: CGFloat) -> CGFloat {
        switch progressCount {
        case 0:
            return 0
        case 1:
            return groupWidth
        case 2:
            return (groupWidth - columnSpacing) / 2
        default:
            return (groupWidth - 2 * columnSpacing) / 3
        }
    }

    /// 别名列宽自适应（计划 §6，MIN_COL=84 表格口径）：
    /// `M = clamp(ceil(maxAliasWidth + 1), aliasColumnMin, MAX_ALIAS(K))`，
    /// `MAX_ALIAS(K) = adaptiveRowBudget − progressGroupMinimum(K)`（K=3→83、K=2→115、K=1→155）。
    /// 内容行 388 = 左 12 + logo 18 + 间距 5 + 别名列 M + 组间距 10 + 进度区 (355 − M) + 右 12。
    static let aliasColumnMin: CGFloat = 48
    /// 内容行中别名列宽 + 进度区总宽的预算：388 − 12 − 18 − 5 − 10 − 12 = 355。
    static let adaptiveRowBudget: CGFloat = 355
    /// 无进度卡（纯余额 / 纯数值 / 空列表）回退现状常数：M=83、remaining=272、组左缘 x=128。
    static let aliasColumnFallback: CGFloat = 83

    /// 各档最大进度列数 K 的进度区最小总宽 progressMin(K)：K=3 → 272（3×84+2×10）、
    /// K=2 → 240（2×115+10）、K=1 → 200；K=0 回退现状 272。
    static func progressMin(for maxColumns: Int) -> CGFloat {
        switch maxColumns {
        case 3...:
            return 272
        case 2:
            return 240
        case 1:
            return 200
        default:
            return progressGroupWidth
        }
    }

    /// MAX_ALIAS(K) = 355 − progressMin(K)：K=3 → 83、K=2 → 115、K=1 → 155、K=0 → 83。
    static func maxAliasLimit(for maxColumns: Int) -> CGFloat {
        adaptiveRowBudget - progressMin(for: maxColumns)
    }

    /// 别名列宽纯函数：`M = clamp(ceil(maxAliasWidth + 1), 48, MAX_ALIAS(K))`；
    /// K ≤ 0 时回退现状常数 83。
    static func adaptiveAliasWidth(maxAliasWidth: CGFloat, maxColumns: Int) -> CGFloat {
        guard maxColumns > 0 else { return aliasColumnFallback }
        let candidate = (maxAliasWidth + 1).rounded(.up)
        return min(max(candidate, aliasColumnMin), maxAliasLimit(for: maxColumns))
    }

    /// 别名自然宽（pt）：与身份区别名文本同一字体度量（12pt semibold，不含 tracking 略偏保守），按别名缓存。
    static func naturalAliasWidth(_ alias: String) -> CGFloat {
        MinimalAliasWidthCache.shared.width(for: alias)
    }
    static let columnTopHeight: CGFloat = 13
    static let columnTopSpacing: CGFloat = 2
    static let barHeight: CGFloat = 5
    static let nameSize: CGFloat = 12
    static let labelSize: CGFloat = 10
    static let resetSize: CGFloat = 9.5
    static let percentSize: CGFloat = 9.5
    static let periodFallbackSize: CGFloat = 9.5
    /// P2 周期图标（12pt 线性，次要色）与百分比左簇间距。
    static let periodIconSize: CGFloat = 12
    static let periodIconLineWidth: CGFloat = 1.25
    static let periodClusterSpacing: CGFloat = 2.5
    static let periodMinimumGap: CGFloat = 1
    static let valueSize: CGFloat = 10.5
    static let balanceAmountSize: CGFloat = 14
    static let compositionSize: CGFloat = 10
    /// 余额态别名最小保留宽：总额过宽（大额余额）时先压缩总额，别名至少保留该宽度。
    static let balanceAliasMinimumWidth: CGFloat = 64
    /// 居中总额与右下角构成小字的最小水平净距：构成可用宽 = 总额右缘 + 该间距 → 内容区右缘。
    static let balanceCompositionSpacing: CGFloat = 10
    static var cardHeight: CGFloat { cardContentHeight + cardVerticalPadding * 2 }
}

/// 极简卡片的纯展示规则：列选择沿用简洁卡清单，进度以条长、健康度颜色和 P2 左簇读数表达。
enum MinimalUsageCardPresentation {
    /// P2「图标前置·左簇」周期表达：图标 + 短标题 + 全称（VoiceOver / tooltip）。
    struct PeriodPresentation: Equatable {
        enum Icon: Equatable {
            case clock
            case weekCalendar
            case calendar
            case flame
            /// 自定义周期无专属图标，回退短字（如 30天）。
            case text
        }

        let icon: Icon
        /// 短标题 / 自定义短字回退（5h / 周 / 月 / 加油 / 30天）。
        let title: String
        /// 周期全称，用于 VoiceOver 合并 label 与鼠标 tooltip。
        let fullName: String

        var helpText: String { fullName }

        var systemImageName: String? {
            switch icon {
            case .clock: return "clock"
            case .calendar: return "calendar"
            case .flame: return "flame"
            case .weekCalendar, .text: return nil
            }
        }
    }

    struct Column: Equatable, Identifiable {
        let id: String
        let period: PeriodPresentation
        let presentation: NormalizedUsageMetricPresentation
        let metric: NormalizedUsageMetric
        let percentText: String?
        let valueText: String?
        let resetText: String?

        var title: String { period.title }
    }

    struct Balance: Equatable {
        let id: String
        let amountText: String
        let exactAmountText: String
        let compositionText: String?
    }

    enum Content: Equatable {
        case balance(Balance)
        /// 极简档只展示周期指标列；聚合型（OpenDesign 等）的行尾余额不再渲染。
        case windows(columns: [Column])
    }

    enum LogoAction: Equatable {
        case failureDetails
        case refresh
        case disabled
    }

    /// 极简卡 logo 即刷新入口：刷新中/停用不可点，失败态打开刷新失败详情，其余点击刷新。
    static func logoAction(
        isEnabled: Bool,
        isRefreshing: Bool,
        hasError: Bool
    ) -> LogoAction {
        if !isEnabled || isRefreshing { return .disabled }
        if hasError { return .failureDetails }
        return .refresh
    }

    /// logo 无障碍语义：正常态为「刷新 <别名>」，刷新中/失败/停用直接写入状态。
    static func logoAccessibilityLabel(
        displayName: String,
        isEnabled: Bool,
        isRefreshing: Bool,
        hasError: Bool
    ) -> String {
        if !isEnabled { return "刷新 \(displayName)，已停用" }
        if isRefreshing { return "正在刷新 \(displayName)" }
        if hasError { return "查看刷新失败详情" }
        return "刷新 \(displayName)"
    }

    /// logo 悬停提示：正常态提示刷新，失败态沿用现有失败原因提示。
    static func logoHelpText(
        displayName: String,
        isEnabled: Bool,
        isRefreshing: Bool,
        hasError: Bool,
        failureTooltip: String
    ) -> String {
        if !isEnabled { return "刷新 \(displayName)，已停用" }
        if isRefreshing { return "正在刷新 \(displayName)" }
        if hasError { return failureTooltip }
        return "刷新 \(displayName)"
    }

    static func content(
        providerID: ProviderID,
        metadata: [String: String],
        metrics: [NormalizedUsageMetric],
        now: Date,
        timeZone: TimeZone = .current
    ) -> Content {
        let spec = UsageCardDensityPolicy.compactSpec(
            providerID: providerID,
            metadata: metadata
        )
        let ordered = UsageCardDensityPolicy.orderedMetrics(
            providerID: providerID,
            metadata: metadata,
            metrics: metrics
        )

        if ordered.count == 1, ordered[0].presentation == .balance {
            return .balance(balanceModel(for: ordered[0], metrics: metrics))
        }
        if ordered.isEmpty, let balance = metrics.first(where: { $0.presentation == .balance }) {
            return .balance(balanceModel(for: balance, metrics: metrics))
        }

        let columns = ordered.map { metric in
            let period = period(for: metric)
            let isProgress = metric.presentation == .progress
            return Column(
                id: metric.id,
                period: period,
                presentation: metric.presentation,
                metric: metric,
                percentText: isProgress
                    ? UsageFormatter.displayPercentText(metric.displayedPercent)
                    : nil,
                valueText: isProgress
                    ? nil
                    : valueText(for: metric, context: period.title),
                resetText: isProgress && spec.showsResetTime
                    ? displayRemainingText(until: metric.windowEnd, now: now)
                    : nil
            )
        }

        return .windows(columns: columns)
    }

    /// 卡片总述：余额型含余额与构成；周期列只读各列周期/倒计时/数值，聚合型不再朗读余额。
    static func accessibilityLabel(
        displayName: String,
        hasSnapshot: Bool,
        content: Content
    ) -> String {
        guard hasSnapshot else { return displayName }
        switch content {
        case let .balance(balance):
            if let composition = balance.compositionText {
                return "\(displayName)，余额 \(balance.exactAmountText)，\(composition)"
            }
            return "\(displayName)，余额 \(balance.exactAmountText)"
        case let .windows(columns):
            let parts = columns.map(columnAccessibilityLabel)
            return parts.isEmpty
                ? displayName
                : "\(displayName)，\(parts.joined(separator: "，"))"
        }
    }

    static func columnAccessibilityLabel(_ column: Column) -> String {
        if column.presentation == .progress {
            var parts = [column.period.fullName]
            if let percentText = column.percentText, percentText != "—" {
                parts.append("已用 \(percentText)")
            }
            if let reset = spokenResetText(from: column.resetText) {
                parts.append(reset)
            }
            return parts.joined(separator: "，")
        }
        if let resetText = column.resetText {
            return "\(column.title)，\(resetText)"
        }
        if column.metric.unit == .currency {
            let amount = UsageFormatter.exactCurrencyText(
                column.metric.value,
                currencyCode: column.metric.currencyCode,
                context: column.title
            )
            return "\(column.title)，\(amount)"
        }
        if let valueText = column.valueText, !valueText.isEmpty {
            return "\(column.title)，\(valueText)"
        }
        return column.title
    }

    static func columnTitle(for metric: NormalizedUsageMetric) -> String {
        period(for: metric).title
    }

    /// P2 周期映射：5h 时钟、周自绘 7 日历、月日历、加油火焰，自定义周期回退短字。
    static func period(for metric: NormalizedUsageMetric) -> PeriodPresentation {
        let identifier = metric.id.lowercased()
        let label = metric.label
        if identifier.contains("bonus") || label.contains("加油") {
            return PeriodPresentation(icon: .flame, title: "加油", fullName: "加油包")
        }
        switch identifier {
        case "five-hour", "fivehour":
            return PeriodPresentation(icon: .clock, title: "5h", fullName: "5 小时")
        case "weekly":
            return PeriodPresentation(icon: .weekCalendar, title: "周", fullName: "周")
        case "monthly", "plan-total", "credit-progress":
            return PeriodPresentation(icon: .calendar, title: "月", fullName: "月")
        case "today-token":
            return PeriodPresentation(icon: .text, title: "今日", fullName: "今日")
        case "one-day-token":
            return PeriodPresentation(icon: .text, title: "24h", fullName: "24 小时")
        case "seven-day-token":
            return PeriodPresentation(icon: .weekCalendar, title: "7d", fullName: "7 天")
        case "thirty-day-token":
            return PeriodPresentation(icon: .text, title: "30d", fullName: "30 天")
        default:
            break
        }
        let compactLabel = CompactUsageCardPresentation.compactPeriodLabel(for: metric)
        switch compactLabel {
        case "5小时":
            return PeriodPresentation(icon: .clock, title: "5h", fullName: "5 小时")
        case "周":
            return PeriodPresentation(icon: .weekCalendar, title: "周", fullName: "周")
        case "月":
            return PeriodPresentation(icon: .calendar, title: "月", fullName: "月")
        default:
            let shortText = customPeriodShortText(compactLabel)
            if shortText == "7d" {
                return PeriodPresentation(icon: .weekCalendar, title: "7d", fullName: "7 天")
            }
            if shortText == "7天" {
                return PeriodPresentation(icon: .weekCalendar, title: "周", fullName: "周")
            }
            let fullName = customPeriodFullName(metric.label, fallback: shortText)
            return PeriodPresentation(icon: .text, title: shortText, fullName: fullName)
        }
    }

    private static func customPeriodShortText(_ raw: String) -> String {
        var text = raw
            .replacingOccurrences(of: " ", with: "")
            .replacingOccurrences(of: "　", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasSuffix("用量") {
            text.removeLast(2)
        }
        switch text {
        case "5小时":
            return "5h"
        case "每周":
            return "周"
        case "每月":
            return "月"
        default:
            return text.isEmpty ? "—" : text
        }
    }

    private static func customPeriodFullName(_ rawLabel: String, fallback: String) -> String {
        var text = rawLabel.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasSuffix("用量") {
            text.removeLast(2)
        }
        let parts = text.split(whereSeparator: { $0.isWhitespace }).map(String.init)
        let collapsed = parts.joined(separator: " ")
        guard !collapsed.isEmpty else { return fallback }
        switch collapsed {
        case "5小时", "5 小时":
            return "5 小时"
        case "每周":
            return "周"
        case "每月":
            return "月"
        default:
            return collapsed
        }
    }

    /// 现有极简内部短格式（`剩 4h07m` / `已结束`）；保留作为展示变形的输入。
    static func remainingText(until end: Date?, now: Date) -> String? {
        guard let end else { return nil }
        guard end > now else { return "已结束" }

        let totalMinutes = max(1, Int(end.timeIntervalSince(now) / 60))
        let dayMinutes = 24 * 60
        let days = totalMinutes / dayMinutes
        let remainingMinutes = totalMinutes - days * dayMinutes
        let hours = remainingMinutes / 60
        let minutes = remainingMinutes - hours * 60

        if days > 0 {
            return hours > 0 ? "剩 \(days)d\(twoDigit(hours))h" : "剩 \(days)d"
        }
        if hours > 0 {
            return minutes > 0 ? "剩 \(hours)h\(twoDigit(minutes))m" : "剩 \(hours)h"
        }
        return "剩 \(minutes)m"
    }

    /// P2 时间展示变形（仅极简档）：去「剩」、0d 省略、单值去前导零、复合保留两位小单位。
    /// 非「剩 …」文案（如「已结束」）与无法解析的未知 / 负值输入原样回退。
    static func displayRemainingText(from remainingText: String) -> String {
        let trimmed = remainingText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.hasPrefix("剩") else { return remainingText }
        var body = trimmed.dropFirst()
        body = body.drop(while: { $0.isWhitespace })
        guard let parts = parseDuration(body) else { return remainingText }
        if parts.days > 0 {
            return parts.hours > 0
                ? "\(parts.days)d\(twoDigit(parts.hours))h"
                : "\(parts.days)d"
        }
        if parts.hours > 0 {
            return parts.minutes > 0
                ? "\(parts.hours)h\(twoDigit(parts.minutes))m"
                : "\(parts.hours)h"
        }
        return "\(parts.minutes)m"
    }

    /// 从截止时间直接产出极简档展示文案（nil 保持 nil）。
    static func displayRemainingText(until end: Date?, now: Date) -> String? {
        guard let legacy = remainingText(until: end, now: now) else { return nil }
        return displayRemainingText(from: legacy)
    }

    /// 将极简展示文案转成 VoiceOver 口语化重置时间。
    static func spokenResetText(from displayText: String?) -> String? {
        guard let displayText else { return nil }
        let trimmed = displayText.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed == "已结束" { return trimmed }
        guard let parts = parseDuration(trimmed[...]) else { return trimmed }
        var components: [String] = []
        if parts.days > 0 { components.append("\(parts.days) 天") }
        if parts.hours > 0 { components.append("\(parts.hours) 小时") }
        if parts.minutes > 0 || components.isEmpty { components.append("\(parts.minutes) 分钟") }
        return components.joined(separator: " ") + "后重置"
    }

    /// 解析 `d` / `h` / `m`（按此顺序、可省略前项）的时长。
    private static func parseDuration(
        _ text: Substring
    ) -> (days: Int, hours: Int, minutes: Int)? {
        var index = text.startIndex
        let end = text.endIndex
        var days = 0
        var hours = 0
        var minutes = 0
        var seen = Set<Character>()
        var lastOrder = -1

        while index < end {
            let numberStart = index
            while index < end, text[index].isASCII, text[index].isNumber {
                index = text.index(after: index)
            }
            guard index > numberStart, index < end else { return nil }
            let unit = text[index]
            let order: Int
            switch unit {
            case "d": order = 0
            case "h": order = 1
            case "m": order = 2
            default: return nil
            }
            guard order > lastOrder, !seen.contains(unit),
                  let value = Int(text[numberStart..<index])
            else { return nil }
            seen.insert(unit)
            lastOrder = order
            index = text.index(after: index)
            switch unit {
            case "d": days = value
            case "h": hours = value
            default: minutes = value
            }
        }
        guard !seen.isEmpty else { return nil }
        return (days, hours, minutes)
    }

    static func valueText(for metric: NormalizedUsageMetric, context: String? = nil) -> String {
        switch metric.presentation {
        case .balance:
            return UsageFormatter.currencyTextWithUnit(
                metric.value,
                currencyCode: metric.currencyCode,
                context: context
            )
        case .value:
            switch metric.unit {
            case .currency:
                return UsageFormatter.currencyTextWithUnit(
                    metric.value,
                    currencyCode: metric.currencyCode,
                    context: context
                )
            case .token:
                return UsageFormatter.compactMetricValue(metric.value)
            case .request, .boolean, .text:
                return UsageFormatter.numberText(metric.value, grouping: true)
            }
        case .status:
            return metric.healthState == .unavailable ? "不可用" : "可用"
        case .progress:
            return ""
        }
    }

    static func balanceCompositionText(
        balance: NormalizedUsageMetric,
        metrics: [NormalizedUsageMetric]
    ) -> String? {
        let compositionMetrics = BalanceCompositionPolicy.compactMetrics(in: metrics)
        guard !compositionMetrics.isEmpty else { return nil }
        let parts = compositionMetrics.map { metric in
            let entry = BalanceCompositionPolicy.compactEntry(for: metric)
            let currencyCode = metric.currencyCode ?? balance.currencyCode
            let amount = UsageFormatter.currencyTextWithUnit(
                metric.value,
                currencyCode: currencyCode,
                context: entry.compactLabel
            )
            return "\(entry.compactLabel) \(amount)"
        }
        return parts.joined(separator: " / ")
    }

    private static func balanceModel(
        for metric: NormalizedUsageMetric,
        metrics: [NormalizedUsageMetric]
    ) -> Balance {
        Balance(
            id: metric.id,
            amountText: UsageFormatter.currencyTextWithUnit(
                metric.value,
                currencyCode: metric.currencyCode
            ),
            exactAmountText: UsageFormatter.exactCurrencyText(
                metric.value,
                currencyCode: metric.currencyCode
            ),
            compositionText: balanceCompositionText(
                balance: metric,
                metrics: metrics
            )
        )
    }

    private static func twoDigit(_ value: Int) -> String {
        value < 10 ? "0\(value)" : "\(value)"
    }
}

/// 别名自然宽缓存：12pt semibold（与身份区别名文本同字体），按别名字符串缓存测量结果，
/// 仅在出现新别名时测量一次；卡片每帧只做纯算术，不触发额外布局测量。
final class MinimalAliasWidthCache: @unchecked Sendable {
    static let shared = MinimalAliasWidthCache()
    private let cache = NSCache<NSString, NSNumber>()
    private let lock = NSLock()
    private let font: NSFont

    init(font: NSFont = NSFont.systemFont(ofSize: MinimalUsageCardMetrics.nameSize, weight: .semibold)) {
        self.font = font
        cache.countLimit = 512
    }

    func width(for alias: String) -> CGFloat {
        let key = alias as NSString
        lock.lock()
        let cached = cache.object(forKey: key)
        lock.unlock()
        if let cached {
            return CGFloat(cached.doubleValue)
        }
        let measured = (alias as NSString).size(withAttributes: [.font: font]).width
        lock.lock()
        cache.setObject(NSNumber(value: Double(measured)), forKey: key)
        lock.unlock()
        return measured
    }

    /// 测试用：清空缓存（不影响结果，只重置内存中的测量条目）。
    func removeAll() {
        lock.lock()
        cache.removeAllObjects()
        lock.unlock()
    }
}

/// 极简弹窗别名列宽自适应布局（纯算术，每帧一次；同一渲染帧内所有卡共用同一实例）。
/// `M = clamp(ceil(maxAliasWidth + 1), 48, MAX_ALIAS(K))`，`remaining = 355 − M`，
/// 进度区左缘 `x = 12 + 18 + 5 + M + 10 = 45 + M`（相对卡片左缘），右缘恒 400。
/// 无进度卡（K=0 / 空列表）时回退现状常数：M=83、remaining=272、x=128。
struct MinimalAliasLayout: Equatable {
    /// 当前可见列表内进度列数最大值 K（1/2/3；0 表示回退现状）。
    let maxColumns: Int
    /// 当前可见列表内别名自然宽最大值（pt）。
    let maxAliasWidth: CGFloat
    /// 全局别名列宽 M（pt）。
    let aliasColumnWidth: CGFloat
    /// 进度区总宽 remaining = 355 − M（pt）。
    let progressGroupWidth: CGFloat
    /// 进度区左缘 x = 45 + M（相对卡片左缘，pt）。
    let progressGroupLeftX: CGFloat

    /// 无进度卡回退现状：M=83、remaining=272、x=128。
    static let legacy = MinimalAliasLayout(
        maxColumns: 0,
        maxAliasWidth: 0,
        aliasColumnWidth: MinimalUsageCardMetrics.aliasColumnFallback,
        progressGroupWidth: MinimalUsageCardMetrics.progressGroupWidth,
        progressGroupLeftX: MinimalUsageCardMetrics.cardHorizontalPadding
            + MinimalUsageCardMetrics.avatarSize
            + MinimalUsageCardMetrics.headerSpacing
            + MinimalUsageCardMetrics.aliasColumnFallback
            + MinimalUsageCardMetrics.headerContentSpacing
    )

    var isFallback: Bool { maxColumns <= 0 }

    /// 进度列数 n 的列宽：n=1 → remaining；n=2 → (remaining−10)/2；n=3 → (remaining−20)/3；n=0 → 0。
    func columnWidth(for progressCount: Int) -> CGFloat {
        MinimalUsageCardMetrics.progressColumnWidth(
            for: progressCount,
            groupWidth: progressGroupWidth
        )
    }

    /// 由已测量的最大别名宽（pt）与最大进度列数 K 计算布局；K ≤ 0 时回退现状常数。
    static func adaptiveLayout(maxAliasWidth: CGFloat, maxColumns: Int) -> MinimalAliasLayout {
        guard maxColumns > 0 else { return .legacy }
        let aliasColumn = MinimalUsageCardMetrics.adaptiveAliasWidth(
            maxAliasWidth: maxAliasWidth,
            maxColumns: maxColumns
        )
        let remaining = MinimalUsageCardMetrics.adaptiveRowBudget - aliasColumn
        return MinimalAliasLayout(
            maxColumns: maxColumns,
            maxAliasWidth: maxAliasWidth,
            aliasColumnWidth: aliasColumn,
            progressGroupWidth: remaining,
            progressGroupLeftX: MinimalUsageCardMetrics.cardHorizontalPadding
                + MinimalUsageCardMetrics.avatarSize
                + MinimalUsageCardMetrics.headerSpacing
                + aliasColumn
                + MinimalUsageCardMetrics.headerContentSpacing
        )
    }

    /// 任务口径纯函数 `adaptiveLayout(aliases:maxColumns:)`：按当前可见列表全部别名自然宽
    /// （字体度量 12pt semibold、按别名缓存）计算 M / remaining / x；空列表或 K ≤ 0 回退现状。
    static func adaptiveLayout(aliases: [String], maxColumns: Int) -> MinimalAliasLayout {
        guard !aliases.isEmpty, maxColumns > 0 else { return .legacy }
        let maxWidth = aliases.map { MinimalUsageCardMetrics.naturalAliasWidth($0) }.max() ?? 0
        return adaptiveLayout(maxAliasWidth: maxWidth, maxColumns: maxColumns)
    }

    /// 按当前弹窗可见凭证列表计算：别名取全部可见凭证的 `displayName`（含余额卡），
    /// K 取有进度列的卡片的进度列数最大值（纯余额 / 纯数值 / 无快照 / 空列表 → K=0 → 回退现状）。
    @MainActor
    static func adaptiveLayout(states: [KeyUsageState], now: Date) -> MinimalAliasLayout {
        guard !states.isEmpty else { return .legacy }
        let aliases = states.map { $0.configuration.displayName }
        var maxColumns = 0
        for state in states {
            let content = MinimalUsageCardPresentation.content(
                providerID: state.configuration.providerID,
                metadata: state.configuration.metadata,
                metrics: state.snapshot?.normalizedMetrics ?? [],
                now: now
            )
            guard case let .windows(columns) = content else { continue }
            let progressCount = columns.filter { $0.presentation == .progress }.count
            maxColumns = max(maxColumns, progressCount)
        }
        return adaptiveLayout(aliases: aliases, maxColumns: maxColumns)
    }
}

private struct MinimalAliasLayoutKey: EnvironmentKey {
    static let defaultValue: MinimalAliasLayout = .legacy
}

extension EnvironmentValues {
    /// 弹窗级别名自适应布局（`UsagePopoverView.minimalCardViews` 按当前可见凭证列表注入；
    /// 同帧所有极简卡共用同一 M / remaining / x）。未注入时回退现状常数。
    var minimalAliasLayout: MinimalAliasLayout {
        get { self[MinimalAliasLayoutKey.self] }
        set { self[MinimalAliasLayoutKey.self] = newValue }
    }
}

struct MinimalUsageCardView: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.minimalAliasLayout) private var minimalAliasLayout
    @State private var showsFailureDetails = false

    let state: KeyUsageState
    let now: Date
    var refreshCredential: () -> Void = {}
    var retryCredential: () -> Void = {}

    private var content: MinimalUsageCardPresentation.Content {
        MinimalUsageCardPresentation.content(
            providerID: state.configuration.providerID,
            metadata: state.configuration.metadata,
            metrics: state.snapshot?.normalizedMetrics ?? [],
            now: now
        )
    }

    private var logoAction: MinimalUsageCardPresentation.LogoAction {
        MinimalUsageCardPresentation.logoAction(
            isEnabled: state.configuration.isEnabled,
            isRefreshing: state.isRefreshing,
            hasError: state.error != nil
        )
    }

    private var logoAccessibilityLabel: String {
        MinimalUsageCardPresentation.logoAccessibilityLabel(
            displayName: state.configuration.displayName,
            isEnabled: state.configuration.isEnabled,
            isRefreshing: state.isRefreshing,
            hasError: state.error != nil
        )
    }

    private var logoHelpText: String {
        MinimalUsageCardPresentation.logoHelpText(
            displayName: state.configuration.displayName,
            isEnabled: state.configuration.isEnabled,
            isRefreshing: state.isRefreshing,
            hasError: state.error != nil,
            failureTooltip: UsageFormatter.refreshFailureTooltip(state: state)
        )
    }

    var body: some View {
        // 单行极简卡：左侧 logo（点击刷新）+ 别名；
        // 进度卡由弹窗按可见列表统一的 `MinimalAliasLayout`（M / K）把别名列封顶到 M，
        // 使同屏所有进度卡进度区左缘统一在 x = 45 + M（回退现状时 M=83、x=128）；
        // 余额/积分总额在卡片内容区水平居中、构成小字贴内容区右下角，由 MinimalBalanceHeaderLayout
        // 让别名、总额与构成三者协商宽度（别名槽 = min(M, 余额可让出左槽)，总额 / 构成位置不变）。
        Group {
            if let balance = balanceContent {
                MinimalBalanceHeaderLayout(
                    spacing: MinimalUsageCardMetrics.headerContentSpacing,
                    minimumHeaderWidth: MinimalUsageCardMetrics.avatarSize
                        + MinimalUsageCardMetrics.headerSpacing
                        + MinimalUsageCardMetrics.balanceAliasMinimumWidth,
                    compositionSpacing: MinimalUsageCardMetrics.balanceCompositionSpacing,
                    aliasColumnWidth: aliasLayout.isFallback ? nil : aliasLayout.aliasColumnWidth
                ) {
                    identityHeader
                    MinimalBalanceAmountText(model: balance)
                    if let compositionText = balance.compositionText {
                        MinimalBalanceCompositionText(text: compositionText)
                    }
                }
            } else {
                HStack(alignment: .center, spacing: MinimalUsageCardMetrics.headerContentSpacing) {
                    identityColumn

                    contentRow
                        .layoutPriority(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .frame(height: MinimalUsageCardMetrics.cardContentHeight)
        .padding(.horizontal, MinimalUsageCardMetrics.cardHorizontalPadding)
        .padding(.vertical, MinimalUsageCardMetrics.cardVerticalPadding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .modifier(UsageCardChrome(state: state, isExpired: isSubscriptionExpired))
        .contentShape(Rectangle())
        .accessibilityElement(children: .contain)
        .accessibilityLabel(accessibilityLabel)
    }

    /// 当前弹窗别名自适应布局：由弹窗经 `minimalAliasLayout` 环境注入（同一帧所有卡同值），
    /// 单独使用时默认回退现状常数（M=83、remaining=272、x=128）。
    private var aliasLayout: MinimalAliasLayout {
        minimalAliasLayout
    }

    /// 该卡进度列的列数（无进度列 / 非进度卡 → 0）。
    private var progressColumnCount: Int {
        guard state.snapshot != nil, case let .windows(columns) = content else { return 0 }
        return columns.filter { $0.presentation == .progress }.count
    }

    /// 进度卡身份区固定宽 = logo 18 + 头部间距 5 + 别名列 M（18 + 5 + 83 = 106pt）。
    private var progressIdentityWidth: CGFloat {
        MinimalUsageCardMetrics.avatarSize
            + MinimalUsageCardMetrics.headerSpacing
            + aliasLayout.aliasColumnWidth
    }

    private var identityHeader: some View {
        HStack(alignment: .center, spacing: MinimalUsageCardMetrics.headerSpacing) {
            logoButton

            aliasText
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// 别名文本：12pt semibold + tracking -0.01（与测量同字体）；超出槽宽时 0.78 缩字 + 尾截断，
    /// 并始终以 `.help(完整别名)` 给出完整提示；VoiceOver 由卡片合并 label 朗读完整别名。
    private var aliasText: some View {
        Text(state.configuration.displayName)
            .font(.system(size: MinimalUsageCardMetrics.nameSize, weight: .semibold))
            .tracking(-0.01)
            .lineLimit(1)
            .minimumScaleFactor(0.78)
            .truncationMode(.tail)
            .frame(maxWidth: .infinity, alignment: .leading)
            .help(state.configuration.displayName)
    }

    /// 进度卡身份区：封顶到 18 + 5 + M，与右侧进度区 10pt 间距 → 进度区左缘 x = 45 + M。
    private var progressIdentityHeader: some View {
        identityHeader
            .frame(width: progressIdentityWidth, alignment: .leading)
    }

    /// 身份列：进度卡固定 18 + 5 + M（同屏所有进度卡同一左缘）；非进度卡（数值列 / 状态行）
    /// 保持现状按可用宽度自适应占用。
    @ViewBuilder
    private var identityColumn: some View {
        if progressColumnCount > 0 {
            progressIdentityHeader
        } else {
            identityHeader
        }
    }

    /// 余额/积分型内容（有快照时）：总额居中、构成小字贴右下角，二者由布局保证不重叠。
    private var balanceContent: MinimalUsageCardPresentation.Balance? {
        guard state.snapshot != nil else { return nil }
        if case let .balance(balance) = content {
            return balance
        }
        return nil
    }

    /// 右侧用量区：余额态由 `balanceContent` 走「总额居中 + 构成右下角」布局、不会进入这里，
    /// 因此只需处理窗口列与状态文案。进度列行按弹窗统一的 `aliasLayout.progressGroupWidth`
    /// 均分（remaining = 355 − M）；非进度数值列行（NewAPI 4 列）保持现状右对齐 54pt 列。
    @ViewBuilder
    private var contentRow: some View {
        if state.snapshot != nil, case let .windows(columns) = content {
            if columns.isEmpty {
                statusRow
            } else if progressColumnCount > 0 {
                MinimalWindowColumnsRow(
                    columns: columns,
                    progressGroupWidth: aliasLayout.progressGroupWidth
                )
            } else {
                MinimalWindowColumnsRow(columns: columns)
            }
        } else {
            statusRow
        }
    }

    private var logoButton: some View {
        logoButtonContent
            // 热区外扩 3pt 到 24×24pt，负 padding 抵消外扩后的布局尺寸，头像视觉仍 18pt 且列位不变。
            .padding(-MinimalUsageCardMetrics.logoHitExpansion)
    }

    @ViewBuilder
    private var logoButtonContent: some View {
        switch logoAction {
        case .failureDetails:
            Button {
                showsFailureDetails = true
            } label: {
                logoHitContent
            }
            .buttonStyle(.plain)
            .pointingHandCursorOnHover()
            .popover(isPresented: $showsFailureDetails, arrowEdge: .bottom) {
                RefreshFailurePopover(
                    state: state,
                    retry: {
                        showsFailureDetails = false
                        retryCredential()
                    }
                )
            }
            .help(logoHelpText)
            .accessibilityLabel(logoAccessibilityLabel)
        case .refresh:
            Button(action: refreshCredential) {
                logoHitContent
            }
            .buttonStyle(.plain)
            .pointingHandCursorOnHover()
            .help(logoHelpText)
            .accessibilityLabel(logoAccessibilityLabel)
        case .disabled:
            logoHitContent
                .help(logoHelpText)
                .accessibilityLabel(logoAccessibilityLabel)
        }
    }

    /// 透明 24×24pt 热区，内部 18×18pt 头像居中；热区不改变头像视觉尺寸。
    private var logoHitContent: some View {
        logoAvatar
            .frame(
                width: MinimalUsageCardMetrics.logoHitTargetSize,
                height: MinimalUsageCardMetrics.logoHitTargetSize
            )
            .contentShape(Rectangle())
    }

    private var logoAvatar: some View {
        CompactAccountAvatar(
            providerID: state.configuration.providerID,
            size: MinimalUsageCardMetrics.avatarSize
        )
        .overlay(alignment: .topTrailing) {
            if state.error != nil {
                failureBadge
            }
        }
        .overlay {
            if state.isRefreshing {
                MinimalLogoRefreshRing()
            }
        }
    }

    private var failureBadge: some View {
        Image(systemName: "exclamationmark")
            .font(.system(size: 6, weight: .black))
            .foregroundStyle(.white)
            .frame(width: 10, height: 10)
            .background {
                Circle()
                    .fill(CompactPopoverPalette.criticalColor)
            }
            .overlay {
                Circle()
                    .strokeBorder(.white.opacity(0.85), lineWidth: 1)
            }
            .offset(x: 4, y: -4)
    }

    private var statusRow: some View {
        Text(UsageFormatter.statusText(state: state))
            .font(.system(size: 10.5))
            .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
            .lineLimit(1)
            .minimumScaleFactor(0.8)
    }

    private var isSubscriptionExpired: Bool {
        guard let end = state.snapshot?.subscriptionEndAt else { return false }
        return end <= now
    }

    private var accessibilityLabel: String {
        MinimalUsageCardPresentation.accessibilityLabel(
            displayName: state.configuration.displayName,
            hasSnapshot: state.snapshot != nil,
            content: content
        )
    }
}

/// 刷新中 logo 外圈的环形进度：作为 overlay 绘制，不改变头像尺寸或卡片高度。
private struct MinimalLogoRefreshRing: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isSpinning = false

    var body: some View {
        Circle()
            .trim(from: 0, to: 0.72)
            .stroke(
                CompactPopoverPalette.brand(colorScheme),
                style: StrokeStyle(
                    lineWidth: MinimalUsageCardMetrics.logoSpinnerLineWidth,
                    lineCap: .round
                )
            )
            .frame(
                width: MinimalUsageCardMetrics.logoSpinnerSize,
                height: MinimalUsageCardMetrics.logoSpinnerSize
            )
            .rotationEffect(.degrees(isSpinning ? 360 : 0))
            .onAppear {
                guard !reduceMotion else { return }
                withAnimation(.linear(duration: 0.9).repeatForever(autoreverses: false)) {
                    isSpinning = true
                }
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}

/// 进度/数值列行：进度列按弹窗统一的 `progressGroupWidth` 均分（回退现状 272pt 时即 1 列 272、
/// 2 列各 131、3 列各 84；自适应时 remaining = 355 − M），每列 P2 顶行「左簇 + 百分比 … 右侧去『剩』
/// 时间」+ 下方 12 段进度条；数值列保持 54pt；整体右对齐保留 12pt 安全边距。
struct MinimalWindowColumnsRow: View {
    let columns: [MinimalUsageCardPresentation.Column]
    var progressGroupWidth: CGFloat = MinimalUsageCardMetrics.progressGroupWidth

    private var progressColumnWidth: CGFloat {
        let progressCount = columns.filter { $0.presentation == .progress }.count
        return MinimalUsageCardMetrics.progressColumnWidth(
            for: progressCount,
            groupWidth: progressGroupWidth
        )
    }

    var body: some View {
        HStack(alignment: .center, spacing: MinimalUsageCardMetrics.columnSpacing) {
            ForEach(columns) { column in
                MinimalWindowColumn(column: column, progressWidth: progressColumnWidth)
            }
        }
        .frame(height: MinimalUsageCardMetrics.cardContentHeight)
        .fixedSize(horizontal: true, vertical: false)
    }
}

struct MinimalWindowColumn: View {
    @Environment(\.colorScheme) private var colorScheme
    let column: MinimalUsageCardPresentation.Column
    var progressWidth: CGFloat = MinimalUsageCardMetrics.columnWidth

    private var preferredWidth: CGFloat {
        column.presentation == .progress
            ? progressWidth
            : MinimalUsageCardMetrics.valueColumnWidth
    }

    private var subtitleColor: Color {
        CompactPopoverPalette.subtitle(colorScheme)
    }

    var body: some View {
        Group {
            switch column.presentation {
            case .progress:
                progressColumn
            case .value, .status, .balance:
                valueColumn
            }
        }
        .frame(width: preferredWidth, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityLabel)
    }

    /// P2 列内结构：顶行「左簇（周期图标 / 短字 + 百分比）… 右侧去『剩』时间」，
    /// 下方 12 段进度条；自定义周期无专属图标时左簇回退短字。
    private var progressColumn: some View {
        VStack(alignment: .leading, spacing: MinimalUsageCardMetrics.columnTopSpacing) {
            HStack(alignment: .center, spacing: 0) {
                HStack(
                    alignment: .center,
                    spacing: MinimalUsageCardMetrics.periodClusterSpacing
                ) {
                    MinimalPeriodLeadingView(
                        period: column.period,
                        color: subtitleColor
                    )

                    Text(column.percentText ?? "—")
                        .font(.system(
                            size: MinimalUsageCardMetrics.percentSize,
                            weight: .semibold
                        ))
                        .monospacedDigit()
                        .foregroundStyle(subtitleColor)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }

                Spacer(minLength: MinimalUsageCardMetrics.periodMinimumGap)

                if let resetText = column.resetText {
                    Text(resetText)
                        .font(.system(
                            size: MinimalUsageCardMetrics.resetSize,
                            weight: .medium
                        ))
                        .monospacedDigit()
                        .foregroundStyle(subtitleColor)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
            }
            .frame(height: MinimalUsageCardMetrics.columnTopHeight, alignment: .center)

            UsageMetricProgressBar(
                percent: column.metric.displayedPercent ?? 0,
                height: MinimalUsageCardMetrics.barHeight
            )
        }
        .help(column.period.helpText)
    }

    /// 数值列与进度列共享同一小字行基线：周期居左、数值居右，保持跨列对齐。
    private var valueColumn: some View {
        HStack(alignment: .firstTextBaseline, spacing: 2) {
            Text(column.title)
                .font(.system(
                    size: MinimalUsageCardMetrics.labelSize,
                    weight: .semibold
                ))
                .foregroundStyle(subtitleColor)
                .lineLimit(1)
                .minimumScaleFactor(0.7)

            Spacer(minLength: 1)

            Text(column.valueText ?? "—")
                .font(.system(
                    size: MinimalUsageCardMetrics.valueSize,
                    weight: .semibold,
                    design: .monospaced
                ))
                .monospacedDigit()
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .help(valueHelpText)
        }
        .frame(height: MinimalUsageCardMetrics.columnTopHeight, alignment: .center)
        .frame(height: MinimalUsageCardMetrics.cardContentHeight, alignment: .top)
    }

    private var valueHelpText: String {
        if column.presentation != .progress, column.metric.unit == .currency {
            return UsageFormatter.exactCurrencyText(
                column.metric.value,
                currencyCode: column.metric.currencyCode
            )
        }
        return column.valueText ?? "—"
    }

    private var accessibilityLabel: String {
        MinimalUsageCardPresentation.columnAccessibilityLabel(column)
    }
}

/// P2 左簇周期前导：图标（clock / 自绘 7 日历 / calendar / flame）或自定义短字回退。
private struct MinimalPeriodLeadingView: View {
    let period: MinimalUsageCardPresentation.PeriodPresentation
    let color: Color

    @ViewBuilder
    var body: some View {
        switch period.icon {
        case .text:
            Text(period.title)
                .font(.system(
                    size: MinimalUsageCardMetrics.periodFallbackSize,
                    weight: .semibold
                ))
                .monospacedDigit()
                .foregroundStyle(color)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .accessibilityHidden(true)
        case .clock, .weekCalendar, .calendar, .flame:
            MinimalPeriodIconView(
                period: period,
                color: color
            )
            .accessibilityHidden(true)
        }
    }
}

/// P2 周期图标：SF Symbols（clock / calendar / flame）与自绘 7 日历共用 12pt 框与次要色。
private struct MinimalPeriodIconView: View {
    let period: MinimalUsageCardPresentation.PeriodPresentation
    let color: Color

    var body: some View {
        Group {
            switch period.icon {
            case .clock:
                symbolIcon("clock")
            case .calendar:
                symbolIcon("calendar")
            case .flame:
                symbolIcon("flame")
            case .weekCalendar:
                MinimalWeekCalendarIcon(color: color)
            case .text:
                EmptyView()
            }
        }
        .frame(
            width: MinimalUsageCardMetrics.periodIconSize,
            height: MinimalUsageCardMetrics.periodIconSize
        )
        .accessibilityHidden(true)
    }

    private func symbolIcon(_ name: String) -> some View {
        Image(systemName: name)
            .resizable()
            .scaledToFit()
            .font(.system(
                size: MinimalUsageCardMetrics.periodIconSize,
                weight: .medium
            ))
            .foregroundStyle(color)
            .frame(
                width: MinimalUsageCardMetrics.periodIconSize,
                height: MinimalUsageCardMetrics.periodIconSize
            )
    }
}

/// 自绘「7」日历页（周周期）：macOS 14 部署目标不能依赖 macOS 26+ 的 7.calendar，
/// 几何与设计稿 P2 同构（12×12、1.25pt 线宽、圆端）。
private struct MinimalWeekCalendarIcon: View {
    let color: Color

    var body: some View {
        Canvas { context, size in
            let sx = size.width / 12
            let sy = size.height / 12
            let unit = min(sx, sy)
            let lineStyle = StrokeStyle(
                lineWidth: MinimalUsageCardMetrics.periodIconLineWidth * unit,
                lineCap: .round,
                lineJoin: .round
            )

            let bodyRect = CGRect(
                x: 1.6 * sx,
                y: 2.4 * sy,
                width: 8.8 * sx,
                height: 8.1 * sy
            )
            let bodyPath = Path(
                roundedRect: bodyRect,
                cornerRadius: 1.7 * unit
            )
            context.stroke(bodyPath, with: .color(color), style: lineStyle)

            var structure = Path()
            structure.move(to: CGPoint(x: 4.2 * sx, y: 1.2 * sy))
            structure.addLine(to: CGPoint(x: 4.2 * sx, y: 3.4 * sy))
            structure.move(to: CGPoint(x: 7.8 * sx, y: 1.2 * sy))
            structure.addLine(to: CGPoint(x: 7.8 * sx, y: 3.4 * sy))
            structure.move(to: CGPoint(x: 1.6 * sx, y: 4.7 * sy))
            structure.addLine(to: CGPoint(x: 10.4 * sx, y: 4.7 * sy))
            context.stroke(structure, with: .color(color), style: lineStyle)

            var seven = Path()
            seven.move(to: CGPoint(x: 4.8 * sx, y: 5.9 * sy))
            seven.addLine(to: CGPoint(x: 7.8 * sx, y: 5.9 * sy))
            seven.addLine(to: CGPoint(x: 6.1 * sx, y: 9.3 * sy))
            context.stroke(
                seven,
                with: .color(color),
                style: StrokeStyle(
                    lineWidth: 1.15 * unit,
                    lineCap: .round,
                    lineJoin: .round
                )
            )
        }
        .frame(
            width: MinimalUsageCardMetrics.periodIconSize,
            height: MinimalUsageCardMetrics.periodIconSize
        )
        .accessibilityHidden(true)
    }
}

/// 余额态单行布局：身份区（logo + 别名）、居中总额与右下角构成小字在同一行内协商宽度。
/// 总额按自然宽度在内容区精确居中；自然宽度超过上限时压缩总额（按既有 `minimumScaleFactor`
/// 缩字或截断），仍居中、不贴右；身份区可用宽 = 总额左缘 − 间距，别名超出时由既有
/// `lineLimit(1)` + 0.78 缩字 / 尾截断兜底，绝不进入总额区域。
/// 构成小字贴内容区右下角（trailing + bottom 对齐）：可用宽 = 总额右缘 + 间距 → 内容区右缘，
/// 自然宽超出时由既有 `minimumScaleFactor` 缩字 / 尾截断，与总额在水平方向恒有净距、绝不重叠。
/// 纯几何计算、无测量状态，不依赖 ZStack 叠加或别名自然宽巧合。
private struct MinimalBalanceHeaderLayout: Layout {
    /// 身份区与总额之间的最小间距。
    let spacing: CGFloat
    /// 身份区最小保留宽（logo + 头部间距 + 别名最小宽）：总额上限 = 内容宽 − 2 ×（该宽 + 间距），
    /// 保证总额居中时左右各留出身份区与间距，总额再宽也不压到 logo 与别名。
    let minimumHeaderWidth: CGFloat
    /// 居中总额与右下角构成小字的最小水平净距。
    let compositionSpacing: CGFloat
    /// 自适应别名列上限 M（nil = 回退现状：身份区按可用宽全额协商，不额外封顶）。
    var aliasColumnWidth: CGFloat? = nil

    func sizeThatFits(
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout Void
    ) -> CGSize {
        let headerSize = subviews[0].sizeThatFits(.unspecified)
        let amountSize = subviews[1].sizeThatFits(.unspecified)
        let compositionSize = subviews.count > 2
            ? subviews[2].sizeThatFits(.unspecified)
            : .zero
        // 理想宽：总额居中时左右两侧各需 max(身份区最小保留宽 + 间距, 构成间距 + 构成自然宽)。
        let sideReserve = max(
            minimumHeaderWidth + spacing,
            compositionSpacing + compositionSize.width
        )
        return CGSize(
            width: proposal.width ?? amountSize.width + 2 * sideReserve,
            height: proposal.height ?? max(
                headerSize.height,
                max(amountSize.height, compositionSize.height)
            )
        )
    }

    func placeSubviews(
        in bounds: CGRect,
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout Void
    ) {
        // 固定前两个子视图：身份区在前、总额在后；第三个子视图（构成小字）按需存在。
        let header = subviews[0]
        let amount = subviews[1]
        let composition: Subviews.Element? = subviews.count > 2 ? subviews[2] : nil
        let height = bounds.height

        // 总额取自然宽度（不指定宽度即理想宽度），超过上限时按上限压缩；始终在内容区居中。
        let naturalAmountWidth = amount.sizeThatFits(
            ProposedViewSize(width: nil, height: height)
        ).width
        let maxAmountWidth = max(0, bounds.width - 2 * (minimumHeaderWidth + spacing))
        let amountWidth = min(naturalAmountWidth, maxAmountWidth)
        let amountX = bounds.minX + (bounds.width - amountWidth) / 2
        let availableIdentityWidth = max(0, amountX - spacing - bounds.minX)
        // 别名槽 = min(M, 余额可让出左槽)：身份区提案宽封顶到 logo 18 + 头部间距 5 + M，
        // 不改总额位置与构成右缘；回退现状（nil）时按可让出宽全额协商。
        let identityWidth: CGFloat
        if let aliasColumnWidth {
            let cappedIdentityWidth = MinimalUsageCardMetrics.avatarSize
                + MinimalUsageCardMetrics.headerSpacing
                + aliasColumnWidth
            identityWidth = min(availableIdentityWidth, cappedIdentityWidth)
        } else {
            identityWidth = availableIdentityWidth
        }

        header.place(
            at: CGPoint(x: bounds.minX, y: bounds.midY),
            anchor: .leading,
            proposal: ProposedViewSize(width: identityWidth, height: height)
        )
        amount.place(
            at: CGPoint(x: amountX, y: bounds.midY),
            anchor: .leading,
            proposal: ProposedViewSize(width: amountWidth, height: height)
        )

        guard let composition else { return }
        // 构成小字：贴内容区右下角、整体右对齐；可用宽不足时先缩字再尾截断，永不压到总额。
        let availableWidth = max(0, bounds.maxX - (amountX + amountWidth) - compositionSpacing)
        let naturalCompositionWidth = composition.sizeThatFits(
            ProposedViewSize(width: nil, height: nil)
        ).width
        composition.place(
            at: CGPoint(x: bounds.maxX, y: bounds.maxY),
            anchor: .bottomTrailing,
            proposal: ProposedViewSize(
                width: min(naturalCompositionWidth, availableWidth),
                height: nil
            )
        )
    }
}

/// 余额/积分总额（主数值）：14pt bold 绿，在卡片内容区水平居中、垂直居中。
struct MinimalBalanceAmountText: View {
    @Environment(\.colorScheme) private var colorScheme
    let model: MinimalUsageCardPresentation.Balance

    var body: some View {
        Text(model.amountText)
            .font(.system(
                size: MinimalUsageCardMetrics.balanceAmountSize,
                weight: .bold
            ))
            .monospacedDigit()
            .foregroundStyle(CompactPopoverPalette.amountGreen(colorScheme))
            .lineLimit(1)
            .minimumScaleFactor(0.75)
            .help(model.exactAmountText)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(accessibilityLabel)
    }

    private var accessibilityLabel: String {
        "余额 \(model.exactAmountText)"
    }
}

/// 余额/积分构成小字：10pt 次要色，贴卡片内容区右下角、整体右对齐；
/// 可用宽不足时先按既有 `minimumScaleFactor` 缩字、再尾截断，`.help` 始终给出完整构成。
struct MinimalBalanceCompositionText: View {
    @Environment(\.colorScheme) private var colorScheme
    let text: String

    var body: some View {
        Text(text)
            .font(.system(size: MinimalUsageCardMetrics.compositionSize))
            .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
            .lineLimit(1)
            .minimumScaleFactor(0.72)
            .truncationMode(.tail)
            .help(text)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(text)
    }
}
