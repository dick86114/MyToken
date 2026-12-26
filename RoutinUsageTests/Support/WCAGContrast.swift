import Foundation
@testable import RoutinUsage

/// 测试用 WCAG 2.x 相对亮度与对比度计算（不透明 sRGB token）。
enum WCAGContrast {
    static func ratio(_ foreground: ThemeColor, over background: ThemeColor) -> Double {
        let foregroundLuminance = relativeLuminance(foreground)
        let backgroundLuminance = relativeLuminance(background)
        let lighter = max(foregroundLuminance, backgroundLuminance)
        let darker = min(foregroundLuminance, backgroundLuminance)
        return (lighter + 0.05) / (darker + 0.05)
    }

    static func relativeLuminance(_ color: ThemeColor) -> Double {
        func channel(_ value: Double) -> Double {
            value <= 0.03928
                ? value / 12.92
                : pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(color.red)
            + 0.7152 * channel(color.green)
            + 0.0722 * channel(color.blue)
    }
}
