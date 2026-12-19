import Foundation
import Observation
import XCTest
@testable import RoutinUsage

@MainActor
final class ServerSyncApplyTests: XCTestCase {
    func test合并同步只写凭证并刷新新增和更新的启用凭证而不触碰设置() async throws {
        let suiteName = "ServerSyncApplyTests.merge.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let localStore = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: localStore)
        let updatedID = UUID()
        let localOnlyID = UUID()
        let conflictID = UUID()
        let addedEnabledID = UUID()
        let addedDisabledID = UUID()
        let duplicateID = UUID()

        try repository.replaceAll(with: [
            importFor(
                id: updatedID,
                name: "本地更新",
                secret: "local-updated-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            ),
            importFor(
                id: localOnlyID,
                name: "本地保留",
                secret: "local-keep-secret",
                sortOrder: 1,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            importFor(
                id: conflictID,
                name: "本地冲突",
                secret: "local-conflict-secret",
                sortOrder: 2,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ])

        let settings = AppSettings(defaults: defaults)
        settings.refreshMinutes = 30
        settings.displayDimension = .weekly
        settings.usageCardDensity = .compact
        settings.appearance = .dark
        settings.menuBarStyle = .aliasLogoProgress
        settings.notificationsEnabled = false
        settings.thresholds = AlertThresholds(low: 20, high: 80)
        settings.launchAtLogin = false
        settings.displayOrder = CredentialDisplayOrder(
            menuBarCredentialIDs: [updatedID, localOnlyID],
            popoverCredentialIDs: [localOnlyID, conflictID]
        )
        var preferences = CredentialUsagePreferences.defaultValue
        preferences.menuBarMetricID = "weekly"
        settings.setUsagePreferences(preferences, for: updatedID)
        let settingsBefore = settings.backupSettings

        let snapshot = makeSnapshot(planName: "合并刷新")
        let fetcher = ScriptedUsageFetcher(responses: [
            "server-updated-secret": .success(snapshot),
            "server-added-enabled": .success(snapshot),
            "server-added-disabled": .success(snapshot),
            "server-conflict-secret": .success(snapshot),
            "local-keep-secret": .success(snapshot)
        ])
        let notificationSender = NotificationSenderFake()
        let widgetRecorder = ServerSyncWidgetRecorder()
        let store = makeStore(
            repository: repository,
            localStore: localStore,
            fetcher: fetcher,
            notificationSender: notificationSender,
            settings: settings,
            defaults: defaults,
            widgetPublisher: { states, orderedKeyIDs in
                widgetRecorder.record(states: states, orderedKeyIDs: orderedKeyIDs)
            }
        )
        let environment = makeEnvironment(
            settings: settings,
            store: store,
            repository: repository,
            fetcher: fetcher,
            notificationSender: notificationSender,
            defaults: defaults
        )

        let local = store.orderedKeyIDs.compactMap { store.state(for: $0)?.configuration }
        let serverCredentials = [
            ServerSyncFixtures.credential(
                id: updatedID,
                name: "服务端更新",
                secret: "server-updated-secret",
                sortOrder: 0,
                isEnabled: true,
                providerID: .deepseek,
                credentialKind: .apiKey,
                metadata: ["baseURL": "https://api.deepseek.com"]
            ),
            ServerSyncFixtures.credential(
                id: addedEnabledID,
                name: "服务端新增启用",
                secret: "server-added-enabled",
                sortOrder: 1,
                isEnabled: true,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: addedDisabledID,
                name: "服务端新增停用",
                secret: "server-added-disabled",
                sortOrder: 2,
                isEnabled: false,
                providerID: .commandCode,
                credentialKind: .bearerAPIKey
            ),
            ServerSyncFixtures.credential(
                id: conflictID,
                name: "服务端冲突",
                secret: "server-conflict-secret",
                sortOrder: 3,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: duplicateID,
                name: "服务端重复",
                secret: "local-keep-secret",
                sortOrder: 4,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ]
        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: serverCredentials,
            mode: .merge,
            localSecretReader: { id in store.secretForExport(for: id) }
        )

        let result = try environment.applyServerSync(plan)

        XCTAssertEqual(result, ServerSyncApplyResult(added: 2, updated: 1, skipped: 2, removed: 0))
        XCTAssertEqual(
            result.summaryText,
            "服务器同步完成：新增 2，更新 1，跳过 2，删除 0。"
        )

        let expectedOrder = [updatedID, localOnlyID, conflictID, addedEnabledID, addedDisabledID]
        XCTAssertEqual(repository.list().map(\.id), expectedOrder)
        XCTAssertEqual(repository.list().map(\.sortOrder), [0, 1, 2, 3, 4])
        XCTAssertEqual(store.orderedKeyIDs, expectedOrder)
        XCTAssertNil(store.state(for: duplicateID))

        let expectedDisplayOrder = CredentialDisplayOrder(
            menuBarCredentialIDs: [updatedID, localOnlyID, addedEnabledID],
            popoverCredentialIDs: [localOnlyID, conflictID, updatedID, addedEnabledID, addedDisabledID]
        )
        XCTAssertEqual(settings.displayOrder, expectedDisplayOrder)
        XCTAssertEqual(AppSettings(defaults: defaults).displayOrder, expectedDisplayOrder)

        // 回归：同步后菜单栏管理、弹窗与状态栏读取同一份 displayOrder/store，
        // 新增凭证无需切到凭证管理开关一次即可出现。
        let enabledIDs = Set(store.visibleKeyIDs)
        let visibility = settings.displayOrder.visible(enabledIDs: enabledIDs)
        XCTAssertEqual(visibility.menuBarIDs, [updatedID, localOnlyID, addedEnabledID])
        XCTAssertEqual(visibility.popoverIDs, [localOnlyID, conflictID, updatedID, addedEnabledID])
        let unifiedStates = visibility.popoverIDs.compactMap { store.state(for: $0) }
        XCTAssertEqual(
            unifiedStates.map(\.configuration.name),
            ["本地保留", "本地冲突", "服务端更新", "服务端新增启用"]
        )
        let menuBarStates = visibility.menuBarIDs.compactMap { store.state(for: $0) }
        XCTAssertEqual(
            menuBarStates.map(\.configuration.name),
            ["服务端更新", "本地保留", "服务端新增启用"]
        )
        XCTAssertEqual(
            visibility.popoverIDs.filter {
                store.state(for: $0)?.configuration.providerID == .glm
            },
            [localOnlyID, addedEnabledID]
        )
        XCTAssertFalse(visibility.popoverIDs.contains(addedDisabledID))

        let updated = try XCTUnwrap(repository.list().first(where: { $0.id == updatedID }))
        XCTAssertEqual(updated.name, "服务端更新")
        XCTAssertEqual(updated.metadata["baseURL"], "https://api.deepseek.com")
        XCTAssertEqual(try localStore.read(for: updatedID), "server-updated-secret")
        XCTAssertEqual(store.state(for: updatedID)?.configuration.name, "服务端更新")

        let localOnly = try XCTUnwrap(repository.list().first(where: { $0.id == localOnlyID }))
        XCTAssertEqual(localOnly.name, "本地保留")
        XCTAssertEqual(try localStore.read(for: localOnlyID), "local-keep-secret")

        let conflict = try XCTUnwrap(repository.list().first(where: { $0.id == conflictID }))
        XCTAssertEqual(conflict.providerID, .deepseek)
        XCTAssertEqual(conflict.name, "本地冲突")
        XCTAssertEqual(try localStore.read(for: conflictID), "local-conflict-secret")

        let addedEnabled = try XCTUnwrap(repository.list().first(where: { $0.id == addedEnabledID }))
        XCTAssertEqual(addedEnabled.name, "服务端新增启用")
        XCTAssertTrue(addedEnabled.isEnabled)
        XCTAssertEqual(try localStore.read(for: addedEnabledID), "server-added-enabled")

        let addedDisabled = try XCTUnwrap(repository.list().first(where: { $0.id == addedDisabledID }))
        XCTAssertEqual(addedDisabled.name, "服务端新增停用")
        XCTAssertFalse(addedDisabled.isEnabled)
        XCTAssertEqual(try localStore.read(for: addedDisabledID), "server-added-disabled")
        XCTAssertFalse(store.state(for: addedDisabledID)?.configuration.isEnabled ?? true)
        XCTAssertNil(try localStore.read(for: duplicateID))

        await 等待条件 {
            let updatedCount = await fetcher.requestCount(for: "server-updated-secret")
            let addedCount = await fetcher.requestCount(for: "server-added-enabled")
            return updatedCount == 1 && addedCount == 1
        }
        let updatedRequests = await fetcher.requestCount(for: "server-updated-secret")
        let addedEnabledRequests = await fetcher.requestCount(for: "server-added-enabled")
        let addedDisabledRequests = await fetcher.requestCount(for: "server-added-disabled")
        let conflictRequests = await fetcher.requestCount(for: "server-conflict-secret")
        let localOnlyRequests = await fetcher.requestCount(for: "local-keep-secret")
        XCTAssertEqual(updatedRequests, 1)
        XCTAssertEqual(addedEnabledRequests, 1)
        XCTAssertEqual(addedDisabledRequests, 0)
        XCTAssertEqual(conflictRequests, 0)
        XCTAssertEqual(localOnlyRequests, 0)
        XCTAssertEqual(store.state(for: updatedID)?.snapshot?.planName, "合并刷新")
        XCTAssertEqual(store.state(for: addedEnabledID)?.snapshot?.planName, "合并刷新")

        await 等待条件 {
            widgetRecorder.lastStates[updatedID]?.snapshot?.planName == "合并刷新"
                && widgetRecorder.lastStates[addedEnabledID]?.snapshot?.planName == "合并刷新"
        }
        XCTAssertEqual(widgetRecorder.lastOrderedIDs, expectedOrder)
        XCTAssertEqual(
            widgetRecorder.lastStates[addedEnabledID]?.configuration.name,
            "服务端新增启用"
        )
        XCTAssertNil(widgetRecorder.lastStates[duplicateID])

        var expectedSettings = settingsBefore
        expectedSettings.displayOrder = expectedDisplayOrder
        XCTAssertEqual(settings.backupSettings, expectedSettings)
        XCTAssertEqual(settings.refreshMinutes, 30)
        XCTAssertEqual(settings.displayDimension, .weekly)
        XCTAssertEqual(settings.usageCardDensity, .compact)
        XCTAssertEqual(settings.appearance, .dark)
        XCTAssertEqual(settings.menuBarStyle, .aliasLogoProgress)
        XCTAssertFalse(settings.notificationsEnabled)
        XCTAssertEqual(settings.thresholds, AlertThresholds(low: 20, high: 80))
        XCTAssertEqual(settings.usagePreferences(for: updatedID).menuBarMetricID, "weekly")
    }

    func test覆盖同步整体替换本地凭证并删除本地独有且只刷新启用项() async throws {
        let suiteName = "ServerSyncApplyTests.overwrite.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let localStore = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: localStore)
        let localOnlyID = UUID()
        let replacedID = UUID()
        let addedDisabledID = UUID()

        try repository.replaceAll(with: [
            importFor(
                id: localOnlyID,
                name: "仅本地",
                secret: "local-only-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            ),
            importFor(
                id: replacedID,
                name: "本地异供应商",
                secret: "local-replaced-secret",
                sortOrder: 1,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ])

        let settings = AppSettings(defaults: defaults)
        settings.refreshMinutes = 15
        settings.appearance = .light
        settings.displayOrder = CredentialDisplayOrder(
            menuBarCredentialIDs: [localOnlyID, replacedID],
            popoverCredentialIDs: [localOnlyID, replacedID]
        )
        var removedPreferences = CredentialUsagePreferences.defaultValue
        removedPreferences.menuBarMetricID = "weekly"
        settings.setUsagePreferences(removedPreferences, for: localOnlyID)
        var keptPreferences = CredentialUsagePreferences.defaultValue
        keptPreferences.menuBarMetricID = "balance"
        settings.setUsagePreferences(keptPreferences, for: replacedID)

        let cache = InMemoryUsageCache()
        try cache.save(makeSnapshot(planName: "将被删除的缓存"), for: localOnlyID)
        let widgetRecorder = ServerSyncWidgetRecorder()
        let snapshot = makeSnapshot(planName: "覆盖刷新")
        let fetcher = ScriptedUsageFetcher(responses: [
            "vela_ctrl_replaced": .success(snapshot),
            "server-added-disabled": .success(snapshot),
            "local-only-secret": .success(snapshot),
            "local-replaced-secret": .success(snapshot)
        ])
        let notificationSender = NotificationSenderFake()
        let store = makeStore(
            repository: repository,
            localStore: localStore,
            fetcher: fetcher,
            notificationSender: notificationSender,
            settings: settings,
            defaults: defaults,
            cache: cache,
            widgetPublisher: { states, orderedKeyIDs in
                widgetRecorder.record(states: states, orderedKeyIDs: orderedKeyIDs)
            }
        )
        let environment = makeEnvironment(
            settings: settings,
            store: store,
            repository: repository,
            fetcher: fetcher,
            notificationSender: notificationSender,
            defaults: defaults
        )

        let settingsBefore = settings.backupSettings
        let serverCredentials = [
            ServerSyncFixtures.credential(
                id: replacedID,
                name: "服务端设计",
                secret: "vela_ctrl_replaced",
                sortOrder: 0,
                isEnabled: true,
                providerID: .opendesign,
                credentialKind: .bearerAPIKey,
                metadata: ["workspaceId": "ws-overwrite"]
            ),
            ServerSyncFixtures.credential(
                id: addedDisabledID,
                name: "服务端停用",
                secret: "server-added-disabled",
                sortOrder: 1,
                isEnabled: false,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ]
        let local = store.orderedKeyIDs.compactMap { store.state(for: $0)?.configuration }
        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: serverCredentials,
            mode: .overwrite
        )

        let result = try environment.applyServerSync(plan)

        XCTAssertEqual(result, ServerSyncApplyResult(added: 1, updated: 1, skipped: 0, removed: 1))
        XCTAssertEqual(store.orderedKeyIDs, [replacedID, addedDisabledID])
        XCTAssertEqual(repository.list().map(\.id), [replacedID, addedDisabledID])
        XCTAssertNil(store.state(for: localOnlyID))
        XCTAssertNil(try localStore.read(for: localOnlyID))

        let expectedDisplayOrder = CredentialDisplayOrder(
            menuBarCredentialIDs: [replacedID],
            popoverCredentialIDs: [replacedID, addedDisabledID]
        )
        XCTAssertEqual(settings.displayOrder, expectedDisplayOrder)
        XCTAssertEqual(AppSettings(defaults: defaults).displayOrder, expectedDisplayOrder)
        XCTAssertNil(settings.storedUsagePreferences(for: localOnlyID))
        XCTAssertEqual(settings.usagePreferences(for: replacedID).menuBarMetricID, "balance")
        XCTAssertNil(try cache.load(for: localOnlyID))

        let replaced = try XCTUnwrap(repository.list().first(where: { $0.id == replacedID }))
        XCTAssertEqual(replaced.providerID, .opendesign)
        XCTAssertEqual(replaced.credentialKind, .bearerAPIKey)
        XCTAssertEqual(replaced.name, "服务端设计")
        XCTAssertEqual(replaced.keySuffix, "")
        XCTAssertEqual(replaced.metadata["workspaceId"], "ws-overwrite")
        XCTAssertEqual(try localStore.read(for: replacedID), "vela_ctrl_replaced")
        let added = try XCTUnwrap(repository.list().first(where: { $0.id == addedDisabledID }))
        XCTAssertFalse(added.isEnabled)
        XCTAssertEqual(try localStore.read(for: addedDisabledID), "server-added-disabled")

        await 等待条件 {
            await fetcher.requestCount(for: "vela_ctrl_replaced") == 1
        }
        let replacedRequests = await fetcher.requestCount(for: "vela_ctrl_replaced")
        let disabledRequests = await fetcher.requestCount(for: "server-added-disabled")
        let removedRequests = await fetcher.requestCount(for: "local-only-secret")
        let oldSecretRequests = await fetcher.requestCount(for: "local-replaced-secret")
        XCTAssertEqual(replacedRequests, 1)
        XCTAssertEqual(disabledRequests, 0)
        XCTAssertEqual(removedRequests, 0)
        XCTAssertEqual(oldSecretRequests, 0)
        XCTAssertEqual(store.state(for: replacedID)?.snapshot?.planName, "覆盖刷新")

        await 等待条件 {
            widgetRecorder.lastStates[replacedID]?.snapshot?.planName == "覆盖刷新"
        }
        XCTAssertEqual(widgetRecorder.lastOrderedIDs, [replacedID, addedDisabledID])
        XCTAssertNil(widgetRecorder.lastStates[localOnlyID])
        XCTAssertEqual(
            widgetRecorder.lastStates[replacedID]?.configuration.providerID,
            .opendesign
        )

        var expectedSettings = settingsBefore
        expectedSettings.displayOrder = expectedDisplayOrder
        expectedSettings.credentialUsagePreferences.removeValue(forKey: localOnlyID.uuidString)
        XCTAssertEqual(settings.backupSettings, expectedSettings)
        XCTAssertEqual(settings.refreshMinutes, 15)
        XCTAssertEqual(settings.appearance, .light)
    }

    func test覆盖同步服务端为空时删除全部本地凭证() throws {
        let suiteName = "ServerSyncApplyTests.empty.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let localStore = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: localStore)
        let firstID = UUID()
        let secondID = UUID()
        try repository.replaceAll(with: [
            importFor(id: firstID, name: "一", secret: "secret-1", sortOrder: 0),
            importFor(id: secondID, name: "二", secret: "secret-2", sortOrder: 1)
        ])
        let settings = AppSettings(defaults: defaults)
        settings.displayOrder = CredentialDisplayOrder(
            menuBarCredentialIDs: [firstID],
            popoverCredentialIDs: [firstID, secondID]
        )
        var preferences = CredentialUsagePreferences.defaultValue
        preferences.menuBarMetricID = "weekly"
        settings.setUsagePreferences(preferences, for: firstID)
        let cache = InMemoryUsageCache()
        try cache.save(makeSnapshot(planName: "缓存一"), for: firstID)
        try cache.save(makeSnapshot(planName: "缓存二"), for: secondID)
        let widgetRecorder = ServerSyncWidgetRecorder()
        let fetcher = ScriptedUsageFetcher(responses: [:])
        let store = makeStore(
            repository: repository,
            localStore: localStore,
            fetcher: fetcher,
            notificationSender: NotificationSenderFake(),
            settings: settings,
            defaults: defaults,
            cache: cache,
            widgetPublisher: { states, orderedKeyIDs in
                widgetRecorder.record(states: states, orderedKeyIDs: orderedKeyIDs)
            }
        )
        let environment = makeEnvironment(
            settings: settings,
            store: store,
            repository: repository,
            fetcher: fetcher,
            notificationSender: NotificationSenderFake(),
            defaults: defaults
        )
        let settingsBefore = settings.backupSettings
        let local = store.orderedKeyIDs.compactMap { store.state(for: $0)?.configuration }
        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: [],
            mode: .overwrite
        )

        let result = try environment.applyServerSync(plan)

        XCTAssertEqual(result, ServerSyncApplyResult(added: 0, updated: 0, skipped: 0, removed: 2))
        XCTAssertTrue(repository.list().isEmpty)
        XCTAssertTrue(store.orderedKeyIDs.isEmpty)
        XCTAssertNil(try localStore.read(for: firstID))
        XCTAssertNil(try localStore.read(for: secondID))
        XCTAssertEqual(settings.displayOrder, CredentialDisplayOrder())
        XCTAssertEqual(AppSettings(defaults: defaults).displayOrder, CredentialDisplayOrder())
        XCTAssertNil(settings.storedUsagePreferences(for: firstID))
        XCTAssertNil(try cache.load(for: firstID))
        XCTAssertNil(try cache.load(for: secondID))
        XCTAssertEqual(widgetRecorder.lastOrderedIDs, [])
        XCTAssertTrue(widgetRecorder.lastStates.isEmpty)

        var expectedSettings = settingsBefore
        expectedSettings.displayOrder = CredentialDisplayOrder()
        expectedSettings.credentialUsagePreferences.removeValue(forKey: firstID.uuidString)
        XCTAssertEqual(settings.backupSettings, expectedSettings)
    }

    func test合并同步写入失败时保持本地凭证与设置不变() throws {
        let suiteName = "ServerSyncApplyTests.failure.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let localStore = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: localStore)
        let existingID = UUID()
        let newID = UUID()
        try repository.replaceAll(with: [
            importFor(
                id: existingID,
                name: "本地",
                secret: "local-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ])
        let before = repository.list()
        let settings = AppSettings(defaults: defaults)
        let fetcher = ScriptedUsageFetcher(responses: [:])
        let store = makeStore(
            repository: repository,
            localStore: localStore,
            fetcher: fetcher,
            notificationSender: NotificationSenderFake(),
            settings: settings,
            defaults: defaults
        )
        let environment = makeEnvironment(
            settings: settings,
            store: store,
            repository: repository,
            fetcher: fetcher,
            notificationSender: NotificationSenderFake(),
            defaults: defaults
        )
        let settingsBefore = settings.backupSettings
        // 手工构造一个绕过规划器的冲突计划：同 UUID 不同供应商的更新应被仓储拒绝。
        let conflictingCredential = ServerSyncFixtures.credential(
            id: existingID,
            name: "服务端 GLM",
            secret: "server-secret",
            sortOrder: 0,
            providerID: .glm,
            credentialKind: .apiKey
        )
        let addedCredential = ServerSyncFixtures.credential(
            id: newID,
            name: "新增",
            secret: "new-secret",
            sortOrder: 1,
            providerID: .glm,
            credentialKind: .apiKey
        )
        let plan = ServerSyncPlan(
            mode: .merge,
            items: [
                ServerSyncPlanItem(serverCredential: conflictingCredential, action: .update),
                ServerSyncPlanItem(serverCredential: addedCredential, action: .add)
            ],
            localOnly: [],
            finalOrder: [existingID, newID],
            finalCounts: ServerSyncFinalCounts(
                added: 1,
                updated: 1,
                skippedConflict: 0,
                skippedDuplicate: 0,
                localOnly: 0,
                removed: 0,
                resultingTotal: 2
            )
        )

        XCTAssertThrowsError(try environment.applyServerSync(plan)) { error in
            XCTAssertEqual(error as? KeyRepositoryError, .invalidConfiguration)
        }

        XCTAssertEqual(repository.list(), before)
        XCTAssertEqual(store.orderedKeyIDs, [existingID])
        XCTAssertEqual(store.state(for: existingID)?.configuration.name, "本地")
        XCTAssertEqual(try localStore.read(for: existingID), "local-secret")
        XCTAssertNil(try localStore.read(for: newID))
        XCTAssertEqual(settings.backupSettings, settingsBefore)
    }

    func test同步后菜单栏管理列表弹窗与凭证管理立即反映新凭证并触发观察回调() async throws {
        let suiteName = "ServerSyncApplyTests.regression.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let localStore = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: localStore)
        let localID = UUID()
        let addedEnabledID = UUID()
        let addedDisabledID = UUID()
        try repository.replaceAll(with: [
            importFor(
                id: localID,
                name: "本地账号",
                secret: "local-account-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ])

        let settings = AppSettings(defaults: defaults)
        settings.displayOrder = CredentialDisplayOrder(
            menuBarCredentialIDs: [localID],
            popoverCredentialIDs: [localID]
        )
        let snapshot = makeSnapshot(planName: "新增刷新")
        let fetcher = ScriptedUsageFetcher(responses: [
            "server-new-enabled": .success(snapshot)
        ])
        let notificationSender = NotificationSenderFake()
        let store = makeStore(
            repository: repository,
            localStore: localStore,
            fetcher: fetcher,
            notificationSender: notificationSender,
            settings: settings,
            defaults: defaults
        )
        let environment = makeEnvironment(
            settings: settings,
            store: store,
            repository: repository,
            fetcher: fetcher,
            notificationSender: notificationSender,
            defaults: defaults
        )
        let local = store.orderedKeyIDs.compactMap { store.state(for: $0)?.configuration }
        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: [
                ServerSyncFixtures.credential(
                    id: addedEnabledID,
                    name: "服务端新启用",
                    secret: "server-new-enabled",
                    sortOrder: 0,
                    isEnabled: true,
                    providerID: .glm,
                    credentialKind: .apiKey
                ),
                ServerSyncFixtures.credential(
                    id: addedDisabledID,
                    name: "服务端新停用",
                    secret: "server-new-disabled",
                    sortOrder: 1,
                    isEnabled: false,
                    providerID: .commandCode,
                    credentialKind: .bearerAPIKey
                )
            ],
            mode: .merge
        )

        let observationExpectation = expectation(description: "同步更新 displayOrder 与 store 观察")
        withObservationTracking {
            _ = settings.displayOrder
            _ = store.visibleKeyIDs
            _ = store.orderedKeyIDs
            _ = store.states
        } onChange: {
            observationExpectation.fulfill()
        }

        let result = try environment.applyServerSync(plan)
        XCTAssertEqual(result, ServerSyncApplyResult(added: 2, updated: 0, skipped: 0, removed: 0))
        await fulfillment(of: [observationExpectation], timeout: 1)

        let enabledIDs = Set(store.visibleKeyIDs)
        let visibility = settings.displayOrder.visible(enabledIDs: enabledIDs)
        // 菜单栏管理与弹窗都按同一派生链读取：displayOrder.visible -> store.state(for:)。
        let menuBarManagementStates = visibility.popoverIDs.compactMap { store.state(for: $0) }
        XCTAssertEqual(menuBarManagementStates.map(\.configuration.id), [localID, addedEnabledID])
        XCTAssertEqual(
            menuBarManagementStates.map(\.configuration.name),
            ["本地账号", "服务端新启用"]
        )
        XCTAssertEqual(visibility.menuBarIDs, [localID, addedEnabledID])
        XCTAssertEqual(visibility.popoverIDs, [localID, addedEnabledID])

        let providerCounts = visibility.popoverIDs.reduce(into: [ProviderID: Int]()) { counts, id in
            guard let providerID = store.state(for: id)?.configuration.providerID else { return }
            counts[providerID, default: 0] += 1
        }
        XCTAssertEqual(providerCounts[.deepseek], 1)
        XCTAssertEqual(providerCounts[.glm], 1)
        XCTAssertEqual(providerCounts[.commandCode], nil)

        let filterOptions = ProviderFilterMenuModel.options(
            counts: providerCounts,
            allCount: visibility.popoverIDs.count,
            providerName: { providerID in
                ProviderRegistry.builtInDescriptors.first { $0.id == providerID }?.displayName
                    ?? providerID.rawValue
            }
        )
        XCTAssertEqual(filterOptions.first?.count, 2)
        XCTAssertEqual(
            filterOptions.first { $0.providerID == .glm }?.count,
            1
        )
        XCTAssertFalse(filterOptions.contains { $0.providerID == .commandCode })

        let ordering = CredentialOrderingController(
            settings: settings,
            addCredential: { _ in
                CredentialAddOutcome(saveResult: .saved, addedCredentialID: nil)
            },
            setKeyEnabled: { _, _ in },
            delete: { _ in }
        )
        let managementModel = CredentialManagementModel(
            store: store,
            settings: settings,
            ordering: ordering,
            updateCredential: { _, _ in .saved }
        )
        XCTAssertEqual(
            managementModel.allStates.map(\.configuration.id),
            [localID, addedEnabledID, addedDisabledID]
        )
        XCTAssertEqual(
            managementModel.allStates.map(\.configuration.name),
            ["本地账号", "服务端新启用", "服务端新停用"]
        )
        XCTAssertEqual(managementModel.enabledCount, 2)
        XCTAssertEqual(managementModel.disabledCount, 1)
        XCTAssertEqual(managementModel.providerCount, 3)
        XCTAssertTrue(
            managementModel.providerFilterDescriptors.contains { $0.id == .glm }
        )
        XCTAssertEqual(
            managementModel.allStates.first { $0.configuration.id == addedEnabledID }?
                .configuration.isEnabled,
            true
        )
        XCTAssertEqual(
            managementModel.allStates.first { $0.configuration.id == addedDisabledID }?
                .configuration.isEnabled,
            false
        )

        let persistedOrder = AppSettings(defaults: defaults).displayOrder
        XCTAssertEqual(
            persistedOrder,
            CredentialDisplayOrder(
                menuBarCredentialIDs: [localID, addedEnabledID],
                popoverCredentialIDs: [localID, addedEnabledID, addedDisabledID]
            )
        )

        await 等待条件 {
            await fetcher.requestCount(for: "server-new-enabled") == 1
        }
        XCTAssertEqual(store.state(for: addedEnabledID)?.snapshot?.planName, "新增刷新")
        XCTAssertNil(store.state(for: localID)?.snapshot)
    }

    func test覆盖同步删除正在刷新的凭证时清理缓存与刷新状态() async throws {
        let suiteName = "ServerSyncApplyTests.refreshing-removed.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let localStore = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: localStore)
        let localOnlyID = UUID()
        let keptID = UUID()
        try repository.replaceAll(with: [
            importFor(
                id: localOnlyID,
                name: "仅本地",
                secret: "local-only-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            ),
            importFor(
                id: keptID,
                name: "保留本地",
                secret: "local-kept-secret",
                sortOrder: 1,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ])
        let settings = AppSettings(defaults: defaults)
        settings.displayOrder = CredentialDisplayOrder(
            menuBarCredentialIDs: [localOnlyID, keptID],
            popoverCredentialIDs: [localOnlyID, keptID]
        )
        let cache = InMemoryUsageCache()
        try cache.save(makeSnapshot(planName: "旧缓存"), for: localOnlyID)
        let snapshot = makeSnapshot(planName: "保留刷新")
        let fetcher = ScriptedUsageFetcher(responses: [
            "local-only-secret": .suspended,
            "server-kept-secret": .success(snapshot)
        ])
        let notificationSender = NotificationSenderFake()
        let store = makeStore(
            repository: repository,
            localStore: localStore,
            fetcher: fetcher,
            notificationSender: notificationSender,
            settings: settings,
            defaults: defaults,
            cache: cache
        )
        let environment = makeEnvironment(
            settings: settings,
            store: store,
            repository: repository,
            fetcher: fetcher,
            notificationSender: notificationSender,
            defaults: defaults
        )

        let refreshTask = Task { await store.refresh(keyID: localOnlyID) }
        await 等待条件 {
            let requested = await fetcher.requestCount(for: "local-only-secret")
            return requested == 1 && store.state(for: localOnlyID)?.isRefreshing == true
        }
        XCTAssertTrue(store.isRefreshing)

        let local = store.orderedKeyIDs.compactMap { store.state(for: $0)?.configuration }
        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: [
                ServerSyncFixtures.credential(
                    id: keptID,
                    name: "服务端保留",
                    secret: "server-kept-secret",
                    sortOrder: 0,
                    isEnabled: true,
                    providerID: .deepseek,
                    credentialKind: .apiKey
                )
            ],
            mode: .overwrite
        )
        let result = try environment.applyServerSync(plan)

        XCTAssertEqual(result, ServerSyncApplyResult(added: 0, updated: 1, skipped: 0, removed: 1))
        XCTAssertNil(store.state(for: localOnlyID))
        XCTAssertNil(try cache.load(for: localOnlyID))
        XCTAssertFalse(store.isRefreshing)
        XCTAssertEqual(store.state(for: keptID)?.configuration.name, "服务端保留")
        XCTAssertEqual(
            settings.displayOrder,
            CredentialDisplayOrder(
                menuBarCredentialIDs: [keptID],
                popoverCredentialIDs: [keptID]
            )
        )

        await fetcher.resume("local-only-secret", with: .success(nil))
        await refreshTask.value
        XCTAssertNil(store.state(for: localOnlyID))
        XCTAssertFalse(store.isRefreshing)
        await 等待条件 {
            await fetcher.requestCount(for: "server-kept-secret") == 1
        }
        XCTAssertEqual(store.state(for: keptID)?.snapshot?.planName, "保留刷新")
    }

    private func importFor(
        id: UUID,
        name: String,
        secret: String,
        sortOrder: Int,
        isEnabled: Bool = true,
        providerID: ProviderID = .deepseek,
        credentialKind: CredentialKind = .apiKey,
        metadata: [String: String] = [:]
    ) -> KeyRepository.CredentialImport {
        KeyRepository.CredentialImport(
            configuration: KeyConfiguration(
                id: id,
                name: name,
                keySuffix: "",
                sortOrder: sortOrder,
                isEnabled: isEnabled,
                providerID: providerID,
                credentialKind: credentialKind,
                metadata: metadata
            ),
            secret: secret
        )
    }

    private func makeSnapshot(planName: String) -> UsageSnapshot {
        UsageSnapshot(
            planName: planName,
            kind: .tokenPack,
            fiveHour: nil,
            weekly: nil,
            token: UsageMetric(
                used: 10,
                limit: 100,
                remaining: 90,
                percent: 10,
                unit: .token,
                windowEnd: nil
            ),
            allowedModels: [],
            fetchedAt: Date(timeIntervalSince1970: 1_786_291_200)
        )
    }

    private func makeStore(
        repository: KeyRepository,
        localStore: LocalKeyStore,
        fetcher: ScriptedUsageFetcher,
        notificationSender: NotificationSenderFake,
        settings: AppSettings,
        defaults: UserDefaults,
        cache: InMemoryUsageCache = InMemoryUsageCache(),
        widgetPublisher: (@MainActor @Sendable ([UUID: KeyUsageState], [UUID]) -> Void)? = nil
    ) -> UsageStore {
        UsageStore(
            keyRepository: repository,
            localStore: localStore,
            apiClient: fetcher,
            cache: cache,
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: notificationSender,
            defaults: defaults,
            refreshMinutes: settings.refreshMinutes,
            notificationsEnabled: settings.notificationsEnabled,
            widgetPublisher: widgetPublisher,
            now: { Date(timeIntervalSince1970: 10_000) }
        )
    }

    private func makeEnvironment(
        settings: AppSettings,
        store: UsageStore,
        repository: KeyRepository,
        fetcher: ScriptedUsageFetcher,
        notificationSender: NotificationSenderFake,
        defaults: UserDefaults
    ) -> AppEnvironment {
        AppEnvironment(
            settings: settings,
            store: store,
            refreshScheduler: ServerSyncRefreshSchedulerStub(),
            loginItemManager: ServerSyncLoginItemManagerStub(),
            keyRepository: repository,
            apiClient: fetcher,
            notificationSender: notificationSender,
            applicationNotificationCenter: NotificationCenter(),
            gitHubTokenStore: AppLocalGitHubTokenStore(defaults: defaults),
            serverSyncPasswordStore: AppLocalServerSyncPasswordStore(defaults: defaults),
            serverSyncAddressStore: AppLocalServerSyncAddressStore(defaults: defaults)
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

private final class ServerSyncRefreshSchedulerStub: RefreshScheduling {
    func start(minutes: Int, onTick: @escaping @Sendable () -> Void) {}
    func reschedule(minutes: Int) {}
    func stop() {}
}

private struct ServerSyncLoginItemManagerStub: LoginItemManaging {
    var isEnabled: Bool { false }
    func setEnabled(_ enabled: Bool) throws {}
}

private final class ServerSyncWidgetRecorder {
    private(set) var lastStates: [UUID: KeyUsageState] = [:]
    private(set) var lastOrderedIDs: [UUID] = []

    func record(states: [UUID: KeyUsageState], orderedKeyIDs: [UUID]) {
        lastStates = states
        lastOrderedIDs = orderedKeyIDs
    }
}
