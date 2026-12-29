import Foundation
import XCTest
@testable import RoutinUsage

@MainActor
final class UsageStoreTests: XCTestCase {
    func test首次加载恢复缓存并按最后成功时间判断过期() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.addKey(name: "主账号", secret: "plan-cache-0001")
        let cached = makeSnapshot(planName: "缓存版", fetchedAt: context.now.addingTimeInterval(-600))
        try context.cache.save(cached, for: key.id)

        let store = context.makeStore(refreshMinutes: 5)

        XCTAssertEqual(store.state(for: key.id)?.snapshot, cached)
        XCTAssertEqual(store.state(for: key.id)?.lastSuccessAt, cached.fetchedAt)
        XCTAssertTrue(store.state(for: key.id)?.isStale == true)
    }

    func test刷新设置变化不会把新鲜缓存的网络错误误标为过期() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.addKey(name: "主账号", secret: "plan-settings-fresh-0001")
        let cached = makeSnapshot(planName: "缓存版", fetchedAt: context.now.addingTimeInterval(-30))
        try context.cache.save(cached, for: key.id)
        let store = context.makeStore(fetcher: ScriptedUsageFetcher(responses: [
            "plan-settings-fresh-0001": .failure(.transport)
        ]))

        await store.refresh(keyID: key.id)
        XCTAssertEqual(store.state(for: key.id)?.error, .network)
        XCTAssertFalse(store.state(for: key.id)?.isStale == true)

        store.updateSettings(
            refreshMinutes: 1,
            notificationsEnabled: true
        )

        XCTAssertFalse(store.state(for: key.id)?.isStale == true)
    }

    func test刷新全部时单个Key失败不阻塞其他Key() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let success = try context.addKey(name: "成功", secret: "plan-success-0001")
        let failure = try context.addKey(name: "失败", secret: "plan-failure-0002")
        let fresh = makeSnapshot(planName: "Pro", fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [
            "plan-success-0001": .success(fresh),
            "plan-failure-0002": .failure(.transport)
        ])
        let store = context.makeStore(fetcher: fetcher)

        await store.refreshAll()

        XCTAssertEqual(store.state(for: success.id)?.snapshot?.planName, "Pro")
        XCTAssertEqual(store.state(for: failure.id)?.error, .network)
        XCTAssertFalse(store.isRefreshing)
    }

    func test刷新全部时最多四个Key并发请求() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secrets = (1...6).map { String(format: "plan-concurrency-%02d", $0) }
        for (index, secret) in secrets.enumerated() {
            _ = try context.addKey(name: "账号\(index)", secret: secret)
        }
        let fetcher = ConcurrencyTrackingUsageFetcher()
        let store = context.makeStore(fetcher: fetcher)

        await store.refreshAll()
        let maximum = await fetcher.maximumConcurrentCount
        XCTAssertEqual(maximum, 4)
    }

    func test首个Key失效后批量刷新跳过该Key但继续刷新其他Key() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let invalidKey = try context.addKey(name: "失效", secret: "plan-invalid-first-0001")
        let activeKey = try context.addKey(name: "正常", secret: "plan-active-second-0002")
        let fresh = makeSnapshot(planName: "Pro", fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [
            "plan-invalid-first-0001": .failure(.invalidKey),
            "plan-active-second-0002": .success(fresh)
        ])
        let store = context.makeStore(fetcher: fetcher)

        await store.refreshAll()
        await store.refreshAll()

        let invalidRequestCount = await fetcher.requestCount(for: "plan-invalid-first-0001")
        let activeRequestCount = await fetcher.requestCount(for: "plan-active-second-0002")
        XCTAssertEqual(store.state(for: invalidKey.id)?.error, .invalidKey)
        XCTAssertEqual(store.state(for: activeKey.id)?.snapshot, fresh)
        XCTAssertEqual(invalidRequestCount, 1)
        XCTAssertEqual(activeRequestCount, 2)
    }

    func test禁用Key不显示不刷新() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let disabledKey = try context.addKey(name: "禁用", secret: "plan-disabled-0001")
        let enabledKey = try context.addKey(name: "启用", secret: "plan-enabled-0002")
        let fetcher = ScriptedUsageFetcher(responses: [
            "plan-disabled-0001": .success(makeSnapshot(planName: "禁用数据", fetchedAt: context.now)),
            "plan-enabled-0002": .success(makeSnapshot(planName: "启用数据", fetchedAt: context.now))
        ])
        let store = context.makeStore(fetcher: fetcher)

        try store.setKeyEnabled(disabledKey.id, enabled: false)
        await store.refreshAll()

        let disabledRequestCount = await fetcher.requestCount(for: "plan-disabled-0001")
        let enabledRequestCount = await fetcher.requestCount(for: "plan-enabled-0002")
        XCTAssertEqual(store.visibleKeyIDs, [enabledKey.id])
        XCTAssertEqual(disabledRequestCount, 0)
        XCTAssertEqual(enabledRequestCount, 1)
    }

    func test成功刷新覆盖缓存并只对成功快照发送通知() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.addKey(name: "主账号", secret: "plan-success-0001")
        let failedKey = try context.addKey(name: "失败账号", secret: "plan-failure-0002")
        let emptyKey = try context.addKey(name: "空账号", secret: "plan-empty-0003")
        let cached = makeSnapshot(planName: "旧缓存", fetchedAt: context.now.addingTimeInterval(-600))
        let failedCache = makeSnapshot(
            planName: "失败缓存",
            percent: 96,
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        let fresh = makeSnapshot(planName: "Pro", percent: 96, fetchedAt: context.now)
        try context.cache.save(cached, for: key.id)
        try context.cache.save(failedCache, for: failedKey.id)
        let fetcher = ScriptedUsageFetcher(responses: [
            "plan-success-0001": .success(fresh),
            "plan-failure-0002": .failure(.transport),
            "plan-empty-0003": .success(nil)
        ])
        let store = context.makeStore(
            fetcher: fetcher,
            notificationsEnabled: true
        )

        await store.refreshAll()

        XCTAssertEqual(try context.cache.load(for: key.id), fresh)
        XCTAssertEqual(store.state(for: key.id)?.snapshot, fresh)
        XCTAssertEqual(store.state(for: key.id)?.lastSuccessAt, context.now)
        XCTAssertFalse(store.state(for: key.id)?.isStale == true)
        let didSendAlert = await waitUntilAsync {
            await context.sender.sentAlerts().count == 1
        }
        XCTAssertTrue(didSendAlert)
        let alerts = await context.sender.sentAlerts()
        XCTAssertEqual(alerts.map(\.keyID), [key.id])
        XCTAssertEqual(store.state(for: failedKey.id)?.snapshot, failedCache)
        XCTAssertEqual(store.state(for: emptyKey.id)?.error, .noSubscription)
    }

    func test失败刷新保留仍新鲜的缓存但不标记为过期() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.addKey(name: "主账号", secret: "plan-offline-0001")
        let cached = makeSnapshot(planName: "缓存版", fetchedAt: context.now.addingTimeInterval(-30))
        try context.cache.save(cached, for: key.id)
        let fetcher = ScriptedUsageFetcher(responses: ["plan-offline-0001": .failure(.transport)])
        let store = context.makeStore(fetcher: fetcher)

        await store.refresh(keyID: key.id)

        XCTAssertEqual(store.state(for: key.id)?.snapshot, cached)
        XCTAssertEqual(try context.cache.load(for: key.id), cached)
        XCTAssertEqual(store.state(for: key.id)?.error, .network)
        XCTAssertFalse(store.state(for: key.id)?.isStale == true)
    }

    func test失败刷新保留过期缓存并标记为过期() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.addKey(name: "主账号", secret: "plan-offline-stale-0001")
        let cached = makeSnapshot(planName: "缓存版", fetchedAt: context.now.addingTimeInterval(-600))
        try context.cache.save(cached, for: key.id)
        let fetcher = ScriptedUsageFetcher(responses: [
            "plan-offline-stale-0001": .failure(.transport)
        ])
        let store = context.makeStore(fetcher: fetcher)

        await store.refresh(keyID: key.id)

        XCTAssertEqual(store.state(for: key.id)?.snapshot, cached)
        XCTAssertEqual(store.state(for: key.id)?.error, .network)
        XCTAssertTrue(store.state(for: key.id)?.isStale == true)
    }

    func test空响应显示无可用订阅() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.addKey(name: "主账号", secret: "plan-empty-0001")
        let fetcher = ScriptedUsageFetcher(responses: ["plan-empty-0001": .success(nil)])
        let store = context.makeStore(fetcher: fetcher)

        await store.refresh(keyID: key.id)

        XCTAssertNil(store.state(for: key.id)?.snapshot)
        XCTAssertEqual(store.state(for: key.id)?.error, .noSubscription)
        XCTAssertEqual(store.state(for: key.id)?.lastSuccessAt, context.now)
        XCTAssertFalse(store.state(for: key.id)?.isStale == true)
    }

    func test未授权响应显示Key无效且不泄露密钥() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-sensitive-value"
        let key = try context.addKey(name: "主账号", secret: secret)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .failure(.server(statusCode: 401))])
        let store = context.makeStore(fetcher: fetcher)

        await store.refresh(keyID: key.id)

        XCTAssertEqual(store.state(for: key.id)?.error, .invalidKey)
        XCTAssertFalse(String(describing: store.state(for: key.id)).contains(secret))
    }

    func test供应商原始错误信息保留用于失败详情() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.repository.add(
            name: "小米 MiMo",
            secret: "sk-test-key",
            providerID: .xiaomi,
            credentialKind: .bearerAPIKey,
            metadata: ["usageKind": "api"]
        )
        let providerRegistry = ProviderRegistry(providers: [ProviderMessageUsageProvider()])
        let store = context.makeStore(providerRegistry: providerRegistry)

        await store.refresh(keyID: key.id)

        let state = try XCTUnwrap(store.state(for: key.id))
        XCTAssertEqual(state.error, .invalidKey)
        XCTAssertEqual(state.failureMessage, "小米 MiMo：未登录")
        XCTAssertTrue(
            UsageFormatter.refreshFailureTooltip(state: state)
                .contains("小米 MiMo：未登录")
        )
    }

    func testOpenDesign认证失败保留无效Key分类并展示新文案() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.repository.add(
            name: "OpenDesign",
            secret: "vela_ctrl_test-key",
            providerID: .opendesign,
            credentialKind: .apiKey,
            metadata: [:]
        )
        let providerRegistry = ProviderRegistry(providers: [UnauthorizedMessageUsageProvider()])
        let store = context.makeStore(providerRegistry: providerRegistry)

        await store.refresh(keyID: key.id)

        let state = try XCTUnwrap(store.state(for: key.id))
        XCTAssertEqual(state.error, .invalidKey)
        XCTAssertEqual(state.failureMessage, openDesignUnauthorizedTestMessage)
        XCTAssertTrue(state.failureIsAuthentication)
        XCTAssertTrue(
            UsageFormatter.refreshFailureTooltip(state: state)
                .contains(openDesignUnauthorizedTestMessage)
        )
    }

    func test无效凭证失败仍按认证失败处理并映射无效Key() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.addKey(name: "Routin", secret: "plan-invalid-credential-0001")
        let providerRegistry = ProviderRegistry(providers: [InvalidCredentialUsageProvider()])
        let store = context.makeStore(providerRegistry: providerRegistry)

        await store.refresh(keyID: key.id)

        let state = try XCTUnwrap(store.state(for: key.id))
        XCTAssertEqual(state.error, .invalidKey)
        XCTAssertTrue(state.failureIsAuthentication)
        XCTAssertEqual(state.failureMessage, "凭证字段不完整，请检查输入")
    }

    func test重复刷新同一Key只创建一个请求() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-controlled-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .suspended])
        let store = context.makeStore(fetcher: fetcher)

        let first = Task { await store.refresh(keyID: key.id) }
        await fetcher.waitUntilRequested(secret)
        await store.refresh(keyID: key.id)

        let requestCount = await fetcher.requestCount(for: secret)
        XCTAssertEqual(requestCount, 1)
        XCTAssertTrue(store.state(for: key.id)?.isRefreshing == true)
        await fetcher.resume(secret, with: .success(makeSnapshot(planName: "Pro", fetchedAt: context.now)))
        await first.value
        XCTAssertFalse(store.state(for: key.id)?.isRefreshing == true)
    }

    func test取消刷新只清理刷新标记并保留缓存状态() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-cancelled-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeSnapshot(planName: "缓存版", fetchedAt: context.now.addingTimeInterval(-60))
        try context.cache.save(cached, for: key.id)
        let fetcher = CancellationAwareUsageFetcher()
        let store = context.makeStore(fetcher: fetcher)

        let refresh = Task { await store.refresh(keyID: key.id) }
        await fetcher.waitUntilRequested(secret)
        refresh.cancel()
        await refresh.value

        XCTAssertEqual(store.state(for: key.id)?.snapshot, cached)
        XCTAssertNil(store.state(for: key.id)?.error)
        XCTAssertFalse(store.state(for: key.id)?.isRefreshing == true)
        XCTAssertFalse(store.isRefreshing)
        XCTAssertEqual(try context.cache.load(for: key.id), cached)
    }

    func test已有网络错误时取消下一次刷新会完整保留旧状态() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-cancelled-preserves-error-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeSnapshot(planName: "缓存版", fetchedAt: context.now.addingTimeInterval(-60))
        try context.cache.save(cached, for: key.id)
        let fetcher = CancellationAwareUsageFetcher(initialFailureCount: 1)
        let store = context.makeStore(fetcher: fetcher)

        await store.refresh(keyID: key.id)
        XCTAssertEqual(store.state(for: key.id)?.error, .network)

        let refresh = Task { await store.refresh(keyID: key.id) }
        await fetcher.waitUntilRequested(secret, count: 2)
        refresh.cancel()
        await refresh.value

        XCTAssertEqual(store.state(for: key.id)?.snapshot, cached)
        XCTAssertEqual(store.state(for: key.id)?.lastSuccessAt, cached.fetchedAt)
        XCTAssertEqual(store.state(for: key.id)?.error, .network)
        XCTAssertFalse(store.state(for: key.id)?.isStale == true)
        XCTAssertFalse(store.state(for: key.id)?.isRefreshing == true)
        XCTAssertFalse(store.isRefreshing)
        XCTAssertEqual(try context.cache.load(for: key.id), cached)
    }

    func test取消后Fetcher忽略取消并返回成功时不合并结果() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-cancelled-success-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeSnapshot(planName: "缓存版", fetchedAt: context.now.addingTimeInterval(-60))
        let unexpected = makeSnapshot(planName: "不应合并", fetchedAt: context.now)
        try context.cache.save(cached, for: key.id)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .suspended])
        let store = context.makeStore(fetcher: fetcher)

        let refresh = Task { await store.refresh(keyID: key.id) }
        await fetcher.waitUntilRequested(secret)
        refresh.cancel()
        await fetcher.resume(secret, with: .success(unexpected))
        await refresh.value

        XCTAssertEqual(store.state(for: key.id)?.snapshot, cached)
        XCTAssertNil(store.state(for: key.id)?.error)
        XCTAssertFalse(store.state(for: key.id)?.isRefreshing == true)
        XCTAssertFalse(store.isRefreshing)
        XCTAssertEqual(try context.cache.load(for: key.id), cached)
    }

    func test取消后Fetcher忽略取消并返回业务错误时不合并结果() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-cancelled-failure-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeSnapshot(planName: "缓存版", fetchedAt: context.now.addingTimeInterval(-60))
        try context.cache.save(cached, for: key.id)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .suspended])
        let store = context.makeStore(fetcher: fetcher)

        let refresh = Task { await store.refresh(keyID: key.id) }
        await fetcher.waitUntilRequested(secret)
        refresh.cancel()
        await fetcher.resume(secret, with: .failure(.transport))
        await refresh.value

        XCTAssertEqual(store.state(for: key.id)?.snapshot, cached)
        XCTAssertNil(store.state(for: key.id)?.error)
        XCTAssertFalse(store.state(for: key.id)?.isRefreshing == true)
        XCTAssertFalse(store.isRefreshing)
        XCTAssertEqual(try context.cache.load(for: key.id), cached)
    }

    func test通知发送挂起时其他Key仍及时发布刷新结果() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let blockedSecret = "plan-notification-blocked-0001"
        let otherSecret = "plan-notification-other-0002"
        let blockedKey = try context.addKey(name: "通知挂起", secret: blockedSecret)
        let otherKey = try context.addKey(name: "正常账号", secret: otherSecret)
        let blockedSnapshot = makeSnapshot(planName: "高用量", percent: 96, fetchedAt: context.now)
        let otherSnapshot = makeSnapshot(planName: "普通用量", fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [
            blockedSecret: .success(blockedSnapshot),
            otherSecret: .suspended
        ])
        let sender = BlockingNotificationSender(blockedKeyID: blockedKey.id)
        let store = context.makeStore(
            fetcher: fetcher,
            notificationSender: sender,
            notificationsEnabled: true
        )

        let refresh = Task { await store.refreshAll() }
        await fetcher.waitUntilRequested(otherSecret)
        let releaseOtherRequest = Task { @MainActor in
            while true {
                let notificationStarted = await sender.isSending(keyID: blockedKey.id)
                let blockedResultPublished = store.state(for: blockedKey.id)?.snapshot == blockedSnapshot
                    && store.state(for: blockedKey.id)?.isRefreshing == false
                if notificationStarted || blockedResultPublished {
                    await fetcher.resume(otherSecret, with: .success(otherSnapshot))
                    return
                }
                await Task.yield()
            }
        }
        await sender.waitUntilSending(keyID: blockedKey.id)
        await releaseOtherRequest.value

        let didPublishOtherKey = await waitUntil {
            store.state(for: otherKey.id)?.snapshot == otherSnapshot
        }
        XCTAssertTrue(didPublishOtherKey)
        XCTAssertFalse(store.state(for: otherKey.id)?.isRefreshing == true)
        XCTAssertFalse(store.isRefreshing)

        await sender.resume(keyID: blockedKey.id)
        await refresh.value
    }

    func test刷新成功时生成默认规则并按规则发送通知() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.addKey(name: "主账号", secret: "plan-rules-0001")
        let snapshot = makeSnapshot(planName: "高用量", percent: 96, fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [
            "plan-rules-0001": .success(snapshot)
        ])
        let storedPreferences = UsagePreferenceStore()
        let store = context.makeStore(
            fetcher: fetcher,
            notificationsEnabled: true,
            usagePreferences: { _ in .defaultValue },
            setUsagePreferences: { preferences, keyID in
                storedPreferences.preferences[keyID] = preferences
            },
            metricCapabilities: { _ in [] }
        )

        await store.refreshAll()

        _ = await waitUntilAsync {
            await !(context.sender.sentAlerts().isEmpty)
        }
        let alerts = await context.sender.sentAlerts()
        XCTAssertEqual(alerts.first?.metricID, "token")
        XCTAssertEqual(alerts.first?.level, .high)
        let preferences = try XCTUnwrap(storedPreferences.preferences[key.id])
        XCTAssertTrue(preferences.notificationsEnabled)
        XCTAssertTrue(preferences.alertRules.contains { $0.metricID == "token" })
    }

    func test刷新全部提交状态后不等待通知授权完成() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-refresh-notification-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let snapshot = makeSnapshot(planName: "高用量", percent: 96, fetchedAt: context.now)
        let sender = BlockingAuthorizationNotificationSender()
        let store = context.makeStore(
            fetcher: ScriptedUsageFetcher(responses: [secret: .success(snapshot)]),
            notificationSender: sender,
            notificationsEnabled: true
        )
        var didReturn = false

        let refresh = Task { @MainActor in
            await store.refreshAll()
            didReturn = true
        }
        await sender.waitUntilAuthorizationRequested()

        let returnedBeforeAuthorization = await waitUntil { didReturn }
        XCTAssertTrue(returnedBeforeAuthorization)
        XCTAssertEqual(store.state(for: key.id)?.snapshot, snapshot)
        XCTAssertFalse(store.isRefreshing)

        await sender.resolveAuthorization(true)
        await refresh.value
    }

    func test旧代际通知授权完成时不会发送已过时高用量提醒() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-generation-notification-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let highSnapshot = makeSnapshot(planName: "高用量", percent: 96, fetchedAt: context.now)
        let lowSnapshot = makeSnapshot(planName: "低用量", percent: 20, fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(highSnapshot)])
        let sender = BlockingAuthorizationNotificationSender()
        let store = context.makeStore(
            fetcher: fetcher,
            notificationSender: sender,
            notificationsEnabled: true
        )

        await store.refresh(keyID: key.id)
        await sender.waitUntilAuthorizationRequested()
        await fetcher.setResponse(.success(lowSnapshot), for: secret)
        await store.refresh(keyID: key.id)
        await sender.resolveAuthorization(true)
        for _ in 0..<100 {
            await Task.yield()
        }

        let sentAlerts = await sender.sentAlerts()
        XCTAssertEqual(sentAlerts, [])
        XCTAssertEqual(store.state(for: key.id)?.snapshot, lowSnapshot)
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: highSnapshot,
                thresholds: .init()
            ).map(\.level),
            [.high]
        )
    }

    func test等待其他网络结果期间删除Key会丢弃其延迟通知() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let deletedSecret = "plan-notification-deleted-0001"
        let pendingSecret = "plan-notification-pending-0002"
        let deletedKey = try context.addKey(name: "即将删除", secret: deletedSecret)
        _ = try context.addKey(name: "等待账号", secret: pendingSecret)
        let highUsage = makeSnapshot(planName: "高用量", percent: 96, fetchedAt: context.now)
        let ordinaryUsage = makeSnapshot(planName: "普通用量", fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [
            deletedSecret: .success(highUsage),
            pendingSecret: .suspended
        ])
        let store = context.makeStore(fetcher: fetcher, notificationsEnabled: true)

        let refresh = Task { await store.refreshAll() }
        await fetcher.waitUntilRequested(pendingSecret)
        let didPublishDeletedKey = await waitUntil {
            store.state(for: deletedKey.id)?.snapshot == highUsage
                && store.state(for: deletedKey.id)?.isRefreshing == false
        }
        XCTAssertTrue(didPublishDeletedKey)
        try store.deleteKey(deletedKey.id)
        await fetcher.resume(pendingSecret, with: .success(ordinaryUsage))
        await refresh.value

        let alerts = await context.sender.sentAlerts()
        XCTAssertTrue(alerts.isEmpty)
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: deletedKey,
                snapshot: highUsage,
                thresholds: .init()
            ).map(\.level),
            [.high]
        )
    }

    func test删除Key同步清除配置密钥缓存和通知状态() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-delete-0001"
        let key = try context.addKey(name: "待删除", secret: secret)
        let snapshot = makeSnapshot(planName: "Pro", percent: 96, fetchedAt: context.now)
        try context.cache.save(snapshot, for: key.id)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let store = context.makeStore(fetcher: fetcher, notificationsEnabled: true)
        await store.refresh(keyID: key.id)
        let didSendAlert = await waitUntilAsync {
            await context.sender.sentAlerts().count == 1
        }
        XCTAssertTrue(didSendAlert)
        XCTAssertTrue(context.evaluator.evaluate(
            key: key,
            snapshot: snapshot,
            rules: context.evaluationRules
        ).isEmpty)

        try store.deleteKey(key.id)

        XCTAssertTrue(context.repository.list().isEmpty)
        XCTAssertNil(try context.keychain.read(for: key.id))
        XCTAssertNil(try context.cache.load(for: key.id))
        XCTAssertNil(store.state(for: key.id))
        XCTAssertEqual(
            context.evaluator.evaluate(key: key, snapshot: snapshot, rules: context.evaluationRules).map(\.level),
            [.high]
        )
    }

    func test缓存清理失败时仍收敛已删除Key的内存和通知状态() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-delete-failure-0001"
        let key = try context.addKey(name: "待删除", secret: secret)
        let snapshot = makeSnapshot(planName: "Pro", percent: 96, fetchedAt: context.now)
        let failingCache = DeleteFailingUsageCache(snapshots: [key.id: snapshot])
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let store = context.makeStore(
            fetcher: fetcher,
            cache: failingCache,
            notificationsEnabled: true
        )
        await store.refresh(keyID: key.id)

        XCTAssertThrowsError(try store.deleteKey(key.id)) { error in
            XCTAssertEqual(error as? UsageStoreError, .cacheCleanupFailed)
        }

        XCTAssertTrue(context.repository.list().isEmpty)
        XCTAssertNil(try context.keychain.read(for: key.id))
        XCTAssertNil(store.state(for: key.id))
        XCTAssertEqual(
            context.evaluator.evaluate(key: key, snapshot: snapshot, thresholds: .init()).map(\.level),
            [.high]
        )
    }

    func test仓储更新配置后刷新会发布最新元数据() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.addKey(name: "旧名称", secret: "plan-old-0001")
        let snapshot = makeSnapshot(planName: "Pro", fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: ["plan-new-9999": .success(snapshot)])
        let store = context.makeStore(fetcher: fetcher)
        let updated = try context.repository.update(
            id: key.id,
            name: "新名称",
            secret: "plan-new-9999"
        )

        await store.refresh(keyID: key.id)

        XCTAssertEqual(store.state(for: key.id)?.configuration, updated)
    }

    func test密钥更新发生在刷新挂起期间时丢弃旧密钥结果() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let oldSecret = "plan-old-credential-0001"
        let newSecret = "plan-new-credential-9999"
        let key = try context.addKey(name: "旧名称", secret: oldSecret)
        let staleSnapshot = makeSnapshot(planName: "旧密钥结果", percent: 96, fetchedAt: context.now)
        let freshSnapshot = makeSnapshot(planName: "新密钥结果", fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [
            oldSecret: .suspended,
            newSecret: .success(freshSnapshot)
        ])
        let store = context.makeStore(fetcher: fetcher, notificationsEnabled: true)

        let oldRefresh = Task { await store.refresh(keyID: key.id) }
        await fetcher.waitUntilRequested(oldSecret)
        let updated = try context.repository.update(
            id: key.id,
            name: "新名称",
            secret: newSecret
        )
        await store.refresh(keyID: key.id)
        await fetcher.resume(oldSecret, with: .success(staleSnapshot))
        await oldRefresh.value

        XCTAssertEqual(store.state(for: key.id)?.configuration, updated)
        XCTAssertNil(store.state(for: key.id)?.snapshot)
        XCTAssertNil(try context.cache.load(for: key.id))
        let alerts = await context.sender.sentAlerts()
        XCTAssertTrue(alerts.isEmpty)

        await store.refresh(keyID: key.id)
        XCTAssertEqual(store.state(for: key.id)?.snapshot, freshSnapshot)
    }

    func test验证快照覆盖后旧刷新结果不会回写新状态() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-validation-race-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let staleSnapshot = makeSnapshot(planName: "旧刷新结果", percent: 96, fetchedAt: context.now)
        let validatedSnapshot = makeSnapshot(planName: "验证后新数据", percent: 20, fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .suspended])
        let store = context.makeStore(fetcher: fetcher)

        let oldRefresh = Task { await store.refresh(keyID: key.id) }
        await fetcher.waitUntilRequested(secret)
        await store.applyValidatedSnapshot(validatedSnapshot, for: key.id, validatedAt: context.now)
        await fetcher.resume(secret, with: .success(staleSnapshot))
        await oldRefresh.value

        XCTAssertEqual(store.state(for: key.id)?.snapshot, validatedSnapshot)
        XCTAssertEqual(store.state(for: key.id)?.lastSuccessAt, validatedSnapshot.fetchedAt)
        XCTAssertEqual(try context.cache.load(for: key.id), validatedSnapshot)
        XCTAssertFalse(store.isRefreshing)
    }

    func test刷新跨过显示阈值时切换为百分比() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-threshold-up-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let below = makeSnapshot(planName: "低于阈值", percent: 79, fetchedAt: context.now)
        let above = makeSnapshot(
            planName: "跨过阈值",
            percent: 81,
            fetchedAt: context.now.addingTimeInterval(60)
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(below)])
        let storedPreferences = UsagePreferenceStore()
        let store = context.makeStore(
            fetcher: fetcher,
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
            }
        )

        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)

        await fetcher.setResponse(.success(above), for: secret)
        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test刷新回落到滞回线下恢复进度条() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-threshold-down-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let normal = makeSnapshot(planName: "正常", percent: 79, fetchedAt: context.now)
        let warning = makeSnapshot(
            planName: "预警",
            percent: 85,
            fetchedAt: context.now.addingTimeInterval(60)
        )
        let reset = makeSnapshot(
            planName: "窗口重置",
            percent: 20,
            fetchedAt: context.now.addingTimeInterval(120)
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(normal)])
        let storedPreferences = UsagePreferenceStore()
        let store = context.makeStore(
            fetcher: fetcher,
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
            }
        )

        await store.refresh(keyID: key.id)
        await fetcher.setResponse(.success(warning), for: secret)
        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)

        await fetcher.setResponse(.success(reset), for: secret)
        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test窗口重置后恢复进度条() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-window-reset-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let previousWindowEnd = context.now.addingTimeInterval(3_600)
        let nextWindowEnd = context.now.addingTimeInterval(5 * 3_600)
        let normal = makeSnapshot(
            planName: "正常",
            percent: 79,
            fetchedAt: context.now,
            windowEnd: previousWindowEnd
        )
        let warning = makeSnapshot(
            planName: "预警",
            percent: 85,
            fetchedAt: context.now.addingTimeInterval(60),
            windowEnd: previousWindowEnd
        )
        let reset = makeSnapshot(
            planName: "窗口重置",
            percent: 2,
            fetchedAt: context.now.addingTimeInterval(120),
            windowEnd: nextWindowEnd
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(normal)])
        let storedPreferences = UsagePreferenceStore()
        let store = context.makeStore(
            fetcher: fetcher,
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
            }
        )

        await store.refresh(keyID: key.id)
        await fetcher.setResponse(.success(warning), for: secret)
        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)

        await fetcher.setResponse(.success(reset), for: secret)
        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test刷新时用量从81到79不恢复进度条() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-threshold-jitter-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let normal = makeSnapshot(planName: "正常", percent: 79, fetchedAt: context.now)
        let warning = makeSnapshot(
            planName: "预警",
            percent: 81,
            fetchedAt: context.now.addingTimeInterval(60)
        )
        let jitter = makeSnapshot(
            planName: "阈值抖动",
            percent: 79,
            fetchedAt: context.now.addingTimeInterval(120)
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(normal)])
        let storedPreferences = UsagePreferenceStore()
        let store = context.makeStore(
            fetcher: fetcher,
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
            }
        )

        await store.refresh(keyID: key.id)
        await fetcher.setResponse(.success(warning), for: secret)
        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)

        await fetcher.setResponse(.success(jitter), for: secret)
        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
    }

    func test刷新时提醒阈值变化不触发菜单栏样式切换() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-alert-threshold-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let snapshot = makeSnapshot(planName: "稳定用量", percent: 60, fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let storedPreferences = UsagePreferenceStore()
        let store = context.makeStore(
            fetcher: fetcher,
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
            }
        )

        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)

        var preferences = try XCTUnwrap(storedPreferences.preferences[key.id])
        let ruleIndex = try XCTUnwrap(
            preferences.alertRules.firstIndex { $0.metricID == "token" }
        )
        preferences.alertRules[ruleIndex].thresholds = [
            MetricAlertThreshold(level: .low, value: 50),
            MetricAlertThreshold(level: .high, value: 90)
        ]
        storedPreferences.preferences[key.id] = preferences

        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test刷新时阈值调低到当前用量以下即切换() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-display-threshold-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let snapshot = makeSnapshot(planName: "稳定用量", percent: 60, fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let storedPreferences = UsagePreferenceStore()
        let store = context.makeStore(
            fetcher: fetcher,
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
            }
        )

        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)

        var preferences = try XCTUnwrap(storedPreferences.preferences[key.id])
        preferences.menuBarAutoSwitchThreshold = 50
        storedPreferences.preferences[key.id] = preferences

        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test用户手动改回进度条后刷新不再自动切换() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-manual-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let normal = makeSnapshot(planName: "正常", percent: 20, fetchedAt: context.now)
        let warning = makeSnapshot(
            planName: "预警",
            percent: 85,
            fetchedAt: context.now.addingTimeInterval(60)
        )
        try context.cache.save(normal, for: key.id)
        var preferences = CredentialUsagePreferences.defaultValue
        preferences.applyManualMenuBarStyle(.progressBar)
        let storedPreferences = UsagePreferenceStore()
        storedPreferences.preferences[key.id] = preferences
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(warning)])
        let store = context.makeStore(
            fetcher: fetcher,
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
            }
        )

        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .manual)
    }

    func test手动选过百分比后回落不恢复() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-manual-stacked-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let warning = makeSnapshot(
            planName: "预警",
            percent: 85,
            fetchedAt: context.now
        )
        let reset = makeSnapshot(
            planName: "回落",
            percent: 20,
            fetchedAt: context.now.addingTimeInterval(60)
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(warning)])
        var preferences = CredentialUsagePreferences.defaultValue
        preferences.applyManualMenuBarStyle(.stacked)
        let storedPreferences = UsagePreferenceStore()
        storedPreferences.preferences[key.id] = preferences
        let store = context.makeStore(
            fetcher: fetcher,
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
            }
        )

        await store.refresh(keyID: key.id)
        await fetcher.setResponse(.success(reset), for: secret)
        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .manual)
    }

    func test旧锁存启动迁移在低于阈值时恢复进度条且只迁移一次() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-legacy-migration-low-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let snapshot = makeSnapshot(planName: "低用量", percent: 37, fetchedAt: context.now)
        try context.cache.save(snapshot, for: key.id)
        var preferences = CredentialUsagePreferences.defaultValue
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .legacyAutoSwitch
        let storedPreferences = UsagePreferenceStore()
        storedPreferences.preferences[key.id] = preferences
        let store = context.makeStore(
            fetcher: ScriptedUsageFetcher(responses: [secret: .success(snapshot)]),
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
            }
        )

        store.migrateMenuBarAutoSwitchPreferencesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
        let migrated = storedPreferences.preferences[key.id]

        store.migrateMenuBarAutoSwitchPreferencesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id], migrated)
    }

    func test旧锁存启动迁移在高于阈值时保留百分比() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-legacy-migration-high-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let snapshot = makeSnapshot(planName: "高用量", percent: 85, fetchedAt: context.now)
        try context.cache.save(snapshot, for: key.id)
        var preferences = CredentialUsagePreferences.defaultValue
        preferences.menuBarStyle = .stacked
        preferences.menuBarStyleOwnership = .legacyAutoSwitch
        let storedPreferences = UsagePreferenceStore()
        storedPreferences.preferences[key.id] = preferences
        let store = context.makeStore(
            fetcher: ScriptedUsageFetcher(responses: [secret: .success(snapshot)]),
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
            }
        )

        store.migrateMenuBarAutoSwitchPreferencesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test选择月指标时月已达到阈值下一次刷新即切换() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-month-already-above-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let snapshot = makeMetricSnapshot(
            planName: "月额度已达阈值",
            metrics: [
                quotaMetric(id: "fiveHour", label: "5 小时", percent: 10),
                quotaMetric(id: "monthly", label: "月", percent: 85)
            ],
            fetchedAt: context.now
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let initialPreferences = CredentialUsagePreferences(
            menuBarMetricID: "fiveHour",
            menuBarStyle: .progressBar,
            menuBarStyleOwnership: .automatic,
            menuBarAutoSwitchThreshold: 80,
            notificationsEnabled: true,
            alertRules: []
        )
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: fetcher,
            keyID: key.id,
            initialPreferences: initialPreferences
        )

        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)

        var preferences = try XCTUnwrap(storedPreferences.preferences[key.id])
        preferences.menuBarMetricID = "monthly"
        storedPreferences.preferences[key.id] = preferences

        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test先选月指标时月用量从低到高达到阈值切换() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-month-cross-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let low = makeMetricSnapshot(
            planName: "月用量低于阈值",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 60)],
            fetchedAt: context.now
        )
        let high = makeMetricSnapshot(
            planName: "月用量达到阈值",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 85)],
            fetchedAt: context.now.addingTimeInterval(60)
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(low)])
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: fetcher,
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly")
        )

        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)

        await fetcher.setResponse(.success(high), for: secret)
        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test首次刷新无缓存且当前已超过阈值即切换() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-first-refresh-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let snapshot = makeMetricSnapshot(
            planName: "首刷已超阈值",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 85)],
            fetchedAt: context.now
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: fetcher,
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly")
        )

        XCTAssertNil(store.state(for: key.id)?.snapshot)

        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test重启后缓存快照已超过阈值启动即归一化切换() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-restart-cache-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeMetricSnapshot(
            planName: "缓存月用量",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 85)],
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        try context.cache.save(cached, for: key.id)
        let fetcher = ScriptedUsageFetcher(responses: [:])
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: fetcher,
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly")
        )

        XCTAssertEqual(store.state(for: key.id)?.snapshot, cached)

        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(storedPreferences.writeCount, 1)
    }

    func test启动归一化缓存已低于滞回线时已百分比立即恢复进度条() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-startup-recover-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeMetricSnapshot(
            planName: "缓存月用量",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 20)],
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        try context.cache.save(cached, for: key.id)
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: ScriptedUsageFetcher(responses: [:]),
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly", style: .stacked)
        )

        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(storedPreferences.writeCount, 1)

        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.writeCount, 1)
    }

    func test启动归一化缓存仍在滞回区间保持百分比且不写盘() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-startup-hysteresis-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeMetricSnapshot(
            planName: "缓存月用量",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 79)],
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        try context.cache.save(cached, for: key.id)
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: ScriptedUsageFetcher(responses: [:]),
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly", style: .stacked)
        )

        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.writeCount, 0)
    }

    func test启动归一化剩余配额缓存低于阈值立即切换百分比() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-startup-remaining-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeMetricSnapshot(
            planName: "缓存剩余月用量",
            metrics: [
                quotaMetric(id: "monthly", label: "月", percent: 15, semantic: .remainingQuota)
            ],
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        try context.cache.save(cached, for: key.id)
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: ScriptedUsageFetcher(responses: [:]),
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly", threshold: 20)
        )

        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(storedPreferences.writeCount, 1)
    }

    func test启动归一化回退快照不切换进度条且不写盘() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-startup-fallback-up-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeMetricSnapshot(
            planName: "缓存仅五小时超过阈值",
            metrics: [quotaMetric(id: "fiveHour", label: "5 小时", percent: 95)],
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        try context.cache.save(cached, for: key.id)
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: ScriptedUsageFetcher(responses: [:]),
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly")
        )

        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(storedPreferences.writeCount, 0)
    }

    func test启动归一化回退快照不恢复百分比且不写盘() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-startup-fallback-down-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeMetricSnapshot(
            planName: "缓存仅五小时低用量",
            metrics: [quotaMetric(id: "fiveHour", label: "5 小时", percent: 20)],
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        try context.cache.save(cached, for: key.id)
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: ScriptedUsageFetcher(responses: [:]),
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly", style: .stacked)
        )

        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(storedPreferences.writeCount, 0)
    }

    func test启动归一化手动接管不切换且不写盘() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-startup-manual-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeMetricSnapshot(
            planName: "缓存月用量",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 85)],
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        try context.cache.save(cached, for: key.id)
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: ScriptedUsageFetcher(responses: [:]),
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly", ownership: .manual)
        )

        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .manual)
        XCTAssertEqual(storedPreferences.writeCount, 0)
    }

    func test启动归一化阈值关闭保持进度条且不写盘() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-startup-threshold-off-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeMetricSnapshot(
            planName: "缓存月用量",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 85)],
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        try context.cache.save(cached, for: key.id)
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: ScriptedUsageFetcher(responses: [:]),
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly", threshold: 0)
        )

        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(storedPreferences.writeCount, 0)
    }

    func test启动归一化旧锁存回退快照保持待迁移且不写盘() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-startup-legacy-fallback-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeMetricSnapshot(
            planName: "缓存仅五小时",
            metrics: [quotaMetric(id: "fiveHour", label: "5 小时", percent: 85)],
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        try context.cache.save(cached, for: key.id)
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: ScriptedUsageFetcher(responses: [:]),
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(
                metricID: "monthly",
                style: .stacked,
                ownership: .legacyAutoSwitch
            )
        )

        store.migrateMenuBarAutoSwitchPreferencesIfNeeded()
        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .legacyAutoSwitch)
        XCTAssertEqual(storedPreferences.writeCount, 0)
    }

    func test启动迁移旧锁存后归一化不重复写盘() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-startup-legacy-once-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let cached = makeMetricSnapshot(
            planName: "缓存低于阈值",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 37)],
            fetchedAt: context.now.addingTimeInterval(-600)
        )
        try context.cache.save(cached, for: key.id)
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: ScriptedUsageFetcher(responses: [:]),
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(
                metricID: "monthly",
                style: .stacked,
                ownership: .legacyAutoSwitch
            )
        )

        store.migrateMenuBarAutoSwitchPreferencesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(storedPreferences.writeCount, 1)

        store.normalizeMenuBarStylesIfNeeded()

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.writeCount, 1)
    }

    func test阈值调高到当前用量以上时按滞回恢复进度条() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-threshold-raise-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let snapshot = makeMetricSnapshot(
            planName: "月用量 85%",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 85)],
            fetchedAt: context.now
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: fetcher,
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly", threshold: 80)
        )

        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)

        var preferences = try XCTUnwrap(storedPreferences.preferences[key.id])
        preferences.menuBarAutoSwitchThreshold = 90
        storedPreferences.preferences[key.id] = preferences

        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test所选月指标缺失时回退五小时不切换且月恢复后切换() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-month-fallback-up-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let fallback = makeMetricSnapshot(
            planName: "仅五小时超过阈值",
            metrics: [quotaMetric(id: "fiveHour", label: "5 小时", percent: 95)],
            fetchedAt: context.now
        )
        let restored = makeMetricSnapshot(
            planName: "月指标恢复",
            metrics: [
                quotaMetric(id: "fiveHour", label: "5 小时", percent: 95),
                quotaMetric(id: "monthly", label: "月", percent: 85)
            ],
            fetchedAt: context.now.addingTimeInterval(60)
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(fallback)])
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: fetcher,
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly")
        )

        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)

        await fetcher.setResponse(.success(restored), for: secret)
        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test所选月指标缺失时回退五小时不恢复且月恢复后恢复() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-month-fallback-down-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let fallback = makeMetricSnapshot(
            planName: "仅五小时低用量",
            metrics: [quotaMetric(id: "fiveHour", label: "5 小时", percent: 20)],
            fetchedAt: context.now
        )
        let restored = makeMetricSnapshot(
            planName: "月指标恢复",
            metrics: [
                quotaMetric(id: "fiveHour", label: "5 小时", percent: 20),
                quotaMetric(id: "monthly", label: "月", percent: 20)
            ],
            fetchedAt: context.now.addingTimeInterval(60)
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(fallback)])
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: fetcher,
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly", style: .stacked)
        )

        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)

        await fetcher.setResponse(.success(restored), for: secret)
        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test选择月指标时五小时超过阈值不误切() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-month-ignores-five-hour-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let snapshot = makeMetricSnapshot(
            planName: "月低五小时高",
            metrics: [
                quotaMetric(id: "fiveHour", label: "5 小时", percent: 95),
                quotaMetric(id: "monthly", label: "月", percent: 40)
            ],
            fetchedAt: context.now
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: fetcher,
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(metricID: "monthly")
        )

        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test手动样式接管时不自动切换且恢复自动后立即切换再刷新恢复() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-restore-automatic-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let high = makeMetricSnapshot(
            planName: "月用量 85%",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 85)],
            fetchedAt: context.now
        )
        let low = makeMetricSnapshot(
            planName: "月用量 20%",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 20)],
            fetchedAt: context.now.addingTimeInterval(60)
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(high)])
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: fetcher,
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(
                metricID: "monthly",
                ownership: .manual
            )
        )

        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .manual)

        var preferences = try XCTUnwrap(storedPreferences.preferences[key.id])
        let current = MenuBarStyleAutoSwitchEvaluator.percentSnapshot(
            preferences: preferences,
            snapshot: store.state(for: key.id)?.snapshot,
            capabilities: []
        )
        preferences = MenuBarStyleAutoSwitchEvaluator.enableAutomaticControl(
            preferences: preferences,
            current: current
        )
        storedPreferences.preferences[key.id] = preferences

        XCTAssertEqual(preferences.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(preferences.menuBarStyle, .stacked)

        await fetcher.setResponse(.success(low), for: secret)
        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .progressBar)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test手动百分比接管恢复自动后立即恢复并在达到阈值后切换() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-auto-style-restore-automatic-stacked-0001"
        let key = try context.addKey(name: "主账号", secret: secret)
        let low = makeMetricSnapshot(
            planName: "月用量 20%",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 20)],
            fetchedAt: context.now
        )
        let high = makeMetricSnapshot(
            planName: "月用量 85%",
            metrics: [quotaMetric(id: "monthly", label: "月", percent: 85)],
            fetchedAt: context.now.addingTimeInterval(60)
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(low)])
        let (store, storedPreferences) = makePreferenceStore(
            context: context,
            fetcher: fetcher,
            keyID: key.id,
            initialPreferences: makeQuotaPreferences(
                metricID: "monthly",
                style: .stacked,
                ownership: .manual
            )
        )

        await store.refresh(keyID: key.id)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .manual)

        var preferences = try XCTUnwrap(storedPreferences.preferences[key.id])
        let current = MenuBarStyleAutoSwitchEvaluator.percentSnapshot(
            preferences: preferences,
            snapshot: store.state(for: key.id)?.snapshot,
            capabilities: []
        )
        preferences = MenuBarStyleAutoSwitchEvaluator.enableAutomaticControl(
            preferences: preferences,
            current: current
        )
        storedPreferences.preferences[key.id] = preferences

        XCTAssertEqual(preferences.menuBarStyleOwnership, .automatic)
        XCTAssertEqual(preferences.menuBarStyle, .progressBar)

        await fetcher.setResponse(.success(high), for: secret)
        await store.refresh(keyID: key.id)

        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyle, .stacked)
        XCTAssertEqual(storedPreferences.preferences[key.id]?.menuBarStyleOwnership, .automatic)
    }

    func test删除Key同时清除窗口确认记录() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-delete-ack-0001"
        let key = try context.addKey(name: "待删除确认", secret: secret)
        let snapshot = makeSnapshot(planName: "Pro", percent: 96, fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let store = context.makeStore(fetcher: fetcher, notificationsEnabled: true)
        await store.refresh(keyID: key.id)
        let didSendAlert = await waitUntilAsync {
            await context.sender.sentAlerts().count == 1
        }
        XCTAssertTrue(didSendAlert)
        context.evaluator.acknowledge(keyID: key.id, metricID: "token", windowEnd: nil)
        XCTAssertEqual(store.alertAcknowledgements(for: key.id).map(\.metricID), ["token"])
        XCTAssertTrue(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot,
                rules: context.evaluationRules
            ).isEmpty
        )

        try store.deleteKey(key.id)

        XCTAssertTrue(store.alertAcknowledgements(for: key.id).isEmpty)
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "token"))
        XCTAssertEqual(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot,
                rules: context.evaluationRules
            ).map(\.level),
            [.high]
        )
    }

    func test同步移除凭证同时清除窗口确认记录() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let key = try context.addKey(name: "待同步移除", secret: "plan-sync-remove-ack-0001")
        let store = context.makeStore()
        context.evaluator.acknowledge(
            keyID: key.id,
            metricID: "token",
            windowEnd: Date(timeIntervalSince1970: 10_000)
        )
        XCTAssertEqual(store.alertAcknowledgements(for: key.id).map(\.metricID), ["token"])

        XCTAssertNoThrow(try context.repository.delete(id: key.id))
        store.reloadConfigurations()

        XCTAssertTrue(store.alertAcknowledgements(for: key.id).isEmpty)
        XCTAssertNil(context.evaluator.acknowledgement(for: key.id, metricID: "token"))
    }

    func test手动刷新不清除确认且不重复发送() async throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let secret = "plan-refresh-ack-0001"
        let key = try context.addKey(name: "确认保留", secret: secret)
        let snapshot = makeSnapshot(planName: "Pro", percent: 96, fetchedAt: context.now)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let store = context.makeStore(fetcher: fetcher, notificationsEnabled: true)
        await store.refresh(keyID: key.id)
        let firstSent = await waitUntilAsync { await context.sender.sentAlerts().count == 1 }
        XCTAssertTrue(firstSent)
        let sentAlerts = await context.sender.sentAlerts()
        let alert = try XCTUnwrap(sentAlerts.first)
        context.evaluator.acknowledge(
            keyID: key.id,
            metricID: alert.metricID,
            windowEnd: alert.windowEnd
        )

        await store.refresh(keyID: key.id)
        for _ in 0..<50 {
            await Task.yield()
        }

        let alerts = await context.sender.sentAlerts()
        XCTAssertEqual(alerts.count, 1)
        XCTAssertEqual(store.alertAcknowledgements(for: key.id).map(\.metricID), ["token"])
        XCTAssertNotNil(context.evaluator.acknowledgement(for: key.id, metricID: "token"))
        XCTAssertTrue(
            context.evaluator.evaluate(
                key: key,
                snapshot: snapshot,
                rules: context.evaluationRules
            ).isEmpty
        )
    }

}

