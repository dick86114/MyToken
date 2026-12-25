import XCTest
@testable import RoutinUsage

final class WidgetPresentationBuilderTests: XCTestCase {
    func test_builder_limits_metrics_by_size_kind() throws {
        let credential = try fixtureCredential(id: "command-code-priority")

        let compact = WidgetPresentationBuilder.makeCredentialPresentation(
            credential: credential,
            style: .auto,
            size: .compact
        )
        let standard = WidgetPresentationBuilder.makeCredentialPresentation(
            credential: credential,
            style: .auto,
            size: .standard
        )
        let expanded = WidgetPresentationBuilder.makeCredentialPresentation(
            credential: credential,
            style: .auto,
            size: .expanded
        )

        XCTAssertEqual(compact.credentials.first?.orderedMetrics.count, 2)
        XCTAssertEqual(standard.credentials.first?.orderedMetrics.count, 4)
        XCTAssertEqual(expanded.credentials.first?.orderedMetrics.count, 6)
    }

    func test_builder_resolves_auto_style_by_size_and_component_kind() throws {
        let credential = try fixtureCredential(id: "command-code-priority")

        XCTAssertEqual(
            WidgetPresentationBuilder.makeCredentialPresentation(
                credential: credential,
                style: .auto,
                size: .compact
            ).style,
            .focusRing
        )
        XCTAssertEqual(
            WidgetPresentationBuilder.makeCredentialPresentation(
                credential: credential,
                style: .auto,
                size: .standard
            ).style,
            .focusRing
        )
        XCTAssertEqual(
            WidgetPresentationBuilder.makeCredentialPresentation(
                credential: credential,
                style: .auto,
                size: .expanded
            ).style,
            .signalTiles
        )
        XCTAssertEqual(
            WidgetPresentationBuilder.makeOverviewPresentation(
                credentials: [credential],
                style: .auto,
                size: .standard
            ).style,
            .scanBand
        )
    }

    func test_xiaomi_value_text_preserves_full_grouped_numbers() throws {
        let credential = try fixtureCredential(id: "xiaomi-preserves-order-and-full-token-text")

        let presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential: credential,
            style: .auto,
            size: .expanded
        )
        let credentialPresentation = try XCTUnwrap(presentation.credentials.first)
        let texts = [credentialPresentation.primary].compactMap { $0 }
            + credentialPresentation.secondary
        let valuesByID = Dictionary(uniqueKeysWithValues: texts.map { ($0.id, $0.valueText) })

