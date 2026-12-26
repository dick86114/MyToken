import XCTest
@testable import RoutinUsage

@MainActor
final class CredentialManagementViewTests: XCTestCase {
    func test紧凑凭证行提供独立提醒设置入口() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialManagementView.swift"
        ])
        let rowSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "Components", "CredentialCompactRow.swift"
        ])

        XCTAssertTrue(rowSource.contains("bell.badge"))
        XCTAssertTrue(source.contains("提醒设置"))
        XCTAssertTrue(rowSource.contains("提醒设置"))
        XCTAssertTrue(source.contains("CredentialAlertSettingsView"))
        XCTAssertTrue(source.contains("CredentialAlertSettingsPresentation"))
        XCTAssertTrue(source.contains(".liquidGlassOverlay(item: $alertSettingsPresentation)"))
        XCTAssertTrue(source.contains("model: presentation.model"))
    }

    func test编辑弹窗保护未保存内容且其他弹窗仍支持焦外关闭() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialManagementView.swift"
        ])
        let surface = try TestSourceReader.read([
            "RoutinUsage", "Views", "LiquidGlassSurface.swift"
        ])

        XCTAssertTrue(source.contains(".liquidGlassOverlay("))
        XCTAssertTrue(source.contains("item: $editor"))
        XCTAssertTrue(source.contains("dismissOnBackgroundTap: false"))
        XCTAssertTrue(source.contains("dismissOnEscape: false"))
        XCTAssertTrue(source.contains(".liquidGlassOverlay(item: $detailsState)"))
        XCTAssertFalse(source.contains(".sheet(item: $editor)"))
        XCTAssertFalse(source.contains(".sheet(item: $alertSettingsPresentation)"))
        XCTAssertTrue(surface.contains("LiquidGlassOverlay"))
        XCTAssertTrue(surface.contains("onTapGesture {"))
        XCTAssertTrue(surface.contains("dismissOnBackgroundTap"))
        XCTAssertTrue(surface.contains(".liquidGlassModalSurface()"))
    }

    func test凭证编辑器弹窗在固定宽度内滚动适配内容() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "CredentialEditorView.swift"
        ])

        XCTAssertTrue(source.contains(".frame(width: 680)"))
        XCTAssertTrue(source.contains("ScrollView(.vertical, showsIndicators: false)"))
        XCTAssertTrue(source.contains(".frame(minHeight: 460, idealHeight: 560, maxHeight: 720)"))
    }

    func test凭证编辑器提供字段级校验和未保存关闭确认() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "CredentialEditorView.swift"
        ])

        XCTAssertTrue(source.contains("private var fieldErrors"))
        XCTAssertTrue(source.contains("hasAttemptedSubmit = true"))
        XCTAssertTrue(source.contains("requestedScrollField = firstError"))
        XCTAssertTrue(source.contains("errorText: fieldErrors[.name]"))
        XCTAssertTrue(source.contains("放弃未保存的修改"))
        XCTAssertTrue(source.contains("继续编辑"))
        XCTAssertTrue(source.contains("if isDirty"))
    }

    func test凭证空状态提供添加或清除筛选动作() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialManagementView.swift"
        ])

        XCTAssertTrue(source.contains("Button(\"清除筛选\")"))
        XCTAssertTrue(source.contains("Button(\"添加凭证\")"))
        XCTAssertTrue(source.contains("添加第一个凭证"))
    }

    func test过滤状态供应商和搜索组合只保留匹配凭证() throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let enabled = try context.addCredential(name: "主账号", providerID: .routin)
        let disabled = try context.addCredential(name: "备用账号", providerID: .routin)
        let otherProvider = try context.addCredential(name: "主账号", providerID: .deepseek)
        _ = try context.repository.setEnabled(id: disabled.id, enabled: false)
        context.store.reloadConfigurations()
        let model = context.makeModel()

        model.filter = CredentialFilter(
            status: .disabled,
            provider: .routin,
            searchText: " 备用 "
        )

        XCTAssertEqual(model.visibleStates.map(\.configuration.id), [disabled.id])
        XCTAssertEqual(model.groups.count, 1)
        XCTAssertEqual(model.groups.first?.provider.id, .routin)
        XCTAssertFalse(model.visibleStates.contains { $0.configuration.id == enabled.id })
        XCTAssertFalse(model.visibleStates.contains { $0.configuration.id == otherProvider.id })
    }

    func test摘要统计需注意凭证且默认收起全部分组() async throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let healthy = try context.addCredential(name: "正常账号", providerID: .routin)
        let disabled = try context.addCredential(name: "停用账号", providerID: .deepseek)
        let failing = try context.addCredential(name: "失败账号", providerID: .glm)
        _ = try context.repository.setEnabled(id: disabled.id, enabled: false)
        context.store.reloadConfigurations()
        await context.store.refresh(keyID: failing.id)
        let model = context.makeModel()

        XCTAssertEqual(model.enabledCount, 2)
        XCTAssertEqual(model.disabledCount, 1)
        XCTAssertEqual(model.attentionCount, 1)
        XCTAssertEqual(model.providerCount, 3)
        XCTAssertTrue(model.expandedProviderIDs.isEmpty)
        XCTAssertFalse(model.allVisibleGroupsExpanded)
        // 需注意只做视觉提示，不自动展开也不把 GLM 分组提到列表顶部。
        XCTAssertEqual(model.groups.map(\.provider.id), [.routin, .deepseek, .glm])

        let failingState = try XCTUnwrap(context.store.state(for: failing.id))
        XCTAssertEqual(model.attention(for: failingState), .refreshFailed)
        XCTAssertEqual(
            model.groups.first(where: { $0.provider.id == .glm })?.attentionCount,
            1
        )
        XCTAssertEqual(
            model.groups.first(where: { $0.provider.id == .routin })?.attentionCount,
            0
        )
        XCTAssertNotNil(context.store.state(for: healthy.id))

        model.filter.status = .attention
        XCTAssertEqual(model.visibleStates.map(\.configuration.id), [failing.id])
    }

    func test需注意刷新失败不改变供应商分组与凭证位置() async throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let routinFirst = try context.addCredential(name: "Routin 主账号", providerID: .routin)
        let deepseek = try context.addCredential(name: "DeepSeek 账号", providerID: .deepseek)
        let routinLast = try context.addCredential(name: "Routin 备用账号", providerID: .routin)
        let glm = try context.addCredential(name: "GLM 账号", providerID: .glm)
        let model = context.makeModel()

        let baselineGroups = model.groups.map(\.provider.id)
        let baselineStates = model.groups.flatMap { $0.states.map(\.configuration.id) }
        XCTAssertEqual(baselineGroups, [.routin, .deepseek, .glm])
        XCTAssertEqual(
            baselineStates,
            [routinFirst.id, routinLast.id, deepseek.id, glm.id]
        )

        await context.store.refresh(keyID: glm.id)
        let failingState = try XCTUnwrap(context.store.state(for: glm.id))
        XCTAssertEqual(model.attention(for: failingState), .refreshFailed)
        XCTAssertEqual(model.groups.map(\.provider.id), baselineGroups)
        XCTAssertEqual(
            model.groups.flatMap { $0.states.map(\.configuration.id) },
            baselineStates
        )

        let reloadedModel = context.makeModel()
        XCTAssertEqual(reloadedModel.groups.map(\.provider.id), baselineGroups)
        XCTAssertEqual(
            reloadedModel.groups.flatMap { $0.states.map(\.configuration.id) },
            baselineStates
        )
    }

    func test用量指标告警只作为标识且启停后顺序稳定() async throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        _ = try context.addCredential(name: "Routin 账号", providerID: .routin)
        let deepseek = try context.addCredential(name: "DeepSeek 账号", providerID: .deepseek)
        _ = try context.addCredential(name: "GLM 账号", providerID: .glm)
        let model = context.makeModel()
        let baselineGroups = model.groups.map(\.provider.id)
        let baselineStates = model.groups.flatMap { $0.states.map(\.configuration.id) }
        XCTAssertEqual(baselineGroups, [.routin, .deepseek, .glm])

        let now = Date()
        let warningMetric = NormalizedUsageMetric(
            id: "weekly",
            label: "每周用量",
            used: 70,
            limit: 100,
            unit: .request,
            presentation: .progress,
            semantic: .usedQuota,
            healthState: .warning
        )
        let snapshot = UsageSnapshot(
            planName: "API 按量",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            providerID: .deepseek,
            credentialID: deepseek.id,
            metrics: [warningMetric]
        )
        await context.store.applyValidatedSnapshot(
            snapshot,
            for: deepseek.id,
            validatedAt: now
        )
        let warningState = try XCTUnwrap(context.store.state(for: deepseek.id))
        XCTAssertEqual(model.attention(for: warningState), .warningMetric(warningMetric))
        XCTAssertEqual(model.groups.map(\.provider.id), baselineGroups)
        XCTAssertEqual(
            model.groups.flatMap { $0.states.map(\.configuration.id) },
            baselineStates
        )

        model.setEnabled(deepseek.id, enabled: false)
        XCTAssertEqual(model.groups.map(\.provider.id), baselineGroups)
        XCTAssertEqual(
            model.groups.flatMap { $0.states.map(\.configuration.id) },
            baselineStates
        )

        model.setEnabled(deepseek.id, enabled: true)
        XCTAssertEqual(model.groups.map(\.provider.id), baselineGroups)
        XCTAssertEqual(
            model.groups.flatMap { $0.states.map(\.configuration.id) },
            baselineStates
        )

        let reloadedModel = context.makeModel()
        XCTAssertEqual(reloadedModel.groups.map(\.provider.id), baselineGroups)
        XCTAssertEqual(
            reloadedModel.groups.flatMap { $0.states.map(\.configuration.id) },
            baselineStates
        )
    }

    func test需注意凭证展示触发提醒的用量项目() async throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let key = try context.addCredential(name: "GLM 周额度", providerID: .glm)
        let now = Date()
        let metrics = [
            NormalizedUsageMetric(
                id: "five-hour",
                label: "5 小时用量",
                used: 0,
                limit: 100,
                unit: .request,
                presentation: .progress,
                semantic: .usedQuota,
                healthState: .normal
            ),
            NormalizedUsageMetric(
                id: "weekly",
                label: "每周用量",
                used: 70,
                limit: 100,
                unit: .request,
                presentation: .progress,
                semantic: .usedQuota,
                healthState: .warning
            )
        ]
        let snapshot = UsageSnapshot(
            planName: "Coding Plan",
            kind: .periodic,
            fiveHour: nil,
            weekly: nil,
            token: nil,
            allowedModels: [],
            fetchedAt: now,
            providerID: .glm,
            credentialID: key.id,
            metrics: metrics
        )
        await context.store.applyValidatedSnapshot(
            snapshot,
            for: key.id,
            validatedAt: now
        )
        let model = context.makeModel()
        let state = try XCTUnwrap(context.store.state(for: key.id))

        XCTAssertEqual(model.attention(for: state), .warningMetric(metrics[1]))
        XCTAssertEqual(model.attentionMetric(for: state)?.id, "weekly")
        XCTAssertEqual(model.attentionMetric(for: state)?.displayedPercent, 70)
        XCTAssertEqual(model.attention(for: state)?.title, "每周用量 需注意")
    }

    func test默认全部收起并支持手动展开收起与全部展开收起() throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        _ = try context.addCredential(name: "Routin 账号", providerID: .routin)
        _ = try context.addCredential(name: "DeepSeek 账号", providerID: .deepseek)
        let model = context.makeModel()

        XCTAssertTrue(model.expandedProviderIDs.isEmpty)
        XCTAssertFalse(model.allVisibleGroupsExpanded)

        model.toggleProviderExpansion(.routin)
        XCTAssertEqual(model.expandedProviderIDs, Set([.routin]))
        XCTAssertFalse(model.allVisibleGroupsExpanded)

        model.toggleProviderExpansion(.routin)
        XCTAssertTrue(model.expandedProviderIDs.isEmpty)

        model.setProviderExpanded(.deepseek, expanded: true)
        XCTAssertEqual(model.expandedProviderIDs, Set([.deepseek]))
        model.setProviderExpanded(.deepseek, expanded: false)
        XCTAssertTrue(model.expandedProviderIDs.isEmpty)

        model.toggleAllVisibleGroups()
        XCTAssertEqual(model.expandedProviderIDs, Set([.routin, .deepseek]))
        XCTAssertTrue(model.allVisibleGroupsExpanded)

        model.toggleAllVisibleGroups()
        XCTAssertTrue(model.expandedProviderIDs.isEmpty)
        XCTAssertFalse(model.allVisibleGroupsExpanded)

        model.toggleAllVisibleGroups()
        model.collapseAllGroups()
        XCTAssertTrue(model.expandedProviderIDs.isEmpty)
        XCTAssertFalse(model.allVisibleGroupsExpanded)
    }

    func test无筛选不自动展开且筛选搜索后展开相关分组() throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let routin = try context.addCredential(name: "Routin 账号", providerID: .routin)
        let deepseek = try context.addCredential(name: "DeepSeek 账号", providerID: .deepseek)
        let disabled = try context.addCredential(name: "DeepSeek 停用账号", providerID: .deepseek)
        _ = try context.repository.setEnabled(id: disabled.id, enabled: false)
        context.store.reloadConfigurations()
        let model = context.makeModel()

        XCTAssertTrue(model.expandedProviderIDs.isEmpty)
        model.expandGroupsForActiveFilter()
        XCTAssertTrue(model.expandedProviderIDs.isEmpty)

        model.filter.status = .enabled
        model.expandGroupsForActiveFilter()
        XCTAssertEqual(
            model.visibleStates.map(\.configuration.id),
            [routin.id, deepseek.id]
        )
        XCTAssertEqual(model.expandedProviderIDs, Set([.routin, .deepseek]))

        model.filter = CredentialFilter()
        model.collapseAllGroups()
        model.filter.searchText = "Routin"
        model.expandGroupsForActiveFilter()
        XCTAssertEqual(model.expandedProviderIDs, Set([.routin]))

        model.filter = CredentialFilter()
        model.expandGroupsForActiveFilter()
        XCTAssertEqual(model.expandedProviderIDs, Set([.routin]))

        model.collapseAllGroups()
        model.filter.provider = .deepseek
        model.setProviderExpanded(.deepseek, expanded: true)
        XCTAssertEqual(model.expandedProviderIDs, Set([.deepseek]))
    }

    func test状态和搜索筛选同步更新供应商计数() throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let routinEnabled = try context.addCredential(name: "主账号", providerID: .routin)
        let routinDisabled = try context.addCredential(name: "备用账号", providerID: .routin)
        _ = try context.addCredential(name: "DeepSeek 账号", providerID: .deepseek)
        _ = try context.repository.setEnabled(id: routinDisabled.id, enabled: false)
        context.store.reloadConfigurations()
        let model = context.makeModel()

        model.filter.status = .enabled
        XCTAssertEqual(model.providerFilterCounts[.routin], 1)
        XCTAssertEqual(model.providerFilterCounts[.deepseek], 1)
        XCTAssertEqual(model.filteredCredentialCount, 2)
        XCTAssertTrue(
            model.providerFilterDescriptors.contains { $0.id == .routin }
        )
        XCTAssertTrue(
            model.visibleStates.contains { $0.configuration.id == routinEnabled.id }
        )

        model.filter.searchText = "Deep"
        XCTAssertEqual(model.providerFilterCounts[.routin], nil)
        XCTAssertEqual(model.providerFilterCounts[.deepseek], 1)
        XCTAssertEqual(model.filteredCredentialCount, 1)
    }

    func test搜索归一化空白并匹配别名或供应商() throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let alias = try context.addCredential(name: "Work Account", providerID: .glm)
        let provider = try context.addCredential(name: "个人凭证", providerID: .deepseek)
        _ = try context.addCredential(name: "其他凭证", providerID: .newAPI)
        let model = context.makeModel()

        model.filter.searchText = "  work  "
        XCTAssertEqual(model.visibleStates.map(\.configuration.id), [alias.id])

        model.filter.searchText = " deepSEEK "
        XCTAssertEqual(model.visibleStates.map(\.configuration.id), [provider.id])
    }

    func test添加凭证默认追加弹窗顺序并进入菜单栏() async throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let model = context.makeModel()
        let input = ValidatedCredentialInput(
            providerID: .deepseek,
            credentialKind: .apiKey,
            name: "新凭证",
            secret: "deepseek-secret",
            metadata: [:]
        )

        let result = try await model.addValidatedCredential(input)

        XCTAssertEqual(result, .saved)
        XCTAssertEqual(
            context.settings.displayOrder.menuBarCredentialIDs,
            context.settings.displayOrder.popoverCredentialIDs
        )
        XCTAssertEqual(context.settings.displayOrder.popoverCredentialIDs.count, 1)
        XCTAssertEqual(context.store.orderedKeyIDs, context.settings.displayOrder.popoverCredentialIDs)
    }

    func test菜单栏满额后添加凭证只追加弹窗顺序() async throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        for index in 0..<CredentialDisplayOrder.maximumMenuBarCount {
            let configuration = try context.addCredential(name: "已满 \(index)", providerID: .routin)
            context.settings.displayOrder = context.settings.displayOrder.addingToMenuBar(
                configuration.id,
                toIndex: index
            )
        }
        let model = context.makeModel()
        let input = ValidatedCredentialInput(
            providerID: .deepseek,
            credentialKind: .apiKey,
            name: "菜单栏外凭证",
            secret: "deepseek-secret",
            metadata: [:]
        )

        _ = try await model.addValidatedCredential(input)

        XCTAssertEqual(
            context.settings.displayOrder.menuBarCredentialIDs.count,
            CredentialDisplayOrder.maximumMenuBarCount
        )
        XCTAssertEqual(
            context.settings.displayOrder.popoverCredentialIDs.count,
            CredentialDisplayOrder.maximumMenuBarCount + 1
        )
        XCTAssertFalse(
            context.settings.displayOrder.menuBarCredentialIDs.contains(
                context.settings.displayOrder.popoverCredentialIDs.last!
            )
        )
    }

    func test停用凭证只释放菜单栏名额并保留列表位置() throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let first = try context.addCredential(name: "主账号", providerID: .routin)
        let middle = try context.addCredential(name: "中间账号", providerID: .routin)
        let last = try context.addCredential(name: "备用账号", providerID: .routin)
        context.settings.displayOrder.menuBarCredentialIDs = [first.id, middle.id]
        context.settings.displayOrder.popoverCredentialIDs = [first.id, middle.id, last.id]
        let model = context.makeModel()

        model.setEnabled(middle.id, enabled: false)

        XCTAssertEqual(
            context.repository.list().first { $0.id == middle.id }?.isEnabled,
            false
        )
        XCTAssertEqual(context.settings.displayOrder.menuBarCredentialIDs, [first.id])
        XCTAssertEqual(
            context.settings.displayOrder.popoverCredentialIDs,
            [first.id, middle.id, last.id]
        )
        XCTAssertEqual(
            model.allStates.map(\.configuration.id),
            [first.id, middle.id, last.id]
        )
        XCTAssertEqual(
            model.groups.first?.states.map(\.configuration.id),
            [first.id, middle.id, last.id]
        )

        model.filter.status = .enabled
        XCTAssertEqual(model.visibleStates.map(\.configuration.id), [first.id, last.id])
        model.filter.status = .disabled
        XCTAssertEqual(model.visibleStates.map(\.configuration.id), [middle.id])

        model.filter = CredentialFilter()
        model.setEnabled(middle.id, enabled: true)
        XCTAssertEqual(
            model.allStates.map(\.configuration.id),
            [first.id, middle.id, last.id]
        )
        XCTAssertFalse(context.settings.displayOrder.menuBarCredentialIDs.contains(middle.id))

        let reloadedModel = context.makeModel()
        XCTAssertEqual(
            reloadedModel.allStates.map(\.configuration.id),
            [first.id, middle.id, last.id]
        )
    }

    func test删除成功清理凭证顺序和提示状态() throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let key = try context.addCredential(name: "待删除", providerID: .routin)
        context.settings.displayOrder.menuBarCredentialIDs = [key.id]
        context.settings.displayOrder.popoverCredentialIDs = [key.id]
        context.settings.setUsagePreferences(
            CredentialUsagePreferences(
                menuBarMetricID: "weekly",
                notificationsEnabled: true,
                alertRules: []
            ),
            for: key.id
        )
        let model = context.makeModel()
        model.pendingDeletion = key

        model.deletePending()

        XCTAssertNil(context.store.state(for: key.id))
        XCTAssertEqual(context.store.orderedKeyIDs, [])
        XCTAssertEqual(context.settings.displayOrder.menuBarCredentialIDs, [])
        XCTAssertEqual(context.settings.displayOrder.popoverCredentialIDs, [])
        XCTAssertNil(context.settings.storedUsagePreferences(for: key.id))
        XCTAssertNil(model.operationNotice)
    }

    func test删除缓存失败仍移除凭证并产生专门提示() throws {
        let context = CredentialManagementTestContext(cache: DeleteFailingUsageCache())
        defer { context.cleanUp() }
        let key = try context.addCredential(name: "缓存失败", providerID: .routin)
        context.settings.displayOrder.menuBarCredentialIDs = [key.id]
        context.settings.displayOrder.popoverCredentialIDs = [key.id]
        context.settings.setUsagePreferences(
            CredentialUsagePreferences(
                menuBarMetricID: "balance",
                notificationsEnabled: false,
                alertRules: []
            ),
            for: key.id
        )
        let model = context.makeModel()
        model.pendingDeletion = key

        model.deletePending()

        XCTAssertNil(context.store.state(for: key.id))
        XCTAssertEqual(context.store.orderedKeyIDs, [])
        XCTAssertEqual(context.settings.displayOrder.menuBarCredentialIDs, [])
        XCTAssertEqual(context.settings.displayOrder.popoverCredentialIDs, [])
        XCTAssertNil(context.settings.storedUsagePreferences(for: key.id))
        XCTAssertEqual(
            model.operationNotice,
            CredentialOperationNotice(
                title: "缓存清理失败",
                message: "凭证已删除，但用量缓存未能清理。"
            )
        )
    }

    func test编辑凭证调用更新合同() async throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let key = try context.addCredential(name: "旧名称", providerID: .deepseek)
        var updatedIDs: [UUID] = []
        var updatedInputs: [ValidatedCredentialInput] = []
        let model = context.makeModel(
            updateCredential: { id, input in
                updatedIDs.append(id)
                updatedInputs.append(input)
                return .saved
            }
        )
        let input = ValidatedCredentialInput(
            providerID: .deepseek,
            credentialKind: .apiKey,
            name: "新名称",
            secret: "deepseek-new-secret",
            metadata: [:]
        )

        let result = try await model.updateValidatedCredential(id: key.id, input: input)

        XCTAssertEqual(result, .saved)
        XCTAssertEqual(updatedIDs, [key.id])
        XCTAssertEqual(updatedInputs, [input])
    }

    func test行级摘要完整朗读别名供应商套餐和状态() throws {
        let context = CredentialManagementTestContext()
        defer { context.cleanUp() }
        let key = try context.addCredential(name: "工作账号", providerID: .routin)
        _ = try context.repository.setEnabled(id: key.id, enabled: false)
        context.store.reloadConfigurations()
        let model = context.makeModel()
        let state = try XCTUnwrap(context.store.state(for: key.id))

        XCTAssertEqual(
            model.accessibilitySummary(
                state,
                providerName: "Routin",
                planType: "Plan Key"
            ),
            "工作账号，Routin，Plan Key，已停用"
        )
    }

    func test凭证管理页包含分组筛选搜索和危险删除确认() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialManagementView.swift"
        ])
        let modelSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialManagementModel.swift"
        ])
        let rowSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "Components", "CredentialCompactRow.swift"
        ])

        XCTAssertTrue(source.contains("struct CredentialFilter"))
        XCTAssertTrue(modelSource.contains("ProviderID.allCases"))
        XCTAssertTrue(source.contains("searchText"))
        XCTAssertTrue(source.contains("confirmationDialog"))
        XCTAssertTrue(source.contains("将同时删除本地保存的密钥和用量缓存"))
        XCTAssertTrue(source.contains("CredentialCompactRow("))
        XCTAssertTrue(source.contains("CredentialProviderGroup"))
        XCTAssertFalse(source.contains("UsageRowView("))
        XCTAssertFalse(source.contains("LazyVGrid"))
        XCTAssertTrue(source.contains("detailsState"))
        XCTAssertTrue(rowSource.contains("Menu {"))
        XCTAssertTrue(rowSource.contains("分享用量"))
        XCTAssertTrue(rowSource.contains("删除凭证"))
    }

    func test凭证管理界面默认全部收起并在出现及设置窗口重新打开时重置分组展开状态() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialManagementView.swift"
        ])
        let modelSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialManagementModel.swift"
        ])

        let receiveStart = try XCTUnwrap(
            source.range(
                of: ".onReceive(NotificationCenter.default.publisher(for: .myTokenSettingsWindowWillShow))"
            )
        )
        let appearStart = try XCTUnwrap(source.range(of: ".onAppear"))
        let receiveBlock = source[receiveStart.lowerBound..<appearStart.lowerBound]
        XCTAssertTrue(receiveBlock.contains("model.collapseAllGroups()"))
        XCTAssertTrue(source.contains(".onAppear"))
        XCTAssertTrue(
            source.contains(
                "let isExpanded = model.expandedProviderIDs.contains(group.provider.id)"
            )
        )
        XCTAssertTrue(source.contains(#"parts.append(isExpanded ? "已展开" : "已收起")"#))
        // 用户主动筛选后仍保留自动展开相关分组的行为。
        XCTAssertTrue(source.contains("model.expandGroupsForActiveFilter()"))
        XCTAssertTrue(source.contains("model.setProviderExpanded(providerID, expanded: true)"))
        XCTAssertTrue(modelSource.contains("var expandedProviderIDs: Set<ProviderID> = []"))
        XCTAssertFalse(modelSource.contains("initialProviderID"))
        XCTAssertFalse(modelSource.contains("attentionProviderID"))
        XCTAssertFalse(modelSource.contains("expandedProviderIDs = ["))
    }

    func test打开设置窗口每次都会发出收起凭证分组通知() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "App", "StatusBarController.swift"
        ])

        XCTAssertTrue(
            source.contains(
                "static let myTokenSettingsWindowWillShow = Notification.Name(\"myTokenSettingsWindowWillShow\")"
            )
        )
        let functionStart = try XCTUnwrap(
            source.range(of: "@objc private func openSettingsWindow()")
        )
        let functionEnd = try XCTUnwrap(
            source.range(of: "private func makeSettingsWindow()")
        )
        let body = source[functionStart.lowerBound..<functionEnd.lowerBound]
        XCTAssertTrue(body.contains("NotificationCenter.default.post("))
        XCTAssertTrue(body.contains("name: .myTokenSettingsWindowWillShow"))
        XCTAssertTrue(body.contains("object: self"))
        XCTAssertEqual(
            body.components(separatedBy: ".myTokenSettingsWindowWillShow").count - 1,
            1
        )

        // 通知在缓存窗口和新建窗口共用同一路径上发出，设置首次打开由 onAppear 兜底。
        let presentStart = try XCTUnwrap(
            source.range(of: "func presentCredential(_ keyID: UUID)")
        )
        let presentEnd = try XCTUnwrap(source.range(of: "func start()"))
        let presentBody = source[presentStart.lowerBound..<presentEnd.lowerBound]
        XCTAssertTrue(presentBody.contains("func presentSettings()"))
        XCTAssertTrue(presentBody.contains("func presentAnalyticsSetting()"))
        XCTAssertEqual(
            presentBody.components(separatedBy: "openSettingsWindow()").count - 1,
            3
        )
    }

    func test页面视觉与可访问性约束作为补充() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialManagementView.swift"
        ])
        let rowSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "Components", "CredentialCompactRow.swift"
        ])
        let usageRowSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsageRowView.swift"
        ])
        let modelSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "CredentialManagementModel.swift"
        ])

        XCTAssertTrue(source.contains("TextField(\"搜索别名或供应商\""))
        XCTAssertTrue(source.contains("搜索别名或供应商"))
        XCTAssertTrue(source.contains("需注意"))
        XCTAssertFalse(source.contains("需处理"))
        XCTAssertFalse(modelSource.contains("需处理"))
        XCTAssertFalse(modelSource.contains("需要处理"))
        XCTAssertTrue(source.contains("summaryStrip"))
        XCTAssertTrue(source.contains("expandedProviderIDs"))
        XCTAssertTrue(source.contains("statusFilterMenu"))
        XCTAssertTrue(source.contains("providerFilterMenu"))
        XCTAssertTrue(source.contains("CredentialFilterMenuControl("))
        XCTAssertTrue(source.contains("title: \"状态\""))
        XCTAssertTrue(source.contains("title: \"供应商\""))
        XCTAssertTrue(source.contains("Picker(selection: $model.filter.status)"))
        XCTAssertTrue(source.contains("Picker(selection: $model.filter.provider)"))
        XCTAssertTrue(source.contains(".pickerStyle(.inline)"))
        XCTAssertTrue(source.contains(#"Text("\(title) \(value)")"#))
        XCTAssertTrue(source.contains("清除状态和供应商筛选"))
        XCTAssertFalse(source.contains("ProviderFilterChips("))
        XCTAssertTrue(source.contains("CredentialCompactRow("))
        XCTAssertFalse(source.contains("LazyVGrid"))
        XCTAssertFalse(source.contains("UsageRowView("))
        XCTAssertTrue(source.contains("CredentialDetailsView"))
        XCTAssertTrue(source.contains(".liquidGlassOverlay(item: $detailsState)"))
        XCTAssertTrue(source.contains("closeDetails()"))
        XCTAssertTrue(source.contains("CredentialDetailsView(state: state, onClose: closeDetails)"))
        XCTAssertTrue(source.contains(".frame(width: 680)"))
        XCTAssertTrue(source.contains(".frame(minHeight: 500, maxHeight: 720)"))
        XCTAssertTrue(source.contains("accessibilitySummary("))
        XCTAssertTrue(usageRowSource.contains(".saturation(state.configuration.isEnabled ? 1 : 0)"))
        XCTAssertTrue(rowSource.contains("statusLine"))
        XCTAssertTrue(rowSource.contains("trailingSummary"))
        XCTAssertTrue(rowSource.contains("attentionMetric"))
        XCTAssertTrue(rowSource.contains("attentionProgressBar"))
        XCTAssertTrue(rowSource.contains("accessibilityLabel"))
        XCTAssertTrue(rowSource.contains("chevron.right"))
        XCTAssertTrue(source.contains("CompactPopoverPalette.surface(.card, colorScheme)"))
        XCTAssertFalse(source.contains("credentialHierarchyRail"))
        XCTAssertFalse(source.contains("Divider("))
    }
}

