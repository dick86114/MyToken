import Foundation

enum ServerSyncMode: String, CaseIterable, Identifiable, Sendable {
    case merge
    case overwrite

    var id: String { rawValue }

    var title: String {
        switch self {
        case .merge:
            return "增量合并"
        case .overwrite:
            return "覆盖本地"
        }
    }

    var subtitle: String {
        switch self {
        case .merge:
            return "按凭证 ID 更新或新增，保留本地独有凭证"
        case .overwrite:
            return "以服务端凭证集合整体替换本地，删除本地独有凭证"
        }
    }
}

enum ServerSyncAction: Equatable, Sendable {
    case add
    case update
    case skipConflict(localName: String, localProviderID: ProviderID)
    case skipDuplicate(existingName: String)

    /// 该动作是否会对本地凭证产生写入。
    var appliesToLocalStore: Bool {
        switch self {
        case .add, .update:
            return true
        case .skipConflict, .skipDuplicate:
            return false
        }
    }

    var title: String {
        switch self {
        case .add:
            return "新增"
        case .update:
            return "更新"
        case .skipConflict:
            return "冲突跳过"
        case .skipDuplicate:
            return "重复跳过"
        }
    }
}

struct ServerSyncPlanItem: Equatable, Identifiable, Sendable {
    let serverCredential: ConfigurationBackupCredential
    let action: ServerSyncAction

    var id: UUID { serverCredential.id }
}

struct ServerSyncFinalCounts: Equatable, Sendable {
    let added: Int
    let updated: Int
    let skippedConflict: Int
    let skippedDuplicate: Int
    let localOnly: Int
    /// 覆盖模式下会被删除的本地独有凭证数量；增量合并恒为 0。
    let removed: Int
    /// 应用计划后本地凭证总数。
    let resultingTotal: Int
}

struct ServerSyncPlan: Equatable, Sendable {
    let mode: ServerSyncMode
    let items: [ServerSyncPlanItem]
    /// 本地有而服务端没有的凭证（增量合并保留，覆盖删除），保持本地顺序。
    let localOnly: [KeyConfiguration]
    /// 应用计划后的最终凭证 ID 顺序。
    let finalOrder: [UUID]
    let finalCounts: ServerSyncFinalCounts
}

struct ServerSyncApplyResult: Equatable, Sendable {
    let added: Int
    let updated: Int
    let skipped: Int
    let removed: Int

    var summaryText: String {
        "服务器同步完成：新增 \(added)，更新 \(updated)，跳过 \(skipped)，删除 \(removed)。"
    }
}

/// 纯规划层：只基于本地凭证、本地密钥读取闭包和服务端导出凭证计算同步计划，
/// 不读写持久化，也不把任何密钥拼接进计划描述文本。
enum ServerSyncPlanner {
    static func makePlan(
        local: [KeyConfiguration],
        serverCredentials: [ConfigurationBackupCredential],
        mode: ServerSyncMode,
        localSecretReader: (UUID) -> String? = { _ in nil }
    ) -> ServerSyncPlan {
        let localConfigurations = stableOrderedLocal(local)
        let orderedServer = stableOrderedServer(serverCredentials)

        var localByID: [UUID: KeyConfiguration] = [:]
        for configuration in localConfigurations where localByID[configuration.id] == nil {
            localByID[configuration.id] = configuration
        }
        let serverIDs = Set(orderedServer.map(\.id))
        let localOnly = localConfigurations.filter { !serverIDs.contains($0.id) }

        switch mode {
        case .merge:
            var items: [ServerSyncPlanItem] = []
            var addedIDs: [UUID] = []
            var addedCount = 0
            var updatedCount = 0
            var skippedConflictCount = 0
            var skippedDuplicateCount = 0

            for credential in orderedServer {
                let action: ServerSyncAction
                if let existing = localByID[credential.id] {
                    if existing.providerID == credential.providerID {
                        action = .update
                        updatedCount += 1
                    } else {
                        action = .skipConflict(
                            localName: existing.displayName,
                            localProviderID: existing.providerID
                        )
                        skippedConflictCount += 1
                    }
                } else if let duplicate = localConfigurations.first(where: { configuration in
                    configuration.id != credential.id
                        && configuration.providerID == credential.providerID
                        && secretsMatch(localSecretReader(configuration.id), credential.secret)
                }) {
                    action = .skipDuplicate(existingName: duplicate.displayName)
                    skippedDuplicateCount += 1
                } else {
                    action = .add
                    addedCount += 1
                    addedIDs.append(credential.id)
                }
                items.append(ServerSyncPlanItem(serverCredential: credential, action: action))
            }

            let finalOrder = localConfigurations.map(\.id) + addedIDs
            return ServerSyncPlan(
                mode: .merge,
                items: items,
                localOnly: localOnly,
                finalOrder: finalOrder,
                finalCounts: ServerSyncFinalCounts(
                    added: addedCount,
                    updated: updatedCount,
                    skippedConflict: skippedConflictCount,
                    skippedDuplicate: skippedDuplicateCount,
                    localOnly: localOnly.count,
                    removed: 0,
                    resultingTotal: finalOrder.count
                )
            )

        case .overwrite:
            let items = orderedServer.map { credential -> ServerSyncPlanItem in
                let action: ServerSyncAction = localByID[credential.id] == nil ? .add : .update
                return ServerSyncPlanItem(serverCredential: credential, action: action)
            }
            let finalOrder = orderedServer.map(\.id)
            let addedCount = items.count(where: { $0.action == .add })
            let updatedCount = items.count(where: { $0.action == .update })
            return ServerSyncPlan(
                mode: .overwrite,
                items: items,
                localOnly: localOnly,
                finalOrder: finalOrder,
                finalCounts: ServerSyncFinalCounts(
                    added: addedCount,
                    updated: updatedCount,
                    skippedConflict: 0,
                    skippedDuplicate: 0,
                    localOnly: localOnly.count,
                    removed: localOnly.count,
                    resultingTotal: finalOrder.count
                )
            )
        }
    }

