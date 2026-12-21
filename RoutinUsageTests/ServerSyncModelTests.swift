import Foundation
import XCTest
@testable import RoutinUsage

@MainActor
final class ServerSyncModelTests: XCTestCase {
    func test无上次地址时打开为空表单且不自动连接() async {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)

        model.onAppear()
        await yields()

        XCTAssertEqual(model.phase, .form)
        XCTAssertEqual(model.address, "")
        XCTAssertEqual(model.password, "")
        XCTAssertFalse(model.rememberPassword)
        XCTAssertNil(model.associatedAddress)
        XCTAssertNil(model.errorMessage)
        let calls = await client.callsSnapshot()
        XCTAssertTrue(calls.isEmpty)
    }

    func test仅有上次地址时预填表单但不自动连接() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let address = try ServerSyncAddress.parse("HTTP://Example.COM:80/")
        context.addressStore.saveLastAddress(address)
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)

        XCTAssertEqual(model.phase, .form)
        XCTAssertEqual(model.address, "http://example.com")
        XCTAssertEqual(model.password, "")
        XCTAssertFalse(model.rememberPassword)
        XCTAssertEqual(model.associatedAddress, try ServerSyncAddress.parse("http://example.com"))

        model.onAppear()
        await yields()

        XCTAssertEqual(model.phase, .form)
        XCTAssertEqual(model.address, "http://example.com")
        XCTAssertEqual(model.password, "")
        XCTAssertFalse(model.rememberPassword)
        let calls = await client.callsSnapshot()
        XCTAssertTrue(calls.isEmpty)
    }

    func test上次地址与已存密码打开时自动连接进入预览且只触发一次() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let address = try ServerSyncAddress.parse("HTTP://Example.COM:80/")
        let canonicalAddress = try ServerSyncAddress.parse("http://example.com")
        context.addressStore.saveLastAddress(address)
        try context.passwordStore.savePassword("saved-password", for: address)
        let backup = makeBackup(context: context, credentials: [
            ServerSyncFixtures.credential(
                name: "服务端主力",
                secret: "sk-server-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ])
        let client = ServerSyncModelClientStub(backup: backup)
        let model = ServerSyncModel(environment: context.environment, client: client)

        XCTAssertEqual(model.phase, .form)
        XCTAssertEqual(model.address, "http://example.com")
        XCTAssertEqual(model.password, "saved-password")
        XCTAssertTrue(model.rememberPassword)
        XCTAssertEqual(model.associatedAddress, canonicalAddress)

        model.onAppear()
        XCTAssertEqual(model.phase, .connecting)
        XCTAssertEqual(model.connectingMessage, ServerSyncProgress.checkingServer.message)
        model.onAppear()
        await 等待条件 { model.phase == .preview }

        XCTAssertEqual(model.previewServerAddress, "http://example.com")
        XCTAssertEqual(model.plan?.items.count, 1)
        XCTAssertEqual(model.plan?.items.first?.serverCredential.name, "服务端主力")
        XCTAssertEqual(model.serverCredentials.count, 1)
        XCTAssertNil(model.errorMessage)
        let calls = await client.callsSnapshot()
        XCTAssertEqual(
            calls,
            [ServerSyncModelClientStub.Call(
                address: "http://example.com",
                username: "",
                password: "saved-password"
            )]
        )
        XCTAssertEqual(context.addressStore.readLastAddress()?.canonicalString, "http://example.com")
        XCTAssertEqual(context.passwordStore.readPassword(for: address), "saved-password")
    }

    func test自动连接401回落表单并清除失效密码与记住密码() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080")
        context.addressStore.saveLastAddress(address)
        try context.passwordStore.savePassword("stale-password", for: address)
        let client = ServerSyncModelClientStub(error: .invalidPassword)
        let model = ServerSyncModel(environment: context.environment, client: client)

        model.onAppear()
        XCTAssertEqual(model.phase, .connecting)
        await 等待条件 {
            model.phase == .form && model.errorMessage != nil
        }

        XCTAssertEqual(model.address, "http://192.168.1.10:8080")
        XCTAssertEqual(model.password, "")
        XCTAssertFalse(model.rememberPassword)
        XCTAssertEqual(model.associatedAddress, address)
        XCTAssertEqual(model.errorMessage, ServerSyncError.invalidPassword.errorDescription)
        XCTAssertNil(context.passwordStore.readPassword(for: address))
        XCTAssertEqual(context.addressStore.readLastAddress()?.canonicalString, "http://192.168.1.10:8080")

        model.onAppear()
        await yields()
        let calls = await client.callsSnapshot()
        XCTAssertEqual(calls.count, 1)
        XCTAssertEqual(model.phase, .form)
        XCTAssertNotNil(model.errorMessage)
    }

    func test自动连接不可达或超时回落表单保留地址与已加载密码() async throws {
        for error in [ServerSyncError.unreachable, .timeout] {
            let context = ServerSyncModelTestContext()
            defer { context.cleanUp() }
            let address = try ServerSyncAddress.parse("http://192.168.1.10:8080")
            context.addressStore.saveLastAddress(address)
            try context.passwordStore.savePassword("saved-password", for: address)
            let client = ServerSyncModelClientStub(error: error)
            let model = ServerSyncModel(environment: context.environment, client: client)

            model.onAppear()
            XCTAssertEqual(model.phase, .connecting)
            await 等待条件 {
                model.phase == .form && model.errorMessage != nil
            }

            XCTAssertEqual(model.address, "http://192.168.1.10:8080")
            XCTAssertEqual(model.password, "saved-password")
            XCTAssertTrue(model.rememberPassword)
            XCTAssertEqual(model.associatedAddress, address)
            XCTAssertEqual(model.errorMessage, error.errorDescription)
            XCTAssertEqual(context.passwordStore.readPassword(for: address), "saved-password")
            XCTAssertEqual(context.addressStore.readLastAddress()?.canonicalString, "http://192.168.1.10:8080")

            model.onAppear()
            await yields()
            let calls = await client.callsSnapshot()
            XCTAssertEqual(calls.count, 1)
        }
    }

    func test成功连接后持久化规范化地址且未勾选记住密码不保存密码() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)

        model.address = "  HTTP://Example.COM:80/ "
        model.addressDidChange(model.address)
        model.password = "one-time-password"
        XCTAssertFalse(model.rememberPassword)
        model.startConnect()
        XCTAssertEqual(model.phase, .connecting)
        await 等待条件 { model.phase == .preview }

        let canonical = try ServerSyncAddress.parse("http://example.com")
        XCTAssertEqual(context.addressStore.readLastAddress(), canonical)
        XCTAssertEqual(context.defaults.string(forKey: AppLocalServerSyncAddressStore.defaultStorageKey), "http://example.com")
        XCTAssertNil(context.passwordStore.readPassword(for: canonical))
        XCTAssertEqual(model.previewServerAddress, "http://example.com")
        let calls = await client.callsSnapshot()
        XCTAssertEqual(calls.last?.address, "http://example.com")
    }

    func test连接失败不覆盖已保存的上次地址() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let oldAddress = try ServerSyncAddress.parse("http://old.example.com")
        context.addressStore.saveLastAddress(oldAddress)
        let client = ServerSyncModelClientStub(error: .unreachable)
        let model = ServerSyncModel(environment: context.environment, client: client)
        XCTAssertEqual(model.address, "http://old.example.com")

        model.address = "http://new.example.com"
        model.addressDidChange(model.address)
        model.password = "new-password"
        model.startConnect()
        await 等待条件 {
            model.phase == .form && model.errorMessage != nil
        }

        XCTAssertEqual(model.address, "http://new.example.com")
        XCTAssertEqual(context.addressStore.readLastAddress()?.canonicalString, "http://old.example.com")
    }

    func test清空地址同时删除已保存地址与密码() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080")
        context.addressStore.saveLastAddress(address)
        try context.passwordStore.savePassword("saved-password", for: address)
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)
        XCTAssertEqual(model.password, "saved-password")
        XCTAssertTrue(model.rememberPassword)

        model.address = ""
        model.addressDidChange("")

        XCTAssertEqual(model.address, "")
        XCTAssertEqual(model.password, "")
        XCTAssertFalse(model.rememberPassword)
        XCTAssertNil(model.associatedAddress)
        XCTAssertEqual(model.previewServerAddress, "")
        XCTAssertNil(context.addressStore.readLastAddress())
        XCTAssertNil(context.defaults.object(forKey: AppLocalServerSyncAddressStore.defaultStorageKey))
        XCTAssertNil(context.passwordStore.readPassword(for: address))
    }

    func test预览更换服务器回表单保留输入且使用新地址重新连接() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let oldAddress = try ServerSyncAddress.parse("http://old.example.com")
        context.addressStore.saveLastAddress(oldAddress)
        try context.passwordStore.savePassword("old-password", for: oldAddress)
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)

        model.onAppear()
        await 等待条件 { model.phase == .preview }
        XCTAssertNotNil(model.plan)
        XCTAssertEqual(model.serverCredentials.count, 1)
        XCTAssertEqual(model.previewServerAddress, "http://old.example.com")

        model.returnToForm()

        XCTAssertEqual(model.phase, .form)
        XCTAssertNil(model.plan)
        XCTAssertTrue(model.serverCredentials.isEmpty)
        XCTAssertFalse(model.hasFetchedBackup)
        XCTAssertNil(model.errorMessage)
        XCTAssertEqual(model.address, "http://old.example.com")
        XCTAssertEqual(model.password, "old-password")
        XCTAssertTrue(model.rememberPassword)
        XCTAssertEqual(context.addressStore.readLastAddress()?.canonicalString, "http://old.example.com")
        XCTAssertEqual(context.passwordStore.readPassword(for: oldAddress), "old-password")

        model.address = "http://new.example.com"
        model.addressDidChange(model.address)
        XCTAssertEqual(model.associatedAddress?.canonicalString, "http://new.example.com")
        model.password = "new-password"
        model.setRememberPassword(true)
        model.startConnect()
        await 等待条件 {
            let calls = await client.callsSnapshot()
            return model.phase == .preview
                && model.previewServerAddress == "http://new.example.com"
                && calls.count == 2
        }

        let newAddress = try ServerSyncAddress.parse("http://new.example.com")
        XCTAssertEqual(context.addressStore.readLastAddress(), newAddress)
        XCTAssertEqual(context.passwordStore.readPassword(for: newAddress), "new-password")
        let calls = await client.callsSnapshot()
        XCTAssertEqual(
            calls.last,
            ServerSyncModelClientStub.Call(
                address: "http://new.example.com",
                username: "",
                password: "new-password"
            )
        )
        XCTAssertEqual(model.plan?.items.count, 1)
    }

    func test取消记住密码保留地址且下次只预填不自动连接() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080")
        context.addressStore.saveLastAddress(address)
        try context.passwordStore.savePassword("saved-password", for: address)
        let firstClient = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let firstModel = ServerSyncModel(environment: context.environment, client: firstClient)

        firstModel.onAppear()
        await 等待条件 { firstModel.phase == .preview }
        firstModel.returnToForm()
        firstModel.setRememberPassword(false)

        XCTAssertFalse(firstModel.rememberPassword)
        XCTAssertEqual(context.addressStore.readLastAddress(), address)
        XCTAssertNil(context.passwordStore.readPassword(for: address))

        let secondClient = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let secondModel = ServerSyncModel(environment: context.environment, client: secondClient)
        XCTAssertEqual(secondModel.phase, .form)
        XCTAssertEqual(secondModel.address, "http://192.168.1.10:8080")
        XCTAssertEqual(secondModel.password, "")
        XCTAssertFalse(secondModel.rememberPassword)

        secondModel.onAppear()
        await yields()

        XCTAssertEqual(secondModel.phase, .form)
        let calls = await secondClient.callsSnapshot()
        XCTAssertTrue(calls.isEmpty)
    }

    func test连接中重新填写保留输入并忽略已取消的旧连接() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080")
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)
        model.address = "http://192.168.1.10:8080"
        model.addressDidChange(model.address)
        model.password = "typed-password"
        model.startConnect()
        XCTAssertEqual(model.phase, .connecting)

        model.returnToForm()
        XCTAssertEqual(model.phase, .form)
        XCTAssertEqual(model.address, "http://192.168.1.10:8080")
        XCTAssertEqual(model.password, "typed-password")
        XCTAssertNil(model.errorMessage)
        XCTAssertNil(model.plan)
        await yields()
        await yields()

        XCTAssertEqual(model.phase, .form)
        XCTAssertEqual(model.address, "http://192.168.1.10:8080")
        XCTAssertEqual(model.password, "typed-password")
        XCTAssertNil(model.plan)
        XCTAssertTrue(model.serverCredentials.isEmpty)
        XCTAssertNil(context.addressStore.readLastAddress())
    }


    func test填写账号时连接透传账号并按地址与账号保存上次账号和密码() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)
        model.address = "HTTP://Example.COM:80/"
        model.addressDidChange(model.address)
        model.username = "  Alice  "
        model.usernameDidChange(model.username)
        model.password = "alice-secret"
        model.setRememberPassword(true)
        model.startConnect()
        XCTAssertEqual(model.phase, .connecting)
        await 等待条件 { model.phase == .preview }

        let canonical = try ServerSyncAddress.parse("http://example.com")
        XCTAssertEqual(context.addressStore.readLastAddress(), canonical)
        XCTAssertEqual(context.addressStore.readLastUsername(for: canonical), "Alice")
        XCTAssertEqual(context.passwordStore.readPassword(for: canonical, username: "Alice"), "alice-secret")
        XCTAssertEqual(context.passwordStore.readPassword(for: canonical, username: "alice"), "alice-secret")
        XCTAssertNil(context.passwordStore.readPassword(for: canonical, username: "bob"))
        XCTAssertNil(context.passwordStore.readPassword(for: canonical, username: ""))
        let calls = await client.callsSnapshot()
        XCTAssertEqual(calls.last, ServerSyncModelClientStub.Call(
            address: "http://example.com",
            username: "Alice",
            password: "alice-secret"
        ))
    }

    func test再次打开自动回填上次账号并仅用该账号密码自动连接() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080")
        context.addressStore.saveLastAddress(address)
        context.addressStore.saveLastUsername("Alice", for: address)
        try context.passwordStore.savePassword("alice-secret", for: address, username: "Alice")
        try context.passwordStore.savePassword("bob-secret", for: address, username: "bob")
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)

        XCTAssertEqual(model.address, "http://192.168.1.10:8080")
        XCTAssertEqual(model.username, "Alice")
        XCTAssertEqual(model.password, "alice-secret")
        XCTAssertTrue(model.rememberPassword)

        model.onAppear()
        XCTAssertEqual(model.phase, .connecting)
        await 等待条件 { model.phase == .preview }

        let calls = await client.callsSnapshot()
        XCTAssertEqual(calls, [ServerSyncModelClientStub.Call(
            address: "http://192.168.1.10:8080",
            username: "Alice",
            password: "alice-secret"
        )])
        XCTAssertEqual(context.passwordStore.readPassword(for: address, username: "Alice"), "alice-secret")
        XCTAssertEqual(context.passwordStore.readPassword(for: address, username: "bob"), "bob-secret")
        XCTAssertEqual(context.addressStore.readLastUsername(for: address), "Alice")
    }

    func test同一地址切换账号时加载对应已存密码且不混用() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080")
        try context.passwordStore.savePassword("alice-secret", for: address, username: "Alice")
        try context.passwordStore.savePassword("bob-secret", for: address, username: "bob")
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)
        model.address = "http://192.168.1.10:8080"
        model.addressDidChange(model.address)

        model.username = "alice"
        model.usernameDidChange("alice")
        XCTAssertEqual(model.password, "alice-secret")
        XCTAssertTrue(model.rememberPassword)

        model.username = "BOB"
        model.usernameDidChange("BOB")
        XCTAssertEqual(model.password, "bob-secret")
        XCTAssertTrue(model.rememberPassword)

        model.username = "carol"
        model.usernameDidChange("carol")
        XCTAssertEqual(model.password, "")
        XCTAssertFalse(model.rememberPassword)

        XCTAssertEqual(context.passwordStore.readPassword(for: address, username: "Alice"), "alice-secret")
        XCTAssertEqual(context.passwordStore.readPassword(for: address, username: "bob"), "bob-secret")
    }

    func test切换地址回填该地址记住的账号与密码() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let oldAddress = try ServerSyncAddress.parse("http://old.example.com")
        let newAddress = try ServerSyncAddress.parse("http://new.example.com")
        context.addressStore.saveLastAddress(oldAddress)
        context.addressStore.saveLastUsername("alice", for: oldAddress)
        try context.passwordStore.savePassword("old-secret", for: oldAddress, username: "alice")
        context.addressStore.saveLastUsername("bob", for: newAddress)
        try context.passwordStore.savePassword("new-bob-secret", for: newAddress, username: "bob")
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)
        XCTAssertEqual(model.username, "alice")
        XCTAssertEqual(model.password, "old-secret")

        model.address = "http://new.example.com"
        model.addressDidChange(model.address)

        XCTAssertEqual(model.username, "bob")
        XCTAssertEqual(model.password, "new-bob-secret")
        XCTAssertTrue(model.rememberPassword)
        XCTAssertEqual(model.associatedAddress, newAddress)

        model.address = "http://fresh.example.com"
        model.addressDidChange(model.address)

        XCTAssertEqual(model.username, "")
        XCTAssertEqual(model.password, "")
        XCTAssertFalse(model.rememberPassword)
    }

    func test自动连接401只清理当前账号密码并保留账号与其他账号记录() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080")
        context.addressStore.saveLastAddress(address)
        context.addressStore.saveLastUsername("Alice", for: address)
        try context.passwordStore.savePassword("stale-alice", for: address, username: "Alice")
        try context.passwordStore.savePassword("bob-secret", for: address, username: "bob")
        let client = ServerSyncModelClientStub(error: .invalidPassword)
        let model = ServerSyncModel(environment: context.environment, client: client)

        model.onAppear()
        await 等待条件 { model.phase == .form && model.errorMessage != nil }

        XCTAssertEqual(model.username, "Alice")
        XCTAssertEqual(model.password, "")
        XCTAssertFalse(model.rememberPassword)
        XCTAssertNil(context.passwordStore.readPassword(for: address, username: "Alice"))
        XCTAssertEqual(context.passwordStore.readPassword(for: address, username: "bob"), "bob-secret")
        XCTAssertEqual(context.addressStore.readLastUsername(for: address), "Alice")
        XCTAssertEqual(context.addressStore.readLastAddress(), address)
    }

    func test账号必填与账号禁用错误显示并保留表单输入() async throws {
        for error in [ServerSyncError.usernameRequired, .accountDisabled] {
            let context = ServerSyncModelTestContext()
            defer { context.cleanUp() }
            let client = ServerSyncModelClientStub(error: error)
            let model = ServerSyncModel(environment: context.environment, client: client)
            model.address = "http://192.168.1.10:8080"
            model.addressDidChange(model.address)
            model.username = "Alice"
            model.usernameDidChange("Alice")
            model.password = "typed-password"
            model.startConnect()
            await 等待条件 { model.phase == .form && model.errorMessage != nil }

            XCTAssertEqual(model.errorMessage, error.errorDescription)
            XCTAssertEqual(model.address, "http://192.168.1.10:8080")
            XCTAssertEqual(model.username, "Alice")
            XCTAssertEqual(model.password, "typed-password")
            XCTAssertFalse(model.rememberPassword)
            let calls = await client.callsSnapshot()
            XCTAssertEqual(calls.count, 1)
            XCTAssertEqual(calls.first?.username, "Alice")
        }
        XCTAssertEqual(
            ServerSyncError.usernameRequired.errorDescription,
            "服务端已启用多账号，请填写用户名"
        )
    }

    func test清空地址删除当前账号密码和上次账号但保留同地址其他账号() async throws {
        let context = ServerSyncModelTestContext()
        defer { context.cleanUp() }
        let address = try ServerSyncAddress.parse("http://192.168.1.10:8080")
        context.addressStore.saveLastAddress(address)
        context.addressStore.saveLastUsername("Alice", for: address)
        try context.passwordStore.savePassword("alice-secret", for: address, username: "Alice")
        try context.passwordStore.savePassword("bob-secret", for: address, username: "bob")
        let client = ServerSyncModelClientStub(backup: makeBackup(context: context))
        let model = ServerSyncModel(environment: context.environment, client: client)
        XCTAssertEqual(model.username, "Alice")
        XCTAssertEqual(model.password, "alice-secret")

        model.address = ""
        model.addressDidChange("")

        XCTAssertEqual(model.username, "")
        XCTAssertEqual(model.password, "")
        XCTAssertFalse(model.rememberPassword)
        XCTAssertNil(model.associatedAddress)
        XCTAssertNil(context.addressStore.readLastAddress())
        XCTAssertNil(context.addressStore.readLastUsername(for: address))
        XCTAssertNil(context.passwordStore.readPassword(for: address, username: "Alice"))
        XCTAssertEqual(context.passwordStore.readPassword(for: address, username: "bob"), "bob-secret")
        XCTAssertNil(context.defaults.data(forKey: AppLocalServerSyncAddressStore.defaultLastUsernameStorageKey))
    }

    private func makeBackup(
        context: ServerSyncModelTestContext,
        credentials: [ConfigurationBackupCredential]? = nil
    ) -> ConfigurationBackupV1 {
        ConfigurationBackupV1(
            schemaVersion: ConfigurationBackupV1.schemaVersion,
            exportedAt: Date(timeIntervalSince1970: 1_700_000_000),
            settings: context.settings.backupSettings,
            credentials: credentials ?? [
                ServerSyncFixtures.credential(
                    name: "服务端凭证",
                    secret: "sk-server-secret",
                    sortOrder: 0,
                    providerID: .deepseek,
                    credentialKind: .apiKey
                )
            ]
        )
    }

    private func yields() async {
        for _ in 0..<8 {
            await Task.yield()
        }
    }

    private func 等待条件(
        timeout: TimeInterval = 1,
        _ condition: @escaping @MainActor () async -> Bool
    ) async {
        let deadline = Date().addingTimeInterval(timeout)
        while !(await condition()), Date() < deadline {
            await Task.yield()
        }
    }
}

