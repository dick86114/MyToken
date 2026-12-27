import AppKit
import SwiftUI

@MainActor
struct UsagePopoverView: View {
    typealias InstallAvailableUpdate = @MainActor () async -> Void
    typealias CheckForUpdates = @MainActor () async -> Void
    typealias ShowVersionDetails = @MainActor () -> Void
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @Bindable var store: UsageStore
    @Bindable var settings: AppSettings
    let updateStatus: AppUpdateStatus
    let isInstallingUpdate: Bool
    let checkForUpdates: CheckForUpdates
    let installAvailableUpdate: InstallAvailableUpdate
    let refreshCredential: @MainActor (UUID) async -> Void
    let retryCredential: @MainActor (UUID) async -> Void
    /// 弹窗首页拖拽落位：传入要移动的凭证与 `popoverCredentialIDs` 中的目标索引。
    let moveCredential: @MainActor (UUID, Int) -> Void
    let openSettings: @MainActor () -> Void
    let openAnalyticsSettings: @MainActor () -> Void
    let showVersionDetails: ShowVersionDetails
    let analyticsPromptController: UsageAnalyticsPromptController?
    let usageAnalyticsEnabled: Bool

    @State private var providerFilter: ProviderID?
    @State private var selectedUpdate: AppUpdate?
    @State private var showRefreshSuccess = false
    @State private var showsAnalyticsPrompt = false
    @State private var showsDonation = false
    @State private var isUpdateChipHovered = false
    @State private var isReadyBannerButtonHovered = false
    @State private var isBrandLogoHovered = false
    @State private var dragCoordinator = UsageCardDragCoordinator()

    init(
        store: UsageStore,
        settings: AppSettings,
        updateStatus: AppUpdateStatus = .idle,
        isInstallingUpdate: Bool = false,
        checkForUpdates: @escaping CheckForUpdates = {},
        installAvailableUpdate: @escaping InstallAvailableUpdate = {},
        refreshCredential: @escaping @MainActor (UUID) async -> Void = { _ in },
        retryCredential: @escaping @MainActor (UUID) async -> Void = { _ in },
        moveCredential: @escaping @MainActor (UUID, Int) -> Void = { _, _ in },
        openSettings: @escaping @MainActor () -> Void = {},
        openAnalyticsSettings: @escaping @MainActor () -> Void = {},
        showVersionDetails: @escaping ShowVersionDetails = {},
        analyticsPromptController: UsageAnalyticsPromptController? = nil,
        usageAnalyticsEnabled: Bool = false
    ) {
        self.store = store
        self.settings = settings
        self.updateStatus = updateStatus
        self.isInstallingUpdate = isInstallingUpdate
        self.checkForUpdates = checkForUpdates
        self.installAvailableUpdate = installAvailableUpdate
        self.refreshCredential = refreshCredential
        self.retryCredential = retryCredential
        self.moveCredential = moveCredential
        self.openSettings = openSettings
        self.openAnalyticsSettings = openAnalyticsSettings
        self.showVersionDetails = showVersionDetails
        self.analyticsPromptController = analyticsPromptController
        self.usageAnalyticsEnabled = usageAnalyticsEnabled
    }

    var body: some View {
        VStack(spacing: 0) {
            if let update = updateStatus.readyToInstallUpdate {
                readyToInstallBanner(update)
                    .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
            }

            headerBand

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: 0) {
                    usageList
                        .padding(.top, PopoverLayout.contentInset)
                        .padding(.bottom, 10)

                    footerStatuses
                        .padding(.horizontal, 16)
                        .padding(.bottom, 10)
                }
                .background(
                    GeometryReader { geometry in
                        Color.clear.preference(
                            key: PopoverScrollMetricsKey.self,
                            value: PopoverScrollMetrics(
                                contentHeight: geometry.size.height,
                                contentOffset: -geometry.frame(in: .named("popoverScroll")).minY
                            )
                        )
                    }
                )
            }
            .scrollDisabled(dragCoordinator.isDragging)
            .coordinateSpace(name: "popoverScroll")
            .overlay(alignment: .trailing) {
                PopoverScrollIndicatorHost()
                    .frame(width: 4)
                    .padding(.trailing, 1)
            }

