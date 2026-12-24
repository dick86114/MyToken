import Foundation
import Observation

/// 更新检测来源偏好：默认国内分发源优先，失败后自动回退 GitHub 官方直连。
enum UpdateSourcePreference: String, Codable, Equatable, Hashable, Sendable, CaseIterable {
    case domesticPreferred
    case githubPreferred
    case githubOnly

    static let defaultsKey = "updateSourcePreference"
    static let defaultValue: UpdateSourcePreference = .domesticPreferred

    var title: String {
        switch self {
        case .domesticPreferred:
            return "国内源优先"
        case .githubPreferred:
            return "GitHub 优先"
        case .githubOnly:
            return "仅 GitHub"
        }
    }

    var detail: String {
        switch self {
        case .domesticPreferred:
            return "优先使用国内分发源，失败时自动回退 GitHub 官方直连"
        case .githubPreferred:
            return "优先使用 GitHub 官方直连，失败时回退国内分发源"
        case .githubOnly:
            return "仅使用 GitHub 官方直连，不访问国内分发源"
        }
    }

    var channelSummary: String {
        switch self {
        case .domesticPreferred:
            return "国内源优先（失败自动回退 GitHub 官方直连）"
        case .githubPreferred:
            return "GitHub 优先（官方直连，失败自动回退国内源）"
        case .githubOnly:
            return "仅 GitHub（官方直连）"
        }
    }

    static func load(from defaults: UserDefaults, key: String = defaultsKey) -> UpdateSourcePreference {
        guard let raw = defaults.string(forKey: key),
              let value = UpdateSourcePreference(rawValue: raw) else {
            return defaultValue
        }
        return value
    }
}

/// 供后台更新检测线程安全读取偏好（UserDefaults 线程安全但未标注 Sendable）。
final class UpdateSourcePreferenceReader: @unchecked Sendable {
    private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    func current() -> UpdateSourcePreference {
        UpdateSourcePreference.load(from: defaults)
    }
}

/// 更新来源偏好的本地持久化与界面状态。
@MainActor
@Observable
final class UpdateSourcePreferences {
    private(set) var preference: UpdateSourcePreference
    @ObservationIgnored private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        self.preference = UpdateSourcePreference.load(from: defaults)
    }

    func setPreference(_ value: UpdateSourcePreference) {
        preference = value
        defaults.set(value.rawValue, forKey: UpdateSourcePreference.defaultsKey)
    }
}

struct DistributionAsset: Equatable, Sendable {
    let arch: String
    let filename: String
    let url: URL
    let sha256: String
    let size: Int64?
}

struct DistributionManifest: Equatable, Sendable {
    let schemaVersion: Int
    let product: String
    let platform: String
    let channel: String
    let version: String
    let versionCode: Int?
    let publishedAt: Date?
    let notes: String
    let releasePageURL: URL?
    let assets: [DistributionAsset]

    static let expectedSchemaVersion = 1
    static let expectedProduct = "mytoken"
    static let expectedPlatform = "mac"
    static let expectedChannel = "stable"
    static let allowedHost = "download.ali.idickies.cc"
    static let defaultManifestURL = URL(
        string: "https://download.ali.idickies.cc/manifests/mytoken/mac/stable/latest.json"
    )!
    static let defaultHistoryURL = URL(
        string: "https://download.ali.idickies.cc/manifests/mytoken/mac/stable/history.json"
    )!

    private static let semverPattern =
        "^[0-9]+\\.[0-9]+\\.[0-9]+(-[0-9A-Za-z][0-9A-Za-z.-]{0,31})?$"
    private static let allowedMacArchitectures: Set<String> = ["arm64", "x86_64"]

