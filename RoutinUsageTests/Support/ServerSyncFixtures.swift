import Foundation
@testable import RoutinUsage

enum ServerSyncFixtures {
    static func credential(
        id: UUID = UUID(),
        name: String,
        secret: String,
        sortOrder: Int,
        isEnabled: Bool = true,
        providerID: ProviderID = .deepseek,
        credentialKind: CredentialKind = .apiKey,
        metadata: [String: String] = [:]
    ) -> ConfigurationBackupCredential {
        ConfigurationBackupCredential(
            id: id,
            name: name,
            secret: secret,
            sortOrder: sortOrder,
            isEnabled: isEnabled,
            providerID: providerID,
            credentialKind: credentialKind,
            metadata: metadata
        )
    }

    static func configuration(
        id: UUID = UUID(),
        name: String,
        secret: String,
        sortOrder: Int,
        isEnabled: Bool = true,
        providerID: ProviderID = .deepseek,
        credentialKind: CredentialKind = .apiKey,
        metadata: [String: String] = [:]
    ) -> KeyConfiguration {
        KeyConfiguration(
            id: id,
            name: name,
            keySuffix: KeyCredentialPolicy.metadataSuffix(for: secret),
            sortOrder: sortOrder,
            isEnabled: isEnabled,
            providerID: providerID,
            credentialKind: credentialKind,
            metadata: metadata
        )
    }

    @MainActor
    static func backupData(
        credentials: [ConfigurationBackupCredential],
        schemaVersion: Int = ConfigurationBackupV1.schemaVersion
    ) throws -> Data {
        let suiteName = "ServerSyncFixtures.\(UUID().uuidString)"
        guard let defaults = UserDefaults(suiteName: suiteName) else {
            throw CocoaError(.fileNoSuchFile)
        }
        defaults.removePersistentDomain(forName: suiteName)
        defer { defaults.removePersistentDomain(forName: suiteName) }
        let backup = ConfigurationBackupV1(
            schemaVersion: schemaVersion,
            exportedAt: Date(timeIntervalSince1970: 1_700_000_000),
            settings: AppSettings(defaults: defaults).backupSettings,
            credentials: credentials
        )
        return try ConfigurationBackupService.data(for: backup)
    }

    static func httpResponse(
        url: URL,
        status: Int,
        headers: [String: String] = [:],
        body: Data = Data()
    ) -> (HTTPURLResponse, Data) {
        let response = HTTPURLResponse(
            url: url,
            statusCode: status,
            httpVersion: "HTTP/1.1",
            headerFields: headers
        )!
        return (response, body)
    }
}

final class ServerSyncRequestLog: @unchecked Sendable {
    private let lock = NSLock()
    private var storage: [URLRequest] = []

    func append(_ request: URLRequest) {
        lock.withLock { storage.append(request) }
    }

    var requests: [URLRequest] {
        lock.withLock { storage }
    }

    var paths: [String] {
        requests.map { $0.url?.path ?? "" }
    }

    func firstRequest(path: String) -> URLRequest? {
        requests.first { $0.url?.path == path }
    }
}
