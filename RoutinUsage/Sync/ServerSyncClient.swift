import Foundation

/// 用户可读的服务器同步错误。所有文案均为固定中文描述，不包含密码、
/// 凭证密钥或服务端响应体内容。
enum ServerSyncError: LocalizedError, Equatable, Sendable {
    case invalidAddress
    case unreachable
    case timeout
    case invalidPassword
    case usernameRequired
    case accountDisabled
    case locked(retryAfterSeconds: Int?)
    case setupRequired
    case sessionExpired
    case unsupportedServer
    case invalidResponse
    case serverError(statusCode: Int)
    case responseTooLarge
    case blockedBySystemPolicy
    case dnsFailed
    case connectionRefused
    case backupTooLarge
    case pushRejected
    case localCredentialUnavailable

    /// 把 URLSession 的底层网络错误映射为可读的同步错误：
    /// 仅细分用户可以自查的几类，其余网络错误统一归为 `.unreachable`，
    /// 不向界面暴露底层错误描述。
    static func map(_ error: URLError) -> ServerSyncError {
        switch error.code {
        case .timedOut:
            return .timeout
        case .appTransportSecurityRequiresSecureConnection:
            return .blockedBySystemPolicy
        case .cannotFindHost:
            return .dnsFailed
        case .cannotConnectToHost:
            return .connectionRefused
        default:
            return .unreachable
        }
    }

    var errorDescription: String? {
        switch self {
        case .invalidAddress:
            return "服务端地址无效，请输入以 http:// 或 https:// 开头的地址"
        case .unreachable:
            return "无法连接服务端，请检查地址、端口和网络连接"
        case .timeout:
            return "连接服务端超时，请检查网络后重试"
        case .blockedBySystemPolicy:
            return "系统安全策略拦截了该连接；若地址为 http:// 域名请更新应用到最新版"
        case .dnsFailed:
            return "无法解析服务端域名，请检查地址拼写或本机 DNS"
        case .connectionRefused:
            return "服务端拒绝连接，请检查端口是否正确、服务是否已启动"
        case .invalidPassword:
            return "账号或管理员密码错误，请重新输入"
        case .usernameRequired:
            return "服务端已启用多账号，请填写用户名"
        case .accountDisabled:
            return "该账号已被禁用，请联系实例管理员"
        case let .locked(retryAfterSeconds):
            if let retryAfterSeconds, retryAfterSeconds > 0 {
                return "登录尝试过多，已暂时锁定，请在\(Self.durationText(retryAfterSeconds))后重试"
            }
            return "登录尝试过多，已暂时锁定，请稍后重试"
        case .setupRequired:
            return "服务端尚未初始化管理员密码，请先打开服务端网页完成初始化"
        case .sessionExpired:
            return "登录会话已失效或没有权限，请重新连接"
        case .unsupportedServer:
            return "服务端版本不支持凭证同步，请先升级 MyToken Docker 服务端"
        case .invalidResponse:
            return "服务端返回的数据无效，请确认地址指向 MyToken 服务端并已升级到最新版本"
        case let .serverError(statusCode):
            return "服务端返回错误（HTTP \(statusCode)），请稍后重试"
        case .responseTooLarge:
            return "服务端返回的数据超过大小限制，已中止同步"
        case .backupTooLarge:
            return "推送的凭证数据超过服务端 10 MB 大小限制，请减少凭证数量后重试"
        case .pushRejected:
            return "服务端拒绝了推送的凭证数据；若凭证配置有效仍被拒绝，可能是服务端版本不支持该供应商或新字段，请先升级 MyToken Docker 服务端"
        case .localCredentialUnavailable:
            return "读取本机凭证密钥失败，请重新保存凭证后再试"
        }
    }

    private static func durationText(_ seconds: Int) -> String {
        if seconds >= 60 {
            let minutes = (seconds + 59) / 60
            return "约 \(minutes) 分钟"
        }
        return "约 \(seconds) 秒"
    }
}

enum ServerSyncProgress: Equatable, Sendable {
    case checkingServer
    case signingIn
    case downloadingCredentials
    case preparingPush

