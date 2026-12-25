import XCTest
@testable import RoutinUsage

@MainActor
final class CredentialEditorValidationTests: XCTestCase {
    func test密钥可见性按钮空值不可操作且有值默认闭眼() {
        XCTAssertFalse(CredentialVisibility.canToggle(secret: "  \n"))
        XCTAssertEqual(CredentialVisibility.iconName(isVisible: false), "eye.slash")
        XCTAssertEqual(CredentialVisibility.iconName(isVisible: true), "eye")
    }

    func testRoutin凭证校验保留plan类型与官网地址并拒绝非法输入() throws {
        let input = try CredentialEditorValidation.validate(
            providerID: .routin,
            name: " 主账号 ",
            apiKey: "plan-valid-1234",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "",
            planType: "coding",
            websiteURL: "https://example.com/dashboard"
        )
        XCTAssertEqual(input.providerID, .routin)
        XCTAssertEqual(input.credentialKind, .bearerAPIKey)
        XCTAssertEqual(input.name, "主账号")
        XCTAssertEqual(input.secret, "plan-valid-1234")
        XCTAssertEqual(input.metadata["planType"], "coding")
        XCTAssertEqual(input.metadata["websiteURL"], "https://example.com/dashboard")

        XCTAssertThrowsError(try CredentialEditorValidation.validate(
            providerID: .routin,
            name: "主账号",
            apiKey: "sk-invalid",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: ""
        )) { error in
            XCTAssertEqual(error as? UsageStoreError, .invalidSecret)
        }

        XCTAssertThrowsError(try CredentialEditorValidation.validate(
            providerID: .routin,
            name: "plan-valid-9999",
            apiKey: "plan-valid-9999",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: ""
        )) { error in
            XCTAssertEqual(error as? UsageStoreError, .invalidSecret)
        }

        XCTAssertThrowsError(try CredentialEditorValidation.validate(
            providerID: .routin,
            name: " \n ",
            apiKey: "plan-valid-1234",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: ""
        )) { error in
            XCTAssertEqual(error as? UsageStoreError, .invalidName)
        }
    }

    func test火山配置默认套餐类型为agent并保留coding选项() throws {
        let agent = try CredentialEditorValidation.validate(
            providerID: .volcengine,
            name: "火山方舟",
            apiKey: "",
            accessKeyID: "AKLT-example",
            secretAccessKey: "secret-example",
            region: "",
            balanceWarningThreshold: ""
        )
        XCTAssertEqual(agent.credentialKind, .accessKeyPair)
        XCTAssertEqual(agent.metadata["region"], "cn-beijing")
        XCTAssertEqual(agent.metadata["planType"], "agent")

        let coding = try CredentialEditorValidation.validate(
            providerID: .volcengine,
            name: "火山方舟 Coding",
            apiKey: "",
            accessKeyID: "AKLT-example",
            secretAccessKey: "secret-example",
            region: "cn-beijing",
            balanceWarningThreshold: "",
            planType: "coding"
        )
        XCTAssertEqual(coding.metadata["planType"], "coding")
    }

    func test阶跃按量凭证接受普通Key与余额阈值() throws {
        let input = try CredentialEditorValidation.validate(
            providerID: .stepfun,
            name: "阶跃",
            apiKey: "sk-test",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "20",
            xiaomiUsageKind: "api"
        )
        XCTAssertEqual(input.providerID, .stepfun)
        XCTAssertEqual(input.credentialKind, .apiKey)
        XCTAssertEqual(input.metadata["usageKind"], "api")
        XCTAssertEqual(input.metadata["balanceWarningThreshold"], "20")
    }

    func test阶跃Plan凭证不接受余额阈值且必须有Key() throws {
        let input = try CredentialEditorValidation.validate(
            providerID: .stepfun,
            name: "阶跃 Plan",
            apiKey: "sk-plan",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "20",
            xiaomiUsageKind: "plan"
        )
        XCTAssertEqual(input.metadata["usageKind"], "plan")
        XCTAssertNil(input.metadata["balanceWarningThreshold"])

        XCTAssertThrowsError(try CredentialEditorValidation.validate(
            providerID: .stepfun,
            name: "阶跃",
            apiKey: " ",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "",
            xiaomiUsageKind: "api"
        ))
    }

