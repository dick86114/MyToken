import AppKit
import Foundation
import SwiftUI

/// 设置「支持」页的布局、文案与配色 token。
/// 页面只展示静态微信赞赏二维码；GitHub 点星按钮仅在用户点击时通过 `NSWorkspace` 打开浏览器。
enum SupportPageDesign {
    static let githubURL = URL(string: "https://github.com/dick86114/MyToken")!
    static let badgeSize: CGFloat = 104
    static let qrSize: CGFloat = 200
    static let qrPadding: CGFloat = 10
    static let cardMaxWidth: CGFloat = 500
    static let starBadgeSize: CGFloat = 44
    static let starButtonHeight: CGFloat = 38

    struct Palette: Equatable, Sendable {
        let pageBackground: ThemeColor
        let badgeFill: ThemeColor
        let badgeHeart: ThemeColor
        let title: ThemeColor
        let body: ThemeColor
        let secondary: ThemeColor
        let footerHeart: ThemeColor
        let cardFill: ThemeColor
        let cardBorder: ThemeColor
        let starBadgeFill: ThemeColor
        let star: ThemeColor
        let buttonFill: ThemeColor
        let buttonFillHover: ThemeColor
        let buttonBorder: ThemeColor
    }

    static let pageBackgroundLight = ThemeColor(0xF4F5F7)
    static let pageBackgroundDark = ThemeColor(0x0B0F14)

    static func palette(dark: Bool) -> Palette {
        if dark {
            return Palette(
                pageBackground: pageBackgroundDark,
                // 深色外观把黑圆白心反转为浅圆深心，保证标志在深色设置背景上清晰可见。
                badgeFill: ThemeColor(0xF2F3F5),
                badgeHeart: ThemeColor(0x111214),
                title: ThemeColor(0xF5F6F8),
                body: ThemeColor(0xB8C0CC),
                secondary: ThemeColor(0xA5AFBD),
                footerHeart: ThemeColor(0xF2F3F5),
                cardFill: ThemeColor(0xFFFFFF, alpha: 0.05),
                cardBorder: ThemeColor(0xFFFFFF, alpha: 0.14),
                starBadgeFill: ThemeColor(0xFFE066),
                star: ThemeColor(0x9A6700),
                buttonFill: ThemeColor(0xFFFFFF, alpha: 0.10),
                buttonFillHover: ThemeColor(0xFFFFFF, alpha: 0.16),
                buttonBorder: ThemeColor(0xFFFFFF, alpha: 0.14)
            )
        }
        return Palette(
            pageBackground: pageBackgroundLight,
            badgeFill: ThemeColor(0x111214),
            badgeHeart: ThemeColor(0xFFFFFF),
            title: ThemeColor(0x14161A),
            body: ThemeColor(0x5A626E),
            secondary: ThemeColor(0x636B77),
            footerHeart: ThemeColor(0x111214),
            cardFill: ThemeColor(0xFFFFFF, alpha: 0.72),
            cardBorder: ThemeColor(0x111214, alpha: 0.12),
            starBadgeFill: ThemeColor(0xFFE066),
            star: ThemeColor(0x9A6700),
            buttonFill: ThemeColor(0x111214, alpha: 0.08),
            buttonFillHover: ThemeColor(0x111214, alpha: 0.13),
            buttonBorder: ThemeColor(0x111214, alpha: 0.10)
        )
    }
}

