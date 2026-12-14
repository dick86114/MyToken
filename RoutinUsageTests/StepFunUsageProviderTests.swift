import XCTest
@testable import RoutinUsage

final class StepFunUsageProviderTests: XCTestCase {
    func test供应商描述符与能力() {
        let descriptor = ProviderRegistry.builtInDescriptors.first { $0.id == .stepfun }
        XCTAssertEqual(descriptor?.displayName, "阶跃星辰")
        XCTAssertEqual(descriptor?.shortCode, "STEP")
        XCTAssertEqual(descriptor?.credentialSchemas[.apiKey]?.first?.id, "secret")
        XCTAssertEqual(ProviderID.stepfun.defaultConsoleURL, "https://platform.stepfun.com")
        XCTAssertEqual(ProviderID.stepfun.logoAssetName, "ProviderStepFunLogo")
        XCTAssertNotNil(NSImage(named: "ProviderStepFunLogo"))
    }

    func test注册表包含阶跃并返回provider() {
        let provider = StepFunUsageProvider()
        XCTAssertEqual(provider.descriptor.id, .stepfun)
        let registry = ProviderRegistry(providers: [provider])
        XCTAssertNotNil(registry.provider(for: .stepfun))
    }
}
