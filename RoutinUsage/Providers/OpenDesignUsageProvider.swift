import Foundation

/// OpenDesign（Coding Plan）供应商适配器。
///
/// 单凭证：Control Key（`vela_ctrl_` 前缀，Bearer 认证），一次拉取聚合：
/// 1. `GET /api/v1/workspaces/current`（仅当凭证 metadata 未手填 `workspaceId` 时）
///    → 自动解析 `activeWorkspaceId`；
/// 2. `GET /api/v1/workspaces/{id}/billing/preflight` → Coding Plan 双窗口 + 钱包余额；
/// 3. `GET /api/v1/billing/summary` → `creditsPerUsd`（缺失即报错，不猜汇率）。
///
/// 接口为社区实测（官方未公开文档），全部解析均按防御性处理：未知字段忽略、
/// 窗口缺失容忍，但关键字段（creditsPerUsd）取不到时明确报错。
struct OpenDesignUsageProvider: UsageProvider {
    static let baseURL = URL(string: "https://amr-api.open-design.ai")!
    static let currentWorkspacePath = "/api/v1/workspaces/current"
    static let billingSummaryPath = "/api/v1/billing/summary"

    static let acceptHeader = "application/json, text/plain, */*"
    /// 浏览器式 UA：规避 Cloudflare 对非浏览器 UA 的 1010 拦截。
    static let userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    static let controlKeyPrefix = "vela_ctrl_"
    static let controlKeyUnauthorizedMessage = "OpenDesign：Control Key 无效或已失效（在 OpenDesign 桌面客户端登出或重新登录会使旧 Key 失效）；请重新登录桌面客户端并从 ~/.amr/config.json 复制新的 vela_ctrl_ 开头 Control Key 更新凭证"

    let descriptor: ProviderDescriptor
    private let session: URLSession

    init(session: URLSession = .shared) {
        self.session = session
        self.descriptor = ProviderRegistry.builtInDescriptors
            .first(where: { $0.id == .opendesign })!
    }

