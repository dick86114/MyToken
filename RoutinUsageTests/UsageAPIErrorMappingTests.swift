import XCTest
@testable import RoutinUsage

final class UsageAPIErrorMappingTests: XCTestCase {
    func testUsageAPIError统一映射展示错误存储错误与认证失败判定() {
        let cases: [(UsageAPIError, UsageDisplayError, UsageStoreError, Bool)] = [
            (.invalidKey, .invalidKey, .invalidKey, true),
            (.transport, .network, .network, false),
            (.invalidResponse, .invalidResponse, .invalidResponse, false),
            (.server(statusCode: 401), .invalidKey, .invalidKey, true),
            (.server(statusCode: 403), .server(statusCode: 403), .server(statusCode: 403), true),
            (.server(statusCode: 500), .server(statusCode: 500), .server(statusCode: 500), false)
        ]

        for item in cases {
            XCTAssertEqual(item.0.displayError, item.1)
            XCTAssertEqual(item.0.storeError, item.2)
            XCTAssertEqual(item.0.isAuthenticationFailure, item.3)
        }
    }
}
