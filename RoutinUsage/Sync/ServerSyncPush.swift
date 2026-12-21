import Foundation

/// 同步方向：默认从服务器拉取，推送方向把本机凭证写入服务端。
enum ServerSyncDirection: String, CaseIterable, Identifiable, Sendable {
    case pull
    case push

    var id: String { rawValue }

    var title: String {
        switch self {
        case .pull:
            return "从服务器拉取"
        case .push:
            return "推送到服务器"
        }
    }
}

extension ServerSyncMode {
    /// 推送方向的模式标题：覆盖操作作用于服务端而不是本地。
    var pushTitle: String {
        switch self {
        case .merge:
            return "增量合并"
        case .overwrite:
            return "覆盖服务端"
        }
    }

    var pushSubtitle: String {
        switch self {
        case .merge:
            return "按凭证 ID 新增或更新服务端凭证，保留服务端独有凭证"
        case .overwrite:
            return "以本机凭证集合整体替换服务端，删除服务端独有凭证"
        }
    }
}

/// 保留服务端导出包中 `settings` 的原始 JSON 结构（含未知字段），
/// 推送时原样回填，绝不把客户端偏好套用到服务端。
enum ServerSyncRawJSONValue: Codable, Equatable, Sendable {
    case object([String: ServerSyncRawJSONValue])
    case array([ServerSyncRawJSONValue])
    case string(String)
    case int(Int)
    case double(Double)
    case bool(Bool)
    case null

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if container.decodeNil() {
            self = .null
        } else if let value = try? container.decode(Bool.self) {
            self = .bool(value)
        } else if let value = try? container.decode(Int.self) {
            self = .int(value)
        } else if let value = try? container.decode(Double.self) {
            self = .double(value)
        } else if let value = try? container.decode(String.self) {
            self = .string(value)
        } else if let value = try? container.decode([ServerSyncRawJSONValue].self) {
            self = .array(value)
        } else if let value = try? container.decode([String: ServerSyncRawJSONValue].self) {
            self = .object(value)
        } else {
            throw DecodingError.dataCorruptedError(
                in: container,
                debugDescription: "Unsupported JSON value"
            )
        }
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        switch self {
        case let .object(value):
            try container.encode(value)
        case let .array(value):
            try container.encode(value)
        case let .string(value):
            try container.encode(value)
        case let .int(value):
            try container.encode(value)
        case let .double(value):
            try container.encode(value)
        case let .bool(value):
            try container.encode(value)
        case .null:
            try container.encodeNil()
        }
    }

    static func settings(fromBackupData data: Data) throws -> ServerSyncRawJSONValue {
        let root = try JSONDecoder().decode([String: ServerSyncRawJSONValue].self, from: data)
        guard let settings = root["settings"], case .object = settings else {
            throw ServerSyncError.invalidResponse
        }
        return settings
    }
}

struct ServerSyncDownloadedBackup: Sendable {
    let backup: ConfigurationBackupV1
    let rawSettings: ServerSyncRawJSONValue
}

/// 推送上传文档：凭证由 `ConfigurationBackupService.makeCredentials` 生成，
/// settings 使用服务端导出包中的原始 JSON。
private struct ServerSyncPushDocument: Encodable {
    let schemaVersion: Int
    let exportedAt: Date
    let settings: ServerSyncRawJSONValue
    let credentials: [ConfigurationBackupCredential]

    static func data(
        settings: ServerSyncRawJSONValue,
        credentials: [ConfigurationBackupCredential],
        exportedAt: Date
    ) throws -> Data {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        encoder.outputFormatting = [.sortedKeys]
        return try encoder.encode(ServerSyncPushDocument(
            schemaVersion: ConfigurationBackupV1.schemaVersion,
            exportedAt: exportedAt,
            settings: settings,
            credentials: credentials
        ))
    }
}

/// 服务端 `POST /api/v1/backup/import` 的 dryRun / apply 响应。
/// 只解析预览必需字段；`settings` 摘要与未知字段忽略。
struct ServerSyncImportPreviewResponse: Decodable, Equatable, Sendable {
    struct Item: Decodable, Equatable, Sendable {
        let id: UUID
        let name: String
        let providerID: String
        let credentialKind: String
        let keySuffix: String
        let sortOrder: Int
        let enabled: Bool

