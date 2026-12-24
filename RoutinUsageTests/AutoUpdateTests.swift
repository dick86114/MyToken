import Foundation
import XCTest
@testable import RoutinUsage

@MainActor
final class AutoUpdateTests: XCTestCase {
    // MARK: - 偏好

    func test自动更新偏好默认开启并可持久化() throws {
        let suiteName = "AutoUpdateTests.prefs-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let preferences = AppUpdatePreferences(defaults: defaults)
        XCTAssertTrue(preferences.isEnabled)
        XCTAssertEqual(AutoUpdatePreference.load(from: defaults), true)

        preferences.setEnabled(false)
        XCTAssertFalse(preferences.isEnabled)
        XCTAssertEqual(defaults.bool(forKey: AutoUpdatePreference.defaultsKey), false)
        XCTAssertFalse(AppUpdatePreferences(defaults: defaults).isEnabled)
        XCTAssertEqual(AutoUpdatePreference.load(from: defaults), false)

        preferences.setEnabled(true)
        XCTAssertTrue(AppUpdatePreferences(defaults: defaults).isEnabled)
        XCTAssertEqual(defaults.bool(forKey: AutoUpdatePreference.defaultsKey), true)
    }

    func test环境暴露自动更新开关并写回偏好() throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: nil)
        defer { context.cleanUp() }
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        XCTAssertTrue(environment.autoUpdateEnabled)
        environment.setAutoUpdateEnabled(false)
        XCTAssertFalse(environment.autoUpdateEnabled)
        XCTAssertFalse(AppUpdatePreferences(defaults: context.defaults).isEnabled)
        XCTAssertEqual(
            context.defaults.object(forKey: AutoUpdatePreference.defaultsKey) as? Bool,
            false
        )
    }

    // MARK: - 自动检查与下载

    func test自动检查发现更新后自动下载到私有暂存目录且不自动安装() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: nil)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.data(payload, progress: [0.25, 0.75, 1]))
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .readyToInstall(update) }

        let downloadCount = await context.service.downloadCount
        let downloadedVersions = await context.service.downloadedVersions
        let installCount = await context.installer.count()
        let events = await context.logger.events
        XCTAssertEqual(downloadCount, 1)
        XCTAssertEqual(downloadedVersions, ["1.2.0"])
        XCTAssertEqual(installCount, 0)
        XCTAssertTrue(events.contains { $0.event == "update_auto_download_succeeded" })
        XCTAssertFalse(events.contains { $0.event == "update_auto_download_failed" })
        XCTAssertFalse(events.contains { $0.event == "update_install_started" })

        let stagedURL = context.stagingRoot.appendingPathComponent("MyToken-1.2.0.dmg")
        XCTAssertTrue(FileManager.default.fileExists(atPath: stagedURL.path))
        XCTAssertEqual(try Data(contentsOf: stagedURL), payload)
        let directoryPermissions = try filePermissions(at: context.stagingRoot)
        let filePermissions = try filePermissions(at: stagedURL)
        XCTAssertEqual(directoryPermissions, 0o700)
        XCTAssertEqual(filePermissions, 0o600)
    }

    func test开关关闭时发现更新只提示不自动下载() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: false)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.data(payload))
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .available(update) }
        // 保持一段观察窗口，确认没有被自动下载替换。
        for _ in 0..<5 { await Task.yield() }

        let downloadCount = await context.service.downloadCount
        let installCount = await context.installer.count()
        let events = await context.logger.events
        XCTAssertEqual(environment.updateStatus, .available(update))
        XCTAssertEqual(downloadCount, 0)
        XCTAssertEqual(installCount, 0)
        XCTAssertFalse(events.contains { $0.event == "update_auto_download_succeeded" })
        XCTAssertFalse(events.contains { $0.event == "update_auto_download_failed" })
        XCTAssertEqual(stagingContents(of: context), [])
    }

    func test打开开关会立即触发当前可更新版本的自动下载() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: false)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.suspended)
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .available(update) }
        let initialDownloadCount = await context.service.downloadCount
        XCTAssertEqual(initialDownloadCount, 0)

        environment.setAutoUpdateEnabled(true)
        XCTAssertEqual(environment.updateStatus, .autoDownloading(update, progress: nil))
        await context.service.waitUntilDownloadSuspended()
        await waitUntil {
            environment.updateStatus == .autoDownloading(update, progress: nil)
        }

        await context.service.emitProgress(0.42)
        await waitUntil {
            environment.updateStatus == .autoDownloading(update, progress: 0.42)
        }

        try await context.service.completeDownload(data: payload)
        await waitUntil { environment.updateStatus == .readyToInstall(update) }
        let downloadCount = await context.service.downloadCount
        let installCount = await context.installer.count()
        XCTAssertEqual(downloadCount, 1)
        XCTAssertEqual(installCount, 0)
    }

    func test下载中关闭自动更新会取消下载并回到可手动安装状态() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.suspended)
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await context.service.waitUntilDownloadSuspended()
        await context.service.emitProgress(0.3)
        await waitUntil {
            environment.updateStatus == .autoDownloading(update, progress: 0.3)
        }

        environment.setAutoUpdateEnabled(false)

        XCTAssertEqual(environment.updateStatus, .available(update))
        XCTAssertFalse(environment.autoUpdateEnabled)
        await waitUntil { await context.service.downloadCancellationCount == 1 }
        let downloadCount = await context.service.downloadCount
        let installCount = await context.installer.count()
        let events = await context.logger.events
        XCTAssertEqual(downloadCount, 1)
        XCTAssertEqual(installCount, 0)
        XCTAssertTrue(events.contains { $0.event == "update_auto_download_cancelled" })
        XCTAssertFalse(events.contains { $0.event == "update_auto_download_succeeded" })
        for _ in 0..<5 { await Task.yield() }
        XCTAssertEqual(environment.updateStatus, .available(update))
        XCTAssertEqual(stagingContents(of: context), [])
    }

    func test自动下载失败静默回退手动安装并提供重试() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(
            .failure(.downloadFailed("网络传输失败：网络连接中断"), progress: [0.2])
        )
        await context.service.enqueueDownload(.data(payload, progress: [1]))
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .available(update) }

        let failureEvents = await context.logger.events(named: "update_auto_download_failed")
        let successEvents = await context.logger.events(named: "update_auto_download_succeeded")
        let installCountBeforeRetry = await context.installer.count()
        XCTAssertEqual(environment.updateStatus, .available(update))
        XCTAssertEqual(failureEvents.count, 1)
        XCTAssertTrue(failureEvents.first?.details?.contains("version=1.2.0") == true)
        XCTAssertTrue(successEvents.isEmpty)
        XCTAssertEqual(installCountBeforeRetry, 0)
        if case .failed = environment.updateStatus {
            XCTFail("自动下载失败不应进入错误提示状态")
        }
        XCTAssertEqual(stagingContents(of: context), [])

        await environment.installAvailableUpdate()

        let downloadCount = await context.service.downloadCount
        let installCalls = await context.installer.allCalls()
        XCTAssertEqual(environment.updateStatus, .completed("1.2.0"))
        XCTAssertEqual(downloadCount, 2)
        XCTAssertEqual(installCalls.count, 1)
        XCTAssertEqual(installCalls.first?.update, update)
        XCTAssertEqual(installCalls.first?.previousVersion, RoutinUsageApp.currentVersion)
        let stagedFile = context.stagingRoot.appendingPathComponent("MyToken-1.2.0.dmg").path
        XCTAssertNotEqual(installCalls.first?.dmgURL.path, stagedFile)
    }

    // MARK: - 启动恢复与暂存校验

    func test启动恢复匹配的已暂存更新直接进入待重启且不重新下载() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: false)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        let staged = try await context.prestage(update: update, payload: payload)
        XCTAssertTrue(FileManager.default.fileExists(atPath: staged.fileURL.path))
        await context.service.enqueueCheck(.update(update))
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .readyToInstall(update) }

        let downloadCount = await context.service.downloadCount
        let installCount = await context.installer.count()
        let successEvents = await context.logger.events(named: "update_auto_download_succeeded")
        XCTAssertEqual(environment.updateStatus, .readyToInstall(update))
        XCTAssertEqual(downloadCount, 0)
        XCTAssertEqual(installCount, 0)
        XCTAssertTrue(successEvents.isEmpty)
        XCTAssertTrue(FileManager.default.fileExists(atPath: staged.fileURL.path))
    }

    func test启动恢复暂存校验失败时清理并重新下载() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        let staged = try await context.prestage(update: update, payload: payload)
        try Data("tampered".utf8).write(to: staged.fileURL)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.suspended)
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await context.service.waitUntilDownloadSuspended()
        await waitUntil {
            environment.updateStatus == .autoDownloading(update, progress: nil)
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: staged.fileURL.path))

        try await context.service.completeDownload(data: payload)
        await waitUntil { environment.updateStatus == .readyToInstall(update) }

        let downloadCount = await context.service.downloadCount
        let installCount = await context.installer.count()
        XCTAssertEqual(downloadCount, 1)
        XCTAssertEqual(installCount, 0)
        XCTAssertTrue(FileManager.default.fileExists(atPath: staged.fileURL.path))
    }

    func test启动恢复暂存文件缺失时清理并重新下载() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        let staged = try await context.prestage(update: update, payload: payload)
        try FileManager.default.removeItem(at: staged.fileURL)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.suspended)
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await context.service.waitUntilDownloadSuspended()
        await waitUntil {
            environment.updateStatus == .autoDownloading(update, progress: nil)
        }

        try await context.service.completeDownload(data: payload)
        await waitUntil { environment.updateStatus == .readyToInstall(update) }

        let downloadCount = await context.service.downloadCount
        XCTAssertEqual(downloadCount, 1)
        XCTAssertTrue(FileManager.default.fileExists(atPath: staged.fileURL.path))
    }

    func test周期调度检查发现更新同样触发自动下载() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        await context.service.enqueueCheck(.none)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.data(payload, progress: [1]))
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .idle }
        let initialDownloadCount = await context.service.downloadCount
        XCTAssertEqual(initialDownloadCount, 0)

        context.scheduler.fireTick()
        await waitUntil { environment.updateStatus == .readyToInstall(update) }

        let downloadCount = await context.service.downloadCount
        let checkCount = await context.service.checkCount
        XCTAssertEqual(checkCount, 2)
        XCTAssertEqual(downloadCount, 1)
    }

    func test版本不匹配的旧暂存会被清理并下载新版本() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let oldPayload = Data("dmg-1.2.0-payload".utf8)
        let newPayload = Data("dmg-1.3.0-payload".utf8)
        let oldUpdate = makeUpdate(version: "1.2.0", payload: oldPayload)
        let newUpdate = makeUpdate(version: "1.3.0", payload: newPayload)
        let oldStaged = try await context.prestage(update: oldUpdate, payload: oldPayload)
        await context.service.enqueueCheck(.update(newUpdate))
        await context.service.enqueueDownload(.suspended)
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await context.service.waitUntilDownloadSuspended()
        await waitUntil {
            environment.updateStatus == .autoDownloading(newUpdate, progress: nil)
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: oldStaged.fileURL.path))

        try await context.service.completeDownload(data: newPayload)
        await waitUntil { environment.updateStatus == .readyToInstall(newUpdate) }

        let downloadCount = await context.service.downloadCount
        XCTAssertEqual(downloadCount, 1)
        let newStagedURL = context.stagingRoot.appendingPathComponent("MyToken-1.3.0.dmg")
        XCTAssertTrue(FileManager.default.fileExists(atPath: newStagedURL.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: oldStaged.fileURL.path))
    }

    func test暂存目录权限旧版本清理与摘要校验() async throws {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("staging-store-tests-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let store = UpdateStagingStore(directoryURL: root)
        let firstPayload = Data("first-dmg".utf8)
        let firstUpdate = makeUpdate(version: "1.2.0", payload: firstPayload)
        let firstURL = root.deletingLastPathComponent()
            .appendingPathComponent("first-\(UUID().uuidString).dmg")
        try firstPayload.write(to: firstURL)
        defer { try? FileManager.default.removeItem(at: firstURL) }

        let first = try await store.stage(
            downloadedURL: firstURL,
            update: firstUpdate,
            token: "token-1"
        )
        XCTAssertEqual(try filePermissions(at: root), 0o700)
        XCTAssertEqual(try filePermissions(at: first.fileURL), 0o600)
        let validated = await store.validate(first)
        XCTAssertTrue(validated)
        let loaded = await store.loadStagedUpdate(for: firstUpdate)
        XCTAssertEqual(loaded, first)

        // 旧 token 的迟到清理不能删除新暂存。
        let secondPayload = Data("second-dmg".utf8)
        let secondUpdate = makeUpdate(version: "1.3.0", payload: secondPayload)
        let secondURL = root.deletingLastPathComponent()
            .appendingPathComponent("second-\(UUID().uuidString).dmg")
        try secondPayload.write(to: secondURL)
        defer { try? FileManager.default.removeItem(at: secondURL) }
        let second = try await store.stage(
            downloadedURL: secondURL,
            update: secondUpdate,
            token: "token-2"
        )
        await store.discard(token: "token-1")
        XCTAssertFalse(FileManager.default.fileExists(atPath: first.fileURL.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: second.fileURL.path))
        let secondValidated = await store.validate(second)
        XCTAssertTrue(secondValidated)

        // 摘要不匹配时拒绝并清理。
        try Data("tampered-dmg".utf8).write(to: second.fileURL)
        let loadedTampered = await store.loadStagedUpdate(for: secondUpdate)
        XCTAssertNil(loadedTampered)
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: root.path), [])
    }

    func test暂存在缺少摘要时仍校验文件存在且非空() async throws {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("staging-nohash-tests-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let store = UpdateStagingStore(directoryURL: root.appendingPathComponent("Staging", isDirectory: true))
        let payload = Data("no-hash-dmg".utf8)
        let update = AppUpdate(
            version: "1.2.0",
            releaseURL: URL(string: "https://example.com/releases/v1.2.0")!,
            downloadURL: URL(string: "https://example.com/MyToken-1.2.0.dmg")!,
            notes: "无摘要发布"
        )
        let sourceURL = root.appendingPathComponent("source.dmg")
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        try payload.write(to: sourceURL)
        let staged = try await store.stage(downloadedURL: sourceURL, update: update, token: "no-hash")
        let loaded = await store.loadStagedUpdate(for: update)
        XCTAssertEqual(loaded, staged)
        let validated = await store.validate(staged)
        XCTAssertTrue(validated)

        try Data().write(to: staged.fileURL)
        let loadedEmpty = await store.loadStagedUpdate(for: update)
        XCTAssertNil(loadedEmpty)
        let stagingDirectory = root.appendingPathComponent("Staging", isDirectory: true)
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: stagingDirectory.path), [])
    }

    // MARK: - 重启并更新与安装回退

    func test重启并更新使用已暂存安装包且不重复下载() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.suspended)
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await context.service.waitUntilDownloadSuspended()
        try await context.service.completeDownload(data: payload)
        await waitUntil { environment.updateStatus == .readyToInstall(update) }
        let stagedURL = context.stagingRoot.appendingPathComponent("MyToken-1.2.0.dmg")
        XCTAssertTrue(FileManager.default.fileExists(atPath: stagedURL.path))

        await environment.installAvailableUpdate()

        let calls = await context.installer.allCalls()
        let downloadCount = await context.service.downloadCount
        let events = await context.logger.events
        XCTAssertEqual(calls.count, 1)
        XCTAssertEqual(calls.first?.dmgURL.standardizedFileURL.path, stagedURL.standardizedFileURL.path)
        XCTAssertEqual(calls.first?.update, update)
        XCTAssertEqual(calls.first?.previousVersion, RoutinUsageApp.currentVersion)
        XCTAssertEqual(downloadCount, 1)
        XCTAssertEqual(environment.updateStatus, .completed("1.2.0"))
        XCTAssertTrue(events.contains {
            $0.event == "update_install_started" && ($0.details?.contains("source=staged") == true)
        })
        XCTAssertEqual(stagingContents(of: context), [])
    }

    func test安装前暂存失效会回退到下载并安装() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        let staged = try await context.prestage(update: update, payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.data(payload, progress: [1]))
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .readyToInstall(update) }
        try FileManager.default.removeItem(at: staged.fileURL)

        await environment.installAvailableUpdate()

        let calls = await context.installer.allCalls()
        let downloadCount = await context.service.downloadCount
        let events = await context.logger.events
        XCTAssertEqual(downloadCount, 1)
        XCTAssertEqual(calls.count, 1)
        XCTAssertNotEqual(
            calls.first?.dmgURL.standardizedFileURL.path,
            staged.fileURL.standardizedFileURL.path
        )
        XCTAssertEqual(environment.updateStatus, .completed("1.2.0"))
        XCTAssertTrue(events.contains { $0.event == "update_staged_file_invalid" })
        XCTAssertTrue(events.contains { $0.event == "update_install_started" })
    }

    func test暂存安装成功记录完成提示并启动新版本() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        let destination = FileManager.default.temporaryDirectory
            .appendingPathComponent("MyToken-\(UUID().uuidString).app", isDirectory: true)
        let launchRecorder = AutoUpdateLaunchRecorder()
        let pipeline = AutoUpdateInstallPipelineStub(
            defaults: context.defaults,
            destination: destination,
            launchRecorder: launchRecorder
        )
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.data(payload, progress: [1]))
        let environment = context.makeEnvironment(updateInstaller: pipeline)
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .readyToInstall(update) }
        let stagedURL = context.stagingRoot.appendingPathComponent("MyToken-1.2.0.dmg")

        await environment.installAvailableUpdate()

        let calls = pipeline.calls
        let notice = UpdateCompletionNotice.consume(defaults: context.defaults)
        let launchEntries = launchRecorder.entries
        XCTAssertEqual(calls.count, 1)
        XCTAssertEqual(
            calls.first?.dmgURL.standardizedFileURL.path,
            stagedURL.standardizedFileURL.path
        )
        XCTAssertEqual(calls.first?.version, "1.2.0")
        XCTAssertEqual(calls.first?.previousVersion, RoutinUsageApp.currentVersion)
        XCTAssertEqual(notice?.version, "1.2.0")
        XCTAssertEqual(notice?.previousVersion, RoutinUsageApp.currentVersion)
        XCTAssertEqual(notice?.notes, update.notes)
        XCTAssertEqual(notice?.releaseURL, update.releaseURL)
        XCTAssertEqual(launchEntries.count, 1)
        XCTAssertEqual(launchEntries.first?.destination, destination)
        XCTAssertEqual(launchEntries.first?.version, "1.2.0")
        XCTAssertEqual(environment.updateStatus, .completed("1.2.0"))
    }

    func test暂存安装失败展示错误并保留重试能力() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        let staged = try await context.prestage(update: update, payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueCheck(.update(update))
        await context.installer.setOutcome(
            .updateServiceFailure(.installFailed("无法挂载更新磁盘映像"))
        )
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .readyToInstall(update) }

        await environment.installAvailableUpdate()

        XCTAssertEqual(
            environment.updateStatus,
            .failed("安装更新失败：无法挂载更新磁盘映像。请从 GitHub 手动安装")
        )
        XCTAssertTrue(FileManager.default.fileExists(atPath: staged.fileURL.path))
        let failedEvents = await context.logger.events(named: "update_install_failed")
        XCTAssertEqual(failedEvents.count, 1)
        XCTAssertEqual(environment.isInstallingStagedUpdate, false)

        // 失败后保留暂存；再次检查同版本可直接回到待重启状态，不必重新下载。
        await environment.checkForUpdates()
        XCTAssertEqual(environment.updateStatus, .readyToInstall(update))
        let downloadCount = await context.service.downloadCount
        XCTAssertEqual(downloadCount, 0)
        let stillStaged = await environment.isInstallingStagedUpdate
        XCTAssertFalse(stillStaged)
    }

    func test暂存安装未知错误展示通用提示() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        _ = try await context.prestage(update: update, payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.installer.setOutcome(.genericFailure)
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .readyToInstall(update) }

        await environment.installAvailableUpdate()

        XCTAssertEqual(environment.updateStatus, .failed("安装更新失败，请下载后手动安装"))
    }

    // MARK: - 并发边界与手动流程回归

    func test自动下载中手动检查与重复安装不会打断下载() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.suspended)
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await context.service.waitUntilDownloadSuspended()
        let checkCountAfterStart = await context.service.checkCount
        let downloadCountBefore = await context.service.downloadCount
        XCTAssertEqual(checkCountAfterStart, 1)
        XCTAssertEqual(downloadCountBefore, 1)

        await environment.checkForUpdates()
        await environment.installAvailableUpdate()

        let checkCountAfter = await context.service.checkCount
        let downloadCountAfter = await context.service.downloadCount
        let installCount = await context.installer.count()
        XCTAssertEqual(checkCountAfter, 1)
        XCTAssertEqual(downloadCountAfter, 1)
        XCTAssertEqual(installCount, 0)
        XCTAssertEqual(environment.updateStatus, .autoDownloading(update, progress: nil))

        try await context.service.completeDownload(data: payload)
        await waitUntil { environment.updateStatus == .readyToInstall(update) }
        let installCountAfterReady = await context.installer.count()
        let downloadCountAfterReady = await context.service.downloadCount
        XCTAssertEqual(installCountAfterReady, 0)
        XCTAssertEqual(downloadCountAfterReady, 1)
    }

    func test已下载待重启时检查同版本或失败均不丢弃已下载版本() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        let staged = try await context.prestage(update: update, payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueCheck(.failure(.unavailable("GitHub API 返回 HTTP 502")))
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .readyToInstall(update) }

        await environment.checkForUpdates()
        XCTAssertEqual(environment.updateStatus, .readyToInstall(update))
        let downloadCount = await context.service.downloadCount
        XCTAssertEqual(downloadCount, 0)
        XCTAssertTrue(FileManager.default.fileExists(atPath: staged.fileURL.path))

        await environment.checkForUpdates()
        XCTAssertEqual(environment.updateStatus, .readyToInstall(update))
        XCTAssertTrue(FileManager.default.fileExists(atPath: staged.fileURL.path))
        let installCount = await context.installer.count()
        XCTAssertEqual(installCount, 0)
    }

    func test已下载待重启时发现新版本会清理旧暂存并自动下载新版本() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: true)
        defer { context.cleanUp() }
        let oldPayload = Data("dmg-1.2.0-payload".utf8)
        let newPayload = Data("dmg-1.3.0-payload".utf8)
        let oldUpdate = makeUpdate(version: "1.2.0", payload: oldPayload)
        let newUpdate = makeUpdate(version: "1.3.0", payload: newPayload)
        let oldStaged = try await context.prestage(update: oldUpdate, payload: oldPayload)
        await context.service.enqueueCheck(.update(oldUpdate))
        await context.service.enqueueCheck(.update(newUpdate))
        await context.service.enqueueDownload(.suspended)
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .readyToInstall(oldUpdate) }

        await environment.checkForUpdates()
        await context.service.waitUntilDownloadSuspended()
        await waitUntil {
            environment.updateStatus == .autoDownloading(newUpdate, progress: nil)
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: oldStaged.fileURL.path))

        try await context.service.completeDownload(data: newPayload)
        await waitUntil { environment.updateStatus == .readyToInstall(newUpdate) }

        let downloadCount = await context.service.downloadCount
        let downloadedVersions = await context.service.downloadedVersions
        let installCount = await context.installer.count()
        XCTAssertEqual(downloadCount, 1)
        XCTAssertEqual(downloadedVersions, ["1.3.0"])
        XCTAssertEqual(installCount, 0)
        XCTAssertFalse(FileManager.default.fileExists(atPath: oldStaged.fileURL.path))
        let newStagedURL = context.stagingRoot.appendingPathComponent("MyToken-1.3.0.dmg")
        XCTAssertTrue(FileManager.default.fileExists(atPath: newStagedURL.path))
    }

    func test手动流程在关闭自动更新时保持不变() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: false)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(.data(payload, progress: [0.5, 1]))
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .available(update) }
        let downloadCountBefore = await context.service.downloadCount
        XCTAssertEqual(downloadCountBefore, 0)

        await environment.installAvailableUpdate()

        let calls = await context.installer.allCalls()
        let downloadCount = await context.service.downloadCount
        XCTAssertEqual(downloadCount, 1)
        XCTAssertEqual(calls.count, 1)
        XCTAssertEqual(calls.first?.update, update)
        XCTAssertEqual(environment.updateStatus, .completed("1.2.0"))
    }

    func test手动安装失败仍展示校验错误且不尝试安装() async throws {
        let context = try AutoUpdateHarness(autoUpdateEnabled: false)
        defer { context.cleanUp() }
        let payload = Data("dmg-1.2.0-payload".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        await context.service.enqueueCheck(.update(update))
        await context.service.enqueueDownload(
            .failure(.verificationFailed("更新包 SHA-256 与发布摘要不一致"))
        )
        let environment = context.makeEnvironment()
        defer { environment.stop() }

        await environment.start()
        await waitUntil { environment.updateStatus == .available(update) }

        await environment.installAvailableUpdate()

        let installCount = await context.installer.count()
        XCTAssertEqual(
            environment.updateStatus,
            .failed("更新包完整性校验失败：更新包 SHA-256 与发布摘要不一致。已取消安装，请前往 GitHub 手动下载")
        )
        XCTAssertEqual(installCount, 0)
    }

    // MARK: - UI 契约

    func test设置页提供自动更新开关与已下载待重启操作() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "HelpUpdateView.swift"
        ])

        XCTAssertTrue(source.contains("Toggle(\"自动更新\", isOn: autoUpdateBinding)"))
        XCTAssertTrue(source.contains("检测到新版本后自动下载，下载完成后在弹窗顶部提示重启并更新"))
        XCTAssertTrue(source.contains("setAutoUpdateEnabled"))
        XCTAssertTrue(source.contains("autoUpdateBinding"))
        XCTAssertTrue(source.contains("case let .autoDownloading(update, progress):"))
        XCTAssertTrue(source.contains("case let .readyToInstall(update):"))
        XCTAssertTrue(source.contains("\"重启并更新\""))
        XCTAssertTrue(source.contains("\"正在更新…\""))
        XCTAssertTrue(source.contains("environment.isInstallingStagedUpdate"))
        XCTAssertTrue(source.contains("UpdateNotesView(notes: update.notes, style: .reading)"))
        XCTAssertTrue(source.contains("下载更新"))
        XCTAssertTrue(source.contains("accessibilityLabel"))
        XCTAssertTrue(source.contains("accessibilityHint"))
        XCTAssertTrue(source.contains(".disabled(environment.isInstallingStagedUpdate)"))
        XCTAssertTrue(source.contains("正在下载 v\\($0)"))
    }

    func test主弹窗顶部仅在已下载待重启时显示重启并更新提示条() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let bodyStart = try XCTUnwrap(source.range(of: "var body: some View"))
        let headerStart = try XCTUnwrap(
            source.range(of: "private var headerBand", range: bodyStart.lowerBound..<source.endIndex)
        )
        let bodyBeforeHeader = String(source[bodyStart.lowerBound..<headerStart.lowerBound])

        XCTAssertTrue(bodyBeforeHeader.contains("updateStatus.readyToInstallUpdate"))
        XCTAssertTrue(bodyBeforeHeader.contains("readyToInstallBanner(update)"))
        XCTAssertLessThan(
            try XCTUnwrap(bodyBeforeHeader.range(of: "readyToInstallBanner(update)")).lowerBound,
            try XCTUnwrap(bodyBeforeHeader.range(of: "headerBand")).lowerBound
        )
        XCTAssertTrue(source.contains("新版本 v\\(update.version) 已下载完成 · 重启即可完成更新"))
        XCTAssertTrue(source.contains("Text(isInstallingUpdate ? \"正在更新…\" : \"重启并更新\")"))
        XCTAssertTrue(source.contains("Task { await installAvailableUpdate() }"))
        XCTAssertTrue(source.contains(".disabled(isInstallingUpdate)"))
        XCTAssertTrue(source.contains("accessibilityLabel("))
        XCTAssertTrue(source.contains("accessibilityHint(\"安装已下载的新版本并重新启动 MyToken\")"))
        XCTAssertTrue(source.contains("accessibilityReduceMotion"))
        XCTAssertTrue(source.contains(".focusable(true)"))
        XCTAssertTrue(source.contains(".lineLimit(1)"))
        XCTAssertTrue(source.contains(".minimumScaleFactor(0.8)"))
        XCTAssertTrue(source.contains(".transition(reduceMotion ? .opacity :"))
        XCTAssertFalse(source.contains(".overlay(alignment: .bottom)"))
        XCTAssertFalse(source.contains(".overlay(alignment: .center)"))

        let payload = Data("dmg".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        XCTAssertNil(AppUpdateStatus.idle.readyToInstallUpdate)
        XCTAssertNil(AppUpdateStatus.checking.readyToInstallUpdate)
        XCTAssertNil(AppUpdateStatus.available(update).readyToInstallUpdate)
        XCTAssertNil(AppUpdateStatus.autoDownloading(update, progress: 0.5).readyToInstallUpdate)
        XCTAssertNil(AppUpdateStatus.downloading(progress: 0.5).readyToInstallUpdate)
        XCTAssertNil(AppUpdateStatus.completed("1.2.0").readyToInstallUpdate)
        XCTAssertNil(AppUpdateStatus.failed("错误").readyToInstallUpdate)
        XCTAssertEqual(AppUpdateStatus.readyToInstall(update).readyToInstallUpdate, update)
    }

    func test自动下载中版本胶囊与状态描述展示进度() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        XCTAssertTrue(source.contains("autoDownloadChip(update, progress: progress)"))
        XCTAssertTrue(source.contains("正在下载 v\\(update.version)"))
        XCTAssertTrue(source.contains("正在下载 v\\(update.version)，已完成 \\(Int($0 * 100))%"))

        let payload = Data("dmg".utf8)
        let update = makeUpdate(version: "1.2.0", payload: payload)
        XCTAssertEqual(
            IssueReporter.statusDescription(.readyToInstall(update)),
            "已下载待重启 1.2.0"
        )
        XCTAssertEqual(
            IssueReporter.statusDescription(.autoDownloading(update, progress: 0.42)),
            "自动下载中 1.2.0 42%"
        )
        XCTAssertEqual(
            IssueReporter.statusDescription(.autoDownloading(update, progress: nil)),
            "自动下载中 1.2.0"
        )
    }

    // MARK: - Helpers

    private func makeUpdate(version: String, payload: Data) -> AppUpdate {
        AppUpdate(
            version: version,
            releaseURL: URL(string: "https://example.com/releases/v\(version)")!,
            downloadURL: URL(string: "https://example.com/MyToken-\(version).dmg")!,
            notes: "修复问题与稳定性改进",
            publishedAt: Date(timeIntervalSince1970: 1_800_000_000),
            assetName: "MyToken-\(version)-arm64.dmg",
            releaseTag: "v\(version)",
            expectedSHA256: GitHubUpdateService.sha256Hex(of: payload)
        )
    }

    private func stagingContents(of context: AutoUpdateHarness) -> [String] {
        (try? FileManager.default.contentsOfDirectory(atPath: context.stagingRoot.path)) ?? []
    }

    private func filePermissions(at url: URL) throws -> Int {
        let attributes = try FileManager.default.attributesOfItem(atPath: url.path)
        let value = try XCTUnwrap(attributes[.posixPermissions] as? NSNumber)
        return value.intValue & 0o777
    }

    private func waitUntil(
        timeout: TimeInterval = 3,
        _ condition: @escaping @MainActor () async -> Bool
    ) async {
        let deadline = Date().addingTimeInterval(timeout)
        while !(await condition()), Date() < deadline {
            await Task.yield()
        }
    }
}

