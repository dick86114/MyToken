import AppKit
import SwiftUI

/// 主题设置页右侧的实时预览面板：小型弹窗随外观、配色、环样式与装饰立即更新。
struct ThemePreviewPanel: View {
    var settings: AppSettings

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        SettingsPanel(title: "实时预览", systemImage: "eye") {
            VStack(alignment: .leading, spacing: 10) {
                desktopPlate

                HStack(spacing: 5) {
                    Text(settings.appTheme.displayName)
                        .font(.system(size: 11, weight: .semibold))
                    Text("·")
                        .foregroundStyle(.tertiary)
                    Text(settings.ringStyle.displayName)
                        .font(.system(size: 10.5))
                        .foregroundStyle(.secondary)
                    Text("·")
                        .foregroundStyle(.tertiary)
                    Text(settings.headerDecoration.displayName)
                        .font(.system(size: 10.5))
                        .foregroundStyle(.secondary)
                    Text("·")
                        .foregroundStyle(.tertiary)
                    Text(settings.progressStyle.displayName)
                        .font(.system(size: 10.5))
                        .foregroundStyle(.secondary)
                }
                .lineLimit(1)
                .minimumScaleFactor(0.8)

                Text("在设置里切换选项，这里会立即更新。")
                    .font(SettingsTypography.caption)
                    .foregroundStyle(.tertiary)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("实时预览")
    }

    private var desktopPlate: some View {
        let dark = colorScheme == .dark
        let palette = settings.appTheme.palette(dark: dark)

        return ZStack {
            if settings.headerDecoration == .liquidGlass {
                liquidGlassDesktopBackdrop(dark: dark)
            } else {
                LinearGradient(
                    colors: dark
                        ? [
                            Color(red: 0.13, green: 0.15, blue: 0.19),
                            Color(red: 0.055, green: 0.07, blue: 0.09)
                        ]
                        : [
                            Color(red: 0.86, green: 0.90, blue: 0.95),
                            Color(red: 0.83, green: 0.87, blue: 0.92)
                        ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            }

            ThemePopoverPreview(settings: settings, palette: palette)
                .frame(width: 276)
                .padding(.vertical, 12)
        }
        .frame(height: 332)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.07), lineWidth: 1)
        }
        .accessibilityHidden(true)
    }

    /// 极透液态玻璃预览底板：高辨识流体色块与斜向彩带，让实时预览直接呈现透出与高光层次。
    private func liquidGlassDesktopBackdrop(dark: Bool) -> some View {
        ZStack {
            LinearGradient(
                colors: dark
                    ? [
                        Color(red: 0.04, green: 0.09, blue: 0.20),
                        Color(red: 0.10, green: 0.12, blue: 0.26),
                        Color(red: 0.15, green: 0.07, blue: 0.22)
                    ]
                    : [
                        Color(red: 0.80, green: 0.90, blue: 1.00),
                        Color(red: 0.91, green: 0.87, blue: 1.00),
                        Color(red: 1.00, green: 0.85, blue: 0.93)
                    ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )

            Circle()
                .fill(Color(red: 0.23, green: 0.51, blue: 0.96).opacity(dark ? 0.55 : 0.45))
                .frame(width: 170, height: 170)
                .offset(x: -75, y: -70)
                .blur(radius: 18)

            Circle()
                .fill(Color(red: 0.93, green: 0.28, blue: 0.60).opacity(dark ? 0.48 : 0.40))
                .frame(width: 160, height: 160)
                .offset(x: 85, y: -55)
                .blur(radius: 18)

            Circle()
                .fill(Color(red: 0.08, green: 0.72, blue: 0.65).opacity(dark ? 0.45 : 0.36))
                .frame(width: 180, height: 180)
                .offset(x: 45, y: 95)
                .blur(radius: 20)

            Circle()
                .fill(Color(red: 0.22, green: 0.74, blue: 0.97).opacity(dark ? 0.82 : 0.74))
                .frame(width: 46, height: 46)
                .offset(x: -94, y: -82)

            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(Color(red: 0.96, green: 0.45, blue: 0.71).opacity(dark ? 0.78 : 0.70))
                .frame(width: 48, height: 48)
                .offset(x: 92, y: 84)
        }
    }
}

/// 轻量弹窗仿真：复用真实主题 token、背景材质与聚焦环，不依赖真实用量数据。
struct ThemePopoverPreview: View {
    var settings: AppSettings
    let palette: AppThemePalette

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var previewLightPoint = PopoverLiquidGlassRimOverlay.defaultLightPoint
    @State private var previewSize: CGSize = .zero

