import AppKit
import Observation
import SwiftUI

/// 弹窗首页卡片拖拽排序的交互与布局参数。
enum UsageCardDragMetrics {
    /// 长按进入拖拽的阈值时长（秒）。
    static let longPressDuration: TimeInterval = 0.28
    /// 长按期间允许的最大指针位移；超过则取消长按，不干扰点击与拖动。
    static let longPressMaximumDistance: CGFloat = 10
    /// 拖拽中的卡片抬起反馈：轻微放大加阴影，沿用现有卡片材质参数。
    static let liftedScale: CGFloat = 1.02
    static let liftedShadowOpacity: Double = 0.18
    static let liftedShadowRadius: CGFloat = 14
    static let liftedShadowOffsetY: CGFloat = 6
    /// 拖出列表首尾时的橡胶带阻尼。
    static let boundaryRubberBandFactor: CGFloat = 0.25
    /// 拖拽手势使用的坐标空间名。
    static let coordinateSpaceName = "UsagePopoverCardDragReorder"
}

/// 卡片数不足两张，或当前供应商筛选非「全部」时禁用拖拽：
/// 筛选态下可见索引与持久化顺序的索引会错位，保持原状不给提示即可。
func isPopoverDragReorderEnabled(
    providerFilter: ProviderID?,
    visibleCardCount: Int
) -> Bool {
    providerFilter == nil && visibleCardCount >= 2
}

/// 等步长卡片：把竖向位移换算为落位索引。
///
/// - Parameters:
///   - count: 卡片总数。
///   - itemHeight: 单个卡位步长（卡片渲染高度 + 行间距）。
///   - translation: 相对起拖点的竖向位移，向下为正。
///   - fromIndex: 被拖拽卡片的起始索引。
func dragTargetIndex(
    count: Int,
    itemHeight: CGFloat,
    translation: CGFloat,
    fromIndex: Int
) -> Int {
    guard count > 0 else { return 0 }
    guard count > 1 else { return 0 }
    let clampedStart = max(0, min(fromIndex, count - 1))
    guard itemHeight.isFinite, itemHeight > 0 else { return clampedStart }
    if translation.isNaN { return clampedStart }
    if translation == .infinity { return count - 1 }
    if translation == -.infinity { return 0 }
    guard translation.isFinite else { return clampedStart }

    let rawSteps = (translation / itemHeight).rounded()
    // 极小 itemHeight 或超大位移会让比值超出 Int 的表示范围，先按首尾收敛。
    if !rawSteps.isFinite || rawSteps >= CGFloat(count - 1) { return count - 1 }
    if rawSteps <= -CGFloat(count - 1) { return 0 }
    let steps = Int(rawSteps)
    return max(0, min(count - 1, clampedStart + steps))
}

/// 拖拽排序的几何纯函数：目标索引、让位偏移、越界阻尼与完整顺序映射。
enum UsageCardDragGeometry {
    /// 变高卡片：按各自实际渲染高度计算槽位中心，取离被拖卡中心最近的目标槽位。
    static func targetIndex(
        heights: [CGFloat],
        spacing: CGFloat,
        translation: CGFloat,
        fromIndex: Int
    ) -> Int {
        let count = heights.count
        guard count > 0 else { return 0 }
        guard count > 1 else { return 0 }
        let start = max(0, min(fromIndex, count - 1))
        let safeSpacing = spacing.isFinite ? max(0, spacing) : 0
        let heightsAreValid = heights.allSatisfy { $0.isFinite && $0 > 0 }

        if !heightsAreValid || !translation.isFinite {
            let draggedHeight = heights.indices.contains(start) ? heights[start] : 0
            let fallbackHeight = (draggedHeight.isFinite && draggedHeight > 0)
                ? draggedHeight
                : 64
            return dragTargetIndex(
                count: count,
                itemHeight: fallbackHeight + safeSpacing,
                translation: translation,
                fromIndex: start
            )
        }

        let draggedHeight = heights[start]
        let isUniform = heights.allSatisfy { abs($0 - draggedHeight) < 0.5 }
        if isUniform {
            return dragTargetIndex(
                count: count,
                itemHeight: draggedHeight + safeSpacing,
                translation: translation,
                fromIndex: start
            )
        }

        let naturalTop = heights[..<start].reduce(0, +)
            + safeSpacing * CGFloat(start)
        let draggedCenter = naturalTop + draggedHeight / 2 + translation

        var remaining = heights
        remaining.remove(at: start)

        var bestIndex = start
        var bestDistance = CGFloat.infinity
        var cumulative: CGFloat = 0
        for target in 0...remaining.count {
            let slotCenter = cumulative
                + safeSpacing * CGFloat(target)
                + draggedHeight / 2
            let distance = abs(draggedCenter - slotCenter)
            if distance < bestDistance - 0.001 {
                bestDistance = distance
                bestIndex = target
            } else if abs(distance - bestDistance) <= 0.001,
                      translation >= 0,
                      target > bestIndex {
                // 恰好落在两槽中点时向拖动方向取整，与等步长版本的 .rounded() 一致。
                bestIndex = target
            }
            if target < remaining.count {
                cumulative += remaining[target]
            }
        }
        return max(0, min(count - 1, bestIndex))
    }

