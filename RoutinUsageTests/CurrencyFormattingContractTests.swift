import Foundation
import XCTest
@testable import RoutinUsage

final class CurrencyFormattingContractTests: XCTestCase {
    private struct Contract: Decodable {
        struct Symbols {}
        struct UnknownCurrency: Decodable {
            let examples: [String: String]
        }
        struct UnitDedup: Decodable {
            struct Case: Decodable {
                let context: String
                let code: String
                let includesUnit: Bool
            }
            let cases: [Case]
        }
        struct Vector: Decodable {
            let input: String?
            let trimmed: String
            let normalized: String
            let unknown: Bool
            let kind: String
            let symbol: String?
        }
        let symbols: [String: String]
        let unknownCurrency: UnknownCurrency
        let unitDeduplication: UnitDedup
        let currencyVectors: [Vector]
    }

    func test共享数字格式化器并发调用保持输出一致() {
        let decimal = Decimal(string: "1234.567")!
        let lock = NSLock()
        var failures = 0
        DispatchQueue.concurrentPerform(iterations: 240) { index in
            let actual: String
            let expected: String
            switch index % 4 {
            case 0:
                actual = CurrencyFormatting.currencyText(decimal, symbol: "¥")
                expected = "¥1234.57"
            case 1:
                actual = CurrencyFormatting.currencyText(Decimal(string: "12.36"), currencyCode: "CNY")
                expected = "¥12.36"
            case 2:
                actual = CurrencyFormatting.currencyText(Decimal(3800), currencyCode: "积分")
                expected = "3.8k"
            default:
                actual = CurrencyFormatting.decimalText(Decimal(string: "9.96")!, scale: 1)
                expected = "10"
            }
            if actual != expected {
                lock.lock()
                failures += 1
                lock.unlock()
            }
        }
        XCTAssertEqual(failures, 0)
    }

    private func loadContract() throws -> Contract {
        let bundle = Bundle(for: Self.self)
        let url = try XCTUnwrap(
            bundle.url(forResource: "currency-format-v1", withExtension: "json"),
            "缺少 currency-format-v1.json 测试资源"
        )
        return try JSONDecoder().decode(Contract.self, from: Data(contentsOf: url))
    }

    func test已知币种表与量词T档与共享契约一致() throws {
        let contract = try loadContract()

        XCTAssertEqual(CurrencyFormatting.contractSymbols, contract.symbols)
        XCTAssertEqual(CurrencyFormatting.contractUnsymbolizedCodes, ["单位"])

        for vector in contract.currencyVectors {
            let input = vector.input
            XCTAssertEqual(
                CurrencyFormatting.isUnknownCurrencyCode(input ?? ""),
                vector.unknown,
                "unknown mismatch for \(String(describing: input))"
            )
            guard let input, !input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                continue
            }
            switch vector.kind {
            case "known-symbol":
                XCTAssertEqual(CurrencyFormatting.currencySymbol(for: input), vector.symbol, input)
            case "known-code-prefix":
                XCTAssertEqual(CurrencyFormatting.currencySymbol(for: input), vector.normalized + " ", input)
            default:
                break
            }
        }

        XCTAssertFalse(CurrencyFormatting.isUnknownCurrencyCode("GBP"))
        XCTAssertFalse(CurrencyFormatting.isUnknownCurrencyCode("£"))
        XCTAssertFalse(CurrencyFormatting.isUnknownCurrencyCode("JPY"))
        XCTAssertFalse(CurrencyFormatting.isUnknownCurrencyCode("HKD"))
        XCTAssertFalse(CurrencyFormatting.isUnknownCurrencyCode("hkd"))
        XCTAssertFalse(CurrencyFormatting.isUnknownCurrencyCode("AUD"))
        XCTAssertFalse(CurrencyFormatting.isUnknownCurrencyCode("单位"))
        XCTAssertTrue(CurrencyFormatting.isUnknownCurrencyCode("积分"))

        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "12.36"), currencyCode: "GBP"), "£12.36")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "12.36"), currencyCode: "£"), "£12.36")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "1200"), currencyCode: "JPY"), "JP¥1200.00")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "12.3"), currencyCode: "hkd"), "HK$12.30")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "12.36"), currencyCode: "￥"), "¥12.36")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "12.36"), currencyCode: "人民币"), "¥12.36")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "12.36"), currencyCode: "元"), "¥12.36")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "12.36"), currencyCode: "US$"), "$12.36")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "12.36"), currencyCode: "us$"), "$12.36")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "100"), currencyCode: "AUD"), "AUD 100.00")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "3800"), currencyCode: "单位"), "单位 3800.00")
    }

    func test未知单位紧凑格式边界与共享契约一致() throws {
        let contract = try loadContract()
        for (input, expected) in contract.unknownCurrency.examples.sorted(by: { $0.key < $1.key }) {
            let value = try XCTUnwrap(Decimal(string: input), input)
            XCTAssertEqual(
                CurrencyFormatting.currencyText(value, currencyCode: "积分"),
                expected,
                "compact(\(input))"
            )
        }
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "-0.001"), currencyCode: "积分"), "0")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "999950000000"), currencyCode: "积分"), "1T")
        XCTAssertEqual(CurrencyFormatting.currencyText(Decimal(string: "1000000000000"), currencyCode: "积分"), "1T")
    }

    func test单位去重规则与共享契约一致() throws {
        let contract = try loadContract()
        for item in contract.unitDeduplication.cases {
            XCTAssertEqual(
                CurrencyFormatting.contextIncludesUnit(item.context, code: item.code),
                item.includesUnit,
                "\(item.context) / \(item.code)"
            )
        }
        XCTAssertEqual(
            CurrencyFormatting.currencyTextWithUnit(
                Decimal(3800),
                currencyCode: "积分",
                context: " 剩余积分 "
            ),
            "3.8k"
        )
        XCTAssertEqual(
            CurrencyFormatting.currencyTextWithUnit(
                Decimal(3800),
                currencyCode: "分",
                context: "本 Key 剩余积分"
            ),
            "3.8k 分"
        )
        XCTAssertEqual(
            CurrencyFormatting.exactCurrencyText(
                Decimal(1234),
                currencyCode: "HKD",
                context: "  hkd 余额  "
            ),
            "HK$1234.00"
        )
    }
}
