import XCTest
@testable import RoutinUsage

final class FocusRingGeometryTests: XCTestCase {
    private func assertFill(
        _ percent: Double,
        fullSegments: Int,
        partialSweep: Double,
        trackStart: Double,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        let fill = FocusRingGeometry.fill(percent: percent)
        XCTAssertEqual(fill.fullSegments, fullSegments, file: file, line: line)
        XCTAssertEqual(fill.partialSweepDegrees, partialSweep, accuracy: 0.0001, file: file, line: line)
        XCTAssertEqual(
            FocusRingGeometry.unlitTrackStartAngle(fill: fill),
            trackStart,
            accuracy: 0.0001,
            file: file,
            line: line
        )
    }

    func test前N段全亮最后一段按比例部分填充() {
        // percent, full 段数, 部分弧角度, 未点亮轨道起点
        assertFill(0, fullSegments: 0, partialSweep: 0, trackStart: 137.2)
        assertFill(0.1, fullSegments: 0, partialSweep: 1.5, trackStart: 138.7)
        assertFill(0.5, fullSegments: 0, partialSweep: 1.5, trackStart: 138.7)
        assertFill(3, fullSegments: 0, partialSweep: 6.516, trackStart: 143.716)
        assertFill(37, fullSegments: 4, partialSweep: 7.964, trackStart: 235.164)
        assertFill(79.6, fullSegments: 9, partialSweep: 9.9912, trackStart: 349.6912)
        assertFill(99.9, fullSegments: 11, partialSweep: 17.8828, trackStart: 402.5828)
        assertFill(100, fullSegments: 12, partialSweep: 0, trackStart: 407.2)
    }

    func test最小一点五度弧的生效边界() {
        // frac × 18.1° < 1.5° 时抬到 1.5°；边界约在 frac = 0.0829。
        let below = FocusRingGeometry.fill(percent: 0.69)
        XCTAssertEqual(below.partialSweepDegrees, 1.5, accuracy: 0.0001)
        let above = FocusRingGeometry.fill(percent: 0.7)
        XCTAssertEqual(above.partialSweepDegrees, 1.5204, accuracy: 0.0001)

        // 第 12 段（full = 11）同样适用最小弧。
        let lastSegmentMin = FocusRingGeometry.fill(percent: 92.357)
        XCTAssertEqual(lastSegmentMin.fullSegments, 11)
        XCTAssertEqual(lastSegmentMin.partialSweepDegrees, 1.5, accuracy: 0.0001)
        let lastSegmentAbove = FocusRingGeometry.fill(percent: 92.5)
        XCTAssertEqual(lastSegmentAbove.partialSweepDegrees, 1.81, accuracy: 0.0001)
    }

    func test部分弧不超过一整段() {
        for percent in stride(from: 0.0, through: 100.0, by: 1.0) {
            let fill = FocusRingGeometry.fill(percent: percent)
            XCTAssertLessThanOrEqual(fill.partialSweepDegrees, FocusRingGeometry.segmentSweepAngle)
            XCTAssertGreaterThanOrEqual(fill.partialSweepDegrees, 0)
            XCTAssertTrue((0...FocusRingGeometry.segmentCount).contains(fill.fullSegments))
        }
    }

    func test未点亮轨道从部分弧结束处画到最后一段结束() {
        XCTAssertEqual(FocusRingGeometry.unlitTrackEndAngle, 402.8, accuracy: 0.0001)
        XCTAssertEqual(
            FocusRingGeometry.unlitTrackSweep(fill: FocusRingGeometry.fill(percent: 0)),
            265.6,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            FocusRingGeometry.unlitTrackSweep(fill: FocusRingGeometry.fill(percent: 0.1)),
            264.1,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            FocusRingGeometry.unlitTrackSweep(fill: FocusRingGeometry.fill(percent: 50)),
            130.6,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            FocusRingGeometry.unlitTrackSweep(fill: FocusRingGeometry.fill(percent: 100)),
            0,
            accuracy: 0.0001
        )
    }

    func test未点亮轨道总是收在最后一个格子的结束角() {
        for percent in stride(from: 0.0, through: 99.9, by: 0.7) {
            let fill = FocusRingGeometry.fill(percent: percent)
            let start = FocusRingGeometry.unlitTrackStartAngle(fill: fill)
            let sweep = FocusRingGeometry.unlitTrackSweep(fill: fill)
            XCTAssertEqual(start + sweep, FocusRingGeometry.unlitTrackEndAngle, accuracy: 0.0001)
        }
    }

    func test满环不画未点亮轨道() {
        let full = FocusRingGeometry.fill(percent: 100)
        XCTAssertEqual(full.fullSegments, 12)
        XCTAssertEqual(FocusRingGeometry.unlitTrackSweep(fill: full), 0, accuracy: 0.0001)
        let over = FocusRingGeometry.fill(percent: 150)
        XCTAssertEqual(over.fullSegments, 12)
        XCTAssertEqual(over.partialSweepDegrees, 0, accuracy: 0.0001)
    }

    func test非有限值与负数不点亮() {
        for percent in [nil, Double.nan, Double.infinity, -5] as [Double?] {
            let fill = FocusRingGeometry.fill(percent: percent)
            XCTAssertEqual(fill.fullSegments, 0)
            XCTAssertEqual(fill.partialSweepDegrees, 0, accuracy: 0.0001)
        }
    }

    func test部分段高光保持两端内缩() {
        XCTAssertEqual(
            FocusRingGeometry.partialHighlightSweep(partialSweepDegrees: 1.5),
            0,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            FocusRingGeometry.partialHighlightSweep(partialSweepDegrees: 6.516),
            3.516,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            FocusRingGeometry.partialHighlightSweep(partialSweepDegrees: 18.1),
            FocusRingGeometry.segmentHighlightSweepAngle,
            accuracy: 0.0001
        )
    }

    func test段起点仍按十二格间距排布() {
        XCTAssertEqual(FocusRingGeometry.segmentStartAngle(0), 137.2, accuracy: 0.0001)
        XCTAssertEqual(FocusRingGeometry.segmentStartAngle(8), 317.2, accuracy: 0.0001)
        XCTAssertEqual(FocusRingGeometry.segmentStartAngle(11), 384.7, accuracy: 0.0001)
    }
}