    var body: some View {
        VStack(spacing: 0) {
            header

            VStack(spacing: 6) {
                metricCard
                balanceCard
            }
            .padding(.horizontal, 9)
            .padding(.vertical, 8)

            footer
        }
        .background {
            ZStack {
                if settings.headerDecoration != .glass && settings.headerDecoration != .liquidGlass {
                    Rectangle().fill(.regularMaterial)
                }
                PopoverMaterialFill(
                    material: settings.headerDecoration,
                    family: settings.appTheme,
                    palette: palette,
                    liquidGlassLightPoint: isLiquidGlass ? previewLightPoint : nil
                )
                .opacity(
                    settings.headerDecoration == .glass || settings.headerDecoration == .liquidGlass
                        ? 1
                        : 0.82
                )
                GeometryReader { geometry in
                    Color.clear
                        .onAppear { previewSize = geometry.size }
                        .onChange(of: geometry.size) { _, newSize in
                            previewSize = newSize
                        }
                }
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .onContinuousHover(coordinateSpace: .local) { phase in
            guard isLiquidGlass, !reduceMotion else { return }
            switch phase {
            case .active(let location):
                guard previewSize.width > 1, previewSize.height > 1 else { return }
                let x = min(max(location.x / previewSize.width, 0), 1)
                let y = min(max(location.y / previewSize.height, 0), 1)
                previewLightPoint = UnitPoint(x: x, y: y)
            case .ended:
                withAnimation(.spring(response: 0.45, dampingFraction: 0.85)) {
                    previewLightPoint = PopoverLiquidGlassRimOverlay.defaultLightPoint
                }
            }
        }
        .overlay {
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(
                    colorScheme == .dark
                        ? Color.white.opacity(0.10)
                        : Color.black.opacity(0.08),
                    lineWidth: 1
                )
        }
        .shadow(
            color: .black.opacity(colorScheme == .dark ? 0.45 : 0.18),
            radius: 12,
            y: 6
        )
        .environment(\.appThemeFamily, settings.appTheme)
        .environment(\.appRingStyle, settings.ringStyle)
        .environment(\.appDecoration, settings.headerDecoration)
        .environment(\.appProgressStyle, settings.progressStyle)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            "弹窗预览，\(settings.appTheme.displayName)，\(settings.ringStyle.displayName)，\(settings.headerDecoration.displayName)，\(settings.progressStyle.displayName)"
        )
    }

    private var band: PopoverBandStyle {
        PopoverBandStyle(palette: palette)
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 4) {
                Image(nsImage: NSImage(named: "PopoverColorBrandLogo") ?? NSApp.applicationIconImage)
                    .resizable()
                    .interpolation(.high)
                    .scaledToFit()
                    .frame(width: 14, height: 14)

                Text("MyToken")
                    .font(.system(size: 9, weight: .semibold))
                    .foregroundStyle(band.ink)

                Spacer(minLength: 0)

                previewPill(systemImage: "rectangle.stack")
                previewPill(systemImage: "gearshape")
            }

            HStack(spacing: 4) {
                Circle()
                    .fill(CompactPopoverPalette.positive(colorScheme))
                    .frame(width: 4, height: 4)

                Text("3 个账户 · 20:04 同步")
                    .font(.system(size: 7.5, weight: .medium))
                    .foregroundStyle(band.sub)
                    .lineLimit(1)

                Spacer(minLength: 0)

                HStack(spacing: 2) {
                    Text("全部")
                        .font(.system(size: 7, weight: .semibold))
                    Image(systemName: "chevron.down")
                        .font(.system(size: 5, weight: .semibold))
                }
                .foregroundStyle(band.ink)
                .padding(.horizontal, 5)
                .padding(.vertical, 2)
                .background {
                    Capsule().fill(pillFill)
                }
                .overlay {
                    if isLiquidGlass {
                        Capsule().strokeBorder(pillStroke, lineWidth: 0.8)
                    }
                }
            }
        }
        .padding(.horizontal, 9)
        .padding(.top, 8)
        .padding(.bottom, 7)
    }