// MARK: - Test doubles

@MainActor
private final class AutoUpdateHarness {
    let suiteName: String
    let defaults: UserDefaults
    let stagingRoot: URL
    let downloadsRoot: URL
    let stagingStore: UpdateStagingStore
    let service: AutoUpdateUpdateService
    let logger: AutoUpdateLogWriter
    let scheduler: AutoUpdateCheckSchedulerSpy
    let installer: AutoUpdateInstallerSpy
    let refreshScheduler: AutoUpdateRefreshScheduler
    let keychain: AutoUpdateKeychainFake
    let repository: KeyRepository
    let fetcher: ScriptedUsageFetcher
    let notificationSender: NotificationSenderFake

    init(autoUpdateEnabled: Bool?) throws {
        suiteName = "AutoUpdateTests.\(UUID().uuidString)"
        defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        if let autoUpdateEnabled {
            defaults.set(autoUpdateEnabled, forKey: AutoUpdatePreference.defaultsKey)
        }

        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("auto-update-tests-\(UUID().uuidString)", isDirectory: true)
        stagingRoot = root.appendingPathComponent("Staging", isDirectory: true)
        downloadsRoot = root.appendingPathComponent("Downloads", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: downloadsRoot, withIntermediateDirectories: true)

        stagingStore = UpdateStagingStore(directoryURL: stagingRoot)
        service = AutoUpdateUpdateService(tempDirectory: downloadsRoot)
        logger = AutoUpdateLogWriter()
        scheduler = AutoUpdateCheckSchedulerSpy()
        installer = AutoUpdateInstallerSpy()
        refreshScheduler = AutoUpdateRefreshScheduler()
        keychain = AutoUpdateKeychainFake()
        repository = KeyRepository(defaults: defaults, localStore: keychain)
        fetcher = ScriptedUsageFetcher(responses: [:])
        notificationSender = NotificationSenderFake()
    }

