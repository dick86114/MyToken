import Foundation

/// 已暂存到应用私有目录、等待用户点击「重启并更新」的安装包记录。
struct StagedUpdate: Equatable, Sendable {
    let update: AppUpdate
    let fileURL: URL
    let token: String
}

enum UpdateStagingError: Error, Equatable {
    case invalidDownload(size: Int64)
    case createDirectoryFailed
    case moveFailed(String)
    case metadataWriteFailed
}

/// 更新包暂存目录：`Application Support/MyToken/UpdateStaging/`。
/// 目录权限 `0700`、文件权限 `0600`，只保留当前最新版本的一份 DMG 与元数据。
actor UpdateStagingStore {
    private struct StagingMetadata: Codable {
        let update: AppUpdate
        let token: String
        let fileName: String
    }

    nonisolated static let defaultDirectoryURL: URL = {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSHomeDirectory())
                .appendingPathComponent("Library", isDirectory: true)
                .appendingPathComponent("Application Support", isDirectory: true)
        return support
            .appendingPathComponent("MyToken", isDirectory: true)
            .appendingPathComponent("UpdateStaging", isDirectory: true)
    }()

    private static let metadataFileName = "staging.json"

    nonisolated let directoryURL: URL
    private let maxFileSize: Int64

    init(
        directoryURL: URL = UpdateStagingStore.defaultDirectoryURL,
        maxFileSize: Int64 = GitHubUpdateService.defaultMaxDownloadBytes
    ) {
        self.directoryURL = directoryURL
        self.maxFileSize = max(1, maxFileSize)
    }

    /// 把下载完成的 DMG 移入私有暂存目录并记录元数据；旧版本暂存会被清理。
    func stage(
        downloadedURL: URL,
        update: AppUpdate,
        token: String = UUID().uuidString
    ) throws -> StagedUpdate {
        let fileManager = FileManager.default
        let attributes = try? fileManager.attributesOfItem(atPath: downloadedURL.path)
        let size = (attributes?[.size] as? NSNumber)?.int64Value ?? 0
        guard attributes != nil,
              (attributes?[.type] as? FileAttributeType) == .typeRegular,
              size > 0,
              size <= maxFileSize else {
            throw UpdateStagingError.invalidDownload(size: size)
        }

        try ensureDirectory()
        removeAllContents()
        let fileName = Self.stagedFileName(for: update.version)
        let destination = directoryURL.appendingPathComponent(fileName, isDirectory: false)
        do {
            try moveOrCopy(from: downloadedURL, to: destination)
            try fileManager.setAttributes(
                [.posixPermissions: 0o600],
                ofItemAtPath: destination.path
            )
            let metadata = StagingMetadata(update: update, token: token, fileName: fileName)
            let data = try JSONEncoder().encode(metadata)
            try writeMetadata(data)
        } catch {
            try? fileManager.removeItem(at: destination)
            if let stagingError = error as? UpdateStagingError,
               stagingError == .metadataWriteFailed {
                removeMetadataFile()
            }
            throw error
        }

        return StagedUpdate(update: update, fileURL: destination, token: token)
    }

    /// 查找与当前检测结果匹配且校验通过的暂存包；不匹配或校验失败时清理暂存并返回 nil。
    func loadStagedUpdate(for update: AppUpdate) -> StagedUpdate? {
        guard let metadata = readMetadata(),
              metadata.update.version == update.version,
              let fileURL = safeFileURL(fileName: metadata.fileName),
              isFileValid(at: fileURL, expectedSHA256: update.expectedSHA256 ?? metadata.update.expectedSHA256) else {
            clear()
            return nil
        }

        let effectiveUpdate: AppUpdate
        if update.expectedSHA256 == nil, metadata.update.expectedSHA256 != nil {
            effectiveUpdate = AppUpdate(
                version: update.version,
                releaseURL: update.releaseURL,
                downloadURL: update.downloadURL,
                notes: update.notes,
                publishedAt: update.publishedAt,
                assetName: update.assetName ?? metadata.update.assetName,
                releaseTag: update.releaseTag ?? metadata.update.releaseTag,
                expectedSHA256: metadata.update.expectedSHA256,
                checksumAssetURL: update.checksumAssetURL ?? metadata.update.checksumAssetURL
            )
        } else {
            effectiveUpdate = update
        }
        return StagedUpdate(
            update: effectiveUpdate,
            fileURL: fileURL,
            token: metadata.token
        )
    }

    /// 安装前再次校验暂存包仍存在、大小合法且 SHA-256（若已知）匹配。
    func validate(_ staged: StagedUpdate) -> Bool {
        guard let metadata = readMetadata(),
              metadata.token == staged.token,
              metadata.update.version == staged.update.version,
              let fileURL = safeFileURL(fileName: metadata.fileName),
              fileURL.standardizedFileURL.path == staged.fileURL.standardizedFileURL.path else {
            return false
        }
        return isFileValid(
            at: fileURL,
            expectedSHA256: staged.update.expectedSHA256 ?? metadata.update.expectedSHA256
        )
    }

    /// 只丢弃属于指定 token 的暂存结果，避免旧任务的迟到清理误删新版本暂存。
    func discard(token: String) {
        guard let metadata = readMetadata(), metadata.token == token else {
            return
        }
        clear()
    }

    /// 清理暂存目录内的所有文件（目录保持 `0700`）。
    func clear() {
        removeAllContents()
    }

    private func ensureDirectory() throws {
        let fileManager = FileManager.default
        if !fileManager.fileExists(atPath: directoryURL.path) {
            do {
                try fileManager.createDirectory(
                    at: directoryURL,
                    withIntermediateDirectories: true,
                    attributes: [.posixPermissions: 0o700]
                )
            } catch {
                throw UpdateStagingError.createDirectoryFailed
            }
        }
        try fileManager.setAttributes(
            [.posixPermissions: 0o700],
            ofItemAtPath: directoryURL.path
        )
    }

    private func removeAllContents() {
        let fileManager = FileManager.default
        guard fileManager.fileExists(atPath: directoryURL.path) else {
            return
        }
        let contents = (try? fileManager.contentsOfDirectory(
            at: directoryURL,
            includingPropertiesForKeys: nil
        )) ?? []
        for url in contents {
            try? fileManager.removeItem(at: url)
        }
    }

    private func removeMetadataFile() {
        let metadataURL = directoryURL.appendingPathComponent(Self.metadataFileName, isDirectory: false)
        try? FileManager.default.removeItem(at: metadataURL)
    }

    private func moveOrCopy(from source: URL, to destination: URL) throws {
        let fileManager = FileManager.default
        if fileManager.fileExists(atPath: destination.path) {
            try? fileManager.removeItem(at: destination)
        }
        do {
            try fileManager.moveItem(at: source, to: destination)
        } catch {
            do {
                try fileManager.copyItem(at: source, to: destination)
                try? fileManager.removeItem(at: source)
            } catch {
                try? fileManager.removeItem(at: destination)
                throw UpdateStagingError.moveFailed(error.localizedDescription)
            }
        }
    }

    private func writeMetadata(_ data: Data) throws {
        let metadataURL = directoryURL.appendingPathComponent(Self.metadataFileName, isDirectory: false)
        do {
            try data.write(to: metadataURL, options: .atomic)
            try FileManager.default.setAttributes(
                [.posixPermissions: 0o600],
                ofItemAtPath: metadataURL.path
            )
        } catch {
            throw UpdateStagingError.metadataWriteFailed
        }
    }

    private func readMetadata() -> StagingMetadata? {
        let metadataURL = directoryURL.appendingPathComponent(Self.metadataFileName, isDirectory: false)
        guard let data = try? Data(contentsOf: metadataURL) else {
            return nil
        }
        return try? JSONDecoder().decode(StagingMetadata.self, from: data)
    }

    private func safeFileURL(fileName: String) -> URL? {
        guard !fileName.isEmpty,
              fileName == URL(fileURLWithPath: fileName).lastPathComponent,
              !fileName.contains("/"),
              fileName != ".",
              fileName != ".." else {
            return nil
        }
        return directoryURL.appendingPathComponent(fileName, isDirectory: false)
    }

    private func isFileValid(at url: URL, expectedSHA256: String?) -> Bool {
        let fileManager = FileManager.default
        guard let attributes = try? fileManager.attributesOfItem(atPath: url.path),
              (attributes[.type] as? FileAttributeType) == .typeRegular,
              let size = (attributes[.size] as? NSNumber)?.int64Value,
              size > 0,
              size <= maxFileSize else {
            return false
        }
        let expected = expectedSHA256?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if let expected, !expected.isEmpty {
            guard GitHubUpdateService.isSHA256Hex(expected),
                  let actual = try? GitHubUpdateService.sha256Hex(ofFileAt: url) else {
                return false
            }
            return actual == expected
        }
        return true
    }

    private static func stagedFileName(for version: String) -> String {
        let allowed = CharacterSet(
            charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._-"
        )
        let sanitized = version.unicodeScalars.map { scalar -> String in
            allowed.contains(scalar) ? String(scalar) : "_"
        }.joined()
        return "MyToken-\(sanitized.isEmpty ? "update" : sanitized).dmg"
    }
}
