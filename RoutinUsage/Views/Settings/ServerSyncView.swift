import SwiftUI

@MainActor
@Observable
final class ServerSyncModel {
    enum Phase: Equatable {
        case form
        case connecting
        case preview
        case completed(ServerSyncApplyResult)
        case pushCompleted(ServerSyncPushApplyResult)
    }

    var direction: ServerSyncDirection = .pull
    var address = ""
    var username = ""
    var password = ""
    var rememberPassword = false
    var mode: ServerSyncMode = .merge
    var isPasswordVisible = false
    private(set) var phase: Phase = .form
    private(set) var errorMessage: String?
    private(set) var connectingMessage = ServerSyncProgress.checkingServer.message
    private(set) var pushPlan: ServerSyncPushPlan?
    private(set) var isApplyingPush = false

    @ObservationIgnored private(set) var plan: ServerSyncPlan?
    @ObservationIgnored private let environment: AppEnvironment
    @ObservationIgnored private let passwordStore: any ServerSyncPasswordStoring
    @ObservationIgnored private let addressStore: any ServerSyncAddressStoring
    @ObservationIgnored private let client: any ServerSyncBackupFetching
    @ObservationIgnored private let pushClient: any ServerSyncBackupPushing
    @ObservationIgnored private(set) var serverCredentials: [ConfigurationBackupCredential] = []
    @ObservationIgnored private(set) var hasFetchedBackup = false
    @ObservationIgnored private(set) var associatedAddress: ServerSyncAddress?
    @ObservationIgnored private var connectTask: Task<Void, Never>?
    @ObservationIgnored private var shouldAutoConnectOnAppear = false
    @ObservationIgnored private var hasHandledOnAppear = false
    @ObservationIgnored private var pushPreparation: ServerSyncPushPreparation?
    @ObservationIgnored private var pushOperationID = UUID()
    @ObservationIgnored private var connectOperationID = UUID()

    private enum ConnectionOrigin {
        case manual
        case automatic
    }

