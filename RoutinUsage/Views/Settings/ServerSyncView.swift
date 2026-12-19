import SwiftUI

@MainActor
@Observable
final class ServerSyncModel {
    enum Phase: Equatable {
        case form
        case connecting
        case preview
        case completed(ServerSyncApplyResult)
    }

    var address = ""
    var password = ""
    var rememberPassword = false
    var mode: ServerSyncMode = .merge
    var isPasswordVisible = false
    private(set) var phase: Phase = .form
    private(set) var errorMessage: String?
    private(set) var connectingMessage = ServerSyncProgress.checkingServer.message

    @ObservationIgnored private(set) var plan: ServerSyncPlan?
    @ObservationIgnored private let environment: AppEnvironment
    @ObservationIgnored private let passwordStore: any ServerSyncPasswordStoring
    @ObservationIgnored private let addressStore: any ServerSyncAddressStoring
    @ObservationIgnored private let client: any ServerSyncBackupFetching
    @ObservationIgnored private(set) var serverCredentials: [ConfigurationBackupCredential] = []
    @ObservationIgnored private(set) var hasFetchedBackup = false
    @ObservationIgnored private(set) var associatedAddress: ServerSyncAddress?
    @ObservationIgnored private var connectTask: Task<Void, Never>?
    @ObservationIgnored private var shouldAutoConnectOnAppear = false
    @ObservationIgnored private var hasHandledOnAppear = false

    private enum ConnectionOrigin {
        case manual
        case automatic
    }

    init(
        environment: AppEnvironment,
        client: any ServerSyncBackupFetching = ServerSyncClient()
    ) {
        self.environment = environment
        self.passwordStore = environment.serverSyncPasswordStore
        self.addressStore = environment.serverSyncAddressStore
        self.client = client
        self.rememberPassword = false
        restoreLastAddress()
    }

    var previewServerAddress: String {
        associatedAddress?.canonicalString ?? ""
    }

    var usesPlainHTTP: Bool {
        guard let parsed = try? ServerSyncAddress.parse(address) else {
            return false
        }
        return parsed.isPlainHTTP
    }

    var overwriteWarningMessage: String {
        guard let plan else { return "" }
        if plan.items.isEmpty {
            if plan.localOnly.isEmpty {
                return "服务端没有凭证，本地也没有凭证，覆盖后本地凭证列表保持为空。"
            }
            return "服务端没有凭证，覆盖后将删除本地全部 \(plan.localOnly.count) 条凭证，本地凭证列表会变为空。此操作无法撤销。"
        }
        if plan.localOnly.isEmpty {
            return "将以服务端的 \(plan.items.count) 条凭证整体替换本地凭证，本地没有独有的凭证会被删除。此操作无法撤销。"
        }
        return "将删除本机独有的 \(plan.localOnly.count) 条凭证，并以服务端的 \(plan.items.count) 条凭证整体替换本地。此操作无法撤销。"
    }

    var overwriteConfirmationMessage: String {
        guard let plan else { return "" }
        if plan.items.isEmpty {
            if plan.localOnly.isEmpty {
                return "服务端没有凭证，本地凭证列表将保持为空。"
            }
            return "服务端没有凭证，将删除本地全部 \(plan.localOnly.count) 条凭证。此操作无法撤销。"
        }
        return "将删除本地独有的 \(plan.localOnly.count) 条凭证，并导入服务端 \(plan.items.count) 条凭证。此操作无法撤销。"
    }

    /// 打开 sheet 时只尝试一次自动连接（存在上次地址且勾选过记住密码）。
    func onAppear() {
        guard !hasHandledOnAppear else { return }
        hasHandledOnAppear = true
        guard shouldAutoConnectOnAppear else { return }
        shouldAutoConnectOnAppear = false
        guard phase == .form else { return }
        beginConnect(origin: .automatic)
    }

