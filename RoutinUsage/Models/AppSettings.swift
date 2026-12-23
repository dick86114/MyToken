import Foundation
import Observation

struct AlertThresholds: Codable, Equatable, Sendable {
    let low: Int
    let high: Int

    init(
        low: Int = Int(UsageHealthThresholds.warningUsedPercent),
        high: Int = Int(UsageHealthThresholds.criticalUsedPercent)
    ) {
        precondition(Self.isValid(low: low, high: high), "通知阈值必须位于 1...100，且低阈值小于高阈值")
        self.low = low
        self.high = high
    }

    static func isValid(low: Int, high: Int) -> Bool {
        (1...100).contains(low) && (1...100).contains(high) && low < high
    }
}

enum UpdateChannel: String, Codable, Equatable, Hashable, Sendable, CaseIterable {
    case direct
    case cdn
}

@Observable
final class AppSettings {
    static let presetRefreshMinutes = [1, 5, 15, 30]
    static let refreshMinutesRange = 1...1440
    static let cdnBases = ["https://ghfast.top", "https://gh-proxy.com", "https://ghproxy.net"]

    @ObservationIgnored private let defaults: UserDefaults
    private var credentialUsagePreferences: [String: CredentialUsagePreferences]
    @ObservationIgnored private var migratedUsagePreferenceIDs: Set<String>

    var refreshMinutes: Int {
        didSet {
            guard Self.refreshMinutesRange.contains(refreshMinutes) else {
                refreshMinutes = oldValue
                return
            }
            defaults.set(refreshMinutes, forKey: Keys.refreshMinutes)
        }
    }

    var displayDimension: DisplayDimension {
        didSet {
            defaults.set(displayDimension.rawValue, forKey: Keys.displayDimension)
        }
    }

    var displayOrder: CredentialDisplayOrder {
        didSet {
            persistDisplayOrder()
        }
    }

    var menuBarStyle: MenuBarStyle {
        didSet {
            defaults.set(menuBarStyle.rawValue, forKey: Keys.menuBarStyle)
        }
    }

    /// 菜单栏只显示数值本身，隐藏货币符号和百分号等单位。
    var menuBarHidesUnits: Bool {
        didSet {
            defaults.set(menuBarHidesUnits, forKey: Keys.menuBarHidesUnits)
        }
    }

    var notificationsEnabled: Bool {
        didSet {
            defaults.set(notificationsEnabled, forKey: Keys.notificationsEnabled)
        }
    }

    var thresholds: AlertThresholds {
        didSet {
            defaults.set(thresholds.low, forKey: Keys.lowThreshold)
            defaults.set(thresholds.high, forKey: Keys.highThreshold)
        }
    }

    var menuBarColorRules: MenuBarColorRules {
        didSet {
            guard menuBarColorRules.isValid else {
                menuBarColorRules = oldValue
                return
            }
            persistMenuBarColorRules()
        }
    }

    var launchAtLogin: Bool {
        didSet {
            defaults.set(launchAtLogin, forKey: Keys.launchAtLogin)
        }
    }

    /// 是否注册全局快捷键；默认关闭。
    var globalShortcutEnabled: Bool {
        didSet {
            defaults.set(globalShortcutEnabled, forKey: Keys.globalShortcutEnabled)
        }
    }

    /// 唤起主窗口的全局快捷键；nil 表示用户主动清除。
    var globalShortcut: GlobalShortcut? {
        didSet {
            persistGlobalShortcut()
        }
    }

    var updateChannel: UpdateChannel {
        didSet {
            guard updateChannel != oldValue || defaults.string(forKey: Keys.updateChannel) != updateChannel.rawValue else {
                return
            }
            defaults.set(updateChannel.rawValue, forKey: Keys.updateChannel)
            if updateChannel == .cdn, updateCDNBase.isEmpty {
                updateCDNBase = Self.cdnBases[0]
            }
            syncUpdateMirrorBase()
        }
    }

    var updateCDNBase: String {
        didSet {
            let fallback = Self.isValidCDNBase(oldValue) ? oldValue : Self.cdnBases[0]
            let sanitized = Self.sanitizedCDNBase(updateCDNBase, fallback: fallback)
            if sanitized != updateCDNBase {
                updateCDNBase = sanitized
            }
            defaults.set(updateCDNBase, forKey: Keys.updateCDNBase)
            syncUpdateMirrorBase()
        }
    }

