package transfer

import (
	"encoding/json"
	"math"
	"os"
	"path/filepath"
	"reflect"
	"regexp"
	"strings"
	"testing"
)

var (
	backupUUIDPattern     = regexp.MustCompile(`^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$`)
	backupURIPattern      = regexp.MustCompile(`(?i)^[a-z][a-z0-9+.-]*:\S+$`)
	backupDateTimePattern = regexp.MustCompile(`^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$`)
)

func matchesBackupType(value any, expected string) bool {
	switch expected {
	case "object":
		_, ok := value.(map[string]any)
		return ok
	case "array":
		_, ok := value.([]any)
		return ok
	case "integer":
		number, ok := value.(float64)
		return ok && math.Trunc(number) == number
	case "number":
		_, ok := value.(float64)
		return ok
	case "string":
		_, ok := value.(string)
		return ok
	case "boolean":
		_, ok := value.(bool)
		return ok
	case "null":
		return value == nil
	default:
		return true
	}
}

func resolveBackupRef(root map[string]any, ref string) any {
	current := any(root)
	for _, part := range strings.Split(strings.TrimPrefix(ref, "#/"), "/") {
		object, ok := current.(map[string]any)
		if !ok {
			return nil
		}
		current = object[part]
	}
	return current
}

func validateBackupNode(root map[string]any, schema any, value any, path string, errors *[]string) {
	node, ok := schema.(map[string]any)
	if !ok {
		return
	}
	if ref, ok := node["$ref"].(string); ok {
		validateBackupNode(root, resolveBackupRef(root, ref), value, path, errors)
		return
	}
	if alternatives, ok := node["anyOf"].([]any); ok {
		passed := false
		for _, candidate := range alternatives {
			nested := []string{}
			validateBackupNode(root, candidate, value, path, &nested)
			if len(nested) == 0 {
				passed = true
				break
			}
		}
		if !passed {
			*errors = append(*errors, path+": does not match anyOf")
		}
		return
	}
	if expected, ok := node["type"].(string); ok {
		if !matchesBackupType(value, expected) {
			*errors = append(*errors, path+": expected "+expected)
			return
		}
	} else if alternatives, ok := node["type"].([]any); ok {
		matched := false
		for _, candidate := range alternatives {
			if name, ok := candidate.(string); ok && matchesBackupType(value, name) {
				matched = true
				break
			}
		}
		if !matched {
			*errors = append(*errors, path+": unexpected type")
			return
		}
	}
	if constant, ok := node["const"]; ok && !reflect.DeepEqual(constant, value) {
		*errors = append(*errors, path+": const mismatch")
	}
	if enum, ok := node["enum"].([]any); ok {
		found := false
		for _, candidate := range enum {
			if reflect.DeepEqual(candidate, value) {
				found = true
				break
			}
		}
		if !found {
			*errors = append(*errors, path+": enum mismatch")
		}
	}
	if text, ok := value.(string); ok {
		if minimum, ok := node["minLength"].(float64); ok && float64(len(text)) < minimum {
			*errors = append(*errors, path+": too short")
		}
		if pattern, ok := node["pattern"].(string); ok {
			if compiled, err := regexp.Compile(pattern); err == nil && !compiled.MatchString(text) {
				*errors = append(*errors, path+": pattern mismatch")
			}
		}
		if format, ok := node["format"].(string); ok {
			switch format {
			case "uuid":
				if !backupUUIDPattern.MatchString(text) {
					*errors = append(*errors, path+": invalid uuid")
				}
			case "uri":
				if !backupURIPattern.MatchString(text) {
					*errors = append(*errors, path+": invalid uri")
				}
			case "date-time":
				if !backupDateTimePattern.MatchString(text) {
					*errors = append(*errors, path+": invalid date-time")
				}
			}
		}
	}
	if number, ok := value.(float64); ok {
		if minimum, ok := node["minimum"].(float64); ok && number < minimum {
			*errors = append(*errors, path+": below minimum")
		}
		if maximum, ok := node["maximum"].(float64); ok && number > maximum {
			*errors = append(*errors, path+": above maximum")
		}
	}
	if array, ok := value.([]any); ok {
		if maxItems, ok := node["maxItems"].(float64); ok && float64(len(array)) > maxItems {
			*errors = append(*errors, path+": too many items")
		}
		if items, ok := node["items"]; ok {
			for index, item := range array {
				validateBackupNode(root, items, item, path+"[]", errors)
				_ = index
			}
		}
	}
	if object, ok := value.(map[string]any); ok {
		if required, ok := node["required"].([]any); ok {
			for _, key := range required {
				name, _ := key.(string)
				if _, exists := object[name]; !exists {
					*errors = append(*errors, path+": missing required "+name)
				}
			}
		}
		properties, _ := node["properties"].(map[string]any)
		for key, propertyValue := range object {
			if propertySchema, exists := properties[key]; exists {
				validateBackupNode(root, propertySchema, propertyValue, path+"."+key, errors)
				continue
			}
			switch additional := node["additionalProperties"].(type) {
			case bool:
				if !additional {
					*errors = append(*errors, path+": unexpected property "+key)
				}
			case map[string]any:
				validateBackupNode(root, additional, propertyValue, path+"."+key, errors)
			}
		}
	}
}