    func addressDidChange(_ newValue: String) {
        errorMessage = nil
        let trimmed = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            // 清空地址时同时删除当前关联服务端的已保存密码与上次地址记录。
            if let previous = associatedAddress {
                passwordStore.removePassword(for: previous)
            }
            addressStore.removeLastAddress()
            associatedAddress = nil
            shouldAutoConnectOnAppear = false
            password = ""
            rememberPassword = false
            isPasswordVisible = false
            return
        }
        guard let newAddress = try? ServerSyncAddress.parse(newValue) else {
            // 输入尚未完整或暂不合法时保留当前输入，不误删已保存记录。
            return
        }
        guard newAddress != associatedAddress else { return }
        // 地址变化视为新的服务端：旧地址的密码不会自动套用到新地址，
        // 只加载新地址自己保存过的密码。
        associatedAddress = newAddress
        if let saved = passwordStore.readPassword(for: newAddress) {
            password = saved
            rememberPassword = true
        } else {
            password = ""
            rememberPassword = false
        }
        isPasswordVisible = false
    }

    func clearError() {
        errorMessage = nil
    }

    func setRememberPassword(_ enabled: Bool) {
        rememberPassword = enabled
        guard !enabled else { return }
        let target = associatedAddress ?? (try? ServerSyncAddress.parse(address))
        if let target {
            passwordStore.removePassword(for: target)
        }
    }

    func setMode(_ newMode: ServerSyncMode) {
        guard mode != newMode else { return }
        mode = newMode
        rebuildPlan()
    }

    func startConnect() {
        beginConnect(origin: .manual)
    }

    /// 从预览或连接中返回表单重新填写：保留当前地址、密码和记住密码勾选，
    /// 清空本次预览数据，但不动已保存的上次地址/密码记录。
    func returnToForm() {
        connectTask?.cancel()
        connectTask = nil
        phase = .form
        errorMessage = nil
        isPasswordVisible = false
        shouldAutoConnectOnAppear = false
        hasHandledOnAppear = true
        serverCredentials = []
        hasFetchedBackup = false
        plan = nil
    }

    func cancel() {
        connectTask?.cancel()
        connectTask = nil
        if phase == .connecting {
            phase = .form
        }
        clearSensitiveState()
    }

    /// 关闭页面或应用完成后立即丢弃内存中的密码、服务端凭证与预览计划。
    func clearSensitiveState() {
        connectTask?.cancel()
        connectTask = nil
        password = ""
        isPasswordVisible = false
        serverCredentials = []
        hasFetchedBackup = false
        plan = nil
    }

    func apply() -> String? {
        guard let plan else { return nil }
        errorMessage = nil
        do {
            let result = try environment.applyServerSync(plan)
            phase = .completed(result)
            clearSensitiveState()
            return result.summaryText
        } catch let error as KeyRepositoryError {
            errorMessage = "应用同步失败：\(error.localizedDescription)"
            return nil
        } catch {
            errorMessage = "应用同步失败，请稍后重试"
            return nil
        }
    }

    private func restoreLastAddress() {
        guard let lastAddress = addressStore.readLastAddress() else { return }
        address = lastAddress.canonicalString
        associatedAddress = lastAddress
        guard let savedPassword = passwordStore.readPassword(for: lastAddress),
              !savedPassword.isEmpty else {
            password = ""
            rememberPassword = false
            return
        }
        password = savedPassword
        rememberPassword = true
        shouldAutoConnectOnAppear = true
    }

    private func beginConnect(origin: ConnectionOrigin) {
        guard phase == .form else { return }
        connectTask?.cancel()
        errorMessage = nil

        let parsedAddress: ServerSyncAddress
        do {
            parsedAddress = try ServerSyncAddress.parse(address)
        } catch {
            errorMessage = ServerSyncError.invalidAddress.errorDescription
            return
        }
        guard !password.isEmpty else {
            errorMessage = "请输入管理员密码"
            return
        }

        associatedAddress = parsedAddress
        phase = .connecting
        connectingMessage = ServerSyncProgress.checkingServer.message
        let passwordSnapshot = password
        let isAutomatic = origin == .automatic
        connectTask = Task { [weak self] in
            guard let self else { return }
            await self.performConnect(
                address: parsedAddress,
                password: passwordSnapshot,
                isAutomatic: isAutomatic
            )
            if !Task.isCancelled {
                self.connectTask = nil
            }
        }
    }

    private func performConnect(
        address: ServerSyncAddress,
        password: String,
        isAutomatic: Bool
    ) async {
        do {
            let backup = try await client.fetchBackup(from: address, password: password) { [weak self] progress in
                await self?.updateProgress(progress)
            }
            guard !Task.isCancelled else { return }
            addressStore.saveLastAddress(address)
            serverCredentials = backup.credentials
            hasFetchedBackup = true
            associatedAddress = address
            if rememberPassword {
                try? passwordStore.savePassword(password, for: address)
            } else {
                passwordStore.removePassword(for: address)
            }
            rebuildPlan()
            errorMessage = nil
            phase = .preview
        } catch is CancellationError {
            if phase == .connecting {
                phase = .form
            }
        } catch let error as ServerSyncError {
            guard !Task.isCancelled else { return }
            if isAutomatic, error == .invalidPassword {
                passwordStore.removePassword(for: address)
                rememberPassword = false
                self.password = ""
                isPasswordVisible = false
            }
            errorMessage = error.errorDescription ?? "连接服务端失败，请稍后重试"
            phase = .form
        } catch {
            guard !Task.isCancelled else { return }
            errorMessage = "连接服务端失败，请稍后重试"
            phase = .form
        }
    }

    private func updateProgress(_ progress: ServerSyncProgress) {
        guard phase == .connecting else { return }
        connectingMessage = progress.message
    }

    private func rebuildPlan() {
        guard hasFetchedBackup else { return }
        let store = environment.store
        let local = store.orderedKeyIDs.compactMap { store.state(for: $0)?.configuration }
        plan = ServerSyncPlanner.makePlan(
            local: local,
            serverCredentials: serverCredentials,
            mode: mode,
            localSecretReader: { [weak environment] keyID in
                environment?.store.secretForExport(for: keyID)
            }
        )
    }
}

