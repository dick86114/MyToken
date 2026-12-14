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
            return [
                UsageMetricCapability(
                    metricID: "plan-total",
                    label: "本月额度",
                    presentation: .progress,
                    semantic: .usedQuota,
                    isMenuBarSelectable: true,
                    menuBarPriority: 0,
                    defaultAlertEnabled: true,
                    defaultAbsoluteAlertThreshold: nil
                ),
                UsageMetricCapability(
                    metricID: "plan-status",
                    label: "订阅状态",
                    presentation: .status,
                    semantic: .status,
                    isMenuBarSelectable: false,
                    menuBarPriority: nil,
                    defaultAlertEnabled: false,
                    defaultAbsoluteAlertThreshold: nil
                )
            ]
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
        let data = try await request(url: Self.planUsageEndpoint, apiKey: credential.secret)

        let payload: StepFunPlanResponse
        do {
            payload = try JSONDecoder().decode(StepFunPlanResponse.self, from: data)
        } catch {
            throw UsageProviderError.invalidResponse
        }

        guard let plan = payload.plan,
              plan.state == "known",
              let subscription = plan.subscription
        else {
            throw UsageProviderError.providerMessage(
                "阶跃星辰：当前 API Key 未订阅 Step Plan，请切换为按量计费"
            )
        }

        let quota = payload.quota
        let buckets = quota?.creditBuckets ?? []
        let mainIndex: Int? = buckets.firstIndex(where: { $0.type == "subscription" })
            ?? buckets.enumerated()
                .filter { $0.element.total > 0 || $0.element.remaining > 0 }
                .min { Self.compareExpiry($0.element.expiresAtMs, $1.element.expiresAtMs) }?
                .offset
        guard let mainIndex else {
            throw UsageProviderError.providerMessage(
                "阶跃星辰：Step Plan 暂无可读额度"
            )
        }

        let subscriptionEnd = Self.date(fromMilliseconds: subscription.expiresAtMs)
        let allowed = quota?.allowed ?? false
        let reason = quota?.reason

        // 主额度取套餐桶；其余桶（加油包等）各成一条，并按到期时间升序排列。
        var progressMetrics: [(metric: NormalizedUsageMetric, expiry: Date?)] = []
        for (index, bucket) in buckets.enumerated() {
            let isMain = index == mainIndex
            let expiry = Self.date(fromMilliseconds: bucket.expiresAtMs) ?? subscriptionEnd
            let isBonus = !isMain
            if isBonus, bucket.total <= 0, bucket.remaining <= 0 {
                continue
            }
            let used = max(0, bucket.total - bucket.remaining)
            let percent = Self.usedPercent(used: used, limit: bucket.total)
            progressMetrics.append((
                NormalizedUsageMetric(
                    id: isMain ? "plan-total" : "bonus-\(bucket.type ?? "unknown")",
                    label: isMain ? "本月额度" : "加油包额度",
                    used: used,
                    limit: bucket.total,
                    remaining: bucket.remaining,
                    unit: .token,
                    windowEnd: expiry,
                    presentation: .progress,
                    semantic: .usedQuota,
                    healthState: percent.map(UsageHealthThresholds.healthState(forUsedPercent:)) ?? .unknown
                ),
                expiry
            ))
        }
        progressMetrics.sort { lhs, rhs in
            Self.compareExpiry(lhs.expiry, rhs.expiry)
        }

        var metrics = progressMetrics.map(\.metric)
        metrics.append(
            NormalizedUsageMetric(
                id: "plan-status",
                label: "订阅状态",
                value: allowed ? 1 : 0,
                unit: .boolean,
                presentation: .status,
                semantic: .status,
                healthState: allowed ? .normal : .unavailable
            )
        )

        return UsageSnapshot(
            planName: plan.name ?? "Step Plan",
            subscriptionId: subscription.id,
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            status: allowed ? 1 : 0,
            statusText: allowed ? nil : (reason ?? "不可用"),
            billingMode: Self.billingMode(from: plan.name),
            subscriptionEndAt: subscriptionEnd,
            providerID: .stepfun,
            credentialID: credential.credentialID,
            metrics: metrics
        )
    }

    private static func billingMode(from planName: String?) -> String? {
        guard let planName else { return nil }
        if planName.contains("季付") { return "季付" }
        if planName.contains("年付") { return "年付" }
        if planName.contains("月付") { return "月付" }
        return nil
    }

    private static func date(fromMilliseconds milliseconds: Double?) -> Date? {
        guard let milliseconds else { return nil }
        return Date(timeIntervalSince1970: milliseconds / 1_000)
    }

    private static func usedPercent(used: Decimal, limit: Decimal) -> Double? {
        guard limit > 0 else { return nil }
        return NSDecimalNumber(decimal: used)
            .dividing(by: NSDecimalNumber(decimal: limit))
            .multiplying(by: 100)
            .doubleValue
    }

    private static func compareExpiry<T: Comparable>(_ lhs: T?, _ rhs: T?) -> Bool {
        switch (lhs, rhs) {
        case let (lhs?, rhs?): return lhs < rhs
        case (nil, _?): return false
        case (_?, nil): return true
        case (nil, nil): return false
        }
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

private struct StepFunPlanResponse: Decodable {
    let plan: StepFunPlan?
    let quota: StepFunQuota?
}

private struct StepFunPlan: Decodable {
    let state: String?
    let name: String?
    let subscription: StepFunSubscription?
}

private struct StepFunSubscription: Decodable {
    let id: String?
    let expiresAtMs: Double?

    private enum CodingKeys: String, CodingKey {
        case id
        case expiresAtMs = "expires_at_ms"
    }
}

private struct StepFunQuota: Decodable {
    let allowed: Bool?
    let reason: String?
    let creditBuckets: [StepFunCreditBucket]

    private enum CodingKeys: String, CodingKey {
        case allowed
        case reason
        case creditBuckets = "credit_buckets"
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        allowed = try container.decodeIfPresent(Bool.self, forKey: .allowed)
        reason = try container.decodeIfPresent(String.self, forKey: .reason)
        creditBuckets = try container.decodeIfPresent([StepFunCreditBucket].self, forKey: .creditBuckets) ?? []
    }
}

private struct StepFunCreditBucket: Decodable {
    let type: String?
    let total: Decimal
    let remaining: Decimal
    let expiresAtMs: Double?

    private enum CodingKeys: String, CodingKey {
        case type
        case total
        case remaining
        case expiresAtMs = "expires_at_ms"
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        type = try container.decodeIfPresent(String.self, forKey: .type)
        total = (try? container.decode(FlexibleDecimal.self, forKey: .total).value) ?? 0
        remaining = (try? container.decode(FlexibleDecimal.self, forKey: .remaining).value) ?? 0
        expiresAtMs = try container.decodeIfPresent(Double.self, forKey: .expiresAtMs)
    }
}
