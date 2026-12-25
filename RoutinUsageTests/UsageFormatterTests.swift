import AppKit
import Foundation
import XCTest
@testable import RoutinUsage

final class UsageFormatterTests: XCTestCase {
    func test统一指标数值使用紧凑格式() {
        XCTAssertEqual(UsageFormatter.compactMetricValue(120_000), "120K")
        XCTAssertEqual(UsageFormatter.compactMetricValue(4_500), "4.5K")
        XCTAssertEqual(UsageFormatter.compactMetricValue(4_567), "4.57K")
        XCTAssertEqual(UsageFormatter.compactMetricValue(Decimal(string: "0.1342")), "0.13")
        XCTAssertEqual(UsageFormatter.compactMetricValue(42), "42")
        XCTAssertEqual(UsageFormatter.compactMetricValue(nil), "—")
    }

    func test凭证数值和百分比最多保留两位小数() {
        XCTAssertEqual(UsageFormatter.numberText(Decimal(string: "12.345")), "12.35")
        XCTAssertEqual(UsageFormatter.numberText(Decimal(string: "12.344")), "12.34")
        XCTAssertEqual(UsageFormatter.numberText(7), "7")
        XCTAssertEqual(UsageFormatter.displayPercentText(0.1342), "0%")
        XCTAssertEqual(UsageFormatter.displayPercentText(67.555), "68%")
        XCTAssertEqual(UsageFormatter.displayPercentText(42), "42%")
    }