@MainActor
private struct ServerSyncModelTestContext {
    let suiteName: String
    let defaults: UserDefaults
    let settings: AppSettings
    let keychain: LocalKeyStore
    let repository: KeyRepository
    let store: UsageStore
    let passwordStore: AppLocalServerSyncPasswordStore
    let addressStore: AppLocalServerSyncAddressStore
    let environment: AppEnvironment

    init() {
        let suiteName = "ServerSyncModelTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defaults.removePersistentDomain(forName: suiteName)
        let settings = AppSettings(defaults: defaults)
        let keychain = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: keychain)
        let fetcher = ScriptedUsageFetcher(responses: [:])
        let notificationSender = NotificationSenderFake()
        let store = UsageStore(
            keyRepository: repository,
            localStore: keychain,
            apiClient: fetcher,
            cache: InMemoryUsageCache(),
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: notificationSender,
            defaults: defaults
        )
        let passwordStore = AppLocalServerSyncPasswordStore(defaults: defaults)
        let addressStore = AppLocalServerSyncAddressStore(defaults: defaults)
        let environment = AppEnvironment(
            settings: settings,
            store: store,
            refreshScheduler: ServerSyncModelRefreshSchedulerStub(),
            loginItemManager: ServerSyncModelLoginItemManagerStub(),
            keyRepository: repository,
            apiClient: fetcher,
            notificationSender: notificationSender,
            applicationNotificationCenter: NotificationCenter(),
            gitHubTokenStore: AppLocalGitHubTokenStore(defaults: defaults),
            serverSyncPasswordStore: passwordStore,
            serverSyncAddressStore: addressStore
        )
        self.suiteName = suiteName
        self.defaults = defaults
        self.settings = settings
        self.keychain = keychain
        self.repository = repository
        self.store = store
        self.passwordStore = passwordStore
        self.addressStore = addressStore
        self.environment = environment
    }

    func cleanUp() {
        defaults.removePersistentDomain(forName: suiteName)
    }
}

