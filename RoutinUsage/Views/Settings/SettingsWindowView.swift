import SwiftUI

enum SettingsSection: String, CaseIterable, Identifiable {
    case credentials
    case menuBar
    case theme
    case general
    case help
    case support

    var id: String { rawValue }

    var title: String {
        switch self {
        case .credentials: "凭证管理"
        case .menuBar: "菜单栏管理"
        case .theme: "主题"
        case .general: "通用"
        case .help: "帮助与更新"
        case .support: "支持"
        }
    }

    var symbol: String {
        switch self {
        case .credentials: "key.horizontal.fill"
        case .menuBar: "menubar.rectangle"
        case .theme: "paintpalette.fill"
        case .general: "slider.horizontal.3"
        case .help: "questionmark.circle"
        case .support: "heart"
        }
    }
}

/// 设置页一次性高亮 token 状态：只有匹配当前 token 的过期回调会清除；关闭窗口或离开帮助页时整体清空。
struct AnalyticsHighlightState: Equatable {
    private(set) var token: UUID?

    var isActive: Bool { token != nil }

    mutating func activate(token: UUID) {
        self.token = token
    }

    mutating func expire(_ token: UUID) {
        guard self.token == token else { return }
        self.token = nil
    }

    mutating func clear() {
        token = nil
    }
}

struct SettingsWindowView: View {
    @Bindable var environment: AppEnvironment
    @State private var ordering: CredentialOrderingController
    @State private var selectedSection: SettingsSection = .credentials
    @State private var analyticsHighlight = AnalyticsHighlightState()
    @State private var analyticsHighlightClearTask: Task<Void, Never>?

    init(environment: AppEnvironment) {
        self.environment = environment
        _ordering = State(initialValue: CredentialOrderingController(
            settings: environment.settings,
            addCredential: { input in
                let previousIDs = Set(environment.store.orderedKeyIDs)
                let saveResult = try await environment.addValidatedCredential(input)
                let addedID = environment.store.orderedKeyIDs.first { !previousIDs.contains($0) }
                return CredentialAddOutcome(saveResult: saveResult, addedCredentialID: addedID)
            },
            setKeyEnabled: { try environment.setKeyEnabled($0, enabled: $1) },
            delete: { try environment.deleteKey($0) }
        ))
    }

    var body: some View {
        HStack(spacing: 0) {
            SettingsSidebar(selection: $selectedSection)

            ZStack(alignment: .topTrailing) {
                SettingsDetailBackdrop()

                detail
                    .frame(
                        maxWidth: .infinity,
                        maxHeight: .infinity,
                        alignment: .topLeading
                    )
            }
        }
        .liquidGlassWindowBackground()
        .environment(\.menuBarColorRules, environment.settings.menuBarColorRules)
        .environment(\.appThemeFamily, environment.settings.appTheme)
        .environment(\.appRingStyle, environment.settings.ringStyle)
        .environment(\.appDecoration, environment.settings.headerDecoration)
        .background(WindowFramePersistence())
        .background(SettingsWindowDockIconAnchor())
        .frame(minWidth: 1120, idealWidth: 1180, minHeight: 640, idealHeight: 720)
        .onAppear {
            applyPendingAnalyticsHighlight()
        }
        .onReceive(NotificationCenter.default.publisher(for: .myTokenRevealAnalyticsSetting)) { _ in
            applyPendingAnalyticsHighlight()
        }
        .onReceive(NotificationCenter.default.publisher(for: .myTokenSettingsWindowWillClose)) { _ in
            // 设置窗口被缓存复用，关闭时主动清掉一次性高亮，重开不再重复滚动/高亮。
            clearAnalyticsHighlight()
        }
        .onChange(of: selectedSection) { _, section in
            if section != .help {
                clearAnalyticsHighlight()
            }
        }
        .onDisappear {
            clearAnalyticsHighlight()
        }
    }

    /// 接住匿名统计引导弹窗的跳转：切到帮助页并把一次性高亮 token 交给开关所在行。
    private func applyPendingAnalyticsHighlight() {
        guard let token = environment.pendingAnalyticsSettingHighlightToken else { return }
        selectedSection = .help
        analyticsHighlight.activate(token: token)
        environment.consumeAnalyticsSettingHighlight(token)
        analyticsHighlightClearTask?.cancel()
        analyticsHighlightClearTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(6))
            guard !Task.isCancelled else { return }
            analyticsHighlight.expire(token)
        }
    }

    private func clearAnalyticsHighlight() {
        analyticsHighlightClearTask?.cancel()
        analyticsHighlightClearTask = nil
        analyticsHighlight.clear()
    }

    @ViewBuilder
    private var detail: some View {
        switch selectedSection {
        case .credentials:
            CredentialManagementView(environment: environment, ordering: ordering)
        case .menuBar:
            MenuBarManagementView(
                environment: environment,
                ordering: ordering,
                openCredentials: { selectedSection = .credentials }
            )
        case .theme:
            ThemeSettingsView(environment: environment)
        case .general:
            GeneralSettingsView(environment: environment)
        case .help:
            HelpUpdateView(
                environment: environment,
                analyticsHighlightToken: analyticsHighlight.token
            )
        case .support:
            SupportView()
        }
    }
}