            bottomBar
        }
        .onChange(of: filteredPopoverKeyIDs) { _, _ in
            // 拖拽中列表成员被外部改变（同步/增删/停用）时回弹，避免索引错位。
            dragCoordinator.cancelDrag()
        }
        .onChange(of: providerFilter) { _, _ in
            dragCoordinator.cancelDrag()
        }
        .onChange(of: settings.usageCardDensity) { _, _ in
            dragCoordinator.cancelDrag()
        }
        .onAppear {
            presentAnalyticsPromptIfNeeded()
        }
        .onChange(of: isInstallingUpdate) { _, installing in
            // 首次打开时若正在安装/重启更新则先让路，安装状态结束后再补弹一次。
            if !installing {
                presentAnalyticsPromptIfNeeded()
            }
        }
        .onChange(of: selectedUpdate != nil) { _, showingUpdateDetails in
            if !showingUpdateDetails {
                presentAnalyticsPromptIfNeeded()
            }
        }
        .frame(width: 440)
        .frame(minHeight: overlayMinHeight, alignment: .top)
        .environment(\.menuBarColorRules, settings.menuBarColorRules)
        .environment(\.appThemeFamily, settings.appTheme)
        .environment(\.appRingStyle, settings.ringStyle)
        .environment(\.appDecoration, settings.headerDecoration)
        .environment(\.appProgressStyle, settings.progressStyle)
        // 窗口偶尔高于内容时固定顶部对齐，避免内容悬浮居中。
        .frame(maxHeight: maxPopoverHeight, alignment: .top)
        .themePopoverBackground(
            settings.appTheme,
            material: settings.headerDecoration
        )
        // 引导/赞赏模态覆盖层展示时，底层主弹窗内容退出辅助树；关闭后自动恢复。
        .accessibilityHidden(isAnalyticsOrDonationOverlayPresented)
        .overlay {
            updateReleaseOverlay
        }
        .overlay {
            analyticsPromptOverlay
        }
        .overlay {
            donationOverlay
        }
        .animation(
            reduceMotion ? nil : .easeOut(duration: 0.18),
            value: updateStatus.readyToInstallUpdate
        )
        .animation(
            reduceMotion ? nil : .easeOut(duration: 0.18),
            value: showsAnalyticsPrompt
        )
        .animation(
            reduceMotion ? nil : .easeOut(duration: 0.18),
            value: showsDonation
        )
    }

    private var isAnalyticsOrDonationOverlayPresented: Bool {
        showsAnalyticsPrompt || showsDonation
    }

    private var overlayMinHeight: CGFloat? {
        if showsDonation {
            return 520
        }
        if showsAnalyticsPrompt {
            return 330
        }
        return nil
    }

    @ViewBuilder
    private var analyticsPromptOverlay: some View {
        if showsAnalyticsPrompt {
            UsageAnalyticsPromptPopup(
                onAccept: acceptAnalyticsPrompt,
                onDecline: declineAnalyticsPrompt
            )
            .transition(.opacity)
        }
    }

    @ViewBuilder
    private var donationOverlay: some View {
        if showsDonation {
            DonationPopup(onClose: closeDonationPopup)
                .transition(.opacity)
        }
    }

    private func presentAnalyticsPromptIfNeeded() {
        guard !showsAnalyticsPrompt,
              !showsDonation,
              let controller = analyticsPromptController,
              controller.presentIfEligible(in: UsageAnalyticsPromptContext(
                  isAnalyticsEnabled: usageAnalyticsEnabled,
                  isUpdateReadyToInstall: updateStatus.readyToInstallUpdate != nil,
                  isInstallingUpdate: isInstallingUpdate,
                  isUpdateDetailsPresented: selectedUpdate != nil
              )) else {
            return
        }
        showsAnalyticsPrompt = true
    }

    private func acceptAnalyticsPrompt() {
        analyticsPromptController?.recordDecision(.accepted)
        showsAnalyticsPrompt = false
        openAnalyticsSettings()
    }

    private func declineAnalyticsPrompt() {
        analyticsPromptController?.recordDecision(.declined)
        showsAnalyticsPrompt = false
    }

    private func closeDonationPopup() {
        showsDonation = false
    }

    private func openDonationPopup() {
        showsDonation = true
    }

    /// 已下载待重启提示条：固定在弹窗最顶部，不遮挡工具条与列表。
    private func readyToInstallBanner(_ update: AppUpdate) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(band.accent)
                    .accessibilityHidden(true)

                Text("新版本 v\(update.version) 已下载完成 · 重启即可完成更新")
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(band.ink)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                    .truncationMode(.tail)
                    .accessibilityLabel("新版本 v\(update.version) 已下载完成，重启即可完成更新")

                Spacer(minLength: 6)

                Button {
                    Task { await installAvailableUpdate() }
                } label: {
                    HStack(spacing: 5) {
                        if isInstallingUpdate {
                            ProgressView()
                                .controlSize(.mini)
                                .scaleEffect(0.75)
                                .accessibilityHidden(true)
                        }
                        Text(isInstallingUpdate ? "正在更新…" : "重启并更新")
                            .font(.system(size: 11.5, weight: .semibold))
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                    }
                    .foregroundStyle(Color.white)
                    .padding(.horizontal, 11)
                    .frame(height: 26)
                    .background {
                        Capsule(style: .continuous)
                            .fill(
                                band.accent.opacity(
                                    isInstallingUpdate
                                        ? 0.65
                                        : (isReadyBannerButtonHovered ? 0.88 : 1)
                                )
                            )
                    }
                    .contentShape(Capsule(style: .continuous))
                }
                .buttonStyle(.plain)
                .disabled(isInstallingUpdate)
                .onHover { isReadyBannerButtonHovered = $0 }
                .animation(
                    reduceMotion ? nil : .easeOut(duration: 0.14),
                    value: isReadyBannerButtonHovered
                )
                .focusable(true)
                .help(isInstallingUpdate ? "正在更新，请稍候" : "安装已下载的新版本并重新启动 MyToken")
                .accessibilityLabel(
                    isInstallingUpdate
                        ? "正在更新到 v\(update.version)"
                        : "重启并更新到 v\(update.version)"
                )
                .accessibilityHint("安装已下载的新版本并重新启动 MyToken")
            }
            .padding(.horizontal, 15)
            .padding(.vertical, 7)
            .frame(minHeight: 40)

            Rectangle()
                .fill(band.ink.opacity(0.10))
                .frame(height: 0.8)
        }
        .background {
            Rectangle()
                .fill(band.accent.opacity(colorScheme == .dark ? 0.18 : 0.11))
        }
        .overlay(alignment: .leading) {
            Rectangle()
                .fill(band.accent)
                .frame(width: 3)
        }
        .accessibilityElement(children: .contain)
    }

    /// 票头：品牌栏 + 标题/筛选。背景材质由整个弹窗的底面统一绘制，
    /// 卡片保持不透明并盖在材质之上。
    private var headerBand: some View {
        VStack(spacing: 0) {
            toolbar
                .padding(.horizontal, 15)
                .padding(.top, 12)
                .padding(.bottom, 6)

            usageListHeader
        }
    }

    private var bandPalette: AppThemePalette {
        settings.appTheme.palette(dark: colorScheme == .dark)
    }

    private var band: PopoverBandStyle {
        PopoverBandStyle(palette: bandPalette)
    }
}

/// 弹窗布局常量。
private enum PopoverLayout {
    /// 卡片到窗口边缘的统一内边距：左右与顶部取同一数值，
    /// 让「卡片 ↔ 装饰区」的缝隙与「卡片 ↔ 窗口边」的缝隙保持一致。
    static let contentInset: CGFloat = 14
}

private extension UsagePopoverView {
    private var popoverBrandLogo: some View {
        Image("PopoverColorBrandLogo")
            .resizable()
            .interpolation(.high)
            .scaledToFit()
            .frame(width: 25, height: 25)
    }

