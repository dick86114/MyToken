// Package transfer implements the P0 ConfigurationBackupV1 import/export
// contract shared with the macOS app.
package transfer

import (
	"encoding/json"
	"fmt"
	"slices"
	"time"
)

// SchemaVersion is the only accepted macOS backup schema.
const SchemaVersion = 1

// System setting keys written by imports and read by the dashboard/export.
const (
	SettingMacOSBackupSettings        = "macos_backup_settings"
	SettingUITheme                    = "ui.theme"
	SettingUIAppearance               = "ui.appearance"
	SettingUIDensity                  = "ui.density"
	SettingUIBackgroundMaterial       = "ui.backgroundMaterial"
	SettingAlertThresholds            = "alert_thresholds"
	SettingDisplayOrder               = "display_order"
	SettingCredentialUsagePreferences = "credential_usage_preferences"
)

// ValidThemes mirrors AppThemeFamily.rawValue on macOS.
var ValidThemes = []string{"default", "amber", "obsidian", "fjord", "celadon", "sand", "iris"}

// ValidAppearances mirrors AppAppearance.
var ValidAppearances = []string{"system", "light", "dark"}

// ValidDensities mirrors UsageCardDensity.
var ValidDensities = []string{"full", "compact"}

// ValidBackgroundMaterials is the closed background material vocabulary for the web UI.
var ValidBackgroundMaterials = []string{"solid", "cottonPaper", "brushedAluminum", "liquidGlass", "crumpledPaper"}

// MetadataAllowlist is the strict field whitelist from ConfigurationBackup.swift.
var MetadataAllowlist = []string{
	"accessKeyID",
	"balanceWarningThreshold",
	"baseURL",
	"region",
	"planType",
	"usageKind",
	"userID",
	"websiteURL",
	"workspaceId",
}

// Backup is the top-level ConfigurationBackupV1 document. Settings stays raw
// so unknown/future keys round-trip untouched.
type Backup struct {
	SchemaVersion int                `json:"schemaVersion"`
	ExportedAt    time.Time          `json:"exportedAt"`
	Settings      json.RawMessage    `json:"settings"`
	Credentials   []BackupCredential `json:"credentials"`
}

// BackupCredential mirrors ConfigurationBackupCredential exactly.
type BackupCredential struct {
	ID             string            `json:"id"`
	Name           string            `json:"name"`
	Secret         string            `json:"secret"`
	SortOrder      int               `json:"sortOrder"`
	IsEnabled      bool              `json:"isEnabled"`
	ProviderID     string            `json:"providerID"`
	CredentialKind string            `json:"credentialKind"`
	Metadata       map[string]string `json:"metadata"`
}

// BackupSettings is used to validate the raw Settings object. Pointer fields
// distinguish "absent" from zero values; the raw map is preserved for export.
type BackupSettings struct {
	RefreshMinutes             *int                       `json:"refreshMinutes"`
	DisplayDimension           *string                    `json:"displayDimension"`
	UsageCardDensity           *string                    `json:"usageCardDensity"`
	Appearance                 *string                    `json:"appearance"`
	AppTheme                   *string                    `json:"appTheme"`
	RingStyle                  *string                    `json:"ringStyle"`
	HeaderDecoration           *string                    `json:"headerDecoration"`
	ProgressStyle              *string                    `json:"progressStyle"`
	MenuBarStyle               *string                    `json:"menuBarStyle"`
	NotificationsEnabled       *bool                      `json:"notificationsEnabled"`
	Thresholds                 *Thresholds                `json:"thresholds"`
	MenuBarColorRules          json.RawMessage            `json:"menuBarColorRules"`
	LaunchAtLogin              *bool                      `json:"launchAtLogin"`
	UpdateChannel              *string                    `json:"updateChannel"`
	UpdateCDNBase              *string                    `json:"updateCDNBase"`
	DisplayOrder               *DisplayOrder              `json:"displayOrder"`
	CredentialUsagePreferences map[string]json.RawMessage `json:"credentialUsagePreferences"`
}

// Thresholds mirrors AlertThresholds.
type Thresholds struct {
	Low  int `json:"low"`
	High int `json:"high"`
}

// DefaultThresholds matches UsageHealthThresholds (80 / 95).
var DefaultThresholds = Thresholds{Low: 80, High: 95}

