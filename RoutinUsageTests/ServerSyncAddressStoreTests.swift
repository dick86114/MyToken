import Foundation
import XCTest
@testable import RoutinUsage

final class ServerSyncAddressStoreTests: XCTestCase {
    func test默认没有上次地址且不写入任何键() throws {
        let (defaults, suiteName) = Self.cleanDefaults()
        addTeardownBlock {
            defaults.removePersistentDomain(forName: suiteName)
        }
        let store = AppLocalServerSyncAddressStore(defaults: defaults)

        XCTAssertNil(store.readLastAddress())
        XCTAssertNil(defaults.object(forKey: AppLocalServerSyncAddressStore.defaultStorageKey))
        XCTAssertEqual(AppLocalServerSyncAddressStore.defaultStorageKey, "serverSync.lastAddress.v1")
    }

    func test保存上次地址时规范化并只写入独立key() throws {
        let (defaults, suiteName) = Self.cleanDefaults()
        addTeardownBlock {
            defaults.removePersistentDomain(forName: suiteName)
        }
        let store = AppLocalServerSyncAddressStore(defaults: defaults)
        let address = try ServerSyncAddress.parse("  HTTP://Example.COM:80/mytoken/  ")

        store.saveLastAddress(address)

        let raw = try XCTUnwrap(
            defaults.string(forKey: AppLocalServerSyncAddressStore.defaultStorageKey)
        )
        XCTAssertEqual(raw, "http://example.com/mytoken")
        XCTAssertEqual(store.readLastAddress()?.canonicalString, "http://example.com/mytoken")
        XCTAssertEqual(
            store.readLastAddress(),
            try ServerSyncAddress.parse("http://example.com/mytoken")
        )
        XCTAssertNil(defaults.data(forKey: "keyConfigurations"))
        XCTAssertNil(defaults.data(forKey: AppLocalServerSyncPasswordStore.defaultStorageKey))
    }

    func test读取时容错解析手工写入的旧格式并在清除时删除键() throws {
        let (defaults, suiteName) = Self.cleanDefaults()
        addTeardownBlock {
            defaults.removePersistentDomain(forName: suiteName)
        }
        let store = AppLocalServerSyncAddressStore(defaults: defaults)

        defaults.set(
            "  HTTPS://MyToken.Example.com:443/ ",
            forKey: AppLocalServerSyncAddressStore.defaultStorageKey
        )
        XCTAssertEqual(store.readLastAddress()?.canonicalString, "https://mytoken.example.com")

        defaults.set("not a url", forKey: AppLocalServerSyncAddressStore.defaultStorageKey)
        XCTAssertNil(store.readLastAddress())

        store.saveLastAddress(try ServerSyncAddress.parse("http://192.168.1.10:8080"))
        store.removeLastAddress()
        XCTAssertNil(store.readLastAddress())
        XCTAssertNil(defaults.object(forKey: AppLocalServerSyncAddressStore.defaultStorageKey))
    }

    func test上次地址按注入的UserDefaults隔离() throws {
        let (defaultsA, suiteA) = Self.cleanDefaults()
        let (defaultsB, suiteB) = Self.cleanDefaults()
        addTeardownBlock {
            defaultsA.removePersistentDomain(forName: suiteA)
            defaultsB.removePersistentDomain(forName: suiteB)
        }
        let storeA = AppLocalServerSyncAddressStore(defaults: defaultsA)
        let storeB = AppLocalServerSyncAddressStore(defaults: defaultsB)
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080")

        storeA.saveLastAddress(address)

        XCTAssertEqual(storeA.readLastAddress()?.canonicalString, "http://192.168.1.10:8080")
        XCTAssertNil(storeB.readLastAddress())

        storeA.removeLastAddress()
        storeB.saveLastAddress(try ServerSyncAddress.parse("https://mytoken.example.com"))
        XCTAssertNil(storeA.readLastAddress())
        XCTAssertEqual(storeB.readLastAddress()?.canonicalString, "https://mytoken.example.com")
    }


    func test按规范化地址记住上次用户名并独立于地址与密码键() throws {
        let (defaults, suiteName) = Self.cleanDefaults()
        addTeardownBlock {
            defaults.removePersistentDomain(forName: suiteName)
        }
        let store = AppLocalServerSyncAddressStore(defaults: defaults)
        let address = try ServerSyncAddress.parse("HTTP://Example.COM:80/")

        XCTAssertNil(store.readLastUsername(for: address))
        XCTAssertNil(defaults.data(forKey: AppLocalServerSyncAddressStore.defaultLastUsernameStorageKey))
        XCTAssertEqual(
            AppLocalServerSyncAddressStore.defaultLastUsernameStorageKey,
            "serverSync.lastUsername.v1"
        )

        store.saveLastUsername("  Alice  ", for: address)

        XCTAssertEqual(store.readLastUsername(for: address), "Alice")
        XCTAssertEqual(
            store.readLastUsername(for: try ServerSyncAddress.parse("http://example.com")),
            "Alice"
        )
        XCTAssertNil(store.readLastUsername(for: try ServerSyncAddress.parse("http://example.com:8081")))
        XCTAssertNil(store.readLastAddress())
        XCTAssertNil(defaults.object(forKey: AppLocalServerSyncAddressStore.defaultStorageKey))
        XCTAssertNil(defaults.data(forKey: AppLocalServerSyncPasswordStore.defaultStorageKey))

        store.saveLastUsername("", for: address)
        XCTAssertNil(store.readLastUsername(for: address))
        XCTAssertNil(defaults.data(forKey: AppLocalServerSyncAddressStore.defaultLastUsernameStorageKey))

        store.saveLastUsername("bob", for: address)
        store.saveLastAddress(address)
        store.removeLastUsername(for: address)
        XCTAssertNil(store.readLastUsername(for: address))
        XCTAssertEqual(store.readLastAddress()?.canonicalString, "http://example.com")

        store.saveLastUsername("carol", for: address)
        store.removeLastAddress()
        XCTAssertNil(store.readLastAddress())
        XCTAssertEqual(store.readLastUsername(for: address), "carol")
    }

    private static func cleanDefaults() -> (UserDefaults, String) {
        let suiteName = "ServerSyncAddressStoreTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defaults.removePersistentDomain(forName: suiteName)
        return (defaults, suiteName)
    }
}
