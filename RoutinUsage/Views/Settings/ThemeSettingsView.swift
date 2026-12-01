import SwiftUI

/// 主题设置页：macOS 设置页的分组行布局，左侧滚动设置项，右侧固定实时预览。
struct ThemeSettingsView: View {
    @Bindable var environment: AppEnvironment
    @Bindable var settings: AppSettings

    @Environment(\.colorScheme) private var colorScheme

    init(environment: AppEnvironment) {
        self.environment = environment
        self.settings = environment.settings
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            SettingsPageHeader(
                title: "主题",
                subtitle: "外观、配色、环样式、进度条与弹窗材质"
            )
            .padding(.horizontal, SettingsDesign.pageHorizontalPadding)
            .padding(.top, SettingsDesign.pageTopPadding)

            HStack(alignment: .top, spacing: 18) {
                ScrollView {
                    VStack(alignment: .leading, spacing: SettingsDesign.sectionSpacing) {
                        appearanceSection
                        familySection
                        ringSection
                        progressSection
                        decorationSection
                    }
                    .padding(.bottom, SettingsDesign.pageBottomPadding)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }

                ThemePreviewPanel(settings: settings)
                    .frame(width: 340)
            }
            .padding(.horizontal, SettingsDesign.pageHorizontalPadding)
            .padding(.bottom, SettingsDesign.pageBottomPadding)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .onChange(of: settings.appearance) { _, appearance in
            environment.appearanceDidChange(to: appearance)
        }
    }

    private var appearanceSection: some View {
        SettingsGroup(title: "外观") {
            SettingsRow(
                systemImage: "circle.lefthalf.filled",
                title: "外观方案",
                detail: "跟随系统，或固定使用浅色、深色。"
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
            ThemeFamilySwatchGrid(
                selection: $settings.appTheme,
                dark: colorScheme == .dark
            )
            .padding(.vertical, 4)
        }
    }

    private var ringSection: some View {
        SettingsGroup(title: "环样式") {
            SettingsRow(
                systemImage: "gauge.medium",
                title: "仪表样式",
                detail: "聚焦环为 12 段刻度；进度环为连续圆弧。"
            ) {
                SettingsSegmentedControl(
                    options: AppRingStyle.allCases,
                    selection: $settings.ringStyle,
                    title: \.displayName,
                    accessibilityLabel: "环样式"
                )
            }
        }
    }

    private var progressSection: some View {
        SettingsGroup(title: "进度条样式") {
            SettingsRow(
                systemImage: "chart.bar.fill",
                title: "用量进度条",
                detail: "线条为连续进度；刻度为 12 格仪表，按占比点亮。"
            ) {
                SettingsSegmentedControl(
                    options: AppProgressStyle.allCases,
                    selection: $settings.progressStyle,
                    title: \.displayName,
                    accessibilityLabel: "进度条样式"
                )
            }
        }
    }

    private var decorationSection: some View {
        SettingsGroup(
            title: "材质",
            subtitle: "材质覆盖整个弹窗底面，内容卡片保持不透明。"
        ) {
            HStack(spacing: 8) {
                ForEach(AppDecoration.allCases) { decoration in
                    ThemeMaterialThumbnail(
                        decoration: decoration,
                        family: settings.appTheme,
                        isSelected: settings.headerDecoration == decoration,
                        palette: settings.appTheme.palette(dark: colorScheme == .dark),
                        colorScheme: colorScheme
                    ) {
                        settings.headerDecoration = decoration
                    }
                    .frame(maxWidth: .infinity)
                }
            }
            .padding(.vertical, 8)
        }
    }
}

// MARK: - 配色

private struct ThemeFamilySwatchGrid: View {
    @Binding var selection: AppThemeFamily
    let dark: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// 七套配色同处一行：列宽等分，窄宽度时一起收缩而不换行。
    private let columns = Array(
        repeating: GridItem(.flexible(), spacing: 6),
        count: AppThemeFamily.allCases.count
    )

