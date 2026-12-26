import AppKit
import Observation
import QuartzCore
import SwiftUI

/// 菜单栏图标首帧渲染门控。
/// 冷启动时字体与外观服务可能尚未就绪，带延迟绘制回调的 NSImage 不能在应用
/// 激活完成前挂到状态栏按钮上；激活通知或兜底超时后再补绘首帧，避免空白图标。
struct MenuBarFirstFrameGate: Equatable {
    enum Phase: Equatable {
        case waitingForActivation
        case ready
    }

    enum Event: Equatable {
        case updateRequested(isApplicationActive: Bool)
        case applicationDidBecomeActive
        case fallbackTimeoutFired
    }

    enum Effect: Equatable {
        case deferRender
        case scheduleFallback
        case cancelFallback
        case renderNow
    }

    private(set) var phase: Phase = .waitingForActivation
    private var hasScheduledFallback = false

    var allowsRendering: Bool { phase == .ready }

    mutating func handle(_ event: Event) -> [Effect] {
        switch event {
        case let .updateRequested(isApplicationActive):
            if phase == .waitingForActivation {
                guard isApplicationActive else {
                    var effects: [Effect] = [.deferRender]
                    if !hasScheduledFallback {
                        hasScheduledFallback = true
                        effects.append(.scheduleFallback)
                    }
                    return effects
                }
                return activate()
            }
            return [.renderNow]
        case .applicationDidBecomeActive:
            if phase == .waitingForActivation {
                return activate()
            }
            return [.renderNow]
        case .fallbackTimeoutFired:
            guard phase == .waitingForActivation else { return [] }
            return activate()
        }
    }

    private mutating func activate() -> [Effect] {
        phase = .ready
        return hasScheduledFallback
            ? [.cancelFallback, .renderNow]
            : [.renderNow]
    }
}

@MainActor
final class StatusBarController: NSObject, NSPopoverDelegate {
    static weak var shared: StatusBarController?

    private let environment: AppEnvironment
    private var statusItem: NSStatusItem?
    private let popover = NSPopover()
    private var settingsWindow: NSWindow?
    private let globalShortcutManager = GlobalShortcutManager()
    private var appliedGlobalShortcut: (enabled: Bool, shortcut: GlobalShortcut?)?
    private var refreshMinutes: Int
    private var notificationsEnabled: Bool
    private var currentAppearance: AppAppearance = .system
    private var isPopoverClosing = false
    private var lastIndicatorStyles: [MenuBarIndicatorStyle] = []
    private var popoverWindowResignObserver: NSObjectProtocol?
    private var applicationDidBecomeActiveObserver: NSObjectProtocol?
    private var firstFrameGate = MenuBarFirstFrameGate()
    private var firstFrameFallbackTask: Task<Void, Never>?

    init(environment: AppEnvironment) {
        self.environment = environment
        refreshMinutes = environment.settings.refreshMinutes
        notificationsEnabled = environment.settings.notificationsEnabled
        super.init()
        Self.shared = self
    }

