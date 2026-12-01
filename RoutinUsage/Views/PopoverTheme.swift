import SwiftUI

// MARK: - 主题环境注入

private struct AppThemeFamilyKey: EnvironmentKey {
    static let defaultValue: AppThemeFamily = .standard
}

private struct AppRingStyleKey: EnvironmentKey {
    static let defaultValue: AppRingStyle = .focus
}

private struct AppDecorationKey: EnvironmentKey {
    static let defaultValue: AppDecoration = .none
}

private struct AppProgressStyleKey: EnvironmentKey {
    static let defaultValue: AppProgressStyle = .line
}

extension EnvironmentValues {
    var appThemeFamily: AppThemeFamily {
        get { self[AppThemeFamilyKey.self] }
        set { self[AppThemeFamilyKey.self] = newValue }
    }

    var appRingStyle: AppRingStyle {
        get { self[AppRingStyleKey.self] }
        set { self[AppRingStyleKey.self] = newValue }
    }

    var appDecoration: AppDecoration {
        get { self[AppDecorationKey.self] }
        set { self[AppDecorationKey.self] = newValue }
    }

    var appProgressStyle: AppProgressStyle {
        get { self[AppProgressStyleKey.self] }
        set { self[AppProgressStyleKey.self] = newValue }
    }
}

/// 票头文字/控件的主题色。
struct PopoverBandStyle {
    let palette: AppThemePalette

    var ink: Color { palette.ink.color }
    var sub: Color { palette.sub.color }
    var pill: Color { palette.pill.color }
    var solid: Color { palette.solid.color }
    var accent: Color { palette.accent.color }
    var stroke: Color { palette.ink.color.opacity(0.12) }
}

extension AppThemeFamily {
    func bandStyle(dark: Bool) -> PopoverBandStyle {
        PopoverBandStyle(palette: palette(dark: dark))
    }
}

// MARK: - 弹窗 wash 背景

/// 整条弹窗使用一张主题 wash：顶部实色渐变到底部中性色，并按设置叠加背景材质。
/// 非降低透明度时叠加系统材质模糊，wash / 纹理以 80% 不透明度覆盖，让壁纸隐约透出。
private struct ThemePopoverBackgroundModifier: ViewModifier {
    let family: AppThemeFamily
    let material: AppDecoration

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    @ViewBuilder
    func body(content: Content) -> some View {
        let palette = family.palette(dark: colorScheme == .dark)

        if reduceTransparency {
            content
                .background {
                    PopoverMaterialFill(
                        material: material,
                        family: family,
                        palette: palette
                    )
                    .ignoresSafeArea()
                }
        } else if material == .glass || material == .liquidGlass {
            content
                .background {
                    PopoverMaterialFill(
                        material: material,
                        family: family,
                        palette: palette,
                        glassBackdrop: .system
                    )
                    .ignoresSafeArea()
                }
        } else {
            content
                .background {
                    ZStack {
                        Rectangle()
                            .fill(.regularMaterial)
                        PopoverMaterialFill(
                            material: material,
                            family: family,
                            palette: palette
                        )
                        .opacity(0.8)
                    }
                    .ignoresSafeArea()
                }
        }
    }
}

extension View {
    func themePopoverBackground(
        _ family: AppThemeFamily,
        material: AppDecoration = .none
    ) -> some View {
        modifier(ThemePopoverBackgroundModifier(family: family, material: material))
    }
}