    var body: some View {
        LazyVGrid(columns: columns, alignment: .leading, spacing: 10) {
            ForEach(AppThemeFamily.allCases) { family in
                ThemeFamilySwatch(
                    family: family,
                    isSelected: selection == family,
                    dark: dark
                ) {
                    if reduceMotion {
                        selection = family
                    } else {
                        withAnimation(.easeOut(duration: 0.14)) {
                            selection = family
                        }
                    }
                }
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 4)
    }
}

private struct ThemeFamilySwatch: View {
    let family: AppThemeFamily
    let isSelected: Bool
    let dark: Bool
    let action: () -> Void

    var body: some View {
        let palette = family.palette(dark: dark)
        let accent = palette.accent.color
        let selectionColor = palette.selectionAccent(dark: dark).color

        Button(action: action) {
            VStack(spacing: 4) {
                ZStack {
                    if isSelected {
                        Circle()
                            .stroke(selectionColor, lineWidth: 2)
                            .frame(width: 34, height: 34)
                    }

                    Circle()
                        .fill(palette.header.diagonalGradient)
                        .frame(width: 28, height: 28)
                        .overlay {
                            Circle()
                                .strokeBorder(palette.decStroke.color, lineWidth: 0.8)
                        }

                    Circle()
                        .fill(accent)
                        .frame(width: 8, height: 8)
                }
                .frame(width: 36, height: 36)

                Text(family.displayName)
                    .font(.system(
                        size: 11,
                        weight: isSelected ? .semibold : .medium
                    ))
                    .foregroundStyle(isSelected ? Color.primary : Color.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.9)
            }
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(SettingsPressFeedbackButtonStyle(pressedScale: 0.96))
        .help(family.subtitle)
        .accessibilityLabel("\(family.displayName)，\(family.subtitle)")
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }
}

// MARK: - 材质

private struct ThemeMaterialThumbnail: View {
    let decoration: AppDecoration
    let family: AppThemeFamily
    let isSelected: Bool
    let palette: AppThemePalette
    let colorScheme: ColorScheme
    let action: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let accent = palette.accent.color
        let selectionColor = palette.selectionAccent(dark: colorScheme == .dark).color

        Button {
            if reduceMotion {
                action()
            } else {
                withAnimation(.easeOut(duration: 0.14)) {
                    action()
                }
            }
        } label: {
            VStack(spacing: 5) {
                ZStack(alignment: .top) {
                    if decoration == .glass {
                        glassBackdrop
                    } else if decoration == .liquidGlass {
                        liquidGlassBackdrop
                    }

                    PopoverMaterialFill(
                        material: decoration,
                        family: family,
                        palette: palette
                    )

                    miniPopover(accent: accent)
                }
                .frame(height: 40)
                .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 6, style: .continuous)
                        .strokeBorder(
                            isSelected ? selectionColor : SettingsDesign.fieldBorder(colorScheme),
                            lineWidth: isSelected ? 2 : 1
                        )
                }

                Text(decoration.displayName)
                    .font(.system(
                        size: 11,
                        weight: isSelected ? .semibold : .medium
                    ))
                    .foregroundStyle(isSelected ? Color.primary : Color.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.9)
            }
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(SettingsPressFeedbackButtonStyle(pressedScale: 0.97))
        .help(decoration.caption)
        .accessibilityLabel(decoration.displayName)
        .accessibilityValue(decoration.caption)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }

    /// 缩略图里没有真实桌面，给毛玻璃一张中性蓝色底板示意壁纸透出。
    private var glassBackdrop: some View {
        LinearGradient(
            colors: colorScheme == .dark
                ? [
                    Color(red: 0.10, green: 0.18, blue: 0.30),
                    Color(red: 0.30, green: 0.42, blue: 0.55)
                ]
                : [
                    Color(red: 0.25, green: 0.48, blue: 0.76),
                    Color(red: 0.72, green: 0.84, blue: 0.94)
                ],
            startPoint: .topLeading,
            endPoint: .bottomTrailing
        )
    }

