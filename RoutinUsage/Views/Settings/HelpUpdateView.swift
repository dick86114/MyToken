import Foundation
import SwiftUI

struct HelpUpdateView: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Bindable var environment: AppEnvironment
    let analyticsHighlightToken: UUID?
    @State private var showingReleaseHistory = false
    @State private var showsAdvancedSettings = false
    @State private var githubTokenInput = ""
    @State private var githubTokenMask: String?
    @State private var githubTokenMessage: String?
    @State private var githubTokenMessageTone: SettingsNoticeTone = .info
    @State private var isStarHovered = false
    @State private var scrollProxy: ScrollViewProxy?
    @State private var isAnalyticsHighlighted = false
    @State private var analyticsScrollRetryCount = 0
    @State private var rescrollTask: Task<Void, Never>?

    private static let analyticsRowAnchor = "helpUpdate.analyticsToggle"

    init(environment: AppEnvironment, analyticsHighlightToken: UUID? = nil) {
        self.environment = environment
        self.analyticsHighlightToken = analyticsHighlightToken
    }

    var body: some View {
        SettingsPageScroll(onScrollProxy: { scrollProxy = $0 }) {
            SettingsPageHeader(
                title: "帮助与更新",
                subtitle: "版本维护、更新通道与问题反馈"
            )

            currentVersionSection
            updateSection
            advancedSection
            feedbackSection
        }
        .task(id: analyticsHighlightToken) {
            await handleAnalyticsHighlight(token: analyticsHighlightToken)
        }
        .task {
            await environment.loadReleaseHistoryIfNeeded()
            githubTokenMask = environment.gitHubTokenStore.tokenMask()
        }
        .sheet(isPresented: $showingReleaseHistory) {
            ReleaseHistorySheet(state: environment.releaseHistoryState) {
                await environment.loadReleaseHistoryIfNeeded(force: true)
            }
        }
        .onChange(of: environment.releaseHistoryState) { _, state in
            scheduleAnalyticsRescrollIfNeeded(state: state)
        }
        .onDisappear {
            rescrollTask?.cancel()
            rescrollTask = nil
        }
    }

    private var currentVersionSection: some View {
        SettingsGroup(
            title: "当前版本"
        ) {
            HStack(spacing: 6) {
                Text("MyToken")
                    .font(SettingsTypography.body.weight(.medium))

                Text(RoutinUsageApp.currentVersion)
                    .font(SettingsTypography.numeric.weight(.semibold))
                    .monospacedDigit()

                Link(destination: RoutinUsageApp.githubURL) {
                    Image(systemName: "star.fill")
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundStyle(CompactPopoverPalette.warningColor)
                        .frame(width: 22, height: 22)
                        .background {
                            Circle()
                                .fill(
                                    CompactPopoverPalette.warningColor.opacity(
                                        isStarHovered ? 0.14 : 0
                                    )
                                )
                        }
                        .scaleEffect(
                            isStarHovered && !reduceMotion ? 1.18 : 1
                        )
                        .rotationEffect(
                            .degrees(isStarHovered && !reduceMotion ? -8 : 0)
                        )
                        .shadow(
                            color: CompactPopoverPalette.warningColor.opacity(
                                isStarHovered ? 0.28 : 0
                            ),
                            radius: isStarHovered ? 6 : 0
                        )
                        .contentShape(Circle())
                }
                .buttonStyle(SettingsPressFeedbackButtonStyle(pressedScale: 0.92))
                .onHover { isStarHovered = $0 }
                .animation(
                    reduceMotion
                        ? nil
                        : .spring(response: 0.28, dampingFraction: 0.72),
                    value: isStarHovered
                )
                .help("在 GitHub 为 MyToken 点 Star")
                .accessibilityLabel("在 GitHub 为 MyToken 点 Star")

                Spacer(minLength: 12)
            }
            .padding(.vertical, 7)

            SettingsRowDivider()

            VStack(alignment: .leading, spacing: 10) {
                SettingsSectionHeader(
                    title: "更新内容",
                    systemImage: "doc.text"
                )

                currentReleaseNotes

                Button("查看历史版本") {
                    showingReleaseHistory = true
                }
                .liquidGlassButton()
                .accessibilityLabel("查看历史版本更新日志")
            }
            .padding(.top, 12)
            .padding(.bottom, 7)
        }
    }

    @ViewBuilder
    private var currentReleaseNotes: some View {
        switch environment.releaseHistoryState {
        case .idle, .loading:
            HStack(spacing: 8) {
                ProgressView()
                    .controlSize(.small)
                Text("正在加载更新日志")
                    .foregroundStyle(.secondary)
            }
            .accessibilityElement(children: .combine)
        case let .failed(message):
            VStack(alignment: .leading, spacing: 10) {
                Text(message)
                    .foregroundStyle(CompactPopoverPalette.criticalColor)

                Button("重试") {
                    Task { await environment.loadReleaseHistoryIfNeeded(force: true) }
                }
                .liquidGlassButton()
            }
        case let .loaded(releases):
            if let current = releases.first(where: { $0.version == RoutinUsageApp.currentVersion }) {
                CurrentReleaseNotesView(notes: current.notes)
            } else {
                Text("此版本未提供更新日志")
                    .font(SettingsTypography.secondary)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var advancedSection: some View {
        SettingsGroup(
            title: "高级",
            subtitle: "仅当更新检查频繁受限或网络环境特殊时使用。"
        ) {
            Button {
                withAnimation(
                    reduceMotion
                        ? nil
                        : .spring(response: 0.3, dampingFraction: 0.9)
                ) {
                    showsAdvancedSettings.toggle()
                }
            } label: {
                HStack(spacing: 12) {
                    SettingsIconBadge(
                        systemImage: "key.horizontal",
                        tint: Color.accentColor
                    )

                    VStack(alignment: .leading, spacing: 3) {
                        Text("GitHub 令牌")
                            .font(SettingsTypography.rowTitle)
                        Text("公开仓库只读令牌即可；配置后可提高更新检查频率。")
                            .font(SettingsTypography.secondary)
                            .foregroundStyle(.secondary)
                    }

                    Spacer(minLength: 12)

                    Image(systemName: "chevron.down")
                        .font(.system(size: 9, weight: .semibold))
                        .foregroundStyle(.secondary)
                        .rotationEffect(.degrees(showsAdvancedSettings ? 180 : 0))
                }
                .padding(.vertical, 9)
                .contentShape(Rectangle())
            }
            .buttonStyle(SettingsPressFeedbackButtonStyle(pressedScale: 0.995))
            .accessibilityLabel("GitHub 令牌高级设置")
            .accessibilityValue(showsAdvancedSettings ? "已展开" : "已收起")

            if showsAdvancedSettings {
                SettingsRowDivider()
                    .padding(.top, 2)

                githubTokenContent
                    .padding(.top, 10)
                    .padding(.bottom, 5)
                    .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
    }

    private var githubTokenContent: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                if let githubTokenMask {
                    Text(githubTokenMask)
                        .font(.system(size: 12.5, design: .monospaced))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .truncationMode(.middle)
                        .accessibilityLabel("已保存 GitHub 令牌")

                    Spacer(minLength: 12)

                    Button("移除") {
                        removeGitHubToken()
                    }
                    .liquidGlassButton()
                    .accessibilityLabel("移除 GitHub 令牌")
                } else {
                    SettingsLabeledTextField(
                        text: $githubTokenInput,
                        prompt: "ghp_ 或 github_pat_ 令牌",
                        isSecret: true,
                        canReveal: !githubTokenInput.isEmpty
                    )
                    .accessibilityLabel("GitHub 令牌输入框")

                    Button("保存") {
                        saveGitHubToken()
                    }
                    .liquidGlassButton(prominent: true)
                    .disabled(githubTokenInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityLabel("保存 GitHub 令牌")
                }
            }
            .padding(.vertical, 7)

            if let githubTokenMessage {
                SettingsNotice(
                    tone: githubTokenMessageTone,
                    message: githubTokenMessage
                )
                .padding(.bottom, 7)
            }
        }
    }

    private func saveGitHubToken() {
        do {
            try environment.gitHubTokenStore.saveToken(githubTokenInput)
            githubTokenInput = ""
            githubTokenMask = environment.gitHubTokenStore.tokenMask()
            githubTokenMessage = "GitHub 令牌已保存到应用本地存储"
            githubTokenMessageTone = .success
        } catch {
            githubTokenMessage = "GitHub 令牌保存失败，请重试"
            githubTokenMessageTone = .error
        }
    }

    private func removeGitHubToken() {
        environment.gitHubTokenStore.removeToken()
        githubTokenMask = nil
        githubTokenMessage = nil
        githubTokenMessageTone = .info
    }

    private var updateSourcePreferenceBinding: Binding<UpdateSourcePreference> {
        Binding(
            get: { environment.updateSourcePreferences.preference },
            set: { environment.updateSourcePreferences.setPreference($0) }
        )
    }

    private var autoUpdateBinding: Binding<Bool> {
        Binding(
            get: { environment.autoUpdateEnabled },
            set: { environment.setAutoUpdateEnabled($0) }
        )
    }

    private var usageAnalyticsBinding: Binding<Bool> {
        Binding(
            get: { environment.usageAnalyticsReporter.isEnabled },
            set: { enabled in
                _ = environment.usageAnalyticsReporter.setEnabled(enabled)
            }
        )
    }

    /// 「匿名使用统计」开关行：从引导弹窗跳转过来时自动滚动并短暂高亮，帮助用户立即找到开关。
    private var analyticsUsageRow: some View {
        SettingsRow(
            systemImage: "chart.bar.xaxis",
            title: "匿名使用统计",
            detail: "开启后发送匿名设备 ID、平台、版本、架构、系统版本与语言，用于统计版本分布与更新节奏；不包含账号、密钥、用量或任何个人数据。"
        ) {
            Toggle("匿名使用统计", isOn: usageAnalyticsBinding)
                .toggleStyle(.switch)
                .labelsHidden()
                .accessibilityLabel("匿名使用统计")
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 2)
        .background {
            if isAnalyticsHighlighted {
                AnalyticsRowHighlight()
            }
        }
        .overlay(alignment: .topTrailing) {
            if isAnalyticsHighlighted {
                analyticsHighlightCallout
            }
        }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.18), value: isAnalyticsHighlighted)
        .id(Self.analyticsRowAnchor)
    }

    private var analyticsHighlightCallout: some View {
        HStack(spacing: 4) {
            Image(systemName: "arrow.down")
                .font(.system(size: 9, weight: .bold))
            Text("在这里开启")
                .font(.system(size: 10.5, weight: .semibold))
        }
        .foregroundStyle(Color.accentColor)
        .padding(.horizontal, 8)
        .padding(.vertical, 3)
        .background {
            Capsule(style: .continuous)
                .fill(CompactPopoverPalette.surface(.card, colorScheme))
        }
        .overlay {
            Capsule(style: .continuous)
                .strokeBorder(Color.accentColor.opacity(0.45), lineWidth: 1)
        }
        .offset(x: -8, y: 8)
        .accessibilityHidden(true)
    }

    @MainActor
    private func handleAnalyticsHighlight(token: UUID?) async {
        guard token != nil else {
            analyticsScrollRetryCount = 0
            rescrollTask?.cancel()
            rescrollTask = nil
            if isAnalyticsHighlighted {
                withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) {
                    isAnalyticsHighlighted = false
                }
            }
            return
        }

        isAnalyticsHighlighted = true
        analyticsScrollRetryCount = 0

        // 先等更新日志离开 loading/idle，避免异步展开的日志把「匿名使用统计」行下推。
        // 轮询有上限，网络较慢或失败时也会在有限等待后滚动一次。
        var readinessPolls = 0
        while !AnalyticsHighlightScrollPolicy.isReleaseHistoryReady(environment.releaseHistoryState),
              readinessPolls < AnalyticsHighlightScrollPolicy.maxReadinessPolls {
            try? await Task.sleep(for: .milliseconds(
                AnalyticsHighlightScrollPolicy.readinessPollIntervalMilliseconds
            ))
            guard !Task.isCancelled else { return }
            readinessPolls += 1
        }

        // 等待设置页完成首次布局并拿到 ScrollViewProxy 后再滚动到开关行。
        var proxyPolls = 0
        while scrollProxy == nil,
              proxyPolls < AnalyticsHighlightScrollPolicy.maxProxyPolls {
            try? await Task.sleep(for: .milliseconds(
                AnalyticsHighlightScrollPolicy.proxyPollIntervalMilliseconds
            ))
            guard !Task.isCancelled else { return }
            proxyPolls += 1
        }
        guard !Task.isCancelled else { return }
        scrollToAnalyticsRow(animated: true)

        try? await Task.sleep(for: .milliseconds(
            AnalyticsHighlightScrollPolicy.highlightDurationMilliseconds
        ))
        guard !Task.isCancelled else { return }
        rescrollTask?.cancel()
        rescrollTask = nil
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.25)) {
            isAnalyticsHighlighted = false
        }
    }

    private func scheduleAnalyticsRescrollIfNeeded(state: AppReleaseHistoryState) {
        guard AnalyticsHighlightScrollPolicy.shouldRescroll(
            isHighlighted: isAnalyticsHighlighted,
            releaseHistoryState: state,
            retryCount: analyticsScrollRetryCount
        ) else {
            return
        }
        analyticsScrollRetryCount += 1
        rescrollTask?.cancel()
        rescrollTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(
                AnalyticsHighlightScrollPolicy.rescrollDebounceMilliseconds
            ))
            guard !Task.isCancelled, isAnalyticsHighlighted else { return }
            scrollToAnalyticsRow(animated: true)
        }
    }

    private func scrollToAnalyticsRow(animated: Bool) {
        if animated, !reduceMotion {
            withAnimation(.easeInOut(duration: 0.35)) {
                scrollProxy?.scrollTo(Self.analyticsRowAnchor, anchor: .center)
            }
        } else {
            scrollProxy?.scrollTo(Self.analyticsRowAnchor, anchor: .center)
        }
    }

    private var updateSection: some View {
        SettingsGroup(
            title: "应用更新",
            subtitle: "设置自动下载并选择检查与下载更新时使用的网络通道。"
        ) {
            VStack(alignment: .leading, spacing: 10) {
                SettingsRow(
                    systemImage: "arrow.down.circle",
                    title: "自动更新",
                    detail: "检测到新版本后自动下载，下载完成后在弹窗顶部提示重启并更新"
                ) {
                    Toggle("自动更新", isOn: autoUpdateBinding)
                        .toggleStyle(.switch)
                        .labelsHidden()
                        .accessibilityLabel("自动更新")
                }

                SettingsRowDivider()
                    .padding(.vertical, 2)

                analyticsUsageRow

                SettingsRowDivider()
                    .padding(.vertical, 2)

                SettingsSegmentedControl(
                    options: UpdateSourcePreference.allCases,
                    selection: updateSourcePreferenceBinding,
                    title: { preference in
                        preference.title
                    },
                    accessibilityLabel: "更新来源"
                )

                Text("当前更新通道：\(environment.updateSourcePreferences.preference.channelSummary)")
                    .font(SettingsTypography.secondary)
                    .foregroundStyle(.secondary)

                SettingsHintText(text: environment.updateSourcePreferences.preference.detail)

                SettingsRowDivider()
                    .padding(.vertical, 2)

                updateStatusContent
            }
            .padding(.bottom, 7)
        }
    }

    @ViewBuilder
    private var updateStatusContent: some View {
        switch environment.updateStatus {
        case .idle:
            HStack(spacing: 12) {
                Button("检查更新") {
                    Task { await environment.checkForUpdates() }
                }
                .liquidGlassButton()
                .accessibilityLabel("检查更新")

                Spacer(minLength: 0)
            }
        case .checking:
            HStack {
                Text("正在检查更新")
                    .font(SettingsTypography.body)
                Spacer(minLength: 8)
                ProgressView()
                    .controlSize(.small)
            }
            .accessibilityElement(children: .combine)
            .accessibilityLabel("正在检查更新")
        case let .available(update):
            availableUpdate(update)
        case let .autoDownloading(update, progress):
            downloadingUpdate(progress, version: update.version)
        case let .readyToInstall(update):
            readyToInstallUpdate(update)
        case let .downloading(progress):
            downloadingUpdate(progress)
        case let .completed(version):
            SettingsNotice(
                tone: .success,
                message: "当前版本 \(version)",
                title: "更新完成"
            )
        case let .failed(message):
            VStack(alignment: .leading, spacing: 12) {
                SettingsNotice(
                    tone: .error,
                    message: message,
                    title: "检查更新失败"
                )

                Button("重试") {
                    Task { await environment.checkForUpdates() }
                }
                .liquidGlassButton()
            }
        }
    }

    private func availableUpdate(_ update: AppUpdate) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            SettingsNotice(
                tone: .info,
                message: "下载完成后可替换当前版本。",
                title: "发现新版本 \(update.version)",
                systemImage: "arrow.down.circle.fill"
            )

            UpdateNotesView(notes: update.notes, style: .reading)

            HStack(spacing: 12) {
                Button("安装更新") {
                    Task { await environment.installAvailableUpdate() }
                }
                .liquidGlassButton(prominent: true)
                .accessibilityLabel("安装更新")

                Link("查看发布说明", destination: update.releaseURL)
                    .font(SettingsTypography.secondary)
                    .buttonStyle(SettingsPressFeedbackButtonStyle(pressedScale: 0.99))
                    .accessibilityLabel("查看发布说明")

                Spacer(minLength: 0)
            }
        }
    }

    private func readyToInstallUpdate(_ update: AppUpdate) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            SettingsNotice(
                tone: .success,
                message: "重启即可完成更新。",
                title: "新版本 v\(update.version) 已下载完成",
                systemImage: "checkmark.circle.fill"
            )

            UpdateNotesView(notes: update.notes, style: .reading)

            HStack(spacing: 12) {
                Button(environment.isInstallingStagedUpdate ? "正在更新…" : "重启并更新") {
                    Task { await environment.installAvailableUpdate() }
                }
                .liquidGlassButton(prominent: true)
                .disabled(environment.isInstallingStagedUpdate)
                .accessibilityLabel(
                    environment.isInstallingStagedUpdate
                        ? "正在更新到 v\(update.version)"
                        : "重启并更新到 v\(update.version)"
                )
                .accessibilityHint("安装已下载的新版本并重新启动 MyToken")

                Link("查看发布说明", destination: update.releaseURL)
                    .font(SettingsTypography.secondary)
                    .buttonStyle(SettingsPressFeedbackButtonStyle(pressedScale: 0.99))
                    .accessibilityLabel("查看发布说明")

                Spacer(minLength: 0)
            }
        }
        .accessibilityElement(children: .contain)
    }

    private func downloadingUpdate(_ progress: Double?, version: String? = nil) -> some View {
        let title = version.map { "正在下载 v\($0)" } ?? "正在下载更新"
        let accessibilityText: String
        if let progress {
            let percent = Int(progress * 100)
            accessibilityText = version == nil
                ? "正在下载更新，已完成 \(percent)%"
                : "\(title)，已完成 \(percent)%"
        } else {
            accessibilityText = title
        }
        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(title)
                    .font(SettingsTypography.body)
                Spacer(minLength: 8)

                if let progress {
                    Text("\(Int(progress * 100))%")
                        .font(SettingsTypography.numeric)
                        .monospacedDigit()
                }
            }

            if let progress {
                ProgressView(value: progress, total: 1)
            } else {
                ProgressView()
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(accessibilityText)
    }

    private var feedbackSection: some View {
        SettingsGroup(
            title: "帮助与反馈",
            subtitle: "发送问题描述和本地诊断日志，帮助我们定位问题。"
        ) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    Button("导出诊断日志") {
                        Task { await environment.exportDiagnosticsLog() }
                    }
                    .liquidGlassButton()
                    .accessibilityLabel("导出诊断日志")

                    Button("提交问题") {
                        Task { await environment.openIssueReport() }
                    }
                    .liquidGlassButton()
                    .accessibilityLabel("提交问题")

                    Spacer(minLength: 0)
                }
                .padding(.vertical, 7)

                if let message = environment.diagnosticsExportMessage {
                    SettingsNotice(tone: .info, message: message)
                        .padding(.bottom, 7)
                }
            }
        }
    }
}