    func presentCredential(_ keyID: UUID) {
        openSettingsWindow()
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            NotificationCenter.default.post(
                name: .myTokenPresentCredential,
                object: self,
                userInfo: ["credentialID": keyID]
            )
        }
    }

    func presentSettings() {
        openSettingsWindow()
    }

    /// 从匿名统计引导弹窗跳转到设置页，并把「匿名使用统计」开关滚动高亮出来。
    func presentAnalyticsSetting() {
        environment.requestAnalyticsSettingHighlight()
        openSettingsWindow()
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            NotificationCenter.default.post(
                name: .myTokenRevealAnalyticsSetting,
                object: self
            )
        }
    }

    func start() {
        guard statusItem == nil else { return }
        environment.appearanceDidChange(to: environment.settings.appearance)
        registerStatusItem()
        synchronizeGlobalShortcut()
        observeEnvironment()
        applicationDidBecomeActiveObserver = NotificationCenter.default.addObserver(
            forName: NSApplication.didBecomeActiveNotification,
            object: NSApp,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.handleApplicationDidBecomeActive()
            }
        }

        Task { @MainActor [weak self] in
            guard let self else { return }
            // 应用升级后旧进程可能暂时占用旧状态项位置，下一轮主循环再确认一次。
            try? await Task.sleep(for: .milliseconds(500))
            self.restoreStatusItemIfNeeded()
            await self.environment.start()
            self.environment.presentUpdateCompletionNoticeIfNeeded()
        }
    }

    private func registerStatusItem() {
        statusItem = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        logStatusItem("创建")
        configurePopover()
        configureStatusButton()
        updateStatusButton()
    }

    private func handleApplicationDidBecomeActive() {
        let effects = firstFrameGate.handle(.applicationDidBecomeActive)
        if effects.contains(.cancelFallback) {
            cancelFirstFrameFallback()
        }
        restoreStatusItemIfNeeded()
    }

    private func restoreStatusItemIfNeeded() {
        guard let statusItem else {
            logStatusItem("恢复时为空")
            registerStatusItem()
            return
        }
        logStatusItem("恢复前")
        guard let window = statusItem.button?.window, isUsableStatusItemWindow(window) else {
            NSStatusBar.system.removeStatusItem(statusItem)
            self.statusItem = nil
            registerStatusItem()
            return
        }
        statusItem.isVisible = true
        updateStatusButton()
    }

    private func isUsableStatusItemWindow(_ window: NSWindow) -> Bool {
        guard window.isVisible, window.frame.width > 0, window.frame.height > 0 else {
            return false
        }
        return NSScreen.screens.contains { screen in
            screen.frame.intersects(window.frame)
        }
    }

    private func logStatusItem(_ stage: String) {
        let button = statusItem?.button
        let title = button?.title ?? ""
        let window = button?.window
        let message = "[MyToken 状态栏] \(stage) item=\(statusItem != nil) button=\(button != nil) window=\(window != nil) windowVisible=\(window?.isVisible ?? false) frame=\(window?.frame ?? .zero) buttonFrame=\(button?.frame ?? .zero) visible=\(statusItem?.isVisible ?? false) length=\(statusItem?.length ?? -1) title=\(title) image=\(button?.image != nil) policy=\(NSApp.activationPolicy().rawValue)\n"
        FileHandle.standardError.write(Data(message.utf8))
    }

    private func configurePopover() {
        popover.delegate = self
        popover.behavior = .transient
        appearanceDidChange(to: currentAppearance)
    }

    /// 弹窗和设置窗口显式跟随应用外观；状态栏图标仍交由系统菜单栏决定。
    func appearanceDidChange(to appearance: AppAppearance) {
        currentAppearance = appearance
        if let name = appearance.nsAppearanceName {
            let resolved = NSAppearance(named: name)
            popover.appearance = resolved
            settingsWindow?.appearance = resolved
        } else {
            popover.appearance = nil
            settingsWindow?.appearance = nil
        }
    }

    /// SwiftUI 弹窗内容只在首次打开时创建；关闭后释放，避免隐藏 TimelineView 持续唤醒。
    private func ensurePopoverContent() {
        guard popover.contentViewController == nil else {
            return
        }
        appearanceDidChange(to: environment.settings.appearance)
        let hostingController = NSHostingController(
            rootView: StatusPopoverContent(
                environment: environment,
                openSettings: { [weak self] in
                    self?.openSettingsWindow()
                },
                openAnalyticsSettings: { [weak self] in
                    self?.presentAnalyticsSetting()
                },
                showVersionDetails: { [weak self] in
                    guard let self else { return }
                    self.closePopover()
                    Task { await self.environment.presentCurrentVersionDetails() }
                }
            )
        )
        // 让窗口尺寸始终跟随 SwiftUI 内容的理想高度，
        // 避免后台数据变化后重新打开时窗口尺寸过期（内容居中、上下留白）。
        hostingController.sizingOptions = [.preferredContentSize]
        popover.contentViewController = hostingController
    }

    private func releasePopoverContent() {
        popover.contentViewController = nil
    }

    private func closePopover() {
        guard popover.isShown else { return }
        Task {
            await EnergyDiagnosticsBuffer.shared.record(name: "popover_closed")
        }
        isPopoverClosing = true
        popover.performClose(nil)
    }

    /// 关闭动画结束前保留内容，避免残留一个只有系统箭头的空白弹层。
    func popoverDidClose(_ notification: Notification) {
        isPopoverClosing = false
        releasePopoverContent()
    }

    private func configureStatusButton() {
        guard let statusItem, let button = statusItem.button else {
            return
        }
        statusItem.isVisible = true
        statusItem.length = 24
        button.target = self
        button.action = #selector(handleStatusButtonClick(_:))
        button.sendAction(on: [.leftMouseUp, .rightMouseUp])
        button.imagePosition = .imageRight
        button.imageScaling = .scaleProportionallyDown
    }

    private func observeEnvironment() {
        withObservationTracking {
            _ = environment.settings.menuBarStyle
            _ = environment.settings.menuBarHidesUnits
            _ = environment.settings.refreshMinutes
            _ = environment.settings.notificationsEnabled
            _ = environment.settings.globalShortcutEnabled
            _ = environment.settings.globalShortcut
            _ = environment.settings.displayOrder
            for id in environment.store.orderedKeyIDs {
                _ = environment.settings.usagePreferences(for: id)
            }
            _ = environment.store.states
            _ = environment.updateStatus
        } onChange: { [weak self] in
            Task { @MainActor [weak self] in
                self?.synchronizeEnvironmentChanges()
                self?.observeEnvironment()
            }
        }
    }

    private func synchronizeEnvironmentChanges() {
        let settings = environment.settings
        if refreshMinutes != settings.refreshMinutes {
            refreshMinutes = settings.refreshMinutes
            environment.refreshIntervalDidChange(to: refreshMinutes)
        }
        if notificationsEnabled != settings.notificationsEnabled {
            notificationsEnabled = settings.notificationsEnabled
            Task { await environment.notificationsDidChange(enabled: notificationsEnabled) }
        }
        synchronizeGlobalShortcut()
        updateStatusButton()
    }

    /// 设置变化时只在开关或键位真正变化时重新注册，避免无谓的系统调用。
    private func synchronizeGlobalShortcut() {
        let state = (
            enabled: environment.settings.globalShortcutEnabled,
            shortcut: environment.settings.globalShortcut
        )
        guard appliedGlobalShortcut?.enabled != state.enabled
                || appliedGlobalShortcut?.shortcut != state.shortcut else {
            return
        }
        appliedGlobalShortcut = state
        applyGlobalShortcut(enabled: state.enabled, shortcut: state.shortcut)
    }

    private func applyGlobalShortcut(enabled: Bool, shortcut: GlobalShortcut?) {
        guard enabled, let shortcut else {
            globalShortcutManager.unregister()
            environment.globalShortcutRegistrationError = nil
            return
        }

        let registered = globalShortcutManager.register(shortcut) { [weak self] in
            Task { @MainActor [weak self] in
                self?.activatePopover()
            }
        }
        environment.globalShortcutRegistrationError = registered
            ? nil
            : "快捷键 \(shortcut.displayString) 注册失败，可能已被其他应用占用，请换一个组合键。"
    }

    /// 全局快捷键触发：切换菜单栏弹窗。
    /// 弹窗已显示时按快捷键收起；未显示时把应用带到前台并展示弹窗。
    /// 即使设置窗口正开着也直接操作菜单栏弹窗，不会跳转到设置窗口。
    func activatePopover() {
        guard let button = statusItem?.button else { return }
        if popover.isShown {
            closePopover()
            return
        }
        togglePopover(from: button)
    }

    private func updateStatusButton() {
        applyFirstFrameEffects(
            firstFrameGate.handle(.updateRequested(isApplicationActive: NSApp.isActive))
        )
    }

    private func applyFirstFrameEffects(_ effects: [MenuBarFirstFrameGate.Effect]) {
        for effect in effects {
            switch effect {
            case .deferRender:
                // 激活完成前不把延迟绘制回调挂到状态栏按钮上。
                break
            case .scheduleFallback:
                scheduleFirstFrameFallback()
            case .cancelFallback:
                cancelFirstFrameFallback()
            case .renderNow:
                cancelFirstFrameFallback()
                renderStatusButton()
            }
        }
    }

    private func scheduleFirstFrameFallback() {
        guard firstFrameFallbackTask == nil else { return }
        firstFrameFallbackTask = Task { @MainActor [weak self] in
            // 登录启动等未收到激活通知的场景，兜底放行首帧，避免状态栏长期空白。
            try? await Task.sleep(for: .milliseconds(1000))
            guard !Task.isCancelled, let self else { return }
            self.firstFrameFallbackTask = nil
            self.applyFirstFrameEffects(
                self.firstFrameGate.handle(.fallbackTimeoutFired)
            )
        }
    }

    private func cancelFirstFrameFallback() {
        firstFrameFallbackTask?.cancel()
        firstFrameFallbackTask = nil
    }

    private func renderStatusButton() {
        guard let statusItem, let button = statusItem.button else {
            return
        }
        let enabledIDs = Set(environment.store.visibleKeyIDs)
        let visibility = environment.settings.displayOrder.visible(enabledIDs: enabledIDs)
        let selectedIndicators = visibility.menuBarIDs.compactMap { id -> MenuBarIndicatorModel? in
            guard let state = environment.store.state(for: id) else { return nil }
            let descriptor = ProviderRegistry.descriptor(for: state.configuration.providerID)
            let preferences = environment.settings.usagePreferences(for: id)
            let capabilities = environment.providerRegistry?.metricCapabilities(for: state.configuration) ?? []
            let resolution = MenuBarMetricResolver.resolve(
                selectedMetricID: preferences.menuBarMetricID,
                metrics: state.snapshot?.normalizedMetrics ?? [],
                capabilities: capabilities
            )
            return MenuBarIndicatorModel.make(
                state: state,
                descriptor: descriptor,
                metric: resolution.metric,
                style: preferences.menuBarStyle,
                hidesUnits: environment.settings.menuBarHidesUnits
            )
        }
        if !selectedIndicators.isEmpty {
            let displayedIndicators = Array(
                selectedIndicators.prefix(MenuBarMultiUsageIcon.maximumCount)
            )
            let indicatorStyles = displayedIndicators.map(\.style)
            let shouldAnimateStyleChange = !lastIndicatorStyles.isEmpty
                && indicatorStyles != lastIndicatorStyles
            lastIndicatorStyles = indicatorStyles
            let imageWidth = MenuBarMultiUsageIcon.imageWidth(for: displayedIndicators)
            statusItem.length = imageWidth + 8
            if shouldAnimateStyleChange {
                beginIndicatorStyleTransition(on: button)
            }
            button.title = ""
            button.image = MenuBarMultiUsageIcon.image(indicators: selectedIndicators)
            button.imagePosition = .imageOnly
            button.imageScaling = .scaleProportionallyDown
            let hoverSummary = MenuBarIndicatorModel.hoverSummary(for: selectedIndicators)
            button.setAccessibilityLabel(hoverSummary)
            button.toolTip = hoverSummary
            return
        }
        lastIndicatorStyles = []
        let state: KeyUsageState? = nil
        let text = "尚未配置 Key"
        statusItem.length = 24
        button.title = ""
        button.image = MenuBarMonoBrandLogo.image()
        button.imagePosition = .imageOnly
        button.imageScaling = .scaleProportionallyDown
        button.setAccessibilityLabel(text)
        button.toolTip = helpText(for: state)
    }

    /// 样式切换时做一次克制的淡入，避免菜单栏数字突然出现。
    private func beginIndicatorStyleTransition(on button: NSStatusBarButton) {
        guard !NSWorkspace.shared.accessibilityDisplayShouldReduceMotion else {
            return
        }
        button.wantsLayer = true
        guard let layer = button.layer else {
            return
        }
        let transition = CATransition()
        transition.type = .fade
        transition.duration = 0.18
        transition.timingFunction = CAMediaTimingFunction(name: .easeOut)
        layer.add(transition, forKey: "menuBarIndicatorStyleTransition")
    }

    private func helpText(for state: KeyUsageState?) -> String {
        guard let state else {
            return "尚未配置 Key"
        }
        var parts = [state.configuration.displayName]
        if let lastSuccessAt = state.lastSuccessAt {
            parts.append("最后更新 \(lastSuccessAt.formatted(date: .omitted, time: .shortened))")
        } else {
            parts.append("尚未更新")
        }
        if state.isRefreshing || state.isStale || state.error != nil {
            parts.append(UsageFormatter.statusText(state: state))
        }
        return parts.joined(separator: " · ")
    }

    @objc private func handleStatusButtonClick(_ sender: NSStatusBarButton) {
        if NSApp.currentEvent?.type == .rightMouseUp {
            showContextMenu(from: sender)
        } else {
            togglePopover(from: sender)
        }
    }

    private func togglePopover(from button: NSStatusBarButton) {
        if popover.isShown {
            closePopover()
            return
        }
        guard !isPopoverClosing else { return }
        guard !environment.store.orderedKeyIDs.isEmpty else {
            // 空配置不能在 NSPopover 中嵌套引导 sheet，否则会形成双层窗口并阻塞 key 状态。
            openSettingsWindow()
            return
        }
        ensurePopoverContent()
        let contentSize = popoverContentSize(for: button)
        popover.contentSize = contentSize
        // accessory 应用默认 inactive：首次点击 Menu 会被系统吞掉用于激活，
        // 导致供应商下拉需要点两次。展示弹窗前手动激活即可一次生效。
        NSApp.activate(ignoringOtherApps: true)
        Task {
            await EnergyDiagnosticsBuffer.shared.record(name: "popover_opened")
        }
        popover.show(relativeTo: button.bounds, of: button, preferredEdge: .minY)
        configurePopoverWindow(contentSize: contentSize, anchoredTo: button)
    }

    private func configurePopoverWindow(contentSize: NSSize, anchoredTo button: NSStatusBarButton) {
        guard let window = popover.contentViewController?.view.window else {
            return
        }
        window.level = .statusBar
        window.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        window.makeKeyAndOrderFront(nil)
        window.invalidateShadow()

        // 打开瞬间 SwiftUI 可能还没用最新数据完成布局，fittingSize 会过期。
        // 通过 NSPopover 的公开 contentSize 接口校准，让系统自行维护箭头和定位。
        DispatchQueue.main.async { [weak self] in
            guard let self, self.popover.isShown else { return }
            let refreshedSize = self.popoverContentSize(for: button)
            guard self.popover.contentSize != refreshedSize else { return }
            self.popover.contentSize = refreshedSize
            window.invalidateShadow()
            window.makeKeyAndOrderFront(nil)
        }

        if let popoverWindowResignObserver {
            NotificationCenter.default.removeObserver(popoverWindowResignObserver)
        }
        popoverWindowResignObserver = NotificationCenter.default.addObserver(
            forName: NSWindow.didResignKeyNotification,
            object: window,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.closePopover()
            }
        }
    }

    private func popoverContentSize(for button: NSStatusBarButton) -> NSSize {
        let screenHeight = button.window?.screen?.visibleFrame.height
            ?? NSScreen.main?.visibleFrame.height
            ?? 800
        let maximumHeight = screenHeight * 0.9
        let idealSize = popover.contentViewController?.view.fittingSize
            ?? NSSize(width: 440, height: 0)

        return NSSize(
            width: idealSize.width == 0 ? 440 : idealSize.width,
            height: min(max(idealSize.height, 1), maximumHeight)
        )
    }

    private func showContextMenu(from button: NSStatusBarButton) {
        guard let statusItem else { return }
        closePopover()
        let menu = NSMenu()
        menu.autoenablesItems = false
        menu.presentationStyle = .regular

        let settingsItem = NSMenuItem(
            title: "设置",
            action: #selector(openSettingsWindow),
            keyEquivalent: ","
        )
        settingsItem.target = self
        menu.addItem(settingsItem)
        menu.addItem(.separator())

        let checkForUpdatesItem = NSMenuItem(
            title: "检查更新",
            action: #selector(checkForUpdates),
            keyEquivalent: ""
        )
        checkForUpdatesItem.target = self
        checkForUpdatesItem.isEnabled = environment.updateStatus != .checking
            && !isDownloadingUpdate
            && !environment.isInstallingStagedUpdate
        menu.addItem(checkForUpdatesItem)
        menu.addItem(.separator())

        let exportDiagnosticsItem = NSMenuItem(
            title: "导出诊断日志",
            action: #selector(exportDiagnosticsLog),
            keyEquivalent: ""
        )
        exportDiagnosticsItem.target = self
        menu.addItem(exportDiagnosticsItem)

        let issueItem = NSMenuItem(
            title: "提交问题",
            action: #selector(submitIssueReport),
            keyEquivalent: ""
        )
        issueItem.target = self
        menu.addItem(issueItem)
        menu.addItem(.separator())

        let quitItem = NSMenuItem(
            title: "退出 MyToken",
            action: #selector(quitApplication),
            keyEquivalent: "q"
        )
        quitItem.target = self
        menu.addItem(quitItem)

        statusItem.menu = menu
        defer { statusItem.menu = nil }
        button.performClick(nil)
    }

    @objc private func checkForUpdates() {
        Task { await environment.checkForUpdates() }
    }

    @objc private func submitIssueReport() {
        Task { await environment.openIssueReport() }
    }

    @objc private func exportDiagnosticsLog() {
        Task { await environment.exportDiagnosticsLog() }
    }

    private var isDownloadingUpdate: Bool {
        switch environment.updateStatus {
        case .downloading, .autoDownloading:
            return true
        default:
            return false
        }
    }

    @objc private func openSettingsWindow() {
        closePopover()
        let window = settingsWindow ?? makeSettingsWindow()
        settingsWindow = window
        appearanceDidChange(to: currentAppearance)
        NSApp.setActivationPolicy(.regular)
        window.makeKeyAndOrderFront(nil)
        SettingsWindowActivationPolicy.register(window)
        NSApp.activate(ignoringOtherApps: true)
        NotificationCenter.default.post(
            name: .myTokenSettingsWindowWillShow,
            object: self
        )
    }

    private func makeSettingsWindow() -> NSWindow {
        let window = NSWindow(
            contentRect: NSRect(
                origin: .zero,
                size: WindowFramePersistence.loadSize()
            ),
            styleMask: [.titled, .closable, .miniaturizable, .resizable],
            backing: .buffered,
            defer: false
        )
        window.title = "设置"
        window.isReleasedWhenClosed = false
        window.minSize = WindowFramePersistence.minimumSize
        window.styleMask.insert(.fullSizeContentView)
        window.titleVisibility = .hidden
        window.titlebarAppearsTransparent = true
        window.titlebarSeparatorStyle = .none
        window.isMovableByWindowBackground = true
        window.backgroundColor = .clear
        let hostingController = NSHostingController(
            rootView: SettingsWindowView(environment: environment)
        )
        window.contentViewController = hostingController
        window.center()
        return window
    }

    @objc private func quitApplication() {
        NSApplication.shared.terminate(nil)
    }
}