    /// 解析并校验更新指针 JSON；所有字段非法都抛 `UpdateServiceError`，交由调用方回退 GitHub。
    static func parse(data: Data, allowedHost: String = allowedHost) throws -> DistributionManifest {
        let raw: RawManifest
        do {
            raw = try JSONDecoder().decode(RawManifest.self, from: data)
        } catch {
            throw UpdateServiceError.invalidResponse(
                "国内更新源清单解析失败：\(GitHubUpdateService.decodeErrorReason(error))"
            )
        }
        guard raw.schemaVersion == expectedSchemaVersion else {
            throw UpdateServiceError.invalidResponse("国内更新源清单 schemaVersion 无效")
        }
        guard raw.product == expectedProduct else {
            throw UpdateServiceError.invalidResponse("国内更新源清单 product 不匹配")
        }
        guard raw.platform == expectedPlatform else {
            throw UpdateServiceError.invalidResponse("国内更新源清单 platform 不匹配")
        }
        guard raw.channel == expectedChannel else {
            throw UpdateServiceError.invalidResponse("国内更新源清单 channel 不匹配")
        }
        guard isValidSemver(raw.version) else {
            throw UpdateServiceError.invalidResponse("国内更新源清单版本号无效")
        }
        if let versionCode = raw.versionCode, versionCode < 0 {
            throw UpdateServiceError.invalidResponse("国内更新源清单 versionCode 无效")
        }
        guard !raw.assets.isEmpty else {
            throw UpdateServiceError.invalidResponse("国内更新源清单缺少安装包资产")
        }
        let assets = try raw.assets.map { asset in
            try parseAsset(asset, allowedHost: allowedHost)
        }
        let releasePageURL = try parseReleasePageURL(raw.releasePageURL)
        let publishedAt = raw.publishedAt.flatMap(parseISO8601)
        return DistributionManifest(
            schemaVersion: raw.schemaVersion,
            product: raw.product,
            platform: raw.platform,
            channel: raw.channel,
            version: raw.version,
            versionCode: raw.versionCode,
            publishedAt: publishedAt,
            notes: raw.notes ?? "",
            releasePageURL: releasePageURL,
            assets: assets
        )
    }

    static func parse(json: String, allowedHost: String = allowedHost) throws -> DistributionManifest {
        guard let data = json.data(using: .utf8) else {
            throw UpdateServiceError.invalidResponse("国内更新源清单内容不是 UTF-8 文本")
        }
        return try parse(data: data, allowedHost: allowedHost)
    }

    static func isValidSemver(_ value: String) -> Bool {
        value.range(of: semverPattern, options: .regularExpression) != nil
    }

    /// 仅允许 HTTPS 且主机为配置的分发域名，防止指针被篡改后指向外站。
    static func isTrustedDownloadURL(_ url: URL, allowedHost: String = allowedHost) -> Bool {
        guard url.scheme?.lowercased() == "https",
              let host = url.host?.lowercased(),
              host == allowedHost.lowercased(),
              url.user == nil,
              url.password == nil else {
            return false
        }
        if let port = url.port, port != 443 {
            return false
        }
        return true
    }

    private static func parseAsset(_ raw: RawAsset, allowedHost: String) throws -> DistributionAsset {
        let arch = raw.arch.trimmingCharacters(in: .whitespacesAndNewlines)
        guard allowedMacArchitectures.contains(arch.lowercased()) else {
            throw UpdateServiceError.invalidResponse("国内更新源清单包含未知架构：\(raw.arch)")
        }
        let filename = raw.filename.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !filename.isEmpty,
              filename != ".",
              filename != "..",
              !filename.contains("/"),
              !filename.contains("\\") else {
            throw UpdateServiceError.invalidResponse("国内更新源清单安装包文件名无效")
        }
        let rawURL = raw.url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: rawURL),
              isTrustedDownloadURL(url, allowedHost: allowedHost) else {
            throw UpdateServiceError.invalidResponse("国内更新源清单安装包地址无效")
        }
        let sha256 = raw.sha256.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard GitHubUpdateService.isSHA256Hex(sha256) else {
            throw UpdateServiceError.invalidResponse("国内更新源清单校验值无效")
        }
        if let size = raw.size, size < 0 {
            throw UpdateServiceError.invalidResponse("国内更新源清单安装包大小无效")
        }
        return DistributionAsset(
            arch: arch.lowercased(),
            filename: filename,
            url: url,
            sha256: sha256,
            size: raw.size
        )
    }

    private static func parseReleasePageURL(_ raw: String?) throws -> URL? {
        guard let raw else { return nil }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        guard let components = URLComponents(string: trimmed),
              let scheme = components.scheme?.lowercased(),
              scheme == "https" || scheme == "http",
              let host = components.host,
              !host.isEmpty,
              let url = components.url else {
            throw UpdateServiceError.invalidResponse("国内更新源清单发布页地址无效")
        }
        return url
    }

    static func parseISO8601(_ value: String) -> Date? {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let date = formatter.date(from: trimmed) {
            return date
        }
        formatter.formatOptions = [.withInternetDateTime]
        return formatter.date(from: trimmed)
    }

    /// 选择当前架构对应的安装包；缺失时返回 nil。
    func asset(forArchitecture architecture: String) -> DistributionAsset? {
        let normalized = architecture.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return assets.first { $0.arch == normalized }
    }

    private struct RawManifest: Decodable {
        let schemaVersion: Int
        let product: String
        let platform: String
        let channel: String
        let version: String
        let versionCode: Int?
        let publishedAt: String?
        let notes: String?
        let releasePageURL: String?
        let assets: [RawAsset]
    }

    private struct RawAsset: Decodable {
        let arch: String
        let filename: String
        let url: String
        let sha256: String
        let size: Int64?
    }
}

