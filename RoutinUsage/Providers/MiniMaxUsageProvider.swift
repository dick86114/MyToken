import Foundation

/// MiniMax 供应商适配器。
///
/// 两种计费方式使用两把不同的 Key，由凭证 metadata 的 `usageKind` 显式选择：
/// `plan`（默认）走 M Plan / Token Plan 套餐用量接口，需要订阅 Key；
/// `api` 走 Admin API 余额接口，需要 Beta 开放的 Admin Key。
///
/// 两种模式各自是一条独立凭证，用户可以同时添加，分别刷新。
struct MiniMaxUsageProvider: UsageProvider {
    static let planUsageEndpoint = URL(
        string: "https://api.minimax.cn/backend/account/token_plan/remains_percent"
    )!
    static let balanceEndpoint = URL(string: "https://api.minimax.cn/v1/admin/balance")!

    /// 新凭证默认套餐模式：M Plan 无 Beta 门槛，避免用户误把 Admin Key 当成普通 Key。
    static let defaultUsageKind = "plan"

    let descriptor: ProviderDescriptor
    private let session: URLSession

    init(session: URLSession = .shared) {
        self.session = session
        self.descriptor = ProviderRegistry.builtInDescriptors.first(where: { $0.id == .minimax })!
    }

    private static func resolvedUsageKind(_ configuration: KeyConfiguration) -> String {
        configuration.metadata["usageKind"] ?? defaultUsageKind
    }

