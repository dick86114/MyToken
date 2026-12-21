package transfer

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/google/uuid"

	"github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

// Service parses, previews, applies and produces ConfigurationBackupV1 files.
type Service struct {
	store  *storage.Store
	cipher *crypto.Cipher
	now    func() time.Time
}

// NewService wires the backup service to storage and the credential cipher.
func NewService(store *storage.Store, cipher *crypto.Cipher) *Service {
	return &Service{store: store, cipher: cipher, now: time.Now}
}

// SetClock injects a clock for deterministic tests.
func (s *Service) SetClock(now func() time.Time) {
	if now != nil {
		s.now = now
	}
}

// Parse validates and normalizes a ConfigurationBackupV1 document.
func (s *Service) Parse(data []byte) (*ParsedBackup, error) {
	if len(bytes.TrimSpace(data)) == 0 {
		return nil, importErrorf("invalid_json", "backup file is empty")
	}
	var backup Backup
	if err := json.Unmarshal(data, &backup); err != nil {
		return nil, importErrorf("invalid_json", "backup is not valid JSON: %v", err)
	}
	if backup.SchemaVersion != SchemaVersion {
		return nil, importErrorf("unsupported_schema", "unsupported schemaVersion %d (expected %d)", backup.SchemaVersion, SchemaVersion)
	}

	settings, settingsRaw, warnings, err := parseBackupSettings(backup.Settings)
	if err != nil {
		return nil, err
	}
	if len(backup.Credentials) == 0 {
		return nil, importErrorf("no_credentials", "backup contains no credentials")
	}
	credentials, credentialWarnings, err := parseBackupCredentials(backup.Credentials)
	if err != nil {
		return nil, err
	}
	warnings = append(warnings, credentialWarnings...)

	return &ParsedBackup{
		Backup:      backup,
		Settings:    settings,
		SettingsRaw: settingsRaw,
		Credentials: credentials,
		Warnings:    warnings,
	}, nil
}

func parseBackupSettings(raw json.RawMessage) (BackupSettings, map[string]json.RawMessage, []string, error) {
	var settings BackupSettings
	if len(bytes.TrimSpace(raw)) == 0 {
		return settings, nil, nil, importErrorf("invalid_settings", "backup settings are missing")
	}
	var rawMap map[string]json.RawMessage
	if err := json.Unmarshal(raw, &rawMap); err != nil || rawMap == nil {
		return settings, nil, nil, importErrorf("invalid_settings", "backup settings must be an object")
	}
	if err := json.Unmarshal(raw, &settings); err != nil {
		return settings, nil, nil, importErrorf("invalid_settings", "backup settings have an invalid shape: %v", err)
	}

	if settings.RefreshMinutes != nil && (*settings.RefreshMinutes < 1 || *settings.RefreshMinutes > 1440) {
		return settings, nil, nil, importErrorf("invalid_settings", "refreshMinutes must be between 1 and 1440")
	}
	if settings.DisplayDimension != nil && !oneOf(*settings.DisplayDimension, "fiveHour", "weekly") {
		return settings, nil, nil, importErrorf("invalid_settings", "displayDimension is invalid")
	}
	if settings.UsageCardDensity != nil && !oneOf(*settings.UsageCardDensity, ValidDensities...) {
		return settings, nil, nil, importErrorf("invalid_settings", "usageCardDensity is invalid")
	}
	if settings.Appearance != nil && !oneOf(*settings.Appearance, ValidAppearances...) {
		return settings, nil, nil, importErrorf("invalid_settings", "appearance is invalid")
	}
	if settings.AppTheme != nil && !oneOf(*settings.AppTheme, ValidThemes...) {
		return settings, nil, nil, importErrorf("invalid_settings", "appTheme is invalid")
	}
	if settings.RingStyle != nil && !oneOf(*settings.RingStyle, "focus", "progress") {
		return settings, nil, nil, importErrorf("invalid_settings", "ringStyle is invalid")
	}
	if settings.HeaderDecoration != nil {
		normalized := normalizeHeaderDecoration(strings.TrimSpace(*settings.HeaderDecoration))
		if !oneOf(normalized, "none", "paper", "metal", "glass", "liquidGlass", "crease") {
			return settings, nil, nil, importErrorf("invalid_settings", "headerDecoration is invalid")
		}
		if normalized != *settings.HeaderDecoration {
			*settings.HeaderDecoration = normalized
			rawMap["headerDecoration"] = json.RawMessage(strconv.Quote(normalized))
		}
	}
	if settings.ProgressStyle != nil && !oneOf(*settings.ProgressStyle, "line", "segment") {
		return settings, nil, nil, importErrorf("invalid_settings", "progressStyle is invalid")
	}
	if settings.MenuBarStyle != nil && !oneOf(*settings.MenuBarStyle, "percent", "aliasLogoProgress", "logoProgress", "aliasVerticalBar", "aliasPercent") {
		return settings, nil, nil, importErrorf("invalid_settings", "menuBarStyle is invalid")
	}
	if settings.UpdateChannel != nil && !oneOf(*settings.UpdateChannel, "direct", "cdn") {
		return settings, nil, nil, importErrorf("invalid_settings", "updateChannel is invalid")
	}
	if settings.Thresholds != nil {
		if err := validateThresholds(*settings.Thresholds); err != nil {
			return settings, nil, nil, err
		}
	}
	if len(bytes.TrimSpace(settings.MenuBarColorRules)) > 0 && string(bytes.TrimSpace(settings.MenuBarColorRules)) != "null" {
		var rules menuBarColorRuleSet
		if err := json.Unmarshal(settings.MenuBarColorRules, &rules); err != nil || !rules.valid() {
			return settings, nil, nil, importErrorf("invalid_settings", "menuBarColorRules is invalid")
		}
	}
	if settings.DisplayOrder != nil {
		order, err := normalizeDisplayOrder(*settings.DisplayOrder)
		if err != nil {
			return settings, nil, nil, importErrorf("invalid_settings", "%v", err)
		}
		settings.DisplayOrder = &order
	}

	warnings := []string{}
	preferences, prefWarnings := filterValidPreferences(settings.CredentialUsagePreferences)
	settings.CredentialUsagePreferences = preferences
	warnings = append(warnings, prefWarnings...)

	return settings, rawMap, warnings, nil
}

