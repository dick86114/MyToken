import SwiftUI
import XCTest
@testable import RoutinUsage

final class AppThemeTests: XCTestCase {
    private struct Context {
        let suiteName: String
        let defaults: UserDefaults

        func cleanUp() {
            defaults.removePersistentDomain(forName: suiteName)
        }
    }

    private func makeContext() throws -> Context {
        let suiteName = "AppThemeTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        return Context(suiteName: suiteName, defaults: defaults)
    }

    func test全新设置使用默认配色聚焦环刻度条与纯色装饰() throws {
        let context = try makeContext()
        defer { context.cleanUp() }

        let settings = AppSettings(defaults: context.defaults)

        XCTAssertEqual(settings.appTheme, .standard)
        XCTAssertEqual(settings.ringStyle, .focus)
        XCTAssertEqual(settings.headerDecoration, .none)
        XCTAssertEqual(settings.progressStyle, .segment)
        XCTAssertEqual(settings.appearance, .system)
        XCTAssertEqual(
            context.defaults.string(forKey: "headerDecoration"),
            AppDecoration.none.rawValue
        )
        XCTAssertEqual(
            context.defaults.string(forKey: "progressStyle"),
            AppProgressStyle.segment.rawValue
        )
    }

    func test旧用户缺少主题新键时保持线条与票券旧外观() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        // 旧版本写过的偏好键：视为升级用户。
        context.defaults.set(5, forKey: "refreshMinutes")

        let settings = AppSettings(defaults: context.defaults)

