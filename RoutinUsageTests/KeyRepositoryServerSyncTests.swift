import Foundation
import XCTest
@testable import RoutinUsage

final class KeyRepositoryServerSyncTests: XCTestCase {
    func test合并应用原位更新并追加新增再规范化排序() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let firstID = UUID()
        let secondID = UUID()
        let addedID = UUID()
        try context.repository.replaceAll(with: [
            makeImport(
                id: firstID,
                name: "本地主力",
                secret: "local-secret-1111",
                sortOrder: 0,
                isEnabled: true,
                providerID: .deepseek,
                credentialKind: .apiKey,
                metadata: ["baseURL": "https://old.example.com"]
            ),
            makeImport(
                id: secondID,
                name: "本地保留",
                secret: "local-secret-2222",
                sortOrder: 1,
                isEnabled: true,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ])

        try context.repository.applyServerSync(imports: [
            makeImport(
                id: firstID,
                name: "  服务端主力  ",
                secret: "server-secret-AAAA",
                sortOrder: 5,
                isEnabled: false,
                providerID: .deepseek,
                credentialKind: .apiKey,
                metadata: ["baseURL": "https://new.example.com"]
            ),
            makeImport(
                id: addedID,
                name: "服务端设计",
                secret: "vela_ctrl_abcd",
                sortOrder: 9,
                isEnabled: true,
                providerID: .opendesign,
                credentialKind: .bearerAPIKey,
                metadata: ["workspaceId": "ws-9"]
            )
        ])

        let configurations = context.repository.list()
        XCTAssertEqual(configurations.map(\.id), [firstID, secondID, addedID])
        XCTAssertEqual(configurations.map(\.sortOrder), [0, 1, 2])

        let updated = configurations[0]
        XCTAssertEqual(updated.name, "服务端主力")
        XCTAssertEqual(updated.keySuffix, "")
        XCTAssertEqual(updated.providerID, .deepseek)
        XCTAssertEqual(updated.credentialKind, .apiKey)
        XCTAssertFalse(updated.isEnabled)
        XCTAssertEqual(updated.metadata, ["baseURL": "https://new.example.com"])
        XCTAssertEqual(try context.localStore.read(for: firstID), "server-secret-AAAA")

        let unchanged = configurations[1]
        XCTAssertEqual(unchanged.name, "本地保留")
        XCTAssertEqual(unchanged.keySuffix, "")
        XCTAssertEqual(try context.localStore.read(for: secondID), "local-secret-2222")

        let added = configurations[2]
        XCTAssertEqual(added.name, "服务端设计")
        XCTAssertEqual(added.keySuffix, "")
        XCTAssertEqual(added.providerID, .opendesign)
        XCTAssertEqual(added.credentialKind, .bearerAPIKey)
        XCTAssertTrue(added.isEnabled)
        XCTAssertEqual(added.metadata, ["workspaceId": "ws-9"])
        XCTAssertEqual(try context.localStore.read(for: addedID), "vela_ctrl_abcd")

        let persisted = context.defaults.data(forKey: "keyConfigurations")
            .flatMap { String(data: $0, encoding: .utf8) } ?? ""
        XCTAssertFalse(persisted.contains("server-secret-AAAA"))
        XCTAssertFalse(persisted.contains("local-secret-2222"))
        XCTAssertFalse(persisted.contains("vela_ctrl_abcd"))
    }

    func test合并应用更新中间位置并追加新增保持原有顺序() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let firstID = UUID()
        let middleID = UUID()
        let lastID = UUID()
        let addedID = UUID()
        try context.repository.replaceAll(with: [
            makeImport(
                id: firstID,
                name: "一",
                secret: "plan-secret-0001",
                sortOrder: 0,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            ),
            makeImport(
                id: middleID,
                name: "二",
                secret: "plan-secret-0002",
                sortOrder: 1,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            ),
            makeImport(
                id: lastID,
                name: "三",
                secret: "plan-secret-0003",
                sortOrder: 2,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            )
        ])

        try context.repository.applyServerSync(imports: [
            makeImport(
                id: middleID,
                name: "二更新",
                secret: "plan-secret-2222",
                sortOrder: 0,
                isEnabled: false,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            ),
            makeImport(
                id: addedID,
                name: "四新增",
                secret: "plan-secret-4444",
                sortOrder: 1,
                isEnabled: true,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            )
        ])