    func makeEnvironment(
        updateInstaller: (any UpdateInstalling)? = nil
    ) -> AppEnvironment {
        let settings = AppSettings(defaults: defaults)
        settings.notificationsEnabled = false
        let store = UsageStore(
            keyRepository: repository,
            localStore: keychain,
            apiClient: fetcher,
            cache: InMemoryUsageCache(),
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: notificationSender,
            defaults: defaults,
            refreshMinutes: settings.refreshMinutes,
            notificationsEnabled: settings.notificationsEnabled,
            usagePreferencesProvider: { id in
                settings.usagePreferences(for: id)
            },
            setUsagePreferencesHandler: { preferences, id in
                settings.setUsagePreferences(preferences, for: id)
            },
            metricCapabilitiesProvider: { _ in [] },
            providerRegistry: nil,
            now: { Date(timeIntervalSince1970: 10_000) }
        )
        return AppEnvironment(
            settings: settings,
            store: store,
            refreshScheduler: refreshScheduler,
            loginItemManager: AutoUpdateLoginItemManager(),
            keyRepository: repository,
            apiClient: fetcher,
            notificationSender: notificationSender,
            applicationNotificationCenter: NotificationCenter(),
            updateService: service,
            updateCheckScheduler: scheduler,
            notificationTaskYield: { await Task.yield() },
            logWriter: logger,
            updatePreferences: AppUpdatePreferences(defaults: defaults),
            stagingStore: stagingStore,
            updateInstaller: updateInstaller ?? installer
        )
    }

