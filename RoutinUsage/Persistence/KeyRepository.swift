import Foundation

enum KeyRepositoryError: LocalizedError, Equatable, Sendable {
    case invalidName
    case invalidSecret
    case configurationNotFound
    case invalidConfiguration

    var errorDescription: String? {
        switch self {
        case .invalidName:
            return "显示名称不能是 plan Key"
        case .invalidSecret:
            return "plan Key 内容至少需要 4 位"
        case .configurationNotFound:
            return "未找到 Key 配置"
        case .invalidConfiguration:
            return "配置数据无效"
        }
    }
}

final class KeyRepository {
    private let defaults: UserDefaults
    private let localStore: any CredentialStoring
    private let storageKey = "keyConfigurations"

    init(defaults: UserDefaults = .standard, localStore: (any CredentialStoring)? = nil) {
        self.defaults = defaults
        self.localStore = localStore ?? LocalKeyStore(secretFileStore: PrivateSecretFileStore())
        migrateLegacyMetadata()
    }

    func list() -> [KeyConfiguration] {
        guard let configurations = storedConfigurations() else {
            return []
        }
        return configurations.sorted { $0.sortOrder < $1.sortOrder }
    }

    func read(id: UUID) throws -> String? {
        guard list().contains(where: { $0.id == id }) else {
            throw KeyRepositoryError.configurationNotFound
        }
        return try localStore.read(for: id)
    }

    @discardableResult
    func add(name: String, secret: String) throws -> KeyConfiguration {
        try add(
            name: name,
            secret: secret,
            providerID: .routin,
            credentialKind: .bearerAPIKey,
            metadata: [:]
        )
    }

    @discardableResult
    func add(
        name: String,
        secret: String,
        providerID: ProviderID,
        credentialKind: CredentialKind,
        metadata: [String: String]
    ) throws -> KeyConfiguration {
        let normalizedName = try validate(name: name, secret: secret, providerID: providerID)
        var configurations = list()
        let configuration = KeyConfiguration(
            id: UUID(),
            name: normalizedName,
            keySuffix: KeyCredentialPolicy.metadataSuffix(for: secret),
            sortOrder: configurations.count,
            isEnabled: true,
            providerID: providerID,
            credentialKind: credentialKind,
            metadata: metadata
        )

        try localStore.save(secret, for: configuration.id)
        configurations.append(configuration)
        persist(configurations)
        return configuration
    }

    @discardableResult
    func update(id: UUID, name: String, secret: String) throws -> KeyConfiguration {
        guard let current = list().first(where: { $0.id == id }) else {
            throw KeyRepositoryError.configurationNotFound
        }
        return try update(
            id: id,
            name: name,
            secret: secret,
            providerID: current.providerID,
            credentialKind: current.credentialKind,
            metadata: current.metadata
        )
    }

    @discardableResult
    func update(
        id: UUID,
        name: String,
        secret: String,
        providerID: ProviderID,
        credentialKind: CredentialKind,
        metadata: [String: String]
    ) throws -> KeyConfiguration {
        let normalizedName = try validate(name: name, secret: secret, providerID: providerID)
        var configurations = list()
        guard let index = configurations.firstIndex(where: { $0.id == id }) else {
            throw KeyRepositoryError.configurationNotFound
        }
        let configuration = KeyConfiguration(
            id: id,
            name: normalizedName,
            keySuffix: KeyCredentialPolicy.metadataSuffix(for: secret),
            sortOrder: configurations[index].sortOrder,
            isEnabled: configurations[index].isEnabled,
            providerID: providerID,
            credentialKind: credentialKind,
            metadata: metadata
        )

        try localStore.save(secret, for: id)
        configurations[index] = configuration
        persist(configurations)
        return configuration
    }

    func delete(id: UUID) throws {
        var configurations = list()
        guard configurations.contains(where: { $0.id == id }) else {
            throw KeyRepositoryError.configurationNotFound
        }

        try localStore.delete(for: id)
        configurations.removeAll { $0.id == id }
        persist(normalized(configurations))
    }

