import AppKit
import Foundation
import Observation
@preconcurrency import UserNotifications

@MainActor
protocol RefreshScheduling: AnyObject {
    func start(minutes: Int, onTick: @escaping @Sendable () -> Void)
    func reschedule(minutes: Int)
    func stop()
}

enum AppUpdateStatus: Equatable {
    case idle
    case checking
    case available(AppUpdate)
    /// 自动后台下载中，携带目标版本与进度。
    case autoDownloading(AppUpdate, progress: Double?)
    /// 安装包已下载并暂存，等待用户点击「重启并更新」。
    case readyToInstall(AppUpdate)
    case downloading(progress: Double?)
    case completed(String)
    case failed(String)

    var readyToInstallUpdate: AppUpdate? {
        if case let .readyToInstall(update) = self {
            return update
        }
        return nil
    }

    var autoDownloadingState: (update: AppUpdate, progress: Double?)? {
        if case let .autoDownloading(update, progress) = self {
            return (update, progress)
        }
        return nil
    }
}

/// 更新检测来源：自动检测失败保持静默，只有用户手动检测才提示失败。
enum UpdateCheckSource: Sendable {
    case automatic
    case user
}

extension RefreshScheduler: RefreshScheduling {}

actor AuthorizationCachingNotificationSender: NotificationSending {
    private let sender: any NotificationSending
    private var authorizationTask: Task<Bool, Error>?

    init(sender: any NotificationSending) {
        self.sender = sender
    }

    func requestAuthorization() async throws -> Bool {
        if let authorizationTask {
            return try await authorizationTask.value
        }

        let sender = sender
        let task = Task {
            try await sender.requestAuthorization()
        }
        authorizationTask = task
        do {
            let result = try await task.value
            authorizationTask = nil
            return result
        } catch {
            authorizationTask = nil
            throw error
        }
    }

    func send(_ alert: UsageAlert) async throws {
        try await sender.send(alert)
    }
}

/// 通知点击路由到状态栏/设置窗口的依赖；测试可注入以覆盖冷启动暂存与已安装热路径。
struct NotificationPresentationDependencies: Sendable {
    let hasStatusBarController: @MainActor @Sendable () -> Bool
    let presentSettings: @MainActor @Sendable () -> Void
    let presentCredential: @MainActor @Sendable (UUID) -> Void

    static let live = NotificationPresentationDependencies(
        hasStatusBarController: { StatusBarController.shared != nil },
        presentSettings: { StatusBarController.shared?.presentSettings() },
        presentCredential: { StatusBarController.shared?.presentCredential($0) }
    )
}

@MainActor
@Observable
final class AppEnvironment {
    let settings: AppSettings
    let updateSourcePreferences: UpdateSourcePreferences
    let store: UsageStore
    let loginItemManager: any LoginItemManaging
    let providerRegistry: ProviderRegistry?
    let widgetSnapshotSynchronizer: WidgetSnapshotSynchronizer?
    var pendingSettingsCredentialID: UUID?
    /// 设置窗口一次性路由：非 nil 时切换到「帮助与更新」并高亮「匿名使用统计」开关。
    private(set) var pendingAnalyticsSettingHighlightToken: UUID?
    /// 全局快捷键注册失败时的提示（例如被其他应用占用）。
    var globalShortcutRegistrationError: String?
    private(set) var updateStatus: AppUpdateStatus = .idle
    private(set) var autoUpdateEnabled: Bool
    private(set) var isInstallingStagedUpdate = false
    private(set) var releaseHistoryState: AppReleaseHistoryState = .idle
    private(set) var updateCompletionNotice: UpdateCompletionNotice?
    private(set) var diagnosticsExportMessage: String?

    @ObservationIgnored private let refreshScheduler: any RefreshScheduling
    @ObservationIgnored private let keyRepository: KeyRepository
    @ObservationIgnored private let notificationSender: any NotificationSending
    @ObservationIgnored private let updateService: any UpdateChecking
    @ObservationIgnored private let updatePreferences: AppUpdatePreferences
    @ObservationIgnored private let stagingStore: UpdateStagingStore
    @ObservationIgnored private let updateInstaller: any UpdateInstalling
    @ObservationIgnored private let releaseHistoryCache: (any ReleaseHistoryCacheStoring)?
    @ObservationIgnored private let releaseHistoryAppVersion: String
    @ObservationIgnored private let logWriter: any AppLogWriting
    @ObservationIgnored private let updateCheckScheduler: any UpdateCheckScheduling
    @ObservationIgnored private let notificationTaskYield: @Sendable () async -> Void
    @ObservationIgnored let usageAnalyticsReporter: UsageAnalyticsReporter
    @ObservationIgnored let usageAnalyticsPromptController: UsageAnalyticsPromptController
    @ObservationIgnored let gitHubTokenStore: any GitHubTokenStoring
    @ObservationIgnored let serverSyncPasswordStore: any ServerSyncPasswordStoring
    @ObservationIgnored let serverSyncAddressStore: any ServerSyncAddressStoring
    @ObservationIgnored private var popoverOrderingController: CredentialOrderingController?
    @ObservationIgnored private let applicationNotificationCenter: NotificationCenter
    @ObservationIgnored private var terminationObservation: ApplicationTerminationObservation?
    @ObservationIgnored private var pendingNotificationPresentation: PendingNotificationPresentation?
    @ObservationIgnored private let notificationPresentationDependencies: NotificationPresentationDependencies
    var hasPendingNotificationPresentation: Bool {
        pendingNotificationPresentation != nil
    }
    @ObservationIgnored private var isStarted = false
    @ObservationIgnored private var hasRequestedNotificationAuthorization = false
    @ObservationIgnored private var notificationAuthorizationTask: Task<Void, Never>?
    @ObservationIgnored private var updateCheckTask: Task<Void, Never>?
    @ObservationIgnored private var releaseHistoryTask: Task<Void, Never>?
    @ObservationIgnored private var updateCheckGeneration = 0
    @ObservationIgnored private var updateStatusBeforeChecking: AppUpdateStatus?
    @ObservationIgnored private var autoDownloadTask: Task<Void, Never>?
    @ObservationIgnored private var autoDownloadGeneration = 0
    @ObservationIgnored private var stagedUpdate: StagedUpdate?

