import XCTest

final class ThemeSettingsViewTests: XCTestCase {
    func test主题页包含外观配色环样式和装饰四组选择() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ThemeSettingsView.swift"
        ])

        XCTAssertTrue(source.contains("SettingsPageHeader("))
        XCTAssertTrue(source.contains("\"外观\""))
        XCTAssertTrue(source.contains("\"主题配色\""))
        XCTAssertTrue(source.contains("\"环样式\""))
        XCTAssertTrue(source.contains("\"票头装饰\""))
        XCTAssertTrue(source.contains("AppAppearanceSegmentedControl"))
        XCTAssertTrue(source.contains("AppThemeFamily.allCases"))
        XCTAssertTrue(source.contains("AppRingStyle.allCases"))
        XCTAssertTrue(source.contains("AppDecoration.allCases"))
        XCTAssertTrue(source.contains("LazyVGrid(columns: familyColumns"))
        XCTAssertTrue(source.contains("LazyVGrid(columns: decorationColumns"))
        XCTAssertTrue(source.contains("FocusRingGauge("))
        XCTAssertTrue(source.contains("HeaderDecorationView("))
        XCTAssertTrue(source.contains("accessibilityAddTraits"))
        XCTAssertTrue(source.contains("environment.appearanceDidChange(to: appearance)"))
        XCTAssertFalse(source.contains("glassEffect("))
    }

    func test配色一行三列装饰一行两列() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ThemeSettingsView.swift"
        ])
        let familyColumns = try XCTUnwrap(
            source.range(of: "private let familyColumns")
        )
        let decorationColumns = try XCTUnwrap(
            source.range(of: "private let decorationColumns")
        )
        let familyBlock = source[familyColumns.lowerBound..<decorationColumns.lowerBound]
        let decorationTail = source[decorationColumns.lowerBound...]
        let decorationBlock = String(decorationTail.prefix(400))

        XCTAssertEqual(
            familyBlock.components(separatedBy: "GridItem(.flexible(), spacing: 8)").count - 1,
            3
        )
        XCTAssertEqual(
            decorationBlock.components(separatedBy: "GridItem(.flexible(), spacing: 8)").count - 1,
            2
        )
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
}