private struct CurrentReleaseNotesView: View {
    let notes: String

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let items = UpdateReleaseSummaryBuilder.items(from: notes)
        if items.isEmpty || !UpdateReleaseSummaryBuilder.supportsSummaryLayout(notes: notes) {
            UpdateNotesView(notes: notes, style: .reading)
        } else {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(items.enumerated()), id: \.element.id) { index, item in
                    summaryRow(item)
                    .padding(.vertical, 8)

                    if index < items.count - 1 {
                        SettingsRowDivider()
                            .padding(.leading, 31)
                    }
                }
            }
        }
    }

    private func summaryRow(_ item: UpdateReleaseSummaryItem) -> some View {
        HStack(alignment: .center, spacing: 9) {
            RoundedRectangle(cornerRadius: 6, style: .continuous)
                .fill(item.category.tint(colorScheme).opacity(0.12))
                .frame(width: 22, height: 22)
                .overlay {
                    Image(systemName: item.category.systemImage)
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(item.category.tint(colorScheme))
                }
                .accessibilityHidden(true)

            Text(item.text)
                .font(SettingsTypography.body)
                .lineSpacing(2)
                .fixedSize(horizontal: false, vertical: true)
                .textSelection(.enabled)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(item.category.title)，\(item.text)")
    }
}

