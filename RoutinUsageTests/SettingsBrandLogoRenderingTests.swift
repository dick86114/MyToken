import AppKit
import SwiftUI
import XCTest
@testable import RoutinUsage

/// 设置窗口左上角品牌 Logo 的外观回归测试。
///
/// 根因：`Image(nsImage: NSImage(named: "PopoverColorBrandLogo"))` 不走 SwiftUI 的资源解析：
/// 它忽略环境的 `colorScheme`，在设置窗口这类会被缓存复用的视图层级里，外观切换后也不会
/// 重新解析 Assets 里的浅/深变体（深色下打开设置后切回浅色，Logo 仍是白色字形，
/// 落在浅色侧栏上几乎看不见）。改用 `Image("PopoverColorBrandLogo")` 后由 SwiftUI 按窗口外观解析变体。
final class SettingsBrandLogoRenderingTests: XCTestCase {
    private let scale: CGFloat = 2
    /// 侧栏要按真实高度渲染：高度不足时 SwiftUI 会压缩品牌行与导航行，Logo 框位置随之偏移。
    private let sidebarSize = CGSize(width: 220, height: 400)
    /// 侧栏品牌行 Logo 的像素框（侧栏坐标，pt）：左内边距 16 + 顶部内边距 14，尺寸 28×28。
    private let logoBox = CGRect(x: 16, y: 14, width: 28, height: 28)
    /// 品牌行右侧的空白侧栏区域，用来取背景亮度基准。
    private let backdropBox = CGRect(x: 150, y: 14, width: 50, height: 28)

    private struct RenderedSidebar {
        let logoLuminances: [CGFloat]
        let backdropLuminance: CGFloat
        /// Logo 框内明显偏离背景的像素数。
        var inkCount: Int { logoLuminances.filter { abs($0 - backdropLuminance) > 0.2 }.count }
        var inkMean: CGFloat {
            let ink = logoLuminances.filter { abs($0 - backdropLuminance) > 0.2 }
            guard !ink.isEmpty else { return backdropLuminance }
            return ink.reduce(0, +) / CGFloat(ink.count)
        }
        /// 与背景同向（看不清）的墨迹像素数：背景偏亮时的亮像素、背景偏暗时的暗像素。
        var invisibleInkCount: Int {
            if backdropLuminance > 0.5 {
                return logoLuminances.filter { $0 - backdropLuminance > 0.2 }.count
            }
            return logoLuminances.filter { backdropLuminance - $0 > 0.2 }.count
        }
    }

    /// 把应用级外观钉在浅色：这样无论测试机当前是浅色还是深色，
    /// 退回 `Image(nsImage:)` 的实现都无法靠「进程外观恰好与目标外观一致」蒙混过关。
    private func withPinnedLightAppAppearance<T>(_ body: () throws -> T) rethrows -> T {
        let previous = NSApp.appearance
        NSApp.appearance = NSAppearance(named: .aqua)
        defer { NSApp.appearance = previous }
        return try body()
    }

    /// 侧栏底板：半透明材质窗口的近似中性底色，或「减少透明度」时的不透明窗口色。
    private enum Backdrop {
        case translucent
        case opaqueWindow

        func color(for scheme: ColorScheme) -> Color {
            switch self {
            case .translucent:
                return scheme == .dark
                    ? Color(red: 0.11, green: 0.12, blue: 0.14)
                    : Color(red: 0.93, green: 0.94, blue: 0.96)
            case .opaqueWindow:
                return CompactPopoverPalette.opaqueWindow(scheme)
            }
        }
    }

