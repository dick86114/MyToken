import XCTest
@testable import RoutinUsage

final class ConfigurationBackupTests: XCTestCase {
    @MainActor
    func test配置备份往返保留凭证和偏好() throws {
        let context = try makeContext()
        let id = UUID()
        try context.repository.replaceAll(with: [
            makeImport(
                id: id,
                name: "工作机",
                secret: "sk-test",
                providerID: .deepseek
            ),
        ])
        let settings = AppSettings(defaults: context.defaults)
        settings.refreshMinutes = 30
        settings.displayDimension = .weekly
        settings.usageCardDensity = .full
        var colorRules = settings.menuBarColorRules
        colorRules.warningThreshold = 35
        colorRules.criticalThreshold = 75
        settings.menuBarColorRules = colorRules
        settings.menuBarHidesUnits = true
        settings.displayOrder = CredentialDisplayOrder(
            menuBarCredentialIDs: [id],
            popoverCredentialIDs: [id]
        )
        var preferences = CredentialUsagePreferences.defaultValue
        preferences.menuBarMetricID = "weekly"
        preferences.menuBarStyle = .stacked
        settings.setUsagePreferences(preferences, for: id)

        let backup = try ConfigurationBackupService.makeBackup(
            settings: settings,
            credentials: context.repository.list(),
            secretReader: { try? context.store.read(for: $0) }
        )
        let data = try ConfigurationBackupService.data(for: backup)
        let decoded = try ConfigurationBackupService.backup(from: data)

        XCTAssertEqual(decoded.schemaVersion, 1)
        XCTAssertEqual(decoded.credentials.map(\.id), [id])
        XCTAssertEqual(decoded.credentials.first?.secret, "sk-test")
        XCTAssertEqual(decoded.settings.refreshMinutes, 30)
        XCTAssertEqual(decoded.settings.displayDimension, .weekly)
        XCTAssertEqual(decoded.settings.usageCardDensity, .full)
        XCTAssertEqual(decoded.settings.menuBarColorRules, colorRules)
        XCTAssertTrue(decoded.settings.menuBarHidesUnits)
        XCTAssertEqual(decoded.settings.updateChannel, .direct)
        XCTAssertEqual(decoded.settings.displayOrder.menuBarCredentialIDs, [id])
        XCTAssertEqual(decoded.settings.credentialUsagePreferences[id.uuidString]?.menuBarMetricID, "weekly")
        XCTAssertEqual(
            decoded.settings.credentialUsagePreferences[id.uuidString]?.menuBarStyle,
            .stacked
        )
    }

    @MainActor
    func test旧备份携带CDN更新设置时导出归一化为官方直连默认值() throws {
        let context = try makeContext()
        let settings = AppSettings(defaults: context.defaults)
        var legacySettings = settings.backupSettings
        legacySettings.updateChannel = .cdn
        legacySettings.updateCDNBase = "https://ghfast.top"
        let legacyBackup = ConfigurationBackupV1(
            schemaVersion: ConfigurationBackupV1.schemaVersion,
            exportedAt: .now,
            settings: legacySettings,
            credentials: []
        )
        let decodedLegacy = try ConfigurationBackupService.backup(
            from: ConfigurationBackupService.data(for: legacyBackup)
        )
        XCTAssertEqual(decodedLegacy.settings.updateChannel, .cdn)

        settings.applyBackup(decodedLegacy.settings)
        XCTAssertEqual(settings.updateChannel, .direct)
        XCTAssertEqual(settings.updateCDNBase, AppSettings.cdnBases[0])

        let exported = try ConfigurationBackupService.data(
            for: ConfigurationBackupService.makeBackup(
                settings: settings,
                credentials: context.repository.list(),
                secretReader: { _ in nil }
            )
        )
        let root = try XCTUnwrap(
            JSONSerialization.jsonObject(with: exported) as? [String: Any]
        )
        let settingsObject = try XCTUnwrap(root["settings"] as? [String: Any])
        XCTAssertEqual(settingsObject["updateChannel"] as? String, "direct")
        XCTAssertEqual(settingsObject["updateCDNBase"] as? String, "https://ghfast.top")
    }

    @MainActor
    func test旧备份缺少菜单栏单位设置时默认显示单位() throws {
        let context = try makeContext()
        let backup = ConfigurationBackupV1(
            schemaVersion: ConfigurationBackupV1.schemaVersion,
            exportedAt: .now,
            settings: AppSettings(defaults: context.defaults).backupSettings,
            credentials: []
        )
        let data = try ConfigurationBackupService.data(for: backup)
        var root = try XCTUnwrap(
            JSONSerialization.jsonObject(with: data) as? [String: Any]
        )
        var settingsObject = try XCTUnwrap(root["settings"] as? [String: Any])
        settingsObject.removeValue(forKey: "menuBarHidesUnits")
        root["settings"] = settingsObject
        let strippedData = try JSONSerialization.data(withJSONObject: root)

        let decoded = try ConfigurationBackupService.backup(from: strippedData)

        XCTAssertFalse(decoded.settings.menuBarHidesUnits)
    }

