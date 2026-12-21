import Foundation

enum ProviderID: String, Codable, CaseIterable, Identifiable, Sendable {
    case routin
    case deepseek
    case glm
    case volcengine
    case newAPI
    case commandCode
    case xiaomi
    case opencode
    case stepfun
    case minimax
    case opendesign
    case grsai

    var id: String { rawValue }

    /// 别名头像、分享卡片等所有供应商品牌位置共享同一份 Logo 资源映射。
    var logoAssetName: String {
        switch self {
        case .routin: return "ProviderRoutinLogo"
        case .deepseek: return "ProviderDeepseekLogo"
        case .glm: return "ProviderGLMLogo"
        case .volcengine: return "ProviderVolcengineLogo"
        case .newAPI: return "ProviderNewAPILogo"
        case .commandCode: return "ProviderCommandCodeLogo"
        case .xiaomi: return "ProviderXiaomiLogo"
        case .opencode: return "ProviderOpenCodeLogo"
        case .stepfun: return "ProviderStepFunLogo"
        case .minimax: return "ProviderMiniMaxLogo"
        case .opendesign: return "ProviderOpenDesignLogo"
        case .grsai: return "ProviderGrsaiLogo"
        }
    }

    /// 添加凭证时默认填入对应供应商的控制台地址；New API 为自建服务，由接口地址动态决定。
    var defaultConsoleURL: String? {
        switch self {
        case .routin: return "https://routin.ai/dashboard"
        case .deepseek: return "https://platform.deepseek.com"
        case .glm: return "https://open.bigmodel.cn"
        case .volcengine: return "https://console.volcengine.com/ark"
        case .newAPI: return nil
        case .commandCode: return "https://commandcode.ai"
        case .xiaomi: return "https://platform.xiaomimimo.com"
        case .opencode: return "https://opencode.ai/console"
        case .stepfun: return "https://platform.stepfun.com"
        case .minimax: return "https://platform.minimax.cn"
        case .opendesign: return "https://open-design.ai"
        case .grsai: return "https://grsai.com"
        }
    }
}

enum CredentialKind: String, Codable, Sendable {
    case bearerAPIKey
    case apiKey
    case accessKeyPair
}

struct ProviderCapability: OptionSet, Codable, Hashable, Sendable {
    let rawValue: Int

    static let quotaWindow = Self(rawValue: 1 << 0)
    static let balance = Self(rawValue: 1 << 1)
    static let tokenUsage = Self(rawValue: 1 << 2)
    static let modelBreakdown = Self(rawValue: 1 << 3)
    static let toolBreakdown = Self(rawValue: 1 << 4)
    static let resetTime = Self(rawValue: 1 << 5)
    static let planDetection = Self(rawValue: 1 << 6)

    init(rawValue: Int) {
        self.rawValue = rawValue
    }
}

struct CredentialField: Codable, Equatable, Hashable, Sendable {
    let id: String
    let label: String
    let isSecret: Bool
    let isRequired: Bool
    let placeholder: String?

    init(
        id: String,
        label: String,
        isSecret: Bool,
        isRequired: Bool = true,
        placeholder: String? = nil
    ) {
        self.id = id
        self.label = label
        self.isSecret = isSecret
        self.isRequired = isRequired
        self.placeholder = placeholder
    }
}

struct ProviderDescriptor: Codable, Equatable, Identifiable, Sendable {
    let id: ProviderID
    let displayName: String
    let shortCode: String
    let iconName: String
    let capabilities: ProviderCapability
    let credentialSchemas: [CredentialKind: [CredentialField]]

    var identifier: ProviderID { id }

    init(
        id: ProviderID,
        displayName: String,
        shortCode: String,
        iconName: String,
        capabilities: ProviderCapability,
        credentialSchemas: [CredentialKind: [CredentialField]]
    ) {
        self.id = id
        self.displayName = displayName
        self.shortCode = shortCode
        self.iconName = iconName
        self.capabilities = capabilities
        self.credentialSchemas = credentialSchemas
    }
}

struct ProviderCredential: Sendable {
    let credentialID: UUID?
    let providerID: ProviderID
    let kind: CredentialKind
    let secret: String
    let secondarySecret: String?
    let metadata: [String: String]

    init(
        credentialID: UUID? = nil,
        providerID: ProviderID,
        kind: CredentialKind,
        secret: String,
        secondarySecret: String? = nil,
        metadata: [String: String] = [:]
    ) {
        self.credentialID = credentialID
        self.providerID = providerID
        self.kind = kind
        self.secret = secret
        self.secondarySecret = secondarySecret
        self.metadata = metadata
    }
}