/// 匿名统计高亮滚动策略：等待更新日志就绪、限制轮询与重试次数，避免异步内容撑开时滚偏。
enum AnalyticsHighlightScrollPolicy {
    static let readinessPollIntervalMilliseconds = 120
    static let maxReadinessPolls = 10
    static let proxyPollIntervalMilliseconds = 40
    static let maxProxyPolls = 10
    static let rescrollDebounceMilliseconds = 100
    static let maxRescrolls = 3
    static let highlightDurationMilliseconds = 3_400

    static func isReleaseHistoryReady(_ state: AppReleaseHistoryState) -> Bool {
        switch state {
        case .idle, .loading:
            return false
        case .failed, .loaded:
            return true
        }
    }

    static func shouldRescroll(
        isHighlighted: Bool,
        releaseHistoryState: AppReleaseHistoryState,
        retryCount: Int
    ) -> Bool {
        isHighlighted
            && retryCount < maxRescrolls
            && isReleaseHistoryReady(releaseHistoryState)
    }
}

/// 匿名统计引导跳转后的行高亮：慢速呼吸描边，减少动态效果时保持静态高亮。
private struct AnalyticsRowHighlight: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        TimelineView(
            .animation(
                minimumInterval: 1.0 / 24.0,
                paused: reduceMotion
            )
        ) { timeline in
            let phase = timeline.date.timeIntervalSinceReferenceDate
                .truncatingRemainder(dividingBy: 1.7) / 1.7
            let pulse = reduceMotion ? 1.0 : (1 - cos(phase * 2 * .pi)) / 2
            let shape = RoundedRectangle(
                cornerRadius: SettingsDesign.controlCornerRadius,
                style: .continuous
            )

            shape
                .fill(Color.accentColor.opacity(0.06 + 0.10 * pulse))
                .overlay {
                    shape.strokeBorder(
                        Color.accentColor.opacity(0.55 + 0.45 * pulse),
                        lineWidth: 1.4 + 0.8 * pulse
                    )
                }
        }
        .accessibilityHidden(true)
    }
}

