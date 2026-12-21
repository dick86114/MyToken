import Foundation
import XCTest
@testable import RoutinUsage

@MainActor
final class ServerSyncPushClientTests: XCTestCase {
    private static let baseAddress = "http://192.168.1.10:8080"
    private static let password = "Correct-Horse-Push-Password-9"
    private static let sessionToken = "push-session-token-abc123"
    private static let secretMarker = "push_secret_marker_vela"

    private static let localUpdatedID = UUID(uuidString: "11111111-1111-4111-8111-111111111111")!
    private static let localConflictID = UUID(uuidString: "22222222-2222-4222-8222-222222222222")!
    private static let localDuplicateID = UUID(uuidString: "33333333-3333-4333-8333-333333333333")!
    private static let localNewID = UUID(uuidString: "44444444-4444-4444-8444-444444444444")!
    private static let duplicateSourceID = UUID(uuidString: "55555555-5555-4555-8555-555555555555")!
    private static let serverOnlyID = UUID(uuidString: "66666666-6666-4666-8666-666666666666")!

    private struct UploadDocument: Decodable {
        struct Credential: Decodable {
            let id: UUID
            let name: String
            let secret: String
            let sortOrder: Int
            let isEnabled: Bool
            let providerID: ProviderID
            let credentialKind: CredentialKind
            let metadata: [String: String]
        }

        let schemaVersion: Int
        let exportedAt: String
        let settings: ServerSyncRawJSONValue
        let credentials: [Credential]
    }

    private struct ImportFailureScenario: Sendable {
        let name: String
        let status: Int
        let body: Data
        let expected: ServerSyncError
        let expectedText: String
    }

    private func makeClient(
        exportSizeLimit: Int = ServerSyncClient.defaultExportSizeLimit,
        handler: @escaping URLProtocolStub.Handler
    ) -> (client: ServerSyncClient, registration: URLProtocolStub.Registration) {
        let (configuration, registration) = URLProtocolStub.makeConfiguration(handler: handler)
        let client = ServerSyncClient(
            configuration: configuration,
            exportSizeLimit: exportSizeLimit
        )
        return (client, registration)
    }

    nonisolated private static func loginCookieHeaders() -> [String: String] {
        [
            "Set-Cookie": "mytoken_session=\(sessionToken); Path=/; HttpOnly; SameSite=Lax; Max-Age=604800"
        ]
    }

    private func makeExportData(credentials: [ConfigurationBackupCredential]) throws -> Data {
        let base = try ServerSyncFixtures.backupData(credentials: credentials)
        var root = try XCTUnwrap(JSONSerialization.jsonObject(with: base) as? [String: Any])
        var settings = try XCTUnwrap(root["settings"] as? [String: Any])
        settings["refreshMinutes"] = 17
        settings["futureServerFlag"] = "keep-me"
        settings["nestedUnknown"] = ["flag": true, "values": [1, 2]]
        root["settings"] = settings
        return try JSONSerialization.data(withJSONObject: root, options: [.sortedKeys])
    }

    nonisolated private static func previewData(
        dryRun: Bool,
        mode: String,
        added: [[String: Any]] = [],
        updated: [[String: Any]] = [],
        conflicts: [[String: Any]] = [],
        warnings: [String] = []
    ) -> Data {
        let object: [String: Any] = [
            "dryRun": dryRun,
            "mode": mode,
            "added": added,
            "updated": updated,
            "conflicts": conflicts,
            "settings": [
                "theme": "fjord",
                "appearance": "dark",
                "density": "compact",
                "refreshMinutes": 17,
                "thresholds": ["low": 80, "high": 95]
            ],
            "warnings": warnings
        ]
        return (try? JSONSerialization.data(withJSONObject: object, options: [.sortedKeys])) ?? Data()
    }

    nonisolated private static func row(
        id: UUID,
        name: String,
        providerID: String,
        credentialKind: String = "apiKey",
        keySuffix: String,
        sortOrder: Int,
        enabled: Bool = true,
        reason: String? = nil
    ) -> [String: Any] {
        var object: [String: Any] = [
            "id": id.uuidString.lowercased(),
            "name": name,
            "providerId": providerID,
            "credentialKind": credentialKind,
            "keySuffix": keySuffix,
            "sortOrder": sortOrder,
            "enabled": enabled
        ]
        if let reason {
            object["reason"] = reason
        }
        return object
    }

    private static func mainLocalCredentials() -> [ServerSyncLocalCredential] {
        [
            ServerSyncLocalCredential(
                configuration: KeyConfiguration(
                    id: localUpdatedID,
                    name: "本机更新",
                    keySuffix: "",
                    sortOrder: 0,
                    isEnabled: true,
                    providerID: .deepseek,
                    credentialKind: .apiKey,
                    metadata: [
                        "workspaceId": "ws-local",
                        "region": "cn-beijing",
                        "internalUnsafe": "drop-me"
                    ]
                ),
                secret: "sk-local-updated-secret"
            ),
            ServerSyncLocalCredential(
                configuration: KeyConfiguration(
                    id: localConflictID,
                    name: "本机冲突",
                    keySuffix: "",
                    sortOrder: 1,
                    isEnabled: true,
                    providerID: .deepseek,
                    credentialKind: .apiKey,
                    metadata: [:]
                ),
                secret: "sk-local-conflict-secret"
            ),
            ServerSyncLocalCredential(
                configuration: KeyConfiguration(
                    id: localDuplicateID,
                    name: "本机重复",
                    keySuffix: "",
                    sortOrder: 2,
                    isEnabled: true,
                    providerID: .glm,
                    credentialKind: .apiKey,
                    metadata: [:]
                ),
                secret: "sk-shared-secret"
            ),
            ServerSyncLocalCredential(
                configuration: KeyConfiguration(
                    id: localNewID,
                    name: "本机新增",
                    keySuffix: "",
                    sortOrder: 3,
                    isEnabled: true,
                    providerID: .opencode,
                    credentialKind: .bearerAPIKey,
                    metadata: [
                        "websiteURL": "https://example.com",
                        "unknownKey": "drop-me"
                    ]
                ),
                secret: "sk-local-new-secret"
            )
        ]
    }