private actor ServerSyncModelClientStub: ServerSyncBackupFetching {
    struct Call: Equatable, Sendable {
        let address: String
        let username: String
        let password: String
    }

    private let backup: ConfigurationBackupV1?
    private let error: ServerSyncError?
    private var calls: [Call] = []

    init(backup: ConfigurationBackupV1? = nil, error: ServerSyncError? = nil) {
        self.backup = backup
        self.error = error
    }

    func fetchBackup(
        from address: ServerSyncAddress,
        username: String,
        password: String,
        progress: (@Sendable (ServerSyncProgress) async -> Void)?
    ) async throws -> ConfigurationBackupV1 {
        calls.append(Call(
            address: address.canonicalString,
            username: username,
            password: password
        ))
        if let progress {
            await progress(.checkingServer)
        }
        if let error {
            throw error
        }
        guard let backup else {
            throw ServerSyncError.invalidResponse
        }
        return backup
    }

    func callsSnapshot() -> [Call] {
        calls
    }
}

private final class ServerSyncModelRefreshSchedulerStub: RefreshScheduling {
    func start(minutes: Int, onTick: @escaping @Sendable () -> Void) {}
    func reschedule(minutes: Int) {}
    func stop() {}
}

private struct ServerSyncModelLoginItemManagerStub: LoginItemManaging {
    var isEnabled: Bool { false }
    func setEnabled(_ enabled: Bool) throws {}
}