@MainActor
private struct CredentialManagementTestContext {
    let suiteName: String
    let defaults: UserDefaults
    let keychain: LocalKeyStore
    let repository: KeyRepository
    let store: UsageStore
    let settings: AppSettings
    let cache: InMemoryUsageCache

    init(cache: (any UsageCaching)? = nil) {
        suiteName = "credential-management-view.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName) ?? UserDefaults.standard
        defaults.removePersistentDomain(forName: suiteName)
        self.defaults = defaults
        keychain = LocalKeyStore(defaults: defaults)
        repository = KeyRepository(defaults: defaults, localStore: keychain)
        let inMemoryCache = InMemoryUsageCache()
        self.cache = inMemoryCache
        settings = AppSettings(defaults: defaults)
        store = UsageStore(
            keyRepository: repository,
            localStore: keychain,
            apiClient: ScriptedUsageFetcher(responses: [:]),
            cache: cache ?? inMemoryCache,
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: NotificationSenderFake(),
            defaults: defaults
        )
    }

    func addCredential(name: String, providerID: ProviderID) throws -> KeyConfiguration {
        let secret = providerID == .routin
            ? "plan-\(UUID().uuidString)"
            : "secret-\(UUID().uuidString)"
        let configuration = try repository.add(
            name: name,
            secret: secret,
            providerID: providerID,
            credentialKind: providerID == .routin ? .bearerAPIKey : .apiKey,
            metadata: [:]
        )
        settings.appendCredential(configuration.id)
        store.reloadConfigurations()
        return configuration
    }

    func makeModel(
        updateCredential: @escaping @MainActor (
            UUID,
            ValidatedCredentialInput
        ) async throws -> KeyEditorSaveResult = { _, _ in .saved }
    ) -> CredentialManagementModel {
        let settings = settings
        let store = store
        let repository = repository
        let ordering = CredentialOrderingController(
            settings: settings,
            addCredential: { input in
                let configuration = try repository.add(
                    name: input.name,
                    secret: input.secret,
                    providerID: input.providerID,
                    credentialKind: input.credentialKind,
                    metadata: input.metadata
                )
                store.reloadConfigurations()
                return CredentialAddOutcome(
                    saveResult: .saved,
                    addedCredentialID: configuration.id
                )
            },
            setKeyEnabled: { try store.setKeyEnabled($0, enabled: $1) },
            delete: { try store.deleteKey($0) }
        )
        return CredentialManagementModel(
            store: store,
            settings: settings,
            ordering: ordering,
            updateCredential: updateCredential
        )
    }

    func cleanUp() {
        defaults.removePersistentDomain(forName: suiteName)
    }
}
