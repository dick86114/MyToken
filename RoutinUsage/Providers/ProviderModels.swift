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

struct ProviderDescriptor: Codable, Equatable, Identifiable, Sendable {
    let id: ProviderID
    let displayName: String
    let shortCode: String

    var identifier: ProviderID { id }

    init(
        id: ProviderID,
        displayName: String,
        shortCode: String
    ) {
        self.id = id
        self.displayName = displayName
        self.shortCode = shortCode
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
