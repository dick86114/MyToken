import XCTest

final class ServerSyncPushViewSourceTests: XCTestCase {
    func test同步页顶部提供方向切换入口且默认从服务器拉取() throws {
        let viewSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])
        let pushSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncPush.swift"
        ])

        XCTAssertTrue(viewSource.contains("directionPicker"))
        XCTAssertTrue(viewSource.contains("ServerSyncDirection.allCases"))
        XCTAssertTrue(viewSource.contains("directionBinding"))
        XCTAssertTrue(viewSource.contains("accessibilityLabel: \"同步方向\""))
        XCTAssertTrue(viewSource.contains("setDirection"))
        XCTAssertTrue(pushSource.contains("enum ServerSyncDirection"))
        XCTAssertTrue(pushSource.contains("case pull"))
        XCTAssertTrue(pushSource.contains("case push"))
        XCTAssertTrue(pushSource.contains("从服务器拉取"))
        XCTAssertTrue(pushSource.contains("推送到服务器"))
        XCTAssertTrue(viewSource.contains("推送到服务器"))
        XCTAssertTrue(viewSource.contains("从服务器同步"))
    }

    func test推送表单说明只写服务端凭证且不改服务端偏好() throws {
        let viewSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])

        XCTAssertTrue(viewSource.contains("仅推送凭证"))
        XCTAssertTrue(viewSource.contains("推送只写服务端凭证，不改服务端偏好设置"))
        XCTAssertTrue(viewSource.contains("上传文档的偏好设置会原样使用服务端当前值"))
        XCTAssertTrue(viewSource.contains("未改动服务端偏好设置"))
        XCTAssertTrue(viewSource.contains("只写服务端凭证，不改服务端偏好设置"))
    }

    func test推送预览展示统计明细模式切换与覆盖服务端二次确认() throws {
        let viewSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])
        let pushSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncPush.swift"
        ])

        // 推送流程：连接中帮助文案、预览统计与明细。
        XCTAssertTrue(viewSource.contains("pushPreviewContent"))
        XCTAssertTrue(viewSource.contains("pushStatsSection"))
        XCTAssertTrue(viewSource.contains("pushItemsSection"))
        XCTAssertTrue(viewSource.contains("推送预览"))
        XCTAssertTrue(viewSource.contains("推送明细"))
        XCTAssertTrue(viewSource.contains("新增 \\(counts.added)"))
        XCTAssertTrue(viewSource.contains("更新 \\(counts.updated)"))
        XCTAssertTrue(viewSource.contains("冲突跳过 \\(counts.skippedConflict)"))
        XCTAssertTrue(viewSource.contains("重复跳过 \\(counts.skippedDuplicate)"))
        XCTAssertTrue(viewSource.contains("服务端独有保留 \\(counts.serverOnly)"))
        XCTAssertTrue(viewSource.contains("服务端将删除 \\(counts.removed)"))
        XCTAssertTrue(viewSource.contains("keySuffix"))
        XCTAssertTrue(viewSource.contains("尾号"))

        // 模式切换：增量合并（默认）与覆盖服务端。
        XCTAssertTrue(viewSource.contains("推送方式"))
        XCTAssertTrue(viewSource.contains("pushTitle"))
        XCTAssertTrue(pushSource.contains("case .merge"))
        XCTAssertTrue(pushSource.contains("增量合并"))
        XCTAssertTrue(pushSource.contains("覆盖服务端"))
        XCTAssertTrue(pushSource.contains("以本机凭证集合整体替换服务端"))

        // 覆盖服务端：destructive 警告、将删除清单与带数量二次确认。
        XCTAssertTrue(viewSource.contains("覆盖服务端为破坏性操作"))
        XCTAssertTrue(viewSource.contains("将删除"))
        XCTAssertTrue(viewSource.contains("服务端将删除的凭证"))
        XCTAssertTrue(viewSource.contains("showsPushOverwriteConfirmation"))
        XCTAssertTrue(viewSource.contains("确定覆盖服务端凭证？"))
        XCTAssertTrue(viewSource.contains("覆盖服务端并推送 \\(model.pushApplyCount) 条"))
        XCTAssertTrue(viewSource.contains("role: .destructive"))
        XCTAssertTrue(viewSource.contains("pushOverwriteConfirmationMessage"))
        XCTAssertTrue(viewSource.contains("pushApplyCount"))
        XCTAssertTrue(viewSource.contains("此操作无法撤销"))
        XCTAssertTrue(viewSource.contains("推送完成"))
        XCTAssertTrue(viewSource.contains("summaryText"))
        XCTAssertTrue(viewSource.contains("正在推送到服务端…"))
    }

    func test推送方向和错误分支复用自动连接更换服务器与401锁定初始化文案() throws {
        let viewSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])
        let pushSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncPush.swift"
        ])
        let clientSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncClient.swift"
        ])

        XCTAssertTrue(viewSource.contains("performPushConnect"))
        XCTAssertTrue(viewSource.contains("isAutomatic, error == .invalidPassword"))
        XCTAssertTrue(viewSource.contains("passwordStore.removePassword(for: address, username: username)"))
        XCTAssertTrue(viewSource.contains("returnToForm()"))
        XCTAssertTrue(viewSource.contains("更换服务器"))
        XCTAssertTrue(viewSource.contains("client: any ServerSyncBackupFetching"))
        XCTAssertTrue(viewSource.contains("pushClient: (any ServerSyncBackupPushing)?"))
        XCTAssertTrue(viewSource.contains("restoreLastAddress()"))
        XCTAssertTrue(viewSource.contains("func onAppear()"))

        XCTAssertTrue(pushSource.contains("protocol ServerSyncBackupPushing"))
        XCTAssertTrue(pushSource.contains("preparePush("))
        XCTAssertTrue(pushSource.contains("applyPush("))
        XCTAssertTrue(pushSource.contains("api/v1/backup/import"))
        XCTAssertTrue(pushSource.contains("dryRun"))
        XCTAssertTrue(pushSource.contains("ConfigurationBackupService.makeCredentials"))
        XCTAssertTrue(pushSource.contains("exported.rawSettings"))
        XCTAssertTrue(pushSource.contains("uploadDocumentData"))
        XCTAssertTrue(pushSource.contains("ServerSyncPushPlanner"))

        // 服务端错误码映射齐全且不把响应消息直接写入文案。
        XCTAssertTrue(pushSource.contains("\"unsupported_schema\""))
        XCTAssertTrue(pushSource.contains("\"invalid_settings\""))
        XCTAssertTrue(pushSource.contains("\"invalid_credential\""))
        XCTAssertTrue(pushSource.contains("\"backup_too_large\""))
        XCTAssertTrue(pushSource.contains("case 401, 403:"))
        XCTAssertTrue(pushSource.contains("case 404:"))
        XCTAssertTrue(pushSource.contains("case 413:"))
        XCTAssertTrue(pushSource.contains("unsupported providerid"))
        XCTAssertTrue(pushSource.contains("unsupported credentialkind"))
        XCTAssertTrue(clientSource.contains("case backupTooLarge"))
        XCTAssertTrue(clientSource.contains("case pushRejected"))
        XCTAssertTrue(clientSource.contains("case localCredentialUnavailable"))
        XCTAssertTrue(clientSource.contains("请先升级 MyToken Docker 服务端"))
        XCTAssertTrue(clientSource.contains("10 MB"))
    }

    func test推送相关源码不写日志不落盘且拉取文案保留() throws {
        let viewSource = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "ServerSyncView.swift"
        ])
        let pushSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncPush.swift"
        ])
        let clientSource = try TestSourceReader.read([
            "RoutinUsage", "Sync", "ServerSyncClient.swift"
        ])

        for source in [viewSource, pushSource, clientSource] {
            XCTAssertFalse(source.contains("print("))
            XCTAssertFalse(source.contains("os_log"))
            XCTAssertFalse(source.contains("Logger("))
            XCTAssertFalse(source.contains("NSLog"))
            XCTAssertFalse(source.contains("FileManager"))
            XCTAssertFalse(source.contains("write(to:"))
        }
        // 拉取方向既有入口与文案仍在，保证既有测试与行为不受推送影响。
        XCTAssertTrue(viewSource.contains("覆盖本地"))
        XCTAssertTrue(viewSource.contains("覆盖本地为破坏性操作"))
        XCTAssertTrue(viewSource.contains("确定覆盖本地凭证？"))
        XCTAssertTrue(viewSource.contains("仅本地保留"))
        XCTAssertTrue(viewSource.contains("将删除的本地凭证"))
        XCTAssertTrue(clientSource.contains("ConfigurationBackupService.backup(from:"))
    }
}