    var toolbar: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                HStack(spacing: 7) {
                    Button {
                        Task { await checkForUpdates() }
                    } label: {
                        popoverBrandLogo
                            .overlay {
                                if updateStatus == .checking {
                                    TimelineView(.animation) { timeline in
                                        let angle = timeline.date.timeIntervalSinceReferenceDate
                                            .truncatingRemainder(dividingBy: 1) * 360
                                        Circle()
                                            .trim(from: 0.08, to: 0.78)
                                            .stroke(
                                                band.ink,
                                                style: StrokeStyle(lineWidth: 1.6, lineCap: .round)
                                            )
                                            .rotationEffect(.degrees(angle))
                                            .padding(-3)
                                    }
                                    .allowsHitTesting(false)
                                }
                            }
                            .scaleEffect(isBrandLogoHovered ? 1.05 : 1)
                            .animation(
                                .spring(response: 0.3, dampingFraction: 0.9),
                                value: isBrandLogoHovered
                            )
                    }
                    .buttonStyle(.plain)
                    .disabled(updateStatus == .checking || isDownloadingUpdate)
                    .onHover { isBrandLogoHovered = $0 }
                    .help(checkForUpdatesHelp)
                    .accessibilityLabel(checkForUpdatesAccessibilityLabel)

                    Link(destination: RoutinUsageApp.websiteURL) {
                        Text("MyToken")
                            .font(.system(size: 13, weight: .semibold))
                            .tracking(-0.01)
                            .foregroundStyle(band.ink)
                    }
                    .buttonStyle(.plain)
                    .help("打开 MyToken 官网")
                    .accessibilityLabel("打开 MyToken 官网")
                }

                versionOrUpdateControl

                Spacer(minLength: 8)

