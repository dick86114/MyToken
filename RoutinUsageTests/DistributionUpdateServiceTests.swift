import CryptoKit
import Foundation
import XCTest
@testable import RoutinUsage

final class DistributionUpdateServiceTests: XCTestCase {
    private static let validSHA = String(repeating: "a", count: 64)
    private static let manifestURL = URL(
        string: "https://download.ali.idickies.cc/manifests/mytoken/mac/stable/latest.json"
    )!
    private static let historyURL = URL(
        string: "https://download.ali.idickies.cc/manifests/mytoken/mac/stable/history.json"
    )!
    private static let domesticDownloadURL =
        "https://download.ali.idickies.cc/files/mytoken/mac/6.5.8/MyToken-6.5.8-arm64.dmg"

    // MARK: - Manifest 解析与校验

    func test默认分发源地址与主机符合契约() {
        XCTAssertEqual(
            DistributionUpdateService.defaultManifestURL.absoluteString,
            "https://download.ali.idickies.cc/manifests/mytoken/mac/stable/latest.json"
        )
        XCTAssertEqual(
            DistributionUpdateService.defaultHistoryURL.absoluteString,
            "https://download.ali.idickies.cc/manifests/mytoken/mac/stable/history.json"
        )
        XCTAssertEqual(DistributionManifest.allowedHost, "download.ali.idickies.cc")
        let derived = DistributionUpdateService(
            session: .shared,
            manifestURL: Self.manifestURL,
            currentVersion: "6.5.7"
        )
        XCTAssertEqual(derived.historyURL, Self.historyURL)
    }

    func test解析合法manifest并映射字段() throws {
        let json = Self.manifestJSON(
            versionCodeJSON: "0",
            extraFields: #", "mandatory": true, "minSupportedVersion": null, "unknown": {"ignored": 1}"#
        )

        let manifest = try DistributionManifest.parse(json: json)

        XCTAssertEqual(manifest.schemaVersion, 1)
        XCTAssertEqual(manifest.product, "mytoken")
        XCTAssertEqual(manifest.platform, "mac")
        XCTAssertEqual(manifest.channel, "stable")
        XCTAssertEqual(manifest.version, "6.5.8")
        XCTAssertEqual(manifest.versionCode, 0)
        XCTAssertEqual(manifest.notes, "修复更新检查")
        XCTAssertEqual(
            manifest.releasePageURL?.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.8"
        )
        XCTAssertEqual(manifest.assets.count, 1)
        XCTAssertEqual(manifest.assets[0].arch, "arm64")
        XCTAssertEqual(manifest.assets[0].filename, "MyToken-6.5.8-arm64.dmg")
        XCTAssertEqual(manifest.assets[0].url.absoluteString, Self.domesticDownloadURL)
        XCTAssertEqual(manifest.assets[0].sha256, Self.validSHA)
        XCTAssertEqual(manifest.assets[0].size, 12345678)
        XCTAssertEqual(
            manifest.publishedAt,
            ISO8601DateFormatter().date(from: "2026-12-23T12:00:00Z")
        )
    }

    func testmanifest允许缺省versionCode与releasePageURL() throws {
        let json = Self.manifestJSON(
            versionCodeJSON: nil,
            releasePageURL: nil
        )
        let manifest = try DistributionManifest.parse(json: json)
        XCTAssertNil(manifest.versionCode)
        XCTAssertNil(manifest.releasePageURL)
    }

    func test非法schemaVersion与字段被拒绝() {
        let invalidCases: [(String, String)] = [
            ("schemaVersion 2", Self.manifestJSON(schemaVersion: 2)),
            (
                "缺少 schemaVersion",
                Self.manifestJSON().replacingOccurrences(
                    of: "\"schemaVersion\": 1,",
                    with: ""
                )
            ),
            ("product 不匹配", Self.manifestJSON(product: "other")),
            ("platform 不匹配", Self.manifestJSON(platform: "android")),
            ("channel 不匹配", Self.manifestJSON(channel: "beta")),
            ("version 两段", Self.manifestJSON(version: "6.5")),
            ("version 带 v", Self.manifestJSON(version: "v6.5.8")),
            ("version 非数字", Self.manifestJSON(version: "abc")),
            ("versionCode 为负", Self.manifestJSON(versionCodeJSON: "-1")),
            ("空 assets", Self.manifestJSON(assetsJSON: "[]")),
            ("JSON 损坏", "{not json"),
            ("releasePageURL 非法", Self.manifestJSON(releasePageURL: "javascript:alert(1)")),
            ("资产架构未知", Self.manifestJSON(assetsJSON: "[\(Self.assetJSON(arch: "armv7"))]")),
            ("资产文件名带路径", Self.manifestJSON(assetsJSON: "[\(Self.assetJSON(filename: "../evil.dmg"))]"))
        ]

        for (name, json) in invalidCases {
            XCTAssertThrowsError(try DistributionManifest.parse(json: json), name) { error in
                guard case UpdateServiceError.invalidResponse = error else {
                    return XCTFail("\(name) 应抛出 invalidResponse，实际为 \(error)")
                }
            }
        }
    }

    func test安装包URL只允许HTTPS且主机为分发域名() {
        let invalidURLs = [
            "http://download.ali.idickies.cc/files/mytoken/mac/6.5.8/MyToken.dmg",
            "https://evil.example/files/mytoken/mac/6.5.8/MyToken.dmg",
            "https://download.ali.idickies.cc.evil.example/files/MyToken.dmg",
            "https://download.ali.idickies.cc:8443/files/MyToken.dmg",
            "https://user@download.ali.idickies.cc/files/MyToken.dmg",
            "file:///tmp/MyToken.dmg"
        ]
        for raw in invalidURLs {
            let json = Self.manifestJSON(assetsJSON: "[\(Self.assetJSON(url: raw))]")
            XCTAssertThrowsError(try DistributionManifest.parse(json: json), raw) { error in
                guard case UpdateServiceError.invalidResponse = error else {
                    return XCTFail("\(raw) 应抛出 invalidResponse，实际为 \(error)")
                }
            }
        }
        XCTAssertTrue(
            DistributionManifest.isTrustedDownloadURL(URL(string: Self.domesticDownloadURL)!)
        )
    }

    func testsha256必填且格式为64位hex() throws {
        let invalidHashes = ["", "abc", String(repeating: "a", count: 63), String(repeating: "a", count: 65), String(repeating: "g", count: 64)]
        for value in invalidHashes {
            let json = Self.manifestJSON(sha256: value)
            XCTAssertThrowsError(try DistributionManifest.parse(json: json), value) { error in
                guard case UpdateServiceError.invalidResponse = error else {
                    return XCTFail("非法 sha256 应抛出 invalidResponse，实际为 \(error)")
                }
            }
        }
        let missingSHA = Self.manifestJSON(includeSHA: false)
        XCTAssertThrowsError(try DistributionManifest.parse(json: missingSHA)) { error in
            guard case UpdateServiceError.invalidResponse = error else {
                return XCTFail("缺少 sha256 应抛出 invalidResponse，实际为 \(error)")
            }
        }
        // 大写 hex 接受并规范化成小写，便于与下载后摘要比较。
        let upper = String(repeating: "A", count: 64)
        let manifest = try DistributionManifest.parse(json: Self.manifestJSON(sha256: upper))
        XCTAssertEqual(manifest.assets[0].sha256, String(repeating: "a", count: 64))
    }