    /// 更新 CDN 源只允许 HTTPS；去掉空白与末尾 `/`，非法值回退到 `fallback`。
    static func sanitizedCDNBase(_ raw: String, fallback: String) -> String {
        let trimmed = raw
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        return isValidCDNBase(trimmed) ? trimmed : fallback
    }

    static func isValidCDNBase(_ value: String) -> Bool {
        guard let components = URLComponents(string: value),
              components.scheme?.lowercased() == "https",
              let host = components.host,
              !host.isEmpty,
              components.user == nil,
              components.password == nil,
              components.query == nil,
              components.fragment == nil else {
            return false
        }
        return true
    }

    var usageCardDensity: UsageCardDensity {
        didSet {
            defaults.set(usageCardDensity.rawValue, forKey: Keys.usageCardDensity)
        }
    }

    var appearance: AppAppearance {
        didSet {
            defaults.set(appearance.rawValue, forKey: Keys.appearance)
        }
    }

    var appTheme: AppThemeFamily {
        didSet {
            defaults.set(appTheme.rawValue, forKey: Keys.appTheme)
        }
    }

    var ringStyle: AppRingStyle {
        didSet {
            defaults.set(ringStyle.rawValue, forKey: Keys.ringStyle)
        }
    }

    var headerDecoration: AppDecoration {
        didSet {
            defaults.set(headerDecoration.rawValue, forKey: Keys.headerDecoration)
        }
    }

    var progressStyle: AppProgressStyle {
        didSet {
            defaults.set(progressStyle.rawValue, forKey: Keys.progressStyle)
        }
    }

    /// nil = 直连 GitHub；非空 = 走该 HTTPS 镜像前缀下载和检测。
    var updateMirrorBase: String? {
        updateChannel == .cdn && Self.isValidCDNBase(updateCDNBase) ? updateCDNBase : nil
    }

    private func syncUpdateMirrorBase() {
        if let mirror = updateMirrorBase {
            defaults.set(mirror, forKey: "updateMirrorBase")
        } else {
            defaults.removeObject(forKey: "updateMirrorBase")
        }
    }

    var hasPersistedDisplayOrder: Bool {
        defaults.data(forKey: Self.displayOrderKey) != nil
    }

    func importLegacyDisplayOrder(allIDs: [UUID]) {
        guard !hasPersistedDisplayOrder else { return }
        let selected = (defaults.stringArray(forKey: Keys.selectedCredentialIDs) ?? [])
            .compactMap(UUID.init(uuidString:))
        let available = (defaults.stringArray(forKey: Keys.availableCredentialIDs) ?? [])
            .compactMap(UUID.init(uuidString:))
        displayOrder = CredentialDisplayOrder.migrated(
            selected: selected,
            available: available,
            allIDs: allIDs
        )
    }

    func appendCredential(_ id: UUID) {
        var order = displayOrder
        order.popoverCredentialIDs.append(id)
        displayOrder = order
    }

    func removeCredential(_ id: UUID) {
        displayOrder = displayOrder.removingCredential(id)
    }

    func usagePreferences(for id: UUID) -> CredentialUsagePreferences {
        credentialUsagePreferences[id.uuidString] ?? .defaultValue
    }

    func storedUsagePreferences(for id: UUID) -> CredentialUsagePreferences? {
        credentialUsagePreferences[id.uuidString]
    }

    var backupSettings: ConfigurationBackupSettings {
        ConfigurationBackupSettings(
            refreshMinutes: refreshMinutes,
            displayDimension: displayDimension,
            usageCardDensity: usageCardDensity,
            appearance: appearance,
            appTheme: appTheme,
            ringStyle: ringStyle,
            headerDecoration: headerDecoration,
            progressStyle: progressStyle,
            menuBarStyle: menuBarStyle,
            menuBarHidesUnits: menuBarHidesUnits,
            notificationsEnabled: notificationsEnabled,
            thresholds: thresholds,
            menuBarColorRules: menuBarColorRules,
            launchAtLogin: launchAtLogin,
            globalShortcutEnabled: globalShortcutEnabled,
            globalShortcut: globalShortcut,
            updateChannel: updateChannel,
            updateCDNBase: updateCDNBase,
            displayOrder: displayOrder,
            credentialUsagePreferences: credentialUsagePreferences
        )
    }

