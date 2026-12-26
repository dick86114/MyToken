import Foundation
import Observation

/// 匿名使用统计的契约常量与本地偏好键。
/// 开关默认关闭；关闭时不会生成 installId，也不会发出任何请求。
enum UsageAnalyticsPreference {
    static let enabledKey = "usageAnalyticsEnabled"
    static let installIDKey = "usageAnalyticsInstallId"
    static let lastAttemptAtKey = "usageAnalyticsLastAttemptAt"
    static let lastReportedVersionKey = "usageAnalyticsLastReportedVersion"
    /// 匿名使用统计引导弹窗是否已经展示过（无论用户是否同意，展示后都不再重复弹窗）。
    static let promptShownKey = "usageAnalyticsPromptShown"
    /// 用户对引导弹窗的选择：accepted 表示愿意去开启，declined 表示暂不开启或关闭弹窗。
    static let promptDecisionKey = "usageAnalyticsPromptDecision"

    static let endpointURL = URL(string: "https://download.ali.idickies.cc/api/v1/telemetry")!
    static let requestTimeout: TimeInterval = 8
    static let minimumInterval: TimeInterval = 24 * 60 * 60
    static let maxFieldLength = 32
}

/// 上报请求体；字段名与分发平台 `/api/v1/telemetry` 契约一一对应，不包含任何账号、密钥或用量数据。
struct UsageAnalyticsPayload: Codable, Equatable, Sendable {
    let schemaVersion: Int
    let product: String
    let platform: String
    let installId: String
    let appVersion: String
    let versionCode: Int
    let arch: String
    let osVersion: String
    let locale: String
}

/// 当前设备可匿名提供的非个人属性。
enum UsageAnalyticsDeviceInfo {
    static func osVersion() -> String {
        let version = ProcessInfo.processInfo.operatingSystemVersion
        if version.patchVersion > 0 {
            return "\(version.majorVersion).\(version.minorVersion).\(version.patchVersion)"
        }
        return "\(version.majorVersion).\(version.minorVersion)"
    }

    static func locale() -> String {
        Locale.current.identifier
    }
}

/// 匿名使用统计上报器：默认关闭、非阻塞、失败静默。
/// - 仅在用户开启 `usageAnalyticsEnabled` 后上报；
/// - 启动后尝试一次，同一版本两次上报间隔不小于 24 小时；
/// - 版本变化后的首次启动立即上报；
/// - 本次运行内不会重复发起请求，失败也不会重试；
/// - installId 为首次上报时生成的随机 UUID v4，持久化后保持不变，关闭开关不删除。
@MainActor
@Observable
final class UsageAnalyticsReporter {
    enum Trigger {
        case launch
        case enabled
    }

    private(set) var isEnabled: Bool

    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private let session: URLSession
    @ObservationIgnored private let endpointURL: URL
    @ObservationIgnored private let appVersion: String
    @ObservationIgnored private let logWriter: any AppLogWriting
    @ObservationIgnored private let now: @Sendable () -> Date
    @ObservationIgnored private let architectureProvider: @Sendable () -> String
    @ObservationIgnored private let osVersionProvider: @Sendable () -> String
    @ObservationIgnored private let localeProvider: @Sendable () -> String
    @ObservationIgnored private let installIDGenerator: @Sendable () -> UUID
    @ObservationIgnored private var inFlightTask: Task<Void, Never>?
    @ObservationIgnored private var hasAttemptedThisRun = false

    init(
        defaults: UserDefaults = .standard,
        session: URLSession = .shared,
        endpointURL: URL = UsageAnalyticsPreference.endpointURL,
        appVersion: String = RoutinUsageApp.currentVersion,
        logWriter: any AppLogWriting = NoopAppLogWriter(),
        now: @escaping @Sendable () -> Date = { Date() },
        architectureProvider: @escaping @Sendable () -> String = { AppRuntimeInfo.architecture },
        osVersionProvider: @escaping @Sendable () -> String = { UsageAnalyticsDeviceInfo.osVersion() },
        localeProvider: @escaping @Sendable () -> String = { UsageAnalyticsDeviceInfo.locale() },
        installIDGenerator: @escaping @Sendable () -> UUID = { UUID() }
    ) {
        self.defaults = defaults
        self.session = session
        self.endpointURL = endpointURL
        self.appVersion = appVersion
        self.logWriter = logWriter
        self.now = now
        self.architectureProvider = architectureProvider
        self.osVersionProvider = osVersionProvider
        self.localeProvider = localeProvider
        self.installIDGenerator = installIDGenerator
        self.isEnabled = Self.loadEnabled(from: defaults)
    }

    /// 应用启动时调用：立即返回，不阻塞启动、更新检查或 UI。
    /// 返回的后台任务可供测试等待，调用方通常无需等待。
    @discardableResult
    func start() -> Task<Void, Never>? {
        guard isEnabled, !hasAttemptedThisRun else {
            return nil
        }
        guard isLaunchEligible(at: now()) else {
            return nil
        }
        return scheduleAttempt()
    }

    /// 设置页开关：实时持久化；从关闭切换到开启时立即尝试上报一次（同一运行内仍不重复）。
    @discardableResult
    func setEnabled(_ enabled: Bool) -> Task<Void, Never>? {
        let wasEnabled = isEnabled
        defaults.set(enabled, forKey: UsageAnalyticsPreference.enabledKey)
        isEnabled = enabled

        guard enabled, !wasEnabled, !hasAttemptedThisRun else {
            return nil
        }
        return scheduleAttempt()
    }

