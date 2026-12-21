import Foundation
import XCTest
@testable import RoutinUsage

@MainActor
final class ServerSyncPushModelTests: XCTestCase {
    private static let baseAddress = "http://192.168.1.10:8080"
    private static let password = "push-admin-password"

    func test默认方向为拉取切换方向重置状态并保留表单输入() async throws {
        let context = ServerSyncPushModelTestContext()
        defer { context.cleanUp() }
        try context.seedCredentials([
            .init(id: UUID(), name: "本机凭证", secret: "sk-local-secret", providerID: .deepseek, credentialKind: .apiKey)
        ])
        let fetchStub = ServerSyncPullFetchStub(backup: ServerSyncPushModelFixtures.backup(credentials: [
            ServerSyncFixtures.credential(name: "服务端凭证", secret: "sk-server-secret", sortOrder: 0)
        ]))
        let pushStub = ServerSyncPushStub(preparation: try makePreparation())
        let model = ServerSyncModel(
            environment: context.environment,
            client: fetchStub,
            pushClient: pushStub
        )

        XCTAssertEqual(model.direction, .pull)
        model.address = "HTTP://Example.COM:80/"
        model.addressDidChange(model.address)
        model.password = "typed-password"
        model.startConnect()
        await 等待条件 { model.phase == .preview }
        XCTAssertNotNil(model.plan)
        XCTAssertEqual(model.serverCredentials.count, 1)

        model.setDirection(.push)

        XCTAssertEqual(model.direction, .push)
        XCTAssertEqual(model.phase, .form)
        XCTAssertNil(model.plan)
        XCTAssertNil(model.pushPlan)
        XCTAssertTrue(model.serverCredentials.isEmpty)
        XCTAssertFalse(model.hasFetchedBackup)
        XCTAssertNil(model.errorMessage)
        XCTAssertEqual(model.address, "HTTP://Example.COM:80/")
        XCTAssertEqual(model.password, "typed-password")
        XCTAssertFalse(model.rememberPassword)
        let prepareCallsAfterSwitch = await pushStub.prepareCallsSnapshot()
        XCTAssertTrue(prepareCallsAfterSwitch.isEmpty)
        let fetchCount = await fetchStub.fetchCountSnapshot()
        XCTAssertEqual(fetchCount, 1)

        model.setDirection(.pull)
        XCTAssertEqual(model.direction, .pull)
        XCTAssertEqual(model.phase, .form)
        XCTAssertEqual(model.address, "HTTP://Example.COM:80/")
        XCTAssertEqual(model.password, "typed-password")
    }

