import AppKit
import XCTest
@testable import RoutinUsage

final class OpenDesignPresentationTests: XCTestCase {
    func test主题色为占位色() {
        let accent = NSColor(ProviderTheme.accentColor(for: .opendesign))
            .usingColorSpace(.sRGB)!

        XCTAssertEqual(accent.redComponent, 0.45, accuracy: 0.002)
        XCTAssertEqual(accent.greenComponent, 0.30, accuracy: 0.002)
        XCTAssertEqual(accent.blueComponent, 0.20, accuracy: 0.002)
    }

    func test简洁卡取双窗口与余额() {
        let spec = UsageCardDensityPolicy.compactSpec(providerID: .opendesign, metadata: [:])
        XCTAssertEqual(spec.metricIDs, ["five-hour", "weekly", "balance"])
        XCTAssertTrue(spec.showsResetTime)
    }

    func test指标网格列数与金额明细() {
        let metrics = [
            NormalizedUsageMetric(id: "five-hour", label: "5 小时用量", used: Decimal(string: "0.5"), limit: 5, remaining: Decimal(string: "4.5"), unit: .currency, windowEnd: Date(timeIntervalSince1970: 1_000), presentation: .progress, semantic: .usedQuota, currencyCode: "USD"),
            NormalizedUsageMetric(id: "weekly", label: "每周用量", used: 12, limit: 220, remaining: 208, unit: .currency, windowEnd: Date(timeIntervalSince1970: 2_000), presentation: .progress, semantic: .usedQuota, currencyCode: "USD"),
            NormalizedUsageMetric(id: "balance", label: "可用余额", value: Decimal(string: "0.6375"), unit: .currency, presentation: .balance, semantic: .balance, currencyCode: "USD")
        ]
        let layout = UsageMetricGridPolicy.layout(providerID: .opendesign, metrics: metrics)
        XCTAssertEqual(layout.metrics.map(\.id), ["five-hour", "weekly", "balance"])
        XCTAssertEqual(layout.columns, 2)
        XCTAssertTrue(layout.showsAmountDetails)

        let single = UsageMetricGridPolicy.layout(providerID: .opendesign, metrics: [metrics[2]])
        XCTAssertEqual(single.columns, 1)
    }

    func test副标题在无快照时回退为CodingPlan() {
        let configuration = KeyConfiguration(
            id: UUID(), name: "OpenDesign", keySuffix: "test", sortOrder: 0,
            providerID: .opendesign, credentialKind: .apiKey, metadata: [:]
        )
        XCTAssertEqual(
            UsageRowPresentation.accountDescription(configuration: configuration, snapshot: nil),
            "OpenDesign · Coding Plan"
        )
    }

    func test副标题包含套餐名与余额币种() {
        let configuration = KeyConfiguration(
            id: UUID(), name: "OpenDesign", keySuffix: "test", sortOrder: 0,
            providerID: .opendesign, credentialKind: .apiKey, metadata: [:]
        )
        let snapshot = UsageSnapshot(
            planName: "OpenDesign Go",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: Date(),
            providerID: .opendesign,
            metrics: [
                NormalizedUsageMetric(id: "balance", label: "可用余额", value: 1, unit: .currency, presentation: .balance, semantic: .balance, currencyCode: "USD")
            ]
        )
        XCTAssertEqual(
            UsageRowPresentation.accountDescription(configuration: configuration, snapshot: snapshot),
            "OpenDesign · Go · USD"
        )
    }

    func test小组件排名优先双窗口再余额() {
        let metrics = [
            WidgetSnapshotMetric(id: "balance", label: "可用余额", value: 12, unit: .currency, presentation: .balance, semantic: .balance, currencyCode: "USD", healthState: .normal),
            WidgetSnapshotMetric(id: "weekly", label: "每周用量", used: 12, limit: 220, remaining: 208, unit: .currency, presentation: .progress, semantic: .usedQuota, currencyCode: "USD", healthState: .normal),
            WidgetSnapshotMetric(id: "five-hour", label: "5 小时用量", used: Decimal(string: "0.5"), limit: 5, remaining: Decimal(string: "4.5"), unit: .currency, presentation: .progress, semantic: .usedQuota, currencyCode: "USD", healthState: .normal)
        ]
        let selection = WidgetMetricRanker.rank(
            providerID: "opendesign",
            metrics: metrics,
            fixedMetricID: nil,
            capacity: 3
        )
        XCTAssertEqual(selection.primary?.id, "five-hour")
        XCTAssertEqual(selection.secondary.map(\.id), ["weekly", "balance"])
    }

    func test编辑器与详情页的OpenDesign文案接线() throws {
        let editor = try TestSourceReader.read(["RoutinUsage", "Views", "CredentialEditorView.swift"])
        XCTAssertTrue(editor.contains("Control Key"))
        XCTAssertTrue(editor.contains("open-design.ai/cloud/api-keys"))
        XCTAssertTrue(editor.contains("vela_ctrl_"))
        // 联调纠偏：Control Key 来自桌面客户端，网页 api-keys 页发的是查不了用量的 API Key。
        XCTAssertTrue(editor.contains("桌面客户端"))
        XCTAssertTrue(editor.contains("API Key，无法查询用量"))
        XCTAssertTrue(editor.contains("同一账号"))
        XCTAssertTrue(editor.contains("留空自动识别"))
        XCTAssertTrue(editor.contains("case .opendesign:"))

        let details = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialDetailsView.swift"
        ])
        XCTAssertTrue(details.contains(#"case "workspaceId": "工作区 ID""#))
        XCTAssertTrue(details.contains("if state.configuration.providerID == .opendesign"))
    }
}