    func applyBackup(_ backup: ConfigurationBackupSettings) {
        refreshMinutes = AppSettings.refreshMinutesRange.contains(backup.refreshMinutes)
            ? backup.refreshMinutes
            : refreshMinutes
        displayDimension = backup.displayDimension
        usageCardDensity = backup.usageCardDensity
        appearance = backup.appearance
        appTheme = backup.appTheme
        ringStyle = backup.ringStyle
        headerDecoration = backup.headerDecoration
        progressStyle = backup.progressStyle
        menuBarStyle = backup.menuBarStyle
        menuBarHidesUnits = backup.menuBarHidesUnits
        notificationsEnabled = backup.notificationsEnabled
        thresholds = backup.thresholds
        if backup.menuBarColorRules.isValid {
            menuBarColorRules = backup.menuBarColorRules
        }
        launchAtLogin = backup.launchAtLogin
        globalShortcutEnabled = backup.globalShortcutEnabled
        globalShortcut = backup.globalShortcut
        updateChannel = backup.updateChannel
        updateCDNBase = backup.updateChannel == .cdn
            && AppSettings.cdnBases.contains(backup.updateCDNBase)
            ? backup.updateCDNBase
            : updateCDNBase
        displayOrder = backup.displayOrder
        credentialUsagePreferences = backup.credentialUsagePreferences
        persistCredentialUsagePreferences()
    }

    func setUsagePreferences(_ preferences: CredentialUsagePreferences, for id: UUID) {
        let key = id.uuidString
        guard credentialUsagePreferences[key] != preferences else { return }
        credentialUsagePreferences[key] = preferences
        persistCredentialUsagePreferences()
    }

    func removeUsagePreferences(for id: UUID) {
        credentialUsagePreferences.removeValue(forKey: id.uuidString)
        persistCredentialUsagePreferences()
    }

    func migrateUsagePreferencesIfNeeded(
        for configuration: KeyConfiguration,
        metrics: [NormalizedUsageMetric],
        capabilities: [UsageMetricCapability]
    ) {
        let id = configuration.id
        guard storedUsagePreferences(for: id) == nil,
              !migratedUsagePreferenceIDs.contains(id.uuidString)
        else { return }

        var preferences = CredentialUsagePreferences.defaultValue
        preferences.menuBarMetricID = legacyMenuBarMetricID(
            for: displayDimension,
            metrics: metrics,
            capabilities: capabilities
        )
        preferences = MetricAlertRuleResolver.reconcile(
            existing: preferences,
            metrics: metrics,
            capabilities: capabilities,
            legacyThresholds: thresholds
        )
        setUsagePreferences(preferences, for: id)

        migratedUsagePreferenceIDs.insert(id.uuidString)
        persistMigratedUsagePreferenceIDs()
    }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults

        // 旧版本已经写入过偏好键即为升级用户；空域视为全新安装。
        // 主题新默认值只作用于全新安装，升级用户缺省时保持旧外观。
        let hasLegacySettings = defaults.object(forKey: Keys.refreshMinutes) != nil
            || defaults.object(forKey: Keys.usageCardDensity) != nil
            || defaults.object(forKey: Self.displayOrderKey) != nil
            || defaults.object(forKey: Keys.selectedCredentialIDs) != nil
            || defaults.object(forKey: Keys.availableCredentialIDs) != nil
            || defaults.object(forKey: Self.credentialUsagePreferencesKey) != nil

        let storedRefreshMinutes = defaults.object(forKey: Keys.refreshMinutes) as? Int
        if let storedRefreshMinutes,
           Self.refreshMinutesRange.contains(storedRefreshMinutes) {
            refreshMinutes = storedRefreshMinutes
        } else {
            refreshMinutes = 5
        }

