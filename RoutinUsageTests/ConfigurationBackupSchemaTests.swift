import CoreFoundation
import Foundation
import XCTest
@testable import RoutinUsage

final class ConfigurationBackupSchemaTests: XCTestCase {
    private var fixtureBundle: Bundle { Bundle(for: ConfigurationBackupSchemaTests.self) }

    private func loadJSON(_ name: String, _ ext: String = "json") throws -> Any {
        let url = try XCTUnwrap(
            fixtureBundle.url(forResource: name, withExtension: ext),
            "缺少测试资源 \(name).\(ext)"
        )
        return try JSONSerialization.jsonObject(with: Data(contentsOf: url))
    }

    private func resourceURL(_ name: String, _ ext: String = "json") throws -> URL {
        try XCTUnwrap(
            fixtureBundle.url(forResource: name, withExtension: ext),
            "缺少测试资源 \(name).\(ext)"
        )
    }

    private func isJSONBool(_ value: Any) -> Bool {
        guard let number = value as? NSNumber else { return value is Bool }
        return CFGetTypeID(number) == CFBooleanGetTypeID()
    }

    private func isJSONNumber(_ value: Any) -> Bool {
        guard let number = value as? NSNumber else { return false }
        return CFGetTypeID(number) != CFBooleanGetTypeID()
    }

    private func jsonEqual(_ lhs: Any, _ rhs: Any) -> Bool {
        if let left = lhs as? String, let right = rhs as? String { return left == right }
        if isJSONBool(lhs) || isJSONBool(rhs) {
            if let left = lhs as? Bool, let right = rhs as? Bool { return left == right }
            return false
        }
        if isJSONNumber(lhs), isJSONNumber(rhs),
           let left = lhs as? NSNumber, let right = rhs as? NSNumber {
            return left.doubleValue == right.doubleValue
        }
        return false
    }

    private func matchesType(_ value: Any, _ type: String) -> Bool {
        switch type {
        case "object": return value is [String: Any]
        case "array": return value is [Any]
        case "integer":
            guard isJSONNumber(value), let number = value as? NSNumber else { return false }
            return number.doubleValue.rounded() == number.doubleValue
        case "number": return isJSONNumber(value)
        case "string": return value is String
        case "boolean": return isJSONBool(value)
        case "null": return value is NSNull
        default: return true
        }
    }

    private func resolveRef(_ ref: String, root: [String: Any]) -> Any? {
        guard ref.hasPrefix("#/") else { return nil }
        var current: Any = root
        for part in ref.dropFirst(2).split(separator: "/").map(String.init) {
            guard let object = current as? [String: Any], let next = object[part] else { return nil }
            current = next
        }
        return current
    }