    var message: String {
        switch self {
        case .checkingServer:
            return "正在连接服务端…"
        case .signingIn:
            return "正在登录服务端…"
        case .downloadingCredentials:
            return "正在拉取服务端凭证…"
        case .preparingPush:
            return "正在生成推送预览…"
        }
    }
}

/// 规范化后的服务端地址：仅允许 http/https，无 query/fragment/userinfo，
/// 去掉末尾 `/` 并对 scheme/host 做小写规范化。
struct ServerSyncAddress: Equatable, Sendable {
    let url: URL
    let canonicalString: String

    /// 明文 HTTP 地址会在 UI 中触发警告。
    var isPlainHTTP: Bool {
        url.scheme?.lowercased() == "http"
    }

    static func parse(_ raw: String) throws -> ServerSyncAddress {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard
            !trimmed.isEmpty,
            trimmed.rangeOfCharacter(from: .whitespacesAndNewlines) == nil,
            let components = URLComponents(string: trimmed),
            let scheme = components.scheme?.lowercased(),
            scheme == "http" || scheme == "https",
            let rawHost = components.host,
            !rawHost.isEmpty,
            components.user == nil,
            components.password == nil,
            components.query == nil,
            components.fragment == nil
        else {
            throw ServerSyncError.invalidAddress
        }

        if let port = components.port, !(1...65535).contains(port) {
            throw ServerSyncError.invalidAddress
        }

        var path = components.path
        while path.hasSuffix("/") {
            path.removeLast()
        }
        if !path.isEmpty {
            let segments = path.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
            guard !segments.contains("."), !segments.contains("..") else {
                throw ServerSyncError.invalidAddress
            }
        }

        var normalized = URLComponents()
        normalized.scheme = scheme
        normalized.host = rawHost.lowercased()
        let isDefaultPort = (scheme == "http" && components.port == 80)
            || (scheme == "https" && components.port == 443)
        normalized.port = isDefaultPort ? nil : components.port
        normalized.path = path
        guard let url = normalized.url else {
            throw ServerSyncError.invalidAddress
        }
        return ServerSyncAddress(url: url, canonicalString: url.absoluteString)
    }
}

struct ServerSyncHTTPResponse: Sendable {
    let statusCode: Int
    let headers: [String: String]
    let body: Data
}

enum ServerSyncTransportError: Error, Equatable, Sendable {
    case responseTooLarge
}

/// 基于 URLSession 的小型传输层：同步收集响应体并在超过上限时立即取消请求，
/// 避免异常响应占满内存。Cookie 只由调用方手动放进请求头，不经过 Cookie 存储。
final class ServerSyncHTTPTransport: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private final class PendingRequest: @unchecked Sendable {
        let maxResponseBytes: Int
        var continuation: CheckedContinuation<ServerSyncHTTPResponse, Error>?
        var response: HTTPURLResponse?
        var body = Data()
        var didExceedLimit = false

