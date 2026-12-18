import AppKit
import ImageIO
import XCTest
@testable import RoutinUsage

final class OpenDesignPresentationTests: XCTestCase {
    func test主题色为官方品牌色() {
        let accent = NSColor(ProviderTheme.accentColor(for: .opendesign))
            .usingColorSpace(.sRGB)!

        // #26251E（docs/brand/opendesign.png 主导色）
        XCTAssertEqual(accent.redComponent, 38 / 255, accuracy: 0.002)
        XCTAssertEqual(accent.greenComponent, 37 / 255, accuracy: 0.002)
        XCTAssertEqual(accent.blueComponent, 30 / 255, accuracy: 0.002)
    }

    func test主题色取自留档源的主导色() throws {
        let dominant = try Self.dominantOpaqueRGB(
            of: try Self.readBrandFile("opendesign.png")
        )
        // 主导不透明像素色 == 主题色 #26251E（允许色彩空间转换 ±1 量化误差）。
        XCTAssertTrue(abs(dominant.0 - 38) <= 1, "主导色 R = \(dominant.0)")
        XCTAssertTrue(abs(dominant.1 - 37) <= 1, "主导色 G = \(dominant.1)")
        XCTAssertTrue(abs(dominant.2 - 30) <= 1, "主导色 B = \(dominant.2)")
    }

    func testimageset与留档源逐字节一致() throws {
        let source = try Self.readBrandFile("opendesign.png")
        let imageset = Self.repoRoot
            .appendingPathComponent("RoutinUsage/Assets.xcassets/ProviderOpenDesignLogo.imageset")

        // 2x rep 直接使用留档源文件。
        let twoX = try Data(contentsOf: imageset.appendingPathComponent("logo@2x.png"))
        XCTAssertEqual(twoX, source)

        // 1x rep 为源图的 128px 高质量缩放，Contents.json 声明两档倍率。
        let oneX = try Data(contentsOf: imageset.appendingPathComponent("logo.png"))
        let oneXImage = try XCTUnwrap(NSImage(data: oneX))
        XCTAssertEqual(oneXImage.size.width, 128)
        XCTAssertEqual(oneXImage.size.height, 128)

        let contents = try String(
            contentsOf: imageset.appendingPathComponent("Contents.json"),
            encoding: .utf8
        )
        XCTAssertTrue(contents.contains(#""scale" : "2x""#))
    }

    private static var repoRoot: URL {
        URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
    }

    private static func readBrandFile(_ name: String) throws -> Data {
        try Data(contentsOf: repoRoot.appendingPathComponent("docs/brand/\(name)"))
    }

    /// 留档 PNG 的主导不透明像素色（sRGB 0–255）。
    private static func dominantOpaqueRGB(of data: Data) throws -> (Int, Int, Int) {
        let source = try XCTUnwrap(CGImageSourceCreateWithData(data as CFData, nil))
        let image = try XCTUnwrap(CGImageSourceCreateImageAtIndex(source, 0, nil))
        let width = image.width
        let height = image.height
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        let context = try XCTUnwrap(
            CGContext(
                data: &pixels,
                width: width,
                height: height,
                bitsPerComponent: 8,
                bytesPerRow: width * 4,
                space: CGColorSpace(name: CGColorSpace.sRGB)!,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
                    | CGBitmapInfo.byteOrder32Big.rawValue
            )
        )
        context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))

        var counts: [UInt32: Int] = [:]
        var index = 0
        while index < pixels.count {
            let alpha = pixels[index + 3]
            if alpha >= 128 {
                let key = UInt32(pixels[index]) << 16
                    | UInt32(pixels[index + 1]) << 8
                    | UInt32(pixels[index + 2])
                counts[key, default: 0] += 1
            }
            index += 4
        }
        let dominant = try XCTUnwrap(counts.max { $0.value < $1.value }?.key)
        return (
            Int((dominant >> 16) & 0xFF),
            Int((dominant >> 8) & 0xFF),
            Int(dominant & 0xFF)
        )
    }

