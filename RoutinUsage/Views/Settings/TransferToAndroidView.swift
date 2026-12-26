import Accessibility
import AppKit
import CoreImage.CIFilterBuiltins
import SwiftUI

/// One provider's credential count shown on the migration page. Only names
/// and counts are displayed; no credential material.
struct TransferProviderSummary: Equatable, Identifiable {
    var id: String { providerName }
    let providerName: String
    let credentialCount: Int
}

/// Builds the transfer package handed to the transfer server for AEAD sealing.
///
/// Secrets leave the app exactly once: the builder reads each credential's
/// stored secret through a caller-provided reader (the app's credential secret
/// store, i.e. the `CredentialStoring` path that backs `UsageStore`), maps it
/// to the typed `EncryptedSecretEntry` fields required by transfer schema v1,
/// and the whole package JSON is then sealed by `TransferSession.sealMessage`.
/// The envelope-level `nonce`/`ciphertext`/`tag`/`ephemeralPublicKey` fields
/// stay at their inert placeholder values: confidentiality is provided by the
/// outer session AEAD, and the Android importer validates those fields
/// lexically only (see shared/transfer-schema/wire-contract.md).
enum TransferPackageBuilder {
    /// Reuses the allowlist enforced by `TransferCredential` decoding so export
    /// never drops a metadata key that the transfer schema v1 accepts.
    private static var metadataAllowlist: Set<String> { TransferCredential.metadataAllowlist }

    /// Unpadded URL-safe Base64 (RFC 4648 §5): the lexical contract shared by
    /// transfer-schema-v1.json `base64url` and the Android secret-entry decoder.
    static func base64URLEncode(_ value: String) -> String {
        Data(value.utf8).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    static func makePackage(
        credentials: [KeyConfiguration],
        secretReader: (UUID) -> String? = { _ in nil },
        exportedAt: Date = Date()
    ) throws -> TransferPackageV1 {
        let transferCredentials = credentials.enumerated().map { index, configuration in
            TransferCredential(
                credentialId: configuration.id,
                providerId: configuration.providerID.rawValue,
                credentialKind: configuration.credentialKind.rawValue,
                name: configuration.displayName,
                isEnabled: configuration.isEnabled,
                sortOrder: index,
                metadata: configuration.metadata.filter { metadataAllowlist.contains($0.key) }
            )
        }
        let secretEntries = secretEntries(for: credentials, secretReader: secretReader)
        let envelope = try EncryptedSecretEnvelope(
            algorithm: "AES-256-GCM",
            keyAgreement: "X25519-HKDF-SHA256",
            nonce: EncryptedSecretEnvelope.empty.nonce,
            ciphertext: EncryptedSecretEnvelope.empty.ciphertext,
            tag: EncryptedSecretEnvelope.empty.tag,
            ephemeralPublicKey: EncryptedSecretEnvelope.empty.ephemeralPublicKey,
            associatedData: nil,
            entries: secretEntries
        )
        return TransferPackageV1(
            credentials: transferCredentials,
            preferences: TransferPreferences(),
            secretEnvelope: envelope,
            exportedAt: exportedAt
        )
    }

    /// Builds one typed secret entry per credential whose secret is readable.
    /// Field mapping follows the credential kind: `bearerAPIKey` → `bearerToken`,
    /// `apiKey` → `apiKey`, `accessKeyPair` → `accessKeyID` + `secretAccessKey`
    /// (the access key ID lives in metadata; only the secret access key is a
    /// stored secret). Credentials with a missing/unreadable secret are omitted,
    /// so Android reports them as "skipped without secret" instead of failing.
    static func secretEntries(
        for credentials: [KeyConfiguration],
        secretReader: (UUID) -> String?
    ) -> [EncryptedSecretEntry] {
        credentials.compactMap { configuration in
            let secret = secretReader(configuration.id).flatMap { $0.isEmpty ? nil : $0 }
            switch configuration.credentialKind {
            case .bearerAPIKey:
                guard let secret else { return nil }
                return try? EncryptedSecretEntry(
                    credentialId: configuration.id,
                    bearerToken: base64URLEncode(secret)
                )
            case .apiKey:
                guard let secret else { return nil }
                return try? EncryptedSecretEntry(
                    credentialId: configuration.id,
                    apiKey: base64URLEncode(secret)
                )
            case .accessKeyPair:
                guard let secret,
                      let accessKeyID = configuration.metadata["accessKeyID"],
                      !accessKeyID.isEmpty else { return nil }
                return try? EncryptedSecretEntry(
                    credentialId: configuration.id,
                    accessKeyID: base64URLEncode(accessKeyID),
                    secretAccessKey: base64URLEncode(secret)
                )
            }
        }
    }
}

@MainActor
@Observable
final class TransferToAndroidModel {
    enum Phase: Equatable {
        case idle
        case preparing
        case waiting
        case connected
        case sending
        case sent
        case cancelled
        case expired
        case failed(String)
    }