    func prestage(update: AppUpdate, payload: Data, token: String = "prestaged") async throws -> StagedUpdate {
        let tempURL = downloadsRoot.appendingPathComponent("prestage-\(UUID().uuidString).dmg")
        try payload.write(to: tempURL)
        let store = UpdateStagingStore(directoryURL: stagingRoot)
        return try await store.stage(downloadedURL: tempURL, update: update, token: token)
    }

    func cleanUp() {
        defaults.removePersistentDomain(forName: suiteName)
        let parent = stagingRoot.deletingLastPathComponent()
        try? FileManager.default.removeItem(at: parent)
    }
}

private actor AutoUpdateUpdateService: UpdateChecking {
    enum CheckStep: Sendable {
        case update(AppUpdate)
        case none
        case failure(UpdateServiceError)
        case cancelled
    }

    enum DownloadStep: Sendable {
        case data(Data, progress: [Double?] = [])
        case failure(UpdateServiceError, progress: [Double?] = [])
        case cancelled
        case suspended
    }

    private var checkSteps: [CheckStep] = []
    private var downloadSteps: [DownloadStep] = []
    private let tempDirectory: URL
    private(set) var checkCount = 0
    private(set) var downloadCount = 0
    private(set) var downloadCancellationCount = 0
    private(set) var downloadedVersions: [String] = []
    private var pendingDownload: (
        id: Int,
        version: String,
        continuation: CheckedContinuation<URL, Error>
    )?
    private var cancelledDownloadIndexes: Set<Int> = []
    private var downloadProgressCallbacks: [Int: @Sendable (Double?) async -> Void] = [:]

    init(tempDirectory: URL) {
        self.tempDirectory = tempDirectory
        try? FileManager.default.createDirectory(at: tempDirectory, withIntermediateDirectories: true)
    }

    func enqueueCheck(_ step: CheckStep) {
        checkSteps.append(step)
    }

    func enqueueDownload(_ step: DownloadStep) {
        downloadSteps.append(step)
    }

    func checkForUpdate() async throws -> AppUpdate? {
        checkCount += 1
        let step = checkSteps.isEmpty ? CheckStep.none : checkSteps.removeFirst()
        switch step {
        case let .update(update):
            return update
        case .none:
            return nil
        case let .failure(error):
            throw error
        case .cancelled:
            throw CancellationError()
        }
    }

    func fetchReleaseHistory() async throws -> [AppReleaseHistoryItem] {
        []
    }

    func download(
        _ update: AppUpdate,
        progress: @escaping @Sendable (Double?) async -> Void
    ) async throws -> URL {
        downloadCount += 1
        let index = downloadCount
        downloadedVersions.append(update.version)
        let step = downloadSteps.isEmpty
            ? DownloadStep.failure(.unavailable("未配置下载脚本"))
            : downloadSteps.removeFirst()
        switch step {
        case let .data(data, progressValues):
            for value in progressValues {
                await progress(value)
            }
            return try writeDownloadFile(data: data, index: index, version: update.version)
        case let .failure(error, progressValues):
            for value in progressValues {
                await progress(value)
            }
            throw error
        case .cancelled:
            downloadCancellationCount += 1
            throw CancellationError()
        case .suspended:
            return try await withTaskCancellationHandler {
                try await withCheckedThrowingContinuation { continuation in
                    downloadProgressCallbacks[index] = progress
                    if cancelledDownloadIndexes.contains(index) {
                        downloadCancellationCount += 1
                        continuation.resume(throwing: CancellationError())
                    } else {
                        pendingDownload = (index, update.version, continuation)
                    }
                }
            } onCancel: {
                Task { await self.cancelDownload(index: index) }
            }
        }
    }

    func waitUntilDownloadSuspended(index: Int = 1) async {
        while pendingDownload?.id != index {
            await Task.yield()
        }
    }

    func emitProgress(_ value: Double?, index: Int? = nil) async {
        let target = index ?? pendingDownload?.id ?? downloadCount
        guard let callback = downloadProgressCallbacks[target] else { return }
        await callback(value)
    }

    func completeDownload(data: Data, index: Int? = nil) throws {
        guard let pending = pendingDownload, index == nil || pending.id == index else {
            return
        }
        pendingDownload = nil
        let url = try writeDownloadFile(data: data, index: pending.id, version: pending.version)
        pending.continuation.resume(returning: url)
    }

    func failDownload(with error: Error, index: Int? = nil) {
        guard let pending = pendingDownload, index == nil || pending.id == index else {
            return
        }
        pendingDownload = nil
        pending.continuation.resume(throwing: error)
    }

    private func cancelDownload(index: Int) {
        cancelledDownloadIndexes.insert(index)
        guard let pending = pendingDownload, pending.id == index else {
            return
        }
        pendingDownload = nil
        downloadCancellationCount += 1
        pending.continuation.resume(throwing: CancellationError())
    }

    private func writeDownloadFile(data: Data, index: Int, version: String) throws -> URL {
        let url = tempDirectory.appendingPathComponent(
            "download-\(index)-\(version)-\(UUID().uuidString).dmg"
        )
        try data.write(to: url)
        return url
    }
}