func validateThresholds(thresholds Thresholds) error {
	if thresholds.Low < 1 || thresholds.Low > 100 || thresholds.High < 1 || thresholds.High > 100 || thresholds.Low >= thresholds.High {
		return importErrorf("invalid_settings", "thresholds must satisfy 1 <= low < high <= 100")
	}
	return nil
}

type colorComponents struct {
	Red   float64 `json:"red"`
	Green float64 `json:"green"`
	Blue  float64 `json:"blue"`
	Alpha float64 `json:"alpha"`
}

type menuBarColorRuleSet struct {
	WarningThreshold  int             `json:"warningThreshold"`
	CriticalThreshold int             `json:"criticalThreshold"`
	NormalColor       colorComponents `json:"normalColor"`
	WarningColor      colorComponents `json:"warningColor"`
	CriticalColor     colorComponents `json:"criticalColor"`
}

func (r menuBarColorRuleSet) valid() bool {
	if r.WarningThreshold < 1 || r.WarningThreshold > 99 || r.CriticalThreshold < 1 || r.CriticalThreshold > 99 {
		return false
	}
	if r.WarningThreshold >= r.CriticalThreshold {
		return false
	}
	for _, color := range []colorComponents{r.NormalColor, r.WarningColor, r.CriticalColor} {
		for _, component := range []float64{color.Red, color.Green, color.Blue, color.Alpha} {
			if component < 0 || component > 1 {
				return false
			}
		}
	}
	return true
}

func normalizeDisplayOrder(order DisplayOrder) (DisplayOrder, error) {
	menuBar, err := normalizeUUIDList(order.MenuBarCredentialIDs)
	if err != nil {
		return DisplayOrder{}, fmt.Errorf("displayOrder.menuBarCredentialIDs: %w", err)
	}
	if len(menuBar) > 5 {
		menuBar = menuBar[:5]
	}
	popover, err := normalizeUUIDList(order.PopoverCredentialIDs)
	if err != nil {
		return DisplayOrder{}, fmt.Errorf("displayOrder.popoverCredentialIDs: %w", err)
	}
	return DisplayOrder{MenuBarCredentialIDs: menuBar, PopoverCredentialIDs: popover}, nil
}