                HStack(spacing: 6) {
                    DonationCoffeeButton(action: openDonationPopup)

                    UsageCardDensitySegmentedControl(
                        selection: $settings.usageCardDensity
                    )

                    GlassIconButton(
                        action: { openSettings() },
                        help: "设置"
                    ) {
                        Image(systemName: "gearshape")
                            .font(.system(size: 14, weight: .medium))
                    }
                    .keyboardShortcut(",")
                    .accessibilityLabel("打开设置")
                }
            }

            if case let .failed(message) = updateStatus {
                // 失败只会在手动检测后出现，这里直接把具体原因交给用户。
                Label(message, systemImage: "exclamationmark.triangle.fill")
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(CompactPopoverPalette.criticalColor)
                    .multilineTextAlignment(.leading)
                    .lineLimit(2)
                    .help(message)
                    .accessibilityElement(children: .combine)
            }
        }
    }

    @ViewBuilder
    private var versionOrUpdateControl: some View {
        if case let .available(update) = updateStatus {
            Button {
                selectedUpdate = update
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: "arrow.up.circle.fill")
                        .font(.system(size: 11, weight: .semibold))
                    Text("新版本")
                        .font(.system(size: 11, weight: .semibold))
                    Text(update.version)
                        .font(.system(size: 10, weight: .semibold, design: .monospaced))
                        .monospacedDigit()
                }
                .foregroundStyle(band.ink)
                .padding(.horizontal, 7)
                .frame(height: 22)
                .background {
                    Capsule(style: .continuous)
                        .fill(band.ink.opacity(isUpdateChipHovered ? 0.16 : 0.09))
                }
                .overlay {
                    Capsule(style: .continuous)
                        .strokeBorder(
                            band.ink.opacity(isUpdateChipHovered ? 0.26 : 0.14),
                            lineWidth: 1
                        )
                }
                .contentShape(Capsule(style: .continuous))
            }
            .buttonStyle(.plain)
            .onHover { isUpdateChipHovered = $0 }
            .animation(.easeOut(duration: 0.14), value: isUpdateChipHovered)
            .help("查看 v\(update.version) 更新详情")
            .accessibilityLabel("发现新版本 v\(update.version)，查看更新详情")
        } else if case let .autoDownloading(update, progress) = updateStatus {
            autoDownloadChip(update, progress: progress)
        } else if case let .readyToInstall(update) = updateStatus {
            Button {
                selectedUpdate = update
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: "checkmark.circle.fill")
                        .font(.system(size: 11, weight: .semibold))
                    Text("v\(update.version) 已下载")
                        .font(.system(size: 10, weight: .semibold, design: .monospaced))
                        .monospacedDigit()
                        .lineLimit(1)
                }
                .foregroundStyle(band.ink)
                .padding(.horizontal, 7)
                .frame(height: 22)
                .background {
                    Capsule(style: .continuous)
                        .fill(band.ink.opacity(isUpdateChipHovered ? 0.16 : 0.09))
                }
                .overlay {
                    Capsule(style: .continuous)
                        .strokeBorder(
                            band.ink.opacity(isUpdateChipHovered ? 0.26 : 0.14),
                            lineWidth: 1
                        )
                }
                .contentShape(Capsule(style: .continuous))
            }
            .buttonStyle(.plain)
            .onHover { isUpdateChipHovered = $0 }
            .animation(.easeOut(duration: 0.14), value: isUpdateChipHovered)
            .help("查看 v\(update.version) 更新详情")
            .accessibilityLabel("新版本 v\(update.version) 已下载完成，查看更新详情")
        } else {
            Button {
                showVersionDetails()
            } label: {
                Text("v\(RoutinUsageApp.currentVersion)")
                    .font(.system(size: 10, weight: .medium, design: .monospaced))
                    .monospacedDigit()
                    .foregroundStyle(band.sub)
                    .padding(.horizontal, 3)
                    .frame(height: 22)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .help("查看当前版本更新内容")
            .accessibilityLabel("当前版本 v\(RoutinUsageApp.currentVersion)，查看版本更新内容")
        }
    }

    private func autoDownloadChip(_ update: AppUpdate, progress: Double?) -> some View {
        HStack(spacing: 4) {
            Image(systemName: "arrow.down.circle.fill")
                .font(.system(size: 11, weight: .semibold))
            Text("正在下载 v\(update.version)")
                .font(.system(size: 10, weight: .semibold, design: .monospaced))
                .monospacedDigit()
                .lineLimit(1)
            if let progress {
                Text("\(Int((progress * 100).rounded()))%")
                    .font(.system(size: 10, weight: .semibold, design: .monospaced))
                    .monospacedDigit()
                    .lineLimit(1)
            }
        }
        .foregroundStyle(band.ink)
        .padding(.horizontal, 7)
        .frame(height: 22)
        .background {
            Capsule(style: .continuous)
                .fill(band.ink.opacity(0.09))
        }
        .overlay {
            Capsule(style: .continuous)
                .strokeBorder(band.ink.opacity(0.14), lineWidth: 1)
        }
        .help("正在后台自动下载新版本")
        .accessibilityLabel(
            progress.map {
                "正在下载 v\(update.version)，已完成 \(Int($0 * 100))%"
            } ?? "正在下载 v\(update.version)"
        )
    }

    var checkForUpdatesHelp: String {
        switch updateStatus {
        case .checking:
            return "正在检查更新"
        case .downloading:
            return "正在下载更新"
        case .autoDownloading:
            return "正在后台自动下载新版本"
        case .readyToInstall:
            return "新版本已下载，重启即可完成更新"
        case .failed:
            return "检查更新（上次检查失败）"
        case .idle, .available, .completed:
            return "检查更新"
        }
    }

    var checkForUpdatesAccessibilityLabel: String {
        switch updateStatus {
        case .checking:
            return "正在检查更新"
        case .downloading:
            return "正在下载更新"
        case let .autoDownloading(update, _):
            return "正在后台下载 v\(update.version)"
        case let .readyToInstall(update):
            return "新版本 v\(update.version) 已下载，重启即可完成更新"
        case .failed:
            return "检查更新，上次检查失败，点击重试"
        case .idle, .available, .completed:
            return "检查更新"
        }
    }

    var isDownloadingUpdate: Bool {
        switch updateStatus {
        case .downloading, .autoDownloading:
            return true
        default:
            return false
        }
    }

    @ViewBuilder
    var usageList: some View {
        if store.visibleKeyIDs.isEmpty {
            VStack(spacing: 8) {
                Image(systemName: "key.slash")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(.secondary)
                Text(store.orderedKeyIDs.isEmpty ? "尚未配置 Key" : "没有启用的 Key")
                    .font(.system(size: 14, weight: .semibold))
                Text(store.orderedKeyIDs.isEmpty ? "请在设置中添加一个 plan Key" : "请在设置中启用至少一个 Key")
                    .font(.system(size: 12))
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 32)
            .accessibilityElement(children: .combine)
            .accessibilityLabel("空配置，尚未配置 Key")
        } else {
            densityListContent
            .id(settings.usageCardDensity)
            .transaction { $0.animation = nil }
            .padding(.horizontal, PopoverLayout.contentInset)
        }
    }

    @ViewBuilder
    private var densityListContent: some View {
        let usesLiquidGlass = settings.headerDecoration == .liquidGlass && !reduceTransparency
        Group {
            if usesLiquidGlass {
                densityGrid(spacing: 9)
            } else {
                LazyVGrid(columns: [GridItem(.flexible())], spacing: 7) {
                    densityCards
                }
            }
        }
        .coordinateSpace(name: UsageCardDragMetrics.coordinateSpaceName)
        .overlay {
            // 拖拽期间拦截卡片悬停：极简 logo 的手型光标/提示与官网链接悬停不随指针经过触发。
            UsageCardDragHoverShield()
                .allowsHitTesting(dragCoordinator.isDragging)
        }
        .transaction { transaction in
            // 列表自身禁用密度切换动画；拖拽让位与落位期间恢复弹簧动画。
            if dragCoordinator.isReflowing,
               let animation = dragCoordinator.reflowAnimation {
                transaction.animation = animation
            }
        }
    }

    private func densityGrid(spacing: CGFloat) -> some View {
        LazyVGrid(columns: [GridItem(.flexible())], spacing: spacing) {
            densityCards
        }
    }

    @ViewBuilder
    private var densityCards: some View {
        switch settings.usageCardDensity {
        case .compact:
            compactCardViews
        case .full:
            fullCardViews
        case .minimal:
            minimalCardViews
        }
    }

    @ViewBuilder
    private var compactCardViews: some View {
        ForEach(filteredPopoverKeyIDs, id: \.self) { id in
            usageRow(for: id, density: .compact)
        }
    }

    @ViewBuilder
    private var fullCardViews: some View {
        ForEach(filteredPopoverKeyIDs, id: \.self) { id in
            usageRow(for: id, density: .full)
        }
    }

    @ViewBuilder
    private var minimalCardViews: some View {
        ForEach(filteredPopoverKeyIDs, id: \.self) { id in
            usageRow(for: id, density: .minimal)
        }
    }

    private var cardSpacing: CGFloat {
        let usesLiquidGlass = settings.headerDecoration == .liquidGlass && !reduceTransparency
        return usesLiquidGlass ? 9 : 7
    }

    private var isDragReorderEnabled: Bool {
        isPopoverDragReorderEnabled(
            providerFilter: providerFilter,
            visibleCardCount: filteredPopoverKeyIDs.count
        )
    }

    @ViewBuilder
    private func usageRow(
        for id: UUID,
        density: UsageCardDensity
    ) -> some View {
        if let state = store.state(for: id) {
            UsageRowView(
                state: state,
                density: density,
                actions: nil,
                refreshCredential: {
                    Task { await refreshCredential(id) }
                },
                retryCredential: {
                    Task { await retryCredential(id) }
                },
                onShare: {
                    if let content = UsageShareContentBuilder.build(state: state) {
                        UsageSharePanelController.shared.present(content: content)
                    }
                }
            )
            .usageCardDragReorder(
                id: id,
                index: filteredPopoverKeyIDs.firstIndex(of: id) ?? 0,
                ids: filteredPopoverKeyIDs,
                spacing: cardSpacing,
                isEnabled: isDragReorderEnabled,
                coordinator: dragCoordinator,
                onMove: { movedID, targetIndex in
                    movePopoverCredential(movedID, toVisibleIndex: targetIndex)
                }
            )
        }
    }

    /// 把可见列表中的拖拽落位换算为持久化顺序里的索引后写回。
    private func movePopoverCredential(_ id: UUID, toVisibleIndex target: Int) {
        let targetIndex = UsageCardDragGeometry.fullOrderTargetIndex(
            visibleIDs: popoverKeyIDs,
            fullIDs: settings.displayOrder.popoverCredentialIDs,
            moving: id,
            toVisibleIndex: target
        )
        moveCredential(id, targetIndex)
    }

    var popoverKeyIDs: [UUID] {
        let enabledIDs = Set(store.visibleKeyIDs)
        let visibility = settings.displayOrder.visible(enabledIDs: enabledIDs)
        return visibility.popoverIDs
    }

    var maxPopoverHeight: CGFloat {
        let visibleFrame = NSScreen.main?.visibleFrame
        let visibleHeight = visibleFrame?.height ?? 800
        return visibleHeight * 0.9
    }

    var usageListHeader: some View {
        HStack(alignment: .center, spacing: 10) {
            HStack(spacing: 5) {
                Circle()
                    .fill(accountStatusColor)
                    .frame(width: 5, height: 5)
                    .overlay {
                        Circle()
                            .stroke(accountStatusColor.opacity(0.16), lineWidth: 2)
                    }

                Text("\(filteredPopoverKeyIDs.count) 个账户")
                    .monospacedDigit()

                if accountAttentionCount > 0 {
                    Text("· \(accountAttentionCount) 个需注意")
                        .monospacedDigit()
                        .foregroundStyle(band.sub)
                }

                Text("· \(shortSyncDescription)")
                    .monospacedDigit()
            }
            .font(.system(size: 11, weight: .medium))
            .foregroundStyle(band.sub)

            Spacer(minLength: 8)

            ProviderFilterMenu(
                selection: $providerFilter,
                options: filterOptions
            )
            .frame(maxWidth: 180, alignment: .trailing)
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(
            "账户用量，共 \(filteredPopoverKeyIDs.count) 个账户"
                + (accountAttentionCount > 0 ? "，\(accountAttentionCount) 个需注意" : "")
                + "，\(shortSyncDescription)"
        )
    }

    var accountStatusColor: Color {
        if filteredPopoverKeyIDs.isEmpty {
            return Color.secondary.opacity(0.55)
        }
        return accountAttentionCount > 0
            ? CompactPopoverPalette.warningColor
            : CompactPopoverPalette.positive(colorScheme)
    }

    var accountAttentionCount: Int {
        filteredPopoverKeyIDs.reduce(into: 0) { count, id in
            guard let state = store.state(for: id) else { return }
            let unhealthyMetric = state.snapshot?.normalizedMetrics.contains { metric in
                switch metric.healthState {
                case .warning, .critical, .unavailable:
                    return true
                case .normal, .stale, .unknown:
                    return false
                }
            } ?? false
            if state.error != nil || state.isStale || unhealthyMetric {
                count += 1
            }
        }
    }

    @ViewBuilder
    var updateReleaseOverlay: some View {
        if let selectedUpdate {
            ZStack {
                Color.black.opacity(0.34)
                    .ignoresSafeArea()

                UpdateReleasePopup(
                    update: selectedUpdate,
                    status: updateStatus,
                    onCancel: { self.selectedUpdate = nil },
                    onBackground: { self.selectedUpdate = nil },
                    onInstall: { Task { await installAvailableUpdate() } }
                )
                .padding(.horizontal, 28)
            }
            .transition(.opacity)
        }
    }

    var filteredPopoverKeyIDs: [UUID] {
        guard let providerFilter else { return popoverKeyIDs }
        return popoverKeyIDs.filter {
            store.state(for: $0)?.configuration.providerID == providerFilter
        }
    }

    var visibleProviderIDs: [ProviderID] {
        let counts = providerCounts
        return ProviderID.allCases.filter { (counts[$0] ?? 0) > 0 }
    }

    var providerCounts: [ProviderID: Int] {
        popoverKeyIDs.reduce(into: [:]) { counts, keyID in
            guard let providerID = store.state(for: keyID)?.configuration.providerID else {
                return
            }
            counts[providerID, default: 0] += 1
        }
    }

    var filterOptions: [ProviderFilterOption] {
        let counts = providerCounts
        let allCount = counts.values.reduce(0, +)
        return ProviderFilterMenuModel.options(
            counts: counts,
            allCount: allCount,
            providerName: providerName
        )
    }

    func providerName(_ providerID: ProviderID) -> String {
        ProviderRegistry.descriptor(for: providerID).displayName
    }

}

