import AppKit
import Foundation
import XCTest
@testable import RoutinUsage

@MainActor
final class AppLifecycleTests: XCTestCase {
    func test启动先保留缓存并立即刷新随后启动调度() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        let cached = makeSnapshot(planName: "缓存")
        let refreshed = makeSnapshot(planName: "网络")
        try context.cache.save(cached, for: key.id)
        await context.fetcher.setResponse(.success(refreshed), for: "plan-main-0001")
        let environment = context.makeEnvironment()

        XCTAssertEqual(environment.store.state(for: key.id)?.snapshot, cached)

        await environment.start()

        let requestCount = await context.fetcher.requestCount(for: "plan-main-0001")
        XCTAssertEqual(requestCount, 1)
        XCTAssertEqual(environment.store.state(for: key.id)?.snapshot, refreshed)
        XCTAssertEqual(context.scheduler.startedMinutes, [5])
    }

    func test周期触发后再次刷新全部Key() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        _ = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        await context.fetcher.setResponse(.success(makeSnapshot()), for: "plan-main-0001")
        let environment = context.makeEnvironment()
        await environment.start()

        context.scheduler.fireTick()
        await 等待条件 {
            await context.fetcher.requestCount(for: "plan-main-0001") == 2
        }

        let requestCount = await context.fetcher.requestCount(for: "plan-main-0001")
        XCTAssertEqual(requestCount, 2)
    }

    func test修改刷新间隔只重新调度而不发请求() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        _ = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        await context.fetcher.setResponse(.success(makeSnapshot()), for: "plan-main-0001")
        let environment = context.makeEnvironment()
        await environment.start()

        environment.settings.refreshMinutes = 15
        environment.refreshIntervalDidChange(to: 15)

        XCTAssertEqual(context.scheduler.rescheduledMinutes, [15])
        let requestCount = await context.fetcher.requestCount(for: "plan-main-0001")
        XCTAssertEqual(requestCount, 1)
    }

    func test运行期通知开关立即同步到用量刷新() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        _ = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        let highUsage = makeSnapshot(planName: "高用量", percent: 96)
        await context.fetcher.setResponse(.success(highUsage), for: "plan-main-0001")
        let environment = context.makeEnvironment()
        await environment.start()

        environment.settings.notificationsEnabled = true
        await environment.notificationsDidChange(enabled: true)
        await environment.store.refreshAll()
        await 等待条件 {
            await context.notificationSender.sentAlerts().count == 1
        }
        await context.fetcher.setResponse(.success(makeSnapshot(percent: 20)), for: "plan-main-0001")
        await environment.store.refreshAll()
        environment.settings.notificationsEnabled = false
        await environment.notificationsDidChange(enabled: false)
        await context.fetcher.setResponse(.success(highUsage), for: "plan-main-0001")
        await environment.store.refreshAll()

        let alerts = await context.notificationSender.sentAlerts()
        XCTAssertEqual(alerts.count, 1)
        XCTAssertEqual(alerts.first?.level, .high)
    }

    func test运行期指标规则变更立即影响通知去重() async throws {
        let context = try makeContext(notificationsEnabled: true)
        defer { context.cleanUp() }
        _ = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        let usage = makeSnapshot(planName: "中高用量", percent: 92)
        await context.fetcher.setResponse(.success(usage), for: "plan-main-0001")
        let environment = context.makeEnvironment()
        await environment.start()
        await 等待条件 {
            await context.notificationSender.sentAlerts().count == 1
        }

        var preferences = environment.settings.usagePreferences(for: environment.store.orderedKeyIDs[0])
        preferences.alertRules = [.usedPercent(
            metricID: "token",
            isEnabled: true,
            low: 80,
            high: 90
        )]
        environment.settings.setUsagePreferences(
            preferences,
            for: environment.store.orderedKeyIDs[0]
        )
        await environment.store.refreshAll()
        await 等待条件 {
            await context.notificationSender.sentAlerts().count == 2
        }

        let alerts = await context.notificationSender.sentAlerts()
        XCTAssertEqual(alerts.map(\.level), [.low, .high])
    }

    func test运行期刷新间隔变更立即影响过期判断() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        context.defaults.set(15, forKey: "refreshMinutes")
        let key = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        let cached = makeSnapshot(fetchedAt: Date(timeIntervalSince1970: 9_500))
        try context.cache.save(cached, for: key.id)
        await context.fetcher.setResponse(.success(cached), for: "plan-main-0001")
        let environment = context.makeEnvironment()
        await environment.start()
        let stateBefore = try XCTUnwrap(environment.store.state(for: key.id))
        XCTAssertFalse(stateBefore.isStale)

        environment.settings.refreshMinutes = 1
        environment.refreshIntervalDidChange(to: 1)

        XCTAssertTrue(environment.store.state(for: key.id)?.isStale == true)
        XCTAssertEqual(context.scheduler.rescheduledMinutes, [1])
    }

    func test启动使用默认指标规则与刷新间隔设置() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        _ = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        let usage = makeSnapshot(planName: "中高用量", percent: 92)
        await context.fetcher.setResponse(.success(usage), for: "plan-main-0001")
        let environment = context.makeEnvironment()
        environment.settings.notificationsEnabled = true
        environment.settings.refreshMinutes = 1

        await environment.start()
        await 等待条件 {
            await context.notificationSender.sentAlerts().count == 1
        }

        let alerts = await context.notificationSender.sentAlerts()
        XCTAssertEqual(alerts.map(\.level), [.low])
        XCTAssertEqual(context.scheduler.startedMinutes, [1])
    }

    func test首次刷新等待期间停止不会重新启动调度器() async throws {
        let suiteName = "AppLifecycleTests.start-stop-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }
        let keychain = LifecycleKeychainFake()
        let repository = KeyRepository(defaults: defaults, localStore: keychain)
        let key = try repository.add(name: "主账号", secret: "plan-gated-0001")
        let fetcher = ScriptedUsageFetcher(responses: ["plan-gated-0001": .suspended])
        let sender = LifecycleNotificationSender()
        let store = UsageStore(
            keyRepository: repository,
            localStore: keychain,
            apiClient: fetcher,
            cache: LifecycleUsageCache(),
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: sender,
            defaults: defaults,
            now: { Date(timeIntervalSince1970: 10_000) }
        )
        let scheduler = LifecycleRefreshSchedulerSpy()
        let environment = AppEnvironment(
            settings: AppSettings(defaults: defaults),
            store: store,
            refreshScheduler: scheduler,
            loginItemManager: LifecycleLoginItemManager(),
            keyRepository: repository,
            notificationSender: sender,
            applicationNotificationCenter: NotificationCenter()
        )

        let start = Task { @MainActor in await environment.start() }
        await fetcher.waitUntilRequested("plan-gated-0001")
        environment.stop()
        await fetcher.resume("plan-gated-0001", with: .success(nil))
        await start.value

        XCTAssertEqual(scheduler.startedMinutes, [])
        XCTAssertEqual(scheduler.stopCount, 1)
        XCTAssertEqual(environment.store.state(for: key.id)?.error, .noSubscription)
    }

    func test唤醒事件去抖后补刷全部Key() async throws {
        let context = try makeContext(useRealScheduler: true)
        defer { context.cleanUp() }
        _ = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        await context.fetcher.setResponse(.success(makeSnapshot()), for: "plan-main-0001")
        let environment = context.makeEnvironment()
        await environment.start()

        context.workspaceNotificationCenter.post(
            name: NSWorkspace.didWakeNotification,
            object: nil
        )
        await 等待条件 { context.timerScheduler.scheduledIntervals.count == 2 }
        context.timerScheduler.timer(at: 1).fire()
        await 等待条件 {
            await context.fetcher.requestCount(for: "plan-main-0001") == 2
        }

        let requestCount = await context.fetcher.requestCount(for: "plan-main-0001")
        XCTAssertEqual(requestCount, 2)
    }

    func test开启通知在应用生命周期内只请求一次授权() async throws {
        let context = try makeContext(notificationsEnabled: true)
        defer { context.cleanUp() }
        let environment = context.makeEnvironment()

        await environment.start()
        await environment.start()
        await environment.notificationsDidChange(enabled: true)
        await environment.notificationsDidChange(enabled: true)

        let authorizationRequestCount = await context.notificationSender.authorizationRequestCount
        XCTAssertEqual(authorizationRequestCount, 1)
    }

    func test通知关闭后重新启用会再次检查系统授权() async throws {
        let context = try makeContext(notificationsEnabled: true)
        defer { context.cleanUp() }
        let environment = context.makeEnvironment()

        await environment.start()
        await 等待条件 {
            await context.notificationSender.authorizationRequestCount == 1
        }

        await environment.notificationsDidChange(enabled: false)
        await environment.notificationsDidChange(enabled: true)
        await 等待条件 {
            await context.notificationSender.authorizationRequestCount == 2
        }

        let authorizationRequestCount = await context.notificationSender.authorizationRequestCount
        XCTAssertEqual(authorizationRequestCount, 2)
    }

    func test通知授权挂起不会阻塞启动完成与刷新调度() async throws {
        let suiteName = "AppLifecycleTests.authorization-blocked-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }
        let keychain = LifecycleKeychainFake()
        let repository = KeyRepository(defaults: defaults, localStore: keychain)
        let key = try repository.add(name: "主账号", secret: "plan-main-0001")
        let snapshot = makeSnapshot(percent: 96)
        let fetcher = ScriptedUsageFetcher(responses: ["plan-main-0001": .success(snapshot)])
        let blockingSender = BlockingAuthorizationNotificationSender()
        let notificationSender = AuthorizationCachingNotificationSender(sender: blockingSender)
        let settings = AppSettings(defaults: defaults)
        settings.notificationsEnabled = true
        let store = UsageStore(
            keyRepository: repository,
            localStore: keychain,
            apiClient: fetcher,
            cache: LifecycleUsageCache(),
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: notificationSender,
            defaults: defaults,
            notificationsEnabled: true,
            now: { Date(timeIntervalSince1970: 10_000) }
        )
        let scheduler = LifecycleRefreshSchedulerSpy()
        let environment = AppEnvironment(
            settings: settings,
            store: store,
            refreshScheduler: scheduler,
            loginItemManager: LifecycleLoginItemManager(),
            keyRepository: repository,
            notificationSender: notificationSender,
            applicationNotificationCenter: NotificationCenter()
        )
        var didStart = false

        let start = Task { @MainActor in
            await environment.start()
            didStart = true
        }
        await blockingSender.waitUntilAuthorizationRequested()

        await 等待条件 { didStart }
        XCTAssertTrue(didStart)
        XCTAssertEqual(environment.store.state(for: key.id)?.snapshot, snapshot)
        XCTAssertEqual(scheduler.startedMinutes, [5])

        await blockingSender.resolveAuthorization(true)
        await start.value
    }

    func test启动时设置显示系统实际登录启动状态() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let loginItemManager = EnabledLifecycleLoginItemManager()
        let settings = AppSettings(defaults: context.defaults)
        let store = UsageStore(
            keyRepository: context.repository,
            localStore: context.keychain,
            apiClient: context.fetcher,
            cache: context.cache,
            alertEvaluator: AlertEvaluator(defaults: context.defaults),
            notificationSender: context.notificationSender,
            defaults: context.defaults,
            notificationsEnabled: false,
            now: { Date(timeIntervalSince1970: 10_000) }
        )
        let environment = AppEnvironment(
            settings: settings,
            store: store,
            refreshScheduler: context.refreshScheduler,
            loginItemManager: loginItemManager,
            keyRepository: context.repository,
            notificationSender: context.notificationSender,
            applicationNotificationCenter: context.applicationNotificationCenter
        )

        await environment.start()

        XCTAssertTrue(settings.launchAtLogin)
    }

    func test并发授权检查共享同一个进行中请求() async throws {
        let sender = BlockingAuthorizationNotificationSender()
        let cachingSender = AuthorizationCachingNotificationSender(sender: sender)

        let first = Task { try await cachingSender.requestAuthorization() }
        await sender.waitUntilAuthorizationRequested()
        let second = Task { try await cachingSender.requestAuthorization() }
        await Task.yield()

        let authorizationRequestCount = await sender.authorizationRequestCount()
        XCTAssertEqual(authorizationRequestCount, 1)
        await sender.resolveAuthorization(true)
        let firstResult = try await first.value
        let secondResult = try await second.value
        XCTAssertTrue(firstResult)
        XCTAssertTrue(secondResult)
    }

    func test完成的授权结果不会被永久缓存() async throws {
        let sender = SequencedLifecycleNotificationSender(results: [false, true])
        let cachingSender = AuthorizationCachingNotificationSender(sender: sender)

        let firstResult = try await cachingSender.requestAuthorization()
        let secondResult = try await cachingSender.requestAuthorization()

        XCTAssertFalse(firstResult)
        XCTAssertTrue(secondResult)
        let authorizationRequestCount = await sender.authorizationRequestCount
        XCTAssertEqual(authorizationRequestCount, 2)
    }

    func test应用终止会停止刷新调度() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let environment = context.makeEnvironment()
        await environment.start()

        context.applicationNotificationCenter.post(
            name: NSApplication.willTerminateNotification,
            object: nil
        )
        await 等待条件 { context.scheduler.stopCount == 1 }

        XCTAssertEqual(context.scheduler.stopCount, 1)
    }

    func test匿名统计上报失败不影响启动与更新检查() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        _ = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        await context.fetcher.setResponse(.success(makeSnapshot()), for: "plan-main-0001")
        context.defaults.set(true, forKey: UsageAnalyticsPreference.enabledKey)

        let (session, registration) = URLProtocolStub.makeSession { _ in
            throw URLError(.timedOut)
        }
        let reporter = UsageAnalyticsReporter(
            defaults: context.defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Date(timeIntervalSince1970: 1_800_000_000) },
            installIDGenerator: { UUID() }
        )
        let service = LifecycleUpdateService(result: .none)
        let scheduler = LifecycleUpdateSchedulerSpy()
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: scheduler,
            usageAnalyticsReporter: reporter
        )
        defer { environment.stop() }

        await environment.start()
        await 等待条件 { registration.requestCount == 1 }
        await 等待条件 {
            context.defaults.object(forKey: UsageAnalyticsPreference.lastAttemptAtKey) != nil
        }
        await 等待条件 { await service.checkCount == 1 }

        XCTAssertEqual(registration.requestCount, 1)
        XCTAssertEqual(scheduler.startCount, 1)
        XCTAssertTrue(reporter.isEnabled)
        XCTAssertEqual(
            context.defaults.double(forKey: UsageAnalyticsPreference.lastAttemptAtKey),
            1_800_000_000,
            accuracy: 0.001
        )
        let next = UsageAnalyticsReporter(
            defaults: context.defaults,
            session: session,
            appVersion: "6.6.0",
            now: { Date(timeIntervalSince1970: 1_800_000_060) },
            installIDGenerator: { UUID() }
        )
        XCTAssertNil(next.start(), "失败后 24 小时内不重复上报")
        XCTAssertNil(environment.usageAnalyticsReporter.start(), "同一次运行不重复上报")
    }

    func test启动立即检查更新并启动六小时调度() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let service = LifecycleUpdateService(result: .none)
        let scheduler = LifecycleUpdateSchedulerSpy()
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: scheduler
        )

        await environment.start()
        await 等待条件 { await service.checkCount == 1 }

        XCTAssertEqual(scheduler.startCount, 1)
    }

    func test首次用量刷新挂起时更新检查与六小时调度已经启动() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        _ = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        await context.fetcher.setResponse(.suspended, for: "plan-main-0001")
        let service = LifecycleUpdateService(result: .none)
        let scheduler = LifecycleUpdateSchedulerSpy()
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: scheduler
        )

        let start = Task { @MainActor in await environment.start() }
        await context.fetcher.waitUntilRequested("plan-main-0001")
        await 等待条件 { await service.checkCount == 1 }

        let checkCount = await service.checkCount
        XCTAssertEqual(checkCount, 1)
        XCTAssertEqual(scheduler.startCount, 1)

        await context.fetcher.resume("plan-main-0001", with: .success(nil))
        await start.value
    }

    func test更新调度触发再次检查且停止时取消调度() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let service = LifecycleUpdateService(result: .none)
        let scheduler = LifecycleUpdateSchedulerSpy()
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: scheduler
        )

        await environment.start()
        await 等待条件 { await service.checkCount == 1 }
        scheduler.fireTick()
        await 等待条件 { await service.checkCount == 2 }
        environment.stop()

        XCTAssertEqual(scheduler.stopCount, 1)
    }

    func test停止会取消正在执行的首次更新检查并拒绝过期结果() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let update = AppUpdate(
            version: "1.2.0",
            releaseURL: try XCTUnwrap(URL(string: "https://example.com/release")),
            downloadURL: try XCTUnwrap(URL(string: "https://example.com/download")),
            notes: "修复问题"
        )
        let service = LifecycleControllableUpdateService()
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: LifecycleUpdateSchedulerSpy()
        )

        await environment.start()
        await service.waitUntilCheckCount(reaches: 1)
        XCTAssertEqual(environment.updateStatus, .checking)

        environment.stop()
        await 等待条件 { await service.cancellationCount == 1 }
        await service.resume(with: .success(update))
        await Task.yield()

        let cancellationCount = await service.cancellationCount
        XCTAssertEqual(cancellationCount, 1)
        XCTAssertEqual(environment.updateStatus, .idle)
    }

    func test停止会取消调度触发后正在执行的更新检查() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let service = LifecycleControllableUpdateService(immediateResults: [.success(nil)])
        let scheduler = LifecycleUpdateSchedulerSpy()
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: scheduler
        )

        await environment.start()
        await service.waitUntilCheckCount(reaches: 1)
        await 等待条件 { environment.updateStatus == .idle }
        scheduler.fireTick()
        await service.waitUntilCheckCount(reaches: 2)

        environment.stop()
        await 等待条件 { await service.cancellationCount == 1 }
        await service.resume(with: .success(nil))

        let cancellationCount = await service.cancellationCount
        XCTAssertEqual(cancellationCount, 1)
        XCTAssertEqual(scheduler.stopCount, 1)
        XCTAssertEqual(environment.updateStatus, .idle)
    }

    func test环境释放会取消正在执行的更新检查() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let service = LifecycleControllableUpdateService()
        weak var releasedEnvironment: AppEnvironment?
        var environment: AppEnvironment? = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: LifecycleUpdateSchedulerSpy()
        )
        releasedEnvironment = environment

        await environment?.start()
        await service.waitUntilCheckCount(reaches: 1)
        environment = nil
        await 等待条件 { await service.cancellationCount == 1 }

        let cancellationCount = await service.cancellationCount
        XCTAssertEqual(cancellationCount, 1)
        XCTAssertNil(releasedEnvironment)
        await service.resume(with: .success(nil))
    }

    func test后台检查失败时保留已有可安装更新() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let update = AppUpdate(
            version: "1.2.0",
            releaseURL: try XCTUnwrap(URL(string: "https://example.com/release")),
            downloadURL: try XCTUnwrap(URL(string: "https://example.com/download")),
            notes: "修复问题"
        )
        let service = LifecycleUpdateService(results: [
            .available(update),
            .failure(.unavailable("GitHub API 返回 HTTP 502"))
        ])
        let scheduler = LifecycleUpdateSchedulerSpy()
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: scheduler
        )

        await environment.start()
        await 等待条件 {
            await service.checkCount == 1 && environment.updateStatus == .available(update)
        }
        XCTAssertEqual(environment.updateStatus, .available(update))
        scheduler.fireTick()
        await 等待条件 {
            await service.checkCount == 2 && environment.updateStatus == .available(update)
        }

        XCTAssertEqual(environment.updateStatus, .available(update))
    }

    func test后台检查取消时保留已有可安装更新() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let update = AppUpdate(
            version: "1.2.0",
            releaseURL: try XCTUnwrap(URL(string: "https://example.com/release")),
            downloadURL: try XCTUnwrap(URL(string: "https://example.com/download")),
            notes: "修复问题"
        )
        let service = LifecycleUpdateService(results: [
            .available(update),
            .cancelled
        ])
        let scheduler = LifecycleUpdateSchedulerSpy()
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: scheduler
        )

        await environment.start()
        await 等待条件 {
            await service.checkCount == 1 && environment.updateStatus == .available(update)
        }
        XCTAssertEqual(environment.updateStatus, .available(update))
        scheduler.fireTick()
        await 等待条件 {
            await service.checkCount == 2 && environment.updateStatus == .available(update)
        }

        XCTAssertEqual(environment.updateStatus, .available(update))
    }

    func test更新检查失败会写入诊断日志() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let logger = LifecycleLogWriter()
        let environment = context.makeEnvironment(
            updateService: LifecycleUpdateService(result: .failure(.unavailable("GitHub API 返回 HTTP 502"))),
            updateCheckScheduler: LifecycleUpdateSchedulerSpy(),
            logWriter: logger
        )

        await environment.start()
        await 等待条件 {
            await logger.events.contains { $0.event == "update_check_failed" }
        }

        let events = await logger.events
        XCTAssertTrue(events.contains { $0.event == "update_check_failed" })
    }

    /// 自动检测（启动与六小时调度）失败不能打扰用户，只在日志里留痕。
    func test自动更新检查失败保持静默() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let logger = LifecycleLogWriter()
        let environment = context.makeEnvironment(
            updateService: LifecycleUpdateService(
                result: .failure(.unavailable("GitHub API 返回 HTTP 502"))
            ),
            updateCheckScheduler: LifecycleUpdateSchedulerSpy(),
            logWriter: logger
        )

        await environment.start()
        await 等待条件 {
            await logger.events.contains { $0.event == "update_check_failed" }
        }

        XCTAssertEqual(environment.updateStatus, .idle)
    }

    /// 手动检测失败必须给出具体原因，用户才知道是限流、断网还是服务端问题。
    func test手动更新检查失败时展示具体原因() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let environment = context.makeEnvironment(
            updateService: LifecycleUpdateService(
                result: .failure(.unavailable("GitHub API 返回 HTTP 502"))
            ),
            updateCheckScheduler: LifecycleUpdateSchedulerSpy()
        )

        await environment.checkForUpdates()

        XCTAssertEqual(
            environment.updateStatus,
            .failed("检查更新失败：GitHub API 返回 HTTP 502")
        )
    }

    /// 自动检测失败也不能覆盖用户上一次手动检测得到的原因。
    func test自动更新检查失败保留手动检测的原因() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let failure = LifecycleUpdateService.Result.failure(
            .unavailable("GitHub API 返回 HTTP 502")
        )
        let service = LifecycleUpdateService(results: [failure, failure, failure])
        let scheduler = LifecycleUpdateSchedulerSpy()
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: scheduler
        )

        // 启动时的自动检测失败保持静默。
        await environment.start()
        await 等待条件 { await service.checkCount == 1 }
        XCTAssertEqual(environment.updateStatus, .idle)

        // 手动检测失败把原因呈现给用户。
        await environment.checkForUpdates()
        await 等待条件 { await service.checkCount == 2 }
        XCTAssertEqual(
            environment.updateStatus,
            .failed("检查更新失败：GitHub API 返回 HTTP 502")
        )

        // 随后的自动检测失败不能抹掉刚才的原因。
        scheduler.fireTick()
        await 等待条件 { await service.checkCount == 3 }

        XCTAssertEqual(
            environment.updateStatus,
            .failed("检查更新失败：GitHub API 返回 HTTP 502")
        )
    }

    func test更新安装失败会写入诊断日志() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let logger = LifecycleLogWriter()
        let update = AppUpdate(
            version: "1.3.0",
            releaseURL: URL(string: "https://example.com/release")!,
            downloadURL: URL(string: "https://example.com/download")!,
            notes: ""
        )
        let environment = context.makeEnvironment(
            updateService: LifecycleUpdateService(result: .available(update)),
            updateCheckScheduler: LifecycleUpdateSchedulerSpy(),
            logWriter: logger
        )

        await environment.start()
        await 等待条件 { environment.updateStatus == .available(update) }
        await environment.installAvailableUpdate()

        let events = await logger.events
        XCTAssertTrue(events.contains { $0.event == "update_install_started" })
        XCTAssertTrue(events.contains { $0.event == "update_install_failed" })
    }

    func test更新包校验失败时展示明确错误且不尝试安装() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let logger = LifecycleLogWriter()
        let update = AppUpdate(
            version: "1.3.0",
            releaseURL: URL(string: "https://example.com/release")!,
            downloadURL: URL(string: "https://example.com/download")!,
            notes: ""
        )
        let service = LifecycleUpdateService(
            result: .available(update),
            downloadError: .verificationFailed("更新包 SHA-256 与发布摘要不一致")
        )
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: LifecycleUpdateSchedulerSpy(),
            logWriter: logger
        )

        await environment.start()
        await 等待条件 { environment.updateStatus == .available(update) }
        await environment.installAvailableUpdate()

        XCTAssertEqual(
            environment.updateStatus,
            .failed("更新包完整性校验失败：更新包 SHA-256 与发布摘要不一致。已取消安装，请前往 GitHub 手动下载")
        )
        let events = await logger.events
        XCTAssertTrue(events.contains { $0.event == "update_install_started" })
        XCTAssertTrue(events.contains { $0.event == "update_install_failed" })
    }

    func test停止与启动在通知让出执行器竞争时不会重新启动更新检查() async throws {
        let context = try makeContext(notificationsEnabled: true)
        defer { context.cleanUp() }
        let service = LifecycleUpdateService(result: .none)
        let scheduler = LifecycleUpdateSchedulerSpy()
        let yieldGate = LifecycleTaskYieldGate()
        let environment = context.makeEnvironment(
            updateService: service,
            updateCheckScheduler: scheduler,
            notificationTaskYield: { await yieldGate.yield() }
        )

        let start = Task { @MainActor in await environment.start() }
        await yieldGate.waitUntilYielded()
        environment.stop()
        await yieldGate.resume()
        await start.value

        XCTAssertEqual(scheduler.startCount, 1)
        XCTAssertEqual(scheduler.stopCount, 1)
        let checkCount = await service.checkCount
        XCTAssertEqual(checkCount, 1)
    }

    func test切换显示周期立即重新计算菜单栏且不发请求() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.repository.add(name: "主账号", secret: "plan-main-0001")
        try context.cache.save(makePeriodicSnapshot(), for: key.id)
        let environment = context.makeEnvironment()
        let state = try XCTUnwrap(environment.store.state(for: key.id))

        let fiveHourText = UsageFormatter.menuBarText(
            state: state,
            dimension: environment.settings.displayDimension
        )
        environment.settings.displayDimension = .weekly
        let weeklyText = UsageFormatter.menuBarText(
            state: state,
            dimension: environment.settings.displayDimension
        )

        let requestCount = await context.fetcher.requestCount(for: "plan-main-0001")
        XCTAssertEqual(fiveHourText, "20%")
        XCTAssertEqual(weeklyText, "60%")
        XCTAssertEqual(requestCount, 0)
    }

    func test通知点击凭证在状态栏未安装时暂存路由() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.repository.add(name: "主账号", secret: "plan-notify-route-0001")
        let environment = context.makeEnvironment()

        environment.presentCredentialFromNotification(key.id)

        XCTAssertEqual(environment.pendingSettingsCredentialID, key.id)
        XCTAssertTrue(environment.hasPendingNotificationPresentation)
        environment.presentPendingNotificationPresentationIfNeeded()
        XCTAssertEqual(environment.pendingSettingsCredentialID, key.id)
        XCTAssertTrue(environment.hasPendingNotificationPresentation)
    }

    func test通知点击凭证冷启动暂存并在状态栏安装后补发() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.repository.add(name: "主账号", secret: "plan-notify-cold-0001")
        let recorder = NotificationPresentationRecorder()
        recorder.hasStatusBarController = false
        let environment = context.makeEnvironment(
            notificationPresentationDependencies: recorder.dependencies
        )

        environment.presentCredentialFromNotification(key.id)

        XCTAssertTrue(environment.hasPendingNotificationPresentation)
        XCTAssertEqual(environment.pendingSettingsCredentialID, key.id)
        XCTAssertTrue(recorder.presentedCredentialIDs.isEmpty)
        XCTAssertEqual(recorder.settingsPresentationCount, 0)

        environment.presentPendingNotificationPresentationIfNeeded()
        XCTAssertTrue(environment.hasPendingNotificationPresentation)
        XCTAssertEqual(environment.pendingSettingsCredentialID, key.id)
        XCTAssertTrue(recorder.presentedCredentialIDs.isEmpty)

        recorder.hasStatusBarController = true
        environment.presentPendingNotificationPresentationIfNeeded()

        XCTAssertFalse(environment.hasPendingNotificationPresentation)
        XCTAssertEqual(environment.pendingSettingsCredentialID, key.id)
        XCTAssertEqual(recorder.presentedCredentialIDs, [key.id])
        XCTAssertEqual(recorder.settingsPresentationCount, 0)
    }

    func test通知点击空凭证冷启动暂存设置路由并在安装后补发() {
        let context: AppLifecycleTestContext
        do {
            context = try makeContext()
        } catch {
            XCTFail("无法创建上下文：\(error)")
            return
        }
        defer { context.cleanUp() }
        let recorder = NotificationPresentationRecorder()
        recorder.hasStatusBarController = false
        let environment = context.makeEnvironment(
            notificationPresentationDependencies: recorder.dependencies
        )

        environment.presentCredentialFromNotification(nil)

        XCTAssertTrue(environment.hasPendingNotificationPresentation)
        XCTAssertNil(environment.pendingSettingsCredentialID)
        XCTAssertEqual(recorder.settingsPresentationCount, 0)

        environment.presentPendingNotificationPresentationIfNeeded()
        XCTAssertTrue(environment.hasPendingNotificationPresentation)
        XCTAssertEqual(recorder.settingsPresentationCount, 0)

        recorder.hasStatusBarController = true
        environment.presentPendingNotificationPresentationIfNeeded()

        XCTAssertFalse(environment.hasPendingNotificationPresentation)
        XCTAssertNil(environment.pendingSettingsCredentialID)
        XCTAssertEqual(recorder.settingsPresentationCount, 1)
        XCTAssertTrue(recorder.presentedCredentialIDs.isEmpty)
    }

    func test状态栏已安装时通知点击凭证直接定位且未知凭证打开设置() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.repository.add(name: "主账号", secret: "plan-notify-hot-0001")
        let recorder = NotificationPresentationRecorder()
        recorder.hasStatusBarController = true
        let environment = context.makeEnvironment(
            notificationPresentationDependencies: recorder.dependencies
        )

        environment.presentCredentialFromNotification(key.id)

        XCTAssertFalse(environment.hasPendingNotificationPresentation)
        XCTAssertEqual(environment.pendingSettingsCredentialID, key.id)
        XCTAssertEqual(recorder.presentedCredentialIDs, [key.id])
        XCTAssertEqual(recorder.settingsPresentationCount, 0)

        environment.presentCredentialFromNotification(UUID())

        XCTAssertFalse(environment.hasPendingNotificationPresentation)
        XCTAssertEqual(recorder.presentedCredentialIDs, [key.id])
        XCTAssertEqual(recorder.settingsPresentationCount, 1)

        environment.presentCredentialFromNotification(nil)

        XCTAssertFalse(environment.hasPendingNotificationPresentation)
        XCTAssertEqual(recorder.settingsPresentationCount, 2)
        XCTAssertEqual(recorder.presentedCredentialIDs, [key.id])
    }

}

