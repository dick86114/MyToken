import Darwin
import Foundation

enum PrivateSecretStoreError: Error, Equatable {
    case createFileFailed
    case writeFailed(Int32)
}

/// 凭证明文文件存储：位于 `Application Support/MyToken/Secrets` 独立目录，
/// 目录权限 `0700`、文件权限 `0600`，写入采用同目录临时文件 + 原子 rename。
///
/// 当前交付使用 ad-hoc 签名，若改用系统钥匙串会在每次应用更新后反复触发授权弹窗，
/// 因此暂以应用私有目录存储；待正式 Developer ID 签名并公证后再切回系统钥匙串
/// （`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`）。
struct PrivateSecretFileStore: Sendable {
    let directoryURL: URL

    init(directoryURL: URL = PrivateSecretFileStore.defaultDirectoryURL) {
        self.directoryURL = directoryURL
    }

    static var defaultDirectoryURL: URL {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSHomeDirectory())
                .appendingPathComponent("Library", isDirectory: true)
                .appendingPathComponent("Application Support", isDirectory: true)
        return support
            .appendingPathComponent("MyToken", isDirectory: true)
            .appendingPathComponent("Secrets", isDirectory: true)
    }

    func readData(forKey key: String) throws -> Data? {
        let url = fileURL(forKey: key)
        guard FileManager.default.fileExists(atPath: url.path) else {
            return nil
        }
        return try Data(contentsOf: url)
    }

    func writeData(_ data: Data, forKey key: String) throws {
        try ensureDirectory()
        let destination = fileURL(forKey: key)
        let tempURL = directoryURL.appendingPathComponent(
            ".\(filename(forKey: key)).\(UUID().uuidString).tmp"
        )
        let created = FileManager.default.createFile(
            atPath: tempURL.path,
            contents: nil,
            attributes: [.posixPermissions: 0o600]
        )
        guard created else {
            throw PrivateSecretStoreError.createFileFailed
        }
        do {
            do {
                let handle = try FileHandle(forWritingTo: tempURL)
                defer { try? handle.close() }
                try handle.write(contentsOf: data)
                try handle.synchronize()
            }
            try FileManager.default.setAttributes(
                [.posixPermissions: 0o600],
                ofItemAtPath: tempURL.path
            )
            let status: Int32 = tempURL.path.withCString { source in
                destination.path.withCString { target in
                    rename(source, target)
                }
            }
            guard status == 0 else {
                throw PrivateSecretStoreError.writeFailed(errno)
            }
            try FileManager.default.setAttributes(
                [.posixPermissions: 0o600],
                ofItemAtPath: destination.path
            )
        } catch {
            try? FileManager.default.removeItem(at: tempURL)
            throw error
        }
    }

    func delete(forKey key: String) throws {
        let url = fileURL(forKey: key)
        if FileManager.default.fileExists(atPath: url.path) {
            try FileManager.default.removeItem(at: url)
        }
    }

    private func ensureDirectory() throws {
        let fileManager = FileManager.default
        if !fileManager.fileExists(atPath: directoryURL.path) {
            try fileManager.createDirectory(
                at: directoryURL,
                withIntermediateDirectories: true,
                attributes: [.posixPermissions: 0o700]
            )
        }
        try fileManager.setAttributes(
            [.posixPermissions: 0o700],
            ofItemAtPath: directoryURL.path
        )
    }

    private func filename(forKey key: String) -> String {
        let allowed = CharacterSet(
            charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._-"
        )
        return key.addingPercentEncoding(withAllowedCharacters: allowed) ?? key
    }

    private func fileURL(forKey key: String) -> URL {
        directoryURL.appendingPathComponent(filename(forKey: key))
    }
}

/// 启动时把旧版明文写入 UserDefaults 的凭证材料迁移到应用私有目录，并删除旧键。
/// 迁移是幂等的：目标文件已存在时以文件为准，仅清理旧键；文件写入失败时保留旧键避免丢数据。
enum LegacySecretMigration {
    static let planKeyPrefix = "planKey."
    static let githubTokenKey = "github.update.token"
    static let syncPasswordsKey = "serverSync.rememberedPasswords.v1"

    static func migrate(
        defaults: UserDefaults = .standard,
        secretFileStore: PrivateSecretFileStore = PrivateSecretFileStore()
    ) {
        let planKeys = defaults.dictionaryRepresentation().keys.filter {
            $0.hasPrefix(planKeyPrefix)
        }
        for key in planKeys {
            migrateString(defaults: defaults, key: key, fileStore: secretFileStore)
        }
        migrateString(defaults: defaults, key: githubTokenKey, fileStore: secretFileStore)
        migrateData(defaults: defaults, key: syncPasswordsKey, fileStore: secretFileStore)
    }

    private static func migrateString(
        defaults: UserDefaults,
        key: String,
        fileStore: PrivateSecretFileStore
    ) {
        guard let value = defaults.string(forKey: key) else {
            if defaults.object(forKey: key) != nil {
                defaults.removeObject(forKey: key)
            }
            return
        }
        guard !value.isEmpty else {
            defaults.removeObject(forKey: key)
            return
        }
        do {
            if try fileStore.readData(forKey: key) == nil {
                try fileStore.writeData(Data(value.utf8), forKey: key)
            }
            defaults.removeObject(forKey: key)
        } catch {
            // 保留旧键，下次启动重试迁移。
        }
    }

    private static func migrateData(
        defaults: UserDefaults,
        key: String,
        fileStore: PrivateSecretFileStore
    ) {
        guard let data = defaults.data(forKey: key) else {
            return
        }
        do {
            if try fileStore.readData(forKey: key) == nil {
                try fileStore.writeData(data, forKey: key)
            }
            defaults.removeObject(forKey: key)
        } catch {
            // 保留旧键，下次启动重试迁移。
        }
    }
}
