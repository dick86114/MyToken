import XCTest

final class MenuBarManagementViewTests: XCTestCase {
    func test菜单栏管理页用单行状态栏替代预览区并保持整卡排序() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "MenuBarManagementView.swift"
        ])

        XCTAssertTrue(source.contains("MenuBarManagementView"))
        XCTAssertTrue(source.contains("ReorderableCredentialCardList"))
        XCTAssertTrue(source.contains("菜单栏管理"))
        XCTAssertFalse(source.contains("previewPanel"))
        XCTAssertFalse(source.contains("popoverContent"))
        XCTAssertFalse(source.contains("previewCredentialRow"))
        XCTAssertFalse(source.contains("ViewThatFits"))
        XCTAssertTrue(source.contains("systemMenuBarStrip(highlightIndicator: true)"))
        XCTAssertTrue(source.contains("appearancePanel"))
        XCTAssertTrue(source.contains("usageCardPreview"))
        XCTAssertTrue(source.contains("MenuBarUsageCardThresholdPreview("))
        XCTAssertTrue(source.contains("systemImage: \"arrow.up.arrow.down\""))
        XCTAssertTrue(source.contains("struct MenuBarSelectionControl"))
        XCTAssertTrue(source.contains("Text(value)"))
        XCTAssertTrue(source.contains("Image(systemName: \"chevron.down\")"))
        XCTAssertTrue(source.contains("accessibilityValue(value)"))
        XCTAssertTrue(source.contains("自动（按阈值切换）"))
        XCTAssertTrue(source.contains("MenuBarAutoSwitchManualOverrideNotice.make("))
        XCTAssertTrue(source.contains("manualOverrideNotice: manualOverrideNotice"))
        XCTAssertTrue(source.contains("notice.text"))
        XCTAssertTrue(source.contains("restoreButtonTitle"))
        XCTAssertTrue(source.contains("SettingsNotice("))
        XCTAssertTrue(source.contains("MenuBarPreferencesReconciler"))
        XCTAssertFalse(source.contains("自动（原指标当前不可用）"))
        XCTAssertTrue(source.contains("CompactUsageGauge("))
        XCTAssertTrue(source.contains("用量卡片预览"))
        XCTAssertTrue(source.contains("模拟数据"))
        XCTAssertTrue(source.contains("正常区间"))
        XCTAssertTrue(source.contains("提醒区间"))
        XCTAssertTrue(source.contains("紧急区间"))
        XCTAssertTrue(source.contains("layout: .compact"))
        XCTAssertTrue(source.contains("frame(width: appearancePanelWidth"))
        XCTAssertTrue(source.contains("itemHeight: orderRowHeight"))
        XCTAssertTrue(source.contains("private let orderRowHeight: CGFloat = 56"))
        XCTAssertTrue(source.contains("itemSpacing: 2"))
        XCTAssertTrue(source.contains("MenuBarAutoSwitchThresholdControl"))
        XCTAssertTrue(source.contains("menuBarAutoSwitchThreshold"))
        XCTAssertTrue(source.contains("0% 即为关闭"))
        XCTAssertTrue(source.contains("Slider(value: thresholdSliderBinding, in: 0...99)"))
        XCTAssertFalse(source.contains("达到此百分比自动切换为百分比样式"))
        XCTAssertTrue(source.contains("arrow.triangle.2.circlepath"))
        XCTAssertFalse(source.contains("Image(systemName: \"percent\")"))
        XCTAssertFalse(source.contains("step: 1"))
        XCTAssertTrue(source.contains("Text(providerName(for: state))"))
        XCTAssertFalse(source.contains(" · \\(planName(for: state.configuration))"))
        XCTAssertTrue(source.contains(".padding(.horizontal, 6)"))
        XCTAssertTrue(source.contains("HStack(spacing: 6)"))
        XCTAssertTrue(source.contains(".lineLimit(1)"))
        XCTAssertTrue(source.contains("reorderingVisibleDisplay"))
        XCTAssertTrue(source.contains("Menu {"))
        XCTAssertTrue(source.contains("菜单栏指标"))
        XCTAssertTrue(source.contains("MenuBarMetricResolver.options"))
        XCTAssertTrue(source.contains("MenuBarIndicatorStyle.availableStyles"))
        XCTAssertTrue(source.contains("supportsAutomaticStyle(for: metric)"))
        XCTAssertTrue(source.contains("selectedStyle.systemImage(for: metric)"))
        XCTAssertTrue(source.contains("isAutomatic ? \"自动\" : selectedStyle.title(for: metric)"))
        XCTAssertTrue(source.contains("菜单栏指标样式"))
        XCTAssertTrue(source.contains("checkmark.circle.fill"))
        XCTAssertTrue(source.contains("plus.circle.fill"))
        XCTAssertTrue(source.contains("CompactPopoverPalette.positive(colorScheme) : Color.accentColor"))
        XCTAssertTrue(source.contains("font(.system(size: 21, weight: .semibold))"))
        XCTAssertTrue(source.contains("setUsagePreferences"))
        XCTAssertTrue(source.contains("accessibilityLabel"))
        XCTAssertTrue(source.contains("前往凭证管理"))
        XCTAssertTrue(source.contains("openCredentials"))
        XCTAssertFalse(source.contains("unifiedStates.prefix(3)"))
        XCTAssertFalse(source.contains("onDrag"))
        XCTAssertFalse(source.contains("onDrop"))
        XCTAssertFalse(source.contains(".frame(height: 178)"))
        XCTAssertFalse(source.contains(".liquidGlassControlSurface()"))
        XCTAssertTrue(source.contains("hoveredManagementID"))
        XCTAssertTrue(source.contains("SettingsDesign.hoverFill(colorScheme)"))
    }

    func test菜单栏管理页提供显示单位总开关并传入预览() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "MenuBarManagementView.swift"
        ])

        XCTAssertTrue(source.contains("unitVisibilityRow"))
        XCTAssertTrue(source.contains("Toggle(\"显示单位\""))
        XCTAssertTrue(source.contains("showsUnitsBinding"))
        XCTAssertTrue(source.contains("menuBarHidesUnits"))
        XCTAssertEqual(
            source.components(
                separatedBy: "hidesUnits: environment.settings.menuBarHidesUnits"
            ).count - 1,
            2
        )
    }

    func test菜单栏排序卡显示供应商Logo() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "MenuBarManagementView.swift"
        ])

        let cardStart = try XCTUnwrap(
            source.range(of: "private func managementCardContent")
        )
        let cardEnd = try XCTUnwrap(
            source.range(of: "private func setMenuBarMembership", range: cardStart.upperBound..<source.endIndex)
        )
        let card = source[cardStart.lowerBound..<cardEnd.lowerBound]
        XCTAssertTrue(card.contains("providerLogo(for: state, size: 24)"))

        XCTAssertEqual(
            source.components(separatedBy: "providerLogo(for: state").count - 1,
            1
        )
        XCTAssertTrue(source.contains("private func providerLogo("))
    }

    func test菜单栏管理拖动保留停用凭证的持久化位置() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "MenuBarManagementView.swift"
        ])

        XCTAssertFalse(source.contains("pruneDisabledDisplayOrder"))
        XCTAssertFalse(source.contains("removingDisabledCredentials"))
        XCTAssertTrue(source.contains("reorderingVisibleDisplay("))
    }

    func test管理卡自动切换阈值位于指标菜单左侧() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "MenuBarManagementView.swift"
        ])
        let cardStart = try XCTUnwrap(
            source.range(of: "private func managementCardContent")
        )
        let cardEnd = try XCTUnwrap(
            source.range(
                of: "private func setMenuBarMembership",
                range: cardStart.upperBound..<source.endIndex
            )
        )
        let card = String(source[cardStart.lowerBound..<cardEnd.lowerBound])

        let autoSwitch = try XCTUnwrap(
            card.range(of: "MenuBarAutoSwitchThresholdControl(")
        )
        let metric = try XCTUnwrap(card.range(of: "metricMenu(for: state)"))
        XCTAssertLessThan(autoSwitch.lowerBound, metric.lowerBound)
        XCTAssertEqual(
            card.components(separatedBy: "MenuBarAutoSwitchThresholdControl(").count - 1,
            1
        )
    }

    func test菜单栏管理页样式菜单提供自动入口与手动接管提示恢复() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "MenuBarManagementView.swift"
        ])
        let styleStart = try XCTUnwrap(
            source.range(of: "private func styleMenu(for state: KeyUsageState)")
        )
        let styleEnd = try XCTUnwrap(
            source.range(
                of: "private func setMenuBarStyle(",
                range: styleStart.upperBound..<source.endIndex
            )
        )
        let styleMenu = String(source[styleStart.lowerBound..<styleEnd.lowerBound])
        XCTAssertTrue(styleMenu.contains("setAutomaticMenuBarStyle(for: state)"))
        XCTAssertTrue(styleMenu.contains("自动（按阈值切换）"))
        XCTAssertTrue(styleMenu.contains("MenuBarStyleAutoSwitchEvaluator.supportsAutomaticStyle(for: metric)"))
        XCTAssertTrue(styleMenu.contains("MenuBarStyleAutoSwitchEvaluator.isAutomaticStyleSelected("))
        XCTAssertTrue(styleMenu.contains("ownership: preferences.menuBarStyleOwnership"))
        XCTAssertTrue(styleMenu.contains("setMenuBarStyle(style, for: id)"))

        let autoStart = try XCTUnwrap(source.range(of: "private func setAutomaticMenuBarStyle"))
        let autoEnd = try XCTUnwrap(
            source.range(
                of: "private func autoSwitchThresholdBinding",
                range: autoStart.upperBound..<source.endIndex
            )
        )
        let autoSetter = String(source[autoStart.lowerBound..<autoEnd.lowerBound])
        XCTAssertTrue(autoSetter.contains("MenuBarPreferencesReconciler.selectingAutomatic("))
        XCTAssertTrue(autoSetter.contains("snapshot: currentState.snapshot"))
        XCTAssertTrue(autoSetter.contains("capabilities: menuBarMetricCapabilities(for: currentState)"))
        XCTAssertTrue(autoSetter.contains("environment.settings.setUsagePreferences(updated, for: id)"))

        let controlStart = try XCTUnwrap(
            source.range(of: "private struct MenuBarAutoSwitchThresholdControl")
        )
        let control = String(source[controlStart.lowerBound..<source.endIndex])
        XCTAssertTrue(control.contains("let manualOverrideNotice: MenuBarAutoSwitchManualOverrideNotice?"))
        XCTAssertTrue(control.contains("let onRestoreAutomatic: () -> Void"))
        XCTAssertTrue(control.contains("if let notice = manualOverrideNotice"))
        XCTAssertTrue(control.contains("SettingsNotice(tone: .warning, message: notice.text)"))
        XCTAssertTrue(control.contains("Button(MenuBarAutoSwitchManualOverrideNotice.restoreButtonTitle)"))
        XCTAssertTrue(control.contains("onRestoreAutomatic()"))
        XCTAssertFalse(control.contains("Button(\"恢复自动\")"))
        XCTAssertFalse(control.contains("手动样式已接管，自动阈值未生效"))

        XCTAssertTrue(source.contains("manualOverrideNotice: manualOverrideNotice"))
        XCTAssertTrue(source.contains("onRestoreAutomatic: { setAutomaticMenuBarStyle(for: state) }"))
        XCTAssertTrue(source.contains("MenuBarAutoSwitchManualOverrideNotice.make("))
        XCTAssertTrue(source.contains("supportsAutomaticStyle: MenuBarStyleAutoSwitchEvaluator.supportsAutomaticStyle("))
    }

    func test菜单栏设置变更经由纯函数即时归一化并避免无变化写盘() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "MenuBarManagementView.swift"
        ])
        let thresholdStart = try XCTUnwrap(source.range(of: "private func autoSwitchThresholdBinding"))
        let thresholdEnd = try XCTUnwrap(
            source.range(of: "private func providerName", range: thresholdStart.upperBound..<source.endIndex)
        )
        let thresholdBinding = String(source[thresholdStart.lowerBound..<thresholdEnd.lowerBound])
        XCTAssertTrue(thresholdBinding.contains("MenuBarPreferencesReconciler.applyingThresholdChange("))
        XCTAssertTrue(thresholdBinding.contains("let currentState = latestState(for: state)"))
        XCTAssertTrue(thresholdBinding.contains("guard let updated = MenuBarPreferencesReconciler.applyingThresholdChange("))
        XCTAssertTrue(thresholdBinding.contains("else {\n                    return\n                }"))
        XCTAssertTrue(thresholdBinding.contains("environment.settings.setUsagePreferences(updated, for: id)"))

        let metricStart = try XCTUnwrap(source.range(of: "private func setMenuBarMetric"))
        let metricEnd = try XCTUnwrap(
            source.range(of: "private func styleMenu", range: metricStart.upperBound..<source.endIndex)
        )
        let metricSetter = String(source[metricStart.lowerBound..<metricEnd.lowerBound])
        XCTAssertTrue(metricSetter.contains("MenuBarPreferencesReconciler.applyingMetricChange("))
        XCTAssertTrue(metricSetter.contains("snapshot: currentState.snapshot"))
        XCTAssertTrue(metricSetter.contains("environment.settings.setUsagePreferences(updated, for: id)"))

        let manualStart = try XCTUnwrap(source.range(of: "private func setMenuBarStyle("))
        let manualEnd = try XCTUnwrap(
            source.range(of: "private func setAutomaticMenuBarStyle", range: manualStart.upperBound..<source.endIndex)
        )
        let manualSetter = String(source[manualStart.lowerBound..<manualEnd.lowerBound])
        XCTAssertTrue(manualSetter.contains("MenuBarPreferencesReconciler.applyingManualStyle(style, to: stored)"))
        XCTAssertTrue(manualSetter.contains("environment.settings.setUsagePreferences(updated, for: id)"))

        let latestStart = try XCTUnwrap(source.range(of: "private func latestState(for state: KeyUsageState)"))
        let latestEnd = try XCTUnwrap(
            source.range(of: "private func setMenuBarMetric", range: latestStart.upperBound..<source.endIndex)
        )
        let latestState = String(source[latestStart.lowerBound..<latestEnd.lowerBound])
        XCTAssertTrue(latestState.contains("environment.store.state(for: state.configuration.id) ?? state"))
    }

    func test菜单栏管理列表直接派生自实时displayOrder与store状态() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "MenuBarManagementView.swift"
        ])

        XCTAssertTrue(source.contains("@Bindable var environment: AppEnvironment"))
        XCTAssertTrue(source.contains("environment.settings.displayOrder"))
        XCTAssertTrue(source.contains("Set(environment.store.visibleKeyIDs)"))
        XCTAssertTrue(source.contains("displayOrder.visible(enabledIDs: enabledIDs)"))
        XCTAssertTrue(
            source.contains("visibility.popoverIDs.compactMap { environment.store.state(for: $0) }")
        )
        XCTAssertTrue(
            source.contains("visibility.menuBarIDs.compactMap { environment.store.state(for: $0) }")
        )
        XCTAssertTrue(source.contains("ReorderableCredentialCardList("))
        XCTAssertTrue(source.contains("ids: unifiedStates.map(\\.configuration.id)"))
    }
}