/// 阿里云分发源静态历史索引 `history.json` 中的单个版本条目（schemaVersion 1）。
struct DistributionRelease: Equatable, Sendable {
    let version: String
    let versionCode: Int?
    let publishedAt: Date
    let notes: String
    let mandatory: Bool?
    let minSupportedVersion: String?
    /// 合法绝对 http(s) 地址；为空或非法时为 nil，由映射阶段回落到 GitHub Release 地址。
    let releasePageURL: URL?
}

/// 解析历史索引时对不合规条目的处理记录，供调用方写入日志。
struct DistributionHistoryIssue: Equatable, Sendable {
    enum Kind: String, Sendable {
        case skippedEntry = "entry_skipped"
        case releaseURLFallback = "release_url_fallback"
    }

    let kind: Kind
    let index: Int
    let version: String?
    let reason: String
}

/// 阿里云分发源历史索引（`manifests/<product>/<platform>/<channel>/history.json`）。
struct DistributionReleaseHistory: Equatable, Sendable {
    static let expectedSchemaVersion = DistributionManifest.expectedSchemaVersion
    static let maxReleases = 100

    let schemaVersion: Int
    let product: String
    let platform: String
    let channel: String
    let generatedAt: Date?
    let releases: [DistributionRelease]
    /// 被跳过或回落处理的条目说明，不包含发布说明正文。
    let issues: [DistributionHistoryIssue]