        init(maxResponseBytes: Int) {
            self.maxResponseBytes = maxResponseBytes
        }
    }

    private let lock = NSLock()
    private var pending: [Int: PendingRequest] = [:]

    func perform(
        session: URLSession,
        request: URLRequest,
        maxResponseBytes: Int
    ) async throws -> ServerSyncHTTPResponse {
        let task = session.dataTask(with: request)
        let taskIdentifier = task.taskIdentifier
        let pendingRequest = PendingRequest(maxResponseBytes: maxResponseBytes)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                pendingRequest.continuation = continuation
                lock.withLock {
                    pending[taskIdentifier] = pendingRequest
                }
                task.resume()
            }
        } onCancel: {
            task.cancel()
        }
    }

    func urlSession(
        _ session: URLSession,
        dataTask: URLSessionDataTask,
        didReceive response: URLResponse,
        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
    ) {
        lock.withLock {
            pending[dataTask.taskIdentifier]?.response = response as? HTTPURLResponse
        }
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        let exceeded: Bool = lock.withLock {
            guard let pendingRequest = pending[dataTask.taskIdentifier] else {
                return false
            }
            if pendingRequest.didExceedLimit {
                return true
            }
            if pendingRequest.body.count + data.count > pendingRequest.maxResponseBytes {
                pendingRequest.didExceedLimit = true
                return true
            }
            pendingRequest.body.append(data)
            return false
        }
        if exceeded {
            dataTask.cancel()
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        let completed: (continuation: CheckedContinuation<ServerSyncHTTPResponse, Error>?, request: PendingRequest?) = lock.withLock {
            guard let pendingRequest = pending.removeValue(forKey: task.taskIdentifier) else {
                return (nil, nil)
            }
            return (pendingRequest.continuation, pendingRequest)
        }
        guard let continuation = completed.continuation, let pendingRequest = completed.request else {
            return
        }
        if pendingRequest.didExceedLimit {
            continuation.resume(throwing: ServerSyncTransportError.responseTooLarge)
            return
        }
        if let error {
            continuation.resume(throwing: error)
            return
        }
        guard let response = pendingRequest.response else {
            continuation.resume(throwing: URLError(.badServerResponse))
            return
        }
        var headers: [String: String] = [:]
        for (key, value) in response.allHeaderFields {
            headers[String(describing: key)] = String(describing: value)
        }
        continuation.resume(returning: ServerSyncHTTPResponse(
            statusCode: response.statusCode,
            headers: headers,
            body: pendingRequest.body
        ))
    }
}

/// 供模型注入的同步拉取能力；生产环境由 `ServerSyncClient` 实现，测试可注入 stub。
protocol ServerSyncBackupFetching: Sendable {
    func fetchBackup(
        from address: ServerSyncAddress,
        username: String,
        password: String,
        progress: (@Sendable (ServerSyncProgress) async -> Void)?
    ) async throws -> ConfigurationBackupV1
}

/// MyToken Docker 服务端凭证同步客户端：healthz 探活 → 账号（可留空）+ 密码登录 →
/// 携带内存中的 mytoken_session 拉取 `backup/export?mode=full` 并解码校验。
/// 不接触 KeyRepository，也不把密码、Cookie 或导出包写入磁盘或日志。
final class ServerSyncClient: ServerSyncBackupFetching, @unchecked Sendable {
    static let defaultExportSizeLimit = 10 * 1024 * 1024
    private static let healthSizeLimit = 64 * 1024
    private static let loginSizeLimit = 128 * 1024

    let session: URLSession
    private let transport: ServerSyncHTTPTransport
    let exportSizeLimit: Int

    init(
        configuration: URLSessionConfiguration = ServerSyncClient.makeEphemeralConfiguration(),
        exportSizeLimit: Int = ServerSyncClient.defaultExportSizeLimit
    ) {
        let transport = ServerSyncHTTPTransport()
        self.transport = transport
        self.exportSizeLimit = exportSizeLimit
        self.session = URLSession(configuration: configuration, delegate: transport, delegateQueue: nil)
    }

    deinit {
        session.invalidateAndCancel()
    }

    /// 生产会话：ephemeral + 禁用 Cookie 与缓存，避免会话材料落盘。
    static func makeEphemeralConfiguration() -> URLSessionConfiguration {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.httpCookieAcceptPolicy = .never
        configuration.urlCache = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.timeoutIntervalForRequest = 15
        configuration.timeoutIntervalForResource = 30
        configuration.waitsForConnectivity = false
        return configuration
    }

    static func normalizeAddress(_ raw: String) throws -> ServerSyncAddress {
        try ServerSyncAddress.parse(raw)
    }

    func fetchBackup(
        from rawAddress: String,
        username: String = "",
        password: String,
        progress: (@Sendable (ServerSyncProgress) async -> Void)? = nil
    ) async throws -> ConfigurationBackupV1 {
        let address = try ServerSyncAddress.parse(rawAddress)
        return try await fetchBackup(
            from: address,
            username: username,
            password: password,
            progress: progress
        )
    }

    func fetchBackup(
        from address: ServerSyncAddress,
        username: String = "",
        password: String,
        progress: (@Sendable (ServerSyncProgress) async -> Void)? = nil
    ) async throws -> ConfigurationBackupV1 {
        await progress?(.checkingServer)
        try await checkHealth(address: address)
        await progress?(.signingIn)
        let sessionCookie = try await signIn(
            address: address,
            username: username,
            password: password
        )
        await progress?(.downloadingCredentials)
        return try await downloadBackup(address: address, sessionCookie: sessionCookie)
    }

