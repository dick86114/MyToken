import SwiftUI

/// 三段式密度切换（简洁/完整/极简）：支持直接点击和横向拖拽，拖拽时指示器与指针保持 1:1。
struct UsageCardDensitySegmentedControl: View {
    @Binding var selection: UsageCardDensity

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.appThemeFamily) private var themeFamily
    @Environment(\.appDecoration) private var appDecoration
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var dragTranslation: CGFloat = 0
    @State private var isDragging = false
    @State private var keyboardFocusActive = false
    @FocusState private var isFocused: Bool

    private let segmentWidth: CGFloat = 27
    private let segmentHeight: CGFloat = 23
    private let trackInset: CGFloat = 2

    private var densities: [UsageCardDensity] {
        UsageCardDensity.allCases
    }

    private var selectedIndex: Int {
        densities.firstIndex(of: selection) ?? 0
    }

    /// 拖拽过程中提前切换图标前景，避免松手后才出现颜色跳变。
    private var displayedIndex: Int {
        let position = CGFloat(selectedIndex) + dragTranslation / segmentWidth
        let index = Int((position + 0.5).rounded(.down))
        return min(max(index, 0), densities.count - 1)
    }

    private var animation: Animation {
        reduceMotion
            ? .easeOut(duration: 0.16)
            : .spring(response: 0.32, dampingFraction: 0.86)
    }

    var body: some View {
        ZStack(alignment: .leading) {
            selectionIndicator
                .offset(
                    x: CGFloat(selectedIndex) * segmentWidth
                        + rubberBandedTranslation(dragTranslation)
                )

            HStack(spacing: 0) {
                ForEach(densities, id: \.self) { density in
                    segmentButton(density)
                }
            }
        }
        .padding(trackInset)
        .frame(
            width: segmentWidth * CGFloat(densities.count) + trackInset * 2,
            height: segmentHeight + trackInset * 2
        )
        .background {
            trackBackground
        }
        .overlay {
            if isFocused, keyboardFocusActive {
                Capsule(style: .continuous)
                    .strokeBorder(Color.accentColor.opacity(0.72), lineWidth: 1)
                    .padding(-1.5)
            }
        }
        .contentShape(Capsule(style: .continuous))
        .simultaneousGesture(dragGesture)
        .focusable(true)
        .focused($isFocused)
        .focusEffectDisabled()
        .onKeyPress(.leftArrow) {
            keyboardFocusActive = true
            selectDensity(step: -1)
            return .handled
        }
        .onKeyPress(.rightArrow) {
            keyboardFocusActive = true
            selectDensity(step: 1)
            return .handled
        }
        .onKeyPress(.space) {
            keyboardFocusActive = true
            selectDensity(density(at: (selectedIndex + 1) % densities.count))
            return .handled
        }
        .onChange(of: isFocused) { _, focused in
            if !focused {
                keyboardFocusActive = false
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("卡片显示")
        .accessibilityValue(selection.title)
        .accessibilityHint("使用左右方向键切换简洁、完整或极简模式")
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment:
                selectDensity(step: 1)
            case .decrement:
                selectDensity(step: -1)
            @unknown default:
                break
            }
        }
    }

    private var band: PopoverBandStyle {
        themeFamily.bandStyle(dark: colorScheme == .dark)
    }

    private var selectionIndicator: some View {
        Capsule(style: .continuous)
            .fill(band.ink.opacity(0.94))
            .frame(width: segmentWidth, height: segmentHeight)
            .overlay {
                Capsule(style: .continuous)
                    .strokeBorder(
                        band.ink.opacity(0.16),
                        lineWidth: 1
                    )
            }
            .shadow(
                color: .black.opacity(colorScheme == .dark ? 0.24 : 0.08),
                radius: isDragging ? 4 : 2,
                y: isDragging ? 2 : 1
            )
            .animation(.easeOut(duration: 0.14), value: isDragging)
    }

    @ViewBuilder
    private var trackBackground: some View {
        let shape = Capsule(style: .continuous)
        let usesLiquidGlass = appDecoration == .liquidGlass && !reduceTransparency
        let dark = colorScheme == .dark

        if usesLiquidGlass {
            let tint = Color.white.opacity(PopoverLiquidGlassStyle.pillOpacity(dark: dark))
            let strokeColor = Color.white.opacity(dark ? 0.32 : 0.78)
            if #available(macOS 26.0, *) {
                shape
                    .fill(Color.clear)
                    .glassEffect(.clear.tint(tint).interactive(), in: shape)
                    .overlay {
                        shape.strokeBorder(strokeColor, lineWidth: 0.9)
                    }
            } else {
                shape
                    .fill(.ultraThinMaterial)
                    .overlay {
                        shape.fill(tint)
                    }
                    .overlay {
                        shape.strokeBorder(strokeColor, lineWidth: 0.9)
                    }
            }
        } else if #available(macOS 26.0, *) {
            shape
                .fill(band.pill)
                .glassEffect(
                    .regular.tint(band.pill),
                    in: shape
                )
                .overlay {
                    shape.strokeBorder(
                        band.stroke,
                        lineWidth: 0.8
                    )
                }
        } else {
            shape
                .fill(.ultraThinMaterial)
                .overlay {
                    shape.fill(band.pill)
                }
                .overlay {
                    shape.strokeBorder(
                        band.stroke,
                        lineWidth: 0.8
                    )
                }
        }
    }

    private func segmentButton(_ density: UsageCardDensity) -> some View {
        let index = densities.firstIndex(of: density) ?? 0
        let isHighlighted = displayedIndex == index

        return Button {
            isFocused = true
            keyboardFocusActive = false
            selectDensity(density)
        } label: {
            Image(systemName: iconName(for: density))
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(
                    isHighlighted
                        ? band.solid
                        : band.ink.opacity(0.62)
                )
                .frame(width: segmentWidth, height: segmentHeight)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .focusable(false)
        .accessibilityLabel(density.title)
        .help(density.title)
        .accessibilityAddTraits(selection == density ? [.isSelected] : [])
    }

    private func selectDensity(_ density: UsageCardDensity) {
        withAnimation(animation) {
            selection = density
            dragTranslation = 0
        }
    }

    private func density(at index: Int) -> UsageCardDensity {
        densities[min(max(index, 0), densities.count - 1)]
    }

    private func selectDensity(step: Int) {
        selectDensity(density(at: selectedIndex + step))
    }

    private var dragGesture: some Gesture {
        DragGesture(minimumDistance: 6)
            .onChanged { value in
                guard abs(value.translation.width) >= abs(value.translation.height) else {
                    return
                }
                keyboardFocusActive = false
                isDragging = true
                dragTranslation = value.translation.width
            }
            .onEnded { value in
                guard isDragging else { return }

                let projectedPosition = CGFloat(selectedIndex)
                    + value.predictedEndTranslation.width / segmentWidth
                let targetIndex = min(max(Int(projectedPosition.rounded()), 0), densities.count - 1)
                let target = densities[targetIndex]

                withAnimation(animation) {
                    selection = target
                    dragTranslation = 0
                }
                isDragging = false
            }
    }

    private func iconName(for density: UsageCardDensity) -> String {
        switch density {
        case .compact:
            return "rectangle.stack"
        case .full:
            return "list.bullet.rectangle"
        case .minimal:
            return "rectangle.compress.vertical"
        }
    }

    /// 越界后逐渐降低跟随幅度，给出可感知但不会脱离轨道的边界反馈。
    private func rubberBandedTranslation(_ translation: CGFloat) -> CGFloat {
        let lowerBound = -CGFloat(selectedIndex) * segmentWidth
        let upperBound = CGFloat(densities.count - 1 - selectedIndex) * segmentWidth

        if translation < lowerBound {
            return lowerBound + (translation - lowerBound) * 0.22
        }
        if translation > upperBound {
            return upperBound + (translation - upperBound) * 0.22
        }
        return translation
    }
}
