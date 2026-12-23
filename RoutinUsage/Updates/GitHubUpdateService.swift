import AppKit
import CryptoKit
import Foundation

struct AppUpdate: Equatable, Sendable {
    let version: String
    let releaseURL: URL
    let downloadURL: URL
    let notes: String
    let publishedAt: Date?
    /// 安装包资产名，用于在 `SHA256SUMS.txt` 中查找对应校验和。
    let assetName: String?
    /// Release tag，用于 Atom 回退路径在下载时向 `api.github.com` 回查校验元数据。
    let releaseTag: String?
    /// 来自 `api.github.com` release 元数据的 SHA-256（64 位十六进制），优先于校验和资产。
    let expectedSHA256: String?
    /// 同一 release 的 `SHA256SUMS.txt` 资产地址；来自 API 元数据且不经过 CDN 镜像。
    let checksumAssetURL: URL?

    init(
        version: String,
        releaseURL: URL,
        downloadURL: URL,
        notes: String,
        publishedAt: Date? = nil,
        assetName: String? = nil,
        releaseTag: String? = nil,
        expectedSHA256: String? = nil,
        checksumAssetURL: URL? = nil
    ) {
        self.version = version
        self.releaseURL = releaseURL
        self.downloadURL = downloadURL
        self.notes = notes
        self.publishedAt = publishedAt
        self.assetName = assetName
        self.releaseTag = releaseTag
        self.expectedSHA256 = expectedSHA256
        self.checksumAssetURL = checksumAssetURL
    }
}

struct AppReleaseHistoryItem: Identifiable, Equatable, Codable, Sendable {
    let version: String
    let releaseURL: URL
    let notes: String
    let publishedAt: Date?

    var id: String { version }
}

enum AppReleaseHistoryState: Equatable, Sendable {
    case idle
    case loading
    case loaded([AppReleaseHistoryItem])
    case failed(String)
}

/// 更新安装完成后跨进程传递的提示内容。除版本号外一并保留日志与发布页，
/// 让新版本首次启动时不依赖网络也能说明本次更新了什么。
struct UpdateCompletionNotice: Codable, Equatable, Sendable {
    static let payloadKey = "updateCompletionNotice.v2"
    static let legacyVersionKey = "updateCompletionVersion"

    let version: String
    let previousVersion: String?
    let notes: String
    let releaseURL: URL
    let publishedAt: Date?

    static func record(
        update: AppUpdate,
        previousVersion: String?,
        defaults: UserDefaults = .standard
    ) {
        let normalizedPreviousVersion = previousVersion?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let notice = UpdateCompletionNotice(
            version: update.version,
            previousVersion: normalizedPreviousVersion?.isEmpty == false
                ? normalizedPreviousVersion
                : nil,
            notes: update.notes,
            releaseURL: update.releaseURL,
            publishedAt: update.publishedAt
        )
        guard let data = try? JSONEncoder().encode(notice) else { return }
        defaults.set(data, forKey: payloadKey)
        defaults.removeObject(forKey: legacyVersionKey)
    }

    static func consume(defaults: UserDefaults = .standard) -> UpdateCompletionNotice? {
        defer {
            defaults.removeObject(forKey: payloadKey)
            defaults.removeObject(forKey: legacyVersionKey)
        }

        if let data = defaults.data(forKey: payloadKey),
           let notice = try? JSONDecoder().decode(UpdateCompletionNotice.self, from: data) {
            return notice
        }

        guard let version = defaults.string(forKey: legacyVersionKey),
              !version.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return nil
        }
        return UpdateCompletionNotice(
            version: version,
            previousVersion: nil,
            notes: "",
            releaseURL: legacyReleaseURL(version: version),
            publishedAt: nil
        )
    }

    private static func legacyReleaseURL(version: String) -> URL {
        URL(string: "https://github.com/\(GitHubUpdateService.repository)/releases/tag/v\(version)")
            ?? GitHubUpdateService.releasesPageURL
    }
}

enum UpdateServiceError: Error, Equatable, Sendable {
    case unavailable(String)
    case invalidResponse(String)
    case downloadFailed(String)
    case verificationFailed(String)
    case installFailed(String)
}

protocol UpdateChecking: Sendable {
    func checkForUpdate() async throws -> AppUpdate?
    func fetchReleaseHistory() async throws -> [AppReleaseHistoryItem]
    func download(
        _ update: AppUpdate,
        progress: @escaping @Sendable (Double?) async -> Void
    ) async throws -> URL
}


struct NoUpdateService: UpdateChecking {
    func checkForUpdate() async throws -> AppUpdate? { nil }
    func fetchReleaseHistory() async throws -> [AppReleaseHistoryItem] { [] }
    func download(
        _ update: AppUpdate,
        progress: @escaping @Sendable (Double?) async -> Void
    ) async throws -> URL {
        throw UpdateServiceError.unavailable("更新服务未配置")
    }
}

struct GitHubUpdateService: UpdateChecking, Sendable {
    static let repository = "dick86114/MyToken"
    static let checksumAssetName = "SHA256SUMS.txt"
    static let defaultMaxDownloadBytes: Int64 = 512 * 1024 * 1024
    static let releasesURL = URL(string: "https://api.github.com/repos/\(repository)/releases?per_page=100")!
    static let releasesPageURL = URL(string: "https://github.com/\(repository)/releases")!
    static let releasesAtomURL = URL(string: "https://github.com/\(repository)/releases.atom")!

    let session: URLSession
    let currentVersion: String
    let logWriter: any AppLogWriting
    let maxDownloadBytes: Int64
    /// 返回当前镜像前缀（如 `https://ghfast.top`）；nil 表示 GitHub 直连。
    let mirrorBaseProvider: @Sendable () -> String?
    /// 返回用户设置的 GitHub API 令牌；nil 表示匿名访问。
    let tokenProvider: @Sendable () -> String?

