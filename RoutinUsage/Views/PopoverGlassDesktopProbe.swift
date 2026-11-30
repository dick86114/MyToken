import AppKit

/// 判断弹窗背后的最近一层是否仍是桌面壁纸。
/// 只把普通窗口层（layer 0）视为遮挡；菜单栏、Dock、状态项等浮动层不算。
enum PopoverGlassDesktopProbe {
    struct WindowInfo: Equatable {
        let windowNumber: Int
        let layer: Int
        let bounds: CGRect
        let alpha: Double
    }

    static func isDesktopVisible(
        behind contentFrame: CGRect,
        ignoringWindowNumber: Int? = nil
    ) -> Bool {
        guard let main = NSScreen.screens.first else { return false }
        let cgFrame = CGRect(
            x: contentFrame.minX,
            y: main.frame.maxY - contentFrame.maxY,
            width: contentFrame.width,
            height: contentFrame.height
        )
        return shouldUseWallpaper(
            windows: onScreenWindows(),
            contentFrame: cgFrame,
            ignoringWindowNumber: ignoringWindowNumber
        )
    }

    static func shouldUseWallpaper(
        windows: [WindowInfo],
        contentFrame: CGRect,
        ignoringWindowNumber: Int? = nil
    ) -> Bool {
        for window in windows {
            guard window.layer == 0,
                  window.alpha > 0.01,
                  window.bounds.width > 1,
                  window.bounds.height > 1,
                  window.windowNumber != ignoringWindowNumber,
                  window.bounds.intersects(contentFrame)
            else {
                continue
            }
            return false
        }
        return true
    }

    private static func onScreenWindows() -> [WindowInfo] {
        let options: CGWindowListOption = [.optionOnScreenOnly, .excludeDesktopElements]
        let list = CGWindowListCopyWindowInfo(options, kCGNullWindowID) as? [[String: Any]] ?? []
        return list.compactMap { window in
            guard let layer = window[kCGWindowLayer as String] as? Int,
                  let bounds = window[kCGWindowBounds as String] as? [String: Any],
                  let rect = CGRect(dictionaryRepresentation: bounds as CFDictionary)
            else {
                return nil
            }
            let number = window[kCGWindowNumber as String] as? Int ?? -1
            let alpha = window[kCGWindowAlpha as String] as? Double ?? 1
            return WindowInfo(
                windowNumber: number,
                layer: layer,
                bounds: rect,
                alpha: alpha
            )
        }
    }
}
