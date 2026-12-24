import Foundation
import XCTest
@testable import RoutinUsage

@MainActor
final class AliyunReleaseHistoryCacheTests: XCTestCase {
    private static let historyURL =
        "https://download.ali.idickies.cc/manifests/mytoken/mac/stable/history.json"

    func test历史缓存升级到v2且不读取v1旧数据() throws {
        let suiteName = "AliyunReleaseHistoryCacheTests.cache-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        XCTAssertEqual(UserDefaultsReleaseHistoryCache.storageKey, "releaseHistoryCache.v2")
        XCTAssertEqual(UserDefaultsReleaseHistoryCache.legacyStorageKey, "releaseHistoryCache.v1")

        let legacyItems = [
            AppReleaseHistoryItem(
                version: "6.5.9",
                releaseURL: URL(string: "https://github.com/dick86114/MyToken/releases/tag/v6.5.9")!,
                notes: "旧 GitHub 缓存日志",
                publishedAt: Date(timeIntervalSince1970: 1_800_000_000)
            )
        ]
        let legacyData = try JSONEncoder().encode(
            CachedReleaseHistory(appVersion: "6.5.9", releases: legacyItems)
        )
        defaults.set(legacyData, forKey: "releaseHistoryCache.v1")

        let cache = UserDefaultsReleaseHistoryCache(defaults: defaults)
        XCTAssertNil(cache.load(appVersion: "6.5.9"), "升级后不应读取 v1 旧缓存")

        let items = [
            AppReleaseHistoryItem(
                version: "6.5.9",
                releaseURL: URL(string: "https://github.com/dick86114/MyToken/releases/tag/v6.5.9")!,
                notes: "阿里云历史日志",
                publishedAt: Date(timeIntervalSince1970: 1_800_000_000)
            )
        ]
        cache.save(appVersion: "6.5.9", releases: items)

        XCTAssertNil(defaults.data(forKey: "releaseHistoryCache.v1"), "保存 v2 时应清理旧 v1 缓存")
        XCTAssertNotNil(defaults.data(forKey: "releaseHistoryCache.v2"))
        XCTAssertEqual(cache.load(appVersion: "6.5.9"), items)
        XCTAssertNil(cache.load(appVersion: "6.5.8"), "应用版本变化后缓存应失效")
    }

    func test当前版本详情加载阿里云历史并写入v2缓存() async throws {
        let suiteName = "AliyunReleaseHistoryCacheTests.env-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let legacyData = try JSONEncoder().encode(
            CachedReleaseHistory(appVersion: "6.5.9", releases: [
                AppReleaseHistoryItem(
                    version: "6.5.9",
                    releaseURL: URL(string: "https://github.com/dick86114/MyToken/releases/tag/v6.5.9")!,
                    notes: "旧 GitHub 缓存",
                    publishedAt: nil
                )
            ])
        )
        defaults.set(legacyData, forKey: "releaseHistoryCache.v1")
        defaults.set("6.5.9", forKey: "lastNotifiedUpdateVersion")