// DisplayOrder mirrors CredentialDisplayOrder.
type DisplayOrder struct {
	MenuBarCredentialIDs []string `json:"menuBarCredentialIDs"`
	PopoverCredentialIDs []string `json:"popoverCredentialIDs"`
}

// ParsedCredential is one validated, normalized import candidate.
type ParsedCredential struct {
	ID             string
	Name           string
	Secret         string
	SortOrder      int
	Enabled        bool
	ProviderID     string
	CredentialKind string
	Metadata       map[string]string
}

// ParsedBackup is the validated form used by import.
type ParsedBackup struct {
	Backup      Backup
	Settings    BackupSettings
	SettingsRaw map[string]json.RawMessage
	Credentials []ParsedCredential
	Warnings    []string
}

// Theme returns the validated theme (default "default").
func (p *ParsedBackup) Theme() string {
	if p.Settings.AppTheme != nil && slices.Contains(ValidThemes, *p.Settings.AppTheme) {
		return *p.Settings.AppTheme
	}
	return "default"
}

// Appearance returns the validated appearance (default "system").
func (p *ParsedBackup) Appearance() string {
	if p.Settings.Appearance != nil && slices.Contains(ValidAppearances, *p.Settings.Appearance) {
		return *p.Settings.Appearance
	}
	return "system"
}

// Density returns the validated card density (default "full").
func (p *ParsedBackup) Density() string {
	if p.Settings.UsageCardDensity != nil && slices.Contains(ValidDensities, *p.Settings.UsageCardDensity) {
		return *p.Settings.UsageCardDensity
	}
	return "full"
}

// EffectiveThresholds returns the imported thresholds or the platform default.
func (p *ParsedBackup) EffectiveThresholds() Thresholds {
	if p.Settings.Thresholds != nil {
		return *p.Settings.Thresholds
	}
	return DefaultThresholds
}

// CredentialPreview is one row of the dry-run preview.
type CredentialPreview struct {
	ID             string `json:"id"`
	Name           string `json:"name"`
	ProviderID     string `json:"providerId"`
	CredentialKind string `json:"credentialKind"`
	KeySuffix      string `json:"keySuffix"`
	SortOrder      int    `json:"sortOrder"`
	Enabled        bool   `json:"enabled"`
}

// ConflictPreview is an ID that already exists with a different provider.
type ConflictPreview struct {
	CredentialPreview
	Reason string `json:"reason"`
}

// SettingsPreview summarizes the preference mapping for the dry-run dialog.
type SettingsPreview struct {
	Theme          string        `json:"theme"`
	Appearance     string        `json:"appearance"`
	Density        string        `json:"density"`
	RefreshMinutes int           `json:"refreshMinutes"`
	Thresholds     Thresholds    `json:"thresholds"`
	DisplayOrder   *DisplayOrder `json:"displayOrder,omitempty"`
}

// ImportPreview is returned for both dry-run and applied imports.
type ImportPreview struct {
	DryRun    bool                `json:"dryRun"`
	Mode      string              `json:"mode"`
	Added     []CredentialPreview `json:"added"`
	Updated   []CredentialPreview `json:"updated"`
	Conflicts []ConflictPreview   `json:"conflicts"`
	Settings  SettingsPreview     `json:"settings"`
	Warnings  []string            `json:"warnings,omitempty"`
}

// ImportOptions selects dry-run vs apply and merge vs overwrite.
type ImportOptions struct {
	DryRun bool
	Mode   string // merge (default) | overwrite
}

// ImportError is a stable, user-facing parse/validation failure.
type ImportError struct {
	Code    string
	Message string
}

func (e *ImportError) Error() string { return e.Message }

func importErrorf(code string, format string, args ...any) *ImportError {
	return &ImportError{Code: code, Message: fmt.Sprintf(format, args...)}
}

// CredentialPreview builds a preview row from a parsed credential.
func (p ParsedCredential) CredentialPreview() CredentialPreview {
	return CredentialPreview{
		ID:             p.ID,
		Name:           p.Name,
		ProviderID:     p.ProviderID,
		CredentialKind: p.CredentialKind,
		KeySuffix:      keySuffix(p.Secret),
		SortOrder:      p.SortOrder,
		Enabled:        p.Enabled,
	}
}

func keySuffix(secret string) string {
	if len(secret) < 4 {
		return ""
	}
	return secret[len(secret)-4:]
}
