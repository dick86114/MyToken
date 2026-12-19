import Foundation
import XCTest
@testable import RoutinUsage

final class ServerSyncPlannerTests: XCTestCase {
    func test增量合并按UUID更新新增并保留本地顺序() {
        let updateID = UUID()
        let localOnlyID = UUID()
        let addID = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: updateID,
                name: "本地主力",
                secret: "local-secret-a",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.configuration(
                id: localOnlyID,
                name: "本地独有",
                secret: "local-secret-b",
                sortOrder: 1,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ]
        let server = [
            ServerSyncFixtures.credential(
                id: updateID,
                name: "服务端主力",
                secret: "server-secret-a",
                sortOrder: 0,
                isEnabled: false,
                providerID: .deepseek,
                credentialKind: .apiKey,
                metadata: ["baseURL": "https://api.deepseek.com"]
            ),
            ServerSyncFixtures.credential(
                id: addID,
                name: "服务端设计",
                secret: "server-secret-c",
                sortOrder: 1,
                providerID: .opendesign,
                credentialKind: .bearerAPIKey,
                metadata: ["workspaceId": "ws-1"]
            )
        ]

        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: server,
            mode: .merge,
            localSecretReader: { id in
                id == updateID ? "local-secret-a" : "local-secret-b"
            }
        )