private actor AutoUpdateInstallerSpy: UpdateInstalling {
    enum Outcome: Sendable {
        case success
        case updateServiceFailure(UpdateServiceError)
        case genericFailure
    }

    private var outcome: Outcome = .success
    private var calls: [(dmgURL: URL, update: AppUpdate, previousVersion: String?)] = []

    func setOutcome(_ outcome: Outcome) {
        self.outcome = outcome
    }

    func count() -> Int {
        calls.count
    }

    func allCalls() -> [(dmgURL: URL, update: AppUpdate, previousVersion: String?)] {
        calls
    }

    func install(
        dmgURL: URL,
        update: AppUpdate,
        previousVersion: String?,
        logWriter: any AppLogWriting
    ) async throws {
        calls.append((dmgURL, update, previousVersion))
        switch outcome {
        case .success:
            return
        case let .updateServiceFailure(error):
            throw error
        case .genericFailure:
            throw NSError(domain: "AutoUpdateTests", code: 42)
        }
    }
}

private final class AutoUpdateInstallPipelineStub: UpdateInstalling, @unchecked Sendable {
    struct Call {
        let dmgURL: URL
        let version: String
        let previousVersion: String?
    }

    let defaults: UserDefaults
    let destination: URL
    let launchRecorder: AutoUpdateLaunchRecorder
    private let lock = NSLock()
    private var recordedCalls: [Call] = []