    func test架构选择返回arm64与x86_64资产() throws {
        let assets = """
        [
          \(Self.assetJSON(arch: "arm64", filename: "MyToken-6.5.8-arm64.dmg", url: "https://download.ali.idickies.cc/files/mytoken/mac/6.5.8/MyToken-6.5.8-arm64.dmg")),
          \(Self.assetJSON(arch: "x86_64", filename: "MyToken-6.5.8-x86_64.dmg", url: "https://download.ali.idickies.cc/files/mytoken/mac/6.5.8/MyToken-6.5.8-x86_64.dmg"))
        ]
        """
        let manifest = try DistributionManifest.parse(json: Self.manifestJSON(assetsJSON: assets))

        XCTAssertEqual(manifest.asset(forArchitecture: "arm64")?.filename, "MyToken-6.5.8-arm64.dmg")
        XCTAssertEqual(manifest.asset(forArchitecture: "X86_64")?.filename, "MyToken-6.5.8-x86_64.dmg")
        XCTAssertNil(manifest.asset(forArchitecture: "riscv64"))
    }

    func test版本比较semver与预发布() {
        XCTAssertEqual(UpdateVersionComparator.compare("6.5.9", "6.5.8"), .orderedDescending)
        XCTAssertEqual(UpdateVersionComparator.compare("6.5.8", "6.5.8"), .orderedSame)
        XCTAssertEqual(UpdateVersionComparator.compare("6.5.7", "6.5.8"), .orderedAscending)
        XCTAssertEqual(UpdateVersionComparator.compare("6.10.0", "6.9.9"), .orderedDescending)
        XCTAssertEqual(UpdateVersionComparator.compare("6.5.8-beta.1", "6.5.8"), .orderedAscending)
        XCTAssertEqual(UpdateVersionComparator.compare("6.5.8", "6.5.8-beta.1"), .orderedDescending)
        XCTAssertEqual(UpdateVersionComparator.compare("6.5.8-beta.2", "6.5.8-beta.10"), .orderedAscending)
    }

    // MARK: - 国内源检测与回退

    func test更新来源偏好文案统一说明GitHub官方直连() {
        XCTAssertEqual(
            UpdateSourcePreference.domesticPreferred.detail,
            "优先使用国内分发源，失败时自动回退 GitHub 官方直连"
        )
        XCTAssertEqual(
            UpdateSourcePreference.githubPreferred.detail,
            "优先使用 GitHub 官方直连，失败时回退国内分发源"
        )
        XCTAssertEqual(
            UpdateSourcePreference.githubOnly.detail,
            "仅使用 GitHub 官方直连，不访问国内分发源"
        )
        XCTAssertEqual(
            UpdateSourcePreference.domesticPreferred.channelSummary,
            "国内源优先（失败自动回退 GitHub 官方直连）"
        )
        XCTAssertEqual(
            UpdateSourcePreference.githubPreferred.channelSummary,
            "GitHub 优先（官方直连，失败自动回退国内源）"
        )
        XCTAssertEqual(
            UpdateSourcePreference.githubOnly.channelSummary,
            "仅 GitHub（官方直连）"
        )
        for preference in UpdateSourcePreference.allCases {
            XCTAssertTrue(preference.detail.contains("GitHub 官方直连"), preference.rawValue)
            XCTAssertFalse(preference.detail.contains("镜像"), preference.rawValue)
            XCTAssertFalse(preference.channelSummary.contains("镜像"), preference.rawValue)
            XCTAssertFalse(preference.detail.contains("直连/镜像"), preference.rawValue)
            XCTAssertFalse(preference.channelSummary.contains("直连/镜像"), preference.rawValue)
        }
        XCTAssertEqual(UpdateSourcePreference.defaultValue, .domesticPreferred)
        XCTAssertEqual(UpdateSourcePreference.allCases, [.domesticPreferred, .githubPreferred, .githubOnly])
    }

    func test国内源优先成功时不访问GitHub() async throws {
        let payload = """
        {"schemaVersion":1,"product":"mytoken","platform":"mac","channel":"stable","version":"6.5.8","publishedAt":"2026-12-23T12:00:00Z","notes":"修复更新检查","releasePageURL":"https://github.com/dick86114/MyToken/releases/tag/v6.5.8","assets":[{"arch":"arm64","filename":"MyToken-6.5.8-arm64.dmg","url":"\(Self.domesticDownloadURL)","sha256":"\(Self.validSHA)","size":123}]}
        """
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            XCTAssertEqual(url, Self.manifestURL)
            XCTAssertEqual(request.value(forHTTPHeaderField: "Accept"), "application/json")
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
            return (response, Data(payload.utf8))
        }
        let logger = DistributionLogWriter()
        let github = GitHubUpdateService(
            session: stub.session,
            currentVersion: "6.5.7",
            logWriter: logger
        )
        let service = PreferredUpdateService(
            github: github,
            preferenceProvider: { .domesticPreferred },
            logWriter: logger
        )

        let update = try await service.checkForUpdate()