    init(
        settings: AppSettings,
        store: UsageStore,
        refreshScheduler: any RefreshScheduling,
        loginItemManager: any LoginItemManaging,
        keyRepository: KeyRepository,
        notificationSender: any NotificationSending,
        applicationNotificationCenter: NotificationCenter = .default,
        updateService: any UpdateChecking = NoUpdateService(),
        releaseHistoryCache: (any ReleaseHistoryCacheStoring)? = nil,
        releaseHistoryAppVersion: String = RoutinUsageApp.currentVersion,
        updateCheckScheduler: (any UpdateCheckScheduling)? = nil,
        notificationTaskYield: @escaping @Sendable () async -> Void = { await Task.yield() },
        logWriter: any AppLogWriting = NoopAppLogWriter(),
        providerRegistry: ProviderRegistry? = nil,
        widgetSnapshotSynchronizer: WidgetSnapshotSynchronizer? = nil,
        gitHubTokenStore: any GitHubTokenStoring = AppLocalGitHubTokenStore(
            secretFileStore: PrivateSecretFileStore()
        ),
        serverSyncPasswordStore: any ServerSyncPasswordStoring = AppLocalServerSyncPasswordStore(
            secretFileStore: PrivateSecretFileStore()
        ),
        serverSyncAddressStore: any ServerSyncAddressStoring = AppLocalServerSyncAddressStore(),
        updateSourcePreferences: UpdateSourcePreferences? = nil,
        updatePreferences: AppUpdatePreferences? = nil,
        stagingStore: UpdateStagingStore? = nil,
        updateInstaller: (any UpdateInstalling)? = nil,
        usageAnalyticsReporter: UsageAnalyticsReporter? = nil,
        usageAnalyticsPromptController: UsageAnalyticsPromptController? = nil,
        notificationPresentationDependencies: NotificationPresentationDependencies = .live
    ) {
        self.settings = settings
        self.updateSourcePreferences = updateSourcePreferences ?? UpdateSourcePreferences()
        self.store = store
        settings.importLegacyDisplayOrder(allIDs: store.orderedKeyIDs)
        self.refreshScheduler = refreshScheduler
        self.loginItemManager = loginItemManager
        self.keyRepository = keyRepository
        self.notificationSender = notificationSender
        self.applicationNotificationCenter = applicationNotificationCenter
        self.updateService = updateService
        let resolvedUpdatePreferences = updatePreferences ?? AppUpdatePreferences()
        self.updatePreferences = resolvedUpdatePreferences
        self.autoUpdateEnabled = resolvedUpdatePreferences.isEnabled
        self.stagingStore = stagingStore ?? UpdateStagingStore()
        self.updateInstaller = updateInstaller ?? SystemUpdateInstaller()
        self.releaseHistoryCache = releaseHistoryCache
        self.releaseHistoryAppVersion = releaseHistoryAppVersion
        self.logWriter = logWriter
        self.updateCheckScheduler = updateCheckScheduler ?? UpdateCheckScheduler()
        self.notificationTaskYield = notificationTaskYield
        self.usageAnalyticsReporter = usageAnalyticsReporter ?? UsageAnalyticsReporter(logWriter: logWriter)
        self.usageAnalyticsPromptController = usageAnalyticsPromptController
            ?? UsageAnalyticsPromptController()
        self.gitHubTokenStore = gitHubTokenStore
        self.serverSyncPasswordStore = serverSyncPasswordStore
        self.serverSyncAddressStore = serverSyncAddressStore
        self.notificationPresentationDependencies = notificationPresentationDependencies
        self.providerRegistry = providerRegistry
        self.widgetSnapshotSynchronizer = widgetSnapshotSynchronizer
        updateCompletionNotice = UpdateCompletionNotice.consume()
    }