    func checkHealth(address: ServerSyncAddress) async throws {
        guard let url = endpointURL(baseURL: address.url, path: "healthz") else {
            throw ServerSyncError.invalidAddress
        }
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.timeoutInterval = 10
        request.setValue("application/json", forHTTPHeaderField: "Accept")

        let response: ServerSyncHTTPResponse
        do {
            response = try await send(request, maxResponseBytes: Self.healthSizeLimit)
        } catch ServerSyncError.responseTooLarge {
            throw ServerSyncError.unreachable
        }
        guard (200..<300).contains(response.statusCode) else {
            throw ServerSyncError.unreachable
        }
    }

    func signIn(
        address: ServerSyncAddress,
        username: String = "",
        password: String
    ) async throws -> String {
        guard let url = endpointURL(baseURL: address.url, path: "api/auth/login") else {
            throw ServerSyncError.invalidAddress
        }
        struct LoginPayload: Encodable {
            let username: String
            let password: String
            private enum CodingKeys: String, CodingKey {
                case username
                case password
            }

            func encode(to encoder: Encoder) throws {
                var container = encoder.container(keyedBy: CodingKeys.self)
                if !username.isEmpty {
                    try container.encode(username, forKey: .username)
                }
                try container.encode(password, forKey: .password)
            }
        }

        let normalizedUsername = username.trimmingCharacters(in: .whitespacesAndNewlines)
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.timeoutInterval = 15
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try? JSONEncoder().encode(LoginPayload(
            username: normalizedUsername,
            password: password
        ))

        let response: ServerSyncHTTPResponse
        do {
            response = try await send(request, maxResponseBytes: Self.loginSizeLimit)
        } catch ServerSyncError.responseTooLarge {
            throw ServerSyncError.invalidResponse
        }

        switch response.statusCode {
        case 200..<300:
            guard let cookie = extractSessionCookie(from: response, url: url) else {
                throw ServerSyncError.invalidResponse
            }
            return cookie
        case 400:
            if errorCode(in: response) == "username_required" {
                throw ServerSyncError.usernameRequired
            }
            throw ServerSyncError.serverError(statusCode: 400)
        case 401:
            throw ServerSyncError.invalidPassword
        case 403:
            if errorCode(in: response) == "account_disabled" {
                throw ServerSyncError.accountDisabled
            }
            throw ServerSyncError.serverError(statusCode: 403)
        case 409:
            if errorCode(in: response) == "setup_required" {
                throw ServerSyncError.setupRequired
            }
            throw ServerSyncError.serverError(statusCode: 409)
        case 429:
            throw ServerSyncError.locked(retryAfterSeconds: retryAfterSeconds(in: response))
        case 404:
            throw ServerSyncError.unsupportedServer
        default:
            throw ServerSyncError.serverError(statusCode: response.statusCode)
        }
    }

    private func downloadBackup(
        address: ServerSyncAddress,
        sessionCookie: String
    ) async throws -> ConfigurationBackupV1 {
        try await downloadBackupDocument(address: address, sessionCookie: sessionCookie).backup
    }

