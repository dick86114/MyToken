// Standalone Codable mirror of the macOS ConfigurationBackupV1 contract
// (RoutinUsage/Configuration/ConfigurationBackup.swift). It deliberately does
// not import the app target: every persisted field, enum raw value and
// optionality is re-declared here so a Docker full export can be decoded
// exactly as the macOS app would decode it.
//
// Usage: swift ConfigurationBackupCompat.swift <exported-full-backup.json>

import Darwin
import Foundation

enum ProviderID: String, Codable {
    case routin, deepseek, glm, volcengine, newAPI, commandCode, xiaomi, opencode
}

enum CredentialKind: String, Codable {
    case bearerAPIKey, apiKey, accessKeyPair
}

enum DisplayDimension: String, Codable {
    case fiveHour, weekly
}

enum UsageCardDensity: String, Codable {
    case compact, full
}

enum AppAppearance: String, Codable {
    case system, light, dark
}

enum AppThemeFamily: String, Codable {
    case standard = "default"
    case amber, obsidian, fjord, celadon, sand, iris
}

enum AppRingStyle: String, Codable {
    case focus, progress
}

enum AppDecoration: String, Codable {
    case none, paper, metal, glass, liquidGlass, crease
}

enum AppProgressStyle: String, Codable {
    case line, segment
}

enum MenuBarStyle: String, Codable {
    case percent, aliasLogoProgress, logoProgress, aliasVerticalBar, aliasPercent
}

enum UpdateChannel: String, Codable {
    case direct, cdn
}

enum MenuBarIndicatorStyle: String, Codable {
    case progressBar
    case stacked = "shortCodePercent"
}

struct AlertThresholds: Codable {
    var low: Int
    var high: Int
}

struct MenuBarColorComponents: Codable {
    var red: Double
    var green: Double
    var blue: Double
    var alpha: Double
}

struct MenuBarColorRules: Codable {
    var warningThreshold: Int
    var criticalThreshold: Int
    var normalColor: MenuBarColorComponents
    var warningColor: MenuBarColorComponents
    var criticalColor: MenuBarColorComponents
}

struct CredentialDisplayOrder: Codable {
    var menuBarCredentialIDs: [UUID]
    var popoverCredentialIDs: [UUID]
}

struct MetricAlertRule: Codable {}

struct CredentialUsagePreferences: Codable {
    var menuBarMetricID: String?
    var menuBarStyle: MenuBarIndicatorStyle
    var menuBarStyleAutoSwitchCompleted: Bool
    var notificationsEnabled: Bool
    var alertRules: [MetricAlertRule]
}

struct ConfigurationBackupSettings: Codable {
    var refreshMinutes: Int
    var displayDimension: DisplayDimension
    var usageCardDensity: UsageCardDensity
    var appearance: AppAppearance
    var appTheme: AppThemeFamily
    var ringStyle: AppRingStyle
    var headerDecoration: AppDecoration
    var progressStyle: AppProgressStyle
    var menuBarStyle: MenuBarStyle
    var notificationsEnabled: Bool
    var thresholds: AlertThresholds
    var menuBarColorRules: MenuBarColorRules
    var launchAtLogin: Bool
    var updateChannel: UpdateChannel
    var updateCDNBase: String
    var displayOrder: CredentialDisplayOrder
    var credentialUsagePreferences: [String: CredentialUsagePreferences]
}

struct ConfigurationBackupCredential: Codable {
    var id: UUID
    var name: String
    var secret: String
    var sortOrder: Int
    var isEnabled: Bool
    var providerID: ProviderID
    var credentialKind: CredentialKind
    var metadata: [String: String]
}

struct ConfigurationBackupV1: Codable {
    var schemaVersion: Int
    var exportedAt: Date
    var settings: ConfigurationBackupSettings
    var credentials: [ConfigurationBackupCredential]
}

let metadataAllowlist: Set<String> = [
    "accessKeyID",
    "balanceWarningThreshold",
    "baseURL",
    "region",
    "planType",
    "usageKind",
    "userID",
    "websiteURL",
]

func fail(_ message: String) -> Never {
    FileHandle.standardError.write(Data("FAIL: \(message)\n".utf8))
    exit(1)
}

