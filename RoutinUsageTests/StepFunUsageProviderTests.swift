import XCTest
@testable import RoutinUsage

final class StepFunUsageProviderTests: XCTestCase {
    func test供应商描述符与能力() {
        let descriptor = ProviderRegistry.builtInDescriptors.first { $0.id == .stepfun }
        XCTAssertEqual(descriptor?.displayName, "阶跃星辰")
        XCTAssertEqual(descriptor?.shortCode, "STEP")
        XCTAssertEqual(descriptor?.credentialSchemas[.apiKey]?.first?.id, "secret")
        XCTAssertEqual(ProviderID.stepfun.defaultConsoleURL, "https://platform.stepfun.com")
        XCTAssertEqual(ProviderID.stepfun.logoAssetName, "ProviderStepFunLogo")
        XCTAssertNotNil(NSImage(named: "ProviderStepFunLogo"))
    }

    func test注册表包含阶跃并返回provider() {
        let provider = StepFunUsageProvider()
        XCTAssertEqual(provider.descriptor.id, .stepfun)
        let registry = ProviderRegistry(providers: [provider])
        XCTAssertNotNil(registry.provider(for: .stepfun))
    }

    func test按量余额转换为三列余额指标并读取模型() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let path = request.url?.path ?? ""
            let body = path == "/v1/models"
                ? #"{"object":"list","data":[{"id":"step-5"},{"id":"step-3.7-flash"}]}"#
                : #"{"object":"account","type":"prepaid","balance":128.40,"total_cash_balance":100.00,"total_voucher_balance":28.40}"#
            return (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = StepFunUsageProvider(session: stub.session)
        let credential = ProviderCredential(providerID: .stepfun, kind: .apiKey, secret: "sk-test", metadata: ["usageKind": "api"])

        let fetched = try await provider.fetchUsage(credential, now: .now)
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertEqual(snapshot.planName, "API 余额")
        XCTAssertEqual(snapshot.billingMode, "预付费")
        XCTAssertEqual(snapshot.allowedModels, ["step-5", "step-3.7-flash"])
        XCTAssertEqual(snapshot.metrics.first { $0.id == "balance" }?.value, Decimal(string: "128.40"))
        XCTAssertEqual(snapshot.metrics.first { $0.id == "grantedBalance" }?.value, Decimal(string: "28.40"))
        XCTAssertEqual(snapshot.metrics.first { $0.id == "toppedUpBalance" }?.value, Decimal(string: "100.00"))
        XCTAssertEqual(snapshot.metrics.first { $0.id == "availability" }?.healthState, .normal)
    }

    func test后付费账户余额为零仍为可用() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let body = #"{"object":"account","type":"postpaid","balance":0,"total_cash_balance":0,"total_voucher_balance":0}"#
            return (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = StepFunUsageProvider(session: stub.session)
        let credential = ProviderCredential(providerID: .stepfun, kind: .apiKey, secret: "sk-test", metadata: ["usageKind": "api"])
        let fetched = try await provider.fetchUsage(credential, now: .now)
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertEqual(snapshot.billingMode, "后付费")
        XCTAssertEqual(snapshot.metrics.first { $0.id == "balance" }?.healthState, .normal)
        XCTAssertEqual(snapshot.metrics.first { $0.id == "availability" }?.value, 1)
    }

    func test模型列表失败仍返回余额() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let status = request.url?.path == "/v1/models" ? 500 : 200
            let body = status == 500 ? "" : #"{"object":"account","type":"prepaid","balance":10,"total_cash_balance":10,"total_voucher_balance":0}"#
            return (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: status, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = StepFunUsageProvider(session: stub.session)
        let fetched = try await provider.fetchUsage(
            ProviderCredential(providerID: .stepfun, kind: .apiKey, secret: "sk-test", metadata: ["usageKind": "api"]),
            now: .now
        )
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertTrue(snapshot.allowedModels.isEmpty)
        XCTAssertNotNil(snapshot.metrics.first { $0.id == "balance" })
    }

    func test401映射未授权且402映射余额不足提示() async {
        for status in [401, 403] {
            let stub = URLProtocolStub.makeSession { request in
                (try! XCTUnwrap(HTTPURLResponse(url: try! XCTUnwrap(request.url), statusCode: status, httpVersion: nil, headerFields: nil)), Data())
            }
            let provider = StepFunUsageProvider(session: stub.session)
            do {
                _ = try await provider.fetchUsage(ProviderCredential(providerID: .stepfun, kind: .apiKey, secret: "sk-test", metadata: ["usageKind": "api"]), now: .now)
                XCTFail("预期失败")
            } catch {
                XCTAssertEqual(error as? UsageProviderError, .unauthorized)
            }
        }

        let stub402 = URLProtocolStub.makeSession { request in
            (try! XCTUnwrap(HTTPURLResponse(url: try! XCTUnwrap(request.url), statusCode: 402, httpVersion: nil, headerFields: nil)), Data())
        }
        let provider = StepFunUsageProvider(session: stub402.session)
        do {
            _ = try await provider.fetchUsage(ProviderCredential(providerID: .stepfun, kind: .apiKey, secret: "sk-test", metadata: ["usageKind": "api"]), now: .now)
            XCTFail("预期失败")
        } catch let error as UsageProviderError {
            guard case .providerMessage(let message) = error else { return XCTFail("应为 providerMessage") }
            XCTAssertTrue(message.contains("余额不足"))
        } catch {
            XCTFail("未知错误 \(error)")
        }
    }

