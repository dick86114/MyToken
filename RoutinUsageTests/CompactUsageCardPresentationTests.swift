import XCTest
@testable import RoutinUsage

final class CompactUsageCardPresentationTests: XCTestCase {
    func test指标排布按数量和类型切换() {
        XCTAssertEqual(
            CompactUsageCardPresentation.arrangement(for: [balanceMetric()]),
            .balance
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.arrangement(for: [progressMetric(id: "five-hour", percent: 10)]),
            .horizontalGauges
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.arrangement(for: [
                progressMetric(id: "five-hour", percent: 10),
                progressMetric(id: "weekly", percent: 20)
            ]),
            .verticalGauges
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.arrangement(for: [
                progressMetric(id: "five-hour", percent: 10),
                progressMetric(id: "weekly", percent: 20),
                progressMetric(id: "monthly", percent: 30)
            ]),
            .verticalGauges
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.arrangement(for: [
                NormalizedUsageMetric(
                    id: "today-token",
                    label: "今日 Token",
                    value: 12,
                    unit: .token,
                    presentation: .value,
                    semantic: .value
                )
            ]),
            .valueTiles
        )
    }

    func test高占用显示即将耗尽且余额不误报() {
        XCTAssertTrue(
            CompactUsageCardPresentation.isNearlyExhausted(metrics: [
                progressMetric(id: "five-hour", percent: 96, health: .critical)
            ])
        )
        XCTAssertFalse(
            CompactUsageCardPresentation.isNearlyExhausted(metrics: [balanceMetric()])
        )
        XCTAssertFalse(
            CompactUsageCardPresentation.isNearlyExhausted(metrics: [
                progressMetric(id: "weekly", percent: 19, health: .normal)
            ])
        )
    }

    func test高占用徽章使用剩余时间且非高占用不显示() {
        let now = date("2026-09-22 17:00:00")

        XCTAssertEqual(
            CompactUsageCardPresentation.nearlyExhaustedRemainingText(
                metrics: [
                    progressMetric(
                        id: "five-hour",
                        percent: 96,
                        health: .critical,
                        windowEnd: date("2026-09-22 17:23:00")
                    )
                ],
                now: now
            ),
            "剩余 23分钟"
        )
        XCTAssertNil(
            CompactUsageCardPresentation.nearlyExhaustedRemainingText(
                metrics: [progressMetric(id: "five-hour", percent: 19)],
                now: now
            )
        )
    }

    func test高占用但没有剩余时间时隐藏徽章() {
        XCTAssertNil(
            CompactUsageCardPresentation.nearlyExhaustedRemainingText(
                metrics: [
                    progressMetric(id: "five-hour", percent: 96, health: .critical)
                ],
                now: date("2026-09-22 17:00:00")
            )
        )
    }

    func test环形百分比最多一位小数() {
        XCTAssertEqual(CompactUsageCardPresentation.compactPercentText(96), "96%")
        XCTAssertEqual(CompactUsageCardPresentation.compactPercentText(21.34), "21%")
        XCTAssertEqual(CompactUsageCardPresentation.compactPercentText(0), "0%")
        XCTAssertEqual(CompactUsageCardPresentation.compactPercentText(nil), "—")
        XCTAssertEqual(CompactUsageCardPresentation.compactPercentNumberText(96), "96")
        XCTAssertEqual(CompactUsageCardPresentation.compactPercentNumberText(21.34), "21")
        XCTAssertEqual(CompactUsageCardPresentation.compactPercentNumberText(nil), "—")
    }

    func test简洁卡片周期统一为五小时周月() {
        func metric(id: String, label: String) -> NormalizedUsageMetric {
            NormalizedUsageMetric(
                id: id,
                label: label,
                used: 20,
                limit: 100,
                remaining: 80,
                unit: .request,
                presentation: .progress,
                semantic: .usedQuota
            )
        }

        XCTAssertEqual(
            CompactUsageCardPresentation.compactPeriodLabel(
                for: metric(id: "five-hour", label: "5 小时用量")
            ),
            "5小时"
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.compactPeriodLabel(
                for: metric(id: "weekly", label: "周用量")
            ),
            "周"
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.compactPeriodLabel(
                for: metric(id: "monthly", label: "月用量")
            ),
            "月"
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.compactPeriodLabel(
                for: metric(id: "plan-total", label: "套餐总量")
            ),
            "套餐总量"
        )
    }

