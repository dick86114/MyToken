import XCTest
@testable import RoutinUsage

final class UsageCardDragReorderGeometryTests: XCTestCase {
    func test拖拽目标索引按步长换算并取整() {
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: 0, fromIndex: 2), 2)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: 49, fromIndex: 2), 2)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: 50, fromIndex: 2), 3)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: -49, fromIndex: 2), 2)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: -50, fromIndex: 2), 1)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: 120, fromIndex: 1), 2)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: -1000, fromIndex: 2), 0)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: 1000, fromIndex: 2), 4)
    }

    func test拖拽目标索引处理空列表单卡片与越界起点() {
        XCTAssertEqual(dragTargetIndex(count: 0, itemHeight: 100, translation: 50, fromIndex: 0), 0)
        XCTAssertEqual(dragTargetIndex(count: 1, itemHeight: 100, translation: 50, fromIndex: 0), 0)
        XCTAssertEqual(dragTargetIndex(count: 4, itemHeight: 100, translation: 0, fromIndex: 9), 3)
        XCTAssertEqual(dragTargetIndex(count: 4, itemHeight: 100, translation: 0, fromIndex: -3), 0)
        XCTAssertEqual(dragTargetIndex(count: 4, itemHeight: 100, translation: -100, fromIndex: 9), 2)
        XCTAssertEqual(dragTargetIndex(count: 4, itemHeight: 100, translation: 100, fromIndex: -3), 1)
    }

    func test拖拽目标索引对极小高度与异常位移保持安全() {
        // 零、负、非有限的卡位高度不改变起点。
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 0, translation: 50, fromIndex: 2), 2)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: -10, translation: 50, fromIndex: 2), 2)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: .nan, translation: 50, fromIndex: 2), 2)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: .infinity, translation: 50, fromIndex: 2), 2)

        // 极小高度 / 极大位移不能触发 Int 转换溢出，结果收敛在首尾。
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 1e-9, translation: 50, fromIndex: 2), 4)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 1e-9, translation: -50, fromIndex: 2), 0)
        XCTAssertEqual(
            dragTargetIndex(count: 5, itemHeight: 100, translation: .greatestFiniteMagnitude, fromIndex: 2),
            4
        )
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: -1e300, fromIndex: 2), 0)

        // NaN 保持起点；正负无穷收敛到对应端点。
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: .nan, fromIndex: 2), 2)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: .infinity, fromIndex: 2), 4)
        XCTAssertEqual(dragTargetIndex(count: 5, itemHeight: 100, translation: -.infinity, fromIndex: 2), 0)
    }

    func test等高卡片按实际渲染高度换算与等步长结果一致() {
        let heights: [CGFloat] = [80, 80, 80, 80]
        let spacing: CGFloat = 7
        var translation: CGFloat = -210
        while translation <= 210 {
            XCTAssertEqual(
                UsageCardDragGeometry.targetIndex(
                    heights: heights,
                    spacing: spacing,
                    translation: translation,
                    fromIndex: 1
                ),
                dragTargetIndex(
                    count: heights.count,
                    itemHeight: heights[0] + spacing,
                    translation: translation,
                    fromIndex: 1
                ),
                "translation=\(translation)"
            )
            translation += 13
        }
    }

    func test变高卡片以槽位中心选择目标索引() {
        // 起点中心 = 200 / 2 = 100；被拖卡插入 0/1/2 号槽位时中心依次为 100、210、370。
        let heights: [CGFloat] = [200, 100, 150]
        XCTAssertEqual(
            UsageCardDragGeometry.targetIndex(heights: heights, spacing: 10, translation: 29, fromIndex: 0),
            0
        )
        XCTAssertEqual(
            UsageCardDragGeometry.targetIndex(heights: heights, spacing: 10, translation: 54, fromIndex: 0),
            0
        )
        XCTAssertEqual(
            UsageCardDragGeometry.targetIndex(heights: heights, spacing: 10, translation: 55, fromIndex: 0),
            1
        )
        XCTAssertEqual(
            UsageCardDragGeometry.targetIndex(heights: heights, spacing: 10, translation: 189, fromIndex: 0),
            1
        )
        XCTAssertEqual(
            UsageCardDragGeometry.targetIndex(heights: heights, spacing: 10, translation: 190, fromIndex: 0),
            2
        )
        XCTAssertEqual(
            UsageCardDragGeometry.targetIndex(heights: heights, spacing: 10, translation: 5000, fromIndex: 0),
            2
        )
        XCTAssertEqual(
            UsageCardDragGeometry.targetIndex(heights: heights, spacing: 10, translation: -5000, fromIndex: 2),
            0
        )
    }

    func test让位偏移按真实高度计算且其余卡片偏移等于新布局差() {
        let equalHeights: [CGFloat] = [100, 100, 100, 100]
        XCTAssertEqual(
            UsageCardDragGeometry.reorderOffsets(
                heights: equalHeights,
                spacing: 10,
                fromIndex: 0,
                targetIndex: 2
            ),
            [220, -110, -110, 0]
        )
        XCTAssertEqual(
            UsageCardDragGeometry.reorderOffsets(
                heights: equalHeights,
                spacing: 10,
                fromIndex: 2,
                targetIndex: 0
            ),
            [110, 110, -220, 0]
        )
        XCTAssertEqual(
            UsageCardDragGeometry.reorderOffsets(
                heights: equalHeights,
                spacing: 10,
                fromIndex: 1,
                targetIndex: 1
            ),
            [0, 0, 0, 0]
        )

        // 变高列表：被拖卡高度 200 + 间距 10，其余卡片整体让位 210。
        let variableHeights: [CGFloat] = [200, 100, 150]
        XCTAssertEqual(
            UsageCardDragGeometry.reorderOffsets(
                heights: variableHeights,
                spacing: 10,
                fromIndex: 0,
                targetIndex: 2
            ),
            [270, -210, -210]
        )
        XCTAssertEqual(
            UsageCardDragGeometry.reorderOffsets(
                heights: [100, 200, 150],
                spacing: 10,
                fromIndex: 1,
                targetIndex: 0
            ),
            [210, -110, 0]
        )
    }

    func test越界拖动采用橡胶带阻尼() {
        XCTAssertEqual(
            UsageCardDragGeometry.rubberBandedTranslation(40, lowerBound: -100, upperBound: 80),
            40
        )
        XCTAssertEqual(
            UsageCardDragGeometry.rubberBandedTranslation(-200, lowerBound: -100, upperBound: 80),
            -125
        )
        XCTAssertEqual(
            UsageCardDragGeometry.rubberBandedTranslation(180, lowerBound: -100, upperBound: 80),
            105
        )
        XCTAssertEqual(
            UsageCardDragGeometry.rubberBandedTranslation(-200, lowerBound: 80, upperBound: -100),
            -125
        )
        XCTAssertEqual(
            UsageCardDragGeometry.rubberBandedTranslation(.nan, lowerBound: -100, upperBound: 80),
            0
        )
        XCTAssertEqual(
            UsageCardDragGeometry.rubberBandedTranslation(.infinity, lowerBound: -100, upperBound: 80),
            80
        )
    }

    func test可见索引映射到完整顺序时跳过隐藏凭证() {
        let a = UUID()
        let hiddenBefore = UUID()
        let b = UUID()
        let c = UUID()
        let hiddenAfter = UUID()
        let d = UUID()
        let visible = [a, b, c, d]
        let full = [a, hiddenBefore, b, c, hiddenAfter, d]

        // 只含可见凭证时映射结果与可见目标索引一致。
        let plain = [a, b, c, d]
        XCTAssertEqual(
            UsageCardDragGeometry.fullOrderTargetIndex(
                visibleIDs: plain,
                fullIDs: plain,
                moving: b,
                toVisibleIndex: 3
            ),
            3
        )
        XCTAssertEqual(
            UsageCardDragGeometry.fullOrderTargetIndex(
                visibleIDs: plain,
                fullIDs: plain,
                moving: a,
                toVisibleIndex: 2
            ),
            2
        )

        // 隐藏凭证保持原位：拖 a 到可见索引 2（c 之前），应插在 d 之前。
        let aTarget = UsageCardDragGeometry.fullOrderTargetIndex(
            visibleIDs: visible,
            fullIDs: full,
            moving: a,
            toVisibleIndex: 2
        )
        XCTAssertEqual(aTarget, 4)
        let movedA = CredentialDisplayOrder(
            menuBarCredentialIDs: [a, d],
            popoverCredentialIDs: full
        ).moving(.popover, id: a, toIndex: aTarget)
        XCTAssertEqual(
            movedA.popoverCredentialIDs.filter { visible.contains($0) },
            [b, c, a, d]
        )
        XCTAssertEqual(movedA.popoverCredentialIDs.filter { !visible.contains($0) }, [hiddenBefore, hiddenAfter])

        // 拖 d 到可见索引 1（b 之前），应插在 b 之前且保留隐藏项位置。
        let dTarget = UsageCardDragGeometry.fullOrderTargetIndex(
            visibleIDs: visible,
            fullIDs: full,
            moving: d,
            toVisibleIndex: 1
        )
        XCTAssertEqual(dTarget, 2)
        let movedD = CredentialDisplayOrder(popoverCredentialIDs: full)
            .moving(.popover, id: d, toIndex: dTarget)
        XCTAssertEqual(movedD.popoverCredentialIDs.filter { visible.contains($0) }, [a, d, b, c])
        XCTAssertEqual(movedD.popoverCredentialIDs.filter { !visible.contains($0) }, [hiddenBefore, hiddenAfter])

        // 拖到可见末尾：插在最后一个可见凭证之后，隐藏项不被挤到可见区之前。
        let bTarget = UsageCardDragGeometry.fullOrderTargetIndex(
            visibleIDs: visible,
            fullIDs: full,
            moving: b,
            toVisibleIndex: 3
        )
        XCTAssertEqual(bTarget, 5)
        let movedB = CredentialDisplayOrder(popoverCredentialIDs: full)
            .moving(.popover, id: b, toIndex: bTarget)
        XCTAssertEqual(movedB.popoverCredentialIDs.filter { visible.contains($0) }, [a, c, d, b])
        XCTAssertEqual(movedB.popoverCredentialIDs.filter { !visible.contains($0) }, [hiddenBefore, hiddenAfter])
    }

    func test筛选或卡片不足两张时禁用拖拽() {
        XCTAssertFalse(isPopoverDragReorderEnabled(providerFilter: nil, visibleCardCount: 0))
        XCTAssertFalse(isPopoverDragReorderEnabled(providerFilter: nil, visibleCardCount: 1))
        XCTAssertTrue(isPopoverDragReorderEnabled(providerFilter: nil, visibleCardCount: 2))
        XCTAssertTrue(isPopoverDragReorderEnabled(providerFilter: nil, visibleCardCount: 8))
        XCTAssertFalse(isPopoverDragReorderEnabled(providerFilter: .glm, visibleCardCount: 2))
        XCTAssertFalse(isPopoverDragReorderEnabled(providerFilter: .deepseek, visibleCardCount: 8))
    }
}