    func test推送连接按displayOrder传递本地凭证与密钥并构建预览() async throws {
        let context = ServerSyncPushModelTestContext()
        defer { context.cleanUp() }
        let idA = UUID()
        let idB = UUID()
        let idC = UUID()
        try context.seedCredentials([
            .init(id: idA, name: "凭证 A", secret: "secret-a", providerID: .deepseek, credentialKind: .apiKey),
            .init(id: idB, name: "凭证 B", secret: "secret-b", providerID: .glm, credentialKind: .apiKey),
            .init(id: idC, name: "凭证 C", secret: "secret-c", providerID: .opencode, credentialKind: .bearerAPIKey)
        ])
        context.settings.displayOrder = CredentialDisplayOrder(
            menuBarCredentialIDs: [],
            popoverCredentialIDs: [idC, idA]
        )

        let serverOnlyID = UUID()
        let preparation = try makePreparation(
            serverCredentials: [
                ServerSyncSavedCredential(
                    id: idA,
                    name: "凭证 A",
                    providerID: "deepseek",
                    credentialKind: "apiKey",
                    keySuffix: ""
                ),
                ServerSyncSavedCredential(
                    id: serverOnlyID,
                    name: "服务端独有",
                    providerID: "glm",
                    credentialKind: "apiKey",
                    keySuffix: ""
                )
            ],
            uploadCredentialIDs: [idC, idA, idB],
            preview: ServerSyncImportPreviewResponse(
                dryRun: true,
                mode: "merge",
                added: [
                    .init(
                        id: idC,
                        name: "凭证 C",
                        providerID: "opencode",
                        credentialKind: "bearerAPIKey",
                        keySuffix: "t-c",
                        sortOrder: 0,
                        enabled: true
                    )
                ],
                updated: [
                    .init(
                        id: idA,
                        name: "凭证 A",
                        providerID: "deepseek",
                        credentialKind: "apiKey",
                        keySuffix: "t-a",
                        sortOrder: 1,
                        enabled: true
                    )
                ],
                conflicts: [
                    .init(
                        id: idB,
                        name: "凭证 B",
                        providerID: "glm",
                        credentialKind: "apiKey",
                        keySuffix: "t-b",
                        sortOrder: 2,
                        enabled: true,
                        reason: "existing credential uses provider deepseek"
                    )
                ]
            )
        )
        let fetchStub = ServerSyncPullFetchStub(backup: nil)
        let pushStub = ServerSyncPushStub(preparation: preparation)
        let model = ServerSyncModel(
            environment: context.environment,
            client: fetchStub,
            pushClient: pushStub
        )
        model.setDirection(.push)
        model.address = Self.baseAddress
        model.addressDidChange(Self.baseAddress)
        model.password = Self.password
        model.startConnect()
        XCTAssertEqual(model.phase, .connecting)
        XCTAssertEqual(model.connectingMessage, ServerSyncProgress.checkingServer.message)
        await 等待条件 { model.phase == .preview }

        let prepareCalls = await pushStub.prepareCallsSnapshot()
        XCTAssertEqual(prepareCalls.count, 1)
        XCTAssertEqual(prepareCalls.first?.address, Self.baseAddress)
        XCTAssertEqual(prepareCalls.first?.password, Self.password)
        XCTAssertEqual(prepareCalls.first?.credentialIDs, [idC, idA, idB])
        XCTAssertEqual(prepareCalls.first?.secrets, ["secret-c", "secret-a", "secret-b"])
        let fetchCount = await fetchStub.fetchCountSnapshot()
        XCTAssertEqual(fetchCount, 0)
        XCTAssertEqual(model.previewServerAddress, Self.baseAddress)
        XCTAssertNil(model.errorMessage)
        XCTAssertTrue(model.serverCredentials.isEmpty)
        XCTAssertNil(model.plan)
        XCTAssertEqual(context.addressStore.readLastAddress()?.canonicalString, Self.baseAddress)
        XCTAssertNil(context.passwordStore.readPassword(for: try ServerSyncAddress.parse(Self.baseAddress)))

        let plan = try XCTUnwrap(model.pushPlan)
        XCTAssertEqual(plan.mode, .merge)
        XCTAssertEqual(plan.counts.added, 1)
        XCTAssertEqual(plan.counts.updated, 1)
        XCTAssertEqual(plan.counts.skippedConflict, 1)
        XCTAssertEqual(plan.counts.skippedDuplicate, 0)
        XCTAssertEqual(plan.counts.serverOnly, 1)
        XCTAssertEqual(plan.counts.removed, 0)
        XCTAssertEqual(plan.counts.uploadTotal, 3)
        XCTAssertEqual(plan.counts.resultingServerTotal, 3)
        XCTAssertEqual(plan.rows.map(\.id), [idC, idA, idB])
        XCTAssertEqual(plan.serverOnly.map(\.id), [serverOnlyID])

        model.setMode(.overwrite)
        XCTAssertEqual(model.mode, .overwrite)
        let overwritePlan = try XCTUnwrap(model.pushPlan)
        XCTAssertEqual(overwritePlan.mode, .overwrite)
        XCTAssertEqual(overwritePlan.counts.removed, 1)
        XCTAssertEqual(overwritePlan.counts.resultingServerTotal, 3)
        XCTAssertTrue(model.pushOverwriteWarningMessage.contains("将删除服务端独有的 1 条凭证"))
        XCTAssertTrue(model.pushOverwriteWarningMessage.contains("3 条凭证"))
        XCTAssertTrue(model.pushOverwriteWarningMessage.contains("此操作无法撤销"))
        XCTAssertTrue(model.pushOverwriteConfirmationMessage.contains("将删除服务端独有的 1 条凭证"))
        XCTAssertTrue(model.pushOverwriteConfirmationMessage.contains("推送本机 3 条凭证"))
        XCTAssertTrue(model.pushOverwriteConfirmationMessage.contains("此操作无法撤销"))
        XCTAssertEqual(model.pushApplyCount, 3)
        let callsAfterModeSwitch = await pushStub.prepareCallsSnapshot()
        XCTAssertEqual(callsAfterModeSwitch.count, 1)

        model.setMode(.merge)
        XCTAssertEqual(model.pushPlan?.mode, .merge)
        XCTAssertEqual(model.pushPlan?.counts.removed, 0)
        XCTAssertEqual(model.pushPlan?.counts.serverOnly, 1)
    }

