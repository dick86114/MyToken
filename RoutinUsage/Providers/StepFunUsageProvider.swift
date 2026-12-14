import Foundation

/// 阶跃星辰（StepFun）供应商适配器。
///
/// 两种计费方式使用同一个 Step API Key，由凭证 metadata 的 `usageKind`
/// 显式选择：`api` 走按量余额接口，`plan` 走 Step Plan 额度接口。
struct StepFunUsageProvider: UsageProvider {
    static let accountsEndpoint = URL(string: "https://api.stepfun.com/v1/accounts")!
    static let modelsEndpoint = URL(string: "https://api.stepfun.com/v1/models")!
    static let planUsageEndpoint = URL(string: "https://api.stepfun.com/step_plan/v1/usage")!

    let descriptor: ProviderDescriptor
    private let session: URLSession

    init(session: URLSession = .shared) {
        self.session = session
        self.descriptor = ProviderRegistry.builtInDescriptors.first(where: { $0.id == .stepfun })!
    }

    func metricCapabilities(for configuration: KeyConfiguration) -> [UsageMetricCapability] { [] }

    func validate(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        try await fetchUsage(credential, now: now)
    }

    func fetchUsage(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        guard credential.providerID == .stepfun,
              credential.kind == .apiKey,
              !credential.secret.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { throw UsageProviderError.invalidCredential }
        throw UsageProviderError.invalidResponse
    }
}
