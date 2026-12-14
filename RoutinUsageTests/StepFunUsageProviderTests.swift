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
}
