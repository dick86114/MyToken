import Foundation
import XCTest
@testable import RoutinUsage

final class ServerSyncDisplayOrderTests: XCTestCase {
    func test增量合并保留本地顺序追加新增且新启用项补入菜单栏() {
        let existingID = UUID()
        let disabledLocalID = UUID()
        let newEnabledID = UUID()
        let newDisabledID = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: existingID,
                name: "本地一",
                secret: "local-secret-1",
                sortOrder: 0,
                isEnabled: true,
                providerID: .deepseek,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.configuration(
                id: disabledLocalID,
                name: "本地停用",
                secret: "local-secret-2",
                sortOrder: 1,
                isEnabled: false,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ]
        let server = [
            ServerSyncFixtures.credential(
                id: existingID,
                name: "服务端一",
                secret: "server-secret-1",
                sortOrder: 0,
                isEnabled: true,
                providerID: .deepseek,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: newEnabledID,
                name: "新增启用",
                secret: "server-secret-2",
                sortOrder: 1,
                isEnabled: true,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: newDisabledID,
                name: "新增停用",
                secret: "server-secret-3",
                sortOrder: 2,
                isEnabled: false,
                providerID: .commandCode,
                credentialKind: .bearerAPIKey
            )
        ]
        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: server,
            mode: .merge
        )
        let current = CredentialDisplayOrder(
            menuBarCredentialIDs: [existingID],
            popoverCredentialIDs: [disabledLocalID, existingID]
        )

        let result = ServerSyncDisplayOrderReconciler.reconcile(
            current: current,
            plan: plan,
            enabledIDs: [existingID, newEnabledID]
        )