    func test简洁卡只取双窗口不显示余额() {
        let spec = UsageCardDensityPolicy.compactSpec(providerID: .opendesign, metadata: [:])
        XCTAssertEqual(spec.metricIDs, ["five-hour", "weekly"])
        XCTAssertTrue(spec.showsResetTime)

        let metrics = [
            NormalizedUsageMetric(id: "five-hour", label: "5 小时用量", used: Decimal(string: "0.5"), limit: 5, remaining: Decimal(string: "4.5"), unit: .currency, windowEnd: Date(timeIntervalSince1970: 1_000), presentation: .progress, semantic: .usedQuota, currencyCode: "USD"),
            NormalizedUsageMetric(id: "weekly", label: "每周用量", used: 12, limit: 220, remaining: 208, unit: .currency, windowEnd: Date(timeIntervalSince1970: 2_000), presentation: .progress, semantic: .usedQuota, currencyCode: "USD"),
            NormalizedUsageMetric(id: "balance", label: "可用余额", value: Decimal(string: "0.64"), unit: .currency, presentation: .balance, semantic: .balance, currencyCode: "USD")
        ]
        let ordered = UsageCardDensityPolicy.orderedMetrics(
            providerID: .opendesign,
            metadata: [:],
            metrics: metrics
        )
        XCTAssertEqual(ordered.map(\.id), ["five-hour", "weekly"])
        // 与 MiniMax plan 等订阅卡一致的简洁卡形态（竖排仪表 + 进度条），不是余额卡或数值格子。
        XCTAssertEqual(CompactUsageCardPresentation.arrangement(for: ordered), .verticalGauges)

        // 未开通 Coding Plan（只有余额指标）时回退余额，避免简洁卡空白。
        let fallback = UsageCardDensityPolicy.orderedMetrics(
            providerID: .opendesign,
            metadata: [:],
            metrics: [metrics[2]]
        )
        XCTAssertEqual(fallback.map(\.id), ["balance"])
        XCTAssertEqual(CompactUsageCardPresentation.arrangement(for: fallback), .balance)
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

    func test认证失败悬浮提示展示ControlKey失效指引文案() {
        let message = "OpenDesign：Control Key 无效或已失效（在 OpenDesign 桌面客户端登出或重新登录会使旧 Key 失效）；请重新登录桌面客户端并从 ~/.amr/config.json 复制新的 vela_ctrl_ 开头 Control Key 更新凭证"
        let configuration = KeyConfiguration(
            id: UUID(), name: "OpenDesign", keySuffix: "test", sortOrder: 0,
            providerID: .opendesign, credentialKind: .apiKey, metadata: [:]
        )
        let state = KeyUsageState(
            configuration: configuration,
            snapshot: nil,
            lastSuccessAt: nil,
            isRefreshing: false,
            isStale: false,
            error: .invalidKey,
            failureMessage: message,
            failureIsAuthentication: true
        )

        let tooltip = UsageFormatter.refreshFailureTooltip(state: state)
        XCTAssertTrue(tooltip.contains(message))
        XCTAssertTrue(tooltip.contains("暂无可用缓存"))
        XCTAssertTrue(state.failureIsAuthentication)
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
        // 配置文件路径：macOS/Linux 主目录 ~/.amr/config.json，Windows 为 C:\Users\<用户名>\.amr\config.json。
        XCTAssertTrue(editor.contains("~/.amr/config.json"))
        XCTAssertTrue(editor.contains(#"C:\\Users\\<用户名>\\.amr\\config.json"#))
        XCTAssertTrue(editor.contains("config.json"))
        XCTAssertTrue(editor.contains(#"C:\\Users"#))
        XCTAssertTrue(editor.contains("文本编辑器"))
        XCTAssertTrue(editor.contains("留空自动识别"))
        XCTAssertTrue(editor.contains("case .opendesign:"))

        let details = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialDetailsView.swift"
        ])
        XCTAssertTrue(details.contains(#"case "workspaceId": "工作区 ID""#))
        XCTAssertTrue(details.contains("if state.configuration.providerID == .opendesign"))
    }
}