func TestConfigurationBackupSchemaMatchesSamples(t *testing.T) {
	rootDir := filepath.Join("..", "..", "..", "..")
	schemaRaw, err := os.ReadFile(filepath.Join(rootDir, "shared", "backup-schema", "configuration-backup-v1.json"))
	if err != nil {
		t.Fatalf("read backup schema: %v", err)
	}
	var schemaDoc map[string]any
	if err := json.Unmarshal(schemaRaw, &schemaDoc); err != nil {
		t.Fatalf("decode backup schema: %v", err)
	}

	// Cross-contract checks with the transfer schema and model allowlist.
	transferRaw, err := os.ReadFile(filepath.Join(rootDir, "shared", "transfer-schema", "transfer-schema-v1.json"))
	if err != nil {
		t.Fatalf("read transfer schema: %v", err)
	}
	var transferDoc map[string]any
	if err := json.Unmarshal(transferRaw, &transferDoc); err != nil {
		t.Fatalf("decode transfer schema: %v", err)
	}
	credentialDef := schemaDoc["$defs"].(map[string]any)["credential"].(map[string]any)
	credentialProps := credentialDef["properties"].(map[string]any)
	transferProps := transferDoc["$defs"].(map[string]any)["credential"].(map[string]any)["properties"].(map[string]any)
	if !reflect.DeepEqual(
		credentialProps["providerID"].(map[string]any)["enum"],
		transferProps["providerId"].(map[string]any)["enum"],
	) {
		t.Fatal("backup schema providerID enum drifted from transfer schema")
	}
	if !reflect.DeepEqual(
		credentialProps["credentialKind"].(map[string]any)["enum"],
		transferProps["credentialKind"].(map[string]any)["enum"],
	) {
		t.Fatal("backup schema credentialKind enum drifted from transfer schema")
	}
	backupMetadata := credentialProps["metadata"].(map[string]any)
	backupMetadataKeys := make(map[string]bool)
	for key := range backupMetadata["properties"].(map[string]any) {
		backupMetadataKeys[key] = true
	}
	if len(backupMetadataKeys) != len(MetadataAllowlist) {
		t.Fatalf("backup metadata keys = %d, allowlist = %d", len(backupMetadataKeys), len(MetadataAllowlist))
	}
	for _, key := range MetadataAllowlist {
		if !backupMetadataKeys[key] {
			t.Fatalf("backup schema metadata missing %s", key)
		}
	}
	if backupMetadata["additionalProperties"] != false {
		t.Fatal("backup metadata must reject unknown keys")
	}

	sampleDir := filepath.Join(rootDir, "shared", "fixtures", "backup")
	entries, err := os.ReadDir(sampleDir)
	if err != nil {
		t.Fatalf("read backup samples: %v", err)
	}
	service := &Service{}
	count := 0
	for _, entry := range entries {
		if entry.IsDir() || !strings.HasSuffix(entry.Name(), ".json") {
			continue
		}
		count++
		raw, err := os.ReadFile(filepath.Join(sampleDir, entry.Name()))
		if err != nil {
			t.Fatalf("read %s: %v", entry.Name(), err)
		}
		var value any
		if err := json.Unmarshal(raw, &value); err != nil {
			t.Fatalf("decode %s: %v", entry.Name(), err)
		}
		errors := []string{}
		validateBackupNode(schemaDoc, schemaDoc, value, entry.Name(), &errors)
		if len(errors) > 0 {
			t.Fatalf("%s failed schema validation: %s", entry.Name(), strings.Join(errors, "; "))
		}

		switch entry.Name() {
		case "full.json", "metadata.json":
			parsed, err := service.Parse(raw)
			if err != nil {
				t.Fatalf("Parse(%s): %v", entry.Name(), err)
			}
			if len(parsed.Credentials) == 0 {
				t.Fatalf("Parse(%s) returned no credentials", entry.Name())
			}
			if entry.Name() == "metadata.json" {
				if len(parsed.Credentials) != 9 {
					t.Fatalf("metadata sample credentials = %d, want 9", len(parsed.Credentials))
				}
				covered := map[string]bool{}
				for _, credential := range parsed.Credentials {
					for key := range credential.Metadata {
						covered[key] = true
					}
				}
				for _, key := range MetadataAllowlist {
					if !covered[key] {
						t.Fatalf("metadata sample missing key %s", key)
					}
				}
			}
		case "masked.json":
			if _, err := service.Parse(raw); err == nil {
				t.Fatal("masked sample must not be importable")
			}
		}
	}
	if count != 3 {
		t.Fatalf("expected 3 backup samples, found %d", count)
	}
}