func run() throws {
    guard CommandLine.arguments.count >= 2 else {
        fail("usage: swift ConfigurationBackupCompat.swift <backup.json>")
    }
    let url = URL(fileURLWithPath: CommandLine.arguments[1])
    let data = try Data(contentsOf: url)

    let decoder = JSONDecoder()
    decoder.dateDecodingStrategy = .iso8601
    let backup = try decoder.decode(ConfigurationBackupV1.self, from: data)

    guard backup.schemaVersion == 1 else { fail("schemaVersion = \(backup.schemaVersion)") }
    guard !backup.credentials.isEmpty else { fail("no credentials") }

    let ids = backup.credentials.map(\.id)
    guard Set(ids).count == ids.count else { fail("duplicate credential id") }
    let idSet = Set(ids)

    guard Set(backup.settings.displayOrder.menuBarCredentialIDs).isSubset(of: idSet) else {
        fail("displayOrder.menuBarCredentialIDs references an unknown credential")
    }
    guard Set(backup.settings.displayOrder.popoverCredentialIDs).isSubset(of: idSet) else {
        fail("displayOrder.popoverCredentialIDs references an unknown credential")
    }

    if let rawObject = try JSONSerialization.jsonObject(with: data) as? [String: Any],
       let rawCreds = rawObject["credentials"] as? [[String: Any]],
       let rawSettings = rawObject["settings"] as? [String: Any],
       let rawOrder = rawSettings["displayOrder"] as? [String: Any] {
        for rawCred in rawCreds {
            if let rawID = rawCred["id"] as? String {
                guard rawID == rawID.uppercased() else {
                    fail("credential id \(rawID) must be uppercase UUID to match Foundation UUID.uuidString")
                }
            }
        }
        for key in ["menuBarCredentialIDs", "popoverCredentialIDs"] {
            for rawID in rawOrder[key] as? [String] ?? [] {
                guard rawID == rawID.uppercased() else {
                    fail("displayOrder.\(key) id \(rawID) must be uppercase UUID")
                }
            }
        }
    }

    for key in backup.settings.credentialUsagePreferences.keys {
        guard key == key.uppercased() else {
            fail("credentialUsagePreferences key \(key) must be uppercase UUID")
        }
        guard let uuid = UUID(uuidString: key), idSet.contains(uuid) else {
            fail("credentialUsagePreferences key \(key) is not a known credential UUID")
        }
    }
    if !backup.settings.credentialUsagePreferences.isEmpty {
        let matched = backup.credentials.contains { backup.settings.credentialUsagePreferences[$0.id.uuidString] != nil }
        guard matched else {
            fail("direct lookup backup.settings.credentialUsagePreferences[cred.id.uuidString] returned nil")
        }
    }

    for credential in backup.credentials {
        guard !credential.name.isEmpty else { fail("empty credential name") }
        guard !credential.secret.isEmpty else { fail("masked/empty secret in full export: \(credential.id)") }
        let unknown = Set(credential.metadata.keys).subtracting(metadataAllowlist)
        guard unknown.isEmpty else { fail("metadata keys outside the allowlist: \(unknown)") }
    }

    let encoder = JSONEncoder()
    encoder.dateEncodingStrategy = .iso8601
    encoder.outputFormatting = [.sortedKeys]
    let reencoded = try encoder.encode(backup)
    let roundTrip = try decoder.decode(ConfigurationBackupV1.self, from: reencoded)
    guard roundTrip.credentials.count == backup.credentials.count else {
        fail("round-trip credential count changed")
    }

    let providers = Set(backup.credentials.map { $0.providerID.rawValue }).sorted()
    print(
        "PASS schema=1 credentials=\(backup.credentials.count) " +
        "theme=\(backup.settings.appTheme.rawValue) " +
        "appearance=\(backup.settings.appearance.rawValue) " +
        "density=\(backup.settings.usageCardDensity.rawValue) " +
        "providers=\(providers.joined(separator: ",")) " +
        "exportedAt=\(ISO8601DateFormatter().string(from: backup.exportedAt))"
    )
}

do {
    try run()
} catch {
    fail("decode error: \(error)")
}