        let configurations = context.repository.list()
        XCTAssertEqual(configurations.map(\.id), [firstID, middleID, lastID, addedID])
        XCTAssertEqual(configurations.map(\.sortOrder), [0, 1, 2, 3])
        XCTAssertEqual(configurations[1].name, "二更新")
        XCTAssertEqual(configurations[1].keySuffix, "2222")
        XCTAssertEqual(configurations[2].keySuffix, "0003")
        XCTAssertEqual(configurations[3].keySuffix, "4444")
        XCTAssertFalse(configurations[1].isEnabled)
        XCTAssertEqual(configurations[2].name, "三")
        XCTAssertEqual(configurations[3].name, "四新增")
    }

    func test合并应用会删除removingLocal中的本地独有凭证与密钥() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let keepID = UUID()
        let removeID = UUID()
        try context.repository.replaceAll(with: [
            makeImport(id: keepID, name: "保留", secret: "keep-secret-1111", sortOrder: 0),
            makeImport(id: removeID, name: "删除", secret: "remove-secret-2222", sortOrder: 1)
        ])

        try context.repository.applyServerSync(
            imports: [
                makeImport(
                    id: keepID,
                    name: "保留更新",
                    secret: "keep-secret-3333",
                    sortOrder: 0
                )
            ],
            removingLocal: [removeID]
        )

        let configurations = context.repository.list()
        XCTAssertEqual(configurations.map(\.id), [keepID])
        XCTAssertEqual(configurations.map(\.sortOrder), [0])
        XCTAssertEqual(try context.localStore.read(for: keepID), "keep-secret-3333")
        XCTAssertNil(try context.localStore.read(for: removeID))
    }

    func test合并应用遇到同UUID不同provider时拒绝且不写入任何内容() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let existingID = UUID()
        let newID = UUID()
        try context.repository.replaceAll(with: [
            makeImport(
                id: existingID,
                name: "本地 DeepSeek",
                secret: "local-secret-1111",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ])

        XCTAssertThrowsError(try context.repository.applyServerSync(imports: [
            makeImport(
                id: newID,
                name: "新增",
                secret: "new-secret-3333",
                sortOrder: 0
            ),
            makeImport(
                id: existingID,
                name: "服务端 GLM",
                secret: "server-secret-4444",
                sortOrder: 1,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ])) { error in
            XCTAssertEqual(error as? KeyRepositoryError, .invalidConfiguration)
        }

        XCTAssertEqual(context.repository.list().map(\.id), [existingID])
        XCTAssertEqual(
            context.repository.list().first?.providerID,
            .deepseek
        )
        XCTAssertEqual(try context.localStore.read(for: existingID), "local-secret-1111")
        XCTAssertNil(try context.localStore.read(for: newID))
    }

    func test合并应用校验失败时不写入任何密钥或配置() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let existingID = UUID()
        let validNewID = UUID()
        let invalidID = UUID()
        try context.repository.replaceAll(with: [
            makeImport(
                id: existingID,
                name: "本地现有",
                secret: "local-secret-1111",
                sortOrder: 0
            )
        ])
        let before = context.repository.list()

        XCTAssertThrowsError(try context.repository.applyServerSync(imports: [
            makeImport(
                id: validNewID,
                name: "合法新增",
                secret: "valid-secret-3333",
                sortOrder: 0
            ),
            makeImport(
                id: existingID,
                name: "合法更新",
                secret: "updated-secret-4444",
                sortOrder: 1
            ),
            makeImport(
                id: invalidID,
                name: "非法密钥",
                secret: "bad", // Routin 需要 plan- 前缀与至少 4 位后缀
                sortOrder: 2,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            )
        ])) { error in
            XCTAssertEqual(error as? KeyRepositoryError, .invalidSecret)
        }

        XCTAssertEqual(context.repository.list(), before)
        XCTAssertEqual(try context.localStore.read(for: existingID), "local-secret-1111")
        XCTAssertNil(try context.localStore.read(for: validNewID))
        XCTAssertNil(try context.localStore.read(for: invalidID))

        // 名称校验失败同样不产生部分写入。
        XCTAssertThrowsError(try context.repository.applyServerSync(imports: [
            makeImport(
                id: validNewID,
                name: "plan-unsafe-name",
                secret: "valid-secret-5555",
                sortOrder: 0
            )
        ])) { error in
            XCTAssertEqual(error as? KeyRepositoryError, .invalidName)
        }
        XCTAssertEqual(context.repository.list(), before)
        XCTAssertNil(try context.localStore.read(for: validNewID))
    }

    func test合并应用拒绝导入列表中的重复UUID且不写入任何内容() throws {
        let context = makeContext()
        defer { context.cleanUp() }
        let duplicateID = UUID()

        XCTAssertThrowsError(try context.repository.applyServerSync(imports: [
            makeImport(id: duplicateID, name: "一", secret: "secret-1111", sortOrder: 0),
            makeImport(id: duplicateID, name: "二", secret: "secret-2222", sortOrder: 1)
        ])) { error in
            XCTAssertEqual(error as? KeyRepositoryError, .invalidConfiguration)
        }

        XCTAssertTrue(context.repository.list().isEmpty)
        XCTAssertNil(try context.localStore.read(for: duplicateID))
    }

    private func makeImport(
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

    private func makeContext() -> RepositoryContext {
        let suiteName = "ServerSyncRepositoryTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defaults.removePersistentDomain(forName: suiteName)
        let localStore = LocalKeyStore(defaults: defaults)
        return RepositoryContext(
            suiteName: suiteName,
            defaults: defaults,
            localStore: localStore,
            repository: KeyRepository(defaults: defaults, localStore: localStore)
        )
    }
}

private struct RepositoryContext {
    let suiteName: String
    let defaults: UserDefaults
    let localStore: LocalKeyStore
    let repository: KeyRepository

    func cleanUp() {
        defaults.removePersistentDomain(forName: suiteName)
    }
}
