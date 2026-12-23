import Foundation
import XCTest
@testable import RoutinUsage

final class PrivateSecretStoreTests: XCTestCase {
    private func makeRoot() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("mytoken-secret-tests-\(UUID().uuidString)", isDirectory: true)
    }

    func test私有目录与文件权限及原子覆盖写入() throws {
        let root = makeRoot()
        let directory = root.appendingPathComponent("Secrets", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let store = PrivateSecretFileStore(directoryURL: directory)

        try store.writeData(Data("plan-secret-1234".utf8), forKey: "planKey.AAAA")

        let directoryAttributes = try FileManager.default.attributesOfItem(atPath: directory.path)
        XCTAssertEqual((directoryAttributes[.posixPermissions] as? NSNumber)?.intValue, 0o700)
        let fileURL = directory.appendingPathComponent("planKey.AAAA")
        let fileAttributes = try FileManager.default.attributesOfItem(atPath: fileURL.path)
        XCTAssertEqual((fileAttributes[.posixPermissions] as? NSNumber)?.intValue, 0o600)
        XCTAssertEqual(try store.readData(forKey: "planKey.AAAA"), Data("plan-secret-1234".utf8))

        try store.writeData(Data("plan-secret-5678".utf8), forKey: "planKey.AAAA")
        XCTAssertEqual(try store.readData(forKey: "planKey.AAAA"), Data("plan-secret-5678".utf8))
        XCTAssertEqual(
            try FileManager.default.contentsOfDirectory(atPath: directory.path),
            ["planKey.AAAA"]
        )

        try store.delete(forKey: "planKey.AAAA")
        XCTAssertNil(try store.readData(forKey: "planKey.AAAA"))
    }

    func testLocalKeyStore私有存储读写不写入UserDefaults() throws {
        let root = makeRoot()
        let suiteName = "PrivateSecretStoreTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer {
            defaults.removePersistentDomain(forName: suiteName)
            try? FileManager.default.removeItem(at: root)
        }
        let fileStore = PrivateSecretFileStore(directoryURL: root.appendingPathComponent("Secrets"))
        let store = LocalKeyStore(secretFileStore: fileStore)
        let id = UUID()

        try store.save("plan-private-secret", for: id)

        XCTAssertEqual(try store.read(for: id), "plan-private-secret")
        XCTAssertFalse(
            defaults.dictionaryRepresentation().keys.contains { $0.hasPrefix("planKey.") }
        )
        let fileURL = fileStore.directoryURL.appendingPathComponent("planKey.\(id.uuidString)")
        XCTAssertTrue(FileManager.default.fileExists(atPath: fileURL.path))
        let attributes = try FileManager.default.attributesOfItem(atPath: fileURL.path)
        XCTAssertEqual((attributes[.posixPermissions] as? NSNumber)?.intValue, 0o600)

        try store.delete(for: id)
        XCTAssertNil(try store.read(for: id))
    }

    func test启动迁移把三类凭证明文从UserDefaults移入私有目录并删除旧键() throws {
        let root = makeRoot()
        let suiteName = "PrivateSecretStoreTests.migration.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer {
            defaults.removePersistentDomain(forName: suiteName)
            try? FileManager.default.removeItem(at: root)
        }
        let fileStore = PrivateSecretFileStore(directoryURL: root.appendingPathComponent("Secrets"))
        let keyID = UUID()
        let planKeyName = "planKey.\(keyID.uuidString)"
        defaults.set("plan-migrated-secret", forKey: planKeyName)
        defaults.set("ghp_migrated_token", forKey: LegacySecretMigration.githubTokenKey)
        let passwordData = try JSONEncoder().encode(["https://example.com": "sync-password"])
        defaults.set(passwordData, forKey: LegacySecretMigration.syncPasswordsKey)

        LegacySecretMigration.migrate(defaults: defaults, secretFileStore: fileStore)

        XCTAssertNil(defaults.object(forKey: planKeyName))
        XCTAssertNil(defaults.object(forKey: LegacySecretMigration.githubTokenKey))
        XCTAssertNil(defaults.object(forKey: LegacySecretMigration.syncPasswordsKey))
        XCTAssertEqual(
            try LocalKeyStore(secretFileStore: fileStore).read(for: keyID),
            "plan-migrated-secret"
        )
        XCTAssertEqual(
            AppLocalGitHubTokenStore(secretFileStore: fileStore).readToken(),
            "ghp_migrated_token"
        )
        XCTAssertEqual(
            try fileStore.readData(forKey: LegacySecretMigration.syncPasswordsKey),
            passwordData
        )

        // 幂等：再次启动迁移不覆盖已有私有文件。
        defaults.set("plan-stale", forKey: planKeyName)
        LegacySecretMigration.migrate(defaults: defaults, secretFileStore: fileStore)
        XCTAssertNil(defaults.object(forKey: planKeyName))
        XCTAssertEqual(
            try LocalKeyStore(secretFileStore: fileStore).read(for: keyID),
            "plan-migrated-secret"
        )
    }

    func test私有目录版本的GitHub令牌与同步密码不依赖UserDefaults() throws {
        let root = makeRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let fileStore = PrivateSecretFileStore(directoryURL: root.appendingPathComponent("Secrets"))

        let tokenStore = AppLocalGitHubTokenStore(secretFileStore: fileStore)
        try tokenStore.saveToken("ghp_private_token")
        XCTAssertEqual(tokenStore.readToken(), "ghp_private_token")
        XCTAssertEqual(tokenStore.tokenMask(), "ghp_…oken")

        let passwordStore = AppLocalServerSyncPasswordStore(secretFileStore: fileStore)
        let address = try ServerSyncAddress.parse("https://mytoken.example.com")
        try passwordStore.savePassword("private-password", for: address, username: "admin")
        XCTAssertEqual(
            passwordStore.readPassword(for: address, username: "admin"),
            "private-password"
        )
        passwordStore.removePassword(for: address, username: "admin")
        XCTAssertNil(passwordStore.readPassword(for: address, username: "admin"))
        XCTAssertNil(
            try fileStore.readData(forKey: LegacySecretMigration.syncPasswordsKey)
        )
    }

    func test生产启动路径使用私有目录存储() throws {
        let environment = try TestSourceReader.read([
            "RoutinUsage", "App", "AppEnvironment.swift"
        ])
        XCTAssertTrue(environment.contains("PrivateSecretFileStore()"))
        XCTAssertTrue(environment.contains("LegacySecretMigration.migrate(defaults: defaults, secretFileStore: secretFileStore)"))
        XCTAssertTrue(environment.contains("LocalKeyStore(secretFileStore: secretFileStore)"))
        XCTAssertTrue(environment.contains("AppLocalGitHubTokenStore(secretFileStore: secretFileStore)"))
        XCTAssertTrue(environment.contains("AppLocalServerSyncPasswordStore(secretFileStore: secretFileStore)"))
        XCTAssertFalse(environment.contains("KeychainSecretStore"))
        XCTAssertFalse(environment.contains("KeychainMigration"))
    }
}
