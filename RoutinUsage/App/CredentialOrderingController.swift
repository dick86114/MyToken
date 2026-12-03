import Foundation
import Observation

struct CredentialAddOutcome: Sendable, Equatable {
    let saveResult: KeyEditorSaveResult
    let addedCredentialID: UUID?
}

enum CredentialDeletionOutcome: Sendable, Equatable {
    case deleted
    case cacheCleanupFailed
}

@MainActor
final class CredentialOrderingController {
    private let settings: AppSettings
    private let addCredential: @MainActor (ValidatedCredentialInput) async throws -> CredentialAddOutcome
    private let setKeyEnabled: @MainActor (UUID, Bool) throws -> Void
    private let deleteCredential: @MainActor (UUID) throws -> Void

    init(
        settings: AppSettings,
        addCredential: @escaping @MainActor (ValidatedCredentialInput) async throws -> CredentialAddOutcome,
        setKeyEnabled: @escaping @MainActor (UUID, Bool) throws -> Void,
        delete: @escaping @MainActor (UUID) throws -> Void
    ) {
        self.settings = settings
        self.addCredential = addCredential
        self.setKeyEnabled = setKeyEnabled
        self.deleteCredential = delete
    }

    func addValidatedCredential(
        _ input: ValidatedCredentialInput
    ) async throws -> KeyEditorSaveResult {
        let previousIDs = Set(settings.displayOrder.popoverCredentialIDs)
        let outcome = try await addCredential(input)
        if let addedID = outcome.addedCredentialID,
           !previousIDs.contains(addedID) {
            settings.appendCredential(addedID)
            if settings.displayOrder.menuBarCredentialIDs.count < CredentialDisplayOrder.maximumMenuBarCount {
                settings.displayOrder = settings.displayOrder.addingToMenuBar(
                    addedID,
                    toIndex: settings.displayOrder.menuBarCredentialIDs.count
                )
            }
        }
        return outcome.saveResult
    }

    func setEnabled(_ id: UUID, enabled: Bool) throws {
        try setKeyEnabled(id, enabled)
        if enabled {
            // 启用状态不是排序键：凭证在停用期间保留原位置，重新启用时不应移动。
            // 仅为旧版本中已被移出排序列表的凭证补回一项，避免它只能落到末尾。
            if !settings.displayOrder.popoverCredentialIDs.contains(id) {
                settings.appendCredential(id)
            }
        } else {
            // 停用会释放菜单栏名额，但保留弹窗/凭证管理列表中的稳定位置。
            settings.displayOrder = settings.displayOrder.removingFromMenuBar(id)
        }
    }

    func delete(_ id: UUID) throws -> CredentialDeletionOutcome {
        do {
            try deleteCredential(id)
        } catch UsageStoreError.cacheCleanupFailed {
            settings.removeCredential(id)
            return .cacheCleanupFailed
        }
        settings.removeCredential(id)
        return .deleted
    }

    func moving(
        _ sequence: CredentialDisplaySequence,
        id: UUID,
        toIndex: Int
    ) {
        settings.displayOrder = settings.displayOrder.moving(
            sequence,
            id: id,
            toIndex: toIndex
        )
    }

    func addingToMenuBar(_ id: UUID, toIndex: Int) {
        settings.displayOrder = settings.displayOrder.addingToMenuBar(
            id,
            toIndex: toIndex
        )
    }

    func removingFromMenuBar(_ id: UUID) {
        settings.displayOrder = settings.displayOrder.removingFromMenuBar(id)
    }
}