private extension AppLifecycleTests {
    func makeContext(
        notificationsEnabled: Bool = false,
        useRealScheduler: Bool = false
    ) throws -> AppLifecycleTestContext {
        let suiteName = "AppLifecycleTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        let keychain = LifecycleKeychainFake()
        let repository = KeyRepository(defaults: defaults, localStore: keychain)
        let cache = LifecycleUsageCache()
        let fetcher = LifecycleUsageFetcher()
        let notificationSender = LifecycleNotificationSender()
        let scheduler = LifecycleRefreshSchedulerSpy()
        let workspaceNotificationCenter = NotificationCenter()
        let timerScheduler = LifecycleTimerScheduler()
        let refreshScheduler: any RefreshScheduling
        if useRealScheduler {
            refreshScheduler = RefreshScheduler(
                timerScheduler: timerScheduler,
                workspaceNotificationCenter: workspaceNotificationCenter
            )
        } else {
            refreshScheduler = scheduler
        }
        return AppLifecycleTestContext(
            suiteName: suiteName,
            defaults: defaults,
            repository: repository,
            keychain: keychain,
            cache: cache,
            fetcher: fetcher,
            notificationSender: notificationSender,
            scheduler: scheduler,
            refreshScheduler: refreshScheduler,
            applicationNotificationCenter: NotificationCenter(),
            workspaceNotificationCenter: workspaceNotificationCenter,
            timerScheduler: timerScheduler,
            notificationsEnabled: notificationsEnabled
        )
    }