    @MainActor
    private func renderSidebar(
        scheme: ColorScheme,
        backdrop: Backdrop = .translucent
    ) throws -> RenderedSidebar {
        let content = ZStack(alignment: .topLeading) {
            backdrop.color(for: scheme)
            SettingsSidebar(selection: .constant(.credentials))
        }
        .frame(width: sidebarSize.width, height: sidebarSize.height)
        .environment(\.colorScheme, scheme)

        let renderer = ImageRenderer(content: content)
        renderer.scale = scale
        let cgImage = try XCTUnwrap(renderer.cgImage, "侧栏应能渲染出位图")
        // 自己把位图画进 sRGB 上下文再按行读像素：第 0 行就是画面最上面一行，坐标不依赖 AppKit 的翻转约定。
        let width = cgImage.width
        let height = cgImage.height
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        let colorSpace = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(
                data: buffer.baseAddress,
                width: width,
                height: height,
                bitsPerComponent: 8,
                bytesPerRow: width * 4,
                space: colorSpace,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else {
                return false
            }
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        XCTAssertTrue(drawn, "应能创建 sRGB 位图上下文")

        func luminance(in box: CGRect) throws -> [CGFloat] {
            var values: [CGFloat] = []
            for y in Int(box.minY * scale)..<Int(box.maxY * scale) {
                for x in Int(box.minX * scale)..<Int(box.maxX * scale) {
                    let offset = (y * width + x) * 4
                    let red = CGFloat(pixels[offset]) / 255
                    let green = CGFloat(pixels[offset + 1]) / 255
                    let blue = CGFloat(pixels[offset + 2]) / 255
                    values.append(0.2126 * red + 0.7152 * green + 0.0722 * blue)
                }
            }
            return values
        }

        let backdropValues = try luminance(in: backdropBox)
        let backdropLuminance = backdropValues.reduce(0, +) / CGFloat(backdropValues.count)
        return RenderedSidebar(
            logoLuminances: try luminance(in: logoBox),
            backdropLuminance: backdropLuminance
        )
    }

    /// Logo 必须与侧栏背景形成足够对比，且没有与背景同向的「看不清」像素。
    private func assertLogoIsLegible(
        _ rendered: RenderedSidebar,
        scheme: ColorScheme,
        context: String,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        XCTAssertGreaterThan(
            rendered.inkCount, 80,
            "\(context)：Logo 框内应有可见字形",
            file: file, line: line
        )
        XCTAssertEqual(
            rendered.invisibleInkCount, 0,
            "\(context)：Logo 不应出现与背景同色的字形（反色错误）",
            file: file, line: line
        )
        if scheme == .dark {
            XCTAssertGreaterThan(
                rendered.inkMean - rendered.backdropLuminance, 0.35,
                "\(context)：深色外观应使用浅色字形",
                file: file, line: line
            )
        } else {
            XCTAssertGreaterThan(
                rendered.backdropLuminance - rendered.inkMean, 0.35,
                "\(context)：浅色外观应使用深色字形",
                file: file, line: line
            )
        }
    }

    @MainActor
    func test设置侧栏品牌Logo在浅色与深色外观下使用对应变体() throws {
        try withPinnedLightAppAppearance {
            for scheme in [ColorScheme.light, .dark] {
                let rendered = try renderSidebar(scheme: scheme)
                assertLogoIsLegible(rendered, scheme: scheme, context: "外观 \(scheme)")
            }
        }
    }

    /// 「减少透明度」开启时侧栏改用不透明窗口色做底板：Logo 仍要取对应外观的变体。
    @MainActor
    func test设置侧栏品牌Logo在不透明窗口底板下仍使用对应变体() throws {
        try withPinnedLightAppAppearance {
            for scheme in [ColorScheme.light, .dark] {
                let opaque = try renderSidebar(scheme: scheme, backdrop: .opaqueWindow)
                assertLogoIsLegible(opaque, scheme: scheme, context: "不透明窗口底板 + 外观 \(scheme)")
            }
        }
    }

    func test设置窗口内的品牌Logo都通过SwiftUI资源名解析外观变体() throws {
        let sidebar = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "Components", "SettingsSidebar.swift"
        ])
        let preview = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ThemeLivePreview.swift"
        ])

        for source in [sidebar, preview] {
            XCTAssertTrue(source.contains("Image(\"PopoverColorBrandLogo\")"))
            XCTAssertFalse(source.contains("NSImage(named: \"PopoverColorBrandLogo\")"))
        }
    }
}
