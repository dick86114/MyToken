import Foundation

protocol UsageProvider: Sendable {
    var descriptor: ProviderDescriptor { get }
    func metricCapabilities(for configuration: KeyConfiguration) -> [UsageMetricCapability]
    func validate(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot?
    func fetchUsage(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot?
}

extension UsageProvider {
    func metricCapabilities(for configuration: KeyConfiguration) -> [UsageMetricCapability] { [] }
}

enum UsageProviderError: LocalizedError, Equatable, Sendable {
    case invalidCredential
    case unauthorized
    /// 认证失败，并携带供应商专属的可展示文案（例如 OpenDesign 的 Control Key 失效指引）。
    case unauthorizedMessage(String)
    case rateLimited
    case transport
    case timeout
    case invalidResponse
    case providerUnavailable
    case providerMessage(String)

    var errorDescription: String? {
        switch self {
        case .invalidCredential:
            return "凭证字段不完整，请检查输入"
        case .unauthorized:
            return "凭证无效或没有该供应商权限"
        case let .unauthorizedMessage(message):
            return message
        case .rateLimited:
            return "请求过于频繁，请稍后重试"
        case .transport:
            return "网络连接失败，请检查网络后重试"
        case .timeout:
            return "请求超时，请稍后重试"
        case .invalidResponse:
            return "供应商返回的数据无法识别"
        case .providerUnavailable:
            return "供应商服务暂时不可用"
        case let .providerMessage(message):
            return message
        }
    }

    /// 认证或凭证失败才值得尝试静默续期或提示重新登录；保留 `.invalidCredential` 与旧口径一致。
    var isAuthenticationFailure: Bool {
        switch self {
        case .invalidCredential, .unauthorized, .unauthorizedMessage:
            return true
        case let .providerMessage(message):
            let normalized = message.lowercased()
            return normalized.contains("未登录")
                || normalized.contains("登录已失效")
                || normalized.contains("unauthorized")
                || normalized.contains("invalid token")
                || normalized.contains("认证失败")
        case .rateLimited, .transport, .timeout, .invalidResponse, .providerUnavailable:
            return false
        }
    }
}

struct ProviderRegistry: Sendable {
    private let providers: [ProviderID: any UsageProvider]

    init(providers: [any UsageProvider]) {
        self.providers = Dictionary(uniqueKeysWithValues: providers.map { ($0.descriptor.id, $0) })
    }

    func provider(for id: ProviderID) -> (any UsageProvider)? {
        providers[id]
    }

    func metricCapabilities(for configuration: KeyConfiguration) -> [UsageMetricCapability] {
        provider(for: configuration.providerID)?.metricCapabilities(for: configuration) ?? []
    }

    static let builtInDescriptors: [ProviderDescriptor] = [
        ProviderDescriptor(id: .routin, displayName: "Routin", shortCode: "ROU"),
        ProviderDescriptor(id: .deepseek, displayName: "DeepSeek", shortCode: "DS"),
        ProviderDescriptor(id: .glm, displayName: "GLM", shortCode: "GLM"),
        ProviderDescriptor(id: .volcengine, displayName: "火山方舟", shortCode: "VOL"),
        ProviderDescriptor(id: .newAPI, displayName: "New API", shortCode: "NEW"),
        ProviderDescriptor(id: .commandCode, displayName: "Command Code", shortCode: "CMD"),
        ProviderDescriptor(id: .xiaomi, displayName: "小米 MiMo", shortCode: "MIMO"),
        ProviderDescriptor(id: .opencode, displayName: "OpenCode", shortCode: "OC"),
        ProviderDescriptor(id: .stepfun, displayName: "阶跃星辰", shortCode: "STEP"),
        ProviderDescriptor(id: .minimax, displayName: "MiniMax", shortCode: "MM"),
        ProviderDescriptor(id: .opendesign, displayName: "OpenDesign", shortCode: "OD"),
        ProviderDescriptor(id: .grsai, displayName: "Grsai", shortCode: "GRS")
    ]

    private static let descriptorsByID: [ProviderID: ProviderDescriptor] = Dictionary(
        uniqueKeysWithValues: builtInDescriptors.map { ($0.id, $0) }
    )

    static func descriptor(for id: ProviderID) -> ProviderDescriptor {
        guard let descriptor = descriptorsByID[id] else {
            preconditionFailure("ProviderRegistry 缺少 \(id.rawValue) 的内置描述")
        }
        return descriptor
    }
}