    func testNewAPI货币单位保留两位小数() {
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "1000.602"), symbol: "¥"),
            "¥1000.60"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "43607.129"), symbol: "¥"),
            "¥43607.13"
        )
    }

    func test货币代码使用前置符号且人民币映射为人民币符号() {
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "12.36"), currencyCode: "CNY"),
            "¥12.36"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "0"), currencyCode: "USD"),
            "$0.00"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "7.2"), currencyCode: "EUR"),
            "€7.20"
        )
    }

    func test未知币种按kMB紧凑格式化并保持正常币种不变() {
        let cases: [(String, String)] = [
            ("0", "0"),
            ("0.5", "0.5"),
            ("128.50", "128.5"),
            ("999", "999"),
            ("999.99", "1k"),
            ("1000", "1k"),
            ("1234", "1.2k"),
            ("12345", "12.3k"),
            ("123456", "123.5k"),
            ("999950", "1M"),
            ("1000000", "1M"),
            ("30301762", "30.3M"),
            ("100000000", "100M"),
            ("1250000000", "1.3B"),
            ("-1500", "-1.5k")
        ]
        for (input, expected) in cases {
            XCTAssertEqual(
                UsageFormatter.currencyText(Decimal(string: input), currencyCode: "积分"),
                expected,
                input
            )
        }

        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "999.94"), currencyCode: "积分"),
            "999.94"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "999999"), currencyCode: "积分"),
            "1M"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "999999999"), currencyCode: "积分"),
            "1B"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "12.345"), currencyCode: "积分"),
            "12.35"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(nil, currencyCode: "积分"),
            "—"
        )

        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "12.36"), currencyCode: "CNY"),
            "¥12.36"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "0"), currencyCode: "USD"),
            "$0.00"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "7.2"), currencyCode: "EUR"),
            "€7.20"
        )
    }

    func test未知币种单位与精确值文本() {
        let value = Decimal(30_301_762)
        XCTAssertEqual(
            UsageFormatter.currencyTextWithUnit(value, currencyCode: "积分"),
            "30.3M 积分"
        )
        XCTAssertEqual(
            UsageFormatter.currencyTextWithUnit(value, currencyCode: "积分", context: "剩余积分"),
            "30.3M"
        )
        XCTAssertEqual(
            UsageFormatter.currencyTextWithUnit(
                Decimal(3800),
                currencyCode: "积分",
                context: "余额"
            ),
            "3.8k 积分"
        )
        XCTAssertEqual(
            UsageFormatter.exactCurrencyText(Decimal(string: "30301762.00"), currencyCode: "积分"),
            "30,301,762 积分"
        )
        XCTAssertEqual(
            UsageFormatter.exactCurrencyText(Decimal(string: "3800.50"), currencyCode: "积分"),
            "3,800.5 积分"
        )
        XCTAssertEqual(
            UsageFormatter.exactCurrencyText(value, currencyCode: "积分", context: "剩余积分"),
            "30,301,762"
        )
        XCTAssertEqual(
            UsageFormatter.exactCurrencyText(Decimal(string: "12.36"), currencyCode: "CNY"),
            "¥12.36"
        )
        XCTAssertEqual(
            UsageFormatter.exactCurrencyText(nil, currencyCode: "积分"),
            "—"
        )
        XCTAssertTrue(UsageFormatter.usesUnknownCurrencyUnit("积分"))
        XCTAssertFalse(UsageFormatter.usesUnknownCurrencyUnit("CNY"))
        XCTAssertFalse(UsageFormatter.usesUnknownCurrencyUnit(nil))
    }

    func test未知币种负数舍入为零不输出负零() {
        let cases: [(String, String)] = [
            ("-0.001", "0"),
            ("-0.004", "0"),
            ("-0.005", "-0.01"),
            ("-0.0", "0"),
            ("-999.94", "-999.94"),
            ("-999.95", "-1k")
        ]
        for (input, expected) in cases {
            XCTAssertEqual(
                UsageFormatter.currencyText(Decimal(string: input), currencyCode: "积分"),
                expected,
                input
            )
        }
    }

    func test未知币种万亿档升级为T且边界保持一位小数() {
        let cases: [(String, String)] = [
            ("999949000000", "999.9B"),
            ("999950000000", "1T"),
            ("1000000000000", "1T"),
            ("1500000000000", "1.5T"),
            ("-999950000000", "-1T")
        ]
        for (input, expected) in cases {
            XCTAssertEqual(
                UsageFormatter.currencyText(Decimal(string: input), currencyCode: "积分"),
                expected,
                input
            )
        }
    }

    func test单位去重按大小写与词边界判断且不误吞分字符() {
        // HKD 已是已知货币，按符号显示；未知单位的去重行为由 contextIncludesUnit 与 credits 用例覆盖。
        XCTAssertTrue(CurrencyFormatting.contextIncludesUnit("余额（HKD）", code: "hkd"))
        XCTAssertTrue(CurrencyFormatting.contextIncludesUnit("  hkd 余额  ", code: "HKD"))
        XCTAssertFalse(CurrencyFormatting.contextIncludesUnit("余额 HKDX", code: "HKD"))
        XCTAssertEqual(
            UsageFormatter.currencyTextWithUnit(
                Decimal(1234),
                currencyCode: "hkd",
                context: "余额（HKD）"
            ),
            "HK$1234.00"
        )
        // 大小写不敏感 + trim：未知单位在标签已含时不重复追加。
        XCTAssertEqual(
            UsageFormatter.currencyTextWithUnit(
                Decimal(1234),
                currencyCode: "credits",
                context: "余额（credits）"
            ),
            "1.2k"
        )
        XCTAssertEqual(
            UsageFormatter.exactCurrencyText(
                Decimal(1234),
                currencyCode: "CREDITS",
                context: "  credits 余额  "
            ),
            "1,234"
        )
        XCTAssertEqual(
            UsageFormatter.currencyTextWithUnit(
                Decimal(1234),
                currencyCode: "credits",
                context: "余额 creditsX"
            ),
            "1.2k credits"
        )
        // 单字符 CJK 单位「分」不能吞掉「积分」里的「分」。
        XCTAssertEqual(
            UsageFormatter.currencyTextWithUnit(
                Decimal(3800),
                currencyCode: "分",
                context: "本 Key 剩余积分"
            ),
            "3.8k 分"
        )
        XCTAssertEqual(
            UsageFormatter.exactCurrencyText(
                Decimal(3800),
                currencyCode: "分",
                context: "余额（分）"
            ),
            "3,800"
        )
        // 多字符 CJK 单位「积分」在「剩余积分」中视为已含单位。
        XCTAssertEqual(
            UsageFormatter.currencyTextWithUnit(
                Decimal(3800),
                currencyCode: "积分",
                context: " 剩余积分 "
            ),
            "3.8k"
        )
        XCTAssertEqual(
            UsageFormatter.exactCurrencyText(
                Decimal(3800),
                currencyCode: "积分",
                context: "余额"
            ),
            "3,800 积分"
        )
    }

    func testToken统计保留千分位完整数值() {
        XCTAssertEqual(
            UsageFormatter.exactTokenText(7_362_665),
            "7,362,665"
        )
        XCTAssertEqual(
            UsageFormatter.exactTokenText(Decimal(string: "1234.567")),
            "1,234.57"
        )
        XCTAssertEqual(UsageFormatter.exactTokenText(nil), "—")
    }

    func test分组倍率返回首个来源分组() {
        let groups = [
            UsageGroupMultiplier(name: "Codex", multiplier: 1.5),
            UsageGroupMultiplier(name: "Codex Pro", multiplier: 2)
        ]

        XCTAssertEqual(
            UsageFormatter.currentGroupMultiplier(in: groups),
            UsageGroupMultiplier(name: "Codex", multiplier: 1.5)
        )
    }

    func test临近重置的窗口将剩余时间标为绿色() {
        let now = Date(timeIntervalSince1970: 1_786_320_000)
        let fiveHour = makeMetric(
            used: 1,
            limit: 10,
            remaining: 9,
            unit: .usd,
            windowEnd: now.addingTimeInterval(59 * 60)
        )
        let weekly = makeMetric(
            used: 1,
            limit: 10,
            remaining: 9,
            unit: .usd,
            windowEnd: now.addingTimeInterval(23 * 60 * 60)
        )

        XCTAssertTrue(
            UsageFormatter.shouldHighlightRemainingDuration(
                for: fiveHour,
                dimension: .fiveHour,
                now: now
            )
        )
        XCTAssertTrue(
            UsageFormatter.shouldHighlightRemainingDuration(
                for: weekly,
                dimension: .weekly,
                now: now
            )
        )
        XCTAssertFalse(
            UsageFormatter.shouldHighlightRemainingDuration(
                for: makeMetric(
                    used: 1,
                    limit: 10,
                    remaining: 9,
                    unit: .usd,
                    windowEnd: now.addingTimeInterval(60 * 60)
                ),
                dimension: .fiveHour,
                now: now
            )
        )
        XCTAssertFalse(
            UsageFormatter.shouldHighlightRemainingDuration(
                for: makeMetric(
                    used: 1,
                    limit: 10,
                    remaining: 9,
                    unit: .usd,
                    windowEnd: now.addingTimeInterval(24 * 60 * 60)
                ),
                dimension: .weekly,
                now: now
            )
        )
    }
    @MainActor
    func test菜单栏把百分比四舍五入为整数() {
        let state = makeState(snapshot: makePeriodicSnapshot(fiveHourPercent: 67.5))

        XCTAssertEqual(
            UsageFormatter.menuBarText(state: state, dimension: .fiveHour),
            "68%"
        )
    }

    func test首次加载显示省略号() {
        let state = makeState(snapshot: nil, isRefreshing: true)

        XCTAssertEqual(
            UsageFormatter.menuBarText(state: state, dimension: .fiveHour),
            "…"
        )
    }

    func test无订阅显示双短横线() {
        let state = makeState(snapshot: nil, error: .noSubscription)

        XCTAssertEqual(
            UsageFormatter.menuBarText(state: state, dimension: .fiveHour),
            "--"
        )
    }

    func test无缓存请求错误显示感叹号() {
        let state = makeState(snapshot: nil, error: .network)

        XCTAssertEqual(
            UsageFormatter.menuBarText(state: state, dimension: .fiveHour),
            "!"
        )
    }

    func test资源包在周维度仍显示Token百分比() {
        let state = makeState(snapshot: makeTokenSnapshot(percent: 92.4))

        XCTAssertEqual(
            UsageFormatter.menuBarText(state: state, dimension: .weekly),
            "92%"
        )
    }

    func test菜单栏别名超长时截断为前五个字符加省略号() {
        XCTAssertEqual(UsageFormatter.truncatedMenuBarAlias("主账号名称很长"), "主账号名称…")
        XCTAssertEqual(UsageFormatter.truncatedMenuBarAlias("主账号"), "主账号")
    }

    func test菜单栏别名百分比样式返回别名和百分比() {
        let state = makeState(snapshot: makePeriodicSnapshot(fiveHourPercent: 67.5))

        XCTAssertEqual(
            UsageFormatter.menuBarText(
                state: state,
                dimension: .fiveHour,
                style: .aliasPercent
            ),
            "主账号 68%"
        )
    }

    func test菜单栏别名竖线样式有效时返回别名加载时返回省略号() {
        let state = makeState(snapshot: makePeriodicSnapshot(fiveHourPercent: 67.5))
        XCTAssertEqual(
            UsageFormatter.menuBarText(
                state: state,
                dimension: .fiveHour,
                style: .aliasVerticalBar
            ),
            "主账号"
        )

        let loadingState = makeState(snapshot: nil, isRefreshing: true)
        XCTAssertEqual(
            UsageFormatter.menuBarText(
                state: loadingState,
                dimension: .fiveHour,
                style: .aliasVerticalBar
            ),
            "…"
        )
    }

    func test菜单栏别名Logo进度样式有效时返回别名加载时返回省略号() {
        let state = makeState(snapshot: makePeriodicSnapshot(fiveHourPercent: 67.5))
        XCTAssertEqual(
            UsageFormatter.menuBarText(
                state: state,
                dimension: .fiveHour,
                style: .aliasLogoProgress
            ),
            "主账号"
        )

        let loadingState = makeState(snapshot: nil, isRefreshing: true)
        XCTAssertEqual(
            UsageFormatter.menuBarText(
                state: loadingState,
                dimension: .fiveHour,
                style: .aliasLogoProgress
            ),
            "…"
        )
    }

    func test菜单栏仅Logo进度样式有效时不显示别名() {
        let state = makeState(snapshot: makePeriodicSnapshot(fiveHourPercent: 67.5))

        XCTAssertEqual(
            UsageFormatter.menuBarText(
                state: state,
                dimension: .fiveHour,
                style: .logoProgress
            ),
            ""
        )
    }

    func test菜单栏别名竖线样式资源包仍返回Token百分比() {
        let state = makeState(snapshot: makeTokenSnapshot(percent: 92.4))

        XCTAssertEqual(
            UsageFormatter.menuBarText(
                state: state,
                dimension: .weekly,
                style: .aliasVerticalBar
            ),
            "92%"
        )
    }

    func test菜单栏竖条风险等级在80和95分界() {
        XCTAssertEqual(MenuBarUsageRisk.level(for: 79.9), .normal)
        XCTAssertEqual(MenuBarUsageRisk.level(for: 80), .warning)
        XCTAssertEqual(MenuBarUsageRisk.level(for: 94.9), .warning)
        XCTAssertEqual(MenuBarUsageRisk.level(for: 95), .critical)
    }

    func test菜单栏进度颜色阈值按用户规则分界() {
        var rules = MenuBarColorRules.standard
        rules.warningThreshold = 30
        rules.criticalThreshold = 70

        XCTAssertEqual(MenuBarUsageRisk.level(for: 29.9, rules: rules), .normal)
        XCTAssertEqual(MenuBarUsageRisk.level(for: 30, rules: rules), .warning)
        XCTAssertEqual(MenuBarUsageRisk.level(for: 69.9, rules: rules), .warning)
        XCTAssertEqual(MenuBarUsageRisk.level(for: 70, rules: rules), .critical)
    }


    func test分组倍率合并为一行() {
        XCTAssertEqual(
            UsageFormatter.groupMultiplierText([
                UsageGroupMultiplier(name: "Codex", multiplier: 1),
                UsageGroupMultiplier(name: "Codex Pro", multiplier: 2),
            ]),
            "Codex ×1、Codex Pro ×2"
        )
        XCTAssertEqual(
            UsageFormatter.groupMultiplierText([
                UsageGroupMultiplier(name: "Fast", multiplier: Decimal(string: "1.3333")!),
            ]),
            "Fast ×1.33"
        )
    }

    func test倒计时在一分钟后使用新时刻更新文本() {
        let now = Date(timeIntervalSince1970: 1_786_320_000)
        let end = now.addingTimeInterval(3 * 60 * 60 + 45 * 60)

        XCTAssertEqual(UsageFormatter.remainingDurationText(until: end, now: now), "3小时 45分钟")
        XCTAssertEqual(
            UsageFormatter.remainingDurationText(until: end, now: now.addingTimeInterval(60)),
            "3小时 44分钟"
        )
    }

    func test存在缓存且刷新失败继续显示缓存百分比() {
        let state = makeState(
            snapshot: makePeriodicSnapshot(fiveHourPercent: 81.2),
            isStale: true,
            error: .network
        )

        XCTAssertEqual(
            UsageFormatter.menuBarText(state: state, dimension: .fiveHour),
            "81%"
        )
    }

    func test缓存仍新鲜但刷新失败时说明暂显示上次数据() {
        let state = makeState(
            snapshot: makePeriodicSnapshot(fiveHourPercent: 81.2),
            error: .network
        )

        XCTAssertEqual(
            UsageFormatter.statusText(state: state),
            "刷新失败，暂显示上次数据：网络错误，将自动重试"
        )
    }

    func test刷新进行中优先说明当前显示上次数据() {
        let state = makeState(
            snapshot: makePeriodicSnapshot(fiveHourPercent: 81.2),
            isRefreshing: true,
            isStale: true,
            error: .network
        )

        XCTAssertEqual(
            UsageFormatter.statusText(state: state),
            "正在刷新，当前显示上次数据"
        )
    }

    func test美元金额固定显示两位小数() {
        let metric = makeMetric(used: 6.8, limit: 10, remaining: 3.2, unit: .usd)

        XCTAssertEqual(UsageFormatter.amount(metric), "$6.80 / $10.00")
        XCTAssertEqual(UsageFormatter.remaining(metric), "$3.20")
    }

    func testToken金额使用紧凑缩写且去除无意义小数() {
        let metric = makeMetric(
            used: 9_200_000,
            limit: 10_000_000,
            remaining: 800_000,
            unit: .token
        )

        XCTAssertEqual(UsageFormatter.amount(metric), "9.2M / 10M")
        XCTAssertEqual(UsageFormatter.remaining(metric), "800K")
        XCTAssertEqual(
            UsageFormatter.fullAmount(metric),
            "9,200,000 / 10,000,000 Token"
        )
    }

    func test重置时间在同一天使用显式时区仅显示时分() {
        let 时区 = TimeZone(secondsFromGMT: 8 * 60 * 60)!
        let now = Date(timeIntervalSince1970: 1_786_320_000)
        let metric = makeMetric(
            used: 1,
            limit: 10,
            remaining: 9,
            unit: .usd,
            windowEnd: Date(timeIntervalSince1970: 1_786_341_600)
        )

        XCTAssertEqual(UsageFormatter.resetTime(metric, now: now, timeZone: 时区), "14:00")
    }

    func test重置时间跨日时显示日期和时分() {
        let 时区 = TimeZone(secondsFromGMT: 8 * 60 * 60)!
        let now = Date(timeIntervalSince1970: 1_786_320_000)
        let metric = makeMetric(
            used: 1,
            limit: 10,
            remaining: 9,
            unit: .usd,
            windowEnd: Date(timeIntervalSince1970: 1_786_406_400)
        )

        XCTAssertEqual(
            UsageFormatter.resetTime(metric, now: now, timeZone: 时区),
            "08-11 08:00"
        )
    }

    func test缺少重置时间显示双短横线() {
        let metric = makeMetric(used: 1, limit: 10, remaining: 9, unit: .usd)

        XCTAssertEqual(UsageFormatter.resetTime(metric), "--")
    }

    func test剩余时长在一天内显示小时和分钟() {
        let now = Date(timeIntervalSince1970: 1_786_320_000)
        let interval: TimeInterval = 13_500
        let end = now.addingTimeInterval(interval)

        XCTAssertEqual(
            UsageFormatter.remainingDurationText(until: end, now: now),
            "3小时 45分钟"
        )
    }

    func test剩余时长跨天显示天小时和分钟() {
        let now = Date(timeIntervalSince1970: 1_786_320_000)
        let interval: TimeInterval = 359_100
        let end = now.addingTimeInterval(interval)

        XCTAssertEqual(
            UsageFormatter.remainingDurationText(until: end, now: now),
            "4天 3小时 45分钟"
        )
    }

    func test剩余时长在结束或过期时显示已结束() {
        let now = Date(timeIntervalSince1970: 1_786_320_000)

        XCTAssertEqual(
            UsageFormatter.remainingDurationText(until: now, now: now),
            "已结束"
        )
        XCTAssertEqual(
            UsageFormatter.remainingDurationText(
                until: now.addingTimeInterval(-60),
                now: now
            ),
            "已结束"
        )
    }

    func test剩余时长按绝对时间计算而不受时区影响() {
        let now = Date(timeIntervalSince1970: 1_786_320_000)
        let end = Date(timeIntervalSince1970: 1_786_333_500)

        XCTAssertEqual(
            UsageFormatter.remainingDurationText(until: end, now: now),
            "3小时 45分钟"
        )
    }

    func test通用指标剩余不足一小时时变绿() {
        let now = Date(timeIntervalSince1970: 1_786_320_000)

        func normalizedMetric(id: String, label: String, remainingInterval: TimeInterval) -> NormalizedUsageMetric {
            NormalizedUsageMetric(
                id: id,
                label: label,
                used: 1,
                limit: 100,
                remaining: 99,
                unit: .request,
                windowEnd: now.addingTimeInterval(remainingInterval),
                presentation: .progress,
                semantic: .usedQuota,
                healthState: .normal
            )
        }

        XCTAssertTrue(
            UsageFormatter.shouldHighlightRemainingDuration(
                for: normalizedMetric(
                    id: "five-hour",
                    label: "5 小时用量",
                    remainingInterval: 59 * 60 - 1
                ),
                now: now
            )
        )
        XCTAssertFalse(
            UsageFormatter.shouldHighlightRemainingDuration(
                for: normalizedMetric(
                    id: "five-hour",
                    label: "5 小时用量",
                    remainingInterval: 60 * 60
                ),
                now: now
            )
        )
        XCTAssertTrue(
            UsageFormatter.shouldHighlightRemainingDuration(
                for: normalizedMetric(
                    id: "fiveHour",
                    label: "近 5 小时用量",
                    remainingInterval: 30 * 60
                ),
                now: now
            )
        )
        XCTAssertFalse(
            UsageFormatter.shouldHighlightRemainingDuration(
                for: normalizedMetric(
                    id: "weekly",
                    label: "近一周用量",
                    remainingInterval: 2 * 60 * 60
                ),
                now: now
            )
        )
        XCTAssertFalse(
            UsageFormatter.shouldHighlightRemainingDuration(
                for: normalizedMetric(
                    id: "weekly",
                    label: "近一周用量",
                    remainingInterval: 60 * 60
                ),
                now: now
            )
        )
        XCTAssertTrue(
            UsageFormatter.shouldHighlightRemainingDuration(
                for: normalizedMetric(
                    id: "monthly",
                    label: "近一月用量",
                    remainingInterval: 30 * 60
                ),
                now: now
            )
        )
    }

    func test订阅日期使用紧凑本地格式() {
        let 时区 = TimeZone(secondsFromGMT: 8 * 60 * 60)!

        XCTAssertEqual(
            UsageFormatter.subscriptionDateText(
                Date(timeIntervalSince1970: 1_786_341_600),
                timeZone: 时区
            ),
            "2026-08-10 14:00"
        )
        XCTAssertEqual(UsageFormatter.subscriptionDateText(nil, timeZone: 时区), "—")
    }

    func test订阅结束七天内显示到期提示超过七天不显示并识别已过期() {
        let now = Date(timeIntervalSince1970: 1_786_320_000)

        XCTAssertNil(
            UsageFormatter.subscriptionExpiryText(
                until: now.addingTimeInterval(7 * 24 * 60 * 60),
                now: now
            )
        )
        XCTAssertEqual(
            UsageFormatter.subscriptionExpiryText(
                until: now.addingTimeInterval(2 * 24 * 60 * 60 + 15 * 60),
                now: now
            ),
            "（2天后到期）"
        )
        XCTAssertEqual(
            UsageFormatter.subscriptionExpiryText(
                until: now.addingTimeInterval(23 * 60 * 60),
                now: now
            ),
            "（23小时后到期）"
        )
        XCTAssertEqual(
            UsageFormatter.subscriptionExpiryText(
                until: now.addingTimeInterval(45 * 60),
                now: now
            ),
            "（45分钟后到期）"
        )
        XCTAssertEqual(
            UsageFormatter.subscriptionExpiryText(
                until: now.addingTimeInterval(-60),
                now: now
            ),
            "（已过期）"
        )
    }

    func test完整时间使用统一的本地日期格式() {
        let 时区 = TimeZone(secondsFromGMT: 8 * 60 * 60)!

        XCTAssertEqual(
            UsageFormatter.fullDateTime(
                Date(timeIntervalSince1970: 1_786_341_600),
                timeZone: 时区
            ),
            "2026年08月10日 14:00:00"
        )
        XCTAssertEqual(UsageFormatter.fullDateTime(nil), "—")
    }

    func test过期缓存同时说明具体请求错误() {
        let state = makeState(
            snapshot: makePeriodicSnapshot(fiveHourPercent: 68),
            isStale: true,
            error: .invalidKey
        )

        XCTAssertEqual(
            UsageFormatter.statusText(state: state),
            "缓存已过期，Key 无效"
        )
    }

    func test无缓存网络错误提供可操作文案() {
        let state = makeState(snapshot: nil, error: .network)

        XCTAssertEqual(UsageFormatter.statusText(state: state), "网络错误，将自动重试")
    }

    func test刷新失败悬浮提示说明错误和上次数据() {
        let state = makeState(
            snapshot: makePeriodicSnapshot(fiveHourPercent: 68),
            error: .network
        )

        let tooltip = UsageFormatter.refreshFailureTooltip(state: state)
        XCTAssertTrue(tooltip.contains("网络错误，将自动重试"))
        XCTAssertTrue(tooltip.contains("上次成功数据"))
    }

    func test刷新失败提示日期使用本地化紧凑格式() {
        let snapshot = makePeriodicSnapshot(fiveHourPercent: 68)
        let 时区 = TimeZone(secondsFromGMT: 8 * 60 * 60)!

        XCTAssertEqual(
            UsageFormatter.lastSuccessDateText(snapshot.fetchedAt, timeZone: 时区),
            "2026-08-10 22:00"
        )

        let state = makeState(snapshot: snapshot, error: .network)
        let tooltip = UsageFormatter.refreshFailureTooltip(state: state)
        XCTAssertTrue(tooltip.contains("的上次成功数据。"))
        XCTAssertTrue(tooltip.contains(UsageFormatter.lastSuccessDateText(snapshot.fetchedAt)))
    }

    func test短日期使用本地化紧凑格式() {
        let 时区 = TimeZone(secondsFromGMT: 8 * 60 * 60)!

        XCTAssertEqual(
            UsageFormatter.shortDateText(
                Date(timeIntervalSince1970: 1_786_341_600),
                timeZone: 时区
            ),
            "2026-08-10"
        )
    }

    func test刷新失败无缓存时悬浮提示说明暂无缓存() {
        let state = makeState(snapshot: nil, error: .invalidResponse)

        let tooltip = UsageFormatter.refreshFailureTooltip(state: state)
        XCTAssertTrue(tooltip.contains("接口数据异常，请刷新重试"))
        XCTAssertTrue(tooltip.contains("暂无可用缓存"))
    }

    func test非有限百分比显示安全错误状态() {
        let state = makeState(snapshot: makePeriodicSnapshot(fiveHourPercent: .nan))

        XCTAssertEqual(
            UsageFormatter.menuBarText(state: state, dimension: .fiveHour),
            "!"
        )
        XCTAssertEqual(
            UsageFormatter.statusText(state: state, dimension: .fiveHour),
            "用量数据异常"
        )
    }

    func test超出整数范围的百分比显示安全错误状态() {
        let state = makeState(
            snapshot: makePeriodicSnapshot(fiveHourPercent: .greatestFiniteMagnitude)
        )

        XCTAssertEqual(
            UsageFormatter.menuBarText(state: state, dimension: .fiveHour),
            "!"
        )
        XCTAssertEqual(
            UsageFormatter.statusText(state: state, dimension: .fiveHour),
            "用量数据异常"
        )
    }

    func testKey的可访问性提示不再表达选中状态() throws {
        let state = makeState(snapshot: makePeriodicSnapshot(fiveHourPercent: 67.5))
        let metric = try XCTUnwrap(state.snapshot?.fiveHour)

        XCTAssertEqual(
            UsageRowAccessibility.label(
                state: state,
                metric: metric,
                dimension: .fiveHour,
            ),
            "主账号，已使用 68%，$6.80 / $10.00，5 小时剩余 —，周剩余 —"
        )
        XCTAssertEqual(
            UsageRowAccessibility.hint(),
            ""
        )
    }

    func test非当前Key不提供设为当前提示() throws {
        let state = makeState(snapshot: makePeriodicSnapshot(fiveHourPercent: 67.5))
        let metric = try XCTUnwrap(state.snapshot?.fiveHour)

        XCTAssertEqual(
            UsageRowAccessibility.label(
                state: state,
                metric: metric,
                dimension: .fiveHour,
            ),
            "主账号，已使用 68%，$6.80 / $10.00，5 小时剩余 —，周剩余 —"
        )
        XCTAssertEqual(
            UsageRowAccessibility.hint(),
            ""
        )
    }

    func test无周期窗口的可访问性标签省略窗口倒计时() throws {
        let snapshot = UsageSnapshot(
            planName: "Provider",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1_786_320_000),
            metrics: [NormalizedUsageMetric(
                id: "credit-progress",
                label: "账户额度",
                used: 5,
                limit: 15,
                remaining: 10,
                unit: .currency,
                presentation: .progress,
                semantic: .usedQuota,
                currencyCode: "$"
            )]
        )
        let state = makeState(snapshot: snapshot)
        let label = UsageRowAccessibility.label(
            state: state,
            metric: nil,
            dimension: .fiveHour
        )

        XCTAssertFalse(label.contains("5 小时剩余"))
        XCTAssertFalse(label.contains("周剩余"))
    }

    func test周期套餐可访问性标签包含两个倒计时且不含分组倍率() throws {
        let now = Date(timeIntervalSince1970: 1_786_320_000)
        let snapshot = UsageSnapshot(
            planName: "Pro",
            kind: .periodic,
            fiveHour: makeMetric(
                used: 6.8,
                limit: 10,
                remaining: 3.2,
                unit: .usd,
                windowEnd: now.addingTimeInterval(3 * 60 * 60 + 45 * 60)
            ),
            weekly: makeMetric(
                used: 20,
                limit: 50,
                remaining: 30,
                percent: 40,
                unit: .usd,
                windowEnd: now.addingTimeInterval(2 * 24 * 60 * 60 + 15 * 60)
            ),
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            groupMultipliers: [
                UsageGroupMultiplier(name: "Codex", multiplier: 1),
                UsageGroupMultiplier(name: "Codex Pro", multiplier: 2),
            ]
        )
        let state = makeState(snapshot: snapshot)
        let metric = try XCTUnwrap(snapshot.fiveHour)

        XCTAssertEqual(
            UsageRowAccessibility.label(
                state: state,
                metric: metric,
                dimension: .fiveHour,
                now: now
            ),
            "主账号，已使用 68%，$6.80 / $10.00，5 小时剩余 3小时 45分钟，周剩余 2天 15分钟"
        )
    }

    func testToken资源包可访问性标签省略倍率和周期倒计时() throws {
        let snapshot = UsageSnapshot(
            planName: "资源包",
            kind: .tokenPack,
            fiveHour: nil,
            weekly: nil,
            token: makeMetric(
                used: 9_200_000,
                limit: 10_000_000,
                remaining: 800_000,
                percent: 92.4,
                unit: .token
            ),
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1_786_320_000),
            groupMultipliers: [UsageGroupMultiplier(name: "Fast", multiplier: 1.5)]
        )
        let state = makeState(snapshot: snapshot)
        let metric = try XCTUnwrap(snapshot.token)

        let label = UsageRowAccessibility.label(
            state: state,
            metric: metric,
            dimension: .fiveHour,
        )

        XCTAssertFalse(label.contains("Fast ×1.5"))
        XCTAssertFalse(label.contains("5 小时剩余"))
        XCTAssertFalse(label.contains("周剩余"))
    }

    func test共享格式化器并发调用输出一致并按传入时区格式化() {
        let now = Date(timeIntervalSince1970: 1_786_320_000)
        let windowEnd = now.addingTimeInterval(2 * 3600)
        let cases: [(TimeZone, String, String, String)] = [
            (
                TimeZone(secondsFromGMT: 0)!,
                "02:00",
                "2026年08月10日 02:00:00",
                "2026-08-10 02:00"
            ),
            (
                TimeZone(secondsFromGMT: 8 * 3600)!,
                "10:00",
                "2026年08月10日 10:00:00",
                "2026-08-10 10:00"
            ),
            (
                TimeZone(secondsFromGMT: -5 * 3600)!,
                "21:00",
                "2026年08月09日 21:00:00",
                "2026-08-09 21:00"
            )
        ]
        let decimal = Decimal(string: "1234.567")!
        let lock = NSLock()
        var failures = 0

        DispatchQueue.concurrentPerform(iterations: 360) { index in
            let (zone, resetText, fullText, lastSuccessText) = cases[index % cases.count]
            let reset = UsageFormatter.resetTime(windowEnd, now: now, timeZone: zone)
            let full = UsageFormatter.fullDateTime(windowEnd, timeZone: zone)
            let lastSuccess = UsageFormatter.lastSuccessDateText(windowEnd, timeZone: zone)
            let short = UsageFormatter.shortDateText(windowEnd, timeZone: zone)
            let subscription = UsageFormatter.subscriptionDateText(windowEnd, timeZone: zone)
            let percent = UsageFormatter.displayPercentText(96.345)
            let grouped = UsageFormatter.numberText(decimal, grouping: true)
            let plain = UsageFormatter.numberText(decimal, grouping: false)
            if reset != resetText
                || full != fullText
                || lastSuccess != lastSuccessText
                || short != String(lastSuccessText.prefix(10))
                || subscription != lastSuccessText
                || percent != "96%"
                || grouped != "1,234.57"
                || plain != "1234.57" {
                lock.lock()
                failures += 1
                lock.unlock()
            }
        }

        XCTAssertEqual(failures, 0)
        XCTAssertEqual(
            UsageFormatter.resetTime(
                now.addingTimeInterval(24 * 3600),
                now: now,
                timeZone: TimeZone(secondsFromGMT: 8 * 3600)!
            ),
            "08-11 08:00"
        )
        XCTAssertEqual(UsageFormatter.subscriptionDateText(nil), "—")
        XCTAssertEqual(UsageFormatter.fullDateTime(nil), "—")
    }
}

