package transfer

import (
	"context"
	"encoding/json"
	"fmt"
	"slices"
	"strings"
	"time"
)

type exportDocument struct {
	SchemaVersion int                `json:"schemaVersion"`
	ExportedAt    string             `json:"exportedAt"`
	Settings      map[string]any     `json:"settings"`
	Credentials   []exportCredential `json:"credentials"`
}

type exportCredential struct {
	ID             string            `json:"id"`
	Name           string            `json:"name"`
	Secret         string            `json:"secret"`
	SortOrder      int               `json:"sortOrder"`
	IsEnabled      bool              `json:"isEnabled"`
	ProviderID     string            `json:"providerID"`
	CredentialKind string            `json:"credentialKind"`
	Metadata       map[string]string `json:"metadata"`
}

// Export produces a ConfigurationBackupV1 document. Mode "full" decrypts every
// secret so the file can be imported by the macOS app; mode "masked" keeps the
// same shape with empty secrets for safe inspection and issue reports.
func (s *Service) Export(ctx context.Context, workspaceID, mode string) ([]byte, error) {
	if mode == "" {
		mode = "full"
	}
	if mode != "full" && mode != "masked" {
		return nil, importErrorf("invalid_mode", "mode must be full or masked")
	}

	credentials, err := s.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	exported := make([]exportCredential, 0, len(credentials))
	ids := make(map[string]bool, len(credentials))
	orderedIDs := make([]string, 0, len(credentials))
	for index, credential := range credentials {
		secret := ""
		if mode == "full" {
			decrypted, err := s.cipher.DecryptString(credential.EncryptedSecret)
			if err != nil {
				return nil, fmt.Errorf("decrypt credential %s: %w", credential.ID, err)
			}
			secret = decrypted
		}
		metadata := filterMetadataOnly(credential.Metadata)
		exported = append(exported, exportCredential{
			ID:             exportUUID(credential.ID),
			Name:           credential.Name,
			Secret:         secret,
			SortOrder:      index,
			IsEnabled:      credential.Enabled,
			ProviderID:     credential.ProviderID,
			CredentialKind: credential.CredentialKind,
			Metadata:       metadata,
		})
		canonicalID := strings.ToLower(strings.TrimSpace(credential.ID))
		ids[canonicalID] = true
		orderedIDs = append(orderedIDs, canonicalID)
	}

	settings, err := s.buildExportSettings(ctx, workspaceID, ids, orderedIDs)
	if err != nil {
		return nil, err
	}
	document := exportDocument{
		SchemaVersion: SchemaVersion,
		ExportedAt:    s.now().UTC().Truncate(time.Second).Format(time.RFC3339),
		Settings:      settings,
		Credentials:   exported,
	}
	encoded, err := json.MarshalIndent(document, "", "  ")
	if err != nil {
		return nil, fmt.Errorf("encode backup: %w", err)
	}
	return append(encoded, '\n'), nil
}

func filterMetadataOnly(metadata map[string]string) map[string]string {
	filtered, _ := filterMetadata(metadata)
	return filtered
}