        XCTAssertEqual(
            plan.finalOrder,
            [existingID, disabledLocalID, newEnabledID, newDisabledID]
        )
        XCTAssertEqual(
            result.popoverCredentialIDs,
            [disabledLocalID, existingID, newEnabledID, newDisabledID]
        )
        XCTAssertEqual(result.menuBarCredentialIDs, [existingID, newEnabledID])
    }

    func test增量合并补位缺失本机凭证且更新启停不自动加入或保留菜单栏() {
        let missingID = UUID()
        let updatedToDisabledID = UUID()
        let updatedToEnabledID = UUID()
        let conflictID = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: missingID,
                name: "历史缺失",
                secret: "secret-1",
                sortOrder: 0,
                isEnabled: true
            ),
            ServerSyncFixtures.configuration(
                id: updatedToDisabledID,
                name: "将停用",
                secret: "secret-2",
                sortOrder: 1,
                isEnabled: true
            ),
            ServerSyncFixtures.configuration(
                id: updatedToEnabledID,
                name: "将启用",
                secret: "secret-3",
                sortOrder: 2,
                isEnabled: false
            ),
            ServerSyncFixtures.configuration(
                id: conflictID,
                name: "本地冲突",
                secret: "secret-4",
                sortOrder: 3,
                isEnabled: true,
                providerID: .deepseek
            )
        ]
        let server = [
            ServerSyncFixtures.credential(
                id: updatedToDisabledID,
                name: "服务端停用",
                secret: "server-secret-2",
                sortOrder: 0,
                isEnabled: false,
                providerID: .deepseek,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: updatedToEnabledID,
                name: "服务端启用",
                secret: "server-secret-3",
                sortOrder: 1,
                isEnabled: true,
                providerID: .deepseek,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: conflictID,
                name: "服务端冲突",
                secret: "secret-4",
                sortOrder: 2,
                isEnabled: true,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ]
        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: server,
            mode: .merge
        )
        XCTAssertEqual(
            plan.items.map(\.action),
            [
                .update,
                .update,
                .skipConflict(localName: "本地冲突", localProviderID: .deepseek)
            ]
        )
        let current = CredentialDisplayOrder(
            menuBarCredentialIDs: [updatedToDisabledID],
            popoverCredentialIDs: []
        )

        let result = ServerSyncDisplayOrderReconciler.reconcile(
            current: current,
            plan: plan,
            enabledIDs: [missingID, updatedToEnabledID, conflictID]
        )

        XCTAssertEqual(
            result.popoverCredentialIDs,
            [missingID, updatedToDisabledID, updatedToEnabledID, conflictID]
        )
        // 历史缺失、更新启用与冲突跳过都不是本次新增，不自动进入菜单栏；
        // 更新停用则必须从菜单栏移除。
        XCTAssertEqual(result.menuBarCredentialIDs, [])
    }

    func test菜单栏已满时新增启用凭证只进入弹窗不越界() {
        let existingIDs = (0..<CredentialDisplayOrder.maximumMenuBarCount).map { _ in UUID() }
        let newEnabledID = UUID()
        let newDisabledID = UUID()
        let plan = ServerSyncPlan(
            mode: .merge,
            items: [
                ServerSyncPlanItem(
                    serverCredential: ServerSyncFixtures.credential(
                        id: newEnabledID,
                        name: "新增一",
                        secret: "secret-new-1",
                        sortOrder: 0,
                        isEnabled: true,
                        providerID: .glm,
                        credentialKind: .apiKey
                    ),
                    action: .add
                ),
                ServerSyncPlanItem(
                    serverCredential: ServerSyncFixtures.credential(
                        id: newDisabledID,
                        name: "新增二",
                        secret: "secret-new-2",
                        sortOrder: 1,
                        isEnabled: false,
                        providerID: .glm,
                        credentialKind: .apiKey
                    ),
                    action: .add
                )
            ],
            localOnly: [],
            finalOrder: existingIDs + [newEnabledID, newDisabledID],
            finalCounts: ServerSyncFinalCounts(
                added: 2,
                updated: 0,
                skippedConflict: 0,
                skippedDuplicate: 0,
                localOnly: 0,
                removed: 0,
                resultingTotal: 7
            )
        )
        let current = CredentialDisplayOrder(
            menuBarCredentialIDs: existingIDs,
            popoverCredentialIDs: existingIDs
        )

        let result = ServerSyncDisplayOrderReconciler.reconcile(
            current: current,
            plan: plan,
            enabledIDs: Set(existingIDs + [newEnabledID])
        )

        XCTAssertEqual(result.popoverCredentialIDs, existingIDs + [newEnabledID, newDisabledID])
        XCTAssertEqual(result.menuBarCredentialIDs, existingIDs)
    }

    func test覆盖同步移除本地独有并保留存活凭证顺序追加新增() {
        let removedFirstID = UUID()
        let keptID = UUID()
        let removedLastID = UUID()
        let newEnabledID = UUID()
        let newDisabledID = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: removedFirstID,
                name: "将删除一",
                secret: "secret-1",
                sortOrder: 0,
                providerID: .deepseek
            ),
            ServerSyncFixtures.configuration(
                id: keptID,
                name: "本地保留",
                secret: "secret-2",
                sortOrder: 1,
                providerID: .glm
            ),
            ServerSyncFixtures.configuration(
                id: removedLastID,
                name: "将删除二",
                secret: "secret-3",
                sortOrder: 2,
                providerID: .deepseek
            )
        ]
        let server = [
            ServerSyncFixtures.credential(
                id: keptID,
                name: "服务端保留",
                secret: "server-secret-2",
                sortOrder: 0,
                isEnabled: true,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: newEnabledID,
                name: "服务端新增启用",
                secret: "server-secret-4",
                sortOrder: 1,
                isEnabled: true,
                providerID: .commandCode,
                credentialKind: .bearerAPIKey
            ),
            ServerSyncFixtures.credential(
                id: newDisabledID,
                name: "服务端新增停用",
                secret: "server-secret-5",
                sortOrder: 2,
                isEnabled: false,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ]
        let plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: server,
            mode: .overwrite
        )
        let current = CredentialDisplayOrder(
            menuBarCredentialIDs: [keptID, removedFirstID],
            popoverCredentialIDs: [removedLastID, removedFirstID, keptID]
        )

        let result = ServerSyncDisplayOrderReconciler.reconcile(
            current: current,
            plan: plan,
            enabledIDs: [keptID, newEnabledID]
        )

        XCTAssertEqual(plan.finalOrder, [keptID, newEnabledID, newDisabledID])
        XCTAssertEqual(plan.localOnly.map(\.id), [removedFirstID, removedLastID])
        XCTAssertEqual(result.popoverCredentialIDs, [keptID, newEnabledID, newDisabledID])
        XCTAssertEqual(result.menuBarCredentialIDs, [keptID, newEnabledID])
    }

    func test增量合并跳过重复项不进入展示顺序() {
        let localID = UUID()
        let duplicateServerID = UUID()
        let newID = UUID()
        let local = [
            ServerSyncFixtures.configuration(
                id: localID,
                name: "本地 GLM",
                secret: "glm-secret",
                sortOrder: 0,
                providerID: .glm,
                credentialKind: .apiKey
            )
        ]
        let server = [
            ServerSyncFixtures.credential(
                id: duplicateServerID,
                name: "服务端重复",
                secret: "glm-secret",
                sortOrder: 0,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: newID,
                name: "服务端新增",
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
            localSecretReader: { id in id == localID ? "glm-secret" : nil }
        )
        let current = CredentialDisplayOrder(
            menuBarCredentialIDs: [localID],
            popoverCredentialIDs: [localID]
        )

        let result = ServerSyncDisplayOrderReconciler.reconcile(
            current: current,
            plan: plan,
            enabledIDs: [localID, newID]
        )

        XCTAssertFalse(result.popoverCredentialIDs.contains(duplicateServerID))
        XCTAssertEqual(result.popoverCredentialIDs, [localID, newID])
        XCTAssertEqual(result.menuBarCredentialIDs, [localID, newID])
    }

    func test空服务端覆盖清空展示顺序() {
        let firstID = UUID()
        let secondID = UUID()
        let plan = ServerSyncPlan(
            mode: .overwrite,
            items: [],
            localOnly: [
                ServerSyncFixtures.configuration(
                    id: firstID,
                    name: "一",
                    secret: "secret-1",
                    sortOrder: 0
                ),
                ServerSyncFixtures.configuration(
                    id: secondID,
                    name: "二",
                    secret: "secret-2",
                    sortOrder: 1
                )
            ],
            finalOrder: [],
            finalCounts: ServerSyncFinalCounts(
                added: 0,
                updated: 0,
                skippedConflict: 0,
                skippedDuplicate: 0,
                localOnly: 2,
                removed: 2,
                resultingTotal: 0
            )
        )
        let current = CredentialDisplayOrder(
            menuBarCredentialIDs: [firstID],
            popoverCredentialIDs: [firstID, secondID]
        )

        let result = ServerSyncDisplayOrderReconciler.reconcile(
            current: current,
            plan: plan,
            enabledIDs: []
        )

        XCTAssertEqual(result, CredentialDisplayOrder())
    }
}
