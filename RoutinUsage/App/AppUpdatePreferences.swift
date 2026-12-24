import Foundation
import Observation

/// 自动更新偏好的持久化定义：默认开启，关闭后恢复手动下载与安装流程。
enum AutoUpdatePreference {
    static let defaultsKey = "autoUpdateEnabled"
    static let defaultValue = true

    static func load(from defaults: UserDefaults) -> Bool {
        guard defaults.object(forKey: defaultsKey) != nil else {
            return defaultValue
        }
        return defaults.bool(forKey: defaultsKey)
    }
}

/// 设置页「自动更新」开关的本地状态与持久化。
@MainActor
@Observable
final class AppUpdatePreferences {
    private(set) var isEnabled: Bool
    @ObservationIgnored private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        self.isEnabled = AutoUpdatePreference.load(from: defaults)
    }

    func setEnabled(_ enabled: Bool) {
        isEnabled = enabled
        defaults.set(enabled, forKey: AutoUpdatePreference.defaultsKey)
    }
}
