import XCTest
@testable import RoutinUsage

@MainActor
final class UsageStoreWidgetSyncTests: XCTestCase {
    func test_usage_store_publishes_after_refresh_and_configuration_changes() async throws {
        let suiteName = "UsageStoreWidgetSyncTests-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let localStore = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: localStore)
        let secret = "sk-test-secret-value"
        let configuration = try repository.add(
            name: "测试凭证",
            secret: secret,
            providerID: .deepseek,
            credentialKind: .apiKey,
            metadata: [:]
        )
        let snapshot = UsageSnapshot(
            planName: "API 余额",
            kind: .tokenPack,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 100),
            providerID: .deepseek,
            credentialID: configuration.id,
            metrics: [
                NormalizedUsageMetric(
                    id: "balance",
                    label: "账户余额",
                    value: 10,
                    unit: .currency,
                    presentation: .balance,
                    semantic: .balance,
                    currencyCode: "CNY"
                )
            ]
        )
        let fetcher = ScriptedUsageFetcher(responses: [secret: .success(snapshot)])
        let recorder = WidgetPublishRecorder()
        let store = UsageStore(
            keyRepository: repository,
            localStore: localStore,
            apiClient: fetcher,
            cache: InMemoryUsageCache(),
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: NotificationSenderFake(authorized: false),
            defaults: defaults,
            notificationsEnabled: false,
            widgetPublisher: { states, orderedIDs in
                recorder.record(states: states, orderedIDs: orderedIDs)
            }
        )

        XCTAssertGreaterThanOrEqual(recorder.count, 1)

        await store.refreshAll()
        let afterRefresh = recorder.count
        XCTAssertGreaterThan(afterRefresh, 0)
        XCTAssertEqual(recorder.lastOrderedIDs, [configuration.id])
        XCTAssertNotNil(recorder.lastStates[configuration.id]?.snapshot)

        store.reloadConfigurations()
        XCTAssertGreaterThan(recorder.count, afterRefresh)

        let afterReload = recorder.count
        try store.setKeyEnabled(configuration.id, enabled: false)
        XCTAssertGreaterThan(recorder.count, afterReload)

        let afterDisable = recorder.count
        try store.deleteKey(configuration.id)
        XCTAssertGreaterThan(recorder.count, afterDisable)
        XCTAssertEqual(recorder.lastOrderedIDs, [])
    }

    func test_invalid_credential_failure_publishes_authentication_widget_failure() async throws {
        let suiteName = "UsageStoreWidgetSyncTests-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("usage-store-widget-sync-\(UUID().uuidString)", isDirectory: true)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: directory)
        }

        let localStore = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: localStore)
        let secret = "plan-widget-invalid-credential-0001"
        let configuration = try repository.add(
            name: "测试凭证",
            secret: secret,
            providerID: .routin,
            credentialKind: .bearerAPIKey,
            metadata: [:]
        )
        let snapshotStore = WidgetSnapshotStore(directory: directory)
        let synchronizer = WidgetSnapshotSynchronizer(
            store: snapshotStore,
            reloader: NoopWidgetReloader()
        )
        let store = UsageStore(
            keyRepository: repository,
            localStore: localStore,
            apiClient: ScriptedUsageFetcher(responses: [:]),
            cache: InMemoryUsageCache(),
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: NotificationSenderFake(authorized: false),
            defaults: defaults,
            notificationsEnabled: false,
            providerRegistry: ProviderRegistry(providers: [InvalidCredentialWidgetProvider()]),
            widgetPublisher: { states, orderedIDs in
                synchronizer.publish(states: states, orderedKeyIDs: orderedIDs)
            }
        )

        await store.refreshAll()

        let state = try XCTUnwrap(store.state(for: configuration.id))
        XCTAssertEqual(state.error, .invalidKey)
        XCTAssertTrue(state.failureIsAuthentication)

        let bundle = try XCTUnwrap(try snapshotStore.load())
        let credential = try XCTUnwrap(bundle.credentials.first(where: { $0.id == configuration.id }))
        XCTAssertEqual(credential.failure, .authentication)
    }
}

private struct InvalidCredentialWidgetProvider: UsageProvider {
    let descriptor = ProviderRegistry.descriptor(for: .routin)

    func validate(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        try await fetchUsage(credential, now: now)
    }

    func fetchUsage(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        throw UsageProviderError.invalidCredential
    }
}

private struct NoopWidgetReloader: WidgetReloading {
    func reloadAllTimelines() {}
}

@MainActor
private final class WidgetPublishRecorder {
    private(set) var count = 0
    private(set) var lastStates: [UUID: KeyUsageState] = [:]
    private(set) var lastOrderedIDs: [UUID] = []

    func record(states: [UUID: KeyUsageState], orderedIDs: [UUID]) {
        count += 1
        lastStates = states
        lastOrderedIDs = orderedIDs
    }
}