private extension UsagePopoverView {
    @ViewBuilder
    var footerStatuses: some View {
        VStack(alignment: .leading, spacing: 9) {
            if shouldShowFooterUpdateProgress,
               case let .downloading(progress) = updateStatus {
                updateProgressView(progress)
            }

            if case let .completed(version) = updateStatus {
                Label("更新完成，当前版本 \(version)", systemImage: "checkmark.circle.fill")
                    .font(.system(size: 12))
                    .foregroundStyle(CompactPopoverPalette.positive(colorScheme))
                    .accessibilityElement(children: .combine)
            }
        }
    }

    private var shouldShowFooterUpdateProgress: Bool {
        guard selectedUpdate == nil else {
            return false
        }
        guard case .downloading = updateStatus else {
            return false
        }
        return true
    }

    var bottomBar: some View {
        let usesLiquidGlass = settings.headerDecoration == .liquidGlass && !reduceTransparency
        let dark = colorScheme == .dark

        return VStack(spacing: 0) {
            Rectangle()
                .fill(
                    usesLiquidGlass
                        ? Color.white.opacity(dark ? 0.16 : 0.55)
                        : CompactPopoverPalette.cardStroke(colorScheme).opacity(0.72)
                )
                .frame(height: 1)

            HStack(spacing: 8) {
                HStack(spacing: 6) {
                    Circle()
                        .fill(footerStatusColor)
                        .frame(width: 5, height: 5)
                        .overlay {
                            Circle()
                                .stroke(footerStatusColor.opacity(0.16), lineWidth: 2)
                        }

                    Text(refreshDescription)
                        .lineLimit(1)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
                        .monospacedDigit()
                        .allowsHitTesting(false)
                        .accessibilityLabel(refreshAccessibilityLabel)
                }

                Spacer(minLength: 8)

                PopoverFooterActionButton(
                    action: { Task { await store.refreshAll() } },
                    help: "刷新全部 Key"
                ) {
                    Group {
                        if store.isRefreshing {
                            TimelineView(.animation) { timeline in
                                let angle = timeline.date.timeIntervalSinceReferenceDate
                                    .truncatingRemainder(dividingBy: 1) * 360
                                Image(systemName: "arrow.triangle.2.circlepath")
                                    .rotationEffect(.degrees(angle))
                            }
                        } else if showRefreshSuccess {
                            Image(systemName: "checkmark.circle.fill")
                                .foregroundStyle(CompactPopoverPalette.positive(colorScheme))
                                .transition(.scale.combined(with: .opacity))
                        } else {
                            Image(systemName: "arrow.clockwise")
                                .transition(.opacity)
                        }
                    }
                    .font(.system(size: 14, weight: .medium))
                }
                .disabled(store.isRefreshing || store.visibleKeyIDs.isEmpty)
                .accessibilityLabel(store.isRefreshing ? "正在刷新全部 Key" : "刷新全部 Key")
                .onChange(of: store.isRefreshing) { _, isRefreshing in
                    if !isRefreshing {
                        withAnimation(.spring(response: 0.3, dampingFraction: 1)) {
                            showRefreshSuccess = true
                        }
                        DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) {
                            withAnimation(.easeOut(duration: 0.3)) {
                                showRefreshSuccess = false
                            }
                        }
                    }
                }

                Rectangle()
                    .fill(CompactPopoverPalette.cardStroke(colorScheme))
                    .frame(width: 1, height: 15)
                    .padding(.horizontal, 2)

                PopoverFooterActionButton(
                    action: { NSApplication.shared.terminate(nil) },
                    help: "退出 MyToken"
                ) {
                    Image(systemName: "power")
                        .font(.system(size: 13, weight: .medium))
                }
                .keyboardShortcut("q")
                .accessibilityLabel("退出 MyToken")
            }
            .padding(.horizontal, 15)
            .frame(height: 48)
        }
        .background {
            if usesLiquidGlass {
                (dark
                    ? Color(red: 15.0 / 255, green: 23.0 / 255, blue: 42.0 / 255)
                    : Color.white
                ).opacity(0.12)
            }
        }
    }

    var footerStatusColor: Color {
        if store.isRefreshing {
            return CompactPopoverPalette.brand(colorScheme)
        }
        return latestRefreshDate == nil
            ? Color.secondary.opacity(0.35)
            : CompactPopoverPalette.positive(colorScheme)
    }

    @ViewBuilder
    func updateProgressView(_ progress: Double?) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(spacing: 6) {
                Image(systemName: "arrow.down.circle")
                    .accessibilityHidden(true)
                Text("正在下载更新")
                Spacer(minLength: 4)
                if let progress {
                    Text("\(Int(progress * 100))%")
                        .monospacedDigit()
                }
            }
            if let progress {
                ProgressView(value: progress, total: 1)
            } else {
                ProgressView()
            }
        }
        .font(.system(size: 12))
        .foregroundStyle(.secondary)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(
            progress.map { "正在下载更新，已完成 \(Int($0 * 100))%" } ?? "正在下载更新"
        )
    }

    var latestRefreshDate: Date? {
        store.states.values.compactMap(\.lastSuccessAt).max()
    }

    var refreshDescription: String {
        if store.isRefreshing {
            return "正在刷新用量"
        }
        guard let latestRefreshDate else {
            return "尚未刷新"
        }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.timeZone = .current
        let calendar = Calendar.current
        if calendar.isDateInToday(latestRefreshDate) {
            formatter.dateFormat = "HH:mm"
            return "今天 \(formatter.string(from: latestRefreshDate)) 已同步"
        }
        formatter.dateFormat = "MM-dd HH:mm"
        return "\(formatter.string(from: latestRefreshDate)) 已同步"
    }

    var shortSyncDescription: String {
        if store.isRefreshing {
            return "正在同步"
        }
        guard let latestRefreshDate else {
            return "尚未同步"
        }

        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.timeZone = .current
        if Calendar.current.isDateInToday(latestRefreshDate) {
            formatter.dateFormat = "HH:mm"
            return "\(formatter.string(from: latestRefreshDate)) 同步"
        }
        formatter.dateFormat = "MM-dd HH:mm"
        return "\(formatter.string(from: latestRefreshDate)) 同步"
    }

    var refreshAccessibilityLabel: String {
        if store.isRefreshing {
            return "正在刷新用量"
        }
        guard latestRefreshDate != nil else {
            return "尚未刷新用量"
        }
        return refreshDescription
    }
}