    private(set) var phase: Phase = .idle
    private(set) var payload: TransferQRCodePayload?
    private(set) var expiresAt: Date?

    @ObservationIgnored private let store: UsageStore
    @ObservationIgnored private var server: TransferServer?
    @ObservationIgnored private var monitorTask: Task<Void, Never>?

    init(store: UsageStore) {
        self.store = store
    }

    var providerSummaries: [TransferProviderSummary] {
        let counts = Dictionary(grouping: currentConfigurations, by: \.providerID)
        return ProviderID.allCases.compactMap { providerID in
            guard let configurations = counts[providerID], !configurations.isEmpty else {
                return nil
            }
            return TransferProviderSummary(
                providerName: ProviderRegistry.descriptor(for: providerID).displayName,
                credentialCount: configurations.count
            )
        }
    }

    var hasCredentials: Bool {
        !currentConfigurations.isEmpty
    }

    /// Number of credentials whose secret can actually be exported right now.
    /// Shown on the summary so the user knows how many sensitive items will
    /// travel; credentials without a readable secret are reported separately.
    var exportableSecretCount: Int {
        TransferPackageBuilder.secretEntries(
            for: currentConfigurations,
            secretReader: { [store] keyID in store.secretForExport(for: keyID) }
        ).count
    }

    /// Summary line describing what will travel. The "encrypted" claim is now
    /// backed by real secret export: every listed key travels only inside the
    /// session-sealed package (previously the envelope was always empty).
    var migrationSummaryText: String {
        let total = currentConfigurations.count
        let exportable = exportableSecretCount
        if exportable == total {
            return "将迁移以下配置（\(total) 项密钥将以密文传输）"
        }
        if exportable == 0 {
            return "将迁移以下配置（未读取到任何密钥，这些配置将无法完成迁移）"
        }
        return "将迁移以下配置（\(exportable) 项密钥以密文传输，\(total - exportable) 个凭据缺少密钥将被跳过）"
    }

    func remainingSeconds(now: Date = Date()) -> Int {
        remainingSeconds(now: now, expiresAt: expiresAt)
    }

    func remainingSeconds(now: Date, expiresAt: Date?) -> Int {
        guard let expiresAt else { return 0 }
        return max(0, Int(expiresAt.timeIntervalSince(now).rounded(.up)))
    }

    func start() async {
        guard server == nil, monitorTask == nil else { return }
        phase = .preparing
        let server = TransferServer()
        self.server = server
        do {
            let payload = try await server.start()
            self.payload = payload
            expiresAt = payload.expiresAt
            phase = .waiting
        } catch {
            self.server = nil
            phase = .failed(failureMessage(for: error))
            return
        }
        monitorTask = Task { [weak self] in
            await self?.monitor()
        }
    }

    /// Stops the LAN service and destroys the session. Idempotent; called on
    /// page close and when the user cancels.
    func stop() async {
        monitorTask?.cancel()
        monitorTask = nil
        let server = self.server
        self.server = nil
        if let server {
            await server.stop()
        }
        switch phase {
        case .idle, .preparing, .waiting, .connected, .sending:
            phase = .cancelled
        default:
            break
        }
    }

    func cancelTapped() {
        Task { await stop() }
    }

    func restart() async {
        await stop()
        payload = nil
        expiresAt = nil
        phase = .idle
        await start()
    }

    func makeTransferPackage() throws -> TransferPackageV1 {
        try TransferPackageBuilder.makePackage(
            credentials: currentConfigurations,
            secretReader: { [store] keyID in store.secretForExport(for: keyID) }
        )
    }

