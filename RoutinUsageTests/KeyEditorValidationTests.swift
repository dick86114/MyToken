import XCTest
@testable import RoutinUsage

@MainActor
final class KeyEditorValidationTests: XCTestCase {
    func test空名称返回中文错误() {
        XCTAssertThrowsError(try KeyEditorValidation.validate(name: " \n ", secret: "plan-valid-1234")) { error in
            XCTAssertEqual(error.localizedDescription, "请输入 Key 名称")
        }
    }

    func test空Key返回中文错误() {
        XCTAssertThrowsError(try KeyEditorValidation.validate(name: "主账号", secret: "")) { error in
            XCTAssertEqual(error.localizedDescription, "请输入 plan Key")
        }
    }

    func test非PlanKey返回中文错误() {
        XCTAssertThrowsError(try KeyEditorValidation.validate(name: "主账号", secret: "sk-invalid")) { error in
            XCTAssertEqual(error.localizedDescription, "Key 必须以 plan- 开头")
        }
    }

    func test显示名称匹配Plan秘密时返回中文错误() {
        XCTAssertThrowsError(
            try KeyEditorValidation.validate(
                name: "plan-sensitive-8F2A",
                secret: "plan-sensitive-8F2A"
            )
        ) { error in
            XCTAssertEqual(error.localizedDescription, "显示名称不能是 plan Key")
        }
    }

    func test短于四位的PlanKey内容返回中文错误() {
        XCTAssertThrowsError(
            try KeyEditorValidation.validate(name: "主账号", secret: "plan-abc")
        ) { error in
            XCTAssertEqual(error.localizedDescription, "plan Key 内容至少需要 4 位")
        }
    }

    func test低阈值不小于高阈值返回中文错误() {
        XCTAssertThrowsError(try KeyEditorValidation.validateThresholds(low: 95, high: 80)) { error in
            XCTAssertEqual(error.localizedDescription, "低阈值必须小于高阈值")
        }
    }

    func test合法输入只规范化名称并保持Key原值() throws {
        let input = try KeyEditorValidation.validate(
            name: "  主账号 \n",
            secret: "plan-AbC-8F2A "
        )

        XCTAssertEqual(input.name, "主账号")
        XCTAssertEqual(input.secret, "plan-AbC-8F2A ")
    }

    func test网络验证失败保留名称和Key以便重试() async {
        let model = KeyEditorModel(name: " 主账号 ", secret: "plan-sensitive-8F2A")

        await model.save { _, _ in
            throw UsageStoreError.network
        }

        XCTAssertEqual(model.name, " 主账号 ")
        XCTAssertEqual(model.secret, "plan-sensitive-8F2A")
        XCTAssertEqual(model.errorMessage, "网络连接失败，请检查网络后重试")
        XCTAssertFalse(model.isSaving)
    }

    func test服务端四零一响应显示Key无效() async {
        let model = KeyEditorModel(name: "主账号", secret: "plan-invalid-401")

        await model.save { _, _ in
            throw UsageStoreError.server(statusCode: 401)
        }

        XCTAssertEqual(model.errorMessage, "Key 无效")
    }

    func test取消正在验证的表单不会保存配置或本地Key() async throws {
        let suiteName = "ai.routin.usage-monitor.key-editor-tests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let secret = "plan-cancelled-8F2A"
        let localStore = LocalKeyStore(defaults: defaults)
        let repository = KeyRepository(defaults: defaults, localStore: localStore)
        let fetcher = ScriptedUsageFetcher(responses: [secret: .suspended])
        let store = UsageStore(
            keyRepository: repository,
            localStore: localStore,
            apiClient: fetcher,
            cache: InMemoryUsageCache(),
            alertEvaluator: AlertEvaluator(defaults: defaults),
            notificationSender: NotificationSenderFake(),
            defaults: defaults
        )
        let model = KeyEditorModel(name: "主账号", secret: secret)

        model.startSaving { name, secret in
            try await store.addValidatedKey(name: name, secret: secret)
            return .saved
        }
        await fetcher.waitUntilRequested(secret)

        model.cancelSaving()
        await fetcher.resume(secret, with: .success(nil))
        let didFinishCancellation = await waitUntil { !model.isSaving }

        XCTAssertTrue(didFinishCancellation)
        XCTAssertTrue(repository.list().isEmpty)
        let persistedValues = defaults.dictionaryRepresentation().values
        XCTAssertFalse(persistedValues.contains { ($0 as? String) == secret })
        XCTAssertNil(model.saveResult)
        XCTAssertNil(model.errorMessage)
    }

    func testKey列表只显示固定掩码和四位尾号() {
        XCTAssertEqual(KeyDisplayMask.masked(suffix: "8F2A"), "plan-••••8F2A")
    }

    func test不足四位的旧后缀在设置中完全遮掩() {
        let secret = "abc"

        let displayText = KeyDisplayMask.masked(suffix: secret)

        XCTAssertEqual(displayText, "plan-••••")
        XCTAssertFalse(displayText.contains(secret))
    }

    func test真实旧短Key后缀在设置中全部遮掩() {
        for legacySuffix in ["an-a", "n-ab", "-abc"] {
            let displayText = KeyDisplayMask.masked(suffix: legacySuffix)

            XCTAssertEqual(displayText, "plan-••••")
            XCTAssertFalse(displayText.contains(legacySuffix))
        }
    }

    func test密钥可见性按钮空值不可操作且有值默认闭眼() {
        XCTAssertFalse(CredentialVisibility.canToggle(secret: "  \n"))
        XCTAssertEqual(CredentialVisibility.iconName(isVisible: false), "eye.slash")
        XCTAssertEqual(CredentialVisibility.iconName(isVisible: true), "eye")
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

    private func waitUntil(_ condition: @MainActor () -> Bool) async -> Bool {
        for _ in 0..<1_000 {
            if condition() {
                return true
            }
            await Task.yield()
        }
        return condition()
    }
}
