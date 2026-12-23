import Foundation
import XCTest
@testable import RoutinUsage

final class UpdateInstallationWorkerTests: XCTestCase {
    private enum TestError: Error {
        case moveFailed
    }

    private final class FakeUpdateCommandRunner: UpdateCommandRunning, @unchecked Sendable {
        var failDitto = false
        private let lock = NSLock()
        private var recordedCalls: [(path: String, arguments: [String])] = []

        var calls: [(path: String, arguments: [String])] {
            lock.withLock { recordedCalls }
        }

        func run(_ path: String, _ arguments: [String]) -> Int32 {
            lock.withLock { recordedCalls.append((path, arguments)) }
            if path.hasSuffix("hdiutil") {
                if arguments.first == "attach",
                   let mountIndex = arguments.firstIndex(of: "-mountpoint"),
                   mountIndex + 1 < arguments.count {
                    let mountURL = URL(fileURLWithPath: arguments[mountIndex + 1])
                    let contents = mountURL.appendingPathComponent("MyToken.app/Contents", isDirectory: true)
                    try? FileManager.default.createDirectory(at: contents, withIntermediateDirectories: true)
                    FileManager.default.createFile(
                        atPath: contents.appendingPathComponent("Info.plist").path,
                        contents: Data("new-plist".utf8)
                    )
                    FileManager.default.createFile(
                        atPath: contents.appendingPathComponent("new-marker.txt").path,
                        contents: Data("new-version".utf8)
                    )
                }
                return 0
            }
            if path.hasSuffix("ditto") {
                if failDitto { return 1 }
                guard arguments.count >= 2 else { return 1 }
                let source = URL(fileURLWithPath: arguments[0])
                let destination = URL(fileURLWithPath: arguments[1])
                try? FileManager.default.removeItem(at: destination)
                do {
                    try FileManager.default.copyItem(at: source, to: destination)
                    return 0
                } catch {
                    return 1
                }
            }
            return 0
        }
    }

    private struct Context {
        let root: URL
        let applications: URL
        let temporary: URL
        let dmg: URL

        init() throws {
            root = FileManager.default.temporaryDirectory
                .appendingPathComponent("update-installer-tests-\(UUID().uuidString)", isDirectory: true)
            applications = root.appendingPathComponent("Applications", isDirectory: true)
            temporary = root.appendingPathComponent("tmp", isDirectory: true)
            dmg = root.appendingPathComponent("MyToken.dmg")
            try FileManager.default.createDirectory(at: applications, withIntermediateDirectories: true)
            try FileManager.default.createDirectory(at: temporary, withIntermediateDirectories: true)
            FileManager.default.createFile(atPath: dmg.path, contents: Data(repeating: 1, count: 1024))
        }

        func cleanUp() {
            try? FileManager.default.removeItem(at: root)
        }

        func existingApplication(marker: String) throws {
            let contents = applications.appendingPathComponent("MyToken.app/Contents", isDirectory: true)
            try FileManager.default.createDirectory(at: contents, withIntermediateDirectories: true)
            FileManager.default.createFile(
                atPath: contents.appendingPathComponent("Info.plist").path,
                contents: Data("old-plist".utf8)
            )
            FileManager.default.createFile(
                atPath: contents.appendingPathComponent(marker).path,
                contents: Data("old".utf8)
            )
        }

        func markerExists(_ marker: String) -> Bool {
            FileManager.default.fileExists(
                atPath: applications
                    .appendingPathComponent("MyToken.app/Contents")
                    .appendingPathComponent(marker).path
            )
        }
    }