private extension UsageStoreTests {
    func waitUntil(_ condition: @MainActor () -> Bool) async -> Bool {
        for _ in 0..<1_000 {
            if condition() {
                return true
            }
            await Task.yield()
        }
        return condition()
    }

    func waitUntilAsync(_ condition: () async -> Bool) async -> Bool {
        for _ in 0..<1_000 {
            if await condition() {
                return true
            }
            await Task.yield()
        }
        return await condition()
    }

    func makeContext() throws -> UsageStoreTestContext {
        let suiteName = "ai.routin.usage-monitor.store-tests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        let keychain = StoreKeychainFake()
        return UsageStoreTestContext(
            suiteName: suiteName,
            defaults: defaults,
            keychain: keychain,
            repository: KeyRepository(defaults: defaults, localStore: keychain),
            cache: InMemoryUsageCache(),
            evaluator: AlertEvaluator(defaults: defaults),
            sender: NotificationSenderFake(),
            now: Date(timeIntervalSince1970: 10_000)
        )
    }

    func makeSnapshot(
        planName: String,
        percent: Double = 25,
        fetchedAt: Date,
        windowEnd: Date? = nil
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
                windowEnd: windowEnd
            ),
            allowedModels: ["gpt-5"],
            fetchedAt: fetchedAt
        )
    }

    func makeMetricSnapshot(
        planName: String,
        metrics: [NormalizedUsageMetric],
        fetchedAt: Date
    ) -> UsageSnapshot {
        UsageSnapshot(
            planName: planName,
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: fetchedAt,
            metrics: metrics
        )
    }

    func quotaMetric(
        id: String,
        label: String,
        percent: Double,
        semantic: NormalizedUsageMetricSemantic = .usedQuota
    ) -> NormalizedUsageMetric {
        NormalizedUsageMetric(
            id: id,
            label: label,
            used: semantic == .usedQuota ? Decimal(percent) : Decimal(100 - percent),
            limit: 100,
            remaining: semantic == .usedQuota ? Decimal(100 - percent) : Decimal(percent),
            unit: .token,
            presentation: .progress,
            semantic: semantic
        )
    }

    func makeQuotaPreferences(
        metricID: String? = "monthly",
        style: MenuBarIndicatorStyle = .progressBar,
        ownership: MenuBarStyleOwnership = .automatic,
        threshold: Int = 80
    ) -> CredentialUsagePreferences {
        CredentialUsagePreferences(
            menuBarMetricID: metricID,
            menuBarStyle: style,
            menuBarStyleOwnership: ownership,
            menuBarAutoSwitchThreshold: threshold,
            notificationsEnabled: true,
            alertRules: []
        )
    }

    @MainActor
    func makePreferenceStore(
        context: UsageStoreTestContext,
        fetcher: ScriptedUsageFetcher,
        keyID: UUID,
        initialPreferences: CredentialUsagePreferences
    ) -> (store: UsageStore, storedPreferences: UsagePreferenceStore) {
        let storedPreferences = UsagePreferenceStore()
        storedPreferences.preferences[keyID] = initialPreferences
        let store = context.makeStore(
            fetcher: fetcher,
            usagePreferences: { id in
                storedPreferences.preferences[id] ?? .defaultValue
            },
            setUsagePreferences: { preferences, id in
                storedPreferences.preferences[id] = preferences
                storedPreferences.writeCount += 1
            }
        )
        return (store, storedPreferences)
    }
}

