import Foundation
import XCTest
@testable import RoutinUsage

@MainActor
final class UsageAnalyticsReporterTests: XCTestCase {
    private static let baseDate = Date(timeIntervalSince1970: 1_800_000_000)
    private static let firstUUID = UUID(uuidString: "abcdef01-2345-4678-9abc-def012345678")!
    private static let secondUUID = UUID(uuidString: "11111111-2222-4333-8444-555555555555")!

    func test默认关闭且关闭时不发任何请求也不生成installId() throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        // 即使版本变化与上次上报已超过 24 小时，关闭状态下也不应发出任何请求。
        defaults.set("6.5.0", forKey: UsageAnalyticsPreference.lastReportedVersionKey)
        defaults.set(1_000_000.0, forKey: UsageAnalyticsPreference.lastAttemptAtKey)
        let (session, registration) = makeSuccessSession()

        let reporter = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate }
        )

        XCTAssertFalse(reporter.isEnabled)
        XCTAssertNil(defaults.object(forKey: "usageAnalyticsEnabled"))
        XCTAssertNil(reporter.start())
        XCTAssertNil(reporter.setEnabled(false))
        XCTAssertEqual(registration.requestCount, 0)
        XCTAssertNil(defaults.string(forKey: UsageAnalyticsPreference.installIDKey))
        XCTAssertEqual(registration.requestCount, 0)
    }

    func test开启开关立即持久化并跨实例保持开启() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        let (session, registration) = makeSuccessSession()

        let reporter = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate }
        )

        XCTAssertFalse(reporter.isEnabled)
        let task = reporter.setEnabled(true)
        XCTAssertNotNil(task)
        XCTAssertTrue(reporter.isEnabled)
        XCTAssertNotNil(defaults.object(forKey: "usageAnalyticsEnabled"))
        XCTAssertTrue(defaults.bool(forKey: "usageAnalyticsEnabled"))
        await task?.value
        XCTAssertEqual(registration.requestCount, 1)

        let reloaded = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate.addingTimeInterval(60) }
        )
        XCTAssertTrue(reloaded.isEnabled)
        XCTAssertNil(reloaded.start(), "24 小时内同版本不应重复上报")
        XCTAssertEqual(registration.requestCount, 1)

        reloaded.setEnabled(false)
        XCTAssertFalse(reloaded.isEnabled)
        XCTAssertFalse(defaults.bool(forKey: "usageAnalyticsEnabled"))
        XCTAssertNotNil(defaults.string(forKey: UsageAnalyticsPreference.installIDKey), "关闭开关不删除 installId")
    }

    func test开启后上报请求符合匿名契约() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)
        let (session, registration) = makeSuccessSession()
        let writer = RecordingLogWriter()
        let generators = CounterBox()

        let reporter = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            logWriter: writer,
            now: { Self.baseDate },
            architectureProvider: { "arm64" },
            osVersionProvider: { "26.1" },
            localeProvider: { "zh-CN" },
            installIDGenerator: {
                generators.increment()
                return Self.firstUUID
            }
        )

        let task = reporter.start()
        XCTAssertNotNil(task)
        await task?.value
        XCTAssertEqual(registration.requestCount, 1)

        let request = try XCTUnwrap(registration.lastRequest)
        XCTAssertEqual(request.url?.absoluteString, "https://download.ali.idickies.cc/api/v1/telemetry")
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Content-Type"), "application/json")
        XCTAssertGreaterThan(request.timeoutInterval, 0)
        XCTAssertLessThanOrEqual(request.timeoutInterval, 8)
        XCTAssertEqual(request.timeoutInterval, 8, accuracy: 0.001)

        let json = try bodyJSON(request)
        XCTAssertEqual(
            Set(json.keys),
            Set([
                "schemaVersion", "product", "platform", "installId", "appVersion",
                "versionCode", "arch", "osVersion", "locale"
            ])
        )
        XCTAssertEqual((json["schemaVersion"] as? NSNumber)?.intValue, 1)
        XCTAssertEqual(json["product"] as? String, "mytoken")
        XCTAssertEqual(json["platform"] as? String, "mac")
        XCTAssertEqual(json["installId"] as? String, "abcdef01-2345-4678-9abc-def012345678")
        XCTAssertEqual(json["appVersion"] as? String, "6.6.0")
        XCTAssertEqual((json["versionCode"] as? NSNumber)?.intValue, 0)
        XCTAssertEqual(json["arch"] as? String, "arm64")
        XCTAssertEqual(json["osVersion"] as? String, "26.1")
        XCTAssertEqual(json["locale"] as? String, "zh-CN")

        let installID = try XCTUnwrap(json["installId"] as? String)
        XCTAssertNotNil(UUID(uuidString: installID))
        XCTAssertEqual(defaults.string(forKey: UsageAnalyticsPreference.installIDKey), installID)
        XCTAssertEqual(generators.count, 1)

        let logs = await writer.loggedText()
        XCTAssertTrue(logs.contains { $0.contains("usage_analytics_report_succeeded") && $0.contains("status=204") })
        XCTAssertFalse(logs.contains { $0.contains(installID) })
    }

    func test设备字段清理控制字符并截断到上限() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)
        let (session, registration) = makeSuccessSession()

        let reporter = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate },
            architectureProvider: { "x86_64" },
            osVersionProvider: { " 26.1\n\t" },
            localeProvider: { "zh-\u{0007}CN" + String(repeating: "a", count: 60) },
            installIDGenerator: { Self.firstUUID }
        )

        await reporter.start()?.value

        let json = try bodyJSON(try XCTUnwrap(registration.lastRequest))
        XCTAssertEqual(json["arch"] as? String, "x86_64")
        XCTAssertEqual(json["osVersion"] as? String, "26.1")
        let locale = try XCTUnwrap(json["locale"] as? String)
        XCTAssertTrue(locale.hasPrefix("zh-CN"))
        XCTAssertEqual(locale.count, 32)
        XCTAssertFalse(locale.contains("\u{0007}"))
        XCTAssertFalse(locale.contains("\n"))

        XCTAssertTrue(["arm64", "x86_64"].contains(UsageAnalyticsDeviceInfo.architecture()))
        XCTAssertFalse(UsageAnalyticsDeviceInfo.osVersion().isEmpty)
        XCTAssertLessThanOrEqual(UsageAnalyticsDeviceInfo.locale().count, 32)
    }

    func test同版本24小时内不重复上报超过24小时后再次上报() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)
        let (session, registration) = makeSuccessSession()
        let generators = CounterBox()

        func makeReporter(at date: Date) -> UsageAnalyticsReporter {
            UsageAnalyticsReporter(
                defaults: defaults,
                session: session,
                appVersion: "6.6.0",
                now: { date },
                installIDGenerator: {
                    generators.increment()
                    return Self.firstUUID
                }
            )
        }

        let first = makeReporter(at: Self.baseDate)
        let firstTask = first.start()
        XCTAssertNotNil(firstTask)
        await firstTask?.value
        XCTAssertEqual(registration.requestCount, 1)
        XCTAssertNil(first.start(), "同一运行内不重复请求")

        let beforeDue = makeReporter(at: Self.baseDate.addingTimeInterval(24 * 3600 - 1))
        XCTAssertNil(beforeDue.start(), "不足 24 小时应节流")
        XCTAssertEqual(registration.requestCount, 1)

        let due = makeReporter(at: Self.baseDate.addingTimeInterval(24 * 3600))
        let dueTask = due.start()
        XCTAssertNotNil(dueTask, "满 24 小时应再次上报")
        await dueTask?.value
        XCTAssertEqual(registration.requestCount, 2)

        let later = makeReporter(at: Self.baseDate.addingTimeInterval(48 * 3600))
        let laterTask = later.start()
        XCTAssertNotNil(laterTask)
        await laterTask?.value
        XCTAssertEqual(registration.requestCount, 3)
        XCTAssertEqual(generators.count, 1, "installId 只生成一次")
    }

    func test版本变化后首次启动立即上报() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)
        defaults.set("6.5.9", forKey: UsageAnalyticsPreference.lastReportedVersionKey)
        defaults.set(
            Self.baseDate.timeIntervalSince1970 - 600,
            forKey: UsageAnalyticsPreference.lastAttemptAtKey
        )
        let (session, registration) = makeSuccessSession()

        let upgraded = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate },
            installIDGenerator: { Self.firstUUID }
        )
        let task = upgraded.start()
        XCTAssertNotNil(task, "版本变化应立即上报，不受 24 小时节流限制")
        await task?.value
        XCTAssertEqual(registration.requestCount, 1)
        XCTAssertEqual(defaults.string(forKey: UsageAnalyticsPreference.lastReportedVersionKey), "6.6.0")

        let sameVersion = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate.addingTimeInterval(120) },
            installIDGenerator: { Self.firstUUID }
        )
        XCTAssertNil(sameVersion.start())
        XCTAssertEqual(registration.requestCount, 1)

        let nextUpgrade = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.7.0",
            now: { Self.baseDate.addingTimeInterval(180) },
            installIDGenerator: { Self.firstUUID }
        )
        let nextTask = nextUpgrade.start()
        XCTAssertNotNil(nextTask)
        await nextTask?.value
        XCTAssertEqual(registration.requestCount, 2)
        XCTAssertEqual(defaults.string(forKey: UsageAnalyticsPreference.lastReportedVersionKey), "6.7.0")
    }

    func test同一次运行不重复请求且关闭后不再上报() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)
        let (session, registration) = makeSuccessSession()

        let reporter = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate },
            installIDGenerator: { Self.firstUUID }
        )

        let task = reporter.start()
        XCTAssertNotNil(task)
        await task?.value
        XCTAssertEqual(registration.requestCount, 1)

        XCTAssertNil(reporter.start(), "同一次运行不重复发起启动上报")
        XCTAssertNil(reporter.setEnabled(false))
        XCTAssertNil(reporter.setEnabled(true), "同一次运行关闭再开启也不重复刷请求")
        XCTAssertEqual(registration.requestCount, 1)
        XCTAssertTrue(reporter.isEnabled)
        XCTAssertNotNil(defaults.string(forKey: UsageAnalyticsPreference.installIDKey))
    }

    func test打开开关立即上报一次并绕过24小时节流() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(false, forKey: UsageAnalyticsPreference.enabledKey)
        defaults.set("6.6.0", forKey: UsageAnalyticsPreference.lastReportedVersionKey)
        defaults.set(
            Self.baseDate.timeIntervalSince1970,
            forKey: UsageAnalyticsPreference.lastAttemptAtKey
        )
        let (session, registration) = makeSuccessSession()

        let reporter = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate.addingTimeInterval(60) },
            installIDGenerator: { Self.firstUUID }
        )
        XCTAssertNil(reporter.start(), "关闭状态启动不上报")
        XCTAssertEqual(registration.requestCount, 0)

        let task = reporter.setEnabled(true)
        XCTAssertNotNil(task, "从关到开应立即上报一次")
        await task?.value
        XCTAssertEqual(registration.requestCount, 1)
        XCTAssertTrue(defaults.bool(forKey: "usageAnalyticsEnabled"))

        XCTAssertNil(reporter.setEnabled(false))
        let disabledRestart = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate.addingTimeInterval(86_400) }
        )
        XCTAssertNil(disabledRestart.start(), "关闭后启动不再上报")
        XCTAssertEqual(registration.requestCount, 1)
    }

    func test网络失败静默记录日志并更新尝试时间避免重试风暴() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)
        let writer = RecordingLogWriter()
        let (session, registration) = URLProtocolStub.makeSession { _ in
            throw URLError(.notConnectedToInternet)
        }

        let reporter = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            logWriter: writer,
            now: { Self.baseDate },
            installIDGenerator: { Self.firstUUID }
        )

        let task = reporter.start()
        XCTAssertNotNil(task)
        await task?.value
        XCTAssertEqual(registration.requestCount, 1)

        let json = try bodyJSON(try XCTUnwrap(registration.lastRequest))
        let installID = try XCTUnwrap(json["installId"] as? String)
        let logs = await writer.loggedText()
        XCTAssertTrue(logs.contains { $0.contains("usage_analytics_report_failed") })
        XCTAssertFalse(logs.contains { $0.contains(installID) }, "日志不得包含 installId 原文")

        let lastAttempt = defaults.double(forKey: UsageAnalyticsPreference.lastAttemptAtKey)
        XCTAssertEqual(lastAttempt, Self.baseDate.timeIntervalSince1970, accuracy: 0.001)
        XCTAssertEqual(defaults.string(forKey: UsageAnalyticsPreference.lastReportedVersionKey), "6.6.0")

        XCTAssertNil(reporter.start(), "同一次运行失败后不重试")
        XCTAssertEqual(registration.requestCount, 1)

        let withinThrottle = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            logWriter: writer,
            now: { Self.baseDate.addingTimeInterval(60) },
            installIDGenerator: { Self.firstUUID }
        )
        XCTAssertNil(withinThrottle.start(), "失败后 24 小时内不重复上报")
        XCTAssertEqual(registration.requestCount, 1)

        let afterWindow = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            logWriter: writer,
            now: { Self.baseDate.addingTimeInterval(86_400) },
            installIDGenerator: { Self.firstUUID }
        )
        let retryTask = afterWindow.start()
        XCTAssertNotNil(retryTask, "超过 24 小时后允许再次尝试")
        await retryTask?.value
        XCTAssertEqual(registration.requestCount, 2)
    }

    func test非2xx响应失败静默并更新尝试时间() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)
        let writer = RecordingLogWriter()
        let (session, registration) = makeSuccessSession(statusCode: 500)

        let reporter = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            logWriter: writer,
            now: { Self.baseDate },
            installIDGenerator: { Self.firstUUID }
        )

        let task = reporter.start()
        XCTAssertNotNil(task)
        await task?.value
        XCTAssertEqual(registration.requestCount, 1)

        let json = try bodyJSON(try XCTUnwrap(registration.lastRequest))
        let installID = try XCTUnwrap(json["installId"] as? String)
        let logs = await writer.loggedText()
        XCTAssertTrue(logs.contains {
            $0.contains("usage_analytics_report_failed") && $0.contains("status=500")
        })
        XCTAssertFalse(logs.contains { $0.contains(installID) })
        XCTAssertTrue(reporter.isEnabled, "上报失败不影响开关状态")

        let lastAttempt = defaults.double(forKey: UsageAnalyticsPreference.lastAttemptAtKey)
        XCTAssertEqual(lastAttempt, Self.baseDate.timeIntervalSince1970, accuracy: 0.001)

        let withinThrottle = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            logWriter: writer,
            now: { Self.baseDate.addingTimeInterval(120) }
        )
        XCTAssertNil(withinThrottle.start())
        XCTAssertEqual(registration.requestCount, 1)
    }

    func testinstallId首次生成后稳定持久化且关闭不删除() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)
        let (session, registration) = makeSuccessSession()
        let firstGenerator = CounterBox()

        let first = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate },
            installIDGenerator: {
                firstGenerator.increment()
                return Self.firstUUID
            }
        )
        await first.start()?.value

        let storedID = try XCTUnwrap(defaults.string(forKey: UsageAnalyticsPreference.installIDKey))
        XCTAssertEqual(storedID, "abcdef01-2345-4678-9abc-def012345678")
        XCTAssertEqual(firstGenerator.count, 1)
        let firstJSON = try bodyJSON(try XCTUnwrap(registration.lastRequest))
        XCTAssertEqual(firstJSON["installId"] as? String, storedID)

        let secondGenerator = CounterBox()
        let second = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate.addingTimeInterval(86_400) },
            installIDGenerator: {
                secondGenerator.increment()
                return Self.secondUUID
            }
        )
        let secondTask = second.start()
        XCTAssertNotNil(secondTask)
        await secondTask?.value
        let secondJSON = try bodyJSON(try XCTUnwrap(registration.lastRequest))
        XCTAssertEqual(secondJSON["installId"] as? String, storedID)
        XCTAssertEqual(secondGenerator.count, 0, "已有 installId 时不应重新生成")

        second.setEnabled(false)
        XCTAssertEqual(defaults.string(forKey: UsageAnalyticsPreference.installIDKey), storedID)

        // 损坏的 installId 需要重新生成合法 UUID v4。
        defaults.set("not-a-uuid", forKey: UsageAnalyticsPreference.installIDKey)
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)
        let repaired = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate.addingTimeInterval(200_000) },
            installIDGenerator: {
                secondGenerator.increment()
                return Self.secondUUID
            }
        )
        let repairedTask = repaired.start()
        XCTAssertNotNil(repairedTask)
        await repairedTask?.value
        XCTAssertEqual(secondGenerator.count, 1)
        XCTAssertEqual(
            defaults.string(forKey: UsageAnalyticsPreference.installIDKey),
            "11111111-2222-4333-8444-555555555555"
        )
    }

    func test启动上报不阻塞调用方() async throws {
        let (suiteName, defaults) = try makeDefaults()
        defer { defaults.removePersistentDomain(forName: suiteName) }
        defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)
        let gate = RequestGate()
        let enteredExpectation = expectation(description: "匿名统计请求已发出并等待响应")
        let expectationBox = ExpectationBox(enteredExpectation)
        let (session, registration) = URLProtocolStub.makeSession { request in
            expectationBox.fulfill()
            gate.waitForRelease()
            let response = HTTPURLResponse(
                url: request.url!,
                statusCode: 204,
                httpVersion: "HTTP/1.1",
                headerFields: nil
            )!
            return (response, Data())
        }

        let reporter = UsageAnalyticsReporter(
            defaults: defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Self.baseDate },
            installIDGenerator: { Self.firstUUID }
        )

        let task = reporter.start()
        XCTAssertNotNil(task)
        await fulfillment(of: [enteredExpectation], timeout: 2)
        // 请求仍在等待响应，但 start() 已同步返回且主线程未被阻塞。
        XCTAssertNil(reporter.start(), "同一运行内不重复请求")
        XCTAssertEqual(registration.requestCount, 1)

        gate.allowCompletion()
        await task?.value
        XCTAssertEqual(registration.requestCount, 1)
    }

    func test设置页包含匿名使用统计开关与说明文案() throws {
        let view = try readSourceText(at: "RoutinUsage/Views/Settings/HelpUpdateView.swift")
        let environment = try readSourceText(at: "RoutinUsage/App/AppEnvironment.swift")
        let docs = try readSourceText(at: "docs/首次运行说明.md")

        XCTAssertTrue(view.contains("匿名使用统计"))
        XCTAssertTrue(view.contains("usageAnalyticsBinding"))
        XCTAssertTrue(view.contains("usageAnalyticsReporter.isEnabled"))
        XCTAssertTrue(view.contains("usageAnalyticsReporter.setEnabled"))
        XCTAssertTrue(view.contains(
            "开启后发送匿名设备 ID、平台、版本、架构、系统版本与语言，用于统计版本分布与更新节奏；不包含账号、密钥、用量或任何个人数据。"
        ))
        XCTAssertTrue(view.contains("Toggle(\"匿名使用统计\""))
        XCTAssertTrue(environment.contains("usageAnalyticsReporter.start()"))
        XCTAssertTrue(docs.contains("匿名使用统计"))

        let reporter = try readSourceText(at: "RoutinUsage/Analytics/UsageAnalyticsReporter.swift")
        XCTAssertTrue(reporter.contains("https://download.ali.idickies.cc/api/v1/telemetry"))
        XCTAssertTrue(reporter.contains("usageAnalyticsEnabled"))
        XCTAssertTrue(reporter.contains("application/json"))
    }
}

