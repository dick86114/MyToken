import SwiftUI

enum SettingsSection: String, CaseIterable, Identifiable {
    case credentials
    case menuBar
    case theme
    case general
    case help

    var id: String { rawValue }

    var title: String {
        switch self {
        case .credentials: "凭证管理"
        case .menuBar: "菜单栏管理"
        case .theme: "主题"
        case .general: "通用"
        case .help: "帮助与更新"
        }
    }

    var symbol: String {
        switch self {
        case .credentials: "key.horizontal.fill"
        case .menuBar: "menubar.rectangle"
        case .theme: "paintpalette.fill"
        case .general: "slider.horizontal.3"
        case .help: "questionmark.circle"
        }
    }
}

struct SettingsWindowView: View {
    @Bindable var environment: AppEnvironment
    @State private var ordering: CredentialOrderingController
    @State private var selectedSection: SettingsSection = .credentials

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
            HelpUpdateView(environment: environment)
        }
    }
}