    func move(fromOffsets source: IndexSet, toOffset destination: Int) {
        var configurations = list()
        let validSource = source.filter { configurations.indices.contains($0) }
        guard !validSource.isEmpty, (0...configurations.count).contains(destination) else {
            return
        }

        let moving = validSource.map { configurations[$0] }
        for index in validSource.reversed() {
            configurations.remove(at: index)
        }
        let removedBeforeDestination = validSource.filter { $0 < destination }.count
        let insertionIndex = destination - removedBeforeDestination
        configurations.insert(contentsOf: moving, at: insertionIndex)
        persist(normalized(configurations))
    }

    struct CredentialImport {
        let configuration: KeyConfiguration
        let secret: String
    }

    func replaceAll(with imports: [CredentialImport]) throws {
        var configurations: [KeyConfiguration] = []
        configurations.reserveCapacity(imports.count)
        for (index, credentialImport) in imports.enumerated() {
            let normalizedName = try Self.validateConfiguration(
                name: credentialImport.configuration.name,
                secret: credentialImport.secret,
                providerID: credentialImport.configuration.providerID
            )
            configurations.append(
                KeyConfiguration(
                    id: credentialImport.configuration.id,
                    name: normalizedName,
                    keySuffix: KeyCredentialPolicy.metadataSuffix(for: credentialImport.secret),
                    sortOrder: index,
                    isEnabled: credentialImport.configuration.isEnabled,
                    providerID: credentialImport.configuration.providerID,
                    credentialKind: credentialImport.configuration.credentialKind,
                    metadata: credentialImport.configuration.metadata
                )
            )
        }
        let ids = configurations.map(\.id)
        guard Set(ids).count == ids.count else {
            throw KeyRepositoryError.invalidConfiguration
        }

        for credentialImport in imports {
            try localStore.save(credentialImport.secret, for: credentialImport.configuration.id)
        }
        let importedIDs = Set(ids)
        for configuration in list() where !importedIDs.contains(configuration.id) {
            try? localStore.delete(for: configuration.id)
        }
        persist(normalized(configurations))
    }

    /// 合并应用服务器同步结果：先对所有导入项做完整校验，再写入密钥与配置。
    /// 同 ID 的本地凭证原位更新（保持本地排序位置，采用服务端的名称、密钥、
    /// 类型、metadata 与启用状态），新 ID 按导入顺序追加到末尾；`removingLocal`
    /// 中的本地独有凭证会被删除。任意校验失败都不会写入任何密钥或配置。
    func applyServerSync(
        imports: [CredentialImport],
        removingLocal: Set<UUID> = []
    ) throws {
        let existing = list()
        var existingByID: [UUID: KeyConfiguration] = [:]
        for configuration in existing where existingByID[configuration.id] == nil {
            existingByID[configuration.id] = configuration
        }

        var validatedImports: [(import: CredentialImport, normalizedName: String)] = []
        validatedImports.reserveCapacity(imports.count)
        var importedIDs: Set<UUID> = []
        for credentialImport in imports {
            let normalizedName = try Self.validateConfiguration(
                name: credentialImport.configuration.name,
                secret: credentialImport.secret,
                providerID: credentialImport.configuration.providerID
            )
            guard importedIDs.insert(credentialImport.configuration.id).inserted else {
                throw KeyRepositoryError.invalidConfiguration
            }
            if let existingConfiguration = existingByID[credentialImport.configuration.id],
               existingConfiguration.providerID != credentialImport.configuration.providerID {
                // 同 UUID 不同供应商属于冲突，合并路径绝不覆盖。
                throw KeyRepositoryError.invalidConfiguration
            }
            validatedImports.append((credentialImport, normalizedName))
        }

        let importsByID = Dictionary(
            validatedImports.map { ($0.import.configuration.id, $0) },
            uniquingKeysWith: { first, _ in first }
        )

        var merged: [KeyConfiguration] = []
        merged.reserveCapacity(existing.count + validatedImports.count)
        for configuration in existing {
            if let update = importsByID[configuration.id] {
                let imported = update.import.configuration
                merged.append(KeyConfiguration(
                    id: configuration.id,
                    name: update.normalizedName,
                    keySuffix: KeyCredentialPolicy.metadataSuffix(for: update.import.secret),
                    sortOrder: configuration.sortOrder,
                    isEnabled: imported.isEnabled,
                    providerID: imported.providerID,
                    credentialKind: imported.credentialKind,
                    metadata: imported.metadata
                ))
            } else if removingLocal.contains(configuration.id) {
                continue
            } else {
                merged.append(configuration)
            }
        }
        for update in validatedImports where existingByID[update.import.configuration.id] == nil {
            let imported = update.import.configuration
            merged.append(KeyConfiguration(
                id: imported.id,
                name: update.normalizedName,
                keySuffix: KeyCredentialPolicy.metadataSuffix(for: update.import.secret),
                sortOrder: merged.count,
                isEnabled: imported.isEnabled,
                providerID: imported.providerID,
                credentialKind: imported.credentialKind,
                metadata: imported.metadata
            ))
        }

        let normalizedConfigurations = normalized(merged)
        let ids = normalizedConfigurations.map(\.id)
        guard Set(ids).count == ids.count else {
            throw KeyRepositoryError.invalidConfiguration
        }

        for update in validatedImports {
            try localStore.save(update.import.secret, for: update.import.configuration.id)
        }
        for configuration in existing
        where removingLocal.contains(configuration.id) && !importedIDs.contains(configuration.id) {
            try? localStore.delete(for: configuration.id)
        }
        persist(normalizedConfigurations)
    }