    /// 解析并校验历史索引：envelope 非法直接抛 `invalidResponse`；单条条目不合规则跳过并记录原因，
    /// 全部条目无效同样视为失败，交由调用方回退 GitHub 通道。
    static func parse(data: Data) throws -> DistributionReleaseHistory {
        let header: RawHistoryHeader
        do {
            header = try JSONDecoder().decode(RawHistoryHeader.self, from: data)
        } catch {
            throw UpdateServiceError.invalidResponse(
                "国内更新源历史解析失败：\(GitHubUpdateService.decodeErrorReason(error))"
            )
        }
        guard header.schemaVersion == expectedSchemaVersion else {
            throw UpdateServiceError.invalidResponse("国内更新源历史 schemaVersion 无效")
        }
        guard header.product == DistributionManifest.expectedProduct else {
            throw UpdateServiceError.invalidResponse("国内更新源历史 product 不匹配")
        }
        guard header.platform == DistributionManifest.expectedPlatform else {
            throw UpdateServiceError.invalidResponse("国内更新源历史 platform 不匹配")
        }
        guard header.channel == DistributionManifest.expectedChannel else {
            throw UpdateServiceError.invalidResponse("国内更新源历史 channel 不匹配")
        }
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let rawReleases = root["releases"] as? [Any] else {
            throw UpdateServiceError.invalidResponse("国内更新源历史缺少 releases 数组")
        }

        var issues: [DistributionHistoryIssue] = []
        var releases: [DistributionRelease] = []
        var seenVersions = Set<String>()

        for (index, element) in rawReleases.enumerated() {
            guard element is [String: Any],
                  let elementData = try? JSONSerialization.data(withJSONObject: element),
                  let raw = try? JSONDecoder().decode(RawHistoryRelease.self, from: elementData) else {
                issues.append(DistributionHistoryIssue(
                    kind: .skippedEntry,
                    index: index,
                    version: nil,
                    reason: "条目格式无效"
                ))
                continue
            }
            let version = (raw.version ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard DistributionManifest.isValidSemver(version) else {
                issues.append(DistributionHistoryIssue(
                    kind: .skippedEntry,
                    index: index,
                    version: nil,
                    reason: "version 无效"
                ))
                continue
            }
            if let versionCode = raw.versionCode, versionCode < 0 {
                issues.append(DistributionHistoryIssue(
                    kind: .skippedEntry,
                    index: index,
                    version: version,
                    reason: "versionCode 无效"
                ))
                continue
            }
            guard let rawPublishedAt = raw.publishedAt,
                  let publishedAt = DistributionManifest.parseISO8601(rawPublishedAt) else {
                issues.append(DistributionHistoryIssue(
                    kind: .skippedEntry,
                    index: index,
                    version: version,
                    reason: "publishedAt 无效"
                ))
                continue
            }
            if !seenVersions.insert(version).inserted {
                continue
            }
            let trimmedReleaseURL = raw.releasePageURL?
                .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            var releasePageURL: URL?
            if !trimmedReleaseURL.isEmpty {
                let containsControlCharacters = (raw.releasePageURL ?? "").unicodeScalars.contains {
                    CharacterSet.controlCharacters.contains($0)
                }
                if !containsControlCharacters,
                   let url = parseAbsoluteHTTPURL(trimmedReleaseURL) {
                    releasePageURL = url
                } else {
                    issues.append(DistributionHistoryIssue(
                        kind: .releaseURLFallback,
                        index: index,
                        version: version,
                        reason: "releasePageURL 无效"
                    ))
                }
            }
            releases.append(DistributionRelease(
                version: version,
                versionCode: raw.versionCode,
                publishedAt: publishedAt,
                notes: raw.notes ?? "",
                mandatory: raw.mandatory,
                minSupportedVersion: raw.minSupportedVersion,
                releasePageURL: releasePageURL
            ))
        }

        guard !releases.isEmpty else {
            throw UpdateServiceError.invalidResponse("国内更新源历史没有可用的版本条目")
        }
        releases.sort {
            UpdateVersionComparator.compare($0.version, $1.version) == .orderedDescending
        }
        if releases.count > maxReleases {
            releases = Array(releases.prefix(maxReleases))
        }
        let generatedAt = (root["generatedAt"] as? String).flatMap(DistributionManifest.parseISO8601)
        return DistributionReleaseHistory(
            schemaVersion: header.schemaVersion,
            product: header.product,
            platform: header.platform,
            channel: header.channel,
            generatedAt: generatedAt,
            releases: releases,
            issues: issues
        )
    }

    static func parse(json: String) throws -> DistributionReleaseHistory {
        guard let data = json.data(using: .utf8) else {
            throw UpdateServiceError.invalidResponse("国内更新源历史内容不是 UTF-8 文本")
        }
        return try parse(data: data)
    }

    /// 映射为界面使用的历史条目；`releasePageURL` 为空或非法时回落到 GitHub Release 地址。
    func historyItems() -> [AppReleaseHistoryItem] {
        releases.map { release in
            AppReleaseHistoryItem(
                version: release.version,
                releaseURL: release.releasePageURL
                    ?? Self.fallbackReleasePageURL(for: release.version),
                notes: release.notes,
                publishedAt: release.publishedAt
            )
        }
    }

    static func fallbackReleasePageURL(for version: String) -> URL {
        URL(string: "https://github.com/\(GitHubUpdateService.repository)/releases/tag/v\(version)")
            ?? GitHubUpdateService.releasesPageURL
    }

    private static func parseAbsoluteHTTPURL(_ value: String) -> URL? {
        guard let components = URLComponents(string: value),
              let scheme = components.scheme?.lowercased(),
              scheme == "https" || scheme == "http",
              let host = components.host,
              !host.isEmpty,
              let url = components.url else {
            return nil
        }
        return url
    }

    private struct RawHistoryHeader: Decodable {
        let schemaVersion: Int
        let product: String
        let platform: String
        let channel: String
    }

    private struct RawHistoryRelease: Decodable {
        let version: String?
        let versionCode: Int?
        let publishedAt: String?
        let notes: String?
        let mandatory: Bool?
        let minSupportedVersion: String?
        let releasePageURL: String?
    }
}

enum UpdateVersionComparator {
    /// SemVer 比较：主版本前三段按数值比较，相同时按预发布标识比较（正式版高于预发布版）。
    static func compare(_ lhs: String, _ rhs: String) -> ComparisonResult {
        let left = parse(lhs)
        let right = parse(rhs)
        for index in 0..<3 {
            if left.core[index] != right.core[index] {
                return left.core[index] < right.core[index] ? .orderedAscending : .orderedDescending
            }
        }
        switch (left.prerelease, right.prerelease) {
        case (nil, nil):
            return .orderedSame
        case (nil, _):
            return .orderedDescending
        case (_, nil):
            return .orderedAscending
        case let (lhsPre?, rhsPre?):
            let count = max(lhsPre.count, rhsPre.count)
            for index in 0..<count {
                if index >= lhsPre.count { return .orderedAscending }
                if index >= rhsPre.count { return .orderedDescending }
                let a = lhsPre[index]
                let b = rhsPre[index]
                if a == b { continue }
                if let ai = Int(a), let bi = Int(b) {
                    return ai < bi ? .orderedAscending : .orderedDescending
                }
                if let _ = Int(a), Int(b) == nil { return .orderedAscending }
                if Int(a) == nil, let _ = Int(b) { return .orderedDescending }
                return a < b ? .orderedAscending : .orderedDescending
            }
            return .orderedSame
        }
    }