/// 设置侧栏「支持」页：居中单列展示黑圆白心标志、说明、微信赞赏二维码、GitHub 点星卡片与页脚。
struct SupportView: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isStarButtonHovered = false

    private var palette: SupportPageDesign.Palette {
        SupportPageDesign.palette(dark: colorScheme == .dark)
    }

    var body: some View {
        ScrollView(.vertical) {
            VStack(spacing: 0) {
                badge
                title
                summary
                qrSection
                starCard
                footer
            }
            .frame(maxWidth: .infinity, alignment: .center)
            .padding(.horizontal, 28)
            .padding(.top, SettingsDesign.pageTopPadding)
            .padding(.bottom, SettingsDesign.pageBottomPadding)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var badge: some View {
        ZStack {
            Circle()
                .fill(palette.badgeFill.color)

            Image(systemName: "heart.fill")
                .font(.system(size: 44, weight: .semibold))
                .foregroundStyle(palette.badgeHeart.color)
        }
        .frame(width: SupportPageDesign.badgeSize, height: SupportPageDesign.badgeSize)
        .overlay {
            Circle()
                .strokeBorder(palette.badgeFill.color.opacity(colorScheme == .dark ? 0.35 : 0.12), lineWidth: 1)
        }
        .shadow(
            color: Color.black.opacity(colorScheme == .dark ? 0.28 : 0.10),
            radius: 14,
            y: 6
        )
        .accessibilityHidden(true)
    }

    private var title: some View {
        Text("帮助 MyToken 继续成长")
            .font(.system(size: 25, weight: .bold))
            .tracking(-0.3)
            .foregroundStyle(palette.title.color)
            .multilineTextAlignment(.center)
            .padding(.top, 22)
            .accessibilityAddTraits(.isHeader)
    }

    private var summary: some View {
        Text("MyToken 依然免费，在本地运行，没有广告，也不追踪使用情况。如果它帮到了你，欢迎扫码赞赏支持它的开发。")
            .font(.system(size: 14.5))
            .foregroundStyle(palette.body.color)
            .multilineTextAlignment(.center)
            .lineSpacing(4)
            .lineLimit(2)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: 520)
            .padding(.top, 12)
    }

    private var qrSection: some View {
        VStack(spacing: 10) {
            Image(DonationAppearance.qrAssetName)
                .resizable()
                .interpolation(.high)
                .scaledToFit()
                .frame(width: SupportPageDesign.qrSize, height: SupportPageDesign.qrSize)
                .padding(SupportPageDesign.qrPadding)
                .background {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(DonationAppearance.palette(dark: colorScheme == .dark).qrCard.color)
                }
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .strokeBorder(palette.cardBorder.color, lineWidth: 1)
                        .allowsHitTesting(false)
                }
                .shadow(
                    color: Color.black.opacity(colorScheme == .dark ? 0.35 : 0.10),
                    radius: 12,
                    y: 5
                )
                .help("微信扫一扫识别赞赏码")
                .accessibilityLabel("微信赞赏二维码")
                .accessibilityHint("使用微信扫一扫识别，或长按保存二维码")

            Text("微信扫码赞赏")
                .font(.system(size: 12.5, weight: .medium))
                .foregroundStyle(palette.secondary.color)
                .accessibilityHidden(true)
        }
        .padding(.top, 26)
    }

    private var starCard: some View {
        let shape = RoundedRectangle(cornerRadius: 18, style: .continuous)

        return VStack(spacing: 16) {
            HStack(alignment: .top, spacing: 14) {
                ZStack {
                    Circle()
                        .fill(palette.starBadgeFill.color)

                    Image(systemName: "star.fill")
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundStyle(palette.star.color)
                }
                .frame(
                    width: SupportPageDesign.starBadgeSize,
                    height: SupportPageDesign.starBadgeSize
                )
                .accessibilityHidden(true)

                Text("我们从不期待经济支持。在 GitHub 点一颗星能让更多人发现 MyToken，也会切实帮助它继续发展。")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(palette.title.color)
                    .lineSpacing(4)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            starButton
        }
        .padding(20)
        .frame(maxWidth: SupportPageDesign.cardMaxWidth)
        .background {
            shape.fill(palette.cardFill.color)
        }
        .overlay {
            shape.strokeBorder(palette.cardBorder.color, lineWidth: 1)
                .allowsHitTesting(false)
        }
        .padding(.top, 28)
    }

    private var starButton: some View {
        Button(action: openGitHub) {
            Text("在 GitHub 为 MyToken 点星")
                .font(.system(size: 13.5, weight: .semibold))
                .foregroundStyle(palette.title.color)
                .padding(.horizontal, 20)
                .frame(height: SupportPageDesign.starButtonHeight)
                .background {
                    Capsule(style: .continuous)
                        .fill(
                            isStarButtonHovered
                                ? palette.buttonFillHover.color
                                : palette.buttonFill.color
                        )
                }
                .overlay {
                    Capsule(style: .continuous)
                        .strokeBorder(palette.buttonBorder.color, lineWidth: 1)
                        .allowsHitTesting(false)
                }
                .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(SettingsPressFeedbackButtonStyle(pressedScale: 0.98))
        .pointingHandCursorOnHover()
        .onHover { isStarButtonHovered = $0 }
        .animation(
            reduceMotion ? nil : .easeOut(duration: 0.15),
            value: isStarButtonHovered
        )
        .help("在 GitHub 为 MyToken 点星")
        .accessibilityLabel("在 GitHub 为 MyToken 点星")
        .accessibilityHint("在浏览器打开 MyToken 的 GitHub 仓库")
    }

    private var footer: some View {
        HStack(spacing: 6) {
            Text("谢谢你的到来。")
                .font(.system(size: 13))
                .foregroundStyle(palette.secondary.color)

            Image(systemName: "heart.fill")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(palette.footerHeart.color)
                .accessibilityHidden(true)
        }
        .padding(.top, 26)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("谢谢你的到来。")
    }

    private func openGitHub() {
        NSWorkspace.shared.open(SupportPageDesign.githubURL)
    }
}
