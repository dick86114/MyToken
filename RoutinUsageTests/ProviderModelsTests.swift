import XCTest
@testable import RoutinUsage

final class ProviderModelsTests: XCTestCase {
    func test添加凭证默认填入供应商后台地址() {
        XCTAssertEqual(
            CredentialWebsiteDefaults.suggestedURL(for: .routin),
            "https://routin.ai/dashboard"
        )
        XCTAssertEqual(
            CredentialWebsiteDefaults.suggestedURL(for: .deepseek),
            "https://platform.deepseek.com"
        )
        XCTAssertEqual(
            CredentialWebsiteDefaults.suggestedURL(for: .glm),
            "https://open.bigmodel.cn"
        )
        XCTAssertEqual(
            CredentialWebsiteDefaults.suggestedURL(for: .volcengine),
            "https://console.volcengine.com/ark"
        )
        XCTAssertEqual(
            CredentialWebsiteDefaults.suggestedURL(for: .commandCode),
            "https://commandcode.ai"
        )
        XCTAssertEqual(
            CredentialWebsiteDefaults.suggestedURL(for: .xiaomi),
            "https://platform.xiaomimimo.com"
        )
        XCTAssertEqual(
            CredentialWebsiteDefaults.suggestedURL(for: .opencode),
            "https://opencode.ai/console"
        )
        XCTAssertEqual(
            CredentialWebsiteDefaults.suggestedURL(for: .opendesign),
            "https://open-design.ai"
        )
    }

    func testNewAPI默认官网跟随自定义接口地址() {
        XCTAssertEqual(
            CredentialWebsiteDefaults.suggestedURL(
                for: .newAPI,
                customBaseURL: "  https://newapi.example.com  "
            ),
            "https://newapi.example.com"
        )
    }

    func test凭证官网链接自动补全协议并保存到元数据() throws {
        let result = try CredentialEditorValidation.validate(
            providerID: .glm,
            name: "GLM",
            apiKey: "key",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "",
            websiteURL: "example.com/console/"
        )

        XCTAssertEqual(result.metadata["websiteURL"], "https://example.com/console/")
    }

    func test无效官网链接被拒绝且空链接不保存元数据() throws {
        XCTAssertThrowsError(
            try CredentialEditorValidation.validate(
                providerID: .glm,
                name: "GLM",
                apiKey: "key",
                accessKeyID: "",
                secretAccessKey: "",
                region: "",
                balanceWarningThreshold: "",
                websiteURL: "ht tp://example.com"
            )
        ) { error in
            XCTAssertEqual(error as? UsageStoreError, .invalidURL)
        }

        let result = try CredentialEditorValidation.validate(
            providerID: .glm,
            name: "GLM",
            apiKey: "key",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "",
            websiteURL: " "
        )
        XCTAssertNil(result.metadata["websiteURL"])
    }

    func testGLM凭证不保存低余额预警值而DeepSeek保留() throws {
        let glm = try CredentialEditorValidation.validate(
            providerID: .glm,
            name: "GLM",
            apiKey: "key",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "12.5"
        )
        XCTAssertNil(glm.metadata["balanceWarningThreshold"])

        let deepSeek = try CredentialEditorValidation.validate(
            providerID: .deepseek,
            name: "DeepSeek",
            apiKey: "key",
            accessKeyID: "",
            secretAccessKey: "",
            region: "",
            balanceWarningThreshold: "12.5"
        )
        XCTAssertEqual(deepSeek.metadata["balanceWarningThreshold"], "12.5")
    }