    static func live() -> AppEnvironment {
        UserDefaultsMigration.migrateCompatiblePreferences()
        let defaults = UserDefaults.standard
        let logWriter = AppLogStore.shared
        let settings = AppSettings(defaults: defaults)
        // 凭证明文存应用私有目录；启动时迁移旧版 UserDefaults 键并删除，正式签名后再切系统钥匙串。
        let secretFileStore = PrivateSecretFileStore()
        LegacySecretMigration.migrate(defaults: defaults, secretFileStore: secretFileStore)
        let keyStore = LocalKeyStore(secretFileStore: secretFileStore)
        let keyRepository = KeyRepository(defaults: defaults, localStore: keyStore)
        let localStore: any CredentialStoring = keyStore
        let cache = UsageCache(defaults: defaults)
        let apiClient = UsageAPIClient(session: .shared, mapper: UsageMapper())
        let alertEvaluator = AlertEvaluator(defaults: defaults)
        let notificationEventBridge = NotificationEventBridge()
        let notificationSender = AuthorizationCachingNotificationSender(
            sender: UserNotificationSender(
                onAcknowledge: { payload in
                    alertEvaluator.acknowledge(notificationPayload: payload)
                },
                onOpen: { keyID in
                    await notificationEventBridge.open(keyID)
                }
            )
        )
        let gitHubTokenStore = AppLocalGitHubTokenStore(secretFileStore: secretFileStore)
        let serverSyncPasswordStore = AppLocalServerSyncPasswordStore(secretFileStore: secretFileStore)
        let serverSyncAddressStore = AppLocalServerSyncAddressStore(defaults: defaults)
        let providerRegistry = ProviderRegistry(providers: [
            RoutinUsageProvider(client: apiClient),
            DeepSeekUsageProvider(session: .shared),
            GLMUsageProvider(session: .shared),
            VolcenginePlanUsageProvider(session: .shared),
            NewAPIUsageProvider(session: .shared),
            CommandCodeUsageProvider(session: .shared),
            XiaomiMiMoUsageProvider(session: .shared),
            OpenCodeUsageProvider(session: .shared),
            StepFunUsageProvider(session: .shared),
            MiniMaxUsageProvider(session: .shared),
            OpenDesignUsageProvider(session: .shared),
            GrsaiUsageProvider(session: .shared)
        ])
        let widgetSnapshotSynchronizer: WidgetSnapshotSynchronizer?
        let widgetDirectory = WidgetSnapshotAvailability.validateDirectory(
            WidgetSharedAppGroup.containerURL()
        )
        if let widgetDirectory {
            widgetSnapshotSynchronizer = WidgetSnapshotSynchronizer(
                store: WidgetSnapshotStore(directory: widgetDirectory),
                reloader: WidgetCenterReloader(),
                logWriter: logWriter
            )
        } else {
            widgetSnapshotSynchronizer = nil
            Task {
                await EnergyDiagnosticsBuffer.shared.record(
                    name: "widget_sync_disabled",
                    details: ["reason": "app_group_unavailable"]
                )
                await logWriter.log(
                    level: .warning,
                    event: "widget_group_unavailable",
                    details: nil
                )
            }
        }
        let widgetPublisher: (@MainActor @Sendable ([UUID: KeyUsageState], [UUID]) -> Void)?
        if let widgetSnapshotSynchronizer {
            widgetPublisher = { states, orderedKeyIDs in
                widgetSnapshotSynchronizer.publish(
                    states: states,
                    orderedKeyIDs: orderedKeyIDs
                )
            }
        } else {
            widgetPublisher = nil
        }
        let store = UsageStore(
            keyRepository: keyRepository,
            localStore: localStore,
            apiClient: apiClient,
            cache: cache,
            alertEvaluator: alertEvaluator,
            notificationSender: notificationSender,
            defaults: defaults,
            refreshMinutes: settings.refreshMinutes,
            notificationsEnabled: settings.notificationsEnabled,
            usagePreferencesProvider: { id in
                settings.usagePreferences(for: id)
            },
            setUsagePreferencesHandler: { preferences, id in
                settings.setUsagePreferences(preferences, for: id)
            },
            metricCapabilitiesProvider: { configuration in
                providerRegistry.metricCapabilities(for: configuration)
            },
            providerRegistry: providerRegistry,
            widgetPublisher: widgetPublisher
        )

        for configuration in keyRepository.list() {
            settings.migrateUsagePreferencesIfNeeded(
                for: configuration,
                metrics: store.state(for: configuration.id)?.snapshot?.normalizedMetrics ?? [],
                capabilities: providerRegistry.metricCapabilities(for: configuration)
            )
        }
        store.migrateMenuBarAutoSwitchPreferencesIfNeeded()
        store.normalizeMenuBarStylesIfNeeded()

        let updateSourcePreferences = UpdateSourcePreferences(defaults: defaults)
        let updateSourcePreferenceReader = UpdateSourcePreferenceReader(defaults: defaults)
        let gitHubUpdateService = GitHubUpdateService(
            logWriter: logWriter,
            tokenProvider: { [gitHubTokenStore] in gitHubTokenStore.readToken() }
        )
        let usageAnalyticsReporter = UsageAnalyticsReporter(
            defaults: defaults,
            session: .shared,
            appVersion: RoutinUsageApp.currentVersion,
            logWriter: logWriter
        )
        let usageAnalyticsPromptController = UsageAnalyticsPromptController(defaults: defaults)
        let environment = AppEnvironment(
            settings: settings,
            store: store,
            refreshScheduler: RefreshScheduler(),
            loginItemManager: LoginItemManager(),
            keyRepository: keyRepository,
            notificationSender: notificationSender,
            updateService: PreferredUpdateService(
                github: gitHubUpdateService,
                distribution: DistributionUpdateService(
                    session: .shared,
                    currentVersion: gitHubUpdateService.currentVersion,
                    logWriter: logWriter
                ),
                preferenceProvider: { updateSourcePreferenceReader.current() },
                logWriter: logWriter
            ),
            releaseHistoryCache: UserDefaultsReleaseHistoryCache(defaults: defaults),
            releaseHistoryAppVersion: RoutinUsageApp.currentVersion,
            updateCheckScheduler: UpdateCheckScheduler(),
            logWriter: logWriter,
            providerRegistry: providerRegistry,
            widgetSnapshotSynchronizer: widgetSnapshotSynchronizer,
            gitHubTokenStore: gitHubTokenStore,
            serverSyncPasswordStore: serverSyncPasswordStore,
            serverSyncAddressStore: serverSyncAddressStore,
            updateSourcePreferences: updateSourcePreferences,
            updatePreferences: AppUpdatePreferences(defaults: defaults),
            usageAnalyticsReporter: usageAnalyticsReporter,
            usageAnalyticsPromptController: usageAnalyticsPromptController
        )
        notificationEventBridge.setOpenHandler { [weak environment] keyID in
            environment?.presentCredentialFromNotification(keyID)
        }
        return environment
    }

    func start() async {
        guard !isStarted else {
            return
        }
        isStarted = true
        observeApplicationTermination()
        LoginItemSettingSynchronizer.synchronize(
            settings: settings,
            manager: loginItemManager
        )
        synchronizeStoreSettings()
        await EnergyDiagnosticsBuffer.shared.record(
            name: "app_started",
            details: [
                "refresh_minutes": String(settings.refreshMinutes),
                "credential_count": String(store.orderedKeyIDs.count),
                "widget_sync": widgetSnapshotSynchronizer == nil ? "disabled" : "enabled"
            ]
        )

        // 更新检查与六小时周期从启动阶段立即开始，不依赖首次用量刷新或通知授权。
        updateCheckScheduler.start { [weak self] in
            Task { @MainActor [weak self] in
                _ = self?.beginUpdateCheckIfNeeded(requiresStarted: true)
            }
        }
        _ = beginUpdateCheckIfNeeded(requiresStarted: true)

        // 匿名使用统计仅在用户开启后于后台尝试，绝不阻塞启动或更新检查。
        usageAnalyticsReporter.start()

        await store.refreshAll()
        guard isStarted else {
            return
        }
        refreshScheduler.start(minutes: settings.refreshMinutes) { [weak self] in
            Task { @MainActor [weak self] in
                await EnergyDiagnosticsBuffer.shared.record(name: "periodic_refresh_triggered")
                await self?.store.refreshAll()
            }
        }
        await notificationsDidChange(enabled: settings.notificationsEnabled)
        guard isStarted else {
            return
        }
    }

    func refreshIntervalDidChange(to minutes: Int) {
        synchronizeStoreSettings()
        guard isStarted else {
            return
        }
        refreshScheduler.reschedule(minutes: minutes)
    }

    func appearanceDidChange(to appearance: AppAppearance) {
        guard let app = NSApp else { return }
        switch appearance {
        case .system:
            app.appearance = nil
        case .light:
            app.appearance = NSAppearance(named: .aqua)
        case .dark:
            app.appearance = NSAppearance(named: .darkAqua)
        }
        // NSPopover 的展示窗口不会始终可靠继承应用级外观，菜单栏弹窗需要显式同步。
        StatusBarController.shared?.appearanceDidChange(to: appearance)
    }

    func notificationsDidChange(enabled: Bool) async {
        synchronizeStoreSettings()
        guard enabled else {
            hasRequestedNotificationAuthorization = false
            notificationAuthorizationTask?.cancel()
            notificationAuthorizationTask = nil
            return
        }
        guard !hasRequestedNotificationAuthorization else {
            return
        }
        hasRequestedNotificationAuthorization = true
        let notificationSender = notificationSender
        notificationAuthorizationTask = Task {
            _ = try? await notificationSender.requestAuthorization()
        }
        await notificationTaskYield()
    }