    @MainActor
    func test旧火山备份缺少AccessKeyID时仍按原样导入() throws {
        let context = try makeContext()
        let id = UUID()
        let backup = ConfigurationBackupV1(
            schemaVersion: ConfigurationBackupV1.schemaVersion,
            exportedAt: .now,
            settings: AppSettings(defaults: context.defaults).backupSettings,
            credentials: [
                ConfigurationBackupCredential(
                    id: id,
                    name: "火山方舟",
                    secret: "secret-access-key",
                    sortOrder: 0,
                    isEnabled: true,
                    providerID: .volcengine,
                    credentialKind: .accessKeyPair,
                    metadata: ["region": "cn-beijing", "planType": "agent"]
                )
            ]
        )

        let decoded = try ConfigurationBackupService.backup(
            from: ConfigurationBackupService.data(for: backup)
        )

        XCTAssertEqual(decoded.credentials.first?.id, id)
        XCTAssertEqual(decoded.credentials.first?.secret, "secret-access-key")
        XCTAssertEqual(decoded.credentials.first?.metadata["region"], "cn-beijing")
        XCTAssertNil(decoded.credentials.first?.metadata["accessKeyID"])
    }

    @MainActor
    func test配置备份保留火山方舟AccessKeyID和阈值元数据() throws {
        let context = try makeContext()
        let id = UUID()
        try context.repository.replaceAll(with: [
            KeyRepository.CredentialImport(
                configuration: KeyConfiguration(
                    id: id,
                    name: "Agent Plan",
                    keySuffix: "test",
                    sortOrder: 0,
                    providerID: .volcengine,
                    credentialKind: .accessKeyPair,
                    metadata: [
                        "accessKeyID": "AKLT-example",
                        "region": "cn-beijing",
                        "planType": "agent",
                        "balanceWarningThreshold": "12.5",
                        "internalUnsafeValue": "should-remove"
                    ]
                ),
                secret: "secret-access-key"
            )
        ])

        let backup = try ConfigurationBackupService.makeBackup(
            settings: AppSettings(defaults: context.defaults),
            credentials: context.repository.list(),
            secretReader: { try? context.store.read(for: $0) }
        )
        let decoded = try ConfigurationBackupService.backup(
            from: ConfigurationBackupService.data(for: backup)
        )

        XCTAssertEqual(decoded.credentials.first?.metadata["accessKeyID"], "AKLT-example")
        XCTAssertEqual(decoded.credentials.first?.metadata["region"], "cn-beijing")
        XCTAssertEqual(decoded.credentials.first?.metadata["planType"], "agent")
        XCTAssertEqual(decoded.credentials.first?.metadata["balanceWarningThreshold"], "12.5")
        XCTAssertNil(decoded.credentials.first?.metadata["internalUnsafeValue"])
    }

    @MainActor
    func test导入备份替换旧凭证并保留凭证ID() throws {
        let context = try makeContext()
        let oldConfiguration = try context.repository.add(name: "旧账号", secret: "plan-old1")

        let importedID = UUID()
        let configuration = KeyConfiguration(
            id: importedID,
            name: "新账号",
            keySuffix: "test",
            sortOrder: 0,
            isEnabled: false,
            providerID: .deepseek,
            credentialKind: .apiKey
        )
        try context.repository.replaceAll(with: [
            KeyRepository.CredentialImport(configuration: configuration, secret: "sk-imported"),
        ])

        let configurations = context.repository.list()
        XCTAssertEqual(configurations.map(\.id), [importedID])
        XCTAssertEqual(configurations.first?.name, "新账号")
        XCTAssertEqual(configurations.first?.isEnabled, false)
        XCTAssertEqual(configurations.first?.keySuffix, "")
        XCTAssertEqual(try context.repository.read(id: importedID), "sk-imported")
        XCTAssertNil(try? context.store.read(for: oldConfiguration.id))
    }

    private func makeContext() throws -> (defaults: UserDefaults, repository: KeyRepository, store: LocalKeyStore) {
        let suiteName = "ConfigurationBackupTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defaults.removePersistentDomain(forName: suiteName)
        let store = LocalKeyStore(defaults: defaults)
        return (defaults, KeyRepository(defaults: defaults, localStore: store), store)
    }

    private func makeImport(
        id: UUID,
        name: String,
        secret: String,
        providerID: ProviderID
    ) -> KeyRepository.CredentialImport {
        KeyRepository.CredentialImport(
            configuration: KeyConfiguration(
                id: id,
                name: name,
                keySuffix: KeyCredentialPolicy.metadataSuffix(for: secret),
                sortOrder: 0,
                providerID: providerID,
                credentialKind: .apiKey
            ),
            secret: secret
        )
    }
}
