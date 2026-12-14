import AppKit
import XCTest
@testable import RoutinUsage

final class MiniMaxUsageProviderTests: XCTestCase {
    func test供应商描述符与能力() {
        let descriptor = ProviderRegistry.builtInDescriptors.first { $0.id == .minimax }
        XCTAssertEqual(descriptor?.displayName, "MiniMax")
        XCTAssertEqual(descriptor?.shortCode, "MM")
        XCTAssertEqual(descriptor?.credentialSchemas[.apiKey]?.first?.id, "secret")
        XCTAssertTrue(descriptor?.capabilities.contains(.quotaWindow) == true)
        XCTAssertTrue(descriptor?.capabilities.contains(.balance) == true)
        XCTAssertEqual(ProviderID.minimax.defaultConsoleURL, "https://platform.minimax.cn")
        XCTAssertEqual(ProviderID.minimax.logoAssetName, "ProviderMiniMaxLogo")
        XCTAssertNotNil(NSImage(named: "ProviderMiniMaxLogo"))
    }

    func test注册表包含MiniMax并返回provider() {
        let provider = MiniMaxUsageProvider()
        XCTAssertEqual(provider.descriptor.id, .minimax)
        let registry = ProviderRegistry(providers: [provider])
        XCTAssertNotNil(registry.provider(for: .minimax))
    }

    func test默认模式为套餐且指标能力为双窗口() {
        let provider = MiniMaxUsageProvider()
        let configuration = KeyConfiguration(
            id: UUID(),
            name: "MiniMax",
            keySuffix: "test",
            sortOrder: 0,
            providerID: .minimax,
            credentialKind: .apiKey,
            metadata: [:]
        )
        let capabilities = provider.metricCapabilities(for: configuration)
        XCTAssertEqual(capabilities.map(\.metricID), ["five-hour", "weekly"])
        XCTAssertEqual(capabilities.first?.presentation, .progress)
        XCTAssertEqual(capabilities.first?.semantic, .usedQuota)
        XCTAssertTrue(capabilities.allSatisfy(\.isMenuBarSelectable))
    }

    func test按量模式的指标能力为余额与状态() {
        let provider = MiniMaxUsageProvider()
        let configuration = KeyConfiguration(
            id: UUID(),
            name: "MiniMax",
            keySuffix: "test",
            sortOrder: 0,
            providerID: .minimax,
            credentialKind: .apiKey,
            metadata: ["usageKind": "api", "balanceWarningThreshold": "20"]
        )
        let capabilities = provider.metricCapabilities(for: configuration)
        XCTAssertEqual(capabilities.map(\.metricID), ["balance", "availability"])
        XCTAssertEqual(capabilities.first?.defaultAbsoluteAlertThreshold, 20)
        XCTAssertEqual(capabilities.first?.presentation, .balance)
    }