func (s *Service) buildExportSettings(ctx context.Context, workspaceID string, ids map[string]bool, orderedIDs []string) (map[string]any, error) {
	settings := map[string]any{}
	if raw, exists, err := s.store.GetWorkspaceSetting(ctx, workspaceID, SettingMacOSBackupSettings); err != nil {
		return nil, err
	} else if exists {
		if err := json.Unmarshal([]byte(raw), &settings); err != nil || settings == nil {
			settings = map[string]any{}
		}
	}

	theme := s.exportUIString(ctx, workspaceID, SettingUITheme, settings["appTheme"], ValidThemes, "default")
	appearance := s.exportUIString(ctx, workspaceID, SettingUIAppearance, settings["appearance"], ValidAppearances, "system")
	density := s.exportUIString(ctx, workspaceID, SettingUIDensity, settings["usageCardDensity"], ValidDensities, "full")
	thresholds := s.exportThresholds(ctx, workspaceID, settings["thresholds"])

	settings["refreshMinutes"] = pickInt(settings["refreshMinutes"], 1, 1440, 5)
	settings["displayDimension"] = pickString(settings["displayDimension"], "fiveHour", "weekly")
	settings["usageCardDensity"] = density
	settings["appearance"] = appearance
	settings["appTheme"] = theme
	settings["ringStyle"] = pickString(settings["ringStyle"], "focus", "progress")
	settings["headerDecoration"] = pickString(normalizeHeaderDecorationAny(settings["headerDecoration"]), "paper", "none", "metal", "glass", "liquidGlass", "crease")
	settings["progressStyle"] = pickString(settings["progressStyle"], "line", "segment")
	settings["menuBarStyle"] = pickString(settings["menuBarStyle"], "percent", "aliasLogoProgress", "logoProgress", "aliasVerticalBar", "aliasPercent")
	settings["notificationsEnabled"] = pickBool(settings["notificationsEnabled"], true)
	settings["launchAtLogin"] = pickBool(settings["launchAtLogin"], false)
	settings["updateChannel"] = pickString(settings["updateChannel"], "direct", "cdn")
	settings["updateCDNBase"] = pickNonEmptyString(settings["updateCDNBase"], "https://ghfast.top")
	settings["thresholds"] = thresholds
	settings["menuBarColorRules"] = pickColorRules(settings["menuBarColorRules"])

	order, err := s.exportDisplayOrder(ctx, workspaceID, settings["displayOrder"], ids, orderedIDs)
	if err != nil {
		return nil, err
	}
	settings["displayOrder"] = order
	preferences, err := s.exportPreferences(ctx, workspaceID, settings["credentialUsagePreferences"], ids)
	if err != nil {
		return nil, err
	}
	settings["credentialUsagePreferences"] = preferences
	return settings, nil
}

func (s *Service) exportUIString(ctx context.Context, workspaceID, key string, fallbackValue any, allowed []string, fallback string) string {
	var value string
	if exists, err := s.store.GetWorkspaceJSON(ctx, workspaceID, key, &value); err == nil && exists && slices.Contains(allowed, value) {
		return value
	}
	if candidate, ok := fallbackValue.(string); ok && slices.Contains(allowed, candidate) {
		return candidate
	}
	return fallback
}

func (s *Service) exportThresholds(ctx context.Context, workspaceID string, fallbackValue any) Thresholds {
	var stored Thresholds
	if exists, err := s.store.GetWorkspaceJSON(ctx, workspaceID, SettingAlertThresholds, &stored); err == nil && exists && validateThresholds(stored) == nil {
		return stored
	}
	if thresholds, ok := thresholdsFromAny(fallbackValue); ok {
		return thresholds
	}
	return DefaultThresholds
}

func thresholdsFromAny(value any) (Thresholds, bool) {
	object, ok := value.(map[string]any)
	if !ok {
		return Thresholds{}, false
	}
	low, lowOK := numberToInt(object["low"])
	high, highOK := numberToInt(object["high"])
	if !lowOK || !highOK {
		return Thresholds{}, false
	}
	thresholds := Thresholds{Low: low, High: high}
	if validateThresholds(thresholds) != nil {
		return Thresholds{}, false
	}
	return thresholds, true
}

func (s *Service) exportDisplayOrder(ctx context.Context, workspaceID string, fallbackValue any, ids map[string]bool, orderedIDs []string) (DisplayOrder, error) {
	var stored DisplayOrder
	order := DisplayOrder{}
	if exists, err := s.store.GetWorkspaceJSON(ctx, workspaceID, SettingDisplayOrder, &stored); err == nil && exists {
		order = stored
	} else if fallbackValue != nil {
		raw, err := json.Marshal(fallbackValue)
		if err == nil {
			_ = json.Unmarshal(raw, &order)
		}
	}
	menuBar := filterLowercaseIDs(order.MenuBarCredentialIDs, ids)
	if len(menuBar) > 5 {
		menuBar = menuBar[:5]
	}
	popover := filterLowercaseIDs(order.PopoverCredentialIDs, ids)
	if len(popover) == 0 {
		popover = append([]string{}, orderedIDs...)
	}
	return DisplayOrder{
		MenuBarCredentialIDs: exportUUIDSlice(menuBar),
		PopoverCredentialIDs: exportUUIDSlice(popover),
	}, nil
}