    func test推送方向自动连接生效且401清理失效密码与记住密码() async throws {
        let context = ServerSyncPushModelTestContext()
        defer { context.cleanUp() }
        try context.seedCredentials([
            .init(id: UUID(), name: "本机凭证", secret: "sk-local-secret", providerID: .deepseek, credentialKind: .apiKey)
        ])
        let address = try ServerSyncAddress.parse(Self.baseAddress)
        context.addressStore.saveLastAddress(address)
        try context.passwordStore.savePassword("stale-password", for: address)
        let fetchStub = ServerSyncPullFetchStub(backup: nil)
        let pushStub = ServerSyncPushStub(prepareError: .invalidPassword)
        let model = ServerSyncModel(
            environment: context.environment,
            client: fetchStub,
            pushClient: pushStub
        )

        XCTAssertEqual(model.address, Self.baseAddress)
        XCTAssertEqual(model.password, "stale-password")
        XCTAssertTrue(model.rememberPassword)
        XCTAssertTrue(model.pushPlan == nil)
        model.setDirection(.push)
        XCTAssertEqual(model.phase, .form)
        XCTAssertEqual(model.direction, .push)

        model.onAppear()
        XCTAssertEqual(model.phase, .connecting)
        await 等待条件 { model.phase == .form && model.errorMessage != nil }

        XCTAssertEqual(model.errorMessage, ServerSyncError.invalidPassword.errorDescription)
        XCTAssertEqual(model.address, Self.baseAddress)
        XCTAssertEqual(model.password, "")
        XCTAssertFalse(model.rememberPassword)
        XCTAssertNil(context.passwordStore.readPassword(for: address))
        XCTAssertEqual(context.addressStore.readLastAddress()?.canonicalString, Self.baseAddress)
        let prepareCalls = await pushStub.prepareCallsSnapshot()
        XCTAssertEqual(prepareCalls.count, 1)
        XCTAssertEqual(prepareCalls.first?.address, Self.baseAddress)
        XCTAssertEqual(prepareCalls.first?.password, "stale-password")
        XCTAssertEqual(prepareCalls.first?.credentialIDs.count, 1)
        let fetchCount = await fetchStub.fetchCountSnapshot()
        XCTAssertEqual(fetchCount, 0)

        model.onAppear()
        await yields()
        let callsAfterSecondAppear = await pushStub.prepareCallsSnapshot()
        XCTAssertEqual(callsAfterSecondAppear.count, 1)
    }

    func test推送自动连接成功后进入预览并按新方向重新连接() async throws {
        let context = ServerSyncPushModelTestContext()
        defer { context.cleanUp() }
        let localID = UUID()
        try context.seedCredentials([
            .init(id: localID, name: "本机凭证", secret: "sk-local-secret", providerID: .deepseek, credentialKind: .apiKey)
        ])
        let address = try ServerSyncAddress.parse(Self.baseAddress)
        context.addressStore.saveLastAddress(address)
        try context.passwordStore.savePassword("saved-password", for: address)
        let preparation = try makePreparation(
            uploadCredentialIDs: [localID],
            preview: ServerSyncImportPreviewResponse(
                dryRun: true,
                mode: "merge",
                added: [
                    .init(
                        id: localID,
                        name: "本机凭证",
                        providerID: "deepseek",
                        credentialKind: "apiKey",
                        keySuffix: "",
                        sortOrder: 0,
                        enabled: true
                    )
                ]
            )
        )
        let fetchStub = ServerSyncPullFetchStub(backup: ServerSyncPushModelFixtures.backup(credentials: [
            ServerSyncFixtures.credential(name: "服务端凭证", secret: "sk-server-secret", sortOrder: 0)
        ]))
        let pushStub = ServerSyncPushStub(preparation: preparation)
        let model = ServerSyncModel(
            environment: context.environment,
            client: fetchStub,
            pushClient: pushStub
        )
        model.setDirection(.push)
        model.onAppear()
        await 等待条件 { model.phase == .preview }

        XCTAssertEqual(model.pushPlan?.counts.added, 1)
        XCTAssertEqual(context.passwordStore.readPassword(for: address), "saved-password")
        let prepareCalls = await pushStub.prepareCallsSnapshot()
        XCTAssertEqual(prepareCalls.count, 1)

        // 已记住密码时切换回拉取方向会复用地址与密码自动连接。
        model.setDirection(.pull)
        XCTAssertEqual(model.direction, .pull)
        await 等待条件 { model.phase == .preview && model.plan != nil }

        let fetchCount = await fetchStub.fetchCountSnapshot()
        XCTAssertEqual(fetchCount, 1)
        let prepareCallsAfterSwitch = await pushStub.prepareCallsSnapshot()
        XCTAssertEqual(prepareCallsAfterSwitch.count, 1)
        XCTAssertEqual(model.serverCredentials.count, 1)
        XCTAssertEqual(context.addressStore.readLastAddress()?.canonicalString, Self.baseAddress)
    }

