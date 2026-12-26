import Foundation
import Observation

/// 引导弹窗的展示上下文。
/// `isUpdateReadyToInstall` 仅表示「新版本已下载、待重启」提示条存在（提示条与引导弹窗可共存），
/// 不参与阻断；只有更新安装/重启进行中或更新详情弹窗正在展示时才让路。
struct UsageAnalyticsPromptContext: Equatable, Sendable {
    var isAnalyticsEnabled: Bool
    var isUpdateReadyToInstall: Bool = false
    var isInstallingUpdate: Bool = false
    var isUpdateDetailsPresented: Bool = false
}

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

    /// 仅在未开启匿名统计、从未弹过引导，且没有正在安装更新或展示更新详情弹窗时展示。
    /// 待重启更新提示条（`.readyToInstall`）不属于阻断条件，避免自动更新暂存后无限期抑制引导。
    func shouldPresent(in context: UsageAnalyticsPromptContext) -> Bool {
        guard !context.isAnalyticsEnabled, !hasBeenPrompted else {
            return false
        }
        // isUpdateReadyToInstall 不参与阻断：待重启提示条与引导弹窗可以共存。
        return !context.isInstallingUpdate && !context.isUpdateDetailsPresented
    }

    func shouldPresent(
        isAnalyticsEnabled: Bool,
        isInstallingUpdate: Bool = false,
        isUpdateDetailsPresented: Bool = false
    ) -> Bool {
        shouldPresent(in: UsageAnalyticsPromptContext(
            isAnalyticsEnabled: isAnalyticsEnabled,
            isInstallingUpdate: isInstallingUpdate,
            isUpdateDetailsPresented: isUpdateDetailsPresented
        ))
    }

    /// 弹窗展示时调用：立即持久化「已弹过」，避免用户未选择就关闭弹窗后再次弹出。
    func markPresented() {
        guard !hasBeenPrompted else { return }
        defaults.set(true, forKey: UsageAnalyticsPreference.promptShownKey)
        hasBeenPrompted = true
    }

    /// 满足引导条件时原子化落盘「已弹过」并返回 true；否则不修改任何持久化状态。
    @discardableResult
    func presentIfEligible(in context: UsageAnalyticsPromptContext) -> Bool {
        guard shouldPresent(in: context) else {
            return false
        }
        markPresented()
        return true
    }

    @discardableResult
    func presentIfEligible(
        isAnalyticsEnabled: Bool,
        isInstallingUpdate: Bool = false,
        isUpdateDetailsPresented: Bool = false
    ) -> Bool {
        presentIfEligible(in: UsageAnalyticsPromptContext(
            isAnalyticsEnabled: isAnalyticsEnabled,
            isInstallingUpdate: isInstallingUpdate,
            isUpdateDetailsPresented: isUpdateDetailsPresented
        ))
    }

    /// 记录用户的明确选择；同意与拒绝都视为已处理，以后不再弹窗。
    func recordDecision(_ decision: Decision) {
        defaults.set(true, forKey: UsageAnalyticsPreference.promptShownKey)
        defaults.set(decision.rawValue, forKey: UsageAnalyticsPreference.promptDecisionKey)
        self.decision = decision
        hasBeenPrompted = true
    }
}
