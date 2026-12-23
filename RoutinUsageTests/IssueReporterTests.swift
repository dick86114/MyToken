import Foundation
import XCTest
@testable import RoutinUsage

final class IssueReporterTests: XCTestCase {
    func testIssueURL包含环境信息更新状态和脱敏日志() throws {
        let context = IssueReportContext(
            version: "2.1.0",
            operatingSystem: "macOS 15.6",
            architecture: "arm64",
            updateStatus: "检查更新失败",
            logs: "[error] update_failed: API 限流"
        )

        let url = try XCTUnwrap(IssueReporter.makeIssueURL(context: context))
        let components = try XCTUnwrap(URLComponents(url: url, resolvingAgainstBaseURL: false))
        let query = try XCTUnwrap(components.queryItems)
        let title = try XCTUnwrap(query.first(where: { $0.name == "title" })?.value)
        let body = try XCTUnwrap(query.first(where: { $0.name == "body" })?.value)

        XCTAssertEqual(components.path, "/dick86114/MyToken/issues/new")
        XCTAssertTrue(title.contains("MyToken"))
        XCTAssertTrue(body.contains("2.1.0"))
        XCTAssertTrue(body.contains("macOS 15.6"))
        XCTAssertTrue(body.contains("arm64"))
        XCTAssertTrue(body.contains("检查更新失败"))
        XCTAssertTrue(body.contains("API 限流"))
    }

    func testIssue日志正文限制长度() throws {
        let context = IssueReportContext(
            version: "2.1.0",
            operatingSystem: "macOS 15.6",
            architecture: "arm64",
            updateStatus: "检查更新失败",
            logs: String(repeating: "x", count: 20_000)
        )

        let url = try XCTUnwrap(IssueReporter.makeIssueURL(context: context))
        let components = try XCTUnwrap(URLComponents(url: url, resolvingAgainstBaseURL: false))
        let body = try XCTUnwrap(components.queryItems?.first(where: { $0.name == "body" })?.value)

        XCTAssertLessThanOrEqual(body.count, IssueReporter.maxBodyCharacters)
    }

    func testIssueURL对历史日志再做第二层脱敏() throws {
        let context = IssueReportContext(
            version: "2.1.0",
            operatingSystem: "macOS 15.6",
            architecture: "arm64",
            updateStatus: "空闲",
            logs: """
            [info] refresh plan-plan-secret-1234
            Authorization: Bearer bearer-secret-token
            Cookie: session=cookie-secret-value
            password=password-secret-value
            /Users/someone/Library/Logs/MyToken/app.log
            github token ghp_1234567890abcdef
            OpenDesign vela_ctrl_abcdef123456
            provider sk-abcdef12345678
            {"secretAccessKey":"volc-secret-access-key"}
            """
        )

        let url = try XCTUnwrap(IssueReporter.makeIssueURL(context: context))
        let components = try XCTUnwrap(URLComponents(url: url, resolvingAgainstBaseURL: false))
        let body = try XCTUnwrap(components.queryItems?.first(where: { $0.name == "body" })?.value)

        for sensitive in [
            "plan-plan-secret-1234",
            "bearer-secret-token",
            "cookie-secret-value",
            "password-secret-value",
            "/Users/someone",
            "ghp_1234567890abcdef",
            "vela_ctrl_abcdef123456",
            "sk-abcdef12345678",
            "volc-secret-access-key"
        ] {
            XCTAssertFalse(body.contains(sensitive), sensitive)
        }
        XCTAssertTrue(body.contains("<redacted>"))
    }

    func test打开失败不回写含日志URL到应用日志() throws {
        let environment = try TestSourceReader.read([
            "RoutinUsage", "App", "AppEnvironment.swift"
        ])
        XCTAssertTrue(environment.contains("event: \"issue_report_open_failed\", details: nil"))
        XCTAssertFalse(environment.contains("event: \"issue_report_open_failed\", details: url.absoluteString"))
    }
}