    func metricCapabilities(for configuration: KeyConfiguration) -> [UsageMetricCapability] {
        guard configuration.credentialKind == .apiKey else { return [] }
        let warningThreshold = configuration.metadata["balanceWarningThreshold"]
            .flatMap { Decimal(string: $0) }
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
            ),
            UsageMetricCapability(
                metricID: "balance",
                label: "可用余额",
                presentation: .balance,
                semantic: .balance,
                isMenuBarSelectable: true,
                menuBarPriority: 2,
                defaultAlertEnabled: true,
                defaultAbsoluteAlertThreshold: warningThreshold
            )
        ]
    }

    func validate(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        try await fetchUsage(credential, now: now)
    }

    func fetchUsage(_ credential: ProviderCredential, now: Date) async throws -> UsageSnapshot? {
        guard credential.providerID == .opendesign,
              credential.kind == .apiKey
        else { throw UsageProviderError.invalidCredential }

        let key = credential.secret.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty,
              key.lowercased().hasPrefix(Self.controlKeyPrefix)
        else { throw UsageProviderError.invalidCredential }

        let workspaceID = try await resolvedWorkspaceID(credential: credential, apiKey: key)
        let payload = try await fetchPreflight(workspaceID: workspaceID, apiKey: key)
        let summary = try await fetchBillingSummary(apiKey: key)

        guard let creditsPerUsd = summary.creditsPerUsd?.value, creditsPerUsd > 0 else {
            // 换算比例缺失时直接报错，不猜测汇率。
            throw UsageProviderError.invalidResponse
        }

        return makeSnapshot(
            payload: payload,
            summary: summary,
            creditsPerUsd: creditsPerUsd,
            credential: credential,
            now: now
        )
    }

    // MARK: - Workspace 解析

    private func resolvedWorkspaceID(
        credential: ProviderCredential,
        apiKey: String
    ) async throws -> String {
        let manual = credential.metadata["workspaceId"]?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !manual.isEmpty {
            return manual
        }

        let url = URL(string: Self.baseURL.absoluteString + Self.currentWorkspacePath)!
        let (data, statusCode) = try await request(url: url, apiKey: apiKey)
        guard (200..<300).contains(statusCode) else {
            switch statusCode {
            case 401, 403:
                throw UsageProviderError.unauthorizedMessage(Self.controlKeyUnauthorizedMessage)
            case 429:
                throw UsageProviderError.rateLimited
            case 500...599:
                throw UsageProviderError.providerUnavailable
            default:
                throw UsageProviderError.providerMessage(Self.manualWorkspaceHint)
            }
        }
        guard let payload = try? JSONDecoder().decode(
            OpenDesignCurrentWorkspaceResponse.self,
            from: data
        ), let active = payload.resolvedWorkspaceID else {
            throw UsageProviderError.providerMessage(Self.manualWorkspaceHint)
        }
        return active
    }

    private static let manualWorkspaceHint =
        "OpenDesign：无法自动识别工作区，请在凭证设置中手动填写 Workspace ID"

    // MARK: - Preflight（双窗口 + 余额）

    private func fetchPreflight(workspaceID: String, apiKey: String) async throws -> OpenDesignPreflightResponse {
        let encodedID = workspaceID
            .addingPercentEncoding(withAllowedCharacters: .urlPathAllowed)?
            .replacingOccurrences(of: "/", with: "%2F") ?? workspaceID
        let url = URL(
            string: "\(Self.baseURL.absoluteString)/api/v1/workspaces/\(encodedID)/billing/preflight"
        )!
        let (data, statusCode) = try await request(url: url, apiKey: apiKey)
        guard (200..<300).contains(statusCode) else {
            throw Self.httpError(statusCode: statusCode)
        }
        do {
            return try JSONDecoder().decode(OpenDesignPreflightResponse.self, from: data)
        } catch {
            throw UsageProviderError.invalidResponse
        }
    }

    // MARK: - Billing Summary（creditsPerUsd）

    private func fetchBillingSummary(apiKey: String) async throws -> OpenDesignBillingSummaryResponse {
        let url = URL(string: Self.baseURL.absoluteString + Self.billingSummaryPath)!
        let (data, statusCode) = try await request(url: url, apiKey: apiKey)
        guard (200..<300).contains(statusCode) else {
            throw Self.httpError(statusCode: statusCode)
        }
        do {
            return try JSONDecoder().decode(OpenDesignBillingSummaryResponse.self, from: data)
        } catch {
            throw UsageProviderError.invalidResponse
        }
    }

    // MARK: - 指标映射

    private func makeSnapshot(
        payload: OpenDesignPreflightResponse,
        summary: OpenDesignBillingSummaryResponse,
        creditsPerUsd: Decimal,
        credential: ProviderCredential,
        now: Date
    ) -> UsageSnapshot {
        let codingPlan = payload.codingPlan
        let eligible = codingPlan?.eligible ?? false
        let tier = codingPlan?.tier ?? summary.membershipTier
        let planName = Self.planName(tier: tier)

        var metrics: [NormalizedUsageMetric] = []
        if eligible, let windows = codingPlan?.windows {
            var seenIDs = Set<String>()
            for window in windows {
                guard let metric = Self.windowMetric(window, creditsPerUsd: creditsPerUsd),
                      seenIDs.insert(metric.id).inserted else {
                    continue
                }
                metrics.append(metric)
            }
        }

        // Coding Plan 已解析出有效窗口指标时，额度走窗口；钱包余额为 0（或负数）属正常，
        // 不加入余额指标，避免 0 余额被误判为 Critical 拉低整卡健康度。
        // 没有任何有效窗口指标（未开通/窗口缺失）时保持原规则：余额照常加入，<= 0 → Critical。
        let hasWindowMetrics = !metrics.isEmpty
        if let balanceUSD = payload.balanceUsd?.value,
           !(hasWindowMetrics && balanceUSD <= 0) {
            let warningThreshold = credential.metadata["balanceWarningThreshold"]
                .flatMap { Decimal(string: $0) }
            metrics.append(
                NormalizedUsageMetric(
                    id: "balance",
                    label: "可用余额",
                    value: balanceUSD,
                    unit: .currency,
                    presentation: .balance,
                    semantic: .balance,
                    currencyCode: "USD",
                    healthState: UsageMetricHealthEvaluator.balanceState(
                        balance: balanceUSD,
                        warningThreshold: warningThreshold,
                        isAvailable: true
                    )
                )
            )
        }

        let status: Int
        let statusText: String?
        if eligible {
            status = 1
            statusText = nil
        } else {
            status = 0
            statusText = "Coding Plan 未开通或不可用"
        }

        return UsageSnapshot(
            planName: planName,
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            status: status,
            statusText: statusText,
            billingMode: nil,
            providerID: .opendesign,
            credentialID: credential.credentialID,
            metrics: metrics
        )
    }

    private static func windowMetric(
        _ window: OpenDesignWindow,
        creditsPerUsd: Decimal
    ) -> NormalizedUsageMetric? {
        guard let duration = window.durationSeconds, duration > 0 else { return nil }
        guard let limit = window.limitCredits?.value, limit > 0 else { return nil }

        let used: Decimal
        if let usedCredits = window.usedCredits?.value {
            used = usedCredits
        } else if let remaining = window.remainingCredits?.value {
            used = limit - remaining
        } else {
            return nil
        }
        let remaining = window.remainingCredits?.value ?? max(0, limit - used)

        let usedUSD = used / creditsPerUsd
        let limitUSD = limit / creditsPerUsd
        let remainingUSD = remaining / creditsPerUsd
        let usedPercent = NSDecimalNumber(decimal: (used * 100) / limit).doubleValue

        let id: String
        let label: String
        switch duration {
        case 18000:
            id = "five-hour"
            label = "5 小时用量"
        case 604800:
            id = "weekly"
            label = "每周用量"
        default:
            id = "period-\(duration)"
            label = periodLabel(duration)
        }

        return NormalizedUsageMetric(
            id: id,
            label: label,
            used: usedUSD,
            limit: limitUSD,
            remaining: remainingUSD,
            unit: .currency,
            windowStart: window.windowStart?.date,
            windowEnd: window.resetsAt?.date,
            presentation: .progress,
            semantic: .usedQuota,
            currencyCode: "USD",
            healthState: UsageHealthThresholds.healthState(forUsedPercent: usedPercent)
        )
    }

    private static func periodLabel(_ durationSeconds: Int) -> String {
        if durationSeconds % 86400 == 0 {
            return "\(durationSeconds / 86400) 天用量"
        }
        if durationSeconds % 3600 == 0 {
            return "\(durationSeconds / 3600) 小时用量"
        }
        return "\(durationSeconds) 秒用量"
    }

    static func planName(tier: String?) -> String {
        guard let raw = tier?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty
        else { return "OpenDesign" }
        switch raw.lowercased() {
        case "go":
            return "OpenDesign Go"
        case "plus", "go_plus", "go-plus", "go plus":
            return "OpenDesign Go Plus"
        case "pro", "go_pro", "go-pro", "go pro":
            return "OpenDesign Go Pro"
        case "max", "go_max", "go-max", "go max":
            return "OpenDesign Go Max"
        default:
            return "OpenDesign \(raw)"
        }
    }

    // MARK: - 错误映射

    private static func httpError(statusCode: Int) -> UsageProviderError {
        switch statusCode {
        case 401, 403:
            return .unauthorizedMessage(Self.controlKeyUnauthorizedMessage)
        case 402:
            // 上游拒绝：额度/资金不足或模型不适用，不是凭证失效。
            return .providerMessage("OpenDesign：额度或资金不足，或当前模型不适用（HTTP 402），这不是凭证失效")
        case 404:
            return .providerMessage("OpenDesign：工作区不存在或无权访问，请检查凭证中的 Workspace ID")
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
        request.setValue(Self.acceptHeader, forHTTPHeaderField: "Accept")
        request.setValue(Self.userAgent, forHTTPHeaderField: "User-Agent")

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

/// 同时接受 JSON 数字与字符串的 Decimal 解码（credits / 金额字段偶发以字符串序列化）。
private struct OpenDesignFlexibleDecimal: Decodable {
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

/// 时间戳字段容忍 ISO-8601 字符串（含/不含小数秒）与秒/毫秒数字；解析失败时返回 nil。
private struct OpenDesignFlexibleDate: Decodable {
    let date: Date?

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let string = try? container.decode(String.self) {
            date = Self.parseISO8601(string.trimmingCharacters(in: .whitespacesAndNewlines))
            return
        }
        if let numeric = try? container.decode(Double.self) {
            // 毫秒时间戳（13 位）与秒时间戳（10 位）按量级区分。
            let seconds = numeric > 1_000_000_000_000 ? numeric / 1_000 : numeric
            date = Date(timeIntervalSince1970: seconds)
            return
        }
        date = nil
    }

    private static func parseISO8601(_ string: String) -> Date? {
        guard !string.isEmpty else { return nil }
        let withFractional = ISO8601DateFormatter()
        withFractional.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let date = withFractional.date(from: string) {
            return date
        }
        let plain = ISO8601DateFormatter()
        plain.formatOptions = [.withInternetDateTime]
        return plain.date(from: string)
    }
}

private struct OpenDesignCurrentWorkspaceResponse: Decodable {
    let activeWorkspaceId: String?
    let workspaceId: String?
    let id: String?

    var resolvedWorkspaceID: String? {
        for candidate in [activeWorkspaceId, workspaceId, id] {
            let trimmed = candidate?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !trimmed.isEmpty {
                return trimmed
            }
        }
        return nil
    }
}

private struct OpenDesignPreflightResponse: Decodable {
    let balanceUsd: OpenDesignFlexibleDecimal?
    let codingPlan: OpenDesignCodingPlan?
}

private struct OpenDesignCodingPlan: Decodable {
    let eligible: Bool?
    let tier: String?
    let windows: [OpenDesignWindow]?
}

private struct OpenDesignWindow: Decodable {
    let durationSeconds: Int?
    let usedCredits: OpenDesignFlexibleDecimal?
    let limitCredits: OpenDesignFlexibleDecimal?
    let remainingCredits: OpenDesignFlexibleDecimal?
    let windowStart: OpenDesignFlexibleDate?
    let resetsAt: OpenDesignFlexibleDate?
}

private struct OpenDesignBillingSummaryResponse: Decodable {
    let creditsPerUsd: OpenDesignFlexibleDecimal?
    let membershipTier: String?
    let subscriptionStatus: String?
}