    func makeSnapshot(
        planName: String = "Pro",
        percent: Double = 20,
        fetchedAt: Date = Date(timeIntervalSince1970: 1_786_291_200)
    ) -> UsageSnapshot {
        UsageSnapshot(
            planName: planName,
            kind: .tokenPack,
            fiveHour: nil,
            weekly: nil,
            token: UsageMetric(
                used: Decimal(percent),
                limit: 100,
                remaining: Decimal(100 - percent),
                percent: percent,
                unit: .token,
                windowEnd: nil
            ),
            allowedModels: [],
            fetchedAt: fetchedAt
        )
    }

    func makePeriodicSnapshot() -> UsageSnapshot {
        UsageSnapshot(
            planName: "Pro",
            kind: .periodic,
            fiveHour: UsageMetric(
                used: 20,
                limit: 100,
                remaining: 80,
                percent: 20,
                unit: .usd,
                windowEnd: Date(timeIntervalSince1970: 1_786_294_800)
            ),
            weekly: UsageMetric(
                used: 60,
                limit: 100,
                remaining: 40,
                percent: 60,
                unit: .usd,
                windowEnd: Date(timeIntervalSince1970: 1_786_896_000)
            ),
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1_786_291_200)
        )
    }

    func 等待条件(
        timeout: TimeInterval = 1,
        _ condition: @escaping @MainActor () async -> Bool
    ) async {
        let deadline = Date().addingTimeInterval(timeout)
        while !(await condition()), Date() < deadline {
            await Task.yield()
        }
    }
}

