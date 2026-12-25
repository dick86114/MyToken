import Foundation
import XCTest
@testable import RoutinUsage

final class ProviderDecodingTests: XCTestCase {
    private let decoder = JSONDecoder()

    func testFlexibleDecimal接受数字与字符串并保留无逗号口径() throws {
        XCTAssertEqual(
            try decoder.decode(FlexibleDecimal.self, from: Data("12.34".utf8)).value,
            Decimal(string: "12.34")
        )
        XCTAssertEqual(
            try decoder.decode(FlexibleDecimal.self, from: Data("\" 12.34 \"".utf8)).value,
            Decimal(string: "12.34")
        )
        XCTAssertThrowsError(try decoder.decode(FlexibleDecimal.self, from: Data("\"abc\"".utf8)))
        XCTAssertThrowsError(try decoder.decode(FlexibleDecimal.self, from: Data("true".utf8)))
    }

    func testGroupedFlexibleDecimal保留Grsai去逗号语义() throws {
        XCTAssertEqual(
            try decoder.decode(GroupedFlexibleDecimal.self, from: Data("\" 1,234.50 \"".utf8)).value,
            Decimal(string: "1234.5")
        )
        XCTAssertEqual(
            try decoder.decode(GroupedFlexibleDecimal.self, from: Data("3800".utf8)).value,
            3800
        )
        XCTAssertThrowsError(try decoder.decode(GroupedFlexibleDecimal.self, from: Data("\"$\"".utf8)))
    }

    func testFlexibleInt接受整数字符串与整数值浮点数() throws {
        XCTAssertEqual(try decoder.decode(FlexibleInt.self, from: Data("7".utf8)).value, 7)
        XCTAssertEqual(try decoder.decode(FlexibleInt.self, from: Data("\"42\"".utf8)).value, 42)
        XCTAssertEqual(try decoder.decode(FlexibleInt.self, from: Data("3.0".utf8)).value, 3)
        XCTAssertThrowsError(try decoder.decode(FlexibleInt.self, from: Data("3.5".utf8)))
        XCTAssertThrowsError(try decoder.decode(FlexibleInt.self, from: Data("\"x\"".utf8)))
    }

    func testFlexibleDate保留OpenDesign毫秒与秒时间戳分支() throws {
        let iso = try decoder.decode(
            FlexibleDate.self,
            from: Data("\" 2026-09-22T17:00:00.123Z \"".utf8)
        ).date
        XCTAssertEqual(iso?.timeIntervalSince1970 ?? -1, 1_790_096_400.123, accuracy: 1e-6)

        let milliseconds = try decoder.decode(FlexibleDate.self, from: Data("1790096400000".utf8)).date
        XCTAssertEqual(milliseconds, Date(timeIntervalSince1970: 1_790_096_400))

        let seconds = try decoder.decode(FlexibleDate.self, from: Data("1790096400".utf8)).date
        XCTAssertEqual(seconds, Date(timeIntervalSince1970: 1_790_096_400))

        let invalid = try decoder.decode(FlexibleDate.self, from: Data("\"not-a-date\"".utf8)).date
        XCTAssertNil(invalid)
    }

    func testProviderDateParsing与ISO8601DateFormatter口径一致() {
        let withFractional = ProviderDateParsing.iso8601("2026-09-22T17:00:00.123456Z")
        XCTAssertEqual(withFractional, Date(timeIntervalSince1970: 1_790_096_400.123))

        let longFraction = ProviderDateParsing.iso8601("2026-09-22T17:00:00.1236Z")
        XCTAssertEqual(longFraction?.timeIntervalSince1970 ?? -1, 1_790_096_400.123, accuracy: 1e-9)

        let plain = ProviderDateParsing.iso8601("2026-09-22T17:00:00Z")
        XCTAssertEqual(plain, Date(timeIntervalSince1970: 1_790_096_400))

        let offset = ProviderDateParsing.iso8601("2026-09-22T17:00:00+08:00")
        XCTAssertEqual(offset, Date(timeIntervalSince1970: 1_790_067_600))

        let trimmed = ProviderDateParsing.iso8601(trimming: "  2026-09-22T17:00:00Z \n")
        XCTAssertEqual(trimmed, Date(timeIntervalSince1970: 1_790_096_400))

        let leadingWhitespace = ProviderDateParsing.iso8601(" 2026-09-22T17:00:00Z")
        XCTAssertEqual(leadingWhitespace, Date(timeIntervalSince1970: 1_790_096_400))

        let offsetWithWhitespace = ProviderDateParsing.iso8601("\t2026-09-22T17:00:00.123456 +08:00\n")
        XCTAssertEqual(offsetWithWhitespace?.timeIntervalSince1970 ?? -1, 1_790_067_600.123, accuracy: 1e-6)

        let spaceBeforeZulu = ProviderDateParsing.iso8601("2026-09-22T17:00:00 Z")
        XCTAssertEqual(spaceBeforeZulu, Date(timeIntervalSince1970: 1_790_096_400))

        XCTAssertNil(ProviderDateParsing.iso8601(""))
        XCTAssertNil(ProviderDateParsing.iso8601("   "))
        XCTAssertNil(ProviderDateParsing.iso8601("2026-09-22 17:00:00"))
    }

    func testPlainISO8601保持不接受小数秒的严格口径() {
        XCTAssertEqual(
            ProviderDateParsing.plainISO8601("2026-09-22T17:00:00Z"),
            Date(timeIntervalSince1970: 1_790_096_400)
        )
        XCTAssertEqual(
            ProviderDateParsing.plainISO8601(" 2026-09-22T17:00:00Z\n"),
            Date(timeIntervalSince1970: 1_790_096_400)
        )
        XCTAssertNil(ProviderDateParsing.plainISO8601("2026-09-22T17:00:00.000Z"))
        XCTAssertNil(ProviderDateParsing.plainISO8601(""))
        XCTAssertEqual(
            ProviderDateParsing.epoch(17_900_964_000, millisecondsIfAbove: 10_000_000_000),
            Date(timeIntervalSince1970: 17_900_964)
        )
        XCTAssertEqual(
            ProviderDateParsing.epoch(1_790_096_400, millisecondsIfAbove: 10_000_000_000),
            Date(timeIntervalSince1970: 1_790_096_400)
        )
    }

    func testProviderDateParsing并发调用结果稳定() {
        let lock = NSLock()
        var failures = 0
        let samples: [(String, Double)] = [
            ("2026-09-22T17:00:00.123456Z", 1_790_096_400.123),
            ("2026-09-22T17:00:00Z", 1_790_096_400),
            ("2026-09-22T17:00:00+08:00", 1_790_067_600)
        ]
        DispatchQueue.concurrentPerform(iterations: 300) { index in
            let (raw, expected) = samples[index % samples.count]
            let actual = ProviderDateParsing.iso8601(raw)?.timeIntervalSince1970 ?? -1
            let plainOK = ProviderDateParsing.plainISO8601("2026-09-22T17:00:00Z")
                == Date(timeIntervalSince1970: 1_790_096_400)
            if abs(actual - expected) > 1e-6 || !plainOK {
                lock.lock()
                failures += 1
                lock.unlock()
            }
        }
        XCTAssertEqual(failures, 0)
    }
}