    func test推送连接锁定初始化会话失效复用错误分支并保留输入() async throws {
        let expectations: [(ServerSyncError, String)] = [
            (.locked(retryAfterSeconds: 125), "3 分钟"),
            (.setupRequired, "初始化"),
            (.sessionExpired, "会话"),
            (.unreachable, "无法连接")
        ]
        for (error, keyword) in expectations {
            let context = ServerSyncPushModelTestContext()
            defer { context.cleanUp() }
            try context.seedCredentials([
                .init(id: UUID(), name: "本机凭证", secret: "sk-local-secret", providerID: .deepseek, credentialKind: .apiKey)
            ])
            let fetchStub = ServerSyncPullFetchStub(backup: nil)
            let pushStub = ServerSyncPushStub(prepareError: error)
            let model = ServerSyncModel(
                environment: context.environment,
                client: fetchStub,
                pushClient: pushStub
            )
            model.setDirection(.push)
            model.address = Self.baseAddress
            model.addressDidChange(Self.baseAddress)
            model.password = "typed-password"
            model.startConnect()
            await 等待条件 { model.phase == .form && model.errorMessage != nil }

            XCTAssertEqual(model.errorMessage, error.errorDescription)
            XCTAssertTrue(model.errorMessage?.contains(keyword) == true)
            XCTAssertEqual(model.address, Self.baseAddress)
            XCTAssertEqual(model.password, "typed-password")
            XCTAssertFalse(model.rememberPassword)
            XCTAssertNil(model.pushPlan)
            let calls = await pushStub.prepareCallsSnapshot()
            XCTAssertEqual(calls.count, 1)
        }
    }

    func test推送应用成功返回applied摘要并进入完成状态() async throws {
        let context = ServerSyncPushModelTestContext()
        defer { context.cleanUp() }
        let localID = UUID()
        let duplicateID = UUID()
        let serverOnlyID = UUID()
        try context.seedCredentials([
            .init(id: localID, name: "本机凭证", secret: "sk-local-secret", providerID: .deepseek, credentialKind: .apiKey)
        ])
        let preparation = try makePreparation(
            serverCredentials: [
                ServerSyncSavedCredential(
                    id: localID,
                    name: "本机凭证",
                    providerID: "deepseek",
                    credentialKind: "apiKey",
                    keySuffix: ""
                ),
                ServerSyncSavedCredential(
                    id: serverOnlyID,
                    name: "服务端独有",
                    providerID: "glm",
                    credentialKind: "apiKey",
                    keySuffix: ""
                )
            ],
            duplicates: [
                ServerSyncPushDuplicate(
                    localID: duplicateID,
                    name: "本机重复",
                    providerID: .glm,
                    keySuffix: "",
                    existingServerID: serverOnlyID,
                    existingServerName: "服务端独有"
                )
            ],
            uploadCredentialIDs: [localID],
            preview: ServerSyncImportPreviewResponse(
                dryRun: true,
                mode: "merge",
                updated: [
                    .init(
                        id: localID,
                        name: "本机凭证",
                        providerID: "deepseek",
                        credentialKind: "apiKey",
                        keySuffix: "",
                        sortOrder: 0,
                        enabled: true
                    )
                ]
            )
        )
        let appliedResponse = ServerSyncImportPreviewResponse(
            dryRun: false,
            mode: "merge",
            added: [
                .init(
                    id: UUID(),
                    name: "服务端新增",
                    providerID: "opencode",
                    credentialKind: "bearerAPIKey",
                    keySuffix: "cret",
                    sortOrder: 1,
                    enabled: true
                )
            ],
            updated: [
                .init(
                    id: localID,
                    name: "本机凭证",
                    providerID: "deepseek",
                    credentialKind: "apiKey",
                    keySuffix: "",
                    sortOrder: 0,
                    enabled: true
                )
            ],
            warnings: ["server warning"]
        )
        let pushStub = ServerSyncPushStub(preparation: preparation, applyResponse: appliedResponse)
        let model = ServerSyncModel(
            environment: context.environment,
            client: ServerSyncPullFetchStub(backup: nil),
            pushClient: pushStub
        )
        model.setDirection(.push)
        model.address = Self.baseAddress
        model.addressDidChange(Self.baseAddress)
        model.password = Self.password
        model.setRememberPassword(true)
        model.startConnect()
        await 等待条件 { model.phase == .preview }

        let summary = await model.applyPush()

        let result = try XCTUnwrap(model.pushApplyResult)
        XCTAssertEqual(result, ServerSyncPushApplyResult(
            mode: .merge,
            added: 1,
            updated: 1,
            skippedConflict: 0,
            skippedDuplicate: 1,
            removed: 0,
            warnings: ["server warning"]
        ))
        XCTAssertEqual(model.phase, .pushCompleted(result))
        XCTAssertEqual(summary, result.summaryText)
        XCTAssertTrue(summary?.contains("推送到服务器完成：新增 1，更新 1，冲突跳过 0，重复跳过 1") == true)
        XCTAssertEqual(model.password, "")
        XCTAssertNil(model.pushPlan)
        XCTAssertNil(model.errorMessage)
        XCTAssertFalse(model.isApplyingPush)
        let applyCalls = await pushStub.applyCallsSnapshot()
        XCTAssertEqual(applyCalls, [
            ServerSyncPushStub.ApplyCall(mode: .merge, uploadCredentialIDs: [localID])
        ])
        XCTAssertEqual(
            context.passwordStore.readPassword(for: try ServerSyncAddress.parse(Self.baseAddress)),
            Self.password
        )
    }