        XCTAssertEqual(settings.headerDecoration, .guilloche)
        XCTAssertEqual(settings.progressStyle, .line)
        XCTAssertEqual(
            context.defaults.string(forKey: "headerDecoration"),
            AppDecoration.guilloche.rawValue
        )
        XCTAssertEqual(
            context.defaults.string(forKey: "progressStyle"),
            AppProgressStyle.line.rawValue
        )
    }

    func test仅有卡片密度键的旧用户也按升级处理() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        context.defaults.set(UsageCardDensity.compact.rawValue, forKey: "usageCardDensity")

        let settings = AppSettings(defaults: context.defaults)

        XCTAssertEqual(settings.headerDecoration, .guilloche)
        XCTAssertEqual(settings.progressStyle, .line)
    }

    func test已有用户保存的主题选择不被新默认值覆盖() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        context.defaults.set(5, forKey: "refreshMinutes")
        context.defaults.set(AppDecoration.aurora.rawValue, forKey: "headerDecoration")
        context.defaults.set(AppProgressStyle.segment.rawValue, forKey: "progressStyle")

        let settings = AppSettings(defaults: context.defaults)

        XCTAssertEqual(settings.headerDecoration, .aurora)
        XCTAssertEqual(settings.progressStyle, .segment)
    }

    func test新安装默认值在之后写入旧版偏好时仍保持() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let settings = AppSettings(defaults: context.defaults)
        XCTAssertEqual(settings.headerDecoration, .none)
        XCTAssertEqual(settings.progressStyle, .segment)

        // 用户随后添加凭证或排序，旧版偏好键出现；已持久化的新默认值不应回退。
        context.defaults.set(5, forKey: "refreshMinutes")
        let reloaded = AppSettings(defaults: context.defaults)

        XCTAssertEqual(reloaded.headerDecoration, .none)
        XCTAssertEqual(reloaded.progressStyle, .segment)
    }

    func test主题环样式和装饰可持久化并重新载入() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let settings = AppSettings(defaults: context.defaults)

        settings.appTheme = .iris
        settings.ringStyle = .progress
        settings.headerDecoration = .aurora
        settings.progressStyle = .segment

        let reloaded = AppSettings(defaults: context.defaults)
        XCTAssertEqual(reloaded.appTheme, .iris)
        XCTAssertEqual(reloaded.ringStyle, .progress)
        XCTAssertEqual(reloaded.headerDecoration, .aurora)
        XCTAssertEqual(reloaded.progressStyle, .segment)
        XCTAssertEqual(
            context.defaults.string(forKey: "progressStyle"),
            AppProgressStyle.segment.rawValue
        )
        XCTAssertEqual(
            context.defaults.string(forKey: "themeFamily"),
            AppThemeFamily.iris.rawValue
        )
        XCTAssertEqual(
            context.defaults.string(forKey: "ringStyle"),
            AppRingStyle.progress.rawValue
        )
        XCTAssertEqual(
            context.defaults.string(forKey: "headerDecoration"),
            AppDecoration.aurora.rawValue
        )
    }

    func test无效主题键回落产品默认值() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        context.defaults.set("neon", forKey: "themeFamily")
        context.defaults.set("wave", forKey: "ringStyle")
        context.defaults.set("stripes", forKey: "headerDecoration")
        context.defaults.set("blocks", forKey: "progressStyle")

        let settings = AppSettings(defaults: context.defaults)

        XCTAssertEqual(settings.appTheme, .standard)
        XCTAssertEqual(settings.ringStyle, .focus)
        XCTAssertEqual(settings.headerDecoration, .none)
        XCTAssertEqual(settings.progressStyle, .segment)
    }

    func test主题设置可备份往返() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let settings = AppSettings(defaults: context.defaults)
        settings.appTheme = .fjord
        settings.ringStyle = .progress
        settings.headerDecoration = .facet
        settings.progressStyle = .segment

        let restored = AppSettings(defaults: context.defaults)
        restored.applyBackup(settings.backupSettings)

        XCTAssertEqual(restored.appTheme, .fjord)
        XCTAssertEqual(restored.ringStyle, .progress)
        XCTAssertEqual(restored.headerDecoration, .facet)
        XCTAssertEqual(restored.progressStyle, .segment)
    }

    func test旧备份缺少主题设置时使用默认值() throws {
        let context = try makeContext()
        defer { context.cleanUp() }
        let settings = AppSettings(defaults: context.defaults)
        settings.appTheme = .sand
        settings.ringStyle = .progress
        settings.headerDecoration = .contour
        settings.progressStyle = .segment

        let data = try JSONEncoder().encode(settings.backupSettings)
        var object = try XCTUnwrap(
            JSONSerialization.jsonObject(with: data) as? [String: Any]
        )
        object.removeValue(forKey: "appTheme")
        object.removeValue(forKey: "ringStyle")
        object.removeValue(forKey: "headerDecoration")
        object.removeValue(forKey: "progressStyle")

        let legacy = try JSONDecoder().decode(
            ConfigurationBackupSettings.self,
            from: JSONSerialization.data(withJSONObject: object)
        )
        XCTAssertEqual(legacy.appTheme, .standard)
        XCTAssertEqual(legacy.ringStyle, .focus)
        XCTAssertEqual(legacy.headerDecoration, .guilloche)
        XCTAssertEqual(legacy.progressStyle, .line)

        settings.applyBackup(legacy)
        XCTAssertEqual(settings.appTheme, .standard)
        XCTAssertEqual(settings.ringStyle, .focus)
        XCTAssertEqual(settings.headerDecoration, .guilloche)
        XCTAssertEqual(settings.progressStyle, .line)
    }

    func test聚焦环点亮段数按十二段四舍五入() {
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: nil), 0)
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: 0), 0)
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: -8), 0)
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: 1), 1)
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: 4), 1)
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: 5), 1)
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: 50), 6)
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: 54), 6)
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: 96), 12)
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: 100), 12)
        XCTAssertEqual(FocusRingGeometry.litSegments(percent: 240), 12)
    }

    func test刻度进度条按十二格点亮并保证最小高度() {
        XCTAssertEqual(SegmentMeterGeometry.segmentCount, 12)
        XCTAssertEqual(SegmentMeterGeometry.minimumHeight, 8)
        XCTAssertEqual(SegmentMeterGeometry.resolvedHeight(for: 3), 8)
        XCTAssertEqual(SegmentMeterGeometry.resolvedHeight(for: 6), 8)
        XCTAssertEqual(SegmentMeterGeometry.resolvedHeight(for: 10), 10)

        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: nil), 0)
        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: 0), 0)
        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: -8), 0)
        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: 1), 1)
        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: 4), 1)
        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: 5), 1)
        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: 50), 6)
        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: 54), 6)
        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: 96), 12)
        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: 100), 12)
        XCTAssertEqual(SegmentMeterGeometry.litSegments(percent: 240), 12)
    }

    func test聚焦环几何与安卓参考实现一致() {
        XCTAssertEqual(FocusRingGeometry.segmentCount, 12)
        XCTAssertEqual(FocusRingGeometry.arcStartAngle, 135)
        XCTAssertEqual(FocusRingGeometry.arcSweepAngle, 270)
        XCTAssertEqual(FocusRingGeometry.segmentSweepAngle, 18.1, accuracy: 0.0001)
        XCTAssertEqual(FocusRingGeometry.segmentGapDegrees, 2.2, accuracy: 0.0001)
        XCTAssertEqual(
            FocusRingGeometry.segmentStartAngle(0),
            137.2,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            FocusRingGeometry.segmentStartAngle(11),
            137.2 + 11 * 22.5,
            accuracy: 0.0001
        )
    }

    func test七套主题都提供深浅两套完整token() {
        XCTAssertEqual(AppThemeFamily.allCases.count, 7)

        for family in AppThemeFamily.allCases {
            for dark in [false, true] {
                let palette = family.palette(dark: dark)
                XCTAssertGreaterThanOrEqual(palette.header.stops.count, 2, "\(family)")
                XCTAssertGreaterThanOrEqual(palette.wash.stops.count, 3, "\(family)")
                XCTAssertEqual(palette.wash.stops.last?.location, 1)
                XCTAssertGreaterThan(palette.accent.alpha, 0, "\(family)")
                XCTAssertGreaterThan(palette.ink.alpha, 0, "\(family)")
            }
        }
    }

    func test默认主题保留系统蓝而低用量使用主题色() {
        let light = AppThemeFamily.standard.palette(dark: false)
        let dark = AppThemeFamily.standard.palette(dark: true)

        XCTAssertEqual(light.accent, ThemeColor(0x0A7AFF))
        XCTAssertEqual(dark.accent, ThemeColor(0x0A84FF))
        XCTAssertEqual(AppThemeFamily.standard.ringNormalColor(dark: false), light.ringNormal(dark: false))
        XCTAssertNotEqual(light.ringNormal(dark: false), light.accent)
        XCTAssertEqual(dark.ringNormal(dark: true), dark.accent)
    }

    func test曜石浅色主题把进度环轨道压暗() {
        let palette = AppThemeFamily.obsidian.palette(dark: false)

        XCTAssertTrue(palette.prefersLightInk)
        XCTAssertEqual(palette.progressTrack(dark: false), .rgba(16, 24, 40, 0.10))
        XCTAssertEqual(palette.progressTrack(dark: true), palette.gaugeTrack)
    }

    func test浅色过亮主题的选中描边会压暗() {
        let amberLight = AppThemeFamily.amber.palette(dark: false)
        XCTAssertNotEqual(amberLight.selectionAccent(dark: false), amberLight.accent)

        let amberDark = AppThemeFamily.amber.palette(dark: true)
        XCTAssertEqual(amberDark.selectionAccent(dark: true), amberDark.accent)

        let fjordLight = AppThemeFamily.fjord.palette(dark: false)
        XCTAssertEqual(fjordLight.selectionAccent(dark: false), fjordLight.accent)
    }

    func test票头装饰对比度高于原始主题token() {
        for family in AppThemeFamily.allCases {
            for dark in [false, true] {
                let palette = family.palette(dark: dark)
                XCTAssertGreaterThan(
                    palette.decorationStroke.alpha,
                    palette.decStroke.alpha,
                    "\(family) dark=\(dark)"
                )
                XCTAssertGreaterThanOrEqual(
                    palette.decorationFill.alpha,
                    palette.decFill.alpha,
                    "\(family) dark=\(dark)"
                )
                XCTAssertGreaterThan(
                    palette.decorationGlowA.alpha,
                    palette.glowA.alpha,
                    "\(family) dark=\(dark)"
                )
                XCTAssertGreaterThan(
                    palette.decorationGlowB.alpha,
                    palette.glowB.alpha,
                    "\(family) dark=\(dark)"
                )
            }
        }
    }

    func test主题与装饰名称完整() {
        XCTAssertEqual(
            AppThemeFamily.allCases.map(\.displayName),
            ["默认", "经典琥珀", "曜石钛灰", "峡湾雾蓝", "松烟青瓷", "燕麦暖砂", "暮雾丁香"]
        )
        XCTAssertEqual(
            AppRingStyle.allCases.map(\.displayName),
            ["聚焦环", "进度环"]
        )
        XCTAssertEqual(
            AppProgressStyle.allCases.map(\.displayName),
            ["线条", "刻度"]
        )
        XCTAssertEqual(
            AppDecoration.allCases.map(\.displayName),
            ["纯色", "票券", "极光", "几何切面", "脉动波纹"]
        )
    }
}