func normalizeUUIDList(ids []string) ([]string, error) {
	seen := make(map[string]bool, len(ids))
	result := make([]string, 0, len(ids))
	for _, raw := range ids {
		parsed, err := uuid.Parse(strings.TrimSpace(raw))
		if err != nil {
			return nil, fmt.Errorf("%q is not a UUID", raw)
		}
		normalized := parsed.String()
		if seen[normalized] {
			continue
		}
		seen[normalized] = true
		result = append(result, normalized)
	}
	return result, nil
}

func filterValidPreferences(preferences map[string]json.RawMessage) (map[string]json.RawMessage, []string) {
	result := make(map[string]json.RawMessage, len(preferences))
	warnings := []string{}
	if len(preferences) == 0 {
		return result, warnings
	}
	keys := make([]string, 0, len(preferences))
	for key := range preferences {
		keys = append(keys, key)
	}
	sort.Strings(keys)
	for _, key := range keys {
		raw := preferences[key]
		parsed, err := uuid.Parse(strings.TrimSpace(key))
		if err != nil {
			warnings = append(warnings, fmt.Sprintf("credentialUsagePreferences[%s] ignored: key is not a UUID", key))
			continue
		}
		var value struct {
			MenuBarMetricID                 *string            `json:"menuBarMetricID"`
			MenuBarStyle                    *string            `json:"menuBarStyle"`
			MenuBarStyleAutoSwitchCompleted *bool              `json:"menuBarStyleAutoSwitchCompleted"`
			NotificationsEnabled            *bool              `json:"notificationsEnabled"`
			AlertRules                      *[]json.RawMessage `json:"alertRules"`
		}
		if err := json.Unmarshal(raw, &value); err != nil {
			warnings = append(warnings, fmt.Sprintf("credentialUsagePreferences[%s] ignored: invalid shape", key))
			continue
		}
		if value.NotificationsEnabled == nil || value.AlertRules == nil {
			warnings = append(warnings, fmt.Sprintf("credentialUsagePreferences[%s] ignored: missing required fields", key))
			continue
		}
		if value.MenuBarStyle != nil && !oneOf(*value.MenuBarStyle, "progressBar", "shortCodePercent") {
			warnings = append(warnings, fmt.Sprintf("credentialUsagePreferences[%s] ignored: invalid menuBarStyle", key))
			continue
		}
		result[parsed.String()] = raw
	}
	return result, warnings
}

func parseBackupCredentials(items []BackupCredential) ([]ParsedCredential, []string, error) {
	seen := make(map[string]bool, len(items))
	credentials := make([]ParsedCredential, 0, len(items))
	warnings := []string{}

	for index, item := range items {
		parsedID, err := uuid.Parse(strings.TrimSpace(item.ID))
		if err != nil {
			return nil, nil, importErrorf("invalid_credential", "credential #%d has an invalid UUID", index+1)
		}
		id := parsedID.String()
		if seen[id] {
			return nil, nil, importErrorf("duplicate_credential_id", "credential ID %s is duplicated", id)
		}
		seen[id] = true

		name := strings.TrimSpace(item.Name)
		if name == "" || strings.HasPrefix(strings.ToLower(name), "plan-") {
			return nil, nil, importErrorf("invalid_credential", "credential %s has an invalid name", id)
		}
		providerID := strings.TrimSpace(item.ProviderID)
		if !model.IsSupportedProviderID(providerID) {
			return nil, nil, importErrorf("invalid_credential", "credential %s has an unsupported providerID", id)
		}
		kind := strings.TrimSpace(item.CredentialKind)
		if !model.IsSupportedCredentialKind(kind) {
			return nil, nil, importErrorf("invalid_credential", "credential %s has an unsupported credentialKind", id)
		}
		secret := item.Secret
		if strings.TrimSpace(secret) == "" {
			return nil, nil, importErrorf("invalid_credential", "credential %s has an empty secret", id)
		}
		if providerID == "routin" && (!strings.HasPrefix(secret, "plan-") || len(secret)-len("plan-") < 4) {
			return nil, nil, importErrorf("invalid_credential", "credential %s has an invalid routin secret", id)
		}

		metadata, dropped := filterMetadata(item.Metadata)
		if len(dropped) > 0 {
			warnings = append(warnings, fmt.Sprintf("credential %s: ignored metadata keys: %s", id, strings.Join(dropped, ", ")))
		}
		if err := validateProviderMetadata(providerID, metadata); err != nil {
			return nil, nil, importErrorf("invalid_credential", "credential %s: %v", id, err)
		}

		credentials = append(credentials, ParsedCredential{
			ID:             id,
			Name:           name,
			Secret:         secret,
			SortOrder:      index,
			Enabled:        item.IsEnabled,
			ProviderID:     providerID,
			CredentialKind: kind,
			Metadata:       metadata,
		})
	}
	return credentials, warnings, nil
}