    func test推送覆盖应用摘要包含删除服务端独有数量() async throws {
        let context = ServerSyncPushModelTestContext()
        defer { context.cleanUp() }
        let localID = UUID()
        let serverOnlyID = UUID()
        try context.seedCredentials([
            .init(id: localID, name: "本机凭证", secret: "sk-local-secret", providerID: .deepseek, credentialKind: .apiKey)
        ])
        let preparation = try makePreparation(
            serverCredentials: [
                ServerSyncSavedCredential(
                    id: localID,
                    name: "本机凭证",
                    providerID: "deepseek",
                    credentialKind: "apiKey",
                    keySuffix: ""
                ),
                ServerSyncSavedCredential(
                    id: serverOnlyID,
                    name: "服务端独有",
                    providerID: "glm",
                    credentialKind: "apiKey",
                    keySuffix: ""
                )
            ],
            uploadCredentialIDs: [localID],
            preview: ServerSyncImportPreviewResponse(dryRun: true, mode: "merge")
        )
        let appliedResponse = ServerSyncImportPreviewResponse(
            dryRun: false,
            mode: "overwrite",
            updated: [
                .init(
                    id: localID,
                    name: "本机凭证",
                    providerID: "deepseek",
                    credentialKind: "apiKey",
                    keySuffix: "",
                    sortOrder: 0,
                    enabled: true
                )
            ]
        )
        let pushStub = ServerSyncPushStub(preparation: preparation, applyResponse: appliedResponse)
        let model = ServerSyncModel(
            environment: context.environment,
            client: ServerSyncPullFetchStub(backup: nil),
            pushClient: pushStub
        )
        model.setDirection(.push)
        model.address = Self.baseAddress
        model.addressDidChange(Self.baseAddress)
        model.password = Self.password
        model.startConnect()
        await 等待条件 { model.phase == .preview }
        model.setMode(.overwrite)

        let summary = await model.applyPush()

        let result = try XCTUnwrap(model.pushApplyResult)
        XCTAssertEqual(result.mode, .overwrite)
        XCTAssertEqual(result.added, 0)
        XCTAssertEqual(result.updated, 1)
        XCTAssertEqual(result.removed, 1)
        XCTAssertEqual(model.phase, .pushCompleted(result))
        XCTAssertTrue(summary?.contains("删除服务端独有 1 条") == true)
        let applyCalls = await pushStub.applyCallsSnapshot()
        XCTAssertEqual(applyCalls, [
            ServerSyncPushStub.ApplyCall(mode: .overwrite, uploadCredentialIDs: [localID])
        ])
    }

    func test推送应用失败停留在预览并显示错误() async throws {
        let context = ServerSyncPushModelTestContext()
        defer { context.cleanUp() }
        let localID = UUID()
        try context.seedCredentials([
            .init(id: localID, name: "本机凭证", secret: "sk-local-secret", providerID: .deepseek, credentialKind: .apiKey)
        ])
        let preparation = try makePreparation(
            uploadCredentialIDs: [localID],
            preview: ServerSyncImportPreviewResponse(
                dryRun: true,
                mode: "merge",
                added: [
                    .init(
                        id: localID,
                        name: "本机凭证",
                        providerID: "deepseek",
                        credentialKind: "apiKey",
                        keySuffix: "",
                        sortOrder: 0,
                        enabled: true
                    )
                ]
            )
        )
        let pushStub = ServerSyncPushStub(preparation: preparation, applyError: .sessionExpired)
        let model = ServerSyncModel(
            environment: context.environment,
            client: ServerSyncPullFetchStub(backup: nil),
            pushClient: pushStub
        )
        model.setDirection(.push)
        model.address = Self.baseAddress
        model.addressDidChange(Self.baseAddress)
        model.password = Self.password
        model.startConnect()
        await 等待条件 { model.phase == .preview }

        let summary = await model.applyPush()

        XCTAssertNil(summary)
        XCTAssertEqual(model.phase, .preview)
        XCTAssertEqual(model.errorMessage, ServerSyncError.sessionExpired.errorDescription)
        XCTAssertFalse(model.isApplyingPush)
        XCTAssertNotNil(model.pushPlan)
        let applyCalls = await pushStub.applyCallsSnapshot()
        XCTAssertEqual(applyCalls.count, 1)
    }