    init(
        defaults: UserDefaults,
        destination: URL,
        launchRecorder: AutoUpdateLaunchRecorder
    ) {
        self.defaults = defaults
        self.destination = destination
        self.launchRecorder = launchRecorder
    }

    var calls: [Call] {
        lock.withLock { recordedCalls }
    }

    func install(
        dmgURL: URL,
        update: AppUpdate,
        previousVersion: String?,
        logWriter: any AppLogWriting
    ) async throws {
        lock.withLock {
            recordedCalls.append(
                Call(dmgURL: dmgURL, version: update.version, previousVersion: previousVersion)
            )
        }
        let destination = destination
        let launchRecorder = launchRecorder
        try await UpdateInstaller.install(
            dmgURL: dmgURL,
            appName: "MyToken",
            update: update,
            previousVersion: previousVersion,
            logWriter: logWriter,
            defaults: defaults,
            install: { _, _ in destination },
            launch: { destination, update, _ in
                launchRecorder.record(destination: destination, version: update.version)
            }
        )
    }
}

private final class AutoUpdateLaunchRecorder: @unchecked Sendable {
    struct Entry {
        let destination: URL
        let version: String
    }

    private let lock = NSLock()
    private var recorded: [Entry] = []

    func record(destination: URL, version: String) {
        lock.withLock {
            recorded.append(Entry(destination: destination, version: version))
        }
    }

