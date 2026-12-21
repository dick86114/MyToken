import Foundation
import XCTest
@testable import RoutinUsage

final class ServerSyncPasswordStoreTests: XCTestCase {
    func test默认不保存密码且新地址读取为空() throws {
        let (defaults, suiteName) = Self.cleanDefaults()
        addTeardownBlock {
            defaults.removePersistentDomain(forName: suiteName)
        }
        let store = AppLocalServerSyncPasswordStore(defaults: defaults)
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080/")

        XCTAssertNil(store.readPassword(for: address))
        XCTAssertNil(defaults.data(forKey: AppLocalServerSyncPasswordStore.defaultStorageKey))
    }

    func test勾选保存后可按规范化地址读取并可在取消时删除() throws {
        let (defaults, suiteName) = Self.cleanDefaults()
        addTeardownBlock {
            defaults.removePersistentDomain(forName: suiteName)
        }
        let store = AppLocalServerSyncPasswordStore(defaults: defaults)
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080/")

        try store.savePassword("admin-password-123", for: address)

        XCTAssertEqual(store.readPassword(for: address), "admin-password-123")
        let normalizedAlias = try ServerSyncAddress.parse("HTTP://192.168.1.10:8080")
        XCTAssertEqual(store.readPassword(for: normalizedAlias), "admin-password-123")

        store.removePassword(for: address)

        XCTAssertNil(store.readPassword(for: address))
        XCTAssertNil(defaults.data(forKey: AppLocalServerSyncPasswordStore.defaultStorageKey))
    }

    func test保存空密码会移除已有记录() throws {
        let (defaults, suiteName) = Self.cleanDefaults()
        addTeardownBlock {
            defaults.removePersistentDomain(forName: suiteName)
        }
        let store = AppLocalServerSyncPasswordStore(defaults: defaults)
        let address = try ServerSyncAddress.parse("https://mytoken.example.com")

        try store.savePassword("first-password", for: address)
        try store.savePassword("", for: address)

        XCTAssertNil(store.readPassword(for: address))
        XCTAssertNil(defaults.data(forKey: AppLocalServerSyncPasswordStore.defaultStorageKey))
    }

    func test密码按规范化服务端地址隔离保存() throws {
        let (defaults, suiteName) = Self.cleanDefaults()
        addTeardownBlock {
            defaults.removePersistentDomain(forName: suiteName)
        }
        let store = AppLocalServerSyncPasswordStore(defaults: defaults)
        let addressA = try ServerSyncAddress.parse("http://192.168.1.10:8080")
        let addressB = try ServerSyncAddress.parse("http://192.168.1.10:8081")
        let addressSubpath = try ServerSyncAddress.parse("http://192.168.1.10:8080/mytoken")
        let addressHTTPS = try ServerSyncAddress.parse("https://192.168.1.10:8080")

        try store.savePassword("password-a", for: addressA)
        try store.savePassword("password-b", for: addressB)
        try store.savePassword("password-subpath", for: addressSubpath)
        try store.savePassword("password-https", for: addressHTTPS)

        XCTAssertEqual(store.readPassword(for: addressA), "password-a")
        XCTAssertEqual(store.readPassword(for: addressB), "password-b")
        XCTAssertEqual(store.readPassword(for: addressSubpath), "password-subpath")
        XCTAssertEqual(store.readPassword(for: addressHTTPS), "password-https")

        store.removePassword(for: addressA)

        XCTAssertNil(store.readPassword(for: addressA))
        XCTAssertEqual(store.readPassword(for: addressB), "password-b")
        XCTAssertEqual(store.readPassword(for: addressSubpath), "password-subpath")
        XCTAssertEqual(store.readPassword(for: addressHTTPS), "password-https")

        // 保存到独立 defaults key，不碰其他配置键。
        defaults.set(Data("unrelated".utf8), forKey: "keyConfigurations")
        try store.savePassword("password-other", for: try ServerSyncAddress.parse("http://other.example.com"))
        XCTAssertEqual(defaults.data(forKey: "keyConfigurations"), Data("unrelated".utf8))
    }


