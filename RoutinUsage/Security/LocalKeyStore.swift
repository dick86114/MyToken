import Foundation

final class LocalKeyStore: CredentialStoring, @unchecked Sendable {
    private let defaults: UserDefaults?
    private let secretFileStore: PrivateSecretFileStore?
    private let keyPrefix: String

    /// 旧版 UserDefaults 存储，仅用于旧用户迁移与隔离测试注入；
    /// 生产启动路径通过 `secretFileStore` 写入应用私有目录。
    init(defaults: UserDefaults = .standard, keyPrefix: String = "planKey.") {
        self.defaults = defaults
        self.secretFileStore = nil
        self.keyPrefix = keyPrefix
    }

    init(secretFileStore: PrivateSecretFileStore, keyPrefix: String = "planKey.") {
        self.defaults = nil
        self.secretFileStore = secretFileStore
        self.keyPrefix = keyPrefix
    }

    func save(_ secret: String, for id: UUID) throws {
        let key = storageKey(for: id)
        if let secretFileStore {
            try secretFileStore.writeData(Data(secret.utf8), forKey: key)
        } else {
            defaults?.set(secret, forKey: key)
        }
    }

    func read(for id: UUID) throws -> String? {
        let key = storageKey(for: id)
        if let secretFileStore {
            guard let data = try secretFileStore.readData(forKey: key) else {
                return nil
            }
            return String(decoding: data, as: UTF8.self)
        }
        return defaults?.string(forKey: key)
    }

    func delete(for id: UUID) throws {
        let key = storageKey(for: id)
        if let secretFileStore {
            try secretFileStore.delete(forKey: key)
        } else {
            defaults?.removeObject(forKey: key)
        }
    }

    private func storageKey(for id: UUID) -> String {
        "\(keyPrefix)\(id.uuidString)"
    }
}