    /// 拉取完整导出包，同时原样保留服务端 `settings` 的 JSON 对象，
    /// 供推送时原样回填，避免把客户端偏好或未知字段带入服务端。
    func downloadBackupDocument(
        address: ServerSyncAddress,
        sessionCookie: String
    ) async throws -> ServerSyncDownloadedBackup {
        guard let url = endpointURL(
            baseURL: address.url,
            path: "api/v1/backup/export",
            queryItems: [URLQueryItem(name: "mode", value: "full")]
        ) else {
            throw ServerSyncError.invalidAddress
        }

        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.timeoutInterval = 30
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("mytoken_session=\(sessionCookie)", forHTTPHeaderField: "Cookie")

        let response = try await send(request, maxResponseBytes: exportSizeLimit)

        switch response.statusCode {
        case 200..<300:
            break
        case 401, 403:
            throw ServerSyncError.sessionExpired
        case 404:
            throw ServerSyncError.unsupportedServer
        default:
            throw ServerSyncError.serverError(statusCode: response.statusCode)
        }

        let backup: ConfigurationBackupV1
        do {
            backup = try ConfigurationBackupService.backup(from: response.body)
        } catch let error as ConfigurationBackupError {
            switch error {
            case .unsupportedSchema:
                throw ServerSyncError.unsupportedServer
            case .duplicateCredentialID, .invalidCredential, .noCredentials:
                throw ServerSyncError.invalidResponse
            }
        } catch {
            throw ServerSyncError.invalidResponse
        }

        let rawSettings: ServerSyncRawJSONValue
        do {
            rawSettings = try ServerSyncRawJSONValue.settings(fromBackupData: response.body)
        } catch {
            throw ServerSyncError.invalidResponse
        }
        return ServerSyncDownloadedBackup(backup: backup, rawSettings: rawSettings)
    }

    func send(
        _ request: URLRequest,
        maxResponseBytes: Int
    ) async throws -> ServerSyncHTTPResponse {
        do {
            return try await transport.perform(
                session: session,
                request: request,
                maxResponseBytes: maxResponseBytes
            )
        } catch ServerSyncTransportError.responseTooLarge {
            throw ServerSyncError.responseTooLarge
        } catch is CancellationError {
            throw CancellationError()
        } catch let error as URLError {
            if error.code == .cancelled, Task.isCancelled {
                throw CancellationError()
            }
            throw ServerSyncError.map(error)
        } catch {
            throw ServerSyncError.unreachable
        }
    }

    func endpointURL(
        baseURL: URL,
        path: String,
        queryItems: [URLQueryItem]? = nil
    ) -> URL? {
        guard var components = URLComponents(url: baseURL, resolvingAgainstBaseURL: false) else {
            return nil
        }
        components.path = components.path + "/" + path
        components.queryItems = queryItems
        return components.url
    }

    private func extractSessionCookie(from response: ServerSyncHTTPResponse, url: URL) -> String? {
        var cookieHeaders = response.headers
        if let key = cookieHeaders.keys.first(where: { $0.lowercased() == "set-cookie" }),
           let value = cookieHeaders[key] {
            cookieHeaders["Set-Cookie"] = value
        }
        let cookies = HTTPCookie.cookies(withResponseHeaderFields: cookieHeaders, for: url)
        if let token = cookies.first(where: { $0.name == "mytoken_session" })?.value,
           !token.isEmpty {
            return token
        }

        // 某些代理会把多条 Set-Cookie 合并成一个头；直接扫描目标 Cookie。
        let prefix = "mytoken_session="
        for (key, value) in response.headers where key.lowercased() == "set-cookie" {
            for segment in value.split(separator: ",", omittingEmptySubsequences: true) {
                let part = segment.trimmingCharacters(in: .whitespacesAndNewlines)
                guard part.hasPrefix(prefix) else { continue }
                let remainder = part.dropFirst(prefix.count)
                let token = remainder.split(separator: ";", maxSplits: 1, omittingEmptySubsequences: true)
                    .first
                    .map(String.init) ?? ""
                if !token.isEmpty {
                    return token
                }
            }
        }
        return nil
    }

    private struct ErrorEnvelope: Decodable {
        struct Payload: Decodable {
            let code: String?
        }

        let error: Payload?
    }

    /// 只读取错误码，忽略服务端错误消息，避免响应体中的内容进入本地错误文案。
    func errorCode(in response: ServerSyncHTTPResponse) -> String? {
        try? JSONDecoder().decode(ErrorEnvelope.self, from: response.body).error?.code
    }

    private func retryAfterSeconds(in response: ServerSyncHTTPResponse) -> Int? {
        guard
            let rawValue = response.headers
                .first(where: { $0.key.lowercased() == "retry-after" })?
                .value
                .trimmingCharacters(in: .whitespacesAndNewlines),
            let seconds = Int(rawValue),
            seconds > 0
        else {
            return nil
        }
        return seconds
    }
}