        let storedDimension = defaults.string(forKey: Keys.displayDimension)
            .flatMap(DisplayDimension.init(rawValue:))
        displayDimension = storedDimension ?? .fiveHour

        let storedMenuBarStyle = defaults.string(forKey: Keys.menuBarStyle)
            .flatMap(MenuBarStyle.init(rawValue:))
        menuBarStyle = storedMenuBarStyle ?? .aliasLogoProgress

        // 旧数据没有这个键，保持原来的“显示单位”。
        menuBarHidesUnits = defaults.bool(forKey: Keys.menuBarHidesUnits)

        if defaults.object(forKey: Keys.notificationsEnabled) == nil {
            notificationsEnabled = true
        } else {
            notificationsEnabled = defaults.bool(forKey: Keys.notificationsEnabled)
        }

        let low = defaults.object(forKey: Keys.lowThreshold) as? Int
        let high = defaults.object(forKey: Keys.highThreshold) as? Int
        if let low, let high, AlertThresholds.isValid(low: low, high: high) {
            thresholds = AlertThresholds(low: low, high: high)
        } else {
            thresholds = AlertThresholds()
        }

        if let data = defaults.data(forKey: Keys.menuBarColorRules),
           let decoded = try? JSONDecoder().decode(MenuBarColorRules.self, from: data),
           decoded.isValid {
            menuBarColorRules = decoded
        } else {
            menuBarColorRules = .standard
        }

        launchAtLogin = defaults.bool(forKey: Keys.launchAtLogin)
        globalShortcutEnabled = defaults.bool(forKey: Keys.globalShortcutEnabled)
        if let data = defaults.data(forKey: Keys.globalShortcut),
           let stored = try? JSONDecoder().decode(GlobalShortcutStorage.self, from: data) {
            globalShortcut = stored.shortcut
        } else {
            globalShortcut = .defaultShortcut
        }
        updateChannel = defaults.string(forKey: Keys.updateChannel)
            .flatMap(UpdateChannel.init(rawValue:)) ?? .direct
        updateCDNBase = Self.sanitizedCDNBase(
            defaults.string(forKey: Keys.updateCDNBase) ?? Self.cdnBases[0],
            fallback: Self.cdnBases[0]
        )

        if let data = defaults.data(forKey: Self.displayOrderKey),
           let decoded = try? JSONDecoder().decode(CredentialDisplayOrder.self, from: data) {
            displayOrder = decoded
        } else {
            displayOrder = CredentialDisplayOrder()
        }

        if let data = defaults.data(forKey: Self.credentialUsagePreferencesKey),
           let decoded = try? JSONDecoder().decode(
               [String: CredentialUsagePreferences].self,
               from: data
           ) {
            credentialUsagePreferences = decoded
        } else {
            credentialUsagePreferences = [:]
        }

        let storedMigratedIDs = defaults.stringArray(forKey: Self.migratedUsagePreferenceIDsKey) ?? []
        migratedUsagePreferenceIDs = Set(storedMigratedIDs)

        if let storedDensity = defaults.string(forKey: Keys.usageCardDensity)
            .flatMap({ UsageCardDensity(rawValue: $0) }) {
            usageCardDensity = storedDensity
        } else {
            let initialDensity: UsageCardDensity = hasLegacySettings ? .full : .compact
            defaults.set(initialDensity.rawValue, forKey: Keys.usageCardDensity)
            usageCardDensity = initialDensity
        }

        appearance = defaults.string(forKey: Keys.appearance)
            .flatMap(AppAppearance.init(rawValue:)) ?? .system

        appTheme = defaults.string(forKey: Keys.appTheme)
            .flatMap(AppThemeFamily.init(rawValue:)) ?? .standard
        ringStyle = defaults.string(forKey: Keys.ringStyle)
            .flatMap(AppRingStyle.init(rawValue:)) ?? .focus

        let storedDecorationRaw = defaults.string(forKey: Keys.headerDecoration)
        if let storedDecoration = storedDecorationRaw.flatMap(AppDecoration.init(migrating:)) {
            headerDecoration = storedDecoration
            // 旧版票头装饰已移除：读到时立刻改写为棉纸，避免下次启动再次迁移。
            if storedDecoration.rawValue != storedDecorationRaw {
                defaults.set(storedDecoration.rawValue, forKey: Keys.headerDecoration)
            }
        } else {
            let initialDecoration: AppDecoration = hasLegacySettings ? .paper : .none
            headerDecoration = initialDecoration
            if defaults.object(forKey: Keys.headerDecoration) == nil {
                defaults.set(initialDecoration.rawValue, forKey: Keys.headerDecoration)
            }
        }