    func testPlan月度额度与订阅到期() async throws {
        let body = #"""
        {"schema_version":1,"observed_at_ms":1767196800000,"scope":"personal_account",
         "account":{"id":"1"},
         "plan":{"state":"known","family":"token","name":"Token-Plus-月付-官方原价","subscription":{"id":"42","expires_at_ms":1769875200000}},
         "quota":{"state":"known","allowed":true,"reason":null,"windows":[],
           "credit_buckets":[{"type":"subscription","total":"1600000000","remaining":"983000000","used_percent":38.5625,"resets_at_ms":null,"expires_at_ms":1769875200000}]}}
        """#
        let stub = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = StepFunUsageProvider(session: stub.session)
        let fetched = try await provider.fetchUsage(
            ProviderCredential(providerID: .stepfun, kind: .apiKey, secret: "sk-test", metadata: ["usageKind": "plan"]),
            now: Date(timeIntervalSince1970: 1_767_196_800)
        )
        let snapshot = try XCTUnwrap(fetched)

        XCTAssertEqual(snapshot.planName, "Token-Plus-月付-官方原价")
        XCTAssertEqual(snapshot.billingMode, "月付")
        XCTAssertEqual(snapshot.subscriptionId, "42")
        XCTAssertEqual(snapshot.subscriptionEndAt, Date(timeIntervalSince1970: 1_769_875_200))
        let total = try XCTUnwrap(snapshot.metrics.first { $0.id == "plan-total" })
        XCTAssertEqual(total.limit, Decimal(string: "1600000000"))
        XCTAssertEqual(total.remaining, Decimal(string: "983000000"))
        XCTAssertEqual(total.used, Decimal(string: "617000000"))
        XCTAssertEqual(total.presentation, .progress)
        XCTAssertEqual(total.semantic, .usedQuota)
        XCTAssertEqual(total.windowEnd, Date(timeIntervalSince1970: 1_769_875_200))
        XCTAssertEqual(total.healthState, .normal)
    }

    func testPlan加油包单独成条并按到期排序() async throws {
        let body = #"""
        {"plan":{"state":"known","name":"Token-Pro-季付","subscription":{"id":"7","expires_at_ms":1775000000000}},
         "quota":{"allowed":true,"reason":null,"windows":[],
           "credit_buckets":[
             {"type":"bonus","total":"1600000000","remaining":"900000000","used_percent":43.75,"resets_at_ms":null,"expires_at_ms":1767000000000},
             {"type":"subscription","total":"8000000000","remaining":"2960000000","used_percent":63,"resets_at_ms":null,"expires_at_ms":1769875200000}
           ]}}
        """#
        let stub = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = StepFunUsageProvider(session: stub.session)
        let fetched = try await provider.fetchUsage(
            ProviderCredential(providerID: .stepfun, kind: .apiKey, secret: "sk-test", metadata: ["usageKind": "plan"]),
            now: .now
        )
        let snapshot = try XCTUnwrap(fetched)
        let progress = snapshot.metrics.filter { $0.presentation == .progress }
        XCTAssertEqual(progress.map(\.id), ["bonus-bonus", "plan-total"])
        XCTAssertEqual(progress.first?.label, "加油包额度")
    }

    func test未订阅Plan时给出切换提示() async {
        let body = #"{"plan":{"state":"none"},"quota":{"state":"unknown","allowed":false,"reason":"no_plan","windows":[],"credit_buckets":[]}}"#
        let stub = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = StepFunUsageProvider(session: stub.session)
        do {
            _ = try await provider.fetchUsage(ProviderCredential(providerID: .stepfun, kind: .apiKey, secret: "sk-test", metadata: ["usageKind": "plan"]), now: .now)
            XCTFail("预期提示")
        } catch let error as UsageProviderError {
            guard case .providerMessage(let message) = error else { return XCTFail("应为 providerMessage") }
            XCTAssertTrue(message.contains("未订阅 Step Plan"))
            XCTAssertTrue(message.contains("按量"))
        } catch { XCTFail("未知错误 \(error)") }
    }

    func testPlan不允许调用时保留快照与原因() async throws {
        let body = #"{"plan":{"state":"known","name":"Token-Plus-月付","subscription":{"id":"1","expires_at_ms":1769875200000}},"quota":{"allowed":false,"reason":"credit_exhausted","windows":[],"credit_buckets":[{"type":"subscription","total":"1600000000","remaining":"0","used_percent":100,"resets_at_ms":null,"expires_at_ms":1769875200000}]}}"#
        let stub = URLProtocolStub.makeSession { request in
            (try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)), Data(body.utf8))
        }
        let provider = StepFunUsageProvider(session: stub.session)
        let fetched = try await provider.fetchUsage(
            ProviderCredential(providerID: .stepfun, kind: .apiKey, secret: "sk-test", metadata: ["usageKind": "plan"]),
            now: .now
        )
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertEqual(snapshot.statusText, "credit_exhausted")
        XCTAssertEqual(snapshot.metrics.first { $0.id == "plan-status" }?.value, 0)
        XCTAssertEqual(snapshot.metrics.first { $0.id == "plan-total" }?.healthState, .critical)
    }
}