    private func previewPill(systemImage: String) -> some View {
        Image(systemName: systemImage)
            .font(.system(size: 6.5, weight: .semibold))
            .foregroundStyle(band.ink)
            .frame(width: 14, height: 14)
            .background {
                Circle().fill(pillFill)
            }
            .overlay {
                if isLiquidGlass {
                    Circle().strokeBorder(pillStroke, lineWidth: 0.8)
                }
            }
    }

    private var metricCard: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(spacing: 5) {
                ProviderLogoBadge(providerID: .glm, size: 16, cornerRadius: 5)

                VStack(alignment: .leading, spacing: 0) {
                    HStack(spacing: 3) {
                        Text("GLM 主号")
                            .font(.system(size: 9, weight: .semibold))
                        Circle()
                            .fill(CompactPopoverPalette.positive(colorScheme))
                            .frame(width: 3.5, height: 3.5)
                    }

                    Text("GLM · Coding Plan")
                        .font(.system(size: 7))
                        .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
                }

                Spacer(minLength: 0)

                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 7, weight: .semibold))
                    .foregroundStyle(.secondary)
            }

            HStack(spacing: 5) {
                previewMetric(title: "5 小时", percent: 61)
                previewMetric(title: "周", percent: 34)
            }

            UsageMetricProgressBar(percent: 61, height: 3)
                .padding(.top, 1)
        }
        .padding(7)
        .background {
            previewCardFill(shape: RoundedRectangle(cornerRadius: cardCornerRadius, style: .continuous))
        }
        .overlay {
            previewCardBorder(shape: RoundedRectangle(cornerRadius: cardCornerRadius, style: .continuous))
        }
    }

    private func previewMetric(title: String, percent: Double) -> some View {
        HStack(spacing: 4) {
            previewGauge(percent: percent)

            VStack(alignment: .leading, spacing: 0) {
                Text(title)
                    .font(.system(size: 7.5, weight: .semibold))
                    .foregroundStyle(.primary)
                Text("2 小时后重置")
                    .font(.system(size: 6))
                    .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
                    .lineLimit(1)
            }

            Spacer(minLength: 0)
        }
        .padding(.horizontal, 5)
        .padding(.vertical, 4)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            RoundedRectangle(cornerRadius: 6, style: .continuous)
                .fill(metricTileSurface)
        }
        .overlay {
            RoundedRectangle(cornerRadius: 6, style: .continuous)
                .strokeBorder(
                    isLiquidGlass
                        ? Color.white.opacity(colorScheme == .dark ? 0.14 : 0.55)
                        : cardBorder.opacity(0.7),
                    lineWidth: 0.8
                )
        }
    }

    private func previewGauge(percent: Double) -> some View {
        let side: CGFloat = 26
        let accent = palette.ringNormal(dark: colorScheme == .dark).color

        return ZStack {
            switch settings.ringStyle {
            case .focus:
                FocusRingGauge(
                    percent: percent,
                    tone: .normal,
                    size: side,
                    accent: accent
                )
            case .progress:
                Circle()
                    .stroke(
                        palette.progressTrack(dark: colorScheme == .dark).color,
                        lineWidth: 2.4
                    )
                Circle()
                    .trim(from: 0, to: CGFloat(min(max(percent, 0), 100) / 100))
                    .stroke(
                        accent,
                        style: StrokeStyle(lineWidth: 2.4, lineCap: .round)
                    )
                    .rotationEffect(.degrees(-90))
            }

            Text("\(Int(percent.rounded()))%")
                .font(.system(size: 6.5, weight: .bold, design: .monospaced))
                .monospacedDigit()
                .foregroundStyle(.primary)
        }
        .frame(width: side, height: side)
    }

    private var balanceCard: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 5) {
                ProviderLogoBadge(providerID: .deepseek, size: 16, cornerRadius: 5)

                VStack(alignment: .leading, spacing: 0) {
                    Text("DeepSeek 主号")
                        .font(.system(size: 9, weight: .semibold))
                    Text("DeepSeek · API 余额 · CNY")
                        .font(.system(size: 7))
                        .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
                }

                Spacer(minLength: 0)

                Circle()
                    .fill(CompactPopoverPalette.positive(colorScheme))
                    .frame(width: 3.5, height: 3.5)
            }

            Text("¥18.42")
                .font(.system(size: 14, weight: .bold, design: .monospaced))
                .monospacedDigit()
                .foregroundStyle(CompactPopoverPalette.positive(colorScheme))
        }
        .padding(7)
        .background {
            previewCardFill(shape: RoundedRectangle(cornerRadius: cardCornerRadius, style: .continuous))
        }
        .overlay {
            previewCardBorder(shape: RoundedRectangle(cornerRadius: cardCornerRadius, style: .continuous))
        }
    }

    private var footer: some View {
        HStack(spacing: 4) {
            Circle()
                .fill(CompactPopoverPalette.positive(colorScheme))
                .frame(width: 3.5, height: 3.5)

            Text("今天 20:04 已同步")
                .font(.system(size: 6.5, weight: .medium))
                .foregroundStyle(CompactPopoverPalette.subtitle(colorScheme))
                .lineLimit(1)

            Spacer(minLength: 0)

            Image(systemName: "arrow.clockwise")
                .font(.system(size: 7, weight: .medium))
                .foregroundStyle(.secondary)
            Image(systemName: "power")
                .font(.system(size: 7, weight: .medium))
                .foregroundStyle(.secondary)
        }
        .padding(.horizontal, 9)
        .padding(.vertical, 6)
        .overlay(alignment: .top) {
            Rectangle()
                .fill(cardBorder)
                .frame(height: 1)
        }
    }

    private var isLiquidGlass: Bool {
        settings.headerDecoration == .liquidGlass
    }

    private var cardCornerRadius: CGFloat {
        isLiquidGlass ? 10 : 9
    }

    private var pillFill: Color {
        guard isLiquidGlass else { return band.pill }
        let dark = colorScheme == .dark
        return Color.white.opacity(PopoverLiquidGlassStyle.pillOpacity(dark: dark))
    }

    private var pillStroke: Color {
        Color.white.opacity(colorScheme == .dark ? 0.32 : 0.78)
    }

    private var metricTileSurface: Color {
        let base = CompactPopoverPalette.surface(.metric, colorScheme)
        guard isLiquidGlass else { return base }
        return base.opacity(PopoverLiquidGlassStyle.metricTileOpacity(dark: colorScheme == .dark))
    }

    private var cardSurface: Color {
        guard isLiquidGlass else {
            return CompactPopoverPalette.surface(.card, colorScheme)
        }
        let dark = colorScheme == .dark
        return (dark
            ? Color(red: 16.0 / 255, green: 20.0 / 255, blue: 28.0 / 255)
            : Color.white
        ).opacity(PopoverLiquidGlassStyle.cardOpacity(dark: dark))
    }

    private var cardBorder: Color {
        guard isLiquidGlass else {
            return CompactPopoverPalette.cardStroke(colorScheme)
        }
        return Color.white.opacity(colorScheme == .dark ? 0.28 : 0.80)
    }

    private var liquidGlassPreviewBorder: LinearGradient {
        let dark = colorScheme == .dark
        return LinearGradient(
            stops: [
                .init(color: Color.white.opacity(dark ? 0.34 : 0.86), location: 0),
                .init(color: Color.white.opacity(dark ? 0.18 : 0.58), location: 0.5),
                .init(color: Color.white.opacity(dark ? 0.26 : 0.76), location: 1)
            ],
            startPoint: .topLeading,
            endPoint: .bottomTrailing
        )
    }

    @ViewBuilder
    private func previewCardFill(shape: RoundedRectangle) -> some View {
        if isLiquidGlass {
            let dark = colorScheme == .dark
            ZStack {
                shape.fill(.thinMaterial)
                shape.fill(cardSurface)
            }
            .clipShape(shape)
            .shadow(
                color: (dark
                    ? Color.black
                    : Color(red: 15.0 / 255, green: 23.0 / 255, blue: 42.0 / 255)
                ).opacity(dark ? 0.20 : 0.08),
                radius: 6,
                y: 3
            )
        } else {
            shape.fill(cardSurface)
        }
    }

    @ViewBuilder
    private func previewCardBorder(shape: RoundedRectangle) -> some View {
        if isLiquidGlass {
            shape.strokeBorder(liquidGlassPreviewBorder, lineWidth: 0.9)
        } else {
            shape.strokeBorder(cardBorder, lineWidth: 1)
        }
    }
}