    private var currentConfigurations: [KeyConfiguration] {
        store.orderedKeyIDs.compactMap { store.state(for: $0)?.configuration }
    }

    private func monitor() async {
        while !Task.isCancelled {
            guard let server else { return }
            let state = await server.session.state
            switch state {
            case .connected:
                phase = .connected
                let hasSessionKey = await server.session.hasSessionKey
                guard hasSessionKey else { break }
                phase = .sending
                do {
                    let package = try makeTransferPackage()
                    try await server.send(package: package)
                    payload = nil
                    expiresAt = nil
                    phase = .sent
                } catch {
                    phase = .failed(failureMessage(for: error))
                    await stop()
                }
                return
            case .expired:
                phase = .expired
                await stop()
                return
            case .cancelled:
                if phase != .sent { phase = .cancelled }
                return
            case .completed:
                return
            default:
                break
            }
            try? await Task.sleep(nanoseconds: 300_000_000)
        }
    }

    private func failureMessage(for error: Error) -> String {
        switch error {
        case TransferServerError.sessionExpired:
            return "迁移二维码已过期，请重新发起迁移。"
        case TransferSessionError.expired:
            return "迁移二维码已过期，请重新发起迁移。"
        case is CancellationError:
            return "迁移已取消。"
        default:
            return "迁移未完成，请重试。"
        }
    }
}

struct TransferToAndroidView: View {
    private static let successAccessibilityLabel = "迁移成功。配置已加密发送，请在 Android 上完成导入。"

    @State private var model: TransferToAndroidModel
    @FocusState private var isCompletionFocused: Bool
    var onClose: () -> Void
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(environment: AppEnvironment, onClose: @escaping () -> Void) {
        _model = State(initialValue: TransferToAndroidModel(store: environment.store))
        self.onClose = onClose
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(alignment: .center, spacing: 12) {
                SettingsModalTitle(
                    "迁移到 Android",
                    subtitle: "同一局域网内加密传输，完成后自动关闭通道"
                )

                Spacer()

                SettingsCloseButton(
                    action: onClose,
                    help: "关闭迁移页面",
                    accessibilityLabel: "关闭迁移页面"
                )
            }
            .padding(.horizontal, SettingsDesign.modalPadding)
            .padding(.top, SettingsDesign.modalPadding)
            .padding(.bottom, SettingsDesign.modalHeaderSpacing)

            Rectangle()
                .fill(SettingsDesign.dividerColor(colorScheme))
                .frame(height: 0.8)

            ScrollView(.vertical, showsIndicators: false) {
                VStack(alignment: .leading, spacing: 14) {
                    if model.hasCredentials {
                        if isSent {
                            successCard
                                .transition(
                                    reduceMotion
                                        ? .identity
                                        : .scale(scale: 0.94, anchor: .center).combined(with: .opacity)
                                )
                        } else if let payload = model.payload, let encoded = try? payload.encodedString() {
                            qrSection(payload: encoded)
                        }

                        credentialSummary
                    } else {
                        ContentUnavailableView(
                            "没有可迁移的凭证",
                            systemImage: "key.slash",
                            description: Text("请先添加供应商凭证")
                        )
                        .frame(minHeight: 180)
                    }
                }
                .padding(.horizontal, SettingsDesign.modalPadding)
                .padding(.vertical, 18)
                .animation(
                    reduceMotion ? nil : .spring(response: 0.45, dampingFraction: 0.78),
                    value: isSent
                )
            }

            if model.hasCredentials {
                VStack(alignment: .leading, spacing: 10) {
                    if !isSent {
                        statusSection
                            .transition(reduceMotion ? .identity : .opacity)
                    }

                    HStack(spacing: 10) {
                        if canRetry {
                            Button("重新生成二维码") {
                                Task { await model.restart() }
                            }
                            .liquidGlassButton(prominent: true)
                            .accessibilityLabel("重新生成迁移二维码")
                        }

                        Spacer()

                        if isSent {
                            Button("完成", action: onClose)
                                .liquidGlassButton()
                                .focused($isCompletionFocused)
                                .accessibilityLabel("完成迁移")
                        } else {
                            Button(role: .destructive) {
                                model.cancelTapped()
                                onClose()
                            } label: {
                                Text("取消迁移")
                            }
                            .buttonStyle(SettingsPressFeedbackButtonStyle(pressedScale: 0.98))
                            .font(SettingsTypography.button)
                            .accessibilityLabel("取消迁移")
                        }
                    }
                }
                .padding(.horizontal, SettingsDesign.modalPadding)
                .padding(.vertical, 16)
                .background(Color.primary.opacity(colorScheme == .dark ? 0.018 : 0.010))
                .overlay(alignment: .top) {
                    Rectangle()
                        .fill(SettingsDesign.dividerColor(colorScheme))
                        .frame(height: 0.8)
                }
                .animation(
                    reduceMotion ? nil : .spring(response: 0.42, dampingFraction: 0.82),
                    value: isSent
                )
            }
        }
        .frame(width: 440)
        .frame(minHeight: 620, idealHeight: 680, maxHeight: 820)
        .task { await model.start() }
        .onExitCommand(perform: onClose)
        .onChange(of: isSent, initial: true) { wasSent, sent in
            if sent, !wasSent {
                announceTransferSuccessIfNeeded()
            }
            isCompletionFocused = sent
        }
        .onDisappear {
            Task { await model.stop() }
        }
    }

