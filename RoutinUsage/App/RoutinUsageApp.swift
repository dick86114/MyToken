import AppKit
import SwiftUI

@MainActor
final class RoutinUsageAppDelegate: NSObject, NSApplicationDelegate {
    static var didFinishLaunchingHandler: (() -> Void)?
    static var openURLsHandler: (([URL]) -> Void)?
    static let statusItemPositionCacheKey = "NSStatusItem Preferred Position Item-0"

    func applicationDidFinishLaunching(_ notification: Notification) {
        NSApp.setActivationPolicy(.accessory)
        // 旧版本曾保存状态项位置；移除旧缓存，避免升级后状态项落到不可见位置。
        UserDefaults.standard.removeObject(forKey: Self.statusItemPositionCacheKey)
        UserDefaults.standard.removeObject(forKey: "NSStatusItem VisibleCC MyRoutinStatusBar")
        UserDefaults.standard.removeObject(forKey: "NSStatusItem VisibleCC ai.routin.myroutin")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
            guard !RoutinUsageApp.isRunningUnitTests else {
                return
            }
            Self.didFinishLaunchingHandler?()
            SettingsWindowActivationPolicy.refresh()
        }
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        return false
    }

    func application(_ application: NSApplication, open urls: [URL]) {
        Self.openURLsHandler?(urls)
    }

}

@main
@MainActor
struct RoutinUsageApp: App {
    @MainActor private static var retainedStatusBarController: StatusBarController?
    nonisolated static let applicationName = "MyToken"
    nonisolated static let websiteURL = URL(string: "https://mytoken.idickies.cc")!
    nonisolated static let githubURL = URL(string: "https://github.com/dick86114/MyToken")!
    nonisolated static let releasesURL = URL(string: "https://github.com/dick86114/MyToken/releases")!

    nonisolated static var currentVersion: String {
        AppRuntimeInfo.bundleVersion(fallback: "—")
    }

    @NSApplicationDelegateAdaptor(RoutinUsageAppDelegate.self) private var appDelegate
    @State private var environment: AppEnvironment
    @State private var statusBarController: StatusBarController?

    static var isRunningUnitTests: Bool {
        ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
    }

    init() {
        let environment = AppEnvironment.live()
        _environment = State(initialValue: environment)
        _statusBarController = State(initialValue: nil)
        RoutinUsageAppDelegate.openURLsHandler = { urls in
            Task { @MainActor in
                urls.forEach { _ = environment.openCredentialDeepLink($0) }
            }
        }

        guard !Self.isRunningUnitTests else {
            return
        }
        RoutinUsageAppDelegate.didFinishLaunchingHandler = { [environment] in
            DispatchQueue.main.async {
                Self.installStatusBarController(environment: environment)
            }
        }
    }

    @MainActor
    private static func installStatusBarController(environment: AppEnvironment) {
        let controller = StatusBarController(environment: environment)
        retainedStatusBarController = controller
        controller.start()
        environment.presentPendingNotificationPresentationIfNeeded()
    }

    var body: some Scene {
        // 系统给空 Settings scene 注册的 ⌘, 会弹出无内容的空白窗口；
        // 替换默认「设置…」菜单项，改为打开真正的设置窗口。
        Settings { }
            .commands {
                CommandGroup(replacing: .appSettings) {
                    Button("设置…") {
                        StatusBarController.shared?.presentSettings()
                    }
                    .keyboardShortcut(",")
                }
            }
    }
}