func filterMetadata(metadata map[string]string) (map[string]string, []string) {
	filtered := make(map[string]string, len(metadata))
	dropped := []string{}
	for key, value := range metadata {
		if oneOf(key, MetadataAllowlist...) {
			filtered[key] = value
		} else {
			dropped = append(dropped, key)
		}
	}
	sort.Strings(dropped)
	return filtered, dropped
}

func validateProviderMetadata(providerID string, metadata map[string]string) error {
	if raw := metadata["balanceWarningThreshold"]; raw != "" {
		value, err := strconv.ParseFloat(raw, 64)
		if err != nil || value < 0 {
			return errors.New("balanceWarningThreshold must be a non-negative number")
		}
	}
	if raw := metadata["baseURL"]; raw != "" {
		parsed, err := url.Parse(raw)
		if err != nil || (parsed.Scheme != "http" && parsed.Scheme != "https") || parsed.Host == "" {
			return errors.New("baseURL must be an absolute http(s) URL")
		}
	}
	switch providerID {
	case "newAPI":
		if strings.TrimSpace(metadata["baseURL"]) == "" {
			return errors.New("newAPI requires metadata.baseURL")
		}
		userID, err := strconv.Atoi(strings.TrimSpace(metadata["userID"]))
		if err != nil || userID <= 0 {
			return errors.New("newAPI requires a positive metadata.userID")
		}
	case "volcengine":
		if strings.TrimSpace(metadata["accessKeyID"]) == "" {
			return errors.New("volcengine requires metadata.accessKeyID")
		}
		if strings.TrimSpace(metadata["region"]) == "" {
			return errors.New("volcengine requires metadata.region")
		}
		if !oneOf(metadata["planType"], "agent", "coding") {
			return errors.New("volcengine requires metadata.planType agent|coding")
		}
	case "xiaomi":
		if raw := metadata["usageKind"]; raw != "" && !oneOf(raw, "api", "plan") {
			return errors.New("xiaomi usageKind must be api|plan")
		}
	case "stepfun":
		if raw := metadata["usageKind"]; raw != "" && !oneOf(raw, "api", "plan") {
			return errors.New("stepfun usageKind must be api|plan")
		}
	case "routin":
		if raw := metadata["usageKind"]; raw != "" && !oneOf(raw, "periodic", "tokenPack") {
			return errors.New("routin usageKind must be periodic|tokenPack")
		}
	}
	return nil
}

