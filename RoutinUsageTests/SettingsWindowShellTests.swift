import AppKit
import XCTest
@testable import RoutinUsage

final class SettingsWindowShellTests: XCTestCase {
    func test新设置窗口包含六个现代导航分类() throws {
        let shell = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "SettingsWindowView.swift"
        ])
        let credentialPage = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialManagementView.swift"
        ])

        XCTAssertTrue(shell.contains("enum SettingsSection"))
        XCTAssertTrue(shell.contains("case credentials"))
        XCTAssertTrue(shell.contains("case menuBar"))
        XCTAssertTrue(shell.contains("case theme"))
        XCTAssertTrue(shell.contains("case general"))
        XCTAssertTrue(shell.contains("case help"))
        XCTAssertTrue(shell.contains("case support"))
        XCTAssertTrue(shell.contains("ThemeSettingsView(environment: environment)"))
        XCTAssertTrue(shell.contains("liquidGlassWindowBackground()"))
        XCTAssertTrue(credentialPage.contains("SettingsPageHeader"))
        XCTAssertFalse(shell.contains("Routin 签到"))
    }

    func test设置侧栏在帮助与更新之后新增支持页并包含完整内容() throws {
        let shell = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "SettingsWindowView.swift"
        ])
        let support = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "SupportView.swift"
        ])

        let helpCaseIndex = try XCTUnwrap(shell.range(of: "case help")).lowerBound
        let supportCaseIndex = try XCTUnwrap(shell.range(of: "case support")).lowerBound
        XCTAssertLessThan(helpCaseIndex, supportCaseIndex, "支持页应位于帮助与更新之后")

        let sections = SettingsSection.allCases
        let helpIndex = try XCTUnwrap(sections.firstIndex(of: .help))
        let supportIndex = try XCTUnwrap(sections.firstIndex(of: .support))
        XCTAssertEqual(supportIndex, helpIndex + 1)
        XCTAssertEqual(sections.last, .support)
        XCTAssertEqual(SettingsSection.support.title, "支持")
        XCTAssertEqual(SettingsSection.support.symbol, "heart")
        XCTAssertTrue(shell.contains("case .support: \"支持\""))
        XCTAssertTrue(shell.contains("case .support: \"heart\""))
        XCTAssertTrue(shell.contains("case .support:\n            SupportView()"))

        // 页面六部分：黑圆白心图标、标题、说明、二维码、点星卡片、页脚。
        XCTAssertTrue(support.contains("Circle()"))
        XCTAssertTrue(support.contains("Image(systemName: \"heart.fill\")"))
        XCTAssertTrue(support.contains("Text(\"帮助 MyToken 继续成长\")"))
        XCTAssertTrue(
            support.contains(
                "MyToken 依然免费，在本地运行，没有广告，也不追踪使用情况。如果它帮到了你，欢迎扫码赞赏支持它的开发。"
            )
        )
        XCTAssertTrue(support.contains("Image(DonationAppearance.qrAssetName)"))
        XCTAssertTrue(support.contains("微信扫码赞赏"))
        XCTAssertTrue(
            support.contains(
                "我们从不期待经济支持。在 GitHub 点一颗星能让更多人发现 MyToken，也会切实帮助它继续发展。"
            )
        )
        XCTAssertTrue(support.contains("Image(systemName: \"star.fill\")"))
        XCTAssertTrue(support.contains("在 GitHub 为 MyToken 点星"))
        XCTAssertTrue(support.contains("谢谢你的到来。"))
        XCTAssertTrue(support.contains("ScrollView"))
        XCTAssertTrue(support.contains("accessibilityReduceMotion"))
        XCTAssertTrue(support.contains("accessibilityLabel(\"微信赞赏二维码\")"))
        XCTAssertTrue(support.contains("accessibilityHint(\"使用微信扫一扫识别\")"))
        XCTAssertFalse(support.contains("长按保存二维码"))
        XCTAssertTrue(support.contains("accessibilityLabel(\"在 GitHub 为 MyToken 点星\")"))
        XCTAssertTrue(support.contains("accessibilityHint(\"在浏览器打开 MyToken 的 GitHub 仓库\")"))
        XCTAssertTrue(support.contains("accessibilityAddTraits(.isHeader)"))
        XCTAssertTrue(support.contains(".accessibilityLabel(\"谢谢你的到来。\")"))
        XCTAssertTrue(support.contains(".pointingHandCursorOnHover()"))
        XCTAssertTrue(support.contains("isStarButtonHovered"))
        XCTAssertTrue(support.contains("SettingsPressFeedbackButtonStyle"))

        // 点星按钮只打开仓库链接，不发起网络请求或埋点。
        XCTAssertTrue(support.contains("NSWorkspace.shared.open(SupportPageDesign.githubURL)"))
        XCTAssertTrue(support.contains("https://github.com/dick86114/MyToken"))
        XCTAssertEqual(SupportPageDesign.githubURL.absoluteString, "https://github.com/dick86114/MyToken")
        XCTAssertEqual(SupportPageDesign.githubURL, RoutinUsageApp.githubURL)
        XCTAssertFalse(support.contains("URLSession"))
        XCTAssertFalse(support.contains("StoreKit"))
        XCTAssertFalse(support.contains("SKPayment"))
        XCTAssertFalse(support.contains("glassEffect("))

        // 二维码原图尺寸与静区保持可扫，图标与标题/说明字号在规格区间。
        XCTAssertEqual(SupportPageDesign.qrSize, 200, accuracy: 1)
        XCTAssertGreaterThanOrEqual(SupportPageDesign.qrSize, 180)
        XCTAssertLessThanOrEqual(SupportPageDesign.qrSize, 220)
        XCTAssertEqual(SupportPageDesign.qrPadding, 10, accuracy: 0.01)
        XCTAssertGreaterThanOrEqual(SupportPageDesign.badgeSize, 96)
        XCTAssertLessThanOrEqual(SupportPageDesign.badgeSize, 110)
        XCTAssertNotNil(NSImage(named: DonationAppearance.qrAssetName), "DonationQRCode 资源应可从应用包加载")

        // 浅/深色配色对比度达标且都保留可读的图标语义。
        for dark in [false, true] {
            let palette = SupportPageDesign.palette(dark: dark)
            XCTAssertGreaterThanOrEqual(
                WCAGContrast.ratio(palette.title, over: palette.pageBackground),
                4.5
            )
            XCTAssertGreaterThanOrEqual(
                WCAGContrast.ratio(palette.body, over: palette.pageBackground),
                4.5
            )
            XCTAssertGreaterThanOrEqual(
                WCAGContrast.ratio(palette.secondary, over: palette.pageBackground),
                4.5
            )
            XCTAssertGreaterThanOrEqual(
                WCAGContrast.ratio(palette.badgeHeart, over: palette.badgeFill),
                4.5
            )
            XCTAssertGreaterThanOrEqual(
                WCAGContrast.ratio(palette.star, over: palette.starBadgeFill),
                3
            )
            XCTAssertGreaterThanOrEqual(
                WCAGContrast.ratio(palette.footerHeart, over: palette.pageBackground),
                3
            )
        }
        let lightPalette = SupportPageDesign.palette(dark: false)
        let darkPalette = SupportPageDesign.palette(dark: true)
        XCTAssertEqual(lightPalette.badgeFill, ThemeColor(0x111214))
        XCTAssertEqual(lightPalette.badgeHeart, ThemeColor(0xFFFFFF))
        XCTAssertEqual(lightPalette.footerHeart, ThemeColor(0x111214))
        XCTAssertGreaterThan(
            WCAGContrast.relativeLuminance(darkPalette.footerHeart),
            WCAGContrast.relativeLuminance(darkPalette.pageBackground)
        )
    }

    func test设置窗口使用品牌侧栏和统一的分组设置组件() throws {
        let shell = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "SettingsWindowView.swift"
        ])
        let sidebar = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "Components", "SettingsSidebar.swift"
        ])
        let design = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "Components", "SettingsDesignSystem.swift"
        ])

        XCTAssertTrue(shell.contains("SettingsSidebar(selection:"))
        XCTAssertTrue(shell.contains("SettingsDetailBackdrop()"))
        XCTAssertTrue(
            shell.contains(
                ".frame(minWidth: 1120, idealWidth: 1180, minHeight: 640, idealHeight: 720)"
            )
        )
        XCTAssertTrue(sidebar.contains("PopoverColorBrandLogo"))
        XCTAssertTrue(sidebar.contains("lock.shield"))
        XCTAssertTrue(sidebar.contains("accessibilityReduceMotion"))
        XCTAssertTrue(sidebar.contains(".accessibilityAddTraits"))
        XCTAssertTrue(sidebar.contains("ForEach(SettingsSection.allCases)"))
        XCTAssertFalse(sidebar.contains("navigationGroups"))
        XCTAssertFalse(sidebar.contains("RoutinUsageApp.currentVersion"))
        XCTAssertTrue(design.contains("SettingsPageScroll"))
        XCTAssertTrue(design.contains("SettingsGroup"))
        XCTAssertTrue(design.contains("SettingsRow"))
        XCTAssertTrue(design.contains("SettingsDetailBackdrop"))
        XCTAssertTrue(design.contains("CompactPopoverPalette.opaqueWindow(colorScheme)"))
        XCTAssertTrue(design.contains("liquidGlassSurface(cornerRadius:"))
        XCTAssertFalse(design.contains("cardShadowColor"))
    }

    @MainActor
    func test显示设置窗口时切换前台形态并激活应用() {
        var appliedPolicies: [NSApplication.ActivationPolicy] = []
        var activationCount = 0

        SettingsWindowActivationPolicy.apply(
            hasSettingsWindow: true,
            setActivationPolicy: { policy in
                appliedPolicies.append(policy)
                return true
            },
            activate: { activationCount += 1 }
        )

        XCTAssertEqual(appliedPolicies, [.regular])
        XCTAssertEqual(activationCount, 1)
    }

    @MainActor
    func test关闭设置窗口时恢复菜单栏形态且不强制激活() {
        var appliedPolicies: [NSApplication.ActivationPolicy] = []
        var activationCount = 0

        SettingsWindowActivationPolicy.apply(
            hasSettingsWindow: false,
            setActivationPolicy: { policy in
                appliedPolicies.append(policy)
                return true
            },
            activate: { activationCount += 1 }
        )

        XCTAssertEqual(appliedPolicies, [.accessory])
        XCTAssertEqual(activationCount, 0)
    }
}