@MainActor
final class UsageCardDragCoordinatorTests: XCTestCase {
    private let a = UUID()
    private let b = UUID()
    private let c = UUID()

    private func makeCoordinator(heights: [UUID: CGFloat] = [:]) -> UsageCardDragCoordinator {
        let coordinator = UsageCardDragCoordinator()
        for (id, height) in heights {
            coordinator.updateHeight(height, for: id)
        }
        return coordinator
    }

    func test拖拽期计算目标索引让位偏移并在松手提交() {
        let coordinator = makeCoordinator(heights: [a: 100, b: 100, c: 100])
        let ids = [a, b, c]
        var moved: [(UUID, Int)] = []

        coordinator.beginDrag(id: b, index: 1, ids: ids)
        XCTAssertTrue(coordinator.isDragging)
        XCTAssertEqual(coordinator.targetIndex, 1)

        coordinator.dragChanged(id: b, translation: 100, ids: ids, spacing: 0)
        XCTAssertEqual(coordinator.targetIndex, 2)
        XCTAssertEqual(
            coordinator.draggedOffset(for: b, ids: ids, spacing: 0),
            100
        )
        XCTAssertEqual(
            coordinator.visualOffset(for: c, index: 2, ids: ids, spacing: 0),
            -100
        )
        XCTAssertEqual(
            coordinator.visualOffset(for: a, index: 0, ids: ids, spacing: 0),
            0
        )

        coordinator.endDrag(
            id: b,
            translation: 100,
            ids: ids,
            spacing: 0,
            onMove: { moved.append(($0, $1)) }
        )

        XCTAssertEqual(moved.count, 1)
        XCTAssertEqual(moved.first?.0, b)
        XCTAssertEqual(moved.first?.1, 2)
        XCTAssertFalse(coordinator.isDragging)
        XCTAssertNil(coordinator.activeID)
        XCTAssertEqual(coordinator.translation, 0)
    }