extension AppUpdate: Identifiable {
    var id: String { version }
}

private struct PopoverScrollMetrics: Equatable {
    var contentHeight: CGFloat = 0
    var contentOffset: CGFloat = 0
}

private struct PopoverScrollMetricsKey: PreferenceKey {
    static var defaultValue = PopoverScrollMetrics()

    static func reduce(value: inout PopoverScrollMetrics, nextValue: () -> PopoverScrollMetrics) {
        value = nextValue()
    }
}

/// 滚动指标状态只留在指示器内部，滚动帧不再触发整个弹窗重算。
private struct PopoverScrollIndicatorHost: View {
    @State private var metrics = PopoverScrollMetrics()

    var body: some View {
        GeometryReader { geometry in
            ThinVerticalScrollIndicator(
                metrics: metrics,
                viewportHeight: geometry.size.height
            )
        }
        .onPreferenceChange(PopoverScrollMetricsKey.self) { metrics = $0 }
    }
}

private struct ThinVerticalScrollIndicator: View {
    let metrics: PopoverScrollMetrics
    let viewportHeight: CGFloat

    var body: some View {
        let visibleHeight = min(max(viewportHeight, 1), max(metrics.contentHeight, 1))
        let scrollRange = max(metrics.contentHeight - visibleHeight, 0)
        let thumbHeight = max(32, visibleHeight * visibleHeight / max(metrics.contentHeight, 1))
        let travelRange = max(visibleHeight - thumbHeight, 0)
        let thumbOffset = scrollRange > 0
            ? min(max(metrics.contentOffset / scrollRange, 0), 1) * travelRange
            : 0

        Capsule()
            .fill(Color.primary.opacity(0.14))
            .frame(width: 3, height: visibleHeight)
            .overlay(alignment: .top) {
                Capsule()
                    .fill(Color.primary.opacity(0.36))
                    .frame(height: thumbHeight)
                    .offset(y: thumbOffset)
            }
            .clipShape(Capsule())
            .opacity(scrollRange > 0 ? 1 : 0)
            .animation(.easeOut(duration: 0.12), value: metrics)
            .accessibilityHidden(true)
    }
}