    func checkForUpdates() async {
        await logWriter.log(level: .info, event: "update_check_requested", details: "source=user")
        guard let task = beginUpdateCheckIfNeeded(requiresStarted: false, source: .user) else { return }
        await task.value
    }

    /// 关于页首次出现时加载完整发布日志，后续复用同一份内存结果。
    func loadReleaseHistoryIfNeeded(force: Bool = false) async {
        if !force {
            switch releaseHistoryState {
            case .loading, .loaded:
                return
            case .idle:
                if let releases = releaseHistoryCache?.load(appVersion: releaseHistoryAppVersion) {
                    releaseHistoryState = .loaded(releases)
                    return
                }
            case .failed:
                break
            }
        }
        if let releaseHistoryTask {
            await releaseHistoryTask.value
            return
        }
        releaseHistoryState = .loading
        let updateService = updateService
        let task = Task { [weak self] in
            do {
                let releases = try await updateService.fetchReleaseHistory()
                guard !Task.isCancelled else { return }
                self?.releaseHistoryCache?.save(
                    appVersion: self?.releaseHistoryAppVersion ?? "",
                    releases: releases
                )
                self?.releaseHistoryState = .loaded(releases)
            } catch is CancellationError {
                return
            } catch {
                self?.releaseHistoryState = .failed("更新日志加载失败，请稍后重试")
            }
            self?.releaseHistoryTask = nil
        }
        releaseHistoryTask = task
        await task.value
    }

    func setAutoUpdateEnabled(_ enabled: Bool) {
        guard autoUpdateEnabled != enabled else { return }
        autoUpdateEnabled = enabled
        updatePreferences.setEnabled(enabled)
        guard !isInstallingStagedUpdate else { return }

        switch updateStatus {
        case let .available(update) where enabled:
            startAutoDownload(for: update)
        case let .autoDownloading(update, _) where !enabled:
            cancelAutoDownload(restoring: update)
        default:
            break
        }
    }

    func installAvailableUpdate() async {
        switch updateStatus {
        case let .available(update):
            await installUpdateByDownloading(update)
        case let .readyToInstall(update):
            await installStagedUpdate(update)
        default:
            return
        }
    }

    private func installUpdateByDownloading(_ update: AppUpdate) async {
        await logWriter.log(
            level: .info,
            event: "update_install_started",
            details: "version=\(update.version)"
        )
        updateStatus = .downloading(progress: nil)
        do {
            let dmgURL = try await updateService.download(update) { [weak self] progress in
                await self?.setUpdateDownloadProgress(progress)
            }
            defer {
                try? FileManager.default.removeItem(at: dmgURL)
            }
            try await updateInstaller.install(
                dmgURL: dmgURL,
                update: update,
                previousVersion: RoutinUsageApp.currentVersion,
                logWriter: logWriter
            )
            updateStatus = .completed(update.version)
        } catch is CancellationError {
            await logWriter.log(level: .warning, event: "update_install_cancelled", details: nil)
            updateStatus = .available(update)
        } catch let error as UpdateServiceError {
            await logWriter.log(
                level: .error,
                event: "update_install_failed",
                details: String(describing: error)
            )
            updateStatus = .failed(Self.updateErrorDescription(error))
        } catch {
            await logWriter.log(
                level: .error,
                event: "update_install_failed",
                details: String(describing: error)
            )
            updateStatus = .failed("安装更新失败，请下载后手动安装")
        }
    }

    private func installStagedUpdate(_ update: AppUpdate) async {
        guard !isInstallingStagedUpdate else { return }
        isInstallingStagedUpdate = true
        defer { isInstallingStagedUpdate = false }

        guard let staged = stagedUpdate,
              staged.update.version == update.version else {
            stagedUpdate = nil
            await stagingStore.clear()
            await logWriter.log(
                level: .warning,
                event: "update_staged_file_invalid",
                details: "version=\(update.version) reason=missing_record"
            )
            await installUpdateByDownloading(update)
            return
        }

        let isValid = await stagingStore.validate(staged)
        guard isValid else {
            stagedUpdate = nil
            await stagingStore.clear()
            await logWriter.log(
                level: .warning,
                event: "update_staged_file_invalid",
                details: "version=\(update.version) reason=validation_failed"
            )
            await installUpdateByDownloading(update)
            return
        }

        await logWriter.log(
            level: .info,
            event: "update_install_started",
            details: "version=\(update.version) source=staged"
        )
        do {
            try await updateInstaller.install(
                dmgURL: staged.fileURL,
                update: update,
                previousVersion: RoutinUsageApp.currentVersion,
                logWriter: logWriter
            )
            stagedUpdate = nil
            await stagingStore.clear()
            updateStatus = .completed(update.version)
        } catch is CancellationError {
            await logWriter.log(level: .warning, event: "update_install_cancelled", details: nil)
            // 保留已暂存的安装包，等待用户再次点击「重启并更新」。
        } catch let error as UpdateServiceError {
            await logWriter.log(
                level: .error,
                event: "update_install_failed",
                details: String(describing: error)
            )
            updateStatus = .failed(Self.updateErrorDescription(error))
        } catch {
            await logWriter.log(
                level: .error,
                event: "update_install_failed",
                details: String(describing: error)
            )
            updateStatus = .failed("安装更新失败，请下载后手动安装")
        }
    }

    func openIssueReport() async {
        let version = RoutinUsageApp.currentVersion
        let context = IssueReportContext(
            version: version,
            operatingSystem: ProcessInfo.processInfo.operatingSystemVersionString,
            architecture: AppRuntimeInfo.architecture,
            updateStatus: IssueReporter.statusDescription(updateStatus),
            logs: await logWriter.recentText(maxCharacters: IssueReporter.maxLogCharacters)
        )
        guard let url = IssueReporter.makeIssueURL(context: context) else {
            await logWriter.log(level: .error, event: "issue_report_url_failed", details: nil)
            return
        }
        guard IssueReporter.openIssueURL(url) else {
            // 不再把包含日志正文的 URL 写回 app.log，避免重复扩大落盘面。
            await logWriter.log(level: .error, event: "issue_report_open_failed", details: nil)
            let alert = NSAlert()
            alert.messageText = "无法打开问题提交页面"
            alert.informativeText = "请检查网络连接后重试。"
            alert.alertStyle = .warning
            alert.addButton(withTitle: "好")
            alert.runModal()
            return
        }
        await logWriter.log(level: .info, event: "issue_report_opened", details: nil)
    }