        if let storedProgress = defaults.string(forKey: Keys.progressStyle)
            .flatMap(AppProgressStyle.init(rawValue:)) {
            progressStyle = storedProgress
        } else {
            let initialProgress: AppProgressStyle = hasLegacySettings ? .line : .segment
            progressStyle = initialProgress
            if defaults.object(forKey: Keys.progressStyle) == nil {
                defaults.set(initialProgress.rawValue, forKey: Keys.progressStyle)
            }
        }

        syncUpdateMirrorBase()
    }
}

private extension AppSettings {
    enum Keys {
        static let refreshMinutes = "refreshMinutes"
        static let displayDimension = "displayDimension"
        static let menuBarStyle = "menuBarStyle"
        static let menuBarHidesUnits = "menuBarHidesUnits"
        static let notificationsEnabled = "notificationsEnabled"
        static let lowThreshold = "notificationLowThreshold"
        static let highThreshold = "notificationHighThreshold"
        static let menuBarColorRules = "menuBarColorRules"
        static let launchAtLogin = "launchAtLogin"
        static let globalShortcutEnabled = "globalShortcutEnabled"
        static let globalShortcut = "globalShortcut.v1"
        static let updateChannel = "updateChannel"
        static let updateCDNBase = "updateCDNBase"
        static let selectedCredentialIDs = "selectedCredentialIDs"
        static let availableCredentialIDs = "availableCredentialIDs"
        static let usageCardDensity = "usageCardDensity"
        static let appearance = "appearance"
        static let appTheme = "themeFamily"
        static let ringStyle = "ringStyle"
        static let headerDecoration = "headerDecoration"
        static let progressStyle = "progressStyle"
    }

    static let displayOrderKey = "displayOrder.v1"
    static let credentialUsagePreferencesKey = "credentialUsagePreferences.v1"
    static let migratedUsagePreferenceIDsKey = "credentialUsagePreferencesMigratedCredentialIDs.v1"

    func persistDisplayOrder() {
        if let data = try? JSONEncoder().encode(displayOrder) {
            defaults.set(data, forKey: Self.displayOrderKey)
        }
    }

    func persistCredentialUsagePreferences() {
        if let data = try? JSONEncoder().encode(credentialUsagePreferences) {
            defaults.set(data, forKey: Self.credentialUsagePreferencesKey)
        }
    }

    func persistMenuBarColorRules() {
        if let data = try? JSONEncoder().encode(menuBarColorRules) {
            defaults.set(data, forKey: Keys.menuBarColorRules)
        }
    }

    func persistGlobalShortcut() {
        let storage = GlobalShortcutStorage(shortcut: globalShortcut)
        if let data = try? JSONEncoder().encode(storage) {
            defaults.set(data, forKey: Keys.globalShortcut)
        }
    }

    private func legacyMenuBarMetricID(
        for dimension: DisplayDimension,
        metrics: [NormalizedUsageMetric],
        capabilities: [UsageMetricCapability]
    ) -> String? {
        let acceptedIDs = Set(metrics.map(\.id) + capabilities.map(\.metricID))
        let primaryID = dimension == .fiveHour ? "fiveHour" : "weekly"
        if acceptedIDs.contains(primaryID) {
            return primaryID
        }

        let alternateID = dimension == .fiveHour ? "five-hour" : "weekly"
        return acceptedIDs.contains(alternateID) ? alternateID : nil
    }

    private func persistMigratedUsagePreferenceIDs() {
        defaults.set(Array(migratedUsagePreferenceIDs), forKey: Self.migratedUsagePreferenceIDsKey)
    }
}

/// 用包装类型区分「键不存在（使用默认快捷键）」和「用户已清除（nil）」。
private struct GlobalShortcutStorage: Codable {
    var shortcut: GlobalShortcut?
}