private extension UsageFormatterTests {
    func makeState(
        snapshot: UsageSnapshot?,
        isRefreshing: Bool = false,
        isStale: Bool = false,
        error: UsageDisplayError? = nil
    ) -> KeyUsageState {
        KeyUsageState(
            configuration: KeyConfiguration(
                id: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!,
                name: "主账号",
                keySuffix: "8F2A",
                sortOrder: 0
            ),
            snapshot: snapshot,
            lastSuccessAt: snapshot?.fetchedAt,
            isRefreshing: isRefreshing,
            isStale: isStale,
            error: error
        )
    }

    func makePeriodicSnapshot(fiveHourPercent: Double) -> UsageSnapshot {
        UsageSnapshot(
            planName: "Pro",
            kind: .periodic,
            fiveHour: makeMetric(
                used: 6.8,
                limit: 10,
                remaining: 3.2,
                percent: fiveHourPercent,
                unit: .usd
            ),
            weekly: makeMetric(
                used: 20,
                limit: 50,
                remaining: 30,
                percent: 40,
                unit: .usd
            ),
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1_786_370_400)
        )
    }

    func makeTokenSnapshot(percent: Double) -> UsageSnapshot {
        UsageSnapshot(
            planName: "资源包",
            kind: .tokenPack,
            fiveHour: nil,
            weekly: nil,
            token: makeMetric(
                used: 9_200_000,
                limit: 10_000_000,
                remaining: 800_000,
                percent: percent,
                unit: .token
            ),
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1_786_370_400)
        )
    }

    func makeMetric(
        used: Decimal,
        limit: Decimal,
        remaining: Decimal,
        percent: Double = 68,
        unit: UsageUnit,
        windowEnd: Date? = nil
    ) -> UsageMetric {
        UsageMetric(
            used: used,
            limit: limit,
            remaining: remaining,
            percent: percent,
            unit: unit,
            windowEnd: windowEnd
        )
    }
}