    private static func parse(_ value: String) -> (core: [Int], prerelease: [String]?) {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        let parts = trimmed.split(separator: "-", maxSplits: 1, omittingEmptySubsequences: false)
        let core = parts.first.map(String.init) ?? trimmed
        let prerelease: [String]?
        if parts.count > 1, !parts[1].isEmpty {
            prerelease = parts[1].split(separator: ".").map(String.init)
        } else {
            prerelease = nil
        }
        let numbers = core.split(separator: ".").map { Int($0) ?? 0 }
        let padded = numbers + Array(repeating: 0, count: max(0, 3 - numbers.count))
        return (Array(padded.prefix(3)), prerelease)
    }
}

struct DistributionUpdateService: Sendable {
    static let defaultManifestURL = DistributionManifest.defaultManifestURL
    static let defaultHistoryURL = DistributionManifest.defaultHistoryURL
    static let allowedHost = DistributionManifest.allowedHost
    static let defaultTimeoutInterval: TimeInterval = 15
    static let defaultMaxManifestBytes = 2 * 1024 * 1024
    static let defaultMaxHistoryBytes = 8 * 1024 * 1024

    let session: URLSession
    let manifestURL: URL
    let historyURL: URL
    let allowedHost: String
    let currentVersion: String
    let architectureProvider: @Sendable () -> String
    let logWriter: any AppLogWriting
    let timeoutInterval: TimeInterval
    let maxManifestBytes: Int
    let maxHistoryBytes: Int

