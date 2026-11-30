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
}

/// 轻量弹窗仿真：复用真实主题 token、背景材质与聚焦环，不依赖真实用量数据。
struct ThemePopoverPreview: View {
    var settings: AppSettings
    let palette: AppThemePalette

    @Environment(\.colorScheme) private var colorScheme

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
                if settings.headerDecoration != .glass {
                    Rectangle().fill(.regularMaterial)
                }
                PopoverMaterialFill(
                    material: settings.headerDecoration,
                    family: settings.appTheme,
                    palette: palette
                )
                .opacity(settings.headerDecoration == .glass ? 1 : 0.82)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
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

            Text("账户用量")
                .font(.system(size: 15, weight: .bold))
                .tracking(-0.2)
                .foregroundStyle(band.ink)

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
                    Capsule().fill(band.pill)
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
                Circle().fill(band.pill)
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
            RoundedRectangle(cornerRadius: 9, style: .continuous)
                .fill(cardSurface)
        }
        .overlay {
            RoundedRectangle(cornerRadius: 9, style: .continuous)
                .strokeBorder(cardBorder, lineWidth: 1)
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
                .fill(CompactPopoverPalette.surface(.metric, colorScheme))
        }
        .overlay {
            RoundedRectangle(cornerRadius: 6, style: .continuous)
                .strokeBorder(cardBorder.opacity(0.7), lineWidth: 0.8)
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
            RoundedRectangle(cornerRadius: 9, style: .continuous)
                .fill(cardSurface)
        }
        .overlay {
            RoundedRectangle(cornerRadius: 9, style: .continuous)
                .strokeBorder(cardBorder, lineWidth: 1)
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

    private var cardSurface: Color {
        CompactPopoverPalette.surface(.card, colorScheme)
    }

    private var cardBorder: Color {
        CompactPopoverPalette.cardStroke(colorScheme)
    }
}
