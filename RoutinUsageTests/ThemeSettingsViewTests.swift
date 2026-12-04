import XCTest
@testable import RoutinUsage

final class ThemeSettingsViewTests: XCTestCase {
    func test主题页使用mac设置页分组行布局() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ThemeSettingsView.swift"
        ])

        XCTAssertTrue(source.contains("SettingsPageHeader("))
        XCTAssertTrue(source.contains("SettingsGroup("))
        XCTAssertTrue(source.contains("SettingsRow("))
        XCTAssertTrue(source.contains("SettingsDesign.sectionSpacing"))
        XCTAssertTrue(source.contains("SettingsDesign.pageHorizontalPadding"))
        XCTAssertTrue(source.contains("ScrollView {"))
        XCTAssertTrue(source.contains("ThemePreviewPanel(settings: settings)"))
        XCTAssertTrue(source.contains("\"外观\""))
        XCTAssertTrue(source.contains("\"主题配色\""))
        XCTAssertTrue(source.contains("\"环样式\""))
        XCTAssertTrue(source.contains("\"进度条样式\""))
        XCTAssertTrue(source.contains("\"材质\""))
        XCTAssertTrue(source.contains("AppAppearanceSegmentedControl"))
        XCTAssertTrue(source.contains("SettingsSegmentedControl("))
        XCTAssertTrue(source.contains("AppRingStyle.allCases"))
        XCTAssertTrue(source.contains("AppProgressStyle.allCases"))
        XCTAssertTrue(source.contains("selection: $settings.progressStyle"))
        XCTAssertTrue(source.contains("ThemeFamilySwatchGrid("))
        XCTAssertTrue(source.contains("ThemeMaterialThumbnail("))
        XCTAssertTrue(source.contains("AppThemeFamily.allCases"))
        XCTAssertTrue(source.contains("AppDecoration.allCases"))
        XCTAssertTrue(source.contains("accessibilityAddTraits"))
        XCTAssertTrue(source.contains("environment.appearanceDidChange(to: appearance)"))
        XCTAssertFalse(source.contains("glassEffect("))
        // 旧的 Android 式大卡片布局必须移除。
        XCTAssertFalse(source.contains("ThemeFamilyTile"))
        XCTAssertFalse(source.contains("DecorationTile("))
        XCTAssertFalse(source.contains("familyColumns"))
        XCTAssertFalse(source.contains("decorationColumns"))
    }

    func test配色使用单行七列色圈网格() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ThemeSettingsView.swift"
        ])
        let gridStart = try XCTUnwrap(source.range(of: "private struct ThemeFamilySwatchGrid"))
        let swatchStart = try XCTUnwrap(source.range(of: "private struct ThemeFamilySwatch:"))
        let decorationStart = try XCTUnwrap(source.range(of: "private struct ThemeMaterialThumbnail"))
        let grid = source[gridStart.lowerBound..<swatchStart.lowerBound]
        let swatch = source[swatchStart.lowerBound..<decorationStart.lowerBound]

        // 七套配色同处一行：列数跟随枚举，列宽等分铺满。
        XCTAssertTrue(grid.contains("count: AppThemeFamily.allCases.count"))
        XCTAssertTrue(grid.contains("LazyVGrid(columns: columns"))
        XCTAssertTrue(grid.contains(".frame(maxWidth: .infinity)"))
        XCTAssertFalse(grid.contains("count: 4"))
        XCTAssertTrue(swatch.contains("Circle()"))
        XCTAssertTrue(swatch.contains(".stroke(selectionColor, lineWidth: 2)"))
        XCTAssertTrue(swatch.contains("selectionAccent(dark: dark)"))
        XCTAssertTrue(swatch.contains("frame(width: 28, height: 28)"))
        XCTAssertTrue(swatch.contains("size: 11"))
        XCTAssertTrue(swatch.contains("isSelected ? .semibold : .medium"))
        XCTAssertFalse(swatch.contains("padding(.vertical, 10)"))
    }

    func test材质使用单行五列缩略图且用同一渲染器实时绘制() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ThemeSettingsView.swift"
        ])
        let sectionStart = try XCTUnwrap(source.range(of: "private var decorationSection"))
        let sectionEnd = try XCTUnwrap(
            source.range(of: "// MARK: - 配色", range: sectionStart.upperBound..<source.endIndex)
        )
        let section = source[sectionStart.lowerBound..<sectionEnd.lowerBound]

        XCTAssertEqual(AppDecoration.allCases.count, 6)
        XCTAssertTrue(section.contains("HStack(spacing: 8)"))
        XCTAssertTrue(section.contains("ForEach(AppDecoration.allCases)"))
        XCTAssertTrue(section.contains("ThemeMaterialThumbnail("))
        XCTAssertTrue(section.contains(".frame(maxWidth: .infinity)"))
        XCTAssertFalse(section.contains("LazyVGrid("))
        XCTAssertFalse(section.contains("GridItem(.flexible()"))
        XCTAssertTrue(source.contains("PopoverMaterialFill("))
        XCTAssertTrue(source.contains(".frame(height: 40)"))
        XCTAssertTrue(source.contains("size: 11"))
        XCTAssertFalse(source.contains("HeaderDecorationView("))
        XCTAssertFalse(source.contains("ThemeDecorationThumbnail("))
    }

    func test实时预览面板随外观配色环和材质更新() throws {
        let preview = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ThemeLivePreview.swift"
        ])

        XCTAssertTrue(preview.contains("struct ThemePreviewPanel"))
        XCTAssertTrue(preview.contains("struct ThemePopoverPreview"))
        XCTAssertTrue(preview.contains("SettingsPanel(title: \"实时预览\""))
        XCTAssertTrue(preview.contains("settings.appTheme"))
        XCTAssertTrue(preview.contains("settings.ringStyle"))
        XCTAssertTrue(preview.contains("settings.headerDecoration"))
        XCTAssertTrue(preview.contains("settings.progressStyle"))
        XCTAssertTrue(preview.contains("UsageMetricProgressBar(percent: 61"))
        XCTAssertTrue(preview.contains(".environment(\\.appProgressStyle, settings.progressStyle)"))
        XCTAssertTrue(preview.contains("PopoverMaterialFill("))
        XCTAssertTrue(preview.contains("FocusRingGauge("))
        XCTAssertTrue(preview.contains("palette.ringNormal"))
        XCTAssertTrue(preview.contains("previewMetric(title:"))
    }

    func test材质渲染器复刻设计稿的种子网格与折痕参数() throws {
        let renderer = try TestSourceReader.read([
            "RoutinUsage", "Views", "PopoverMaterialRenderer.swift"
        ])

        XCTAssertTrue(renderer.contains("static let seed: UInt32 = 9173"))
        XCTAssertTrue(renderer.contains("1_664_525"))
        XCTAssertTrue(renderer.contains("1_013_904_223"))
        XCTAssertTrue(renderer.contains("cellX: 28, cellY: 24"))
        XCTAssertTrue(renderer.contains("cellX: 3.6, cellY: 3.1"))
        XCTAssertTrue(renderer.contains("cellX: 1.15, cellY: 1.15"))
        XCTAssertTrue(renderer.contains("cellX: 145, cellY: 0.96"))
        XCTAssertTrue(renderer.contains("for _ in 0..<1000"))
        XCTAssertTrue(renderer.contains("0.2126"))
        XCTAssertTrue(renderer.contains("luma > 210 ? 0.72 : 1.04"))
        XCTAssertTrue(renderer.contains("luma < 45 ? 0.75 : 1.13"))
        XCTAssertTrue(renderer.contains("min(max(scale, 1), 2)"))
    }

    func test材质背景缓存并异步生成且玻璃读取桌面壁纸() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "PopoverMaterialBackground.swift"
        ])
        let glassRenderer = try TestSourceReader.read([
            "RoutinUsage", "Views", "PopoverGlassWallpaperRenderer.swift"
        ])
        let probe = try TestSourceReader.read([
            "RoutinUsage", "Views", "PopoverGlassDesktopProbe.swift"
        ])

        XCTAssertTrue(source.contains("final class PopoverMaterialImageCache"))
        XCTAssertTrue(source.contains("private var images: [PopoverMaterialImageKey: NSImage]"))
        XCTAssertTrue(source.contains("pixelWidth"))
        XCTAssertTrue(source.contains("pixelHeight"))
        XCTAssertTrue(source.contains("Task.detached(priority: .userInitiated)"))
        XCTAssertTrue(source.contains("NSVisualEffectView()"))
        XCTAssertTrue(source.contains("view.blendingMode = .behindWindow"))
        XCTAssertTrue(source.contains("view.material = .selection"))
        XCTAssertTrue(source.contains("accessibilityReduceTransparency"))
        XCTAssertTrue(source.contains("PopoverGlassStyle.tint("))
        XCTAssertTrue(source.contains("PopoverGlassWindowProbe"))
        XCTAssertTrue(source.contains("desktopImageURL(for: screen)"))
        XCTAssertTrue(source.contains("PopoverGlassDesktopProbe.isDesktopVisible"))
        XCTAssertTrue(source.contains("PopoverGlassEdgeOverlay"))
        XCTAssertTrue(source.contains("PopoverLiquidGlassSurface"))
        XCTAssertTrue(source.contains("NSGlassEffectView"))
        XCTAssertTrue(source.contains(".clear"))
        XCTAssertTrue(source.contains("PopoverLiquidGlassRimOverlay"))
        XCTAssertTrue(source.contains("PopoverLiquidGlassPointerTracker"))
        XCTAssertTrue(source.contains("PopoverLiquidGlassWallpaperRenderer"))

        XCTAssertTrue(glassRenderer.contains("final class PopoverGlassImageCache"))
        XCTAssertTrue(glassRenderer.contains("enum PopoverLiquidGlassWallpaperRenderer"))
        XCTAssertFalse(glassRenderer.contains("desktopImageURL"))
        XCTAssertTrue(glassRenderer.contains("CIGaussianBlur"))
        XCTAssertTrue(glassRenderer.contains("wallpaperCropRect"))
        XCTAssertTrue(glassRenderer.contains("PopoverGlassStyle.refractionOffset"))
        XCTAssertTrue(glassRenderer.contains("min(max(scale, 1), 2)"))
        XCTAssertTrue(glassRenderer.contains("DispatchQueue.concurrentPerform"))

        XCTAssertTrue(probe.contains("CGWindowListCopyWindowInfo"))
        XCTAssertTrue(probe.contains("excludeDesktopElements"))
        XCTAssertTrue(probe.contains("layer == 0"))
    }

    func test主题选择立即写入独立全局偏好() throws {
        let settings = try TestSourceReader.read([
            "RoutinUsage", "Models", "AppSettings.swift"
        ])

        XCTAssertTrue(settings.contains("var appTheme: AppThemeFamily"))
        XCTAssertTrue(settings.contains("var ringStyle: AppRingStyle"))
        XCTAssertTrue(settings.contains("var headerDecoration: AppDecoration"))
        XCTAssertTrue(settings.contains("forKey: Keys.appTheme"))
        XCTAssertTrue(settings.contains("forKey: Keys.ringStyle"))
        XCTAssertTrue(settings.contains("forKey: Keys.headerDecoration"))
        XCTAssertTrue(settings.contains("static let appTheme = \"themeFamily\""))
        XCTAssertTrue(settings.contains("static let ringStyle = \"ringStyle\""))
        XCTAssertTrue(settings.contains("static let headerDecoration = \"headerDecoration\""))
    }

    func test弹窗拆成固定票头并注入主题环境() throws {
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])

        XCTAssertTrue(popover.contains("headerBand"))
        XCTAssertTrue(popover.contains("material: settings.headerDecoration"))
        XCTAssertTrue(popover.contains(".themePopoverBackground("))
        XCTAssertTrue(popover.contains(".environment(\\.appThemeFamily, settings.appTheme)"))
        XCTAssertTrue(popover.contains(".environment(\\.appRingStyle, settings.ringStyle)"))
        XCTAssertTrue(popover.contains(".environment(\\.appDecoration, settings.headerDecoration)"))
        XCTAssertTrue(popover.contains(".environment(\\.appProgressStyle, settings.progressStyle)"))
        XCTAssertTrue(popover.contains("var usageListHeader"))
    }

    func test聚焦环按环样式切换且未点亮部分为连续浅弧() throws {
        let cards = try TestSourceReader.read([
            "RoutinUsage", "Views", "CompactUsageCardViews.swift"
        ])
        let focus = try TestSourceReader.read([
            "RoutinUsage", "Views", "FocusRingGauge.swift"
        ])

        XCTAssertTrue(cards.contains("@Environment(\\.appRingStyle)"))
        XCTAssertTrue(cards.contains("case .focus:"))
        XCTAssertTrue(cards.contains("FocusRingGauge("))
        XCTAssertTrue(cards.contains("case .progress:"))
        XCTAssertTrue(focus.contains("FocusRingGeometry.fill(percent: percent)"))
        XCTAssertTrue(focus.contains("focusRingTrack"))
        XCTAssertFalse(focus.contains("gaugeTickColor"))
        XCTAssertTrue(focus.contains("unlitTrackSweep(fill: fill)"))
        XCTAssertTrue(focus.contains("fill.fullSegments < FocusRingGeometry.segmentCount"))
        XCTAssertTrue(focus.contains("partialSweepDegrees"))
        XCTAssertFalse(focus.contains("isLit ? litColor : tickColor"))
        XCTAssertTrue(focus.contains("segmentCount"))
    }

    func test弹窗进度条按设置切换线条与十二格刻度() throws {
        let presentation = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsageMetricPresentation.swift"
        ])
        let segment = try TestSourceReader.read([
            "RoutinUsage", "Views", "SegmentProgressBar.swift"
        ])

        XCTAssertTrue(presentation.contains("@Environment(\\.appProgressStyle)"))
        XCTAssertTrue(presentation.contains("case .line:"))
        XCTAssertTrue(presentation.contains("case .segment:"))
        XCTAssertTrue(presentation.contains("SegmentProgressBar("))
        XCTAssertTrue(presentation.contains("litColor"))
        XCTAssertTrue(segment.contains("segmentCount = 12"))
        XCTAssertTrue(segment.contains("minimumHeight: CGFloat = 8"))
        XCTAssertTrue(segment.contains("resolvedHeight(for:"))
        XCTAssertTrue(segment.contains("fill(percent:"))
        XCTAssertTrue(segment.contains("minimumPartialFraction"))
        XCTAssertTrue(segment.contains("gaugeTickColor"))
        XCTAssertTrue(segment.contains("RoundedRectangle(cornerRadius: 1"))
        XCTAssertTrue(segment.contains("RoundedRectangle(cornerRadius: cornerRadius"))
        XCTAssertTrue(segment.contains("strokeBorder"))
        XCTAssertTrue(segment.contains("SegmentMeterGeometry.spacing"))
        XCTAssertTrue(segment.contains("SegmentMeterGeometry.inset"))
    }
}