    func test阶跃余额阈值只在按量模式可用() {
        XCTAssertTrue(CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .stepfun, xiaomiUsageKind: "api"))
        XCTAssertFalse(CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .stepfun, xiaomiUsageKind: "plan"))
    }

    func testMiniMax套餐凭证保存订阅Key与模式且忽略余额阈值() throws {
        let input = try CredentialEditorValidation.validate(
            providerID: .minimax,
            name: "MiniMax",
            apiKey: "subscription-key",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "20",
            xiaomiUsageKind: "plan"
        )
        XCTAssertEqual(input.providerID, .minimax)
        XCTAssertEqual(input.credentialKind, .apiKey)
        XCTAssertEqual(input.metadata["usageKind"], "plan")
        XCTAssertNil(input.metadata["balanceWarningThreshold"])
    }

    func testMiniMax按量凭证保存AdminKey与余额阈值() throws {
        let input = try CredentialEditorValidation.validate(
            providerID: .minimax,
            name: "MiniMax",
            apiKey: "admin-key",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "20",
            xiaomiUsageKind: "api"
        )
        XCTAssertEqual(input.metadata["usageKind"], "api")
        XCTAssertEqual(input.metadata["balanceWarningThreshold"], "20")

        XCTAssertThrowsError(try CredentialEditorValidation.validate(
            providerID: .minimax,
            name: "MiniMax",
            apiKey: " ",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "",
            xiaomiUsageKind: "plan"
        ))
    }

    func testMiniMax余额阈值只在按量模式可用() {
        XCTAssertTrue(CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .minimax, xiaomiUsageKind: "api"))
        XCTAssertFalse(CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .minimax, xiaomiUsageKind: "plan"))
    }

    func testMiniMax编辑器按模式切换Key标签与提示() throws {
        let editor = try TestSourceReader.read([
            "RoutinUsage",
            "Views",
            "CredentialEditorView.swift"
        ])
        XCTAssertTrue(editor.contains(#"label: xiaomiUsageKind == "plan" ? "订阅 Key" : "Admin Key""#))
        XCTAssertTrue(editor.contains("M Plan 套餐"))
        XCTAssertTrue(editor.contains("按量余额"))
        XCTAssertTrue(editor.contains("Admin API 为 Beta"))
    }

    func testOpenDesign凭证接受velactrl控制键与可选工作区和余额阈值() throws {
        let input = try CredentialEditorValidation.validate(
            providerID: .opendesign,
            name: "OpenDesign",
            apiKey: "  vela_ctrl_abc123  ",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "5",
            workspaceId: "  ws-123  "
        )
        XCTAssertEqual(input.providerID, .opendesign)
        XCTAssertEqual(input.credentialKind, .apiKey)
        XCTAssertEqual(input.secret, "vela_ctrl_abc123")
        XCTAssertEqual(input.metadata["workspaceId"], "ws-123")
        XCTAssertEqual(input.metadata["balanceWarningThreshold"], "5")
        XCTAssertNil(input.metadata["usageKind"])

        let minimal = try CredentialEditorValidation.validate(
            providerID: .opendesign,
            name: "OpenDesign",
            apiKey: "vela_ctrl_abc123",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "",
            workspaceId: "   "
        )
        XCTAssertNil(minimal.metadata["workspaceId"])
        XCTAssertNil(minimal.metadata["balanceWarningThreshold"])
    }

    func testOpenDesign凭证拒绝非velactrl前缀空Key与非法阈值() {
        for (apiKey, threshold) in [
            ("", ""),
            ("sk-not-control-key", ""),
            ("vela_ctrl_abc", "not-a-number")
        ] {
            XCTAssertThrowsError(try CredentialEditorValidation.validate(
                providerID: .opendesign,
                name: "OpenDesign",
                apiKey: apiKey,
                accessKeyID: "",
                secretAccessKey: "",
                region: "",
                balanceWarningThreshold: threshold
            )) { error in
                XCTAssertEqual(error as? UsageStoreError, .invalidSecret)
            }
        }
    }

    func testOpenDesign余额阈值可用() {
        XCTAssertTrue(
            CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .opendesign)
        )
    }
}