    private static func stableOrderedLocal(_ local: [KeyConfiguration]) -> [KeyConfiguration] {
        local.enumerated()
            .sorted { lhs, rhs in
                if lhs.element.sortOrder != rhs.element.sortOrder {
                    return lhs.element.sortOrder < rhs.element.sortOrder
                }
                return lhs.offset < rhs.offset
            }
            .map(\.element)
    }

    private static func stableOrderedServer(
        _ credentials: [ConfigurationBackupCredential]
    ) -> [ConfigurationBackupCredential] {
        credentials.enumerated()
            .sorted { lhs, rhs in
                if lhs.element.sortOrder != rhs.element.sortOrder {
                    return lhs.element.sortOrder < rhs.element.sortOrder
                }
                return lhs.offset < rhs.offset
            }
            .map(\.element)
    }

    private static func secretsMatch(_ localSecret: String?, _ serverSecret: String) -> Bool {
        guard let localSecret, !localSecret.isEmpty, !serverSecret.isEmpty else {
            return false
        }
        return localSecret == serverSecret
    }
}

/// 同步完成后只维护本地展示顺序与菜单栏成员关系所需的凭证 ID 簿记：
/// 不读取、不套用服务端设置。保留本地已有凭证的相对展示顺序，
/// 将新增或历史缺失的凭证追加到末尾，并移除已不在本地凭证集合中的 ID；
/// 菜单栏成员保留仍然存在且已启用的旧成员，并仅对本次新增且启用的凭证
/// 按既有手动新增规则补位（最多 5 个）。
enum ServerSyncDisplayOrderReconciler {
    static func reconcile(
        current: CredentialDisplayOrder,
        plan: ServerSyncPlan,
        enabledIDs: Set<UUID>
    ) -> CredentialDisplayOrder {
        let finalOrder = plan.finalOrder
        let finalIDs = Set(finalOrder)

        let retainedPopoverIDs = current.popoverCredentialIDs.filter(finalIDs.contains)
        let retainedSet = Set(retainedPopoverIDs)
        let popoverIDs = retainedPopoverIDs + finalOrder.filter { !retainedSet.contains($0) }

        let addedEnabledIDs = Set(plan.items.compactMap { item -> UUID? in
            guard item.action == .add,
                  item.serverCredential.isEnabled,
                  enabledIDs.contains(item.serverCredential.id)
            else {
                return nil
            }
            return item.serverCredential.id
        })

        var menuBarIDs = current.menuBarCredentialIDs.filter {
            finalIDs.contains($0) && enabledIDs.contains($0)
        }
        for keyID in finalOrder where addedEnabledIDs.contains(keyID) {
            guard !menuBarIDs.contains(keyID),
                  menuBarIDs.count < CredentialDisplayOrder.maximumMenuBarCount
            else { continue }
            menuBarIDs.append(keyID)
        }

        return CredentialDisplayOrder(
            menuBarCredentialIDs: menuBarIDs,
            popoverCredentialIDs: popoverIDs
        )
    }
}