// Import previews and (unless DryRun) applies a parsed backup atomically.
func (s *Service) Import(ctx context.Context, workspaceID string, parsed *ParsedBackup, options ImportOptions) (*ImportPreview, error) {
	mode := options.Mode
	if mode == "" {
		mode = "merge"
	}
	if mode != "merge" && mode != "overwrite" {
		return nil, importErrorf("invalid_mode", "mode must be merge or overwrite")
	}

	existingCredentials, err := s.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	existing := make(map[string]model.Credential, len(existingCredentials))
	for _, credential := range existingCredentials {
		existing[credential.ID] = credential
	}

	preview := &ImportPreview{
		DryRun:    options.DryRun,
		Mode:      mode,
		Added:     []CredentialPreview{},
		Updated:   []CredentialPreview{},
		Conflicts: []ConflictPreview{},
		Warnings:  append([]string{}, parsed.Warnings...),
	}
	allIDs := make(map[string]bool, len(parsed.Credentials))
	for _, credential := range parsed.Credentials {
		allIDs[credential.ID] = true
		row := credential.CredentialPreview()
		current, exists := existing[credential.ID]
		switch {
		case !exists:
			preview.Added = append(preview.Added, row)
		case current.ProviderID != credential.ProviderID:
			preview.Conflicts = append(preview.Conflicts, ConflictPreview{
				CredentialPreview: row,
				Reason:            fmt.Sprintf("existing credential uses provider %s", current.ProviderID),
			})
		default:
			preview.Updated = append(preview.Updated, row)
		}
	}
	previewOrder := effectiveDisplayOrder(parsed, allIDs)
	preview.Settings = SettingsPreview{
		Theme:          parsed.Theme(),
		Appearance:     parsed.Appearance(),
		Density:        parsed.Density(),
		RefreshMinutes: refreshMinutes(parsed),
		Thresholds:     parsed.EffectiveThresholds(),
		DisplayOrder:   &previewOrder,
	}

	if options.DryRun {
		return preview, nil
	}

	now := s.now().Unix()
	appliedIDs := make(map[string]bool, len(parsed.Credentials))
	err = s.store.WithTx(ctx, func(tx *storage.Tx) error {
		if mode == "overwrite" {
			if err := tx.DeleteAllCredentials(ctx, workspaceID); err != nil {
				return err
			}
		}
		for _, credential := range parsed.Credentials {
			if mode == "merge" {
				if current, exists := existing[credential.ID]; exists && current.ProviderID != credential.ProviderID {
					continue
				}
			}
			encrypted, err := s.cipher.EncryptString(credential.Secret)
			if err != nil {
				return fmt.Errorf("encrypt imported credential %s: %w", credential.ID, err)
			}
			refreshIntervalSec := defaultRefreshInterval(credential.ProviderID)
			if parsed.Settings.RefreshMinutes != nil && *parsed.Settings.RefreshMinutes >= 1 && *parsed.Settings.RefreshMinutes <= 1440 {
				refreshIntervalSec = *parsed.Settings.RefreshMinutes * 60
			}
			record := model.Credential{
				ID:                 credential.ID,
				Name:               credential.Name,
				ProviderID:         credential.ProviderID,
				CredentialKind:     credential.CredentialKind,
				EncryptedSecret:    encrypted,
				SecretMasked:       crypto.MaskSecret(credential.Secret),
				Metadata:           credential.Metadata,
				SortOrder:          credential.SortOrder,
				Enabled:            credential.Enabled,
				AutoPaused:         false,
				PauseReason:        "",
				RefreshIntervalSec: refreshIntervalSec,
				CreatedAt:          now,
				UpdatedAt:          now,
			}
			if mode == "merge" {
				if current, exists := existing[credential.ID]; exists {
					record.CreatedAt = current.CreatedAt
				}
			}
			if _, err := tx.UpsertCredential(ctx, workspaceID, &record); err != nil {
				if errors.Is(err, storage.ErrProviderConflict) {
					continue
				}
				return fmt.Errorf("import credential %s: %w", credential.ID, err)
			}
			appliedIDs[credential.ID] = true
		}
		return s.applySettings(ctx, workspaceID, tx, parsed, appliedIDs, mode)
	})
	if err != nil {
		return nil, err
	}
	return preview, nil
}

func refreshMinutes(parsed *ParsedBackup) int {
	if parsed.Settings.RefreshMinutes != nil {
		return *parsed.Settings.RefreshMinutes
	}
	return 5
}