@MainActor
private struct AppLifecycleTestContext {
    let suiteName: String
    let defaults: UserDefaults
    let repository: KeyRepository
    let keychain: LifecycleKeychainFake
    let cache: LifecycleUsageCache
    let fetcher: LifecycleUsageFetcher
    let notificationSender: LifecycleNotificationSender
    let scheduler: LifecycleRefreshSchedulerSpy
    let refreshScheduler: any RefreshScheduling
    let applicationNotificationCenter: NotificationCenter
    let workspaceNotificationCenter: NotificationCenter
    let timerScheduler: LifecycleTimerScheduler
    let notificationsEnabled: Bool
    let preferenceStore = UsagePreferenceStore()

    func makeEnvironment() -> AppEnvironment {
        makeEnvironment(
            updateService: NoUpdateService(),
            updateCheckScheduler: LifecycleUpdateSchedulerSpy()
        )
    }

    func makeEnvironment(providerRegistry: ProviderRegistry) -> AppEnvironment {
        makeEnvironment(
            updateService: NoUpdateService(),
            updateCheckScheduler: LifecycleUpdateSchedulerSpy(),
            providerRegistry: providerRegistry
        )
    }

    func makeEnvironment(
        notificationPresentationDependencies: NotificationPresentationDependencies
    ) -> AppEnvironment {
        makeEnvironment(
            updateService: NoUpdateService(),
            updateCheckScheduler: LifecycleUpdateSchedulerSpy(),
            notificationPresentationDependencies: notificationPresentationDependencies
        )
    }