    /// Moving focus to "完成" when `.sent` arrives would otherwise skip the
    /// success headline and the remaining Android import step for VoiceOver
    /// users. Post one announcement on the real non-sent → sent transition and
    /// only while VoiceOver is running, so sighted users hear nothing.
    private func announceTransferSuccessIfNeeded() {
        guard NSWorkspace.shared.isVoiceOverEnabled else { return }
        AccessibilityNotification.Announcement(Self.successAccessibilityLabel).post()
    }

    /// Celebratory confirmation shown once the encrypted package has reached
    /// Android. The card replaces the QR/status affordance for `.sent`, while
    /// the footer keeps the explicit "完成" action so the user can dismiss.
    private var successCard: some View {
        let accent = SettingsNoticeTone.success.color(colorScheme)
        let shape = RoundedRectangle(cornerRadius: SettingsDesign.cardCornerRadius, style: .continuous)

        return VStack(spacing: 12) {
            ZStack {
                Circle()
                    .fill(accent.opacity(colorScheme == .dark ? 0.18 : 0.12))
                    .frame(width: 56, height: 56)
                Image(systemName: "checkmark.seal.fill")
                    .font(.system(size: 28, weight: .semibold))
                    .foregroundStyle(accent)
                    .accessibilityHidden(true)
            }

            VStack(spacing: 5) {
                Text("迁移成功")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(.primary)

                Text("配置已加密发送，请在 Android 上完成导入。")
                    .font(SettingsTypography.body)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 22)
        .frame(maxWidth: .infinity)
        .background {
            shape
                .fill(accent.opacity(colorScheme == .dark ? 0.11 : 0.065))
                .overlay {
                    LinearGradient(
                        colors: [accent.opacity(colorScheme == .dark ? 0.10 : 0.05), .clear],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                    .clipShape(shape)
                }
        }
        .overlay {
            shape.strokeBorder(
                accent.opacity(colorScheme == .dark ? 0.26 : 0.18),
                lineWidth: 0.8
            )
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(Self.successAccessibilityLabel)
        .accessibilityAddTraits(.isHeader)
        .accessibilitySortPriority(1)
    }

    private var credentialSummary: some View {
        SettingsGroup(
            title: "迁移内容",
            subtitle: model.migrationSummaryText
        ) {
            providerChips
                .padding(.vertical, 5)
        }
    }

    @ViewBuilder
    private var providerChips: some View {
        let summaries = model.providerSummaries
        if summaries.count <= 3 {
            HStack(spacing: 6) {
                ForEach(model.providerSummaries) { summary in
                    providerChip(summary)
                }
            }
        } else {
            LazyVGrid(
                columns: [GridItem(.adaptive(minimum: 100), spacing: 6)],
                alignment: .leading,
                spacing: 6
            ) {
                ForEach(summaries) { providerChip($0) }
            }
        }
    }

    private func providerChip(_ summary: TransferProviderSummary) -> some View {
        HStack(spacing: 4) {
            Text(summary.providerName)
                .lineLimit(1)
            Text("×\(summary.credentialCount)")
                .foregroundStyle(.secondary)
        }
        .font(.caption.weight(.medium))
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(Color.primary.opacity(0.055), in: Capsule())
        .overlay {
            Capsule()
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.8)
        }
    }

    private func qrSection(payload: String) -> some View {
        SettingsGroup(
            title: "在 Android 上扫码",
            subtitle: "二维码只用于当前迁移会话，过期后需要重新发起。"
        ) {
            VStack(spacing: 12) {
                TransferQRCodeImageView(string: payload)
                    .padding(12)
                    .background {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(.white)
                    }
                    .overlay {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .strokeBorder(Color.black.opacity(0.08), lineWidth: 0.8)
                    }
                    .shadow(color: .black.opacity(0.06), radius: 6, y: 2)

                TimelineView(.periodic(from: .now, by: 1)) { context in
                    let seconds = model.remainingSeconds(now: context.date)
                    SettingsStatusPill(
                        text: countdownText(seconds),
                        tone: seconds < 60 ? .warning : .neutral,
                        systemImage: "clock"
                    )
                    .accessibilityLabel("剩余有效时间 \(countdownText(seconds))")
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
        }
    }

    @ViewBuilder
    private var statusSection: some View {
        let (title, symbol) = statusDescription
        SettingsNotice(
            tone: statusTone,
            message: title,
            systemImage: symbol
        )
        .overlay(alignment: .trailing) {
            if isTransferring {
                ProgressView()
                    .controlSize(.small)
                    .padding(.trailing, 12)
                    .accessibilityHidden(true)
            }
        }
        .contentTransition(reduceMotion ? .identity : .opacity)
        .animation(.easeOut(duration: 0.2), value: title)
        .accessibilityLabel("连接状态：\(title)")
    }

    private var statusTone: SettingsNoticeTone {
        switch model.phase {
        case .idle, .preparing, .waiting, .cancelled:
            return .neutral
        case .connected, .sending:
            return .info
        case .sent:
            return .success
        case .expired:
            return .warning
        case .failed:
            return .error
        }
    }

    private var isTransferring: Bool {
        switch model.phase {
        case .preparing, .connected, .sending:
            return true
        case .idle, .waiting, .sent, .cancelled, .expired, .failed:
            return false
        }
    }

    private var canRetry: Bool {
        switch model.phase {
        case .cancelled, .expired, .failed:
            return true
        case .idle, .preparing, .waiting, .connected, .sending, .sent:
            return false
        }
    }

    private var isSent: Bool {
        if case .sent = model.phase {
            return true
        }
        return false
    }

    private var statusDescription: (String, String) {
        switch model.phase {
        case .idle, .preparing:
            ("正在准备迁移服务…", "hourglass")
        case .waiting:
            ("等待 Android 扫码连接", "qrcode")
        case .connected:
            ("Android 已连接，正在校验会话", "link")
        case .sending:
            ("正在加密并发送配置", "lock.shield")
        case .sent:
            ("配置已加密发送，可在 Android 上完成导入", "checkmark.seal")
        case .cancelled:
            ("迁移已取消", "xmark.circle")
        case .expired:
            ("二维码已过期，请重新发起迁移", "clock.badge.exclamationmark")
        case let .failed(message):
            (message, "exclamationmark.triangle")
        }
    }

    private func countdownText(_ seconds: Int) -> String {
        String(format: "%02d:%02d", seconds / 60, seconds % 60)
    }
}

private struct TransferQRCodeImageView: View {
    let string: String

    var body: some View {
        if let image = Self.qrImage(for: string) {
            Image(nsImage: image)
                .interpolation(.none)
                .resizable()
                .scaledToFit()
                .frame(width: 220, height: 220)
                .accessibilityLabel("迁移二维码")
        } else {
            ContentUnavailableView("无法生成二维码", systemImage: "qrcode")
                .frame(height: 220)
        }
    }

    static func qrImage(for string: String) -> NSImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(string.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        let context = CIContext()
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return NSImage(
            cgImage: cgImage,
            size: NSSize(width: scaled.extent.width, height: scaled.extent.height)
        )
    }
}