    /// 应用退出时取消尚未完成的请求；已发出的单次请求也可自然结束。
    func stop() {
        inFlightTask?.cancel()
        inFlightTask = nil
    }

    static func loadEnabled(from defaults: UserDefaults) -> Bool {
        guard defaults.object(forKey: UsageAnalyticsPreference.enabledKey) != nil else {
            return false
        }
        return defaults.bool(forKey: UsageAnalyticsPreference.enabledKey)
    }
}

private extension UsageAnalyticsReporter {
    func isLaunchEligible(at date: Date) -> Bool {
        if defaults.string(forKey: UsageAnalyticsPreference.lastReportedVersionKey) != appVersion {
            return true
        }
        guard defaults.object(forKey: UsageAnalyticsPreference.lastAttemptAtKey) != nil else {
            return true
        }
        let lastAttempt = defaults.double(forKey: UsageAnalyticsPreference.lastAttemptAtKey)
        return date.timeIntervalSince1970 - lastAttempt >= UsageAnalyticsPreference.minimumInterval
    }

    func scheduleAttempt() -> Task<Void, Never>? {
        guard isEnabled, !hasAttemptedThisRun, inFlightTask == nil else {
            return nil
        }
        hasAttemptedThisRun = true
        let task = Task { [weak self] in
            guard let self else { return }
            await self.performAttempt()
        }
        inFlightTask = task
        return task
    }

    func performAttempt() async {
        defer {
            inFlightTask = nil
        }
        guard isEnabled, !Task.isCancelled else {
            // 尚未发出请求；允许同一运行内之后重新开启开关时再尝试一次。
            hasAttemptedThisRun = false
            return
        }

        let installID = resolvedInstallID()
        let payload = UsageAnalyticsPayload(
            schemaVersion: 1,
            product: "mytoken",
            platform: "mac",
            installId: installID,
            appVersion: cleaned(appVersion, fallback: "0.0.0"),
            versionCode: 0,
            arch: cleaned(architectureProvider(), fallback: "arm64"),
            osVersion: cleaned(osVersionProvider(), fallback: "unknown"),
            locale: cleaned(localeProvider(), fallback: "und")
        )
        guard let request = makeRequest(payload: payload) else {
            await logWriter.log(
                level: .warning,
                event: "usage_analytics_report_failed",
                details: "reason=request_encoding"
            )
            recordAttempt()
            return
        }

        do {
            let (_, response) = try await session.data(for: request)
            guard let httpResponse = response as? HTTPURLResponse else {
                await logWriter.log(
                    level: .warning,
                    event: "usage_analytics_report_failed",
                    details: "reason=invalid_response"
                )
                recordAttempt()
                return
            }
            if (200...299).contains(httpResponse.statusCode) {
                await logWriter.log(
                    level: .info,
                    event: "usage_analytics_report_succeeded",
                    details: "status=\(httpResponse.statusCode)"
                )
            } else {
                await logWriter.log(
                    level: .warning,
                    event: "usage_analytics_report_failed",
                    details: "status=\(httpResponse.statusCode)"
                )
            }
            recordAttempt()
        } catch {
            if Task.isCancelled {
                return
            }
            let reason = (error as? URLError).map { "network_\($0.code.rawValue)" } ?? "network"
            await logWriter.log(
                level: .warning,
                event: "usage_analytics_report_failed",
                details: "reason=\(reason)"
            )
            recordAttempt()
        }
    }

    func recordAttempt() {
        defaults.set(
            now().timeIntervalSince1970,
            forKey: UsageAnalyticsPreference.lastAttemptAtKey
        )
        defaults.set(appVersion, forKey: UsageAnalyticsPreference.lastReportedVersionKey)
    }

    func resolvedInstallID() -> String {
        if let stored = defaults.string(forKey: UsageAnalyticsPreference.installIDKey),
           let validated = Self.validatedUUIDv4(stored) {
            return validated
        }
        let generated = installIDGenerator().uuidString.lowercased()
        defaults.set(generated, forKey: UsageAnalyticsPreference.installIDKey)
        return generated
    }

    func makeRequest(payload: UsageAnalyticsPayload) -> URLRequest? {
        guard let body = try? JSONEncoder().encode(payload) else {
            return nil
        }
        var request = URLRequest(
            url: endpointURL,
            cachePolicy: .reloadIgnoringLocalCacheData,
            timeoutInterval: UsageAnalyticsPreference.requestTimeout
        )
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpShouldHandleCookies = false
        request.httpBody = body
        return request
    }

    func cleaned(_ value: String, fallback: String) -> String {
        let scalars = value.unicodeScalars.filter { !CharacterSet.controlCharacters.contains($0) }
        let cleaned = String(String.UnicodeScalarView(scalars))
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else {
            return fallback
        }
        return String(cleaned.prefix(UsageAnalyticsPreference.maxFieldLength))
    }

    static func validatedUUIDv4(_ raw: String) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count == 36, UUID(uuidString: trimmed) != nil else {
            return nil
        }
        let characters = Array(trimmed.uppercased())
        guard characters[14] == "4", "89AB".contains(characters[19]) else {
            return nil
        }
        return trimmed
    }
}