    private func matchesPattern(_ pattern: String, _ value: String) -> Bool {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return true }
        return regex.firstMatch(in: value, range: NSRange(value.startIndex..., in: value)) != nil
    }

    private func validateNode(
        _ value: Any,
        schema: Any,
        root: [String: Any],
        path: String,
        errors: inout [String]
    ) {
        guard let node = schema as? [String: Any] else { return }
        if let ref = node["$ref"] as? String {
            if let resolved = resolveRef(ref, root: root) {
                validateNode(value, schema: resolved, root: root, path: path, errors: &errors)
            } else {
                errors.append("\(path): unresolved ref \(ref)")
            }
            return
        }
        if let alternatives = node["anyOf"] as? [Any] {
            let passed = alternatives.contains { candidate in
                var nested: [String] = []
                validateNode(value, schema: candidate, root: root, path: path, errors: &nested)
                return nested.isEmpty
            }
            if !passed { errors.append("\(path): does not match anyOf") }
            return
        }
        if let type = node["type"] as? String {
            if !matchesType(value, type) {
                errors.append("\(path): expected \(type)")
                return
            }
        } else if let types = node["type"] as? [String] {
            if !types.contains(where: { matchesType(value, $0) }) {
                errors.append("\(path): unexpected type")
                return
            }
        }
        if let constant = node["const"], !jsonEqual(constant, value) {
            errors.append("\(path): const mismatch")
        }
        if let enumValues = node["enum"] as? [Any],
           !enumValues.contains(where: { jsonEqual($0, value) }) {
            errors.append("\(path): enum mismatch for \(value)")
        }
        if let text = value as? String {
            if let minLength = node["minLength"] as? Int, text.count < minLength {
                errors.append("\(path): too short")
            }
            if let pattern = node["pattern"] as? String, !matchesPattern(pattern, text) {
                errors.append("\(path): pattern mismatch")
            }
            if let format = node["format"] as? String {
                switch format {
                case "uuid":
                    if !matchesPattern(
                        "^[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}$",
                        text
                    ) { errors.append("\(path): invalid uuid") }
                case "uri":
                    if !matchesPattern("^[a-z][a-z0-9+.-]*:\\S+$", text) {
                        errors.append("\(path): invalid uri")
                    }
                case "date-time":
                    if !matchesPattern(
                        "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})$",
                        text
                    ) { errors.append("\(path): invalid date-time") }
                default: break
                }
            }
        }
        if isJSONNumber(value), let number = value as? NSNumber {
            if let minimum = node["minimum"] as? NSNumber, number.doubleValue < minimum.doubleValue {
                errors.append("\(path): below minimum")
            }
            if let maximum = node["maximum"] as? NSNumber, number.doubleValue > maximum.doubleValue {
                errors.append("\(path): above maximum")
            }
        }
        if let array = value as? [Any] {
            if let maxItems = node["maxItems"] as? Int, array.count > maxItems {
                errors.append("\(path): too many items")
            }
            if let items = node["items"] {
                for (index, item) in array.enumerated() {
                    validateNode(item, schema: items, root: root, path: "\(path)[\(index)]", errors: &errors)
                }
            }
        }
        if let object = value as? [String: Any] {
            if let required = node["required"] as? [String] {
                for key in required where object[key] == nil {
                    errors.append("\(path): missing required \(key)")
                }
            }
            let properties = node["properties"] as? [String: Any] ?? [:]
            for (key, propertyValue) in object {
                if let propertySchema = properties[key] {
                    validateNode(
                        propertyValue,
                        schema: propertySchema,
                        root: root,
                        path: "\(path).\(key)",
                        errors: &errors
                    )
                } else if let additional = node["additionalProperties"] {
                    if let allowed = additional as? Bool {
                        if !allowed { errors.append("\(path): unexpected property \(key)") }
                    } else if additional is [String: Any] || additional is Bool {
                        validateNode(
                            propertyValue,
                            schema: additional,
                            root: root,
                            path: "\(path).\(key)",
                            errors: &errors
                        )
                    } else {
                        validateNode(
                            propertyValue,
                            schema: additional,
                            root: root,
                            path: "\(path).\(key)",
                            errors: &errors
                        )
                    }
                }
            }
        }
    }

    func test共享备份schema校验full与masked与metadata样本() throws {
        let schemaRoot = try XCTUnwrap(try loadJSON("configuration-backup-v1") as? [String: Any])
        var findings: [String] = []
        for name in ["full", "masked", "metadata"] {
            let sample = try loadJSON(name)
            var errors: [String] = []
            validateNode(sample, schema: schemaRoot, root: schemaRoot, path: name, errors: &errors)
            findings.append(contentsOf: errors)
        }
        XCTAssertTrue(findings.isEmpty, findings.joined(separator: "; "))

        let full = try ConfigurationBackupService.backup(
            from: try Data(contentsOf: resourceURL("full"))
        )
        XCTAssertEqual(full.schemaVersion, 1)
        XCTAssertEqual(full.credentials.count, 2)
        XCTAssertEqual(full.credentials.first?.credentialKind, .apiKey)
        XCTAssertEqual(full.credentials.last?.providerID, .routin)
        XCTAssertTrue(full.credentials.allSatisfy { !$0.secret.isEmpty })
        XCTAssertEqual(
            full.settings.credentialUsagePreferences["11111111-1111-4111-8111-111111111111"]?.menuBarMetricID,
            "weekly"
        )
        XCTAssertEqual(full.settings.usageCardDensity, .full)
        XCTAssertEqual(full.settings.globalShortcut?.keyLabel, "M")

        let metadata = try ConfigurationBackupService.backup(
            from: try Data(contentsOf: resourceURL("metadata"))
        )
        XCTAssertEqual(metadata.credentials.count, 9)
        XCTAssertEqual(metadata.settings.usageCardDensity, .minimal)
        let covered = Set(metadata.credentials.flatMap { $0.metadata.keys })
        XCTAssertEqual(
            covered,
            [
                "accessKeyID",
                "balanceWarningThreshold",
                "baseURL",
                "planType",
                "region",
                "usageKind",
                "userID",
                "websiteURL",
                "workspaceId",
            ]
        )
        XCTAssertEqual(
            metadata.credentials.first { $0.providerID == .volcengine }?.metadata["planType"],
            "agent"
        )

        let maskedData = try Data(contentsOf: resourceURL("masked"))
        XCTAssertThrowsError(try ConfigurationBackupService.backup(from: maskedData))
    }

    func test备份schema与能力矩阵及白名单对齐() throws {
        let schemaRoot = try XCTUnwrap(try loadJSON("configuration-backup-v1") as? [String: Any])
        let defs = try XCTUnwrap(schemaRoot["$defs"] as? [String: Any])
        let credential = try XCTUnwrap(defs["credential"] as? [String: Any])
        let properties = try XCTUnwrap(credential["properties"] as? [String: Any])
        let providerEnum = try XCTUnwrap(
            (properties["providerID"] as? [String: Any])?["enum"] as? [String]
        )
        let capabilities = try XCTUnwrap(try loadJSON("provider-capabilities") as? [String: Any])
        let providers = try XCTUnwrap(capabilities["providers"] as? [[String: Any]])
        let capabilityIDs = providers.compactMap { $0["providerId"] as? String }
        XCTAssertEqual(Set(providerEnum), Set(capabilityIDs))
        XCTAssertEqual(providerEnum.count, 12)

        let metadataSchema = try XCTUnwrap(properties["metadata"] as? [String: Any])
        XCTAssertEqual(metadataSchema["additionalProperties"] as? Bool, false)
        let metadataProperties = try XCTUnwrap(metadataSchema["properties"] as? [String: Any])
        XCTAssertEqual(
            Set(metadataProperties.keys),
            [
                "accessKeyID",
                "balanceWarningThreshold",
                "baseURL",
                "planType",
                "region",
                "usageKind",
                "userID",
                "websiteURL",
                "workspaceId",
            ]
        )
    }
}