extension Notification.Name {
    static let myTokenPresentCredential = Notification.Name("myTokenPresentCredential")
    static let myTokenSettingsWindowWillShow = Notification.Name("myTokenSettingsWindowWillShow")
    static let myTokenRevealAnalyticsSetting = Notification.Name("myTokenRevealAnalyticsSetting")
}

@MainActor
private struct StatusPopoverContent: View {
    @Bindable var environment: AppEnvironment
    let openSettings: @MainActor () -> Void
    let openAnalyticsSettings: @MainActor () -> Void
    let showVersionDetails: @MainActor () -> Void

    var body: some View {
        UsagePopoverView(
            store: environment.store,
            settings: environment.settings,
            updateStatus: environment.updateStatus,
            isInstallingUpdate: environment.isInstallingStagedUpdate,
            checkForUpdates: environment.checkForUpdates,
            installAvailableUpdate: environment.installAvailableUpdate,
            refreshCredential: environment.refreshCredential(_:),
            retryCredential: environment.retryCredential(_:),
            moveCredential: { id, targetIndex in
                environment.movePopoverCredential(id: id, toIndex: targetIndex)
            },
            openSettings: openSettings,
            openAnalyticsSettings: openAnalyticsSettings,
            showVersionDetails: showVersionDetails,
            analyticsPromptController: environment.usageAnalyticsPromptController,
            usageAnalyticsEnabled: environment.usageAnalyticsReporter.isEnabled
        )
    }
}