    private func validate(name: String, secret: String, providerID: ProviderID = .routin) throws -> String {
        try Self.validateConfiguration(name: name, secret: secret, providerID: providerID)
    }

    static func validateConfiguration(
        name: String,
        secret: String,
        providerID: ProviderID
    ) throws -> String {
        let normalizedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !normalizedName.isEmpty, KeyCredentialPolicy.isSafeDisplayName(normalizedName) else {
            throw KeyRepositoryError.invalidName
        }
        if providerID == .routin {
            guard KeyCredentialPolicy.hasValidPrefix(secret),
                  KeyCredentialPolicy.hasSufficientSecretPayload(secret)
            else {
                throw KeyRepositoryError.invalidSecret
            }
        } else {
            guard !secret.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                throw KeyRepositoryError.invalidSecret
            }
        }
        return normalizedName
    }

    @discardableResult
    func setEnabled(id: UUID, enabled: Bool) throws -> KeyConfiguration {
        var configurations = list()
        guard let index = configurations.firstIndex(where: { $0.id == id }) else {
            throw KeyRepositoryError.configurationNotFound
        }
        let current = configurations[index]
        let updated = KeyConfiguration(
            id: current.id,
            name: current.name,
            keySuffix: current.keySuffix,
            sortOrder: current.sortOrder,
            isEnabled: enabled,
            providerID: current.providerID,
            credentialKind: current.credentialKind,
            metadata: current.metadata
        )
        configurations[index] = updated
        persist(configurations)
        return updated
    }

    private func normalized(_ configurations: [KeyConfiguration]) -> [KeyConfiguration] {
        configurations.enumerated().map { index, configuration in
            KeyConfiguration(
                id: configuration.id,
                name: configuration.name,
                keySuffix: configuration.keySuffix,
                sortOrder: index,
                isEnabled: configuration.isEnabled,
                providerID: configuration.providerID,
                credentialKind: configuration.credentialKind,
                metadata: configuration.metadata
            )
        }
    }

    private func migrateLegacyMetadata() {
        guard let configurations = storedConfigurations() else {
            return
        }

        let sanitized = configurations.map { configuration in
            let secret: String?
            do {
                secret = try localStore.read(for: configuration.id)
            } catch {
                secret = nil
            }
            return KeyConfiguration(
                id: configuration.id,
                name: KeyCredentialPolicy.safeDisplayName(configuration.name),
                keySuffix: KeyCredentialPolicy.sanitizedMetadataSuffix(
                    persistedSuffix: configuration.keySuffix,
                    storedSecret: secret
                ),
                sortOrder: configuration.sortOrder,
                isEnabled: configuration.isEnabled,
                providerID: configuration.providerID,
                credentialKind: configuration.credentialKind,
                metadata: configuration.metadata
            )
        }
        guard sanitized != configurations else {
            return
        }
        persist(sanitized)
    }

    private func storedConfigurations() -> [KeyConfiguration]? {
        guard let data = defaults.data(forKey: storageKey) else {
            return nil
        }
        return try? JSONDecoder().decode([KeyConfiguration].self, from: data)
    }

    private func persist(_ configurations: [KeyConfiguration]) {
        let data = try! JSONEncoder().encode(configurations)
        defaults.set(data, forKey: storageKey)
    }
}
