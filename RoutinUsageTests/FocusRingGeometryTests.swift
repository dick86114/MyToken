import XCTest
@testable import RoutinUsage

final class FocusRingGeometryTests: XCTestCase {
    func test未点亮轨道覆盖剩余格子到最后一个结束角() {
        XCTAssertEqual(FocusRingGeometry.segmentStartAngle(0), 137.2, accuracy: 0.0001)
        XCTAssertEqual(FocusRingGeometry.segmentStartAngle(8), 317.2, accuracy: 0.0001)
        XCTAssertEqual(FocusRingGeometry.unlitTrackEndAngle, 402.8, accuracy: 0.0001)
        XCTAssertEqual(FocusRingGeometry.unlitTrackSweep(litSegments: 0), 265.6, accuracy: 0.0001)
        XCTAssertEqual(FocusRingGeometry.unlitTrackSweep(litSegments: 8), 85.6, accuracy: 0.0001)
        XCTAssertEqual(FocusRingGeometry.unlitTrackSweep(litSegments: 11), 18.1, accuracy: 0.0001)
        XCTAssertEqual(FocusRingGeometry.unlitTrackSweep(litSegments: 12), 0, accuracy: 0.0001)
    }

    func test未点亮轨道总是收在最后一个格子的结束角() {
        for lit in 0..<FocusRingGeometry.segmentCount {
            let start = FocusRingGeometry.segmentStartAngle(lit)
            let sweep = FocusRingGeometry.unlitTrackSweep(litSegments: lit)
            XCTAssertEqual(start + sweep, FocusRingGeometry.unlitTrackEndAngle, accuracy: 0.0001)
        }
    }
}