    func makeEnvironment(
        updateService: any UpdateChecking,
        updateCheckScheduler: any UpdateCheckScheduling,
        notificationTaskYield: @escaping @Sendable () async -> Void = { await Task.yield() },
        logWriter: any AppLogWriting = NoopAppLogWriter(),
        providerRegistry: ProviderRegistry? = nil,
        autoUpdateEnabled: Bool = false,
        usageAnalyticsReporter: UsageAnalyticsReporter? = nil,
        notificationPresentationDependencies: NotificationPresentationDependencies = .live
    ) -> AppEnvironment {
        defaults.set(autoUpdateEnabled, forKey: AutoUpdatePreference.defaultsKey)
        let settings = AppSettings(defaults: defaults)
        settings.notificationsEnabled = notificationsEnabled
        let store = UsageStore(
            keyRepository: repository,
            localStore: keychain,
            apiClient: fetcher,
            cache: cache,
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: notificationSender,
            defaults: defaults,
            refreshMinutes: settings.refreshMinutes,
            notificationsEnabled: settings.notificationsEnabled,
            usagePreferencesProvider: { id in
                settings.usagePreferences(for: id)
            },
            setUsagePreferencesHandler: { preferences, id in
                settings.setUsagePreferences(preferences, for: id)
            },
            metricCapabilitiesProvider: { _ in [] },
            providerRegistry: providerRegistry,
            now: { Date(timeIntervalSince1970: 10_000) }
        )
        return AppEnvironment(
            settings: settings,
            store: store,
            refreshScheduler: refreshScheduler,
            loginItemManager: LifecycleLoginItemManager(),
            keyRepository: repository,
            notificationSender: notificationSender,
            applicationNotificationCenter: applicationNotificationCenter,
            updateService: updateService,
            updateCheckScheduler: updateCheckScheduler,
            notificationTaskYield: notificationTaskYield,
            logWriter: logWriter,
            providerRegistry: providerRegistry,
            updatePreferences: AppUpdatePreferences(defaults: defaults),
            usageAnalyticsReporter: usageAnalyticsReporter
                ?? UsageAnalyticsReporter(defaults: defaults, logWriter: logWriter),
            notificationPresentationDependencies: notificationPresentationDependencies
        )
    }