    func test全部重复时预览不可应用且applyPush不调用客户端() async throws {
        let context = ServerSyncPushModelTestContext()
        defer { context.cleanUp() }
        let localID = UUID()
        try context.seedCredentials([
            .init(id: localID, name: "本机凭证", secret: "sk-local-secret", providerID: .glm, credentialKind: .apiKey)
        ])
        let existingServerID = UUID()
        let preparation = try makePreparation(
            serverCredentials: [
                ServerSyncSavedCredential(
                    id: existingServerID,
                    name: "服务端已有",
                    providerID: "glm",
                    credentialKind: "apiKey",
                    keySuffix: ""
                )
            ],
            duplicates: [
                ServerSyncPushDuplicate(
                    localID: localID,
                    name: "本机凭证",
                    providerID: .glm,
                    keySuffix: "",
                    existingServerID: existingServerID,
                    existingServerName: "服务端已有"
                )
            ],
            uploadCredentialIDs: []
        )
        let pushStub = ServerSyncPushStub(preparation: preparation)
        let model = ServerSyncModel(
            environment: context.environment,
            client: ServerSyncPullFetchStub(backup: nil),
            pushClient: pushStub
        )
        model.setDirection(.push)
        model.address = Self.baseAddress
        model.addressDidChange(Self.baseAddress)
        model.password = Self.password
        model.startConnect()
        await 等待条件 { model.phase == .preview }

        let plan = try XCTUnwrap(model.pushPlan)
        XCTAssertFalse(plan.canApply)
        XCTAssertEqual(plan.rows.map(\.action.title), ["重复跳过"])
        XCTAssertEqual(plan.rows.first?.reason, "服务端已有同密钥凭证「服务端已有」")
        XCTAssertEqual(plan.counts.uploadTotal, 0)
        XCTAssertEqual(model.pushApplyCount, 0)

        let summary = await model.applyPush()

        XCTAssertNil(summary)
        XCTAssertEqual(model.phase, .preview)
        XCTAssertNil(model.errorMessage)
        let applyCalls = await pushStub.applyCallsSnapshot()
        XCTAssertTrue(applyCalls.isEmpty)
    }

    func test更换服务器返回推送表单保留输入并清理预览() async throws {
        let context = ServerSyncPushModelTestContext()
        defer { context.cleanUp() }
        let localID = UUID()
        try context.seedCredentials([
            .init(id: localID, name: "本机凭证", secret: "sk-local-secret", providerID: .deepseek, credentialKind: .apiKey)
        ])
        let preparation = try makePreparation(
            uploadCredentialIDs: [localID],
            preview: ServerSyncImportPreviewResponse(
                dryRun: true,
                mode: "merge",
                added: [
                    .init(
                        id: localID,
                        name: "本机凭证",
                        providerID: "deepseek",
                        credentialKind: "apiKey",
                        keySuffix: "",
                        sortOrder: 0,
                        enabled: true
                    )
                ]
            )
        )
        let pushStub = ServerSyncPushStub(preparation: preparation)
        let model = ServerSyncModel(
            environment: context.environment,
            client: ServerSyncPullFetchStub(backup: nil),
            pushClient: pushStub
        )
        model.setDirection(.push)
        model.address = Self.baseAddress
        model.addressDidChange(Self.baseAddress)
        model.password = Self.password
        model.startConnect()
        await 等待条件 { model.phase == .preview }
        model.setMode(.overwrite)
        XCTAssertNotNil(model.pushPlan)

        model.returnToForm()

        XCTAssertEqual(model.phase, .form)
        XCTAssertNil(model.pushPlan)
        XCTAssertNil(model.errorMessage)
        XCTAssertEqual(model.address, Self.baseAddress)
        XCTAssertEqual(model.password, Self.password)
        XCTAssertTrue(model.rememberPassword == false)

        let newAddress = "http://192.168.1.20:9090"
        model.address = newAddress
        model.addressDidChange(newAddress)
        model.password = "new-password"
        model.setRememberPassword(true)
        model.startConnect()
        await 等待条件 {
            await pushStub.prepareCallsSnapshot().count == 2 && model.phase == .preview
        }

        XCTAssertEqual(model.previewServerAddress, newAddress)
        XCTAssertEqual(context.addressStore.readLastAddress()?.canonicalString, newAddress)
        XCTAssertEqual(
            context.passwordStore.readPassword(for: try ServerSyncAddress.parse(newAddress)),
            "new-password"
        )
        let calls = await pushStub.prepareCallsSnapshot()
        XCTAssertEqual(calls.last?.address, newAddress)
        XCTAssertEqual(calls.last?.password, "new-password")
    }