    func test同位置松手与取消均不写入顺序() {
        let coordinator = makeCoordinator(heights: [a: 100, b: 100, c: 100])
        let ids = [a, b, c]
        var moved: [(UUID, Int)] = []

        coordinator.beginDrag(id: a, index: 0, ids: ids)
        coordinator.dragChanged(id: a, translation: 10, ids: ids, spacing: 0)
        coordinator.endDrag(
            id: a,
            translation: 10,
            ids: ids,
            spacing: 0,
            onMove: { moved.append(($0, $1)) }
        )
        XCTAssertTrue(moved.isEmpty)
        XCTAssertFalse(coordinator.isDragging)

        coordinator.beginDrag(id: a, index: 0, ids: ids)
        coordinator.dragChanged(id: a, translation: 200, ids: ids, spacing: 0)
        XCTAssertEqual(coordinator.targetIndex, 2)
        coordinator.cancelDrag()
        XCTAssertTrue(moved.isEmpty)
        XCTAssertFalse(coordinator.isDragging)
        XCTAssertNil(coordinator.startIndex)
        XCTAssertNil(coordinator.targetIndex)
        XCTAssertEqual(coordinator.translation, 0)
    }

    func test协调器拒绝卡片不足两张或索引不匹配的拖拽() {
        let coordinator = makeCoordinator(heights: [a: 100])

        coordinator.beginDrag(id: a, index: 0, ids: [a])
        XCTAssertFalse(coordinator.isDragging)

        coordinator.beginDrag(id: a, index: 0, ids: [b, a])
        XCTAssertFalse(coordinator.isDragging)

        coordinator.beginDrag(id: a, index: 5, ids: [a, b])
        XCTAssertFalse(coordinator.isDragging)

        coordinator.beginDrag(id: a, index: 0, ids: [a, b])
        XCTAssertTrue(coordinator.isDragging)
        coordinator.cancelDrag()
    }

