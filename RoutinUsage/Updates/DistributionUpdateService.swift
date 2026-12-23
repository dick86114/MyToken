import Foundation
import Observation

/// 更新检测来源偏好：默认国内分发源优先，失败后自动回退 GitHub 直连/镜像。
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
            return "优先使用国内分发源，失败时自动回退 GitHub 直连/镜像"
        case .githubPreferred:
            return "优先使用 GitHub 直连/镜像，失败时回退国内分发源"
        case .githubOnly:
            return "仅使用 GitHub 直连/镜像，不访问国内分发源"
        }
    }

    var channelSummary: String {
        switch self {
        case .domesticPreferred:
            return "国内源优先（失败自动回退 GitHub 直连/镜像）"
        case .githubPreferred:
            return "GitHub 优先（失败自动回退国内源）"
        case .githubOnly:
            return "仅 GitHub（直连/镜像）"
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

    private static func parseISO8601(_ value: String) -> Date? {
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
    static let allowedHost = DistributionManifest.allowedHost
    static let defaultTimeoutInterval: TimeInterval = 15
    static let defaultMaxManifestBytes = 2 * 1024 * 1024

    let session: URLSession
    let manifestURL: URL
    let allowedHost: String
    let currentVersion: String
    let architectureProvider: @Sendable () -> String
    let logWriter: any AppLogWriting
    let timeoutInterval: TimeInterval
    let maxManifestBytes: Int

    init(
        session: URLSession = .shared,
        manifestURL: URL = DistributionUpdateService.defaultManifestURL,
        allowedHost: String = DistributionUpdateService.allowedHost,
        currentVersion: String? = nil,
        architectureProvider: @escaping @Sendable () -> String = {
            DistributionUpdateService.currentArchitecture
        },
        logWriter: any AppLogWriting = NoopAppLogWriter(),
        timeoutInterval: TimeInterval = DistributionUpdateService.defaultTimeoutInterval,
        maxManifestBytes: Int = DistributionUpdateService.defaultMaxManifestBytes
    ) {
        self.session = session
        self.manifestURL = manifestURL
        self.allowedHost = allowedHost
        self.currentVersion = currentVersion
            ?? (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.0.0")
        self.architectureProvider = architectureProvider
        self.logWriter = logWriter
        self.timeoutInterval = max(1, timeoutInterval)
        self.maxManifestBytes = max(1, maxManifestBytes)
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
        try await github.fetchReleaseHistory()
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