    func cleanUp() {
        defaults.removePersistentDomain(forName: suiteName)
    }
}

@MainActor
private final class NotificationPresentationRecorder: @unchecked Sendable {
    var hasStatusBarController = false
    var presentedCredentialIDs: [UUID] = []
    var settingsPresentationCount = 0

    var dependencies: NotificationPresentationDependencies {
        NotificationPresentationDependencies(
            hasStatusBarController: { self.hasStatusBarController },
            presentSettings: { self.settingsPresentationCount += 1 },
            presentCredential: { self.presentedCredentialIDs.append($0) }
        )
    }
}

private actor LifecycleUsageFetcher: UsageFetching {
    enum Response: Sendable {
        case success(UsageSnapshot?)
        case failure(UsageAPIError)
        case suspended
    }

    private var responses: [String: Response] = [:]
    private var requestCounts: [String: Int] = [:]
    private var continuations: [String: [CheckedContinuation<Result<UsageSnapshot?, UsageAPIError>, Never>]] = [:]

    func setResponse(_ response: Response, for secret: String) {
        responses[secret] = response
    }

    func fetchUsage(apiKey: String, now: Date) async throws -> UsageSnapshot? {
        requestCounts[apiKey, default: 0] += 1
        switch responses[apiKey] ?? .failure(.invalidResponse) {
        case let .success(snapshot):
            return snapshot
        case let .failure(error):
            throw error
        case .suspended:
            let result = await withCheckedContinuation { continuation in
                continuations[apiKey, default: []].append(continuation)
            }
            return try result.get()
        }
    }

    func requestCount(for secret: String) -> Int {
        requestCounts[secret, default: 0]
    }

    func waitUntilRequested(_ secret: String) async {
        while requestCounts[secret, default: 0] == 0 {
            await Task.yield()
        }
    }

    func resume(
        _ secret: String,
        with result: Result<UsageSnapshot?, UsageAPIError>
    ) {
        let pending = continuations.removeValue(forKey: secret) ?? []
        pending.forEach { $0.resume(returning: result) }
    }
}

