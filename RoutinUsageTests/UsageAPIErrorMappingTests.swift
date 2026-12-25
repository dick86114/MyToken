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

    func testUsageProviderError认证失败判定与旧口径一致() {
        let cases: [(UsageProviderError, Bool)] = [
            (.invalidCredential, true),
            (.unauthorized, true),
            (.unauthorizedMessage("请更新凭证"), true),
            (.providerMessage("小米 MiMo：未登录"), true),
            (.providerMessage("登录已失效"), true),
            (.providerMessage("Unauthorized"), true),
            (.providerMessage("invalid token"), true),
            (.providerMessage("认证失败"), true),
            (.providerMessage("普通错误"), false),
            (.rateLimited, false),
            (.transport, false),
            (.timeout, false),
            (.invalidResponse, false),
            (.providerUnavailable, false)
        ]

        for (error, expected) in cases {
            XCTAssertEqual(error.isAuthenticationFailure, expected, "\(error)")
        }
    }
}