    func test实际渲染高度参与变高列表的目标索引计算() {
        let coordinator = makeCoordinator(heights: [a: 200, b: 100, c: 150])
        let ids = [a, b, c]

        coordinator.beginDrag(id: a, index: 0, ids: ids)
        coordinator.dragChanged(id: a, translation: 54, ids: ids, spacing: 10)
        XCTAssertEqual(coordinator.targetIndex, 0)

        coordinator.dragChanged(id: a, translation: 55, ids: ids, spacing: 10)
        XCTAssertEqual(coordinator.targetIndex, 1)

        coordinator.dragChanged(id: a, translation: 190, ids: ids, spacing: 10)
        XCTAssertEqual(coordinator.targetIndex, 2)
        coordinator.cancelDrag()
    }

    func test高度测量忽略无效值并保持稳定() {
        let coordinator = UsageCardDragCoordinator()
        coordinator.updateHeight(120, for: a)
        coordinator.updateHeight(0, for: b)
        coordinator.updateHeight(-10, for: b)
        coordinator.updateHeight(.nan, for: b)
        XCTAssertEqual(coordinator.heights[a], 120)
        XCTAssertNil(coordinator.heights[b])

        coordinator.updateHeight(120.2, for: a)
        XCTAssertEqual(coordinator.heights[a], 120)
        coordinator.updateHeight(80, for: a)
        XCTAssertEqual(coordinator.heights[a], 80)
    }
}

@MainActor
final class UsageCardDragReorderOrderingWritebackTests: XCTestCase {
    func testController写回只重排弹窗顺序且菜单栏顺序不变() throws {
        let suiteName = "usage-card-drag-order.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let settings = AppSettings(defaults: defaults)
        let ids = (0..<5).map { _ in UUID() }
        settings.displayOrder = CredentialDisplayOrder(
            menuBarCredentialIDs: [ids[0], ids[2], ids[4]],
            popoverCredentialIDs: ids
        )
        let controller = CredentialOrderingController(
            settings: settings,
            addCredential: { _ in
                CredentialAddOutcome(saveResult: .saved, addedCredentialID: nil)
            },
            setKeyEnabled: { _, _ in },
            delete: { _ in }
        )

        controller.moving(.popover, id: ids[1], toIndex: 4)

        XCTAssertEqual(
            settings.displayOrder.popoverCredentialIDs,
            [ids[0], ids[2], ids[3], ids[4], ids[1]]
        )
        XCTAssertEqual(
            settings.displayOrder.menuBarCredentialIDs,
            [ids[0], ids[2], ids[4]]
        )
    }
}

