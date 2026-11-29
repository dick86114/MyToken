import SwiftUI

/// 主题设置页：外观、七套配色、环样式和五种票头装饰，选中立即生效。
struct ThemeSettingsView: View {
    @Bindable var environment: AppEnvironment
    @Bindable var settings: AppSettings

    @Environment(\.colorScheme) private var colorScheme

    private let familyColumns = [
        GridItem(.flexible(), spacing: 8),
        GridItem(.flexible(), spacing: 8),
        GridItem(.flexible(), spacing: 8)
    ]

    private let decorationColumns = [
        GridItem(.flexible(), spacing: 8),
        GridItem(.flexible(), spacing: 8)
    ]

    init(environment: AppEnvironment) {
        self.environment = environment
        self.settings = environment.settings
    }

    var body: some View {
        SettingsPageScroll {
            SettingsPageHeader(
                title: "主题",
                subtitle: "外观、配色、环样式与票头装饰"
            )

            appearanceSection
            familySection
            ringSection
            decorationSection
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .onChange(of: settings.appearance) { _, appearance in
            environment.appearanceDidChange(to: appearance)
        }
    }

    private var appearanceSection: some View {
        SettingsGroup(
            title: "外观",
            subtitle: "跟随系统，或固定使用浅色、深色。"
        ) {
            SettingsRow(
                systemImage: "circle.lefthalf.filled",
                title: "外观方案",
                detail: "只影响 MyToken 的窗口与菜单栏弹窗。"
            ) {
                AppAppearanceSegmentedControl(
                    selection: $settings.appearance
                )
                .accessibilityLabel("外观")
            }
        }
    }

    private var familySection: some View {
        SettingsGroup(
            title: "主题配色",
            subtitle: "票头与点缀跟随主题；卡片主体保持中性，绿、琥珀、红只表示用量状态。"
        ) {
            LazyVGrid(columns: familyColumns, spacing: 8) {
                ForEach(AppThemeFamily.allCases) { family in
                    ThemeFamilyTile(
                        family: family,
                        isSelected: settings.appTheme == family,
                        dark: colorScheme == .dark
                    ) {
                        settings.appTheme = family
                    }
                }
            }
            .padding(.vertical, 6)
        }
    }

    private var ringSection: some View {
        SettingsGroup(
            title: "环样式",
            subtitle: "弹窗里的用量仪表在聚焦环与进度环之间切换。"
        ) {
            HStack(alignment: .top, spacing: 8) {
                ForEach(AppRingStyle.allCases) { style in
                    RingStyleTile(
                        style: style,
                        isSelected: settings.ringStyle == style,
                        palette: settings.appTheme.palette(dark: colorScheme == .dark)
                    ) {
                        settings.ringStyle = style
                    }
                }
            }
            .padding(.vertical, 6)
        }
    }

    private var decorationSection: some View {
        SettingsGroup(
            title: "票头装饰",
            subtitle: "装饰只画在票头区域，内容卡片保持干净。"
        ) {
            LazyVGrid(columns: decorationColumns, spacing: 8) {
                ForEach(AppDecoration.allCases) { decoration in
                    DecorationTile(
                        decoration: decoration,
                        isSelected: settings.headerDecoration == decoration,
                        palette: settings.appTheme.palette(dark: colorScheme == .dark),
                        colorScheme: colorScheme
                    ) {
                        settings.headerDecoration = decoration
                    }
                }
            }
            .padding(.vertical, 6)
        }
    }
}

// MARK: - 配色

private struct ThemeFamilyTile: View {
    let family: AppThemeFamily
    let isSelected: Bool
    let dark: Bool
    let action: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let palette = family.palette(dark: dark)
        let accent = palette.accent.color

        Button {
            if reduceMotion {
                action()
            } else {
                withAnimation(.easeOut(duration: 0.16)) {
                    action()
                }
            }
        } label: {
            VStack(spacing: 7) {
                ZStack {
                    Circle()
                        .fill(palette.header.diagonalGradient)
                    Circle()
                        .strokeBorder(palette.decStroke.color, lineWidth: 1)
                    Circle()
                        .fill(accent)
                        .frame(width: 13, height: 13)
                        .overlay {
                            Circle()
                                .strokeBorder(palette.rim.color, lineWidth: 1)
                        }
                }
                .frame(width: 44, height: 44)

                Text(family.displayName)
                    .font(.system(
                        size: 11,
                        weight: isSelected ? .semibold : .medium
                    ))
                    .foregroundStyle(isSelected ? Color.primary : Color.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 10)
            .background {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(isSelected ? accent.opacity(0.10) : Color.primary.opacity(0.03))
            }
            .overlay {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(
                        isSelected ? accent : SettingsDesign.fieldBorder(colorScheme),
                        lineWidth: isSelected ? 2 : 1
                    )
            }
            .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(SettingsPressFeedbackButtonStyle())
        .help(family.subtitle)
        .accessibilityLabel("\(family.displayName)，\(family.subtitle)")
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }
}

// MARK: - 环样式

private struct RingStyleTile: View {
    let style: AppRingStyle
    let isSelected: Bool
    let palette: AppThemePalette
    let action: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let accent = palette.accent.color