    func exportDiagnosticsLog() async {
        let panel = NSSavePanel()
        panel.canCreateDirectories = true
        panel.isExtensionHidden = false
        panel.nameFieldStringValue = DiagnosticsLogExporter.fileName(for: Date())
        panel.message = "导出脱敏诊断日志，发送前请检查内容。"
        panel.prompt = "导出"

        guard panel.runModal() == .OK, let destination = panel.url else {
            diagnosticsExportMessage = "已取消导出"
            return
        }

        let providerCounts = Dictionary(grouping: store.states.values, by: { $0.configuration.providerID.rawValue })
            .mapValues(\.count)
        let metadata = DiagnosticsReportMetadata(
            version: RoutinUsageApp.currentVersion,
            operatingSystem: ProcessInfo.processInfo.operatingSystemVersionString,
            architecture: AppRuntimeInfo.architecture,
            exportedAt: Date(),
            updateStatus: IssueReporter.statusDescription(updateStatus),
            refreshMinutes: settings.refreshMinutes,
            notificationsEnabled: settings.notificationsEnabled,
            widgetSyncEnabled: widgetSnapshotSynchronizer?.isDisabledForSession == false,
            configuredCredentialCount: store.orderedKeyIDs.count,
            enabledCredentialCount: store.visibleKeyIDs.count,
            providerCounts: providerCounts
        )
        let report = await DiagnosticsReportBuilder.makeReport(
            metadata: metadata,
            diagnostics: .shared,
            logs: await logWriter.recentText(
                maxCharacters: DiagnosticsReportBuilder.maximumLogCharacters
            )
        )

        do {
            try DiagnosticsLogExporter.write(report, to: destination)
            diagnosticsExportMessage = "诊断日志已导出"
            NSWorkspace.shared.activateFileViewerSelecting([destination])
            await EnergyDiagnosticsBuffer.shared.record(name: "diagnostics_export_completed")
        } catch {
            diagnosticsExportMessage = "导出诊断日志失败"
            await EnergyDiagnosticsBuffer.shared.record(name: "diagnostics_export_failed")
            await logWriter.log(level: .error, event: "diagnostics_export_failed", details: nil)
        }
    }

    func presentUpdateCompletionNoticeIfNeeded() {
        guard let notice = updateCompletionNotice else {
            return
        }
        updateCompletionNotice = nil
        UpdateCompletionNoticeWindowController.shared.present(notice)
    }

    /// 从菜单栏当前版本入口打开应用内版本详情，不直接跳出到 GitHub。
    func presentCurrentVersionDetails() async {
        await loadReleaseHistoryIfNeeded()
        let version = releaseHistoryAppVersion
        let release: AppReleaseHistoryItem?
        if case let .loaded(releases) = releaseHistoryState {
            release = releases.first { $0.version == version }
        } else {
            release = nil
        }

        let notice = UpdateCompletionNotice(
            version: version,
            previousVersion: nil,
            notes: release?.notes ?? "",
            releaseURL: release?.releaseURL ?? RoutinUsageApp.releasesURL,
            publishedAt: release?.publishedAt
        )
        UpdateCompletionNoticeWindowController.shared.present(
            notice,
            presentation: .currentVersion
        )
    }

    /// 检测到新版本时发系统通知。同一版本只提醒一次（跨启动持久化）。
    private func notifyUpdateAvailable(_ update: AppUpdate) {
        let defaults = UserDefaults.standard
        let deduplicationKey = "lastNotifiedUpdateVersion"
        guard defaults.string(forKey: deduplicationKey) != update.version else {
            return
        }
        defaults.set(update.version, forKey: deduplicationKey)

        let notes = UpdateNotesRenderer.notificationText(notes: update.notes)
        let content = UNMutableNotificationContent()
        content.title = "MyToken 有新版本 v\(update.version)"
        content.body = notes.isEmpty ? "打开 MyToken 查看更新内容。" : notes

        let request = UNNotificationRequest(
            identifier: "update-available-\(update.version)",
            content: content,
            trigger: nil
        )
        Task {
            let center = UNUserNotificationCenter.current()
            let settings = await center.notificationSettings()
            if settings.authorizationStatus == .notDetermined {
                _ = try? await center.requestAuthorization(options: [.alert])
            }
            try? await center.add(request)
        }
    }

    func addValidatedCredential(_ input: ValidatedCredentialInput) async throws -> KeyEditorSaveResult {
        guard let provider = providerRegistry?.provider(for: input.providerID) else {
            throw UsageStoreError.invalidResponse
        }
        let validationTime = Date()
        let credential = ProviderCredential(
            providerID: input.providerID,
            kind: input.credentialKind,
            secret: input.secret,
            metadata: input.metadata
        )
        let snapshot = try await provider.validate(credential, now: validationTime)
        let configuration = try keyRepository.add(
            name: input.name,
            secret: input.secret,
            providerID: input.providerID,
            credentialKind: input.credentialKind,
            metadata: input.metadata
        )
        store.reloadConfigurations()
        await store.applyValidatedSnapshot(snapshot, for: configuration.id, validatedAt: validationTime)
        return snapshot == nil ? .savedWithoutSubscription : .saved
    }

    func updateValidatedCredential(id: UUID, input: ValidatedCredentialInput) async throws -> KeyEditorSaveResult {
        guard let provider = providerRegistry?.provider(for: input.providerID) else {
            throw UsageStoreError.invalidResponse
        }
        let validationTime = Date()
        let credential = ProviderCredential(
            credentialID: id,
            providerID: input.providerID,
            kind: input.credentialKind,
            secret: input.secret,
            metadata: input.metadata
        )
        let snapshot = try await provider.validate(credential, now: validationTime)
        _ = try keyRepository.update(
            id: id,
            name: input.name,
            secret: input.secret,
            providerID: input.providerID,
            credentialKind: input.credentialKind,
            metadata: input.metadata
        )
        await store.applyValidatedSnapshot(snapshot, for: id, validatedAt: validationTime)
        return snapshot == nil ? .savedWithoutSubscription : .saved
    }

    func setKeyEnabled(_ keyID: UUID, enabled: Bool) throws {
        try store.setKeyEnabled(keyID, enabled: enabled)
    }

    func readKey(id: UUID) -> String? {
        try? keyRepository.read(id: id)
    }

    func configurationBackupData() throws -> Data {
        let configurations = store.orderedKeyIDs.compactMap {
            store.state(for: $0)?.configuration
        }
        let backup = try ConfigurationBackupService.makeBackup(
            settings: settings,
            credentials: configurations,
            secretReader: { [store] keyID in
                store.secretForExport(for: keyID)
            }
        )
        return try ConfigurationBackupService.data(for: backup)
    }