    func test套餐解析带百分号字符串与毫秒重置时间() async throws {
        let body = #"""
        {"model_remains":[{"model_name":"general",
          "current_interval_used_percent":"8%","current_interval_total_percent":"100%","current_interval_status":1,
          "end_time":1767196800000,"remains_time":3600000,
          "current_weekly_used_percent":"42.5%","current_weekly_total_percent":"100%","current_weekly_status":1,
          "weekly_end_time":1767801600000,"weekly_remains_time":86400000}],
         "base_resp":{"status_code":0,"status_msg":"success"}}
        """#
        let stub = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = MiniMaxUsageProvider(session: stub.session)
        let credential = ProviderCredential(
            providerID: .minimax,
            kind: .apiKey,
            secret: "subscription-key",
            metadata: ["usageKind": "plan"]
        )
        let fetched = try await provider.fetchUsage(credential, now: .now)
        let snapshot = try XCTUnwrap(fetched)

        XCTAssertEqual(snapshot.planName, "M Plan")
        XCTAssertEqual(snapshot.kind, .periodic)
        XCTAssertNil(snapshot.subscriptionEndAt)
        let fiveHour = try XCTUnwrap(snapshot.metrics.first { $0.id == "five-hour" })
        XCTAssertEqual(fiveHour.label, "5 小时用量")
        XCTAssertEqual(fiveHour.used, 8)
        XCTAssertEqual(fiveHour.limit, 100)
        XCTAssertEqual(fiveHour.remaining, 92)
        XCTAssertEqual(fiveHour.presentation, .progress)
        XCTAssertEqual(fiveHour.semantic, .usedQuota)
        XCTAssertEqual(fiveHour.windowEnd, Date(timeIntervalSince1970: 1_767_196_800))
        XCTAssertEqual(fiveHour.healthState, .normal)

        let weekly = try XCTUnwrap(snapshot.metrics.first { $0.id == "weekly" })
        XCTAssertEqual(weekly.label, "每周用量")
        XCTAssertEqual(weekly.used, Decimal(string: "42.5"))
        XCTAssertEqual(weekly.remaining, Decimal(string: "57.5"))
        XCTAssertEqual(weekly.windowEnd, Date(timeIntervalSince1970: 1_767_801_600))
    }

    func test套餐兼容裸数字百分比并按阈值标记健康度() async throws {
        let body = #"""
        {"model_remains":[{"model_name":"general",
          "current_interval_used_percent":96,"current_interval_status":2,"end_time":1767196800000,
          "current_weekly_used_percent":81,"current_weekly_status":1,"weekly_end_time":1767801600000}],
         "base_resp":{"status_code":0,"status_msg":"success"}}
        """#
        let stub = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = MiniMaxUsageProvider(session: stub.session)
        let fetched = try await provider.fetchUsage(
                ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "subscription-key", metadata: ["usageKind": "plan"]),
                now: .now
        )
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertEqual(snapshot.metrics.first { $0.id == "five-hour" }?.used, 96)
        XCTAssertEqual(snapshot.metrics.first { $0.id == "five-hour" }?.healthState, .critical)
        XCTAssertEqual(snapshot.metrics.first { $0.id == "weekly" }?.healthState, .warning)
    }

    func test套餐状态三省略五小时窗口只保留周窗口() async throws {
        let body = #"""
        {"model_remains":[{"model_name":"general",
          "current_interval_used_percent":"0%","current_interval_status":3,"end_time":0,
          "current_weekly_used_percent":"12%","current_weekly_status":1,"weekly_end_time":1767801600000}],
         "base_resp":{"status_code":0,"status_msg":"success"}}
        """#
        let stub = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = MiniMaxUsageProvider(session: stub.session)
        let fetched = try await provider.fetchUsage(
                ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "subscription-key", metadata: ["usageKind": "plan"]),
                now: .now
        )
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertEqual(snapshot.metrics.map(\.id), ["weekly"])
        XCTAssertEqual(snapshot.metrics.first?.used, 12)
    }

    func test套餐不产生绝对额度或订阅到期() async throws {
        let body = #"""
        {"model_remains":[{"model_name":"general","current_interval_used_percent":"8%","current_interval_status":1,"end_time":1767196800000,"current_weekly_used_percent":"8%","current_weekly_status":1,"weekly_end_time":1767801600000}],"base_resp":{"status_code":0,"status_msg":"success"}}
        """#
        let stub = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = MiniMaxUsageProvider(session: stub.session)
        let fetched = try await provider.fetchUsage(
                ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "subscription-key", metadata: ["usageKind": "plan"]),
                now: .now
        )
        let snapshot = try XCTUnwrap(fetched)
        for metric in snapshot.metrics {
            XCTAssertEqual(metric.limit, 100)
            XCTAssertEqual(metric.unit, .token)
        }
        XCTAssertNil(snapshot.subscriptionStartAt)
        XCTAssertNil(snapshot.subscriptionEndAt)
        XCTAssertNil(snapshot.token)
        XCTAssertNil(snapshot.fiveHour)
    }

    func test套餐业务错误码映射为可操作错误() async {
        for (statusCode, expected) in [(1016, "unauthorized"), (1003, "permission")] {
            let body = #"{"model_remains":[],"base_resp":{"status_code":\#(statusCode),"status_msg":"error"}}"#
            let stub = URLProtocolStub.makeSession { request in
                (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
            }
            let provider = MiniMaxUsageProvider(session: stub.session)
            do {
                _ = try await provider.fetchUsage(
                    ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "subscription-key", metadata: ["usageKind": "plan"]),
                    now: .now
                )
                XCTFail("预期失败 \(statusCode)")
            } catch let error as UsageProviderError {
                switch (expected, error) {
                case ("unauthorized", .unauthorized):
                    break
                case ("permission", .providerMessage(let message)):
                    XCTAssertTrue(message.contains("订阅 Key"))
                default:
                    XCTFail("错误映射不符：\(expected) -> \(error)")
                }
            } catch {
                XCTFail("未知错误 \(error)")
            }
        }
    }

    func test按量余额映射金额币种与秒级快照时间() async throws {
        let body = #"""
        {"available_amount":"128.40","cash_balance":"100.00","voucher_balance":"28.40",
         "overdraft_limit":"50.00","owed_amount":"0.00","currency":"CNY","balance_as_of":1767196800}
        """#
        let stub = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = MiniMaxUsageProvider(session: stub.session)
        let fetched = try await provider.fetchUsage(
                ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "admin-key", metadata: ["usageKind": "api"]),
                now: .now
        )
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertEqual(snapshot.planName, "按量余额")
        XCTAssertEqual(snapshot.kind, .periodic)
        let balance = try XCTUnwrap(snapshot.metrics.first { $0.id == "balance" })
        XCTAssertEqual(balance.value, Decimal(string: "128.40"))
        XCTAssertEqual(balance.currencyCode, "CNY")
        XCTAssertEqual(balance.presentation, .balance)
        XCTAssertEqual(balance.healthState, .normal)
        XCTAssertNil(balance.windowEnd)
        XCTAssertEqual(snapshot.metrics.first { $0.id == "cashBalance" }?.value, Decimal(string: "100.00"))
        XCTAssertEqual(snapshot.metrics.first { $0.id == "voucherBalance" }?.value, Decimal(string: "28.40"))
        XCTAssertEqual(snapshot.metrics.first { $0.id == "overdraftLimit" }?.value, Decimal(string: "50.00"))
        XCTAssertEqual(snapshot.metrics.first { $0.id == "availability" }?.value, 1)
    }

    func test欠费或负可用额标记为不可用与严重() async throws {
        let body = #"""
        {"available_amount":"-12.50","cash_balance":"0","voucher_balance":"0","overdraft_limit":"0","owed_amount":"12.50","currency":"USD"}
        """#
        let stub = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = MiniMaxUsageProvider(session: stub.session)
        let fetched = try await provider.fetchUsage(
                ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "admin-key", metadata: ["usageKind": "api"]),
                now: .now
        )
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertEqual(snapshot.metrics.first { $0.id == "balance" }?.healthState, .critical)
        XCTAssertEqual(snapshot.metrics.first { $0.id == "balance" }?.currencyCode, "USD")
        XCTAssertEqual(snapshot.metrics.first { $0.id == "availability" }?.healthState, .unavailable)
        XCTAssertEqual(snapshot.statusText, "欠费或可用余额为负")
    }

    func test按量401与403Key类型不匹配映射为可操作错误() async {
        let unauthorized = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 401, httpVersion: nil, headerFields: nil)), Data())
        }
        let provider401 = MiniMaxUsageProvider(session: unauthorized.session)
        do {
            _ = try await provider401.fetchUsage(
                ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "admin-key", metadata: ["usageKind": "api"]),
                now: .now
            )
            XCTFail("预期失败")
        } catch {
            XCTAssertEqual(error as? UsageProviderError, .unauthorized)
        }

        let mismatch = URLProtocolStub.makeSession { request in
            let body = #"{"error":{"type":"invalid_request_error","code":"token_type_mismatch","message":"wrong token type"}}"#
            return (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 403, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider403 = MiniMaxUsageProvider(session: mismatch.session)
        do {
            _ = try await provider403.fetchUsage(
                ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "subscription-key", metadata: ["usageKind": "api"]),
                now: .now
            )
            XCTFail("预期失败")
        } catch let error as UsageProviderError {
            guard case .providerMessage(let message) = error else { return XCTFail("应为 providerMessage") }
            XCTAssertTrue(message.contains("Admin Key"))
            XCTAssertTrue(message.contains("订阅 Key"))
        } catch {
            XCTFail("未知错误 \(error)")
        }
    }

    func test按量429与5xx和畸形响应映射() async {
        for (statusCode, expected) in [(429, UsageProviderError.rateLimited), (503, .providerUnavailable)] {
            let stub = URLProtocolStub.makeSession { request in
                (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: statusCode, httpVersion: nil, headerFields: nil)), Data())
            }
            let provider = MiniMaxUsageProvider(session: stub.session)
            do {
                _ = try await provider.fetchUsage(
                    ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "admin-key", metadata: ["usageKind": "api"]),
                    now: .now
                )
                XCTFail("预期失败 \(statusCode)")
            } catch {
                XCTAssertEqual(error as? UsageProviderError, expected)
            }
        }

        let malformed = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data("not-json".utf8))
        }
        let provider = MiniMaxUsageProvider(session: malformed.session)
        do {
            _ = try await provider.fetchUsage(
                ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "admin-key", metadata: ["usageKind": "api"]),
                now: .now
            )
            XCTFail("预期失败")
        } catch {
            XCTAssertEqual(error as? UsageProviderError, .invalidResponse)
        }
    }

    func test空密钥或错误凭证类型被拒绝() async {
        let provider = MiniMaxUsageProvider()
        for credential in [
            ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "  ", metadata: [:]),
            ProviderCredential(providerID: .minimax, kind: .bearerAPIKey, secret: "key", metadata: [:]),
            ProviderCredential(providerID: .stepfun, kind: .apiKey, secret: "key", metadata: [:])
        ] {
            do {
                _ = try await provider.fetchUsage(credential, now: .now)
                XCTFail("预期失败")
            } catch {
                XCTAssertEqual(error as? UsageProviderError, .invalidCredential)
            }
        }
    }
}
