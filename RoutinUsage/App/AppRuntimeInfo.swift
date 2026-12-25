import Foundation

/// 运行期环境信息：架构与 Bundle 版本号读取的统一入口。
enum AppRuntimeInfo {
    static var architecture: String {
        #if arch(arm64)
        return "arm64"
        #elseif arch(x86_64)
        return "x86_64"
        #else
        return "unknown"
        #endif
    }

    static func bundleVersion(fallback: String) -> String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? fallback
    }
}