    private static func mainServerCredentials() -> [ConfigurationBackupCredential] {
        [
            ServerSyncFixtures.credential(
                id: localUpdatedID,
                name: "服务端旧名",
                secret: "sk-server-old-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: localConflictID,
                name: "服务端冲突",
                secret: "sk-server-conflict-secret",
                sortOrder: 1,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: duplicateSourceID,
                name: "服务端已有",
                secret: "sk-shared-secret",
                sortOrder: 2,
                providerID: .glm,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                id: serverOnlyID,
                name: "服务端独有",
                secret: "sk-server-only-secret",
                sortOrder: 3,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ]
    }

    func test推送先导出再dryRun与apply并原样回填服务端settings和本地顺序() async throws {
        let exportData = try makeExportData(credentials: Self.mainServerCredentials())
        let dryRunPreview = Self.previewData(
            dryRun: true,
            mode: "merge",
            added: [
                Self.row(
                    id: Self.localNewID,
                    name: "本机新增",
                    providerID: "opencode",
                    credentialKind: "bearerAPIKey",
                    keySuffix: "cret",
                    sortOrder: 2
                )
            ],
            updated: [
                Self.row(
                    id: Self.localUpdatedID,
                    name: "本机更新",
                    providerID: "deepseek",
                    keySuffix: "cret",
                    sortOrder: 0
                )
            ],
            conflicts: [
                Self.row(
                    id: Self.localConflictID,
                    name: "本机冲突",
                    providerID: "deepseek",
                    keySuffix: "cret",
                    sortOrder: 1,
                    reason: "existing credential uses provider glm"
                )
            ],
            warnings: ["credential ignored metadata keys: internalUnsafe"]
        )
        let appliedPreview = Self.previewData(
            dryRun: false,
            mode: "overwrite",
            added: [
                Self.row(
                    id: Self.localNewID,
                    name: "本机新增",
                    providerID: "opencode",
                    credentialKind: "bearerAPIKey",
                    keySuffix: "cret",
                    sortOrder: 2
                )
            ],
            updated: [
                Self.row(
                    id: Self.localUpdatedID,
                    name: "本机更新",
                    providerID: "deepseek",
                    keySuffix: "cret",
                    sortOrder: 0
                )
            ],
            conflicts: [
                Self.row(
                    id: Self.localConflictID,
                    name: "本机冲突",
                    providerID: "deepseek",
                    keySuffix: "cret",
                    sortOrder: 1,
                    reason: "existing credential uses provider glm"
                )
            ]
        )

        let log = ServerSyncRequestLog()
        let (client, registration) = makeClient { request in
            log.append(request)
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: Self.loginCookieHeaders()
                )
            case "/api/v1/backup/export":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: ["Content-Type": "application/json"],
                    body: exportData
                )
            case "/api/v1/backup/import":
                let dryRun = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                    .queryItems?
                    .first(where: { $0.name == "dryRun" })?
                    .value == "true"
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: ["Content-Type": "application/json"],
                    body: dryRun ? dryRunPreview : appliedPreview
                )
            default:
                return ServerSyncFixtures.httpResponse(url: url, status: 404)
            }
        }
        defer { withExtendedLifetime(registration) {} }

        let preparation = try await client.preparePush(
            from: Self.baseAddress,
            password: Self.password,
            localCredentials: Self.mainLocalCredentials()
        )

        XCTAssertEqual(
            log.paths,
            ["/healthz", "/api/auth/login", "/api/v1/backup/export", "/api/v1/backup/import"]
        )
        XCTAssertEqual(preparation.duplicates.count, 1)
        let duplicate = try XCTUnwrap(preparation.duplicates.first)
        XCTAssertEqual(duplicate.localID, Self.localDuplicateID)
        XCTAssertEqual(duplicate.providerID, .glm)
        XCTAssertEqual(duplicate.existingServerName, "服务端已有")
        XCTAssertEqual(duplicate.name, "本机重复")
        XCTAssertEqual(preparation.uploadCredentialIDs, [Self.localUpdatedID, Self.localConflictID, Self.localNewID])
        XCTAssertEqual(
            preparation.serverCredentials.map(\.id),
            [Self.localUpdatedID, Self.localConflictID, Self.duplicateSourceID, Self.serverOnlyID]
        )
        XCTAssertEqual(preparation.serverPreview.added.map(\.name), ["本机新增"])
        XCTAssertEqual(preparation.serverPreview.updated.map(\.name), ["本机更新"])
        XCTAssertEqual(preparation.serverPreview.conflicts.map(\.reason), ["existing credential uses provider glm"])
        XCTAssertEqual(preparation.serverPreview.warnings, ["credential ignored metadata keys: internalUnsafe"])

        let importRequests = log.requests.filter { $0.url?.path == "/api/v1/backup/import" }
        XCTAssertEqual(importRequests.count, 1)
        let dryRunRequest = try XCTUnwrap(importRequests.first)
        XCTAssertEqual(dryRunRequest.httpMethod, "POST")
        XCTAssertEqual(dryRunRequest.value(forHTTPHeaderField: "Accept"), "application/json")
        XCTAssertEqual(dryRunRequest.value(forHTTPHeaderField: "Content-Type"), "application/json")
        XCTAssertEqual(
            dryRunRequest.value(forHTTPHeaderField: "Cookie"),
            "mytoken_session=\(Self.sessionToken)"
        )
        XCTAssertEqual(
            URLComponents(url: try XCTUnwrap(dryRunRequest.url), resolvingAgainstBaseURL: false)?.queryItems,
            [
                URLQueryItem(name: "dryRun", value: "true"),
                URLQueryItem(name: "mode", value: "merge")
            ]
        )

        let exportRequest = try XCTUnwrap(log.firstRequest(path: "/api/v1/backup/export"))
        XCTAssertEqual(
            exportRequest.value(forHTTPHeaderField: "Cookie"),
            "mytoken_session=\(Self.sessionToken)"
        )
        let exportIndex = try XCTUnwrap(log.requests.firstIndex(where: { $0.url?.path == "/api/v1/backup/export" }))
        let importIndex = try XCTUnwrap(log.requests.firstIndex(where: { $0.url?.path == "/api/v1/backup/import" }))
        XCTAssertLessThan(exportIndex, importIndex)

        let uploadBody = try XCTUnwrap(dryRunRequest.httpBody)
        let upload = try JSONDecoder().decode(UploadDocument.self, from: uploadBody)
        XCTAssertEqual(upload.schemaVersion, ConfigurationBackupV1.schemaVersion)
        XCTAssertFalse(upload.exportedAt.isEmpty)

        let exportRoot = try JSONDecoder().decode(
            [String: ServerSyncRawJSONValue].self,
            from: exportData
        )
        let uploadRoot = try JSONDecoder().decode(
            [String: ServerSyncRawJSONValue].self,
            from: uploadBody
        )
        XCTAssertEqual(upload.settings, exportRoot["settings"])
        XCTAssertEqual(uploadRoot["settings"], exportRoot["settings"])
        guard case let .object(uploadSettings)? = uploadRoot["settings"] else {
            return XCTFail("上传文档缺少 settings 对象")
        }
        XCTAssertEqual(uploadSettings["futureServerFlag"], .string("keep-me"))
        XCTAssertEqual(uploadSettings["refreshMinutes"], .int(17))
        XCTAssertEqual(uploadSettings["nestedUnknown"], .object([
            "flag": .bool(true),
            "values": .array([.int(1), .int(2)])
        ]))

        XCTAssertEqual(
            upload.credentials.map(\.id),
            [Self.localUpdatedID, Self.localConflictID, Self.localNewID]
        )
        XCTAssertEqual(upload.credentials.map(\.sortOrder), [0, 1, 2])
        XCTAssertEqual(
            upload.credentials.map(\.secret),
            ["sk-local-updated-secret", "sk-local-conflict-secret", "sk-local-new-secret"]
        )
        XCTAssertFalse(upload.credentials.contains(where: { $0.id == Self.localDuplicateID }))
        XCTAssertEqual(
            upload.credentials[0].metadata,
            ["workspaceId": "ws-local", "region": "cn-beijing"]
        )
        XCTAssertEqual(
            upload.credentials[2].metadata,
            ["websiteURL": "https://example.com"]
        )

        let applied = try await client.applyPush(preparation, mode: .overwrite)

        XCTAssertEqual(
            log.paths,
            [
                "/healthz", "/api/auth/login", "/api/v1/backup/export",
                "/api/v1/backup/import", "/api/v1/backup/import"
            ]
        )
        let applyRequest = try XCTUnwrap(
            log.requests.filter { $0.url?.path == "/api/v1/backup/import" }.last
        )
        XCTAssertEqual(
            URLComponents(url: try XCTUnwrap(applyRequest.url), resolvingAgainstBaseURL: false)?.queryItems,
            [
                URLQueryItem(name: "dryRun", value: "false"),
                URLQueryItem(name: "mode", value: "overwrite")
            ]
        )
        XCTAssertEqual(applyRequest.value(forHTTPHeaderField: "Cookie"), "mytoken_session=\(Self.sessionToken)")
        XCTAssertEqual(applyRequest.value(forHTTPHeaderField: "Content-Type"), "application/json")
        XCTAssertEqual(applyRequest.httpBody, uploadBody)

        XCTAssertFalse(applied.dryRun)
        XCTAssertEqual(applied.mode, "overwrite")
        XCTAssertEqual(applied.added.map(\.name), ["本机新增"])
        XCTAssertEqual(applied.updated.map(\.name), ["本机更新"])
        XCTAssertEqual(applied.conflicts.map(\.name), ["本机冲突"])
    }

    func test推送预览合并统计与覆盖删除清单在两种模式间切换() async throws {
        let preparation = ServerSyncPushPreparation(
            address: try ServerSyncAddress.parse(Self.baseAddress),
            serverCredentials: [
                ServerSyncSavedCredential(
                    id: Self.localUpdatedID,
                    name: "服务端旧名",
                    providerID: "deepseek",
                    credentialKind: "apiKey",
                    keySuffix: ""
                ),
                ServerSyncSavedCredential(
                    id: Self.localConflictID,
                    name: "服务端冲突",
                    providerID: "glm",
                    credentialKind: "apiKey",
                    keySuffix: ""
                ),
                ServerSyncSavedCredential(
                    id: Self.duplicateSourceID,
                    name: "服务端已有",
                    providerID: "glm",
                    credentialKind: "apiKey",
                    keySuffix: ""
                ),
                ServerSyncSavedCredential(
                    id: Self.serverOnlyID,
                    name: "服务端独有",
                    providerID: "deepseek",
                    credentialKind: "apiKey",
                    keySuffix: ""
                )
            ],
            duplicates: [
                ServerSyncPushDuplicate(
                    localID: Self.localDuplicateID,
                    name: "本机重复",
                    providerID: .glm,
                    keySuffix: "",
                    existingServerID: Self.duplicateSourceID,
                    existingServerName: "服务端已有"
                )
            ],
            uploadCredentialIDs: [Self.localUpdatedID, Self.localConflictID, Self.localNewID],
            serverPreview: ServerSyncImportPreviewResponse(
                dryRun: true,
                mode: "merge",
                added: [
                    .init(
                        id: Self.localNewID,
                        name: "本机新增",
                        providerID: "opencode",
                        credentialKind: "bearerAPIKey",
                        keySuffix: "cret",
                        sortOrder: 2,
                        enabled: true
                    )
                ],
                updated: [
                    .init(
                        id: Self.localUpdatedID,
                        name: "本机更新",
                        providerID: "deepseek",
                        credentialKind: "apiKey",
                        keySuffix: "cret",
                        sortOrder: 0,
                        enabled: true
                    )
                ],
                conflicts: [
                    .init(
                        id: Self.localConflictID,
                        name: "本机冲突",
                        providerID: "deepseek",
                        credentialKind: "apiKey",
                        keySuffix: "cret",
                        sortOrder: 1,
                        enabled: true,
                        reason: "existing credential uses provider glm"
                    )
                ],
                warnings: ["ignored metadata keys"]
            ),
            uploadDocumentData: Data("{}".utf8),
            sessionCookie: Self.sessionToken
        )

        let mergePlan = ServerSyncPushPlanner.makePlan(preparation: preparation, mode: .merge)
        XCTAssertEqual(mergePlan.mode, .merge)
        XCTAssertEqual(mergePlan.counts.added, 1)
        XCTAssertEqual(mergePlan.counts.updated, 1)
        XCTAssertEqual(mergePlan.counts.skippedConflict, 1)
        XCTAssertEqual(mergePlan.counts.skippedDuplicate, 1)
        XCTAssertEqual(mergePlan.counts.serverOnly, 2)
        XCTAssertEqual(mergePlan.counts.removed, 0)
        XCTAssertEqual(mergePlan.counts.uploadTotal, 3)
        XCTAssertEqual(mergePlan.counts.resultingServerTotal, 5)
        XCTAssertTrue(mergePlan.canApply)
        XCTAssertEqual(mergePlan.serverOnly.map(\.id), [Self.duplicateSourceID, Self.serverOnlyID])
        XCTAssertEqual(
            mergePlan.serverOnly.map(\.name),
            ["服务端已有", "服务端独有"]
        )
        XCTAssertEqual(
            mergePlan.rows.map(\.name),
            ["本机新增", "本机更新", "本机冲突", "本机重复"]
        )
        XCTAssertEqual(mergePlan.rows.map(\.action.title), ["新增", "更新", "冲突跳过", "重复跳过"])
        XCTAssertEqual(mergePlan.rows[0].keySuffix, "cret")
        XCTAssertEqual(mergePlan.rows[0].providerID, "opencode")
        XCTAssertNil(mergePlan.rows[0].reason)
        XCTAssertNil(mergePlan.rows[1].reason)
        XCTAssertEqual(
            mergePlan.rows[2].reason,
            "服务端已有同 ID 但供应商不同的凭证（existing credential uses provider glm），增量合并时跳过"
        )
        XCTAssertEqual(
            mergePlan.rows[3].reason,
            "服务端已有同密钥凭证「服务端已有」"
        )
        XCTAssertEqual(mergePlan.rows[3].action.title, "重复跳过")

        let overwritePlan = ServerSyncPushPlanner.makePlan(preparation: preparation, mode: .overwrite)
        XCTAssertEqual(overwritePlan.mode, .overwrite)
        XCTAssertEqual(overwritePlan.counts.serverOnly, 2)
        XCTAssertEqual(overwritePlan.counts.removed, 2)
        XCTAssertEqual(overwritePlan.counts.resultingServerTotal, 3)
        XCTAssertEqual(overwritePlan.serverOnly.map(\.id), [Self.duplicateSourceID, Self.serverOnlyID])
    }

    func test推送应用结果摘要包含服务端返回计数与覆盖删除数量() throws {
        let preparation = ServerSyncPushPreparation(
            address: try ServerSyncAddress.parse(Self.baseAddress),
            serverCredentials: [
                ServerSyncSavedCredential(
                    id: Self.duplicateSourceID,
                    name: "服务端已有",
                    providerID: "glm",
                    credentialKind: "apiKey",
                    keySuffix: ""
                ),
                ServerSyncSavedCredential(
                    id: Self.serverOnlyID,
                    name: "服务端独有",
                    providerID: "deepseek",
                    credentialKind: "apiKey",
                    keySuffix: ""
                )
            ],
            duplicates: [],
            uploadCredentialIDs: [Self.localNewID],
            serverPreview: ServerSyncImportPreviewResponse(dryRun: true, mode: "merge"),
            uploadDocumentData: Data("{}".utf8),
            sessionCookie: Self.sessionToken
        )
        let applied = ServerSyncImportPreviewResponse(
            dryRun: false,
            mode: "overwrite",
            added: [
                .init(
                    id: Self.localNewID,
                    name: "本机新增",
                    providerID: "opencode",
                    credentialKind: "bearerAPIKey",
                    keySuffix: "cret",
                    sortOrder: 0,
                    enabled: true
                )
            ],
            updated: [],
            conflicts: [],
            warnings: ["metadata warning"]
        )

        let mergeResult = ServerSyncPushPlanner.makeApplyResult(
            response: applied,
            preparation: preparation,
            mode: .merge
        )
        XCTAssertEqual(mergeResult.added, 1)
        XCTAssertEqual(mergeResult.updated, 0)
        XCTAssertEqual(mergeResult.skippedConflict, 0)
        XCTAssertEqual(mergeResult.skippedDuplicate, 0)
        XCTAssertEqual(mergeResult.removed, 0)
        XCTAssertEqual(mergeResult.warnings, ["metadata warning"])
        XCTAssertTrue(mergeResult.summaryText.contains("推送到服务器完成：新增 1，更新 0，冲突跳过 0，重复跳过 0"))
        XCTAssertFalse(mergeResult.summaryText.contains("删除服务端独有"))

        let overwriteResult = ServerSyncPushPlanner.makeApplyResult(
            response: applied,
            preparation: preparation,
            mode: .overwrite
        )
        XCTAssertEqual(overwriteResult.removed, 2)
        XCTAssertTrue(overwriteResult.summaryText.contains("删除服务端独有 2 条"))
    }

    func test重复预检仅跳过同供应商同密钥但UUID不同的本地凭证() async throws {
        let serverSecret = "sk-same-secret-value"
        let serverCredential = ServerSyncFixtures.credential(
            id: Self.serverOnlyID,
            name: "服务端已有",
            secret: serverSecret,
            sortOrder: 0,
            providerID: .deepseek,
            credentialKind: .apiKey
        )
        let exportData = try makeExportData(credentials: [serverCredential])
        let dryRunPreview = Self.previewData(dryRun: true, mode: "merge")

        let log = ServerSyncRequestLog()
        let (client, registration) = makeClient { request in
            log.append(request)
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: Self.loginCookieHeaders()
                )
            case "/api/v1/backup/export":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: ["Content-Type": "application/json"],
                    body: exportData
                )
            default:
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: ["Content-Type": "application/json"],
                    body: dryRunPreview
                )
            }
        }
        defer { withExtendedLifetime(registration) {} }

        let localCredentials = [
            // 同 UUID 同密钥：属于更新，不算重复。
            ServerSyncLocalCredential(
                configuration: KeyConfiguration(
                    id: Self.serverOnlyID,
                    name: "同 UUID 更新",
                    keySuffix: "",
                    sortOrder: 0,
                    providerID: .deepseek,
                    credentialKind: .apiKey
                ),
                secret: serverSecret
            ),
            // 不同 UUID、同供应商、同密钥：重复跳过。
            ServerSyncLocalCredential(
                configuration: KeyConfiguration(
                    id: Self.localDuplicateID,
                    name: "重复项",
                    keySuffix: "",
                    sortOrder: 1,
                    providerID: .deepseek,
                    credentialKind: .apiKey
                ),
                secret: serverSecret
            ),
            // 不同 UUID、同密钥但不同供应商：不算重复。
            ServerSyncLocalCredential(
                configuration: KeyConfiguration(
                    id: Self.localNewID,
                    name: "不同供应商",
                    keySuffix: "",
                    sortOrder: 2,
                    providerID: .glm,
                    credentialKind: .apiKey
                ),
                secret: serverSecret
            )
        ]

        let preparation = try await client.preparePush(
            from: Self.baseAddress,
            password: Self.password,
            localCredentials: localCredentials
        )

        XCTAssertEqual(preparation.duplicates.map(\.localID), [Self.localDuplicateID])
        XCTAssertEqual(
            preparation.uploadCredentialIDs,
            [Self.serverOnlyID, Self.localNewID]
        )
        XCTAssertEqual(
            log.paths,
            ["/healthz", "/api/auth/login", "/api/v1/backup/export", "/api/v1/backup/import"]
        )
        let importRequest = try XCTUnwrap(log.firstRequest(path: "/api/v1/backup/import"))
        let upload = try JSONDecoder().decode(
            UploadDocument.self,
            from: try XCTUnwrap(importRequest.httpBody)
        )
        XCTAssertEqual(upload.credentials.map(\.id), [Self.serverOnlyID, Self.localNewID])
        XCTAssertEqual(upload.credentials.map(\.secret), [serverSecret, serverSecret])
    }

    func test所有本地凭证都在重复预检剔除时不调用import且不能应用() async throws {
        let serverCredential = ServerSyncFixtures.credential(
            id: Self.duplicateSourceID,
            name: "服务端已有",
            secret: "sk-shared-secret",
            sortOrder: 0,
            providerID: .glm,
            credentialKind: .apiKey
        )
        let exportData = try makeExportData(credentials: [serverCredential])
        let log = ServerSyncRequestLog()
        let (client, registration) = makeClient { request in
            log.append(request)
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: Self.loginCookieHeaders()
                )
            case "/api/v1/backup/export":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: ["Content-Type": "application/json"],
                    body: exportData
                )
            default:
                return ServerSyncFixtures.httpResponse(url: url, status: 500)
            }
        }
        defer { withExtendedLifetime(registration) {} }

        let localCredentials = [
            ServerSyncLocalCredential(
                configuration: KeyConfiguration(
                    id: Self.localDuplicateID,
                    name: "本机重复",
                    keySuffix: "",
                    sortOrder: 0,
                    providerID: .glm,
                    credentialKind: .apiKey
                ),
                secret: "sk-shared-secret"
            )
        ]

        let preparation = try await client.preparePush(
            from: Self.baseAddress,
            password: Self.password,
            localCredentials: localCredentials
        )

        XCTAssertEqual(log.paths, ["/healthz", "/api/auth/login", "/api/v1/backup/export"])
        XCTAssertTrue(preparation.uploadCredentialIDs.isEmpty)
        XCTAssertEqual(preparation.duplicates.count, 1)
        XCTAssertEqual(preparation.serverPreview.added, [])
        XCTAssertEqual(preparation.serverPreview.updated, [])
        XCTAssertEqual(preparation.serverPreview.conflicts, [])

        let plan = ServerSyncPushPlanner.makePlan(preparation: preparation, mode: .merge)
        XCTAssertFalse(plan.canApply)
        XCTAssertEqual(plan.rows.count, 1)
        XCTAssertEqual(plan.rows.first?.action.title, "重复跳过")
        XCTAssertEqual(plan.counts.skippedDuplicate, 1)
        XCTAssertEqual(plan.counts.uploadTotal, 0)
        XCTAssertEqual(plan.serverOnly.map(\.id), [Self.duplicateSourceID])

        do {
            _ = try await client.applyPush(preparation, mode: .merge)
            XCTFail("没有可推送凭证时应用应被拒绝")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .pushRejected)
        } catch {
            XCTFail("意外错误：\(error)")
        }
        XCTAssertEqual(log.requests.filter { $0.url?.path == "/api/v1/backup/import" }.count, 0)
    }

    func test推送准备进度依次上报() async throws {
        let exportData = try makeExportData(credentials: [
            ServerSyncFixtures.credential(
                id: Self.serverOnlyID,
                name: "服务端已有",
                secret: "sk-server-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ])
        let preview = Self.previewData(dryRun: true, mode: "merge")
        let (client, registration) = makeClient { request in
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: Self.loginCookieHeaders()
                )
            case "/api/v1/backup/export":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: ["Content-Type": "application/json"],
                    body: exportData
                )
            default:
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: ["Content-Type": "application/json"],
                    body: preview
                )
            }
        }
        defer { withExtendedLifetime(registration) {} }

        let recorder = ServerSyncPushProgressRecorder()
        _ = try await client.preparePush(
            from: Self.baseAddress,
            password: Self.password,
            localCredentials: [
                ServerSyncLocalCredential(
                    configuration: KeyConfiguration(
                        id: Self.localNewID,
                        name: "本机新增",
                        keySuffix: "",
                        sortOrder: 0,
                        providerID: .deepseek,
                        credentialKind: .apiKey
                    ),
                    secret: "sk-local-new-secret"
                )
            ],
            progress: { progress in
                recorder.append(progress)
            }
        )

        XCTAssertEqual(
            recorder.events,
            [.checkingServer, .signingIn, .downloadingCredentials, .preparingPush]
        )
        XCTAssertEqual(ServerSyncProgress.preparingPush.message, "正在生成推送预览…")
    }

    func test导入错误码映射为可读错误且不泄露凭据() async throws {
        let exportData = try makeExportData(credentials: [
            ServerSyncFixtures.credential(
                id: Self.serverOnlyID,
                name: "服务端已有",
                secret: "sk-server-only-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ])
        let localCredentials = [
            ServerSyncLocalCredential(
                configuration: KeyConfiguration(
                    id: Self.localNewID,
                    name: "本机新增",
                    keySuffix: "",
                    sortOrder: 0,
                    providerID: .deepseek,
                    credentialKind: .apiKey
                ),
                secret: "sk-local-new-secret"
            )
        ]
        let scenarios: [ImportFailureScenario] = [
            ImportFailureScenario(
                name: "invalid_json",
                status: 400,
                body: Self.errorBody(code: "invalid_json", message: "bad json \(Self.secretMarker)"),
                expected: .pushRejected,
                expectedText: "拒绝"
            ),
            ImportFailureScenario(
                name: "invalid_credential unsupported provider",
                status: 400,
                body: Self.errorBody(
                    code: "invalid_credential",
                    message: "credential \(Self.secretMarker) has an unsupported providerID"
                ),
                expected: .unsupportedServer,
                expectedText: "服务端版本不支持"
            ),
            ImportFailureScenario(
                name: "invalid_credential unsupported kind",
                status: 400,
                body: Self.errorBody(
                    code: "invalid_credential",
                    message: "credential has an unsupported credentialKind"
                ),
                expected: .unsupportedServer,
                expectedText: "请先升级 MyToken Docker 服务端"
            ),
            ImportFailureScenario(
                name: "invalid_credential invalid name",
                status: 400,
                body: Self.errorBody(code: "invalid_credential", message: "credential has an invalid name"),
                expected: .pushRejected,
                expectedText: "请先升级 MyToken Docker 服务端"
            ),
            ImportFailureScenario(
                name: "duplicate_credential_id",
                status: 400,
                body: Self.errorBody(code: "duplicate_credential_id", message: "duplicated \(Self.secretMarker)"),
                expected: .pushRejected,
                expectedText: "拒绝"
            ),
            ImportFailureScenario(
                name: "unsupported_schema",
                status: 400,
                body: Self.errorBody(code: "unsupported_schema", message: "unsupported schemaVersion"),
                expected: .unsupportedServer,
                expectedText: "服务端版本不支持"
            ),
            ImportFailureScenario(
                name: "invalid_settings",
                status: 400,
                body: Self.errorBody(code: "invalid_settings", message: "invalid settings"),
                expected: .unsupportedServer,
                expectedText: "请先升级 MyToken Docker 服务端"
            ),
            ImportFailureScenario(
                name: "no_credentials",
                status: 400,
                body: Self.errorBody(code: "no_credentials", message: "backup contains no credentials"),
                expected: .pushRejected,
                expectedText: "拒绝"
            ),
            ImportFailureScenario(
                name: "backup_too_large",
                status: 413,
                body: Self.errorBody(
                    code: "backup_too_large",
                    message: "backup exceeds 10 MiB \(Self.secretMarker)"
                ),
                expected: .backupTooLarge,
                expectedText: "10 MB"
            ),
            ImportFailureScenario(
                name: "unauthorized 401",
                status: 401,
                body: Self.errorBody(code: "unauthorized", message: "session \(Self.secretMarker)"),
                expected: .sessionExpired,
                expectedText: "会话"
            ),
            ImportFailureScenario(
                name: "forbidden 403",
                status: 403,
                body: Data(),
                expected: .sessionExpired,
                expectedText: "会话"
            ),
            ImportFailureScenario(
                name: "not found 404",
                status: 404,
                body: Data(),
                expected: .unsupportedServer,
                expectedText: "请先升级 MyToken Docker 服务端"
            ),
            ImportFailureScenario(
                name: "server error 500",
                status: 500,
                body: Data("boom \(Self.secretMarker)".utf8),
                expected: .serverError(statusCode: 500),
                expectedText: "500"
            ),
            ImportFailureScenario(
                name: "server error 409",
                status: 409,
                body: Data("conflict \(Self.secretMarker)".utf8),
                expected: .serverError(statusCode: 409),
                expectedText: "409"
            ),
            ImportFailureScenario(
                name: "invalid response json",
                status: 200,
                body: Data("not-json \(Self.secretMarker)".utf8),
                expected: .invalidResponse,
                expectedText: "数据无效"
            ),
            ImportFailureScenario(
                name: "invalid response dryRun flag",
                status: 200,
                body: Self.previewData(dryRun: false, mode: "merge"),
                expected: .invalidResponse,
                expectedText: "数据无效"
            ),
            ImportFailureScenario(
                name: "invalid response mode",
                status: 200,
                body: Self.previewData(dryRun: true, mode: "overwrite"),
                expected: .invalidResponse,
                expectedText: "数据无效"
            )
        ]

        for scenario in scenarios {
            let (client, registration) = makeClient { request in
                let url = request.url!
                switch url.path {
                case "/healthz":
                    return ServerSyncFixtures.httpResponse(url: url, status: 200)
                case "/api/auth/login":
                    return ServerSyncFixtures.httpResponse(
                        url: url,
                        status: 200,
                        headers: Self.loginCookieHeaders()
                    )
                case "/api/v1/backup/export":
                    return ServerSyncFixtures.httpResponse(
                        url: url,
                        status: 200,
                        headers: ["Content-Type": "application/json"],
                        body: exportData
                    )
                default:
                    return ServerSyncFixtures.httpResponse(
                        url: url,
                        status: scenario.status,
                        body: scenario.body
                    )
                }
            }
            defer { withExtendedLifetime(registration) {} }

            do {
                _ = try await client.preparePush(
                    from: Self.baseAddress,
                    password: Self.password,
                    localCredentials: localCredentials
                )
                XCTFail("场景 \(scenario.name) 应抛错")
            } catch let error as ServerSyncError {
                XCTAssertEqual(error, scenario.expected, "场景 \(scenario.name) 映射错误")
                let text = error.errorDescription ?? ""
                XCTAssertTrue(
                    text.contains(scenario.expectedText),
                    "场景 \(scenario.name) 文案应包含「\(scenario.expectedText)」，实际：\(text)"
                )
                let full = "\(error) \(error.localizedDescription) \(String(reflecting: error))"
                for secret in [
                    Self.password,
                    Self.sessionToken,
                    Self.secretMarker,
                    "sk-local-new-secret",
                    "sk-server-only-secret"
                ] {
                    XCTAssertFalse(full.contains(secret), "场景 \(scenario.name) 错误文案泄露了敏感内容")
                }
            } catch {
                XCTFail("场景 \(scenario.name) 意外错误：\(error)")
            }
        }
    }

    func test推送应用错误映射且复用会话与大小错误() async throws {
        let exportData = try makeExportData(credentials: [
            ServerSyncFixtures.credential(
                id: Self.serverOnlyID,
                name: "服务端已有",
                secret: "sk-server-only-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            )
        ])
        let localCredentials = [
            ServerSyncLocalCredential(
                configuration: KeyConfiguration(
                    id: Self.localNewID,
                    name: "本机新增",
                    keySuffix: "",
                    sortOrder: 0,
                    providerID: .deepseek,
                    credentialKind: .apiKey
                ),
                secret: "sk-local-new-secret"
            )
        ]
        let dryRunPreview = Self.previewData(dryRun: true, mode: "merge")

        let scenarios: [ImportFailureScenario] = [
            ImportFailureScenario(
                name: "apply 401",
                status: 401,
                body: Data(),
                expected: .sessionExpired,
                expectedText: "会话"
            ),
            ImportFailureScenario(
                name: "apply 413",
                status: 413,
                body: Self.errorBody(code: "backup_too_large", message: "too large"),
                expected: .backupTooLarge,
                expectedText: "10 MB"
            ),
            ImportFailureScenario(
                name: "apply 400 unsupported provider",
                status: 400,
                body: Self.errorBody(
                    code: "invalid_credential",
                    message: "credential has an unsupported providerID"
                ),
                expected: .unsupportedServer,
                expectedText: "服务端版本不支持"
            ),
            ImportFailureScenario(
                name: "apply 404",
                status: 404,
                body: Data(),
                expected: .unsupportedServer,
                expectedText: "请先升级 MyToken Docker 服务端"
            ),
            ImportFailureScenario(
                name: "apply 500",
                status: 500,
                body: Data("boom \(Self.secretMarker)".utf8),
                expected: .serverError(statusCode: 500),
                expectedText: "500"
            )
        ]

        for scenario in scenarios {
            let (client, registration) = makeClient { request in
                let url = request.url!
                switch url.path {
                case "/healthz":
                    return ServerSyncFixtures.httpResponse(url: url, status: 200)
                case "/api/auth/login":
                    return ServerSyncFixtures.httpResponse(
                        url: url,
                        status: 200,
                        headers: Self.loginCookieHeaders()
                    )
                case "/api/v1/backup/export":
                    return ServerSyncFixtures.httpResponse(
                        url: url,
                        status: 200,
                        headers: ["Content-Type": "application/json"],
                        body: exportData
                    )
                case "/api/v1/backup/import":
                    let dryRun = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                        .queryItems?
                        .first(where: { $0.name == "dryRun" })?
                        .value == "true"
                    if dryRun {
                        return ServerSyncFixtures.httpResponse(
                            url: url,
                            status: 200,
                            headers: ["Content-Type": "application/json"],
                            body: dryRunPreview
                        )
                    }
                    return ServerSyncFixtures.httpResponse(
                        url: url,
                        status: scenario.status,
                        body: scenario.body
                    )
                default:
                    return ServerSyncFixtures.httpResponse(url: url, status: 404)
                }
            }
            defer { withExtendedLifetime(registration) {} }

            let preparation = try await client.preparePush(
                from: Self.baseAddress,
                password: Self.password,
                localCredentials: localCredentials
            )
            do {
                _ = try await client.applyPush(preparation, mode: .merge)
                XCTFail("场景 \(scenario.name) 应抛错")
            } catch let error as ServerSyncError {
                XCTAssertEqual(error, scenario.expected, "场景 \(scenario.name) 映射错误")
                XCTAssertTrue((error.errorDescription ?? "").contains(scenario.expectedText))
                let full = "\(error) \(error.localizedDescription) \(String(reflecting: error))"
                XCTAssertFalse(full.contains(Self.password))
                XCTAssertFalse(full.contains(Self.sessionToken))
                XCTAssertFalse(full.contains(Self.secretMarker))
                XCTAssertFalse(full.contains("sk-local-new-secret"))
            } catch {
                XCTFail("场景 \(scenario.name) 意外错误：\(error)")
            }
        }
    }

    nonisolated private static func errorBody(code: String, message: String) -> Data {
        let object: [String: Any] = [
            "error": [
                "code": code,
                "message": message
            ]
        ]
        return (try? JSONSerialization.data(withJSONObject: object)) ?? Data()
    }
}

private final class ServerSyncPushProgressRecorder: @unchecked Sendable {
    private let lock = NSLock()
    private var storage: [ServerSyncProgress] = []

    func append(_ event: ServerSyncProgress) {
        lock.withLock { storage.append(event) }
    }

    var events: [ServerSyncProgress] {
        lock.withLock { storage }
    }
}