private struct UsageStoreTestContext {
    let suiteName: String
    let defaults: UserDefaults
    let keychain: StoreKeychainFake
    let repository: KeyRepository
    let cache: InMemoryUsageCache
    let evaluator: AlertEvaluator
    let sender: NotificationSenderFake
    let now: Date
    let evaluationRules = [
        MetricAlertRule.usedPercent(
            metricID: "token",
            isEnabled: true,
            low: 80,
            high: 95
        )
    ]

    func addKey(name: String, secret: String) throws -> KeyConfiguration {
        try repository.add(name: name, secret: secret)
    }

    @MainActor
    func makeStore(
        fetcher: any UsageFetching = ScriptedUsageFetcher(responses: [:]),
        cache customCache: (any UsageCaching)? = nil,
        notificationSender: (any NotificationSending)? = nil,
        refreshMinutes: Int = 5,
        notificationsEnabled: Bool = false,
        usagePreferences: @escaping @MainActor @Sendable (UUID) -> CredentialUsagePreferences = { _ in .defaultValue },
        setUsagePreferences: @escaping @MainActor @Sendable (CredentialUsagePreferences, UUID) -> Void = { _, _ in },
        metricCapabilities: @escaping @MainActor @Sendable (KeyConfiguration) -> [UsageMetricCapability] = { _ in [] },
        providerRegistry: ProviderRegistry? = nil
    ) -> UsageStore {
        let currentTime = now
        return UsageStore(
            keyRepository: repository,
            localStore: keychain,
            apiClient: fetcher,
            cache: customCache ?? cache,
            alertEvaluator: evaluator,
            notificationSender: notificationSender ?? sender,
            defaults: defaults,
            refreshMinutes: refreshMinutes,
            notificationsEnabled: notificationsEnabled,
            usagePreferencesProvider: usagePreferences,
            setUsagePreferencesHandler: setUsagePreferences,
            metricCapabilitiesProvider: metricCapabilities,
            providerRegistry: providerRegistry,
            now: { currentTime }
        )
    }