        private enum CodingKeys: String, CodingKey {
            case id
            case name
            case providerID = "providerId"
            case credentialKind
            case keySuffix
            case sortOrder
            case enabled
        }
    }

    struct Conflict: Decodable, Equatable, Sendable {
        let id: UUID
        let name: String
        let providerID: String
        let credentialKind: String
        let keySuffix: String
        let sortOrder: Int
        let enabled: Bool
        let reason: String

        private enum CodingKeys: String, CodingKey {
            case id
            case name
            case providerID = "providerId"
            case credentialKind
            case keySuffix
            case sortOrder
            case enabled
            case reason
        }
    }

    let dryRun: Bool
    let mode: String
    let added: [Item]
    let updated: [Item]
    let conflicts: [Conflict]
    let warnings: [String]

    init(
        dryRun: Bool,
        mode: String,
        added: [Item] = [],
        updated: [Item] = [],
        conflicts: [Conflict] = [],
        warnings: [String] = []
    ) {
        self.dryRun = dryRun
        self.mode = mode
        self.added = added
        self.updated = updated
        self.conflicts = conflicts
        self.warnings = warnings
    }

    private enum CodingKeys: String, CodingKey {
        case dryRun
        case mode
        case added
        case updated
        case conflicts
        case warnings
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        dryRun = try container.decode(Bool.self, forKey: .dryRun)
        mode = try container.decode(String.self, forKey: .mode)
        added = try container.decodeIfPresent([Item].self, forKey: .added) ?? []
        updated = try container.decodeIfPresent([Item].self, forKey: .updated) ?? []
        conflicts = try container.decodeIfPresent([Conflict].self, forKey: .conflicts) ?? []
        warnings = try container.decodeIfPresent([String].self, forKey: .warnings) ?? []
    }
}

/// 本地待推送凭证：配置顺序即本地展示顺序，secret 在读取失败时为 nil。
struct ServerSyncLocalCredential: Equatable, Sendable {
    let configuration: KeyConfiguration
    let secret: String?
}

/// 服务端已存在凭证的非敏感摘要（不含明文密钥）。
struct ServerSyncSavedCredential: Equatable, Sendable {
    let id: UUID
    let name: String
    let providerID: String
    let credentialKind: String
    let keySuffix: String
}

/// 客户端重复预检命中的本地凭证：服务端已有同供应商同密钥但 UUID 不同的凭证。
struct ServerSyncPushDuplicate: Equatable, Sendable {
    let localID: UUID
    let name: String
    let providerID: ProviderID
    let keySuffix: String
    let existingServerID: UUID
    let existingServerName: String
}

/// 推送准备结果：只保留内存中的上传文档与登录会话，不写入磁盘。
struct ServerSyncPushPreparation: Sendable {
    let address: ServerSyncAddress
    let serverCredentials: [ServerSyncSavedCredential]
    let duplicates: [ServerSyncPushDuplicate]
    let uploadCredentialIDs: [UUID]
    let serverPreview: ServerSyncImportPreviewResponse
    let uploadDocumentData: Data
    let sessionCookie: String
}

enum ServerSyncPushAction: Equatable, Sendable {
    case add
    case update
    case skipConflict(reason: String)
    case skipDuplicate(existingServerName: String)

    var title: String {
        switch self {
        case .add:
            return "新增"
        case .update:
            return "更新"
        case .skipConflict:
            return "冲突跳过"
        case .skipDuplicate:
            return "重复跳过"
        }
    }
}

struct ServerSyncPushRow: Equatable, Identifiable, Sendable {
    let id: UUID
    let name: String
    let providerID: String
    let keySuffix: String
    let action: ServerSyncPushAction

    var reason: String? {
        switch action {
        case .add, .update:
            return nil
        case let .skipConflict(reason):
            if reason.isEmpty {
                return "服务端已有同 ID 但供应商不同的凭证，增量合并时跳过"
            }
            return "服务端已有同 ID 但供应商不同的凭证（\(reason)），增量合并时跳过"
        case let .skipDuplicate(existingServerName):
            return "服务端已有同密钥凭证「\(existingServerName)」"
        }
    }
}