final class UsageCardDragReorderSourceTests: XCTestCase {
    func test拖拽修饰器接入三档密度卡片并共用同一路径() throws {
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let drag = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsageCardDragReorder.swift"
        ])

        XCTAssertTrue(popover.contains("dragCoordinator = UsageCardDragCoordinator()"))
        XCTAssertTrue(popover.contains("usageRow(for: id, density: .compact)"))
        XCTAssertTrue(popover.contains("usageRow(for: id, density: .full)"))
        XCTAssertTrue(popover.contains("usageRow(for: id, density: .minimal)"))
        XCTAssertTrue(popover.contains("isPopoverDragReorderEnabled("))

        let usageRowStart = try XCTUnwrap(popover.range(of: "private func usageRow("))
        let usageRowEnd = try XCTUnwrap(popover.range(of: "/// 把可见列表中的拖拽落位"))
        let usageRowBody = String(popover[usageRowStart.lowerBound..<usageRowEnd.lowerBound])
        XCTAssertTrue(usageRowBody.contains(".usageCardDragReorder("))
        XCTAssertTrue(usageRowBody.contains("isEnabled: isDragReorderEnabled"))
        XCTAssertTrue(usageRowBody.contains("coordinator: dragCoordinator"))

        // 同一修饰器覆盖长按触发、竖向位移拖动、实际高度测量与抬起视觉。
        XCTAssertTrue(drag.contains("LongPressGesture("))
        XCTAssertTrue(drag.contains("longPressDuration: TimeInterval = 0.28"))
        XCTAssertTrue(drag.contains("minimumDistance: 0"))
        XCTAssertTrue(drag.contains("GeometryReader"))
        XCTAssertTrue(drag.contains("coordinator.updateHeight(proxy.size.height, for: id)"))
        XCTAssertTrue(drag.contains("UsageCardDragMetrics.liftedScale"))
        XCTAssertTrue(drag.contains(".shadow("))
        XCTAssertTrue(drag.contains("UsageCardDragGeometry.targetIndex("))
        XCTAssertTrue(drag.contains("UsageCardDragGeometry.reorderOffsets("))
        XCTAssertTrue(drag.contains("withAnimation(dragAnimation)"))
    }

    func test拖拽落位通过Controller写回弹窗顺序() throws {
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let environment = try TestSourceReader.read([
            "RoutinUsage", "App", "AppEnvironment.swift"
        ])
        let controller = try TestSourceReader.read([
            "RoutinUsage", "App", "StatusBarController.swift"
        ])

        XCTAssertTrue(popover.contains("movePopoverCredential("))
        XCTAssertTrue(popover.contains("UsageCardDragGeometry.fullOrderTargetIndex("))
        XCTAssertTrue(popover.contains("moveCredential(id, targetIndex)"))
        XCTAssertTrue(controller.contains("moveCredential: { id, targetIndex in"))
        XCTAssertTrue(controller.contains("environment.movePopoverCredential(id: id, toIndex: targetIndex)"))
        XCTAssertTrue(environment.contains("func movePopoverCredential(id: UUID, toIndex: Int)"))
        XCTAssertTrue(environment.contains("CredentialOrderingController("))
        XCTAssertTrue(environment.contains("controller.moving(.popover, id: id, toIndex: toIndex)"))
    }

    func test拖拽期间禁用滚动并屏蔽悬停按钮显隐() throws {
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let drag = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsageCardDragReorder.swift"
        ])

        XCTAssertTrue(popover.contains(".scrollDisabled(dragCoordinator.isDragging)"))
        XCTAssertTrue(popover.contains("UsageCardDragHoverShield()"))
        XCTAssertTrue(popover.contains(".allowsHitTesting(dragCoordinator.isDragging)"))
        XCTAssertTrue(popover.contains("coordinateSpace(name: UsageCardDragMetrics.coordinateSpaceName)"))
        XCTAssertTrue(popover.contains("if dragCoordinator.isReflowing,"))
        XCTAssertTrue(popover.contains("transaction.animation = animation"))
        XCTAssertTrue(popover.contains(".onChange(of: filteredPopoverKeyIDs)"))
        XCTAssertTrue(popover.contains("dragCoordinator.cancelDrag()"))

        // 取消通道：Escape 状态轮询、松手看门狗与视图消失回弹均不写入。
        XCTAssertTrue(drag.contains("CGEventSource.keyState"))
        XCTAssertTrue(drag.contains("func cancelDrag()"))
        XCTAssertTrue(drag.contains("cancelDragIfActive(id: id)"))
        XCTAssertTrue(drag.contains("timer.invalidate()"))
    }
}