private final class LifecycleKeychainFake: CredentialStoring, @unchecked Sendable {
    private let lock = NSLock()
    private var secrets: [UUID: String] = [:]

    func save(_ secret: String, for id: UUID) throws {
        lock.withLock { secrets[id] = secret }
    }

    func read(for id: UUID) throws -> String? {
        lock.withLock { secrets[id] }
    }

    func delete(for id: UUID) throws {
        _ = lock.withLock { secrets.removeValue(forKey: id) }
    }
}

private final class LifecycleUsageCache: UsageCaching, @unchecked Sendable {
    private let lock = NSLock()
    private var snapshots: [UUID: UsageSnapshot] = [:]

    func load(for keyID: UUID) throws -> UsageSnapshot? {
        lock.withLock { snapshots[keyID] }
    }

    func save(_ snapshot: UsageSnapshot, for keyID: UUID) throws {
        lock.withLock { snapshots[keyID] = snapshot }
    }

    func delete(for keyID: UUID) throws {
        _ = lock.withLock { snapshots.removeValue(forKey: keyID) }
    }
}

private actor LifecycleNotificationSender: NotificationSending {
    private(set) var authorizationRequestCount = 0
    private var alerts: [UsageAlert] = []

    func requestAuthorization() async throws -> Bool {
        authorizationRequestCount += 1
        return true
    }

    func send(_ alert: UsageAlert) async throws {
        alerts.append(alert)
    }

    func sentAlerts() -> [UsageAlert] {
        alerts
    }
}

private actor SequencedLifecycleNotificationSender: NotificationSending {
    private var results: [Bool]
    private(set) var authorizationRequestCount = 0

    init(results: [Bool]) {
        self.results = results
    }

    func requestAuthorization() async throws -> Bool {
        authorizationRequestCount += 1
        return results.removeFirst()
    }

    func send(_: UsageAlert) async throws {}
}