// MARK: - 测试辅助

private extension UsageAnalyticsReporterTests {
    func makeDefaults() throws -> (suiteName: String, defaults: UserDefaults) {
        let suiteName = "UsageAnalyticsReporterTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        return (suiteName, defaults)
    }

    func makeSuccessSession(
        statusCode: Int = 204
    ) -> (session: URLSession, registration: URLProtocolStub.Registration) {
        URLProtocolStub.makeSession { request in
            let response = HTTPURLResponse(
                url: request.url!,
                statusCode: statusCode,
                httpVersion: "HTTP/1.1",
                headerFields: nil
            )!
            return (response, Data())
        }
    }

    func bodyJSON(_ request: URLRequest?) throws -> [String: Any] {
        let body = try XCTUnwrap(request?.httpBody)
        return try XCTUnwrap(JSONSerialization.jsonObject(with: body) as? [String: Any])
    }
}

private actor RecordingLogWriter: AppLogWriting {
    private var lines: [String] = []

    func log(level: AppLogLevel, event: String, details: String?) async {
        lines.append([level.rawValue, event, details ?? ""].joined(separator: " "))
    }

    func recentText(maxCharacters: Int) async -> String {
        lines.joined(separator: "\n")
    }

    func loggedText() -> [String] {
        lines
    }
}

private final class CounterBox: @unchecked Sendable {
    private let lock = NSLock()
    private var storedCount = 0

    func increment() {
        lock.withLock {
            storedCount += 1
        }
    }

    var count: Int {
        lock.withLock { storedCount }
    }
}

private final class RequestGate: @unchecked Sendable {
    private let release = DispatchSemaphore(value: 0)

    func waitForRelease() {
        release.wait()
    }

    func allowCompletion() {
        release.signal()
    }
}

private final class ExpectationBox: @unchecked Sendable {
    private let expectation: XCTestExpectation

    init(_ expectation: XCTestExpectation) {
        self.expectation = expectation
    }

    func fulfill() {
        expectation.fulfill()
    }
}