    func test同一地址不同用户名密码互不覆盖() throws {
        let (defaults, suiteName) = Self.cleanDefaults()
        addTeardownBlock {
            defaults.removePersistentDomain(forName: suiteName)
        }
        let store = AppLocalServerSyncPasswordStore(defaults: defaults)
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080/")
        let otherAddress = try ServerSyncAddress.parse("http://192.168.1.10:8081")

        try store.savePassword("admin-secret", for: address, username: "admin")
        try store.savePassword("alice-secret", for: address, username: "Alice")
        try store.savePassword("blank-secret", for: address)
        try store.savePassword("other-admin-secret", for: otherAddress, username: "admin")

        XCTAssertEqual(store.readPassword(for: address, username: "admin"), "admin-secret")
        XCTAssertEqual(store.readPassword(for: address, username: "alice"), "alice-secret")
        XCTAssertEqual(store.readPassword(for: address, username: " ALICE "), "alice-secret")
        XCTAssertEqual(store.readPassword(for: address, username: ""), "blank-secret")
        XCTAssertEqual(store.readPassword(for: address, username: "   "), "blank-secret")
        XCTAssertEqual(store.readPassword(for: address), "blank-secret")
        XCTAssertEqual(store.readPassword(for: otherAddress, username: "admin"), "other-admin-secret")
        XCTAssertEqual(store.readPassword(for: otherAddress), nil)

        store.removePassword(for: address, username: "ALICE")

        XCTAssertNil(store.readPassword(for: address, username: "alice"))
        XCTAssertEqual(store.readPassword(for: address, username: "admin"), "admin-secret")
        XCTAssertEqual(store.readPassword(for: address, username: ""), "blank-secret")
        XCTAssertEqual(store.readPassword(for: otherAddress, username: "admin"), "other-admin-secret")

        try store.savePassword("", for: address, username: "admin")

        XCTAssertNil(store.readPassword(for: address, username: "admin"))
        XCTAssertEqual(store.readPassword(for: address, username: ""), "blank-secret")

        store.removePassword(for: address)
        XCTAssertNil(store.readPassword(for: address, username: ""))
        XCTAssertEqual(store.readPassword(for: otherAddress, username: "admin"), "other-admin-secret")
        XCTAssertNil(defaults.data(forKey: AppLocalServerSyncAddressStore.defaultLastUsernameStorageKey))
    }

    func test旧版仅地址记录继续作为空用户名账号读取() throws {
        let (defaults, suiteName) = Self.cleanDefaults()
        addTeardownBlock {
            defaults.removePersistentDomain(forName: suiteName)
        }
        let store = AppLocalServerSyncPasswordStore(defaults: defaults)
        let address = try ServerSyncAddress.parse("https://mytoken.example.com")
        let legacyData = try JSONEncoder().encode([address.canonicalString: "legacy-password"])
        defaults.set(legacyData, forKey: AppLocalServerSyncPasswordStore.defaultStorageKey)

        XCTAssertEqual(store.readPassword(for: address), "legacy-password")
        XCTAssertEqual(store.readPassword(for: address, username: ""), "legacy-password")
        XCTAssertEqual(store.readPassword(for: address, username: "   "), "legacy-password")
        XCTAssertNil(store.readPassword(for: address, username: "admin"))

        try store.savePassword("multi-admin-secret", for: address, username: "admin")
        XCTAssertEqual(store.readPassword(for: address, username: "admin"), "multi-admin-secret")
        XCTAssertEqual(store.readPassword(for: address, username: ""), "legacy-password")

        try store.savePassword("new-blank-secret", for: address, username: "")
        XCTAssertEqual(store.readPassword(for: address), "new-blank-secret")
        XCTAssertEqual(store.readPassword(for: address, username: "admin"), "multi-admin-secret")
    }

    func test记住密码存储不依赖系统钥匙串() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncClient.swift"
        ])

        XCTAssertTrue(source.contains("AppLocalServerSyncPasswordStore"))
        XCTAssertTrue(source.contains("serverSync.rememberedPasswords.v1"))
        XCTAssertFalse(source.contains("SecItem"))
        XCTAssertFalse(source.contains("Keychain"))
        XCTAssertFalse(source.contains("kSecClass"))
    }

    private static func cleanDefaults() -> (UserDefaults, String) {
        let suiteName = "ServerSyncPasswordStoreTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defaults.removePersistentDomain(forName: suiteName)
        return (defaults, suiteName)
    }
}