struct ServerSyncPushCounts: Equatable, Sendable {
    let added: Int
    let updated: Int
    let skippedConflict: Int
    let skippedDuplicate: Int
    /// 服务端有而上传文档未包含的凭证数量（增量合并保留；覆盖会删除）。
    let serverOnly: Int
    /// 覆盖模式下会被删除的服务端独有凭证数量；增量合并恒为 0。
    let removed: Int
    /// 本次上传文档中的凭证数量（已剔除客户端重复项）。
    let uploadTotal: Int
    /// 推送后服务端凭证总数。
    let resultingServerTotal: Int
}

struct ServerSyncPushPlan: Equatable, Sendable {
    let mode: ServerSyncMode
    let rows: [ServerSyncPushRow]
    /// 服务端有而上传文档未包含的凭证，保持服务端导出顺序。
    let serverOnly: [ServerSyncSavedCredential]
    let counts: ServerSyncPushCounts

    var canApply: Bool { counts.uploadTotal > 0 }
}

struct ServerSyncPushApplyResult: Equatable, Sendable {
    let mode: ServerSyncMode
    let added: Int
    let updated: Int
    let skippedConflict: Int
    let skippedDuplicate: Int
    let removed: Int
    let warnings: [String]

    var summaryText: String {
        switch mode {
        case .merge:
            return "推送到服务器完成：新增 \(added)，更新 \(updated)，冲突跳过 \(skippedConflict)，重复跳过 \(skippedDuplicate)。"
        case .overwrite:
            return "推送到服务器完成：新增 \(added)，更新 \(updated)，冲突跳过 \(skippedConflict)，重复跳过 \(skippedDuplicate)，删除服务端独有 \(removed) 条。"
        }
    }
}

enum ServerSyncPushPlanner {
    static func makePlan(
        preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode
    ) -> ServerSyncPushPlan {
        let preview = preparation.serverPreview
        var rows: [ServerSyncPushRow] = []
        rows.reserveCapacity(
            preview.added.count + preview.updated.count + preview.conflicts.count + preparation.duplicates.count
        )
        rows.append(contentsOf: preview.added.map { item in
            ServerSyncPushRow(
                id: item.id,
                name: item.name,
                providerID: item.providerID,
                keySuffix: item.keySuffix,
                action: .add
            )
        })
        rows.append(contentsOf: preview.updated.map { item in
            ServerSyncPushRow(
                id: item.id,
                name: item.name,
                providerID: item.providerID,
                keySuffix: item.keySuffix,
                action: .update
            )
        })
        rows.append(contentsOf: preview.conflicts.map { item in
            ServerSyncPushRow(
                id: item.id,
                name: item.name,
                providerID: item.providerID,
                keySuffix: item.keySuffix,
                action: .skipConflict(reason: item.reason)
            )
        })
        rows.append(contentsOf: preparation.duplicates.map { duplicate in
            ServerSyncPushRow(
                id: duplicate.localID,
                name: duplicate.name,
                providerID: duplicate.providerID.rawValue,
                keySuffix: duplicate.keySuffix,
                action: .skipDuplicate(existingServerName: duplicate.existingServerName)
            )
        })

        let uploadIDs = Set(preparation.uploadCredentialIDs)
        let serverOnly = preparation.serverCredentials.filter { !uploadIDs.contains($0.id) }
        let uploadTotal = preparation.uploadCredentialIDs.count
        let counts = ServerSyncPushCounts(
            added: preview.added.count,
            updated: preview.updated.count,
            skippedConflict: preview.conflicts.count,
            skippedDuplicate: preparation.duplicates.count,
            serverOnly: serverOnly.count,
            removed: mode == .overwrite ? serverOnly.count : 0,
            uploadTotal: uploadTotal,
            resultingServerTotal: mode == .merge
                ? preparation.serverCredentials.count + preview.added.count
                : uploadTotal
        )
        return ServerSyncPushPlan(
            mode: mode,
            rows: rows,
            serverOnly: serverOnly,
            counts: counts
        )
    }