    /// 让位偏移：返回原索引顺序下每张卡片从自然位置到「被拖卡插入 targetIndex」布局的位移。
    /// 被拖卡自身返回它在新布局中的位移，调用方可选择性使用。
    static func reorderOffsets(
        heights: [CGFloat],
        spacing: CGFloat,
        fromIndex: Int,
        targetIndex: Int
    ) -> [CGFloat] {
        let count = heights.count
        guard count > 0, heights.indices.contains(fromIndex) else { return [] }
        let clampedTarget = max(0, min(targetIndex, count - 1))
        guard clampedTarget != fromIndex else {
            return [CGFloat](repeating: 0, count: count)
        }

        let safeSpacing = spacing.isFinite ? max(0, spacing) : 0
        let safeHeights = heights.map { ($0.isFinite && $0 > 0) ? $0 : 0 }

        var naturalTops = [CGFloat](repeating: 0, count: count)
        var cursor: CGFloat = 0
        for index in 0..<count {
            naturalTops[index] = cursor
            cursor += safeHeights[index] + safeSpacing
        }

        var targetOrder = Array(0..<count)
        targetOrder.remove(at: fromIndex)
        targetOrder.insert(fromIndex, at: clampedTarget)

        var targetTops = [CGFloat](repeating: 0, count: count)
        cursor = 0
        for (slot, originalIndex) in targetOrder.enumerated() {
            if slot > 0 { cursor += safeSpacing }
            targetTops[originalIndex] = cursor
            cursor += safeHeights[originalIndex]
        }

        return (0..<count).map { index in
            targetTops[index] - naturalTops[index]
        }
    }

    /// 拖出首尾后的橡胶带阻尼；区间内保持 1:1 跟随。
    static func rubberBandedTranslation(
        _ translation: CGFloat,
        lowerBound: CGFloat,
        upperBound: CGFloat
    ) -> CGFloat {
        let low = min(lowerBound, upperBound)
        let high = max(lowerBound, upperBound)
        guard translation.isFinite else {
            if translation.isNaN { return 0 }
            return translation > 0 ? high : low
        }
        if translation < low {
            return low + (translation - low) * UsageCardDragMetrics.boundaryRubberBandFactor
        }
        if translation > high {
            return high + (translation - high) * UsageCardDragMetrics.boundaryRubberBandFactor
        }
        return translation
    }

    /// 把可见卡片列表中的目标位置换算为 `popoverCredentialIDs` 完整数组中的插入位置。
    /// 停用/隐藏的凭证在完整数组中保留原位，不会因为可见卡片重排而被挤走。
    static func fullOrderTargetIndex(
        visibleIDs: [UUID],
        fullIDs: [UUID],
        moving id: UUID,
        toVisibleIndex target: Int
    ) -> Int {
        guard visibleIDs.contains(id) else {
            return max(0, min(target, fullIDs.count))
        }
        let remainingVisible = visibleIDs.filter { $0 != id }
        let remainingFull = fullIDs.filter { $0 != id }
        guard !remainingVisible.isEmpty else { return 0 }
        let bounded = max(0, min(target, remainingVisible.count))
        if bounded < remainingVisible.count {
            let anchor = remainingVisible[bounded]
            if let anchorIndex = remainingFull.firstIndex(of: anchor) {
                return anchorIndex
            }
        } else if let lastVisible = remainingVisible.last,
                  let lastIndex = remainingFull.firstIndex(of: lastVisible) {
            return lastIndex + 1
        }
        return max(0, min(bounded, remainingFull.count))
    }
}

/// 弹窗首页卡片拖拽排序的共享状态：长按进入、位移→目标索引、让位偏移与提交/取消。
@MainActor
@Observable
final class UsageCardDragCoordinator {
    private(set) var activeID: UUID?
    private(set) var startIndex: Int?
    private(set) var targetIndex: Int?
    private(set) var translation: CGFloat = 0
    private(set) var heights: [UUID: CGFloat] = [:]
    /// 拖拽或落位动画进行中：用于在列表的 `.transaction { $0.animation = nil }` 内恢复拖拽动画。
    private(set) var isReflowing = false
    private(set) var reflowAnimation: Animation?

