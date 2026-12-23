import Foundation
/// GitHub 访问令牌只保存在本机；备份设置不允许携带该密钥材料。
protocol GitHubTokenStoring: Sendable {
    func readToken() -> String?
    func saveToken(_ token: String) throws
    func removeToken()
    func tokenMask() -> String?
}

/// GitHub 令牌保存在应用本地存储中，避免启动时触发系统钥匙串授权。
/// 生产路径写入应用私有目录（文件 0600）；`defaults` 初始化器保留给旧版迁移与隔离测试。
final class AppLocalGitHubTokenStore: GitHubTokenStoring, @unchecked Sendable {
    static let storageKey = "github.update.token"

    private let defaults: UserDefaults?
    private let secretFileStore: PrivateSecretFileStore?
    private let storageKey: String

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        self.secretFileStore = nil
        self.storageKey = Self.storageKey
    }

    init(secretFileStore: PrivateSecretFileStore) {
        self.defaults = nil
        self.secretFileStore = secretFileStore
        self.storageKey = Self.storageKey
    }

    func readToken() -> String? {
        let raw: String?
        if let secretFileStore {
            raw = (try? secretFileStore.readData(forKey: storageKey))
                .map { String(decoding: $0, as: UTF8.self) }
        } else {
            raw = defaults?.string(forKey: storageKey)
        }
        return raw?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .nonEmpty
    }

    func saveToken(_ token: String) throws {
        guard let normalized = token.trimmingCharacters(in: .whitespacesAndNewlines).nonEmpty else {
            removeToken()
            return
        }
        if let secretFileStore {
            try secretFileStore.writeData(Data(normalized.utf8), forKey: storageKey)
        } else {
            defaults?.set(normalized, forKey: storageKey)
        }
    }

    func removeToken() {
        if let secretFileStore {
            try? secretFileStore.delete(forKey: storageKey)
        } else {
            defaults?.removeObject(forKey: storageKey)
        }
    }

    func tokenMask() -> String? {
        GitHubTokenMask.mask(readToken())
    }
}

/// UI 只展示前缀和末四位，避免完整令牌留在视图状态或辅助功能里。
enum GitHubTokenMask {
    static func mask(_ token: String?) -> String? {
        guard let token, !token.isEmpty else { return nil }
        guard token.count > 8 else {
            return String(repeating: "•", count: token.count)
        }
        return "\(token.prefix(4))…\(token.suffix(4))"
    }
}

private extension String {
    var nonEmpty: String? {
        isEmpty ? nil : self
    }
}