    func importConfigurationBackup(from data: Data) throws {
        let backup = try ConfigurationBackupService.backup(from: data)
        guard !backup.credentials.isEmpty else {
            throw ConfigurationBackupError.noCredentials
        }

        let oldIDs = store.orderedKeyIDs
        for keyID in oldIDs {
            try? store.deleteKey(keyID)
        }

        try keyRepository.replaceAll(with: backup.credentials.map { credential in
            KeyRepository.CredentialImport(
                configuration: credential.configuration,
                secret: credential.secret
            )
        })
        settings.applyBackup(backup.settings)
        appearanceDidChange(to: settings.appearance)

        let requestedLoginEnabled = backup.settings.launchAtLogin
        if requestedLoginEnabled != loginItemManager.isEnabled {
            try? LoginItemSettingSynchronizer.setEnabled(
                requestedLoginEnabled,
                settings: settings,
                manager: loginItemManager
            )
        }

        store.reloadConfigurations()
        synchronizeStoreSettings()
        refreshIntervalDidChange(to: settings.refreshMinutes)
    }

    /// 应用服务器同步计划：只写入凭证与密钥，不套用服务端的任何设置；
    /// 仅维护本地凭证 ID 的展示顺序、清理已删除凭证的残留偏好，
    /// 随后重载配置并对新增/更新的已启用凭证触发一次刷新。
    func applyServerSync(_ plan: ServerSyncPlan) throws -> ServerSyncApplyResult {
        let previousIDs = Set(store.orderedKeyIDs)
        switch plan.mode {
        case .merge:
            let imports = plan.items.compactMap { item -> KeyRepository.CredentialImport? in
                guard item.action.appliesToLocalStore else { return nil }
                return KeyRepository.CredentialImport(
                    configuration: item.serverCredential.configuration,
                    secret: item.serverCredential.secret
                )
            }
            try keyRepository.applyServerSync(imports: imports)
        case .overwrite:
            let imports = plan.items.map { item in
                KeyRepository.CredentialImport(
                    configuration: item.serverCredential.configuration,
                    secret: item.serverCredential.secret
                )
            }
            try keyRepository.replaceAll(with: imports)
        }

        store.reloadConfigurations()
        let enabledIDs = Set(store.visibleKeyIDs)
        let reconciledOrder = ServerSyncDisplayOrderReconciler.reconcile(
            current: settings.displayOrder,
            plan: plan,
            enabledIDs: enabledIDs
        )
        if reconciledOrder != settings.displayOrder {
            settings.displayOrder = reconciledOrder
        }
        let removedIDs = previousIDs.subtracting(store.orderedKeyIDs)
        for removedID in removedIDs where settings.storedUsagePreferences(for: removedID) != nil {
            settings.removeUsagePreferences(for: removedID)
        }
        synchronizeStoreSettings()

        let refreshIDs = plan.items.compactMap { item -> UUID? in
            guard item.action.appliesToLocalStore, item.serverCredential.isEnabled else {
                return nil
            }
            return item.serverCredential.id
        }
        if !refreshIDs.isEmpty {
            let store = store
            Task { @MainActor in
                for keyID in refreshIDs {
                    await store.refresh(keyID: keyID)
                }
            }
        }

        return ServerSyncApplyResult(
            added: plan.finalCounts.added,
            updated: plan.finalCounts.updated,
            skipped: plan.finalCounts.skippedConflict + plan.finalCounts.skippedDuplicate,
            removed: plan.mode == .overwrite ? plan.localOnly.count : 0
        )
    }

    func refreshCredential(_ keyID: UUID) async {
        await store.refresh(keyID: keyID)
    }

    @discardableResult
    func openCredentialDeepLink(_ url: URL) -> Bool {
        if url.scheme?.lowercased() == "mytoken", url.host?.lowercased() == "open" {
            StatusBarController.shared?.presentSettings()
            return true
        }
        guard
            let request = Self.credentialDeepLink(from: url),
            store.state(for: request.credentialID) != nil
        else {
            return false
        }
        pendingSettingsCredentialID = request.credentialID
        StatusBarController.shared?.presentCredential(request.credentialID)
        if request.refreshes {
            Task { [weak self] in
                await self?.store.refresh(keyID: request.credentialID)
            }
        }
        return true
    }

    func consumePendingSettingsCredentialID(_ keyID: UUID) {
        guard pendingSettingsCredentialID == keyID else { return }
        pendingSettingsCredentialID = nil
    }

    /// 通知默认点击：打开设置并定位凭证；不写入确认状态。
    func presentCredentialFromNotification(_ keyID: UUID?) {
        guard let keyID else {
            guard notificationPresentationDependencies.hasStatusBarController() else {
                pendingNotificationPresentation = .settings
                return
            }
            pendingNotificationPresentation = nil
            notificationPresentationDependencies.presentSettings()
            return
        }
        guard notificationPresentationDependencies.hasStatusBarController() else {
            // 冷启动时通知响应可能早于状态栏控制器安装，暂存路由待安装后补发。
            pendingNotificationPresentation = .credential(keyID)
            pendingSettingsCredentialID = keyID
            return
        }
        pendingNotificationPresentation = nil
        guard store.state(for: keyID) != nil else {
            notificationPresentationDependencies.presentSettings()
            return
        }
        pendingSettingsCredentialID = keyID
        notificationPresentationDependencies.presentCredential(keyID)
    }

    /// 状态栏控制器安装完成后补发冷启动期间暂存的通知点击路由。
    func presentPendingNotificationPresentationIfNeeded() {
        guard pendingNotificationPresentation != nil,
              notificationPresentationDependencies.hasStatusBarController()
        else {
            return
        }
        let pending = pendingNotificationPresentation
        pendingNotificationPresentation = nil
        switch pending {
        case let .credential(keyID):
            presentCredentialFromNotification(keyID)
        case .settings:
            presentCredentialFromNotification(nil)
        case nil:
            break
        }
    }

    /// 请求设置窗口切到「帮助与更新」并高亮「匿名使用统计」开关。
    @discardableResult
    func requestAnalyticsSettingHighlight() -> UUID {
        let token = UUID()
        pendingAnalyticsSettingHighlightToken = token
        return token
    }

    /// 设置窗口接住路由后消费一次性 token，避免之后再次进入帮助页重复高亮。
    func consumeAnalyticsSettingHighlight(_ token: UUID) {
        guard pendingAnalyticsSettingHighlightToken == token else { return }
        pendingAnalyticsSettingHighlightToken = nil
    }