    init(
        session: URLSession = .shared,
        manifestURL: URL = DistributionUpdateService.defaultManifestURL,
        historyURL: URL? = nil,
        allowedHost: String = DistributionUpdateService.allowedHost,
        currentVersion: String? = nil,
        architectureProvider: @escaping @Sendable () -> String = {
            DistributionUpdateService.currentArchitecture
        },
        logWriter: any AppLogWriting = NoopAppLogWriter(),
        timeoutInterval: TimeInterval = DistributionUpdateService.defaultTimeoutInterval,
        maxManifestBytes: Int = DistributionUpdateService.defaultMaxManifestBytes,
        maxHistoryBytes: Int = DistributionUpdateService.defaultMaxHistoryBytes
    ) {
        self.session = session
        self.manifestURL = manifestURL
        self.historyURL = historyURL ?? manifestURL.deletingLastPathComponent()
            .appendingPathComponent("history.json")
        self.allowedHost = allowedHost
        self.currentVersion = currentVersion
            ?? (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.0.0")
        self.architectureProvider = architectureProvider
        self.logWriter = logWriter
        self.timeoutInterval = max(1, timeoutInterval)
        self.maxManifestBytes = max(1, maxManifestBytes)
        self.maxHistoryBytes = max(1, maxHistoryBytes)
    }

    static var currentArchitecture: String {
        #if arch(arm64)
        return "arm64"
        #elseif arch(x86_64)
        return "x86_64"
        #else
        return "arm64"
        #endif
    }

    func checkForUpdate() async throws -> AppUpdate? {
        await logWriter.log(
            level: .info,
            event: "update_check_started",
            details: "version=\(currentVersion) source=distribution"
        )
        var request = URLRequest(
            url: manifestURL,
            cachePolicy: .reloadIgnoringLocalCacheData,
            timeoutInterval: timeoutInterval
        )
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("MyToken/\(currentVersion)", forHTTPHeaderField: "User-Agent")

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch is CancellationError {
            await logWriter.log(level: .warning, event: "update_check_cancelled", details: "source=distribution")
            throw CancellationError()
        } catch {
            let reason = "国内更新源网络请求失败：\(GitHubUpdateService.errorReason(for: error))"
            await logWriter.log(
                level: .error,
                event: "update_check_distribution_network_failed",
                details: String(describing: error)
            )
            throw UpdateServiceError.unavailable(reason)
        }
        guard let http = response as? HTTPURLResponse else {
            await logWriter.log(level: .error, event: "update_check_distribution_invalid_response", details: nil)
            throw UpdateServiceError.unavailable("国内更新源返回了非 HTTP 响应")
        }
        await logWriter.log(
            level: .info,
            event: "update_check_response",
            details: "source=distribution status=\(http.statusCode)"
        )
        guard (200..<300).contains(http.statusCode) else {
            await logWriter.log(
                level: .error,
                event: "update_check_distribution_failed",
                details: "status=\(http.statusCode)"
            )
            throw UpdateServiceError.unavailable("国内更新源返回 HTTP \(http.statusCode)")
        }
        if http.expectedContentLength > Int64(maxManifestBytes) || data.count > maxManifestBytes {
            await logWriter.log(level: .error, event: "update_check_distribution_too_large", details: nil)
            throw UpdateServiceError.invalidResponse("国内更新源响应内容过大")
        }

        let manifest: DistributionManifest
        do {
            manifest = try DistributionManifest.parse(data: data, allowedHost: allowedHost)
        } catch let error as UpdateServiceError {
            await logWriter.log(
                level: .error,
                event: "update_check_distribution_invalid_manifest",
                details: GitHubUpdateService.reasonDescription(error)
            )
            throw error
        }
        guard UpdateVersionComparator.compare(manifest.version, currentVersion) == .orderedDescending else {
            await logWriter.log(
                level: .info,
                event: "update_check_succeeded",
                details: "result=no_update source=distribution version=\(manifest.version)"
            )
            return nil
        }
        let architecture = architectureProvider()
        guard let asset = manifest.asset(forArchitecture: architecture) else {
            await logWriter.log(
                level: .error,
                event: "update_check_distribution_asset_missing",
                details: "version=\(manifest.version) arch=\(architecture)"
            )
            throw UpdateServiceError.invalidResponse(
                "国内更新源未提供适用于 \(architecture) 的安装包"
            )
        }
        let releaseURL = manifest.releasePageURL
            ?? URL(string: "https://github.com/\(GitHubUpdateService.repository)/releases/tag/v\(manifest.version)")
            ?? GitHubUpdateService.releasesPageURL
        await logWriter.log(
            level: .info,
            event: "update_check_succeeded",
            details: "version=\(manifest.version) source=distribution"
        )
        return AppUpdate(
            version: manifest.version,
            releaseURL: releaseURL,
            downloadURL: asset.url,
            notes: manifest.notes,
            publishedAt: manifest.publishedAt,
            assetName: asset.filename,
            releaseTag: nil,
            expectedSHA256: asset.sha256,
            checksumAssetURL: nil
        )
    }

    func fetchReleaseHistory() async throws -> [AppReleaseHistoryItem] {
        await logWriter.log(
            level: .info,
            event: "update_history_started",
            details: "version=\(currentVersion) source=distribution"
        )
        var request = URLRequest(
            url: historyURL,
            cachePolicy: .reloadIgnoringLocalCacheData,
            timeoutInterval: timeoutInterval
        )
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("MyToken/\(currentVersion)", forHTTPHeaderField: "User-Agent")

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch is CancellationError {
            await logWriter.log(
                level: .warning,
                event: "update_history_cancelled",
                details: "source=distribution"
            )
            throw CancellationError()
        } catch {
            let reason = "国内更新源网络请求失败：\(GitHubUpdateService.errorReason(for: error))"
            await logWriter.log(
                level: .error,
                event: "update_history_network_failed",
                details: String(describing: error)
            )
            throw UpdateServiceError.unavailable(reason)
        }
        guard let http = response as? HTTPURLResponse else {
            await logWriter.log(level: .error, event: "update_history_invalid_response", details: nil)
            throw UpdateServiceError.unavailable("国内更新源返回了非 HTTP 响应")
        }
        await logWriter.log(
            level: .info,
            event: "update_history_response",
            details: "source=distribution status=\(http.statusCode)"
        )
        guard (200..<300).contains(http.statusCode) else {
            await logWriter.log(
                level: .error,
                event: "update_history_failed",
                details: "status=\(http.statusCode)"
            )
            throw UpdateServiceError.unavailable("国内更新源返回 HTTP \(http.statusCode)")
        }
        if http.expectedContentLength > Int64(maxHistoryBytes) || data.count > maxHistoryBytes {
            await logWriter.log(level: .error, event: "update_history_too_large", details: nil)
            throw UpdateServiceError.invalidResponse("国内更新源响应内容过大")
        }

        let history: DistributionReleaseHistory
        do {
            history = try DistributionReleaseHistory.parse(data: data)
        } catch {
            await logWriter.log(
                level: .error,
                event: "update_history_invalid",
                details: GitHubUpdateService.reasonDescription(error)
            )
            throw error
        }
        for issue in history.issues {
            switch issue.kind {
            case .skippedEntry:
                await logWriter.log(
                    level: .warning,
                    event: "update_history_entry_skipped",
                    details: "index=\(issue.index) reason=\(issue.reason)"
                )
            case .releaseURLFallback:
                await logWriter.log(
                    level: .warning,
                    event: "update_history_release_url_fallback",
                    details: "index=\(issue.index) version=\(issue.version ?? "unknown") reason=\(issue.reason)"
                )
            }
        }
        let items = history.historyItems()
        await logWriter.log(
            level: .info,
            event: "update_history_loaded",
            details: "source=distribution count=\(items.count) first=\(items.first?.version ?? "none")"
        )
        return items
    }
}

/// 按用户偏好组合国内分发源与既有 GitHub 通道；下载与历史沿用 `GitHubUpdateService` 的校验/安装链路。
struct PreferredUpdateService: UpdateChecking, Sendable {
    let github: GitHubUpdateService
    let distribution: DistributionUpdateService
    let preferenceProvider: @Sendable () -> UpdateSourcePreference
    let logWriter: any AppLogWriting

