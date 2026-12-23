import CryptoKit
import Foundation
import XCTest
@testable import RoutinUsage

final class GitHubUpdateServiceTests: XCTestCase {
    func testRelease列表只选择macOS版本() async throws {
        let body = """
        [
          {"tag_name":"android-v9.0.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/android-v9.0.0","assets":[{"name":"MyToken-9.0.0-android.apk","browser_download_url":"https://example.com/app.apk"}]},
          {"tag_name":"macos-v5.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/macos-v5.2.0","assets":[{"name":"MyToken-5.2.0-arm64.dmg","browser_download_url":"https://example.com/app.dmg"}],"body":"macOS 更新"}
        ]
        """
        let stub = URLProtocolStub.makeSession { request in
            let response = try XCTUnwrap(
                HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(body.utf8))
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.1.0")

        let update = try await service.checkForUpdate()

        XCTAssertEqual(update?.version, "5.2.0")
        XCTAssertEqual(update?.notes, "macOS 更新")
        XCTAssertEqual(update?.downloadURL.absoluteString, "https://example.com/app.dmg")
    }

    func test发现较新Release并选择DMG资源() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let response = try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil))
            return (response, Data(#"{"tag_name":"v1.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v1.2.0","published_at":"2026-09-03T12:30:00Z","body":"修复问题","assets":[{"name":"MyToken.dmg","browser_download_url":"https://example.com/MyToken.dmg"}]}"#.utf8))
        }
        let logger = UpdateLogWriter()
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "1.1.9",
            logWriter: logger
        )

        let update = try await service.checkForUpdate()

        XCTAssertEqual(stub.registration.lastRequest?.url, GitHubUpdateService.releasesURL)
        XCTAssertEqual(update?.version, "1.2.0")
        XCTAssertEqual(update?.downloadURL.absoluteString, "https://example.com/MyToken.dmg")
        XCTAssertEqual(
            update?.publishedAt,
            Date(timeIntervalSince1970: 1_788_438_600)
        )
        let events = await logger.events
        XCTAssertTrue(events.contains { $0 == "update_check_succeeded" })
    }

    func test相同或更旧Release不提示更新() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let response = try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil))
            return (response, Data(#"{"tag_name":"v1.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v1.2.0","assets":[{"name":"MyToken.dmg","browser_download_url":"https://example.com/MyToken.dmg"}]}"#.utf8))
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "1.2.0")

        let update = try await service.checkForUpdate()
        XCTAssertNil(update)
    }

    func test主版本Tag发布也能被检测到() async throws {
        // 真实发布形态：主 CI 发 v 前缀 tag（带 DMG），平台发布走 macos-v / android-v。
        let body = """
        [
          {"tag_name":"v5.1.14","html_url":"https://github.com/dick86114/MyToken/releases/tag/v5.1.14","assets":[{"name":"MyToken-5.1.14-arm64.dmg","browser_download_url":"https://github.com/dick86114/MyToken/releases/download/v5.1.14/MyToken-5.1.14-arm64.dmg"}],"body":"5.1.14"},
          {"tag_name":"android-v5.1.14","assets":[{"name":"MyToken-5.1.14-android.apk","browser_download_url":"https://github.com/dick86114/MyToken/releases/download/android-v5.1.14/MyToken-5.1.14-android.apk"}]},
          {"tag_name":"macos-v5.1.9","assets":[{"name":"MyToken-5.1.9-arm64.dmg","browser_download_url":"https://github.com/dick86114/MyToken/releases/download/macos-v5.1.9/MyToken-5.1.9-arm64.dmg"}]}
        ]
        """
        let stub = URLProtocolStub.makeSession { request in
            let response = try XCTUnwrap(HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil))
            return (response, Data(body.utf8))
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.1.13")

        let update = try await service.checkForUpdate()

        XCTAssertEqual(update?.version, "5.1.14")
        XCTAssertEqual(
            update?.downloadURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/download/v5.1.14/MyToken-5.1.14-arm64.dmg"
        )
    }

    func testGitHubAPI限流时回退到AtomFeed() async throws {
        let atom = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>tag:github.com,2008:Repository/1/v5.0.0</id>
            <updated>2026-09-03T13:38:39Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/v5.0.0" />
            <title>MyToken v5.0.0</title>
            <content type="html">&lt;p&gt;更换品牌名&lt;/p&gt;</content>
          </entry>
          <entry>
            <id>tag:github.com,2008:Repository/1/v3.0.0</id>
            <updated>2026-08-12T05:38:50Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/v3.0.0" />
            <title>MyToken v3.0.0</title>
            <content type="html">&lt;ol&gt;&lt;li&gt;旧版本日志&lt;/li&gt;&lt;/ol&gt;</content>
          </entry>
        </feed>
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)
                )
                return (response, Data(#"{"message":"API rate limit exceeded"}"#.utf8))
            }
            if url == GitHubUpdateService.releasesAtomURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
                )
                return (response, Data(atom.utf8))
            }
            XCTAssertEqual(request.httpMethod, "HEAD")
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data())
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "1.2.0")

        let update = try await service.checkForUpdate()

        XCTAssertEqual(update?.version, "5.0.0")
        XCTAssertEqual(
            update?.publishedAt,
            Date(timeIntervalSince1970: 1_788_442_719)
        )
        XCTAssertEqual(
            update?.downloadURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/download/v5.0.0/MyToken-5.0.0-arm64.dmg"
        )
        XCTAssertEqual(update?.notes, "<p>更换品牌名</p>")
        XCTAssertFalse(update?.notes.contains("旧版本日志") == true)
    }

    func test网络失败时保留底层原因() async throws {
        struct NetworkUnavailable: Error {}
        let stub = URLProtocolStub.makeSession { _ in
            throw NetworkUnavailable()
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.1.0")

        do {
            _ = try await service.checkForUpdate()
            XCTFail("网络失败时检测更新应当抛出错误")
        } catch let error as UpdateServiceError {
            guard case let .unavailable(reason) = error else {
                return XCTFail("网络失败应映射为 unavailable，实际为 \(error)")
            }
            XCTAssertTrue(reason.hasPrefix("Atom Feed 网络请求失败："))
            XCTAssertTrue(reason.contains("NetworkUnavailable"))
        }
    }

    /// 手动检测失败要能看懂：断网、超时、TLS 拦截必须区分开。
    func test网络错误映射为可读原因() {
        XCTAssertEqual(
            GitHubUpdateService.errorReason(for: URLError(.notConnectedToInternet)),
            "当前无网络连接"
        )
        XCTAssertEqual(
            GitHubUpdateService.errorReason(for: URLError(.timedOut)),
            "网络请求超时"
        )
        XCTAssertEqual(
            GitHubUpdateService.errorReason(for: URLError(.secureConnectionFailed)),
            "TLS 安全连接失败（可能是网络代理或证书问题）"
        )
        XCTAssertEqual(
            GitHubUpdateService.errorReason(for: URLError(.cannotFindHost)),
            "无法解析 GitHub 域名（DNS 异常）"
        )
    }

    func test限流原因说明可重试而不是只报状态码() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(#"{"message":"API rate limit exceeded"}"#.utf8))
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.6.4")

        do {
            _ = try await service.checkForUpdate()
            XCTFail("限流时检测更新应当抛出错误")
        } catch let error as UpdateServiceError {
            guard case let .unavailable(reason) = error else {
                return XCTFail("限流应映射为 unavailable，实际为 \(error)")
            }
            XCTAssertTrue(reason.contains("限流"))
            XCTAssertTrue(reason.contains("HTTP 403"))
            XCTAssertTrue(reason.contains("稍后重试"))
        }
    }

    func testAtom回退在版本化安装包缺失时使用旧固定文件名() async throws {
        let atom = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>tag:github.com,2008:Repository/1/v5.0.0</id>
            <updated>2026-09-03T13:38:39Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/v5.0.0" />
            <title>MyToken v5.0.0</title>
          </entry>
        </feed>
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)
                )
                return (response, Data())
            }
            if url == GitHubUpdateService.releasesAtomURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
                )
                return (response, Data(atom.utf8))
            }
            XCTAssertEqual(request.httpMethod, "HEAD")
            // 只放行旧版固定文件名，验证版本化文件名缺失时逐级回退。
            let statusCode = url.lastPathComponent == "MyToken.dmg" ? 200 : 404
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: statusCode, httpVersion: nil, headerFields: nil)
            )
            return (response, Data())
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "1.2.0")

        let update = try await service.checkForUpdate()

        XCTAssertEqual(
            update?.downloadURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/download/v5.0.0/MyToken.dmg"
        )
    }

    /// 只发了 Android 包的主版本（无 DMG）不能算作 macOS 更新，更不能报失败。
    func testAtom回退跳过没有安装包的更新版本() async throws {
        let atom = Self.atomFeed(
            versions: ["5.6.5", "5.6.4"],
        )
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            return try Self.stubbedReleaseResponse(url: url, atom: atom) { assetURL in
                // 仅 v5.6.4 提供 DMG，v5.6.5 只有 Android 包。
                assetURL.path.contains("/v5.6.4/") ? 200 : 404
            }
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.6.4")

        let update = try await service.checkForUpdate()

        XCTAssertNil(update, "较新版本没有可安装的 DMG 时应回退为“已是最新”，而不是失败")
    }

    func testAtom回退继续向下寻找可安装的版本() async throws {
        let atom = Self.atomFeed(
            versions: ["5.6.5", "5.6.4"],
        )
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            return try Self.stubbedReleaseResponse(url: url, atom: atom) { assetURL in
                assetURL.path.contains("/v5.6.4/") ? 200 : 404
            }
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.6.3")

        let update = try await service.checkForUpdate()

        XCTAssertEqual(update?.version, "5.6.4")
    }

    func test下载更新逐步报告百分比并保存完整文件() async throws {
        let payload = Data(repeating: 7, count: 100)
        let stub = URLProtocolStub.makeSession { request in
            let response = try XCTUnwrap(
                HTTPURLResponse(
                    url: try XCTUnwrap(request.url),
                    statusCode: 200,
                    httpVersion: nil,
                    headerFields: ["Content-Length": "100"]
                )
            )
            return (response, payload)
        }
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "1.0.0"
        )
        let update = AppUpdate(
            version: "1.1.0",
            releaseURL: URL(string: "https://example.com/release")!,
            downloadURL: URL(string: "https://example.com/MyToken.dmg")!,
            notes: "",
            assetName: "MyToken.dmg",
            expectedSHA256: Self.sha256Hex(payload)
        )
        let progress = DownloadProgressCapture()

        let url = try await service.download(update) { value in
            await progress.append(value)
        }
        defer { try? FileManager.default.removeItem(at: url) }

        XCTAssertEqual(try Data(contentsOf: url), payload)
        let values = await progress.values
        XCTAssertTrue(values.contains { ($0 ?? 0) > 0 })
        let finalProgress = try XCTUnwrap(values.last ?? nil)
        XCTAssertEqual(finalProgress, 1, accuracy: 0.001)
    }

    func test下载更新超过大小上限时中止并清理半成品() async throws {
        let payload = Data(repeating: 9, count: 2048)
        for includesContentLength in [true, false] {
            let stub = URLProtocolStub.makeSession { request in
                let response = try XCTUnwrap(
                    HTTPURLResponse(
                        url: try XCTUnwrap(request.url),
                        statusCode: 200,
                        httpVersion: nil,
                        headerFields: includesContentLength ? ["Content-Length": "2048"] : nil
                    )
                )
                return (response, payload)
            }
            let service = GitHubUpdateService(
                session: stub.session,
                currentVersion: "1.0.0",
                maxDownloadBytes: 1024
            )
            let update = AppUpdate(
                version: "1.1.0",
                releaseURL: URL(string: "https://example.com/release")!,
                downloadURL: URL(string: "https://example.com/MyToken.dmg")!,
                notes: "",
                assetName: "MyToken.dmg",
                expectedSHA256: Self.sha256Hex(payload)
            )
            let outputURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("MyToken-\(update.version).dmg")
            try? FileManager.default.removeItem(at: outputURL)

            do {
                _ = try await service.download(update) { _ in }
                XCTFail("超过大小上限时应拒绝下载")
            } catch let error as UpdateServiceError {
                guard case let .downloadFailed(reason) = error else {
                    return XCTFail("应抛出 downloadFailed，实际为 \(error)")
                }
                XCTAssertTrue(reason.contains("上限"), reason)
            }
            XCTAssertFalse(FileManager.default.fileExists(atPath: outputURL.path))
            let leftovers = try FileManager.default.contentsOfDirectory(
                at: FileManager.default.temporaryDirectory,
                includingPropertiesForKeys: nil
            ).filter { $0.lastPathComponent.hasPrefix(".MyToken-\(update.version).dmg.") }
            XCTAssertEqual(leftovers.map(\.lastPathComponent), [])
        }
    }

    func test下载更新时API的asset摘要匹配则通过校验() async throws {
        let payload = Data("trusted-dmg-bytes".utf8)
        let digest = Self.sha256Hex(payload)
        let release = """
        [{"tag_name":"v1.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v1.2.0","body":"说明","assets":[{"name":"MyToken-1.2.0-arm64.dmg","browser_download_url":"https://github.com/dick86114/MyToken/releases/download/v1.2.0/MyToken-1.2.0-arm64.dmg","digest":"sha256:\(digest)"}]}]
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            if url == GitHubUpdateService.releasesURL {
                return (response, Data(release.utf8))
            }
            return (response, payload)
        }
        let logger = UpdateLogWriter()
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "1.1.0",
            logWriter: logger
        )

        let checked = try await service.checkForUpdate()
        let update = try XCTUnwrap(checked)
        XCTAssertEqual(update.expectedSHA256, digest)
        XCTAssertEqual(update.assetName, "MyToken-1.2.0-arm64.dmg")
        XCTAssertEqual(update.releaseTag, "v1.2.0")

        let url = try await service.download(update) { _ in }
        defer { try? FileManager.default.removeItem(at: url) }

        XCTAssertEqual(try Data(contentsOf: url), payload)
        let events = await logger.events
        XCTAssertTrue(events.contains("update_verification_succeeded"))
    }

    func testGitHub官方下载返回被篡改安装包时按API摘要拒绝安装() async throws {
        let payload = Data("trusted-dmg-bytes".utf8)
        let tampered = Data("tampered-dmg-bytes".utf8)
        let digest = Self.sha256Hex(payload)
        let downloadURL = "https://github.com/dick86114/MyToken/releases/download/v1.2.0/MyToken-1.2.0-arm64.dmg"
        let release = """
        [{"tag_name":"v1.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v1.2.0","body":"说明","assets":[{"name":"MyToken-1.2.0-arm64.dmg","browser_download_url":"\(downloadURL)","digest":"sha256:\(digest)"}]}]
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            if url == GitHubUpdateService.releasesURL {
                return (response, Data(release.utf8))
            }
            if url.absoluteString == downloadURL {
                return (response, tampered)
            }
            XCTFail("不应请求未预期的地址：\(url.absoluteString)")
            return (response, Data())
        }
        let logger = UpdateLogWriter()
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "1.1.0",
            logWriter: logger
        )

        let checked = try await service.checkForUpdate()
        let update = try XCTUnwrap(checked)
        XCTAssertEqual(update.downloadURL.absoluteString, downloadURL)
        let outputURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("MyToken-\(update.version).dmg")
        try? FileManager.default.removeItem(at: outputURL)

        do {
            _ = try await service.download(update) { _ in }
            XCTFail("安装包被篡改时应拒绝下载")
        } catch let error as UpdateServiceError {
            guard case let .verificationFailed(reason) = error else {
                return XCTFail("应抛出 verificationFailed，实际为 \(error)")
            }
            XCTAssertTrue(reason.contains("SHA-256"))
            XCTAssertTrue(reason.contains("不一致"))
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: outputURL.path))
        let events = await logger.events
        XCTAssertTrue(events.contains("update_verification_failed"))
        XCTAssertFalse(events.contains("update_download_succeeded"))
    }

    func test缺少摘要与校验和清单时拒绝安装() async throws {
        let payload = Data("unverified-dmg-bytes".utf8)
        let release = """
        {"tag_name":"v1.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v1.2.0","body":"说明","assets":[{"name":"MyToken-1.2.0-arm64.dmg","browser_download_url":"https://github.com/dick86114/MyToken/releases/download/v1.2.0/MyToken-1.2.0-arm64.dmg"}]}
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            if url == GitHubUpdateService.releasesURL
                || url == GitHubUpdateService.releaseMetadataURL(tag: "v1.2.0") {
                return (response, Data(release.utf8))
            }
            return (response, payload)
        }
        let logger = UpdateLogWriter()
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "1.1.0",
            logWriter: logger
        )

        let checked = try await service.checkForUpdate()
        let update = try XCTUnwrap(checked)
        XCTAssertNil(update.expectedSHA256)
        XCTAssertNil(update.checksumAssetURL)
        XCTAssertEqual(update.releaseTag, "v1.2.0")
        let outputURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("MyToken-\(update.version).dmg")
        try? FileManager.default.removeItem(at: outputURL)

        do {
            _ = try await service.download(update) { _ in }
            XCTFail("缺少校验信息时应拒绝安装")
        } catch let error as UpdateServiceError {
            guard case let .verificationFailed(reason) = error else {
                return XCTFail("应抛出 verificationFailed，实际为 \(error)")
            }
            XCTAssertTrue(reason.contains("无法获取更新包校验信息"))
            XCTAssertTrue(reason.contains("SHA256SUMS.txt"))
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: outputURL.path))
        let events = await logger.events
        XCTAssertTrue(events.contains("update_verification_failed"))
    }

    func testasset无摘要时回退读取GitHub官方SHA256SUMS校验和() async throws {
        let payload = Data("trusted-dmg-bytes".utf8)
        let digest = Self.sha256Hex(payload)
        let downloadURL = URL(
            string: "https://github.com/dick86114/MyToken/releases/download/v1.2.0/MyToken-1.2.0-arm64.dmg"
        )!
        let release = """
        [{"tag_name":"v1.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v1.2.0","body":"说明","assets":[{"name":"MyToken-1.2.0-arm64.dmg","browser_download_url":"\(downloadURL.absoluteString)"},{"name":"SHA256SUMS.txt","browser_download_url":"https://github.com/dick86114/MyToken/releases/download/v1.2.0/SHA256SUMS.txt"}]}]
        """
        let checksumURL = URL(string: "https://github.com/dick86114/MyToken/releases/download/v1.2.0/SHA256SUMS.txt")!
        let manifest = "\(digest)  MyToken.dmg\n\(digest)  MyToken-1.2.0-arm64.dmg\n"
        let recorder = UpdateRequestRecorder()
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            recorder.append(url)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            if url == GitHubUpdateService.releasesURL {
                return (response, Data(release.utf8))
            }
            if url == checksumURL {
                XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
                return (response, Data(manifest.utf8))
            }
            if url == downloadURL {
                return (response, payload)
            }
            XCTFail("不应请求未预期的地址：\(url.absoluteString)")
            return (response, Data())
        }
        let logger = UpdateLogWriter()
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "1.1.0",
            logWriter: logger
        )

        let checked = try await service.checkForUpdate()
        let update = try XCTUnwrap(checked)
        XCTAssertNil(update.expectedSHA256)
        XCTAssertEqual(update.checksumAssetURL, checksumURL)
        XCTAssertEqual(update.downloadURL, downloadURL)

        let url = try await service.download(update) { _ in }
        defer { try? FileManager.default.removeItem(at: url) }

        XCTAssertEqual(try Data(contentsOf: url), payload)
        let recorded = recorder.urls
        XCTAssertTrue(recorded.contains(downloadURL))
        XCTAssertTrue(recorded.contains(checksumURL))
        XCTAssertTrue(recorded.allSatisfy {
            let host = $0.host ?? ""
            return $0.scheme == "https" && (host == "github.com" || host == "api.github.com")
        }, "所有请求都应直连 GitHub 官方域名：\(recorded)")
        let events = await logger.events
        XCTAssertTrue(events.contains("update_verification_succeeded"))
    }

    func testAtom回退路径下载时向GitHubAPI回查摘要校验() async throws {
        let payload = Data("atom-dmg-bytes".utf8)
        let digest = Self.sha256Hex(payload)
        let atom = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>tag:github.com,2008:Repository/1/v5.0.0</id>
            <updated>2026-09-03T13:38:39Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/v5.0.0" />
            <title>MyToken v5.0.0</title>
            <content type="html">说明</content>
          </entry>
        </feed>
        """
        let metadataURL = GitHubUpdateService.releaseMetadataURL(tag: "v5.0.0")
        let metadata = """
        {"tag_name":"v5.0.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v5.0.0","body":"说明","assets":[{"name":"MyToken-5.0.0-arm64.dmg","browser_download_url":"https://github.com/dick86114/MyToken/releases/download/v5.0.0/MyToken-5.0.0-arm64.dmg","digest":"sha256:\(digest)"}]}
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)
                )
                return (response, Data())
            }
            if url == GitHubUpdateService.releasesAtomURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
                )
                return (response, Data(atom.utf8))
            }
            if url == metadataURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
                )
                return (response, Data(metadata.utf8))
            }
            if url.path.contains("/releases/download/") {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
                )
                if request.httpMethod == "HEAD" {
                    return (response, Data())
                }
                return (response, payload)
            }
            XCTFail("不应请求未预期的地址：\(url.absoluteString)")
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)
            )
            return (response, Data())
        }
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "4.9.0"
        )

        let checked = try await service.checkForUpdate()
        let update = try XCTUnwrap(checked)
        XCTAssertEqual(update.version, "5.0.0")
        XCTAssertNil(update.expectedSHA256)
        XCTAssertEqual(update.assetName, "MyToken-5.0.0-arm64.dmg")

        let url = try await service.download(update) { _ in }
        defer { try? FileManager.default.removeItem(at: url) }

        XCTAssertEqual(try Data(contentsOf: url), payload)
    }

    func test缺少摘要时API回查失败也拒绝安装() async throws {
        let payload = Data("unverified-dmg-bytes".utf8)
        let release = """
        [{"tag_name":"v1.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v1.2.0","body":"说明","assets":[{"name":"MyToken-1.2.0-arm64.dmg","browser_download_url":"https://github.com/dick86114/MyToken/releases/download/v1.2.0/MyToken-1.2.0-arm64.dmg"}]}]
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
                )
                return (response, Data(release.utf8))
            }
            if url == GitHubUpdateService.releaseMetadataURL(tag: "v1.2.0") {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)
                )
                return (response, Data())
            }
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, payload)
        }
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "1.1.0"
        )

        let checked = try await service.checkForUpdate()
        let update = try XCTUnwrap(checked)
        do {
            _ = try await service.download(update) { _ in }
            XCTFail("无法获取校验信息时应拒绝安装")
        } catch let error as UpdateServiceError {
            guard case let .verificationFailed(reason) = error else {
                return XCTFail("应抛出 verificationFailed，实际为 \(error)")
            }
            XCTAssertTrue(reason.contains("HTTP 403"))
        }
    }

    func testSHA256摘要与校验和清单解析() {
        let data = Data("abc".utf8)
        XCTAssertEqual(
            GitHubUpdateService.sha256Hex(of: data),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        )
        let upperHex = String(repeating: "A", count: 64)
        XCTAssertEqual(
            GitHubUpdateService.normalizedSHA256Digest(" sha256:\(upperHex) "),
            String(repeating: "a", count: 64)
        )
        XCTAssertNil(GitHubUpdateService.normalizedSHA256Digest("sha512:\(upperHex)"))
        XCTAssertNil(GitHubUpdateService.normalizedSHA256Digest("sha256:abcd"))
        XCTAssertNil(GitHubUpdateService.normalizedSHA256Digest("sha256:\(String(repeating: "g", count: 64))"))
        XCTAssertNil(GitHubUpdateService.normalizedSHA256Digest(nil))

        let lowerHex = String(repeating: "b", count: 64)
        let manifest = GitHubUpdateService.parseChecksumManifest("""
        # 校验和清单
        \(lowerHex)  MyToken.dmg
        \(upperHex) *./MyToken-1.2.0-arm64.dmg
        不是有效行
        """)
        XCTAssertEqual(manifest["MyToken.dmg"], lowerHex)
        XCTAssertEqual(manifest["MyToken-1.2.0-arm64.dmg"], String(repeating: "a", count: 64))
        XCTAssertEqual(manifest.count, 2)
    }

    func test旧updateMirrorBase偏好存在时仍使用GitHub官方直连地址() async throws {
        let legacyDefaults = UserDefaults.standard
        let originalMirror = legacyDefaults.object(forKey: "updateMirrorBase")
        let originalChannel = legacyDefaults.object(forKey: "updateChannel")
        let originalCDNBase = legacyDefaults.object(forKey: "updateCDNBase")
        legacyDefaults.set("https://ghfast.top", forKey: "updateMirrorBase")
        legacyDefaults.set("cdn", forKey: "updateChannel")
        legacyDefaults.set("https://ghfast.top", forKey: "updateCDNBase")
        defer {
            legacyDefaults.set(originalMirror, forKey: "updateMirrorBase")
            legacyDefaults.set(originalChannel, forKey: "updateChannel")
            legacyDefaults.set(originalCDNBase, forKey: "updateCDNBase")
        }

        let downloadURL = "https://github.com/dick86114/MyToken/releases/download/macos-v5.2.0/MyToken-5.2.0-arm64.dmg"
        let body = """
        [{"tag_name":"macos-v5.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/macos-v5.2.0","assets":[{"name":"MyToken-5.2.0-arm64.dmg","browser_download_url":"\(downloadURL)"}],"body":""}]
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let host = url.host ?? ""
            XCTAssertEqual(url.scheme, "https", "不应请求非 HTTPS 地址：\(url)")
            XCTAssertTrue(
                host == "api.github.com" || host == "github.com",
                "旧镜像配置不应改写请求地址：\(url)"
            )
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(body.utf8))
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.1.0")

        let update = try await service.checkForUpdate()
        let history = try await service.fetchReleaseHistory()

        XCTAssertEqual(update?.downloadURL.absoluteString, downloadURL)
        XCTAssertEqual(
            update?.releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/macos-v5.2.0"
        )
        XCTAssertEqual(
            history.first?.releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/macos-v5.2.0"
        )
    }

    func test更新检查与历史请求全部直连GitHub官方域名() async throws {
        let downloadURL = "https://github.com/dick86114/MyToken/releases/download/macos-v5.2.0/MyToken-5.2.0-arm64.dmg"
        let body = """
        [
          {"tag_name":"v5.3.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v5.3.0","assets":[{"name":"MyToken-5.3.0-arm64.dmg","browser_download_url":"https://github.com/dick86114/MyToken/releases/download/v5.3.0/MyToken-5.3.0-arm64.dmg"}],"body":"当前版本"},
          {"tag_name":"macos-v5.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/macos-v5.2.0","assets":[{"name":"MyToken-5.2.0-arm64.dmg","browser_download_url":"\(downloadURL)"}],"body":"旧版本"}
        ]
        """
        let recorder = UpdateRequestRecorder()
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            recorder.append(url)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(body.utf8))
        }
        let logger = UpdateLogWriter()
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "5.1.0",
            logWriter: logger
        )

        let update = try await service.checkForUpdate()
        let history = try await service.fetchReleaseHistory()

        XCTAssertEqual(update?.version, "5.3.0")
        XCTAssertTrue(update?.downloadURL.absoluteString.hasPrefix("https://github.com/") == true)
        XCTAssertTrue(update?.releaseURL.absoluteString.hasPrefix("https://github.com/") == true)
        XCTAssertEqual(history.map(\.version), ["5.3.0", "5.2.0"])
        XCTAssertTrue(history.allSatisfy {
            $0.releaseURL.absoluteString.hasPrefix("https://github.com/dick86114/MyToken/releases/tag/")
        })
        let recorded = recorder.urls
        XCTAssertFalse(recorded.isEmpty)
        XCTAssertTrue(recorded.allSatisfy {
            let host = $0.host ?? ""
            return $0.scheme == "https" && (host == "api.github.com" || host == "github.com")
        }, "不应请求任何镜像或第三方主机：\(recorded)")
        let recordedDetails = await logger.details
        XCTAssertFalse(recordedDetails.contains { $0.contains("mirror") }, "日志不应再输出 mirror 字段")
        XCTAssertTrue(recordedDetails.contains { $0.contains("source=github") })
    }

    func test历史版本只保留macOS发布并按版本倒序去重() async throws {
        let body = """
        [
          {"tag_name":"android-v9.0.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/android-v9.0.0","assets":[],"body":"Android"},
          {"tag_name":"macos-v5.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/macos-v5.2.0","assets":[{"name":"MyToken-5.2.0-arm64.dmg","browser_download_url":"https://example.com/MyToken-5.2.0.dmg"}],"body":"旧版本","published_at":"2026-08-01T10:00:00Z"},
          {"tag_name":"v5.4.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v5.4.0","assets":[{"name":"MyToken-5.4.0-arm64.dmg","browser_download_url":"https://example.com/MyToken-5.4.0.dmg"}],"body":"主发布"},
          {"tag_name":"macos-v5.3.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/macos-v5.3.0","assets":[{"name":"MyToken-5.3.0-arm64.dmg","browser_download_url":"https://example.com/MyToken-5.3.0.dmg"}],"body":"中间版本"}
        ]
        """
        let stub = URLProtocolStub.makeSession { request in
            let response = try XCTUnwrap(
                HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(body.utf8))
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.4.0")

        let releases = try await service.fetchReleaseHistory()

        XCTAssertEqual(releases.map(\.version), ["5.4.0", "5.3.0", "5.2.0"])
        XCTAssertEqual(releases.first?.notes, "主发布")
        XCTAssertEqual(releases.last?.publishedAt, Date(timeIntervalSince1970: 1_785_578_400))
        XCTAssertFalse(releases.contains { $0.notes == "Android" })
    }

    func test更新历史跳过只有Android包的主发布版本() async throws {
        // 主发布 vX 双端共用：Android 先发时同一 tag 只有 APK、没有 DMG，
        // 这类版本不能出现在 macOS 历史里（线上例子：v5.6.1、v5.5.3）。
        let body = """
        [
          {"tag_name":"android-v5.6.2","html_url":"https://github.com/dick86114/MyToken/releases/tag/android-v5.6.2","assets":[{"name":"MyToken-5.6.2-android.apk","browser_download_url":"https://example.com/app.apk"}],"body":"Android 兼容发布"},
          {"tag_name":"v5.6.1","html_url":"https://github.com/dick86114/MyToken/releases/tag/v5.6.1","assets":[{"name":"MyToken-5.6.1-android.apk","browser_download_url":"https://example.com/app.apk"}],"body":"仅 Android 的说明"},
          {"tag_name":"v5.6.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v5.6.0","assets":[{"name":"MyToken-5.6.0-arm64.dmg","browser_download_url":"https://example.com/app.dmg"}],"body":"macOS 说明"}
        ]
        """
        let stub = URLProtocolStub.makeSession { request in
            let response = try XCTUnwrap(
                HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(body.utf8))
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.6.0")

        let releases = try await service.fetchReleaseHistory()

        XCTAssertEqual(releases.map(\.version), ["5.6.0"])
        XCTAssertFalse(releases.contains { $0.notes == "仅 Android 的说明" })
    }

    func test协议调用使用真实历史实现() async throws {
        let body = """
        [{"tag_name":"macos-v5.2.1","html_url":"https://github.com/dick86114/MyToken/releases/tag/macos-v5.2.1","assets":[{"name":"MyToken-5.2.1-arm64.dmg","browser_download_url":"https://example.com/MyToken-5.2.1.dmg"}],"body":"当前版本"}]
        """
        let stub = URLProtocolStub.makeSession { request in
            let response = try XCTUnwrap(
                HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(body.utf8))
        }
        let service: any UpdateChecking = GitHubUpdateService(
            session: stub.session,
            currentVersion: "5.2.1"
        )

        let releases = try await service.fetchReleaseHistory()

        XCTAssertEqual(releases.map(\.version), ["5.2.1"])
        XCTAssertEqual(releases.first?.notes, "当前版本")
    }

    func testAPI限流时HTML分页补齐完整历史() async throws {
        let firstPage = """
        <html>
          <section id="release-v5.2.1">
            <a href="/dick86114/MyToken/releases/tag/v5.2.1">MyToken v5.2.1</a>
            <div data-test-selector="body-content" class="markdown-body"><p>当前版本</p></div>
            <relative-time datetime="2026-09-11T04:37:54Z"></relative-time>
          </section>
          <section id="release-macos-v5.2.1">
            <a href="/dick86114/MyToken/releases/tag/macos-v5.2.1">MyToken macOS v5.2.1</a>
            <div data-test-selector="body-content" class="markdown-body"><p>当前版本 macOS</p></div>
            <relative-time datetime="2026-09-11T04:37:48Z"></relative-time>
          </section>
          <a rel="next" href="/dick86114/MyToken/releases?page=2">Next</a>
        </html>
        """
        let secondPage = """
        <html>
          <section id="release-v5.1.18">
            <a href="/dick86114/MyToken/releases/tag/v5.1.18">MyToken v5.1.18</a>
            <div data-test-selector="body-content" class="markdown-body"><p>更早版本</p></div>
            <relative-time datetime="2026-09-10T09:49:45Z"></relative-time>
          </section>
          <section id="release-macos-v5.1.18">
            <a href="/dick86114/MyToken/releases/tag/macos-v5.1.18">MyToken macOS v5.1.18</a>
            <div data-test-selector="body-content" class="markdown-body"><p>更早版本 macOS</p></div>
            <relative-time datetime="2026-09-10T09:49:40Z"></relative-time>
          </section>
          <section id="release-v5.1.17">
            <a href="/dick86114/MyToken/releases/tag/v5.1.17">MyToken v5.1.17</a>
            <div data-test-selector="body-content" class="markdown-body"><p>再早版本</p></div>
            <relative-time datetime="2026-09-10T01:57:54Z"></relative-time>
          </section>
        </html>
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)
                )
                return (response, Data())
            }
            let body = url.query?.contains("page=2") == true ? secondPage : firstPage
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(body.utf8))
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.2.1")

        let releases = try await service.fetchReleaseHistory()

        XCTAssertEqual(releases.map(\.version), ["5.2.1", "5.1.18", "5.1.17"])
        XCTAssertEqual(releases.first?.notes, "<p>当前版本</p>")
        XCTAssertEqual(releases.last?.notes, "<p>再早版本</p>")
    }

    func test历史版本在API限流时回退到AtomFeed() async throws {
        let atom = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>tag:github.com,2008:Repository/1/macos-v5.4.0</id>
            <updated>2026-09-09T12:00:00Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/macos-v5.4.0" />
            <title>MyToken v5.4.0</title>
            <content type="html">&lt;p&gt;当前版本&lt;/p&gt;</content>
          </entry>
          <entry>
            <id>tag:github.com,2008:Repository/1/macos-v5.3.0</id>
            <updated>2026-08-01T10:00:00Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/macos-v5.3.0" />
            <title>MyToken v5.3.0</title>
            <content type="html">&lt;p&gt;旧版本&lt;/p&gt;</content>
          </entry>
          <entry>
            <id>tag:github.com,2008:Repository/1/android-v9.0.0</id>
            <updated>2026-09-10T12:00:00Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/android-v9.0.0" />
            <title>MyToken Android v9.0.0</title>
            <content type="html">&lt;p&gt;Android&lt;/p&gt;</content>
          </entry>
        </feed>
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)
                )
                return (response, Data())
            }
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(atom.utf8))
        }
        let service = GitHubUpdateService(session: stub.session, currentVersion: "5.4.0")

        let releases = try await service.fetchReleaseHistory()

        XCTAssertEqual(releases.map(\.version), ["5.4.0", "5.3.0"])
        XCTAssertEqual(releases.first?.notes, "<p>当前版本</p>")
        XCTAssertFalse(releases.contains { $0.notes == "<p>Android</p>" })
    }

    func test更新完成标记只会被新进程消费一次() throws {
        let suiteName = "GitHubUpdateServiceTests.notice-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }
        let publishedAt = Date(timeIntervalSince1970: 1_800_000_000)
        let update = AppUpdate(
            version: "1.3.0",
            releaseURL: URL(string: "https://example.com/releases/v1.3.0")!,
            downloadURL: URL(string: "https://example.com/MyToken.dmg")!,
            notes: "## macOS\n- 修复更新提示",
            publishedAt: publishedAt
        )

        UpdateCompletionNotice.record(
            update: update,
            previousVersion: "1.2.0",
            defaults: defaults
        )

        let notice = try XCTUnwrap(UpdateCompletionNotice.consume(defaults: defaults))
        XCTAssertEqual(notice.version, "1.3.0")
        XCTAssertEqual(notice.previousVersion, "1.2.0")
        XCTAssertEqual(notice.notes, update.notes)
        XCTAssertEqual(notice.releaseURL, update.releaseURL)
        XCTAssertEqual(notice.publishedAt, publishedAt)
        XCTAssertNil(UpdateCompletionNotice.consume(defaults: defaults))
    }

    func test下载更新直连GitHub官方地址() async throws {
        let payload = Data("trusted-dmg-bytes".utf8)
        let digest = Self.sha256Hex(payload)
        let downloadURL = "https://github.com/dick86114/MyToken/releases/download/macos-v5.2.0/MyToken-5.2.0-arm64.dmg"
        let releaseURL = "https://github.com/dick86114/MyToken/releases/tag/macos-v5.2.0"
        let body = """
        [
          {"tag_name":"macos-v5.2.0","html_url":"\(releaseURL)","assets":[{"name":"MyToken-5.2.0-arm64.dmg","browser_download_url":"\(downloadURL)","digest":"sha256:\(digest)"}],"body":""}
        ]
        """
        let recorder = UpdateRequestRecorder()
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            recorder.append(url)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            if url == GitHubUpdateService.releasesURL {
                return (response, Data(body.utf8))
            }
            if url.absoluteString == downloadURL {
                return (response, payload)
            }
            XCTFail("不应请求未预期的地址：\(url.absoluteString)")
            return (response, Data())
        }
        let logger = UpdateLogWriter()
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "5.1.0",
            logWriter: logger
        )

        let checked = try await service.checkForUpdate()
        let update = try XCTUnwrap(checked)
        XCTAssertEqual(update.downloadURL.absoluteString, downloadURL)
        XCTAssertEqual(update.releaseURL.absoluteString, releaseURL)

        let url = try await service.download(update) { _ in }
        defer { try? FileManager.default.removeItem(at: url) }

        XCTAssertEqual(try Data(contentsOf: url), payload)
        let recorded = recorder.urls
        XCTAssertTrue(recorded.contains {
            $0.absoluteString == downloadURL
        })
        XCTAssertTrue(recorded.allSatisfy {
            let host = $0.host ?? ""
            return $0.scheme == "https" && (host == "api.github.com" || host == "github.com")
        }, "不应请求任何镜像或第三方主机：\(recorded)")
        let recordedDetails = await logger.details
        XCTAssertFalse(recordedDetails.contains { $0.contains("mirror") })
    }

    func testGitHubAPI请求携带用户令牌() async throws {
        let body = #"{"tag_name":"v1.2.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v1.2.0","assets":[{"name":"MyToken.dmg","browser_download_url":"https://example.com/MyToken.dmg"}]}"#
        let stub = URLProtocolStub.makeSession { request in
            XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer ghp_test-token")
            let response = try XCTUnwrap(
                HTTPURLResponse(url: try XCTUnwrap(request.url), statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(body.utf8))
        }
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "1.1.0",
            tokenProvider: { " ghp_test-token " }
        )

        let update = try await service.checkForUpdate()

        XCTAssertEqual(update?.version, "1.2.0")
    }

    func testGitHub令牌脱敏只保留首尾四位() {
        XCTAssertEqual(GitHubTokenMask.mask("ghp_1234567890abcd"), "ghp_…abcd")
        XCTAssertEqual(GitHubTokenMask.mask("short"), "•••••")
        XCTAssertNil(GitHubTokenMask.mask(nil))
    }

    func testAPI不可用时回退GitHub官方Atom检测() async throws {
        struct NetworkUnavailable: Error {}
        let atom = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>tag:github.com,2008:Repository/1/macos-v5.2.0</id>
            <updated>2026-09-08T08:48:28Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/macos-v5.2.0" />
            <title>MyToken v5.2.0</title>
            <content type="html">Atom 检测</content>
          </entry>
        </feed>
        """
        let recorder = UpdateRequestRecorder()
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            recorder.append(url)
            let host = url.host ?? ""
            XCTAssertEqual(url.scheme, "https", "不应请求非 HTTPS 地址：\(url)")
            XCTAssertTrue(
                host == "api.github.com" || host == "github.com",
                "Atom 回退也应直连 GitHub 官方域名：\(url)"
            )
            if url.host == "api.github.com" {
                throw NetworkUnavailable()
            }
            if url == GitHubUpdateService.releasesAtomURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
                )
                return (response, Data(atom.utf8))
            }
            XCTAssertEqual(request.httpMethod, "HEAD")
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data())
        }
        let service = GitHubUpdateService(
            session: stub.session,
            currentVersion: "5.1.0"
        )

        let update = try await service.checkForUpdate()

        XCTAssertEqual(update?.version, "5.2.0")
        XCTAssertEqual(
            update?.downloadURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/download/macos-v5.2.0/MyToken-5.2.0-arm64.dmg"
        )
        XCTAssertEqual(
            update?.releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/macos-v5.2.0"
        )
        XCTAssertTrue(recorder.urls.contains(GitHubUpdateService.releasesAtomURL))
        XCTAssertTrue(recorder.urls.contains {
            $0.host == "github.com" && $0.path.contains("/releases/download/")
        })
    }

    // MARK: - 测试夹具

    private static func sha256Hex(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    /// Atom Feed 是按时间倒序的：只发 Android 包的主版本同样会出现在这里。
    private static func atomFeed(versions: [String]) -> String {
        let entries = versions.map { version in
            """
              <entry>
                <id>tag:github.com,2008:Repository/1/v\(version)</id>
                <updated>2026-10-14T05:24:07Z</updated>
                <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/v\(version)" />
                <title>MyToken v\(version)</title>
                <content type="html">&lt;p&gt;版本 \(version)&lt;/p&gt;</content>
              </entry>
            """
        }.joined(separator: "\n")
        return """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
        \(entries)
        </feed>
        """
    }

    /// API 固定返回限流 403，迫使检测走 Atom 回退；安装包状态由 `assetStatus` 决定。
    private static func stubbedReleaseResponse(
        url: URL,
        atom: String,
        assetStatus: (URL) -> Int
    ) throws -> (HTTPURLResponse, Data) {
        if url == GitHubUpdateService.releasesURL {
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(#"{"message":"API rate limit exceeded"}"#.utf8))
        }
        if url == GitHubUpdateService.releasesAtomURL {
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(atom.utf8))
        }
        let response = try XCTUnwrap(
            HTTPURLResponse(
                url: url,
                statusCode: assetStatus(url),
                httpVersion: nil,
                headerFields: nil
            )
        )
        return (response, Data())
    }
}

private actor DownloadProgressCapture {
    private(set) var values: [Double?] = []

    func append(_ value: Double?) {
        values.append(value)
    }
}

private actor UpdateLogWriter: AppLogWriting {
    private(set) var events: [String] = []
    private(set) var details: [String] = []

    func log(level: AppLogLevel, event: String, details: String?) async {
        events.append(event)
        if let details {
            self.details.append(details)
        }
    }

    func recentText(maxCharacters: Int) async -> String {
        ""
    }
}

private final class UpdateRequestRecorder: @unchecked Sendable {
    private let lock = NSLock()
    private var recorded: [URL] = []

    func append(_ url: URL) {
        lock.withLock { recorded.append(url) }
    }

    var urls: [URL] {
        lock.withLock { recorded }
    }
}