    func cleanUp() {
        defaults.removePersistentDomain(forName: suiteName)
    }
}

private struct ProviderMessageUsageProvider: UsageProvider {
    let descriptor = ProviderRegistry.builtInDescriptors.first(where: { $0.id == .xiaomi })!

    func validate(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        try await fetchUsage(credential, now: now)
    }

    func fetchUsage(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        throw UsageProviderError.providerMessage("小米 MiMo：未登录")
    }
}

private let openDesignUnauthorizedTestMessage = "OpenDesign：Control Key 无效或已失效（在 OpenDesign 桌面客户端登出或重新登录会使旧 Key 失效）；请重新登录桌面客户端并从 ~/.amr/config.json 复制新的 vela_ctrl_ 开头 Control Key 更新凭证"

private struct UnauthorizedMessageUsageProvider: UsageProvider {
    let descriptor = ProviderRegistry.builtInDescriptors.first(where: { $0.id == .opendesign })!

    func validate(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        try await fetchUsage(credential, now: now)
    }

    func fetchUsage(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        throw UsageProviderError.unauthorizedMessage(openDesignUnauthorizedTestMessage)
    }
}

private struct InvalidCredentialUsageProvider: UsageProvider {
    let descriptor = ProviderRegistry.descriptor(for: .routin)