    init(
        github: GitHubUpdateService,
        distribution: DistributionUpdateService? = nil,
        preferenceProvider: @escaping @Sendable () -> UpdateSourcePreference = {
            UpdateSourcePreference.load(from: .standard)
        },
        logWriter: (any AppLogWriting)? = nil
    ) {
        self.github = github
        let resolvedLogWriter = logWriter ?? github.logWriter
        self.distribution = distribution ?? DistributionUpdateService(
            session: github.session,
            currentVersion: github.currentVersion,
            logWriter: resolvedLogWriter
        )
        self.preferenceProvider = preferenceProvider
        self.logWriter = resolvedLogWriter
    }

    func checkForUpdate() async throws -> AppUpdate? {
        switch preferenceProvider() {
        case .githubOnly:
            return try await github.checkForUpdate()
        case .domesticPreferred:
            return try await checkDomesticFirst()
        case .githubPreferred:
            return try await checkGitHubFirst()
        }
    }

    func fetchReleaseHistory() async throws -> [AppReleaseHistoryItem] {
        switch preferenceProvider() {
        case .githubOnly:
            return try await github.fetchReleaseHistory()
        case .domesticPreferred:
            return try await fetchReleaseHistoryDomesticFirst()
        case .githubPreferred:
            return try await fetchReleaseHistoryGitHubFirst()
        }
    }