    @ObservationIgnored private var pendingID: UUID?
    @ObservationIgnored private var pendingTranslation: CGFloat = 0
    @ObservationIgnored private var dragAnimation: Animation?
    @ObservationIgnored private var escapeMonitor: Timer?
    @ObservationIgnored private var mouseUpPendingTicks = 0
    @ObservationIgnored private var reflowResetTask: Task<Void, Never>?

    var isDragging: Bool { activeID != nil }

    func updateHeight(_ height: CGFloat, for id: UUID) {
        guard height.isFinite, height > 0 else { return }
        if let existing = heights[id], abs(existing - height) < 0.5 { return }
        heights[id] = height
    }

    func recordPendingTranslation(_ translation: CGFloat, for id: UUID) {
        guard activeID == nil else { return }
        pendingID = id
        pendingTranslation = translation.isFinite ? translation : 0
    }

    func clearPendingTranslation(for id: UUID) {
        guard activeID == nil, pendingID == id else { return }
        pendingID = nil
        pendingTranslation = 0
    }

    func beginDrag(
        id: UUID,
        index: Int,
        ids: [UUID],
        animation: Animation? = nil
    ) {
        guard activeID == nil,
              ids.count >= 2,
              ids.indices.contains(index),
              ids[index] == id
        else { return }

        reflowResetTask?.cancel()
        activeID = id
        startIndex = index
        targetIndex = index
        translation = pendingID == id ? pendingTranslation : 0
        dragAnimation = animation
        reflowAnimation = animation
        isReflowing = true
        installEscapeMonitor()
    }

    func dragChanged(
        id: UUID,
        translation: CGFloat,
        ids: [UUID],
        spacing: CGFloat
    ) {
        guard activeID == id else {
            recordPendingTranslation(translation, for: id)
            return
        }
        let safeTranslation = translation.isFinite ? translation : 0
        self.translation = safeTranslation
        pendingTranslation = safeTranslation
        guard let startIndex else { return }

        let target = resolvedTargetIndex(
            ids: ids,
            spacing: spacing,
            translation: safeTranslation,
            fromIndex: startIndex
        )
        guard target != targetIndex else { return }

        reflowAnimation = dragAnimation
        if let dragAnimation {
            withAnimation(dragAnimation) {
                targetIndex = target
            }
        } else {
            targetIndex = target
        }
    }

    func endDrag(
        id: UUID,
        translation: CGFloat,
        ids: [UUID],
        spacing: CGFloat,
        onMove: (UUID, Int) -> Void
    ) {
        guard activeID == id, let startIndex else {
            clearPendingTranslation(for: id)
            return
        }
        let safeTranslation = translation.isFinite ? translation : self.translation
        let finalTarget = resolvedTargetIndex(
            ids: ids,
            spacing: spacing,
            translation: safeTranslation,
            fromIndex: startIndex
        )
        let shouldMove = finalTarget != startIndex && ids.count >= 2

        removeEscapeMonitor()
        let animation = dragAnimation
        reflowAnimation = animation
        isReflowing = true

        let reset = {
            self.activeID = nil
            self.startIndex = nil
            self.targetIndex = nil
            self.translation = 0
            self.pendingID = nil
            self.pendingTranslation = 0
        }

        if let animation {
            withAnimation(animation) {
                if shouldMove { onMove(id, finalTarget) }
                reset()
            }
        } else {
            if shouldMove { onMove(id, finalTarget) }
            reset()
        }
        scheduleReflowReset()
    }

    /// Escape、视图消失或外部列表变化时回弹，不写回顺序。
    func cancelDrag() {
        guard activeID != nil else { return }
        removeEscapeMonitor()
        let animation = dragAnimation
        reflowAnimation = animation
        isReflowing = true

        let reset = {
            self.activeID = nil
            self.startIndex = nil
            self.targetIndex = nil
            self.translation = 0
            self.pendingID = nil
            self.pendingTranslation = 0
        }
        if let animation {
            withAnimation(animation) {
                reset()
            }
        } else {
            reset()
        }
        scheduleReflowReset()
    }

    func cancelDragIfActive(id: UUID) {
        guard activeID == id else { return }
        cancelDrag()
    }

