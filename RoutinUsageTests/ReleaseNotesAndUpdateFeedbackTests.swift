import XCTest

final class ReleaseNotesAndUpdateFeedbackTests: XCTestCase {
    func test当前版本日志使用本地缓存并自动加载() throws {
        let environment = try TestSourceReader.read([
            "RoutinUsage", "App", "AppEnvironment.swift"
        ])
        let view = try TestSourceReader.read([
            "RoutinUsage", "Views", "Settings", "HelpUpdateView.swift"
        ])
        let cache = try TestSourceReader.read([
            "RoutinUsage", "Updates", "ReleaseHistoryCache.swift"
        ])

        XCTAssertTrue(environment.contains("releaseHistoryCache"))
        XCTAssertTrue(environment.contains("releaseHistoryCache?.load"))
        XCTAssertTrue(environment.contains("releaseHistoryCache?.save"))
        XCTAssertTrue(cache.contains("releaseHistoryCache.v2"))
        XCTAssertTrue(cache.contains("releaseHistoryCache.v1"))
        XCTAssertTrue(view.contains("loadReleaseHistoryIfNeeded()"))
        XCTAssertTrue(view.contains("case let .failed(message)"))
        XCTAssertTrue(view.contains("Button(\"重试\")"))
    }

    func test当前版本详情与更新说明只使用统一更新服务且不直接请求GitHub() throws {
        let environment = try TestSourceReader.read([
            "RoutinUsage", "App", "AppEnvironment.swift"
        ])
        let detailsStart = try XCTUnwrap(
            environment.range(of: "func presentCurrentVersionDetails() async")
        )
        let detailsEnd = try XCTUnwrap(
            environment.range(
                of: "/// 检测到新版本时发系统通知",
                range: detailsStart.lowerBound..<environment.endIndex
            )
        )
        let detailsBody = environment[detailsStart.lowerBound..<detailsEnd.lowerBound]

        XCTAssertTrue(detailsBody.contains("await loadReleaseHistoryIfNeeded()"))
        XCTAssertTrue(detailsBody.contains("case let .loaded(releases) = releaseHistoryState"))
        XCTAssertTrue(detailsBody.contains("notes: release?.notes ?? \"\""))
        XCTAssertTrue(detailsBody.contains("releaseURL: release?.releaseURL ?? RoutinUsageApp.releasesURL"))
        XCTAssertFalse(detailsBody.contains("GitHubUpdateService"))
        XCTAssertFalse(detailsBody.contains("fetchReleaseHistory"))

        let targets: [(String, [String])] = [
            ("HelpUpdateView.swift", ["RoutinUsage", "Views", "Settings", "HelpUpdateView.swift"]),
            ("UpdateNotesView.swift", ["RoutinUsage", "Views", "UpdateNotesView.swift"]),
            ("UpdateCompletionNoticeView.swift", ["RoutinUsage", "Views", "UpdateCompletionNoticeView.swift"])
        ]
        for (name, path) in targets {
            let source = try TestSourceReader.read(path)
            XCTAssertFalse(source.contains("URLSession"), name)
            XCTAssertFalse(source.contains("fetchReleaseHistory"), name)
            XCTAssertFalse(source.contains("GitHubUpdateService"), name)
        }
    }

    func test菜单栏版本号加载当前版本日志并打开应用内窗口() throws {
        let environment = try TestSourceReader.read([
            "RoutinUsage", "App", "AppEnvironment.swift"
        ])

        XCTAssertTrue(environment.contains("func presentCurrentVersionDetails"))
        XCTAssertTrue(environment.contains("loadReleaseHistoryIfNeeded()"))
        XCTAssertTrue(environment.contains("presentation: .currentVersion"))
        XCTAssertTrue(environment.contains("UpdateCompletionNoticeWindowController.shared.present"))
    }

    func test菜单栏检查更新失败显示可见提示() throws {
        let source = try TestSourceReader.read([
            "RoutinUsage", "Views", "UsagePopoverView.swift"
        ])
        let toolbarStart = try XCTUnwrap(source.range(of: "var toolbar: some View"))
        let toolbar = String(source[toolbarStart.lowerBound...])

        // 提示必须显示具体失败原因，而不是写死的通用文案。
        XCTAssertTrue(toolbar.contains("if case let .failed(message)"))
        XCTAssertTrue(toolbar.contains("Label(message, systemImage:"))
        XCTAssertTrue(toolbar.contains("CompactPopoverPalette.criticalColor"))
        XCTAssertFalse(toolbar.contains("检查更新失败，请稍后重试"))
    }
}