    func test后台安装先备份再替换并清理备份与挂载点() async throws {
        let context = try Context()
        defer { context.cleanUp() }
        try context.existingApplication(marker: "old-marker.txt")
        let runner = FakeUpdateCommandRunner()
        let worker = UpdateInstallationWorker(
            commandRunner: runner,
            destinationDirectory: context.applications,
            temporaryDirectory: context.temporary
        )

        let destination = try await worker.install(dmgURL: context.dmg, appName: "MyToken")

        XCTAssertEqual(destination.lastPathComponent, "MyToken.app")
        XCTAssertTrue(context.markerExists("new-marker.txt"))
        XCTAssertFalse(context.markerExists("old-marker.txt"))
        XCTAssertFalse(
            FileManager.default.fileExists(
                atPath: context.applications.appendingPathComponent("MyToken.app.bak").path
            )
        )
        let mountpointContents = try FileManager.default.contentsOfDirectory(
            atPath: context.temporary.path
        )
        XCTAssertEqual(mountpointContents, [])
        let calls = runner.calls
        XCTAssertTrue(calls.contains { $0.path.hasSuffix("hdiutil") && $0.arguments.first == "attach" })
        XCTAssertTrue(calls.contains { $0.path.hasSuffix("hdiutil") && $0.arguments.first == "detach" })
        XCTAssertTrue(calls.contains { $0.path.hasSuffix("ditto") })
    }

    func test替换失败时回滚到bak原应用() async throws {
        let context = try Context()
        defer { context.cleanUp() }
        try context.existingApplication(marker: "old-marker.txt")
        let runner = FakeUpdateCommandRunner()
        let worker = UpdateInstallationWorker(
            commandRunner: runner,
            destinationDirectory: context.applications,
            temporaryDirectory: context.temporary,
            moveItem: { source, destination in
                if source.lastPathComponent == ".MyToken-new.app",
                   destination.lastPathComponent == "MyToken.app" {
                    throw TestError.moveFailed
                }
                try FileManager.default.moveItem(at: source, to: destination)
            }
        )

        do {
            _ = try await worker.install(dmgURL: context.dmg, appName: "MyToken")
            XCTFail("替换失败应抛出安装错误")
        } catch let error as UpdateServiceError {
            guard case let .installFailed(message) = error else {
                return XCTFail("应抛出 installFailed，实际为 \(error)")
            }
            XCTAssertTrue(message.contains("已恢复原版本"))
        }

        XCTAssertTrue(context.markerExists("old-marker.txt"))
        XCTAssertFalse(context.markerExists("new-marker.txt"))
        XCTAssertFalse(
            FileManager.default.fileExists(
                atPath: context.applications.appendingPathComponent("MyToken.app.bak").path
            )
        )
        XCTAssertFalse(
            FileManager.default.fileExists(
                atPath: context.applications.appendingPathComponent(".MyToken-new.app").path
            )
        )
    }

    func test复制失败时保留原应用并清理临时目录() async throws {
        let context = try Context()
        defer { context.cleanUp() }
        try context.existingApplication(marker: "old-marker.txt")
        let runner = FakeUpdateCommandRunner()
        runner.failDitto = true
        let worker = UpdateInstallationWorker(
            commandRunner: runner,
            destinationDirectory: context.applications,
            temporaryDirectory: context.temporary
        )

        do {
            _ = try await worker.install(dmgURL: context.dmg, appName: "MyToken")
            XCTFail("复制失败应抛出安装错误")
        } catch let error as UpdateServiceError {
            guard case let .installFailed(message) = error else {
                return XCTFail("应抛出 installFailed，实际为 \(error)")
            }
            XCTAssertTrue(message.contains("复制新版本失败"))
        }

        XCTAssertTrue(context.markerExists("old-marker.txt"))
        XCTAssertFalse(
            FileManager.default.fileExists(
                atPath: context.applications.appendingPathComponent(".MyToken-new.app").path
            )
        )
        XCTAssertEqual(
            try FileManager.default.contentsOfDirectory(atPath: context.temporary.path),
            []
        )
    }

    func test无效更新包在挂载前被拒绝() async throws {
        let context = try Context()
        defer { context.cleanUp() }
        try FileManager.default.removeItem(at: context.dmg)
        let runner = FakeUpdateCommandRunner()
        let worker = UpdateInstallationWorker(
            commandRunner: runner,
            destinationDirectory: context.applications,
            temporaryDirectory: context.temporary
        )

        do {
            _ = try await worker.install(dmgURL: context.dmg, appName: "MyToken")
            XCTFail("缺失更新包应被拒绝")
        } catch let error as UpdateServiceError {
            guard case let .installFailed(message) = error else {
                return XCTFail("应抛出 installFailed，实际为 \(error)")
            }
            XCTAssertTrue(message.contains("更新包"))
        }
        XCTAssertTrue(runner.calls.isEmpty)
    }
}
