import Foundation
import XCTest
@testable import RoutinUsage

@MainActor
final class ServerSyncClientTests: XCTestCase {
    private static let baseAddress = "http://192.168.1.10:8080"
    private static let password = "Correct-Horse-Password-9"
    private static let sessionToken = "session-token-abc123"
    private static let secretMarker = "vela_ctrl_super_secret_marker"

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

    nonisolated private static func loginCookieHeaders(
        token: String = ServerSyncClientTests.sessionToken
    ) -> [String: String] {
        [
            "Set-Cookie": "mytoken_session=\(token); Path=/; HttpOnly; SameSite=Lax; Max-Age=604800"
        ]
    }

    func test登录成功后复用内存Cookie拉取导出凭证() async throws {
        let log = ServerSyncRequestLog()
        let exportedCredentials = [
            ServerSyncFixtures.credential(
                name: "主力",
                secret: "sk-main-secret",
                sortOrder: 0,
                providerID: .deepseek,
                credentialKind: .apiKey
            ),
            ServerSyncFixtures.credential(
                name: "设计",
                secret: Self.secretMarker,
                sortOrder: 1,
                isEnabled: false,
                providerID: .opendesign,
                credentialKind: .bearerAPIKey,
                metadata: ["workspaceId": "ws-123"]
            )
        ]
        let exportData = try ServerSyncFixtures.backupData(credentials: exportedCredentials)

        let (client, registration) = makeClient { request in
            log.append(request)
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200, body: Data(#"{"status":"ok"}"#.utf8))
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: Self.loginCookieHeaders(),
                    body: Data(#"{"authenticated":true,"needsSetup":false}"#.utf8)
                )
            case "/api/v1/backup/export":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    headers: ["Content-Type": "application/json"],
                    body: exportData
                )
            default:
                return ServerSyncFixtures.httpResponse(url: url, status: 404)
            }
        }
        defer { withExtendedLifetime(registration) {} }

        let backup = try await client.fetchBackup(
            from: Self.baseAddress,
            password: Self.password
        )

        XCTAssertEqual(backup.schemaVersion, ConfigurationBackupV1.schemaVersion)
        XCTAssertEqual(backup.credentials.map(\.id), exportedCredentials.map(\.id))
        XCTAssertEqual(backup.credentials.map(\.secret), ["sk-main-secret", Self.secretMarker])
        XCTAssertEqual(backup.credentials.last?.metadata["workspaceId"], "ws-123")
        XCTAssertFalse(backup.credentials.last?.isEnabled ?? true)

        XCTAssertEqual(log.paths, ["/healthz", "/api/auth/login", "/api/v1/backup/export"])

        let healthRequest = try XCTUnwrap(log.firstRequest(path: "/healthz"))
        XCTAssertEqual(healthRequest.httpMethod, "GET")
        XCTAssertNil(healthRequest.value(forHTTPHeaderField: "Cookie"))

        let loginRequest = try XCTUnwrap(log.firstRequest(path: "/api/auth/login"))
        XCTAssertEqual(loginRequest.httpMethod, "POST")
        XCTAssertEqual(loginRequest.value(forHTTPHeaderField: "Accept"), "application/json")
        XCTAssertEqual(loginRequest.value(forHTTPHeaderField: "Content-Type"), "application/json")
        XCTAssertNil(loginRequest.value(forHTTPHeaderField: "Cookie"))
        let loginBody = try XCTUnwrap(loginRequest.httpBody)
        let loginJSON = try XCTUnwrap(JSONSerialization.jsonObject(with: loginBody) as? [String: Any])
        XCTAssertEqual(loginJSON["password"] as? String, Self.password)

