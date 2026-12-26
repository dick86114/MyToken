import SwiftUI

/// 匿名使用统计引导弹窗：在菜单栏弹窗内以模态覆盖层呈现，
/// 只负责收集用户意愿并回调，不直接修改匿名统计开关。
struct UsageAnalyticsPromptPopup: View {
    let onAccept: () -> Void
    let onDecline: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isAcceptHovered = false
    @State private var isDeclineHovered = false
    @State private var isCloseHovered = false

    private var accent: Color { CompactPopoverPalette.brand(colorScheme) }
    private var muted: Color { CompactPopoverPalette.subtitle(colorScheme) }
    private var bodyInk: Color { CompactPopoverPalette.chipText(colorScheme) }

    var body: some View {
        ZStack {
            Color.black.opacity(colorScheme == .dark ? 0.5 : 0.34)
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture(perform: onDecline)

            card
                .padding(.horizontal, 28)
                .onTapGesture {}
        }
        .onExitCommand(perform: onDecline)
        .accessibilityElement(children: .contain)
    }

    private var card: some View {
        VStack(alignment: .leading, spacing: 14) {
            header

            Text("MyToken 的匿名使用统计默认关闭。开启后只发送随机设备 ID、平台、应用版本、架构、系统版本与语言，用于统计版本分布与更新节奏；不包含账号、密钥、Token、用量、余额或任何个人数据。")
                .font(.system(size: 12.5))
                .foregroundStyle(bodyInk)
                .lineSpacing(3)
                .fixedSize(horizontal: false, vertical: true)

            Text("是否开启完全由你决定，不会影响用量监控与更新；之后也可以随时在「设置 → 帮助与更新 → 应用更新」中更改。")
                .font(.system(size: 11))
                .foregroundStyle(muted)
                .fixedSize(horizontal: false, vertical: true)

            HStack(spacing: 10) {
                declineButton
                acceptButton
            }
        }
        .padding(18)
        .frame(width: 340)
        .liquidGlassModalSurface()
        .accessibilityElement(children: .contain)
    }

    private var header: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: "chart.bar.xaxis")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(Color.white)
                .frame(width: 38, height: 38)
                .background {
                    RoundedRectangle(
                        cornerRadius: PopoverVisualPolicy.cornerRadius(for: .inner),
                        style: .continuous
                    )
                    .fill(accent)
                }
                .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 3) {
                Text("愿意帮助改进 MyToken 吗？")
                    .font(.system(size: 15, weight: .semibold))
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)

                Text("匿名使用统计默认关闭，完全由你决定")
                    .font(.system(size: 11.5))
                    .foregroundStyle(muted)
            }

            Spacer(minLength: 6)

            closeButton
        }
    }

    private var closeButton: some View {
        Button(action: onDecline) {
            Image(systemName: "xmark")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(isCloseHovered ? Color.primary : Color.secondary)
                .frame(width: 28, height: 28)
                .background {
                    Circle()
                        .fill(Color.primary.opacity(isCloseHovered ? 0.08 : 0.001))
                }
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .onHover { isCloseHovered = $0 }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.14), value: isCloseHovered)
        .help("关闭并暂不开启")
        .accessibilityLabel("关闭并暂不开启")
    }

    private var declineButton: some View {
        Button(action: onDecline) {
            Text("暂不开启")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(bodyInk)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 9)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .background {
            RoundedRectangle(
                cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button),
                style: .continuous
            )
            .fill(CompactPopoverPalette.chipFill(hovered: isDeclineHovered, colorScheme))
        }
        .overlay {
            RoundedRectangle(
                cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button),
                style: .continuous
            )
            .strokeBorder(CompactPopoverPalette.cardStroke(colorScheme), lineWidth: 1)
        }
        .onHover { isDeclineHovered = $0 }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.14), value: isDeclineHovered)
        .accessibilityLabel("暂不开启")
        .accessibilityHint("以后不再弹出匿名使用统计引导")
    }

    private var acceptButton: some View {
        Button(action: onAccept) {
            Text("愿意，去开启")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(Color.white)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 9)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .background {
            RoundedRectangle(
                cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button),
                style: .continuous
            )
            .fill(accent.opacity(isAcceptHovered ? 0.86 : 1))
        }
        .onHover { isAcceptHovered = $0 }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.14), value: isAcceptHovered)
        .accessibilityLabel("愿意，去开启")
        .accessibilityHint("打开设置的匿名使用统计开关位置，不会自动开启")
    }
}