    static func makeApplyResult(
        response: ServerSyncImportPreviewResponse,
        preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode
    ) -> ServerSyncPushApplyResult {
        let plan = makePlan(preparation: preparation, mode: mode)
        return ServerSyncPushApplyResult(
            mode: mode,
            added: response.added.count,
            updated: response.updated.count,
            skippedConflict: response.conflicts.count,
            skippedDuplicate: preparation.duplicates.count,
            removed: mode == .overwrite ? plan.serverOnly.count : 0,
            warnings: response.warnings
        )
    }
}

/// 供模型注入的推送能力；生产环境由 `ServerSyncClient` 实现，测试可注入 stub。
protocol ServerSyncBackupPushing: Sendable {
    func preparePush(
        from address: ServerSyncAddress,
        username: String,
        password: String,
        localCredentials: [ServerSyncLocalCredential],
        progress: (@Sendable (ServerSyncProgress) async -> Void)?
    ) async throws -> ServerSyncPushPreparation

    func applyPush(
        _ preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode
    ) async throws -> ServerSyncImportPreviewResponse
}

extension ServerSyncClient: ServerSyncBackupPushing {
    func preparePush(
        from rawAddress: String,
        username: String = "",
        password: String,
        localCredentials: [ServerSyncLocalCredential],
        progress: (@Sendable (ServerSyncProgress) async -> Void)? = nil
    ) async throws -> ServerSyncPushPreparation {
        let address = try ServerSyncAddress.parse(rawAddress)
        return try await preparePush(
            from: address,
            username: username,
            password: password,
            localCredentials: localCredentials,
            progress: progress
        )
    }

    func preparePush(
        from address: ServerSyncAddress,
        username: String = "",
        password: String,
        localCredentials: [ServerSyncLocalCredential],
        progress: (@Sendable (ServerSyncProgress) async -> Void)? = nil
    ) async throws -> ServerSyncPushPreparation {
        await progress?(.checkingServer)
        try await checkHealth(address: address)
        await progress?(.signingIn)
        let sessionCookie = try await signIn(
            address: address,
            username: username,
            password: password
        )
        await progress?(.downloadingCredentials)
        let exported = try await downloadBackupDocument(address: address, sessionCookie: sessionCookie)
        await progress?(.preparingPush)

        var secretsByID: [UUID: String] = [:]
        for item in localCredentials {
            guard let secret = item.secret, !secret.isEmpty, secretsByID[item.configuration.id] == nil else {
                throw ServerSyncError.localCredentialUnavailable
            }
            secretsByID[item.configuration.id] = secret
        }

        let serverCredentials = exported.backup.credentials
        var duplicates: [ServerSyncPushDuplicate] = []
        var uploadConfigurations: [KeyConfiguration] = []
        for item in localCredentials {
            let configuration = item.configuration
            let secret = secretsByID[configuration.id] ?? ""
            if let existing = serverCredentials.first(where: { credential in
                credential.id != configuration.id
                    && credential.providerID == configuration.providerID
                    && credential.secret == secret
            }) {
                duplicates.append(ServerSyncPushDuplicate(
                    localID: configuration.id,
                    name: configuration.displayName,
                    providerID: configuration.providerID,
                    keySuffix: configuration.keySuffix,
                    existingServerID: existing.id,
                    existingServerName: existing.name
                ))
            } else {
                uploadConfigurations.append(configuration)
            }
        }

        let uploadCredentials: [ConfigurationBackupCredential]
        do {
            let built = try ConfigurationBackupService.makeCredentials(
                configurations: uploadConfigurations,
                secretReader: { secretsByID[$0] }
            )
            uploadCredentials = built.enumerated().map { index, credential in
                var normalized = credential
                normalized.sortOrder = index
                return normalized
            }
        } catch let error as ConfigurationBackupError {
            switch error {
            case .invalidCredential:
                throw ServerSyncError.localCredentialUnavailable
            case .unsupportedSchema, .duplicateCredentialID, .noCredentials:
                throw ServerSyncError.invalidResponse
            }
        } catch {
            throw ServerSyncError.invalidResponse
        }

        let savedServerCredentials = serverCredentials.map { credential in
            ServerSyncSavedCredential(
                id: credential.id,
                name: credential.name,
                providerID: credential.providerID.rawValue,
                credentialKind: credential.credentialKind.rawValue,
                keySuffix: credential.configuration.keySuffix
            )
        }

        let preview: ServerSyncImportPreviewResponse
        let documentData: Data
        if uploadCredentials.isEmpty {
            // 服务端会以 no_credentials 拒绝空凭证文档：
            // 全部本地凭证都在重复预检中剔除时，直接返回本地预览，不发起 import。
            documentData = Data()
            preview = ServerSyncImportPreviewResponse(
                dryRun: true,
                mode: ServerSyncMode.merge.rawValue
            )
        } else {
            do {
                documentData = try ServerSyncPushDocument.data(
                    settings: exported.rawSettings,
                    credentials: uploadCredentials,
                    exportedAt: Date()
                )
            } catch {
                throw ServerSyncError.invalidResponse
            }
            if documentData.count > Self.defaultExportSizeLimit {
                throw ServerSyncError.backupTooLarge
            }
            preview = try await postImport(
                address: address,
                sessionCookie: sessionCookie,
                documentData: documentData,
                dryRun: true,
                mode: .merge
            )
        }

        return ServerSyncPushPreparation(
            address: address,
            serverCredentials: savedServerCredentials,
            duplicates: duplicates,
            uploadCredentialIDs: uploadCredentials.map(\.id),
            serverPreview: preview,
            uploadDocumentData: documentData,
            sessionCookie: sessionCookie
        )
    }