private extension UpdateReleaseChangeCategory {
    var systemImage: String {
        switch self {
        case .added:
            return "plus"
        case .fixed:
            return "wrench.and.screwdriver"
        case .improved:
            return "sparkles"
        case .other:
            return "circle.fill"
        }
    }

    func tint(_ colorScheme: ColorScheme) -> Color {
        switch self {
        case .added:
            return .accentColor
        case .fixed:
            return CompactPopoverPalette.warningColor
        case .improved:
            return CompactPopoverPalette.positive(colorScheme)
        case .other:
            return .secondary
        }
    }
}

private struct ReleaseHistorySheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    let state: AppReleaseHistoryState
    let onRetry: () async -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack(alignment: .center, spacing: 12) {
                SettingsModalTitle(
                    "历史版本更新日志",
                    subtitle: "按发布时间倒序展示 macOS 版本"
                )

                Spacer(minLength: 16)

                SettingsCloseButton(action: { dismiss() })
            }
            .padding(.horizontal, SettingsDesign.modalPadding)
            .padding(.top, SettingsDesign.modalPadding)
            .padding(.bottom, SettingsDesign.modalHeaderSpacing)

            Rectangle()
                .fill(Color.primary.opacity(0.08))
                .frame(height: 0.8)

            content
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
        .frame(minWidth: 600, minHeight: 540)
        .onExitCommand(perform: { dismiss() })
    }

    @ViewBuilder
    private var content: some View {
        switch state {
        case .idle, .loading:
            HStack(spacing: 10) {
                ProgressView()
                    .controlSize(.small)
                Text("正在加载更新日志")
                    .font(SettingsTypography.body)
                    .foregroundStyle(.secondary)
            }
            .padding(24)
        case let .failed(message):
            VStack(alignment: .leading, spacing: 12) {
                SettingsNotice(
                    tone: .error,
                    message: message,
                    title: "无法加载更新日志"
                )

                Button("重试") {
                    Task { await onRetry() }
                }
                .liquidGlassButton()
            }
            .padding(24)
        case let .loaded(releases):
            if releases.isEmpty {
                ContentUnavailableView(
                    "暂无历史版本更新日志",
                    systemImage: "clock.arrow.circlepath"
                )
                .padding(24)
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 12) {
                        ForEach(releases, id: \.id) { release in
                            releaseRow(release)
                        }
                    }
                    .padding(SettingsDesign.modalPadding)
                }
            }
        }
    }

    private func releaseRow(_ release: AppReleaseHistoryItem) -> some View {
        SettingsPanel {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .firstTextBaseline) {
                    Text("v\(release.version)")
                        .font(.system(size: 12.5, weight: .semibold, design: .monospaced))
                        .monospacedDigit()
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(
                            Color.primary.opacity(0.055),
                            in: Capsule()
                        )

                    Spacer(minLength: 12)

                    if let publishedAt = release.publishedAt {
                        Text(UsageFormatter.shortDateText(publishedAt))
                            .font(SettingsTypography.secondary)
                            .foregroundStyle(.secondary)
                            .monospacedDigit()
                    }
                }

                UpdateNotesView(notes: release.notes, style: .reading)

                Link(destination: release.releaseURL) {
                    Label("在 GitHub 查看", systemImage: "arrow.up.right")
                        .font(SettingsTypography.secondary.weight(.medium))
                }
                .buttonStyle(SettingsPressFeedbackButtonStyle(pressedScale: 0.99))
                .foregroundStyle(Color.accentColor)
            }
        }
        .accessibilityElement(children: .contain)
    }
}
