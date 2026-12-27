import Foundation
import XCTest
@testable import RoutinUsage

final class GrsaiUsageProviderTests: XCTestCase {
    private struct StubRequest {
        let method: String
        let path: String
        let queryItems: [URLQueryItem]
        let headers: [String: String]
        let body: Data?
        let timeoutInterval: TimeInterval
    }

    private final class RequestLog: @unchecked Sendable {
        private let lock = NSLock()
        private var requests: [StubRequest] = []

        func append(_ request: StubRequest) {
            lock.lock()
            requests.append(request)
            lock.unlock()
        }

        func snapshot() -> [StubRequest] {
            lock.lock()
            defer { lock.unlock() }
            return requests
        }
    }

    private struct ProviderStub {
        let provider: GrsaiUsageProvider
        let registration: URLProtocolStub.Registration
        let log: RequestLog
    }

    private func makeStub(
        handler: @escaping @Sendable (URLRequest) throws -> (Int, [String: String], Data)
    ) -> ProviderStub {
        let log = RequestLog()
        let (session, registration) = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let components = URLComponents(url: url, resolvingAgainstBaseURL: false)
            var headers: [String: String] = [:]
            for (key, value) in request.allHTTPHeaderFields ?? [:] {
                headers[key.lowercased()] = value
            }
            log.append(StubRequest(
                method: request.httpMethod ?? "GET",
                path: url.path,
                queryItems: components?.queryItems ?? [],
                headers: headers,
                body: request.httpBody,
                timeoutInterval: request.timeoutInterval
            ))
            let (status, responseHeaders, data) = try handler(request)
            var headerFields = ["Content-Type": "application/json"]
            for (key, value) in responseHeaders {
                headerFields[key] = value
            }
            let response = try XCTUnwrap(HTTPURLResponse(
                url: url,
                statusCode: status,
                httpVersion: nil,
                headerFields: headerFields
            ))
            return (response, data)
        }
        return ProviderStub(
            provider: GrsaiUsageProvider(session: session),
            registration: registration,
            log: log
        )
    }

    private func credential(
        secret: String = "sk-test-grsai",
        metadata: [String: String] = [:]
    ) -> ProviderCredential {
        ProviderCredential(
            providerID: .grsai,
            kind: .apiKey,
            secret: secret,
            metadata: metadata
        )
    }

    // MARK: - Parsing and metrics

    func test类型0Key仅输出账户剩余积分并正确编码查询与请求体() async throws {
        let secret = "sk-test+key/with&special=1"
        let stub = makeStub { request in
            switch request.url?.path {
            case "/client/common/getCredits":
                return (200, [:], Data(#"{"code":"0","data":{"credits":"3800"},"msg":"success"}"#.utf8))
            case "/client/openapi/getAPIKeyCredits":
                let body = try XCTUnwrap(request.httpBody)
                let payload = try XCTUnwrap(JSONSerialization.jsonObject(with: body) as? [String: String])
                XCTAssertEqual(payload["apiKey"], secret)
                return (200, [:], Data(#"{"code":"0","data":{"createTime":"1797860256","credits":"0","expireTime":"0","type":"0"},"msg":"success"}"#.utf8))
            default:
                throw NSError(domain: "unexpected", code: 1)
            }
        }
        _ = stub.registration

        let fetched = try await stub.provider.fetchUsage(credential(secret: secret), now: .now)
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertEqual(snapshot.providerID, .grsai)
        XCTAssertEqual(snapshot.planName, "Grsai")
        XCTAssertTrue(snapshot.allowedModels.isEmpty)
        XCTAssertNil(snapshot.statusText)
        XCTAssertEqual(snapshot.metrics.map(\.id), ["balance"])
        let balance = snapshot.metrics[0]
        XCTAssertEqual(balance.label, "剩余积分")
        XCTAssertEqual(balance.presentation, .balance)
        XCTAssertEqual(balance.semantic, .balance)
        XCTAssertEqual(balance.value, Decimal(3800))
        XCTAssertEqual(balance.currencyCode, "积分")
        XCTAssertEqual(balance.healthState, .normal)
        XCTAssertNil(balance.limit)
        XCTAssertNil(balance.used)

        let requests = stub.log.snapshot()
        XCTAssertEqual(requests.count, 2)
        XCTAssertEqual(requests[0].method, "GET")
        XCTAssertEqual(requests[0].path, "/client/common/getCredits")
        XCTAssertEqual(requests[0].queryItems.first { $0.name == "apikey" }?.value, secret)
        XCTAssertEqual(requests[0].headers["accept"], "application/json")
        XCTAssertEqual(requests[0].timeoutInterval, 15, accuracy: 0.1)
        XCTAssertEqual(requests[1].method, "POST")
        XCTAssertEqual(requests[1].path, "/client/openapi/getAPIKeyCredits")
        XCTAssertEqual(requests[1].headers["accept"], "application/json")
        XCTAssertEqual(requests[1].headers["content-type"], "application/json")
        XCTAssertEqual(requests[1].timeoutInterval, 15, accuracy: 0.1)
    }

    func test类型1限额Key附带本Key剩余积分指标() async throws {
        let stub = makeStub { request in
            switch request.url?.path {
            case "/client/common/getCredits":
                return (200, [:], Data(#"{"code":0,"data":{"credits":50000},"msg":"success"}"#.utf8))
            case "/client/openapi/getAPIKeyCredits":
                return (200, [:], Data(#"{"code":0,"data":{"createTime":1797860256,"credits":1200,"expireTime":1799999999,"type":1},"msg":"success"}"#.utf8))
            default:
                throw NSError(domain: "unexpected", code: 1)
            }
        }
        _ = stub.registration

        let fetched = try await stub.provider.fetchUsage(credential(), now: .now)
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertEqual(snapshot.metrics.map(\.id), ["balance", "key-remaining"])
        let keyRemaining = snapshot.metrics[1]
        XCTAssertEqual(keyRemaining.label, "本 Key 剩余积分")
        XCTAssertEqual(keyRemaining.presentation, .value)
        XCTAssertEqual(keyRemaining.semantic, .value)
        XCTAssertEqual(keyRemaining.value, Decimal(1200))
        XCTAssertEqual(keyRemaining.currencyCode, "积分")
        XCTAssertEqual(keyRemaining.healthState, .normal)
        XCTAssertNil(keyRemaining.limit)
        XCTAssertNil(keyRemaining.used)
    }

    func test健康度覆盖零积分临界阈值告警和限额Key耗尽() async throws {
        func fetch(credits: Int, keyType: Int, keyCredits: Int, threshold: String? = nil) async throws -> UsageSnapshot {
            let stub = makeStub { request in
                switch request.url?.path {
                case "/client/common/getCredits":
                    return (200, [:], Data(#"{"code":0,"data":{"credits":\#(credits)},"msg":"success"}"#.utf8))
                case "/client/openapi/getAPIKeyCredits":
                    return (200, [:], Data(#"{"code":0,"data":{"type":\#(keyType),"credits":\#(keyCredits)},"msg":"success"}"#.utf8))
                default:
                    throw NSError(domain: "unexpected", code: 1)
                }
            }
            _ = stub.registration
            let metadata = threshold.map { ["balanceWarningThreshold": $0] } ?? [:]
            let fetched = try await stub.provider.fetchUsage(credential(metadata: metadata), now: .now)
            return try XCTUnwrap(fetched)
        }

        let zeroAccount = try await fetch(credits: 0, keyType: 0, keyCredits: 0)
        XCTAssertEqual(zeroAccount.metrics[0].healthState, .critical)

        let exhaustedKey = try await fetch(credits: 50000, keyType: 1, keyCredits: 0)
        XCTAssertEqual(exhaustedKey.metrics[0].healthState, .normal)
        XCTAssertEqual(exhaustedKey.metrics[1].healthState, .critical)

        let accountWarning = try await fetch(credits: 3800, keyType: 0, keyCredits: 0, threshold: "5000")
        XCTAssertEqual(accountWarning.metrics[0].healthState, .warning)

        let keyWarning = try await fetch(credits: 6000, keyType: 1, keyCredits: 1200, threshold: "5000")
        XCTAssertEqual(keyWarning.metrics[0].healthState, .normal)
        XCTAssertEqual(keyWarning.metrics[1].healthState, .warning)

        let atThreshold = try await fetch(credits: 5000, keyType: 0, keyCredits: 0, threshold: "5000")
        XCTAssertEqual(atThreshold.metrics[0].healthState, .normal)
    }

    // MARK: - Errors

    func test无效Key业务信封映射为未授权且不泄露密钥() async {
        for message in ["apikey not found", "apikey不存在", "APIKEY NOT FOUND"] {
            let secret = "sk-very-secret-grsai"
            let stub = makeStub { _ in
                (200, [:], Data(#"{"code":-1,"data":null,"msg":"\#(message)"}"#.utf8))
            }
            _ = stub.registration
            do {
                _ = try await stub.provider.fetchUsage(credential(secret: secret), now: .now)
                XCTFail("预期认证失败")
            } catch let error as UsageProviderError {
                switch error {
                case .unauthorized, .unauthorizedMessage:
                    break
                default:
                    XCTFail("error = \(error)")
                }
                XCTAssertTrue(error.localizedDescription.contains("API Key"))
                XCTAssertFalse(error.localizedDescription.contains(secret))
            } catch {
                XCTFail("unexpected error \(error)")
            }
        }
    }

    func test其它业务错误映射为供应商文案并截断且脱敏() async {
        let secret = "sk-very-secret-grsai"
        let longPrefix = String(repeating: "超长错误信息", count: 80)
        let stub = makeStub { _ in
            (200, [:], Data(#"{"code":5001,"data":null,"msg":"\#(longPrefix) \#(secret)"}"#.utf8))
        }
        _ = stub.registration
        do {
            _ = try await stub.provider.fetchUsage(credential(secret: secret), now: .now)
            XCTFail("预期失败")
        } catch let error as UsageProviderError {
            guard case let .providerMessage(message) = error else {
                XCTFail("error = \(error)")
                return
            }
            XCTAssertTrue(message.hasPrefix("Grsai："))
            XCTAssertTrue(message.hasSuffix("…"))
            XCTAssertFalse(message.contains(secret))
            XCTAssertLessThanOrEqual(message.count, 220)
        } catch {
            XCTFail("unexpected error \(error)")
        }
    }

    func testHTTP状态与非法响应映射() async {
        let statusCases: [(Int, UsageProviderError)] = [
            (401, .unauthorizedMessage(GrsaiUsageProvider.unauthorizedMessage)),
            (403, .unauthorizedMessage(GrsaiUsageProvider.unauthorizedMessage)),
            (429, .rateLimited),
            (500, .providerUnavailable),
            (503, .providerUnavailable)
        ]
        for (status, expected) in statusCases {
            let stub = makeStub { _ in (status, [:], Data("{}".utf8)) }
            _ = stub.registration
            do {
                _ = try await stub.provider.fetchUsage(credential(), now: .now)
                XCTFail("HTTP \(status) 预期失败")
            } catch let error as UsageProviderError {
                XCTAssertEqual(error, expected, "HTTP \(status)")
            } catch {
                XCTFail("unexpected error \(error)")
            }
        }

        let invalidBodies = [
            #"{"code":0,"data":null,"msg":"success"}"#,
            #"{"code":0,"msg":"success"}"#,
            #"{"code":0,"data":{},"msg":"success"}"#,
            #"{"code":0,"data":{"credits":"abc"},"msg":"success"}"#,
            #"not-json-body"#,
            #""string""#
        ]
        for body in invalidBodies {
            let stub = makeStub { _ in (200, [:], Data(body.utf8)) }
            _ = stub.registration
            do {
                _ = try await stub.provider.fetchUsage(credential(), now: .now)
                XCTFail("body \(body) 预期失败")
            } catch let error as UsageProviderError {
                XCTAssertEqual(error, .invalidResponse, body)
            } catch {
                XCTFail("unexpected error \(error)")
            }
        }
    }

    func test辅助接口非认证失败降级为仅余额而无效Key仍未授权() async throws {
        let failures: [(Int, String)] = [
            (500, "{}"),
            (200, #"{"code":5001,"data":null,"msg":"temporary failure"}"#),
            (200, "not-json"),
            (200, #"{"code":0,"data":{"type":1},"msg":"success"}"#)
        ]
        for (status, body) in failures {
            let stub = makeStub { request in
                switch request.url?.path {
                case "/client/common/getCredits":
                    return (200, [:], Data(#"{"code":0,"data":{"credits":3800},"msg":"success"}"#.utf8))
                case "/client/openapi/getAPIKeyCredits":
                    return (status, [:], Data(body.utf8))
                default:
                    throw NSError(domain: "unexpected", code: 1)
                }
            }
            _ = stub.registration
            let fetched = try await stub.provider.fetchUsage(credential(), now: .now)
            let snapshot = try XCTUnwrap(fetched)
            XCTAssertEqual(snapshot.metrics.map(\.id), ["balance"], "\(status) \(body)")
            XCTAssertEqual(snapshot.metrics[0].healthState, .normal)
        }

        let unauthorizedStub = makeStub { request in
            switch request.url?.path {
            case "/client/common/getCredits":
                return (200, [:], Data(#"{"code":0,"data":{"credits":3800},"msg":"success"}"#.utf8))
            case "/client/openapi/getAPIKeyCredits":
                return (200, [:], Data(#"{"code":-1,"data":null,"msg":"apikey不存在"}"#.utf8))
            default:
                throw NSError(domain: "unexpected", code: 1)
            }
        }
        _ = unauthorizedStub.registration
        do {
            _ = try await unauthorizedStub.provider.fetchUsage(credential(), now: .now)
            XCTFail("预期认证失败")
        } catch let error as UsageProviderError {
            XCTAssertEqual(error, .unauthorizedMessage(GrsaiUsageProvider.unauthorizedMessage))
        }
    }

    func test凭证校验元数据与不强制Key前缀() async throws {
        let stub = makeStub { request in
            switch request.url?.path {
            case "/client/common/getCredits":
                return (200, [:], Data(#"{"code":0,"data":{"credits":10},"msg":"success"}"#.utf8))
            case "/client/openapi/getAPIKeyCredits":
                return (200, [:], Data(#"{"code":0,"data":{"type":0,"credits":0},"msg":"success"}"#.utf8))
            default:
                throw NSError(domain: "unexpected", code: 1)
            }
        }
        _ = stub.registration
        let snapshot = try await stub.provider.fetchUsage(credential(secret: "plain-grsai-key"), now: .now)
        XCTAssertEqual(snapshot?.metrics.count, 1)

        let rejected: [ProviderCredential] = [
            credential(secret: "  "),
            ProviderCredential(providerID: .grsai, kind: .bearerAPIKey, secret: "sk-test"),
            ProviderCredential(providerID: .deepseek, kind: .apiKey, secret: "sk-test")
        ]
        for credential in rejected {
            do {
                _ = try await stub.provider.fetchUsage(credential, now: .now)
                XCTFail("预期拒绝 \(credential)")
            } catch let error as UsageProviderError {
                XCTAssertEqual(error, .invalidCredential)
            }
        }

        let capabilities = stub.provider.metricCapabilities(for: KeyConfiguration(
            id: UUID(),
            name: "Grsai",
            keySuffix: "test",
            sortOrder: 0,
            providerID: .grsai,
            credentialKind: .apiKey,
            metadata: ["balanceWarningThreshold": "5000"]
        ))
        XCTAssertEqual(capabilities.map(\.metricID), ["balance", "key-remaining"])
        XCTAssertEqual(capabilities[0].defaultAbsoluteAlertThreshold, Decimal(5000))
        XCTAssertFalse(capabilities[1].isMenuBarSelectable)

        let validated = try CredentialEditorValidation.validate(
            providerID: .grsai,
            name: "Grsai",
            apiKey: "plain-grsai-key",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "5000"
        )
        XCTAssertEqual(validated.providerID, .grsai)
        XCTAssertEqual(validated.credentialKind, .apiKey)
        XCTAssertEqual(validated.secret, "plain-grsai-key")
        XCTAssertEqual(validated.metadata["balanceWarningThreshold"], "5000")
        XCTAssertTrue(CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .grsai))
    }

    func test未知币种积分按紧凑格式展示且不换算汇率() {
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(3800), currencyCode: "积分"),
            "3.8k"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(30_301_762), currencyCode: "积分"),
            "30.3M"
        )
        XCTAssertEqual(
            UsageFormatter.currencyTextWithUnit(Decimal(3800), currencyCode: "积分"),
            "3.8k 积分"
        )
        XCTAssertEqual(
            UsageFormatter.exactCurrencyText(Decimal(30_301_762), currencyCode: "积分"),
            "30,301,762 积分"
        )
        XCTAssertEqual(
            UsageFormatter.exactCurrencyText(Decimal(3800), currencyCode: "积分", context: "剩余积分"),
            "3,800"
        )
        XCTAssertEqual(
            UsageFormatter.currencyText(Decimal(string: "12.36"), currencyCode: "CNY"),
            "¥12.36"
        )
    }

    func test简洁极简卡只显示账户剩余积分且不把本Key剩余积分当主视觉() {
        let balance = NormalizedUsageMetric(
            id: "balance",
            label: "剩余积分",
            value: Decimal(3800),
            unit: .currency,
            presentation: .balance,
            semantic: .balance,
            currencyCode: "积分",
            healthState: .normal
        )
        let keyRemaining = NormalizedUsageMetric(
            id: "key-remaining",
            label: "本 Key 剩余积分",
            value: Decimal(1200),
            unit: .currency,
            presentation: .value,
            semantic: .value,
            currencyCode: "积分",
            healthState: .normal
        )

        XCTAssertEqual(
            UsageCardDensityPolicy.compactSpec(providerID: .grsai, metadata: [:]).metricIDs,
            ["balance"]
        )
        let ordered = UsageCardDensityPolicy.orderedMetrics(
            providerID: .grsai,
            metadata: [:],
            metrics: [balance, keyRemaining]
        )
        XCTAssertEqual(ordered.map(\.id), ["balance"])
        XCTAssertEqual(CompactUsageCardPresentation.arrangement(for: ordered), .balance)

        let content = MinimalUsageCardPresentation.content(
            providerID: .grsai,
            metadata: [:],
            metrics: [balance, keyRemaining],
            now: Date(timeIntervalSince1970: 100)
        )
        guard case let .balance(model) = content else {
            XCTFail("极简卡应进入余额模式")
            return
        }
        XCTAssertEqual(model.amountText, "3.8k 积分")
        XCTAssertTrue(model.amountText.contains("积分"))
        XCTAssertEqual(model.exactAmountText, "3,800 积分")
        XCTAssertNil(model.compositionText)
        XCTAssertEqual(
            MinimalUsageCardPresentation.accessibilityLabel(
                displayName: "Grsai",
                hasSnapshot: true,
                content: content
            ),
            "Grsai，余额 3,800 积分"
        )

        let configuration = KeyConfiguration(
            id: UUID(),
            name: "Grsai",
            keySuffix: "test",
            sortOrder: 0,
            providerID: .grsai,
            credentialKind: .apiKey,
            metadata: [:]
        )
        let snapshot = UsageSnapshot(
            planName: "Grsai",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 100),
            providerID: .grsai,
            credentialID: configuration.id,
            metrics: [balance, keyRemaining]
        )
        XCTAssertEqual(
            UsageRowPresentation.accountDescription(
                configuration: configuration,
                snapshot: snapshot
            ),
            "Grsai · 积分"
        )
    }

    // MARK: - Shared fixture

    func test共享夹具用例与macOS适配器输出一致() async throws {
        let fixtureURL = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("docker/backend/testdata/provider-responses/grsai.json")
        let data = try Data(contentsOf: fixtureURL)
        let root = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(root["providerId"] as? String, "grsai")
        let cases = try XCTUnwrap(root["cases"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)

        for testCase in cases {
            let name = try XCTUnwrap(testCase["name"] as? String)
            let credentialObject = try XCTUnwrap(testCase["credential"] as? [String: Any])
            let secret = try XCTUnwrap(credentialObject["secret"] as? String)
            let rawMetadata = credentialObject["metadata"] as? [String: String] ?? [:]
            let responses = try XCTUnwrap(testCase["responses"] as? [[String: Any]])
            let expectedError = testCase["expectedError"] as? [String: Any]
            let expected = testCase["expected"] as? [String: Any]

            let stub = try makeFixtureStub(responses: responses)
            _ = stub.registration
            let providerCredential = credential(secret: secret, metadata: rawMetadata)

            if let expectedError {
                let kind = try XCTUnwrap(expectedError["kind"] as? String)
                do {
                    _ = try await stub.provider.fetchUsage(providerCredential, now: .now)
                    XCTFail("\(name): 预期失败")
                } catch let error as UsageProviderError {
                    switch kind {
                    case "unauthorized":
                        switch error {
                        case .unauthorized, .unauthorizedMessage:
                            break
                        default:
                            XCTFail("\(name): error = \(error)")
                        }
                    case "provider_message":
                        guard case let .providerMessage(message) = error else {
                            XCTFail("\(name): error = \(error)")
                            return
                        }
                        if let needle = expectedError["messageContains"] as? String {
                            XCTAssertTrue(message.contains(needle), "\(name): \(message)")
                        }
                    case "rate_limited":
                        XCTAssertEqual(error, .rateLimited, name)
                    case "provider_unavailable":
                        XCTAssertEqual(error, .providerUnavailable, name)
                    case "invalid_response":
                        XCTAssertEqual(error, .invalidResponse, name)
                    default:
                        XCTFail("\(name): unknown expectedError kind \(kind)")
                    }
                    if let needle = expectedError["messageContains"] as? String,
                       kind == "unauthorized" {
                        XCTAssertTrue(error.localizedDescription.contains(needle), "\(name): \(error)")
                    }
                    XCTAssertFalse(error.localizedDescription.contains(secret), "\(name): leaked secret")
                } catch {
                    XCTFail("\(name): unexpected error \(error)")
                }
            } else {
                let expectedSnapshot = try XCTUnwrap(expected, "\(name): missing expected")
                let fetched = try await stub.provider.fetchUsage(providerCredential, now: .now)
                let snapshot = try XCTUnwrap(fetched)
                XCTAssertEqual(snapshot.planName, expectedSnapshot["planName"] as? String, name)
                XCTAssertEqual(snapshot.statusText ?? "", expectedSnapshot["statusText"] as? String ?? "", name)
                XCTAssertEqual(snapshot.allowedModels, expectedSnapshot["allowedModels"] as? [String] ?? [], name)
                let expectedMetrics = try XCTUnwrap(expectedSnapshot["metrics"] as? [[String: Any]])
                XCTAssertEqual(snapshot.metrics.count, expectedMetrics.count, name)
                for (index, expectedMetric) in expectedMetrics.enumerated() {
                    let metric = snapshot.metrics[index]
                    XCTAssertEqual(metric.id, expectedMetric["id"] as? String, name)
                    XCTAssertEqual(metric.label, expectedMetric["label"] as? String, name)
                    XCTAssertEqual(metric.semantic.rawValue, expectedMetric["semantic"] as? String, name)
                    XCTAssertEqual(metric.currencyCode, expectedMetric["currency"] as? String, name)
                    if let balanceValue = expectedMetric["balanceValue"] as? NSNumber {
                        XCTAssertEqual(metric.value, Decimal(string: balanceValue.stringValue), "\(name): \(metric.id)")
                    } else if let value = expectedMetric["value"] as? NSNumber {
                        XCTAssertEqual(metric.value, Decimal(string: value.stringValue), "\(name): \(metric.id)")
                    } else {
                        XCTAssertNil(metric.value, "\(name): \(metric.id)")
                    }
                    XCTAssertNil(metric.windowEnd, name)
                    XCTAssertNil(metric.limit, name)
                    XCTAssertNil(metric.used, name)
                }
                let expectedHealth = expectedSnapshot["healthStatus"] as? String ?? "normal"
                XCTAssertEqual(worstHealth(of: snapshot.metrics), expectedHealth, name)
            }

            let requests = stub.log.snapshot()
            XCTAssertEqual(requests.count, responses.count, name)
            for response in responses {
                let method = try XCTUnwrap(response["method"] as? String)
                let path = try XCTUnwrap(response["path"] as? String)
                XCTAssertTrue(
                    requests.contains { $0.method.uppercased() == method.uppercased() && $0.path == path },
                    "\(name): missing request \(method) \(path)"
                )
                if let matchQuery = response["matchQuery"] as? [String: String],
                   let apikey = matchQuery["apikey"] {
                    let matched = requests.first { $0.path == path && $0.method.uppercased() == method.uppercased() }
                    XCTAssertEqual(
                        matched?.queryItems.first { $0.name == "apikey" }?.value,
                        apikey,
                        name
                    )
                }
                if let expectedHeaders = response["expectHeaders"] as? [String: String] {
                    let matched = requests.first { $0.path == path && $0.method.uppercased() == method.uppercased() }
                    for (key, value) in expectedHeaders {
                        XCTAssertEqual(matched?.headers[key.lowercased()], value, "\(name): header \(key)")
                    }
                }
            }
        }
    }

    private func makeFixtureStub(responses: [[String: Any]]) throws -> ProviderStub {
        let log = RequestLog()
        let (session, registration) = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let method = request.httpMethod ?? "GET"
            let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
            var headers: [String: String] = [:]
            for (key, value) in request.allHTTPHeaderFields ?? [:] {
                headers[key.lowercased()] = value
            }
            log.append(StubRequest(
                method: method,
                path: url.path,
                queryItems: query,
                headers: headers,
                body: request.httpBody,
                timeoutInterval: request.timeoutInterval
            ))
            let match = responses.first { response in
                guard let responseMethod = response["method"] as? String,
                      responseMethod.uppercased() == method.uppercased(),
                      let responsePath = response["path"] as? String,
                      url.path == responsePath
                else { return false }
                if let matchQuery = response["matchQuery"] as? [String: String] {
                    for (key, value) in matchQuery {
                        if query.first(where: { $0.name == key })?.value != value {
                            return false
                        }
                    }
                }
                return true
            }
            guard let match else {
                throw NSError(domain: "unexpected request \(method) \(url.path)", code: 404)
            }
            let status = match["status"] as? Int ?? 200
            var responseHeaders: [String: String] = match["headers"] as? [String: String] ?? [:]
            responseHeaders["Content-Type"] = "application/json"
            let bodyData: Data
            if let body = match["body"] {
                bodyData = try JSONSerialization.data(withJSONObject: body, options: [.fragmentsAllowed])
            } else {
                bodyData = Data("{}".utf8)
            }
            let response = try XCTUnwrap(HTTPURLResponse(
                url: url,
                statusCode: status,
                httpVersion: nil,
                headerFields: responseHeaders
            ))
            return (response, bodyData)
        }
        return ProviderStub(
            provider: GrsaiUsageProvider(session: session),
            registration: registration,
            log: log
        )
    }

    private func worstHealth(of metrics: [NormalizedUsageMetric]) -> String {
        if metrics.contains(where: { $0.healthState == .critical || $0.healthState == .unavailable }) {
            return "critical"
        }
        if metrics.contains(where: { $0.healthState == .warning }) {
            return "warning"
        }
        return "normal"
    }
}
