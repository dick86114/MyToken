import Carbon
import Foundation

/// 使用 Carbon `RegisterEventHotKey` 注册系统级热键，应用不在前台时也能触发。
///
/// 热键回调由 Carbon 在主线程投递；调用方应只注册一个热键实例，
/// 并在配置变化时重新 `register` 或 `unregister`。
final class GlobalShortcutManager {
    private var hotKeyRef: EventHotKeyRef?
    private var eventHandlerRef: EventHandlerRef?
    private var action: (() -> Void)?

    /// `'MTKH'`：MyToken HotKey。
    private let hotKeyID = EventHotKeyID(signature: OSType(0x4D54_4B48), id: 1)

    var isRegistered: Bool {
        hotKeyRef != nil
    }

    /// 注册热键；返回是否成功（例如被其他应用占用时注册会失败）。
    @discardableResult
    func register(_ shortcut: GlobalShortcut, action: @escaping () -> Void) -> Bool {
        unregister()
        guard installEventHandlerIfNeeded() else {
            return false
        }
        self.action = action

        var reference: EventHotKeyRef?
        let status = RegisterEventHotKey(
            shortcut.keyCode,
            shortcut.carbonModifiers,
            hotKeyID,
            GetApplicationEventTarget(),
            0,
            &reference
        )
        guard status == noErr, let reference else {
            self.action = nil
            return false
        }
        hotKeyRef = reference
        return true
    }

    func unregister() {
        if let hotKeyRef {
            UnregisterEventHotKey(hotKeyRef)
        }
        hotKeyRef = nil
        action = nil
    }

    @discardableResult
    private func installEventHandlerIfNeeded() -> Bool {
        if eventHandlerRef != nil {
            return true
        }
        var eventType = EventTypeSpec(
            eventClass: OSType(kEventClassKeyboard),
            eventKind: UInt32(kEventHotKeyPressed)
        )
        let status = InstallEventHandler(
            GetApplicationEventTarget(),
            globalShortcutEventCallback,
            1,
            &eventType,
            Unmanaged.passUnretained(self).toOpaque(),
            &eventHandlerRef
        )
        if status != noErr {
            eventHandlerRef = nil
            return false
        }
        return true
    }

    fileprivate func handleEvent() {
        action?()
    }

    deinit {
        if let hotKeyRef {
            UnregisterEventHotKey(hotKeyRef)
        }
        if let eventHandlerRef {
            RemoveEventHandler(eventHandlerRef)
        }
    }
}

private func globalShortcutEventCallback(
    _ nextHandler: EventHandlerCallRef?,
    _ event: EventRef?,
    _ userData: UnsafeMutableRawPointer?
) -> OSStatus {
    guard let userData else { return OSStatus(eventNotHandledErr) }
    let manager = Unmanaged<GlobalShortcutManager>
        .fromOpaque(userData)
        .takeUnretainedValue()
    manager.handleEvent()
    return noErr
}
