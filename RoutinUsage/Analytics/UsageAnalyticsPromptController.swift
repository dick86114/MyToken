import Foundation
import Observation

/// 匿名使用统计引导弹窗的本地状态机。
/// - 仅当匿名统计尚未开启且从未弹过时，才允许展示引导弹窗；
/// - 弹窗一经展示即持久化 `usageAnalyticsPromptShown`，关闭弹窗后也不会反复打扰；
/// - 用户选择（愿意 / 暂不开启 / 关闭）会持久化决策，之后无论重启还是升级都不再弹窗；
/// - 记录选择不会改动匿名统计开关本身，开启必须由用户在设置页手动完成。
@MainActor
@Observable
final class UsageAnalyticsPromptController {
    enum Decision: String, Equatable, Sendable {
        case accepted
        case declined
    }

    private(set) var hasBeenPrompted: Bool
    private(set) var decision: Decision?

    @ObservationIgnored private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        let storedDecision = defaults
            .string(forKey: UsageAnalyticsPreference.promptDecisionKey)
            .flatMap(Decision.init(rawValue:))
        decision = storedDecision
        hasBeenPrompted = defaults.bool(forKey: UsageAnalyticsPreference.promptShownKey)
            || storedDecision != nil
    }

    /// 仅在未开启匿名统计且从未弹过引导弹窗时展示。
    func shouldPresent(isAnalyticsEnabled: Bool) -> Bool {
        !isAnalyticsEnabled && !hasBeenPrompted
    }

    /// 弹窗展示时调用：立即持久化「已弹过」，避免用户未选择就关闭弹窗后再次弹出。
    func markPresented() {
        guard !hasBeenPrompted else { return }
        defaults.set(true, forKey: UsageAnalyticsPreference.promptShownKey)
        hasBeenPrompted = true
    }

    /// 记录用户的明确选择；同意与拒绝都视为已处理，以后不再弹窗。
    func recordDecision(_ decision: Decision) {
        defaults.set(true, forKey: UsageAnalyticsPreference.promptShownKey)
        defaults.set(decision.rawValue, forKey: UsageAnalyticsPreference.promptDecisionKey)
        self.decision = decision
        hasBeenPrompted = true
    }
}