    init(
        environment: AppEnvironment,
        client: any ServerSyncBackupFetching = ServerSyncClient(),
        pushClient: (any ServerSyncBackupPushing)? = nil
    ) {
        self.environment = environment
        self.passwordStore = environment.serverSyncPasswordStore
        self.addressStore = environment.serverSyncAddressStore
        self.client = client
        if let pushClient {
            self.pushClient = pushClient
        } else if let client = client as? any ServerSyncBackupPushing {
            self.pushClient = client
        } else {
            self.pushClient = ServerSyncClient()
        }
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

    var pushOverwriteWarningMessage: String {
        guard let plan = pushPlan else { return "" }
        if plan.counts.uploadTotal == 0 {
            return "本机没有可推送的凭证，无法覆盖服务端。"
        }
        if plan.serverOnly.isEmpty {
            return "将用本机的 \(plan.counts.uploadTotal) 条凭证整体替换服务端凭证，服务端没有独有的凭证会被删除。此操作无法撤销。"
        }
        return "将删除服务端独有的 \(plan.serverOnly.count) 条凭证，并以本机的 \(plan.counts.uploadTotal) 条凭证整体替换服务端。此操作无法撤销。"
    }

    var pushOverwriteConfirmationMessage: String {
        guard let plan = pushPlan else { return "" }
        if plan.serverOnly.isEmpty {
            return "将用本机的 \(plan.counts.uploadTotal) 条凭证整体替换服务端凭证。此操作无法撤销。"
        }
        return "将删除服务端独有的 \(plan.serverOnly.count) 条凭证，并推送本机 \(plan.counts.uploadTotal) 条凭证。此操作无法撤销。"
    }

    var pushApplyCount: Int {
        pushPlan?.counts.uploadTotal ?? 0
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

    /// 切换同步方向：取消当前进行中的任务并回到表单，保留地址、密码与记住密码设置。
    /// 已记住密码且此前已完成首次出现处理时，按新方向重新自动连接。
    func setDirection(_ newDirection: ServerSyncDirection) {
        guard direction != newDirection else { return }
        let hasAppeared = hasHandledOnAppear
        direction = newDirection
        mode = .merge
        connectTask?.cancel()
        connectTask = nil
        connectOperationID = UUID()
        pushOperationID = UUID()
        phase = .form
        errorMessage = nil
        isPasswordVisible = false
        serverCredentials = []
        hasFetchedBackup = false
        plan = nil
        pushPreparation = nil
        pushPlan = nil
        isApplyingPush = false
        guard hasAppeared else { return }
        shouldAutoConnectOnAppear = false
        if rememberPassword,
           !password.isEmpty,
           (try? ServerSyncAddress.parse(address)) != nil {
            beginConnect(origin: .automatic)
        }
    }

    func addressDidChange(_ newValue: String) {
        errorMessage = nil
        let trimmed = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            // 清空地址时同时删除当前账号在当前服务端上的已保存密码、上次账号与上次地址记录；
            // 同一地址下其他账号保存的密码不受影响。
            if let previous = associatedAddress {
                passwordStore.removePassword(for: previous, username: username)
                addressStore.removeLastUsername(for: previous)
            }
            addressStore.removeLastAddress()
            associatedAddress = nil
            shouldAutoConnectOnAppear = false
            username = ""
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
        // 地址变化视为新的服务端：旧地址的账号与密码不会自动套用到新地址，
        // 只加载新地址自己记住的账号与密码（新表单中先输入的账号予以保留）。
        let hadAssociatedAddress = associatedAddress != nil
        let rememberedUsername = addressStore.readLastUsername(for: newAddress) ?? ""
        let typedUsername = username.trimmingCharacters(in: .whitespacesAndNewlines)
        associatedAddress = newAddress
        if hadAssociatedAddress || !rememberedUsername.isEmpty || typedUsername.isEmpty {
            username = rememberedUsername
        }
        if let saved = passwordStore.readPassword(for: newAddress, username: username) {
            password = saved
            rememberPassword = true
        } else {
            password = ""
            rememberPassword = false
        }
        isPasswordVisible = false
    }

    /// 账号变化时按「地址 + 账号」切换记住的密码；没有保存过则清空旧账号密码，避免误用。
    func usernameDidChange(_ newValue: String) {
        errorMessage = nil
        guard let target = associatedAddress ?? (try? ServerSyncAddress.parse(address)) else {
            return
        }
        let trimmed = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
        if let saved = passwordStore.readPassword(for: target, username: trimmed), !saved.isEmpty {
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
            passwordStore.removePassword(for: target, username: username)
        }
    }

    func setMode(_ newMode: ServerSyncMode) {
        guard mode != newMode else { return }
        mode = newMode
        switch direction {
        case .pull:
            rebuildPlan()
        case .push:
            rebuildPushPlan()
        }
    }

    func startConnect() {
        beginConnect(origin: .manual)
    }

    /// 从预览或连接中返回表单重新填写：保留当前地址、密码和记住密码勾选，
    /// 清空本次预览数据，但不动已保存的上次地址/密码记录。
    func returnToForm() {
        connectTask?.cancel()
        connectTask = nil
        connectOperationID = UUID()
        pushOperationID = UUID()
        phase = .form
        errorMessage = nil
        isPasswordVisible = false
        shouldAutoConnectOnAppear = false
        hasHandledOnAppear = true
        serverCredentials = []
        hasFetchedBackup = false
        plan = nil
        pushPreparation = nil
        pushPlan = nil
        isApplyingPush = false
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
        connectOperationID = UUID()
        pushOperationID = UUID()
        password = ""
        isPasswordVisible = false
        serverCredentials = []
        hasFetchedBackup = false
        plan = nil
        pushPreparation = nil
        pushPlan = nil
        isApplyingPush = false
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

    /// 推送应用：把与 dryRun 相同的上传文档与模式发往服务端，成功后展示 applied 摘要。
    @discardableResult
    func applyPush() async -> String? {
        guard direction == .push,
              phase == .preview,
              let preparation = pushPreparation,
              let plan = pushPlan,
              plan.canApply,
              !isApplyingPush
        else {
            return nil
        }
        errorMessage = nil
        isApplyingPush = true
        let operationID = UUID()
        pushOperationID = operationID
        let modeSnapshot = mode
        defer {
            if pushOperationID == operationID {
                isApplyingPush = false
            }
        }
        do {
            let response = try await pushClient.applyPush(preparation, mode: modeSnapshot)
            guard pushOperationID == operationID, !Task.isCancelled else { return nil }
            let result = ServerSyncPushPlanner.makeApplyResult(
                response: response,
                preparation: preparation,
                mode: modeSnapshot
            )
            clearSensitiveState()
            phase = .pushCompleted(result)
            return result.summaryText
        } catch is CancellationError {
            return nil
        } catch let error as ServerSyncError {
            guard pushOperationID == operationID else { return nil }
            errorMessage = error.errorDescription ?? "推送到服务器失败，请稍后重试"
            return nil
        } catch {
            guard pushOperationID == operationID else { return nil }
            errorMessage = "推送到服务器失败，请稍后重试"
            return nil
        }
    }

    private func restoreLastAddress() {
        guard let lastAddress = addressStore.readLastAddress() else { return }
        address = lastAddress.canonicalString
        associatedAddress = lastAddress
        username = addressStore.readLastUsername(for: lastAddress) ?? ""
        guard let savedPassword = passwordStore.readPassword(
            for: lastAddress,
            username: username
        ),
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

        var localCredentials: [ServerSyncLocalCredential] = []
        if direction == .push {
            localCredentials = localCredentialsForPush()
            guard !localCredentials.isEmpty else {
                errorMessage = "本机没有可推送的凭证，请先添加凭证后再试"
                return
            }
        }

        associatedAddress = parsedAddress
        phase = .connecting
        connectingMessage = ServerSyncProgress.checkingServer.message
        let usernameSnapshot = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let passwordSnapshot = password
        let isAutomatic = origin == .automatic
        let directionSnapshot = direction
        let operationID = UUID()
        connectOperationID = operationID
        connectTask = Task { [weak self] in
            guard let self else { return }
            switch directionSnapshot {
            case .pull:
                await self.performConnect(
                    address: parsedAddress,
                    username: usernameSnapshot,
                    password: passwordSnapshot,
                    isAutomatic: isAutomatic,
                    operationID: operationID
                )
            case .push:
                await self.performPushConnect(
                    address: parsedAddress,
                    username: usernameSnapshot,
                    password: passwordSnapshot,
                    localCredentials: localCredentials,
                    isAutomatic: isAutomatic,
                    operationID: operationID
                )
            }
            if !Task.isCancelled, self.connectOperationID == operationID {
                self.connectTask = nil
            }
        }
    }

    private func localCredentialsForPush() -> [ServerSyncLocalCredential] {
        let store = environment.store
        let displayOrder = environment.settings.displayOrder.popoverCredentialIDs
        var orderedIDs = displayOrder
        var seen = Set(displayOrder)
        for keyID in store.orderedKeyIDs where seen.insert(keyID).inserted {
            orderedIDs.append(keyID)
        }
        return orderedIDs.compactMap { keyID in
            guard let configuration = store.state(for: keyID)?.configuration else {
                return nil
            }
            return ServerSyncLocalCredential(
                configuration: configuration,
                secret: store.secretForExport(for: keyID)
            )
        }
    }

    private func performConnect(
        address: ServerSyncAddress,
        username: String,
        password: String,
        isAutomatic: Bool,
        operationID: UUID
    ) async {
        do {
            let backup = try await client.fetchBackup(
                from: address,
                username: username,
                password: password
            ) { [weak self] progress in
                await self?.updateProgress(progress)
            }
            guard !Task.isCancelled, connectOperationID == operationID else { return }
            addressStore.saveLastAddress(address)
            addressStore.saveLastUsername(username, for: address)
            serverCredentials = backup.credentials
            hasFetchedBackup = true
            associatedAddress = address
            if rememberPassword {
                try? passwordStore.savePassword(password, for: address, username: username)
            } else {
                passwordStore.removePassword(for: address, username: username)
            }
            rebuildPlan()
            errorMessage = nil
            phase = .preview
        } catch is CancellationError {
            guard connectOperationID == operationID, phase == .connecting else { return }
            phase = .form
        } catch let error as ServerSyncError {
            guard !Task.isCancelled, connectOperationID == operationID else { return }
            if isAutomatic, error == .invalidPassword {
                passwordStore.removePassword(for: address, username: username)
                rememberPassword = false
                self.password = ""
                isPasswordVisible = false
            }
            errorMessage = error.errorDescription ?? "连接服务端失败，请稍后重试"
            phase = .form
        } catch {
            guard !Task.isCancelled, connectOperationID == operationID else { return }
            errorMessage = "连接服务端失败，请稍后重试"
            phase = .form
        }
    }

    private func performPushConnect(
        address: ServerSyncAddress,
        username: String,
        password: String,
        localCredentials: [ServerSyncLocalCredential],
        isAutomatic: Bool,
        operationID: UUID
    ) async {
        do {
            let preparation = try await pushClient.preparePush(
                from: address,
                username: username,
                password: password,
                localCredentials: localCredentials
            ) { [weak self] progress in
                await self?.updateProgress(progress)
            }
            guard !Task.isCancelled, connectOperationID == operationID else { return }
            addressStore.saveLastAddress(address)
            addressStore.saveLastUsername(username, for: address)
            serverCredentials = []
            hasFetchedBackup = false
            plan = nil
            pushPreparation = preparation
            associatedAddress = address
            if rememberPassword {
                try? passwordStore.savePassword(password, for: address, username: username)
            } else {
                passwordStore.removePassword(for: address, username: username)
            }
            rebuildPushPlan()
            errorMessage = nil
            phase = .preview
        } catch is CancellationError {
            guard connectOperationID == operationID, phase == .connecting else { return }
            phase = .form
        } catch let error as ServerSyncError {
            guard !Task.isCancelled, connectOperationID == operationID else { return }
            if isAutomatic, error == .invalidPassword {
                passwordStore.removePassword(for: address, username: username)
                rememberPassword = false
                self.password = ""
                isPasswordVisible = false
            }
            errorMessage = error.errorDescription ?? "连接服务端失败，请稍后重试"
            phase = .form
        } catch {
            guard !Task.isCancelled, connectOperationID == operationID else { return }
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

    private func rebuildPushPlan() {
        guard let pushPreparation else { return }
        pushPlan = ServerSyncPushPlanner.makePlan(
            preparation: pushPreparation,
            mode: mode
        )
    }
}

struct ServerSyncView: View {
    @State private var model: ServerSyncModel
    @State private var showsOverwriteConfirmation = false
    @State private var showsPushOverwriteConfirmation = false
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

            directionPicker

            Rectangle()
                .fill(SettingsDesign.dividerColor(colorScheme))
                .frame(height: 0.8)

            Group {
                switch model.phase {
                case .form:
                    formContent(
                        address: $model.address,
                        username: $model.username,
                        password: $model.password,
                        passwordVisible: $model.isPasswordVisible
                    )
                case .connecting:
                    connectingContent
                case .preview:
                    if model.direction == .push {
                        pushPreviewContent
                    } else {
                        previewContent
                    }
                case .completed:
                    EmptyView()
                case .pushCompleted:
                    pushCompletedContent
                }
            }

            footer
                .confirmationDialog(
                    "确定覆盖服务端凭证？",
                    isPresented: $showsPushOverwriteConfirmation,
                    titleVisibility: .visible
                ) {
                    Button("覆盖服务端并推送 \(model.pushApplyCount) 条", role: .destructive) {
                        startPushApply()
                    }
                    Button("取消", role: .cancel) {}
                } message: {
                    Text(model.pushOverwriteConfirmationMessage)
                }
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
        .onChange(of: model.username) { _, newValue in
            model.usernameDidChange(newValue)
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
                model.direction == .push ? "推送到服务器" : "从服务器同步",
                subtitle: model.direction == .push
                    ? "将本机凭证推送到 MyToken Docker 服务端；只写服务端凭证，不改服务端偏好设置"
                    : "从 MyToken Docker 服务端拉取已配置凭证；只同步凭证，不套用服务端偏好设置"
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

    private var directionPicker: some View {
        SettingsSegmentedControl(
            options: ServerSyncDirection.allCases,
            selection: directionBinding,
            title: \.title,
            accessibilityLabel: "同步方向"
        )
        .padding(.horizontal, SettingsDesign.modalPadding)
        .padding(.bottom, 12)
        .accessibilityIdentifier("serverSync.direction")
    }

    private func formContent(
        address: Binding<String>,
        username: Binding<String>,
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
                        message: "http:// 会以明文传输账号密码和凭证密钥。建议改用 HTTPS，或仅在可信局域网中使用。",
                        title: "连接未加密",
                        systemImage: "exclamationmark.shield.fill"
                    )
                }

                SettingsLabeledTextField(
                    label: "账号（用户名）",
                    text: username,
                    prompt: "留空以兼容单管理员实例",
                    helpText: "服务端启用多账号时填写用户名；仅有一个管理员的实例可留空。上次使用的账号会按服务端地址自动记住。",
                    autoFocus: false
                )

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

                if model.direction == .push {
                    SettingsNotice(
                        tone: .info,
                        message: "推送只写服务端凭证，不改服务端偏好设置；服务端现有偏好会原样保留。",
                        title: "仅推送凭证",
                        systemImage: "arrow.up.circle.fill"
                    )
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
    }

    private var rememberPasswordRow: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text("记住密码")
                    .font(SettingsTypography.rowTitle)
                Text("默认关闭。勾选后密码保存在本机应用存储中（按服务端地址和账号区分）；取消勾选或清空地址会删除记录。")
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

    @ViewBuilder
    private var pushPreviewContent: some View {
        if let plan = model.pushPlan {
            ScrollView(.vertical, showsIndicators: false) {
                VStack(alignment: .leading, spacing: 14) {
                    SettingsNotice(
                        tone: .info,
                        message: "推送只写服务端凭证，不改服务端偏好设置；上传文档的偏好设置会原样使用服务端当前值。",
                        title: "仅推送凭证",
                        systemImage: "arrow.up.circle.fill"
                    )

                    SettingsGroup(
                        title: "推送方式",
                        subtitle: "增量合并只新增或更新服务端凭证，覆盖服务端会删除服务端独有凭证。"
                    ) {
                        SettingsSegmentedControl(
                            options: ServerSyncMode.allCases,
                            selection: modeBinding,
                            title: { $0.pushTitle },
                            accessibilityLabel: "推送模式"
                        )
                        .padding(.vertical, 8)
                    }

                    pushStatsSection(plan: plan)
                    pushItemsSection(plan: plan)

                    if !plan.canApply {
                        SettingsNotice(
                            tone: .info,
                            message: "本机凭证均已在服务端存在同密钥凭证，没有需要推送的凭证。",
                            title: "无需推送",
                            systemImage: "checkmark.circle.fill"
                        )
                    }

                    if plan.mode == .overwrite {
                        SettingsNotice(
                            tone: .warning,
                            message: model.pushOverwriteWarningMessage,
                            title: "覆盖服务端为破坏性操作",
                            systemImage: "exclamationmark.triangle.fill"
                        )
                        serverOnlySection(plan: plan, title: "服务端将删除的凭证")
                    } else if !plan.serverOnly.isEmpty {
                        serverOnlySection(plan: plan, title: "服务端独有保留的凭证")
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
                Label("没有可预览的推送内容", systemImage: "arrow.up.circle")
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

    private func pushStatsSection(plan: ServerSyncPushPlan) -> some View {
        let counts = plan.counts
        return SettingsGroup(
            title: "推送预览",
            subtitle: "服务端：\(model.previewServerAddress)，将上传 \(counts.uploadTotal) 条凭证，推送后服务端共 \(counts.resultingServerTotal) 条"
        ) {
            LazyVGrid(
                columns: [GridItem(.adaptive(minimum: 108), spacing: 6)],
                alignment: .leading,
                spacing: 6
            ) {
                SettingsStatusPill(text: "新增 \(counts.added)", tone: .success)
                SettingsStatusPill(text: "更新 \(counts.updated)", tone: .info)
                SettingsStatusPill(text: "冲突跳过 \(counts.skippedConflict)", tone: .warning)
                SettingsStatusPill(text: "重复跳过 \(counts.skippedDuplicate)", tone: .warning)
                if plan.mode == .overwrite {
                    SettingsStatusPill(text: "服务端将删除 \(counts.removed)", tone: .error)
                } else {
                    SettingsStatusPill(text: "服务端独有保留 \(counts.serverOnly)", tone: .neutral)
                }
            }
            .padding(.vertical, 8)
        }
    }

    private func pushItemsSection(plan: ServerSyncPushPlan) -> some View {
        SettingsGroup(
            title: "推送明细",
            subtitle: "按服务端预览列出；跳过项不会写入服务端。"
        ) {
            if plan.rows.isEmpty {
                Text("没有可推送的凭证。")
                    .font(SettingsTypography.secondary)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.vertical, 8)
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(plan.rows.enumerated()), id: \.element.id) { index, row in
                        if index > 0 {
                            SettingsRowDivider()
                        }
                        pushPreviewRow(row)
                    }
                }
                .padding(.vertical, 4)
            }
        }
    }

    private func pushPreviewRow(_ row: ServerSyncPushRow) -> some View {
        HStack(alignment: .top, spacing: 10) {
            VStack(alignment: .leading, spacing: 3) {
                Text(row.name)
                    .font(SettingsTypography.body.weight(.medium))
                    .lineLimit(1)
                Text(pushCredentialSubtitle(providerID: row.providerID, keySuffix: row.keySuffix))
                    .font(SettingsTypography.secondary)
                    .foregroundStyle(.secondary)
            }

            Spacer(minLength: 12)

            VStack(alignment: .trailing, spacing: 3) {
                SettingsStatusPill(
                    text: row.action.title,
                    tone: pushActionTone(row.action)
                )
                if let reason = row.reason {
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

    private func serverOnlySection(plan: ServerSyncPushPlan, title: String) -> some View {
        SettingsGroup(title: "\(title)（\(plan.serverOnly.count)）") {
            if plan.serverOnly.isEmpty {
                Text("服务端没有独有凭证。")
                    .font(SettingsTypography.secondary)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.vertical, 8)
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(plan.serverOnly.enumerated()), id: \.element.id) { index, credential in
                        if index > 0 {
                            SettingsRowDivider()
                        }
                        HStack(spacing: 10) {
                            Text(credential.name)
                                .font(SettingsTypography.body.weight(.medium))
                                .lineLimit(1)
                            Spacer(minLength: 12)
                            Text(pushCredentialSubtitle(
                                providerID: credential.providerID,
                                keySuffix: credential.keySuffix
                            ))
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
    private var pushCompletedContent: some View {
        if case let .pushCompleted(result) = model.phase {
            ScrollView(.vertical, showsIndicators: false) {
                VStack(alignment: .leading, spacing: 14) {
                    SettingsNotice(
                        tone: .success,
                        message: result.summaryText,
                        title: "推送完成",
                        systemImage: "checkmark.circle.fill"
                    )

                    SettingsGroup(
                        title: "推送结果",
                        subtitle: "服务端：\(model.previewServerAddress)"
                    ) {
                        LazyVGrid(
                            columns: [GridItem(.adaptive(minimum: 108), spacing: 6)],
                            alignment: .leading,
                            spacing: 6
                        ) {
                            SettingsStatusPill(text: "新增 \(result.added)", tone: .success)
                            SettingsStatusPill(text: "更新 \(result.updated)", tone: .info)
                            SettingsStatusPill(text: "冲突跳过 \(result.skippedConflict)", tone: .warning)
                            SettingsStatusPill(text: "重复跳过 \(result.skippedDuplicate)", tone: .warning)
                            if result.mode == .overwrite {
                                SettingsStatusPill(text: "服务端删除 \(result.removed)", tone: .error)
                            }
                        }
                        .padding(.vertical, 8)
                    }

                    if !result.warnings.isEmpty {
                        SettingsGroup(title: "服务端提示（\(result.warnings.count)）") {
                            VStack(alignment: .leading, spacing: 6) {
                                ForEach(Array(result.warnings.enumerated()), id: \.offset) { _, warning in
                                    Text(warning)
                                        .font(SettingsTypography.secondary)
                                        .foregroundStyle(.secondary)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                            }
                            .padding(.vertical, 8)
                        }
                    }

                    Text("推送只写服务端凭证，未改动服务端偏好设置。")
                        .font(SettingsTypography.secondary)
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, SettingsDesign.modalPadding)
                .padding(.vertical, 18)
            }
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
                    if model.direction == .push {
                        Text(model.mode.pushSubtitle)
                            .font(SettingsTypography.secondary)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                        if model.isApplyingPush {
                            ProgressView()
                                .controlSize(.small)
                            Text("正在推送到服务端…")
                                .font(SettingsTypography.secondary)
                                .foregroundStyle(.secondary)
                        }
                        Spacer(minLength: 12)
                        Button("更换服务器") {
                            model.returnToForm()
                        }
                        .accessibilityLabel("更换服务器")
                        Button("取消", action: close)
                            .keyboardShortcut(.cancelAction)
                        Button("应用") {
                            pushApplyTapped()
                        }
                        .liquidGlassButton(prominent: true)
                        .disabled(model.pushPlan?.canApply != true || model.isApplyingPush)
                        .accessibilityLabel("应用服务器推送")
                    } else {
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
                    }
                case .completed:
                    Spacer()
                    Button("完成", action: close)
                        .liquidGlassButton(prominent: true)
                case .pushCompleted:
                    Spacer()
                    Button("完成", action: close)
                        .liquidGlassButton(prominent: true)
                }
            }
            .padding(.horizontal, SettingsDesign.modalPadding)
            .padding(.vertical, 14)
        }
    }

    private var directionBinding: Binding<ServerSyncDirection> {
        Binding(
            get: { model.direction },
            set: { model.setDirection($0) }
        )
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

    private func pushApplyTapped() {
        guard let plan = model.pushPlan, plan.canApply, !model.isApplyingPush else { return }
        if plan.mode == .overwrite {
            showsPushOverwriteConfirmation = true
        } else {
            startPushApply()
        }
    }

    private func startPushApply() {
        Task {
            await model.applyPush()
        }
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

    private func pushActionTone(_ action: ServerSyncPushAction) -> SettingsNoticeTone {
        switch action {
        case .add:
            return .success
        case .update:
            return .info
        case .skipConflict, .skipDuplicate:
            return .warning
        }
    }

    private func pushCredentialSubtitle(providerID: String, keySuffix: String) -> String {
        let providerName: String
        if let providerID = ProviderID(rawValue: providerID) {
            providerName = providerDisplayName(providerID)
        } else {
            providerName = providerID
        }
        let trimmedSuffix = keySuffix.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedSuffix.isEmpty else { return providerName }
        return "\(providerName) · 尾号 \(trimmedSuffix)"
    }

    private func providerDisplayName(_ providerID: ProviderID) -> String {
        ProviderRegistry.builtInDescriptors
            .first(where: { $0.id == providerID })?
            .displayName ?? providerID.rawValue
    }
}