        let payload = """
        {
          "schemaVersion": 1,
          "product": "mytoken",
          "platform": "mac",
          "channel": "stable",
          "generatedAt": "2026-12-24T02:00:00Z",
          "releases": [
            {
              "version": "6.5.9",
              "versionCode": 0,
              "publishedAt": "2026-12-23T17:33:22Z",
              "notes": "## macOS\\n- 阿里云更新日志",
              "mandatory": false,
              "minSupportedVersion": null,
              "releasePageURL": "https://github.com/dick86114/MyToken/releases/tag/v6.5.9"
            },
            {
              "version": "6.5.8",
              "versionCode": 0,
              "publishedAt": "2026-12-22T10:00:00Z",
              "notes": "旧版本阿里云日志",
              "mandatory": false,
              "minSupportedVersion": null,
              "releasePageURL": ""
            }
          ]
        }
        """
        let recorder = CacheTestRequestRecorder()
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            recorder.append(url)
            XCTAssertEqual(url.absoluteString, Self.historyURL)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(payload.utf8))
        }
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.9"),
            preferenceProvider: { .domesticPreferred }
        )
        let environment = makeEnvironment(
            defaults: defaults,
            updateService: service,
            cache: UserDefaultsReleaseHistoryCache(defaults: defaults),
            appVersion: "6.5.9"
        )

        await environment.loadReleaseHistoryIfNeeded()

        let expected = [
            AppReleaseHistoryItem(
                version: "6.5.9",
                releaseURL: URL(string: "https://github.com/dick86114/MyToken/releases/tag/v6.5.9")!,
                notes: "## macOS\n- 阿里云更新日志",
                publishedAt: ISO8601DateFormatter().date(from: "2026-12-23T17:33:22Z")
            ),
            AppReleaseHistoryItem(
                version: "6.5.8",
                releaseURL: URL(string: "https://github.com/dick86114/MyToken/releases/tag/v6.5.8")!,
                notes: "旧版本阿里云日志",
                publishedAt: ISO8601DateFormatter().date(from: "2026-12-22T10:00:00Z")
            )
        ]
        XCTAssertEqual(environment.releaseHistoryState, .loaded(expected))
        XCTAssertEqual(recorder.urls.map(\.absoluteString), [Self.historyURL])

        XCTAssertNil(defaults.data(forKey: "releaseHistoryCache.v1"))
        let cachedData = try XCTUnwrap(defaults.data(forKey: "releaseHistoryCache.v2"))
        let cached = try JSONDecoder().decode(CachedReleaseHistory.self, from: cachedData)
        XCTAssertEqual(cached.appVersion, "6.5.9")
        XCTAssertEqual(cached.releases, expected)

        // 再次进入时直接使用 v2 缓存，不再发起网络请求。
        let cachedEnvironment = makeEnvironment(
            defaults: defaults,
            updateService: NoUpdateService(),
            cache: UserDefaultsReleaseHistoryCache(defaults: defaults),
            appVersion: "6.5.9"
        )
        await cachedEnvironment.loadReleaseHistoryIfNeeded()
        XCTAssertEqual(cachedEnvironment.releaseHistoryState, .loaded(expected))
        XCTAssertEqual(recorder.urls.count, 1)
    }

    private func makeEnvironment(
        defaults: UserDefaults,
        updateService: any UpdateChecking,
        cache: any ReleaseHistoryCacheStoring,
        appVersion: String
    ) -> AppEnvironment {
        let settings = AppSettings(defaults: defaults)
        let keyStore = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: keyStore)
        let fetcher = CacheTestFetcher()
        let notificationSender = CacheTestNotificationSender()
        let store = UsageStore(
            keyRepository: repository,
            localStore: keyStore,
            apiClient: fetcher,
            cache: CacheTestUsageCache(),
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: notificationSender,
            defaults: defaults
        )
        return AppEnvironment(
            settings: settings,
            store: store,
            refreshScheduler: CacheTestRefreshScheduler(),
            loginItemManager: CacheTestLoginItemManager(),
            keyRepository: repository,
            apiClient: fetcher,
            notificationSender: notificationSender,
            applicationNotificationCenter: NotificationCenter(),
            updateService: updateService,
            releaseHistoryCache: cache,
            releaseHistoryAppVersion: appVersion,
            gitHubTokenStore: AppLocalGitHubTokenStore(defaults: defaults),
            serverSyncPasswordStore: AppLocalServerSyncPasswordStore(defaults: defaults),
            serverSyncAddressStore: AppLocalServerSyncAddressStore(defaults: defaults)
        )
    }
}

private final class CacheTestRequestRecorder: @unchecked Sendable {
    private let lock = NSLock()
    private var recorded: [URL] = []

    func append(_ url: URL) {
        lock.withLock { recorded.append(url) }
    }

    var urls: [URL] {
        lock.withLock { recorded }
    }
}

private struct CacheTestFetcher: UsageFetching {
    func fetchUsage(apiKey: String, now: Date) async throws -> UsageSnapshot? { nil }
}

private final class CacheTestRefreshScheduler: RefreshScheduling {
    func start(minutes: Int, onTick: @escaping @Sendable () -> Void) {}
    func reschedule(minutes: Int) {}
    func stop() {}
}

private struct CacheTestLoginItemManager: LoginItemManaging {
    var isEnabled: Bool { false }
    func setEnabled(_ enabled: Bool) throws {}
}

private struct CacheTestNotificationSender: NotificationSending {
    func requestAuthorization() async throws -> Bool { true }
    func send(_ alert: UsageAlert) async throws {}
}

private struct CacheTestUsageCache: UsageCaching {
    func load(for keyID: UUID) throws -> UsageSnapshot? { nil }
    func save(_ snapshot: UsageSnapshot, for keyID: UUID) throws {}
    func delete(for keyID: UUID) throws {}
}