        Button {
            if reduceMotion {
                action()
            } else {
                withAnimation(.easeOut(duration: 0.16)) {
                    action()
                }
            }
        } label: {
            VStack(spacing: 7) {
                ringPreview
                    .frame(width: 46, height: 46)

                Text(style.displayName)
                    .font(.system(
                        size: 12,
                        weight: isSelected ? .semibold : .medium
                    ))
                    .foregroundStyle(isSelected ? Color.primary : Color.secondary)

                Text(style.caption)
                    .font(.system(size: 10))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 10)
            .background {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(isSelected ? accent.opacity(0.10) : Color.primary.opacity(0.03))
            }
            .overlay {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(
                        isSelected ? accent : SettingsDesign.fieldBorder(colorScheme),
                        lineWidth: isSelected ? 2 : 1
                    )
            }
            .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(SettingsPressFeedbackButtonStyle())
        .accessibilityLabel(style.displayName)
        .accessibilityValue(style.caption)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }

    @ViewBuilder
    private var ringPreview: some View {
        switch style {
        case .focus:
            FocusRingGauge(
                percent: 62,
                tone: .normal,
                size: 46,
                accent: palette.ringNormal(dark: colorScheme == .dark).color
            )
        case .progress:
            ProgressRingPreview(
                percent: 62,
                color: palette.ringNormal(dark: colorScheme == .dark).color,
                track: palette.progressTrack(dark: colorScheme == .dark).color,
                size: 46
            )
        }
    }
}

private struct ProgressRingPreview: View {
    let percent: Double
    let color: Color
    let track: Color
    let size: CGFloat

    var body: some View {
        ZStack {
            Circle()
                .stroke(track, lineWidth: size * 0.09)
            Circle()
                .trim(from: 0, to: CGFloat(min(max(percent, 0), 100) / 100))
                .stroke(
                    color,
                    style: StrokeStyle(lineWidth: size * 0.09, lineCap: .round)
                )
                .rotationEffect(.degrees(-90))
            Text("\(Int(percent.rounded()))%")
                .font(.system(size: size * 0.26, weight: .bold, design: .monospaced))
                .monospacedDigit()
                .foregroundStyle(.primary)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

// MARK: - 装饰

private struct DecorationTile: View {
    let decoration: AppDecoration
    let isSelected: Bool
    let palette: AppThemePalette
    let colorScheme: ColorScheme
    let action: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let accent = palette.accent.color

        Button {
            if reduceMotion {
                action()
            } else {
                withAnimation(.easeOut(duration: 0.16)) {
                    action()
                }
            }
        } label: {
            VStack(spacing: 6) {
                decorationPreview

                Text(decoration.displayName)
                    .font(.system(
                        size: 11,
                        weight: isSelected ? .semibold : .medium
                    ))
                    .foregroundStyle(isSelected ? Color.primary : Color.secondary)
            }
            .padding(6)
            .frame(maxWidth: .infinity)
            .background {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(isSelected ? accent.opacity(0.10) : Color.primary.opacity(0.03))
            }
            .overlay {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(
                        isSelected ? accent : SettingsDesign.fieldBorder(colorScheme),
                        lineWidth: isSelected ? 2 : 1
                    )
            }
            .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(SettingsPressFeedbackButtonStyle())
        .help(decoration.caption)
        .accessibilityLabel(decoration.displayName)
        .accessibilityValue(decoration.caption)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }

    private var decorationPreview: some View {
        VStack(spacing: 4) {
            HStack(spacing: 4) {
                Circle()
                    .fill(palette.accent.color)
                    .frame(width: 6, height: 6)
                Text("MyToken")
                    .font(.system(size: 8, weight: .bold))
                    .foregroundStyle(palette.ink.color)
                Spacer(minLength: 0)
                Capsule()
                    .fill(palette.pill.color)
                    .frame(width: 24, height: 7)
            }

            miniCard(height: 15)
            miniCard(height: 11)
        }
        .padding(.horizontal, 9)
        .padding(.top, 8)
        .padding(.bottom, 7)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background {
            ZStack(alignment: .top) {
                palette.wash.verticalGradient
                HeaderDecorationView(decoration: decoration, palette: palette)
                    .frame(height: 56)
                    .frame(maxWidth: .infinity)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
        .frame(height: 86)
        .accessibilityHidden(true)
    }

    private func miniCard(height: CGFloat) -> some View {
        RoundedRectangle(cornerRadius: 4, style: .continuous)
            .fill(CompactPopoverPalette.surface(.card, colorScheme))
            .frame(height: height)
            .overlay {
                RoundedRectangle(cornerRadius: 4, style: .continuous)
                    .strokeBorder(palette.decStroke.color.opacity(0.5), lineWidth: 0.6)
            }
    }
}