/// 「记住密码」存储：默认不保存，仅在用户勾选时写入本机应用私有目录（文件权限 0600），
/// 按「规范化服务端地址 + 用户名」区分，同一地址的多个账号互不覆盖。
/// 用户名留空时沿用仅地址键，兼容升级前保存的单管理员密码。
/// 这里刻意不依赖系统钥匙串（理由同 GitHub 令牌：ad-hoc 签名更新容易触发授权弹窗）。
protocol ServerSyncPasswordStoring: Sendable {
    func readPassword(for address: ServerSyncAddress) -> String?
    func savePassword(_ password: String, for address: ServerSyncAddress) throws
    func removePassword(for address: ServerSyncAddress)
    func readPassword(for address: ServerSyncAddress, username: String) -> String?
    func savePassword(
        _ password: String,
        for address: ServerSyncAddress,
        username: String
    ) throws
    func removePassword(for address: ServerSyncAddress, username: String)
}

extension ServerSyncPasswordStoring {
    func readPassword(for address: ServerSyncAddress) -> String? {
        readPassword(for: address, username: "")
    }

    func savePassword(_ password: String, for address: ServerSyncAddress) throws {
        try savePassword(password, for: address, username: "")
    }

    func removePassword(for address: ServerSyncAddress) {
        removePassword(for: address, username: "")
    }
}

final class AppLocalServerSyncPasswordStore: ServerSyncPasswordStoring, @unchecked Sendable {
    static let defaultStorageKey = "serverSync.rememberedPasswords.v1"

    private let defaults: UserDefaults?
    private let secretFileStore: PrivateSecretFileStore?
    private let storageKey: String
    private let lock = NSLock()

    /// 旧版 UserDefaults 存储，保留给迁移与隔离测试；生产路径使用 `secretFileStore`。
    init(
        defaults: UserDefaults = .standard,
        storageKey: String = AppLocalServerSyncPasswordStore.defaultStorageKey
    ) {
        self.defaults = defaults
        self.secretFileStore = nil
        self.storageKey = storageKey
    }

    init(
        secretFileStore: PrivateSecretFileStore,
        storageKey: String = AppLocalServerSyncPasswordStore.defaultStorageKey
    ) {
        self.defaults = nil
        self.secretFileStore = secretFileStore
        self.storageKey = storageKey
    }

    private static let usernameSeparator = "\u{1F}"

    func readPassword(for address: ServerSyncAddress) -> String? {
        readPassword(for: address, username: "")
    }

    func savePassword(_ password: String, for address: ServerSyncAddress) throws {
        try savePassword(password, for: address, username: "")
    }

    func removePassword(for address: ServerSyncAddress) {
        removePassword(for: address, username: "")
    }

    func readPassword(for address: ServerSyncAddress, username: String) -> String? {
        lock.withLock {
            passwords()[entryKey(for: address, username: username)]
        }
    }

    func savePassword(
        _ password: String,
        for address: ServerSyncAddress,
        username: String
    ) throws {
        lock.withLock {
            var entries = passwords()
            let key = entryKey(for: address, username: username)
            if password.isEmpty {
                guard entries.removeValue(forKey: key) != nil else {
                    return
                }
            } else {
                entries[key] = password
            }
            persist(entries)
        }
    }

    func removePassword(for address: ServerSyncAddress, username: String) {
        lock.withLock {
            var entries = passwords()
            guard entries.removeValue(forKey: entryKey(for: address, username: username)) != nil else {
                return
            }
            persist(entries)
        }
    }

    /// 空用户名沿用旧版「仅地址」键，升级前保存的单管理员密码因此仍可读取；
    /// 用户名按服务端大小写不敏感规则归一化，避免 Admin 与 admin 重复保存。
    private func entryKey(for address: ServerSyncAddress, username: String) -> String {
        let normalized = username
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
        guard !normalized.isEmpty else {
            return address.canonicalString
        }
        return address.canonicalString + Self.usernameSeparator + normalized
    }

