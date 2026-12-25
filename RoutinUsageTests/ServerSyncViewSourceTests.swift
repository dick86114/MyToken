import XCTest

final class ServerSyncViewSourceTests: XCTestCase {
    func test通用设置提供服务器同步入口和Sheet() throws {
        let general = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "GeneralSettingsView.swift"
        ])

        XCTAssertTrue(general.contains("服务器同步"))
        XCTAssertTrue(general.contains("同步服务器凭证"))
        XCTAssertTrue(general.contains("双向同步凭证"))
        XCTAssertTrue(general.contains("ServerSyncView("))
        XCTAssertTrue(general.contains("showsServerSync"))
        XCTAssertTrue(general.contains(".sheet(isPresented: $showsServerSync"))
        XCTAssertTrue(general.contains("onDismiss: presentPendingServerSyncNotice"))
        XCTAssertTrue(general.contains("pendingServerSyncNotice"))
        XCTAssertTrue(general.contains("serverSyncSection"))
    }

    func test同步表单提供地址密码记住密码默认关闭与HTTP明文警告() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])

        XCTAssertTrue(source.contains("struct ServerSyncView: View"))
        XCTAssertTrue(source.contains("ServerSyncModel"))
        XCTAssertTrue(source.contains("SettingsLabeledTextField("))
        XCTAssertTrue(source.contains("isSecret: true"))
        XCTAssertTrue(source.contains("visibility: passwordVisible"))
        XCTAssertTrue(source.contains("http://192.168.1.10:8080"))

        // 记住密码默认关闭，取消勾选或清空地址时删除旧记录。
        XCTAssertTrue(source.contains("rememberPassword = false"))
        XCTAssertTrue(source.contains("记住密码"))
        XCTAssertTrue(source.contains("setRememberPassword"))
        XCTAssertTrue(source.contains("removePassword(for:"))
        XCTAssertTrue(source.contains("var username = \"\""))
        XCTAssertTrue(source.contains("账号（用户名）"))
        XCTAssertTrue(source.contains("留空以兼容单管理员实例"))
        XCTAssertTrue(source.contains("上次使用的账号会按服务端地址自动记住"))
        XCTAssertTrue(source.contains("username: $model.username"))
        XCTAssertTrue(source.contains("model.usernameDidChange(newValue)"))
        XCTAssertTrue(source.contains("按服务端地址和账号区分"))

        // http:// 明文警告。
        XCTAssertTrue(source.contains("usesPlainHTTP"))
        XCTAssertTrue(source.contains("isPlainHTTP"))
        XCTAssertTrue(source.contains("tone: .warning"))
        XCTAssertTrue(source.contains("明文传输"))
        XCTAssertTrue(source.contains("HTTPS"))
        XCTAssertTrue(source.contains("可信局域网"))
    }

    func test覆盖本地提供破坏性警告和二次确认() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])

        XCTAssertTrue(source.contains("覆盖本地"))
        XCTAssertTrue(source.contains("覆盖本地为破坏性操作"))
        XCTAssertTrue(source.contains("confirmationDialog("))
        XCTAssertTrue(source.contains("确定覆盖本地凭证？"))
        XCTAssertTrue(source.contains("覆盖本地并导入"))
        XCTAssertTrue(source.contains("role: .destructive"))
        XCTAssertTrue(source.contains("此操作无法撤销"))
        XCTAssertTrue(source.contains("将删除"))
        XCTAssertTrue(source.contains("将删除的本地凭证"))
        XCTAssertTrue(source.contains("仅本地保留"))
        XCTAssertTrue(source.contains("仅本地保留的凭证"))
    }

    func test预览统计与状态机文案完整() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])

        XCTAssertTrue(source.contains("case form"))
        XCTAssertTrue(source.contains("case connecting"))
        XCTAssertTrue(source.contains("case preview"))
        XCTAssertTrue(source.contains("case completed"))
        XCTAssertTrue(source.contains("连接并预览"))
        XCTAssertTrue(source.contains("同步模式"))
        XCTAssertTrue(source.contains("增量合并"))
        XCTAssertTrue(source.contains("覆盖本地"))
        XCTAssertTrue(source.contains("新增 \\("))
        XCTAssertTrue(source.contains("更新 \\("))
        XCTAssertTrue(source.contains("冲突跳过 \\("))
        XCTAssertTrue(source.contains("重复跳过 \\("))
        XCTAssertTrue(source.contains("仅本地保留 \\("))
        XCTAssertTrue(source.contains("将删除 \\("))
        XCTAssertTrue(source.contains("冲突跳过"))
        XCTAssertTrue(source.contains("重复跳过"))
        XCTAssertTrue(source.contains("不会覆盖"))
    }


    func test多账号登录字段与错误码映射文案完整() throws {
        let viewSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])
        let clientSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncClient.swift"
        ])
        let pushSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncPush.swift"
        ])

        XCTAssertTrue(viewSource.contains("model.address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty"))
        XCTAssertTrue(viewSource.contains("|| model.password.isEmpty"))
        XCTAssertTrue(viewSource.contains("func usernameDidChange"))
        XCTAssertTrue(viewSource.contains("passwordStore.readPassword(for: newAddress, username: username)"))
        XCTAssertTrue(viewSource.contains("savePassword(password, for: address, username: username)"))
        XCTAssertTrue(viewSource.contains("removePassword(for: address, username: username)"))

        XCTAssertTrue(clientSource.contains("\"username_required\""))
        XCTAssertTrue(clientSource.contains("case usernameRequired"))
        XCTAssertTrue(clientSource.contains("服务端已启用多账号，请填写用户名"))
        XCTAssertTrue(clientSource.contains("\"account_disabled\""))
        XCTAssertTrue(clientSource.contains("case accountDisabled"))
        XCTAssertTrue(clientSource.contains("禁用"))
        XCTAssertTrue(clientSource.contains("case 429:"))
        XCTAssertTrue(clientSource.contains("LoginPayload"))
        XCTAssertTrue(clientSource.contains("username: normalizedUsername"))
        XCTAssertTrue(clientSource.contains("if !username.isEmpty"))
        XCTAssertTrue(clientSource.contains("readPassword(for address: ServerSyncAddress, username: String)"))
        XCTAssertTrue(clientSource.contains("savePassword("))
        XCTAssertTrue(clientSource.contains("serverSync.lastUsername.v1"))

        XCTAssertTrue(pushSource.contains("username: String,"))
        XCTAssertTrue(pushSource.contains("username: username"))
    }

    func test同步相关源码不写日志且不套用服务端设置() throws {
        let viewSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])
        let clientSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncClient.swift"
        ])
        let plannerSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncPlanner.swift"
        ])

        for source in [viewSource, clientSource, plannerSource] {
            XCTAssertFalse(source.contains("print("))
            XCTAssertFalse(source.contains("os_log"))
            XCTAssertFalse(source.contains("Logger("))
            XCTAssertFalse(source.contains("NSLog"))
        }

        XCTAssertTrue(clientSource.contains("URLSessionConfiguration.ephemeral"))
        XCTAssertTrue(clientSource.contains("httpCookieStorage = nil"))
        XCTAssertTrue(clientSource.contains("httpShouldSetCookies = false"))
        XCTAssertTrue(clientSource.contains("urlCache = nil"))
        XCTAssertTrue(clientSource.contains("defaultExportSizeLimit = 10 * 1024 * 1024"))
        XCTAssertTrue(clientSource.contains("mytoken_session"))
        XCTAssertTrue(clientSource.contains("ConfigurationBackupService.backup(from:"))

        let environmentSource = try TestSourceReader.read([
            "RoutinUsage", "App", "AppEnvironment.swift"
        ])
        let methodStart = try XCTUnwrap(environmentSource.range(of: "func applyServerSync("))
        let tail = environmentSource[methodStart.lowerBound...]
        let methodEnd = try XCTUnwrap(tail.range(of: "\n    func refreshCredential("))
        let methodSource = String(tail[..<methodEnd.lowerBound])

        XCTAssertTrue(methodSource.contains("keyRepository.applyServerSync"))
        XCTAssertTrue(methodSource.contains("keyRepository.replaceAll"))
        XCTAssertTrue(methodSource.contains("store.reloadConfigurations()"))
        XCTAssertTrue(methodSource.contains("synchronizeStoreSettings()"))
        XCTAssertTrue(methodSource.contains("store.refresh(keyID:"))
        XCTAssertTrue(methodSource.contains("settings.displayOrder = reconciledOrder"))
        XCTAssertTrue(methodSource.contains("settings.removeUsagePreferences(for:"))

        // 服务器同步绝不套用服务端设置：仅允许本地展示顺序与已删除凭证偏好清理。
        XCTAssertFalse(methodSource.contains("settings.applyBackup"))
        XCTAssertFalse(methodSource.contains("appearanceDidChange"))
        XCTAssertFalse(methodSource.contains("refreshIntervalDidChange"))
        for forbiddenSetting in [
            "settings.refreshMinutes",
            "settings.displayDimension",
            "settings.usageCardDensity",
            "settings.appearance",
            "settings.appTheme",
            "settings.ringStyle",
            "settings.headerDecoration",
            "settings.progressStyle",
            "settings.menuBarStyle",
            "settings.menuBarHidesUnits",
            "settings.notificationsEnabled",
            "settings.thresholds",
            "settings.menuBarColorRules",
            "settings.launchAtLogin",
            "settings.globalShortcut",
            "settings.updateChannel",
            "settings.updateCDNBase",
            "settings.setUsagePreferences"
        ] {
            XCTAssertFalse(
                methodSource.contains(forbiddenSetting),
                "applyServerSync 不应触碰 \(forbiddenSetting)"
            )
        }

        let storeSource = try TestSourceReader.read([
            "RoutinUsage", "Usage", "UsageStore.swift"
        ])
        let syncStart = try XCTUnwrap(storeSource.range(of: "private func synchronizeConfigurations()"))
        let syncTail = storeSource[syncStart.lowerBound...]
        let syncEnd = try XCTUnwrap(syncTail.range(of: "\n    private func publishWidgetSnapshot()"))
        let syncSource = String(syncTail[..<syncEnd.lowerBound])
        XCTAssertTrue(syncSource.contains("try? cache.delete(for: keyID)"))
        XCTAssertTrue(syncSource.contains("alertEvaluator.clearState(for: keyID)"))
        XCTAssertTrue(syncSource.contains("refreshingKeyIDs.remove(keyID)"))
        XCTAssertTrue(syncSource.contains("isRefreshing = !refreshingKeyIDs.isEmpty"))
    }

    func test本地网络用途说明同时覆盖服务器同步与Android迁移() throws {
        let project = try TestSourceReader.read(["project.yml"])
        let infoPlist = try TestSourceReader.read(["RoutinUsage", "Info.plist"])
        let description = "MyToken 需要访问本地网络，以便连接局域网中的 MyToken 服务端同步凭证，或向 Android 客户端一次性加密迁移凭证。"

        XCTAssertTrue(project.contains(description))
        XCTAssertEqual(
            project.components(separatedBy: description).count - 1,
            1,
            "project.yml 的 target info 应保留本地网络说明（避免全局 INFOPLIST_KEY_* 重复声明）"
        )
        XCTAssertTrue(infoPlist.contains(description))
        // 服务器同步与 New API 自建实例允许用户自填明文 HTTP 地址，
        // 无法逐域名列 ATS 白名单，因此 project.yml 与 Info.plist 必须一致放行。
        XCTAssertTrue(project.contains("NSAppTransportSecurity"))
        XCTAssertTrue(project.contains("NSAllowsArbitraryLoads: true"))
        XCTAssertTrue(infoPlist.contains("<key>NSAppTransportSecurity</key>"))
        XCTAssertTrue(infoPlist.contains("<key>NSAllowsArbitraryLoads</key>"))
        XCTAssertTrue(infoPlist.contains("<true/>"))
        // 注释说明真实范围：ServerSync 与 New API 的 http:// 均有明文警告，New API 保存前需确认。
        XCTAssertTrue(project.contains("New API 的 baseURL"))
        XCTAssertTrue(project.contains("明文警告"))
        XCTAssertTrue(project.contains("保存前还需用户确认"))
        XCTAssertTrue(project.contains("固定供应商与更新 CDN 镜像仅允许 HTTPS"))
        XCTAssertFalse(project.contains("App 其余流量均为固定供应商 HTTPS，不受影响"))
        XCTAssertTrue(infoPlist.contains("New API 的 baseURL"))
        XCTAssertTrue(infoPlist.contains("保存前还需用户确认"))
    }

    func test同步后弹窗与状态栏读取同一实时displayOrder观察链() throws {
        let popover = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])

        XCTAssertTrue(popover.contains("let enabledIDs = Set(store.visibleKeyIDs)"))
        XCTAssertTrue(popover.contains("let visibility = settings.displayOrder.visible(enabledIDs: enabledIDs)"))
        XCTAssertTrue(popover.contains("return visibility.popoverIDs"))
        XCTAssertTrue(popover.contains("ForEach(filteredPopoverKeyIDs, id: \\.self)"))
        XCTAssertTrue(popover.contains("ProviderFilterMenu("))
        XCTAssertTrue(popover.contains("options: filterOptions"))
        XCTAssertTrue(popover.contains("popoverKeyIDs.reduce(into: [:])"))

        let controller = try TestSourceReader.read([
            "RoutinUsage", "App", "StatusBarController.swift"
        ])

        XCTAssertTrue(controller.contains("_ = environment.settings.displayOrder"))
        XCTAssertTrue(controller.contains("_ = environment.store.states"))
        XCTAssertTrue(controller.contains("let enabledIDs = Set(environment.store.visibleKeyIDs)"))
        XCTAssertTrue(controller.contains("let visibility = environment.settings.displayOrder.visible(enabledIDs: enabledIDs)"))
        XCTAssertTrue(controller.contains("let selectedIndicators = visibility.menuBarIDs.compactMap"))
    }

    func test同步页按上次地址自动连接并提供预览更换服务器入口() throws {
        let viewSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])
        let clientSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncClient.swift"
        ])
        let environmentSource = try TestSourceReader.read([
            "RoutinUsage", "App", "AppEnvironment.swift"
        ])

        // 初始化回填上次地址与已存密码，打开 sheet 只触发一次自动连接。
        XCTAssertTrue(viewSource.contains("restoreLastAddress()"))
        XCTAssertTrue(viewSource.contains("func onAppear()"))
        XCTAssertTrue(viewSource.contains("model.onAppear()"))
        XCTAssertTrue(viewSource.contains("shouldAutoConnectOnAppear"))
        XCTAssertTrue(viewSource.contains("hasHandledOnAppear"))
        XCTAssertTrue(viewSource.contains("associatedAddress"))
        XCTAssertTrue(viewSource.contains("client: any ServerSyncBackupFetching"))
        XCTAssertTrue(viewSource.contains("addressStore.saveLastAddress(address)"))
        XCTAssertTrue(viewSource.contains("addressStore.removeLastAddress()"))
        XCTAssertTrue(viewSource.contains("guard !newValue.isEmpty else { return }"))

        // 自动连接 401 清理失效密码并关闭记住密码；其他失败保留表单输入。
        XCTAssertTrue(viewSource.contains("isAutomatic, error == .invalidPassword"))
        XCTAssertTrue(viewSource.contains("passwordStore.removePassword(for: address, username: username)"))
        XCTAssertTrue(viewSource.contains("rememberPassword = false"))
        XCTAssertTrue(viewSource.contains("password = \"\""))

        // 表单帮助文案、预览地址展示与返回表单入口。
        XCTAssertTrue(viewSource.contains("上次使用的地址会自动记住"))
        XCTAssertTrue(viewSource.contains("previewServerAddress"))
        XCTAssertTrue(viewSource.contains("服务端：\\(model.previewServerAddress)"))
        XCTAssertTrue(viewSource.contains("更换服务器"))
        XCTAssertTrue(viewSource.contains("重新填写"))
        XCTAssertTrue(viewSource.contains("returnToForm()"))

        // 地址存储协议与独立 UserDefaults 实现，密码与会话约束保持。
        XCTAssertTrue(clientSource.contains("protocol ServerSyncAddressStoring"))
        XCTAssertTrue(clientSource.contains("AppLocalServerSyncAddressStore"))
        XCTAssertTrue(clientSource.contains("serverSync.lastAddress.v1"))
        XCTAssertTrue(clientSource.contains("readLastAddress()"))
        XCTAssertTrue(clientSource.contains("saveLastAddress("))
        XCTAssertTrue(clientSource.contains("removeLastAddress()"))
        XCTAssertTrue(clientSource.contains("serverSync.lastUsername.v1"))
        XCTAssertTrue(clientSource.contains("readLastUsername"))
        XCTAssertTrue(clientSource.contains("saveLastUsername"))
        XCTAssertTrue(clientSource.contains("removeLastUsername"))
        XCTAssertTrue(viewSource.contains("saveLastUsername(username, for: address)"))
        XCTAssertTrue(viewSource.contains("readLastUsername(for: lastAddress)"))
        XCTAssertTrue(clientSource.contains("address.canonicalString"))
        XCTAssertFalse(clientSource.contains("SecItem"))
        XCTAssertFalse(clientSource.contains("kSecClass"))
        XCTAssertTrue(environmentSource.contains("serverSyncAddressStore"))
        XCTAssertTrue(environmentSource.contains("AppLocalServerSyncAddressStore(defaults: defaults)"))
        XCTAssertFalse(viewSource.contains("settings.applyBackup"))
        XCTAssertFalse(viewSource.contains("httpCookieStorage"))
    }
}
