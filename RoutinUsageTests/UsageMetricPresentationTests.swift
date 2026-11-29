import XCTest
@testable import RoutinUsage

final class UsageMetricPresentationTests: XCTestCase {
    func test图形化用量将百分比限制在零到一百之间() {
        XCTAssertEqual(UsageMetricPresentation.clampedPercent(-12), 0)
        XCTAssertEqual(UsageMetricPresentation.clampedPercent(42.5), 42.5)
        XCTAssertEqual(UsageMetricPresentation.clampedPercent(128), 100)
        XCTAssertEqual(UsageMetricPresentation.clampedPercent(Double.nan), 0)
    }

    func test图形化用量使用统一风险色阶() {
        XCTAssertEqual(UsageMetricPresentation.tone(for: 79.9), .normal)
        XCTAssertEqual(UsageMetricPresentation.tone(for: 80), .warning)
        XCTAssertEqual(UsageMetricPresentation.tone(for: 94.9), .warning)
        XCTAssertEqual(UsageMetricPresentation.tone(for: 95), .critical)
    }

    func test完整模式卡片进度条保持清晰厚度() {
        // 2pt 在浅色/深色外观下都偏细；完整模式卡片统一到 3pt。
        XCTAssertEqual(UsageMetricsVisualStyle.popover.progressHeight, 3)
        XCTAssertEqual(UsageMetricsVisualStyle.standard.progressHeight, 3)
    }
}