    static func credentialDeepLink(from url: URL) -> (credentialID: UUID, refreshes: Bool)? {
        guard
            url.scheme?.lowercased() == "mytoken",
            url.host?.lowercased() == "credential"
        else {
            return nil
        }
        let rawID = url.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let credentialID = UUID(uuidString: rawID) else {
            return nil
        }
        let refreshes = URLComponents(url: url, resolvingAgainstBaseURL: false)?
            .queryItems?
            .first { $0.name == "refresh" }?
            .value == "1"
        return (credentialID, refreshes)
    }

    func retryCredential(_ keyID: UUID) async {
        await store.refresh(keyID: keyID)
    }

    /// 弹窗首页拖拽排序：沿用 CredentialOrderingController 写回，只重排 popoverCredentialIDs。
    func movePopoverCredential(id: UUID, toIndex: Int) {
        let controller = popoverOrderingController ?? makePopoverOrderingController()
        controller.moving(.popover, id: id, toIndex: toIndex)
    }

    private func makePopoverOrderingController() -> CredentialOrderingController {
        let controller = CredentialOrderingController(
            settings: settings,
            addCredential: { [weak self] input in
                guard let self else { throw CancellationError() }
                let previousIDs = Set(self.store.orderedKeyIDs)
                let saveResult = try await self.addValidatedCredential(input)
                let addedID = self.store.orderedKeyIDs.first { !previousIDs.contains($0) }
                return CredentialAddOutcome(
                    saveResult: saveResult,
                    addedCredentialID: addedID
                )
            },
            setKeyEnabled: { [weak self] id, enabled in
                guard let self else { return }
                try self.setKeyEnabled(id, enabled: enabled)
            },
            delete: { [weak self] id in
                guard let self else { return }
                try self.deleteKey(id)
            }
        )
        popoverOrderingController = controller
        return controller
    }

    func deleteKey(_ keyID: UUID) throws {
        do {
            try store.deleteKey(keyID)
        }
    }

    func stop() {
        guard isStarted else {
            return
        }
        isStarted = false
        terminationObservation = nil
        notificationAuthorizationTask?.cancel()
        notificationAuthorizationTask = nil
        refreshScheduler.stop()
        updateCheckScheduler.stop()
        releaseHistoryTask?.cancel()
        releaseHistoryTask = nil
        cancelActiveUpdateCheck()
        cancelAutoDownloadTask()
        usageAnalyticsReporter.stop()
    }

    deinit {
        updateCheckTask?.cancel()
        releaseHistoryTask?.cancel()
        autoDownloadTask?.cancel()
    }
}

private extension AppEnvironment {
    enum UpdateCheckOutcome {
        case success(AppUpdate?)
        case cancelled
        case failed(String)
    }

    @discardableResult
    func beginUpdateCheckIfNeeded(
        requiresStarted: Bool,
        source: UpdateCheckSource = .automatic
    ) -> Task<Void, Never>? {
        guard !requiresStarted || isStarted else { return nil }
        if let updateCheckTask {
            return updateCheckTask
        }
        guard updateStatus != .checking,
              !isDownloadingUpdate,
              !isInstallingStagedUpdate else { return nil }

        let previousStatus = updateStatus
        updateCheckGeneration &+= 1
        let generation = updateCheckGeneration
        updateStatusBeforeChecking = previousStatus
        updateStatus = .checking
        let updateService = updateService
        let logWriter = logWriter
        let task = Task { [weak self] in
            let outcome: UpdateCheckOutcome
            do {
                outcome = .success(try await updateService.checkForUpdate())
            } catch is CancellationError {
                await logWriter.log(level: .warning, event: "update_check_cancelled", details: nil)
                outcome = .cancelled
            } catch let error as UpdateServiceError {
                await logWriter.log(
                    level: .error,
                    event: "update_check_failed",
                    details: String(describing: error)
                )
                outcome = .failed(Self.updateErrorDescription(error))
            } catch {
                await logWriter.log(
                    level: .error,
                    event: "update_check_failed",
                    details: String(describing: error)
                )
                outcome = .failed("检查更新失败：\(GitHubUpdateService.errorReason(for: error))")
            }
            guard let self else { return }
            await self.finishUpdateCheck(
                outcome,
                generation: generation,
                requiresStarted: requiresStarted,
                source: source
            )
        }
        updateCheckTask = task
        return task
    }

    private func finishUpdateCheck(
        _ outcome: UpdateCheckOutcome,
        generation: Int,
        requiresStarted: Bool,
        source: UpdateCheckSource
    ) async {
        guard generation == updateCheckGeneration else { return }
        updateCheckTask = nil
        let previousStatus = updateStatusBeforeChecking ?? .idle
        updateStatusBeforeChecking = nil
        guard !requiresStarted || isStarted else { return }
        guard !Task.isCancelled else { return }

        switch outcome {
        case let .success(update):
            await applyUpdateCheckSuccess(update)
        case .cancelled:
            updateStatus = previousStatus
        case let .failed(message):
            switch previousStatus {
            case .available, .readyToInstall:
                // 保留已有可安装或已下载待重启的更新，后台失败不覆盖。
                updateStatus = previousStatus
            default:
                if source == .user {
                    // 手动检测失败才提示，并保留具体原因。
                    updateStatus = .failed(message)
                } else {
                    // 自动检测失败保持静默：沿用上一次状态，避免启动/周期检查弹红字。
                    updateStatus = previousStatus
                }
            }
        }
    }

    private func applyUpdateCheckSuccess(_ update: AppUpdate?) async {
        guard let update else {
            stagedUpdate = nil
            await stagingStore.clear()
            updateStatus = .idle
            return
        }
        if let staged = await stagingStore.loadStagedUpdate(for: update) {
            stagedUpdate = staged
            updateStatus = .readyToInstall(staged.update)
            notifyUpdateAvailable(update)
            return
        }
        stagedUpdate = nil
        await stagingStore.clear()
        notifyUpdateAvailable(update)
        if autoUpdateEnabled {
            startAutoDownload(for: update)
        } else {
            updateStatus = .available(update)
        }
    }

    func cancelActiveUpdateCheck() {
        updateCheckGeneration &+= 1
        updateCheckTask?.cancel()
        updateCheckTask = nil
        if updateStatus == .checking {
            updateStatus = updateStatusBeforeChecking ?? .idle
        }
        updateStatusBeforeChecking = nil
    }

    var isDownloadingUpdate: Bool {
        switch updateStatus {
        case .downloading, .autoDownloading:
            return true
        default:
            return false
        }
    }

    func setUpdateDownloadProgress(_ progress: Double?) {
        guard case .downloading = updateStatus else {
            return
        }
        updateStatus = .downloading(progress: progress.map { min(max($0, 0), 1) })
    }