func (s *Service) applySettings(ctx context.Context, workspaceID string, tx *storage.Tx, parsed *ParsedBackup, appliedIDs map[string]bool, mode string) error {
	raw, err := json.Marshal(parsed.SettingsRaw)
	if err != nil {
		return fmt.Errorf("encode backup settings: %w", err)
	}
	if err := tx.SetWorkspaceSetting(ctx, workspaceID, SettingMacOSBackupSettings, string(raw)); err != nil {
		return err
	}
	if err := tx.SetWorkspaceJSON(ctx, workspaceID, SettingUITheme, parsed.Theme()); err != nil {
		return err
	}
	if err := tx.SetWorkspaceJSON(ctx, workspaceID, SettingUIAppearance, parsed.Appearance()); err != nil {
		return err
	}
	if err := tx.SetWorkspaceJSON(ctx, workspaceID, SettingUIDensity, parsed.Density()); err != nil {
		return err
	}
	if err := tx.SetWorkspaceJSON(ctx, workspaceID, SettingAlertThresholds, parsed.EffectiveThresholds()); err != nil {
		return err
	}

	// A merge import must leave credentials it does not touch alone, including
	// their stored display order and per-credential usage preferences. The
	// macOS push sync uploads the server's own raw settings verbatim, and web
	// file imports commonly carry only a subset of credentials; filtering the
	// stored settings down to the applied IDs would drop Docker-only
	// credentials from the display order and discard their preferences. Read
	// the current values inside the transaction so the merge is atomic, and
	// keep overwrite mode replacing both settings with the document's applied
	// entries.
	order := effectiveDisplayOrder(parsed, appliedIDs)
	preferences := filterPreferences(parsed.Settings.CredentialUsagePreferences, appliedIDs)
	if mode == "merge" {
		var currentOrder DisplayOrder
		if _, err := tx.GetWorkspaceJSON(ctx, workspaceID, SettingDisplayOrder, &currentOrder); err != nil {
			return err
		}
		var currentPreferences map[string]json.RawMessage
		if _, err := tx.GetWorkspaceJSON(ctx, workspaceID, SettingCredentialUsagePreferences, &currentPreferences); err != nil {
			return err
		}
		order = mergedDisplayOrder(parsed, appliedIDs, currentOrder)
		preferences = mergedPreferences(parsed.Settings.CredentialUsagePreferences, currentPreferences, appliedIDs)
	}
	if err := tx.SetWorkspaceJSON(ctx, workspaceID, SettingDisplayOrder, order); err != nil {
		return err
	}
	if err := tx.SetWorkspaceJSON(ctx, workspaceID, SettingCredentialUsagePreferences, preferences); err != nil {
		return err
	}
	return nil
}

func effectiveDisplayOrder(parsed *ParsedBackup, ids map[string]bool) DisplayOrder {
	all := appliedCredentialIDs(parsed, ids)
	if parsed.Settings.DisplayOrder == nil {
		return DisplayOrder{MenuBarCredentialIDs: []string{}, PopoverCredentialIDs: all}
	}
	menuBar := filterIDs(parsed.Settings.DisplayOrder.MenuBarCredentialIDs, ids)
	if len(menuBar) > 5 {
		menuBar = menuBar[:5]
	}
	popover := filterIDs(parsed.Settings.DisplayOrder.PopoverCredentialIDs, ids)
	if len(popover) == 0 {
		popover = all
	}
	return DisplayOrder{MenuBarCredentialIDs: menuBar, PopoverCredentialIDs: popover}
}

func appliedCredentialIDs(parsed *ParsedBackup, ids map[string]bool) []string {
	all := make([]string, 0, len(parsed.Credentials))
	for _, credential := range parsed.Credentials {
		if ids[credential.ID] {
			all = append(all, credential.ID)
		}
	}
	return all
}