func (s *Service) exportPreferences(ctx context.Context, workspaceID string, fallbackValue any, ids map[string]bool) (map[string]any, error) {
	preferences := map[string]json.RawMessage{}
	if exists, err := s.store.GetWorkspaceJSON(ctx, workspaceID, SettingCredentialUsagePreferences, &preferences); err != nil {
		return nil, err
	} else if !exists && fallbackValue != nil {
		raw, err := json.Marshal(fallbackValue)
		if err == nil {
			_ = json.Unmarshal(raw, &preferences)
		}
	}
	valid, _ := filterValidPreferences(preferences)
	result := make(map[string]any, len(valid))
	for id, raw := range valid {
		if !ids[strings.ToLower(strings.TrimSpace(id))] {
			continue
		}
		var value any
		if err := json.Unmarshal(raw, &value); err != nil {
			continue
		}
		result[exportUUID(id)] = value
	}
	return result, nil
}

func exportUUID(id string) string {
	return strings.ToUpper(strings.TrimSpace(id))
}

func exportUUIDSlice(ids []string) []string {
	out := make([]string, 0, len(ids))
	for _, id := range ids {
		out = append(out, exportUUID(id))
	}
	return out
}

func filterLowercaseIDs(ids []string, allowed map[string]bool) []string {
	result := make([]string, 0, len(ids))
	for _, raw := range ids {
		canonical := strings.ToLower(strings.TrimSpace(raw))
		if allowed[canonical] {
			result = append(result, canonical)
		}
	}
	return result
}

func normalizeHeaderDecorationAny(value any) any {
	if s, ok := value.(string); ok {
		return normalizeHeaderDecoration(s)
	}
	return value
}

func pickString(value any, allowed ...string) string {
	if candidate, ok := value.(string); ok && slices.Contains(allowed, candidate) {
		return candidate
	}
	if len(allowed) > 0 {
		return allowed[0]
	}
	return ""
}

func pickNonEmptyString(value any, fallback string) string {
	if candidate, ok := value.(string); ok && candidate != "" {
		return candidate
	}
	return fallback
}

func pickInt(value any, minimum, maximum, fallback int) int {
	if candidate, ok := numberToInt(value); ok && candidate >= minimum && candidate <= maximum {
		return candidate
	}
	return fallback
}

func pickBool(value any, fallback bool) bool {
	if candidate, ok := value.(bool); ok {
		return candidate
	}
	return fallback
}

func numberToInt(value any) (int, bool) {
	switch number := value.(type) {
	case float64:
		return int(number), number == float64(int(number))
	case int:
		return number, true
	case json.Number:
		parsed, err := number.Int64()
		return int(parsed), err == nil
	default:
		return 0, false
	}
}

func pickColorRules(value any) menuBarColorRuleSet {
	if value != nil {
		raw, err := json.Marshal(value)
		if err == nil {
			var rules menuBarColorRuleSet
			if json.Unmarshal(raw, &rules) == nil && rules.valid() {
				return rules
			}
		}
	}
	return defaultMenuBarColorRules()
}

func defaultMenuBarColorRules() menuBarColorRuleSet {
	return menuBarColorRuleSet{
		WarningThreshold:  80,
		CriticalThreshold: 95,
		NormalColor:       colorComponents{Red: 0.20, Green: 0.78, Blue: 0.35, Alpha: 1},
		WarningColor:      colorComponents{Red: 1.00, Green: 0.62, Blue: 0.04, Alpha: 1},
		CriticalColor:     colorComponents{Red: 1.00, Green: 0.27, Blue: 0.23, Alpha: 1},
	}
}