    private func passwords() -> [String: String] {
        let data: Data?
        if let secretFileStore {
            data = try? secretFileStore.readData(forKey: storageKey)
        } else {
            data = defaults?.data(forKey: storageKey)
        }
        guard
            let data,
            let entries = try? JSONDecoder().decode([String: String].self, from: data)
        else {
            return [:]
        }
        return entries
    }

    private func persist(_ entries: [String: String]) {
        if entries.isEmpty {
            if let secretFileStore {
                try? secretFileStore.delete(forKey: storageKey)
            } else {
                defaults?.removeObject(forKey: storageKey)
            }
            return
        }
        guard let data = try? JSONEncoder().encode(entries) else {
            return
        }
        if let secretFileStore {
            try? secretFileStore.writeData(data, forKey: storageKey)
        } else {
            defaults?.set(data, forKey: storageKey)
        }
    }
}

/// 最近一次成功连接的服务端地址与按地址记住的上次用户名（普通偏好，非密钥）：
/// 各自使用独立 defaults key，只保存规范化后的 canonicalString / 用户名，
/// 按注入的 UserDefaults 隔离。
protocol ServerSyncAddressStoring: Sendable {
    func readLastAddress() -> ServerSyncAddress?
    func saveLastAddress(_ address: ServerSyncAddress)
    func removeLastAddress()
    func readLastUsername(for address: ServerSyncAddress) -> String?
    func saveLastUsername(_ username: String, for address: ServerSyncAddress)
    func removeLastUsername(for address: ServerSyncAddress)
}

final class AppLocalServerSyncAddressStore: ServerSyncAddressStoring, @unchecked Sendable {
    static let defaultStorageKey = "serverSync.lastAddress.v1"
    static let defaultLastUsernameStorageKey = "serverSync.lastUsername.v1"

    private let defaults: UserDefaults
    private let storageKey: String
    private let usernameStorageKey: String
    private let lock = NSLock()

    init(
        defaults: UserDefaults = .standard,
        storageKey: String = AppLocalServerSyncAddressStore.defaultStorageKey,
        usernameStorageKey: String = AppLocalServerSyncAddressStore.defaultLastUsernameStorageKey
    ) {
        self.defaults = defaults
        self.storageKey = storageKey
        self.usernameStorageKey = usernameStorageKey
    }

    func readLastAddress() -> ServerSyncAddress? {
        lock.withLock {
            guard let raw = defaults.string(forKey: storageKey), !raw.isEmpty else {
                return nil
            }
            return try? ServerSyncAddress.parse(raw)
        }
    }

    func saveLastAddress(_ address: ServerSyncAddress) {
        lock.withLock {
            defaults.set(address.canonicalString, forKey: storageKey)
        }
    }

    func removeLastAddress() {
        lock.withLock {
            defaults.removeObject(forKey: storageKey)
        }
    }

    func readLastUsername(for address: ServerSyncAddress) -> String? {
        lock.withLock {
            usernames()[address.canonicalString]
        }
    }

    func saveLastUsername(_ username: String, for address: ServerSyncAddress) {
        lock.withLock {
            let trimmed = username.trimmingCharacters(in: .whitespacesAndNewlines)
            var entries = usernames()
            if trimmed.isEmpty {
                guard entries.removeValue(forKey: address.canonicalString) != nil else {
                    return
                }
            } else {
                entries[address.canonicalString] = trimmed
            }
            persistUsernames(entries)
        }
    }

    func removeLastUsername(for address: ServerSyncAddress) {
        lock.withLock {
            var entries = usernames()
            guard entries.removeValue(forKey: address.canonicalString) != nil else {
                return
            }
            persistUsernames(entries)
        }
    }

    private func usernames() -> [String: String] {
        guard
            let data = defaults.data(forKey: usernameStorageKey),
            let entries = try? JSONDecoder().decode([String: String].self, from: data)
        else {
            return [:]
        }
        return entries
    }

    private func persistUsernames(_ entries: [String: String]) {
        if entries.isEmpty {
            defaults.removeObject(forKey: usernameStorageKey)
            return
        }
        guard let data = try? JSONEncoder().encode(entries) else {
            return
        }
        defaults.set(data, forKey: usernameStorageKey)
    }
}