    func applyPush(
        _ preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode
    ) async throws -> ServerSyncImportPreviewResponse {
        guard !preparation.uploadCredentialIDs.isEmpty else {
            throw ServerSyncError.pushRejected
        }
        return try await postImport(
            address: preparation.address,
            sessionCookie: preparation.sessionCookie,
            documentData: preparation.uploadDocumentData,
            dryRun: false,
            mode: mode
        )
    }

    private func postImport(
        address: ServerSyncAddress,
        sessionCookie: String,
        documentData: Data,
        dryRun: Bool,
        mode: ServerSyncMode
    ) async throws -> ServerSyncImportPreviewResponse {
        guard let url = endpointURL(
            baseURL: address.url,
            path: "api/v1/backup/import",
            queryItems: [
                URLQueryItem(name: "dryRun", value: dryRun ? "true" : "false"),
                URLQueryItem(name: "mode", value: mode.rawValue)
            ]
        ) else {
            throw ServerSyncError.invalidAddress
        }

        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.timeoutInterval = 60
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("mytoken_session=\(sessionCookie)", forHTTPHeaderField: "Cookie")
        request.httpBody = documentData

        let response = try await send(request, maxResponseBytes: exportSizeLimit)

        switch response.statusCode {
        case 200..<300:
            break
        case 401, 403:
            throw ServerSyncError.sessionExpired
        case 404:
            throw ServerSyncError.unsupportedServer
        case 413:
            throw ServerSyncError.backupTooLarge
        case 400:
            throw Self.mapImportBadRequest(response)
        default:
            throw ServerSyncError.serverError(statusCode: response.statusCode)
        }

        let preview: ServerSyncImportPreviewResponse
        do {
            preview = try JSONDecoder().decode(ServerSyncImportPreviewResponse.self, from: response.body)
        } catch {
            throw ServerSyncError.invalidResponse
        }
        guard preview.dryRun == dryRun, preview.mode == mode.rawValue else {
            throw ServerSyncError.invalidResponse
        }
        return preview
    }

    /// 只读取错误码与固定错误短语用于分类，不把服务端消息放进用户可见文案。
    private static func mapImportBadRequest(_ response: ServerSyncHTTPResponse) -> ServerSyncError {
        struct Payload: Decodable {
            let code: String?
            let message: String?
        }
        struct Envelope: Decodable {
            let error: Payload?
        }
        let payload = (try? JSONDecoder().decode(Envelope.self, from: response.body))?.error
        switch payload?.code {
        case "unsupported_schema", "invalid_settings":
            return .unsupportedServer
        case "backup_too_large":
            return .backupTooLarge
        case "invalid_credential":
            let message = payload?.message?.lowercased() ?? ""
            if message.contains("unsupported providerid") || message.contains("unsupported credentialkind") {
                return .unsupportedServer
            }
            return .pushRejected
        default:
            return .pushRejected
        }
    }
}