    /// 极透液态玻璃缩略图底板：高对比彩带直接透出，与毛玻璃明确拉开层次。
    private var liquidGlassBackdrop: some View {
        let dark = colorScheme == .dark
        return ZStack {
            LinearGradient(
                colors: dark
                    ? [
                        Color(red: 0.08, green: 0.16, blue: 0.34),
                        Color(red: 0.26, green: 0.14, blue: 0.38),
                        Color(red: 0.08, green: 0.30, blue: 0.36)
                    ]
                    : [
                        Color(red: 0.22, green: 0.74, blue: 0.97),
                        Color(red: 0.96, green: 0.45, blue: 0.71),
                        Color(red: 0.99, green: 0.88, blue: 0.28)
                    ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )

            Canvas { context, size in
                let stripeColors: [Color] = dark
                    ? [
                        Color(red: 0.22, green: 0.74, blue: 0.97).opacity(0.62),
                        Color(red: 0.96, green: 0.45, blue: 0.71).opacity(0.54),
                        Color(red: 0.20, green: 0.83, blue: 0.60).opacity(0.52)
                    ]
                    : [
                        Color(red: 0.22, green: 0.74, blue: 0.97).opacity(0.88),
                        Color(red: 0.96, green: 0.45, blue: 0.71).opacity(0.82),
                        Color(red: 0.99, green: 0.88, blue: 0.28).opacity(0.86)
                    ]
                let step: CGFloat = 12
                let span = size.width + size.height
                var x: CGFloat = -size.height
                var index = 0
                while x < span {
                    var path = Path()
                    path.move(to: CGPoint(x: x, y: size.height))
                    path.addLine(to: CGPoint(x: x + size.height, y: 0))
                    path.addLine(to: CGPoint(x: x + size.height + 6, y: 0))
                    path.addLine(to: CGPoint(x: x + 6, y: size.height))
                    path.closeSubpath()
                    context.fill(path, with: .color(stripeColors[index % stripeColors.count]))
                    x += step
                    index += 1
                }
            }
        }
    }

    private func miniPopover(accent: Color) -> some View {
        let dark = colorScheme == .dark
        let isLiquidGlass = decoration == .liquidGlass
        let cardFill = isLiquidGlass
            ? (dark ? Color(red: 0.07, green: 0.09, blue: 0.13) : Color.white)
                .opacity(dark ? 0.34 : 0.38)
            : CompactPopoverPalette.surface(.card, colorScheme)
        let cardStroke = isLiquidGlass
            ? Color.white.opacity(dark ? 0.36 : 0.85)
            : CompactPopoverPalette.cardStroke(colorScheme)
        let pillFill = isLiquidGlass
            ? Color.white.opacity(dark ? 0.35 : 0.65)
            : palette.pill.color

        return VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 2.5) {
                Circle()
                    .fill(accent)
                    .frame(width: 3.5, height: 3.5)
                Text("MyToken")
                    .font(.system(size: 7, weight: .bold))
                    .foregroundStyle(palette.ink.color)
                Spacer(minLength: 0)
                Capsule()
                    .fill(pillFill)
                    .frame(width: 12, height: 4)
            }
            .padding(.horizontal, 4)
            .padding(.top, 4)

            Spacer(minLength: 0)

            RoundedRectangle(cornerRadius: 3.5, style: .continuous)
                .fill(cardFill)
                .overlay {
                    RoundedRectangle(cornerRadius: 3.5, style: .continuous)
                        .strokeBorder(cardStroke, lineWidth: 0.8)
                }
                .frame(height: 14)
                .padding(.horizontal, 4)
                .padding(.bottom, 4)
        }
    }
}