    var entries: [Entry] {
        lock.withLock { recorded }
    }
}

private actor AutoUpdateLogWriter: AppLogWriting {
    struct Event: Sendable {
        let level: AppLogLevel
        let event: String
        let details: String?
    }

    private(set) var events: [Event] = []

    func log(level: AppLogLevel, event: String, details: String?) async {
        events.append(Event(level: level, event: event, details: details))
    }

    func recentText(maxCharacters: Int) async -> String {
        ""
    }

    func events(named name: String) -> [Event] {
        events.filter { $0.event == name }
    }
}

@MainActor
private final class AutoUpdateCheckSchedulerSpy: UpdateCheckScheduling {
    private(set) var startCount = 0
    private(set) var stopCount = 0
    private var tick: (@Sendable () -> Void)?

    func start(onTick: @escaping @Sendable () -> Void) {
        startCount += 1
        tick = onTick
    }

    func stop() {
        stopCount += 1
        tick = nil
    }

    func fireTick() {
        tick?()
    }
}

@MainActor
private final class AutoUpdateRefreshScheduler: RefreshScheduling {
    func start(minutes: Int, onTick: @escaping @Sendable () -> Void) {}
    func reschedule(minutes: Int) {}
    func stop() {}
}

private struct AutoUpdateLoginItemManager: LoginItemManaging {
    var isEnabled: Bool { false }
    func setEnabled(_ enabled: Bool) throws {}
}

private final class AutoUpdateKeychainFake: CredentialStoring, @unchecked Sendable {
    private let lock = NSLock()
    private var secrets: [UUID: String] = [:]

    func save(_ secret: String, for id: UUID) throws {
        lock.withLock { secrets[id] = secret }
    }

    func read(for id: UUID) throws -> String? {
        lock.withLock { secrets[id] }
    }

    func delete(for id: UUID) throws {
        _ = lock.withLock { secrets.removeValue(forKey: id) }
    }
}
