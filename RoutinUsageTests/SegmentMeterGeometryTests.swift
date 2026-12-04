import XCTest
@testable import RoutinUsage

final class SegmentMeterGeometryTests: XCTestCase {
    private func assertFill(
        _ percent: Double,
        fullSegments: Int,
        partialFraction: Double,
        trackSegments: Int,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        let fill = SegmentMeterGeometry.fill(percent: percent)
        XCTAssertEqual(fill.fullSegments, fullSegments, file: file, line: line)
        XCTAssertEqual(fill.partialFraction, partialFraction, accuracy: 0.0001, file: file, line: line)
        XCTAssertEqual(fill.trackSegments, trackSegments, file: file, line: line)
    }

    func test前N格全亮最后一格按比例填充() {
        // percent, 全亮格数, 部分格比例, 轨道色格数
        assertFill(0, fullSegments: 0, partialFraction: 0, trackSegments: 12)
        assertFill(0.1, fullSegments: 0, partialFraction: 0.083, trackSegments: 11)
        assertFill(0.5, fullSegments: 0, partialFraction: 0.083, trackSegments: 11)
        assertFill(3, fullSegments: 0, partialFraction: 0.36, trackSegments: 11)
        assertFill(37, fullSegments: 4, partialFraction: 0.44, trackSegments: 7)
        assertFill(79.6, fullSegments: 9, partialFraction: 0.552, trackSegments: 2)
        assertFill(99.9, fullSegments: 11, partialFraction: 0.988, trackSegments: 0)
        assertFill(100, fullSegments: 12, partialFraction: 0, trackSegments: 0)
    }

    func test最小八点三百分比部分格的生效边界() {
        // frac × 12 格 < 8.3% 时抬到 8.3%；边界约在 percent = 0.6917。
        XCTAssertEqual(
            SegmentMeterGeometry.fill(percent: 0.69).partialFraction,
            0.083,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            SegmentMeterGeometry.fill(percent: 0.7).partialFraction,
            0.084,
            accuracy: 0.0001
        )

        // 最后一格（full = 11）同样适用最小填充。
        let lastSegmentMin = SegmentMeterGeometry.fill(percent: 91.8)
        XCTAssertEqual(lastSegmentMin.fullSegments, 11)
        XCTAssertEqual(lastSegmentMin.partialFraction, 0.083, accuracy: 0.0001)
        XCTAssertEqual(
            SegmentMeterGeometry.fill(percent: 92.5).partialFraction,
            0.1,
            accuracy: 0.0001
        )
    }

    func test部分格比例不超过一整格() {
        for percent in stride(from: 0.0, through: 100.0, by: 0.7) {
            let fill = SegmentMeterGeometry.fill(percent: percent)
            XCTAssertLessThanOrEqual(fill.partialFraction, 1)
            XCTAssertGreaterThanOrEqual(fill.partialFraction, 0)
            XCTAssertTrue((0...SegmentMeterGeometry.segmentCount).contains(fill.fullSegments))
        }
    }

    func test全亮格与部分格及轨道格恰好填满十二格() {
        for percent in stride(from: 0.0, through: 100.0, by: 0.7) {
            let fill = SegmentMeterGeometry.fill(percent: percent)
            let occupied = fill.fullSegments + (fill.hasPartialSegment ? 1 : 0)
            XCTAssertEqual(occupied + fill.trackSegments, SegmentMeterGeometry.segmentCount)
        }
    }

    func test满格无部分格也无轨道格() {
        let full = SegmentMeterGeometry.fill(percent: 100)
        XCTAssertEqual(full.fullSegments, 12)
        XCTAssertEqual(full.partialFraction, 0)
        XCTAssertEqual(full.trackSegments, 0)

        let over = SegmentMeterGeometry.fill(percent: 150)
        XCTAssertEqual(over.fullSegments, 12)
        XCTAssertEqual(over.partialFraction, 0)
        XCTAssertEqual(over.trackSegments, 0)
    }

    func test非有限值与负数不点亮() {
        for percent in [nil, Double.nan, Double.infinity, -5] as [Double?] {
            let fill = SegmentMeterGeometry.fill(percent: percent)
            XCTAssertEqual(fill.fullSegments, 0)
            XCTAssertEqual(fill.partialFraction, 0)
            XCTAssertEqual(fill.trackSegments, 12)
        }
    }
}