    func download(
        _ update: AppUpdate,
        progress: @escaping @Sendable (Double?) async -> Void
    ) async throws -> URL {
        try await github.download(update, progress: progress)
    }

    private func checkDomesticFirst() async throws -> AppUpdate? {
        do {
            return try await distribution.checkForUpdate()
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            let distributionReason = GitHubUpdateService.reasonDescription(error)
            await logWriter.log(
                level: .warning,
                event: "update_check_distribution_fallback",
                details: "preference=domesticPreferred reason=\(distributionReason)"
            )
            do {
                return try await github.checkForUpdate()
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                let githubReason = GitHubUpdateService.reasonDescription(error)
                await logWriter.log(
                    level: .error,
                    event: "update_check_fallback_failed",
                    details: "distribution=\(distributionReason) github=\(githubReason)"
                )
                throw UpdateServiceError.unavailable(
                    "国内更新源失败：\(distributionReason)；GitHub 更新源失败：\(githubReason)"
                )
            }
        }
    }

    private func fetchReleaseHistoryDomesticFirst() async throws -> [AppReleaseHistoryItem] {
        do {
            return try await distribution.fetchReleaseHistory()
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            let distributionReason = GitHubUpdateService.reasonDescription(error)
            await logWriter.log(
                level: .warning,
                event: "update_history_distribution_fallback",
                details: "preference=domesticPreferred reason=\(distributionReason)"
            )
            do {
                return try await github.fetchReleaseHistory()
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                let githubReason = GitHubUpdateService.reasonDescription(error)
                await logWriter.log(
                    level: .error,
                    event: "update_history_fallback_failed",
                    details: "distribution=\(distributionReason) github=\(githubReason)"
                )
                throw UpdateServiceError.unavailable(
                    "国内更新源失败：\(distributionReason)；GitHub 更新源失败：\(githubReason)"
                )
            }
        }
    }

    private func fetchReleaseHistoryGitHubFirst() async throws -> [AppReleaseHistoryItem] {
        do {
            return try await github.fetchReleaseHistory()
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            let githubReason = GitHubUpdateService.reasonDescription(error)
            await logWriter.log(
                level: .warning,
                event: "update_history_github_fallback",
                details: "preference=githubPreferred reason=\(githubReason)"
            )
            do {
                return try await distribution.fetchReleaseHistory()
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                let distributionReason = GitHubUpdateService.reasonDescription(error)
                await logWriter.log(
                    level: .error,
                    event: "update_history_fallback_failed",
                    details: "github=\(githubReason) distribution=\(distributionReason)"
                )
                throw UpdateServiceError.unavailable(
                    "GitHub 更新源失败：\(githubReason)；国内更新源失败：\(distributionReason)"
                )
            }
        }
    }

    private func checkGitHubFirst() async throws -> AppUpdate? {
        do {
            return try await github.checkForUpdate()
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            let githubReason = GitHubUpdateService.reasonDescription(error)
            await logWriter.log(
                level: .warning,
                event: "update_check_github_fallback",
                details: "preference=githubPreferred reason=\(githubReason)"
            )
            do {
                return try await distribution.checkForUpdate()
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                let distributionReason = GitHubUpdateService.reasonDescription(error)
                await logWriter.log(
                    level: .error,
                    event: "update_check_fallback_failed",
                    details: "github=\(githubReason) distribution=\(distributionReason)"
                )
                throw UpdateServiceError.unavailable(
                    "GitHub 更新源失败：\(githubReason)；国内更新源失败：\(distributionReason)"
                )
            }
        }
    }
}