/// 更新弹窗：玻璃模态、品牌蓝版本徽章与内嵌日志卡，深浅色随系统切换。
private struct UpdateReleasePopup: View {
    let update: AppUpdate
    let status: AppUpdateStatus
    let onCancel: () -> Void
    let onBackground: () -> Void
    let onInstall: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @State private var isReleaseLinkHovered = false
    @State private var isLaterHovered = false
    @State private var isInstallHovered = false


    private var isDark: Bool { colorScheme == .dark }
    private var accent: Color { CompactPopoverPalette.brand(colorScheme) }
    private var positive: Color { CompactPopoverPalette.positive(colorScheme) }
    private var mutedText: Color { CompactPopoverPalette.subtitle(colorScheme) }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            header
            publishedRow
            phaseContent
        }
        .padding(18)
        .frame(width: 360)
        .liquidGlassModalSurface()
    }


    private var header: some View {
        HStack(alignment: .top, spacing: 12) {
            updateIcon

            VStack(alignment: .leading, spacing: 5) {
                Text("发现新版本")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(accent)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background {
                        Capsule()
                            .fill(accent.opacity(0.12))
                    }
                    .overlay {
                        Capsule()
                            .strokeBorder(accent.opacity(0.28), lineWidth: 1)
                    }

                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text("v\(update.version)")
                        .font(.system(size: 20, weight: .bold, design: .monospaced))
                        .monospacedDigit()
                        .foregroundStyle(.primary)

                    if update.version != RoutinUsageApp.currentVersion {
                        Text("v\(RoutinUsageApp.currentVersion)")
                            .font(.system(size: 12, weight: .medium, design: .monospaced))
                            .strikethrough()
                            .foregroundStyle(mutedText)
                    }
                }
            }

            Spacer(minLength: 8)

            releaseLink
        }
    }

    private var updateIcon: some View {
        Image(systemName: "arrow.up")
            .font(.system(size: 20, weight: .bold))
            .foregroundStyle(.white)
            .frame(width: 48, height: 48)
            .background {
                RoundedRectangle(cornerRadius: PopoverVisualPolicy.cornerRadius(for: .inner), style: .continuous)
                    .fill(accent)
            }
            .accessibilityHidden(true)
    }

    private var releaseLink: some View {
        Link(destination: update.releaseURL) {
            HStack(spacing: 5) {
                Text("发布页")
                Image(systemName: "arrow.up.right")
                    .font(.system(size: 12, weight: .semibold))
            }
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(CompactPopoverPalette.chipText(colorScheme))
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background {
                RoundedRectangle(cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button), style: .continuous)
                    .fill(CompactPopoverPalette.chipFill(hovered: isReleaseLinkHovered, colorScheme))
            }
            .overlay {
                RoundedRectangle(cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button), style: .continuous)
                    .strokeBorder(CompactPopoverPalette.cardStroke(colorScheme), lineWidth: 1)
            }
        }
        .buttonStyle(.plain)
        .onHover { isReleaseLinkHovered = $0 }
        .help("打开发布页")
        .accessibilityLabel("打开 v\(update.version) 发布页")
    }

    private var publishedRow: some View {
        HStack(spacing: 6) {
            Image(systemName: "clock")
                .font(.system(size: 12))
            Text("发布时间：")
            Text(publishedText)
                .monospacedDigit()
        }
        .font(.system(size: 12))
        .foregroundStyle(mutedText)
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder
    private var phaseContent: some View {
        switch status {
        case .downloading(let progress):
            downloadingContent(progress)

        case let .autoDownloading(_, progress):
            downloadingContent(progress, isAutomatic: true)

        case .readyToInstall:
            VStack(alignment: .leading, spacing: 12) {
                Text("新版本 v\(update.version) 已下载完成，重启即可完成更新。")
                    .font(.system(size: 12))
                    .foregroundStyle(mutedText)
                notesCard
                HStack(spacing: 10) {
                    laterButton
                    installButton(title: "重启并更新")
                }
            }

        case .completed(let version):
            HStack(spacing: 8) {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundStyle(positive)
                Text("更新完成，v\(version) 正在重启")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(.primary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 8)

        case .failed(let message):
            VStack(alignment: .leading, spacing: 6) {
                Text(message)
                    .font(.system(size: 12))
                    .foregroundStyle(CompactPopoverPalette.criticalColor)
                Text("可关闭后稍后在设置里重试。")
                    .font(.system(size: 12))
                    .foregroundStyle(mutedText)
            }

        default:
            VStack(alignment: .leading, spacing: 12) {
                notesCard
                HStack(spacing: 10) {
                    laterButton
                    installButton
                }
            }
        }
    }

    private func downloadingContent(_ progress: Double?, isAutomatic: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(isAutomatic ? "正在后台自动下载更新" : "正在下载更新")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(.primary)
                Spacer(minLength: 8)
                if let progress {
                    Text("\(Int((progress * 100).rounded()))%")
                        .font(.system(size: 14, weight: .semibold, design: .monospaced))
                        .monospacedDigit()
                        .foregroundStyle(accent)
                }
            }

            ProgressView(value: progress ?? 0, total: 1)
                .progressViewStyle(.linear)
                .tint(accent)

            Text(
                isAutomatic
                    ? "下载完成后将在弹窗顶部提示重启并更新"
                    : "下载完成后将自动安装并重启 MyToken"
            )
                .font(.system(size: 12))
                .foregroundStyle(mutedText)

            HStack {
                Spacer(minLength: 8)
                ghostButton(title: "后台更新", action: onBackground)
                    .help("隐藏更新窗口，在弹窗顶部或设置页查看下载进度")
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(
            progress.map {
                isAutomatic
                    ? "正在后台自动下载更新，已完成 \(Int($0 * 100))%"
                    : "正在下载更新，已完成 \(Int($0 * 100))%"
            } ?? (isAutomatic ? "正在后台自动下载更新" : "正在下载更新")
        )
    }

    private var notesCard: some View {
        ViewThatFits(in: .vertical) {
            UpdateNotesView(notes: update.notes)
                .lineSpacing(3)
                .frame(maxWidth: .infinity, alignment: .leading)

            ScrollView(.vertical, showsIndicators: false) {
                UpdateNotesView(notes: update.notes)
                    .lineSpacing(3)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(height: 150)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            RoundedRectangle(cornerRadius: PopoverVisualPolicy.cornerRadius(for: .inner), style: .continuous)
                .fill(CompactPopoverPalette.surface(.metric, colorScheme))
        }
        .overlay {
            RoundedRectangle(cornerRadius: PopoverVisualPolicy.cornerRadius(for: .inner), style: .continuous)
                .strokeBorder(
                    CompactPopoverPalette.cardStroke(colorScheme),
                    lineWidth: 1
                )
                .allowsHitTesting(false)
        }
    }

    private var laterButton: some View {
        ghostButton(title: "稍后更新", action: onCancel, fillWidth: true)
    }

    private var installButton: some View {
        installButton(title: "立即更新")
    }

    private func installButton(title: String) -> some View {
        Button {
            onInstall()
        } label: {
            HStack(spacing: 6) {
                Image(systemName: "arrow.down")
                Text(title)
            }
            .font(.system(size: 14, weight: .semibold))
            .foregroundStyle(Color.white)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .background {
            RoundedRectangle(cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button), style: .continuous)
                .fill(accent.opacity(isInstallHovered ? 0.88 : 1))
        }
        .onHover { isInstallHovered = $0 }
        .accessibilityLabel("\(title)到 v\(update.version)")
    }

    private func ghostButton(
        title: String,
        action: @escaping () -> Void,
        fillWidth: Bool = false
    ) -> some View {
        Button {
            action()
        } label: {
            Text(title)
                .font(.system(size: 14, weight: .semibold))
                .frame(maxWidth: fillWidth ? .infinity : nil)
                .foregroundStyle(CompactPopoverPalette.chipText(colorScheme))
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .background {
            RoundedRectangle(cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button), style: .continuous)
                .fill(CompactPopoverPalette.chipFill(hovered: isLaterHovered, colorScheme))
        }
        .overlay {
            RoundedRectangle(cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button), style: .continuous)
                .strokeBorder(
                    CompactPopoverPalette.cardStroke(colorScheme),
                    lineWidth: 1
                )
        }
        .onHover { isLaterHovered = $0 }
    }

    private var publishedText: String {
        guard let publishedAt = update.publishedAt else { return "—" }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.timeZone = .current
        formatter.dateFormat = "yyyy-MM-dd HH:mm"
        return formatter.string(from: publishedAt)
    }
}

/// 底栏操作保持无边框，只在悬停时出现轻量圆形反馈。
private struct PopoverFooterActionButton<Label: View>: View {
    var action: () -> Void
    var help: String
    @ViewBuilder var label: () -> Label

    @State private var isHovered = false

    var body: some View {
        Button(action: action) {
            label()
                .foregroundStyle(isHovered ? Color.primary : Color.secondary)
                .frame(width: 28, height: 28)
                .background {
                    Circle()
                        .fill(Color.primary.opacity(isHovered ? 0.08 : 0.001))
                }
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .onHover { isHovered = $0 }
        .animation(.easeOut(duration: 0.14), value: isHovered)
        .help(help)
    }
}

/// 弹窗内统一的实色图标按钮：整个 30×30 边框区域都是点击热区，
/// 悬停时底色和描边加深，按下时再加深，给出明确的可点击反馈。
private struct GlassIconButton<Label: View>: View {
    var action: () -> Void
    var help: String
    @ViewBuilder var label: () -> Label

    @State private var isHovered = false
    @State private var isPressed = false
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.appThemeFamily) private var themeFamily
    @Environment(\.appDecoration) private var appDecoration
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    private var usesLiquidGlass: Bool {
        appDecoration == .liquidGlass && !reduceTransparency
    }

    var body: some View {
        let band = themeFamily.bandStyle(dark: colorScheme == .dark)
        return Button {
            action()
        } label: {
            label()
                .foregroundStyle(band.ink)
                .frame(width: 28, height: 28)
                .background {
                    buttonBackground(band: band)
                }
                .overlay {
                    Circle()
                        .strokeBorder(
                            usesLiquidGlass
                                ? Color.white.opacity(colorScheme == .dark ? 0.32 : 0.78)
                                : band.stroke,
                            lineWidth: 1
                        )
                }
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .simultaneousGesture(
            DragGesture(minimumDistance: 0)
                .onChanged { _ in isPressed = true }
                .onEnded { _ in isPressed = false }
        )
        .animation(.easeInOut(duration: 0.15), value: isHovered)
        .onHover { isHovered = $0 }
        .help(help)
    }

    @ViewBuilder
    private func buttonBackground(band: PopoverBandStyle) -> some View {
        let shape = Circle()
        if usesLiquidGlass {
            let dark = colorScheme == .dark
            let baseAlpha = PopoverLiquidGlassStyle.pillOpacity(dark: dark)
            let alpha = isPressed ? baseAlpha + 0.14 : (isHovered ? baseAlpha + 0.08 : baseAlpha)
            let tint = Color.white.opacity(alpha)
            if #available(macOS 26.0, *) {
                shape
                    .fill(Color.clear)
                    .glassEffect(.clear.tint(tint).interactive(), in: shape)
            } else {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(tint)
                }
            }
        } else {
            shape
                .fill(isPressed ? band.ink.opacity(0.18) : isHovered ? band.ink.opacity(0.13) : band.pill)
        }
    }
}
