import SwiftUI

struct ProviderFilterOption: Equatable, Identifiable {
    let providerID: ProviderID?
    let title: String
    let count: Int

    var id: ProviderID? { providerID }
    var menuTitle: String { "\(title)（\(count)）" }
}

enum ProviderFilterMenuModel {
    static func options(
        counts: [ProviderID: Int],
        allCount: Int,
        providerName: (ProviderID) -> String
    ) -> [ProviderFilterOption] {
        var options = [
            ProviderFilterOption(providerID: nil, title: "全部", count: allCount)
        ]
        for providerID in ProviderID.allCases where (counts[providerID] ?? 0) > 0 {
            options.append(
                ProviderFilterOption(
                    providerID: providerID,
                    title: providerName(providerID),
                    count: counts[providerID] ?? 0
                )
            )
        }
        return options
    }

    static func buttonTitle(
        selectedProviderID: ProviderID?,
        providerName: (ProviderID) -> String
    ) -> String {
        if let selectedProviderID {
            return providerName(selectedProviderID)
        }
        return "全部"
    }
}

struct ProviderFilterMenu: View {
    @Binding var selection: ProviderID?
    let options: [ProviderFilterOption]

    @State private var isHovered = false
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.appThemeFamily) private var themeFamily
    @Environment(\.appDecoration) private var appDecoration
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    private var usesLiquidGlass: Bool {
        appDecoration == .liquidGlass && !reduceTransparency
    }

    private var selectedTitle: String {
        if let selection {
            let title = options.first { $0.id == selection }?.title ?? selection.rawValue
            return title
        }
        return "全部"
    }

    var body: some View {
        Menu {
            Picker(selection: $selection) {
                ForEach(options) { option in
                    Text(option.menuTitle)
                        .tag(option.id as ProviderID?)
                }
            } label: {
                EmptyView()
            }
            .labelsHidden()
            .pickerStyle(.inline)
        } label: {
            filterChip
        }
        .buttonStyle(.plain)
        .menuIndicator(.hidden)
        .fixedSize()
        .accessibilityLabel("供应商筛选，当前：\(selectedTitle)")
        .accessibilityHint("选择供应商筛选账户用量")
    }

    private var filterChip: some View {
        let band = themeFamily.bandStyle(dark: colorScheme == .dark)
        return HStack(spacing: 6) {
            FunnelIcon()
                .stroke(
                    band.sub,
                    style: StrokeStyle(lineWidth: 1.15, lineCap: .round, lineJoin: .round)
                )
                .frame(width: 11, height: 11)
                .foregroundStyle(band.sub)
            Text(selectedTitle)
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(band.ink)
                .lineLimit(1)
            Image(systemName: "chevron.down")
                .font(.system(size: 8, weight: .semibold))
                .foregroundStyle(band.sub)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background {
            chipBackground(band: band)
        }
        .overlay {
            RoundedRectangle(cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button), style: .continuous)
                .strokeBorder(
                    usesLiquidGlass
                        ? Color.white.opacity(colorScheme == .dark ? 0.32 : 0.78)
                        : band.stroke,
                    lineWidth: 1
                )
                .allowsHitTesting(false)
        }
        .onHover { isHovered = $0 }
    }

    @ViewBuilder
    private func chipBackground(band: PopoverBandStyle) -> some View {
        let shape = RoundedRectangle(cornerRadius: PopoverVisualPolicy.cornerRadius(for: .button), style: .continuous)
        if usesLiquidGlass {
            let dark = colorScheme == .dark
            let baseAlpha = PopoverLiquidGlassStyle.pillOpacity(dark: dark)
            let tintOpacity = isHovered ? baseAlpha + 0.10 : baseAlpha
            let tint = Color.white.opacity(tintOpacity)
            if #available(macOS 26.0, *) {
                shape
                    .fill(Color.clear)
                    .glassEffect(.clear.tint(tint).interactive(), in: shape)
            } else {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(tint)
                }
            }
        } else {
            shape.fill(isHovered ? band.ink.opacity(0.14) : band.pill)
        }
    }
}

/// 设计稿中的漏斗筛选图标；SF Symbols 的 decrease 系列更像滑杆，这里单独绘制。
private struct FunnelIcon: Shape {
    func path(in rect: CGRect) -> Path {
        let width = rect.width
        let height = rect.height
        var path = Path()
        path.move(to: CGPoint(x: width * 0.08, y: height * 0.12))
        path.addLine(to: CGPoint(x: width * 0.92, y: height * 0.12))
        path.addLine(to: CGPoint(x: width * 0.61, y: height * 0.51))
        path.addLine(to: CGPoint(x: width * 0.61, y: height * 0.84))
        path.addLine(to: CGPoint(x: width * 0.39, y: height * 0.95))
        path.addLine(to: CGPoint(x: width * 0.39, y: height * 0.51))
        path.closeSubpath()
        return path
    }
}