    func test重置文案当天带前缀跨天只保留日期() {
        let now = date("2026-09-22 17:00:00")
        let sameDay = progressMetric(
            id: "five-hour",
            percent: 21.3,
            windowEnd: date("2026-09-22 17:22:00")
        )
        let nextDay = progressMetric(
            id: "weekly",
            percent: 12.2,
            windowEnd: date("2026-09-28 00:00:00")
        )
        let warning = progressMetric(
            id: "monthly",
            percent: 69.7,
            health: .warning,
            windowEnd: date("2026-09-24 18:29:00")
        )
        let idle = progressMetric(id: "five-hour", percent: 0)
        let longWindow = progressMetric(
            id: "monthly",
            percent: 20,
            windowEnd: date("2026-10-02 12:30:00")
        )

        let zone = TimeZone(secondsFromGMT: 8 * 3600)!
        XCTAssertEqual(
            CompactUsageCardPresentation.subtitle(for: sameDay, now: now, timeZone: zone),
            "22 分后重置"
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.subtitle(for: nextDay, now: now, timeZone: zone),
            "5 天 7 小时后重置"
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.subtitle(for: warning, now: now, timeZone: zone),
            "2 天 1 小时后重置"
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.subtitle(for: idle, now: now, timeZone: zone),
            "待命中"
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.subtitle(for: longWindow, now: now, timeZone: zone),
            "10-02 12:30 后重置"
        )
    }

    func test单套餐简洁卡片显示剩余额度与到期日() {
        let zone = TimeZone(secondsFromGMT: 8 * 3600)!
        let now = date("2026-11-17 12:00:00")
        let metric = NormalizedUsageMetric(
            id: "plan-total",
            label: "套餐总量",
            used: 5_000,
            limit: 20_000,
            remaining: 15_000,
            unit: .request,
            windowEnd: date("2026-12-01 00:00:00"),
            presentation: .progress,
            semantic: .usedQuota
        )

        XCTAssertEqual(
            CompactUsageCardPresentation.singleMetricSubtitle(
                for: metric,
                now: now,
                timeZone: zone
            ),
            "剩余 15,000 · 12/01 到期"
        )
    }

    func test未知币种剩余额度在句子中保留单位() {
        let zone = TimeZone(secondsFromGMT: 8 * 3600)!
        let now = date("2026-11-17 12:00:00")
        let credits = NormalizedUsageMetric(
            id: "plan-total",
            label: "套餐总量",
            used: 69_698_238,
            limit: 100_000_000,
            remaining: 30_301_762,
            unit: .currency,
            windowEnd: date("2026-12-01 00:00:00"),
            presentation: .progress,
            semantic: .usedQuota,
            currencyCode: "积分"
        )
        let currency = NormalizedUsageMetric(
            id: "plan-total",
            label: "套餐总量",
            used: 5_000,
            limit: 20_000,
            remaining: 15_000,
            unit: .currency,
            windowEnd: date("2026-12-01 00:00:00"),
            presentation: .progress,
            semantic: .usedQuota,
            currencyCode: "CNY"
        )

        XCTAssertEqual(
            CompactUsageCardPresentation.singleMetricSubtitle(
                for: credits,
                now: now,
                timeZone: zone
            ),
            "剩余 30.3M 积分 · 12/01 到期"
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.singleMetricSubtitle(
                for: currency,
                now: now,
                timeZone: zone
            ),
            "剩余 ¥15000.00 · 12/01 到期"
        )
    }

    func test重置卡文案无卡隐藏有卡展示数量和到期清单() {
        let now = date("2026-11-07 12:00:00")
        let cards = [
            UsageResetCard(expiresAt: date("2026-11-07 17:42:45")),
            UsageResetCard(expiresAt: date("2026-12-22 23:59:59"))
        ]

        XCTAssertFalse(UsageResetCardPresentation.isVisible(cards: []))
        XCTAssertTrue(UsageResetCardPresentation.isVisible(cards: cards))
        XCTAssertEqual(UsageResetCardPresentation.badgeText(cards: cards), "2")
        XCTAssertEqual(
            UsageResetCardPresentation.detailText(
                cards: cards,
                now: now,
                timeZone: TimeZone(secondsFromGMT: 8 * 3600)!
            ),
            "2 张 · 最早 今天 17:42"
        )
        XCTAssertTrue(UsageResetCardPresentation.accessibilityText(cards: cards).contains("2 张重置卡"))
    }

    private func balanceMetric() -> NormalizedUsageMetric {
        NormalizedUsageMetric(
            id: "balance",
            label: "余额",
            value: 26.62,
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "CNY",
            healthState: .normal
        )
    }

    private func progressMetric(
        id: String,
        percent: Double,
        health: UsageMetricHealthState = .normal,
        windowEnd: Date? = nil
    ) -> NormalizedUsageMetric {
        let used = Decimal(percent)
        return NormalizedUsageMetric(
            id: id,
            label: id,
            used: used,
            limit: 100,
            remaining: 100 - used,
            unit: .request,
            windowEnd: windowEnd,
            presentation: .progress,
            semantic: .usedQuota,
            healthState: health
        )
    }

    private func date(_ text: String) -> Date {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 8 * 3600)
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter.date(from: text)!
    }
}