        XCTAssertEqual(plan.mode, .merge)
        XCTAssertEqual(plan.items.map(\.id), [updateID, addID])
        XCTAssertEqual(plan.items.map(\.action), [.update, .add])
        XCTAssertEqual(plan.items[0].serverCredential.name, "服务端主力")
        XCTAssertEqual(plan.items[0].serverCredential.isEnabled, false)
        XCTAssertEqual(plan.items[1].serverCredential.metadata["workspaceId"], "ws-1")
        XCTAssertEqual(plan.localOnly.map(\.id), [localOnlyID])
        XCTAssertEqual(plan.finalOrder, [updateID, localOnlyID, addID])
        XCTAssertEqual(plan.finalCounts, ServerSyncFinalCounts(
            added: 1,
            updated: 1,
            skippedConflict: 0,
            skippedDuplicate: 0,
            localOnly: 1,
            removed: 0,
            resultingTotal: 3
        ))
    }

    func test增量合并按服务端sortOrder排序并追加到末尾() {
        let firstLocalID = UUID()
        let updatedID = UUID()
        let localOnlyID = UUID()
        let serverFirstID = UUID()
        let serverSecondID = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: firstLocalID,
                name: "本地一",
                secret: "plan-local-0001",
                sortOrder: 0,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            ),
            ServerSyncFixtures.configuration(
                id: updatedID,
                name: "本地二",
                secret: "plan-local-0002",
                sortOrder: 1,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            ),
            ServerSyncFixtures.configuration(
                id: localOnlyID,
                name: "本地三",
                secret: "plan-local-0003",
                sortOrder: 2,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            )
        ]
        // 故意打乱传入顺序，验证按服务端 sortOrder 排列。
        let server = [
            ServerSyncFixtures.credential(
                id: serverSecondID,
                name: "服务端新增二",
                secret: "plan-server-0002",
                sortOrder: 2,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            ),
            ServerSyncFixtures.credential(
                id: updatedID,
                name: "服务端更新",
                secret: "plan-server-0003",
                sortOrder: 0,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            ),
            ServerSyncFixtures.credential(
                id: serverFirstID,
                name: "服务端新增一",
                secret: "plan-server-0001",
                sortOrder: 1,
                providerID: .routin,
                credentialKind: .bearerAPIKey
            )
        ]

        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: server,
            mode: .merge
        )

        XCTAssertEqual(plan.items.map(\.id), [updatedID, serverFirstID, serverSecondID])
        XCTAssertEqual(plan.items.map(\.action), [.update, .add, .add])
        XCTAssertEqual(
            plan.finalOrder,
            [firstLocalID, updatedID, localOnlyID, serverFirstID, serverSecondID]
        )
        XCTAssertEqual(plan.localOnly.map(\.id), [firstLocalID, localOnlyID])
        XCTAssertEqual(plan.finalCounts.localOnly, 2)
        XCTAssertEqual(plan.finalCounts.added, 2)
        XCTAssertEqual(plan.finalCounts.updated, 1)
        XCTAssertEqual(plan.finalCounts.resultingTotal, 5)
    }

    func test增量合并同UUID异provider冲突跳过且不覆盖本地() {
        let id = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: id,
                name: "本地 DeepSeek",
                secret: "shared-secret",
                sortOrder: 0,
                isEnabled: true,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ]
        let server = [
            ServerSyncFixtures.credential(
                id: id,
                name: "服务端 GLM",
                secret: "shared-secret",
                sortOrder: 0,
                isEnabled: false,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ]

        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: server,
            mode: .merge,
            localSecretReader: { _ in "shared-secret" }
        )

        XCTAssertEqual(plan.items.count, 1)
        XCTAssertEqual(
            plan.items[0].action,
            .skipConflict(localName: "本地 DeepSeek", localProviderID: .deepseek)
        )
        XCTAssertEqual(plan.finalOrder, [id])
        XCTAssertTrue(plan.localOnly.isEmpty)
        XCTAssertEqual(plan.finalCounts, ServerSyncFinalCounts(
            added: 0,
            updated: 0,
            skippedConflict: 1,
            skippedDuplicate: 0,
            localOnly: 0,
            removed: 0,
            resultingTotal: 1
        ))
    }

    func test增量合并同provider同密钥异UUID重复跳过() {
        let localID = UUID()
        let duplicateServerID = UUID()
        let distinctServerID = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: localID,
                name: "本地 GLM",
                secret: "glm-same-secret",
                sortOrder: 0,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ]
        let server = [
            ServerSyncFixtures.credential(
                id: duplicateServerID,
                name: "服务端重复",
                secret: "glm-same-secret",
                sortOrder: 0,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: distinctServerID,
                name: "服务端新账号",
                secret: "glm-other-secret",
                sortOrder: 1,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ]

        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: server,
            mode: .merge,
            localSecretReader: { id in
                id == localID ? "glm-same-secret" : nil
            }
        )

        XCTAssertEqual(plan.items.map(\.id), [duplicateServerID, distinctServerID])
        XCTAssertEqual(
            plan.items.map(\.action),
            [.skipDuplicate(existingName: "本地 GLM"), .add]
        )
        XCTAssertEqual(plan.finalOrder, [localID, distinctServerID])
        XCTAssertEqual(plan.localOnly.map(\.id), [localID])
        XCTAssertEqual(plan.finalCounts.added, 1)
        XCTAssertEqual(plan.finalCounts.updated, 0)
        XCTAssertEqual(plan.finalCounts.skippedDuplicate, 1)
        XCTAssertEqual(plan.finalCounts.skippedConflict, 0)
        XCTAssertEqual(plan.finalCounts.resultingTotal, 2)
    }

    func test增量合并缺少本地密钥或不同密钥时视为新增() {
        let localID = UUID()
        let withSecretServer = ServerSyncFixtures.credential(
            id: UUID(),
            name: "服务端一",
            secret: "secret-1",
            sortOrder: 0,
            providerID: .glm,
            credentialKind: .apiKey
        )
        let withoutSecretServer = ServerSyncFixtures.credential(
            id: UUID(),
            name: "服务端二",
            secret: "secret-2",
            sortOrder: 1,
            providerID: .commandCode,
            credentialKind: .bearerAPIKey
        )
        let local = [
            ServerSyncFixtures.configuration(
                id: localID,
                name: "本地 GLM",
                secret: "secret-different",
                sortOrder: 0,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.configuration(
                id: UUID(),
                name: "本地 CommandCode",
                secret: "secret-x",
                sortOrder: 1,
                providerID: .commandCode,
                credentialKind: .bearerAPIKey
            )
        ]

        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: [withSecretServer, withoutSecretServer],
            mode: .merge,
            localSecretReader: { id in
                id == localID ? "secret-different" : nil
            }
        )

        XCTAssertEqual(plan.items.map(\.action), [.add, .add])
        XCTAssertEqual(plan.finalCounts.added, 2)
        XCTAssertEqual(plan.finalCounts.skippedDuplicate, 0)
        XCTAssertEqual(plan.finalOrder, local.map(\.id) + plan.items.map(\.id))
    }

    func test增量合并保留全部本地独有凭证并按本地顺序列出() {
        let localOnlyFirstID = UUID()
        let updatedID = UUID()
        let localOnlySecondID = UUID()
        let conflictID = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: localOnlyFirstID,
                name: "仅本地一",
                secret: "secret-1",
                sortOrder: 0
            ),
            ServerSyncFixtures.configuration(
                id: updatedID,
                name: "可更新",
                secret: "secret-2",
                sortOrder: 1
            ),
            ServerSyncFixtures.configuration(
                id: localOnlySecondID,
                name: "仅本地二",
                secret: "secret-3",
                sortOrder: 2
            ),
            ServerSyncFixtures.configuration(
                id: conflictID,
                name: "冲突本地",
                secret: "secret-4",
                sortOrder: 3,
                providerID: .deepseek
            )
        ]
        let server = [
            ServerSyncFixtures.credential(
                id: updatedID,
                name: "更新",
                secret: "secret-2-new",
                sortOrder: 0
            ),
            ServerSyncFixtures.credential(
                id: conflictID,
                name: "冲突服务端",
                secret: "secret-4",
                sortOrder: 1,
                providerID: .glm
            )
        ]

        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: server,
            mode: .merge
        )

        XCTAssertEqual(plan.localOnly.map(\.id), [localOnlyFirstID, localOnlySecondID])
        XCTAssertEqual(plan.items.map(\.action), [.update, .skipConflict(
            localName: "冲突本地",
            localProviderID: .deepseek
        )])
        XCTAssertEqual(plan.finalOrder, local.map(\.id))
        XCTAssertEqual(plan.finalCounts.localOnly, 2)
        XCTAssertEqual(plan.finalCounts.resultingTotal, 4)
        XCTAssertEqual(plan.finalCounts.skippedConflict, 1)
    }

    func test覆盖本地按服务端顺序全量替换并列出删除清单() {
        let removedFirstID = UUID()
        let keptSameProviderID = UUID()
        let replacedProviderID = UUID()
        let removedSecondID = UUID()
        let newServerID = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: removedFirstID,
                name: "将删除一",
                secret: "secret-1",
                sortOrder: 0,
                providerID: .deepseek
            ),
            ServerSyncFixtures.configuration(
                id: keptSameProviderID,
                name: "本地同供应商",
                secret: "secret-2",
                sortOrder: 1,
                providerID: .glm
            ),
            ServerSyncFixtures.configuration(
                id: replacedProviderID,
                name: "本地异供应商",
                secret: "secret-3",
                sortOrder: 2,
                providerID: .deepseek
            ),
            ServerSyncFixtures.configuration(
                id: removedSecondID,
                name: "将删除二",
                secret: "secret-4",
                sortOrder: 3,
                providerID: .minimax
            )
        ]
        // 传入顺序打乱，验证按服务端 sortOrder。
        let server = [
            ServerSyncFixtures.credential(
                id: newServerID,
                name: "服务端新增",
                secret: "server-secret-4",
                sortOrder: 3,
                providerID: .commandCode,
                credentialKind: .bearerAPIKey
            ),
            ServerSyncFixtures.credential(
                id: keptSameProviderID,
                name: "服务端 GLM",
                secret: "server-secret-2",
                sortOrder: 1,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: replacedProviderID,
                name: "服务端设计",
                secret: "server-secret-3",
                sortOrder: 2,
                providerID: .opendesign,
                credentialKind: .bearerAPIKey,
                metadata: ["workspaceId": "ws-2"]
            ),
            ServerSyncFixtures.credential(
                id: UUID(),
                name: "服务端首条",
                secret: "server-secret-1",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ]

        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: server,
            mode: .overwrite,
            localSecretReader: { _ in "secret" }
        )

        XCTAssertEqual(plan.mode, .overwrite)
        XCTAssertEqual(plan.items.map(\.serverCredential.sortOrder), [0, 1, 2, 3])
        XCTAssertEqual(plan.items.map(\.id), [server[3].id, keptSameProviderID, replacedProviderID, newServerID])
        XCTAssertEqual(plan.items.map(\.action), [.add, .update, .update, .add])
        XCTAssertEqual(plan.localOnly.map(\.id), [removedFirstID, removedSecondID])
        XCTAssertEqual(plan.finalOrder, [server[3].id, keptSameProviderID, replacedProviderID, newServerID])
        XCTAssertEqual(plan.finalCounts, ServerSyncFinalCounts(
            added: 2,
            updated: 2,
            skippedConflict: 0,
            skippedDuplicate: 0,
            localOnly: 2,
            removed: 2,
            resultingTotal: 4
        ))
    }

    func test空服务端凭证集合在合并时保留本地并在覆盖时删除全部本地() {
        let firstID = UUID()
        let secondID = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: firstID,
                name: "本地一",
                secret: "secret-1",
                sortOrder: 0
            ),
            ServerSyncFixtures.configuration(
                id: secondID,
                name: "本地二",
                secret: "secret-2",
                sortOrder: 1
            )
        ]

        let mergePlan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: [],
            mode: .merge
        )
        XCTAssertEqual(mergePlan.mode, .merge)
        XCTAssertTrue(mergePlan.items.isEmpty)
        XCTAssertEqual(mergePlan.localOnly.map(\.id), [firstID, secondID])
        XCTAssertEqual(mergePlan.finalOrder, [firstID, secondID])
        XCTAssertEqual(mergePlan.finalCounts, ServerSyncFinalCounts(
            added: 0,
            updated: 0,
            skippedConflict: 0,
            skippedDuplicate: 0,
            localOnly: 2,
            removed: 0,
            resultingTotal: 2
        ))

        let overwritePlan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: [],
            mode: .overwrite
        )
        XCTAssertEqual(overwritePlan.mode, .overwrite)
        XCTAssertTrue(overwritePlan.items.isEmpty)
        XCTAssertEqual(overwritePlan.localOnly.map(\.id), [firstID, secondID])
        XCTAssertEqual(overwritePlan.finalOrder, [])
        XCTAssertEqual(overwritePlan.finalCounts, ServerSyncFinalCounts(
            added: 0,
            updated: 0,
            skippedConflict: 0,
            skippedDuplicate: 0,
            localOnly: 2,
            removed: 2,
            resultingTotal: 0
        ))

        let emptyOverwritePlan = ServerSyncPlanner.makePlan(
            local: [],
            serverCredentials: [],
            mode: .overwrite
        )
        XCTAssertTrue(emptyOverwritePlan.items.isEmpty)
        XCTAssertTrue(emptyOverwritePlan.localOnly.isEmpty)
        XCTAssertEqual(emptyOverwritePlan.finalOrder, [])
        XCTAssertEqual(emptyOverwritePlan.finalCounts.resultingTotal, 0)
        XCTAssertEqual(emptyOverwritePlan.finalCounts.removed, 0)
    }

    func test增量合并不把服务端凭证密钥写入动作文本() {
        let sharedID = UUID()
        let localSecret = "local-secret-xyz"
        let serverSecret = "server-secret-should-not-appear"
        let local = [
            ServerSyncFixtures.configuration(
                id: sharedID,
                name: "同名",
                secret: localSecret,
                sortOrder: 0,
                providerID: .deepseek
            )
        ]
        let server = [
            ServerSyncFixtures.credential(
                id: sharedID,
                name: "服务端",
                secret: serverSecret,
                sortOrder: 0,
                providerID: .glm
            )
        ]

        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: server,
            mode: .merge,
            localSecretReader: { _ in localSecret }
        )

        XCTAssertEqual(
            plan.items.first?.action,
            .skipConflict(localName: "同名", localProviderID: .deepseek)
        )
        let actionText = plan.items.map { item in
            "\(item.action.title) \(String(describing: item.action))"
        }.joined(separator: " ")
        XCTAssertFalse(actionText.contains(serverSecret))
        XCTAssertFalse(actionText.contains(localSecret))
        XCTAssertTrue(actionText.contains("同名"))
    }
}