    func test推送自动连接回填上次账号并按地址与账号使用已存密码() async throws {
        let context = ServerSyncPushModelTestContext()
        defer { context.cleanUp() }
        let localID = UUID()
        try context.seedCredentials([
            .init(id: localID, name: "本机凭证", secret: "sk-local-secret", providerID: .deepseek, credentialKind: .apiKey)
        ])
        let address = try ServerSyncAddress.parse(Self.baseAddress)
        context.addressStore.saveLastAddress(address)
        context.addressStore.saveLastUsername("Alice", for: address)
        try context.passwordStore.savePassword("alice-push-secret", for: address, username: "Alice")
        try context.passwordStore.savePassword("bob-push-secret", for: address, username: "bob")
        let preparation = try makePreparation(
            uploadCredentialIDs: [localID],
            preview: ServerSyncImportPreviewResponse(
                dryRun: true,
                mode: "merge",
                added: [
                    .init(
                        id: localID,
                        name: "本机凭证",
                        providerID: "deepseek",
                        credentialKind: "apiKey",
                        keySuffix: "",
                        sortOrder: 0,
                        enabled: true
                    )
                ]
            )
        )
        let pushStub = ServerSyncPushStub(preparation: preparation)
        let model = ServerSyncModel(
            environment: context.environment,
            client: ServerSyncPullFetchStub(backup: nil),
            pushClient: pushStub
        )

        XCTAssertEqual(model.username, "Alice")
        XCTAssertEqual(model.password, "alice-push-secret")
        XCTAssertTrue(model.rememberPassword)
        model.setDirection(.push)
        model.onAppear()
        await 等待条件 { model.phase == .preview }

        let prepareCalls = await pushStub.prepareCallsSnapshot()
        XCTAssertEqual(prepareCalls.count, 1)
        XCTAssertEqual(prepareCalls.first?.address, Self.baseAddress)
        XCTAssertEqual(prepareCalls.first?.username, "Alice")
        XCTAssertEqual(prepareCalls.first?.password, "alice-push-secret")
        XCTAssertEqual(context.passwordStore.readPassword(for: address, username: "Alice"), "alice-push-secret")
        XCTAssertEqual(context.passwordStore.readPassword(for: address, username: "bob"), "bob-push-secret")
        XCTAssertEqual(context.addressStore.readLastUsername(for: address), "Alice")
    }

    private func makePreparation(
        serverCredentials: [ServerSyncSavedCredential] = [],
        duplicates: [ServerSyncPushDuplicate] = [],
        uploadCredentialIDs: [UUID],
        preview: ServerSyncImportPreviewResponse = ServerSyncImportPreviewResponse(dryRun: true, mode: "merge")
    ) throws -> ServerSyncPushPreparation {
        ServerSyncPushPreparation(
            address: try ServerSyncAddress.parse(Self.baseAddress),
            serverCredentials: serverCredentials,
            duplicates: duplicates,
            uploadCredentialIDs: uploadCredentialIDs,
            serverPreview: preview,
            uploadDocumentData: Data("{}".utf8),
            sessionCookie: "session-cookie"
        )
    }