struct ServerSyncView: View {
    @State private var model: ServerSyncModel
    @State private var showsOverwriteConfirmation = false
    private let onClose: () -> Void
    private let onApplied: (String) -> Void

    @Environment(\.colorScheme) private var colorScheme

    init(
        environment: AppEnvironment,
        onClose: @escaping () -> Void,
        onApplied: @escaping (String) -> Void = { _ in }
    ) {
        _model = State(initialValue: ServerSyncModel(environment: environment))
        self.onClose = onClose
        self.onApplied = onApplied
    }

    var body: some View {
        @Bindable var model = model
        VStack(spacing: 0) {
            header

            Rectangle()
                .fill(SettingsDesign.dividerColor(colorScheme))
                .frame(height: 0.8)

            Group {
                switch model.phase {
                case .form:
                    formContent(
                        address: $model.address,
                        password: $model.password,
                        passwordVisible: $model.isPasswordVisible
                    )
                case .connecting:
                    connectingContent
                case .preview:
                    previewContent
                case .completed:
                    EmptyView()
                }
            }

            footer
        }
        .frame(width: 520)
        .frame(minHeight: 480, idealHeight: 600, maxHeight: 760)
        .confirmationDialog(
            "确定覆盖本地凭证？",
            isPresented: $showsOverwriteConfirmation,
            titleVisibility: .visible
        ) {
            Button("覆盖本地并导入 \(model.plan?.items.count ?? 0) 条", role: .destructive) {
                applyPlan()
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text(model.overwriteConfirmationMessage)
        }
        .onChange(of: model.address) { _, newValue in
            model.addressDidChange(newValue)
        }
        .onChange(of: model.password) { _, newValue in
            // 自动连接 401 会程序化清空密码并保留错误提示，只有用户输入新内容时才清除旧错误。
            guard !newValue.isEmpty else { return }
            model.clearError()
        }
        .onAppear {
            model.onAppear()
        }
        .onExitCommand(perform: close)
        .onDisappear {
            model.cancel()
        }
    }

    private var header: some View {
        HStack(alignment: .center, spacing: 12) {
            SettingsModalTitle(
                "从服务器同步",
                subtitle: "从 MyToken Docker 服务端拉取已配置凭证；只同步凭证，不套用服务端偏好设置"
            )

            Spacer()

            SettingsCloseButton(
                action: close,
                help: "关闭服务器同步",
                accessibilityLabel: "关闭服务器同步"
            )
        }
        .padding(.horizontal, SettingsDesign.modalPadding)
        .padding(.top, SettingsDesign.modalPadding)
        .padding(.bottom, SettingsDesign.modalHeaderSpacing)
    }

    private func formContent(
        address: Binding<String>,
        password: Binding<String>,
        passwordVisible: Binding<Bool>
    ) -> some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(alignment: .leading, spacing: 14) {
                SettingsLabeledTextField(
                    label: "服务端地址",
                    text: address,
                    prompt: "http://192.168.1.10:8080",
                    helpText: "填写 MyToken Docker 服务端的访问地址，仅支持 http:// 或 https://；上次使用的地址会自动记住。",
                    autoFocus: true
                )

                if model.usesPlainHTTP {
                    SettingsNotice(
                        tone: .warning,
                        message: "http:// 会以明文传输管理员密码和凭证密钥。建议改用 HTTPS，或仅在可信局域网中使用。",
                        title: "连接未加密",
                        systemImage: "exclamationmark.shield.fill"
                    )
                }

                SettingsLabeledTextField(
                    label: "管理员密码",
                    text: password,
                    prompt: "输入服务端管理员密码",
                    isSecret: true,
                    visibility: passwordVisible,
                    canReveal: !model.password.isEmpty,
                    helpText: "使用服务端网页端的管理员密码登录；密码不会写入日志。",
                    onSubmit: { model.startConnect() }
                )

                rememberPasswordRow

                if let errorMessage = model.errorMessage {
                    SettingsNotice(
                        tone: .error,
                        message: errorMessage,
                        systemImage: "exclamationmark.triangle.fill"
                    )
                }
            }
            .padding(.horizontal, SettingsDesign.modalPadding)
            .padding(.vertical, 18)
        }
    }

    private var rememberPasswordRow: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text("记住密码")
                    .font(SettingsTypography.rowTitle)
                Text("默认关闭。勾选后密码保存在本机应用存储中（按服务端地址区分）；取消勾选或清空地址会删除记录。")
                    .font(SettingsTypography.secondary)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }

            Spacer(minLength: 12)

            Toggle("记住密码", isOn: rememberPasswordBinding)
                .toggleStyle(.switch)
                .labelsHidden()
                .accessibilityLabel("记住密码")
        }
    }

    private var connectingContent: some View {
        VStack(spacing: 14) {
            ProgressView()
                .controlSize(.regular)

            Text(model.connectingMessage)
                .font(SettingsTypography.body)
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(.horizontal, SettingsDesign.modalPadding)
        .padding(.vertical, 48)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(model.connectingMessage)
    }

    @ViewBuilder
    private var previewContent: some View {
        if let plan = model.plan {
            ScrollView(.vertical, showsIndicators: false) {
                VStack(alignment: .leading, spacing: 14) {
                    SettingsGroup(
                        title: "同步方式",
                        subtitle: "增量合并只新增或更新，覆盖本地会删除本地独有凭证。"
                    ) {
                        SettingsSegmentedControl(
                            options: ServerSyncMode.allCases,
                            selection: modeBinding,
                            title: \.title,
                            accessibilityLabel: "同步模式"
                        )
                        .padding(.vertical, 8)
                    }

                    statsSection(plan: plan)
                    itemsSection(plan: plan)

                    if plan.mode == .overwrite {
                        SettingsNotice(
                            tone: .warning,
                            message: model.overwriteWarningMessage,
                            title: "覆盖本地为破坏性操作",
                            systemImage: "exclamationmark.triangle.fill"
                        )
                        localOnlySection(plan: plan, title: "将删除的本地凭证")
                    } else if !plan.localOnly.isEmpty {
                        localOnlySection(plan: plan, title: "仅本地保留的凭证")
                    }

                    if let errorMessage = model.errorMessage {
                        SettingsNotice(
                            tone: .error,
                            message: errorMessage,
                            systemImage: "exclamationmark.triangle.fill"
                        )
                    }
                }
                .padding(.horizontal, SettingsDesign.modalPadding)
                .padding(.vertical, 18)
            }
        } else {
            ContentUnavailableView {
                Label("没有可预览的同步内容", systemImage: "arrow.triangle.2.circlepath")
            } description: {
                Text("请返回重新连接服务端。")
            } actions: {
                Button("重新填写") {
                    model.returnToForm()
                }
                .accessibilityLabel("重新填写服务器地址")
            }
            .frame(minHeight: 200)
        }
    }

    private func statsSection(plan: ServerSyncPlan) -> some View {
        let counts = plan.finalCounts
        return SettingsGroup(
            title: "同步预览",
            subtitle: "服务端：\(model.previewServerAddress)，共 \(plan.items.count) 条凭证"
        ) {
            LazyVGrid(
                columns: [GridItem(.adaptive(minimum: 92), spacing: 6)],
                alignment: .leading,
                spacing: 6
            ) {
                SettingsStatusPill(text: "新增 \(counts.added)", tone: .success)
                SettingsStatusPill(text: "更新 \(counts.updated)", tone: .info)
                SettingsStatusPill(text: "冲突跳过 \(counts.skippedConflict)", tone: .warning)
                SettingsStatusPill(text: "重复跳过 \(counts.skippedDuplicate)", tone: .warning)
                if plan.mode == .overwrite {
                    SettingsStatusPill(text: "将删除 \(counts.removed)", tone: .error)
                } else {
                    SettingsStatusPill(text: "仅本地保留 \(counts.localOnly)", tone: .neutral)
                }
            }
            .padding(.vertical, 8)
        }
    }

    private func itemsSection(plan: ServerSyncPlan) -> some View {
        SettingsGroup(
            title: "凭证明细",
            subtitle: "按服务端顺序列出；跳过项不会改动本地。"
        ) {
            if plan.items.isEmpty {
                Text("服务端没有可同步的凭证。")
                    .font(SettingsTypography.secondary)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.vertical, 8)
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(plan.items.enumerated()), id: \.element.id) { index, item in
                        if index > 0 {
                            SettingsRowDivider()
                        }
                        previewRow(item)
                    }
                }
                .padding(.vertical, 4)
            }
        }
    }

    private func previewRow(_ item: ServerSyncPlanItem) -> some View {
        HStack(alignment: .top, spacing: 10) {
            VStack(alignment: .leading, spacing: 3) {
                Text(item.serverCredential.name)
                    .font(SettingsTypography.body.weight(.medium))
                    .lineLimit(1)
                Text(providerDisplayName(item.serverCredential.providerID))
                    .font(SettingsTypography.secondary)
                    .foregroundStyle(.secondary)
            }

            Spacer(minLength: 12)

            VStack(alignment: .trailing, spacing: 3) {
                SettingsStatusPill(
                    text: item.action.title,
                    tone: actionTone(item.action)
                )
                if let reason = skipReason(item.action) {
                    Text(reason)
                        .font(SettingsTypography.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.trailing)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: 250, alignment: .trailing)
                }
            }
        }
        .padding(.vertical, 7)
    }

    private func localOnlySection(plan: ServerSyncPlan, title: String) -> some View {
        SettingsGroup(title: "\(title)（\(plan.localOnly.count)）") {
            if plan.localOnly.isEmpty {
                Text("没有本地独有凭证。")
                    .font(SettingsTypography.secondary)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.vertical, 8)
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(plan.localOnly.enumerated()), id: \.element.id) { index, configuration in
                        if index > 0 {
                            SettingsRowDivider()
                        }
                        HStack(spacing: 10) {
                            Text(configuration.displayName)
                                .font(SettingsTypography.body.weight(.medium))
                                .lineLimit(1)
                            Spacer(minLength: 12)
                            Text(providerDisplayName(configuration.providerID))
                                .font(SettingsTypography.secondary)
                                .foregroundStyle(.secondary)
                        }
                        .padding(.vertical, 7)
                    }
                }
                .padding(.vertical, 4)
            }
        }
    }

    @ViewBuilder
    private var footer: some View {
        VStack(spacing: 0) {
            Rectangle()
                .fill(SettingsDesign.dividerColor(colorScheme))
                .frame(height: 0.8)

            HStack(spacing: 10) {
                switch model.phase {
                case .form:
                    Spacer()
                    Button("取消", action: close)
                        .keyboardShortcut(.cancelAction)
                    Button("连接并预览") {
                        model.startConnect()
                    }
                    .liquidGlassButton(prominent: true)
                    .keyboardShortcut(.defaultAction)
                    .disabled(
                        model.address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                            || model.password.isEmpty
                    )
                    .accessibilityLabel("连接并预览服务端凭证")
                case .connecting:
                    Spacer()
                    Button("重新填写") {
                        model.returnToForm()
                    }
                    .accessibilityLabel("重新填写服务器地址")
                    Button("取消", action: close)
                        .keyboardShortcut(.cancelAction)
                case .preview:
                    Text(model.mode.subtitle)
                        .font(SettingsTypography.secondary)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 12)
                    Button("更换服务器") {
                        model.returnToForm()
                    }
                    .accessibilityLabel("更换服务器")
                    Button("取消", action: close)
                        .keyboardShortcut(.cancelAction)
                    Button("应用") {
                        applyTapped()
                    }
                    .liquidGlassButton(prominent: true)
                    .disabled(model.plan == nil)
                    .accessibilityLabel("应用服务器同步")
                case .completed:
                    Spacer()
                    Button("完成", action: close)
                        .liquidGlassButton(prominent: true)
                }
            }
            .padding(.horizontal, SettingsDesign.modalPadding)
            .padding(.vertical, 14)
        }
    }

    private var modeBinding: Binding<ServerSyncMode> {
        Binding(
            get: { model.mode },
            set: { model.setMode($0) }
        )
    }

    private var rememberPasswordBinding: Binding<Bool> {
        Binding(
            get: { model.rememberPassword },
            set: { model.setRememberPassword($0) }
        )
    }

    private func applyTapped() {
        guard let plan = model.plan else { return }
        if plan.mode == .overwrite {
            showsOverwriteConfirmation = true
        } else {
            applyPlan()
        }
    }

    private func applyPlan() {
        guard let summary = model.apply() else { return }
        onApplied(summary)
        onClose()
    }

    private func close() {
        model.cancel()
        onClose()
    }

    private func actionTone(_ action: ServerSyncAction) -> SettingsNoticeTone {
        switch action {
        case .add:
            return .success
        case .update:
            return .info
        case .skipConflict, .skipDuplicate:
            return .warning
        }
    }

    private func skipReason(_ action: ServerSyncAction) -> String? {
        switch action {
        case .add, .update:
            return nil
        case let .skipConflict(localName, localProviderID):
            return "本地同 ID 凭证属于\(providerDisplayName(localProviderID))「\(localName)」，不会覆盖"
        case let .skipDuplicate(existingName):
            return "本地已有同供应商同密钥的「\(existingName)」"
        }
    }

    private func providerDisplayName(_ providerID: ProviderID) -> String {
        ProviderRegistry.builtInDescriptors
            .first(where: { $0.id == providerID })?
            .displayName ?? providerID.rawValue
    }
}
