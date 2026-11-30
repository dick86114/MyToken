import XCTest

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
        XCTAssertTrue(source.contains("\"票头装饰\""))
        XCTAssertTrue(source.contains("AppAppearanceSegmentedControl"))
        XCTAssertTrue(source.contains("SettingsSegmentedControl("))
        XCTAssertTrue(source.contains("AppRingStyle.allCases"))
        XCTAssertTrue(source.contains("AppProgressStyle.allCases"))
        XCTAssertTrue(source.contains("selection: $settings.progressStyle"))
        XCTAssertTrue(source.contains("ThemeFamilySwatchGrid("))
        XCTAssertTrue(source.contains("ThemeDecorationThumbnail("))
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

    func test配色使用紧凑四列色圈网格() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ThemeSettingsView.swift"
        ])
        let gridStart = try XCTUnwrap(source.range(of: "private struct ThemeFamilySwatchGrid"))
        let swatchStart = try XCTUnwrap(source.range(of: "private struct ThemeFamilySwatch:"))
        let decorationStart = try XCTUnwrap(source.range(of: "private struct ThemeDecorationThumbnail"))
        let grid = source[gridStart.lowerBound..<swatchStart.lowerBound]
        let swatch = source[swatchStart.lowerBound..<decorationStart.lowerBound]

        XCTAssertTrue(grid.contains("count: 4"))
        XCTAssertTrue(grid.contains("LazyVGrid(columns: columns"))
        XCTAssertTrue(swatch.contains("Circle()"))
        XCTAssertTrue(swatch.contains(".stroke(selectionColor, lineWidth: 2)"))
        XCTAssertTrue(swatch.contains("selectionAccent(dark: dark)"))
        XCTAssertTrue(swatch.contains("frame(width: 28, height: 28)"))
        XCTAssertTrue(swatch.contains("isSelected ? .semibold : .medium"))
        XCTAssertFalse(swatch.contains("padding(.vertical, 10)"))
    }

    func test装饰使用横向缩略图条() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ThemeSettingsView.swift"
        ])
        let section = try XCTUnwrap(source.range(of: "private var decorationSection"))
        let body = String(source[section.lowerBound...].prefix(1200))

        XCTAssertTrue(body.contains("HStack(spacing: 6)"))
        XCTAssertTrue(body.contains("ForEach(AppDecoration.allCases)"))
        XCTAssertTrue(body.contains("ThemeDecorationThumbnail("))
        XCTAssertTrue(body.contains(".frame(maxWidth: .infinity)"))
        XCTAssertTrue(source.contains("HeaderDecorationView(decoration: decoration, palette: palette)"))
        XCTAssertTrue(source.contains(".frame(height: 46)"))
        XCTAssertFalse(source.contains("LazyVGrid(columns: decorationColumns"))
    }

    func test实时预览面板随外观配色环和装饰更新() throws {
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
        XCTAssertTrue(preview.contains("HeaderDecorationView("))
        XCTAssertTrue(preview.contains("FocusRingGauge("))
        XCTAssertTrue(preview.contains("palette.wash.verticalGradient"))
        XCTAssertTrue(preview.contains("palette.ringNormal"))
        XCTAssertTrue(preview.contains("previewMetric(title:"))
    }

    func test票头装饰按固定基准绘制且描边不缩放() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "PopoverTheme.swift"
        ])

        XCTAssertTrue(source.contains("originX = size.width - 432 * scale"))
        XCTAssertTrue(source.contains("originY = size.height - 140 * scale"))
        XCTAssertTrue(source.contains("lineWidth: 1.4"))
        XCTAssertTrue(source.contains("decorationStroke"))
        XCTAssertTrue(source.contains("decorationFill"))
        XCTAssertTrue(source.contains("decorationGlowA"))
        XCTAssertFalse(source.contains("preserveAspectRatio"))
        XCTAssertFalse(source.contains("scaleBy("))
        XCTAssertFalse(source.contains("context.scale"))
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
        XCTAssertTrue(popover.contains("HeaderDecorationView("))
        XCTAssertTrue(popover.contains(".themePopoverBackground(settings.appTheme)"))
        XCTAssertTrue(popover.contains(".environment(\\.appThemeFamily, settings.appTheme)"))
        XCTAssertTrue(popover.contains(".environment(\\.appRingStyle, settings.ringStyle)"))
        XCTAssertTrue(popover.contains(".environment(\\.appDecoration, settings.headerDecoration)"))
        XCTAssertTrue(popover.contains(".environment(\\.appProgressStyle, settings.progressStyle)"))
        XCTAssertTrue(popover.contains("var usageListHeader"))
    }

    func test聚焦环按环样式切换且未点亮使用主题刻度() throws {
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
        XCTAssertTrue(focus.contains("FocusRingGeometry.litSegments"))
        XCTAssertTrue(focus.contains("gaugeTickColor"))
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
        XCTAssertTrue(segment.contains("litSegments(percent:"))
        XCTAssertTrue(segment.contains("gaugeTickColor"))
        XCTAssertTrue(segment.contains("RoundedRectangle(cornerRadius: 1"))
        XCTAssertTrue(segment.contains("RoundedRectangle(cornerRadius: cornerRadius"))
        XCTAssertTrue(segment.contains("strokeBorder"))
        XCTAssertTrue(segment.contains("SegmentMeterGeometry.spacing"))
        XCTAssertTrue(segment.contains("SegmentMeterGeometry.inset"))
    }
}