    /// 拖拽中同一张卡片的跟随位移（含首尾橡胶带阻尼）。
    func draggedOffset(for id: UUID, ids: [UUID], spacing: CGFloat) -> CGFloat {
        guard activeID == id, let startIndex, ids.indices.contains(startIndex) else {
            return 0
        }
        let resolved = resolvedHeights(for: ids)
        guard resolved.count == ids.count, resolved.indices.contains(startIndex) else {
            return translation
        }
        let safeSpacing = spacing.isFinite ? max(0, spacing) : 0
        let draggedHeight = resolved[startIndex]
        let naturalTop = resolved[..<startIndex].reduce(0, +)
            + safeSpacing * CGFloat(startIndex)
        let totalHeight = resolved.reduce(0, +)
            + safeSpacing * CGFloat(max(0, resolved.count - 1))
        let maxTop = max(0, totalHeight - draggedHeight)
        let lowerBound = -naturalTop
        let upperBound = max(lowerBound, maxTop - naturalTop)
        return UsageCardDragGeometry.rubberBandedTranslation(
            translation,
            lowerBound: lowerBound,
            upperBound: upperBound
        )
    }

    /// 其余卡片为被拖卡让位的偏移；被拖卡与无拖拽时返回 0。
    func visualOffset(
        for id: UUID,
        index: Int,
        ids: [UUID],
        spacing: CGFloat
    ) -> CGFloat {
        guard let activeID,
              activeID != id,
              let startIndex,
              let targetIndex,
              startIndex != targetIndex,
              ids.indices.contains(index),
              index < ids.count
        else { return 0 }
        let resolved = resolvedHeights(for: ids)
        let offsets = UsageCardDragGeometry.reorderOffsets(
            heights: resolved,
            spacing: spacing,
            fromIndex: startIndex,
            targetIndex: targetIndex
        )
        return offsets.indices.contains(index) ? offsets[index] : 0
    }

    private func resolvedTargetIndex(
        ids: [UUID],
        spacing: CGFloat,
        translation: CGFloat,
        fromIndex: Int
    ) -> Int {
        guard ids.indices.contains(fromIndex) else { return fromIndex }
        let resolved = resolvedHeights(for: ids)
        return UsageCardDragGeometry.targetIndex(
            heights: resolved,
            spacing: spacing,
            translation: translation,
            fromIndex: fromIndex
        )
    }

    private func resolvedHeights(for ids: [UUID]) -> [CGFloat] {
        let raw = ids.map { id -> CGFloat? in
            guard let height = heights[id], height.isFinite, height > 0 else {
                return nil
            }
            return height
        }
        let known = raw.compactMap { $0 }
        let fallback: CGFloat
        if let activeID,
           let activeHeight = heights[activeID],
           activeHeight.isFinite,
           activeHeight > 0 {
            fallback = activeHeight
        } else if !known.isEmpty {
            fallback = known.reduce(0, +) / CGFloat(known.count)
        } else {
            fallback = 64
        }
        return raw.map { $0 ?? fallback }
    }

    private static let escapeKeyCode: CGKeyCode = 53
    private static let escapePollInterval: TimeInterval = 1.0 / 60.0
    private static let mouseUpWatchdogTicks = 12

    private func installEscapeMonitor() {
        guard escapeMonitor == nil else { return }
        mouseUpPendingTicks = 0
        let timer = Timer(timeInterval: Self.escapePollInterval, repeats: true) { [weak self] timer in
            guard self != nil else {
                timer.invalidate()
                return
            }
            MainActor.assumeIsolated {
                self?.pollDragCancellation()
            }
        }
        RunLoop.main.add(timer, forMode: .common)
        escapeMonitor = timer
    }

    private func pollDragCancellation() {
        guard activeID != nil else {
            removeEscapeMonitor()
            return
        }
        let escapeDown = CGEventSource.keyState(.combinedSessionState, key: Self.escapeKeyCode)
            || CGEventSource.keyState(.hidSystemState, key: Self.escapeKeyCode)
        if escapeDown {
            cancelDrag()
            return
        }
        let mouseDown = CGEventSource.buttonState(.combinedSessionState, button: .left)
            || NSEvent.pressedMouseButtons & 0x1 != 0
        if mouseDown {
            mouseUpPendingTicks = 0
        } else {
            mouseUpPendingTicks += 1
            if mouseUpPendingTicks >= Self.mouseUpWatchdogTicks {
                cancelDrag()
            }
        }
    }

    private func removeEscapeMonitor() {
        escapeMonitor?.invalidate()
        escapeMonitor = nil
        mouseUpPendingTicks = 0
    }

    private func scheduleReflowReset() {
        reflowResetTask?.cancel()
        reflowResetTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .milliseconds(450))
            guard !Task.isCancelled, let self, !self.isDragging else { return }
            self.isReflowing = false
            self.reflowAnimation = nil
        }
    }
}