    func metricCapabilities(for configuration: KeyConfiguration) -> [UsageMetricCapability] {
        guard configuration.credentialKind == .apiKey else { return [] }

        if Self.resolvedUsageKind(configuration) == "plan" {
            return [
                UsageMetricCapability(
                    metricID: "five-hour",
                    label: "5 小时用量",
                    presentation: .progress,
                    semantic: .usedQuota,
                    isMenuBarSelectable: true,
                    menuBarPriority: 0,
                    defaultAlertEnabled: true,
                    defaultAbsoluteAlertThreshold: nil
                ),
                UsageMetricCapability(
                    metricID: "weekly",
                    label: "每周用量",
                    presentation: .progress,
                    semantic: .usedQuota,
                    isMenuBarSelectable: true,
                    menuBarPriority: 1,
                    defaultAlertEnabled: true,
                    defaultAbsoluteAlertThreshold: nil
                )
            ]
        }

        let warningThreshold = configuration.metadata["balanceWarningThreshold"]
            .flatMap { Decimal(string: $0) }
        return [
            UsageMetricCapability(
                metricID: "balance",
                label: "可用余额",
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
        guard credential.providerID == .minimax,
              credential.kind == .apiKey,
              !credential.secret.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { throw UsageProviderError.invalidCredential }

        switch credential.metadata["usageKind"] ?? Self.defaultUsageKind {
        case "plan":
            return try await fetchPlanUsage(credential, now: now)
        default:
            return try await fetchBalance(credential, now: now)
        }
    }

    // MARK: - M Plan 套餐

    private func fetchPlanUsage(
        _ credential: ProviderCredential,
        now: Date
    ) async throws -> UsageSnapshot {
        let (data, statusCode) = try await request(url: Self.planUsageEndpoint, apiKey: credential.secret)
        guard (200..<300).contains(statusCode) else {
            throw Self.httpError(statusCode: statusCode, data: data, isAdminAPI: false)
        }

        let payload: MiniMaxPlanResponse
        do {
            payload = try JSONDecoder().decode(MiniMaxPlanResponse.self, from: data)
        } catch {
            throw UsageProviderError.invalidResponse
        }

        // 套餐接口业务错误在 HTTP 200 的 base_resp 中，必须先判业务码。
        let status = payload.baseResp?.statusCode ?? 0
        switch status {
        case 0:
            break
        case 1016:
            throw UsageProviderError.unauthorized
        case 1003:
            throw UsageProviderError.providerMessage(
                "MiniMax：该 Key 没有 M Plan 额度权限，请使用 M Plan / Token Plan 订阅 Key"
            )
        default:
            if let message = payload.baseResp?.statusMsg, !message.isEmpty {
                throw UsageProviderError.providerMessage("MiniMax：\(message)")
            }
            throw UsageProviderError.invalidResponse
        }

        let remains = payload.modelRemains ?? []
        guard let entry = remains.first(where: { $0.modelName == "general" }) ?? remains.first else {
            throw UsageProviderError.invalidResponse
        }

        var metrics: [NormalizedUsageMetric] = []
        if entry.currentIntervalStatus != 3,
           let used = entry.currentIntervalUsedPercent?.value {
            metrics.append(
                Self.percentMetric(
                    id: "five-hour",
                    label: "5 小时用量",
                    percentage: used,
                    windowEnd: Self.date(fromMilliseconds: entry.endTime)
                )
            )
        }
        if let weeklyUsed = entry.currentWeeklyUsedPercent?.value {
            metrics.append(
                Self.percentMetric(
                    id: "weekly",
                    label: "每周用量",
                    percentage: weeklyUsed,
                    windowEnd: Self.date(fromMilliseconds: entry.weeklyEndTime)
                )
            )
        }
        guard !metrics.isEmpty else {
            throw UsageProviderError.invalidResponse
        }

        return UsageSnapshot(
            planName: "M Plan",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            status: nil,
            statusText: nil,
            billingMode: nil,
            providerID: .minimax,
            credentialID: credential.credentialID,
            metrics: metrics
        )
    }

    // MARK: - 按量余额（Admin API）

    private func fetchBalance(
        _ credential: ProviderCredential,
        now: Date
    ) async throws -> UsageSnapshot {
        let (data, statusCode) = try await request(url: Self.balanceEndpoint, apiKey: credential.secret)
        guard (200..<300).contains(statusCode) else {
            throw Self.httpError(statusCode: statusCode, data: data, isAdminAPI: true)
        }

        let payload: MiniMaxBalanceResponse
        do {
            payload = try JSONDecoder().decode(MiniMaxBalanceResponse.self, from: data)
        } catch {
            throw UsageProviderError.invalidResponse
        }

        let currency = (payload.currency ?? "CNY").uppercased()
        let available = payload.availableAmount.value
        let owed = payload.owedAmount?.value ?? 0
        let isOwed = owed > 0 || available < 0
        let warningThreshold = credential.metadata["balanceWarningThreshold"]
            .flatMap { Decimal(string: $0) }

        let balanceHealth: UsageMetricHealthState = isOwed
            ? .critical
            : UsageMetricHealthEvaluator.balanceState(
                balance: available,
                warningThreshold: warningThreshold,
                isAvailable: true
            )

        var metrics: [NormalizedUsageMetric] = [
            NormalizedUsageMetric(
                id: "balance",
                label: "可用余额",
                value: available,
                unit: .currency,
                presentation: .balance,
                semantic: .balance,
                currencyCode: currency,
                healthState: balanceHealth
            ),
            NormalizedUsageMetric(
                id: "cashBalance",
                label: "现金余额",
                value: payload.cashBalance?.value ?? 0,
                unit: .currency,
                presentation: .value,
                semantic: .value,
                currencyCode: currency,
                healthState: balanceHealth
            ),
            NormalizedUsageMetric(
                id: "voucherBalance",
                label: "代金券",
                value: payload.voucherBalance?.value ?? 0,
                unit: .currency,
                presentation: .value,
                semantic: .value,
                currencyCode: currency,
                healthState: balanceHealth
            ),
            NormalizedUsageMetric(
                id: "overdraftLimit",
                label: "授信额度",
                value: payload.overdraftLimit?.value ?? 0,
                unit: .currency,
                presentation: .value,
                semantic: .value,
                currencyCode: currency,
                healthState: .normal
            ),
            NormalizedUsageMetric(
                id: "owedAmount",
                label: "欠费金额",
                value: owed,
                unit: .currency,
                presentation: .value,
                semantic: .value,
                currencyCode: currency,
                healthState: owed > 0 ? .critical : .normal
            ),
            NormalizedUsageMetric(
                id: "availability",
                label: "账户状态",
                value: isOwed ? 0 : 1,
                unit: .boolean,
                presentation: .status,
                semantic: .status,
                healthState: isOwed ? .unavailable : .normal
            )
        ]
        metrics.removeAll { metric in
            // 零值的附加项不占版面，主余额与状态始终保留。
            ["cashBalance", "voucherBalance", "overdraftLimit", "owedAmount"].contains(metric.id)
                && metric.value == 0
        }

        return UsageSnapshot(
            planName: "按量余额",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            status: isOwed ? 0 : 1,
            statusText: isOwed ? "欠费或可用余额为负" : nil,
            billingMode: nil,
            providerID: .minimax,
            credentialID: credential.credentialID,
            metrics: metrics
        )
    }

    // MARK: - 指标与解析

    private static func percentMetric(
        id: String,
        label: String,
        percentage: Decimal,
        windowEnd: Date?
    ) -> NormalizedUsageMetric {
        NormalizedUsageMetric(
            id: id,
            label: label,
            used: percentage,
            limit: 100,
            remaining: max(0, 100 - percentage),
            unit: .token,
            windowEnd: windowEnd,
            presentation: .progress,
            semantic: .usedQuota,
            healthState: UsageHealthThresholds.healthState(
                forUsedPercent: NSDecimalNumber(decimal: percentage).doubleValue
            )
        )
    }

    private static func date(fromMilliseconds value: Double?) -> Date? {
        guard let value else { return nil }
        return Date(timeIntervalSince1970: value / 1_000)
    }

    // MARK: - 错误映射

    private static func httpError(
        statusCode: Int,
        data: Data,
        isAdminAPI: Bool
    ) -> UsageProviderError {
        switch statusCode {
        case 401:
            return .unauthorized
        case 403:
            guard isAdminAPI else { return .unauthorized }
            let code = (try? JSONDecoder().decode(MiniMaxErrorEnvelope.self, from: data))?
                .error?.code
            if code == "token_type_mismatch" {
                return .providerMessage(
                    "MiniMax：Key 类型不匹配，按量余额需要 Admin Key，M Plan 套餐需要订阅 Key"
                )
            }
            return .unauthorized
        case 429:
            return .rateLimited
        case 500...599:
            return .providerUnavailable
        default:
            return .invalidResponse
        }
    }

    // MARK: - Networking

    private func request(url: URL, apiKey: String) async throws -> (Data, Int) {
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
        return (data, httpResponse.statusCode)
    }
}

// MARK: - Decoding

/// 同时接受 JSON 数字与字符串的 Decimal 解码，避免金额或百分比偶发序列化为字符串时整份响应失败。
private struct MiniMaxFlexibleDecimal: Decodable {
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

/// 套餐百分比可能是 `"8%"` 字符串，也可能是裸数字。
private struct MiniMaxPercent: Decodable {
    let value: Decimal

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let number = try? container.decode(Decimal.self) {
            value = number
            return
        }
        guard let string = try? container.decode(String.self) else {
            throw DecodingError.dataCorruptedError(
                in: container,
                debugDescription: "无法解析百分比"
            )
        }
        let trimmed = string
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "%", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard let number = Decimal(string: trimmed) else {
            throw DecodingError.dataCorruptedError(
                in: container,
                debugDescription: "无法解析百分比"
            )
        }
        value = number
    }
}

private struct MiniMaxErrorEnvelope: Decodable {
    let error: MiniMaxErrorBody?
}

private struct MiniMaxErrorBody: Decodable {
    let type: String?
    let code: String?
    let message: String?
}

private struct MiniMaxPlanResponse: Decodable {
    let modelRemains: [MiniMaxPlanRemain]?
    let baseResp: MiniMaxBaseResp?

    private enum CodingKeys: String, CodingKey {
        case modelRemains = "model_remains"
        case baseResp = "base_resp"
    }
}

private struct MiniMaxBaseResp: Decodable {
    let statusCode: Int?
    let statusMsg: String?

    private enum CodingKeys: String, CodingKey {
        case statusCode = "status_code"
        case statusMsg = "status_msg"
    }
}

private struct MiniMaxPlanRemain: Decodable {
    let modelName: String?
    let currentIntervalUsedPercent: MiniMaxPercent?
    let currentIntervalStatus: Int?
    let endTime: Double?
    let currentWeeklyUsedPercent: MiniMaxPercent?
    let currentWeeklyStatus: Int?
    let weeklyEndTime: Double?

    private enum CodingKeys: String, CodingKey {
        case modelName = "model_name"
        case currentIntervalUsedPercent = "current_interval_used_percent"
        case currentIntervalStatus = "current_interval_status"
        case endTime = "end_time"
        case currentWeeklyUsedPercent = "current_weekly_used_percent"
        case currentWeeklyStatus = "current_weekly_status"
        case weeklyEndTime = "weekly_end_time"
    }
}

private struct MiniMaxBalanceResponse: Decodable {
    let availableAmount: MiniMaxFlexibleDecimal
    let cashBalance: MiniMaxFlexibleDecimal?
    let voucherBalance: MiniMaxFlexibleDecimal?
    let overdraftLimit: MiniMaxFlexibleDecimal?
    let owedAmount: MiniMaxFlexibleDecimal?
    let currency: String?
    let balanceAsOf: Double?

    private enum CodingKeys: String, CodingKey {
        case availableAmount = "available_amount"
        case cashBalance = "cash_balance"
        case voucherBalance = "voucher_balance"
        case overdraftLimit = "overdraft_limit"
        case owedAmount = "owed_amount"
        case currency
        case balanceAsOf = "balance_as_of"
    }
}