// mergedDisplayOrder computes the display order stored by a merge import. The
// document's order governs credentials this import writes; the server's
// existing order is kept for credentials the import does not touch. A push
// sync uploads the server's own settings verbatim, so its document order also
// lists untouched server credentials: keeping those IDs where the document
// places them lets an unchanged push round-trip the stored order exactly. Any
// untouched server IDs missing from the document are appended after the
// imported ones in their existing relative order.
func mergedDisplayOrder(parsed *ParsedBackup, appliedIDs map[string]bool, current DisplayOrder) DisplayOrder {
	var documentMenuBar, documentPopover []string
	if parsed.Settings.DisplayOrder != nil {
		documentMenuBar = parsed.Settings.DisplayOrder.MenuBarCredentialIDs
		documentPopover = parsed.Settings.DisplayOrder.PopoverCredentialIDs
	}
	menuBar := mergeDisplayIDs(documentMenuBar, appliedIDs, current.MenuBarCredentialIDs)
	if len(menuBar) > 5 {
		menuBar = menuBar[:5]
	}
	if len(filterIDs(documentPopover, appliedIDs)) == 0 {
		// An omitted or empty document popover order keeps the historical
		// fallback: every imported credential in document order, followed by
		// the retained server IDs.
		documentPopover = appliedCredentialIDs(parsed, appliedIDs)
	}
	popover := mergeDisplayIDs(documentPopover, appliedIDs, current.PopoverCredentialIDs)
	return DisplayOrder{MenuBarCredentialIDs: menuBar, PopoverCredentialIDs: popover}
}

// mergeDisplayIDs keeps the document's order for imported credentials (and for
// untouched server credentials the document still lists), then appends any
// remaining untouched server IDs in their existing relative order.
func mergeDisplayIDs(documentIDs []string, appliedIDs map[string]bool, currentIDs []string) []string {
	currentSet := make(map[string]bool, len(currentIDs))
	for _, raw := range currentIDs {
		if id := canonicalID(raw); id != "" {
			currentSet[id] = true
		}
	}
	result := make([]string, 0, len(currentIDs)+len(documentIDs))
	seen := make(map[string]bool, len(currentIDs)+len(documentIDs))
	add := func(id string) {
		if seen[id] {
			return
		}
		seen[id] = true
		result = append(result, id)
	}
	for _, raw := range documentIDs {
		id := canonicalID(raw)
		if id != "" && (appliedIDs[id] || currentSet[id]) {
			add(id)
		}
	}
	for _, raw := range currentIDs {
		id := canonicalID(raw)
		if id != "" && !appliedIDs[id] {
			add(id)
		}
	}
	return result
}

// mergedPreferences keeps the server's stored per-credential preferences as
// the base and overlays the document's entries for credentials imported by
// this run (the document wins for the same ID). Entries for untouched
// credentials stay as stored, so merge pushes and subset file imports do not
// discard them.
func mergedPreferences(document, current map[string]json.RawMessage, appliedIDs map[string]bool) map[string]json.RawMessage {
	result := make(map[string]json.RawMessage, len(current)+len(document))
	for id, raw := range current {
		if canonical := canonicalID(id); canonical != "" {
			result[canonical] = raw
		}
	}
	for id, raw := range document {
		if appliedIDs[id] {
			result[id] = raw
		}
	}
	return result
}

func canonicalID(raw string) string {
	return strings.ToLower(strings.TrimSpace(raw))
}

func filterIDs(ids []string, allowed map[string]bool) []string {
	result := make([]string, 0, len(ids))
	for _, id := range ids {
		if allowed[id] {
			result = append(result, id)
		}
	}
	return result
}

func filterPreferences(preferences map[string]json.RawMessage, ids map[string]bool) map[string]json.RawMessage {
	result := make(map[string]json.RawMessage, len(preferences))
	for id, raw := range preferences {
		if ids[id] {
			result[id] = raw
		}
	}
	return result
}

func normalizeHeaderDecoration(value string) string {
	switch value {
	case "guilloche", "aurora", "facet", "contour":
		return "paper"
	default:
		return value
	}
}

func defaultRefreshInterval(providerID string) int {
	switch providerID {
	case "deepseek", "xiaomi", "commandCode", "stepfun":
		return 900
	default:
		return 300
	}
}

func oneOf(value string, allowed ...string) bool {
	for _, candidate := range allowed {
		if value == candidate {
			return true
		}
	}
	return false
}

// ValidateProviderMetadata exposes provider-specific metadata rules to the
// credential CRUD API.
func ValidateProviderMetadata(providerID string, metadata map[string]string) error {
	return validateProviderMetadata(providerID, metadata)
}

// DefaultRefreshInterval returns the spec default refresh cadence for a
// provider (5 minutes for short-window plans, 15 minutes for balance plans).
func DefaultRefreshInterval(providerID string) int {
	return defaultRefreshInterval(providerID)
}