    private func makePreparation() throws -> ServerSyncPushPreparation {
        try makePreparation(uploadCredentialIDs: [])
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

private extension ServerSyncModel {
    var pushApplyResult: ServerSyncPushApplyResult? {
        if case let .pushCompleted(result) = phase {
            return result
        }
        return nil
    }
}

private enum ServerSyncPushModelFixtures {
    @MainActor
    static func backup(credentials: [ConfigurationBackupCredential]) -> ConfigurationBackupV1 {
        let suiteName = "ServerSyncPushModelFixtures.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }
        return ConfigurationBackupV1(
            schemaVersion: ConfigurationBackupV1.schemaVersion,
            exportedAt: Date(timeIntervalSince1970: 1_700_000_000),
            settings: AppSettings(defaults: defaults).backupSettings,
            credentials: credentials
        )
    }
}

@MainActor
private struct ServerSyncPushModelTestContext {
    struct SeedCredential {
        let id: UUID
        let name: String
        let secret: String
        let providerID: ProviderID
        let credentialKind: CredentialKind
    }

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
        let suiteName = "ServerSyncPushModelTests.\(UUID().uuidString)"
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
            refreshScheduler: ServerSyncPushModelRefreshSchedulerStub(),
            loginItemManager: ServerSyncPushModelLoginItemManagerStub(),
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

    func seedCredentials(_ specs: [SeedCredential]) throws {
        try repository.replaceAll(with: specs.enumerated().map { index, spec in
            KeyRepository.CredentialImport(
                configuration: KeyConfiguration(
                    id: spec.id,
                    name: spec.name,
                    keySuffix: "",
                    sortOrder: index,
                    isEnabled: true,
                    providerID: spec.providerID,
                    credentialKind: spec.credentialKind,
                    metadata: [:]
                ),
                secret: spec.secret
            )
        })
        store.reloadConfigurations()
    }

    func cleanUp() {
        defaults.removePersistentDomain(forName: suiteName)
    }
}

private actor ServerSyncPullFetchStub: ServerSyncBackupFetching {
    private let backup: ConfigurationBackupV1?
    private var fetchCount = 0

    init(backup: ConfigurationBackupV1?) {
        self.backup = backup
    }

    func fetchBackup(
        from address: ServerSyncAddress,
        username: String,
        password: String,
        progress: (@Sendable (ServerSyncProgress) async -> Void)?
    ) async throws -> ConfigurationBackupV1 {
        fetchCount += 1
        guard let backup else {
            throw ServerSyncError.invalidResponse
        }
        return backup
    }

    func fetchCountSnapshot() -> Int {
        fetchCount
    }
}

private actor ServerSyncPushStub: ServerSyncBackupPushing {
    struct PrepareCall: Equatable, Sendable {
        let address: String
        let username: String
        let password: String
        let credentialIDs: [UUID]
        let secrets: [String?]
    }

    struct ApplyCall: Equatable, Sendable {
        let mode: ServerSyncMode
        let uploadCredentialIDs: [UUID]
    }

    private let preparation: ServerSyncPushPreparation?
    private let prepareError: ServerSyncError?
    private let applyResponse: ServerSyncImportPreviewResponse?
    private let applyError: ServerSyncError?
    private var prepareCalls: [PrepareCall] = []
    private var applyCalls: [ApplyCall] = []

    init(
        preparation: ServerSyncPushPreparation? = nil,
        prepareError: ServerSyncError? = nil,
        applyResponse: ServerSyncImportPreviewResponse? = nil,
        applyError: ServerSyncError? = nil
    ) {
        self.preparation = preparation
        self.prepareError = prepareError
        self.applyResponse = applyResponse
        self.applyError = applyError
    }

    func preparePush(
        from address: ServerSyncAddress,
        username: String,
        password: String,
        localCredentials: [ServerSyncLocalCredential],
        progress: (@Sendable (ServerSyncProgress) async -> Void)?
    ) async throws -> ServerSyncPushPreparation {
        prepareCalls.append(PrepareCall(
            address: address.canonicalString,
            username: username,
            password: password,
            credentialIDs: localCredentials.map(\.configuration.id),
            secrets: localCredentials.map(\.secret)
        ))
        if let progress {
            await progress(.checkingServer)
            await progress(.preparingPush)
        }
        if let prepareError {
            throw prepareError
        }
        guard let preparation else {
            throw ServerSyncError.invalidResponse
        }
        return preparation
    }

    func applyPush(
        _ preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode
    ) async throws -> ServerSyncImportPreviewResponse {
        applyCalls.append(ApplyCall(
            mode: mode,
            uploadCredentialIDs: preparation.uploadCredentialIDs
        ))
        if let applyError {
            throw applyError
        }
        guard let applyResponse else {
            throw ServerSyncError.invalidResponse
        }
        return applyResponse
    }

    func prepareCallsSnapshot() -> [PrepareCall] {
        prepareCalls
    }

    func applyCallsSnapshot() -> [ApplyCall] {
        applyCalls
    }
}

private final class ServerSyncPushModelRefreshSchedulerStub: RefreshScheduling {
    func start(minutes: Int, onTick: @escaping @Sendable () -> Void) {}
    func reschedule(minutes: Int) {}
    func stop() {}
}

private struct ServerSyncPushModelLoginItemManagerStub: LoginItemManaging {
    var isEnabled: Bool { false }
    func setEnabled(_ enabled: Bool) throws {}
}
