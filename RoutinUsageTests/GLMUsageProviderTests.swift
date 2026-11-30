import XCTest
@testable import RoutinUsage

final class GLMUsageProviderTests: XCTestCase {
    private final class RequestRecorder: @unchecked Sendable {
        private let lock = NSLock()
        private var requests: [URLRequest] = []

        func append(_ request: URLRequest) {
            lock.withLock { requests.append(request) }
        }

        var allRequests: [URLRequest] {
            lock.withLock { requests }
        }
    }

    func test配额模型和工具响应转换为通用指标() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let path = request.url?.path ?? ""
            let body: String
            if path.contains("quota/limit") {
                body = #"{"data":{"limits":[{"type":"TIME_LIMIT","unit":5,"number":1,"usage":1000,"currentValue":461,"remaining":539,"percentage":46},{"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":42},{"type":"TOKENS_LIMIT","unit":6,"number":1,"percentage":12}]}}"#
            } else if path.contains("model-usage") {
                body = #"{"data":{"totalUsage":{"totalModelCallCount":22}}}"#
            } else if path.contains("credit-usage/activity") {
                body = #"{"data":{"summary":{"totalTokens":1890000000,"peakDailyTokens":310000000,"totalUsageDurationMs":322000000,"currentStreakDays":0,"longestStreakDays":19},"series":[]}}"#
            } else if path.contains("/api/coding/paas/v4/models") {
                body = #"{"data":[{"id":"glm-5.3"},{"id":"glm-5.3-flash"},{"id":""}]}"#
            } else {
                body = #"{"data":{"items":[{"toolName":"search","count":9}]}}"#
            }
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: 200,
                httpVersion: nil,
                headerFields: ["Content-Type": "application/json"]
            ))
            return (response, Data(body.utf8))
        }
        let provider = GLMUsageProvider(session: stub.session, baseURL: URL(string: "https://glm.test")!)
        let credential = ProviderCredential(providerID: .glm, kind: .apiKey, secret: "glm-token")

        let fetched = try await provider.fetchUsage(credential, now: Date(timeIntervalSince1970: 100))
        let snapshot = try XCTUnwrap(fetched)

        XCTAssertEqual(snapshot.providerID, .glm)
        XCTAssertEqual(snapshot.allowedModels, ["glm-5.3", "glm-5.3-flash"])
        XCTAssertEqual(snapshot.metrics.count, 9)
        XCTAssertEqual(
            snapshot.metrics.map(\.id),
            [
                "five-hour", "weekly", "model-calls", "zcode-mcp",
                "activity-total-tokens", "activity-peak-tokens", "activity-usage-duration",
                "activity-current-streak", "activity-longest-streak"
            ]
        )
        XCTAssertEqual(snapshot.metrics.first?.label, "5 小时用量")
        XCTAssertEqual(snapshot.metrics.first?.used, 42)
        XCTAssertEqual(snapshot.metrics[1].label, "每周用量")
        XCTAssertEqual(snapshot.metrics[2].value, 22)
        XCTAssertEqual(snapshot.metrics[3].label, "MCP 调用量")
        XCTAssertEqual(snapshot.metrics[3].presentation, .value)
        XCTAssertEqual(snapshot.metrics[3].value, 461)
        XCTAssertEqual(snapshot.metrics[3].used, 461)
        XCTAssertEqual(snapshot.metrics[3].limit, 1_000)
        XCTAssertEqual(snapshot.metrics[4].value, 1_890_000_000)
        XCTAssertEqual(snapshot.metrics[5].value, 310_000_000)
        XCTAssertEqual(snapshot.metrics[6].value, 322_000_000)
        XCTAssertEqual(snapshot.metrics[7].value, 0)
        XCTAssertEqual(snapshot.metrics[8].value, 19)
    }

    func test模型清单接口失败时保留空列表并继续显示用量() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let path = request.url?.path ?? ""
            let statusCode = path.contains("/api/coding/paas/v4/models") ? 404 : 200
            let body = path.contains("quota/limit")
                ? #"{"data":{"limits":[{"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":42}]}}"#
                : #"{"data":{"totalUsage":{"totalModelCallCount":22}}}"#
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: statusCode,
                httpVersion: nil,
                headerFields: nil
            ))
            return (response, Data(body.utf8))
        }
        let provider = GLMUsageProvider(session: stub.session, baseURL: URL(string: "https://glm.test")!)
        let credential = ProviderCredential(providerID: .glm, kind: .apiKey, secret: "glm-token")

        let fetched = try await provider.fetchUsage(credential, now: .now)
        let snapshot = try XCTUnwrap(fetched)

        XCTAssertTrue(snapshot.allowedModels.isEmpty)
        XCTAssertTrue(snapshot.metrics.contains(where: { $0.id == "five-hour" }))
    }

    func test重置卡接口转换为周期用量附加信息() async throws {
        let recorder = RequestRecorder()
        let stub = URLProtocolStub.makeSession { request in
            recorder.append(request)
            let path = request.url?.path ?? ""
            let body: String
            if path.contains("quota/limit") {
                body = #"{"data":{"limits":[{"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":42},{"type":"TOKENS_LIMIT","unit":6,"number":1,"percentage":12}]}}"#
            } else if path.contains("model-usage") {
                body = #"{"data":{"totalUsage":{"totalModelCallCount":22}}}"#
            } else if path.contains("customer-package-reset/list") {
                body = #"""
                {"data":{"fiveHourResets":[{"expireTime":"2026-11-07 17:42:45","available":true},{"expireTime":"2026-12-22 23:59:59","available":false}],"weekResets":[{"expireTime":"2026-11-07 17:42:45","available":true},{"expireTime":1797983999,"available":true}]}}
                """#
            } else {
                body = #"{"data":{}}"#
            }
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: 200,
                httpVersion: nil,
                headerFields: ["Content-Type": "application/json"]
            ))
            return (response, Data(body.utf8))
        }
        let provider = GLMUsageProvider(session: stub.session, baseURL: URL(string: "https://glm.test")!)
        let credential = ProviderCredential(providerID: .glm, kind: .apiKey, secret: "glm-token")

        let snapshot = try await provider.fetchUsage(credential, now: Date(timeIntervalSince1970: 100))

        let resetRequest = try XCTUnwrap(recorder.allRequests.first { $0.url?.path == "/api/biz/customer-package-reset/list" })
        XCTAssertEqual(
            resetRequest.url?.query,
            "targetType=PERSONAL"
        )
        XCTAssertEqual(resetRequest.value(forHTTPHeaderField: "Authorization"), "glm-token")
        let fiveHour = try XCTUnwrap(snapshot?.metrics.first { $0.id == "five-hour" })
        XCTAssertEqual(
            fiveHour.resetCards.map(\.expiresAt.timeIntervalSince1970),
            [1_794_044_565]
        )
        let weekly = try XCTUnwrap(snapshot?.metrics.first { $0.id == "weekly" })
        XCTAssertEqual(
            weekly.resetCards.map(\.expiresAt.timeIntervalSince1970),
            [1_794_044_565, 1_797_983_999]
        )
    }

    func test重置卡接口失败时不影响主用量() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let path = request.url?.path ?? ""
            let statusCode = path.contains("customer-package-reset/list") ? 500 : 200
            let body = path.contains("quota/limit")
                ? #"{"data":{"limits":[{"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":42}]}}"#
                : #"{"data":{"totalUsage":{"totalModelCallCount":22}}}"#
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: statusCode,
                httpVersion: nil,
                headerFields: nil
            ))
            return (response, Data(body.utf8))
        }
        let provider = GLMUsageProvider(session: stub.session, baseURL: URL(string: "https://glm.test")!)
        let credential = ProviderCredential(providerID: .glm, kind: .apiKey, secret: "glm-token")

        let snapshot = try await provider.fetchUsage(credential, now: .now)

        XCTAssertEqual(snapshot?.metrics.first { $0.id == "five-hour" }?.resetCards, [])
    }

    func test单个接口认证失败映射为统一错误() async {
        let stub = URLProtocolStub.makeSession { request in
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: 401,
                httpVersion: nil,
                headerFields: nil
            ))
            return (response, Data())
        }
        let provider = GLMUsageProvider(session: stub.session, baseURL: URL(string: "https://glm.test")!)
        let credential = ProviderCredential(providerID: .glm, kind: .apiKey, secret: "glm-token")

        do {
            _ = try await provider.fetchUsage(credential, now: .now)
            XCTFail("预期认证失败")
        } catch {
            XCTAssertEqual(error as? UsageProviderError, .unauthorized)
        }
    }

    func test配额百分比按官网语义显示已用值() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let path = request.url?.path ?? ""
            let body = path.contains("quota/limit")
                ? #"{"data":{"limits":[{"type":"TIME_LIMIT","unit":5,"number":1,"usage":1000,"currentValue":260,"remaining":740,"percentage":26},{"type":"TOKENS_LIMIT","unit":6,"number":1,"percentage":1}]}}"#
                : #"{"data":{"items":[]}}"#
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: 200,
                httpVersion: nil,
                headerFields: nil
            ))
            return (response, Data(body.utf8))
        }
        let provider = GLMUsageProvider(session: stub.session, baseURL: URL(string: "https://glm.test")!)
        let credential = ProviderCredential(providerID: .glm, kind: .apiKey, secret: "glm-token")

        let fetched = try await provider.fetchUsage(credential, now: .now)
        let snapshot = try XCTUnwrap(fetched)
        let mcp = try XCTUnwrap(snapshot.metrics.first(where: { $0.id == "zcode-mcp" }))
        let weekly = try XCTUnwrap(snapshot.metrics.first(where: { $0.id == "weekly" }))

        XCTAssertEqual(mcp.used, 260)
        XCTAssertEqual(mcp.remaining, 740)
        XCTAssertEqual(try XCTUnwrap(mcp.displayedPercent), 26, accuracy: 0.001)
        XCTAssertFalse(mcp.label.contains("剩余"))
        XCTAssertEqual(weekly.label, "每周用量")
    }

    func test积分套餐CREDIT_LIMIT按窗口转换为用量指标() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let path = request.url?.path ?? ""
            let body: String
            if path.contains("quota/limit") {
                body = #"""
                {"code":200,"success":true,"data":{"level":"pro","limits":[
                    {"type":"CREDIT_LIMIT","unit":3,"number":5,"usage":12000,"currentValue":2245,"remaining":9754,"percentage":18,"nextResetTime":1893456000000},
                    {"type":"CREDIT_LIMIT","unit":6,"number":1,"usage":60000,"currentValue":2245,"remaining":57754,"percentage":3,"nextResetTime":1894060800000}
                ]}}
                """#
            } else if path.contains("model-usage") {
                body = #"{"data":{"totalUsage":{"totalModelCallCount":123}}}"#
            } else {
                body = #"{"data":{}}"#
            }
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: 200,
                httpVersion: nil,
                headerFields: ["Content-Type": "application/json"]
            ))
            return (response, Data(body.utf8))
        }
        let provider = GLMUsageProvider(session: stub.session, baseURL: URL(string: "https://glm.test")!)
        let credential = ProviderCredential(providerID: .glm, kind: .apiKey, secret: "glm-token")

        let fetched = try await provider.fetchUsage(credential, now: .now)
        let snapshot = try XCTUnwrap(fetched)
        let fiveHour = try XCTUnwrap(snapshot.metrics.first(where: { $0.id == "five-hour" }))
        let weekly = try XCTUnwrap(snapshot.metrics.first(where: { $0.id == "weekly" }))

        XCTAssertEqual(fiveHour.used, 18)
        XCTAssertEqual(fiveHour.remaining, 82)
        XCTAssertEqual(fiveHour.windowEnd, Date(timeIntervalSince1970: 1_893_456_000))
        XCTAssertEqual(fiveHour.presentation, .progress)
        XCTAssertEqual(weekly.used, 3)
        XCTAssertEqual(weekly.remaining, 97)
        XCTAssertEqual(weekly.windowEnd, Date(timeIntervalSince1970: 1_894_060_800))
        XCTAssertEqual(snapshot.metrics.map(\.id), ["five-hour", "weekly", "model-calls"])
    }

    func testV1单窗口配额在简洁卡片展示重置倒计时() async throws {
        let now = Self.date("2026-11-30 12:00:00")
        let resetAt = Self.date("2026-11-30 16:45:00")
        let resetMilliseconds = Int64(resetAt.timeIntervalSince1970 * 1_000)
        let snapshot = try await Self.makeSnapshot(
            quota: #"{"data":{"limits":[{"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":71,"nextResetTime":\#(resetMilliseconds)}]}}"#,
            now: now
        )

        let metrics = UsageCardDensityPolicy.orderedMetrics(
            providerID: .glm,
            metadata: [:],
            metrics: snapshot.normalizedMetrics
        )
        let fiveHour = try XCTUnwrap(metrics.first)

        XCTAssertEqual(metrics.map(\.id), ["five-hour"])
        XCTAssertEqual(CompactUsageCardPresentation.arrangement(for: metrics), .horizontalGauges)
        XCTAssertEqual(fiveHour.presentation, .progress)
        XCTAssertEqual(fiveHour.unit, .token)
        XCTAssertEqual(fiveHour.limit, 100)
        XCTAssertEqual(fiveHour.used, 71)
        XCTAssertEqual(fiveHour.remaining, 29)
        XCTAssertEqual(fiveHour.windowEnd, resetAt)
        XCTAssertEqual(
            CompactUsageCardPresentation.singleMetricSubtitle(
                for: fiveHour,
                now: now,
                timeZone: Self.zone
            ),
            "4 小时 45 分后重置"
        )
    }

    func testV1配额缺少重置时间时提示重置时间未知() async throws {
        let now = Self.date("2026-11-30 12:00:00")
        let snapshot = try await Self.makeSnapshot(
            quota: #"{"data":{"limits":[{"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":71}]}}"#,
            now: now
        )
        let fiveHour = try XCTUnwrap(snapshot.normalizedMetrics.first { $0.id == "five-hour" })

        XCTAssertNil(fiveHour.windowEnd)
        XCTAssertEqual(
            CompactUsageCardPresentation.singleMetricSubtitle(
                for: fiveHour,
                now: now,
                timeZone: Self.zone
            ),
            "重置时间未知"
        )
    }

    func testV2双窗口简洁卡片保持倒计时文案() async throws {
        let now = Self.date("2026-11-30 12:00:00")
        let fiveHourReset = Int64(Self.date("2026-11-30 16:45:00").timeIntervalSince1970 * 1_000)
        let weeklyReset = Int64(Self.date("2026-12-06 12:00:00").timeIntervalSince1970 * 1_000)
        let snapshot = try await Self.makeSnapshot(
            quota: #"""
            {"data":{"limits":[
                {"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":71,"nextResetTime":\#(fiveHourReset)},
                {"type":"TOKENS_LIMIT","unit":6,"number":1,"percentage":1,"nextResetTime":\#(weeklyReset)}
            ]}}
            """#,
            now: now
        )

        let metrics = UsageCardDensityPolicy.orderedMetrics(
            providerID: .glm,
            metadata: [:],
            metrics: snapshot.normalizedMetrics
        )

        XCTAssertEqual(metrics.map(\.id), ["five-hour", "weekly"])
        XCTAssertEqual(CompactUsageCardPresentation.arrangement(for: metrics), .verticalGauges)
        XCTAssertEqual(
            CompactUsageCardPresentation.subtitle(for: metrics[0], now: now, timeZone: Self.zone),
            "4 小时 45 分后重置"
        )
        XCTAssertEqual(
            CompactUsageCardPresentation.subtitle(for: metrics[1], now: now, timeZone: Self.zone),
            "6 天后重置"
        )
    }

    private static let zone = TimeZone(secondsFromGMT: 8 * 3_600)!

    private static func makeSnapshot(quota: String, now: Date) async throws -> UsageSnapshot {
        let stub = URLProtocolStub.makeSession { request in
            let path = request.url?.path ?? ""
            let body = path.contains("quota/limit") ? quota : #"{"data":{}}"#
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: 200,
                httpVersion: nil,
                headerFields: ["Content-Type": "application/json"]
            ))
            return (response, Data(body.utf8))
        }
        let provider = GLMUsageProvider(session: stub.session, baseURL: URL(string: "https://glm.test")!)
        let credential = ProviderCredential(providerID: .glm, kind: .apiKey, secret: "glm-token")
        let fetched = try await provider.fetchUsage(credential, now: now)
        return try XCTUnwrap(fetched)
    }

    private static func date(_ text: String) -> Date {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter.date(from: text)!
    }
}
