import AppKit
import XCTest
@testable import RoutinUsage

final class OpenDesignUsageProviderTests: XCTestCase {
    private final class PathLog: @unchecked Sendable {
        private let lock = NSLock()
        private var items: [String] = []

        func append(_ path: String) {
            lock.withLock { items.append(path) }
        }

        var paths: [String] {
            lock.withLock { items }
        }
    }

    private func makeResponse(_ url: URL, _ status: Int, _ body: String) throws -> HTTPURLResponse {
        try XCTUnwrap(HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: nil))
    }

    private struct ProviderStub {
        let provider: OpenDesignUsageProvider
        let registration: URLProtocolStub.Registration
    }

    private func makeStub(
        current: (Int, String)? = (200, #"{"activeWorkspaceId":"ws-auto-1"}"#),
        preflight: (Int, String),
        summary: (Int, String) = (200, #"{"creditsPerUsd":10000,"membershipTier":"go","subscriptionStatus":"active"}"#),
        paths: PathLog? = nil
    ) -> ProviderStub {
        let (session, registration) = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            paths?.append(url.path)
            if url.path == OpenDesignUsageProvider.currentWorkspacePath {
                let response = current ?? (404, "{}")
                return (try self.makeResponse(url, response.0, response.1), Data(response.1.utf8))
            }
            if url.path.hasSuffix("/billing/preflight") {
                return (try self.makeResponse(url, preflight.0, preflight.1), Data(preflight.1.utf8))
            }
            if url.path == OpenDesignUsageProvider.billingSummaryPath {
                return (try self.makeResponse(url, summary.0, summary.1), Data(summary.1.utf8))
            }
            return (try self.makeResponse(url, 404, "{}"), Data())
        }
        return ProviderStub(
            provider: OpenDesignUsageProvider(session: session),
            registration: registration
        )
    }

    private func credential(
        secret: String = "vela_ctrl_test-key",
        metadata: [String: String] = [:]
    ) -> ProviderCredential {
        ProviderCredential(
            providerID: .opendesign,
            kind: .apiKey,
            secret: secret,
            metadata: metadata
        )
    }

    private static let expectedUnauthorizedMessage = "OpenDesign：Control Key 无效或已失效（在 OpenDesign 桌面客户端登出或重新登录会使旧 Key 失效）；请重新登录桌面客户端并从 ~/.amr/config.json 复制新的 vela_ctrl_ 开头 Control Key 更新凭证"

    private static let preflightBothWindows = #"""
    {
      "schemaVersion": 1,
      "workspaceId": "ws-auto-1",
      "workspaceMemberId": "wm-1",
      "balanceUsd": "0.6375",
      "funding": "wallet",
      "codingPlan": {
        "workspaceId": "ws-auto-1",
        "eligible": true,
        "tier": "go",
        "windows": [
          {
            "policyId": "p1",
            "durationSeconds": 18000,
            "resetMode": "anchored_recurring",
            "usedCredits": "5000",
            "limitCredits": "50000",
            "remainingCredits": "45000",
            "windowStart": "2026-12-16T00:00:00.000Z",
            "resetsAt": "2026-12-16T05:00:00.000Z"
          },
          {
            "policyId": "p2",
            "durationSeconds": 604800,
            "resetMode": "anchored_recurring",
            "usedCredits": "120000",
            "limitCredits": "2200000",
            "remainingCredits": "2080000",
            "windowStart": "2026-12-15T00:00:00.000Z",
            "resetsAt": "2026-12-22T00:00:00.000Z"
          }
        ]
      }
    }
    """#

    private func isoDate(_ string: String) -> Date {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter.date(from: string)!
    }

    func test供应商描述符与能力() {
        let descriptor = ProviderRegistry.descriptor(for: .opendesign)
        XCTAssertEqual(descriptor.displayName, "OpenDesign")
        XCTAssertEqual(descriptor.shortCode, "OD")
        XCTAssertEqual(ProviderID.opendesign.defaultConsoleURL, "https://open-design.ai")
        XCTAssertEqual(ProviderID.opendesign.logoAssetName, "ProviderOpenDesignLogo")
        XCTAssertNotNil(NSImage(named: "ProviderOpenDesignLogo"))
    }

    func test注册表包含OpenDesign并返回provider() {
        let provider = OpenDesignUsageProvider()
        XCTAssertEqual(provider.descriptor.id, .opendesign)
        let registry = ProviderRegistry(providers: [provider])
        XCTAssertNotNil(registry.provider(for: .opendesign))
    }

    func test指标能力含双窗口与余额且余额支持绝对阈值() {
        let provider = OpenDesignUsageProvider()
        let configuration = KeyConfiguration(
            id: UUID(),
            name: "OpenDesign",
            keySuffix: "test",
            sortOrder: 0,
            providerID: .opendesign,
            credentialKind: .apiKey,
            metadata: ["balanceWarningThreshold": "5"]
        )
        let capabilities = provider.metricCapabilities(for: configuration)
        XCTAssertEqual(capabilities.map(\.metricID), ["five-hour", "weekly", "balance"])
        XCTAssertEqual(capabilities[0].presentation, .progress)
        XCTAssertEqual(capabilities[0].semantic, .usedQuota)
        XCTAssertEqual(capabilities[1].presentation, .progress)
        XCTAssertEqual(capabilities[2].presentation, .balance)
        XCTAssertEqual(capabilities[2].semantic, .balance)
        XCTAssertEqual(capabilities[2].defaultAbsoluteAlertThreshold, 5)
        XCTAssertTrue(capabilities.allSatisfy(\.isMenuBarSelectable))
    }

    func test双窗口解析美元换算与字符串小数() async throws {
        let stub = makeStub(preflight: (200, Self.preflightBothWindows))
        let provider = stub.provider
        let fetched = try await provider.fetchUsage(credential(), now: .now)
        let snapshot = try XCTUnwrap(fetched)

        XCTAssertEqual(snapshot.planName, "OpenDesign Go")
        XCTAssertEqual(snapshot.kind, .periodic)
        XCTAssertEqual(snapshot.providerID, .opendesign)
        XCTAssertEqual(snapshot.status, 1)
        XCTAssertNil(snapshot.statusText)

        let fiveHour = try XCTUnwrap(snapshot.metrics.first { $0.id == "five-hour" })
        XCTAssertEqual(fiveHour.label, "5 小时用量")
        XCTAssertEqual(fiveHour.used, Decimal(string: "0.5"))
        XCTAssertEqual(fiveHour.limit, Decimal(string: "5"))
        XCTAssertEqual(fiveHour.remaining, Decimal(string: "4.5"))
        XCTAssertEqual(fiveHour.unit, .currency)
        XCTAssertEqual(fiveHour.currencyCode, "USD")
        XCTAssertEqual(fiveHour.presentation, .progress)
        XCTAssertEqual(fiveHour.semantic, .usedQuota)
        XCTAssertEqual(fiveHour.windowStart, isoDate("2026-12-16T00:00:00.000Z"))
        XCTAssertEqual(fiveHour.windowEnd, isoDate("2026-12-16T05:00:00.000Z"))
        XCTAssertEqual(fiveHour.healthState, .normal)

        let weekly = try XCTUnwrap(snapshot.metrics.first { $0.id == "weekly" })
        XCTAssertEqual(weekly.label, "每周用量")
        XCTAssertEqual(weekly.used, Decimal(string: "12"))
        XCTAssertEqual(weekly.limit, Decimal(string: "220"))
        XCTAssertEqual(weekly.remaining, Decimal(string: "208"))
        XCTAssertEqual(weekly.currencyCode, "USD")
        XCTAssertEqual(weekly.windowEnd, isoDate("2026-12-22T00:00:00.000Z"))

        let balance = try XCTUnwrap(snapshot.metrics.first { $0.id == "balance" })
        XCTAssertEqual(balance.label, "可用余额")
        XCTAssertEqual(balance.value, Decimal(string: "0.6375"))
        XCTAssertEqual(balance.currencyCode, "USD")
        XCTAssertEqual(balance.presentation, .balance)
        XCTAssertEqual(balance.semantic, .balance)
        XCTAssertEqual(balance.healthState, .normal)
    }

    func test仅七天的套餐省略五小时窗口() async throws {
        let preflight = #"""
        {"balanceUsd":"12","codingPlan":{"eligible":true,"tier":"plus","windows":[
          {"durationSeconds":604800,"usedCredits":"100","limitCredits":"2900000","remainingCredits":"2899900","resetsAt":"2026-12-22T00:00:00Z"}
        ]}}
        """#
        let stub = makeStub(
            preflight: (200, preflight),
            summary: (200, #"{"creditsPerUsd":"10000","membershipTier":"plus"}"#)
        )
        let provider = stub.provider
        let fetched = try await provider.fetchUsage(credential(), now: .now)
        let snapshot = try XCTUnwrap(fetched)

        XCTAssertEqual(snapshot.planName, "OpenDesign Go Plus")
        XCTAssertEqual(snapshot.metrics.map(\.id), ["weekly", "balance"])
        let weekly = try XCTUnwrap(snapshot.metrics.first { $0.id == "weekly" })
        XCTAssertEqual(weekly.used, Decimal(string: "0.01"))
        XCTAssertEqual(weekly.limit, Decimal(string: "290"))
        XCTAssertEqual(weekly.remaining, Decimal(string: "289.99"))
        XCTAssertEqual(weekly.windowStart, isoDate("2026-12-15T00:00:00.000Z"))
        XCTAssertEqual(weekly.windowEnd, isoDate("2026-12-22T00:00:00.000Z"))
    }

    func test非标准时长窗口生成period兜底指标() async throws {
        let preflight = #"""
        {"balanceUsd":"1.5","codingPlan":{"eligible":true,"tier":"max","windows":[
          {"durationSeconds":2592000,"usedCredits":"500","limitCredits":"1000","remainingCredits":"500","resetsAt":"2027-01-15T00:00:00.000Z"}
        ]}}
        """#
        let stub = makeStub(preflight: (200, preflight))
        let provider = stub.provider
        let fetched = try await provider.fetchUsage(credential(), now: .now)
        let snapshot = try XCTUnwrap(fetched)

        XCTAssertEqual(snapshot.planName, "OpenDesign Go Max")
        let period = try XCTUnwrap(snapshot.metrics.first { $0.id == "period-2592000" })
        XCTAssertEqual(period.label, "30 天用量")
        XCTAssertEqual(period.used, Decimal(string: "0.05"))
        XCTAssertEqual(period.limit, Decimal(string: "0.1"))
        XCTAssertEqual(period.remaining, Decimal(string: "0.05"))
        XCTAssertEqual(period.presentation, .progress)
        XCTAssertEqual(period.windowStart, isoDate("2026-12-16T00:00:00.000Z"))
        XCTAssertEqual(period.windowEnd, isoDate("2027-01-15T00:00:00.000Z"))
    }

    func test缺少windowStart时由resetsAt与duration推算窗口起点() async throws {
        let preflight = #"""
        {"balanceUsd":"1","codingPlan":{"eligible":true,"tier":"go","windows":[
          {"durationSeconds":60,"usedCredits":"50","limitCredits":"100","remainingCredits":"50","resetsAt":"2026-12-16T00:01:00.000Z"}
        ]}}
        """#
        let stub = makeStub(preflight: (200, preflight))
        let fetched = try await stub.provider.fetchUsage(credential(), now: .now)
        let snapshot = try XCTUnwrap(fetched)

        let period = try XCTUnwrap(snapshot.metrics.first { $0.id == "period-60" })
        XCTAssertEqual(period.label, "60 秒用量")
        XCTAssertEqual(period.windowEnd, isoDate("2026-12-16T00:01:00.000Z"))
        XCTAssertEqual(period.windowStart, isoDate("2026-12-16T00:00:00.000Z"))
        XCTAssertEqual(
            try XCTUnwrap(period.windowEnd).timeIntervalSince(try XCTUnwrap(period.windowStart)),
            60,
            accuracy: 0.001
        )
    }

    func test超额照实展示超过百分之百() async throws {
        let preflight = #"""
        {"balanceUsd":"0","codingPlan":{"eligible":true,"tier":"go","windows":[
          {"durationSeconds":18000,"usedCredits":"60000","limitCredits":"50000","remainingCredits":"0","resetsAt":"2026-12-16T05:00:00.000Z"}
        ]}}
        """#
        let stub = makeStub(preflight: (200, preflight))
        let provider = stub.provider
        let fetched = try await provider.fetchUsage(credential(), now: .now)
        let snapshot = try XCTUnwrap(fetched)

        let fiveHour = try XCTUnwrap(snapshot.metrics.first { $0.id == "five-hour" })
        XCTAssertEqual(fiveHour.used, Decimal(string: "6"))
        XCTAssertEqual(fiveHour.limit, Decimal(string: "5"))
        XCTAssertEqual(fiveHour.displayedPercent ?? 0, 120, accuracy: 0.001)
        XCTAssertEqual(fiveHour.healthState, .critical)
        // 窗口指标已存在，零余额不追加 balance 指标；健康度仍由超额窗口决定。
        XCTAssertEqual(snapshot.metrics.map(\.id), ["five-hour"])
        XCTAssertNil(snapshot.metrics.first { $0.id == "balance" })
    }

    func test窗口存在时零余额不加入余额指标且窗口健康度不变() async throws {
        for balanceUsd in ["0", "-2.5"] {
            let preflight = #"""
            {"balanceUsd":"\#(balanceUsd)","codingPlan":{"eligible":true,"tier":"go","windows":[
              {"durationSeconds":18000,"usedCredits":"27000","limitCredits":"50000","remainingCredits":"23000","resetsAt":"2026-12-16T05:00:00.000Z"},
              {"durationSeconds":604800,"usedCredits":"1740000","limitCredits":"2000000","remainingCredits":"260000","resetsAt":"2026-12-22T00:00:00.000Z"}
            ]}}
            """#
            let stub = makeStub(preflight: (200, preflight))
            let fetched = try await stub.provider.fetchUsage(credential(), now: .now)
            let snapshot = try XCTUnwrap(fetched)

            XCTAssertEqual(snapshot.status, 1)
            XCTAssertNil(snapshot.statusText)
            XCTAssertEqual(snapshot.metrics.map(\.id), ["five-hour", "weekly"])
            XCTAssertNil(snapshot.metrics.first { $0.id == "balance" })

            let fiveHour = try XCTUnwrap(snapshot.metrics.first { $0.id == "five-hour" })
            XCTAssertEqual(fiveHour.used, Decimal(string: "2.7"))
            XCTAssertEqual(fiveHour.healthState, .normal)
            let weekly = try XCTUnwrap(snapshot.metrics.first { $0.id == "weekly" })
            XCTAssertEqual(weekly.used, Decimal(string: "174"))
            XCTAssertEqual(weekly.healthState, .warning)
        }
    }

    func test零余额且无有效窗口时仍保留余额指标并标记Critical() async throws {
        let cases: [(preflight: String, expectedStatus: Int, expectedStatusText: String?)] = [
            (
                #"""
                {"balanceUsd":"0","codingPlan":{"eligible":true,"tier":"go","windows":[]}}
                """#,
                1,
                nil
            ),
            (
                #"""
                {"balanceUsd":"0","codingPlan":{"eligible":false,"tier":"go","windows":[
                  {"durationSeconds":18000,"usedCredits":"0","limitCredits":"50000","remainingCredits":"50000"}
                ]}}
                """#,
                0,
                "Coding Plan 未开通或不可用"
            ),
            (
                // eligible 但窗口均无法解析出有效指标（限额为 0）
                #"""
                {"balanceUsd":"0","codingPlan":{"eligible":true,"tier":"go","windows":[
                  {"durationSeconds":18000,"usedCredits":"0","limitCredits":"0","remainingCredits":"0"}
                ]}}
                """#,
                1,
                nil
            )
        ]

        for item in cases {
            let stub = makeStub(preflight: (200, item.preflight))
            let fetched = try await stub.provider.fetchUsage(credential(), now: .now)
            let snapshot = try XCTUnwrap(fetched)

            XCTAssertEqual(snapshot.status, item.expectedStatus)
            XCTAssertEqual(snapshot.statusText, item.expectedStatusText)
            XCTAssertEqual(snapshot.metrics.map(\.id), ["balance"])
            let balance = try XCTUnwrap(snapshot.metrics.first { $0.id == "balance" })
            XCTAssertEqual(balance.value, 0)
            XCTAssertEqual(balance.healthState, .critical)
        }
    }

    func testeligible为false时给出明确状态而非零进度() async throws {
        let preflight = #"""
        {"balanceUsd":"3.25","codingPlan":{"eligible":false,"tier":"go","windows":[
          {"durationSeconds":18000,"usedCredits":"0","limitCredits":"50000","remainingCredits":"50000"}
        ]}}
        """#
        let stub = makeStub(preflight: (200, preflight))
        let provider = stub.provider
        let fetched = try await provider.fetchUsage(credential(), now: .now)
        let snapshot = try XCTUnwrap(fetched)

        XCTAssertEqual(snapshot.status, 0)
        XCTAssertEqual(snapshot.statusText, "Coding Plan 未开通或不可用")
        XCTAssertEqual(snapshot.metrics.map(\.id), ["balance"])
        XCTAssertEqual(snapshot.planName, "OpenDesign Go")
    }

    func test余额低于预警阈值标记警告() async throws {
        let stub = makeStub(preflight: (200, Self.preflightBothWindows))
        let provider = stub.provider
        let fetched = try await provider.fetchUsage(
            credential(metadata: ["balanceWarningThreshold": "5"]),
            now: .now
        )
        let snapshot = try XCTUnwrap(fetched)
        let balance = try XCTUnwrap(snapshot.metrics.first { $0.id == "balance" })
        XCTAssertEqual(balance.healthState, .warning)
    }

    func testcreditsPerUsd缺失或为零时报错不猜汇率() async {
        for summaryBody in ["{}", #"{"creditsPerUsd":0}"#] {
            let stub = makeStub(
                preflight: (200, Self.preflightBothWindows),
                summary: (200, summaryBody)
            )
            let provider = stub.provider
            do {
                _ = try await provider.fetchUsage(credential(), now: .now)
                XCTFail("预期失败：\(summaryBody)")
            } catch {
                XCTAssertEqual(error as? UsageProviderError, .invalidResponse)
            }
        }
    }

    func test默认unauthorized文案与认证失败标记保持不变() {
        XCTAssertEqual(UsageProviderError.unauthorized.errorDescription, "凭证无效或没有该供应商权限")
        XCTAssertTrue(UsageProviderError.unauthorized.isAuthenticationFailure)

        let custom = UsageProviderError.unauthorizedMessage(Self.expectedUnauthorizedMessage)
        XCTAssertEqual(custom.errorDescription, Self.expectedUnauthorizedMessage)
        XCTAssertTrue(custom.isAuthenticationFailure)
    }

    func test错误状态映射() async {
        // 401/403 → unauthorizedMessage，携带 Control Key 失效指引文案
        for status in [401, 403] {
            do {
                let stub = makeStub(preflight: (status, ""))
                _ = try await stub.provider.fetchUsage(credential(), now: .now)
                XCTFail("预期 \(status) 失败")
            } catch let error as UsageProviderError {
                guard case .unauthorizedMessage(let message) = error else {
                    XCTFail("\(status) 应为 unauthorizedMessage，实际 \(error)")
                    continue
                }
                XCTAssertEqual(message, Self.expectedUnauthorizedMessage)
                XCTAssertEqual(error.errorDescription, Self.expectedUnauthorizedMessage)
                XCTAssertTrue(error.isAuthenticationFailure)
            } catch {
                XCTFail("未知错误 \(error)")
            }
        }

        // summary 401/403 同样携带该文案
        for status in [401, 403] {
            do {
                let stub = makeStub(
                    preflight: (200, Self.preflightBothWindows),
                    summary: (status, "")
                )
                _ = try await stub.provider.fetchUsage(credential(), now: .now)
                XCTFail("预期 summary \(status) 失败")
            } catch let error as UsageProviderError {
                XCTAssertEqual(error, .unauthorizedMessage(Self.expectedUnauthorizedMessage))
                XCTAssertTrue(error.isAuthenticationFailure)
            } catch {
                XCTFail("未知错误 \(error)")
            }
        }

        // 402 → providerMessage（额度/资金不足或模型不适用，非凭证问题）
        do {
            let stub = makeStub(preflight: (402, #"{"error":"payment required"}"#))
            _ = try await stub.provider.fetchUsage(credential(), now: .now)
            XCTFail("预期 402 失败")
        } catch let error as UsageProviderError {
            guard case .providerMessage(let message) = error else {
                return XCTFail("402 应为 providerMessage，实际 \(error)")
            }
            XCTAssertEqual(message, "OpenDesign：额度或资金不足，或当前模型不适用（HTTP 402），这不是凭证失效")
            XCTAssertTrue(message.contains("402"))
            XCTAssertFalse(error.isAuthenticationFailure)
        } catch {
            XCTFail("未知错误 \(error)")
        }

        // 404 → providerMessage 引导检查 workspace id
        do {
            let stub = makeStub(preflight: (404, "{}"))
            _ = try await stub.provider.fetchUsage(credential(), now: .now)
            XCTFail("预期 404 失败")
        } catch let error as UsageProviderError {
            guard case .providerMessage(let message) = error else {
                return XCTFail("404 应为 providerMessage，实际 \(error)")
            }
            XCTAssertEqual(message, "OpenDesign：工作区不存在或无权访问，请检查凭证中的 Workspace ID")
            XCTAssertTrue(message.contains("Workspace ID"))
            XCTAssertFalse(error.isAuthenticationFailure)
        } catch {
            XCTFail("未知错误 \(error)")
        }

        // 429 / 5xx
        for (status, expected) in [(429, UsageProviderError.rateLimited), (503, .providerUnavailable)] {
            let stub = makeStub(preflight: (status, ""))
            do {
                _ = try await stub.provider.fetchUsage(credential(), now: .now)
                XCTFail("预期 \(status) 失败")
            } catch {
                XCTAssertEqual(error as? UsageProviderError, expected)
            }
        }

        // 畸形响应 → invalidResponse
        do {
            let stub = makeStub(preflight: (200, "not-json"))
            _ = try await stub.provider.fetchUsage(credential(), now: .now)
            XCTFail("预期畸形响应失败")
        } catch {
            XCTAssertEqual(error as? UsageProviderError, .invalidResponse)
        }
    }

    func testControlKey前缀与凭证类型校验() async {
        let provider = OpenDesignUsageProvider()
        for credential in [
            credential(secret: " "),
            credential(secret: "sk-not-a-control-key"),
            ProviderCredential(providerID: .opendesign, kind: .bearerAPIKey, secret: "vela_ctrl_x"),
            ProviderCredential(providerID: .minimax, kind: .apiKey, secret: "vela_ctrl_x")
        ] {
            do {
                _ = try await provider.fetchUsage(credential, now: .now)
                XCTFail("预期失败")
            } catch {
                XCTAssertEqual(error as? UsageProviderError, .invalidCredential)
            }
        }
    }

    func test未手填workspaceId时自动解析当前工作区() async throws {
        let paths = PathLog()
        let stub = makeStub(
            current: (200, #"{"activeWorkspaceId":"ws-auto-1"}"#),
            preflight: (200, Self.preflightBothWindows),
            paths: paths
        )
        let provider = stub.provider
        let fetched = try await provider.fetchUsage(credential(), now: .now)
        let snapshot = try XCTUnwrap(fetched)
        XCTAssertEqual(snapshot.planName, "OpenDesign Go")
        XCTAssertEqual(
            paths.paths,
            [
                "/api/v1/workspaces/current",
                "/api/v1/workspaces/ws-auto-1/billing/preflight",
                "/api/v1/billing/summary"
            ]
        )

        // 请求头：Bearer 认证 + 浏览器式 Accept/User-Agent
        let request = try XCTUnwrap(stub.registration.lastRequest)
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer vela_ctrl_test-key")
        XCTAssertTrue(request.value(forHTTPHeaderField: "User-Agent")?.contains("Mozilla/5.0") == true)
        XCTAssertTrue(request.value(forHTTPHeaderField: "Accept")?.contains("application/json") == true)
    }

    func test手填workspaceId覆盖自动解析() async throws {
        let paths = PathLog()
        let stub = makeStub(
            current: (500, "{}"),
            preflight: (200, Self.preflightBothWindows),
            paths: paths
        )
        let provider = stub.provider
        _ = try await provider.fetchUsage(
            credential(metadata: ["workspaceId": "  ws-manual  "]),
            now: .now
        )
        XCTAssertEqual(
            paths.paths,
            [
                "/api/v1/workspaces/ws-manual/billing/preflight",
                "/api/v1/billing/summary"
            ]
        )
    }

    func testworkspace自动解析失败时引导手填() async throws {
        // 200 但缺字段
        do {
            let stub = makeStub(current: (200, "{}"), preflight: (200, Self.preflightBothWindows))
            _ = try await stub.provider.fetchUsage(credential(), now: .now)
            XCTFail("预期解析失败")
        } catch let error as UsageProviderError {
            guard case .providerMessage(let message) = error else {
                return XCTFail("应为 providerMessage，实际 \(error)")
            }
            XCTAssertTrue(message.contains("Workspace ID"))
        }

        // 401/403 保持未授权语义并携带 Control Key 失效指引文案
        for status in [401, 403] {
            do {
                let stub = makeStub(current: (status, "{}"), preflight: (200, Self.preflightBothWindows))
                _ = try await stub.provider.fetchUsage(credential(), now: .now)
                XCTFail("预期 \(status) 未授权")
            } catch let error as UsageProviderError {
                XCTAssertEqual(error, .unauthorizedMessage(Self.expectedUnauthorizedMessage))
                XCTAssertTrue(error.isAuthenticationFailure)
            } catch {
                XCTFail("未知错误 \(error)")
            }
        }

        // 5xx → providerUnavailable
        do {
            let stub = makeStub(current: (503, "{}"), preflight: (200, Self.preflightBothWindows))
            _ = try await stub.provider.fetchUsage(credential(), now: .now)
            XCTFail("预期服务不可用")
        } catch {
            XCTAssertEqual(error as? UsageProviderError, .providerUnavailable)
        }
    }
}