        let exportRequest = try XCTUnwrap(log.firstRequest(path: "/api/v1/backup/export"))
        XCTAssertEqual(exportRequest.httpMethod, "GET")
        XCTAssertEqual(
            exportRequest.value(forHTTPHeaderField: "Cookie"),
            "mytoken_session=\(Self.sessionToken)"
        )
        XCTAssertEqual(exportRequest.value(forHTTPHeaderField: "Accept"), "application/json")
        let queryItems = URLComponents(url: try XCTUnwrap(exportRequest.url), resolvingAgainstBaseURL: false)?
            .queryItems
        XCTAssertEqual(queryItems, [URLQueryItem(name: "mode", value: "full")])
    }

    func test默认会话配置禁用持久Cookie与缓存() {
        let configuration = ServerSyncClient.makeEphemeralConfiguration()

        XCTAssertNil(configuration.httpCookieStorage)
        XCTAssertFalse(configuration.httpShouldSetCookies)
        XCTAssertEqual(configuration.httpCookieAcceptPolicy, .never)
        XCTAssertNil(configuration.urlCache)
        XCTAssertEqual(configuration.requestCachePolicy, .reloadIgnoringLocalCacheData)
        XCTAssertEqual(ServerSyncClient.defaultExportSizeLimit, 10 * 1024 * 1024)
    }

    func test地址规范化仅接受HTTP或HTTPS并去除末尾斜杠() throws {
        let plainHTTP = try ServerSyncAddress.parse("  HTTP://Example.COM:80/  ")
        XCTAssertEqual(plainHTTP.canonicalString, "http://example.com")
        XCTAssertTrue(plainHTTP.isPlainHTTP)

        let secure = try ServerSyncAddress.parse("https://example.com:443/mytoken/")
        XCTAssertEqual(secure.canonicalString, "https://example.com/mytoken")
        XCTAssertFalse(secure.isPlainHTTP)

        let customPort = try ServerSyncAddress.parse("http://192.168.1.10:8080///")
        XCTAssertEqual(customPort.canonicalString, "http://192.168.1.10:8080")

        let ipv6 = try ServerSyncAddress.parse("http://[::1]:8080/")
        XCTAssertEqual(ipv6.canonicalString, "http://[::1]:8080")

        let sameCanonical = try ServerSyncAddress.parse("HTTPS://EXAMPLE.com:443/")
        XCTAssertEqual(sameCanonical.canonicalString, "https://example.com")
    }

    func test非法地址被拒绝且不发起请求() async {
        let invalidInputs = [
            "",
            "   ",
            "192.168.1.10:8080",
            "ftp://host",
            "file:///tmp/backup.json",
            "http://",
            "http://user:pass@host",
            "http://host?x=1",
            "http://host#frag",
            "http://host:99999",
            "http://host/a b",
            "http://host/a/../b"
        ]

        for input in invalidInputs {
            XCTAssertThrowsError(try ServerSyncAddress.parse(input), "应拒绝地址：\(input)") { error in
                XCTAssertEqual(error as? ServerSyncError, .invalidAddress)
            }
        }

        let log = ServerSyncRequestLog()
        let (client, registration) = makeClient { request in
            log.append(request)
            return ServerSyncFixtures.httpResponse(url: request.url!, status: 500)
        }
        defer { withExtendedLifetime(registration) {} }

        do {
            _ = try await client.fetchBackup(from: "ftp://host", password: "pw")
            XCTFail("非法地址不应发起请求")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .invalidAddress)
            XCTAssertTrue(error.localizedDescription.contains("地址"))
        } catch {
            XCTFail("意外错误：\(error)")
        }
        XCTAssertTrue(log.requests.isEmpty)
    }

    func test健康检查失败时给出无法连接() async {
        let log = ServerSyncRequestLog()
        let (client, registration) = makeClient { request in
            log.append(request)
            return ServerSyncFixtures.httpResponse(url: request.url!, status: 503)
        }
        defer { withExtendedLifetime(registration) {} }

        do {
            _ = try await client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("健康检查失败应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .unreachable)
            XCTAssertTrue(error.localizedDescription.contains("无法连接"))
        } catch {
            XCTFail("意外错误：\(error)")
        }
        XCTAssertEqual(log.paths, ["/healthz"])
    }

    func test密码错误401返回密码错误且不拉取导出() async {
        let log = ServerSyncRequestLog()
        let body = Data(#"{"error":{"code":"invalid_credentials","message":"invalid password"}}"#.utf8)
        let (client, registration) = makeClient { request in
            log.append(request)
            let url = request.url!
            if url.path == "/healthz" {
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            }
            return ServerSyncFixtures.httpResponse(url: url, status: 401, body: body)
        }
        defer { withExtendedLifetime(registration) {} }

        do {
            _ = try await client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("401 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .invalidPassword)
            let text = "\(error) \(error.localizedDescription)"
            XCTAssertTrue(text.contains("管理员密码错误"))
            XCTAssertFalse(text.contains(Self.password))
            XCTAssertFalse(text.contains("invalid password"))
        } catch {
            XCTFail("意外错误：\(error)")
        }
        XCTAssertEqual(log.paths, ["/healthz", "/api/auth/login"])
    }

    func test登录锁定429解析剩余时间() async {
        let body = Data(#"{"error":{"code":"locked","message":"too many failed login attempts"}}"#.utf8)
        let (client, registration) = makeClient { request in
            let url = request.url!
            if url.path == "/healthz" {
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            }
            return ServerSyncFixtures.httpResponse(
                url: url,
                status: 429,
                headers: ["Retry-After": "125"],
                body: body
            )
        }
        defer { withExtendedLifetime(registration) {} }

        do {
            _ = try await client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("429 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .locked(retryAfterSeconds: 125))
            let text = error.localizedDescription
            XCTAssertTrue(text.contains("锁定"))
            XCTAssertTrue(text.contains("3 分钟"))
            XCTAssertFalse(text.contains(Self.password))
        } catch {
            XCTFail("意外错误：\(error)")
        }

        let (clientWithoutHeader, registrationWithoutHeader) = makeClient { request in
            let url = request.url!
            if url.path == "/healthz" {
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            }
            return ServerSyncFixtures.httpResponse(url: url, status: 429, body: body)
        }
        defer { withExtendedLifetime(registrationWithoutHeader) {} }

        do {
            _ = try await clientWithoutHeader.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("429 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .locked(retryAfterSeconds: nil))
            XCTAssertTrue(error.localizedDescription.contains("稍后重试"))
        } catch {
            XCTFail("意外错误：\(error)")
        }
    }


    func test登录体仅在用户名非空时发送username() async throws {
        let exportData = try ServerSyncFixtures.backupData(credentials: [
            ServerSyncFixtures.credential(name: "主力", secret: "sk-secret", sortOrder: 0)
        ])
        let cases: [(input: String, expected: String?)] = [
            ("Alice", "Alice"),
            ("  Bob  ", "Bob"),
            ("", nil),
            ("   ", nil)
        ]
        for scenario in cases {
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
                default:
                    return ServerSyncFixtures.httpResponse(
                        url: url,
                        status: 200,
                        body: exportData
                    )
                }
            }
            defer { withExtendedLifetime(registration) {} }

            _ = try await client.fetchBackup(
                from: Self.baseAddress,
                username: scenario.input,
                password: Self.password
            )

            let loginRequest = try XCTUnwrap(log.firstRequest(path: "/api/auth/login"))
            let loginBody = try XCTUnwrap(loginRequest.httpBody)
            let loginJSON = try XCTUnwrap(JSONSerialization.jsonObject(with: loginBody) as? [String: Any])
            if let expected = scenario.expected {
                XCTAssertEqual(loginJSON["username"] as? String, expected, "输入：\(scenario.input)")
            } else {
                XCTAssertNil(loginJSON["username"], "用户名留空时不应发送 username 字段")
                XCTAssertFalse(loginJSON.keys.contains("username"))
            }
            XCTAssertEqual(loginJSON["password"] as? String, Self.password)
            let text = String(data: loginBody, encoding: .utf8) ?? ""
            XCTAssertFalse(text.contains("null"), "不应发送 null 占位字段")
        }
    }

    func test多账号登录错误映射用户名必填与账号禁用() async throws {
        let scenarios: [(status: Int, code: String, expected: ServerSyncError, keyword: String)] = [
            (400, "username_required", .usernameRequired, "服务端已启用多账号，请填写用户名"),
            (403, "account_disabled", .accountDisabled, "账号已被禁用"),
            (400, "invalid_request", .serverError(statusCode: 400), "HTTP 400"),
            (403, "forbidden", .serverError(statusCode: 403), "HTTP 403")
        ]
        for scenario in scenarios {
            let body = Data(#"{"error":{"code":"\#(scenario.code)","message":"error \#(Self.secretMarker)"}}"#.utf8)
            let log = ServerSyncRequestLog()
            let (client, registration) = makeClient { request in
                log.append(request)
                let url = request.url!
                if url.path == "/healthz" {
                    return ServerSyncFixtures.httpResponse(url: url, status: 200)
                }
                return ServerSyncFixtures.httpResponse(url: url, status: scenario.status, body: body)
            }
            defer { withExtendedLifetime(registration) {} }

            do {
                _ = try await client.fetchBackup(
                    from: Self.baseAddress,
                    username: "Alice",
                    password: Self.password
                )
                XCTFail("场景 \(scenario.code) 应抛错")
            } catch let error as ServerSyncError {
                XCTAssertEqual(error, scenario.expected)
                let text = error.errorDescription ?? ""
                XCTAssertTrue(text.contains(scenario.keyword), "文案应包含「\(scenario.keyword)」，实际：\(text)")
                let full = "\(error) \(error.localizedDescription) \(String(reflecting: error))"
                XCTAssertFalse(full.contains(Self.password))
                XCTAssertFalse(full.contains(Self.secretMarker))
                XCTAssertFalse(full.contains("Alice"))
            } catch {
                XCTFail("意外错误：\(error)")
            }
            XCTAssertEqual(log.paths, ["/healthz", "/api/auth/login"])
        }
    }

    func test用户名必填错误文案精确提示填写用户名() {
        XCTAssertEqual(
            ServerSyncError.usernameRequired.errorDescription,
            "服务端已启用多账号，请填写用户名"
        )
        XCTAssertTrue(
            ServerSyncError.accountDisabled.errorDescription?.contains("禁用") == true
        )
    }

    func test服务端未初始化409提示先完成初始化() async {
        let body = Data(#"{"error":{"code":"setup_required","message":"admin password has not been initialized"}}"#.utf8)
        let (client, registration) = makeClient { request in
            let url = request.url!
            if url.path == "/healthz" {
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            }
            return ServerSyncFixtures.httpResponse(url: url, status: 409, body: body)
        }
        defer { withExtendedLifetime(registration) {} }

        do {
            _ = try await client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("409 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .setupRequired)
            XCTAssertTrue(error.localizedDescription.contains("初始化"))
            XCTAssertFalse(error.localizedDescription.contains(Self.password))
        } catch {
            XCTFail("意外错误：\(error)")
        }
    }

    func test导出返回401或403提示会话失效() async {
        for status in [401, 403] {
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
                default:
                    return ServerSyncFixtures.httpResponse(url: url, status: status)
                }
            }
            defer { withExtendedLifetime(registration) {} }

            do {
                _ = try await client.fetchBackup(from: Self.baseAddress, password: Self.password)
                XCTFail("导出 \(status) 应抛错")
            } catch let error as ServerSyncError {
                XCTAssertEqual(error, .sessionExpired)
                XCTAssertTrue(error.localizedDescription.contains("会话"))
                XCTAssertFalse(error.localizedDescription.contains(Self.sessionToken))
            } catch {
                XCTFail("意外错误：\(error)")
            }
            XCTAssertEqual(log.paths, ["/healthz", "/api/auth/login", "/api/v1/backup/export"])
        }
    }

    func test导出或登录返回404提示服务端版本不支持() async {
        let (exportClient, exportRegistration) = makeClient { request in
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
            default:
                return ServerSyncFixtures.httpResponse(url: url, status: 404)
            }
        }
        defer { withExtendedLifetime(exportRegistration) {} }

        do {
            _ = try await exportClient.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("导出 404 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .unsupportedServer)
            XCTAssertTrue(error.localizedDescription.contains("版本不支持"))
        } catch {
            XCTFail("意外错误：\(error)")
        }

        let (loginClient, loginRegistration) = makeClient { request in
            let url = request.url!
            if url.path == "/healthz" {
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            }
            return ServerSyncFixtures.httpResponse(url: url, status: 404)
        }
        defer { withExtendedLifetime(loginRegistration) {} }

        do {
            _ = try await loginClient.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("登录 404 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .unsupportedServer)
        } catch {
            XCTFail("意外错误：\(error)")
        }
    }

    func test服务端错误返回状态码且不泄露响应体() async {
        let (client, registration) = makeClient { request in
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 503,
                    body: Data("login failed \(Self.secretMarker)".utf8)
                )
            default:
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            }
        }
        defer { withExtendedLifetime(registration) {} }

        do {
            _ = try await client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("登录 503 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .serverError(statusCode: 503))
            XCTAssertTrue(error.localizedDescription.contains("503"))
            let text = "\(error) \(error.localizedDescription) \(String(reflecting: error))"
            XCTAssertFalse(text.contains(Self.secretMarker))
            XCTAssertFalse(text.contains(Self.password))
        } catch {
            XCTFail("意外错误：\(error)")
        }

        let (exportClient, exportRegistration) = makeClient { request in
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
            default:
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 500,
                    body: Data("boom \(Self.secretMarker)".utf8)
                )
            }
        }
        defer { withExtendedLifetime(exportRegistration) {} }

        do {
            _ = try await exportClient.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("导出 500 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .serverError(statusCode: 500))
            let text = "\(error) \(error.localizedDescription) \(String(reflecting: error))"
            XCTAssertFalse(text.contains(Self.secretMarker))
            XCTAssertFalse(text.contains(Self.sessionToken))
        } catch {
            XCTFail("意外错误：\(error)")
        }
    }

    func test超时与连接拒绝映射为对应错误() async {
        let timeoutClient = makeClient { _ in
            throw URLError(.timedOut)
        }
        defer { withExtendedLifetime(timeoutClient.registration) {} }
        do {
            _ = try await timeoutClient.client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("超时应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .timeout)
            XCTAssertTrue(error.localizedDescription.contains("超时"))
        } catch {
            XCTFail("意外错误：\(error)")
        }

        let refusedClient = makeClient { _ in
            throw URLError(.cannotConnectToHost)
        }
        defer { withExtendedLifetime(refusedClient.registration) {} }
        do {
            _ = try await refusedClient.client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("连接被拒绝应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .connectionRefused)
            XCTAssertTrue(error.localizedDescription.contains("拒绝连接"))
            XCTAssertTrue(error.localizedDescription.contains("端口"))
        } catch {
            XCTFail("意外错误：\(error)")
        }

        let unreachableClient = makeClient { _ in
            throw URLError(.networkConnectionLost)
        }
        defer { withExtendedLifetime(unreachableClient.registration) {} }
        do {
            _ = try await unreachableClient.client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("不可达应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .unreachable)
            XCTAssertTrue(error.localizedDescription.contains("无法连接"))
        } catch {
            XCTFail("意外错误：\(error)")
        }
    }

    func test网络错误映射细化且其余保持无法连接() {
        let expectations: [(URLError.Code, ServerSyncError, String)] = [
            (.timedOut, .timeout, "超时"),
            (.appTransportSecurityRequiresSecureConnection, .blockedBySystemPolicy, "系统安全策略拦截"),
            (.cannotFindHost, .dnsFailed, "无法解析服务端域名"),
            (.cannotConnectToHost, .connectionRefused, "服务端拒绝连接"),
            (.networkConnectionLost, .unreachable, "无法连接"),
            (.notConnectedToInternet, .unreachable, "无法连接"),
            (.dnsLookupFailed, .unreachable, "无法连接"),
            (.unknown, .unreachable, "无法连接")
        ]

        for (code, expected, keyword) in expectations {
            let mapped = ServerSyncError.map(URLError(code))
            XCTAssertEqual(mapped, expected, "URLError.\(code) 应映射到 \(expected)")
            let text = mapped.errorDescription ?? ""
            XCTAssertTrue(text.contains(keyword), "\(expected) 文案应包含「\(keyword)」")
            XCTAssertFalse(text.contains(Self.password))
            XCTAssertFalse(text.contains(Self.secretMarker))
            XCTAssertFalse(text.contains(Self.baseAddress))
        }

        let blockedText = ServerSyncError.blockedBySystemPolicy.errorDescription ?? ""
        XCTAssertTrue(blockedText.contains("http://"))
        XCTAssertTrue(blockedText.contains("更新应用到最新版"))

        let dnsText = ServerSyncError.dnsFailed.errorDescription ?? ""
        XCTAssertTrue(dnsText.contains("DNS"))

        let refusedText = ServerSyncError.connectionRefused.errorDescription ?? ""
        XCTAssertTrue(refusedText.contains("端口"))
        XCTAssertTrue(refusedText.contains("服务是否已启动"))
    }

    func test底层传输错误映射在健康检查失败时抛出() async {
        let a = makeClient { _ in throw URLError(.appTransportSecurityRequiresSecureConnection) }
        defer { withExtendedLifetime(a.registration) {} }
        do {
            _ = try await a.client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("ATS 拦截应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .blockedBySystemPolicy)
        } catch {
            XCTFail("意外错误：\(error)")
        }

        let b = makeClient { _ in throw URLError(.cannotFindHost) }
        defer { withExtendedLifetime(b.registration) {} }
        do {
            _ = try await b.client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("域名解析失败应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .dnsFailed)
        } catch {
            XCTFail("意外错误：\(error)")
        }
    }

    func test登录响应缺少会话Cookie视为无效响应() async {
        let log = ServerSyncRequestLog()
        let (client, registration) = makeClient { request in
            log.append(request)
            let url = request.url!
            if url.path == "/healthz" {
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            }
            return ServerSyncFixtures.httpResponse(
                url: url,
                status: 200,
                headers: ["Set-Cookie": "other_cookie=value; Path=/"],
                body: Data(#"{"authenticated":true}"#.utf8)
            )
        }
        defer { withExtendedLifetime(registration) {} }

        do {
            _ = try await client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("缺少会话 Cookie 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .invalidResponse)
        } catch {
            XCTFail("意外错误：\(error)")
        }
        XCTAssertEqual(log.paths, ["/healthz", "/api/auth/login"])
    }

    func test导出返回非JSON或schema不符映射错误() async throws {
        let validExportData = try Self.exampleExportData()
        let (nonJSONClient, nonJSONRegistration) = makeClient { request in
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(url: url, status: 200, headers: Self.loginCookieHeaders())
            default:
                return ServerSyncFixtures.httpResponse(
                    url: url,
                    status: 200,
                    body: Data("not-json-\(Self.secretMarker)".utf8)
                )
            }
        }
        defer { withExtendedLifetime(nonJSONRegistration) {} }

        do {
            _ = try await nonJSONClient.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("非 JSON 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .invalidResponse)
            XCTAssertFalse(error.localizedDescription.contains(Self.secretMarker))
        } catch {
            XCTFail("意外错误：\(error)")
        }

        let unsupportedSchemaData = try ServerSyncFixtures.backupData(
            credentials: [
                ServerSyncFixtures.credential(name: "主力", secret: "sk-secret", sortOrder: 0)
            ],
            schemaVersion: 2
        )
        let (schemaClient, schemaRegistration) = makeClient { request in
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(url: url, status: 200, headers: Self.loginCookieHeaders())
            default:
                return ServerSyncFixtures.httpResponse(url: url, status: 200, body: unsupportedSchemaData)
            }
        }
        defer { withExtendedLifetime(schemaRegistration) {} }

        do {
            _ = try await schemaClient.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("schemaVersion 不符应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .unsupportedServer)
        } catch {
            XCTFail("意外错误：\(error)")
        }

        let malformedSchemaData = Data(#"{"schemaVersion":1,"credentials":[],"unexpected":true}"#.utf8)
        let (malformedClient, malformedRegistration) = makeClient { request in
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(url: url, status: 200, headers: Self.loginCookieHeaders())
            default:
                return ServerSyncFixtures.httpResponse(url: url, status: 200, body: malformedSchemaData)
            }
        }
        defer { withExtendedLifetime(malformedRegistration) {} }

        do {
            _ = try await malformedClient.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("schema 不符应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .invalidResponse)
        } catch {
            XCTFail("意外错误：\(error)")
        }

        let duplicateID = UUID()
        let duplicateData = try await ServerSyncFixtures.backupData(credentials: [
            ServerSyncFixtures.credential(id: duplicateID, name: "一", secret: "key-1", sortOrder: 0),
            ServerSyncFixtures.credential(id: duplicateID, name: "二", secret: "key-2", sortOrder: 1)
        ])
        let (duplicateClient, duplicateRegistration) = makeClient { request in
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(url: url, status: 200, headers: Self.loginCookieHeaders())
            default:
                return ServerSyncFixtures.httpResponse(url: url, status: 200, body: duplicateData)
            }
        }
        defer { withExtendedLifetime(duplicateRegistration) {} }

        do {
            _ = try await duplicateClient.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("重复凭证 ID 应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .invalidResponse)
        } catch {
            XCTFail("意外错误：\(error)")
        }
        XCTAssertFalse(validExportData.isEmpty)
    }

    func test导出响应超过上限时中止并抛出可读错误() async throws {
        let log = ServerSyncRequestLog()
        let oversizedBody = Data(repeating: 0x41, count: 2_048)
        let (client, registration) = makeClient(exportSizeLimit: 256) { request in
            log.append(request)
            let url = request.url!
            switch url.path {
            case "/healthz":
                return ServerSyncFixtures.httpResponse(url: url, status: 200)
            case "/api/auth/login":
                return ServerSyncFixtures.httpResponse(url: url, status: 200, headers: Self.loginCookieHeaders())
            default:
                return ServerSyncFixtures.httpResponse(url: url, status: 200, body: oversizedBody)
            }
        }
        defer { withExtendedLifetime(registration) {} }

        do {
            _ = try await client.fetchBackup(from: Self.baseAddress, password: Self.password)
            XCTFail("超限响应应抛错")
        } catch let error as ServerSyncError {
            XCTAssertEqual(error, .responseTooLarge)
            XCTAssertTrue(error.localizedDescription.contains("超过大小限制"))
            let text = "\(error) \(error.localizedDescription) \(String(reflecting: error))"
            XCTAssertFalse(text.contains(Self.password))
            XCTAssertFalse(text.contains(Self.sessionToken))
        } catch {
            XCTFail("意外错误：\(error)")
        }
        XCTAssertEqual(log.paths.last, "/api/v1/backup/export")
    }

    func test所有错误文案不包含密码与会话密钥() async throws {
        let secrets = [Self.password, Self.secretMarker, Self.sessionToken]
        let scenarios: [(loginStatus: Int, exportStatus: Int, body: Data)] = [
            (401, 200, Data("invalid \(Self.password)".utf8)),
            (500, 200, Data("login error \(Self.password) \(Self.secretMarker)".utf8)),
            (200, 500, Data("export error \(Self.secretMarker)".utf8)),
            (200, 200, Data("not json \(Self.secretMarker)".utf8))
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
                        status: scenario.loginStatus,
                        headers: scenario.loginStatus == 200 ? Self.loginCookieHeaders() : [:],
                        body: scenario.body
                    )
                default:
                    return ServerSyncFixtures.httpResponse(
                        url: url,
                        status: scenario.exportStatus,
                        body: scenario.body
                    )
                }
            }
            defer { withExtendedLifetime(registration) {} }

            do {
                _ = try await client.fetchBackup(from: Self.baseAddress, password: Self.password)
                XCTFail("场景应抛错")
            } catch {
                let text = [
                    String(describing: error),
                    String(reflecting: error),
                    error.localizedDescription
                ].joined(separator: " ")
                for secret in secrets {
                    XCTAssertFalse(text.contains(secret), "错误文案泄露了敏感内容")
                }
            }
        }
    }

    private static func exampleExportData() throws -> Data {
        try ServerSyncFixtures.backupData(credentials: [
            ServerSyncFixtures.credential(name: "主力", secret: "sk-main-secret", sortOrder: 0)
        ])
    }
}
