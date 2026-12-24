import XCTest

final class HelpUpdateViewTests: XCTestCase {
    func test帮助页提供版本更新进度发布说明和反馈() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "HelpUpdateView.swift"
        ])

        XCTAssertTrue(source.contains("当前版本"))
        XCTAssertTrue(source.contains("更新内容"))
        XCTAssertTrue(source.contains("检查更新"))
        XCTAssertTrue(source.contains("检查更新"))
        XCTAssertTrue(source.contains("查看历史版本"))
        XCTAssertTrue(source.contains("Image(systemName: \"star.fill\")"))
        XCTAssertTrue(source.contains("advancedSection"))
        XCTAssertTrue(source.contains("showsAdvancedSettings"))
        XCTAssertFalse(source.contains("查看该版本发布页"))
        XCTAssertTrue(source.contains("ReleaseHistorySheet"))
        XCTAssertTrue(source.contains("应用更新"))
        XCTAssertFalse(source.contains("updateChannelSection"))
        XCTAssertFalse(source.contains("updateStatusSection"))
        XCTAssertFalse(source.contains("CDN 加速"))
        XCTAssertFalse(source.contains("CDN 源"))
        XCTAssertFalse(source.contains("GitHub 直连"))
        XCTAssertTrue(source.contains("ProgressView"))
        XCTAssertTrue(source.contains("UpdateNotesView"))
        XCTAssertTrue(source.contains("CurrentReleaseNotesView"))
        XCTAssertTrue(source.contains("UpdateReleaseSummaryBuilder.items"))
        XCTAssertTrue(source.contains("UpdateReleaseSummaryBuilder.supportsSummaryLayout"))
        XCTAssertTrue(source.contains("HStack(alignment: .center, spacing: 9)"))
        XCTAssertTrue(source.contains("提交问题"))
        XCTAssertTrue(source.contains("installAvailableUpdate"))
    }

    func test当前版本号后提供轻量Star入口且不再显示独立引导条() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "HelpUpdateView.swift"
        ])

        XCTAssertTrue(source.contains("Image(systemName: \"star.fill\")"))
        XCTAssertTrue(source.contains("RoutinUsageApp.githubURL"))
        XCTAssertTrue(source.contains("isStarHovered"))
        XCTAssertTrue(source.contains(".onHover"))
        XCTAssertTrue(source.contains("rotationEffect"))
        XCTAssertTrue(source.contains("dampingFraction: 0.72"))
        XCTAssertFalse(source.contains("starPromptSection"))
        XCTAssertFalse(source.contains("StarPromptBanner"))
        XCTAssertFalse(source.contains("去点 Star"))
        XCTAssertFalse(source.contains("在 GitHub 查看当前版本"))
    }

    func test真实弹窗移除签到状态和分组检测入口() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])

        XCTAssertFalse(source.contains("Routin 签到"))
        XCTAssertFalse(source.contains("startRoutinCheckIn"))
        XCTAssertFalse(source.contains("startCodexGroupDetection"))
    }

    func test更新设置移除CDN加速控件并保留更新来源三段与官方直连文案() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "HelpUpdateView.swift"
        ])
        let preferences = try TestSourceReader.read([
            "RoutinUsage", "Updates", "DistributionUpdateService.swift"
        ])
        let environment = try TestSourceReader.read([
            "RoutinUsage", "App", "AppEnvironment.swift"
        ])

        XCTAssertTrue(source.contains("UpdateSourcePreference.allCases"))
        XCTAssertTrue(source.contains("updateSourcePreferenceBinding"))
        XCTAssertTrue(source.contains("setPreference"))
        XCTAssertTrue(source.contains("当前更新通道"))
        XCTAssertTrue(source.contains("channelSummary"))
        XCTAssertTrue(source.contains("preference.detail"))
        XCTAssertTrue(source.contains("accessibilityLabel: \"更新来源\""))
        XCTAssertFalse(source.contains("CDN"))
        XCTAssertFalse(source.contains("镜像"))
        XCTAssertFalse(source.contains("UpdateChannel"))
        XCTAssertFalse(source.contains("updateChannel"))
        XCTAssertFalse(source.contains("updateCDNBase"))
        XCTAssertFalse(source.contains("cdnBases"))
        XCTAssertFalse(source.contains("Picker("))
        XCTAssertTrue(preferences.contains("国内源优先"))
        XCTAssertTrue(preferences.contains("GitHub 优先"))
        XCTAssertTrue(preferences.contains("仅 GitHub"))
        XCTAssertTrue(preferences.contains("优先使用国内分发源，失败时自动回退 GitHub 官方直连"))
        XCTAssertTrue(preferences.contains("GitHub 官方直连"))
        XCTAssertFalse(preferences.contains("直连/镜像"))
        XCTAssertFalse(preferences.contains("CDN 加速"))
        XCTAssertTrue(preferences.contains("https://download.ali.idickies.cc/manifests/mytoken/mac/stable/latest.json"))
        XCTAssertTrue(preferences.contains("https://download.ali.idickies.cc/manifests/mytoken/mac/stable/history.json"))
        XCTAssertTrue(environment.contains("PreferredUpdateService("))
        XCTAssertTrue(environment.contains("DistributionUpdateService("))
        XCTAssertTrue(environment.contains("UpdateSourcePreferenceReader(defaults: defaults)"))
        XCTAssertTrue(environment.contains("GitHubUpdateService("))
        XCTAssertFalse(environment.contains("mirrorBaseProvider"))
        XCTAssertFalse(environment.contains("updateMirrorBase"))
    }
}