    init(
        session: URLSession = .shared,
        currentVersion: String? = nil,
        logWriter: any AppLogWriting = NoopAppLogWriter(),
        mirrorBaseProvider: @escaping @Sendable () -> String? = {
            UserDefaults.standard.string(forKey: "updateMirrorBase")
        },
        tokenProvider: @escaping @Sendable () -> String? = { nil },
        maxDownloadBytes: Int64 = GitHubUpdateService.defaultMaxDownloadBytes
    ) {
        self.session = session
        self.currentVersion = currentVersion ?? (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.0.0")
        self.logWriter = logWriter
        self.mirrorBaseProvider = mirrorBaseProvider
        self.tokenProvider = tokenProvider
        self.maxDownloadBytes = max(1, maxDownloadBytes)
    }

    /// CDN 模式下把 `https://github.com/...` 地址套上镜像前缀；其余地址原样返回。
    private func rewritten(_ url: URL, mirror: String?) -> URL {
        guard let mirror,
              !mirror.isEmpty,
              Self.isHTTPSMirror(mirror),
              url.scheme == "https",
              url.host == "github.com" else {
            return url
        }
        return URL(string: "\(mirror)/\(url.absoluteString)") ?? url
    }

    private static func isHTTPSMirror(_ raw: String) -> Bool {
        guard let components = URLComponents(string: raw.trimmingCharacters(in: .whitespacesAndNewlines)),
              components.scheme?.lowercased() == "https",
              let host = components.host,
              !host.isEmpty else { return false }
        return true
    }

    private func rewrittenString(_ value: String, mirror: String?) -> String {
        guard let url = URL(string: value) else { return value }
        return rewritten(url, mirror: mirror).absoluteString
    }

    /// 把底层网络错误翻译成用户能判断的原因；未覆盖的情况保留系统描述。
    static func errorReason(for error: Error) -> String {
        guard let urlError = error as? URLError else {
            return String(describing: error)
        }
        switch urlError.code {
        case .notConnectedToInternet:
            return "当前无网络连接"
        case .timedOut:
            return "网络请求超时"
        case .cannotFindHost, .dnsLookupFailed:
            return "无法解析 GitHub 域名（DNS 异常）"
        case .cannotConnectToHost:
            return "无法连接 GitHub 服务器"
        case .networkConnectionLost:
            return "网络连接中断"
        case .secureConnectionFailed,
             .serverCertificateHasBadDate,
             .serverCertificateUntrusted,
             .serverCertificateHasUnknownRoot,
             .serverCertificateNotYetValid,
             .clientCertificateRejected,
             .clientCertificateRequired:
            return "TLS 安全连接失败（可能是网络代理或证书问题）"
        default:
            return urlError.localizedDescription
        }
    }

    static func decodeErrorReason(_ error: Error) -> String {
        if let decodingError = error as? DecodingError {
            return String(describing: decodingError)
        }
        return String(describing: error)
    }

    /// 取出 `UpdateServiceError` 里的原因文案，便于把两条通道的失败拼给用户看。
    static func reasonDescription(_ error: Error) -> String {
        guard let serviceError = error as? UpdateServiceError else {
            return errorReason(for: error)
        }
        switch serviceError {
        case let .unavailable(reason):
            return reason
        case let .invalidResponse(reason):
            return reason
        case let .downloadFailed(reason):
            return reason
        case let .verificationFailed(reason):
            return reason
        case let .installFailed(message):
            return message
        }
    }

    /// 两条通道都失败时的原因：纯网络问题只描述一次，其他情况以 API 侧为主并附带备用通道结果。
    static func fallbackFailureReason(apiReason: String, atomReason: String) -> String {
        if apiReason.contains("网络请求失败") || atomReason.contains("网络请求失败") {
            return atomReason
        }
        return "\(apiReason)；备用通道失败：\(atomReason)"
    }

    private static func releasesURL(page: Int) -> URL {
        guard page > 1,
              var components = URLComponents(url: releasesURL, resolvingAgainstBaseURL: false) else {
            return releasesURL
        }
        var queryItems = components.queryItems ?? []
        queryItems.append(URLQueryItem(name: "page", value: "\(page)"))
        components.queryItems = queryItems
        return components.url ?? releasesURL
    }

    private static func releasesPageURL(page: Int) -> URL {
        guard page > 1,
              var components = URLComponents(url: releasesPageURL, resolvingAgainstBaseURL: false) else {
            return releasesPageURL
        }
        components.queryItems = [URLQueryItem(name: "page", value: "\(page)")]
        return components.url ?? releasesPageURL
    }

    func checkForUpdate() async throws -> AppUpdate? {
        await logWriter.log(
            level: .info,
            event: "update_check_started",
            details: "version=\(currentVersion) mirror=\(mirrorBaseProvider() ?? "direct")"
        )
        let mirror = mirrorBaseProvider()
        let releases: [ReleaseDTO]
        do {
            releases = try await fetchReleases(mirror: mirror)
        } catch is CancellationError {
            throw CancellationError()
        } catch let apiError as UpdateServiceError {
            // GitHub API 可能限流，Atom 源无论是否启用镜像都应作为回退路径。
            do {
                return try await checkForUpdateFromAtom(mirror: mirror)
            } catch is CancellationError {
                throw CancellationError()
            } catch let atomError as UpdateServiceError {
                await logWriter.log(
                    level: .error,
                    event: "update_check_fallback_failed",
                    details: "api=\(Self.reasonDescription(apiError)) atom=\(Self.reasonDescription(atomError))"
                )
                throw UpdateServiceError.unavailable(
                    Self.fallbackFailureReason(
                        apiReason: Self.reasonDescription(apiError),
                        atomReason: Self.reasonDescription(atomError)
                    )
                )
            }
        } catch {
            return try await checkForUpdateFromAtom(mirror: mirror)
        }
        let macOSReleases = releases
            .filter { Self.isMacOSRelease(tagName: $0.tagName) }
        let release = macOSReleases
            .filter { $0.assets.contains { $0.name.hasSuffix(".dmg") } }
            .max(by: {
                Self.compare(Self.normalize($0.tagName), Self.normalize($1.tagName)) == .orderedAscending
            })
        guard let release else {
            await logWriter.log(level: .info, event: "update_check_succeeded", details: "result=no_macos_release")
            return nil
        }
        let version = Self.normalize(release.tagName)
        guard Self.compare(version, currentVersion) == .orderedDescending else {
            await logWriter.log(level: .info, event: "update_check_succeeded", details: "result=no_update")
            return nil
        }
        guard let asset = release.assets.first(where: { $0.name.hasSuffix(".dmg") }),
              let downloadURL = URL(string: rewrittenString(asset.browserDownloadURL, mirror: mirror)) else {
            await logWriter.log(level: .error, event: "update_check_asset_missing", details: "version=\(version)")
            throw UpdateServiceError.invalidResponse("版本 \(version) 未提供可安装的 DMG 安装包")
        }
        guard let releaseURL = URL(string: rewrittenString(release.htmlURL ?? "", mirror: mirror)) else {
            await logWriter.log(level: .error, event: "update_check_release_url_invalid", details: "version=\(version)")
            throw UpdateServiceError.invalidResponse("版本 \(version) 的发布页地址无效")
        }
        let checksumAsset = release.assets.first(where: { $0.name == Self.checksumAssetName })
        await logWriter.log(level: .info, event: "update_check_succeeded", details: "version=\(version)")
        return AppUpdate(
            version: version,
            releaseURL: releaseURL,
            downloadURL: downloadURL,
            notes: release.body ?? "",
            publishedAt: Self.parseISO8601(release.publishedAt),
            assetName: asset.name,
            releaseTag: release.tagName,
            expectedSHA256: Self.normalizedSHA256Digest(asset.digest),
            checksumAssetURL: checksumAsset.flatMap { Self.trustedGitHubURL($0.browserDownloadURL) }
        )
    }

    func fetchReleaseHistory() async throws -> [AppReleaseHistoryItem] {
        let mirror = mirrorBaseProvider()
        await logWriter.log(
            level: .info,
            event: "release_history_started",
            details: "version=\(currentVersion) mirror=\(mirror ?? "direct")"
        )
        let releases: [ReleaseDTO]
        do {
            releases = try await fetchAllReleases(mirror: mirror)
        } catch {
            await logWriter.log(level: .warning, event: "release_history_html_fallback", details: nil)
            do {
                let history = try await fetchReleaseHistoryFromHTML(mirror: mirror)
                if !history.isEmpty {
                    return history
                }
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                await logWriter.log(
                    level: .warning,
                    event: "release_history_html_failed",
                    details: String(describing: error)
                )
            }
            await logWriter.log(level: .warning, event: "release_history_atom_fallback", details: nil)
            return try await fetchReleaseHistoryFromAtom(mirror: mirror)
        }
        var seen = Set<String>()
        // 主发布 vX 由双端共用：仅 Android 单独发布过的 vX 没有 DMG，
        // 不计入 macOS 历史，避免混入只属于 Android 的更新说明。
        let history = releases
            .filter {
                Self.isMacOSRelease(tagName: $0.tagName)
                    && $0.assets.contains { $0.name.hasSuffix(".dmg") }
            }
            .compactMap { release -> AppReleaseHistoryItem? in
                let version = Self.normalize(release.tagName)
                guard !version.isEmpty, seen.insert(version).inserted,
                      let releaseURL = URL(string: rewrittenString(release.htmlURL ?? "", mirror: mirror)) else {
                    return nil
                }
                return AppReleaseHistoryItem(
                    version: version,
                    releaseURL: releaseURL,
                    notes: release.body ?? "",
                    publishedAt: Self.parseISO8601(release.publishedAt)
                )
            }
            .sorted {
                Self.compare($0.version, $1.version) == .orderedDescending
            }
        await logWriter.log(
            level: .info,
            event: "release_history_loaded",
            details: "source=api count=\(history.count) first=\(history.first?.version ?? "none")"
        )
        return history
    }

    private func fetchAllReleases(mirror: String?) async throws -> [ReleaseDTO] {
        var allReleases: [ReleaseDTO] = []
        var page = 1
        while page <= 50 {
            let releases = try await fetchReleases(mirror: mirror, page: page)
            allReleases.append(contentsOf: releases)
            guard releases.count == 100 else { break }
            page += 1
        }
        return allReleases
    }

    private func fetchReleases(mirror: String?, page: Int = 1) async throws -> [ReleaseDTO] {
        var request = URLRequest(
            url: Self.releasesURL(page: page),
            cachePolicy: .reloadIgnoringLocalCacheData,
            timeoutInterval: 30
        )
        request.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        request.setValue("MyToken/\(currentVersion)", forHTTPHeaderField: "User-Agent")
        if let token = tokenProvider()?.trimmingCharacters(in: .whitespacesAndNewlines), !token.isEmpty {
            request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch is CancellationError {
            await logWriter.log(level: .warning, event: "update_check_cancelled", details: "source=api")
            throw CancellationError()
        } catch {
            await logWriter.log(
                level: .error,
                event: "update_check_network_failed",
                details: String(describing: error)
            )
            throw UpdateServiceError.unavailable("GitHub API 网络请求失败：\(Self.errorReason(for: error))")
        }
        guard let http = response as? HTTPURLResponse else {
            await logWriter.log(level: .error, event: "update_check_invalid_response", details: "source=api")
            throw UpdateServiceError.unavailable("GitHub API 返回了非 HTTP 响应")
        }
        await logWriter.log(
            level: .info,
            event: "update_check_response",
            details: "source=api status=\(http.statusCode)"
        )
        if http.statusCode == 403 || http.statusCode == 429 {
            await logWriter.log(
                level: .warning,
                event: "update_check_rate_limited",
                details: "status=\(http.statusCode)"
            )
            throw UpdateServiceError.unavailable(
                "GitHub 接口限流（HTTP \(http.statusCode)），请稍后重试"
            )
        }
        if http.statusCode == 401 {
            throw UpdateServiceError.unavailable("GitHub 令牌无效或没有仓库读取权限（HTTP 401）")
        }
        guard (200..<300).contains(http.statusCode) else {
            throw UpdateServiceError.unavailable("GitHub API 返回 HTTP \(http.statusCode)")
        }
        do {
            if data.first == 91 {
                return try JSONDecoder().decode([ReleaseDTO].self, from: data)
            }
            return [try JSONDecoder().decode(ReleaseDTO.self, from: data)]
        } catch {
            await logWriter.log(
                level: .error,
                event: "update_check_decode_failed",
                details: String(describing: error)
            )
            throw UpdateServiceError.invalidResponse("GitHub API 更新数据解析失败：\(Self.decodeErrorReason(error))")
        }
    }

    private func checkForUpdateFromAtom(mirror: String?) async throws -> AppUpdate? {
        let releases = try await fetchAtomReleases(mirror: mirror)
        // Atom 只给标题和链接，没有资产清单，所以按“新版本优先”逐个探测 DMG：
        // 只发布了 Android 包的主版本（无 DMG）必须跳过，不能当作 macOS 更新或失败。
        let candidates = releases
            .filter { Self.isMacOSRelease(tagName: $0.version) }
            .filter {
                Self.compare(Self.normalize($0.version), currentVersion) == .orderedDescending
            }
            .sorted {
                Self.compare(
                    Self.normalize($0.version),
                    Self.normalize($1.version)
                ) == .orderedDescending
            }

        for release in candidates {
            let version = Self.normalize(release.version)
            let tag = release.version.hasPrefix("macos-") ? release.version : "v\(version)"
            guard let assetName = try await Self.resolveDMGAssetName(
                    version: version,
                    tag: tag,
                    session: session,
                    mirror: mirror
                  ),
                  let downloadURL = URL(
                    string: rewrittenString(
                      "https://github.com/\(Self.repository)/releases/download/\(tag)/\(assetName)",
                      mirror: mirror
                    )
                  ),
                  let releaseURL = URL(string: rewrittenString(release.releaseURL, mirror: mirror)) else {
                await logWriter.log(
                    level: .warning,
                    event: "update_check_atom_asset_missing",
                    details: "version=\(version) action=skip"
                )
                continue
            }
            await logWriter.log(
                level: .info,
                event: "update_check_succeeded",
                details: "version=\(version) source=atom"
            )
            return AppUpdate(
                version: version,
                releaseURL: releaseURL,
                downloadURL: downloadURL,
                notes: release.notes,
                publishedAt: release.publishedAt,
                assetName: assetName,
                releaseTag: tag
            )
        }

        await logWriter.log(
            level: .info,
            event: "update_check_succeeded",
            details: "result=no_update source=atom candidates=\(candidates.count)"
        )
        return nil
    }

    /// GitHub Releases HTML 仍有分页；Atom 只给最近 10 条，不能作为完整历史来源。
    private func fetchReleaseHistoryFromHTML(mirror: String?) async throws -> [AppReleaseHistoryItem] {
        var page = 1
        var parsedReleases: [HTMLRelease] = []
        while page <= 50 {
            let url = rewritten(Self.releasesPageURL(page: page), mirror: mirror)
            var request = URLRequest(
                url: url,
                cachePolicy: .reloadIgnoringLocalCacheData,
                timeoutInterval: 30
            )
            request.setValue("text/html,application/xhtml+xml", forHTTPHeaderField: "Accept")
            request.setValue("MyToken/\(currentVersion)", forHTTPHeaderField: "User-Agent")

            let data: Data
            let response: URLResponse
            do {
                (data, response) = try await session.data(for: request)
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                throw UpdateServiceError.unavailable("GitHub 发布页网络请求失败：\(Self.errorReason(for: error))")
            }
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                  let html = String(data: data, encoding: .utf8) else {
                if let http = response as? HTTPURLResponse {
                    throw UpdateServiceError.unavailable("GitHub 发布页返回 HTTP \(http.statusCode)")
                }
                throw UpdateServiceError.unavailable("GitHub 发布页返回了非 HTTP 响应或内容不是 UTF-8 文本")
            }

            let releases = Self.parseReleaseHistoryHTML(html)
            if page > 1, releases.isEmpty { break }
            parsedReleases.append(contentsOf: releases)
            guard html.contains("rel=\"next\"") else { break }
            page += 1
        }
        guard !parsedReleases.isEmpty else { throw UpdateServiceError.invalidResponse("GitHub 发布页中没有可解析的版本") }

        var seen = Set<String>()
        let history = parsedReleases
            .filter { Self.isMacOSRelease(tagName: $0.tagName) }
            .compactMap { release -> AppReleaseHistoryItem? in
                let version = Self.normalize(release.tagName)
                guard !version.isEmpty, seen.insert(version).inserted,
                      let releaseURL = URL(string: rewrittenString(
                        "https://github.com/\(Self.repository)/releases/tag/\(release.tagName)",
                        mirror: mirror
                      )) else {
                    return nil
                }
                return AppReleaseHistoryItem(
                    version: version,
                    releaseURL: releaseURL,
                    notes: release.notesHTML,
                    publishedAt: Self.parseISO8601(release.publishedAt)
                )
            }
            .sorted {
                Self.compare($0.version, $1.version) == .orderedDescending
            }
        await logWriter.log(
            level: .info,
            event: "release_history_loaded",
            details: "source=html count=\(history.count) first=\(history.first?.version ?? "none")"
        )
        return history
    }

    private static func parseReleaseHistoryHTML(_ html: String) -> [HTMLRelease] {
        let pattern = "<section id=\"release-([^\"]+)\""
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [] }
        let source = html as NSString
        let matches = regex.matches(in: html, range: NSRange(location: 0, length: source.length))
        return matches.enumerated().compactMap { index, match in
            guard match.numberOfRanges > 1 else { return nil }
            let tagName = source.substring(with: match.range(at: 1))
            let blockStart = match.range.location
            let blockEnd = index + 1 < matches.count ? matches[index + 1].range.location : source.length
            let block = source.substring(with: NSRange(location: blockStart, length: blockEnd - blockStart))
            let publishedAt = firstMatch(pattern: "datetime=\"([^\"]+)\"", in: block)
            let notesHTML = extractDivInnerHTML(
                containing: "data-test-selector=\"body-content\"",
                in: block
            ) ?? ""
            return HTMLRelease(tagName: tagName, notesHTML: notesHTML, publishedAt: publishedAt)
        }
    }

    private static func firstMatch(pattern: String, in value: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
        let source = value as NSString
        guard let match = regex.firstMatch(
            in: value,
            range: NSRange(location: 0, length: source.length)
        ), match.numberOfRanges > 1 else { return nil }
        return source.substring(with: match.range(at: 1))
    }

    private static func extractDivInnerHTML(containing marker: String, in value: String) -> String? {
        guard let markerRange = value.range(of: marker),
              let openingEnd = value[markerRange.upperBound...].firstIndex(of: ">") else {
            return nil
        }
        let contentStart = value.index(after: openingEnd)
        guard let regex = try? NSRegularExpression(
            pattern: "</?div\\b[^>]*>",
            options: [.caseInsensitive]
        ) else { return nil }
        let searchRange = NSRange(contentStart..<value.endIndex, in: value)
        var depth = 0
        for match in regex.matches(in: value, range: searchRange) {
            guard let range = Range(match.range, in: value) else { continue }
            let token = String(value[range])
            if token.hasPrefix("</") {
                if depth == 0 {
                    return String(value[contentStart..<range.lowerBound])
                }
                depth -= 1
            } else if !token.hasSuffix("/>") {
                depth += 1
            }
        }
        return nil
    }

    private func fetchReleaseHistoryFromAtom(mirror: String?) async throws -> [AppReleaseHistoryItem] {
        let releases = try await fetchAtomReleases(mirror: mirror)
        await logWriter.log(
            level: .info,
            event: "release_history_atom_parsed",
            details: "count=\(releases.count) first=\(releases.first?.version ?? "none")"
        )
        var seen = Set<String>()
        let history = releases
            .compactMap { release -> AppReleaseHistoryItem? in
                guard Self.isMacOSRelease(tagName: release.version) else { return nil }
                let version = Self.normalize(release.version)
                guard !version.isEmpty, seen.insert(version).inserted,
                      let releaseURL = URL(string: rewrittenString(release.releaseURL, mirror: mirror)) else {
                    return nil
                }
                return AppReleaseHistoryItem(
                    version: version,
                    releaseURL: releaseURL,
                    notes: release.notes,
                    publishedAt: release.publishedAt
                )
            }
            .sorted {
                Self.compare($0.version, $1.version) == .orderedDescending
            }
        await logWriter.log(
            level: .info,
            event: "release_history_loaded",
            details: "source=atom count=\(history.count) first=\(history.first?.version ?? "none")"
        )
        return history
    }

    private func fetchAtomReleases(mirror: String?) async throws -> [AtomRelease] {
        await logWriter.log(level: .info, event: "update_check_atom_started", details: nil)
        var request = URLRequest(
            url: rewritten(Self.releasesAtomURL, mirror: mirror),
            cachePolicy: .reloadIgnoringLocalCacheData,
            timeoutInterval: 30
        )
        request.setValue("application/atom+xml", forHTTPHeaderField: "Accept")
        request.setValue("MyToken/\(currentVersion)", forHTTPHeaderField: "User-Agent")

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch is CancellationError {
            await logWriter.log(level: .warning, event: "update_check_cancelled", details: "source=atom")
            throw CancellationError()
        } catch {
            await logWriter.log(
                level: .error,
                event: "update_check_atom_network_failed",
                details: String(describing: error)
            )
            throw UpdateServiceError.unavailable("Atom Feed 网络请求失败：\(Self.errorReason(for: error))")
        }
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            await logWriter.log(level: .error, event: "update_check_atom_failed", details: "response=invalid")
            if let http = response as? HTTPURLResponse {
                throw UpdateServiceError.unavailable("Atom Feed 返回 HTTP \(http.statusCode)")
            }
            throw UpdateServiceError.unavailable("Atom Feed 返回了非 HTTP 响应或请求失败")
        }
        await logWriter.log(
            level: .info,
            event: "update_check_response",
            details: "source=atom status=\(http.statusCode)"
        )

        let releases = AtomReleaseParser().parseAll(data: data)
        guard !releases.isEmpty else {
            await logWriter.log(level: .error, event: "update_check_atom_decode_failed", details: nil)
            throw UpdateServiceError.invalidResponse("Atom Feed 数据为空或格式无效")
        }
        return releases
    }