        let resolved = try XCTUnwrap(update)
        XCTAssertEqual(resolved.version, "6.5.8")
        XCTAssertEqual(resolved.downloadURL.absoluteString, Self.domesticDownloadURL)
        XCTAssertEqual(resolved.expectedSHA256, Self.validSHA)
        XCTAssertNil(resolved.checksumAssetURL)
        XCTAssertNil(resolved.releaseTag)
        XCTAssertEqual(resolved.assetName, "MyToken-6.5.8-arm64.dmg")
        XCTAssertEqual(resolved.notes, "修复更新检查")
        XCTAssertEqual(
            resolved.releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.8"
        )
        XCTAssertEqual(resolved.publishedAt, ISO8601DateFormatter().date(from: "2026-12-23T12:00:00Z"))
        let events = await logger.events
        XCTAssertTrue(events.contains("update_check_succeeded"))
        XCTAssertFalse(events.contains("update_check_distribution_fallback"))
    }

    func testmanifest较旧或相同版本不提示更新() async throws {
        for version in ["6.5.6", "6.5.7"] {
            let payload = Self.manifestJSON(version: version)
            let stub = URLProtocolStub.makeSession { request in
                let url = try XCTUnwrap(request.url)
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                return (response, Data(payload.utf8))
            }
            let service = DistributionUpdateService(
                session: stub.session,
                currentVersion: "6.5.7",
                architectureProvider: { "arm64" }
            )
            let update = try await service.checkForUpdate()
            XCTAssertNil(update, "版本 \(version) 不应提示更新")
        }
    }

    func test国内源超时时回退GitHubAPI并记录日志() async throws {
        let githubRelease = Self.githubReleaseJSON(version: "6.5.8")
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == Self.manifestURL {
                throw URLError(.timedOut)
            }
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                return (response, Data(githubRelease.utf8))
            }
            XCTFail("不应请求未预期的地址：\(url.absoluteString)")
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil))
            return (response, Data())
        }
        let logger = DistributionLogWriter()
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7", logWriter: logger),
            preferenceProvider: { .domesticPreferred },
            logWriter: logger
        )

        let update = try await service.checkForUpdate()

        let resolved = try XCTUnwrap(update)
        XCTAssertEqual(resolved.version, "6.5.8")
        XCTAssertEqual(resolved.downloadURL.host, "github.com")
        let events = await logger.events
        XCTAssertTrue(events.contains("update_check_distribution_fallback"))
    }

    func test国内源非2xx回退GitHub() async throws {
        let githubRelease = Self.githubReleaseJSON(version: "6.5.8")
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == Self.manifestURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 503, httpVersion: nil, headerFields: nil))
                return (response, Data())
            }
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                return (response, Data(githubRelease.utf8))
            }
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil))
            return (response, Data())
        }
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7"),
            preferenceProvider: { .domesticPreferred }
        )

        let update = try await service.checkForUpdate()

        XCTAssertEqual(update?.version, "6.5.8")
        XCTAssertEqual(update?.downloadURL.host, "github.com")
    }

    func test国内源解析或字段非法时回退GitHub() async throws {
        let githubRelease = Self.githubReleaseJSON(version: "6.5.8")
        let invalidBodies = [
            "{bad json",
            Self.manifestJSON(platform: "android"),
            Self.manifestJSON(channel: "beta"),
            Self.manifestJSON(schemaVersion: 9),
            Self.manifestJSON(sha256: "not-a-sha256")
        ]
        for body in invalidBodies {
            let stub = URLProtocolStub.makeSession { request in
                let url = try XCTUnwrap(request.url)
                if url == Self.manifestURL {
                    let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                    return (response, Data(body.utf8))
                }
                if url == GitHubUpdateService.releasesURL {
                    let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                    return (response, Data(githubRelease.utf8))
                }
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil))
                return (response, Data())
            }
            let service = PreferredUpdateService(
                github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7"),
                preferenceProvider: { .domesticPreferred }
            )
            let update = try await service.checkForUpdate()
            XCTAssertEqual(update?.version, "6.5.8")
            XCTAssertEqual(update?.downloadURL.host, "github.com")
        }
    }

    func test国内源无匹配架构时回退GitHub() async throws {
        let manifest = Self.manifestJSON(assetsJSON: "[\(Self.assetJSON(arch: "x86_64"))]")
        let githubRelease = Self.githubReleaseJSON(version: "6.5.8")
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == Self.manifestURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                return (response, Data(manifest.utf8))
            }
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                return (response, Data(githubRelease.utf8))
            }
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil))
            return (response, Data())
        }
        let distribution = DistributionUpdateService(
            session: stub.session,
            currentVersion: "6.5.7",
            architectureProvider: { "arm64" }
        )
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7"),
            distribution: distribution,
            preferenceProvider: { .domesticPreferred }
        )

        let update = try await service.checkForUpdate()

        XCTAssertEqual(update?.version, "6.5.8")
        XCTAssertEqual(update?.downloadURL.host, "github.com")
    }

    func test两条通道都失败时合并展示原因() async throws {
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == Self.manifestURL {
                throw URLError(.timedOut)
            }
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil))
                return (response, Data(#"{"message":"API rate limit exceeded"}"#.utf8))
            }
            if url == GitHubUpdateService.releasesAtomURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 500, httpVersion: nil, headerFields: nil))
                return (response, Data())
            }
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil))
            return (response, Data())
        }
        let logger = DistributionLogWriter()
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7", logWriter: logger),
            preferenceProvider: { .domesticPreferred },
            logWriter: logger
        )

        do {
            _ = try await service.checkForUpdate()
            XCTFail("两条通道都失败时应抛出错误")
        } catch let error as UpdateServiceError {
            guard case let .unavailable(reason) = error else {
                return XCTFail("应映射为 unavailable，实际为 \(error)")
            }
            XCTAssertTrue(reason.contains("国内更新源失败："), reason)
            XCTAssertTrue(reason.contains("网络请求超时"), reason)
            XCTAssertTrue(reason.contains("GitHub 更新源失败："), reason)
            XCTAssertTrue(reason.contains("HTTP 403"), reason)
        }
        let events = await logger.events
        XCTAssertTrue(events.contains("update_check_fallback_failed"))
    }

    func testGitHub优先时先GitHub失败后回退国内源() async throws {
        let payload = Self.manifestJSON()
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil))
                return (response, Data())
            }
            if url == GitHubUpdateService.releasesAtomURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 500, httpVersion: nil, headerFields: nil))
                return (response, Data())
            }
            if url == Self.manifestURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                return (response, Data(payload.utf8))
            }
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil))
            return (response, Data())
        }
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7"),
            preferenceProvider: { .githubPreferred }
        )

        let update = try await service.checkForUpdate()

        XCTAssertEqual(update?.version, "6.5.8")
        XCTAssertEqual(update?.downloadURL.host, "download.ali.idickies.cc")
    }

    func test仅GitHub模式不请求国内源() async throws {
        let githubRelease = Self.githubReleaseJSON(version: "6.5.8")
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == Self.manifestURL {
                XCTFail("仅 GitHub 模式不应访问国内源")
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil))
                return (response, Data())
            }
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                return (response, Data(githubRelease.utf8))
            }
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil))
            return (response, Data())
        }
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7"),
            preferenceProvider: { .githubOnly }
        )

        let update = try await service.checkForUpdate()

        XCTAssertEqual(update?.version, "6.5.8")
        XCTAssertEqual(update?.downloadURL.host, "github.com")
    }

    @MainActor
    func test更新源偏好切换立即生效并持久化() async throws {
        let suiteName = "DistributionUpdateServiceTests.prefs-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let preferences = UpdateSourcePreferences(defaults: defaults)
        XCTAssertEqual(preferences.preference, .domesticPreferred, "默认应为国内源优先")
        preferences.setPreference(.githubOnly)
        XCTAssertEqual(preferences.preference, .githubOnly)
        XCTAssertEqual(
            UpdateSourcePreference.load(from: defaults),
            .githubOnly,
            "切换应写入持久化存储"
        )

        let reloaded = UpdateSourcePreferences(defaults: defaults)
        XCTAssertEqual(reloaded.preference, .githubOnly)

        defaults.set("unknown", forKey: UpdateSourcePreference.defaultsKey)
        XCTAssertEqual(UpdateSourcePreference.load(from: defaults), .domesticPreferred)

        // 服务每次检测读取当前偏好：同一实例切换后立即改变请求通道。
        let githubRelease = Self.githubReleaseJSON(version: "6.5.8")
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            if url == Self.manifestURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                return (response, Data(Self.manifestJSON().utf8))
            }
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
                return (response, Data(githubRelease.utf8))
            }
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil))
            return (response, Data())
        }
        preferences.setPreference(.domesticPreferred)
        let reader = UpdateSourcePreferenceReader(defaults: defaults)
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7"),
            preferenceProvider: { reader.current() }
        )
        let first = try await service.checkForUpdate()
        XCTAssertEqual(first?.downloadURL.host, "download.ali.idickies.cc")

        preferences.setPreference(.githubOnly)
        let second = try await service.checkForUpdate()
        XCTAssertEqual(second?.downloadURL.host, "github.com")
    }

    // MARK: - 阿里云历史索引 history.json

    func test解析阿里云historyJson映射历史条目并宽容未知字段() throws {
        let releases = """
        [
          \(Self.historyReleaseJSON(version: "6.5.8", notesJSON: "\"旧版本说明\"", publishedAtJSON: "\"2026-12-22T10:00:00Z\"", releasePageURLJSON: "\"https://github.com/dick86114/MyToken/releases/tag/v6.5.8\"", extraFields: "\"unknown\":{\"ignored\":1}")),
          \(Self.historyReleaseJSON(version: "6.5.9", notesJSON: "\"## macOS\\n- 新增历史索引\"", publishedAtJSON: "\"2026-12-23T17:33:22Z\"", releasePageURLJSON: "\"\"", extraFields: "\"mandatory\":true,\"minSupportedVersion\":\"6.5.0\"")),
          \(Self.historyReleaseJSON(version: "6.5.7", notesJSON: nil, publishedAtJSON: "\"2026-12-21T08:00:00Z\"", releasePageURLJSON: nil))
        ]
        """
        let history = try DistributionReleaseHistory.parse(
            json: Self.historyJSON(
                releasesJSON: releases,
                extraFields: "\"unknown\":{\"ignored\":true}"
            )
        )

        XCTAssertEqual(history.schemaVersion, 1)
        XCTAssertEqual(history.product, "mytoken")
        XCTAssertEqual(history.platform, "mac")
        XCTAssertEqual(history.channel, "stable")
        XCTAssertEqual(
            history.generatedAt,
            ISO8601DateFormatter().date(from: "2026-12-24T02:00:00Z")
        )
        XCTAssertEqual(history.releases.map(\.version), ["6.5.9", "6.5.8", "6.5.7"])
        XCTAssertTrue(history.issues.isEmpty)
        XCTAssertEqual(history.releases[0].notes, "## macOS\n- 新增历史索引")
        XCTAssertEqual(
            history.releases[0].publishedAt,
            ISO8601DateFormatter().date(from: "2026-12-23T17:33:22Z")
        )
        XCTAssertEqual(history.releases[0].mandatory, true)
        XCTAssertEqual(history.releases[0].minSupportedVersion, "6.5.0")
        XCTAssertNil(history.releases[0].releasePageURL)
        XCTAssertEqual(
            history.releases[1].releasePageURL?.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.8"
        )
        XCTAssertEqual(history.releases[2].notes, "")
        XCTAssertNil(history.releases[2].releasePageURL)

        let items = history.historyItems()
        XCTAssertEqual(items.map(\.version), ["6.5.9", "6.5.8", "6.5.7"])
        XCTAssertEqual(items[0].notes, "## macOS\n- 新增历史索引")
        XCTAssertEqual(
            items[0].releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.9"
        )
        XCTAssertEqual(items[1].notes, "旧版本说明")
        XCTAssertEqual(
            items[1].releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.8"
        )
        XCTAssertEqual(
            items[2].releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.7"
        )
        XCTAssertEqual(
            items[0].publishedAt,
            ISO8601DateFormatter().date(from: "2026-12-23T17:33:22Z")
        )
    }

    func test历史索引跳过非法条目并回落非法发布页地址() throws {
        let releases = """
        [
          \(Self.historyReleaseJSON(version: "6.5.9", notesJSON: "\"有效条目\"")),
          \(Self.historyReleaseJSON(version: "v6.5.10", notesJSON: "\"带 v 无效\"")),
          \(Self.historyReleaseJSON(version: "6.5", notesJSON: "\"两段无效\"")),
          \(Self.historyReleaseJSON(version: "6.5.6", publishedAtJSON: "\"not-a-date\"")),
          \(Self.historyReleaseJSON(version: "6.5.5", publishedAtJSON: nil)),
          \(Self.historyReleaseJSON(version: "6.5.4", notesJSON: "123")),
          \(Self.historyReleaseJSON(version: "6.5.3", releasePageURLJSON: "\"javascript:alert(1)\"")),
          \(Self.historyReleaseJSON(version: "6.5.2", releasePageURLJSON: "\"https://evil.example/a\\nb\"")),
          \(Self.historyReleaseJSON(version: "6.5.1", releasePageURLJSON: "\"ftp://example.com/v6.5.1\"")),
          \(Self.historyReleaseJSON(version: "6.5.9", notesJSON: "\"重复版本\"")),
          "not-an-object",
          "123"
        ]
        """
        let history = try DistributionReleaseHistory.parse(json: Self.historyJSON(releasesJSON: releases))

        XCTAssertEqual(history.releases.map(\.version), ["6.5.9", "6.5.3", "6.5.2", "6.5.1"])
        XCTAssertEqual(history.releases[0].notes, "有效条目", "重复版本应保留首次出现的条目")
        let skipped = history.issues.filter { $0.kind == .skippedEntry }
        XCTAssertEqual(skipped.count, 7)
        XCTAssertTrue(skipped.allSatisfy { !$0.reason.isEmpty })
        let urlFallbacks = history.issues.filter { $0.kind == .releaseURLFallback }
        XCTAssertEqual(urlFallbacks.map(\.version), ["6.5.3", "6.5.2", "6.5.1"])
        XCTAssertTrue(history.releases.dropFirst().allSatisfy { $0.releasePageURL == nil })

        let items = history.historyItems()
        XCTAssertEqual(
            items.dropFirst().map(\.releaseURL.absoluteString),
            [
                "https://github.com/dick86114/MyToken/releases/tag/v6.5.3",
                "https://github.com/dick86114/MyToken/releases/tag/v6.5.2",
                "https://github.com/dick86114/MyToken/releases/tag/v6.5.1"
            ]
        )
    }

    func test历史索引非法envelope或无有效条目时抛错() {
        let invalidCases: [(String, String)] = [
            ("schemaVersion 2", Self.historyJSON(schemaVersion: 2)),
            ("product 不匹配", Self.historyJSON(product: "other")),
            ("platform 不匹配", Self.historyJSON(platform: "android")),
            ("channel 不匹配", Self.historyJSON(channel: "beta")),
            ("JSON 损坏", "{not json"),
            ("releases 非数组", Self.historyJSON(releasesJSON: #"{"version":"6.5.9"}"#)),
            ("缺少 releases", Self.historyJSON(includeReleases: false)),
            ("空 releases", Self.historyJSON(releasesJSON: "[]")),
            (
                "全部条目非法",
                Self.historyJSON(releasesJSON: "[\(Self.historyReleaseJSON(version: "bad"))]")
            )
        ]

        for (name, json) in invalidCases {
            XCTAssertThrowsError(try DistributionReleaseHistory.parse(json: json), name) { error in
                guard case UpdateServiceError.invalidResponse = error else {
                    return XCTFail("\(name) 应抛出 invalidResponse，实际为 \(error)")
                }
            }
        }
    }

    func test历史索引按版本倒序且最多100条() throws {
        var entries: [String] = []
        for index in 0..<105 {
            entries.append(Self.historyReleaseJSON(
                version: "1.0.\(index)",
                notesJSON: "\"版本 \(index)\""
            ))
        }
        entries.insert(
            Self.historyReleaseJSON(version: "1.0.104", notesJSON: "\"重复首次\""),
            at: 0
        )
        let history = try DistributionReleaseHistory.parse(
            json: Self.historyJSON(releasesJSON: "[" + entries.joined(separator: ",") + "]")
        )

        XCTAssertEqual(history.releases.count, 100)
        XCTAssertEqual(history.releases.first?.version, "1.0.104")
        XCTAssertEqual(history.releases.first?.notes, "重复首次")
        XCTAssertEqual(history.releases.last?.version, "1.0.5")
    }

    func test阿里云历史请求成功解析并记录日志() async throws {
        let payload = Self.historyJSON(releasesJSON: """
        [
          \(Self.historyReleaseJSON(version: "6.5.8", notesJSON: "\"旧版本说明\"", publishedAtJSON: "\"2026-12-22T10:00:00Z\"")),
          \(Self.historyReleaseJSON(version: "6.5.9", notesJSON: "\"阿里云更新说明\"", publishedAtJSON: "\"2026-12-23T17:33:22Z\"", releasePageURLJSON: "\"https://github.com/dick86114/MyToken/releases/tag/v6.5.9\"", extraFields: "\"mandatory\":false,\"minSupportedVersion\":null"))
        ]
        """)
        let recorder = DistributionRequestRecorder()
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            recorder.append(url)
            XCTAssertEqual(url, Self.historyURL)
            XCTAssertEqual(request.value(forHTTPHeaderField: "Accept"), "application/json")
            XCTAssertEqual(request.value(forHTTPHeaderField: "User-Agent"), "MyToken/6.5.7")
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(payload.utf8))
        }
        let logger = DistributionLogWriter()
        let service = DistributionUpdateService(
            session: stub.session,
            currentVersion: "6.5.7",
            logWriter: logger
        )

        let history = try await service.fetchReleaseHistory()

        XCTAssertEqual(history.map(\.version), ["6.5.9", "6.5.8"])
        XCTAssertEqual(history.first?.notes, "阿里云更新说明")
        XCTAssertEqual(
            history.first?.releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.9"
        )
        XCTAssertEqual(
            history.first?.publishedAt,
            ISO8601DateFormatter().date(from: "2026-12-23T17:33:22Z")
        )
        XCTAssertEqual(
            history.last?.releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.8"
        )
        XCTAssertEqual(recorder.urls.map(\.absoluteString), [Self.historyURL.absoluteString])
        let events = await logger.events
        XCTAssertEqual(events.first, "update_history_started")
        XCTAssertTrue(events.contains("update_history_response"))
        XCTAssertTrue(events.contains("update_history_loaded"))
    }

    func test阿里云历史HTTP404与非法响应抛出并记日志() async throws {
        let payloads: [(Int, String, String)] = [
            (404, "", "update_history_failed"),
            (500, Self.historyJSON(), "update_history_failed"),
            (200, Self.historyJSON(releasesJSON: "[]"), "update_history_invalid"),
            (200, "{not json", "update_history_invalid")
        ]
        for (status, body, expectedEvent) in payloads {
            let stub = URLProtocolStub.makeSession { request in
                let url = try XCTUnwrap(request.url)
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: nil)
                )
                return (response, Data(body.utf8))
            }
            let logger = DistributionLogWriter()
            let service = DistributionUpdateService(
                session: stub.session,
                currentVersion: "6.5.7",
                logWriter: logger
            )
            do {
                _ = try await service.fetchReleaseHistory()
                XCTFail("HTTP \(status) 无效响应应抛出错误")
            } catch let error as UpdateServiceError {
                switch error {
                case let .unavailable(reason):
                    XCTAssertTrue(reason.contains("HTTP \(status)"), reason)
                case let .invalidResponse(reason):
                    XCTAssertTrue(reason.contains("国内更新源历史"), reason)
                default:
                    XCTFail("不应抛出 \(error)")
                }
            }
            let events = await logger.events
            XCTAssertTrue(events.contains(expectedEvent), "\(events)")
        }
    }

    func test阿里云历史网络失败与响应过大抛出错误() async throws {
        let networkStub = URLProtocolStub.makeSession { _ in
            throw URLError(.timedOut)
        }
        let networkLogger = DistributionLogWriter()
        let networkService = DistributionUpdateService(
            session: networkStub.session,
            currentVersion: "6.5.7",
            logWriter: networkLogger
        )
        do {
            _ = try await networkService.fetchReleaseHistory()
            XCTFail("网络失败应抛出错误")
        } catch let error as UpdateServiceError {
            guard case let .unavailable(reason) = error else {
                return XCTFail("应抛出 unavailable，实际为 \(error)")
            }
            XCTAssertTrue(reason.contains("网络请求超时"), reason)
        }
        let networkEvents = await networkLogger.events
        XCTAssertTrue(networkEvents.contains("update_history_network_failed"))

        let payload = Self.historyJSON()
        let largeStub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(payload.utf8))
        }
        let largeLogger = DistributionLogWriter()
        let largeService = DistributionUpdateService(
            session: largeStub.session,
            currentVersion: "6.5.7",
            logWriter: largeLogger,
            maxHistoryBytes: 16
        )
        do {
            _ = try await largeService.fetchReleaseHistory()
            XCTFail("超过大小上限应抛出错误")
        } catch let error as UpdateServiceError {
            guard case let .invalidResponse(reason) = error else {
                return XCTFail("应抛出 invalidResponse，实际为 \(error)")
            }
            XCTAssertTrue(reason.contains("过大"), reason)
        }
        let largeEvents = await largeLogger.events
        XCTAssertTrue(largeEvents.contains("update_history_too_large"))
    }

    func test国内源优先时更新日志走阿里云历史且不访问GitHub() async throws {
        let payload = Self.historyJSON(releasesJSON: """
        [
          \(Self.historyReleaseJSON(version: "6.5.8", notesJSON: "\"阿里云说明 6.5.8\"", publishedAtJSON: "\"2026-12-22T10:00:00Z\"")),
          \(Self.historyReleaseJSON(version: "6.5.9", notesJSON: "\"阿里云说明 6.5.9\"", publishedAtJSON: "\"2026-12-23T17:33:22Z\"", releasePageURLJSON: "\"https://github.com/dick86114/MyToken/releases/tag/v6.5.9\"")),
          \(Self.historyReleaseJSON(version: "6.5.7", releasePageURLJSON: "\"javascript:alert(1)\""))
        ]
        """)
        let recorder = DistributionRequestRecorder()
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            recorder.append(url)
            XCTAssertEqual(url, Self.historyURL)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(payload.utf8))
        }
        let logger = DistributionLogWriter()
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7", logWriter: logger),
            preferenceProvider: { .domesticPreferred },
            logWriter: logger
        )

        let history = try await service.fetchReleaseHistory()

        XCTAssertEqual(history.map(\.version), ["6.5.9", "6.5.8", "6.5.7"])
        XCTAssertEqual(history[0].notes, "阿里云说明 6.5.9")
        XCTAssertEqual(history[1].notes, "阿里云说明 6.5.8")
        XCTAssertEqual(
            history[2].releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.7"
        )
        XCTAssertEqual(recorder.urls.map(\.absoluteString), [Self.historyURL.absoluteString])
        let events = await logger.events
        XCTAssertTrue(events.contains("update_history_loaded"))
        XCTAssertTrue(events.contains("update_history_release_url_fallback"))
        XCTAssertFalse(events.contains("update_history_distribution_fallback"))
    }

    func test国内源历史失败时回退GitHub并记录warning日志() async throws {
        let githubReleases = """
        [
          \(Self.githubReleaseJSON(version: "6.5.8")),
          \(Self.githubReleaseJSON(version: "6.5.7"))
        ]
        """
        let invalidHistory = Self.historyJSON(releasesJSON: "[]")
        let distributionResponses: [(Int, String)] = [(404, ""), (200, invalidHistory)]
        for (status, body) in distributionResponses {
            let stub = URLProtocolStub.makeSession { request in
                let url = try XCTUnwrap(request.url)
                if url == Self.historyURL {
                    let response = try XCTUnwrap(
                        HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: nil)
                    )
                    return (response, Data(body.utf8))
                }
                if url == GitHubUpdateService.releasesURL {
                    let response = try XCTUnwrap(
                        HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
                    )
                    return (response, Data(githubReleases.utf8))
                }
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)
                )
                return (response, Data())
            }
            let logger = DistributionLogWriter()
            let service = PreferredUpdateService(
                github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7", logWriter: logger),
                preferenceProvider: { .domesticPreferred },
                logWriter: logger
            )

            let history = try await service.fetchReleaseHistory()

            XCTAssertEqual(history.map(\.version), ["6.5.8", "6.5.7"])
            XCTAssertEqual(history.first?.notes, "GitHub 说明")
            let entries = await logger.entries
            let fallback = entries.first { $0.event == "update_history_distribution_fallback" }
            XCTAssertEqual(fallback?.level, .warning)
            XCTAssertTrue(fallback?.details?.contains("preference=domesticPreferred") == true)
        }
    }

    func testGitHub优先时历史先GitHub失败后回退阿里云并记录日志() async throws {
        let payload = Self.historyJSON(releasesJSON: """
        [
          \(Self.historyReleaseJSON(version: "6.5.9", notesJSON: "\"阿里云说明\"", publishedAtJSON: "\"2026-12-23T17:33:22Z\"", releasePageURLJSON: "\"https://github.com/dick86114/MyToken/releases/tag/v6.5.9\""))
        ]
        """)
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let status: Int
            if url == GitHubUpdateService.releasesURL
                || url == GitHubUpdateService.releasesPageURL
                || url == GitHubUpdateService.releasesAtomURL {
                status = 503
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: nil)
                )
                return (response, Data())
            }
            if url == Self.historyURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
                )
                return (response, Data(payload.utf8))
            }
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)
            )
            return (response, Data())
        }
        let logger = DistributionLogWriter()
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7", logWriter: logger),
            preferenceProvider: { .githubPreferred },
            logWriter: logger
        )

        let history = try await service.fetchReleaseHistory()

        XCTAssertEqual(history.map(\.version), ["6.5.9"])
        XCTAssertEqual(history.first?.notes, "阿里云说明")
        let entries = await logger.entries
        let fallback = entries.first { $0.event == "update_history_github_fallback" }
        XCTAssertEqual(fallback?.level, .warning)
        XCTAssertTrue(fallback?.details?.contains("preference=githubPreferred") == true)
    }

    func test仅GitHub模式历史不访问阿里云() async throws {
        let githubReleases = """
        [
          \(Self.githubReleaseJSON(version: "6.5.8")),
          \(Self.githubReleaseJSON(version: "6.5.7"))
        ]
        """
        let recorder = DistributionRequestRecorder()
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            recorder.append(url)
            if url == Self.historyURL {
                XCTFail("仅 GitHub 模式不应访问阿里云历史")
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)
                )
                return (response, Data())
            }
            if url == GitHubUpdateService.releasesURL {
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
                )
                return (response, Data(githubReleases.utf8))
            }
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)
            )
            return (response, Data())
        }
        let logger = DistributionLogWriter()
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7", logWriter: logger),
            preferenceProvider: { .githubOnly },
            logWriter: logger
        )

        let history = try await service.fetchReleaseHistory()

        XCTAssertEqual(history.map(\.version), ["6.5.8", "6.5.7"])
        XCTAssertFalse(recorder.urls.contains(Self.historyURL))
        let events = await logger.events
        XCTAssertFalse(events.contains("update_history_started"))
    }

    func test历史两条通道都失败时合并展示原因() async throws {
        for preference in [UpdateSourcePreference.domesticPreferred, .githubPreferred] {
            let stub = URLProtocolStub.makeSession { request in
                let url = try XCTUnwrap(request.url)
                if url == Self.historyURL {
                    let response = try XCTUnwrap(
                        HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)
                    )
                    return (response, Data())
                }
                if url == GitHubUpdateService.releasesURL {
                    let response = try XCTUnwrap(
                        HTTPURLResponse(url: url, statusCode: 403, httpVersion: nil, headerFields: nil)
                    )
                    return (response, Data(#"{"message":"API rate limit exceeded"}"#.utf8))
                }
                if url == GitHubUpdateService.releasesPageURL {
                    let response = try XCTUnwrap(
                        HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)
                    )
                    return (response, Data())
                }
                if url == GitHubUpdateService.releasesAtomURL {
                    let response = try XCTUnwrap(
                        HTTPURLResponse(url: url, statusCode: 500, httpVersion: nil, headerFields: nil)
                    )
                    return (response, Data())
                }
                let response = try XCTUnwrap(
                    HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil)
                )
                return (response, Data())
            }
            let logger = DistributionLogWriter()
            let service = PreferredUpdateService(
                github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7", logWriter: logger),
                preferenceProvider: { preference },
                logWriter: logger
            )

            do {
                _ = try await service.fetchReleaseHistory()
                XCTFail("两条通道都失败时应抛出错误")
            } catch let error as UpdateServiceError {
                guard case let .unavailable(reason) = error else {
                    return XCTFail("应映射为 unavailable，实际为 \(error)")
                }
                XCTAssertTrue(reason.contains("国内更新源失败："), reason)
                XCTAssertTrue(reason.contains("HTTP 404"), reason)
                XCTAssertTrue(reason.contains("GitHub 更新源失败："), reason)
                XCTAssertTrue(reason.contains("HTTP 500"), reason)
                if preference == .domesticPreferred {
                    XCTAssertTrue(reason.hasPrefix("国内更新源失败："), reason)
                } else {
                    XCTAssertTrue(reason.hasPrefix("GitHub 更新源失败："), reason)
                }
            }
            let events = await logger.events
            XCTAssertTrue(events.contains("update_history_fallback_failed"))
        }
    }

    func test更新完成弹窗展示阿里云清单来源的更新说明与发布页() async throws {
        let payload = Self.manifestJSON(
            notes: "阿里云清单更新说明",
            releasePageURL: "https://github.com/dick86114/MyToken/releases/tag/v6.5.8"
        )
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            XCTAssertEqual(url, Self.manifestURL)
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)
            )
            return (response, Data(payload.utf8))
        }
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7"),
            preferenceProvider: { .domesticPreferred }
        )
        let checked = try await service.checkForUpdate()
        let update = try XCTUnwrap(checked)

        let suiteName = "DistributionUpdateServiceTests.notice-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }
        UpdateCompletionNotice.record(update: update, previousVersion: "6.5.7", defaults: defaults)
        let notice = try XCTUnwrap(UpdateCompletionNotice.consume(defaults: defaults))

        XCTAssertEqual(notice.version, "6.5.8")
        XCTAssertEqual(notice.notes, "阿里云清单更新说明")
        XCTAssertEqual(
            notice.releaseURL.absoluteString,
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.8"
        )
        XCTAssertEqual(notice.publishedAt, ISO8601DateFormatter().date(from: "2026-12-23T12:00:00Z"))
    }

    // MARK: - 下载校验复用既有 SHA-256 与流式上限

    func test国内源更新沿用SHA256校验且不改写下载地址() async throws {
        let payload = Data("trusted-domestic-dmg".utf8)
        let digest = Self.sha256Hex(payload)
        let update = AppUpdate(
            version: "6.5.8",
            releaseURL: URL(string: "https://github.com/dick86114/MyToken/releases/tag/v6.5.8")!,
            downloadURL: URL(string: Self.domesticDownloadURL)!,
            notes: "",
            assetName: "MyToken-6.5.8-arm64.dmg",
            expectedSHA256: digest
        )
        let recorder = DistributionRequestRecorder()
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            recorder.append(url)
            let response = try XCTUnwrap(
                HTTPURLResponse(
                    url: url,
                    statusCode: 200,
                    httpVersion: nil,
                    headerFields: ["Content-Length": "\(payload.count)"]
                )
            )
            return (response, payload)
        }
        let logger = DistributionLogWriter()
        let service = PreferredUpdateService(
            github: GitHubUpdateService(
                session: stub.session,
                currentVersion: "6.5.7",
                logWriter: logger
            ),
            logWriter: logger
        )

        let downloaded = try await service.download(update) { _ in }
        defer { try? FileManager.default.removeItem(at: downloaded) }

        XCTAssertEqual(try Data(contentsOf: downloaded), payload)
        XCTAssertEqual(recorder.urls.map { $0.host ?? "" }, ["download.ali.idickies.cc"])
        let events = await logger.events
        XCTAssertTrue(events.contains("update_verification_succeeded"))
    }

    func test国内源更新被篡改时拒绝安装并清理文件() async throws {
        let expectedPayload = Data("trusted-domestic-dmg".utf8)
        let tampered = Data("tampered-domestic-dmg".utf8)
        let update = AppUpdate(
            version: "6.5.8",
            releaseURL: URL(string: "https://github.com/dick86114/MyToken/releases/tag/v6.5.8")!,
            downloadURL: URL(string: Self.domesticDownloadURL)!,
            notes: "",
            assetName: "MyToken-6.5.8-arm64.dmg",
            expectedSHA256: Self.sha256Hex(expectedPayload)
        )
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
            return (response, tampered)
        }
        let logger = DistributionLogWriter()
        let service = PreferredUpdateService(
            github: GitHubUpdateService(session: stub.session, currentVersion: "6.5.7", logWriter: logger),
            logWriter: logger
        )
        let outputURL = FileManager.default.temporaryDirectory.appendingPathComponent("MyToken-\(update.version).dmg")
        try? FileManager.default.removeItem(at: outputURL)

        do {
            _ = try await service.download(update) { _ in }
            XCTFail("篡改安装包应拒绝安装")
        } catch let error as UpdateServiceError {
            guard case let .verificationFailed(reason) = error else {
                return XCTFail("应抛出 verificationFailed，实际为 \(error)")
            }
            XCTAssertTrue(reason.contains("SHA-256"), reason)
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: outputURL.path))
        let events = await logger.events
        XCTAssertTrue(events.contains("update_verification_failed"))
    }

    func test国内源更新下载仍受流式大小上限约束() async throws {
        let payload = Data(repeating: 5, count: 2048)
        let update = AppUpdate(
            version: "6.5.8",
            releaseURL: URL(string: "https://github.com/dick86114/MyToken/releases/tag/v6.5.8")!,
            downloadURL: URL(string: Self.domesticDownloadURL)!,
            notes: "",
            assetName: "MyToken-6.5.8-arm64.dmg",
            expectedSHA256: Self.sha256Hex(payload)
        )
        let stub = URLProtocolStub.makeSession { request in
            let url = try XCTUnwrap(request.url)
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
            return (response, payload)
        }
        let service = PreferredUpdateService(
            github: GitHubUpdateService(
                session: stub.session,
                currentVersion: "6.5.7",
                maxDownloadBytes: 1024
            )
        )
        let outputURL = FileManager.default.temporaryDirectory.appendingPathComponent("MyToken-\(update.version).dmg")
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
    }

    // MARK: - P4 发布工作流静态约束

    func test发布工作流固定Action版本并同步分发源() throws {
        let macWorkflow = try TestSourceReader.read([".github", "workflows", "release-macos.yml"])
        let androidWorkflow = try TestSourceReader.read([".github", "workflows", "release-android.yml"])
        let syncWorkflow = try TestSourceReader.read([".github", "workflows", "sync-distribution.yml"])
        let pin = "dick86114/app-update-platform/actions/publish-dist@acd68cb6acac594a7a166f3bcc2334653de3160d"

        for (name, workflow) in [
            ("release-macos.yml", macWorkflow),
            ("release-android.yml", androidWorkflow),
            ("sync-distribution.yml", syncWorkflow)
        ] {
            let usesLines = workflow.components(separatedBy: .newlines).filter { $0.contains("uses:") }
            XCTAssertFalse(usesLines.isEmpty, "\(name) 应包含 uses 引用")
            for line in usesLines {
                XCTAssertNotNil(
                    line.range(of: "@[0-9a-f]{40}([[:space:]]|$)", options: .regularExpression),
                    "\(name) 的 Action 必须固定为 40 位 SHA：\(line)"
                )
            }
            XCTAssertTrue(workflow.contains("token: ${{ secrets.DIST_PUBLISH_TOKEN }}"), name)
            XCTAssertFalse(workflow.contains("echo \"${{ secrets.DIST_PUBLISH_TOKEN"), name)
            XCTAssertFalse(workflow.contains("DIST_PUBLISH_TOKEN: ${{ secrets"), "secret 不应传入普通环境变量：\(name)")
        }

        XCTAssertTrue(macWorkflow.contains(pin))
        XCTAssertTrue(macWorkflow.contains("base-url: https://download.ali.idickies.cc"))
        XCTAssertTrue(macWorkflow.contains("platform: mac"))
        XCTAssertTrue(macWorkflow.contains("arch: ${{ env.dist_arch }}"))
        XCTAssertTrue(macWorkflow.contains("release-page-url: https://github.com/dick86114/MyToken/releases/tag/v${{ inputs.version }}"))
        XCTAssertTrue(macWorkflow.contains("GitHub Release 已成功，国内分发源同步失败，需手动补发（使用 sync-distribution.yml）"))
        XCTAssertTrue(macWorkflow.contains("::error::"))
        XCTAssertTrue(macWorkflow.contains("scripts/test.sh"))
        XCTAssertTrue(macWorkflow.contains("git merge --ff-only origin/master"))

        XCTAssertTrue(androidWorkflow.contains(pin))
        XCTAssertTrue(androidWorkflow.contains("if: inputs.release_channel == 'stable'"))
        XCTAssertTrue(androidWorkflow.contains("platform: android"))
        XCTAssertTrue(androidWorkflow.contains("arch: universal"))
        XCTAssertTrue(androidWorkflow.contains("version-code: ${{ inputs.version_code }}"))
        XCTAssertTrue(androidWorkflow.contains("GitHub Release 已成功，国内分发源同步失败，需手动补发（使用 sync-distribution.yml）"))
        XCTAssertTrue(androidWorkflow.contains("::error::"))

        XCTAssertTrue(syncWorkflow.contains("workflow_dispatch:"))
        XCTAssertTrue(syncWorkflow.contains("version-code:"))
        XCTAssertTrue(syncWorkflow.contains(pin))
        XCTAssertTrue(syncWorkflow.contains("gh release download"))
        XCTAssertTrue(syncWorkflow.contains("::error::"))
    }

    // MARK: - 夹具

    private static func githubReleaseJSON(version: String) -> String {
        """
        {"tag_name":"v\(version)","html_url":"https://github.com/dick86114/MyToken/releases/tag/v\(version)","body":"GitHub 说明","assets":[{"name":"MyToken-\(version)-arm64.dmg","browser_download_url":"https://github.com/dick86114/MyToken/releases/download/v\(version)/MyToken-\(version)-arm64.dmg","digest":"sha256:\(validSHA)"}]}
        """
    }

    private static func assetJSON(
        arch: String = "arm64",
        filename: String = "MyToken-6.5.8-arm64.dmg",
        url: String = domesticDownloadURL,
        sha256: String = validSHA,
        size: Int = 12345678,
        includeSHA: Bool = true
    ) -> String {
        let shaField = includeSHA ? "\"sha256\":\"\(sha256)\"," : ""
        return """
        {"arch":"\(arch)","filename":"\(filename)","url":"\(url)",\(shaField)"size":\(size)}
        """
    }

    private static func manifestJSON(
        schemaVersion: Int = 1,
        product: String = "mytoken",
        platform: String = "mac",
        channel: String = "stable",
        version: String = "6.5.8",
        versionCodeJSON: String? = nil,
        notes: String = "修复更新检查",
        releasePageURL: String? = "https://github.com/dick86114/MyToken/releases/tag/v6.5.8",
        sha256: String = validSHA,
        includeSHA: Bool = true,
        assetsJSON: String? = nil,
        extraFields: String = ""
    ) -> String {
        let versionCodeField = versionCodeJSON.map { "\"versionCode\": \($0)," } ?? ""
        let releasePageField = releasePageURL.map { "\"releasePageURL\": \"\($0)\"," } ?? ""
        let assets = assetsJSON ?? "[\(assetJSON(sha256: sha256, includeSHA: includeSHA))]"
        return """
        {
          "schemaVersion": \(schemaVersion),
          "product": "\(product)",
          "platform": "\(platform)",
          "channel": "\(channel)",
          "version": "\(version)",
          \(versionCodeField)
          "publishedAt": "2026-12-23T12:00:00Z",
          "notes": "\(notes)",
          "mandatory": false,
          \(releasePageField)
          "assets": \(assets)\(extraFields)
        }
        """
    }

    private static func historyReleaseJSON(
        version: String? = "6.5.9",
        versionCodeJSON: String? = "0",
        notesJSON: String? = "\"阿里云更新说明\"",
        publishedAtJSON: String? = "\"2026-12-23T17:33:22Z\"",
        releasePageURLJSON: String? = nil,
        extraFields: String = ""
    ) -> String {
        var fields: [String] = []
        if let version { fields.append("\"version\":\"\(version)\"") }
        if let versionCodeJSON { fields.append("\"versionCode\":\(versionCodeJSON)") }
        if let publishedAtJSON { fields.append("\"publishedAt\":\(publishedAtJSON)") }
        if let notesJSON { fields.append("\"notes\":\(notesJSON)") }
        if let releasePageURLJSON { fields.append("\"releasePageURL\":\(releasePageURLJSON)") }
        if !extraFields.isEmpty { fields.append(extraFields) }
        return "{" + fields.joined(separator: ",") + "}"
    }

    private static func historyJSON(
        schemaVersion: Int = 1,
        product: String = "mytoken",
        platform: String = "mac",
        channel: String = "stable",
        includeReleases: Bool = true,
        releasesJSON: String? = nil,
        extraFields: String = ""
    ) -> String {
        let releasesField = includeReleases
            ? "\"releases\":\(releasesJSON ?? "[\(historyReleaseJSON())]")"
            : ""
        var fields = [
            "\"schemaVersion\":\(schemaVersion)",
            "\"product\":\"\(product)\"",
            "\"platform\":\"\(platform)\"",
            "\"channel\":\"\(channel)\"",
            "\"generatedAt\":\"2026-12-24T02:00:00Z\""
        ]
        if !releasesField.isEmpty { fields.append(releasesField) }
        if !extraFields.isEmpty { fields.append(extraFields) }
        return "{" + fields.joined(separator: ",") + "}"
    }

    private static func sha256Hex(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }
}

private actor DistributionLogWriter: AppLogWriting {
    struct Entry: Sendable {
        let level: AppLogLevel
        let event: String
        let details: String?
    }

    private(set) var entries: [Entry] = []

    var events: [String] {
        entries.map(\.event)
    }

    func log(level: AppLogLevel, event: String, details: String?) async {
        entries.append(Entry(level: level, event: event, details: details))
    }

    func recentText(maxCharacters: Int) async -> String {
        ""
    }
}

private final class DistributionRequestRecorder: @unchecked Sendable {
    private let lock = NSLock()
    private var recorded: [URL] = []

    func append(_ url: URL) {
        lock.withLock { recorded.append(url) }
    }

    var urls: [URL] {
        lock.withLock { recorded }
    }
}