    func startAutoDownload(for update: AppUpdate) {
        guard autoUpdateEnabled, !isInstallingStagedUpdate else {
            updateStatus = .available(update)
            return
        }
        autoDownloadGeneration &+= 1
        let generation = autoDownloadGeneration
        autoDownloadTask?.cancel()
        updateStatus = .autoDownloading(update, progress: nil)
        let task = Task { [weak self] in
            guard let self else { return }
            await self.runAutoDownload(update: update, generation: generation)
        }
        autoDownloadTask = task
    }

    private func runAutoDownload(update: AppUpdate, generation: Int) async {
        let updateService = updateService
        let stagingStore = stagingStore
        let logWriter = logWriter
        let token = UUID().uuidString
        var downloadedURL: URL?

        do {
            try Task.checkCancellation()
            guard isCurrentAutoDownload(generation: generation, version: update.version) else {
                return
            }
            let url = try await updateService.download(update) { [weak self] progress in
                await self?.setAutoDownloadProgress(
                    progress,
                    updateVersion: update.version,
                    generation: generation
                )
            }
            downloadedURL = url
            guard isCurrentAutoDownload(generation: generation, version: update.version) else {
                try? FileManager.default.removeItem(at: url)
                return
            }
            let staged = try await stagingStore.stage(
                downloadedURL: url,
                update: update,
                token: token
            )
            downloadedURL = nil
            guard isCurrentAutoDownload(generation: generation, version: update.version) else {
                await stagingStore.discard(token: token)
                return
            }
            stagedUpdate = staged
            updateStatus = .readyToInstall(update)
            autoDownloadTask = nil
            await logWriter.log(
                level: .info,
                event: "update_auto_download_succeeded",
                details: "version=\(update.version)"
            )
        } catch is CancellationError {
            if let downloadedURL {
                try? FileManager.default.removeItem(at: downloadedURL)
            }
            await stagingStore.discard(token: token)
            guard generation == autoDownloadGeneration else { return }
            autoDownloadTask = nil
            stagedUpdate = nil
            updateStatus = .available(update)
            await logWriter.log(
                level: .warning,
                event: "update_auto_download_cancelled",
                details: "version=\(update.version)"
            )
        } catch {
            if let downloadedURL {
                try? FileManager.default.removeItem(at: downloadedURL)
            }
            await stagingStore.discard(token: token)
            guard generation == autoDownloadGeneration else { return }
            autoDownloadTask = nil
            stagedUpdate = nil
            updateStatus = .available(update)
            await logWriter.log(
                level: .warning,
                event: "update_auto_download_failed",
                details: "version=\(update.version) error=\(GitHubUpdateService.reasonDescription(error))"
            )
        }
    }

    private func isCurrentAutoDownload(generation: Int, version: String) -> Bool {
        guard generation == autoDownloadGeneration, autoUpdateEnabled else {
            return false
        }
        guard let state = updateStatus.autoDownloadingState else {
            return false
        }
        return state.update.version == version
    }

    private func setAutoDownloadProgress(
        _ progress: Double?,
        updateVersion: String,
        generation: Int
    ) {
        guard generation == autoDownloadGeneration, autoUpdateEnabled else {
            return
        }
        guard case let .autoDownloading(update, _) = updateStatus,
              update.version == updateVersion else {
            return
        }
        updateStatus = .autoDownloading(
            update,
            progress: progress.map { min(max($0, 0), 1) }
        )
    }

    func cancelAutoDownload(restoring update: AppUpdate) {
        autoDownloadGeneration &+= 1
        autoDownloadTask?.cancel()
        autoDownloadTask = nil
        stagedUpdate = nil
        updateStatus = .available(update)
        let logWriter = logWriter
        Task {
            await logWriter.log(
                level: .info,
                event: "update_auto_download_cancelled",
                details: "version=\(update.version) reason=disabled"
            )
        }
    }

    func cancelAutoDownloadTask() {
        autoDownloadGeneration &+= 1
        autoDownloadTask?.cancel()
        autoDownloadTask = nil
    }

    func synchronizeStoreSettings() {
        store.updateSettings(
            refreshMinutes: settings.refreshMinutes,
            notificationsEnabled: settings.notificationsEnabled
        )
    }

    func observeApplicationTermination() {
        guard terminationObservation == nil else {
            return
        }
        terminationObservation = ApplicationTerminationObservation(
            notificationCenter: applicationNotificationCenter
        ) { [weak self] in
            Task { @MainActor [weak self] in
                self?.stop()
            }
        }
    }

    static func updateErrorDescription(_ error: UpdateServiceError) -> String {
        switch error {
        case let .unavailable(reason):
            return "检查更新失败：\(reason)"
        case let .invalidResponse(reason):
            return "更新信息无效：\(reason)。请前往 GitHub 手动下载"
        case let .downloadFailed(reason):
            return "下载更新失败：\(reason)"
        case let .verificationFailed(reason):
            return "更新包完整性校验失败：\(reason)。已取消安装，请前往 GitHub 手动下载"
        case let .installFailed(message):
            return "安装更新失败：\(message)。请从 GitHub 手动安装"
        }
    }
}

private enum PendingNotificationPresentation {
    case credential(UUID)
    case settings
}

/// 把非主线程的通知响应切回主线程并交给已创建好的 AppEnvironment。
private final class NotificationEventBridge: @unchecked Sendable {
    private let lock = NSLock()
    private var openHandler: (@MainActor @Sendable (UUID?) -> Void)?

    func setOpenHandler(_ handler: (@MainActor @Sendable (UUID?) -> Void)?) {
        lock.lock()
        defer { lock.unlock() }
        openHandler = handler
    }

    func open(_ keyID: UUID?) async {
        guard let handler = currentOpenHandler() else { return }
        await MainActor.run {
            handler(keyID)
        }
    }

    private func currentOpenHandler() -> (@MainActor @Sendable (UUID?) -> Void)? {
        lock.lock()
        defer { lock.unlock() }
        return openHandler
    }
}

private final class ApplicationTerminationObservation: @unchecked Sendable {
    private let notificationCenter: NotificationCenter
    private var token: NSObjectProtocol?

    init(
        notificationCenter: NotificationCenter,
        action: @escaping @Sendable () -> Void
    ) {
        self.notificationCenter = notificationCenter
        token = notificationCenter.addObserver(
            forName: NSApplication.willTerminateNotification,
            object: nil,
            queue: nil
        ) { _ in
            action()
        }
    }

    deinit {
        if let token {
            notificationCenter.removeObserver(token)
        }
    }
}
