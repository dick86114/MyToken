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

    func metricCapabilities(for configuration: KeyConfiguration) -> [UsageMetricCapability] {
        guard configuration.credentialKind == .apiKey else { return [] }
        if configuration.metadata["usageKind"] == "plan" {
            return []
        }

        let warningThreshold = configuration.metadata["balanceWarningThreshold"]
            .flatMap { Decimal(string: $0) }
        return [
            UsageMetricCapability(
                metricID: "balance",
                label: "余额",
                presentation: .balance,
                semantic: .balance,
                isMenuBarSelectable: true,
                menuBarPriority: 0,
                defaultAlertEnabled: true,
                defaultAbsoluteAlertThreshold: warningThreshold
            ),
            UsageMetricCapability(
                metricID: "availability",
                label: "账户状态",
                presentation: .status,
                semantic: .status,
                isMenuBarSelectable: false,
                menuBarPriority: nil,
                defaultAlertEnabled: false,
                defaultAbsoluteAlertThreshold: nil
            )
        ]
    }

    func validate(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        try await fetchUsage(credential, now: now)
    }

    func fetchUsage(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        guard credential.providerID == .stepfun,
              credential.kind == .apiKey,
              !credential.secret.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { throw UsageProviderError.invalidCredential }

        switch credential.metadata["usageKind"] ?? "api" {
        case "plan":
            return try await fetchPlanUsage(credential, now: now)
        default:
            return try await fetchAPIUsage(credential, now: now)
        }
    }

    // MARK: - API 按量

    private func fetchAPIUsage(
        _ credential: ProviderCredential,
        now: Date
    ) async throws -> UsageSnapshot {
        let data = try await request(url: Self.accountsEndpoint, apiKey: credential.secret)

        let account: StepFunAccountResponse
        do {
            account = try JSONDecoder().decode(StepFunAccountResponse.self, from: data)
        } catch {
            throw UsageProviderError.invalidResponse
        }

        let allowedModels: [String]
        do {
            allowedModels = try await fetchAllowedModels(credential)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            allowedModels = []
        }

        let isPostpaid = account.type == "postpaid"
        let isAvailable = isPostpaid || account.balance > 0
        let warningThreshold = credential.metadata["balanceWarningThreshold"]
            .flatMap { Decimal(string: $0) }
        let health: UsageMetricHealthState = isPostpaid
            ? .normal
            : UsageMetricHealthEvaluator.balanceState(
                balance: account.balance,
                warningThreshold: warningThreshold,
                isAvailable: isAvailable
            )

        return UsageSnapshot(
            planName: "API 余额",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: allowedModels,
            fetchedAt: now,
            statusText: isAvailable ? nil : "余额不足",
            billingMode: isPostpaid ? "后付费" : "预付费",
            providerID: .stepfun,
            credentialID: credential.credentialID,
            metrics: [
                NormalizedUsageMetric(
                    id: "balance",
                    label: "余额",
                    value: account.balance,
                    unit: .currency,
                    presentation: .balance,
                    semantic: .balance,
                    currencyCode: "CNY",
                    healthState: health
                ),
                NormalizedUsageMetric(
                    id: "toppedUpBalance",
                    label: "充值余额",
                    value: account.totalCashBalance,
                    unit: .currency,
                    presentation: .value,
                    semantic: .value,
                    currencyCode: "CNY",
                    healthState: health
                ),
                NormalizedUsageMetric(
                    id: "grantedBalance",
                    label: "赠金余额",
                    value: account.totalVoucherBalance,
                    unit: .currency,
                    presentation: .value,
                    semantic: .value,
                    currencyCode: "CNY",
                    healthState: health
                ),
                NormalizedUsageMetric(
                    id: "availability",
                    label: "账户状态",
                    value: isAvailable ? 1 : 0,
                    unit: .boolean,
                    presentation: .status,
                    semantic: .status,
                    healthState: isAvailable ? .normal : .unavailable
                )
            ]
        )
    }

    private func fetchAllowedModels(_ credential: ProviderCredential) async throws -> [String] {
        let data = try await request(url: Self.modelsEndpoint, apiKey: credential.secret)
        let payload = try JSONDecoder().decode(StepFunModelsResponse.self, from: data)
        return payload.models
            .compactMap(\.id)
            .filter { !$0.isEmpty }
    }

    // MARK: - Step Plan

    private func fetchPlanUsage(
        _ credential: ProviderCredential,
        now: Date
    ) async throws -> UsageSnapshot {
        throw UsageProviderError.invalidResponse
    }

    // MARK: - Networking

    private func request(url: URL, apiKey: String) async throws -> Data {
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.timeoutInterval = 15
        request.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Accept")

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw UsageProviderError.transport
        }

        guard let httpResponse = response as? HTTPURLResponse else {
            throw UsageProviderError.invalidResponse
        }
        guard (200..<300).contains(httpResponse.statusCode) else {
            switch httpResponse.statusCode {
            case 401, 403:
                throw UsageProviderError.unauthorized
            case 402:
                throw UsageProviderError.providerMessage("阶跃星辰：账户余额不足，请充值")
            case 429:
                throw UsageProviderError.rateLimited
            case 500...599:
                throw UsageProviderError.providerUnavailable
            default:
                throw UsageProviderError.invalidResponse
            }
        }
        return data
    }
}

// MARK: - Decoding

/// 同时接受 JSON 数字与字符串的 Decimal 解码，避免供应商偶发把金额序列化为字符串时整份响应失败。
private struct FlexibleDecimal: Decodable {
    let value: Decimal

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let number = try? container.decode(Decimal.self) {
            value = number
            return
        }
        if let string = try? container.decode(String.self),
           let number = Decimal(string: string.trimmingCharacters(in: .whitespacesAndNewlines)) {
            value = number
            return
        }
        throw DecodingError.dataCorruptedError(
            in: container,
            debugDescription: "无法解析为 Decimal"
        )
    }
}

private struct StepFunAccountResponse: Decodable {
    let type: String?
    let balance: Decimal
    let totalCashBalance: Decimal
    let totalVoucherBalance: Decimal

    private enum CodingKeys: String, CodingKey {
        case type
        case balance
        case totalCashBalance = "total_cash_balance"
        case totalVoucherBalance = "total_voucher_balance"
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        type = try container.decodeIfPresent(String.self, forKey: .type)
        balance = try container.decode(FlexibleDecimal.self, forKey: .balance).value
        totalCashBalance = try container.decodeIfPresent(FlexibleDecimal.self, forKey: .totalCashBalance)?.value ?? 0
        totalVoucherBalance = try container.decodeIfPresent(FlexibleDecimal.self, forKey: .totalVoucherBalance)?.value ?? 0
    }
}

private struct StepFunModelsResponse: Decodable {
    let models: [StepFunModelIdentifier]

    private enum CodingKeys: String, CodingKey {
        case models = "data"
    }
}

private struct StepFunModelIdentifier: Decodable {
    let id: String?
}