@MainActor
private final class LifecycleRefreshSchedulerSpy: RefreshScheduling {
    private(set) var startedMinutes: [Int] = []
    private(set) var rescheduledMinutes: [Int] = []
    private(set) var stopCount = 0
    private var tick: (@Sendable () -> Void)?

    func start(minutes: Int, onTick: @escaping @Sendable () -> Void) {
        startedMinutes.append(minutes)
        tick = onTick
    }

    func reschedule(minutes: Int) {
        rescheduledMinutes.append(minutes)
    }

    func stop() {
        stopCount += 1
        tick = nil
    }

    func fireTick() {
        tick?()
    }
}

private actor LifecycleUpdateService: UpdateChecking {
    enum Result: Sendable {
        case none
        case available(AppUpdate)
        case failure(UpdateServiceError)
        case cancelled
    }

    private var results: [Result]
    private let downloadError: UpdateServiceError?
    private(set) var checkCount = 0

    init(result: Result, downloadError: UpdateServiceError? = nil) {
        results = [result]
        self.downloadError = downloadError
    }

    init(results: [Result], downloadError: UpdateServiceError? = nil) {
        self.results = results
        self.downloadError = downloadError
    }

    func checkForUpdate() async throws -> AppUpdate? {
        checkCount += 1
        switch results.isEmpty ? .none : results.removeFirst() {
        case .none:
            return nil
        case let .available(update):
            return update
        case let .failure(error):
            throw error
        case .cancelled:
            throw CancellationError()
        }
    }

    func download(
        _: AppUpdate,
        progress: @escaping @Sendable (Double?) async -> Void
    ) async throws -> URL {
        if let downloadError {
            throw downloadError
        }
        throw UpdateServiceError.unavailable("更新服务未配置")
    }

    func fetchReleaseHistory() async throws -> [AppReleaseHistoryItem] { [] }
}

private actor LifecycleLogWriter: AppLogWriting {
    struct Event: Sendable {
        let level: AppLogLevel
        let event: String
        let details: String?
    }

    private(set) var events: [Event] = []

    func log(level: AppLogLevel, event: String, details: String?) async {
        events.append(Event(level: level, event: event, details: details))
    }

    func recentText(maxCharacters: Int) async -> String {
        ""
    }
}

private actor LifecycleControllableUpdateService: UpdateChecking {
    private var immediateResults: [Result<AppUpdate?, Error>]
    private var continuation: CheckedContinuation<AppUpdate?, Error>?
    private(set) var checkCount = 0
    private(set) var cancellationCount = 0

    init(immediateResults: [Result<AppUpdate?, Error>] = []) {
        self.immediateResults = immediateResults
    }

    func checkForUpdate() async throws -> AppUpdate? {
        checkCount += 1
        if !immediateResults.isEmpty {
            return try immediateResults.removeFirst().get()
        }
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                self.continuation = continuation
            }
        } onCancel: {
            Task { await self.recordCancellation() }
        }
    }

    func download(
        _: AppUpdate,
        progress: @escaping @Sendable (Double?) async -> Void
    ) async throws -> URL {
        throw UpdateServiceError.unavailable("更新服务未配置")
    }

    func fetchReleaseHistory() async throws -> [AppReleaseHistoryItem] { [] }

    func waitUntilCheckCount(reaches expectedCount: Int) async {
        while checkCount < expectedCount {
            await Task.yield()
        }
    }

    func resume(with result: Result<AppUpdate?, Error>) {
        continuation?.resume(with: result)
        continuation = nil
    }

    private func recordCancellation() {
        cancellationCount += 1
    }
}

private actor LifecycleTaskYieldGate {
    private var yieldContinuation: CheckedContinuation<Void, Never>?
    private var yieldedWaiters: [CheckedContinuation<Void, Never>] = []

    func yield() async {
        let waiters = yieldedWaiters
        yieldedWaiters.removeAll()
        waiters.forEach { $0.resume() }
        await withCheckedContinuation { continuation in
            yieldContinuation = continuation
        }
    }

    func waitUntilYielded() async {
        guard yieldContinuation == nil else { return }
        await withCheckedContinuation { continuation in
            yieldedWaiters.append(continuation)
        }
    }

    func resume() {
        yieldContinuation?.resume()
        yieldContinuation = nil
    }
}

@MainActor
private final class LifecycleUpdateSchedulerSpy: UpdateCheckScheduling {
    private(set) var startCount = 0
    private(set) var stopCount = 0
    private var tick: (@Sendable () -> Void)?

    func start(onTick: @escaping @Sendable () -> Void) {
        startCount += 1
        tick = onTick
    }

    func stop() {
        stopCount += 1
        tick = nil
    }

    func fireTick() {
        tick?()
    }
}

private final class LifecycleTimerScheduler: TimerScheduling, @unchecked Sendable {
    private let lock = NSLock()
    private var scheduled: [(TimeInterval, LifecycleTimer)] = []

    var scheduledIntervals: [TimeInterval] {
        lock.withLock { scheduled.map(\.0) }
    }

    func schedule(
        every seconds: TimeInterval,
        tolerance: TimeInterval,
        action: @escaping @Sendable () -> Void
    ) -> any CancellableTimer {
        let timer = LifecycleTimer(action: action)
        lock.withLock { scheduled.append((seconds, timer)) }
        return timer
    }

    func scheduleOneShot(
        after seconds: TimeInterval,
        action: @escaping @Sendable () -> Void
    ) -> any CancellableTimer {
        schedule(every: seconds, tolerance: 0, action: action)
    }

    func timer(at index: Int) -> LifecycleTimer {
        lock.withLock { scheduled[index].1 }
    }
}

private final class LifecycleTimer: CancellableTimer, @unchecked Sendable {
    private let action: @Sendable () -> Void

    init(action: @escaping @Sendable () -> Void) {
        self.action = action
    }

    func cancel() {}

    func fire() {
        action()
    }
}

private struct LifecycleLoginItemManager: LoginItemManaging {
    var isEnabled: Bool { false }

    func setEnabled(_ enabled: Bool) throws {}
}

private final class EnabledLifecycleLoginItemManager: LoginItemManaging, @unchecked Sendable {
    var isEnabled = true

    func setEnabled(_ enabled: Bool) throws {
        isEnabled = enabled
    }
}