/// 拖拽期间覆盖列表的透明悬停屏障：阻止卡片内的 `.onHover`（如极简模式 logo 的点击刷新
/// 手型光标/悬停提示、官网链接悬停）在指针经过时触发，不拦截已进入拖拽的手势。
struct UsageCardDragHoverShield: View {
    var body: some View {
        Rectangle()
            .fill(Color.clear)
            .contentShape(Rectangle())
            .onHover { _ in }
            .accessibilityHidden(true)
    }
}

/// 三档密度卡片共用的拖拽排序修饰器：
/// 长按 ≈0.28s 抬起 → 竖向拖动计算目标索引并让位其他卡片 → 松手提交；
/// 可按实际渲染高度测量卡片；拖拽期间由 `UsageCardDragHoverShield` 拦截悬停反馈。
struct UsageCardDragReorderModifier: ViewModifier {
    let id: UUID
    let index: Int
    let ids: [UUID]
    let spacing: CGFloat
    let isEnabled: Bool
    let coordinator: UsageCardDragCoordinator
    let onMove: (UUID, Int) -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var isActive: Bool { coordinator.activeID == id }

    private var dragAnimation: Animation? {
        reduceMotion
            ? nil
            : .interactiveSpring(response: 0.24, dampingFraction: 0.86)
    }

    private var offset: CGFloat {
        if isActive {
            return coordinator.draggedOffset(for: id, ids: ids, spacing: spacing)
        }
        return coordinator.visualOffset(
            for: id,
            index: index,
            ids: ids,
            spacing: spacing
        )
    }

    func body(content: Content) -> some View {
        content
            .background(
                GeometryReader { proxy in
                    Color.clear
                        .onAppear {
                            coordinator.updateHeight(proxy.size.height, for: id)
                        }
                        .onChange(of: proxy.size.height) { _, height in
                            coordinator.updateHeight(height, for: id)
                        }
                }
            )
            .contentShape(Rectangle())
            .simultaneousGesture(
                longPressGesture,
                including: isEnabled ? .all : .none
            )
            .simultaneousGesture(
                dragGesture,
                including: isEnabled ? .all : .none
            )
            .scaleEffect(isActive ? UsageCardDragMetrics.liftedScale : 1)
            .shadow(
                color: .black.opacity(
                    isActive ? UsageCardDragMetrics.liftedShadowOpacity : 0
                ),
                radius: isActive ? UsageCardDragMetrics.liftedShadowRadius : 0,
                y: isActive ? UsageCardDragMetrics.liftedShadowOffsetY : 0
            )
            .offset(y: offset)
            .zIndex(isActive ? 10 : 0)
            .transaction { transaction in
                if isActive {
                    transaction.animation = nil
                }
            }
            .onDisappear {
                coordinator.cancelDragIfActive(id: id)
            }
    }

    private var longPressGesture: some Gesture {
        LongPressGesture(
            minimumDuration: UsageCardDragMetrics.longPressDuration,
            maximumDistance: UsageCardDragMetrics.longPressMaximumDistance
        )
        .onEnded { _ in
            coordinator.beginDrag(
                id: id,
                index: index,
                ids: ids,
                animation: dragAnimation
            )
        }
    }

    private var dragGesture: some Gesture {
        DragGesture(
            minimumDistance: 0,
            coordinateSpace: .named(UsageCardDragMetrics.coordinateSpaceName)
        )
        .onChanged { value in
            coordinator.dragChanged(
                id: id,
                translation: value.translation.height,
                ids: ids,
                spacing: spacing
            )
        }
        .onEnded { value in
            if coordinator.activeID == id {
                coordinator.endDrag(
                    id: id,
                    translation: value.translation.height,
                    ids: ids,
                    spacing: spacing,
                    onMove: onMove
                )
            } else {
                coordinator.clearPendingTranslation(for: id)
            }
        }
    }
}

extension View {
    /// 接入弹窗首页卡片长按拖拽排序。
    func usageCardDragReorder(
        id: UUID,
        index: Int,
        ids: [UUID],
        spacing: CGFloat,
        isEnabled: Bool,
        coordinator: UsageCardDragCoordinator,
        onMove: @escaping (UUID, Int) -> Void
    ) -> some View {
        modifier(
            UsageCardDragReorderModifier(
                id: id,
                index: index,
                ids: ids,
                spacing: spacing,
                isEnabled: isEnabled,
                coordinator: coordinator,
                onMove: onMove
            )
        )
    }
}