    func test低余额预警能力仅覆盖余额型凭证() {
        XCTAssertTrue(
            CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .deepseek)
        )
        XCTAssertTrue(
            CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .newAPI)
        )
        XCTAssertTrue(
            CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .opendesign)
        )
        XCTAssertTrue(
            CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .xiaomi)
        )
        XCTAssertFalse(
            CredentialEditorValidation.supportsBalanceWarningThreshold(
                providerID: .xiaomi,
                xiaomiUsageKind: "plan"
            )
        )
        XCTAssertFalse(
            CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .glm)
        )
        XCTAssertFalse(
            CredentialEditorValidation.supportsBalanceWarningThreshold(providerID: .commandCode)
        )
    }

    func test每个供应商使用独立主题色() {
        let colors = ProviderID.allCases.map { ProviderTheme.accentColor(for: $0) }
        XCTAssertEqual(Set(colors).count, ProviderID.allCases.count)
    }

    /// 双方都沿用官方品牌色、允许比其余组合更接近的供应商对及其 sRGB 距离下限。
    /// MiniMax 官方色 #E2167E 与小米的 systemPink 实测相距 0.21–0.22（systemPink 随浅色 /
    /// 深色外观略有变化），两者都保留原色，靠 Logo 区分。
    private static let officialBrandColorPairs: [Set<ProviderID>: Double] = [
        [.xiaomi, .minimax]: 0.15
    ]

    func test供应商主题色保持可感知区分() {
        let colors = ProviderID.allCases.map { providerID in
            NSColor(ProviderTheme.accentColor(for: providerID))
                .usingColorSpace(.sRGB)!
        }

        for firstIndex in colors.indices {
            for secondIndex in colors.indices where firstIndex < secondIndex {
                let first = colors[firstIndex]
                let second = colors[secondIndex]
                let redDelta = first.redComponent - second.redComponent
                let greenDelta = first.greenComponent - second.greenComponent
                let blueDelta = first.blueComponent - second.blueComponent
                let distance = (redDelta * redDelta
                    + greenDelta * greenDelta
                    + blueDelta * blueDelta)
                    .squareRoot()
                let pair: Set<ProviderID> = [
                    ProviderID.allCases[firstIndex],
                    ProviderID.allCases[secondIndex]
                ]

                XCTAssertGreaterThan(
                    distance,
                    Self.officialBrandColorPairs[pair] ?? 0.25,
                    "\(ProviderID.allCases[firstIndex]) 和 \(ProviderID.allCases[secondIndex]) 主题色过于接近"
                )
            }
        }
    }

    func test首期供应商描述包含简称凭证类型和能力() {
        let descriptors = ProviderRegistry.builtInDescriptors

        XCTAssertEqual(
            descriptors.map(\.id),
            [.routin, .deepseek, .glm, .volcengine, .newAPI, .commandCode, .xiaomi, .opencode, .stepfun, .minimax, .opendesign, .grsai]
        )
        XCTAssertEqual(descriptors.first(where: { $0.id == .deepseek })?.shortCode, "DS")
        XCTAssertEqual(descriptors.first(where: { $0.id == .glm })?.shortCode, "GLM")
        XCTAssertEqual(descriptors.first(where: { $0.id == .volcengine })?.shortCode, "VOL")
        XCTAssertTrue(descriptors.first(where: { $0.id == .deepseek })?.capabilities.contains(.balance) == true)
        XCTAssertTrue(descriptors.first(where: { $0.id == .routin })?.capabilities.contains(.quotaWindow) == true)
        XCTAssertEqual(descriptors.first(where: { $0.id == .newAPI })?.shortCode, "NEW")
        XCTAssertTrue(descriptors.first(where: { $0.id == .newAPI })?.capabilities.contains(.balance) == true)
        XCTAssertEqual(descriptors.first(where: { $0.id == .commandCode })?.shortCode, "CMD")
        XCTAssertTrue(descriptors.first(where: { $0.id == .commandCode })?.capabilities.contains(.quotaWindow) == true)
        XCTAssertEqual(descriptors.first(where: { $0.id == .xiaomi })?.shortCode, "MIMO")
        XCTAssertTrue(descriptors.first(where: { $0.id == .xiaomi })?.capabilities.contains(.balance) == true)
        XCTAssertTrue(descriptors.first(where: { $0.id == .xiaomi })?.capabilities.contains(.quotaWindow) == true)
        XCTAssertEqual(descriptors.first(where: { $0.id == .opencode })?.shortCode, "OC")
        XCTAssertTrue(descriptors.first(where: { $0.id == .opencode })?.capabilities.contains(.quotaWindow) == true)
        XCTAssertTrue(descriptors.first(where: { $0.id == .opencode })?.capabilities.contains(.resetTime) == true)
        XCTAssertEqual(descriptors.first(where: { $0.id == .minimax })?.shortCode, "MM")
        XCTAssertTrue(descriptors.first(where: { $0.id == .minimax })?.capabilities.contains(.balance) == true)
        XCTAssertTrue(descriptors.first(where: { $0.id == .minimax })?.capabilities.contains(.quotaWindow) == true)
        XCTAssertEqual(descriptors.first(where: { $0.id == .opendesign })?.shortCode, "OD")
        XCTAssertTrue(descriptors.first(where: { $0.id == .opendesign })?.capabilities.contains(.balance) == true)
        XCTAssertTrue(descriptors.first(where: { $0.id == .opendesign })?.capabilities.contains(.quotaWindow) == true)
        XCTAssertTrue(descriptors.first(where: { $0.id == .opendesign })?.capabilities.contains(.resetTime) == true)
        XCTAssertEqual(descriptors.first(where: { $0.id == .grsai })?.shortCode, "GRS")
        XCTAssertEqual(descriptors.first(where: { $0.id == .grsai })?.displayName, "Grsai")
        XCTAssertTrue(descriptors.first(where: { $0.id == .grsai })?.capabilities.contains(.balance) == true)
        XCTAssertFalse(descriptors.first(where: { $0.id == .grsai })?.capabilities.contains(.quotaWindow) == true)
    }

    func test旧KeyConfiguration默认映射为Routin凭证() throws {
        let configuration = KeyConfiguration(
            id: UUID(uuidString: "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE")!,
            name: "主账号",
            keySuffix: "1234",
            sortOrder: 0
        )

        let data = try JSONEncoder().encode(configuration)
        let decoded = try JSONDecoder().decode(KeyConfiguration.self, from: data)

        XCTAssertEqual(decoded.providerID, .routin)
        XCTAssertEqual(decoded.credentialKind, .bearerAPIKey)
        XCTAssertEqual(decoded.metadata, [:])
    }

    func test凭证配置编码保留供应商和非秘密元数据() throws {
        let configuration = KeyConfiguration(
            id: UUID(),
            name: "火山账号",
            keySuffix: "ABCD",
            sortOrder: 1,
            providerID: .volcengine,
            credentialKind: .accessKeyPair,
            metadata: ["region": "cn-beijing", "planType": "coding"]
        )

        let decoded = try JSONDecoder().decode(
            KeyConfiguration.self,
            from: JSONEncoder().encode(configuration)
        )

        XCTAssertEqual(decoded.providerID, .volcengine)
        XCTAssertEqual(decoded.credentialKind, .accessKeyPair)
        XCTAssertEqual(decoded.metadata["region"], "cn-beijing")
        XCTAssertEqual(decoded.metadata["planType"], "coding")
    }
}
