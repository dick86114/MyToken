import Foundation

/// Grsai 供应商适配器：单凭证 API Key，纯积分享用者余额。
///
/// 先读取 `GET /client/common/getCredits?apikey=...` 获取账户剩余积分（必需）；
/// 再调用 `POST /client/openapi/getAPIKeyCredits` 判断 Key 类型：type=1 为限额 Key，
/// 其 credits 为本 Key 剩余积分，作为 `key-remaining` 数值明细附带输出；type=0 不附带。
/// 辅助接口的非认证失败会降级为仅展示账户余额，无效 Key 仍统一映射为未授权。
struct GrsaiUsageProvider: UsageProvider {
    static let baseURL = URL(string: "https://api.grsai.com")!
    static let creditsPath = "/client/common/getCredits"
    static let keyCreditsPath = "/client/openapi/getAPIKeyCredits"
    static let unauthorizedMessage = "Grsai：API Key 无效或已失效"
    static let maxMessageLength = 200

    let descriptor: ProviderDescriptor
    private let session: URLSession

    init(session: URLSession = .shared) {
        self.session = session
        self.descriptor = ProviderRegistry.builtInDescriptors.first(where: { $0.id == .grsai })!
    }

    func metricCapabilities(for configuration: KeyConfiguration) -> [UsageMetricCapability] {
        guard configuration.credentialKind == .apiKey else { return [] }
        let warningThreshold = configuration.metadata["balanceWarningThreshold"]
            .flatMap { Decimal(string: $0) }
        return [
            UsageMetricCapability(
                metricID: "balance",
                label: "剩余积分",
                presentation: .balance,
                semantic: .balance,
                isMenuBarSelectable: true,
                menuBarPriority: 0,
                defaultAlertEnabled: true,
                defaultAbsoluteAlertThreshold: warningThreshold
            ),
            UsageMetricCapability(
                metricID: "key-remaining",
                label: "本 Key 剩余积分",
                presentation: .value,
                semantic: .value,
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
        guard credential.providerID == .grsai, credential.kind == .apiKey else {
            throw UsageProviderError.invalidCredential
        }
        let key = credential.secret.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else {
            throw UsageProviderError.invalidCredential
        }

        let credits = try await fetchAccountCredits(secret: key)
        let warningThreshold = credential.metadata["balanceWarningThreshold"]
            .flatMap { Decimal(string: $0) }
        let balanceHealth = UsageMetricHealthEvaluator.balanceState(
            balance: credits,
            warningThreshold: warningThreshold,
            isAvailable: true
        )
        var metrics: [NormalizedUsageMetric] = [
            NormalizedUsageMetric(
                id: "balance",
                label: "剩余积分",
                value: credits,
                unit: .currency,
                presentation: .balance,
                semantic: .balance,
                currencyCode: "积分",
                healthState: balanceHealth
            )
        ]
        var health = balanceHealth

        do {
            if let keyCredits = try await fetchKeyRemainingCredits(secret: key) {
                let keyHealth = UsageMetricHealthEvaluator.balanceState(
                    balance: keyCredits,
                    warningThreshold: warningThreshold,
                    isAvailable: true
                )
                health = Self.worseHealth(health, keyHealth)
                metrics.append(
                    NormalizedUsageMetric(
                        id: "key-remaining",
                        label: "本 Key 剩余积分",
                        value: keyCredits,
                        unit: .currency,
                        presentation: .value,
                        semantic: .value,
                        currencyCode: "积分",
                        healthState: keyHealth
                    )
                )
            }
        } catch is CancellationError {
            throw CancellationError()
        } catch let error as UsageProviderError {
            switch error {
            case .unauthorized, .unauthorizedMessage:
                throw error
            default:
                // 辅助接口的非认证失败降级为仅展示账户余额。
                break
            }
        } catch {
            // 辅助接口的非认证失败降级为仅展示账户余额。
        }

        return UsageSnapshot(
            planName: "Grsai",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            providerID: .grsai,
            credentialID: credential.credentialID,
            metrics: metrics
        )
    }

    private func fetchAccountCredits(secret: String) async throws -> Decimal {
        var components = URLComponents(url: Self.baseURL, resolvingAgainstBaseURL: false)!
        components.path = Self.creditsPath
        components.queryItems = [URLQueryItem(name: "apikey", value: secret)]
        guard let url = components.url else {
            throw UsageProviderError.invalidResponse
        }
        let data = try await request(url: url, method: "GET", body: nil)
        let payload = try Self.decodeEnvelope(GrsaiCreditsPayload.self, from: data, secret: secret)
        guard let credits = payload.credits?.value else {
            throw UsageProviderError.invalidResponse
        }
        return credits
    }

    private func fetchKeyRemainingCredits(secret: String) async throws -> Decimal? {
        guard let url = URL(string: Self.baseURL.absoluteString + Self.keyCreditsPath) else {
            throw UsageProviderError.invalidResponse
        }
        let body = try JSONEncoder().encode(GrsaiKeyCreditsRequest(apiKey: secret))
        let data = try await request(url: url, method: "POST", body: body)
        let payload = try Self.decodeEnvelope(GrsaiKeyCreditsPayload.self, from: data, secret: secret)
        let keyType = payload.type?.value ?? 0
        guard keyType == 1 else { return nil }
        guard let credits = payload.credits?.value else {
            throw UsageProviderError.invalidResponse
        }
        return credits
    }

    private func request(url: URL, method: String, body: Data?) async throws -> Data {
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.timeoutInterval = 15
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            request.httpBody = body
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }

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
        switch httpResponse.statusCode {
        case 200..<300:
            return data
        case 401, 403:
            throw UsageProviderError.unauthorizedMessage(Self.unauthorizedMessage)
        case 429:
            throw UsageProviderError.rateLimited
        case 500...599:
            throw UsageProviderError.providerUnavailable
        default:
            throw UsageProviderError.invalidResponse
        }
    }

    private static func decodeEnvelope<Payload: Decodable>(
        _ payloadType: Payload.Type,
        from data: Data,
        secret: String
    ) throws -> Payload {
        let envelope: GrsaiEnvelope<Payload>
        do {
            envelope = try JSONDecoder().decode(GrsaiEnvelope<Payload>.self, from: data)
        } catch {
            throw UsageProviderError.invalidResponse
        }
        guard let code = envelope.code?.value else {
            throw UsageProviderError.invalidResponse
        }
        if code != 0 {
            let message = envelope.msg ?? ""
            if code == -1, message.lowercased().contains("apikey") {
                throw UsageProviderError.unauthorizedMessage(unauthorizedMessage)
            }
            throw UsageProviderError.providerMessage(
                "Grsai：\(sanitizedMessage(message, secret: secret))"
            )
        }
        guard let payload = envelope.data else {
            throw UsageProviderError.invalidResponse
        }
        return payload
    }

    private static func sanitizedMessage(_ raw: String, secret: String) -> String {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if !secret.isEmpty {
            text = text.replacingOccurrences(of: secret, with: "***")
        }
        if text.count > maxMessageLength {
            text = String(text.prefix(maxMessageLength)) + "…"
        }
        return text.isEmpty ? "请求失败" : text
    }

    private static func worseHealth(
        _ lhs: UsageMetricHealthState,
        _ rhs: UsageMetricHealthState
    ) -> UsageMetricHealthState {
        severity(rhs) > severity(lhs) ? rhs : lhs
    }

    private static func severity(_ state: UsageMetricHealthState) -> Int {
        switch state {
        case .critical, .unavailable:
            return 2
        case .warning, .stale:
            return 1
        case .normal, .unknown:
            return 0
        }
    }
}

private struct GrsaiKeyCreditsRequest: Encodable {
    let apiKey: String
}

private struct GrsaiEnvelope<Payload: Decodable>: Decodable {
    let code: GrsaiFlexibleInt?
    let data: Payload?
    let msg: String?
}

private struct GrsaiCreditsPayload: Decodable {
    let credits: GrsaiFlexibleDecimal?
}

private struct GrsaiKeyCreditsPayload: Decodable {
    let type: GrsaiFlexibleInt?
    let credits: GrsaiFlexibleDecimal?
}

/// 同时接受 JSON 整数与字符串的整数解码（code / type 偶发以字符串序列化）。
private struct GrsaiFlexibleInt: Decodable {
    let value: Int

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let number = try? container.decode(Int.self) {
            value = number
            return
        }
        if let string = try? container.decode(String.self),
           let number = Int(string.trimmingCharacters(in: .whitespacesAndNewlines)) {
            value = number
            return
        }
        if let double = try? container.decode(Double.self),
           double == double.rounded(),
           double >= Double(Int.min),
           double <= Double(Int.max) {
            value = Int(double)
            return
        }
        throw DecodingError.dataCorruptedError(
            in: container,
            debugDescription: "无法解析为整数"
        )
    }
}

/// 同时接受 JSON 数字与字符串的 Decimal 解码（credits 偶发以字符串序列化）。
private struct GrsaiFlexibleDecimal: Decodable {
    let value: Decimal

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let number = try? container.decode(Decimal.self) {
            value = number
            return
        }
        if let string = try? container.decode(String.self) {
            let cleaned = string
                .trimmingCharacters(in: .whitespacesAndNewlines)
                .replacingOccurrences(of: ",", with: "")
            if let number = Decimal(string: cleaned) {
                value = number
                return
            }
        }
        throw DecodingError.dataCorruptedError(
            in: container,
            debugDescription: "无法解析为 Decimal"
        )
    }
}