    func validate(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        try await fetchUsage(credential, now: now)
    }

    func fetchUsage(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        throw UsageProviderError.invalidCredential
    }
}

final class UsagePreferenceStore {
    var preferences: [UUID: CredentialUsagePreferences] = [:]
    var writeCount = 0
}

private final class StoreKeychainFake: CredentialStoring, @unchecked Sendable {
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

    func contains(secret: String) -> Bool {
        lock.withLock { secrets.values.contains(secret) }
    }
}

@MainActor
private func XCTAssert抛出Store错误(
    _ expected: UsageStoreError,
    operation: () async throws -> Void,
    file: StaticString = #filePath,
    line: UInt = #line
) async {
    do {
        try await operation()
        XCTFail("预期抛出 UsageStore 错误", file: file, line: line)
    } catch {
        XCTAssertEqual(error as? UsageStoreError, expected, file: file, line: line)
    }
}

private actor ConcurrencyTrackingUsageFetcher: UsageFetching {
    private(set) var activeCount = 0
    private(set) var maximumConcurrentCount = 0

    func fetchUsage(apiKey: String, now: Date) async throws -> UsageSnapshot? {
        activeCount += 1
        maximumConcurrentCount = max(maximumConcurrentCount, activeCount)
        try? await Task.sleep(nanoseconds: 30_000_000)
        activeCount -= 1
        return nil
    }
}