        XCTAssertEqual(valuesByID["total-tokens"], "3,323,413")
        XCTAssertEqual(valuesByID["input-tokens"], "1,200,000")
    }

    func test_grsai_credits_use_compact_value_text_without_unit() throws {
        let credential = WidgetSnapshotCredential(
            id: UUID(),
            providerID: "grsai",
            providerName: "Grsai",
            name: "Grsai",
            planName: "Grsai",
            isEnabled: true,
            sortOrder: 0,
            fetchedAt: .now,
            lastSuccessAt: .now,
            isStale: false,
            subscriptionEndAt: nil,
            metrics: [
                WidgetSnapshotMetric(
                    id: "balance",
                    label: "剩余积分",
                    value: Decimal(30_301_762),
                    unit: .currency,
                    presentation: .balance,
                    semantic: .balance,
                    currencyCode: "积分",
                    healthState: .normal
                ),
                WidgetSnapshotMetric(
                    id: "key-remaining",
                    label: "本 Key 剩余积分",
                    value: Decimal(3800),
                    unit: .currency,
                    presentation: .value,
                    semantic: .value,
                    currencyCode: "积分",
                    healthState: .normal
                )
            ]
        )

        let presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential: credential,
            style: .auto,
            size: .expanded
        )
        let credentialPresentation = try XCTUnwrap(presentation.credentials.first)
        let texts = [credentialPresentation.primary].compactMap { $0 }
            + credentialPresentation.secondary
        let valuesByID = Dictionary(uniqueKeysWithValues: texts.map { ($0.id, $0.valueText) })

        XCTAssertEqual(valuesByID["balance"], "30.3M")
        XCTAssertEqual(valuesByID["key-remaining"], "3.8k")
        // VoiceOver 会分别朗读兄弟标签与数值，这里只保留数值（已含单位时不重复）。
        XCTAssertEqual(
            texts.first(where: { $0.id == "balance" })?.accessibilityText,
            "30,301,762"
        )
        XCTAssertEqual(
            texts.first(where: { $0.id == "key-remaining" })?.accessibilityText,
            "3,800"
        )
    }

    func test_widget_currency_formatting_matches_app_semantics() throws {
        let cases: [(code: String?, value: String, expected: String)] = [
            (" CNY ", "12.36", "¥12.36"),
            ("￥", "12.36", "¥12.36"),
            ("人民币", "12.36", "¥12.36"),
            ("US$", "12.36", "$12.36"),
            ("GBP", "8.25", "£8.25"),
            ("£", "8.25", "£8.25"),
            ("JPY", "1200", "JP¥1200.00"),
            ("hkd", "12.3", "HK$12.30"),
            ("元", "12.36", "¥12.36"),
            ("AUD", "100", "AUD 100.00"),
            ("单位", "12.36", "单位 12.36"),
            ("EUR", "7.2", "€7.20"),
            (nil, "12.36", "元12.36"),
            ("", "12.36", "元12.36"),
            ("   ", "12.36", "元12.36"),
            ("CNY", "12345", "¥12345.00"),
            // 标签「余额」缺少单位时，未知单位在 Widget 可见值上补全。
            ("积分", "30301762", "30.3M 积分"),
            ("积分", "-0.001", "0 积分"),
            ("积分", "999950000000", "1T 积分"),
            ("积分", "1000000000000", "1T 积分")
        ]
        for item in cases {
            let metric = makeMetric(
                id: "balance",
                label: "余额",
                value: Decimal(string: item.value),
                unit: .currency,
                presentation: .balance,
                currencyCode: item.code
            )
            let valueText = try XCTUnwrap(primaryPresentation(for: [metric]).primary?.valueText)
            XCTAssertEqual(valueText, item.expected, "code=\(item.code ?? "nil") value=\(item.value)")
        }
    }

    func test_widget_accessibility_value_only_and_unit_dedup() throws {
        let noUnitLabel = makeMetric(
            id: "balance",
            label: "账户余额",
            value: Decimal(3800),
            unit: .currency,
            presentation: .balance,
            currencyCode: "积分"
        )
        let presentation = try XCTUnwrap(primaryPresentation(for: [noUnitLabel]).primary)
        XCTAssertEqual(presentation.valueText, "3.8k 积分")
        XCTAssertEqual(presentation.accessibilityText, "3,800 积分")
        XCTAssertFalse(presentation.accessibilityText.contains("账户余额"))

        let unknownWithUnit = makeMetric(
            id: "balance",
            label: "余额（credits）",
            value: Decimal(1234),
            unit: .currency,
            presentation: .balance,
            currencyCode: "credits"
        )
        let dedupPresentation = try XCTUnwrap(primaryPresentation(for: [unknownWithUnit]).primary)
        XCTAssertEqual(dedupPresentation.valueText, "1.2k")
        XCTAssertEqual(dedupPresentation.accessibilityText, "1,234")

        // HKD/hkd 是已知币种，按共享契约显示 HK$ 符号而非紧凑数字。
        let knownCurrency = makeMetric(
            id: "balance",
            label: "余额（HKD）",
            value: Decimal(1234),
            unit: .currency,
            presentation: .balance,
            currencyCode: "hkd"
        )
        let knownPresentation = try XCTUnwrap(primaryPresentation(for: [knownCurrency]).primary)
        XCTAssertEqual(knownPresentation.valueText, "HK$1234.00")
        XCTAssertTrue(CurrencyFormatting.contextIncludesUnit("余额（HKD）", code: "hkd"))
    }

    private func makeMetric(
        id: String,
        label: String,
        value: Decimal?,
        unit: WidgetSnapshotMetricUnit,
        presentation: WidgetSnapshotMetricPresentation,
        currencyCode: String?
    ) -> WidgetSnapshotMetric {
        WidgetSnapshotMetric(
            id: id,
            label: label,
            value: value,
            unit: unit,
            presentation: presentation,
            semantic: .balance,
            currencyCode: currencyCode,
            healthState: .normal
        )
    }

    func testWidget构建并发调用输出一致() throws {
        let credential = try fixtureCredential(id: "xiaomi-preserves-order-and-full-token-text")
        let expected = WidgetPresentationBuilder.makeCredentialPresentation(
            credential: credential,
            style: .auto,
            size: .expanded
        )
        let lock = NSLock()
        var failures = 0
        DispatchQueue.concurrentPerform(iterations: 120) { _ in
            let actual = WidgetPresentationBuilder.makeCredentialPresentation(
                credential: credential,
                style: .auto,
                size: .expanded
            )
            if actual != expected {
                lock.lock()
                failures += 1
                lock.unlock()
            }
        }
        XCTAssertEqual(failures, 0)
        XCTAssertEqual(expected.credentials.first?.primary?.valueText, "3,323,413")
    }

    private func primaryPresentation(
        for metrics: [WidgetSnapshotMetric]
    ) throws -> WidgetCredentialPresentation {
        let credential = WidgetSnapshotCredential(
            id: UUID(),
            providerID: "deepseek",
            providerName: "DeepSeek",
            name: "DeepSeek",
            planName: "API 余额",
            isEnabled: true,
            sortOrder: 0,
            fetchedAt: .now,
            lastSuccessAt: .now,
            isStale: false,
            subscriptionEndAt: nil,
            metrics: metrics
        )
        let presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential: credential,
            style: .auto,
            size: .expanded
        )
        return try XCTUnwrap(presentation.credentials.first)
    }

    private func fixtureCredential(id: String) throws -> WidgetSnapshotCredential {
        let fixture = try WidgetContractFixture.load(bundle: Bundle(for: Self.self))
        return try XCTUnwrap(fixture.cases.first { $0.id == id }?.credential)
    }
}