    private static func resolveDMGAssetName(
        version: String,
        tag: String,
        session: URLSession,
        mirror: String?
    ) async throws -> String? {
        let baseURL = "https://github.com/\(repository)/releases/download/\(tag)"
        let candidates = [
            "MyToken-\(version)-arm64.dmg",
            "MyToken-\(version)-x86_64.dmg",
            "MyToken.dmg",
        ]
        for candidate in candidates {
            guard let url = URL(string: "\(baseURL)/\(candidate)") else { continue }
            var request = URLRequest(
                url: {
                    guard let mirror, url.host == "github.com" else { return url }
                    return URL(string: "\(mirror)/\(url.absoluteString)") ?? url
                }(),
                timeoutInterval: 30
            )
            request.httpMethod = "HEAD"
            do {
                let (_, response) = try await session.data(for: request)
                if let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) {
                    return candidate
                }
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                continue
            }
        }
        return nil
    }

    func download(
        _ update: AppUpdate,
        progress: @escaping @Sendable (Double?) async -> Void
    ) async throws -> URL {
        let mirror = mirrorBaseProvider()
        let downloadURL = rewritten(update.downloadURL, mirror: mirror)
        await logWriter.log(
            level: .info,
            event: "update_download_started",
            details: "version=\(update.version) mirror=\(mirror ?? "direct")"
        )
        do {
            let finalURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("MyToken-\(update.version).dmg")
            let downloadedURL = try await streamDownload(
                from: downloadURL,
                to: finalURL,
                progress: progress
            )
            do {
                // 完整性校验：校验基准只来自 api.github.com 的 release 元数据，
                // CDN 镜像只负责传输 DMG 字节，不能决定或改写期望的 SHA-256。
                let baseline = try await resolveVerificationBaseline(for: update)
                let actualSHA256 = try Self.sha256Hex(ofFileAt: downloadedURL)
                guard actualSHA256 == baseline.sha256 else {
                    throw UpdateServiceError.verificationFailed(
                        "更新包 SHA-256 与发布摘要不一致（期望 \(Self.shortHash(baseline.sha256))，实际 \(Self.shortHash(actualSHA256))）"
                    )
                }
                await logWriter.log(
                    level: .info,
                    event: "update_verification_succeeded",
                    details: "version=\(update.version) source=\(baseline.source)"
                )

                let bytes = (try? FileManager.default.attributesOfItem(atPath: downloadedURL.path)[.size] as? Int) ?? 0
                await logWriter.log(
                    level: .info,
                    event: "update_download_succeeded",
                    details: "version=\(update.version) bytes=\(bytes)"
                )
                return downloadedURL
            } catch {
                try? FileManager.default.removeItem(at: downloadedURL)
                throw error
            }
        } catch is CancellationError {
            await logWriter.log(level: .warning, event: "update_download_cancelled", details: "version=\(update.version)")
            throw CancellationError()
        } catch let error as UpdateServiceError {
            if case let .verificationFailed(reason) = error {
                await logWriter.log(
                    level: .error,
                    event: "update_verification_failed",
                    details: "version=\(update.version) reason=\(reason)"
                )
            } else {
                await logWriter.log(
                    level: .error,
                    event: "update_download_failed",
                    details: "version=\(update.version) error=\(String(describing: error))"
                )
            }
            throw error
        } catch {
            await logWriter.log(
                level: .error,
                event: "update_download_failed",
                details: "version=\(update.version) error=\(String(describing: error))"
            )
            throw UpdateServiceError.downloadFailed("网络传输失败：\(Self.errorReason(for: error))")
        }
    }

    private struct VerificationBaseline {
        let sha256: String
        let source: String
    }

    /// 以分块 delegate 流式写入临时文件，替代逐字节迭代；同时施加上限并在失败时清理半成品。
    private func streamDownload(
        from url: URL,
        to finalURL: URL,
        progress: @escaping @Sendable (Double?) async -> Void
    ) async throws -> URL {
        let partURL = finalURL.deletingLastPathComponent().appendingPathComponent(
            ".\(finalURL.lastPathComponent).\(UUID().uuidString).part"
        )
        var streamContinuation: AsyncStream<UpdateDownloadEvent>.Continuation?
        let events = AsyncStream<UpdateDownloadEvent> { continuation in
            streamContinuation = continuation
        }
        guard let continuation = streamContinuation else {
            throw UpdateServiceError.downloadFailed("无法初始化更新包下载")
        }
        let delegate = UpdateDownloadDelegate(
            partURL: partURL,
            maxBytes: maxDownloadBytes,
            continuation: continuation
        )
        let downloadSession = URLSession(
            configuration: session.configuration,
            delegate: delegate,
            delegateQueue: nil
        )
        var request = URLRequest(
            url: url,
            cachePolicy: .reloadIgnoringLocalCacheData,
            timeoutInterval: 60
        )
        request.setValue("MyToken/\(currentVersion)", forHTTPHeaderField: "User-Agent")
        let task = downloadSession.dataTask(with: request)
        return try await withTaskCancellationHandler {
            defer { downloadSession.invalidateAndCancel() }
            task.resume()
            var failure: Error?
            var completed = false
            loop: for await event in events {
                switch event {
                case let .progress(value):
                    await progress(value)
                case .completed:
                    completed = true
                case let .failure(error):
                    failure = error
                    break loop
                }
            }
            if let failure {
                try? FileManager.default.removeItem(at: partURL)
                throw failure
            }
            guard completed else {
                try? FileManager.default.removeItem(at: partURL)
                if Task.isCancelled {
                    throw CancellationError()
                }
                throw UpdateServiceError.downloadFailed("更新包下载未完成")
            }
            try? FileManager.default.removeItem(at: finalURL)
            do {
                try FileManager.default.moveItem(at: partURL, to: finalURL)
            } catch {
                try? FileManager.default.removeItem(at: partURL)
                throw UpdateServiceError.downloadFailed(
                    "保存更新包失败：\(error.localizedDescription)"
                )
            }
            return finalURL
        } onCancel: {
            task.cancel()
        }
    }

    private func resolveVerificationBaseline(for update: AppUpdate) async throws -> VerificationBaseline {
        if let digest = update.expectedSHA256?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
           Self.isSHA256Hex(digest) {
            return VerificationBaseline(sha256: digest, source: "digest")
        }
        if let checksumURL = update.checksumAssetURL, let assetName = update.assetName {
            return try await manifestBaseline(checksumURL: checksumURL, assetName: assetName)
        }
        // Atom 回退路径没有资产元数据：下载时直接向 api.github.com 回查同一 release 的元数据。
        if let tag = update.releaseTag, let assetName = update.assetName {
            let release = try await fetchReleaseMetadata(tag: tag)
            guard let asset = release.assets.first(where: { $0.name == assetName }) else {
                throw UpdateServiceError.verificationFailed("发布信息中未找到安装包 \(assetName) 的校验信息")
            }
            if let digest = Self.normalizedSHA256Digest(asset.digest) {
                return VerificationBaseline(sha256: digest, source: "digest")
            }
            if let checksumAsset = release.assets.first(where: { $0.name == Self.checksumAssetName }),
               let checksumURL = Self.trustedGitHubURL(checksumAsset.browserDownloadURL) {
                return try await manifestBaseline(checksumURL: checksumURL, assetName: assetName)
            }
        }
        throw UpdateServiceError.verificationFailed(
            "无法获取更新包校验信息（发布未提供 SHA-256 摘要，且缺少 SHA256SUMS.txt）"
        )
    }

    private func fetchReleaseMetadata(tag: String) async throws -> ReleaseDTO {
        guard let url = Self.releaseMetadataURL(tag: tag) else {
            throw UpdateServiceError.verificationFailed("发布 tag 无法构造校验信息查询地址")
        }
        var request = URLRequest(
            url: url,
            cachePolicy: .reloadIgnoringLocalCacheData,
            timeoutInterval: 30
        )
        request.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        request.setValue("MyToken/\(currentVersion)", forHTTPHeaderField: "User-Agent")
        if let token = tokenProvider()?.trimmingCharacters(in: .whitespacesAndNewlines), !token.isEmpty {
            request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw UpdateServiceError.verificationFailed(
                "无法从 GitHub API 获取发布校验信息：\(Self.errorReason(for: error))"
            )
        }
        guard let http = response as? HTTPURLResponse else {
            throw UpdateServiceError.verificationFailed("GitHub API 返回了非 HTTP 响应，无法获取发布校验信息")
        }
        guard (200..<300).contains(http.statusCode) else {
            throw UpdateServiceError.verificationFailed(
                "GitHub API 返回 HTTP \(http.statusCode)，无法获取发布校验信息"
            )
        }
        do {
            return try JSONDecoder().decode(ReleaseDTO.self, from: data)
        } catch {
            throw UpdateServiceError.verificationFailed("GitHub API 发布校验信息解析失败")
        }
    }

    private func manifestBaseline(checksumURL: URL, assetName: String) async throws -> VerificationBaseline {
        guard Self.isTrustedChecksumURL(checksumURL) else {
            throw UpdateServiceError.verificationFailed("更新包校验和地址不受信任")
        }
        var request = URLRequest(
            url: checksumURL,
            cachePolicy: .reloadIgnoringLocalCacheData,
            timeoutInterval: 30
        )
        request.setValue("text/plain", forHTTPHeaderField: "Accept")
        request.setValue("MyToken/\(currentVersion)", forHTTPHeaderField: "User-Agent")
        // 校验和资产直接向 GitHub 获取，不经过 CDN 镜像，也不向 github.com 发送 GitHub 令牌。
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw UpdateServiceError.verificationFailed(
                "无法读取 SHA256SUMS.txt：\(Self.errorReason(for: error))"
            )
        }
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            if let http = response as? HTTPURLResponse {
                throw UpdateServiceError.verificationFailed(
                    "读取 SHA256SUMS.txt 失败（HTTP \(http.statusCode)）"
                )
            }
            throw UpdateServiceError.verificationFailed("读取 SHA256SUMS.txt 失败（非 HTTP 响应）")
        }
        let manifest = Self.parseChecksumManifest(String(decoding: data, as: UTF8.self))
        guard let expected = manifest[assetName], Self.isSHA256Hex(expected) else {
            throw UpdateServiceError.verificationFailed(
                "SHA256SUMS.txt 中未找到 \(assetName) 的校验和"
            )
        }
        return VerificationBaseline(sha256: expected.lowercased(), source: "sha256sums")
    }

    /// 解析 GitHub Release API asset 的 `digest`（形如 `sha256:<64 位十六进制>`）。
    static func normalizedSHA256Digest(_ raw: String?) -> String? {
        guard let raw = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              raw.hasPrefix("sha256:") else { return nil }
        let hex = String(raw.dropFirst("sha256:".count))
        return isSHA256Hex(hex) ? hex : nil
    }

    static func isSHA256Hex(_ value: String) -> Bool {
        guard value.count == 64 else { return false }
        return value.allSatisfy { "0123456789abcdefABCDEF".contains($0) }
    }

    static func sha256Hex(of data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    /// 流式计算大文件摘要，避免把整包 DMG 读入内存。
    static func sha256Hex(ofFileAt url: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var hasher = SHA256()
        while true {
            let chunk = try handle.read(upToCount: 1024 * 1024) ?? Data()
            if chunk.isEmpty { break }
            hasher.update(data: chunk)
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    static func shortHash(_ value: String) -> String {
        "\(value.prefix(12))…"
    }

    /// 解析 `shasum -a 256` 生成的校验和清单（`<sha256>  <文件名>`），返回文件名到小写摘要的映射。
    static func parseChecksumManifest(_ text: String) -> [String: String] {
        var manifest: [String: String] = [:]
        for rawLine in text.split(whereSeparator: \.isNewline) {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty, !line.hasPrefix("#") else { continue }
            let parts = line.split(whereSeparator: { $0 == " " || $0 == "\t" }).map(String.init)
            guard parts.count >= 2, isSHA256Hex(parts[0]) else { continue }
            var name = parts[1...].joined(separator: " ")
            if name.hasPrefix("*") { name.removeFirst() }
            while name.hasPrefix("./") { name.removeFirst(2) }
            guard !name.isEmpty else { continue }
            manifest[name] = parts[0].lowercased()
        }
        return manifest
    }

    static func releaseMetadataURL(tag: String) -> URL? {
        let encoded = tag.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? tag
        return URL(string: "https://api.github.com/repos/\(repository)/releases/tags/\(encoded)")
    }

    static func isTrustedChecksumURL(_ url: URL) -> Bool {
        guard url.scheme?.lowercased() == "https",
              let host = url.host?.lowercased() else { return false }
        return host == "github.com" || host == "api.github.com"
    }

    private static func trustedGitHubURL(_ raw: String) -> URL? {
        guard let url = URL(string: raw), isTrustedChecksumURL(url) else { return nil }
        return url
    }

    private struct ReleaseDTO: Decodable {
        let tagName: String
        let htmlURL: String?
        let body: String?
        let publishedAt: String?
        let assets: [AssetDTO]
        enum CodingKeys: String, CodingKey {
            case tagName = "tag_name"
            case htmlURL = "html_url"
            case body
            case publishedAt = "published_at"
            case assets
        }
    }
    private struct AssetDTO: Decodable {
        let name: String
        let browserDownloadURL: String
        let digest: String?
        enum CodingKeys: String, CodingKey {
            case name
            case browserDownloadURL = "browser_download_url"
            case digest
        }
    }
    private static func normalize(_ value: String) -> String {
        value.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "^(macos-|android-)?v", with: "", options: .regularExpression)
    }

    /// 主发布（vX.Y.Z）与平台发布（macos-vX.Y.Z）都算 macOS 更新候选。
    static func isMacOSRelease(tagName: String) -> Bool {
        tagName.range(of: "^(macos-)?v[0-9]+\\.[0-9]+\\.[0-9]+$", options: .regularExpression) != nil
    }
    private static func compare(_ lhs: String, _ rhs: String) -> ComparisonResult {
        let a = lhs.split(separator: ".").compactMap { Int($0) }
        let b = rhs.split(separator: ".").compactMap { Int($0) }
        for index in 0..<max(a.count, b.count) {
            let av = index < a.count ? a[index] : 0; let bv = index < b.count ? b[index] : 0
            if av != bv { return av < bv ? .orderedAscending : .orderedDescending }
        }
        return .orderedSame
    }

    private static func parseISO8601(_ value: String?) -> Date? {
        guard let value else { return nil }
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let date = formatter.date(from: value) {
            return date
        }
        formatter.formatOptions = [.withInternetDateTime]
        return formatter.date(from: value)
    }
}

private struct HTMLRelease {
    let tagName: String
    let notesHTML: String
    let publishedAt: String?
}

private struct AtomRelease {
    let version: String
    let releaseURL: String
    let notes: String
    let publishedAt: Date?
}

private final class AtomReleaseParser: NSObject, XMLParserDelegate {
    private var currentText = ""
    private var inEntry = false
    private var version: String?
    private var releaseURL: String?
    private var publishedText: String?
    private var notes = ""
    private var releases: [AtomRelease] = []

    func parseAll(data: Data) -> [AtomRelease] {
        let parser = XMLParser(data: data)
        parser.delegate = self
        _ = parser.parse()
        return releases
    }

    func parser(
        _ parser: XMLParser,
        didStartElement elementName: String,
        namespaceURI: String?,
        qualifiedName qName: String?,
        attributes attributeDict: [String: String] = [:]
    ) {
        guard !inEntry else {
            currentText = ""
            if elementName == "link", attributeDict["rel"] == "alternate" {
                releaseURL = attributeDict["href"]
            }
            return
        }
        if elementName == "entry" {
            inEntry = true
            currentText = ""
            version = nil
            releaseURL = nil
            publishedText = nil
            notes = ""
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        guard inEntry else { return }
        currentText.append(string)
    }

    func parser(
        _ parser: XMLParser,
        didEndElement elementName: String,
        namespaceURI: String?,
        qualifiedName qName: String?
    ) {
        guard inEntry else { return }
        let text = currentText.trimmingCharacters(in: .whitespacesAndNewlines)
        switch elementName {
        case "id" where version == nil:
            version = text.split(separator: "/").last.map(String.init)
        case "title":
            if version == nil {
                version = text.split(whereSeparator: { $0 == "v" || $0 == " " }).last.map(String.init)
            }
        case "content":
            notes = text
        case "published", "updated":
            if publishedText == nil {
                publishedText = text
            }
        case "entry":
            inEntry = false
            if let version, let releaseURL {
                let formatter = ISO8601DateFormatter()
                formatter.formatOptions = [.withInternetDateTime]
                releases.append(
                    AtomRelease(
                        version: version,
                        releaseURL: releaseURL,
                        notes: notes,
                        publishedAt: publishedText.flatMap(formatter.date(from:))
                    )
                )
            }
        default:
            break
        }
        currentText = ""
    }
}

private enum UpdateDownloadEvent: @unchecked Sendable {
    case progress(Double?)
    case completed(Int64)
    case failure(Error)
}

/// 分块接收下载响应并直接写入临时 `.part` 文件，超出大小上限或写入失败时立即终止。
private final class UpdateDownloadDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private let partURL: URL
    private let maxBytes: Int64
    private let continuation: AsyncStream<UpdateDownloadEvent>.Continuation
    private var fileHandle: FileHandle?
    private var expectedBytes: Int64?
    private var receivedBytes: Int64 = 0
    private var lastReportedProgress: Double = -1
    private var terminalSent = false
    private var responseValidated = false

    init(
        partURL: URL,
        maxBytes: Int64,
        continuation: AsyncStream<UpdateDownloadEvent>.Continuation
    ) {
        self.partURL = partURL
        self.maxBytes = maxBytes
        self.continuation = continuation
    }

    deinit {
        closeFile()
    }

    private func closeFile() {
        try? fileHandle?.close()
        fileHandle = nil
    }

    private func fail(_ error: Error) {
        guard !terminalSent else { return }
        terminalSent = true
        closeFile()
        continuation.yield(.failure(error))
        continuation.finish()
    }

    private var limitDescription: String {
        "\(maxBytes / (1024 * 1024)) MB"
    }

    func urlSession(
        _ session: URLSession,
        dataTask: URLSessionDataTask,
        didReceive response: URLResponse,
        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
    ) {
        guard !terminalSent else {
            completionHandler(.cancel)
            return
        }
        guard let http = response as? HTTPURLResponse else {
            fail(UpdateServiceError.downloadFailed("下载地址返回了非 HTTP 响应"))
            completionHandler(.cancel)
            return
        }
        guard (200..<300).contains(http.statusCode) else {
            fail(UpdateServiceError.downloadFailed("下载地址返回 HTTP \(http.statusCode)"))
            completionHandler(.cancel)
            return
        }
        if http.expectedContentLength > maxBytes {
            fail(UpdateServiceError.downloadFailed("更新包大小超过上限（\(limitDescription)）"))
            completionHandler(.cancel)
            return
        }
        expectedBytes = http.expectedContentLength > 0 ? http.expectedContentLength : nil
        do {
            try? FileManager.default.removeItem(at: partURL)
            try FileManager.default.createDirectory(
                at: partURL.deletingLastPathComponent(),
                withIntermediateDirectories: true
            )
            guard FileManager.default.createFile(atPath: partURL.path, contents: nil) else {
                fail(UpdateServiceError.downloadFailed("无法创建更新包临时文件"))
                completionHandler(.cancel)
                return
            }
            fileHandle = try FileHandle(forWritingTo: partURL)
        } catch {
            fail(UpdateServiceError.downloadFailed("无法创建更新包临时文件：\(error.localizedDescription)"))
            completionHandler(.cancel)
            return
        }
        responseValidated = true
        completionHandler(.allow)
    }

    func urlSession(
        _ session: URLSession,
        dataTask: URLSessionDataTask,
        didReceive data: Data
    ) {
        guard !terminalSent, responseValidated else { return }
        receivedBytes += Int64(data.count)
        guard receivedBytes <= maxBytes else {
            fail(UpdateServiceError.downloadFailed("更新包大小超过上限（\(limitDescription)）"))
            dataTask.cancel()
            return
        }
        do {
            try fileHandle?.write(contentsOf: data)
        } catch {
            fail(UpdateServiceError.downloadFailed("写入更新包失败：\(error.localizedDescription)"))
            dataTask.cancel()
            return
        }
        if let total = expectedBytes, total > 0 {
            let current = min(max(Double(receivedBytes) / Double(total), 0), 1)
            if current - lastReportedProgress >= 0.01 || current >= 1 {
                lastReportedProgress = current
                continuation.yield(.progress(current))
            }
        } else if receivedBytes > 0, lastReportedProgress < 0 {
            lastReportedProgress = 0
            continuation.yield(.progress(nil))
        }
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didCompleteWithError error: Error?
    ) {
        guard !terminalSent else { return }
        if let error {
            if let urlError = error as? URLError, urlError.code == .cancelled {
                fail(CancellationError())
            } else {
                fail(error)
            }
            return
        }
        closeFile()
        guard receivedBytes > 0 else {
            fail(UpdateServiceError.downloadFailed("更新包下载内容为空"))
            return
        }
        terminalSent = true
        continuation.yield(.completed(receivedBytes))
        continuation.finish()
    }
}

protocol UpdateCommandRunning: Sendable {
    func run(_ path: String, _ arguments: [String]) -> Int32
}

struct SystemUpdateCommandRunner: UpdateCommandRunning {
    func run(_ path: String, _ arguments: [String]) -> Int32 {
        let process = Process()
        process.executableURL = URL(fileURLWithPath: path)
        process.arguments = arguments
        do {
            try process.run()
            process.waitUntilExit()
            return process.terminationStatus
        } catch {
            return -1
        }
    }
}

/// 更新安装的后台 actor：挂载 DMG、复制 app、先备份旧版本到 `.bak` 再替换，
/// 任一步失败都会恢复原应用；仅在完成后回到主线程启动新版本。
actor UpdateInstallationWorker {
    private let commandRunner: any UpdateCommandRunning
    private let destinationDirectory: URL
    private let temporaryDirectory: URL
    private let moveItem: @Sendable (URL, URL) throws -> Void

    init(
        commandRunner: any UpdateCommandRunning = SystemUpdateCommandRunner(),
        destinationDirectory: URL = URL(fileURLWithPath: "/Applications", isDirectory: true),
        temporaryDirectory: URL = FileManager.default.temporaryDirectory,
        moveItem: @escaping @Sendable (URL, URL) throws -> Void = { source, destination in
            try FileManager.default.moveItem(at: source, to: destination)
        }
    ) {
        self.commandRunner = commandRunner
        self.destinationDirectory = destinationDirectory
        self.temporaryDirectory = temporaryDirectory
        self.moveItem = moveItem
    }

    func install(
        dmgURL: URL,
        appName: String
    ) throws -> URL {
        let fileManager = FileManager.default
        let attributes = try? fileManager.attributesOfItem(atPath: dmgURL.path)
        let size = (attributes?[.size] as? NSNumber)?.int64Value ?? 0
        guard let attributes,
              (attributes[.type] as? FileAttributeType) == .typeRegular,
              size > 0,
              size <= GitHubUpdateService.defaultMaxDownloadBytes else {
            throw UpdateServiceError.installFailed("更新包文件无效或超过大小上限")
        }

        let mountPoint = temporaryDirectory.appendingPathComponent(
            "routin-update-\(UUID().uuidString)",
            isDirectory: true
        )
        try fileManager.createDirectory(at: mountPoint, withIntermediateDirectories: true)
        defer {
            _ = commandRunner.run("/usr/bin/hdiutil", ["detach", mountPoint.path, "-quiet"])
            try? fileManager.removeItem(at: mountPoint)
        }
        guard commandRunner.run(
            "/usr/bin/hdiutil",
            ["attach", dmgURL.path, "-nobrowse", "-mountpoint", mountPoint.path]
        ) == 0 else {
            throw UpdateServiceError.installFailed("无法挂载更新磁盘映像")
        }
        let source = mountPoint.appendingPathComponent("\(appName).app", isDirectory: true)
        guard isApplicationBundle(at: source) else {
            throw UpdateServiceError.installFailed("更新包中未找到应用")
        }

        let destination = destinationDirectory.appendingPathComponent(
            "\(appName).app",
            isDirectory: true
        )
        let temporaryDestination = destinationDirectory.appendingPathComponent(
            ".\(appName)-new.app",
            isDirectory: true
        )
        try? fileManager.removeItem(at: temporaryDestination)
        guard commandRunner.run(
            "/usr/bin/ditto",
            [source.path, temporaryDestination.path]
        ) == 0 else {
            try? fileManager.removeItem(at: temporaryDestination)
            throw UpdateServiceError.installFailed("复制新版本失败")
        }
        guard isApplicationBundle(at: temporaryDestination) else {
            try? fileManager.removeItem(at: temporaryDestination)
            throw UpdateServiceError.installFailed("复制后的应用校验失败")
        }

        let backup = URL(fileURLWithPath: destination.path + ".bak")
        var hadExistingApplication = false
        if fileManager.fileExists(atPath: destination.path) {
            try? fileManager.removeItem(at: backup)
            do {
                try moveItem(destination, backup)
            } catch {
                try? fileManager.removeItem(at: temporaryDestination)
                throw UpdateServiceError.installFailed("备份原应用失败")
            }
            hadExistingApplication = true
        }
        do {
            try moveItem(temporaryDestination, destination)
        } catch {
            try? fileManager.removeItem(at: temporaryDestination)
            if hadExistingApplication {
                try? moveItem(backup, destination)
            }
            throw UpdateServiceError.installFailed("替换应用失败，已恢复原版本")
        }
        if hadExistingApplication {
            try? fileManager.removeItem(at: backup)
        }
        return destination
    }

    private func isApplicationBundle(at url: URL) -> Bool {
        var isDirectory: ObjCBool = false
        guard FileManager.default.fileExists(atPath: url.path, isDirectory: &isDirectory),
              isDirectory.boolValue else {
            return false
        }
        return FileManager.default.fileExists(
            atPath: url.appendingPathComponent("Contents/Info.plist").path
        )
    }
}

@MainActor
enum UpdateAppLauncher {
    static func launch(
        destination: URL,
        update: AppUpdate,
        logWriter: any AppLogWriting
    ) {
        let configuration = NSWorkspace.OpenConfiguration()
        configuration.createsNewApplicationInstance = true
        configuration.activates = true
        NSWorkspace.shared.openApplication(at: destination, configuration: configuration) { _, error in
            Task { @MainActor in
                if error == nil {
                    await logWriter.log(level: .info, event: "update_restart_succeeded", details: "version=\(update.version)")
                    NSApplication.shared.terminate(nil)
                    return
                }

                await logWriter.log(
                    level: .error,
                    event: "update_restart_failed",
                    details: String(describing: error)
                )

                // 新版本已复制完成但系统拒绝自动启动时，保留旧进程并给出可操作提示。
                let alert = NSAlert()
                alert.messageText = "更新已安装"
                alert.informativeText = "新版本已安装到“应用程序”文件夹，请手动重新打开 MyToken。"
                alert.alertStyle = .warning
                alert.addButton(withTitle: "好")
                NSApp.activate(ignoringOtherApps: true)
                alert.runModal()
            }
        }
    }
}

enum UpdateInstaller {
    static func install(
        dmgURL: URL,
        appName: String = "MyToken",
        update: AppUpdate,
        previousVersion: String?,
        logWriter: any AppLogWriting = AppLogStore.shared
    ) async throws {
        let worker = UpdateInstallationWorker()
        let destination = try await worker.install(dmgURL: dmgURL, appName: appName)
        UpdateCompletionNotice.record(
            update: update,
            previousVersion: previousVersion
        )
        await UpdateAppLauncher.launch(
            destination: destination,
            update: update,
            logWriter: logWriter
        )
    }
}
